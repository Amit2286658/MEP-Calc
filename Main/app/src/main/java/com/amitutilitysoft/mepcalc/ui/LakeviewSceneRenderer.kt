package com.amitutilitysoft.mepcalc

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Calming Lakeview ambient background renderer for [WinterFrostView].
 *
 * Draws a layered alpine vista with sky, distant & mid-ground mountains,
 * drifting valley mist, a reflective lake with shimmering ripples, and
 * gently swaying foreground grass & lakeside reeds in both Light and Dark modes.
 *
 * Pre-caches shaders and paths for zero per-frame allocations in [draw].
 */
internal class LakeviewSceneRenderer(private val density: Float) {

    private data class LakeCloud(
        var xFrac: Float,
        val yFrac: Float,
        val widthFrac: Float,
        val heightFrac: Float,
        val speed: Float,
        val alpha: Float
    )

    private data class LakeStar(
        val xFrac: Float,
        val yFrac: Float,
        val sizeDp: Float,
        val freq: Float,
        val phase: Float,
        val baseAlpha: Float
    )

    private data class GrassBlade(
        val xFrac: Float,
        val heightFrac: Float,
        val widthDp: Float,
        val leanBase: Float,
        val swayAmp: Float,
        val swayFreq: Float,
        val phase: Float,
        val shade: Int, // 0 = back/muted, 1 = mid, 2 = front/rich
        val hasReed: Boolean
    )

    private val clouds = listOf(
        LakeCloud(xFrac = 0.18f, yFrac = 0.24f, widthFrac = 0.26f, heightFrac = 0.032f, speed = 0.0045f, alpha = 0.42f),
        LakeCloud(xFrac = 0.64f, yFrac = 0.18f, widthFrac = 0.30f, heightFrac = 0.036f, speed = 0.0034f, alpha = 0.34f),
        LakeCloud(xFrac = 0.88f, yFrac = 0.34f, widthFrac = 0.22f, heightFrac = 0.026f, speed = 0.0052f, alpha = 0.30f)
    )

    private val stars: List<LakeStar> = List(24) { i ->
        val r = Random(44107 + i * 53)
        LakeStar(
            xFrac = r.nextFloat(),
            yFrac = 0.04f + r.nextFloat() * 0.56f,
            sizeDp = 0.85f + r.nextFloat() * 1.25f,
            freq = 0.65f + r.nextFloat() * 1.35f,
            phase = r.nextFloat() * 6.28318f,
            baseAlpha = 0.28f + r.nextFloat() * 0.42f
        )
    }

    // 48 slender blades + occasional lakeside reeds framing the foreground shore,
    // taller near the left & right edges and lower in the middle so the lake stays open.
    private val grassBlades: List<GrassBlade> = List(48) { i ->
        val r = Random(91823 + i * 79)
        val x = (i + 0.2f + r.nextFloat() * 0.6f) / 48f
        val edgeDist = kotlin.math.abs(x - 0.5f) * 2f // 0 at center, 1 at edges
        val edgeBoost = 0.40f + 0.72f * (edgeDist * edgeDist)
        GrassBlade(
            xFrac = x,
            heightFrac = (0.034f + r.nextFloat() * 0.038f) * edgeBoost,
            widthDp = 1.35f + r.nextFloat() * 1.55f,
            leanBase = (r.nextFloat() - 0.5f) * 0.34f + (if (x < 0.5f) 0.08f else -0.08f),
            swayAmp = 0.14f + r.nextFloat() * 0.16f,
            swayFreq = 0.75f + r.nextFloat() * 0.55f,
            phase = x * 4.8f + r.nextFloat() * 1.8f,
            shade = i % 3,
            hasReed = (i % 9 == 2) && edgeDist > 0.32f
        )
    }

    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val waterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val celestialAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val moonCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        color = Color.BLACK
    }

    private val farMountainPath = Path()
    private val midMountainPath = Path()
    private val ridgeHighlightPath = Path()
    private val reflectionPath = Path()
    private val shoreBankPath = Path()
    private val bottomBankPath = Path()
    private val grassPath = Path()
    private val ovalRect = RectF()

    private var cachedW = 0f
    private var cachedH = 0f
    private var cachedDark: Boolean? = null

    fun step(dt: Float) {
        for (cl in clouds) {
            cl.xFrac += cl.speed * dt
            if (cl.xFrac > 1.24f) cl.xFrac = -0.24f
        }
    }

    private fun ensureCache(w: Float, h: Float, isDark: Boolean) {
        if (cachedW == w && cachedH == h && cachedDark == isDark) return
        cachedW = w
        cachedH = h
        cachedDark = isDark

        val isLandscape = w > h
        val horizonY = if (isLandscape) h * 0.44f else h * 0.30f
        val celestialX = w * 0.21f
        val celestialY = horizonY * 0.42f

        skyPaint.shader = if (isDark) {
            LinearGradient(
                0f, 0f, 0f, horizonY,
                intArrayOf(
                    Color.argb(110, 14, 30, 46),
                    Color.argb(82, 22, 46, 66),
                    Color.argb(56, 36, 72, 92)
                ),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                0f, 0f, 0f, horizonY,
                intArrayOf(
                    Color.argb(95, 126, 184, 212),
                    Color.argb(65, 178, 216, 226),
                    Color.argb(42, 236, 230, 208)
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        waterPaint.shader = if (isDark) {
            LinearGradient(
                0f, horizonY, 0f, h,
                intArrayOf(
                    Color.argb(105, 32, 72, 92),
                    Color.argb(92, 20, 48, 66),
                    Color.argb(78, 12, 32, 46)
                ),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                0f, horizonY, 0f, h,
                intArrayOf(
                    Color.argb(82, 148, 198, 208),
                    Color.argb(95, 108, 168, 184),
                    Color.argb(85, 78, 138, 156)
                ),
                floatArrayOf(0f, 0.36f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val auraR = maxOf(w, h) * 0.28f
        celestialAuraPaint.shader = if (isDark) {
            RadialGradient(
                celestialX, celestialY, auraR,
                intArrayOf(
                    Color.argb(62, 142, 224, 238),
                    Color.argb(22, 88, 168, 196),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(
                celestialX, celestialY, auraR,
                intArrayOf(
                    Color.argb(82, 255, 238, 188),
                    Color.argb(34, 250, 206, 134),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.40f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        mistPaint.shader = LinearGradient(
            0f, horizonY - h * 0.045f, 0f, horizonY + h * 0.045f,
            intArrayOf(
                Color.TRANSPARENT,
                if (isDark) Color.argb(66, 126, 192, 206) else Color.argb(110, 242, 248, 246),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        // Build far mountain range silhouette
        val farPeakH = if (isLandscape) h * 0.21f else h * 0.145f
        farMountainPath.rewind()
        farMountainPath.moveTo(0f, horizonY + 2f)
        farMountainPath.lineTo(0f, horizonY - farPeakH * 0.42f)
        farMountainPath.lineTo(w * 0.12f, horizonY - farPeakH * 0.72f)
        farMountainPath.lineTo(w * 0.24f, horizonY - farPeakH * 0.50f)
        farMountainPath.lineTo(w * 0.39f, horizonY - farPeakH * 0.96f)
        farMountainPath.lineTo(w * 0.52f, horizonY - farPeakH * 0.58f)
        farMountainPath.lineTo(w * 0.68f, horizonY - farPeakH * 1.00f)
        farMountainPath.lineTo(w * 0.82f, horizonY - farPeakH * 0.64f)
        farMountainPath.lineTo(w * 0.94f, horizonY - farPeakH * 0.80f)
        farMountainPath.lineTo(w, horizonY - farPeakH * 0.56f)
        farMountainPath.lineTo(w, horizonY + 2f)
        farMountainPath.close()

        // Build mid-ground mountain silhouette (asymmetric, calming slopes)
        val midPeakH = if (isLandscape) h * 0.165f else h * 0.115f
        midMountainPath.rewind()
        midMountainPath.moveTo(0f, horizonY + 2f)
        midMountainPath.lineTo(0f, horizonY - midPeakH * 0.62f)
        midMountainPath.lineTo(w * 0.16f, horizonY - midPeakH * 0.88f)
        midMountainPath.lineTo(w * 0.31f, horizonY - midPeakH * 0.34f)
        midMountainPath.lineTo(w * 0.48f, horizonY - midPeakH * 0.78f)
        midMountainPath.lineTo(w * 0.61f, horizonY - midPeakH * 0.40f)
        midMountainPath.lineTo(w * 0.79f, horizonY - midPeakH * 0.94f)
        midMountainPath.lineTo(w * 0.92f, horizonY - midPeakH * 0.52f)
        midMountainPath.lineTo(w, horizonY - midPeakH * 0.64f)
        midMountainPath.lineTo(w, horizonY + 2f)
        midMountainPath.close()

        // Subtle sunlit / moonlit ridge highlight on the left-facing slopes of mid peaks
        ridgeHighlightPath.rewind()
        ridgeHighlightPath.moveTo(w * 0.04f, horizonY - midPeakH * 0.68f)
        ridgeHighlightPath.lineTo(w * 0.16f, horizonY - midPeakH * 0.88f)
        ridgeHighlightPath.moveTo(w * 0.34f, horizonY - midPeakH * 0.42f)
        ridgeHighlightPath.lineTo(w * 0.48f, horizonY - midPeakH * 0.78f)
        ridgeHighlightPath.moveTo(w * 0.65f, horizonY - midPeakH * 0.50f)
        ridgeHighlightPath.lineTo(w * 0.79f, horizonY - midPeakH * 0.94f)

        // Mirrored mountain reflection on the lake surface
        val reflScale = 0.68f
        reflectionPath.rewind()
        reflectionPath.moveTo(0f, horizonY)
        reflectionPath.lineTo(0f, horizonY + midPeakH * 0.62f * reflScale)
        reflectionPath.lineTo(w * 0.16f, horizonY + midPeakH * 0.88f * reflScale)
        reflectionPath.lineTo(w * 0.31f, horizonY + midPeakH * 0.34f * reflScale)
        reflectionPath.lineTo(w * 0.48f, horizonY + midPeakH * 0.78f * reflScale)
        reflectionPath.lineTo(w * 0.61f, horizonY + midPeakH * 0.40f * reflScale)
        reflectionPath.lineTo(w * 0.79f, horizonY + midPeakH * 0.94f * reflScale)
        reflectionPath.lineTo(w * 0.92f, horizonY + midPeakH * 0.52f * reflScale)
        reflectionPath.lineTo(w, horizonY + midPeakH * 0.64f * reflScale)
        reflectionPath.lineTo(w, horizonY)
        reflectionPath.close()

        // Gentle grassy shoreline curve framing the lower display edge in portrait
        // (or the bottom of the viewport in landscape)
        val shoreY = if (isLandscape) h * 0.94f else h * 0.472f
        val bankDip = if (isLandscape) h * 0.055f else h * 0.032f
        shoreBankPath.rewind()
        shoreBankPath.moveTo(0f, shoreY - bankDip)
        shoreBankPath.quadTo(w * 0.26f, shoreY + bankDip * 0.55f, w * 0.52f, shoreY + bankDip * 0.30f)
        shoreBankPath.quadTo(w * 0.78f, shoreY + bankDip * 0.05f, w, shoreY - bankDip * 0.95f)
        shoreBankPath.lineTo(w, shoreY + bankDip * 1.4f)
        shoreBankPath.lineTo(0f, shoreY + bankDip * 1.4f)
        shoreBankPath.close()

        // Secondary bottom meadow silhouette (visible through frosted glass in portrait)
        bottomBankPath.rewind()
        bottomBankPath.moveTo(0f, h * 0.86f)
        bottomBankPath.quadTo(w * 0.32f, h * 0.93f, w * 0.60f, h * 0.90f)
        bottomBankPath.quadTo(w * 0.84f, h * 0.87f, w, h * 0.84f)
        bottomBankPath.lineTo(w, h)
        bottomBankPath.lineTo(0f, h)
        bottomBankPath.close()
    }

    fun draw(canvas: Canvas, w: Float, h: Float, elapsedSec: Float, isDark: Boolean, boost: Float) {
        if (w <= 0f || h <= 0f) return
        ensureCache(w, h, isDark)

        val gain = boost.coerceIn(1f, 1.45f)
        val isLandscape = w > h
        val horizonY = if (isLandscape) h * 0.44f else h * 0.30f
        val celestialX = w * 0.21f
        val celestialY = horizonY * 0.42f

        // 1. Sky backdrop
        canvas.drawRect(0f, 0f, w, horizonY + 2f, skyPaint)

        // 2. Stars in dark mode
        if (isDark) {
            for (s in stars) {
                val twinkle = 0.42f + 0.58f * sin((elapsedSec * s.freq + s.phase).toDouble()).toFloat()
                val a = (s.baseAlpha * twinkle * gain * 235f).toInt().coerceIn(0, 235)
                fillPaint.color = Color.argb(a, 214, 240, 250)
                canvas.drawCircle(s.xFrac * w, s.yFrac * horizonY, s.sizeDp * density, fillPaint)
            }
        }

        // 3. Soft sun (light) or crescent moon (dark)
        val auraR = maxOf(w, h) * 0.28f
        canvas.drawCircle(celestialX, celestialY, auraR, celestialAuraPaint)
        val bodyR = (if (isLandscape) 16f else 13.5f) * density
        if (isDark) {
            val moonLayer = canvas.saveLayer(
                celestialX - bodyR * 1.4f, celestialY - bodyR * 1.4f,
                celestialX + bodyR * 1.4f, celestialY + bodyR * 1.4f, null
            )
            fillPaint.color = Color.argb(175, 232, 248, 254)
            canvas.drawCircle(celestialX, celestialY, bodyR, fillPaint)
            canvas.drawCircle(celestialX + bodyR * 0.42f, celestialY - bodyR * 0.16f, bodyR * 0.86f, moonCutoutPaint)
            canvas.restoreToCount(moonLayer)
        } else {
            fillPaint.color = Color.argb(165, 255, 246, 214)
            canvas.drawCircle(celestialX, celestialY, bodyR, fillPaint)
        }

        // 4. Slow wispy sky clouds
        for (cl in clouds) {
            val cx = cl.xFrac * w
            val cy = cl.yFrac * horizonY
            val cw = cl.widthFrac * w
            val ch = cl.heightFrac * h
            val ca = (cl.alpha * gain * (if (isDark) 58f else 145f)).toInt().coerceIn(0, 175)
            fillPaint.color = if (isDark) Color.argb(ca, 108, 152, 174) else Color.argb(ca, 255, 255, 255)
            ovalRect.set(cx - cw * 0.5f, cy - ch * 0.5f, cx + cw * 0.5f, cy + ch * 0.5f)
            canvas.drawOval(ovalRect, fillPaint)
            ovalRect.set(cx - cw * 0.28f, cy - ch * 0.92f, cx + cw * 0.22f, cy + ch * 0.28f)
            canvas.drawOval(ovalRect, fillPaint)
        }

        // 5. Layered mountains
        fillPaint.color = if (isDark) Color.argb(120, 32, 64, 86) else Color.argb(105, 124, 166, 186)
        canvas.drawPath(farMountainPath, fillPaint)

        fillPaint.color = if (isDark) Color.argb(145, 22, 48, 66) else Color.argb(130, 76, 126, 134)
        canvas.drawPath(midMountainPath, fillPaint)

        // Subtle ridge rim light
        strokePaint.strokeWidth = 1.2f * density
        strokePaint.color = if (isDark) Color.argb(65, 148, 216, 232) else Color.argb(95, 244, 248, 240)
        canvas.drawPath(ridgeHighlightPath, strokePaint)

        // 6. Calm lake surface
        canvas.drawRect(0f, horizonY, w, h, waterPaint)

        // 7. Mirrored mountain reflection on water
        val reflDrift = sin((elapsedSec * 0.55f).toDouble()).toFloat() * 2.2f * density
        val reflSave = canvas.save()
        canvas.translate(reflDrift, 0f)
        fillPaint.color = if (isDark) Color.argb(52, 14, 32, 46) else Color.argb(42, 62, 114, 124)
        canvas.drawPath(reflectionPath, fillPaint)
        canvas.restoreToCount(reflSave)

        // 8. Shimmering sun/moon reflection column on the lake
        val reflBottom = if (isLandscape) h * 0.86f else h * 0.455f
        val shimmerCount = 10
        for (i in 0 until shimmerCount) {
            val t = i / (shimmerCount - 1f)
            val sy = horizonY + 4f * density + t * (reflBottom - horizonY - 8f * density)
            val wave = sin((elapsedSec * (1.15f + i * 0.14f) + i * 1.3f).toDouble()).toFloat()
            val halfW = (14f + t * 28f + wave * 5.5f) * density
            val sx = celestialX + wave * 5.5f * density
            val alpha = ((1f - t * 0.55f) * (0.48f + 0.24f * wave) * gain * 135f).toInt().coerceIn(0, 155)
            strokePaint.strokeWidth = (1.3f + t * 1.1f) * density
            strokePaint.color = if (isDark) Color.argb(alpha, 168, 232, 244) else Color.argb(alpha, 255, 248, 222)
            canvas.drawLine(sx - halfW, sy, sx + halfW, sy, strokePaint)
        }

        // 9. Gentle ambient horizontal lake ripples & slow expanding water rings
        strokePaint.strokeWidth = 1.0f * density
        for (i in 0 until 6) {
            val prog = ((elapsedSec * (0.018f + i * 0.004f) + i * 0.19f) % 1.2f) - 0.1f
            val ry = horizonY + (0.06f + i * 0.065f) * (if (isLandscape) h * 0.50f else h * 0.22f)
            val rw = (22f + (i % 3) * 14f) * density
            val rx = prog * w
            val fade = sin((prog.coerceIn(0f, 1f) * PI)).toFloat()
            val ra = (fade * gain * (if (isDark) 58f else 76f)).toInt().coerceIn(0, 120)
            strokePaint.color = if (isDark) Color.argb(ra, 130, 206, 222) else Color.argb(ra, 242, 250, 252)
            canvas.drawLine(rx - rw, ry, rx + rw, ry, strokePaint)
        }

        for (i in 0 until 3) {
            val cycle = (elapsedSec * 0.18f + i * 0.34f) % 1f
            val rx = w * (0.36f + i * 0.24f)
            val ry = horizonY + (if (isLandscape) h * (0.14f + i * 0.11f) else h * (0.055f + i * 0.032f))
            val radX = (6f + cycle * 26f) * density
            val radY = radX * 0.22f
            val ra = ((1f - cycle) * gain * (if (isDark) 62f else 82f)).toInt().coerceIn(0, 115)
            strokePaint.strokeWidth = 1.05f * density
            strokePaint.color = if (isDark) Color.argb(ra, 148, 218, 232) else Color.argb(ra, 246, 252, 254)
            ovalRect.set(rx - radX, ry - radY, rx + radX, ry + radY)
            canvas.drawOval(ovalRect, strokePaint)
        }

        // 10. Soft low-lying valley mist along the mountain shoreline
        canvas.drawRect(0f, horizonY - h * 0.045f, w, horizonY + h * 0.045f, mistPaint)

        // 11. Foreground shore bank & swaying grass blades
        val shoreY = if (isLandscape) h * 0.94f else h * 0.472f
        val bankDip = if (isLandscape) h * 0.055f else h * 0.032f

        fillPaint.color = if (isDark) Color.argb(125, 18, 42, 46) else Color.argb(115, 64, 118, 94)
        canvas.drawPath(shoreBankPath, fillPaint)

        if (!isLandscape) {
            fillPaint.color = if (isDark) Color.argb(140, 14, 36, 40) else Color.argb(128, 54, 106, 84)
            canvas.drawPath(bottomBankPath, fillPaint)
        }

        // Draw swaying grass blades along the foreground shore
        drawGrassField(canvas, w, h, shoreY, bankDip, elapsedSec, isDark, gain)

        // In portrait, also draw a lush swaying grass silhouette along the very bottom
        // so the frosted-glass keypad picks up calming meadow motion too.
        if (!isLandscape) {
            drawGrassField(canvas, w, h, h * 0.985f, h * 0.045f, elapsedSec + 1.4f, isDark, gain * 0.85f)
        }
    }

    private fun drawGrassField(
        canvas: Canvas,
        w: Float,
        h: Float,
        baseShoreY: Float,
        bankDip: Float,
        elapsedSec: Float,
        isDark: Boolean,
        gain: Float
    ) {
        val gust = sin((elapsedSec * 0.62f).toDouble()).toFloat() * 0.45f
        for (b in grassBlades) {
            val bx = b.xFrac * w
            val edgeDist = kotlin.math.abs(b.xFrac - 0.5f) * 2f
            // Follow the gentle concave shoreline curve (higher at edges, lower in center)
            val by = baseShoreY + bankDip * (0.35f - 1.15f * edgeDist * edgeDist) + 2f * density
            val bladeH = b.heightFrac * h
            val sway = sin((elapsedSec * b.swayFreq + b.phase).toDouble()).toFloat() * b.swayAmp + gust * 0.18f
            val tipDx = (b.leanBase + sway) * bladeH
            val ctrlDx = tipDx * 0.42f
            val tipX = bx + tipDx
            val tipY = by - bladeH

            val col = if (isDark) {
                when (b.shade) {
                    0 -> Color.argb((105 * gain).toInt().coerceIn(0, 155), 32, 76, 78)
                    1 -> Color.argb((125 * gain).toInt().coerceIn(0, 175), 24, 62, 66)
                    else -> Color.argb((142 * gain).toInt().coerceIn(0, 190), 18, 50, 54)
                }
            } else {
                when (b.shade) {
                    0 -> Color.argb((98 * gain).toInt().coerceIn(0, 150), 86, 144, 112)
                    1 -> Color.argb((118 * gain).toInt().coerceIn(0, 168), 66, 122, 92)
                    else -> Color.argb((136 * gain).toInt().coerceIn(0, 185), 50, 102, 76)
                }
            }

            // Tapered organic grass blade polygon
            val halfBase = b.widthDp * density * 0.65f
            grassPath.rewind()
            grassPath.moveTo(bx - halfBase, by)
            grassPath.quadTo(bx + ctrlDx - halfBase * 0.35f, by - bladeH * 0.55f, tipX, tipY)
            grassPath.quadTo(bx + ctrlDx + halfBase * 0.35f, by - bladeH * 0.55f, bx + halfBase, by)
            grassPath.close()
            fillPaint.color = col
            canvas.drawPath(grassPath, fillPaint)

            // Occasional slender lakeside reed head
            if (b.hasReed) {
                val reedW = 2.0f * density
                val reedH = 6.0f * density
                fillPaint.color = if (isDark) Color.argb(120, 42, 84, 86) else Color.argb(122, 92, 116, 86)
                ovalRect.set(tipX - reedW, tipY - reedH * 0.5f, tipX + reedW, tipY + reedH * 0.5f)
                canvas.drawOval(ovalRect, fillPaint)
            }
        }
    }
}
