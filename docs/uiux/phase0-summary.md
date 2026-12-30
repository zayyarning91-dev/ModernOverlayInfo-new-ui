# Phase 0 audit — summary (ModernOverlayInfo New UI, v1.0.0-beta)

Baseline: `tests/run.sh` = **1328 pass, 0 fail** (run 2026-12-30, after the
new-app identity change). APK builds and verifies; package
`com.modern.overlayinfo.newui`, versionCode 1. No app code was changed in
Phase 0. Detail files:

- `phase0-a1-nav-home-modes.md` — screen map, Home (12 elements), Modes (15 controls)
- `phase0-a2-settings.md` — Settings (41 controls + 4 display, 8 sections)
- `phase0-b-labels-adjust.md` — 41 labels, Labels page, colour dialog, label
  sheet, Adjust sheet inventories
- `phase0-c-subpages-theme-tests.md` — sub-pages (124 controls), schema,
  Theme/UiFactory, handoff diffs, source-text tests

## Screen map (as built)

4 tabs `home · modes · labels · settings` + 5 sub-pages
`charger · lyrics · broadcast · debug · whatsnew`, single Activity, no back
stack (sub-page → parent tab, tab → exit). Nav state + per-screen scroll are
persisted and restored; edit-mode, label search and dialog state are not.
Broadcast opened from Home still Backs to Settings.

## Verdicts P1–P11: all confirmed

| # | Verdict | Evidence in one line |
|---|---|---|
| P1 crowded label rows | CONFIRMED | Fixed non-text width 232dp; name column ≈84dp on a 360dp screen; drag 18×38dp, animation/colour targets overlap ≈16dp |
| P2 To L/C/R cycle | CONFIRMED | Destination-only cycle, appends to end, TalkBack does not name destination, no group control on off rows |
| P3 split per-label settings | CONFIRMED, worse | Three places (row, colour dialog, sheet with 3 tabs + Time format), mixed per-mode/global scope unlabelled |
| P4 41 labels, no filters | CONFIRMED | Search exists; category data exists in code but UI never uses it; all 41 rows always built |
| P5 mode chips squeezed | CONFIRMED on Labels | Equal-weight chips; Adjust sheet already scrolls horizontally |
| P6 Reset labels immediate | CONFIRMED | No confirm/undo; on a custom mode it is a silent no-op; global per-label settings are not reset |
| P7 Adjust via floating button | CONFIRMED | Name does not say what it does; partly mitigated by Modes-page Adjust entries |
| P8 Settings one long page | CONFIRMED | 8 sections, one ScrollView; per-mode Draggable sits among global switches and edits the *current* mode while Adjust edits the *edit* mode — they can silently differ |
| P9 `qs_tile` dead | CONFIRMED | Written once + schema entry, read nowhere; tiles ignore it |
| P10 Home location row | CONFIRMED, with nuance | First element on Home, always shown even with Broadcast OFF — but the owner previously asked for location on Home, so removal needs re-confirmation (decision D1) |
| P11 strings/contrast/TalkBack | CONFIRMED | Contrast is strong (main pairs ≥4.5:1) but no `strings.xml` (~800–1000 hardcoded strings), min text 8.5sp, 39/192 text calls <12sp, font-scale 2.0 clipping likely, TalkBack thin (21 contentDescriptions, drag unnamed) |

## Surprises that affect the design

1. Overlay toggle is top-**right** in code; the owner rule said top-left.
   Design puts it top-left (decision D2 if the owner prefers current).
2. Lyrics has **no** group restriction in code — Center is only its default.
   The label sheet may offer L/C/R for lyrics like every label.
3. Editing a non-active mode changes preview/storage only, not the real
   overlay. Design must say "Editing <mode>" and, when it is not the active
   mode, that the live overlay is unchanged.
4. Labels-page preview is not pinned (scrolls away); only the Adjust preview
   is pinned. Prompt target pins the Overlay preview.
5. Dimmed precise rows stay editable except turning on; tapping one starts
   the Shizuku flow. Design: explicit "Needs root or Shizuku" + Access button.
6. Copy-from-mode and mode Delete overwrite/delete immediately, no confirm.
   Design adds confirm + Undo (prompt).
7. Home duplicates the same mA/W/temp in hero, IN/OUT cards, Detail and
   Today; Detail rows are rebuilt every 2s tick; session history is
   build-time only and its "See all ›" is a dead affordance.
8. Modes hero style tiles (font/opacity/outline/shadow/interval/position)
   edit the active mode only and duplicate Adjust; descriptor text says
   "· Auto" even in Manual; no why-active/override explanation.
9. Settings: Root grant appears 3× in ACCESS; Add Broadcast QS tile lives in
   the Broadcast sub-page, not with the other add-tile rows; DATA section
   holds behaviour/battery rows (burn-in, game apps, design capacity);
   `burn_in` has no refresh callback (applies next tick/layout).
10. Sub-pages: Broadcast News/Holidays refresh rows are toast-only (keys
    never written by UI); 2/18 lyric providers are `usable=false` yet expose
    switch+Test; provider Key pill is inert for no-key providers.
11. **Export gap:** `bc_mode_<modeId>` per-mode Broadcast switches are absent
    from SettingsSchema — the only sub-page setting lost on export/import
    (decision D3).
12. Schema: 120 entries, 111 exportable / 120 importable / 9 import-only;
    privileged = `start_boot`, `shizuku_enabled`, `root_enabled`; API keys,
    grants, caches, location, nav state never exported; format v23.
13. Source-text tests: 206 assertions depend on source text (110 read sites),
    65 depend on MainActivity.java — the Phase 2 move list is in Part C
    Appendix B, grouped by behaviour protected. None may be deleted/weakened
    without owner approval; assertions move with the code.
14. `MOI_R8=1` references a missing `proguard-rules.pro` (build flag only;
    default d8 path unaffected). Listed as a bug, not fixed in UI phases.

## Handoff vs code (code wins)

New-app identity; 41 labels incl. Lyrics/Media and L/C/R groups; network
≥30 KB/s true-1s immediate-hide; Broadcast Feed and Lyrics entirely
post-handoff; weather Auto WeatherAPI→OpenWeatherMap→Open-Meteo with the
≥0.25mm real-rain rule; charging notification Max/temp/Prev-Next/lock-screen
rules; Debug rewritten with per-function CPU; background policy formalised
(low-battery slowdown in handoff is not implemented); no schedule/Wi-Fi
triggers; mode priority has no UI. Full list: Part C §1.

## Decisions needed from the owner (Phase 1 gate)

- **D1 Location row:** move from Home to Broadcast Feed page (prompt, Home
  battery-only) or keep on Home (owner's earlier request)? Recommendation:
  move; Broadcast card on Overlay tab + Broadcast settings show location.
- **D2 Overlay toggle position:** top-left (owner rule + design image) vs
  current top-right. Recommendation: top-left.
- **D3 Export gap:** add `bc_mode_<modeId>` to the export schema during the
  build (format stays v23-compatible on import; old files still import).
  Recommendation: yes.
- **D4 Setup card:** compact "Finish setup (n)" card on Home only while a
  required permission is missing (prompt §3.2 exception). Recommendation: yes.
- **D5 Dead rows:** remove dead `qs_tile` switch (keep schema key); keep
  toast-only Broadcast refresh rows and unusable-provider controls as-is in
  the redesign (bug list only, no silent behaviour fix), or hide them?
  Recommendation: keep behaviour, restyle only; fix separately if approved.
