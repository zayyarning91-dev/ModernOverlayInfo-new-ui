# Phase 0 audit — Part B: Labels / Overlay editor, per-label settings, Adjust sheet

App: ModernOverlayInfo New UI v1.0.0-beta (`com.modern.overlayinfo.newui`), base = original
v1.10.25-stable with identity-only changes. Owner override in `UIUX_AGENT_PROMPT.md` read first:
separate new app, fresh data, versioning restarted; Phase 0/1 gates apply, no redesign built yet.

Scope audited (code only, no device run):

- `MainActivity.java` — Labels page (`buildLabels` 2616, `buildLabelList` 3181, `labelRow` 3272,
  drag-sort 3380), colour dialog (`showLabelColorDialog` 3454), per-label sheet
  (`showLabelAnimationDialog` 3625: Animation/Visibility/Refresh tabs + Time format),
  Adjust FAB/sheet (`buildFab` 1007, `showAdjustSheet` 1036, `buildAdjust` 2738),
  preview/live update (`updatePreview` 2394, `updateLabelsLive` 2501), landscape adjust
  (`enter/exitLandscapeAdjust` 470/482).
- `Labels.java` (catalogue), `Store.java` (mode + per-label storage),
  `LabelColors/LabelAnimations/LabelVisibility/LabelRefresh/LabelOrder.java`,
  `Theme.java`/`UiFactory.java` (control sizes), `TrafficAnimation.java`, `TimeFormat.java`.

Line numbers are this repo's current `MainActivity.java` unless a file is named.

## 1. The 41 labels

Categories are exactly as coded in `Labels.java:14-17,23-72`:
`System / Network / Time / Thermal` (18), `Battery Live` (15), `Battery Statistics` (7),
`Media` (1). 10 labels are precise (root/Shizuku-gated). Note the prompt's target design calls
the first category just "System"; the code's name is longer.

Default on/off + group come from `Store.defaults()` (`Store.java:245-267`). Modes:
**N**ormal (5 shown: L `date`, C `lyrics`, R `network,batt_temp,volt_amp`),
**L**andscape (4, all R), **C**harging (7, all R), **G**aming (7, all R).
"Add→" is where the row switch puts a label that is currently off
(`MainActivity.java:3362-3364`): Right group for everything except `lyrics` → Center.

| # | id | Display name | Category | Precise | Default on (mode-group) | Add→ |
|---|---|---|---|---|---|---|
| 1 | `cpu_pct` | CPU % | System/Network/Time/Thermal | no | — | R |
| 2 | `cpu_freq` | CPU frequency | System/Network/Time/Thermal | no | — | R |
| 3 | `ram` | RAM used/free | System/Network/Time/Thermal | no | — | R |
| 4 | `storage_free` | Storage free | System/Network/Time/Thermal | no | — | R |
| 5 | `uptime` | Uptime | System/Network/Time/Thermal | no | — | R |
| 6 | `thermal_status` | Thermal status | System/Network/Time/Thermal | no | — | R |
| 7 | `fps` | Real-time FPS | System/Network/Time/Thermal | **yes** | G-R | R |
| 8 | `frametime` | Frametime | System/Network/Time/Thermal | **yes** | G-R | R |
| 9 | `low1` | 1% low FPS | System/Network/Time/Thermal | **yes** | G-R | R |
| 10 | `gpu` | GPU | System/Network/Time/Thermal | **yes** | — | R |
| 11 | `refresh` | Refresh rate | System/Network/Time/Thermal | no | G-R | R |
| 12 | `time` | Time | System/Network/Time/Thermal | no | L-R | R |
| 13 | `date` | Date | System/Network/Time/Thermal | no | N-L | R |
| 14 | `network` | Network | System/Network/Time/Thermal | no | N-R, L-R | R |
| 15 | `cpu_temp` | CPU temperature | System/Network/Time/Thermal | **yes** | G-R | R |
| 16 | `gpu_temp` | GPU temperature | System/Network/Time/Thermal | **yes** | G-R | R |
| 17 | `skin_temp` | Skin temperature | System/Network/Time/Thermal | **yes** | G-R | R |
| 18 | `hottest_zone` | Hottest thermal zone | System/Network/Time/Thermal | **yes** | — | R |
| 19 | `batt_pct` | Battery % | Battery Live | no | L-R, C-R | R |
| 20 | `batt_temp` | Battery temperature | Battery Live | no | N-R, L-R, C-R | R |
| 21 | `volt_amp` | Voltage-Current (Battery) | Battery Live | no | N-R, C-R | R |
| 22 | `power` | Power (Battery) | Battery Live | no | C-R | R |
| 23 | `protocol` | Charge protocol | Battery Live | no | — | R |
| 24 | `pd_protocol` | PD charge protocol | Battery Live | **yes** | C-R | R |
| 25 | `charger_live` | Charger current (live) | Battery Live | **yes** | C-R | R |
| 26 | `charger_type` | Charger type | Battery Live | no | — | R |
| 27 | `time_full` | Estimated time to full | Battery Live | no | C-R | R |
| 28 | `time_empty` | Estimated time to empty | Battery Live | no | — | R |
| 29 | `charge_speed` | Charging speed | Battery Live | no | — | R |
| 30 | `elapsed_charge` | Elapsed charging time | Battery Live | no | — | R |
| 31 | `drain_rate` | Drain rate | Battery Live | no | — | R |
| 32 | `max_charge_current` | Max battery charge current | Battery Live | no | — | R |
| 33 | `max_charge_voltage` | Max battery charge voltage | Battery Live | no | — | R |
| 34 | `health` | Actual battery health | Battery Statistics | no | — | R |
| 35 | `actual_mah` | Actual battery capacity | Battery Statistics | no | — | R |
| 36 | `design_mah` | Design capacity | Battery Statistics | no | — | R |
| 37 | `wear` | Battery wear | Battery Statistics | no | — | R |
| 38 | `cycles` | Charge cycles | Battery Statistics | no | — | R |
| 39 | `mah_added` | mAh added this charge | Battery Statistics | no | — | R |
| 40 | `mah_used` | mAh used since unplug | Battery Statistics | no | — | R |
| 41 | `lyrics` | Lyrics | Media | no | N-C | **C** |

Precise set (10): `fps, frametime, low1, gpu, cpu_temp, gpu_temp, skin_temp, hottest_zone,
pd_protocol, charger_live` (`Labels.java:29-56`).

Per-label defaults that differ by label (used in §3):

- Visibility default (`LabelVisibility.defaultFor`): Charging-only = `time_full, charge_speed,
  elapsed_charge, mah_added`; Discharging-only = `time_empty, drain_rate, mah_used`;
  Plugged-in = `pd_protocol, charger_live, charger_type, max_charge_current,
  max_charge_voltage`; everything else Always.
- Refresh default (`LabelRefresh.defaultFor`): 1 min = `date, storage_free, health, actual_mah,
  wear, cycles`; 5 min = `design_mah`; everything else Mode interval; `lyrics` not configurable.
- Animation default (`LabelAnimations.defaultFor` + `Store.java:652-657`): `network` inherits the
  legacy traffic-animation keys (default ON, Barrel, speed 50); all other labels OFF, Barrel,
  speed 50, trigger Value-change, auto 10 s, Set (not Random), pool = all 18 effects.
- Colour default: Default mode (white `0xFFFFFFFF`) for every label.

## 2. Storage map (where every control writes)

All in SharedPreferences file `modern_overlay_info` (`Store.java:214`), exported/imported
(label JSON objects at `Store.java:960-963,1072-1078`).

| Data | Key / location | Scope | Default when absent |
|---|---|---|---|
| Modes incl. label lists + all Adjust fields | pref `modes` = JSON array; per mode: `labels` (Right), `leftLabels`, `centerLabels`, `x,y,leftX,leftY,centerX,centerY,spacing,opacity,intervalMs,textSize,letterSpacing,font,draggable,outlineOn,shadowOn,outlineStrength,shadowStrength` (`Store.java:87-103`) | per-mode | `Store.defaults()` + Mode field defaults (`Store.java:16-18,56-62`) |
| Label colour | pref `label_colors` JSON `{id:{mode,color}}` (`Store.java:573-606`) | **global per label, all modes** | mode `default`, colour white |
| Label animation | pref `label_animations` JSON `{id:{on,type,speed,trigger,autoSec,random,pool}}` (`Store.java:640-713`); writing `network` also mirrors legacy `traffic_label_animation/traffic_animation_type/traffic_animation_speed` | **global per label** | see §1 |
| Label visibility | pref `label_visibility` JSON `{id:{condition,threshold}}` (`Store.java:738-773`) | **global per label** | `LabelVisibility.defaultFor(id)` |
| Label refresh | pref `label_refresh` JSON `{id:ms}` (`Store.java:803-828`) | **global per label** | `LabelRefresh.defaultFor(id)` |
| Time format | pref `time_format` (+ `time_format_12h_lower` mirror) (`Store.java:905-919`) | **global** (synced with Settings 24-hour toggle) | `24h` |
| Edit-mode selection, search text, step size, adjust group | in-memory only (`editModeId`, `labelSearch`, `stepSize=5` at :125, `adjustGroup=Right` at :131) | session | edit mode starts as current mode; not persisted |

Instant-apply paths (prompt hard rule 4):

- Per-mode edits (row switch/move/drag, copy/reset labels, every Adjust control):
  mutate the edit-mode object → `saveEdit()` = `store.saveModes()` (pref `modes`, `apply()`)
  + `OverlayService.refreshNow()` + `updatePreview()` (2389-2393). **Caveat:** the real overlay
  only changes visibly if the edited mode is the currently active mode; editing another mode
  updates that mode's preview only. Mode chips on Labels/Adjust change `editModeId` only —
  they never switch the active overlay mode (2644-2647, 2749-2757).
- Global per-label edits: write the JSON pref, then `OverlayService.refreshNow()` +
  `updatePreview()` (`applyLabelColor` 3591-3619, `saveLabelAnim` 4129-4133, visibility
  4014-4016/4045-4047, refresh 4091-4095, time format 3689-3696). Exceptions: the Animation
  auto-seconds and speed sliders write the pref on every progress change but only call
  `refreshNow()` on finger-up (3803-3810, 3920-3928) — no preview update while sliding.
- Typed entries are the only non-instant controls: hex needs "Apply hex" (3550-3555),
  X/Y typing needs "Set" (3080-3087). Everything else applies on tap/drag/keystroke
  (visibility threshold applies per valid keystroke, 4039-4050; invalid text keeps last value).


## 3. Control inventory

Counting method: instantiated interactive views with the 4 default modes and Normal being
edited (5 shown + 36 available). Labels page ≈ **140 controls** + 1 FAB; colour dialog 27;
per-label sheet 71 (77 for `time`); Adjust sheet 37 + mode chips.

### 3.1 Labels page (`buildLabels` 2616-2706, `buildLabelList` 3181-3216, `labelRow` 3272-3379)

Top to bottom: title "Labels"; LIVE PREVIEW card (display only, §5); "Overlay" caption;
mode chips; search; Left/Center/Right group sections; Available section; Copy/Reset row;
floating Adjust button overlaid bottom-right (`buildFab` 1007-1030).

| Control | Key / storage | Default | Scope | Side effect |
|---|---|---|---|---|
| Mode chips (one per mode, equal weight) | in-memory `editModeId` | current mode | session | Rebuilds whole page (`showTab`); search text kept, focus lost, scroll restored from nav state. Does **not** change active overlay mode; selecting Landscape stays portrait |
| Search input "Search 41 labels" + count "41" | in-memory `labelSearch` | empty | session | Per keystroke rebuilds only the list host; input is outside the host so focus/caret survive. Matches display name or id substring only (`matches` 3250-3254) — not category, not value |
| Group headers Left/Center/Right + "n labels · Left X.. Y.." | reads mode fields | — | per-mode | Display only. Header count is the full group size even when search filters rows out |
| Available header + count | `41 − shownCount` | — | per-mode | Display only; count ignores the search filter |
| Row drag handle (shown rows) | mode group list order in `modes` | catalogue/default order | per-mode | Drag-sort within the group only (§4). Available rows show the same handle but it is inert (no listener unless shown, 3377) |
| Row icon (32dp box) | — | by id substring (`labelIcon` 3260-3271) | — | Decorative, not clickable |
| Row name + live value | value from `editorValue` (2480-2497) | — | — | Display only; precise names get " (Shizuku/Root)" suffix; value line shows hidden-reason / "hidden <30KB/s" (network) / precise reason text. Whole row is clickable **only** when dimmed-precise → `shizukuTap()` |
| "To L / To C / To R" pill (shown rows only) | mode group lists | — | per-mode | Cycles group L→C→R→L, appends to end of target list, `saveEdit()` + list rebuild (3311-3330, `Store.moveToGroup` 47-51) |
| "↻" animation button (every row) | opens per-label sheet | accent if animation active | global per label | Opens Animation/Visibility/Refresh sheet (§3.3) |
| Colour dot (every row) | opens colour dialog | resolved label colour | global per label | Opens colour dialog (§3.2) |
| On/off switch (every row) | mode group lists | §1 defaults | per-mode | ON appends to Right (lyrics→Center); OFF removes from whichever group; `saveEdit()` + list rebuild preserving scroll (3356-3367). Disabled only for dimmed-precise-and-off (see §4) |
| "Copy labels from mode" | mode group lists | — | per-mode | Dialog listing other mode names; tap overwrites all 3 lists immediately, no confirm/undo/preview (3155-3168). Duplicate mode names are indistinguishable |
| "Reset labels" | mode group lists | `Store.defaults()` by type | per-mode | Immediate, no confirm/undo (2695-2703). Only the 3 lists — colour/animation/visibility/refresh (global) are **not** reset. **Custom modes: silent no-op** (defaults have no `custom` type, loop matches nothing, page just rebuilds) |
| Floating "Adjust" button (sliders icon + text) | — | Labels tab only | — | Opens Adjust sheet (§3.4); bottom-end, 18dp from right, 76dp from bottom, elevation 8dp; page has 84dp bottom padding so it floats over list content while scrolling |

Structure facts: all 41 rows are always built as real views (shown groups + Available),
no recycling/lazy list; search is the only filter. There are no category sections, no
On/All/Needs-root filters, no collapsing — `Labels.Def.category` is never read by any UI code
(only stored in `Labels.java`). Empty states exist per group ("No labels in Left group ·
use To L / To C / To R on a label") and for Available ("All labels shown" / "No available
labels match") (3208-3209, 3240-3244).

### 3.2 Per-label colour dialog (`showLabelColorDialog` 3454-3590)

Subtitle states scope: "Same colour in every mode · applies live". Sample card shows the
editor value in the resolved colour (static text from open time).

| Control | Key | Default | Scope | Side effect |
|---|---|---|---|---|
| Mode pills Default / Dynamic / Custom | `label_colors[id].mode` | `default` | global per label | Instant; Custom reveals palette/RGB/hex, Dynamic shows note "Dynamic = Android system dynamic colour". Stored custom colour is kept when leaving Custom (`Store.java:602`) |
| Palette swatches ×18 (`LabelColors.PALETTE`, 6 per row, 34×34dp) | `label_colors[id]` mode=custom+color | — | global | Instant apply; no selected-swatch indicator, no content descriptions |
| RGB sliders Red/Green/Blue 0-255 | same | current colour channels | global | Instant per progress change (via `sliderRow`, min height 48dp) |
| Hex input `#RRGGBB` + "Apply hex" | same | current colour hex | global | Only non-instant colour control; invalid → toast "Use #RRGGBB". Accepts `#RGB` too (`LabelColors.parseHex`) |
| Done button | — | — | — | Dismiss only; everything already saved |

Dynamic resolves to a per-label system accent slot (API 31+, fallback accent) and colours are
forced opaque (`LabelColors.resolve`). Row dot + row value colour + preview update in place.

### 3.3 Per-label sheet (`showLabelAnimationDialog` 3625-4128)

Opened by the row "↻" button — the glyph gives no hint it also contains Visibility, Refresh
and (for `time`) Time format. Subtitle: "This label only · every mode · others stay still"
(covers all tabs; no per-tab scope note). Sample card = current value or label name, static.
Tabs: Animation | Visibility | Refresh (segmented pills, all three hosts built up front,
visibility toggled). Dismissing the sheet rebuilds the label list (4114-4116) so the ↻
accent state refreshes. "Done" button dismisses; all edits already saved.

**Time format block (`time` label only, above the tabs, 3662-3701):** 6 radio rows
24h / 24h+sec / 12h AM/PM / 12h AM/PM+sec / 12h am/pm / 12h am/pm+sec with live example.
Key `time_format`, default `24h`, **global** (not stated in the sheet; synced with Settings
24-hour toggle). Instant apply + preview + overlay refresh.

**Animation tab** (key `label_animations[id]`, global per label):

| Control | Field | Default | Side effect |
|---|---|---|---|
| Animation on/off switch | `on` | network ON (legacy keys), others OFF | Instant `saveLabelAnim` |
| Trigger segmented: Auto duration / Value change | `trigger` | `value` | Instant; Auto reveals the seconds block |
| "Animate every" slider 2-120 s + pill readout | `autoSec` | 10 | Pref written per step; overlay refresh on finger-up only. (Stored clamp allows 2-300 s, `LabelAnimations.clampAutoSec` — UI caps at 120) |
| Auto preset chips 3/5/10/30/60 s | `autoSec` | 10 | Instant |
| Choice segmented: Set animation / Random | `random` | Set | Instant |
| Set grid: 19 type chips (18 effects + None), 4 per row | `type` | Barrel | Instant. Types: Barrel, Fade, Slide, Scale, Flip, Bounce, Wave, Pulse, Wiggle, Spin, Swing, Typewriter, Glow, Shimmer, Elastic, Roll Side, Pop, Blur In, None |
| Random pool grid: 18 effect chips, tick = in pool | `pool` | all 18 | Instant; removing the last one is refused with toast "Keep at least 1 animation in the pool" |
| Speed slider 0-100 + ms pill (Slow 1500 ms … Normal 850 ms … Fast 200 ms) | `speed` | 50 | Pref per step; refresh on finger-up |
| "▶ Preview" button | — | — | Animates the sheet sample and asks the real overlay to preview that label (`OverlayService.previewLabelAnimation`); if overlay off, toast "Overlay off — preview shown here". None type previews as Barrel. Note: for `lyrics` the generic label animation does not drive the lyric window (OverlayService excludes lyrics from generic animation), so Preview here is sample-only in effect |

**Visibility tab** (key `label_visibility[id]`, global per label):

| Control | Field | Default | Side effect |
|---|---|---|---|
| 9 condition radio rows: Always / Charging only / Discharging only / Plugged in / Unplugged / Battery below % / Battery above % / Value above threshold / Value below threshold | `condition` | per §1 | Instant; selecting a threshold condition keeps/clamps the threshold (battery 0-100; defaults 20 below / 80 above / 0 value) |
| Threshold numeric input (shown only for the 4 threshold conditions) + unit note | `threshold` | per condition | Applies per valid keystroke; invalid/empty keeps last valid value silently |
| "Now: visible / hidden · reason" line | — | — | Display only, refreshed on condition/threshold change (not on tick); adds network <30KB/s and precise-access notes |

**Refresh tab** (key `label_refresh[id]`, global per label): 8 radio rows
Mode interval / 1s / 2s / 5s / 10s / 30s / 1min / 5min, default option marked "(default)".
Instant apply. For `lyrics` the tab shows only the note "Lyrics follow the music timing and
cannot use a refresh interval." (`LabelRefresh.configurable`).

### 3.4 Adjust sheet (`showAdjustSheet` 1036-1104 + `buildAdjust` 2738-2935)

Bottom dialog, 88% of screen height, title "Adjust sheet", subtitle "Each mode keeps its own
settings. Switch the mode chips to edit that mode only.", ✕ close button top-right,
pinned white-background PREVIEW under the header (outside the scrolling controls, §5),
then scrolling POSITION / TEXT / STYLE sections, copy row, "Saved to: <mode> only",
Reset + Done. Every control edits **only the selected edit-mode** and applies instantly
via `saveEdit()`.

| Control | Mode field(s) | Default (fresh mode) | Range in UI (load clamp) | Notes |
|---|---|---|---|---|
| Mode chips (horizontal scroll) | `editModeId` | current mode | — | Switches edited mode, rebuilds sheet panel; leaving Landscape exits landscape-fullscreen, entering Landscape chip does **not** enter it (2749-2757) |
| "Editing <mode> only" banner | — | — | — | Display only (dark amber) |
| Group selector Left/Center/Right group | in-memory `adjustGroup` | Right | — | Rebuilds panel; chooses which X/Y the D-pad/steppers edit. Not persisted; survives sheet reopen within the activity |
| D-pad ↑←→↓ (52×52dp buttons, 26dp icons, centre dot) | group X/Y | L 8/4, C 0/4, R 1070/4 (Landscape R 2420/4) | X clamped 0..screen width, Y ≥0 no max | Tap = 1 step, hold = repeat after 380 ms then every 90 ms, haptic tick (3093-3122). Center X=0 means screen centre; first horizontal move materialises centre px (3014-3016) |
| X stepper − / value / + (48×48dp buttons) | group X | as above | as above | Hold-repeat (400 ms delay, 80 ms repeat, `UiFactory.attachHoldRepeat`). Value tap → typed-entry dialog ("Set"/"Cancel", integer ≥0) |
| Y stepper − / value / + | group Y | 4 | ≥0 | Same as X. Label is just "Y" (X label names the group, Y does not) |
| Step size segmented 1 / 5 / 10 | in-memory `stepSize` | 5 | — | Not persisted; restyles pills in place, no rebuild |
| Position hint text | — | — | — | Display only: left edge stays / centre stays / right edge stays + "tap value to type" (centre hint omits the tap-to-type part) |
| "Draggable overlay (<mode>)" switch + subtext | `draggable` | true | — | Per-mode (this is the control prompt P8 says also sits in Settings — in this build the Adjust sheet copy is per-mode; Settings side is Part C's scope) |
| Text size slider | `textSize` | 10 | 6-20 step 0.1 (load 5-28) | Instant per step |
| Label spacing slider | `spacing` | 8 | 0-32 step 1 (load 0-64) | 0 = one-space gap |
| Letter spacing slider (shown ×100) | `letterSpacing` | 0.02 | 0-0.20 step 0.01 (load −0.1..0.5) | Negative letter spacing unreachable in UI |
| Font chips ×6: Mono, Default, Condensed, Rounded, Serif, Bold (wrap row) | `font` | Default | — | Tap rebuilds whole Adjust panel. Unknown imported font = no chip selected |
| Opacity slider | `opacity` | 100 | 20-100 (load 5-100) | Window alpha only |
| Update interval (s) slider | `intervalMs` | N/L 2000, C 5000, G 1000 | 0.5-5 s step 0.5 (load 500-60000 ms) | Per-mode tick interval |
| Outline strength: switch + slider 0-100% | `outlineOn/outlineStrength` | on / 70 | — | Slider applies even while switch off (strength stored) |
| Shadow strength: switch + slider 0-100% | `shadowOn/shadowStrength` | on / 70 | — | Same |
| "Copy style from mode" | all style fields via `copyStyleFrom` (`Store.java:64-77`: positions, spacing, opacity, interval, textSize, letterSpacing, font, draggable, outline/shadow) | — | — | Mode-name dialog; immediate overwrite, no confirm/undo; rebuilds panel |
| "Copy labels from mode" | 3 label lists | — | — | Same dialog as Labels page; sheet stays open, list behind rebuilds on dismiss |
| "Reset" | `resetModeStyle` (2937-2946) | hard-coded: R x=1070 (Landscape 2420) y=4, L 8/4, C 0/4, textSize 10, spacing 8, letterSpacing 0.02, opacity 100, font Default, draggable true, outline/shadow on 70/70, interval by type (G 1000, C 5000, else 2000) | — | Immediate, no confirm/undo. Resets style only, not labels. Note: a custom mode copied from Gaming resets interval to 2000, not its source |
| "Done" pill / ✕ / outside tap / Back | — | — | — | Dismiss; on dismiss the underlying tab page rebuilds (`showTab(tab,false)`, 1088-1092) and landscape-fullscreen exits if active |

Panel rebuilds: mode chip, group selector, font chip, copy-style and Reset all call
`rebuildAdjust(panel)` which replaces the whole controls panel (2984-2995); sheet scroll
position is not explicitly saved/restored. Sliders/steppers/D-pad/switches update in place.


## 4. Restrictions and behaviours checked

**Lyrics group restriction: there is none.** Lyrics defaults to Center (Normal default +
pre-v1.7.1 migration, `Store.java:142-145,250`) and switching it on from Available adds it to
Center (3363), but the To L/C/R pill can then move it to Left or Right like any label, and
copy/reset/import can place it anywhere. The only lyrics-specific editor restriction is the
Refresh tab (not configurable). If Phase 1 wants "lyrics stays Center", that would be a new
restriction, not a preserved one — owner decision needed.

**Precise labels without root/Shizuku** (`preciseGranted()` = root usable OR Shizuku
enabled+granted, `Store.java:900-902`):

- Row dimmed to alpha 0.45, name suffixed " (Shizuku/Root)", value line replaced by reason
  text ("Requires Shizuku/Root" or "Shizuku off · Root not granted") — never a fake value
  (2482-2486). With access but no reading yet: "Reading… (<source>)".
- Switch disabled if the label is off (cannot turn on); **enabled if already on** so it can
  always be turned off (3359, live-updated 2530-2531).
- Everything else on a dimmed row still works: move pill, drag-sort, colour dialog and
  animation sheet all remain tappable; tapping the row body (not a child control) runs
  `shizukuTap()` — turns Shizuku master back on if off, requests permission, or offers to
  open Shizuku (6932+). There is no explicit "Access setup" button in the row.
- Selections are kept while access is missing; overlay/preview hide the label
  (segments come from `Metrics.segments`, which applies precise/visibility/network rules).

**Drag-sort** (`attachDragSort` 3380-3449, `LabelOrder.reorder`): shown rows only, drag by the
18dp handle; row follows finger, siblings shift by one row height, reorder commits on
release, then list rebuilds (posted, crash-safe against mid-drag rebuilds). Within-group
only — cannot drag between groups or from Available. Works while search-filtered: hidden
labels keep their slots, visible ones reorder among visible slots. No long-press alternative,
no TalkBack reorder action, handle has no content description and is not focusable.
Available rows render an identical handle that does nothing.

**Copy-from-mode**: both copies (labels, style) are one-tap overwrite from a mode-name list,
no confirm, no undo, no diff/preview. Copy labels does not copy style or any global
per-label settings; copy style does not copy labels.

**Landscape adjust flow**:

- Entry: only by tapping Adjust (Labels FAB, Modes Adjust/Position, mode-menu Adjust →
  `openAdjustForMode` 1032-1035) **while the edit mode is the Landscape type**
  (`showAdjustSheet` 1037-1038 → `enterLandscapeAdjust` 470-481): remembers current mode
  (also persisted `landscape_adjust_prev` for process-death restore, 234-240), temporarily
  switches the active overlay mode to Landscape, forces sensor-landscape + immersive.
  Selecting the Landscape chip/row alone never enters it.
- Inside: switching the sheet's mode chip to a non-Landscape mode exits fullscreen
  (portrait restored, previous active mode restored) but keeps the sheet open; switching
  back to the Landscape chip does **not** re-enter fullscreen (2752-2755).
- Exit paths all restore portrait + previous mode: sheet dismiss (✕/Done/outside/Back via
  dialog), chip switch away, tab switch (962), Back press (458-460), activity destroy
  (637). Process death mid-adjust restores the pre-adjust mode on next launch.
- The sheet itself is 88% height even in landscape fullscreen; preview stays pinned at its
  top, so the real overlay position is visible only in the remaining ~12% strip + through
  the dialog's transparent areas — worth checking on device in Phase 1.

## 5. Live preview and rebuild behaviour

Two previews share `previewRow()` (2454-2477) and the same three `OutlineTextView`s
(Left weight 1, Center 1.4, Right 1; single-line, ellipsized):

- **Labels page preview is not pinned.** It is the first card inside the page ScrollView
  (2619-2633, comment says "sticky visual" but nothing sticks) — it scrolls away with the
  list, so while editing rows far down (Available section) there is no preview on screen.
  Dark panel background; no dark/light toggle.
- **Adjust sheet preview is pinned** above the scrolling controls (1058-1071), white
  background with "white bg · outlined text" caption. This is the only pinned preview.
- Content: edit-mode segments from `Metrics.segments` split by group, joined with the mode's
  spacing separator, per-label colours as spans (2394-2436). Visibility conditions, precise
  gating and the network <30KB/s rule apply, so hidden labels are absent; all-hidden shows
  "(no visible labels)" in the Right slot. Style applied: text size clamped to 9-18sp
  (mode textSize+3 — preview is **not** true size), font, letter spacing, opacity as view
  alpha, outline/shadow. Position X/Y are **not** reflected in the preview (only as text in
  group headers; `xyText` is read in two places but never assigned a view — dead code).
- Update cadence: foreground 2 s refresher (276-288) → on Labels tab `updateLabelsLive()`
  (preview + row values in place); `Precise.onUpdate` callback also calls it; config change
  calls it after 250 ms (441-455). No updates in background (refresher removed on pause).
  Text/colour changes are key-deduped (`lastPreviewKey`), but style properties and
  `invalidate()` are reapplied on every `updatePreview()` call regardless (2437-2452).
- **No page rebuild on tick.** Row value text, row alpha and switch-enabled update in place;
  scroll, search text/focus and switch state untouched (2499-2532). Precise editor rows
  trigger one coalesced `Precise.ensure(...)` fetch, not per-label fetches (2505-2514).
- Rebuilds that do happen: list-only rebuild (scroll preserved) on switch/move/drag/search
  keystroke/animation-sheet dismiss; full page rebuild on Labels mode-chip tap, copy/reset
  labels, Adjust-sheet dismiss, tab switch. Search focus survives list rebuilds but not
  full page rebuilds. Colour/visibility/refresh edits update row dot/value/preview in place
  without rebuilding the list.

## 6. Verdicts on prompt problems P1-P7

### P1 — Crowded label rows: **CONFIRMED**

`labelRow` (3272-3379) packs, left→right: drag handle 18×38dp, icon box 32×32dp (+9dp
margins), name/value texts (weight 1), To L/C/R pill 48×48dp (shown rows), ↻ button
34×48dp, colour dot box 30×48dp (16dp dot), switch 48×48dp (44×26 visual). Row padding
4/6/8/6dp; minimum row height 60dp. Fixed non-text width = **232dp** (shown) / 184dp
(available); with page padding 14dp×2 and card padding 8dp×2 the name/value column gets
`screenWidthDp − 276` (shown) — e.g. ≈84dp on a 360dp-wide screen, ≈136dp at 412dp.
Name wraps to 2 lines then ellipsizes (14sp, precise rows add " (Shizuku/Root)"); value is
single-line ellipsized (12.5sp), so hidden-reason text is usually cut off.

Touch targets under 48dp: drag handle 18×38 (no expansion, no description), ↻ 34 wide and
colour dot 30 wide — the last two get invisible 48×48 expanded targets via
`UiFactory.expandTouch` (3372-3374). **The expansions overlap:** ↻ expands ±7dp and the dot
±9dp, and they sit adjacent, so a ~16dp-wide strip belongs to both; the composite
`TouchExpander` tests targets in registration order (↻ first, `UiFactory.java` TouchExpander),
so taps in the overlap strip near the dot open the animation sheet instead of colour.
The dot's expansion also extends under the switch, but the switch is a real child and wins
its own area. Move pill is a true 48×48 layout box with a compact inset visual
(`compactBg` insets 3/9dp); switch is a true 48×48. Icon box is decorative.

### P2 — "To L/C/R" cycle button: **CONFIRMED**

Pill shows only the destination ("To C" when in Left, etc., 3314-3318); current group is
knowable only from the section header the row sits under. Cycle order L→C→R→L means
Right→Left takes two taps through Center, each tap rebuilding the list and moving the row
to the **end** of the target group (original position lost, no undo). TalkBack description
is "Move <name> to next group" — it does not name the destination (3320-3321). Available
(off) rows have no group control at all: turning on always lands Right (lyrics Center),
then cycling is needed to reach Left.

### P3 — Split per-label settings: **CONFIRMED** (worse than stated)

Per-label settings live in **three** places: (1) row controls — on/off switch, group cycle,
drag order; (2) colour dialog via dot; (3) ↻ sheet with Animation/Visibility/Refresh tabs
**plus** a Time-format block for `time` above the tabs. Nothing in the row or dialogs links
to the others; the ↻ glyph does not suggest Visibility/Refresh/Time-format. Scope is also
mixed without a map: switch/group/order are per-mode, colour/animation/visibility/refresh/
time-format are global — stated in dialog subtitles ("Same colour in every mode",
"This label only · every mode") but not on the row, and the Refresh/Visibility tabs rely on
the sheet subtitle. There is no on/off switch or group selector inside either dialog.

### P4 — 41 labels, no categories/filters: **CONFIRMED, with search present**

No category sections, no collapsing, no On/All/Needs-root filters; `category` data exists
but is unused by UI. What does exist: Left/Center/Right/Available sections with counts and a
search box (name/id substring). All 41 rows render at once (Normal defaults: 5 shown +
36 Available in catalogue order, so Available mixes System/Battery/Media with only the icon
and name to tell them apart). Header counts don't reflect search filtering.

### P5 — Mode chips squeezed: **CONFIRMED on Labels; not in Adjust sheet**

Labels chips share one row at equal weight (`lpW(1)` each, 7dp gaps, 4dp horizontal padding,
12sp text, 2640-2656): 4 default modes ≈77dp each at 360dp width; every custom mode shrinks
all chips further, names wrap to 2 lines/ellipsize (`buttonText` maxLines 2). No scrolling,
no selected-chip scroll-into-view (nothing to scroll). The Adjust sheet already does it
right: horizontal scroll, wrap-content chips with 14dp padding (2743-2765).

### P6 — Reset labels no confirm/undo: **CONFIRMED** (+ two surprises)

One tap immediately overwrites the edit mode's three lists and rebuilds the page
(2695-2703). No confirmation, no undo, no toast. Surprises: (a) for a **custom mode it is a
silent no-op**; (b) it resets only label selection/order/group — global colour/animation/
visibility/refresh survive, which the label "Reset labels" does not explain. Same pattern
elsewhere in scope: Adjust "Reset" (style), "Copy labels from mode" and "Copy style from
mode" are also immediate overwrites with no confirm/undo.

### P7 — Adjust sheet via floating button, unclear name: **CONFIRMED, partially mitigated**

On Labels, Adjust is reachable only via the floating bottom-right "Adjust" pill
(sliders icon, content description "Adjust labels"); it floats over the scrolling list.
The sheet title is "Adjust sheet" — neither name mentions position/text/style. Mitigations
already present: Modes page has per-mode "Adjust ›" buttons and a mode menu entry (outside
this part's scope), the sheet subtitle explains per-mode editing, and sections inside are
labelled POSITION/TEXT/STYLE with an "Editing <mode> only" banner. But from the Labels tab
itself, discoverability rests entirely on the FAB.

## 7. Surprises / notes for Phase 1

1. **Reset labels on a custom mode does nothing** (no `custom` entry in `Store.defaults()`),
   with no feedback. Phase 1 reset/undo design must define custom-mode behaviour.
2. **Lyrics has no group restriction** in code (Center is only the default landing group).
   The prompt's "keep any restriction the code has for lyrics" = keep none, unless the owner
   adds one.
3. **Editing ≠ active mode:** Labels/Adjust edits apply instantly to storage + preview, but
   the real overlay only reflects them when the edited mode is active. Any "applies to the
   real overlay instantly" acceptance test must state which mode is being edited.
4. **Labels preview scrolls away** (not pinned); only the Adjust preview is pinned, and it
   is white-background only, clamped text size, no X/Y position. `xyText` is dead code.
5. **Expanded touch targets overlap** between ↻ and colour dot (~16dp strip, ↻ wins);
   drag handle is 18×38dp with no accessibility description or alternative reorder.
6. **Dimmed precise rows are mostly still editable** (move/drag/colour/animation); only
   turning ON is blocked. Row-body tap triggers the Shizuku flow instead of an explicit
   button.
7. **Available rows show an inert drag handle**, and group/Available header counts ignore
   search filtering.
8. **UI ranges are narrower than storage clamps** (textSize, spacing, letterSpacing incl.
   negative, opacity, interval, autoSec 120 vs 300): imported values outside UI range will
   display clamped by sliders and be overwritten on first touch. Phase 1 must keep or
   consciously widen these.
9. **Animation sheet Preview for lyrics** animates only the sample; generic label animation
   does not drive the lyric overlay window.
10. **Copy dialogs identify modes by name only** (duplicates ambiguous) and overwrite
    immediately; copy-labels from inside Adjust leaves the sheet open over a stale list
    until dismiss.
11. **Adjust panel rebuilds** on mode/group/font/copy/reset without saving sheet scroll
    position; the Y stepper label doesn't name the group (X does).
12. Category names in code (`System / Network / Time / Thermal`) differ from the prompt's
    target category names — Phase 1 wireframes should use code names or flag the rename.
