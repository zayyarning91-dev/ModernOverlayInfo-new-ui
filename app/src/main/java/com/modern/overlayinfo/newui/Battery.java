package com.modern.overlayinfo.newui;

import android.app.ActivityManager;
import android.content.*;
import android.net.TrafficStats;
import android.os.*;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.WindowManager;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Battery snapshot + metric values. Honest values only; precise labels handled by caller. */
final class Battery {
    final Context ctx;
    int pct = -1, tempTenths = 0, voltageMv = 0, plugged = 0, status = 0, cycles = -1;
    long currentUa = Long.MIN_VALUE, chargeCounterUah = Long.MIN_VALUE;
    boolean present = true;

    Battery(Context c) { ctx = c.getApplicationContext(); refresh(); }

    void refresh() {
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i != null) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            tempTenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            present = i.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true);
            if (Build.VERSION.SDK_INT >= 34)
                cycles = i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
        }
        BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            chargeCounterUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            if (pct < 0) {
                long cap = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap > 0 && cap <= 100) pct = (int) cap;
            }
        }
    }

    boolean pluggedIn() { return plugged != 0; }
    boolean charging() { return status == BatteryManager.BATTERY_STATUS_CHARGING; }
    double volts() { return voltageMv / 1000.0; }
    /** Signed amps: positive charging, negative discharging. NaN if unknown. */
    double amps() {
        if (currentUa == Long.MIN_VALUE) return Double.NaN;
        double a = currentUa / 1_000_000.0;
        // Trust the signed reading (plugged-in can still net-discharge).
        // Only force sign when status is unambiguous charging/discharging
        // and the device reports magnitude with the wrong sign.
        if (charging() && a < 0) a = -a;
        if (!pluggedIn() && a > 0) a = -a;
        return a;
    }
    double watts() {
        double a = amps();
        if (Double.isNaN(a) || voltageMv <= 0) return Double.NaN;
        return volts() * a;
    }
    double tempC() { return tempTenths / 10.0; }
    long chargeCounterMah() {
        return chargeCounterUah == Long.MIN_VALUE ? Long.MIN_VALUE : chargeCounterUah / 1000;
    }
    String plugName() {
        switch (plugged) {
            case BatteryManager.BATTERY_PLUGGED_AC: return "AC";
            case BatteryManager.BATTERY_PLUGGED_USB: return "USB";
            case BatteryManager.BATTERY_PLUGGED_WIRELESS: return "Wireless";
            case BatteryManager.BATTERY_PLUGGED_DOCK: return "Dock";
            default: return pluggedIn() ? "AC" : "Battery";
        }
    }
    boolean bypass() {
        double a = amps();
        return pluggedIn() && !Double.isNaN(a) && Math.abs(a) < 0.05 && pct >= 0 && pct < 100;
    }

    // ---- formatting ----
    static String trim(double v, int decimals) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "--";
        String s = String.format(Locale.US, "%." + decimals + "f", v);
        if (s.contains(".")) {
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') end--;
            if (end > 0 && s.charAt(end - 1) == '.') end--;
            s = s.substring(0, end);
        }
        if ("-0".equals(s)) s = "0";
        return s;
    }
    String voltAmp() {
        double a = amps();
        if (Double.isNaN(a) || voltageMv == 0) return "--V--A";
        return trim(volts(), 2) + "V-" + trim(Math.abs(a), 2) + "A";
    }
    String power() {
        double w = watts();
        if (Double.isNaN(w)) return "--W";
        return trim(w, 1) + "W";
    }
    /** With a real Shizuku PD contract: Charging = AC (PD PPS 11V 5A · 55W).
     *  Without it: battery-side values, labelled Battery — never faked. */
    String chargingLine() {
        if (!pluggedIn()) return "Discharging";
        String pd = Precise.pd();
        if (pd != null && (pd.startsWith("PD") || pd.startsWith("Charger")))
            return "Charging = " + plugName() + " (" + pd + ")";
        double a = amps(), w = watts();
        String inner = (Double.isNaN(a) ? "Battery --" : "Battery " + trim(volts(), 2) + "V-"
                + trim(Math.abs(a), 2) + "A · " + trim(Math.abs(w), 1) + "W");
        return "Charging = " + plugName() + " · " + inner;
    }
    String genericProtocol() {
        if (!pluggedIn()) return "Not charging";
        if (plugged == BatteryManager.BATTERY_PLUGGED_USB) return "USB";
        if (plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS) return "Wireless";
        return "AC (battery-side)";
    }

    // ---- network (cached rate so preview/row/overlay agree) ----
    private static long lastRx = -1, lastTx = -1, lastNetAt = 0;
    private static String lastNet = "↓0B/s ↑0B/s";
    private static String lastNetCombined = "0B/s";
    private static double lastNetTotalBps = 0;
    /** Network label visibility: shown only at/above 30KB/s total
     *  (30720 B/s), hidden below it (owner spec v1.10.23). The
     *  exact HIDDEN/SHOWN sampling state machine lives in
     *  NetworkStateMachine + OverlayService.networkFastLoop:
     *  hidden probes wait 3s then sample a true 1s delta, shown
     *  checks every 1s and hides immediately below threshold
     *  (no hide debounce). */
    static final double NETWORK_SHOW_ABOVE_BPS =
            NetworkStateMachine.THRESHOLD_BPS;
    static boolean networkVisible(double totalBps) {
        return NetworkStateMachine.atOrAboveThreshold(totalBps);
    }
    static boolean networkVisible(double totalBps, int thresholdKbs) {
        return NetworkStateMachine.atOrAboveThreshold(totalBps,
                NetworkStateMachine.thresholdBps(thresholdKbs));
    }
    // Published state-machine result for the mode tick / preview:
    // the tick must neither sample TrafficStats for the network
    // label nor second-guess visibility, or it would average the
    // true 1s value and fight the state machine. The loop owns
    // its own baseline snapshots; editor rows may still sample
    // Battery.network() separately without disturbing it.
    private static volatile boolean networkMachineShown = false;
    private static volatile String networkMachineSplit = "↓0B/s ↑0B/s";
    private static volatile String networkMachineCombined = "0B/s";
    private static volatile double networkMachineBps = 0;
    static void publishNetworkMachine(boolean shown, double rxBps,
            double txBps) {
        networkMachineShown = shown;
        networkMachineBps = rxBps + txBps;
        networkMachineSplit = "↓" + rate(rxBps) + " ↑" + rate(txBps);
        networkMachineCombined = rate(rxBps + txBps);
    }
    static void clearNetworkMachine() {
        networkMachineShown = false;
        networkMachineBps = 0;
    }
    static boolean networkMachineShown() { return networkMachineShown; }
    static String networkMachineText(boolean combine) {
        return combine ? networkMachineCombined : networkMachineSplit;
    }
    static double networkMachineBps() { return networkMachineBps; }
    private static long lastTrafficCheckAt = 0;
    /** Only a real sleep/screen-off gap resets the baseline. The
     *  old 10s cutoff fired on almost every 10s background tick
     *  (real intervals 10025-10280ms), wiping speed to 0. */
    static final long NETWORK_STALE_MS = 60000;
    /** Pure network rate from two TrafficStats samples. reset=true
     *  when there is no usable baseline (first sample or >60s gap):
     *  caller re-baselines and reports 0 for that sample only. */
    static final class NetworkRate {
        final double rxBps, txBps, totalBps; final boolean reset;
        NetworkRate(double rxBps, double txBps, boolean reset) {
            this.rxBps = rxBps; this.txBps = txBps;
            this.totalBps = rxBps + txBps; this.reset = reset;
        }
    }
    static NetworkRate computeNetworkRate(long lastRx, long lastTx,
            long lastAtMs, long rx, long tx, long nowMs) {
        if (lastRx < 0 || nowMs - lastAtMs > NETWORK_STALE_MS)
            return new NetworkRate(0, 0, true);
        double dt = (nowMs - lastAtMs) / 1000.0;
        if (dt <= 0) return new NetworkRate(0, 0, true);
        return new NetworkRate(Math.max(0, rx - lastRx) / dt,
                Math.max(0, tx - lastTx) / dt, false);
    }
    static double networkTotalBps() { network(false); return lastNetTotalBps; }
    static String network() { return network(false); }
    static String network(boolean combine) {
        long now = SystemClock.elapsedRealtime();
        // One TrafficStats IPC per 900ms window, however many
        // labels/rows ask inside it.
        if (lastRx >= 0 && now - lastTrafficCheckAt < 900)
            return combine ? lastNetCombined : lastNet;
        lastTrafficCheckAt = now;
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        if (rx < 0 || tx < 0) return combine ? lastNetCombined : lastNet;
        NetworkRate r = computeNetworkRate(lastRx, lastTx, lastNetAt,
                rx, tx, now);
        if (r.reset) {
            lastRx = rx; lastTx = tx; lastNetAt = now;
            lastNetTotalBps = 0;
        } else if (now - lastNetAt >= 900) {
            lastNet = "↓" + rate(r.rxBps) + " ↑" + rate(r.txBps);
            lastNetCombined = rate(r.totalBps);
            lastNetTotalBps = r.totalBps;
            lastRx = rx; lastTx = tx; lastNetAt = now;
        }
        return combine ? lastNetCombined : lastNet;
    }
    static String rate(double bps) {
        if (bps < 1024) return Math.round(bps) + "B/s";
        if (bps < 1024 * 1024) return trim(bps / 1024, bps < 10240 ? 1 : 0) + "KB/s";
        return trim(bps / 1048576, 1) + "MB/s";
    }

    // ---- system metrics ----
    // Phase 5: /proc/stat, cpufreq sysfs and StatFs are read OFF
    // the main thread (Exec.io, single-flight, throttled). The
    // label getters return the last sampled value immediately;
    // "--" only until the first background sample lands.
    private static volatile String cpuPctCache = "--%";
    private static volatile String cpuFreqCache = "--GHz";
    private static volatile String storageCache = "--GB free";
    private static volatile long cpuSampleAt, freqSampleAt,
            storageSampleAt;
    private static final java.util.concurrent.atomic.AtomicBoolean
            cpuBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean
            freqBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean
            storageBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private static long[] lastCpu; // io thread only

    static String cpuPct() {
        long now = SystemClock.elapsedRealtime();
        if (now - cpuSampleAt >= 900
                && cpuBusy.compareAndSet(false, true)) {
            cpuSampleAt = now;
            if (!Exec.io(() -> {
                try { cpuPctCache = sampleCpuPct(); }
                finally { cpuBusy.set(false); }
            })) cpuBusy.set(false);
        }
        return cpuPctCache;
    }
    private static String sampleCpuPct() {
        try {
            long[] cur = readCpu();
            if (cur == null) return "--%";
            if (lastCpu == null) { lastCpu = cur; return cpuPctCache; }
            long idle = cur[0] - lastCpu[0], total = cur[1] - lastCpu[1];
            lastCpu = cur;
            if (total <= 0) return cpuPctCache;
            long pct = Math.round(100.0 * (total - idle) / total);
            return "" + Math.max(0, Math.min(100, pct)) + "%";
        } catch (Exception e) { return "--%"; }
    }
    private static long[] readCpu() throws Exception {
        String line;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/stat"))) {
            line = r.readLine();
        }
        if (line == null || !line.startsWith("cpu ")) return null;
        String[] p = line.trim().split("\\s+");
        long idle = Long.parseLong(p[4]) + (p.length > 5 ? Long.parseLong(p[5]) : 0);
        long total = 0;
        for (int i = 1; i < p.length; i++) total += Long.parseLong(p[i]);
        return new long[]{idle, total};
    }
    static String cpuFreq() {
        long now = SystemClock.elapsedRealtime();
        if (now - freqSampleAt >= 900
                && freqBusy.compareAndSet(false, true)) {
            freqSampleAt = now;
            if (!Exec.io(() -> {
                try { cpuFreqCache = sampleCpuFreq(); }
                finally { freqBusy.set(false); }
            })) freqBusy.set(false);
        }
        return cpuFreqCache;
    }
    private static String sampleCpuFreq() {
        int cores = Runtime.getRuntime().availableProcessors();
        long max = 0;
        for (int i = 0; i < cores; i++) {
            try (BufferedReader r = new BufferedReader(new FileReader(
                        "/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq"))) {
                String s = r.readLine();
                if (s != null) max = Math.max(max, Long.parseLong(s.trim()));
            } catch (Exception ignored) {}
        }
        if (max == 0) return "--GHz";
        return trim(max / 1_000_000.0, 2) + "GHz";
    }
    static String storageFree() {
        long now = SystemClock.elapsedRealtime();
        if (now - storageSampleAt >= 30000
                && storageBusy.compareAndSet(false, true)) {
            storageSampleAt = now;
            if (!Exec.io(() -> {
                try {
                    StatFs fs = new StatFs(
                            Environment.getDataDirectory().getPath());
                    storageCache = trim(fs.getAvailableBytes()
                            / 1073741824.0, 1) + "GB free";
                } catch (Exception ignored) {
                } finally { storageBusy.set(false); }
            })) storageBusy.set(false);
        }
        return storageCache;
    }
    String ram() {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return "--GB";
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        double totalGb = mi.totalMem / 1073741824.0;
        double freeGb = mi.availMem / 1073741824.0;
        return trim(totalGb - freeGb, 1) + "/" + Math.round(totalGb) + "GB";
    }
    static String uptime() {
        long s = SystemClock.elapsedRealtime() / 1000;
        long h = s / 3600, m = (s % 3600) / 60;
        return h + "h " + String.format(Locale.US, "%02dm", m);
    }
    String thermalStatus() {
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return "Thermal --";
            int st = pm.getCurrentThermalStatus();
            String[] names = {"None", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown"};
            return "Thermal " + (st >= 0 && st < names.length ? names[st] : st);
        }
        return "Thermal --";
    }
    String refreshRate() {
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(
                    Context.DISPLAY_SERVICE);
            Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (d != null) return Math.round(d.getRefreshRate()) + "Hz";
        } catch (Exception ignored) {}
        try { // fallback for odd OEM DisplayManager behaviour
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null || wm.getDefaultDisplay() == null) return "--Hz";
            return Math.round(wm.getDefaultDisplay().getRefreshRate()) + "Hz";
        } catch (Exception e) { return "--Hz"; }
    }
    static String timeNow() { return TimeFormat.formatNow(TimeFormat.H24); }
    static String timeNow(String format) {
        return TimeFormat.formatNow(format);
    }
    private static String cachedDate = "";
    private static int cachedDateKey = -1;
    /** Date changes once a day: format once, reuse every tick
     *  (owner v1.10.12 -- no per-tick date work). */
    static String dateNow() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int key = c.get(java.util.Calendar.YEAR) * 1000
                + c.get(java.util.Calendar.DAY_OF_YEAR);
        if (key != cachedDateKey) {
            cachedDateKey = key;
            cachedDate = "[ " + new SimpleDateFormat("EEE d MMM",
                    Locale.US).format(c.getTime()) + " ]";
        }
        return cachedDate;
    }
    static String duration(long minutes) {
        if (minutes < 0) return "--";
        if (minutes < 60) return minutes + " min";
        return (minutes / 60) + "h " + String.format(Locale.US, "%02dm", minutes % 60);
    }
}
