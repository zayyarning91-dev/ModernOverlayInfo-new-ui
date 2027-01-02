package com.modern.overlayinfo.newui;

import android.animation.*;
import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.*;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * Foreground service: plain-text overlay, auto mode switching, charging prompt,
 * charging notification, battery alerts, session/daily observation.
 * Also runs charge-only (no overlay view) while plugged in with overlay off.
 */
public class OverlayService extends Service {
    // Written on the main thread, read from fetch/listener threads:
    // volatile so a stale instance can never be ticked after destroy.
    static volatile OverlayService instance;
    static final String EXTRA_CHARGE_ONLY = "charge_only";
    private static final int NOTIF_ID = 1001;
    private static final int NOTIF_LYRIC_ID = 1002;
    private static final String CH_OVERLAY = "overlay";
    private static final String CH_CHARGING = "charging";
    private static final String CH_ALERTS = "alerts";
    private static final String CH_LYRICS = "lyrics";
    static final String ACTION_LYRIC_PREV =
            "com.modern.overlayinfo.newui.LYRIC_PREV";
    static final String ACTION_LYRIC_NEXT =
            "com.modern.overlayinfo.newui.LYRIC_NEXT";
    static final String ACTION_MODE_PREV =
            "com.modern.overlayinfo.newui.MODE_PREV";
    static final String ACTION_MODE_NEXT =
            "com.modern.overlayinfo.newui.MODE_NEXT";

    Store store; Sessions sessions; Metrics metrics;
    WindowManager wm;
    boolean chargeOnly = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean screenOn = true;
    private String previousModeId = "normal";
    private boolean promptShowing = false;
    private View promptView;
    private Runnable promptCountdown;
    private long noCurrentSince = 0;
    private long lastNotifAt = 0;
    private String lastNotifText = null;
    private String lastStyleSig = null;
    private BroadcastReceiver powerReceiver, screenReceiver;
    // Reconnect weather refresh (owner 2027-01-01): when the
    // connection returns after an offline weather failure,
    // refresh at once instead of waiting out the interval.
    private ConnectivityManager.NetworkCallback networkCallback;
    private long lastReconnectWeatherAt = 0;
    // Front camera in use (owner 2027-01-02): banner + lyric
    // pause while any front camera is unavailable (in use by
    // another app), resume when it becomes available again.
    // AvailabilityCallback needs no CAMERA permission and
    // opens no camera. Registered only while overlay is on
    // and banner or lyrics master is on (disabled = zero work).
    private CameraManager.AvailabilityCallback cameraCallback;
    private final java.util.Set<String> frontCameraIds =
            new java.util.HashSet<>();
    private final java.util.Set<String> unavailableCameraIds =
            new java.util.HashSet<>();
    private volatile boolean frontCameraInUse = false;
    // Single tick scheduler state (main thread only, except destroyed
    // which refreshNow() reads from any thread). Exactly one tickLoop
    // is ever queued: scheduleTick() is the only way to post it.
    private volatile boolean destroyed = false;
    private boolean tickRunning = false;
    private boolean tickQueued = false;
    private boolean tickForce = false;
    private long tickDueAtMs = 0;      // elapsedRealtime of queued tick
    private long tickQueuedDelayMs = 0; // rerun delay while tick runs
    private boolean notifRetryQueued = false;
    // Tick watchdog (v1.9.5): last tick start + its interval, so a
    // lost tick chain (labels frozen while editor stays live) is
    // detected and reposted exactly once.
    private long lastTickAtMs = 0;
    private long lastTickIntervalMs = 2000;
    private boolean watchdogRunning = false;
    private long lastPowerDebugMs = 0;
    private Ringtone alertRingtone;
    // Charger disconnect grace (AutoMode): raw unplug time, 0 = plugged
    // or no disconnect in progress.
    private long disconnectSinceMs = 0;
    private boolean wasPlugged = false;
    // Debounced auto-mode trigger state.
    private final AutoMode.Debouncer<Boolean> orientationStable =
            new AutoMode.Debouncer<>();
    private final AutoMode.Debouncer<Boolean> gameStable =
            new AutoMode.Debouncer<>();
    private final AutoMode.Debouncer<String> fgStable =
            new AutoMode.Debouncer<>();

    /** Charge-only service (overlay off) runs while plugged in when
     *  ANY of the charging notification / 80% alert / full alert is on.
     *  One shared predicate for MainActivity, Receivers, the QS tile
     *  and this service, so alerts cannot silently stop running. */
    static boolean shouldRunChargeOnly(boolean plugged,
                                       boolean chargingNotification,
                                       boolean alert80, boolean alertFull) {
        return plugged && (chargingNotification || alert80 || alertFull);
    }
    static boolean shouldRunChargeOnly(Store store, Battery b) {
        return store != null && b != null && shouldRunChargeOnly(
                b.pluggedIn(),
                store.getBool("charging_notification", true),
                store.getBool("alert80_on", true),
                store.getBool("alert_full_on", true));
    }
    /** Record raw plug state for the disconnect grace. Returns the
     *  effective (debounced) plugged state for mode/notification. */
    private boolean notePlugState(Battery b) {
        long now = SystemClock.elapsedRealtime();
        if (b.pluggedIn()) { disconnectSinceMs = 0; wasPlugged = true; }
        else if (disconnectSinceMs == 0 && wasPlugged) {
            disconnectSinceMs = now; // brief-disconnect grace starts
            wasPlugged = false;
        }
        return AutoMode.pluggedDebounced(b.pluggedIn(),
                disconnectSinceMs, now);
    }
    private boolean effectivePlugged(Battery b) {
        return AutoMode.pluggedDebounced(b.pluggedIn(),
                disconnectSinceMs, SystemClock.elapsedRealtime());
    }

    static void start(Context c, boolean chargeOnly) {
        Intent i = new Intent(c, OverlayService.class);
        i.putExtra(EXTRA_CHARGE_ONLY, chargeOnly);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) { /* background FGS may be blocked; next app open retries */ }
    }
    static void stop(Context c) {
        c.stopService(new Intent(c, OverlayService.class));
    }
    /** Settings Preview: animate ONLY the Network segment in the real
     *  overlay (temporary segment if traffic is currently below threshold).
     *  Returns false when overlay is off/not running; caller still shows
     *  the in-Settings preview. Explicit preview works even if automatic
     *  traffic animation is OFF/None, so the choice can be checked. */
    static boolean previewTrafficAnimation() {
        return previewLabelAnimation("network");
    }
    static boolean previewLabelAnimation(String id, String typeOverride) {
        OverlayService s = instance;
        return s != null && !s.destroyed
                && s.previewLabelInternal(id, typeOverride);
    }
    /**
     * Request a tick ASAP. Safe from any thread: the request is
     * marshalled to the main thread and re-checked against the live
     * instance there, so a fetch finishing during a tick (or after
     * onDestroy) can neither duplicate the tick chain nor resurrect
     * a destroyed service. A shortened update interval also takes
     * effect now, and style edits apply live (no Apply button).
     */
    static void refreshNow() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            s.scheduleTick(0, false);
        } else {
            s.handler.post(() -> {
                if (instance == s && !s.destroyed) s.scheduleTick(0, false);
            });
        }
    }
    /** Network timing changed in the label sheet: restart the
     *  state machine now so new threshold/wait/sample apply
     *  instantly, no app restart, no waiting out the old delay. */
    static void networkTimingChanged() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable r = () -> {
            if (instance != s || s.destroyed) return;
            s.stopNetworkFastLoop();
            s.ensureNetworkFastLoop();
            s.scheduleTick(0, false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else s.handler.post(r);
    }
    /** Lightweight gate for LyricsListenerService: no wakeup
     *  when screen off / charge-only / overlay off / current
     *  mode has no lyrics label (Phase 1 fix). */
    static boolean lyricsListeningActive() {
        OverlayService s = instance;
        return s != null && !s.destroyed && s.screenOn
                && !s.frontCameraInUse
                && !s.chargeOnly && s.store != null
                && s.store.overlayOn()
                && s.store.currentMode().allLabels().contains("lyrics");
    }
    /**
     * Mode changed (manual pick, landscape-adjust enter/exit, delete
     * fallback, import): rebuild the overlay NOW on the main thread
     * from cached values — no waiting for the tick interval, no page
     * rebuild first, no precise fetch in the way. Precise labels of
     * the new mode are kicked async after the rebuild and refresh
     * when they land. A normal tick is still queued for
     * notification/session/alert settling.
     */
    static void modeChangedNow() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        if (Looper.myLooper() == Looper.getMainLooper()) s.applyModeNow();
        else s.handler.post(() -> {
            if (instance == s && !s.destroyed) s.applyModeNow();
        });
    }
    /** Auto toggled ON / trigger may have changed: evaluate Auto
     *  and rebuild instantly if it switches, instead of waiting a
     *  full tick interval. */
    static void autoCheckNow() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable r = () -> {
            if (instance != s || s.destroyed) return;
            s.store.loadModes();
            if (s.store.autoMode() && s.screenOn) {
                Battery b = new Battery(s);
                s.notePlugState(b);
                if (s.autoSwitch(b)) { s.applyModeNow(); return; }
            }
            s.scheduleTick(0, false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else s.handler.post(r);
    }
    /** Instant overlay rebuild for the current mode (main thread).
     *  Safe to call while a tick is queued; if a tick is running on
     *  this thread we are inside it (autoSwitch) and that tick
     *  rebuilds with the new mode itself, so just queue a rerun. */
    private void applyModeNow() {
        if (destroyed) return;
        if (tickRunning) { scheduleTick(0, true); return; }
        long t0 = SystemClock.elapsedRealtime();
        store.loadModes();
        chargeOnly = !store.overlayOn();
        if (chargeOnly || !Settings.canDrawOverlays(this)) {
            if (overlayWanted || !windows.isEmpty()) hideOverlay();
            scheduleTick(0, false);
            return;
        }
        if (!screenOn) { scheduleTick(0, false); return; }
        if (!overlayWanted) showOverlay();
        Battery b = new Battery(this);
        notePlugState(b);
        Store.Mode cm = store.currentMode();
        rebuildOverlay(b, cm);
        // Precise fetch AFTER the rebuild, async: cached values are
        // already on screen, fresh precise values refresh on land.
        metrics.ensurePreciseNow(cm, b);
        ensureAutoCheckLoop();
        ensureTickWatchdog();
        DebugLog.log("MODE", "instant apply " + cm.id + " in "
                + (SystemClock.elapsedRealtime() - t0) + "ms");
        scheduleTick(0, false);
    }
    /** App UI foreground? Drives the v1.10.15 background CPU
     *  policy (10s tick, animations off, slower broadcast). */
    private boolean appForeground() {
        return ResourceStats.isForeground();
    }
    private boolean gamingMode() {
        try { return "gaming".equals(store.currentMode().type); }
        catch (Throwable t) { return false; }
    }
    /** MainActivity resumed/paused: apply the background CPU
     *  policy at once instead of waiting out a 10s tick.
     *  Foreground: tick now (editor/preview live again),
     *  animations + broadcast rotation back to normal speed.
     *  Background: stop running label/broadcast/offline
     *  animations (snap to final state), slow the rotation. */
    static void appForegroundChanged(boolean fg) {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable r = () -> {
            if (instance != s || s.destroyed) return;
            DebugLog.log("SYSTEM", BackgroundCpu.describe(fg,
                    s.store.currentMode().intervalMs,
                    s.gamingMode()));
            if (!fg) s.stopBackgroundAnimations();
            // Re-time the auxiliary loops + rotation now.
            s.handler.removeCallbacks(s.autoCheckLoop);
            s.autoCheckRunning = false;
            s.ensureAutoCheckLoop();
            s.handler.removeCallbacks(s.tickWatchdog);
            s.watchdogRunning = false;
            s.ensureTickWatchdog();
            if (s.broadcastAdded) {
                s.handler.removeCallbacks(s.broadcastRotate);
                s.broadcastRotating = false;
                s.scheduleBroadcastRotate();
                // Marquee/offline wave follow the new state.
                s.broadcastRolling = false;
                s.broadcastRollingText = null;
                s.broadcastShownSig = null;
                s.showBroadcastItem(false);
            }
            if (fg) {
                for (LabelWindow w
                        : new ArrayList<>(s.windows.values()))
                    s.ensureAutoAnimation(w);
                s.scheduleTick(0, false);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else s.handler.post(r);
    }
    /** Background entry: cancel every running overlay
     *  animation and snap windows to their final state, so
     *  nothing keeps invalidating at frame rate. */
    private void stopBackgroundAnimations() {
        for (LabelWindow w : new ArrayList<>(windows.values())) {
            if (w.valueAnim != null) {
                w.valueAnim.cancel(); w.valueAnim = null;
                w.valueAnimType = null; w.valueFraction = 1f;
            }
            if (w.autoRun != null) {
                handler.removeCallbacks(w.autoRun);
                w.autoRun = null;
            }
            w.autoSig = null;
            if (w.anim != null) {
                boolean wasExiting = w.exiting;
                w.anim.cancel(); w.anim = null; w.animType = null;
                w.exiting = false;
                w.fraction = wasExiting ? 0f : 1f;
                if (wasExiting && !w.preview) {
                    removeWindow(w);
                    continue;
                }
            }
            if (w.tv != null) resetTransform(w.tv);
        }
        if (broadcastAnim != null) {
            broadcastAnim.cancel(); broadcastAnim = null;
        }
        if (broadcastText != null) {
            AnimFx.reset(broadcastText);
            // Manual roll only: never selected/native marquee.
            broadcastText.setSelected(false);
            broadcastText.setSingleLine(false);
            broadcastText.setMaxLines(1);
            broadcastText.setHorizontallyScrolling(false);
            broadcastText.setEllipsize(broadcastRolling ? null
                    : android.text.TextUtils.TruncateAt.END);
        }
        stopOfflineAnim();
        refreshSeparators();
        layoutWindows();
    }
    /** Rebuild overlay windows for mode cm from current/cached
     *  values. Shared by tick() and applyModeNow(); never fetches
     *  precise data itself (caller kicks that async). */
    private void rebuildOverlay(Battery b, Store.Mode cm) {
        boolean styleChanged = !windows.isEmpty()
                && lastStyleSig != null
                && !styleSig(cm).equals(lastStyleSig);
        long[] segTok = DebugLog.profileStart();
        java.util.List<Metrics.Seg> segs = metrics.segmentsEnsured(cm, b);
        DebugLog.profileEnd("segments", segTok);
        if (!store.getBool("style_right_edge_v1", false))
            store.migrateRightEdge(this, Store.measureLine(this, cm,
                    Metrics.joinSegments(segs, Metrics.separator(cm.spacing))));
        long[] ovTok = DebugLog.profileStart();
        updateOverlaySegments(segs, cm, styleChanged);
        DebugLog.profileEnd("overlayWindows", ovTok);
        updateBroadcast(); // banner yields to lyric centre label
    }
    // Lightweight Auto trigger check, decoupled from the mode's
    // refresh interval (Charging ticks every 5s): while Auto is ON,
    // screen on and overlay on, evaluate triggers every 500ms and
    // rebuild instantly on a switch. No session/notification/
    // precise work here; the normal tick still owns that.
    private boolean autoCheckRunning = false;
    private final Runnable autoCheckLoop = new Runnable() {
        @Override public void run() {
            autoCheckRunning = false;
            if (destroyed || !screenOn || chargeOnly
                    || !store.overlayOn() || !store.autoMode()) return;
            DebugCounters.autoCheckTicks.incrementAndGet();
            try {
                Battery b = new Battery(OverlayService.this);
                notePlugState(b);
                if (autoSwitch(b)) {
                    applyModeNow();
                    return; // applyModeNow re-ensures the loop
                }
            } catch (Throwable t) { DebugLog.error("auto check", t); }
            ensureAutoCheckLoop();
        }
    };
    private void ensureAutoCheckLoop() {
        if (destroyed || autoCheckRunning || !screenOn || chargeOnly
                || !store.overlayOn() || !store.autoMode()) return;
        autoCheckRunning = true;
        handler.postDelayed(autoCheckLoop,
                BackgroundCpu.autoCheckDelayMs(appForeground()));
    }
    @Override public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Rotation: evaluate Auto at once, not at the next tick.
        if (destroyed) return;
        handler.removeCallbacks(autoCheckLoop);
        autoCheckRunning = false;
        autoCheckLoop.run();
        scheduleTick(0, false);
    }
    /**
     * The ONLY way tickLoop is posted (main thread only). Invariants:
     * tickQueued == a tickLoop post is pending, or a rerun was
     * requested while tickRunning; never both, never two posts.
     * A request earlier than the queued tick pulls it forward by
     * removing the pending post first; a request during a tick queues
     * exactly one rerun after it.
     */
    private void scheduleTick(long delayMs, boolean force) {
        if (destroyed) return;
        if (force) tickForce = true;
        long delay = Math.max(0, delayMs);
        long now = SystemClock.elapsedRealtime();
        if (tickRunning) {
            if (!tickQueued || delay < tickQueuedDelayMs)
                tickQueuedDelayMs = delay;
            tickQueued = true;
            return;
        }
        if (tickQueued) {
            if (now + delay < tickDueAtMs) {
                handler.removeCallbacks(tickLoop);
                tickDueAtMs = now + delay;
                handler.postDelayed(tickLoop, delay);
            }
            return;
        }
        tickQueued = true;
        tickDueAtMs = now + delay;
        handler.postDelayed(tickLoop, delay);
    }

    /** Watchdog: while overlay is on + screen on, check every 1s
     *  that ticks are landing. If a tick is overdue (>2x interval)
     *  and none is running, drop any stale queued post and repost
     *  one forced tick. Separate chain from tickLoop, so it can
     *  recover a lost tick chain; stops itself when idle/off. */
    private final Runnable tickWatchdog = new Runnable() {
        @Override public void run() {
            watchdogRunning = false;
            if (destroyed || !screenOn || chargeOnly
                    || !store.overlayOn()) return;
            long now = SystemClock.elapsedRealtime();
            if (!tickRunning && FlashFix.tickOverdue(
                    lastTickAtMs, now, lastTickIntervalMs)) {
                DebugCounters.watchdogRecovers.incrementAndGet();
                DebugLog.log("OVERLAY", "tick watchdog recover"
                        + " lastTickAgoMs=" + (now - lastTickAtMs)
                        + " intervalMs=" + lastTickIntervalMs
                        + " queued=" + tickQueued
                        + " mode=" + store.currentModeId());
                handler.removeCallbacks(tickLoop);
                tickQueued = false; tickQueuedDelayMs = 0;
                scheduleTick(0, true);
            }
            ensureTickWatchdog();
        }
    };
    private void ensureTickWatchdog() {
        if (destroyed || watchdogRunning || !screenOn || chargeOnly
                || store == null || !store.overlayOn()) return;
        watchdogRunning = true;
        handler.postDelayed(tickWatchdog,
                BackgroundCpu.watchdogDelayMs(appForeground()));
    }

    /** Pure: any front camera currently unavailable (in use). */
    static boolean frontInUseState(java.util.Set<String> front,
            java.util.Set<String> unavailable) {
        if (front == null || unavailable == null) return false;
        for (String id : unavailable)
            if (front.contains(id)) return true;
        return false;
    }
    static final String FRONT_CAMERA_PAUSE_KEY =
            "front_camera_pause";
    /** Owner switch (Settings, above Lyrics), default ON. */
    static boolean frontCameraPauseOn(Store store) {
        return store == null || store.getBool(
                FRONT_CAMERA_PAUSE_KEY, true);
    }
    /** Pure: watch the front camera only while the owner switch
     *  is ON and something it pauses can actually show
     *  (disabled = zero work, no callback registered). */
    static boolean cameraWatchWanted(boolean pauseOn,
            boolean overlayOn, boolean broadcastMaster,
            boolean lyricsMaster) {
        return pauseOn && overlayOn
                && (broadcastMaster || lyricsMaster);
    }
    static boolean frontCameraInUse() {
        OverlayService s = instance;
        return s != null && !s.destroyed && s.frontCameraInUse;
    }
    /** Register/unregister the availability callback to match
     *  cameraWatchWanted. Main thread only. */
    private void syncCameraWatch() {
        if (destroyed || store == null) return;
        boolean wanted = cameraWatchWanted(
                frontCameraPauseOn(store), store.overlayOn(),
                Broadcast.masterOn(store), Lyrics.masterOn(store));
        if (wanted == (cameraCallback != null)) return;
        try {
            CameraManager cm = (CameraManager)
                    getSystemService(CAMERA_SERVICE);
            if (cm == null) return;
            if (!wanted) {
                cm.unregisterAvailabilityCallback(cameraCallback);
                cameraCallback = null;
                unavailableCameraIds.clear();
                if (frontCameraInUse) {
                    frontCameraInUse = false;
                    DebugLog.log("CAMERA", "front camera watch off"
                            + " (switch/banner/lyrics disabled),"
                            + " pause cleared: banner + lyric resumed");
                    updateBroadcast();
                    scheduleTick(0, false);
                }
                return;
            }
            frontCameraIds.clear();
            for (String id : cm.getCameraIdList()) {
                try {
                    Integer facing = cm.getCameraCharacteristics(id)
                            .get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing
                            == CameraCharacteristics.LENS_FACING_FRONT)
                        frontCameraIds.add(id);
                } catch (Throwable ignored) {}
            }
            cameraCallback = new CameraManager.AvailabilityCallback() {
                @Override public void onCameraUnavailable(String id) {
                    unavailableCameraIds.add(id);
                    applyFrontCameraState();
                }
                @Override public void onCameraAvailable(String id) {
                    unavailableCameraIds.remove(id);
                    applyFrontCameraState();
                }
            };
            cm.registerAvailabilityCallback(cameraCallback, handler);
            DebugLog.log("CAMERA", "front camera watch on frontIds="
                    + frontCameraIds.size());
        } catch (Throwable t) {
            DebugLog.error("camera watch", t);
            cameraCallback = null;
        }
    }
    /** Front-camera state flipped: pause banner + lyric now,
     *  or resume both. Main thread (callback handler). */
    private void applyFrontCameraState() {
        if (destroyed) return;
        boolean inUse = frontInUseState(frontCameraIds,
                unavailableCameraIds);
        if (inUse == frontCameraInUse) return;
        frontCameraInUse = inUse;
        if (inUse) {
            DebugLog.log("CAMERA", "front camera in use:"
                    + " banner + lyric paused");
            hideBroadcast();
            handler.removeCallbacks(lyricsFastLoop);
            lyricsFastRunning = false;
            LabelWindow w = windows.get("lyrics");
            if (w != null) { removeWindow(w); refreshSeparators();
                layoutWindows(); }
            cancelLyricNotification();
        } else {
            DebugLog.log("CAMERA", "front camera free:"
                    + " banner + lyric resumed");
            updateBroadcast();
            scheduleTick(0, false);
        }
    }

    /** Lyrics master toggled (QS tile / Settings): OFF kills the
     *  fast loop and lyric notification at once, then a normal tick
     *  hides the label; ON ticks so lyrics resume. Other labels
     *  are untouched either way. */
    static void lyricsMasterChanged() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable apply = () -> {
            if (instance != s || s.destroyed) return;
            if (!Lyrics.masterOn(s.store)) {
                s.handler.removeCallbacks(s.lyricsFastLoop);
                s.lyricsFastRunning = false;
                s.cancelLyricNotification();
                s.applyLyricGate(); // banner resumes at once
            }
            s.syncCameraWatch();
            s.scheduleTick(0, false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run();
        else s.handler.post(apply);
    }

    /** Pause-on-front-camera switch toggled in Settings: sync
     *  the callback at once (OFF unregisters it and resumes a
     *  paused banner/lyric; ON registers it if wanted). */
    static void frontCameraPauseChanged() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable apply = () -> {
            if (instance != s || s.destroyed) return;
            s.syncCameraWatch();
            s.scheduleTick(0, false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run();
        else s.handler.post(apply);
    }

    /** Is the lyric label window currently added (displaying)? */
    static boolean lyricWindowVisible() {
        OverlayService s = instance;
        if (s == null || s.destroyed) return false;
        LabelWindow w = s.windows.get("lyrics");
        return w != null && w.added;
    }
    /** Pure banner gate state: lyric counts as active from
     *  playback/fetch start, BEFORE the first line/window.
     *  loopActive already requires master ON + lyrics label in
     *  mode + screen/overlay on, so masterOn alone (no song)
     *  is never active and never hides the banner. */
    static boolean lyricActiveState(boolean loopActive,
            boolean windowVisible, boolean fastRunning,
            boolean windowPresent, boolean playbackOrFetch) {
        return loopActive && (windowVisible || fastRunning
                || windowPresent || playbackOrFetch);
    }
    /** Lyric active right now? Cached state only (window map,
     *  fast-loop flag, Lyrics' cached playback/fetch flags):
     *  no media-session IPC, no network, per tick or rotate. */
    static boolean lyricActive() {
        OverlayService s = instance;
        if (s == null || s.destroyed || s.store == null
                || s.frontCameraInUse)
            return false;
        LabelWindow w = s.windows.get("lyrics");
        return lyricActiveState(s.lyricsLoopActive(),
                w != null && w.added, s.lyricsFastRunning,
                w != null && !w.exiting,
                Lyrics.activePlaybackOrFetch());
    }
    /** Lyric activity may have flipped (fetch began, fast loop
     *  started/stopped, master toggled): apply the banner gate
     *  instantly on the main thread -- hide now when lyric just
     *  became active under Prioritize-lyric, resume cleanly
     *  when it cleared. No tick is queued, so this can never
     *  re-trigger the lyrics loop. Safe from any thread. */
    static void lyricGateChanged() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable r = () -> {
            if (instance == s && !s.destroyed) s.applyLyricGate();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else s.handler.post(r);
    }
    private void applyLyricGate() {
        if (lyricActive() && Broadcast.prioritizeLyric(store))
            hideBroadcast();
        else if (!lyricActive() && !broadcastAdded)
            updateBroadcast(); // resume if it was yielding
    }
    /** Export-time sync of live (non-counter) debug state. */
    static void syncDebugState() {
        OverlayService s = instance;
        DebugCounters.lyricsCurrentlyRunning =
                s != null && !s.destroyed && s.lyricsFastRunning;
    }
    static boolean debugChargeOnly() {
        OverlayService s = instance;
        return s != null && !s.destroyed && s.chargeOnly;
    }
    static boolean debugScreenOn() {
        OverlayService s = instance;
        return s == null || s.destroyed || s.screenOn;
    }
    /** Export-time overlay/leak snapshot: window IDs only,
     *  never label text values. */
    static String debugOverlayState() {
        OverlayService s = instance;
        if (s == null || s.destroyed)
            return "windowCount=0 windowOrderIds=[]"
                    + " broadcastAdded=false promptShowing=false"
                    + " lyricWindowVisible=false lyricActive=false"
                    + " frontCameraInUse=false cameraWatch=false"
                    + " frontCameraPause=true"
                    + " offlineAnimRunning=false gameCacheSize=0"
                    + " lastValueAnimAtSize=0";
        return "windowCount=" + s.windows.size()
                + " windowOrderIds=" + s.windowOrder
                + " broadcastAdded=" + s.broadcastAdded
                + " promptShowing=" + s.promptShowing
                + " lyricWindowVisible=" + lyricWindowVisible()
                + " lyricActive=" + lyricActive()
                + " frontCameraInUse=" + s.frontCameraInUse
                + " cameraWatch=" + (s.cameraCallback != null)
                + " frontCameraPause="
                + frontCameraPauseOn(s.store)
                + " offlineAnimRunning=" + (s.offlineAnim != null)
                + " gameCacheSize=" + s.gameCache.size()
                + " lastValueAnimAtSize=" + s.lastValueAnimAt.size();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        boolean aggressive = level >= TRIM_MEMORY_RUNNING_CRITICAL
                || level >= TRIM_MEMORY_COMPLETE;
        // Keep the displaying lyric; drop memo/candidates/reports.
        Lyrics.trimMemory(this, aggressive, lyricWindowVisible());
        Precise.trim();
        if (store != null) store.trimMemory();
        DebugLog.trimMemory(aggressive);
        DebugLog.log("SYSTEM", "service trim level=" + level
                + " aggressive=" + aggressive);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        store = new Store(this);
        sessions = new Sessions(store);
        metrics = new Metrics(this, store);
        DebugLog.init(this);
        Precise.init(this);
        Precise.autoCheckRoot(this, store); // silent, grant recorded only
        if (Lyrics.masterOn(store))
            try { Lyrics.pruneExpiredCache(store); } catch (Throwable ignored) {}
        DebugLog.log("SYSTEM", "service onCreate");
        if (Precise.onUpdate == null) Precise.onUpdate = OverlayService::refreshNow;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        PowerManager pm0 = (PowerManager) getSystemService(POWER_SERVICE);
        screenOn = pm0 == null || pm0.isInteractive();
        previousModeId = store.getStr("previous_mode", "normal");
        createChannels();
        registerReceivers();
        registerNetworkCallback();
        syncCameraWatch();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Foreground-service contract FIRST, before lyric actions or
        // any stopSelf decision: a startForegroundService() start must
        // reach startForeground() promptly or Android kills the app
        // with ForegroundServiceDidNotStartInTimeException.
        store.loadModes();
        Battery b0 = new Battery(this);
        notePlugState(b0);
        chargeOnly = !store.overlayOn();
        syncCameraWatch();
        NotifSnapshot snap = buildNotificationSnapshot(b0);
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(NOTIF_ID, snap.notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIF_ID, snap.notification);
            lastNotifText = snap.key; // only after it actually posted
        } catch (Exception e) {
            // Background FGS restriction: stop cleanly, never crash.
            DebugLog.error("startForeground", e);
            stopSelf(); return START_NOT_STICKY;
        }
        if (intent != null && (ACTION_LYRIC_PREV.equals(intent.getAction())
                || ACTION_LYRIC_NEXT.equals(intent.getAction()))) {
            int dir = ACTION_LYRIC_PREV.equals(intent.getAction()) ? -1 : 1;
            lyricNotifOverride = "Searching other lyrics\u2026";
            updateLyricNotification(true);
            Lyrics.cycleCandidate(this, store, dir, msg -> {
                if (destroyed) return;
                lyricNotifOverride = msg;
                updateLyricNotification(true);
                handler.postDelayed(() -> {
                    if (destroyed) return;
                    lyricNotifOverride = "";
                    updateLyricNotification(true);
                }, 2500);
                refreshNow();
            });
            scheduleTick(0, false);
            return START_STICKY;
        }
        if (intent != null && (ACTION_MODE_PREV.equals(intent.getAction())
                || ACTION_MODE_NEXT.equals(intent.getAction()))) {
            cycleModeFromNotification(
                    ACTION_MODE_PREV.equals(intent.getAction()) ? -1 : 1);
            return START_STICKY;
        }
        DebugLog.log("SYSTEM", "service start chargeOnly=" + chargeOnly + " mode=" + store.currentModeId()
                + " window=TYPE_APPLICATION_OVERLAY"
                + " (Android may hide overlays over Settings/system"
                + " screens; service stays alive and returns after)");
        if (chargeOnly && !shouldRunChargeOnly(store, b0)
                && AutoMode.disconnectGraceRemainingMs(b0.pluggedIn(),
                        disconnectSinceMs,
                        SystemClock.elapsedRealtime()) == 0) {
            stopSelf(); return START_NOT_STICKY;
        }
        if (!chargeOnly && Settings.canDrawOverlays(this)) {
            showOverlay();
            applyModeNow(); // labels now, not at first tick
        } else {
            hideOverlay(); // OFF or permission revoked: no labels
            scheduleTick(0, false);
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        destroyed = true; // scheduler/refreshNow become no-ops first
        Precise.onServiceDestroyed(); // unbind Shizuku, drop late fetches
        if (sessions != null) sessions.flushDaily(); // service-stop flush
        tickQueued = false; tickForce = false; notifRetryQueued = false;
        DebugLog.log("SYSTEM", "service stop"); DebugLog.flush();
        handler.removeCallbacksAndMessages(null);
        lyricsFastRunning = false;
        networkFastRunning = false;
        stopAlertRingtone();
        cancelLyricNotification();
        hideOverlay(); hidePrompt();
        if (cameraCallback != null) {
            try {
                CameraManager cm = (CameraManager)
                        getSystemService(CAMERA_SERVICE);
                if (cm != null)
                    cm.unregisterAvailabilityCallback(cameraCallback);
            } catch (Exception ignored) {}
            cameraCallback = null;
        }
        if (networkCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager)
                        getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
            networkCallback = null;
        }
        try { unregisterReceiver(powerReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void createChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CH_OVERLAY, "Overlay",
                NotificationManager.IMPORTANCE_LOW));
        NotificationChannel charging = new NotificationChannel(CH_CHARGING, "Charging",
                NotificationManager.IMPORTANCE_LOW);
        charging.setSound(null, null); charging.enableVibration(false); charging.setShowBadge(false);
        nm.createNotificationChannel(charging);
        nm.createNotificationChannel(new NotificationChannel(CH_ALERTS, "Battery alerts",
                NotificationManager.IMPORTANCE_HIGH));
        NotificationChannel lyrics = new NotificationChannel(CH_LYRICS,
                "Lyrics", NotificationManager.IMPORTANCE_LOW);
        lyrics.setSound(null, null); lyrics.enableVibration(false);
        lyrics.setShowBadge(false);
        nm.createNotificationChannel(lyrics);
    }

    /** Watch for validated internet returning. Callback only
     *  does work when a weather fetch failed offline (dish
     *  showing) and banner+conditions are on -- otherwise it
     *  returns immediately (disabled = zero fetch work). */
    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback =
                    new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(
                        Network network,
                        NetworkCapabilities caps) {
                    if (caps == null
                            || !caps.hasCapability(NetworkCapabilities
                                    .NET_CAPABILITY_INTERNET)
                            || !caps.hasCapability(NetworkCapabilities
                                    .NET_CAPABILITY_VALIDATED))
                        return;
                    onConnectionReturned();
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Throwable t) {
            DebugLog.error("network callback register", t);
            networkCallback = null;
        }
    }
    private void onConnectionReturned() {
        if (destroyed || store == null) return;
        // VPN-underlay honesty, same check the fetch uses.
        if (Broadcast.isOffline(this)) return;
        long now = System.currentTimeMillis();
        if (!Broadcast.reconnectWeatherDue(
                Broadcast.weatherOffline(store),
                Broadcast.masterOn(store),
                Broadcast.contentOn(store, "conditions"),
                lastReconnectWeatherAt, now)) return;
        lastReconnectWeatherAt = now;
        DebugLog.log("BROADCAST",
                "connection returned: weather refresh now "
                + "(offline failure pending, interval skipped)");
        // Bypasses every timer; success clears bc_wx_offline
        // (dish gone) and broadcastChanged re-renders at once.
        Broadcast.refreshWeatherAsync(this, store, null);
    }

    private void registerReceivers() {
        powerReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                Battery b = new Battery(c);
                sessions.observeSession(b);
                sessions.observeDaily(b);
                sessions.flushDaily(); // plug-transition flush
                // v1.10.11 plug/flash debug: ms timestamps +
                // disconnect duration so a millisecond status-bar
                // flash can be matched to a real plug event.
                long plugNowMs = SystemClock.elapsedRealtime();
                DebugLog.log("BATTERY", "plug event "
                        + i.getAction()
                        + " atElapsedMs=" + plugNowMs
                        + " plugged=" + b.plugged
                        + " charging=" + b.charging()
                        + " pct=" + b.pct);
                if (Intent.ACTION_POWER_CONNECTED.equals(i.getAction())) {
                    if (disconnectSinceMs != 0) {
                        long gapMs = plugNowMs - disconnectSinceMs;
                        DebugLog.log("BATTERY",
                                "plug reconnect after disconnectMs="
                                + gapMs + (gapMs < AutoMode
                                    .DISCONNECT_GRACE_MS
                                    ? " brief-flash-candidate"
                                    : ""));
                    }
                    disconnectSinceMs = 0; wasPlugged = true;
                    // Prompt only in Auto, not while a manual override
                    // (incl. an earlier "Not now") is holding a mode.
                    if (store.autoMode() && !promptShowing
                            && store.autoOverrideMode().isEmpty()
                            && !"charging".equals(store.currentMode().type)) {
                        showChargingPrompt();
                    }
                } else if (Intent.ACTION_POWER_DISCONNECTED.equals(i.getAction())) {
                    hidePrompt();
                    // Brief-disconnect grace: do not leave Charging
                    // mode or stop charge-only yet. The tick at grace
                    // expiry decides if still unplugged.
                    if (disconnectSinceMs == 0)
                        disconnectSinceMs = plugNowMs;
                    wasPlugged = false;
                    // Debounce redraw: a brief disconnect must not
                    // redraw/flash the overlay; tick only at grace
                    // expiry (reconnect cancels via plugged state).
                    scheduleTick(AutoMode.DISCONNECT_GRACE_MS + 50,
                            false);
                    return;
                }
                scheduleTick(0, false);
            }
        };
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_POWER_CONNECTED);
        pf.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(powerReceiver, pf);
        screenReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                screenOn = Intent.ACTION_SCREEN_ON.equals(i.getAction());
                sessions.flushDaily(); // screen-transition flush
                DebugLog.log("SYSTEM", screenOn ? "screen ON" : "screen OFF");
                if (screenOn) scheduleTick(0, false);
                else { hideOverlay(); hidePrompt();
                    handler.removeCallbacks(autoCheckLoop);
                    autoCheckRunning = false;
                    handler.removeCallbacks(lyricsFastLoop);
                    lyricsFastRunning = false;
                    stopNetworkFastLoop();
                    handler.removeCallbacks(tickWatchdog);
                    watchdogRunning = false;
                    Lyrics.trimMemory(c, false, false);
                    Precise.trim();
                    if (store != null) store.trimMemory();
                } // free window buffers while display off
            }
        };
        IntentFilter sf = new IntentFilter();
        sf.addAction(Intent.ACTION_SCREEN_ON); sf.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screenReceiver, sf);
    }

    // ---------- per-label overlay windows (v1.5.0-beta) ----------
    // Each label is its OWN overlay window/group in a fixed slot. The
    // coordinator keeps the right edge fixed; only a changed label's
    // window is updated/animated, other windows are never touched
    // (no whole-overlay redraw, flash or move).
    static final class LabelWindow {
        String id; LinearLayout root; OutlineTextView tv; OutlineTextView tv2;
        boolean left = false; // compat
        int group = Store.Mode.GROUP_RIGHT; // Left/Center/Right
        WindowManager.LayoutParams params;
        int slotW = 0;          // slot width laid out (hysteresis below)
        // v1.6.2: grows immediately, shrinks only after 10s stable
        // narrower (mode/style change resets exact), so width jitter
        // cannot move neighbours every tick.
        final FlashFix.Slot slot = new FlashFix.Slot();
        float fraction = 1f;    // show/hide animation 0..1
        boolean exiting = false, preview = false, added = false;
        ValueAnimator anim, valueAnim;
        String animType = null, valueAnimType = null;
        float valueFraction = 1f;
        long lastAnimLayoutAt = 0;
        Runnable hold, autoRun;
        String previewType = null;
        String autoSig = null;
        String lastText = null;
        int appliedX = Integer.MIN_VALUE, appliedY = Integer.MIN_VALUE;
        int appliedW = Integer.MIN_VALUE;
        int appliedH = Integer.MIN_VALUE;
        float appliedAlpha = -1f; int appliedFlags = -1;
    }
    final Map<String, LabelWindow> windows = new LinkedHashMap<>();
    final List<String> windowOrder = new ArrayList<>(); // left -> right
    String lastSegModeId = null;
    boolean overlayEstablished = false;
    boolean overlayWanted = false;
    Integer dragRight = null, dragY = null; // transient Right-group drag
    Integer dragLeftX = null, dragLeftY = null; // transient Left-group drag
    Integer dragCenterX = null, dragCenterY = null; // Center-group drag

    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) { overlayWanted = false; return; }
        overlayWanted = true; // windows are created by the segment diff
    }
    private void hideOverlay() {
        stopNetworkFastLoop();
        hideBroadcast();
        overlayWanted = false;
        for (LabelWindow w : new ArrayList<>(windows.values())) removeWindow(w);
        windows.clear(); windowOrder.clear();
        lastSegModeId = null; overlayEstablished = false;
        dragRight = null; dragY = null; dragLeftX = null; dragLeftY = null;
        dragCenterX = null; dragCenterY = null;
    }

    // ---------- Broadcast Feed centre item (v1.10.1) ----------
    // Plain text in the centre status-bar slot, exactly like the
    // other overlay labels: transparent, mode text size/font/
    // outline/shadow, centre-group X/Y. NOT a pill below the bar.
    // Its window is separate from every label window and its slot
    // width/height are fixed, so rotating items never move it or
    // any neighbour. Yields while the lyric centre label shows.
    private OutlineTextView broadcastText;
    private FrameLayout broadcastContainer;
    private boolean broadcastAdded = false;
    private ValueAnimator broadcastAnim;
    private String broadcastStyleSig = null;
    private int bcAppliedX = Integer.MIN_VALUE, bcAppliedY = 0;
    private int bcAppliedW = 0, bcAppliedH = 0;
    private float bcAppliedAlpha = -1f;
    private int bcAppliedFlags = -1;
    private boolean broadcastRotating = false;
    private boolean broadcastRolling = false;
    private String broadcastRollingText = null;
    // v1.10.20 background marquee: manual scroll stepped at
    // ~15fps (66ms) instead of native frame-rate marquee.
    private boolean broadcastManualRoll = false;
    private int broadcastRollFrame = 0;
    private int broadcastRollMaxPx = 0;
    // Current item kind + its roll travel, kept across the
    // entrance animation: stopBroadcastMarquee() zeroes
    // broadcastRollMaxPx while the entrance owns the view,
    // and scheduleBroadcastRotate() runs AFTER that, so
    // reading broadcastRollMaxPx there gave 0, newsRollMs
    // returned 0, and rotation fell back to the long
    // displayMs delay -- the headline looped meanwhile.
    private String broadcastCurrentKind = null;
    private int broadcastItemRollMaxPx = 0;
    private final Runnable broadcastMarqueeStep = new Runnable() {
        @Override public void run() {
            if (destroyed || !screenOn || chargeOnly
                    || !broadcastManualRoll || broadcastText == null) {
                broadcastManualRoll = false;
                return;
            }
            // Option B: roll via translationX inside the
            // clipping container; scrollX must stay 0 (a
            // non-zero scrollX means VERY_WIDE crept back).
            if (broadcastText.getScrollX() != 0) {
                DebugLog.log("BROADCAST", "scroll heal"
                        + broadcastDiag());
                broadcastText.scrollTo(0, 0);
            }
            float tx = broadcastText.getTranslationX();
            if (tx > 0f || tx < -broadcastRollMaxPx)
                updateBroadcastRollMax(broadcastRollMaxPx);
            broadcastRollFrame++;
            boolean fg = appForeground();
            // Same ~30dp/s in both states: 1dp/33ms fg,
            // 2dp/66ms bg (15fps background CPU policy).
            int step = Math.max(1, Theme.dp(OverlayService.this,
                    fg ? 1 : 2));
            int pause = fg ? 30 : 15; // ~1s hold either way
            // News headline rolls exactly once then holds
            // at the end; other long items keep looping.
            int off = BackgroundCpu.marqueeOffset(
                    broadcastRollFrame, broadcastRollMaxPx, step,
                    pause, !"news".equals(broadcastCurrentKind));
            off = BackgroundCpu.clampScrollX(off, broadcastRollMaxPx);
            if (broadcastText.getTranslationX() != -off)
                broadcastText.setTranslationX(-off);
            handler.postDelayed(this,
                    BackgroundCpu.marqueeFrameMs(fg));
        }
    };
    /** Update roll travel and immediately clamp a live
     *  translationX into [-maxPx, 0]: a slot shrink while
     *  rolling must not leave tx beyond the new travel
     *  for the residue self-heal to discard (v1.1.8 log
     *  tx=-112 vs rollMaxPx=82). Frame re-phases to the
     *  end-hold when tx had to be clamped to the end. */
    private void updateBroadcastRollMax(int maxPx) {
        broadcastRollMaxPx = Math.max(0, maxPx);
        broadcastItemRollMaxPx = broadcastRollMaxPx;
        // Only clamp while the manual roll owns tx; during
        // an entrance animation tx belongs to the animator
        // and clamping it would fight the transition.
        if (broadcastText == null || !broadcastManualRoll)
            return;
        float tx = broadcastText.getTranslationX();
        float clamped = BackgroundCpu.clampTranslationX(
                tx, broadcastRollMaxPx);
        if (clamped != tx) {
            broadcastText.setTranslationX(clamped);
            boolean fg = appForeground();
            int step = Math.max(1, Theme.dp(this, fg ? 1 : 2));
            broadcastRollFrame = BackgroundCpu.marqueeEndFrame(
                    broadcastRollMaxPx, step, fg ? 30 : 15);
        }
    }
    private void stopBroadcastMarquee() {
        broadcastManualRoll = false;
        // No stale travel on non-rolling items/logs
        // (v1.1.8: rolling=false still logged rollMaxPx=82).
        // Callers that restart after an entrance capture
        // the travel BEFORE stopping.
        broadcastRollMaxPx = 0;
        broadcastRollFrame = 0;
        handler.removeCallbacks(broadcastMarqueeStep);
        if (broadcastText != null) {
            broadcastText.setTranslationX(0f);
            if (broadcastText.getScrollX() != 0)
                broadcastText.scrollTo(0, 0);
        }
    }
    /** One-line banner diagnostics for add/heal logs. */
    private String broadcastDiag() {
        if (broadcastText == null) return " scrollX=-1 tx=0"
                + " rolling=" + broadcastRolling
                + " rollMaxPx=" + broadcastRollMaxPx
                + " ellipsize=null selected=false"
                + " layoutW=-1 lineW=-1 lineLeft=-1";
        android.text.Layout layout = broadcastText.getLayout();
        return " scrollX=" + broadcastText.getScrollX()
                + " tx=" + broadcastText.getTranslationX()
                + " kind=" + broadcastCurrentKind
                + " rolling=" + broadcastRolling
                + " rollMaxPx=" + broadcastRollMaxPx
                + " itemRollMaxPx=" + broadcastItemRollMaxPx
                + " ellipsize=" + broadcastText.getEllipsize()
                + " selected=" + broadcastText.isSelected()
                + " layoutW=" + (layout == null ? -1
                        : layout.getWidth())
                + " lineW=" + (layout == null
                        || layout.getLineCount() == 0 ? -1
                        : layout.getLineWidth(0))
                + " lineLeft=" + (layout == null
                        || layout.getLineCount() == 0 ? -1
                        : layout.getLineLeft(0));
    }
    /** Option B configure BEFORE setText: never singleLine
     *  (it enables horizontallyScrolling -> VERY_WIDE
     *  1048576px layout centred at scrollX~523944, the
     *  proven invisible-banner cause). Bounded width +
     *  translationX roll inside the clipping container. */
    private void configureBroadcastText(boolean rolling,
                                        int slotW,
                                        float textPx) {
        broadcastText.setSingleLine(false);
        broadcastText.setMaxLines(1);
        broadcastText.setHorizontallyScrolling(false);
        broadcastText.setSelected(false);
        broadcastText.setBackgroundColor(Color.TRANSPARENT);
        if (broadcastText.getScrollX() != 0)
            broadcastText.scrollTo(0, 0);
        broadcastText.setTranslationX(0f);
        if (rolling) {
            int w = Math.max(slotW, (int) Math.ceil(textPx)
                    + broadcastText.getPaddingLeft()
                    + broadcastText.getPaddingRight());
            broadcastText.setLayoutParams(
                    new FrameLayout.LayoutParams(w,
                            FrameLayout.LayoutParams.MATCH_PARENT));
            broadcastText.setGravity(
                    Gravity.LEFT | Gravity.CENTER_VERTICAL);
            broadcastText.setEllipsize(null);
        } else {
            broadcastText.setLayoutParams(
                    new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT));
            broadcastText.setGravity(Gravity.CENTER);
            broadcastText.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
        }
    }
    private void startBroadcastMarquee(int maxPx) {
        if (broadcastText == null) return;
        // Clamp live tx even when already stepping: travel
        // may have shrunk under the current offset.
        updateBroadcastRollMax(maxPx);
        if (broadcastRollMaxPx <= 0) { stopBroadcastMarquee(); return; }
        if (broadcastManualRoll) return; // already stepping
        broadcastManualRoll = true;
        broadcastRollFrame = 0;
        broadcastText.setTranslationX(0f);
        handler.removeCallbacks(broadcastMarqueeStep);
        handler.postDelayed(broadcastMarqueeStep,
                BackgroundCpu.marqueeFrameMs(appForeground()));
    }
    private int broadcastIndex = 0;
    private String broadcastFocusKind = null;
    private List<Broadcast.Item> broadcastItems = new ArrayList<>();
    private long broadcastFetchCheckAt = 0;
    private String broadcastLogSig = null;
    private String broadcastShownSig = null;
    private OfflineDishDrawable offlineDish;
    private ValueAnimator offlineAnim;
    private final Runnable broadcastRotate = new Runnable() {
        @Override public void run() {
            broadcastRotating = false;
            if (destroyed || !screenOn || chargeOnly) return;
            if (frontCameraInUse
                    || !Broadcast.shouldShow(store, store.currentMode(),
                    lyricActive())) { hideBroadcast(); return; }
            broadcastItems = Broadcast.items(OverlayService.this, store);
            if (broadcastItems.isEmpty()) { hideBroadcast(); return; }
            broadcastIndex = (broadcastIndex + 1) % broadcastItems.size();
            showBroadcastItem(true);
            scheduleBroadcastRotate();
        }
    };
    private void scheduleBroadcastRotate() {
        // Battery: no rotate timer while screen off / hidden.
        if (broadcastRotating || destroyed || !screenOn
                || !broadcastAdded) return;
        broadcastRotating = true;
        Broadcast.Item cur = broadcastItems.isEmpty() ? null
                : broadcastItems.get(Math.min(broadcastIndex,
                        broadcastItems.size() - 1));
        long baseDelay = cur == null
                ? Broadcast.durationSec(store) * 1000L
                : Broadcast.displayMs(cur.kind, cur.text.length(),
                        Broadcast.durationSec(store));
        // v1.1.18/19: a rolling news headline rolls ONCE
        // and stays until its
        // full roll completes (entrance + holds + travel),
        // never cut at the default duration; the background
        // doubling/60s cap must not cut or stretch it either
        // (roll speed is the same fg/bg). Non-rolling news
        // and every other kind keep the duration above.
        long newsRoll = cur != null && "news".equals(cur.kind)
                && broadcastRolling
                ? Broadcast.newsRollMs(Math.max(broadcastRollMaxPx,
                        broadcastItemRollMaxPx),
                        getResources().getDisplayMetrics().density,
                        "None".equals(Broadcast.animation(store))
                                ? 0 : Broadcast.animationMs(store))
                : 0;
        handler.postDelayed(broadcastRotate, newsRoll > 0
                ? newsRoll
                // v1.10.15: rotation twice as slow in background.
                : BackgroundCpu.broadcastDelayMs(baseDelay,
                        appForeground()));
    }
    /** Master/content/mode/settings changed (Settings, QS tile,
     *  location): apply instantly, no waiting for a tick. */
    /** A section was just enabled/added (count days): jump
     *  straight to its first item instead of waiting for the
     *  rotation to come round through every headline. */
    static void broadcastFocus(String kind) {
        final OverlayService s = instance;
        if (s != null && !s.destroyed) s.broadcastFocusKind = kind;
        broadcastChanged();
    }
    static void broadcastChanged() {
        final OverlayService s = instance;
        if (s == null || s.destroyed) return;
        Runnable r = () -> {
            if (instance != s || s.destroyed) return;
            s.syncCameraWatch();
            s.broadcastFetchCheckAt = 0;
            s.handler.removeCallbacks(s.broadcastRotate);
            s.broadcastRotating = false;
            s.updateBroadcast();
            s.scheduleTick(0, false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else s.handler.post(r);
    }
    private void updateBroadcast() {
        long[] tok = DebugLog.profileStart();
        try { updateBroadcastInner(); }
        finally { DebugLog.profileEnd("broadcast", tok); }
    }
    private void updateBroadcastInner() {
        // Active from playback/fetch start, before first line:
        // banner yields immediately, not at window creation.
        boolean lyric = lyricActive();
        boolean show = !destroyed && screenOn && !chargeOnly
                && !frontCameraInUse
                && overlayWanted && Settings.canDrawOverlays(this)
                && Broadcast.shouldShow(store, store.currentMode(), lyric);
        if (!show) {
            String sig = "hidden screen=" + screenOn + " chargeOnly="
                    + chargeOnly + " frontCamera=" + frontCameraInUse
                    + " overlayWanted=" + overlayWanted
                    + " " + Broadcast.stateSummary(this, store,
                            store.currentMode(), lyric);
            if (!sig.equals(broadcastLogSig)) {
                broadcastLogSig = sig;
                DebugLog.log("BROADCAST", sig);
            }
            hideBroadcast();
            return;
        }
        // Fetch due sources off-main, throttled check; OFF never
        // reaches here (shouldShow false) so OFF = zero fetch.
        long now = SystemClock.elapsedRealtime();
        // Battery: check no oftener than the fastest due source
        // (conditions interval), capped 5 min, floor 60s.
        long checkMs = Broadcast.contentOn(store, "conditions")
                ? Math.max(60000L, Math.min(300000L,
                        Broadcast.refreshMin(store, "conditions")
                                * 60000L))
                : 300000L;
        if (now - broadcastFetchCheckAt > checkMs) {
            broadcastFetchCheckAt = now;
            final Context appCtx = getApplicationContext();
            final OverlayService self = this;
            Exec.network(() -> {
                Broadcast.refreshDue(appCtx, store, false);
                handler.post(() -> {
                    if (instance == self && !destroyed)
                        updateBroadcast();
                });
            });
        }
        broadcastItems = Broadcast.items(this, store);
        if (broadcastItems.isEmpty()) {
            DebugLog.log("BROADCAST", "items EMPTY despite enabled: "
                    + Broadcast.stateSummary(this, store,
                            store.currentMode(), lyric));
            hideBroadcast(); return;
        }
        boolean focused = false;
        if (broadcastFocusKind != null) {
            int fi = Broadcast.firstIndexOfKind(broadcastItems,
                    broadcastFocusKind);
            broadcastFocusKind = null;
            if (fi >= 0) { broadcastIndex = fi; focused = true; }
        }
        if (broadcastIndex >= broadcastItems.size()) broadcastIndex = 0;
        StringBuilder kinds = new StringBuilder();
        for (Broadcast.Item it : broadcastItems) {
            if (kinds.length() > 0) kinds.append(',');
            kinds.append(it.kind);
        }
        // Log on shape/state change only, not every rotation.
        String sig = "show items=" + broadcastItems.size()
                + " kinds=" + kinds + " "
                + Broadcast.stateSummary(this, store,
                        store.currentMode(), lyric);
        if (!sig.equals(broadcastLogSig)) {
            broadcastLogSig = sig;
            DebugLog.log("BROADCAST", sig);
        }
        showBroadcastItem(focused);
        scheduleBroadcastRotate();
    }
    /** Fixed broadcast slot: same width family as the lyric
     *  centre slot (so lyric/broadcast hand over in one place),
     *  capped on screen; height is one mode text line. */
    private int broadcastSlotWidthPx() {
        // Owner-selectable fixed width (Settings > Broadcast
        // Feed); never grows per item, neighbours stay still.
        int preferred = Theme.dp(this, Broadcast.slotWidthDp(store));
        return Broadcast.slotWidthPx(screenWidthPx(), preferred);
    }
    private int broadcastSlotHeightPx(Store.Mode m) {
        // Owner numeric banner height (dp stepper, v1.10.5);
        // fixed per setting, never per item.
        return Theme.dp(this, Broadcast.slotHeightDp(store));
    }
    /** Only http/https with a real host may be opened from an
     *  RSS link (Phase 2 fix). Pure, testable. Returns the
     *  trimmed link or null. */
    static String safeWebUri(String link) {
        if (link == null) return null;
        String s = link.trim();
        try {
            java.net.URI u = new java.net.URI(s);
            String scheme = u.getScheme();
            if (!"https".equalsIgnoreCase(scheme)
                    && !"http".equalsIgnoreCase(scheme)) return null;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return null;
            return s;
        } catch (Exception e) { return null; }
    }
    private void showBroadcastItem(boolean animate) {
        if (broadcastItems.isEmpty()) return;
        Broadcast.Item item = broadcastItems.get(
                Math.min(broadcastIndex, broadcastItems.size() - 1));
        broadcastCurrentKind = item.kind;
        Store.Mode m = store.currentMode();
        if (broadcastText == null) {
            broadcastText = new OutlineTextView(this, true);
            // Option B: NEVER setSingleLine(true) here -- it
            // enables horizontallyScrolling and Android builds
            // a VERY_WIDE (1048576px) layout centred at
            // scrollX~523944 (proven invisible banner).
            broadcastText.setSingleLine(false);
            broadcastText.setMaxLines(1);
            broadcastText.setHorizontallyScrolling(false);
            broadcastText.setSelected(false);
            broadcastText.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            broadcastText.setGravity(Gravity.CENTER);
            broadcastText.setBackgroundColor(Color.TRANSPARENT);
            broadcastText.setCameraDistance(6000f
                    * getResources().getDisplayMetrics().density);
            broadcastContainer = new FrameLayout(this);
            broadcastContainer.setClipChildren(true);
            broadcastContainer.setClipToPadding(true);
            broadcastContainer.setBackgroundColor(Color.TRANSPARENT);
            broadcastContainer.addView(broadcastText,
                    new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT));
            broadcastContainer.setOnClickListener(v -> {
                Broadcast.Item cur = broadcastItems.isEmpty() ? null
                        : broadcastItems.get(Math.min(broadcastIndex,
                                broadcastItems.size() - 1));
                try {
                    String safe = cur == null ? null
                            : safeWebUri(cur.link);
                    if (cur != null && !cur.link.isEmpty()
                            && safe == null) {
                        DebugCounters.bcBlockedNonHttpLinks
                                .incrementAndGet();
                        DebugLog.log("BROADCAST",
                                "ignored non-http(s) news link");
                    }
                    if (safe != null) {
                        Intent i = new Intent(Intent.ACTION_VIEW,
                                Uri.parse(safe));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } else {
                        Intent i = new Intent(this, MainActivity.class);
                        i.putExtra("open_broadcast", true);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    }
                } catch (Exception e) {
                    DebugLog.error("broadcast tap", e);
                }
            });
            broadcastContainer.setContentDescription("Broadcast Feed");
        }
        // Centre-group style, restyled only when it actually
        // changed (per-tick restyle would flash the status bar).
        // Banner own colour/shadow/outline (v1.1.18); unset
        // keys fall back to mode style / label colour.
        int bcColor = Broadcast.textColor(store,
                LabelColors.resolve(this, store, "broadcast"));
        String sig = m.id + "|" + m.textSize + "|" + m.letterSpacing
                + "|" + m.font + "|" + Broadcast.outlineOn(store, m)
                + "|" + Broadcast.outlineStrength(store, m)
                + "|" + Broadcast.shadowOn(store, m) + "|"
                + Broadcast.shadowStrength(store, m)
                + "|" + bcColor;
        if (!sig.equals(broadcastStyleSig)) {
            broadcastStyleSig = sig;
            broadcastText.setAlpha(1f);
            broadcastText.setTextSize(m.textSize);
            broadcastText.setLetterSpacing(m.letterSpacing);
            broadcastText.setTypeface(fontFor(m.font));
            broadcastText.setFx(Broadcast.outlineOn(store, m),
                    Broadcast.outlineStrength(store, m),
                    Broadcast.shadowOn(store, m),
                    Broadcast.shadowStrength(store, m));
            broadcastText.setTextColor(bcColor);
            // Warm color-emoji glyphs now, not on the first
            // headline change (?? flash, owner v1.10.8).
            broadcastText.warmGlyphs(Broadcast.EMOJI_WARM);
        }
        // Measure BEFORE setText so configure (gravity/
        // ellipsize/layout width) always precedes the text.
        int slotW0 = broadcastSlotWidthPx();
        float textPx = "offline".equals(item.kind)
                ? Theme.dp(this, Broadcast.offlineIconDp(store))
                : broadcastText.getPaint().measureText(item.text);
        // MANUAL bounded translationX roll fg AND bg
        // (33ms fg / 66ms bg) inside the clipping container.
        boolean rolling = Broadcast.needsRolling(textPx, slotW0);
        String shownSig = item.kind + "|" + item.text + "|"
                + ("offline".equals(item.kind)
                        ? Broadcast.offlineIconDp(store) : 0);
        boolean itemChanged = !shownSig.equals(broadcastShownSig);
        boolean stateChanged = rolling != broadcastRolling
                || rolling != broadcastManualRoll
                || !item.text.equals(broadcastRollingText);
        // Configure only on real item/state flip: during an
        // entrance animation manualRoll is false, and
        // reconfiguring every tick would reset the
        // animator's translationX mid-flight.
        boolean configureNeeded = itemChanged
                || rolling != broadcastRolling
                || !item.text.equals(broadcastRollingText);
        if (configureNeeded) {
            broadcastRolling = rolling;
            broadcastRollingText = item.text;
            broadcastRollFrame = 0;
            configureBroadcastText(rolling, slotW0, textPx);
            // Travel follows the new item immediately (0
            // when not rolling), so diagnostics and the
            // post-entrance restart never see a stale value
            // from the previous item. configure already
            // reset tx to 0, so this cannot clamp wrongly.
            updateBroadcastRollMax(rolling
                    ? (int) Math.ceil(textPx) - slotW0
                        + broadcastText.getPaddingLeft()
                        + broadcastText.getPaddingRight()
                    : 0);
        }
        if (itemChanged) {
            broadcastShownSig = shownSig;
            if ("offline".equals(item.kind)) {
                // Owner v1.10.14: ONLY the animated dish icon,
                // no text. Size from the Offline icon size
                // stepper (dp); waves animate in turn.
                int px = Theme.dp(this, Broadcast.offlineIconDp(store));
                if (offlineDish == null)
                    offlineDish = new OfflineDishDrawable();
                offlineDish.setBounds(0, 0, px, px);
                SpannableStringBuilder sb =
                        new SpannableStringBuilder("\uFFFC");
                sb.setSpan(new ImageSpan(offlineDish,
                        ImageSpan.ALIGN_CENTER), 0, 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                broadcastText.setText(sb);
                startOfflineAnim();
            } else {
                stopOfflineAnim();
                broadcastText.setText(item.text);
            }
            DebugLog.overlay("broadcast", "text", item.kind);
        }
        if (itemChanged || stateChanged) {
            if (rolling) {
                // Entrance animation owns the view first;
                // its end listener starts the manual roll.
                if (broadcastAnim == null)
                startBroadcastMarquee((int) Math.ceil(textPx)
                        - slotW0
                        + broadcastText.getPaddingLeft()
                        + broadcastText.getPaddingRight());
            } else {
                stopBroadcastMarquee();
            }
        } else if (rolling) {
            // Slot/text size may have changed without a state
            // flip; keep travel + bounded width current.
            // updateBroadcastRollMax clamps a live tx that
            // the shrink left beyond the new travel, so the
            // residue self-heal below cannot discard it.
            updateBroadcastRollMax(
                    (int) Math.ceil(textPx) - slotW0
                    + broadcastText.getPaddingLeft()
                    + broadcastText.getPaddingRight());
            int w = Math.max(slotW0, (int) Math.ceil(textPx)
                    + broadcastText.getPaddingLeft()
                    + broadcastText.getPaddingRight());
            android.view.ViewGroup.LayoutParams lp =
                    broadcastText.getLayoutParams();
            if (lp != null && lp.width != w) {
                lp.width = w;
                broadcastText.setLayoutParams(lp);
            }
        }
        // Self-heal a stuck transition residue (alpha/transform
        // left at entrance state would make added window invisible).
        // Animation=None must also cancel a still-running entrance
        // animator: resetting without cancelling lets its next
        // frame re-apply rotationX/alpha after the reset, and the
        // old self-heal skipped entirely while broadcastAnim!=null.
        boolean animNone = "None".equals(Broadcast.animation(store));
        if (!animate && (broadcastAnim == null || animNone)) {
            if (animNone && broadcastAnim != null) {
                broadcastAnim.cancel(); broadcastAnim = null;
            }
            // scrollX must ALWAYS be 0 (Option B); any
            // non-zero means VERY_WIDE crept back.
            if (broadcastText.getScrollX() != 0) {
                DebugLog.log("BROADCAST",
                        "scroll heal" + broadcastDiag());
                broadcastText.setSelected(false);
                broadcastText.setSingleLine(false);
                broadcastText.setMaxLines(1);
                broadcastText.setHorizontallyScrolling(false);
                broadcastText.setEllipsize(broadcastRolling ? null
                        : android.text.TextUtils.TruncateAt.END);
                broadcastRollFrame = 0;
                broadcastText.scrollTo(0, 0);
                broadcastText.setTranslationX(0f);
                broadcastText.invalidate();
            }
            // Manual-roll translationX in
            // [-broadcastRollMaxPx, 0] is healthy, not
            // residue; anything else is stuck entrance state.
            float txNow = broadcastText.getTranslationX();
            boolean txResidue = broadcastManualRoll
                    ? (txNow < -broadcastRollMaxPx || txNow > 0f)
                    : txNow != 0f;
            boolean residue = broadcastText.getAlpha() < 1f
                    || broadcastText.getScaleX() != 1f
                    || broadcastText.getScaleY() != 1f
                    || broadcastText.getRotation() != 0f
                    || broadcastText.getRotationX() != 0f
                    || broadcastText.getRotationY() != 0f
                    || txResidue
                    || broadcastText.getTranslationY() != 0f
                    || broadcastText.getVisibility() != View.VISIBLE;
            if (residue) {
                DebugLog.log("BROADCAST",
                        "discard stuck banner view alpha="
                        + broadcastText.getAlpha()
                        + " scaleX=" + broadcastText.getScaleX()
                        + " rot=" + broadcastText.getRotation()
                        + " rotX=" + broadcastText.getRotationX()
                        + " rotY=" + broadcastText.getRotationY()
                        // tx= comes from broadcastDiag() below;
                        // do not log it twice (v1.1.8 log).
                        + " ty=" + broadcastText.getTranslationY()
                        + " vis=" + broadcastText.getVisibility()
                        + " layer=" + broadcastText.getLayerType()
                        + " color=#" + Integer.toHexString(
                            broadcastText.getCurrentTextColor())
                        + broadcastDiag());
                discardBroadcastView();
                showBroadcastItem(false);
                return;
            }
        }
        // Centre-group position (drag/burn-in aware, like the
        // centre labels); fixed slot, applied only on change.
        int screenW = screenWidthPx();
        int slotW = broadcastSlotWidthPx();
        int slotH = broadcastSlotHeightPx(m);
        int shift = store.getBool("burn_in", false)
                ? (int) ((System.currentTimeMillis() / 180000) % 2) : 0;
        int cx = dragCenterX != null ? dragCenterX
                : (m.centerX > 0 ? m.centerX + shift : 0);
        // Owner banner position offsets (dp steppers, v1.10.7),
        // applied instantly via broadcastChanged().
        int baseCx = cx > 0 ? cx : screenW / 2;
        int x = Store.centerLeftEdge(
                baseCx + Theme.dp(this, Broadcast.posXDp(store)),
                slotW, screenW);
        int y = Math.max(0, (dragCenterY != null ? dragCenterY
                : m.centerY) + Theme.dp(this, Broadcast.posYDp(store)));
        float alpha = TrafficAnimation.opacityAlpha(m.opacity);
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!m.draggable)
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (!broadcastAdded) {
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    slotW, slotH,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags, PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.x = x; p.y = y; p.alpha = alpha;
            applyCutoutMode(p);
            try {
                wm.addView(broadcastContainer, p);
                broadcastAdded = true;
                bcAppliedX = x; bcAppliedY = y;
                bcAppliedW = slotW; bcAppliedH = slotH;
                bcAppliedAlpha = alpha; bcAppliedFlags = flags;
                DebugLog.overlay("broadcast", "add",
                        "x=" + x + " y=" + y + " w=" + slotW
                        + " h=" + slotH + " winAlpha=" + alpha
                        + " viewAlpha=" + broadcastText.getAlpha()
                        + " rotX=" + broadcastText.getRotationX()
                        + " vis=" + broadcastText.getVisibility()
                        + " textLen="
                        + broadcastText.getText().length()
                        + " color=#" + Integer.toHexString(
                            broadcastText.getCurrentTextColor())
                        + " textSizePx=" + broadcastText.getTextSize()
                        + " gravity=" + broadcastText.getGravity()
                        + " layer=" + broadcastText.getLayerType()
                        + broadcastDiag());
            } catch (Exception e) {
                DebugLog.error("broadcast addView", e);
                return;
            }
        } else if (bcAppliedX != x || bcAppliedY != y
                || bcAppliedW != slotW || bcAppliedH != slotH
                || bcAppliedAlpha != alpha || bcAppliedFlags != flags) {
            WindowManager.LayoutParams p = (WindowManager.LayoutParams)
                    broadcastContainer.getLayoutParams();
            p.width = slotW; p.height = slotH;
            p.x = x; p.y = y; p.alpha = alpha; p.flags = flags;
            try {
                wm.updateViewLayout(broadcastContainer, p);
                bcAppliedX = x; bcAppliedY = y;
                bcAppliedW = slotW; bcAppliedH = slotH;
                bcAppliedAlpha = alpha; bcAppliedFlags = flags;
            } catch (Exception e) {
                DebugLog.error("broadcast updateViewLayout", e);
                return;
            }
        } // else pixel-still: do not touch the window
        broadcastContainer.setVisibility(View.VISIBLE);
        broadcastText.setVisibility(View.VISIBLE);
        if (animate) animateBroadcastIn();
    }
    /** Settings Preview: play the chosen transition on the real
     *  centre item now. False when it is not currently shown. */
    static boolean previewBroadcastAnimation() {
        OverlayService s = instance;
        if (s == null || s.destroyed || !s.broadcastAdded
                || s.broadcastText == null
                || s.broadcastContainer == null) return false;
        s.animateBroadcastIn();
        return true;
    }
    private void animateBroadcastIn() {
        if (broadcastText == null) return;
        // v1.10.25: broadcast transition plays in background
        // too (screen on + non-None); label animations remain
        // gated by the background CPU policy elsewhere.
        if (!BackgroundCpu.broadcastAnimationAllowed(screenOn,
                Broadcast.animation(store))) {
            // Cancel first: a running entrance animator would
            // otherwise re-apply its transform after this reset
            // and leave the banner rotated/faded invisible.
            if (broadcastAnim != null) {
                broadcastAnim.cancel(); broadcastAnim = null;
            }
            AnimFx.reset(broadcastText);
            // Animation None: item starts unscrolled even
            // when the manual background roll will run.
            broadcastRollFrame = 0;
            broadcastText.scrollTo(0, 0);
            broadcastText.setTranslationX(0f);
            broadcastText.setVisibility(View.VISIBLE);
            broadcastText.invalidate();
            broadcastText.setSelected(false); // manual roll only
            if (broadcastRolling && !broadcastManualRoll)
                startBroadcastMarquee(broadcastRollMaxPx);
            DebugLog.log("BROADCAST",
                    "animation off screenOn=" + screenOn
                    + " setting=" + Broadcast.animation(store)
                    + " viewAlpha=" + broadcastText.getAlpha()
                    + " rotX=" + broadcastText.getRotationX()
                    + broadcastDiag());
            return;
        }
        // Offline dish waves are the animation; a transition
        // transform would fight the span redraw.
        if (broadcastShownSig != null
                && broadcastShownSig.startsWith("offline|")) {
            if (broadcastAnim != null) {
                broadcastAnim.cancel(); broadcastAnim = null;
                AnimFx.reset(broadcastText);
            }
            return;
        }
        String type = Broadcast.resolveAnimation(
                Broadcast.animation(store),
                new java.util.Random().nextInt());
        if (broadcastAnim != null) {
            broadcastAnim.cancel(); broadcastAnim = null;
        }
        AnimFx.reset(broadcastText);
        broadcastText.setSelected(false); // manual roll only
        // Capture travel BEFORE stop: stopBroadcastMarquee
        // resets broadcastRollMaxPx to 0 (no stale travel),
        // and the roll restarts with this value after the
        // entrance. A live slot change during the entrance
        // refreshes it via showBroadcastItem.
        final int rollTravelPx = broadcastRollMaxPx;
        stopBroadcastMarquee(); // roll after entrance
        int duration = Broadcast.animationDurationMs(type,
                broadcastText.getText().length(),
                Broadcast.animationMs(store));
        DebugLog.log("BROADCAST", "animation " + type
                + " duration=" + duration);
        if (duration <= 0) { // None
            if (broadcastRolling)
                startBroadcastMarquee(rollTravelPx);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        // Hardware layer only where it helps (blur); forcing it
        // for every effect froze some transforms on RedMagicOS.
        broadcastText.setLayerType("Blur".equals(type)
                ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE,
                null);
        AnimFx.applyBroadcast(broadcastText, type, 0f, density);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        broadcastAnim = a;
        a.setDuration(duration);
        a.setInterpolator(AnimFx.broadcastInterpolator(type));
        a.addUpdateListener(v -> AnimFx.applyBroadcast(broadcastText,
                type, TrafficAnimation.clampFraction(
                        (Float) v.getAnimatedValue()), density));
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator anim) {
                if (broadcastAnim == anim) broadcastAnim = null;
                if (broadcastText != null) {
                    AnimFx.reset(broadcastText);
                    broadcastText.setLayerType(
                            View.LAYER_TYPE_NONE, null);
                    broadcastText.setSelected(false);
                    if (broadcastRolling)
                        startBroadcastMarquee(
                                broadcastRollMaxPx > 0
                                        ? broadcastRollMaxPx
                                        : rollTravelPx);
                }
            }
            @Override public void onAnimationCancel(Animator anim) {
                if (broadcastAnim == anim) broadcastAnim = null;
                if (broadcastText != null) {
                    AnimFx.reset(broadcastText);
                    broadcastText.setLayerType(
                            View.LAYER_TYPE_NONE, null);
                    broadcastText.setSelected(false);
                    if (broadcastRolling && broadcastAdded)
                        startBroadcastMarquee(
                                broadcastRollMaxPx > 0
                                        ? broadcastRollMaxPx
                                        : rollTravelPx);
                }
            }
        });
        a.start();
    }
    /** Remove and forget the banner view entirely: next show
     *  creates a fresh OutlineTextView, so no stuck layer /
     *  render-effect / transform / colour state can survive
     *  a master off/on or a residue self-heal. */
    private void discardBroadcastView() {
        stopBroadcastMarquee();
        if (broadcastAnim != null) {
            broadcastAnim.cancel(); broadcastAnim = null;
        }
        if (broadcastAdded && broadcastContainer != null) {
            try { wm.removeView(broadcastContainer); }
            catch (Exception ignored) {}
        }
        broadcastAdded = false;
        broadcastText = null;
        broadcastContainer = null;
        broadcastStyleSig = null;
        broadcastShownSig = null;
        broadcastRolling = false;
        broadcastRollingText = null;
        bcAppliedX = Integer.MIN_VALUE;
    }
    private void hideBroadcast() {
        stopBroadcastMarquee();
        stopOfflineAnim();
        broadcastShownSig = null;
        handler.removeCallbacks(broadcastRotate);
        broadcastRotating = false;
        broadcastRolling = false; broadcastRollingText = null;
        if (broadcastText != null) {
            broadcastText.setSelected(false); // manual roll only
            broadcastText.setSingleLine(false);
            broadcastText.setMaxLines(1);
            broadcastText.setHorizontallyScrolling(false);
            broadcastText.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            broadcastText.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (broadcastAnim != null) {
            broadcastAnim.cancel(); broadcastAnim = null;
        }
        // Explicit reset: cancel listeners do not fire for an
        // animator that never started, and the same view is
        // re-added on master ON -- it must come back settled.
        if (broadcastText != null) {
            AnimFx.reset(broadcastText);
            broadcastText.scrollTo(0, 0);
            broadcastText.setTranslationX(0f);
        }
        if (broadcastAdded && broadcastContainer != null) {
            try { wm.removeView(broadcastContainer); }
            catch (Exception ignored) {}
            broadcastAdded = false;
            bcAppliedX = Integer.MIN_VALUE;
        }
        // Fresh view on next show (see discardBroadcastView).
        broadcastText = null;
        broadcastContainer = null;
        broadcastStyleSig = null;
    }
    private void removeWindow(LabelWindow w) {
        if (w.anim != null) { w.anim.cancel(); w.anim = null; w.animType = null; }
        if (w.valueAnim != null) { w.valueAnim.cancel(); w.valueAnim = null; w.valueAnimType = null; }
        if (w.hold != null) { handler.removeCallbacks(w.hold); w.hold = null; }
        if (w.autoRun != null) { handler.removeCallbacks(w.autoRun); w.autoRun = null; }
        w.autoSig = null;
        if (w.added) {
            if (wm != null) {
                try { wm.removeView(w.root); } catch (Exception e) {
                    DebugLog.error("removeView " + w.id, e);
                }
            }
            w.added = false;
            DebugLog.overlay(w.id, "remove", w.exiting ? "animated out" : "");
        }
        windows.remove(w.id);
        windowOrder.remove(w.id);
    }
    private WindowManager.LayoutParams windowParams(Store.Mode m) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                0, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, // minSdk 26
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        applyCutoutMode(p);
        p.alpha = TrafficAnimation.opacityAlpha(m.opacity); // once, window only
        if (!m.draggable) p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        return p;
    }
    /** Full edge-to-edge positioning into the display cutout area. */
    static void applyCutoutMode(WindowManager.LayoutParams p) {
        if (Build.VERSION.SDK_INT >= 30)
            p.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        else if (Build.VERSION.SDK_INT >= 28)
            p.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    }
    /** Current window width (rotation-safe), DisplayMetrics fallback. */
    int screenWidthPx() {
        try {
            if (Build.VERSION.SDK_INT >= 30 && wm != null)
                return wm.getCurrentWindowMetrics().getBounds().width();
        } catch (Throwable ignored) {}
        return getResources().getDisplayMetrics().widthPixels;
    }
    private LabelWindow makeWindow(String id, String text, Store.Mode m) {
        return makeWindow(id, text, m, m.groupOf(id));
    }
    private LabelWindow makeWindow(String id, String text, Store.Mode m, boolean left) {
        return makeWindow(id, text, m, left ? Store.Mode.GROUP_LEFT
                : Store.Mode.GROUP_RIGHT);
    }
    private LabelWindow makeWindow(String id, String text, Store.Mode m, int group) {
        LabelWindow w = new LabelWindow();
        w.id = id; w.lastText = text; w.group = group;
        w.left = group == Store.Mode.GROUP_LEFT;
        w.root = new LinearLayout(this);
        w.root.setOrientation("lyrics".equals(id)
                ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        // Right-aligned inside its fixed slot: narrower values keep the
        // same right edge and never move neighbouring labels.
        w.root.setGravity(Gravity.CENTER_VERTICAL
                | (group == Store.Mode.GROUP_LEFT ? Gravity.START
                   : group == Store.Mode.GROUP_CENTER ? Gravity.CENTER_HORIZONTAL
                   : Gravity.END));
        w.root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        w.root.setTextDirection(View.TEXT_DIRECTION_LTR);
        w.root.setBackgroundColor(Color.TRANSPARENT);
        w.root.setPadding(0, 0, 0, 0); // exact gap: no hidden padding
        w.root.setClipChildren(true);
        w.root.setClipToPadding(false);
        w.tv = new OutlineTextView(this, true);
        if ("lyrics".equals(id)) {
            w.tv.setSingleLine(false); w.tv.setMaxLines(1);
            w.tv.setHorizontallyScrolling(false);
            w.tv2 = new OutlineTextView(this, true);
            w.tv2.setSingleLine(false); w.tv2.setMaxLines(1);
            w.tv2.setHorizontallyScrolling(false);
            w.tv2.setGravity(Gravity.CENTER);
            w.tv2.setVisibility(View.GONE);
        } else w.tv.setSingleLine(true);
        w.tv.setText("lyrics".equals(id)
                ? Lyrics.currentRich(this, store) : text);
        w.tv.setCameraDistance(6000f * getResources().getDisplayMetrics().density);
        w.root.addView(w.tv, new LinearLayout.LayoutParams(
                "lyrics".equals(id) ? lyricsFixedWidthPx()
                        : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        if (w.tv2 != null) w.root.addView(w.tv2,
                new LinearLayout.LayoutParams(lyricsFixedWidthPx(),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        if ("lyrics".equals(id)) w.root.setClipChildren(false);
        styleWindow(w, m);
        w.params = windowParams(m);
        attachGroupDrag(w);
        windows.put(id, w);
        return w;
    }
    /** Fixed lyric slot width: the max-width setting, never the
     *  current line length (v1.7.8 stable position). */
    int lyricsFixedWidthPx() {
        int maxDp = Math.max(60, Math.min(600,
                store.getInt("lyrics_max_width_dp", 220)));
        return LyricAnimations.fixedSlotWidthPx(
                Theme.dp(this, maxDp), screenWidthPx());
    }
    /** Fixed lyric slot height: one line, or two with the translation
     *  second line, so height never changes per line either. */
    int lyricsFixedHeightPx(Store.Mode m) {
        float sizeSp = m.textSize * Math.max(50, Math.min(200,
                store.getInt("lyrics_text_size_pct", 100))) / 100f;
        float px = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp,
                getResources().getDisplayMetrics());
        int lines = store.getBool("lyrics_translation", false)
                && store.getBool("lyrics_trans_second_line", true)
                ? 2 : 1; // chunking: marquee never hides translation
        int pad = Math.round(4 * getResources()
                .getDisplayMetrics().density);
        int gapPx = lines == 2 ? Theme.dp(this, TextFx.lyricRowGapDp(
                store.getInt("lyrics_row_gap_dp", 0))) : 0;
        return Math.round(px * 1.35f * lines) + pad + gapPx;
    }
    /** Apply the selected lyric animation transform inside the
     *  fixed slot (span effects are in Lyrics.currentRich). */
    private void applyLyricAnim(LabelWindow w) {
        applyLyricAnim(w, Lyrics.animState(this, store));
    }
    private void applyLyricAnim(LabelWindow w, Lyrics.AnimState st) {
        AnimFx.applyLyric(w.tv, st.type, st.progress, st.syllable,
                getResources().getDisplayMetrics().density);
    }
    /** Row2 translation: visible only with real translation text. */
    private void applyLyricRows(LabelWindow w, Lyrics.Frame f) {
        if (w.tv2 == null) return;
        if (!android.text.TextUtils.equals(f.trans, w.tv2.getText()))
            w.tv2.setText(f.trans);
        boolean show = LyricChunking.translationRowVisible(
                store.getBool("lyrics_translation", false)
                && store.getBool("lyrics_trans_second_line", true), f.trans);
        w.tv2.setVisibility(show ? View.VISIBLE : View.GONE);
        w.tv.setTextColor(store.lyricsMainColor());
        w.tv2.setTextColor(store.lyricsTransColor());
    }
    private void styleWindow(LabelWindow w, Store.Mode m) {
        // Opacity lives ONLY in window alpha; view alphas stay 1 so
        // 100% is full bright and nothing double-dims (v1.6.3).
        w.root.setAlpha(1f); w.tv.setAlpha(1f);
        float sizeSp = m.textSize;
        if ("lyrics".equals(w.id))
            sizeSp = m.textSize * Math.max(50, Math.min(200,
                    store.getInt("lyrics_text_size_pct", 100))) / 100f;
        w.tv.setTextSize(sizeSp);
        w.tv.setLetterSpacing(m.letterSpacing);
        w.tv.setTypeface(fontFor(m.font));
        if ("lyrics".equals(w.id)) {
            String weight = store.getStr("lyrics_line_weight",
                    "Theme default");
            if ("Bold".equals(weight))
                w.tv.setTypeface(w.tv.getTypeface(), Typeface.BOLD);
            else if ("Normal".equals(weight))
                w.tv.setTypeface(w.tv.getTypeface(), Typeface.NORMAL);
            w.tv.setSingleLine(false);
            w.tv.setMaxLines(1);
            w.tv.setGravity(Gravity.CENTER);
        }
        w.tv.setFx(m.outlineOn, m.outlineStrength, m.shadowOn, m.shadowStrength);
        w.tv.setTextColor(LabelColors.resolve(this, store, w.id));
        w.root.setGravity(Gravity.CENTER_VERTICAL
                | (w.group == Store.Mode.GROUP_LEFT ? Gravity.START
                   : w.group == Store.Mode.GROUP_CENTER
                     ? Gravity.CENTER_HORIZONTAL : Gravity.END));
        // Lyrics: two dedicated single-line rows (main + translation),
        // timed chunks instead of wrap/marquee hiding translation.
        if ("lyrics".equals(w.id)) {
            // ONE combined shadow+backdrop control for BOTH rows
            // (lyric + translation), independent of mode label fx.
            boolean lyrFx = store.lyricsShadowBackdrop();
            int lyrShadowStrength = TextFx.shadowAmount(
                    store.getInt("lyrics_shadow_amount_pct", 85));
            boolean lyrShadow = lyrFx && lyrShadowStrength > 0;
            w.tv.setFx(m.outlineOn, m.outlineStrength,
                    lyrShadow, lyrShadowStrength);
            if (lyrFx) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(Theme.dp(this, 10));
                bg.setColor(Color.argb(TextFx.backdropAlpha(
                        store.getInt("lyrics_backdrop_alpha_pct", 45)),
                        0, 0, 0));
                w.root.setBackground(bg);
            } else w.root.setBackgroundColor(Color.TRANSPARENT);
            int fixedW = lyricsFixedWidthPx();
            w.tv.setMaxWidth(fixedW);
            w.tv.setMinWidth(fixedW);
            w.tv.setWidth(fixedW);
            w.tv.setSingleLine(false); w.tv.setMaxLines(1);
            w.tv.setHorizontallyScrolling(false);
            w.tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            w.tv.setSelected(false);
            w.tv.setTextColor(store.lyricsMainColor());
            w.tv.setLayoutParams(new LinearLayout.LayoutParams(fixedW,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (w.tv2 != null) {
                float scale = Math.max(40, Math.min(150,
                        store.getInt("lyrics_trans_size_pct", 80))) / 100f;
                w.tv2.setTextSize(sizeSp * scale);
                w.tv2.setLetterSpacing(m.letterSpacing);
                w.tv2.setTypeface(w.tv.getTypeface());
                w.tv2.setFx(m.outlineOn, m.outlineStrength,
                        lyrShadow, lyrShadowStrength);
                w.tv2.setTextColor(store.lyricsTransColor());
                w.tv2.setMaxWidth(fixedW); w.tv2.setMinWidth(fixedW);
                w.tv2.setWidth(fixedW);
                w.tv2.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams transLp =
                        new LinearLayout.LayoutParams(fixedW,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                transLp.topMargin = Theme.dp(this, TextFx.lyricRowGapDp(
                        store.getInt("lyrics_row_gap_dp", 0)));
                w.tv2.setLayoutParams(transLp);
                boolean showTrans = LyricChunking.translationRowVisible(
                        store.getBool("lyrics_translation", false)
                        && store.getBool("lyrics_trans_second_line", true),
                        w.tv2.getText() == null ? ""
                                : w.tv2.getText().toString());
                w.tv2.setVisibility(showTrans ? View.VISIBLE : View.GONE);
            }
        } else {
            w.tv.setMaxWidth(Integer.MAX_VALUE);
            w.tv.setEllipsize(null);
        }
    }
    /** Exact gap px: one measured space + spacing extra px (0 = 1 space). */
    private final Paint gapPaint = new Paint();
    private int gapPx(Store.Mode m) {
        Paint paint = gapPaint; // reused: layout runs per animation frame
        float px = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, m.textSize,
                getResources().getDisplayMetrics());
        paint.setTextSize(px);
        paint.setTypeface(fontFor(m.font));
        int space = Math.round(paint.measureText(" ")
                + m.letterSpacing * px);
        return LabelAnimations.exactGap(space, m.spacing);
    }
    private int naturalWidth(LabelWindow w) {
        if ("lyrics".equals(w.id)) return lyricsFixedWidthPx();
        w.root.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return w.root.getMeasuredWidth();
    }
    private void resetSlotExact(LabelWindow w) {
        w.slot.reset(naturalWidth(w)); w.slotW = w.slot.slotW;
    }
    private void updateSlot(LabelWindow w, long nowMs) {
        if ("lyrics".equals(w.id)) {
            w.slotW = lyricsFixedWidthPx(); return;
        }
        int before = w.slotW;
        w.slotW = w.slot.update(w.slot.naturalW, nowMs);
        if (w.slotW < before)
            DebugCounters.slotShrinks.incrementAndGet();
        if (w.slotW != before)
            DebugLog.log("OVERLAY", "slot shrink " + w.id + " "
                    + before + "->" + w.slotW + " (stable 10s)");
    }
    private void refreshSeparators() { /* exact gap is coordinator math now */ }
    /** Coordinator: separate windows, exact slots/gap. Left group left
     *  edge fixed (grows right); Right group right edge fixed (grows
     *  left). Lyrics is independent: fixed slot width/height anchored
     *  to its group edge, excluded from group totals, so its window
     *  x/y/w/h never changes per line/animation and neighbours never
     *  move it. updateViewLayout ONLY for changed geometry. */
    // Preallocated layout scratch (Phase 5): layoutWindows runs
    // per animation frame; no Lists/boxing per call. Main thread
    // only (all layout callers are), so sharing is safe.
    private LabelWindow[] layoutGroup = new LabelWindow[16];
    private int[] layoutSlots = new int[16];
    private float[] layoutFractions = new float[16];
    private int[] layoutXs = new int[16];
    private void ensureLayoutScratch(int n) {
        if (layoutGroup.length >= n) return;
        int cap = Math.max(n, layoutGroup.length * 2);
        layoutGroup = new LabelWindow[cap];
        layoutSlots = new int[cap];
        layoutFractions = new float[cap];
        layoutXs = new int[cap];
    }
    private void layoutWindows() {
        long[] layTok = DebugLog.profileStart();
        try { layoutWindowsInner(); }
        finally { DebugLog.profileEnd("layoutWindows", layTok); }
    }
    private void layoutWindowsInner() {
        if (windows.isEmpty()) return;
        Store.Mode m = store.currentMode();
        int shift = store.getBool("burn_in", false)
                ? (int) ((System.currentTimeMillis() / 180000) % 2) : 0;
        int screenW = screenWidthPx();
        int gap = gapPx(m);
        float alpha = TrafficAnimation.opacityAlpha(m.opacity);
        // Lyrics fixed slot first (independent of every group).
        LabelWindow lyr = windows.get("lyrics");
        if (lyr != null) {
            lyr.slotW = lyricsFixedWidthPx();
            int anchor, y;
            if (lyr.group == Store.Mode.GROUP_LEFT) {
                anchor = (dragLeftX != null ? dragLeftX : m.leftX + shift);
                y = Math.max(0, dragLeftY != null ? dragLeftY : m.leftY);
            } else if (lyr.group == Store.Mode.GROUP_RIGHT) {
                anchor = (dragRight != null ? dragRight : m.x + shift);
                y = Math.max(0, dragY != null ? dragY : m.y);
            } else {
                anchor = dragCenterX != null ? dragCenterX
                        : (m.centerX > 0 ? m.centerX + shift : 0);
                y = Math.max(0, dragCenterY != null ? dragCenterY
                        : m.centerY);
            }
            int x = LyricAnimations.fixedSlotLeft(lyr.group, anchor,
                    lyr.slotW, screenW);
            applyWindowGeometry(lyr, x, y, lyr.slotW,
                    lyricsFixedHeightPx(m), alpha, m);
        }
        ensureLayoutScratch(windowOrder.size());
        for (int g = 0; g < 3; g++) {
            int n = 0;
            for (String id : windowOrder) {
                if ("lyrics".equals(id)) continue; // fixed, independent
                LabelWindow w = windows.get(id);
                if (w == null || w.group != g) continue;
                layoutGroup[n] = w;
                layoutSlots[n] = w.slotW;
                layoutFractions[n] = TrafficAnimation.layoutFraction(
                        w.anim != null ? w.animType : null, w.fraction);
                n++;
            }
            if (n == 0) continue;
            int total = LabelAnimations.groupTotal(layoutSlots,
                    layoutFractions, n, gap, layoutXs);
            int edge, y; boolean rightAnchored = false;
            if (g == Store.Mode.GROUP_LEFT) {
                int lx = dragLeftX != null ? dragLeftX : m.leftX + shift;
                edge = Math.max(0, Math.min(Math.max(0, screenW - total), lx));
                y = Math.max(0, dragLeftY != null ? dragLeftY : m.leftY);
            } else if (g == Store.Mode.GROUP_CENTER) {
                int cx = dragCenterX != null ? dragCenterX
                        : (m.centerX > 0 ? m.centerX + shift : 0);
                edge = Store.centerLeftEdge(cx, total, screenW);
                y = Math.max(0, dragCenterY != null ? dragCenterY : m.centerY);
            } else {
                int right = dragRight != null ? dragRight : m.x + shift;
                edge = Store.clampRightEdge(right, total, screenW);
                y = Math.max(0, dragY != null ? dragY : m.y);
                rightAnchored = true;
            }
            LabelAnimations.groupPositions(layoutSlots, layoutFractions,
                    n, gap, edge, rightAnchored, layoutXs);
            for (int i = 0; i < n; i++) {
                LabelWindow w = layoutGroup[i];
                int width = LabelAnimations.animatedWidth(w.slotW,
                        layoutFractions[i]);
                applyWindowGeometry(w, layoutXs[i], y, width,
                        WindowManager.LayoutParams.WRAP_CONTENT, alpha, m);
            }
        }
    }
    /** True only when something WindowManager would see actually
     *  changed. Pure/testable. Alpha compared exactly: it is
     *  derived deterministically from the opacity setting, so
     *  an equal alpha never needs updateViewLayout. */
    /** Flags WE control. WindowManagerGlobal.addView() adds
     *  FLAG_HARDWARE_ACCELERATED (0x01000000) to params.flags
     *  itself; comparing it made every freshly added window
     *  look changed (log: flags 0x128->0x1000128) and fire a
     *  redundant updateViewLayout right after addView. */
    static int controlledFlags(int flags) {
        return flags & ~WindowManager.LayoutParams
                .FLAG_HARDWARE_ACCELERATED;
    }
    static boolean geometryChanged(int ax, int ay, int aw, int ah,
            float aAlpha, int aFlags, int x, int y, int w, int h,
            float alpha, int flags) {
        return ax != x || ay != y || aw != w || ah != h
                || aAlpha != alpha
                || controlledFlags(aFlags) != controlledFlags(flags);
    }
    private void applyWindowGeometry(LabelWindow w, int x, int y,
            int width, int height, float alpha, Store.Mode m) {
        if (wm == null) return; // nothing applied; retried next layout
        int flags = w.params.flags;
        if (m.draggable) flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (!w.added) {
            w.params.x = x; w.params.y = y; w.params.width = width;
            w.params.height = height;
            w.params.alpha = alpha; w.params.flags = flags;
            try { wm.addView(w.root, w.params); w.added = true;
                DebugLog.overlay(w.id, "add", "x=" + x + " y=" + y
                        + " w=" + width + " h=" + height);
            } catch (Exception e) {
                DebugLog.error("addView " + w.id, e); return;
            }
        } else if (geometryChanged(w.appliedX, w.appliedY,
                w.appliedW, w.appliedH, w.appliedAlpha, w.appliedFlags,
                x, y, width, height, alpha, flags)) {
            w.params.x = x; w.params.y = y; w.params.width = width;
            w.params.height = height;
            w.params.alpha = alpha; w.params.flags = flags;
            try { wm.updateViewLayout(w.root, w.params);
                // alpha/flags included: geometry-only lines looked
                // like no-op updates on device (x/y/w/h identical)
                // when only alpha/flags had actually changed.
                DebugLog.overlay(w.id, "update",
                        "x " + w.appliedX + "->" + x + " y " + w.appliedY
                        + "->" + y + " w " + w.appliedW + "->" + width
                        + " h " + w.appliedH + "->" + height
                        + " alpha " + w.appliedAlpha + "->" + alpha
                        + " flags 0x" + Integer.toHexString(w.appliedFlags)
                        + "->0x" + Integer.toHexString(flags));
            } catch (Exception e) {
                // Applied geometry is NOT recorded on failure, so the
                // next layout retries instead of believing a position
                // the window never actually reached.
                DebugLog.error("updateViewLayout " + w.id, e);
                return;
            }
        } else return; // pixel-still: do not touch this window
        // Recorded only after addView/updateViewLayout succeeded.
        w.appliedX = x; w.appliedY = y; w.appliedW = width;
        w.appliedH = height;
        w.appliedAlpha = alpha;
        // Record what WindowManager actually holds after
        // addView/updateViewLayout (incl. its own HW-accel bit),
        // not just what we asked for.
        w.appliedFlags = w.params.flags;
    }
    /** Drag a label window: only ITS group moves. Left group saves
     *  Left X/Y, Right group saves Right X/Y, current mode only. */
    private void attachGroupDrag(final LabelWindow w) {
        w.root.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int startEdge, startY; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (!store.currentMode().draggable) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        downX = e.getRawX(); downY = e.getRawY();
                        Store.Mode m = store.currentMode();
                        startEdge = w.group == Store.Mode.GROUP_LEFT ? m.leftX
                                : w.group == Store.Mode.GROUP_CENTER
                                  ? (m.centerX > 0 ? m.centerX
                                     : screenWidthPx() / 2) : m.x;
                        startY = w.group == Store.Mode.GROUP_LEFT ? m.leftY
                                : w.group == Store.Mode.GROUP_CENTER
                                  ? m.centerY : m.y;
                        moved = false;
                        if (w.group == Store.Mode.GROUP_LEFT) {
                            dragLeftX = startEdge; dragLeftY = startY;
                        } else if (w.group == Store.Mode.GROUP_CENTER) {
                            dragCenterX = startEdge; dragCenterY = startY;
                        } else { dragRight = startEdge; dragY = startY; }
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        int screenW = screenWidthPx();
                        Store.Mode m = store.currentMode();
                        ensureLayoutScratch(windowOrder.size());
                        int n = 0;
                        for (String id : windowOrder) {
                            // Lyrics slot is fixed/independent: it
                            // never counts into a group total, and
                            // dragging it moves only its own anchor.
                            if ("lyrics".equals(id)
                                    != "lyrics".equals(w.id)) continue;
                            LabelWindow lw = windows.get(id);
                            if (lw == null || lw.group != w.group) continue;
                            layoutSlots[n] = lw.slotW;
                            layoutFractions[n] =
                                    TrafficAnimation.layoutFraction(
                                    lw.anim != null ? lw.animType : null,
                                    lw.fraction);
                            n++;
                        }
                        int total = LabelAnimations.groupTotal(
                                layoutSlots, layoutFractions, n,
                                gapPx(m), layoutXs);
                        int dx = Math.round(e.getRawX() - downX);
                        int edge = w.group == Store.Mode.GROUP_LEFT
                                ? Math.max(0, Math.min(
                                        Math.max(0, screenW - total),
                                        startEdge + dx))
                                : w.group == Store.Mode.GROUP_CENTER
                                  ? Math.max(0, Math.min(screenW,
                                        startEdge + dx))
                                  : Store.clampRightEdge(startEdge + dx,
                                        total, screenW);
                        int ny = Math.max(0,
                                startY + Math.round(e.getRawY() - downY));
                        if (Math.abs(edge - startEdge)
                                + Math.abs(ny - startY) > 4) moved = true;
                        if (w.group == Store.Mode.GROUP_LEFT) {
                            dragLeftX = edge; dragLeftY = ny;
                        } else if (w.group == Store.Mode.GROUP_CENTER) {
                            dragCenterX = edge; dragCenterY = ny;
                        } else { dragRight = edge; dragY = ny; }
                        layoutWindows();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) {
                            Store.Mode cm = store.currentMode();
                            if (w.group == Store.Mode.GROUP_LEFT
                                    && dragLeftX != null) {
                                cm.leftX = dragLeftX; cm.leftY = dragLeftY;
                                store.saveModes();
                            } else if (w.group == Store.Mode.GROUP_CENTER
                                    && dragCenterX != null) {
                                cm.centerX = dragCenterX;
                                cm.centerY = dragCenterY;
                                store.saveModes();
                            } else if (w.group == Store.Mode.GROUP_RIGHT
                                    && dragRight != null) {
                                cm.x = dragRight; cm.y = dragY;
                                store.saveModes();
                            }
                        }
                        if (w.group == Store.Mode.GROUP_LEFT) {
                            dragLeftX = null; dragLeftY = null;
                        } else if (w.group == Store.Mode.GROUP_CENTER) {
                            dragCenterX = null; dragCenterY = null;
                        } else { dragRight = null; dragY = null; }
                        layoutWindows();
                        return true;
                }
                return false;
            }
        });
    }
    private static final java.util.Map<String, Typeface> FONT_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    static Typeface fontFor(String font) {
        if (font == null) return Typeface.DEFAULT;
        Typeface cached = FONT_CACHE.get(font);
        if (cached != null) return cached;
        Typeface tf;
        switch (font) {
            case "Condensed": tf = Typeface.create("sans-serif-condensed", Typeface.NORMAL); break;
            case "Mono": tf = Typeface.MONOSPACE; break;
            case "Rounded": tf = Typeface.create("sans-serif-rounded", Typeface.NORMAL); break;
            case "Serif": tf = Typeface.SERIF; break;
            case "Bold": tf = Typeface.create("sans-serif", Typeface.BOLD); break;
            default: tf = Typeface.DEFAULT; break;
        }
        FONT_CACHE.put(font, tf);
        return tf;
    }
    void applyModeStyle() {
        if (windows.isEmpty()) return;
        Store.Mode m = store.currentMode();
        for (LabelWindow w : windows.values()) {
            styleWindow(w, m);
            resetSlotExact(w); // style change resets slots exact
        }
        refreshSeparators();
        layoutWindows();
        lastStyleSig = styleSig(m);
    }
    private String styleSig(Store.Mode m) {
        // v1.6.1 flashing fix: burn-in 1px shift and label list/order are
        // NOT style. Including them made styleChanged fire (cancel anims,
        // reset slots, restyle every window) on shift/editor reorder.
        // Shift is applied in layoutWindows geometry only; label changes
        // go through the segment diff. Sig = true style fields only.
        return m.id + "|" + m.x + "|" + m.y
                + "|" + m.leftX + "|" + m.leftY
                + "|" + m.centerX + "|" + m.centerY
                + "|" + store.getInt("lyrics_max_width_dp", 220)
                + "|" + store.getBool("lyrics_marquee", false)
                + "|" + store.getInt("lyrics_text_size_pct", 100)
                + "|" + store.getStr("lyrics_line_weight", "Theme default")
                + "|" + store.getInt("lyrics_trans_size_pct", 80)
                + "|" + Lyrics.syllableAnim(store)
                + "|" + Lyrics.textAnim(store)
                + "|" + store.getBool("lyrics_translation", false)
                + "|" + store.getBool("lyrics_trans_second_line", true)
                + "|" + store.lyricsShadowBackdrop()
                + "|" + store.getInt("lyrics_shadow_amount_pct", 85)
                + "|" + store.getInt("lyrics_backdrop_alpha_pct", 45)
                + "|" + store.getInt("lyrics_row_gap_dp", 0)
                + "|" + store.lyricsMainColor()
                + "|" + store.lyricsTransColor()
                + "|" + m.textSize + "|" + m.spacing
                + "|" + m.letterSpacing + "|" + m.opacity + "|" + m.font
                + "|" + m.draggable + "|" + m.outlineOn + "|" + m.outlineStrength
                + "|" + m.shadowOn + "|" + m.shadowStrength;
    }
    private void resetTransform(OutlineTextView tv) { AnimFx.reset(tv); }
    private void applyShowHideTransform(LabelWindow w, String type, float f) {
        AnimFx.applyShowHide(w.tv, type, f, w.slotW,
                getResources().getDisplayMetrics().density);
    }
    /** Value-change / auto animation on that label only; latest wins
     *  (previous animation cancelled, never queued). Random picks a
     *  fresh pool type for every event. */
    // v1.6.2: per-label value-animation cooldown (owner log: power
    // Bounce every 1-4s on +-0.1W jitter = status-bar flashing).
    // Text still updates instantly; only the animation is throttled
    // to once per 10s per label. Show/hide, auto and Preview bypass.
    private final Map<String, Long> lastValueAnimAt = new HashMap<>();
    private void startValueAnimation(final LabelWindow w,
                                     LabelAnimations.Config cfg) {
        startValueAnimation(w, cfg, cfg.pickType(), false, "auto");
    }
    private void startValueAnimation(final LabelWindow w,
                                     LabelAnimations.Config cfg,
                                     String pickedType) {
        startValueAnimation(w, cfg, pickedType, false, "preview");
    }
    private void startValueAnimation(final LabelWindow w,
                                     LabelAnimations.Config cfg,
                                     String pickedType,
                                     boolean valueChange) {
        startValueAnimation(w, cfg, pickedType, valueChange, "value");
    }
    private void startValueAnimation(final LabelWindow w,
                                     LabelAnimations.Config cfg,
                                     String pickedType,
                                     boolean valueChange,
                                     String origin) {
        // v1.10.15: no label animations in background (text
        // already updated); explicit Preview still runs.
        if (!BackgroundCpu.animationsAllowed(appForeground(),
                "preview".equals(origin))) {
            DebugCounters.animSuppressedBg.incrementAndGet();
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (valueChange) {
            long last = lastValueAnimAt.containsKey(w.id)
                    ? lastValueAnimAt.get(w.id) : 0L;
            if (!FlashFix.valueAnimAllowed(last, nowMs)) {
                DebugCounters.animSuppressedCooldown
                        .incrementAndGet();
                DebugLog.log("ANIM", "suppressed cooldown " + w.id
                        + " left=" + FlashFix.valueAnimCooldownLeftMs(last, nowMs)
                        + "ms");
                return;
            }
        }
        final String type = TrafficAnimation.isAnimated(pickedType)
                ? TrafficAnimation.normalize(pickedType)
                : TrafficAnimation.BARREL;
        // Flashing fix: a value changing every tick used to cancel +
        // restart its animation every tick (never finishing = flashing).
        // Let a running animation finish; text already updated. The
        // 10s cooldown above is value-change only. An explicit Preview
        // always runs: it replaces whatever is running.
        if ("preview".equals(origin) && w.anim != null) {
            w.anim.cancel(); w.anim = null; w.animType = null;
            w.exiting = false; w.fraction = 1f; layoutWindows();
        }
        if (w.valueAnim != null) {
            if ("preview".equals(origin)) {
                w.valueAnim.cancel(); w.valueAnim = null;
            } else {
                if (valueChange)
                    DebugLog.log("ANIM", "suppressed running " + w.id);
                return;
            }
        }
        if (valueChange) lastValueAnimAt.put(w.id, nowMs);
        int duration = TrafficAnimation.BOUNCE.equals(type)
                ? TrafficAnimation.bounceDurationMs(cfg.speed)
                : cfg.durationMs();
        if (TrafficAnimation.BOUNCE.equals(type))
            DebugLog.log("ANIM", "bounce start " + w.id + " origin=" + origin
                    + " scale=0.55->1 alpha=0.35->1 duration=" + duration
                    + "ms pivot=center interpolator=bounce");
        else DebugLog.log("ANIM", "value " + w.id + " " + pickedType
                + " origin=" + origin);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        w.valueAnim = a; w.valueAnimType = type; w.valueFraction = 0f;
        a.setDuration(duration);
        // True first Bounce: BounceInterpolator drives fraction 0->1,
        // AnimFx maps it to scale 0.55->1 and alpha 0.35->1.
        a.setInterpolator(TrafficAnimation.BOUNCE.equals(type)
                ? new android.view.animation.BounceInterpolator()
                : new android.view.animation.DecelerateInterpolator());
        a.addUpdateListener(v -> {
            float p = TrafficAnimation.clampFraction((Float) v.getAnimatedValue());
            w.valueFraction = p;
            AnimFx.applyValue(w.tv, type, p, w.slotW,
                    getResources().getDisplayMetrics().density);
        });
        // First frame now, not next vsync: scale/alpha start visible.
        AnimFx.applyValue(w.tv, type, 0f, w.slotW,
                getResources().getDisplayMetrics().density);
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator anim) {
                if (w.valueAnim != anim) return;
                w.valueAnim = null; w.valueAnimType = null;
                w.valueFraction = 1f; resetTransform(w.tv);
            }
            @Override public void onAnimationCancel(Animator anim) {
                if (w.valueAnim == anim) {
                    w.valueAnim = null; w.valueAnimType = null;
                }
                resetTransform(w.tv); // no alpha/scale residue (dimmed fix)
            }
        });
        DebugCounters.animStarts.incrementAndGet();
        a.start();
    }
    /** Auto-duration trigger: one scheduler runnable per visible auto
     *  label (no polling), staggered per label, cancelled when the
     *  window is removed/hidden/screen-off/overlay-off. */
    private void ensureAutoAnimation(final LabelWindow w) {
        LabelAnimations.Config cfg = store.labelAnimation(w.id);
        // Lyric-specific animation overrides the generic label one.
        boolean want = !"lyrics".equals(w.id) && cfg.active() && cfg.autoTrigger()
                && !w.exiting && !w.preview && overlayWanted
                && store.overlayOn() && !chargeOnly && screenOn
                && appForeground(); // v1.10.15 background CPU
        String sig = want ? cfg.scheduleSig() : null;
        if (sig == null ? w.autoSig == null : sig.equals(w.autoSig)) return;
        if (w.autoRun != null) { handler.removeCallbacks(w.autoRun); w.autoRun = null; }
        w.autoSig = sig;
        if (!want) return;
        final String id = w.id;
        w.autoRun = new Runnable() {
            @Override public void run() {
                LabelWindow cur = windows.get(id);
                if (cur != w || w.autoSig == null) return;
                LabelAnimations.Config c = store.labelAnimation(id);
                if (!c.active() || !c.autoTrigger() || w.exiting || w.preview
                        || !overlayWanted || !store.overlayOn()
                        || chargeOnly || !screenOn) {
                    w.autoSig = null; w.autoRun = null; return;
                }
                if (w.anim == null) {
                    DebugLog.log("ANIM", "auto " + id);
                    startValueAnimation(w, c);
                }
                handler.postDelayed(this,
                        LabelAnimations.autoDelayMs(false, id, c.autoSec));
            }
        };
        handler.postDelayed(w.autoRun,
                LabelAnimations.autoDelayMs(true, w.id, cfg.autoSec));
    }
    /** Show/hide animation for one label window; its slot width animates
     *  (line grows/shrinks left, right edge fixed). Reversing mid-way
     *  starts from the current fraction at the same speed. */
    private void startShowHideAnimation(final LabelWindow w, boolean entering,
                                        LabelAnimations.Config cfg) {
        // v1.10.15: background show/hide snaps instantly, no
        // frame-rate slot animation. Preview still animates.
        // v1.10.23 exception: the network label's configured
        // show/hide animation runs in background too, so its
        // immediate hide below 30KB/s animates as configured;
        // every other label still snaps.
        if (!NetworkStateMachine.allowBackgroundAnim(w.id, entering,
                cfg.active(), appForeground(), w.preview)) {
            DebugCounters.animSuppressedBg.incrementAndGet();
            if (w.anim != null) {
                w.anim.cancel(); w.anim = null; w.animType = null;
            }
            if (w.hold != null) {
                handler.removeCallbacks(w.hold); w.hold = null;
            }
            if (w.autoRun != null) {
                handler.removeCallbacks(w.autoRun); w.autoRun = null;
            }
            w.autoSig = null;
            w.exiting = false;
            w.fraction = entering ? 1f : 0f;
            resetTransform(w.tv);
            if (!entering) {
                removeWindow(w);
                refreshSeparators();
            }
            layoutWindows();
            return;
        }
        float from = w.anim != null ? w.fraction : entering ? 0f : 1f;
        if (w.anim != null) w.anim.cancel();
        if (w.hold != null) { handler.removeCallbacks(w.hold); w.hold = null; }
        if (w.autoRun != null) { handler.removeCallbacks(w.autoRun); w.autoRun = null; }
        w.autoSig = null;
        w.exiting = !entering;
        w.fraction = from;
        final String type = cfg.pickType();
        // Every trigger runs the FULL duration (owner: first version,
        // not shortened), including a mid-animation reversal.
        int duration = TrafficAnimation.BOUNCE.equals(type)
                ? TrafficAnimation.bounceDurationMs(cfg.speed)
                : cfg.durationMs();
        if (TrafficAnimation.BOUNCE.equals(type))
            DebugLog.log("ANIM", "bounce start " + w.id + " origin="
                    + (entering ? "show" : "hide")
                    + " scale=0.55->1 alpha=0.35->1 duration=" + duration
                    + "ms pivot=center interpolator="
                    + (entering ? "bounce" : "accelerate-reverse"));
        else DebugLog.log("ANIM", (entering ? "show " : "hide ") + w.id);
        applyShowHideTransform(w, type, from);
        w.animType = type;
        layoutWindows();
        ValueAnimator a = ValueAnimator.ofFloat(from, entering ? 1f : 0f);
        w.anim = a;
        a.setDuration(duration);
        if (entering && TrafficAnimation.BOUNCE.equals(type))
            a.setInterpolator(new android.view.animation.BounceInterpolator());
        else if (entering && TrafficAnimation.SCALE.equals(type))
            a.setInterpolator(new android.view.animation.OvershootInterpolator(1.2f));
        else a.setInterpolator(entering
                ? new android.view.animation.DecelerateInterpolator()
                : new android.view.animation.AccelerateInterpolator());
        a.addUpdateListener(v -> {
            float f = TrafficAnimation.clampFraction((Float) v.getAnimatedValue());
            w.fraction = f;
            applyShowHideTransform(w, type, f); // every frame: smooth
            // Geometry (WindowManager IPC) throttled: ~30fps
            // generally, 50ms (~20fps) for network, whose
            // show/hide still logged update=101 over 3 adds /
            // 2 removes at 33ms. Transform stays every frame;
            // end/cancel handlers lay out final state.
            long nowMs = System.currentTimeMillis();
            if (f <= 0f || f >= 1f
                    || nowMs - w.lastAnimLayoutAt
                        >= ("network".equals(w.id) ? 50 : 33)) {
                w.lastAnimLayoutAt = nowMs;
                layoutWindows();
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator anim) {
                if (w.anim != anim) return;
                w.anim = null; w.animType = null;
                boolean wasExiting = w.exiting;
                w.exiting = false;
                w.fraction = wasExiting ? 0f : 1f;
                resetTransform(w.tv);
                if (wasExiting) {
                    boolean wasPreview = w.preview;
                    removeWindow(w);
                    refreshSeparators(); layoutWindows();
                } else if (w.preview) {
                    w.hold = () -> {
                        w.hold = null;
                        if (w.preview && windows.containsKey(w.id)) {
                            LabelAnimations.Config pc =
                                    store.labelAnimation(w.id).copy();
                            pc.on = true; pc.random = false;
                            if (w.previewType != null) pc.type = w.previewType;
                            startShowHideAnimation(w, false, pc);
                        }
                    };
                    handler.postDelayed(w.hold, 650);
                    layoutWindows();
                } else layoutWindows();
            }
            @Override public void onAnimationCancel(Animator anim) {
                if (w.anim == anim) w.anim = null;
            }
        });
        DebugCounters.animStarts.incrementAndGet();
        a.start();
    }
    /** Preview one label's animation in the real overlay. Explicit
     *  preview works even if that label's animation is OFF/None. */
    static boolean previewLabelAnimation(String id) {
        OverlayService s = instance;
        return s != null && !s.destroyed
                && s.previewLabelInternal(id, null);
    }
    private boolean previewLabelInternal(String id, String typeOverride) {
        if ("lyrics".equals(id)) {
            // Generic preview does not apply; lyric animation preview
            // lives in Lyrics Providers. Just refresh the real label.
            refreshNow();
            return overlayWanted && store.overlayOn();
        }
        if (!overlayWanted || chargeOnly || !store.overlayOn()) return false;
        LabelAnimations.Config cfg = store.labelAnimation(id).copy();
        cfg.on = true;
        // Explicit preview: chosen/random-picked type, even if OFF/None.
        String picked = typeOverride != null ? typeOverride : cfg.pickType();
        if (!TrafficAnimation.isAnimated(picked)) picked = TrafficAnimation.BARREL;
        cfg.random = false; cfg.type = picked;
        LabelWindow w = windows.get(id);
        if (w != null && !w.preview) {
            startValueAnimation(w, cfg, picked); // visible: animate in place
            return true;
        }
        if (w != null) { // temporary preview window: bring back in
            if (w.hold != null) { handler.removeCallbacks(w.hold); w.hold = null; }
        if (w.autoRun != null) { handler.removeCallbacks(w.autoRun); w.autoRun = null; }
        w.autoSig = null;
            startShowHideAnimation(w, true, cfg);
            return true;
        }
        Store.Mode cm = store.currentMode();
        String sample = "network".equals(id)
                ? (store.getBool("combine_traffic", false)
                        ? "24KB/s" : "↓24KB/s ↑8KB/s")
                : metrics.value(id, new Battery(this));
        if (sample == null || sample.isEmpty()) sample = id;
        int group = cm.groupOf(id);
        boolean left = group == Store.Mode.GROUP_LEFT;
        w = makeWindow(id, sample, cm, group);
        w.preview = true; w.previewType = picked; w.fraction = 0f;
        List<String> groupLabels = cm.groupList(group);
        int insertAt = windowOrder.size();
        int labelIdx = groupLabels.indexOf(id);
        if (labelIdx >= 0) {
            for (int i = labelIdx + 1; i < groupLabels.size(); i++) {
                int at = windowOrder.indexOf(groupLabels.get(i));
                if (at >= 0) { insertAt = at; break; }
            }
        } else if (left) insertAt = 0;
        windowOrder.add(Math.max(0, Math.min(insertAt, windowOrder.size())), id);
        refreshSeparators();
        resetSlotExact(w);
        startShowHideAnimation(w, true, cfg);
        return true;
    }
    /** Diff desired labels against windows. Only changed label windows
     *  are touched; show/hide/value animation is per that label's own
     *  animation option. Mode/style change snaps (no leak, no flash). */
    private void updateOverlaySegments(List<Metrics.Seg> segs, Store.Mode cm,
                                       boolean styleChanged) {
        if (!overlayWanted) return;
        List<String> desiredIds = new ArrayList<>();
        Map<String, String> desiredText = new LinkedHashMap<>();
        Map<String, Integer> desiredGroup = new LinkedHashMap<>();
        for (Metrics.Seg seg : segs) {
            if (seg.id == null || desiredText.containsKey(seg.id)) continue;
            desiredIds.add(seg.id); desiredText.put(seg.id, seg.text);
            desiredGroup.put(seg.id, seg.group);
        }
        // Group move (editor): same window, new group, reposition only.
        for (String id : desiredIds) {
            LabelWindow w = windows.get(id);
            if (w != null && w.group != desiredGroup.get(id)) {
                w.group = desiredGroup.get(id);
                w.left = w.group == Store.Mode.GROUP_LEFT;
                styleWindow(w, cm);
                resetSlotExact(w);
            }
        }
        boolean sameMode = cm.id.equals(lastSegModeId);
        if (!overlayEstablished || !sameMode) {
            DebugLog.log("OVERLAY", "snap rebuild mode=" + cm.id
                    + " established=" + overlayEstablished
                    + " sameMode=" + sameMode + " labels=" + desiredIds);
            // Snap: remove every window, add desired at full fraction.
            for (LabelWindow w : new ArrayList<>(windows.values())) removeWindow(w);
            windows.clear(); windowOrder.clear();
            for (String id : desiredIds) {
                LabelWindow w = makeWindow(id, desiredText.get(id), cm,
                        desiredGroup.get(id));
                w.fraction = 1f;
                windowOrder.add(id);
            }
            refreshSeparators();
            for (String id : desiredIds) {
                LabelWindow w = windows.get(id);
                if (w != null) resetSlotExact(w);
            }
            layoutWindows();
            for (LabelWindow w : windows.values()) ensureAutoAnimation(w);
            lastSegModeId = cm.id; overlayEstablished = true;
            lastStyleSig = styleSig(cm); // snap styled fresh windows
            ensureLyricsFastLoop();
            ensureNetworkFastLoop();
            return;
        }
        if (styleChanged) {
            // A style edit must not kill a running animation (owner:
            // Bounce kept disappearing). Restyle in place, keep every
            // animator running, then re-apply its current transform
            // (styleWindow resets view alpha to 1).
            applyModeStyle(); // restyles + resets slots + layout
            for (LabelWindow w : windows.values()) {
                if (w.anim != null && w.animType != null)
                    applyShowHideTransform(w, w.animType, w.fraction);
                else if (w.valueAnim != null && w.valueAnimType != null)
                    AnimFx.applyValue(w.tv, w.valueAnimType,
                            w.valueFraction, w.slotW,
                            getResources().getDisplayMetrics().density);
                else if ("lyrics".equals(w.id)) {
                    w.fraction = 1f; applyLyricAnim(w);
                } else if (!w.exiting && !w.preview) {
                    w.fraction = 1f; resetTransform(w.tv);
                }
            }
            // No second layoutWindows: applyModeStyle already laid
            // out, and re-applying transforms changes no geometry.
        }
        // Adopt a preview window if the real label arrived.
        for (String id : desiredIds) {
            LabelWindow w = windows.get(id);
            if (w != null && w.preview) {
                w.preview = false;
                if (w.hold != null) { handler.removeCallbacks(w.hold); w.hold = null; }
        if (w.autoRun != null) { handler.removeCallbacks(w.autoRun); w.autoRun = null; }
        w.autoSig = null;
                if (w.exiting) startShowHideAnimation(w, true,
                        store.labelAnimation(id));
            }
        }
        // Removals: animate out only that label (its own option).
        for (String id : new ArrayList<>(windowOrder)) {
            if (desiredIds.contains(id)) continue;
            LabelWindow w = windows.get(id);
            if (w == null || w.preview || w.exiting) continue;
            DebugLog.log("OVERLAY", "label hide " + id + " reason="
                    + ("network".equals(id) ? "traffic <"
                            + store.netThresholdKbs() + "KB/s"
                    : Labels.isPrecise(id) ? "precise empty/condition"
                    : "visibility condition/empty value"));
            LabelAnimations.Config cfg = store.labelAnimation(id);
            if (cfg.active() && !"lyrics".equals(id))
                startShowHideAnimation(w, false, cfg);
            else removeWindow(w);
        }
        // Insertions at desired position.
        List<LabelWindow> entering = new ArrayList<>();
        for (int i = 0; i < desiredIds.size(); i++) {
            String id = desiredIds.get(i);
            if (windows.containsKey(id)) continue;
            LabelWindow w = makeWindow(id, desiredText.get(id), cm,
                    desiredGroup.get(id));
            DebugLog.log("OVERLAY", "label show " + id
                    + ("lyrics".equals(id) ? " [redacted]"
                       : " '" + desiredText.get(id) + "'"));
            int insertAt = windowOrder.size();
            for (int j = i + 1; j < desiredIds.size(); j++) {
                int at = windowOrder.indexOf(desiredIds.get(j));
                if (at >= 0) { insertAt = at; break; }
            }
            windowOrder.add(insertAt, id);
            LabelAnimations.Config cfg = store.labelAnimation(id);
            boolean generic = cfg.active() && !"lyrics".equals(id);
            w.fraction = generic ? 0f : 1f;
            if (generic) entering.add(w);
        }
        // Reorder coordinator only (windows themselves are not recreated).
        List<String> newOrder = new ArrayList<>(desiredIds);
        for (int i = 0; i < windowOrder.size(); i++) {
            String id = windowOrder.get(i);
            if (!newOrder.contains(id))
                newOrder.add(Math.min(i, newOrder.size()), id); // exiting/preview
        }
        windowOrder.clear(); windowOrder.addAll(newOrder);
        refreshSeparators();
        // Text/colour in place, only where changed; value animation per label.
        for (String id : desiredIds) {
            LabelWindow w = windows.get(id);
            if (w == null) continue;
            String text = desiredText.get(id);
            boolean changed = !text.equals(w.lastText);
            // v1.9.5 stuck-label fix: apply text to the VIEW whenever
            // desired != shown, not only when bookkeeping changed.
            // Before this, non-lyric labels never got setText after
            // window creation (lastText/slot updated, view frozen at
            // its first value, e.g. Power -9W while editor -0.6W).
            // Animation cooldown gates animation only, never text.
            boolean viewStale = !"lyrics".equals(id)
                    && !android.text.TextUtils.equals(
                            text, w.tv.getText());
            if (changed || viewStale) {
                w.lastText = text;
                if ("lyrics".equals(id)) {
                    // One Song snapshot for rich+anim+key (Phase 4).
                    Lyrics.Frame f = Lyrics.frame(this, store);
                    if (!f.richUnchanged
                            || !android.text.TextUtils.equals(
                                    f.plain, w.tv.getText()))
                        w.tv.setText(f.rich);
                    applyLyricRows(w, f);
                    applyLyricAnim(w, f.anim); // fixed slot: repaint only
                    lastLyricsRichKey = f.richKey;
                } else {
                    if (viewStale && !changed)
                        DebugLog.log("OVERLAY", "text desync recovered "
                                + id + " shown='" + w.tv.getText()
                                + "' desired='" + text + "'");
                    w.tv.setText(text); // setText invalidates itself
                    DebugLog.overlay(id, "text", "'" + text + "'");
                    // Measure AFTER setText; grow immediately,
                    // shrink only after 10s stable.
                    int slotBefore = w.slotW;
                    w.slotW = w.slot.update(naturalWidth(w),
                            System.currentTimeMillis());
                    if (w.slotW < slotBefore)
                        DebugCounters.slotShrinks.incrementAndGet();
                }
                LabelAnimations.Config cfg = store.labelAnimation(id);
                // Word changes must not fire value animation per word.
                if (changed && cfg.active() && !cfg.autoTrigger()
                        && !"lyrics".equals(id)
                        && !w.exiting && w.anim == null)
                    startValueAnimation(w, cfg, cfg.pickType(), true);
            } else {
                // No text change: still let a pending slot shrink land
                // once its 10s stable period completes.
                updateSlot(w, System.currentTimeMillis());
            }
            int col = "lyrics".equals(id) ? store.lyricsMainColor()
                    : LabelColors.resolve(this, store, id);
            if (w.tv.getCurrentTextColor() != col) w.tv.setTextColor(col);
            if (w.slotW == 0) resetSlotExact(w);
        }
        layoutWindows();
        for (LabelWindow w : entering)
            startShowHideAnimation(w, true, store.labelAnimation(w.id));
        for (LabelWindow w : new ArrayList<>(windows.values()))
            ensureAutoAnimation(w);
        lastSegModeId = cm.id;
        overlayEstablished = true;
        ensureNetworkFastLoop();
    }

    // ---------- charging prompt ----------
    private void showChargingPrompt() {
        if (promptShowing || wm == null || destroyed
                || !Settings.canDrawOverlays(this)) return;
        promptShowing = true;
        LinearLayout box = Theme.col(this);
        box.setBackground(Theme.panel(this, Color.argb(250, 42, 33, 56), 26, Theme.ACCENT));
        box.setPadding(Theme.dp(this, 18), Theme.dp(this, 16), Theme.dp(this, 18), Theme.dp(this, 16));
        TextView title = Theme.text(this, "Charger connected", 16, Theme.TEXT, true);
        box.addView(title);
        final TextView sub = Theme.text(this, "Switch to Charging mode? (5)", 13, Theme.SUB, false);
        Theme.margins(sub, this, 0, 4, 0, 12);
        box.addView(sub);
        LinearLayout buttons = Theme.row(this);
        TextView switchBtn = Theme.pillButton(this, "Switch", true, v -> {
            setPrevious(store.currentModeId());
            store.setCurrentMode(store.byType("charging").id);
            // Prompt choice is a manual override: Auto holds Charging
            // until unplug/trigger change or the override expires.
            if (store.autoMode())
                store.setAutoOverride(store.currentModeId());
            DebugLog.log("MODE", "charging prompt -> "
                    + store.currentModeId() + " (override)");
            hidePrompt(); applyModeNow();
        });
        TextView notNow = Theme.pillButton(this, "Not now", false, v -> {
            // Stay in this mode for this plug session: override until
            // trigger change/expiry, and no re-prompt on replug flicker.
            if (store.autoMode())
                store.setAutoOverride(store.currentModeId());
            DebugLog.log("MODE", "charging prompt declined, hold "
                    + store.currentModeId() + " (override)");
            hidePrompt();
        });
        buttons.addView(switchBtn, Theme.lpW(this, 1));
        Theme.margins(notNow, this, 10, 0, 0, 0);
        buttons.addView(notNow, Theme.lpW(this, 1));
        box.addView(buttons);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Theme.dp(this, 300), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, // minSdk 26
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        applyCutoutMode(p);
        p.y = Theme.dp(this, 56);
        promptView = box;
        try { wm.addView(box, p); } catch (Exception e) { promptShowing = false; promptView = null; return; }
        final int[] left = {5};
        promptCountdown = new Runnable() {
            @Override public void run() {
                if (!promptShowing) return;
                left[0]--;
                if (left[0] <= 0) {
                    // No choice = stay (settled): same hold as Not now.
                    if (store.autoMode())
                        store.setAutoOverride(store.currentModeId());
                    hidePrompt(); return;
                }
                sub.setText("Switch to Charging mode? (" + left[0] + ")");
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(promptCountdown, 1000);
    }
    private void hidePrompt() {
        promptShowing = false;
        if (promptCountdown != null) { handler.removeCallbacks(promptCountdown); promptCountdown = null; }
        if (promptView != null) {
            if (wm != null) {
                try { wm.removeView(promptView); }
                catch (Exception ignored) {}
            }
            promptView = null;
        }
    }

    // ---------- tick ----------
    private final Runnable tickLoop = new Runnable() {
        @Override public void run() {
            // Posted only via scheduleTick(); consuming the queue flag
            // here is what makes a second chain impossible.
            tickQueued = false;
            if (destroyed) { tickForce = false; return; }
            tickRunning = true;
            lastTickAtMs = SystemClock.elapsedRealtime();
            boolean force = tickForce; tickForce = false;
            DebugCounters.tickCount.incrementAndGet();
            if (appForeground())
                DebugCounters.fgTicks.incrementAndGet();
            else DebugCounters.bgTicks.incrementAndGet();
            if (force)
                DebugCounters.forcedTicks.incrementAndGet();
            int interval = 2000;
            Battery b = null; // reuse tick()'s snapshot, no extra Battery IPCs
            try {
                long[] tickTok = DebugLog.profileStart();
                b = tick(force);
                DebugLog.profileEnd("tick", tickTok);
                Store.Mode m = store.currentMode();
                // v1.10.15 background CPU: 10s tick while the
                // app UI is not foreground (gaming exempt).
                interval = BackgroundCpu.tickIntervalMs(
                        m.intervalMs, appForeground(),
                        "gaming".equals(m.type));
                // Lyrics: lightweight fast loop only while shown;
                // full tick stays at normal interval.
                if (screenOn && !chargeOnly && !frontCameraInUse
                        && m.allLabels().contains("lyrics")
                        && store.overlayOn() && Lyrics.masterOn(store)
                        && windows.get("lyrics") != null
                        && !windows.get("lyrics").exiting)
                    ensureLyricsFastLoop();
                ensureNetworkFastLoop();
                if (b != null && b.pct >= 0 && b.pct < 15 && !b.pluggedIn())
                    interval = Math.max(interval, 5000);
                if (!screenOn) interval = Math.max(interval, 60000);
                lastTickIntervalMs = interval;
                ensureTickWatchdog();
            } catch (Throwable t) {
                DebugLog.error("tick", t);
            } finally {
                tickRunning = false;
                if (destroyed) {
                    tickQueued = false; tickForce = false;
                } else if (tickQueued) {
                    // Exactly one rerun was requested during this tick
                    // (refresh/debounce/grace expiry): post it once,
                    // at the earliest requested delay.
                    long delay = tickQueuedDelayMs;
                    tickQueuedDelayMs = 0;
                    tickQueued = false;
                    scheduleTick(delay, false);
                } else {
                    // Screen off + unplugged (past disconnect grace):
                    // stop loop completely; screen/power receivers
                    // restart it. No periodic wakeup at all.
                    boolean idleOff = !screenOn && b != null
                            && !effectivePlugged(b);
                    if (!idleOff) scheduleTick(interval, false);
                }
            }
        }
    };

    private boolean lyricsFastRunning = false;
    private String lastLyricsRichKey = "";
    private final Runnable lyricsFastLoop = new Runnable() {
        @Override public void run() {
            DebugCounters.lyricsRuns.incrementAndGet();
            try {
                Store.Mode m = store.currentMode();
                LabelWindow w = windows.get("lyrics");
                if (destroyed || !screenOn || !store.overlayOn() || chargeOnly
                        || frontCameraInUse
                        || !Lyrics.masterOn(store)
                        || !m.allLabels().contains("lyrics")) {
                    DebugCounters.lyricsStoppedInactive
                            .incrementAndGet();
                    lyricsFastRunning = false;
                    applyLyricGate(); // banner may resume now
                    return;
                }
                if (w != null && !w.exiting) {
                    // ONE Song snapshot per frame (Phase 4): plain,
                    // rich, richKey, anim and notification info all
                    // come from this frame, no session rescans.
                    long[] lyTok = DebugLog.profileStart();
                    Lyrics.Frame f = Lyrics.frame(
                            OverlayService.this, store);
                    DebugLog.profileEnd("lyricsFrame", lyTok);
                    String text = f.plain;
                    if (!text.isEmpty() && !text.equals(w.lastText)) {
                        w.lastText = text;
                        if (!f.richUnchanged) w.tv.setText(f.rich);
                        applyLyricRows(w, f);
                        applyLyricAnim(w, f.anim);
                        lastLyricsRichKey = f.richKey;
                        updateLyricNotification(false, f.notif);
                        // Fixed slot: no layout call, window geometry
                        // and neighbours stay pixel-still.
                    } else if (!text.isEmpty()) {
                        // Highlight moves within same line: repaint
                        // only when the current part changes.
                        if (!f.richKey.equals(lastLyricsRichKey)) {
                            lastLyricsRichKey = f.richKey;
                            if (!f.richUnchanged) w.tv.setText(f.rich);
                            applyLyricRows(w, f);
                            applyLyricAnim(w, f.anim);
                        }
                    }
                }
                // Stop when no lyric is shown: the tick loop
                // re-ensures this loop when a lyrics window with
                // text appears, so no forever-reschedule polling.
                LabelWindow w2 = windows.get("lyrics");
                boolean shown = w2 != null && !w2.exiting
                        && w2.lastText != null && !w2.lastText.isEmpty();
                if (shown && lyricsLoopActive()) {
                    long iv = Lyrics.tickIntervalMs(store, appForeground());
                    DebugCounters.lyricsLastIntervalMs = iv;
                    handler.postDelayed(this, iv);
                } else {
                    if (!shown)
                        DebugCounters.lyricsStoppedNoWindow
                                .incrementAndGet();
                    else DebugCounters.lyricsStoppedInactive
                            .incrementAndGet();
                    lyricsFastRunning = false;
                    // Playback/window ended: resume banner at
                    // once if lyric is no longer active (a
                    // playing song in a line gap stays active
                    // via cached playback state, gate holds).
                    applyLyricGate();
                }
            } catch (Throwable t) {
                DebugCounters.lyricsErrors.incrementAndGet();
                // Never let one bad frame kill the lyric loop for
                // good (stuck lyric): log, clear any stuck intro,
                // and reschedule; the tick loop also re-ensures it.
                DebugLog.error("lyrics fast loop", t);
                Lyrics.clearIntro();
                LabelWindow w3 = windows.get("lyrics");
                if (lyricsLoopActive() && w3 != null && !w3.exiting)
                    handler.postDelayed(this, 500);
                else {
                    lyricsFastRunning = false;
                    applyLyricGate();
                }
            }
        }
    };
    /** All conditions for the lyrics fast loop to run. */
    private boolean lyricsLoopActive() {
        if (destroyed || !screenOn || chargeOnly || store == null
                || frontCameraInUse
                || !store.overlayOn() || !Lyrics.masterOn(store))
            return false;
        return store.currentMode().allLabels().contains("lyrics");
    }
    private void ensureLyricsFastLoop() {
        if (lyricsFastRunning || !lyricsLoopActive()) return;
        LabelWindow w = windows.get("lyrics");
        if (w == null || w.exiting) return;
        lyricsFastRunning = true;
        // Loop just started: banner stops instantly under
        // Prioritize-lyric, zero wait for the next tick/rotate.
        applyLyricGate();
        long iv = Lyrics.tickIntervalMs(store, appForeground());
        DebugCounters.lyricsLastIntervalMs = iv;
        handler.postDelayed(lyricsFastLoop, iv);
    }

// ---------- network state machine (v1.10.23) ----------
    // Exact owner spec: threshold 30KB/s (30720 B/s), true 1s
    // measurement, no averaging, no hide debounce.
    // HIDDEN: wait 3000ms idle (no overlay updates), snapshot t0,
    // wait 1000ms, snapshot t1; >=30KB/s shows immediately with
    // the configured show animation, below stays hidden and
    // waits 3000ms again. SHOWN: true 1s check every 1000ms;
    // first reading <30KB/s hides immediately with its hide
    // animation (allowed in background, see
    // NetworkStateMachine.allowBackgroundAnim) and returns to
    // HIDDEN. Own baseline snapshots: tick/editor sampling of
    // Battery.network() can never disturb the 1s delta. Touches
    // ONLY the network window; never forces a full tick.
    // Runs only while network is in the current mode, screen on,
    // overlay on and not charge-only (disabled = zero work);
    // stopped on screen OFF, destroy, charge-only/overlay off
    // (hideOverlay) and mode change without network (ensure
    // re-checks at segment rebuild + tick).
    private boolean networkFastRunning = false;
    private NetworkStateMachine.Phase networkPhase =
            NetworkStateMachine.Phase.HIDDEN_WAIT;
    private long networkBaseRx = -1, networkBaseTx = -1;
    private long networkBaseAtMs = 0;
    private final Runnable networkFastLoop = new Runnable() {
        @Override public void run() {
            if (!networkLoopActive()) {
                stopNetworkFastLoop(); return;
            }
            long delay = NetworkStateMachine.SAMPLE_MS;
            try {
                long[] netTok = DebugLog.profileStart();
                delay = stepNetworkStateMachine();
                DebugLog.profileEnd("networkFrame", netTok);
            } catch (Throwable t) {
                DebugLog.error("network state machine", t);
            }
            if (networkLoopActive())
                handler.postDelayed(this, delay);
            else stopNetworkFastLoop();
        }
    };
    private boolean networkLoopActive() {
        if (destroyed || !screenOn || chargeOnly || store == null
                || !store.overlayOn() || !overlayWanted)
            return false;
        return store.currentMode().allLabels().contains("network");
    }
    private long netHiddenWaitMs() {
        return store.netHiddenWaitSec() * 1000L;
    }
    private long netSampleMs() {
        return store.netSampleSec() * 1000L;
    }
    private void ensureNetworkFastLoop() {
        if (!networkLoopActive()) { stopNetworkFastLoop(); return; }
        if (networkFastRunning) return;
        networkFastRunning = true;
        networkPhase = NetworkStateMachine.Phase.HIDDEN_WAIT;
        networkBaseRx = -1; networkBaseTx = -1;
        Battery.clearNetworkMachine();
        DebugLog.log("OVERLAY", "network timing threshold="
                + store.netThresholdKbs() + "KB/s hiddenWait="
                + store.netHiddenWaitSec() + "s measureOver="
                + store.netSampleSec() + "s");
        // HIDDEN first: idle wait before the baseline snapshot.
        handler.postDelayed(networkFastLoop,
                NetworkStateMachine.nextDelayMs(networkPhase,
                        netHiddenWaitMs(), netSampleMs()));
    }
    private void stopNetworkFastLoop() {
        handler.removeCallbacks(networkFastLoop);
        networkFastRunning = false;
        networkPhase = NetworkStateMachine.Phase.HIDDEN_WAIT;
        networkBaseRx = -1; networkBaseTx = -1;
        Battery.clearNetworkMachine();
    }
    /** One state-machine step; returns the delay to the next. */
    private long stepNetworkStateMachine() {
        long now = SystemClock.elapsedRealtime();
        long rx = android.net.TrafficStats.getTotalRxBytes();
        long tx = android.net.TrafficStats.getTotalTxBytes();
        if (networkPhase
                == NetworkStateMachine.Phase.HIDDEN_WAIT) {
            // Baseline t0 after the 3s idle wait; sample in 1s.
            networkBaseRx = rx; networkBaseTx = tx;
            networkBaseAtMs = now;
            networkPhase = NetworkStateMachine.nextPhase(
                    networkPhase, 0);
            return NetworkStateMachine.nextDelayMs(networkPhase,
                    netHiddenWaitMs(), netSampleMs());
        }
        // HIDDEN_SAMPLE or SHOWN: true 1s delta from the previous
        // snapshot (60s stale cutoff in computeNetworkRate only
        // guards real sleep gaps; unsupported counters read as 0).
        Battery.NetworkRate r = (rx < 0 || tx < 0)
                ? new Battery.NetworkRate(0, 0, true)
                : Battery.computeNetworkRate(networkBaseRx,
                        networkBaseTx, networkBaseAtMs, rx, tx, now);
        networkBaseRx = rx; networkBaseTx = tx; networkBaseAtMs = now;
        double totalBps = r.reset ? 0 : r.totalBps;
        networkPhase = NetworkStateMachine.nextPhase(
                networkPhase, totalBps,
                NetworkStateMachine.thresholdBps(
                        store.netThresholdKbs()));
        boolean shown = NetworkStateMachine.isShown(networkPhase);
        Battery.publishNetworkMachine(shown,
                r.reset ? 0 : r.rxBps, r.reset ? 0 : r.txBps);
        if (shown) showNetworkLabel(Battery.networkMachineText(
                store.getBool("combine_traffic", false)));
        else hideNetworkLabel();
        return NetworkStateMachine.nextDelayMs(networkPhase,
                netHiddenWaitMs(), netSampleMs());
    }
    /** Immediate hide below 30KB/s, with the configured hide
     *  animation even in background. */
    private void hideNetworkLabel() {
        LabelWindow w = windows.get("network");
        if (w == null || w.preview || w.exiting) return;
        DebugLog.log("OVERLAY", "label hide network reason=traffic <"
                + store.netThresholdKbs() + "KB/s hiddenWait="
                + store.netHiddenWaitSec() + "s measureOver="
                + store.netSampleSec() + "s");
        LabelAnimations.Config cfg = store.labelAnimation("network");
        if (cfg.active())
            startShowHideAnimation(w, false, cfg);
        else { removeWindow(w); refreshSeparators();
            layoutWindows(); }
    }
    /** Show/update only the network window with the true 1s
     *  text; neighbours never redrawn except coordinator layout. */
    private void showNetworkLabel(String text) {
        Store.Mode cm = store.currentMode();
        LabelVisibility.Config vc = store.labelVisibility("network");
        if (!LabelVisibility.ALWAYS.equals(vc.condition)) {
            Battery b = new Battery(this);
            if (!metrics.visibleWithHysteresis(
                    "network", vc, b, text)) {
                hideNetworkLabel();
                return;
            }
        }
        LabelWindow w = windows.get("network");
        if (w != null && w.preview) {
            w.preview = false;
            if (w.hold != null) {
                handler.removeCallbacks(w.hold); w.hold = null;
            }
            if (w.autoRun != null) {
                handler.removeCallbacks(w.autoRun); w.autoRun = null;
            }
            w.autoSig = null;
            if (w.exiting) startShowHideAnimation(w, true,
                    store.labelAnimation("network"));
        }
        boolean entering = false;
        if (w == null) {
            int group = cm.groupOf("network");
            w = makeWindow("network", text, cm, group);
            DebugLog.log("OVERLAY", "label show network '"
                    + text + "'");
            List<String> groupLabels = cm.groupList(group);
            int insertAt = windowOrder.size();
            int labelIdx = groupLabels.indexOf("network");
            if (labelIdx >= 0) {
                for (int i = labelIdx + 1;
                        i < groupLabels.size(); i++) {
                    int at = windowOrder.indexOf(groupLabels.get(i));
                    if (at >= 0) { insertAt = at; break; }
                }
            } else if (group == Store.Mode.GROUP_LEFT) insertAt = 0;
            windowOrder.add(Math.max(0,
                    Math.min(insertAt, windowOrder.size())), "network");
            refreshSeparators();
            resetSlotExact(w);
            LabelAnimations.Config cfg =
                    store.labelAnimation("network");
            boolean generic = cfg.active();
            w.fraction = generic ? 0f : 1f;
            entering = generic;
        } else if (w.exiting) {
            // Traffic came back mid hide-animation: reverse it.
            startShowHideAnimation(w, true,
                    store.labelAnimation("network"));
        }
        boolean changed = !text.equals(w.lastText);
        boolean viewStale = !android.text.TextUtils.equals(
                text, w.tv.getText());
        if (changed || viewStale) {
            w.lastText = text;
            w.tv.setText(text);
            DebugLog.overlay("network", "text", "'" + text + "'");
            int slotBefore = w.slotW;
            w.slotW = w.slot.update(naturalWidth(w),
                    System.currentTimeMillis());
            if (w.slotW < slotBefore)
                DebugCounters.slotShrinks.incrementAndGet();
            LabelAnimations.Config cfg =
                    store.labelAnimation("network");
            if (changed && cfg.active() && !cfg.autoTrigger()
                    && !w.exiting && w.anim == null)
                startValueAnimation(w, cfg, cfg.pickType(), true);
        } else {
            updateSlot(w, System.currentTimeMillis());
        }
        int col = LabelColors.resolve(this, store, "network");
        if (w.tv.getCurrentTextColor() != col)
            w.tv.setTextColor(col);
        if (w.slotW == 0) resetSlotExact(w);
        layoutWindows();
        if (entering)
            startShowHideAnimation(w, true,
                    store.labelAnimation("network"));
        ensureAutoAnimation(w);
    }

    Battery tick(boolean force) {
        // Display off + not charging: no polling at all. Screen/power
        // receivers wake us. Charging keeps a slow 60s session/alert tick.
        if (!screenOn && !force) {
            Battery idle = new Battery(this);
            notePlugState(idle);
            if (!effectivePlugged(idle)) {
                // Charge-only with screen off + unplugged past grace
                // has nothing left to monitor.
                if (chargeOnly && !shouldRunChargeOnly(store, idle))
                    stopSelf();
                return idle;
            }
            // Still in disconnect grace: wake once at expiry to decide.
            if (!idle.pluggedIn())
                scheduleTick(AutoMode.disconnectGraceRemainingMs(
                        false, disconnectSinceMs,
                        SystemClock.elapsedRealtime()) + 50, false);
        }
        store.loadModes();
        long nowMs = System.currentTimeMillis();
        // Screen-on counts in BOTH session types, fractionally, so the
        // first minute is not stuck at 0 (owner screenshot v1.7.0).
        {
            long last = store.getLong("screen_on_last", 0);
            long sessStart = store.getLong("sess_start_at", 0);
            if (last <= 0 || last < sessStart) last = Math.max(sessStart, nowMs - 5000);
            double add = Sessions.screenOnAddMinutes(last, nowMs, screenOn);
            if (add > 0) {
                float cur = Sessions.safeFloat(store, "sess_screen_on_min_f", -1f);
                if (cur < 0) cur = store.getLong("sess_screen_on_min", 0);
                float total = (float) (cur + add);
                store.prefs.edit().putFloat("sess_screen_on_min_f", total)
                        .putLong("sess_screen_on_min", Math.round(total))
                        .putLong("screen_on_last", nowMs).apply();
            } else if (!screenOn || nowMs - last >= 30000) {
                store.putLong("screen_on_last", nowMs);
            }
        }
        Battery b = new Battery(this);
        notePlugState(b);
        // Wake at disconnect-grace expiry even if the normal interval
        // is longer, so mode/notification/charge-only settle promptly.
        long graceLeft = AutoMode.disconnectGraceRemainingMs(
                b.pluggedIn(), disconnectSinceMs,
                SystemClock.elapsedRealtime());
        if (graceLeft > 0) scheduleTick(graceLeft + 50, false);
        long[] sessTok = DebugLog.profileStart();
        sessions.observeSession(b);
        sessions.observeDaily(b);
        sessions.seedTodayFromSession(b);
        DebugLog.profileEnd("sessions", sessTok);
        chargeOnly = !store.overlayOn();
        if (store.autoMode()) {
            long[] amTok = DebugLog.profileStart();
            autoSwitch(b);
            DebugLog.profileEnd("autoMode", amTok);
        }
        // ONE coalesced precise ensure for the whole tick, gated by
        // this Battery snapshot: visible precise labels of the final
        // mode plus PD/charger for the charging notification even if
        // the pd label is not in the overlay mode.
        Store.Mode cm = store.currentMode();
        // Root gating (v1.10.4): precise reads ONLY for a visible
        // precise label, or the charging notification while it is
        // actually posted. No precise label + no notification =
        // zero root reads. Notification-only reads are slow
        // (30s); visible-label reads use the mode interval with
        // per-category floors in Precise.
        boolean notifNeedsPrecise = b.pluggedIn() && screenOn
                && Precise.available(store)
                && store.getBool("charging_notification", true);
        java.util.Set<String> preciseExtra = notifNeedsPrecise
                ? new java.util.HashSet<>(java.util.Arrays.asList(
                        "pd_protocol", "charger_live")) : null;
        boolean overlayTick = !chargeOnly && (screenOn || force)
                && Settings.canDrawOverlays(this);
        if (overlayTick) {
            java.util.Set<String> wanted =
                    metrics.preciseWanted(cm, b);
            if (!wanted.isEmpty()) {
                Precise.noteReason("visible precise labels " + wanted);
                metrics.ensurePrecise(cm, b, preciseExtra);
            } else if (preciseExtra != null) {
                Precise.noteReason("charging notification only");
                Precise.ensure(this, store, preciseExtra, 30000, b);
            } else {
                Precise.noteReason("none: no precise label/notification");
            }
        } else if (preciseExtra != null) {
            Precise.noteReason("charging notification only");
            Precise.ensure(this, store, preciseExtra, 30000, b);
        }
        // overlay text. Permission revoked while running also
        // removes every window (previously showOverlay() only
        // cleared overlayWanted and stale labels stayed visible).
        if (!chargeOnly && Settings.canDrawOverlays(this)) {
            if (!overlayWanted) showOverlay();
            if (overlayWanted && (screenOn || force)) {
                rebuildOverlay(b, cm);
                // Throttled Power evidence (v1.9.5): overlay shown
                // vs live watts, tick interval and mode, so a stuck
                // label is diagnosable from one debug export.
                LabelWindow pw = windows.get("power");
                long nowElapsed = SystemClock.elapsedRealtime();
                if (pw != null && nowElapsed - lastPowerDebugMs >= 30000) {
                    lastPowerDebugMs = nowElapsed;
                    DebugLog.log("OVERLAY", "power shown='"
                            + pw.tv.getText() + "' liveW="
                            + Battery.trim(b.watts(), 2)
                            + " tickIntervalMs=" + cm.intervalMs
                            + " mode=" + cm.id);
                }
            }
        } else if (overlayWanted || !windows.isEmpty()) hideOverlay();
        ensureAutoCheckLoop();
        checkAlerts(b);
        updateNotification(b, force);
        updateLyricNotification(force);
        // Charge-only ends when the shared predicate says nothing is
        // left to monitor: settings all off (immediate, even plugged)
        // or unplugged past the brief-disconnect grace.
        if (chargeOnly && !shouldRunChargeOnly(store, b)
                && graceLeft == 0) stopSelf();
        return b;
    }
    /** Pure: auto mode must leave Charging when unplugged (owner:
     *  chip showed Charging · Auto while discharging). */
    static boolean shouldLeaveCharging(String type, boolean plugged,
                                       boolean auto) {
        return auto && "charging".equals(type) && !plugged;
    }
    private Boolean lastEffectivePlugged = null;
    /**
     * Auto mode mechanic (Phase 1):
     * - orientation / game / foreground-app triggers are debounced
     *   (AutoMode windows), charger disconnect has a 2s grace;
     * - every matching trigger is a candidate; Mode.priority wins,
     *   then built-in rank Gaming > Custom > sticky Charging >
     *   Landscape > Normal, so a landscape game stays Gaming and
     *   portrait returns Landscape -> Normal (or a still-valid
     *   previous mode, e.g. Charging while plugged);
     * - Charging is never forced: it only sticks while plugged after
     *   the prompt/manual choice, and leaves on unplug past grace;
     * - a manual pick while Auto is ON is an override: held until it
     *   expires (30 min) or the trigger signature changes.
     */
    /** Pure decision (JVM-testable): Auto must not override the
     *  temporary landscape-preview edit mode. The persisted
     *  landscape_adjust_prev flag alone is not enough: after
     *  process death it can be stale, so it only blocks while
     *  our UI is actually foreground (adjust in progress);
     *  MainActivity restores prev + clears it on startup. */
    static boolean autoBlockedByLandscapeAdjust(String prev,
                                                boolean uiForeground) {
        return uiForeground && prev != null && !prev.isEmpty();
    }
    private long lastAutoBlockLogMs = 0;

    /** Returns true when the mode actually switched. */
    private boolean autoSwitch(Battery b) {
        long now = SystemClock.elapsedRealtime();
        if (autoBlockedByLandscapeAdjust(
                store.getStr("landscape_adjust_prev", ""),
                appForeground())) {
            if (now - lastAutoBlockLogMs >= 30000) {
                lastAutoBlockLogMs = now;
                DebugLog.log("MODE",
                        "auto check skipped: landscape adjust");
            }
            return false;
        }
        Store.Mode current = store.currentMode();
        boolean rawLandscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        String rawFg = foregroundPackage();
        boolean rawGame = rawFg != null && isGame(rawFg);
        Boolean prevLandscape = orientationStable.stable();
        Boolean prevGame = gameStable.stable();
        boolean landscape = orientationStable.update(rawLandscape, now,
                AutoMode.ORIENTATION_DEBOUNCE_MS);
        boolean game = gameStable.update(rawGame, now, rawGame
                ? AutoMode.GAME_ENTER_DEBOUNCE_MS
                : AutoMode.GAME_EXIT_DEBOUNCE_MS);
        String fg = fgStable.update(rawFg, now, AutoMode.FG_DEBOUNCE_MS);
        boolean plugged = effectivePlugged(b);
        // Wake when a debounced trigger lands, not a full interval later.
        long wake = -1;
        for (AutoMode.Debouncer<?> d : new AutoMode.Debouncer<?>[]{
                orientationStable, gameStable, fgStable}) {
            long r = d.pendingRemainingMs(now);
            if (r >= 0 && (wake < 0 || r < wake)) wake = r;
        }
        if (wake >= 0) scheduleTick(wake + 50, false);
        if ((prevLandscape != null && prevLandscape != landscape)
                || (prevGame != null && prevGame != game)
                || (lastEffectivePlugged != null
                    && lastEffectivePlugged != plugged))
            DebugLog.log("MODE", "trigger landscape=" + landscape
                    + " game=" + game + " plugged=" + plugged
                    + " fg=" + fg);
        lastEffectivePlugged = plugged;

        java.util.List<String> matchingCustom = new ArrayList<>();
        java.util.List<AutoMode.Candidate> candidates = new ArrayList<>();
        int order = 0;
        for (Store.Mode m : store.modes) {
            if ("custom".equals(m.type)
                    && triggerMatches(m, b, fg, landscape, plugged)) {
                matchingCustom.add(m.id);
                candidates.add(new AutoMode.Candidate(m.id, m.priority,
                        AutoMode.RANK_CUSTOM, order,
                        "custom trigger " + m.trigger));
            }
            order++;
        }
        String sig = AutoMode.triggerSignature(landscape, plugged, game,
                matchingCustom);
        String verdict = AutoMode.overrideVerdict(
                System.currentTimeMillis(), store.autoOverrideUntil(),
                store.autoOverrideMode(), current.id,
                store.autoOverrideSig(), sig);
        if (AutoMode.OVERRIDE_ADOPT.equals(verdict)) {
            store.setAutoOverrideSig(sig);
            DebugLog.log("MODE", "override hold " + current.id
                    + " sig=" + sig);
            return false;
        }
        if (AutoMode.OVERRIDE_ACTIVE.equals(verdict)) return false;
        if (!AutoMode.OVERRIDE_NONE.equals(verdict)) {
            DebugLog.log("MODE", "override cleared (" + verdict + ") "
                    + store.autoOverrideMode() + " sig=" + sig);
            store.clearAutoOverride();
        }

        if (game) {
            Store.Mode gaming = store.byType("gaming");
            if ("gaming".equals(gaming.type))
                candidates.add(new AutoMode.Candidate(gaming.id,
                        gaming.priority, AutoMode.RANK_GAMING,
                        store.modes.indexOf(gaming), "game foreground"));
        }
        if ("charging".equals(current.type) && plugged)
            candidates.add(new AutoMode.Candidate(current.id,
                    current.priority, AutoMode.RANK_CHARGING_STICKY,
                    store.modes.indexOf(current), "charging sticky"));
        if (landscape) {
            Store.Mode land = store.byType("landscape");
            if ("landscape".equals(land.type))
                candidates.add(new AutoMode.Candidate(land.id,
                        land.priority, AutoMode.RANK_LANDSCAPE,
                        store.modes.indexOf(land), "landscape"));
        }
        AutoMode.Candidate best = AutoMode.pick(candidates);
        Store.Mode desired;
        String reason;
        if (best != null) {
            desired = store.byId(best.modeId);
            reason = best.reason + " priority=" + best.priority
                    + " rank=" + best.rank;
        } else {
            desired = fallbackMode(current, plugged);
            reason = "no trigger, return";
        }
        if (desired.id.equals(current.id)) return false;
        // Remember where we came from only when entering a triggered
        // mode; a return-to-previous must not overwrite its own target.
        if (best != null) setPrevious(current.id);
        store.setCurrentMode(desired.id);
        applyModeStyle();
        DebugLog.log("MODE", "switch " + current.id + " -> " + desired.id
                + " (auto, " + reason + ", sig=" + sig + ")");
        return true;
    }
    /** Where to land when no trigger matches: a still-valid previous
     *  mode (Normal, or Charging while plugged), else Normal. This is
     *  what returns Landscape -> Normal in portrait and leaves
     *  Charging on unplug, without resurrecting stale Gaming/
     *  Landscape/custom modes whose trigger is gone. */
    private Store.Mode fallbackMode(Store.Mode current, boolean plugged) {
        if ("normal".equals(current.type)) return current;
        Store.Mode prev = store.byId(previousModeId);
        if (!prev.id.equals(current.id)
                && ("normal".equals(prev.type)
                    || ("charging".equals(prev.type) && plugged)))
            return prev;
        return store.byType("normal");
    }
    private void setPrevious(String id) {
        if (id == null || id.equals(store.currentModeId())) return;
        previousModeId = id;
        store.putStr("previous_mode", id);
    }
    private boolean triggerMatches(Store.Mode m, Battery b, String fg,
                                   boolean landscape, boolean plugged) {
        switch (m.trigger) {
            case "app": return fg != null && fg.equals(m.triggerValue);
            case "landscape": return landscape;
            case "portrait": return !landscape;
            case "charger": return plugged;
            case "battery_below":
                try { return b.pct >= 0 && b.pct < Integer.parseInt(m.triggerValue.trim()); }
                catch (Exception e) { return false; }
            case "battery_above":
                try { return b.pct >= Integer.parseInt(m.triggerValue.trim()); }
                catch (Exception e) { return false; }
            default: return false; // manual
        }
    }
    // Foreground package + game-category lookups run OFF the main
    // thread (Phase 5): UsageStats query and PackageManager IPC
    // used to run inside every autoSwitch tick. Callers read the
    // cached value; a background refresh (throttled, single-flight)
    // updates it and schedules a tick when it changes, so debounce
    // timing still lands promptly.
    private volatile String fgCache;
    private volatile long fgCacheAt;
    private final java.util.concurrent.atomic.AtomicBoolean fgBusy =
            new java.util.concurrent.atomic.AtomicBoolean();
    private String foregroundPackage() {
        long nowMs = System.currentTimeMillis();
        if (nowMs - fgCacheAt >= 1000
                && fgBusy.compareAndSet(false, true)) {
            fgCacheAt = nowMs;
            if (!Exec.io(() -> {
                try {
                    String fg = queryForeground();
                    if (fg == null ? fgCache != null
                            : !fg.equals(fgCache)) {
                        fgCache = fg;
                        handler.post(() -> {
                            if (!destroyed) scheduleTick(0, false);
                        });
                    }
                } finally { fgBusy.set(false); }
            })) fgBusy.set(false);
        }
        return fgCache;
    }
    private String queryForeground() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
            if (usm == null) return null;
            long now = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60000, now);
            if (stats == null) return null;
            UsageStats best = null;
            for (UsageStats s : stats)
                if (best == null || s.getLastTimeUsed() > best.getLastTimeUsed()) best = s;
            if (best != null && now - best.getLastTimeUsed() < 15000) return best.getPackageName();
        } catch (Exception e) {
            DebugLog.error("usage stats", e);
        }
        return null;
    }
    private final Map<String, Boolean> gameCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private volatile String gameCacheList = null;
    private volatile java.util.Set<String> gamePackagesCache =
            java.util.Collections.emptySet();
    private boolean isGame(String pkg) {
        String list = store.getStr("game_packages", "");
        if (!list.equals(gameCacheList)) {
            gameCache.clear(); gameCacheList = list;
            java.util.Set<String> parsed = new java.util.HashSet<>();
            if (!list.trim().isEmpty())
                for (String p : list.split("[,\\s]+"))
                    if (!p.isEmpty()) parsed.add(p);
            gamePackagesCache = parsed;
        }
        if (gamePackagesCache.contains(pkg)) return true;
        Boolean cached = gameCache.get(pkg);
        if (cached != null) return cached;
        // Category lookup is PackageManager IPC: background it,
        // answer "not a game" until it lands, then re-tick.
        if (gameCache.putIfAbsent(pkg, false) == null) {
            if (!Exec.io(() -> {
                boolean result = false;
                try {
                    ApplicationInfo ai = getPackageManager()
                            .getApplicationInfo(pkg, 0);
                    result = Build.VERSION.SDK_INT >= 26
                            && ai.category
                                    == ApplicationInfo.CATEGORY_GAME;
                } catch (Exception ignored) {}
                gameCache.put(pkg, result);
                if (result) handler.post(() -> {
                    if (!destroyed) scheduleTick(0, false);
                });
            })) gameCache.remove(pkg);
        }
        return false;
    }

    // ---------- alerts ----------
    private void checkAlerts(Battery b) {
        if (!b.pluggedIn()) { noCurrentSince = 0; return; }
        if (store.getBool("alert80_on", true) && !store.getBool("alert80_fired", false)
                && b.pct >= 80) {
            store.putBool("alert80_fired", true);
            fireAlert("alert80", "Battery 80%", "Battery reached 80% while charging.");
        }
        double a = b.amps();
        boolean noCurrent = !Double.isNaN(a) && Math.abs(a) < 0.05;
        if (b.pct >= 100 && noCurrent) {
            if (noCurrentSince == 0) noCurrentSince = System.currentTimeMillis();
            if (System.currentTimeMillis() - noCurrentSince >= 60000
                    && store.getBool("alert_full_on", true)
                    && !store.getBool("alert_full_fired", false)) {
                store.putBool("alert_full_fired", true);
                fireAlert("alert_full", "Fully charged",
                        "Battery is 100% and no current is being drawn.");
            }
        } else noCurrentSince = 0;
    }
    private void fireAlert(String prefix, String title, String body) {
        if (store.getBool(prefix + "_notification", true)) {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                Notification n = new Notification.Builder(this, CH_ALERTS)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title).setContentText(body)
                        .setContentIntent(openAppIntent())
                        .setAutoCancel(true).build();
                try { nm.notify(prefix.hashCode(), n); }
                catch (Throwable t) { DebugLog.error("alert notify", t); }
            }
        }
        if (store.getBool(prefix + "_sound", true)) playAlertSound();
        if (store.getBool(prefix + "_vibration", true)) {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator())
                v.vibrate(VibrationEffect.createWaveform(
                        new long[]{0, 250, 120, 250}, -1));
        }
        if (store.getBool(prefix + "_flash", false) && !windows.isEmpty()) {
            for (LabelWindow w : windows.values()) w.tv.setTextColor(Theme.ACCENT);
            handler.postDelayed(() -> {
                // Restore ONLY the text colour (Phase 5): a full
                // applyModeStyle reset slots/relayout and could
                // disturb running animations for a colour flash.
                if (destroyed) return;
                for (LabelWindow w : windows.values())
                    w.tv.setTextColor(
                            LabelColors.resolve(this, store, w.id));
            }, 1200);
        }
    }
    private void stopAlertRingtone() {
        if (alertRingtone != null) {
            try { if (alertRingtone.isPlaying()) alertRingtone.stop(); }
            catch (Throwable ignored) {}
            alertRingtone = null;
        }
    }
    /** Guarded Uri.parse for a stored ringtone URI: only
     *  content/android.resource/file schemes are honoured; a
     *  corrupt or foreign-scheme value is logged and ignored
     *  (caller falls back to the default sound) instead of being
     *  silently swallowed or handed to RingtoneManager. */
    static Uri safeRingtoneUri(String uri) {
        if (uri == null || uri.isEmpty()) return null;
        try {
            Uri u = Uri.parse(uri);
            String scheme = u.getScheme();
            if ("content".equals(scheme)
                    || "android.resource".equals(scheme)
                    || "file".equals(scheme)) return u;
            DebugLog.log("ALERT", "ignoring alert sound uri scheme="
                    + scheme);
            return null;
        } catch (Exception e) {
            DebugLog.error("alert sound uri", e);
            return null;
        }
    }
    private void playAlertSound() {
        try {
            String uri = store.getStr("alert_sound_uri", "");
            if ("silent".equals(uri)) return;
            Uri u = uri.isEmpty() ? null : safeRingtoneUri(uri);
            if (u == null)
                u = RingtoneManager.getDefaultUri(
                        RingtoneManager.TYPE_NOTIFICATION);
            if (u == null) return;
            stopAlertRingtone(); // never overlap two alert sounds
            Ringtone r = RingtoneManager.getRingtone(this, u);
            if (r != null) { alertRingtone = r; r.play(); }
        } catch (Exception ignored) {}
    }

    // ---------- notification ----------
    private PendingIntent openAppIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    /** Charging: short title/collapsed text (fits, no truncation) +
     *  expanded BigText lines. Overlay-only: plain status line. */
    private NotificationText.Result chargingText(Battery b) {
        long added = Math.max(0, sessions.sessionMahDelta(b));
        double wh = added * Math.max(0, b.volts()) / 1000.0;
        return NotificationText.charging(b.pct, b.plugName(),
                Precise.value("pd_protocol"), Precise.value("charger_live"),
                b.volts(), b.amps(), b.watts(), b.tempC(),
                sessions.etaMinutes(b, 100), added, wh,
                Precise.value("adapter_name"), Precise.value("adapter_id"),
                Precise.value("adapter_max"),
                Sessions.startedText(sessions.sessionStartedAt()));
    }
    private boolean showCharging(Battery b) {
        return b.pluggedIn() && store.getBool("charging_notification", true);
    }
    /** One notification build + its dedupe key. chargingText() runs
     *  exactly once per snapshot; the key is recorded by the caller
     *  only after startForeground()/notify() actually succeeds. */
    static final class NotifSnapshot {
        final String key; final Notification notification;
        NotifSnapshot(String key, Notification notification) {
            this.key = key; this.notification = notification;
        }
    }
    private PendingIntent modeActionIntent(String action, int code) {
        Intent i = new Intent(this, OverlayService.class);
        i.setAction(action);
        if (Build.VERSION.SDK_INT >= 26)
            return PendingIntent.getForegroundService(this, code, i,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }
    /** Notification Prev/Next mode (v1.9.6): same manual-pick
     *  semantics as Home/Modes — Auto ON becomes a manual
     *  override (held until trigger change/expiry), Auto OFF is
     *  the manual lock. Overlay rebuilds instantly, notification
     *  reposts with the new mode, QS tile subtitle refreshes;
     *  open Home/Modes sync via the current_mode prefs listener. */
    private void cycleModeFromNotification(int dir) {
        store.loadModes();
        if (store.modes.isEmpty()) return;
        int cur = -1;
        for (int i = 0; i < store.modes.size(); i++)
            if (store.modes.get(i).id.equals(store.currentModeId())) cur = i;
        int next = NotificationText.cycleModeIndex(
                cur, store.modes.size(), dir);
        if (next < 0) return;
        Store.Mode m = store.modes.get(next);
        store.setCurrentMode(m.id);
        if (store.autoMode()) store.setAutoOverride(m.id);
        else store.clearAutoOverride();
        DebugLog.log("MODE", "notification cycle -> " + m.id
                + (store.autoMode() ? " (override)" : " (manual)"));
        applyModeNow(); // instant overlay, cached values first
        OverlayTileService.requestUpdate(this);
        lastNotifAt = 0; // bypass throttle: mode must show now
        updateNotification(new Battery(this), true);
    }
    /** Collapsed charging view (v1.9.8 fix, approved image):
     *  custom RemoteViews, no big internal icon, full-width
     *  fixed smaller fonts (13sp/11sp, no auto-size) so
     *  "PD PPS V A · W · temp · Max XW" fits fully — temp kept,
     *  no "Max 4…" truncation. Returns null on any failure; the
     *  caller then keeps the plain title/text notification, so
     *  an OEM RemoteViews problem degrades, never breaks. The
     *  builder's content title/text are always set too, keeping
     *  accessibility / fallback text identical. */
    private RemoteViews chargingCollapsedView(String title,
                                              String detail) {
        try {
            RemoteViews rv = new RemoteViews(getPackageName(),
                    R.layout.notif_charging_collapsed);
            rv.setTextViewText(R.id.notif_title, title);
            rv.setTextViewText(R.id.notif_detail, detail);
            rv.setContentDescription(R.id.notif_root,
                    title + ". " + detail);
            return rv;
        } catch (Throwable t) {
            DebugLog.error("notif custom collapsed", t);
            return null;
        }
    }
    private NotifSnapshot buildNotificationSnapshot(Battery b) {
        Notification.Builder nb;
        String key;
        Store.Mode mode = store.currentMode();
        if (showCharging(b)) {
            NotificationText.Result r = chargingText(b);
            key = "C|" + mode.id + "|" + r.key();
            // Title carries the mode, as in the approved image:
            // "99% · Charging · 5.9W · Charging mode".
            String fullTitle = r.title + " \u00b7 " + mode.name + " mode";
            nb = new Notification.Builder(this, CH_CHARGING)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
                    .setContentTitle(fullTitle)
                    .setContentText(r.collapsed)
                    .setSubText(mode.name + " mode")
                    .setStyle(new Notification.BigTextStyle()
                            .bigText("Mode: " + mode.name
                                    + " (Prev/Next mode below)\n"
                                    + r.bigText())
                            .setBigContentTitle(r.title));
            // Expanded BigText + Prev/Next actions unchanged;
            // only the collapsed form is the custom small-font
            // view. Null = safe fallback to plain title/text.
            RemoteViews collapsed =
                    chargingCollapsedView(fullTitle, r.collapsed);
            if (collapsed != null) nb.setCustomContentView(collapsed);
        } else {
            String text = store.overlayOn()
                    ? "Overlay on \u00b7 " + store.currentMode().name + " mode"
                    : "Monitoring battery";
            key = "O|ModernOverlayInfo New UI|" + text;
            nb = new Notification.Builder(this, CH_OVERLAY)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_low_battery)
                    .setContentTitle("ModernOverlayInfo New UI")
                    .setSubText(mode.name + " mode")
                    .setContentText(text);
        }
        // Mode changeable from the notification itself (v1.9.6),
        // in charging and overlay-only forms alike.
        nb.addAction(new Notification.Action.Builder(null,
                "Prev mode", modeActionIntent(ACTION_MODE_PREV, 3001))
                .build());
        nb.addAction(new Notification.Action.Builder(null,
                "Next mode", modeActionIntent(ACTION_MODE_NEXT, 3002))
                .build());
        // Normal mode: hidden on lock screen, still in shade
        // after unlock (VISIBILITY_SECRET). Other modes public.
        nb.setVisibility(NotificationText.lockScreenVisibility(mode.type)
                == 0 ? Notification.VISIBILITY_SECRET
                     : Notification.VISIBILITY_PUBLIC);
        return new NotifSnapshot(key, nb
                .setContentIntent(openAppIntent())
                .setOngoing(true).setShowWhen(false)
                .setOnlyAlertOnce(true).build());
    }
    // ---------- lyric notification (v1.8.1) ----------
    // Only while a lyric is actually displaying: song, current
    // line, source, Previous/Next lyric for wrong timing. No
    // lyric = no lyric notification (normal notifications only).
    private String lastLyricNotifKey = null;
    private String lyricNotifOverride = "";
    private PendingIntent lyricActionIntent(String action, int code) {
        Intent i = new Intent(this, OverlayService.class);
        i.setAction(action);
        // Foreground-service PendingIntent: tapping prev/next must be
        // allowed to start this service in the foreground.
        if (Build.VERSION.SDK_INT >= 26)
            return PendingIntent.getForegroundService(this, code, i,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }
    void cancelLyricNotification() {
        lyricNotifOverride = "";
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return; // key kept: a later call retries
        try {
            nm.cancel(NOTIF_LYRIC_ID);
            lastLyricNotifKey = null; // only after cancel succeeded
        } catch (Throwable ignored) {}
    }
    void updateLyricNotification(boolean force) {
        Lyrics.NotifInfo info = null;
        if (Lyrics.masterOn(store) && store.overlayOn() && !chargeOnly
                && !frontCameraInUse
                && store.currentMode().allLabels().contains("lyrics"))
            info = Lyrics.notificationInfo(this, store);
        updateLyricNotification(force, info);
    }
    void updateLyricNotification(boolean force,
                                 Lyrics.NotifInfo info) {
        try {
            if (info == null) {
                if (lastLyricNotifKey != null) cancelLyricNotification();
                return;
            }
            String key = info.key + "|" + lyricNotifOverride;
            if (!force && key.equals(lastLyricNotifKey)) return;
            String line = lyricNotifOverride.isEmpty()
                    ? info.line : lyricNotifOverride;
            String big = info.line
                    + (info.source.isEmpty() ? ""
                       : "\nSource: " + info.source)
                    + "\nWrong timing? Previous / Next lyric "
                    + "selects another lyric for this song.";
            Notification n = new Notification.Builder(this, CH_LYRICS)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(info.song)
                    .setContentText(line.replace("\n", " \u00b7 "))
                    .setSubText(info.source.isEmpty()
                            ? "Lyrics" : info.source)
                    .setStyle(new Notification.BigTextStyle()
                            .bigText(big)
                            .setBigContentTitle(info.song))
                    .addAction(new Notification.Action.Builder(null,
                            "Previous lyric",
                            lyricActionIntent(ACTION_LYRIC_PREV, 2001))
                            .build())
                    .addAction(new Notification.Action.Builder(null,
                            "Next lyric",
                            lyricActionIntent(ACTION_LYRIC_NEXT, 2002))
                            .build())
                    .setContentIntent(openAppIntent())
                    .setOngoing(true).setShowWhen(false)
                    .setOnlyAlertOnce(true).build();
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return; // dedupe key not recorded
            nm.notify(NOTIF_LYRIC_ID, n);
            lastLyricNotifKey = key; // only after notify() succeeded
        } catch (Throwable t) {
            DebugLog.error("lyric notification", t);
        }
    }
    private void updateNotification(Battery b, boolean force) {
        long[] tok = DebugLog.profileStart();
        try { updateNotificationInner(b, force); }
        finally { DebugLog.profileEnd("notification", tok); }
    }
    private void updateNotificationInner(Battery b, boolean force) {
        if (destroyed) return;
        // Brief disconnect: keep the charging notification as-is
        // during the grace instead of flapping to the overlay text.
        if (!b.pluggedIn() && effectivePlugged(b)
                && lastNotifText != null
                && lastNotifText.startsWith("C|")) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifAt < 5000) {
            // Throttled: retry once when the window opens instead of
            // leaving stale text until some later tick.
            if (!notifRetryQueued) {
                notifRetryQueued = true;
                handler.postDelayed(() -> {
                    notifRetryQueued = false;
                    if (!destroyed && !screenOn && !store.getBool(
                            "charging_notification", true))
                        DebugCounters.notifSkippedScreenOff
                                .incrementAndGet();
                    if (destroyed || (!screenOn && !store.getBool(
                            "charging_notification", true))) return;
                    updateNotification(new Battery(this), false);
                }, 5000 - (now - lastNotifAt) + 50);
            }
            return;
        }
        NotifSnapshot snap = buildNotificationSnapshot(b);
        // Unchanged text = no notify() wakeup/redraw at all.
        if (snap.key.equals(lastNotifText)) {
            DebugCounters.notifSuppressedSame.incrementAndGet();
            return;
        }
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return; // dedupe/throttle not recorded
        try {
            nm.notify(NOTIF_ID, snap.notification);
        } catch (Throwable t) {
            DebugLog.error("notify", t);
            return; // next tick retries with fresh text
        }
        DebugCounters.notifUpdates.incrementAndGet();
        // Recorded only after notify() succeeded.
        lastNotifText = snap.key;
        lastNotifAt = now;
    }

    /** Waves animate sequentially (broadcast), dish/slash
     *  still -- exactly the approved offline image. Runs only
     *  while the offline item is shown; stopped on hide/rotate. */
    private void startOfflineAnim() {
        // v1.10.15: infinite wave animator is frame-rate
        // invalidation; background shows the dish static
        // (phase<0 = all waves lit).
        if (!appForeground()) {
            stopOfflineAnim();
            if (offlineDish != null) offlineDish.phase = -1f;
            if (broadcastText != null) broadcastText.invalidate();
            return;
        }
        if (offlineAnim != null) return;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 3f);
        a.setDuration(1200);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(v -> {
            if (offlineDish != null)
                offlineDish.phase = (Float) v.getAnimatedValue();
            if (broadcastText != null) broadcastText.invalidate();
        });
        offlineAnim = a;
        a.start();
    }
    private void stopOfflineAnim() {
        if (offlineAnim != null) {
            offlineAnim.cancel(); offlineAnim = null;
        }
    }
    /** White line satellite dish + red slash + three waves,
     *  drawn to match the generated offline image. */
    static final class OfflineDishDrawable
            extends android.graphics.drawable.Drawable {
        float phase = 0f; // 0..3, one wave lights per step
        // Preallocated: draw() runs per animation frame.
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dishRect = new RectF();
        private final RectF waveRect = new RectF();
        private final Path standPath = new Path();
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            float cx = b.left + w * 0.42f, cy = b.top + h * 0.55f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(1.5f, w * 0.07f));
            p.setColor(Color.WHITE);
            // Dish crescent (open to upper right)
            dishRect.set(cx - w * 0.34f, cy - h * 0.34f,
                    cx + w * 0.22f, cy + h * 0.30f);
            c.drawArc(dishRect, 95, 185, false, p);
            // Stand triangle
            standPath.reset();
            standPath.moveTo(cx - w * 0.18f, cy + h * 0.20f);
            standPath.lineTo(cx - w * 0.34f, b.bottom - h * 0.04f);
            standPath.lineTo(cx + w * 0.02f, b.bottom - h * 0.04f);
            standPath.close();
            c.drawPath(standPath, p);
            // Feed arm + centre dot
            float fx = cx + w * 0.16f, fy = cy - h * 0.20f;
            c.drawLine(cx - w * 0.05f, cy + h * 0.02f, fx, fy, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(fx, fy, w * 0.045f, p);
            // Three waves, sequential broadcast fade
            p.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 3; i++) {
                float r = w * (0.16f + i * 0.15f);
                float d = Math.abs(phase - (i + 0.5f));
                int alpha = phase < 0 ? 220
                        : (int) (255 * Math.max(0.15f, 1f - d));
                p.setColor(Color.argb(alpha, 255, 255, 255));
                waveRect.set(fx - r, fy - r, fx + r, fy + r);
                c.drawArc(waveRect, -82, 100, false, p);
            }
            // Red slash over everything
            p.setColor(Color.rgb(235, 65, 85));
            p.setStrokeWidth(Math.max(2f, w * 0.09f));
            c.drawLine(b.left + w * 0.10f, b.top + h * 0.08f,
                    b.right - w * 0.06f, b.bottom - h * 0.10f, p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
