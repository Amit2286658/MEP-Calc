package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.view.HapticFeedbackConstants
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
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
import android.view.WindowManager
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
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.CompoundButtonCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.amitutilitysoft.mepcalc.databinding.ActivityMainBinding
import kotlin.math.hypot

class MainActivity : AppCompatActivity() {

    internal lateinit var binding: ActivityMainBinding
    internal val prefs by lazy { getSharedPreferences("ecalc_prefs", MODE_PRIVATE) }
    var isDarkMode: Boolean = false
    internal var selectedTabIndex: Int = 1 // Default to Basic keypad
    var isDegreeMode: Boolean = true
    internal var currentWorkspacePage: Int = 0 // 0 = Calculator, 1 = .math Studio
    internal var currentToast: Toast? = null
    internal var patchToast: Toast? = null
    internal var launchRevealStarted: Boolean = false
    internal var splashUiSetupDone: Boolean = false
    internal var splashStdlibSetupDone: Boolean = false
    internal var isExitingApp: Boolean = false

    internal var expressionText: String = ""
    internal var currentSecondaryFormula: String = "0.0"
    internal var lastAnswer: String = "0.0"
    /** Expression that produced [lastAnswer]; used to keep M+/M− meaningful after = keeps the input. */
    internal var lastEvaluatedExpression: String = ""
    /** Cursor position within expressionText (0..expressionText.length). 0 = before first char. */
    internal var cursorPos: Int = 0
    /** Simple one-slot memory: accumulates via M+/M−, cleared by MR button. */
    internal var memoryValue: Double = 0.0
    val calculationHistory = mutableListOf<String>()

    internal val wobbleAnimators = mutableListOf<ValueAnimator>()
    internal val displayPulseAnimators = mutableListOf<Pair<View, ValueAnimator>>()
    /** Animate the MR cluster sliding — same damped-spring pulse used everywhere
     *  else (e^-7.5 t · sin(22 t)) instead of DecelerateInterpolator / LinearInterpolator. */
    internal val mrSlideAnimators = mutableListOf<ValueAnimator>()
    internal val tabPhysicsAnimators = mutableListOf<ValueAnimator>()
    internal val pagerSpringAnimators = mutableListOf<ValueAnimator>()
    internal val workspaceSlideAnimators = mutableListOf<ValueAnimator>()
    internal var workspaceFragment: MathWorkspaceFragment? = null

    /** True while a light/dark circular reveal is playing. Taps received during
     *  the reveal are dropped instead of queued: overlapping reveals draw stale
     *  palette snapshots over each other and the last one wins arbitrarily. */
    internal var themeRevealInFlight: Boolean = false

    /** Distance-dependent tab physics tracking (1 = adjacent tab, 4 = farthest tab). */
    internal var lastTabDistance: Int = 1
    internal var lastTabDirection: Int = 1
    internal var pendingTabPhysicsPage: Int = -1
    internal var lastSlidingIndicatorX: Float = 0f
    internal var tabChangeFromUserSwipe: Boolean = false
    internal var isProgrammaticTabJump: Boolean = false
    /** -1 = swipe towards lower indices, +1 = towards higher, 0 = not resolved yet (per gesture). */
    internal var swipeTabDirection: Int = 0

    fun setCalculatorLiveBlur(radiusPx: Float) {
        Frost.setLiveBlurRadius(binding.calculatorContainer, radiusPx)
        Frost.setLiveBlurRadius(binding.winterFrostView, radiusPx)
    }

    fun clearCalculatorLiveBlur() {
        Frost.clearLiveBlur(binding.calculatorContainer)
        Frost.clearLiveBlur(binding.winterFrostView)
    }

    /** Blurred-background About info window overlay. */
    internal var aboutOverlay: FrameLayout? = null
    internal var aboutBlurredBitmap: Bitmap? = null

    internal var swipeStartX: Float = 0f
    internal var swipeStartY: Float = 0f
    internal var isWorkspaceSwiping: Boolean = false
    internal var swipeBlockedByChild: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Restore persisted in-app light/dark switcher preference (independent of the light startup theme)
        isDarkMode = prefs.getBoolean("dark_mode", isDarkMode)
        isDegreeMode = prefs.getBoolean("degree_mode", isDegreeMode)

        super.onCreate(savedInstanceState)

        // Draw edge-to-edge on EVERY API level, not just Android 15+.
        //
        // targetSdk 36 means Android 15/16 force edge-to-edge, and the layout is
        // built for exactly that: `displaySection` reserves its own 48dp top
        // padding to clear the status bar, and the keypad sheet paints behind the
        // navigation bar while padding its keys by `systemBars().bottom`.
        //
        // On API 26-34 the window is NOT edge-to-edge by default, so the system
        // already insets the content by the status bar height and that 48dp is
        // then added on top of it — a toolbar-sized empty band above the theme
        // switcher (72dp of clearance for a 24dp bar). Opting in makes pre-15
        // devices render exactly like Android 16 does today.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Draw across the display cutout on the short edges. Without this, the
        // default cutout mode letterboxes the window as soon as the display
        // rotates: a punch-hole phone (Pixel 6 Pro and most modern phones) shows
        // a ~41dp dead band down the whole cutout side in landscape. The content
        // is not pushed under the camera — the inset listener below pads
        // `rootFrame` by `displayCutout()` on those edges.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Forward children insets with ONLY the systemBars type zeroed, keeping ime()
        // and displayCutout() intact for the fragment-level keyboard/cutout handling.
        // Pad only the nav-bar edges (bottom + sides): the app intentionally draws
        // behind the status bar (its containers reserve their own 48dp header padding
        // and color the bar area), so padding the top here would double-compensate.
        val baseKeypadBottomPadPx = (10f * resources.displayMetrics.density).toInt()
        // In a two-pane shell (phone landscape, tablet any orientation) the display
        // pane runs the full height, so it also reaches the navigation bar — unlike
        // phone portrait, where the keypad sheet (which pads its own content) sits
        // below it. A bottom nav bar is the norm on tablets, and it used to cover
        // the Clear/MR/0.0 row. Capture the XML value once: the listener can fire
        // repeatedly and must not accumulate insets.
        val twoPaneLayout = resources.getBoolean(R.bool.two_pane_shell)
        val baseDisplayBottomPadPx = binding.displaySection.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootFrame) { v, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            // Cutout mode is SHORT_EDGES above, so in landscape the punch-hole
            // sits inside our window and has to be padded out by hand — take the
            // larger of the nav-bar and cutout inset per side.
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            // Pad only horizontal cutouts/bars on rootFrame so full-screen overlays
            // and circular reveals reach the bottom edge seamlessly.
            v.setPadding(
                maxOf(bars.left, cutout.left),
                0,
                maxOf(bars.right, cutout.right),
                0
            )

            // Extend keypadSheet's background (#333333 dark / #F3F3F3 light) behind the nav bar
            // while keeping the keys padded above 3-button and gesture navigation bars.
            binding.keypadSheet.setPadding(
                binding.keypadSheet.paddingLeft,
                binding.keypadSheet.paddingTop,
                binding.keypadSheet.paddingRight,
                baseKeypadBottomPadPx + bars.bottom
            )

            // Same clearance for the display pane, but only in the side-by-side
            // shell; in phone portrait the pane ends well above the navigation bar.
            if (twoPaneLayout) {
                binding.displaySection.setPadding(
                    binding.displaySection.paddingLeft,
                    binding.displaySection.paddingTop,
                    binding.displaySection.paddingRight,
                    baseDisplayBottomPadPx + bars.bottom
                )
            }
            windowInsets
        }

        binding.tvAngleMode.text = if (isDegreeMode) "deg(Degree)" else "rad(Radian)"
        styleSplashDots(false)

        // Immediately hand off from the Android 12+ (API 31+) system splash screen
        // into our in-app splash screen (App Icon + "MEP Calc" Title + Circle Loading Bar).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                splashScreen.setOnExitAnimationListener { splashView ->
                    splashView.remove()
                }
            } catch (_: Throwable) { /* fall back */ }
        }

        setupWorkspaceFragment()
        setupViewPager()
        setupInteractions()
        applyThemeColors(isDarkMode)
        applyThemeIconScales(isDarkMode, animate = false)
        // Keep window bars in light startup theme while the splash screen is displayed
        styleSplashDots(false)

        // 1. Splash screen startup setup: load stdlib.mathc, seed project1, preload catalog docs,
        // and set up the Freeform Editor & ViewPager tabs during the splash screen (excluding patches).
        MathEngineManager.initializeStdlibForSplash(applicationContext) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    splashStdlibSetupDone = true
                    refreshFunctionCatalogUI()
                    triggerLaunchSplashIfReady()
                }
            }
        }

        binding.rootFrame.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (binding.rootFrame.viewTreeObserver.isAlive) {
                        binding.rootFrame.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    binding.rootFrame.post {
                        if (!isFinishing && !isDestroyed) {
                            ensureWorkspaceFragment()?.applyTheme(isDarkMode)
                            binding.viewPager.offscreenPageLimit = 6
                            splashUiSetupDone = true
                            triggerLaunchSplashIfReady()
                        }
                    }
                    return true
                }
            }
        )

        // 2. Background patch loader: runs completely independent of the splash screen and dispatches
        // toast messages as needed on failure or success.
        startBackgroundPatchLoader()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    aboutOverlay != null -> dismissAboutInfoWindow()
                    currentWorkspacePage == 0 && (fragmentAt(6) as? FunctionCatalogFragment)?.handleBackPressed() == true -> Unit
                    currentWorkspacePage == 0 && (fragmentAt(5) as? CurrencyFragment)?.handleBackPressed() == true -> Unit
                    currentWorkspacePage == 1 && workspaceFragment?.handleBackPressed() == true -> Unit
                    currentWorkspacePage == 1 -> switchWorkspacePage(0)
                    else -> playExitSplashCollapse()
                }
            }
        })
    }

    /**
     * Dispatches remote/bundled `.math` patch syncing and compilation to a background loader
     * completely independent of the splash screen, showing toast messages on failure or success.
     */
    internal fun startBackgroundPatchLoader() {
        val statusLines = java.util.Collections.synchronizedList(ArrayList<String>())
        val stageToasts: (String) -> Unit = { msg -> statusLines.add(msg) }
        MathEngineManager.syncAndLoadPatches(
            context = applicationContext,
            onStatus = stageToasts,
            onDone = { _, _ ->
                val summary = synchronized(statusLines) {
                    statusLines.distinct().joinToString("\n")
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        if (summary.isNotBlank()) {
                            showPatchStatusToast(summary)
                        }
                        refreshFunctionCatalogUI()
                        (fragmentAt(5) as? CurrencyFragment)?.onPatchesReloaded()
                    }
                }
            }
        )
    }

    /**
     * Styles the startup splash screen in Light Theme (app startup always happens with light theme,
     * independent of the in-app light/dark theme switcher).
     */
    internal fun styleSplashDots(dark: Boolean = false) {
        binding.splashCircle.setBackgroundColor(Color.parseColor("#F8F8F8"))
        binding.splashAppTitle.setTextColor(Color.parseColor("#333333"))
        if (binding.splashCircle.visibility == View.VISIBLE && !launchRevealStarted) {
            window.statusBarColor = Color.parseColor("#F8F8F8")
            window.navigationBarColor = Color.parseColor("#F3F3F3")
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        }
    }

    internal fun triggerLaunchSplashIfReady() {
        if (launchRevealStarted) return
        if (!splashUiSetupDone || !splashStdlibSetupDone) return
        if (binding.rootFrame.width > 0 && binding.rootFrame.height > 0) {
            launchRevealStarted = true
            playLaunchSplashReveal()
        } else {
            binding.rootFrame.post {
                if (!launchRevealStarted && splashUiSetupDone && splashStdlibSetupDone) {
                    launchRevealStarted = true
                    playLaunchSplashReveal()
                }
            }
        }
    }

    fun showButtonToast(label: String) {
        currentToast?.cancel()
        currentToast = Toast.makeText(this, label, Toast.LENGTH_SHORT).also { it.show() }
    }

    /** One-off orientation hint (first visit to a non-obvious screen). Longer than a
     *  button toast so there is time to read it; still cancelled by later toasts. */
    fun showIntroToast(label: String) {
        currentToast?.cancel()
        currentToast = Toast.makeText(this, label, Toast.LENGTH_LONG).also { it.show() }
    }

    /** Dedicated long-duration toast for background patch loader status so keypad or
     *  studio button toasts do not immediately cancel patch diagnostic messages. */
    fun showPatchStatusToast(summary: String) {
        patchToast?.cancel()
        patchToast = Toast.makeText(this, summary, Toast.LENGTH_LONG).also { it.show() }
    }

    internal fun setupWorkspaceFragment() {
        val existing = supportFragmentManager.findFragmentByTag("math_workspace") as? MathWorkspaceFragment
        if (existing != null) {
            workspaceFragment = existing
        }
        binding.mathWorkspaceContainer.visibility = View.INVISIBLE
    }

    internal fun ensureWorkspaceFragment(): MathWorkspaceFragment? {
        workspaceFragment?.let { return it }
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return null
        val existing = supportFragmentManager.findFragmentByTag("math_workspace") as? MathWorkspaceFragment
        if (existing != null) {
            workspaceFragment = existing
            return existing
        }
        val frag = MathWorkspaceFragment()
        workspaceFragment = frag
        supportFragmentManager.beginTransaction()
            .replace(binding.mathWorkspaceContainer.id, frag, "math_workspace")
            .commitNowAllowingStateLoss()
        return frag
    }

    /** Switch between Calculator (page 0) and Free-form .math Studio (page 1)
     *  using the signature damped-spring physics (e^-7.5t * sin(22t)). */
    fun switchWorkspacePage(targetPage: Int, initialVelocityPx: Float = 0f) {
        val clamped = targetPage.coerceIn(0, 1)
        workspaceSlideAnimators.forEach { it.cancel() }
        workspaceSlideAnimators.clear()

        if (clamped == 1) {
            ensureWorkspaceFragment()?.applyTheme(isDarkMode)
        } else {
            workspaceFragment?.saveCurrentModuleEditorState(showToast = false)
            refreshFunctionCatalogUI()
        }

        val width = binding.rootFrame.width.toFloat().coerceAtLeast(1f)
        val calcView = binding.calculatorContainer
        val studioView = binding.mathWorkspaceContainer

        calcView.visibility = View.VISIBLE
        studioView.visibility = View.VISIBLE

        val startCalcTx = calcView.translationX
        val endCalcTx = if (clamped == 0) 0f else -width
        val deltaCalc = endCalcTx - startCalcTx

        val pageChanged = (clamped != currentWorkspacePage)
        currentWorkspacePage = clamped

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()

                val curCalcTx = endCalcTx - deltaCalc * springFactor
                calcView.translationX = curCalcTx
                studioView.translationX = curCalcTx + width
                val blurProgress = (-curCalcTx / width).coerceIn(0f, 1f)
                setCalculatorLiveBlur(blurProgress * 16f * resources.displayMetrics.density)

                val scaleBump = 1f + 0.025f * pulse
                if (clamped == 1) {
                    studioView.scaleX = scaleBump
                    studioView.scaleY = scaleBump
                    calcView.scaleX = 1f
                    calcView.scaleY = 1f
                } else {
                    calcView.scaleX = scaleBump
                    calcView.scaleY = scaleBump
                    studioView.scaleX = 1f
                    studioView.scaleY = 1f
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    calcView.translationX = endCalcTx
                    studioView.translationX = endCalcTx + width
                    calcView.scaleX = 1f; calcView.scaleY = 1f
                    studioView.scaleX = 1f; studioView.scaleY = 1f
                    clearCalculatorLiveBlur()
                    if (clamped == 0) {
                        studioView.visibility = View.INVISIBLE
                    } else {
                        calcView.visibility = View.INVISIBLE
                    }
                }
            })
            start()
            workspaceSlideAnimators.add(this)
        }

        if (pageChanged) {
            val cx = if (clamped == 1) width * 0.85f else width * 0.15f
            val cy = binding.rootFrame.height * 0.25f
            val maxR = hypot(width.toDouble(), binding.rootFrame.height.toDouble()).toFloat()
            if (clamped == 1) {
                workspaceFragment?.wobbleRound(cx, cy, maxR, 380L)
            } else {
                wobbleRound(cx, cy, maxR, 380L)
            }
        }
    }

    internal fun isTouchInsideInteractiveWorkspaceView(ev: MotionEvent): Boolean {
        val x = ev.rawX.toInt()
        val y = ev.rawY.toInt()
        fun hit(v: View?): Boolean {
            if (v == null || !v.isShown) return false
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            return x in loc[0]..(loc[0] + v.width) && y in loc[1]..(loc[1] + v.height)
        }
        if (currentWorkspacePage == 0) {
            // On calculator page, swiping on the top display section switches to .math Studio,
            // while swiping on the bottom keypad sheet scrolls between the 5 keypad tabs.
            return hit(binding.keypadSheet)
        }
        return false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (aboutOverlay != null) {
            return super.dispatchTouchEvent(ev)
        }
        if (currentWorkspacePage == 1 && (workspaceFragment?.isFileManagerDrawerOpen == true || workspaceFragment?.isModalDialogOpen == true)) {
            return super.dispatchTouchEvent(ev)
        }
        val density = resources.displayMetrics.density
        val touchSlop = 18f * density
        val width = binding.rootFrame.width.toFloat().coerceAtLeast(1f)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = ev.rawX
                swipeStartY = ev.rawY
                isWorkspaceSwiping = false
                val fromRightEdge = ev.rawX >= width - 28f * density
                swipeBlockedByChild = if (currentWorkspacePage == 0) {
                    !fromRightEdge && isTouchInsideInteractiveWorkspaceView(ev)
                } else {
                    true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swipeBlockedByChild) {
                    val dx = ev.rawX - swipeStartX
                    val dy = ev.rawY - swipeStartY
                    if (!isWorkspaceSwiping && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                        val validLeftSwipe = currentWorkspacePage == 0 && dx < 0
                        if (validLeftSwipe) {
                            isWorkspaceSwiping = true
                            workspaceSlideAnimators.forEach { it.cancel() }
                            workspaceSlideAnimators.clear()
                            ensureWorkspaceFragment()?.applyTheme(isDarkMode)
                            binding.calculatorContainer.visibility = View.VISIBLE
                            binding.mathWorkspaceContainer.visibility = View.VISIBLE
                            val cancelEvent = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                            super.dispatchTouchEvent(cancelEvent)
                            cancelEvent.recycle()
                        }
                    }
                    if (isWorkspaceSwiping) {
                        val baseCalcTx = if (currentWorkspacePage == 0) 0f else -width
                        val newCalcTx = (baseCalcTx + dx).coerceIn(-width, 0f)
                        binding.calculatorContainer.translationX = newCalcTx
                        binding.mathWorkspaceContainer.translationX = newCalcTx + width
                        val dragProgress = (-newCalcTx / width).coerceIn(0f, 1f)
                        setCalculatorLiveBlur(dragProgress * 16f * density)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isWorkspaceSwiping) {
                    val dx = ev.rawX - swipeStartX
                    val threshold = width * 0.22f
                    val target = if (currentWorkspacePage == 0 && dx < -threshold) {
                        1
                    } else {
                        currentWorkspacePage
                    }
                    isWorkspaceSwiping = false
                    switchWorkspacePage(target)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Six tabs (history + 4 keypads + catalog) live inside a ViewPager2 with distance-dependent damped-spring physics. */
    internal fun setupViewPager() {
        binding.viewPager.adapter = MepCalcPagerAdapter(this)
        binding.viewPager.setCurrentItem(selectedTabIndex, false)
        binding.viewPager.offscreenPageLimit = 1
        binding.viewPager.setPageTransformer { page, position ->
            if (position <= -1f || position >= 1f || position == 0f) {
                page.scaleX = 1f
                page.scaleY = 1f
                page.rotation = 0f
                page.alpha = 1f
            } else {
                val absPos = Math.abs(position).coerceIn(0f, 1f)
                val distScale = 0.75f + 0.35f * lastTabDistance.coerceIn(1, 4)
                val t = (1f - absPos) * 0.48
                val pulse = (Math.exp(-7.5 * t) * Math.sin(t * 22.0)).toFloat() * absPos * distScale
                val scale = (0.92f + 0.08f * (1f - absPos)) + 0.03f * pulse
                page.scaleX = scale
                page.scaleY = scale
                val clampedPos = position.coerceIn(-1.5f, 1.5f)
                page.rotation = -clampedPos * (2.6f + 0.9f * lastTabDistance.coerceIn(1, 4)) * (1f - absPos * 0.5f)
                page.alpha = 0.65f + 0.35f * (1f - absPos)
            }
        }
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val prevIndex = selectedTabIndex
                val rawDistance = kotlin.math.abs(position - prevIndex)
                val distance = rawDistance.coerceIn(1, 4)
                val direction = if (position >= prevIndex) 1 else -1

                lastTabDistance = distance
                lastTabDirection = direction
                selectedTabIndex = position

                updateTabIndicators(animate = !tabChangeFromUserSwipe, prevIndex = prevIndex, distance = distance)

                val tabs = listOf(
                    binding.tabHistory, binding.tabBasic, binding.tabExtended,
                    binding.tabTrig, binding.tabFx, binding.tabCurrency, binding.tabCatalog
                )
                val tab = tabs[position]
                tabSpringPulse(tab, direction, distance)
                if (position == 5) (fragmentAt(5) as? CurrencyFragment)?.updatePreviewAndRate()

                binding.tabScroll.post {
                    val density = resources.displayMetrics.density
                    val target = (tab.left - (binding.tabScroll.width - tab.width) / 2)
                        .coerceAtLeast(0)
                    val startScroll = binding.tabScroll.scrollX
                    val delta = target - startScroll
                    val barKickPx = -(6f + 5.5f * (distance - 1)) * density * direction
                    val dur = 460L + (distance - 1) * 55L

                    tabPhysicsAnimators.forEach { it.cancel() }
                    tabPhysicsAnimators.clear()
                    ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = dur
                        interpolator = LinearInterpolator()
                        addUpdateListener { anim ->
                            val f = anim.animatedValue as Float
                            val t = f * 0.48
                            val decay = Math.exp(-7.5 * t)
                            val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                            if (delta != 0) {
                                val curScroll = (target - delta * springFactor).toInt()
                                binding.tabScroll.scrollTo(curScroll, 0)
                            }
                            binding.tabBarRow.translationX = barKickPx * springFactor
                            binding.slidingTabIndicator.translationX =
                                lastSlidingIndicatorX + binding.tabBarRow.translationX
                            binding.tabWaterDrop.translationX = binding.tabBarRow.translationX
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (delta != 0) binding.tabScroll.scrollTo(target, 0)
                                binding.tabBarRow.translationX = 0f
                                binding.slidingTabIndicator.translationX = lastSlidingIndicatorX
                                binding.tabWaterDrop.translationX = 0f
                            }
                        })
                        start()
                        tabPhysicsAnimators.add(this)
                    }
                }

                if (rawDistance <= 1) {
                    pendingTabPhysicsPage = -1
                    triggerTabPagePhysics(position, direction, distance)
                } else {
                    pendingTabPhysicsPage = position
                }
            }

            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
                if (!isProgrammaticTabJump && !binding.tabWaterDrop.isTapAnimating) {
                    updateSlidingTabIndicator(position, positionOffset)
                }
                if (pendingTabPhysicsPage != -1 && pendingTabPhysicsPage == selectedTabIndex) {
                    val currentFloatPos = position + positionOffset
                    if (kotlin.math.abs(currentFloatPos - selectedTabIndex) <= 0.65f) {
                        val targetPos = pendingTabPhysicsPage
                        pendingTabPhysicsPage = -1
                        triggerTabPagePhysics(targetPos, lastTabDirection, lastTabDistance)
                    }
                }
            }

            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    isProgrammaticTabJump = false
                    tabChangeFromUserSwipe = true
                    swipeTabDirection = 0
                    binding.tabWaterDrop.onSwipeStarted()
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    val wasSwipe = tabChangeFromUserSwipe
                    val wasJump = isProgrammaticTabJump
                    tabChangeFromUserSwipe = false
                    isProgrammaticTabJump = false
                    swipeTabDirection = 0
                    if (!wasJump && !binding.tabWaterDrop.isTapAnimating) {
                        updateSlidingTabIndicator(selectedTabIndex, 0f)
                    }
                    if (wasSwipe) {
                        val tabs = listOf(
                            binding.tabHistory, binding.tabBasic, binding.tabExtended,
                            binding.tabTrig, binding.tabFx, binding.tabCurrency, binding.tabCatalog
                        )
                        val activeTab = tabs.getOrNull(selectedTabIndex)
                        if (activeTab != null && activeTab.width > 0) {
                            val insetPx = 5f * resources.displayMetrics.density
                            val accentInt = currentThemePalette().accent
                            binding.tabWaterDrop.playSettleSpring(
                                activeTab.left + insetPx,
                                activeTab.right - insetPx,
                                accentInt
                            )
                        }
                        // Ensure final icon tints are crisp even if swipe was cancelled midway
                        updateTabIndicators(animate = false)
                    }
                    if (pendingTabPhysicsPage != -1) {
                        val targetPos = pendingTabPhysicsPage
                        pendingTabPhysicsPage = -1
                        triggerTabPagePhysics(targetPos, lastTabDirection, lastTabDistance)
                    }
                }
            }
        })
        binding.tabBarRow.post { updateSlidingTabIndicator(selectedTabIndex, 0f) }
    }

    /**
     * Continuously positions and elastically stretches the shared sliding pill indicator
     * underneath [binding.tabBarRow] in sync with ViewPager2 swipe offset.
     */
    internal fun updateSlidingTabIndicator(position: Int, positionOffset: Float) {
        val tabs = listOf(
            binding.tabHistory, binding.tabBasic, binding.tabExtended,
            binding.tabTrig, binding.tabFx, binding.tabCurrency, binding.tabCatalog
        )
        if (tabs.isEmpty()) return
        val idx = position.coerceIn(0, tabs.lastIndex)
        val curTab = tabs[idx]
        if (curTab.width <= 0) {
            binding.tabBarRow.post { updateSlidingTabIndicator(selectedTabIndex, 0f) }
            return
        }
        val nextTab = tabs[(idx + 1).coerceAtMost(tabs.lastIndex)]
        val offset = positionOffset.coerceIn(0f, 1f)
        val density = resources.displayMetrics.density

        // Resolve the physical swipe direction once per gesture. ViewPager2
        // always reports the lower page as `position`, so a position below the
        // page the drag started from proves a backward swipe; an unchanged
        // position with a non-zero offset proves a forward swipe. The result is
        // locked for the whole gesture (including settling) so the subsequent
        // onPageSelected update of `selectedTabIndex` cannot flip it.
        if (tabChangeFromUserSwipe && swipeTabDirection == 0) {
            if (idx < selectedTabIndex) swipeTabDirection = -1
            else if (offset > 0.001f) swipeTabDirection = 1
        }
        val travelBackward = tabChangeFromUserSwipe && swipeTabDirection < 0

        val insetPx = 5f * density
        val startLeft = curTab.left + insetPx
        val startRight = curTab.right - insetPx
        val endLeft = nextTab.left + insetPx
        val endRight = nextTab.right - insetPx

        // Subtle elastic stretch mid-swipe makes the pill feel fluid across tab gaps.
        val stretchPx = (Math.sin(offset * Math.PI) * 8.0 * density).toFloat()
        val interpLeft = startLeft + (endLeft - startLeft) * offset - stretchPx * 0.5f
        val interpRight = startRight + (endRight - startRight) * offset + stretchPx * 0.5f
        val targetWidth = (interpRight - interpLeft).toInt().coerceAtLeast((16f * density).toInt())

        binding.slidingTabIndicator.visibility = View.INVISIBLE
        lastSlidingIndicatorX = interpLeft

        val pal = currentThemePalette()
        val accentInt = pal.accent
        val inactiveInt = pal.inactiveTabIcon
        binding.tabWaterDrop.updateSwipeBar(startLeft, startRight, endLeft, endRight, offset, accentInt, travelBackward)

        if (offset > 0.01f && offset < 0.99f && idx != (idx + 1).coerceAtMost(tabs.lastIndex)) {
            val tabIcons = listOf(
                binding.ivTabHistory, binding.ivTabBasic, binding.ivTabExtended,
                binding.ivTabTrig, binding.ivTabFx, binding.ivTabCurrency, binding.ivTabCatalog
            )
            val evaluator = ArgbEvaluator()
            val curCol = evaluator.evaluate(offset, accentInt, inactiveInt) as Int
            val nextCol = evaluator.evaluate(offset, inactiveInt, accentInt) as Int
            tabIcons[idx].setColorFilter(curCol)
            tabIcons[idx].alpha = 1f - 0.42f * offset
            tabIcons[idx + 1].setColorFilter(nextCol)
            tabIcons[idx + 1].alpha = 0.58f + 0.42f * offset
        }
    }

    internal fun triggerTabPagePhysics(position: Int, direction: Int, distance: Int) {
        val clampedDist = distance.coerceIn(1, 4)
        val d = clampedDist.toFloat()
        val density = resources.displayMetrics.density

        pagerSpringAnimators.forEach { it.cancel() }
        pagerSpringAnimators.clear()

        val pagerSlidePx = (10f + (d - 1f) * 14f) * density * direction
        val pagerScaleBump = 0.018f + (d - 1f) * 0.022f
        val pagerRotAmp = (0.8f + (d - 1f) * 1.1f) * direction
        val settleDuration = 460L + (clampedDist - 1) * 60L

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = settleDuration
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()

                binding.viewPager.translationX = pagerSlidePx * springFactor * 0.5f
                binding.viewPager.scaleX = 1f + pagerScaleBump * pulse
                binding.viewPager.scaleY = 1f + pagerScaleBump * pulse
                binding.viewPager.rotation = (pagerRotAmp * decay * Math.sin(t * 22.0 + 0.6)).toFloat()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    binding.viewPager.translationX = 0f
                    binding.viewPager.scaleX = 1f
                    binding.viewPager.scaleY = 1f
                    binding.viewPager.rotation = 0f
                }
            })
            start()
            pagerSpringAnimators.add(this)
        }

        fun invokeFragmentSpring(attempt: Int) {
            val frag = fragmentAt(position)
            when (frag) {
                is KeyGridFragment -> frag.springSettle(direction, clampedDist)
                is HistoryFragment -> frag.springSettle(direction, clampedDist)
                is FunctionCatalogFragment -> frag.springSettle(direction, clampedDist)
                is CurrencyFragment -> frag.springSettle(direction, clampedDist)
                else -> if (attempt < 4) {
                    binding.viewPager.postDelayed({ invokeFragmentSpring(attempt + 1) }, 24L)
                }
            }
        }
        binding.viewPager.post { invokeFragmentSpring(0) }
    }

    internal fun tabSpringPulse(view: View, direction: Int, distance: Int) {
        displayPulseAnimators.removeAll { (v, a) ->
            if (v === view) {
                a.cancel()
                true
            } else false
        }
        val clampedDist = distance.coerceIn(1, 4)
        val d = clampedDist.toFloat()
        val density = resources.displayMetrics.density
        val bump = 0.09f + (d - 1f) * 0.055f
        val pushPx = (4f + (d - 1f) * 3.5f) * density * direction
        val rotAmp = (2.5f + (d - 1f) * 2.2f) * direction
        val dur = 460L + (clampedDist - 1) * 55L

        if (view.width > 0) {
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
        }
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                view.scaleX = 1f + bump * pulse
                view.scaleY = 1f + bump * pulse
                view.translationX = pushPx * pulse
                view.rotation = (rotAmp * decay * Math.sin(t * 22.0 + 0.6)).toFloat()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.translationX = 0f
                    view.rotation = 0f
                }
            })
            start()
        }
        displayPulseAnimators.add(view to anim)
    }

    inner class MepCalcPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount(): Int = 7
        override fun createFragment(position: Int): Fragment = when (position) {
            0 -> HistoryFragment()
            5 -> CurrencyFragment()
            6 -> FunctionCatalogFragment()
            else -> KeyGridFragment.newInstance(position)
        }
    }

    fun evaluateCurrencyConversion(amountExpr: String, fromCode: String, toCode: String) {
        cancelLivePreview()
        val callText = "currency_convert(${amountExpr.ifBlank { "0" }}, \"$fromCode\", \"$toCode\")"
        displaySpringPulse(binding.tvPrimaryDisplay, 0.04f)

        MathEngineManager.evaluateCurrencyConversion(
            amountExpr = amountExpr,
            fromCode = fromCode,
            toCode = toCode,
            isDegreeMode = isDegreeMode,
            lastAnswer = lastAnswer
        ) { outcome ->
            runOnUiThread {
                if (outcome.ok) {
                    lastAnswer = outcome.value
                    lastEvaluatedExpression = amountExpr.trim()
                    val resultLine = "$callText = ${outcome.value} [${outcome.unit}]"
                    calculationHistory.add(0, resultLine)
                    refreshHistoryUI()
                    currentSecondaryFormula = resultLine
                    // Gooey-morph the primary display into the converted value while keeping
                    // the answer line showing the exact converted result with its currency unit.
                    expressionText = outcome.value
                    cursorPos = expressionText.length
                    animateDisplayTextSwap(
                        target = binding.tvPrimaryDisplay,
                        newText = outcome.value,
                        durationMs = 560L,
                        forceAnimate = true
                    ) {
                        binding.tvPrimaryDisplay.setCursorPosition(binding.tvPrimaryDisplay.text?.length ?: 0)
                    }
                    binding.tvSecondaryDisplay.text = "${outcome.value} [${outcome.unit}]"
                } else {
                    val msg = outcome.error ?: "Conversion error"
                    val errLine = if (msg.length > 40) "⚠ ${msg.take(37)}…" else "Error: $msg"
                    currentSecondaryFormula = errLine
                    binding.tvSecondaryDisplay.text = errLine
                    displaySpringPulse(binding.tvSecondaryDisplay, 0.04f)
                }
            }
        }
    }

    fun refreshPrimaryDisplay(pulse: Boolean = true) {
        MetaballEffects.cancelTextMorph(binding.tvPrimaryDisplay)
        val shown = expressionText.ifEmpty { "0.0" }
        binding.tvPrimaryDisplay.text = shown
        val safeCursor = if (expressionText.isEmpty()) shown.length else cursorPos.coerceIn(0, expressionText.length)
        if (expressionText.isNotEmpty()) {
            cursorPos = safeCursor
        }
        binding.tvPrimaryDisplay.setCursorPosition(safeCursor)
        if (pulse) {
            displaySpringPulse(binding.tvPrimaryDisplay, 0.05f)
        }
        (fragmentAt(5) as? CurrencyFragment)?.updatePreviewAndRate()
        scheduleLivePreview()
    }

    /**
     * Debounced live as-you-type preview in [binding.tvSecondaryDisplay] (dimmed alpha)
     * without polluting History or [lastAnswer]. Cancelled immediately when `=` is pressed.
     */
    internal fun scheduleLivePreview() {
        livePreviewRunnable?.let { binding.tvSecondaryDisplay.removeCallbacks(it) }
        livePreviewRunnable = null
        val gen = ++livePreviewGeneration
        val raw = expressionText.trim()
        if (raw.isEmpty() || raw == "0.0" || raw == lastEvaluatedExpression) return
        // Only preview non-trivial expressions (contains an operator, parens, or identifier)
        val hasComputable = raw.any { it in "+-×÷/*^%(" || it.isLetter() }
        if (!hasComputable) return

        val runnable = Runnable {
            if (gen != livePreviewGeneration) return@Runnable
            MathEngineManager.evaluate(raw, isDegreeMode, lastAnswer) { outcome ->
                runOnUiThread {
                    if (gen != livePreviewGeneration) return@runOnUiThread
                    if (outcome.ok && outcome.value.isNotBlank()) {
                        val unitTag = if (outcome.unit != "none") " [${outcome.unit}]" else ""
                        val previewText = "${outcome.value}$unitTag"
                        if (binding.tvSecondaryDisplay.text?.toString() != previewText) {
                            MetaballEffects.cancelTextMorph(binding.tvSecondaryDisplay)
                            binding.tvSecondaryDisplay.text = previewText
                        }
                        binding.tvSecondaryDisplay.animate()
                            .alpha(0.62f)
                            .setDuration(140L)
                            .start()
                    }
                }
            }
        }
        livePreviewRunnable = runnable
        binding.tvSecondaryDisplay.postDelayed(runnable, 150L)
    }

    internal fun cancelLivePreview() {
        livePreviewGeneration++
        livePreviewRunnable?.let { binding.tvSecondaryDisplay.removeCallbacks(it) }
        livePreviewRunnable = null
    }

    /** Copies [binding.tvSecondaryDisplay] to clipboard and pops a compact frosted "Copied" pill. */
    internal fun copySecondaryAnswerToClipboard() {
        val raw = binding.tvSecondaryDisplay.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty() || raw.startsWith("Error:") || raw.startsWith("⚠")) return
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("MEP Calc Answer", raw))
        binding.tvSecondaryDisplay.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

        val root = binding.rootFrame
        copiedPillView?.let { old ->
            old.animate().cancel()
            (old.parent as? FrameLayout)?.removeView(old)
        }
        val density = resources.displayMetrics.density
        val dark = isDarkMode
        val accent = currentThemePalette(dark).accent
        val pillBg = Color.parseColor(if (dark) "#E6222C34" else "#F0FFFFFF")
        val pill = TextView(this).apply {
            text = "Copied"
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accent)
            setPadding((11 * density).toInt(), (4 * density).toInt(), (11 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(pillBg)
                setStroke((1f * density).toInt().coerceAtLeast(1), accent)
            }
            elevation = 10f * density
            alpha = 0f
            scaleX = 0.85f
            scaleY = 0.85f
        }
        val secLoc = IntArray(2)
        val rootLoc = IntArray(2)
        binding.tvSecondaryDisplay.getLocationInWindow(secLoc)
        root.getLocationInWindow(rootLoc)
        pill.measure(
            View.MeasureSpec.makeMeasureSpec(root.width.coerceAtLeast(1), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(root.height.coerceAtLeast(1), View.MeasureSpec.AT_MOST)
        )
        val left = (secLoc[0] - rootLoc[0] + binding.tvSecondaryDisplay.width - pill.measuredWidth)
            .coerceIn((12 * density).toInt(), (root.width - pill.measuredWidth - (12 * density).toInt()).coerceAtLeast(0))
        val top = (secLoc[1] - rootLoc[1] + binding.tvSecondaryDisplay.height + (4 * density).toInt())
            .coerceIn((12 * density).toInt(), (root.height - pill.measuredHeight - (12 * density).toInt()).coerceAtLeast(0))
        root.addView(pill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = left
            topMargin = top
        })
        copiedPillView = pill
        pill.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(170L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .withEndAction {
                pill.postDelayed({
                    if (copiedPillView !== pill) return@postDelayed
                    pill.animate()
                        .alpha(0f).scaleX(0.9f).scaleY(0.9f)
                        .setDuration(220L)
                        .withEndAction {
                            (pill.parent as? FrameLayout)?.removeView(pill)
                            if (copiedPillView === pill) copiedPillView = null
                        }
                        .start()
                }, 900L)
            }
            .start()
    }

    fun refreshFunctionCatalogUI() {
        (fragmentAt(6) as? FunctionCatalogFragment)?.reloadCatalogFromEngine()
    }

    fun onCatalogItemClicked(item: CalculatorCatalogItem) {
        if (expressionText == "0.0") {
            expressionText = ""
            cursorPos = 0
        }
        val p = cursorPos.coerceIn(0, expressionText.length)
        val before = expressionText.substring(0, p)
        val after = expressionText.substring(p)
        val prevChar = before.trimEnd().lastOrNull()
        val needsMul = prevChar != null && prevChar !in "+-×÷/*^,("

        val insertion = when (item.kind) {
            "op" -> if (item.name.firstOrNull()?.isLetterOrDigit() == true) " ${item.name} " else item.name
            "const" -> (if (needsMul) "×" else "") + item.name
            else -> {
                val isZeroArg = item.signature.contains("${item.name}()")
                (if (needsMul) "×" else "") + if (isZeroArg) "${item.name}()" else "${item.name}("
            }
        }
        expressionText = before + insertion + after
        cursorPos = p + insertion.length
        refreshPrimaryDisplay(pulse = true)
    }

    internal fun fragmentAt(position: Int): Fragment? =
        supportFragmentManager.findFragmentByTag("f$position")

    fun clearHistory() {
        val frag = fragmentAt(0) as? HistoryFragment
        if (frag == null) {
            calculationHistory.clear()
            refreshHistoryUI()
            return
        }
        frag.animateClearThenReset {
            calculationHistory.clear()
            refreshHistoryUI(fadeInPlaceholder = true)
        }
    }

    fun onHistoryItemClicked(item: String) {
        val trimmed = item.trim()
        if (trimmed.isEmpty()) return
        val value = if (trimmed.contains(" = ")) {
            trimmed.substringAfterLast(" = ").substringBefore("[").trim()
        } else trimmed
        if (value.isEmpty()) return

        if (expressionText.isEmpty() || expressionText == "0.0") {
            expressionText = value
            cursorPos = value.length
        } else {
            val p = cursorPos.coerceIn(0, expressionText.length)
            expressionText = expressionText.substring(0, p) + value + expressionText.substring(p)
            cursorPos = p + value.length
        }
        refreshPrimaryDisplay(pulse = true)
    }

    /** Loads a history entry's full expression back into the primary display. */
    fun onHistoryExpressionClicked(expr: String) {
        val clean = expr.trim()
        if (clean.isEmpty()) return
        expressionText = clean
        cursorPos = clean.length
        refreshPrimaryDisplay(pulse = true)
    }

    /** Deletes a single history item at [index] (used by swipe-to-delete). */
    fun removeHistoryItemAt(index: Int) {
        if (index !in calculationHistory.indices) return
        calculationHistory.removeAt(index)
        refreshHistoryUI()
    }

    internal fun setupInteractions() {
        binding.tvSecondaryDisplay.isClickable = true
        binding.tvSecondaryDisplay.isFocusable = true
        binding.tvSecondaryDisplay.setOnClickListener { copySecondaryAnswerToClipboard() }
        binding.btnMrClear.apply {
            isAccentKey = false
            isDarkThemeMode = isDarkMode
            cornerRadiusDp = 24f
            contentDescription = "Clear Memory"
            setOnClickListener {
                memoryValue = 0.0
                binding.tvMrValue.text = formatValue(0.0)
                displaySpringPulse(binding.tvMrValue, 0.05f)
                showButtonToast("Memory cleared")
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (held) showButtonPopup(this, "Clear memory — zeroes the single memory slot (M) behind the MR " +
                    "cluster. The recalled value shown under the display resets to 0.0; the number currently on the " +
                    "keypad is untouched.")
                else dismissButtonPopup()
            }
        }

        bindHoldPopup(binding.themeTogglePill, "Theme toggle — switches the whole app between the dark palette " +
            "(graphite surfaces, teal accents) and the light palette (porcelain surfaces, coral accents) with a " +
            "circular reveal from the toggle. Yours is remembered across restarts.")
        bindHoldPopup(binding.tvAngleMode, "Angle mode — taps switch how trigonometric functions interpret angles: " +
            "Degrees (sin 90° = 1) or Radians (sin π/2 = 1). The choice is saved persistently; the label below the " +
            "display always shows the active mode.")
        bindHoldPopup(binding.btnAboutInfo, "About & Docs — opens a blurred-glass modal with MEP Calc & developer info " +
            "(Amit kumar), GitHub links, MIT License T&C, and the complete embedded CMath Engine (MEP) documentation.")

        binding.themeTogglePill.setOnClickListener {
            toggleThemeWithCircularReveal()
        }

        binding.cbMrToggle.setOnCheckedChangeListener { _, isChecked ->
            animateMrClusterPhysics(isChecked)
        }

        binding.btnAboutInfo.setOnClickListener {
            displaySpringPulse(binding.btnAboutInfo, 0.10f)
            showAboutInfoWindow()
        }

        binding.tvAngleMode.setOnClickListener {
            isDegreeMode = !isDegreeMode
            prefs.edit().putBoolean("degree_mode", isDegreeMode).apply()
            binding.tvAngleMode.text = if (isDegreeMode) "deg(Degree)" else "rad(Radian)"
            displaySpringPulse(binding.tvAngleMode, 0.05f)
        }

        bindHoldPopup(binding.tvStudioHint, ".math Studio — taps open the full multi-file .math code editor, plotter, and session manager (you can also swipe left anywhere on the display).")
        binding.tvStudioHint.setOnClickListener {
            displaySpringPulse(binding.tvStudioHint, 0.06f)
            switchWorkspacePage(1)
        }

        binding.tvPrimaryDisplay.onCursorTappedListener = { tappedOffset ->
            if (expressionText.isEmpty()) {
                cursorPos = 0
                binding.tvPrimaryDisplay.setCursorPosition(binding.tvPrimaryDisplay.text?.length ?: 0)
            } else {
                cursorPos = tappedOffset.coerceIn(0, expressionText.length)
                binding.tvPrimaryDisplay.setCursorPosition(cursorPos)
            }
        }
        binding.tvPrimaryDisplay.setCursorPosition(binding.tvPrimaryDisplay.text?.length ?: 0)

        binding.tvMrValue.setOnClickListener {
            val recalled = formatValue(memoryValue)
            if (expressionText.isEmpty() || expressionText == "0.0") {
                expressionText = recalled
                cursorPos = recalled.length
            } else {
                val p = cursorPos.coerceIn(0, expressionText.length)
                expressionText = expressionText.substring(0, p) + recalled + expressionText.substring(p)
                cursorPos = p + recalled.length
            }
            refreshPrimaryDisplay(pulse = true)
            displaySpringPulse(binding.tvMrValue, 0.05f)
        }

        val tabViews = listOf(
            binding.tabHistory, binding.tabBasic, binding.tabExtended,
            binding.tabTrig, binding.tabFx, binding.tabCurrency, binding.tabCatalog
        )
        val tabNames = listOf("History", "Basic keypad", "Extended keypad", "Trig", "Fx", "Currency", "Catalog")

        tabViews.forEachIndexed { idx, tab ->
            tab.setOnClickListener {
                if (idx == selectedTabIndex) {
                    tabSpringPulse(tab, 1, 1)
                    triggerTabPagePhysics(idx, 1, 1)
                } else {
                    isProgrammaticTabJump = true
                    tabChangeFromUserSwipe = false
                    binding.viewPager.setCurrentItem(idx, true)
                }
            }
            bindHoldPopup(tab, tabDescriptionFor(tabNames.getOrElse(idx) { "Currency" }))
        }
    }

    // =========================================================================
    //  About Info Modal with Blurred Background, Developer Info, MIT License &
    //  In-Project Embedded CMath Engine Documentation
    // =========================================================================


    internal var keyPopupOverlay: FrameLayout? = null
    internal var keyPopupAnimator: ValueAnimator? = null
    internal var livePreviewGeneration: Int = 0
    internal var livePreviewRunnable: Runnable? = null
    internal var copiedPillView: TextView? = null
}