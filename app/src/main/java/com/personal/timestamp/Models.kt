package com.personal.timestamp

import android.content.Context
import android.graphics.Color
import java.io.Serializable
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** What was true at the moment of the shot. */
data class StampData(
    val timeMillis: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val altitude: Double? = null,
    val accuracy: Float? = null,
    val address: String? = null
) : Serializable

/** Free text the user adds to a photo. Position is a fraction of the image (centre of the text). */
data class CustomText(
    var text: String = "",
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.15f,
    var size: Int = 1,
    var color: Int = Color.WHITE,
    var background: Boolean = true,
    var underStamp: Boolean = false
)

data class StampSettings(
    var position: Int = POS_BOTTOM_RIGHT,
    var size: Int = 1,
    var color: Int = 0xFFFFC83D.toInt(),
    var background: Boolean = false,
    var showDate: Boolean = true,
    var showDay: Boolean = true,
    var showSeconds: Boolean = true,
    var showCoords: Boolean = true,
    var showAddress: Boolean = true,
    var showAltitude: Boolean = false,
    var showNote: Boolean = true,
    var note: String = "",
    var use24h: Boolean = true,
    /** true = take the picture with the phone's own camera app (best quality). */
    var useSystemCamera: Boolean = true
) {
    companion object {
        const val POS_TOP_RIGHT = 0
        const val POS_TOP_LEFT = 1
        const val POS_BOTTOM_RIGHT = 2
        const val POS_BOTTOM_LEFT = 3
    }
}

object Prefs {
    private const val NAME = "stamp_settings"

    fun load(ctx: Context): StampSettings {
        val p = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        val d = StampSettings()
        return StampSettings(
            position = p.getInt("position", d.position),
            size = p.getInt("size", d.size),
            color = p.getInt("color", d.color),
            background = p.getBoolean("background", d.background),
            showDate = p.getBoolean("showDate", d.showDate),
            showDay = p.getBoolean("showDay", d.showDay),
            showSeconds = p.getBoolean("showSeconds", d.showSeconds),
            showCoords = p.getBoolean("showCoords", d.showCoords),
            showAddress = p.getBoolean("showAddress", d.showAddress),
            showAltitude = p.getBoolean("showAltitude", d.showAltitude),
            showNote = p.getBoolean("showNote", d.showNote),
            note = p.getString("note", d.note) ?: "",
            use24h = p.getBoolean("use24h", d.use24h),
            useSystemCamera = p.getBoolean("useSystemCamera", d.useSystemCamera)
        )
    }

    fun save(ctx: Context, s: StampSettings) {
        ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putInt("position", s.position)
            .putInt("size", s.size)
            .putInt("color", s.color)
            .putBoolean("background", s.background)
            .putBoolean("showDate", s.showDate)
            .putBoolean("showDay", s.showDay)
            .putBoolean("showSeconds", s.showSeconds)
            .putBoolean("showCoords", s.showCoords)
            .putBoolean("showAddress", s.showAddress)
            .putBoolean("showAltitude", s.showAltitude)
            .putBoolean("showNote", s.showNote)
            .putString("note", s.note)
            .putBoolean("use24h", s.use24h)
            .putBoolean("useSystemCamera", s.useSystemCamera)
            .apply()
    }
}

class StampLine(val text: String, val scale: Float, val bold: Boolean)

object StampFormat {
    private val DAYS = arrayOf("الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت")

    fun time(s: StampSettings, millis: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val sec = c.get(Calendar.SECOND)
        return if (s.use24h) {
            if (s.showSeconds) String.format(Locale.US, "%02d:%02d:%02d", h, m, sec)
            else String.format(Locale.US, "%02d:%02d", h, m)
        } else {
            val h12 = if (h % 12 == 0) 12 else h % 12
            val suffix = if (h < 12) "ص" else "م"
            val t = if (s.showSeconds) String.format(Locale.US, "%d:%02d:%02d", h12, m, sec)
            else String.format(Locale.US, "%d:%02d", h12, m)
            "$t $suffix"
        }
    }

    fun coords(lat: Double, lon: Double): String = String.format(
        Locale.US, "%.5f° %s   %.5f° %s",
        abs(lat), if (lat >= 0) "N" else "S",
        abs(lon), if (lon >= 0) "E" else "W"
    )

    fun lines(s: StampSettings, d: StampData, extra: List<CustomText>, live: Boolean): List<StampLine> {
        val out = mutableListOf<StampLine>()
        out += StampLine(time(s, d.timeMillis), 1.9f, true)

        val c = Calendar.getInstance().apply { timeInMillis = d.timeMillis }
        val parts = mutableListOf<String>()
        if (s.showDay) parts += DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]
        if (s.showDate) parts += String.format(
            Locale.US, "%02d/%02d/%04d",
            c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR)
        )
        if (parts.isNotEmpty()) out += StampLine(parts.joinToString("  "), 1f, true)

        if (s.showCoords) {
            val lat = d.lat
            val lon = d.lon
            if (lat != null && lon != null) out += StampLine(coords(lat, lon), 0.85f, false)
            else if (live) out += StampLine("جارٍ تحديد الموقع…", 0.85f, false)
        }
        if (s.showAltitude) {
            d.altitude?.let { out += StampLine("الارتفاع: ${it.roundToInt()} م", 0.85f, false) }
        }
        if (s.showAddress) {
            val a = d.address
            if (!a.isNullOrBlank()) out += StampLine(a, 0.85f, false)
        }
        if (s.showNote && s.note.isNotBlank()) out += StampLine(s.note.trim(), 0.85f, false)
        extra.filter { it.text.isNotBlank() }.forEach { out += StampLine(it.text.trim(), 0.95f, true) }
        return out
    }
}
