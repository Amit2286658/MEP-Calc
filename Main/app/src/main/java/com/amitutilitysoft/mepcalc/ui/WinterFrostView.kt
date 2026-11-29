package com.amitutilitysoft.mepcalc

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class LightAtmosphere(val key: String, val label: String) {
    WINDY_LEAVES("windy_leaves", "Windy Leaves"),
    SUNNY_FLARES("sunny_flares", "Sunny Flares");

    companion object {
        fun fromKey(key: String?): LightAtmosphere =
            values().firstOrNull { it.key == key } ?: WINDY_LEAVES
    }
}

enum class DarkAtmosphere(val key: String, val label: String) {
    WINTER_SNOW("winter_snow", "Winter Night"),
    RAINING_NIGHT("raining_night", "Raining Night"),
    MOON_NIGHT("moon_night", "Moonlit Night");

    companion object {
        fun fromKey(key: String?): DarkAtmosphere =
            values().firstOrNull { it.key == key } ?: WINTER_SNOW
    }
}

/**
 * Full-screen non-intrusive ambient atmosphere canvas living behind the calculator.
 * Renders crisp, accent-tinted particles in open areas and automatically renders a
 * live soft-blurred pass underneath the frosted [keypadSheet] (and any translucent cards).
 */
class WinterFrostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Particle(
        var xFrac: Float,
        var yFrac: Float,
        val sizeDp: Float,
        val speedX: Float,
        val speedY: Float,
        val swayAmpDp: Float,
        val swayFreq: Float,
        val phase: Float,
        var angleDeg: Float,
        val spinDegPerSec: Float,
        val baseAlpha: Float,
        val variant: Int
    )

    private val snowParticles: List<Particle> = List(24) { i ->
        val r = Random(20261129 + i * 97)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 1.4f + r.nextFloat() * 2.4f,
            speedX = 0f, speedY = 0.016f + r.nextFloat() * 0.024f,
            swayAmpDp = 5f + r.nextFloat() * 9f, swayFreq = 0.45f + r.nextFloat() * 0.85f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = r.nextFloat() * 360f, spinDegPerSec = (r.nextFloat() - 0.5f) * 28f,
            baseAlpha = 0.16f + r.nextFloat() * 0.24f,
            variant = i % 3
        )
    }

    private val rainParticles: List<Particle> = List(30) { i ->
        val r = Random(77123 + i * 61)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 12f + r.nextFloat() * 14f, // streak length
            speedX = -0.055f - r.nextFloat() * 0.025f,
            speedY = 0.34f + r.nextFloat() * 0.22f,
            swayAmpDp = 0f, swayFreq = 0f, phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = 0.14f + r.nextFloat() * 0.20f,
            variant = i % 2
        )
    }

    private val starParticles: List<Particle> = List(22) { i ->
        val r = Random(99411 + i * 43)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat() * 0.82f,
            sizeDp = 0.9f + r.nextFloat() * 1.5f,
            speedX = 0f, speedY = 0f,
            swayAmpDp = 0f, swayFreq = 0.7f + r.nextFloat() * 1.6f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = 0.14f + r.nextFloat() * 0.26f,
            variant = i % 2
        )
    }

    private val leafParticles: List<Particle> = List(9) { i ->
        val r = Random(31415 + i * 131)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 6.5f + r.nextFloat() * 4.5f,
            speedX = 0.055f + r.nextFloat() * 0.045f,
            speedY = 0.022f + r.nextFloat() * 0.024f,
            swayAmpDp = 9f + r.nextFloat() * 12f, swayFreq = 0.8f + r.nextFloat() * 1.0f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = r.nextFloat() * 360f, spinDegPerSec = 26f + r.nextFloat() * 48f,
            baseAlpha = 0.15f + r.nextFloat() * 0.16f,
            variant = i % 2
        )
    }

    private val flareParticles: List<Particle> = List(14) { i ->
        val r = Random(55109 + i * 89)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = if (i < 6) 14f + r.nextFloat() * 24f else 2f + r.nextFloat() * 3.5f,
            speedX = -0.008f - r.nextFloat() * 0.010f,
            speedY = 0.008f + r.nextFloat() * 0.012f,
            swayAmpDp = 6f + r.nextFloat() * 8f, swayFreq = 0.35f + r.nextFloat() * 0.5f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = if (i < 6) 0.07f + r.nextFloat() * 0.07f else 0.14f + r.nextFloat() * 0.16f,
            variant = if (i < 6) 0 else 1
        )
    }

    private var isDarkMode: Boolean = false
    private var atmosphereEnabled: Boolean = true
    private var lightMode: LightAtmosphere = LightAtmosphere.WINDY_LEAVES
    private var darkMode: DarkAtmosphere = DarkAtmosphere.WINTER_SNOW
    private var accentColor: Int = Color.parseColor("#26B8C4")
    private var keypadTarget: View? = null

    private var lastFrameMs: Long = 0L
    private var elapsedSec: Float = 0f
    private var running: Boolean = false

    private val density = resources.displayMetrics.density
    private val blurRadiusPx = 9f * density
    private val keypadBlurFilter = BlurMaskFilter(blurRadiusPx, BlurMaskFilter.Blur.NORMAL)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val leafPath = Path()
    private val windPath = Path()
    private val keypadRect = RectF()
    private val keypadPath = Path()
    private val selfLoc = IntArray(2)
    private val targetLoc = IntArray(2)

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || visibility != VISIBLE || !atmosphereEnabled) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameMs).coerceIn(0L, 64L)) / 1000f
            lastFrameMs = now
            elapsedSec += dt
            stepParticles(dt)
            invalidate()
            postDelayed(this, 33L)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Software layer allows BlurMaskFilter inside the keypad-blur clipped pass on all GPUs.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setKeypadBlurTarget(view: View?) {
        keypadTarget = view
        invalidate()
    }

    fun configure(
        dark: Boolean,
        enabled: Boolean,
        light: LightAtmosphere,
        darkStyle: DarkAtmosphere,
        accent: Int
    ) {
        isDarkMode = dark
        atmosphereEnabled = enabled
        lightMode = light
        darkMode = darkStyle
        accentColor = accent
        visibility = if (enabled) VISIBLE else GONE
        updateSheen()
        if (enabled && isAttachedToWindow) startDrift() else stopDrift()
        invalidate()
    }

    fun setTheme(dark: Boolean) {
        isDarkMode = dark
        accentColor = Color.parseColor(if (dark) "#26B8C4" else "#E0867A")
        updateSheen()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateSheen()
    }

    private fun updateSheen() {
        if (height <= 0) return
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        val topAlpha = if (isDarkMode) 22 else 20
        val midAlpha = if (isDarkMode) 7 else 6
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, height * 0.48f,
            intArrayOf(Color.argb(topAlpha, r, g, b), Color.argb(midAlpha, r, g, b), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (atmosphereEnabled) startDrift()
    }

    override fun onDetachedFromWindow() {
        stopDrift()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow && atmosphereEnabled) startDrift() else stopDrift()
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

    private fun stepParticles(dt: Float) {
        if (isDarkMode) {
            when (darkMode) {
                DarkAtmosphere.WINTER_SNOW -> {
                    for (p in snowParticles) {
                        p.yFrac += p.speedY * dt
                        p.angleDeg = (p.angleDeg + p.spinDegPerSec * dt) % 360f
                        if (p.yFrac > 1.06f) p.yFrac = -0.06f
                    }
                }
                DarkAtmosphere.RAINING_NIGHT -> {
                    for (p in rainParticles) {
                        p.xFrac += p.speedX * dt
                        p.yFrac += p.speedY * dt
                        if (p.yFrac > 1.08f) {
                            p.yFrac = -0.08f
                            p.xFrac = (p.xFrac + 1.25f) % 1.15f
                        }
                        if (p.xFrac < -0.1f) p.xFrac += 1.2f
                    }
                }
                DarkAtmosphere.MOON_NIGHT -> {
                    // Stars twinkle via elapsedSec; mist drifts gently via elapsedSec
                }
            }
        } else {
            when (lightMode) {
                LightAtmosphere.WINDY_LEAVES -> {
                    for (p in leafParticles) {
                        p.xFrac += p.speedX * dt
                        p.yFrac += p.speedY * dt
                        p.angleDeg = (p.angleDeg + p.spinDegPerSec * dt) % 360f
                        if (p.xFrac > 1.12f) {
                            p.xFrac = -0.12f
                            p.yFrac = (p.yFrac + 0.37f) % 0.95f
                        }
                        if (p.yFrac > 1.08f) p.yFrac = -0.08f
                    }
                }
                LightAtmosphere.SUNNY_FLARES -> {
                    for (p in flareParticles) {
                        p.xFrac += p.speedX * dt
                        p.yFrac += p.speedY * dt
                        if (p.xFrac < -0.12f) p.xFrac = 1.12f
                        if (p.yFrac > 1.12f) p.yFrac = -0.12f
                    }
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!atmosphereEnabled || width <= 0 || height <= 0) return

        val w = width.toFloat()
        val h = height.toFloat()

        // 1. Subtle top atmospheric sheen
        if (sheenPaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h * 0.48f, sheenPaint)
        }

        // Compute keypadSheet bounds for live-blurred rendering beneath the frosted keypad
        val kp = keypadTarget
        var hasKeypadBlurRegion = false
        if (kp != null && kp.isShown && kp.width > 0 && kp.height > 0) {
            getLocationInWindow(selfLoc)
            kp.getLocationInWindow(targetLoc)
            val l = (targetLoc[0] - selfLoc[0]).toFloat()
            val t = (targetLoc[1] - selfLoc[1]).toFloat()
            val r = l + kp.width
            val b = t + kp.height
            keypadRect.set(l, t, r, b)
            keypadPath.rewind()
            val corner = 28f * density
            keypadPath.addRoundRect(keypadRect, corner, corner, Path.Direction.CW)
            hasKeypadBlurRegion = true
        }

        if (hasKeypadBlurRegion) {
            // Sharp pass outside the keypad sheet (full clarity behind the display)
            val saveSharp = canvas.save()
            @Suppress("DEPRECATION")
            canvas.clipPath(keypadPath, android.graphics.Region.Op.DIFFERENCE)
            drawActiveScene(canvas, w, h, blurred = false)
            canvas.restoreToCount(saveSharp)

            // Live-blurred pass directly underneath the frosted keypad sheet
            val saveBlur = canvas.save()
            canvas.clipPath(keypadPath)
            drawActiveScene(canvas, w, h, blurred = true)
            canvas.restoreToCount(saveBlur)
        } else {
            drawActiveScene(canvas, w, h, blurred = false)
        }
    }

    private fun drawActiveScene(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        fillPaint.maskFilter = if (blurred) keypadBlurFilter else null
        strokePaint.maskFilter = if (blurred) keypadBlurFilter else null
        fillPaint.shader = null
        strokePaint.shader = null

        if (isDarkMode) {
            when (darkMode) {
                DarkAtmosphere.WINTER_SNOW -> drawWinterSnow(canvas, w, h, blurred)
                DarkAtmosphere.RAINING_NIGHT -> drawRainingNight(canvas, w, h, blurred)
                DarkAtmosphere.MOON_NIGHT -> drawMoonNight(canvas, w, h, blurred)
            }
        } else {
            when (lightMode) {
                LightAtmosphere.WINDY_LEAVES -> drawWindyLeaves(canvas, w, h, blurred)
                LightAtmosphere.SUNNY_FLARES -> drawSunnyFlares(canvas, w, h, blurred)
            }
        }
        fillPaint.maskFilter = null
        strokePaint.maskFilter = null
    }

    private fun drawWinterSnow(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        val iceCol = Color.parseColor("#D8F5FF")
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val ir = Color.red(iceCol); val ig = Color.green(iceCol); val ib = Color.blue(iceCol)
        val boost = if (blurred) 1.35f else 1f

        for (p in snowParticles) {
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = (p.xFrac * w + sway).coerceIn(-12f, w + 12f)
            val cy = p.yFrac * h
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.55f)
            val r = if (p.variant == 0) ar else ir
            val g = if (p.variant == 0) ag else ig
            val b = if (p.variant == 0) ab else ib
            val rad = p.sizeDp * density

            if (p.variant == 2 && !blurred) {
                // Delicate 6-point snowflake crystal
                strokePaint.strokeWidth = 0.9f * density
                strokePaint.color = Color.argb((a * 220f).toInt(), r, g, b)
                val arm = rad * 1.45f
                val save = canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(p.angleDeg)
                for (k in 0 until 3) {
                    val ang = k * Math.PI / 3.0
                    val dx = (cos(ang) * arm).toFloat()
                    val dy = (sin(ang) * arm).toFloat()
                    canvas.drawLine(-dx, -dy, dx, dy, strokePaint)
                }
                canvas.restoreToCount(save)
            } else {
                fillPaint.color = Color.argb((a * 75f).toInt(), r, g, b)
                canvas.drawCircle(cx, cy, rad * 2.1f, fillPaint)
                fillPaint.color = Color.argb((a * 220f).toInt(), r, g, b)
                canvas.drawCircle(cx, cy, rad, fillPaint)
            }
        }
    }

    private fun drawRainingNight(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val sr = 186; val sg = 224; val sb = 236
        val boost = if (blurred) 1.3f else 1f
        strokePaint.strokeWidth = (if (blurred) 2.2f else 1.15f) * density

        for (p in rainParticles) {
            val x = p.xFrac * w
            val y = p.yFrac * h
            val len = p.sizeDp * density
            val dx = -len * 0.20f
            val dy = len
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.5f)
            val r = if (p.variant == 0) ar else sr
            val g = if (p.variant == 0) ag else sg
            val b = if (p.variant == 0) ab else sb
            strokePaint.color = Color.argb((a * 220f).toInt(), r, g, b)
            canvas.drawLine(x, y, x + dx, y + dy, strokePaint)
        }

        // Subtle occasional rain splash ripples near bottom
        for (i in 0 until 4) {
            val cycle = ((elapsedSec * 0.55f + i * 0.27f) % 1f)
            val rx = (0.16f + i * 0.22f + sin(i * 3.1).toFloat() * 0.04f) * w
            val ry = (0.86f + (i % 2) * 0.06f) * h
            val rad = (4f + cycle * 16f) * density
            val alpha = ((1f - cycle) * 0.20f * boost).coerceIn(0f, 0.4f)
            strokePaint.strokeWidth = 1f * density
            strokePaint.color = Color.argb((alpha * 255f).toInt(), ar, ag, ab)
            canvas.drawOval(rx - rad, ry - rad * 0.35f, rx + rad, ry + rad * 0.35f, strokePaint)
        }
    }

    private fun drawMoonNight(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val boost = if (blurred) 1.25f else 1f

        // Soft glowing crescent moon in the upper-left area
        val mx = w * 0.17f
        val my = h * 0.14f
        val mr = 22f * density
        fillPaint.shader = RadialGradient(
            mx, my, mr * 3.2f,
            intArrayOf(
                Color.argb((38 * boost).toInt().coerceAtMost(90), ar, ag, ab),
                Color.argb((14 * boost).toInt().coerceAtMost(45), 220, 240, 250),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(mx, my, mr * 3.2f, fillPaint)
        fillPaint.shader = null

        val moonLayer = canvas.saveLayer(mx - mr * 1.4f, my - mr * 1.4f, mx + mr * 1.4f, my + mr * 1.4f, null)
        fillPaint.color = Color.argb(if (blurred) 90 else 135, 232, 244, 252)
        canvas.drawCircle(mx, my, mr, fillPaint)
        val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
            color = Color.BLACK
        }
        canvas.drawCircle(mx + mr * 0.42f, my - mr * 0.18f, mr * 0.88f, cutoutPaint)
        canvas.restoreToCount(moonLayer)

        // Gently twinkling stars
        for (s in starParticles) {
            val twinkle = 0.45f + 0.55f * sin((elapsedSec * s.swayFreq + s.phase).toDouble()).toFloat()
            val a = (s.baseAlpha * twinkle * boost).coerceIn(0f, 0.55f)
            val r = if (s.variant == 0) ar else 225
            val g = if (s.variant == 0) ag else 242
            val b = if (s.variant == 0) ab else 252
            fillPaint.color = Color.argb((a * 230f).toInt(), r, g, b)
            canvas.drawCircle(s.xFrac * w, s.yFrac * h, s.sizeDp * density, fillPaint)
        }

        // Slow drifting translucent mist wisps
        for (i in 0 until 3) {
            val drift = ((elapsedSec * (0.012f + i * 0.004f) + i * 0.34f) % 1.4f) - 0.2f
            val cx = drift * w
            val cy = (0.28f + i * 0.24f) * h
            val rw = (90f + i * 32f) * density
            val rh = (18f + i * 6f) * density
            fillPaint.color = Color.argb((14 * boost).toInt().coerceAtMost(40), ar, ag, ab)
            canvas.drawOval(cx - rw, cy - rh, cx + rw, cy + rh, fillPaint)
        }
    }

    private fun drawWindyLeaves(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val sageR = 110; val sageG = 162; val sageB = 158
        val boost = if (blurred) 1.3f else 1f

        // Gentle sweeping breeze ribbons
        strokePaint.strokeWidth = (if (blurred) 2.5f else 1.2f) * density
        for (i in 0 until 3) {
            val prog = ((elapsedSec * (0.12f + i * 0.03f) + i * 0.33f) % 1.35f) - 0.18f
            val startX = prog * w - 90f * density
            val endX = prog * w + 70f * density
            val baseY = (0.18f + i * 0.26f) * h
            val wave = sin((elapsedSec * 1.4f + i * 2.1f).toDouble()).toFloat() * 10f * density
            val fade = sin((prog.coerceIn(0f, 1f) * Math.PI)).toFloat()
            val alpha = (0.14f * fade * boost).coerceIn(0f, 0.35f)
            strokePaint.color = Color.argb((alpha * 255f).toInt(), ar, ag, ab)
            windPath.rewind()
            windPath.moveTo(startX, baseY)
            windPath.quadTo((startX + endX) * 0.5f, baseY - wave, endX, baseY + wave * 0.4f)
            canvas.drawPath(windPath, strokePaint)
        }

        // Occasional tumbling accent-tinted leaves
        for (p in leafParticles) {
            val swayY = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = p.xFrac * w
            val cy = p.yFrac * h + swayY
            val sz = p.sizeDp * density
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.45f)
            val r = if (p.variant == 0) ar else sageR
            val g = if (p.variant == 0) ag else sageG
            val b = if (p.variant == 0) ab else sageB

            val save = canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(p.angleDeg)
            val tilt = 0.65f + 0.35f * cos((elapsedSec * 2.1f + p.phase).toDouble()).toFloat()
            canvas.scale(1f, tilt)

            leafPath.rewind()
            leafPath.moveTo(-sz, 0f)
            leafPath.quadTo(0f, -sz * 0.65f, sz, 0f)
            leafPath.quadTo(0f, sz * 0.65f, -sz, 0f)
            leafPath.close()

            fillPaint.color = Color.argb((a * 220f).toInt(), r, g, b)
            canvas.drawPath(leafPath, fillPaint)
            if (!blurred) {
                strokePaint.strokeWidth = 0.8f * density
                strokePaint.color = Color.argb((a * 160f).toInt(), 255, 255, 255)
                canvas.drawLine(-sz * 0.7f, 0f, sz * 0.7f, 0f, strokePaint)
            }
            canvas.restoreToCount(save)
        }
    }

    private fun drawSunnyFlares(canvas: Canvas, w: Float, h: Float, blurred: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val sunR = 246; val sunG = 196; val sunB = 128
        val boost = if (blurred) 1.25f else 1f

        // Warm soft sun glow anchored at upper-right
        val sx = w * 0.88f
        val sy = h * 0.08f
        val pulse = 0.92f + 0.08f * sin((elapsedSec * 0.8f).toDouble()).toFloat()
        val sunRadius = maxOf(w, h) * 0.46f * pulse
        fillPaint.shader = RadialGradient(
            sx, sy, sunRadius,
            intArrayOf(
                Color.argb((34 * boost).toInt().coerceAtMost(85), sunR, sunG, sunB),
                Color.argb((14 * boost).toInt().coerceAtMost(40), ar, ag, ab),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(sx, sy, sunRadius, fillPaint)
        fillPaint.shader = null

        // Subtle bokeh lens flares + sunlit dust motes drifting across the screen
        for (p in flareParticles) {
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = p.xFrac * w + sway
            val cy = p.yFrac * h
            val rad = p.sizeDp * density
            val shimmer = 0.75f + 0.25f * sin((elapsedSec * 1.1f + p.phase).toDouble()).toFloat()
            val a = (p.baseAlpha * shimmer * boost).coerceIn(0f, 0.42f)

            if (p.variant == 0) {
                // Soft bokeh disc + faint rim ring
                fillPaint.color = Color.argb((a * 170f).toInt(), sunR, sunG, sunB)
                canvas.drawCircle(cx, cy, rad, fillPaint)
                if (!blurred) {
                    strokePaint.strokeWidth = 1f * density
                    strokePaint.color = Color.argb((a * 210f).toInt(), ar, ag, ab)
                    canvas.drawCircle(cx, cy, rad, strokePaint)
                }
            } else {
                // Tiny warm floating sun mote
                fillPaint.color = Color.argb((a * 220f).toInt(), ar, ag, ab)
                canvas.drawCircle(cx, cy, rad, fillPaint)
            }
        }
    }
}
