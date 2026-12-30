package com.modern.overlayinfo.newui;

import android.content.Context;
import java.io.*;
import java.util.Locale;

/** Optional root (su) precise source. Requested ONLY from the Settings
 *  ACCESS "Request root" tap initially; after a recorded grant the app
 *  silently re-checks on start (Magisk/KernelSU remembers the grant, so
 *  no prompt) and periodic precise fetches use su. A transient failure
 *  (timeout / truncated output / unknown exit) NEVER clears a recorded
 *  grant (v1.6.3: owner had to re-request again and again because every
 *  fetch result overwrote the grant, and timeout classified as denied).
 *  Only an explicit su refusal clears it. The command is always the
 *  fixed read-only script in
 *  ShellService (id + cat known charger/typec/thermal/GPU keys + filtered
 *  dumpsys) — no arbitrary input, no writes. */
final class RootHelper {
    static final String NOT_REQUESTED = "not_requested";
    static final String CHECKING = "checking";
    static final String GRANTED = "granted";
    static final String DENIED = "denied";
    static final String NO_SU = "no_su";
    /** Internal result only (never a persisted status): timeout,
     *  truncated/unknown output. Keeps any recorded grant. */
    static final String TRANSIENT = "transient";

    private static volatile boolean checking = false;

    static final class Result {
        final String status, raw, error;
        Result(String status, String raw, String error) {
            this.status = status; this.raw = raw == null ? "" : raw;
            this.error = error == null ? "" : error;
        }
        boolean granted() { return GRANTED.equals(status); }
    }

    static boolean checking() { return checking; }

    static String status(Store store) {
        if (checking) return CHECKING;
        if (store == null) return NOT_REQUESTED;
        String s = store.getStr("root_status", NOT_REQUESTED);
        // A persisted "checking" is stale after process death. If a
        // grant was recorded before it, the grant still stands.
        if (CHECKING.equals(s))
            return store.rootGrantedHint() ? GRANTED : NOT_REQUESTED;
        if (TRANSIENT.equals(s))
            return store.rootGrantedHint() ? GRANTED : NOT_REQUESTED;
        return s;
    }

    static String statusText(Store store) {
        switch (status(store)) {
            case GRANTED: return "Granted";
            case DENIED: return "Denied";
            case NO_SU: return "No su";
            case CHECKING: return "Checking…";
            default: return "Not requested";
        }
    }

    static String errorText(Store store) {
        return store == null ? "" : store.getStr("root_error", "");
    }

    /** Root may be used for periodic fetches only when the user enabled
     *  it AND a previous tap/fetch recorded a grant. Importing
     *  root_enabled=true never imports a grant. */
    static boolean usable(Store store) {
        return store != null && store.rootEnabled() && store.rootGrantedHint()
                && GRANTED.equals(status(store));
    }

    static boolean usableFromPrefs(Context c) {
        if (c == null) return false;
        try {
            android.content.SharedPreferences p = c.getSharedPreferences(
                    "modern_overlay_info", Context.MODE_PRIVATE);
            return p.getBoolean("root_enabled", false)
                    && p.getBoolean("root_granted", false)
                    && GRANTED.equals(p.getString("root_status", NOT_REQUESTED));
        } catch (Throwable t) { return false; }
    }

    /** Pure persistence decision (tests): what status/grant to store
     *  for one su result. Granted -> granted. Explicit denied/no-su ->
     *  cleared. Transient -> keep whatever was recorded before (a
     *  timeout is not a refusal). */
    static String[] decide(String prevStatus, boolean prevGranted,
                           String resultStatus) {
        if (GRANTED.equals(resultStatus)) return new String[]{GRANTED, "1"};
        if (DENIED.equals(resultStatus)) return new String[]{DENIED, "0"};
        if (NO_SU.equals(resultStatus)) return new String[]{NO_SU, "0"};
        // TRANSIENT / CHECKING / unknown: keep previous recorded state.
        String prev = prevStatus == null ? NOT_REQUESTED : prevStatus;
        if (CHECKING.equals(prev) || TRANSIENT.equals(prev))
            prev = prevGranted ? GRANTED : NOT_REQUESTED;
        return new String[]{prev, prevGranted ? "1" : "0"};
    }

    /** Explicit refusal/no-su clears the last-ok proof too, else
     *  rootGrantedHint() resurrects a denied grant (Phase 2).
     *  Transient keeps it. Pure/testable. */
    static boolean clearsLastOk(String resultStatus) {
        return DENIED.equals(resultStatus) || NO_SU.equals(resultStatus);
    }

    static long lastOkAt(Store store) {
        return store == null ? 0L : store.getLong("root_last_ok", 0L);
    }

    /** Record one su result SYNCHRONOUSLY (commit, not apply: process
     *  death right after granting must not lose it). Transient results
     *  keep the recorded grant and only note the error. */
    static void record(Store store, Result r) {
        if (store == null || r == null) return;
        String prev = status(store);
        boolean prevGranted = store.rootGrantedHint();
        String[] d = decide(prev, prevGranted, r.status);
        boolean granted = "1".equals(d[1]);
        long now = System.currentTimeMillis();
        android.content.SharedPreferences.Editor ed = store.prefs.edit();
        ed.putString("root_status", d[0]);
        ed.putBoolean("root_granted", granted);
        if (r.granted()) {
            ed.putBoolean("root_enabled", true);
            ed.putLong("root_last_ok", now);
            ed.putString("root_error", "");
        } else {
            ed.putLong("root_last_fail", now);
            ed.putString("root_error", r.error);
            if (clearsLastOk(r.status)) ed.remove("root_last_ok");
        }
        ed.commit();
        Precise.noteRootUsable(usable(store));
        if (!d[0].equals(prev) || granted != prevGranted
                || TRANSIENT.equals(r.status))
            DebugLog.log("ROOT", "state " + prev + "->" + d[0]
                    + " result=" + r.status
                    + (r.error.isEmpty() ? "" : " err=" + r.error)
                    + (TRANSIENT.equals(r.status) && granted
                            ? " (grant kept)" : ""));
    }

    /** Uid from the @@ID@@ section ONLY (Phase 3 / audit finding
     *  31): the fixed script prints `echo @@ID@@; id` first, so a
     *  uid=0 string appearing later (sysfs value, dumpsys line,
     *  logcat, node name) is never grant evidence. Returns -1
     *  when there is no @@ID@@ section or no uid line inside it.
     *  Pure/testable. */
    static int idUid(String raw) {
        if (raw == null) return -1;
        boolean inId = false;
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if ("@@ID@@".equals(t)) { inId = true; continue; }
            if (inId && t.startsWith("@@")) break; // next section
            if (inId) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("^uid=([0-9]+)(?:\\(|\\s|$)").matcher(t);
                if (m.find()) {
                    try { return Integer.parseInt(m.group(1)); }
                    catch (NumberFormatException ignored) { return -1; }
                }
            }
        }
        return -1;
    }

    /** Pure classification for tests: uid=0 inside the @@ID@@
     *  section is the only grant evidence. */
    static String classify(int exitCode, String out, boolean timedOut,
                           boolean ioMissing) {
        if (ioMissing) return NO_SU;
        String s = out == null ? "" : out;
        if (idUid(s) == 0) return GRANTED;
        // Timeout is NOT a refusal (slow su / prompt not answered in
        // time / script overran): transient, grant kept (v1.6.3).
        if (timedOut) return TRANSIENT;
        String low = s.toLowerCase(Locale.US);
        if (low.contains("permission denied") || low.contains("not allowed")
                || low.contains("access denied") || low.contains("denied by")
                || low.contains("su: denied") || low.contains("request denied")
                || low.contains("no such file") || low.contains("not found")) {
            // "su: not found" style messages mean no su binary.
            if (low.contains("su") && (low.contains("not found")
                    || low.contains("no such file"))) return NO_SU;
            if (low.contains("denied") || low.contains("not allowed"))
                return DENIED;
            return TRANSIENT;
        }
        // Unknown exit / truncated output without uid=0 evidence:
        // transient, never proof of refusal.
        return TRANSIENT;
    }

    static String classifyError(String status, int exitCode, String out,
                                boolean timedOut) {
        if (GRANTED.equals(status)) return "";
        if (timedOut) return "su timeout (transient, grant kept)";
        if (NO_SU.equals(status)) return "su binary not found";
        String s = out == null ? "" : out.trim();
        if (s.length() > 160) s = s.substring(0, 160);
        return s.isEmpty() ? "su exit " + exitCode : s.replace('\n', ' ');
    }

    /** Tap-to-request: runs fixed `id` only, prompting Magisk/KernelSU. */
    static Result request(Store store) {
        checking = true;
        try {
            if (store != null) {
                // Commit enabled synchronously; do NOT overwrite a
                // recorded grant with persisted "checking" (process
                // death mid-request used to lose it). Checking state
                // is the volatile flag above only.
                store.prefs.edit().putBoolean("root_enabled", true).commit();
            }
            DebugLog.log("ROOT", "request tap");
            Result r = runSu("echo @@ID@@; id", 30000);
            record(store, r);
            return r;
        } finally { checking = false; }
    }

    /** Silent re-check on app/service start, ONLY when a grant was
     *  previously recorded (Magisk/KernelSU remembers it: no prompt).
     *  Short timeout; transient keeps the grant. */
    static Result silentCheck(Store store) {
        checking = true;
        try {
            Result r = runSu("echo @@ID@@; id", 10000);
            record(store, r);
            DebugLog.log("ROOT", "silent check -> " + r.status
                    + " status=" + statusText(store));
            return r;
        } finally { checking = false; }
    }

    /** Fixed precise script via su (same script as Shizuku shell).
     *  v1.6.4: needs-based light script, 3s light timeout (was 25s;
     *  owner fetch took 32408ms). No persistent su session: fast
     *  su -c + builtin reads, no idle root process/battery cost. */
    static Result runFixed(boolean deep) {
        return runFixed(deep, ShellService.NEED_ALL, true, "");
    }
    static Result runFixed(boolean deep, int mask, boolean batt, String zones) {
        return runSu(ShellService.script(deep, mask, batt, zones),
                deep ? ShellService.DEEP_TIMEOUT_MS
                        : ShellService.LIGHT_TIMEOUT_MS);
    }

    /** Absolute su paths only (Phase 3): never a bare `su` resolved
     *  through PATH, which a writable PATH entry could shadow. */
    static final String[] SU_CANDIDATES = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/adb/magisk/su", "/debug_ramdisk/su"};

    /** Pure fallback decision: a candidate that exists but fails
     *  (nonzero exit, e.g. a stub /system/bin/su) must not mask a
     *  working su later in the list. Never fall back after a
     *  grant, a timeout (the script may already have run), an
     *  exit-0 run, or an explicit user denial (trying the next
     *  candidate would prompt again). */
    static boolean shouldTryNextSu(String status, int exitCode,
                                   String out, boolean timedOut) {
        if (GRANTED.equals(status) || timedOut || exitCode == 0)
            return false;
        String low = out == null ? "" : out.toLowerCase(Locale.US);
        if (low.contains("denied by") || low.contains("request denied")
                || low.contains("su: denied")
                || low.contains("denied by user"))
            return false; // explicit refusal: do not re-prompt
        return true;
    }

    private static Result runSu(String fixedCommand, long timeoutMs) {
        IOException lastIo = null;
        Result last = null;
        for (String su : SU_CANDIDATES) {
            Process p;
            try {
                p = new ProcessBuilder(su, "-c", fixedCommand)
                        .redirectErrorStream(true).start();
            } catch (IOException e) {
                lastIo = e;
                continue; // try next known su location
            }
            StringBuilder sb = new StringBuilder();
            java.util.concurrent.atomic.AtomicBoolean timedOut =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            java.util.concurrent.ScheduledFuture<?> watchdog =
                    Exec.watchdog(() -> {
                        if (p.isAlive()) {
                            timedOut.set(true);
                            p.destroyForcibly();
                        }
                    }, timeoutMs);
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                char[] buf = new char[8192]; int n;
                long deadline = System.currentTimeMillis() + timeoutMs;
                while ((n = r.read(buf)) > 0) {
                    sb.append(buf, 0, n);
                    if (sb.length() > 220000) { p.destroy(); break; }
                    if (System.currentTimeMillis() > deadline) {
                        timedOut.set(true); p.destroy(); break;
                    }
                }
            } catch (IOException ignored) {
                // stream closed by watchdog kill; classify from output
            }
            int exit = -1;
            try {
                if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS))
                    p.destroyForcibly();
                else exit = p.exitValue();
            } catch (InterruptedException e) {
                p.destroyForcibly(); Thread.currentThread().interrupt();
            }
            watchdog.cancel(false);
            String out = sb.toString();
            String status = classify(exit, out, timedOut.get(), false);
            last = new Result(status, out,
                    classifyError(status, exit, out, timedOut.get()));
            if (!shouldTryNextSu(status, exit, out, timedOut.get()))
                return last;
            // Candidate failed nonzero: fall through to the next
            // absolute su path instead of masking it.
        }
        if (last != null) return last;
        String msg = lastIo == null ? "su binary not found"
                : String.valueOf(lastIo.getMessage());
        return new Result(NO_SU, "", msg);
    }
}
