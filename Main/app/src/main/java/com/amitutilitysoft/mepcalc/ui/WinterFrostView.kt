package com.amitutilitysoft.mepcalc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * Subtle winter frost atmosphere drawn behind the calculator's upper display pane:
 * a soft glacial top sheen plus slow-drifting translucent snow/frost motes that
 * automatically pause when detached or hidden.
 */
class WinterFrostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Flake(
        var xFrac: Float,
        var yFrac: Float,
        val radiusDp: Float,
        val speedFracPerSec: Float,
        val swayAmpDp: Float,
        val swayFreq: Float,
        val phase: Float,
        val baseAlpha: Float
    )

    private val flakes: List<Flake> = List(18) { i ->
        val rng = Random(20261129 + i * 97)
        Flake(
            xFrac = rng.nextFloat(),
            yFrac = rng.nextFloat(),
            radiusDp = 1.1f + rng.nextFloat() * 1.9f,
            speedFracPerSec = 0.018f + rng.nextFloat() * 0.026f,
            swayAmpDp = 4f + rng.nextFloat() * 8f,
            swayFreq = 0.5f + rng.nextFloat() * 0.9f,
            phase = rng.nextFloat() * 6.28318f,
            baseAlpha = 0.14f + rng.nextFloat() * 0.22f
        )
    }

    private var isDarkMode: Boolean = false
    private var lastFrameMs: Long = 0L
    private var elapsedSec: Float = 0f
    private var running: Boolean = false

    private val flakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || visibility != VISIBLE) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameMs).coerceIn(0L, 64L)) / 1000f
            lastFrameMs = now
            elapsedSec += dt
            for (f in flakes) {
                f.yFrac += f.speedFracPerSec * dt
                if (f.yFrac > 1.06f) {
                    f.yFrac = -0.06f
                }
            }
            invalidate()
            postDelayed(this, 33L) // ~30fps: silky for slow drift, ultra-light on battery
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setTheme(dark: Boolean) {
        isDarkMode = dark
        updateSheen()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateSheen()
    }

    private fun updateSheen() {
        if (height <= 0) return
        val topCol = if (isDarkMode) Color.parseColor("#18B8F2FA") else Color.parseColor("#24CFEAF6")
        val midCol = if (isDarkMode) Color.parseColor("#06B8F2FA") else Color.parseColor("#08CFEAF6")
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, height * 0.55f,
            intArrayOf(topCol, midCol, Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startDrift()
    }

    override fun onDetachedFromWindow() {
        stopDrift()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startDrift() else stopDrift()
    }

    private fun startDrift() {
        if (running) return
        running = true
        lastFrameMs = SystemClock.uptimeMillis()
        removeCallbacks(frameTick)
        post(frameTick)
    }

    private fun stopDrift() {
        running = false
        removeCallbacks(frameTick)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Top glacial winter mist sheen
        if (sheenPaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h * 0.55f, sheenPaint)
        }

        val density = resources.displayMetrics.density
        val coreRgb = if (isDarkMode) Color.parseColor("#D8F5FF") else Color.parseColor("#7EB8D8")
        val r = Color.red(coreRgb)
        val g = Color.green(coreRgb)
        val b = Color.blue(coreRgb)

        for (f in flakes) {
            val sway = sin((elapsedSec * f.swayFreq + f.phase).toDouble()).toFloat() * f.swayAmpDp * density
            val cx = (f.xFrac * w + sway).coerceIn(-10f, w + 10f)
            val cy = f.yFrac * h
            // Fade softly near top and bottom edges of the display pane
            val edgeFade = when {
                f.yFrac < 0.12f -> (f.yFrac / 0.12f).coerceIn(0f, 1f)
                f.yFrac > 0.80f -> ((1f - f.yFrac) / 0.20f).coerceIn(0f, 1f)
                else -> 1f
            }
            val alpha = (f.baseAlpha * edgeFade * (if (isDarkMode) 1.0f else 0.85f)).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue

            val rad = f.radiusDp * density
            haloPaint.color = Color.argb((alpha * 70f).toInt(), r, g, b)
            flakePaint.color = Color.argb((alpha * 220f).toInt(), r, g, b)
            canvas.drawCircle(cx, cy, rad * 2.1f, haloPaint)
            canvas.drawCircle(cx, cy, rad, flakePaint)
        }
    }
}
