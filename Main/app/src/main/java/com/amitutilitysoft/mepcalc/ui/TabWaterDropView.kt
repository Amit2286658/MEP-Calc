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
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Unified liquid-transfer tab animation rendered behind the tab bar icons.
 *
 * Underlying mechanism (identical for swipes and direct taps, only speed differs):
 * - At progress `p` in `0..1` from [fromX] to [toX], the source circle shrinks from
 *   full radius to 0 while the target circle grows simultaneously from 0 to full radius,
 *   connected by a tapered liquid stream flowing between them.
 * - During interactive ViewPager2 swipes, `p` tracks `positionOffset` directly so
 *   cancelling a swipe midway smoothly reverses the stream from wherever it left off.
 * - On settlement, a crisp damped spring bounces the resting circle on the active icon.
 */
class TabWaterDropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var liquidColor: Int = Color.parseColor("#26B8C4")
    private var restingCx: Float = -1f
    private var poolCy: Float = 0f

    private var isStreaming: Boolean = false
    private var streamFromX: Float = 0f
    private var streamToX: Float = 0f
    private var streamProgress: Float = 0f

    private var springScaleX: Float = 1f
    private var springScaleY: Float = 1f
    private var streamAnimator: ValueAnimator? = null
    private var settleAnimator: ValueAnimator? = null

    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * resources.displayMetrics.density
    }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val streamPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** True while a programmatic tap-jump stream animation is running. */
    val isTapAnimating: Boolean
        get() = streamAnimator?.isRunning == true

    /** Snaps the resting liquid circle directly onto [cx] without animation. */
    fun snapTo(cx: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        restingCx = cx
        poolCy = cy
        liquidColor = color
        isStreaming = false
        springScaleX = 1f
        springScaleY = 1f
        invalidate()
    }

    /**
     * Drives the exact shrink -> stream -> grow state directly from ViewPager2 swipe offset.
     * Supports live reversal if the user cancels a swipe midway.
     */
    fun updateSwipeStream(fromX: Float, toX: Float, offset: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        liquidColor = color
        poolCy = cy
        val o = offset.coerceIn(0f, 1f)
        if (o <= 0.005f) {
            isStreaming = false
            restingCx = fromX
        } else if (o >= 0.995f) {
            isStreaming = false
            restingCx = toX
        } else {
            isStreaming = true
            streamFromX = fromX
            streamToX = toX
            streamProgress = o
        }
        springScaleX = 1f
        springScaleY = 1f
        invalidate()
    }

    /**
     * Plays a crisp damped spring settle on the final resting circle (called when a swipe
     * or tap finishes landing on a tab).
     */
    fun playSettleSpring(cx: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        restingCx = cx
        poolCy = cy
        liquidColor = color
        isStreaming = false

        settleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.55
                val osc = (exp(-7.0 * t) * sin(t * 24.0)).toFloat()
                springScaleX = 1f + 0.16f * osc
                springScaleY = 1f - 0.12f * osc
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === settleAnimator) settleAnimator = null
                    springScaleX = 1f
                    springScaleY = 1f
                    invalidate()
                }
            })
            start()
        }
    }

    /**
     * Programmatic tab-icon tap transfer using the exact same shrink -> stream -> grow
     * mechanism, with snappy duration for direct non-neighbour jumps and settle spring on end.
     */
    fun launchTapStream(
        fromX: Float,
        toX: Float,
        cy: Float,
        color: Int,
        isNeighbour: Boolean,
        onProgress: ((Float) -> Unit)? = null
    ) {
        streamAnimator?.cancel()
        settleAnimator?.cancel()
        liquidColor = color
        poolCy = cy
        streamFromX = fromX
        streamToX = toX
        isStreaming = true
        springScaleX = 1f
        springScaleY = 1f

        val dur = if (isNeighbour) 220L else 145L
        streamAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                streamProgress = p
                onProgress?.invoke(p)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === streamAnimator) streamAnimator = null
                    isStreaming = false
                    restingCx = toX
                    onProgress?.invoke(1f)
                    playSettleSpring(toX, cy, color)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        streamAnimator?.cancel(); streamAnimator = null
        settleAnimator?.cancel(); settleAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        if (!isStreaming && restingCx < 0f) return

        val density = resources.displayMetrics.density
        val r = Color.red(liquidColor)
        val g = Color.green(liquidColor)
        val b = Color.blue(liquidColor)
        val baseR = 14.5f * density
        val cy = if (poolCy > 0f) poolCy else height / 2f

        liquidPaint.color = Color.argb(58, r, g, b)
        rimPaint.color = Color.argb(122, r, g, b)
        glintPaint.color = Color.argb(95, 255, 255, 255)

        if (!isStreaming) {
            val rx = baseR * springScaleX
            val ry = baseR * springScaleY
            canvas.drawOval(restingCx - rx, cy - ry, restingCx + rx, cy + ry, liquidPaint)
            canvas.drawOval(restingCx - rx, cy - ry, restingCx + rx, cy + ry, rimPaint)
            canvas.drawCircle(restingCx - rx * 0.28f, cy - ry * 0.30f, baseR * 0.20f, glintPaint)
            return
        }

        val p = streamProgress.coerceIn(0f, 1f)
        // Source circle shrinks simultaneously as target circle grows
        val rFrom = baseR * (1f - p)
        val rTo = baseR * p
        val streamStrength = sin(p * Math.PI).toFloat()

        // Liquid stream flowing from source to target
        if (streamStrength > 0.02f && abs(streamToX - streamFromX) > 2f * density) {
            val midX = (streamFromX + streamToX) * 0.5f
            val neckHalf = (baseR * 0.26f * streamStrength).coerceAtLeast(1.4f * density)
            val fromHalf = (rFrom * 0.58f).coerceAtLeast(neckHalf)
            val toHalf = (rTo * 0.58f).coerceAtLeast(neckHalf)

            streamPath.rewind()
            streamPath.moveTo(streamFromX, cy - fromHalf)
            streamPath.quadTo(midX, cy - neckHalf, streamToX, cy - toHalf)
            streamPath.lineTo(streamToX, cy + toHalf)
            streamPath.quadTo(midX, cy + neckHalf, streamFromX, cy + fromHalf)
            streamPath.close()

            liquidPaint.color = Color.argb((46f + 22f * streamStrength).toInt(), r, g, b)
            canvas.drawPath(streamPath, liquidPaint)
        }

        liquidPaint.color = Color.argb(58, r, g, b)
        if (rFrom > 1.2f * density) {
            canvas.drawCircle(streamFromX, cy, rFrom, liquidPaint)
            canvas.drawCircle(streamFromX, cy, rFrom, rimPaint)
        }
        if (rTo > 1.2f * density) {
            canvas.drawCircle(streamToX, cy, rTo, liquidPaint)
            canvas.drawCircle(streamToX, cy, rTo, rimPaint)
            if (rTo > baseR * 0.35f) {
                canvas.drawCircle(streamToX - rTo * 0.28f, cy - rTo * 0.30f, rTo * 0.20f, glintPaint)
            }
        }
    }
}
