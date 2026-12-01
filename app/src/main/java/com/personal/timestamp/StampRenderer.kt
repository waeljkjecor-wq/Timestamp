package com.personal.timestamp

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the stamp (and any free text) onto a canvas of size w×h.
 * All sizes are relative to the shorter side, so the live preview,
 * the edit preview and the full-size photo look the same.
 */
object StampRenderer {

    private fun stampBase(size: Int, short: Float) = short * when (size) {
        0 -> 0.026f
        2 -> 0.044f
        else -> 0.034f
    }

    private fun freeBase(size: Int, short: Float) = short * when (size) {
        0 -> 0.040f
        2 -> 0.075f
        else -> 0.055f
    }

    fun draw(
        canvas: Canvas, w: Int, h: Int,
        s: StampSettings, d: StampData, texts: List<CustomText>,
        live: Boolean = false
    ) {
        if (w <= 0 || h <= 0) return
        val short = min(w, h).toFloat()
        val base = stampBase(s.size, short)
        val margin = short * 0.035f
        val maxWidth = (w * 0.9f).toInt()

        val lines = StampFormat.lines(s, d, texts.filter { it.underStamp }, live)
        val layouts = lines.map { make(it.text, base * it.scale, s.color, it.bold, !s.background, maxWidth) }
        if (layouts.isNotEmpty()) {
            val blockW = layouts.maxOf { lineWidth(it) }
            val blockH = layouts.sumOf { it.height }.toFloat()
            val right = s.position == StampSettings.POS_TOP_RIGHT || s.position == StampSettings.POS_BOTTOM_RIGHT
            val top = s.position == StampSettings.POS_TOP_RIGHT || s.position == StampSettings.POS_TOP_LEFT
            val x0 = if (right) w - margin - blockW else margin
            val y0 = if (top) margin else h - margin - blockH

            if (s.background) {
                val pad = base * 0.5f
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
                canvas.drawRoundRect(RectF(x0 - pad, y0 - pad, x0 + blockW + pad, y0 + blockH + pad), pad, pad, p)
            }

            var y = y0
            for (l in layouts) {
                val lw = lineWidth(l)
                val lx = if (right) x0 + blockW - lw else x0
                drawLayout(canvas, l, lx, y)
                y += l.height
            }
        }

        for (t in texts) {
            if (t.underStamp || t.text.isBlank()) continue
            val size = freeBase(t.size, short)
            val l = make(t.text.trim(), size, t.color, true, !t.background, maxWidth)
            val lw = lineWidth(l)
            val cx = t.xFrac * w
            val cy = t.yFrac * h
            val lx = cx - lw / 2f
            val ly = cy - l.height / 2f
            if (t.background) {
                val padX = size * 0.5f
                val padY = size * 0.25f
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C000000.toInt() }
                canvas.drawRoundRect(RectF(lx - padX, ly - padY, lx + lw + padX, ly + l.height + padY), size * 0.35f, size * 0.35f, p)
            }
            drawLayout(canvas, l, lx, ly)
        }
    }

    /** Lays the text out in a box exactly as wide as its widest line (centred lines inside). */
    private fun make(text: String, size: Float, color: Int, bold: Boolean, shadow: Boolean, maxWidth: Int): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (shadow) setShadowLayer(max(size * 0.12f, 1f), 0f, size * 0.05f, 0xE6000000.toInt())
        }
        val desired = text.split('\n').maxOf { ceil(Layout.getDesiredWidth(it, p)).toInt() }
        val width = desired.coerceIn(1, max(1, maxWidth))
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
    }

    private fun lineWidth(l: StaticLayout): Float = l.width.toFloat()

    private fun drawLayout(canvas: Canvas, l: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        l.draw(canvas)
        canvas.restore()
    }
}
