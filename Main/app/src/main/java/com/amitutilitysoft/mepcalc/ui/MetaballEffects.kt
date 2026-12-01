package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Shared metaball / gooey visual effects:
 * 1. [GooeyTextMorph]: liquid metaball text morph transition for calculator answer updates and AC clear.
 * 2. [MetaballScrollEdge]: GPU AGSL metaball melt edge for vertically scrollable views (API 33+)
 *    with clean fading-edge fallback on older Android versions.
 */
object MetaballEffects {

    // =========================================================================
    //  1. Gooey / Metaball Text Morph (Answer updates & AC reset)
    // =========================================================================

    private val activeTextMorphs = HashMap<Int, Pair<ValueAnimator, View>>()

    fun cancelTextMorph(target: View) {
        val key = System.identityHashCode(target)
        activeTextMorphs.remove(key)?.let { (anim, overlay) ->
            anim.cancel()
            (overlay.parent as? FrameLayout)?.removeView(overlay)
        }
        target.alpha = 1f
    }

    /**
     * Morphs [target] from its current text to [newText] using a liquid metaball blur +
     * alpha-threshold fusion effect (old glyphs melt into a cohesive ink blob and resolve
     * cleanly into the new glyphs).
     */
    fun animateGooeyTextMorph(
        context: Context,
        overlayHost: FrameLayout,
        target: TextView,
        newText: String,
        durationMs: Long = 520L,
        forceAnimate: Boolean = false,
        onAfterTextSet: (() -> Unit)? = null
    ) {
        val key = System.identityHashCode(target)
        val oldText = target.text?.toString().orEmpty()
        val oldTextSizePx = target.textSize
        val oldScrollX = target.scrollX
        val oldColor = target.currentTextColor

        cancelTextMorph(target)
        target.animate().cancel()

        // Apply the new text immediately so auto-size / layout measures the final text size.
        target.text = newText
        onAfterTextSet?.invoke()

        if (target.width <= 0 || target.height <= 0 || oldText.isEmpty() || (!forceAnimate && oldText == newText)) {
            target.alpha = 1f
            target.translationX = 0f
            target.translationY = 0f
            target.scaleX = 1f
            target.scaleY = 1f
            return
        }

        val density = context.resources.displayMetrics.density
        val padPx = (22f * density).toInt()
        val targetLoc = IntArray(2)
        val hostLoc = IntArray(2)
        target.getLocationInWindow(targetLoc)
        overlayHost.getLocationInWindow(hostLoc)
        val leftInHost = targetLoc[0] - hostLoc[0] - padPx
        val topInHost = targetLoc[1] - hostLoc[1] - padPx
        val overlayW = target.width + padPx * 2
        val overlayH = target.height + padPx * 2

        val newTextSizePx = target.textSize
        val newColor = target.currentTextColor

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val container = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = FrameLayout.LayoutParams(overlayW, overlayH).apply {
                    leftMargin = leftInHost
                    topMargin = topInHost
                }
            }

            fun makeClone(txt: String, textSizePx: Float, color: Int, scrollXVal: Int): TextView {
                return TextView(context).apply {
                    text = txt
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                    typeface = target.typeface
                    setTextColor(color)
                    gravity = target.gravity
                    textAlignment = target.textAlignment
                    includeFontPadding = target.includeFontPadding
                    fontFeatureSettings = target.fontFeatureSettings
                    maxLines = target.maxLines
                    setHorizontallyScrolling(true)
                    setPadding(
                        target.paddingLeft,
                        target.paddingTop,
                        target.paddingRight,
                        target.paddingBottom
                    )
                    isClickable = false
                    isFocusable = false
                    layoutParams = FrameLayout.LayoutParams(target.width, target.height).apply {
                        leftMargin = padPx
                        topMargin = padPx
                    }
                    if (scrollXVal != 0) scrollTo(scrollXVal, 0)
                }
            }

            val oldTv = makeClone(oldText, oldTextSizePx, oldColor, oldScrollX)
            val newTv = makeClone(newText, newTextSizePx, newColor, target.scrollX).apply {
                alpha = 0f
            }
            container.addView(oldTv)
            container.addView(newTv)
            overlayHost.addView(container)

            target.alpha = 0f
            val maxBlurPx = (14f * density).coerceIn(9f, 36f)
            val thresholdMatrix = ColorMatrix()

            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    // Smoothstep progress for organic melt & solidify pacing
                    val p = f * f * (3f - 2f * f)
                    val env = sin(p * PI).toFloat()

                    val oldBlur = (p * maxBlurPx).coerceAtLeast(0f)
                    val newBlur = ((1f - p) * maxBlurPx).coerceAtLeast(0f)

                    oldTv.alpha = (1f - p).coerceIn(0f, 1f)
                    newTv.alpha = p.coerceIn(0f, 1f)

                    oldTv.setRenderEffect(
                        if (oldBlur > 0.35f) RenderEffect.createBlurEffect(oldBlur, oldBlur, Shader.TileMode.CLAMP)
                        else null
                    )
                    newTv.setRenderEffect(
                        if (newBlur > 0.35f) RenderEffect.createBlurEffect(newBlur, newBlur, Shader.TileMode.CLAMP)
                        else null
                    )

                    // Alpha-threshold contrast snaps overlapping blurred glyphs into a solid liquid-ink blob
                    val gain = 1f + 26f * env
                    val offset = -(gain - 1f) * 84f
                    if (env > 0.04f) {
                        thresholdMatrix.set(
                            floatArrayOf(
                                1f, 0f, 0f, 0f, 0f,
                                0f, 1f, 0f, 0f, 0f,
                                0f, 0f, 1f, 0f, 0f,
                                0f, 0f, 0f, gain, offset
                            )
                        )
                        container.setRenderEffect(
                            RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(thresholdMatrix))
                        )
                    } else {
                        container.setRenderEffect(null)
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        activeTextMorphs.remove(key)
                        container.setRenderEffect(null)
                        oldTv.setRenderEffect(null)
                        newTv.setRenderEffect(null)
                        (container.parent as? FrameLayout)?.removeView(container)
                        target.alpha = 1f
                        target.translationX = 0f
                        target.translationY = 0f
                        target.scaleX = 1f
                        target.scaleY = 1f
                    }
                })
                start()
            }
            activeTextMorphs[key] = anim to container
        } else {
            // API 26-30 software-layered gooey morph fallback
            val morphView = FallbackGooeyTextView(
                context = context,
                oldText = oldText,
                newText = newText,
                oldTextSizePx = oldTextSizePx,
                newTextSizePx = newTextSizePx,
                textColor = newColor,
                tf = target.typeface,
                padPx = padPx.toFloat(),
                rightPadPx = target.paddingRight.toFloat(),
                density = density
            ).apply {
                layoutParams = FrameLayout.LayoutParams(overlayW, overlayH).apply {
                    leftMargin = leftInHost
                    topMargin = topInHost
                }
            }
            overlayHost.addView(morphView)
            target.alpha = 0f

            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    morphView.morphProgress = a.animatedValue as Float
                    morphView.invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        activeTextMorphs.remove(key)
                        (morphView.parent as? FrameLayout)?.removeView(morphView)
                        target.alpha = 1f
                    }
                })
                start()
            }
            activeTextMorphs[key] = anim to morphView
        }
    }

    private class FallbackGooeyTextView(
        context: Context,
        private val oldText: String,
        private val newText: String,
        private val oldTextSizePx: Float,
        private val newTextSizePx: Float,
        private val textColor: Int,
        tf: android.graphics.Typeface?,
        private val padPx: Float,
        private val rightPadPx: Float,
        private val density: Float
    ) : View(context) {

        var morphProgress: Float = 0f

        private val oldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = oldTextSizePx
            typeface = tf
            textAlign = Paint.Align.RIGHT
        }
        private val newPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = newTextSizePx
            typeface = tf
            textAlign = Paint.Align.RIGHT
        }
        private val thresholdPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = ColorMatrix()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            isClickable = false
            isFocusable = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = morphProgress * morphProgress * (3f - 2f * morphProgress)
            val env = sin(p * PI).toFloat()
            val maxBlur = 13f * density

            val gain = 1f + 24f * env
            val offset = -(gain - 1f) * 86f
            matrix.set(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, gain, offset
                )
            )
            thresholdPaint.colorFilter = if (env > 0.04f) ColorMatrixColorFilter(matrix) else null

            val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), thresholdPaint)
            val rightX = width - padPx - rightPadPx
            val cy = height * 0.5f

            val oldAlpha = ((1f - p) * 255f).toInt().coerceIn(0, 255)
            if (oldAlpha > 2) {
                val b = p * maxBlur
                oldPaint.alpha = oldAlpha
                oldPaint.maskFilter = if (b > 0.4f) BlurMaskFilter(b, BlurMaskFilter.Blur.NORMAL) else null
                val fm = oldPaint.fontMetrics
                canvas.drawText(oldText, rightX, cy - (fm.ascent + fm.descent) * 0.5f, oldPaint)
            }

            val newAlpha = (p * 255f).toInt().coerceIn(0, 255)
            if (newAlpha > 2) {
                val b = (1f - p) * maxBlur
                newPaint.alpha = newAlpha
                newPaint.maskFilter = if (b > 0.4f) BlurMaskFilter(b, BlurMaskFilter.Blur.NORMAL) else null
                val fm = newPaint.fontMetrics
                canvas.drawText(newText, rightX, cy - (fm.ascent + fm.descent) * 0.5f, newPaint)
            }

            canvas.restoreToCount(save)
        }
    }

    // =========================================================================
    //  2. Metaball Edge Scroll Effect (AGSL RenderEffect on API 33+, clean fallback)
    // =========================================================================

    private const val METABALL_SCROLL_EDGE_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        uniform float edgeHeight;
        uniform float topActive;
        uniform float bottomActive;

        half4 sampleSoft(float2 coord, float r) {
            half4 c = content.eval(coord) * 0.24;
            float2 d1 = float2(r, 0.0);
            float2 d2 = float2(0.0, r);
            float2 d3 = float2(r * 0.707, r * 0.707);
            float2 d4 = float2(r * 0.707, -r * 0.707);
            c += (content.eval(coord + d1) + content.eval(coord - d1)
                + content.eval(coord + d2) + content.eval(coord - d2)) * 0.11;
            c += (content.eval(coord + d3) + content.eval(coord - d3)
                + content.eval(coord + d4) + content.eval(coord - d4)) * 0.08;
            return c;
        }

        half4 main(float2 coord) {
            float topZone = 0.0;
            if (topActive > 0.001 && coord.y < edgeHeight) {
                topZone = (1.0 - smoothstep(0.0, edgeHeight, coord.y)) * topActive;
            }
            float botZone = 0.0;
            float distBot = iResolution.y - coord.y;
            if (bottomActive > 0.001 && distBot < edgeHeight) {
                botZone = (1.0 - smoothstep(0.0, edgeHeight, distBot)) * bottomActive;
            }
            float zone = max(topZone, botZone);
            if (zone <= 0.001) {
                return content.eval(coord);
            }

            half4 orig = content.eval(coord);
            // Pull glyphs subtly toward the melting edge so bridges stretch organically
            float pullDir = (topZone >= botZone) ? 1.0 : -1.0;
            float2 sampleCoord = float2(coord.x, clamp(coord.y + pullDir * zone * zone * 5.0, 0.0, iResolution.y - 1.0));
            float blurR = zone * 8.5;
            half4 blurred = sampleSoft(sampleCoord, blurR);

            // Liquid metaball alpha threshold: thickens and fuses adjacent letters into gooey bridges
            float gooA = smoothstep(0.24, 0.56, blurred.a);
            float blend = smoothstep(0.0, 0.42, zone);
            float distEdge = (topZone >= botZone) ? coord.y : distBot;
            float borderFade = smoothstep(0.0, edgeHeight * 0.28, distEdge);
            float outA = mix(orig.a, gooA, blend) * borderFade;

            half3 baseRgb = (blurred.a > 0.004) ? (blurred.rgb / blurred.a)
                          : ((orig.a > 0.004) ? (orig.rgb / orig.a) : half3(0.0));
            return half4(baseRgb * outA, outA);
        }
    """

    /**
     * Attaches the liquid metaball scroll-edge melt effect to a [ScrollView].
     * On API 33+, uses a zero-copy GPU AGSL [RuntimeShader] RenderEffect that only activates
     * the top/bottom edge band when content can actually scroll in that direction.
     */
    fun attachMetaballEdge(scrollView: ScrollView, edgeHeightDp: Float = 30f) {
        val density = scrollView.resources.displayMetrics.density
        val edgePx = (edgeHeightDp * density).coerceAtLeast(12f)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            scrollView.isVerticalFadingEdgeEnabled = true
            scrollView.setFadingEdgeLength(edgePx.toInt())
            return
        }
        scrollView.isVerticalFadingEdgeEnabled = false
        val controller = AgslScrollEdgeController(scrollView, edgePx)
        scrollView.setOnScrollChangeListener { _, _, _, _, _ -> controller.update() }
        scrollView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> controller.update() }
        scrollView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { controller.update() }
            override fun onViewDetachedFromWindow(v: View) { controller.clear() }
        })
        scrollView.post { controller.update() }
    }

    /**
     * Attaches the liquid metaball scroll-edge melt effect to a [RecyclerView].
     */
    fun attachMetaballEdge(recyclerView: RecyclerView, edgeHeightDp: Float = 30f) {
        val density = recyclerView.resources.displayMetrics.density
        val edgePx = (edgeHeightDp * density).coerceAtLeast(12f)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            recyclerView.isVerticalFadingEdgeEnabled = true
            recyclerView.setFadingEdgeLength(edgePx.toInt())
            return
        }
        recyclerView.isVerticalFadingEdgeEnabled = false
        val controller = AgslScrollEdgeController(recyclerView, edgePx)
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                controller.update()
            }
        })
        recyclerView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> controller.update() }
        recyclerView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { controller.update() }
            override fun onViewDetachedFromWindow(v: View) { controller.clear() }
        })
        recyclerView.post { controller.update() }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private class AgslScrollEdgeController(
        private val target: View,
        private val edgePx: Float
    ) {
        private var shader: RuntimeShader? = null
        private var lastW: Int = -1
        private var lastH: Int = -1
        private var lastTop: Float = -1f
        private var lastBot: Float = -1f

        fun update() {
            val w = target.width
            val h = target.height
            if (w <= 0 || h <= 0) return

            val top = if (target.canScrollVertically(-1)) 1f else 0f
            val bot = if (target.canScrollVertically(1)) 1f else 0f

            if (w == lastW && h == lastH && abs(top - lastTop) < 0.01f && abs(bot - lastBot) < 0.01f) {
                return
            }
            lastW = w
            lastH = h
            lastTop = top
            lastBot = bot

            if (top <= 0.01f && bot <= 0.01f) {
                try {
                    target.setRenderEffect(null)
                } catch (_: Throwable) {}
                return
            }

            try {
                val s = shader ?: RuntimeShader(METABALL_SCROLL_EDGE_AGSL).also { shader = it }
                s.setFloatUniform("iResolution", w.toFloat(), h.toFloat())
                s.setFloatUniform("edgeHeight", edgePx.coerceAtMost(h * 0.28f))
                s.setFloatUniform("topActive", top)
                s.setFloatUniform("bottomActive", bot)
                target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "content"))
            } catch (_: Throwable) {
                target.setRenderEffect(null)
            }
        }

        fun clear() {
            lastTop = -1f
            lastBot = -1f
            try {
                target.setRenderEffect(null)
            } catch (_: Throwable) {}
        }
    }
}
