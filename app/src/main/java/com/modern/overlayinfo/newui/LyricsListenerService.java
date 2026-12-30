package com.modern.overlayinfo.newui;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Notification-access anchor for MediaSessionManager.getActiveSessions
 *  (lyrics label). Reads no notification content; the system requires a
 *  declared listener component before active media sessions are visible.
 *  Master OFF (v1.8.1): unbinds so no media-session listening at all;
 *  callbacks are also gated in case the system rebinds it. */
public class LyricsListenerService extends NotificationListenerService {
    // Written on the listener thread, read from UI/settings threads.
    private static volatile LyricsListenerService instance;

    @Override public void onListenerConnected() {
        instance = this;
        if (!Lyrics.masterOn(this)) {
            try { requestUnbind(); } catch (Throwable ignored) {}
        }
    }
    @Override public void onListenerDisconnected() {
        if (instance == this) instance = null;
    }
    /** Stop listening completely (master OFF). */
    static void unbind() {
        LyricsListenerService s = instance;
        if (s != null) {
            try { s.requestUnbind(); } catch (Throwable ignored) {}
        }
    }
    /** Resume listening (master ON). No-op without notification
     *  access granted by the user in system settings. */
    static void rebind(Context ctx) {
        if (ctx == null || !Lyrics.hasNotificationAccess(ctx)) return;
        try {
            requestRebind(new ComponentName(ctx,
                    LyricsListenerService.class));
        } catch (Throwable ignored) {}
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean refreshPending = false;
    private final Runnable refreshRun = () -> {
        refreshPending = false;
        DebugCounters.notifTriggeredRefresh.incrementAndGet();
        OverlayService.refreshNow();
    };
    /** Media notifications only: unrelated notifications must
     *  never wake the overlay (Phase 1 fix). Pure-ish gate. */
    static boolean isMediaNotification(Notification n) {
        return n != null && ((n.extras != null
                && n.extras.containsKey(
                        Notification.EXTRA_MEDIA_SESSION))
                || Notification.CATEGORY_TRANSPORT.equals(n.category));
    }
    private void onMediaNotification(StatusBarNotification sbn) {
        DebugCounters.notifTotal.incrementAndGet();
        if (!Lyrics.masterOn(this)) {
            DebugCounters.notifIgnoredOff.incrementAndGet();
            return; // zero lyric work OFF
        }
        if (sbn == null || !isMediaNotification(sbn.getNotification())) {
            DebugCounters.notifIgnoredNonMedia.incrementAndGet();
            return;
        }
        if (!OverlayService.lyricsListeningActive()) {
            DebugCounters.notifIgnoredInactive.incrementAndGet();
            return;
        }
        // Debounce bursts (track change posts several at once).
        if (refreshPending)
            DebugCounters.notifDebounced.incrementAndGet();
        refreshPending = true;
        handler.removeCallbacks(refreshRun);
        handler.postDelayed(refreshRun, 350);
    }
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        onMediaNotification(sbn); // song may have changed
    }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        onMediaNotification(sbn);
    }
}
