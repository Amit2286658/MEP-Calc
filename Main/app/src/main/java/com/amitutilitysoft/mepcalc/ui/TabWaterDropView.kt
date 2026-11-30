package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class TabBarAnimStyle(val key: String, val label: String) {
    AUTO("auto", "Cycle All"),
    SPIRAL("spiral", "Spiral"),
    RIBBON("ribbon", "Ribbon"),
    PARTICLES("particles", "Particles");

    companion object {
        fun fromKey(key: String?): TabBarAnimStyle =
            values().firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * Animated bottom tab bar indicator supporting three distinct neighbouring-tab transitions:
 * 1. [TabBarAnimStyle.SPIRAL] — bar coils upward into a tight spiral/circle midway between
 *    icons, then spirals back out to settle as the target icon's bottom bar.
 * 2. [TabBarAnimStyle.RIBBON] — bar twists around its horizontal axis like a silk ribbon
 *    with front/back lighting sheen, then untwists flat onto the target icon.
 * 3. [TabBarAnimStyle.PARTICLES] — bar fragments into micro-particles while sliding out,
 *    streams across, and coalesces back into the solid bottom bar on landing.
 *
 * Driven directly by ViewPager2 `positionOffset` during swipes (so cancelling midway
 * smoothly reverses the animation) and by a snappy animator on direct tab taps.
 */
class TabWaterDropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Shard(
        val slotFrac: Float,      // 0..1 position along the bar
        val arcHeightDp: Float,   // vertical lift during flight
        val spreadXDp: Float,     // horizontal scatter during flight
        val radiusDp: Float,
        val phase: Float
    )

    private val shards: List<Shard> = List(18) { i ->
        val r = Random(42071 + i * 53)
        Shard(
            slotFrac = i / 17f,
            arcHeightDp = 5f + r.nextFloat() * 14f,
            spreadXDp = (r.nextFloat() - 0.5f) * 14f,
            radiusDp = 1.4f + r.nextFloat() * 1.4f,
            phase = r.nextFloat() * 6.28318f
        )
    }

    private var accentColor: Int = Color.parseColor("#26B8C4")
    private var configuredStyle: TabBarAnimStyle = TabBarAnimStyle.AUTO
    private var activeStyle: TabBarAnimStyle = TabBarAnimStyle.SPIRAL
    private var cycleCounter: Int = 0

    // Resting bar geometry
    private var restLeft: Float = -1f
    private var restRight: Float = -1f

    // Active transition geometry
    private var isTransitioning: Boolean = false
    private var fromLeft: Float = 0f
    private var fromRight: Float = 0f
    private var toLeft: Float = 0f
    private var toRight: Float = 0f
    private var progress: Float = 0f

    // Subtle settle bounce on landing
    private var settleScaleX: Float = 1f
    private var tapAnimator: ValueAnimator? = null
    private var settleAnimator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private val barHeightPx = 3.5f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val barRect = RectF()
    private val path = Path()
    private val ribbonPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val isTapAnimating: Boolean
        get() = tapAnimator?.isRunning == true

    fun setAnimationStyle(style: TabBarAnimStyle) {
        configuredStyle = style
        if (style != TabBarAnimStyle.AUTO) {
            activeStyle = style
        }
    }

    private fun pickStyleForNewTransition() {
        activeStyle = if (configuredStyle == TabBarAnimStyle.AUTO) {
            val modes = arrayOf(TabBarAnimStyle.SPIRAL, TabBarAnimStyle.RIBBON, TabBarAnimStyle.PARTICLES)
            val chosen = modes[cycleCounter % modes.size]
            cycleCounter++
            chosen
        } else {
            configuredStyle
        }
    }

    /** Snaps the resting bottom bar onto `[left..right]` without animation. */
    fun snapToBar(left: Float, right: Float, color: Int) {
        if (isTapAnimating) return
        restLeft = left
        restRight = right
        accentColor = color
        isTransitioning = false
        settleScaleX = 1f
        invalidate()
    }

    /** Called when a user drag starts so `AUTO` cycles to the next animation cleanly once per swipe. */
    fun onSwipeStarted() {
        pickStyleForNewTransition()
    }

    /** Drives the transition directly from ViewPager2 `positionOffset` (reverses cleanly on cancel). */
    fun updateSwipeBar(
        fLeft: Float, fRight: Float,
        tLeft: Float, tRight: Float,
        offset: Float,
        color: Int
    ) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        accentColor = color
        val o = offset.coerceIn(0f, 1f)
        if (o <= 0.004f) {
            isTransitioning = false
            restLeft = fLeft
            restRight = fRight
        } else if (o >= 0.996f) {
            isTransitioning = false
            restLeft = tLeft
            restRight = tRight
        } else {
            isTransitioning = true
            fromLeft = fLeft
            fromRight = fRight
            toLeft = tLeft
            toRight = tRight
            progress = o
        }
        settleScaleX = 1f
        invalidate()
    }

    /** Plays a crisp horizontal elastic settle on the final resting bar. */
    fun playSettleSpring(left: Float, right: Float, color: Int) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        restLeft = left
        restRight = right
        accentColor = color
        isTransitioning = false

        settleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.55
                val osc = (exp(-7.5 * t) * sin(t * 24.0)).toFloat()
                settleScaleX = 1f + 0.14f * osc
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === settleAnimator) settleAnimator = null
                    settleScaleX = 1f
                    invalidate()
                }
            })
            start()
        }
    }

    /** Launches the active bar animation on direct tab icon click. */
    fun launchTapBar(
        fLeft: Float, fRight: Float,
        tLeft: Float, tRight: Float,
        color: Int,
        isNeighbour: Boolean,
        onProgress: ((Float) -> Unit)? = null
    ) {
        tapAnimator?.cancel()
        settleAnimator?.cancel()
        pickStyleForNewTransition()
        accentColor = color
        fromLeft = fLeft
        fromRight = fRight
        toLeft = tLeft
        toRight = tRight
        isTransitioning = true
        settleScaleX = 1f

        val dur = if (isNeighbour) 360L else 260L
        tapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.25f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                progress = p
                onProgress?.invoke(p)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === tapAnimator) tapAnimator = null
                    isTransitioning = false
                    restLeft = tLeft
                    restRight = tRight
                    onProgress?.invoke(1f)
                    playSettleSpring(tLeft, tRight, color)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        tapAnimator?.cancel(); tapAnimator = null
        settleAnimator?.cancel(); settleAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        if (!isTransitioning && restLeft < 0f) return

        val solid = accentColor or (0xFF shl 24)
        val barBottom = height.toFloat()
        val barTop = barBottom - barHeightPx
        val barCy = barBottom - barHeightPx * 0.5f

        if (!isTransitioning) {
            val cx = (restLeft + restRight) * 0.5f
            val halfW = (restRight - restLeft) * 0.5f * settleScaleX
            barRect.set(cx - halfW, barTop, cx + halfW, barBottom)
            fillPaint.color = solid
            canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
            return
        }

        val p = progress.coerceIn(0f, 1f)
        when (activeStyle) {
            TabBarAnimStyle.SPIRAL, TabBarAnimStyle.AUTO -> drawSpiralBar(canvas, p, barCy, solid)
            TabBarAnimStyle.RIBBON -> drawRibbonTwistBar(canvas, p, barCy, solid)
            TabBarAnimStyle.PARTICLES -> drawParticleMorphBar(canvas, p, barTop, barBottom, solid)
        }
    }

    /**
     * 1. SPIRAL: Bar lifts off the source bottom edge, coils into a tight glowing spiral/circle
     * centered between the two icons at `p = 0.5`, then uncoils back into the target bottom bar.
     */
    private fun drawSpiralBar(canvas: Canvas, p: Float, barCy: Float, solid: Int) {
        val fCx = (fromLeft + fromRight) * 0.5f
        val tCx = (toLeft + toRight) * 0.5f
        val fW = (fromRight - fromLeft).coerceAtLeast(12f * density)
        val tW = (toRight - toLeft).coerceAtLeast(12f * density)
        val dir = if (tCx >= fCx) 1f else -1f

        val cx = fCx + (tCx - fCx) * p
        val coil = sin(p * PI).toFloat() // 0 at ends, 1 at midpoint
        val liftY = barCy - coil * (height * 0.44f)
        val curW = fW + (tW - fW) * p

        strokePaint.color = solid
        strokePaint.strokeWidth = barHeightPx * (1f - 0.18f * coil)

        // Blend continuously from a straight horizontal line (coil = 0) into a 1.35-turn spiral/circle (coil = 1)
        val samples = 28
        val maxRadius = (8.5f * density)
        val turns = 1.25f * coil
        val spinOffset = p * 2.0f * PI.toFloat() * dir

        path.rewind()
        for (i in 0..samples) {
            val u = i.toFloat() / samples // 0..1 along the bar
            val centered = (u - 0.5f) * 2f // -1..1

            // Straight bar point
            val lineX = cx + centered * (curW * 0.5f) * (1f - coil * 0.85f)
            val lineY = liftY

            // Spiral / circle point around (cx, liftY)
            val theta = spinOffset + centered * (turns * PI.toFloat())
            val rad = maxRadius * (0.45f + 0.55f * (1f - abs(centered) * 0.35f)) * coil
            val spiralX = cx + cos(theta.toDouble()).toFloat() * rad
            val spiralY = liftY + sin(theta.toDouble()).toFloat() * rad

            val x = lineX + (spiralX - lineX) * coil
            val y = lineY + (spiralY - lineY) * coil
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, strokePaint)
    }

    /**
     * 2. RIBBON TWIST: Bar glides across while twisting 360° along its horizontal axis like a
     * silk ribbon, with front/back shading and helical wave pinch, then untwists flat on arrival.
     */
    private fun drawRibbonTwistBar(canvas: Canvas, p: Float, barCy: Float, solid: Int) {
        val fCx = (fromLeft + fromRight) * 0.5f
        val tCx = (toLeft + toRight) * 0.5f
        val fW = (fromRight - fromLeft).coerceAtLeast(12f * density)
        val tW = (toRight - toLeft).coerceAtLeast(12f * density)
        val dir = if (tCx >= fCx) 1f else -1f

        val cx = fCx + (tCx - fCx) * p
        val twistEnv = sin(p * PI).toFloat() // 0 at rest, 1 at midpoint
        val curW = (fW + (tW - fW) * p) * (1f + 0.22f * twistEnv)
        val left = cx - curW * 0.5f
        val liftCy = barCy - twistEnv * (4.5f * density)

        val baseR = Color.red(solid)
        val baseG = Color.green(solid)
        val baseB = Color.blue(solid)
        val segments = 18
        val segW = curW / segments
        val phaseShift = p * 2.0 * PI * dir
        val maxHalfH = barHeightPx * 0.5f + twistEnv * (3.2f * density)

        for (i in 0 until segments) {
            val u0 = i.toFloat() / segments
            val u1 = (i + 1).toFloat() / segments
            val x0 = left + i * segW
            val x1 = x0 + segW + 0.6f // slight overlap prevents hairline seams

            // Helical twist angle along the ribbon length
            val a0 = phaseShift + u0 * PI * 2.0 * twistEnv
            val a1 = phaseShift + u1 * PI * 2.0 * twistEnv
            val c0 = cos(a0).toFloat()
            val c1 = cos(a1).toFloat()
            val s0 = sin(a0).toFloat()
            val s1 = sin(a1).toFloat()

            val h0 = maxOf(barHeightPx * 0.22f, abs(c0) * maxHalfH)
            val h1 = maxOf(barHeightPx * 0.22f, abs(c1) * maxHalfH)
            val yOff0 = s0 * 2.0f * density * twistEnv
            val yOff1 = s1 * 2.0f * density * twistEnv

            // Front face stays bright accent; back face deepens slightly for genuine 3D ribbon feel
            val facing = (c0 + c1) * 0.5f
            val shade = if (facing >= 0f) 1f else 0.68f + 0.22f * (1f + facing)
            fillPaint.color = Color.rgb(
                (baseR * shade).toInt().coerceIn(0, 255),
                (baseG * shade).toInt().coerceIn(0, 255),
                (baseB * shade).toInt().coerceIn(0, 255)
            )

            ribbonPath.rewind()
            ribbonPath.moveTo(x0, liftCy + yOff0 - h0)
            ribbonPath.lineTo(x1, liftCy + yOff1 - h1)
            ribbonPath.lineTo(x1, liftCy + yOff1 + h1)
            ribbonPath.lineTo(x0, liftCy + yOff0 + h0)
            ribbonPath.close()
            canvas.drawPath(ribbonPath, fillPaint)
        }
    }

    /**
     * 3. PARTICLES: Bar dissolves into glowing accent particles while sliding out from the
     * source icon, streams across in a soft arc, and re-forms seamlessly into the target bar.
     */
    private fun drawParticleMorphBar(canvas: Canvas, p: Float, barTop: Float, barBottom: Float, solid: Int) {
        val scatter = sin(p * PI).toFloat() // 0 at ends, 1 mid-flight
        val barCy = (barTop + barBottom) * 0.5f
        val r = Color.red(solid)
        val g = Color.green(solid)
        val b = Color.blue(solid)

        // Solid bar fades out near start (0..0.28) and fades back in near end (0.72..1.0)
        if (p < 0.28f) {
            val barAlpha = (1f - p / 0.28f).coerceIn(0f, 1f)
            val slide = (toLeft - fromLeft) * (p * 0.35f)
            barRect.set(fromLeft + slide, barTop, fromRight + slide, barBottom)
            fillPaint.color = Color.argb((barAlpha * 255f).toInt(), r, g, b)
            canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
        } else if (p > 0.72f) {
            val barAlpha = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
            val slide = (fromLeft - toLeft) * ((1f - p) * 0.35f)
            barRect.set(toLeft + slide, barTop, toRight + slide, barBottom)
            fillPaint.color = Color.argb((barAlpha * 255f).toInt(), r, g, b)
            canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
        }

        // Morphing micro-particles streaming from source bar slots to target bar slots
        val particleAlpha = (sin(p * PI).toFloat() * 1.45f).coerceIn(0f, 1f)
        if (particleAlpha > 0.02f) {
            for (s in shards) {
                // Slight per-particle stagger so trailing particles stream behind leading ones
                val localP = ((p * 1.18f) - (1f - s.slotFrac) * 0.14f).coerceIn(0f, 1f)
                val localArc = sin(localP * PI).toFloat()

                val startX = fromLeft + (fromRight - fromLeft) * s.slotFrac
                val endX = toLeft + (toRight - toLeft) * s.slotFrac
                val x = startX + (endX - startX) * localP +
                    sin((localP * 4.0 + s.phase).toDouble()).toFloat() * s.spreadXDp * density * localArc
                val y = barCy - localArc * s.arcHeightDp * density
                val rad = s.radiusDp * density * (0.65f + 0.55f * localArc)

                fillPaint.color = Color.argb((particleAlpha * 240f).toInt(), r, g, b)
                canvas.drawCircle(x, y, rad, fillPaint)
            }
        }
    }
}
