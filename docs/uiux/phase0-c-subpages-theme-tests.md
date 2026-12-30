# Phase 0 audit — Part C: sub-pages + visual system + schema + handoff diffs + tests

ModernOverlayInfo New UI (separate new app, v1.0.0-beta / versionCode 1,
package `com.modern.overlayinfo.newui`, base = original v1.10.25-stable with
identity changed only). Phase 0 = audit only: no app code changed, nothing
committed. Baseline tests: `tests/run.sh` = **1328 pass** (run 2026-12-30,
not rerun for this part).

Scope of this part: every control on the sub-pages (Charger Data Check,
Lyrics Providers, Broadcast Feed settings, Debug, What's new, Alerts, and
their picker dialogs); `SettingsSchema`/`Store` export-import surface;
`Theme.java` + `UiFactory.java` visual system and prompt problem **P11**;
handoff (v1.7.0) vs code differences; `tests/DebugTests.java` source-text
assertions that break if code moves to screen classes.

## Executive summary

### Sub-page control counts (Part C1)

Counting: 1 row = 1 control type; dynamic lists (providers, keywords,
count days, candidates, per-mode switches) = 1 type with rows noted;
single-choice pickers counted as their entry row; back arrow per sub-page;
read-only displays excluded.

| Screen | Page types | Dialog-action types | Total |
|---|---:|---:|---:|
| Charger Data Check | 4 | 0 | **4** |
| Lyrics Providers | 33 | 12 | **45** |
| Broadcast Feed settings | 47 | 7 | **54** |
| Debug | 8 | 0 | **8** |
| What's new | 1 | 0 | **1** |
| Alerts (Settings section) | 12 | 0 | **12** |
| **Total** | **105** | **19** | **124** |

Dead/inert found: Broadcast "News refresh" and "Holidays refresh" rows are
toast-only (`bc_refresh_news`/`bc_refresh_holidays` schema keys exist but no
UI writes them; news refresh hard-coded 1440 min). Provider Key pill inert
for no-key providers; 2/18 lyric providers (`original_line`,
`youtube_plain`) are `usable=false` yet expose switch+Test. Colour /
animation / font pickers do **not** live on sub-pages (Labels
`showLabelColorDialog` :3454, `showLabelAnimationDialog` :3625, Adjust font
in `buildAdjust` :2738).

### Schema (Part C2)

120 entries: **111 exportable, 120 importable, 0 export-only, 9 import-only**
(legacy global style). Privileged (3, stripped on import without explicit
confirm): `start_boot`, `shizuku_enabled`, `root_enabled`. Deliberately
never exported: lyrics/weather API keys, root/Shizuku grant state, caches,
Broadcast location, nav/transient state. Export format v23 (import 1–23);
export app name "ModernOverlayInfo New UI", legacy "ModernOverlayInfo"
accepted on import.

**Gap (owner decision, prompt rule 2):** per-mode Broadcast switches
`bc_mode_<modeId>` (`Broadcast.java:512`, `MainActivity.java:5163`) are
absent from `SettingsSchema` — the only sub-page setting family lost on
export/import; restore resets them to type defaults.

### P11 verdict: confirmed (Part C2)

Contrast is strong, strings/TalkBack/font-scale are weak.

- Contrast (WCAG computed): all main pairs ≥4.5:1; worst FAINT `#AAA0C4`
  on PANEL2 `#3B2F52` = 4.98:1; TEXT/BG 16.21:1. Failures only in dimmed
  states (precise row alpha 0.45 → 2.29–3.79:1; alert chip OFF alpha 0.65
  → ~3.72:1).
- Text: min 8.5sp (badge); 39/192 captured `Theme.text` calls <12sp,
  130 <14sp (prompt §4 floor 12, body 14). Text is sp (scales, unclamped)
  but 69× `singleLine` + fixed-height nav/chips → font-scale 2.0 clipping
  likely, device-unproven.
- Touch <48dp: label drag handle 18×38dp (no expansion, no content
  description); animation button 34×48 and colour dot 30×48 expanded
  invisibly to 48 with **overlapping** rects (registration order wins) —
  confirms P1/§4. Elsewhere good: `MIN_TOUCH_DP=48`, ToggleView true
  48×48, steppers 48, D-pad 52.
- TalkBack: 21 direct `setContentDescription` sites in MainActivity
  (+ UiFactory helpers) vs 47 click listeners; `importantForAccessibility`
  ×0 app-wide; no headings/live regions; drag-reorder unnamed.
- **No `res/values/strings.xml`** (only `styles.xml`); ~800–1000 hardcoded
  UI strings in MainActivity alone (1818 literals total). No spacing /
  radius / text tokens; ~15 raw colours bypass Theme.

### Handoff vs code — top differences (Part C3, code wins)

1. Identity: new package/label/version/APK (above); Changelog 1 entry.
2. **41 labels** (not 40): +`lyrics`, new Media category; old 40 IDs and
   precise flags unchanged. **Left/Center/Right** groups (not L/R);
   Date defaults Left, Lyrics Center; editor cycle "To L/C/R" (= P2).
3. **Network threshold ≥30 KB/s** (`NetworkStateMachine.THRESHOLD_BPS=
   30720`, immediate hide, true-1s sampling); handoff >10 KB/s + debounce
   is gone.
4. Broadcast Feed and Lyrics are entirely post-handoff (news/holidays/
   calendar/count-days/current-weather, 22 transitions, prioritize-lyric,
   offline dish; 18 lyric providers syllable→word→line→plain, karaoke,
   16+16 animation pickers, cache TTL, master switch + QS tile).
5. Weather: Auto WeatherAPI→OpenWeatherMap→Open-Meteo (user keys, never
   exported, explicit provider = no silent fallback); rain only if
   measured precip ≥0.25mm.
6. Notification: adapter Max + temp in collapsed view, Prev/Next mode,
   Normal-mode lock-screen secret. Debug rewritten (15-function health,
   per-function thread-CPU, pause/resume). Background policy formalised
   (10s tick, fg-only animations with exceptions, Gaming exempt);
   handoff "slow down at low battery" has no implementation found.
7. Modes: no schedule/Wi-Fi/disconnect triggers; priority in data but no
   editing UI; dead `qs_tile` switch confirmed (= P9); per-label refresh
   intervals; export schema v23 + privileged confirm; `MOI_R8=1`
   references a `proguard-rules.pro` that does not exist.

### Source-text tests (Part C3)

- **110 source read sites** (94 `readAllBytes` + 16 `readString`);
  MainActivity 22, OverlayService 18, Lyrics 10, Store 8, Manifest 5,
  build.sh 4, + 24 other files/loop.
- **206 static source-text assertions** (204 `ok` + 2 `eq`; 207 runtime
  executions) ≈ 15.6% of the 1328 baseline.
- **65 depend on MainActivity.java text** (31.6% of source-text
  assertions; 39 MainActivity-only, 26 shared) — the Phase 2 move list,
  named with line numbers in Part C3 Appendix B. Concentrated in
  Broadcast page (10), labels/modes/instant-apply (9), overlay stability
  (9), QS sync (7). Grouped by behaviour: Lyrics 46, Overlay stability
  29, Home/sessions/store 27, Broadcast 21, Debug/bg-CPU 19, QS sync 16,
  Notification 12, Version/build 12, Labels/modes 11, Precise 7,
  Schema 6.

---

# Phase 0 audit C1 — Sub-pages control inventory (ModernOverlayInfo New UI)

Scope: Charger Data Check, Lyrics Providers, Broadcast Feed settings, Debug, What's new, Alerts section, and picker dialogs reachable from those. No code changed. Owner override read: separate new app v1.0.0-beta, package `com.modern.overlayinfo.newui`, Phase 0 = audit only.

Sources: `MainActivity.java` (7238 lines; line refs below), `Store.java`, `SettingsSchema.java`, `Broadcast.java`, `Lyrics.java`, `LyricsCache.java`, `LyricAnimations.java`, `WeatherProviders.java`, `DebugLog.java`, `Changelog.java`, `OverlayService.java` (consumption/default cross-checks only).

## Counting rule

- One table row = 1 control **type**: a row, switch, stepper (minus/plus together), chip-group, or distinct dialog action/field.
- Dynamic lists (providers, keywords, count days, candidates, per-mode switches) count as 1 control type; dynamic row count noted. Distinct sub-actions inside a dynamic row (e.g. provider drag/Key/Test/switch) are itemised in that row's Side effect, not counted separately.
- Single-choice picker dialogs are counted as their entry row (options enumerated there); standard Cancel/Close dismiss buttons are not counted. Dialogs with distinct fields/actions (manual search, key entry, count-day, keywords, diagnostics) get separate dialog-action rows in a sub-table.
- Back arrow (`subPageHeader`, MainActivity:6382) counted once per sub-page. Alerts is a Settings section, no back arrow.
- Read-only displays (kv rows, tiles, selectable text, notes, pills) are listed as non-controls where relevant, not counted.

## Counts summary

| Screen | Page control types | Dialog-action types | Total types | Notes |
|---|---:|---:|---:|---|
| Charger Data Check | 4 | 0 | 4 | Max 3 visible at once (Enable/Request XOR Refresh+Copy) |
| Lyrics Providers | 33 | 12 | 45 | Incl. 4 conditional/dynamic types; 18 provider rows |
| Broadcast Feed | 47 | 7 | 54 | Dynamic: count days, keywords, per-mode switches (1 type each) |
| Debug | 8 | 0 | 8 | Filter chips = 1 chip-group (4 chips) |
| What's new | 1 | 0 | 1 | Back arrow only; cards read-only |
| Alerts (Settings section) | 12 | 0 | 12 | System ringtone picker folded into Alert sound row |
| **Total** | **105** | **19** | **124** | |

---

## 1. Charger Data Check — `buildChargerPage` :6399, `updateChargerLive` :6409

Entry side effect (not a control): opening the page, if root enabled+granted and not yet requested this session, fires one deep root read `Precise.test(...)` (:6404-6407). Live values re-render via `updateChargerLive()` (host rebuilt) on precise-data callbacks.

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | ← Back (tap) | none (nav state) | — | `showTab(NavState.parentTab(subPage))` |
| 2 | "Enable Root Mode" / "Request root" pill (only when root off or not granted; label conditional) | `root_enabled` (via `setRootMaster(true)`→`Store.setRootEnabled`, Store:880-881) / none for request path (also sets `root_enabled=true` in `requestRootAccess` :6922) | `root_enabled` default **false** (Store:880) | Enable: writes key, `Precise.setMasterEnabled(shizukuEnabled)`, refreshes Settings access rows, `OverlayService.refreshNow()`, then requests root if no grant hint. Request: toast + `Precise.requestRootAccess` (su prompt); on grant `Precise.test` deep read. Page re-renders when grant state changes |
| 3 | "Refresh" pill (only when root on+granted) | none | — | `chargerDeepRequested=true`; `Precise.test(this, store)` deep root re-read (adapter identity/PDOs/live); immediate `updateChargerLive()` re-render |
| 4 | "Copy diagnostics" pill (only when root on+granted) | none | — | Clipboard ← `Precise.diagnosticReport(store)`; toast. No pref write |

Read-only (not controls): Root status kv; ADAPTER card (Name / Adapter ID / Protocol+PD revision / Max available / Advertised PDOs, "Not reported" when empty — never guessed); AVAILABLE PROTOCOLS rows (`protocolRow`, active highlighted, passive PDO data only, no probing); LIVE card (Charger live V·A, Battery V-A·W, Temp, Session started, Source, "Deep root read…" while loading). All values from `Precise.value(...)` in-memory cache / `Battery` / `Sessions`, no preference keys.

## 2. Lyrics Providers — `buildLyricsPage` :5211

Helpers: `lyricsMasterRow` :5789, `lyricsProviderRow` :5547, `attachProviderDrag` :5689, `lyricsStepperRow` :5836 (tap/hold-repeat, in-place value, `OverlayService.refreshNow()` per step), `switchRow` :6660 (writes key, then `after` callback), `accessRow` :6616.

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | ← Back | none | — | Return to parent tab |
| 2 | "Lyrics service" master switch (whole row toggles; synced with Lyrics QS tile) | `lyrics_master_on` (`Lyrics.MASTER_KEY`, Lyrics:164; commit write) | **true** (Lyrics:165-166) | `Lyrics.setMasterOn`: OFF = zero lyric work (unbind notification listener, cancel fetch, drop in-memory lyric/media cache, remove lyric notification, QS tile update); ON = rebind listener + `reconcileService()`. Both: `OverlayService.refreshNow()` |
| 3 | "Now playing" access row (status subtitle) | none | — | No notification access → opens system Notification Listener settings. With access → rebuilds lyrics page (`showSubPage("lyrics")`, refreshes detected song) |
| 4 | "Detected song" access row *(conditional: song detected)* | none | — | Rebuilds lyrics page only (refresh). No key, no fetch |
| 5 | "Cleaned search" access row *(conditional: song detected)* | none | — | Opens Manual lyric search dialog (see dialog table) |
| 6 | "Manual lyric search" access row | none (result in in-memory `lyricsManualMsg`/`lyricsCandidates`) | — | Opens Manual lyric search dialog |
| 7 | Candidate rows *(dynamic: 0..n after manual search; 1 type)* | writes `lyrics_overrides` on pick (via `Lyrics.applyCandidate`→`applyCandidateSync`, Lyrics:2287) | `lyrics_overrides` default `""` | Tap: fetch/apply candidate, persist per-song manual override, cache lyric, swap overlay lyric immediately, toast, clear candidate list, rebuild page. Blocked with message if master OFF |
| 8 | "Lyrics diagnostics" access row | none | — | Opens diagnostics dialog (read-only text + Copy) |
| 9 | "Wrong lyrics / Retry" access row | mutates `lyrics_overrides`, `lyrics_cache`, `lyrics_negative` (Lyrics:2023-2050) | — | Drops cached match+negative+manual override for current song, session-excludes rejected candidate/source (in-memory `wrongExcluded`), `OverlayService.refreshNow()` → refetch; toast; rebuild page |
| 10 | "Clear manual match" access row *(conditional: override exists for detected song)* | `lyrics_overrides` (+ drops `lyrics_cache`/`lyrics_negative` entry via `dropCachedFor`) | — | Removes override, back to automatic matching, `refreshNow()`, toast, rebuild page |
| 11 | Provider rows *(dynamic: 18 rows, `Lyrics.PROVIDERS` Lyrics:78-117; 1 type)* — sub-actions: drag handle (reorder), Key/Key ✓/tier pill, Test pill, enable switch | order: `lyrics_source_order`; enable: `lyrics_source_on_<pid>`; key: see dialog table | order default = PROVIDERS list order (syllable→word→line→plain, Musixmatch last; `lyrics_source_order` default `""`→sanitized default, Lyrics:149-157); enable default **true** each (Lyrics:158-160) | Drag: rewrites `lyrics_source_order` (comma-joined ids), `refreshNow()`, rebuild page. Switch: writes `lyrics_source_on_<pid>`, `refreshNow()` (next fetch tries sources in order, skipping disabled). Test: `Lyrics.testProvider` network probe for that provider only, status text+toast in place (no pref write; reports needs-key/master-OFF without fetching). Key pill: only clickable when `needsKey||optionalKey` (bl_syllable, qq_word, bl_line, kugou_line optional; musixmatch_line required); otherwise pill shows tier name and is inert. 2 providers `usable=false` (original_line, youtube_plain) still get switch/Test/Key-tier pill; fetch skips them, status shows "not available" note |
| 12 | "Syllable lyric animation" access row → picker dialog | `lyrics_syllable_anim` (+ legacy mirror `lyrics_word_highlight`) | default in `Lyrics.syllableAnim` (Lyrics:251-256): unset → `karaoke_reveal` if `lyrics_word_highlight` (default true) else `none` | Opens `lyricsAnimDialog(true)`; selection applies live (see dialog table) |
| 13 | "Text lyric animation" access row → picker dialog | `lyrics_text_anim` (+ legacy mirror `lyrics_typewriter`) | default in `Lyrics.textAnim` (Lyrics:257-262): unset → `typewriter` if `lyrics_typewriter` (default true) else `none` | Opens `lyricsAnimDialog(false)` |
| 14 | "Quick line changes" switch | `lyrics_quick_line` | **false** | `refreshNow()`; consumer adds +150ms offset (Lyrics:1266) |
| 15 | "Lyrics at refresh rate" switch | `lyrics_refresh_rate` | **false** | `refreshNow()`; tick interval 33ms vs 60ms (Lyrics:1760) |
| 16 | "Romanization" switch | `lyrics_romanization` | **false** | `Lyrics.clearCache(store)` + `refreshNow()` → refetch with roman track |
| 17 | "Translation" switch | `lyrics_translation` | **false** | `clearCache` + `refreshNow()` → refetch; skipped if song already in target language |
| 18 | "Translate into" access row → language dialog | `lyrics_translate_lang` | `"en"` | Opens `lyricsLangDialog` (9 languages: en/ms/zh/ja/ko/id/ar/hi/es); pick writes key, `clearCache`, `refreshNow()`, rebuild page |
| 19 | "Google Translate fallback" switch | `lyrics_google_translate` | **false** | `clearCache` + `refreshNow()`; when on, lyric lines may be POSTed to Google Translate only if source has no translation (Lyrics:2840) |
| 20 | "Translation second line" switch | `lyrics_trans_second_line` | **true** | `refreshNow()`; off = translation replaces lyric line |
| 21 | "Text size" stepper 50–200% step 10 (hold-repeat) | `lyrics_text_size_pct` | **100** | Writes per step, in-place value, `refreshNow()` (overlay lyric text size). Note: SettingsSchema import clamp is 40–200, wider than UI 50–200 |
| 22 | "Line weight" access row → single-choice dialog (Theme default/Normal/Bold) | `lyrics_line_weight` | `"Theme default"` | Pick writes key, `refreshNow()`, rebuild page |
| 23 | "Translation size" stepper 40–150% step 10 | `lyrics_trans_size_pct` | **80** | Per step write + `refreshNow()` |
| 24 | "Timing offset (+ = earlier)" stepper −10000..10000ms step 100 | `lyrics_offset_ms` | **0** | Per step write + `refreshNow()` |
| 25 | "Word-synced trim" stepper −5000..5000ms step 100 | `lyrics_word_trim_ms` | **0** | Per step write + `refreshNow()` |
| 26 | "Line-synced trim" stepper −5000..5000ms step 100 | `lyrics_line_trim_ms` | **0** | Per step write + `refreshNow()` |
| 27 | "Synced lyrics only" switch | `lyrics_synced_only` | **false** | `refreshNow()`; plain tier never shown/fetched as fallback (Lyrics:1353,2593) |
| 28 | "Allow plain lyrics" switch | `lyrics_allow_plain` | **true** | `refreshNow()`; plain fallback gate (both this and #27 consulted) |
| 29 | "Show line while paused" switch | `lyrics_show_paused` | **false** | `refreshNow()`; off hides label when paused (Lyrics:1292) |
| 30 | "Marquee long lines" switch | `lyrics_marquee` | **false** | `refreshNow()`; off = ellipsize |
| 31 | "Max line width" stepper 60–600dp step 10 | `lyrics_max_width_dp` | **220** | Per step write + `refreshNow()` (slot width) |
| 32 | "Auto-delete cached lyrics" access row → dialog (1 day/7 days/30 days/Never) | `lyrics_cache_ttl_days` | **30** (default in `LyricsCache.cacheTtlDays`, LyricsCache:20-23; 0=Never; invalid→30) | Pick writes key, immediately `Lyrics.pruneExpiredCache` (no-op if master OFF), toast with removed count, `refreshNow()`, rebuild page |
| 33 | "Cached songs" access row (count/KB subtitle) → confirm dialog | mutates `lyrics_cache` (blob) | — | Confirm "Clear": `Lyrics.clearCache`, `refreshNow()`, rebuild page. Overrides kept |

### Lyrics dialog actions (`lyricsAnimDialog` :5415, `lyricsManualDialog` :5491, `lyricsDiagnosticsDialog` :5527, `lyricsKeyDialog` :5645, `lyricsLangDialog` :5745)

| # | Dialog control | Preference key | Default | Side effect |
|---|---|---|---|---|
| D1 | Animation option row (16 options each; syllable: Karaoke reveal/fill, Word highlight, Pop, Bounce, Wave, Glow, Shimmer, Underline sweep, Pulse, Fade, Blur in, Elastic, Swing, Roll, None — `LyricAnimations.SYLLABLE`; text: Typewriter fast, Fade, Slide up/down/left/right, Pop, Bounce, Wave, Glow, Shimmer, Blur in, Flip, Zoom, Elastic, None — `LyricAnimations.TEXT`) | `lyrics_syllable_anim` or `lyrics_text_anim` (+ mirror `lyrics_word_highlight` = anim≠none / `lyrics_typewriter` = anim=typewriter, Lyrics:263-274) | see rows 12–13 | Writes immediately on tap (no Apply), preview sample restarts, `OverlayService.refreshNow()` — real overlay changes while dialog open |
| D2 | Animation dialog "Done" | none | — | `refreshNow()`, rebuild lyrics page (subtitle refresh), dismiss stops preview animator |
| D3 | Manual search: Title field (prefilled cleaned title) | none | cleaned title or empty | Input to search only |
| D4 | Manual search: Artist field (prefilled cleaned artist) | none | cleaned artist or empty | Input to search only |
| D5 | Manual search: "Search" | none directly (results in-memory) | — | `Lyrics.manualSearch` across sources (network; blocked if master OFF), candidates appear as rows #7, page rebuilds |
| D6 | Diagnostics: "Copy" (text selectable) | none | — | Clipboard ← diagnostics text (raw/cleaned metadata, attempts/scores); toast |
| D7 | Provider key dialog: password field + "Save" | shared: `lyrics_key_betterlyrics` (bl_*, qq_word, kugou_line), `lyrics_key_musixmatch` (musixmatch*), else `lyrics_key_<pid>` (Lyrics:275-293) | `""` (no key) | Empty input keeps existing key; non-empty replaces. Never prefilled/shown, FLAG_SECURE. `refreshNow()`, rebuild page. Keys absent from SettingsSchema → never export/import |
| D8 | Provider key dialog: "Clear" | same keys as D7 | — | Writes `""`, rebuild page (note: no `refreshNow()` on Clear path, unlike Save) |
| D9 | Language option (9 items) | `lyrics_translate_lang` | `"en"` | See row 18 |
| D10 | Line weight option (3 items) | `lyrics_line_weight` | `"Theme default"` | See row 22 |
| D11 | Cache TTL option (4 items) | `lyrics_cache_ttl_days` | 30 | See row 32 |
| D12 | Clear-cache confirm "Clear" | `lyrics_cache` | — | See row 33 |

Provider inventory (18 rows, default order): bl_syllable (Better Lyrics, syllable, optional key), unison_syllable, bini_syllable, unison_word, qq_word (optional key), netease_word, bl_line (optional), unison_line, bini_line, lrclib_line, kugou_line (optional), netease_line, original_line (**not usable**), unison_plain, lrclib_plain, netease_plain, youtube_plain (**not usable**), musixmatch_line (key required).

## 3. Broadcast Feed settings — `buildBroadcastPage` :4625

Helpers: `broadcastMasterRow` :4458, `broadcastSwitch` :4490 (= `switchRow` + `bc_cond_*` cache-bust / countday focus / else `OverlayService.broadcastChanged()`), `broadcastChoiceRow` :4519 (single-choice dialog; pick → write, subtitle in place, `broadcastChanged()`, optional `after`), `broadcastStepperRow` :4541 (hold-repeat, in-place, `broadcastChanged()` per step), `broadcastRefreshRow` :5181. Entry side effect: `Broadcast.migrateKeys(store, true)` cache-key migration (:4626).

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | ← Back | none | — | Return to parent tab |
| 2 | Preview text (tap) | none | — | `animateBroadcastPreview()`: plays chosen transition on preview + `OverlayService.previewBroadcastAnimation()` on real centre item. Preview uses current mode style (mode fields, read-only here) |
| 3 | "Banner" master switch (whole row toggles; synced with Broadcast QS tile) | `broadcast_on` (`Broadcast.MASTER_KEY`, Broadcast:49; synchronous commit) | **true** (Broadcast:211) | `Broadcast.setMasterOn`; ON also `requestBroadcastPermissions()` (coarse location + read calendar if missing) + `reconcileService()`; both `broadcastChanged()`. OFF = no fetch/rotate work |
| 4 | "Prioritize lyric mode" switch | `bc_prioritize_lyric` | **true** | `broadcastChanged()`; lyric showing ⇒ banner fetch/rotate fully off (Broadcast:515-523) |
| 5 | "Global holidays" switch | `bc_world` | **true** (`contentOn` default true except news, Broadcast:450) | `broadcastChanged()`; worldwide observances, day itself only |
| 6 | "Local holidays" switch (subtitle country·state) | `bc_malaysia` (legacy key name, any country) | **true** | `broadcastChanged()` |
| 7 | "Count days" switch | `bc_countday` | **true** | ON: `OverlayService.broadcastFocus("countday")` shows one immediately; OFF: `broadcastChanged()` |
| 8 | "Current conditions" switch | `bc_conditions` | **true** | `broadcastChanged()`; weather item gate |
| 9 | "News keywords" switch | `bc_news` | **false** (only content default-off) | `broadcastChanged()` |
| 10 | "Calendar" switch | `bc_calendar` | **true** | `broadcastChanged()` |
| 11 | "Country" choice row → single-choice dialog (48 countries, `Broadcast.COUNTRIES` Broadcast:569-593) | `bc_country` (+ resets `bc_subdivision` to `""`) | `"MY"` (Malaysia; default in `Broadcast.countryCode` Broadcast:736-740, invalid→MY) | Writes both keys, `broadcastChanged()` (choice-row), subtitles sync in place; holiday cache key changes ⇒ full-year refetch on next due check |
| 12 | "State / province" choice row → dialog ("National only" + subdivisions of selected country; countries without subdivisions show only "National only") | `bc_subdivision` | `""` (national only) | Writes key, `broadcastChanged()`, subtitles sync |
| 13 | Count-day chip "Delete" *(dynamic: 0..n rows; 1 type)* | `bc_countdays` (newline `name\|y-mo-d` list; default `""`) | empty list | Removes matching entry, row removed in place (no rebuild), `broadcastChanged()` |
| 14 | "Add count day" access row → name dialog + date picker | `bc_countdays`, forces `bc_countday=true` | — | See dialog table; on date pick appends entry, `broadcastFocus("countday")`, rebuilds broadcast page |
| 15 | "Refresh weather now" access row | writes fetch timestamps/cache (`bc_conditions_at` etc. via `Broadcast.refreshWeatherAsync`) | — | Manual fetch bypassing timer (still internet/location gated); subtitle updates in place (Updated HH:mm / No internet / Location needed) |
| 16 | "Weather provider" choice row → dialog (Auto (WeatherAPI→OpenWeatherMap→Open-Meteo) / WeatherAPI.com / OpenWeatherMap / Open-Meteo; `WeatherProviders.IDS/LABELS`) | `bc_weather_provider` (+ `bc_conditions_at=0`) | `"auto"` (default in `Broadcast.weatherProvider` Broadcast:481-484) | Writes key, busts weather timestamp, immediate `refreshWeatherAsync`, `broadcastChanged()` |
| 17 | "WeatherAPI.com key" access row → key dialog | `bc_weatherapi_key` | `""` | See dialog table; absent from SettingsSchema (never export/import/log) |
| 18 | "OpenWeatherMap key" access row → key dialog | `bc_owm_key` | `""` | Same as #17 |
| 19 | "Temperature" switch | `bc_cond_temp` | **true** (`conditionOn` default, Broadcast:475) | Writes, `bc_conditions_at=0` (force refetch), `broadcastChanged()` |
| 20 | "Feels like" switch | `bc_cond_feels` | **true** | Same pattern as #19 |
| 21 | "Humidity" switch | `bc_cond_humidity` | **true** | Same |
| 22 | "Air quality (AQI)" switch | `bc_cond_aqi` | **true** | Same |
| 23 | "Rain now" switch | `bc_cond_rain` | **true** | Same |
| 24 | "Wind" switch | `bc_cond_wind` | **true** | Same |
| 25 | "UV index" switch | `bc_cond_uv` | **true** | Same |
| 26 | Keyword chip "Delete" *(dynamic: 0..n; 1 type)* | `bc_keywords` (newline list; `setKeywords` also `bc_news_at=0`) | `""` empty | Removes keyword, row removed in place, `refreshNewsAsync` + `broadcastChanged()` |
| 27 | "Add keywords" access row → bulk-input dialog | `bc_keywords`, forces `bc_news=true` | — | See dialog table; dedupe case-insensitive, `refreshNewsAsync`, rebuild page |
| 28 | "Headlines per keyword" choice row → dialog (1/2/3/5/8/10) | `bc_news_per_keyword` | **3** (default in `Broadcast.newsPerKeyword` Broadcast:526-528) | Writes, `refreshNewsAsync` (daily cache rebuilt with new count), `broadcastChanged()` |
| 29 | "Refresh news now" access row | fetch cache/timestamp `bc_news_at` via `refreshNewsAsync` | — | Manual fetch bypassing once-a-day gate; subtitle in place (cached count/updated/failed/add-keyword) |
| 30 | "Calendar to show" choice row → dialog ("All calendars" + device calendars) | `bc_calendar_id`, `bc_calendar_name` (+ `bc_cal_at=0`) | id `"-1"`, name `"All calendars"` | Pick writes id+name, busts calendar timestamp, `broadcastChanged()`. Without calendar permission, pick instead triggers `requestBroadcastPermissions()` and writes nothing |
| 31 | "Display duration" choice row → dialog (3/5/8/10/15s) | `bc_duration` | **8** (default in `Broadcast.durationSec` Broadcast:491-495; invalid→8) | Writes, `broadcastChanged()`; long items still get rolling time (Broadcast:166-175) |
| 32 | "Banner width" stepper 120–400dp step 10 | `bc_slot_dp` | **260** | Per step write + `broadcastChanged()` (fixed centre slot width) |
| 33 | "Banner height" stepper 16–48dp step 2 | `bc_slot_h_dp` | **24** | Per step write + `broadcastChanged()` |
| 34 | "Banner position X" stepper −200..200dp step 5 | `bc_pos_x_dp` | **0** | Per step write + `broadcastChanged()` |
| 35 | "Banner position Y" stepper −24..200dp step 2 | `bc_pos_y_dp` | **0** | Per step write + `broadcastChanged()` |
| 36 | "Offline icon size" stepper 12–64dp step 2 | `bc_offline_icon_dp` | **24** | Per step write + `broadcastChanged()` (satellite-dish offline icon) |
| 37 | "Transition animation" choice row → dialog (22: Fade, Slide up/down/left/right, Rise, Drop, Flip, Zoom, Pop, Pulse, Elastic, Swing, Roll, Stretch, Blur, Typewriter, Wave, Glow, Shimmer, Random, None — `Broadcast.ANIMATIONS` Broadcast:70-76) | `bc_animation` | `"Fade"` (default in `Broadcast.animation` Broadcast:496-500; invalid→Fade) | Writes, `broadcastChanged()`, auto-plays preview after 60ms |
| 38 | "Animation speed" stepper 200–2000ms step 50 | `bc_anim_ms` | **700** | Per step write + `broadcastChanged()` |
| 39 | "Preview animation" access row | none | — | Same as preview tap (#2) |
| 40 | "Location auto update" switch (subtitle = location name) | `bc_location_auto` | **true** | Writes; ON also `requestBroadcastPermissions()` + `Broadcast.updateLocation` (writes `bc_lat`/`bc_lon`/`bc_loc_name`/`bc_loc_at`, not exported); both `broadcastChanged()` |
| 41 | "Location permission" access row (Granted/Tap to grant) | none (system permission) | — | `requestBroadcastPermissions()`: requests ACCESS_COARSE_LOCATION and/or READ_CALENDAR (both, whichever missing) |
| 42 | "Weather (current) refresh" choice row → dialog (1/5/10/15/30/60m) via `broadcastRefreshRow("conditions")` | `bc_refresh_conditions` (+ `bc_conditions_at=0`) | **15** (default in `Broadcast.refreshMin` Broadcast:501-508) | Writes interval, busts timestamp ⇒ due immediately, `broadcastChanged()` |
| 43 | "News refresh" access row | none | — | **Toast only** ("News updates once a day"). No key written; `bc_refresh_news` exists in SettingsSchema and `refreshMin("news")` is hard-coded 1440 ignoring any stored value |
| 44 | "Calendar refresh" choice row → dialog (15/30/60/120/1440m) via `broadcastRefreshRow("calendar")` | `bc_refresh_calendar` (+ `bc_cal_at=0`) | **30** (default in `Broadcast.refreshMin`) | Writes interval, busts timestamp, `broadcastChanged()` |
| 45 | "Holidays refresh" access row | none | — | **Toast only** ("Holidays are cached for the year"). `bc_refresh_holidays` in SettingsSchema but no UI writer; holiday refetch is year/country-key driven |
| 46 | "<Mode> mode" switches *(dynamic: one per mode incl. custom; 1 type)* | `bc_mode_<modeId>` | default in `Broadcast.modeOn` (Broadcast:509-513): **true** except landscape/gaming types **false** (passed as `def` to switchRow) | Writes per-mode key, `broadcastChanged()`. **Not in SettingsSchema** → not exported/imported (see findings) |
| 47 | "Add Broadcast QS tile" access row | none | — | API ≥33: `requestAddBroadcastTile()` system prompt; below: subtitle says add from QS edit (tap still calls request path) |

### Broadcast dialog actions (`weatherKeyDialog` :5613; inline dialogs in `buildBroadcastPage`)

| # | Dialog control | Preference key | Default | Side effect |
|---|---|---|---|---|
| D1 | Count-day name field + "Pick date" | none until date picked | empty (empty name aborts) | Opens `DatePickerDialog` (today preselected) |
| D2 | Date picker confirm | `bc_countdays` append, `bc_countday=true` | — | `broadcastFocus("countday")`, rebuild broadcast page |
| D3 | Keywords bulk field + "Add" (comma/semicolon/newline) | `bc_keywords`, `bc_news=true` | empty (no-op if parse empty, still rebuilds) | Dedupe, `refreshNewsAsync`, `broadcastChanged()`, rebuild page |
| D4 | Weather key field + "Save" (per provider row #17/#18) | `bc_weatherapi_key` / `bc_owm_key` (+ `bc_conditions_at=0`) | `""` | Empty keeps existing; never prefilled, FLAG_SECURE; `refreshWeatherAsync`, rebuild page |
| D5 | Weather key "Clear" | same + `bc_conditions_at=0` | — | Writes `""`, `refreshWeatherAsync`, rebuild page |
| D6 | Any `broadcastChoiceRow` option pick (country/state/provider/headlines/calendar/duration/animation/refresh rows) | per row above | per row | Counted in entry row; listed here for completeness — write + in-place subtitle + `broadcastChanged()` (+ row-specific after) |
| D7 | Calendar choice pick without permission | none | — | Permission request instead of write (row #30) |

(D6/D7 are cross-references to entry rows, included in the 7 dialog-action count as the choice-pick and permission-branch behaviours; the other 5 are D1–D5.)

## 4. Debug page — `buildDebugPage` :5870

Live region updated in place by `updateDebugLive()` :6059 (per-minute Add/Remove/Update tiles, root fetch summary/count, CPU profile text, filtered log snapshot with scroll preservation). No page rebuild on tick.

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | ← Back | none | — | Return to parent tab |
| 2 | "Debug log" switch | `debug_log_enabled` (`DebugLog.PREF`, DebugLog:24) | **true** (DebugLog:46,59-60) | `DebugLog.setEnabled` persists + gates all capture (off = zero log work); toast; `updateDebugLive()` |
| 3 | "Pause debug" / "Resume debug" pill (label/state conditional) | none — in-memory `DebugLog.paused` only, not persisted | **false** (not paused; resets on process death) | `DebugLog.setPaused`: paused = no new capture, existing log kept; toast; live refresh |
| 4 | Filter chips All / Overlay / Root / ● Errors (chip-group) | none — in-memory `debugFilter` field (MainActivity:52), not persisted | `"All"` | Restyles chips, `updateDebugLive()` re-filters snapshot/count; also scopes Copy/Share/Export report |
| 5 | "Export log (.md)" pill | none | — | `DebugLog.flush()` + system CREATE_DOCUMENT picker (`text/markdown`, generated filename); result handler (:7048) writes `DebugLog.markdownReport(filter,…)`; cancel/failure toasts |
| 6 | "Copy" pill | none | — | Flush; clipboard ← `DebugLog.report(debugFilter, version)`; toast |
| 7 | "Share" pill | none | — | Flush; ACTION_SEND chooser with report text |
| 8 | "Clear" pill | none (clears in-memory/file log buffer) | — | `DebugLog.clear()`; toast; live refresh. No confirmation dialog |

Read-only (not controls): "window 60s" pill; Add/Remove/Update per-min tiles; Root precise fetch summary+count; CPU profile selectable monospace text; Last events count + selectable log text in 260dp scroll view; privacy note.

## 5. What's new — `buildWhatsNewPage` :6522

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | ← Back | none | — | Return to parent tab (Settings; reached by tapping App version, no separate row) |

Everything else read-only: subtitle "App version v<version>"; one card per `Changelog.entries()` (currently 1 entry: v1.0.0-beta, 3 bullets, `Changelog.java`), newest first, "Latest" badge on first. No tappable cards, no keys.

## 6. Alerts section — `buildAlertsSection` :6150 (in Settings; `alertCard` :6262, `alertStyleChip` :6344, `previewAlertSound` :6240, `chooseAlertSound` :7013)

| # | Control (label / type) | Preference key | Default | Side effect |
|---|---|---|---|---|
| 1 | "Alert at 80%" master switch (ON/OFF text) | `alert80_on` | **true** | Writes; updates "🔔 n active" pill; `reconcileService()` (charge-only service start/stop) + `OverlayService.refreshNow()`. Fires once per charge session at ≥80% (`alert80_fired` internal flag, not a UI key) |
| 2 | 80% "Notify" chip | `alert80_notification` | **true** | Writes + chip restyle only (no service call; read at fire time, OverlayService:3221) |
| 3 | 80% "Sound" chip | `alert80_sound` | **true** | Writes only; read at fire time (plays `alert_sound_uri`) |
| 4 | 80% "Vibrate" chip | `alert80_vibration` | **true** | Writes only; read at fire time |
| 5 | 80% "Flash" chip | `alert80_flash` | **false** (only chip default-off: `!"_flash".equals(...)` :6329) | Writes only; read at fire time (overlay window flash) |
| 6 | "Fully charged" master switch | `alert_full_on` | **true** | Same as #1. Fires only at 100% AND battery current near zero (`alert_full_fired` internal) |
| 7 | Fully charged "Notify" chip | `alert_full_notification` | **true** | Writes only |
| 8 | Fully charged "Sound" chip | `alert_full_sound` | **true** | Writes only |
| 9 | Fully charged "Vibrate" chip | `alert_full_vibration` | **true** | Writes only |
| 10 | Fully charged "Flash" chip | `alert_full_flash` | **false** | Writes only |
| 11 | "Alert sound" card (tap; subtitle = sound name) → system ringtone picker | `alert_sound_uri`, `alert_sound_name` (written in `onActivityResult` req 42, :7073-7089) | uri `""` (= system default notification sound), name `"Default"` | Picker: TYPE_NOTIFICATION, show default+silent, existing uri preselected. Pick: writes uri+title, previews it immediately, rebuilds Settings tab. Silent: uri=`"silent"`, name=`"Silent"`. Cancel: no write. No picker app: toast |
| 12 | ▶ Play preview button (inside sound card, own click) | none (reads `alert_sound_uri`) | — | `previewAlertSound()`: silent→toast; empty/invalid→default notification uri; stops previous preview, plays ringtone. Does not open picker |

Read-only: "Charging alerts" title, active-count pill, card subtitles.

## 7. Colour / animation / font pickers — NOT on these sub-pages

- Per-label colour picker: Labels tab label row colour dot → `showLabelColorDialog(id)` MainActivity:3454 (writes `label_colors` blob via `Store.setLabelColor`). Not reachable from any C1 sub-page.
- Per-label animation picker: Labels tab label row animation button → `showLabelAnimationDialog(id)` :3625 (writes `label_animations` blob). The only animation pickers in C1 scope are lyric animations (Lyrics rows 12–13) and Broadcast transition (Broadcast row 37).
- Font picker: Labels > Adjust (`buildAdjust` :2738, font row ~:2886; also Modes hero font dialog ~:2049) — mode field `Mode.font` (default `"Default"`, Store:56), saved in `modes` JSON. Broadcast preview and lyric label inherit current mode font read-only.
- Sound picker in scope: Alerts only (row 11). Calendar/country/state/keywords/count-days/weather-key dialogs: Broadcast rows 11–14, 17–18, 27, 30 + dialog table.

## 8. No-key / dead-looking / notable findings

1. **Toast-only rows (look like settings, write nothing):** Broadcast "News refresh" (#43) and "Holidays refresh" (#45). Their schema keys `bc_refresh_news` / `bc_refresh_holidays` exist in SettingsSchema (export/import) but no UI writes them; `Broadcast.refreshMin("news")` hard-codes 1440. Imported values for these keys are inert.
2. **`bc_mode_<modeId>` not in SettingsSchema** — per-mode Broadcast show/hide (Broadcast #46) is the only C1 setting family that does not export/import; a settings restore silently resets it to type-based defaults. (Custom mode ids in the key also can't be schema-enumerated as-is.)
3. **API keys deliberately key-only, no schema:** `lyrics_key_betterlyrics`, `lyrics_key_musixmatch`, `bc_weatherapi_key`, `bc_owm_key` — absent from SettingsSchema by design (never export/import/log, FLAG_SECURE dialogs, never prefilled). Must stay out of any redesign export surface.
4. **Inert sub-controls:** provider Key pill for no-key providers shows tier name, not clickable (Lyrics #11); 2 of 18 providers `usable=false` (original_line, youtube_plain) still expose switch+Test. Test on a needs-key provider without key / master OFF reports without fetching.
5. **Refresh-only rows:** Lyrics "Detected song" (#4) and "Now playing" with access (#3) only rebuild the page; Charger page has no settings at all (actions only).
6. **Non-persisted state:** Debug pause and filter (Debug #3–4) are in-memory only; process death resets to unpaused/All while `debug_log_enabled` persists (default ON).
7. **Asymmetric side effects:** lyrics key Clear does not `refreshNow()` (Save does); alert style chips write with no service/overlay call (read at fire time) while alert masters reconcile service; Broadcast condition switches bust `bc_conditions_at` but content switches (#5–10) do not bust fetch timestamps.
8. **Forced companion writes:** adding a count day forces `bc_countday=true`; adding keywords forces `bc_news=true`; choosing country clears `bc_subdivision`; lyric animation pickers also write legacy mirrors `lyrics_word_highlight`/`lyrics_typewriter`; weather provider/key changes bust `bc_conditions_at` and fetch immediately.
9. **Cache-clearing switches:** Romanization/Translation/Google-fallback/language change clear the whole lyrics cache + refetch (Lyrics #16–19, D9) — heavier than neighbouring `refreshNow()`-only switches; redesign must preserve or explicitly re-decide.
10. **Defaults worth pinning in redesign:** Broadcast master ON, news content OFF (only one), `bc_malaysia` legacy key for local holidays of any country, country MY, duration 8s, animation Fade/700ms, weather refresh 15m, calendar refresh 30m, headlines/keyword 3; Lyrics master ON, cache TTL 30d, translation second line ON, allow-plain ON, everything else in LYRICS/DISPLAY mostly OFF; Alerts masters+Notify/Sound/Vibrate ON, Flash OFF; Debug log ON by default.
11. **Schema/UI range mismatch:** `lyrics_text_size_pct` UI 50–200 vs schema clamp 40–200 (imported 40–49 displays/steps from below UI min; stepper clamps on step).
12. **Destructive without confirm:** Debug Clear (no dialog) vs lyrics cache Clear (confirm dialog) vs keyword/count-day Delete (immediate, in-place, no undo).

---

# Phase 0 audit C2 — SettingsSchema/Store + Theme/UiFactory/styles (P11)

Repo: `~/workspace/projects/ModernOverlayInfo-new-ui` (separate new app, v1.0.0-beta per
`UIUX_AGENT_PROMPT.md` owner override 2026-12-30; base = original v1.10.25-stable, identity only).
Phase 0 = audit only. No code changed, nothing committed.
Scope: `SettingsSchema.java` (491 lines), `Store.java` (1279), `Theme.java` (548),
`UiFactory.java` (203), `MainActivity.java` (7238, greps only), `res/values/styles.xml`,
plus pref-key greps in `Broadcast.java`, `Lyrics.java`, `WeatherProviders.java`, `BlobStore.java`.
P11 = "UI strings are hard-coded. Check contrast, font scale and TalkBack labels."
Section 4 target: tokens once (spacing 4/8/12/16/24; radius 12 rows / 20 cards / 28 sheets;
text 20 titles / 16 section / 14 body / 12 minimum); touch ≥48×48dp without overlapping
expanded areas; contrast ≥4.5:1, state never colour alone; font scale 1.0/1.3/2.0 no clipping;
strings in touched screens → `res/values/strings.xml`.

---

## 1. SettingsSchema / Store

### 1.1 Counts (emulating `buildTable()` loops exactly; no duplicate keys)

| Metric | Count |
|---|---|
| Total schema entries (`SettingsSchema.TABLE`) | **120** |
| Exportable | **111** |
| Importable | **120** (every entry) |
| Privileged | **3** |
| Import-only | **9** |
| Export-only | **0** |
| `alwaysExport` (written even if pref absent) | 3: `root_enabled`, `traffic_animation_speed`, `traffic_animation_type` |
| By type | BOOL 71, INT 26, STRING 21, FLOAT 2 |
| By prefix (overlap) | `lyrics_*` 44 (incl. 18 `lyrics_source_on_*`), `bc_*` 35, `alert*` 12 (2 alerts × 5 + sound uri/name) |

Export is sparse: `Store.exportJson()` skips non-`alwaysExport` keys absent from prefs
(`Store.java:938`), so a fresh install exports far fewer than 111 prefs. Import
(`sanitizePrefs`) drops unknown/non-importable/wrong-typed keys (counted as `dropped`),
clamps INT/FLOAT, truncates STRING to `maxLen` (largest: `lyrics_overrides` 262144).

Top-level export shape (not just prefs): `{app, version, modes[], prefs{}, labelColors,
labelAnimations, labelVisibility, labelRefresh}` (`Store.java:929-960`). The four label maps
are pref keys `label_colors` / `label_animations` / `label_visibility` / `label_refresh`
locally, exported under camelCase top-level names, cleaned on import (known label IDs only).
Modes are sanitized separately (`sanitizeMode`: ≤64 modes, ≤64 labels/group, dedupe IDs and
built-in types, position clamp to display long edge).

### 1.2 Privileged keys (3) — stripped on import unless explicitly confirmed

- `start_boot` (BOOL)
- `shizuku_enabled` (BOOL)
- `root_enabled` (BOOL, also `alwaysExport` so OFF round-trips)

`privilegedEnabling()` lists those that would turn ON for the confirm dialog; even turning
one OFF is stripped without confirm (local state kept). If privileged import is confirmed
and keys are absent, defaults are written in the same commit (`shizuku_enabled=true`,
`root_enabled=false`, `start_boot=true`). Note `overlay_on` is deliberately NOT privileged
(comment: only shows overlay user already permitted).

### 1.3 Import-only (9) / export-only (0)

Import-only = pre-per-mode legacy global style, migrated into every mode on import
(version <4 path in `Store.importJson`):
`draggable`, `style_x`, `style_y`, `style_spacing`, `style_opacity`, `style_interval_ms`,
`style_text_size` (FLOAT 5–28), `style_letter_spacing` (FLOAT −0.1–0.5), `style_font`.
No export-only entries: everything exported can be re-imported.

### 1.4 Deliberately NOT exported/imported (absent from TABLE; unknown keys dropped on import)

API keys (user's own, in-app only):
- Lyrics: `lyrics_key_betterlyrics`, `lyrics_key_musixmatch`, and dynamic `lyrics_key_<id>`
  (`Lyrics.java:279-290`).
- Weather: `bc_weatherapi_key`, `bc_owm_key` (`Broadcast.java:486-489`; schema comment
  explicit). Only the provider *choice* `bc_weather_provider` exports.

Grant / proof state (preference exports, grant never does):
- `root_granted`, `root_status`, `root_error`, `root_last_ok` (import preserves a grant
  recorded on *this* phone if root stays enabled; otherwise writes not-granted — never invents one).
- `shizuku_granted`.

Caches / fetched data / timestamps:
- BlobStore files (not prefs): `lyrics_cache`, `daily_totals`, `power_history`,
  `session_history` (`BlobStore.KEYS`).
- Broadcast: `bc_news_cache`, `bc_conditions_cache`, `bc_calendar_cache`, `bc_holiday_cache`,
  `bc_holiday_key`; fetch stamps `bc_news_at`, `bc_conditions_at`, `bc_cal_at`, `bc_loc_at`,
  `bc_holiday_fail_at`, `bc_wx_fail_at`, `bc_my_at` (holidays stamp written from MainActivity);
  offline flag `bc_wx_offline`; `bc_data_version` migration marker.
- `lyrics_negative` (negative-cache song corrections — note asymmetry: positive manual
  corrections `lyrics_overrides` DO export, negatives do not).

Location (privacy): `bc_lat`, `bc_lon`, `bc_loc_name` (+ `bc_loc_at` above). Schema comment:
"Location coordinates/name and fetched caches never export." `bc_country`/`bc_subdivision`
(holiday region choice) do export.

Local/transient state:
- `auto_override_mode`, `auto_override_until`, `auto_override_sig` (comment: never exported).
- `nav_state`, `nav_scroll_<tab>`, `landscape_adjust_prev`.
- Migration flags `per_mode_style_v1`, `style_init` (written by import logic, not imported as prefs;
  `style_right_edge_v1` is the exception — it IS in the schema and exports).
- `modes` itself (exported as top-level array, not a pref entry).

⚠️ Gap worth flagging (not in the "deliberate" comments): **`bc_mode_<modeId>`** — per-mode
Broadcast show/hide switches (`Broadcast.modeOn()`, MainActivity "SHOW IN MODES" card) — is
absent from the schema, so export/import silently loses per-mode Broadcast visibility and
reverts to defaults (on except Landscape/Gaming). Dynamic per-mode keys can't fit the static
table as-is; Phase 1 should decide (e.g. fold into mode JSON or a `bcModes` map) — but rule 2
says keep import/export format, so this needs owner approval, not a silent fix.

### 1.5 Format version + app-name handling

- `EXPORT_VERSION = 23` (comment: v1.10.7 banner position). Import accepts 1..23; newer is
  rejected ("newer than this app understands"), missing version defaults to 1, non-numeric rejected.
- `APP_NAME = "ModernOverlayInfo New UI"` written on export. Import accepts that **or**
  `LEGACY_APP_NAME = "ModernOverlayInfo"` (original app) — hand migration path per owner
  override; any other `app` value rejected. Missing `app` field is tolerated (only checked
  if present).
- Import is detached-validate → single prefs commit (`previewImport` / `importJson`);
  failure before commit changes nothing.

---

## 2. Theme + UiFactory + styles.xml

### 2.1 Colour tokens (Theme.java:15-42; all `Color.rgb` unless noted)

| Token | Hex | Role |
|---|---|---|
| `BG` | #17111F | page background |
| `PANEL` | #2A2138 | card |
| `PANEL2` | #3B2F52 | raised card / unselected pill / icon box |
| `PANEL3` | #211A2E | inset / segmented track |
| `TEXT` | #F3EEFA | primary text |
| `SUB` | #C4BAD6 | secondary text |
| `FAINT` | #AAA0C4 | tertiary/caption text (comment: "Phase 6 contrast") |
| `ACCENT` (live) | = `ACCENT_CHG` #FFA07A charging / `ACCENT_DIS` #6EE7C8 discharging | state accent, animated lerp on change (MainActivity:771-788) |
| `accent2()` | #FFC4A0 charging / `ACCENT2_DIS` #B7A6FF discharging | gradient partner |
| `DARK` (on-accent) | #2B1810 charging / #082622 discharging (set in MainActivity:772) | text/icon on accent fill |
| `OK` / `OK_BG` | #6EE7C8 / #183630 | semantic success |
| `WARN` / `WARN_BG` | #FFC46E / #3E2C14 | semantic warning |
| `ERROR` / `ERROR_BG` | #FF8A96 / #421E28 | semantic error |
| `LAV` | #8F7CC4 | lavender (barely used; 0 refs in MainActivity) |
| `BORDER` | transparent (argb 0) | effectively "no stroke" sentinel |
| `BORDER_SOFT` | white @ alpha 46/255 (≈18%) | hairline stroke |

styles.xml (`AppTheme`, parent `android:Theme.Material.NoActionBar`): windowBackground
#17111F (= BG ✓), navigationBarColor #1F182B (no Theme token; close to PANEL3),
statusBarColor #000000 (owner rule: solid black), colorAccent #FFB59A (≈ accent2 charging,
not an exact token), textColorPrimary #F3EEFA (= TEXT ✓). No other res values; no
`colors.xml`/`dimens.xml`/`strings.xml` (see 2.6).

Tokens are *mostly* honoured in MainActivity (TEXT ×98, FAINT ×68, SUB ×48, ACCENT ×45,
PANEL2 ×40, ACCENT_DIS ×36, BORDER_SOFT ×24, PANEL ×17, PANEL3 ×15, ACCENT_CHG ×13,
DARK ×9; WARN/OK/ERROR/BG only ×2-4 — semantic tokens under-used) but raw colours leak:
47 `Color.` refs in MainActivity, incl. `Color.rgb(8,38,34)` ×7 (= DARK discharging,
duplicated), `Color.rgb(34,26,48)` #221A30 ×6 (unnamed panel-ish), `Color.rgb(183,255,225)`
#B7FFE1 ×6 (unnamed mint text), hero gradient #3E2C54→#231834, nav bar #1B1426,
plus WHITE ×8 / BLACK ×4 / TRANSPARENT ×8. Theme itself hardcodes toggle off-track
#4A3F60, thumb #F8F6FC, cell/ring alphas. Verdict vs §4 "define tokens once": **partial** —
a token set exists, no spacing/radius/text tokens, and ~15 unnamed raw colours in use.

### 2.2 Text sizes

`Theme.text(c, s, sp, color, bold)` → `setTextSize(sp)` = **sp** (scaled by font scale ✓),
`includeFontPadding=true`. Helpers: `pillButton` 13sp, `smallButton` 12.5sp, `section` 12sp
(letterSpacing 0.08). No text-size tokens/constants anywhere.

MainActivity: 211 `Theme.text(` calls; 193 single-line numeric sizes captured by grep
(rest multiline/variable). Distribution (sp × count):
12.5×32, 12×29, 13.5×19, 11.5×14, 11×12, 10.5×11, 13×11, 20×10, 15×10, 14.5×10, 14×8,
16×8, 18×4, 17×3, 22×3, 15.5×2, 30/25/23/19/10/8.5 ×1 each, plus one 1sp empty spacer
(line 1175, not real text).
Direct `setTextSize` ×18: 11.5–16sp, plus preview sizes derived from overlay text size
(`max(9, min(18, textSize+3))`, `max(cm.textSize, 13)` — preview only) and debug 20/26.

- **Minimum real UI text: 8.5sp** (badge, line 6284), then 10sp ("STEP SIZE" caption),
  10.5sp ×11 (incl. bottom-nav labels, "● ACTIVE" pill, captions). **39 of 192 captured
  calls are <12sp; 130 are <14sp.** §4 target is 12sp minimum / 14 body / 16 section /
  20 titles — current body is effectively 12.5–13.5, section heads 12 (Theme.section) or
  15 (ad-hoc "Overlay"), titles 20–25. So the scale is ~1.5sp under target across the board
  with a long sub-12 tail. Half-point sizes (10.5/11.5/12.5/13.5/14.5/15.5) everywhere —
  no scale discipline.

### 2.3 Spacing / radius

No spacing or radius tokens; ~594 `Theme.dp(` calls in MainActivity with ad-hoc values.
dp-arg distribution (591 numeric): 10×84, 12×53, 4×47, 5×41, 14×39, 8×37, 3×37, 9×26,
18×25, 6×24, 16×19, 48×19, 11×17, 13×16, 20×13, then long tail (1,2,7,15,17,19,22,24…).
Margins (159 calls): mostly 0/8/10/2/12/14/4/6/3. Padding (89 full-dp calls): 10/12/14/4/3/9/8/18…
Page padding is consistent-ish (18 horizontal, 14 top, 24 bottom) but §4's 4/8/12/16/24
scale is not followed (10, 14, 18, 5, 9, 13 are everywhere).

Radius (`Theme.panel` calls in MainActivity): 999 (pill) ×30, 14×14, 28×6, 18×6, 26×6,
16×4, 20×4, 24×4, 12×3, 10×2, others ×1 (3,7,22,33,48,99). Ripple/compact similar
(14, 999, 20, 18, 16, 12). §4 target 12 rows / 20 cards / 28 sheets: cards today are
mostly 20-26, rows 14-18, sheets 24-28 — close in spirit, not tokenised, ≥10 distinct radii.

### 2.4 Touch targets

Good foundation: `UiFactory.MIN_TOUCH_DP = 48`. `UiFactory.clickable()` sets min 48×48 +
contentDescription + focusable; `buttonText()` (pill/small buttons) sets min 48×48, maxLines 2,
ellipsize, CD = label, focusable. `ToggleView` is a true 48×48 box (44×26 visual track
centred), focusable/clickable, reports as Switch with checked state. Stepper −/+ are explicit
48×48; D-pad 52×52; nav cells MATCH_PARENT height in 62dp-min bar (4 across, each ≫48 wide);
FAB, mode back/dots, Adjust pill, switch rows (min-height 48), SeekBars (min-height 48)
all meet 48. Mode chips / segmented pills inherit 48 min-height from `buttonText`, width by
weight (could squeeze below 48 wide with many custom modes — min-width may then force
overflow; P5 territory, not verified on device).

Below 48 / expanded-area cases (the P1 row, `labelRow` MainActivity:3276-3374):
- Drag handle: **18×38dp**, touch listener only, no expansion, no CD — smallest target in app.
- Animation button "↻": layout **34×48**, expanded invisibly to 48×48 via `expandTouch`.
- Colour dot box: layout **30×48** (16dp dot), expanded to 48×48.
- Move "To L/C/R": 48×48 ✓. Switch: 48×48 ✓. Row height ≈60dp (48 + 6+6 padding).
- **Overlap**: expanded anim (34→48, +7 each side) and dot (30→48, +9 each side) sit adjacent
  to move pill and switch with 0-1dp gaps, so expanded rects overlap neighbours and each
  other; `TouchExpander` resolves by registration order (anim registered before dot), i.e.
  taps in the overlap zone go to whichever was registered first, not the visually nearest
  control. This is exactly what §4 forbids ("without overlapping expanded areas") and
  confirms P1. Note `clickable()`'s min-48 is overridden by the explicit 34/30 layout params.
- Icon-only visuals inside larger rows (32×32 label icon box, 19-20dp nav/FAB icons,
  34×34 add-mode plus) are non-interactive children — fine.
- Alert style chips: weight-shared columns, padding 9+8 + 20 icon + 11.5sp label ≈ 54dp tall,
  `clickable()` min 48 — OK unless many columns (fixed 4).

### 2.5 Contrast (WCAG 2.x relative luminance, computed numerically)

Formula: channel c/255 → c/12.92 if ≤0.03928 else ((c+0.055)/1.055)^2.4;
L = 0.2126R+0.7152G+0.0722B; ratio = (L_light+0.05)/(L_dark+0.05).

| Pair | Ratio | ≥4.5? |
|---|---|---|
| TEXT on BG / PANEL / PANEL2 / PANEL3 | 16.21 / 13.42 / 10.74 / 14.71 | ✓ |
| SUB on BG / PANEL / PANEL2 | 9.98 / 8.26 / 6.62 | ✓ |
| FAINT on BG / PANEL / PANEL2 / PANEL3 | 7.51 / 6.22 / **4.98** / 6.82 | ✓ (PANEL2 is worst main pair) |
| ACCENT_CHG on BG / PANEL | 9.29 / 7.69 | ✓ |
| ACCENT_DIS on BG / PANEL | 12.26 / 10.14 | ✓ |
| ACCENT2_DIS on BG / PANEL | 8.72 / 7.22 | ✓ |
| DARK on ACCENT_CHG / on ACCENT_DIS (pill/FAB text) | 8.51 / 10.63 | ✓ |
| OK on OK_BG, WARN on WARN_BG, ERROR on ERROR_BG | 8.65 / 8.49 / 6.44 | ✓ |
| TEXT on OK_BG/WARN_BG/ERROR_BG | 11.45 / 11.69 / 12.72 | ✓ |
| LAV on BG / PANEL | 5.15 / **4.26** | ✗ on PANEL (but LAV unused in MainActivity) |
| Raw #B7FFE1 on BG/PANEL; #8CAAFF, #6EE7A0 on BG | 16.20/13.40; 8.19; 11.97 | ✓ |

So **all main fg/bg pairs pass 4.5:1**, worst being FAINT-on-PANEL2 at 4.98:1 (captions on
raised panels/chips) — passes, little headroom. Failures are in *dimmed/disabled* states
(alpha-composited, computed over page BG):
- Precise-label row dimmed `row.setAlpha(0.45f)` (MainActivity:3280): name TEXT ≈ **3.79:1**,
  value SUB ≈ **2.74:1**, FAINT ≈ **2.29:1** — all fail. (WCAG exempts disabled controls,
  but these rows are still tappable → access-setup, and the name/reason must be readable;
  §3.3 wants a readable "Needs root or Shizuku" line instead.)
- Alert chip OFF `chip.setAlpha(0.65f)` + FAINT label: ≈ **3.72:1** — fails (state also shown
  by ✓/text change, so not colour-alone ✓, but label itself is low-contrast).
- Toggle thumb on accent track 1.41–1.85:1 is a graphic, not text; track vs PANEL is the
  relevant boundary and state is also positional — acceptable, note only.
- `BORDER_SOFT` hairline over BG ≈1.73:1 — decorative, fine.
State-not-colour-alone: mostly ✓ (ON/OFF text, ✓ on chips/mode chips, "● ACTIVE", switch
position, selected pill also bold). Charging vs discharging accent swap is colour-only for
the accent itself, but state text ("Charging/Discharging") is present on Home.

### 2.6 Hardcoded strings

- **`res/values/strings.xml`: does not exist.** `res/values/` contains only `styles.xml`.
  Zero `R.string` refs, zero `@string/` in res/manifest; the one `getString(` in
  MainActivity is `Bundle.getString("nav_state")`.
- MainActivity string literals: **1818 total**; ≈**1067 UI-ish** (contains ≥2 letters and a
  space or initial capital; 802 unique) by regex heuristic — includes debug/log fragments,
  so treat as order-of-magnitude: roughly **800–1000 hardcoded user-facing strings** in
  MainActivity alone (titles, rows, dialogs, toasts, CDs, menu items), more in
  Labels/Changelog/NotificationText/etc. (out of scope). P11's "hard-coded" is confirmed
  completely; §4 only requires moving strings in screens touched, which is still most of them.

### 2.7 TalkBack / accessibility

- `setContentDescription`: **21 call sites in MainActivity**, 1 in Theme (ToggleView default
  "Switch", usually overwritten by caller), 3 in UiFactory (clickable/buttonText/describe
  plumbing). Plus indirect coverage: `UiFactory.clickable` ×25 call sites and
  `buttonText` via pillButton ×30 / smallButton ×7 call sites set CDs from labels.
  `UiFactory.describe()` exists but is **never called** anywhere (grep: no `UiFactory.describe(`).
- Where CDs exist, quality is good: nav "Home tab, selected", label-row move/anim/colour/
  switch named per label, stepper "Decrease/Increase X", D-pad "Move up…", alert chips
  "Notify, on/off" (updated in style runnable), switches named by row label, mode cards/dots/
  adjust named. ToggleView exposes Switch class + checkable + checked + content-changed events.
- Gaps: 47 `setOnClickListener` + drag/touch listeners vs ~25 clickable + 21 direct CDs —
  many clickable rows/cards/tiles rely on child TextViews being read (no CD, not focusable
  as one node; e.g. hero tiles, position tile, various cards, label-row body, drag handle
  has no CD and no accessibility action for reorder). IconViews are plain Views with no CD
  (decorative next to text — but also not marked decorative). **`importantForAccessibility`
  used 0 times** in the whole app; `setFocusable` only in UiFactory.clickable/buttonText,
  ToggleView, and 2× `setFocusable(false)` for debug views (scroll-jump fix). No
  `accessibilityTraversal`/heading semantics (`setAccessibilityHeading` 0), no live regions
  for changing values. Selected state: nav CD says ", selected" ✓, but mode chips/alert
  chips convey selection via text/✓ in CD only partially (chip CD = label, not "selected";
  alert chip does say on/off ✓). Switch CD is the setting name; checked state comes from
  ToggleView node info ✓.
- Acceptance test 9 (TalkBack: every control reachable and named) would fail today on
  drag-reorder, unnamed clickable tiles/cards, and heading-less long pages.

### 2.8 Font scale

- Text is sp throughout (Theme.text + setTextSize defaults) → scales with system font scale ✓.
  No `fontScale`/`scaledDensity` reading or clamping anywhere; nothing fights the setting.
- Guards present: `includeFontPadding=true` in Theme.text; buttonText maxLines 2 + ellipsize;
  label name wraps maxLines 2; nav label maxLines 2; several access-row texts maxLines 2
  ("font scaling: wrap, never clip" comments).
- Guards absent / clipping risks at 1.3–2.0: **69× `setSingleLine(true)`** vs 1× false,
  23 ellipsize, only 7 `setMaxLines` in MainActivity. Single-line subtitles/values will
  ellipsize rather than wrap (by design in places, but §4 says "no clipped text" at 2.0).
  Fixed dp heights around text: nav bar min 62dp with 19dp icon + 10.5sp label (at 2.0 the
  label alone ≈42dp+ → tight/clipped), label row controls fixed 48dp tall with 12sp move
  pill text (24sp at 2.0 in 48dp box — fits, barely, single line "To L"), chips min-height
  48 with maxLines 2 (at 2.0, 13sp→26sp × 2 lines > 48 → text clipped by min-height box
  growing? TextView will grow beyond min-height unless parent constrains — weight-shared
  chip rows may then misalign). Switch-row titles singleLine (13.5sp) will truncate at 2.0.
  No dp-based text (good), no autosize. Verdict: scales, but 2.0 will truncate/clip in
  nav, rows and chips; needs device check per acceptance test 9 — cannot verify from source.

---

## 3. P11 verdict

**P11 confirmed, with nuance: contrast is the strong part; strings, TalkBack completeness
and font-scale extremes are the weak parts.**

- Hardcoded strings: **confirmed fully** — no strings.xml, ~800–1000 UI strings in
  MainActivity alone.
- Contrast: **main pairs all pass ≥4.5:1** (worst FAINT/PANEL2 4.98:1; TEXT/BG 16.21:1).
  Failures only in alpha-dimmed states: precise-row 0.45α (2.29–3.79:1) and alert-chip
  OFF 0.65α (≈3.72:1); unused LAV/PANEL 4.26:1.
- Font scale: sp-based, no clamping (good), some wrap guards, but 69 single-line texts,
  sub-12sp tail (min 8.5sp badge, 39/192 calls <12sp vs §4 12sp floor), fixed-height
  nav/chips/rows → 2.0 clipping/truncation likely, unproven on device.
- TalkBack: real foundation (48dp helper, named switches/chips/steppers/nav, proper Switch
  semantics) but incomplete — 21 direct CDs + 25 clickable sites vs 47 click listeners,
  drag handle unnamed/no a11y reorder, `importantForAccessibility` ×0, no headings/live
  regions, decorative icons unmarked.
- Adjacent §4 gaps feeding P11: no spacing/radius/text tokens, ~15 raw colours bypassing
  Theme, overlapping expanded touch areas in labelRow (anim 34dp, dot 30dp, handle 18×38dp).

Phase 1 implications: tokenise (spacing/radius/text) before screen rebuilds; raise floor
to 12sp (badge/nav/captions first); replace row-alpha dimming with readable disabled
styling + reason line; give labelRow real 48dp layout slots (P1) instead of TouchExpander
overlap; strings.xml extraction per touched screen; CD/focusable/heading pass per screen
with drag-reorder a11y actions; decide `bc_mode_<id>` export gap with owner (rule 2).

---

# Phase 0 audit C3 — Handoff vs code + source-text tests

Repo: `~/workspace/projects/ModernOverlayInfo-new-ui` · Date: 2026-12-30 · Phase 0, no code changes, no commit, tests NOT rerun (baseline given: 1328 pass).

Sources read whole: `UIUX_AGENT_PROMPT.md` (owner override first), `ModernOverlayInfo-FROM-SCRATCH-HANDOFF.md` (725 lines, reference state v1.7.0-beta/versionCode 49), `README.md`, `Labels.java`, `Store.java`, `Broadcast.java`, `WeatherProviders.java`, `Changelog.java`, `build.sh`, `AndroidManifest.xml`, plus targeted greps in `MainActivity.java` (7238 lines), `OverlayService.java`, `Lyrics.java`, `SettingsSchema.java`, `AutoMode.java`, `BackgroundCpu.java`, `DebugLog.java`, `NotificationText.java`, `LabelRefresh.java`, `LabelVisibility.java`, `LabelAnimations.java`, `TrafficAnimation.java`, `TimeFormat.java`, `NavState.java`, `Precise.java`, `NetworkStateMachine.java`. Where handoff and code differ, **code wins**; every difference below cites code file:line or a constant. Line numbers are as of this checkout.

Owner override context (supersedes prompt body, and explains several handoff diffs): separate new app, **ModernOverlayInfo New UI**, package `com.modern.overlayinfo.newui`, **v1.0.0-beta / versionCode 1**, APK ends `-new-ui`, fresh data, base = original v1.10.25-stable with identity changed only, Phase 0/1 gates apply. The prompt body still contains superseded items (upgrade-from-1.10.25 acceptance test, §8 delivery `1.11.0-beta`/versionCode 98) — the override explicitly cancels those; do not follow them.

---

## Part 1 — Handoff (v1.7.0) vs code (v1.10.25 base, relabelled v1.0.0-beta)

### 1.1 Identity, version, package, delivery

| # | Handoff | Code (wins) |
|---|---|---|
| D1 | Package `com.modern.overlayinfo`, label **ModernOverlayInfo** (§2) | Package `com.modern.overlayinfo.newui`, label **ModernOverlayInfo New UI** — `AndroidManifest.xml:3,27`; Shizuku authority `com.modern.overlayinfo.newui.shizuku` (`AndroidManifest.xml:109`); tile labels `Overlay · New UI` / `Lyrics · New UI` / `Broadcast · New UI` (`AndroidManifest.xml:64,77,90`) |
| D2 | v1.7.0-beta, versionCode 49; APK `ModernOverlayInfo-v1.7.0-beta.apk` (+ `-beta`/`plain` copies), ~220 KB reference (§16) | `VERSION_CODE=1`, `VERSION_NAME=1.0.0-beta` (`build.sh:13-14`); APK `ModernOverlayInfo-v1.0.0-beta-new-ui.apk` + copies `ModernOverlayInfo-beta-new-ui.apk`, `ModernOverlayInfo-new-ui.apk` (`build.sh:86-88`); APK on disk 421 KB |
| D3 | Same package + same key so updates install over previous build keeping settings (§2, §16) | Installs **beside** the original with fresh data (override; `README.md:3-12`). Settings import still accepts the legacy app name: `SettingsSchema.APP_NAME="ModernOverlayInfo New UI"`, `LEGACY_APP_NAME="ModernOverlayInfo"` (`SettingsSchema.java:30-34`). Prefs file name is unchanged: `modern_overlay_info` (`Store.java:210`) — but it is a different app's private storage, so nothing carries over automatically |
| D4 | Changelog: every version adds an entry, newest first (§14) | `Changelog.CURRENT_VERSION="1.0.0-beta"` (`Changelog.java:14`) and `ENTRIES` has exactly **one** entry (the new-app first build, `Changelog.java:23-27`) — the original app's v1.x history is not carried in. Settings version derives from it (`MainActivity.java:4263-4265`); App version row opens What's new (`MainActivity.java:4427`) |
| D5 | Manual pure-Java build, JDK17 + Android 35, sign + verify (§16) | Same, plus: signing keystore resolution via `MOI_KEYSTORE/MOI_KS_PASS/MOI_KEY_ALIAS/MOI_KEY_PASS` env or `~/workspace/private-signing/modern-overlay-info/debug.keystore` (`build.sh:4-10,77-85`); optional R8 path behind `MOI_R8=1` (`build.sh:52-72`) — note `proguard-rules.pro` referenced there **does not exist in the repo root**, so an `MOI_R8=1` build would fail as-is; default d8 path unaffected |
| D6 | Reference test suite 323 tests (§16) | `tests/DebugTests.java` is 3960 lines; baseline given for this audit is **1328 pass** (not rerun). 1359 static `ok(`/`eq(` call sites (see Part 2) |
| D7 | Debug export filename `ModernOverlayInfo-debug-v<version>-YYYYMMDD-HHMM.md` (§14) | `ModernOverlayInfo-new-ui-debug-v<version>-…` (`DebugLog.java:501-503`) |

### 1.2 Labels: count, IDs, groups

| # | Handoff | Code |
|---|---|---|
| D8 | **Exactly 40 labels**, 3 categories: System/Network/Time/Thermal 18, Battery Live 15, Battery Statistics 7 (§5) | **41 labels**, 4 categories — same 18+15+7, plus new category `MEDIA="Media"` with `lyrics` (`Labels.java:5,15-18,68-69`). All 40 handoff IDs exist unchanged, same names, same precise flags (`Labels.java:25-67`); merged-label migration inputs unchanged (`Labels.java:75-88`). Prompt hard rule 3 ("All 41 label IDs stay") matches code |
| D9 | **Left/Right groups only**, no anchor; Right right-anchored, Left grows right, Date in Left by default (§3.2, §5.5) | **Left/Center/Right groups**: `GROUP_LEFT=0, GROUP_CENTER=1, GROUP_RIGHT=2`, `centerLabels`, `centerX/centerY` per mode (`Store.java:14-18`); centre group is centre-anchored, `centerX=0` = screen centre, clamped on screen (`Store.java:316-323`). Right-edge behaviour and no-anchor still hold (`Store.java:305-315`). Editor move is a cycle button `To L / To C / To R` (`MainActivity.java:3312-3323`) — prompt problem P2 |
| D10 | Default mode label sets (§4.1): Normal Left=Date, Right=Network/Batt temp/Volt-Amp; Landscape/Charging/Gaming as listed | Identical **except Normal also defaults `centerLabels=["lyrics"]`** (`Store.java:247-260`). Migration: pre-Center JSON gets lyrics added to Normal's Center group ("v1.7.1 migration", `Store.java:142-145`); charging-mode `protocol`→`pd_protocol` swap on load (`Store.java:117-120`) is also post-handoff |
| D11 | Per-mode style: L/R X/Y, text size, spacing, letter spacing, font, opacity, interval, draggable, outline/shadow (§3.3) | Same **plus Center X/Y** in the per-mode style copy/JSON (`Store.java:65-66,94-95`). Defaults: spacing 8, opacity 100, textSize 10, letterSpacing 0.02, font `Default`, outline/shadow ON strength 70 (`Store.java:16,55-62`). Font choices are exactly `Mono, Default, Condensed, Rounded, Serif, Bold` (`MainActivity.java:2048,2889`; `OverlayService.fontFor` ~`OverlayService.java:1818`) — handoff only said "font style choice" |
| D12 | Label editor: ON/OFF, drag-sort, To Left/Right, search, pinned preview, copy, reset (§5.5) | Same shape with three groups; preview splits left/center/right segments (`MainActivity.java:2397-2412`); `Reset labels` and `Copy labels from mode` / `Copy style from mode` exist (`MainActivity.java:2695,2913-2914`). Adjust is a sheet reached from Labels (`showAdjustSheet`, `MainActivity.java:1036`; `buildAdjust` `MainActivity.java:2738`) with per-group X/Y (`MainActivity.java:2823-3076`) |
| D13 | Per-label colour/animation/visibility global per ID (§7). Animation auto 3/5/10/30/60 chips + custom 2–120 s; 18 types + None; speeds 1500/850/200 ms | Colour/animation/visibility unchanged in shape (`LabelColors.java:14,59,82`; `TrafficAnimation.java:26-40,58-61` — 18 `EFFECTS` + None, 1500→200 ms slider). **Clamp differs from UI**: `LabelAnimations.MAX_AUTO_SEC=300` (`LabelAnimations.java:14`) while the sheet slider is 2..120 s (`MainActivity.java:3786`) and chips are {3,5,10,30,60} (`MainActivity.java:3794`) — imported/stored values up to 300 s are accepted by the config layer |
| D14 | Visibility conditions + defaults (§7.3); Network Always + >10 KB/s rule | Conditions/defaults identical (`LabelVisibility.java:9-20,74-87`) **except the Network rule is now ≥30 KB/s** (D15) |
| D15 | **Network hidden at/below 10 KB/s**, shown above, 3 s hide debounce (§5.1, §7.3, §19.4) | **≥30 KB/s shows, below hides immediately**: `NetworkStateMachine.THRESHOLD_BPS=30720` (`NetworkStateMachine.java:20`), true-1 s sampling, first reading below hides at once with its hide animation (`OverlayService.java:2630-2636,2727-2733`; `Battery.java:132-142`; editor text `hidden <30KB/s`, `MainActivity.java:2494`). No 3 s debounce in the current rule. This is the single most likely handoff trap after the label count |
| D16 | No per-label refresh interval (only per-mode interval, §3.4) | **Per-label refresh interval exists** (v1.10.13): options Mode/1 s/2 s/5 s/10 s/30 s/1 min/5 min, slow labels default 60 s (date, storage, health, actual_mah, wear, cycles), design_mah 300 s, lyrics excluded (`LabelRefresh.java:12-42`); sheet section `RECOMPUTE THIS LABEL EVERY` (asserted at `DebugTests.java:3620`). Precise reads are gated to labels actually due/shown |
| D17 | Time label: "current time" (§5.1) | Six formats 24h/24h+sec/12h AM-PM/12h+sec/12h am-pm/12h am-pm+sec, synced with Settings 24-hour toggle preserving seconds/case (`TimeFormat.java:14-22,32-48`; picker `MainActivity.java:1399` test) |

### 1.3 Broadcast Feed — entirely post-handoff

The handoff (v1.7.0) has **no Broadcast Feed at all**: no banner, no news/weather/holidays/calendar, no location/calendar permissions, and §13 says "no network for monitoring". Code has the full feature (v1.10.0+). Everything in this subsection is new relative to the handoff:

- **Existence/shape**: rotating plain-text centre status-bar item, master key `broadcast_on` (default ON, `Broadcast.java:49,211`), per-mode show/hide `bc_mode_<id>` (default OFF for landscape/gaming, `Broadcast.java:510-513`), QS tile `BroadcastTileService` (manifest `AndroidManifest.xml:87-98`), Settings sub-page `buildBroadcastPage` (`MainActivity.java:4625`), NavState subpage `broadcast` (`NavState.java:10-11`).
- **Sections** (content toggles `bc_<kind>`, News default OFF, others ON — `Broadcast.java:448-451`): world holidays, local holidays, conditions (weather), news, calendar, count days (`SettingsSchema.java:206-208`; state summary `Broadcast.java:455-471`). Condition parts individually toggleable `bc_cond_<kind>` default ON: temp/feels/humidity/aqi/rain/wind/uv (`Broadcast.java:474-476,1436-1473`; `SettingsSchema.java:209-211`).
- **News**: typed keywords, bulk comma/semicolon/newline entry, deduped (`Broadcast.java:532-562`), Google News RSS, headlines per keyword {1,2,3,5,8,10} default 3 (`Broadcast.java:524-530`), refresh fixed once/day — `refreshMin("news")` returns 1440 and is **not selectable** (`Broadcast.java:503-505`), interleaved one headline → other sections → next headline (`Broadcast.java:1110-1138`), full headline rolls in the slot (`Broadcast.java:164-176`).
- **Holidays**: day-only (no countdown); local = country + subdivision selection (`bc_country` default `MY`, `bc_subdivision`, `Broadcast.java:737,754`), sources Nager.Date full-year → Google holiday ICS → built-in MY fixed dates (`Broadcast.java:567-568`); world observances included; yearly cache `bc_holiday_cache`/`bc_holiday_key` (`Broadcast.java:1230-1245,1639-1653`). Custom count days with name+date (`bc_countdays`, `Broadcast.java:776-796`).
- **Calendar**: selectable calendar (`bc_calendar_id`/`bc_calendar_name`, `SettingsSchema.java:219-220`), next event, `READ_CALENDAR` permission.
- **Weather = current conditions only, never forecast** (`Broadcast.java:41-45`): combined one item (rain/temp/feels/humidity/AQI/wind/UV as enabled), location auto-updates on entering the app (`bc_location_auto` default ON, `Broadcast.java:924`; `MainActivity.java:307,664`), fetch interval selectable incl. 1 min (`bc_refresh_conditions`, clamp 1..10080 min, `Broadcast.java:506-508`; UI options asserted `new int[]{1, 5, 10, 15, 30, 60}` at `DebugTests.java:3563`), manual "Refresh weather now" (`MainActivity.java:3547` test).
- **Weather providers** (`WeatherProviders.java:9-25,42-62`): `auto` (WeatherAPI → OpenWeatherMap → Open-Meteo, skipping keyless key-providers, always ending at Open-Meteo), explicit `weatherapi` / `openweathermap` (user's own keys `bc_weatherapi_key`/`bc_owm_key`, never exported/logged — `Broadcast.java:477-490`, `SettingsSchema.java:232-235`) / `openmeteo` (no key). Explicit provider with missing key yields **no fetch**, no silent substitution. Rain honesty: only measured precip ≥ `RAIN_MIN_MM=0.25` counts as raining; condition text alone is never rain (`WeatherProviders.java:148-179`). Note `Broadcast.java:44-45` header comment still says "All network sources are keyless" — stale comment, code wins.
- **No stale cache / offline**: connectivity checked before fetch; offline = no fetch attempt, animated satellite-dish icon only, no text (`Broadcast.OFFLINE_TEXT=""`, asserted `DebugTests.java:3534`; `Broadcast.java:836,1059-1070,1214-1217`), icon size stepper 12–64 dp default 24 (`Broadcast.java:154-163`). Weather failure sets `bc_wx_offline` (`Broadcast.java:1832-1849`).
- **Presentation controls**: transition animations **22** incl. Random/None, concrete pool 20 (`Broadcast.java:70-80`), numeric speed 200–2000 ms default 700 (`Broadcast.java:94-102`), per-item duration {3,5,8,10,15} s default 8 (`Broadcast.java:65,491-495`), slot width 120–400 dp default 260 / height 16–48 dp default 24 (`Broadcast.java:120-136`), position offsets X −200..200 / Y −24..200 dp (`Broadcast.java:138-153`), one leading emoji per item rolling with the text (`Broadcast.java:1095,2164-2181`).
- **Prioritize lyric mode**: `bc_prioritize_lyric` default ON; ON + lyric showing = banner fully off, no fetch/rotate (`Broadcast.java:514-523`).
- **Zero-work**: master OFF = no fetch/rotate/location/calendar (`Broadcast.java:43`); cache keys split from toggle keys with migration + self-healing, `DATA_VERSION=3` (`Broadcast.java:220-356`).
- **Home impact**: Home now opens with a Broadcast **location row** (`MainActivity.java:1286-1311`, `homeLocationText()` `MainActivity.java:682-688`) — directly against handoff §9 "battery data only" (prompt problem P10; redesign target moves it).

### 1.4 Lyrics — entirely post-handoff

Handoff has no lyrics label, no media/notification-listener, no network lyrics. Code:

- **Label + placement**: `lyrics` in Media category, Center group by default (D8/D10); fixed stable slot; hide with no music/no lyrics/paused by default (`lyrics_show_paused` default false, `Lyrics.java:1292`).
- **Providers**: 18 entries in reference order, tiers syllable→word→line→plain (`Lyrics.java:62-116`): Better Lyrics syllable/line, Unison syllable/word/line/plain, BiniLyrics syllable/line, QQ Music (Portato) word, NetEase word/line/plain, LRCLib line/plain, KuGou line, `original_line` (**unusable**, listed honestly), YouTube Music plain (**unusable**, no official API), Musixmatch line (user key required). Drag priority (`lyrics_source_order`), per-source enable (`lyrics_source_on_<id>`), Test, cleaned title/artist auto-sent, best candidate auto-picked, manual pick remembered (`lyrics_overrides`, exported — `SettingsSchema.java:198-202`), provider+actual-tier shown briefly before the lyric (`Lyrics.java:121-137,1199-1227`). Keys are user's own, in-app only, never exported (`Lyrics.java:277-289`; `SettingsSchema` has no key entries).
- **Karaoke/animation**: syllable/word karaoke reveal hiding unsung (`Lyrics.java:411-432,1381-1426`); line-only = fast typewriter then full line, no estimated word timing; separate syllable/text animation pickers, **16 each** (`LyricAnimations.java:36-49`).
- **Translation/romanization**: `lyrics_translation`, `lyrics_google_translate`, target lang default `en`, same-language skipped (`Lyrics.java:478-540,1323-1360,2088-2094`); romanization, word/line timing trims, global offset (`lyrics_offset_ms`, `Lyrics.java:574-577,1263`).
- **Cache**: auto-delete 1/7/30/Never, default 30 (`LyricsCache.java:9,27-33`).
- **Master switch + QS tile**: `lyrics_master_on` default ON (`Lyrics.java:164-177`); OFF = zero lyric work (no media reads/network/tick/cache/notification); `LyricsTileService` (manifest `AndroidManifest.xml:57-66`); two-way sync asserted (`DebugTests.java:2760-2772`).
- **Lyric notification**: only while a lyric displays, Previous/Next candidate controls for wrong timing (`OverlayService.java:3447-3510`; `Lyrics.java:2304`).
- **Listener service**: `LyricsListenerService` notification-listener (manifest `AndroidManifest.xml:50-56`), media-session based.

### 1.5 Charging notification

Handoff §11: silent, collapsed short + expanded full lines, adapter name/max/live/battery/temp/ETA/session, omit unknowns, no repost when unchanged. Code keeps all that (`NotificationText.java:34-100`) **plus**:

- **Adapter max in collapsed view too**, compact `Max 45W`, temp kept (`NotificationText.java:63-67`) — handoff collapsed example had PD + temp only.
- **Prev/Next mode actions** on the notification, same manual-override semantics as in-app pick (`OverlayService.java:3340-3433`; `NotificationText.cycleModeIndex` `NotificationText.java:119-125`).
- **Lock-screen rule**: Normal mode = `VISIBILITY_SECRET` (hidden on lock screen, in shade after unlock), other modes public (`NotificationText.java:111-118`; `OverlayService.java:3436-3439`).
- **Custom collapsed RemoteViews** `res/layout/notif_charging_collapsed.xml`, fixed smaller fonts 13sp/11sp, no auto-size, no big icon, framework views only, with fallback (`OverlayService.java:3367-3413`) — the app's only layout XML; handoff-era build had no XML screens (still true for screens).
- Current mode shown in the notification (asserted `DebugTests.java:2916,2944`).

Alerts (§12) match code as written: 80% once/session, fully-charged only 100% **AND** |battery current| <0.05 A sustained 60 s, charger draw ignored (`OverlayService.java:3199-3220`); per-alert Notify/Sound/Vibrate/Flash + ringtone chooser (`SettingsSchema.java:134-137`).

### 1.6 Debug

Handoff §14: ON/OFF default ON, ~500-event ring, sanitised, overlay counters, root fetch stats, filters All/Overlay/Root/Errors, Copy/Share/Clear, Export .md. Code is a rewrite (v1.10.10+) and much larger:

- Per-function health for 15 functions `SYSTEM,OVERLAY,ANIM,MODE,BATTERY,ROOT,SHIZUKU,PRECISE,LYRICS,BROADCAST,NOTIFICATION,QS,ALERT,SETTINGS,ERROR` (`DebugLog.java:43,260-274`); every new function must log via `log()`/`fn()` (`DebugLog.java:13-18,185-192`).
- **Per-function CPU profiling** with real thread CPU time (`DebugLog.java:37-41,194-257`), resources + background/foreground split (`ResourceStats.java`; `DebugLog.java:225-244` distinguishes profiled vs process CPU).
- **Pause/resume** capture (`DebugLog.java:47,80-84`); zero work when off/paused (`DebugLog.java:196-197`).
- Filters in code include Broadcast/Lyrics/Battery matching (`DebugLog.java:150-161`) but the Debug page UI chips are still only All/Overlay/Root/Errors (`MainActivity.java:5974`) — capability ahead of UI.
- `DebugCounters` atomic zero-alloc counters for notification/lyrics/tick/broadcast/precise/animation gating (`DebugCounters.java:17-73,104-180`).
- Secret redaction beyond handoff sanitising: bearer/API-key patterns (`DebugLog.java:124-148`).
- Debug is its own pushed page, no tab bar (`MainActivity.java:899-929,4443-4449`); export filename changed (D7).

### 1.7 Background policy

Handoff §13: don't read unnecessary label data when not foreground; normal optimisation, ~2%/day, no wake locks, no network for monitoring. Code adds a formal policy (`BackgroundCpu.java:3-13`):

- Background tick floor **10 s** (`BG_TICK_MS=10000`, `BackgroundCpu.java:17,24-29`), applied at `OverlayService.java:2495-2496`; foreground restores mode interval instantly.
- Label animations foreground-only (Preview excepted) (`BackgroundCpu.java:30-36`); **exceptions**: broadcast transition animation runs in background when screen on + non-None (`BackgroundCpu.java:37-46`), broadcast marquee rolls in background at ~15 fps manual stepping (`BG_MARQUEE_FRAME_MS=66`, `BackgroundCpu.java:47-55`), lyrics loop throttled to 160 ms animated / 500 ms static in background (`BackgroundCpu.java:77-91`).
- Broadcast rotation 2× slower in background, 15 s floor, 60 s cap (`BackgroundCpu.java:68-76`).
- Auto-mode check 500 ms fg / 2000 ms bg; watchdog 1000/5000 ms (`BackgroundCpu.java:18-21,92-97`).
- **Gaming mode exempt** from the 10 s floor; showing lyrics keeps fast timing (`BackgroundCpu.java:9-13,26-28`).
- Screen-off rules match handoff §3.4 (no polling unplugged, ~60 s charging tick, windows removed) — `OverlayService.java:2509,2829-2848`.
- **Handoff §3.4 "slow down at low battery" has no implementation found**: interval comes only from mode interval + BackgroundCpu policy (`OverlayService.java:2495-2532`); no battery-% term. Treat as dropped/unbuilt, not current behaviour.
- Network for monitoring is no longer "none": Broadcast + Lyrics fetch (user-enabled, connectivity-gated, zero-work when off). §13's blanket rule is superseded by those features' own rules.

### 1.8 Modes, triggers, auto-switching

| # | Handoff | Code |
|---|---|---|
| D18 | Default modes Normal/Landscape/Charging/Gaming + custom; rename/duplicate/delete custom; per-mode everything (§4.1) | Same (`Store.java:247-267` defaults; `Mode.copy` `Store.java:76-84`) |
| D19 | Custom triggers: manual, selected app, orientation, charger connect/**disconnect**, **schedule**, battery threshold, **Wi-Fi state** (§4.2) | Trigger list is exactly `manual, app, landscape, portrait, charger, battery_below, battery_above` (`MainActivity.java:2364-2367`; matching `OverlayService.java:3098-3113`). **No schedule, no Wi-Fi, no charger-disconnect trigger** (`charger` = plugged). Portrait is its own trigger |
| D20 | Conflict priority Gaming > Charging > Landscape > Normal is a **proposal, not owner-confirmed**; editable priority + silent-vs-ask are unapproved ideas (§4.2, §17) | Priority is implemented: `Mode.priority` persisted/imported clamped 0..100 (`Store.java:16,97,161`; `SettingsSchema.java:471`), candidate selection priority → built-in rank (Gaming 50, Custom 40, Charging-sticky 30, Landscape 20, Normal 0) → list order (`AutoMode.java:31-40,103-118`). **But no priority-editing UI found in MainActivity** (only lyrics provider priority) — data-layer editable, UI not. Silent-vs-ask per trigger still not implemented: Landscape/Gaming silent, Charging asks with 5 s countdown (`OverlayService.java:2393-2450`), unplug auto-returns |
| D21 | Manual selection locks until released to Auto (§4.2) | Manual override has a **30 min TTL** and is invalidated by trigger-signature change (`AutoMode.java:29,121-150`); prompt Switch/Not-now/timeout all set an override (`OverlayService.java:2408-2450`). Debounces: orientation 200 ms, game enter 300 ms / exit 1200 ms, fg 300 ms, disconnect grace 2000 ms (`AutoMode.java:22-27`) |
| D22 | QS add-tile flow is an unapproved idea (§17) | Implemented: `requestAddTileService` for Broadcast/Lyrics/Overlay tiles (`MainActivity.java:713-760`), API-33 gated (asserted `DebugTests.java:2671`). There are now **three** QS tiles (Overlay, Lyrics, Broadcast), handoff §6 has one. Overlay toggles: Home header + Modes hero + QS tile, synced (`MainActivity.java:74,1130-1134,2027-2032`); still **no Settings overlay master switch**, and the `qs_tile` switch row still exists in Settings (`MainActivity.java:4331`) writing a key read nowhere else (prompt P9 — verified: only `SettingsSchema.java:127` and that row reference it) |

### 1.9 Settings, schema, permissions, storage

- **Permissions** (manifest): handoff-era set plus `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `READ_CALENDAR` for Broadcast (`AndroidManifest.xml:5-18`). Foreground service type `specialUse` with subtype property (`AndroidManifest.xml:43-48`).
- **Import/export**: single declarative schema table drives both (`SettingsSchema.java:10-25`), `EXPORT_VERSION=23` (`SettingsSchema.java:38`), privileged keys (root/shizuku/start_boot) need explicit import confirm (`SettingsSchema.java:120-125`), API keys + grants absent from table (never export/import), lyrics overrides and all Broadcast settings included, location/caches excluded (`SettingsSchema.java:139-235`). Handoff §14 list is a subset.
- **Storage**: heavy blobs (lyrics_cache/daily_totals/power_history/session_history) moved out of prefs into filesDir files via `BlobStore`, with loss-free migration (`Store.java:178-220`); backup/data-extraction rules exclude prefs + debug.log + blobs (`res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`; manifest wiring `AndroidManifest.xml:31-32`). Handoff mentions neither.
- **Navigation state** persisted tab/subpage/scroll (`NavState.java:9-11`: tabs home/modes/labels/settings; subpages debug/whatsnew/charger/lyrics/broadcast; parent tab charger→home, others→settings). Handoff has no nav model (UI was deliberately unspecified) — current UI is 4 tabs Home·Modes·Labels·Settings (`MainActivity.java:865-868`), solid black status bar, content below it, tab bar above gesture area (`MainActivity.java:835-853`).
- **Precise fetch cadence**: handoff "min fetch interval ~5 s" (§8.1) → per-category floors charger 10 s / thermal 15 s / gpu+fps 5 s (`Precise.java:199-207`), needs-mask from visible+due labels only (`Precise.java:213-268`).
- **§17 ideas status**: hide-ETA-when-unknown still **not** built (`Full --` still returned, `Metrics.java:57-60`); QS add-tile built (D22); editable trigger priority data-only (D20); widget/custom alerts/per-label format decimals/tap actions/auto-hide/dim background/session export/graphs/external PD tester — no code found, still unapproved. Bounce still unresolved exactly as §15.1 (scale 0.55→1, alpha 0.35→1, `TrafficAnimation.java:91-133`); do not touch/raise.

### 1.10 Owner rules in the handoff that still match code (spot-verified)

These handoff rules remain true in code and must survive the redesign (prompt hard rules agree):

1. **Honest values only** — precise labels hidden/dimmed without root/Shizuku, no placeholders; 10 precise labels exactly (`Labels.java` precise flags: fps, frametime, low1, gpu, cpu/gpu/skin temps, hottest_zone, pd_protocol, charger_live). Battery-side never as charger-side; live never from max/contract (§8.3 rules intact in `Precise.java` honesty wiring, asserted `DebugTests.java:3764`).
2. **No anchor option**; Right group right edge still, grows left (`Store.java:305-315`).
3. **Separate window per label, neighbours pixel-still**; spacing 0 = one space (`Metrics.java:330-332`); slot shrink hysteresis ~10 s + value-animation 10 s cooldown (`FlashFix.java:11-12`).
4. **Live adjustment, no Apply**; mode changes instant (asserted `DebugTests.java:2831-2844`).
5. **Home battery-only** in intent — Today text-only, no graph (asserted `DebugTests.java:745`), Charger Data Check entry shows no data (`MainActivity.java:1443-1458`), subtitle Root mode ON/OFF (+charger/max when plugged, unknowns omitted; `MainActivity.java:542-543`) — **except** the Broadcast location row at the top (D13/P10), which is the known violation to fix in redesign, not a new rule.
6. **No Settings overlay master switch, no Traffic Animation section, no separate What's-new row** (§18 superseded list still honoured; App version → What's new `MainActivity.java:4427`).
7. **Disabled = zero work** — now generalised: lyrics master OFF, Broadcast master/sections OFF, per-label refresh gating, background policy (§1.6-1.7). Known disabled-section leaks are tracked separately in `PLAN-disabled-sections-fix.md` (plan only).
8. **Charging prompt ask-first 5 s, unplug auto-return; Landscape fullscreen only via Adjust** (§3.5/§4.2 intact).
9. **Alerts**: 80% separate; fully-charged = 100% AND battery current ~0 sustained, adapter draw ignored (`OverlayService.java:3208-3220`).
10. **Debug log is the bug-report channel**, sanitised, .md export; **version in APK filename + Settings**; mockup/example data never shipped as real (adapter name/ID/max only when honestly reported, `NotificationText.java:41-49,79-85`).
11. **Normal optimisation only, ~2%/day budget**, no extreme schemes; root safety fixed read-only commands, grant never exported (§8.1 intact; `RootHelper` asserted `DebugTests.java:2062-2063`).
12. **Bounce unresolved/parked** (§15.1) — code still carries the rejected form; owner pick still pending.

---

## Part 2 — Source-text tests in `tests/DebugTests.java` (3960 lines)

### 2.1 Counting method

Scripted (Python), not eyeballed:

1. Masked the file (comments, string/char literals blanked, length/newlines preserved) so paren-matching and identifier search can't be fooled by literal contents; kept a second copy with strings for test names/paths.
2. **Read sites**: every `Files.readAllBytes(` / `Files.readString(` occurrence; path taken from the `Paths.get("…")`/`Path.of("…")` literal **inside the same statement**; assigned variable captured from `String VAR = …`. Two reads are inline inside an assertion (no variable); one read is a directory loop (`jf.toPath()` over every `*.java` in the package).
3. **Assertions**: every `ok(`/`eq(` call site (definitions excluded), balanced-paren argument extraction across lines, name = first string literal.
4. **Taint tracking in source order**: a variable assigned from a read is tainted with that file; any later assignment whose RHS references a tainted variable taints the new variable with the same file set (covers derived helpers like `int gen6 = main6.indexOf(…)`, `String ccBody = lyr4.substring(…)`, and the `for (String rule : new String[]{der, br})` loop variable); clean reassignment clears taint. An assertion is source-text-dependent if its argument text (strings masked out) references a tainted variable, or contains an inline read.
5. One manual addition the taint tracker cannot see: `eq("no raw new Thread outside Exec", threadSites…)` at L2010 — `threadSites` is appended to inside the directory-loop read under a `body.contains(…)` guard, so it depends on every source file's text without referencing a tainted variable in the assertion itself.

Caveats: static call sites, not runtime executions (loops/catch guards change runtime counts — §2.4); taint is name-based and linear (the file is one big `main()` with block-scoped re-declarations like `main`, `main3`…`main7`, `svc`, `svc2`… — sequential overwrite handling matches that structure, and spot-checks of derived-variable assertions were correct); an assertion referencing a tainted variable only for e.g. `.length()` would still count (none found that trivial — all are `contains`/`indexOf`/`split` wiring checks); assertions that call production code whose behaviour depends on source layout indirectly are **not** counted.

### 2.2 Headline counts

| Measure | Count |
|---|---|
| Read sites total (`readAllBytes` 94 + `readString` 16) | **110** |
| …of which `MainActivity.java` | **22** (20% of read sites) |
| …inline inside an assertion (no variable) | 2 (UiFactory @L2687, ResourceStats @L3579) |
| …directory loop over all package `*.java` | 1 (@L2004) |
| Static `ok(`/`eq(` call sites in file | 1359 (ok 779, eq 580) |
| **Source-text-dependent assertions (static)** | **206** (ok 204, eq 2) = 15.2% of static call sites |
| …depending on `MainActivity.java` text | **65** = **31.6% of source-text assertions**, 4.8% of all static assertions |
| …MainActivity-only (no other file) | 39 |
| …MainActivity + other files | 26 |
| …multi-file assertions overall | 40 of 206 |
| Catch guards `ok("… source readable", false)` | 29 (only execute on read failure; not in the 206) |

Runtime equivalent: the 206 static sites execute **207** times on a green run (the backup-rules assertion at L2023 runs twice, once per rules file). Against the given 1328-pass baseline that is ≈15.6% of passing assertions reading source as text, and the 65 MainActivity ones ≈4.9% of the whole suite. **Phase 2 implication**: moving MainActivity code into screen classes breaks/repoints 65 assertions (39 purely, 26 partially) plus 22 read sites — every one must be listed and moved, none deleted/weakened without owner approval (prompt §5). The other 141 source assertions read files the redesign should not move (OverlayService, Lyrics, Broadcast, Store, manifest, build.sh…), so they should keep passing untouched if behaviour is preserved — they are the safety net, not the problem.

### 2.3 Read sites and assertions per file

Assertions counted per file (multi-file assertion counted under each file it reads, so this column sums to more than 206):

| File read as text | Read sites | Assertions depending on it |
|---|---:|---:|
| MainActivity.java | 22 | **65** |
| OverlayService.java | 18 | 63 |
| Lyrics.java | 10 | 36 |
| Broadcast.java | 2 | 14 |
| Store.java | 8 | 12 |
| Theme.java | 4 | 8 |
| Sessions.java | 3 | 7 |
| AndroidManifest.xml | 5 | 6 |
| OutlineTextView.java | 3 | 6 |
| OverlayTileService.java | 2 | 5 |
| Precise.java | 3 | 5 |
| **build.sh** | **4** | **5** |
| LyricsListenerService.java | 2 | 3 |
| Metrics.java | 3 | 3 |
| RootHelper.java | 2 | 3 |
| Battery.java | 3 | 3 |
| data_extraction_rules.xml | 1 | 2 |
| backup_rules.xml | 1 | 1 (same assertion as above, loop ×2 at runtime) |
| UiFactory.java | 2 | 2 |
| LyricsTileService.java | 1 | 2 |
| notif_charging_collapsed.xml | 1 | 2 |
| ResourceStats.java | 2 | 2 |
| Exec.java | 1 | 2 |
| AnimFx.java | 1 | 1 |
| Receivers.java | 1 | 1 |
| ShellService.java | 1 | 1 |
| DebugLog.java | 1 | 1 |
| ShizukuHelper.java | 1 | 1 |
| DebugCounters.java | 1 | 1 |
| (loop: every `*.java` in package) | 1 | 1 (`no raw new Thread outside Exec`, L2010) |

`build.sh` assertions (5): `signing env vars` L2054, `version constant matches build.sh` L2242, `r8 opt-in` L2691, `version code 1` L2693, `new-ui naming` L2772 — the last two already encode the owner override (versionCode 1, `-new-ui`), so a Phase 4 version bump must update them deliberately, not discover them by failure. `AndroidManifest.xml` assertions (6): `manifest internet+listener` L1130, `lyrics qs tile manifest` L1527, `manifest backup rules wired` L2013, `active tile metadata both tiles` L2758, `bc tile manifest` L3462, `bc v1109 manual weather + offline dish` L3547 (shared with Broadcast/MainActivity/OverlayService).

Derived-variable assertions (taint through a helper, 9): `stepper no page rebuild` L1513, `settings lyrics below general` L1566, `startForeground before lyric action` L1701, `backup excludes prefs+debug+blobs` L2023, `cacheCount no mutation` L2271, `clearCache negative+memo` L2275, `editorStatus single snapshot` L2279, `flash restore colour only` L2521, `settings grouped order` L2680. These are the easiest to break silently in a move because the assertion text itself never names the source variable's origin file.

### 2.4 Static vs runtime, and what was not rerun

1359 static call sites vs 1328 given pass baseline: 35 `catch { ok(…, false) }` guards (29 of them source-readable guards) do not execute on a green run, while loop assertions execute extra times (backup rules ×2, JSON-corrupt ×11 at L2591). Those two effects do not fully reconcile static→runtime on paper (1359 − 35 + 1 + 10 = 1335 ≠ 1328), so there are a few more conditional/try-scoped sites; per instructions the suite was **not rerun**, so treat 1328 as the owner's baseline and the counts above as static structure, not a recount of passes. Nothing in Part 2 depends on the 7-assertion gap: read sites, taint, and MainActivity share are structural.

### 2.5 Behaviour groups (summary; full name+line list in Appendix A)

| Behaviour protected | Assertions | MainActivity-dependent |
|---|---:|---:|
| Lyrics gating/providers/matching/cache/notification | 46 | 6 |
| Overlay stability/animation/slots/network loop | 29 | 9 |
| Home/battery/Today/sessions/store persistence | 27 | 4 |
| Broadcast Feed zero-work/weather/news/banner | 21 | 10 |
| Debug/resources/background CPU | 19 | 6 |
| QS tiles / overlay on-off sync | 16 | 7 |
| Charging notification | 12 | 1 |
| Version/naming/build/signing/backup/manifest | 12 | 2 |
| Labels editor/modes/auto-switch/instant apply | 11 | 9 |
| Precise/root/Shizuku honesty | 7 | 0 |
| Settings schema/import-export/keys | 6 | 3 |
| **Total** | **206** | **65** |

Reading for Phase 2/3: the MainActivity-dependent set is concentrated exactly where the redesign cuts — Broadcast page (10), labels/modes/instant-apply (9), overlay stability/steppers/insets (9), QS sync (7), lyrics settings UI (6), debug/resources UI (6). The engine-side groups (precise honesty 0, charging notification 1, sessions/store 4) barely touch MainActivity and should survive a pure code move unchanged.


### Appendix A — every source-text assertion, grouped by behaviour protected

Static call sites in `tests/DebugTests.java`; line = line of the `ok(`/`eq(` call. `[M]` = depends on `MainActivity.java` text (would need repointing if that code moves to screen classes). Files in brackets = source files whose text the assertion depends on.


**Broadcast Feed (zero-work, weather/news/holidays, banner) — 21 assertions (10 MainActivity-dependent)**

- L3437 `bc off zero fetch` [Broadcast.java]
- L3439 `bc current only endpoints` [Broadcast.java]
- L3441 `bc weather provider endpoints` [Broadcast.java]
- L3446 `bc banner yields lyrics` [OverlayService.java]
- L3448 `bc rotate animations` [OverlayService.java]
- L3451 `bc overlay plain centre not pill` [OverlayService.java]
- L3458 `bc preview in settings` [M] [MainActivity.java]
- L3462 `bc tile manifest` [AndroidManifest.xml]
- L3465 `bc settings page` [M] [MainActivity.java]
- L3469 `bc home location` [M] [MainActivity.java]
- L3471 `bc cache keys distinct from toggles` [Broadcast.java]
- L3479 `bc day-only holidays + logs` [Broadcast.java,OverlayService.java]
- L3486 `bc battery gates` [Broadcast.java,OverlayService.java]
- L3491 `bc marquee slot selectable` [M] [MainActivity.java,OverlayService.java]
- L3497 `bc v1104 ui` [M] [Broadcast.java,MainActivity.java,OverlayService.java]
- L3507 `bc v1105 no flash pickers` [M] [MainActivity.java]
- L3515 `bc v1108 emoji interleave countday` [M] [Broadcast.java,MainActivity.java,OverlayService.java]
- L3547 `bc v1109 manual weather + offline dish` [M] [AndroidManifest.xml,Broadcast.java,MainActivity.java,OverlayService.java]
- L3563 `v1110 weather 1min no-cache-offline debug-health` [M] [Broadcast.java,MainActivity.java]
- L3730 `phase1 broadcast off zero work` [M] [Broadcast.java,MainActivity.java]
- L3915 `conditions in-flight guard` [Broadcast.java]

**QS tiles / overlay on-off sync — 16 assertions (8 MainActivity-dependent)**

- L1527 `lyrics qs tile manifest` [AndroidManifest.xml]
- L1698 `volatile instances` [LyricsListenerService.java,OverlayService.java]
- L1711 `charge-only shared predicate` [M] [MainActivity.java,OverlayService.java,OverlayTileService.java,Receivers.java]
- L1716 `tile permission before flip` [OverlayTileService.java]
- L2671 `qs tile request api33` [M] [MainActivity.java]
- L2758 `active tile metadata both tiles` [AndroidManifest.xml]
- L2760 `tile rereads master on listen/add` [LyricsTileService.java]
- L2763 `tile refresh explicit component` [LyricsTileService.java]
- L2766 `master committed before tile refresh` [Lyrics.java]
- L2768 `settings row live sync from qs` [M] [MainActivity.java]
- L2790 `overlay state committed not apply` [M] [MainActivity.java,OverlayTileService.java,Store.java]
- L2797 `home toggle refreshes qs tile` [M] [MainActivity.java,OverlayTileService.java]
- L2801 `qs toggle refreshes open home/modes switch` [M] [MainActivity.java]
- L2806 `overlay off/permission revoked removes labels` [M] [MainActivity.java,OverlayService.java]
- L2810 `tile rereads state on listen/add` [OverlayTileService.java]
- L2912 `notif mode sync qs and home` [M] [MainActivity.java,OverlayService.java]

**Charging notification — 12 assertions (1 MainActivity-dependent)**

- L1571 `notification provider type` [Lyrics.java,OverlayService.java]
- L2669 `no blind notif request` [M] [MainActivity.java]
- L2904 `notif mode actions wired` [OverlayService.java]
- L2908 `notif mode manual override semantics` [OverlayService.java]
- L2916 `notif current mode shown` [OverlayService.java]
- L2919 `notif normal lock secret others public` [OverlayService.java]
- L2939 `v198 custom collapsed wired with fallback` [OverlayService.java]
- L2944 `v198 title carries mode` [OverlayService.java]
- L2947 `v198 accessibility text preserved` [OverlayService.java]
- L2950 `v198 expanded and actions unchanged` [OverlayService.java]
- L2954 `v198 fixed smaller fonts no autosize no big icon` [notif_charging_collapsed.xml]
- L2968 `v198 framework views only` [notif_charging_collapsed.xml]

**Lyrics (gating, providers/matching, cache, notification) — 46 assertions (7 MainActivity-dependent)**

- L1115 `export excludes lyrics keys` [Store.java]
- L1127 `lyrics page + center editor` [M] [MainActivity.java]
- L1229 `search-first clients` [Lyrics.java]
- L1233 `score gate + attempts` [Lyrics.java]
- L1236 `manual search ui` [M] [MainActivity.java]
- L1240 `override before auto` [Lyrics.java]
- L1296 `auto pass1 cleaned first` [Lyrics.java]
- L1297 `search autopick pass1 only` [Lyrics.java]
- L1298 `null exact memoized` [Lyrics.java]
- L1299 `no estimated words` [Lyrics.java]
- L1300 `typewriter default on` [Lyrics.java]
- L1301 `translation skip wired` [Lyrics.java]
- L1352 `cand initialized src` [Lyrics.java]
- L1354 `cache prune wired` [M] [Lyrics.java,MainActivity.java]
- L1362 `matcher in fingerprint` [Lyrics.java]
- L1522 `settings lyrics master switch` [M] [MainActivity.java]
- L1524 `master gates wired` [Lyrics.java,OverlayService.java]
- L1529 `lyric notification actions` [OverlayService.java]
- L1533 `cycle remembered override` [Lyrics.java]
- L1566 `settings lyrics below general` [M] [MainActivity.java]
- L1568 `intro wired accept+candidate` [Lyrics.java]
- L1620 `no tier-not-delivered rejection` [Lyrics.java]
- L1622 `held fallback wired` [Lyrics.java]
- L1624 `wrong clears override` [Lyrics.java]
- L1626 `cycle watchdog wired` [Lyrics.java]
- L1701 `startForeground before lyric action` [OverlayService.java]
- L1705 `lyric getForegroundService` [OverlayService.java]
- L1865 `lyrics cache via blob api` [Lyrics.java]
- L2244 `cached controller callback` [Lyrics.java]
- L2248 `frame snapshot` [Lyrics.java,OverlayService.java]
- L2250 `fast loop no rescan calls` [OverlayService.java]
- L2253 `http no follow redirects` [Lyrics.java]
- L2255 `http disconnect finally` [Lyrics.java]
- L2257 `http too large fails` [Lyrics.java]
- L2260 `translate POST not GET` [Lyrics.java]
- L2263 `token threaded http` [Lyrics.java]
- L2266 `callback destroyed guard` [M] [Lyrics.java,MainActivity.java]
- L2271 `cacheCount no mutation` [Lyrics.java]
- L2275 `clearCache negative+memo` [Lyrics.java]
- L2279 `editorStatus single snapshot` [Lyrics.java]
- L2282 `prune current only own` [Lyrics.java]
- L2284 `label show lyrics redacted` [OverlayService.java]
- L2286 `candidate caps wired` [Lyrics.java]
- L2736 `lyrics row whole tap` [M] [MainActivity.java]
- L3721 `phase1 lyrics notif filtered+debounced` [LyricsListenerService.java]
- L3726 `phase1 lyrics loop gated+screenoff cancel` [OverlayService.java]

**Overlay stability / animation / slots / network loop — 29 assertions (9 MainActivity-dependent)**

- L461 `bounce one visual path` [AnimFx.java]
- L465 `bounce interpolator overlay+sheet` [M] [MainActivity.java,OverlayService.java]
- L470 `bounce debug log` [M] [MainActivity.java,OverlayService.java]
- L473 `style keeps animators` [OverlayService.java]
- L748 `black status bar flags` [M] [MainActivity.java]
- L774 `insets no page rebuild` [M] [MainActivity.java]
- L845 `black bar after decor` [M] [MainActivity.java]
- L1124 `manual insets black root` [M] [MainActivity.java]
- L1397 `outline gravity offset wired` [OutlineTextView.java]
- L1416 `outline per span run` [OutlineTextView.java]
- L1419 `outline no lineLeft double count` [OutlineTextView.java]
- L1422 `shadow per visible run` [OutlineTextView.java]
- L1513 `stepper no page rebuild` [M] [MainActivity.java]
- L1515 `stepper hold repeat wired` [M] [MainActivity.java]
- L1517 `max width stepper` [M] [MainActivity.java]
- L1629 `fast loop reschedules` [OverlayService.java]
- L1706 `single tick scheduler` [OverlayService.java]
- L2508 `outline no hasHiddenSpans` [OutlineTextView.java]
- L2509 `outline preallocated` [OutlineTextView.java]
- L2516 `layout style dedupe` [OverlayService.java]
- L2521 `flash restore colour only` [OverlayService.java]
- L2882 `overlay setText on text change` [OverlayService.java]
- L2887 `tick watchdog wired` [OverlayService.java]
- L2892 `power debug overlay vs live` [OverlayService.java]
- L3569 `v1111 cpu/plug-flash debug` [OverlayService.java,ResourceStats.java]
- L3918 `anim geometry throttled + profiled` [OverlayService.java]
- L3946 `network stale cutoff 60s` [Battery.java]
- L3949 `network fast loop 1s gated` [OverlayService.java]
- L3953 `network anim geometry 50ms` [OverlayService.java]

**Version / naming / build / signing / backup / manifest — 12 assertions (2 MainActivity-dependent)**

- L1130 `manifest internet+listener` [AndroidManifest.xml]
- L2010 `no raw new Thread outside Exec` [all-*.java-loop]
- L2013 `manifest backup rules wired` [AndroidManifest.xml]
- L2023 `backup excludes prefs+debug+blobs` [backup_rules.xml,data_extraction_rules.xml]
- L2031 `backup cloud+transfer` [data_extraction_rules.xml]
- L2036 `key dialog FLAG_SECURE` [M] [MainActivity.java]
- L2037 `key dialog no prefill` [M] [MainActivity.java]
- L2054 `signing env vars` [build.sh]
- L2242 `version constant matches build.sh` [build.sh]
- L2691 `r8 opt-in` [build.sh]
- L2693 `version code 1` [build.sh]
- L2772 `new-ui naming` [build.sh]

**Settings schema / import-export / keys — 6 assertions (3 MainActivity-dependent)**

- L2494 `export throws not empty` [Store.java]
- L2497 `export schema driven` [Store.java]
- L2499 `import single commit` [Store.java]
- L2501 `import fixed char buffer bg` [M] [MainActivity.java]
- L2503 `import privileged explicit confirm` [M] [MainActivity.java]
- L2506 `import reconcileService` [M] [MainActivity.java]

**Debug / resources / background CPU — 19 assertions (7 MainActivity-dependent)**

- L843 `battery debug lines` [Sessions.java]
- L1519 `settings 24h toggle visible` [M] [MainActivity.java]
- L2512 `theme preallocated paints` [Theme.java]
- L2524 `cpu statfs off main` [Battery.java]
- L2658 `dead views removed` [Theme.java]
- L2662 `faint AAA0C4` [Theme.java]
- L2663 `semantic colors` [Theme.java]
- L2666 `toggle checkable a11y` [Theme.java]
- L2684 `tab transition 200ms` [M] [MainActivity.java]
- L2686 `haptic clock tick` [M] [MainActivity.java,UiFactory.java]
- L2729 `toggle clickable tap fix` [Theme.java]
- L2730 `compact pill inset bg` [Theme.java,UiFactory.java]
- L2737 `background memory release` [M] [Lyrics.java,MainActivity.java,OverlayService.java]
- L3554 `debug resources` [M] [MainActivity.java]
- L3620 `v1113 refresh+profile wired` [M] [Broadcast.java,MainActivity.java,Metrics.java,OverlayService.java,Store.java]
- L3706 `v1115 bg cpu wired` [M] [MainActivity.java,OverlayService.java]
- L3740 `phase1 misc guards` [Exec.java,OverlayService.java]
- L3792 `phase3 wired` [DebugLog.java,OverlayService.java,Precise.java,ResourceStats.java,ShizukuHelper.java]
- L3881 `counters atomic zero-alloc wired` [Broadcast.java,DebugCounters.java,Exec.java,LyricsListenerService.java,OverlayService.java,Precise.java]

**Home / battery / Today / sessions / store persistence — 27 assertions (11 MainActivity-dependent)**

- L745 `today text rows no graph` [M] [MainActivity.java,Theme.java]
- L772 `startup safe page guard` [M] [MainActivity.java]
- L776 `observeDaily guarded` [Sessions.java]
- L778 `store type-safe getters` [Store.java]
- L835 `no bare optDouble NaN trap` [Sessions.java]
- L837 `global sessions lock` [Sessions.java]
- L839 `daily blob+baseline flush` [Sessions.java]
- L1122 `center migration in store` [Store.java]
- L1358 `nav restore wired` [M] [MainActivity.java]
- L1721 `metrics one ensure` [Metrics.java]
- L1723 `chargingText once per snapshot` [OverlayService.java]
- L1725 `dedupe after success` [OverlayService.java]
- L1728 `null checks + ringtone stop` [M] [MainActivity.java,OverlayService.java]
- L1732 `dialogs dismissed onDestroy` [M] [MainActivity.java]
- L1859 `store getAll fallback only` [Store.java]
- L1860 `sessions no getAll` [Sessions.java]
- L1861 `typed getters primary` [Store.java]
- L1863 `blob routing in store` [Store.java]
- L1867 `flush hooks wired` [M] [MainActivity.java,OverlayService.java]
- L1869 `migration flag one commit` [Store.java]
- L1872 `session tick one editor` [Sessions.java]
- L2527 `usage package off main` [M] [MainActivity.java,OverlayService.java]
- L2535 `play store guarded` [M] [MainActivity.java]
- L2538 `uri parse guarded` [M] [MainActivity.java,OverlayService.java]
- L2661 `type phone removed` [OverlayService.java]
- L2682 `home overlay banner` [M] [MainActivity.java]
- L2685 `dark amber banner` [M] [MainActivity.java]

**Labels editor / modes / auto-switch / instant apply — 11 assertions (7 MainActivity-dependent)**

- L751 `protocols section passive` [M] [MainActivity.java]
- L1399 `time format picker wired` [M] [MainActivity.java]
- L1574 `overlay settings note` [M] [MainActivity.java,OverlayService.java]
- L1734 `auto mode logged` [OverlayService.java]
- L2530 `priority wired autoSwitch` [OverlayService.java]
- L2680 `settings grouped order` [M] [MainActivity.java]
- L2732 `labels move compact + delegate` [M] [MainActivity.java]
- L2831 `instant apply rebuilds from cache then precise async` [Metrics.java,OverlayService.java]
- L2836 `manual pick applies before page rebuild` [M] [MainActivity.java]
- L2839 `auto check loop decoupled from interval` [OverlayService.java]
- L2844 `all mode paths instant` [M] [MainActivity.java,OverlayService.java]

**Precise / root / Shizuku honesty — 7 assertions (0 MainActivity-dependent)**

- L1871 `root record removes last ok` [RootHelper.java]
- L2042 `shizuku unbind wired` [Precise.java]
- L2047 `shell uid+enforce before destroy` [ShellService.java]
- L2062 `root AtomicBoolean timedOut` [RootHelper.java]
- L2063 `root no bare su` [RootHelper.java]
- L3764 `phase2 honesty wired` [Battery.java,Precise.java]
- L3913 `no PD PD log` [Precise.java]

### Appendix B — MainActivity-dependent assertions only (Phase 2 move list)

65 assertions; 39 depend on MainActivity alone, 26 also read other files.

- L465 `bounce interpolator overlay+sheet` [MainActivity.java,OverlayService.java]
- L470 `bounce debug log` [MainActivity.java,OverlayService.java]
- L745 `today text rows no graph` [MainActivity.java,Theme.java]
- L748 `black status bar flags` [MainActivity.java]
- L751 `protocols section passive` [MainActivity.java]
- L772 `startup safe page guard` [MainActivity.java]
- L774 `insets no page rebuild` [MainActivity.java]
- L845 `black bar after decor` [MainActivity.java]
- L1124 `manual insets black root` [MainActivity.java]
- L1127 `lyrics page + center editor` [MainActivity.java]
- L1236 `manual search ui` [MainActivity.java]
- L1354 `cache prune wired` [Lyrics.java,MainActivity.java]
- L1358 `nav restore wired` [MainActivity.java]
- L1399 `time format picker wired` [MainActivity.java]
- L1513 `stepper no page rebuild` [MainActivity.java]
- L1515 `stepper hold repeat wired` [MainActivity.java]
- L1517 `max width stepper` [MainActivity.java]
- L1519 `settings 24h toggle visible` [MainActivity.java]
- L1522 `settings lyrics master switch` [MainActivity.java]
- L1566 `settings lyrics below general` [MainActivity.java]
- L1574 `overlay settings note` [MainActivity.java,OverlayService.java]
- L1711 `charge-only shared predicate` [MainActivity.java,OverlayService.java,OverlayTileService.java,Receivers.java]
- L1728 `null checks + ringtone stop` [MainActivity.java,OverlayService.java]
- L1732 `dialogs dismissed onDestroy` [MainActivity.java]
- L1867 `flush hooks wired` [MainActivity.java,OverlayService.java]
- L2036 `key dialog FLAG_SECURE` [MainActivity.java]
- L2037 `key dialog no prefill` [MainActivity.java]
- L2266 `callback destroyed guard` [Lyrics.java,MainActivity.java]
- L2501 `import fixed char buffer bg` [MainActivity.java]
- L2503 `import privileged explicit confirm` [MainActivity.java]
- L2506 `import reconcileService` [MainActivity.java]
- L2527 `usage package off main` [MainActivity.java,OverlayService.java]
- L2535 `play store guarded` [MainActivity.java]
- L2538 `uri parse guarded` [MainActivity.java,OverlayService.java]
- L2669 `no blind notif request` [MainActivity.java]
- L2671 `qs tile request api33` [MainActivity.java]
- L2680 `settings grouped order` [MainActivity.java]
- L2682 `home overlay banner` [MainActivity.java]
- L2684 `tab transition 200ms` [MainActivity.java]
- L2685 `dark amber banner` [MainActivity.java]
- L2686 `haptic clock tick` [MainActivity.java,UiFactory.java]
- L2732 `labels move compact + delegate` [MainActivity.java]
- L2736 `lyrics row whole tap` [MainActivity.java]
- L2737 `background memory release` [Lyrics.java,MainActivity.java,OverlayService.java]
- L2768 `settings row live sync from qs` [MainActivity.java]
- L2790 `overlay state committed not apply` [MainActivity.java,OverlayTileService.java,Store.java]
- L2797 `home toggle refreshes qs tile` [MainActivity.java,OverlayTileService.java]
- L2801 `qs toggle refreshes open home/modes switch` [MainActivity.java]
- L2806 `overlay off/permission revoked removes labels` [MainActivity.java,OverlayService.java]
- L2836 `manual pick applies before page rebuild` [MainActivity.java]
- L2844 `all mode paths instant` [MainActivity.java,OverlayService.java]
- L2912 `notif mode sync qs and home` [MainActivity.java,OverlayService.java]
- L3458 `bc preview in settings` [MainActivity.java]
- L3465 `bc settings page` [MainActivity.java]
- L3469 `bc home location` [MainActivity.java]
- L3491 `bc marquee slot selectable` [MainActivity.java,OverlayService.java]
- L3497 `bc v1104 ui` [Broadcast.java,MainActivity.java,OverlayService.java]
- L3507 `bc v1105 no flash pickers` [MainActivity.java]
- L3515 `bc v1108 emoji interleave countday` [Broadcast.java,MainActivity.java,OverlayService.java]
- L3547 `bc v1109 manual weather + offline dish` [AndroidManifest.xml,Broadcast.java,MainActivity.java,OverlayService.java]
- L3554 `debug resources` [MainActivity.java]
- L3563 `v1110 weather 1min no-cache-offline debug-health` [Broadcast.java,MainActivity.java]
- L3620 `v1113 refresh+profile wired` [Broadcast.java,MainActivity.java,Metrics.java,OverlayService.java,Store.java]
- L3706 `v1115 bg cpu wired` [MainActivity.java,OverlayService.java]
- L3730 `phase1 broadcast off zero work` [Broadcast.java,MainActivity.java]

### Appendix C — read sites by file (var @ line)

- `MainActivity.java` ×22: main@459, main@741, main@766, main@832, mainSrc@1110, mainSrc2@1227, mainSrc2@1348, main3@1393, main4@1503, main5@1556, main7@1694, main2@1854, main3@2033, main4@2237, main5@2479, main6@2647, main191@2721, main192@2753, main193@2784, main194@2827, main196@2902, main@3433
- `OverlayService.java` ×18: svc@457, svc4@1507, svc5@1560, svc6@1618, svc7@1686, svc2@1852, svc4@2234, svc5@2482, svc6@2653, svc191@2727, svc193@2788, svc194@2825, svc195@2880, svc196@2900, svc198@2935, svc@3431, svc21@3911, svc22@3942
- `Lyrics.java` ×10: lyrSrc@1225, lyr@1294, lyrSrc@1346, lyr4@1505, lyr5@1558, lyr6@1616, lyr2@1850, lyr4@2231, lyr191@2725, lyr192@2751
- `Store.java` ×8: store@770, storeSrc@1108, storeSrc@1350, store3@1395, store2@1846, store5@2476, store193@2786, storeSrc@3617
- `AndroidManifest.xml` ×5: manifest@1112, man4@1509, manifest@2011, man192@2747, man@3435
- `Theme.java` ×4: theme@743, theme5@2488, theme6@2650, theme191@2719
- `build.sh` ×4: build3@2052, build4@2240, build6@2656, build192@2755
- `Sessions.java` ×3: sess@768, sess@830, sess2@1848
- `OutlineTextView.java` ×3: otv@1391, otv2@1414, otv5@2485
- `Metrics.java` ×3: met7@1692, met194@2829, metricsSrc@3614
- `Precise.java` ×3: precise3@2039, precSrc@3760, prec21@3907
- `Battery.java` ×3: batt5@2491, battSrc@3762, bat22@3944
- `LyricsListenerService.java` ×2: lis7@1688, lyrSvc@3717
- `OverlayTileService.java` ×2: tile7@1690, tile193@2782
- `RootHelper.java` ×2: root2@1856, root3@2059
- `UiFactory.java` ×2: (inline)@2687, ui191@2723
- `Broadcast.java` ×2: bc@3429, bc21@3909
- `ResourceStats.java` ×2: (inline)@3579, resSrc@3786
- `AnimFx.java` ×1: animFx@455
- `Receivers.java` ×1: rec7@1696
- `(loop: every *.java in newui/)` ×1: body@2004
- `data_extraction_rules.xml` ×1: der@2016
- `backup_rules.xml` ×1: br@2019
- `ShellService.java` ×1: shell3@2044
- `LyricsTileService.java` ×1: tile192@2749
- `notif_charging_collapsed.xml` ×1: lay198@2937
- `Exec.java` ×1: execSrc@3719
- `ShizukuHelper.java` ×1: shizSrc@3788
- `DebugLog.java` ×1: dbgSrc@3790
- `DebugCounters.java` ×1: cntSrc@3879
