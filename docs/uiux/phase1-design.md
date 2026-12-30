# Phase 1 design — ModernOverlayInfo New UI (UI/UX redesign)

Status: **design only, awaiting owner approval to build** (prompt §6 gate).
Design images: `images/home.webp`, `images/overlay-labels.webp`,
`images/position-and-label-sheet.webp`, `images/modes-and-settings.webp`.
Example values in images are examples, never real readings.

## 0. Rules carried into every screen

- Tabs: **Home · Overlay · Modes · Settings** ("Labels" → "Overlay"; saved
  nav value `labels` migrates to Overlay). Sub-pages keep working: Charger
  Data Check, Lyrics Providers, Broadcast Feed, Debug, What's new.
- Solid black status bar, content below it, tab bar above gesture area.
  Landscape fullscreen adjust only from Position & style for Landscape mode;
  every exit restores portrait + previous mode.
- Every adjustment applies instantly; no Apply/Save (hex colour and typed
  X/Y keep their explicit confirm, as today).
- OFF = zero work. New screens/animations add no background work; motion
  150–220ms, foreground only, honours system animation scale.
- Live values update text in place; never rebuild a page on a timer;
  scroll, search text and focus survive live updates and return navigation.
- Precise labels: hidden on overlay, disabled with reason in editor when no
  root/Shizuku; never placeholder values. Battery-side ≠ charger-side;
  live ≠ max/contract.
- No anchor option, no overlay master switch in Settings, no Today graph.
  Home is battery-only (D1). App version opens What's new; no separate row.
- Touch targets ≥48×48dp, no overlapping expanded areas. Text ≥12sp,
  titles 20sp, section heads 16sp, body 14sp. Contrast ≥4.5:1; state never
  by colour alone. Works at font scale 1.0 / 1.3 / 2.0 (rows wrap/grow,
  no single-line clipping of control labels). Every control has a TalkBack
  name; drag handles announce label + position + group.
- Tokens once in Theme: spacing 4/8/12/16/24dp; radius 12 rows / 20 cards /
  28 sheets; plum palette as today (#17111F bg, #2A2138 panel, peach
  charging accent, mint/lavender discharging accents). Strings of touched
  screens move to `res/values/strings.xml`, wording unchanged.
- One reusable component each: card, section head, setting row, switch row,
  stepper, segmented control, bottom sheet, confirm dialog, empty state.
- Scope is always labelled: per-mode controls say "Editing <mode> only";
  global per-label controls say "Applies to all modes".

### Image details that must NOT be built as drawn

- Home: bell icon top-right (invented — omit); hero V/A/temp row duplicates
  Now (omit, hero stays %/state/one key line); "USB-C · Wired" charger line
  (never static text — show the real charger line or omit when unknown);
  Today Avg rows must show mA + W + Wh as today, not W only.
- Overlay: preview/row values are examples; Network row shows the real
  label value format, not "Wi-Fi 5 GHz"; Lyrics row shows current lyric
  state or "No lyric", not a song title.
- Position: preview is the status-bar strip with all groups, not one big
  label; font row lists the existing font choices, not "Inter".
- Modes/Settings: label counts are examples; Root row has no
  "Magisk / kernel su" subtitle; App version row subtitle is the version
  only, no "Traffic Overlay".

## 1. Home

```
[black status bar]
(Overlay ON pill, top-left)        ModernOverlayInfo New UI
                                   REDMAGIC 10 Air · Root mode ON/OFF
[Finish setup (n) card — only while a required permission is missing, D4]
[Hero card: 82% · Charging · 24.5W · Full 38 min]        (example)
[Overlay ON · Normal mode                    switch]
Now        Voltage-Current / Power / Temperature / Charger line
Today      Charged / Used / Net (mAh+Wh)
           Avg charge / Avg discharge (mA+W+Wh) / Peak charge / Peak discharge
Health     Health % / Actual·Design mAh / Wear / Cycles
Sessions   current session first; History collapsed (expands in place)
[Charger Data Check ›]            (no data on the row)
[Home | Overlay | Modes | Settings]
```

- Hero: large %, state, ONE key line (watts, then ETA). Gentle slow
  animation as today; peach charging / lavender-mint discharging.
- Detail data from today's Detail card folds into Now + hero key line;
  nothing is dropped (see old→new table). IN/OUT duplicate cards go away;
  their today In/Out totals are the Today rows.
- Unknown values are omitted or say why ("Measuring", "Not reported");
  never `--` placeholders for precise values.
- States: charging / discharging / fully charged / bypass / unknown-ETA;
  setup card lists each missing permission with its action and disappears
  when complete; empty Sessions shows "No sessions yet" empty state.
- Live tick updates text in place only (fixes Detail rebuild-per-tick and
  stale session row); plug flip changes accent without full rebuild.

## 2. Overlay tab

```
[black status bar]  Overlay                              [overflow ⋮]
[Pinned live preview: black strip L · C · R text]  [Dark|Light]
[Normal][Landscape][Charging][Gaming][Custom 1 ›]   (scrolling chips)
[ Labels | Position & style ]
```

Overflow menu: Copy labels from mode…, Reset labels… (confirm + Undo),
Copy style from mode… / Reset this mode… (in Position segment context).

### 2.1 Labels segment

```
[Search labels]
[On] [All] [Needs root/Shizuku]
Left    ⠿ Network        ↓… ↑…            [switch]
        ⠿ Temperature    34.2°C           [switch]
Center  ⠿ Lyrics         (state)          [switch]
Right   ⠿ Date / Time                     [switch]
        ⠿ FPS · Needs root or Shizuku  [Access] [switch off, disabled]
[Lyrics card: status + master switch ›]
[Broadcast Feed card: status + master switch ›]
```

- Row = drag handle · name + live value (or "hidden · reason") · switch.
  Nothing else. Tap row → label sheet. Drag reorders within group; moving
  to another group is in the sheet (segmented), not a cycle button.
- `On`: Left/Center/Right sections in overlay order. `All`: collapsible
  categories (System, Battery Live, Battery Statistics, Media) with
  "x on" counts. `Needs root/Shizuku`: the 10 precise labels with access
  state. Search filters all three; empty result = empty state with
  "No labels match '<text>'" and Clear search.
- Disabled precise row: one line reason + Access button (opens Settings
  Access); a selected precise label can still be turned off/reordered.
- Preview pinned; on short/landscape screens it collapses to one strip so
  controls are never covered. Dark/Light preview background toggle is
  preview-only, writes no overlay setting.
- Editing a non-active mode: banner "Editing <mode> — overlay shows
  <active mode>" so instant-apply expectations stay honest.

### 2.2 Label sheet (one per label)

```
[sheet] Network · ↓… ↑… (live)        [switch] [✕]
Group        [Left | Center | Right]        (per mode)
Colour       Default/Dynamic/Custom + swatches + hex   (all modes)
Show when    Always/Charging/Discharging/Plugged/Unplugged/
             Battery % / Value threshold (+ Network rule note) (all modes)
Animation    on/off, trigger, set/random pool, speed, Preview (all modes)
Update rate  Mode interval/1s/2s/5s/10s/30s/1min/5min      (all modes)
Time format  (time label only, synced with Settings 24-hour)
```

Sections collapsible; same options/defaults as today; changes instant;
close button and swipe-down dismiss; sheet content scrolls, header pinned.
Lyrics label: same sheet (no group restriction in code); lyric-specific
settings stay in Lyrics Providers.

### 2.3 Position & style segment

```
Editing <mode> only
Group [Left | Center | Right]
[direction pad, hold-to-repeat]   X [- 24 +]  Y [- 8 +]  (typed entry)
Drag on screen                                   [switch]
Text         size / spacing / letter spacing / font / opacity /
             update interval steppers
Readability  outline on/off + strength, shadow on/off + strength
[Copy style from mode…] [Reset this mode…]  (confirm + Undo)
```

All fields per-mode, instant on the real overlay (active mode) and preview.
Draggable moves here from Settings (fixes P8 mode mismatch). Landscape
mode: entering adjust goes fullscreen landscape as today; close/Back/mode
switch all restore portrait + previous mode.

## 3. Modes

```
Modes
[Auto switching switch · "Normal is active: no trigger matched" /
 "Manual override until 15:30" — why-active line]
[Normal card: trigger plain words · N labels · Active badge · ⋮]
[Landscape / Charging / Gaming / Custom cards…]
[+ Add mode]
```

- Tap card selects (manual override semantics unchanged). Card menu:
  Edit overlay (→ Overlay tab, that mode), Rename, Duplicate,
  Change trigger (custom), Delete (custom only, confirm + Undo).
- Trigger in plain words ("When plugged in", "When a game app is open",
  "Battery below 20%", "Manual only"); trigger dialog validates input
  (percent numeric, package non-empty) with inline error, no silent ignore.
- Hero style tiles move to Overlay → Position & style (same per-mode
  fields, one place); Modes keeps name/trigger/count/active only.
- Auto/Manual segmented is replaced by the Auto switching switch + why line
  (same `auto_mode` key, same override clearing behaviour).

## 4. Settings

Sections in order, grouped cards, one row = status + one action:

1. **Access & permissions** — Root (switch + grant state, one row, not 3),
   Shizuku (switch + state), Precise reading test, Overlay permission,
   Usage access, Notifications, Battery unrestricted, Notification access
   (lyrics), Location + Calendar (Broadcast). Each shows status; missing
   ones are the Finish-setup list.
2. **Behaviour** — Start on boot, Charging notification, Combine traffic,
   Time format 24-hour, Burn-in protection, Game apps.
3. **Alerts** — 80% and Fully-charged cards (master + Notify/Sound/Vibrate/
   Flash chips), Alert sound + preview. Same keys/defaults.
4. **Quick Settings tiles** — Add Overlay / Lyrics / Broadcast tile rows
   together. Dead `qs_tile` switch removed (key kept in schema, D5).
5. **Lyrics** — master switch + Providers entry. **Broadcast Feed** —
   master switch + entry. (Masters also on Overlay tab cards; all synced.)
6. **Battery & data** — Design capacity, Export, Import, App memory,
   Debug entry.
7. **About** — App version (opens What's new). **Reset all settings** last,
   visually separated, confirm dialog offers Export first, no undo claimed.

## 5. Sub-pages (restyle only, same controls/keys)

- **Charger Data Check:** live charger line + passive protocol list;
  "Not reported" states; no data anywhere else. Root-off state explains
  and links to Access.
- **Lyrics Providers:** master state, provider list (drag priority,
  enable, Test, key), cache auto-delete, animation pickers, manual search,
  diagnostics. Unusable providers marked honestly (D5).
- **Broadcast Feed:** master, sections (news keywords, calendar, holidays,
  count days, weather + provider/keys, offline icon), animation, timing,
  per-mode show/hide, location row (moved from Home, D1), refresh rows.
- **Debug:** pause/resume, per-function health + CPU, resources,
  background/foreground split, export .md, clear. Scroll never yanked.
- **What's new:** version entries, newest first (new-app changelog).
- Dialogs (colour, animation pool, sound, font, trigger, rename, capacity,
  game apps, keywords, count day, keys, language): same options/defaults,
  ≥48dp rows, current choice marked, validation errors inline.

## 6. Old → new control table (nothing missing)

Inventory IDs refer to Phase 0 detail files. "Same key" = preference key,
default and import/export format unchanged.

| Old location (Phase 0) | New location | Change |
|---|---|---|
| Nav tabs home/modes/labels/settings | Home/Overlay/Modes/Settings | `labels` nav value migrates to Overlay |
| Home header model/subtitle (H1) | Home header | same text rules |
| Home overlay toggle top-right (H2) | Home top-left pill + Overlay row card | same `overlay_on`, syncs QS/Modes |
| Home mode chip (H3) | Home overlay row "· <mode>" + Modes why-line | tap → Modes |
| Home location row (H4) | Broadcast Feed page + Overlay Broadcast card status | D1; same permission flow |
| Home setup banner (H5) | Finish setup (n) card | D4; all missing permissions |
| Home hero (H6) | Hero card | one key line; stats move to Now |
| Home IN/OUT cards (H7) | Today rows | duplicates removed, totals kept |
| Home Detail rows (H8) | Now section + hero key line | all 11/9 values kept, in-place updates |
| Charger Data Check row (H9) | Home last row | same sub-page |
| Today rows (H10) | Today section | text only, mAh+Wh, Avg mA+W+Wh |
| Health (H11) | Health section | % shown once |
| Sessions + dead See all (H12) | Sessions, History expands in place | dead affordance becomes real |
| Modes back circle (M1) | removed | tab; system Back exits as other tabs |
| Modes hero + style tiles (M4–M11) | Modes card + Overlay Position & style | same per-mode fields/keys |
| Modes overlay toggle (M5) | Modes card row / Home | same `overlay_on` |
| Auto/Manual segmented (M12) | Auto switching switch + why-line | same `auto_mode` |
| Mode cards/menu/add (M13–M15) | Mode cards + menu + Add mode | Delete confirm+Undo; trigger validation |
| Settings ACCESS ×3 root (A2 #1–4) | Access & permissions, one Root row | same keys/flows |
| Permissions rows (#5–8) | Access & permissions | + notification access, location/calendar |
| QS tile switch (#9, dead) | removed | schema key kept (P9/D5) |
| Add tile rows (#10–11 + Broadcast page) | Quick Settings tiles section | all three together |
| Start on boot / charging notif / combine / auto / time format (#12,14,15,16,17) | Behaviour (+ Auto also Modes) | same keys |
| Draggable (#13) | Overlay Position & style | edits edit-mode, labelled |
| Lyrics/Broadcast masters+entries (#18–21) | Settings sections + Overlay cards | synced both ways, zero-work OFF |
| Alerts (#22–33) | Settings Alerts section | same keys/defaults/chips |
| Export/Import/memory/burn-in/capacity/game apps/Debug (#34–39) | Battery & data / Behaviour | burn-in+game apps → Behaviour |
| App version / Reset (#40–41) | About / Reset last | Reset offers Export first |
| Labels page rows/search/chips/FAB (Part B §3.1) | Overlay Labels segment + overflow | row = handle/name+value/switch only |
| To L/C/R cycle, colour dot, ↻ button | Label sheet Group/Colour/sections | segmented group, no cycle |
| Colour dialog (§3.2) | Label sheet Colour section | same options/defaults, all-modes label |
| Animation/Visibility/Refresh sheet (§3.3) | Label sheet sections | same options/defaults |
| Adjust sheet (§3.4) | Position & style segment | same per-mode fields, instant |
| Copy labels/style, Reset labels | Overlay overflow menu | confirm + Undo; custom-mode reset works or says why not |
| Charger/Lyrics/Broadcast/Debug/What's new controls (Part C, 124) | Same sub-pages, restyled | same keys/defaults; D3/D5 notes |
| QS tiles, notification Prev/Next, lyric notification | unchanged surfaces | labels gain "· New UI" already shipped |

## 7. Build plan after approval (prompt §6–§8, owner override)

- Phase 2: split MainActivity into screen classes (Home/Overlay/Modes/
  Settings/LabelSheet/shared components), behaviour unchanged; move the
  65 MainActivity source-text assertions with the code, list each.
- Phase 3: one screen per commit — Settings, Modes, Overlay, Home.
- Phase 4: tests before/after (baseline 1328), build, report what is not
  device-verified. Version for the redesign delivery: next beta after
  1.0.0-beta (owner confirms number at build gate); APK name still ends
  `-new-ui`; same signing keystore; What's new entry added.
- Acceptance: prompt §7 with owner-override changes (side-by-side install
  with original app, fresh data, optional settings import incl. legacy
  export; no upgrade-from-1.10.25 test).
