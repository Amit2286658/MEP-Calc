package com.amitutilitysoft.mepcalc

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale
import kotlin.math.hypot

/**
 * Tab 5 (6th tab): Full-Engine Currency Converter (`From` -> `To`).
 *
 * Exposes all 55+ currencies supported by `CurrencyConverter` and the C11 Math Engine's
 * `@currency_convert` / `into` patch matrix.
 */
class CurrencyFragment : Fragment() {

    private var mainContent: LinearLayout? = null
    private var tvRateStatus: TextView? = null
    private var tvCallInfo: TextView? = null

    private var fromCard: LinearLayout? = null
    private var tvFromLabel: TextView? = null
    private var tvFromCode: TextView? = null
    private var tvFromSymbolChip: TextView? = null
    private var tvFromName: TextView? = null

    private var btnSwap: NeumorphicKeyView? = null
    private var swapSpinAnimator: ValueAnimator? = null

    private var toCard: LinearLayout? = null
    private var tvToLabel: TextView? = null
    private var tvToCode: TextView? = null
    private var tvToSymbolChip: TextView? = null
    private var tvToName: TextView? = null

    private var fromYearCard: LinearLayout? = null
    private var fromMonthCard: LinearLayout? = null
    private var toYearCard: LinearLayout? = null
    private var toMonthCard: LinearLayout? = null
    private var tvFromYear: TextView? = null
    private var tvFromMonth: TextView? = null
    private var tvToYear: TextView? = null
    private var tvToMonth: TextView? = null
    private var tvYearArrow: TextView? = null

    private var resultsCard: LinearLayout? = null
    private var tvRealHeadline: TextView? = null
    private var sparklineView: RealTermsSparklineView? = null
    private var tvRealCaption: TextView? = null
    private var tvInflationDetail: TextView? = null
    private var tvDataStatus: TextView? = null
    private var headlineAnimator: ValueAnimator? = null
    private var lastHeadlinePct: Double? = null
    private var lastHeadlineColor: Int? = null
    private var lastFullDataStatus: String = ""
    private var lastFullCaption: String = ""
    private var lastFullFromYm: Int = 0

    private var btnKeypadToggle: NeumorphicKeyView? = null
    private var keypadOverlay: FrameLayout? = null
    private var keypadLiveBlurActive: Boolean = false
    private val keypadAnimators = mutableListOf<ValueAnimator>()

    private var btnInsert: NeumorphicKeyView? = null
    private var btnEquals: NeumorphicKeyView? = null
    private var tvInsertLabel: TextView? = null

    /**
     * Span of the `convert_fx(...)` call placed by the Insert_fx button. While the span
     * still points at a complete call, changing the From/To currency or year pickers
     * rewrites its arguments in place; the amount the user types is preserved.
     */
    private var insertedFxRange: IntRange? = null
    private var insertedFxSelectionKey: String? = null
    private var syncingInsertedCall = false

    private var fromCode: String = "USD"
    private var toCode: String = "INR"

    private var fromYear: Int = 2016
    private var fromMonth: Int = 1
    private var toYear: Int = 2026
    private var toMonth: Int = 1

    /** Guards against stale async CPI/engine results after a fast pair or year change. */
    private var realTermsGeneration = 0
    private var lastRealTermsKey: String? = null

    private var pickerOverlay: FrameLayout? = null
    private var pickerModal: View? = null
    private var pickerList: RecyclerView? = null
    private var pickerAnimator: ValueAnimator? = null
    /** True when the active picker uses live API 31+ RenderEffect blur. */
    private var pickerLiveBlurActive = false
    /** True between [dismissPicker] and the end of the shrink animation. */
    private var pickerClosing = false
    private val wobbleAnimators = mutableListOf<ValueAnimator>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val activity = requireActivity() as MainActivity
        val prefs = ctx.getSharedPreferences("mep_calc_prefs", Context.MODE_PRIVATE)
        fromCode = prefs.getString("ccy_from", "USD") ?: "USD"
        toCode = prefs.getString("ccy_to", "INR") ?: "INR"

        val nowCal = java.util.Calendar.getInstance()
        val thisYear = nowCal.get(java.util.Calendar.YEAR)
        val thisMonth = nowCal.get(java.util.Calendar.MONTH) + 1
        // Default end date is the previous month (IMF monthly CPI lags by ~1 month).
        val defaultToYear = if (thisMonth > 1) thisYear else (thisYear - 1).coerceAtLeast(1961)
        val defaultToMonth = if (thisMonth > 1) thisMonth - 1 else 12
        val defaultFromYear = (defaultToYear - 10).coerceAtLeast(1960)
        val defaultFromMonth = defaultToMonth

        fromYear = prefs.getInt("ccy_year_from", defaultFromYear).coerceIn(1960, thisYear)
        fromMonth = prefs.getInt("ccy_month_from", defaultFromMonth).coerceIn(1, if (fromYear == thisYear) thisMonth else 12)
        toYear = prefs.getInt("ccy_year_to", defaultToYear).coerceIn(1960, thisYear)
        toMonth = prefs.getInt("ccy_month_to", defaultToMonth).coerceIn(1, if (toYear == thisYear) thisMonth else 12)
        if (InflationProvider.packYearMonth(toYear, toMonth) < InflationProvider.packYearMonth(fromYear, fromMonth)) {
            toYear = fromYear
            toMonth = fromMonth
        }

        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val root = FrameLayout(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(2f))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainContent = content

        // 1. Header: live rate/provider pill on the LEFT, compact keypad dropdown on the RIGHT.
        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
                bottomMargin = dp(6f)
            }
        }
        tvRateStatus = TextView(ctx).apply {
            textSize = 11.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                text = "Refreshing rates…"
                CurrencyConverter.refreshRatesAsync { _, _ ->
                    view?.post { updatePreviewAndRate() }
                }
            }
        }
        btnKeypadToggle = NeumorphicKeyView(ctx).apply {
            text = "\u2328"
            textSize = 15f
            cornerRadiusDp = 10.5f
            shadowPadDp = 2.2f
            isAccentKey = false
            isDarkThemeMode = activity.isDarkMode
            themePalette = activity.currentThemePalette(activity.isDarkMode)
            contentDescription = "Show numeric keypad"
            layoutParams = LinearLayout.LayoutParams(dp(42f), dp(32f)).apply {
                marginStart = dp(6f)
            }
            setOnClickListener {
                activity.displaySpringPulse(this, 0.08f)
                toggleKeypadDropdown(this)
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (held) activity.showButtonPopup(this, "Keypad — drops down the numeric pad for the conversion amount.")
                else activity.dismissButtonPopup()
            }
        }
        headerRow.addView(tvRateStatus)
        headerRow.addView(btnKeypadToggle)
        content.addView(headerRow)

        // 2. From <-> To selector row (unchanged).
        val pairRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
                bottomMargin = dp(6f)
            }
        }

        fromCard = buildCurrencySelectorCard(ctx, dp, "FROM") { openCurrencyPicker(isFrom = true) }.also { card ->
            tvFromLabel = card.getChildAt(0) as TextView
            val codeRow = card.getChildAt(1) as LinearLayout
            tvFromCode = codeRow.getChildAt(0) as TextView
            tvFromSymbolChip = codeRow.getChildAt(1) as TextView
            tvFromName = card.getChildAt(2) as TextView
        }
        btnSwap = NeumorphicKeyView(ctx).apply {
            text = "\u21C4"
            textSize = 18f
            keyRole = KeyRole.OPERATOR
            cornerRadiusDp = 12f
            isDarkThemeMode = activity.isDarkMode
            themePalette = activity.currentThemePalette(activity.isDarkMode)
            layoutParams = LinearLayout.LayoutParams(dp(48f), dp(54f)).apply {
                marginStart = dp(6f)
                marginEnd = dp(6f)
            }
            setOnClickListener {
                val tmp = fromCode
                fromCode = toCode
                toCode = tmp
                savePairPrefs(ctx)
                syncInsertedFxCall()
                updatePairCards()
                updatePreviewAndRate()
                scheduleRealTermsRefresh(force = true)
                animateSwapChoreography(dp)
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (held) activity.showButtonPopup(this, "Swap currencies — reverses From and To currencies.")
                else activity.dismissButtonPopup()
            }
        }
        toCard = buildCurrencySelectorCard(ctx, dp, "TO") { openCurrencyPicker(isFrom = false) }.also { card ->
            tvToLabel = card.getChildAt(0) as TextView
            val codeRow = card.getChildAt(1) as LinearLayout
            tvToCode = codeRow.getChildAt(0) as TextView
            tvToSymbolChip = codeRow.getChildAt(1) as TextView
            tvToName = card.getChildAt(2) as TextView
        }

        pairRow.addView(fromCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairRow.addView(btnSwap)
        pairRow.addView(toCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(pairRow)

        // 3. Year + Month range selectors: real-terms appreciation/depreciation window.
        val yearRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
                bottomMargin = dp(6f)
            }
        }
        val fromPeriodGroup = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fromYearCard = buildPeriodSelectorCard(ctx, dp, "FROM YR") { openYearPicker(isFrom = true) }.also { card ->
            tvFromYear = card.getChildAt(1) as TextView
        }
        fromMonthCard = buildPeriodSelectorCard(ctx, dp, "MONTH") { openMonthPicker(isFrom = true) }.also { card ->
            tvFromMonth = card.getChildAt(1) as TextView
        }
        fromPeriodGroup.addView(
            fromYearCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = dp(4f)
            }
        )
        fromPeriodGroup.addView(
            fromMonthCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f)
        )

        val toPeriodGroup = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toYearCard = buildPeriodSelectorCard(ctx, dp, "TO YR") { openYearPicker(isFrom = false) }.also { card ->
            tvToYear = card.getChildAt(1) as TextView
        }
        toMonthCard = buildPeriodSelectorCard(ctx, dp, "MONTH") { openMonthPicker(isFrom = false) }.also { card ->
            tvToMonth = card.getChildAt(1) as TextView
        }
        toPeriodGroup.addView(
            toYearCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = dp(4f)
            }
        )
        toPeriodGroup.addView(
            toMonthCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f)
        )

        tvYearArrow = TextView(ctx).apply {
            text = "\u2192"
            textSize = 14f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(22f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        yearRow.addView(fromPeriodGroup, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(tvYearArrow)
        yearRow.addView(toPeriodGroup, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(yearRow)

        // 4. Real-terms result card.
        resultsCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
                bottomMargin = dp(6f)
            }
        }
        tvRealHeadline = TextView(ctx).apply {
            text = "—"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        tvRealCaption = TextView(ctx).apply {
            text = "Real terms vs the selected currency"
            textSize = 11.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        tvInflationDetail = TextView(ctx).apply {
            text = ""
            textSize = 11f
            maxLines = 2
            setPadding(0, dp(3f), 0, 0)
        }
        tvDataStatus = TextView(ctx).apply {
            text = ""
            textSize = 10f
            maxLines = 2
            setPadding(0, dp(3f), 0, 0)
        }
        val headlineRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        headlineRow.addView(
            tvRealHeadline,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        sparklineView = RealTermsSparklineView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38f), 1f).apply {
                marginStart = dp(12f)
            }
            onScrubListener = { pct, ym ->
                val dark = (activity as? MainActivity)?.isDarkMode ?: false
                val posCol = Color.parseColor(if (dark) "#26B8C4" else "#2E8B57")
                val negCol = Color.parseColor(if (dark) "#EF7B72" else "#C75146")
                if (pct != null) {
                    headlineAnimator?.cancel()
                    tvRealHeadline?.text = String.format(Locale.US, "%+.2f%%", pct)
                    tvRealHeadline?.setTextColor(if (pct < -0.005f) negCol else posCol)
                    val atLabel = if (ym != null && ym > 0) InflationProvider.formatYearMonth(ym) else ""
                    val fromLbl = if (lastFullFromYm > 0) InflationProvider.formatYearMonth(lastFullFromYm) else ""
                    tvDataStatus?.text = if (atLabel.isNotEmpty() && fromLbl.isNotEmpty()) {
                        "Scrubbing • $fromLbl → $atLabel"
                    } else {
                        "Scrubbing sparkline…"
                    }
                } else {
                    val fullPct = lastHeadlinePct
                    if (fullPct != null) {
                        tvRealHeadline?.text = String.format(Locale.US, "%+.2f%%", fullPct)
                        tvRealHeadline?.setTextColor(lastHeadlineColor ?: posCol)
                    }
                    if (lastFullCaption.isNotEmpty()) tvRealCaption?.text = lastFullCaption
                    if (lastFullDataStatus.isNotEmpty()) tvDataStatus?.text = lastFullDataStatus
                }
            }
        }
        headlineRow.addView(sparklineView)

        resultsCard?.addView(headlineRow)
        resultsCard?.addView(tvRealCaption)
        resultsCard?.addView(tvInflationDetail)
        resultsCard?.addView(tvDataStatus)
        resultsCard?.let { content.addView(it) }

        // 5. Small info strip: the exact engine conversion call the `=` key makes.
        tvCallInfo = TextView(ctx).apply {
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(4f)
            }
        }
        content.addView(tvCallInfo)

        // 6. Action bar: pinned to the bottom of the tab so it is always fully
        // visible, even on short phones where the content above needs to scroll.
        // Insert_fx on the left drops a ready-made call at the cursor; the accent
        // = on the right runs the same evaluate action as the keypad's = key.
        val insertBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(2f), 0, dp(2f))
        }

        tvInsertLabel = TextView(ctx).apply {
            text = "INFLATION-ADJUSTED CONVERSION"
            textSize = 9.5f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(dp(8f), 0, dp(8f), dp(4f))
        }
        insertBar.addView(tvInsertLabel)

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8f)
            }
        }

        btnInsert = NeumorphicKeyView(ctx).apply {
            text = "Insert_fx"
            textSize = 14f
            keyRole = KeyRole.OPERATOR
            cornerRadiusDp = 12f
            shadowPadDp = 3f
            isDarkThemeMode = activity.isDarkMode
            themePalette = activity.currentThemePalette(activity.isDarkMode)
            accentText = true
            contentDescription = "Insert an inflation-adjusted conversion at the cursor"
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(48f),
                1f
            ).apply {
                marginStart = dp(4f)
                marginEnd = dp(3f)
            }
            setOnClickListener {
                activity.displaySpringPulse(this, 0.07f)
                insertFxConversion()
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (held) activity.showButtonPopup(
                    this,
                    "Insert_fx — places convert_fx(amount, from, fromYear, fromMonth, to, toYear, toMonth) at the cursor " +
                        "with your selected currencies, years, and months filled in. Changing a currency, year, or " +
                        "month afterwards updates the inserted call automatically."
                ) else activity.dismissButtonPopup()
            }
        }
        actionRow.addView(btnInsert)

        btnEquals = NeumorphicKeyView(ctx).apply {
            text = "="
            textSize = 20f
            keyRole = KeyRole.PRIMARY_EQUALS
            cornerRadiusDp = 12f
            shadowPadDp = 3f
            isDarkThemeMode = activity.isDarkMode
            themePalette = activity.currentThemePalette(activity.isDarkMode)
            contentDescription = "Evaluate the expression and record it to History"
            layoutParams = LinearLayout.LayoutParams(
                dp(64f),
                dp(48f)
            ).apply {
                marginStart = dp(3f)
                marginEnd = dp(4f)
            }
            setOnClickListener {
                activity.displaySpringPulse(this, 0.07f)
                evaluateEquals()
            }
            setOnLongClickListener { true }
            holdListener = { held ->
                if (held) activity.showButtonPopup(this, equalsPopupText())
                else activity.dismissButtonPopup()
            }
        }
        actionRow.addView(btnEquals)
        insertBar.addView(actionRow)

        // Scroll in compact viewports (phone landscape) so the results card is never clipped.
        val scroll = ScrollView(ctx).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }.also { MetaballEffects.attachMetaballEdge(it, edgeHeightDp = 26f) }

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        column.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        column.addView(insertBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(column)

        updatePairCards()
        updatePeriodCards()
        applyTheme(activity.isDarkMode)
        updatePreviewAndRate()
        scheduleRealTermsRefresh(force = true)
        return root
    }

    override fun onResume() {
        super.onResume()
        updatePreviewAndRate()
        InflationProvider.refreshIfStaleAsync()
        // Data may have arrived while another tab was visible.
        if (lastRealTermsKey != null) scheduleRealTermsRefresh(force = true)
    }

    private fun buildCurrencySelectorCard(
        ctx: Context,
        dp: (Float) -> Int,
        labelText: String,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }

            addView(TextView(ctx).apply {
                text = labelText
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
            })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(1f) }

                addView(TextView(ctx).apply {
                    textSize = 17f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                })
                addView(TextView(ctx).apply {
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    minWidth = dp(22f)
                    setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(20f)
                    ).apply { marginStart = dp(6f) }
                })
            })
            addView(TextView(ctx).apply {
                textSize = 11f
                maxLines = 1
            })
        }
    }

    private fun buildPeriodSelectorCard(
        ctx: Context,
        dp: (Float) -> Int,
        labelText: String,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8f), dp(5f), dp(6f), dp(5f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }

            addView(TextView(ctx).apply {
                text = labelText
                textSize = 8.5f
                maxLines = 1
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            })
            addView(TextView(ctx).apply {
                text = "—"
                textSize = 15f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(1f) }
            })
        }
    }

    private fun savePeriodPrefs(ctx: Context) {
        ctx.getSharedPreferences("mep_calc_prefs", Context.MODE_PRIVATE)
            .edit()
            .putInt("ccy_year_from", fromYear)
            .putInt("ccy_month_from", fromMonth)
            .putInt("ccy_year_to", toYear)
            .putInt("ccy_month_to", toMonth)
            .apply()
    }

    private fun updatePeriodCards() {
        tvFromYear?.text = "$fromYear \u25BE"
        tvFromMonth?.text = "${InflationProvider.monthAbbrev(fromMonth)} \u25BE"
        tvToYear?.text = "$toYear \u25BE"
        tvToMonth?.text = "${InflationProvider.monthAbbrev(toMonth)} \u25BE"
    }

    private fun savePairPrefs(ctx: Context) {
        val prefs = ctx.getSharedPreferences("mep_calc_prefs", Context.MODE_PRIVATE)
        val pair = "$fromCode:$toCode"
        val existing = (prefs.getString("ccy_recent_pairs", "") ?: "")
            .split(",")
            .map { it.trim() }
            .filter { it.contains(":") && it != pair }
        val updated = (listOf(pair) + existing).take(4).joinToString(",")
        prefs.edit()
            .putString("ccy_from", fromCode)
            .putString("ccy_to", toCode)
            .putString("ccy_recent_pairs", updated)
            .apply()
    }

    private fun loadRecentPairs(ctx: Context): List<Pair<String, String>> {
        val raw = ctx.getSharedPreferences("mep_calc_prefs", Context.MODE_PRIVATE)
            .getString("ccy_recent_pairs", "") ?: ""
        val parsed = raw.split(",").mapNotNull { token ->
            val parts = token.trim().split(":")
            if (parts.size == 2 && parts[0].length == 3 && parts[1].length == 3) parts[0] to parts[1] else null
        }
        return if (parsed.isNotEmpty()) parsed else listOf("USD" to "INR", "EUR" to "USD", "GBP" to "INR")
    }

    private fun updatePairCards() {
        val all = CurrencyConverter.getSupportedCurrencies().associateBy { it.code }
        val fromInfo = all[fromCode]
        val toInfo = all[toCode]
        tvFromCode?.text = fromCode
        tvFromSymbolChip?.apply {
            val sym = fromInfo?.symbol?.takeIf { it.isNotBlank() }
            text = sym ?: ""
            visibility = if (sym != null) View.VISIBLE else View.GONE
        }
        tvFromName?.text = fromInfo?.name ?: fromCode
        tvToCode?.text = toCode
        tvToSymbolChip?.apply {
            val sym = toInfo?.symbol?.takeIf { it.isNotBlank() }
            text = sym ?: ""
            visibility = if (sym != null) View.VISIBLE else View.GONE
        }
        tvToName?.text = toInfo?.name ?: toCode
    }

    /** Extracts a numeric amount from either a plain number or a `convert_fx(amount, ...)` call. */
    private fun extractEnteredAmount(expr: String): Double? {
        expr.toDoubleOrNull()?.let { return it }
        for (fn in listOf("convert_fx(", "currency_convert(")) {
            val idx = expr.indexOf(fn, ignoreCase = true)
            if (idx >= 0) {
                val open = idx + fn.length
                val close = matchingParen(expr, open - 1) ?: continue
                var depth = 1
                var comma = -1
                var i = open
                while (i < close) {
                    when (expr[i]) {
                        '(' -> depth++
                        ')' -> depth--
                        ',' -> if (depth == 1) { comma = i; break }
                    }
                    i++
                }
                val rawAmt = (if (comma >= 0) expr.substring(open, comma) else expr.substring(open, close)).trim()
                rawAmt.toDoubleOrNull()?.let { return it }
            }
        }
        return null
    }

    fun updatePreviewAndRate() {
        // Ordinary typing can shift the tracked call; re-anchor it (without rewriting
        // its arguments) so the next selector change still finds it.
        reanchorInsertedFxCall()
        val act = activity as? MainActivity
        val expr = act?.expressionText?.trim().orEmpty()
        val typedVal = extractEnteredAmount(expr)
        if (typedVal != null && typedVal != 0.0) {
            val converted = CurrencyConverter.convert(typedVal, fromCode, toCode)
            val convStr = if (converted.isNaN()) "—" else formatCompact(converted)
            tvRateStatus?.text = "${formatCompact(typedVal)} $fromCode = $convStr $toCode"
        } else {
            val unitRate = CurrencyConverter.convert(1.0, fromCode, toCode)
            val rateStr = if (unitRate.isNaN()) "—" else formatCompact(unitRate)
            tvRateStatus?.text = "1 $fromCode = $rateStr $toCode"
        }
        tvCallInfo?.text = if (containsEngineCurrencyCall(expr)) {
            expr.ifBlank { "0" }
        } else {
            "currency_convert(${expr.ifBlank { "0" }}, \"$fromCode\", \"$toCode\")"
        }
        updateDateOptionsEnabledState(expr)
    }

    /** True when `convert_fx(...)` is currently on the main calculator display. */
    private fun isConvertFxActive(expr: String? = null): Boolean {
        val text = expr ?: (activity as? MainActivity)?.expressionText.orEmpty()
        return text.contains("convert_fx(", ignoreCase = true)
    }

    /** Greys out and disables the date pickers unless `convert_fx(` is visible on screen. */
    private fun updateDateOptionsEnabledState(expr: String) {
        val enabled = isConvertFxActive(expr)
        val targetAlpha = if (enabled) 1f else 0.42f
        listOf(fromYearCard, fromMonthCard, toYearCard, toMonthCard).forEach { card ->
            card ?: return@forEach
            card.isEnabled = enabled
            card.isClickable = enabled
            card.isFocusable = enabled
            card.animate().cancel()
            if (kotlin.math.abs(card.alpha - targetAlpha) > 0.01f) {
                card.animate().alpha(targetAlpha).setDuration(180L).start()
            } else {
                card.alpha = targetAlpha
            }
        }
        tvYearArrow?.let { arrow ->
            arrow.animate().cancel()
            if (kotlin.math.abs(arrow.alpha - targetAlpha) > 0.01f) {
                arrow.animate().alpha(targetAlpha).setDuration(180L).start()
            } else {
                arrow.alpha = targetAlpha
            }
        }
    }

    private fun formatCompact(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "—"
        val a = kotlin.math.abs(v)
        if (a >= 1e12 || (v != 0.0 && a < 1e-6)) {
            return String.format(Locale.US, "%.4e", v)
        }
        val pattern = when {
            a >= 100.0 -> "#,##0.##"
            a >= 1.0 -> "#,##0.####"
            else -> "0.######"
        }
        val symbols = java.text.DecimalFormatSymbols(Locale.US)
        return java.text.DecimalFormat(pattern, symbols).format(v)
    }

    // =========================================================================
    // Insert: ready-made convert_fx(...) call with selection-aware arguments
    // =========================================================================

    private fun currentSelectionKey(): String = "$fromCode|$fromYear|$fromMonth|$toCode|$toYear|$toMonth"

    /** True when the expression already contains an engine currency/inflation call. */
    private fun containsEngineCurrencyCall(expr: String): Boolean {
        val names = listOf(
            "convert_fx(", "currency_convert(", "fx_rate(",
            "real_value(", "inflation_pct(", "real_change_pct("
        )
        return names.any { expr.contains(it, ignoreCase = true) }
    }

    /**
     * Shared `=` action used by both the Currency mini-keypad and the bottom
     * action bar: evaluate a ready-made engine call as-is, otherwise convert
     * the typed amount from [fromCode] to [toCode].
     */
    private fun evaluateEquals() {
        val act = activity as? MainActivity ?: return
        val expr = act.expressionText.trim().ifBlank { "0" }
        if (containsEngineCurrencyCall(expr)) {
            // A ready-made conversion (e.g. convert_fx(...)) must be evaluated as-is;
            // wrapping it in currency_convert again would convert an already-converted amount.
            val fromYm = InflationProvider.packYearMonth(fromYear, fromMonth)
            val toYm = InflationProvider.packYearMonth(toYear, toMonth)
            val needsCpiFetch = expr.contains("convert_fx(", ignoreCase = true) && (
                InflationProvider.cpiRatio(fromCode, fromYm, 999912) <= 0.0 ||
                    InflationProvider.cpiRatio(toCode, toYm, 999912) <= 0.0
                )
            if (needsCpiFetch) {
                tvDataStatus?.text = "${InflationProvider.SOURCE_LABEL} • fetching…"
                InflationProvider.ensureDataAsync(
                    listOf(fromCode, toCode),
                    minOf(fromYm, toYm),
                    maxOf(fromYm, toYm)
                ) { _ ->
                    view?.post {
                        if (view == null) return@post
                        act.onKeyClicked("=")
                        updatePreviewAndRate()
                    }
                }
                return
            }
            act.onKeyClicked("=")
        } else {
            act.evaluateCurrencyConversion(expr, fromCode, toCode)
        }
        updatePreviewAndRate()
    }

    /** Long-press hint shared by both `=` surfaces. */
    private fun equalsPopupText(): String {
        val expr = (activity as? MainActivity)?.expressionText.orEmpty()
        return if (containsEngineCurrencyCall(expr)) {
            "= — evaluates the full expression (including convert_fx) and records it to History."
        } else {
            "= — converts the expression from $fromCode to $toCode and records it to History."
        }
    }

    /** Index of the `)` matching the `(` at [openIndex], or null if unbalanced. */
    private fun matchingParen(text: String, openIndex: Int): Int? {
        if (openIndex !in text.indices || text[openIndex] != '(') return null
        var depth = 0
        for (i in openIndex until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun insertFxConversion() {
        val act = activity as? MainActivity ?: return
        if (act.expressionText == "0.0" || act.expressionText == "0") {
            act.expressionText = ""
            act.cursorPos = 0
        }
        val p = act.cursorPos.coerceIn(0, act.expressionText.length)
        val before = act.expressionText.substring(0, p)
        val after = act.expressionText.substring(p)
        val prev = before.trimEnd().lastOrNull()
        val needsMul = prev != null && prev !in "+-×÷/*^,("
        val prefix = "convert_fx("
        val call = prefix + ", \"$fromCode\", $fromYear, $fromMonth, \"$toCode\", $toYear, $toMonth)"
        val insertion = (if (needsMul) "×" else "") + call

        act.expressionText = before + insertion + after
        val callStart = p + (if (needsMul) 1 else 0)
        act.cursorPos = callStart + prefix.length
        insertedFxRange = callStart until (callStart + call.length)
        insertedFxSelectionKey = currentSelectionKey()
        act.refreshPrimaryDisplay(pulse = true)
    }

    /**
     * Re-anchors [insertedFxRange] after ordinary typing shifted the text. If the
     * tracked span no longer starts a balanced call, the nearest remaining
     * `convert_fx(...)` is adopted (there is normally only one).
     */
    private fun reanchorInsertedFxCall() {
        val act = activity as? MainActivity ?: return
        val text = act.expressionText
        val prefix = "convert_fx("

        fun closeOf(start: Int): Int? {
            if (start < 0 || start + prefix.length > text.length) return null
            if (!text.startsWith(prefix, start)) return null
            return matchingParen(text, start + prefix.length - 1)
        }

        val tracked = insertedFxRange
        if (tracked != null) {
            val trackedClose = closeOf(tracked.first)
            if (trackedClose != null) {
                insertedFxRange = tracked.first until (trackedClose + 1)
                return
            }
        }

        // Adopt an active convert_fx(...) even if insertedFxRange was cleared (e.g. after
        // tab recreation or editing): prefer the call containing cursorPos, else nearest.
        val anchorPos = tracked?.first ?: act.cursorPos.coerceIn(0, text.length)
        var search = text.indexOf(prefix)
        var bestStart = -1
        var bestDist = Int.MAX_VALUE
        while (search >= 0) {
            val close = closeOf(search)
            if (close != null) {
                if (act.cursorPos in search..(close + 1)) {
                    bestStart = search
                    break
                }
                val dist = kotlin.math.abs(search - anchorPos)
                if (dist < bestDist) {
                    bestDist = dist
                    bestStart = search
                }
            }
            search = text.indexOf(prefix, search + 1)
        }
        if (bestStart < 0) {
            insertedFxRange = null
            insertedFxSelectionKey = null
            return
        }
        insertedFxRange = bestStart until (closeOf(bestStart)!! + 1)
    }

    /**
     * Rewrites the tracked call's currency/year arguments when the From/To selectors
     * change, keeping whatever amount the user has typed between the parentheses.
     */
    private fun syncInsertedFxCall() {
        if (syncingInsertedCall) return
        val act = activity as? MainActivity ?: return
        reanchorInsertedFxCall()
        val range = insertedFxRange ?: return
        val key = currentSelectionKey()

        val text = act.expressionText
        val prefix = "convert_fx("
        val start = range.first
        val open = start + prefix.length
        val close = matchingParen(text, open - 1) ?: run {
            insertedFxRange = null
            return
        }

        // The amount is everything before the first comma at paren depth 1, so nested
        // calls and comma-taking functions in the amount survive untouched.
        var depth = 1
        var comma = -1
        var i = open
        while (i < close) {
            when (text[i]) {
                '(' -> depth++
                ')' -> depth--
                ',' -> if (depth == 1) {
                    comma = i
                    i = close
                }
            }
            i++
        }
        val amount = if (comma >= 0) text.substring(open, comma) else text.substring(open, close)
        val newCall = "convert_fx($amount, \"$fromCode\", $fromYear, $fromMonth, \"$toCode\", $toYear, $toMonth)"
        if (text.substring(start, close + 1) == newCall) {
            insertedFxSelectionKey = key
            return
        }
        val oldLen = close + 1 - start
        val oldCursor = act.cursorPos

        act.expressionText = text.substring(0, start) + newCall + text.substring(close + 1)
        insertedFxRange = start until (start + newCall.length)
        insertedFxSelectionKey = key
        act.cursorPos = when {
            oldCursor <= start -> oldCursor
            oldCursor >= close + 1 -> oldCursor + (newCall.length - oldLen)
            oldCursor <= open -> oldCursor
            comma >= 0 && oldCursor <= comma -> oldCursor
            else -> start + prefix.length + amount.length
        }

        syncingInsertedCall = true
        try {
            act.refreshPrimaryDisplay(pulse = true)
        } finally {
            syncingInsertedCall = false
        }
    }

    // =========================================================================
    // Real-terms (inflation / relative PPP) panel
    // =========================================================================

    /** Recomputes the real-terms card when the currency pair or year/month window changes. */
    fun scheduleRealTermsRefresh(force: Boolean = false) {
        val fromYm = InflationProvider.packYearMonth(fromYear, fromMonth)
        val toYm = InflationProvider.packYearMonth(toYear, toMonth)
        val key = "$fromCode|$toCode|$fromYm|$toYm"
        if (!force && key == lastRealTermsKey) return
        lastRealTermsKey = key
        val gen = ++realTermsGeneration

        if (fromYm >= toYm) {
            renderRealTerms(0.0, fromYm, fromYm, 0.0, 0.0)
            // Still warm the BIS/World Bank CPI cache in the background so
            // convert_fx(..., YYYY, MM, ..., YYYY, MM) has data when pressed.
            InflationProvider.ensureDataAsync(listOf(fromCode, toCode), fromYm, toYm) {}
            return
        }

        tvRealHeadline?.text = "…"
        tvRealCaption?.text = "Calculating real change…"
        tvInflationDetail?.text = ""
        tvDataStatus?.text = "${InflationProvider.SOURCE_LABEL} • fetching…"

        InflationProvider.ensureDataAsync(listOf(fromCode, toCode), fromYm, toYm) { ok ->
            view?.post {
                if (gen != realTermsGeneration || view == null) return@post
                if (ok) computeRealTerms(gen, fromYm, toYm) else renderInflationUnavailable()
            }
        }
    }

    private fun computeRealTerms(gen: Int, fromYm: Int, toYm: Int) {
        val range = InflationProvider.resolvedRange(listOf(fromCode, toCode), fromYm, toYm)
        if (range == null) {
            renderInflationUnavailable()
            return
        }
        val (rFromYm, rToYm) = range
        if (rToYm <= rFromYm) {
            renderRealTerms(0.0, rFromYm, rToYm, 0.0, 0.0)
            return
        }
        val infFrom = InflationProvider.inflationPercent(fromCode, rFromYm, rToYm)
        val infTo = InflationProvider.inflationPercent(toCode, rFromYm, rToYm)

        val ry0 = InflationProvider.unpackYear(rFromYm)
        val rm0 = InflationProvider.unpackMonth(rFromYm)
        val ry1 = InflationProvider.unpackYear(rToYm)
        val rm1 = InflationProvider.unpackMonth(rToYm)

        // Headline comes from the engine patch (`real_change_pct`), which calls the
        // `@cpi_ratio` extern for both economies. Fall back to the identical local
        // formula only when the patch is not linked yet (e.g. first launch offline).
        MathEngineManager.evaluateRealChangePct(fromCode, toCode, ry0, rm0, ry1, rm1) { pct ->
            view?.post {
                if (gen != realTermsGeneration || view == null) return@post
                val value = pct ?: InflationProvider.realChangePercent(fromCode, toCode, rFromYm, rToYm)
                if (value.isNaN()) renderInflationUnavailable()
                else renderRealTerms(value, rFromYm, rToYm, infFrom, infTo)
            }
        }
    }

    private fun animateSwapChoreography(dp: (Float) -> Int) {
        btnSwap?.let { swap ->
            swapSpinAnimator?.cancel()
            // Rotate only the foreground glyph so the neumorphic highlight & shade stay fixed.
            val startDeg = swap.glyphRotationDeg
            val endDeg = startDeg + 180f
            swapSpinAnimator = ValueAnimator.ofFloat(startDeg, endDeg).apply {
                duration = 320L
                interpolator = OvershootInterpolator(1.35f)
                addUpdateListener { anim ->
                    swap.glyphRotationDeg = anim.animatedValue as Float
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animation === swapSpinAnimator) swapSpinAnimator = null
                        swap.glyphRotationDeg = endDeg % 360f
                    }
                })
                start()
            }
        }
        val shift = dp(14f).toFloat()
        fromCard?.let { card ->
            card.animate().cancel()
            card.translationX = shift
            card.alpha = 0.55f
            card.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
        toCard?.let { card ->
            card.animate().cancel()
            card.translationX = -shift
            card.alpha = 0.55f
            card.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun renderRealTerms(
        pct: Double,
        fromYm: Int,
        toYm: Int,
        infFromPct: Double,
        infToPct: Double
    ) {
        val dark = (activity as? MainActivity)?.isDarkMode ?: false
        val positive = Color.parseColor(if (dark) "#13959B" else "#2E8B57")
        val negative = Color.parseColor(if (dark) "#EF7B72" else "#C75146")
        val targetColor = if (pct < -0.005) negative else positive

        val startPct = lastHeadlinePct ?: 0.0
        val startColor = lastHeadlineColor ?: targetColor
        lastHeadlinePct = pct
        lastHeadlineColor = targetColor

        headlineAnimator?.cancel()
        if (kotlin.math.abs(pct - startPct) > 0.005 || startColor != targetColor) {
            val evaluator = ArgbEvaluator()
            headlineAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    val cur = startPct + (pct - startPct) * f
                    tvRealHeadline?.text = String.format(Locale.US, "%+.2f%%", cur)
                    tvRealHeadline?.setTextColor(evaluator.evaluate(f, startColor, targetColor) as Int)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animation === headlineAnimator) headlineAnimator = null
                        tvRealHeadline?.text = String.format(Locale.US, "%+.2f%%", pct)
                        tvRealHeadline?.setTextColor(targetColor)
                    }
                })
                start()
            }
        } else {
            tvRealHeadline?.text = String.format(Locale.US, "%+.2f%%", pct)
            tvRealHeadline?.setTextColor(targetColor)
        }

        val (series, seriesYms) = InflationProvider.realChangeSeriesWithPeriods(fromCode, toCode, fromYm, toYm, maxPoints = 48)
        if (series.size >= 2) {
            sparklineView?.visibility = View.VISIBLE
            sparklineView?.setSeries(series, targetColor, dark, animate = true, periodYms = seriesYms)
        } else {
            sparklineView?.clear()
            sparklineView?.visibility = View.INVISIBLE
        }

        val verb = when {
            pct > 0.005 -> "appreciated"
            pct < -0.005 -> "depreciated"
            else -> "held steady"
        }
        val caption = "$fromCode $verb vs $toCode in real terms"
        tvRealCaption?.text = caption
        lastFullCaption = caption
        lastFullFromYm = fromYm

        val startLabel = InflationProvider.formatYearMonth(fromYm)
        val endLabel = InflationProvider.formatYearMonth(toYm)
        val period = if (fromYm == toYm) startLabel else "$startLabel→$endLabel"
        tvInflationDetail?.text =
            "Inflation $period • $fromCode ${fmtPct(infFromPct)} • $toCode ${fmtPct(infToPct)}"
        val sourceLabel = InflationProvider.sourceLabelFor(listOf(fromCode, toCode))
        val statusText = "$sourceLabel • relative PPP"
        tvDataStatus?.text = statusText
        lastFullDataStatus = statusText
    }

    private fun renderInflationUnavailable() {
        val dark = (activity as? MainActivity)?.isDarkMode ?: false
        val secondary = Color.parseColor(if (dark) "#8B95A0" else "#666666")
        swapSpinAnimator?.cancel()
        swapSpinAnimator = null
        headlineAnimator?.cancel()
        headlineAnimator = null
        lastHeadlinePct = null
        lastHeadlineColor = secondary
        tvRealHeadline?.text = "—"
        tvRealHeadline?.setTextColor(secondary)
        sparklineView?.clear()
        sparklineView?.visibility = View.INVISIBLE
        tvRealCaption?.text = "Inflation data unavailable"
        tvInflationDetail?.text = "No CPI series for $fromCode/$toCode in this period."
        tvDataStatus?.text = "Connect to the internet and try again."
    }

    private fun fmtPct(v: Double): String =
        if (v.isNaN() || v.isInfinite()) "—" else String.format(Locale.US, "%+.1f%%", v)

    /** Called after OTA patches finish loading so the headline can switch to the engine patch. */
    fun onPatchesReloaded() {
        lastRealTermsKey = null
        if (isAdded && view != null) scheduleRealTermsRefresh(force = true)
    }


    fun applyTheme(dark: Boolean) {
        val density = resources.displayMetrics.density
        val pal = (activity as? MainActivity)?.currentThemePalette(dark)
        val primaryText = Color.parseColor(if (dark) "#E6EBF0" else "#333333")
        val secondaryText = Color.parseColor(if (dark) "#8B95A0" else "#666666")
        val accentColor = pal?.accent ?: Color.parseColor(if (dark) "#13959B" else "#E58A7B")
        val cardBg = Color.parseColor(if (dark) "#2A2E32" else "#EAEAEA")
        val cardStroke = Color.parseColor(if (dark) "#34393F" else "#DCDCDC")
        val pillBg = Color.parseColor(if (dark) "#181A1C" else "#EFEFEF")
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        tvRateStatus?.setTextColor(accentColor)
        tvRateStatus?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(pillBg)
            setStroke(strokePx, cardStroke)
        }

        listOf(fromCard, toCard, fromYearCard, fromMonthCard, toYearCard, toMonthCard).forEach { card ->
            card?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(cardBg)
                setStroke(strokePx, cardStroke)
            }
        }
        tvFromLabel?.setTextColor(accentColor)
        tvToLabel?.setTextColor(accentColor)
        tvFromCode?.setTextColor(primaryText)
        tvToCode?.setTextColor(primaryText)
        tvFromName?.setTextColor(secondaryText)
        tvToName?.setTextColor(secondaryText)
        val chipBg = Color.argb(
            if (dark) 38 else 30,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor)
        )
        val chipStroke = Color.argb(
            if (dark) 92 else 82,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor)
        )
        listOf(tvFromSymbolChip, tvToSymbolChip).forEach { chip ->
            chip?.setTextColor(accentColor)
            chip?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(chipBg)
                setStroke(strokePx, chipStroke)
            }
        }

        // Year & Month selector labels + values (child 0 = label, child 1 = value).
        listOf(fromYearCard, fromMonthCard, toYearCard, toMonthCard).forEach { card ->
            (card?.getChildAt(0) as? TextView)?.setTextColor(accentColor)
            (card?.getChildAt(1) as? TextView)?.setTextColor(primaryText)
        }
        tvYearArrow?.setTextColor(secondaryText)

        resultsCard?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(cardBg)
            setStroke(strokePx, cardStroke)
        }
        tvRealCaption?.setTextColor(primaryText)
        tvInflationDetail?.setTextColor(secondaryText)
        tvDataStatus?.setTextColor(secondaryText)

        tvCallInfo?.setTextColor(secondaryText)
        tvCallInfo?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 8f * density
            setColor(pillBg)
            setStroke(strokePx, cardStroke)
        }

        tvInsertLabel?.setTextColor(accentColor)
        btnInsert?.isDarkThemeMode = dark
        btnInsert?.themePalette = pal
        btnEquals?.isDarkThemeMode = dark
        btnEquals?.themePalette = pal

        btnSwap?.isDarkThemeMode = dark
        btnSwap?.themePalette = pal
        btnKeypadToggle?.isDarkThemeMode = dark
        btnKeypadToggle?.themePalette = pal

        // Re-colour the real-terms headline (positive/negative palette depends on theme).
        if (lastRealTermsKey != null && isAdded) {
            scheduleRealTermsRefresh(force = true)
        }
    }

    private fun openCurrencyPicker(isFrom: Boolean) {
        // Drop any previous overlay instantly: re-opening while a close is still
        // shrinking must not leave two stacked overlays behind.
        removePickerImmediately()
        val act = activity as? MainActivity ?: return
        val root = act.binding.rootFrame
        val dark = act.isDarkMode
        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val cardBg = Color.parseColor(if (dark) "#222528" else "#FFFFFF")
        val itemBg = Color.parseColor(if (dark) "#2A2E32" else "#F3F3F3")
        val strokeColor = Color.parseColor(if (dark) "#34393F" else "#DCDCDC")
        val primaryText = Color.parseColor(if (dark) "#E6EBF0" else "#333333")
        val secondaryText = Color.parseColor(if (dark) "#8B95A0" else "#666666")
        val accentColor = act.currentThemePalette(dark).accent

        val useLiveBlur = Frost.isLiveBlurSupported()
        pickerLiveBlurActive = useLiveBlur
        val overlay = FrameLayout(act).apply {
            elevation = 40f * density
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissPicker() }
        }
        if (!useLiveBlur) {
            val frostBmp = Frost.frozenBackdrop(root, downscale = 6, radius = 8)
            if (frostBmp != null) {
                overlay.addView(ImageView(act).apply {
                    setImageBitmap(frostBmp)
                    scaleType = ImageView.ScaleType.FIT_XY
                    alpha = 0.92f
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        overlay.addView(View(act).apply {
            setBackgroundColor(Color.parseColor(if (dark) "#88101214" else "#77EAEAEA"))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val modal = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(cardBg)
                setStroke(dp(1.2f), accentColor)
            }
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { }
        }

        val title = TextView(act).apply {
            text = if (isFrom) "Select Source Currency (From)" else "Select Target Currency (To)"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        modal.addView(title)

        val searchBox = EditText(act).apply {
            hint = "Search code, name, or symbol (e.g. INR, Euro, ₹)…"
            setHintTextColor(secondaryText)
            setTextColor(primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setSingleLine(true)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(itemBg)
                setStroke(dp(1f), strokeColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        modal.addView(searchBox)

        // Compact one-tap recent/pinned pair chips
        val recentPairs = loadRecentPairs(act)
        if (recentPairs.isNotEmpty()) {
            val chipsScroll = android.widget.HorizontalScrollView(act).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8f) }
            }
            val chipsRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val chipBg = Color.argb(if (dark) 36 else 28, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            val chipStroke = Color.argb(if (dark) 100 else 86, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            for ((fCode, tCode) in recentPairs) {
                val isCurrentPair = (fCode == fromCode && tCode == toCode)
                val chip = TextView(act).apply {
                    text = "$fCode → $tCode"
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (isCurrentPair) Color.WHITE else accentColor)
                    setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f * density
                        setColor(if (isCurrentPair) accentColor else chipBg)
                        setStroke(dp(1f).coerceAtLeast(1), chipStroke)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6f) }
                    setOnClickListener {
                        fromCode = fCode
                        toCode = tCode
                        savePairPrefs(act)
                        syncInsertedFxCall()
                        updatePairCards()
                        updatePreviewAndRate()
                        scheduleRealTermsRefresh(force = true)
                        dismissPicker()
                    }
                }
                chipsRow.addView(chip)
            }
            chipsScroll.addView(chipsRow)
            modal.addView(chipsScroll)
        }

        val allCurrencies = CurrencyConverter.getSupportedCurrencies()
        var filtered = allCurrencies

        val rv = RecyclerView(act).apply {
            layoutManager = LinearLayoutManager(act)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }.also { MetaballEffects.attachMetaballEdge(it, edgeHeightDp = 28f) }

        val pickerAdapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = filtered.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val row = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6f) }
                }
                val tvCode = TextView(parent.context).apply {
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(dp(74f), LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                val tvName = TextView(parent.context).apply {
                    textSize = 13.5f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val tvSym = TextView(parent.context).apply {
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    minWidth = dp(30f)
                    setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(26f)
                    ).apply { marginStart = dp(8f) }
                }
                row.addView(tvCode)
                row.addView(tvName)
                row.addView(tvSym)
                return object : RecyclerView.ViewHolder(row) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val item = filtered[position]
                val row = holder.itemView as LinearLayout
                val tvC = row.getChildAt(0) as TextView
                val tvN = row.getChildAt(1) as TextView
                val tvS = row.getChildAt(2) as TextView
                val selectedCode = if (isFrom) fromCode else toCode
                val isSel = item.code == selectedCode

                row.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(itemBg)
                    setStroke(dp(1f), if (isSel) accentColor else strokeColor)
                }
                tvC.text = item.code
                tvC.setTextColor(if (isSel) accentColor else primaryText)
                tvN.text = item.name
                tvN.setTextColor(secondaryText)
                val sym = item.symbol?.takeIf { it.isNotBlank() }
                tvS.text = sym ?: ""
                tvS.visibility = if (sym != null) View.VISIBLE else View.GONE
                tvS.setTextColor(accentColor)
                if (sym != null) {
                    tvS.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 13f * density
                        setColor(Color.argb(
                            if (isSel) (if (dark) 58 else 48) else (if (dark) 30 else 24),
                            Color.red(accentColor),
                            Color.green(accentColor),
                            Color.blue(accentColor)
                        ))
                        setStroke(
                            dp(1f).coerceAtLeast(1),
                            Color.argb(
                                if (isSel) 150 else 76,
                                Color.red(accentColor),
                                Color.green(accentColor),
                                Color.blue(accentColor)
                            )
                        )
                    }
                }

                // Rows are animated in/out; a recycled row must start from a clean
                // slate or it can appear already faded.
                row.animate().cancel()
                row.alpha = 1f
                row.translationX = 0f
                row.scaleX = 1f
                row.scaleY = 1f

                row.setOnClickListener {
                    if (isFrom) fromCode = item.code else toCode = item.code
                    savePairPrefs(act)
                    syncInsertedFxCall()
                    updatePairCards()
                    updatePreviewAndRate()
                    scheduleRealTermsRefresh(force = true)
                    dismissPicker()
                }
            }
        }
        rv.adapter = pickerAdapter
        modal.addView(rv)

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase(Locale.US) ?: ""
                filtered = if (q.isEmpty()) allCurrencies else allCurrencies.filter {
                    it.code.lowercase(Locale.US).contains(q) ||
                        it.name.lowercase(Locale.US).contains(q) ||
                        (it.symbol?.lowercase(Locale.US)?.contains(q) == true)
                }
                pickerAdapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val modalW = minOf(root.width - dp(32f), dp(420f)).coerceAtLeast(dp(240f))
        // Landscape phones are only ~345dp tall; a fixed 72% would show roughly
        // three rows, so values-land raises the share (see res/values*/fractions).
        val heightFraction = resources.getFraction(R.fraction.currency_picker_height, 1, 1)
        val modalH = (root.height * heightFraction).toInt()
            .coerceIn(dp(280f), (root.height - dp(24f)).coerceAtLeast(dp(280f)))
        overlay.addView(modal, FrameLayout.LayoutParams(modalW, modalH, Gravity.CENTER))
        root.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        pickerOverlay = overlay
        pickerModal = modal
        pickerList = rv
        pickerClosing = false

        // Entrance. The backdrop fades while the card itself springs up from
        // 84% scale on the app's damped-spring curve, then the rows cascade in
        // below it — so opening the picker reads as an expansion rather than a
        // frame swap.
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(260L)
            .setInterpolator(DecelerateInterpolator()).start()
        modal.scaleX = 0.84f
        modal.scaleY = 0.84f
        modal.alpha = 0f
        modal.translationY = dp(14f).toFloat()
        pickerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val step = springStep(f)
                val scale = 0.84f + 0.16f * step
                modal.scaleX = scale
                modal.scaleY = scale
                // Reach full opacity early; the visible motion after that is the
                // spring overshoot, not a fading card.
                modal.alpha = (f * 3f).coerceAtMost(1f)
                modal.translationY = dp(14f) * (1f - step)
                if (useLiveBlur) {
                    val rawB = (f / 0.65f).coerceIn(0f, 1f)
                    val blurProgress = 1f - (1f - rawB) * (1f - rawB)
                    act.setCalculatorLiveBlur(14f * density * blurProgress)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === pickerAnimator) pickerAnimator = null
                    // A close cancels this mid-flight; leave the card where the
                    // shrink animation expects to find it instead of snapping.
                    if (pickerClosing) return
                    modal.scaleX = 1f
                    modal.scaleY = 1f
                    modal.alpha = 1f
                    modal.translationY = 0f
                }
            })
            start()
        }

        rv.post {
            if (!isAdded || pickerOverlay !== overlay) return@post
            val visible = minOf(rv.childCount, 14)
            for (i in 0 until visible) {
                val row = rv.getChildAt(i) ?: continue
                row.alpha = 0f
                row.translationX = dp(18f).toFloat()
                row.scaleX = 0.97f
                row.scaleY = 0.97f
                row.animate()
                    .alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(120L + i * 24L)
                    .setDuration(300L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun openYearPicker(isFrom: Boolean) {
        if (!isConvertFxActive()) return
        removePickerImmediately()
        val act = activity as? MainActivity ?: return
        val root = act.binding.rootFrame
        val dark = act.isDarkMode
        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val cardBg = Color.parseColor(if (dark) "#222528" else "#FFFFFF")
        val itemBg = Color.parseColor(if (dark) "#2A2E32" else "#F3F3F3")
        val strokeColor = Color.parseColor(if (dark) "#34393F" else "#DCDCDC")
        val primaryText = Color.parseColor(if (dark) "#E6EBF0" else "#333333")
        val secondaryText = Color.parseColor(if (dark) "#8B95A0" else "#666666")
        val accentColor = act.currentThemePalette(dark).accent

        val useLiveBlur = Frost.isLiveBlurSupported()
        pickerLiveBlurActive = useLiveBlur
        val overlay = FrameLayout(act).apply {
            elevation = 40f * density
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissPicker() }
        }
        if (!useLiveBlur) {
            val frostBmp = Frost.frozenBackdrop(root, downscale = 6, radius = 8)
            if (frostBmp != null) {
                overlay.addView(ImageView(act).apply {
                    setImageBitmap(frostBmp)
                    scaleType = ImageView.ScaleType.FIT_XY
                    alpha = 0.92f
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        overlay.addView(View(act).apply {
            setBackgroundColor(Color.parseColor(if (dark) "#88101214" else "#77EAEAEA"))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val modal = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(cardBg)
                setStroke(dp(1.2f), accentColor)
            }
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { }
        }

        modal.addView(TextView(act).apply {
            text = if (isFrom) "Real terms — From year" else "Real terms — To year"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        modal.addView(TextView(act).apply {
            text = if (isFrom) "Start of the inflation comparison window"
            else "End of the inflation comparison window"
            textSize = 11.5f
            setTextColor(secondaryText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2f)
                bottomMargin = dp(10f)
            }
        })

        val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val years = (thisYear downTo 1960).toList()
        val selected = if (isFrom) fromYear else toYear

        val rv = RecyclerView(act).apply {
            layoutManager = LinearLayoutManager(act)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }.also { MetaballEffects.attachMetaballEdge(it, edgeHeightDp = 28f) }
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = years.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val tv = TextView(parent.context).apply {
                    textSize = 15f
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6f) }
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val year = years[position]
                val tv = holder.itemView as TextView
                val isSel = year == selected
                tv.text = if (isSel) "$year   ✓" else year.toString()
                tv.setTypeface(tv.typeface, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                tv.setTextColor(if (isSel) accentColor else primaryText)
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(itemBg)
                    setStroke(dp(1f), if (isSel) accentColor else strokeColor)
                }
                tv.setOnClickListener {
                    onYearSelected(isFrom, year)
                    dismissPicker()
                }
            }
        }
        modal.addView(rv)

        val modalW = minOf(root.width - dp(32f), dp(340f)).coerceAtLeast(dp(240f))
        val modalH = (root.height * 0.62f).toInt()
            .coerceIn(dp(260f), (root.height - dp(24f)).coerceAtLeast(dp(260f)))
        overlay.addView(modal, FrameLayout.LayoutParams(modalW, modalH, Gravity.CENTER))
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pickerOverlay = overlay
        pickerModal = modal
        pickerList = rv
        pickerClosing = false

        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(260L)
            .setInterpolator(DecelerateInterpolator()).start()
        modal.scaleX = 0.84f
        modal.scaleY = 0.84f
        modal.alpha = 0f
        modal.translationY = dp(14f).toFloat()
        pickerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val step = springStep(f)
                val scale = 0.84f + 0.16f * step
                modal.scaleX = scale
                modal.scaleY = scale
                modal.alpha = (f * 3f).coerceAtMost(1f)
                modal.translationY = dp(14f) * (1f - step)
                if (useLiveBlur) {
                    val rawB = (f / 0.65f).coerceIn(0f, 1f)
                    val blurProgress = 1f - (1f - rawB) * (1f - rawB)
                    act.setCalculatorLiveBlur(14f * density * blurProgress)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === pickerAnimator) pickerAnimator = null
                    if (pickerClosing) return
                    modal.scaleX = 1f
                    modal.scaleY = 1f
                    modal.alpha = 1f
                    modal.translationY = 0f
                }
            })
            start()
        }
        rv.post {
            if (!isAdded || pickerOverlay !== overlay) return@post
            val visible = minOf(rv.childCount, 14)
            for (i in 0 until visible) {
                val row = rv.getChildAt(i) ?: continue
                row.alpha = 0f
                row.translationX = dp(18f).toFloat()
                row.scaleX = 0.97f
                row.scaleY = 0.97f
                row.animate()
                    .alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(120L + i * 20L)
                    .setDuration(280L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun openMonthPicker(isFrom: Boolean) {
        if (!isConvertFxActive()) return
        removePickerImmediately()
        val act = activity as? MainActivity ?: return
        val root = act.binding.rootFrame
        val dark = act.isDarkMode
        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val cardBg = Color.parseColor(if (dark) "#222528" else "#FFFFFF")
        val itemBg = Color.parseColor(if (dark) "#2A2E32" else "#F3F3F3")
        val strokeColor = Color.parseColor(if (dark) "#34393F" else "#DCDCDC")
        val primaryText = Color.parseColor(if (dark) "#E6EBF0" else "#333333")
        val secondaryText = Color.parseColor(if (dark) "#8B95A0" else "#666666")
        val accentColor = act.currentThemePalette(dark).accent

        val useLiveBlur = Frost.isLiveBlurSupported()
        pickerLiveBlurActive = useLiveBlur
        val overlay = FrameLayout(act).apply {
            elevation = 40f * density
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissPicker() }
        }
        if (!useLiveBlur) {
            val frostBmp = Frost.frozenBackdrop(root, downscale = 6, radius = 8)
            if (frostBmp != null) {
                overlay.addView(ImageView(act).apply {
                    setImageBitmap(frostBmp)
                    scaleType = ImageView.ScaleType.FIT_XY
                    alpha = 0.92f
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        overlay.addView(View(act).apply {
            setBackgroundColor(Color.parseColor(if (dark) "#88101214" else "#77EAEAEA"))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val modal = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(cardBg)
                setStroke(dp(1.2f), accentColor)
            }
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { }
        }

        val activeYear = if (isFrom) fromYear else toYear
        modal.addView(TextView(act).apply {
            text = if (isFrom) "Real terms — From month ($activeYear)" else "Real terms — To month ($activeYear)"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        modal.addView(TextView(act).apply {
            text = if (isFrom) "Start month of the inflation comparison window"
            else "End month of the inflation comparison window"
            textSize = 11.5f
            setTextColor(secondaryText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2f)
                bottomMargin = dp(10f)
            }
        })

        val nowCal = java.util.Calendar.getInstance()
        val thisYear = nowCal.get(java.util.Calendar.YEAR)
        val thisMonth = nowCal.get(java.util.Calendar.MONTH) + 1
        val maxMonth = if (activeYear >= thisYear) thisMonth else 12
        val monthNames = arrayOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        val months = (1..maxMonth).toList()
        val selected = if (isFrom) fromMonth else toMonth

        val rv = RecyclerView(act).apply {
            layoutManager = LinearLayoutManager(act)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }.also { MetaballEffects.attachMetaballEdge(it, edgeHeightDp = 28f) }
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = months.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val tv = TextView(parent.context).apply {
                    textSize = 15f
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6f) }
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val month = months[position]
                val tv = holder.itemView as TextView
                val isSel = month == selected
                val label = String.format(Locale.US, "%02d  %s", month, monthNames[month - 1])
                tv.text = if (isSel) "$label   ✓" else label
                tv.setTypeface(tv.typeface, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                tv.setTextColor(if (isSel) accentColor else primaryText)
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(itemBg)
                    setStroke(dp(1f), if (isSel) accentColor else strokeColor)
                }
                tv.setOnClickListener {
                    onMonthSelected(isFrom, month)
                    dismissPicker()
                }
            }
        }
        modal.addView(rv)

        val modalW = minOf(root.width - dp(32f), dp(340f)).coerceAtLeast(dp(240f))
        val modalH = (root.height * 0.62f).toInt()
            .coerceIn(dp(260f), (root.height - dp(24f)).coerceAtLeast(dp(260f)))
        overlay.addView(modal, FrameLayout.LayoutParams(modalW, modalH, Gravity.CENTER))
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pickerOverlay = overlay
        pickerModal = modal
        pickerList = rv
        pickerClosing = false

        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(260L)
            .setInterpolator(DecelerateInterpolator()).start()
        modal.scaleX = 0.84f
        modal.scaleY = 0.84f
        modal.alpha = 0f
        modal.translationY = dp(14f).toFloat()
        pickerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val step = springStep(f)
                val scale = 0.84f + 0.16f * step
                modal.scaleX = scale
                modal.scaleY = scale
                modal.alpha = (f * 3f).coerceAtMost(1f)
                modal.translationY = dp(14f) * (1f - step)
                if (useLiveBlur) {
                    val rawB = (f / 0.65f).coerceIn(0f, 1f)
                    val blurProgress = 1f - (1f - rawB) * (1f - rawB)
                    act.setCalculatorLiveBlur(14f * density * blurProgress)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === pickerAnimator) pickerAnimator = null
                    if (pickerClosing) return
                    modal.scaleX = 1f
                    modal.scaleY = 1f
                    modal.alpha = 1f
                    modal.translationY = 0f
                }
            })
            start()
        }
        rv.post {
            if (!isAdded || pickerOverlay !== overlay) return@post
            val visible = minOf(rv.childCount, 12)
            for (i in 0 until visible) {
                val row = rv.getChildAt(i) ?: continue
                row.alpha = 0f
                row.translationX = dp(18f).toFloat()
                row.scaleX = 0.97f
                row.scaleY = 0.97f
                row.animate()
                    .alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(120L + i * 20L)
                    .setDuration(280L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun onYearSelected(isFrom: Boolean, year: Int) {
        val nowCal = java.util.Calendar.getInstance()
        val thisYear = nowCal.get(java.util.Calendar.YEAR)
        val thisMonth = nowCal.get(java.util.Calendar.MONTH) + 1
        if (isFrom) {
            fromYear = year
            if (fromYear == thisYear && fromMonth > thisMonth) fromMonth = thisMonth
            if (InflationProvider.packYearMonth(toYear, toMonth) < InflationProvider.packYearMonth(fromYear, fromMonth)) {
                toYear = fromYear
                toMonth = fromMonth
            }
        } else {
            toYear = year
            if (toYear == thisYear && toMonth > thisMonth) toMonth = thisMonth
            if (InflationProvider.packYearMonth(fromYear, fromMonth) > InflationProvider.packYearMonth(toYear, toMonth)) {
                fromYear = toYear
                fromMonth = toMonth
            }
        }
        context?.let { savePeriodPrefs(it) }
        syncInsertedFxCall()
        updatePeriodCards()
        updatePreviewAndRate()
        scheduleRealTermsRefresh(force = true)
    }

    private fun onMonthSelected(isFrom: Boolean, month: Int) {
        val m = month.coerceIn(1, 12)
        if (isFrom) {
            fromMonth = m
            if (InflationProvider.packYearMonth(toYear, toMonth) < InflationProvider.packYearMonth(fromYear, fromMonth)) {
                toYear = fromYear
                toMonth = fromMonth
            }
        } else {
            toMonth = m
            if (InflationProvider.packYearMonth(fromYear, fromMonth) > InflationProvider.packYearMonth(toYear, toMonth)) {
                fromYear = toYear
                fromMonth = toMonth
            }
        }
        context?.let { savePeriodPrefs(it) }
        syncInsertedFxCall()
        updatePeriodCards()
        updatePreviewAndRate()
        scheduleRealTermsRefresh(force = true)
    }

    // =========================================================================
    // Keypad dropdown (the always-on 4x4 pad moved behind the header button)
    // =========================================================================

    private fun toggleKeypadDropdown(anchor: View) {
        if (keypadOverlay != null) dismissKeypadDropdown() else showKeypadDropdown(anchor)
    }

    private fun showKeypadDropdown(anchor: View) {
        val act = activity as? MainActivity ?: return
        val root = act.binding.rootFrame
        act.dismissButtonPopup()
        removeKeypadImmediately()

        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        val dark = act.isDarkMode
        val pal = act.currentThemePalette(dark)
        val panelBg = Color.parseColor(if (dark) "#222528" else "#FFFFFF")
        val strokeColor = pal.accent

        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(panelBg)
                setStroke(dp(1.2f), strokeColor)
            }
            elevation = 12f * density
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            isClickable = true
            isFocusable = true
            visibility = View.INVISIBLE
        }

        fun key(label: String, role: KeyRole, widthDp: Float): NeumorphicKeyView {
            return NeumorphicKeyView(act).apply {
                text = label
                textSize = if (label.length > 1) 13f else 15f
                keyRole = role
                cornerRadiusDp = 8.5f
                shadowPadDp = 2.0f
                isDarkThemeMode = dark
                themePalette = pal
                layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(40f)).apply {
                    marginStart = dp(2f)
                    marginEnd = dp(2f)
                    topMargin = dp(2f)
                    bottomMargin = dp(2f)
                }
                setOnClickListener {
                    act.displaySpringPulse(this, 0.07f)
                    when (label) {
                        "=" -> {
                            evaluateEquals()
                            dismissKeypadDropdown()
                        }
                        "()" -> act.onSmartBracketClicked()
                        else -> act.onKeyClicked(label)
                    }
                    updatePreviewAndRate()
                }
                setOnLongClickListener { true }
                holdListener = { held ->
                    if (held) act.showButtonPopup(this, when (label) {
                        "=" -> equalsPopupText()
                        "()" -> "( ) — smart bracket: opens or closes parentheses at the cursor."
                        else -> act.keyDescriptionFor(label)
                    }) else act.dismissButtonPopup()
                }
            }
        }

        val rows = listOf(
            listOf("7", "8", "9", "\u232B"),
            listOf("4", "5", "6", "()"),
            listOf("1", "2", "3", ","),
            listOf("0", ".", "AC", "=")
        )
        for (row in rows) {
            val rowLl = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (label in row) {
                val role = when (label) {
                    "=" -> KeyRole.PRIMARY_EQUALS
                    "AC", "\u232B", "()" -> KeyRole.UTILITY
                    else -> KeyRole.DIGIT
                }
                rowLl.addView(key(label, role, 50f))
            }
            panel.addView(rowLl)
        }

        val overlay = FrameLayout(act).apply {
            elevation = 48f * density
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissKeypadDropdown() }
        }
        // Frost the whole window with a feathered, unblurred cutout over the expression
        // and answer displays, matching the Function Catalog's mini-keypad backdrop.
        keypadLiveBlurActive = false
        val frostView: View? = Frost.frostedBackdropWithDisplayCutout(act, root, dp)?.also { fv ->
            overlay.addView(fv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        overlay.addView(
            panel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        keypadOverlay = overlay
        btnKeypadToggle?.isAccentKey = true

        fun positionAndAnimate() {
            if (keypadOverlay !== overlay) return
            val rootLoc = IntArray(2)
            root.getLocationInWindow(rootLoc)
            val anchorLoc = IntArray(2)
            anchor.getLocationInWindow(anchorLoc)
            val layerPad = dp(10f)
            panel.measure(
                View.MeasureSpec.makeMeasureSpec(
                    (root.width - 2 * layerPad).coerceAtLeast(1),
                    View.MeasureSpec.AT_MOST
                ),
                View.MeasureSpec.makeMeasureSpec(
                    (root.height - 2 * layerPad).coerceAtLeast(1),
                    View.MeasureSpec.AT_MOST
                )
            )
            val bw = panel.measuredWidth
            val bh = panel.measuredHeight
            val anchorRight = anchorLoc[0] - rootLoc[0] + anchor.width
            val anchorTop = anchorLoc[1] - rootLoc[1]
            val anchorBottom = anchorTop + anchor.height
            val showBelow = anchorBottom + bh + layerPad <= root.height - layerPad
            val rawY = if (showBelow) anchorBottom + dp(4f) else anchorTop - bh - dp(4f)
            val maxTop = (root.height - bh - layerPad).coerceAtLeast(layerPad)
            val y = rawY.coerceIn(layerPad, maxTop)
            val maxLeft = (root.width - bw - layerPad).coerceAtLeast(layerPad)
            val x = (anchorRight - bw).coerceIn(layerPad, maxLeft)
            (panel.layoutParams as FrameLayout.LayoutParams).apply {
                width = bw
                leftMargin = x
                topMargin = y
            }
            panel.requestLayout()
            panel.visibility = View.VISIBLE
            panel.pivotX = bw.toFloat()
            panel.pivotY = if (showBelow) 0f else bh.toFloat()
            panel.translationY = if (showBelow) -10f * density else 10f * density
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 420L
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    val decay = Math.exp(-4.0 * f)
                    val scale = (1.0 - 0.42 * decay * Math.cos(f * 3.0 * Math.PI)).toFloat()
                    panel.scaleX = scale
                    panel.scaleY = scale
                    panel.alpha = (f / 0.22f).coerceIn(0f, 1f)
                    panel.translationY =
                        (if (showBelow) -10f * density else 10f * density) * (1f - f)
                    val bf = (f / 0.62f).coerceIn(0f, 1f); val eased = 1f - (1f - bf) * (1f - bf); frostView?.alpha = 0.92f * eased; Frost.setLiveBlurRadius(act.binding.winterFrostView, 12f * density * eased)
                }
                start()
                keypadAnimators.add(this)
            }
        }
        if (root.width > 0 && anchor.width > 0) positionAndAnimate() else overlay.post { positionAndAnimate() }
    }

    private fun dismissKeypadDropdown() {
        keypadAnimators.forEach { it.cancel() }
        keypadAnimators.clear()
        btnKeypadToggle?.isAccentKey = false
        val overlay = keypadOverlay ?: return
        keypadOverlay = null
        val wasLiveBlur = keypadLiveBlurActive
        keypadLiveBlurActive = false
        val act = activity as? MainActivity
        val sheet = act?.binding?.keypadSheet
        val frostBg = act?.binding?.winterFrostView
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
                keypadAnimators.add(this)
            }
        }
        if (wasLiveBlur && sheet != null) {
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 170L
                interpolator = AccelerateInterpolator(0.8f)
                addUpdateListener { a ->
                    val frac = a.animatedValue as Float
                    Frost.setLiveBlurRadius(sheet, 12f * density * frac)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        Frost.clearLiveBlur(sheet)
                    }
                })
                start()
                keypadAnimators.add(this)
            }
        }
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

    private fun removeKeypadImmediately() {
        keypadAnimators.forEach { it.cancel() }
        keypadAnimators.clear()
        btnKeypadToggle?.isAccentKey = false
        Frost.clearLiveBlur((activity as? MainActivity)?.binding?.keypadSheet); Frost.clearLiveBlur((activity as? MainActivity)?.binding?.winterFrostView)
        keypadLiveBlurActive = false
        keypadOverlay?.let { overlay ->
            (overlay.parent as? FrameLayout)?.removeView(overlay)
        }
        keypadOverlay = null
    }

    fun handleBackPressed(): Boolean {
        if (keypadOverlay != null) {
            dismissKeypadDropdown()
            return true
        }
        if (pickerOverlay != null) {
            dismissPicker()
            return true
        }
        return false
    }

    /**
     * Underdamped spring step, 0 -> 1 with ~34% overshoot: the same curve the
     * keypad/tab physics use (e^-7.5t · sin 22t), rewritten as a settle shape
     * so it can drive scale directly.
     */
    private fun springStep(f: Float): Float {
        val t = f.toDouble() * 0.48
        val decay = Math.exp(-7.5 * t)
        return (1.0 - decay * (Math.cos(22.0 * t) + (7.5 / 22.0) * Math.sin(22.0 * t))).toFloat()
    }

    private fun hidePickerKeyboard(overlay: View) {
        (overlay.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(overlay.windowToken, 0)
    }

    /**
     * Closes the picker with the reverse spring: rows peel away, the card
     * shrinks back and the backdrop fades. Repeat taps while the shrink is
     * running are ignored (the close is not queued), and the overlay is removed
     * from the hierarchy only when the animation ends.
     */
    private fun dismissPicker() {
        val overlay = pickerOverlay ?: return
        if (pickerClosing) return
        hidePickerKeyboard(overlay)
        val modal = pickerModal
        if (modal == null || !overlay.isAttachedToWindow || view == null) {
            removePickerImmediately()
            return
        }
        pickerClosing = true
        pickerAnimator?.cancel()
        val density = resources.displayMetrics.density
        pickerList?.let { list ->
            for (i in 0 until minOf(list.childCount, 14)) {
                val row = list.getChildAt(i) ?: continue
                row.animate()
                    .alpha(0f)
                    .translationX(16f * density)
                    .setStartDelay((i * 9L).coerceAtMost(110L))
                    .setDuration(150L)
                    .setInterpolator(AccelerateInterpolator())
                    .start()
            }
        }
        pickerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val step = springStep(f)
                val scale = 1f - 0.14f * step
                modal.scaleX = scale
                modal.scaleY = scale
                modal.translationY = 6f * density * step
                overlay.alpha = 1f - f * f
                if (pickerLiveBlurActive) {
                    (activity as? MainActivity)?.setCalculatorLiveBlur(14f * density * (1f - f))
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === pickerAnimator) pickerAnimator = null
                    removePickerImmediately()
                }
            })
            start()
        }
    }

    /** Drops the picker without animating. Safe to call at any time, repeatedly. */
    private fun removePickerImmediately() {
        pickerAnimator?.cancel()
        pickerAnimator = null
        pickerOverlay?.let { overlay ->
            hidePickerKeyboard(overlay)
            overlay.animate().cancel()
            (overlay.parent as? FrameLayout)?.removeView(overlay)
        }
        pickerModal?.let { modal ->
            modal.animate().cancel()
            modal.scaleX = 1f
            modal.scaleY = 1f
            modal.alpha = 1f
            modal.translationY = 0f
        }
        (activity as? MainActivity)?.clearCalculatorLiveBlur()
        pickerLiveBlurActive = false
        pickerList = null
        pickerModal = null
        pickerOverlay = null
        pickerClosing = false
    }

    fun springSettle(fromDirection: Int, distance: Int = 1) {
        val v = mainContent ?: view ?: return
        if (v.width == 0 || v.height == 0) {
            v.post {
                if (isAdded && view != null) {
                    springSettle(fromDirection, distance)
                }
            }
            return
        }
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()

        val clampedDist = distance.coerceIn(1, 4)
        val d = clampedDist.toFloat()
        val density = resources.displayMetrics.density
        val slidePx = (14f + (d - 1f) * 14f) * density * fromDirection
        val scaleAmp = 0.025f + (d - 1f) * 0.025f
        val settleDuration = 440L + (clampedDist - 1) * 50L

        v.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = settleDuration
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val decay = Math.exp(-7.5 * t)
                val pulse = (decay * Math.sin(t * 22.0)).toFloat()
                val springX = (decay * (Math.cos(t * 22.0) + (7.5 / 22.0) * Math.sin(t * 22.0))).toFloat()
                v.translationX = slidePx * springX * 0.45f
                v.scaleX = 1f + scaleAmp * pulse
                v.scaleY = 1f + scaleAmp * pulse
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    v.translationX = 0f
                    v.scaleX = 1f
                    v.scaleY = 1f
                    v.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            start()
            wobbleAnimators.add(this)
        }
    }

    fun wobbleRound(cx: Float, cy: Float, maxRadius: Float, revealDurationMs: Long) {
        val view = view ?: return
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()

        val speed = maxRadius / revealDurationMs
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val vx = loc[0] + view.width / 2f
        val vy = loc[1] + view.height / 2f
        val dx = vx - cx
        val dy = vy - cy
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val proximity = 1f - (dist / maxRadius).coerceIn(0f, 1f)
        val bump = 0.015f + 0.035f * proximity
        val delay = (dist / speed).toLong().coerceAtMost(revealDurationMs - 40)

        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay
            duration = 480L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val t = f * 0.48
                val pulse = (Math.exp(-7.5 * t) * Math.sin(t * 22.0)).toFloat()
                view.scaleX = (1.0 + bump * pulse).toFloat()
                view.scaleY = (1.0 + bump * pulse).toFloat()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.scaleX = 1f
                    view.scaleY = 1f
                }
            })
            start()
            wobbleAnimators.add(this)
        }
    }

    override fun onDestroyView() {
        // No animation here: the fragment view is going away, and a close that is
        // already mid-shrink would otherwise leave the overlay attached to the
        // activity's root frame.
        headlineAnimator?.cancel()
        headlineAnimator = null
        removePickerImmediately()
        removeKeypadImmediately()
        insertedFxRange = null
        insertedFxSelectionKey = null
        wobbleAnimators.forEach { it.cancel() }
        wobbleAnimators.clear()
        super.onDestroyView()
    }
}
