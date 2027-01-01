# ModernOverlayInfo-new-ui

**ModernOverlayInfo New UI** — a separate new app, not an update to the original
ModernOverlayInfo. Installs beside the original with its own settings/data.

- Package: `com.modern.overlayinfo.newui`
- Current: v1.1.23-beta (versionCode 25)
- Device: REDMAGIC 10 Air (NX779J), Android 16 / RedMagicOS 11, rooted, Shizuku supported
- Pure Java, min SDK 26, target 35, no Gradle

Plain-text status-bar overlay: per-mode labels, battery/Home statistics, charging
notification, alerts, standalone lyrics, Broadcast Feed (news with optional Gemini
1-line summary, weather with RainViewer live-radar rain verdict, holidays, calendar,
count days), root/Shizuku precise labels (PD PPS, charger live, FPS, GPU, temps),
Debug page with per-function health + CPU profiling + .md export.

**Read `HANDOVER.md` first** — architecture, hard invariants (banner Option B,
offline mechanic, Gemini, RainViewer), build/test, known unproven items.

Build: `./build.sh` (JDK 17 + Android SDK 35). Tests: `tests/run.sh`.
Signing keystore is NOT included.
