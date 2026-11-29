package com.amitutilitysoft.mepcalc

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.roundToInt

/**
 * Compact smooth sparkline rendered inside [CurrencyFragment]'s real-terms card.
 * Plots cumulative relative-PPP change (%) across the selected time window with
 * a faint 0% baseline, gradient fill, glowing terminal dot, left-to-right reveal,
 * and interactive touch scrubbing to inspect any month along the curve.
 */
class RealTermsSparklineView(context: Context) : View(context) {

    private var points: FloatArray = FloatArray(0)
    private var periods: IntArray = IntArray(0)
    private var accentColor: Int = Color.parseColor("#13959B")
    private var isDarkMode: Boolean = false
    private var revealProgress: Float = 1f
    private var revealAnimator: ValueAnimator? = null
    private var scrubIndex: Int = -1

    /** Invoked with `(pct, packedYYYYMM)` while scrubbing, and `(null, null)` on release. */
    var onScrubListener: ((pct: Float?, ym: Int?) -> Unit)? = null

    private val linePath = Path()
    private val fillPath = Path()

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
        pathEffect = DashPathEffect(
            floatArrayOf(3f * resources.displayMetrics.density, 3f * resources.displayMetrics.density),
            0f
        )
    }

    private val scrubLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * resources.displayMetrics.density
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * resources.displayMetrics.density
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setSeries(
        values: FloatArray,
        accent: Int,
        dark: Boolean,
        animate: Boolean = true,
        periodYms: IntArray = IntArray(0)
    ) {
        points = values.copyOf()
        periods = periodYms.copyOf()
        accentColor = accent
        isDarkMode = dark
        scrubIndex = -1
        updatePaints()

        revealAnimator?.cancel()
        revealAnimator = null

        if (animate && points.size >= 2) {
            revealProgress = 0f
            revealAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 360L
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    revealProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            revealProgress = 1f
            invalidate()
        }
    }

    fun setThemeAndAccent(accent: Int, dark: Boolean) {
        accentColor = accent
        isDarkMode = dark
        updatePaints()
        invalidate()
    }

    fun clear() {
        revealAnimator?.cancel()
        revealAnimator = null
        points = FloatArray(0)
        periods = IntArray(0)
        scrubIndex = -1
        invalidate()
    }

    private fun updatePaints() {
        linePaint.color = accentColor
        dotCorePaint.color = accentColor
        dotHaloPaint.color = Color.argb(
            if (isDarkMode) 76 else 56,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor)
        )
        scrubLinePaint.color = Color.argb(
            if (isDarkMode) 140 else 120,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor)
        )
        baselinePaint.color = if (isDarkMode) {
            Color.parseColor("#38FFFFFF")
        } else {
            Color.parseColor("#2A000000")
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val n = points.size
        if (n < 2 || width <= 0) return super.onTouchEvent(event)
        val density = resources.displayMetrics.density
        val padX = 5f * density
        val plotW = (width - padX * 2f).coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val frac = ((event.x - padX) / plotW).coerceIn(0f, 1f)
                val idx = (frac * (n - 1)).roundToInt().coerceIn(0, n - 1)
                if (idx != scrubIndex) {
                    scrubIndex = idx
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val ym = if (idx in periods.indices) periods[idx] else null
                    onScrubListener?.invoke(points[idx], ym)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (scrubIndex != -1) {
                    scrubIndex = -1
                    onScrubListener?.invoke(null, null)
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        revealAnimator?.cancel()
        revealAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = points.size
        if (n < 2 || width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val padX = 5f * density
        val padTop = 5f * density
        val padBottom = 5f * density
        val plotW = (width - padX * 2f).coerceAtLeast(1f)
        val plotH = (height - padTop - padBottom).coerceAtLeast(1f)

        var minVal = 0f
        var maxVal = 0f
        for (v in points) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val span = (maxVal - minVal).let { if (it < 0.5f) 1f else it }
        val padRange = span * 0.12f
        val lo = minVal - padRange
        val hi = maxVal + padRange
        val denom = (hi - lo).coerceAtLeast(1e-4f)

        fun yFor(v: Float): Float = padTop + plotH * (1f - (v - lo) / denom)
        fun xFor(i: Int): Float = padX + plotW * (i.toFloat() / (n - 1).toFloat())

        // Subtle dashed 0% reference line
        val zeroY = yFor(0f)
        canvas.drawLine(padX, zeroY, padX + plotW, zeroY, baselinePaint)

        linePath.rewind()
        fillPath.rewind()

        var prevX = xFor(0)
        var prevY = yFor(points[0])
        linePath.moveTo(prevX, prevY)
        fillPath.moveTo(prevX, padTop + plotH)
        fillPath.lineTo(prevX, prevY)

        for (i in 1 until n) {
            val curX = xFor(i)
            val curY = yFor(points[i])
            val midX = (prevX + curX) * 0.5f
            linePath.cubicTo(midX, prevY, midX, curY, curX, curY)
            fillPath.cubicTo(midX, prevY, midX, curY, curX, curY)
            prevX = curX
            prevY = curY
        }

        fillPath.lineTo(prevX, padTop + plotH)
        fillPath.close()

        val topAlpha = if (isDarkMode) 72 else 52
        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, padTop + plotH,
            Color.argb(topAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
            Color.argb(0, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
            Shader.TileMode.CLAMP
        )

        val clipRight = padX + plotW * revealProgress.coerceIn(0f, 1f) + 6f * density
        val save = canvas.save()
        canvas.clipRect(0f, 0f, clipRight, height.toFloat())
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
        canvas.restoreToCount(save)

        if (scrubIndex in 0 until n) {
            val sx = xFor(scrubIndex)
            val sy = yFor(points[scrubIndex])
            canvas.drawLine(sx, padTop, sx, padTop + plotH, scrubLinePaint)
            dotHaloPaint.alpha = if (isDarkMode) 110 else 86
            dotCorePaint.alpha = 255
            canvas.drawCircle(sx, sy, 6.2f * density, dotHaloPaint)
            canvas.drawCircle(sx, sy, 3.0f * density, dotCorePaint)
        } else if (revealProgress >= 0.92f) {
            val dotAlpha = ((revealProgress - 0.92f) / 0.08f).coerceIn(0f, 1f)
            val endX = xFor(n - 1)
            val endY = yFor(points[n - 1])
            dotHaloPaint.alpha = ((if (isDarkMode) 82 else 60) * dotAlpha).toInt()
            dotCorePaint.alpha = (255 * dotAlpha).toInt()
            canvas.drawCircle(endX, endY, 5.2f * density, dotHaloPaint)
            canvas.drawCircle(endX, endY, 2.5f * density, dotCorePaint)
        }
    }
}
