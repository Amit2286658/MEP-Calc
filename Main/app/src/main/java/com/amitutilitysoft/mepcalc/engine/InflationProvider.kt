package com.amitutilitysoft.mepcalc

import android.content.Context
import android.util.Log
import com.mathengine.MathEngineBridge
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * BIS monthly CPI provider & host extern backing for the C11 Math Engine `[inflation]` patch.
 *
 * The engine patch (`assets/patches/inflation.math`) owns all of the real-terms maths:
 * cumulative inflation, CPI factors, relative-PPP appreciation/depreciation, and
 * inflation-adjusted cross-currency conversion. It calls the single host extern
 * `@cpi_ratio(currency, fromPeriod, toPeriod)`; this object supplies that ratio from
 * the Bank for International Settlements (BIS) open, keyless SDMX REST API v2
 * (`BIS:WS_LONG_CPI`, monthly spliced consumer price index, `2010 = 100`), falling
 * back per-economy to the World Bank annual series (`FP.CPI.TOTL.ZG`) only for
 * economies not covered by the BIS monthly feed.
 *
 * Period encoding:
 * - 6-digit packed `YYYYMM` (`year * 100 + month`, e.g. `202610` = Oct 2026) for monthly lookups.
 * - 4-digit calendar year (`2015`, or sentinel `9999` for latest) is still accepted for
 *   backward compatibility and maps to December of that year (`year * 100 + 12`, snapped
 *   via `floorKey` to the newest available observation at or before that month).
 *
 * Design notes:
 * - **No API key required.** BIS `stats.bis.org/api/v2` is completely open and serves
 *   single-base-year (`2010 = 100`) spliced monthly CPI series for 60+ economies.
 * - **No hardcoded inflation.** Monthly CPI index levels come from the BIS API and are
 *   cached on disk (`filesDir/inflation_bis_cpi_cache.json`) for offline use.
 * - **Synchronous extern, asynchronous fetch.** The JNI callback runs on the engine worker and
 *   must never block, so [cpiRatio] only reads the in-memory table and returns `-1.0` when the
 *   requested currency/period is not cached yet. The UI calls [ensureDataAsync] first and only
 *   evaluates the patch once the data is present.
 */
object InflationProvider {

    private const val TAG = "InflationProvider"
    private const val CACHE_FILE_NAME = "inflation_bis_cpi_cache.json"
    private const val CACHE_VERSION = 4
    private const val CACHE_TTL_MS = 3L * 24L * 60L * 60L * 1000L // 3 days
    private const val RETRY_BACKOFF_MS = 6L * 60L * 60L * 1000L // 6 hours after a failed fetch
    private const val CONNECT_TIMEOUT_MS = 5_000L
    private const val READ_TIMEOUT_MS = 18_000L
    private const val FIRST_YEAR = 1960

    /** Host extern name consumed by `patches/inflation.math`. */
    const val EXTERN_NAME = "cpi_ratio"

    /** Default human-readable attribution shown in the Currency tab. */
    const val SOURCE_LABEL = "BIS Monthly CPI"

    private const val SOURCE_BIS = "BIS"
    private const val SOURCE_WB = "WB"

    /**
     * BIS open SDMX REST v2 endpoint for Long Consumer Prices (`WS_LONG_CPI`, v1.0).
     * Key format: `{FREQ}.{REF_AREA}.{UNIT_MEASURE}`
     * - `M` = Monthly
     * - `{ISO2_LIST}` = `+`-joined ISO 3166-1 alpha-2 codes (`US`, `IN`, `XM` for Euro Area, etc.)
     * - `628` = Index, 2010 = 100 (spliced continuous series)
     */
    private const val BIS_CPI_MONTHLY_URL =
        "https://stats.bis.org/api/v2/data/dataflow/BIS/WS_LONG_CPI/1.0/M.%s.628?startPeriod=%d-01"

    /** Per-economy fallback if an economy is outside BIS's 60-country monthly coverage. */
    private const val WORLDBANK_URL =
        "https://api.worldbank.org/v2/country/%s/indicator/FP.CPI.TOTL.ZG" +
            "?format=json&date=%d:%d&per_page=20000"

    private val MONTH_ABBR = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    private val NON_SERIES_KEY_COLS = setOf(
        "TIME_PERIOD", "OBS_VALUE", "OBS_STATUS", "TIME_FORMAT",
        "CONF_STATUS", "LAST_UPDATED", "OBS_COMMENT", "COMMENT_OBS"
    )

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val fetchLock = Any()

    @Volatile
    private var appContext: Context? = null

    /** ISO 4217 currency -> BIS `REF_AREA` code (ISO2, or `XM` for Euro Area). */
    private val bisCountryByCurrency = mapOf(
        "USD" to "US", "INR" to "IN", "EUR" to "XM", "GBP" to "GB", "JPY" to "JP",
        "CNY" to "CN", "AUD" to "AU", "CAD" to "CA", "CHF" to "CH", "SGD" to "SG",
        "HKD" to "HK", "NZD" to "NZ", "KRW" to "KR", "SEK" to "SE", "NOK" to "NO",
        "DKK" to "DK", "MXN" to "MX", "BRL" to "BR", "ZAR" to "ZA", "RUB" to "RU",
        "TRY" to "TR", "AED" to "AE", "SAR" to "SA", "THB" to "TH", "MYR" to "MY",
        "IDR" to "ID", "PHP" to "PH", "PLN" to "PL", "TWD" to "TW", "VND" to "VN",
        "EGP" to "EG", "PKR" to "PK", "BDT" to "BD", "LKR" to "LK", "NPR" to "NP",
        "NGN" to "NG", "KES" to "KE", "GHS" to "GH", "ARS" to "AR", "CLP" to "CL",
        "COP" to "CO", "PEN" to "PE", "ILS" to "IL", "QAR" to "QA", "KWD" to "KW",
        "BHD" to "BH", "OMR" to "OM", "CZK" to "CZ", "HUF" to "HU", "RON" to "RO",
        "BGN" to "BG", "ISK" to "IS", "UAH" to "UA", "KZT" to "KZ", "MAD" to "MA"
    )

    /** Maps BIS `REF_AREA` to World Bank economy code when fallback is needed. */
    private fun wbCodeForBisCountry(bisCode: String): String =
        if (bisCode == "XM") "EMU" else bisCode

    private data class CountryCpi(
        /** CPI index level keyed by packed `YYYYMM` (`year * 100 + month`). */
        val monthlyIndex: TreeMap<Int, Double>,
        val fetchedAtMs: Long,
        val source: String = SOURCE_BIS
    )

    /** BIS economy code -> monthly CPI index series. */
    private val seriesByCountry = ConcurrentHashMap<String, CountryCpi>()

    /** Last failed fetch attempt per economy, to avoid hammering an unreachable API. */
    private val lastFailureMs = ConcurrentHashMap<String, Long>()

    // =========================================================================
    // Period helpers
    // =========================================================================

    fun packYearMonth(year: Int, month: Int): Int = year * 100 + month.coerceIn(1, 12)

    fun unpackYear(ym: Int): Int = if (ym >= 100_000) ym / 100 else ym

    fun unpackMonth(ym: Int): Int = if (ym >= 100_000) (ym % 100).coerceIn(1, 12) else 12

    fun monthAbbrev(month: Int): String = MONTH_ABBR[(month - 1).coerceIn(0, 11)]

    fun formatYearMonth(ym: Int): String {
        val y = unpackYear(ym)
        val m = unpackMonth(ym)
        return "${monthAbbrev(m)} $y"
    }

    /** Normalizes either a 4-digit year (`2015`, `9999`) or 6-digit `YYYYMM` into `YYYYMM`. */
    private fun normalizePeriod(period: Int): Int {
        if (period >= 100_000) return period
        return period * 100 + 12
    }

    fun countryCodeFor(currency: String): String? =
        bisCountryByCurrency[currency.trim().uppercase(Locale.US)]

    fun isSupported(currency: String): Boolean = countryCodeFor(currency) != null

    /** Returns an accurate attribution label for the currently displayed currencies. */
    fun sourceLabelFor(currencies: Collection<String>): String {
        val sources = currencies.mapNotNull { countryCodeFor(it) }
            .mapNotNull { seriesByCountry[it]?.source }
            .toSet()
        return when {
            sources.isEmpty() || sources == setOf(SOURCE_BIS) -> SOURCE_LABEL
            sources == setOf(SOURCE_WB) -> "World Bank CPI (annual fallback)"
            else -> "BIS / World Bank CPI"
        }
    }

    // =========================================================================
    // Lifecycle
    // =========================================================================

    /** Loads the disk cache without touching the network (splash / offline boot). */
    fun initializeOfflineOnly(context: Context) {
        val app = context.applicationContext
        appContext = app
        loadCacheFromDisk(app)
    }

    /** Loads the disk cache, then refreshes any stale cached economies in the background. */
    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        loadCacheFromDisk(app)
        val stale = seriesByCountry.entries
            .filter { isStale(it.value) }
            .map { it.key }
        if (stale.isNotEmpty()) {
            networkExecutor.execute { fetchCountries(stale, null) }
        }
    }

    /** Registers the `@cpi_ratio(...)` extern on a native engine handle. */
    fun registerWithEngine(handle: Long): Boolean {
        if (handle == 0L) return false
        return runCatching {
            MathEngineBridge.nativeRegisterExtern(handle, EXTERN_NAME, externCallback)
        }.getOrDefault(false)
    }

    val externCallback = MathEngineBridge.ExternCallback { name, numbers, strings ->
        if (name != EXTERN_NAME) {
            Double.NaN
        } else {
            val currency = strings?.firstOrNull()?.trim()?.uppercase(Locale.US).orEmpty()
            val nums = numbers ?: DoubleArray(0)
            if (currency.isEmpty() || nums.size < 2) {
                -1.0
            } else {
                cpiRatio(currency, nums[0].toInt(), nums[1].toInt())
            }
        }
    }

    // =========================================================================
    // Synchronous lookups (engine worker / UI thread safe, never block)
    // =========================================================================

    /**
     * Price-level ratio `CPI(toPeriod) / CPI(fromPeriod)` for [currency], or `-1.0` when
     * the economy/period is not cached yet. Both arguments may be 4-digit years (`2015`)
     * or packed 6-digit `YYYYMM` (`201501`).
     */
    fun cpiRatio(currency: String, fromPeriod: Int, toPeriod: Int): Double {
        val country = countryCodeFor(currency) ?: return -1.0
        val data = seriesByCountry[country] ?: return -1.0
        val fromYm = normalizePeriod(fromPeriod)
        val toYm = normalizePeriod(toPeriod)
        if (toYm < fromYm) return -1.0
        if (toYm == fromYm) return 1.0

        // Snap to the latest reported observation at or before each endpoint so a
        // not-yet-published current month still resolves cleanly to the latest release.
        val p0 = data.monthlyIndex.floorKey(fromYm) ?: return -1.0
        val p1 = data.monthlyIndex.floorKey(toYm) ?: return -1.0
        if (p1 <= p0) return if (p1 == p0) 1.0 else -1.0

        val i0 = data.monthlyIndex[p0] ?: return -1.0
        val i1 = data.monthlyIndex[p1] ?: return -1.0
        if (i0 <= 0.0 || i1 <= 0.0 || i0.isNaN() || i1.isNaN() || i0.isInfinite() || i1.isInfinite()) {
            return -1.0
        }
        return i1 / i0
    }

    fun cpiRatio(
        currency: String,
        fromYear: Int,
        fromMonth: Int,
        toYear: Int,
        toMonth: Int
    ): Double = cpiRatio(currency, packYearMonth(fromYear, fromMonth), packYearMonth(toYear, toMonth))

    /** Cumulative inflation in percent, or `NaN` when unavailable. */
    fun inflationPercent(currency: String, fromPeriod: Int, toPeriod: Int): Double {
        val ratio = cpiRatio(currency, fromPeriod, toPeriod)
        return if (ratio > 0.0) (ratio - 1.0) * 100.0 else Double.NaN
    }

    fun inflationPercent(
        currency: String,
        fromYear: Int,
        fromMonth: Int,
        toYear: Int,
        toMonth: Int
    ): Double = inflationPercent(currency, packYearMonth(fromYear, fromMonth), packYearMonth(toYear, toMonth))

    /** Relative-PPP real change of [base] against [quote] in percent, or `NaN`. */
    fun realChangePercent(base: String, quote: String, fromPeriod: Int, toPeriod: Int): Double {
        val fb = cpiRatio(base, fromPeriod, toPeriod)
        val fq = cpiRatio(quote, fromPeriod, toPeriod)
        if (fb <= 0.0 || fq <= 0.0) return Double.NaN
        return (fq / fb - 1.0) * 100.0
    }

    fun realChangePercent(
        base: String,
        quote: String,
        fromYear: Int,
        fromMonth: Int,
        toYear: Int,
        toMonth: Int
    ): Double = realChangePercent(base, quote, packYearMonth(fromYear, fromMonth), packYearMonth(toYear, toMonth))

    /**
     * Samples the cumulative relative-PPP real change (%) curve of [base] vs [quote]
     * from [fromPeriod] to [toPeriod] using the cached CPI tables. Always preserves the
     * exact start (0%) and end observations while downsampling to at most [maxPoints].
     */
    fun realChangeSeries(
        base: String,
        quote: String,
        fromPeriod: Int,
        toPeriod: Int,
        maxPoints: Int = 48
    ): FloatArray = realChangeSeriesWithPeriods(base, quote, fromPeriod, toPeriod, maxPoints).first

    /**
     * Samples the cumulative relative-PPP real change (%) curve along with each sample's
     * packed `YYYYMM` timestamp for interactive sparkline scrubbing.
     */
    fun realChangeSeriesWithPeriods(
        base: String,
        quote: String,
        fromPeriod: Int,
        toPeriod: Int,
        maxPoints: Int = 48
    ): Pair<FloatArray, IntArray> {
        val empty = FloatArray(0) to IntArray(0)
        val baseCountry = countryCodeFor(base) ?: return empty
        val quoteCountry = countryCodeFor(quote) ?: return empty
        val baseIdx = seriesByCountry[baseCountry]?.monthlyIndex ?: return empty
        val quoteIdx = seriesByCountry[quoteCountry]?.monthlyIndex ?: return empty

        val fromYm = normalizePeriod(fromPeriod)
        val toYm = normalizePeriod(toPeriod)
        if (toYm <= fromYm) return empty

        val baseStartEntry = baseIdx.floorEntry(fromYm) ?: return empty
        val quoteStartEntry = quoteIdx.floorEntry(fromYm) ?: return empty
        val baseStart = baseStartEntry.value
        val quoteStart = quoteStartEntry.value
        if (baseStart <= 0.0 || quoteStart <= 0.0) return empty

        val timestamps = java.util.TreeSet<Int>()
        timestamps.add(fromYm)
        timestamps.addAll(baseIdx.subMap(fromYm, true, toYm, true).keys)
        timestamps.addAll(quoteIdx.subMap(fromYm, true, toYm, true).keys)
        timestamps.add(toYm)

        val rawVals = ArrayList<Float>(timestamps.size)
        val rawYms = ArrayList<Int>(timestamps.size)
        for (ym in timestamps) {
            val bVal = baseIdx.floorEntry(ym)?.value ?: continue
            val qVal = quoteIdx.floorEntry(ym)?.value ?: continue
            if (bVal <= 0.0 || qVal <= 0.0) continue
            val fb = bVal / baseStart
            val fq = qVal / quoteStart
            rawVals.add(((fq / fb - 1.0) * 100.0).toFloat())
            rawYms.add(ym)
        }
        if (rawVals.size < 2) return empty
        if (rawVals.size <= maxPoints) return rawVals.toFloatArray() to rawYms.toIntArray()

        val limit = maxPoints.coerceAtLeast(2)
        val outVals = FloatArray(limit)
        val outYms = IntArray(limit)
        val lastIdx = rawVals.size - 1
        for (i in 0 until limit) {
            val srcIdx = ((i.toLong() * lastIdx) / (limit - 1)).toInt()
            outVals[i] = rawVals[srcIdx]
            outYms[i] = rawYms[srcIdx]
        }
        return outVals to outYms
    }

    /** Latest packed `YYYYMM` at or before [period] that has a reported CPI index, or `null`. */
    fun resolvedPeriod(currency: String, period: Int): Int? {
        val country = countryCodeFor(currency) ?: return null
        val data = seriesByCountry[country] ?: return null
        val ym = normalizePeriod(period)
        return data.monthlyIndex.floorKey(ym) ?: data.monthlyIndex.ceilingKey(ym)
    }

    /**
     * Common comparison window for [currencies] as packed `(fromYm, toYm)`: the latest start
     * month and the earliest end month that every economy reports, so the relative-PPP
     * comparison covers the exact same period on both sides.
     */
    fun resolvedRange(
        currencies: Collection<String>,
        fromPeriod: Int,
        toPeriod: Int
    ): Pair<Int, Int>? {
        val fromYm = normalizePeriod(fromPeriod)
        val toYm = normalizePeriod(toPeriod)
        var start = Int.MIN_VALUE
        var end = Int.MAX_VALUE
        for (currency in currencies) {
            val country = countryCodeFor(currency) ?: return null
            val data = seriesByCountry[country] ?: return null
            val s = data.monthlyIndex.floorKey(fromYm) ?: return null
            val e = data.monthlyIndex.floorKey(toYm) ?: return null
            start = maxOf(start, s)
            end = minOf(end, e)
        }
        return if (start != Int.MIN_VALUE && end != Int.MAX_VALUE && end >= start) {
            start to end
        } else {
            null
        }
    }

    fun hasData(currency: String, fromPeriod: Int, toPeriod: Int): Boolean =
        cpiRatio(currency, fromPeriod, toPeriod) > 0.0

    fun lastUpdatedMs(currency: String): Long {
        val country = countryCodeFor(currency) ?: return 0L
        return seriesByCountry[country]?.fetchedAtMs ?: 0L
    }

    // =========================================================================
    // Asynchronous data loading
    // =========================================================================

    /**
     * Ensures [currencies] have CPI data covering [fromPeriod]..[toPeriod] (packed `YYYYMM`
     * or 4-digit calendar years). [onDone] runs on the network thread with `true` when at
     * least one requested economy now has usable data.
     */
    fun ensureDataAsync(
        currencies: Collection<String>,
        fromPeriod: Int,
        toPeriod: Int,
        onDone: (Boolean) -> Unit
    ) {
        val countries = currencies.mapNotNull { countryCodeFor(it) }.distinct()
        if (countries.isEmpty()) {
            onDone(false)
            return
        }
        val targetYm = normalizePeriod(toPeriod)
        val now = System.currentTimeMillis()
        val needed = countries.filter { country ->
            val data = seriesByCountry[country]
            val stale = data == null || isStale(data)
            val missing = data == null || data.monthlyIndex.floorKey(targetYm) == null
            val recentlyFailed = (now - (lastFailureMs[country] ?: 0L)) < RETRY_BACKOFF_MS
            (stale || missing) && !recentlyFailed
        }
        if (needed.isEmpty()) {
            onDone(countries.any { country -> cpiRatio(currencyForCountry(country), fromPeriod, toPeriod) > 0.0 })
            return
        }
        networkExecutor.execute { fetchCountries(needed, onDone) }
    }

    /** Refreshes any stale cached economies in the background. */
    fun refreshIfStaleAsync() {
        val stale = seriesByCountry.entries.filter { isStale(it.value) }.map { it.key }
        if (stale.isEmpty()) return
        networkExecutor.execute { fetchCountries(stale, null) }
    }

    private fun isStale(data: CountryCpi): Boolean =
        System.currentTimeMillis() - data.fetchedAtMs > CACHE_TTL_MS

    /**
     * Fetches the requested economies from BIS SDMX REST v2 (`WS_LONG_CPI`, monthly
     * index `2010 = 100`), falling back per-economy to World Bank annual CPI only
     * when an economy is outside BIS coverage.
     */
    private fun fetchCountries(countries: List<String>, onDone: ((Boolean) -> Unit)?) {
        if (countries.isEmpty()) {
            onDone?.invoke(false)
            return
        }
        try {
            val now = System.currentTimeMillis()
            val toFetch = synchronized(fetchLock) {
                countries.filter { country ->
                    val data = seriesByCountry[country]
                    data == null || isStale(data)
                }
            }
            if (toFetch.isEmpty()) {
                onDone?.invoke(countries.any { seriesByCountry[it] != null })
                return
            }

            // 1. Primary: BIS open SDMX v2 monthly CPI (M.{COUNTRIES}.628)
            val bisMonthly = fetchBisMonthlyCpi(toFetch)
            bisMonthly.forEach { (country, series) ->
                if (series.isNotEmpty()) {
                    seriesByCountry[country] = CountryCpi(TreeMap(series), now, SOURCE_BIS)
                    lastFailureMs.remove(country)
                }
            }

            // 2. Fallback: World Bank annual CPI only for economies outside BIS monthly coverage
            val missingAfterBis = toFetch.filter { seriesByCountry[it]?.monthlyIndex?.isEmpty() != false }
            if (missingAfterBis.isNotEmpty()) {
                val wbParsed = fetchWorldBankFallback(missingAfterBis)
                wbParsed.forEach { (bisCountry, series) ->
                    if (series.isNotEmpty()) {
                        seriesByCountry[bisCountry] = CountryCpi(TreeMap(series), now, SOURCE_WB)
                        lastFailureMs.remove(bisCountry)
                    }
                }
            }

            val stillMissing = toFetch.filter { seriesByCountry[it]?.monthlyIndex?.isEmpty() != false }
            stillMissing.forEach { lastFailureMs[it] = now }
            if (stillMissing.isNotEmpty()) {
                Log.w(TAG, "No CPI series returned for $stillMissing")
            }

            if (seriesByCountry.isNotEmpty()) {
                persistCache()
            }
            onDone?.invoke(countries.any { seriesByCountry[it]?.monthlyIndex?.isNotEmpty() == true })
        } catch (t: Throwable) {
            Log.w(TAG, "BIS CPI fetch failed", t)
            val now = System.currentTimeMillis()
            countries.forEach { lastFailureMs[it] = now }
            onDone?.invoke(false)
        }
    }

    private fun fetchBisMonthlyCpi(countries: List<String>): Map<String, TreeMap<Int, Double>> {
        val url = String.format(
            Locale.US,
            BIS_CPI_MONTHLY_URL,
            countries.joinToString("+"),
            FIRST_YEAR
        )
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.sdmx.data+csv;version=1.0.0")
            .header("User-Agent", "MEPCalc/1.0 (Android; +https://github.com/Amit2286658/MEP-Calc)")
            .build()

        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "BIS SDMX HTTP ${response.code} for $url")
                    return@use emptyMap<String, TreeMap<Int, Double>>()
                }
                val body = response.body?.string().orEmpty()
                parseSdmxCsv(body)
            }
        }.getOrElse {
            Log.w(TAG, "BIS SDMX request error for $countries", it)
            emptyMap<String, TreeMap<Int, Double>>()
        }
    }

    /**
     * Parses an SDMX-CSV 1.0.0 response into `country -> (YYYYMM -> index)`.
     * Buckets observations by full series identity so distinct series are never mixed,
     * then selects the coherent series per country reaching the latest period.
     */
    internal fun parseSdmxCsv(body: String): Map<String, TreeMap<Int, Double>> {
        if (body.isBlank()) return emptyMap()
        val lines = body.lineSequence().filter { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) return emptyMap()

        val header = parseCsvLine(lines.next()).map { it.trim().uppercase(Locale.US) }
        val colCountry = header.indexOfFirst { it == "REF_AREA" || it == "COUNTRY" }
        val colTime = header.indexOfFirst { it == "TIME_PERIOD" }
        val colValue = header.indexOfFirst { it == "OBS_VALUE" }
        if (colCountry < 0 || colTime < 0 || colValue < 0) return emptyMap()

        val keyCols = header.indices.filter { idx ->
            idx != colCountry && header[idx] !in NON_SERIES_KEY_COLS
        }

        val buckets = HashMap<String, HashMap<String, TreeMap<Int, Double>>>()

        while (lines.hasNext()) {
            val cols = parseCsvLine(lines.next())
            if (cols.size <= maxOf(colCountry, colTime, colValue)) continue
            val country = cols[colCountry].trim().uppercase(Locale.US)
            if (country.isEmpty()) continue
            val value = cols[colValue].trim().toDoubleOrNull() ?: continue
            if (value <= 0.0 || value.isNaN() || value.isInfinite()) continue

            val timeRaw = cols[colTime].trim().uppercase(Locale.US)
            val ym = parseTimePeriod(timeRaw) ?: continue

            val seriesKey = buildString {
                for (k in keyCols) {
                    if (k < cols.size) append(cols[k].trim().uppercase(Locale.US))
                    append('|')
                }
            }
            buckets
                .getOrPut(country) { HashMap() }
                .getOrPut(seriesKey) { TreeMap() }[ym] = value
        }

        val out = HashMap<String, TreeMap<Int, Double>>()
        for ((country, countryBuckets) in buckets) {
            val chosen = countryBuckets.values
                .filter { it.isNotEmpty() }
                .maxWithOrNull(compareBy<TreeMap<Int, Double>> { it.lastKey() }.thenBy { it.size })
            if (chosen != null) {
                out[country] = chosen
            }
        }
        return out
    }

    /** Parses SDMX time strings: `2026-10`, `2026-M10`, `2026-Q3`. */
    internal fun parseTimePeriod(raw: String): Int? {
        val dash = raw.indexOf('-')
        if (dash != 4 || raw.length < 6) return null
        val year = raw.substring(0, 4).toIntOrNull() ?: return null
        val suffix = raw.substring(5)
        val month = when {
            suffix.startsWith("M") -> suffix.substring(1).toIntOrNull()
            suffix.startsWith("Q") -> suffix.substring(1).toIntOrNull()?.let { q ->
                if (q in 1..4) q * 3 else null
            }
            else -> suffix.toIntOrNull()
        } ?: return null
        if (month !in 1..12) return null
        return packYearMonth(year, month)
    }

    /** RFC-4180 minimal CSV line parser supporting quoted fields and escaped quotes. */
    private fun parseCsvLine(line: String): List<String> {
        val result = ArrayList<String>(12)
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    result.add(cur.toString())
                    cur.setLength(0)
                }
                else -> cur.append(c)
            }
            i++
        }
        result.add(cur.toString())
        return result
    }

    /**
     * World Bank annual fallback: compounds `FP.CPI.TOTL.ZG` into a synthetic `YYYY12` index
     * series for economies outside BIS monthly coverage.
     */
    private fun fetchWorldBankFallback(bisCountries: List<String>): Map<String, TreeMap<Int, Double>> {
        val wbToBis = HashMap<String, String>()
        val wbCodes = ArrayList<String>()
        for (bisCode in bisCountries) {
            val wb = wbCodeForBisCountry(bisCode)
            wbToBis[wb] = bisCode
            wbCodes.add(wb)
        }
        if (wbCodes.isEmpty()) return emptyMap()

        val endYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val url = String.format(
            Locale.US,
            WORLDBANK_URL,
            wbCodes.joinToString(";"),
            FIRST_YEAR,
            endYear
        )
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MEPCalc/1.0 (Android; +https://github.com/Amit2286658/MEP-Calc)")
            .build()

        val ratesByWb = runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyMap<String, TreeMap<Int, Double>>()
                parseWorldBankAnnual(response.body?.string().orEmpty(), wbCodes)
            }
        }.getOrDefault(emptyMap<String, TreeMap<Int, Double>>())

        val out = HashMap<String, TreeMap<Int, Double>>()
        for ((wbCode, annualRates) in ratesByWb) {
            val bisCode = wbToBis[wbCode] ?: continue
            if (annualRates.isEmpty()) continue
            val idxSeries = TreeMap<Int, Double>()
            var level = 100.0
            val firstYear = annualRates.firstKey()
            idxSeries[packYearMonth(firstYear, 12)] = level
            for ((year, rate) in annualRates) {
                if (year == firstYear) continue
                val mult = 1.0 + rate / 100.0
                if (mult <= 0.0 || mult.isNaN() || mult.isInfinite()) continue
                level *= mult
                idxSeries[packYearMonth(year, 12)] = level
            }
            if (idxSeries.isNotEmpty()) out[bisCode] = idxSeries
        }
        return out
    }

    private fun parseWorldBankAnnual(body: String, requested: List<String>): Map<String, TreeMap<Int, Double>> {
        val root = runCatching { JSONArray(body) }.getOrNull() ?: return emptyMap()
        val rows = root.optJSONArray(1) ?: return emptyMap()
        val requestedSet = requested.toSet()
        val out = HashMap<String, TreeMap<Int, Double>>()

        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val value = row.optDouble("value", Double.NaN)
            if (value.isNaN() || value.isInfinite()) continue
            val year = row.optString("date").toIntOrNull() ?: continue
            val iso2 = row.optJSONObject("country")?.optString("id").orEmpty()
            val iso3 = row.optString("countryiso3code")
            val key = when {
                iso2 in requestedSet -> iso2
                iso3 in requestedSet -> iso3
                iso3.isNotEmpty() -> iso3
                else -> iso2
            }
            if (key.isEmpty()) continue
            out.getOrPut(key) { TreeMap() }[year] = value
        }
        return out
    }

    private fun currencyForCountry(country: String): String =
        bisCountryByCurrency.entries.firstOrNull { it.value == country }?.key ?: country

    // =========================================================================
    // Disk cache
    // =========================================================================

    private fun loadCacheFromDisk(context: Context) {
        val file = File(context.filesDir, CACHE_FILE_NAME)
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            if (root.optInt("version", 0) != CACHE_VERSION) return@runCatching
            val countries = root.optJSONObject("countries") ?: return@runCatching
            val keys = countries.keys()
            while (keys.hasNext()) {
                val country = keys.next()
                val entry = countries.optJSONObject(country) ?: continue
                val fetchedAt = entry.optLong("fetchedAt", 0L)
                val source = entry.optString("source", SOURCE_BIS)
                val monthsObj = entry.optJSONObject("months") ?: continue
                val series = TreeMap<Int, Double>()
                val monthKeys = monthsObj.keys()
                while (monthKeys.hasNext()) {
                    val ym = monthKeys.next().toIntOrNull() ?: continue
                    val v = monthsObj.optDouble(ym.toString(), Double.NaN)
                    if (v > 0.0 && !v.isNaN() && !v.isInfinite()) series[ym] = v
                }
                if (series.isNotEmpty()) {
                    seriesByCountry[country] = CountryCpi(series, fetchedAt, source)
                }
            }
            Log.i(TAG, "Loaded BIS CPI cache for ${seriesByCountry.size} economies")
        }.onFailure { Log.w(TAG, "Could not read BIS CPI cache", it) }
    }

    private fun persistCache() {
        val context = appContext ?: return
        runCatching {
            val countries = JSONObject()
            seriesByCountry.forEach { (country, data) ->
                val months = JSONObject()
                data.monthlyIndex.forEach { (ym, idx) -> months.put(ym.toString(), idx) }
                countries.put(
                    country,
                    JSONObject()
                        .put("fetchedAt", data.fetchedAtMs)
                        .put("source", data.source)
                        .put("months", months)
                )
            }
            val root = JSONObject()
                .put("version", CACHE_VERSION)
                .put("countries", countries)
            File(context.filesDir, CACHE_FILE_NAME)
                .writeText(root.toString(), Charsets.UTF_8)
        }.onFailure { Log.w(TAG, "Could not persist BIS CPI cache", it) }
    }
}
