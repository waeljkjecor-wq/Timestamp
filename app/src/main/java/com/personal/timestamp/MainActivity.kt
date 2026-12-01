package com.personal.timestamp

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS = 10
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
    private lateinit var zoom1: TextView
    private lateinit var zoom2: TextView

    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var lensBack = true
    private var flashOn = false
    private var cameraStarted = false

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val bgExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private var locationManager: LocationManager? = null
    private var lastLocation: Location? = null
    private var lastGeoLocation: Location? = null
    private var address: String? = null
    private var orientationListener: OrientationEventListener? = null

    private val locationListener = LocationListenerCompat { onLocation(it) }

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

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        gpsChip = findViewById(R.id.gpsChip)
        btnFlash = findViewById(R.id.btnFlash)
        btnShutter = findViewById(R.id.btnShutter)
        thumb = findViewById(R.id.thumb)
        permPanel = findViewById(R.id.permPanel)
        zoom1 = findViewById(R.id.zoom1)
        zoom2 = findViewById(R.id.zoom2)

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
        btnShutter.setOnClickListener { capture() }
        thumb.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        zoom1.setOnClickListener { setZoom(1f) }
        zoom2.setOnClickListener { setZoom(2f) }
        Ui.seg(zoom1, true)
        Ui.seg(zoom2, false)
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

        if (hasCamera()) onPermissionsReady() else permPanel.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        overlay.settings = Prefs.load(this)
        handler.post(ticker)
        orientationListener?.enable()
        if (hasLocation()) startLocation()
        loadLastThumb()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        orientationListener?.disable()
        locationManager?.removeUpdates(locationListener)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        bgExecutor.shutdown()
    }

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
        } else {
            Toast.makeText(this, "التطبيق يحتاج إذن الكاميرا حتى يشتغل", Toast.LENGTH_LONG).show()
        }
    }

    private fun onPermissionsReady() {
        permPanel.visibility = View.GONE
        if (!hasLocation()) gpsChip.text = "الموقع غير مسموح"
        if (!cameraStarted) {
            cameraStarted = true
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener({
                provider = future.get()
                bindCamera()
            }, ContextCompat.getMainExecutor(this))
        }
    }

    @Suppress("DEPRECATION")
    private fun bindCamera() {
        val p = provider ?: return
        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
            .build()
        imageCapture = capture
        val selector = if (lensBack) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        try {
            p.unbindAll()
            camera = p.bindToLifecycle(this, selector, preview, capture)
            Ui.seg(zoom1, true)
            Ui.seg(zoom2, false)
        } catch (e: Exception) {
            Toast.makeText(this, "تعذّر تشغيل الكاميرا", Toast.LENGTH_LONG).show()
        }
    }

    private fun setZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
        Ui.seg(zoom1, ratio == 1f)
        Ui.seg(zoom2, ratio == 2f)
    }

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

    private fun capture() {
        val ic = imageCapture ?: return
        btnShutter.isEnabled = false
        val data = currentData()
        val settings = Prefs.load(this)
        ic.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rotation = image.imageInfo.rotationDegrees
                var bmp: Bitmap = image.toBitmap()
                image.close()
                try {
                    if (rotation != 0) {
                        val m = Matrix().apply { postRotate(rotation.toFloat()) }
                        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                        if (rotated != bmp) bmp.recycle()
                        bmp = rotated
                    }
                    cleanCache()
                    val raw = File(cacheDir, "raw_${data.timeMillis}.jpg")
                    FileOutputStream(raw).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    val uri = PhotoStore.save(this@MainActivity, bmp, settings, data, emptyList())
                    bmp.recycle()
                    runOnUiThread {
                        btnShutter.isEnabled = true
                        if (uri == null) {
                            Toast.makeText(this@MainActivity, "تعذّر حفظ الصورة", Toast.LENGTH_LONG).show()
                        } else {
                            startActivity(
                                Intent(this@MainActivity, PreviewActivity::class.java)
                                    .putExtra(PreviewActivity.EXTRA_URI, uri.toString())
                                    .putExtra(PreviewActivity.EXTRA_RAW, raw.absolutePath)
                                    .putExtra(PreviewActivity.EXTRA_DATA, data)
                            )
                        }
                    }
                } catch (e: Throwable) {
                    runOnUiThread {
                        btnShutter.isEnabled = true
                        Toast.makeText(this@MainActivity, "تعذّر حفظ الصورة", Toast.LENGTH_LONG).show()
                    }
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

    /** Keeps only the newest unstamped originals (used for adding text later). */
    private fun cleanCache() {
        val files = cacheDir.listFiles { f -> f.name.startsWith("raw_") }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(15).forEach { it.delete() }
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
