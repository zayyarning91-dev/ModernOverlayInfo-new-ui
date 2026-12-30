# ModernOverlayInfo-new-ui

**ModernOverlayInfo New UI** — a separate new app, not an update to the original
[ModernOverlayInfo](https://github.com/zayyarning91-dev/ModernOverlayInfo).
It installs beside the original app with its own fresh settings and data.

- Package: `com.modern.overlayinfo.newui`
- Version: v1.0.0-beta (versionCode 1) — versioning restarts from the beginning
- APK: `ModernOverlayInfo-v1.0.0-beta-new-ui.apk` (APK name ends with `-new-ui`)
- Device: REDMAGIC 10 Air (NX779J), Android 16 / RedMagicOS 11, rooted, Shizuku supported
- Pure Java, min SDK 26, target 35

Starting point is the original app at v1.10.25-stable with only the new-app
identity changed (package, label, version, APK name); the overlay engine and
behaviour are unchanged. The UI/UX redesign starts from this base — see
`UIUX_AGENT_PROMPT.md` (owner override at the top, then the redesign task with
its Phase 0 audit / Phase 1 design gates).

Features inherited from the base: per-mode plain-text overlay labels (41),
battery/Home statistics, charging notification, alerts, lyrics label, Broadcast
Feed (news/weather/holidays/calendar/count days), root/Shizuku precise labels
(PD PPS, charger live, FPS, GPU, temps), Debug page with per-function health +
CPU profiling + .md export. Settings exported from the original app can be
imported by hand.

Key rules: never fake precise readings (hide/dim without root/Shizuku;
charger-side never from battery-side; live never from max/contract); disabled
section/label = zero work; minimal background RAM/battery; connectivity check
before fetch, no stale weather cache.

See `ModernOverlayInfo-FROM-SCRATCH-HANDOFF.md` for the inherited function spec
(it describes the original app; where it differs from this repo's identity
above, this README wins), `CODE_AUDIT_2026-12-26.md` for the prior audit, and
`PLAN-disabled-sections-fix.md` for known disabled-section leaks (plan only,
not yet built).

Build: `./build.sh` (manual toolchain, JDK17 + Android 35). Tests:
`tests/run.sh`. Signing keystore is NOT included.
