# OWNER OVERRIDE (2026-12-30) -- read first, this supersedes conflicts below

This is a **separate new app**, not an update to the original ModernOverlayInfo.

- Repository: https://github.com/zayyarning91-dev/ModernOverlayInfo-new-ui
  (the original repo https://github.com/zayyarning91-dev/ModernOverlayInfo stays untouched)
- App name: **ModernOverlayInfo New UI**
- Package: `com.modern.overlayinfo.newui` -- installs beside the original app
- Versioning restarts from the beginning: **v1.0.0-beta, versionCode 1**
- APK name ends with `-new-ui`: `ModernOverlayInfo-v1.0.0-beta-new-ui.apk`
- Fresh settings/data by default. Settings exported from the original app can
  still be imported by hand (import accepts the legacy app name), but no
  upgrade/migration from the original app's data is required or expected.
  This supersedes rule 2's "existing users' data must survive the update",
  acceptance test 2 (upgrade from 1.10.25), and section 8's
  `1.11.0-beta` / versionCode 98 delivery version below.
- Base code is the original app at v1.10.25-stable with only the new-app
  identity changed (package, label, version, APK name). The UI/UX redesign
  itself has NOT been done yet; Phase 0/1 gates below still apply.

---

# TASK: UI/UX redesign of ModernOverlayInfo, with no change to core behaviour

You are a senior Android engineer and product designer. Improve the in-app UI/UX of
ModernOverlayInfo. The overlay engine, measurements and data rules must behave exactly
as they do now.

Repository: https://github.com/zayyarning91-dev/ModernOverlayInfo-new-ui
If you cannot read the source files, STOP and ask for the ZIP. Never work from the README alone.

## 0. Project facts
- Pure Java Android Views built in code. No XML screens, no Gradle, no AndroidX, no Kotlin,
  no Compose. Keep it that way. Add no dependencies.
- minSdk 26, targetSdk 35, package `com.modern.overlayinfo.newui`.
- Device: REDMAGIC 10 Air (NX779J), Android 16, rooted; Shizuku optional.
- Base version 1.0.0-beta, versionCode 1 (code base: original app v1.10.25-stable). Build `./build.sh`, tests `tests/run.sh`.
- UI code: `MainActivity.java` (about 7,200 lines), `Theme.java`, `UiFactory.java`.
- Read before designing: `ModernOverlayInfo-FROM-SCRATCH-HANDOFF.md`, those three files,
  `Labels.java`, `Store.java`, `SettingsSchema.java`, `NavState.java`, `Changelog.java`,
  `tests/DebugTests.java`.
- The handoff is older (v1.7.0) than the code. It says 40 labels; the code has 41 (lyrics
  added) and Left/Center/Right groups. Where they differ, the code wins. Report each
  difference. The handoff's owner rules still apply.

## 1. Hard rules (breaking one means the work is rejected)
1. Do not change behaviour in: `OverlayService`, `Precise`, `RootHelper`, `ShellService`,
   `Sessions`, `Battery`, `Metrics`, `Broadcast` fetching, `Lyrics` fetching. If a UI change
   needs an edit there, describe it and ask first.
2. Keep every setting, its preference key, default and import/export format. Existing users'
   modes, positions, colours and history must survive the update untouched.
3. All 41 label IDs stay.
4. Every adjustment applies to the real overlay instantly. No Apply or Save step for
   adjustments.
5. Never show a fake, estimated or placeholder precise value. Root/Shizuku labels are hidden
   on the overlay and disabled with a reason in the editor when access is missing.
6. Battery-side values are never presented as charger-side; max or contract never as live.
7. OFF means zero work. A new screen or animation must add no background work.
8. Live updates change text in place. Never rebuild a page on a timer or data callback;
   preserve scroll, search text and focus.
9. No anchor option, no overlay master switch in Settings, no Today graph.
10. No new permissions, network calls or analytics.
11. Home shows battery data only. App version opens What's new; no separate row.

## 2. Problems to solve (verify each in code first and report what you find)
P1. Label rows are crowded. `labelRow()` packs drag handle, icon, name/value, "To L/C/R",
    animation, colour dot and switch into one row. Some controls are under 48dp wide and use
    expanded touch areas; names get little space.
P2. "To L / To C / To R" is a cycle button: the current group and the result are unclear.
P3. Per-label settings are split: colour dialog, plus a sheet with Animation, Visibility and
    Refresh tabs.
P4. 41 labels in a long list with no category collapsing or quick filters.
P5. Mode chips on Labels share one row by weight, so custom modes get squeezed.
P6. "Reset labels" runs immediately, with no confirmation or undo.
P7. The "Adjust sheet" (position, text, style) is reached through a floating button, and the
    name does not say what it does.
P8. Settings is one long page; per-mode "draggable" sits among global options.
P9. The "QS tile" switch writes `qs_tile`, which appears to be read nowhere else.
P10. Home opens with a location row for Broadcast Feed, against the battery-only rule.
P11. UI strings are hard-coded. Check contrast, font scale and TalkBack labels.

## 3. Target design (a proposal: the owner approves it before you build)

### 3.1 Navigation
Four bottom tabs: **Home · Overlay · Modes · Settings** ("Labels" becomes "Overlay").
Keep sub-pages for Charger Data Check, Lyrics, Broadcast Feed, Debug and What's new.
System Back returns to the previous screen and scroll position. Migrate saved navigation
state so an old `labels` value opens Overlay.

### 3.2 Home
Order:
1. Hero: large battery %, state, ONE key line (watts, then ETA).
2. Overlay ON/OFF with the current mode name.
3. "Now": voltage-current, power, temperature, charger line.
4. "Today": text rows only.
5. "Health": health %, mAh actual/design, wear, cycles.
6. "Sessions": current first, history collapsed.
7. Charger Data Check entry (no data shown at the entry).
Move the location row to the Broadcast Feed page. Unknown values are omitted or say why.
If a required permission is missing, show one compact "Finish setup (n)" card at the top
that opens the checklist. Ask the owner to approve this exception to rule 11.

### 3.3 Overlay tab
- Pinned at top: live preview on a dark/light background toggle.
- Under it: horizontally scrolling mode chips; the selected chip scrolls into view.
- Two segments: **Labels** | **Position & style** (replaces the floating button).

Labels segment:
- Search, then filter chips: `On` · `All` · `Needs root/Shizuku`.
- With `On`: three sections (Left, Center, Right), in overlay order.
- Row, min 56dp: drag handle · name + live value or "hidden · reason" · switch.
  Nothing else. Tapping the row opens the label sheet.
- With `All`: collapsible categories from `Labels` (System, Battery Live, Battery
  Statistics, Media) with an "x on" count.
- Disabled precise row: one line "Needs root or Shizuku" and a button to Access setup.
  A selected label can still be turned off or reordered.
- "Copy from mode" and "Reset labels" go in an overflow menu. Reset asks for confirmation
  and offers Undo.

Label sheet (one bottom sheet per label):
- Header: name, live value, switch.
- Group: segmented `Left | Center | Right` (keep any restriction the code has for lyrics).
- Colour, Show when, Animation, Update rate, each a collapsible section, with the same
  options and defaults as today. State which settings apply to all modes.
- Changes apply instantly. A close button and swipe-down both dismiss.

Position & style segment:
- Line at top: "Editing <mode> only".
- Position: group selector, direction pad with hold-to-repeat, X/Y steppers, typed entry,
  "Drag on screen" switch (moved here from Settings).
- Text: size, spacing, letter spacing, font, opacity, update interval.
- Readability: outline and shadow with strength.
- Copy style from mode; Reset this mode (confirm + Undo).
- Keep the landscape fullscreen adjust flow exactly: it starts only when the user adjusts
  the Landscape mode, and every exit path restores portrait and the previous mode.
- Pinned preview must not cover controls on short or landscape screens; collapse it there.

At the bottom of the tab: cards for **Lyrics** and **Broadcast Feed** (status + switch,
tap opens the existing sub-page).

### 3.4 Modes
One card per mode: name, trigger in plain words, label count, "Active" badge. Tap selects
(keeping current manual/Auto override behaviour). Card menu: Edit overlay, Rename,
Duplicate, Change trigger, Delete (custom only, with confirmation). Auto switching toggle at
the top with a line explaining why the current mode is active.

### 3.5 Settings
Sections, in order:
1. Access & permissions: Root, Shizuku, precise reading test, overlay, usage access,
   notifications, battery unrestricted. Each shows status and one action.
2. Behaviour: start on boot, charging notification, combine traffic, time format,
   burn-in protection, game apps.
3. Alerts.
4. Quick Settings tiles: add-tile actions. If P9 is confirmed, remove the dead switch from
   the screen but keep the key in the import/export schema.
5. Battery & data: design capacity, export, import, app memory, debug.
6. About: app version (opens What's new). "Reset all settings" last, visually separated.

## 4. Visual system
- Keep the dark plum theme and charging/discharging accents from `Theme.java`.
- Define tokens once: spacing 4/8/12/16/24dp; corner radius 12 (rows), 20 (cards),
  28 (sheets); text 20sp titles, 16sp section heads, 14sp body, 12sp minimum.
- Every touch target at least 48x48dp, without overlapping expanded areas.
- Text contrast 4.5:1 or better. State is never shown by colour alone.
- Works at font scale 1.0, 1.3 and 2.0 with no clipped text.
- Motion 150-220ms, only in the foreground, and honouring the system animation scale.
- One reusable component each for card, section head, setting row, switch row, stepper,
  segmented control, bottom sheet, confirm dialog and empty state.
- Move user-facing strings in the screens you touch to `res/values/strings.xml`,
  keeping the current wording unless the plan says otherwise.

## 5. Code structure
Split `MainActivity` as you go, one screen per class (`HomeScreen`, `OverlayScreen`,
`ModesScreen`, `SettingsScreen`, `LabelSheet`, shared components). Move code first with no
behaviour change and run tests, then redesign. No static references to Activity or Views.
Remove callbacks and listeners in pause/destroy.

`tests/DebugTests.java` reads `MainActivity.java` and other source files as text, so moving
code will break some assertions. List each one, say what behaviour it protects, and move the
assertion to the new location. Never delete or weaken a test without the owner's approval.

## 6. Process (stop at each gate)
- **Phase 0, audit (no code):** run the tests and record the real baseline count. Deliver a
  screen map, an inventory of EVERY control (screen, key, default, side effect), and your
  verdict on P1-P11.
- **Phase 1, design (no code):** deliver wireframes for every screen, sheet and empty,
  disabled and error state, plus an old-control to new-location table with nothing missing.
  **STOP. Wait for the owner to say "build".**
- **Phase 2:** move code into screen classes, behaviour unchanged.
- **Phase 3:** build one screen per commit: Settings, Modes, Overlay, Home.
- **Phase 4:** run tests, build, deliver the report.
If something is unclear, ask one precise question. Do not guess.

## 7. Acceptance tests
1. Every control in the Phase 0 inventory exists and does the same thing.
2. Upgrade from 1.10.25 keeps all settings; export before and after gives the same values.
3. Changing any adjustment moves the real overlay at once.
4. With overlay debug counters on, opening screens and watching live values causes no
   overlay add/remove/update that the current version would not cause.
5. Live values update for 1 minute with no page flash, scroll jump or lost search focus.
6. Root and Shizuku off: precise labels disabled with a reason, no placeholders.
7. Back, rotation and process recreation return to a sensible screen.
8. Landscape adjust enters and exits correctly by close, Back and mode switch.
9. Font scale 2.0 and TalkBack: every control reachable and named.
10. Background CPU and memory are not higher than the current build, measured on the same
    phone with the same settings.

## 8. Delivery
- versionName `1.11.0-beta`, versionCode 98, in `build.sh` and `Changelog.java`, with a
  What's new entry.
- APK name includes version and beta (`build.sh` also writes `-stable` copies: fix that
  naming for a beta).
- Sign with the owner's existing keystore (ask for how to supply it; never print or commit
  it). A different key cannot install over the app, and uninstalling would erase data: do
  not suggest it.
- Report: what changed, tests before/after, APK size, what is NOT verified on a device, and
  exact steps for the owner to test. Never call anything fixed before the owner has tried it.

## Out of scope
Engine bug fixes, new metrics, new features, a light theme, widgets and graphs. If you find
a bug, list it in the report; do not fix it silently.
