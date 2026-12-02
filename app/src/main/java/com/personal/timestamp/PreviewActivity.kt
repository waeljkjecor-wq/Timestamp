package com.personal.timestamp

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors
import kotlin.math.min

class PreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_RAW = "raw"
        const val EXTRA_DATA = "data"
        private val COLORS = intArrayOf(Color.WHITE, 0xFFFFC83D.toInt(), 0xFFFF6B5E.toInt())
    }

    private lateinit var photo: ImageView
    private lateinit var actionsPanel: View
    private lateinit var editPanel: View
    private lateinit var input: EditText
    private lateinit var sizes: List<TextView>
    private lateinit var colors: List<View>
    private lateinit var bgToggle: TextView
    private lateinit var placeFree: TextView
    private lateinit var placeUnder: TextView
    private lateinit var dragHint: View

    private lateinit var uri: Uri
    private lateinit var rawPath: String
    private lateinit var data: StampData
    private lateinit var settings: StampSettings

    private var small: Bitmap? = null
    private var shown: Bitmap? = null
    private val texts = mutableListOf<CustomText>()
    private var snapshot: List<CustomText> = emptyList()
    private var current: CustomText? = null
    private var editing = false
    private var settingInput = false
    private var lastRender = 0L
    private val executor = Executors.newSingleThreadExecutor()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preview)

        val uriString = intent.getStringExtra(EXTRA_URI)
        val raw = intent.getStringExtra(EXTRA_RAW)
        @Suppress("DEPRECATION")
        val d = intent.getSerializableExtra(EXTRA_DATA) as? StampData
        if (uriString == null || raw == null || d == null) {
            finish()
            return
        }
        uri = Uri.parse(uriString)
        rawPath = raw
        data = d
        settings = Prefs.load(this)

        photo = findViewById(R.id.photo)
        actionsPanel = findViewById(R.id.actionsPanel)
        editPanel = findViewById(R.id.editPanel)
        input = findViewById(R.id.input)
        sizes = listOf(
            findViewById<TextView>(R.id.size0),
            findViewById<TextView>(R.id.size1),
            findViewById<TextView>(R.id.size2)
        )
        colors = listOf(
            findViewById<View>(R.id.color0),
            findViewById<View>(R.id.color1),
            findViewById<View>(R.id.color2)
        )
        bgToggle = findViewById(R.id.bgToggle)
        placeFree = findViewById(R.id.placeFree)
        placeUnder = findViewById(R.id.placeUnder)
        dragHint = findViewById(R.id.dragHint)

        val badge = findViewById<View>(R.id.savedBadge)
        badge.postDelayed({ badge.visibility = View.GONE }, 2500L)

        small = PhotoStore.decodeScaled(rawPath, 1600)
        refresh()

        findViewById<View>(R.id.btnBack).setOnClickListener { onBackPressedCompat() }
        findViewById<View>(R.id.btnNew).setOnClickListener {
            // Straight back to the camera for the next shot.
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_LAUNCH_CAMERA, true)
            )
            finish()
        }
        findViewById<View>(R.id.btnShare).setOnClickListener { share() }
        findViewById<View>(R.id.btnDelete).setOnClickListener { confirmDelete() }
        findViewById<View>(R.id.btnText).setOnClickListener { openEditor() }
        findViewById<View>(R.id.btnCancelEdit).setOnClickListener { cancelEditor() }
        findViewById<View>(R.id.btnDone).setOnClickListener { saveEdits() }
        findViewById<View>(R.id.btnAnother).setOnClickListener { addNewText() }

        listOf(R.id.preset0, R.id.preset1, R.id.preset2).forEach { id ->
            val chip = findViewById<TextView>(id)
            chip.setOnClickListener {
                input.setText(chip.text)
                input.setSelection(input.text.length)
            }
        }
        sizes.forEachIndexed { i, v -> v.setOnClickListener { current?.size = i; syncControls(); refresh() } }
        colors.forEachIndexed { i, v -> v.setOnClickListener { current?.color = COLORS[i]; syncControls(); refresh() } }
        bgToggle.setOnClickListener { current?.let { it.background = !it.background }; syncControls(); refresh() }
        placeFree.setOnClickListener { current?.underStamp = false; syncControls(); refresh() }
        placeUnder.setOnClickListener { current?.underStamp = true; syncControls(); refresh() }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (settingInput) return
                current?.text = s?.toString() ?: ""
                refresh()
            }
        })

        photo.setOnTouchListener { v, e -> onPhotoTouch(v, e) }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    private fun onBackPressedCompat() {
        if (editing) cancelEditor() else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (editing) cancelEditor() else super.onBackPressed()
    }

    private fun refresh(throttle: Boolean = false) {
        val b = small ?: return
        val now = SystemClock.uptimeMillis()
        if (throttle && now - lastRender < 30L) return
        lastRender = now
        val r = PhotoStore.render(b, settings, data, texts)
        photo.setImageBitmap(r)
        shown?.recycle()
        shown = r
    }

    private fun onPhotoTouch(v: View, e: MotionEvent): Boolean {
        if (!editing) return false
        val cur = current ?: return false
        if (cur.underStamp) return false
        val b = small ?: return false
        val scale = min(v.width / b.width.toFloat(), v.height / b.height.toFloat())
        val dw = b.width * scale
        val dh = b.height * scale
        val ox = (v.width - dw) / 2f
        val oy = (v.height - dh) / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                cur.xFrac = ((e.x - ox) / dw).coerceIn(0.05f, 0.95f)
                cur.yFrac = ((e.y - oy) / dh).coerceIn(0.03f, 0.97f)
                refresh(throttle = e.actionMasked == MotionEvent.ACTION_MOVE)
            }
            MotionEvent.ACTION_UP -> refresh()
        }
        return true
    }

    private fun openEditor() {
        snapshot = texts.map { it.copy() }
        editing = true
        actionsPanel.visibility = View.GONE
        editPanel.visibility = View.VISIBLE
        if (texts.isEmpty()) addNewText() else selectText(texts.last())
        input.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeEditor() {
        editing = false
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        editPanel.visibility = View.GONE
        actionsPanel.visibility = View.VISIBLE
    }

    private fun cancelEditor() {
        texts.clear()
        texts.addAll(snapshot.map { it.copy() })
        current = null
        closeEditor()
        refresh()
    }

    private fun addNewText() {
        val t = CustomText(yFrac = 0.12f + 0.1f * (texts.size % 6))
        texts += t
        selectText(t)
        refresh()
    }

    private fun selectText(t: CustomText) {
        current = t
        settingInput = true
        input.setText(t.text)
        input.setSelection(input.text.length)
        settingInput = false
        syncControls()
    }

    private fun syncControls() {
        val t = current ?: return
        sizes.forEachIndexed { i, v -> Ui.seg(v, t.size == i) }
        colors.forEachIndexed { i, v -> Ui.swatch(v, COLORS[i], t.color == COLORS[i]) }
        Ui.seg(bgToggle, t.background)
        Ui.seg(placeFree, !t.underStamp)
        Ui.seg(placeUnder, t.underStamp)
        dragHint.visibility = if (t.underStamp) View.INVISIBLE else View.VISIBLE
    }

    private fun saveEdits() {
        texts.removeAll { it.text.isBlank() }
        closeEditor()
        refresh()
        val toSave = texts.map { it.copy() }
        Toast.makeText(this, "جارٍ الحفظ…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val full = BitmapFactory.decodeFile(rawPath)
            val ok = full != null && PhotoStore.overwrite(this, uri, full, settings, data, toSave)
            full?.recycle()
            runOnUiThread {
                Toast.makeText(this, if (ok) "تم حفظ الصورة" else "تعذّر حفظ التعديل", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "مشاركة الصورة"))
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage("تحذف هذه الصورة من الألبوم؟")
            .setPositiveButton("حذف") { _, _ ->
                try {
                    contentResolver.delete(uri, null, null)
                    Toast.makeText(this, "انحذفت", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "تعذّر الحذف", Toast.LENGTH_SHORT).show()
                }
                finish()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }
}
