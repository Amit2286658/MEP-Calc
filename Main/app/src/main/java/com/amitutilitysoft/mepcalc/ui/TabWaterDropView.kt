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
import kotlin.math.pow
import kotlin.math.sin

/**
 * Solid accent-colored liquid seeping animation rendered behind the tab icons.
 *
 * - Resting state: a crisp solid accent droplet sits behind the active tab icon (which
 *   renders white on top of it).
 * - Swipe / Tap transition (`p` in `0..1`): the source droplet shrinks while a solid
 *   liquid lobe + concave surface-tension neck seeps across into the growing target
 *   droplet. Cancelling a swipe midway smoothly reverses the seep from wherever it left off.
 * - Settlement: a crisp damped squash-and-stretch spring settles the droplet onto the icon.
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

    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(64, 255, 255, 255)
    }
    private val streamPath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val isTapAnimating: Boolean
        get() = streamAnimator?.isRunning == true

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

    fun playSettleSpring(cx: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        restingCx = cx
        poolCy = cy
        liquidColor = color
        isStreaming = false

        settleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 310L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.55
                val osc = (exp(-7.0 * t) * sin(t * 24.0)).toFloat()
                springScaleX = 1f + 0.17f * osc
                springScaleY = 1f - 0.13f * osc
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

        val dur = if (isNeighbour) 230L else 150L
        streamAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.45f)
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
        val baseR = 14.5f * density
        val cy = if (poolCy > 0f) poolCy else height / 2f

        // 100% solid accent color
        solidPaint.color = liquidColor or (0xFF shl 24)

        if (!isStreaming) {
            val rx = baseR * springScaleX
            val ry = baseR * springScaleY
            canvas.drawOval(restingCx - rx, cy - ry, restingCx + rx, cy + ry, solidPaint)
            canvas.drawCircle(restingCx - rx * 0.28f, cy - ry * 0.30f, baseR * 0.20f, glintPaint)
            return
        }

        val p = streamProgress.coerceIn(0f, 1f)
        val dist = abs(streamToX - streamFromX)
        val dir = if (streamToX >= streamFromX) 1f else -1f

        // Source circle shrinks while target circle swells smoothly (volume-like curve)
        val rFrom = baseR * (1f - p).toDouble().pow(0.78).toFloat()
        val rTo = baseR * p.toDouble().pow(0.78).toFloat()
        val bridgeEnv = sin(p * Math.PI).toFloat()

        // Migrating liquid drop crest that seeps along the bridge from source to target
        val seepX = streamFromX + (streamToX - streamFromX) * p
        val seepR = baseR * (0.46f * bridgeEnv)

        if (dist > 2f * density && bridgeEnv > 0.02f) {
            // Concave metaball bridge from source -> seeping crest -> target
            val neck1X = (streamFromX + seepX) * 0.5f
            val neck2X = (seepX + streamToX) * 0.5f
            val neck1H = (minOf(rFrom, seepR).coerceAtLeast(1.8f * density) * 0.52f).coerceAtLeast(1.6f * density)
            val neck2H = (minOf(rTo, seepR).coerceAtLeast(1.8f * density) * 0.52f).coerceAtLeast(1.6f * density)

            val fromEdgeX = streamFromX + dir * (rFrom * 0.15f)
            val toEdgeX = streamToX - dir * (rTo * 0.15f)
            val fromH = (rFrom * 0.78f).coerceAtLeast(neck1H)
            val toH = (rTo * 0.78f).coerceAtLeast(neck2H)

            streamPath.rewind()
            streamPath.moveTo(fromEdgeX, cy - fromH)
            streamPath.quadTo(neck1X, cy - neck1H, seepX, cy - seepR)
            streamPath.quadTo(neck2X, cy - neck2H, toEdgeX, cy - toH)
            streamPath.lineTo(toEdgeX, cy + toH)
            streamPath.quadTo(neck2X, cy + neck2H, seepX, cy + seepR)
            streamPath.quadTo(neck1X, cy + neck1H, fromEdgeX, cy + fromH)
            streamPath.close()

            canvas.drawPath(streamPath, solidPaint)
            if (seepR > 1.5f * density) {
                canvas.drawCircle(seepX, cy, seepR, solidPaint)
            }
        }

        if (rFrom > 1.2f * density) {
            canvas.drawCircle(streamFromX, cy, rFrom, solidPaint)
        }
        if (rTo > 1.2f * density) {
            canvas.drawCircle(streamToX, cy, rTo, solidPaint)
            if (rTo > baseR * 0.42f) {
                canvas.drawCircle(streamToX - rTo * 0.28f, cy - rTo * 0.30f, rTo * 0.19f, glintPaint)
            }
        }
    }
}
