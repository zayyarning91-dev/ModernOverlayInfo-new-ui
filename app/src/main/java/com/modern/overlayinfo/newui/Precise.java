package com.modern.overlayinfo.newui;

import android.content.*;
import android.os.*;
import java.util.*;
import rikka.shizuku.Shizuku;

/** Real precise extraction via Root (su, preferred when granted) or
 *  Shizuku shell-uid UserService (ShellService).
 *  Sources: /sys/class/power_supply/* (charger-side V/A, usb_type/charge_type),
 *  /sys/class/typec/*, dumpsys battery + dumpsys usb, thermal zones,
 *  kgsl GPU busy/freq, dumpsys gfxinfo framestats for the foreground app.
 *  Values are cached, throttled, and only fetched when a precise label is
 *  displayed (or a diagnostics test is tapped). Nothing is estimated:
 *  missing data stays empty and the label hides. */
final class Precise {
    // Hoisted patterns (Phase 3): compiled once, not per parse/line.
    private static final java.util.regex.Pattern P_VENDOR_V =
            java.util.regex.Pattern.compile(
                "(?:vbus[_ ]?voltage|charger[_ ]?voltage[_ ]?now|input[_ ]?voltage[_ ]?now|vbusVoltage)\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+)?)",
                java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern P_VENDOR_A =
            java.util.regex.Pattern.compile(
                "(?:vbus[_ ]?current|charger[_ ]?current[_ ]?now|input[_ ]?current[_ ]?now|vbusCurrent)\\s*[:=]\\s*(-?[0-9]+(?:\\.[0-9]+)?)",
                java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern P_ZTE_TIME =
            java.util.regex.Pattern.compile(
                "^(\\d{2})-(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2})");
    private static final java.util.regex.Pattern P_ZTE_V =
            java.util.regex.Pattern.compile("\\bV=(\\d+)\\s*mV");
    private static final java.util.regex.Pattern P_ZTE_A =
            java.util.regex.Pattern.compile("\\bC=(\\d+)\\s*mA");
    private static final java.util.regex.Pattern P_PPS_APDO =
            java.util.regex.Pattern.compile(
            "(?i)(pps|apdo)[^\\n]{0,24}?(\\d+(?:\\.\\d+)?)\\s*(?:-|~|\\.\\.)\\s*(\\d+(?:\\.\\d+)?)\\s*v[^0-9\\n]{0,12}(\\d+(?:\\.\\d+)?)\\s*a");
    private static final java.util.regex.Pattern P_FIXED_PDO =
            java.util.regex.Pattern.compile(
            "(?i)(?<![0-9.])(5|9|12|15|20)\\s*v[^0-9\\n]{0,12}([0-9]+(?:\\.[0-9]+)?)\\s*a");
    private static final java.util.regex.Pattern P_QC =
            java.util.regex.Pattern.compile(
                "(?i)\\bQC\\s*([0-9]+(?:\\.[0-9]+)?\\+?|quick charge\\s*[0-9.]+\\+?)");
    private static final java.util.regex.Pattern P_ADAPTER_NAME =
            java.util.regex.Pattern.compile(
                    "(?i)(?:manufacturer|vendor_name|product_name|model_name|product)\\s*[:=]\\s*(.+)");
    private static final java.util.regex.Pattern P_ADAPTER_ID =
            java.util.regex.Pattern.compile(
                    "(?i)(?:vid|vendor_id|vendor)\\s*[:=]\\s*(0x[0-9a-f]+|[0-9a-f]{4})[^\\n]*?(?:pid|product_id|product)\\s*[:=]\\s*(0x[0-9a-f]+|[0-9a-f]{4})");
    private static final java.util.Map<String, java.util.regex.Pattern>
            PROTO_PATTERNS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, String> CACHE = new HashMap<>();
    // Immutable snapshots for lock-free value() (Phase 3): the
    // main thread never holds Precise.class lock or does Binder
    // IPC per label per tick.
    private static volatile Map<String, String> snapshot =
            java.util.Collections.emptyMap();
    private static volatile Map<String, String> lastGoodSnapshot =
            java.util.Collections.emptyMap();
    private static volatile long[] snapCatOkAt = new long[4]; // CAT_COUNT
    private static volatile long[] snapCatGoodAt = new long[4]; // CAT_COUNT
    private static volatile long snapLastOk = 0, snapLastGoodAt = 0;
    private static volatile boolean cachedRootUsable = false;
    private static volatile boolean cachedShizukuGranted = false;
    private static volatile long accessCacheAt = 0;
    private static final java.util.concurrent.atomic.AtomicBoolean
            accessRefreshing =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** Publish CACHE/LAST_GOOD/timestamps as immutable snapshots.
     *  Caller holds Precise.class lock (or is in a synchronized
     *  method). */
    private static void publishSnapshotLocked() {
        snapshot = java.util.Collections.unmodifiableMap(
                new HashMap<>(CACHE));
        lastGoodSnapshot = java.util.Collections.unmodifiableMap(
                new HashMap<>(LAST_GOOD));
        snapCatOkAt = catOkAt.clone();
        snapCatGoodAt = catGoodAt.clone();
        snapLastOk = lastOk; snapLastGoodAt = lastGoodAt;
    }
    static void noteRootUsable(boolean usable) {
        cachedRootUsable = usable;
        accessCacheAt = System.currentTimeMillis();
    }
    static void noteShizukuGranted(boolean granted) {
        cachedShizukuGranted = granted;
        accessCacheAt = System.currentTimeMillis();
    }
    /** Throttled background refresh of cached access flags. */
    private static void refreshAccessCacheAsync() {
        long now = System.currentTimeMillis();
        if (now - accessCacheAt < 5000) return;
        if (!accessRefreshing.compareAndSet(false, true)) return;
        if (!Exec.io(() -> {
            try {
                DebugCounters.preciseAccessRefreshes
                        .incrementAndGet();
                boolean prevRoot = cachedRootUsable;
                boolean prevShizuku = cachedShizukuGranted;
                boolean newRoot =
                        RootHelper.usableFromPrefs(ctxRef);
                boolean newShizuku =
                        masterEnabled && ShizukuHelper.granted();
                cachedRootUsable = newRoot;
                cachedShizukuGranted = newShizuku;
                accessCacheAt = System.currentTimeMillis();
                // Only notify on a real access change (else this
                // wakes the overlay every 5s, bypassing the 10s
                // background policy), and on the main thread:
                // onUpdate touches UI views directly.
                if (newRoot != prevRoot || newShizuku != prevShizuku) {
                    DebugCounters.preciseAccessChanges
                            .incrementAndGet();
                    Runnable r = onUpdate;
                    if (r != null) {
                        DebugCounters.preciseAccessNotifies
                                .incrementAndGet();
                        new Handler(Looper.getMainLooper()).post(r);
                    }
                }
            } finally { accessRefreshing.set(false); }
        })) accessRefreshing.set(false);
    }
    /** Pure: mask bits whose category produced at least one
     *  fresh key in this parse (retained/hysteresis values do
     *  not count). */
    static int parsedMaskFor(Map<String, String> fresh, int mask) {
        int out = 0;
        if (fresh == null) return 0;
        for (String k : fresh.keySet()) {
            int m = maskFor(java.util.Collections.singleton(k));
            out |= (m & mask);
        }
        return out;
    }
    // Flashing hysteresis (v1.6.1): last good values survive transient
    // fetch failure / one missing parse / trim, up to 60s, instead of
    // precise labels hide->show flashing every fetch cycle.
    private static final Map<String, String> LAST_GOOD = new HashMap<>();
    private static final Map<String, Integer> MISS = new HashMap<>();
    private static long lastGoodAt = 0;
    static final long HYSTERESIS_MS = 60000;
    private static long lastFetch = 0, lastOk = 0;
    private static boolean fetching = false, bound = false, pendingDeep = false;
    // v1.5.6 deep-refresh fix. Owner bug: copy after Refresh still ended
    // "(deep sources: tap Refresh…)" — deep request was silently DROPPED
    // when a light periodic fetch was in flight, and a later light fetch
    // overwrote the deep report. Now: deep queues behind light, deep
    // sections are retained and merged into every later light report,
    // and loading/error/timeout are explicit in sheet + copy.
    private static boolean fetchingDeep = false, queuedDeep = false;
    private static int fetchGen = 0;
    private static String deepState = "idle"; // idle|loading|ok|error
    private static String deepError = "", deepTail = "";
    private static IBinder binder;
    private static String diag = "not read yet";
    private static String lastReport = "";
    private static String pdSource = "";
    private static String chargerLiveSource = "";
    private static String lastSource = "Shizuku"; // Root | Shizuku
    private static String rootStatusLine = "";
    private static boolean queuedRoot = false;
    private static boolean rootAutoChecked = false;
    // v1.6.4 fast reading: needs mask, coalesced queue, charger-max
    // (dumpsys battery) 30s cache, learned thermal zone paths,
    // per-section timing from TM markers.
    private static int lastMask = 0, fetchingMask = 0, queuedMask = 0,
            pendingMask = ShellService.NEED_ALL;
    // Phase 3: per-category freshness. Each category (charger /
    // thermal / gpu / fps) has its own attempt + ok + last-good
    // timestamps and cadence floor, so e.g. a fresh charger fetch
    // no longer makes stale FPS look fresh, and thermal is not
    // re-read every charger cycle. Hottest counts as thermal.
    static final int CAT_CHARGER = 0, CAT_THERMAL = 1, CAT_GPU = 2,
            CAT_FPS = 3, CAT_COUNT = 4;
    private static final long[] catAttemptAt = new long[4]; // CAT_COUNT
    private static final long[] catOkAt = new long[4]; // CAT_COUNT
    private static final long[] catGoodAt = new long[4]; // CAT_COUNT
    private static String fetchingSource = ""; // Root | Shizuku
    private static int bindGen = 0, pendingGen = 0, rootUiGen = 0;
    private static Shizuku.UserServiceArgs boundArgs;
    private static ServiceConnection boundConn;

    static int categoryOfMaskBit(int bit) {
        if (bit == ShellService.NEED_CHARGER) return CAT_CHARGER;
        if (bit == ShellService.NEED_THERMAL
                || bit == ShellService.NEED_HOTTEST) return CAT_THERMAL;
        if (bit == ShellService.NEED_GPU) return CAT_GPU;
        if (bit == ShellService.NEED_FPS) return CAT_FPS;
        return -1;
    }
    static int categoryOfLabel(String id) {
        if (id == null) return -1;
        int m = maskFor(java.util.Collections.singleton(id));
        if ((m & ShellService.NEED_CHARGER) != 0) return CAT_CHARGER;
        if ((m & ShellService.NEED_THERMAL) != 0) return CAT_THERMAL;
        if ((m & ShellService.NEED_GPU) != 0) return CAT_GPU;
        if ((m & ShellService.NEED_FPS) != 0) return CAT_FPS;
        return -1;
    }
    /** Cadence floor per category (v1.10.4, owner: root reads
     *  too frequent): charger 10s, thermal 15s, gpu/fps 5s; a
     *  longer caller interval (mode/notification) always wins.
     *  minAge 0 = forced (deep/test only). */
    static long cadenceMs(int cat, long minAgeMs) {
        if (minAgeMs <= 0) return 0;
        long floor = cat == CAT_CHARGER ? 10000
                : cat == CAT_THERMAL ? 15000 : 5000;
        return Math.max(minAgeMs, floor);
    }
    private static String lastReason = "";
    private static long lastReasonLogAt = 0;
    /** Why precise data is (or is not) being read; logged on
     *  change / at most once a minute so the debug log proves
     *  zero root reads when no precise label needs them. */
    static void noteReason(String reason) {
        long now = System.currentTimeMillis();
        if (!reason.equals(lastReason)
                || now - lastReasonLogAt >= 60000) {
            lastReason = reason; lastReasonLogAt = now;
            DebugLog.log("ROOT", "precise gate: " + reason
                    + " fetches=" + DebugLog.fetchCount());
        }
    }
    /** Pure: which bits of mask are stale at now, given per-category
     *  last-attempt times. Fresh categories are dropped from the
     *  fetch instead of being re-read with the stale ones. */
    static int staleMask(int mask, long[] attemptAt, long now,
                         long minAgeMs) {
        if (minAgeMs <= 0) return mask;
        int out = 0;
        int[] bits = {ShellService.NEED_CHARGER,
                ShellService.NEED_THERMAL | ShellService.NEED_HOTTEST,
                ShellService.NEED_GPU, ShellService.NEED_FPS};
        for (int cat = 0; cat < CAT_COUNT; cat++) {
            int want = mask & bits[cat];
            if (want == 0) continue;
            long at = attemptAt == null || cat >= attemptAt.length
                    ? 0 : attemptAt[cat];
            if (now - at >= cadenceMs(cat, minAgeMs)) out |= want;
        }
        return out;
    }
    /** Pure generation check: a completion may apply only while it
     *  is still the current generation. */
    static boolean genCurrent(int gen, int current) {
        return gen != 0 && gen == current;
    }
    private static void markAttemptLocked(int mask, long now) {
        for (int cat = 0; cat < CAT_COUNT; cat++)
            if ((mask & (cat == CAT_CHARGER ? ShellService.NEED_CHARGER
                    : cat == CAT_THERMAL
                            ? ShellService.NEED_THERMAL
                                    | ShellService.NEED_HOTTEST
                    : cat == CAT_GPU ? ShellService.NEED_GPU
                    : ShellService.NEED_FPS)) != 0)
                catAttemptAt[cat] = now;
    }
    private static void markOkLocked(int mask, long now) {
        for (int cat = 0; cat < CAT_COUNT; cat++)
            if ((mask & (cat == CAT_CHARGER ? ShellService.NEED_CHARGER
                    : cat == CAT_THERMAL
                            ? ShellService.NEED_THERMAL
                                    | ShellService.NEED_HOTTEST
                    : cat == CAT_GPU ? ShellService.NEED_GPU
                    : ShellService.NEED_FPS)) != 0) {
                catOkAt[cat] = now; catGoodAt[cat] = now;
            }
    }
    private static String battCache = ""; private static long battCacheAt = 0;
    static final long BATT_CACHE_MS = 30000;
    private static final java.util.Set<String> zonePaths =
            new java.util.LinkedHashSet<>();
    private static String lastTiming = "";
    static synchronized String lastTiming() { return lastTiming; }
    // Last FPS frame-source diagnostic (pkg, gfxinfo rows/parsed/
    // reject, SurfaceFlinger layer/rows/parsed/reject, chosen
    // source). Shown in the precise report + PRECISE debug line so
    // a stuck "Reading..." FPS row is explainable from the log.
    private static String lastFrameDiag = "";
    static synchronized String lastFrameDiag() { return lastFrameDiag; }
    static String frameDiagForTest() { return lastFrameDiag; }
    static int maskFor(Collection<String> ids) {
        int m = 0;
        if (ids == null) return 0;
        for (String id : ids) {
            if ("pd_protocol".equals(id) || "charger_live".equals(id)
                    || id.startsWith("adapter_") || "actual_full_mah".equals(id))
                m |= ShellService.NEED_CHARGER;
            else if ("cpu_temp".equals(id) || "gpu_temp".equals(id)
                    || "skin_temp".equals(id)) m |= ShellService.NEED_THERMAL;
            else if ("hottest_zone".equals(id))
                m |= ShellService.NEED_THERMAL | ShellService.NEED_HOTTEST;
            else if ("gpu".equals(id)) m |= ShellService.NEED_GPU;
            else if ("fps".equals(id) || "frametime".equals(id)
                    || "low1".equals(id)) m |= ShellService.NEED_FPS;
        }
        return m;
    }
    static int coalesceMask(int queued, int add) { return queued | add; }
    static String maskNames(int m) {
        StringBuilder sb = new StringBuilder();
        if ((m & ShellService.NEED_CHARGER) != 0) sb.append("charger ");
        if ((m & ShellService.NEED_THERMAL) != 0) sb.append("thermal ");
        if ((m & ShellService.NEED_HOTTEST) != 0) sb.append("hottest ");
        if ((m & ShellService.NEED_GPU) != 0) sb.append("gpu ");
        if ((m & ShellService.NEED_FPS) != 0) sb.append("fps ");
        return sb.toString().trim();
    }
    private static synchronized boolean includeBatt(int mask, boolean deep) {
        return deep || ((mask & ShellService.NEED_CHARGER) != 0
                && System.currentTimeMillis() - battCacheAt > BATT_CACHE_MS);
    }
    private static synchronized String zoneCsv(int mask) {
        if ((mask & ShellService.NEED_HOTTEST) != 0 || zonePaths.isEmpty())
            return "";
        StringBuilder sb = new StringBuilder();
        for (String z : zonePaths) {
            if (sb.length() > 0) sb.append(',');
            sb.append(z);
        }
        return sb.toString();
    }
    static Runnable onUpdate; // UI/overlay refresh hook
    // Master Shizuku switch (Settings ACCESS): OFF = no Shizuku calls,
    // precise values read as empty so labels hide. Default ON.
    private static volatile boolean masterEnabled = true;
    static void setMasterEnabled(boolean on) {
        masterEnabled = on;
        if (!on) {
            // OFF: unbind the shell-uid UserService (it must not stay
            // bound while Shizuku is disabled) and invalidate any
            // in-flight Shizuku fetch so its late reply is dropped.
            // A granted Root source keeps precise labels alive.
            unbindShizuku("disabled");
            if (!RootHelper.usableFromPrefs(ctxRef))
                synchronized (Precise.class) {
                    CACHE.clear(); LAST_GOOD.clear(); lastOk = 0; publishSnapshotLocked(); diag = "Shizuku off"; lastReport = ""; pdSource = ""; chargerLiveSource = "";
                    deepState = "idle"; deepError = ""; deepTail = ""; queuedDeep = false; queuedRoot = false;
                }
        }
    }

    /** Unbind the Shizuku UserService (remove=true destroys the
     *  shell process). Bumps bind+fetch generations first so a late
     *  connect/reply from the old binding can never fetch or apply.
     *  A root fetch in flight is left alone unless invalidateAll. */
    static void unbindShizuku(String why) { unbindShizuku(why, false); }
    private static void unbindShizuku(String why, boolean invalidateAll) {
        Shizuku.UserServiceArgs args; ServiceConnection conn;
        synchronized (Precise.class) {
            bindGen++;
            if (invalidateAll || "Shizuku".equals(fetchingSource)) {
                fetchGen++; fetching = false; fetchingDeep = false;
                fetchingSource = ""; queuedDeep = false; queuedMask = 0;
                if ("loading".equals(deepState)) {
                    deepState = "idle"; deepError = "";
                }
            }
            args = boundArgs; conn = boundConn;
            boundArgs = null; boundConn = null;
            binder = null; bound = false;
        }
        if (args != null && conn != null) {
            try { Shizuku.unbindUserService(args, conn, true); }
            catch (Throwable ignored) {}
            DebugLog.log("SHIZUKU", "unbound (" + why + ")");
        }
    }

    /** Overlay service destroyed: unbind Shizuku and invalidate any
     *  in-flight fetch (root or shell) so nothing applies into a
     *  destroyed service. Next ensure/test rebinds on demand. */
    static void onServiceDestroyed() {
        unbindShizuku("service destroyed", true);
        synchronized (Precise.class) {
            queuedRoot = false; pendingDeep = false;
        }
    }
    static synchronized String sourceText() { return lastSource; }
    static boolean available(Store store) {
        return RootHelper.usable(store)
                || (store != null && store.shizukuEnabled() && ShizukuHelper.granted());
    }
    static boolean masterEnabled() { return masterEnabled; }
    /** Background trim: drop cached strings; binder is re-used/re-bound on demand. */
    static synchronized void trim() {
        // v1.6.1 flashing fix: trim used to clear CACHE, so every
        // background trim hid precise labels until the next root fetch
        // landed seconds later (visible status-bar flashing). Keep the
        // last good values; only drop bulky report text.
        lastReport = ""; deepTail = ""; deepError = "";
        battCache = ""; battCacheAt = 0;
        if ("loading".equals(deepState)) { deepState = "idle"; }
        DebugLog.log("PRECISE", "trim (cache kept, hysteresis)");
    }

    /** One connection per bind, capturing its bind generation: a
     *  late connect after bind-timeout / disable / destroy is
     *  unbound at once and never starts a fetch. */
    private static ServiceConnection newConn(final int gen,
            final Shizuku.UserServiceArgs args) {
        return new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n,
                                                     IBinder b) {
                boolean stale;
                synchronized (Precise.class) {
                    stale = !genCurrent(gen, bindGen) || !masterEnabled;
                    if (!stale) { binder = b; bound = true; }
                }
                if (stale) {
                    try { Shizuku.unbindUserService(args, this, true); }
                    catch (Throwable ignored) {}
                    DebugLog.log("SHIZUKU",
                            "late connect ignored + unbound");
                    return;
                }
                fetchNow(pendingDeep, pendingMask, pendingGen);
            }
            @Override public void onServiceDisconnected(ComponentName n) {
                synchronized (Precise.class) {
                    if (!genCurrent(gen, bindGen)) return;
                    binder = null; bound = false;
                    // Invalidate the in-flight fetch: its transact
                    // reply (if any) must not apply after disconnect.
                    if ("Shizuku".equals(fetchingSource)) {
                        fetchGen++; fetching = false;
                        fetchingDeep = false; fetchingSource = "";
                    }
                    DebugLog.log("SHIZUKU",
                            "binder disconnected (cache kept)");
                    if ("loading".equals(deepState)) {
                        deepState = "error";
                        deepError = "service disconnected";
                    }
                }
            }
        };
    }

    /** Lock-free, no Binder IPC: reads immutable snapshots and
     *  cached access flags (refreshed throttled in background,
     *  on root record, and on Shizuku binder/permission events). */
    static String value(String id) {
        refreshAccessCacheAsync();
        boolean ok = cachedRootUsable
                || (masterEnabled && cachedShizukuGranted);
        if (!ok) return "";
        long now = System.currentTimeMillis();
        int cat = categoryOfLabel(id);
        long[] okAts = snapCatOkAt, goodAts = snapCatGoodAt;
        long okAt = cat >= 0 && cat < okAts.length && okAts[cat] > 0
                ? okAts[cat] : snapLastOk;
        long goodAt = cat >= 0 && cat < goodAts.length
                && goodAts[cat] > 0 ? goodAts[cat] : snapLastGoodAt;
        String v = snapshot.get(id);
        if (v != null && !v.isEmpty() && now - okAt <= HYSTERESIS_MS) return v;
        // Transient failure/missing: keep last good briefly, never flash.
        String g = lastGoodSnapshot.get(id);
        if (g != null && !g.isEmpty() && now - goodAt <= HYSTERESIS_MS) return g;
        DebugCounters.preciseValueCacheMisses.incrementAndGet();
        return "";
    }
    static String zonePathsForTest() {
        return String.join(",", zonePaths);
    }
    static synchronized Map<String,String> snapshotForTest() { return new HashMap<>(CACHE); }
    static String pd() { return value("pd_protocol"); }
    static synchronized String diagnostics(Store store) {
        if (store != null && !available(store)
                && !store.shizukuEnabled() && !store.rootEnabled())
            return "Shizuku/Root off";
        if (store != null && !available(store) && !store.shizukuEnabled())
            return "Shizuku off · Root " + RootHelper.statusText(store);
        if (!"not read yet".equals(diag)) return diag;
        String d = store == null ? "" : store.getStr("shizuku_diag", "");
        return d.isEmpty() ? diag : d;
    }

    /** Full sanitized diagnostic report for the reading-test sheet.
     *  Raw charger/typec/dumpsys lines only — no serials or identifiers. */
    static synchronized String diagnosticReport(Store store) {
        if (store != null && !available(store)
                && !store.shizukuEnabled() && !store.rootEnabled())
            return "Shizuku/Root off";
        if (store != null && !available(store) && !store.shizukuEnabled())
            return "Shizuku off · Root " + RootHelper.statusText(store)
                    + (RootHelper.errorText(store).isEmpty() ? ""
                            : " · " + RootHelper.errorText(store));
        if (lastReport.isEmpty())
            return diagnostics(store) + "\n\n" + deepStatusLine();
        return appendDeepStatus(lastReport);
    }
    static synchronized boolean deepLoading() { return "loading".equals(deepState); }
    static synchronized String deepStatusText() {
        if ("loading".equals(deepState)) return "Deep sources: loading…";
        if ("error".equals(deepState)) return "Deep sources: error · " + deepError;
        if ("ok".equals(deepState)) return "Deep sources: OK";
        return "Deep sources: not run yet";
    }
    private static String deepStatusLine() {
        if ("loading".equals(deepState))
            return "(deep sources: loading… wait, then Copy again)";
        if ("error".equals(deepState))
            return "(deep sources: ERROR · " + deepError + " · tap Refresh to retry)";
        if ("ok".equals(deepState)) return "(deep sources: OK)";
        return "(deep sources: not run yet · tap Refresh)";
    }
    private static String appendDeepStatus(String report) {
        // Retained deep sections already merged by buildReport; only add
        // a live loading/error line the stored report cannot know about.
        if ("loading".equals(deepState) && !report.contains("deep sources: loading"))
            return report + "\n\n" + deepStatusLine();
        if ("error".equals(deepState) && deepTail.isEmpty()
                && !report.contains("deep sources: ERROR"))
            return report + "\n\n" + deepStatusLine();
        return report;
    }
    // Test hooks: simulate queue/merge/order/error without a device.
    static synchronized void resetDeepForTest() {
        deepState = "idle"; deepError = ""; deepTail = ""; queuedDeep = false;
    }
    static synchronized void markDeepLoadingForTest() { deepState = "loading"; }
    static synchronized void markDeepErrorForTest(String e) {
        deepState = "error"; deepError = e;
    }
    /** Export-time data-honesty snapshot: source/tier metadata
     *  and numeric label values only, no identifiers. */
    static synchronized String debugHonesty(Store store) {
        long storedActual = store == null ? 0
                : store.getLong("actual_full_mah", 0);
        int design = store == null ? designMah()
                : store.designMah();
        StringBuilder sb = new StringBuilder();
        sb.append("rootEnabled=")
          .append(store != null && store.rootEnabled())
          .append(" rootStatus=")
          .append(store == null ? "-" : RootHelper.statusText(store))
          .append(" shizukuEnabled=")
          .append(store != null && store.shizukuEnabled())
          .append(" cachedRootUsable=").append(cachedRootUsable)
          .append(" cachedShizukuGranted=")
          .append(cachedShizukuGranted)
          .append(" lastSource=").append(lastSource)
          .append(" lastTiming=").append(lastTiming)
          .append(" lastReason=").append(lastReason).append('\n');
        sb.append("pd_protocol=").append(orDash(CACHE.get("pd_protocol")))
          .append(" pdSource=").append(pdSource).append('\n');
        sb.append("charger_live=")
          .append(orDash(CACHE.get("charger_live")))
          .append(" chargerLiveSource=")
          .append(chargerLiveSource).append('\n');
        sb.append("adapter_max=")
          .append(orDash(CACHE.get("adapter_max")))
          .append(" actual_full_mah=")
          .append(orDash(CACHE.get("actual_full_mah")))
          .append(" storedActualFullMah=").append(storedActual)
          .append(" actualFullValid=")
          .append(actualFullValid(storedActual, design))
          .append(" designMah=").append(design).append('\n');
        sb.append("cpu_temp=").append(orDash(CACHE.get("cpu_temp")))
          .append(" gpu_temp=").append(orDash(CACHE.get("gpu_temp")))
          .append(" skin_temp=").append(orDash(CACHE.get("skin_temp")))
          .append(" gpu=").append(orDash(CACHE.get("gpu")))
          .append(" fps=").append(orDash(CACHE.get("fps")))
          .append(" frametime=").append(orDash(CACHE.get("frametime")))
          .append(" low1=").append(orDash(CACHE.get("low1")));
        return sb.toString();
    }
    static synchronized String pdSource() { return pdSource; }
    static synchronized String chargerLiveSource() { return chargerLiveSource; }
    static synchronized String cached(String id) {
        String v = CACHE.get(id);
        return v == null ? "" : v;
    }

    /** Fetch if stale. needed = precise label IDs currently displayed.
     *  Root is preferred when granted; Shizuku is the fallback. */
    static void ensure(Context ctx, Store store, Collection<String> needed, long intervalMs) {
        ensure(ctx, store, needed, intervalMs, null);
    }
    /** Coalesced ensure with the caller's Battery snapshot, so a tick
     *  never re-reads battery state just to gate charger nodes. */
    static void ensure(Context ctx, Store store, Collection<String> needed,
                       long intervalMs, Battery snapshot) {
        int mask = maskFor(needed);
        if (mask == 0) return;
        // Charger labels hide unplugged: never fetch charger nodes then.
        try {
            boolean plugged = snapshot != null ? snapshot.pluggedIn()
                    : new Battery(ctx).pluggedIn();
            if (!plugged)
                mask &= ~ShellService.NEED_CHARGER;
        } catch (Throwable ignored) {}
        if (mask == 0) return;
        long minAge = Math.max(1000, intervalMs);
        if (RootHelper.usable(store)) {
            requestRoot(ctx, store, minAge, false, mask);
            return;
        }
        if (store != null && !store.shizukuEnabled()) {
            setMasterEnabled(false);
            return; // OFF: zero Shizuku calls, no root grant
        }
        masterEnabled = true;
        request(ctx, store, minAge, false, mask);
    }
    static void test(Context ctx, Store store) {
        if (RootHelper.usable(store)) {
            requestRoot(ctx, store, 0, true, ShellService.NEED_ALL);
            return;
        }
        if (store != null && !store.shizukuEnabled()) {
            setMasterEnabled(false);
            return;
        }
        masterEnabled = true;
        request(ctx, store, 0, true, ShellService.NEED_ALL);
    }

    /** Auto silent root re-check on app/service start (v1.6.3): only
     *  when a grant was previously recorded, once per process. Magisk/
     *  KernelSU remembers the grant so this shows no prompt; transient
     *  failure keeps the grant, explicit refusal clears it. */
    static void autoCheckRoot(Context ctx, Store store) {
        synchronized (Precise.class) {
            if (rootAutoChecked) return;
            rootAutoChecked = true;
        }
        if (ctx == null || store == null) return;
        ctxRef = ctx.getApplicationContext();
        if (!store.rootEnabled()) {
            DebugLog.log("ROOT", "auto check skipped: root mode OFF");
            return;
        }
        // v1.7.1: Root mode ON but hint lost ("not granted" subtitle)
        // still gets ONE silent recheck per process. Magisk/KernelSU
        // remembers a previous grant (no prompt); an explicit refusal
        // is recorded honestly by RootHelper.record.
        final int gen;
        synchronized (Precise.class) { gen = ++rootUiGen; }
        Exec.rootShell(() -> {
            RootHelper.Result r = RootHelper.silentCheck(store);
            synchronized (Precise.class) {
                // A newer root request supersedes this status line.
                if (!genCurrent(gen, rootUiGen)) return;
                rootStatusLine = "Root: " + RootHelper.statusText(store)
                        + (r.error.isEmpty() ? "" : " · " + r.error);
            }
            Runnable u = onUpdate;
            if (u != null) new Handler(Looper.getMainLooper()).post(u);
        });
    }

    /** Settings ACCESS tap: the ONLY initial su prompt. On grant the
     *  caller refreshes; periodic fetches then prefer root. */
    static void requestRootAccess(Context ctx, Store store, Runnable done) {
        ctxRef = ctx.getApplicationContext();
        final int gen;
        synchronized (Precise.class) { gen = ++rootUiGen; }
        boolean queued = Exec.rootShell(() -> {
            RootHelper.Result r = RootHelper.request(store);
            synchronized (Precise.class) {
                if (!genCurrent(gen, rootUiGen)) {
                    // Superseded: still run the caller's done hook.
                    if (done != null)
                        new Handler(Looper.getMainLooper()).post(done);
                    return;
                }
                rootStatusLine = "Root: " + RootHelper.statusText(store)
                        + (r.error.isEmpty() ? "" : " · " + r.error);
                diag = r.granted() ? "Root granted · reading…"
                        : "Root " + RootHelper.statusText(store)
                                + (r.error.isEmpty() ? "" : " · " + r.error);
            }
            if (done != null)
                new Handler(Looper.getMainLooper()).post(done);
            Runnable u = onUpdate;
            if (u != null) new Handler(Looper.getMainLooper()).post(u);
        });
        if (!queued && done != null)
            new Handler(Looper.getMainLooper()).post(done);
    }

    private static synchronized void requestRoot(Context ctx, Store store,
                                                 long minAgeMs, boolean deep,
                                                 int mask) {
        ctxRef = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        if (fetching) {
            // Coalesce: no overlap, no queue of duplicates; uncovered
            // categories run once immediately after this fetch.
            if (!deep) queuedMask = coalesceMask(queuedMask, mask);
            if (deep && !fetchingDeep) {
                queuedDeep = true; queuedRoot = true; pendingDeep = true;
                deepState = "loading"; deepError = "";
                Runnable r = onUpdate;
                if (r != null) new Handler(Looper.getMainLooper()).post(r);
            }
            return;
        }
        // Per-category freshness: fetch only stale categories.
        final int fetchMask = deep ? mask
                : staleMask(mask, catAttemptAt, now, minAgeMs);
        if (fetchMask == 0) return;
        mask = fetchMask;
        fetching = true; pendingDeep = deep; pendingMask = mask;
        fetchingMask = mask; lastMask = mask; fetchingSource = "Root";
        if (deep) { deepState = "loading"; deepError = ""; }
        lastFetch = now; markAttemptLocked(mask, now);
        final int gen = ++fetchGen; pendingGen = gen;
        fetchingDeep = deep;
        final long fetchStart = System.currentTimeMillis();
        boolean queued = Exec.rootShell(() -> {
            RootHelper.Result res = RootHelper.runFixed(deep, fetchMask,
                    includeBatt(fetchMask, deep), zoneCsv(fetchMask));
            long fetchMs = System.currentTimeMillis() - fetchStart;
            boolean fallback = false, runQueuedDeep = false;
            int runQueuedMask = 0;
            synchronized (Precise.class) {
                if (!genCurrent(gen, fetchGen)) return; // superseded/
                // destroyed/disabled: drop, state already reset there
                fetching = false; fetchingDeep = false;
                fetchingSource = "";
                RootHelper.record(store, res);
                rootStatusLine = "Root: " + RootHelper.statusText(store)
                        + (res.error.isEmpty() ? "" : " · " + res.error);
                if (res.granted() && (res.raw.contains("@@END@@")
                        || (deep && (res.raw.contains("@@PSERR@@")
                                || res.raw.contains("@@BATTPROP@@"))))) {
                    Map<String,String> beforeRoot = new HashMap<>(CACHE);
                    parse(res.raw, deep, "Root", fetchMask, battCache);
                    lastOk = System.currentTimeMillis();
                    DebugLog.fetch("Root", true, fetchMs,
                            "mask=" + maskNames(fetchMask) + " " + lastTiming
                            + " pd=" + orDash(CACHE.get("pd_protocol"))
                            + " charger " + orDash(CACHE.get("charger_live"))
                            + (beforeRoot.equals(CACHE) ? " unchanged" : " changed"));
                    diag = "OK " + new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                            .format(new Date(lastOk)) + " · Root"
                            + " · " + orDash(CACHE.get("pd_protocol"))
                            + " · CPU " + orDash(CACHE.get("cpu_temp"))
                            + " · GPU " + orDash(CACHE.get("gpu"))
                            + " · FPS " + orDash(CACHE.get("fps"));
                } else {
                    diag = "Root " + RootHelper.statusText(store)
                            + (res.error.isEmpty() ? "" : " · " + res.error);
                    if (deep && !(store.shizukuEnabled()
                            && ShizukuHelper.granted())) {
                        deepState = "error"; deepError = diag;
                    }
                    // Fallback to Shizuku when root is denied/no-su.
                    fallback = store.shizukuEnabled() && ShizukuHelper.granted();
                    DebugLog.fetch("Root", false, fetchMs, diag
                            + " (last good kept)");
                    // No CACHE.clear(): transient root failure must not
                    // hide precise labels (flashing). Hysteresis expires.
                }
                if (queuedDeep && !deep) {
                    queuedDeep = false; runQueuedDeep = true; queuedMask = 0;
                } else if (deep) { queuedDeep = false; queuedRoot = false; queuedMask = 0; }
                else {
                    runQueuedMask = queuedMask & ~fetchMask; queuedMask = 0;
                }
            }
            Runnable u = onUpdate;
            if (u != null) new Handler(Looper.getMainLooper()).post(u);
            if (fallback) {
                synchronized (Precise.class) { lastFetch = 0; }
                request(ctx, store, 0, deep, fetchMask);
            } else if (runQueuedDeep) {
                synchronized (Precise.class) { lastFetch = 0; }
                if (RootHelper.usable(store))
                    requestRoot(ctx, store, 0, true, ShellService.NEED_ALL);
                else request(ctx, store, 0, true, ShellService.NEED_ALL);
            } else if (runQueuedMask != 0) {
                synchronized (Precise.class) { lastFetch = 0; }
                if (RootHelper.usable(store))
                    requestRoot(ctx, store, 0, false, runQueuedMask);
                else request(ctx, store, 0, false, runQueuedMask);
            }
        });
        if (!queued) {
            fetching = false; fetchingDeep = false; fetchingSource = "";
            if (deep) { deepState = "error"; deepError = "busy"; }
            diag = "root fetch busy";
        }
    }

    private static synchronized void request(Context ctx, Store store, long minAgeMs, boolean deep, int mask) {
        if (store != null && !store.shizukuEnabled()) {
            setMasterEnabled(false);
            diag = "Shizuku off";
            return;
        }
        masterEnabled = true;
        if (!ShizukuHelper.granted()) {
            diag = "Shizuku not granted";
            store.putStr("shizuku_diag", diag);
            return;
        }
        long now = System.currentTimeMillis();
        if (fetching) {
            if (!deep) queuedMask = coalesceMask(queuedMask, mask);
            // Never drop a deep request behind a light fetch (owner bug):
            // queue it; it runs immediately when the light fetch lands.
            if (deep && !fetchingDeep) {
                queuedDeep = true; pendingDeep = true;
                deepState = "loading"; deepError = "";
                Runnable r = onUpdate;
                if (r != null) new Handler(Looper.getMainLooper()).post(r);
            }
            return;
        }
        final int fetchMask = deep ? mask
                : staleMask(mask, catAttemptAt, now, minAgeMs);
        if (fetchMask == 0) return;
        mask = fetchMask;
        fetching = true; pendingDeep = deep; pendingMask = mask;
        fetchingMask = mask; lastMask = mask; fetchingSource = "Shizuku";
        if (deep) { deepState = "loading"; deepError = ""; }
        lastFetch = now; markAttemptLocked(mask, now);
        final int gen = ++fetchGen; pendingGen = gen;
        final Context app = ctx.getApplicationContext();
        ctxRef = app;
        if (binder != null && binder.isBinderAlive()) {
            fetchNow(deep, mask, gen); return;
        }
        try {
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(app, ShellService.class))
                    .daemon(false).tag("precise5").version(23)
                    .processNameSuffix("precise5");
            final int bGen = ++bindGen;
            ServiceConnection conn = newConn(bGen, args);
            boundArgs = args; boundConn = conn;
            Shizuku.bindUserService(args, conn);
            // Bind timeout, generation-checked: only this bind's
            // timeout may clear state, and it unbinds so a late
            // connect cannot fetch afterwards.
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                boolean timedOut;
                synchronized (Precise.class) {
                    timedOut = genCurrent(gen, fetchGen)
                            && genCurrent(bGen, bindGen)
                            && fetching && binder == null;
                    if (timedOut) {
                        if ("loading".equals(deepState)) {
                            deepState = "error"; deepError = "UserService bind timeout";
                        }
                        diag = "UserService bind timeout";
                        store.putStr("shizuku_diag", diag);
                    }
                }
                if (timedOut) unbindShizuku("bind timeout");
            }, 6000);
        } catch (Throwable t) {
            fetching = false; fetchingDeep = false; queuedDeep = false;
            fetchingSource = ""; boundArgs = null; boundConn = null;
            if ("loading".equals(deepState)) {
                deepState = "error";
                deepError = "bind failed: " + t.getClass().getSimpleName();
            }
            diag = "bind failed: " + t.getClass().getSimpleName();
            store.putStr("shizuku_diag", diag);
        }
    }

    private static void fetchNow(boolean deep, int mask) {
        fetchNow(deep, mask, 0);
    }
    private static void fetchNow(boolean deep, int mask, int genIn) {
        final IBinder b = binder;
        if (b == null) {
            synchronized (Precise.class) {
                fetching = false; fetchingDeep = false;
                fetchingSource = "";
                if (deep) { deepState = "error"; deepError = "no binder"; }
            }
            return;
        }
        final int gen;
        synchronized (Precise.class) {
            gen = genIn != 0 ? genIn : ++fetchGen;
            pendingGen = gen; fetchingSource = "Shizuku";
            fetchingDeep = deep; fetching = true;
            markAttemptLocked(mask, System.currentTimeMillis());
            if (deep) { deepState = "loading"; deepError = ""; }
        }
        // Explicit timeout: a hung deep script must surface as an error
        // in the sheet/copy, never as the old silent placeholder. The
        // generation bump invalidates any late reply.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            synchronized (Precise.class) {
                if (genCurrent(gen, fetchGen) && fetching) {
                    fetchGen++; fetching = false; fetchingDeep = false;
                    fetchingSource = ""; queuedDeep = false;
                    diag = "read timeout";
                    if (deep) { deepState = "error"; deepError = "timeout after 35s"; }
                } else return;
            }
            Runnable r = onUpdate;
            if (r != null) r.run();
        }, deep ? 35000 : 5500);
        final long fetchStart = System.currentTimeMillis();
        boolean queued = Exec.rootShell(() -> {
            String raw = null, error = null;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(ShellService.DESCRIPTOR);
                if (!deep) {
                    data.writeInt(mask);
                    data.writeInt(includeBatt(mask, false) ? 1 : 0);
                    data.writeString(zoneCsv(mask));
                }
                if (!b.transact(deep ? ShellService.CODE_DIAG : ShellService.CODE_READ_MASK, data, reply, 0))
                    error = "transact refused";
                else {
                    reply.readException();
                    raw = reply.readString();
                }
            } catch (Throwable t) {
                error = t.getClass().getSimpleName() + ": " + t.getMessage();
            } finally { data.recycle(); reply.recycle(); }
            boolean runQueuedDeep = false; int runQueuedMask = 0;
            synchronized (Precise.class) {
                if (!genCurrent(gen, fetchGen)) return; // timed out/
                // disabled/destroyed: late reply ignored
                fetching = false; fetchingDeep = false;
                fetchingSource = "";
                if (!masterEnabled && !RootHelper.usableFromPrefs(ctxRef)) {
                    // switched OFF mid-fetch: drop Shizuku result
                    CACHE.clear(); LAST_GOOD.clear(); lastOk = 0; publishSnapshotLocked(); diag = "Shizuku off"; lastReport = ""; pdSource = ""; chargerLiveSource = "";
                    deepState = "idle"; deepError = ""; deepTail = ""; queuedDeep = false;
                } else if (raw != null && (raw.contains("@@END@@")
                        || (deep && (raw.contains("@@PSERR@@")
                                || raw.contains("@@BATTPROP@@"))))) {
                    // Partial deep output (watchdog kill) still parses:
                    // sections present are shown, not discarded wholesale.
                    parse(raw, deep, RootHelper.idUid(raw) == 0 ? "Root" : "Shizuku", mask, battCache);
                    lastOk = System.currentTimeMillis();
                    DebugLog.fetch("Shizuku", true,
                            System.currentTimeMillis() - fetchStart,
                            "mask=" + maskNames(mask) + " " + lastTiming
                            + " pd=" + orDash(CACHE.get("pd_protocol"))
                            + " charger " + orDash(CACHE.get("charger_live")));
                    diag = "OK " + new java.text.SimpleDateFormat("HH:mm:ss", Locale.US)
                            .format(new Date(lastOk))
                            + " · " + orDash(CACHE.get("pd_protocol"))
                            + " · CPU " + orDash(CACHE.get("cpu_temp"))
                            + " · GPU temp " + orDash(CACHE.get("gpu_temp"))
                            + " · GPU " + orDash(CACHE.get("gpu"))
                            + " · FPS " + orDash(CACHE.get("fps"));
                } else {
                    String why = error != null ? error
                            : raw == null ? "no reply"
                            : raw.contains("@@ERROR@@") ? raw.trim() : "incomplete reply";
                    diag = "read failed: " + why;
                    if (deep) { deepState = "error"; deepError = why; }
                    DebugLog.fetch("Shizuku", false,
                            System.currentTimeMillis() - fetchStart,
                            why + " (last good kept)");
                    // No CACHE.clear() on transient failure (flashing).
                }
                if (queuedDeep && !deep && (masterEnabled || queuedRoot)) {
                    queuedDeep = false; fetching = true; runQueuedDeep = true;
                    queuedMask = 0;
                } else if (deep) { queuedDeep = false; queuedRoot = false; queuedMask = 0; }
                else { runQueuedMask = queuedMask & ~mask; queuedMask = 0; }
            }
            Runnable r = onUpdate;
            if (r != null) new Handler(Looper.getMainLooper()).post(r);
            if (runQueuedDeep) {
                boolean qr;
                synchronized (Precise.class) { qr = queuedRoot; queuedRoot = false; }
                if (qr && ctxRef != null) {
                    synchronized (Precise.class) { fetching = false; lastFetch = 0; }
                    requestRoot(ctxRef, new Store(ctxRef), 0, true,
                            ShellService.NEED_ALL);
                } else fetchNow(true, ShellService.NEED_ALL);
            } else if (runQueuedMask != 0 && ctxRef != null) {
                synchronized (Precise.class) { lastFetch = 0; }
                Store st = new Store(ctxRef);
                if (RootHelper.usable(st))
                    requestRoot(ctxRef, st, 0, false, runQueuedMask);
                else request(ctxRef, st, 0, false, runQueuedMask);
            }
        });
        if (!queued) {
            synchronized (Precise.class) {
                if (genCurrent(gen, fetchGen)) {
                    fetchGen++; fetching = false; fetchingDeep = false;
                    fetchingSource = ""; queuedDeep = false;
                    diag = "shell fetch busy";
                    if (deep) { deepState = "error"; deepError = "busy"; }
                }
            }
        }
    }
    private static Context ctxRef;
    static void init(Context c) {
        ctxRef = c.getApplicationContext();
        DebugLog.init(ctxRef);
        try {
            masterEnabled = ctxRef.getSharedPreferences(
                    "modern_overlay_info", Context.MODE_PRIVATE)
                    .getBoolean("shizuku_enabled", true);
        } catch (Throwable ignored) {}
        try {
            android.content.SharedPreferences p = ctxRef.getSharedPreferences(
                    "modern_overlay_info", Context.MODE_PRIVATE);
            String rs = p.getString("root_status", RootHelper.NOT_REQUESTED);
            String re = p.getString("root_error", "");
            if (!RootHelper.NOT_REQUESTED.equals(rs))
                rootStatusLine = "Root: " + rs + (re == null || re.isEmpty()
                        ? "" : " · " + re);
        } catch (Throwable ignored) {}
        if (!masterEnabled) unbindShizuku("disabled at init");
        if (!masterEnabled && !RootHelper.usableFromPrefs(ctxRef))
            synchronized (Precise.class) { CACHE.clear(); LAST_GOOD.clear(); lastOk = 0; publishSnapshotLocked(); }
    }
    private static String orDash(String s) { return s == null || s.isEmpty() ? "—" : s; }

    // ---------------- parsing ----------------
    static synchronized void parse(String raw) { parse(raw, false); }
    static synchronized void parse(String raw, boolean deepHint) {
        parse(raw, deepHint, RootHelper.idUid(raw) == 0 ? "Root" : "Shizuku");
    }
    static synchronized void parse(String raw, boolean deepHint, String source) {
        parse(raw, deepHint, source, ShellService.NEED_ALL, "");
    }
    static synchronized void parse(String raw, boolean deepHint, String source,
                                   int mask, String cachedBatt) {
        // v1.6.9: a parser throw on a fetch thread must never kill the
        // process (crash-loop on open while plugged). Keep last good.
        try { parseImpl(raw == null ? "" : raw, deepHint, source, mask,
                cachedBatt == null ? "" : cachedBatt); }
        catch (Throwable t) {
            try { DebugLog.error("preciseParse", t); } catch (Throwable ignored) {}
            diag = "parse error: " + t.getClass().getSimpleName();
        }
    }
    private static synchronized void parseImpl(String raw, boolean deepHint,
                                   String source, int mask, String cachedBatt) {
        if (deepHint) mask = ShellService.NEED_ALL;
        lastSource = source == null ? "Shizuku" : source;
        Map<String, Map<String, String>> ps = new LinkedHashMap<>();
        Map<String, Double> zones = new LinkedHashMap<>();
        Map<String, Map<String, String>> typec = new LinkedHashMap<>();
        String gpuLine = "", section = "";
        StringBuilder usb = new StringBuilder(), batt = new StringBuilder();
        StringBuilder psRaw = new StringBuilder(), tcRaw = new StringBuilder();
        Map<String,StringBuilder> deepSec = new LinkedHashMap<>();
        List<String> frameLines = new ArrayList<>(); // @@FRAME@@ raw
        List<String> sfListLines = new ArrayList<>(); // @@SFLIST@@
        List<String> sfLatLines = new ArrayList<>(); // @@SFLAT@@
        String framePkg = "", sfLayer = "";
        int idUid = RootHelper.idUid(raw);
        boolean shell = idUid == 2000 || idUid == 0;
        java.util.LinkedHashMap<String, Double> tm = new java.util.LinkedHashMap<>();
        Map<String, String> zonePathByType = new HashMap<>();
        for (String line : raw.split("\n")) {
            line = line.trim();
            if (line.startsWith("TM ")) {
                String[] tp = line.split("\\s+");
                if (tp.length == 3) try {
                    tm.put(tp[1], Double.parseDouble(tp[2]));
                } catch (Exception ignored) {}
                continue;
            }
            if (line.startsWith("@@")) { section = line; continue; }
            if (line.startsWith("TC ") && "@@TYPEC@@".equals(section)) {
                String[] p = line.split("\\s+", 3);
                if (p.length == 3) {
                    int eq = p[2].indexOf('=');
                    if (eq > 0) {
                        typec.computeIfAbsent(p[1], k -> new HashMap<>())
                                .put(p[2].substring(0, eq), p[2].substring(eq + 1).trim());
                        tcRaw.append(line).append('\n');
                    }
                }
            } else if (line.startsWith("PS ") && "@@PS@@".equals(section)) {
                String[] p = line.split("\\s+", 3);
                if (p.length == 3) {
                    int eq = p[2].indexOf('=');
                    if (eq > 0) {
                        ps.computeIfAbsent(p[1], k -> new HashMap<>())
                                .put(p[2].substring(0, eq), p[2].substring(eq + 1).trim());
                        psRaw.append(line).append('\n');
                    }
                }
            } else if (line.startsWith("TH ") && "@@THERMAL@@".equals(section)) {
                String[] p = line.split("\\s+");
                if (p.length >= 3) {
                    try {
                        double t = Double.parseDouble(p[p.length - 1]);
                        if (Math.abs(t) >= 10000) t /= 1000.0;       // milli-°C
                        else if (Math.abs(t) >= 200) t /= 10.0;      // deci-°C
                        // v1.6.4: TH thermal_zone12 cpu-1-1-1 52000
                        // (old fixtures: TH cpu-1-1-1 49000)
                        boolean hasZone = p[1].matches("thermal_zone[0-9]+");
                        String zn = (hasZone && p.length >= 4 ? p[2] : p[1])
                                .toLowerCase(Locale.US);
                        if (t > -20 && t < 120) {
                            Double old = zones.get(zn);
                            if (old == null || t > old) {
                                zones.put(zn, t); // keep hottest dup
                                // Learned direct path must be the HOTTEST
                                // zone of this type, not the last duplicate.
                                if (hasZone) zonePathByType.put(zn,
                                        "/sys/class/thermal/" + p[1]);
                            }
                        }
                    } catch (Exception ignored) {}
                }
            } else if (line.startsWith("GPU") && "@@GPU@@".equals(section)) {
                if (line.startsWith("GPU ")) gpuLine = line;
                else if (gpuLine.contains("freq= ") || gpuLine.endsWith("freq="))
                    gpuLine = gpuLine + " " + line; // devfreq fallback line
            }
            else if (line.startsWith("NODE ") && "@@NODES@@".equals(section)) {
                deepSec.computeIfAbsent(section, k -> new StringBuilder())
                        .append(line).append('\n');
                // Deep per-node values also feed the parser (core PS may
                // be blocked while an individual node cat works).
                String[] p = line.split("\\s+", 3);
                if (p.length == 3) {
                    int eq = p[2].indexOf('=');
                    if (eq > 0) {
                        String k = p[2].substring(0, eq);
                        String v = p[2].substring(eq + 1).trim();
                        if (!k.equals("path") && !k.equals("resolved")
                                && !v.equals("(missing)") && !v.startsWith("cat:")
                                && !v.contains("Permission denied")
                                && !v.contains("No such file"))
                            ps.computeIfAbsent(p[1], x -> new HashMap<>()).put(k, v);
                    }
                }
            }
            else if (section.startsWith("@@PSERR") || section.startsWith("@@NODES")
                    || section.startsWith("@@USBHAL") || section.startsWith("@@BATTPROP")
                    || section.startsWith("@@HEALTH") || section.startsWith("@@PROPS")
                    || section.startsWith("@@SERVICES") || section.startsWith("@@LOGCAT")
                    || section.startsWith("@@VENDOR")
                    || section.startsWith("@@POWER")
                    || section.startsWith("@@ADAPTER"))
                deepSec.computeIfAbsent(section, k -> new StringBuilder())
                        .append(line).append('\n');
            else if ("@@USB@@".equals(section)) usb.append(line).append('\n');
            else if ("@@BATTERY@@".equals(section)) batt.append(line).append('\n');
            else if (line.startsWith("SFLAYER ")) {
                sfLayer = line.substring(8).trim();
            }
            else if ("@@FRAME@@".equals(section)) {
                if (line.startsWith("PKG "))
                    framePkg = line.substring(4).trim();
                else frameLines.add(line);
            }
            else if ("@@SFLIST@@".equals(section)) sfListLines.add(line);
            else if ("@@SFLAT@@".equals(section)) sfLatLines.add(line);
        }
        // Per-section timing (TM markers, /proc/uptime seconds).
        if (tm.size() >= 2) {
            StringBuilder tb = new StringBuilder();
            String prevK = null; double prevV = 0;
            for (Map.Entry<String, Double> e : tm.entrySet()) {
                if (prevK != null) {
                    if (tb.length() > 0) tb.append(' ');
                    tb.append(e.getKey()).append('=')
                      .append(Math.round((e.getValue() - prevV) * 1000))
                      .append("ms");
                }
                prevK = e.getKey(); prevV = e.getValue();
            }
            lastTiming = tb.toString();
        }
        // Charger-max cache: fresh dumpsys battery section updates it;
        // absent section (light fetch, cache fresh) reuses it.
        if (batt.length() > 0) {
            battCache = batt.toString();
            battCacheAt = System.currentTimeMillis();
        } else if (cachedBatt != null && !cachedBatt.isEmpty()) {
            batt.append(cachedBatt);
        }
        // Learn direct thermal zone paths for cpu/gpu/skin/hottest so
        // later light fetches skip the 73-zone scan (hottest rescans).
        double hotT = -1; String hotType = "";
        for (Map.Entry<String, Double> e : zones.entrySet()) {
            String zn = e.getKey();
            if (e.getValue() > hotT) { hotT = e.getValue(); hotType = zn; }
            if (zn.contains("cpu") || zn.contains("cpuss")
                    || zn.contains("silver") || zn.contains("gold")
                    || zn.contains("prime") || zn.contains("gpu")
                    || zn.contains("gpuss") || zn.contains("skin")) {
                String zp = zonePathByType.get(zn);
                if (zp != null) zonePaths.add(zp);
            }
        }
        if (!hotType.isEmpty() && zonePathByType.containsKey(hotType))
            zonePaths.add(zonePathByType.get(hotType));
        Map<String,String> prevCache = new HashMap<>(CACHE);
        CACHE.clear();
        // Categories not fetched this time keep their values (needs-
        // based light fetch must not erase other precise labels).
        for (Map.Entry<String,String> e : prevCache.entrySet())
            if ((maskFor(java.util.Collections.singleton(e.getKey())) & mask) == 0)
                CACHE.put(e.getKey(), e.getValue());
        pdSource = ""; chargerLiveSource = "";
        // Protocol evidence only from batteryproperties/health/logcat;
        // props/services/power/sysfs-errors are report-only (a supported
        // PPS prop must never claim a live PD contract).
        String deepEvidence = deepText(deepSec, "@@BATTPROP@@")
                + deepText(deepSec, "@@HEALTH@@") + deepText(deepSec, "@@LOGCAT@@")
                + deepText(deepSec, "@@VENDOR@@");
        if ((mask & ShellService.NEED_CHARGER) != 0)
            parsePd(ps, typec, batt.toString() + "\n" + deepEvidence,
                    usb.toString() + "\n" + deepEvidence,
                    deepText(deepSec, "@@ADAPTER@@"));
        if ((mask & ShellService.NEED_THERMAL) != 0) parseThermal(zones);
        if ((mask & ShellService.NEED_GPU) != 0) parseGpu(gpuLine);
        if ((mask & ShellService.NEED_FPS) != 0)
            parseFrameSources(frameLines, sfLatLines, framePkg,
                    sfLayer, sfListLines.size());
        // Fresh keys from THIS parse only (before hysteresis
        // merge re-adds retained values): only these categories
        // become fresh.
        int parsedMask = parsedMaskFor(
                new HashMap<>(CACHE), mask);
        DebugCounters.preciseParseCalls.incrementAndGet();
        if ((parsedMask & ShellService.NEED_CHARGER) != 0)
            DebugCounters.preciseParsedFreshCharger
                    .incrementAndGet();
        if ((parsedMask & (ShellService.NEED_THERMAL
                | ShellService.NEED_HOTTEST)) != 0)
            DebugCounters.preciseParsedFreshThermal
                    .incrementAndGet();
        if ((parsedMask & ShellService.NEED_GPU) != 0)
            DebugCounters.preciseParsedFreshGpu.incrementAndGet();
        if ((parsedMask & ShellService.NEED_FPS) != 0)
            DebugCounters.preciseParsedFreshFps.incrementAndGet();
        // Hysteresis merge: a precise value missing in ONE parse (node
        // read raced, dumpsys hiccup) keeps its previous value; missing
        // twice in a row drops it. Prevents hide/show flashing.
        String battLow2 = batt.toString().toLowerCase(Locale.US);
        boolean psOnline = false, psSeen = false;
        for (Map<String,String> m : ps.values()) {
            if (m.containsKey("online")) {
                psSeen = true;
                if ("1".equals(m.get("online").trim())) psOnline = true;
            }
        }
        boolean clearlyUnplugged = (battLow2.contains("powered: false")
                && !battLow2.contains("powered: true"))
                || ((mask & ShellService.NEED_CHARGER) != 0 && psSeen
                        && !psOnline
                        && !battLow2.contains("powered: true"));
        for (Map.Entry<String,String> e : prevCache.entrySet()) {
            if (clearlyUnplugged && ("pd_protocol".equals(e.getKey())
                    || "charger_live".equals(e.getKey())
                    || e.getKey().startsWith("adapter_"))) {
                MISS.remove(e.getKey()); LAST_GOOD.remove(e.getKey());
                continue; // unplug is real, never hysteresis-retain charger
            }
            if (CACHE.containsKey(e.getKey())) { MISS.remove(e.getKey()); continue; }
            int miss = MISS.containsKey(e.getKey()) ? MISS.get(e.getKey()) + 1 : 1;
            MISS.put(e.getKey(), miss);
            if (miss < 2 && e.getValue() != null && !e.getValue().isEmpty()) {
                CACHE.put(e.getKey(), e.getValue());
                DebugLog.log("PRECISE", "hysteresis keep " + e.getKey()
                        + " (missing parse 1/2)");
            }
        }
        for (String k : new ArrayList<>(MISS.keySet()))
            if (CACHE.containsKey(k) && prevCache.containsKey(k)
                    && CACHE.get(k) != null && !CACHE.get(k).equals(prevCache.get(k)))
                MISS.remove(k);
        if (!CACHE.isEmpty()) {
            LAST_GOOD.clear(); LAST_GOOD.putAll(CACHE);
            if (parsedMask != 0) {
                lastGoodAt = System.currentTimeMillis();
                // Only categories that actually produced fresh
                // keys become fresh; failed/retained categories
                // keep their own timestamps.
                markOkLocked(parsedMask, lastGoodAt);
            }
        }
        // Parse runs off-main: refresh cached access flags here
        // so value() never does IPC on the main thread.
        cachedRootUsable = RootHelper.usableFromPrefs(ctxRef);
        cachedShizukuGranted = masterEnabled
                && ShizukuHelper.granted();
        accessCacheAt = System.currentTimeMillis();
        publishSnapshotLocked();
        DebugLog.log("PRECISE", "parsed via " + lastSource
                + " pd=" + orDash(CACHE.get("pd_protocol"))
                + " charger " + orDash(CACHE.get("charger_live"))
                + " cpu " + orDash(CACHE.get("cpu_temp"))
                + " gpu " + orDash(CACHE.get("gpu"))
                + ((mask & ShellService.NEED_FPS) != 0
                        && !lastFrameDiag.isEmpty()
                        ? " " + lastFrameDiag : ""));
        if (!shell) diag = "warning: unexpected uid";
        lastReport = buildReport(shell, psRaw.toString(), tcRaw.toString(),
                batt.toString(), usb.toString(), gpuLine, zones.size(), deepSec,
                deepHint);
    }

    private static String deepText(Map<String,StringBuilder> m, String k) {
        StringBuilder v = m.get(k); return v == null ? "" : v.toString();
    }
    private static String sanitize(String s) { return sanitize(s, 9000); }
    private static String sanitize(String s, int cap) {
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n")) {
            String low = line.toLowerCase(Locale.US);
            if (low.contains("serial") || low.contains("imei")
                    || low.contains("id_header") || low.contains("vdo")
                    || low.contains("mac") || low.contains("address")
                    || low.contains("fingerprint") || low.contains("serialno")) continue;
            out.append(line.trim()).append('\n');
        }
        String r = out.toString().trim();
        return r.length() > cap ? r.substring(0, cap) + "\n…(truncated)" : r;
    }

    private static String buildReport(boolean shell, String psRaw, String tcRaw,
                                      String batt, String usb, String gpuLine, int zoneCount,
                                      Map<String,StringBuilder> deepSec, boolean deepHint) {
        StringBuilder r = new StringBuilder();
        r.append("Source: ").append(lastSource)
                .append("\n").append("Root".equals(lastSource)
                        ? "Root: Granted (uid 0)"
                        : "Shizuku: " + (shell ? "Connected (shell uid)"
                                : "Connected (uid warning)"));
        if (!rootStatusLine.isEmpty()
                && !r.toString().contains(rootStatusLine))
            r.append("\n").append(rootStatusLine);
        if (!lastTiming.isEmpty())
            r.append("\nFetch timing: ").append(lastTiming);
        r.append("\nParsed PD: ").append(orDash(CACHE.get("pd_protocol")));
        if (!pdSource.isEmpty()) r.append("\nPD source: ").append(pdSource);
        r.append("\nParsed Charger live: ").append(orDash(CACHE.get("charger_live")));
        if (!chargerLiveSource.isEmpty())
            r.append("\nCharger live source: ").append(chargerLiveSource);
        r.append("\nAdapter: ").append(orDash(CACHE.get("adapter_name")))
                .append(" · ID ").append(orDash(CACHE.get("adapter_id")))
                .append("\nAdapter max available: ").append(orDash(CACHE.get("adapter_max")))
                .append("\nAdapter PDOs: ").append(orDash(CACHE.get("adapter_pdos")))
                .append("\nAdapter protocols (passive, no probing): ")
                .append(orDash(CACHE.get("adapter_protocols")))
                .append("\nAdapter PD revision: ").append(orDash(CACHE.get("adapter_revision")))
                .append("\nAdapter source: ").append(orDash(CACHE.get("adapter_source")));
        r.append("\nCPU temp: ").append(orDash(CACHE.get("cpu_temp")))
                .append(" · GPU temp: ").append(orDash(CACHE.get("gpu_temp")))
                .append(" · Skin: ").append(orDash(CACHE.get("skin_temp")))
                .append("\nHottest zone: ").append(orDash(CACHE.get("hottest_zone")))
                .append(" (").append(zoneCount).append(" zones)")
                .append("\nGPU busy/freq: ").append(orDash(CACHE.get("gpu")))
                .append("\nFPS: ").append(orDash(CACHE.get("fps")))
                .append(" · Frametime: ").append(orDash(CACHE.get("frametime")))
                .append(" · 1% low: ").append(orDash(CACHE.get("low1")));
        if (!lastFrameDiag.isEmpty())
            r.append("\nFrame diag: ").append(lastFrameDiag);
        r.append("\n\n# power_supply / usbpd\n").append(sanitize(psRaw));
        r.append("\n\n# typec\n").append(sanitize(tcRaw));
        r.append("\n\n# dumpsys battery\n").append(sanitize(batt));
        r.append("\n\n# dumpsys usb\n").append(sanitize(usb));
        r.append("\n\n# gpu\n").append(sanitize(gpuLine));
        String[][] deepNames = {{"@@PSERR@@", "sysfs errors (ls/cat)"},
                {"@@NODES@@", "power supply nodes (per-node files)"},
                {"@@BATTPROP@@", "dumpsys batteryproperties"},
                {"@@HEALTH@@", "health HAL"}, {"@@USBHAL@@", "usb HAL"},
                {"@@PROPS@@", "getprop charging"},
                {"@@SERVICES@@", "services health/battery/usb/power"},
                {"@@LOGCAT@@", "logcat kernel/main/system BATTERY_CHG/ZTE_USB (recent)"},
                {"@@VENDOR@@", "vendor power services (ZTE/Nubia)"},
                {"@@POWER@@", "dumpsys power"},
                {"@@ADAPTER@@", "adapter identity/PDO/protocol files (passive)"}};
        StringBuilder tail = new StringBuilder();
        for (String[] dn : deepNames) {
            StringBuilder v = deepSec.get(dn[0]);
            if (v != null) tail.append("\n\n# ").append(dn[1]).append("\n")
                    .append(sanitize(v.toString(),
                            "@@NODES@@".equals(dn[0]) ? 24000 : 9000));
        }
        if (tail.length() > 0) {
            // Retain: later light fetches merge this tail back in
            // instead of overwriting the deep report (owner bug).
            deepTail = tail.toString();
            deepState = "ok"; deepError = "";
            r.append(deepTail);
        } else if (deepHint) {
            deepState = "error";
            deepError = "deep script returned no deep sections (old shell service?)";
            r.append("\n\n").append(deepStatusLine());
            if (!deepTail.isEmpty()) r.append(deepTail);
        } else if (!deepTail.isEmpty()) {
            r.append(deepTail);
        } else {
            r.append("\n\n").append(deepStatusLine());
        }
        return r.toString();
    }

    private static double num(Map<String, String> m, String k) {
        if (m == null) return Double.NaN;
        try { return Double.parseDouble(m.get(k)); } catch (Exception e) { return Double.NaN; }
    }

    private static double scaleV(double v) {
        if (Double.isNaN(v)) return Double.NaN;
        if (v > 100000) return v / 1_000_000.0;  // µV
        if (v > 100) return v / 1000.0;          // mV
        return v;
    }
    private static double scaleA(double a) {
        if (Double.isNaN(a)) return Double.NaN;
        a = Math.abs(a);
        if (a > 100000) return a / 1_000_000.0;  // µA
        if (a > 100) return a / 1000.0;          // mA
        return a;
    }
    private static boolean validV(double v) { return v >= 4.5 && v <= 24; }
    private static boolean validA(double a) { return a > 0.05 && a <= 12; } // 80W PPS e.g. 11V 7.3A
    private static boolean truthy(String s) {
        if (s == null) return false;
        s = s.trim().toLowerCase(Locale.US);
        return s.equals("1") || s.equals("true") || s.equals("y") || s.equals("yes")
                || s.equals("on") || s.equals("active");
    }
    private static String selectedUsbType(String usbType) {
        if (usbType == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\[([^\\]]+)\\]").matcher(usbType);
        if (m.find()) return m.group(1).trim().toUpperCase(Locale.US);
        // Single-token value (e.g. "PD_PPS") is the selected type; a
        // multi-token list without brackets is a supported list — ignore.
        String t = usbType.trim().toUpperCase(Locale.US);
        return (!t.isEmpty() && !t.contains(" ")) ? t : "";
    }
    private static double firstV(Map<String, String> m, String... keys) {
        for (String k : keys) {
            double v = scaleV(num(m, k));
            if (validV(v)) return v;
        }
        return 0;
    }
    private static double firstA(Map<String, String> m, String... keys) {
        for (String k : keys) {
            double a = scaleA(num(m, k));
            if (validA(a)) return a;
        }
        return 0;
    }
    private static double dumpsysMax(String batt, boolean voltage) {
        String[] pats = voltage
                ? new String[]{"(?i)max charging voltage[:=]?\\s*(\\d+)",
                        "(?i)mMaxChargingVoltage[:=]?\\s*(\\d+)",
                        "(?i)max_charging_voltage[:=]?\\s*(\\d+)",
                        "(?i)charger_?voltage[:=]?\\s*(\\d+)",
                        "(?i)charging_?voltage[:=]?\\s*(\\d+)"}
                : new String[]{"(?i)max charging current[:=]?\\s*(\\d+)",
                        "(?i)mMaxChargingCurrent[:=]?\\s*(\\d+)",
                        "(?i)max_charging_current[:=]?\\s*(\\d+)",
                        "(?i)charger_?current[:=]?\\s*(\\d+)",
                        "(?i)charging_?current[:=]?\\s*(\\d+)"};
        for (String pat : pats) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(pat).matcher(batt);
            if (m.find()) {
                try {
                    double v = Double.parseDouble(m.group(1));
                    v = voltage ? scaleV(v) : scaleA(v);
                    if (voltage ? validV(v) : validA(v)) return v;
                } catch (Exception ignored) {}
            }
        }
        return 0;
    }

    private static boolean isStandardPdVoltage(double v) {
        // Fixed PDO steps; anything else (e.g. 18.76V) is PPS/APDO.
        for (double step : new double[]{5, 9, 12, 15, 20})
            if (Math.abs(v - step) < 0.35) return true;
        return false;
    }

    // Vendor dumpsys explicit LIVE fields only (vbus/charger *_now or
    // vbusVoltage/vbusCurrent pairs). Max/contract keys excluded.
    static double[] vendorLive(String text) {
        if (text == null) return null;
        double v = 0, a = 0;
        for (String line : text.split("\n")) {
            String low = line.toLowerCase(Locale.US);
            if (low.contains("max") || low.contains("contract")
                    || low.contains("limit")) continue;
            java.util.regex.Matcher mv = P_VENDOR_V.matcher(line);
            if (mv.find()) { double x = scaleV(Double.parseDouble(mv.group(1)));
                if (validV(x)) v = x; }
            java.util.regex.Matcher ma = P_VENDOR_A.matcher(line);
            if (ma.find()) { double x = scaleA(Double.parseDouble(ma.group(1)));
                if (validA(x)) a = x; }
        }
        return v > 0 && a > 0 ? new double[]{v, a} : null;
    }

    // ZTE_USB kernel log V=/C= only when the log timestamp is clearly
    // current (<30s old, same day). Older lines are report-only.
    static double[] recentZteUsb(String text, long nowMs) {
        if (text == null) return null;
        double[] best = null;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        for (String line : text.split("\n")) {
            if (!line.contains("ZTE_USB")) continue;
            java.util.regex.Matcher mt = P_ZTE_TIME.matcher(line);
            java.util.regex.Matcher mv = P_ZTE_V.matcher(line);
            java.util.regex.Matcher ma = P_ZTE_A.matcher(line);
            if (!mt.find() || !mv.find() || !ma.find()) continue;
            java.util.Calendar lc = (java.util.Calendar) cal.clone();
            lc.set(java.util.Calendar.MONTH, Integer.parseInt(mt.group(1)) - 1);
            lc.set(java.util.Calendar.DAY_OF_MONTH, Integer.parseInt(mt.group(2)));
            lc.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(mt.group(3)));
            lc.set(java.util.Calendar.MINUTE, Integer.parseInt(mt.group(4)));
            lc.set(java.util.Calendar.SECOND, Integer.parseInt(mt.group(5)));
            lc.set(java.util.Calendar.MILLISECOND, 0);
            long age = nowMs - lc.getTimeInMillis();
            if (age < -60000 || age > 30000) continue;
            double v = scaleV(Double.parseDouble(mv.group(1)));
            double a = scaleA(Double.parseDouble(ma.group(1)));
            if (validV(v) && validA(a)) best = new double[]{v, a};
        }
        return best;
    }


    static String cleanAdapterName(String v) {
        if (v == null) return "";
        v = v.trim().replaceAll("\\s+", " ");
        String low = v.toLowerCase(Locale.US);
        if (v.length() < 2 || v.length() > 60 || low.equals("unknown")
                || low.equals("null") || low.equals("none") || low.equals("0")
                || low.contains("permission") || low.contains("missing")
                || low.contains("no such")) return "";
        return v;
    }
    static String adapterIdText(String vid, String pid) {
        vid = vid == null ? "" : vid.trim(); pid = pid == null ? "" : pid.trim();
        java.util.function.Function<String,String> norm = x -> {
            x = x.replaceFirst("(?i)^0x", "");
            return x.matches("(?i)[0-9a-f]{1,4}") && !x.matches("0+")
                    ? String.format(Locale.US, "%04X", Integer.parseInt(x, 16)) : "";
        };
        String v = norm.apply(vid), q = norm.apply(pid);
        return v.isEmpty() || q.isEmpty() ? "" : v + ":" + q;
    }
    static String adapterMaxText(double v, double a) {
        if (!validV(v) || !validA(a)) return "";
        return Battery.trim(v * a, 0) + "W (" + Battery.trim(v, 2) + "V "
                + Battery.trim(a, 2) + "A)";
    }
    static String parsePdos(String text) {
        if (text == null) return "";
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher m = P_PPS_APDO.matcher(text);
        while (m.find() && out.size() < 8) {
            double hi = Double.parseDouble(m.group(3)), a = Double.parseDouble(m.group(4));
            out.add("PPS APDO " + m.group(2) + "-" + m.group(3) + "V " + m.group(4)
                    + "A \u00b7 " + Battery.trim(hi * a, 0) + "W");
        }
        m = P_FIXED_PDO.matcher(text);
        while (m.find() && out.size() < 8) {
            double v = Double.parseDouble(m.group(1)), a = Double.parseDouble(m.group(2));
            out.add("Fixed PDO " + m.group(1) + "V " + m.group(2) + "A \u00b7 "
                    + Battery.trim(v * a, 0) + "W");
        }
        return String.join(" \u00b7 ", out);
    }
    /** Available protocols, PASSIVE root-exposed data only (no
     *  simulation/probing). Lines: PD revision, fixed PDOs, PPS APDO
     *  ranges, QC/proprietary ONLY if explicitly reported. Empty
     *  string = phone exposes none; caller shows Not reported. */
    static String parseProtocols(String text, String revision) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (revision != null && !revision.trim().isEmpty()
                && !revision.trim().equals("0") && !revision.trim().equals("0.0"))
            out.add("USB PD revision " + revision.trim());
        String pdos = parsePdos(text == null ? "" : text);
        if (!pdos.isEmpty())
            for (String part : pdos.split(" \u00b7 (?=Fixed PDO|PPS APDO)"))
                out.add(part.trim());
        if (text != null) {
            java.util.regex.Matcher q = P_QC.matcher(text);
            while (q.find() && out.size() < 12)
                out.add("QC" + q.group(1).replaceAll("(?i)quick charge\\s*", "").trim());
            for (String name : new String[]{"SuperVOOC", "VOOC", "Warp Charge",
                    "Dash Charge", "TurboPower", "SCP", "FCP", "AFC", "PE+"}) {
                if (PROTO_PATTERNS.computeIfAbsent(name, n ->
                        java.util.regex.Pattern.compile("(?i)\\b"
                        + java.util.regex.Pattern.quote(n) + "\\b"))
                        .matcher(text).find() && out.size() < 12) out.add(name);
            }
        }
        return String.join("\n", out);
    }
    /** Design capacity for honesty bounds (same pref/default/
     *  clamp as Store.designMah). */
    static int designMah() {
        int d = 6000;
        try {
            if (ctxRef != null) d = ctxRef.getSharedPreferences(
                    "modern_overlay_info", 0).getInt("design_mah", 6000);
        } catch (Throwable ignored) {}
        return Math.max(100, Math.min(30000, d));
    }
    /** Actual-full must be plausible vs design (Sessions rule). */
    static boolean actualFullValid(double cf, int design) {
        return design > 0 && cf > design * 0.4
                && cf <= design * 1.15;
    }
    private static void parsePd(Map<String, Map<String, String>> ps,
                                Map<String, Map<String, String>> typec,
                                String batt, String usb, String adapterDeep) {
        // Structured evidence ONLY, but collected ACROSS nodes: on
        // RedMagic/Qualcomm the online node (main) and the node carrying
        // usb_type/pd keys (usb/usbpd) are often different, and the old
        // per-node online gate discarded the evidence ("No PD contract
        // reported" while charging, thermal fine). Plugged state is
        // decided separately; evidence is only used while plugged.
        // Never substring-search supported lists; no PD inference from
        // voltage alone; charger-max fallback is labelled honestly.
        boolean pps = false, pd = false, plugged = false, qc = false;
        double liveV = 0, liveA = 0, contractV = 0, contractA = 0;
        int livePrio = -1; // ucsi > usb > policy/other charger nodes
        // Charger current (live) label: STRICTLY live *_now charger-side
        // V+A from the SAME ucsi/usb/policy node. Never max/contract/
        // limit/dumpsys-max, never battery node, never mixed nodes.
        double clV = 0, clA = 0; int clPrio = -1;
        String clSrc = "", clWhy = "no live voltage_now/current_now on ucsi/usb/policy nodes";
        String evidence = "";
        String adapterName = "", adapterId = "", adapterSrc = "";
        double pairMaxV = 0, pairMaxA = 0;
        double contractPairV = 0, contractPairA = 0;
        double livePairV = 0, livePairA = 0; int livePairPrio = -1;
        String battLow = batt.toLowerCase(Locale.US);
        if (battLow.contains("ac powered: true") || battLow.contains("usb powered: true")
                || battLow.contains("wireless powered: true")) plugged = true;
        for (Map.Entry<String, Map<String, String>> e : ps.entrySet()) {
            String name = e.getKey().toLowerCase(Locale.US);
            Map<String, String> m = e.getValue();
            String type = String.valueOf(m.get("type")).toUpperCase(Locale.US);
            boolean batteryNode = name.contains("battery") && !name.contains("qcom");
            boolean ucsiNode = name.contains("ucsi");
            boolean policyNode = name.contains("policy");
            boolean chargerNode = ucsiNode || policyNode || name.contains("usb")
                    || name.contains("pd") || name.equals("main")
                    || name.contains("charger") || name.contains("dc")
                    || name.contains("qcom") || type.contains("USB")
                    || type.contains("MAINS") || type.contains("PD");
            if (chargerNode && num(m, "online") == 1) plugged = true;
            if (batteryNode) {
                double cf = num(m, "charge_full");
                if (cf > 100000) cf /= 1000; // uAh -> mAh
                if (actualFullValid(cf, designMah())) {
                    CACHE.put("actual_full_mah", String.valueOf(Math.round(cf)));
                    if (ctxRef != null) ctxRef.getSharedPreferences("modern_overlay_info", 0)
                            .edit().putLong("actual_full_mah", Math.round(cf)).apply();
                }
            }
            if (chargerNode && !batteryNode) {
                String man = cleanAdapterName(m.get("manufacturer"));
                String model = cleanAdapterName(m.get("model_name"));
                if (model.isEmpty()) model = cleanAdapterName(m.get("product"));
                if (adapterName.isEmpty() && (!man.isEmpty() || !model.isEmpty())) {
                    adapterName = (man + " " + model).trim();
                    adapterSrc = name + " manufacturer/model_name";
                }
                if (adapterId.isEmpty()) {
                    String id = adapterIdText(
                        m.getOrDefault("vendor_id", m.getOrDefault("vendor", "")),
                        m.getOrDefault("product_id", m.getOrDefault("pid", "")));
                    if (!id.isEmpty()) { adapterId = id; adapterSrc = name + " vendor/product id"; }
                }
                double pmv = firstV(m, "pd_voltage_max", "voltage_max");
                double pma = firstA(m, "pd_current_max", "current_max");
                if (pmv > 0 && pma > 0 && pmv * pma > pairMaxV * pairMaxA) {
                    pairMaxV = pmv; pairMaxA = pma;
                }
            }
            // --- protocol evidence (any node, used only while plugged) ---
            String sel = selectedUsbType(m.get("usb_type"));
            if (sel.contains("PPS")) { pps = true; pd = true; evidence = name + " usb_type=" + sel; }
            else if (sel.contains("PD")) { pd = true; evidence = name + " usb_type=" + sel; }
            else if (sel.contains("QC") || sel.contains("DCP")) qc = true;
            String ct = String.valueOf(m.get("charge_type")).toUpperCase(Locale.US);
            if (ct.contains("PPS") || ct.contains("APDO")) { pps = true; pd = true; evidence = name + " charge_type=" + ct; }
            else if (ct.contains("PD")) { pd = true; evidence = name + " charge_type=" + ct; }
            else if (ct.contains("QC")) qc = true;
            for (String k : new String[]{"pd_active", "usbpd_active", "pd_contract_active",
                    "pps_active", "pd_pps_active"}) {
                if (truthy(m.get(k))) {
                    pd = true;
                    if (k.contains("pps")) pps = true;
                    evidence = name + " " + k + "=" + m.get(k);
                }
            }
            String rt = String.valueOf(m.get("real_type")).toUpperCase(Locale.US);
            if ((type.contains("PPS") || rt.contains("PPS") || rt.contains("APDO"))
                    && num(m, "online") == 1) {
                pps = true; pd = true; evidence = name + " type=" + type + " real_type=" + rt;
            } else if ((type.contains("PD") || rt.contains("PD"))
                    && num(m, "online") == 1) {
                pd = true; evidence = name + " type=" + type + " real_type=" + rt;
            }
            if (ucsiNode && num(m, "online") == 1) {
                // UCSI is the USB-C PD controller: online + a plausible
                // charger-side V or A is PD evidence (never battery node).
                double uv = firstV(m, "voltage_now", "voltage_max", "vbus_voltage",
                        "input_voltage_now", "charger_voltage");
                double ua = firstA(m, "current_now", "current_max", "vbus_current",
                        "input_current_now", "charger_current", "input_current_limit");
                if (uv > 0 || ua > 0 || type.contains("PD") || rt.contains("PD")) {
                    pd = true;
                    evidence = name + " ucsi online"
                            + (uv > 0 ? " " + Battery.trim(uv, 2) + "V" : "")
                            + (ua > 0 ? " " + Battery.trim(ua, 2) + "A" : "");
                }
            }
            if (name.contains("usbpd") || name.contains("usb_pd")) {
                double cv = firstV(m, "voltage_now", "voltage_max", "contract_voltage",
                        "negotiated_voltage", "sink_voltage", "pd_voltage_max");
                if (cv > 0 || num(m, "online") == 1) {
                    pd = true; evidence = name + " usbpd node";
                }
            }
            // --- contract V/A (explicit keys, any node incl. battery) ---
            double cv = firstV(m, "pd_voltage_max", "pd_voltage_now", "contract_voltage",
                    "negotiated_voltage", "sink_voltage", "pps_voltage", "apdo_voltage",
                    "max_charging_voltage", "input_voltage_limit");
            double ca = firstA(m, "pd_current_max", "pd_current_now", "contract_current",
                    "negotiated_current", "sink_current", "pps_current", "apdo_current",
                    "max_charging_current", "input_current_limit");
            if (cv > contractV) contractV = cv;
            if (ca > contractA) contractA = ca;
            // Same-node contract pair only (never mix nodes).
            if (!batteryNode && cv > 0 && ca > 0
                    && cv * ca > contractPairV * contractPairA) {
                contractPairV = cv; contractPairA = ca;
            }
            if (chargerNode && !batteryNode) {
                double mv = firstV(m, "voltage_max");
                double ma = firstA(m, "current_max");
                if (mv > contractV) contractV = mv;
                if (ma > contractA) contractA = ma;
                // --- live charger-side V/A (never battery node) ---
                double v = firstV(m, "vbus_voltage", "input_voltage_now",
                        "charger_voltage", "usb_voltage_now", "pd_voltage_now",
                        "voltage_now");
                double a = firstA(m, "vbus_current", "input_current_now",
                        "charger_current", "usb_current_now", "pd_current_now",
                        "current_now");
                int prio = ucsiNode ? 3 : name.contains("usb") ? 2
                        : policyNode ? 1 : 0;
                if (v > 0 && prio > livePrio) {
                    livePrio = prio; liveV = v; liveA = a;
                } else if (v > 0 && prio == livePrio && v > liveV) {
                    liveV = v; liveA = a;
                }
                // Live pair strictly from ONE node.
                if (v > 0 && a > 0 && prio > livePairPrio) {
                    livePairPrio = prio; livePairV = v; livePairA = a;
                }
            }
            if ((ucsiNode || policyNode || name.contains("usb")) && !batteryNode) {
                String vKey = "", aKey = ""; double v = 0, a = 0;
                for (String k : new String[]{"voltage_now", "vbus_voltage",
                        "input_voltage_now", "charger_voltage",
                        "usb_voltage_now", "pd_voltage_now"}) {
                    double x = scaleV(num(m, k));
                    if (validV(x)) { v = x; vKey = k; break; }
                }
                for (String k : new String[]{"current_now", "vbus_current",
                        "input_current_now", "charger_current",
                        "usb_current_now", "pd_current_now"}) {
                    double x = scaleA(num(m, k));
                    if (validA(x)) { a = x; aKey = k; break; }
                }
                boolean onlineKnown = m.containsKey("online");
                if ((v > 0 || a > 0) && onlineKnown && num(m, "online") != 1) {
                    clWhy = name + " live keys present but node offline";
                } else if (v > 0 && a > 0) {
                    int prio = ucsiNode ? 3 : name.contains("usb") ? 2 : 1;
                    if (prio > clPrio) {
                        clPrio = prio; clV = v; clA = a;
                        clSrc = name + " " + vKey + "/" + aKey;
                    }
                } else if (v > 0 || a > 0) {
                    clWhy = name + " live " + (v > 0 ? "voltage only, no live current"
                            : "current only, no live voltage");
                }
            }
        }
        // Type-C partner + PD revision = PD partner evidence.
        boolean partner = false, revision = false, sink = false, source = false;
        String pdRevision = "";
        for (Map.Entry<String, Map<String, String>> e : typec.entrySet()) {
            String n = e.getKey().toLowerCase(Locale.US);
            Map<String, String> m = e.getValue();
            if (n.contains("partner")) partner = true;
            String rev = String.valueOf(m.get("usb_power_delivery_revision"));
            if (!rev.equals("null") && !rev.trim().isEmpty() && !rev.trim().equals("0")
                    && !rev.trim().equals("0.0")) { revision = true; pdRevision = rev.trim(); }
            String role = String.valueOf(m.get("power_role")).toLowerCase(Locale.US);
            if (role.contains("[sink]") || role.equals("sink")) sink = true;
            if (role.contains("[source]") || role.equals("source")) source = true;
        }
        if (partner && revision && sink) { pd = true; evidence = "typec partner+revision+sink"; }
        String usbLow = usb.toLowerCase(Locale.US);
        if (usbLow.contains("pps") && (usbLow.contains("pd") || usbLow.contains("contract")
                || usbLow.contains("negotiat"))) { pps = true; pd = true; evidence = "dumpsys usb PPS"; }
        else if (usbLow.contains("pd contract") || usbLow.contains("negotiated")
                || usbLow.contains("usbpd")) { pd = true; evidence = "dumpsys usb PD"; }
        boolean otgSource = source && !sink
                && !battLow.contains("ac powered: true");
        if (!plugged || otgSource) {
            chargerLiveSource = "unavailable · not plugged in";
            return; // unplugged/OTG: hide, not "No PD"
        }
        // Deep adapter identity (Charger Data page only): manufacturer/
        // product strings, VID:PID, PDO list. Sanitized, never guessed.
        if (adapterDeep != null && !adapterDeep.isEmpty()) {
            for (String line : adapterDeep.split("\n")) {
                String low = line.toLowerCase(Locale.US);
                java.util.regex.Matcher mm = P_ADAPTER_NAME.matcher(line);
                if (adapterName.isEmpty() && mm.find()
                        && !low.contains("battery")) {
                    String n = cleanAdapterName(mm.group(1));
                    if (!n.isEmpty()) { adapterName = n; adapterSrc = "typec/usbpd identity"; }
                }
                java.util.regex.Matcher idm = P_ADAPTER_ID.matcher(line);
                if (adapterId.isEmpty() && idm.find()) {
                    adapterId = adapterIdText(idm.group(1), idm.group(2));
                    if (!adapterId.isEmpty()) adapterSrc = "PD identity VID:PID";
                }
            }
            String pdos = parsePdos(adapterDeep);
            if (!pdos.isEmpty()) CACHE.put("adapter_pdos", pdos);
            String protos = parseProtocols(adapterDeep, pdRevision);
            if (!protos.isEmpty()) CACHE.put("adapter_protocols", protos);
        }
        if (!adapterName.isEmpty()) CACHE.put("adapter_name", adapterName);
        if (!adapterId.isEmpty()) CACHE.put("adapter_id", adapterId);
        if (!adapterSrc.isEmpty()) CACHE.put("adapter_source", adapterSrc);
        if (!pdRevision.isEmpty()) CACHE.put("adapter_revision", pdRevision);
        if (clV == 0 || clA == 0) {
            // Clearly-current fallbacks only: vendor explicit live
            // vbus/charger *_now fields, or a ZTE_USB log line whose
            // timestamp is within 30s of now (marked "(log)"). Old
            // log lines and
            // max/contract fields never become charger_live.
            double[] vl = vendorLive(usb);
            if (vl != null) { clV = vl[0]; clA = vl[1]; clSrc = "vendor live vbus/charger fields"; }
            else {
                double[] zl = recentZteUsb(usb, System.currentTimeMillis());
                if (zl != null) { clV = zl[0]; clA = zl[1];
                    clSrc = "logcat ZTE_USB (timestamp <30s old)"; }
            }
        }
        if (clV > 0 && clA > 0) {
            CACHE.put("charger_live", Battery.trim(clV, 2) + "V-"
                    + Battery.trim(clA, 2) + "A \u00b7 "
                    + Battery.trim(clV * clA, 0) + "W"
                    + (clSrc.startsWith("logcat") ? " (log)" : ""));
            chargerLiveSource = clSrc;
        } else {
            chargerLiveSource = "unavailable \u00b7 " + clWhy
                    + " (max/contract values are not live)";
        }
        // dumpsys battery max charging V/A: charger contract evidence
        // (Android BatteryManager max charging voltage/current, µV/µA).
        double maxV = dumpsysMax(batt, true), maxA = dumpsysMax(batt, false);
        if (contractV == 0 && maxV > 0) contractV = maxV;
        if (contractA == 0 && maxA > 0) contractA = maxA;
        // Live negotiated (ucsi first) beats contract/max ceilings:
        // ucsi voltage_max may be the 20V PDO ceiling, not the 9V contract.
        // Adapter max AVAILABLE now: negotiated contract ceiling
        // (dumpsys max pair preferred, else same-node pd/voltage_max+
        // current_max pair). Not adapter nameplate total.
        String adapterMax = adapterMaxText(maxV, maxA);
        if (adapterMax.isEmpty()) adapterMax = adapterMaxText(pairMaxV, pairMaxA);
        if (adapterMax.isEmpty())
            adapterMax = adapterMaxText(contractPairV, contractPairA);
        if (!adapterMax.isEmpty()) CACHE.put("adapter_max", adapterMax);
        CACHE.put("adapter_protocol", pd ? (pps || (validV(liveV) && !isStandardPdVoltage(liveV))
                ? "PD PPS" : "PD") : qc ? "QC" : "AC");
        // Pick (V,A) from the SAME tier, never mixed: live pair,
        // else dumpsys max pair, else same-node contract/max pair.
        // PPS inferred from non-standard voltage ONLY when live.
        if (pd && validV(liveV) && !isStandardPdVoltage(liveV))
            pps = true;
        double showV = 0, showA = 0; String tier = "";
        if (livePairV > 0 && livePairA > 0) {
            showV = livePairV; showA = livePairA;
        } else if (maxV > 0 && maxA > 0) {
            showV = maxV; showA = maxA; tier = " max";
        } else if (contractPairV > 0 && contractPairA > 0) {
            showV = contractPairV; showA = contractPairA;
            tier = " contract";
        } else if (pairMaxV > 0 && pairMaxA > 0) {
            showV = pairMaxV; showA = pairMaxA; tier = " max";
        } else if (liveV > 0) {
            showV = liveV; // live voltage only, no invented amps
        }
        if (pd) {
            pdSource = evidence + (maxV > 0 ? " · max " + Battery.trim(maxV, 2)
                    + "V/" + Battery.trim(maxA, 2) + "A (dumpsys battery)" : "");
            String kind = pps ? "PD PPS" : "PD";
            if (!validV(showV)) { CACHE.put("pd_protocol", kind); return; }
            String aPart = validA(showA) ? " " + Battery.trim(showA, 2) + "A" : "";
            String wPart = validA(showA) ? " · " + Battery.trim(showV * showA, 0) + "W" : "";
            CACHE.put("pd_protocol", kind + tier + " "
                    + Battery.trim(showV, 2) + "V" + aPart + wPart);
            return;
        }
        double cmV = maxV > 0 && maxA > 0 ? maxV
                : contractPairV > 0 ? contractPairV : pairMaxV;
        double cmA = maxV > 0 && maxA > 0 ? maxA
                : contractPairV > 0 ? contractPairA : pairMaxA;
        if (validV(cmV) && validA(cmA)) {
            // Honest charger max V/A (same-tier pair only, never
            // live voltage_now, never cross-node maxima) without
            // claiming PD/QC protocol.
            pdSource = (qc ? "QC/no PD evidence" : "no PD evidence")
                    + " · charger max from " + (maxV > 0 ? "dumpsys battery" : "sysfs");
            CACHE.put("pd_protocol", "Charger max " + Battery.trim(cmV, 2) + "V "
                    + Battery.trim(cmA, 2) + "A · "
                    + Battery.trim(cmV * cmA, 0) + "W");
            return;
        }
        pdSource = qc ? "QC charger, no PD evidence" : "no PD evidence in sources";
        CACHE.put("pd_protocol", "No PD");
    }

    private static void parseThermal(Map<String, Double> zones) {
        double cpu = -1, gpu = -1, skin = -1, hot = -1; String hotName = "";
        for (Map.Entry<String, Double> e : zones.entrySet()) {
            String n = e.getKey(); double t = e.getValue();
            if (t > hot) { hot = t; hotName = n; }
            if ((n.contains("cpu") || n.contains("cpuss") || n.contains("silver")
                    || n.contains("gold") || n.contains("prime")) && t > cpu) cpu = t;
            if ((n.contains("gpu") || n.contains("gpuss")) && t > gpu) gpu = t;
            if (n.contains("skin") && t > skin) skin = t;
        }
        if (cpu > 0) CACHE.put("cpu_temp", Battery.trim(cpu, 0) + "°C");
        if (gpu > 0) CACHE.put("gpu_temp", Battery.trim(gpu, 0) + "°C");
        if (skin > 0) CACHE.put("skin_temp", Battery.trim(skin, 0) + "°C");
        if (hot > 0) CACHE.put("hottest_zone",
                Battery.trim(hot, 0) + "°C " + hotName.replace("-thermal", ""));
    }

    private static void parseGpu(String line) {
        if (line.isEmpty()) return;
        Map<String, String> kv = new HashMap<>();
        for (String tok : line.substring(4).trim().split("\\s+")) {
            int eq = tok.indexOf('=');
            if (eq > 0) kv.put(tok.substring(0, eq), tok.substring(eq + 1));
        }
        String busy = kv.getOrDefault("busy", "").replace("%", "");
        if (busy.isEmpty()) {
            // kgsl gpubusy = "busy_ticks total_ticks" (script joins with _)
            String b2 = kv.getOrDefault("busy2", "");
            // Owner raw: busy2=__84592_1011095 (leading spaces -> __)
            java.util.List<String> nums = new ArrayList<>();
            java.util.regex.Matcher nm = java.util.regex.Pattern
                    .compile("\\d+").matcher(b2);
            while (nm.find()) nums.add(nm.group());
            if (nums.size() >= 2) {
                try {
                    double bt = Double.parseDouble(nums.get(nums.size() - 2));
                    double tt = Double.parseDouble(nums.get(nums.size() - 1));
                    if (tt > 0 && bt >= 0 && bt <= tt)
                        busy = String.valueOf(Math.round(bt * 100.0 / tt));
                } catch (Exception ignored) {}
            }
        }
        double freq = Double.NaN;
        try { freq = Double.parseDouble(kv.getOrDefault("freq", "")); } catch (Exception ignored) {}
        if (Double.isNaN(freq) || freq == 0) {
            try { freq = Double.parseDouble(kv.getOrDefault("clock", "")); } catch (Exception ignored) {}
        }
        StringBuilder sb = new StringBuilder();
        if (!busy.isEmpty()) {
            try { double bv = Double.parseDouble(busy);
                if (bv >= 0 && bv <= 100) sb.append("GPU ").append(Math.round(bv)).append("%"); }
            catch (Exception ignored) {}
        }
        if (!Double.isNaN(freq) && freq > 0) {
            double mhz = freq > 10_000_000 ? freq / 1_000_000.0  // Hz
                    : freq > 100_000 ? freq / 1000.0 : freq;     // kHz / MHz
            if (sb.length() > 0) sb.append(" ");
            sb.append(Battery.trim(mhz, 0)).append("MHz");
        }
        if (sb.length() > 0) CACHE.put("gpu", sb.toString());
    }

    /** Result of one frame source parse (FPS/frametime/1% low). */
    static final class FrameResult {
        boolean ok; String fps = "", frametime = "", low1 = "";
        int rows, parsed; String reject = "";
    }

    /** Shared cadence math from sorted unique frame timestamps
     *  (ns, CLOCK_MONOTONIC): last-2s intervals -> FPS, median
     *  frametime, worst-1% low. minIntervals differs per source. */
    private static FrameResult cadence(List<Long> ts, long nowNs,
            int minIntervals, FrameResult r) {
        Collections.sort(ts);
        for (int i = ts.size() - 1; i > 0; i--)
            if (ts.get(i).equals(ts.get(i - 1))) ts.remove(i);
        r.parsed = ts.size();
        if (ts.size() < minIntervals + 1) {
            r.reject = "few-frames"; return r;
        }
        long last = ts.get(ts.size() - 1);
        long age = nowNs - last;
        if (age < 0 || age > 5_000_000_000L) {
            r.reject = "stale"; return r;
        }
        List<Long> recent = new ArrayList<>();
        for (int i = 1; i < ts.size(); i++) {
            if (ts.get(i) < last - 2_000_000_000L) continue;
            long d = ts.get(i) - ts.get(i - 1);
            if (d > 0 && d < 1_000_000_000L) recent.add(d);
        }
        if (recent.size() < minIntervals) {
            r.reject = "few-recent"; return r;
        }
        List<Long> sorted = new ArrayList<>(recent);
        Collections.sort(sorted);
        double medianMs = sorted.get(sorted.size() / 2) / 1_000_000.0;
        int worst = Math.max(1, (int) Math.ceil(sorted.size() * 0.01));
        double worstAvgMs = 0;
        for (int i = sorted.size() - worst; i < sorted.size(); i++)
            worstAvgMs += sorted.get(i) / 1_000_000.0;
        worstAvgMs /= worst;
        double spanSec = 0;
        for (long d : recent) spanSec += d / 1e9;
        if (spanSec <= 0.2) { r.reject = "short-span"; return r; }
        double fps = recent.size() / spanSec;
        if (fps < 5 || fps > 240) { r.reject = "bad-fps"; return r; }
        r.ok = true;
        r.fps = Math.round(fps) + " FPS";
        r.frametime = Battery.trim(medianMs, 1) + "ms";
        if (worstAvgMs > 0)
            r.low1 = Math.round(1000.0 / worstAvgMs) + " FPS 1%";
        return r;
    }

    /** gfxinfo framestats lines, header-driven columns (Android 16
     *  inserted FrameTimelineVsyncId etc: IntendedVsync=2,
     *  FrameCompleted=17; old header 1/13). HWUI View frames only. */
    static FrameResult parseGfxFrames(List<String> lines, long nowNs) {
        FrameResult r = new FrameResult();
        int intendedCol = 1, completedCol = 13;
        List<Long> ts = new ArrayList<>();
        if (lines != null) for (String line : lines) {
            if (line == null) continue;
            String t = line.trim();
            if (t.contains("IntendedVsync")
                    && t.contains("FrameCompleted")) {
                String[] h = t.split(",");
                for (int i = 0; i < h.length; i++) {
                    if ("IntendedVsync".equals(h[i].trim()))
                        intendedCol = i;
                    if ("FrameCompleted".equals(h[i].trim()))
                        completedCol = i;
                }
                continue;
            }
            if (!t.contains(",")) continue;
            r.rows++;
            String[] c = t.split(",");
            if (c.length <= Math.max(intendedCol, completedCol))
                continue;
            try {
                long intended = Long.parseLong(c[intendedCol].trim());
                long completed = Long.parseLong(c[completedCol].trim());
                if (intended > 0 && completed > intended)
                    ts.add(intended);
            } catch (Exception ignored) {}
        }
        if (r.rows == 0) { r.reject = "no-rows"; return r; }
        return cadence(ts, nowNs, 30, r);
    }

    /** SurfaceFlinger --latency lines: refresh period, then
     *  desired/actual-present/acquire timestamps. Actual present
     *  (col 2) is the displayed cadence, incl. game surfaces.
     *  Android 15/16 may return only the refresh line: honest
     *  reject, caller falls through to gfxinfo. */
    static FrameResult parseSfLatency(List<String> lines, long nowNs) {
        FrameResult r = new FrameResult();
        List<Long> ts = new ArrayList<>();
        if (lines != null) for (String line : lines) {
            if (line == null) continue;
            String[] c = line.trim().split("\\s+");
            if (c.length < 3) continue;
            r.rows++;
            try {
                long present = Long.parseLong(c[1].trim());
                if (present > 0 && present != Long.MAX_VALUE)
                    ts.add(present);
            } catch (Exception ignored) {}
        }
        if (r.rows == 0) { r.reject = "only-refresh"; return r; }
        return cadence(ts, nowNs, 10, r);
    }

    /** Prefer valid SurfaceFlinger (true displayed frames, games
     *  included); else gfxinfo; else no value, never a placeholder.
     *  Records lastFrameDiag for the report/debug log. */
    private static void parseFrameSources(List<String> frameLines,
            List<String> sfLatLines, String pkg, String sfLayer,
            int sfListCount) {
        long nowNs = System.nanoTime();
        FrameResult sf = parseSfLatency(sfLatLines, nowNs);
        FrameResult gfx = parseGfxFrames(frameLines, nowNs);
        FrameResult use = sf.ok ? sf : gfx.ok ? gfx : null;
        String source = sf.ok ? "surfaceflinger"
                : gfx.ok ? "gfxinfo" : "none";
        lastFrameDiag = "frame pkg=" + (pkg.isEmpty() ? "-" : pkg)
                + " gfxRows=" + gfx.rows + " gfxParsed=" + gfx.parsed
                + " gfxReject=" + (gfx.reject.isEmpty() ? "-" : gfx.reject)
                + " sfLayers=" + sfListCount
                + " sfLayer=" + (sfLayer.isEmpty() ? "-" : sfLayer)
                + " sfRows=" + sf.rows + " sfParsed=" + sf.parsed
                + " sfReject=" + (sf.reject.isEmpty() ? "-" : sf.reject)
                + " source=" + source;
        if (use == null) return;
        CACHE.put("fps", use.fps);
        CACHE.put("frametime", use.frametime);
        if (!use.low1.isEmpty()) CACHE.put("low1", use.low1);
    }

}
