package com.amitutilitysoft.mepcalc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Opacity applied to every ambient background scene (light and dark). The
 * atmospheres are decorative, so they draw at half strength to keep the
 * calculator's content visually dominant.
 */
private const val AMBIENT_SCENE_ALPHA = 0.5f

/**
 * The Liquid Blobs scene receives an additional opacity layer on top of
 * [AMBIENT_SCENE_ALPHA] so its soft, overlapping detail recedes further than
 * the calmer atmospheres. Net opacity is the product of the two constants
 * (currently ~30%).
 */
private const val BUSY_SCENE_ALPHA = 0.6f

enum class LightAtmosphere(val key: String, val label: String) {
    WINDY_LEAVES("windy_leaves", "Windy Leaves"),
    SUNNY_FLARES("sunny_flares", "Sunny Flares"),
    CLOUDY("cloudy", "Cloudy"),
    METABALLS("metaballs", "Liquid Blobs");

    companion object {
        fun fromKey(key: String?): LightAtmosphere =
            values().firstOrNull { it.key == key } ?: WINDY_LEAVES
    }
}

enum class DarkAtmosphere(val key: String, val label: String) {
    WINTER_SNOW("winter_snow", "Winter Night"),
    RAINING_NIGHT("raining_night", "Raining Night"),
    MOON_NIGHT("moon_night", "Moonlit Night"),
    METABALLS("metaballs", "Liquid Blobs");

    companion object {
        fun fromKey(key: String?): DarkAtmosphere =
            values().firstOrNull { it.key == key } ?: WINTER_SNOW
    }
}

/**
 * Hardware-accelerated full-screen ambient atmosphere canvas living behind the calculator.
 * Pre-caches gradients and geometry (zero allocations in [onDraw]) and drives an optional
 * GPU-blurred [KeypadFrostBackdropView] clipped to `keypadSheet`.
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

    private data class FlareBloom(
        var xFrac: Float,
        var yFrac: Float,
        val baseXFrac: Float,
        val baseYFrac: Float,
        val sizeDp: Float,
        val periodSec: Float,
        var cycleSec: Float,
        val swayDp: Float,
        val phase: Float,
        val baseAlpha: Float,
        val kind: Int // 0 = soft ring bokeh, 1 = warm orb, 2 = crisp lens hexagon/star
    )

    private data class MetaBlob(
        var xFrac: Float,
        var yFrac: Float,
        var vx: Float,
        var vy: Float,
        val radiusFrac: Float,
        val wobbleFreq: Float,
        val phase: Float
    )

    /** One soft circular puff inside a cloud, measured in cloud-width units. */
    private data class CloudPuff(
        val dx: Float,
        val dy: Float,
        val radius: Float,
        val top: Boolean
    )

    /** A drifting cluster of puffs forming a fluffy cloud. */
    private data class Cloud(
        var xFrac: Float,
        val yFrac: Float,
        val widthFrac: Float,
        val speed: Float,
        val alpha: Float,
        val puffs: List<CloudPuff>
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

    private val starParticles: List<Particle> = List(26) { i ->
        val r = Random(99411 + i * 43)
        Particle(
            xFrac = r.nextFloat(), yFrac = r.nextFloat() * 0.62f,
            sizeDp = 1.0f + r.nextFloat() * 1.6f,
            speedX = 0f, speedY = 0f,
            swayAmpDp = 0f, swayFreq = 0.7f + r.nextFloat() * 1.6f,
            phase = r.nextFloat() * 6.28318f,
            angleDeg = 0f, spinDegPerSec = 0f,
            baseAlpha = 0.18f + r.nextFloat() * 0.30f,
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

    // Fading in-and-out optical lens flares & bokeh blooms radiating from the top-left sun (no downward drop)
    private val flareBlooms: List<FlareBloom> = List(14) { i ->
        val r = Random(55109 + i * 89)
        val onAxis = i < 7
        val axisT = if (onAxis) (0.14f + i * 0.125f) else r.nextFloat()
        val bx = if (onAxis) (0.17f + axisT * 0.74f) else (0.10f + r.nextFloat() * 0.82f)
        val by = if (onAxis) (0.14f + axisT * 0.68f) else (0.08f + r.nextFloat() * 0.76f)
        val period = 3.4f + r.nextFloat() * 3.8f
        FlareBloom(
            xFrac = bx,
            yFrac = by,
            baseXFrac = bx,
            baseYFrac = by,
            sizeDp = when {
                i < 4 -> 18f + r.nextFloat() * 24f
                i < 9 -> 8f + r.nextFloat() * 12f
                else -> 3.5f + r.nextFloat() * 5.5f
            },
            periodSec = period,
            cycleSec = r.nextFloat() * period,
            swayDp = 3f + r.nextFloat() * 5f,
            phase = r.nextFloat() * 6.28318f,
            baseAlpha = if (i < 4) 0.20f + r.nextFloat() * 0.12f else 0.24f + r.nextFloat() * 0.18f,
            kind = i % 3
        )
    }

    // 8 organic liquid metaball blobs for the Liquid Blobs effect
    private val metaBlobs: List<MetaBlob> = List(8) { i ->
        val r = Random(80881 + i * 71)
        val rad = when (i) {
            0 -> 0.135f
            1 -> 0.115f
            2 -> 0.095f
            3 -> 0.082f
            4 -> 0.068f
            5 -> 0.056f
            6 -> 0.044f
            else -> 0.036f
        }
        val speed = 0.035f + r.nextFloat() * 0.048f
        val ang = r.nextFloat() * 6.28318f
        MetaBlob(
            xFrac = 0.16f + r.nextFloat() * 0.68f,
            yFrac = 0.12f + r.nextFloat() * 0.74f,
            vx = cos(ang.toDouble()).toFloat() * speed,
            vy = sin(ang.toDouble()).toFloat() * speed * 0.75f,
            radiusFrac = rad,
            wobbleFreq = 0.35f + r.nextFloat() * 0.55f,
            phase = r.nextFloat() * 6.28318f
        )
    }
    private val metaCentersUniform = FloatArray(16)
    private val metaRadiiUniform = FloatArray(8)

    // Drifting soft clouds for the light-theme "Cloudy" atmosphere
    private val clouds: List<Cloud> = listOf(
        buildCloud(41001, xFrac = -0.10f, yFrac = 0.11f, widthFrac = 0.52f, speed = 0.010f, alpha = 0.72f),
        buildCloud(41002, xFrac = 0.46f, yFrac = 0.075f, widthFrac = 0.40f, speed = 0.007f, alpha = 0.58f),
        buildCloud(41003, xFrac = 0.84f, yFrac = 0.17f, widthFrac = 0.60f, speed = 0.013f, alpha = 0.66f),
        buildCloud(41004, xFrac = 0.22f, yFrac = 0.27f, widthFrac = 0.46f, speed = 0.009f, alpha = 0.50f),
        buildCloud(41005, xFrac = 0.68f, yFrac = 0.31f, widthFrac = 0.38f, speed = 0.006f, alpha = 0.44f),
        buildCloud(41006, xFrac = -0.34f, yFrac = 0.33f, widthFrac = 0.44f, speed = 0.012f, alpha = 0.46f)
    )
    private var cloudBodyPuffBmp: Bitmap? = null
    private var cloudTopPuffBmp: Bitmap? = null
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cloudDst = RectF()

    private fun buildCloud(
        seed: Int,
        xFrac: Float,
        yFrac: Float,
        widthFrac: Float,
        speed: Float,
        alpha: Float
    ): Cloud {
        val r = Random(seed)
        val puffs = ArrayList<CloudPuff>(9)
        val count = 5 + r.nextInt(3) // 5..7 body puffs
        for (i in 0 until count) {
            val t = i / (count - 1).toFloat()
            val dx = (t - 0.5f) * 0.78f
            val arch = sin(t * PI).toFloat()
            val radius = 0.17f + arch * 0.09f + r.nextFloat() * 0.045f
            val dy = -arch * 0.11f + (r.nextFloat() - 0.5f) * 0.045f
            puffs.add(CloudPuff(dx, dy, radius, top = arch > 0.55f && i % 2 == 0))
        }
        // Two soft highlight tufts crowning the cloud
        for (i in 0 until 2) {
            puffs.add(
                CloudPuff(
                    dx = (r.nextFloat() - 0.5f) * 0.42f,
                    dy = -0.16f - r.nextFloat() * 0.05f,
                    radius = 0.13f + r.nextFloat() * 0.05f,
                    top = true
                )
            )
        }
        return Cloud(xFrac, yFrac, widthFrac, speed, alpha, puffs)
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
    private val sunCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sunRayOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sunRayCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val moonAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val moonCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        color = Color.BLACK
    }

    // Metaball GPU shader (API 33+) & fallback paint (API 26-32)
    private var metaballShader: Any? = null
    private val metaballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val metaballThresholdPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, 20f, -2100f
                )
            )
        )
    }

    private val leafPath = Path()
    private val windPath = Path()
    private val rayPath = Path()
    private val hexPath = Path()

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

        // Sun positioned on the LEFT matching the moon's position (0.17w, 0.14h)
        val sx = w * 0.17f
        val sy = h * 0.14f
        val sunRadius = maxOf(w, h) * 0.56f
        sunAuraPaint.shader = RadialGradient(
            sx, sy, sunRadius,
            intArrayOf(
                Color.argb(92, 255, 206, 118),
                Color.argb(46, 242, 158, 74),
                Color.argb(18, 224, 122, 95),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.24f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        sunCorePaint.shader = RadialGradient(
            sx, sy, 38f * density,
            intArrayOf(
                Color.argb(175, 255, 244, 212),
                Color.argb(95, 252, 198, 108),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        val rayLen = maxOf(w, h) * 1.15f
        sunRayOuterPaint.shader = RadialGradient(
            sx, sy, rayLen,
            intArrayOf(
                Color.argb(42, 255, 212, 128),
                Color.argb(20, 242, 158, 74),
                Color.argb(6, 224, 122, 95),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.34f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
        sunRayCorePaint.shader = RadialGradient(
            sx, sy, rayLen * 0.88f,
            intArrayOf(
                Color.argb(58, 255, 232, 172),
                Color.argb(24, 248, 186, 98),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.42f, 1f),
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

    private fun stepMetaballs(dt: Float) {
        for (b in metaBlobs) {
            val wobbleX = sin((elapsedSec * b.wobbleFreq + b.phase).toDouble()).toFloat() * 0.012f
            val wobbleY = cos((elapsedSec * b.wobbleFreq * 0.85f + b.phase).toDouble()).toFloat() * 0.010f
            b.xFrac += (b.vx + wobbleX) * dt
            b.yFrac += (b.vy + wobbleY) * dt
            val margin = b.radiusFrac * 0.85f + 0.03f
            if (b.xFrac < margin) {
                b.xFrac = margin
                b.vx = abs(b.vx)
            } else if (b.xFrac > 1f - margin) {
                b.xFrac = 1f - margin
                b.vx = -abs(b.vx)
            }
            if (b.yFrac < margin) {
                b.yFrac = margin
                b.vy = abs(b.vy)
            } else if (b.yFrac > 1f - margin) {
                b.yFrac = 1f - margin
                b.vy = -abs(b.vy)
            }
        }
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
                DarkAtmosphere.METABALLS -> stepMetaballs(dt)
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
                    for (fb in flareBlooms) {
                        fb.cycleSec += dt
                        if (fb.cycleSec >= fb.periodSec) {
                            fb.cycleSec -= fb.periodSec
                            // Gently drift home position only while completely faded out (alpha == 0)
                            val jx = (sin((elapsedSec * 1.7f + fb.phase).toDouble()).toFloat()) * 0.045f
                            val jy = (cos((elapsedSec * 1.3f + fb.phase).toDouble()).toFloat()) * 0.040f
                            fb.xFrac = (fb.baseXFrac + jx).coerceIn(0.08f, 0.94f)
                            fb.yFrac = (fb.baseYFrac + jy).coerceIn(0.06f, 0.90f)
                        }
                    }
                }
                LightAtmosphere.METABALLS -> stepMetaballs(dt)
                LightAtmosphere.CLOUDY -> stepClouds(dt)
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
            // KeypadFrostBackdropView owns the blurred region behind keypadSheet.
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
        // Decorative backgrounds render at half opacity (light and dark alike) so
        // they sit behind the calculator instead of competing with the content.
        val layer = canvas.saveLayerAlpha(0f, 0f, w, h, (AMBIENT_SCENE_ALPHA * 255f).toInt())
        try {
            drawSceneContent(canvas, w, h, alphaBoost)
        } finally {
            canvas.restoreToCount(layer)
        }
        // The moon is drawn outside the ambient wash so it stays luminous while
        // the rest of the night sky recedes behind the UI.
        if (isDarkMode && darkMode == DarkAtmosphere.MOON_NIGHT) {
            drawMoonBackdrop(canvas, w, h)
        }
    }

    private fun drawSceneContent(canvas: Canvas, w: Float, h: Float, alphaBoost: Float) {
        if (sheenPaint.shader != null) {
            canvas.drawRect(0f, 0f, w, h * 0.48f, sheenPaint)
        }
        if (!isDarkMode && lightMode == LightAtmosphere.SUNNY_FLARES) {
            drawSunBackdrop(canvas, w, h, alphaBoost)
        }

        if (isDarkMode) {
            when (darkMode) {
                DarkAtmosphere.WINTER_SNOW -> drawWinterSnow(canvas, w, h, alphaBoost)
                DarkAtmosphere.RAINING_NIGHT -> drawRainingNight(canvas, w, h, alphaBoost)
                DarkAtmosphere.MOON_NIGHT -> drawMoonStarsAndMist(canvas, w, h, alphaBoost)
                DarkAtmosphere.METABALLS -> drawSubdued(canvas, w, h) { drawMetaballs(canvas, w, h, alphaBoost) }
            }
        } else {
            when (lightMode) {
                LightAtmosphere.WINDY_LEAVES -> drawWindyLeaves(canvas, w, h, alphaBoost)
                LightAtmosphere.SUNNY_FLARES -> drawSunnyFlareBlooms(canvas, w, h, alphaBoost)
                LightAtmosphere.CLOUDY -> drawClouds(canvas, w, h, alphaBoost)
                LightAtmosphere.METABALLS -> drawSubdued(canvas, w, h) { drawMetaballs(canvas, w, h, alphaBoost) }
            }
        }
    }

    /**
     * Draws a dense decorative scene through an extra opacity layer so it sits
     * further back than the calmer atmospheres (applies to both light and dark).
     */
    private inline fun drawSubdued(canvas: Canvas, w: Float, h: Float, block: () -> Unit) {
        val layer = canvas.saveLayerAlpha(0f, 0f, w, h, (BUSY_SCENE_ALPHA * 255f).toInt())
        try {
            block()
        } finally {
            canvas.restoreToCount(layer)
        }
    }

    // =========================================================================
    //  Improved Sunny Flares (left-aligned to match moon, volumetric rays, fade-in/out blooms)
    // =========================================================================

    private fun drawSunBackdrop(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val sx = w * 0.17f
        val sy = h * 0.14f
        val len = maxOf(w, h) * 1.18f

        // 8 volumetric god-rays radiating smoothly down-and-right from top-left sun
        val rayCount = 8
        for (i in 0 until rayCount) {
            val baseAngle = 8f + i * 11.5f
            val sway = sin((elapsedSec * (0.28f + i * 0.05f) + i * 1.37f).toDouble()).toFloat() * 2.4f
            val angleDeg = baseAngle + sway
            val breath = 0.55f + 0.45f * sin((elapsedSec * (0.48f + i * 0.08f) + i * 2.1f).toDouble()).toFloat()

            val outerHalfSpread = if (i % 2 == 0) 6.4f else 4.6f
            val coreHalfSpread = outerHalfSpread * 0.42f

            // Soft wide outer volumetric ray
            val r1 = Math.toRadians((angleDeg - outerHalfSpread).toDouble())
            val r2 = Math.toRadians((angleDeg + outerHalfSpread).toDouble())
            rayPath.rewind()
            rayPath.moveTo(sx, sy)
            rayPath.lineTo(sx + (cos(r1) * len).toFloat(), sy + (sin(r1) * len).toFloat())
            rayPath.lineTo(sx + (cos(r2) * len).toFloat(), sy + (sin(r2) * len).toFloat())
            rayPath.close()
            sunRayOuterPaint.alpha = (255f * breath * (0.85f + 0.15f * boost.coerceAtMost(1.4f))).toInt().coerceIn(0, 255)
            canvas.drawPath(rayPath, sunRayOuterPaint)

            // Brighter inner ray core
            val c1 = Math.toRadians((angleDeg - coreHalfSpread).toDouble())
            val c2 = Math.toRadians((angleDeg + coreHalfSpread).toDouble())
            rayPath.rewind()
            rayPath.moveTo(sx, sy)
            rayPath.lineTo(sx + (cos(c1) * len * 0.90f).toFloat(), sy + (sin(c1) * len * 0.90f).toFloat())
            rayPath.lineTo(sx + (cos(c2) * len * 0.90f).toFloat(), sy + (sin(c2) * len * 0.90f).toFloat())
            rayPath.close()
            sunRayCorePaint.alpha = (255f * breath).toInt().coerceIn(0, 255)
            canvas.drawPath(rayPath, sunRayCorePaint)
        }

        val sunRadius = maxOf(w, h) * 0.56f
        canvas.drawCircle(sx, sy, sunRadius, sunAuraPaint)
        canvas.drawCircle(sx, sy, 38f * density, sunCorePaint)
    }

    private fun drawSunnyFlareBlooms(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val coralR = 224; val coralG = 122; val coralB = 95
        val sunR = 248; val sunG = 178; val sunB = 82
        val goldR = 255; val goldG = 224; val goldB = 148

        for (fb in flareBlooms) {
            // Smooth fade-in and fade-out envelope (0 -> 1 -> 0) without falling downward
            val phaseFrac = (fb.cycleSec / fb.periodSec).coerceIn(0f, 1f)
            val s = sin(phaseFrac * PI).toFloat()
            val fade = s * s // smooth ease-in-out fade
            if (fade <= 0.015f) continue

            val driftX = sin((elapsedSec * 0.45f + fb.phase).toDouble()).toFloat() * fb.swayDp * density
            val driftY = cos((elapsedSec * 0.38f + fb.phase).toDouble()).toFloat() * fb.swayDp * 0.6f * density
            val cx = fb.xFrac * w + driftX
            val cy = fb.yFrac * h + driftY
            val rad = fb.sizeDp * density * (0.86f + 0.20f * fade)
            val a = (fb.baseAlpha * fade * boost).coerceIn(0f, 0.85f)

            when (fb.kind) {
                0 -> {
                    // Optical bokeh ring with soft warm interior
                    fillPaint.color = Color.argb((a * 115f).toInt(), sunR, sunG, sunB)
                    canvas.drawCircle(cx, cy, rad, fillPaint)
                    strokePaint.strokeWidth = 1.3f * density
                    strokePaint.color = Color.argb((a * 215f).toInt(), coralR, coralG, coralB)
                    canvas.drawCircle(cx, cy, rad, strokePaint)
                }
                1 -> {
                    // Soft double-halo glowing lens orb
                    fillPaint.color = Color.argb((a * 95f).toInt(), goldR, goldG, goldB)
                    canvas.drawCircle(cx, cy, rad * 1.45f, fillPaint)
                    fillPaint.color = Color.argb((a * 190f).toInt(), sunR, sunG, sunB)
                    canvas.drawCircle(cx, cy, rad * 0.72f, fillPaint)
                }
                else -> {
                    // Subtle hexagonal optical aperture flare
                    hexPath.rewind()
                    for (k in 0 until 6) {
                        val ang = Math.toRadians((k * 60.0) + 15.0)
                        val px = cx + (cos(ang) * rad).toFloat()
                        val py = cy + (sin(ang) * rad).toFloat()
                        if (k == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
                    }
                    hexPath.close()
                    fillPaint.color = Color.argb((a * 145f).toInt(), coralR, coralG, coralB)
                    canvas.drawPath(hexPath, fillPaint)
                }
            }
        }
    }

    // =========================================================================
    //  Liquid Blobs / Metaballs (both Light & Dark with theme accent colors)
    // =========================================================================

    private fun drawMetaballs(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val minDim = minOf(w, h)
        val ar = Color.red(accentColor)
        val ag = Color.green(accentColor)
        val ab = Color.blue(accentColor)
        val targetAlpha = (if (isDarkMode) 0.34f else 0.30f) * boost.coerceIn(1f, 1.65f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val shader = (metaballShader as? RuntimeShader)
                    ?: RuntimeShader(METABALL_BG_AGSL).also { metaballShader = it }
                for (i in 0 until 8) {
                    val b = metaBlobs[i]
                    metaCentersUniform[i * 2] = b.xFrac * w
                    metaCentersUniform[i * 2 + 1] = b.yFrac * h
                    metaRadiiUniform[i] = b.radiusFrac * minDim
                }
                shader.setFloatUniform("uCenters", metaCentersUniform)
                shader.setFloatUniform("uRadii", metaRadiiUniform)
                shader.setFloatUniform("uColor", ar / 255f, ag / 255f, ab / 255f, targetAlpha.coerceIn(0f, 0.78f))
                metaballPaint.shader = shader
                canvas.drawRect(0f, 0f, w, h, metaballPaint)
                metaballPaint.shader = null
                return
            } catch (_: Throwable) {
                metaballPaint.shader = null
            }
        }

        // API 26-32 fallback: alpha-thresholded soft radial blobs in saveLayer
        val save = canvas.saveLayer(0f, 0f, w, h, metaballThresholdPaint)
        for (b in metaBlobs) {
            val cx = b.xFrac * w
            val cy = b.yFrac * h
            val r = b.radiusFrac * minDim * 1.65f
            fillPaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Color.argb(245, ar, ag, ab),
                    Color.argb(150, ar, ag, ab),
                    Color.argb(0, ar, ag, ab)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, fillPaint)
        }
        fillPaint.shader = null
        canvas.restoreToCount(save)
    }

    // =========================================================================
    //  Cloudy Sky (light theme): soft drifting layered clouds
    // =========================================================================

    private fun stepClouds(dt: Float) {
        for (cl in clouds) {
            cl.xFrac += cl.speed * dt
            if (cl.xFrac > 1f + cl.widthFrac) cl.xFrac = -cl.widthFrac
        }
    }

    private fun drawClouds(canvas: Canvas, w: Float, h: Float, boost: Float) {
        val body = ensureBodyPuff()
        val top = ensureTopPuff()
        val gain = boost.coerceIn(1f, 1.5f)
        for (cl in clouds) {
            val cw = cl.widthFrac * w
            if (cw <= 1f) continue
            val cx = cl.xFrac * w
            val cy = cl.yFrac * h
            val a = (cl.alpha * gain).coerceIn(0f, 1f)
            // Two passes so the lighter crown puffs always sit on top of the body.
            for (wantTop in 0..1) {
                val isTop = wantTop == 1
                cloudPaint.alpha = if (isTop) {
                    (a * 150f).toInt().coerceIn(0, 255)
                } else {
                    (a * 195f).toInt().coerceIn(0, 255)
                }
                for (p in cl.puffs) {
                    if (p.top != isTop) continue
                    val rad = p.radius * cw
                    if (rad <= 0.5f) continue
                    val px = cx + p.dx * cw
                    val py = cy + p.dy * cw
                    cloudDst.set(px - rad, py - rad, px + rad, py + rad)
                    canvas.drawBitmap(if (isTop) top else body, null, cloudDst, cloudPaint)
                }
            }
        }
    }

    private fun ensureBodyPuff(): Bitmap =
        cloudBodyPuffBmp ?: makePuffBitmap(168, 186, 204).also { cloudBodyPuffBmp = it }

    private fun ensureTopPuff(): Bitmap =
        cloudTopPuffBmp ?: makePuffBitmap(210, 224, 238).also { cloudTopPuffBmp = it }

    /** Pre-renders one soft radial puff sprite (cached) so [drawClouds] allocates nothing per frame. */
    private fun makePuffBitmap(rr: Int, gg: Int, bb: Int): Bitmap {
        val size = (76 * density).toInt().coerceIn(16, 512)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rad = size * 0.5f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(
            rad, rad, rad,
            intArrayOf(
                Color.argb(255, rr, gg, bb),
                Color.argb(228, rr, gg, bb),
                Color.argb(0, rr, gg, bb)
            ),
            floatArrayOf(0f, 0.60f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(rad, rad, rad, p)
        return bmp
    }

    // =========================================================================
    //  Existing Effects (Moon, Snow, Rain, Windy Leaves)
    // =========================================================================

    private fun drawMoonBackdrop(canvas: Canvas, w: Float, h: Float) {
        val mx = w * 0.17f
        val my = h * 0.14f
        val mr = 22f * density
        canvas.drawCircle(mx, my, mr * 3.4f, moonAuraPaint)
        val moonLayer = canvas.saveLayer(mx - mr * 1.4f, my - mr * 1.4f, mx + mr * 1.4f, my + mr * 1.4f, null)
        // Bright gibbous disc; drawn outside the ambient wash so only the moon
        // stays vivid while the surrounding stars and mist are dimmed.
        fillPaint.color = Color.argb(210, 236, 246, 253)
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

    companion object {
        private const val METABALL_BG_AGSL = """
            uniform float2 uCenters[8];
            uniform float uRadii[8];
            uniform float4 uColor;

            half4 main(float2 coord) {
                float field = 0.0;
                for (int i = 0; i < 8; i++) {
                    float2 d = coord - uCenters[i];
                    float r = uRadii[i];
                    field += (r * r) / (dot(d, d) + 1.0);
                }
                float mask = smoothstep(0.94, 1.06, field);
                if (mask <= 0.001) {
                    return half4(0.0);
                }
                float inner = smoothstep(1.06, 2.20, field);
                float3 rgb = mix(uColor.rgb, min(uColor.rgb * 1.18 + float3(0.06), float3(1.0)), inner * 0.45);
                float a = uColor.a * mask;
                return half4(rgb * a, a);
            }
        """
    }
}

/**
 * Dedicated hardware GPU-blurred frost backdrop clipped to [keypadSheet]'s exact rounded bounds.
 * Renders the true live scene from [WinterFrostView] through a real Android 12+
 * `RenderEffect.createBlurEffect(13dp, 13dp)` pass so the ViewPager area reads as authentic
 * frosted glass at full 60fps.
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
            // Reduced slightly from 20dp -> 13dp for a crisper frosted-glass ViewPager backdrop
            Frost.setLiveBlurRadius(this, 13f * density)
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
