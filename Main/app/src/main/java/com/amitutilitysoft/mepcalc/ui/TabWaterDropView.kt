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
import kotlin.math.abs
import kotlin.math.sin

/**
 * Liquid water-drop overlay drawn across the tab bar when switching tabs.
 * Supports both continuous drag-bridging during ViewPager2 swipes and
 * ballistic teardrop launches across adjacent or distant tabs on tap.
 */
class TabWaterDropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var dropColor: Int = Color.parseColor("#13959B")
    private var active: Boolean = false
    private var dropX: Float = 0f
    private var dropY: Float = 0f
    private var tailX: Float = 0f
    private var stretchFactor: Float = 0f // 0 = sphere, 1 = elongated teardrop
    private var dropAlpha: Float = 0f
    private var splashRadius: Float = 0f
    private var splashAlpha: Float = 0f
    private var splashX: Float = 0f
    private var launchAnimator: ValueAnimator? = null

    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(130, 255, 255, 255)
    }
    private val splashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * resources.displayMetrics.density
    }
    private val bridgePath = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * Launches a liquid accent droplet from [fromX] to [toX] at vertical center [cy],
     * stretching mid-flight and blooming a soft splash ripple on arrival.
     */
    fun launchDrop(
        fromX: Float,
        toX: Float,
        cy: Float,
        color: Int,
        onProgress: ((Float) -> Unit)? = null
    ) {
        launchAnimator?.cancel()
        dropColor = color
        dropY = cy
        splashX = toX
        active = true

        val dist = abs(toX - fromX)
        val dur = (260L + (dist / (resources.displayMetrics.density * 2.2f)).toLong().coerceIn(0L, 180L))

        launchAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                onProgress?.invoke(f)
                // Head leads slightly faster than tail to create a stretched liquid drop
                val headF = (f * 1.18f).coerceIn(0f, 1f)
                val tailF = ((f - 0.14f) / 0.86f).coerceIn(0f, 1f)
                dropX = fromX + (toX - fromX) * headF
                tailX = fromX + (toX - fromX) * tailF
                stretchFactor = sin(f * Math.PI).toFloat()
                dropAlpha = when {
                    f < 0.15f -> f / 0.15f
                    f > 0.78f -> ((1f - f) / 0.22f).coerceIn(0f, 1f)
                    else -> 1f
                }
                if (f > 0.65f) {
                    val sf = ((f - 0.65f) / 0.35f).coerceIn(0f, 1f)
                    splashRadius = (5f + 13f * sf) * resources.displayMetrics.density
                    splashAlpha = (1f - sf) * 0.75f
                } else {
                    splashAlpha = 0f
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === launchAnimator) launchAnimator = null
                    active = false
                    dropAlpha = 0f
                    splashAlpha = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    /**
     * Updates a live migrating droplet during interactive ViewPager2 dragging.
     */
    fun updateDragDrop(fromX: Float, toX: Float, offset: Float, cy: Float, color: Int) {
        if (launchAnimator?.isRunning == true) return
        val o = offset.coerceIn(0f, 1f)
        if (o <= 0.01f || o >= 0.99f) {
            if (active) {
                active = false
                dropAlpha = 0f
                splashAlpha = 0f
                invalidate()
            }
            return
        }
        active = true
        dropColor = color
        dropY = cy
        val headF = (o * 1.12f).coerceIn(0f, 1f)
        val tailF = ((o - 0.12f) / 0.88f).coerceIn(0f, 1f)
        dropX = fromX + (toX - fromX) * headF
        tailX = fromX + (toX - fromX) * tailF
        stretchFactor = sin(o * Math.PI).toFloat()
        dropAlpha = (sin(o * Math.PI).toFloat() * 1.25f).coerceIn(0f, 0.92f)
        splashAlpha = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        launchAnimator?.cancel()
        launchAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active) return
        val density = resources.displayMetrics.density
        val r = Color.red(dropColor)
        val g = Color.green(dropColor)
        val b = Color.blue(dropColor)

        if (dropAlpha > 0.01f) {
            val headR = (6.2f + 2.0f * (1f - stretchFactor)) * density
            val tailR = (3.4f + 1.8f * (1f - stretchFactor)) * density
            val arcLift = stretchFactor * 3.5f * density
            val cy = dropY - arcLift

            dropPaint.color = Color.argb((dropAlpha * 165f).toInt().coerceIn(0, 255), r, g, b)

            // Liquid bridge connecting head and tail into a cohesive teardrop
            bridgePath.rewind()
            val midX = (dropX + tailX) * 0.5f
            val neckHalf = (headR * 0.42f).coerceAtLeast(2f * density)
            bridgePath.moveTo(tailX, cy - tailR * 0.85f)
            bridgePath.quadTo(midX, cy - neckHalf, dropX, cy - headR * 0.92f)
            bridgePath.lineTo(dropX, cy + headR * 0.92f)
            bridgePath.quadTo(midX, cy + neckHalf, tailX, cy + tailR * 0.85f)
            bridgePath.close()

            canvas.drawPath(bridgePath, dropPaint)
            canvas.drawCircle(tailX, cy, tailR, dropPaint)
            canvas.drawCircle(dropX, cy, headR, dropPaint)

            // Specular winter-ice glint inside the leading droplet
            highlightPaint.alpha = (dropAlpha * 135f).toInt().coerceIn(0, 255)
            canvas.drawCircle(dropX - headR * 0.28f, cy - headR * 0.30f, headR * 0.28f, highlightPaint)
        }

        if (splashAlpha > 0.01f) {
            splashPaint.color = Color.argb((splashAlpha * 190f).toInt().coerceIn(0, 255), r, g, b)
            canvas.drawCircle(splashX, dropY, splashRadius, splashPaint)
        }
    }
}
