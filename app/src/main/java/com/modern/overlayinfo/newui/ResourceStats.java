package com.modern.overlayinfo.newui;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;

import java.util.Locale;

/** Background runtime + resource use for the debug log
 *  (owner v1.10.9): how long the app ran in background, CPU,
 *  RAM, threads, battery charge used. Honest values only:
 *  charge-counter delta when the phone reports it, otherwise
 *  "not reported" -- never estimated. Totals persist across
 *  process death (saved on every foreground/background flip). */
final class ResourceStats {
    private ResourceStats() {}

    private static final String PREFS = "modern_overlay_info";
    private static long processStartElapsed = elapsed();
    private static long elapsed() {
        // v1.10.11: was recursive elapsed() -> StackOverflow on
        // every call, burning CPU in every snapshot/flip.
        try { return SystemClock.elapsedRealtime(); }
        catch (Throwable t) { return System.currentTimeMillis(); }
    }
    /** Pure: signed charge delta -> honest used/charged label. */
    static String chargeDeltaLabel(String base, long usedMah) {
        return usedMah >= 0 ? base + "Used=" + usedMah + "mAh"
                : base + "Charged=" + (-usedMah) + "mAh";
    }
    private static long stateSinceElapsed = processStartElapsed;
    private static volatile boolean foreground = false;
    /** App UI foreground? (MainActivity resumed.) Overlay
     *  service reads this for the v1.10.15 background CPU
     *  policy; false until the UI first resumes. */
    static boolean isForeground() { return foreground; }
    private static boolean initialized = false;
    private static long fgMsTotal = 0, bgMsTotal = 0;
    private static int startChargeUah = Integer.MIN_VALUE;
    private static int bgStartChargeUah = Integer.MIN_VALUE;
    private static long lastCpuMs = -1, lastCpuAtElapsed = 0;
    // v1.10.14 background-only split (this process): CPU ms
    // and phone charge-counter delta accumulated per state, so
    // background cost is not mixed with foreground. Battery
    // charge is the WHOLE PHONE counter (labelled phone*),
    // CPU is this app process only.
    private static long stateStartCpuMs = -1;
    private static int stateStartChargeUah = Integer.MIN_VALUE;
    private static long bgCpuMs = 0, fgCpuMs = 0;
    private static long bgSpanMs = 0, fgSpanMs = 0;
    private static long bgPhoneUsedUah = 0, fgPhoneUsedUah = 0;
    private static boolean bgPhoneKnown = true, fgPhoneKnown = true;
    private static long cpuNowMs() {
        try { return Process.getElapsedCpuTime(); }
        catch (Throwable t) { return -1; }
    }
    /** Pure: fold one finished state span into its totals. */
    static long[] foldSpan(long cpuTotal, long spanTotal,
            long usedUahTotal, long cpuDelta, long spanMs,
            long usedUahDelta) {
        return new long[]{cpuTotal + Math.max(0, cpuDelta),
                spanTotal + Math.max(0, spanMs),
                usedUahTotal + usedUahDelta};
    }

    static synchronized void init(Context ctx) {
        if (initialized || ctx == null) return;
        initialized = true;
        try {
            SharedPreferences p = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            fgMsTotal = p.getLong("res_fg_ms", 0);
            bgMsTotal = p.getLong("res_bg_ms", 0);
            // Process died in background: credit the gap from
            // the saved wall-clock flip, capped at 7 days.
            long savedWall = p.getLong("res_state_wall", 0);
            boolean wasFg = p.getBoolean("res_foreground", false);
            long gap = System.currentTimeMillis() - savedWall;
            if (savedWall > 0 && gap > 0
                    && gap < 7L * 86400000L) {
                if (wasFg) fgMsTotal += gap; else bgMsTotal += gap;
            }
        } catch (Throwable ignored) {}
        startChargeUah = chargeCounterUah(ctx);
        stateStartChargeUah = startChargeUah;
        stateStartCpuMs = cpuNowMs();
        stateSinceElapsed = elapsed();
    }

    /** MainActivity onResume/onPause. Logs the flip with a
     *  resource snapshot so background cost is in the events. */
    static synchronized void setForeground(Context ctx, boolean fg) {
        init(ctx);
        if (fg == foreground && initialized) {
            persist(ctx); return; // no fake flip / double fold
        }
        long now = elapsed();
        long span = Math.max(0, now - stateSinceElapsed);
        if (foreground) fgMsTotal += span; else bgMsTotal += span;
        // Fold the finished span into background/foreground
        // CPU + phone-charge totals before flipping.
        long cpu = cpuNowMs();
        int charge = chargeCounterUah(ctx);
        long cpuDelta = (cpu >= 0 && stateStartCpuMs >= 0)
                ? cpu - stateStartCpuMs : 0;
        boolean chargeKnown = charge != Integer.MIN_VALUE
                && stateStartChargeUah != Integer.MIN_VALUE;
        long usedDelta = chargeKnown
                ? (long) stateStartChargeUah - charge : 0;
        if (foreground) {
            long[] f = foldSpan(fgCpuMs, fgSpanMs, fgPhoneUsedUah,
                    cpuDelta, span, usedDelta);
            fgCpuMs = f[0]; fgSpanMs = f[1]; fgPhoneUsedUah = f[2];
            // Transient unknown charge: skip that span's delta
            // (usedDelta=0) instead of latching unknown forever.
        } else {
            long[] f = foldSpan(bgCpuMs, bgSpanMs, bgPhoneUsedUah,
                    cpuDelta, span, usedDelta);
            bgCpuMs = f[0]; bgSpanMs = f[1]; bgPhoneUsedUah = f[2];
            // Transient unknown: skip delta, do not latch.
        }
        foreground = fg;
        stateSinceElapsed = now;
        stateStartCpuMs = cpu;
        stateStartChargeUah = charge;
        if (!fg) bgStartChargeUah = chargeCounterUah(ctx);
        persist(ctx);
        DebugLog.log("SYSTEM", "resources " + (fg
                ? "foreground" : "background") + " " + snapshot(ctx));
    }

    private static void persist(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("res_fg_ms", fgMsTotal)
                    .putLong("res_bg_ms", bgMsTotal)
                    .putLong("res_state_wall",
                            System.currentTimeMillis())
                    .putBoolean("res_foreground", foreground)
                    .apply();
        } catch (Throwable ignored) {}
    }

    static int chargeCounterUah(Context ctx) {
        try {
            BatteryManager bm = (BatteryManager)
                    ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return Integer.MIN_VALUE;
            int v = bm.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            return v == Integer.MIN_VALUE ? Integer.MIN_VALUE : v;
        } catch (Throwable t) { return Integer.MIN_VALUE; }
    }

    /** Pure duration text: 45s, 12m 30s, 3h 05m, 2d 4h. */
    static String fmtDuration(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s < 60) return s + "s";
        long m = s / 60;
        if (m < 60) return m + "m " + (s % 60) + "s";
        long h = m / 60;
        if (h < 24) return h + "h "
                + String.format(Locale.US, "%02dm", m % 60);
        return (h / 24) + "d " + (h % 24) + "h";
    }
    /** Pure CPU percent of one core. */
    static double cpuPct(long cpuMs, long wallMs) {
        if (wallMs <= 0 || cpuMs < 0) return 0;
        return 100.0 * cpuMs / wallMs;
    }

    static synchronized String snapshot(Context ctx) {
        init(ctx);
        long now = elapsed();
        long span = Math.max(0, now - stateSinceElapsed);
        long fg = fgMsTotal + (foreground ? span : 0);
        long bg = bgMsTotal + (foreground ? 0 : span);
        long uptime = Math.max(0, now - processStartElapsed);
        long cpuMs; try { cpuMs = Process.getElapsedCpuTime(); } catch (Throwable t) { cpuMs = 0; }
        double cpuSinceStart = cpuPct(cpuMs, uptime);
        String cpuRecent = "";
        if (lastCpuMs >= 0 && now > lastCpuAtElapsed) {
            cpuRecent = String.format(Locale.US,
                    " cpuRecent=%.1f%%",
                    cpuPct(cpuMs - lastCpuMs,
                            now - lastCpuAtElapsed));
        }
        lastCpuMs = cpuMs; lastCpuAtElapsed = now;
        String ram = "ram=?";
        try {
            Debug.MemoryInfo mi = new Debug.MemoryInfo();
            Debug.getMemoryInfo(mi);
            Runtime rt = Runtime.getRuntime();
            long heapUsed = (rt.totalMemory() - rt.freeMemory())
                    / 1048576;
            ram = "pss=" + (mi.getTotalPss() / 1024) + "MB"
                    + " native=" + (mi.nativePss / 1024) + "MB"
                    + " java=" + (mi.dalvikPss / 1024) + "MB"
                    + " other=" + (mi.otherPss / 1024) + "MB"
                    + " heap=" + heapUsed + "/"
                    + (rt.maxMemory() / 1048576) + "MB";
        } catch (Throwable ignored) {}
        int charge = ctx == null ? Integer.MIN_VALUE
                : chargeCounterUah(ctx);
        String batt;
        if (charge == Integer.MIN_VALUE
                || startChargeUah == Integer.MIN_VALUE) {
            batt = "batteryCharge=not reported";
        } else {
            // Positive = charge used since process start.
            batt = chargeDeltaLabel("batterySinceStart",
                    (startChargeUah - charge) / 1000);
            if (!foreground
                    && bgStartChargeUah != Integer.MIN_VALUE)
                batt += " " + chargeDeltaLabel(
                        "batteryThisBackground",
                        (bgStartChargeUah - charge) / 1000);
        }
        String level = "";
        try {
            Intent bi = ctx.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bi != null) {
                int lv = bi.getIntExtra(
                        BatteryManager.EXTRA_LEVEL, -1);
                int sc = bi.getIntExtra(
                        BatteryManager.EXTRA_SCALE, 100);
                int st = bi.getIntExtra(
                        BatteryManager.EXTRA_STATUS, -1);
                if (lv >= 0 && sc > 0)
                    level = " battery=" + (lv * 100 / sc) + "%"
                            + (st == BatteryManager
                                    .BATTERY_STATUS_CHARGING
                                    || st == BatteryManager
                                    .BATTERY_STATUS_FULL
                                    ? " charging" : " discharging");
            }
        } catch (Throwable ignored) {}
        // Current span folded in virtually (no mutation), so a
        // background snapshot already includes this stint.
        long curCpuDelta = (cpuMs >= 0 && stateStartCpuMs >= 0)
                ? Math.max(0, cpuMs - stateStartCpuMs) : 0;
        boolean curChargeKnown = charge != Integer.MIN_VALUE
                && stateStartChargeUah != Integer.MIN_VALUE;
        long curUsedUah = curChargeKnown
                ? (long) stateStartChargeUah - charge : 0;
        long bgCpu = bgCpuMs + (foreground ? 0 : curCpuDelta);
        long bgSpan = bgSpanMs + (foreground ? 0 : span);
        long fgCpu = fgCpuMs + (foreground ? curCpuDelta : 0);
        long fgSpan = fgSpanMs + (foreground ? span : 0);
        String bgBatt = (bgPhoneKnown
                && (foreground || curChargeKnown))
                ? chargeDeltaLabel("phoneBatteryBackground",
                        (bgPhoneUsedUah
                                + (foreground ? 0 : curUsedUah)) / 1000)
                : "phoneBatteryBackground=not reported";
        String fgBatt = (fgPhoneKnown
                && (!foreground || curChargeKnown))
                ? chargeDeltaLabel("phoneBatteryForeground",
                        (fgPhoneUsedUah
                                + (foreground ? curUsedUah : 0)) / 1000)
                : "phoneBatteryForeground=not reported";
        String split = String.format(Locale.US,
                " backgroundCpu=%s backgroundCpuAvg=%.2f%%"
                + " backgroundTime=%s foregroundCpu=%s"
                + " foregroundCpuAvg=%.2f%% foregroundTime=%s",
                fmtDuration(bgCpu), cpuPct(bgCpu, bgSpan),
                fmtDuration(bgSpan), fmtDuration(fgCpu),
                cpuPct(fgCpu, fgSpan), fmtDuration(fgSpan))
                + " " + bgBatt + " " + fgBatt;
        return "state=" + (foreground ? "foreground" : "background")
                + " stateFor=" + fmtDuration(span)
                + " processUptime=" + fmtDuration(uptime)
                + " foregroundLifetimeTotal=" + fmtDuration(fg)
                + " backgroundLifetimeTotal=" + fmtDuration(bg)
                + String.format(Locale.US,
                        " cpuTime=%s cpuAvg=%.2f%%",
                        fmtDuration(cpuMs), cpuSinceStart)
                + cpuRecent
                + " " + ram
                + " threads=" + Thread.activeCount()
                + " " + batt + level + split;
    }
}
