package com.luiz.amscores

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/** Mostra a foto e 4 bolinhas (uma por slot do AMS). Toque/arraste para mover. */
class SpotView(context: Context) : View(context) {

    var bitmap: Bitmap? = null
        set(value) {
            field = value
            resetPoints()
            invalidate()
        }

    var onChanged: (() -> Unit)? = null

    private val pts = Array(4) { PointF(0.125f + it * 0.25f, 0.5f) }
    private var active = -1
    private val dest = RectF()
    private val d = resources.displayMetrics.density
    private val radius = 18 * d

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * d; color = Color.WHITE
    }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 6 * d; color = Color.BLACK
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 16 * d; textAlign = Paint.Align.CENTER
        setShadowLayer(3 * d, 0f, 0f, Color.BLACK)
    }

    private fun resetPoints() {
        for (i in 0..3) pts[i].set(0.125f + i * 0.25f, 0.5f)
    }

    private fun computeDest() {
        val b = bitmap ?: return
        val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * s
        val h = b.height * s
        val l = (width - w) / 2
        val t = (height - h) / 2
        dest.set(l, t, l + w, t + h)
    }

    override fun onDraw(c: Canvas) {
        val b = bitmap ?: return
        computeDest()
        c.drawBitmap(b, null, dest, null)
        for (i in 0..3) {
            val x = dest.left + pts[i].x * dest.width()
            val y = dest.top + pts[i].y * dest.height()
            c.drawCircle(x, y, radius, outline)
            c.drawCircle(x, y, radius, ring)
            c.drawText("${i + 1}", x, y - radius - 4 * d, label)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bitmap == null) return false
        computeDest()
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                var best = 0
                var bd = Float.MAX_VALUE
                for (i in 0..3) {
                    val x = dest.left + pts[i].x * dest.width()
                    val y = dest.top + pts[i].y * dest.height()
                    val dist = Math.hypot((e.x - x).toDouble(), (e.y - y).toDouble()).toFloat()
                    if (dist < bd) { bd = dist; best = i }
                }
                active = best
                parent?.requestDisallowInterceptTouchEvent(true)
                move(e)
            }
            MotionEvent.ACTION_MOVE -> if (active >= 0) move(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = -1
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun move(e: MotionEvent) {
        pts[active].set(
            ((e.x - dest.left) / dest.width()).coerceIn(0f, 1f),
            ((e.y - dest.top) / dest.height()).coerceIn(0f, 1f)
        )
        invalidate()
        onChanged?.invoke()
    }

    /** Cor média (RGB) ao redor da bolinha do slot [i]. */
    fun sample(i: Int): Int {
        val b = bitmap ?: return Color.GRAY
        val cx = (pts[i].x * (b.width - 1)).toInt()
        val cy = (pts[i].y * (b.height - 1)).toInt()
        val r = maxOf(4, b.width / 120)
        var rs = 0L; var gs = 0L; var bs = 0L; var n = 0L
        for (y in (cy - r).coerceAtLeast(0)..(cy + r).coerceAtMost(b.height - 1)) {
            for (x in (cx - r).coerceAtLeast(0)..(cx + r).coerceAtMost(b.width - 1)) {
                val p = b.getPixel(x, y)
                rs += Color.red(p); gs += Color.green(p); bs += Color.blue(p); n++
            }
        }
        if (n == 0L) return Color.GRAY
        return Color.rgb((rs / n).toInt(), (gs / n).toInt(), (bs / n).toInt())
    }
}
