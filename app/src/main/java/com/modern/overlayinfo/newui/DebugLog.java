package com.modern.overlayinfo.newui;

import android.content.Context;
import android.os.Debug;
import android.os.Handler;
import android.os.Process;
import android.os.Looper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Debug mode rewritten v1.10.10: per-function health for EVERY
 *  function (new functions MUST log via log()/fn() so they appear
 *  here), error counts, anti-spam sampling of overlay updates,
 *  resources/background in every report. 500-event ring, default ON,
 *  persisted to filesDir/debug.log in batches, sanitized (no serial/IMEI/
 *  MAC/address/fingerprint, long digit runs masked). Counters prove overlay
 *  flashing: window add/remove/updateViewLayout/text-set per label + /min,
 *  Root/Shizuku fetch count/duration/result. Logs stay on device until the
 *  user copies/shares them. */
final class DebugLog {
    static final int MAX_EVENTS = 500;
    static final String PREF = "debug_log_enabled";
    private static final Object LOCK = new Object();
    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>(); // formatted lines
    private static final ArrayDeque<String> CATS = new ArrayDeque<>();
    // per-label counters [add, remove, update, text]
    private static final Map<String, long[]> LABEL = new TreeMap<>();
    private static final ArrayDeque<Long> ADD_T = new ArrayDeque<>(),
            REM_T = new ArrayDeque<>(), UPD_T = new ArrayDeque<>(),
            TXT_T = new ArrayDeque<>();
    private static final Map<String, long[]> FN = new TreeMap<>(); // [events, errors, lastMs]
    private static final Map<String, String> FN_LAST = new TreeMap<>();
    private static long suppressed = 0;
    private static long evictedLogEvents = 0;
    // Per-function CPU profile (v1.10.13): [calls, cpuNs, wallNs, maxWallNs]
    // measured with thread CPU time, so "which function eats CPU"
    // is answered with numbers, not event counts.
    private static final Map<String, long[]> PROFILE = new TreeMap<>();
    private static long profileSinceMs = System.currentTimeMillis();
    private static final Map<String, Long> UPDATE_SAMPLE = new HashMap<>();
    static final String[] FUNCTIONS = {"SYSTEM","OVERLAY","ANIM","MODE","BATTERY","ROOT","SHIZUKU","PRECISE","LYRICS","BROADCAST","NOTIFICATION","QS","ALERT","SETTINGS","ERROR"};
    private static long fetchCount, fetchOk, fetchFail, fetchMsTotal, fetchMsLast;
    private static String fetchSource = "-", fetchResult = "-";
    private static volatile boolean enabled = true, initialized = false;
    private static volatile boolean paused = false;
    private static Context app;
    private static Handler handler;
    private static int dirty = 0;
    private static boolean crashHooked = false;

    private DebugLog() {}

    static void init(Context c) {
        if (c == null) return;
        app = c.getApplicationContext();
        try {
            enabled = app.getSharedPreferences("modern_overlay_info",
                    Context.MODE_PRIVATE).getBoolean(PREF, true);
        } catch (Throwable ignored) {}
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        if (!initialized) {
            initialized = true;
            installCrashHandler();
            // File load off the main thread; loaded lines are
            // merged before any events logged meanwhile.
            if (!Exec.disk(() -> {
                loadFile();
                log("SYSTEM", "debug log init enabled=" + enabled
                        + " events=" + size());
            })) {
                loadFile();
                log("SYSTEM", "debug log init enabled=" + enabled
                        + " events=" + size());
            }
        }
    }
    static boolean enabled() { return enabled; }
    static boolean paused() { return paused; }
    /** Pause/resume capture (owner v1.10.12): paused = no new
     *  events/counters recorded; marker itself is logged. */
    static void setPaused(boolean p) {
        paused = p;
        synchronized (LOCK) {
            addLocked("SYSTEM", "debug log " + (p ? "PAUSED" : "RESUMED"));
        }
        flush();
    }
    static void setEnabled(Context c, boolean on) {
        init(c);
        enabled = on;
        try {
            app.getSharedPreferences("modern_overlay_info", Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF, on).apply();
        } catch (Throwable ignored) {}
        // Log the toggle itself even when turning off, then flush.
        synchronized (LOCK) { addLocked("SYSTEM", "debug log " + (on ? "ON" : "OFF")); }
        flush();
    }
    static int size() { synchronized (LOCK) { return EVENTS.size(); } }

    /** Redact secrets from any persisted log line (Phase 4):
     *  api_key/apikey/X-API-Key/token/access_token/auth values in
     *  key=value, key: value and URL-query forms, and Bearer
     *  tokens. Pure/testable. Song titles/artists are redacted by
     *  Lyrics before recordAttempt reaches here; this is the
     *  defence-in-depth layer for every category. */
    private static final java.util.regex.Pattern P_BEARER =
            java.util.regex.Pattern.compile(
                    "(?i)\\bBearer\\s+[^\\s,;]+");
    private static final java.util.regex.Pattern P_SECRET_KV =
            java.util.regex.Pattern.compile(
                    "(?i)(x-api-key|api[_-]?key|access[_-]?token"
                    + "|refresh[_-]?token|auth[_-]?token|token|apikey"
                    + "|bc_weatherapi_key|bc_owm_key|appid|key"
                    + "|authorization|password|secret)"
                    + "(\\s*[:=]\\s*)([^\\s&,;]+)");
    private static final java.util.regex.Pattern P_URL_QUERY =
            java.util.regex.Pattern.compile(
                    "(?i)(https?://[^\\s?]+)\\?[^\\s]*");
    private static final java.util.regex.Pattern P_LONG_DIGITS =
            java.util.regex.Pattern.compile("\\d{10,}");
    static String redactSecrets(String line) {
        if (line == null) return "";
        String r = P_BEARER.matcher(line)
                .replaceAll("Bearer [redacted]");
        r = P_SECRET_KV.matcher(r).replaceAll("$1$2[redacted]");
        // URL query carrying lyric text / keys: drop the whole query.
        r = P_URL_QUERY.matcher(r).replaceAll("$1?[redacted]");
        return r;
    }
    static String sanitize(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n")) {
            String low = line.toLowerCase(Locale.US);
            if (low.contains("serial") || low.contains("imei")
                    || low.contains("mac address") || low.contains("fingerprint")
                    || low.contains("id_header") || low.contains("vdo")) continue;
            line = redactSecrets(line);
            // Mask long digit runs (ids) but keep short readings.
            line = P_LONG_DIGITS.matcher(line).replaceAll("\u2026");
            if (out.length() > 0) out.append(" | ");
            out.append(line.trim());
        }
        String r = out.toString();
        return r.length() > 400 ? r.substring(0, 400) + "\u2026" : r;
    }
    static boolean filterMatches(String filter, String cat) {
        if (filter == null || "All".equals(filter)) return true;
        if ("Overlay".equals(filter))
            return "OVERLAY".equals(cat) || "ANIM".equals(cat) || "MODE".equals(cat);
        if ("Root".equals(filter))
            return "ROOT".equals(cat) || "SHIZUKU".equals(cat) || "PRECISE".equals(cat);
        if ("Errors".equals(filter)) return "ERROR".equals(cat);
        if ("Broadcast".equals(filter)) return "BROADCAST".equals(cat);
        if ("Lyrics".equals(filter)) return "LYRICS".equals(cat);
        if ("Battery".equals(filter)) return "BATTERY".equals(cat) || "NOTIFICATION".equals(cat) || "ALERT".equals(cat);
        return filter.equalsIgnoreCase(cat);
    }
    private static final SimpleDateFormat STAMP =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static String stamp(long ms) {
        synchronized (STAMP) { return STAMP.format(new Date(ms)); }
    }
    private static void addLocked(String cat, String msg) {
        long[] f = FN.get(cat); if (f == null) { f = new long[3]; FN.put(cat, f); }
        f[0]++; if ("ERROR".equals(cat)) f[1]++; f[2] = System.currentTimeMillis();
        String clean = sanitize(msg);
        FN_LAST.put(cat, clean);
        String line = stamp(System.currentTimeMillis()) + " " + cat + " " + clean;
        EVENTS.addLast(line); CATS.addLast(cat);
        while (EVENTS.size() > MAX_EVENTS) {
            EVENTS.pollFirst(); CATS.pollFirst();
            evictedLogEvents++;
        }
        dirty++;
        scheduleFlushLocked();
    }
    static void log(String cat, String msg) {
        if (!enabled || paused) return;
        synchronized (LOCK) { addLocked(cat, msg); }
    }
    /** Per-function debug entry: every new function calls this. */
    static void fn(String function, boolean ok, String detail) {
        log(function == null ? "SYSTEM" : function.toUpperCase(Locale.US),
                (ok ? "ok " : "FAIL ") + (detail == null ? "" : detail));
        if (!ok) synchronized (LOCK) {
            String k = function == null ? "SYSTEM" : function.toUpperCase(Locale.US);
            long[] f = FN.get(k); if (f != null) f[1]++;
        }
    }
    /** Start a CPU profile section; returns an opaque token.
     *  Must be ended on the SAME thread (thread CPU time). */
    static long[] profileStart() {
        if (!enabled || paused) return null; // zero work when off
        long cpu = -1;
        try { cpu = Debug.threadCpuTimeNanos(); } catch (Throwable ignored) {}
        return new long[]{cpu, System.nanoTime()};
    }
    static void profileEnd(String function, long[] token) {
        if (token == null || function == null) return;
        long cpu = -1;
        try { cpu = Debug.threadCpuTimeNanos(); } catch (Throwable ignored) {}
        long wallNs = Math.max(0, System.nanoTime() - token[1]);
        long cpuNs = (cpu >= 0 && token[0] >= 0)
                ? Math.max(0, cpu - token[0]) : -1;
        recordProfile(function, cpuNs, wallNs);
    }
    /** Pure aggregation (testable): cpuNs -1 = not reported. */
    static void recordProfile(String function, long cpuNs, long wallNs) {
        synchronized (LOCK) {
            long[] a = PROFILE.get(function);
            if (a == null) { a = new long[4]; PROFILE.put(function, a); }
            a[0]++;
            if (cpuNs >= 0) a[1] += cpuNs;
            a[2] += Math.max(0, wallNs);
            if (wallNs > a[3]) a[3] = wallNs;
        }
    }
    /** Sorted by CPU time desc: who eats CPU, honestly. Nested
     *  sections double-count by design (tick includes its parts);
     *  share is of profiled CPU, process CPU shown for scale. */
    static String cpuProfile() {
        synchronized (LOCK) {
            if (PROFILE.isEmpty()) return "(no profiled sections yet)";
            long totalCpuNs = 0;
            for (long[] a : PROFILE.values()) totalCpuNs += a[1];
            List<Map.Entry<String, long[]>> rows =
                    new ArrayList<>(PROFILE.entrySet());
            rows.sort((x, y) -> Long.compare(y.getValue()[1],
                    x.getValue()[1]));
            StringBuilder sb = new StringBuilder();
            long procMs = -1;
            try { procMs = Process.getElapsedCpuTime(); }
            catch (Throwable ignored) {}
            sb.append("profiledCpu=").append(totalCpuNs / 1000000)
              .append("ms processCpu=")
              .append(procMs < 0 ? "not reported" : procMs + "ms")
              .append(" sinceMs=").append(
                      Math.max(0, System.currentTimeMillis()
                              - profileSinceMs))
              .append(" (nested sections overlap; profiled=calling-thread only, processCpu also includes render/GC/native threads)\n");
            for (Map.Entry<String, long[]> e : rows) {
                long[] a = e.getValue();
                double cpuMs = a[1] / 1000000.0;
                double share = totalCpuNs > 0
                        ? 100.0 * a[1] / totalCpuNs : 0;
                sb.append(String.format(Locale.US,
                        "%s calls=%d cpu=%.1fms share=%.1f%% "
                        + "avgCpu=%.3fms wall=%.1fms maxWall=%.1fms\n",
                        e.getKey(), a[0], cpuMs, share,
                        a[0] > 0 ? cpuMs / a[0] : 0,
                        a[2] / 1000000.0, a[3] / 1000000.0));
            }
            return sb.toString().trim();
        }
    }
    static String functionHealth() {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            java.util.Set<String> keys = new TreeSet<>(Arrays.asList(FUNCTIONS));
            keys.addAll(FN.keySet());
            for (String k : keys) {
                long[] f = FN.get(k);
                sb.append(k).append(" events=").append(f == null ? 0 : f[0])
                  .append(" errors=").append(f == null ? 0 : f[1]);
                String last = FN_LAST.get(k);
                if (last != null && !last.isEmpty()) sb.append(" last=").append(last);
                sb.append('\n');
            }
            sb.append("suppressedSpam=").append(suppressed);
            return sb.toString();
        }
    }
    static void error(String where, Throwable t) {
        log("ERROR", where + ": " + (t == null ? "?"
                : t.getClass().getSimpleName() + " " + t.getMessage()));
    }
    /** Overlay window operation counter + event. action add/remove/update/text */
    static void overlay(String label, String action, String detail) {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            long[] c = LABEL.get(label);
            if (c == null) { c = new long[4]; LABEL.put(label, c); }
            ArrayDeque<Long> q;
            if ("add".equals(action)) { c[0]++; q = ADD_T; }
            else if ("remove".equals(action)) { c[1]++; q = REM_T; }
            else if ("update".equals(action)) { c[2]++; q = UPD_T; }
            else { c[3]++; q = TXT_T; }
            q.addLast(now); prune(q, now);
            boolean spam = false;
            if ("update".equals(action)) {
                Long last = UPDATE_SAMPLE.get(label);
                if (last != null && now - last < 1000) { spam = true; suppressed++; }
                else UPDATE_SAMPLE.put(label, now);
            }
            if (enabled && !paused && !spam) addLocked("OVERLAY", action + " " + label
                    + (detail == null || detail.isEmpty() ? "" : " · " + detail));
        }
    }
    static void fetch(String source, boolean ok, long durationMs, String detail) {
        synchronized (LOCK) {
            fetchCount++; if (ok) fetchOk++; else fetchFail++;
            fetchMsTotal += Math.max(0, durationMs); fetchMsLast = durationMs;
            fetchSource = source; fetchResult = ok ? "ok" : "fail";
            if (enabled && !paused) addLocked("Root".equals(source) ? "ROOT" : "SHIZUKU",
                    "precise fetch " + (ok ? "ok" : "FAIL") + " · " + durationMs + "ms"
                            + (detail == null || detail.isEmpty() ? "" : " · " + detail));
        }
    }
    private static void prune(ArrayDeque<Long> q, long now) {
        while (!q.isEmpty() && now - q.peekFirst() > 60000) q.pollFirst();
    }
    static int[] perMinute() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            prune(ADD_T, now); prune(REM_T, now); prune(UPD_T, now); prune(TXT_T, now);
            return new int[]{ADD_T.size(), REM_T.size(), UPD_T.size(), TXT_T.size()};
        }
    }
    static String fetchSummary() {
        synchronized (LOCK) {
            if (fetchCount == 0) return "no fetch yet";
            long avg = fetchMsTotal / Math.max(1, fetchCount);
            int pct = (int) Math.round(100.0 * fetchOk / fetchCount);
            return fetchSource + " · " + fetchCount + " fetches · " + pct
                    + "% ok · last " + fetchMsLast + "ms · avg " + avg + "ms";
        }
    }
    static long fetchCount() { synchronized (LOCK) { return fetchCount; } }
    static String labelCounters() {
        synchronized (LOCK) {
            if (LABEL.isEmpty()) return "(no overlay window ops yet)";
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, long[]> e : LABEL.entrySet()) {
                long[] c = e.getValue();
                sb.append(e.getKey()).append(" add=").append(c[0])
                        .append(" remove=").append(c[1])
                        .append(" update=").append(c[2])
                        .append(" text=").append(c[3]).append('\n');
            }
            return sb.toString().trim();
        }
    }
    /** Latest-first? No: chronological, newest at bottom (scroll to end). */
    static String snapshot(String filter) {
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            Iterator<String> li = EVENTS.iterator(), ci = CATS.iterator();
            while (li.hasNext()) {
                String line = li.next(), cat = ci.next();
                if (filterMatches(filter, cat)) sb.append(line).append('\n');
            }
            return sb.toString().trim();
        }
    }
    static int countFor(String filter) {
        synchronized (LOCK) {
            int n = 0;
            for (String cat : CATS) if (filterMatches(filter, cat)) n++;
            return n;
        }
    }
    private static String safeLines(String text) {
        // Defence in depth for export sections: drop any line
        // carrying identifiers, redact secrets/URL queries.
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            String low = line.toLowerCase(Locale.US);
            if (low.contains("serial") || low.contains("imei")
                    || low.contains("mac address")
                    || low.contains("fingerprint")
                    || low.contains("android_id")) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(redactSecrets(line));
        }
        return sb.toString();
    }
    /** Section 1: active config/policy at export time. Label
     *  IDs only, never values; feature flags read directly
     *  (no migrate/getAll, so a disabled Broadcast stays
     *  zero-work even while exporting). */
    static String activeState() {
        StringBuilder sb = new StringBuilder();
        sb.append("debugEnabled=").append(enabled)
          .append(" debugPaused=").append(paused);
        if (app == null) {
            sb.append("\n(unavailable: no context)");
            return safeLines(sb.toString());
        }
        try {
            Store store = new Store(app);
            Store.Mode m = store.currentMode();
            boolean fg = ResourceStats.isForeground();
            sb.append("\nmode id=").append(m.id)
              .append(" type=").append(m.type)
              .append(" intervalMs=").append(m.intervalMs)
              .append(" draggable=").append(m.draggable)
              .append(" overlayOn=").append(store.overlayOn())
              .append(" autoMode=").append(store.autoMode())
              .append(" chargeOnly=")
              .append(OverlayService.debugChargeOnly())
              .append(" screenOn=")
              .append(OverlayService.debugScreenOn())
              .append(" appForeground=").append(fg);
            sb.append("\nleft=").append(m.leftLabels)
              .append(" center=").append(m.centerLabels)
              .append(" right=").append(m.labels);
            sb.append('\n').append(BackgroundCpu.describe(fg,
                    m.intervalMs, "gaming".equals(m.type)));
            sb.append("\nlyrics_translation=")
              .append(store.getBool("lyrics_translation", false))
              .append(" lyrics_google_translate=")
              .append(store.getBool("lyrics_google_translate", false))
              .append(" lyrics_translate_lang=")
              .append(store.getStr("lyrics_translate_lang", "en"))
              .append(" lyrics_anim_ms=").append(store.lyricsAnimMs())
              .append(" lyrics_shadow_backdrop=")
              .append(store.lyricsShadowBackdrop())
              .append(" lyrics_shadow_amount_pct=")
              .append(store.getInt("lyrics_shadow_amount_pct", 85))
              .append(" lyrics_backdrop_alpha_pct=")
              .append(store.getInt("lyrics_backdrop_alpha_pct", 45))
              .append(" lyrics_row_gap_dp=")
              .append(store.getInt("lyrics_row_gap_dp", 0));
            sb.append("\nlyricsMaster=")
              .append(Lyrics.masterOn(store))
              .append(" broadcastMaster=")
              .append(Broadcast.masterOn(store))
              .append(" conditionsOn=")
              .append(store.getBool("bc_conditions", true))
              .append(" newsOn=")
              .append(store.getBool("bc_news", false))
              .append(" bcTextColor=#").append(Integer.toHexString(
                      Broadcast.textColor(store, 0xFFFFFFFF)))
              .append(" bcShadow=").append(
                      Broadcast.shadowOn(store, m)).append("/")
              .append(Broadcast.shadowStrength(store, m))
              .append(" bcOutline=").append(
                      Broadcast.outlineOn(store, m)).append("/")
              .append(Broadcast.outlineStrength(store, m))
              .append(" calendarOn=")
              .append(store.getBool("bc_calendar", true))
              .append(" holidaysOn=")
              .append(store.getBool("bc_malaysia", true))
              .append(" worldOn=")
              .append(store.getBool("bc_world", true))
              .append(" wordOn=")
              .append(store.getBool("bc_word", true))
              .append(" wordKnown=")
              .append(Broadcast.knownWords(store).size())
              .append(" wordIndices=")
              .append(store.getStr("bc_word_indices", ""))
              .append(" frontCameraPause=")
              .append(store.getBool("front_camera_pause", true))
              .append(" frontCameraInUse=")
              .append(OverlayService.frontCameraInUse())
              .append(" chargingNotif=")
              .append(store.getBool("charging_notification", true))
              .append(" alert80=")
              .append(store.getBool("alert80_on", true))
              .append(" alertFull=")
              .append(store.getBool("alert_full_on", true));
        } catch (Throwable t) {
            sb.append("\n(unavailable: ")
              .append(t.getClass().getSimpleName()).append(')');
        }
        return safeLines(sb.toString());
    }
    /** Section 2: zero-work gating proof counters. */
    static String gatingCounters() {
        OverlayService.syncDebugState();
        return DebugCounters.gatingSummary();
    }
    /** Section 4: battery-side + precise source/tier proof. */
    static String dataHonesty() {
        StringBuilder sb = new StringBuilder();
        if (app == null) {
            sb.append("battery (unavailable: no context)\n");
            sb.append(Precise.debugHonesty(null));
            return safeLines(sb.toString());
        }
        try {
            Store store = new Store(app);
            Battery b = new Battery(app);
            sb.append("battery pct=").append(b.pct)
              .append(" plugged=").append(b.plugged)
              .append(" plugName=").append(b.plugName())
              .append(" status=").append(b.status)
              .append(" voltageMv=").append(b.voltageMv)
              .append(" currentUa=").append(b.currentUa)
              .append(" watts=").append(Battery.trim(b.watts(), 2))
              .append(" tempC=").append(Battery.trim(b.tempC(), 1))
              .append(" chargeCounterMah=")
              .append(b.chargeCounterMah())
              .append(" designMah=").append(store.designMah())
              .append('\n');
            sb.append(Precise.debugHonesty(store));
        } catch (Throwable t) {
            sb.append("(unavailable: ")
              .append(t.getClass().getSimpleName()).append(')');
        }
        return safeLines(sb.toString());
    }
    /** Section 5: overlay windows + leak indicators. */
    static String overlayState() {
        long evicted;
        synchronized (LOCK) { evicted = evictedLogEvents; }
        return safeLines(OverlayService.debugOverlayState()
                + " evictedLogEvents=" + evicted
                + "\n" + DebugCounters.animSummary());
    }
    /** Full copy/share text: header + counters + filtered events. */
    static String report(String filter, String version) {
        int[] pm = perMinute();
        return "ModernOverlayInfo New UI debug log v" + version
                + " · filter=" + filter + " · events=" + countFor(filter)
                + "/" + size() + "\nOverlay/min add=" + pm[0] + " remove=" + pm[1]
                + " update=" + pm[2] + " text=" + pm[3]
                + "\nPrecise fetch: " + fetchSummary()
                + "\nResources: " + ResourceStats.snapshot(app)
                + "\nActive state:\n" + activeState()
                + "\nGating counters:\n" + gatingCounters()
                + "\nExecutors:\n" + Exec.healthSummary()
                + "\nData honesty:\n" + dataHonesty()
                + "\nOverlay state:\n" + overlayState()
                + "\nCPU profile:\n" + cpuProfile()
                + "\nFunction health:\n" + functionHealth()
                + "\nPer-label totals:\n" + labelCounters()
                + "\n--- events ---\n" + snapshot(filter);
    }
    /** Export filename: ModernOverlayInfo-new-ui-debug-v1.0.0-beta-20261230-1439.md */
    static String exportFileName(String version, Date when) {
        return "ModernOverlayInfo-new-ui-debug-v" + version + "-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(when)
                + ".md";
    }
    /** Markdown export (.md): title, version, device, date, counters,
     *  per-label totals, events in a code block. Same sanitized events
     *  as Copy (sanitize() ran when each event was recorded). */
    static String markdownReport(String filter, String version,
                                 String device, Date when) {
        int[] pm = perMinute();
        String events = snapshot(filter);
        return "# ModernOverlayInfo New UI debug log\n\n"
                + "- Version: v" + version + "\n"
                + "- Device: " + sanitize(device) + "\n"
                + "- Date: " + new SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", Locale.US).format(when) + "\n"
                + "- Filter: " + filter + " \u00b7 events "
                + countFor(filter) + "/" + size() + "\n\n"
                + "## Counters\n\n"
                + "- Overlay/min: add=" + pm[0] + " remove=" + pm[1]
                + " update=" + pm[2] + " text=" + pm[3] + "\n"
                + "- Precise fetch: " + fetchSummary() + "\n"
                + "- Resources: " + ResourceStats.snapshot(app)
                + "\n\n"
                + "## Active state\n\n```\n" + activeState()
                + "\n```\n\n## Gating counters\n\n```\n"
                + gatingCounters()
                + "\n```\n\n## Executors\n\n```\n"
                + Exec.healthSummary()
                + "\n```\n\n## Data honesty\n\n```\n"
                + dataHonesty()
                + "\n```\n\n## Overlay state\n\n```\n"
                + overlayState()
                + "\n```\n\n## CPU profile\n\n```\n" + cpuProfile()
                + "\n```\n\n## Function health\n\n```\n"
                + functionHealth()
                + "\n```\n\n## Per-label totals\n\n```\n" + labelCounters()
                + "\n```\n\n## Events\n\n```\n"
                + (events.isEmpty() ? "(no events)" : events)
                + "\n```\n";
    }
    /** Background trim: flush, drop per-minute queues; aggressive
     *  also caps retained events. Counters/history file stay. */
    static void trimMemory(boolean aggressive) {
        synchronized (LOCK) {
            ADD_T.clear(); REM_T.clear(); UPD_T.clear(); TXT_T.clear();
            if (aggressive) {
                while (EVENTS.size() > 200) {
                    EVENTS.pollFirst(); CATS.pollFirst();
                }
            }
        }
        flush();
    }
    static void clear() {
        synchronized (LOCK) {
            EVENTS.clear(); CATS.clear(); LABEL.clear(); FN.clear(); FN_LAST.clear(); suppressed = 0; UPDATE_SAMPLE.clear();
            PROFILE.clear(); profileSinceMs = System.currentTimeMillis();
            ADD_T.clear(); REM_T.clear(); UPD_T.clear(); TXT_T.clear();
            fetchCount = fetchOk = fetchFail = fetchMsTotal = fetchMsLast = 0;
            fetchSource = "-"; fetchResult = "-";
            evictedLogEvents = 0;
            DebugCounters.reset();
            Exec.resetRejected();
            addLocked("SYSTEM", "debug log cleared");
        }
        flush();
    }
    // ---------- persistence (batched) ----------
    private static File file() {
        return app == null ? null : new File(app.getFilesDir(), "debug.log");
    }
    private static void scheduleFlushLocked() {
        if (app == null || handler == null) return;
        if (dirty >= 20) { /* flush soon, off the caller path */ }
        handler.removeCallbacks(flushRun);
        handler.postDelayed(flushRun, dirty >= 20 ? 250 : 3000);
    }
    private static final Runnable flushRun = () -> flush();
    static void flush() { flush(false); }
    static void flush(boolean force) {
        List<String> lines;
        synchronized (LOCK) {
            if (dirty == 0 && !force) return; // nothing to write
            lines = new ArrayList<>(EVENTS); dirty = 0;
        }
        File f = file();
        if (f == null) return;
        // Serialized disk pool: flushes can never interleave.
        Exec.disk(() -> {
            try (FileOutputStream out = new FileOutputStream(f)) {
                for (String l : lines)
                    out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {}
        });
    }
    private static void loadFile() {
        File f = file();
        if (f == null || !f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            List<String> all = new ArrayList<>();
            while ((line = r.readLine()) != null) if (!line.trim().isEmpty()) all.add(line);
            synchronized (LOCK) {
                // Loaded (older) lines go BEFORE events logged
                // while the async load was running.
                List<String> curEvents = new ArrayList<>(EVENTS);
                List<String> curCats = new ArrayList<>(CATS);
                EVENTS.clear(); CATS.clear();
                int from = Math.max(0, all.size() - MAX_EVENTS);
                for (int i = from; i < all.size(); i++) {
                    String l = all.get(i);
                    String[] p = l.split("\\s+", 3);
                    // Re-sanitize on load: lines persisted by older
                    // builds may carry secrets/titles.
                    if (p.length >= 3)
                        l = p[0] + " " + p[1] + " " + sanitize(p[2]);
                    EVENTS.addLast(l);
                    CATS.addLast(p.length >= 2 ? p[1] : "SYSTEM");
                }
                EVENTS.addAll(curEvents); CATS.addAll(curCats);
                while (EVENTS.size() > MAX_EVENTS) {
                    EVENTS.pollFirst(); CATS.pollFirst();
                }
            }
        } catch (Throwable ignored) {}
    }
    private static void installCrashHandler() {
        if (crashHooked) return;
        crashHooked = true;
        final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                synchronized (LOCK) {
                    addLocked("ERROR", "CRASH " + t.getName() + ": "
                            + e.getClass().getName() + " " + e.getMessage());
                    StackTraceElement[] st = e.getStackTrace();
                    for (int i = 0; i < Math.min(6, st.length); i++)
                        addLocked("ERROR", "  at " + st[i]);
                }
                // Synchronous write: process is about to die.
                File f = file();
                if (f != null) {
                    List<String> lines;
                    synchronized (LOCK) { lines = new ArrayList<>(EVENTS); }
                    try (FileOutputStream out = new FileOutputStream(f)) {
                        for (String l : lines)
                            out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
                    }
                }
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }
    // Test hooks
    static void resetForTest() {
        synchronized (LOCK) {
            EVENTS.clear(); CATS.clear(); LABEL.clear(); FN.clear(); FN_LAST.clear(); suppressed = 0; UPDATE_SAMPLE.clear();
            PROFILE.clear(); profileSinceMs = System.currentTimeMillis();
            ADD_T.clear(); REM_T.clear(); UPD_T.clear(); TXT_T.clear();
            fetchCount = fetchOk = fetchFail = fetchMsTotal = fetchMsLast = 0;
            evictedLogEvents = 0;
            DebugCounters.reset();
            Exec.resetRejected();
            enabled = true; paused = false; dirty = 0;
        }
    }
}
