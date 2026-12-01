package com.amitutilitysoft.mepcalc

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ground-perspective Sky View ambient background renderer for [WinterFrostView].
 *
 * Looks up into an expansive sky framed by swaying tree bushes & leafy branches
 * in the foreground, with cruising airplanes (contrails by day, blinking nav
 * lights at night), occasional flapping birds, and occasional sky objects
 * (hot-air balloon & drifting wisps by day; shooting stars, gliding satellite,
 * sky lantern & fireflies at night).
 *
 * Pre-caches shaders and paths for zero per-frame allocations in [draw].
 */
internal class SkyViewSceneRenderer(private val density: Float) {

    private data class SkyCloud(
        var xFrac: Float,
        val yFrac: Float,
        val widthFrac: Float,
        val heightFrac: Float,
        val speed: Float,
        val alpha: Float
    )

    private data class SkyStar(
        val xFrac: Float,
        val yFrac: Float,
        val sizeDp: Float,
        val freq: Float,
        val phase: Float,
        val baseAlpha: Float,
        val tint: Int
    )

    private data class Flight(
        var progress: Float, // active in [0, 1]; wraps across [-0.35, 1.95] for natural pauses
        val speed: Float,
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val sizeDp: Float,
        val contrailFrac: Float,
        val strobePhase: Float
    )

    private data class Bird(
        var progress: Float, // active in [0, 1]; wraps across [-0.3, 2.3] so birds appear occasionally
        val speed: Float,
        val baseY: Float,
        val arcAmp: Float,
        val sizeDp: Float,
        val flapFreq: Float,
        val phase: Float,
        val leftToRight: Boolean
    )

    private data class FloatingWisp(
        var xFrac: Float,
        var yFrac: Float,
        val speedX: Float,
        val speedY: Float,
        val phase: Float,
        val sizeDp: Float
    )

    private data class BushCluster(
        val anchorXFrac: Float,
        val offsetYFrac: Float, // relative to shore baseline
        val radiusDp: Float,
        val swayAmpDp: Float,
        val swayFreq: Float,
        val phase: Float,
        val layer: Int // 0 = back, 1 = mid, 2 = front
    )

    private val clouds = listOf(
        SkyCloud(xFrac = 0.14f, yFrac = 0.11f, widthFrac = 0.28f, heightFrac = 0.030f, speed = 0.0055f, alpha = 0.44f),
        SkyCloud(xFrac = 0.62f, yFrac = 0.19f, widthFrac = 0.34f, heightFrac = 0.036f, speed = 0.0040f, alpha = 0.36f),
        SkyCloud(xFrac = 0.86f, yFrac = 0.08f, widthFrac = 0.22f, heightFrac = 0.024f, speed = 0.0068f, alpha = 0.32f),
        SkyCloud(xFrac = 0.36f, yFrac = 0.29f, widthFrac = 0.25f, heightFrac = 0.026f, speed = 0.0048f, alpha = 0.28f)
    )

    private val stars: List<SkyStar> = List(32) { i ->
        val r = Random(62019 + i * 47)
        SkyStar(
            xFrac = r.nextFloat(),
            yFrac = 0.02f + r.nextFloat() * 0.44f,
            sizeDp = 0.85f + r.nextFloat() * 1.35f,
            freq = 0.7f + r.nextFloat() * 1.5f,
            phase = r.nextFloat() * 6.28318f,
            baseAlpha = 0.24f + r.nextFloat() * 0.48f,
            tint = i % 3
        )
    }

    // Two staggered high-altitude flights cruising along gentle diagonal paths
    private val flights = listOf(
        Flight(
            progress = 0.22f,
            speed = 0.032f,
            startX = -0.10f, startY = 0.26f,
            endX = 1.12f, endY = 0.08f,
            sizeDp = 11.5f,
            contrailFrac = 0.34f,
            strobePhase = 0.2f
        ),
        Flight(
            progress = 1.18f,
            speed = 0.024f,
            startX = 1.10f, startY = 0.15f,
            endX = -0.12f, endY = 0.23f,
            sizeDp = 8.5f,
            contrailFrac = 0.28f,
            strobePhase = 2.7f
        )
    )

    // Occasional birds: a small flock of 3 + a pair + 1 solo high glider
    private val birds = listOf(
        // Flock of 3 flying left -> right
        Bird(progress = 0.48f, speed = 0.056f, baseY = 0.20f, arcAmp = 0.018f, sizeDp = 6.2f, flapFreq = 5.4f, phase = 0.0f, leftToRight = true),
        Bird(progress = 0.43f, speed = 0.056f, baseY = 0.225f, arcAmp = 0.016f, sizeDp = 5.4f, flapFreq = 5.8f, phase = 1.3f, leftToRight = true),
        Bird(progress = 0.45f, speed = 0.056f, baseY = 0.178f, arcAmp = 0.019f, sizeDp = 5.0f, flapFreq = 5.2f, phase = 2.6f, leftToRight = true),
        // Occasional pair flying right -> left
        Bird(progress = 1.55f, speed = 0.048f, baseY = 0.12f, arcAmp = 0.014f, sizeDp = 5.2f, flapFreq = 4.9f, phase = 0.7f, leftToRight = false),
        Bird(progress = 1.50f, speed = 0.048f, baseY = 0.145f, arcAmp = 0.014f, sizeDp = 4.6f, flapFreq = 5.3f, phase = 2.1f, leftToRight = false),
        // Solo high glider
        Bird(progress = 2.02f, speed = 0.038f, baseY = 0.29f, arcAmp = 0.020f, sizeDp = 6.8f, flapFreq = 3.8f, phase = 1.9f, leftToRight = true)
    )

    // Occasional light-mode hot-air balloon & dark-mode sky lantern / satellite
    private var balloonProgress = 0.65f // active in [0, 1], wraps across [-0.4, 2.4]
    private var lanternProgress = 0.30f // active in [0, 1], wraps across [-0.3, 2.1]
    private var satelliteProgress = 0.12f

    // Delicate drifting wisps (light) / pulsing fireflies near bushes (dark)
    private val wisps: List<FloatingWisp> = List(6) { i ->
        val r = Random(30911 + i * 73)
        FloatingWisp(
            xFrac = r.nextFloat(),
            yFrac = 0.16f + r.nextFloat() * 0.28f,
            speedX = 0.012f + r.nextFloat() * 0.014f,
            speedY = -0.004f - r.nextFloat() * 0.005f,
            phase = r.nextFloat() * 6.28318f,
            sizeDp = 1.8f + r.nextFloat() * 1.4f
        )
    }

    // Layered foreground tree bushes peeking in from the lower-left and lower-right
    // (ground perspective looking up through a clearing into the open sky)
    private val bushClusters = listOf(
        // Left-side bush & overhanging canopy (tucked gently into the corner)
        BushCluster(anchorXFrac = -0.03f, offsetYFrac = -0.042f, radiusDp = 34f, swayAmpDp = 4.5f, swayFreq = 1.05f, phase = 0.2f, layer = 0),
        BushCluster(anchorXFrac = 0.06f, offsetYFrac = -0.014f, radiusDp = 26f, swayAmpDp = 4.0f, swayFreq = 1.18f, phase = 1.0f, layer = 1),
        BushCluster(anchorXFrac = 0.14f, offsetYFrac = 0.010f, radiusDp = 19f, swayAmpDp = 3.4f, swayFreq = 1.28f, phase = 1.9f, layer = 2),
        BushCluster(anchorXFrac = 0.01f, offsetYFrac = 0.008f, radiusDp = 24f, swayAmpDp = 3.8f, swayFreq = 1.12f, phase = 2.6f, layer = 2),
        // Right-side bush & overhanging canopy
        BushCluster(anchorXFrac = 1.03f, offsetYFrac = -0.045f, radiusDp = 35f, swayAmpDp = 4.8f, swayFreq = 1.02f, phase = 0.8f, layer = 0),
        BushCluster(anchorXFrac = 0.93f, offsetYFrac = -0.016f, radiusDp = 27f, swayAmpDp = 4.1f, swayFreq = 1.15f, phase = 1.7f, layer = 1),
        BushCluster(anchorXFrac = 0.84f, offsetYFrac = 0.012f, radiusDp = 19f, swayAmpDp = 3.3f, swayFreq = 1.32f, phase = 2.5f, layer = 2),
        BushCluster(anchorXFrac = 0.98f, offsetYFrac = 0.010f, radiusDp = 23f, swayAmpDp = 3.8f, swayFreq = 1.10f, phase = 3.2f, layer = 2)
    )

    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val planePath = Path()
    private val birdPath = Path()
    private val branchPath = Path()
    private val balloonPath = Path()
    private val ovalRect = RectF()

    private var cachedW = 0f
    private var cachedH = 0f
    private var cachedDark: Boolean? = null

    fun step(dt: Float) {
        for (cl in clouds) {
            cl.xFrac += cl.speed * dt
            if (cl.xFrac > 1.26f) cl.xFrac = -0.26f
        }
        for (f in flights) {
            f.progress += f.speed * dt
            if (f.progress > 1.95f) f.progress = -0.35f
        }
        for (b in birds) {
            b.progress += b.speed * dt
            if (b.progress > 2.30f) b.progress = -0.30f
        }
        balloonProgress += 0.011f * dt
        if (balloonProgress > 2.40f) balloonProgress = -0.40f

        lanternProgress += 0.016f * dt
        if (lanternProgress > 2.10f) lanternProgress = -0.30f

        satelliteProgress += 0.022f * dt
        if (satelliteProgress > 1.85f) satelliteProgress = -0.45f

        for (wp in wisps) {
            wp.xFrac += wp.speedX * dt
            wp.yFrac += wp.speedY * dt
            if (wp.xFrac > 1.08f) wp.xFrac = -0.08f
            if (wp.yFrac < 0.04f) wp.yFrac = 0.44f
        }
    }

    private fun ensureCache(w: Float, h: Float, isDark: Boolean) {
        if (cachedW == w && cachedH == h && cachedDark == isDark) return
        cachedW = w
        cachedH = h
        cachedDark = isDark

        skyPaint.shader = if (isDark) {
            LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(105, 14, 24, 46),
                    Color.argb(62, 24, 38, 66),
                    Color.argb(28, 32, 48, 76)
                ),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(95, 106, 172, 228),
                    Color.argb(52, 166, 210, 242),
                    Color.argb(22, 216, 234, 248)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val glowX = w * 0.78f
        val glowY = h * 0.09f
        auraPaint.shader = if (isDark) {
            RadialGradient(
                glowX, glowY, maxOf(w, h) * 0.30f,
                intArrayOf(
                    Color.argb(42, 112, 158, 238),
                    Color.argb(14, 82, 118, 196),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(
                glowX, glowY, maxOf(w, h) * 0.34f,
                intArrayOf(
                    Color.argb(72, 255, 246, 212),
                    Color.argb(26, 230, 242, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    fun draw(canvas: Canvas, w: Float, h: Float, elapsedSec: Float, isDark: Boolean, boost: Float) {
        if (w <= 0f || h <= 0f) return
        ensureCache(w, h, isDark)

        val gain = boost.coerceIn(1f, 1.45f)
        val isLandscape = w > h
        val skySpanH = if (isLandscape) h * 0.85f else h * 0.46f

        // 1. Expansive zenith-to-horizon sky gradient + soft upper glow
        canvas.drawRect(0f, 0f, w, h, skyPaint)
        canvas.drawCircle(w * 0.78f, h * 0.09f, maxOf(w, h) * 0.34f, auraPaint)

        // 2. Starfield + shooting stars + gliding satellite (dark mode)
        if (isDark) {
            drawStarsAndMeteors(canvas, w, skySpanH, elapsedSec, gain)
            drawSatellite(canvas, w, skySpanH, elapsedSec, gain)
        }

        // 3. High-altitude drifting clouds
        for (cl in clouds) {
            val cx = cl.xFrac * w
            val cy = cl.yFrac * (if (isLandscape) h * 0.95f else h)
            val cw = cl.widthFrac * w
            val ch = cl.heightFrac * h
            val ca = (cl.alpha * gain * (if (isDark) 34f else 115f)).toInt().coerceIn(0, 135)
            fillPaint.color = if (isDark) Color.argb(ca, 92, 120, 166) else Color.argb(ca, 255, 255, 255)
            ovalRect.set(cx - cw * 0.5f, cy - ch * 0.5f, cx + cw * 0.5f, cy + ch * 0.5f)
            canvas.drawOval(ovalRect, fillPaint)
            ovalRect.set(cx - cw * 0.30f, cy - ch * 0.95f, cx + cw * 0.18f, cy + ch * 0.25f)
            canvas.drawOval(ovalRect, fillPaint)
            ovalRect.set(cx + cw * 0.04f, cy - ch * 0.78f, cx + cw * 0.40f, cy + ch * 0.30f)
            canvas.drawOval(ovalRect, fillPaint)
        }

        // 4. Cruising flights (airplanes + contrails / blinking nav lights)
        drawFlights(canvas, w, skySpanH, elapsedSec, isDark, gain)

        // 5. Other occasional sky objects (hot-air balloon in light, rising sky lantern in dark)
        if (isDark) {
            drawSkyLantern(canvas, w, skySpanH, elapsedSec, gain)
        } else {
            drawHotAirBalloon(canvas, w, skySpanH, elapsedSec, gain)
        }

        // 6. Occasional flapping birds
        drawBirds(canvas, w, skySpanH, elapsedSec, isDark, gain)

        // 7. Gentle floating wisps (light) or glowing fireflies near foliage (dark)
        drawWispsOrFireflies(canvas, w, skySpanH, elapsedSec, isDark, gain)

        // 8. Foreground tree bushes swaying in the wind (ground perspective)
        val bushBaselineY = if (isLandscape) h * 0.96f else h * 0.475f
        drawSwayingBushes(canvas, w, h, bushBaselineY, elapsedSec, isDark, gain)

        // In portrait, also frame the bottom edge behind the frosted keypad so the
        // frosted glass reflects lush swaying foliage silhouettes at the base.
        if (!isLandscape) {
            drawSwayingBushes(canvas, w, h, h * 0.985f, elapsedSec + 1.3f, isDark, gain * 0.85f)
        }
    }

    private fun drawStarsAndMeteors(canvas: Canvas, w: Float, skySpanH: Float, elapsedSec: Float, gain: Float) {
        for (s in stars) {
            val twinkle = 0.40f + 0.60f * sin((elapsedSec * s.freq + s.phase).toDouble()).toFloat()
            val a = (s.baseAlpha * twinkle * gain * 235f).toInt().coerceIn(0, 235)
            fillPaint.color = when (s.tint) {
                0 -> Color.argb(a, 224, 236, 255)
                1 -> Color.argb(a, 186, 214, 255)
                else -> Color.argb(a, 245, 240, 226)
            }
            canvas.drawCircle(s.xFrac * w, s.yFrac * skySpanH * 1.95f, s.sizeDp * density, fillPaint)
        }

        // Two staggered occasional shooting stars
        for (m in 0 until 2) {
            val period = if (m == 0) 9.5f else 14.2f
            val localT = (elapsedSec + m * 4.8f) % period
            val activeDur = 0.85f
            if (localT >= activeDur) continue
            val p = localT / activeDur
            val sx = w * (if (m == 0) 0.78f else 0.34f)
            val sy = skySpanH * (if (m == 0) 0.14f else 0.22f)
            val dx = w * (if (m == 0) -0.34f else 0.32f)
            val dy = skySpanH * (if (m == 0) 0.28f else 0.22f)
            val headX = sx + dx * p
            val headY = sy + dy * p
            val tailP = (p - 0.24f).coerceAtLeast(0f)
            val tailX = sx + dx * tailP
            val tailY = sy + dy * tailP
            val env = sin((p * PI)).toFloat()
            val alpha = (env * gain * 215f).toInt().coerceIn(0, 235)
            strokePaint.strokeWidth = 1.6f * density
            strokePaint.color = Color.argb(alpha, 212, 234, 255)
            canvas.drawLine(tailX, tailY, headX, headY, strokePaint)
            fillPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(headX, headY, 1.9f * density, fillPaint)
        }
    }

    private fun drawSatellite(canvas: Canvas, w: Float, skySpanH: Float, elapsedSec: Float, gain: Float) {
        if (satelliteProgress < 0f || satelliteProgress > 1f) return
        val x = (-0.05f + satelliteProgress * 1.10f) * w
        val y = (0.36f - satelliteProgress * 0.24f) * skySpanH
        val glint = 0.55f + 0.45f * sin((elapsedSec * 2.2f).toDouble()).toFloat()
        val a = (glint * gain * 185f).toInt().coerceIn(0, 220)
        fillPaint.color = Color.argb((a * 0.35f).toInt(), 158, 206, 255)
        canvas.drawCircle(x, y, 3.6f * density, fillPaint)
        fillPaint.color = Color.argb(a, 238, 246, 255)
        canvas.drawCircle(x, y, 1.35f * density, fillPaint)
    }

    private fun drawFlights(
        canvas: Canvas,
        w: Float,
        skySpanH: Float,
        elapsedSec: Float,
        isDark: Boolean,
        gain: Float
    ) {
        for (f in flights) {
            if (f.progress < -0.20f || f.progress > 1.25f) continue
            val sx = f.startX * w
            val sy = f.startY * skySpanH * 2.0f
            val ex = f.endX * w
            val ey = f.endY * skySpanH * 2.0f
            val px = sx + (ex - sx) * f.progress
            val py = sy + (ey - sy) * f.progress
            val dx = ex - sx
            val dy = ey - sy
            val headingDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()

            // Soft fading contrail behind the aircraft (segmented for smooth alpha taper)
            val tailStart = f.progress - 0.015f
            val tailEnd = f.progress - f.contrailFrac
            val steps = 8
            for (k in 0 until steps) {
                val t0 = tailStart + (tailEnd - tailStart) * (k / steps.toFloat())
                val t1 = tailStart + (tailEnd - tailStart) * ((k + 1) / steps.toFloat())
                val fade = 1f - (k / steps.toFloat())
                val ca = (fade * fade * gain * (if (isDark) 40f else 102f)).toInt().coerceIn(0, 128)
                strokePaint.strokeWidth = (1.1f + (1f - fade) * 1.6f) * density
                strokePaint.color = if (isDark) Color.argb(ca, 162, 198, 236) else Color.argb(ca, 255, 255, 255)
                canvas.drawLine(
                    sx + dx * t0, sy + dy * t0,
                    sx + dx * t1, sy + dy * t1,
                    strokePaint
                )
            }

            // Minimalist vector airplane silhouette rotated to match flight heading
            val sz = f.sizeDp * density
            val save = canvas.save()
            canvas.translate(px, py)
            canvas.rotate(headingDeg)

            planePath.rewind()
            // Nose -> upper swept wing -> tail -> lower swept wing -> nose
            planePath.moveTo(sz * 0.65f, 0f)
            planePath.lineTo(sz * 0.14f, -sz * 0.11f)
            planePath.lineTo(-sz * 0.24f, -sz * 0.68f)
            planePath.lineTo(-sz * 0.36f, -sz * 0.64f)
            planePath.lineTo(-sz * 0.16f, -sz * 0.11f)
            planePath.lineTo(-sz * 0.56f, -sz * 0.08f)
            planePath.lineTo(-sz * 0.72f, -sz * 0.30f)
            planePath.lineTo(-sz * 0.78f, -sz * 0.26f)
            planePath.lineTo(-sz * 0.68f, 0f)
            planePath.lineTo(-sz * 0.78f, sz * 0.26f)
            planePath.lineTo(-sz * 0.72f, sz * 0.30f)
            planePath.lineTo(-sz * 0.56f, sz * 0.08f)
            planePath.lineTo(-sz * 0.16f, sz * 0.11f)
            planePath.lineTo(-sz * 0.36f, sz * 0.64f)
            planePath.lineTo(-sz * 0.24f, sz * 0.68f)
            planePath.lineTo(sz * 0.14f, sz * 0.11f)
            planePath.close()

            fillPaint.color = if (isDark) {
                Color.argb((125 * gain).toInt().coerceIn(0, 165), 178, 206, 236)
            } else {
                Color.argb((140 * gain).toInt().coerceIn(0, 178), 76, 108, 138)
            }
            canvas.drawPath(planePath, fillPaint)

            // Blinking aviation navigation & strobe lights in dark mode
            if (isDark) {
                val strobe = ((elapsedSec * 0.85f + f.strobePhase) % 1f) < 0.16f
                // Port (red) and starboard (green) wingtip markers
                fillPaint.color = Color.argb(215, 248, 108, 108)
                canvas.drawCircle(-sz * 0.28f, -sz * 0.64f, 1.2f * density, fillPaint)
                fillPaint.color = Color.argb(215, 102, 235, 162)
                canvas.drawCircle(-sz * 0.28f, sz * 0.64f, 1.2f * density, fillPaint)
                if (strobe) {
                    fillPaint.color = Color.argb(120, 255, 255, 255)
                    canvas.drawCircle(-sz * 0.06f, 0f, 3.6f * density, fillPaint)
                    fillPaint.color = Color.argb(245, 255, 255, 255)
                    canvas.drawCircle(-sz * 0.06f, 0f, 1.4f * density, fillPaint)
                }
            }
            canvas.restoreToCount(save)
        }
    }

    private fun drawBirds(
        canvas: Canvas,
        w: Float,
        skySpanH: Float,
        elapsedSec: Float,
        isDark: Boolean,
        gain: Float
    ) {
        strokePaint.strokeWidth = 1.35f * density
        for (b in birds) {
            if (b.progress < -0.08f || b.progress > 1.08f) continue
            val x = if (b.leftToRight) b.progress * w else (1f - b.progress) * w
            val y = (b.baseY + sin((b.progress * PI * 1.5f + b.phase).toDouble()).toFloat() * b.arcAmp) * skySpanH * 2.0f
            val span = b.sizeDp * density
            val flap = sin((elapsedSec * b.flapFreq + b.phase).toDouble()).toFloat()
            val tipY = -flap * span * 0.42f
            val midY = -span * 0.26f - flap * span * 0.16f

            birdPath.rewind()
            birdPath.moveTo(x - span, y + tipY)
            birdPath.quadTo(x - span * 0.46f, y + midY, x, y)
            birdPath.quadTo(x + span * 0.46f, y + midY, x + span, y + tipY)

            val alpha = (gain * (if (isDark) 96f else 128f)).toInt().coerceIn(0, 165)
            strokePaint.color = if (isDark) Color.argb(alpha, 164, 194, 228) else Color.argb(alpha, 56, 82, 108)
            canvas.drawPath(birdPath, strokePaint)
        }
    }

    private fun drawHotAirBalloon(canvas: Canvas, w: Float, skySpanH: Float, elapsedSec: Float, gain: Float) {
        if (balloonProgress < -0.10f || balloonProgress > 1.10f) return
        val bx = balloonProgress * w
        val bob = sin((elapsedSec * 0.72f).toDouble()).toFloat() * 5.5f * density
        val by = skySpanH * 0.62f + bob
        val r = 9.5f * density

        // Envelope silhouette
        balloonPath.rewind()
        balloonPath.moveTo(bx, by - r * 1.15f)
        balloonPath.cubicTo(bx + r * 1.15f, by - r * 1.12f, bx + r * 1.10f, by + r * 0.15f, bx + r * 0.34f, by + r * 0.92f)
        balloonPath.lineTo(bx - r * 0.34f, by + r * 0.92f)
        balloonPath.cubicTo(bx - r * 1.10f, by + r * 0.15f, bx - r * 1.15f, by - r * 1.12f, bx, by - r * 1.15f)
        balloonPath.close()

        fillPaint.color = Color.argb((128 * gain).toInt().coerceIn(0, 170), 226, 132, 112)
        canvas.drawPath(balloonPath, fillPaint)

        // Soft cream center stripe
        ovalRect.set(bx - r * 0.42f, by - r * 1.12f, bx + r * 0.42f, by + r * 0.88f)
        fillPaint.color = Color.argb((120 * gain).toInt().coerceIn(0, 162), 252, 238, 214)
        canvas.drawOval(ovalRect, fillPaint)

        // Suspension lines + tiny basket
        strokePaint.strokeWidth = 0.85f * density
        strokePaint.color = Color.argb((160 * gain).toInt().coerceIn(0, 210), 96, 84, 78)
        canvas.drawLine(bx - r * 0.24f, by + r * 0.92f, bx - r * 0.18f, by + r * 1.28f, strokePaint)
        canvas.drawLine(bx + r * 0.24f, by + r * 0.92f, bx + r * 0.18f, by + r * 1.28f, strokePaint)
        fillPaint.color = Color.argb((185 * gain).toInt().coerceIn(0, 225), 116, 92, 76)
        ovalRect.set(bx - r * 0.26f, by + r * 1.26f, bx + r * 0.26f, by + r * 1.54f)
        canvas.drawRoundRect(ovalRect, 1.5f * density, 1.5f * density, fillPaint)
    }

    private fun drawSkyLantern(canvas: Canvas, w: Float, skySpanH: Float, elapsedSec: Float, gain: Float) {
        if (lanternProgress < -0.05f || lanternProgress > 1.05f) return
        val driftX = sin((elapsedSec * 0.55f).toDouble()).toFloat() * 14f * density
        val lx = w * (0.28f + lanternProgress * 0.24f) + driftX
        val ly = skySpanH * (1.02f - lanternProgress * 0.92f)
        val glowPulse = 0.82f + 0.18f * sin((elapsedSec * 3.1f).toDouble()).toFloat()
        val r = 5.2f * density

        // Soft warm amber halo
        fillPaint.color = Color.argb((58 * glowPulse * gain).toInt().coerceIn(0, 120), 255, 196, 112)
        canvas.drawCircle(lx, ly, r * 2.6f, fillPaint)
        // Lantern body
        fillPaint.color = Color.argb((148 * glowPulse * gain).toInt().coerceIn(0, 185), 255, 206, 134)
        ovalRect.set(lx - r * 0.72f, ly - r, lx + r * 0.72f, ly + r * 0.82f)
        canvas.drawRoundRect(ovalRect, r * 0.45f, r * 0.45f, fillPaint)
        // Bright inner flame dot
        fillPaint.color = Color.argb((235 * glowPulse).toInt().coerceIn(0, 250), 255, 244, 210)
        canvas.drawCircle(lx, ly + r * 0.35f, r * 0.28f, fillPaint)
    }

    private fun drawWispsOrFireflies(
        canvas: Canvas,
        w: Float,
        skySpanH: Float,
        elapsedSec: Float,
        isDark: Boolean,
        gain: Float
    ) {
        for (wp in wisps) {
            val bobX = sin((elapsedSec * 0.9f + wp.phase).toDouble()).toFloat() * 8f * density
            val bobY = cos((elapsedSec * 0.75f + wp.phase).toDouble()).toFloat() * 5f * density
            val cx = wp.xFrac * w + bobX
            val cy = wp.yFrac * skySpanH * 2.0f + bobY
            val pulse = 0.40f + 0.60f * sin((elapsedSec * 1.9f + wp.phase).toDouble()).toFloat()
            val rad = wp.sizeDp * density
            if (isDark) {
                val a = (pulse * gain * 165f).toInt().coerceIn(0, 215)
                fillPaint.color = Color.argb((a * 0.35f).toInt(), 188, 240, 168)
                canvas.drawCircle(cx, cy, rad * 2.4f, fillPaint)
                fillPaint.color = Color.argb(a, 224, 252, 198)
                canvas.drawCircle(cx, cy, rad * 0.75f, fillPaint)
            } else {
                val a = (pulse * gain * 145f).toInt().coerceIn(0, 190)
                fillPaint.color = Color.argb(a, 255, 255, 255)
                canvas.drawCircle(cx, cy, rad * 0.7f, fillPaint)
            }
        }
    }

    private fun drawSwayingBushes(
        canvas: Canvas,
        w: Float,
        h: Float,
        baselineY: Float,
        elapsedSec: Float,
        isDark: Boolean,
        gain: Float
    ) {
        val windGust = sin((elapsedSec * 0.78f).toDouble()).toFloat() +
            0.35f * sin((elapsedSec * 1.95f + 0.9f).toDouble()).toFloat()

        // 1. Subtle swaying tree twigs/branches rising from left & right bush anchors
        strokePaint.strokeWidth = 2.0f * density
        strokePaint.color = if (isDark) Color.argb(105, 26, 46, 56) else Color.argb(95, 58, 92, 70)
        for (side in 0..1) {
            val isLeft = side == 0
            val baseX = if (isLeft) w * 0.04f else w * 0.96f
            val dir = if (isLeft) 1f else -1f
            val sway = windGust * 7.5f * density
            branchPath.rewind()
            branchPath.moveTo(baseX, baselineY + 8f * density)
            branchPath.quadTo(
                baseX + dir * 24f * density + sway * 0.4f,
                baselineY - 30f * density,
                baseX + dir * 56f * density + sway,
                baselineY - 54f * density
            )
            canvas.drawPath(branchPath, strokePaint)
        }

        // 2. Layered organic bush clusters swaying smoothly in the breeze
        for (cluster in bushClusters) {
            val localSway = (sin((elapsedSec * cluster.swayFreq + cluster.phase).toDouble()).toFloat() * 0.65f +
                windGust * 0.45f) * cluster.swayAmpDp * density
            val cx = cluster.anchorXFrac * w + localSway
            val cy = baselineY + cluster.offsetYFrac * h
            val r = cluster.radiusDp * density

            val col = if (isDark) {
                when (cluster.layer) {
                    0 -> Color.argb((105 * gain).toInt().coerceIn(0, 150), 26, 54, 66)
                    1 -> Color.argb((122 * gain).toInt().coerceIn(0, 168), 20, 44, 56)
                    else -> Color.argb((138 * gain).toInt().coerceIn(0, 184), 16, 36, 46)
                }
            } else {
                when (cluster.layer) {
                    0 -> Color.argb((95 * gain).toInt().coerceIn(0, 142), 84, 146, 102)
                    1 -> Color.argb((114 * gain).toInt().coerceIn(0, 162), 64, 124, 84)
                    else -> Color.argb((130 * gain).toInt().coerceIn(0, 178), 48, 102, 70)
                }
            }
            fillPaint.color = col

            // Main organic canopy silhouette (3 overlapping foliage lobes)
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx - r * 0.62f + localSway * 0.18f, cy + r * 0.24f, r * 0.72f, fillPaint)
            canvas.drawCircle(cx + r * 0.60f + localSway * 0.22f, cy + r * 0.20f, r * 0.74f, fillPaint)
            canvas.drawCircle(cx + localSway * 0.30f, cy - r * 0.56f, r * 0.58f, fillPaint)

            // Soft sunlit / moonlit rim highlight along the top crown of outer bushes
            fillPaint.color = if (isDark) {
                Color.argb((42 * gain).toInt().coerceIn(0, 90), 120, 178, 210)
            } else {
                Color.argb((62 * gain).toInt().coerceIn(0, 115), 178, 226, 152)
            }
            canvas.drawCircle(cx + localSway * 0.34f, cy - r * 0.64f, r * 0.36f, fillPaint)
        }
    }
}
