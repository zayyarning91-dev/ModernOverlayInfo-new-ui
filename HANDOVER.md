# HANDOVER — ModernOverlayInfo New UI (for Google AI debug review)

Current: **v1.1.23-beta, versionCode 25** (`build.sh` VERSION_CODE/VERSION_NAME).
Repo: https://github.com/zayyarning91-dev/ModernOverlayInfo-new-ui
Package `com.modern.overlayinfo.newui`. Pure Java, min SDK 26, target 35, no Gradle.
Device: REDMAGIC 10 Air (NX779J), Android 16 / RedMagicOS 11, rooted, Shizuku available.
This is a **separate app** beside the original ModernOverlayInfo — do not merge them.

## Build / test

- Build: `./build.sh` — manual aapt2 + javac (source/target 8) + d8 + zipalign +
  apksigner. Needs JDK 17 + Android SDK 35 (`ANDROID_HOME` or `~/workspace/toolchain`).
  Output `ModernOverlayInfo-v<VERSION>-new-ui.apk`. Signing keystore is **not in repo**
  (env `MOI_KEYSTORE` etc., or private local path); without the owner's keystore your
  APK will not install over the owner's build — that is expected, do not "fix" it.
- Tests: `tests/run.sh` — JVM suite `tests/DebugTests.java` (~1600 assertions, all must
  pass; last run 1603 pass / 0 fail). org.json in android.jar is a stub; JSON tests use
  pure `JsonTree`. Many tests assert source-code invariants — if one fails after your
  change, you probably broke an invariant below; do not weaken the test.
- Version bump per fix: `build.sh` VERSION_CODE+1 / VERSION_NAME, add entry in
  `Changelog.java` (shown at Settings → App version → What's new), update version
  assertions in `tests/DebugTests.java`.

## Architecture (one package, ~42k lines incl. tests)

`app/src/main/java/com/modern/overlayinfo/newui/`

- `OverlayService.java` — the engine: per-label overlay windows, modes, broadcast
  banner window + roll, lyrics window, notifications, network callback.
- `Broadcast.java` — Broadcast Feed: items (news/weather/holidays/calendar/count days),
  fetch/cache, offline mechanic, Gemini summary, rotation timing.
- `RainViewer.java` — rain verdict from RainViewer radar. `WeatherProviders.java` —
  Open-Meteo / WeatherAPI / OpenWeatherMap (temp/feels/etc.).
- `Lyrics*.java`, `LyricChunking.java`, `LyricAnimations.java` — lyrics providers,
  timed chunking, karaoke/typewriter.
- `Labels.java`, `LabelSheet.java`, `ModesScreen.java`, `OverlayScreen.java`,
  `HomeScreen.java`, `SettingsScreen.java`, `MainActivity.java` — UI (programmatic,
  no XML layouts except charging notification).
- `Precise.java`, `RootHelper.java`, `ShizukuHelper.java`, `ShellService.java` —
  root/Shizuku precise readings (PD PPS, charger live, FPS, GPU, temps).
- `Store.java` (SharedPreferences wrapper), `SettingsSchema.java` (export/import),
  `DebugLog.java` + `DebugCounters.java` (Debug page, per-function health/CPU, .md export).
- `BackgroundCpu.java` — background throttling/marquee math. `NetworkStateMachine.java`
  — network label show/hide. `Battery.java`, `Sessions.java` — battery/Home stats.

## Hard invariants — do not break

1. **Banner Option B (device-proven root cause).** Never `broadcastText.setSingleLine(true)`:
   it enables horizontal scrolling → Android VERY_WIDE layout (1,048,576px), text centred
   at scrollX≈523944, banner invisible (v1.1.3–v1.1.7 all failed this way). Keep:
   clipping `FrameLayout` container, `setSingleLine(false)` + `setMaxLines(1)` +
   `setHorizontallyScrolling(false)`, bounded width, manual bounded `translationX` roll,
   configure before `setText`. **`scrollX` must always be 0** in debug log.
   Same pattern for lyric rows (`tv`/`tv2`).
2. **One banner item per rotation slot.** Conditions are split (rain, feels, temp… each
   own slot), never combined into one line. Global = regional holiday → show once
   (3s, not 6s), regional-only → `Name (regional)` exactly once, no trailing "Today".
3. **News rolls exactly once** start→end, brief end hold, then next item; rotation delay
   = entrance + start hold + real roll travel + end hold (not default duration).
   Non-looping marquee offset for news; other long items keep looping.
4. **Offline mechanic.** No-fetch items (holidays, count days, cached calendar) show
   normally offline. News: fetched once/day, same-day cache shows even if connection
   drops later; daily fetch impossible/failed (`bc_news_offline`) → offline dish item
   instead of stale headlines. Weather fetch fail/offline (`bc_wx_offline`) → offline
   dish; connection returning refreshes weather immediately (network callback, interval
   skipped, 60s throttle), success clears the dish. Offline item text is empty **by
   design** (`OFFLINE_TEXT = ""`, icon-only animated dish) and must survive the
   empty-text filter in `Broadcast.items()` (`"offline".equals(it.kind)` exemption) —
   removing that exemption silently kills the indicator (that was a real bug).
5. **Gemini summary.** Model `gemini-3.5-flash-lite` (2.5-flash retired → 404 for new
   keys). Gemini 3.x: `thinkingLevel: MINIMAL`, no `thinkingBudget: 0`, no deprecated
   `temperature`. Owner's own key, entered in-app, sent only in `x-goog-api-key` header,
   never logged (error body logged with key redacted). One batched request per news
   fetch, summary ≤15 words / 1 line, age suffix kept. No key / failure → raw headline
   fallback, news never blocked. Owner decision: API keys **may** be in settings export.
6. **RainViewer rain.** Free public API, no key:
   `https://api.rainviewer.com/public/weather-maps.json` → latest past frame → zoom-7
   radar tile at exact lat/lon → centre pixel → dBZ via official colour table.
   ≥15 dBZ = raining (Light <30, Moderate <40, Heavy <50, Very heavy ≥50).
   Coverage tile checked first (no coverage must never read "No rain"); frame >30min
   stale or any failure → provider rain fallback. No mm amount invented from radar.
   Attribution "Live radar by RainViewer" in UI. Provider rain rule elsewhere:
   real rain needs precip ≥0.25mm; condition text alone is not truth.
7. **Never fake readings.** Precise labels hidden/dimmed without root/Shizuku;
   charger-side never from battery-side; live never from max/contract (label max as max).
   Shizuku shell cannot read usb/ucsi/typec on this phone; root can. Root preferred,
   Shizuku fallback, Shizuku OFF does not block root.
8. **Disabled = zero work.** Off section/label/service must not fetch/tick/cache/animate.
   Lyrics master OFF = zero lyric work. Prioritize lyric: lyric active (song started,
   before first line) stops banner fully; master-on alone does not.
9. **Lyrics.** Standalone page (not in general Labels list), master + per-mode toggles,
   own animation duration 200–5000ms (typewriter respects it), main/translation colours
   separate with visible swatches, combined shadow+backdrop (amounts 0–100%) for both
   rows, row-gap stepper, long lines split into timed word-boundary chunks (main and
   translation), translation never hidden by marquee.
10. **UI shape.** Settings/Broadcast big groups collapse to one-line expandable rows;
    Root/Shizuku/Precise test/Overlay permission and Debug mode stay visible outside.
    Overlay plain transparent text, no pill, no anchor option; right group right-anchored;
    each label its own window so neighbours stay pixel-still. App not fullscreen.
    What's new only via Settings → App version tap.
11. **Background budget.** Normal optimisation only (~2%/day acceptable): background
    tick 10s, animations off in background (exceptions: gaming, lyrics showing,
    broadcast roll 15fps, broadcast transition when screen on), precise reads gated to
    shown/due labels. Debug support required for every new function.

## Known unproven / open (device test pending, do not claim fixed)

- v1.1.23 RainViewer verdict vs actual rain outside over time (first log: No rain,
  frame ~8min old — correct that once).
- Gemini summary quality/length on real headlines (log `applied=4/4` once).
- Offline dish in airplane mode + weather instant-refresh on reconnect.
- Collapsed Settings/Broadcast page feel; banner colour/shadow/outline look;
  lyric shadow/backdrop/gap feel; typewriter speed feel.
- Audit findings not yet fixed (owner said do not fix yet): long Myanmar lyric lines
  lose spaces in chunking (Myanmar treated as CJK in `LyricChunking`), long plain/
  unsynced lyric lines truncate with `…`, large translation text size can clip.
- Section 6 roadmap paused by owner: broadcast CPU redundant work, PSS jump,
  god-class split (`OverlayService`/`Broadcast` are large), swallowed exceptions,
  testing gaps. Do not start without owner approval.
- Bounce animation: parked, do not raise. Millisecond status-bar flash: parked.

## How to debug from owner's logs

Owner exports Debug .md and relays it. Key lines: `BROADCAST show items=… kinds=…`,
`OVERLAY add broadcast … scrollX=0 tx=… kind=… rolling=…`, `BROADCAST news summary
gemini applied=N/N` (or `http=…` + redacted error), `BROADCAST rain radar
source=rainviewer.com dbz=… raining=… frameAgeSec=…`. Read the whole log before
concluding; reproduce root cause in code before fixing; smallest change; run
`tests/run.sh`; report changed / verified / not verified. Never present estimated
values as real readings.
