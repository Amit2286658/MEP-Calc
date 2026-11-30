package com.amitutilitysoft.mepcalc

import android.content.Context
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
 * Dense decorative scenes (Liquid Blobs, City Traffic, Eiffel Tower) receive an
 * additional opacity layer on top of [AMBIENT_SCENE_ALPHA] so their busy detail
 * recedes further than the calmer atmospheres. Net opacity is the product of
 * the two constants (currently ~30%).
 */
private const val BUSY_SCENE_ALPHA = 0.6f

enum class LightAtmosphere(val key: String, val label: String) {
    WINDY_LEAVES("windy_leaves", "Windy Leaves"),
    SUNNY_FLARES("sunny_flares", "Sunny Flares"),
    METABALLS("metaballs", "Liquid Blobs"),
    CITY_TRAFFIC("city_traffic", "City Traffic"),
    EIFFEL_TOWER("eiffel_tower", "Eiffel Tower");

    companion object {
        fun fromKey(key: String?): LightAtmosphere =
            values().firstOrNull { it.key == key } ?: WINDY_LEAVES
    }
}

enum class DarkAtmosphere(val key: String, val label: String) {
    WINTER_SNOW("winter_snow", "Winter Night"),
    RAINING_NIGHT("raining_night", "Raining Night"),
    MOON_NIGHT("moon_night", "Moonlit Night"),
    METABALLS("metaballs", "Liquid Blobs"),
    CITY_TRAFFIC("city_traffic", "City Traffic"),
    EIFFEL_TOWER("eiffel_tower", "Eiffel Tower");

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

    private data class CityBuilding(
        val xFrac: Float,
        val widthFrac: Float,
        val heightFrac: Float,
        val layer: Int, // 0 = distant skyline, 1 = foreground skyline
        val spireType: Int, // 0 = flat, 1 = antenna, 2 = stepped crown
        val windowSeed: Int
    )

    private data class CityVehicle(
        var xFrac: Float,
        val lane: Int, // 0 = upper road right, 1 = upper road left, 2 = lower road right, 3 = lower road left
        val speed: Float,
        val lengthDp: Float,
        val heightDp: Float,
        val bodyType: Int // 0 = sedan, 1 = suv/van, 2 = bus
    )

    private data class BirdMember(
        val offsetXFrac: Float,
        val offsetYFrac: Float,
        val scale: Float,
        val wingFreq: Float,
        val wingPhase: Float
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

    // Procedural city skyline buildings (two depth layers)
    private val cityBuildings: List<CityBuilding> = buildList {
        val r = Random(30317)
        // Layer 0: distant tall skyline
        var x = -0.02f
        var idx = 0
        while (x < 1.04f) {
            val bw = 0.065f + r.nextFloat() * 0.075f
            val bh = 0.10f + r.nextFloat() * 0.17f
            add(CityBuilding(x, bw, bh, layer = 0, spireType = idx % 3, windowSeed = 1000 + idx * 37))
            x += bw * 0.86f
            idx++
        }
        // Layer 1: closer foreground skyline
        x = -0.03f
        while (x < 1.05f) {
            val bw = 0.075f + r.nextFloat() * 0.09f
            val bh = 0.065f + r.nextFloat() * 0.125f
            add(CityBuilding(x, bw, bh, layer = 1, spireType = if (idx % 4 == 0) 2 else 0, windowSeed = 5000 + idx * 53))
            x += bw * 0.92f
            idx++
        }
    }

    // Passing vehicles on upper (visible display) and lower (frosted keypad) roadways
    private val cityVehicles: List<CityVehicle> = List(10) { i ->
        val r = Random(64219 + i * 47)
        val lane = i % 4
        val goingRight = (lane == 0 || lane == 2)
        val bodyType = when (i % 5) {
            4 -> 2 // bus
            2 -> 1 // suv/van
            else -> 0 // sedan
        }
        val baseSpd = when (bodyType) {
            2 -> 0.075f + r.nextFloat() * 0.035f
            1 -> 0.11f + r.nextFloat() * 0.055f
            else -> 0.13f + r.nextFloat() * 0.075f
        }
        CityVehicle(
            xFrac = r.nextFloat() * 1.3f - 0.15f,
            lane = lane,
            speed = if (goingRight) baseSpd else -baseSpd,
            lengthDp = when (bodyType) { 2 -> 34f; 1 -> 22f; else -> 19f },
            heightDp = when (bodyType) { 2 -> 11f; 1 -> 8.5f; else -> 7f },
            bodyType = bodyType
        )
    }

    // Random flock of birds passing by for Eiffel Tower (day & night)
    private val flockRng = Random(SystemClock.uptimeMillis())
    private var flockActive: Boolean = true
    private var flockCooldownSec: Float = 0f
    private var flockLeadXFrac: Float = -0.10f
    private var flockLeadYFrac: Float = 0.22f
    private var flockDir: Float = 1f // +1 = left->right, -1 = right->left
    private var flockSpeed: Float = 0.095f
    private var flockMembers: List<BirdMember> = emptyList()

    // Eiffel tower sparkles (for night mode)
    private val eiffelSparkles: List<Triple<Float, Float, Float>> = List(22) { i ->
        val r = Random(91823 + i * 29)
        val hFrac = r.nextFloat() // 0 = base, 1 = tip
        val halfSpread = (1f - hFrac) * (1f - hFrac) * 0.42f + 0.04f
        val xOff = (r.nextFloat() - 0.5f) * 2f * halfSpread
        Triple(xOff, hFrac, r.nextFloat() * 6.28318f)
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
    private val towerPath = Path()
    private val birdPath = Path()
    private val hexPath = Path()
    private val vehicleRect = RectF()
    private val headlightPath = Path()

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
        spawnRandomBirdFlock(startMidway = true)
    }

    private fun spawnRandomBirdFlock(startMidway: Boolean = false) {
        val count = 6 + flockRng.nextInt(4) // 6..9 birds
        flockDir = if (flockRng.nextBoolean()) 1f else -1f
        flockLeadXFrac = if (startMidway) {
            if (flockDir > 0f) 0.15f else 0.85f
        } else {
            if (flockDir > 0f) -0.14f else 1.14f
        }
        flockLeadYFrac = 0.10f + flockRng.nextFloat() * 0.25f
        flockSpeed = 0.075f + flockRng.nextFloat() * 0.055f
        flockMembers = List(count) { i ->
            if (i == 0) {
                BirdMember(0f, 0f, 1.0f, 5.2f + flockRng.nextFloat() * 1.4f, flockRng.nextFloat() * 6.28f)
            } else {
                val side = if (i % 2 == 1) -1f else 1f
                val rank = (i + 1) / 2
                val lagX = -flockDir * (rank * 0.036f + flockRng.nextFloat() * 0.018f)
                val offY = side * (rank * 0.018f + flockRng.nextFloat() * 0.012f)
                BirdMember(
                    offsetXFrac = lagX,
                    offsetYFrac = offY,
                    scale = 0.72f + flockRng.nextFloat() * 0.34f,
                    wingFreq = 4.6f + flockRng.nextFloat() * 2.2f,
                    wingPhase = flockRng.nextFloat() * 6.28f
                )
            }
        }
        flockActive = true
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

    private fun stepCityTraffic(dt: Float) {
        for (v in cityVehicles) {
            v.xFrac += v.speed * dt
            if (v.speed > 0f && v.xFrac > 1.20f) {
                v.xFrac = -0.20f
            } else if (v.speed < 0f && v.xFrac < -0.20f) {
                v.xFrac = 1.20f
            }
        }
    }

    private fun stepBirdFlock(dt: Float) {
        if (flockActive) {
            flockLeadXFrac += flockDir * flockSpeed * dt
            val exited = (flockDir > 0f && flockLeadXFrac > 1.32f) || (flockDir < 0f && flockLeadXFrac < -0.32f)
            if (exited) {
                flockActive = false
                flockCooldownSec = 1.6f + flockRng.nextFloat() * 3.0f
            }
        } else {
            flockCooldownSec -= dt
            if (flockCooldownSec <= 0f) {
                spawnRandomBirdFlock(startMidway = false)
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
                DarkAtmosphere.CITY_TRAFFIC -> stepCityTraffic(dt)
                DarkAtmosphere.EIFFEL_TOWER -> stepBirdFlock(dt)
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
                LightAtmosphere.CITY_TRAFFIC -> stepCityTraffic(dt)
                LightAtmosphere.EIFFEL_TOWER -> stepBirdFlock(dt)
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
                DarkAtmosphere.CITY_TRAFFIC -> drawSubdued(canvas, w, h) { drawCityTraffic(canvas, w, h, alphaBoost, dark = true) }
                DarkAtmosphere.EIFFEL_TOWER -> drawSubdued(canvas, w, h) { drawEiffelTowerScene(canvas, w, h, alphaBoost, dark = true) }
            }
        } else {
            when (lightMode) {
                LightAtmosphere.WINDY_LEAVES -> drawWindyLeaves(canvas, w, h, alphaBoost)
                LightAtmosphere.SUNNY_FLARES -> drawSunnyFlareBlooms(canvas, w, h, alphaBoost)
                LightAtmosphere.METABALLS -> drawSubdued(canvas, w, h) { drawMetaballs(canvas, w, h, alphaBoost) }
                LightAtmosphere.CITY_TRAFFIC -> drawSubdued(canvas, w, h) { drawCityTraffic(canvas, w, h, alphaBoost, dark = false) }
                LightAtmosphere.EIFFEL_TOWER -> drawSubdued(canvas, w, h) { drawEiffelTowerScene(canvas, w, h, alphaBoost, dark = false) }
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
    //  City Background with Passing Vehicles (both Dark & Light)
    // =========================================================================

    private fun drawCityTraffic(canvas: Canvas, w: Float, h: Float, boost: Float, dark: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val horizonY = h * 0.445f
        val alphaMul = boost.coerceIn(1f, 1.45f)

        // Subtle horizon atmospheric band
        fillPaint.color = if (dark) {
            Color.argb((26 * alphaMul).toInt().coerceAtMost(75), ar, ag, ab)
        } else {
            Color.argb((22 * alphaMul).toInt().coerceAtMost(65), ar, ag, ab)
        }
        canvas.drawRect(0f, horizonY - h * 0.14f, w, horizonY + h * 0.04f, fillPaint)

        // Draw distant (layer 0) and foreground (layer 1) skyline silhouettes
        for (layer in 0..1) {
            val baseCol = if (dark) {
                if (layer == 0) Color.argb((78 * alphaMul).toInt().coerceAtMost(140), 22, 34, 46)
                else Color.argb((122 * alphaMul).toInt().coerceAtMost(190), 15, 23, 32)
            } else {
                if (layer == 0) Color.argb((54 * alphaMul).toInt().coerceAtMost(115), 118, 134, 150)
                else Color.argb((84 * alphaMul).toInt().coerceAtMost(155), 86, 102, 118)
            }

            for (b in cityBuildings) {
                if (b.layer != layer) continue
                val bx = b.xFrac * w
                val bw = b.widthFrac * w
                val bh = b.heightFrac * h
                val top = horizonY - bh

                fillPaint.color = baseCol
                canvas.drawRect(bx, top, bx + bw, horizonY, fillPaint)

                if (b.spireType == 1) {
                    strokePaint.strokeWidth = 1.2f * density
                    strokePaint.color = baseCol
                    canvas.drawLine(bx + bw * 0.5f, top, bx + bw * 0.5f, top - 14f * density, strokePaint)
                    if (dark) {
                        val blink = 0.35f + 0.65f * sin((elapsedSec * 2.1f + b.windowSeed).toDouble()).toFloat()
                        fillPaint.color = Color.argb((blink * 175f).toInt().coerceIn(0, 220), 240, 105, 95)
                        canvas.drawCircle(bx + bw * 0.5f, top - 14f * density, 1.6f * density, fillPaint)
                    }
                } else if (b.spireType == 2) {
                    val crownH = 5f * density
                    canvas.drawRect(bx + bw * 0.18f, top - crownH, bx + bw * 0.82f, top, fillPaint)
                }

                // Building windows
                val cols = (bw / (7.5f * density)).toInt().coerceIn(2, 5)
                val rows = (bh / (9.5f * density)).toInt().coerceIn(2, 8)
                val winW = 2.6f * density
                val winH = 3.2f * density
                val padX = (bw - cols * winW) / (cols + 1)
                val padY = (bh - 6f * density - rows * winH) / (rows + 1)
                for (row in 0 until rows) {
                    for (col in 0 until cols) {
                        val hash = (b.windowSeed * 31 + row * 17 + col * 13) and 0xFF
                        if (hash % 3 == 0) continue
                        val wx = bx + padX + col * (winW + padX)
                        val wy = top + 4f * density + padY + row * (winH + padY)
                        if (dark) {
                            val isAccent = (hash % 5 == 0)
                            val twinkle = 0.72f + 0.28f * sin((elapsedSec * 0.5f + hash).toDouble()).toFloat()
                            val wa = (twinkle * (if (layer == 1) 115f else 68f) * alphaMul).toInt().coerceIn(0, 210)
                            fillPaint.color = if (isAccent) {
                                Color.argb(wa, ar, ag, ab)
                            } else {
                                Color.argb(wa, 248, 214, 146)
                            }
                        } else {
                            val wa = ((if (layer == 1) 52f else 32f) * alphaMul).toInt().coerceIn(0, 110)
                            fillPaint.color = Color.argb(wa, 255, 255, 255)
                        }
                        canvas.drawRect(wx, wy, wx + winW, wy + winH, fillPaint)
                    }
                }
            }
        }

        // Roadway bands (upper horizon boulevard + lower avenue glowing through frosted keypad)
        val upperRoadY = horizonY + 12f * density
        val lowerRoadY = h * 0.64f
        val roadCol = if (dark) {
            Color.argb((90 * alphaMul).toInt().coerceAtMost(150), 14, 20, 28)
        } else {
            Color.argb((42 * alphaMul).toInt().coerceAtMost(90), 96, 112, 126)
        }
        fillPaint.color = roadCol
        canvas.drawRect(0f, horizonY, w, upperRoadY + 14f * density, fillPaint)
        canvas.drawRect(0f, lowerRoadY - 12f * density, w, lowerRoadY + 18f * density, fillPaint)

        // Subtle dashed lane divider
        strokePaint.strokeWidth = 1.0f * density
        strokePaint.color = if (dark) Color.argb(46, ar, ag, ab) else Color.argb(55, 255, 255, 255)
        var dx = 0f
        while (dx < w) {
            canvas.drawLine(dx, horizonY + 13f * density, dx + 14f * density, horizonY + 13f * density, strokePaint)
            canvas.drawLine(dx, lowerRoadY + 3f * density, dx + 16f * density, lowerRoadY + 3f * density, strokePaint)
            dx += 28f * density
        }

        // Passing vehicles
        for (v in cityVehicles) {
            val laneY = when (v.lane) {
                0 -> horizonY + 8f * density
                1 -> horizonY + 19f * density
                2 -> lowerRoadY - 3f * density
                else -> lowerRoadY + 10f * density
            }
            val cx = v.xFrac * w
            val lenPx = v.lengthDp * density
            val hPx = v.heightDp * density
            val dir = if (v.speed >= 0f) 1f else -1f

            // Headlight cone & taillight streak
            val frontX = cx + dir * lenPx * 0.5f
            val rearX = cx - dir * lenPx * 0.5f
            if (dark) {
                // Warm headlight beam cone
                val beamLen = (26f + v.lengthDp * 0.5f) * density * dir
                headlightPath.rewind()
                headlightPath.moveTo(frontX, laneY - hPx * 0.25f)
                headlightPath.lineTo(frontX + beamLen, laneY - hPx * 0.85f)
                headlightPath.lineTo(frontX + beamLen, laneY + hPx * 0.35f)
                headlightPath.close()
                fillPaint.color = Color.argb((46 * alphaMul).toInt().coerceAtMost(120), 255, 236, 178)
                canvas.drawPath(headlightPath, fillPaint)

                // Red taillight streak
                strokePaint.strokeWidth = 2.0f * density
                strokePaint.color = Color.argb((120 * alphaMul).toInt().coerceAtMost(215), 240, 88, 82)
                canvas.drawLine(rearX, laneY - hPx * 0.28f, rearX - dir * 14f * density, laneY - hPx * 0.28f, strokePaint)
            }

            // Vehicle body silhouette
            val bodyCol = if (dark) {
                Color.argb((185 * alphaMul).toInt().coerceAtMost(235), 28, 40, 52)
            } else {
                if (v.bodyType == 2) Color.argb((125 * alphaMul).toInt().coerceAtMost(190), ar, ag, ab)
                else Color.argb((130 * alphaMul).toInt().coerceAtMost(195), 70, 84, 98)
            }
            fillPaint.color = bodyCol
            vehicleRect.set(cx - lenPx * 0.5f, laneY - hPx, cx + lenPx * 0.5f, laneY)
            canvas.drawRoundRect(vehicleRect, 2.5f * density, 2.5f * density, fillPaint)

            // Cabin roof for sedans/SUVs
            if (v.bodyType != 2) {
                val cabinW = lenPx * (if (v.bodyType == 1) 0.68f else 0.54f)
                val cabinH = hPx * 0.58f
                vehicleRect.set(cx - cabinW * 0.5f, laneY - hPx - cabinH * 0.72f, cx + cabinW * 0.5f, laneY - hPx * 0.7f)
                canvas.drawRoundRect(vehicleRect, 2.2f * density, 2.2f * density, fillPaint)
            }

            // Headlight & taillight dots
            fillPaint.color = if (dark) Color.argb(230, 255, 245, 200) else Color.argb(175, 255, 245, 210)
            canvas.drawCircle(frontX - dir * 1.2f * density, laneY - hPx * 0.32f, 1.5f * density, fillPaint)
            fillPaint.color = if (dark) Color.argb(220, 245, 86, 80) else Color.argb(150, 224, 96, 86)
            canvas.drawCircle(rearX + dir * 1.2f * density, laneY - hPx * 0.32f, 1.4f * density, fillPaint)
        }
    }

    // =========================================================================
    //  Eiffel Tower Background (Day & Night) + Random Flock of Birds Passing By
    // =========================================================================

    private fun drawEiffelTowerScene(canvas: Canvas, w: Float, h: Float, boost: Float, dark: Boolean) {
        val ar = Color.red(accentColor); val ag = Color.green(accentColor); val ab = Color.blue(accentColor)
        val alphaMul = boost.coerceIn(1f, 1.45f)

        if (dark) {
            // Twinkling Parisian night sky stars
            for (s in starParticles) {
                val twinkle = 0.40f + 0.60f * sin((elapsedSec * s.swayFreq + s.phase).toDouble()).toFloat()
                val a = (s.baseAlpha * twinkle * alphaMul).coerceIn(0f, 0.85f)
                val r = if (s.variant == 0) ar else 230
                val g = if (s.variant == 0) ag else 242
                val b = if (s.variant == 0) ab else 255
                fillPaint.color = Color.argb((a * 235f).toInt(), r, g, b)
                canvas.drawCircle(s.xFrac * w, s.yFrac * h, s.sizeDp * density, fillPaint)
            }
        } else {
            // Soft drifting Parisian daytime clouds
            for (i in 0 until 3) {
                val drift = ((elapsedSec * (0.011f + i * 0.004f) + i * 0.34f) % 1.38f) - 0.19f
                val cx = drift * w
                val cy = (0.14f + i * 0.11f) * h
                val cw = (54f + i * 18f) * density
                val ch = (13f + i * 4f) * density
                fillPaint.color = Color.argb((34 * alphaMul).toInt().coerceAtMost(85), 255, 255, 255)
                canvas.drawOval(cx - cw, cy - ch, cx + cw, cy + ch, fillPaint)
                canvas.drawOval(cx - cw * 0.55f, cy - ch * 1.45f, cx + cw * 0.45f, cy + ch * 0.65f, fillPaint)
            }
        }

        // Eiffel Tower positioned on the left (balancing right-aligned calculator display numbers)
        val cx = w * 0.25f
        val baseY = h * 0.485f
        val towerH = h * 0.39f
        val topY = baseY - towerH
        val baseHalfW = (w * 0.145f).coerceIn(44f * density, 95f * density)

        // Night sweeping beacon beam from the spire tip
        if (dark) {
            val beamAngle = -14f + sin((elapsedSec * 0.55f).toDouble()).toFloat() * 34f
            val beamLen = w * 0.85f
            val r1 = Math.toRadians((beamAngle - 5.5f).toDouble())
            val r2 = Math.toRadians((beamAngle + 5.5f).toDouble())
            rayPath.rewind()
            rayPath.moveTo(cx, topY + towerH * 0.06f)
            rayPath.lineTo(cx + (cos(r1) * beamLen).toFloat(), topY + towerH * 0.06f + (sin(r1) * beamLen).toFloat())
            rayPath.lineTo(cx + (cos(r2) * beamLen).toFloat(), topY + towerH * 0.06f + (sin(r2) * beamLen).toFloat())
            rayPath.close()
            fillPaint.color = Color.argb((26 * alphaMul).toInt().coerceAtMost(70), ar, ag, ab)
            canvas.drawPath(rayPath, fillPaint)
        }

        val towerStrokeCol = if (dark) {
            Color.argb((170 * alphaMul).toInt().coerceAtMost(235), 214, 198, 162)
        } else {
            Color.argb((120 * alphaMul).toInt().coerceAtMost(195), 74, 88, 102)
        }
        val towerFillCol = if (dark) {
            Color.argb((125 * alphaMul).toInt().coerceAtMost(195), 34, 46, 58)
        } else {
            Color.argb((78 * alphaMul).toInt().coerceAtMost(145), 92, 106, 120)
        }

        // Main hyperbolic silhouette (outer contour)
        val deck1Y = baseY - towerH * 0.22f
        val deck1HW = baseHalfW * 0.62f
        val deck2Y = baseY - towerH * 0.44f
        val deck2HW = baseHalfW * 0.34f
        val summitY = topY + towerH * 0.10f
        val summitHW = baseHalfW * 0.10f

        towerPath.rewind()
        // Left outer hyperbolic curve from base to summit
        towerPath.moveTo(cx - baseHalfW, baseY)
        towerPath.quadTo(cx - baseHalfW * 0.46f, baseY - towerH * 0.42f, cx - summitHW, summitY)
        towerPath.lineTo(cx + summitHW, summitY)
        // Right outer hyperbolic curve from summit to base
        towerPath.quadTo(cx + baseHalfW * 0.46f, baseY - towerH * 0.42f, cx + baseHalfW, baseY)
        // Inner right leg + base arch + inner left leg
        towerPath.lineTo(cx + baseHalfW * 0.56f, baseY)
        towerPath.quadTo(cx + baseHalfW * 0.36f, baseY - towerH * 0.17f, cx, baseY - towerH * 0.17f)
        towerPath.quadTo(cx - baseHalfW * 0.36f, baseY - towerH * 0.17f, cx - baseHalfW * 0.56f, baseY)
        towerPath.close()

        fillPaint.color = towerFillCol
        canvas.drawPath(towerPath, fillPaint)
        strokePaint.strokeWidth = 1.6f * density
        strokePaint.color = towerStrokeCol
        canvas.drawPath(towerPath, strokePaint)

        // 1st & 2nd observation decks + summit platform
        fillPaint.color = towerStrokeCol
        canvas.drawRect(cx - deck1HW * 1.12f, deck1Y - 2.6f * density, cx + deck1HW * 1.12f, deck1Y + 2.6f * density, fillPaint)
        canvas.drawRect(cx - deck2HW * 1.16f, deck2Y - 2.2f * density, cx + deck2HW * 1.16f, deck2Y + 2.2f * density, fillPaint)
        canvas.drawRect(cx - summitHW * 1.45f, summitY - 1.8f * density, cx + summitHW * 1.45f, summitY + 2.2f * density, fillPaint)

        // Spire antenna at top
        strokePaint.strokeWidth = 1.5f * density
        strokePaint.color = towerStrokeCol
        canvas.drawLine(cx, summitY - 1.8f * density, cx, topY, strokePaint)

        // Subtle lattice X-bracing lines inside the upper shaft
        strokePaint.strokeWidth = 0.9f * density
        strokePaint.color = Color.argb((95 * alphaMul).toInt().coerceAtMost(175), Color.red(towerStrokeCol), Color.green(towerStrokeCol), Color.blue(towerStrokeCol))
        val latticeSteps = 5
        for (k in 0 until latticeSteps) {
            val f0 = k.toFloat() / latticeSteps
            val f1 = (k + 1).toFloat() / latticeSteps
            val y0 = deck2Y - (deck2Y - summitY) * f0
            val y1 = deck2Y - (deck2Y - summitY) * f1
            val hw0 = deck2HW + (summitHW - deck2HW) * f0
            val hw1 = deck2HW + (summitHW - deck2HW) * f1
            canvas.drawLine(cx - hw0 * 0.85f, y0, cx + hw1 * 0.85f, y1, strokePaint)
            canvas.drawLine(cx + hw0 * 0.85f, y0, cx - hw1 * 0.85f, y1, strokePaint)
        }

        // Base Champ de Mars treeline silhouettes
        fillPaint.color = if (dark) {
            Color.argb((95 * alphaMul).toInt().coerceAtMost(155), 18, 28, 36)
        } else {
            Color.argb((58 * alphaMul).toInt().coerceAtMost(110), 96, 114, 118)
        }
        for (i in 0 until 7) {
            val tx = cx - baseHalfW * 1.55f + i * baseHalfW * 0.52f
            val tr = (10f + (i % 3) * 4.5f) * density
            canvas.drawCircle(tx, baseY + 2f * density, tr, fillPaint)
        }

        // Night mode sparkling Eiffel lights
        if (dark) {
            for ((xOff, hFrac, ph) in eiffelSparkles) {
                val tw = sin((elapsedSec * 3.8f + ph).toDouble()).toFloat()
                if (tw <= 0.15f) continue
                val sx = cx + xOff * baseHalfW * 1.5f
                val sy = baseY - hFrac * towerH * 0.90f
                val isAccent = (ph > 4.2f)
                val sa = (tw * tw * 225f * alphaMul).toInt().coerceIn(0, 245)
                fillPaint.color = if (isAccent) Color.argb(sa, ar, ag, ab) else Color.argb(sa, 255, 232, 168)
                canvas.drawCircle(sx, sy, (1.1f + tw * 1.2f) * density, fillPaint)
            }
        }

        // Random flock of birds passing by (both day and night)
        if (flockActive && flockMembers.isNotEmpty()) {
            strokePaint.strokeWidth = 1.45f * density
            strokePaint.color = if (dark) {
                Color.argb((155 * alphaMul).toInt().coerceAtMost(220), ar, ag, ab)
            } else {
                Color.argb((145 * alphaMul).toInt().coerceAtMost(215), 54, 66, 78)
            }
            for (b in flockMembers) {
                val bx = (flockLeadXFrac + b.offsetXFrac) * w
                val bob = sin((elapsedSec * 1.8f + b.wingPhase).toDouble()).toFloat() * 3.5f * density
                val by = (flockLeadYFrac + b.offsetYFrac) * h + bob
                val span = 6.2f * density * b.scale
                val flap = sin((elapsedSec * b.wingFreq + b.wingPhase).toDouble()).toFloat()
                val wingTipY = -flap * 4.2f * density * b.scale
                val midLift = -abs(flap) * 1.8f * density * b.scale - 1.2f * density

                birdPath.rewind()
                birdPath.moveTo(bx - span, by + wingTipY)
                birdPath.quadTo(bx - span * 0.45f, by + midLift, bx, by)
                birdPath.quadTo(bx + span * 0.45f, by + midLift, bx + span, by + wingTipY)
                canvas.drawPath(birdPath, strokePaint)
            }
        }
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
