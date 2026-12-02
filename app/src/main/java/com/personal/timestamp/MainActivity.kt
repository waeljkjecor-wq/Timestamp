package com.personal.timestamp

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationListenerCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS = 10
        private const val STATE_PENDING = "pending_system_file"
        const val EXTRA_LAUNCH_CAMERA = "launch_camera"
        private const val MAX_PIXELS = 30_000_000L
        private val PERMS = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    private lateinit var previewView: PreviewView
    private lateinit var overlay: StampOverlayView
    private lateinit var gpsChip: TextView
    private lateinit var btnFlash: ImageButton
    private lateinit var btnShutter: ImageButton
    private lateinit var thumb: ImageView
    private lateinit var permPanel: View
    private lateinit var zoomRow: View
    private lateinit var zoom1: TextView
    private lateinit var zoom2: TextView
    private lateinit var modeSystem: TextView
    private lateinit var modeApp: TextView

    private var provider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var lensBack = true
    private var flashOn = false
    private var cameraStarted = false
    private var useSystemCamera = true
    private var pendingSystemFile: String? = null

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val bgExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private var locationManager: LocationManager? = null
    @Volatile
    private var lastLocation: Location? = null
    private var lastGeoLocation: Location? = null
    @Volatile
    private var address: String? = null
    private var orientationListener: OrientationEventListener? = null

    private val locationListener = LocationListenerCompat { onLocation(it) }

    private val takeSystemPicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        onSystemPhoto(ok)
    }

    private val ticker = object : Runnable {
        override fun run() {
            overlay.data = currentData()
            overlay.invalidate()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        pendingSystemFile = savedInstanceState?.getString(STATE_PENDING)

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        gpsChip = findViewById(R.id.gpsChip)
        btnFlash = findViewById(R.id.btnFlash)
        btnShutter = findViewById(R.id.btnShutter)
        thumb = findViewById(R.id.thumb)
        permPanel = findViewById(R.id.permPanel)
        zoomRow = findViewById(R.id.zoomRow)
        zoom1 = findViewById(R.id.zoom1)
        zoom2 = findViewById(R.id.zoom2)
        modeSystem = findViewById(R.id.modeSystem)
        modeApp = findViewById(R.id.modeApp)

        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        overlay.live = true
        overlay.imageAspect = 3f / 4f
        thumb.clipToOutline = true

        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        btnFlash.setOnClickListener {
            flashOn = !flashOn
            imageCapture?.flashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
            btnFlash.setImageResource(if (flashOn) R.drawable.ic_flash else R.drawable.ic_flash_off)
        }
        findViewById<View>(R.id.btnFlip).setOnClickListener {
            lensBack = !lensBack
            bindCamera()
        }
        btnShutter.setOnClickListener {
            if (useSystemCamera) captureWithSystemCamera() else captureInApp()
        }
        thumb.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        zoom1.setOnClickListener { setZoom(1f) }
        zoom2.setOnClickListener { setZoom(2f) }
        Ui.seg(zoom1, true)
        Ui.seg(zoom2, false)
        modeSystem.setOnClickListener { setMode(true) }
        modeApp.setOnClickListener { setMode(false) }
        findViewById<View>(R.id.btnAllow).setOnClickListener {
            ActivityCompat.requestPermissions(this, PERMS, REQ_PERMS)
        }

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                imageCapture?.targetRotation = rotation
            }
        }

        useSystemCamera = Prefs.load(this).useSystemCamera
        if (hasCamera()) {
            onPermissionsReady()
            // Phone-camera mode: open the camera straight away, no extra screen.
            if (savedInstanceState == null && useSystemCamera) handler.post { captureWithSystemCamera() }
        } else {
            permPanel.visibility = View.VISIBLE
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_LAUNCH_CAMERA, false) && hasCamera()) {
            if (Prefs.load(this).useSystemCamera) handler.post { captureWithSystemCamera() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING, pendingSystemFile)
    }

    override fun onResume() {
        super.onResume()
        val s = Prefs.load(this)
        overlay.settings = s
        useSystemCamera = s.useSystemCamera
        updateModeUi()
        if (hasCamera()) {
            if (!useSystemCamera && imageCapture == null) startInAppCamera()
            if (useSystemCamera && imageCapture != null) {
                provider?.unbindAll()
                camera = null
                imageCapture = null
            }
        }
        handler.post(ticker)
        orientationListener?.enable()
        if (hasLocation()) startLocation()
        loadLastThumb()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        orientationListener?.disable()
        // While the phone camera is open, keep listening so the photo gets a fresh location.
        if (pendingSystemFile == null) locationManager?.removeUpdates(locationListener)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        bgExecutor.shutdown()
    }

    // ---------- permissions ----------

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (hasCamera()) {
            onPermissionsReady()
            if (hasLocation()) startLocation()
            if (useSystemCamera) handler.post { captureWithSystemCamera() }
        } else {
            Toast.makeText(this, "التطبيق يحتاج إذن الكاميرا حتى يشتغل", Toast.LENGTH_LONG).show()
        }
    }

    private fun onPermissionsReady() {
        permPanel.visibility = View.GONE
        if (!hasLocation()) gpsChip.text = "الموقع غير مسموح"
        if (!useSystemCamera) startInAppCamera()
    }

    /** CameraX is only started when the in-app camera is used. */
    private fun startInAppCamera() {
        if (!cameraStarted) {
            cameraStarted = true
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener({
                val p = future.get()
                provider = p
                val extFuture = ExtensionsManager.getInstanceAsync(this, p)
                extFuture.addListener({
                    extensionsManager = try { extFuture.get() } catch (e: Exception) { null }
                    bindCamera()
                }, ContextCompat.getMainExecutor(this))
            }, ContextCompat.getMainExecutor(this))
        } else {
            bindCamera()
        }
    }

    // ---------- mode ----------

    private fun setMode(system: Boolean) {
        useSystemCamera = system
        val s = Prefs.load(this)
        s.useSystemCamera = system
        Prefs.save(this, s)
        updateModeUi()
        if (system) {
            provider?.unbindAll()
            camera = null
            imageCapture = null
        } else if (hasCamera()) {
            startInAppCamera()
        }
        Toast.makeText(
            this,
            if (system) "التصوير بكاميرا الهاتف — أعلى جودة" else "التصوير من داخل التطبيق",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateModeUi() {
        Ui.seg(modeSystem, useSystemCamera)
        Ui.seg(modeApp, !useSystemCamera)
        val appOnly = if (useSystemCamera) View.GONE else View.VISIBLE
        zoomRow.visibility = appOnly
        btnFlash.visibility = if (useSystemCamera) View.INVISIBLE else View.VISIBLE
        findViewById<View>(R.id.btnFlip).visibility = if (useSystemCamera) View.INVISIBLE else View.VISIBLE
        previewView.visibility = if (useSystemCamera) View.INVISIBLE else View.VISIBLE
        findViewById<View>(R.id.systemHint).visibility = if (useSystemCamera) View.VISIBLE else View.GONE
    }

    // ---------- in-app camera ----------

    @Suppress("DEPRECATION")
    private fun bindCamera() {
        val p = provider ?: return
        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(100)
            .setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
            .build()
        imageCapture = capture

        val base = if (lensBack) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        // Use the phone maker's own processing (Auto / HDR) when the phone offers it.
        var selector = base
        val em = extensionsManager
        if (em != null) {
            for (mode in intArrayOf(ExtensionMode.AUTO, ExtensionMode.HDR)) {
                val available = try { em.isExtensionAvailable(base, mode) } catch (e: Exception) { false }
                if (available) {
                    selector = em.getExtensionEnabledCameraSelector(base, mode)
                    break
                }
            }
        }

        try {
            p.unbindAll()
            camera = p.bindToLifecycle(this, selector, preview, capture)
        } catch (e: Exception) {
            try {
                p.unbindAll()
                camera = p.bindToLifecycle(this, base, preview, capture)
            } catch (e2: Exception) {
                Toast.makeText(this, "تعذّر تشغيل الكاميرا", Toast.LENGTH_LONG).show()
            }
        }
        Ui.seg(zoom1, true)
        Ui.seg(zoom2, false)
    }

    private fun setZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
        Ui.seg(zoom1, ratio == 1f)
        Ui.seg(zoom2, ratio == 2f)
    }

    private fun captureInApp() {
        val ic = imageCapture ?: return
        btnShutter.isEnabled = false
        val data = currentData()
        val settings = Prefs.load(this)
        ic.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val shot: Pair<Bitmap, Int>? = try {
                    Pair(image.toBitmap(), image.imageInfo.rotationDegrees)
                } catch (e: Throwable) {
                    null
                } finally {
                    image.close()
                }
                if (shot == null) {
                    failed()
                    return
                }
                try {
                    finishCapture(rotate(shot.first, shot.second), data, settings)
                } catch (e: Throwable) {
                    failed()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    btnShutter.isEnabled = true
                    Toast.makeText(this@MainActivity, "فشل التصوير، حاول مرة ثانية", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    // ---------- phone's own camera ----------

    private fun captureWithSystemCamera() {
        cleanCache()
        val file = File(cacheDir, "sys_${System.currentTimeMillis()}.jpg")
        pendingSystemFile = file.absolutePath
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        try {
            takeSystemPicture.launch(uri)
        } catch (e: ActivityNotFoundException) {
            pendingSystemFile = null
            Toast.makeText(this, "ما لگيت تطبيق كاميرا، راح نصوّر من داخل التطبيق", Toast.LENGTH_LONG).show()
            setMode(false)
            captureInApp()
        }
    }

    private fun onSystemPhoto(ok: Boolean) {
        val path = pendingSystemFile
        pendingSystemFile = null
        val file = path?.let { File(it) }
        if (!ok || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            return
        }
        btnShutter.isEnabled = false
        val settings = Prefs.load(this)
        val canLocate = hasLocation()
        // Runs on the camera thread so the address lookup (bgExecutor) can still finish meanwhile.
        cameraExecutor.execute {
            try {
                // If the location or the address isn't ready yet, give it up to 3 seconds.
                var waited = 0
                while (canLocate && waited < 3000 &&
                    (lastLocation == null || (settings.showAddress && address == null))
                ) {
                    Thread.sleep(250)
                    waited += 250
                }
                val live = currentData()
                val exif = ExifInterface(file.absolutePath)
                val rotation = exif.rotationDegrees

                // Time: when the photo was really taken (from the photo itself), else now.
                val shotTime = parseExifTime(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                    ?.takeIf { abs(it - live.timeMillis) < 15 * 60_000L }
                    ?: live.timeMillis

                // Location: ours; if we have none yet, the one the camera wrote into the photo.
                val exifLatLong = exif.latLong
                val data = if (live.lat == null && exifLatLong != null) {
                    live.copy(timeMillis = shotTime, lat = exifLatLong[0], lon = exifLatLong[1])
                } else {
                    live.copy(timeMillis = shotTime)
                }

                val bmp = decodeFull(file.absolutePath) ?: throw IllegalStateException("decode")
                finishCapture(rotate(bmp, rotation), data, settings)
            } catch (e: Throwable) {
                failed()
            } finally {
                file.delete()
            }
        }
    }

    private fun parseExifTime(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        return try {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(value.trim())?.time
        } catch (e: Exception) {
            null
        }
    }

    /** Full size, but halves very large photos (e.g. 50/108 MP mode) so the phone doesn't run out of memory. */
    private fun decodeFull(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight / (sample.toLong() * sample) > MAX_PIXELS) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    // ---------- shared ----------

    private fun rotate(bmp: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bmp
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated != bmp) bmp.recycle()
        return rotated
    }

    /** Runs on a background thread: keeps an unstamped copy, saves the stamped photo, opens the preview. */
    private fun finishCapture(bmp: Bitmap, data: StampData, settings: StampSettings) {
        try {
            cleanCache()
            val raw = File(cacheDir, "raw_${data.timeMillis}.jpg")
            FileOutputStream(raw).use { bmp.compress(Bitmap.CompressFormat.JPEG, 98, it) }
            val uri = PhotoStore.save(this, bmp, settings, data, emptyList())
            bmp.recycle()
            runOnUiThread {
                btnShutter.isEnabled = true
                if (uri == null) {
                    Toast.makeText(this, "تعذّر حفظ الصورة", Toast.LENGTH_LONG).show()
                } else {
                    startActivity(
                        Intent(this, PreviewActivity::class.java)
                            .putExtra(PreviewActivity.EXTRA_URI, uri.toString())
                            .putExtra(PreviewActivity.EXTRA_RAW, raw.absolutePath)
                            .putExtra(PreviewActivity.EXTRA_DATA, data)
                    )
                }
            }
        } catch (e: Throwable) {
            failed()
        }
    }

    private fun failed() {
        runOnUiThread {
            btnShutter.isEnabled = true
            Toast.makeText(this, "تعذّر حفظ الصورة", Toast.LENGTH_LONG).show()
        }
    }

    /** Keeps only the newest unstamped originals (used for adding text later). */
    private fun cleanCache() {
        val files = cacheDir.listFiles { f -> f.name.startsWith("raw_") }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(15).forEach { it.delete() }
    }

    // ---------- location ----------

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasLocation()) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        locationManager = lm
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(p)) {
                    lm.getLastKnownLocation(p)?.let { onLocation(it) }
                    lm.requestLocationUpdates(p, 2000L, 0f, locationListener, Looper.getMainLooper())
                }
            } catch (e: Exception) {
                // provider not available on this phone
            }
        }
        if (lastLocation == null) {
            gpsChip.text = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) "جارٍ البحث عن GPS…" else "شغّل الموقع (GPS)"
        }
    }

    private fun onLocation(loc: Location) {
        val prev = lastLocation
        val better = prev == null || loc.accuracy <= prev.accuracy || loc.time - prev.time > 15000L
        if (!better) return
        lastLocation = loc
        gpsChip.text = String.format(Locale.US, "GPS متصل  ± %d م", loc.accuracy.roundToInt())
        val g = lastGeoLocation
        if (g == null || g.distanceTo(loc) > 40f) {
            lastGeoLocation = loc
            geocode(loc)
        }
    }

    private fun geocode(loc: Location) {
        if (!Geocoder.isPresent()) return
        bgExecutor.execute {
            try {
                @Suppress("DEPRECATION")
                val list = Geocoder(this, Locale("ar")).getFromLocation(loc.latitude, loc.longitude, 1)
                val a = list?.firstOrNull()
                if (a != null) {
                    val parts = listOfNotNull(a.locality ?: a.adminArea, a.subLocality, a.thoroughfare)
                        .filter { it.isNotBlank() }
                        .distinct()
                    val text = parts.joinToString("، ")
                    if (text.isNotBlank()) runOnUiThread { address = text }
                }
            } catch (e: Exception) {
                // no internet: coordinates are still written
            }
        }
    }

    private fun currentData(): StampData {
        val l = lastLocation
        return StampData(
            timeMillis = System.currentTimeMillis(),
            lat = l?.latitude,
            lon = l?.longitude,
            altitude = if (l != null && l.hasAltitude()) l.altitude else null,
            accuracy = l?.accuracy,
            address = address
        )
    }

    private fun loadLastThumb() {
        bgExecutor.execute {
            val bmp = try {
                PhotoStore.list(this).firstOrNull()?.let { contentResolver.loadThumbnail(it, Size(200, 200), null) }
            } catch (e: Exception) {
                null
            }
            runOnUiThread { if (bmp != null) thumb.setImageBitmap(bmp) }
        }
    }
}
