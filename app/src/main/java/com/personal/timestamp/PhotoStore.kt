package com.personal.timestamp

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Saving to / reading from the phone gallery, album "Timestamp". */
object PhotoStore {
    const val FOLDER = "Pictures/Timestamp"
    const val JPEG_QUALITY = 97

    fun render(base: Bitmap, s: StampSettings, d: StampData, texts: List<CustomText>): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        StampRenderer.draw(Canvas(out), out.width, out.height, s, d, texts)
        return out
    }

    fun save(ctx: Context, base: Bitmap, s: StampSettings, d: StampData, texts: List<CustomText>): Uri? {
        val out = render(base, s, d, texts)
        val resolver = ctx.contentResolver
        val name = "TS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(d.timeMillis)) + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Images.Media.DATE_TAKEN, d.timeMillis)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            out.recycle()
            return null
        }
        try {
            resolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            writeExif(ctx, uri, d)
        } finally {
            out.recycle()
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }
        return uri
    }

    fun overwrite(ctx: Context, uri: Uri, base: Bitmap, s: StampSettings, d: StampData, texts: List<CustomText>): Boolean {
        val out = render(base, s, d, texts)
        return try {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use { out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            writeExif(ctx, uri, d)
            true
        } catch (e: Exception) {
            false
        } finally {
            out.recycle()
        }
    }

    private fun writeExif(ctx: Context, uri: Uri, d: StampData) {
        try {
            ctx.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                val lat = d.lat
                val lon = d.lon
                if (lat != null && lon != null) exif.setLatLong(lat, lon)
                d.altitude?.let { exif.setAltitude(it) }
                val stamp = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(d.timeMillis))
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, stamp)
                exif.setAttribute(ExifInterface.TAG_DATETIME, stamp)
                exif.saveAttributes()
            }
        } catch (e: Exception) {
            // The stamp is already burnt into the picture; EXIF is a bonus.
        }
    }

    fun list(ctx: Context): List<Uri> {
        val out = mutableListOf<Uri>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("$FOLDER%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            while (c.moveToNext()) out += ContentUris.withAppendedId(collection, c.getLong(idCol))
        }
        return out
    }

    /** Decodes a file so that its longer side is at most [maxSide]. */
    fun decodeScaled(path: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val longSide = max(bounds.outWidth, bounds.outHeight)
        if (longSide <= 0) return null
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        val decoded = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = maxSide.toFloat() / max(decoded.width, decoded.height)
        if (scale >= 1f) return decoded
        val scaled = Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt(), true
        )
        if (scaled != decoded) decoded.recycle()
        return scaled
    }
}
