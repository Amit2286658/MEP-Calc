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
    SPIRAL("spiral", "Spiral"),
    RIBBON("ribbon", "Ribbon"),
    PARTICLES("particles", "Particles"),
    SLIDE_FADE("slide_fade", "Slide & Fade"),
    BEND_JUMP("bend_jump", "Bend Jump");

    companion object {
        private val allStyles = values()
        fun fromKey(key: String?): TabBarAnimStyle =
            allStyles.firstOrNull { it.key == key } ?: SPIRAL

        fun randomExcluding(prev: TabBarAnimStyle?): TabBarAnimStyle {
            if (allStyles.size <= 1) return allStyles[0]
            val candidates = allStyles.filter { it != prev }
            return candidates[Random.nextInt(candidates.size)]
        }
    }
}

/**
 * Animated bottom tab bar indicator supporting a user-selectable transition style
 * (with an off mode that falls back to the default sliding pill animation):
 * 1. [TabBarAnimStyle.SPIRAL] — bar coils upward into a tight spiral/circle midway between
 *    icons, then spirals back out to settle as the target icon's bottom bar.
 * 2. [TabBarAnimStyle.RIBBON] — bar twists around its horizontal axis like a silk ribbon
 *    with front/back lighting sheen, then untwists flat onto the target icon.
 * 3. [TabBarAnimStyle.PARTICLES] — bar fragments into micro-particles while sliding out,
 *    streams across, and coalesces back into the solid bottom bar on landing.
 * 4. [TabBarAnimStyle.SLIDE_FADE] — slides & fades out from the current tab icon and slides &
 *    fades in on the target tab icon with spring physics at both launch and landing.
 * 5. [TabBarAnimStyle.BEND_JUMP] — grabs the bar's center and leaps directly to the target
 *    icon with elastic bending physics and damped-spring oscillation on takeoff and landing.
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
    var customAnimEnabled: Boolean = true
    var selectedStyle: TabBarAnimStyle = TabBarAnimStyle.SPIRAL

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

    /** Called when a user drag starts (uses the user-selected style or default slide when disabled). */
    fun onSwipeStarted() {
        // Style is now user-selected via Info options rather than randomised per swipe.
    }

    /**
     * Drives the transition directly from ViewPager2 `positionOffset` (reverses cleanly on cancel).
     * [travelBackward] means the finger is moving towards lower page indices, where the pager
     * reports the lower page first and counts the offset down; in that case the source/target
     * are swapped and progress is inverted so the flourish plays forward along the finger.
     */
    fun updateSwipeBar(
        fLeft: Float, fRight: Float,
        tLeft: Float, tRight: Float,
        offset: Float,
        color: Int,
        travelBackward: Boolean = false
    ) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        accentColor = color
        val o = offset.coerceIn(0f, 1f)

        val fromL = if (travelBackward) tLeft else fLeft
        val fromR = if (travelBackward) tRight else fRight
        val toL = if (travelBackward) fLeft else tLeft
        val toR = if (travelBackward) fRight else tRight
        val p = if (travelBackward) 1f - o else o

        if (p <= 0.004f) {
            isTransitioning = false
            restLeft = fromL
            restRight = fromR
        } else if (p >= 0.996f) {
            isTransitioning = false
            restLeft = toL
            restRight = toR
        } else {
            isTransitioning = true
            fromLeft = fromL
            fromRight = fromR
            toLeft = toL
            toRight = toR
            progress = p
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
            duration = 260L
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


    /**
     * Sweeps the indicator bar sequentially through every intermediate tab waypoint
     * `[waypoints[0] -> waypoints[1] -> ... -> waypoints.last()]` when a non-neighbouring
     * tab icon is tapped, lighting up each icon as the bar passes through it.
     */
    fun launchSteppedTapBar(
        waypoints: List<Pair<Float, Float>>,
        color: Int,
        onStepProgress: ((stepIndex: Int, stepProgress: Float) -> Unit)? = null
    ) {
        if (waypoints.size < 2) return
        if (waypoints.size == 2) {
            launchTapBar(
                waypoints[0].first, waypoints[0].second,
                waypoints[1].first, waypoints[1].second,
                color,
                isNeighbour = true
            ) { p -> onStepProgress?.invoke(0, p) }
            return
        }

        tapAnimator?.cancel()
        settleAnimator?.cancel()
        accentColor = color
        isTransitioning = true
        settleScaleX = 1f

        val hopCount = waypoints.size - 1
        val totalDur = if (customAnimEnabled) {
            (hopCount * 220L).coerceIn(380L, 820L)
        } else {
            (hopCount * 160L).coerceIn(220L, 520L)
        }

        tapAnimator = ValueAnimator.ofFloat(0f, hopCount.toFloat()).apply {
            duration = totalDur
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val v = (anim.animatedValue as Float).coerceIn(0f, hopCount.toFloat())
                val hopIdx = v.toInt().coerceIn(0, hopCount - 1)
                val hopP = (v - hopIdx).coerceIn(0f, 1f)
                fromLeft = waypoints[hopIdx].first
                fromRight = waypoints[hopIdx].second
                toLeft = waypoints[hopIdx + 1].first
                toRight = waypoints[hopIdx + 1].second
                progress = hopP
                onStepProgress?.invoke(hopIdx, hopP)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === tapAnimator) tapAnimator = null
                    if (cancelled) return
                    val last = waypoints.last()
                    restLeft = last.first
                    restRight = last.second
                    isTransitioning = false
                    onStepProgress?.invoke(hopCount - 1, 1f)
                    playSettleSpring(last.first, last.second, accentColor)
                }
            })
            start()
        }
    }

    /**
     * Launches a direct single-hop animation from `[fLeft..fRight]` to `[tLeft..tRight]` on tab icon click.
     */
    fun launchTapBar(
        fLeft: Float, fRight: Float,
        tLeft: Float, tRight: Float,
        color: Int,
        isNeighbour: Boolean,
        onProgress: ((Float) -> Unit)? = null
    ) {
        tapAnimator?.cancel()
        settleAnimator?.cancel()
        accentColor = color
        fromLeft = fLeft
        fromRight = fRight
        toLeft = tLeft
        toRight = tRight
        isTransitioning = true
        settleScaleX = 1f

        val dur = if (!customAnimEnabled) {
            if (isNeighbour) 220L else 280L
        } else when (selectedStyle) {
            TabBarAnimStyle.SLIDE_FADE -> if (isNeighbour) 440L else 480L
            TabBarAnimStyle.BEND_JUMP -> if (isNeighbour) 460L else 520L
            else -> if (isNeighbour) 380L else 430L
        }
        val useLinear = customAnimEnabled && (selectedStyle == TabBarAnimStyle.SLIDE_FADE || selectedStyle == TabBarAnimStyle.BEND_JUMP)

        tapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = if (useLinear) LinearInterpolator() else DecelerateInterpolator(1.25f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                progress = p
                onProgress?.invoke(p)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === tapAnimator) tapAnimator = null
                    if (cancelled) return
                    isTransitioning = false
                    restLeft = tLeft
                    restRight = tRight
                    onProgress?.invoke(1f)
                    if (!customAnimEnabled || selectedStyle == TabBarAnimStyle.SLIDE_FADE || selectedStyle == TabBarAnimStyle.BEND_JUMP) {
                        // Default slide and built-in end springs settle cleanly
                        settleScaleX = 1f
                        invalidate()
                    } else {
                        playSettleSpring(tLeft, tRight, color)
                    }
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
        if (!customAnimEnabled) {
            drawDefaultSlideBar(canvas, p, barTop, barBottom, solid)
            return
        }
        when (selectedStyle) {
            TabBarAnimStyle.SPIRAL -> drawSpiralBar(canvas, p, barCy, solid)
            TabBarAnimStyle.RIBBON -> drawRibbonTwistBar(canvas, p, barCy, solid)
            TabBarAnimStyle.PARTICLES -> drawParticleMorphBar(canvas, p, barTop, barBottom, solid)
            TabBarAnimStyle.SLIDE_FADE -> drawSlideFadeSpringBar(canvas, p, barTop, barBottom, solid)
            TabBarAnimStyle.BEND_JUMP -> drawBendJumpBar(canvas, p, barCy, solid)
        }
    }

    /**
     * DEFAULT: Smooth sliding pill bar with subtle mid-transition elastic stretch along the bottom edge.
     */
    private fun drawDefaultSlideBar(canvas: Canvas, p: Float, barTop: Float, barBottom: Float, solid: Int) {
        val stretchPx = (sin(p * PI) * 8.0 * density).toFloat()
        val left = fromLeft + (toLeft - fromLeft) * p - stretchPx * 0.5f
        val right = fromRight + (toRight - fromRight) * p + stretchPx * 0.5f
        barRect.set(left, barTop, right, barBottom)
        fillPaint.color = solid
        canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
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
        val coil = sin(p * PI).toFloat()
        val liftY = barCy - coil * (height * 0.44f)
        val curW = fW + (tW - fW) * p

        strokePaint.color = solid
        strokePaint.strokeWidth = barHeightPx * (1f - 0.18f * coil)

        val samples = 28
        val maxRadius = (8.5f * density)
        val turns = 1.25f * coil
        val spinOffset = p * 2.0f * PI.toFloat() * dir

        path.rewind()
        for (i in 0..samples) {
            val u = i.toFloat() / samples
            val centered = (u - 0.5f) * 2f

            val lineX = cx + centered * (curW * 0.5f) * (1f - coil * 0.85f)
            val lineY = liftY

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
        val twistEnv = sin(p * PI).toFloat()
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
            val x1 = x0 + segW + 0.6f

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
        val barCy = (barTop + barBottom) * 0.5f
        val r = Color.red(solid)
        val g = Color.green(solid)
        val b = Color.blue(solid)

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

        val particleAlpha = (sin(p * PI).toFloat() * 1.45f).coerceIn(0f, 1f)
        if (particleAlpha > 0.02f) {
            for (s in shards) {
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

    /**
     * 4. SLIDE & FADE WITH BEGINNING + END SPRING:
     * Launches off the current tab with a spring recoil/anticipation kick while sliding & fading out,
     * then slides & fades in onto the target tab with damped-spring overshoot and elastic settle.
     */
    private fun drawSlideFadeSpringBar(canvas: Canvas, p: Float, barTop: Float, barBottom: Float, solid: Int) {
        val fCx = (fromLeft + fromRight) * 0.5f
        val tCx = (toLeft + toRight) * 0.5f
        val fHalfW = (fromRight - fromLeft) * 0.5f
        val tHalfW = (toRight - toLeft) * 0.5f
        val dir = if (tCx >= fCx) 1f else -1f
        val slideDist = 26f * density
        val r = Color.red(solid)
        val g = Color.green(solid)
        val b = Color.blue(solid)

        // Phase 1 (0.00..0.48): spring-anticipation launch slide & fade out from current tab
        if (p < 0.48f) {
            val u = (p / 0.48f).coerceIn(0f, 1f)
            // Spring launch curve: brief backward anticipation (-0.18) then snappy acceleration out
            val tLaunch = u * 0.48
            val launchRecoil = -(exp(-9.0 * tLaunch) * sin(tLaunch * 26.0)).toFloat() * 0.42f
            val slideFrac = (u * u * (2.2f - 1.2f * u) + launchRecoil).coerceIn(-0.28f, 1.25f)
            val cx = fCx + dir * slideDist * slideFrac
            val stretch = 1f + 0.24f * sin(u * PI).toFloat() - 0.12f * launchRecoil
            val alpha = (1f - u * u).coerceIn(0f, 1f)

            val hw = fHalfW * stretch
            barRect.set(cx - hw, barTop, cx + hw, barBottom)
            fillPaint.color = Color.argb((alpha * 255f).toInt(), r, g, b)
            canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
        }

        // Phase 2 (0.38..1.00): slight overlap, damped-spring slide & fade in on target tab
        if (p > 0.38f) {
            val v = ((p - 0.38f) / 0.62f).coerceIn(0f, 1f)
            val tEnd = v * 0.56
            val decay = exp(-7.0 * tEnd)
            // Classic underdamped spring step (overshoots slightly past target then settles crisply)
            val springRem = (decay * (cos(22.0 * tEnd) + (7.0 / 22.0) * sin(22.0 * tEnd))).toFloat()
            val pulse = (decay * sin(22.0 * tEnd)).toFloat()

            val cx = tCx - dir * slideDist * springRem
            val hw = tHalfW * (1f + 0.18f * pulse)
            val alpha = (v / 0.28f).coerceIn(0f, 1f)

            barRect.set(cx - hw, barTop, cx + hw, barBottom)
            fillPaint.color = Color.argb((alpha * 255f).toInt(), r, g, b)
            canvas.drawRoundRect(barRect, barHeightPx * 0.5f, barHeightPx * 0.5f, fillPaint)
        }
    }

    /**
     * 5. BEND JUMP (GRABBED CENTER):
     * Grabs the bar's center and leaps directly to the target tab with real elastic bending physics
     * and damped-spring oscillation on both takeoff and landing.
     */
    private fun drawBendJumpBar(canvas: Canvas, p: Float, barCy: Float, solid: Int) {
        val fCx = (fromLeft + fromRight) * 0.5f
        val tCx = (toLeft + toRight) * 0.5f
        val fHalfW = ((fromRight - fromLeft) * 0.5f).coerceAtLeast(8f * density)
        val tHalfW = ((toRight - toLeft) * 0.5f).coerceAtLeast(8f * density)
        val travel = tCx - fCx
        val dir = if (travel >= 0f) 1f else -1f

        // Center spring motion: slight launch recoil + underdamped landing settle
        val launchKick = if (p < 0.30f) {
            val u = p / 0.30f
            -(exp(-8.5 * u * 0.5) * sin(u * PI * 2.0)).toFloat() * 0.08f
        } else 0f

        val tMain = p * 0.58
        val decayMain = exp(-7.2 * tMain)
        val springStep = (1.0 - decayMain * (cos(18.0 * tMain) + (7.2 / 18.0) * sin(18.0 * tMain))).toFloat()
        val smoothP = (p * p * (3f - 2f * p))
        // Blend smooth travel with spring overshoot at the end
        val centerFrac = (smoothP * 0.55f + springStep * 0.45f + launchKick).coerceIn(-0.10f, 1.12f)

        val centerX = fCx + travel * centerFrac

        // Jump height scales subtly with distance so far jumps clear the icons gracefully
        val distDp = (abs(travel) / density).coerceIn(36f, 260f)
        val maxJumpH = (12f + (distDp / 260f) * 14f) * density

        // Vertical arc for the grabbed center (lifts early, lands around p = 0.78, then spring-bounces)
        val flightP = (p / 0.78f).coerceIn(0f, 1f)
        val arcY = sin(flightP * PI).toFloat()
        val startSpringY = if (p < 0.25f) {
            val u = p / 0.25f
            (exp(-7.0 * u * 0.5) * sin(u * PI * 2.2)).toFloat() * 2.6f * density
        } else 0f
        val endSpringY = if (p > 0.74f) {
            val v = (p - 0.74f) / 0.26f
            val tv = v * 0.52
            (exp(-7.5 * tv) * sin(tv * 26.0)).toFloat() * 3.8f * density
        } else 0f

        val centerY = barCy - arcY * maxJumpH + startSpringY + endSpringY

        // Ends lag behind the grabbed center both horizontally and vertically -> genuine elastic bend!
        val lagP = ((p - 0.09f) / 0.91f).coerceIn(0f, 1f)
        val endSmooth = lagP * lagP * (3f - 2f * lagP)
        val endCenterX = fCx + travel * (endSmooth * 0.82f + centerFrac * 0.18f)

        // Dynamic bend amount:
        // - During takeoff/ascent: center is pulled UP, so ends droop DOWN (+bendY)
        // - During descent/landing: center lands FIRST, so ends whip UP (-bendY) and ring with damped spring
        val ascentDroop = sin(flightP * PI).toFloat() * (1f - flightP * 1.15f) * (10.5f * density)
        val landingWhip = if (p > 0.62f) {
            val v = (p - 0.62f) / 0.38f
            val tv = v * 0.55
            -(exp(-6.8 * tv) * sin(tv * 24.0)).toFloat() * (7.2f * density)
        } else 0f
        val endBendY = ascentDroop + landingWhip

        val curHalfW = (fHalfW + (tHalfW - fHalfW) * smoothP) * (1f - 0.16f * arcY)
        // Trailing end lags slightly more horizontally than leading end for aerodynamic whip feel
        val horizLag = dir * (4.5f * density) * arcY
        val leftX = endCenterX - curHalfW - horizLag * (if (dir > 0f) 1f else 0.35f)
        val rightX = endCenterX + curHalfW - horizLag * (if (dir > 0f) 0.35f else 1f)
        val leftY = (centerY + endBendY).coerceAtMost(barCy + 2.5f * density)
        val rightY = (centerY + endBendY).coerceAtMost(barCy + 2.5f * density)

        // Compute quadratic Bezier control point so the curve passes EXACTLY through (centerX, centerY) at t=0.5
        val ctrlX = 2f * centerX - 0.5f * (leftX + rightX)
        val ctrlY = 2f * centerY - 0.5f * (leftY + rightY)

        strokePaint.color = solid
        strokePaint.strokeWidth = barHeightPx * (1f + 0.10f * arcY)
        path.rewind()
        path.moveTo(leftX, leftY)
        path.quadTo(ctrlX, ctrlY, rightX, rightY)
        canvas.drawPath(path, strokePaint)
    }
}
