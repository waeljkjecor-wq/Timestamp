package com.personal.timestamp

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

class SettingsActivity : AppCompatActivity() {

    private val colorValues = intArrayOf(
        0xFFFFC83D.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF9F43.toInt(), 0xFF7CFFB2.toInt()
    )

    private lateinit var s: StampSettings
    private lateinit var sample: StampOverlayView
    private lateinit var positions: List<TextView>
    private lateinit var sizes: List<TextView>
    private lateinit var colors: List<View>
    private lateinit var fmt24: TextView
    private lateinit var fmt12: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        s = Prefs.load(this)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.sampleBox).clipToOutline = true

        sample = findViewById(R.id.sample)
        sample.data = StampData(
            timeMillis = System.currentTimeMillis(),
            lat = 33.31520, lon = 44.36610, altitude = 34.0, accuracy = 4f,
            address = "بغداد، الكرادة"
        )

        positions = listOf(
            findViewById<TextView>(R.id.pos0), findViewById<TextView>(R.id.pos1),
            findViewById<TextView>(R.id.pos2), findViewById<TextView>(R.id.pos3)
        )
        sizes = listOf(
            findViewById<TextView>(R.id.size0), findViewById<TextView>(R.id.size1), findViewById<TextView>(R.id.size2)
        )
        colors = listOf(
            findViewById<View>(R.id.color0), findViewById<View>(R.id.color1),
            findViewById<View>(R.id.color2), findViewById<View>(R.id.color3)
        )
        fmt24 = findViewById(R.id.fmt24)
        fmt12 = findViewById(R.id.fmt12)

        positions.forEachIndexed { i, v -> v.setOnClickListener { s.position = i; changed() } }
        sizes.forEachIndexed { i, v -> v.setOnClickListener { s.size = i; changed() } }
        colors.forEachIndexed { i, v -> v.setOnClickListener { s.color = colorValues[i]; changed() } }
        findViewById<View>(R.id.camSystem).setOnClickListener { s.useSystemCamera = true; changed() }
        findViewById<View>(R.id.camApp).setOnClickListener { s.useSystemCamera = false; changed() }
        fmt24.setOnClickListener { s.use24h = true; changed() }
        fmt12.setOnClickListener { s.use24h = false; changed() }

        bindSwitch(R.id.swDate, s.showDate) { s.showDate = it }
        bindSwitch(R.id.swDay, s.showDay) { s.showDay = it }
        bindSwitch(R.id.swSeconds, s.showSeconds) { s.showSeconds = it }
        bindSwitch(R.id.swCoords, s.showCoords) { s.showCoords = it }
        bindSwitch(R.id.swAddress, s.showAddress) { s.showAddress = it }
        bindSwitch(R.id.swAltitude, s.showAltitude) { s.showAltitude = it }
        bindSwitch(R.id.swNote, s.showNote) { s.showNote = it }
        bindSwitch(R.id.swBg, s.background) { s.background = it }

        val note = findViewById<EditText>(R.id.inputNote)
        note.setText(s.note)
        note.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(t: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(e: Editable?) {
                s.note = e?.toString() ?: ""
                changed()
            }
        })

        refreshUi()
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val sw = findViewById<SwitchCompat>(id)
        sw.isChecked = value
        sw.setOnCheckedChangeListener { _, checked ->
            set(checked)
            changed()
        }
    }

    private fun changed() {
        Prefs.save(this, s)
        refreshUi()
    }

    private fun refreshUi() {
        positions.forEachIndexed { i, v -> Ui.seg(v, s.position == i) }
        sizes.forEachIndexed { i, v -> Ui.seg(v, s.size == i) }
        colors.forEachIndexed { i, v -> Ui.swatch(v, colorValues[i], s.color == colorValues[i]) }
        Ui.seg(findViewById(R.id.camSystem), s.useSystemCamera)
        Ui.seg(findViewById(R.id.camApp), !s.useSystemCamera)
        findViewById<TextView>(R.id.camHint).text = if (s.useSystemCamera)
            "تنفتح كاميرا موبايلك الأساسية بكل معالجتها (HDR والليلي)، وبعد التصوير ينطبع الختم. أعلى جودة."
        else
            "التصوير من داخل التطبيق، وتشوف الختم مباشرة على الشاشة قبل التصوير."
        Ui.seg(fmt24, s.use24h)
        Ui.seg(fmt12, !s.use24h)
        sample.settings = s.copy()
        sample.invalidate()
    }
}
