# Phase 0 A1 — Navigation, Home, Modes inventory

Scope: nav/screen map + Home + Modes only. Source: `MainActivity.java` (7238 lines,
`app/src/main/java/com/modern/overlayinfo/newui/`), `NavState.java` (53), `Store.java`
defaults. Line refs = MainActivity.java unless prefixed. No code changed.
Owner override applies: separate new app, fresh data (no upgrade migration).

## 1. Screen map

Single Activity, views built in code; `showTab()` 957 / `showSubPage()` 900 swap one
ScrollView in `pageHost`. Bottom nav (`buildNav` 865, min height 62dp, icon+10.5sp
label) visible on tabs, GONE on subpages (907).

| Id | Screen | Builder | Reached from | Back |
|---|---|---|---|---|
| `home` | Home (battery) | buildHeader 1106 + buildHome 1286 | tab; default | exits app |
| `modes` | Modes | buildModes 1942 | tab; Home mode chip 1147 | exits app |
| `labels` | Labels (+Adjust FAB 1007) | buildLabels 2616 | tab; mode menu "Labels" 2309 | exits app |
| `settings` | Settings | buildSettings 4267 | tab | exits app |
| `charger` | Charger Data Check | buildChargerPage 6399 | Home row 1457 only | parent `home` |
| `lyrics` | Lyrics Providers | buildLyricsPage 5211 | Settings row 4368 | parent `settings` |
| `broadcast` | Broadcast Feed | buildBroadcastPage 4625 | Settings 4377; Home location row 1305; intent extra `open_broadcast` 311-315 | parent `settings` |
| `debug` | Debug mode | buildDebugPage 5870 | Settings 4424 | parent `settings` |
| `whatsnew` | What's new! | buildWhatsNewPage 6522 | Settings App version 4428 | parent `settings` |

Tab ids/order `NavState.TABS={home,modes,labels,settings}` NavState:9; subpages
`{debug,whatsnew,charger,lyrics,broadcast}` NavState:10-11. Unknown tab→home,
unknown subpage→null (NavState:13-20). `parentTab`: charger→home, all else→settings
(NavState:22-24) — so Broadcast opened from Home still Backs to Settings, not Home.
Subpage header back arrow 6377-6383 = same parentTab. System Back 459-464:
landscape-adjust→exit fullscreen only; subpage→parent tab; tab→`super` (exit).
No back stack/history: tab switch replaces page; re-tapping active tab is a no-op
(888, `if (!target.equals(tab))`).

### Dialogs / sheets / popups (all AlertDialog unless noted)
Home/Modes: mode overflow PopupMenu 2292; Rename mode 2341; Add mode 2349;
Trigger for <mode> 2368 (+ nested value input 2375); Font · <mode> only 2049.
Labels/Adjust (detail in A2): Adjust sheet (bottom-gravity dialog) 1036-1104;
label colour sheet 3454; label animation/visibility/refresh sheet 3625;
type-position 3069; Copy labels from 3155; Copy style from 3169.
Settings/subpages (detail in A3): Design capacity 4404; Game apps 4417;
Reset all settings? 4430; broadcast choice 4526, Count day name 4800,
Add news keywords 4939, weather key 5613; lyrics Line weight 5341,
Auto-delete cached lyrics 5386, Clear lyrics cache? 5403, lyric animation 5415,
Manual lyric search 5491, Lyrics diagnostics 5527, provider key 5645,
Translate into 5745; Shizuku diagnostics sheet 6733; Shizuku not running 6958 /
not installed 6982; Import settings? 7167. External: system permission dialogs,
Settings intents (overlay/usage/battery, via openSettingsIntent 1193), ringtone
picker 7013, file pickers export/import/debug-md (7029/7035/6598), share chooser 6037.
Safe fallback page (no id) if page build throws: showPageSafe 934-955.

### Nav/scroll restore
- Persisted keys: `nav_state` = `tab|subpage|scrollY` (NavState:33-37) +
  per-screen `nav_scroll_tab:<tab>` / `nav_scroll_sub:<sub>` (persistNavState
  187-194). Written on every showTab/showSubPage, onPause/onStop/onSaveInstanceState
  (181-222, 340-366). Scroll captured before page swap (captureNavScroll 175-180).
- Restore: bundle first, else prefs (195-214); subpage forces parent tab
  (NavState:49); pendingScroll = max(bundle, saved per-screen) 210-213; applied
  via `scroll.post(scrollTo)` 924-931 / 996-1000. Rotation: manifest configChanges
  handled in place, no rebuild (445-458). onResume rebuilds only if views were
  released in background, same tab/subpage/scroll (330-339); background release
  drops whole view hierarchy (392-443) but keeps tab/subPage/navScroll fields.
- Not restored: editModeId (reset to current mode on create 242), label search,
  adjust group, dialog state (adjust/diag dismissed on background/destroy
  393-405, 636-646), Home detail-expanded state. Landscape-adjust process death:
  `landscape_adjust_prev` restores pre-adjust mode (237-241).
- Deep link: only `open_broadcast` intent extra; consumed once (311-315).
  QS tiles/notification mode Prev-Next act via prefs, not navigation.

## 2. Live update / rebuild behaviour (Home + Modes)
- 2s foreground refresher (283-296): Home→updateHomeLive in place; Labels/Debug/
  Charger/Adjust similarly; **Modes has no live tick** (not in the chain).
- Precise.onUpdate (255-266): Home→updateHomeLive, never rebuild (comment 258-260).
- Prefs listener (75-91): overlay_on→toggle refs in place; current_mode→
  refreshModePage = **full showTab rebuild** of Home/Modes (92-97) — e.g.
  notification Prev/Next rebuilds the open page (scroll restored, animations restart).
- Permission result (code 21/22) on Home→full showTab rebuild (669-670).
- Accent change plugged/unplugged: applyAccent may rebuild (769-801, showTab at 792
  when accent flips) — verify in A3/theme.
- Most Home/Modes control taps end in `showTab(tab,false)` full rebuild
  (1213,1230,1246,2053,2130,2186,2193,2315-2380) with scroll restore; switches
  themselves update in place first (see tables).

## 3. Home inventory (in visual order)
Header is built separately (buildHeader 1106, only for home 991) then buildHome 1286.
Interactive controls = 5 (overlay toggle, mode chip, location row, grant button
conditional, charger row). Everything else is display-only text/cards.

| # | Control / element | Key/action | Default | Side effect / notes |
|---|---|---|---|---|
| H1 | Model "REDMAGIC 10 Air" hard-coded 1113 + subtitle modelSub 1116 | display; subtitle=homeSubtitle 545-557 | design 6000mAh | Unplugged: `<design> mAh · Root mode ON/OFF/not granted`; plugged: adapter name/id + `Max available <w>` if honestly reported, else design mAh, + root text. Live-updated 1793-1800. Model name not read from device. |
| H2 | "Overlay" toggle top-right 1128-1135 | `overlay_on` Store:857-858 | **false** | setOverlay 1200-1231: ON w/o permission→commit OFF, toast, open overlay-permission settings, rebuild; else commit, start/stop service (charge-only may keep running), QS tile refresh, **full page rebuild**. QS/prefs sync in place 98-105. Note: prompt/owner rule said top-LEFT; code is top-right of header. |
| H3 | Mode chip `<mode> · Auto/Manual` 1139-1155 | tap→Modes tab | auto_mode=true Store:867 | Display live-updated 1801-1802; bolt icon always, even discharging/manual. |
| H4 | **Location row** 📍 + chevron 1288-1314 | tap: no loc permission→requestBroadcastPermissions (coarse loc + calendar, code 21) 673-681; else→broadcast subpage | always shown | Text homeLocationText 682-688: place name / "Location set" / "Locating…" / "Location not set · tap to grant". Updated onResume via Broadcast.updateLocation 307-310 and permission result 664-668. |
| H5 | Setup banner "Overlay permission needed" + Grant button 1333-1355 | only if !canDrawOverlays | hidden normally | Opens overlay permission settings. Duplicates H2's permission path. |
| H6 | Hero card 1358-1399: CellView 82x118dp, big %, state, ETA, stats Voltage/Temperature(+Cool/Mild/Warm)/Current(+In·plug/Out)/Power(+PD line or "Battery-side"/"Discharge") | display, live 1746-1806 | -- placeholders until first update (same build) | First build only: 0→pct count-up 1200ms + stagger fade 700ms (1389-1395,1568-1579); homeAnimatedOnce never reset per process. ETA: to-full/Fully charged/Bypass/measuring or left/measuring. |
| H7 | "Charging / Discharging" + ●Live HH:mm 1402-1409; merged IN/OUT cards 1410-1430 (stateCard 1583: mA, V·W, today In/Out mAh·Wh) | display live 1813-1827 | inactive side 0 mA | Both sides always shown; duplicates hero Current/Power + Today totals. |
| H8 | Detail card + Charging/Discharging badge 1433-1450; rows populateDetail 1686-1731, **rebuilt removeAllViews every live tick** 1688 | display | — | Plugged (11 rows): Remaining, Charging line, Charger (live + PD/max contract, or honest no-access text), Battery V-A·W, ETA 80%, ETA 100%, Speed %/min, Elapsed, Avg/Peak W, mAh added, Bypass, Temperature. Unplugged (9): Remaining, Battery, Drain %/h, ETA 20%, ETA empty, Screen-on, Avg/Peak, mAh used, Elapsed, Temperature. |
| H9 | "Charger Data Check (Root Mode)" slim row 1453-1469 | tap→charger subpage, chargerDeepRequested=false | always shown, no data on row | Shown even unplugged / root off (title says Root Mode regardless). |
| H10 | Today head + date `EEE, d MMM · 00:00 – HH:mm` 1474-1486; text rows Charged/Used/Net/Avg charge/Avg discharge 1487-1510 | display live 1830-1852 | -- | mAh+Wh; Avg rows add Peak mA·W. Text only, no graph ✓. Date computed at build, not live (stale across midnight until rebuild). |
| H11 | Battery health head + 🍃% 1513-1520; ring + Health %, Actual capacity, Wear, Cycles 1521-1548 | display live 1854-1863 | —/Measuring | Health % shown twice (head + ring centre). |
| H12 | Session history head + "See all ›" 1551-1556; current session row + up to 6 history rows / empty text 1557-1579 | display, **build-time only** (not in updateHomeValues) | — | "See all ›" and history rows (trailing ›) have **no click listener** — dead affordances. Current row stale until rebuild. |

Build side effects: observeSession/observeDaily/seedToday (1316-1318); if plugged+
foreground, Precise.ensure pd_protocol+charger_live 1324-1330. updateHomeLive
1732-1745: plug flip→applyAccent (rebuild) and return; else in-place text updates
except Detail rows rebuilt wholesale each tick (H8) and session history never updated.

### P10 verdict — CONFIRMED, with nuance
Home does open with a Broadcast location row: it is the first element buildHome adds
(1288-1314, before hero), always visible even if Broadcast Feed master is OFF
(no masterOn check), and its tap/permission flow is Broadcast's. That breaks
"Home = battery only" (prompt §2 P10, §3.2 move to Broadcast page) and the class
comment itself (25-26) claims battery-only. Nuance: owner previously asked for
location on Home (comment 1287-1288 "owner: shown on Home"), and header (model/
overlay/mode) precedes it visually. Redesign must get owner to re-confirm removal;
do not silently drop. Also onResume auto-updates location (307-310) regardless of
Broadcast on/off — check zero-work rule in A3.

## 4. Modes inventory (buildModes 1942-2290)
Mode objects persist as JSON pref `modes` (Store:395-402); `current_mode` default
`normal` (Store:426). Built-ins Normal/Landscape/Charging/Gaming (Store:247-261),
defaults: font Default, opacity 100, outline+shadow ON @70, interval Normal/
Landscape 2000ms, Charging 5000, Gaming 1000 (Store:16,55-61). Style edits apply
to **active mode only**, saved live via saveModeStyleLive 1887-1891
(saveModes + OverlayService.refreshNow, no Apply). No live tick on this page:
descriptor/charging line/label counts are build-time snapshots.

| # | Control | Key/action | Default | Side effect / notes |
|---|---|---|---|---|
| M1 | Back circle 1950-1960 | tap→Home tab | — | Inconsistent: Modes is a tab, system Back exits app, this goes Home. 48dp ✓ |
| M2 | Title "Modes" + "Personalize how your display feels" 1961-1972 | display | — | — |
| M3 | Overflow ⋮ circle 1973-1985 | modeMenu(active) | — | Menu for ACTIVE mode (see M13). 48dp ✓ |
| M4 | Hero: mode icon, name, "Active now · <descriptor> · N labels", ●ACTIVE pill 1999-2032 | display | — | Descriptor modeDescriptor 1877-1886 hard-coded per type ("Everyday · Auto" etc.) — says Auto even in Manual; charging shows live chargingLine or "Plugged in · ask 5s". |
| M5 | Overlay toggle in hero head 2033-2039 | `overlay_on`, same setOverlay as H2 | false | Duplicate of Home toggle (intentional sync); no "Overlay" text label here, contentDescription only. |
| M6 | Font tile + value + › 2042-2056 | dialog list Mono/Default/Condensed/Rounded/Serif/Bold → active.font | Default | Save live + full rebuild. No current-item checkmark in dialog. |
| M7 | Opacity tile, % value, SeekBar 0-100 2057-2072 | active.opacity, min clamp 5 | 100 | Live on every progress change (saveModes+refreshNow per step); label shows raw p (can show 0-4% while stored 5). |
| M8 | Outline tile, Off/% , SeekBar 2075-2093 | outlineOn=p>0, outlineStrength=p if >0 | ON 70 | 0=off, strength remembered. Live per step. |
| M9 | Shadow tile, Off/Light<40/Soft<80/Strong, SeekBar 2094-2112 | shadowOn/shadowStrength | ON 70 | Value text is word, not % (inconsistent with Outline). Live per step. |
| M10 | Refresh interval tile, "x.x s", segmented 1s/2s/5s 2115-2140 | active.intervalMs | per mode above | Only 3 choices; if stored interval is other (import/Adjust), no chip selected but value shows it. Tap→save+rebuild. |
| M11 | Position tile "L <leftX> · R <x> · Y <y>" + mini phone + › 2141-2164 | tap→openAdjustForMode(active) = Adjust sheet (landscape→fullscreen) | L8 R1070/2420 Y4 | Shows only leftX/x/y; leftY/centerX/centerY hidden. Mini phone block always top-right regardless of actual position. |
| M12 | "Other modes" + "Tap Adjust to customize a mode" + Auto/Manual segmented 2167-2203 | `auto_mode` | **true (Auto)** | Auto: putBool true, clear override, autoCheckNow, rebuild. Manual: false, clear override, rebuild. Segmented sits under Other modes, far from hero it affects; no explanation of why current mode active / override state. Tapping already-selected side still runs + rebuilds. |
| M13 | Per other-mode card 2205-2265: icon, name, descriptor·N labels; ⋮ (48dp); "Adjust ›" pill; whole card tap | card→selectModeManually 1235-1247; ⋮→modeMenu(m); Adjust→Adjust sheet for m | — | Select: setCurrentMode; Auto ON→manual override held, OFF→clear override; overlay instant, then rebuild (card moves to hero). Active mode has no card (hero instead), so list order changes on select. |
| M14 | modeMenu PopupMenu 2291-2328 | Use / Labels / Adjust / Rename / Copy (+Trigger/Delete custom only) | — | Use=selectModeManually (duplicate of card tap; on active mode = reselect+rebuild). Labels: editModeId=m, go Labels tab. Adjust: sheet. Rename: dialog 2338-2346 (empty name silently ignored). Copy: duplicate as custom "<name> copy", no rename prompt. Trigger (custom): dialog 2363-2387 manual/app/landscape/portrait/charger/battery_below/above + package/percent input, **no validation** (percent not numeric-checked). Delete (custom): **immediate, no confirmation/undo**; if current→normal. Built-ins cannot delete/trigger-edit. |
| M15 | Add mode dashed row 2266-2289 | dialog From scratch / Copy current mode 2347-2362 | — | From scratch: labels batt_pct/batt_temp/time, name "New mode", type custom, trigger manual. Copy current: copy of active. Both then immediately open Rename dialog AND rebuild page behind it (2359-2360). New mode not auto-selected. |

## 5. Dead / duplicated / inconsistent (Home+Modes)
1. Dead affordances: Home "See all ›" + history row chevrons, no listener (1554,1570).
2. Dead code: tile()/tileLp() 1835-1867 (no callers), todayShowUsed/todayWeek
   fields (36-37), adjustExpanded/adjustLeftGroup legacy fields (34,137),
   homeBuiltAt written (1317,1750) never read. pageTitle() 1168-1176 is used by
   Labels only; its dots icon is non-clickable and it returns an empty 1sp view.
3. Duplicated: overlay toggle Home+Modes (synced, intentional); permission grant
   banner vs toggle path; hero stats vs IN/OUT vs Detail vs Today (same mA/W/temp
   up to 4 places); health % head+ring; mode select card tap vs menu Use;
   Adjust entry: Modes pill, menu Adjust, Position tile, Labels FAB (A2).
4. Inconsistent: overlay toggle top-right vs owner top-left rule (H2); Modes back
   circle→Home vs system Back→exit; descriptor says "· Auto" in Manual (M4);
   Shadow word vs Outline % (M8/M9); opacity label vs clamped store (M7);
   Charger row "(Root Mode)" always shown (H9); bolt chip icon always (H3);
   Broadcast-from-Home Back lands Settings not Home (§1); location row shown
   even with Broadcast OFF (P10); Detail rebuilt per tick vs in-place rule (§2);
   current_mode pref change rebuilds whole Home/Modes (§2).
5. Missing vs prompt §3.2/3.4 target: no setup-checklist card (only overlay
   banner), no why-active/override explanation, trigger not in plain words on
   cards (descriptor is marketing text), rename/duplicate/delete only via ⋮ menu,
   delete has no confirm (prompt wants confirm), sessions not collapsible.
