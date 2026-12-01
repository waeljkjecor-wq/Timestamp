package com.personal.timestamp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.roundToInt

/** Live stamp drawn over the camera preview (or a sample in settings). */
class StampOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var settings = StampSettings()
    var data = StampData(System.currentTimeMillis())
    var live = false

    /** width/height of the photo shown under this view (fit-centre). 0 = fill the view. */
    var imageAspect = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        var w = width
        var h = height
        var ox = 0f
        var oy = 0f
        if (imageAspect > 0f && w > 0 && h > 0) {
            val viewAspect = w / h.toFloat()
            if (viewAspect > imageAspect) {
                val nw = (h * imageAspect).roundToInt()
                ox = (w - nw) / 2f
                w = nw
            } else {
                val nh = (w / imageAspect).roundToInt()
                oy = (h - nh) / 2f
                h = nh
            }
        }
        canvas.save()
        canvas.translate(ox, oy)
        StampRenderer.draw(canvas, w, h, settings, data, emptyList(), live)
        canvas.restore()
    }
}

class SquareImageView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : AppCompatImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}

object Ui {
    const val ACCENT = 0xFFFFC83D.toInt()
    private const val OFF_TEXT = 0xFFC9CCD1.toInt()

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun seg(v: TextView, on: Boolean) {
        v.setBackgroundResource(if (on) R.drawable.bg_seg_on else R.drawable.bg_seg_off)
        v.setTextColor(if (on) ACCENT else OFF_TEXT)
    }

    fun swatch(v: View, color: Int, on: Boolean) {
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (on) setStroke(dp(v.context, 3), Color.WHITE) else setStroke(dp(v.context, 1), 0x55FFFFFF)
        }
    }
}
