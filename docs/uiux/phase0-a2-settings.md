# Phase 0 A2 — Settings screen inventory (as built)

Scope: Settings tab only. Source: `buildSettings()` MainActivity.java:4267-4441 + row
helpers it calls; defaults from Store.java / call-site `def` args. New app identity per
UIUX_AGENT_PROMPT.md owner override (separate app, v1.0.0-beta); no behaviour assumed changed.
"Instant" = takes effect with no Apply/Save and no page rebuild, unless noted.
Count: **41 controls** (switch/row/button/chip; ACCESS row-tap grant flows counted inside
their switch row, +2 affordances) + 4 display-only items (version pill, root status/note,
alerts active pill, App memory). One ScrollView page, sections in built order:
header → ACCESS → PERMISSIONS → GENERAL → LYRICS → BROADCAST FEED → ALERTS → DATA → ABOUT
→ Reset button (outside ABOUT card, MainActivity.java:4429-4440).

## Header (display)
| Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|
| "Settings" title + version pill `v<version>` (:4271-4279) | none, not clickable; version = Changelog.CURRENT_VERSION (:4262-4265) | 1.0.0-beta | none | n/a |

## ACCESS (card, :4283-4299)
| # | Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 1 | Shizuku switch (small toggle; row tap = grant/setup flow, :6562-6595) | `shizuku_enabled` (Store.java:873) | ON | OFF: Precise.setMasterEnabled(false)+ShizukuHelper.sync, no Shizuku calls, precise labels hide/dim, selections kept; ON: sync + requestPermission(100) if binder up & ungranted; overlay refreshNow (:2575-2586). Row tap: if OFF turns ON first, then grant/test/installed dialog (:6932-6960+) | yes |
| 2 | Root mode switch (row tap = request root if ungranted, else status toast :6588-6591) | `root_enabled` (Store.java:880) | OFF | OFF: no root reads, Shizuku fallback; ON+ungranted: requestRootAccess() su prompt (:2590-2597,6921-6931); overlay refreshNow | yes (grant async) |
| 3 | Precise reading test row, subtitle = Precise.diagnostics(store) snapshot at build (:4289-4298) | action: showShizukuDiagnostics() sheet | — | If neither access available: toast only ("Shizuku/Root are OFF" / "Grant Shizuku or Root first"), no sheet | yes |
| 4 | Root access sub-card: status pill + explanation + "Request root"/"Request root again" button (:6850-6918, appended inside ACCESS card :4299) | action: requestRootAccess() — also forces `root_enabled`=ON (:6922) | status from RootHelper | su prompt; on grant Precise.test; **full Settings rebuild** showTab(tab,false) immediately and again in callback (:6928-6930) | grant async; rebuilds page |

Note duplication: Root appears 3× in ACCESS (switch #2, row-tap grant, sub-card #4);
Shizuku grant reachable via switch-ON, row tap, and test row toast path.

## PERMISSIONS (card, :4303-4327) — all rows open system UI, no pref written
| # | Control | Action | Subtitle logic | Instant |
|---|---|---|---|---|
| 5 | Overlay permission | ACTION_MANAGE_OVERLAY_PERMISSION for own package (:4308-4311) | Granted·"Android may hide it over Settings" / Tap to grant | external; status re-read only on rebuild |
| 6 | Usage Access | ACTION_USAGE_ACCESS_SETTINGS (:4312-4314) | hasUsageAccess() AppOps, MODE_DEFAULT = cached async query, false until it lands (:6688-6724) | external; may show "Tap to grant" transiently |
| 7 | Battery unrestricted | ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, fallback list settings (:4315-4324) | isIgnoringBatteryOptimizations / "Tap to check" | external |
| 8 | Notifications | requestNotifications(): POST_NOTIFICATIONS runtime request, API33+ only, no-op if granted/pre-33 (:4325-4327,697-701) | Granted / Tap to grant | system dialog; row does not self-refresh |

Missing here vs manifest/app needs: notification-listener (Lyrics entry subtitle only),
location+calendar (requested when Broadcast master turned ON, :673-681), Shizuku/Root (ACCESS).

## GENERAL (card, :4329-4359) — switchRow() writes pref via putBool(apply) then `after` (:6660-6680)
| # | Control | Key | Default | Side effect (`after`/reader) | Instant |
|---|---|---|---|---|---|
| 9 | QS tile switch "Quick settings tile enabled" (:4331) | `qs_tile` | ON | **none — dead, see P9** | writes only |
| 10 | Add Overlay QS tile row (:4332-4335) | requestAddQsTile(false) | — | API33+: StatusBarManager.requestAddTileService(OverlayTileService,"Overlay") + result toast; <33: manual-edit toast (:732-762) | system prompt |
| 11 | Add Lyrics QS tile row (:4336-4339) | requestAddQsTile(true) | — | same for LyricsTileService,"Lyrics" | system prompt |
| 12 | Start on boot switch (:4340) | `start_boot` | ON | none now; Receivers boot: start overlay only if also overlay_on + canDrawOverlays (Receivers.java:12) | next boot |
| 13 | Draggable overlay switch (:4341, helper :6639-6659) | per-mode `Mode.draggable` in `modes` JSON (Store.java:60,99,168) | ON per mode | edits **current mode only** (store.currentMode(), :6640; subtitle "<mode> mode only · set per mode in Labels > Adjust"); saveModes()+refreshNow; OFF = FLAG_NOT_TOUCHABLE touch-through (OverlayService.java:1366,1668) | yes |
| 14 | Charging notification switch (:4342-4347) | `charging_notification` | ON | ON: requestNotifications(); reconcileService()+refreshNow; reader OverlayService.java:2898,3318 | yes |
| 15 | Combine up/down traffic switch (:4348-4350) | `combine_traffic` | OFF | refreshNow+updatePreview; network label one total vs ↓/↑ (Metrics.java:46) | yes |
| 16 | Auto mode switching switch (:4351-4356) | `auto_mode` (Store.java:867) | ON | clearAutoOverride() either way; ON: autoCheckNow, OFF: refreshNow (manual mode stays) | yes |
| 17 | Time format 24-hour switch (:4357, helper :5804-5832) | `time_format` (+`time_format_12h_lower` preserved, Store.java:905-918) | 24h | set24Hour preserves seconds/am-pm case; subtitle example updates in place; preview+overlay refresh | yes |

Explicitly absent: overlay master switch in Settings (comment :4358-4359; Home/Modes/QS only).
No Add Broadcast QS tile here — it lives in Broadcast sub-page (:5167-5170), unlike #10/#11.

## LYRICS (card below General, :4361-4368)
| # | Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 18 | Lyrics service master switch; whole row toggles (:5769-5800) | `lyrics_master_on` (Lyrics.java:164-166) | ON | Lyrics.setMasterOn commit + QS tile sync; ON: reconcileService; refreshNow; OFF = zero lyric work. Prefs listener updates row in place on QS toggle (:79-91,106-113) | yes |
| 19 | Lyrics Providers entry row (:4365-4368) | showSubPage("lyrics") | — | subtitle: "Priority, keys, cache" or "Needs notification access" (snapshot at build) | navigation |

## BROADCAST FEED (card, :4370-4377)
| # | Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 20 | Banner master switch; whole row toggles (:4458-4489) | `broadcast_on` (Broadcast.java:49,211-215) | ON | setMasterOn commit; ON: request location+calendar permissions (:4478-4481,673-681) + reconcileService; broadcastChanged either way; OFF = no fetch/rotate. QS sync via prefs listener (:83-84,114-121) | yes |
| 21 | Broadcast Feed entry row (:4373-4377) | showSubPage("broadcast") | — | subtitle depends on masterOn snapshot | navigation |

## ALERTS (not one card: head + 2 alert cards + sound card, :4381-4382,6150-6231)
Display: "Charging alerts" head + pill "🔔 n active" counting alert80_on+alert_full_on,
refreshed in place on master toggle (:6153-6177).
Each alert card (alertCard :6259-6340): master switch + 4 style chips
(alertStyleChip :6343-6376, tap toggles pref + restyles chip in place, no service call).
Chip defaults: Notify/Sound/Vibrate ON, Flash OFF (:6331-6332); readers
OverlayService.java:3221-3241 (notification/sound/vibration/flash at fire time).

| # | Control | Key | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 22 | 80% master "Alert at 80% / Charge level" (:6178-6179,6312-6320) | `alert80_on` | ON | pill refresh + reconcileService (charge-only start/stop) + refreshNow (:6173-6177); fires once at ≥80% charging, alert80_fired latch (OverlayService.java:3202-3205) | yes |
| 23-26 | 80% chips Notify/Sound/Vibrate/Flash | `alert80_notification/_sound/_vibration/_flash` | ON/ON/ON/OFF | read at fire time only | next alert |
| 27 | Fully charged master "100% · no current drawn" (:6180-6181) | `alert_full_on` | ON | same reconcile path; fires 100% + near-zero current, alert_full_fired latch (OverlayService.java:3212-3215) | yes |
| 28-31 | Fully charged chips Notify/Sound/Vibrate/Flash | `alert_full_notification/_sound/_vibration/_flash` | ON/ON/ON/OFF | read at fire time only | next alert |
| 32 | Alert sound card row (name subtitle `alert_sound_name`, def "Default" :6207-6209) | chooseAlertSound() ringtone picker (:7013-7027) | uri `alert_sound_uri` def "" = system default; silent = "silent" | result (req 42): writes uri+name, previews picked sound, **full page rebuild** showTab(tab,false) (:7059-7073) | picker async |
| 33 | Alert sound ▶ play button (:6214-6223) | previewAlertSound() (:6240-6258) | — | plays current/default; toast if silent/none; stops previous preview | yes |

Inconsistency: alert masters reconcile service, chips don't (harmless: read at fire time);
sound choice is global for both alerts but sits below both cards with no scope label.

## DATA (card, :4384-4424; "monitor items fold into Data" :4393)
| # | Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 34 | Export pill button (:4387) | ACTION_CREATE_DOCUMENT json, title ModernOverlayInfo-new-ui-settings.json (req 10, :7029-7034) | — | background exportJson (modes+schema prefs+label maps; no API keys/grants, Store.java:926-965) built before opening doc; toast success/fail (:7085-7113) | async |
| 35 | Import pill button (:4388) | ACTION_OPEN_DOCUMENT */* (req 11, :7035-7039) | — | capped background read → detached validate/preview → confirm dialog (privileged root/shizuku/start_boot need explicit opt-in) → atomic apply + reconcile (:7119-7146, Store.java:985-1020+); accepts legacy original-app export name | async, confirm-gated |
| — | App memory (PSS) kv display (:4395-4397) | Debug.MemoryInfo snapshot at build | — | none; stale until rebuild; kv() not clickable (:1177-1189) | n/a |
| 36 | Burn-in protection switch "Periodic 1-pixel shift" (:4398-4399) | `burn_in` | OFF | **no `after` callback** — reader OverlayService.java:1178,1574 picks it up on next layout/tick, not forced refresh | next tick/layout |
| 37 | Design capacity row, subtitle "<n> mAh" (:4400-4412) | dialog numeric EditText → `design_mah` if ≥100 (clamp read 100-30000, Store.java:903) | 6000 | Save (even invalid/unchanged): **full rebuild** showTab(tab,false); invalid silently ignored, no error shown | on Save+rebuild |
| 38 | Game apps row (:4413-4422) | dialog text → `game_packages` comma list | "" | Save: putStr + **full rebuild**; reader OverlayService.java:3166 gaming detection; no validation/normalisation beyond trim | on Save+rebuild |
| 39 | Debug mode entry row (:4423-4424) | showSubPage("debug") | — | "Logs, filters and export" | navigation |

Misplaced in DATA: Burn-in (behaviour), Design capacity (battery), Game apps (behaviour)
sit with Export/Import/App-memory/Debug purely by Phase-6 folding (:4393).

## ABOUT (card :4425-4428) + Reset (outside card :4429-4440)
| # | Control | Key/action | Default | Side effect | Instant |
|---|---|---|---|---|---|
| 40 | App version row, subtitle v<version> (:4427-4428) | showSubPage("whatsnew") | 1.0.0-beta | What's new log; no separate row (owner rule kept) | navigation |
| 41 | Reset all settings button (small button under ABOUT card) | confirm dialog → store.resetAll() (:4429-4438) | — | clears ALL prefs+blobs, default modes (Store.java:1271-1278); editModeId=normal, search cleared, DebugLog re-enabled, Precise master re-synced, reconcileService, jumps to Home tab. No undo, no export-first prompt | yes, destructive |

## Export/import schema note
SettingsSchema.TABLE is the single export+import table (Store.java:920-925).
Privileged (stripped on import unless confirmed): start_boot, shizuku_enabled,
root_enabled (SettingsSchema.java:120-125). Grants/API keys never exported.
`qs_tile` is in the table (:127) so it round-trips despite being dead (P9).

## P8 verdict — CONFIRMED, with nuance
- One long page: single ScrollView (showTab :973-983) containing header + 8 section
  heads (ACCESS/PERMISSIONS/GENERAL/LYRICS/BROADCAST FEED/ALERTS/DATA/ABOUT) +
  Reset, built top-to-bottom in buildSettings :4267-4441. No collapsing, search or sub-nav;
  only Lyrics/Broadcast/Debug/What's-new leave the page. Scroll position is saved/restored
  per tab (:958,964-966,995-999).
- Draggable among globals: GENERAL card order is QS tile, Add Overlay tile, Add Lyrics
  tile, Start on boot, **Draggable overlay (#13, :4341)**, Charging notification, Combine
  traffic, Auto mode, Time format — a per-mode property between global switches.
- Which mode it edits: **the currently active mode only** — draggableSettingsRow reads
  store.currentMode() (:6640; current_mode pref, Store.java:426-427), subtitle admits
  "<mode> mode only · set per mode in Labels > Adjust" (:6649-6650). It is NOT the Labels
  edit-mode: Adjust sheet edits editModeId's mode (drag row :2862-2869, editModeId :33,2386),
  so Settings and Adjust can silently edit different modes. Same property duplicated in
  both places; default ON per mode (Store.java:60), legacy global `draggable` pref only
  feeds one-time migration (Store.java:293-296) + import-only schema entry
  (SettingsSchema.java:132).
- Risk: user in e.g. Gaming mode toggles it in Settings believing it global; Normal/
  Landscape/Charging keep their own values. Prompt target (move to Position & style,
  "Editing <mode> only") matches the actual semantics.

## P9 verdict — CONFIRMED dead
Whole-codebase search for `qs_tile` (source, excl. build/ binaries + docs):
only 2 hits — writer switchRow at MainActivity.java:4331 (def ON, after=null) and
export/import schema entry SettingsSchema.java:127. No reader anywhere: Overlay/Lyrics/
Broadcast tile services and requestAddQsTile (:732-762) never consult it; tiles work
regardless of the switch. Toggling it changes nothing except the stored/exported value.
Safe redesign action per prompt §3.5: remove row, keep schema key for import/export compat.

## Live-update / rebuild behaviour on Settings
- No timer rebuild: 2s refresher handles home/labels/debug/charger/adjust only, not
  settings (:274-289). Plug colour-lerp rebuild explicitly skips labels/settings (:789-792).
- In-place updates: ACCESS subtitles+toggles via updateSettingsAccessLive (:2551-2571)
  on master toggle / Shizuku callbacks (Precise.onUpdate → settings branch :251-257;
  installed-change listener :293-294). Lyrics/Broadcast master rows via prefs listener
  (:79-91) so QS-tile toggles sync without rebuild. Alert pill, chip styles, time-format
  subtitle, master-row subtitles all update in place.
- Dead-ish live path: updateSettingsShizukuLive (:2534-2543) writes shizukuStatusView/
  shizukuDiagView, but those refs are assigned only inside tile() (:1853-1854),
  which has zero callers (dead helper), and nulled on every showTab (:972) — always
  null, so the
  Precise-test subtitle (:4290) and ACCESS subtitles do NOT live-refresh from that path;
  ACCESS relies on updateSettingsAccessLive, test-row diagnostics stay build-time snapshot.
- Full rebuilds (showTab(tab,false), scroll restored): Request root (twice: immediate +
  callback :6928-6930), Design capacity Save, Game apps Save, alert-sound pick result
  (:7073). Import apply and Reset rebuild via reconcile + tab jump (Reset → Home :4437).
- Stale-until-rebuild snapshots: all PERMISSIONS subtitles, Lyrics/Broadcast entry
  subtitles, App memory, root sub-card status/pill/note (built once :6861-6877; only the
  ACCESS switch subtitle above it updates in place — they can disagree), version pill.
- Switch rows generally: putBool apply() (async disk, in-memory immediate, Store.java:501-503)
  + optional after; no row rebuild, scroll/focus preserved. Exceptions: burn_in has no
  after (delayed effect), qs_tile/start_boot have no immediate effect by design/dead.

## Dead / duplicated / inconsistent controls
1. Dead: QS tile switch #9 (P9). Also updateSettingsShizukuLive settings branch (above).
2. Duplicated: Draggable (Settings current-mode vs Adjust edit-mode); Root grant ×3 in
   ACCESS; Lyrics/Broadcast masters also in their sub-pages + QS tiles (synced, by design);
   Auto mode also on Modes; Time format also in Time label sheet (synced, Store.java:914-918);
   Add-tile rows split: Overlay/Lyrics in Settings GENERAL, Broadcast in Broadcast page.
3. Inconsistent grouping: DATA holds behaviour (burn-in, game apps) + battery (design
   capacity); GENERAL mixes QS tiles, boot, per-mode draggable, notification, traffic,
   auto-mode, time format; ALERTS is 3 separate cards under one head while other sections
   are single cards; Reset sits outside ABOUT card (visually separated — matches prompt
   target) but with no undo/export prompt.
4. Inconsistent feedback: Design capacity invalid input silently ignored + rebuild;
   Game apps unvalidated free text; Notifications row no-ops when already granted;
   Precise test row toasts instead of opening setup when access OFF.
5. Accessibility notes for redesign: switchRow sets min height MIN_TOUCH_DP (:6673) but
   accessRow/master rows rely on padding only; ACCESS toggles are small 44x26dp
   (comment :6560); alert chips ~icon+label, height from padding (:6347-6348);
   several subtitles singleLine+ellipsize (ACCESS :6572-6573, alert card :6299-6303)
   vs accessRow wrapping 2 lines (:6623-6627) — font-scale behaviour differs by row type.
