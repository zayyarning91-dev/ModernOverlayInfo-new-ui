package com.modern.overlayinfo.newui;

import android.content.*;
import android.content.pm.PackageManager;
import rikka.shizuku.Shizuku;

/** Shizuku status/grant integration + master ON/OFF (Modes switch).
 *  granted() is the raw binder+permission state; the master switch is
 *  Store.shizukuEnabled() and gates every precise read. */
final class ShizukuHelper {
    static final String PKG = "moe.shizuku.privileged.api";

    // PackageManager IPC off the main thread (Phase 5): status
    // text reads the cached value; a throttled background refresh
    // keeps it current. installedSync is for background callers
    // that need the real answer before showing a dialog.
    private static volatile boolean installedCache;
    private static volatile boolean installedKnown;
    private static volatile long installedAt;
    private static volatile Runnable installedChangeListener;
    static void setInstalledChangeListener(Runnable r) {
        installedChangeListener = r;
    }
    private static final java.util.concurrent.atomic.AtomicBoolean
            installedBusy =
            new java.util.concurrent.atomic.AtomicBoolean();
    static boolean installed(Context c) {
        long now = System.currentTimeMillis();
        // Throttle only after the first result lands: advancing
        // installedAt before completion made the first call
        // report a stale "Not installed" for 30s.
        boolean due = !installedKnown
                || now - installedAt >= 30000;
        if (due && installedBusy.compareAndSet(false, true)) {
            final Context app = c.getApplicationContext();
            if (!Exec.io(() -> {
                try {
                    boolean v = installedSync(app);
                    boolean changed = !installedKnown
                            || v != installedCache;
                    installedCache = v;
                    installedKnown = true;
                    installedAt = System.currentTimeMillis();
                    Runnable r = installedChangeListener;
                    if (changed && r != null)
                        new android.os.Handler(
                                android.os.Looper.getMainLooper())
                                .post(r);
                } finally { installedBusy.set(false); }
            })) installedBusy.set(false);
        }
        return installedCache;
    }
    static boolean installedSync(Context c) {
        try { c.getPackageManager().getPackageInfo(PKG, 0); return true; }
        catch (Exception e) { return false; }
    }
    static boolean ping() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }
    static boolean granted() {
        try {
            return ping() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) { return false; }
    }
    static void sync(Store store) { store.putBool("shizuku_granted", granted()); }
    static String statusText(Context c) { return statusText(c, null); }
    static String statusText(Context c, Store store) {
        if (store != null && !store.shizukuEnabled()) return "Off";
        if (granted()) return "Connected";
        if (ping()) return "Running · tap to grant";
        if (installed(c)) return "Installed · not running";
        return "Not installed";
    }
}
