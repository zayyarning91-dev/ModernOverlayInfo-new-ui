package com.modern.overlayinfo.newui;

import android.content.Context;
import java.util.*;

/** Resolves label IDs to display strings. Precise labels come from real Shizuku
 *  extraction (Precise); without grant/data they return "" (hidden), never placeholders. */
final class Metrics {
    final Context ctx; final Store store; final Sessions sessions;
    Metrics(Context c, Store s) { ctx = c.getApplicationContext(); store = s; sessions = new Sessions(s); }
    private final java.util.Set<String> visShown = new java.util.HashSet<>();
    // v1.6.2: power LABEL jitter smoothing (+-0.1W flip-flop held;
    // >=0.2W / state change / 3 sustained samples update). Home raw
    // Battery.power() is unchanged.
    private final FlashFix.PowerSmoother powerSmoother =
            new FlashFix.PowerSmoother();
    // v1.10.11: charge_speed jittered every tick (143 text updates
    // in one log) -> hold shown value unless it moves >=0.05%/min
    // or 10s pass; plug state change updates at once.
    private double heldChargeSpeed = Double.NaN;
    private long heldChargeSpeedAt = 0;
    private boolean heldChargePlugged = false;
    // Per-label refresh cache (v1.10.13): id -> [text, atMs].
    // Plug state change invalidates everything (battery labels
    // must react at once); empty values are never cached so a
    // precise label appears as soon as real data lands.
    private final Map<String, Object[]> refreshCache = new HashMap<>();
    private Boolean refreshCachePlugged = null;

    /** Fixed 1 decimal: trim dropped ".0" so -1W vs -1.8W
     *  bounced the slot width (67<->46px). Pure/testable. */
    static String powerText(double w) {
        return String.format(java.util.Locale.US, "%.1fW", w);
    }
    String value(String id, Battery b) {
        switch (id) {
            case "cpu_pct": return Battery.cpuPct();
            case "cpu_freq": return Battery.cpuFreq();
            case "ram": return b.ram();
            case "storage_free": return Battery.storageFree();
            case "uptime": return Battery.uptime();
            case "thermal_status": return b.thermalStatus();
            case "refresh": return b.refreshRate();
            case "time": return Battery.timeNow(store.timeFormat());
            case "date": return Battery.dateNow();
            case "network": return Battery.network(store.getBool("combine_traffic", false));
            case "batt_pct": return b.pct >= 0 ? b.pct + "%" : "--%";
            case "batt_temp": return Battery.trim(b.tempC(), 1) + "°C";
            case "volt_amp": return b.voltAmp();
            case "power": {
                double w = powerSmoother.sample(b.watts(), b.pluggedIn(),
                        b.charging(), System.currentTimeMillis());
                return Double.isNaN(w) ? "--W" : powerText(w);
            }
            case "protocol": return b.genericProtocol();
            case "charger_type": return b.pluggedIn() ? b.plugName() : "Not plugged";
            case "time_full": {
                if (!b.pluggedIn()) return "Full --";
                long m = sessions.etaMinutes(b, 100);
                return "Full " + (m < 0 ? "--" : Battery.duration(m));
            }
            case "time_empty": {
                if (b.pluggedIn()) return "Empty --";
                long m = sessions.etaMinutes(b, 0);
                return "Empty " + (m < 0 ? "--" : Battery.duration(m));
            }
            case "charge_speed": {
                if (!b.pluggedIn()) {
                    heldChargeSpeed = Double.NaN;
                    heldChargePlugged = false;
                    return "--%/min";
                }
                double r = sessions.chargePctPerMin(b);
                if (Double.isNaN(r)) return "--%/min";
                long now = System.currentTimeMillis();
                if (!heldChargePlugged || Double.isNaN(heldChargeSpeed)
                        || Math.abs(r - heldChargeSpeed) >= 0.05
                        || now - heldChargeSpeedAt >= 10000) {
                    heldChargeSpeed = r; heldChargeSpeedAt = now;
                    heldChargePlugged = true;
                }
                return Battery.trim(heldChargeSpeed, 2) + "%/min";
            }
            case "elapsed_charge":
                return b.pluggedIn() ? Battery.duration(sessions.sessionMinutes()) : "--";
            case "drain_rate": {
                double d = sessions.drainPerHour(b);
                return Double.isNaN(d) ? "--%/h" : Battery.trim(d, 1) + "%/h";
            }
            case "max_charge_current": {
                float a = Sessions.safeFloat(store, "sess_max_charge_a", 0f);
                return a > 0 ? Battery.trim(a, 2) + "A max" : "--A max";
            }
            case "max_charge_voltage": {
                float v = Sessions.safeFloat(store, "sess_max_charge_v", 0f);
                return v > 0 ? Battery.trim(v, 2) + "V max" : "--V max";
            }
            case "health": {
                int h = sessions.healthPct();
                return h < 0 ? "Health --" : "Health " + h + "%";
            }
            case "actual_mah": {
                int a = sessions.actualMah();
                return a < 0 ? "-- mAh" : a + " mAh";
            }
            case "design_mah": return store.designMah() + " mAh design";
            case "wear": {
                int h = sessions.healthPct();
                return h < 0 ? "Wear --" : "Wear " + Math.max(0, 100 - h) + "%";
            }
            case "cycles": return b.cycles >= 0 ? b.cycles + " cycles" : "-- cycles";
            case "mah_added": {
                long d = sessions.sessionMahDelta(b);
                return "+" + Math.max(0, d) + " mAh";
            }
            case "mah_used": {
                long d = sessions.sessionMahDelta(b);
                return Math.min(0, d) + " mAh";
            }
            case "lyrics":
                // Master OFF / front camera in use: no media or
                // network read at all, label hides (paused).
                if (!Lyrics.masterOn(store)
                        || OverlayService.frontCameraInUse())
                    return "";
                // Network/media read only because this label is shown.
                return Lyrics.currentLine(ctx, store);
            default:
                // Precise values are read from cache only here. Fetching
                // is coalesced into ONE ensure per tick/preview/editor
                // refresh (ensurePrecise), never one per label.
                if (Labels.isPrecise(id)) return Precise.value(id);
                return "";
        }
    }

    /** The label's main number in its shown unit, for Value-above/below
     *  visibility thresholds. Network = total KB/s, durations = minutes,
     *  Voltage-Current = volts, RAM = used GB. Labels with no honest
     *  number (date/time/protocol/charger/thermal status) return NaN and
     *  a value condition then safely shows the label. */
    double numericValue(String id, Battery b, String text) {
        switch (id) {
            case "date": case "time": case "protocol":
            case "charger_type": case "thermal_status": case "lyrics":
                return Double.NaN;
            case "network": return Battery.networkTotalBps() / 1024.0;
            case "batt_pct": return b.pct >= 0 ? b.pct : Double.NaN;
            case "batt_temp": return b.tempC();
            case "volt_amp": return b.voltageMv > 0 ? b.volts() : Double.NaN;
            case "power": return b.watts();
            case "time_full": {
                long m = sessions.etaMinutes(b, 100);
                return m < 0 ? Double.NaN : m;
            }
            case "time_empty": {
                long m = sessions.etaMinutes(b, 0);
                return m < 0 ? Double.NaN : m;
            }
            case "elapsed_charge": return sessions.sessionMinutes();
            case "uptime":
                return android.os.SystemClock.elapsedRealtime() / 60000.0;
            case "mah_added": case "mah_used":
                return sessions.sessionMahDelta(b);
            default:
                return LabelVisibility.parseNumeric(
                        text != null ? text : value(id, b));
        }
    }
    LabelVisibility.State visibilityState(String id, Battery b, String text) {
        return new LabelVisibility.State(b.charging(), b.pluggedIn(), b.pct,
                numericValue(id, b, text));
    }
    /** Editor/preview helper: hidden reason for this label right now. */
    String hiddenReason(String id, Battery b, String text) {
        return LabelVisibility.hiddenReason(store.labelVisibility(id),
                visibilityState(id, b, text));
    }

    /** One visible label segment (id + text) for per-label colours. */
    static final class Seg {
        final String id, text;
        final boolean left; // compat: Left group or not
        final int group; // Store.Mode GROUP_LEFT/CENTER/RIGHT
        Seg(String id, String text) { this(id, text, Store.Mode.GROUP_RIGHT); }
        Seg(String id, String text, boolean left) {
            this(id, text, left ? Store.Mode.GROUP_LEFT
                    : Store.Mode.GROUP_RIGHT);
        }
        Seg(String id, String text, int group) {
            this.id = id; this.text = text; this.group = group;
            this.left = group == Store.Mode.GROUP_LEFT;
        }
    }
    /** Precise labels worth fetching for this mode + Battery snapshot:
     *  only labels not already hidden by a state condition
     *  (charging/plugged/battery %) — minimal resource. */
    java.util.Set<String> preciseWanted(Store.Mode mode, Battery b) {
        java.util.Set<String> wanted = new java.util.HashSet<>();
        for (String id : mode.allLabels()) {
            if (!Labels.isPrecise(id)) continue;
            // Per-label refresh: a precise label not due for
            // recompute needs no root read this tick.
            if (!refreshDue(id)) continue;
            LabelVisibility.Config vc = store.labelVisibility(id);
            if (vc.needsValue() || LabelVisibility.visible(vc,
                    new LabelVisibility.State(b.charging(), b.pluggedIn(),
                            b.pct, Double.NaN)))
                wanted.add(id);
        }
        return wanted;
    }
    /** The single coalesced precise fetch for a tick: this mode's
     *  visible precise labels plus any extras the caller needs for the
     *  same tick (e.g. PD/charger for the charging notification),
     *  gated by the same Battery snapshot. */
    void ensurePrecise(Store.Mode mode, Battery b,
                       java.util.Collection<String> extra) {
        java.util.Set<String> wanted = preciseWanted(mode, b);
        if (extra != null) wanted.addAll(extra);
        if (wanted.isEmpty()) return; // zero root reads
        Precise.ensure(ctx, store, wanted,
                Math.max(5000, mode.intervalMs), b);
    }
    /** Mode-change kick: fetch precise categories for the new mode
     *  ASAP (async; overlay already rebuilt from cached values, the
     *  fetch completion refreshes precise labels when it lands). */
    void ensurePreciseNow(Store.Mode mode, Battery b) {
        java.util.Set<String> wanted = preciseWanted(mode, b);
        if (wanted.isEmpty()) return; // mode change alone: no root
        Precise.noteReason("mode change visible precise " + wanted);
        Precise.ensure(ctx, store, wanted,
                Math.max(5000, mode.intervalMs), b);
    }
    boolean refreshDue(String id) {
        int ms = store.labelRefreshMs(id);
        if (ms <= 0) return true;
        Object[] c = refreshCache.get(id);
        return c == null || LabelRefresh.due(ms, (Long) c[1],
                System.currentTimeMillis());
    }
    /** Label value honouring its refresh interval + CPU profile. */
    String valueRefreshed(String id, Battery b) {
        int ms = store.labelRefreshMs(id);
        long now = System.currentTimeMillis();
        if (ms > 0) {
            Object[] c = refreshCache.get(id);
            if (c != null && !LabelRefresh.due(ms, (Long) c[1], now))
                return (String) c[0];
        }
        long[] tok = DebugLog.profileStart();
        String v = value(id, b);
        DebugLog.profileEnd("label:" + id, tok);
        if (ms > 0 && v != null && !v.isEmpty())
            refreshCache.put(id, new Object[]{v, now});
        return v;
    }
    /** Visible segments: precise labels only with grant + real data;
     *  Network hidden completely below 30KB/s total traffic;
     *  visibility/text come from the network state machine
     *  (true 1s samples), never sampled here. */
    List<Seg> segments(Store.Mode mode, Battery b) {
        ensurePrecise(mode, b, null);
        return segmentsEnsured(mode, b);
    }
    /** Segments after the caller already ran the tick's one
     *  ensurePrecise (so notification extras share that fetch). */
    List<Seg> segmentsEnsured(Store.Mode mode, Battery b) {
        if (refreshCachePlugged == null
                || refreshCachePlugged != b.pluggedIn()) {
            refreshCache.clear();
            refreshCachePlugged = b.pluggedIn();
        }
        List<Seg> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        // Left, Center, Right groups, each with its own order.
        for (int g = 0; g < 3; g++) {
            List<String> group = mode.groupList(g);
            for (String id : LabelOrder.dedupe(group)) {
                if (!seen.add(id)) continue;
                LabelVisibility.Config vc = store.labelVisibility(id);
                // State-hidden labels are not measured at all (battery):
                // checked BEFORE any network/CPU/RAM/storage read.
                if (!vc.needsValue() && !LabelVisibility.visible(vc,
                        new LabelVisibility.State(b.charging(),
                                b.pluggedIn(), b.pct, Double.NaN)))
                    continue;
                if ("network".equals(id)
                        && !Battery.networkMachineShown()) continue;
                String v = "network".equals(id)
                        ? Battery.networkMachineText(
                                store.getBool("combine_traffic", false))
                        : valueRefreshed(id, b);
                if (v == null || v.isEmpty()) continue;
                // Per-label visibility condition (all 40 labels); hidden
                // removes only this segment/window, others stay still.
                if (!visibleWithHysteresis(id, vc, b, v)) continue;
                out.add(new Seg(id, v, g));
            }
        }
        return out;
    }
    /** Value-threshold hysteresis (v1.6.1): once shown, a value label
     *  stays until it crosses threshold by a 5% (min 1) band, so a
     *  reading hovering at the threshold cannot flap hide/show. */
    boolean visibleWithHysteresis(String id, LabelVisibility.Config vc,
                                  Battery b, String v) {
        LabelVisibility.State st = visibilityState(id, b, v);
        if (LabelVisibility.visible(vc, st)) { visShown.add(id); return true; }
        if (vc.needsValue() && visShown.contains(id)
                && !Double.isNaN(st.numeric)) {
            double band = Math.max(1.0, Math.abs(vc.threshold) * 0.05);
            LabelVisibility.Config relaxed = vc.copy();
            relaxed.threshold = LabelVisibility.VALUE_ABOVE.equals(vc.condition)
                    ? vc.threshold - band : vc.threshold + band;
            if (LabelVisibility.visible(relaxed, st)) return true;
        }
        visShown.remove(id);
        return false;
    }
    static String joinSegments(List<Seg> segs, String sep) {
        StringBuilder sb = new StringBuilder();
        for (Seg s : segs) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s.text);
        }
        return sb.toString();
    }
    /** Overlay/preview plain line (width measurement, migration). */
    String line(Store.Mode mode, Battery b) {
        return joinSegments(segments(mode, b), separator(mode.spacing));
    }
    /** Preview separator: spacing 0 = exactly one space (compact);
     *  the real overlay gap is measured exactly (see LabelAnimations). */
    static String separator(int spacing) {
        int n = Math.max(1, Math.min(6, spacing / 4 + 1));
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(' ');
        return s.toString();
    }
}
