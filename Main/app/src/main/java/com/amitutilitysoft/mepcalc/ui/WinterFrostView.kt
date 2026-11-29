package com.amitutilitysoft.mepcalc

import android.content.Context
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
 * Hardware-accelerated full-screen ambient atmosphere canvas living behind the calculator.
 * Pre-caches all gradients in [onSizeChanged] (zero allocations in [onDraw]) and drives an
 * optional GPU-blurred [KeypadFrostBackdropView] clipped to `keypadSheet` so every particle
 * (leaf, snowflake, rain streak, sunbeam, flare) is genuinely GPU Gaussian-blurred beneath
 * the frosty glass ViewPager at 60fps.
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

    private val snowParticles: List<Particle> = List(26) { i ->
        val r = Random(20261129 + i * 97)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 1.6f + r.nextFloat() * 2.5f,
            speedX = 0f, speedY = 0.016f + r.nextFloat() * 0.024f,
            swayAmpDp = 5f + r.nextFloat() * 9f, swayFreq = 0.45f + r.nextFloat() * 0.85f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = r.nextFloat() * 360f, spinDegPerSec = (r.nextFloat() - 0.5f) * 28f,
            baseAlpha = 0.18f + r.nextFloat() * 0.24f,
            variant = i % 3
        )
    }

    private val rainParticles: List<Particle> = List(32) { i ->
        val r = Random(77123 + i * 61)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 13f + r.nextFloat() * 15f,
            speedX = -0.055f - r.nextFloat() * 0.025f,
            speedY = 0.34f + r.nextFloat() * 0.22f,
            swayAmpDp = 0f, swayFreq = 0f, phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = 0.16f + r.nextFloat() * 0.22f,
            variant = i % 2
        )
    }

    private val starParticles: List<Particle> = List(24) { i ->
        val r = Random(99411 + i * 43)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat() * 0.88f,
            sizeDp = 1.0f + r.nextFloat() * 1.6f,
            speedX = 0f, speedY = 0f,
            swayAmpDp = 0f, swayFreq = 0.7f + r.nextFloat() * 1.6f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = 0.16f + r.nextFloat() * 0.28f,
            variant = i % 2
        )
    }

    private val leafParticles: List<Particle> = List(12) { i ->
        val r = Random(31415 + i * 131)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = 7.5f + r.nextFloat() * 5.0f,
            speedX = 0.055f + r.nextFloat() * 0.045f,
            speedY = 0.022f + r.nextFloat() * 0.024f,
            swayAmpDp = 10f + r.nextFloat() * 13f, swayFreq = 0.8f + r.nextFloat() * 1.0f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = r.nextFloat() * 360f, spinDegPerSec = 26f + r.nextFloat() * 48f,
            baseAlpha = 0.28f + r.nextFloat() * 0.18f,
            variant = i % 3
        )
    }

    private val flareParticles: List<Particle> = List(15) { i ->
        val r = Random(55109 + i * 89)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat(),
            sizeDp = if (i < 6) 16f + r.nextFloat() * 24f else 2.6f + r.nextFloat() * 3.8f,
            speedX = -0.008f - r.nextFloat() * 0.010f,
            speedY = 0.008f + r.nextFloat() * 0.012f,
            swayAmpDp = 6f + r.nextFloat() * 8f, swayFreq = 0.35f + r.nextFloat() * 0.5f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = if (i < 6) 0.18f + r.nextFloat() * 0.14f else 0.28f + r.nextFloat() * 0.20f,
            variant = if (i < 6) 0 else 1
        )
    }

    internal var isDarkMode: Boolean = false
    internal var atmosphereEnabled: Boolean = true
    private var lightMode: LightAtmosphere = LightAtmosphere.WINDY_LEAVES
    private var darkMode: DarkAtmosphere = DarkAtmosphere.WINTER_SNOW
    private var accentColor: Int = Color.parseColor("#26B8C4")
    private var linkedFrostBackdrop: KeypadFrostBackdropView? = null
    private var keypadClipTarget: View? = null
    private val clipRect = RectF()
    private val clipPath = Path()
    private val selfLoc = IntArray(2)
    private val targetLoc = IntArray(2)

    private var lastFrameMs: Long = 0L
    private var elapsedSec: Float = 0f
    private var running: Boolean = false

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sunAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sunRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val moonAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val moonCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        color = Color.BLACK
    }

    private val leafPath = Path()
    private val windPath = Path()
    private val rayPath = Path()

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || visibility != VISIBLE || !atmosphereEnabled) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameMs).coerceIn(0L, 64L)) / 1000f
            lastFrameMs = now
            elapsedSec += dt
            stepParticles(dt)
            invalidate()
            linkedFrostBackdrop?.invalidate()
            postDelayed(this, 33L)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun attachFrostBackdrop(backdrop: KeypadFrostBackdropView?, keypadTarget: View?) {
        linkedFrostBackdrop = backdrop
        keypadClipTarget = keypadTarget
        backdrop?.bind(this, keypadTarget)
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
        linkedFrostBackdrop?.visibility = if (enabled) VISIBLE else GONE
        linkedFrostBackdrop?.applyGpuFrost(enabled)
        rebuildCachedShaders()
        if (enabled && isAttachedToWindow) startDrift() else stopDrift()
        invalidate()
        linkedFrostBackdrop?.invalidate()
    }

    fun setTheme(dark: Boolean) {
        isDarkMode = dark
        accentColor = Color.parseColor(if (dark) "#26B8C4" else "#E0867A")
        rebuildCachedShaders()
        invalidate()
        linkedFrostBackdrop?.invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildCachedShaders()
    }

    private fun rebuildCachedShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val topAlpha = if (isDarkMode) 24 else 30
        val midAlpha = if (isDarkMode) 8 else 10
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.48f,
            intArrayOf(Color.argb(topAlpha, ar, ag, ab), Color.argb(midAlpha, ar, ag, ab), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        val sx = w * 0.90f
        val sy = h * 0.06f
        val sunRadius = maxOf(w, h) * 0.50f
        sunAuraPaint.shader = RadialGradient(
            sx, sy, sunRadius,
            intArrayOf(
                Color.argb(74, 242, 158, 74),
                Color.argb(32, 224, 122, 95),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP
        )
        sunRayPaint.shader = LinearGradient(
            sx, sy, sx - w * 0.78f, sy + h * 0.78f,
            intArrayOf(
                Color.argb(36, 242, 158, 74),
                Color.argb(14, 246, 198, 104),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        val mx = w * 0.17f
        val my = h * 0.14f
        val mr = 22f * density
        moonAuraPaint.shader = RadialGradient(
            mx, my, mr * 3.4f,
            intArrayOf(
                Color.argb(46, ar, ag, ab),
                Color.argb(18, 220, 240, 250),
                Color.TRANSPARENT
            ),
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
                DarkAtmosphere.MOON_NIGHT -> {}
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
        val kp = keypadClipTarget
        if (kp != null && kp.isShown && kp.width > 0 && kp.height > 0 && linkedFrostBackdrop != null) {
            getLocationInWindow(selfLoc)
            kp.getLocationInWindow(targetLoc)
            val l = (targetLoc[0] - selfLoc[0]).toFloat()
            val t = (targetLoc[1] - selfLoc[1]).toFloat()
            clipRect.set(l, t, l + kp.width, t + kp.height)
            clipPath.rewind()
            val corner = 28f * density
            clipPath.addRoundRect(clipRect, corner, corner, Path.Direction.CW)
            val save = canvas.save()
            // Never draw crisp particles behind keypadSheet — KeypadFrostBackdropView owns that region with GPU blur.
            canvas.clipOutPath(clipPath)
            drawFullScene(canvas, width.toFloat(), height.toFloat(), alphaBoost = 1f)
            canvas.restoreToCount(save)
        } else {
            drawFullScene(canvas, width.toFloat(), height.toFloat(), alphaBoost = 1f)
        }
    }

    /** Renders the full crisp scene; also called by [KeypadFrostBackdropView] for real GPU blur. */
    internal fun drawFullScene(canvas: Canvas, w: Float, h: Float, alphaBoost: Float) {
        if (!atmosphereEnabled || w <= 0f || h <= 0f) return
        if (sheenPaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h * 0.48f, sheenPaint)
        }
        if (!isDarkMode && lightMode == LightAtmosphere.SUNNY_FLARES) {
            drawSunBackdrop(canvas, w, h)
        } else if (isDarkMode && darkMode == DarkAtmosphere.MOON_NIGHT) {
            drawMoonBackdrop(canvas, w, h)
        }

        if (isDarkMode) {
            when (darkMode) {
                DarkAtmosphere.WINTER_SNOW -> drawWinterSnow(canvas, w, h, alphaBoost)
                DarkAtmosphere.RAINING_NIGHT -> drawRainingNight(canvas, w, h, alphaBoost)
                DarkAtmosphere.MOON_NIGHT -> drawMoonStarsAndMist(canvas, w, h, alphaBoost)
            }
        } else {
            when (lightMode) {
                LightAtmosphere.WINDY_LEAVES -> drawWindyLeaves(canvas, w, h, alphaBoost)
                LightAtmosphere.SUNNY_FLARES -> drawSunnyFlareParticles(canvas, w, h, alphaBoost)
            }
        }
    }

    private fun drawSunBackdrop(canvas: Canvas, w: Float, h: Float) {
        val sx = w * 0.90f
        val sy = h * 0.06f
        val len = maxOf(w, h) * 1.15f
        for (i in 0 until 3) {
            val angleDeg = 128f + i * 16f + sin((elapsedSec * 0.4f + i).toDouble()).toFloat() * 2.2f
            val rad1 = Math.toRadians((angleDeg - 5f).toDouble())
            val rad2 = Math.toRadians((angleDeg + 5f).toDouble())
            rayPath.rewind()
            rayPath.moveTo(sx, sy)
            rayPath.lineTo(sx + (cos(rad1) * len).toFloat(), sy + (sin(rad1) * len).toFloat())
            rayPath.lineTo(sx + (cos(rad2) * len).toFloat(), sy + (sin(rad2) * len).toFloat())
            rayPath.close()
            canvas.drawPath(rayPath, sunRayPaint)
        }
        val sunRadius = maxOf(w, h) * 0.50f
        canvas.drawCircle(sx, sy, sunRadius, sunAuraPaint)
    }

    private fun drawMoonBackdrop(canvas: Canvas, w: Float, h: Float) {
        val mx = w * 0.17f
        val my = h * 0.14f
        val mr = 22f * density
        canvas.drawCircle(mx, my, mr * 3.4f, moonAuraPaint)
        val moonLayer = canvas.saveLayer(mx - mr * 1.4f, my - mr * 1.4f, mx + mr * 1.4f, my + mr * 1.4f, null)
        fillPaint.color = Color.argb(145, 232, 244, 252)
        canvas.drawCircle(mx, my, mr, fillPaint)
        canvas.drawCircle(mx + mr * 0.42f, my - mr * 0.18f, mr * 0.88f, moonCutoutPaint)
        canvas.restoreToCount(moonLayer)
    }

    private fun drawWinterSnow(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val iceCol = Color.parseColor("#D8F5FF")
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val ir = Color.red(iceCol); val ig = Color.green(iceCol); val ib = Color.blue(iceCol)

        for (p in snowParticles) {
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = (p.xFrac * w + sway).coerceIn(-12f, w + 12f)
            val cy = p.yFrac * h
            val r = if (p.variant == 0) ar else ir
            val g = if (p.variant == 0) ag else ig
            val b = if (p.variant == 0) ab else ib
            val rad = p.sizeDp * density
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.85f)

            if (p.variant == 2) {
                strokePaint.strokeWidth = 1.0f * density
                strokePaint.color = Color.argb((a * 225f).toInt(), r, g, b)
                val arm = rad * 1.5f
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
                fillPaint.color = Color.argb((a * 80f).toInt(), r, g, b)
                canvas.drawCircle(cx, cy, rad * 2.1f, fillPaint)
                fillPaint.color = Color.argb((a * 230f).toInt(), r, g, b)
                canvas.drawCircle(cx, cy, rad, fillPaint)
            }
        }
    }

    private fun drawRainingNight(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val sr = 186; val sg = 224; val sb = 236
        strokePaint.strokeWidth = (if (boost > 1.1f) 2.2f else 1.25f) * density

        for (p in rainParticles) {
            val x = p.xFrac * w
            val y = p.yFrac * h
            val len = p.sizeDp * density
            val dx = -len * 0.20f
            val dy = len
            val r = if (p.variant == 0) ar else sr
            val g = if (p.variant == 0) ag else sg
            val b = if (p.variant == 0) ab else sb
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.85f)
            strokePaint.color = Color.argb((a * 230f).toInt(), r, g, b)
            canvas.drawLine(x, y, x + dx, y + dy, strokePaint)
        }

        for (i in 0 until 4) {
            val cycle = ((elapsedSec * 0.55f + i * 0.27f) % 1f)
            val rx = (0.16f + i * 0.22f + sin(i * 3.1).toFloat() * 0.04f) * w
            val ry = (0.86f + (i % 2) * 0.06f) * h
            val rad = (4f + cycle * 18f) * density
            val alpha = ((1f - cycle) * 0.26f * boost).coerceIn(0f, 0.65f)
            strokePaint.strokeWidth = 1.2f * density
            strokePaint.color = Color.argb((alpha * 245f).toInt(), ar, ag, ab)
            canvas.drawOval(rx - rad, ry - rad * 0.35f, rx + rad, ry + rad * 0.35f, strokePaint)
        }
    }

    private fun drawMoonStarsAndMist(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        for (s in starParticles) {
            val twinkle = 0.45f + 0.55f * sin((elapsedSec * s.swayFreq + s.phase).toDouble()).toFloat()
            val a = (s.baseAlpha * twinkle * boost).coerceIn(0f, 0.80f)
            val r = if (s.variant == 0) ar else 225
            val g = if (s.variant == 0) ag else 242
            val b = if (s.variant == 0) ab else 252
            fillPaint.color = Color.argb((a * 235f).toInt(), r, g, b)
            canvas.drawCircle(s.xFrac * w, s.yFrac * h, s.sizeDp * density, fillPaint)
        }
        for (i in 0 until 4) {
            val drift = ((elapsedSec * (0.012f + i * 0.004f) + i * 0.28f) % 1.4f) - 0.2f
            val cx = drift * w
            val cy = (0.26f + i * 0.20f) * h
            val rw = (95f + i * 30f) * density
            val rh = (20f + i * 6f) * density
            fillPaint.color = Color.argb((22 * boost).toInt().coerceAtMost(72), ar, ag, ab)
            canvas.drawOval(cx - rw, cy - rh, cx + rw, cy + rh, fillPaint)
        }
    }

    private fun drawWindyLeaves(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val coralR = 216; val coralG = 101; val coralB = 86
        val amberR = 201; val amberG = 130; val amberB = 60
        val tealR = 62; val tealG = 142; val tealB = 139

        strokePaint.strokeWidth = (if (boost > 1.1f) 2.6f else 1.6f) * density
        for (i in 0 until 4) {
            val prog = ((elapsedSec * (0.12f + i * 0.03f) + i * 0.27f) % 1.35f) - 0.18f
            val startX = prog * w - 100f * density
            val endX = prog * w + 85f * density
            val baseY = (0.14f + i * 0.23f) * h
            val wave = sin((elapsedSec * 1.4f + i * 2.1f).toDouble()).toFloat() * 12f * density
            val fade = sin((prog.coerceIn(0f, 1f) * Math.PI)).toFloat()
            val rr = if (i % 2 == 0) coralR else tealR
            val rg = if (i % 2 == 0) coralG else tealG
            val rb = if (i % 2 == 0) coralB else tealB
            windPath.rewind()
            windPath.moveTo(startX, baseY)
            windPath.quadTo((startX + endX) * 0.5f, baseY - wave, endX, baseY + wave * 0.45f)
            strokePaint.color = Color.argb((0.28f * fade * boost * 255f).toInt().coerceIn(0, 210), rr, rg, rb)
            canvas.drawPath(windPath, strokePaint)
        }

        for (p in leafParticles) {
            val swayY = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = p.xFrac * w
            val cy = p.yFrac * h + swayY
            val sz = p.sizeDp * density
            val r = when (p.variant) { 0 -> coralR; 1 -> amberR; else -> tealR }
            val g = when (p.variant) { 0 -> coralG; 1 -> amberG; else -> tealG }
            val b = when (p.variant) { 0 -> coralB; 1 -> amberB; else -> tealB }
            val a = (p.baseAlpha * boost).coerceIn(0f, 0.85f)

            val save = canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(p.angleDeg)
            val tilt = 0.65f + 0.35f * cos((elapsedSec * 2.1f + p.phase).toDouble()).toFloat()
            canvas.scale(1f, tilt)
            leafPath.rewind()
            leafPath.moveTo(-sz, 0f)
            leafPath.quadTo(0f, -sz * 0.68f, sz, 0f)
            leafPath.quadTo(0f, sz * 0.68f, -sz, 0f)
            leafPath.close()
            fillPaint.color = Color.argb((a * 235f).toInt(), r, g, b)
            canvas.drawPath(leafPath, fillPaint)
            strokePaint.strokeWidth = 0.9f * density
            strokePaint.color = Color.argb((a * 190f).toInt(), 255, 255, 255)
            canvas.drawLine(-sz * 0.72f, 0f, sz * 0.72f, 0f, strokePaint)
            canvas.restoreToCount(save)
        }
    }

    private fun drawSunnyFlareParticles(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val coralR = 224; val coralG = 122; val coralB = 95
        val sunR = 242; val sunG = 158; val sunB = 74

        for (p in flareParticles) {
            val sway = sin((elapsedSec * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmpDp * density
            val cx = p.xFrac * w + sway
            val cy = p.yFrac * h
            val rad = p.sizeDp * density
            val shimmer = 0.78f + 0.22f * sin((elapsedSec * 1.15f + p.phase).toDouble()).toFloat()
            val a = (p.baseAlpha * shimmer * boost).coerceIn(0f, 0.80f)

            if (p.variant == 0) {
                fillPaint.color = Color.argb((a * 170f).toInt(), sunR, sunG, sunB)
                canvas.drawCircle(cx, cy, rad, fillPaint)
                strokePaint.strokeWidth = 1.25f * density
                strokePaint.color = Color.argb((a * 225f).toInt(), coralR, coralG, coralB)
                canvas.drawCircle(cx, cy, rad, strokePaint)
            } else {
                fillPaint.color = Color.argb((a * 235f).toInt(), coralR, coralG, coralB)
                canvas.drawCircle(cx, cy, rad, fillPaint)
            }
        }
    }
}

/**
 * Dedicated hardware GPU-blurred frost backdrop clipped to [keypadSheet]'s exact rounded bounds.
 * Renders the true live particle shapes from [WinterFrostView] through a real Android 12+
 * `RenderEffect.createBlurEffect(20dp, 20dp)` pass (with subtle frosty crystalline sheen)
 * so the ViewPager area reads as authentic frosted glass at full 60fps.
 */
class KeypadFrostBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var source: WinterFrostView? = null
    private var keypadTarget: View? = null
    private val keypadRect = RectF()
    private val keypadPath = Path()
    private val selfLoc = IntArray(2)
    private val targetLoc = IntArray(2)
    private val density = resources.displayMetrics.density
    private val frostVeilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(src: WinterFrostView, target: View?) {
        source = src
        keypadTarget = target
        applyGpuFrost(src.atmosphereEnabled)
        invalidate()
    }

    fun applyGpuFrost(enabled: Boolean) {
        if (enabled && Frost.isLiveBlurSupported()) {
            Frost.setLiveBlurRadius(this, 20f * density)
        } else {
            Frost.clearLiveBlur(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val src = source ?: return
        val kp = keypadTarget ?: return
        if (!src.atmosphereEnabled || !kp.isShown || kp.width <= 0 || kp.height <= 0) return

        getLocationInWindow(selfLoc)
        kp.getLocationInWindow(targetLoc)
        val l = (targetLoc[0] - selfLoc[0]).toFloat()
        val t = (targetLoc[1] - selfLoc[1]).toFloat()
        keypadRect.set(l, t, l + kp.width, t + kp.height)
        keypadPath.rewind()
        val corner = 28f * density
        keypadPath.addRoundRect(keypadRect, corner, corner, Path.Direction.CW)

        val save = canvas.save()
        canvas.clipPath(keypadPath)
        // Solid base sky color + boosted particles blurred together on the GPU via RenderEffect
        frostVeilPaint.color = if (src.isDarkMode) Color.parseColor("#1A2026") else Color.parseColor("#F2F6FA")
        canvas.drawRect(keypadRect, frostVeilPaint)
        src.drawFullScene(canvas, width.toFloat(), height.toFloat(), alphaBoost = 1.85f)
        canvas.restoreToCount(save)
    }
}
