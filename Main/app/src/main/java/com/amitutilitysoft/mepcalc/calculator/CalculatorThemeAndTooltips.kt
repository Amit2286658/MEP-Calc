package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StyleSpan
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.widget.CompoundButtonCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.amitutilitysoft.mepcalc.databinding.ActivityMainBinding
import kotlin.math.hypot


internal fun MainActivity.applyThemeColors(dark: Boolean) {
    val displayBg   = if (dark) "#1A2026" else "#F2F6FA"
    val sheetBg     = if (dark) "#212830" else "#EBF1F6"
    val pillBg      = if (dark) "#151B20" else "#E4ECF3"
    val primaryText = if (dark) "#EAF2F8" else "#26323C"
    val secondaryText = if (dark) "#899AA8" else "#6E7F8E"
    val accentColor = if (dark) "#26B8C4" else "#E0867A"

    window.statusBarColor = Color.parseColor(displayBg)
    window.navigationBarColor = Color.parseColor(sheetBg)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        // Prevent Android from drawing a translucent grey/white contrast scrim
        // over our themed surface in 3-button navigation mode.
        window.isNavigationBarContrastEnforced = false
    }
    window.setBackgroundDrawable(ColorDrawable(Color.parseColor(displayBg)))
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }

    val atmosphereEnabled = prefs.getBoolean("atmosphere_enabled", true)
    val lightAtmo = LightAtmosphere.fromKey(prefs.getString("atmosphere_light", LightAtmosphere.WINDY_LEAVES.key))
    val darkAtmo = DarkAtmosphere.fromKey(prefs.getString("atmosphere_dark", DarkAtmosphere.WINTER_SNOW.key))

    binding.rootFrame.setBackgroundColor(Color.parseColor(displayBg))
    binding.calculatorContainer.setBackgroundColor(
        if (atmosphereEnabled) Color.TRANSPARENT else Color.parseColor(displayBg)
    )
    binding.winterFrostView.setKeypadBlurTarget(binding.keypadSheet)
    binding.winterFrostView.configure(
        dark = dark,
        enabled = atmosphereEnabled,
        light = lightAtmo,
        darkStyle = darkAtmo,
        accent = Color.parseColor(accentColor)
    )
    binding.displaySection.background = DisplayAmbientWashDrawable(
        accentColor = Color.parseColor(accentColor),
        isDark = dark
    )

    binding.themeTogglePill.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 24f * resources.displayMetrics.density
        setColor(Color.parseColor(pillBg))
    }

    binding.btnAboutInfo.background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor(pillBg))
    }
    binding.ivAboutInfo.setColorFilter(Color.parseColor(if (dark) "#CCCCCC" else "#444444"))

    binding.ivSun.setColorFilter(Color.parseColor(if (dark) "#757575" else "#222222"))
    binding.ivMoon.setColorFilter(Color.parseColor(if (dark) "#FFFFFF" else "#A0A0A0"))

    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked))
    CompoundButtonCompat.setButtonTintList(binding.cbMrToggle, ColorStateList(states, intArrayOf(Color.parseColor(accentColor), Color.parseColor(secondaryText))))

    binding.tvMrHeaderLabel.setTextColor(Color.parseColor(if (dark) "#D8DEE4" else "#444444"))
    val pillStroke = Color.parseColor(if (dark) "#2E3338" else "#DCDCDC")
    val pillRadius = 14f * resources.displayMetrics.density
    val strokePx = (1f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
    binding.tvAngleMode.setTextColor(Color.parseColor(if (dark) "#C8D0D8" else "#555555"))
    binding.tvAngleMode.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = pillRadius
        setColor(Color.parseColor(pillBg))
        setStroke(strokePx, pillStroke)
    }
    binding.tvStudioHint.setTextColor(Color.parseColor(accentColor))
    binding.tvStudioHint.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = pillRadius
        setColor(Color.parseColor(pillBg))
        setStroke(strokePx, Color.parseColor(if (dark) "#26464A" else "#F2C5BC"))
    }
    binding.tvPrimaryDisplay.setTextColor(Color.parseColor(primaryText))
    binding.tvPrimaryDisplay.setCursorColor(Color.parseColor(accentColor))
    binding.tvPrimaryDisplay.setSyntaxTheme(Color.parseColor(accentColor), dark)
    binding.tvSecondaryDisplay.setTextColor(Color.parseColor(secondaryText))
    binding.tvMrClusterTitle.setTextColor(Color.parseColor(secondaryText))
    binding.tvMrValue.setTextColor(Color.parseColor(secondaryText))
    binding.btnMrClear.isDarkThemeMode = dark

    // Two-pane shells put the keypad on the right, so the rounded edge moves to
    // its left side (phone portrait keeps the bottom-sheet look).
    val sideSheet = resources.getBoolean(R.bool.two_pane_shell)
    val topRadius = 28f * resources.displayMetrics.density
    binding.keypadSheet.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        // GradientDrawable order: top-left, top-right, bottom-right, bottom-left.
        cornerRadii = if (sideSheet) {
            floatArrayOf(topRadius, topRadius, 0f, 0f, 0f, 0f, topRadius, topRadius)
        } else {
            floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f)
        }
        val baseSheet = Color.parseColor(sheetBg)
        if (atmosphereEnabled) {
            setColor(Color.argb(
                if (dark) 148 else 142,
                Color.red(baseSheet),
                Color.green(baseSheet),
                Color.blue(baseSheet)
            ))
            setStroke(strokePx, Color.parseColor(if (dark) "#28FFFFFF" else "#96FFFFFF"))
        } else {
            setColor(baseSheet)
        }
    }

    updateTabIndicators()

    for (pos in 0 until 7) {
        when (val frag = fragmentAt(pos)) {
            is KeyGridFragment -> frag.applyTheme(dark)
            is HistoryFragment -> frag.onThemeChanged(dark)
            is FunctionCatalogFragment -> frag.onThemeChanged(dark)
            is CurrencyFragment -> frag.applyTheme(dark)
            else -> {}
        }
    }
    workspaceFragment?.applyTheme(dark)
}

internal fun MainActivity.updateTabIndicators(
    animate: Boolean = false,
    prevIndex: Int = selectedTabIndex,
    distance: Int = 1
) {
    val accentColor = if (isDarkMode) "#26B8C4" else "#E0867A"
    val inactiveIconColor = if (isDarkMode) "#D6E2EC" else "#33424E"
    val accentInt = Color.parseColor(accentColor)
    val inactiveInt = Color.parseColor(inactiveIconColor)
    val tabs = listOf(
        binding.tabHistory, binding.tabBasic, binding.tabExtended,
        binding.tabTrig, binding.tabFx, binding.tabCurrency, binding.tabCatalog
    )
    val tabIcons = listOf(
        binding.ivTabHistory, binding.ivTabBasic,
        binding.ivTabExtended, binding.ivTabTrig, binding.ivTabFx, binding.ivTabCurrency, binding.ivTabCatalog
    )
    val indicators = listOf(
        binding.indTabHistory, binding.indTabBasic,
        binding.indTabExtended, binding.indTabTrig, binding.indTabFx, binding.indTabCurrency, binding.indTabCatalog
    )
    val density = resources.displayMetrics.density

    if (animate && prevIndex != selectedTabIndex && prevIndex in tabs.indices && selectedTabIndex in tabs.indices) {
        val fromTab = tabs[prevIndex]
        val toTab = tabs[selectedTabIndex]
        val fromIcon = tabIcons[prevIndex]
        val toIcon = tabIcons[selectedTabIndex]
        // Reset all non-participating icons cleanly
        tabIcons.forEachIndexed { idx, icon ->
            if (idx != prevIndex && idx != selectedTabIndex) {
                icon.setColorFilter(inactiveInt)
                icon.alpha = 0.55f
            }
        }
        val fromCx = fromTab.left + fromTab.width / 2f
        val toCx = toTab.left + toTab.width / 2f
        val cy = toTab.height / 2f
        val evaluator = ArgbEvaluator()
        if (fromTab.width > 0 && toTab.width > 0) {
            binding.tabWaterDrop.launchDrop(fromCx, toCx, cy, accentInt) { f ->
                // Drain accent color out of previous icon as the droplet departs (0..0.45)
                val outFrac = (f / 0.45f).coerceIn(0f, 1f)
                fromIcon.setColorFilter(evaluator.evaluate(outFrac, accentInt, inactiveInt) as Int)
                fromIcon.alpha = 1f - 0.45f * outFrac
                // Pour accent color into target icon as the droplet arrives (0.45..1.0)
                val inFrac = ((f - 0.45f) / 0.55f).coerceIn(0f, 1f)
                toIcon.setColorFilter(evaluator.evaluate(inFrac, inactiveInt, accentInt) as Int)
                toIcon.alpha = 0.55f + 0.45f * inFrac
            }
        } else {
            fromIcon.setColorFilter(inactiveInt); fromIcon.alpha = 0.55f
            toIcon.setColorFilter(accentInt); toIcon.alpha = 1f
        }
    } else {
        tabIcons.forEachIndexed { idx, icon ->
            val isActive = (idx == selectedTabIndex)
            icon.setColorFilter(if (isActive) accentInt else inactiveInt)
            icon.alpha = if (isActive) 1f else 0.55f
        }
        binding.tabBarRow.post {
            val activeTab = tabs.getOrNull(selectedTabIndex) ?: return@post
            if (activeTab.width > 0) {
                binding.tabWaterDrop.snapTo(
                    activeTab.left + activeTab.width / 2f,
                    activeTab.height / 2f,
                    accentInt
                )
            }
        }
    }

    // Legacy per-tab bars stay hidden; the shared slidingTabIndicator pill glides smoothly
    // with ViewPager2.onPageScrolled().
    indicators.forEach { view ->
        view.visibility = View.INVISIBLE
        view.translationX = 0f
        view.scaleX = 1f
    }
    binding.slidingTabIndicator.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 2f * density
        setColor(Color.parseColor(accentColor))
    }
    if (!animate) {
        binding.tabBarRow.post { updateSlidingTabIndicator(selectedTabIndex, 0f) }
    }
}

internal fun MainActivity.applyThemeIconScales(dark: Boolean, animate: Boolean) {
    val activeScale = 1.3f; val inactiveScale = 0.7f
    val sunTarget = if (dark) inactiveScale else activeScale
    val moonTarget = if (dark) activeScale else inactiveScale
    val sunAlpha = if (dark) 0.55f else 1f
    val moonAlpha = if (dark) 1f else 0.55f
    if (animate) {
        binding.ivSun.animate().scaleX(sunTarget).scaleY(sunTarget).alpha(sunAlpha)
            .setDuration(320L).setInterpolator(OvershootInterpolator(1.5f)).start()
        binding.ivMoon.animate().scaleX(moonTarget).scaleY(moonTarget).alpha(moonAlpha)
            .setDuration(320L).setInterpolator(OvershootInterpolator(1.5f)).start()
    } else {
        binding.ivSun.scaleX = sunTarget; binding.ivSun.scaleY = sunTarget; binding.ivSun.alpha = sunAlpha
        binding.ivMoon.scaleX = moonTarget; binding.ivMoon.scaleY = moonTarget; binding.ivMoon.alpha = moonAlpha
    }
}

internal fun MainActivity.animateMrClusterPhysics(show: Boolean) {
    mrSlideAnimators.forEach { it.cancel() }; mrSlideAnimators.clear()
    val cluster = binding.mrDisplayCluster
    val density = resources.displayMetrics.density
    val baseWidth = if (cluster.width > 0) cluster.width.toFloat() else 140f * density
    val distance = baseWidth + 48f * density
    if (cluster.width > 0) {
        cluster.pivotX = cluster.width.toFloat()
        cluster.pivotY = cluster.height / 2f
    }
    if (show) {
        cluster.visibility = View.VISIBLE
        cluster.translationX = distance; cluster.alpha = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L; interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = decay * Math.sin(t * 22.0)
                val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                cluster.translationX = distance * springFactor
                cluster.scaleX = (1.0 + 0.06 * pulse).toFloat()
                cluster.scaleY = (1.0 + 0.06 * pulse).toFloat()
                cluster.rotation = (3.5 * decay * Math.sin(t * 22.0 + 0.6)).toFloat()
                cluster.alpha = (f / 0.22f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    cluster.translationX = 0f; cluster.alpha = 1f
                    cluster.scaleX = 1f; cluster.scaleY = 1f; cluster.rotation = 0f
                }
            })
            start()
            mrSlideAnimators.add(this)
        }
    } else {
        val startTx = cluster.translationX
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L; interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = decay * Math.sin(t * 22.0)
                val springFactor = (1.0 - decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                cluster.translationX = startTx + (distance - startTx) * springFactor
                cluster.scaleX = (1.0 - 0.06 * pulse).toFloat()
                cluster.scaleY = (1.0 - 0.06 * pulse).toFloat()
                cluster.rotation = (-3.5 * decay * Math.sin(t * 22.0 + 0.6)).toFloat()
                cluster.alpha = ((1f - f) / 0.65f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    cluster.visibility = View.INVISIBLE
                    cluster.translationX = 0f; cluster.alpha = 1f
                    cluster.scaleX = 1f; cluster.scaleY = 1f; cluster.rotation = 0f
                }
            })
            start()
            mrSlideAnimators.add(this)
        }
    }
}

internal fun MainActivity.wobbleRound(cx: Float, cy: Float, maxRadius: Float, revealDurationMs: Long, inward: Boolean = false) {
    wobbleAnimators.forEach { it.cancel() }; wobbleAnimators.clear()
    val speed = maxRadius / revealDurationMs
    val density = resources.displayMetrics.density
    val targets = buildList<Triple<View, Float, Float>> {
        add(Triple(binding.tvPrimaryDisplay, 0f, 1f))
        add(Triple(binding.tvSecondaryDisplay, 0f, 1f))
        add(Triple(binding.tvAngleMode, 0f, 1f))
        add(Triple(binding.mrToggleRow, 0f, 1f))
        if (binding.cbMrToggle.isChecked) add(Triple(binding.mrDisplayCluster, 0f, 1f))
        listOf(binding.tabHistory, binding.tabBasic, binding.tabExtended,
               binding.tabTrig, binding.tabFx, binding.tabCatalog, binding.tabCurrency).forEach { add(Triple(it, 5f, 1.9f)) }
    }

    targets.forEach { (view, rotBase, ampMul) ->
        if (view.visibility != View.VISIBLE || view.width == 0 || view.height == 0) return@forEach
        val loc = IntArray(2); view.getLocationInWindow(loc)
        val vx = loc[0] + view.width / 2f; val vy = loc[1] + view.height / 2f
        val dx = vx - cx; val dy = vy - cy
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val proximity = 1f - (dist / maxRadius).coerceIn(0f, 1f)
        val bump = (0.015f + 0.035f * proximity) * ampMul
        val rotAmp = rotBase * proximity
        val delay = if (inward) {
            ((maxRadius - dist) / speed).toLong().coerceIn(0, revealDurationMs - 40)
        } else { (dist / speed).toLong().coerceAtMost(revealDurationMs - 40) }
        val invLen = if (dist > 0.5f) 1f / dist else 0f
        val pushX = dx * invLen; val pushY = dy * invLen
        val pushDist = 7f * density * (0.5f + proximity) * ampMul

        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay; duration = 480L; interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float; val t = f * 0.48
                val decay = Math.exp(-7.5 * t); val pulse = decay * Math.sin(t * 22.0)
                view.scaleX = (1.0 + bump * pulse).toFloat()
                view.scaleY = (1.0 + bump * pulse).toFloat()
                view.translationX = (pushDist * pulse).toFloat() * pushX
                view.translationY = (pushDist * pulse).toFloat() * pushY
                if (rotAmp > 0f) view.rotation = (rotAmp * decay * Math.sin(t * 22.0 + 0.6)).toFloat()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.scaleX = 1f; view.scaleY = 1f
                    view.translationX = 0f; view.translationY = 0f
                    if (rotAmp > 0f) view.rotation = 0f
                }
            })
            start(); wobbleAnimators.add(this)
        }
    }

    if (!inward) {
        for (pos in 0 until 7) {
            val frag = fragmentAt(pos) ?: continue
            when (frag) {
                is KeyGridFragment -> frag.wobbleRound(cx, cy, maxRadius, revealDurationMs)
                is HistoryFragment -> frag.wobbleRound(cx, cy, maxRadius, revealDurationMs)
                is FunctionCatalogFragment -> frag.wobbleRound(cx, cy, maxRadius, revealDurationMs)
                is CurrencyFragment -> frag.wobbleRound(cx, cy, maxRadius, revealDurationMs)
                else -> {}
            }
        }
    }
}

internal fun MainActivity.spawnRippleRing(cx: Int, cy: Int, maxRadius: Float, delayMs: Long,
                             ringAlpha: Float, ringDuration: Long, inward: Boolean = false) {
    if (binding.rootFrame.width == 0) return
    val density = resources.displayMetrics.density
    val accent = if (isDarkMode) "#13959B" else "#F18977"
    val base = (36f * density).toInt()
    val ring = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke((2f*density).toInt(), Color.parseColor(accent)) }
        alpha = 0f
    }
    binding.rootFrame.addView(ring, FrameLayout.LayoutParams(base, base).apply { leftMargin = cx - base/2; topMargin = cy - base/2 })
    ValueAnimator.ofFloat(0f, 1f).apply {
        startDelay = delayMs; duration = ringDuration; interpolator = DecelerateInterpolator()
        addUpdateListener { anim ->
            val f = anim.animatedValue as Float
            val scale = if (inward) 1f + (1f-f) * (maxRadius*2f/base) else 1f + f*(maxRadius*2f/base)
            ring.scaleX = scale; ring.scaleY = scale; ring.alpha = (1f-f)*ringAlpha
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) { (ring.parent as? FrameLayout)?.removeView(ring) }
        })
        start()
    }
}

internal fun MainActivity.toggleThemeWithCircularReveal() {
    // A tap that lands while the previous reveal is still playing (or while its
    // ripple rings are fading) is ignored rather than queued. Two reveals in
    // flight capture the container into two bitmaps and remove them out of
    // order, which produced a visible flash of the old palette.
    if (themeRevealInFlight) return
    val root = binding.rootFrame; val w = root.width; val h = root.height
    if (w == 0 || h == 0) { isDarkMode = !isDarkMode; persistTheme(); applyThemeColors(isDarkMode); applyThemeIconScales(isDarkMode, false); return }
    themeRevealInFlight = true
    val activeContainer: View = if (currentWorkspacePage == 1) binding.mathWorkspaceContainer else binding.calculatorContainer
    // Capture the full opaque rootFrame (background + atmosphere + UI) so old-theme
    // elements never bleed through a transparent container during the circular reveal.
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).let { root.draw(it) }
    val overlay = ImageView(this).apply { setImageBitmap(bitmap); layoutParams = FrameLayout.LayoutParams(w, h) }
    val insertIdx = root.indexOfChild(activeContainer).coerceAtLeast(0)
    root.addView(overlay, insertIdx)

    isDarkMode = !isDarkMode; persistTheme(); applyThemeColors(isDarkMode); applyThemeIconScales(isDarkMode, true)

    val atmosphereOn = prefs.getBoolean("atmosphere_enabled", true)
    val newDisplayBg = Color.parseColor(if (isDarkMode) "#1A2026" else "#F2F6FA")
    if (activeContainer === binding.calculatorContainer && atmosphereOn) {
        // Keep activeContainer opaque for the 380ms circular reveal, then restore transparency
        // and smoothly fade the new theme's live atmosphere in once the old snapshot is gone.
        activeContainer.setBackgroundColor(newDisplayBg)
        binding.winterFrostView.alpha = 0f
    }

    val revealIcon = if (isDarkMode) binding.ivMoon else binding.ivSun
    val iconLoc = IntArray(2); revealIcon.getLocationInWindow(iconLoc)
    val cx = iconLoc[0] + revealIcon.width/2; val cy = iconLoc[1] + revealIcon.height/2
    val maxRadius = hypot(w.toDouble(), h.toDouble()).toFloat()
    val unlockDelayMs = 620L

    fun finishRevealCleanup() {
        root.removeView(overlay)
        if (!bitmap.isRecycled) bitmap.recycle()
        if (activeContainer === binding.calculatorContainer && prefs.getBoolean("atmosphere_enabled", true)) {
            activeContainer.setBackgroundColor(Color.TRANSPARENT)
            binding.winterFrostView.animate().alpha(1f).setDuration(220L).start()
        } else {
            binding.winterFrostView.alpha = 1f
        }
    }

    runCatching {
        ViewAnimationUtils.createCircularReveal(activeContainer, cx, cy, 0f, maxRadius).apply {
            duration = 380L; interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finishRevealCleanup()
                    root.postDelayed({ themeRevealInFlight = false }, unlockDelayMs)
                }
            }); start()
        }
    }.onFailure {
        finishRevealCleanup()
        themeRevealInFlight = false
    }
    spawnRippleRing(cx, cy, maxRadius, 60L, 0.35f, 760L)
    spawnRippleRing(cx, cy, maxRadius, 240L, 0.35f, 760L)
    if (currentWorkspacePage == 1) {
        workspaceFragment?.wobbleRound(cx.toFloat(), cy.toFloat(), maxRadius, 380L)
    } else {
        wobbleRound(cx.toFloat(), cy.toFloat(), maxRadius, 380L)
    }
}

internal fun MainActivity.persistTheme() { prefs.edit().putBoolean("dark_mode", isDarkMode).apply() }

/**
 * Transitions from the light-themed splash screen (App Icon + "MEP Calc" Title + Circle Loading Bar)
 * into the main calculator once stdlib + freeform editor setup is finished.
 */
internal fun MainActivity.playLaunchSplashReveal() {
    applyThemeColors(isDarkMode)
    binding.calculatorContainer.visibility = View.VISIBLE

    val rcx = binding.calculatorContainer.width / 2
    val rcy = binding.calculatorContainer.height / 2
    val maxR = hypot(rcx.toDouble(), rcy.toDouble()).toFloat()

    // Fade out the splash screen while revealing the ready calculator underneath
    binding.splashCircle.animate()
        .alpha(0f)
        .setDuration(220L)
        .setInterpolator(DecelerateInterpolator())
        .withEndAction {
            binding.splashCircle.visibility = View.GONE
            binding.splashCircle.alpha = 1f
        }
        .start()

    if (binding.calculatorContainer.isAttachedToWindow && maxR > 0f) {
        runCatching {
            ViewAnimationUtils.createCircularReveal(
                binding.calculatorContainer,
                rcx,
                rcy,
                38f * resources.displayMetrics.density,
                maxR
            ).apply {
                duration = 320L
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
        spawnRippleRing(rcx, rcy, maxR, 40L, 0.35f, 700L)
        spawnRippleRing(rcx, rcy, maxR, 190L, 0.35f, 700L)
        wobbleRound(rcx.toFloat(), rcy.toFloat(), maxR, 320L)
    }
}

internal fun MainActivity.playExitSplashCollapse() {
    if (isExitingApp) return
    isExitingApp = true
    binding.splashCircle.visibility = View.GONE
    val cx = binding.calculatorContainer.width / 2
    val cy = binding.calculatorContainer.height / 2
    val maxRadius = hypot(cx.toDouble(), cy.toDouble()).toFloat()
    spawnRippleRing(cx, cy, maxRadius, 0L, 0.24f, 280L, inward = true)
    spawnRippleRing(cx, cy, maxRadius, 80L, 0.18f, 220L, inward = true)
    ViewAnimationUtils.createCircularReveal(binding.calculatorContainer, cx, cy, maxRadius, 0f).apply {
        duration = 280L
        interpolator = AccelerateDecelerateInterpolator()
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                binding.calculatorContainer.visibility = View.INVISIBLE
                binding.splashCircle.visibility = View.GONE
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
                }
            }
        })
        start()
    }
    wobbleRound(cx.toFloat(), cy.toFloat(), maxRadius, 280L, inward = true)
}


fun MainActivity.showButtonPopup(anchor: View, text: String) {
    keyPopupAnimator?.cancel(); keyPopupAnimator = null
    Frost.clearLiveBlur(binding.calculatorContainer)
    keyPopupOverlay?.let { (it.parent as? FrameLayout)?.removeView(it) }; keyPopupOverlay = null
    val root = binding.rootFrame; val density = resources.displayMetrics.density
    val popupBg = if (isDarkMode) "#222528" else "#FFFFFF"
    val popupText = if (isDarkMode) "#E6EBF0" else "#2A2A2A"
    val strokeCol = if (isDarkMode) "#13959B" else "#E58A7B"
    val formattedText = SpannableString(text).apply {
        val dashIdx = text.indexOf(" — ")
        if (dashIdx > 0) {
            setSpan(StyleSpan(Typeface.BOLD), 0, dashIdx, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val bubble = TextView(this).apply {
        this.text = formattedText; textSize = 13f; setTextColor(Color.parseColor(popupText))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.parseColor(popupBg))
            setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor(strokeCol))
        }
        elevation = 12f * density
        setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
        isClickable = true; isFocusable = true; setOnClickListener { }
        visibility = View.INVISIBLE
    }
    val overlay = FrameLayout(this).apply {
        elevation = 48f * density
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { dismissButtonPopup() }
    }
    val useLiveBlur = Frost.isLiveBlurSupported()
    if (!useLiveBlur) {
        val frostBmp = Frost.frozenBackdrop(root, downscale = 6, radius = 6)
        if (frostBmp != null) {
            overlay.addView(ImageView(this).apply {
                setImageBitmap(frostBmp)
                scaleType = ImageView.ScaleType.FIT_XY
                alpha = 0f
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }
    overlay.addView(bubble, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    root.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    keyPopupOverlay = overlay

    fun positionAndAnimateBubble() {
        if (keyPopupOverlay !== overlay) return
        val rootW = if (root.width > 0) root.width else resources.displayMetrics.widthPixels
        val rootH = if (root.height > 0) root.height else resources.displayMetrics.heightPixels
        val rootLoc = IntArray(2); root.getLocationInWindow(rootLoc)
        val anchorLoc = IntArray(2); anchor.getLocationInWindow(anchorLoc)
        val layerPad = (12 * density).toInt()
        val maxW = (rootW - 2 * layerPad).coerceAtLeast((160 * density).toInt())
        val maxH = (rootH - 2 * layerPad).coerceAtLeast((120 * density).toInt())

        // Always measure explicitly with AT_MOST so bw and bh are never 0 even before first layout pass
        bubble.measure(
            View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST)
        )
        val bw = bubble.measuredWidth.coerceIn((80 * density).toInt(), maxW)
        val bh = bubble.measuredHeight.coerceIn((36 * density).toInt(), maxH)

        val anchorCx = anchorLoc[0] + anchor.width / 2 - rootLoc[0]
        val anchorTop = anchorLoc[1] - rootLoc[1]
        val anchorBottom = anchorTop + anchor.height
        val showAbove = anchorTop - bh - layerPad >= layerPad
        val rawY = if (showAbove) anchorTop - bh - layerPad else anchorBottom + layerPad
        val maxTop = (rootH - bh - layerPad).coerceAtLeast(layerPad)
        val y = rawY.coerceIn(layerPad, maxTop)
        val maxLeft = (rootW - bw - layerPad).coerceAtLeast(layerPad)
        val x = (anchorCx - bw / 2).coerceIn(layerPad, maxLeft)

        (bubble.layoutParams as FrameLayout.LayoutParams).apply {
            width = bw
            leftMargin = x
            topMargin = y
        }
        bubble.requestLayout()
        bubble.visibility = View.VISIBLE
        // Anchor-pivoted spring bloom: pivot locks onto the held button's horizontal center
        // so the tooltip expands directly out of the pressed key.
        val minPivot = (14f * density).coerceAtMost(bw / 2f)
        bubble.pivotX = (anchorCx - x).toFloat().coerceIn(minPivot, (bw - minPivot).coerceAtLeast(minPivot))
        bubble.pivotY = if (showAbove) bh.toFloat() else 0f
        val startLift = if (showAbove) 14f * density else -14f * density
        bubble.translationY = startLift
        bubble.scaleX = 0.84f
        bubble.scaleY = 0.84f
        bubble.alpha = 0f
        val frostChild = overlay.getChildAt(0).takeIf { it !== bubble }
        keyPopupAnimator?.cancel()
        keyPopupAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L; interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val step = (1.0 - decay * (Math.cos(22.0 * t) + (7.5 / 22.0) * Math.sin(22.0 * t))).toFloat()
                val s = 0.84f + 0.16f * step
                bubble.scaleX = s; bubble.scaleY = s
                bubble.alpha = (f / 0.24f).coerceIn(0f, 1f)
                bubble.translationY = startLift * (1f - step)
                val rawBlur = (f / 0.72f).coerceIn(0f, 1f)
                val blurFrac = 1f - (1f - rawBlur) * (1f - rawBlur)
                if (useLiveBlur) {
                    Frost.setLiveBlurRadius(binding.calculatorContainer, 10f * density * blurFrac)
                } else {
                    frostChild?.alpha = 0.92f * blurFrac
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === keyPopupAnimator) keyPopupAnimator = null
                    if (keyPopupOverlay !== overlay) return
                    bubble.scaleX = 1f; bubble.scaleY = 1f
                    bubble.alpha = 1f; bubble.translationY = 0f
                }
            })
            start()
        }
    }

    if (root.width > 0 && anchor.width > 0) {
        positionAndAnimateBubble()
    } else {
        overlay.post { positionAndAnimateBubble() }
    }
}

fun MainActivity.dismissButtonPopup() {
    keyPopupAnimator?.cancel()
    keyPopupAnimator = null
    val density = resources.displayMetrics.density
    val useLiveBlur = Frost.isLiveBlurSupported()
    keyPopupOverlay?.let { overlay ->
        keyPopupOverlay = null
        val bubble = overlay.getChildAt(overlay.childCount - 1)
        if (useLiveBlur) {
            keyPopupAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 170L
                interpolator = AccelerateInterpolator(0.8f)
                addUpdateListener { a ->
                    val frac = a.animatedValue as Float
                    Frost.setLiveBlurRadius(binding.calculatorContainer, 10f * density * frac)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animation === keyPopupAnimator) keyPopupAnimator = null
                        Frost.clearLiveBlur(binding.calculatorContainer)
                    }
                })
                start()
            }
        } else if (overlay.childCount > 1) {
            overlay.getChildAt(0).animate().alpha(0f).setDuration(170L).start()
        }
        if (bubble != null) bubble.animate().scaleX(0.76f).scaleY(0.76f).alpha(0f)
            .setDuration(170L).setInterpolator(AccelerateInterpolator(0.8f))
            .withEndAction { (overlay.parent as? FrameLayout)?.removeView(overlay) }.start()
        else (overlay.parent as? FrameLayout)?.removeView(overlay)
    } ?: run {
        if (useLiveBlur) Frost.clearLiveBlur(binding.calculatorContainer)
    }
}

internal fun MainActivity.bindHoldPopup(view: View, text: String) {
    var isHoldActive = false
    view.isLongClickable = true
    view.setOnLongClickListener {
        isHoldActive = true
        view.parent?.requestDisallowInterceptTouchEvent(true)
        showButtonPopup(view, text)
        true
    }
    view.setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isHoldActive = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isHoldActive || keyPopupOverlay != null) {
                    isHoldActive = false
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    dismissButtonPopup()
                }
            }
        }
        false
    }
}

internal fun MainActivity.tabDescriptionFor(name: String): String = when (name) {
    "History" -> "History — your last 15 calculations, newest first. Tap an entry to place its result onto the " +
        "current keypad input; hold 'Clear History' to wipe the whole list with a slide-out animation."
    "Basic keypad" -> "Basic keypad — the everyday grid: digits, decimal point, AC / ⌫, M+ / M− and the four " +
        "core operations (×  ÷  +  −). Hold any key for a usage hint."
    "Extended keypad" -> "Extended keypad — parentheses, %, powers, √, ⁿ√ (nth root), factorial (!), and " +
        "scientific-notation EE. Hold a key for examples of how it enters the expression."
    "Trig" -> "Trig keypad — sin / cos / tan with their inverses and reciprocals, the hyperbolic family, and the " +
        "constants π and e. Angles follow the deg/rad mode shown under the display."
    "Fx" -> "Fx keypad — general functions: abs, log / log₂, powers (x², x³, xʸ, 10ˣ, eˣ), roots (cbrt), " +
        "combinatorics (nPr, nCr), gcd / lcm, round / ceil / floor, rand, the parameter separator comma (,), and Ans recall."
    "Catalog" -> "Functions Catalog (stdlib + patches + project1) — live-synced list of all functions, custom/overloaded operators, " +
        "and constants from stdlib, global .math patches, and project1. Tap any item to insert it into the expression; hold any item to view its frosted popup info window."
    "Currency" -> "Currency Converter (From → To) — converts between 55+ global currencies using the C11 Math Engine " +
        "and live/cached exchange rates. Tap From or To to search currencies, use Insert_fx to drop an " +
        "inflation-adjusted convert_fx(...) call at the cursor, or tap = to evaluate and record to History."
    else -> "$name — open this tab"
}

fun MainActivity.keyDescriptionFor(label: String): String = when (label) {
    "AC" -> "AC — All Clear: wipes the whole pending expression, the current operand and resets the display to 0.0. Memory (M) is NOT touched."
    "⌫" -> "⌫ — Backspace: deletes the last typed character of the current operand; if the operand is empty it trims the trailing token of the expression."
    "M+" -> "M+ — adds the value currently on the display to the memory slot. The MR value under the display updates immediately."
    "M-" -> "M− — subtracts the value currently on the display from the memory slot. Useful for running totals without a paper trail."
    "=" -> "= — evaluates the full expression with the native Math-Engine and records 'expr = result' into History. The expression stays on the display; the answer appears on the line below and is reused by Ans."
    "Ans" -> "Ans — places the last computed answer into the expression at the cursor; chains like Ans+1 and Ans×2 work."
    "x" -> "× — multiplication"
    "÷" -> "÷ — division (0 ÷ anything stays 0; nonzero ÷ 0 reports a division error)"
    "+" -> "+ — addition"
    "-" -> "− — subtraction; also works as a negative sign when it is the first token, e.g. −5 + 3"
    "%" -> "% — percentage: 200 + 10% = 220 · 200 × 10% = 20 · 10% = 0.1"
    "^" -> "^ — power operator: enter the base, tap ^, then the exponent — 2 ^ 10 = 1024. Non-integer exponents use the engine's fp math."
    "EE" -> "EE — scientific-notation exponent: 3 EE 8 enters 3×10⁸. Use ± keys to sign the exponent."
    "π" -> "π — pi (3.14159…): taps insert the constant directly; π/2, 2π r, sin(π) are all valid expressions."
    "e" -> "e — Euler's number (2.71828…): e^x via xʸ, or use the dedicated eˣ key on the fx grid."
    "√" -> "√ — square root: √(x). Entering a number first auto-multiplies (√(9…) becomes √(9×…) — use parentheses for multi-term radicands."
    "ⁿ√" -> "ⁿ√ — nth root: ⁿ√(x, n) or type n then tap ⁿ√ — e.g. ⁿ√(27, 3) = 3 (cube root). n may be fractional for exotic roots."
    "!" -> "! — factorial: appends ! to the value on the display — 5! = 120. Non-integers fall back to the engine's gamma-based factorial."
    "1/x" -> "1/x — reciprocal: turns the current operand into its multiplicative inverse; 0 is rejected with a division error."
    "x²" -> "x² — squares the current operand: 1.5 x² = 2.25. Applied after a ')' it squares the parenthesised term."
    "x³" -> "x³ — cubes the current operand: 4 x³ = 64."
    "xʸ" -> "xʸ — exponentiate: type the base, tap xʸ, then type the exponent and press = — 2 xʸ 0.5 = √2."
    "10ˣ" -> "10ˣ — power of ten: inserts 10^( so you complete the exponent — 10^(3) = 1000. Handy with EE-style magnitudes."
    "eˣ" -> "eˣ — natural exponential: inserts e^( — e^(1) ≈ 2.71828. Pairs with ln for shift/undo style math."
    "ln" -> "ln — natural logarithm, base e — ln(e) = 1, ln(e²) = 2. Input ≤ 0 reports a domain error."
    "log" -> "log — logarithm, base 10 — log(1000) = 3. Input ≤ 0 reports a domain error."
    "log₂" -> "log₂ — logarithm, base 2 — log₂(256) = 8. Bit-count style estimates, input ≤ 0 is a domain error."
    "round" -> "round(x) — rounds to the nearest integer, ties upward: round(2.5) = 3, round(−2.5) = −2 (banker's rounding is NOT applied)."
    "gcd" -> "gcd(a, b) — greatest common divisor of two integers: gcd(48, 18) = 6. Negative inputs use absolute value."
    "lcm" -> "lcm(a, b) — least common multiple: lcm(4, 6) = 12."
    "cbrt" -> "cbrt(x) — real cube root: cbrt(27) = 3 and cbrt(−27) = −3 (sign-preserving, unlike fractional powers)."
    "nPr" -> "nPr(n, r) — permutations: ORDER matters — nPr(5, 2) = 20. r > n reports a combinatorics error."
    "nCr" -> "nCr(n, r) — combinations: ORDER does not matter — nCr(5, 2) = 10 (binomial coefficient)."
    "ceil" -> "ceil(x) — rounds up: ceil(2.001) = 3, ceil(−2.1) = −2."
    "floor" -> "floor(x) — rounds down: floor(2.999) = 2, floor(−2.001) = −3."
    "rand" -> "rand() — a fresh uniform random number in [0, 1) each time it is evaluated."
    "," -> ", — parameter separator for multi-argument functions such as gcd(a, b), lcm(a, b), nPr(n, r), nCr(n, r), and ⁿ√(x, n)."
    "0", "1", "2", "3", "4", "5", "6", "7", "8", "9" -> "$label — digit for the Functions-tab quick pad; opens directly into an operand " +
        "(tap a function row first to start its argument list)"
    "." -> ". — decimal point"
    "(" -> "( — opening parenthesis; also starts a function's argument list, e.g. log(100)"
    ")" -> ") — closing parenthesis (or comma in 2-arg functions)"
    "( )" -> "( ) — smart bracket: opens a new parenthesis after an operator/comma or at the start; " +
        "closes the innermost open one right after a value or closing bracket"
    "sin" -> "sin — sine of the angle in the active deg/rad mode"
    "cos" -> "cos — cosine of the angle in the active deg/rad mode"
    "tan" -> "tan — tangent; ±90°/±π/2 reports a tangent asymptote instead of a huge number"
    "sec" -> "sec — secant = 1/cos(x); undefined where cos(x) = 0"
    "cosec" -> "cosec — cosecant = 1/sin(x); undefined where sin(x) = 0"
    "cot" -> "cot — cotangent = 1/tan(x); undefined at multiples of π"
    "asin" -> "sin⁻¹ — inverse sine (arcsine): domain [−1, 1], result in deg/rad mode. asin(0.5) = 30° in degrees"
    "acos" -> "cos⁻¹ — inverse cosine (arccosine): domain [−1, 1], result in deg/rad mode. acos(0.5) = 60° in degrees"
    "atan" -> "tan⁻¹ — inverse tangent (arctangent): accepts any real, result in deg/rad mode"
    "asec" -> "sec⁻¹ — inverse secant: domain |x| ≥ 1, result in deg/rad mode"
    "acosec" -> "csc⁻¹ — inverse cosecant: domain |x| ≥ 1, result in deg/rad mode"
    "acot" -> "cot⁻¹ — inverse cotangent: accepts any real, result in deg/rad mode"
    "sinh" -> "sinh — hyperbolic sine: (eˣ − e^(−x))/2"
    "cosh" -> "cosh — hyperbolic cosine: (eˣ + e^(−x))/2, always ≥ 1"
    "tanh" -> "tanh — hyperbolic tangent: asymptotically approaches ±1"
    else -> "$label"
}
/**
 * Subtle radial accent wash drawn behind the calculator's primary display so
 * the upper display pane has layered ambient depth without reducing contrast.
 */
private class DisplayAmbientWashDrawable(
    private val accentColor: Int,
    private val isDark: Boolean
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) {
            paint.shader = null
            return
        }
        val cx = w * 0.80f
        val cy = h * 0.46f
        val radius = maxOf(w, h) * 0.68f
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        val coreAlpha = if (isDark) 22 else 20
        val midAlpha = if (isDark) 9 else 8
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(
                Color.argb(coreAlpha, r, g, b),
                Color.argb(midAlpha, r, g, b),
                Color.argb(0, r, g, b)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (paint.shader != null) {
            canvas.drawRect(bounds, paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
