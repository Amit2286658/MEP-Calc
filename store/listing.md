# Uptodown submission kit — MEP Calc

Upload-ready assets and copy for the Developers Console. Everything here is
generated from the current build (1.0.48); screenshots are real captures of the
app running on a Pixel 4 (light), a Pixel 6 Pro (dark) and a Pixel Tablet
(light), in portrait and landscape. Tablet captures are cropped below the app
window to remove the emulator taskbar.

## Files

| File | Where it goes |
|---|---|
| `icon-512.png` | App icon (512 × 512 PNG). Regenerate with `python3 store/render_icon.py`. |
| `screenshots/phone-light-*.png` | Six light-theme phone captures (1080 × 2280): basic, extended, trig, functions, currency and the .math Studio. |
| `screenshots/phone-dark-*.png` | Five dark-theme phone captures (1440 × 3120): basic, extended, trig, currency and Studio. |
| `screenshots/phone-*-landscape-*.png` | Six landscape phone captures (2280 × 1080 light, 3120 × 1440 dark): home, currency and Studio in the two-pane layout. |
| `screenshots/tablet-light-*.png` | Eight tablet captures (1600 × 2442 portrait, 2560 × 1482 landscape): home, function catalog, currency and Studio. |
| `../PRIVACY.md` | Privacy policy URL: <https://github.com/Amit2286658/MEP-Calc/blob/main/PRIVACY.md> |

## Listing fields

**Title** (max 50 chars)

```
MEP Calc — Scientific Calculator
```

**Short description** (max 70 chars, 58 used)

```
Offline scientific calculator: CAS, units, currency, .math
```

**Category:** Education / Productivity → *Calculators*
**Price:** Free
**Ads:** None
**In-app purchases:** None
**Content rating:** Everyone
**Developer:** Amit UtilitySoft
**Support email:** amitkumar13234353@gmail.com
**Privacy policy:** https://github.com/Amit2286658/MEP-Calc/blob/main/PRIVACY.md
**Source code:** https://github.com/Amit2286658/MEP-Calc

## Full description

```
MEP Calc is a fast, ad-free scientific calculator built on its own native C11
math engine. It does basic arithmetic, algebra, calculus, unit conversion,
computer-storage conversion and live currency conversion — and it keeps working
with no internet connection.

WHY MEP CALC IS DIFFERENT
Most calculators are a thin front end over the phone's built-in arithmetic.
MEP Calc ships a complete symbolic and numeric engine written in C11. It boots
from a precompiled standard library in constant time, so results are instant
even for long expressions, and every function is documented in the built-in
catalog.

FEATURES
• Basic, extended and trigonometric keypads with a live expression display and
  tap-to-place cursor.
• Full operator precedence, implicit multiplication (2x, 2π), powers, roots,
  factorials, logarithms and constants.
• Symbolic differentiation, integration and equation solving, plus numeric
  calculus: limits, Taylor series, ODE stepping, minima and maxima.
• Over 550 built-in functions and operators across arithmetic, algebra, linear
  algebra, geometry, physics, chemistry and biology.
• 7-dimensional SI unit system with suffix conversion: "25 km into m",
  "180 deg into rad", imperial and US customary units.
• Computer memory and storage conversion: bits, bytes, and both decimal
  (KB/MB/GB/TB/PB) and binary (KiB/MiB/GiB/TiB/PiB) prefixes.
• Currency converter with From/To pickers and editable rates; the last fetched
  rate table is cached so it also works offline.
• Real-terms currency analysis: pick a From and To year and see how a currency
  actually appreciated or depreciated after inflation, using World Bank CPI data
  (relative purchasing-power parity). The Insert_fx button writes a ready-made
  inflation-adjusted conversion into the expression with your selections
  prefilled.
• After =, the expression morphs into the answer on the main display while the
  exact result stays on the line below; Ans reuses that answer and M+/M− keep
  working with it.
• Twelve ambient backgrounds — six light and six dark — each with its own
  colour palette: Windy Leaves, Sunny Flares, Cloudy, Liquid Blobs, Lakeview
  and Sky View for light; Winter Night, Raining Night, Moonlit Night, Liquid
  Blobs, Lakeview and Sky View for dark. The display, frosted keypad,
  neumorphic keys, tabs, catalog, currency controls and pickers all re-tint to
  match the selected atmosphere.
• Lakeview paints an alpine lake with mist, ripples and swaying reeds; Sky View
  looks up through leafy branches with planes, birds and, at night, shooting
  stars, a satellite and sky lanterns. Cloudy uses crisp vector clouds with
  parallax and breeze ribbons.
• A tab bar that sweeps through every intermediate tab when you jump across
  the pager, with spring-settled icons and a liquid water-drop indicator.
• Math Studio: write and run your own .math modules with functions, units,
  structs and multi-file projects, right on the phone.
• Searchable catalog of every function with its signature and description.
• Calculation history, memory keys, angle modes, light and dark themes, a
  night launcher icon, and a tablet-friendly layout.

PRIVACY
No accounts. No advertising. No analytics. The app stores your history and
projects only on your device. Internet access is used solely to fetch currency
rates, inflation statistics and optional engine updates. Full policy:
https://github.com/Amit2286658/MEP-Calc/blob/main/PRIVACY.md

MEP Calc is open source. The engine is available at
https://github.com/Amit2286658/Math-Engine-MEP
```

## Version notes (build 1.0.48)

```
• New ambient atmosphere system with six light and six dark backgrounds:
  Windy Leaves, Sunny Flares, Cloudy, Liquid Blobs, Lakeview and Sky View for
  light; Winter Night, Raining Night, Moonlit Night, Liquid Blobs, Lakeview and
  Sky View for dark.
• Every atmosphere now drives a complete colour palette. The display, frosted
  keypad glass, neumorphic keys, tab icons and indicator, function catalog,
  filter labels, currency keys and pickers all re-tint live when you switch
  atmosphere — no restart needed.
• New Lakeview scene: an alpine lake with distant mountains, drifting valley
  mist, shimmering water ripples and swaying foreground reeds.
• New Sky View scene: a ground-level look up through leafy branches, with
  cruising planes (contrails by day, blinking lights at night), flapping birds,
  a hot-air balloon and drifting wisps by day, and shooting stars, a satellite,
  a sky lantern and fireflies at night.
• Cloudy was rebuilt with crisp, flat-bottomed vector cloud silhouettes in
  three parallax layers, gentle buoyancy and breeze ribbons.
• After = the expression now gooey-morphs into the evaluated answer on the main
  display, while the answer line shows the exact result. Ans, M+ and M− keep
  working with the answer.
• The tab bar now sweeps through each intermediate tab when you tap a
  non-neighbouring tab, lighting up every icon on the way.
• The function catalog uses the active palette for its rows and filter labels,
  and refreshes instantly when the atmosphere changes; project1 entries are
  styled like any other function.
• The currency tab's Insert_fx, =, swap and mini-keypad keys, plus the
  currency/year/month pickers, now inherit the active accent colour.
• Ambient scenes render at half strength (the busiest at about 30%) so the
  calculator stays dominant, the Moonlit Night moon stays bright, and the
  City Traffic and Eiffel Tower effects have been removed.
• New night-mode launcher icon.
```

## Pre-upload checklist

1. Upload `icon-512.png` — not a screenshot crop and not an upscaled mipmap.
2. Upload these 8 screenshots in this order (all real captures, no mockups):
   `phone-light-01-basic`, `phone-light-02-extended`, `phone-light-03-trig`,
   `phone-light-04-functions`, `phone-light-05-currency`,
   `phone-light-06-studio`, `phone-dark-01-basic`,
   `tablet-light-portrait-02-catalog`.
3. Optionally add the remaining captures to show more layouts:
   `phone-dark-02-extended`, `phone-dark-03-trig`, `phone-dark-04-currency`,
   `phone-dark-05-studio`, `phone-light-landscape-01-home`,
   `phone-light-landscape-02-currency`, `phone-light-landscape-03-studio`,
   `phone-dark-landscape-01-home`, `phone-dark-landscape-02-currency`,
   `phone-dark-landscape-03-studio`, `tablet-light-portrait-01-home`,
   `tablet-light-portrait-03-currency`, `tablet-light-portrait-04-studio`,
   `tablet-light-landscape-01-home`, `tablet-light-landscape-02-catalog`,
   `tablet-light-landscape-03-currency`, `tablet-light-landscape-04-studio`.
4. Paste the short and full description above.
5. Paste the privacy policy URL.
6. Upload `ecalc-release-v48.apk` (signed, universal, 16,421,816 bytes,
   sha256 `c8ff749afe023dd6d818c16b7575bcd1eeabd14601c1593f9aadca9fc55c83a0`,
   from the `ecalc-release-apk-v48` CI artifact) — **not** any `*-debug-*` or
   `*CI-ONLY*` artifact.
