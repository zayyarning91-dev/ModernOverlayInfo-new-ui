package com.modern.overlayinfo.newui;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.*;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import rikka.shizuku.Shizuku;

/**
 * Material You UI (exact approved concept). Home = battery only + top-left overlay button.
 * Labels = search/groups/drag-sort/switch + per-mode Adjust sheet. Modes. Settings.
 */
public class MainActivity extends Activity {
    Store store; Sessions sessions; Metrics metrics;
    FrameLayout root; LinearLayout pageHost; LinearLayout navBar; LinearLayout shell;
    TextView chipModeView;
    String tab = "home";
    String editModeId = "normal";
    boolean adjustExpanded = false;
    String labelSearch = "";
    boolean todayShowUsed = true;
    boolean todayWeek = false;
    LinearLayout labelListHost;
    // Labels live refs: tick/Precise updates touch ONLY these views in place.
    // Rebuilding the page on a fetch was the flashing bug (scroll/search/
    // focus/drag state destroyed every few seconds).
    final Map<String, TextView> labelValueViews = new HashMap<>();
    final Map<String, View> labelRowViews = new HashMap<>();
    final Map<String, Theme.ToggleView> labelSwitchViews = new HashMap<>();
    final Map<String, View> labelColorDots = new HashMap<>();
    String lastPreviewKey = null;
    // Landscape label-adjust fullscreen state (see enter/exitLandscapeAdjust)
    boolean landscapeAdjust = false;
    String modeBeforeLandscapeAdjust = null;
    EditText labelColorHexView; TextView labelColorDynNote;
    TextView shizukuStatusView, shizukuDiagView;
    String debugFilter = "All";
    String subPage; // null | debug/whatsnew/charger/lyrics (pushed)
    final Map<String, Integer> navScroll = new HashMap<>();
    int pendingScroll = 0;
    LinearLayout chargerHost; boolean chargerDeepRequested = false;
    TextView debugLogView, debugCountView, debugFetchView, debugFetchCountView, debugCpuView;
    TextView debugAddView, debugRemoveView, debugUpdateView;
    ScrollView debugScrollView;
    final Map<String, TextView> debugChipViews = new HashMap<>();
    AlertDialog diagDialog; TextView diagBodyView, diagSummaryView, diagParsedView;
    // Settings ACCESS Shizuku/Root switch refs (updated in place)
    TextView settingsShizukuStatus, settingsRootStatus;
    Theme.ToggleView settingsShizukuToggle, settingsRootToggle;
    // Lyrics master row live refs: QS tile toggle must update the
    // Settings switch too (v1.9.2 both-way sync). The QS shade
    // does not pause this activity, so a prefs listener (not
    // onResume alone) refreshes the row in place.
    Theme.ToggleView lyricsMasterToggle; TextView lyricsMasterSub;
    Theme.ToggleView broadcastMasterToggle; TextView broadcastMasterSub;
    OutlineTextView broadcastPreview;
    android.animation.ValueAnimator broadcastPreviewAnim;
    TextView homeLocationView;
    // Overlay switch live refs (Home header + Modes hero): a QS
    // tile toggle must update the open switch too (v1.9.3). The
    // QS shade does not pause this activity, so the prefs
    // listener below (not onResume alone) refreshes in place.
    Theme.ToggleView homeOverlayToggle, modesOverlayToggle;
    final SharedPreferences.OnSharedPreferenceChangeListener
            lyricsMasterListener = (prefs, key) -> {
        if (Lyrics.MASTER_KEY.equals(key))
            runOnUiThread(this::refreshLyricsMasterRow);
        else if (Broadcast.MASTER_KEY.equals(key))
            runOnUiThread(this::refreshBroadcastMasterRow);
        else if (Store.OVERLAY_KEY.equals(key))
            runOnUiThread(this::refreshOverlayToggles);
        else if ("current_mode".equals(key))
            // Notification Prev/Next mode: open Home/Modes must
            // show the new mode without leaving the page.
            runOnUiThread(this::refreshModePage);
    };
    void refreshModePage() {
        if (foreground && pageHost != null
                && pageHost.getChildCount() > 0
                && ("home".equals(tab) || "modes".equals(tab)))
            showTab(tab, false);
    }
    void refreshOverlayToggles() {
        if (store == null) return;
        boolean on = store.overlayOn();
        if (homeOverlayToggle != null)
            homeOverlayToggle.setChecked(on); // no notify: no loop
        if (modesOverlayToggle != null)
            modesOverlayToggle.setChecked(on);
    }
    void refreshLyricsMasterRow() {
        if (store == null || lyricsMasterToggle == null) return;
        boolean on = Lyrics.masterOn(store);
        lyricsMasterToggle.setChecked(on); // no notify: no loop
        if (lyricsMasterSub != null) lyricsMasterSub.setText(on
                ? "ON \u00b7 QS tile: Lyrics"
                : "OFF \u00b7 no lyric battery/resource use");
    }
    void refreshBroadcastMasterRow() {
        if (store == null || broadcastMasterToggle == null) return;
        boolean on = Broadcast.masterOn(store);
        broadcastMasterToggle.setChecked(on);
        if (broadcastMasterSub != null) broadcastMasterSub.setText(on
                ? "ON \u00B7 QS tile: Broadcast"
                : "OFF \u00B7 no fetch or rotate work");
    }
    AlertDialog adjustDialog; boolean adjustOpen = false;
    boolean destroying = false;
    android.media.Ringtone previewRingtone;
    int stepSize = 5;
    final Handler handler = new Handler(Looper.getMainLooper());
    Runnable refresher;
    // live-updated views
    OutlineTextView previewText, previewLeftText, previewCenterText; TextView xyText;
    boolean adjustLeftGroup = false; // legacy compat
    int adjustGroup = Store.Mode.GROUP_RIGHT; // Adjust POSITION group
    // Home live refs (updated in place so animations don't restart)
    Theme.CellView cellView; Theme.HealthRingView healthRing;
    TextView homePct, homeState, homeEta, homeLive;
    TextView heroVolts, heroTemp, heroTempWord, heroCurrent, heroCurrentSub, heroPower, heroPowerSub;
    TextView cardChgVal, cardChgSub, cardChgFoot, cardDisVal, cardDisSub, cardDisFoot;
    TextView detailBadge; LinearLayout detailHost;
    TextView todayTotalIn, todayTotalOut, todayNet, todayAvg, todayAvgDis;
    TextView modelSub;
    TextView healthValue, healthHeadPct, healthActual, healthWear, cyclesValue;
    boolean homePlugged = false, homeAnimatedOnce = false;
    boolean foreground = false;
    long homeBuiltAt = 0;
    private final Shizuku.OnBinderReceivedListener binderReceived = () -> {
        ShizukuHelper.sync(store);
        Precise.noteShizukuGranted(ShizukuHelper.granted());
        runOnUiThread(() -> { if (foreground) refreshShizukuUiInPlace(); });
    };
    private final Shizuku.OnBinderDeadListener binderDead = () -> {
        store.putBool("shizuku_granted", false);
        Precise.noteShizukuGranted(false);
        runOnUiThread(() -> { if (foreground) refreshShizukuUiInPlace(); });
    };
    private final Shizuku.OnRequestPermissionResultListener permResult = (code, result) -> {
        ShizukuHelper.sync(store);
        Precise.noteShizukuGranted(ShizukuHelper.granted());
        runOnUiThread(() -> {
            if (foreground) {
                toast(result == PackageManager.PERMISSION_GRANTED ? "Shizuku granted" : "Shizuku not granted");
                refreshShizukuUiInPlace();
            }
            OverlayService.refreshNow();
        });
    };

    // ---- navigation restore (v1.7.4): tab/subpage/scroll survive
    // leaving the app, Back, and process/activity recreation ----
    int currentScrollY() {
        if (pageHost != null && pageHost.getChildCount() > 0
                && pageHost.getChildAt(0) instanceof ScrollView)
            return ((ScrollView) pageHost.getChildAt(0)).getScrollY();
        return navScroll.containsKey(NavState.scrollKey(tab, subPage))
                ? navScroll.get(NavState.scrollKey(tab, subPage)) : 0;
    }
    void captureNavScroll() {
        if (pageHost != null && pageHost.getChildCount() > 0
                && pageHost.getChildAt(0) instanceof ScrollView)
            navScroll.put(NavState.scrollKey(tab, subPage),
                    ((ScrollView) pageHost.getChildAt(0)).getScrollY());
    }
    void persistNav() {
        captureNavScroll();
        persistNavState();
    }
    /** Persist without capturing: right after a page rebuild the new
     *  ScrollView is still at 0 and must not clobber saved scroll. */
    void persistNavState() {
        if (store == null) return;
        String key = NavState.scrollKey(tab, subPage);
        int scroll = navScroll.containsKey(key) ? navScroll.get(key) : 0;
        store.putStr("nav_state", NavState.encode(tab, subPage, scroll));
        for (Map.Entry<String, Integer> e : navScroll.entrySet())
            store.putInt("nav_scroll_" + e.getKey(), e.getValue());
    }
    void restoreNav(Bundle saved) {
        String raw = saved != null ? saved.getString("nav_state") : null;
        if (raw == null || raw.isEmpty())
            raw = store.getStr("nav_state", "");
        String[] d = NavState.decode(raw);
        tab = d[0];
        subPage = d[1].isEmpty() ? null : d[1];
        try { pendingScroll = Integer.parseInt(d[2]); }
        catch (Exception ignored) { pendingScroll = 0; }
        for (String t : NavState.TABS)
            navScroll.put("tab:" + t,
                    store.getInt("nav_scroll_tab:" + t, 0));
        for (String sp : NavState.SUBPAGES)
            navScroll.put("sub:" + sp,
                    store.getInt("nav_scroll_sub:" + sp, 0));
        String key = NavState.scrollKey(tab, subPage);
        int savedScroll = navScroll.containsKey(key)
                ? navScroll.get(key) : 0;
        pendingScroll = Math.max(pendingScroll, savedScroll);
        navScroll.put(key, pendingScroll);
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        persistNav();
        out.putString("nav_state",
                NavState.encode(tab, subPage, currentScrollY()));
        super.onSaveInstanceState(out);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try { DebugLog.init(this); } catch (Throwable ignored) {}
        store = new Store(this);
        sessions = new Sessions(store);
        metrics = new Metrics(this, store);
        if (!store.getBool("style_right_edge_v1", false)) {
            String line0 = metrics.line(store.currentMode(), new Battery(this));
            store.migrateRightEdge(this,
                    Store.measureLine(this, store.currentMode(), line0));
        }
        // Process died mid landscape-adjust: restore the pre-adjust mode.
        String prevAdj = store.getStr("landscape_adjust_prev", "");
        if (!prevAdj.isEmpty()) {
            if ("landscape".equals(store.currentMode().type))
                store.setCurrentMode(store.byId(prevAdj).id);
            store.putStr("landscape_adjust_prev", "");
        }
        editModeId = store.currentModeId();
        try {
            Shizuku.addBinderReceivedListener(binderReceived);
            Shizuku.addBinderDeadListener(binderDead);
            Shizuku.addRequestPermissionResultListener(permResult);
        } catch (Throwable ignored) {}
        ShizukuHelper.sync(store);
        DebugLog.init(this);
        Precise.init(this);
        Precise.autoCheckRoot(this, store); // silent, grant recorded only
        Precise.onUpdate = () -> { OverlayService.refreshNow();
            if (!foreground) return; // never rebuild UI / wake graphics in background
            // NEVER rebuild a page here: Precise fetches every few seconds
            // while precise rows are visible, and a full rebuild per fetch
            // is exactly the Labels flashing bug. Update views in place.
            if ("labels".equals(tab)) updateLabelsLive();
            else if ("settings".equals(tab)) updateSettingsShizukuLive();
            else if ("home".equals(tab)) updateHomeLive();
            if ("charger".equals(subPage)) updateChargerLive();
            if (diagDialog != null && diagDialog.isShowing()) updateDiagSheet(); };
        applyAccent(new Battery(this).pluggedIn(), false);
        // Phase 6: no blind POST_NOTIFICATIONS request on every
        // onCreate. It is requested only from an explicit user
        // action (Permissions row / enabling a notification).
        restoreNav(saved);
        try { Lyrics.pruneExpiredCache(store); } catch (Throwable ignored) {}
        buildShell(); // setContentView: decor now exists
        // Black status bar only AFTER decor exists: before setContentView
        // getInsetsController() NPEs (v1.6.8 crash) and decorFits is lost
        // under targetSdk35 edge-to-edge enforcement (app-coloured bar).
        applyBlackStatusBar();
        if (root != null) root.post(this::applyBlackStatusBar);
        showPageSafe(); // restore tab/subpage (Lyrics etc.), not Home
        refresher = new Runnable() {
            @Override public void run() {
                long[] uiTok = DebugLog.profileStart();
                try {
                    if (!foreground) return;
                    if ("home".equals(tab)) updateHomeLive();
                    else if ("labels".equals(tab)) updateLabelsLive();
                    else if ("debug".equals(subPage)) updateDebugLive();
                    else if ("charger".equals(subPage)) updateChargerLive();
                    else if (adjustOpen && previewText != null) updatePreview();
                } catch (Throwable ignored) {
                } finally { DebugLog.profileEnd("uiRefresh", uiTok);
                    if (foreground) handler.postDelayed(this, 2000); }
            }
        };
        handler.postDelayed(refresher, 2000);
    }
    @Override protected void onResume() {
        super.onResume();
        ShizukuHelper.setInstalledChangeListener(
                () -> { if (foreground) refreshShizukuUiInPlace(); });
        foreground = true;
        ResourceStats.setForeground(this, true);
        OverlayService.appForegroundChanged(true);
        if (store != null) {
            store.prefs.registerOnSharedPreferenceChangeListener(
                    lyricsMasterListener);
            refreshLyricsMasterRow();
            refreshBroadcastMasterRow();
            refreshOverlayToggles();
        }
        store.loadModes();
        // Broadcast: location auto-update when app opened (owner).
        Broadcast.updateLocation(this, store, () -> {
            if (homeLocationView != null)
                homeLocationView.setText(homeLocationText());
        });
        if (getIntent() != null && getIntent().getBooleanExtra(
                "open_broadcast", false)) {
            getIntent().removeExtra("open_broadcast");
            showSubPage("broadcast");
        }
        ShizukuHelper.sync(store);
        Precise.autoCheckRoot(this, store); // once/process silent recheck
        if (root == null) { buildShell(); applyBlackStatusBar(); }
        else { applyBlackStatusBar(); root.requestApplyInsets(); }
        applyAccent(new Battery(this).pluggedIn(), false);
        try { reconcileService(); }
        catch (Throwable t) { DebugLog.error("reconcileService", t); }
        // Return to the SAME page/subpage + scroll (v1.7.4): only
        // rebuild if onStop released the views; never reset a
        // subpage (Lyrics Providers) back to its parent tab.
        if (pageHost == null || pageHost.getChildCount() == 0) {
            pendingScroll = navScroll.containsKey(
                    NavState.scrollKey(tab, subPage))
                    ? navScroll.get(NavState.scrollKey(tab, subPage)) : 0;
            showPageSafe();
        }
        handler.removeCallbacks(refresher);
        handler.postDelayed(refresher, 2000);
    }
    @Override protected void onPause() {
        ShizukuHelper.setInstalledChangeListener(null);
        Broadcast.cancelLocationUpdate();
        if (store != null) store.prefs
                .unregisterOnSharedPreferenceChangeListener(
                        lyricsMasterListener);
        if (sessions != null) sessions.flushDaily(); // app-leaving flush
        persistNav();
        foreground = false;
        ResourceStats.setForeground(this, false);
        OverlayService.appForegroundChanged(false);
        handler.removeCallbacks(refresher);
        stopUiAnimations();
        super.onPause();
    }
    @Override protected void onStop() {
        persistNav(); // capture scroll before views are released
        foreground = false;
        handler.removeCallbacks(refresher); // no background wakeups
        releaseBackgroundMemory(false);
        super.onStop();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Precise.trim();
        boolean aggressive = level >= TRIM_MEMORY_RUNNING_CRITICAL
                || level >= TRIM_MEMORY_COMPLETE;
        if (level >= TRIM_MEMORY_UI_HIDDEN && !foreground)
            releaseBackgroundMemory(aggressive);
        else if (aggressive) {
            // Foreground but critical: drop caches, keep the page.
            Lyrics.trimMemory(this, true, true);
            if (store != null) store.trimMemory();
            DebugLog.trimMemory(true);
        }
    }
    /** Pure memory breakdown text (JVM-testable), KB inputs. */
    static String memoryBreakdownText(int totalKb, int nativeKb,
                                      int dalvikKb, int otherKb) {
        return memoryBreakdownText(totalKb, nativeKb, dalvikKb,
                otherKb, "foreground");
    }
    static String memoryBreakdownText(int totalKb, int nativeKb,
                                      int dalvikKb, int otherKb,
                                      String state) {
        return (totalKb / 1024) + " MB PSS \u00b7 native "
                + (nativeKb / 1024) + " \u00b7 Java "
                + (dalvikKb / 1024) + " \u00b7 other "
                + (otherKb / 1024) + " MB (" + state + ")";
    }
    /** Background release (v1.9.1, user meminfo: 85MB PSS, native
     *  64.6MB, bitmaps 24MB/40, Java 7.9MB, Activities 0): the
     *  retained shell/nav/page hierarchy kept HWUI bitmap caches
     *  alive. Drop the whole hierarchy + dialogs + ringtone,
     *  trim lyric/precise/blob/debug caches; shell+page rebuild
     *  on resume at the same tab/subpage/scroll. Overlay windows
     *  (service) are untouched. */
    void releaseBackgroundMemory(boolean aggressive) {
        stopPreviewRingtone();
        if (adjustDialog != null) {
            try { adjustDialog.dismiss(); } catch (Throwable ignored) {}
            adjustDialog = null; adjustOpen = false;
        }
        if (diagDialog != null) {
            try { diagDialog.dismiss(); } catch (Throwable ignored) {}
            diagDialog = null;
        }
        diagBodyView = null; diagSummaryView = null; diagParsedView = null;
        labelColorHexView = null; labelColorDynNote = null;
        xValueView = null; yValueView = null;
        releasePageViews();
        if (navBar != null) navBar.removeAllViews();
        if (shell != null) shell.removeAllViews();
        if (root != null) {
            root.removeAllViews();
            root.setBackground(null);
            root.destroyDrawingCache();
        }
        root = null; shell = null; pageHost = null; navBar = null;
        boolean lyricVisible = OverlayService.lyricWindowVisible();
        Lyrics.trimMemory(this, aggressive, lyricVisible);
        Precise.trim();
        // Breakdown BEFORE trim clears the in-memory copies.
        String blobBreakdown = store != null
                ? store.blobSizesSummary() : "";
        long blobBytes = store != null ? store.trimMemory() : 0;
        DebugLog.trimMemory(aggressive);
        try {
            android.os.Debug.MemoryInfo mi =
                    new android.os.Debug.MemoryInfo();
            android.os.Debug.getMemoryInfo(mi);
            DebugLog.log("SYSTEM", "background trim aggressive="
                    + aggressive + " lyricVisible=" + lyricVisible
                    + " blobKB=" + (blobBytes / 1024)
                    + " blobs[" + blobBreakdown + "] "
                    + memoryBreakdownText(mi.getTotalPss(),
                            mi.nativePss, mi.dalvikPss, mi.otherPss,
                            "background"));
        } catch (Throwable ignored) {}
    }
    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // configChanges is declared in the manifest: rotation must NOT
        // rebuild the page (flashing / lost scroll+search). Update in place.
        handler.postDelayed(() -> {
            if (!foreground) return;
            if (adjustOpen && adjustDialog != null
                    && adjustDialog.getWindow() != null) {
                adjustDialog.getWindow().setLayout(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (int) (getResources().getDisplayMetrics().heightPixels * 0.88f));
                if (landscapeAdjust && Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController c =
                            adjustDialog.getWindow().getInsetsController();
                    if (c != null) c.hide(WindowInsets.Type.statusBars()
                            | WindowInsets.Type.navigationBars());
                }
            }
            if ("labels".equals(tab)) updateLabelsLive(); else updatePreview();
            OverlayService.refreshNow();
        }, 250);
    }
    @Override public void onBackPressed() {
        if (landscapeAdjust) { // back exits fullscreen, stays on this tab
            exitLandscapeAdjust();
            return;
        }
        if (subPage != null) { showTab(NavState.parentTab(subPage), false); return; }
        super.onBackPressed();
    }
    /** Fullscreen immersive landscape ONLY after tapping Adjust for the
     *  Landscape mode (Labels Adjust button, Modes Adjust/Position, mode
     *  menu Adjust) so the REAL overlay position is visible live.
     *  Selecting the Landscape chip/row alone stays portrait. Current mode
     *  temporarily switches to the Landscape edit mode, restored on exit. */
    void enterLandscapeAdjust() {
        if (landscapeAdjust) { applyImmersive(true); return; }
        landscapeAdjust = true;
        modeBeforeLandscapeAdjust = store.currentModeId();
        store.putStr("landscape_adjust_prev", modeBeforeLandscapeAdjust);
        Store.Mode em = editMode();
        if ("landscape".equals(em.type) && !em.id.equals(store.currentModeId()))
            store.setCurrentMode(em.id);
        OverlayService.modeChangedNow();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyImmersive(true);
    }
    void exitLandscapeAdjust() {
        if (!landscapeAdjust) return;
        landscapeAdjust = false;
        String prev = modeBeforeLandscapeAdjust;
        modeBeforeLandscapeAdjust = null;
        store.putStr("landscape_adjust_prev", "");
        if (prev != null && !prev.equals(store.currentModeId())
                && "landscape".equals(store.currentMode().type))
            store.setCurrentMode(store.byId(prev).id);
        OverlayService.modeChangedNow();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        applyImmersive(false);
    }

    /** Solid black status bar, content BELOW it (not fullscreen,
     *  not edge-to-edge). White icons. Landscape Adjust immersive is
     *  the only exception; exiting restores this. */
    void applyBlackStatusBar() {
        try { applyBlackStatusBarImpl(); }
        catch (Throwable t) { DebugLog.error("applyBlackStatusBar", t); }
    }
    private void applyBlackStatusBarImpl() {
        Window w = getWindow();
        if (w == null) return;
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.rgb(27, 20, 38));
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 30) {
            // targetSdk 35 enforces edge-to-edge: decorFits(true) is
            // ignored, so insets are handled manually in applyInsets
            // (root padding: black strip top, safe area bottom).
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = null;
            try { if (w.peekDecorView() != null) c = w.getInsetsController(); }
            catch (Throwable ignored) {}
            if (c != null) {
                c.show(WindowInsets.Type.statusBars()
                        | WindowInsets.Type.navigationBars());
                c.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }
    void applyDialogBars(AlertDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        Window w = dialog.getWindow();
        w.setStatusBarColor(Color.BLACK);
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 30 && !landscapeAdjust) {
            w.setDecorFitsSystemWindows(true);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) c.setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
        }
    }
    static String rootModeText(boolean enabled, boolean granted) {
        if (!enabled) return "Root mode OFF";
        return granted ? "Root mode ON" : "Root mode ON \u00b7 not granted";
    }
    static String homeSubtitle(int designMah, boolean plugged, String who,
                               String maxAvailable, boolean rootOn, boolean granted) {
        String root = rootModeText(rootOn, granted);
        if (!plugged) return designMah + " mAh \u00b7 " + root;
        StringBuilder out = new StringBuilder();
        if (who != null && !who.isEmpty()) out.append(who);
        if (maxAvailable != null && !maxAvailable.isEmpty()) {
            if (out.length() > 0) out.append(" \u00b7 ");
            out.append("Max available ").append(maxAvailable);
        }
        if (out.length() == 0) out.append(designMah).append(" mAh");
        return out + " \u00b7 " + root;
    }
    void applyImmersive(boolean on) {
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false); // manual insets always
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int types = WindowInsets.Type.statusBars()
                        | WindowInsets.Type.navigationBars();
                if (on) {
                    c.hide(types);
                    c.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else { c.show(types); applyBlackStatusBar(); }
            }
        } else {
            w.getDecorView().setSystemUiVisibility(on
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    : View.SYSTEM_UI_FLAG_VISIBLE);
            if (!on) applyBlackStatusBar();
        }
    }
    void stopUiAnimations() {
        if (accentAnim != null) accentAnim.cancel();
        if (countAnim != null) countAnim.cancel();
        if (cellView != null) cellView.stopAnimations();
        if (root != null) cancelAnimations(root);
    }
    void cancelAnimations(View v) {
        v.animate().cancel();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) cancelAnimations(g.getChildAt(i));
        }
    }
    void releasePageViews() {
        stopUiAnimations();
        if (pageHost != null) pageHost.removeAllViews();
        if (root != null) for (int i = root.getChildCount() - 1; i >= 1; i--) root.removeViewAt(i);
        previewText = null; previewLeftText = null; previewCenterText = null;
        xyText = null; labelListHost = null; chipModeView = null;
        labelValueViews.clear(); labelRowViews.clear(); labelSwitchViews.clear(); labelColorDots.clear();
        shizukuStatusView = null; shizukuDiagView = null;
        debugLogView = debugCountView = debugFetchView = debugFetchCountView = debugCpuView = null;
        debugAddView = debugRemoveView = debugUpdateView = null;
        debugScrollView = null; debugChipViews.clear();
        settingsShizukuStatus = null; settingsRootStatus = null;
        settingsShizukuToggle = null; settingsRootToggle = null;
        homeOverlayToggle = null; modesOverlayToggle = null;
        lyricsMasterToggle = null; lyricsMasterSub = null;
        cellView = null; healthRing = null;
        homePct = homeState = homeEta = homeLive = null;
        heroVolts = heroTemp = heroTempWord = heroCurrent = heroCurrentSub = heroPower = heroPowerSub = null;
        cardChgVal = cardChgSub = cardChgFoot = cardDisVal = cardDisSub = cardDisFoot = null;
        detailBadge = null; detailHost = null;
        todayTotalIn = todayTotalOut = todayNet = todayAvg = todayAvgDis = null;
        modelSub = null;
        healthValue = healthHeadPct = healthActual = healthWear = cyclesValue = null;
        chargerHost = null;
    }
    /** Start/stop the service to match current settings (permission granted
     *  in Settings, import/reset/toggle changes, process kill recovery). */
    void reconcileService() {
        Battery b = new Battery(this);
        if (store.overlayOn() && Settings.canDrawOverlays(this))
            OverlayService.start(this, false);
        else if (OverlayService.shouldRunChargeOnly(store, b))
            // Charge-only may keep running for notification/alerts,
            // but its onStartCommand/tick removes every label window.
            OverlayService.start(this, true);
        else OverlayService.stop(this);
        refreshOverlayToggles();
        OverlayTileService.requestUpdate(this);
    }
    @Override protected void onDestroy() {
        Broadcast.cancelLocationUpdate();
        destroying = true;
        if (landscapeAdjust) exitLandscapeAdjust();
        // Dismiss sheets so no window/dialog outlives the Activity;
        // the adjust dismiss listener checks `destroying` and does
        // not rebuild the page on the way out.
        if (adjustDialog != null) {
            try { adjustDialog.dismiss(); } catch (Throwable ignored) {}
            adjustDialog = null; adjustOpen = false;
        }
        if (diagDialog != null) {
            try { diagDialog.dismiss(); } catch (Throwable ignored) {}
            diagDialog = null;
        }
        stopPreviewRingtone();
        handler.removeCallbacksAndMessages(null);
        if (accentAnim != null) accentAnim.cancel();
        Precise.onUpdate = OverlayService::refreshNow; // release Activity capture
        try {
            Shizuku.removeBinderReceivedListener(binderReceived);
            Shizuku.removeBinderDeadListener(binderDead);
            Shizuku.removeRequestPermissionResultListener(permResult);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }
    @Override public void onRequestPermissionsResult(int code,
            String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 21 || code == 22) {
            Broadcast.updateLocation(this, store, () -> {
                if (homeLocationView != null)
                    homeLocationView.setText(homeLocationText());
            });
            OverlayService.broadcastChanged();
            if ("broadcast".equals(subPage)) showSubPage("broadcast");
            else if ("home".equals(tab)) showTab("home", false);
        }
    }
    void requestBroadcastPermissions() {
        java.util.List<String> need = new ArrayList<>();
        if (!Broadcast.hasLocationPermission(this))
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (!Broadcast.hasCalendarPermission(this))
            need.add(Manifest.permission.READ_CALENDAR);
        if (!need.isEmpty())
            requestPermissions(need.toArray(new String[0]), 21);
    }
    String homeLocationText() {
        String name = Broadcast.locationName(store);
        if (!name.isEmpty()) return "\uD83D\uDCCD " + name;
        if (Broadcast.hasLocation(store)) return "\uD83D\uDCCD Location set";
        return Broadcast.hasLocationPermission(this)
                ? "\uD83D\uDCCD Locating\u2026"
                : "\uD83D\uDCCD Location not set \u00B7 tap to grant";
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    boolean notificationsGranted() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED;
    }
    /** Explicit-action only (Phase 6). */
    void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted())
            requestPermissions(new String[]{
                    Manifest.permission.POST_NOTIFICATIONS}, 7);
    }
    /** Add QS tile via StatusBarManager (API 33+); older Android
     *  gets honest manual instructions, never a fake success. */
    void requestAddBroadcastTile() {
        if (Build.VERSION.SDK_INT < 33) {
            toast("Add the Broadcast tile from Quick Settings edit (pencil)");
            return;
        }
        try {
            android.app.StatusBarManager sbm = (android.app.StatusBarManager)
                    getSystemService(STATUS_BAR_SERVICE);
            if (sbm == null) throw new IllegalStateException("no sbm");
            sbm.requestAddTileService(
                    new ComponentName(this, BroadcastTileService.class),
                    "Broadcast",
                    android.graphics.drawable.Icon.createWithResource(
                            this, getResources().getIdentifier(
                                    "ic_launcher", "mipmap", getPackageName())),
                    Runnable::run,
                    result -> runOnUiThread(() -> toast(
                            result == android.app.StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                            ? "Tile already added"
                            : result == android.app.StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ADDED
                            ? "Tile added" : "Tile not added")));
        } catch (Exception e) {
            DebugLog.error("requestAddBroadcastTile", e);
            toast("Could not request tile; add it from Quick Settings edit");
        }
    }
    void requestAddQsTile(boolean lyricsTile) {
        if (Build.VERSION.SDK_INT < 33) {
            toast("Add the " + (lyricsTile ? "Lyrics" : "Overlay")
                    + " tile from Quick Settings edit (pencil)");
            return;
        }
        try {
            android.app.StatusBarManager sbm = (android.app.StatusBarManager)
                    getSystemService(STATUS_BAR_SERVICE);
            if (sbm == null) throw new IllegalStateException("no sbm");
            sbm.requestAddTileService(
                    new ComponentName(this, lyricsTile
                            ? LyricsTileService.class
                            : OverlayTileService.class),
                    lyricsTile ? "Lyrics" : "Overlay",
                    android.graphics.drawable.Icon.createWithResource(
                            this, getResources().getIdentifier(
                                    "ic_launcher", "mipmap",
                                    getPackageName())),
                    Runnable::run,
                    result -> runOnUiThread(() -> toast(
                            result == android.app.StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                            ? "Tile already added"
                            : result == android.app.StatusBarManager
                                    .TILE_ADD_REQUEST_RESULT_TILE_ADDED
                            ? "Tile added" : "Tile not added")));
        } catch (Exception e) {
            DebugLog.error("requestAddTileService", e);
            toast("Could not request tile; add it from Quick Settings edit");
        }
    }

    /** Two state accents: charging peach/orange, discharging lavender/mint-teal.
     *  Smooth 600ms colour lerp on plug change, then rebuild so captured
     *  text/drawable colours follow too. */
    ValueAnimator accentAnim, countAnim;
    void applyAccent(boolean charging, boolean animate) {
        int target = charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS;
        Theme.chargingAccent = charging;
        Theme.DARK = charging ? Color.rgb(43, 24, 16) : Color.rgb(8, 38, 34);
        if (!animate || Theme.ACCENT == target) { Theme.ACCENT = target; return; }
        final int from = Theme.ACCENT;
        if (accentAnim != null) accentAnim.cancel();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        accentAnim = a;
        a.setDuration(600);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator());
        a.addUpdateListener(v -> {
            Theme.ACCENT = Theme.lerpColor(from, target, (Float) v.getAnimatedValue());
            if (root != null) root.invalidate();
            if (cellView != null) cellView.invalidate();
            if (healthRing != null) healthRing.invalidate();
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator anim) {
                Theme.ACCENT = target;
                // No page rebuild on Labels/Settings (flash + lost focus);
                // captured colours refresh on next tab entry.
                if (!isDestroyed() && !"labels".equals(tab) && !"settings".equals(tab))
                    showTab(tab, false);
                else if ("labels".equals(tab)) updateLabelsLive();
            }
        });
        a.start();
    }

    // Real WindowInsets (API 30+), captured by listener in buildShell;
    // resource dimens are only the pre-30 / not-yet-delivered fallback.
    int insetTop = -1, insetBottom = -1;
    int statusBarHeight() {
        if (insetTop >= 0) return insetTop;
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Theme.dp(this, 24);
    }
    int navBarHeight() {
        if (insetBottom >= 0) return insetBottom;
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Theme.dp(this, 24);
    }
    /** Manual insets (v1.7.1): root padding = status bar height on top
     *  (root background is BLACK, so that strip is the solid black
     *  status bar) and navigation/gesture height at bottom (tab bar
     *  sits above the gesture pill, never clipped). Padding only —
     *  never rebuild the page here (v1.6.9 rebuild-loop crash). */
    static int[] shellPadding(int insetTop, int insetBottom,
                              boolean immersive) {
        if (immersive) return new int[]{0, 0};
        return new int[]{Math.max(0, insetTop), Math.max(0, insetBottom)};
    }
    void applyInsets(WindowInsets in) {
        if (Build.VERSION.SDK_INT < 30 || in == null) return;
        android.graphics.Insets top = in.getInsets(
                WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
        android.graphics.Insets bot = in.getInsets(
                WindowInsets.Type.navigationBars());
        insetTop = top.top; insetBottom = bot.bottom;
        int[] pad = shellPadding(insetTop, insetBottom, landscapeAdjust);
        if (root != null && (root.getPaddingTop() != pad[0]
                || root.getPaddingBottom() != pad[1]))
            root.setPadding(0, pad[0], 0, pad[1]);
    }

    void buildShell() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK); // status-bar strip
        shell = Theme.col(this);
        shell.setBackgroundColor(Theme.BG);
        // Pre-inset fallback so first frame never overlaps the bar.
        root.setPadding(0, statusBarHeight(), 0, navBarHeight());
        pageHost = Theme.col(this);
        shell.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        navBar = Theme.row(this);
        navBar.setBackgroundColor(Color.rgb(27, 20, 38));
        navBar.setPadding(Theme.dp(this, 8), Theme.dp(this, 4), Theme.dp(this, 8), Theme.dp(this, 6));
        navBar.setMinimumHeight(Theme.dp(this, 62));
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.setMargins(0, 0, 0, 0); // root bottom inset = safe area
        shell.addView(navBar, navLp);
        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, in) -> {
                applyInsets(in); return in;
            });
            root.requestApplyInsets();
        }
        setContentView(root);
        buildNav();
    }
    void buildNav() {
        navBar.removeAllViews();
        String[][] items = {{"home", "Home", "home"}, {"modes", "Modes", "sliders"},
                {"labels", "Labels", "tag"}, {"settings", "Settings", "gear"}};
        for (String[] it : items) {
            boolean active = it[0].equals(tab);
            // Previous-version tab bar: icon ABOVE label, compact active pill.
            LinearLayout cell = Theme.col(this);
            cell.setGravity(Gravity.CENTER);
            UiFactory.clickable(cell, it[1] + " tab"
                    + (active ? ", selected" : ""));
            cell.setBackground(active
                    ? UiFactory.rippleBg(this,
                            Theme.withAlpha(Theme.ACCENT, 46), 17,
                            Theme.withAlpha(Theme.ACCENT, 110))
                    : UiFactory.rippleFg(this, 17));
            Theme.IconView icon = new Theme.IconView(this, it[2], active ? Theme.ACCENT : Theme.FAINT);
            cell.addView(icon, new LinearLayout.LayoutParams(Theme.dp(this, 19), Theme.dp(this, 19)));
            TextView label = Theme.text(this, it[1], 10.5f, active ? Theme.ACCENT : Theme.FAINT, active);
            label.setMaxLines(2); // font scaling: wrap, never clip
            Theme.margins(label, this, 0, 2, 0, 0);
            cell.addView(label);
            final String target = it[0];
            cell.setOnClickListener(v -> { if (!target.equals(tab)) showTab(target, true); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1);
            clp.setMargins(Theme.dp(this, 3), Theme.dp(this, 4), Theme.dp(this, 3), Theme.dp(this, 4));
            navBar.addView(cell, clp);
        }
    }

    void showCurrentPage() {
        if (subPage != null) showSubPage(subPage); else showTab(tab, false);
    }
    /** Pushed page (Debug mode / What's new!): back arrow, no tab bar. */
    void showSubPage(String name) {
        captureNavScroll();
        boolean samePage = name.equals(subPage);
        subPage = NavState.sanitizeSubPage(name);
        if (subPage == null) { showTab(tab, false); return; }
        tab = NavState.parentTab(subPage);
        releasePageViews();
        if (navBar != null) navBar.setVisibility(View.GONE);
        ScrollView scroll = UiFactory.scrollable(new ScrollView(this));
        scroll.setBackgroundColor(Theme.BG);
        LinearLayout page = Theme.col(this);
        page.setPadding(Theme.dp(this, 18), Theme.dp(this, 14),
                Theme.dp(this, 18), Theme.dp(this, 24));
        if ("debug".equals(name)) buildDebugPage(page);
        else if ("lyrics".equals(name)) buildLyricsPage(page);
        else if ("broadcast".equals(name)) buildBroadcastPage(page);
        else if ("charger".equals(name)) buildChargerPage(page);
        else buildWhatsNewPage(page);
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        pageHost.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        int restore = samePage || pendingScroll > 0 ? Math.max(pendingScroll,
                navScroll.containsKey("sub:" + subPage)
                        ? navScroll.get("sub:" + subPage) : 0)
                : (navScroll.containsKey("sub:" + subPage)
                        ? navScroll.get("sub:" + subPage) : 0);
        pendingScroll = 0;
        if (restore > 0) scroll.post(() -> scroll.scrollTo(0, restore));
        navScroll.put("sub:" + subPage, restore);
        persistNavState();
        updateDebugLive();
    }
    /** Startup must never crash-loop (v1.6.9): if a page build throws
     *  on bad persisted data, log it and show a minimal safe page with
     *  working tab bar instead of dying before the user can open Debug. */
    void showPageSafe() {
        long[] uiTok = DebugLog.profileStart();
        try { showCurrentPage(); }
        catch (Throwable t) {
            DebugLog.error("showPage " + tab + "/" + subPage, t);
            try {
                if (pageHost == null) buildShell();
                pageHost.removeAllViews();
                LinearLayout page = Theme.col(this);
                page.setPadding(Theme.dp(this, 18), Theme.dp(this, 18),
                        Theme.dp(this, 18), Theme.dp(this, 18));
                page.addView(Theme.text(this, "ModernOverlayInfo New UI", 20, Theme.TEXT, true));
                TextView msg = Theme.text(this,
                        "Home could not load saved data.\n"
                        + "Open Settings > Debug mode > Export log (.md) and send it.\n"
                        + "Error: " + t.getClass().getSimpleName(), 13, Theme.SUB, false);
                Theme.margins(msg, this, 0, 10, 0, 0);
                page.addView(msg);
                pageHost.addView(page, new LinearLayout.LayoutParams(-1, -1));
                if (navBar != null) { navBar.setVisibility(View.VISIBLE); buildNav(); }
            } catch (Throwable ignored) {}
        } finally { DebugLog.profileEnd("uiShowPage", uiTok); }
    }
    void showTab(String target, boolean animate) {
        captureNavScroll();
        subPage = null;
        target = NavState.sanitizeTab(target);
        if (navBar != null) navBar.setVisibility(View.VISIBLE);
        if (!"labels".equals(target) && !adjustOpen)
            exitLandscapeAdjust(); // other tab exits fullscreen portrait
        int keepScroll = navScroll.containsKey("tab:" + target)
                ? navScroll.get("tab:" + target) : 0;
        if (pendingScroll > 0) keepScroll = pendingScroll;
        pendingScroll = 0;
        tab = target;
        store.loadModes();
        previewText = null; previewLeftText = null; xyText = null; lastPreviewKey = null;
        labelValueViews.clear(); labelRowViews.clear(); labelSwitchViews.clear(); labelColorDots.clear();
        shizukuStatusView = null; shizukuDiagView = null;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        UiFactory.scrollable(scroll);
        LinearLayout page = Theme.col(this);
        page.setPadding(Theme.dp(this, 14), Theme.dp(this, 8),
                Theme.dp(this, 14), Theme.dp(this, 84));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageHost.removeAllViews();
        pageHost.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if ("home".equals(tab)) buildHeader(page);
        switch (tab) {
            case "modes": buildModes(page); break;
            case "labels": buildLabels(page); break;
            case "settings": buildSettings(page); break;
            default: buildHome(page);
        }
        buildNav();
        buildFab();
        // NOTE: entering Labels / selecting Landscape never forces
        // fullscreen; only tapping Adjust for Landscape does.
        if (keepScroll > 0) {
            final int ks = keepScroll;
            scroll.post(() -> scroll.scrollTo(0, ks));
        }
        navScroll.put("tab:" + target, keepScroll);
        persistNavState();
        if (animate) {
            page.setAlpha(0f); page.setTranslationY(Theme.dp(this, 8));
            page.animate().alpha(1f).translationY(0).setDuration(200).start(); // 180-220ms tab transition
        }
    }

    void buildFab() {
        for (int i = root.getChildCount() - 1; i >= 1; i--) root.removeViewAt(i);
        if (!"labels".equals(tab)) return;
        LinearLayout fab = Theme.row(this);
        fab.setGravity(Gravity.CENTER);
        fab.setBackground(UiFactory.rippleBg(this, Theme.ACCENT, 18, 0));
        fab.setPadding(Theme.dp(this, 14), Theme.dp(this, 10),
                Theme.dp(this, 16), Theme.dp(this, 10));
        fab.setElevation(Theme.dp(this, 8));
        UiFactory.clickable(fab, "Adjust labels");
        Theme.IconView icon = new Theme.IconView(this, "sliders", Theme.DARK);
        icon.strokeDp = 2.2f;
        fab.addView(icon, new LinearLayout.LayoutParams(Theme.dp(this, 20), Theme.dp(this, 20)));
        TextView t = Theme.text(this, "Adjust", 14, Theme.DARK, true);
        Theme.margins(t, this, 8, 0, 0, 0);
        fab.addView(t);
        fab.setOnClickListener(v -> showAdjustSheet());
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.setMargins(0, 0, Theme.dp(this, 18), Theme.dp(this, 76));
        root.addView(fab, flp);
    }
    /** Tap Adjust for a mode: the ONLY entry to fullscreen landscape. */
    void openAdjustForMode(Store.Mode m) {
        editModeId = m.id;
        showAdjustSheet();
    }
    void showAdjustSheet() {
        if ("landscape".equals(editMode().type))
            enterLandscapeAdjust(); // Adjust tapped: real position, fullscreen
        lastPreviewKey = null;
        // v1.5.5: PREVIEW pinned at very top of sheet, OUTSIDE the
        // scrolling controls, always visible while adjusting.
        LinearLayout host = Theme.col(this);
        host.setBackground(Theme.panel(this, Theme.PANEL3, 28, 0));
        host.setPadding(Theme.dp(this, 18), Theme.dp(this, 18), Theme.dp(this, 18), Theme.dp(this, 18));
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Theme.text(this, "Adjust sheet", 20, Theme.TEXT, true), Theme.lpW(this, 1));
        TextView close = Theme.smallButton(this, "\u2715", v -> {
            if (adjustDialog != null) adjustDialog.dismiss();
        });
        head.addView(close);
        host.addView(head);
        TextView sub = Theme.text(this,
                "Each mode keeps its own settings. Switch the mode chips to edit that mode only.",
                12, Theme.SUB, false);
        Theme.margins(sub, this, 0, 4, 0, 12);
        host.addView(sub);
        // Pinned preview (approved image): white bg, Left group left,
        // Right group right, live-updated by updatePreview().
        LinearLayout prevHead = Theme.row(this);
        Theme.margins(prevHead, this, 0, 0, 0, 6);
        prevHead.addView(Theme.section(this, "PREVIEW"), Theme.lpW(this, 1));
        prevHead.addView(Theme.text(this, "white bg \u00b7 outlined text", 11, Theme.FAINT, false));
        host.addView(prevHead);
        LinearLayout previewCard = Theme.col(this);
        previewCard.setBackground(Theme.panel(this, Color.WHITE, 14, 0));
        previewCard.setPadding(Theme.dp(this, 14), Theme.dp(this, 14),
                Theme.dp(this, 14), Theme.dp(this, 14));
        previewCard.addView(previewRow(true));
        host.addView(previewCard);
        ScrollView scroll = new ScrollView(this);
        UiFactory.scrollable(scroll);
        LinearLayout controls = Theme.col(this);
        buildAdjust(controls);
        scroll.setFillViewport(true);
        scroll.addView(controls, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        updatePreview();
        AlertDialog dialog = new AlertDialog.Builder(this).setView(host).create();
        adjustDialog = dialog; adjustOpen = true;
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Theme.panel(this, Theme.PANEL3, 28, 0));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
        }
        dialog.setOnDismissListener(d -> {
            adjustOpen = false; adjustDialog = null;
            if (landscapeAdjust) exitLandscapeAdjust(); // closing Adjust exits
            if (!destroying) showTab(tab, false);
        });
        dialog.show();
        applyDialogBars(dialog);
        if (landscapeAdjust && dialog.getWindow() != null
                && Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = dialog.getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.statusBars()
                    | WindowInsets.Type.navigationBars());
        }
        if (dialog.getWindow() != null)
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.88f));
    }

    void buildHeader(LinearLayout page) {
        // Compact approved header: model left, Overlay switch + mode right.
        // No title block, no overlay preview on Home.
        LinearLayout head = Theme.row(this);
        LinearLayout modelTexts = Theme.col(this);
        TextView model = Theme.text(this, "REDMAGIC 10 Air", 16, Theme.TEXT, true);
        model.setSingleLine(true);
        modelTexts.addView(model);
        modelSub = Theme.text(this, homeSubtitle(store.designMah(), false,
                "", "", store.rootEnabled(), store.rootGrantedHint()),
                11, Theme.SUB, false);
        modelSub.setSingleLine(true);
        modelSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Theme.margins(modelSub, this, 0, 2, 0, 0);
        modelTexts.addView(modelSub);
        head.addView(modelTexts, Theme.lpW(this, 1));
        LinearLayout right = Theme.col(this);
        right.setGravity(Gravity.END);
        LinearLayout ovRow = Theme.row(this);
        ovRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView ovLabel = Theme.text(this, "Overlay", 12, Theme.SUB, false);
        ovLabel.setSingleLine(true);
        ovRow.addView(ovLabel);
        Theme.margins(ovLabel, this, 0, 0, 7, 0);
        Theme.ToggleView ovToggle = Theme.toggle(this, store.overlayOn());
        homeOverlayToggle = ovToggle;
        ovToggle.setContentDescription("Overlay");
        ovToggle.setOnCheckedChangeListener((v, on) -> setOverlay(on));
        ovRow.addView(ovToggle);
        right.addView(ovRow);
        LinearLayout chip = Theme.row(this);
        chip.setBackground(Theme.gradientPanel(this, Theme.PANEL2, Theme.PANEL, 999));
        chip.setPadding(Theme.dp(this, 9), Theme.dp(this, 5), Theme.dp(this, 9), Theme.dp(this, 5));
        Theme.IconView bolt = new Theme.IconView(this, "bolt", Theme.ACCENT);
        chip.addView(bolt, new LinearLayout.LayoutParams(Theme.dp(this, 13), Theme.dp(this, 13)));
        TextView chipMode = Theme.text(this, store.currentMode().name
                + (store.autoMode() ? " · Auto" : " · Manual"), 11.5f, Theme.TEXT, true);
        chipModeView = chipMode;
        chipMode.setSingleLine(true);
        Theme.margins(chipMode, this, 5, 0, 0, 0);
        chip.addView(chipMode);
        chip.setOnClickListener(v -> showTab("modes", true));
        UiFactory.clickable(chip, "Current mode, open Modes");
        chip.setForeground(UiFactory.rippleFg(this, 999));
        LinearLayout chipRow = Theme.row(this);
        chipRow.setGravity(Gravity.END);
        chipRow.addView(chip);
        Theme.margins(chipRow, this, 0, 6, 0, 0);
        right.addView(chipRow);
        head.addView(right);
        Theme.margins(head, this, 0, 0, 0, 10);
        page.addView(head);
    }
    LinearLayout card(LinearLayout parent) {
        LinearLayout c = Theme.col(this);
        c.setBackground(Theme.panel(this, Theme.PANEL, 18, 0));
        c.setPadding(Theme.dp(this, 12), Theme.dp(this, 9), Theme.dp(this, 12), Theme.dp(this, 9));
        LinearLayout.LayoutParams clp = Theme.full();
        clp.setMargins(0, 0, 0, Theme.dp(this, 9));
        parent.addView(c, clp);
        return c;
    }
    TextView pageTitle(LinearLayout page, String title, String sub) {
        LinearLayout titleRow = Theme.row(this);
        titleRow.addView(Theme.text(this, title, 20, Theme.TEXT, true), Theme.lpW(this, 1));
        Theme.IconView dots = new Theme.IconView(this, "dots", Theme.SUB);
        titleRow.addView(dots, new LinearLayout.LayoutParams(Theme.dp(this, 26), Theme.dp(this, 26)));
        Theme.margins(titleRow, this, 0, 0, 0, 10);
        page.addView(titleRow);
        return Theme.text(this, "", 1, Theme.TEXT, true);
    }
    void kv(LinearLayout parent, String key, String value) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 3), 0, Theme.dp(this, 3));
        TextView k = Theme.text(this, key, 12.5f, Theme.TEXT, false);
        k.setSingleLine(true);
        r.addView(k, Theme.lpW(this, 1));
        TextView v = Theme.text(this, value, 12.5f, Theme.SUB, false);
        v.setGravity(Gravity.END);
        v.setMaxLines(2); // long PD/PDO values wrap, never clip to "· 2"
        Theme.margins(v, this, 12, 0, 0, 0);
        r.addView(v);
        parent.addView(r);
    }

    /** Guarded settings navigation: a missing OEM settings
     *  activity must toast, never crash (Phase 5). */
    void openSettingsIntent(Intent i, String failMsg) {
        try { startActivity(i); }
        catch (Exception e) {
            DebugLog.error("open settings", e);
            toast(failMsg);
        }
    }
    void setOverlay(boolean on) {
        // Never show ON (Home/Modes/QS) when the overlay cannot
        // draw: keep the committed state OFF and open permission,
        // exactly like the QS tile (v1.9.3 state sync).
        if (on && !Settings.canDrawOverlays(this)) {
            store.setOverlayOnCommit(false);
            refreshOverlayToggles();
            OverlayTileService.requestUpdate(this);
            toast("Grant overlay permission");
            openSettingsIntent(new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())),
                    "Could not open overlay permission");
            showTab(tab, false);
            return;
        }
        // Commit BEFORE service start/stop + tile refresh so every
        // reader (tile service, OverlayService, fresh process)
        // sees the same value immediately.
        store.setOverlayOnCommit(on);
        refreshOverlayToggles();
        if (on) {
            OverlayService.start(this, false);
        } else {
            Battery b = new Battery(this);
            if (OverlayService.shouldRunChargeOnly(store, b))
                OverlayService.start(this, true); // labels removed there
            else OverlayService.stop(this);
        }
        OverlayTileService.requestUpdate(this);
        showTab(tab, false);
    }
    /** Manual mode pick. With Auto OFF this is the settled manual
     *  lock. With Auto ON it becomes a manual override: held until
     *  it expires or the trigger state changes, then Auto resumes. */
    void selectModeManually(Store.Mode m) {
        store.setCurrentMode(m.id);
        if (store.autoMode()) {
            store.setAutoOverride(m.id);
            DebugLog.log("MODE", "manual override " + m.id
                    + " (auto held until trigger change/expiry)");
        } else {
            store.clearAutoOverride();
        }
        // Overlay updates instantly, before the page rebuild.
        OverlayService.modeChangedNow();
        showTab(tab, false);
    }

    // ================= HOME (G Battery Cell, exact approved image) =================
    String remainingMahText(Battery b) {
        long counter = b.chargeCounterMah();
        long design = store.designMah();
        long remaining;
        if (counter != Long.MIN_VALUE && counter > 0 && counter <= design * 1.15) remaining = counter;
        else remaining = Math.round(Math.max(0, b.pct) * design / 100.0);
        return String.format(Locale.US, "%,d mAh of %,d mAh", remaining, design);
    }
    View homeDivider() {
        View d = new View(this);
        d.setBackgroundColor(Theme.BORDER_SOFT);
        LinearLayout.LayoutParams lp = Theme.full();
        lp.height = 1;
        lp.setMargins(0, Theme.dp(this, 4), 0, Theme.dp(this, 4));
        d.setLayoutParams(lp);
        return d;
    }
    LinearLayout heroStat(String label, TextView[] valOut, TextView[] subOut) {
        LinearLayout c = Theme.col(this);
        TextView l = Theme.text(this, label, 11, Theme.SUB, false);
        l.setSingleLine(true);
        c.addView(l);
        TextView v = Theme.text(this, "--", 15, Theme.TEXT, true);
        v.setSingleLine(true);
        Theme.margins(v, this, 0, 2, 0, 0);
        c.addView(v);
        valOut[0] = v;
        if (subOut != null) {
            TextView s = Theme.text(this, "", 10.5f, Theme.FAINT, false);
            s.setSingleLine(true);
            Theme.margins(s, this, 0, 1, 0, 0);
            c.addView(s);
            subOut[0] = s;
        }
        return c;
    }
    void buildHome(LinearLayout page) {
        // Broadcast location (owner: shown on Home, auto-updated
        // when app opened). Slim row, tap opens Broadcast Feed.
        LinearLayout locRow = Theme.row(this);
        locRow.setGravity(Gravity.CENTER_VERTICAL);
        locRow.setBackground(Theme.panel(this, Theme.PANEL, 14, 0));
        locRow.setPadding(Theme.dp(this, 12), Theme.dp(this, 8),
                Theme.dp(this, 12), Theme.dp(this, 8));
        homeLocationView = Theme.text(this, homeLocationText(),
                12.5f, Theme.SUB, false);
        homeLocationView.setSingleLine(true);
        homeLocationView.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        locRow.addView(homeLocationView, Theme.lpW(this, 1));
        TextView locChev = Theme.text(this, "\u203A", 18, Theme.FAINT, false);
        locRow.addView(locChev);
        locRow.setOnClickListener(v -> {
            if (!Broadcast.hasLocationPermission(this))
                requestBroadcastPermissions();
            else showSubPage("broadcast");
        });
        UiFactory.clickable(locRow, "Location, open Broadcast Feed");
        locRow.setForeground(UiFactory.rippleFg(this, 14));
        LinearLayout.LayoutParams locLp = Theme.full();
        locLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(locRow, locLp);
        Battery b = new Battery(this);
        sessions.observeSession(b);
        sessions.observeDaily(b);
        sessions.seedTodayFromSession(b);
        homePlugged = b.pluggedIn();
        homeBuiltAt = System.currentTimeMillis();
        boolean animate = !homeAnimatedOnce;
        List<View> stagger = new ArrayList<>();
        if (b.pluggedIn() && foreground) {
            Precise.noteReason("Home foreground plugged");
            Precise.ensure(this, store,
                    new java.util.HashSet<>(java.util.Arrays.asList(
                            "pd_protocol", "charger_live")), 15000, b);
        }

        // Setup banner (Phase 6): only when overlay permission is
        // missing, so the overlay switch never silently does nothing.
        if (!Settings.canDrawOverlays(this)) {
            LinearLayout banner = Theme.col(this);
            banner.setBackground(Theme.panel(this, Theme.WARN_BG, 16, Theme.WARN));
            banner.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                    Theme.dp(this, 14), Theme.dp(this, 12));
            banner.addView(Theme.text(this, "Overlay permission needed",
                    14.5f, Theme.WARN, true));
            TextView bannerSub = Theme.text(this,
                    "Grant \u201cDisplay over other apps\u201d so the "
                    + "status-bar overlay can show.", 12.5f, Theme.SUB, false);
            Theme.margins(bannerSub, this, 0, 3, 0, 10);
            banner.addView(bannerSub);
            TextView grant = Theme.pillButton(this, "Grant overlay permission",
                    true, v -> openSettingsIntent(new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())),
                            "Could not open overlay permission"));
            banner.addView(grant);
            LinearLayout.LayoutParams bannerLp = Theme.full();
            bannerLp.setMargins(0, 0, 0, Theme.dp(this, 12));
            page.addView(banner, bannerLp);
            stagger.add(banner);
        }

        // ---- Smaller battery-cell hero: cell left, % centre, stats right ----
        LinearLayout hero = Theme.col(this);
        hero.setBackground(Theme.gradientPanel(this, Color.rgb(46, 32, 58), Color.rgb(29, 20, 42), 22));
        hero.setPadding(Theme.dp(this, 12), Theme.dp(this, 10), Theme.dp(this, 14), Theme.dp(this, 10));
        LinearLayout heroRow = Theme.row(this);
        cellView = new Theme.CellView(this);
        heroRow.addView(cellView, new LinearLayout.LayoutParams(Theme.dp(this, 82), Theme.dp(this, 118)));
        LinearLayout centre = Theme.col(this);
        homePct = Theme.text(this, animate ? "0%" : b.pct + "%", 30, Theme.TEXT, true);
        homePct.setSingleLine(true);
        centre.addView(homePct);
        homeState = Theme.text(this, b.pluggedIn() ? "Charging" : "Discharging", 13, Theme.ACCENT, true);
        homeState.setSingleLine(true);
        Theme.margins(homeState, this, 0, 3, 0, 0);
        centre.addView(homeState);
        homeEta = Theme.text(this, "", 11, Theme.SUB, false);
        homeEta.setSingleLine(true);
        Theme.margins(homeEta, this, 0, 3, 0, 0);
        centre.addView(homeEta);
        heroRow.addView(centre, Theme.lpW(this, 1));
        Theme.margins(centre, this, 10, 0, 6, 0);
        LinearLayout stats = Theme.col(this);
        TextView[] ref = new TextView[1], sub = new TextView[1];
        stats.addView(heroStat("Voltage", ref, null)); heroVolts = ref[0];
        stats.addView(homeDivider());
        stats.addView(heroStat("Temperature", ref, sub)); heroTemp = ref[0]; heroTempWord = sub[0];
        stats.addView(homeDivider());
        stats.addView(heroStat("Current", ref, sub)); heroCurrent = ref[0]; heroCurrentSub = sub[0];
        heroCurrent.setTextColor(Theme.ACCENT);
        stats.addView(homeDivider());
        stats.addView(heroStat("Power", ref, sub)); heroPower = ref[0]; heroPowerSub = sub[0];
        heroRow.addView(stats, Theme.lpW(this, 0.95f));
        hero.addView(heroRow);
        LinearLayout.LayoutParams heroLp = Theme.full();
        heroLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(hero, heroLp);
        stagger.add(hero);
        cellView.setState(b.pct, b.pluggedIn(), animate);
        if (animate && b.pct > 0) {
            countAnim = ValueAnimator.ofInt(0, b.pct);
            countAnim.setDuration(1200);
            countAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
            countAnim.addUpdateListener(a -> { if (homePct != null) homePct.setText(a.getAnimatedValue() + "%"); });
            countAnim.start();
        }

        // ---- ONE merged In / Out card (approved compact image) ----
        LinearLayout cdHead = Theme.row(this);
        cdHead.addView(Theme.text(this, "Charging / Discharging", 14.5f, Theme.TEXT, true), Theme.lpW(this, 1));
        homeLive = Theme.text(this, "● Live", 10.5f, Theme.ACCENT_DIS, false);
        homeLive.setSingleLine(true);
        cdHead.addView(homeLive);
        Theme.margins(cdHead, this, 0, 0, 0, 7);
        page.addView(cdHead);
        LinearLayout merged = Theme.row(this);
        merged.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 18, 0));
        merged.setPadding(Theme.dp(this, 12), Theme.dp(this, 10), Theme.dp(this, 12), Theme.dp(this, 10));
        TextView[][] chgRefs = new TextView[3][1], disRefs = new TextView[3][1];
        merged.addView(stateCard(true, chgRefs), Theme.lpW(this, 1));
        View divider = new View(this);
        divider.setBackgroundColor(Theme.BORDER_SOFT);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT);
        divLp.setMargins(Theme.dp(this, 10), Theme.dp(this, 2), Theme.dp(this, 10), Theme.dp(this, 2));
        merged.addView(divider, divLp);
        merged.addView(stateCard(false, disRefs), Theme.lpW(this, 1));
        cardChgVal = chgRefs[0][0]; cardChgSub = chgRefs[1][0]; cardChgFoot = chgRefs[2][0];
        cardDisVal = disRefs[0][0]; cardDisSub = disRefs[1][0]; cardDisFoot = disRefs[2][0];
        LinearLayout.LayoutParams mergedLp = Theme.full();
        mergedLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(merged, mergedLp);
        stagger.add(merged);

        // ---- Full state detail ----
        LinearLayout detail = Theme.col(this);
        detail.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 20, 0));
        detail.setPadding(Theme.dp(this, 12), Theme.dp(this, 10), Theme.dp(this, 12), Theme.dp(this, 10));
        LinearLayout dHead = Theme.row(this);
        dHead.addView(Theme.text(this, "Detail", 14.5f, Theme.TEXT, true), Theme.lpW(this, 1));
        detailBadge = Theme.text(this, b.pluggedIn() ? "Charging" : "Discharging", 10.5f, Theme.ACCENT, true);
        detailBadge.setBackground(Theme.panel(this, Theme.withAlpha(Theme.ACCENT, 44), 999, 0));
        detailBadge.setPadding(Theme.dp(this, 9), Theme.dp(this, 3), Theme.dp(this, 9), Theme.dp(this, 3));
        dHead.addView(detailBadge);
        detail.addView(dHead);
        detailHost = Theme.col(this);
        detail.addView(detailHost);
        LinearLayout.LayoutParams dLp = Theme.full();
        dLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(detail, dLp);
        stagger.add(detail);

        // ---- Charger Data Check: smallest slim row, NO data on Home,
        // no adapter reading until tapped inside (owner rule) ----
        LinearLayout chargerRow = Theme.row(this);
        chargerRow.setGravity(Gravity.CENTER_VERTICAL);
        chargerRow.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 14, 0));
        chargerRow.setPadding(Theme.dp(this, 12), Theme.dp(this, 7),
                Theme.dp(this, 12), Theme.dp(this, 7));
        Theme.IconView plugIcon = new Theme.IconView(this, "bolt", Theme.ACCENT);
        chargerRow.addView(plugIcon, new LinearLayout.LayoutParams(Theme.dp(this, 16), Theme.dp(this, 16)));
        TextView chargerTitle = Theme.text(this, "Charger Data Check (Root Mode)", 13, Theme.TEXT, false);
        chargerTitle.setSingleLine(true);
        Theme.margins(chargerTitle, this, 9, 0, 0, 0);
        chargerRow.addView(chargerTitle, Theme.lpW(this, 1));
        chargerRow.addView(Theme.text(this, "›", 18, Theme.FAINT, false));
        chargerRow.setOnClickListener(v -> { chargerDeepRequested = false; showSubPage("charger"); });
        UiFactory.clickable(chargerRow, "Charger Data Check (Root Mode)");
        chargerRow.setForeground(UiFactory.rippleFg(this, 14));
        LinearLayout.LayoutParams chargerLp = Theme.full();
        chargerLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(chargerRow, chargerLp);
        stagger.add(chargerRow);

        // ---- Today: TEXT ONLY (owner: no graph), rows exactly as
        // approved images: Charged/Used/Net mAh+Wh, Avg charge and
        // Avg discharge mA+W+Wh with Peak mA+W. ----
        LinearLayout tHead = Theme.row(this);
        LinearLayout tTitles = Theme.col(this);
        tTitles.addView(Theme.text(this, "Today", 14.5f, Theme.TEXT, true));
        String date = new java.text.SimpleDateFormat("EEE, d MMM \u00b7 00:00 \u2013 HH:mm", Locale.US)
                .format(new java.util.Date());
        TextView tDate = Theme.text(this, date, 11, Theme.FAINT, false);
        Theme.margins(tDate, this, 0, 2, 0, 0);
        tTitles.addView(tDate);
        tHead.addView(tTitles, Theme.lpW(this, 1));
        Theme.margins(tHead, this, 0, 0, 0, 9);
        page.addView(tHead);
        LinearLayout today = Theme.col(this);
        today.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 20, 0));
        today.setPadding(Theme.dp(this, 14), Theme.dp(this, 6),
                Theme.dp(this, 14), Theme.dp(this, 6));
        TextView[] refIn = new TextView[1], refOut = new TextView[1],
                refNet = new TextView[1], refAvg = new TextView[1],
                refAvgDis = new TextView[1];
        today.addView(todayTextRow("Charged today", refIn, Theme.ACCENT_CHG));
        today.addView(homeDivider());
        today.addView(todayTextRow("Used today", refOut, Theme.ACCENT_DIS));
        today.addView(homeDivider());
        today.addView(todayTextRow("Net", refNet, Theme.ACCENT_DIS));
        today.addView(homeDivider());
        today.addView(todayTextRow("Avg charge", refAvg, Theme.ACCENT_CHG));
        today.addView(homeDivider());
        today.addView(todayTextRow("Avg discharge", refAvgDis, Theme.ACCENT_DIS));
        todayTotalIn = refIn[0]; todayTotalOut = refOut[0];
        todayNet = refNet[0]; todayAvg = refAvg[0]; todayAvgDis = refAvgDis[0];
        LinearLayout.LayoutParams todayLp = Theme.full();
        todayLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(today, todayLp);
        stagger.add(today);

        // ---- Battery health ----
        LinearLayout hHead = Theme.row(this);
        hHead.addView(Theme.text(this, "Battery health", 14.5f, Theme.TEXT, true), Theme.lpW(this, 1));
        healthHeadPct = Theme.text(this, "—", 12.5f, Theme.ACCENT_DIS, true);
        hHead.addView(healthHeadPct);
        Theme.margins(hHead, this, 0, 0, 0, 9);
        page.addView(hHead);
        LinearLayout health = Theme.row(this);
        health.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 20, 0));
        health.setPadding(Theme.dp(this, 12), Theme.dp(this, 10), Theme.dp(this, 12), Theme.dp(this, 10));
        FrameLayout ringFrame = new FrameLayout(this);
        healthRing = new Theme.HealthRingView(this);
        ringFrame.addView(healthRing, new FrameLayout.LayoutParams(Theme.dp(this, 76), Theme.dp(this, 76)));
        LinearLayout ringCentre = Theme.col(this);
        ringCentre.setGravity(Gravity.CENTER_HORIZONTAL);
        healthValue = Theme.text(this, "—", 19, Theme.TEXT, true);
        healthValue.setGravity(Gravity.CENTER);
        ringCentre.addView(healthValue);
        TextView healthCap = Theme.text(this, "Health", 10.5f, Theme.FAINT, false);
        healthCap.setGravity(Gravity.CENTER);
        ringCentre.addView(healthCap);
        FrameLayout.LayoutParams rcLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcLp.gravity = Gravity.CENTER;
        ringFrame.addView(ringCentre, rcLp);
        health.addView(ringFrame, new LinearLayout.LayoutParams(Theme.dp(this, 80), Theme.dp(this, 80)));
        LinearLayout hStats = Theme.col(this);
        hStats.addView(healthRow("Actual capacity", ref)); healthActual = ref[0];
        hStats.addView(healthRow("Wear", ref)); healthWear = ref[0];
        hStats.addView(healthRow("Cycles", ref)); cyclesValue = ref[0];
        health.addView(hStats, Theme.lpW(this, 1));
        Theme.margins(hStats, this, 14, 0, 0, 0);
        LinearLayout.LayoutParams healthLp = Theme.full();
        healthLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        page.addView(health, healthLp);
        stagger.add(health);

        // ---- Session history ----
        LinearLayout sHead = Theme.row(this);
        sHead.addView(Theme.text(this, "Session history", 14.5f, Theme.TEXT, true), Theme.lpW(this, 1));
        sHead.addView(Theme.text(this, "See all  ›", 11.5f, Theme.SUB, false));
        Theme.margins(sHead, this, 0, 0, 0, 9);
        page.addView(sHead);
        LinearLayout hist = Theme.col(this);
        hist.setBackground(Theme.panel(this, Color.rgb(34, 26, 48), 20, 0));
        hist.setPadding(Theme.dp(this, 12), Theme.dp(this, 4), Theme.dp(this, 12), Theme.dp(this, 4));
        // current session first
        long curDelta = sessions.sessionMahDelta(b);
        boolean sessPlugged = sessions.sessionPlugged();
        hist.addView(sessionRow(sessPlugged,
                (sessPlugged ? "Charging" : "Discharging") + " · Now",
                "Started " + Sessions.startedText(sessions.sessionStartedAt())
                        + " · " + Battery.duration(sessions.sessionMinutes()),
                (curDelta > 0 ? "+" : "") + String.format(Locale.US, "%,d", curDelta) + " mAh",
                (sessPlugged ? "" : "-") + Battery.trim(sessions.avgWatts(), 1) + " W avg"));
        List<String> history = sessions.history();
        for (int i = 0; i < Math.min(6, history.size()); i++) {
            String line = history.get(i);
            boolean chg = line.startsWith("Charge");
            hist.addView(sessionRow(chg, chg ? "Charging" : "Discharging", line, "", "›"));
        }
        if (history.isEmpty()) {
            TextView none = Theme.text(this, "Completed sessions will appear here", 12, Theme.FAINT, false);
            Theme.margins(none, this, 0, 8, 0, 8);
            hist.addView(none);
        }
        page.addView(hist);
        stagger.add(hist);

        updateHomeValues(b, animate);
        if (animate) {
            homeAnimatedOnce = true;
            for (int i = 0; i < stagger.size(); i++) {
                View v = stagger.get(i);
                v.setAlpha(0f);
                v.setTranslationY(Theme.dp(this, 6));
                v.animate().alpha(1f).translationY(0)
                        .setStartDelay(i * 35L).setDuration(700).start();
            }
        }
    }
    LinearLayout stateCard(boolean charging, TextView[][] refs) {
        LinearLayout c = Theme.col(this);
        LinearLayout head = Theme.row(this);
        Theme.IconView icon = new Theme.IconView(this, charging ? "bolt" : "down",
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        head.addView(icon, new LinearLayout.LayoutParams(Theme.dp(this, 16), Theme.dp(this, 16)));
        TextView title = Theme.text(this, charging ? "IN" : "OUT", 12,
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS, true);
        Theme.margins(title, this, 5, 0, 0, 0);
        head.addView(title);
        c.addView(head);
        TextView state = Theme.text(this, charging ? "Charging" : "Discharging", 10.5f, Theme.FAINT, false);
        state.setSingleLine(true);
        Theme.margins(state, this, 21, 1, 0, 0);
        c.addView(state);
        TextView val = Theme.text(this, "-- mA", 20, charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS, true);
        val.setSingleLine(true);
        Theme.margins(val, this, 0, 7, 0, 0);
        c.addView(val);
        refs[0][0] = val;
        TextView sub = Theme.text(this, "--", 11, Theme.SUB, false);
        sub.setSingleLine(true);
        Theme.margins(sub, this, 0, 2, 0, 0);
        c.addView(sub);
        refs[1][0] = sub;
        TextView foot = Theme.text(this, "--", 10.5f, Theme.SUB, false);
        foot.setSingleLine(true);
        Theme.margins(foot, this, 0, 5, 0, 0);
        c.addView(foot);
        refs[2][0] = foot;
        return c;
    }
    /** 1 decimal under 10 mAh so fractional accumulation is visible
     *  within a minute; integer above. Pure/testable. */
    static String fmtMah(double v) {
        double a = Math.abs(v);
        return a < 10 ? String.format(Locale.US, "%.1f", v)
                : String.format(Locale.US, "%,d", Math.round(v));
    }
    LinearLayout todayTextRow(String label, TextView[] valOut, int accent) {
        LinearLayout r = Theme.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(this, 8), 0, Theme.dp(this, 8));
        TextView l = Theme.text(this, label, 13.5f, Theme.TEXT, false);
        l.setSingleLine(true);
        r.addView(l, Theme.lpW(this, 1));
        TextView v = Theme.text(this, "--", 13.5f, accent, true);
        v.setGravity(Gravity.END);
        v.setMaxLines(2);
        Theme.margins(v, this, 10, 0, 0, 0);
        r.addView(v);
        valOut[0] = v;
        return r;
    }
    LinearLayout healthRow(String label, TextView[] valOut) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        TextView l = Theme.text(this, label, 12, Theme.SUB, false);
        l.setSingleLine(true);
        r.addView(l, Theme.lpW(this, 1));
        TextView v = Theme.text(this, "--", 13, Theme.TEXT, true);
        v.setGravity(Gravity.END);
        v.setSingleLine(true);
        Theme.margins(v, this, 10, 0, 0, 0);
        r.addView(v);
        valOut[0] = v;
        return r;
    }
    LinearLayout sessionRow(boolean charging, String title, String sub, String right, String rightSub) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 6), 0, Theme.dp(this, 6));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Theme.panel(this,
                Theme.withAlpha(charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS, 70), 999, 0));
        Theme.IconView icon = new Theme.IconView(this, charging ? "bolt" : "down",
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Theme.dp(this, 17), Theme.dp(this, 17));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        r.addView(box, new LinearLayout.LayoutParams(Theme.dp(this, 30), Theme.dp(this, 30)));
        LinearLayout texts = Theme.col(this);
        TextView t = Theme.text(this, title, 12.5f, Theme.TEXT, true);
        t.setSingleLine(true);
        texts.addView(t);
        TextView s = Theme.text(this, sub, 11, Theme.FAINT, false);
        s.setMaxLines(2);
        Theme.margins(s, this, 0, 2, 0, 0);
        texts.addView(s);
        r.addView(texts, Theme.lpW(this, 1));
        Theme.margins(texts, this, 10, 0, 8, 0);
        LinearLayout rightCol = Theme.col(this);
        TextView rv = Theme.text(this, right, 12.5f,
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS, true);
        rv.setGravity(Gravity.END);
        rv.setSingleLine(true);
        rightCol.addView(rv);
        TextView rs = Theme.text(this, rightSub, 10.5f, Theme.FAINT, false);
        rs.setGravity(Gravity.END);
        rs.setSingleLine(true);
        rightCol.addView(rs);
        r.addView(rightCol);
        return r;
    }
    void populateDetail(Battery b) {
        if (detailHost == null) return;
        detailHost.removeAllViews();
        detailBadge.setText(b.pluggedIn() ? "Charging" : "Discharging");
        kv(detailHost, "Remaining", remainingMahText(b));
        if (b.pluggedIn()) {
            kv(detailHost, "Charging", b.chargingLine());
            String pd = Precise.pd();
            String live = Precise.value("charger_live");
            String pdPart = pd != null && (pd.startsWith("PD") || pd.startsWith("Charger")) ? pd
                    : store.preciseGranted() ? "No PD contract reported"
                    : !store.shizukuEnabled() ? "Shizuku off · Root not granted"
                    : "Grant Shizuku/Root for PD PPS";
            // Live charger V/A/W (never max) shown distinct from the
            // PD protocol / Charger max contract value.
            kv(detailHost, "Charger", live.isEmpty() ? pdPart
                    : live + " live · " + pdPart);
            kv(detailHost, "Battery", b.voltAmp() + " · " + b.power());
            long e80 = sessions.etaMinutes(b, 80), e100 = sessions.etaMinutes(b, 100);
            kv(detailHost, "ETA 80%", b.pct >= 80 ? "Reached" : e80 < 0 ? "--" : Battery.duration(e80));
            kv(detailHost, "ETA 100%", b.pct >= 100 ? "Reached"
                    : e100 < 0 ? "--" : Battery.duration(e100));
            double speed = sessions.chargePctPerMin(b);
            kv(detailHost, "Speed", b.pct >= 100 ? "0 %/min · Full"
                    : Double.isNaN(speed) ? "measuring" : Battery.trim(speed, 2) + " %/min");
            kv(detailHost, "Elapsed", Battery.duration(sessions.sessionMinutes()));
            kv(detailHost, "Avg / Peak", Battery.trim(sessions.avgWatts(), 1) + " W / "
                    + Battery.trim(sessions.peakWatts(true), 1) + " W");
            kv(detailHost, "mAh added", "+" + Math.max(0, sessions.sessionMahDelta(b)) + " mAh");
            kv(detailHost, "Bypass", b.bypass() ? "On" : "Off");
            kv(detailHost, "Temperature", Battery.trim(b.tempC(), 1) + " °C");
        } else {
            kv(detailHost, "Battery", b.voltAmp() + " · " + b.power());
            double drain = sessions.drainPerHour(b);
            kv(detailHost, "Drain", Double.isNaN(drain) ? "measuring" : Battery.trim(drain, 1) + " %/h");
            long e20 = sessions.etaMinutes(b, 20), e0 = sessions.etaMinutes(b, 0);
            kv(detailHost, "ETA 20%", b.pct <= 20 ? "Already below" : e20 < 0 ? "--" : Battery.duration(e20));
            kv(detailHost, "ETA empty", e0 < 0 ? "--" : Battery.duration(e0));
            kv(detailHost, "Screen-on", Battery.duration(sessions.screenOnMinutes()));
            kv(detailHost, "Avg / Peak", "-" + Battery.trim(sessions.avgWatts(), 1) + " W / -"
                    + Battery.trim(sessions.peakWatts(false), 1) + " W");
            kv(detailHost, "mAh used", Math.min(0, sessions.sessionMahDelta(b)) + " mAh");
            kv(detailHost, "Elapsed", Battery.duration(sessions.sessionMinutes()));
            kv(detailHost, "Temperature", Battery.trim(b.tempC(), 1) + " °C");
        }
    }
    void updateHomeLive() {
        if (cellView == null || !"home".equals(tab)) return;
        Battery b = new Battery(this);
        sessions.observeSession(b);
        sessions.observeDaily(b);
        sessions.seedTodayFromSession(b);
        if (b.pluggedIn() != homePlugged) {
            homePlugged = b.pluggedIn();
            applyAccent(b.pluggedIn(), true);
            return;
        }
        homePct.setText(b.pct + "%");
        updateHomeValues(b, false);
    }
    void updateHomeValues(Battery b, boolean animateGraph) {
        if (cellView == null) return;
        cellView.setState(b.pct, b.pluggedIn(), false);
        homeState.setText(b.pluggedIn() ? (b.pct >= 100 ? "Full" : "Charging") : "Discharging");
        homeBuiltAt = System.currentTimeMillis();
        long etaFull = sessions.etaMinutes(b, 100);
        long etaEmpty = sessions.etaMinutes(b, 0);
        homeEta.setText(b.pluggedIn()
                ? (b.pct >= 100 ? "Fully charged" : b.bypass() ? "Bypass charging" : etaFull >= 0 ? "~ " + Battery.duration(etaFull) + " to full" : "measuring")
                : (etaEmpty >= 0 ? "~ " + Battery.duration(etaEmpty) + " left" : "measuring"));
        double amps = b.amps();
        heroVolts.setText(Battery.trim(b.volts(), 2) + " V");
        heroTemp.setText(Battery.trim(b.tempC(), 1) + " °C");
        heroTempWord.setText(b.tempC() >= 42 ? "Warm" : b.tempC() >= 36 ? "Mild" : "Cool");
        heroTempWord.setTextColor(b.tempC() >= 42 ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        heroCurrent.setText(Double.isNaN(amps) ? "-- mA"
                : (amps >= 0 ? "+" : "-") + String.format(Locale.US, "%,d", Math.round(Math.abs(amps) * 1000)) + " mA");
        heroCurrentSub.setText(b.pluggedIn() ? "In · " + b.plugName() : "Out · On battery");
        heroPower.setText(Double.isNaN(b.watts()) ? "-- W" : Battery.trim(b.watts(), 1) + " W");
        String pd = Precise.pd();
        heroPowerSub.setEllipsize(null);
        heroPowerSub.setText(b.pluggedIn()
                ? (pd != null && (pd.startsWith("PD") || pd.startsWith("Charger")) ? pd : "Battery-side")
                : "Discharge");
        if (modelSub != null) try {
            String an = Precise.value("adapter_name"), aid = Precise.value("adapter_id");
            String amax = Precise.value("adapter_max");
            String who = !an.isEmpty() ? an : !aid.isEmpty() ? "Adapter " + aid : "";
            modelSub.setText(homeSubtitle(store.designMah(), b.pluggedIn(),
                    who, amax, store.rootEnabled(), store.rootGrantedHint()));
        } catch (Throwable t) { DebugLog.error("homeSubtitle", t); }
        if (chipModeView != null) chipModeView.setText(store.currentMode().name
                + (store.autoMode() ? " · Auto" : " · Manual"));
        homeLive.setText("● Live · " + new java.text.SimpleDateFormat("HH:mm", Locale.US)
                .format(new java.util.Date()));

        double[] t = sessions.today();
        String curMa = Double.isNaN(amps) ? "-- mA"
                : String.format(Locale.US, "%,d", Math.round(Math.abs(amps) * 1000)) + " mA";
        cardChgVal.setText(b.pluggedIn() ? "+" + curMa : "0 mA");
        cardChgSub.setText(b.pluggedIn() ? Battery.trim(b.volts(), 2) + " V · " + b.power()
                : "Not charging");
        cardChgFoot.setText("In " + String.format(Locale.US, "%,d", Math.round(t[0]))
                + " mAh · " + Battery.trim(t[1], 1) + " Wh ↑");
        cardDisVal.setText(!b.pluggedIn() ? "-" + curMa : "0 mA");
        cardDisSub.setText(!b.pluggedIn() ? Battery.trim(b.volts(), 2) + " V · " + b.power()
                : "On charger");
        cardDisFoot.setText("Out " + String.format(Locale.US, "%,d", Math.round(t[2]))
                + " mAh · " + Battery.trim(t[3], 1) + " Wh ↓");

        populateDetail(b);

        if (todayTotalIn == null || todayTotalOut == null || todayNet == null
                || todayAvg == null || todayAvgDis == null) return;
        for (int i = 0; i < t.length; i++) t[i] = Sessions.finite(t[i]);
        todayTotalIn.setText(fmtMah(t[0]) + " mAh\n"
                + String.format(Locale.US, "%.1f Wh", t[1]));
        todayTotalOut.setText(fmtMah(t[2]) + " mAh\n"
                + String.format(Locale.US, "%.1f Wh", t[3]));
        double netMah = t[0] - t[2], netWh = t[1] - t[3];
        todayNet.setText((netMah >= 0 ? "+" : "-") + fmtMah(Math.abs(netMah))
                + " mAh\n" + String.format(Locale.US, "%s%.1f Wh",
                netWh >= 0 ? "+" : "-", Math.abs(netWh)));
        double[] st = sessions.todayStats();
        todayAvg.setText(String.format(Locale.US,
                "%,d mA \u00b7 %.1f W \u00b7 %.1f Wh\nPeak %,.0f mA \u00b7 %.1f W",
                Math.round(st[0]), st[2], t[1], st[1], st[3]));
        todayAvgDis.setText(String.format(Locale.US,
                "%,d mA \u00b7 %.1f W \u00b7 %.1f Wh\nPeak %,.0f mA \u00b7 %.1f W",
                Math.round(st[4]), st[6], t[3], st[5], st[7]));

        int hp = sessions.healthPct();
        int actual = sessions.actualMah();
        healthRing.setPct(hp);
        healthValue.setText(hp < 0 ? "—" : hp + "%");
        healthHeadPct.setText(hp < 0 ? "Measuring" : "🍃 " + hp + "%");
        healthActual.setText(actual < 0 ? "Measuring / " + store.designMah() + " mAh"
                : String.format(Locale.US, "%,d mAh", actual) + " / " + store.designMah());
        healthWear.setText(hp < 0 ? "--" : Math.max(0, 100 - hp) + "% loss");
        cyclesValue.setText(b.cycles >= 0 ? String.valueOf(b.cycles) : "--");
    }

    FrameLayout iconBadge(String kind) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        Theme.IconView icon = new Theme.IconView(this, kind, Theme.SUB);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Theme.dp(this, 16), Theme.dp(this, 16));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        box.setLayoutParams(new LinearLayout.LayoutParams(Theme.dp(this, 32), Theme.dp(this, 32)));
        return box;
    }
    LinearLayout.LayoutParams tileLp(boolean first) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (first) p.setMargins(0, 0, Theme.dp(this, 12), 0);
        return p;
    }
    LinearLayout tile(String iconKind, String value, String label) {
        LinearLayout c = Theme.row(this);
        c.setBackground(Theme.panel(this, Theme.PANEL, 22, 0));
        c.setPadding(Theme.dp(this, 12), Theme.dp(this, 12), Theme.dp(this, 10), Theme.dp(this, 12));
        c.addView(iconBadge(iconKind));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 9, 0, 0, 0);
        float sp = value.length() > 9 ? 13.5f : value.length() > 6 ? 15f : 16.5f;
        TextView v = Theme.text(this, value, sp, Theme.TEXT, true);
        v.setSingleLine(true);
        if ("Shizuku".equals(label)) shizukuStatusView = v;
        else if ("Precise reading test".equals(label)) shizukuDiagView = v;
        texts.addView(v);
        TextView l = Theme.text(this, label, 11, Theme.SUB, false);
        l.setSingleLine(true);
        texts.addView(l);
        c.addView(texts, Theme.lpW(this, 1));
        return c;
    }

    // ================= MODES =================
    // Modes page = approved image: active-mode hero with that mode's adjust
    // options (font/opacity/outline/shadow/refresh/position), no label
    // chips; Other modes rows each with an Adjust button; Auto/Manual and
    // add-mode retained; overflow menu retained (hero dots + row dots).
    String modeIconKind(Store.Mode m) {
        switch (m.type) {
            case "landscape": return "image";
            case "charging": return "bolt";
            case "gaming": return "game";
            case "custom": return "sliders";
            default: return "spark";
        }
    }
    String modeDescriptor(Store.Mode m, Battery b) {
        switch (m.type) {
            case "normal": return "Everyday · Auto";
            case "landscape": return "Wide layout · Auto";
            case "charging": return b.pluggedIn() ? b.chargingLine()
                    : "Plugged in · ask 5s";
            case "gaming": return "Performance · Auto";
            default: return "Custom · " + m.trigger;
        }
    }
    void saveModeStyleLive(Store.Mode m) {
        store.saveModes(); // per-mode: only this mode changes
        OverlayService.refreshNow();
        if (m.id.equals(editModeId)) updatePreview();
    }
    LinearLayout heroTile() {
        LinearLayout t = Theme.col(this);
        t.setBackground(Theme.panel(this, Color.argb(150, 33, 26, 46), 18,
                Theme.BORDER_SOFT));
        t.setPadding(Theme.dp(this, 13), Theme.dp(this, 11),
                Theme.dp(this, 13), Theme.dp(this, 9));
        t.setMinimumHeight(Theme.dp(this, 92));
        return t;
    }
    LinearLayout heroTileHead(String iconKind, String title) {
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (iconKind != null) {
            Theme.IconView icon = new Theme.IconView(this, iconKind, Theme.ACCENT);
            head.addView(icon, new LinearLayout.LayoutParams(
                    Theme.dp(this, 19), Theme.dp(this, 19)));
            Theme.margins(icon, this, 0, 0, 7, 0);
        }
        TextView t = Theme.text(this, title, 14.5f, Theme.TEXT, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(t, Theme.lpW(this, 1));
        return head;
    }
    TextView heroTileValue(String value) {
        TextView v = Theme.text(this, value, 12.5f, Theme.SUB, false);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Theme.margins(v, this, 26, 3, 0, 0);
        return v;
    }
    SeekBar heroSlider(int progress, int max) {
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(Math.max(0, Math.min(max, progress)));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        bar.setPadding(0, Theme.dp(this, 5), 0, 0);
        return bar;
    }
    LinearLayout heroTileRow(View left, View right) {
        LinearLayout row = Theme.row(this);
        row.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams llp = Theme.lpW(this, 1);
        llp.setMargins(0, 0, Theme.dp(this, 10), 0);
        row.addView(left, llp);
        row.addView(right, Theme.lpW(this, 1));
        Theme.margins(row, this, 0, 10, 0, 0);
        return row;
    }
    void buildModes(LinearLayout page) {
        Battery b = new Battery(this);
        Store.Mode active = store.currentMode();

        // Header (image): back circle, Modes + subtitle, overflow circle.
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(this);
        back.setBackground(Theme.panel(this, Theme.PANEL, 999, Theme.BORDER_SOFT));
        Theme.IconView backIcon = new Theme.IconView(this, "left", Theme.TEXT);
        FrameLayout.LayoutParams bip = new FrameLayout.LayoutParams(
                Theme.dp(this, 20), Theme.dp(this, 20));
        bip.gravity = Gravity.CENTER;
        back.addView(backIcon, bip);
        back.setOnClickListener(v -> showTab("home", true));
        UiFactory.clickable(back, "Back to Home");
        back.setBackground(UiFactory.rippleBg(this, Theme.PANEL, 999, Theme.BORDER_SOFT));
        head.addView(back, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));
        LinearLayout titles = Theme.col(this);
        Theme.margins(titles, this, 13, 0, 8, 0);
        titles.addView(Theme.text(this, "Modes", 25, Theme.TEXT, true));
        TextView subtitle = Theme.text(this, "Personalize how your display feels",
                12.5f, Theme.SUB, false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Theme.margins(subtitle, this, 0, 2, 0, 0);
        titles.addView(subtitle);
        head.addView(titles, Theme.lpW(this, 1));
        FrameLayout dotsBox = new FrameLayout(this);
        dotsBox.setBackground(Theme.panel(this, Theme.PANEL, 999, Theme.BORDER_SOFT));
        Theme.IconView dotsIcon = new Theme.IconView(this, "dotsv", Theme.TEXT);
        FrameLayout.LayoutParams dip = new FrameLayout.LayoutParams(
                Theme.dp(this, 20), Theme.dp(this, 20));
        dip.gravity = Gravity.CENTER;
        dotsBox.addView(dotsIcon, dip);
        dotsBox.setOnClickListener(v -> modeMenu(v, active));
        UiFactory.clickable(dotsBox, active.name + " mode options");
        dotsBox.setBackground(UiFactory.rippleBg(this, Theme.PANEL, 999, Theme.BORDER_SOFT));
        head.addView(dotsBox, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));
        Theme.margins(head, this, 0, 2, 0, 14);
        page.addView(head);

        // Active hero: gradient plum card, mint border, adjust tiles inside.
        LinearLayout hero = Theme.col(this);
        android.graphics.drawable.GradientDrawable heroBg =
                Theme.gradientPanel(this, Color.rgb(62, 44, 84), Color.rgb(35, 24, 52), 26);
        heroBg.setStroke(Math.max(1, Theme.dp(this, 1)), Theme.withAlpha(Theme.ACCENT, 150));
        hero.setBackground(heroBg);
        hero.setPadding(Theme.dp(this, 15), Theme.dp(this, 15),
                Theme.dp(this, 15), Theme.dp(this, 15));
        Theme.margins(hero, this, 0, 0, 0, 16);

        LinearLayout heroHead = Theme.row(this);
        heroHead.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout sparkBox = new FrameLayout(this);
        sparkBox.setBackground(Theme.panel(this, Theme.ACCENT, 999, 0));
        Theme.IconView spark = new Theme.IconView(this, modeIconKind(active), Theme.DARK);
        FrameLayout.LayoutParams sip = new FrameLayout.LayoutParams(
                Theme.dp(this, 27), Theme.dp(this, 27));
        sip.gravity = Gravity.CENTER;
        sparkBox.addView(spark, sip);
        heroHead.addView(sparkBox, new LinearLayout.LayoutParams(
                Theme.dp(this, 54), Theme.dp(this, 54)));
        LinearLayout heroTitles = Theme.col(this);
        Theme.margins(heroTitles, this, 13, 0, 8, 0);
        TextView heroName = Theme.text(this, active.name, 23, Theme.TEXT, true);
        heroName.setSingleLine(true);
        heroName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroTitles.addView(heroName);
        TextView heroSub = Theme.text(this, "Active now · "
                + modeDescriptor(active, b) + " · " + active.shownCount() + " labels",
                11.5f, Theme.SUB, false);
        heroSub.setSingleLine(true);
        heroSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Theme.margins(heroSub, this, 0, 3, 0, 0);
        heroTitles.addView(heroSub);
        heroHead.addView(heroTitles, Theme.lpW(this, 1));
        TextView activePill = Theme.text(this, "● ACTIVE", 10.5f, Theme.DARK, true);
        activePill.setSingleLine(true);
        activePill.setBackground(Theme.panel(this, Theme.ACCENT, 999, 0));
        activePill.setPadding(Theme.dp(this, 9), Theme.dp(this, 5),
                Theme.dp(this, 9), Theme.dp(this, 5));
        heroHead.addView(activePill);
        Theme.ToggleView ovToggle = Theme.toggle(this, store.overlayOn());
        modesOverlayToggle = ovToggle;
        ovToggle.setContentDescription("Overlay");
        Theme.margins(ovToggle, this, 9, 0, 0, 0);
        ovToggle.setOnCheckedChangeListener((v, on) -> setOverlay(on));
        heroHead.addView(ovToggle);
        hero.addView(heroHead);

        // Tiles row 1: Font | Opacity
        LinearLayout fontTile = heroTile();
        LinearLayout fontHead = Theme.row(this);
        fontHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView aa = Theme.text(this, "Aa", 16, Theme.ACCENT, true);
        fontHead.addView(aa);
        Theme.margins(aa, this, 0, 0, 7, 0);
        fontHead.addView(Theme.text(this, "Font", 14.5f, Theme.TEXT, false), Theme.lpW(this, 1));
        TextView fontChev = Theme.text(this, "›", 20, Theme.FAINT, false);
        fontHead.addView(fontChev);
        fontTile.addView(fontHead);
        fontTile.addView(heroTileValue(active.font));
        fontTile.setOnClickListener(v -> {
            String[] fonts = {"Mono", "Default", "Condensed", "Rounded", "Serif", "Bold"};
            new AlertDialog.Builder(this).setTitle("Font · " + active.name + " only")
                    .setItems(fonts, (d, w) -> {
                        active.font = fonts[w];
                        saveModeStyleLive(active);
                        showTab(tab, false);
                    }).show();
        });
        LinearLayout opacityTile = heroTile();
        opacityTile.addView(heroTileHead("opacity", "Opacity"));
        TextView opacityVal = heroTileValue(active.opacity + "%");
        opacityTile.addView(opacityVal);
        SeekBar opacityBar = heroSlider(active.opacity, 100);
        opacityBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                opacityVal.setText(p + "%");
                if (fromUser) { active.opacity = Math.max(5, p); saveModeStyleLive(active); }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        opacityTile.addView(opacityBar, Theme.full());
        hero.addView(heroTileRow(fontTile, opacityTile));

        // Tiles row 2: Outline | Shadow (strength sliders, 0 = off)
        LinearLayout outlineTile = heroTile();
        outlineTile.addView(heroTileHead("outline", "Outline"));
        int outlineEff = active.outlineOn ? active.outlineStrength : 0;
        TextView outlineVal = heroTileValue(outlineEff == 0 ? "Off" : outlineEff + "%");
        outlineTile.addView(outlineVal);
        SeekBar outlineBar = heroSlider(outlineEff, 100);
        outlineBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                outlineVal.setText(p == 0 ? "Off" : p + "%");
                if (fromUser) {
                    active.outlineOn = p > 0;
                    if (p > 0) active.outlineStrength = p;
                    saveModeStyleLive(active);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        outlineTile.addView(outlineBar, Theme.full());
        LinearLayout shadowTile = heroTile();
        shadowTile.addView(heroTileHead("shadow", "Shadow"));
        int shadowEff = active.shadowOn ? active.shadowStrength : 0;
        TextView shadowVal = heroTileValue(shadowEff == 0 ? "Off"
                : shadowEff < 40 ? "Light" : shadowEff < 80 ? "Soft" : "Strong");
        shadowTile.addView(shadowVal);
        SeekBar shadowBar = heroSlider(shadowEff, 100);
        shadowBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                shadowVal.setText(p == 0 ? "Off" : p < 40 ? "Light" : p < 80 ? "Soft" : "Strong");
                if (fromUser) {
                    active.shadowOn = p > 0;
                    if (p > 0) active.shadowStrength = p;
                    saveModeStyleLive(active);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        shadowTile.addView(shadowBar, Theme.full());
        hero.addView(heroTileRow(outlineTile, shadowTile));

        // Tiles row 3: Refresh interval | Position
        // (Real per-mode update interval in seconds — never faked as Hz.)
        LinearLayout refreshTile = heroTile();
        refreshTile.addView(heroTileHead("refresh", "Refresh interval"));
        TextView refreshVal = heroTileValue(Battery.trim(active.intervalMs / 1000.0, 1) + " s");
        refreshTile.addView(refreshVal);
        LinearLayout refreshSeg = Theme.row(this);
        refreshSeg.setBackground(Theme.panel(this, Theme.PANEL3, 999, 0));
        refreshSeg.setPadding(Theme.dp(this, 3), Theme.dp(this, 3),
                Theme.dp(this, 3), Theme.dp(this, 3));
        Theme.margins(refreshSeg, this, 0, 7, 0, 0);
        for (int ms : new int[]{1000, 2000, 5000}) {
            TextView chip = Theme.pillButton(this, (ms / 1000) + "s",
                    active.intervalMs == ms, v -> {
                        active.intervalMs = ms;
                        saveModeStyleLive(active);
                        showTab(tab, false);
                    });
            chip.setTextSize(11.5f);
            chip.setPadding(Theme.dp(this, 4), Theme.dp(this, 5),
                    Theme.dp(this, 4), Theme.dp(this, 5));
            refreshSeg.addView(chip, Theme.lpW(this, 1));
        }
        refreshTile.addView(refreshSeg);
        LinearLayout positionTile = heroTile();
        LinearLayout posHead = heroTileHead("target", "Position");
        positionTile.addView(posHead);
        LinearLayout posBody = Theme.row(this);
        posBody.setGravity(Gravity.CENTER_VERTICAL);
        TextView posVal = heroTileValue("L " + active.leftX + " · R " + active.x + " · Y " + active.y);
        Theme.margins(posVal, this, 26, 3, 0, 0);
        posBody.addView(posVal, Theme.lpW(this, 1));
        // Mini phone with the overlay block at its right edge (image).
        FrameLayout phone = new FrameLayout(this);
        phone.setBackground(Theme.panel(this, Color.TRANSPARENT, 7, Theme.FAINT));
        View block = new View(this);
        block.setBackground(Theme.panel(this, Theme.ACCENT, 3, 0));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Theme.dp(this, 13), Theme.dp(this, 20));
        blp.gravity = Gravity.TOP | Gravity.END;
        blp.setMargins(0, Theme.dp(this, 4), Theme.dp(this, 3), 0);
        phone.addView(block, blp);
        posBody.addView(phone, new LinearLayout.LayoutParams(
                Theme.dp(this, 26), Theme.dp(this, 44)));
        TextView posChev = Theme.text(this, "›", 20, Theme.FAINT, false);
        Theme.margins(posChev, this, 5, 0, 0, 0);
        posBody.addView(posChev);
        positionTile.addView(posBody);
        positionTile.setOnClickListener(v -> openAdjustForMode(active));
        hero.addView(heroTileRow(refreshTile, positionTile));
        page.addView(hero);

        // Other modes header + Auto/Manual (image position)
        LinearLayout otherHead = Theme.row(this);
        otherHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout otherTitles = Theme.col(this);
        otherTitles.addView(Theme.text(this, "Other modes", 17, Theme.TEXT, true));
        TextView otherSub = Theme.text(this, "Tap Adjust to customize a mode",
                11.5f, Theme.SUB, false);
        otherSub.setSingleLine(true);
        otherSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Theme.margins(otherSub, this, 0, 2, 0, 0);
        otherTitles.addView(otherSub);
        otherHead.addView(otherTitles, Theme.lpW(this, 1));
        LinearLayout seg = Theme.row(this);
        seg.setBackground(Theme.panel(this, Theme.PANEL3, 999, Theme.BORDER_SOFT));
        seg.setPadding(Theme.dp(this, 3), Theme.dp(this, 3),
                Theme.dp(this, 3), Theme.dp(this, 3));
        TextView autoBtn = Theme.pillButton(this, "Auto", store.autoMode(), v -> {
            store.putBool("auto_mode", true);
            store.clearAutoOverride(); // releasing back to Auto
            OverlayService.autoCheckNow(); // switch now if trigger matches
            showTab(tab, false);
        });
        autoBtn.setTextSize(12.5f);
        seg.addView(autoBtn, Theme.lpW(this, 1));
        TextView manualBtn = Theme.pillButton(this, "Manual", !store.autoMode(), v -> {
            store.putBool("auto_mode", false);
            store.clearAutoOverride();
            showTab(tab, false);
        });
        manualBtn.setTextSize(12.5f);
        seg.addView(manualBtn, Theme.lpW(this, 1));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                Theme.dp(this, 152), ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.setMargins(Theme.dp(this, 10), 0, 0, 0);
        otherHead.addView(seg, segLp);
        Theme.margins(otherHead, this, 2, 0, 0, 12);
        page.addView(otherHead);

        for (Store.Mode m : store.modes) {
            if (m.id.equals(active.id)) continue;
            LinearLayout c = Theme.row(this);
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.setBackground(Theme.panel(this, Theme.PANEL, 20, Theme.BORDER_SOFT));
            c.setPadding(Theme.dp(this, 13), Theme.dp(this, 12),
                    Theme.dp(this, 13), Theme.dp(this, 12));
            Theme.margins(c, this, 0, 0, 0, 10);
            FrameLayout iconBox = new FrameLayout(this);
            iconBox.setBackground(Theme.panel(this, Theme.PANEL2, 999,
                    Theme.withAlpha(Theme.ACCENT, 90)));
            Theme.IconView icon = new Theme.IconView(this, modeIconKind(m), Theme.ACCENT);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                    Theme.dp(this, 24), Theme.dp(this, 24));
            ip.gravity = Gravity.CENTER;
            iconBox.addView(icon, ip);
            c.addView(iconBox, new LinearLayout.LayoutParams(
                    Theme.dp(this, 48), Theme.dp(this, 48)));
            LinearLayout titles2 = Theme.col(this);
            Theme.margins(titles2, this, 13, 0, 6, 0);
            TextView modeName = Theme.text(this, m.name, 16, Theme.TEXT, true);
            modeName.setSingleLine(true);
            modeName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titles2.addView(modeName);
            TextView subView = Theme.text(this, modeDescriptor(m, b)
                    + " · " + m.shownCount() + " labels", 11.5f, Theme.SUB, false);
            subView.setSingleLine(true);
            subView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            Theme.margins(subView, this, 0, 3, 0, 0);
            titles2.addView(subView);
            c.addView(titles2, Theme.lpW(this, 1));
            Theme.IconView dots = new Theme.IconView(this, "dotsv", Theme.FAINT);
            dots.setPadding(Theme.dp(this, 4), Theme.dp(this, 10),
                    Theme.dp(this, 4), Theme.dp(this, 10));
            dots.setOnClickListener(v -> modeMenu(v, m));
            UiFactory.clickable(dots, m.name + " mode options");
            dots.setForeground(UiFactory.rippleFg(this, 999));
            c.addView(dots, new LinearLayout.LayoutParams(
                    Theme.dp(this, 48), Theme.dp(this, 48)));
            TextView adjust = Theme.text(this, "Adjust  ›", 13.5f, Theme.ACCENT, true);
            adjust.setSingleLine(true);
            adjust.setGravity(Gravity.CENTER);
            adjust.setBackground(Theme.panel(this, Color.TRANSPARENT, 999, Theme.ACCENT));
            adjust.setPadding(Theme.dp(this, 15), Theme.dp(this, 9),
                    Theme.dp(this, 13), Theme.dp(this, 9));
            adjust.setOnClickListener(v -> openAdjustForMode(m));
            UiFactory.clickable(adjust, "Adjust " + m.name);
            adjust.setBackground(UiFactory.rippleBg(this,
                    Color.TRANSPARENT, 999, Theme.ACCENT));
            c.addView(adjust);
            c.setOnClickListener(v -> selectModeManually(m));
            UiFactory.clickable(c, m.name + " mode");
            c.setForeground(UiFactory.rippleFg(this, 20));
            page.addView(c);
        }
        // Add mode dashed row (image); no duplicate FAB on Modes.
        LinearLayout addRow = Theme.row(this);
        addRow.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable addBg =
                Theme.panel(this, Color.TRANSPARENT, 20, Theme.FAINT);
        addBg.setStroke(Math.max(1, Theme.dp(this, 1)), Theme.FAINT,
                Theme.dp(this, 5), Theme.dp(this, 4));
        addRow.setBackground(addBg);
        addRow.setPadding(Theme.dp(this, 14), Theme.dp(this, 15),
                Theme.dp(this, 14), Theme.dp(this, 15));
        FrameLayout plusBox = new FrameLayout(this);
        plusBox.setBackground(Theme.panel(this, Color.TRANSPARENT, 999, Theme.ACCENT));
        Theme.IconView plus = new Theme.IconView(this, "plus", Theme.ACCENT);
        FrameLayout.LayoutParams pip = new FrameLayout.LayoutParams(
                Theme.dp(this, 17), Theme.dp(this, 17));
        pip.gravity = Gravity.CENTER;
        plusBox.addView(plus, pip);
        addRow.addView(plusBox, new LinearLayout.LayoutParams(
                Theme.dp(this, 34), Theme.dp(this, 34)));
        TextView addLabel = Theme.text(this, "Add mode", 15, Theme.TEXT, true);
        Theme.margins(addLabel, this, 12, 0, 12, 0);
        addRow.addView(addLabel);
        TextView addSub = Theme.text(this, "Create a new profile", 12.5f, Theme.SUB, false);
        addSub.setSingleLine(true);
        addRow.addView(addSub);
        addRow.setOnClickListener(v -> addModeDialog());
        UiFactory.clickable(addRow, "Add mode");
        addRow.setForeground(UiFactory.rippleFg(this, 20));
        LinearLayout.LayoutParams addLp = Theme.full();
        addLp.setMargins(0, Theme.dp(this, 2), 0, Theme.dp(this, 10));
        page.addView(addRow, addLp);
    }
    void modeMenu(View anchor, Store.Mode m) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("Use");
        menu.getMenu().add("Labels");
        menu.getMenu().add("Adjust");
        menu.getMenu().add("Rename");
        menu.getMenu().add("Copy");
        if ("custom".equals(m.type)) {
            menu.getMenu().add("Trigger");
            menu.getMenu().add("Delete");
        }
        menu.setOnMenuItemClickListener(item -> {
            String t = item.getTitle().toString();
            switch (t) {
                case "Use":
                    selectModeManually(m); break;
                case "Labels":
                    editModeId = m.id; // portrait: chip/row select never rotates
                    showTab("labels", true); break;
                case "Adjust":
                    openAdjustForMode(m); break;
                case "Rename": renameMode(m); break;
                case "Copy": {
                    Store.Mode copy = m.copy("custom" + System.currentTimeMillis(), m.name + " copy");
                    store.modes.add(copy); store.saveModes(); showTab(tab, false); break; }
                case "Trigger": chooseTrigger(m); break;
                case "Delete":
                    store.modes.remove(m);
                    if (m.id.equals(store.currentModeId())) store.setCurrentMode("normal");
                    store.saveModes(); OverlayService.modeChangedNow();
                    showTab(tab, false); break;
            }
            return true;
        });
        menu.show();
    }
    LinearLayout.LayoutParams actLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p.setMargins(0, 0, Theme.dp(this, 7), 0);
        return p;
    }
    LinearLayout.LayoutParams actLpLast() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }
    TextView actionBtn(String label, View.OnClickListener click) {
        return Theme.smallButton(this, label, click);
    }
    void renameMode(Store.Mode m) {
        EditText input = new EditText(this);
        input.setText(m.name); input.setSelection(m.name.length());
        new AlertDialog.Builder(this).setTitle("Rename mode").setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) { m.name = name; store.saveModes(); showTab(tab, false); }
                }).setNegativeButton("Cancel", null).show();
    }
    void addModeDialog() {
        String[] options = {"From scratch", "Copy current mode"};
        new AlertDialog.Builder(this).setTitle("Add mode").setItems(options, (d, which) -> {
            Store.Mode m;
            if (which == 1) {
                m = store.currentMode().copy("custom" + System.currentTimeMillis(), "New mode");
            } else {
                m = new Store.Mode();
                m.id = "custom" + System.currentTimeMillis(); m.name = "New mode"; m.type = "custom";
                m.labels = new ArrayList<>(Arrays.asList("batt_pct", "batt_temp", "time"));
            }
            store.modes.add(m); store.saveModes();
            renameMode(m);
            showTab(tab, false);
        }).show();
    }
    void chooseTrigger(Store.Mode m) {
        String[] triggers = {"manual", "app", "landscape", "portrait", "charger",
                "battery_below", "battery_above"};
        String[] labels = {"Manual only", "Selected app opens", "Landscape", "Portrait",
                "Charger connected", "Battery below %", "Battery above %"};
        new AlertDialog.Builder(this).setTitle("Trigger for " + m.name)
                .setItems(labels, (d, which) -> {
                    m.trigger = triggers[which];
                    if ("app".equals(m.trigger) || m.trigger.startsWith("battery")) {
                        EditText input = new EditText(this);
                        input.setHint("app".equals(m.trigger) ? "Package name" : "Percent");
                        input.setText(m.triggerValue);
                        new AlertDialog.Builder(this).setTitle(labels[which]).setView(input)
                                .setPositiveButton("Save", (dd, w) -> {
                                    m.triggerValue = input.getText().toString().trim();
                                    store.saveModes(); showTab(tab, false);
                                }).setNegativeButton("Cancel", null).show();
                    } else { store.saveModes(); showTab(tab, false); }
                }).show();
    }

    // ================= LABELS (adjust + editor) =================
    Store.Mode editMode() {
        for (Store.Mode m : store.modes) if (m.id.equals(editModeId)) return m;
        return store.currentMode();
    }
    void saveEdit() {
        store.saveModes(); // per-mode style: only the edited mode changes
        OverlayService.refreshNow();
        updatePreview();
    }
    void updatePreview() {
        if (previewText == null) return;
        Battery b = new Battery(this);
        Store.Mode em = editMode();
        java.util.List<Metrics.Seg> segs = metrics.segments(em, b);
        java.util.List<Metrics.Seg> leftSegs = new ArrayList<>(),
                centerSegs = new ArrayList<>(), rightSegs = new ArrayList<>();
        for (Metrics.Seg seg : segs)
            (seg.group == Store.Mode.GROUP_LEFT ? leftSegs
             : seg.group == Store.Mode.GROUP_CENTER ? centerSegs
             : rightSegs).add(seg);
        String sep = Metrics.separator(em.spacing);
        String leftLine = Metrics.joinSegments(leftSegs, sep);
        String centerLine = Metrics.joinSegments(centerSegs, sep);
        String rightLine = Metrics.joinSegments(rightSegs, sep);
        String key = em.id + "|" + leftLine + "||" + centerLine + "||"
                + rightLine + "|" + LabelColors.signature(this, store, segs);
        if (!key.equals(lastPreviewKey)) {
            lastPreviewKey = key;
            if (previewLeftText != null) {
                previewLeftText.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                previewLeftText.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                previewLeftText.setText(leftSegs.isEmpty() ? ""
                        : LabelColors.spanned(this, store, leftSegs, sep));
            }
            if (previewCenterText != null) {
                previewCenterText.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                previewCenterText.setGravity(Gravity.CENTER);
                previewCenterText.setText(centerSegs.isEmpty() ? ""
                        : LabelColors.spanned(this, store, centerSegs, sep));
            }
            previewText.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            previewText.setTextDirection(View.TEXT_DIRECTION_LTR);
            previewText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            if (segs.isEmpty()) previewText.setText("(no visible labels)");
            else if (rightSegs.isEmpty()) previewText.setText("");
            else {
                android.text.SpannableStringBuilder spanned =
                        new android.text.SpannableStringBuilder("\u200e");
                spanned.append(LabelColors.spanned(this, store, rightSegs, sep));
                previewText.setText(spanned);
            }
        }
        for (OutlineTextView pv : new OutlineTextView[]{previewLeftText,
                previewCenterText, previewText}) {
            if (pv == null) continue;
            pv.setTextSize(Math.max(9, Math.min(18, em.textSize + 3)));
            pv.setTypeface(OverlayService.fontFor(em.font));
            pv.setLetterSpacing(em.letterSpacing);
            pv.setAlpha(TrafficAnimation.opacityAlpha(em.opacity)); // matches window alpha
            pv.setFx(em.outlineOn, em.outlineStrength,
                    em.shadowOn, em.shadowStrength);
            pv.invalidate();
        }
        if (xyText != null) xyText.setText("Left X " + em.leftX + " Y " + em.leftY
                + "   Center X " + (em.centerX > 0 ? em.centerX : 0)
                + " Y " + em.centerY
                + "   Right X " + em.x + " Y " + em.y);
    }
    /** Preview row: Left group at left, Right group at right (approved image). */
    LinearLayout previewRow(boolean white) {
        LinearLayout row = Theme.row(this);
        previewLeftText = new OutlineTextView(this);
        previewLeftText.setTextSize(13.5f);
        previewLeftText.setTextColor(white ? Color.WHITE : Theme.TEXT);
        previewLeftText.setSingleLine(true);
        previewLeftText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(previewLeftText, Theme.lpW(this, 1));
        previewCenterText = new OutlineTextView(this);
        previewCenterText.setTextSize(13.5f);
        previewCenterText.setTextColor(white ? Color.WHITE : Theme.TEXT);
        previewCenterText.setSingleLine(true);
        previewCenterText.setGravity(Gravity.CENTER);
        previewCenterText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(previewCenterText, Theme.lpW(this, 1.4f));
        previewText = new OutlineTextView(this);
        previewText.setTextSize(13.5f);
        previewText.setTextColor(white ? Color.WHITE : Theme.TEXT);
        previewText.setSingleLine(true);
        previewText.setEllipsize(android.text.TextUtils.TruncateAt.START);
        row.addView(previewText, Theme.lpW(this, 1));
        return row;
    }

    /** Editor row value: Network still shows its value here (with a hidden
     *  note) even though overlay/preview hide it below 30KB/s. */
    String editorValue(String id, Battery b, boolean granted) {
        Labels.Def def = Labels.BY_ID.get(id);
        if (def != null && def.precise) {
            if (!granted) return store.shizukuEnabled()
                    ? "Requires Shizuku/Root" : "Shizuku off · Root not granted";
            String pv = metrics.value(id, b);
            if (pv.isEmpty()) return "Reading\u2026 (" + Precise.sourceText() + ")";
            String reason = metrics.hiddenReason(id, b, pv);
            return reason != null ? pv + " \u00b7 " + reason : pv;
        }
        if ("lyrics".equals(id)) return Lyrics.editorStatus(this, store);
        String v = metrics.value(id, b);
        if ("network".equals(id)
                && !Battery.networkVisible(Battery.networkTotalBps()))
            v += " \u00b7 hidden <30KB/s";
        String reason = metrics.hiddenReason(id, b, v);
        if (reason != null) v += " \u00b7 " + reason;
        return v;
    }
    /** In-place Labels refresh: preview + row values/dim/switch-enabled only.
     *  Scroll, search text/focus, drag and switch state are untouched. */
    void updateLabelsLive() {
        if (!"labels".equals(tab) || labelListHost == null) return;
        updatePreview();
        Battery b = new Battery(this);
        boolean granted = store.preciseGranted();
        if (granted) {
            // ONE coalesced fetch for every precise editor row;
            // Metrics.value() itself never fetches per label.
            java.util.Set<String> preciseRows = new java.util.HashSet<>();
            for (String id : labelValueViews.keySet())
                if (Labels.isPrecise(id)) preciseRows.add(id);
            Precise.noteReason("Labels editor foreground");
            Precise.ensure(this, store, preciseRows, 10000, b);
        }
        Store.Mode m = editMode();
        for (Map.Entry<String, TextView> e : labelValueViews.entrySet()) {
            String id = e.getKey();
            Labels.Def def = Labels.BY_ID.get(id);
            if (def == null) continue;
            String value = editorValue(id, b, granted);
            TextView v = e.getValue();
            if (!value.equals(String.valueOf(v.getText()))) v.setText(value);
            boolean dimmed = def.precise && !granted;
            View row = labelRowViews.get(id);
            if (row != null) {
                float alpha = dimmed ? 0.45f : 1f;
                if (row.getAlpha() != alpha) row.setAlpha(alpha);
                row.setOnClickListener(dimmed ? x -> shizukuTap() : null);
            }
            Theme.ToggleView sw = labelSwitchViews.get(id);
            if (sw != null) sw.setEnabled(!dimmed || m.isShown(id));
        }
    }
    void updateSettingsShizukuLive() {
        if (shizukuStatusView != null) {
            String t = ShizukuHelper.statusText(this, store);
            if (!t.equals(String.valueOf(shizukuStatusView.getText()))) shizukuStatusView.setText(t);
        }
        if (shizukuDiagView != null) {
            String t = Precise.diagnostics(store);
            if (!t.equals(String.valueOf(shizukuDiagView.getText()))) shizukuDiagView.setText(t);
        }
    }
    /** Shizuku state changed: refresh visible state without rebuilding. */
    void refreshShizukuUiInPlace() {
        if ("labels".equals(tab)) updateLabelsLive();
        else if ("settings".equals(tab)) updateSettingsShizukuLive();
        else if ("home".equals(tab)) updateHomeLive();
    }
    /** Settings ACCESS switches: status subtitles + toggles in place. */
    void updateSettingsAccessLive() {
        if (settingsShizukuStatus != null) {
            String t = "Precise reading \u00b7 "
                    + ShizukuHelper.statusText(this, store);
            if (!t.equals(String.valueOf(settingsShizukuStatus.getText())))
                settingsShizukuStatus.setText(t);
        }
        if (settingsShizukuToggle != null
                && settingsShizukuToggle.isChecked() != store.shizukuEnabled())
            settingsShizukuToggle.setChecked(store.shizukuEnabled(), false);
        if (settingsRootStatus != null) {
            String t = RootHelper.usable(store)
                    ? "Granted \u00b7 precise reading"
                    : RootHelper.statusText(store) + " \u00b7 precise reading";
            if (!t.equals(String.valueOf(settingsRootStatus.getText())))
                settingsRootStatus.setText(t);
        }
        if (settingsRootToggle != null
                && settingsRootToggle.isChecked() != store.rootEnabled())
            settingsRootToggle.setChecked(store.rootEnabled(), false);
    }
    /** Master Shizuku switch (Settings ACCESS). OFF: no Shizuku calls, precise
     *  labels hide/dim (selections kept). ON: sync + grant flow if the
     *  binder is running but permission is not granted yet. */
    void setShizukuMaster(boolean on) {
        store.setShizukuEnabled(on);
        Precise.setMasterEnabled(on);
        ShizukuHelper.sync(store);
        updateSettingsAccessLive();
        updateSettingsShizukuLive();
        OverlayService.refreshNow();
        if (on && !ShizukuHelper.granted() && ShizukuHelper.ping()) {
            try { Shizuku.requestPermission(100); }
            catch (Throwable t) { toast("Could not request Shizuku permission"); }
        }
    }
    /** Root mode switch (Settings ACCESS). OFF: no root reads, precise
     *  falls back to Shizuku if ON; both OFF precise hidden/dimmed.
     *  ON with no grant: one request (never auto-prompt repeatedly). */
    void setRootMaster(boolean on) {
        store.setRootEnabled(on);
        Precise.setMasterEnabled(store.shizukuEnabled()); // drop cache if gated out
        updateSettingsAccessLive();
        updateSettingsShizukuLive();
        OverlayService.refreshNow();
        if (on && !store.rootGrantedHint()) requestRootAccess();
    }
    /** Rebuild ONLY the label list (toggle/drag), keeping search input,
     *  preview, chips and scroll position. */
    void rebuildLabelListOnly() {
        if (labelListHost == null) { showTab(tab, false); return; }
        int keepScroll = 0;
        if (pageHost.getChildCount() > 0 && pageHost.getChildAt(0) instanceof ScrollView)
            keepScroll = ((ScrollView) pageHost.getChildAt(0)).getScrollY();
        labelListHost.removeAllViews();
        buildLabelList(labelListHost);
        updatePreview();
        if (keepScroll > 0 && pageHost.getChildCount() > 0
                && pageHost.getChildAt(0) instanceof ScrollView) {
            ScrollView sc = (ScrollView) pageHost.getChildAt(0);
            final int ks = keepScroll;
            sc.post(() -> sc.scrollTo(0, ks));
        }
    }

    void buildLabels(LinearLayout page) {
        pageTitle(page, "Labels", null);
        // Live preview card (sticky visual at top)
        LinearLayout preview = Theme.col(this);
        preview.setBackground(Theme.panel(this, Theme.PANEL, 24, 0));
        preview.setPadding(Theme.dp(this, 16), Theme.dp(this, 12), Theme.dp(this, 16), Theme.dp(this, 14));
        Theme.margins(preview, this, 0, 0, 0, 14);
        TextView lp = Theme.text(this, "LIVE PREVIEW", 11, Theme.ACCENT, true);
        lp.setLetterSpacing(0.1f);
        preview.addView(lp);
        LinearLayout inner = Theme.col(this);
        inner.setBackground(Theme.panel(this, Theme.PANEL2, 18, 0));
        inner.setPadding(Theme.dp(this, 14), Theme.dp(this, 12), Theme.dp(this, 14), Theme.dp(this, 12));
        Theme.margins(inner, this, 0, 10, 0, 0);
        inner.addView(previewRow(false));
        preview.addView(inner);
        page.addView(preview);
        updatePreview();

        TextView overlayLabel = Theme.text(this, "Overlay", 15, Theme.TEXT, false);
        Theme.margins(overlayLabel, this, 2, 0, 0, 10);
        page.addView(overlayLabel);
        // Mode chips: ALL modes one row, equal weight, never stack/clip
        LinearLayout chips = Theme.row(this);
        for (int i = 0; i < store.modes.size(); i++) {
            Store.Mode m = store.modes.get(i);
            boolean sel = m.id.equals(editModeId);
            TextView chip = Theme.pillButton(this, (sel ? "✓ " : "") + m.name, sel, v -> {
                editModeId = m.id;
                showTab(tab, false); // selecting Landscape stays portrait
            });
            chip.setTextSize(12);
            chip.setPadding(Theme.dp(this, 4), Theme.dp(this, 9), Theme.dp(this, 4), Theme.dp(this, 9));
            LinearLayout.LayoutParams clp = Theme.lpW(this, 1);
            if (i < store.modes.size() - 1) clp.setMargins(0, 0, Theme.dp(this, 7), 0);
            chips.addView(chip, clp);
        }
        Theme.margins(chips, this, 0, 0, 0, 12);
        page.addView(chips);

        // Search
        LinearLayout search = Theme.row(this);
        search.setBackground(Theme.panel(this, Theme.PANEL, 999, 0));
        search.setPadding(Theme.dp(this, 16), Theme.dp(this, 4), Theme.dp(this, 16), Theme.dp(this, 4));
        Theme.IconView searchIcon = new Theme.IconView(this, "search", Theme.FAINT);
        search.addView(searchIcon, new LinearLayout.LayoutParams(Theme.dp(this, 20), Theme.dp(this, 20)));
        EditText input = new EditText(this);
        input.setHint("Search " + Labels.ALL.size() + " labels");
        input.setHintTextColor(Theme.FAINT);
        input.setTextColor(Theme.TEXT);
        input.setTextSize(14.5f);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setText(labelSearch);
        input.setSelection(labelSearch.length());
        Theme.margins(input, this, 10, 0, 0, 0);
        search.addView(input, Theme.lpW(this, 1));
        search.addView(Theme.text(this, String.valueOf(Labels.ALL.size()), 13, Theme.FAINT, false));
        Theme.margins(search, this, 0, 0, 0, 16);
        page.addView(search);

        labelListHost = Theme.col(this);
        page.addView(labelListHost);
        buildLabelList(labelListHost);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                labelSearch = e.toString();
                if (labelListHost != null) {
                    labelListHost.removeAllViews();
                    buildLabelList(labelListHost);
                }
            }
        });

        LinearLayout actions = Theme.row(this);
        Theme.margins(actions, this, 0, 14, 0, 0);
        actions.addView(actionBtn("Copy labels from mode", v -> copyLabelsDialog()), actLp());
        actions.addView(actionBtn("Reset labels", v -> {
            for (Store.Mode d : Store.defaults())
                if (d.type.equals(editMode().type)) {
                    editMode().labels = new ArrayList<>(d.labels);
                    editMode().leftLabels = new ArrayList<>(d.leftLabels);
                    editMode().centerLabels = new ArrayList<>(d.centerLabels);
                }
            saveEdit(); showTab(tab, false);
        }), actLpLast());
        page.addView(actions);
    }

    /** Wrap a row of pills into multiple lines without scrollbars/overflow. */
    View wrapRow(LinearLayout source) {
        LinearLayout container = Theme.col(this);
        LinearLayout current = Theme.row(this);
        container.addView(current);
        int approxWidth = 0;
        int screenW = getResources().getDisplayMetrics().widthPixels - Theme.dp(this, 32);
        List<View> children = new ArrayList<>();
        while (source.getChildCount() > 0) { View v = source.getChildAt(0); source.removeView(v); children.add(v); }
        for (View v : children) {
            int w = Theme.dp(this, 40) + ((TextView) v).getText().length() * Theme.dp(this, 8);
            if (approxWidth + w > screenW && current.getChildCount() > 0) {
                current = Theme.row(this);
                container.addView(current);
                approxWidth = 0;
            }
            current.addView(v);
            approxWidth += w + Theme.dp(this, 8);
        }
        return container;
    }

    /** Per-mode Adjust sheet (generated image): mode chips, yellow
     *  "Editing <mode> only" banner, POSITION / TEXT / STYLE sections,
     *  white-background preview, Reset / Done. Every control edits ONLY
     *  the selected mode; other modes are unaffected. */
    TextView adjustSection(String title) {
        TextView t = Theme.section(this, title);
        Theme.margins(t, this, 0, 16, 0, 8);
        return t;
    }
    void buildAdjust(LinearLayout host) {
        Store.Mode m = editMode();
        LinearLayout panel = Theme.col(this);
        host.addView(panel);

        // Mode chips: switch which mode this sheet edits
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Theme.row(this);
        for (Store.Mode mm : store.modes) {
            boolean sel = mm.id.equals(editModeId);
            TextView chip = Theme.pillButton(this, mm.name, sel, v -> {
                if (mm.id.equals(editModeId)) return;
                editModeId = mm.id; lastPreviewKey = null;
                // Chip switch inside the sheet is not an Adjust tap: never
                // enter fullscreen here; leaving Landscape exits it.
                if (landscapeAdjust && !"landscape".equals(mm.type))
                    exitLandscapeAdjust();
                rebuildAdjust(panel);
            });
            chip.setPadding(Theme.dp(this, 14), Theme.dp(this, 9),
                    Theme.dp(this, 14), Theme.dp(this, 9));
            Theme.margins(chip, this, 0, 0, 8, 0);
            chips.addView(chip);
        }
        chipScroll.addView(chips);
        panel.addView(chipScroll);

        // Yellow banner: Editing <mode> only
        LinearLayout banner = Theme.col(this);
        banner.setBackground(Theme.panel(this, Theme.WARN_BG, 14, Theme.WARN)); // dark amber
        banner.setPadding(Theme.dp(this, 14), Theme.dp(this, 10),
                Theme.dp(this, 14), Theme.dp(this, 10));
        TextView bTitle = Theme.text(this, "Editing " + m.name + " only",
                14, Theme.WARN, true);
        bTitle.setSingleLine(true);
        banner.addView(bTitle);
        banner.addView(Theme.text(this, "Other modes are unaffected.",
                12, Theme.SUB, false));
        Theme.margins(banner, this, 0, 12, 0, 4);
        panel.addView(banner);

        // POSITION: Left/Right group selector + D-pad + X/Y steppers
        panel.addView(adjustSection("POSITION"));
        LinearLayout groupSel = Theme.row(this);
        groupSel.setBackground(Theme.panel(this, Theme.PANEL3, 999, 0));
        groupSel.setPadding(Theme.dp(this, 3), Theme.dp(this, 3),
                Theme.dp(this, 3), Theme.dp(this, 3));
        String[] groupNames = {"Left group", "Center group", "Right group"};
        for (int g = 0; g < 3; g++) {
            final int gg = g;
            TextView t = Theme.pillButton(this, groupNames[g],
                    adjustGroup == g, v -> {
                        adjustGroup = gg;
                        adjustLeftGroup = gg == Store.Mode.GROUP_LEFT;
                        rebuildAdjust(panel);
                    });
            t.setTextSize(12.5f);
            groupSel.addView(t, Theme.lpW(this, 1));
        }
        Theme.margins(groupSel, this, 0, 0, 0, 12);
        panel.addView(groupSel);
        LinearLayout posRow = Theme.row(this);
        LinearLayout dpad = Theme.col(this);
        dpad.setGravity(Gravity.CENTER_HORIZONTAL);
        dpad.addView(dpadBtn("up", 0, -1));
        LinearLayout mid = Theme.row(this);
        mid.addView(dpadBtn("left", -1, 0));
        FrameLayout centre = new FrameLayout(this);
        centre.setBackground(Theme.panel(this, Theme.PANEL2, 16, 0));
        View dot = Theme.redDot(this, 8);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(Theme.dp(this, 8), Theme.dp(this, 8));
        dlp.gravity = Gravity.CENTER;
        centre.addView(dot, dlp);
        LinearLayout.LayoutParams centreLp = new LinearLayout.LayoutParams(Theme.dp(this, 52), Theme.dp(this, 52));
        centreLp.setMargins(Theme.dp(this, 6), Theme.dp(this, 6), Theme.dp(this, 6), Theme.dp(this, 6));
        mid.addView(centre, centreLp);
        mid.addView(dpadBtn("right", 1, 0));
        dpad.addView(mid, new LinearLayout.LayoutParams(Theme.dp(this, 168), ViewGroup.LayoutParams.WRAP_CONTENT));
        dpad.addView(dpadBtn("down", 0, 1));
        posRow.addView(dpad);

        LinearLayout side = Theme.col(this);
        Theme.margins(side, this, 18, 0, 0, 0);
        side.addView(stepperRow(adjustGroup == Store.Mode.GROUP_LEFT
                ? "Left X" : adjustGroup == Store.Mode.GROUP_CENTER
                ? "Center X" : "Right X", true));
        side.addView(stepperRow("Y", false));
        TextView stepLabel = Theme.text(this, "STEP SIZE", 10, Theme.FAINT, true);
        stepLabel.setLetterSpacing(0.18f);
        Theme.margins(stepLabel, this, 0, 12, 0, 6);
        side.addView(stepLabel);
        LinearLayout steps = Theme.row(this);
        steps.setBackground(Theme.panel(this, Theme.PANEL3, 999, 0));
        steps.setPadding(Theme.dp(this, 3), Theme.dp(this, 3), Theme.dp(this, 3), Theme.dp(this, 3));
        for (int sv : new int[]{1, 5, 10}) {
            TextView t = Theme.pillButton(this, String.valueOf(sv), sv == stepSize, v -> {
                stepSize = sv;
                for (int i = 0; i < steps.getChildCount(); i++) {
                    TextView c = (TextView) steps.getChildAt(i);
                    boolean sel = c.getText().toString().equals(String.valueOf(sv));
                    c.setBackground(UiFactory.rippleBg(this, sel ? Theme.ACCENT : Theme.PANEL2, 999, 0));
                    c.setTextColor(sel ? Theme.DARK : Theme.TEXT);
                }
            });
            t.setTextSize(12.5f);
            steps.addView(t, Theme.lpW(this, 1));
        }
        side.addView(steps);
        TextView hint = Theme.text(this, adjustGroup == Store.Mode.GROUP_LEFT
                ? "Left edge stays still · text grows right · tap value to type"
                : adjustGroup == Store.Mode.GROUP_CENTER
                ? "Centre stays still · grows both sides · X 0 = screen centre"
                : "Right edge stays still · text grows left · tap value to type",
                11.5f, Theme.FAINT, false);
        Theme.margins(hint, this, 0, 10, 0, 0);
        side.addView(hint);
        posRow.addView(side, Theme.lpW(this, 1));
        panel.addView(posRow);

        LinearLayout dragRow = Theme.row(this);
        dragRow.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(dragRow, this, 0, 14, 0, 0);
        LinearLayout dragTexts = Theme.col(this);
        dragTexts.addView(Theme.text(this, "Draggable overlay (" + m.name + ")", 14, Theme.TEXT, false));
        dragTexts.addView(Theme.text(this, "Off = touch-through, no accidental moves", 11.5f, Theme.FAINT, false));
        dragRow.addView(dragTexts, Theme.lpW(this, 1));
        Theme.ToggleView dragSwitch = Theme.toggle(this, m.draggable);
        dragSwitch.setContentDescription("Draggable overlay");
        dragSwitch.setOnCheckedChangeListener((v, on) -> {
            m.draggable = on; saveEdit();
        });
        dragRow.addView(dragSwitch);
        panel.addView(dragRow);

        // TEXT: size / spacing / letter spacing / font, this mode only
        panel.addView(adjustSection("TEXT"));
        panel.addView(sliderRow("Text size", m.textSize, 6, 20, 0.1f, v -> {
            m.textSize = v; saveEdit();
        }));
        panel.addView(sliderRow("Label spacing", m.spacing, 0, 32, 1f, v -> {
            m.spacing = Math.round(v); saveEdit();
        }));
        panel.addView(sliderRow("Letter spacing", m.letterSpacing * 100, 0, 20, 1f, v -> {
            m.letterSpacing = v / 100f; saveEdit();
        }));
        LinearLayout fontRow = Theme.row(this);
        Theme.margins(fontRow, this, 0, 12, 0, 0);
        TextView fontLabel = Theme.text(this, "Font", 13.5f, Theme.TEXT, false);
        Theme.margins(fontLabel, this, 0, 0, 10, 8);
        fontRow.addView(fontLabel);
        for (String f : new String[]{"Mono", "Default", "Condensed", "Rounded", "Serif", "Bold"}) {
            TextView chip = Theme.pillButton(this, f, f.equals(m.font), v -> {
                m.font = f; saveEdit(); rebuildAdjust(panel);
            });
            Theme.margins(chip, this, 0, 0, 8, 8);
            fontRow.addView(chip);
        }
        panel.addView(wrapRow(fontRow));

        // STYLE: opacity / interval / outline / shadow, this mode only
        panel.addView(adjustSection("STYLE"));
        panel.addView(sliderRow("Opacity", m.opacity, 20, 100, 1f, v -> {
            m.opacity = Math.round(v); saveEdit();
        }));
        panel.addView(sliderRow("Update interval (s)", m.intervalMs / 1000f, 0.5f, 5f, 0.5f, v -> {
            m.intervalMs = Math.round(v * 1000); saveEdit();
        }));
        panel.addView(fxRow("Outline strength", m.outlineOn, m.outlineStrength,
                (on, strength) -> { m.outlineOn = on; m.outlineStrength = strength; saveEdit(); }));
        panel.addView(fxRow("Shadow strength", m.shadowOn, m.shadowStrength,
                (on, strength) -> { m.shadowOn = on; m.shadowStrength = strength; saveEdit(); }));

        LinearLayout copyRow = Theme.row(this);
        Theme.margins(copyRow, this, 0, 14, 0, 0);
        copyRow.addView(actionBtn("Copy style from mode", v -> copyAdjustDialog(panel)), actLp());
        copyRow.addView(actionBtn("Copy labels from mode", v -> copyLabelsDialog()), actLpLast());
        panel.addView(copyRow);

        // Preview is pinned at the top of the sheet (showAdjustSheet),
        // not repeated here.
        TextView saved = Theme.text(this, "Saved to: " + m.name + " only",
                11.5f, Theme.FAINT, false);
        Theme.margins(saved, this, 2, 8, 0, 0);
        panel.addView(saved);

        LinearLayout actions = Theme.row(this);
        Theme.margins(actions, this, 0, 14, 0, 0);
        actions.addView(actionBtn("Reset", v -> {
            resetModeStyle(m); saveEdit(); rebuildAdjust(panel);
        }), actLp());
        TextView done = Theme.pillButton(this, "Done", true, v -> {
            if (adjustDialog != null) adjustDialog.dismiss();
        });
        done.setPadding(Theme.dp(this, 10), Theme.dp(this, 9), Theme.dp(this, 10), Theme.dp(this, 9));
        actions.addView(done, actLpLast());
        panel.addView(actions);
    }
    void resetModeStyle(Store.Mode m) {
        m.x = "landscape".equals(m.type) ? 2420 : 1070; m.y = 4;
        m.leftX = 8; m.leftY = 4; m.centerX = 0; m.centerY = 4;
        m.textSize = 10f; m.spacing = 8; m.letterSpacing = 0.02f;
        m.opacity = 100; m.font = "Default"; m.draggable = true;
        m.outlineOn = true; m.shadowOn = true;
        m.outlineStrength = 70; m.shadowStrength = 70;
        m.intervalMs = "gaming".equals(m.type) ? 1000
                : "charging".equals(m.type) ? 5000 : 2000;
    }
    interface FxListener { void onFx(boolean on, int strength); }
    View fxRow(String label, boolean on, int strength, FxListener listener) {
        LinearLayout row = Theme.col(this);
        Theme.margins(row, this, 0, 10, 0, 0);
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Theme.text(this, label, 13.5f, Theme.TEXT, false), Theme.lpW(this, 1));
        TextView val = Theme.text(this, strength + "%", 13.5f, Theme.TEXT, true);
        Theme.margins(val, this, 0, 0, 12, 0);
        head.addView(val);
        Theme.ToggleView sw = Theme.toggle(this, on);
        sw.setContentDescription(label);
        head.addView(sw);
        row.addView(head);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription(label);
        bar.setMinimumHeight(Theme.dp(this, UiFactory.MIN_TOUCH_DP));
        bar.setMax(100); bar.setProgress(TextFx.clampStrength(strength));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        bar.setPadding(0, Theme.dp(this, 4), 0, 0);
        final boolean[] state = {on};
        sw.setOnCheckedChangeListener((v, isOn) -> {
            state[0] = isOn;
            listener.onFx(isOn, bar.getProgress());
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                val.setText(p + "%");
                if (fromUser) listener.onFx(state[0], p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        row.addView(bar, Theme.full());
        return row;
    }

    void rebuildAdjust(LinearLayout panel) {
        ViewParent vp = panel.getParent();
        if (vp instanceof LinearLayout) {
            LinearLayout host2 = (LinearLayout) vp;
            int idx = host2.indexOfChild(panel);
            host2.removeView(panel);
            LinearLayout holder = Theme.col(this);
            host2.addView(holder, idx);
            buildAdjust(holder);
            updatePreview();
        }
    }
    int adjustX(Store.Mode m) {
        return adjustGroup == Store.Mode.GROUP_LEFT ? m.leftX
                : adjustGroup == Store.Mode.GROUP_CENTER ? m.centerX : m.x;
    }
    int adjustY(Store.Mode m) {
        return adjustGroup == Store.Mode.GROUP_LEFT ? m.leftY
                : adjustGroup == Store.Mode.GROUP_CENTER ? m.centerY : m.y;
    }
    void setAdjustXY(Store.Mode m, int x, int y) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        x = Math.max(0, Math.min(screenW, x)); y = Math.max(0, y);
        if (adjustGroup == Store.Mode.GROUP_LEFT) { m.leftX = x; m.leftY = y; }
        else if (adjustGroup == Store.Mode.GROUP_CENTER) {
            m.centerX = x; m.centerY = y;
        } else { m.x = x; m.y = y; }
    }
    void moveBy(int dx, int dy) {
        Store.Mode m = editMode();
        int cx = adjustX(m);
        if (adjustGroup == Store.Mode.GROUP_CENTER && cx == 0)
            cx = getResources().getDisplayMetrics().widthPixels / 2;
        setAdjustXY(m, cx + dx, adjustY(m) + dy);
        saveEdit();
        refreshStepperValues();
    }
    TextView xValueView, yValueView;
    void refreshStepperValues() {
        Store.Mode m = editMode();
        if (xValueView != null) xValueView.setText(String.valueOf(adjustX(m)));
        if (yValueView != null) yValueView.setText(String.valueOf(adjustY(m)));
        if (xyText != null) xyText.setText("Left X " + m.leftX + " Y " + m.leftY
                + "   Center X " + m.centerX + " Y " + m.centerY
                + "   Right X " + m.x + " Y " + m.y);
    }
    View stepperRow(String axis, boolean isX) {
        Store.Mode m = editMode();
        LinearLayout row = Theme.row(this);
        Theme.margins(row, this, 0, 0, 0, 8);
        TextView label = Theme.text(this, axis, 15, Theme.TEXT, true);
        Theme.margins(label, this, 0, 0, 10, 0);
        row.addView(label);
        TextView minus = Theme.smallButton(this, "−", v -> {});
        minus.setContentDescription("Decrease " + axis);
        minus.setTextSize(16);
        attachHoldRepeat(minus,
                () -> moveBy(isX ? -stepSize : 0, isX ? 0 : -stepSize));
        row.addView(minus, new LinearLayout.LayoutParams(Theme.dp(this, 48), Theme.dp(this, 48)));
        TextView value = Theme.text(this, String.valueOf(isX
                ? adjustX(m) : adjustY(m)), 16, Theme.TEXT, true);
        value.setGravity(Gravity.CENTER);
        value.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        value.setPadding(Theme.dp(this, 8), Theme.dp(this, 10), Theme.dp(this, 8), Theme.dp(this, 10));
        UiFactory.clickable(value, axis + " value, tap to type");
        value.setBackground(UiFactory.rippleBg(this, Theme.PANEL2, 14, 0));
        value.setOnClickListener(v -> typePosition(isX));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        vlp.setMargins(Theme.dp(this, 6), 0, Theme.dp(this, 6), 0);
        row.addView(value, vlp);
        if (isX) xValueView = value; else yValueView = value;
        TextView plus = Theme.smallButton(this, "+", v -> {});
        plus.setContentDescription("Increase " + axis);
        plus.setTextSize(16);
        attachHoldRepeat(plus,
                () -> moveBy(isX ? stepSize : 0, isX ? 0 : stepSize));
        row.addView(plus, new LinearLayout.LayoutParams(Theme.dp(this, 48), Theme.dp(this, 48)));
        return row;
    }
    void typePosition(boolean isX) {
        Store.Mode m = editMode();
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(isX ? adjustX(m) : adjustY(m)));
        input.setSelection(input.getText().length());
        new AlertDialog.Builder(this).setTitle(isX
                        ? (adjustGroup == Store.Mode.GROUP_LEFT
                                ? "Left group X (left edge)"
                           : adjustGroup == Store.Mode.GROUP_CENTER
                                ? "Center group X (0 = screen centre)"
                                : "Overlay right-edge X")
                        : (adjustGroup == Store.Mode.GROUP_LEFT ? "Left group Y"
                           : adjustGroup == Store.Mode.GROUP_CENTER
                                ? "Center group Y" : "Overlay Y position"))
                .setView(input)
                .setPositiveButton("Set", (d, w) -> {
                    try {
                        int v = Math.max(0, Integer.parseInt(input.getText().toString().trim()));
                        if (isX) setAdjustXY(m, v, adjustY(m));
                        else setAdjustXY(m, adjustX(m), v);
                        saveEdit(); refreshStepperValues();
                    } catch (Exception ignored) {}
                }).setNegativeButton("Cancel", null).show();
    }
    /** D-pad button: tap = one step, hold = repeat. */
    View dpadBtn(String kind, int dx, int dy) {
        FrameLayout btn = new FrameLayout(this);
        btn.setBackground(UiFactory.rippleBg(this, Theme.PANEL2, 16, 0));
        UiFactory.clickable(btn, "Move " + kind);
        Theme.IconView icon = new Theme.IconView(this, kind, Theme.TEXT);
        icon.strokeDp = 2.2f;
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Theme.dp(this, 26), Theme.dp(this, 26));
        ip.gravity = Gravity.CENTER;
        btn.addView(icon, ip);
        btn.setLayoutParams(new LinearLayout.LayoutParams(Theme.dp(this, 52), Theme.dp(this, 52)));
        final Handler repeat = new Handler(Looper.getMainLooper());
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            moveBy(dx * stepSize, dy * stepSize);
            repeat.postDelayed(task[0], 90);
        };
        btn.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    UiFactory.tick(v);
                    moveBy(dx * stepSize, dy * stepSize);
                    repeat.postDelayed(task[0], 380);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    repeat.removeCallbacks(task[0]);
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
            }
            return false;
        });
        return btn;
    }
    interface SliderListener { void onValue(float v); }
    View sliderRow(String label, float value, float min, float max, float step, SliderListener listener) {
        LinearLayout row = Theme.col(this);
        Theme.margins(row, this, 0, 10, 0, 0);
        LinearLayout head = Theme.row(this);
        head.addView(Theme.text(this, label, 13.5f, Theme.TEXT, false), Theme.lpW(this, 1));
        TextView val = Theme.text(this, formatSlider(value, step), 13.5f, Theme.TEXT, true);
        head.addView(val);
        row.addView(head);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription(label);
        bar.setMinimumHeight(Theme.dp(this, UiFactory.MIN_TOUCH_DP));
        bar.setMax(Math.round((max - min) / step));
        bar.setProgress(Math.round((value - min) / step));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        bar.setPadding(0, Theme.dp(this, 4), 0, 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                float v = min + p * step;
                val.setText(formatSlider(v, step));
                if (fromUser) listener.onValue(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        row.addView(bar, Theme.full());
        return row;
    }
    String formatSlider(float v, float step) {
        return step < 1 ? Battery.trim(v, 1) : String.valueOf(Math.round(v));
    }
    void copyLabelsDialog() {
        List<Store.Mode> others = new ArrayList<>();
        for (Store.Mode m : store.modes) if (!m.id.equals(editModeId)) others.add(m);
        String[] names = new String[others.size()];
        for (int i = 0; i < others.size(); i++) names[i] = others.get(i).name;
        new AlertDialog.Builder(this).setTitle("Copy labels from")
                .setItems(names, (d, w) -> {
                    editMode().labels = new ArrayList<>(others.get(w).labels);
                    editMode().leftLabels = new ArrayList<>(others.get(w).leftLabels);
                    editMode().centerLabels = new ArrayList<>(others.get(w).centerLabels);
                    saveEdit();
                    if (!adjustOpen) showTab(tab, false);
                }).show();
    }
    void copyAdjustDialog(LinearLayout panel) {
        List<Store.Mode> others = new ArrayList<>();
        for (Store.Mode m : store.modes) if (!m.id.equals(editModeId)) others.add(m);
        String[] names = new String[others.size()];
        for (int i = 0; i < others.size(); i++) names[i] = others.get(i).name;
        new AlertDialog.Builder(this).setTitle("Copy style from")
                .setItems(names, (d, w) -> {
                    editMode().copyStyleFrom(others.get(w));
                    saveEdit(); rebuildAdjust(panel);
                }).show();
    }

    void buildLabelList(LinearLayout host) {
        labelValueViews.clear(); labelRowViews.clear(); labelSwitchViews.clear(); labelColorDots.clear();
        Store.Mode m = editMode();
        Battery b = new Battery(this);
        boolean granted = store.preciseGranted();
        String q = labelSearch.trim().toLowerCase(Locale.US);
        // Per mode: Left / Center / Right groups, each own order.
        addGroupSection(host, "Left group", m.leftLabels,
                Store.Mode.GROUP_LEFT, q, b, granted);
        addGroupSection(host, "Center group", m.centerLabels,
                Store.Mode.GROUP_CENTER, q, b, granted);
        addGroupSection(host, "Right group", m.labels,
                Store.Mode.GROUP_RIGHT, q, b, granted);
        List<String> available = new ArrayList<>();
        for (Labels.Def d : Labels.ALL)
            if (!m.isShown(d.id) && matches(d.id, q)) available.add(d.id);
        LinearLayout availHead = Theme.row(this);
        availHead.addView(Theme.text(this, "Available", 16, Theme.TEXT, true), Theme.lpW(this, 1));
        availHead.addView(Theme.text(this, String.valueOf(
                Math.max(0, Labels.ALL.size() - m.shownCount())),
                12.5f, Theme.FAINT, false));
        Theme.margins(availHead, this, 2, 0, 0, 10);
        host.addView(availHead);
        LinearLayout availCard = Theme.col(this);
        availCard.setBackground(Theme.panel(this, Theme.PANEL, 24, 0));
        availCard.setPadding(Theme.dp(this, 8), Theme.dp(this, 6), Theme.dp(this, 8), Theme.dp(this, 6));
        LinearLayout availList = Theme.col(this);
        if (available.isEmpty())
            availList.addView(emptyRow(q.isEmpty() ? "All labels shown" : "No available labels match"));
        for (String id : available)
            availList.addView(labelRow(id, false, Store.Mode.GROUP_RIGHT,
                    b, granted, availList));
        availCard.addView(availList);
        host.addView(availCard);
    }
    void addGroupSection(LinearLayout host, String title, List<String> group,
                         int groupIdx, String q, Battery b, boolean granted) {
        Store.Mode m = editMode();
        List<String> shown = new ArrayList<>();
        for (String id : group) if (matches(id, q)) shown.add(id);
        LinearLayout head = Theme.row(this);
        head.addView(Theme.text(this, title, 16, Theme.TEXT, true), Theme.lpW(this, 1));
        head.addView(Theme.text(this, group.size() + " labels · "
                + (groupIdx == Store.Mode.GROUP_LEFT
                        ? "Left X " + m.leftX + " Y " + m.leftY
                   : groupIdx == Store.Mode.GROUP_CENTER
                        ? "Center X " + m.centerX + " Y " + m.centerY
                        : "Right X " + m.x + " Y " + m.y),
                12.5f, Theme.FAINT, false));
        Theme.margins(head, this, 2, 0, 0, 10);
        host.addView(head);
        LinearLayout card = Theme.col(this);
        card.setBackground(Theme.panel(this, Theme.PANEL, 24, 0));
        card.setPadding(Theme.dp(this, 8), Theme.dp(this, 6), Theme.dp(this, 8), Theme.dp(this, 6));
        Theme.margins(card, this, 0, 0, 0, 18);
        LinearLayout list = Theme.col(this);
        list.setTag(groupIdx == Store.Mode.GROUP_LEFT ? "left_label_list"
                : groupIdx == Store.Mode.GROUP_CENTER ? "center_label_list"
                : "right_label_list");
        if (shown.isEmpty())
            list.addView(emptyRow(q.isEmpty()
                    ? "No labels in " + title
                            + " · use To L / To C / To R on a label"
                    : "No " + title + " labels match"));
        for (String id : shown)
            list.addView(labelRow(id, true, groupIdx, b, granted, list));
        card.addView(list);
        host.addView(card);
    }
    boolean matches(String id, String q) {
        if (q.isEmpty()) return true;
        Labels.Def d = Labels.BY_ID.get(id);
        return d != null && (d.name.toLowerCase(Locale.US).contains(q) || id.contains(q));
    }
    View emptyRow(String s) {
        TextView t = Theme.text(this, s, 13.5f, Theme.FAINT, false);
        t.setPadding(Theme.dp(this, 12), Theme.dp(this, 14), Theme.dp(this, 12), Theme.dp(this, 14));
        return t;
    }
    String labelIcon(String id) {
        if (id.contains("temp") || id.contains("thermal") || id.contains("hottest")) return "temp";
        if (id.contains("time") || id.contains("elapsed") || id.contains("uptime") || id.equals("date")) return "clock";
        if (id.contains("network")) return "refresh";
        if (id.contains("health") || id.contains("wear")) return "heart";
        if (id.contains("batt") || id.contains("mah") || id.contains("cycles") || id.contains("design")) return "battery";
        if (id.contains("power") || id.contains("volt") || id.contains("charge") || id.contains("protocol")
                || id.contains("pd_") || id.contains("drain")) return "bolt";
        if (id.contains("fps") || id.contains("frame") || id.contains("gpu") || id.contains("low1")) return "game";
        if (id.equals("lyrics")) return "music";
        return "sliders";
    }
    View labelRow(String id, boolean shown, int groupIdx, Battery b, boolean granted, LinearLayout list) {
        Store.Mode m = editMode();
        Labels.Def def = Labels.BY_ID.get(id);
        if (def == null) return emptyRow(id);
        boolean dimmed = def.precise && !granted;
        LinearLayout row = Theme.row(this);
        row.setTag(id);
        row.setPadding(Theme.dp(this, 4), Theme.dp(this, 6), Theme.dp(this, 8), Theme.dp(this, 6));
        if (dimmed) row.setAlpha(0.45f);
        Theme.IconView handle = new Theme.IconView(this, "drag", Theme.FAINT);
        row.addView(handle, new LinearLayout.LayoutParams(Theme.dp(this, 18), Theme.dp(this, 38)));
        FrameLayout iconBox = new FrameLayout(this);
        iconBox.setBackground(Theme.panel(this, Theme.PANEL2, 12, 0));
        Theme.IconView icon = new Theme.IconView(this, labelIcon(id), Theme.SUB);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(Theme.dp(this, 20), Theme.dp(this, 20));
        ip.gravity = Gravity.CENTER;
        iconBox.addView(icon, ip);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(Theme.dp(this, 32), Theme.dp(this, 32));
        boxLp.setMargins(Theme.dp(this, 2), 0, Theme.dp(this, 7), 0);
        row.addView(iconBox, boxLp);
        LinearLayout texts = Theme.col(this);
        TextView name = Theme.text(this, def.name + (def.precise ? " (Shizuku/Root)" : ""), 14, Theme.TEXT, false);
        // Wrap instead of clipping behind the move pill (v1.9.1):
        // full label name stays visible at large font scales.
        name.setSingleLine(false);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        String value = editorValue(id, b, granted);
        int labelColor = LabelColors.resolve(this, store, id);
        TextView val = Theme.text(this, value, 12.5f,
                LabelColors.DEFAULT.equals(store.labelColorMode(id))
                        ? Theme.SUB : labelColor, false);
        val.setSingleLine(true);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(val);
        row.addView(texts, Theme.lpW(this, 1));
        labelValueViews.put(id, val);
        labelRowViews.put(id, row);
        if (shown) {
            // Move between Left/Center/Right (tap cycles To C/R/L)
            int nextGroup = (groupIdx + 1) % 3;
            TextView moveBtn = Theme.text(this,
                    nextGroup == Store.Mode.GROUP_LEFT ? "To L"
                    : nextGroup == Store.Mode.GROUP_CENTER ? "To C" : "To R",
                    12, Theme.ACCENT, true);
            moveBtn.setGravity(Gravity.CENTER);
            moveBtn.setBackground(UiFactory.compactBg(this, Theme.PANEL2, 999, 0, 3, 9));
            UiFactory.clickable(moveBtn, "Move " + Labels.name(id)
                    + " to next group");
            moveBtn.setOnClickListener(v -> {
                editMode().moveToGroup(id, nextGroup);
                saveEdit();
                rebuildLabelListOnly();
            });
            LinearLayout.LayoutParams moveLp = new LinearLayout.LayoutParams(
                    Theme.dp(this, 48), Theme.dp(this, 48));
            moveLp.setMargins(0, 0, Theme.dp(this, 1), 0);
            row.addView(moveBtn, moveLp);
        }
        // Animation option inside each label: ON/OFF, type, speed, preview
        TextView animBtn = Theme.text(this, "↻", 17,
                store.labelAnimation(id).active() ? Theme.ACCENT_DIS : Theme.FAINT, true);
        animBtn.setGravity(Gravity.CENTER);
        animBtn.setOnClickListener(v -> showLabelAnimationDialog(id));
        UiFactory.clickable(animBtn, Labels.name(id) + " animation");
        animBtn.setForeground(UiFactory.rippleFg(this, 12));
        row.addView(animBtn, new LinearLayout.LayoutParams(
                Theme.dp(this, 34), Theme.dp(this, 48)));
        // Colour dot: tap to choose Default / Dynamic / Custom for this label
        FrameLayout dotBox = new FrameLayout(this);
        View dot = new View(this);
        dot.setBackground(Theme.panel(this, labelColor, 999, Theme.BORDER_SOFT));
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                Theme.dp(this, 16), Theme.dp(this, 16));
        dotLp.gravity = Gravity.CENTER;
        dotBox.addView(dot, dotLp);
        labelColorDots.put(id, dot);
        dotBox.setOnClickListener(v -> showLabelColorDialog(id));
        UiFactory.clickable(dotBox, Labels.name(id) + " colour");
        dotBox.setForeground(UiFactory.rippleFg(this, 999));
        LinearLayout.LayoutParams dotBoxLp = new LinearLayout.LayoutParams(
                Theme.dp(this, 30), Theme.dp(this, 48));
        row.addView(dotBox, dotBoxLp);
        Theme.ToggleView sw = Theme.toggle(this, shown);
        sw.setContentDescription(Labels.name(id) + " label");
        labelSwitchViews.put(id, sw);
        sw.setEnabled(!dimmed || shown); // can always toggle OFF while dimmed
        sw.setOnCheckedChangeListener((v, on) -> {
            if (on) {
                if (!m.isShown(id))
                    ("lyrics".equals(id) ? m.centerLabels : m.labels).add(id);
            } else m.removeLabel(id);
            saveEdit();
            rebuildLabelListOnly();
        });
        row.addView(sw);
        // Invisible 48dp targets for the compact controls; visuals
        // and layout stay small so the name is never overlapped.
        UiFactory.expandTouch(row, animBtn, 48, 48);
        UiFactory.expandTouch(row, dotBox, 48, 48);
        if (dimmed) row.setOnClickListener(v -> shizukuTap());
        if (shown) attachDragSort(list, row, handle, groupIdx);
        return row;
    }

    /** True drag-to-sort: row follows finger, siblings shift, reorder on release. */
    void attachDragSort(LinearLayout list, View row, View handle, int groupIdx) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY; int startIndex; int rowH; String movedId; boolean dragging;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        startIndex = list.indexOfChild(row);
                        movedId = row.getTag() instanceof String
                                ? (String) row.getTag() : null;
                        dragging = startIndex >= 0 && movedId != null;
                        rowH = row.getHeight();
                        row.setElevation(Theme.dp(MainActivity.this, 10));
                        row.setBackground(Theme.panel(MainActivity.this,
                                Theme.PANEL2, 18, Theme.ACCENT));
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        // also stop the page ScrollView stealing the drag
                        ViewParent p = list.getParent();
                        while (p != null) { p.requestDisallowInterceptTouchEvent(true); p = p.getParent(); }
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = e.getRawY() - downY;
                        row.setTranslationY(dy);
                        int shift = rowH > 0 ? Math.round(dy / rowH) : 0;
                        for (int i = 0; i < list.getChildCount(); i++) {
                            View child = list.getChildAt(i);
                            if (child == row) continue;
                            float target = 0;
                            if (shift > 0 && i > startIndex && i <= startIndex + shift) target = -rowH;
                            if (shift < 0 && i < startIndex && i >= startIndex + shift) target = rowH;
                            child.setTranslationY(target);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        // Crash fix: never trust the DOWN-time index — the
                        // list may have been rebuilt mid-drag. Re-find the
                        // moved label in the CURRENT children; if it is
                        // gone, just reset transforms and bail out safely.
                        float dy = e.getRawY() - downY;
                        int shift = rowH > 0 ? Math.round(dy / rowH) : 0;
                        List<String> visual = new ArrayList<>();
                        for (int i = 0; i < list.getChildCount(); i++) {
                            Object tag = list.getChildAt(i).getTag();
                            visual.add(tag instanceof String ? (String) tag : null);
                            list.getChildAt(i).setTranslationY(0f);
                        }
                        int cur = movedId != null ? visual.indexOf(movedId) : -1;
                        boolean wasDragging = dragging;
                        dragging = false; movedId = null;
                        if (!wasDragging || cur < 0) return true;
                        Store.Mode m = editMode();
                        List<String> reordered = LabelOrder.reorder(
                                m.groupList(groupIdx), visual, cur, shift);
                        if (groupIdx == Store.Mode.GROUP_LEFT)
                            m.leftLabels = reordered;
                        else if (groupIdx == Store.Mode.GROUP_CENTER)
                            m.centerLabels = reordered;
                        else m.labels = reordered;
                        saveEdit();
                        // Defer rebuild until this touch dispatch finishes:
                        // removing the touched row mid-dispatch can crash.
                        row.post(() -> rebuildLabelListOnly());
                        return true;
                    }
                }
                return false;
            }
        });
    }

    /** Per-label colour: Default / Dynamic system / Custom (palette, RGB
     *  sliders, hex). Global per label id across modes; applies live to
     *  overlay + preview, persisted and exported. */
    void showLabelColorDialog(String id) {
        Labels.Def def = Labels.BY_ID.get(id);
        if (def == null) return;
        ScrollView scroll = new ScrollView(this);
        UiFactory.scrollable(scroll);
        LinearLayout host = Theme.col(this);
        host.setBackground(Theme.panel(this, Theme.PANEL3, 28, 0));
        host.setPadding(Theme.dp(this, 18), Theme.dp(this, 18),
                Theme.dp(this, 18), Theme.dp(this, 18));
        host.addView(Theme.text(this, def.name + " colour", 18, Theme.TEXT, true));
        TextView sub = Theme.text(this,
                "Same colour in every mode · applies live", 12, Theme.FAINT, false);
        Theme.margins(sub, this, 0, 4, 0, 12);
        host.addView(sub);
        final TextView sample = Theme.text(this,
                editorValue(id, new Battery(this), store.preciseGranted()),
                16, LabelColors.resolve(this, store, id), true);
        sample.setSingleLine(true);
        sample.setGravity(Gravity.RIGHT);
        LinearLayout sampleCard = Theme.col(this);
        sampleCard.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        sampleCard.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        sampleCard.addView(sample);
        Theme.margins(sampleCard, this, 0, 0, 0, 14);
        host.addView(sampleCard);

        final String[] curMode = {store.labelColorMode(id)};
        final int[] curColor = {LabelColors.CUSTOM.equals(curMode[0])
                ? store.labelCustomColor(id)
                : LabelColors.resolve(this, store, id)};
        LinearLayout modeRow = Theme.row(this);
        modeRow.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        modeRow.setPadding(Theme.dp(this, 3), Theme.dp(this, 3),
                Theme.dp(this, 3), Theme.dp(this, 3));
        String[][] modeDefs = {{LabelColors.DEFAULT, "Default"},
                {LabelColors.DYNAMIC, "Dynamic"}, {LabelColors.CUSTOM, "Custom"}};
        final List<TextView> modePills = new ArrayList<>();
        host.addView(modeRow);
        TextView dynNote = Theme.text(this,
                "Dynamic = Android system dynamic colour", 11.5f, Theme.FAINT, false);
        Theme.margins(dynNote, this, 2, 8, 0, 0);
        labelColorDynNote = dynNote;
        host.addView(dynNote);

        final LinearLayout customHost = Theme.col(this);
        Theme.margins(customHost, this, 0, 12, 0, 0);
        host.addView(customHost);
        // Palette grid
        for (int r = 0; r < LabelColors.PALETTE.length; r += 6) {
            LinearLayout prow = Theme.row(this);
            Theme.margins(prow, this, 0, 0, 0, 8);
            for (int i = r; i < Math.min(r + 6, LabelColors.PALETTE.length); i++) {
                final int c = LabelColors.PALETTE[i];
                View sw = new View(this);
                sw.setBackground(Theme.panel(this, c, 999, Theme.BORDER_SOFT));
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                        Theme.dp(this, 34), Theme.dp(this, 34));
                swLp.setMargins(0, 0, Theme.dp(this, 10), 0);
                sw.setLayoutParams(swLp);
                sw.setOnClickListener(v -> applyLabelColor(id, LabelColors.CUSTOM, c,
                        curMode, curColor, modePills, modeDefs, customHost, sample));
                prow.addView(sw);
            }
            customHost.addView(prow);
        }
        // RGB sliders
        String[] channels = {"Red", "Green", "Blue"};
        for (int ch = 0; ch < 3; ch++) {
            final int channel = ch;
            int initial = ch == 0 ? LabelColors.red(curColor[0])
                    : ch == 1 ? LabelColors.green(curColor[0]) : LabelColors.blue(curColor[0]);
            customHost.addView(sliderRow(channels[ch], initial, 0, 255, 1f, v -> {
                int c = curColor[0];
                int nc = LabelColors.rgb(
                        channel == 0 ? Math.round(v) : LabelColors.red(c),
                        channel == 1 ? Math.round(v) : LabelColors.green(c),
                        channel == 2 ? Math.round(v) : LabelColors.blue(c));
                applyLabelColor(id, LabelColors.CUSTOM, nc,
                        curMode, curColor, modePills, modeDefs, customHost, sample);
            }));
        }
        // Hex entry
        LinearLayout hexRow = Theme.row(this);
        Theme.margins(hexRow, this, 0, 12, 0, 0);
        EditText hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setText(LabelColors.formatHex(curColor[0]));
        hex.setTextColor(Theme.TEXT);
        hex.setHint("#RRGGBB");
        hex.setHintTextColor(Theme.FAINT);
        hex.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        hex.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        labelColorHexView = hex;
        hexRow.addView(hex, Theme.lpW(this, 1));
        TextView hexApply = Theme.pillButton(this, "Apply hex", true, v -> {
            Integer parsed = LabelColors.parseHex(hex.getText().toString());
            if (parsed == null) { toast("Use #RRGGBB"); return; }
            applyLabelColor(id, LabelColors.CUSTOM, parsed,
                    curMode, curColor, modePills, modeDefs, customHost, sample);
        });
        Theme.margins(hexApply, this, 10, 0, 0, 0);
        hexRow.addView(hexApply);
        customHost.addView(hexRow);

        for (String[] md : modeDefs) {
            TextView pill = Theme.pillButton(this, md[1],
                    md[0].equals(curMode[0]), v ->
                    applyLabelColor(id, md[0], curColor[0],
                            curMode, curColor, modePills, modeDefs, customHost, sample));
            pill.setTextSize(12.5f);
            modePills.add(pill);
            modeRow.addView(pill, Theme.lpW(this, 1));
        }
        customHost.setVisibility(LabelColors.CUSTOM.equals(curMode[0])
                ? View.VISIBLE : View.GONE);
        dynNote.setVisibility(LabelColors.DYNAMIC.equals(curMode[0])
                ? View.VISIBLE : View.GONE);

        scroll.addView(host, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll)
                .setPositiveButton("Done", null).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().setBackgroundDrawable(
                    Theme.panel(this, Theme.PANEL3, 28, 0));
        dialog.show();
        applyDialogBars(dialog);
        if (landscapeAdjust && dialog.getWindow() != null
                && Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = dialog.getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.statusBars()
                    | WindowInsets.Type.navigationBars());
        }
    }
    void applyLabelColor(String id, String mode, int color, String[] curMode,
            int[] curColor, List<TextView> modePills, String[][] modeDefs,
            View customHost, TextView sample) {
        curMode[0] = LabelColors.normalizeMode(mode);
        curColor[0] = color;
        store.setLabelColor(id, curMode[0], color);
        int resolved = LabelColors.resolve(this, store, id);
        sample.setTextColor(resolved);
        View dot = labelColorDots.get(id);
        if (dot != null) dot.setBackground(Theme.panel(this, resolved, 999, Theme.BORDER_SOFT));
        TextView val = labelValueViews.get(id);
        if (val != null) val.setTextColor(
                LabelColors.DEFAULT.equals(curMode[0]) ? Theme.SUB : resolved);
        for (int i = 0; i < modePills.size(); i++) {
            boolean sel = modeDefs[i][0].equals(curMode[0]);
            modePills.get(i).setBackground(Theme.pill(this, sel));
            modePills.get(i).setTextColor(sel ? Theme.DARK : Theme.TEXT);
        }
        customHost.setVisibility(LabelColors.CUSTOM.equals(curMode[0])
                ? View.VISIBLE : View.GONE);
        if (labelColorDynNote != null) labelColorDynNote.setVisibility(
                LabelColors.DYNAMIC.equals(curMode[0]) ? View.VISIBLE : View.GONE);
        if (labelColorHexView != null && !labelColorHexView.hasFocus())
            labelColorHexView.setText(LabelColors.formatHex(color));
        lastPreviewKey = null;
        updatePreview();
        OverlayService.refreshNow();
    }

    /** Per-label sheet inside each label (v1.5.2-beta): tabs
     *  Animation | Visibility, following the approved plan images.
     *  Animation: ON/OFF, Auto-duration OR Value-change trigger,
     *  Set animation OR Random pool (18 types), speed, Preview.
     *  Visibility: hide condition for this label. Same in every mode. */
    void showLabelAnimationDialog(String id) {
        Labels.Def def = Labels.BY_ID.get(id);
        if (def == null) return;
        final LabelAnimations.Config cfg = store.labelAnimation(id);
        final LabelVisibility.Config vis = store.labelVisibility(id);
        ScrollView scroll = new ScrollView(this);
        UiFactory.scrollable(scroll);
        LinearLayout host = Theme.col(this);
        host.setBackground(Theme.panel(this, Theme.PANEL3, 28, 0));
        host.setPadding(Theme.dp(this, 18), Theme.dp(this, 18),
                Theme.dp(this, 18), Theme.dp(this, 18));
        host.addView(Theme.text(this, def.name, 18, Theme.TEXT, true));
        TextView sub = Theme.text(this,
                "This label only · every mode · others stay still",
                12, Theme.FAINT, false);
        Theme.margins(sub, this, 0, 4, 0, 12);
        host.addView(sub);
        String sampleText = metrics.value(id, new Battery(this));
        if (sampleText == null || sampleText.isEmpty()) sampleText = def.name;
        final OutlineTextView sample = new OutlineTextView(this);
        sample.setText(sampleText);
        sample.setTextSize(16);
        sample.setTextColor(LabelColors.resolve(this, store, id));
        sample.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        sample.setSingleLine(true);
        sample.setGravity(Gravity.RIGHT);
        sample.setCameraDistance(6000f * getResources().getDisplayMetrics().density);
        LinearLayout sampleCard = Theme.col(this);
        sampleCard.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        sampleCard.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        sampleCard.addView(sample);
        Theme.margins(sampleCard, this, 0, 0, 0, 14);
        host.addView(sampleCard);

        // Time label only: format select (24h / 12h AM/PM / am/pm,
        // with or without seconds), preview updates live.
        if ("time".equals(id)) {
            host.addView(sheetHead("TIME FORMAT"));
            final List<TextView> fmtRows = new ArrayList<>();
            Runnable refreshFmt = () -> {
                for (int i = 0; i < fmtRows.size(); i++) {
                    boolean sel = TimeFormat.IDS[i].equals(store.timeFormat());
                    TextView row = fmtRows.get(i);
                    row.setText((sel ? "\u2713  " : "\u25cb  ")
                            + TimeFormat.LABELS[i] + "   "
                            + TimeFormat.example(TimeFormat.IDS[i]));
                    row.setBackground(sel
                            ? Theme.gradientPanel(this, Theme.ACCENT_DIS,
                                    Color.rgb(183, 255, 225), 14)
                            : Theme.panel(this, Theme.PANEL2, 14,
                                    Theme.BORDER_SOFT));
                    row.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
                    row.setTypeface(Typeface.create("sans-serif",
                            sel ? Typeface.BOLD : Typeface.NORMAL));
                }
            };
            for (int i = 0; i < TimeFormat.IDS.length; i++) {
                final String fmt = TimeFormat.IDS[i];
                TextView row = Theme.text(this, "", 13.5f, Theme.TEXT, false);
                row.setPadding(Theme.dp(this, 14), Theme.dp(this, 11),
                        Theme.dp(this, 14), Theme.dp(this, 11));
                Theme.margins(row, this, 0, 0, 0, 8);
                row.setOnClickListener(v -> {
                    store.setTimeFormat(fmt);
                    sample.setText(TimeFormat.example(fmt));
                    TextView val = labelValueViews.get(id);
                    if (val != null) val.setText(TimeFormat.example(fmt));
                    refreshFmt.run();
                    lastPreviewKey = null;
                    updatePreview();
                    OverlayService.refreshNow();
                });
                fmtRows.add(row);
                host.addView(row, Theme.full());
            }
            refreshFmt.run();
        }

        // Tabs: Animation | Visibility
        LinearLayout tabRow = Theme.row(this);
        tabRow.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        tabRow.setPadding(Theme.dp(this, 4), Theme.dp(this, 4),
                Theme.dp(this, 4), Theme.dp(this, 4));
        final TextView tabAnim = segPill("Animation");
        final TextView tabVis = segPill("Visibility");
        final TextView tabRefresh = segPill("Refresh");
        tabRow.addView(tabAnim, Theme.lpW(this, 1));
        tabRow.addView(tabVis, Theme.lpW(this, 1));
        tabRow.addView(tabRefresh, Theme.lpW(this, 1));
        host.addView(tabRow, Theme.full());

        final LinearLayout animHost = Theme.col(this);
        final LinearLayout visHost = Theme.col(this);
        final LinearLayout refreshHost = Theme.col(this);
        host.addView(animHost, Theme.full());
        host.addView(visHost, Theme.full());
        host.addView(refreshHost, Theme.full());
        Runnable showAnimTab = () -> {
            refreshSegPill(tabAnim, true); refreshSegPill(tabVis, false);
            refreshSegPill(tabRefresh, false);
            animHost.setVisibility(View.VISIBLE);
            visHost.setVisibility(View.GONE);
            refreshHost.setVisibility(View.GONE);
        };
        Runnable showVisTab = () -> {
            refreshSegPill(tabAnim, false); refreshSegPill(tabVis, true);
            refreshSegPill(tabRefresh, false);
            animHost.setVisibility(View.GONE);
            visHost.setVisibility(View.VISIBLE);
            refreshHost.setVisibility(View.GONE);
        };
        Runnable showRefreshTab = () -> {
            refreshSegPill(tabAnim, false); refreshSegPill(tabVis, false);
            refreshSegPill(tabRefresh, true);
            animHost.setVisibility(View.GONE);
            visHost.setVisibility(View.GONE);
            refreshHost.setVisibility(View.VISIBLE);
        };
        tabAnim.setOnClickListener(v -> showAnimTab.run());
        tabVis.setOnClickListener(v -> showVisTab.run());
        tabRefresh.setOnClickListener(v -> showRefreshTab.run());

        // ---------- Animation tab ----------
        LinearLayout onRow = Theme.row(this);
        Theme.margins(onRow, this, 0, 14, 0, 0);
        onRow.addView(Theme.text(this, "Animation", 14, Theme.TEXT, false),
                Theme.lpW(this, 1));
        Theme.ToggleView onSwitch = Theme.toggle(this, cfg.on);
        onSwitch.setContentDescription("Label animation");
        onRow.addView(onSwitch);
        animHost.addView(onRow);
        onSwitch.setOnCheckedChangeListener((v, on) -> {
            cfg.on = on; saveLabelAnim(id, cfg);
        });

        animHost.addView(sheetHead("TRIGGER"));
        LinearLayout triggerRow = Theme.row(this);
        triggerRow.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        triggerRow.setPadding(Theme.dp(this, 4), Theme.dp(this, 4),
                Theme.dp(this, 4), Theme.dp(this, 4));
        final TextView trigAuto = segPill("Auto duration");
        final TextView trigValue = segPill("Value change");
        triggerRow.addView(trigAuto, Theme.lpW(this, 1));
        triggerRow.addView(trigValue, Theme.lpW(this, 1));
        animHost.addView(triggerRow, Theme.full());

        final LinearLayout autoHost = Theme.col(this);
        animHost.addView(autoHost, Theme.full());
        LinearLayout autoHead = Theme.row(this);
        Theme.margins(autoHead, this, 0, 12, 0, 0);
        autoHead.addView(Theme.text(this, "Animate every", 13, Theme.SUB, false),
                Theme.lpW(this, 1));
        final TextView autoPill = Theme.text(this, cfg.autoSec + " sec",
                12.5f, Theme.ACCENT_DIS, true);
        autoPill.setGravity(Gravity.CENTER);
        autoPill.setBackground(Theme.panel(this, Theme.PANEL2, 10, Theme.ACCENT_DIS));
        autoPill.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        autoHead.addView(autoPill);
        autoHost.addView(autoHead);
        final SeekBar autoSlider = heroSlider(cfg.autoSec - 2, 118); // 2..120s
        autoSlider.setProgressTintList(
                android.content.res.ColorStateList.valueOf(Theme.ACCENT_DIS));
        autoSlider.setThumbTintList(
                android.content.res.ColorStateList.valueOf(Color.WHITE));
        autoHost.addView(autoSlider, Theme.full());
        final List<TextView> autoChips = new ArrayList<>();
        LinearLayout autoChipRow = Theme.row(this);
        final int[] autoSecs = {3, 5, 10, 30, 60};
        for (int i = 0; i < autoSecs.length; i++) {
            final int sec = autoSecs[i];
            TextView chip = sheetChip(sec + "s");
            chip.setOnClickListener(v -> {
                cfg.autoSec = sec;
                autoSlider.setProgress(sec - 2);
                autoPill.setText(sec + " sec");
                refreshAutoChips(autoChips, autoSecs, cfg);
                saveLabelAnim(id, cfg);
            });
            autoChips.add(chip);
            LinearLayout.LayoutParams clp = Theme.lpW(this, 1);
            if (i < autoSecs.length - 1) clp.setMargins(0, 0, Theme.dp(this, 8), 0);
            autoChipRow.addView(chip, clp);
        }
        autoHost.addView(autoChipRow, Theme.full());
        autoSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                int sec = p + 2;
                autoPill.setText(sec + " sec");
                if (fromUser) {
                    cfg.autoSec = sec;
                    refreshAutoChips(autoChips, autoSecs, cfg);
                    store.setLabelAnimation(id, cfg);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                OverlayService.refreshNow();
            }
        });
        refreshAutoChips(autoChips, autoSecs, cfg);

        animHost.addView(sheetHead("ANIMATION CHOICE"));
        LinearLayout choiceRow = Theme.row(this);
        choiceRow.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        choiceRow.setPadding(Theme.dp(this, 4), Theme.dp(this, 4),
                Theme.dp(this, 4), Theme.dp(this, 4));
        final TextView choiceSet = segPill("Set animation");
        final TextView choiceRandom = segPill("Random");
        choiceRow.addView(choiceSet, Theme.lpW(this, 1));
        choiceRow.addView(choiceRandom, Theme.lpW(this, 1));
        animHost.addView(choiceRow, Theme.full());

        final LinearLayout setHost = Theme.col(this);
        animHost.addView(setHost, Theme.full());
        final List<TextView> setChips = new ArrayList<>();
        addTypeChipGrid(setHost, TrafficAnimation.TYPES, setChips, type -> {
            cfg.type = type;
            refreshSetChips(setChips, cfg);
            saveLabelAnim(id, cfg);
        });
        refreshSetChips(setChips, cfg);

        final LinearLayout randomHost = Theme.col(this);
        animHost.addView(randomHost, Theme.full());
        TextView poolNote = Theme.text(this,
                "Tick animations in the random pool (at least 1)",
                12, Theme.FAINT, false);
        Theme.margins(poolNote, this, 2, 10, 0, 0);
        randomHost.addView(poolNote);
        final List<TextView> poolChips = new ArrayList<>();
        addTypeChipGrid(randomHost, TrafficAnimation.EFFECTS, poolChips, type -> {
            if (cfg.pool.contains(type)) {
                if (cfg.pool.size() <= 1) {
                    toast("Keep at least 1 animation in the pool");
                    return;
                }
                cfg.pool.remove(type);
            } else cfg.pool.add(type);
            cfg.pool = LabelAnimations.sanitizePool(cfg.pool, cfg.pool);
            refreshPoolChips(poolChips, cfg);
            saveLabelAnim(id, cfg);
        });
        refreshPoolChips(poolChips, cfg);

        Runnable refreshChoice = () -> {
            refreshSegPill(choiceSet, !cfg.random);
            refreshSegPill(choiceRandom, cfg.random);
            setHost.setVisibility(cfg.random ? View.GONE : View.VISIBLE);
            randomHost.setVisibility(cfg.random ? View.VISIBLE : View.GONE);
        };
        choiceSet.setOnClickListener(v -> {
            cfg.random = false; refreshChoice.run(); saveLabelAnim(id, cfg);
        });
        choiceRandom.setOnClickListener(v -> {
            cfg.random = true; refreshChoice.run(); saveLabelAnim(id, cfg);
        });
        refreshChoice.run();

        Runnable refreshTrigger = () -> {
            refreshSegPill(trigAuto, cfg.autoTrigger());
            refreshSegPill(trigValue, !cfg.autoTrigger());
            autoHost.setVisibility(cfg.autoTrigger() ? View.VISIBLE : View.GONE);
        };
        trigAuto.setOnClickListener(v -> {
            cfg.trigger = LabelAnimations.TRIGGER_AUTO;
            refreshTrigger.run(); saveLabelAnim(id, cfg);
        });
        trigValue.setOnClickListener(v -> {
            cfg.trigger = LabelAnimations.TRIGGER_VALUE;
            refreshTrigger.run(); saveLabelAnim(id, cfg);
        });
        refreshTrigger.run();

        LinearLayout speedHead = Theme.row(this);
        Theme.margins(speedHead, this, 0, 16, 0, 0);
        speedHead.addView(Theme.text(this, "SPEED", 12, Theme.SUB, true),
                Theme.lpW(this, 1));
        final TextView msPill = Theme.text(this, cfg.durationMs() + " ms",
                12.5f, Theme.ACCENT_DIS, true);
        msPill.setGravity(Gravity.CENTER);
        msPill.setBackground(Theme.panel(this, Theme.PANEL2, 10, Theme.ACCENT_DIS));
        msPill.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        speedHead.addView(msPill);
        animHost.addView(speedHead);
        SeekBar speed = heroSlider(cfg.speed, 100);
        speed.setProgressTintList(
                android.content.res.ColorStateList.valueOf(Theme.ACCENT_DIS));
        speed.setThumbTintList(
                android.content.res.ColorStateList.valueOf(Color.WHITE));
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                msPill.setText(TrafficAnimation.durationForSpeed(p) + " ms");
                if (fromUser) {
                    cfg.speed = p;
                    store.setLabelAnimation(id, cfg);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                OverlayService.refreshNow();
            }
        });
        animHost.addView(speed, Theme.full());
        LinearLayout speedLabels = Theme.row(this);
        speedLabels.addView(Theme.text(this, "Slow", 12.5f, Theme.FAINT, false),
                Theme.lpW(this, 1));
        TextView normal = Theme.text(this, "Normal", 12.5f, Theme.TEXT, false);
        normal.setGravity(Gravity.CENTER);
        speedLabels.addView(normal, Theme.lpW(this, 1));
        TextView fast = Theme.text(this, "Fast", 12.5f, Theme.FAINT, false);
        fast.setGravity(Gravity.END);
        speedLabels.addView(fast, Theme.lpW(this, 1));
        animHost.addView(speedLabels);

        TextView previewBtn = Theme.text(this, "▶  Preview", 16,
                Color.rgb(8, 38, 34), true);
        previewBtn.setGravity(Gravity.CENTER);
        previewBtn.setBackground(Theme.gradientPanel(this,
                Theme.ACCENT_DIS, Color.rgb(183, 255, 225), 16));
        previewBtn.setPadding(0, Theme.dp(this, 14), 0, Theme.dp(this, 14));
        Theme.margins(previewBtn, this, 0, 18, 0, 0);
        previewBtn.setOnClickListener(v -> {
            String picked = cfg.pickType();
            if (!TrafficAnimation.isAnimated(picked))
                picked = TrafficAnimation.BARREL;
            animateLabelSample(sample, cfg, picked);
            if (!OverlayService.previewLabelAnimation(id, picked))
                toast("Overlay off — preview shown here");
        });
        animHost.addView(previewBtn, Theme.full());

        // ---------- Visibility tab ----------
        visHost.addView(sheetHead("SHOW LABEL WHEN"));
        final List<TextView> condRows = new ArrayList<>();
        final LinearLayout thresholdHost = Theme.col(this);
        final TextView thresholdUnit = Theme.text(this, "", 12.5f, Theme.FAINT, false);
        final EditText thresholdInput = new EditText(this);
        final TextView visNow = Theme.text(this, "", 12.5f, Theme.SUB, false);
        Runnable refreshVis = () -> {
            for (int i = 0; i < condRows.size(); i++) {
                boolean sel = LabelVisibility.CONDITIONS[i].equals(vis.condition);
                TextView row = condRows.get(i);
                row.setText((sel ? "✓  " : "○  ") + LabelVisibility.LABELS[i]);
                row.setBackground(sel
                        ? Theme.gradientPanel(this, Theme.ACCENT_DIS,
                                Color.rgb(183, 255, 225), 14)
                        : Theme.panel(this, Theme.PANEL2, 14, Theme.BORDER_SOFT));
                row.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
                row.setTypeface(Typeface.create("sans-serif",
                        sel ? Typeface.BOLD : Typeface.NORMAL));
            }
            thresholdHost.setVisibility(
                    vis.needsThreshold() ? View.VISIBLE : View.GONE);
            if (vis.condition.startsWith("batt_"))
                thresholdUnit.setText("Battery percent (0–100)");
            else if (vis.needsValue())
                thresholdUnit.setText("Label's main number in its shown unit"
                        + " (Network = KB/s, durations = minutes). "
                        + "No numeric value = label always shows.");
            Battery b = new Battery(this);
            String v = metrics.value(id, b);
            String reason = metrics.hiddenReason(id, b, v);
            String now = reason != null ? "Now: " + reason : "Now: visible";
            if ("network".equals(id)
                    && !Battery.networkVisible(Battery.networkTotalBps()))
                now += " · also hidden <30KB/s";
            if (def.precise && !store.preciseGranted())
                now += store.shizukuEnabled()
                        ? " · Shizuku/Root required"
                        : " · Shizuku off · Root not granted";
            visNow.setText(now);
        };
        for (int i = 0; i < LabelVisibility.CONDITIONS.length; i++) {
            final String cond = LabelVisibility.CONDITIONS[i];
            TextView row = Theme.text(this, LabelVisibility.LABELS[i],
                    13.5f, Theme.TEXT, false);
            row.setPadding(Theme.dp(this, 14), Theme.dp(this, 11),
                    Theme.dp(this, 14), Theme.dp(this, 11));
            Theme.margins(row, this, 0, i == 0 ? 0 : 8, 0, 0);
            row.setOnClickListener(v -> {
                vis.condition = cond;
                vis.threshold = LabelVisibility.clampThreshold(cond,
                        vis.needsThreshold() ? vis.threshold
                                : LabelVisibility.defaultThreshold(cond));
                if (!thresholdInput.hasFocus())
                    thresholdInput.setText(LabelVisibility.trim(vis.threshold));
                store.setLabelVisibility(id, vis);
                refreshVis.run();
                OverlayService.refreshNow(); updatePreview(); updateLabelsLive();
            });
            condRows.add(row);
            visHost.addView(row, Theme.full());
        }
        Theme.margins(thresholdHost, this, 0, 14, 0, 0);
        thresholdHost.addView(Theme.text(this, "THRESHOLD", 12, Theme.SUB, true));
        thresholdInput.setSingleLine(true);
        thresholdInput.setText(LabelVisibility.trim(vis.threshold));
        thresholdInput.setTextColor(Theme.TEXT);
        thresholdInput.setHint("Threshold");
        thresholdInput.setHintTextColor(Theme.FAINT);
        thresholdInput.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        thresholdInput.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        thresholdInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        Theme.margins(thresholdInput, this, 0, 8, 0, 6);
        thresholdHost.addView(thresholdInput, Theme.full());
        thresholdHost.addView(thresholdUnit);
        thresholdInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b2, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b2, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                try {
                    double v = Double.parseDouble(e.toString().trim());
                    vis.threshold = LabelVisibility.clampThreshold(
                            vis.condition, v);
                    store.setLabelVisibility(id, vis);
                    refreshVis.run();
                    OverlayService.refreshNow(); updatePreview();
                } catch (Exception ignored) { /* keep last valid threshold */ }
            }
        });
        visHost.addView(thresholdHost, Theme.full());
        Theme.margins(visNow, this, 2, 14, 0, 0);
        visHost.addView(visNow);
        refreshVis.run();

        // ---------- Refresh tab (v1.10.13) ----------
        refreshHost.addView(sheetHead("RECOMPUTE THIS LABEL EVERY"));
        if (!LabelRefresh.configurable(id)) {
            refreshHost.addView(Theme.text(this,
                    "Lyrics follow the music timing and cannot use a refresh interval.",
                    12.5f, Theme.SUB, false));
        } else {
            final List<TextView> refreshRows = new ArrayList<>();
            Runnable refreshRefresh = () -> {
                int cur = store.labelRefreshMs(id);
                for (int i = 0; i < refreshRows.size(); i++) {
                    boolean sel = LabelRefresh.OPTIONS_MS[i] == cur;
                    TextView row = refreshRows.get(i);
                    String note = LabelRefresh.OPTIONS_MS[i]
                            == LabelRefresh.defaultFor(id)
                            ? "  (default)" : "";
                    row.setText((sel ? "\u2713  " : "\u25cb  ")
                            + LabelRefresh.OPTION_LABELS[i] + note);
                    row.setBackground(sel
                            ? Theme.gradientPanel(this, Theme.ACCENT_DIS,
                                    Color.rgb(183, 255, 225), 14)
                            : Theme.panel(this, Theme.PANEL2, 14,
                                    Theme.BORDER_SOFT));
                    row.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
                    row.setTypeface(Typeface.create("sans-serif",
                            sel ? Typeface.BOLD : Typeface.NORMAL));
                }
            };
            for (int i = 0; i < LabelRefresh.OPTIONS_MS.length; i++) {
                final int ms = LabelRefresh.OPTIONS_MS[i];
                TextView row = Theme.text(this, "", 13.5f, Theme.TEXT, false);
                row.setPadding(Theme.dp(this, 14), Theme.dp(this, 11),
                        Theme.dp(this, 14), Theme.dp(this, 11));
                Theme.margins(row, this, 0, i == 0 ? 0 : 8, 0, 0);
                row.setOnClickListener(v -> {
                    store.setLabelRefreshMs(id, ms);
                    DebugLog.log("SETTINGS", "label refresh " + id
                            + "=" + ms + "ms");
                    refreshRefresh.run();
                    OverlayService.refreshNow(); updatePreview();
                });
                refreshRows.add(row);
                refreshHost.addView(row, Theme.full());
            }
            TextView refreshNote = Theme.text(this,
                    "Slower = less CPU/battery. The shown value holds between refreshes; plugging/unplugging updates at once.",
                    12.5f, Theme.FAINT, false);
            Theme.margins(refreshNote, this, 2, 14, 0, 0);
            refreshHost.addView(refreshNote);
            refreshRefresh.run();
        }
        showAnimTab.run();

        scroll.addView(host, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll)
                .setPositiveButton("Done", null).create();
        dialog.setOnDismissListener(d -> {
            if ("labels".equals(tab)) rebuildLabelListOnly();
        });
        if (dialog.getWindow() != null)
            dialog.getWindow().setBackgroundDrawable(
                    Theme.panel(this, Theme.PANEL3, 28, 0));
        dialog.show();
        applyDialogBars(dialog);
        if (landscapeAdjust && dialog.getWindow() != null
                && Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = dialog.getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.statusBars()
                    | WindowInsets.Type.navigationBars());
        }
    }
    void saveLabelAnim(String id, LabelAnimations.Config cfg) {
        store.setLabelAnimation(id, cfg);
        OverlayService.refreshNow();
        updatePreview();
    }
    TextView sheetHead(String s) {
        TextView t = Theme.text(this, s, 12, Theme.SUB, true);
        t.setLetterSpacing(0.08f);
        Theme.margins(t, this, 2, 16, 0, 8);
        return t;
    }
    TextView segPill(String s) {
        TextView t = Theme.text(this, s, 13, Theme.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(Theme.dp(this, 6), Theme.dp(this, 9),
                Theme.dp(this, 6), Theme.dp(this, 9));
        return t;
    }
    void refreshSegPill(TextView pill, boolean sel) {
        pill.setBackground(sel
                ? Theme.gradientPanel(this, Theme.ACCENT_DIS,
                        Color.rgb(183, 255, 225), 999)
                : Theme.panel(this, Color.TRANSPARENT, 999, 0));
        pill.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
        pill.setTypeface(Typeface.create("sans-serif",
                sel ? Typeface.BOLD : Typeface.NORMAL));
    }
    TextView sheetChip(String s) {
        TextView chip = Theme.text(this, s, 11.5f, Theme.TEXT, false);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.setPadding(Theme.dp(this, 3), Theme.dp(this, 9),
                Theme.dp(this, 3), Theme.dp(this, 9));
        return chip;
    }
    interface TypePick { void pick(String type); }
    /** 4-per-row chip grid of animation types (approved image 2). */
    void addTypeChipGrid(LinearLayout host, String[] types,
                         List<TextView> chipsOut, TypePick onPick) {
        for (int start = 0; start < types.length; start += 4) {
            LinearLayout row = Theme.row(this);
            Theme.margins(row, this, 0, start == 0 ? 8 : 8, 0, 0);
            for (int i = start; i < Math.min(start + 4, types.length); i++) {
                final String type = types[i];
                int labelIdx = java.util.Arrays.asList(
                        TrafficAnimation.TYPES).indexOf(type);
                TextView chip = sheetChip(
                        TrafficAnimation.SHORT_LABELS[labelIdx]);
                chip.setOnClickListener(v -> onPick.pick(type));
                chipsOut.add(chip);
                LinearLayout.LayoutParams clp = Theme.lpW(this, 1);
                if (i % 4 != 3) clp.setMargins(0, 0, Theme.dp(this, 8), 0);
                row.addView(chip, clp);
            }
            // pad a short last row so chips keep equal width
            int inRow = Math.min(4, types.length - start);
            for (int i = inRow; i < 4; i++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams slp = Theme.lpW(this, 1);
                if (i % 4 != 3) slp.setMargins(0, 0, Theme.dp(this, 8), 0);
                row.addView(spacer, slp);
            }
            host.addView(row, Theme.full());
        }
    }
    void styleSheetChip(TextView chip, boolean sel, boolean tick) {
        chip.setBackground(sel
                ? Theme.gradientPanel(this, Theme.ACCENT_DIS,
                        Color.rgb(183, 255, 225), 999)
                : Theme.panel(this, Theme.PANEL2, 999, Theme.BORDER_SOFT));
        chip.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
        chip.setTypeface(Typeface.create("sans-serif",
                sel ? Typeface.BOLD : Typeface.NORMAL));
        String base = chip.getText().toString().replace("✓ ", "");
        chip.setText(tick && sel ? "✓ " + base : base);
    }
    void refreshSetChips(List<TextView> chips, LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i),
                    TrafficAnimation.TYPES[i].equals(cfg.type), false);
    }
    void refreshPoolChips(List<TextView> chips, LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i),
                    cfg.pool.contains(TrafficAnimation.EFFECTS[i]), true);
    }
    void refreshAutoChips(List<TextView> chips, int[] secs,
                          LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i), secs[i] == cfg.autoSec, false);
    }
    void animateLabelSample(final OutlineTextView sample,
                            LabelAnimations.Config cfg, String pickedType) {
        final String type = TrafficAnimation.isAnimated(pickedType)
                ? TrafficAnimation.normalize(pickedType)
                : TrafficAnimation.BARREL;
        AnimFx.reset(sample);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        int duration = TrafficAnimation.BOUNCE.equals(type)
                ? TrafficAnimation.bounceDurationMs(cfg.speed)
                : cfg.durationMs();
        a.setDuration(duration);
        if (TrafficAnimation.BOUNCE.equals(type)) {
            // Sheet sample = same exact first Bounce as the overlay.
            a.setInterpolator(
                    new android.view.animation.BounceInterpolator());
            DebugLog.log("ANIM", "bounce start sample origin=preview-sheet"
                    + " scale=0.55->1 alpha=0.35->1 duration=" + duration
                    + "ms pivot=center interpolator=bounce");
        }
        AnimFx.applyValue(sample, type, 0f,
                Math.max(sample.getWidth(), Theme.dp(this, 60)),
                getResources().getDisplayMetrics().density);
        a.addUpdateListener(v -> {
            float p = TrafficAnimation.clampFraction((Float) v.getAnimatedValue());
            AnimFx.applyValue(sample, type, p,
                    Math.max(sample.getWidth(), Theme.dp(this, 60)),
                    getResources().getDisplayMetrics().density);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator anim) {
                AnimFx.reset(sample);
            }
            @Override public void onAnimationCancel(android.animation.Animator anim) {
                AnimFx.reset(sample);
            }
        });
        a.start();
    }

    // ================= SETTINGS =================
    String appVersionName() {
        // Changelog.CURRENT_VERSION is kept equal to build.sh
        // VERSION_NAME by test; no PackageManager IPC on main.
        return Changelog.CURRENT_VERSION;
    }
    void buildSettings(LinearLayout page) {
        // Settings header + version pill (approved image v1.6.3-beta).
        LinearLayout titleRow = Theme.row(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Theme.text(this, "Settings", 20, Theme.TEXT, true),
                Theme.lpW(this, 1));
        TextView verPill = Theme.text(this, "v" + appVersionName(),
                11.5f, Theme.SUB, false);
        verPill.setSingleLine(true);
        verPill.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        verPill.setPadding(Theme.dp(this, 10), Theme.dp(this, 4),
                Theme.dp(this, 10), Theme.dp(this, 4));
        titleRow.addView(verPill);
        Theme.margins(titleRow, this, 0, 0, 0, 10);
        page.addView(titleRow);

        page.addView(sectionHead("ACCESS"));
        LinearLayout access = card(page);
        access.addView(accessSwitchRow(true));
        access.addView(accessDivider());
        access.addView(accessSwitchRow(false));
        access.addView(accessDivider());
        access.addView(accessRow("refresh", "Precise reading test",
                Precise.diagnostics(store), v -> {
                    if (!Precise.available(store)) {
                        toast(!store.shizukuEnabled() && !store.rootEnabled()
                                ? "Shizuku/Root are OFF"
                                : "Grant Shizuku or Root first");
                        return;
                    }
                    showShizukuDiagnostics();
                }));
        rootAccessCard(access);

        // Phase 6 grouping: Access / Permissions / General /
        // Lyrics (below General, owner v1.8.2) / Alerts / Data / About.
        page.addView(sectionHead("PERMISSIONS"));
        LinearLayout permissions = card(page);
        permissions.addView(accessRow("tag", "Overlay permission",
                Settings.canDrawOverlays(this)
                        ? "Granted · Android may hide it over Settings"
                        : "Tap to grant", v -> openSettingsIntent(
                        new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())),
                        "Could not open overlay permission")));
        permissions.addView(accessRow("sliders", "Usage Access", hasUsageAccess() ? "Granted" : "Tap to grant", v ->
                openSettingsIntent(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                        "Could not open usage access")));
        permissions.addView(accessRow("battery", "Battery unrestricted",
                isBatteryUnrestricted() ? "Granted" : "Tap to check", v -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        openSettingsIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                "Could not open battery settings");
                    }
                }));
        permissions.addView(accessRow("bell", "Notifications",
                notificationsGranted() ? "Granted" : "Tap to grant",
                v -> requestNotifications()));

        page.addView(sectionHead("GENERAL"));
        LinearLayout general = card(page);
        general.addView(switchRow("grid", "QS tile", "Quick settings tile enabled", "qs_tile", true, null));
        general.addView(accessRow("grid", "Add Overlay QS tile",
                Build.VERSION.SDK_INT >= 33 ? "Ask Android to add it"
                        : "Add from Quick Settings edit",
                v -> requestAddQsTile(false)));
        general.addView(accessRow("music", "Add Lyrics QS tile",
                Build.VERSION.SDK_INT >= 33 ? "Ask Android to add it"
                        : "Add from Quick Settings edit",
                v -> requestAddQsTile(true)));
        general.addView(switchRow("power", "Start on boot", "Show overlay after restart", "start_boot", true, null));
        general.addView(draggableSettingsRow());
        general.addView(switchRow("bell", "Charging notification", "Persistent notification",
                "charging_notification", true, () -> {
                    if (store.getBool("charging_notification", true))
                        requestNotifications(); // explicit enable only
                    reconcileService(); OverlayService.refreshNow();
                }));
        general.addView(switchRow("refresh", "Combine up/down traffic",
                "Network label: one total speed instead of ↓ / ↑",
                "combine_traffic", false, () -> { OverlayService.refreshNow(); updatePreview(); }));
        general.addView(switchRow("sliders", "Auto mode switching", "Landscape, charging, gaming",
                "auto_mode", true, () -> {
                    store.clearAutoOverride();
                    if (store.autoMode()) OverlayService.autoCheckNow();
                    else OverlayService.refreshNow();
                }));
        general.addView(timeFormatSettingsRow());
        // No Overlay master ON/OFF row in Settings (owner v1.6.3):
        // Home switch, Modes hero toggle and QS tile remain.

        // Lyrics card directly below General (owner v1.8.2).
        page.addView(sectionHead("LYRICS"));
        LinearLayout lyricsCard = card(page);
        lyricsCard.addView(lyricsMasterRow());
        lyricsCard.addView(accessRow("music", "Lyrics Providers",
                Lyrics.hasNotificationAccess(this)
                        ? "Priority, keys, cache" : "Needs notification access",
                v -> showSubPage("lyrics")));

        page.addView(sectionHead("BROADCAST FEED"));
        LinearLayout broadcastCard = card(page);
        broadcastCard.addView(broadcastMasterRow());
        broadcastCard.addView(accessRow("bell", "Broadcast Feed",
                Broadcast.masterOn(store)
                        ? "Banner, holidays, conditions, news, calendar"
                        : "OFF \u00B7 tap to set up",
                v -> showSubPage("broadcast")));

        // No Traffic Animation section (removed v1.5.3-beta): animation
        // lives inside each label (Labels > label > Animation).
        page.addView(sectionHead("ALERTS"));
        buildAlertsSection(page);

        page.addView(sectionHead("DATA"));
        LinearLayout data = card(page);
        LinearLayout dataRow = Theme.row(this);
        TextView export = Theme.pillButton(this, "Export", false, v -> exportSettings());
        TextView imp = Theme.pillButton(this, "Import", false, v -> importSettings());
        dataRow.addView(export, actLp());
        dataRow.addView(imp, actLpLast());
        data.addView(dataRow);

        // Monitor items fold into Data (Phase 6 grouping).
        LinearLayout monitor = data;
        android.os.Debug.MemoryInfo mi = new android.os.Debug.MemoryInfo();
        android.os.Debug.getMemoryInfo(mi);
        kv(monitor, "App memory (PSS)", memoryBreakdownText(mi.getTotalPss(), mi.nativePss, mi.dalvikPss, mi.otherPss));
        monitor.addView(switchRow("image", "Burn-in protection", "Periodic 1-pixel shift",
                "burn_in", false, null));
        monitor.addView(accessRow("battery", "Design capacity", store.designMah() + " mAh", v -> {
            EditText input = new EditText(this);
            input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            input.setText(String.valueOf(store.designMah()));
            new AlertDialog.Builder(this).setTitle("Design capacity (mAh)").setView(input)
                    .setPositiveButton("Save", (d, w) -> {
                        try {
                            int v2 = Integer.parseInt(input.getText().toString().trim());
                            if (v2 >= 100) store.putInt("design_mah", v2);
                        } catch (Exception ignored) {}
                        showTab(tab, false);
                    }).setNegativeButton("Cancel", null).show();
        }));
        monitor.addView(accessRow("game", "Game apps", "For Gaming detection", v -> {
            EditText input = new EditText(this);
            input.setHint("Package names, comma separated");
            input.setText(store.getStr("game_packages", ""));
            new AlertDialog.Builder(this).setTitle("Game apps").setView(input)
                    .setPositiveButton("Save", (d, w) -> {
                        store.putStr("game_packages", input.getText().toString().trim());
                        showTab(tab, false);
                    }).setNegativeButton("Cancel", null).show();
        }));
        data.addView(accessRow("tag", "Debug mode",
                "Logs, filters and export", v -> showSubPage("debug")));
        page.addView(sectionHead("ABOUT"));
        LinearLayout about = card(page);
        about.addView(accessRow("gear", "App version",
                "v" + appVersionName(), v -> showSubPage("whatsnew")));
        TextView reset = Theme.smallButton(this, "Reset all settings", v ->
                new AlertDialog.Builder(this).setTitle("Reset all settings?")
                        .setMessage("Modes, labels, positions and preferences return to defaults.")
                        .setPositiveButton("Reset", (d, w) -> {
                            store.resetAll(); editModeId = "normal"; labelSearch = "";
                            DebugLog.setEnabled(this, true);
                            Precise.setMasterEnabled(store.shizukuEnabled());
                            reconcileService(); // overlay default OFF: labels+tile sync
                            showTab("home", false);
                        }).setNegativeButton("Cancel", null).show());
        Theme.margins(reset, this, 0, 6, 0, 0);
        page.addView(reset);
    }

    /** Debug mode PAGE (approved image, v1.6.6-beta): pushed page, back
     *  arrow, no tab bar. Debug log toggle,
     *  overlay flashing counters (window add/remove/update per minute),
     *  Root precise fetch count, All/Overlay/Root/Errors filter, last
     *  events monospace scroll (latest at bottom), Copy/Share/Clear.
     *  Logs stay on this device until user copies/shares. */

    /** Lyrics Providers page (approved image v1.7.1): provider priority
     *  (drag), enable/disable, API key/token per provider (stored only
     *  on this device, excluded from export), test, synced/plain rules,
     *  cache, offset, max width, marquee, paused behaviour. Providers
     *  without a usable official lyrics API say so honestly. */
    java.util.List<Lyrics.Cand> lyricsCandidates;
    String lyricsManualMsg = "";

    View broadcastMasterRow() {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge("bell"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        texts.addView(Theme.text(this, "Banner", 13.5f, Theme.TEXT, false));
        final TextView sub = Theme.text(this, Broadcast.masterOn(store)
                ? "ON \u00B7 QS tile: Broadcast"
                : "OFF \u00B7 no fetch or rotate work",
                12, Theme.FAINT, false);
        texts.addView(sub);
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this, Broadcast.masterOn(store));
        broadcastMasterToggle = sw; broadcastMasterSub = sub;
        sw.setContentDescription("Broadcast banner");
        sw.setOnCheckedChangeListener((v, on) -> {
            Broadcast.setMasterOn(this, store, on);
            sub.setText(on ? "ON \u00B7 QS tile: Broadcast"
                    : "OFF \u00B7 no fetch or rotate work");
            if (on) {
                requestBroadcastPermissions();
                reconcileService();
            }
            OverlayService.broadcastChanged();
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, "Broadcast banner");
        r.setForeground(UiFactory.rippleFg(this, 14));
        return r;
    }
    View broadcastSwitch(String icon, String label, String sub,
                         String key, boolean def) {
        return switchRow(icon, label, sub, key, def, () -> {
            if (key.startsWith("bc_cond_"))
                store.putLong("bc_conditions_at", 0);
            // Count days ON = show one right now, not after
            // the rotation comes round (owner v1.10.8).
            if ("bc_countday".equals(key)
                    && store.getBool(key, def))
                OverlayService.broadcastFocus("countday");
            else OverlayService.broadcastChanged();
        });
    }
    /** Subtitle TextView of an accessRow/switchRow, for
     *  in-place value updates (no page rebuild = no flash). */
    static TextView rowSub(View row) {
        if (!(row instanceof LinearLayout)) return null;
        LinearLayout r = (LinearLayout) row;
        if (r.getChildCount() < 2
                || !(r.getChildAt(1) instanceof LinearLayout))
            return null;
        LinearLayout texts = (LinearLayout) r.getChildAt(1);
        return texts.getChildCount() > 1
                && texts.getChildAt(1) instanceof TextView
                ? (TextView) texts.getChildAt(1) : null;
    }
    /** Broadcast picker row: choosing updates ONLY this row's
     *  subtitle in place; page/scroll never rebuild (v1.10.5
     *  screen-flash fix, audited for every Broadcast picker). */
    View broadcastChoiceRow(String icon, String label,
            java.util.function.Supplier<String> sub,
            java.util.function.Supplier<String[]> labels,
            java.util.function.IntSupplier current,
            java.util.function.IntConsumer pick, Runnable after) {
        final View[] self = new View[1];
        View row = accessRow(icon, label, sub.get(), v ->
                new AlertDialog.Builder(this).setTitle(label)
                        .setSingleChoiceItems(labels.get(),
                                current.getAsInt(), (d, w) -> {
                            pick.accept(w);
                            d.dismiss();
                            TextView sv = rowSub(self[0]);
                            if (sv != null) sv.setText(sub.get());
                            OverlayService.broadcastChanged();
                            if (after != null) after.run();
                        }).setNegativeButton("Cancel", null).show());
        self[0] = row;
        return row;
    }
    /** Numeric stepper like labels/lyrics: value updates in
     *  place, hold to repeat, no page rebuild. */
    View broadcastStepperRow(String label, String key, int def,
                             int min, int max, int step, String unit) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(iconBadge("sliders"));
        TextView lt = Theme.text(this, label, 13.5f, Theme.TEXT, false);
        Theme.margins(lt, this, 10, 0, 8, 0);
        r.addView(lt, Theme.lpW(this, 1));
        final TextView val = Theme.text(this,
                Math.max(min, Math.min(max,
                        store.getInt(key, def))) + unit,
                13, Theme.SUB, true);
        val.setGravity(Gravity.CENTER);
        Theme.margins(val, this, 8, 0, 8, 0);
        java.util.function.IntConsumer doStep = delta -> {
            int next = steppedValue(
                    Math.max(min, Math.min(max,
                            store.getInt(key, def))),
                    delta, min, max);
            store.putInt(key, next);
            val.setText(next + unit);
            OverlayService.broadcastChanged();
        };
        TextView minus = Theme.pillButton(this, "\u2212", false, v -> {});
        attachHoldRepeat(minus, () -> doStep.accept(-step));
        TextView plus = Theme.pillButton(this, "+", false, v -> {});
        attachHoldRepeat(plus, () -> doStep.accept(step));
        r.addView(minus); r.addView(val); r.addView(plus);
        return r;
    }
    /** Play the chosen Broadcast transition on the settings
     *  preview sample (and the real centre item when shown). */
    void animateBroadcastPreview() {
        final OutlineTextView sample = broadcastPreview;
        if (sample == null) return;
        String type = Broadcast.resolveAnimation(
                Broadcast.animation(store),
                new java.util.Random().nextInt());
        if (broadcastPreviewAnim != null) {
            broadcastPreviewAnim.cancel(); broadcastPreviewAnim = null;
        }
        AnimFx.reset(sample);
        int duration = Broadcast.animationDurationMs(type,
                sample.getText().length(),
                Broadcast.animationMs(store));
        OverlayService.previewBroadcastAnimation();
        if (duration <= 0) return; // None
        float density = getResources().getDisplayMetrics().density;
        sample.setSelected(false);
        sample.setLayerType("Blur".equals(type)
                ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE,
                null);
        AnimFx.applyBroadcast(sample, type, 0f, density);
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        broadcastPreviewAnim = a;
        a.setDuration(duration);
        a.setInterpolator(AnimFx.broadcastInterpolator(type));
        a.addUpdateListener(v -> AnimFx.applyBroadcast(sample, type,
                TrafficAnimation.clampFraction(
                        (Float) v.getAnimatedValue()), density));
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(
                    android.animation.Animator anim) {
                if (broadcastPreviewAnim == anim)
                    broadcastPreviewAnim = null;
                AnimFx.reset(sample);
                sample.setLayerType(View.LAYER_TYPE_NONE, null);
            }
            @Override public void onAnimationCancel(
                    android.animation.Animator anim) {
                if (broadcastPreviewAnim == anim)
                    broadcastPreviewAnim = null;
                AnimFx.reset(sample);
                sample.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        a.start();
    }
    /** Broadcast Feed page: plain-text centre preview (v1.10.1,
     *  overlay-style, no pill), CONTENT toggles, PLAYBACK &
     *  LOCATION, then conditions, keywords, calendar, per-source
     *  refresh and per-mode show. */
    void buildBroadcastPage(LinearLayout page) {
        Broadcast.migrateKeys(store, true); // v1.10.2 cache-key fix
        subPageHeader(page, "Broadcast Feed",
                "Rotating plain text in the centre of the status bar, "
                + "like the other overlay labels.");
        // Plain-text preview: transparent, centred, mode style.
        store.loadModes();
        Store.Mode cm = store.currentMode();
        java.util.List<Broadcast.Item> preview =
                Broadcast.items(this, store);
        broadcastPreview = new OutlineTextView(this, true);
        broadcastPreview.setText(preview.isEmpty()
                ? "Raining now 31\u00B0C" : preview.get(0).text);
        broadcastPreview.setTextSize(Math.max(cm.textSize, 13f));
        broadcastPreview.setLetterSpacing(cm.letterSpacing);
        broadcastPreview.setTypeface(
                OverlayService.fontFor(cm.font));
        broadcastPreview.setFx(cm.outlineOn, cm.outlineStrength,
                cm.shadowOn, cm.shadowStrength);
        broadcastPreview.setTextColor(Color.WHITE);
        broadcastPreview.warmGlyphs(Broadcast.EMOJI_WARM);
        broadcastPreview.setGravity(Gravity.CENTER);
        broadcastPreview.setSingleLine(true);
        broadcastPreview.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        broadcastPreview.setBackgroundColor(Color.TRANSPARENT);
        broadcastPreview.setCameraDistance(6000f
                * getResources().getDisplayMetrics().density);
        broadcastPreview.setContentDescription(
                "Broadcast preview, tap to preview animation");
        broadcastPreview.setOnClickListener(
                v -> animateBroadcastPreview());
        LinearLayout.LayoutParams previewLp = Theme.full();
        previewLp.setMargins(Theme.dp(this, 18), Theme.dp(this, 6),
                Theme.dp(this, 18), Theme.dp(this, 14));
        page.addView(broadcastPreview, previewLp);

        page.addView(sectionHead("CONTENT"));
        LinearLayout content = card(page);
        content.addView(broadcastMasterRow());
        content.addView(broadcastSwitch("music",
                "Prioritize lyric mode",
                "Lyrics showing = banner fetch/rotate fully off",
                "bc_prioritize_lyric", true));
        content.addView(broadcastSwitch("grid", "Global holidays",
                "Worldwide observance days \u00B7 day itself only",
                "bc_world", true));
        final View[] localHolidayRow = new View[1];
        java.util.function.Supplier<String> localSub = () ->
                Broadcast.countryName(Broadcast.countryCode(store))
                        + (Broadcast.subdivisionName(store).isEmpty()
                                ? "" : " \u00B7 "
                                        + Broadcast.subdivisionName(store))
                        + " \u00B7 day itself only";
        localHolidayRow[0] = broadcastSwitch("grid", "Local holidays",
                Broadcast.countryName(Broadcast.countryCode(store))
                        + (Broadcast.subdivisionName(store).isEmpty()
                                ? "" : " \u00B7 "
                                        + Broadcast.subdivisionName(store))
                        + " \u00B7 day itself only",
                "bc_malaysia", true);
        content.addView(localHolidayRow[0]);
        content.addView(broadcastSwitch("calendar", "Count days",
                "Your custom name + date countdowns",
                "bc_countday", true));
        content.addView(broadcastSwitch("temp", "Current conditions",
                "Weather, humidity and temperature \u00B7 not forecast",
                "bc_conditions", true));
        content.addView(broadcastSwitch("tag", "News keywords",
                "Headlines matching your keywords", "bc_news", false));
        content.addView(broadcastSwitch("calendar", "Calendar",
                "Upcoming events and reminders", "bc_calendar", true));

        page.addView(sectionHead("LOCAL HOLIDAYS"));
        LinearLayout hol = card(page);
        final View[] stateRow = new View[1];
        java.util.function.Supplier<String> stateSub = () ->
                Broadcast.subdivisionsOf(Broadcast.countryCode(store))
                                .length == 0
                        ? "National holidays only"
                        : Broadcast.subdivisionName(store).isEmpty()
                        ? "National holidays only"
                        : Broadcast.subdivisionName(store) + " + national";
        Runnable syncLocalSubs = () -> {
            TextView a = rowSub(localHolidayRow[0]);
            if (a != null) a.setText(localSub.get());
            TextView b = rowSub(stateRow[0]);
            if (b != null) b.setText(stateSub.get());
        };
        hol.addView(broadcastChoiceRow("grid", "Country",
                () -> Broadcast.countryName(Broadcast.countryCode(store))
                        + " \u00B7 full year cached once",
                () -> {
                    String[] labels =
                            new String[Broadcast.COUNTRIES.length];
                    for (int i = 0; i < labels.length; i++)
                        labels[i] = Broadcast.COUNTRIES[i][1];
                    return labels;
                },
                () -> {
                    for (int i = 0; i < Broadcast.COUNTRIES.length; i++)
                        if (Broadcast.COUNTRIES[i][0].equals(
                                Broadcast.countryCode(store))) return i;
                    return 0;
                },
                w -> {
                    store.putStr("bc_country",
                            Broadcast.COUNTRIES[w][0]);
                    store.putStr("bc_subdivision", "");
                }, syncLocalSubs));
        stateRow[0] = broadcastChoiceRow("grid", "State / province",
                stateSub,
                () -> {
                    String[][] subs = Broadcast.subdivisionsOf(
                            Broadcast.countryCode(store));
                    String[] labels = new String[subs.length + 1];
                    labels[0] = "National only";
                    for (int i = 0; i < subs.length; i++)
                        labels[i + 1] = subs[i][1];
                    return labels;
                },
                () -> {
                    String[][] subs = Broadcast.subdivisionsOf(
                            Broadcast.countryCode(store));
                    for (int i = 0; i < subs.length; i++)
                        if (subs[i][0].equals(
                                Broadcast.subdivisionCode(store)))
                            return i + 1;
                    return 0;
                },
                w -> {
                    String[][] subs = Broadcast.subdivisionsOf(
                            Broadcast.countryCode(store));
                    store.putStr("bc_subdivision",
                            w == 0 || w - 1 >= subs.length
                                    ? "" : subs[w - 1][0]);
                }, syncLocalSubs);
        hol.addView(stateRow[0]);

        page.addView(sectionHead("COUNT DAYS"));
        LinearLayout cd = card(page);
        java.util.List<Broadcast.CountDay> cds =
                Broadcast.countDays(store);
        if (cds.isEmpty())
            cd.addView(Theme.text(this,
                    "No count days yet. Add a name and a date.",
                    12.5f, Theme.FAINT, false));
        for (final Broadcast.CountDay item : cds) {
            LinearLayout row = Theme.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Theme.dp(this, 4), 0, Theme.dp(this, 4));
            TextView chip = Theme.text(this,
                    Broadcast.countDayText(item,
                            System.currentTimeMillis()),
                    13, Theme.TEXT, true);
            chip.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
            chip.setPadding(Theme.dp(this, 12), Theme.dp(this, 5),
                    Theme.dp(this, 12), Theme.dp(this, 5));
            row.addView(chip, Theme.lpW(this, 1));
            row.addView(Theme.smallButton(this, "Delete", v -> {
                java.util.List<Broadcast.CountDay> next =
                        Broadcast.countDays(store);
                next.removeIf(c -> c.name.equals(item.name)
                        && c.y == item.y && c.mo == item.mo
                        && c.d == item.d);
                Broadcast.setCountDays(store, next);
                cd.removeView(row); // in place, no flash
                OverlayService.broadcastChanged();
            }));
            cd.addView(row);
        }
        cd.addView(accessRow("plus", "Add count day",
                "Custom name + date, e.g. Trip \u00B7 12 days", v -> {
                    EditText input = new EditText(this);
                    input.setHint("Name, e.g. Trip");
                    new AlertDialog.Builder(this)
                            .setTitle("Count day name").setView(input)
                            .setPositiveButton("Pick date", (d, w) -> {
                                String name = input.getText()
                                        .toString().trim();
                                if (name.isEmpty()) return;
                                java.util.Calendar cal =
                                        java.util.Calendar.getInstance();
                                new DatePickerDialog(this,
                                        (dp, y, mo, day) -> {
                                            java.util.List<Broadcast
                                                    .CountDay> next =
                                                    Broadcast.countDays(
                                                            store);
                                            next.add(new Broadcast
                                                    .CountDay(name, y,
                                                            mo + 1, day));
                                            Broadcast.setCountDays(
                                                    store, next);
                                            store.putBool(
                                                    "bc_countday", true);
                                            OverlayService
                                                    .broadcastFocus(
                                                            "countday");
                                            showSubPage("broadcast");
                                        }, cal.get(java.util.Calendar.YEAR),
                                        cal.get(java.util.Calendar.MONTH),
                                        cal.get(java.util.Calendar
                                                .DAY_OF_MONTH)).show();
                            })
                            .setNegativeButton("Cancel", null).show();
                }));

        page.addView(sectionHead("CURRENT CONDITIONS"));
        LinearLayout cond = card(page);
        // Manual weather update (owner v1.10.9): bypasses the
        // refresh timer; sub shows last update / offline state.
        final View[] wxRow = new View[1];
        java.util.function.Supplier<String> wxSub = () -> {
            if (!Broadcast.hasLocation(store))
                return "Location needed first";
            if (Broadcast.weatherOffline(store))
                return "No internet \u00B7 tap to retry now";
            long at = store.getLong("bc_conditions_at", 0);
            return at > 0 ? "Updated " + new java.text
                    .SimpleDateFormat("HH:mm", java.util.Locale.US)
                    .format(new java.util.Date(at))
                    + " \u00B7 tap to update now"
                    : "Not fetched yet \u00B7 tap to update now";
        };
        wxRow[0] = accessRow("refresh", "Refresh weather now",
                wxSub.get(), v -> {
                    TextView sv = rowSub(wxRow[0]);
                    if (sv != null) sv.setText("Updating\u2026");
                    Broadcast.refreshWeatherAsync(this, store,
                            result -> {
                                TextView sv2 = rowSub(wxRow[0]);
                                if (sv2 != null) sv2.setText(
                                        result == 1 ? wxSub.get()
                                        : result == -2
                                        ? "Location needed first"
                                        : "No internet \u00B7 "
                                                + "tap to retry now");
                            });
                });
        cond.addView(wxRow[0]);
        // Weather provider (v1.10.24): Auto tries the user's own
        // WeatherAPI/OpenWeatherMap keys, Open-Meteo no-key last.
        cond.addView(broadcastChoiceRow("spark", "Weather provider",
                () -> WeatherProviders.LABELS[WeatherProviders
                        .indexOf(Broadcast.weatherProvider(store))],
                () -> WeatherProviders.LABELS.clone(),
                () -> WeatherProviders.indexOf(
                        Broadcast.weatherProvider(store)),
                w -> {
                    store.putStr("bc_weather_provider",
                            WeatherProviders.IDS[w]);
                    store.putLong("bc_conditions_at", 0);
                    Broadcast.refreshWeatherAsync(this, store, null);
                }, null));
        cond.addView(accessRow("tag", "WeatherAPI.com key",
                Broadcast.weatherApiKey(store).isEmpty()
                        ? "No key set \u00B7 tap to add"
                        : "Key set \u2713 \u00B7 tap to change",
                v -> weatherKeyDialog("WeatherAPI.com",
                        "bc_weatherapi_key")));
        cond.addView(accessRow("tag", "OpenWeatherMap key",
                Broadcast.owmKey(store).isEmpty()
                        ? "No key set \u00B7 tap to add"
                        : "Key set \u2713 \u00B7 tap to change",
                v -> weatherKeyDialog("OpenWeatherMap",
                        "bc_owm_key")));
        cond.addView(broadcastSwitch("temp", "Temperature", null,
                "bc_cond_temp", true));
        cond.addView(broadcastSwitch("temp", "Feels like", null,
                "bc_cond_feels", true));
        cond.addView(broadcastSwitch("wave", "Humidity", null,
                "bc_cond_humidity", true));
        cond.addView(broadcastSwitch("spark", "Air quality (AQI)", null,
                "bc_cond_aqi", true));
        cond.addView(broadcastSwitch("wave", "Rain now", null,
                "bc_cond_rain", true));
        cond.addView(broadcastSwitch("wave", "Wind", null,
                "bc_cond_wind", true));
        cond.addView(broadcastSwitch("spark", "UV index", null,
                "bc_cond_uv", true));

        page.addView(sectionHead("NEWS KEYWORDS"));
        LinearLayout news = card(page);
        java.util.List<String> kws = Broadcast.keywords(store);
        if (kws.isEmpty())
            news.addView(Theme.text(this,
                    "No keywords yet. Add topics you care about.",
                    12.5f, Theme.FAINT, false));
        for (final String kw : kws) {
            LinearLayout row = Theme.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Theme.dp(this, 4), 0, Theme.dp(this, 4));
            TextView chip = Theme.text(this, kw, 13, Theme.TEXT, true);
            chip.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
            chip.setPadding(Theme.dp(this, 12), Theme.dp(this, 5),
                    Theme.dp(this, 12), Theme.dp(this, 5));
            row.addView(chip, Theme.lpW(this, 1));
            TextView del = Theme.smallButton(this, "Delete", v -> {
                java.util.List<String> next = Broadcast.keywords(store);
                next.remove(kw);
                Broadcast.setKeywords(store, next);
                news.removeView(row); // in place, no flash
                Broadcast.refreshNewsAsync(this, store, null);
                OverlayService.broadcastChanged();
            });
            row.addView(del);
            news.addView(row);
        }
        news.addView(accessRow("plus", "Add keywords",
                "Comma separated, e.g. REDMAGIC, Android, Malaysia",
                v -> {
                    EditText input = new EditText(this);
                    input.setHint("REDMAGIC, Android, Malaysia");
                    new AlertDialog.Builder(this)
                            .setTitle("Add news keywords").setView(input)
                            .setPositiveButton("Add", (d, w) -> {
                                java.util.List<String> add =
                                        Broadcast.parseKeywordsInput(
                                                input.getText().toString());
                                if (!add.isEmpty()) {
                                    java.util.List<String> next =
                                            Broadcast.keywords(store);
                                    for (String kw : add) {
                                        boolean dup = false;
                                        for (String e : next)
                                            if (e.equalsIgnoreCase(kw))
                                                dup = true;
                                        if (!dup) next.add(kw);
                                    }
                                    Broadcast.setKeywords(store, next);
                                    store.putBool("bc_news", true);
                                    Broadcast.refreshNewsAsync(
                                            this, store, null);
                                }
                                OverlayService.broadcastChanged();
                                showSubPage("broadcast");
                            })
                            .setNegativeButton("Cancel", null).show();
                }));
        news.addView(broadcastChoiceRow("tag", "Headlines per keyword",
                () -> Broadcast.newsPerKeyword(store)
                        + " · newest + hottest first",
                () -> {
                    String[] labels = new String[
                            Broadcast.NEWS_PER_KEYWORD.length];
                    for (int i = 0; i < labels.length; i++)
                        labels[i] = Broadcast.NEWS_PER_KEYWORD[i]
                                + (Broadcast.NEWS_PER_KEYWORD[i] == 1
                                        ? " headline" : " headlines");
                    return labels;
                },
                () -> {
                    for (int i = 0;
                         i < Broadcast.NEWS_PER_KEYWORD.length; i++)
                        if (Broadcast.NEWS_PER_KEYWORD[i]
                                == Broadcast.newsPerKeyword(store))
                            return i;
                    return 0;
                },
                w -> {
                    store.putInt("bc_news_per_keyword",
                            Broadcast.NEWS_PER_KEYWORD[w]);
                    // Force fetch now: the daily cache was built
                    // with the old count (only-one-headline bug).
                    Broadcast.refreshNewsAsync(this, store, null);
                }, null));
        // Manual refresh: bypasses the once-a-day gate.
        final View[] refreshRow = new View[1];
        java.util.function.Supplier<String> refreshSub = () -> {
            int n = Broadcast.cachedNewsCount(store);
            long at = store.getLong("bc_news_at", 0);
            return n + (n == 1 ? " headline cached" : " headlines cached")
                    + (at > 0 ? " \u00B7 updated "
                            + new java.text.SimpleDateFormat(
                                    "HH:mm", java.util.Locale.US)
                                    .format(new java.util.Date(at))
                            : " \u00B7 not fetched yet");
        };
        refreshRow[0] = accessRow("refresh", "Refresh news now",
                refreshSub.get(), v -> {
                    TextView sv = rowSub(refreshRow[0]);
                    if (sv != null) sv.setText("Refreshing\u2026");
                    Broadcast.refreshNewsAsync(this, store, result -> {
                        TextView sv2 = rowSub(refreshRow[0]);
                        if (sv2 != null)
                            sv2.setText(result == -1
                                    ? "Refresh failed (network) \u00B7 "
                                            + refreshSub.get()
                                    : result == -2
                                    ? "Add a keyword first"
                                    : refreshSub.get());
                    });
                });
        news.addView(refreshRow[0]);

        page.addView(sectionHead("CALENDAR"));
        LinearLayout cal = card(page);
        final java.util.List<Broadcast.CalInfo>[] calList =
                new java.util.List[1];
        cal.addView(broadcastChoiceRow("calendar", "Calendar to show",
                () -> Broadcast.hasCalendarPermission(this)
                        ? store.getStr("bc_calendar_name",
                                "All calendars")
                        : "Tap to grant calendar permission",
                () -> {
                    calList[0] = Broadcast.calendars(this);
                    String[] labels =
                            new String[calList[0].size() + 1];
                    labels[0] = "All calendars";
                    for (int i = 0; i < calList[0].size(); i++)
                        labels[i + 1] = calList[0].get(i).name;
                    return labels;
                },
                () -> {
                    if (calList[0] == null) return 0;
                    String selId = store.getStr("bc_calendar_id", "-1");
                    for (int i = 0; i < calList[0].size(); i++)
                        if (String.valueOf(calList[0].get(i).id)
                                .equals(selId)) return i + 1;
                    return 0;
                },
                w -> {
                    if (!Broadcast.hasCalendarPermission(this)) {
                        requestBroadcastPermissions();
                        return;
                    }
                    if (w == 0 || calList[0] == null
                            || w - 1 >= calList[0].size()) {
                        store.putStr("bc_calendar_id", "-1");
                        store.putStr("bc_calendar_name",
                                "All calendars");
                    } else {
                        store.putStr("bc_calendar_id", String.valueOf(
                                calList[0].get(w - 1).id));
                        store.putStr("bc_calendar_name",
                                calList[0].get(w - 1).name);
                    }
                    store.putLong("bc_cal_at", 0);
                }, null));

        page.addView(sectionHead("PLAYBACK & LOCATION"));
        LinearLayout play = card(page);
        play.addView(broadcastChoiceRow("clock", "Display duration",
                () -> Broadcast.durationSec(store)
                        + "s · how long each item stays",
                () -> {
                    String[] labels =
                            new String[Broadcast.DURATIONS.length];
                    for (int i = 0; i < labels.length; i++)
                        labels[i] = Broadcast.DURATIONS[i] + " seconds";
                    return labels;
                },
                () -> {
                    for (int i = 0; i < Broadcast.DURATIONS.length; i++)
                        if (Broadcast.DURATIONS[i]
                                == Broadcast.durationSec(store))
                            return i;
                    return 0;
                },
                w -> store.putInt("bc_duration",
                        Broadcast.DURATIONS[w]), null));
        play.addView(broadcastStepperRow("Banner width", "bc_slot_dp",
                260, Broadcast.SLOT_W_MIN, Broadcast.SLOT_W_MAX,
                10, "dp"));
        play.addView(broadcastStepperRow("Banner height",
                "bc_slot_h_dp", 24, Broadcast.SLOT_H_MIN,
                Broadcast.SLOT_H_MAX, 2, "dp"));
        play.addView(broadcastStepperRow("Banner position X",
                "bc_pos_x_dp", 0, Broadcast.POS_X_MIN,
                Broadcast.POS_X_MAX, 5, "dp"));
        play.addView(broadcastStepperRow("Banner position Y",
                "bc_pos_y_dp", 0, Broadcast.POS_Y_MIN,
                Broadcast.POS_Y_MAX, 2, "dp"));
        play.addView(broadcastStepperRow("Offline icon size",
                "bc_offline_icon_dp", 24,
                Broadcast.OFFLINE_ICON_MIN,
                Broadcast.OFFLINE_ICON_MAX, 2, "dp"));
        play.addView(broadcastChoiceRow("spark", "Transition animation",
                () -> Broadcast.animation(store)
                        + " · between centre items",
                () -> Broadcast.ANIMATIONS.clone(),
                () -> {
                    for (int i = 0;
                         i < Broadcast.ANIMATIONS.length; i++)
                        if (Broadcast.ANIMATIONS[i].equals(
                                Broadcast.animation(store))) return i;
                    return 0;
                },
                w -> store.putStr("bc_animation",
                        Broadcast.ANIMATIONS[w]),
                () -> {
                    if (broadcastPreview != null)
                        broadcastPreview.postDelayed(
                                this::animateBroadcastPreview, 60);
                }));
        play.addView(broadcastStepperRow("Animation speed",
                "bc_anim_ms", 700, Broadcast.ANIM_MS_MIN,
                Broadcast.ANIM_MS_MAX, 50, "ms"));
        play.addView(accessRow("spark", "Preview animation",
                "Play the transition on the preview above",
                v -> animateBroadcastPreview()));
        play.addView(switchRow("target", "Location auto update",
                Broadcast.locationName(store).isEmpty()
                        ? "Use current location for local weather"
                        : Broadcast.locationName(store),
                "bc_location_auto", true, () -> {
                    if (store.getBool("bc_location_auto", true)) {
                        requestBroadcastPermissions();
                        Broadcast.updateLocation(this, store, null);
                    }
                    OverlayService.broadcastChanged();
                }));
        play.addView(accessRow("target", "Location permission",
                Broadcast.hasLocationPermission(this)
                        ? "Granted" : "Tap to grant",
                v -> requestBroadcastPermissions()));

        page.addView(sectionHead("REFRESH INTERVAL"));
        LinearLayout refresh = card(page);
        refresh.addView(broadcastRefreshRow("Weather (current)",
                "conditions", new int[]{1, 5, 10, 15, 30, 60}));
        refresh.addView(accessRow("refresh", "News refresh",
                "Once a day \u00B7 fresh first, old cache deleted",
                v -> toast("News updates once a day")));
        refresh.addView(broadcastRefreshRow("Calendar", "calendar",
                new int[]{15, 30, 60, 120, 1440}));
        refresh.addView(accessRow("refresh", "Holidays refresh",
                "Full year cached once \u00B7 refetch on year/country change",
                v -> toast("Holidays are cached for the year")));

        page.addView(sectionHead("SHOW IN MODES"));
        LinearLayout modesCard = card(page);
        store.loadModes();
        for (Store.Mode m : store.modes) {
            final Store.Mode mode = m;
            modesCard.addView(switchRow("grid", mode.name + " mode",
                    "Show centre item in this mode",
                    "bc_mode_" + mode.id,
                    Broadcast.modeOn(store, mode),
                    () -> OverlayService.broadcastChanged()));
        }
        modesCard.addView(accessRow("grid", "Add Broadcast QS tile",
                Build.VERSION.SDK_INT >= 33 ? "Ask Android to add it"
                        : "Add from Quick Settings edit",
                v -> requestAddBroadcastTile()));
        TextView note = Theme.text(this,
                "Current conditions are live values, never forecast, "
                + "combined into one item. Holidays show only on "
                + "the day itself. News is fresh last-24h, fetched "
                + "once a day, long items roll inside the slot; tap "
                + "opens the story. Prioritize lyric mode stops banner work while lyrics "
                + "show and stops all work when OFF or screen off.", 12, Theme.FAINT, false);
        Theme.margins(note, this, 4, 0, 4, 14);
        page.addView(note);
    }
    View broadcastRefreshRow(String label, String kind, int[] options) {
        return broadcastChoiceRow("refresh", label + " refresh",
                () -> refreshLabel(Broadcast.refreshMin(store, kind)),
                () -> {
                    String[] labels = new String[options.length];
                    for (int i = 0; i < options.length; i++)
                        labels[i] = refreshLabel(options[i]);
                    return labels;
                },
                () -> {
                    int cur = Broadcast.refreshMin(store, kind);
                    for (int i = 0; i < options.length; i++)
                        if (options[i] == cur) return i;
                    return 0;
                },
                w -> {
                    store.putInt("bc_refresh_" + kind, options[w]);
                    store.putLong("calendar".equals(kind)
                            ? "bc_cal_at"
                            : "holidays".equals(kind)
                            ? "bc_my_at"
                            : "bc_" + kind + "_at", 0);
                }, null);
    }
    static String refreshLabel(int min) {
        if (min < 60) return min + "m";
        if (min < 1440) return (min / 60) + "h";
        return (min / 1440) + "d";
    }

    void buildLyricsPage(LinearLayout page) {
        subPageHeader(page, "Lyrics Providers",
                "Syllable / word / line / plain · drag = priority");
        LinearLayout masterCard = card(page);
        masterCard.addView(lyricsMasterRow());
        Lyrics.Song detectedSong = Lyrics.nowPlaying(this);
        LinearLayout nowCard = card(page);
        nowCard.addView(accessRow("music", "Now playing",
                Lyrics.editorStatus(this, store, detectedSong), v -> {
                    if (!Lyrics.hasNotificationAccess(this))
                        startActivity(new Intent(
                            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    else showSubPage("lyrics");
                }));
        page.addView(sectionHead("MATCHING"));
        LinearLayout matchCard = card(page);
        Lyrics.Song detected = detectedSong;
        if (detected != null) {
            LyricMatch.Cleaned cleaned = Lyrics.cleanedOf(detected);
            matchCard.addView(accessRow("search", "Detected song",
                    detected.artist + " – " + detected.title
                    + (detected.durationMs > 0
                       ? " · " + (detected.durationMs / 1000) + "s" : "")
                    + (detected.pkg.isEmpty() ? "" : " · " + detected.pkg),
                    v -> showSubPage("lyrics")));
            matchCard.addView(accessRow("check", "Cleaned search",
                    cleaned.describe(), v -> lyricsManualDialog()));
        }
        matchCard.addView(accessRow("search", "Manual lyric search",
                lyricsManualMsg.isEmpty()
                        ? "Automatic cleaned matching runs first; manual is optional"
                        : lyricsManualMsg,
                v -> lyricsManualDialog()));
        if (lyricsCandidates != null) {
            for (Lyrics.Cand cand : lyricsCandidates) {
                matchCard.addView(accessRow(
                        cand.c.score >= LyricMatch.THRESHOLD
                                ? "check" : "music",
                        cand.describe(), cand.sub(),
                        v -> Lyrics.applyCandidate(this, store, cand,
                                msg -> {
                                    if (isDestroyed()) return;
                                    toast(msg);
                                    lyricsCandidates = null;
                                    lyricsManualMsg = msg;
                                    showSubPage("lyrics");
                                })));
            }
        }
        matchCard.addView(accessRow("tag", "Lyrics diagnostics",
                "Raw metadata, cleaned query, provider attempts/scores",
                v -> lyricsDiagnosticsDialog()));
        matchCard.addView(accessRow("refresh", "Wrong lyrics / Retry",
                "Drop cached match and search again",
                v -> {
                    Lyrics.wrongLyrics(this, store);
                    lyricsCandidates = null;
                    lyricsManualMsg = "Cache dropped · searching again";
                    toast("Searching again");
                    showSubPage("lyrics");
                }));
        if (detected != null && Lyrics.hasOverride(store, detected)) {
            matchCard.addView(accessRow("check", "Clear manual match",
                    "Back to automatic matching for this song",
                    v -> {
                        Lyrics.clearOverride(store, detected);
                        OverlayService.refreshNow();
                        toast("Manual match cleared");
                        showSubPage("lyrics");
                    }));
        }
        page.addView(sectionHead("LYRICS SOURCES · TRIED IN THIS ORDER"));
        LinearLayout provCard = card(page);
        LinearLayout provList = Theme.col(this);
        java.util.List<String> order = Lyrics.order(store);
        for (int i = 0; i < order.size(); i++) {
            if (i > 0) provList.addView(accessDivider());
            provList.addView(lyricsProviderRow(order.get(i), provList));
        }
        provCard.addView(provList);
        TextView note = Theme.text(this,
                "Keys stay on this phone and are never exported. "
                + "Sources marked not available have no usable public "
                + "endpoint; the next source is used instead. "
                + "Lyrics from Unison are community-synced.",
                12, Theme.FAINT, false);
        Theme.margins(note, this, 4, 0, 4, 14);
        page.addView(note);
        page.addView(sectionHead("LYRICS"));
        LinearLayout lyr = card(page);
        lyr.addView(accessRow("music", "Syllable lyric animation",
                LyricAnimations.label(Lyrics.syllableAnim(store), true)
                + " · tap to choose + preview",
                v -> lyricsAnimDialog(true)));
        lyr.addView(accessRow("tag", "Text lyric animation",
                LyricAnimations.label(Lyrics.textAnim(store), false)
                + " · tap to choose + preview",
                v -> lyricsAnimDialog(false)));
        lyr.addView(switchRow("refresh", "Quick line changes",
                "Next line snaps in slightly early",
                "lyrics_quick_line", false,
                () -> OverlayService.refreshNow()));
        lyr.addView(switchRow("refresh", "Lyrics at refresh rate",
                "Smoother highlight (capped ~30fps, more battery)",
                "lyrics_refresh_rate", false,
                () -> OverlayService.refreshNow()));
        lyr.addView(switchRow("tag", "Romanization",
                "Latin letters when the source has them (timed)",
                "lyrics_romanization", false,
                () -> { Lyrics.clearCache(store); OverlayService.refreshNow(); }));
        lyr.addView(switchRow("tag", "Translation",
                "Skipped when the song is already in the target language",
                "lyrics_translation", false,
                () -> { Lyrics.clearCache(store); OverlayService.refreshNow(); }));
        lyr.addView(accessRow("tag", "Translate into",
                lyricsLangName(store.getStr("lyrics_translate_lang", "en")),
                v -> lyricsLangDialog()));
        lyr.addView(switchRow("refresh", "Google Translate fallback",
                "Sends lyric lines to Google Translate (POST) "
                + "only when the source has no translation",
                "lyrics_google_translate", false,
                () -> { Lyrics.clearCache(store); OverlayService.refreshNow(); }));
        lyr.addView(switchRow("tag", "Translation second line",
                "Off = translation replaces the lyric line",
                "lyrics_trans_second_line", true,
                () -> OverlayService.refreshNow()));
        lyr.addView(lyricsStepperRow("Text size", "lyrics_text_size_pct",
                100, 50, 200, 10, "%"));
        lyr.addView(accessRow("sliders", "Line weight",
                store.getStr("lyrics_line_weight", "Theme default"),
                v -> new AlertDialog.Builder(this)
                        .setTitle("Line weight")
                        .setItems(new String[]{"Theme default", "Normal",
                                "Bold"}, (d, w) -> {
                            store.putStr("lyrics_line_weight",
                                    new String[]{"Theme default", "Normal",
                                            "Bold"}[w]);
                            OverlayService.refreshNow();
                            showSubPage("lyrics");
                        }).show()));
        lyr.addView(lyricsStepperRow("Translation size",
                "lyrics_trans_size_pct", 80, 40, 150, 10, "%"));
        page.addView(sectionHead("LYRICS TIMING"));
        LinearLayout timing = card(page);
        timing.addView(lyricsStepperRow("Timing offset (+ = earlier)",
                "lyrics_offset_ms", 0, -10000, 10000, 100, " ms"));
        timing.addView(lyricsStepperRow("Word-synced trim",
                "lyrics_word_trim_ms", 0, -5000, 5000, 100, " ms"));
        timing.addView(lyricsStepperRow("Line-synced trim",
                "lyrics_line_trim_ms", 0, -5000, 5000, 100, " ms"));
        page.addView(sectionHead("DISPLAY"));
        LinearLayout disp = card(page);
        disp.addView(switchRow("music", "Synced lyrics only",
                "Never show plain (unsynced) lyrics",
                "lyrics_synced_only", false,
                () -> OverlayService.refreshNow()));
        disp.addView(switchRow("tag", "Allow plain lyrics",
                "Fallback when no synced lyrics exist",
                "lyrics_allow_plain", true,
                () -> OverlayService.refreshNow()));
        disp.addView(switchRow("clock", "Show line while paused",
                "Off = hide label when paused",
                "lyrics_show_paused", false,
                () -> OverlayService.refreshNow()));
        disp.addView(switchRow("refresh", "Marquee long lines",
                "Off = ellipsize with …",
                "lyrics_marquee", false,
                () -> OverlayService.refreshNow()));
        disp.addView(lyricsStepperRow("Max line width",
                "lyrics_max_width_dp", 220, 60, 600, 10, " dp"));
        page.addView(sectionHead("CACHE"));
        LinearLayout cacheCard = card(page);
        cacheCard.addView(accessRow("clock", "Auto-delete cached lyrics",
                Lyrics.cacheTtlLabel(Lyrics.cacheTtlDays(store))
                        + " · expired songs are removed automatically",
                v -> new AlertDialog.Builder(this)
                        .setTitle("Auto-delete cached lyrics")
                        .setItems(new String[]{"1 day", "7 days",
                                "30 days", "Never"}, (d, w) -> {
                            int days = new int[]{1, 7, 30, 0}[w];
                            store.putInt("lyrics_cache_ttl_days", days);
                            int removed = Lyrics.pruneExpiredCache(store);
                            toast("Auto-delete: "
                                    + Lyrics.cacheTtlLabel(days)
                                    + (removed > 0 ? " · removed "
                                            + removed + " expired" : ""));
                            OverlayService.refreshNow();
                            showSubPage("lyrics");
                        }).show()));
        cacheCard.addView(accessRow("refresh", "Cached songs",
                Lyrics.cacheCount(store) + " songs · "
                        + (Lyrics.cacheBytes(store) / 1024) + " KB",
                v -> new AlertDialog.Builder(this)
                        .setTitle("Clear lyrics cache?")
                        .setPositiveButton("Clear", (d, w) -> {
                            Lyrics.clearCache(store);
                            OverlayService.refreshNow();
                            showSubPage("lyrics");
                        }).setNegativeButton("Cancel", null).show()));
    }

    /** Lyric animation picker with live sample preview (v1.7.8):
     *  tap an animation to select it and preview it on the sample;
     *  the real overlay updates immediately. */
    void lyricsAnimDialog(boolean syllable) {
        String[] ids = syllable ? LyricAnimations.SYLLABLE
                : LyricAnimations.TEXT;
        String[] labels = syllable ? LyricAnimations.SYLLABLE_LABELS
                : LyricAnimations.TEXT_LABELS;
        final String[] selected = {syllable
                ? Lyrics.syllableAnim(store) : Lyrics.textAnim(store)};
        LinearLayout box = Theme.col(this);
        box.setPadding(Theme.dp(this, 16), Theme.dp(this, 12),
                Theme.dp(this, 16), Theme.dp(this, 8));
        final OutlineTextView sample = new OutlineTextView(this, true);
        sample.setTextSize(15);
        sample.setTextColor(0xFFFFFFFF);
        sample.setGravity(Gravity.CENTER);
        sample.setSingleLine(true);
        sample.setBackgroundColor(Color.BLACK);
        sample.setPadding(Theme.dp(this, 8), Theme.dp(this, 10),
                Theme.dp(this, 8), Theme.dp(this, 10));
        box.addView(sample, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(syllable ? 2800 : 1200);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.RESTART);
        anim.addUpdateListener(v -> {
            float p = (Float) v.getAnimatedValue();
            sample.setText(Lyrics.previewRich(selected[0], syllable, p));
            AnimFx.applyLyric(sample, selected[0],
                    syllable ? (p * 7f) % 1f : p, syllable,
                    getResources().getDisplayMetrics().density);
        });
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = Theme.col(this);
        final java.util.List<TextView> rows = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            final String id = ids[i];
            TextView row = Theme.text(this,
                    (id.equals(selected[0]) ? "● " : "○ ") + labels[i],
                    14, Theme.TEXT, id.equals(selected[0]));
            row.setPadding(Theme.dp(this, 10), Theme.dp(this, 10),
                    Theme.dp(this, 10), Theme.dp(this, 10));
            row.setOnClickListener(v -> {
                selected[0] = id;
                if (syllable) Lyrics.setSyllableAnim(store, id);
                else Lyrics.setTextAnim(store, id);
                for (int j = 0; j < rows.size(); j++) {
                    boolean sel = ids[j].equals(id);
                    rows.get(j).setText((sel ? "● " : "○ ") + labels[j]);
                    rows.get(j).setTypeface(Typeface.create(
                            "sans-serif",
                            sel ? Typeface.BOLD : Typeface.NORMAL));
                }
                anim.setCurrentPlayTime(0);
                OverlayService.refreshNow();
            });
            rows.add(row);
            list.addView(row);
        }
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Theme.dp(this, 320)));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(syllable ? "Syllable lyric animation"
                        : "Text lyric animation")
                .setView(box)
                .setPositiveButton("Done", (d, w) -> {
                    OverlayService.refreshNow();
                    showSubPage("lyrics");
                })
                .create();
        dialog.setOnDismissListener(d -> anim.cancel());
        dialog.show();
        anim.start();
    }
    void lyricsManualDialog() {
        Lyrics.Song detected = Lyrics.nowPlaying(this);
        LyricMatch.Cleaned cleaned = detected == null ? null
                : Lyrics.cleanedOf(detected);
        LinearLayout box = Theme.col(this);
        EditText titleIn = new EditText(this);
        titleIn.setHint("Song title");
        titleIn.setText(cleaned == null ? "" : cleaned.title);
        EditText artistIn = new EditText(this);
        artistIn.setHint("Artist");
        artistIn.setText(cleaned == null ? "" : cleaned.artist);
        box.addView(titleIn);
        box.addView(artistIn);
        new AlertDialog.Builder(this)
                .setTitle("Manual lyric search")
                .setMessage("Edit title/artist if the app detected them "
                        + "wrong. Candidates show source, duration and "
                        + "match score; tap the correct song.")
                .setView(box)
                .setPositiveButton("Search", (d, w) -> {
                    lyricsManualMsg = "Searching all sources…";
                    showSubPage("lyrics");
                    Lyrics.manualSearch(this, store,
                            titleIn.getText().toString().trim(),
                            artistIn.getText().toString().trim(),
                            detected == null ? "" : detected.album,
                            detected == null ? 0 : detected.durationMs,
                            (cands, msg) -> {
                                if (isDestroyed()) return;
                                lyricsCandidates = cands;
                                lyricsManualMsg = msg;
                                showSubPage("lyrics");
                            });
                })
                .setNegativeButton("Cancel", null).show();
    }
    void lyricsDiagnosticsDialog() {
        String text = Lyrics.diagnosticsText(this, store);
        TextView tv = Theme.text(this, text, 12, Theme.SUB, false);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Lyrics diagnostics")
                .setView(scroll)
                .setPositiveButton("Copy", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(
                            ClipData.newPlainText(
                                    "Lyrics diagnostics", text));
                    toast("Diagnostics copied");
                })
                .setNegativeButton("Close", null).show();
    }
    View lyricsProviderRow(String pid, LinearLayout list) {
        Lyrics.Provider prov = Lyrics.provider(pid);
        LinearLayout row = Theme.row(this);
        row.setTag(pid);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        Theme.IconView handle = new Theme.IconView(this, "drag", Theme.FAINT);
        row.addView(handle, new LinearLayout.LayoutParams(
                Theme.dp(this, 18), Theme.dp(this, 38)));
        row.addView(iconBadge("music"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 8, 0, 4, 0);
        TextView name = Theme.text(this, prov.name + "  " + Lyrics.tierName(prov.tier), 13, Theme.TEXT, false);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView status = Theme.text(this,
                Lyrics.statusText(store, prov), 11, Theme.FAINT, false);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(status);
        row.addView(texts, Theme.lpW(this, 1));
        TextView keyBtn = Theme.text(this,
                !(prov.needsKey || prov.optionalKey) ? Lyrics.tierName(prov.tier)
                : Lyrics.apiKey(store, pid).isEmpty() ? "Key" : "Key ✓",
                11, Theme.ACCENT, true);
        keyBtn.setSingleLine(true);
        keyBtn.setGravity(Gravity.CENTER);
        keyBtn.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        if (prov.needsKey || prov.optionalKey) keyBtn.setOnClickListener(v -> lyricsKeyDialog(prov));
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                Theme.dp(this, 50), Theme.dp(this, 30));
        klp.setMargins(0, Theme.dp(this, 3), Theme.dp(this, 3), Theme.dp(this, 3));
        row.addView(keyBtn, klp);
        TextView testBtn = Theme.text(this, "Test", 11, Theme.ACCENT, true);
        testBtn.setSingleLine(true);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        testBtn.setOnClickListener(v -> {
            status.setText("Testing…");
            Lyrics.testProvider(this, store, pid,
                    result -> {
                        if (isDestroyed()) return;
                        status.setText(result); toast(result);
                    });
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                Theme.dp(this, 42), Theme.dp(this, 30));
        tlp.setMargins(0, Theme.dp(this, 3), Theme.dp(this, 5), Theme.dp(this, 3));
        row.addView(testBtn, tlp);
        Theme.ToggleView sw = Theme.toggle(this,
                Lyrics.enabled(store, pid));
        sw.setContentDescription("Lyrics provider");
        sw.setOnCheckedChangeListener((v, on) -> {
            store.putBool("lyrics_source_on_" + pid, on);
            OverlayService.refreshNow();
        });
        row.addView(sw);
        attachProviderDrag(list, row, handle);
        return row;
    }
    /** Weather provider key entry (v1.10.24): same rules as lyrics
     *  keys -- never prefill/show the saved secret, empty Save keeps
     *  it, Clear removes it, FLAG_SECURE blocks screenshots. The
     *  key is excluded from backup and settings export and is
     *  never written to the debug log. */
    void weatherKeyDialog(String providerName, String prefKey) {
        String existing = store.getStr(prefKey, "").trim();
        EditText input = new EditText(this);
        input.setHint(existing.isEmpty() ? "API key"
                : "Enter new key to replace");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(providerName + " key")
                .setMessage(Lyrics.maskedKeyState(existing)
                        + " \u00B7 Stored only on this phone, excluded "
                        + "from backup and settings export.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    store.putStr(prefKey, Lyrics.resolveKeySave(
                            existing, input.getText().toString()));
                    store.putLong("bc_conditions_at", 0);
                    Broadcast.refreshWeatherAsync(this, store, null);
                    showSubPage("broadcast");
                })
                .setNeutralButton("Clear", (d, w) -> {
                    store.putStr(prefKey, "");
                    store.putLong("bc_conditions_at", 0);
                    Broadcast.refreshWeatherAsync(this, store, null);
                    showSubPage("broadcast");
                })
                .setNegativeButton("Cancel", null).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    void lyricsKeyDialog(Lyrics.Provider prov) {
        // Phase 3: never prefill/show the saved secret; show only
        // masked set state. Empty Save keeps the existing key;
        // Clear removes it. FLAG_SECURE blocks screenshots/recents.
        String existing = Lyrics.apiKey(store, prov.id);
        EditText input = new EditText(this);
        input.setHint(existing.isEmpty()
                ? (prov.needsKey ? "API key / token"
                        : "Optional key / token")
                : "Enter new key to replace");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(prov.name + " key")
                .setMessage(Lyrics.maskedKeyState(existing)
                        + " · Stored only on this phone, excluded "
                        + "from backup and settings export.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    Lyrics.setApiKey(store, prov.id,
                            Lyrics.resolveKeySave(existing,
                                    input.getText().toString()));
                    OverlayService.refreshNow();
                    showSubPage("lyrics");
                })
                .setNeutralButton("Clear", (d, w) -> {
                    Lyrics.setApiKey(store, prov.id, "");
                    showSubPage("lyrics");
                })
                .setNegativeButton("Cancel", null).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    /** Drag provider rows to set priority (same feel as label drag). */
    void attachProviderDrag(LinearLayout list, View row, View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY; int startIndex; int rowH; String movedId;
            boolean dragging;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        startIndex = list.indexOfChild(row);
                        movedId = row.getTag() instanceof String
                                ? (String) row.getTag() : null;
                        dragging = movedId != null;
                        rowH = row.getHeight();
                        row.setElevation(Theme.dp(MainActivity.this, 10));
                        row.setBackground(Theme.panel(MainActivity.this,
                                Theme.PANEL2, 18, Theme.ACCENT));
                        ViewParent p = list.getParent();
                        while (p != null) {
                            p.requestDisallowInterceptTouchEvent(true);
                            p = p.getParent();
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = e.getRawY() - downY;
                        row.setTranslationY(dy);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dy = e.getRawY() - downY;
                        int shift = rowH > 0 ? Math.round(dy / (rowH + 2)) : 0;
                        row.setTranslationY(0f);
                        row.setElevation(0);
                        row.setBackground(null);
                        if (dragging && movedId != null && shift != 0) {
                            java.util.List<String> order =
                                    Lyrics.order(store);
                            int cur = order.indexOf(movedId);
                            int target = Math.max(0, Math.min(
                                    order.size() - 1, cur + shift));
                            order.remove(cur);
                            order.add(target, movedId);
                            Lyrics.setOrder(store, order);
                            OverlayService.refreshNow();
                            row.post(() -> showSubPage("lyrics"));
                        }
                        dragging = false; movedId = null;
                        return true;
                    }
                }
                return false;
            }
        });
    }

    String lyricsLangName(String code) {
        switch (code) {
            case "ms": return "Malay"; case "zh": return "Chinese";
            case "ja": return "Japanese"; case "ko": return "Korean";
            case "id": return "Indonesian"; case "ar": return "Arabic";
            case "hi": return "Hindi"; case "es": return "Spanish";
            default: return "English";
        }
    }
    void lyricsLangDialog() {
        String[] names = {"English", "Malay", "Chinese", "Japanese",
                "Korean", "Indonesian", "Arabic", "Hindi", "Spanish"};
        String[] codes = {"en", "ms", "zh", "ja", "ko", "id", "ar",
                "hi", "es"};
        new AlertDialog.Builder(this).setTitle("Translate into")
                .setItems(names, (d, w) -> {
                    store.putStr("lyrics_translate_lang", codes[w]);
                    Lyrics.clearCache(store);
                    OverlayService.refreshNow();
                    showSubPage("lyrics");
                }).show();
    }
    /** Pure stepper clamp (tested). */
    static int steppedValue(int current, int delta, int min, int max) {
        return Math.max(min, Math.min(max, current + delta));
    }
    /** Tap = one step, hold = repeat. No page rebuild anywhere:
     *  the caller updates only its value view (v1.8.1 flash fix). */
    void attachHoldRepeat(View btn, Runnable step) {
        UiFactory.attachHoldRepeat(btn, step);
    }
    /** Lyrics master switch row (Settings + Lyrics Providers,
     *  synced with the Lyrics QS tile). */
    View lyricsMasterRow() {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge("music"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        texts.addView(Theme.text(this, "Lyrics service", 13.5f,
                Theme.TEXT, false));
        final TextView sub = Theme.text(this, Lyrics.masterOn(store)
                ? "ON · QS tile: Lyrics"
                : "OFF · no lyric battery/resource use",
                12, Theme.FAINT, false);
        texts.addView(sub);
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this, Lyrics.masterOn(store));
        lyricsMasterToggle = sw; lyricsMasterSub = sub;
        sw.setContentDescription("Lyrics service");
        sw.setOnCheckedChangeListener((v, on) -> {
            Lyrics.setMasterOn(this, store, on); // syncs QS tile
            sub.setText(on ? "ON · QS tile: Lyrics"
                    : "OFF · no lyric battery/resource use");
            if (on) reconcileService();
            OverlayService.refreshNow();
        });
        r.addView(sw);
        // Whole row toggles too (switch tap consumes its own click,
        // so no double-toggle); state updates immediately above.
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, "Lyrics service");
        r.setForeground(UiFactory.rippleFg(this, 14));
        return r;
    }
    /** Settings Time format 24-hour ON/OFF (v1.8.1): visible in
     *  Settings, synced with the Time label sheet format select;
     *  seconds and am/pm case subchoices are preserved. */
    View timeFormatSettingsRow() {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge("clock"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        texts.addView(Theme.text(this, "Time format 24-hour", 13.5f,
                Theme.TEXT, false));
        final TextView sub = Theme.text(this, "", 12, Theme.FAINT, false);
        Runnable refreshSub = () -> sub.setText(
                (TimeFormat.is24Hour(store.timeFormat())
                        ? "ON = 24-hour · now " : "OFF = 12-hour AM/PM · now ")
                + TimeFormat.example(store.timeFormat()));
        refreshSub.run();
        texts.addView(sub);
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this,
                TimeFormat.is24Hour(store.timeFormat()));
        sw.setContentDescription("Time format 24-hour");
        sw.setOnCheckedChangeListener((v, on) -> {
            store.set24Hour(on);
            refreshSub.run();
            lastPreviewKey = null;
            updatePreview();
            OverlayService.refreshNow();
        });
        r.addView(sw);
        return r;
    }
    View lyricsStepperRow(String label, String key, int def, int min,
                          int max, int step, String unit) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(iconBadge("sliders"));
        TextView lt = Theme.text(this, label, 13.5f, Theme.TEXT, false);
        Theme.margins(lt, this, 10, 0, 8, 0);
        r.addView(lt, Theme.lpW(this, 1));
        final TextView val = Theme.text(this,
                store.getInt(key, def) + unit, 13, Theme.SUB, true);
        val.setGravity(Gravity.CENTER);
        Theme.margins(val, this, 8, 0, 8, 0);
        // In-place only: value text updates, overlay refreshes,
        // page/scroll never rebuild (screen flash fix v1.8.1).
        Runnable minusStep = () -> {
            int next = steppedValue(store.getInt(key, def),
                    -step, min, max);
            store.putInt(key, next);
            val.setText(next + unit);
            OverlayService.refreshNow();
        };
        Runnable plusStep = () -> {
            int next = steppedValue(store.getInt(key, def),
                    step, min, max);
            store.putInt(key, next);
            val.setText(next + unit);
            OverlayService.refreshNow();
        };
        TextView minus = Theme.pillButton(this, "−", false, v -> {});
        attachHoldRepeat(minus, minusStep);
        TextView plus = Theme.pillButton(this, "+", false, v -> {});
        attachHoldRepeat(plus, plusStep);
        r.addView(minus); r.addView(val); r.addView(plus);
        return r;
    }

    void buildDebugPage(LinearLayout page) {
        subPageHeader(page, "Debug mode", null);
        LinearLayout card = card(page);
        LinearLayout body = Theme.col(this);
        LinearLayout toggleRow = Theme.row(this);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(toggleRow, this, 0, 12, 0, 0);
        toggleRow.addView(iconBadge("tag"));
        LinearLayout tTexts = Theme.col(this);
        Theme.margins(tTexts, this, 10, 0, 8, 0);
        tTexts.addView(Theme.text(this, "Debug log", 15, Theme.TEXT, false));
        tTexts.addView(Theme.text(this, "Captures overlay & root events",
                12, Theme.FAINT, false));
        toggleRow.addView(tTexts, Theme.lpW(this, 1));
        Theme.ToggleView dbgToggle = Theme.toggle(this, DebugLog.enabled());
        dbgToggle.setContentDescription("Debug log");
        dbgToggle.setOnCheckedChangeListener((v, on) -> {
            DebugLog.setEnabled(this, on);
            toast("Debug log " + (on ? "ON" : "OFF"));
            updateDebugLive();
        });
        toggleRow.addView(dbgToggle);
        body.addView(toggleRow);
        final TextView pauseBtn = Theme.pillButton(this,
                DebugLog.paused() ? "Resume debug" : "Pause debug",
                DebugLog.paused(), v -> {
                    boolean p = !DebugLog.paused();
                    DebugLog.setPaused(p);
                    ((TextView) v).setText(p ? "Resume debug"
                            : "Pause debug");
                    toast("Debug log " + (p ? "paused" : "resumed"));
                    updateDebugLive();
                });
        pauseBtn.setPadding(Theme.dp(this, 10), Theme.dp(this, 11),
                Theme.dp(this, 10), Theme.dp(this, 11));
        Theme.margins(pauseBtn, this, 0, 10, 0, 0);
        body.addView(pauseBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout flashHead = Theme.row(this);
        flashHead.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(flashHead, this, 0, 16, 0, 8);
        flashHead.addView(Theme.text(this, "Overlay flashing", 15,
                Theme.TEXT, false), Theme.lpW(this, 1));
        TextView winPill = Theme.text(this, "window 60s", 11.5f, Theme.SUB, false);
        winPill.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        winPill.setPadding(Theme.dp(this, 10), Theme.dp(this, 4),
                Theme.dp(this, 10), Theme.dp(this, 4));
        flashHead.addView(winPill);
        body.addView(flashHead);
        int[] pm = DebugLog.perMinute();
        LinearLayout tiles = Theme.row(this);
        debugAddView = debugTile(tiles, "Add", pm[0],
                Color.rgb(110, 231, 160), true);
        debugRemoveView = debugTile(tiles, "Remove", pm[1],
                Theme.ERROR, false);
        debugUpdateView = debugTile(tiles, "Update", pm[2],
                Color.rgb(140, 170, 255), false);
        body.addView(tiles);
        LinearLayout fetchRow = Theme.row(this);
        fetchRow.setGravity(Gravity.CENTER_VERTICAL);
        fetchRow.setBackground(Theme.panel(this, Theme.PANEL3, 16, Theme.BORDER_SOFT));
        fetchRow.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        Theme.margins(fetchRow, this, 0, 10, 0, 0);
        fetchRow.addView(iconBadge("bolt"));
        LinearLayout fTexts = Theme.col(this);
        Theme.margins(fTexts, this, 10, 0, 8, 0);
        fTexts.addView(Theme.text(this, "Root precise fetch", 14.5f,
                Theme.TEXT, false));
        debugFetchView = Theme.text(this, DebugLog.fetchSummary(),
                12, Theme.FAINT, false);
        debugFetchView.setSingleLine(true);
        debugFetchView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fTexts.addView(debugFetchView);
        fetchRow.addView(fTexts, Theme.lpW(this, 1));
        LinearLayout fCount = Theme.col(this);
        fCount.setGravity(Gravity.END);
        debugFetchCountView = Theme.text(this,
                String.valueOf(DebugLog.fetchCount()), 22, Theme.TEXT, true);
        debugFetchCountView.setGravity(Gravity.END);
        fCount.addView(debugFetchCountView);
        TextView countLab = Theme.text(this, "count", 11, Theme.FAINT, false);
        countLab.setGravity(Gravity.END);
        fCount.addView(countLab);
        fetchRow.addView(fCount);
        body.addView(fetchRow);
        // Per-function CPU profile (v1.10.13): who eats CPU.
        TextView cpuHead = Theme.text(this, "CPU profile by function",
                15, Theme.TEXT, false);
        Theme.margins(cpuHead, this, 0, 16, 0, 8);
        body.addView(cpuHead);
        debugCpuView = Theme.text(this, DebugLog.cpuProfile(),
                10.5f, Theme.SUB, false);
        debugCpuView.setTypeface(android.graphics.Typeface.MONOSPACE);
        debugCpuView.setTextIsSelectable(true);
        debugCpuView.setFocusable(false); // v1.10.14 scroll jump
        debugCpuView.setBackground(Theme.panel(this, Theme.PANEL3, 14, 0));
        debugCpuView.setPadding(Theme.dp(this, 10), Theme.dp(this, 8),
                Theme.dp(this, 10), Theme.dp(this, 8));
        body.addView(debugCpuView, Theme.full());
        LinearLayout chips = Theme.row(this);
        Theme.margins(chips, this, 0, 14, 0, 0);
        debugChipViews.clear();
        for (String f : new String[]{"All", "Overlay", "Root", "Errors"}) {
            final String filter = f;
            TextView chip = Theme.pillButton(this,
                    "Errors".equals(f) ? "● Errors" : f,
                    f.equals(debugFilter), v -> {
                        debugFilter = filter;
                        restyleDebugChips();
                        updateDebugLive();
                    });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, Theme.dp(this, 8), 0);
            chips.addView(chip, clp);
            debugChipViews.put(f, chip);
        }
        body.addView(chips);
        LinearLayout evHead = Theme.row(this);
        Theme.margins(evHead, this, 0, 14, 0, 6);
        evHead.addView(Theme.text(this, "Last events", 14, Theme.TEXT, false),
                Theme.lpW(this, 1));
        debugCountView = Theme.text(this, "", 12, Theme.FAINT, false);
        evHead.addView(debugCountView);
        body.addView(evHead);
        debugScrollView = new ScrollView(this);
        debugScrollView.setBackground(Theme.panel(this, Theme.PANEL3, 14, 0));
        debugScrollView.setPadding(Theme.dp(this, 10), Theme.dp(this, 8),
                Theme.dp(this, 10), Theme.dp(this, 8));
        debugLogView = Theme.text(this, "", 10.5f, Theme.SUB, false);
        debugLogView.setTypeface(android.graphics.Typeface.MONOSPACE);
        debugLogView.setTextIsSelectable(true);
        debugLogView.setFocusable(false); // v1.10.14 scroll jump
        debugScrollView.addView(debugLogView);
        body.addView(debugScrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(this, 260)));
        TextView exportMd = Theme.pillButton(this, "Export log (.md)",
                true, v -> exportDebugMd());
        exportMd.setPadding(Theme.dp(this, 10), Theme.dp(this, 13),
                Theme.dp(this, 10), Theme.dp(this, 13));
        Theme.margins(exportMd, this, 0, 12, 0, 0);
        body.addView(exportMd, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout actions = Theme.row(this);
        Theme.margins(actions, this, 0, 10, 0, 0);
        TextView copy = Theme.pillButton(this, "Copy", false, v -> {
            DebugLog.flush();
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(
                        "ModernOverlayInfo New UI debug log", debugReportText()));
                toast("Debug log copied");
            }
        });
        copy.setPadding(Theme.dp(this, 10), Theme.dp(this, 11),
                Theme.dp(this, 10), Theme.dp(this, 11));
        actions.addView(copy, actLp());
        TextView share = Theme.pillButton(this, "Share", false, v -> {
            DebugLog.flush();
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "ModernOverlayInfo New UI debug log");
            i.putExtra(Intent.EXTRA_TEXT, debugReportText());
            startActivity(Intent.createChooser(i, "Share debug log"));
        });
        share.setPadding(Theme.dp(this, 10), Theme.dp(this, 11),
                Theme.dp(this, 10), Theme.dp(this, 11));
        actions.addView(share, actLp());
        TextView clear = Theme.pillButton(this, "Clear", false, v -> {
            DebugLog.clear();
            toast("Debug log cleared");
            updateDebugLive();
        });
        clear.setTextColor(Theme.ERROR);
        clear.setPadding(Theme.dp(this, 10), Theme.dp(this, 11),
                Theme.dp(this, 10), Theme.dp(this, 11));
        actions.addView(clear, actLpLast());
        body.addView(actions);
        TextView privacy = Theme.text(this,
                "Privacy · Logs stay on this device until you copy/share",
                12, Theme.FAINT, false);
        Theme.margins(privacy, this, 0, 12, 0, 2);
        body.addView(privacy);
        card.addView(body);
        updateDebugLive();
    }
    TextView debugTile(LinearLayout parent, String label, int value,
                       int dotColor, boolean first) {
        LinearLayout tile = Theme.col(this);
        tile.setBackground(Theme.panel(this, Theme.PANEL3, 16, Theme.BORDER_SOFT));
        tile.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        TextView lab = Theme.text(this, label, 12.5f, dotColor, false);
        lab.setSingleLine(true);
        tile.addView(lab);
        LinearLayout valRow = Theme.row(this);
        valRow.setGravity(Gravity.BOTTOM);
        TextView val = Theme.text(this, String.valueOf(value),
                value >= 100 ? 20 : 26, Theme.TEXT, true);
        val.setSingleLine(true); // 175 overlapped /min (v1.10.14)
        valRow.addView(val);
        TextView per = Theme.text(this, " /min", 12, Theme.FAINT, false);
        per.setSingleLine(true);
        Theme.margins(per, this, 2, 0, 0, 4);
        valRow.addView(per);
        tile.addView(valRow);
        LinearLayout.LayoutParams lp = Theme.lpW(this, 1);
        if (!first) lp.setMargins(Theme.dp(this, 8), 0, 0, 0);
        parent.addView(tile, lp);
        return val;
    }
    void restyleDebugChips() {
        for (Map.Entry<String, TextView> e : debugChipViews.entrySet()) {
            boolean sel = e.getKey().equals(debugFilter);
            e.getValue().setBackground(Theme.pill(this, sel));
            e.getValue().setTextColor(sel ? Theme.DARK : Theme.TEXT);
        }
    }
    String debugReportText() {
        return DebugLog.report(debugFilter, appVersionName());
    }
    void updateDebugLive() {
        if (debugLogView == null) return;
        // v1.10.14: live text updates must not yank the page
        // back to the top while the owner is scrolled down.
        final ScrollView outer = (pageHost != null
                && pageHost.getChildCount() > 0
                && pageHost.getChildAt(0) instanceof ScrollView)
                ? (ScrollView) pageHost.getChildAt(0) : null;
        final int keepY = outer != null ? outer.getScrollY() : 0;
        final boolean logAtBottom = debugScrollView == null
                || debugScrollView.getChildCount() == 0
                || debugScrollView.getScrollY()
                        + debugScrollView.getHeight()
                        >= debugScrollView.getChildAt(0).getHeight()
                                - Theme.dp(this, 40);
        int[] pm = DebugLog.perMinute();
        if (debugAddView != null) debugAddView.setText(String.valueOf(pm[0]));
        if (debugRemoveView != null) debugRemoveView.setText(String.valueOf(pm[1]));
        if (debugUpdateView != null) {
            debugUpdateView.setText(String.valueOf(pm[2]));
            debugUpdateView.setTextSize(pm[2] >= 100 ? 20 : 26);
        }
        if (debugFetchView != null) debugFetchView.setText(DebugLog.fetchSummary()
                + " · text " + pm[3] + "/min");
        if (debugFetchCountView != null)
            debugFetchCountView.setText(String.valueOf(DebugLog.fetchCount()));
        if (debugCpuView != null) {
            String prof = DebugLog.cpuProfile();
            if (!prof.equals(String.valueOf(debugCpuView.getText())))
                debugCpuView.setText(prof);
        }
        if (debugCountView != null)
            debugCountView.setText(DebugLog.countFor(debugFilter)
                    + " / " + DebugLog.size());
        String snap = DebugLog.snapshot(debugFilter);
        if (snap.isEmpty()) snap = DebugLog.enabled()
                ? "(no events yet)" : "(debug log OFF)";
        if (!snap.equals(String.valueOf(debugLogView.getText()))) {
            debugLogView.setText(snap);
            if (debugScrollView != null && logAtBottom)
                debugScrollView.post(() ->
                        debugScrollView.fullScroll(View.FOCUS_DOWN));
        }
        if (outer != null && keepY > 0)
            outer.post(() -> {
                if (outer.getScrollY() != keepY)
                    outer.scrollTo(0, keepY);
            });
    }

    /** Alerts section redesign (approved image): "Alerts" + active-count
     *  pill, two compact cards (Alert at 80% / Fully charged) each with
     *  icon, ON/OFF + master switch and Notify/Sound/Vibrate/Flash
     *  toggle chips, then the Alert sound card with play + chevron.
     *  Alert logic/settings keys are unchanged. */
    void buildAlertsSection(LinearLayout page) {
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Theme.text(this, "Charging alerts", 17, Theme.TEXT, true);
        head.addView(title, Theme.lpW(this, 1));
        final TextView activePill = Theme.text(this, "", 11.5f,
                Theme.ACCENT_DIS, true);
        activePill.setSingleLine(true);
        activePill.setBackground(Theme.panel(this, Theme.PANEL2, 999, 0));
        activePill.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        head.addView(activePill);
        Theme.margins(head, this, 4, 4, 0, 10);
        page.addView(head);
        final Runnable refreshPill = () -> {
            int n = (store.getBool("alert80_on", true) ? 1 : 0)
                    + (store.getBool("alert_full_on", true) ? 1 : 0);
            activePill.setText("🔔 " + n + " active");
        };
        refreshPill.run();
        // Alert master toggles feed shouldRunChargeOnly: reconcile so
        // turning an alert ON starts charge-only while plugged, and
        // turning the last one OFF stops it.
        Runnable alertMasterChanged = () -> {
            refreshPill.run();
            reconcileService();
            OverlayService.refreshNow();
        };
        page.addView(alertCard("battery", "80%", "Alert at 80%",
                "Charge level", "alert80", alertMasterChanged));
        page.addView(alertCard("bolt", null, "Fully charged",
                "100% · no current drawn", "alert_full", alertMasterChanged));

        // Alert sound card: music icon, name, play preview, chevron.
        LinearLayout soundCard = Theme.row(this);
        soundCard.setGravity(Gravity.CENTER_VERTICAL);
        soundCard.setBackground(Theme.panel(this, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        soundCard.setPadding(Theme.dp(this, 13), Theme.dp(this, 11),
                Theme.dp(this, 13), Theme.dp(this, 11));
        LinearLayout.LayoutParams soundLp = Theme.full();
        soundLp.setMargins(0, 0, 0, Theme.dp(this, 9));
        FrameLayout musicBox = new FrameLayout(this);
        musicBox.setBackground(Theme.panel(this, Theme.PANEL2, 14, 0));
        Theme.IconView music = new Theme.IconView(this, "music", Theme.SUB);
        FrameLayout.LayoutParams musicLp = new FrameLayout.LayoutParams(
                Theme.dp(this, 22), Theme.dp(this, 22));
        musicLp.gravity = Gravity.CENTER;
        musicBox.addView(music, musicLp);
        soundCard.addView(musicBox, new LinearLayout.LayoutParams(
                Theme.dp(this, 44), Theme.dp(this, 44)));
        LinearLayout soundTexts = Theme.col(this);
        Theme.margins(soundTexts, this, 12, 0, 8, 0);
        TextView soundTitle = Theme.text(this, "Alert sound", 15,
                Theme.TEXT, true);
        soundTitle.setSingleLine(true);
        soundTexts.addView(soundTitle);
        TextView soundName = Theme.text(this,
                store.getStr("alert_sound_name", "Default"), 12,
                Theme.FAINT, false);
        soundName.setSingleLine(true);
        Theme.margins(soundName, this, 0, 2, 0, 0);
        soundTexts.addView(soundName);
        soundCard.addView(soundTexts, Theme.lpW(this, 1));
        TextView play = Theme.text(this, "▶", 15, Theme.ACCENT_DIS, true);
        play.setGravity(Gravity.CENTER);
        play.setBackground(Theme.panel(this, Theme.PANEL2, 12,
                Theme.BORDER_SOFT));
        play.setOnClickListener(v -> previewAlertSound());
        UiFactory.clickable(play, "Preview alert sound");
        play.setBackground(UiFactory.rippleBg(this, Theme.PANEL2, 12,
                Theme.BORDER_SOFT));
        soundCard.addView(play, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));
        TextView soundChev = Theme.text(this, "›", 20, Theme.FAINT, false);
        Theme.margins(soundChev, this, 8, 0, 0, 0);
        soundCard.addView(soundChev);
        soundCard.setOnClickListener(v -> chooseAlertSound());
        UiFactory.clickable(soundCard, "Alert sound");
        soundCard.setForeground(UiFactory.rippleFg(this, 20));
        page.addView(soundCard, soundLp);
    }
    void stopPreviewRingtone() {
        if (previewRingtone != null) {
            try {
                if (previewRingtone.isPlaying()) previewRingtone.stop();
            } catch (Throwable ignored) {}
            previewRingtone = null;
        }
    }
    void previewAlertSound() {
        try {
            String uri = store.getStr("alert_sound_uri", "");
            if ("silent".equals(uri)) { toast("Alert sound is silent"); return; }
            Uri u = uri.isEmpty() ? null
                    : OverlayService.safeRingtoneUri(uri);
            if (u == null)
                u = RingtoneManager.getDefaultUri(
                        RingtoneManager.TYPE_NOTIFICATION);
            if (u == null) { toast("No alert sound available"); return; }
            stopPreviewRingtone(); // never overlap two previews
            android.media.Ringtone r = RingtoneManager.getRingtone(this, u);
            if (r != null) { previewRingtone = r; r.play(); }
            else toast("Could not play alert sound");
        } catch (Exception e) {
            DebugLog.error("preview alert sound", e);
            toast("Could not play alert sound");
        }
    }
    View alertCard(String iconKind, String badge, String title, String sub,
                   String prefix, Runnable onMasterChanged) {
        LinearLayout card = Theme.col(this);
        card.setBackground(Theme.panel(this, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(this, 13), Theme.dp(this, 12),
                Theme.dp(this, 13), Theme.dp(this, 12));
        LinearLayout.LayoutParams cardLp = Theme.full();
        cardLp.setMargins(0, 0, 0, Theme.dp(this, 10));
        card.setLayoutParams(cardLp);

        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout iconBox = new FrameLayout(this);
        boolean peach = "alert_full".equals(prefix);
        iconBox.setBackground(Theme.panel(this,
                peach ? Color.rgb(74, 48, 44) : Color.rgb(30, 64, 58),
                999, 0));
        Theme.IconView icon = new Theme.IconView(this, iconKind,
                peach ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                Theme.dp(this, 22), Theme.dp(this, 22));
        iconLp.gravity = Gravity.CENTER;
        iconBox.addView(icon, iconLp);
        if (badge != null) {
            TextView badgeView = Theme.text(this, badge, 8.5f,
                    Theme.ACCENT_DIS, true);
            badgeView.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            badgeLp.setMargins(0, 0, 0, Theme.dp(this, 3));
            iconBox.addView(badgeView, badgeLp);
        }
        head.addView(iconBox, new LinearLayout.LayoutParams(
                Theme.dp(this, 46), Theme.dp(this, 46)));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 12, 0, 8, 0);
        TextView titleView = Theme.text(this, title, 15.5f, Theme.TEXT, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        TextView subView = Theme.text(this, sub, 12, Theme.FAINT, false);
        subView.setSingleLine(true);
        Theme.margins(subView, this, 0, 2, 0, 0);
        texts.addView(subView);
        head.addView(texts, Theme.lpW(this, 1));
        final TextView onText = Theme.text(this,
                store.getBool(prefix + "_on", true) ? "ON" : "OFF",
                12, Theme.ACCENT_DIS, true);
        Theme.margins(onText, this, 0, 0, 8, 0);
        head.addView(onText);
        Theme.ToggleView main = Theme.toggle(this,
                store.getBool(prefix + "_on", true));
        main.setContentDescription(title + " alert");
        main.setOnCheckedChangeListener((v, on) -> {
            store.putBool(prefix + "_on", on);
            onText.setText(on ? "ON" : "OFF");
            if (onMasterChanged != null) onMasterChanged.run();
        });
        head.addView(main);
        card.addView(head);

        LinearLayout chips = Theme.row(this);
        Theme.margins(chips, this, 0, 12, 0, 0);
        String[][] styleDefs = {{"bell", "Notify", "_notification"},
                {"music", "Sound", "_sound"},
                {"wave", "Vibrate", "_vibration"},
                {"bolt", "Flash", "_flash"}};
        for (int i = 0; i < styleDefs.length; i++) {
            String[] sd = styleDefs[i];
            View chip = alertStyleChip(sd[0], sd[1], prefix + sd[2],
                    !"_flash".equals(sd[2]));
            LinearLayout.LayoutParams chipLp = Theme.lpW(this, 1);
            if (i < styleDefs.length - 1)
                chipLp.setMargins(0, 0, Theme.dp(this, 8), 0);
            chips.addView(chip, chipLp);
        }
        card.addView(chips);
        return card;
    }
    /** Small icon+label toggle chip (approved image): selected = mint
     *  outline/fill + check, unselected = dim panel. */
    View alertStyleChip(String iconKind, String label, String key,
                        boolean def) {
        LinearLayout chip = Theme.col(this);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(Theme.dp(this, 4), Theme.dp(this, 9),
                Theme.dp(this, 4), Theme.dp(this, 8));
        Theme.IconView icon = new Theme.IconView(this, iconKind, Theme.SUB);
        chip.addView(icon, new LinearLayout.LayoutParams(
                Theme.dp(this, 20), Theme.dp(this, 20)));
        TextView labelView = Theme.text(this, label, 11.5f, Theme.SUB, false);
        labelView.setSingleLine(true);
        labelView.setGravity(Gravity.CENTER);
        Theme.margins(labelView, this, 0, 4, 0, 0);
        chip.addView(labelView);
        final boolean[] state = {store.getBool(key, def)};
        Runnable style = () -> {
            boolean on = state[0];
            chip.setBackground(UiFactory.rippleBg(this,
                    on ? Theme.OK_BG : Theme.PANEL3, 14,
                    on ? Theme.OK : Theme.BORDER_SOFT));
            chip.setContentDescription(label + (on ? ", on" : ", off"));
            labelView.setText(on ? label + " ✓" : label);
            labelView.setTextColor(on ? Theme.ACCENT_DIS : Theme.FAINT);
            chip.setAlpha(on ? 1f : 0.65f);
        };
        style.run();
        UiFactory.clickable(chip, label);
        chip.setOnClickListener(v -> {
            state[0] = !state[0];
            store.putBool(key, state[0]);
            style.run();
        });
        return chip;
    }
    void subPageHeader(LinearLayout page, String title, String subtitle) {
        LinearLayout head = Theme.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Theme.text(this, "\u2190", 22, Theme.TEXT, false);
        back.setPadding(0, Theme.dp(this, 4), Theme.dp(this, 12),
                Theme.dp(this, 4));
        back.setOnClickListener(v -> showTab(NavState.parentTab(subPage), false));
        UiFactory.clickable(back, "Back");
        back.setForeground(UiFactory.rippleFg(this, 999));
        head.addView(back);
        LinearLayout titles = Theme.col(this);
        titles.addView(Theme.text(this, title, 20, Theme.TEXT, true));
        if (subtitle != null)
            titles.addView(Theme.text(this, subtitle, 12.5f, Theme.FAINT, false));
        head.addView(titles, Theme.lpW(this, 1));
        Theme.margins(head, this, 0, 0, 0, 14);
        page.addView(head);
    }

    /** Charger Data Check (Root Mode) page: deep adapter identity/PDO
     *  read ONLY when this page is opened/refreshed (owner rule: Home
     *  slim row shows no data and reads nothing). */
    void buildChargerPage(LinearLayout page) {
        subPageHeader(page, "Charger Data Check", "Root Mode");
        chargerHost = Theme.col(this);
        page.addView(chargerHost);
        updateChargerLive();
        if (store.rootEnabled() && store.rootGrantedHint() && !chargerDeepRequested) {
            chargerDeepRequested = true;
            Precise.test(this, store); // deep root read, page-open only
        }
    }
    void updateChargerLive() {
        if (chargerHost == null || !"charger".equals(subPage)) return;
        chargerHost.removeAllViews();
        Battery b = new Battery(this);
        boolean rootOn = store.rootEnabled();
        boolean granted = store.rootGrantedHint();
        LinearLayout head = card(chargerHost);
        kv(head, "Root", !rootOn ? "Off (Settings ACCESS)"
                : granted ? "Granted" : RootHelper.statusText(store));
        if (!rootOn || !granted) {
            TextView note = Theme.text(this,
                    "Adapter identity, PDOs and live charger data need Root Mode. "
                    + "No data is guessed without it.", 12.5f, Theme.SUB, false);
            Theme.margins(note, this, 0, 6, 0, 8);
            head.addView(note);
            TextView btn = Theme.pillButton(this,
                    !rootOn ? "Enable Root Mode" : "Request root", true, v -> {
                        if (!store.rootEnabled()) setRootMaster(true);
                        else requestRootAccess();
                    });
            head.addView(btn);
            return;
        }
        String name = Precise.value("adapter_name");
        String id = Precise.value("adapter_id");
        String proto = Precise.value("adapter_protocol");
        String rev = Precise.value("adapter_revision");
        LinearLayout adapter = card(chargerHost);
        adapter.addView(Theme.section(this, "ADAPTER"));
        kv(adapter, "Name", name.isEmpty() ? "Not reported" : name);
        kv(adapter, "Adapter ID", id.isEmpty() ? "Not reported" : id);
        kv(adapter, "Protocol", (proto.isEmpty() ? Precise.pd() : proto)
                + (rev.isEmpty() ? "" : " · PD revision " + rev));
        String amax = Precise.value("adapter_max");
        kv(adapter, "Max available", amax.isEmpty() ? "Not reported" : amax);
        String pdos = Precise.value("adapter_pdos");
        kv(adapter, "Advertised PDOs", pdos.isEmpty() ? "Not reported" : pdos);
        // Available protocols: passive root-exposed PDO/APDO/identity
        // only. No simulation/probing. Active highlighted.
        LinearLayout protos = card(chargerHost);
        protos.addView(Theme.section(this, "AVAILABLE PROTOCOLS"));
        String protoLines = Precise.value("adapter_protocols");
        String active = Precise.value("adapter_protocol");
        if (active.isEmpty()) active = proto;
        if (!active.isEmpty())
            protocolRow(protos, "Active now", active, true);
        if (!amax.isEmpty())
            protocolRow(protos, "Max available", amax, false);
        if (protoLines.isEmpty()) {
            kv(protos, "Available protocols", "Not reported");
            TextView note = Theme.text(this,
                    "Phone does not expose the adapter PDO list. "
                    + "Read passively only \u2014 no simulation or probing.",
                    11.5f, Theme.FAINT, false);
            Theme.margins(note, this, 0, 4, 0, 2);
            protos.addView(note);
        } else {
            for (String line : protoLines.split("\n")) {
                if (line.trim().isEmpty()) continue;
                boolean isActive = (active.contains("PPS") && line.contains("PPS"))
                        || (active.startsWith("QC") && line.startsWith("QC"))
                        || (active.equals("PD") && line.startsWith("Fixed PDO"));
                protocolRow(protos, line.trim(), isActive ? "Active" : "", isActive);
            }
        }
        LinearLayout live = card(chargerHost);
        live.addView(Theme.section(this, "LIVE"));
        String cl = Precise.value("charger_live");
        kv(live, "Charger", cl.isEmpty() ? "Not reported" : cl.replace("V-", "V · "));
        kv(live, "Battery", b.voltAmp() + " · " + b.power());
        kv(live, "Temp", Battery.trim(b.tempC(), 0) + "°C");
        kv(live, "Session started", Sessions.startedText(sessions.sessionStartedAt()));
        String src = Precise.value("adapter_source");
        kv(live, "Source", (src.isEmpty() ? Precise.pdSource() : src)
                + (Precise.chargerLiveSource().isEmpty() ? ""
                        : " · " + Precise.chargerLiveSource()));
        if (Precise.deepLoading()) kv(live, "Reading", "Deep root read…");
        LinearLayout btns = Theme.row(this);
        TextView refresh = Theme.pillButton(this, "Refresh", true, v -> {
            chargerDeepRequested = true;
            Precise.test(this, store);
            updateChargerLive();
        });
        btns.addView(refresh, actLp());
        TextView copy = Theme.pillButton(this, "Copy diagnostics", false, v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(
                    "charger", Precise.diagnosticReport(store)));
            toast("Diagnostics copied");
        });
        btns.addView(copy, actLpLast());
        chargerHost.addView(btns);
    }
    void protocolRow(LinearLayout parent, String label, String value, boolean active) {
        LinearLayout r = Theme.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Theme.dp(this, 8), Theme.dp(this, 6),
                Theme.dp(this, 8), Theme.dp(this, 6));
        if (active) r.setBackground(Theme.panel(this, Theme.PANEL2, 12, Theme.ACCENT));
        TextView l = Theme.text(this, label, 12.5f,
                active ? Theme.ACCENT : Theme.TEXT, active);
        r.addView(l, Theme.lpW(this, 1));
        if (!value.isEmpty()) {
            TextView v = Theme.text(this, value, 12.5f,
                    active ? Theme.ACCENT : Theme.SUB, active);
            v.setGravity(Gravity.END);
            Theme.margins(v, this, 10, 0, 0, 0);
            r.addView(v);
        }
        parent.addView(r);
    }
    /** What's new! page: changelog cards newest first, Latest badge.
     *  Data lives in Changelog.java; every version adds an entry. */
    void buildWhatsNewPage(LinearLayout page) {
        subPageHeader(page, "What's new!",
                "App version v" + appVersionName());
        boolean first = true;
        for (Changelog.Entry e : Changelog.entries()) {
            LinearLayout c = card(page);
            LinearLayout head = Theme.row(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(Theme.text(this, e.version, 15.5f, Theme.TEXT, true),
                    Theme.lpW(this, 1));
            if (first) {
                TextView badge = Theme.text(this, "Latest", 11,
                        Theme.DARK, true);
                badge.setBackground(Theme.panel(this, Theme.ACCENT, 999, 0));
                badge.setPadding(Theme.dp(this, 9), Theme.dp(this, 3),
                        Theme.dp(this, 9), Theme.dp(this, 3));
                head.addView(badge);
            }
            c.addView(head);
            for (String change : e.changes) {
                TextView line = Theme.text(this, "\u2022  " + change,
                        13, Theme.SUB, false);
                Theme.margins(line, this, 2, 6, 0, 0);
                c.addView(line);
            }
            first = false;
        }
    }
    View accessDivider() {
        View d = new View(this);
        d.setBackgroundColor(Theme.BORDER_SOFT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Theme.dp(this, 1)));
        lp.setMargins(Theme.dp(this, 48), Theme.dp(this, 2), 0, Theme.dp(this, 2));
        d.setLayoutParams(lp);
        return d;
    }
    /** Settings ACCESS switch row (approved image): icon badge, title,
     *  status subtitle, SMALL compact 44x26dp switch. Row tap = grant/
     *  setup flow; switch tap only toggles. */
    View accessSwitchRow(boolean shizuku) {
        LinearLayout r = Theme.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge(shizuku ? "spark" : "bolt"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        texts.addView(Theme.text(this, shizuku ? "Shizuku" : "Root mode",
                14.5f, Theme.TEXT, false));
        TextView sub = Theme.text(this, "", 12.5f, Theme.FAINT, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sub);
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this,
                shizuku ? store.shizukuEnabled() : store.rootEnabled());
        sw.setContentDescription(shizuku ? "Shizuku" : "Root mode");
        UiFactory.clickable(r, shizuku ? "Shizuku setup" : "Root mode setup");
        r.setForeground(UiFactory.rippleFg(this, 14));
        if (shizuku) {
            settingsShizukuStatus = sub; settingsShizukuToggle = sw;
            sw.setOnCheckedChangeListener((v, on) -> setShizukuMaster(on));
            r.setOnClickListener(v -> shizukuTap());
        } else {
            settingsRootStatus = sub; settingsRootToggle = sw;
            sw.setOnCheckedChangeListener((v, on) -> setRootMaster(on));
            r.setOnClickListener(v -> {
                if (!store.rootGrantedHint()) requestRootAccess();
                else toast("Root " + RootHelper.statusText(store));
            });
        }
        r.addView(sw);
        updateSettingsAccessLive();
        return r;
    }
    /** Export debug log as .md via system file picker. */
    void exportDebugMd() {
        DebugLog.flush();
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/markdown");
            i.putExtra(Intent.EXTRA_TITLE, DebugLog.exportFileName(
                    appVersionName(), new java.util.Date()));
            startActivityForResult(i, 12);
        } catch (Exception e) {
            toast("Export failed: no file picker");
        }
    }
    TextView sectionHead(String s) {
        TextView t = Theme.section(this, s);
        Theme.margins(t, this, 4, 4, 0, 7);
        return t;
    }
    View accessRow(String iconKind, String label, String value, View.OnClickListener click) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge(iconKind));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        TextView lt = Theme.text(this, label, 13.5f, Theme.TEXT, false);
        lt.setMaxLines(2);
        texts.addView(lt);
        TextView v = Theme.text(this, value, 12.5f,
                "Granted".equals(value) ? Theme.OK : Theme.FAINT, false);
        v.setMaxLines(2); // font scaling: wrap, never clip
        texts.addView(v);
        r.addView(texts, Theme.lpW(this, 1));
        TextView chev = Theme.text(this, "›", 20, Theme.FAINT, false);
        Theme.margins(chev, this, 8, 0, 2, 0);
        r.addView(chev);
        r.setOnClickListener(click);
        UiFactory.clickable(r, label + (value == null || value.isEmpty()
                ? "" : ", " + value));
        r.setForeground(UiFactory.rippleFg(this, 14));
        return r;
    }
    View draggableSettingsRow() {
        Store.Mode cm = store.currentMode();
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge("refresh"));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        TextView lt = Theme.text(this, "Draggable overlay", 13.5f, Theme.TEXT, false);
        lt.setSingleLine(true);
        texts.addView(lt);
        texts.addView(Theme.text(this, cm.name + " mode only · set per mode in Labels > Adjust",
                12, Theme.FAINT, false));
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this, cm.draggable);
        sw.setContentDescription("Draggable overlay");
        sw.setOnCheckedChangeListener((v, on) -> {
            cm.draggable = on; store.saveModes(); OverlayService.refreshNow();
        });
        r.addView(sw);
        return r;
    }
    View switchRow(String iconKind, String label, String sub, String key, boolean def, Runnable after) {
        LinearLayout r = Theme.row(this);
        r.setPadding(0, Theme.dp(this, 5), 0, Theme.dp(this, 5));
        r.addView(iconBadge(iconKind));
        LinearLayout texts = Theme.col(this);
        Theme.margins(texts, this, 10, 0, 8, 0);
        TextView lt = Theme.text(this, label, 13.5f, Theme.TEXT, false);
        lt.setSingleLine(true);
        texts.addView(lt);
        if (sub != null) texts.addView(Theme.text(this, sub, 12, Theme.FAINT, false));
        r.addView(texts, Theme.lpW(this, 1));
        Theme.ToggleView sw = Theme.toggle(this, store.getBool(key, def));
        sw.setContentDescription(label);
        r.setMinimumHeight(Theme.dp(this, UiFactory.MIN_TOUCH_DP));
        sw.setOnCheckedChangeListener((v, on) -> {
            store.putBool(key, on);
            if (after != null) after.run();
        });
        r.addView(sw);
        return r;
    }
    // UsageStats query off the main thread (Phase 5): AppOps is
    // the synchronous answer; the MODE_DEFAULT fallback query runs
    // in background and updates the cache for the next build.
    private volatile Boolean usageAccessCache;
    private final java.util.concurrent.atomic.AtomicBoolean
            usageAccessBusy =
            new java.util.concurrent.atomic.AtomicBoolean();
    boolean hasUsageAccess() {
        try {
            AppOpsManager ops = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
            int mode = (Build.VERSION.SDK_INT >= 29
                    ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), getPackageName())
                    : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), getPackageName()));
            if (mode == AppOpsManager.MODE_ALLOWED) return true;
            if (mode == AppOpsManager.MODE_DEFAULT) {
                if (usageAccessCache != null) return usageAccessCache;
                if (usageAccessBusy.compareAndSet(false, true)) {
                    if (!Exec.io(() -> {
                        try {
                            UsageStatsManager usm = (UsageStatsManager)
                                    getSystemService(USAGE_STATS_SERVICE);
                            long now = System.currentTimeMillis();
                            List<android.app.usage.UsageStats> stats =
                                    usm == null ? null
                                    : usm.queryUsageStats(
                                    UsageStatsManager.INTERVAL_DAILY,
                                    now - 86400000, now);
                            usageAccessCache = stats != null
                                    && !stats.isEmpty();
                        } catch (Exception e) {
                            DebugLog.error("usage access", e);
                            usageAccessCache = false;
                        } finally { usageAccessBusy.set(false); }
                    })) usageAccessBusy.set(false);
                }
                return false; // until the background answer lands
            }
        } catch (Exception e) {
            DebugLog.error("usage access appops", e);
        }
        return false;
    }
    boolean isBatteryUnrestricted() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** Shizuku reading-test diagnostic sheet (approved image): summary
     *  cards, parsed PD result, raw sanitized sources, Copy + Refresh.
     *  Tapping the row previously only toasted — nothing showed. */
    void showShizukuDiagnostics() {
        LinearLayout sheet = Theme.col(this);
        sheet.setBackground(Theme.panel(this, Theme.BG, 24, 0));
        sheet.setPadding(Theme.dp(this, 18), Theme.dp(this, 16),
                Theme.dp(this, 18), Theme.dp(this, 16));
        TextView title = Theme.text(this, "Diagnostics", 22, Theme.TEXT, true);
        sheet.addView(title);
        TextView sub = Theme.text(this, "PD reading · dumpsys · thermal", 12.5f, Theme.FAINT, false);
        Theme.margins(sub, this, 0, 3, 0, 14);
        sheet.addView(sub);
        LinearLayout cards = Theme.row(this);
        LinearLayout left = diagCard("Shizuku", "PD Reading Test");
        diagSummaryView = Theme.text(this, "● Connected", 12.5f, Theme.ACCENT_DIS, true);
        Theme.margins(diagSummaryView, this, 0, 8, 0, 0);
        left.addView(diagSummaryView);
        cards.addView(left, Theme.lpW(this, 1));
        LinearLayout right = diagCard("Thermal / GPU", "");
        diagParsedView = Theme.text(this, "", 12.5f, Theme.TEXT, false);
        Theme.margins(diagParsedView, this, 0, 4, 0, 0);
        right.addView(diagParsedView);
        LinearLayout.LayoutParams rlp = Theme.lpW(this, 1);
        rlp.setMargins(Theme.dp(this, 10), 0, 0, 0);
        cards.addView(right, rlp);
        sheet.addView(cards);
        LinearLayout parsedCard = Theme.col(this);
        parsedCard.setBackground(Theme.panel(this, Theme.PANEL, 18, Theme.ACCENT_DIS));
        parsedCard.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                Theme.dp(this, 14), Theme.dp(this, 12));
        Theme.margins(parsedCard, this, 0, 12, 0, 0);
        parsedCard.addView(Theme.text(this, "PARSED RESULT", 11, Theme.ACCENT_DIS, true));
        diagBodyView = Theme.text(this, "Reading via " + Precise.sourceText() + "…", 13, Theme.TEXT, false);
        diagBodyView.setTypeface(android.graphics.Typeface.MONOSPACE);
        diagBodyView.setTextIsSelectable(true);
        Theme.margins(diagBodyView, this, 0, 8, 0, 0);
        parsedCard.addView(diagBodyView);
        sheet.addView(parsedCard);
        TextView copy = Theme.pillButton(this, "Copy diagnostics", true, v -> {
            if (Precise.deepLoading()) {
                toast("Deep sources loading — wait, then Copy");
                return;
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ModernOverlayInfo New UI diagnostics",
                        Precise.diagnosticReport(store)));
                toast("Diagnostics copied");
            }
        });
        copy.setPadding(Theme.dp(this, 14), Theme.dp(this, 13),
                Theme.dp(this, 14), Theme.dp(this, 13));
        Theme.margins(copy, this, 0, 14, 0, 0);
        sheet.addView(copy, Theme.full());
        LinearLayout actions = Theme.row(this);
        Theme.margins(actions, this, 0, 10, 0, 0);
        TextView refresh = Theme.pillButton(this, "↻ Refresh deep", false, v -> {
            Precise.test(this, store);
            updateDiagSheet(); // shows Deep sources: loading… immediately
        });
        actions.addView(refresh, actLp());
        TextView close = Theme.pillButton(this, "Close", false, v -> {
            if (diagDialog != null) diagDialog.dismiss();
        });
        actions.addView(close, actLpLast());
        sheet.addView(actions);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(sheet);
        diagDialog = new AlertDialog.Builder(this).setView(scroll).create();
        diagDialog.setOnDismissListener(d -> {
            diagDialog = null; diagBodyView = null;
            diagSummaryView = null; diagParsedView = null;
        });
        diagDialog.show();
        applyDialogBars(diagDialog);
        if (diagDialog.getWindow() != null) {
            diagDialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            diagDialog.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.96),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.92));
        }
        updateDiagSheet();
        Precise.test(this, store);
    }
    LinearLayout diagCard(String head, String title) {
        LinearLayout c = Theme.col(this);
        c.setBackground(Theme.panel(this, Theme.PANEL, 18, 0));
        c.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                Theme.dp(this, 14), Theme.dp(this, 12));
        c.addView(Theme.text(this, head, 11.5f, Theme.FAINT, false));
        if (!title.isEmpty()) {
            TextView t = Theme.text(this, title, 16, Theme.TEXT, true);
            Theme.margins(t, this, 0, 3, 0, 0);
            c.addView(t);
        }
        return c;
    }
    void updateDiagSheet() {
        if (diagBodyView == null) return;
        String pd = Precise.cached("pd_protocol");
        if (diagSummaryView != null)
            diagSummaryView.setText("● " + ShizukuHelper.statusText(this, store)
                    + (pd.isEmpty() ? "" : "\n" + pd)
                    + "\n" + Precise.deepStatusText());
        if (diagParsedView != null) {
            String cpu = Precise.cached("cpu_temp"), gt = Precise.cached("gpu_temp");
            String gpu = Precise.cached("gpu"), fps = Precise.cached("fps");
            diagParsedView.setText("CPU " + (cpu.isEmpty() ? "—" : cpu)
                    + " · GPU " + (gt.isEmpty() ? "—" : gt)
                    + "\n" + (gpu.isEmpty() ? "GPU busy —" : gpu)
                    + " · FPS " + (fps.isEmpty() ? "—" : fps));
        }
        diagBodyView.setText(Precise.diagnosticReport(store));
    }

    /** ACCESS Root card per approved image: status pill + Request root
     *  button, read-only/no-writes explanation, status meanings. Root
     *  status is Settings-only (Shizuku/Root switches live in Settings ACCESS). */
    void rootAccessCard(LinearLayout access) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, Theme.dp(this, 10), 0, Theme.dp(this, 4));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconBadge("bolt"));
        LinearLayout col = Theme.col(this);
        Theme.margins(col, this, 10, 0, 0, 0);
        col.addView(Theme.text(this, "Root access", 15, Theme.TEXT, true));
        String st = RootHelper.statusText(store);
        String err = RootHelper.errorText(store);
        String sub = "Granted".equals(st)
                ? "Precise source: Root · read-only"
                : "Checking\u2026".equals(st) ? "Waiting for su prompt\u2026"
                : "Not requested".equals(st)
                        ? "Tap Request root to elevate via su"
                        : st + (err.isEmpty() ? "" : " · " + err);
        col.addView(Theme.text(this, sub, 12, Theme.SUB, false));
        head.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView pill = Theme.text(this, st, 12,
                "Granted".equals(st) ? Theme.ACCENT_DIS : Theme.ACCENT_CHG, true);
        pill.setPadding(Theme.dp(this, 10), Theme.dp(this, 4),
                Theme.dp(this, 10), Theme.dp(this, 4));
        pill.setBackground(Theme.panel(this, Theme.PANEL2, 99, 0));
        head.addView(pill);
        card.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView note = Theme.text(this,
                "Read-only: cat USB/UCSI/policy/typec + thermal/GPU nodes. "
                        + "No writes, no arbitrary commands. Needs "
                        + "Magisk/KernelSU root; without root this stays "
                        + "Denied/No su and Shizuku fallback is used.",
                12, Theme.SUB, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = Theme.dp(this, 8);
        card.addView(note, nlp);
        TextView meanings = Theme.text(this,
                "Granted = live charger V/A from root · Denied = su refused"
                        + " · No su = phone not rooted",
                12, Theme.SUB, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Theme.dp(this, 6);
        card.addView(meanings, mlp);
        TextView btn = Theme.text(this,
                "Granted".equals(st) ? "Request root again" : "Request root",
                14, Theme.ACCENT_CHG, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(Theme.dp(this, 16), Theme.dp(this, 10),
                Theme.dp(this, 16), Theme.dp(this, 10));
        btn.setBackground(UiFactory.rippleBg(this, Theme.PANEL2, 99, 0));
        UiFactory.clickable(btn, btn.getText().toString());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Theme.dp(this, 10);
        btn.setOnClickListener(v -> requestRootAccess());
        card.addView(btn, blp);
        access.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Settings Request root flow (also Root mode switch ON, no grant). */
    void requestRootAccess() {
        store.setRootEnabled(true); // explicit request = Root mode ON
        toast("Requesting root\u2026 check Magisk/KernelSU prompt");
        Precise.requestRootAccess(this, store, () -> {
            String now = RootHelper.statusText(store);
            toast("Root: " + now);
            if ("Granted".equals(now)) Precise.test(this, store);
            if ("settings".equals(tab) && subPage == null) showTab(tab, false);
        });
        if ("settings".equals(tab) && subPage == null) showTab(tab, false);
    }
    void shizukuTap() {
        if (!store.shizukuEnabled()) {
            // Tapping a dimmed precise label / Settings row turns the
            // master switch back ON, then the normal grant flow runs.
            setShizukuMaster(true);
            toast("Shizuku ON");
            if (ShizukuHelper.granted() || ShizukuHelper.ping()) return;
        }
        if (ShizukuHelper.granted()) {
            toast("Shizuku connected · reading…");
            Precise.test(this, store);
            return;
        }
        if (ShizukuHelper.ping()) {
            try { Shizuku.requestPermission(100); }
            catch (Throwable t) { toast("Could not request Shizuku permission"); }
            return;
        }
        // Installed check is PackageManager IPC: background it,
        // then show the right dialog on main.
        toast("Checking Shizuku\u2026");
        if (!Exec.io(() -> {
            boolean installed = ShizukuHelper.installedSync(this);
            handler.post(() -> {
                if (isDestroyed()) return;
                if (installed) {
                    new AlertDialog.Builder(this)
                            .setTitle("Shizuku not running")
                            .setMessage("Start Shizuku first (wireless debugging), then tap here again to grant.")
                            .setPositiveButton("Open Shizuku", (d, w) -> {
                                if (!Exec.io(() -> {
                                    Intent i = getPackageManager()
                                            .getLaunchIntentForPackage(
                                                    ShizukuHelper.PKG);
                                    handler.post(() -> {
                                        if (isDestroyed()) return;
                                        if (i == null) {
                                            toast("Could not open Shizuku");
                                            return;
                                        }
                                        try { startActivity(i); }
                                        catch (Exception e) {
                                            DebugLog.error(
                                                    "open shizuku", e);
                                            toast("Could not open Shizuku");
                                        }
                                    });
                                })) toast("Could not open Shizuku");
                            }).setNegativeButton("Cancel", null).show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("Shizuku not installed")
                            .setMessage("Shizuku unlocks precise labels: PD protocol, charger live V/A/W, FPS, GPU and temperatures. The app works without it; those labels stay hidden.")
                            .setPositiveButton("Install Shizuku",
                                    (d, w) -> openShizukuStorePage())
                            .setNegativeButton("Cancel", null).show();
                }
            });
        })) toast("Could not check Shizuku");
    }
    /** Play Store page with guarded fallbacks: market:// may have
     *  no handler, and the https page may too — never crash. */
    void openShizukuStorePage() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id="
                            + ShizukuHelper.PKG)));
            return;
        } catch (Exception e) {
            DebugLog.log("SHIZUKU", "no market handler, trying https");
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://play.google.com/store/apps/details?id="
                            + ShizukuHelper.PKG)));
        } catch (Exception e) {
            DebugLog.error("play store page", e);
            toast("No app store or browser found");
        }
    }

    void chooseAlertSound() {
        Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true);
        String current = store.getStr("alert_sound_uri", "");
        Uri existing = OverlayService.safeRingtoneUri(current);
        if (existing != null)
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                    existing);
        try { startActivityForResult(i, 42); }
        catch (Exception e) {
            DebugLog.error("ringtone picker", e);
            toast("No sound picker found");
        }
    }
    void exportSettings() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "ModernOverlayInfo-new-ui-settings.json");
        startActivityForResult(i, 10);
    }
    void importSettings() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        startActivityForResult(i, 11);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 12) { // debug .md export
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                toast("Export cancelled"); return;
            }
            try (OutputStream out = getContentResolver()
                    .openOutputStream(data.getData())) {
                String md = DebugLog.markdownReport(debugFilter,
                        appVersionName(),
                        Build.MANUFACTURER + " " + Build.MODEL
                                + " · Android " + Build.VERSION.RELEASE,
                        new java.util.Date());
                out.write(md.getBytes(StandardCharsets.UTF_8));
                toast("Debug log exported (.md)");
            } catch (Exception e) { toast("Export failed"); }
            return;
        }
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == 42) {
            Uri uri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (uri == null) {
                store.putStr("alert_sound_uri", "silent");
                store.putStr("alert_sound_name", "Silent");
            } else {
                store.putStr("alert_sound_uri", uri.toString());
                android.media.Ringtone r = RingtoneManager.getRingtone(this, uri);
                store.putStr("alert_sound_name", r != null ? r.getTitle(this) : "Custom");
                if (r != null) {
                    stopPreviewRingtone();
                    previewRingtone = r; r.play();
                }
            }
            showTab(tab, false);
        } else if (requestCode == 10) {
            exportSettingsTo(data.getData());
        } else if (requestCode == 11) {
            importSettingsFrom(data.getData());
        }
    }

    /** Export off the main thread. exportJson() throws on failure
     *  (Phase 5) and the JSON is built BEFORE the document is
     *  opened, so a failed export never writes "{}" or an empty
     *  file and then toasts success. */
    void exportSettingsTo(Uri uri) {
        if (uri == null) { toast("Export failed"); return; }
        toast("Exporting\u2026");
        if (!Exec.io(() -> {
            String json;
            try {
                json = store.exportJson();
            } catch (Exception e) {
                DebugLog.error("export settings", e);
                handler.post(() -> {
                    if (!isDestroyed()) toast("Export failed");
                });
                return;
            }
            try (OutputStream out =
                    getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("no stream");
                out.write(json.getBytes(StandardCharsets.UTF_8));
                handler.post(() -> {
                    if (!isDestroyed()) toast("Settings exported");
                });
            } catch (Exception e) {
                DebugLog.error("export write", e);
                handler.post(() -> {
                    if (!isDestroyed()) toast("Export failed");
                });
            }
        })) toast("Export failed (busy)");
    }

    /** Import: read with a fixed char[] buffer + hard cap on a
     *  background thread, validate detached (preview), confirm
     *  explicitly (privileged keys get their own choice), then
     *  apply atomically in background and reconcile the service. */
    void importSettingsFrom(Uri uri) {
        if (uri == null) { toast("Import failed"); return; }
        toast("Reading settings\u2026");
        if (!Exec.io(() -> {
            String text;
            try {
                text = readImportText(uri);
            } catch (Exception e) {
                DebugLog.error("import read", e);
                handler.post(() -> {
                    if (!isDestroyed())
                        toast("Import failed: " + e.getMessage());
                });
                return;
            }
            int dw = getResources().getDisplayMetrics().widthPixels;
            int dh = getResources().getDisplayMetrics().heightPixels;
            Store.ImportPreview pv = store.previewImport(text, dw, dh);
            handler.post(() -> {
                if (isDestroyed()) return;
                if (pv.error != null) {
                    toast("Import failed: " + pv.error);
                    return;
                }
                confirmImport(text, pv, dw, dh);
            });
        })) toast("Import failed (busy)");
    }

    /** Fixed-buffer capped read: 8k char[] chunks, 1M char cap,
     *  no line-by-line StringBuilder growth on the main thread. */
    String readImportText(Uri uri) throws Exception {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        try (InputStreamReader r = new InputStreamReader(
                getContentResolver().openInputStream(uri),
                StandardCharsets.UTF_8)) {
            int n;
            while ((n = r.read(buf)) >= 0) {
                sb.append(buf, 0, n);
                if (sb.length() > 1_000_000)
                    throw new java.io.IOException(
                            "file too large (over 1 MB)");
            }
        }
        return sb.toString();
    }

    void confirmImport(String text, Store.ImportPreview pv,
                       int dw, int dh) {
        StringBuilder msg = new StringBuilder(
                "This replaces current modes, labels and preferences.\n\n"
                        + pv.summary() + ".");
        if (pv.hasOverrides)
            msg.append("\nIncludes manual lyric corrections"
                    + " (song titles/artists you corrected).");
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Import settings?")
                .setNegativeButton("Cancel", null);
        if (!pv.privilegedEnabling.isEmpty()) {
            // Explicit confirm: privileged keys are stripped
            // unless the user picks the including option.
            StringBuilder names = new StringBuilder();
            for (String k : pv.privilegedEnabling) {
                if (names.length() > 0) names.append(", ");
                names.append("root_enabled".equals(k) ? "Root mode"
                        : "shizuku_enabled".equals(k) ? "Shizuku mode"
                        : "Start on boot");
            }
            msg.append("\n\nThis file also turns ON: ")
                    .append(names)
                    .append(". Import without them keeps your"
                            + " current Root/Shizuku/boot settings.");
            b.setMessage(msg.toString())
                    .setPositiveButton("Import without",
                            (d, w) -> applyImport(text, false, dw, dh))
                    .setNeutralButton("Import incl. " + names,
                            (d, w) -> applyImport(text, true, dw, dh));
        } else {
            b.setMessage(msg.toString())
                    .setPositiveButton("Import",
                            (d, w) -> applyImport(text, false, dw, dh));
        }
        b.show();
    }

    void applyImport(String text, boolean includePrivileged,
                     int dw, int dh) {
        toast("Importing\u2026");
        if (!Exec.io(() -> {
            String summary = store.importJson(text,
                    includePrivileged, dw, dh);
            handler.post(() -> {
                if (isDestroyed()) return;
                if (summary == null) {
                    toast("Import failed (see Debug log)");
                    return;
                }
                Precise.setMasterEnabled(store.shizukuEnabled());
                ShizukuHelper.sync(store);
                // Imported overlay_on/charging/alert settings may
                // require starting or stopping the service.
                reconcileService();
                updateSettingsAccessLive();
                // Process died mid landscape-adjust: restore the
                // pre-adjust mode.
                String prevAdj = store.getStr("landscape_adjust_prev", "");
                if (!prevAdj.isEmpty()) {
                    if ("landscape".equals(store.currentMode().type))
                        store.setCurrentMode(store.byId(prevAdj).id);
                    store.putStr("landscape_adjust_prev", "");
                }
                editModeId = store.currentModeId();
                toast("Imported: " + summary);
                OverlayService.modeChangedNow();
                showTab(tab, false);
            });
        })) toast("Import failed (busy)");
    }
}
