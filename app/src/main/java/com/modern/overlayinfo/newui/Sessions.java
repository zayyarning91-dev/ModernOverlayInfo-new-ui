package com.modern.overlayinfo.newui;

import android.content.Context;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Charge/discharge session measurement, daily totals, capacity/health estimation.
 * Daily: charge-counter delta primary with persisted baseline (no jump on upgrade:
 * first observation only sets the baseline, counting starts from there).
 */
final class Sessions {
    /** Global lock: MainActivity, OverlayService and Metrics each own a
     *  Sessions instance; per-instance synchronized cannot stop two
     *  instances overwriting daily_totals/baseline from stale JSON. */
    static final Object LOCK = new Object();
    private static long lastBatteryLogAt = 0;
    final Store store;
    Sessions(Context c) { store = new Store(c); }
    Sessions(Store s) { store = s; }
    /** Wrong-typed persisted float must never crash startup.
     *  Direct typed read; coercion only on ClassCast (Store). */
    static float safeFloat(Store store, String k, float def) {
        return store == null ? def : store.getFloat(k, def);
    }
    /** Sub-zero peak temperature: 0 is a real temperature, not
     *  "none", so the unset sentinel is absolute zero. Pure. */
    static final float PEAK_TEMP_NONE = -273.15f;
    static float peakTempUpdate(float cur, double tempC) {
        if (Double.isNaN(tempC) || Double.isInfinite(tempC)) return cur;
        if (Float.isNaN(cur) || cur <= PEAK_TEMP_NONE) return (float) tempC;
        return Math.max(cur, (float) tempC);
    }
    static double finite(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? 0 : v;
    }
    /** ROOT CAUSE of Today-stuck-0 (v1.6.7-v1.6.9): JSONObject
     *  optDouble(key) with NO fallback returns NaN for a missing key.
     *  First tick of a day: NaN + delta = NaN, JSONObject.put(NaN)
     *  throws, addDaily swallowed it, totals stayed missing -> UI
     *  finite(NaN)=0 forever, and seed reset the baseline every tick.
     *  Every numeric read must go through num()/numAt() (fallback 0,
     *  non-finite sanitized). Pure/testable. */
    static double num(JSONObject o, String k) {
        return o == null ? 0 : finite(o.optDouble(k, 0));
    }
    static double numAt(JSONArray a, int i) {
        return a == null ? 0 : finite(a.optDouble(i, 0));
    }
    /** Session delta sign must follow the session type: a counter
     *  recalibration jump opposite to charge/discharge is ignored in
     *  favour of integrated current, else clamped to 0. Pure. */
    /** Session mAh (v1.7.1): integrated live current is PRIMARY.
     *  The charge counter freezes then jumps in recalibration steps
     *  (owner: -50 mAh in 1 min, +50 while discharging), so it only
     *  reconciles when integration has almost nothing yet and the
     *  counter move is sign-correct and plausible vs % delta. */
    static long signedSessionDelta(boolean plugged, long counterDelta,
                                   double integrated, long pctDelta) {
        long v;
        if (Math.abs(integrated) >= 1) v = Math.round(integrated);
        else if (plugged ? counterDelta < 0 : counterDelta > 0)
            v = pctDelta;
        else if (Math.abs(counterDelta)
                > Math.max(60, Math.abs(pctDelta) + 60))
            v = pctDelta; // implausible jump: recalibration, not charge
        else v = counterDelta;
        return plugged ? Math.max(0, v) : Math.min(0, v);
    }
    /** Screen-on minutes for the current session (fractional pref so
     *  the first minute counts; display rounds). Pure/testable core. */
    static double screenOnAddMinutes(long lastAt, long now,
                                     boolean screenOn) {
        if (!screenOn || lastAt <= 0 || now <= lastAt) return 0;
        return Math.min(12 * 60.0, (now - lastAt) / 60000.0);
    }
    long screenOnMinutes() {
        double f = safeFloat(store, "sess_screen_on_min_f", -1f);
        if (f >= 0) return Math.round(f);
        return store.getLong("sess_screen_on_min", 0);
    }

    // ---------- daily totals ----------
    // Phase 2: daily totals + baseline live in memory between
    // flushes (45s cadence, plus plug/screen/service-stop hooks
    // via flushDaily()), instead of a whole-prefs commit every
    // tick. Static because MainActivity/OverlayService/Metrics
    // each own a Sessions instance; all access under LOCK.
    // Process kill loses at most one flush window of baseline:
    // on restart the gap is re-integrated (bounded 30min) or
    // counter-reconciled, so totals are not silently dropped.
    static final long DAILY_FLUSH_MS = 45000;
    private static JSONObject pendingDaily;
    private static boolean pendingDirty;
    private static long dailyLastFlushAt;
    private static boolean baselineInit;
    private static long pendLastAt, pendLastCounter;
    private static double pendLastAmps;
    private static boolean pendSessIntInit;
    private static double pendSessInt;
    private static long pendSeededSession;
    private static Boolean pendPlugged;

    static boolean dailyFlushDue(long lastFlushAt, long now, boolean dirty) {
        return dirty && (lastFlushAt == 0
                || now - lastFlushAt >= DAILY_FLUSH_MS);
    }
    /** Reset-all: drop pending state so it cannot resurrect. */
    static void resetPendingState() {
        synchronized (LOCK) {
            pendingDaily = null; pendingDirty = false;
            dailyLastFlushAt = 0; baselineInit = false;
            pendSessIntInit = false; pendSeededSession = 0;
            pendPlugged = null;
        }
    }
    private void setBaseline(long at, long counter, double amps) {
        baselineInit = true;
        pendLastAt = at; pendLastCounter = counter; pendLastAmps = amps;
        pendingDirty = true;
    }
    private void loadBaseline() {
        if (baselineInit) return;
        baselineInit = true;
        pendLastAt = store.getLong("daily_last_at", 0);
        pendLastCounter = store.getLong("daily_last_counter",
                Long.MIN_VALUE);
        pendLastAmps = safeFloat(store, "daily_last_amps", 0f);
    }
    /** Session integrated mAh incl. unflushed daily ticks. */
    private double sessIntMah() {
        if (!pendSessIntInit) {
            pendSessInt = safeFloat(store, "sess_int_mah", 0f);
            pendSessIntInit = true;
        }
        return pendSessInt;
    }
    /** Flush hook: plug/screen transitions, service stop, app
     *  pause. Safe anytime; no-op when nothing is pending. */
    void flushDaily() {
        synchronized (LOCK) {
            try { flushDailyLocked(); }
            catch (Throwable t) {
                try { DebugLog.error("flushDaily", t); }
                catch (Throwable ignored) {}
            }
        }
    }
    private void flushDailyLocked() {
        if (!pendingDirty) return;
        // Blob first, then baseline: a kill between them recounts
        // at most this window, never loses totals already written.
        if (pendingDaily != null) {
            store.putBlobCached("daily_totals", pendingDaily.toString());
            if (!store.flushBlob("daily_totals")) return; // retry later
        }
        if (baselineInit) {
            android.content.SharedPreferences.Editor ed =
                    store.prefs.edit()
                    .putLong("daily_last_at", pendLastAt)
                    .putLong("daily_last_counter", pendLastCounter)
                    .putFloat("daily_last_amps", (float) pendLastAmps)
                    .putFloat("daily_residual_mah", 0f);
            if (pendSessIntInit)
                ed.putFloat("sess_int_mah", (float) pendSessInt);
            if (pendSeededSession > 0)
                ed.putLong("daily_seeded_session", pendSeededSession);
            if (!ed.commit()) return; // keep dirty, retry next flush
            pendSeededSession = 0;
        }
        pendingDirty = false;
        dailyLastFlushAt = System.currentTimeMillis();
    }
    private JSONObject dailyJson() {
        if (pendingDaily != null) return pendingDaily;
        try {
            pendingDaily = new JSONObject(
                    store.getStr("daily_totals", "{}"));
        } catch (Exception e) {
            try { DebugLog.log("BATTERY", "daily_totals corrupt, "
                    + "quarantining: " + e.getClass().getSimpleName()); }
            catch (Throwable ignored) {}
            store.quarantineBlob("daily_totals");
            pendingDaily = new JSONObject();
        }
        return pendingDaily;
    }
    /** Midnight-split window: the capped effective interval
     *  [now-effMs, now], never the uncapped raw gap (a 7-day gap
     *  previously diluted portions to effMs/7days and lost most
     *  of the charge). Pure/testable. */
    static long splitWindowStart(long now, long effMs) {
        return now - Math.max(0, effMs);
    }
    static double splitPortion(long cursor, long hourEnd,
                               long windowStart, long now) {
        long span = Math.max(1, now - windowStart);
        return Math.max(0, hourEnd - cursor) / (double) span;
    }
    private static final ThreadLocal<SimpleDateFormat> DAY_FMT =
            ThreadLocal.withInitial(() ->
                    new SimpleDateFormat("yyyy-MM-dd", Locale.US));
    static String dayKey(long t) {
        return DAY_FMT.get().format(new Date(t));
    }
    /** Trapezoid charge (mAh, signed) for an interval. Pure/testable. */
    static double integrateMah(double lastAmps, double amps, long dtMs) {
        if (dtMs <= 0) return 0;
        double a = Double.isNaN(amps) ? lastAmps : amps;
        double l = Double.isNaN(lastAmps) ? a : lastAmps;
        if (Double.isNaN(a) || Double.isNaN(l)) return 0;
        return (l + a) / 2.0 * 1000.0 * (dtMs / 3600000.0);
    }
    /** [chargedMah, usedMah, chargeFrac, dischargeFrac] splitting an
     *  interval at the current zero-crossing so charge and discharge
     *  never cancel each other inside one tick. Pure/testable. */
    static double[] splitInterval(double lastAmps, double amps, long dtMs) {
        double a = Double.isNaN(amps) ? lastAmps : amps;
        double l = Double.isNaN(lastAmps) ? a : lastAmps;
        if (dtMs <= 0 || Double.isNaN(a) || Double.isNaN(l))
            return new double[]{0, 0, 0, 0};
        double hours = dtMs / 3600000.0;
        if (l >= 0 && a >= 0)
            return new double[]{(l + a) / 2 * 1000 * hours, 0, 1, 0};
        if (l <= 0 && a <= 0)
            return new double[]{0, -(l + a) / 2 * 1000 * hours, 0, 1};
        double f = Math.abs(l) / (Math.abs(l) + Math.abs(a)); // to zero
        double first = Math.abs(l) / 2 * 1000 * hours * f;
        double second = Math.abs(a) / 2 * 1000 * hours * (1 - f);
        return l > 0 ? new double[]{first, second, f, 1 - f}
                     : new double[]{second, first, 1 - f, f};
    }
    /** Long-gap source choice: counter only when it clearly moved over
     *  a long gap and agrees in sign; otherwise bounded integration.
     *  Returns signed mAh, or NaN to use integration. Pure/testable. */
    static double longGapCounterMah(long counter, long lastCounter, long dtMs,
                                    double avgAmps, int designMah) {
        if (dtMs <= 1800000L) return Double.NaN; // <=30min: integration
        if (counter == Long.MIN_VALUE || lastCounter == Long.MIN_VALUE)
            return Double.NaN;
        double d = counter - lastCounter;
        if (d == 0 || Math.abs(d) > Math.max(1000, designMah)) return Double.NaN;
        if (Math.abs(d) > 30000.0 * (dtMs / 3600000.0) + 50) return Double.NaN;
        if (!Double.isNaN(avgAmps) && Math.abs(avgAmps) > 0.05
                && Math.signum(avgAmps) != Math.signum(d)) return Double.NaN;
        return d;
    }

    /** Feed a battery observation. Safe to call on every tick.
     *  v1.6.8: signed live-current integration is PRIMARY. The charge
     *  counter on this phone is frozen/stepped for long stretches
     *  (delta 0), which made v1.6.7 Today stay 0 while the session
     *  used -100 mAh. Counter is only a long-gap reconciliation. */
    void observeDaily(Battery b) {
        synchronized (LOCK) { try { observeDailyImpl(b); }
        catch (Throwable t) {
            // Bad persisted data must never crash app open (v1.6.9):
            // log, reset baseline to now, count from here.
            try { DebugLog.error("observeDaily", t); } catch (Throwable ignored) {}
            try {
                setBaseline(System.currentTimeMillis(),
                        b == null ? 0 : b.chargeCounterMah(), 0);
                flushDailyLocked();
            } catch (Throwable ignored) {}
        } }
    }
    private void observeDailyImpl(Battery b) {
        long now = System.currentTimeMillis();
        long counter = b.chargeCounterMah();
        double amps = b.amps();
        loadBaseline();
        long lastAt = pendLastAt;
        if (lastAt == 0) { // first ever observation: baseline only
            setBaseline(now, counter,
                    Double.isNaN(amps) ? 0 : amps);
            flushDailyLocked();
            return;
        }
        long dtMs = now - lastAt;
        if (dtMs < 0 || dtMs > 7L * 86400000L) {
            // Clock set back / absurd persisted baseline: reset, never
            // loop hour-by-hour over years on startup (v1.6.9).
            setBaseline(now, counter,
                    Double.isNaN(amps) ? 0 : amps);
            flushDailyLocked();
            return;
        }
        if (dtMs < 2000) return; // batch; baseline kept, interval grows
        long lastCounter = pendLastCounter;
        double lastAmps = pendLastAmps;
        double avgAmps = Double.isNaN(amps) ? lastAmps : (amps + lastAmps) / 2.0;
        double chargedMah, usedMah, chargeFrac, dischargeFrac;
        // Effective interval the charge below actually covers:
        // counter-reconciled gaps cover the whole gap; bounded
        // integration covers only the capped effMs window. The
        // midnight split and charge/discharge time both use
        // effMs, never the uncapped raw gap.
        long effMs;
        double counterDelta = longGapCounterMah(counter, lastCounter, dtMs,
                avgAmps, store.designMah());
        if (!Double.isNaN(counterDelta)) {
            effMs = dtMs;
            chargedMah = Math.max(0, counterDelta);
            usedMah = Math.max(0, -counterDelta);
            chargeFrac = counterDelta > 0 ? 1 : 0;
            dischargeFrac = counterDelta < 0 ? 1 : 0;
        } else {
            // Bounded wake-gap integration: at most 30 min at the
            // trapezoid current when the counter cannot reconcile a
            // longer gap (honest bound, never invented hours).
            effMs = Math.min(dtMs, 1800000L);
            double[] sp = splitInterval(lastAmps, amps, effMs);
            chargedMah = sp[0]; usedMah = sp[1];
            chargeFrac = sp[2]; dischargeFrac = sp[3];
        }
        double volts = b.volts() > 0 ? b.volts() : 3.9;
        JSONObject daily = dailyJson();
        // Split across midnight proportionally over the effective
        // window (hour split kept for the persisted hourly series;
        // UI is text-only since v1.6.8). Portions sum to 1.
        long windowStart = splitWindowStart(now, effMs);
        long cursor = windowStart;
        int guard = 0;
        while (cursor < now && guard++ < 200) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(cursor);
            int hour = cal.get(Calendar.HOUR_OF_DAY);
            cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59);
            cal.set(Calendar.MILLISECOND, 999);
            long hourEnd = Math.min(now, cal.getTimeInMillis() + 1);
            double portion = splitPortion(cursor, hourEnd, windowStart, now);
            if (chargedMah > 0)
                addDaily(daily, dayKey(cursor), hour, chargedMah * portion, volts);
            if (usedMah > 0)
                addDaily(daily, dayKey(cursor), hour, -usedMah * portion, volts);
            cursor = hourEnd;
            if (hourEnd >= now) break;
        }
        // Avg/Peak charge AND discharge, persisted. Time counts only
        // while current is meaningfully in that direction, so sitting
        // full at ~0 mA does not dilute Avg charge.
        JSONObject td = daily.optJSONObject(dayKey(now));
        if (td == null) td = new JSONObject();
        try {
            if (chargeFrac > 0 && avgAmps > 0.05)
                td.put("chargeMs", num(td, "chargeMs") + effMs * chargeFrac);
            if (dischargeFrac > 0 && avgAmps < -0.05)
                td.put("dischargeMs", num(td, "dischargeMs") + effMs * dischargeFrac);
            if (!Double.isNaN(amps) && amps > 0.05) {
                td.put("peakChargeMa", Math.max(num(td, "peakChargeMa"), amps * 1000));
                td.put("peakChargeW", Math.max(num(td, "peakChargeW"), amps * volts));
            }
            if (!Double.isNaN(amps) && amps < -0.05) {
                td.put("peakDischargeMa", Math.max(num(td, "peakDischargeMa"), -amps * 1000));
                td.put("peakDischargeW", Math.max(num(td, "peakDischargeW"), -amps * volts));
            }
            daily.put(dayKey(now), td);
        } catch (Exception ignored) {}
        pruneDaily(daily);
        // In-memory only until flush: totals + baseline + session
        // integrated move together in flushDailyLocked().
        setBaseline(now, counter,
                Double.isNaN(amps) ? lastAmps : amps);
        long sessStart = store.getLong("sess_start_at", 0);
        if (sessStart > 0 && lastAt >= sessStart)
            pendSessInt = sessIntMah() + chargedMah - usedMah;
        boolean plugged = b.pluggedIn();
        boolean plugTransition = pendPlugged != null
                && pendPlugged.booleanValue() != plugged;
        pendPlugged = plugged;
        if (plugTransition
                || !dayKey(lastAt).equals(dayKey(now))
                || dailyFlushDue(dailyLastFlushAt, now, pendingDirty))
            flushDailyLocked();
        long nowLog = System.currentTimeMillis();
        if (nowLog - lastBatteryLogAt >= 60000) {
            lastBatteryLogAt = nowLog;
            double[] tt = today();
            try { DebugLog.log("BATTERY", String.format(Locale.US,
                    "today dt=%dms amps=%.3f +%s/-%s mAh totals chg=%.2f used=%.2f mAh",
                    effMs, amps, Battery.trim(chargedMah, 2),
                    Battery.trim(usedMah, 2), tt[0], tt[2]));
            } catch (Throwable ignored) {}
        }
    }
    private void addDaily(JSONObject daily, String key, int hour, double deltaMah, double volts) {
        try {
            JSONObject d = daily.optJSONObject(key);
            if (d == null) d = new JSONObject();
            double wh = Math.abs(deltaMah) * (volts > 0 ? volts : 3.9) / 1000.0;
            if (deltaMah > 0) {
                d.put("chargedMah", num(d, "chargedMah") + deltaMah);
                d.put("chargedWh", num(d, "chargedWh") + wh);
            } else {
                d.put("usedMah", num(d, "usedMah") - deltaMah);
                d.put("usedWh", num(d, "usedWh") + wh);
            }
            JSONArray hours = d.optJSONArray("hours");
            if (hours == null) { hours = new JSONArray(); for (int i = 0; i < 24; i++) hours.put(new JSONArray().put(0).put(0).put(0).put(0)); }
            while (hours.length() < 24) hours.put(new JSONArray().put(0).put(0).put(0).put(0));
            JSONArray hh = hours.optJSONArray(Math.max(0, Math.min(23, hour)));
            if (hh == null) hh = new JSONArray().put(0).put(0).put(0).put(0);
            while (hh.length() < 4) hh.put(0);
            if (deltaMah > 0) { hh.put(0, numAt(hh, 0) + deltaMah); hh.put(2, numAt(hh, 2) + wh); }
            else { hh.put(1, numAt(hh, 1) - deltaMah); hh.put(3, numAt(hh, 3) + wh); }
            hours.put(Math.max(0, Math.min(23, hour)), hh);
            d.put("hours", hours);
            daily.put(key, d);
        } catch (Exception ignored) {}
    }
    private void pruneDaily(JSONObject daily) {
        String cutoff = dayKey(System.currentTimeMillis() - 14L * 86400000L);
        List<String> remove = new ArrayList<>();
        Iterator<String> it = daily.keys();
        while (it.hasNext()) { String k = it.next(); if (k.compareTo(cutoff) < 0) remove.add(k); }
        for (String k : remove) daily.remove(k);
    }
    /** [chargedMah, chargedWh, usedMah, usedWh] for today. */
    double[] today() { synchronized (LOCK) { return todayLocked(); } }
    private double[] todayLocked() {
        JSONObject d = dailyJson().optJSONObject(dayKey(System.currentTimeMillis()));
        if (d == null) return new double[]{0, 0, 0, 0};
        return new double[]{finite(num(d, "chargedMah")), finite(num(d, "chargedWh")),
                finite(num(d, "usedMah")), finite(num(d, "usedWh"))};
    }
    /** [avgChargeMa, peakChargeMa] today; avg = mAh-in / charging hours. */
    double[] todayAvgPeakMa() {
        double[] st = todayStats();
        return new double[]{st[0], st[1]};
    }
    /** [avgChgMa, peakChgMa, avgChgW, peakChgW,
     *   avgDisMa, peakDisMa, avgDisW, peakDisW] today. */
    double[] todayStats() { synchronized (LOCK) {
        double[] r = todayStatsImpl();
        for (int i = 0; i < r.length; i++) r[i] = finite(r[i]);
        return r;
    } }
    private double[] todayStatsImpl() {
        JSONObject d = dailyJson().optJSONObject(dayKey(System.currentTimeMillis()));
        if (d == null) return new double[8];
        double chH = num(d, "chargeMs") / 3600000.0;
        double disH = num(d, "dischargeMs") / 3600000.0;
        return new double[]{
            chH > 0.001 ? num(d, "chargedMah") / chH : 0,
            num(d, "peakChargeMa"),
            chH > 0.001 ? num(d, "chargedWh") / chH : 0,
            num(d, "peakChargeW"),
            disH > 0.001 ? num(d, "usedMah") / disH : 0,
            num(d, "peakDischargeMa"),
            disH > 0.001 ? num(d, "usedWh") / disH : 0,
            num(d, "peakDischargeW")};
    }
    static double avgFrom(double total, double ms) {
        return ms > 3600 ? total / (ms / 3600000.0) : 0;
    }
    /** Recovery seed: if Today is all zero but the current session
     *  (started today) already moved charge, count that session once.
     *  v1.6.8: uses session integrated mAh when available, else the
     *  counter/% delta; a stale seeded-flag with Today still zero
     *  (the v1.6.7 bug state) re-seeds instead of staying 0. After
     *  seeding, the daily baseline is reset to now so future ticks
     *  cannot double-count the seeded period. */
    void seedTodayFromSession(Battery b) {
        synchronized (LOCK) { try { seedTodayImpl(b); }
        catch (Throwable t) {
            try { DebugLog.error("seedToday", t); } catch (Throwable ignored) {}
        } }
    }
    private void seedTodayImpl(Battery b) {
        double[] t = today();
        if (t[0] > 0 || t[2] > 0) return;
        long now = System.currentTimeMillis();
        long startAt = store.getLong("sess_start_at", 0);
        if (startAt == 0 || !dayKey(startAt).equals(dayKey(now))) return;
        // Sign follows session type; counter recalibration opposite
        // to discharging/charging must never seed the wrong side.
        double delta = sessionMahDelta(b);
        if (delta == 0) return; // no baseline reset: integration continues
        JSONObject daily = dailyJson();
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        addDaily(daily, dayKey(now), hour, delta, b.volts());
        JSONObject td = daily.optJSONObject(dayKey(now));
        if (td == null) td = new JSONObject();
        try {
            long elapsed = Math.max(0, now - startAt);
            if (delta > 0) {
                td.put("chargeMs", Math.max(num(td, "chargeMs"), elapsed));
                td.put("peakChargeW", Math.max(num(td, "peakChargeW"),
                        safeFloat(store, "sess_peak_charge_w", 0f)));
                double v = b.volts() > 0 ? b.volts() : 3.9;
                td.put("peakChargeMa", Math.max(num(td, "peakChargeMa"),
                        num(td, "peakChargeW") / v * 1000));
            } else {
                td.put("dischargeMs", Math.max(num(td, "dischargeMs"), elapsed));
                td.put("peakDischargeW", Math.max(num(td, "peakDischargeW"),
                        safeFloat(store, "sess_peak_discharge_w", 0f)));
                double v = b.volts() > 0 ? b.volts() : 3.9;
                td.put("peakDischargeMa", Math.max(num(td, "peakDischargeMa"),
                        num(td, "peakDischargeW") / v * 1000));
            }
            daily.put(dayKey(now), td);
        } catch (Exception ignored) {}
        double amps = b.amps();
        pendSeededSession = startAt;
        setBaseline(now, b.chargeCounterMah(),
                Double.isNaN(amps) ? 0 : amps);
        flushDailyLocked(); // seed persists immediately, as before
        double[] after = today();
        try { DebugLog.log("BATTERY", String.format(Locale.US,
                "seed delta=%.1f mAh plugged=%s totals chg=%.2f used=%.2f mAh",
                delta, store.getBool("sess_plugged", b.pluggedIn()),
                after[0], after[2])); } catch (Throwable ignored) {}
    }
    static String startedText(long atMs) {
        if (atMs <= 0) return "";
        return new SimpleDateFormat("h:mm a · d MMM", Locale.US).format(new Date(atMs));
    }
    long sessionStartedAt() { return store.getLong("sess_start_at", 0); }
    /** Cumulative hourly series for today: [mAhIn,mAhOut,WhIn,WhOut][25]
     *  (point 0 = 00:00, point h+1 = end of hour h). Hours before hourly
     *  tracking existed stay flat; totals always match today() at Now. */
    double[][] todayHourly() { synchronized (LOCK) { return todayHourlyLocked(); } }
    private double[][] todayHourlyLocked() {
        double[][] out = new double[4][25];
        JSONObject d = dailyJson().optJSONObject(dayKey(System.currentTimeMillis()));
        if (d == null) return out;
        JSONArray hours = d.optJSONArray("hours");
        double[] run = new double[4];
        for (int h = 0; h < 24; h++) {
            JSONArray hh = hours == null ? null : hours.optJSONArray(h);
            if (hh != null) {
                run[0] += numAt(hh, 0); run[1] += numAt(hh, 1);
                run[2] += numAt(hh, 2); run[3] += numAt(hh, 3);
            }
            for (int s = 0; s < 4; s++) out[s][h + 1] = run[s];
        }
        // Reconcile endpoint with authoritative totals (pre-hourly data).
        double[] t = today();
        int curH = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        double[] want = {t[0], t[2], t[1], t[3]};
        for (int s = 0; s < 4; s++) {
            if (want[s] > out[s][24]) {
                // attribute untracked remainder to hours up to now, flat-ramped
                double extra = want[s] - out[s][24];
                for (int h = 1; h <= 24; h++)
                    out[s][h] += extra * Math.min(h, curH + 1) / (double) (curH + 1);
            }
        }
        return out;
    }
    /** [chargedMah, chargedWh, usedMah, usedWh] summed over last 7 days. */
    double[] week() { synchronized (LOCK) { return weekLocked(); } }
    private double[] weekLocked() {
        JSONObject daily = dailyJson();
        double[] out = new double[4];
        for (int i = 0; i < 7; i++) {
            Calendar cal = Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR, -i);
            JSONObject d = daily.optJSONObject(dayKey(cal.getTimeInMillis()));
            if (d == null) continue;
            out[0] += num(d, "chargedMah"); out[1] += num(d, "chargedWh");
            out[2] += num(d, "usedMah"); out[3] += num(d, "usedWh");
        }
        return out;
    }
    /** Last 7 days oldest->today: charged/used mAh arrays + day letters. */
    void last7(long[] charged, long[] used, String[] letters) { synchronized (LOCK) { last7Locked(charged, used, letters); } }
    private void last7Locked(long[] charged, long[] used, String[] letters) {
        JSONObject daily = dailyJson();
        SimpleDateFormat letter = new SimpleDateFormat("EEEEE", Locale.US);
        for (int i = 0; i < 7; i++) {
            Calendar cal = Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR, -(6 - i));
            long t = cal.getTimeInMillis();
            JSONObject d = daily.optJSONObject(dayKey(t));
            charged[i] = d == null ? 0 : Math.round(num(d, "chargedMah"));
            used[i] = d == null ? 0 : Math.round(num(d, "usedMah"));
            letters[i] = letter.format(new Date(t));
        }
    }

    // ---------- sessions ----------
    /** Call on plug/unplug transitions and ticks. Tracks current session state. */
    void observeSession(Battery b) { synchronized (LOCK) { observeSessionImpl(b); } }
    /** One Editor, one apply() per tick (Phase 2): every session
     *  write below (pending plug state, peaks, samples, actual
     *  capacity, start/finish) is batched into ed; the only other
     *  write is the power_history blob file (20s cadence). */
    private void observeSessionImpl(Battery b) {
        android.content.SharedPreferences.Editor ed = store.prefs.edit();
        boolean dirty = observePowerImpl(b, ed);
        boolean plugged = b.pluggedIn();
        boolean wasPlugged = store.getBool("sess_plugged", plugged);
        long now = System.currentTimeMillis();
        if (!store.getBool("sess_init", false)) {
            startSession(b, plugged, now, ed);
            ed.putBoolean("sess_init", true);
            ed.apply();
            return;
        }
        if (plugged != wasPlugged) {
            // Debounce plug flicker (e.g. at 100% the plugged flag can
            // bounce): only a sustained 15s opposite state ends the
            // session, so Elapsed/mAh-added do not reset to 0.
            long pendingSince = store.getLong("sess_pending_since", 0);
            boolean pendingPlugged = store.getBool("sess_pending_plugged", plugged);
            if (pendingSince == 0 || pendingPlugged != plugged) {
                ed.putLong("sess_pending_since", now)
                        .putBoolean("sess_pending_plugged", plugged);
                ed.apply();
                return;
            }
            if (!plugTransitionDue(pendingSince, now)) {
                if (dirty) ed.apply();
                return;
            }
            ed.putLong("sess_pending_since", 0);
            finishSession(b, wasPlugged, pendingSince, ed);
            startSession(b, plugged, pendingSince, ed);
            ed.apply();
            return;
        }
        if (store.getLong("sess_pending_since", 0) != 0) {
            ed.putLong("sess_pending_since", 0);
            dirty = true;
        }
        // Actual full capacity: charge counter at ~100% is the pack's
        // real full mAh (owner: 5026-5034 of 6000 design).
        if (b.pct >= 99) {
            long counter = b.chargeCounterMah();
            int design = store.designMah();
            if (counter > design * 0.4 && counter <= design * 1.15) {
                ed.putLong("actual_full_mah", counter);
                dirty = true;
            }
        }
        // tick: peaks, averages, alert flags handled by service
        double w = b.watts();
        if (!Double.isNaN(w)) {
            double aw = Math.abs(w);
            String peakKey = plugged ? "sess_peak_charge_w" : "sess_peak_discharge_w";
            if (aw > safeFloat(store, peakKey, 0f)) {
                ed.putFloat(peakKey, (float) aw);
                dirty = true;
            }
            if (plugged) {
                double a = Math.abs(b.amps());
                if (a > safeFloat(store, "sess_max_charge_a", 0f)) {
                    ed.putFloat("sess_max_charge_a", (float) a);
                    dirty = true;
                }
                if (b.volts() > safeFloat(store, "sess_max_charge_v", 0f)) {
                    ed.putFloat("sess_max_charge_v", (float) b.volts());
                    dirty = true;
                }
            }
            // sample at most every ~5s
            if (now - store.getLong("sess_w_last", 0) >= 5000) {
                ed.putLong("sess_w_samples",
                                store.getLong("sess_w_samples", 0) + 1)
                        .putFloat("sess_w_sum", (float) (
                                safeFloat(store, "sess_w_sum", 0f) + aw))
                        .putLong("sess_w_last", now);
                dirty = true;
            }
        }
        float peakTemp = peakTempUpdate(
                safeFloat(store, "sess_peak_temp", PEAK_TEMP_NONE),
                b.tempC());
        if (peakTemp != safeFloat(store, "sess_peak_temp", PEAK_TEMP_NONE)) {
            ed.putFloat("sess_peak_temp", peakTemp);
            dirty = true;
        }
        if (dirty) ed.apply();
    }

    static boolean plugTransitionDue(long pendingSince, long now) {
        return pendingSince > 0 && now - pendingSince >= 15000;
    }
    private void startSession(Battery b, boolean plugged, long now,
                              android.content.SharedPreferences.Editor ed) {
        pendSessInt = 0;
        pendSessIntInit = true;
        ed.putBoolean("sess_plugged", plugged)
                .putLong("sess_start_at", now)
                .putInt("sess_start_pct", b.pct)
                .putLong("sess_start_counter", b.chargeCounterMah())
                .putFloat("sess_peak_charge_w", 0f)
                .putFloat("sess_peak_discharge_w", 0f)
                .putFloat("sess_peak_temp",
                        peakTempUpdate(PEAK_TEMP_NONE, b.tempC()))
                .putLong("sess_w_samples", 0)
                .putFloat("sess_w_sum", 0f)
                .putFloat("sess_max_charge_a", 0f)
                .putFloat("sess_max_charge_v", 0f)
                .putFloat("sess_int_mah", 0f)
                .putBoolean("alert80_fired", false)
                .putBoolean("alert_full_fired", false)
                .putLong("sess_screen_on_min", 0)
                .putFloat("sess_screen_on_min_f", 0f)
                .putLong("screen_on_last", now);
    }

    private void finishSession(Battery b, boolean wasPlugged, long now,
                               android.content.SharedPreferences.Editor ed) {
        long startAt = store.getLong("sess_start_at", now);
        int startPct = store.getInt("sess_start_pct", b.pct);
        long startCounter = store.getLong("sess_start_counter", Long.MIN_VALUE);
        long endCounter = b.chargeCounterMah();
        long rawDelta = (startCounter != Long.MIN_VALUE && endCounter != Long.MIN_VALUE)
                ? endCounter - startCounter : 0;
        int cap0 = actualMah() > 0 ? actualMah() : store.designMah();
        long deltaMah = signedSessionDelta(wasPlugged, rawDelta,
                sessIntMah(),
                Math.round((b.pct - startPct) * cap0 / 100.0));
        int deltaPct = b.pct - startPct;
        long minutes = Math.max(0, (now - startAt) / 60000);
        double avgW = avgWatts();
        double peakW = safeFloat(store, wasPlugged ? "sess_peak_charge_w" : "sess_peak_discharge_w", 0f);
        // record history line
        String line;
        if (wasPlugged) {
            line = "Charge " + startPct + "%→" + b.pct + "% · +" + Math.max(0, deltaMah)
                    + " mAh · " + Battery.duration(minutes) + " · " + Battery.trim(avgW, 1) + "W avg";
        } else {
            line = "Discharge " + startPct + "%→" + b.pct + "% · " + Math.min(0, deltaMah)
                    + " mAh · " + Battery.duration(minutes) + " · " + Battery.trim(avgW, 1) + "W avg";
        }
        line += " · Started " + startedText(startAt) + " · Ended " + startedText(now);
        if (minutes >= 2 && Math.abs(deltaPct) >= 1) addHistory(line);
        // Capacity estimate: at most ONE per session, sign must match type.
        boolean signOk = wasPlugged ? deltaMah > 0 : deltaMah < 0;
        if (signOk && Math.abs(deltaPct) >= 20 && Math.abs(deltaMah) > 100) {
            double est = Math.abs(deltaMah) / (Math.abs(deltaPct) / 100.0);
            int design = store.designMah();
            if (est >= design * 0.4 && est <= design * 1.15) addEstimate(est, ed);
        } else if (wasPlugged && b.pct >= 100 && endCounter != Long.MIN_VALUE && endCounter > 1000
                && minutes >= 30) {
            int design = store.designMah();
            if (endCounter >= design * 0.4 && endCounter <= design * 1.15) addEstimate(endCounter, ed);
        }
        // remember last peaks for Home (same batched editor)
        ed.putFloat(wasPlugged ? "last_peak_charge_w" : "last_peak_discharge_w", (float) peakW);
    }

    private void addHistory(String line) {
        try {
            JSONArray a = new JSONArray(store.getStr("session_history", "[]"));
            JSONArray out = new JSONArray();
            out.put(line);
            for (int i = 0; i < a.length() && i < 19; i++) out.put(a.optString(i));
            store.putStr("session_history", out.toString());
        } catch (Exception ignored) {}
    }
    List<String> history() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(store.getStr("session_history", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (Exception ignored) {}
        return out;
    }
    private void addEstimate(double mah,
                             android.content.SharedPreferences.Editor ed) {
        try {
            JSONArray a = new JSONArray(store.getStr("capacity_estimates", "[]"));
            JSONArray out = new JSONArray();
            out.put(mah);
            for (int i = 0; i < a.length() && i < 11; i++) out.put(numAt(a, i));
            ed.putString("capacity_estimates", out.toString());
        } catch (Exception ignored) {}
    }
    /** Estimated actual full capacity mAh, or -1 until enough data. */
    static int healthPctFor(int actual, int design) {
        if (actual <= 0 || design <= 0) return -1;
        return (int) Math.round(actual * 100.0 / design);
    }
    int actualMah() {
        long stored = store.getLong("actual_full_mah", 0);
        int design0 = store.designMah();
        if (stored > design0 * 0.4 && stored <= design0 * 1.15) return (int) stored;
        try {
            JSONArray a = new JSONArray(store.getStr("capacity_estimates", "[]"));
            java.util.List<Double> good = new ArrayList<>();
            int design = store.designMah();
            for (int i = 0; i < a.length(); i++) {
                double v = numAt(a, i);
                if (v >= design * 0.4 && v <= design * 1.15) good.add(v);
            }
            if (good.isEmpty()) return -1; // Measuring only with NO data
            Collections.sort(good);
            int n = good.size();
            double med = n % 2 == 1 ? good.get(n / 2)
                    : (good.get(n / 2 - 1) + good.get(n / 2)) / 2.0;
            return (int) Math.round(med);
        } catch (Exception e) { return -1; }
    }
    int healthPct() {
        int actual = actualMah();
        if (actual < 0) return -1;
        return healthPctFor(actual, store.designMah());
    }

    // ---------- live power history (last 30 min, sampled) ----------
    /** Sample signed watts at most every 20s; prune older than 30 min.
     *  Only sampled while app/service ticks — gaps stay gaps, never invented. */
    void observePower(Battery b) {
        synchronized (LOCK) {
            android.content.SharedPreferences.Editor ed =
                    store.prefs.edit();
            if (observePowerImpl(b, ed)) ed.apply();
        }
    }
    /** Returns true when power_hist_last was queued into ed.
     *  The power_history blob itself is its own file (BlobStore). */
    private boolean observePowerImpl(Battery b,
            android.content.SharedPreferences.Editor ed) {
        double w = b.watts();
        if (Double.isNaN(w)) return false;
        long now = System.currentTimeMillis();
        if (now - store.getLong("power_hist_last", 0) < 20000) return false;
        try {
            JSONArray a = new JSONArray(store.getStr("power_history", "[]"));
            JSONArray out = new JSONArray();
            long cutoff = now - 30L * 60000L;
            for (int i = 0; i < a.length(); i++) {
                JSONArray pt = a.optJSONArray(i);
                if (pt != null && pt.optLong(0) >= cutoff) out.put(pt);
            }
            JSONArray pt = new JSONArray(); pt.put(now); pt.put(w);
            out.put(pt);
            while (out.length() > 120) out.remove(0);
            store.putStr("power_history", out.toString());
            ed.putLong("power_hist_last", now);
            return true;
        } catch (Exception ignored) { return false; }
    }
    /** [timestamps ms, signed watts] oldest -> newest, last 30 min. */
    double[][] powerHistory() {
        try {
            JSONArray a = new JSONArray(store.getStr("power_history", "[]"));
            long cutoff = System.currentTimeMillis() - 30L * 60000L;
            List<double[]> pts = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONArray pt = a.optJSONArray(i);
                if (pt != null && pt.optLong(0) >= cutoff)
                    pts.add(new double[]{pt.optLong(0), numAt(pt, 1)});
            }
            double[] ts = new double[pts.size()], ws = new double[pts.size()];
            for (int i = 0; i < pts.size(); i++) { ts[i] = pts.get(i)[0]; ws[i] = pts.get(i)[1]; }
            return new double[][]{ts, ws};
        } catch (Exception e) { return new double[][]{new double[0], new double[0]}; }
    }

    // ---------- live session values ----------
    boolean sessionPlugged() { return store.getBool("sess_plugged", false); }
    long sessionMahDelta(Battery b) { synchronized (LOCK) { return sessionMahDeltaLocked(b); } }
    private long sessionMahDeltaLocked(Battery b) {
        boolean plugged = sessionPlugged();
        int startPct = store.getInt("sess_start_pct", b.pct);
        int cap = actualMah() > 0 ? actualMah() : store.designMah();
        long pctDelta = Math.round((b.pct - startPct) * cap / 100.0);
        long start = store.getLong("sess_start_counter", Long.MIN_VALUE);
        long cur = b.chargeCounterMah();
        double integrated = sessIntMah();
        if (start == Long.MIN_VALUE || cur == Long.MIN_VALUE)
            return signedSessionDelta(plugged, 0, integrated, pctDelta);
        // Counter frozen/stepped/recalibrating on this phone: opposite-
        // sign jump (e.g. +50 mAh while discharging) is ignored.
        return signedSessionDelta(plugged, cur - start, integrated, pctDelta);
    }
    long sessionMinutes() {
        return Math.max(0, (System.currentTimeMillis() - store.getLong("sess_start_at",
                System.currentTimeMillis())) / 60000);
    }
    double avgWatts() {
        long n = store.getLong("sess_w_samples", 0);
        if (n == 0) return 0;
        return safeFloat(store, "sess_w_sum", 0f) / n;
    }
    double peakWatts(boolean charging) {
        float cur = safeFloat(store, charging ? "sess_peak_charge_w" : "sess_peak_discharge_w", 0f);
        float last = safeFloat(store, charging ? "last_peak_charge_w" : "last_peak_discharge_w", 0f);
        boolean inSession = store.getBool("sess_plugged", false) == charging;
        return inSession ? Math.max(cur, 0) : Math.max(cur, last);
    }

    /** Drain %/h with honesty guard; NaN = measuring. */
    double drainPerHour(Battery b) {
        if (b.pluggedIn()) return Double.NaN;
        long mins = sessionMinutes();
        int drop = store.getInt("sess_start_pct", b.pct) - b.pct;
        double wattRate = wattImpliedPctPerHour(b);
        if (mins < 10 || drop < 1) return Double.NaN;
        double sessionRate = drop / (mins / 60.0);
        // Watt-implied rate is the ceiling (+50% margin): a session-average
        // from an old/stale start must never show e.g. 12%/h beside 1.2W
        // (1.2W on ~23.4Wh pack = ~5%/h max plausible).
        if (!Double.isNaN(wattRate)) {
            double cap = wattRate * 1.5 + 0.5;
            return Math.min(Math.min(sessionRate, cap), 30.0);
        }
        return Math.min(sessionRate, 30.0);
    }
    // Plug-in EMA (v1.10.21): PD negotiation swings 2W->59W->20W
    // in the first seconds and time_full jumped 7h39m->21min.
    // Smooth ONLY the ETA input during the first 30s of a plugged
    // session; raw watts()/power labels stay honest/unsmoothed.
    private static double emaWatts = Double.NaN;
    private static long emaAtMs = 0, emaSessionStart = -1;
    /** Pure EMA step, ~10s time constant. */
    static double emaStep(double prev, double sample, long dtMs) {
        if (Double.isNaN(prev) || dtMs <= 0) return sample;
        double alpha = 1.0 - Math.exp(-dtMs / 10000.0);
        return prev + alpha * (sample - prev);
    }
    private double smoothedPlugWatts(Battery b, double w) {
        long start = store.getLong("sess_start_at", 0);
        long now = System.currentTimeMillis();
        if (!b.pluggedIn() || start <= 0 || now - start > 30000) {
            emaWatts = Double.NaN; emaSessionStart = -1;
            return w;
        }
        if (emaSessionStart != start || Double.isNaN(emaWatts)) {
            emaWatts = w; emaAtMs = now; emaSessionStart = start;
            return w;
        }
        emaWatts = emaStep(emaWatts, w, now - emaAtMs);
        emaAtMs = now;
        return emaWatts;
    }
    double wattImpliedPctPerHour(Battery b) {
        double w = smoothedPlugWatts(b, Math.abs(b.watts()));
        double avg = avgWatts();
        if (Double.isNaN(w) || w < 0.1) w = avg;
        else if (avg > w) w = (w + avg) / 2.0;
        if (Double.isNaN(w) || w < 0.1) return Double.NaN;
        int cap = actualMah() > 0 ? actualMah() : store.designMah();
        double packWh = cap * 3.9 / 1000.0;
        return w / packWh * 100.0;
    }
    /** Minutes to reach targetPct (charging up or discharging down); -1 unknown. */
    long etaMinutes(Battery b, int targetPct) {
        if (b.pct < 0) return -1;
        if (b.pluggedIn() && targetPct > b.pct) {
            if (b.bypass()) return -1;
            double rate = chargePctPerMin(b);
            if (Double.isNaN(rate) || rate <= 0) return -1;
            return Math.round((targetPct - b.pct) / rate);
        }
        if (!b.pluggedIn() && targetPct < b.pct) {
            double drain = drainPerHour(b);
            if (Double.isNaN(drain)) drain = wattImpliedPctPerHour(b);
            if (Double.isNaN(drain) || drain <= 0) return -1;
            return Math.round((b.pct - targetPct) / drain * 60);
        }
        return -1; // target already passed / wrong direction
    }
    double chargePctPerMin(Battery b) {
        if (b.pct >= 100 || Math.abs(b.amps()) < 0.05) return Double.NaN;
        long mins = sessionMinutes();
        int gain = b.pct - store.getInt("sess_start_pct", b.pct);
        double wattRate = wattImpliedPctPerHour(b) / 60.0;
        if (mins >= 5 && gain >= 1) {
            double sessionRate = Math.min(gain / (double) mins, 3.0);
            double r = Double.isNaN(wattRate) ? sessionRate : (sessionRate + wattRate) / 2.0;
            return Math.min(r, 3.0);
        }
        return Double.isNaN(wattRate) ? wattRate : Math.min(wattRate, 3.0);
    }
}

