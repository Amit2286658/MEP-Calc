package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Gooey liquid metaball animation rendered behind/around tab icons in `tabBarContainer`.
 * Forms a soft translucent liquid pool around the active tab icon that stretches with
 * concave surface-tension bridges toward the destination tab on swipe or tap, snaps
 * cleanly across distant tabs, and settles with a gentle damped elastic wobble.
 */
class TabWaterDropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var liquidColor: Int = Color.parseColor("#26B8C4")
    private var poolCx: Float = -1f
    private var poolCy: Float = 0f

    // Active transition state (drag or tap launch)
    private var isFlowing: Boolean = false
    private var fromX: Float = 0f
    private var toX: Float = 0f
    private var flowProgress: Float = 0f
    private var wobblePhase: Float = 0f
    private var wobbleAmp: Float = 0f

    private var launchAnimator: ValueAnimator? = null

    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * resources.displayMetrics.density
    }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val metaballPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Snaps the resting liquid cushion behind the active tab icon (e.g. initial layout / theme change). */
    fun snapTo(cx: Float, cy: Float, color: Int) {
        if (launchAnimator?.isRunning == true) return
        poolCx = cx
        poolCy = cy
        liquidColor = color
        isFlowing = false
        wobbleAmp = 0f
        invalidate()
    }

    /**
     * Flows the liquid pool from [startX] to [endX] with a gooey surface-tension bridge,
     * snap-over, and damped liquid wobble on arrival (works for adjacent or distant tabs).
     */
    fun launchDrop(
        startX: Float,
        endX: Float,
        cy: Float,
        color: Int,
        onProgress: ((Float) -> Unit)? = null
    ) {
        launchAnimator?.cancel()
        liquidColor = color
        fromX = startX
        toX = endX
        poolCy = cy
        isFlowing = true

        val dist = abs(endX - startX)
        val density = resources.displayMetrics.density
        val dur = (380L + (dist / (density * 3.0f)).toLong().coerceIn(0L, 160L))

        launchAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                flowProgress = f
                // Damped liquid wobble peaks right as the mass lands (~0.62 -> 1.0)
                if (f > 0.55f) {
                    val wf = (f - 0.55f) / 0.45f
                    wobblePhase = wf * 14f
                    wobbleAmp = exp(-4.5 * wf).toFloat() * 0.24f
                } else {
                    wobbleAmp = 0f
                }
                poolCx = toX
                onProgress?.invoke(f)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === launchAnimator) launchAnimator = null
                    isFlowing = false
                    poolCx = endX
                    wobbleAmp = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    /** Continuously stretches the liquid pool between adjacent tabs during ViewPager2 swipe. */
    fun updateDragDrop(startX: Float, endX: Float, offset: Float, cy: Float, color: Int) {
        if (launchAnimator?.isRunning == true) return
        liquidColor = color
        poolCy = cy
        val o = offset.coerceIn(0f, 1f)
        if (o <= 0.01f) {
            isFlowing = false
            poolCx = startX
            wobbleAmp = 0f
        } else if (o >= 0.99f) {
            isFlowing = false
            poolCx = endX
            wobbleAmp = 0f
        } else {
            isFlowing = true
            fromX = startX
            toX = endX
            flowProgress = o
            wobbleAmp = 0f
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        launchAnimator?.cancel()
        launchAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        if (!isFlowing && poolCx < 0f) return

        val density = resources.displayMetrics.density
        val r = Color.red(liquidColor)
        val g = Color.green(liquidColor)
        val b = Color.blue(liquidColor)
        val baseR = 14.5f * density
        val cy = if (poolCy > 0f) poolCy else height / 2f

        liquidPaint.color = Color.argb(56, r, g, b)
        rimPaint.color = Color.argb(115, r, g, b)
        glintPaint.color = Color.argb(95, 255, 255, 255)

        if (!isFlowing) {
            // Calm resting liquid droplet cushion behind the active tab icon
            canvas.drawCircle(poolCx, cy, baseR, liquidPaint)
            canvas.drawCircle(poolCx, cy, baseR, rimPaint)
            canvas.drawCircle(poolCx - baseR * 0.28f, cy - baseR * 0.30f, baseR * 0.22f, glintPaint)
            return
        }

        val f = flowProgress.coerceIn(0f, 1f)
        // Leading edge rushes ahead, trailing edge pulls with liquid inertia
        val leadF = (1f - (1f - f) * (1f - f) * (1f - f)).coerceIn(0f, 1f)
        val trailF = (f * f * (3f - 2f * f) * 0.92f + f * 0.08f).coerceIn(0f, 1f)
        val leadX = fromX + (toX - fromX) * leadF
        val trailX = fromX + (toX - fromX) * trailF
        val span = abs(leadX - trailX)

        // Volume conservation: as the blob stretches horizontally, radii slim slightly
        val stretch = sin(f * Math.PI).toFloat()
        val wobbleX = 1f + wobbleAmp * sin(wobblePhase.toDouble()).toFloat()
        val wobbleY = 1f - wobbleAmp * 0.7f * sin(wobblePhase.toDouble()).toFloat()

        val leadR = baseR * (0.76f + 0.24f * (1f - stretch * 0.55f))
        val trailR = baseR * (0.58f + 0.42f * (1f - f)) * (1f - stretch * 0.25f)

        if (span < 2f * density) {
            // Settling wobble on destination icon
            val rx = baseR * wobbleX
            val ry = baseR * wobbleY
            canvas.drawOval(leadX - rx, cy - ry, leadX + rx, cy + ry, liquidPaint)
            canvas.drawOval(leadX - rx, cy - ry, leadX + rx, cy + ry, rimPaint)
            canvas.drawCircle(leadX - rx * 0.28f, cy - ry * 0.30f, baseR * 0.20f, glintPaint)
            return
        }

        // True gooey metaball silhouette: concave surface-tension neck between trail & lead blobs
        val leftX = minOf(leadX, trailX)
        val rightX = maxOf(leadX, trailX)
        val leftR = if (leadX <= trailX) leadR else trailR
        val rightR = if (leadX <= trailX) trailR else leadR
        val midX = (leftX + rightX) * 0.5f
        val neckPinch = (minOf(leftR, rightR) * (0.72f - 0.44f * stretch)).coerceAtLeast(2.2f * density)

        metaballPath.rewind()
        metaballPath.moveTo(leftX, cy - leftR)
        metaballPath.quadTo(midX, cy - neckPinch, rightX, cy - rightR)
        metaballPath.cubicTo(
            rightX + rightR * 1.15f, cy - rightR * 0.85f,
            rightX + rightR * 1.15f, cy + rightR * 0.85f,
            rightX, cy + rightR
        )
        metaballPath.quadTo(midX, cy + neckPinch, leftX, cy + leftR)
        metaballPath.cubicTo(
            leftX - leftR * 1.15f, cy + leftR * 0.85f,
            leftX - leftR * 1.15f, cy - leftR * 0.85f,
            leftX, cy - leftR
        )
        metaballPath.close()

        canvas.drawPath(metaballPath, liquidPaint)
        canvas.drawPath(metaballPath, rimPaint)
        canvas.drawCircle(leadX - leadR * 0.25f, cy - leadR * 0.28f, leadR * 0.22f, glintPaint)
    }
}
