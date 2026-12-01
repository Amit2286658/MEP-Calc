package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.hypot

/**
 * Tab 5 (6th tab) in the Basic Calculator:
 * Displays a recycled, zero-jank list of numerical functions and custom/overloaded operators
 * dynamically discovered from `stdlib + patches + project1`.
 * - Top bar contains:
 *   1. Left button: Source/kind filter dropdown (`▾ Filter: All`, `project1`, `Patches`, `Stdlib`, `Operators`).
 *   2. Center button: Lens search icon (`btnSearchToggle`) right between the Filter button and the Mini-keypad button.
 *      When clicked, animates expanding horizontally over both buttons with frosted-glass blur and damped-spring
 *      physics, displaying live suggestions above the virtual keyboard as keys are pressed.
 *   3. Right button: Quick numeric keypad dropdown (`▾ Keypad: 0–9  ( )  =`).
 * - All dropdowns, search expansion, and filter transitions use the app's signature damped-spring physics.
 * - Tapping any item inserts it into the Basic Calculator's expression input.
 * - Holding any item displays a frosted-glass popup info window (`showButtonPopup`) populated
 *   directly from the `.math` file's `# @desc`, `# @param`, and `# @return` documentation.
 */
class FunctionCatalogFragment : Fragment() {

    private var outerLayout: LinearLayout? = null
    private var topControlsRowView: LinearLayout? = null
    private var tvHeaderSubtitle: TextView? = null
    private var recyclerView: RecyclerView? = null
    private var adapter: CatalogAdapter? = null

    private var allItems: List<CalculatorCatalogItem> = emptyList()
    private var activeFilter: String = "ALL" // "ALL", "PROJECT1", "PATCH", "STDLIB", "OP"
    private var activeSearchQuery: String = ""
    private var lastRenderedFilter: String = ""
    private var lastRenderedSearch: String = ""
    private var lastRenderedDark: Boolean? = null
    private var lastRenderedItemsRef: List<CalculatorCatalogItem>? = null

    private var btnFilterDropdown: NeumorphicKeyView? = null
    private var btnSearchToggle: NeumorphicKeyView? = null
    private var btnPadToggle: NeumorphicKeyView? = null
    private val wobbleAnimators = mutableListOf<ValueAnimator>()
    private val filterListAnimators = mutableListOf<ValueAnimator>()
    private val boldMonoTypeface: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    /** Frost-blurred filter dropdown overlay shown from the left filter toggle button. */
    private var filterDropdownOverlay: FrameLayout? = null
    private val filterDropdownAnimators = mutableListOf<ValueAnimator>()

    /** Frost-blurred quick numeric-pad dropdown overlay shown from the right keypad toggle button. */
    private var helperPadOverlay: FrameLayout? = null
    private val padAnimators = mutableListOf<ValueAnimator>()

    /** Frost-blurred horizontally-expanding search bar & live suggestions overlay shown from the center lens button. */
    private var searchOverlay: FrameLayout? = null
    private var searchEditText: EditText? = null
    private val searchAnimators = mutableListOf<ValueAnimator>()
    private var searchLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null

    private val filterOptions = listOf(
        "ALL" to "All",
        "PROJECT1" to "project1",
        "PATCH" to "Patches",
        "STDLIB" to "Stdlib",
        "OP" to "Operators"
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val activity = activity as? MainActivity
        val dark = activity?.isDarkMode ?: false
        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(12f), dp(6f), dp(12f), dp(8f))
        }
        outerLayout = root

        // 1. Top Controls Row: [▾ Filter: All (...)] + [🔍 Lens Search] + [▾ Keypad: 0–9 ( ) =]
        val topControlsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5f) }
        }
        topControlsRowView = topControlsRow

        val filterToggle = NeumorphicKeyView(ctx).apply {
            text = formatFilterButtonLabel()
            textSize = 11.0f
            cornerRadiusDp = 10.5f
            shadowPadDp = 2.2f
            isAccentKey = true
            isDarkThemeMode = dark
            layoutParams = LinearLayout.LayoutParams(0, dp(34f), 1f).apply {
                marginEnd = dp(3f)
            }
            setOnClickListener {
                pulseRow(this)
                toggleFilterDropdown(this)
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (filterDropdownOverlay == null && helperPadOverlay == null && searchOverlay == null) {
                    val act = this@FunctionCatalogFragment.activity as? MainActivity
                    if (act != null) {
                        if (held) {
                            act.showButtonPopup(
                                this,
                                "Filter dropdown — filters the dynamic function catalog by source or kind: " +
                                    "All, project1 (.math Studio modules), Patches (bundled & OTA .math patches), " +
                                    "Stdlib (core MEP standard library), or Operators. Selecting a filter animates the list with damped-spring physics."
                            )
                        } else {
                            act.dismissButtonPopup()
                        }
                    }
                }
            }
        }
        btnFilterDropdown = filterToggle
        topControlsRow.addView(filterToggle)

        val searchToggle = NeumorphicKeyView(ctx).apply {
            text = ""
            showLensIcon = true
            cornerRadiusDp = 10.5f
            shadowPadDp = 2.2f
            isAccentKey = false
            isDarkThemeMode = dark
            contentDescription = "Search functions and operators"
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(34f)).apply {
                marginStart = dp(1f)
                marginEnd = dp(1f)
            }
            setOnClickListener {
                pulseRow(this)
                toggleFunctionSearch(this)
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (searchOverlay == null && filterDropdownOverlay == null && helperPadOverlay == null) {
                    val act = this@FunctionCatalogFragment.activity as? MainActivity
                    if (act != null) {
                        if (held) {
                            act.showButtonPopup(
                                this,
                                "Search Functions & Operators — expands horizontally over the Filter and Keypad buttons " +
                                    "with frosted-glass blur and damped-spring physics. Displays live matching function and operator " +
                                    "suggestions above the virtual keyboard as you type."
                            )
                        } else {
                            act.dismissButtonPopup()
                        }
                    }
                }
            }
        }
        btnSearchToggle = searchToggle
        topControlsRow.addView(searchToggle)

        val padToggle = NeumorphicKeyView(ctx).apply {
            text = "▾ Keypad: 0–9  ( )  ="
            textSize = 11.0f
            cornerRadiusDp = 10.5f
            shadowPadDp = 2.2f
            isAccentKey = false
            isDarkThemeMode = dark
            layoutParams = LinearLayout.LayoutParams(0, dp(34f), 1f).apply {
                marginStart = dp(3f)
            }
            setOnClickListener {
                pulseRow(this)
                toggleHelperPad(this)
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (helperPadOverlay == null && filterDropdownOverlay == null && searchOverlay == null) {
                    val act = this@FunctionCatalogFragment.activity as? MainActivity
                    if (act != null) {
                        if (held) {
                            act.showButtonPopup(
                                this,
                                "0–9 Keypad — Quick numeric insert pad: drops down a frost-blurred keypad with digits 0–9, " +
                                    "decimal dot, parameter comma, a smart bracket that opens or closes ( ) automatically, " +
                                    "backspace, and equals. Tap outside or the button again to dismiss."
                            )
                        } else {
                            act.dismissButtonPopup()
                        }
                    }
                }
            }
        }
        btnPadToggle = padToggle
        topControlsRow.addView(padToggle)
        root.addView(topControlsRow)

        // 2. Subtitle / Count & Hint Bar
        val headerPalette = activity?.currentThemePalette(dark)
        tvHeaderSubtitle = TextView(ctx).apply {
            text = "Numerical functions & operators • Tap to insert, Hold for info"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(headerPalette?.secondaryText ?: Color.parseColor(if (dark) "#8E8E8E" else "#666666"))
            setPadding(dp(2f), 0, dp(2f), dp(4f))
        }
        root.addView(tvHeaderSubtitle)

        // 3. Recycled List (RecyclerView) — only ~6 visible rows inflated at any time
        val rv = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(22f))
            setHasFixedSize(true)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            setItemViewCacheSize(10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val catAdapter = CatalogAdapter(density, dark)
        adapter = catAdapter
        rv.adapter = catAdapter
        MetaballEffects.attachMetaballEdge(rv, edgeHeightDp = 28f)
        recyclerView = rv
        root.addView(rv)

        // Populate from dynamically parsed stdlib .math assets and sync project1 + patches on worker
        if (allItems.isEmpty()) {
            allItems = runCatching { ensureBundledStdlibDocsLoaded(ctx.applicationContext) }.getOrDefault(emptyList())
            renderFilteredItems(dark, force = true)
        }
        reloadCatalogFromEngine()
        return root
    }

    /** Handles system Back button when the search overlay, filter dropdown, or helper keypad is open. */
    fun handleBackPressed(): Boolean {
        if (searchOverlay != null) {
            dismissFunctionSearch()
            return true
        }
        if (filterDropdownOverlay != null) {
            dismissFilterDropdown()
            return true
        }
        if (helperPadOverlay != null) {
            dismissHelperPad()
            return true
        }
        return false
    }

    private fun countForFilter(filterKey: String): Int = when (filterKey) {
        "PROJECT1" -> allItems.count { it.originGroup == "project1" }
        "PATCH" -> allItems.count { it.originGroup == "patch" }
        "STDLIB" -> allItems.count { it.originGroup == "stdlib" }
        "OP" -> allItems.count { it.kind == "op" }
        else -> allItems.size
    }

    private fun formatFilterButtonLabel(): String {
        val label = filterOptions.firstOrNull { it.first == activeFilter }?.second ?: "All"
        val cnt = countForFilter(activeFilter)
        return if (allItems.isNotEmpty()) "▾ Filter: $label ($cnt)" else "▾ Filter: $label"
    }

    private fun updateTopButtonsAppearance(dark: Boolean) {
        btnFilterDropdown?.apply {
            isDarkThemeMode = dark
            isAccentKey = true
            text = formatFilterButtonLabel()
        }
        btnSearchToggle?.apply {
            isDarkThemeMode = dark
            isAccentKey = (searchOverlay != null || activeSearchQuery.isNotBlank())
        }
        btnPadToggle?.apply {
            isDarkThemeMode = dark
            isAccentKey = (helperPadOverlay != null)
        }
    }

    /**
     * Creates the frosted backdrop ImageView with a live display cutout over `tvPrimaryDisplay` +
     * `tvSecondaryDisplay`, while hiding the display text views during `Frost.frozenBackdrop` capture
     * so the blurred text behind them never produces a white tint or halo around the cutout.
     */
    private fun createFrostedBackdropWithDisplayCutout(act: MainActivity, rootFrame: FrameLayout, dp: (Float) -> Int): ImageView? =
        Frost.frostedBackdropWithDisplayCutout(act, rootFrame, dp)

    // =========================================================================
    //  Lens Search Overlay: Horizontal Physics Expansion over Filter & Keypad,
    //  Frosted Backdrop, Virtual Keyboard Avoidance & Live Suggestions
    // =========================================================================

    private fun toggleFunctionSearch(anchor: View) {
        if (searchOverlay != null) {
            dismissFunctionSearch()
        } else {
            if (filterDropdownOverlay != null) dismissFilterDropdown()
            if (helperPadOverlay != null) dismissHelperPad()
            showFunctionSearch(anchor)
        }
    }

    /**
     * Scores and filters [allItems] for a given search query [rawQuery], prioritizing exact name
     * matches, prefix matches on function/operator names, signature matches, module matches, and
     * description matches.
     */
    private fun queryCatalogSuggestions(rawQuery: String, limit: Int = 24): List<CalculatorCatalogItem> {
        val basePool = when (activeFilter) {
            "PROJECT1" -> allItems.filter { it.originGroup == "project1" }
            "PATCH" -> allItems.filter { it.originGroup == "patch" }
            "STDLIB" -> allItems.filter { it.originGroup == "stdlib" }
            "OP" -> allItems.filter { it.kind == "op" }
            else -> allItems
        }.ifEmpty { allItems }

        val q = rawQuery.trim().lowercase()
        if (q.isEmpty()) {
            return basePool.take(limit)
        }
        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }

        val scored = ArrayList<Pair<Int, CalculatorCatalogItem>>(basePool.size)
        for (item in allItems) {
            val nameLow = item.name.lowercase()
            val sigLow = item.signature.lowercase()
            val modLow = item.moduleName.lowercase()
            val descLow = item.shortDescription.lowercase()
            val fullLow = item.fullDescription.lowercase()

            val inActiveFilter = when (activeFilter) {
                "PROJECT1" -> item.originGroup == "project1"
                "PATCH" -> item.originGroup == "patch"
                "STDLIB" -> item.originGroup == "stdlib"
                "OP" -> item.kind == "op"
                else -> true
            }
            val filterBoost = if (inActiveFilter) 0 else 25

            val score = when {
                nameLow == q -> 0 + filterBoost
                nameLow.startsWith(q) -> 10 + filterBoost + (nameLow.length - q.length).coerceAtMost(15)
                sigLow.startsWith(q) -> 22 + filterBoost
                nameLow.contains(q) -> 30 + filterBoost + nameLow.indexOf(q).coerceAtMost(12)
                modLow == q || modLow.startsWith(q) -> 42 + filterBoost
                sigLow.contains(q) -> 50 + filterBoost
                descLow.contains(q) -> 65 + filterBoost
                fullLow.contains(q) -> 80 + filterBoost
                tokens.size > 1 && tokens.all { tok ->
                    nameLow.contains(tok) || sigLow.contains(tok) || modLow.contains(tok) || descLow.contains(tok)
                } -> 90 + filterBoost
                else -> -1
            }
            if (score >= 0) {
                scored.add(score to item)
            }
        }
        scored.sortWith(compareBy<Pair<Int, CalculatorCatalogItem>> { it.first }.thenBy { it.second.name.length })
        return scored.take(limit).map { it.first to it.second }.map { it.second }
    }

    /**
     * Expands the search bar horizontally from [anchor] (`btnSearchToggle`, placed between Filter and Keypad)
     * to cover the full horizontal width of `topControlsRow` over both buttons, accompanied by the
     * frosted-glass blur backdrop and damped-spring physics (`e^-7.5t · cos/sin(22t)`).
     * Automatically tracks IME / virtual keyboard insets so the search bar and live suggestions list
     * always stay visible above the virtual keyboard and are never hidden behind it.
     */
    private fun showFunctionSearch(anchor: View) {
        val act = activity as? MainActivity ?: return
        val rootFrame = act.binding.rootFrame
        act.dismissButtonPopup()

        searchAnimators.forEach { it.cancel() }
        searchAnimators.clear()
        searchOverlay?.let { existing ->
            searchLayoutListener?.let { l ->
                if (existing.viewTreeObserver.isAlive) existing.viewTreeObserver.removeOnGlobalLayoutListener(l)
            }
            (existing.parent as? FrameLayout)?.removeView(existing)
        }
        searchOverlay = null
        searchLayoutListener = null

        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        val dark = act.isDarkMode

        val barBgColor = Color.parseColor(if (dark) "#24282E" else "#F7F8FA")
        val suggCardBg = Color.parseColor(if (dark) "#22252A" else "#F4F6F9")
        val rowBgColor = Color.parseColor(if (dark) "#2C3038" else "#EAECEF")
        val actPalette = (activity as? MainActivity)?.currentThemePalette(dark)
        val strokeCol = actPalette?.accent ?: Color.parseColor(if (dark) "#13959B" else "#E58A7B")
        val proj1RowBgColor = blendTint(rowBgColor, strokeCol, if (dark) 0.24f else 0.14f)
        val subStrokeCol = Color.parseColor(if (dark) "#3C4048" else "#D5D9E0")
        val primaryText = Color.parseColor(if (dark) "#ECEFF4" else "#24292F")
        val secondaryText = Color.parseColor(if (dark) "#9AA4B2" else "#57606A")

        val overlay = FrameLayout(act).apply {
            elevation = 48f * density
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissFunctionSearch() }
        }

        val useLiveSearchBlur = Frost.isLiveBlurSupported()
        val frostView: ImageView? = if (!useLiveSearchBlur) {
            Frost.frozenBackdrop(rootFrame, downscale = 6, radius = 8)?.let { bmp ->
                ImageView(act).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.FIT_XY
                    alpha = 0f
                }
            }
        } else null
        if (frostView != null) {
            overlay.addView(
                frostView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        val searchScrim = View(act).apply {
            setBackgroundColor(Color.parseColor(if (dark) "#7A101418" else "#66EAEFF5"))
            alpha = 0f
        }
        overlay.addView(
            searchScrim,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 1. Expanding Search Bar Card (covers full horizontal space over Filter + Lens + Keypad buttons)
        val searchBarCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11.5f * density
                setColor(barBgColor)
                setStroke(dp(1.4f).coerceAtLeast(1), strokeCol)
            }
            elevation = 16f * density
            setPadding(dp(10f), dp(3f), dp(6f), dp(3f))
            isClickable = true
            isFocusable = true
            setOnClickListener { }
            visibility = View.INVISIBLE
        }

        val ivLens = ImageView(act).apply {
            setImageResource(R.drawable.ic_search_lens)
            setColorFilter(strokeCol)
            layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f)).apply {
                marginEnd = dp(8f)
            }
        }
        searchBarCard.addView(ivLens)

        val etSearch = EditText(act).apply {
            setText(activeSearchQuery)
            setSelection(text.length)
            hint = "Search functions, operators, modules..."
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.MONOSPACE
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = null
            setPadding(0, dp(4f), dp(6f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchEditText = etSearch
        searchBarCard.addView(etSearch)

        val tvCountBadge = TextView(act).apply {
            text = "${allItems.size}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = boldMonoTypeface
            setTextColor(strokeCol)
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 7f * density
                setColor(Color.parseColor(if (dark) "#1A2E32" else "#FCEAE6"))
                setStroke(1, strokeCol)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5f) }
        }
        searchBarCard.addView(tvCountBadge)

        val btnClearText = NeumorphicKeyView(act).apply {
            text = "⌫"
            textSize = 10.5f
            cornerRadiusDp = 8f
            shadowPadDp = 1.6f
            isAccentKey = false
            isDarkThemeMode = dark
            visibility = if (activeSearchQuery.isNotEmpty()) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(28f), dp(26f)).apply {
                marginEnd = dp(4f)
            }
            setOnClickListener {
                pulseRow(this)
                etSearch.setText("")
            }
        }
        searchBarCard.addView(btnClearText)

        val btnCloseSearch = NeumorphicKeyView(act).apply {
            text = "✕"
            textSize = 11.5f
            cornerRadiusDp = 8.5f
            shadowPadDp = 1.8f
            isAccentKey = true
            isDarkThemeMode = dark
            layoutParams = LinearLayout.LayoutParams(dp(28f), dp(26f))
            setOnClickListener {
                pulseRow(this)
                dismissFunctionSearch()
            }
        }
        searchBarCard.addView(btnCloseSearch)

        // 2. Live Suggestions Panel (positioned directly below searchBarCard, clamped above the virtual keyboard)
        val suggestionsPanel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 13f * density
                setColor(suggCardBg)
                setStroke(dp(1.2f).coerceAtLeast(1), strokeCol)
            }
            elevation = 15f * density
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            isClickable = true
            isFocusable = true
            setOnClickListener { }
            visibility = View.INVISIBLE
        }

        val tvSuggHeader = TextView(act).apply {
            text = "💡 Suggestions — Tap to insert, Hold for full docs"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            typeface = boldMonoTypeface
            setTextColor(strokeCol)
            setPadding(dp(4f), 0, dp(4f), dp(4f))
        }
        suggestionsPanel.addView(tvSuggHeader)

        val suggScroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val suggListContainer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        suggScroll.addView(suggListContainer)
        MetaballEffects.attachMetaballEdge(suggScroll, edgeHeightDp = 24f)
        suggestionsPanel.addView(suggScroll)

        overlay.addView(
            suggestionsPanel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        overlay.addView(
            searchBarCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                dp(38f)
            )
        )
        rootFrame.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        searchOverlay = overlay
        updateTopButtonsAppearance(dark)

        var isEntranceRunning = true
        var lastKnownImeBottom = 0

        fun computeImeBottomPx(): Int {
            val rootH = if (rootFrame.height > 0) rootFrame.height else resources.displayMetrics.heightPixels
            val insetsIme = ViewCompat.getRootWindowInsets(rootFrame)
                ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            val rect = Rect()
            rootFrame.getWindowVisibleDisplayFrame(rect)
            val rootLoc = IntArray(2)
            rootFrame.getLocationOnScreen(rootLoc)
            val visibleBottomInRoot = rect.bottom - rootLoc[1]
            val frameIme = if (rect.bottom > rect.top && visibleBottomInRoot in 1..rootH) {
                (rootH - visibleBottomInRoot).coerceAtLeast(0)
            } else 0
            return maxOf(insetsIme, if (frameIme > rootH * 0.14f) frameIme else 0)
        }

        fun resolveTargetBounds(): Triple<Int, Int, Int> {
            val rootW = if (rootFrame.width > 0) rootFrame.width else resources.displayMetrics.widthPixels
            val rootLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)
            val row = topControlsRowView
            return if (row != null && row.width > 0) {
                val rowLoc = IntArray(2)
                row.getLocationInWindow(rowLoc)
                val tLeft = (rowLoc[0] - rootLoc[0]).coerceIn(dp(8f), (rootW - dp(80f)).coerceAtLeast(dp(8f)))
                val tWidth = row.width.coerceIn(dp(160f), (rootW - tLeft - dp(8f)).coerceAtLeast(dp(160f)))
                val tTop = (rowLoc[1] - rootLoc[1]).coerceAtLeast(dp(44f))
                Triple(tLeft, tWidth, tTop)
            } else {
                Triple(dp(12f), (rootW - dp(24f)).coerceAtLeast(dp(180f)), dp(280f))
            }
        }

        fun updateVerticalLayoutForKeyboard(targetLeft: Int, targetWidth: Int, naturalRowTop: Int) {
            if (searchOverlay !== overlay) return
            val rootH = if (rootFrame.height > 0) rootFrame.height else resources.displayMetrics.heightPixels
            val rootLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)

            val imeBottom = computeImeBottomPx()
            lastKnownImeBottom = imeBottom

            // Visible bottom strictly above the virtual keyboard
            val visibleBottom = (rootH - imeBottom - dp(8f)).coerceIn(dp(150f), (rootH - dp(8f)).coerceAtLeast(dp(150f)))

            // Keep calculator primary/secondary display visible when possible, but ALWAYS prioritize
            // keeping the search bar and suggestions strictly above the virtual keyboard!
            val dispSecLoc = IntArray(2)
            act.binding.tvSecondaryDisplay.getLocationInWindow(dispSecLoc)
            val displayCutoutBottom = (dispSecLoc[1] + act.binding.tvSecondaryDisplay.height - rootLoc[1] + dp(8f))
                .coerceAtLeast(dp(44f))

            val barH = dp(38f)
            val gap = dp(6f)
            val minTopLimit = if (visibleBottom - displayCutoutBottom >= barH + dp(96f)) {
                displayCutoutBottom
            } else {
                dp(36f)
            }

            val availForSugg = (visibleBottom - minTopLimit - barH - gap).coerceIn(dp(72f), dp(220f))
            suggestionsPanel.measure(
                View.MeasureSpec.makeMeasureSpec(targetWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(availForSugg, View.MeasureSpec.AT_MOST)
            )
            val suggH = suggestionsPanel.measuredHeight.coerceIn(dp(64f), availForSugg)
            val totalNeeded = barH + gap + suggH

            // Ensure searchBarCard + suggestionsPanel never extend below visibleBottom (never hidden behind virtual keyboard)
            val desiredBarTop = if (imeBottom > dp(48f)) {
                minOf(naturalRowTop, visibleBottom - totalNeeded).coerceIn(minTopLimit, (visibleBottom - barH - dp(4f)).coerceAtLeast(minTopLimit))
            } else {
                minOf(naturalRowTop, visibleBottom - totalNeeded).coerceAtLeast(minTopLimit)
            }
            val desiredSuggTop = (desiredBarTop + barH + gap).coerceAtMost((visibleBottom - suggH).coerceAtLeast(desiredBarTop + barH + dp(2f)))

            val barLp = searchBarCard.layoutParams as FrameLayout.LayoutParams
            if (!isEntranceRunning) {
                barLp.leftMargin = targetLeft
                barLp.width = targetWidth
            }
            barLp.topMargin = desiredBarTop
            barLp.height = barH
            searchBarCard.layoutParams = barLp

            val suggLp = suggestionsPanel.layoutParams as FrameLayout.LayoutParams
            suggLp.leftMargin = targetLeft
            suggLp.topMargin = desiredSuggTop
            suggLp.width = targetWidth
            suggLp.height = suggH
            suggestionsPanel.layoutParams = suggLp
        }

        fun populateSuggestions(query: String, animateRows: Boolean) {
            val matches = queryCatalogSuggestions(query, limit = 25)
            btnClearText.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
            tvCountBadge.text = if (query.isBlank()) "${allItems.size}" else "${matches.size}"
            tvSuggHeader.text = if (query.isBlank()) {
                "💡 Popular & Project Functions (${allItems.size} total) — Tap: insert • Hold: info"
            } else {
                "💡 ${matches.size} suggestion${if (matches.size == 1) "" else "s"} for \"${query.trim()}\" — Tap: insert • Hold: info"
            }

            suggListContainer.removeAllViews()
            if (matches.isEmpty()) {
                val tvEmpty = TextView(act).apply {
                    text = "No matching functions or operators for \"${query.trim()}\"."
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.MONOSPACE
                    setTextColor(secondaryText)
                    setPadding(dp(6f), dp(10f), dp(6f), dp(10f))
                }
                suggListContainer.addView(tvEmpty)
            } else {
                matches.forEachIndexed { idx, item ->
                    val isProj1 = (item.originGroup == "project1")
                    val rowDrawable = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 9.5f * density
                        setColor(if (isProj1) proj1RowBgColor else rowBgColor)
                        setStroke(1, if (isProj1) strokeCol else subStrokeCol)
                    }
                    var isHoldActive = false
                    val rowCard = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = rowDrawable
                        setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (idx < matches.lastIndex) bottomMargin = dp(4f)
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            pulseRow(this)
                            act.onCatalogItemClicked(item)
                            dismissFunctionSearch()
                        }
                        setOnLongClickListener {
                            isHoldActive = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            hideSoftKeyboard(etSearch)
                            act.showButtonPopup(this, item.richPopupText())
                            true
                        }
                        setOnTouchListener { v, event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> isHoldActive = false
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    if (isHoldActive || act.keyPopupOverlay != null) {
                                        isHoldActive = false
                                        v.parent?.requestDisallowInterceptTouchEvent(false)
                                        act.dismissButtonPopup()
                                    }
                                }
                            }
                            false
                        }
                    }

                    val topRow = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val tvSig = TextView(act).apply {
                        text = item.signature
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                        typeface = boldMonoTypeface
                        setTextColor(primaryText)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val badgeColor = when {
                        item.originGroup == "project1" -> strokeCol
                        item.originGroup == "patch" -> if (dark) 0xFFDCDCAA.toInt() else 0xFF9A6700.toInt()
                        item.kind == "op" -> if (dark) 0xFFC586C0.toInt() else 0xFF8250DF.toInt()
                        else -> if (dark) 0xFF569CD6.toInt() else 0xFF0969DA.toInt()
                    }
                    val tvBadge = TextView(act).apply {
                        text = when (item.originGroup) {
                            "project1" -> if (item.kind == "op") "project1 • op [${item.moduleName}]" else "project1 [${item.moduleName}]"
                            "patch" -> "patch [${item.moduleName}]"
                            else -> "stdlib [${item.moduleName}]"
                        }
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                        typeface = boldMonoTypeface
                        setTextColor(badgeColor)
                        setPadding(dp(6f), 0, 0, 0)
                    }
                    topRow.addView(tvSig)
                    topRow.addView(tvBadge)
                    rowCard.addView(topRow)

                    val tvDesc = TextView(act).apply {
                        text = item.shortDescription
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTextColor(secondaryText)
                        maxLines = 1
                        setPadding(0, dp(1f), 0, 0)
                    }
                    rowCard.addView(tvDesc)
                    suggListContainer.addView(rowCard)
                }
            }

            val (tLeft, tWidth, tTop) = resolveTargetBounds()
            updateVerticalLayoutForKeyboard(tLeft, tWidth, tTop)

            if (animateRows && suggListContainer.childCount > 0) {
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 320L
                    interpolator = LinearInterpolator()
                    addUpdateListener { a ->
                        val f = a.animatedValue as Float
                        val t = f * 0.45
                        val pulse = (Math.exp(-7.5 * t) * Math.sin(t * 22.0)).toFloat()
                        val spring = (Math.exp(-7.5 * t) * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                        suggListContainer.translationY = (6f * density) * spring
                        suggListContainer.scaleY = 1f + 0.015f * pulse
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            suggListContainer.translationY = 0f
                            suggListContainer.scaleY = 1f
                        }
                    })
                    start()
                    searchAnimators.add(this)
                }
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                activeSearchQuery = q
                renderFilteredItems(dark, force = true)
                populateSuggestions(q, animateRows = true)
            }
        })

        etSearch.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                val topMatch = queryCatalogSuggestions(etSearch.text?.toString().orEmpty(), limit = 1).firstOrNull()
                if (topMatch != null && !etSearch.text.isNullOrBlank()) {
                    act.onCatalogItemClicked(topMatch)
                }
                dismissFunctionSearch()
                true
            } else false
        }

        // Listen for virtual keyboard (IME) insets & global layout changes so the search bar is NEVER hidden behind the keyboard
        ViewCompat.setOnApplyWindowInsetsListener(overlay) { _, windowInsets ->
            val (tLeft, tWidth, tTop) = resolveTargetBounds()
            updateVerticalLayoutForKeyboard(tLeft, tWidth, tTop)
            windowInsets
        }

        val globalListener = ViewTreeObserver.OnGlobalLayoutListener {
            if (searchOverlay !== overlay || !isAdded) return@OnGlobalLayoutListener
            val curIme = computeImeBottomPx()
            if (curIme != lastKnownImeBottom) {
                val (tLeft, tWidth, tTop) = resolveTargetBounds()
                updateVerticalLayoutForKeyboard(tLeft, tWidth, tTop)
            }
        }
        searchLayoutListener = globalListener
        overlay.viewTreeObserver.addOnGlobalLayoutListener(globalListener)

        fun startHorizontalExpandPhysics() {
            if (searchOverlay !== overlay) return
            populateSuggestions(activeSearchQuery, animateRows = false)

            val rootLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationInWindow(anchorLoc)
            val (targetLeft, targetWidth, naturalRowTop) = resolveTargetBounds()

            val startWidth = anchor.width.takeIf { it > 0 } ?: dp(38f)
            val startLeft = (anchorLoc[0] - rootLoc[0]).coerceIn(targetLeft, (targetLeft + targetWidth - startWidth).coerceAtLeast(targetLeft))

            updateVerticalLayoutForKeyboard(targetLeft, targetWidth, naturalRowTop)

            val barLp = searchBarCard.layoutParams as FrameLayout.LayoutParams
            barLp.leftMargin = startLeft
            barLp.width = startWidth
            searchBarCard.layoutParams = barLp
            searchBarCard.visibility = View.VISIBLE
            suggestionsPanel.visibility = View.VISIBLE
            suggestionsPanel.pivotX = targetWidth / 2f
            suggestionsPanel.pivotY = 0f

            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 440L
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    val t = f * 0.48
                    val decay = Math.exp(-7.5 * t)
                    val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                    val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                    val expandProgress = 1f - springFactor

                    val curLeft = (startLeft + (targetLeft - startLeft) * expandProgress).toInt()
                    val curW = (startWidth + (targetWidth - startWidth) * expandProgress).toInt().coerceAtLeast(dp(38f))

                    val lp = searchBarCard.layoutParams as FrameLayout.LayoutParams
                    lp.leftMargin = curLeft
                    lp.width = curW
                    searchBarCard.layoutParams = lp
                    searchBarCard.scaleY = 1f + 0.045f * pulse
                    searchBarCard.alpha = (f / 0.18f).coerceIn(0f, 1f)

                    val suggScale = (1.0 - 0.32 * Math.exp(-4.0 * f) * Math.cos(f * 3.0 * Math.PI)).toFloat()
                    suggestionsPanel.scaleX = suggScale
                    suggestionsPanel.scaleY = suggScale
                    suggestionsPanel.alpha = (f / 0.24f).coerceIn(0f, 1f)
                    suggestionsPanel.translationY = (-10f * density) * (1f - f)

                    val bf = (f / 0.35f).coerceIn(0f, 1f)
                    val easedB = 1f - (1f - bf) * (1f - bf)
                    searchScrim.alpha = easedB
                    if (useLiveSearchBlur) {
                        act.setCalculatorLiveBlur(14f * density * easedB)
                    } else {
                        frostView?.alpha = 0.92f * easedB
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        isEntranceRunning = false
                        searchBarCard.scaleY = 1f
                        searchBarCard.alpha = 1f
                        suggestionsPanel.scaleX = 1f
                        suggestionsPanel.scaleY = 1f
                        suggestionsPanel.translationY = 0f
                        suggestionsPanel.alpha = 1f
                        val (tL, tW, tT) = resolveTargetBounds()
                        updateVerticalLayoutForKeyboard(tL, tW, tT)
                    }
                })
                start()
            }
            searchAnimators.add(anim)

            etSearch.requestFocus()
            etSearch.post {
                runCatching {
                    val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }

        if (rootFrame.width > 0 && anchor.width > 0) {
            startHorizontalExpandPhysics()
        } else {
            overlay.post { startHorizontalExpandPhysics() }
        }
    }

    private fun hideSoftKeyboard(view: View?) {
        val ctx = context ?: return
        val target = view ?: return
        runCatching {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(target.windowToken, 0)
        }
    }

    /** Collapses the search bar horizontally back toward the lens icon and fades out the frost blur. */
    private fun dismissFunctionSearch() {
        searchAnimators.forEach { it.cancel() }
        searchAnimators.clear()
        hideSoftKeyboard(searchEditText)
        searchEditText = null

        val overlay = searchOverlay ?: return
        searchOverlay = null
        searchLayoutListener?.let { l ->
            if (overlay.viewTreeObserver.isAlive) overlay.viewTreeObserver.removeOnGlobalLayoutListener(l)
        }
        searchLayoutListener = null

        val dark = (activity as? MainActivity)?.isDarkMode ?: false
        updateTopButtonsAppearance(dark)

        val anchor = btnSearchToggle
        val rootFrame = (activity as? MainActivity)?.binding?.rootFrame
        val barCard = overlay.getChildAt(overlay.childCount - 1)
        val suggCard = if (overlay.childCount >= 2) overlay.getChildAt(overlay.childCount - 2) else null

        val actMain = activity as? MainActivity
        val density = resources.displayMetrics.density
        if (actMain != null && Frost.isLiveBlurSupported()) {
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 180L
                interpolator = AccelerateInterpolator(0.85f)
                addUpdateListener { a ->
                    actMain.setCalculatorLiveBlur(14f * density * (a.animatedValue as Float))
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        actMain.clearCalculatorLiveBlur()
                    }
                })
                start()
            }
        }
        for (i in 0 until (overlay.childCount - 2).coerceAtLeast(0)) {
            overlay.getChildAt(i)?.animate()?.alpha(0f)?.setDuration(180L)?.start()
        }
        suggCard?.animate()
            ?.scaleX(0.72f)?.scaleY(0.72f)?.alpha(0f)
            ?.setDuration(175L)
            ?.setInterpolator(AccelerateInterpolator(0.85f))
            ?.start()

        if (barCard != null && anchor != null && rootFrame != null && barCard.width > 0) {
            val rootLoc = IntArray(2)
            val anchorLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)
            anchor.getLocationInWindow(anchorLoc)
            val lp = barCard.layoutParams as FrameLayout.LayoutParams
            val startLeft = lp.leftMargin
            val startW = barCard.width
            val endLeft = anchorLoc[0] - rootLoc[0]
            val endW = anchor.width.coerceAtLeast(1)

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 190L
                interpolator = AccelerateInterpolator(0.85f)
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    lp.leftMargin = (startLeft + (endLeft - startLeft) * f).toInt()
                    lp.width = (startW + (endW - startW) * f).toInt().coerceAtLeast(endW)
                    barCard.layoutParams = lp
                    barCard.alpha = 1f - f
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        (overlay.parent as? FrameLayout)?.removeView(overlay)
                    }
                })
                start()
            }
        } else {
            (overlay.parent as? FrameLayout)?.removeView(overlay)
        }
    }

    /** Toggles the frosted-glass filter dropdown menu with damped-spring physics. */
    private fun toggleFilterDropdown(anchor: View) {
        if (filterDropdownOverlay != null) {
            dismissFilterDropdown()
        } else {
            if (helperPadOverlay != null) dismissHelperPad()
            if (searchOverlay != null) dismissFunctionSearch()
            showFilterDropdown(anchor)
        }
    }

    /**
     * Drops down a frost-blurred filter selection menu anchored to [anchor] (`btnFilterDropdown`)
     * with damped-spring entrance (`e⁻⁴ᶠ · cos(3πf)`) and exit animations. Selecting a filter
     * triggers a directional damped-spring transition on the function list.
     */
    private fun showFilterDropdown(anchor: View) {
        val act = activity as? MainActivity ?: return
        val rootFrame = act.binding.rootFrame
        act.dismissButtonPopup()
        filterDropdownAnimators.forEach { it.cancel() }
        filterDropdownAnimators.clear()
        filterDropdownOverlay?.let { (it.parent as? FrameLayout)?.removeView(it) }
        filterDropdownOverlay = null

        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        val dark = act.isDarkMode
        val panelBg = if (dark) "#1F262E" else "#F7FAFD"
        val strokeColInt = act.currentThemePalette(dark).accent

        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 13f * density
                setColor(Color.parseColor(panelBg))
                setStroke((1.2f * density).toInt().coerceAtLeast(1), strokeColInt)
            }
            elevation = 12f * density
            setPadding(dp(10f), dp(9f), dp(10f), dp(8f))
            isClickable = true
            isFocusable = true
            visibility = View.INVISIBLE
        }

        val itemWidthDp = maxOf(176f, (anchor.width / density) - 16f)
        for ((idx, pair) in filterOptions.withIndex()) {
            val (filterKey, label) = pair
            val count = countForFilter(filterKey)
            val isSelected = (filterKey == activeFilter)
            val optionBtn = NeumorphicKeyView(act).apply {
                text = if (isSelected) "✓  $label  ($count)" else "$label  ($count)"
                textSize = 11.4f
                cornerRadiusDp = 9.5f
                shadowPadDp = 2.0f
                isAccentKey = isSelected
                isDarkThemeMode = dark
                layoutParams = LinearLayout.LayoutParams(dp(itemWidthDp), dp(32f)).apply {
                    if (idx < filterOptions.lastIndex) {
                        bottomMargin = dp(4f)
                    }
                }
                setOnClickListener {
                    pulseRow(this)
                    val prevIdx = filterOptions.indexOfFirst { it.first == activeFilter }.coerceAtLeast(0)
                    val newIdx = idx
                    val dist = kotlin.math.abs(newIdx - prevIdx).coerceIn(1, 4)
                    val dir = if (newIdx >= prevIdx) 1 else -1
                    activeFilter = filterKey
                    val curDark = (this@FunctionCatalogFragment.activity as? MainActivity)?.isDarkMode ?: false
                    updateTopButtonsAppearance(curDark)
                    btnFilterDropdown?.let { pulseRow(it) }
                    renderFilteredItems(
                        isDark = curDark,
                        force = true,
                        animateTransition = true,
                        transitionDir = dir,
                        transitionDist = dist
                    )
                    dismissFilterDropdown()
                }
            }
            panel.addView(optionBtn)
        }

        val overlay = FrameLayout(act).apply {
            elevation = 48f * density
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismissFilterDropdown() }
        }
        val frostView = ImageView(act).apply {
            setImageBitmap(Frost.frozenBackdrop(rootFrame, downscale = 6, radius = 6))
            scaleType = ImageView.ScaleType.FIT_XY
            alpha = 0f
        }
        overlay.addView(
            frostView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        rootFrame.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        filterDropdownOverlay = overlay

        fun positionAndAnimateDropdown() {
            if (filterDropdownOverlay !== overlay) return
            val rootW = if (rootFrame.width > 0) rootFrame.width else resources.displayMetrics.widthPixels
            val rootH = if (rootFrame.height > 0) rootFrame.height else resources.displayMetrics.heightPixels
            val rootLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationInWindow(anchorLoc)
            val layerPad = dp(12f)
            panel.measure(
                View.MeasureSpec.makeMeasureSpec((rootW - 2 * layerPad).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec((rootH - 2 * layerPad).coerceAtLeast(1), View.MeasureSpec.AT_MOST)
            )
            val bw = panel.measuredWidth
            val bh = panel.measuredHeight
            val anchorCx = anchorLoc[0] + anchor.width / 2 - rootLoc[0]
            val anchorTop = anchorLoc[1] - rootLoc[1]
            val anchorBottom = anchorTop + anchor.height
            val showBelow = anchorBottom + bh + layerPad <= rootH - layerPad
            val rawY = if (showBelow) anchorBottom + dp(6f) else anchorTop - bh - dp(6f)
            val maxTop = (rootH - bh - layerPad).coerceAtLeast(layerPad)
            val y = rawY.coerceIn(layerPad, maxTop)
            val maxLeft = (rootW - bw - layerPad).coerceAtLeast(layerPad)
            val x = (anchorCx - bw / 2).coerceIn(layerPad, maxLeft)
            (panel.layoutParams as FrameLayout.LayoutParams).apply {
                width = bw
                leftMargin = x
                topMargin = y
            }
            panel.requestLayout()
            panel.visibility = View.VISIBLE
            panel.pivotX = bw / 2f
            panel.pivotY = if (showBelow) 0f else bh.toFloat()
            panel.translationY = if (showBelow) -12f * density else 12f * density
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 430L
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    val decay = Math.exp(-4.0 * f)
                    val scale = (1.0 - 0.45 * decay * Math.cos(f * 3.0 * Math.PI)).toFloat()
                    panel.scaleX = scale
                    panel.scaleY = scale
                    panel.alpha = (f / 0.22f).coerceIn(0f, 1f)
                    panel.translationY = (if (showBelow) -12f * density else 12f * density) * (1f - f)
                    val bf = (f / 0.62f).coerceIn(0f, 1f); val eased = 1f - (1f - bf) * (1f - bf); frostView.alpha = 0.92f * eased; Frost.setLiveBlurRadius(act.binding.winterFrostView, 12f * density * eased)
                }
                start()
                filterDropdownAnimators.add(this)
            }
        }
        if (rootFrame.width > 0 && anchor.width > 0) {
            positionAndAnimateDropdown()
        } else {
            overlay.post { positionAndAnimateDropdown() }
        }
    }

    /** Collapses the filter dropdown menu with damped-spring shrink and frost fade-out. */
    private fun dismissFilterDropdown() {
        filterDropdownAnimators.forEach { it.cancel() }
        filterDropdownAnimators.clear()
        val frostBg = (activity as? MainActivity)?.binding?.winterFrostView
        val density = resources.displayMetrics.density
        if (frostBg != null && Frost.isLiveBlurSupported()) {
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 170L
                interpolator = AccelerateInterpolator(0.8f)
                addUpdateListener { a ->
                    Frost.setLiveBlurRadius(frostBg, 12f * density * (a.animatedValue as Float))
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        Frost.clearLiveBlur(frostBg)
                    }
                })
                start()
                filterDropdownAnimators.add(this)
            }
        } else {
            Frost.clearLiveBlur(frostBg)
        }
        filterDropdownOverlay?.let { overlay ->
            filterDropdownOverlay = null
            for (i in 0 until overlay.childCount - 1) {
                overlay.getChildAt(i).animate().alpha(0f).setDuration(170L).start()
            }
            val panel = overlay.getChildAt(overlay.childCount - 1)
            if (panel != null) {
                panel.animate()
                    .scaleX(0.62f).scaleY(0.62f).alpha(0f)
                    .setDuration(170L)
                    .setInterpolator(AccelerateInterpolator(0.8f))
                    .withEndAction { (overlay.parent as? FrameLayout)?.removeView(overlay) }
                    .start()
            } else {
                (overlay.parent as? FrameLayout)?.removeView(overlay)
            }
        }
    }

    /** Opens the quick numeric pad if closed, closes it if open. */
    private fun toggleHelperPad(anchor: View) {
        if (helperPadOverlay != null) {
            dismissHelperPad()
        } else {
            if (filterDropdownOverlay != null) dismissFilterDropdown()
            if (searchOverlay != null) dismissFunctionSearch()
            showHelperPad(anchor)
        }
    }

    /**
     * Drops down a small frost-blurred button window anchored to [anchor] (the `0-9` toggle):
     * digits 1–9 (3×3 grid), decimal dot, parameter comma, a smart `( )` bracket key, a `0` key
     * and an accent equals key.
     */
    private fun showHelperPad(anchor: View) {
        val act = activity as? MainActivity ?: return
        val rootFrame = act.binding.rootFrame
        act.dismissButtonPopup()
        padAnimators.forEach { it.cancel() }
        padAnimators.clear()
        helperPadOverlay?.let { (it.parent as? FrameLayout)?.removeView(it) }
        helperPadOverlay = null

        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        val dark = act.isDarkMode
        val panelBg = if (dark) "#1F262E" else "#F7FAFD"
        val activePal = act.currentThemePalette(dark)
        val strokeColInt = activePal.accent

        fun makeKey(label: String, role: KeyRole, widthDp: Float, onClick: () -> Unit): NeumorphicKeyView {
            val key = NeumorphicKeyView(act)
            key.text = label
            key.textSize = if (label.length > 1) 12.5f else 15f
            key.cornerRadiusDp = 8.5f
            key.shadowPadDp = 2.0f
            key.keyRole = role
            key.isDarkThemeMode = dark
            key.themePalette = activePal
            key.layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(40f)).apply {
                marginStart = dp(2f)
                marginEnd = dp(2f)
                topMargin = dp(2f)
                bottomMargin = dp(2f)
            }
            key.setOnClickListener {
                pulseRow(key)
                onClick()
            }
            key.setOnLongClickListener { true }
            key.holdListener = { held ->
                if (held) act.showButtonPopup(key, act.keyDescriptionFor(label))
                else act.dismissButtonPopup()
            }
            return key
        }

        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 13f * density
                setColor(Color.parseColor(panelBg))
                setStroke((1.2f * density).toInt().coerceAtLeast(1), strokeColInt)
            }
            elevation = 12f * density
            setPadding(dp(9f), dp(9f), dp(9f), dp(8f))
            isClickable = true
            isFocusable = true
            visibility = View.INVISIBLE
        }

        val rowsGrid = listOf(
            listOf("7", "8", "9", "⌫"),
            listOf("4", "5", "6", "( )"),
            listOf("1", "2", "3", ","),
            listOf("0", ".", "AC", "=")
        )
        rowsGrid.forEachIndexed { rowIdx, row ->
            val rowLayout = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (label in row) {
                val role = when (label) {
                    "=" -> KeyRole.PRIMARY_EQUALS
                    "⌫", "( )", "AC" -> KeyRole.UTILITY
                    else -> KeyRole.DIGIT
                }
                rowLayout.addView(makeKey(label, role, 46f) {
                    when (label) {
                        "( )" -> act.onSmartBracketClicked()
                        "=" -> {
                            act.onKeyClicked("=")
                            dismissHelperPad()
                        }
                        else -> act.onKeyClicked(label)
                    }
                })
            }
            panel.addView(
                rowLayout,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (rowIdx < rowsGrid.lastIndex) bottomMargin = dp(2f) }
            )
        }

        val overlay = FrameLayout(act).apply {
            elevation = 48f * density
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismissHelperPad() }
        }
        val frostView = createFrostedBackdropWithDisplayCutout(act, rootFrame, dp)
        if (frostView != null) {
            overlay.addView(
                frostView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        rootFrame.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        helperPadOverlay = overlay
        btnPadToggle?.isAccentKey = true

        fun positionAndAnimatePanel() {
            if (helperPadOverlay !== overlay) return
            val rootW = if (rootFrame.width > 0) rootFrame.width else resources.displayMetrics.widthPixels
            val rootH = if (rootFrame.height > 0) rootFrame.height else resources.displayMetrics.heightPixels
            val rootLoc = IntArray(2)
            rootFrame.getLocationInWindow(rootLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationInWindow(anchorLoc)
            val layerPad = dp(12f)
            panel.measure(
                View.MeasureSpec.makeMeasureSpec((rootW - 2 * layerPad).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec((rootH - 2 * layerPad).coerceAtLeast(1), View.MeasureSpec.AT_MOST)
            )
            val bw = panel.measuredWidth
            val bh = panel.measuredHeight
            val anchorCx = anchorLoc[0] + anchor.width / 2 - rootLoc[0]
            val anchorTop = anchorLoc[1] - rootLoc[1]
            val anchorBottom = anchorTop + anchor.height
            val showBelow = anchorBottom + bh + layerPad <= rootH - layerPad
            val rawY = if (showBelow) anchorBottom + dp(6f) else anchorTop - bh - dp(6f)
            val maxTop = (rootH - bh - layerPad).coerceAtLeast(layerPad)
            val y = rawY.coerceIn(layerPad, maxTop)
            val maxLeft = (rootW - bw - layerPad).coerceAtLeast(layerPad)
            val x = (anchorCx - bw / 2).coerceIn(layerPad, maxLeft)
            (panel.layoutParams as FrameLayout.LayoutParams).apply {
                width = bw
                leftMargin = x
                topMargin = y
            }
            panel.requestLayout()
            panel.visibility = View.VISIBLE
            panel.pivotX = bw / 2f
            panel.pivotY = if (showBelow) 0f else bh.toFloat()
            panel.translationY = if (showBelow) -12f * density else 12f * density
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 430L
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    val decay = Math.exp(-4.0 * f)
                    val scale = (1.0 - 0.45 * decay * Math.cos(f * 3.0 * Math.PI)).toFloat()
                    panel.scaleX = scale
                    panel.scaleY = scale
                    panel.alpha = (f / 0.22f).coerceIn(0f, 1f)
                    panel.translationY = (if (showBelow) -12f * density else 12f * density) * (1f - f)
                    val bf = (f / 0.62f).coerceIn(0f, 1f); val eased = 1f - (1f - bf) * (1f - bf); frostView?.alpha = 0.92f * eased; Frost.setLiveBlurRadius(act.binding.winterFrostView, 12f * density * eased)
                }
                start()
                padAnimators.add(this)
            }
        }
        if (rootFrame.width > 0 && anchor.width > 0) {
            positionAndAnimatePanel()
        } else {
            overlay.post { positionAndAnimatePanel() }
        }
    }

    /** Collapses the quick numeric pad: frost fades + panel shrink, same recipe as the hold popups. */
    private fun dismissHelperPad() {
        padAnimators.forEach { it.cancel() }
        padAnimators.clear()
        btnPadToggle?.isAccentKey = false
        val frostBg = (activity as? MainActivity)?.binding?.winterFrostView
        val density = resources.displayMetrics.density
        if (frostBg != null && Frost.isLiveBlurSupported()) {
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 170L
                interpolator = AccelerateInterpolator(0.8f)
                addUpdateListener { a ->
                    Frost.setLiveBlurRadius(frostBg, 12f * density * (a.animatedValue as Float))
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        Frost.clearLiveBlur(frostBg)
                    }
                })
                start()
                padAnimators.add(this)
            }
        } else {
            Frost.clearLiveBlur(frostBg)
        }
        helperPadOverlay?.let { overlay ->
            helperPadOverlay = null
            for (i in 0 until overlay.childCount - 1) {
                overlay.getChildAt(i).animate().alpha(0f).setDuration(170L).start()
            }
            val panel = overlay.getChildAt(overlay.childCount - 1)
            if (panel != null) {
                panel.animate()
                    .scaleX(0.62f).scaleY(0.62f).alpha(0f)
                    .setDuration(170L)
                    .setInterpolator(AccelerateInterpolator(0.8f))
                    .withEndAction { (overlay.parent as? FrameLayout)?.removeView(overlay) }
                    .start()
            } else {
                (overlay.parent as? FrameLayout)?.removeView(overlay)
            }
        }
    }

    fun reloadCatalogFromEngine() {
        val ctx = context?.applicationContext ?: return
        MathEngineManager.worker.execute {
            val items = runCatching {
                MathEngineManager.collectCalculatorFunctionCatalog(ctx)
            }.getOrElse {
                runCatching { ensureBundledStdlibDocsLoaded(ctx) }.getOrDefault(emptyList())
            }
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                val changed = (items !== allItems && items != allItems)
                allItems = items
                val dark = (activity as? MainActivity)?.isDarkMode ?: false
                updateTopButtonsAppearance(dark)
                if (changed || lastRenderedItemsRef == null) {
                    renderFilteredItems(dark, force = true)
                }
            }
        }
    }

    fun onThemeChanged(isDark: Boolean) {
        if (lastRenderedDark == isDark) return
        dismissFilterDropdown()
        dismissHelperPad()
        dismissFunctionSearch()
        tvHeaderSubtitle?.setTextColor(
            (activity as? MainActivity)?.currentThemePalette(isDark)?.secondaryText
                ?: Color.parseColor(if (isDark) "#8E8E8E" else "#666666")
        )
        updateTopButtonsAppearance(isDark)
        renderFilteredItems(isDark, force = true)
    }

    private fun renderFilteredItems(
        isDark: Boolean,
        force: Boolean = false,
        animateTransition: Boolean = false,
        transitionDir: Int = 1,
        transitionDist: Int = 1
    ) {
        if (!force &&
            lastRenderedFilter == activeFilter &&
            lastRenderedSearch == activeSearchQuery &&
            lastRenderedDark == isDark &&
            lastRenderedItemsRef === allItems
        ) {
            return
        }
        lastRenderedFilter = activeFilter
        lastRenderedSearch = activeSearchQuery
        lastRenderedDark = isDark
        lastRenderedItemsRef = allItems

        val baseFiltered = when (activeFilter) {
            "PROJECT1" -> allItems.filter { it.originGroup == "project1" }
            "PATCH" -> allItems.filter { it.originGroup == "patch" }
            "STDLIB" -> allItems.filter { it.originGroup == "stdlib" }
            "OP" -> allItems.filter { it.kind == "op" }
            else -> allItems
        }

        val q = activeSearchQuery.trim()
        val filtered = if (q.isEmpty()) {
            baseFiltered
        } else {
            queryCatalogSuggestions(q, limit = 500)
        }

        val p1Count = allItems.count { it.originGroup == "project1" }
        val patchCount = allItems.count { it.originGroup == "patch" }
        val stdCount = allItems.count { it.originGroup == "stdlib" }
        tvHeaderSubtitle?.text = if (q.isEmpty()) {
            "${filtered.size} numerical items (project1: $p1Count • patches: $patchCount • stdlib: $stdCount) — Tap to insert, Hold for info"
        } else {
            "🔍 ${filtered.size} match${if (filtered.size == 1) "" else "es"} for \"$q\" — Tap to insert, Hold for info"
        }
        updateTopButtonsAppearance(isDark)

        adapter?.submitList(filtered, isDark)
        if (animateTransition) {
            recyclerView?.scrollToPosition(0)
            animateFilterListPhysics(transitionDir, transitionDist)
        }
    }

    /**
     * Animates the function list and subtitle bar with directional damped-spring physics
     * (`e^-7.5t · sin(22t)`) whenever a filter is applied from the filter dropdown menu.
     */
    private fun animateFilterListPhysics(direction: Int, distance: Int) {
        val rv = recyclerView ?: return
        val subtitle = tvHeaderSubtitle
        filterListAnimators.forEach { it.cancel() }
        filterListAnimators.clear()

        val clampedDist = distance.coerceIn(1, 4)
        val d = clampedDist.toFloat()
        val density = resources.displayMetrics.density
        val slideX = (22f + (d - 1f) * 10f) * density * direction
        val slideY = (14f + (d - 1f) * 4f) * density
        val scaleAmp = (0.026f + (d - 1f) * 0.008f)
        val dur = 460L + (clampedDist - 1) * 45L

        if (rv.width > 0) {
            rv.pivotX = rv.width / 2f
            rv.pivotY = rv.height * 0.25f
        }
        rv.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()

                rv.translationX = slideX * springFactor * 0.65f
                rv.translationY = slideY * springFactor
                val sc = 1f + scaleAmp * pulse
                rv.scaleX = sc
                rv.scaleY = sc
                rv.alpha = (0.35f + 0.65f * (f / 0.25f)).coerceIn(0f, 1f)

                subtitle?.translationX = slideX * springFactor * 0.4f
                subtitle?.alpha = (0.4f + 0.6f * (f / 0.22f)).coerceIn(0f, 1f)

                // Cascade damped-spring wave across currently visible row cards
                val childCount = rv.childCount
                for (i in 0 until childCount) {
                    val child = rv.getChildAt(i) ?: continue
                    val staggerF = ((f - i * 0.035f) / (1f - (i * 0.035f).coerceAtMost(0.35f))).coerceIn(0f, 1f)
                    val ct = staggerF * 0.48
                    val cDecay = Math.exp(-7.5 * ct)
                    val cSpring = (cDecay * (Math.cos(ct * 22.0) + (7.5 / 22.0) * Math.sin(ct * 22.0))).toFloat()
                    val cPulse = (cDecay * Math.sin(ct * 22.0)).toFloat()
                    child.translationX = slideX * 0.55f * cSpring
                    child.translationY = (10f * density) * cSpring
                    val cScale = 1f + 0.022f * cPulse
                    child.scaleX = cScale
                    child.scaleY = cScale
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    rv.translationX = 0f
                    rv.translationY = 0f
                    rv.scaleX = 1f
                    rv.scaleY = 1f
                    rv.alpha = 1f
                    rv.setLayerType(View.LAYER_TYPE_NONE, null)
                    subtitle?.translationX = 0f
                    subtitle?.alpha = 1f
                    for (i in 0 until rv.childCount) {
                        rv.getChildAt(i)?.apply {
                            translationX = 0f
                            translationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                        }
                    }
                }
            })
            start()
        }
        filterListAnimators.add(anim)
    }

    private inner class CatalogViewHolder(
        val rootCard: LinearLayout,
        val tvSig: TextView,
        val tvBadge: TextView,
        val tvDesc: TextView,
        val bgDrawable: GradientDrawable
    ) : RecyclerView.ViewHolder(rootCard) {
        var boundItem: CalculatorCatalogItem? = null
        var isHoldActive: Boolean = false
    }

    private inner class CatalogAdapter(
        private val density: Float,
        private var isDark: Boolean
    ) : RecyclerView.Adapter<CatalogViewHolder>() {

        private var items: List<CalculatorCatalogItem> = emptyList()

        fun submitList(newItems: List<CalculatorCatalogItem>, dark: Boolean) {
            this.items = newItems
            this.isDark = dark
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CatalogViewHolder {
            val ctx = parent.context
            val dp = { v: Float -> (v * density).toInt() }

            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11f * density
            }
            val rowCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5f) }
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = bg
                isClickable = true
                isFocusable = true
            }

            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val tvSig = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = boldMonoTypeface
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvBadge = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = boldMonoTypeface
                setPadding(dp(6f), dp(1f), 0, dp(1f))
            }

            topRow.addView(tvSig)
            topRow.addView(tvBadge)
            rowCard.addView(topRow)

            val tvDesc = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 2
                setPadding(0, dp(2f), 0, 0)
            }
            rowCard.addView(tvDesc)

            val holder = CatalogViewHolder(rowCard, tvSig, tvBadge, tvDesc, bg)

            rowCard.setOnClickListener {
                val item = holder.boundItem ?: return@setOnClickListener
                pulseRow(rowCard)
                (activity as? MainActivity)?.onCatalogItemClicked(item)
            }

            rowCard.setOnLongClickListener {
                val item = holder.boundItem ?: return@setOnLongClickListener false
                holder.isHoldActive = true
                rowCard.parent?.requestDisallowInterceptTouchEvent(true)
                (activity as? MainActivity)?.showButtonPopup(rowCard, item.richPopupText())
                true
            }

            rowCard.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        holder.isHoldActive = false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val act = activity as? MainActivity
                        if (holder.isHoldActive || act?.keyPopupOverlay != null) {
                            holder.isHoldActive = false
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            act?.dismissButtonPopup()
                        }
                    }
                }
                false
            }

            return holder
        }

        override fun onBindViewHolder(holder: CatalogViewHolder, position: Int) {
            val item = items[position]
            holder.boundItem = item
            val isProj1 = (item.originGroup == "project1")

            val pal = (activity as? MainActivity)?.currentThemePalette(isDark)
            val accent = pal?.accent ?: (if (isDark) 0xFF13959B.toInt() else 0xFFE58A7B.toInt())
            val rowBg = pal?.keySurface ?: (if (isDark) 0xFF292929.toInt() else 0xFFECECEC.toInt())
            val proj1RowBg = blendTint(rowBg, accent, if (isDark) 0.22f else 0.14f)
            val strokeColor = pal?.studioStroke ?: (if (isDark) 0xFF3C3C3C.toInt() else 0xFFD6D6D6.toInt())
            val proj1Stroke = accent
            val primaryText = pal?.primaryText ?: (if (isDark) 0xFFEAEAEA.toInt() else 0xFF2B2B2B.toInt())
            val secondaryText = pal?.secondaryText ?: (if (isDark) 0xFF9A9A9A.toInt() else 0xFF626262.toInt())

            val badgeColor = when {
                item.originGroup == "project1" -> accent
                item.originGroup == "patch" -> if (isDark) 0xFFDCDCAA.toInt() else 0xFF9A6700.toInt()
                item.kind == "op" -> if (isDark) 0xFFC586C0.toInt() else 0xFF8250DF.toInt()
                else -> if (isDark) 0xFF569CD6.toInt() else 0xFF0969DA.toInt()
            }

            holder.bgDrawable.setColor(if (isProj1) proj1RowBg else rowBg)
            holder.bgDrawable.setStroke(
                ((if (isProj1) 1.3f else 1f) * density).toInt().coerceAtLeast(1),
                if (isProj1) proj1Stroke else strokeColor
            )

            holder.tvSig.text = item.signature
            holder.tvSig.setTextColor(primaryText)

            holder.tvBadge.text = when (item.originGroup) {
                "project1" -> if (item.kind == "op") "project1 • op [${item.moduleName}]" else "project1 [${item.moduleName}]"
                "patch" -> "patch [${item.moduleName}]"
                else -> "stdlib [${item.moduleName}]"
            }
            holder.tvBadge.setTextColor(badgeColor)

            holder.tvDesc.text = item.shortDescription
            holder.tvDesc.setTextColor(secondaryText)
        }
    }

    private fun pulseRow(view: View) {
        if (view.width > 0) {
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
        }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320L
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val t = f * 0.45
                val pulse = (Math.exp(-7.5 * t) * Math.sin(t * 22.0)).toFloat()
                view.scaleX = 1f + 0.03f * pulse
                view.scaleY = 1f + 0.03f * pulse
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.scaleX = 1f
                    view.scaleY = 1f
                }
            })
            start()
        }
    }

    fun springSettle(direction: Int, distance: Int = 1) {
        val root = outerLayout ?: return
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()

        val clampedDist = distance.coerceIn(1, 4)
        val d = clampedDist.toFloat()
        val density = resources.displayMetrics.density
        val slidePx = (8f + (d - 1f) * 8f) * density * direction
        root.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L + (clampedDist - 1) * 40L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val springFactor = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                root.translationX = slidePx * springFactor * 0.35f
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.translationX = 0f
                    root.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            start()
            wobbleAnimators.add(this)
        }
    }

    fun wobbleRound(cx: Float, cy: Float, maxRadius: Float, revealDurationMs: Long) {
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()
        val root = outerLayout ?: return
        if (!root.isShown || root.width == 0 || root.height == 0) return
        val speed = maxRadius / revealDurationMs
        val loc = IntArray(2)
        root.getLocationInWindow(loc)
        val vx = loc[0] + root.width / 2f
        val vy = loc[1] + root.height / 2f
        val dist = hypot((vx - cx).toDouble(), (vy - cy).toDouble()).toFloat()
        val proximity = 1f - (dist / maxRadius).coerceIn(0f, 1f)
        val bump = 0.012f + 0.02f * proximity
        val delay = (dist / speed).toLong().coerceAtMost(revealDurationMs - 40)
        root.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay
            duration = 440L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val pulse = (Math.exp(-7.5 * t) * Math.sin(t * 22.0)).toFloat()
                root.scaleX = 1f + bump * pulse
                root.scaleY = 1f + bump * pulse
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    root.scaleX = 1f
                    root.scaleY = 1f
                    root.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            start()
            wobbleAnimators.add(this)
        }
    }

    override fun onDestroyView() {
        (activity as? MainActivity)?.clearCalculatorLiveBlur()
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()
        filterListAnimators.forEach { it.cancel() }
        filterListAnimators.clear()
        dismissFilterDropdown()
        dismissHelperPad()
        dismissFunctionSearch()
        btnFilterDropdown = null
        btnSearchToggle = null
        btnPadToggle = null
        topControlsRowView = null
        recyclerView?.adapter = null
        recyclerView = null
        adapter = null
        outerLayout = null
        tvHeaderSubtitle = null
        super.onDestroyView()
    }
}

/**
 * Blends [tint] into [base] by [ratio] (0 = base, 1 = tint) and returns an opaque
 * colour, used to derive an accent-tinted row background from a palette surface.
 */
private fun blendTint(base: Int, tint: Int, ratio: Float): Int {
    val r = ratio.coerceIn(0f, 1f)
    val inv = 1f - r
    return Color.rgb(
        (Color.red(base) * inv + Color.red(tint) * r).toInt().coerceIn(0, 255),
        (Color.green(base) * inv + Color.green(tint) * r).toInt().coerceIn(0, 255),
        (Color.blue(base) * inv + Color.blue(tint) * r).toInt().coerceIn(0, 255)
    )
}
