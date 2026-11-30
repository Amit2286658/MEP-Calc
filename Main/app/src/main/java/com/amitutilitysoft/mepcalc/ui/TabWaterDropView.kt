package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * True cross-API Gooey Liquid Metaball animation for the tab bar:
 * - API 33+ (Android 13+): GPU `RenderEffect.createBlurEffect` chained into an AGSL
 *   `RuntimeShader` with anti-aliased `smoothstep` alpha thresholding and exact accent RGB
 *   color preservation (no dark fringes or color shifts).
 * - API 31–32 (Android 12): GPU `RenderEffect.createBlurEffect` chained into an
 *   alpha-threshold `ColorMatrixColorFilter`.
 * - API 26–30 (Pre-Android 12): `BlurMaskFilter` + `ColorMatrixColorFilter` inside a
 *   composited `saveLayer`.
 *
 * Underlying motion:
 * - Swipes drive `p` directly from ViewPager2 `positionOffset` (reversing smoothly if
 *   cancelled midway), while direct tab clicks reuse the exact same motion at snappy speed.
 * - Source circle shrinks while a bridging gooey droplet flows into the growing target
 *   circle, then settles with a crisp damped spring bounce.
 */
class TabWaterDropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val GOOEY_AGSL = """
            uniform shader composable;
            uniform vec3 uColor;
            uniform float uThreshold;
            uniform float uEdge;
            half4 main(float2 fragCoord) {
                half4 c = composable.eval(fragCoord);
                float a = smoothstep(uThreshold - uEdge, uThreshold + uEdge, c.a);
                return half4(uColor * a, a);
            }
        """
    }

    private var liquidColor: Int = Color.parseColor("#26B8C4")
    private var appliedEffectColor: Int = Int.MIN_VALUE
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

    private val density = resources.displayMetrics.density
    private val blurRadiusPx = 7.5f * density

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Pre-API 31 fallback paints (BlurMaskFilter + alpha-threshold ColorMatrix)
    private val legacyBlurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(blurRadiusPx, BlurMaskFilter.Blur.NORMAL)
    }
    private val legacyThresholdPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, 24f, -2900f
                )
            )
        )
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }
        applyGooeyRenderEffect(liquidColor)
    }

    val isTapAnimating: Boolean
        get() = streamAnimator?.isRunning == true

    private fun applyGooeyRenderEffect(color: Int) {
        val solid = color or (0xFF shl 24)
        if (solid == appliedEffectColor) return
        appliedEffectColor = solid

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val blur = RenderEffect.createBlurEffect(
                    blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP
                )
                val shader = RuntimeShader(GOOEY_AGSL).apply {
                    setFloatUniform(
                        "uColor",
                        Color.red(solid) / 255f,
                        Color.green(solid) / 255f,
                        Color.blue(solid) / 255f
                    )
                    setFloatUniform("uThreshold", 0.48f)
                    setFloatUniform("uEdge", 0.055f)
                }
                val threshold = RenderEffect.createRuntimeShaderEffect(shader, "composable")
                setRenderEffect(RenderEffect.createChainEffect(threshold, blur))
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val blur = RenderEffect.createBlurEffect(
                    blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP
                )
                val cm = ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f, 0f,
                        0f, 0f, 1f, 0f, 0f,
                        0f, 0f, 0f, 24f, -2900f
                    )
                )
                val filter = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
                setRenderEffect(RenderEffect.createChainEffect(filter, blur))
            }
        }
    }

    fun snapTo(cx: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        restingCx = cx
        poolCy = cy
        liquidColor = color
        applyGooeyRenderEffect(color)
        isStreaming = false
        springScaleX = 1f
        springScaleY = 1f
        invalidate()
    }

    fun updateSwipeStream(fromX: Float, toX: Float, offset: Float, cy: Float, color: Int) {
        if (isTapAnimating) return
        settleAnimator?.cancel()
        liquidColor = color
        applyGooeyRenderEffect(color)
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
        applyGooeyRenderEffect(color)
        isStreaming = false

        settleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320L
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
        applyGooeyRenderEffect(color)
        poolCy = cy
        streamFromX = fromX
        streamToX = toX
        isStreaming = true
        springScaleX = 1f
        springScaleY = 1f

        val dur = if (isNeighbour) 260L else 185L
        streamAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.4f)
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

        val solid = liquidColor or (0xFF shl 24)
        val useLegacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        val paint = if (useLegacy) {
            legacyBlurPaint.color = solid
            legacyBlurPaint
        } else {
            circlePaint.color = solid
            circlePaint
        }

        val saveLayer = if (useLegacy) {
            canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), legacyThresholdPaint)
        } else {
            -1
        }

        drawGooeyCircles(canvas, paint)

        if (useLegacy && saveLayer >= 0) {
            canvas.restoreToCount(saveLayer)
        }
    }

    private fun drawGooeyCircles(canvas: Canvas, paint: Paint) {
        // Radius sized so blur halo stays cleanly inside the 38-42dp tab bar height
        val baseR = 13.5f * density
        val cy = if (poolCy > 0f) poolCy else height / 2f

        if (!isStreaming) {
            val rx = baseR * springScaleX
            val ry = baseR * springScaleY
            canvas.drawOval(restingCx - rx, cy - ry, restingCx + rx, cy + ry, paint)
            return
        }

        val p = streamProgress.coerceIn(0f, 1f)
        // Source circle shrinks while target circle grows simultaneously
        val rFrom = baseR * (1f - p).toDouble().pow(0.75).toFloat()
        val rTo = baseR * p.toDouble().pow(0.75).toFloat()

        // Traveling gooey droplet bridges the space between source and target so the
        // blur+threshold shader naturally pulls out a real organic liquid neck & snaps it!
        val env = sin(p * Math.PI).toFloat()
        val midX = streamFromX + (streamToX - streamFromX) * p
        val midR = baseR * (0.72f * env + 0.16f)

        if (rFrom > 1.0f * density) {
            canvas.drawCircle(streamFromX, cy, rFrom, paint)
        }
        if (midR > 1.0f * density) {
            canvas.drawCircle(midX, cy, midR, paint)
        }
        if (rTo > 1.0f * density) {
            canvas.drawCircle(streamToX, cy, rTo, paint)
        }
    }
}
