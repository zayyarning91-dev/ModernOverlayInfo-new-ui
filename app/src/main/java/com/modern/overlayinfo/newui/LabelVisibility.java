package com.modern.overlayinfo.newui;

/** Per-label visibility condition (v1.5.2-beta), pure/JVM-testable.
 *  Every one of the 40 labels can hide itself by condition; hidden means
 *  only its own overlay window is removed (group closes the gap, other
 *  labels stay still). Shizuku hiding and the Network >=30KB/s rule apply
 *  in addition to this condition. */
final class LabelVisibility {
    static final String ALWAYS = "always";
    static final String CHARGING = "charging";       // actively charging only
    static final String DISCHARGING = "discharging"; // unplugged only
    static final String PLUGGED = "plugged";
    static final String UNPLUGGED = "unplugged";
    static final String BATT_BELOW = "batt_below";
    static final String BATT_ABOVE = "batt_above";
    static final String VALUE_ABOVE = "value_above";
    static final String VALUE_BELOW = "value_below";
    static final String[] CONDITIONS = {ALWAYS, CHARGING, DISCHARGING,
            PLUGGED, UNPLUGGED, BATT_BELOW, BATT_ABOVE,
            VALUE_ABOVE, VALUE_BELOW};
    static final String[] LABELS = {"Always", "Charging only",
            "Discharging only", "Plugged in", "Unplugged",
            "Battery below %", "Battery above %",
            "Value above threshold", "Value below threshold"};

    static final class Config {
        String condition; double threshold;
        Config(String condition, double threshold) {
            this.condition = normalize(condition);
            this.threshold = clampThreshold(this.condition, threshold);
        }
        Config copy() { return new Config(condition, threshold); }
        boolean needsThreshold() {
            return BATT_BELOW.equals(condition) || BATT_ABOVE.equals(condition)
                    || VALUE_ABOVE.equals(condition) || VALUE_BELOW.equals(condition);
        }
        boolean needsValue() {
            return VALUE_ABOVE.equals(condition) || VALUE_BELOW.equals(condition);
        }
    }
    /** Snapshot the condition is judged against. numeric = the label's
     *  main number in its shown unit (NaN when it has none). */
    static final class State {
        boolean charging, plugged; int battPct; double numeric;
        State(boolean charging, boolean plugged, int battPct, double numeric) {
            this.charging = charging; this.plugged = plugged;
            this.battPct = battPct; this.numeric = numeric;
        }
    }

    private LabelVisibility() {}

    static String normalize(String c) {
        if (c == null) return ALWAYS;
        String t = c.trim().toLowerCase(java.util.Locale.US)
                .replace(' ', '_').replace('-', '_');
        for (String known : CONDITIONS) if (known.equals(t)) return known;
        return ALWAYS;
    }
    static double clampThreshold(String condition, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) v = defaultThreshold(condition);
        if (BATT_BELOW.equals(condition) || BATT_ABOVE.equals(condition))
            return Math.max(0, Math.min(100, v));
        return Math.max(-1_000_000_000d, Math.min(1_000_000_000d, v));
    }
    static double defaultThreshold(String condition) {
        if (BATT_BELOW.equals(condition)) return 20;
        if (BATT_ABOVE.equals(condition)) return 80;
        return 0;
    }
    /** Sensible one-time defaults (absence of a saved entry = default;
     *  the user can change every label afterwards). */
    static Config defaultFor(String id) {
        if (id == null) return new Config(ALWAYS, 0);
        switch (id) {
            case "time_full": case "charge_speed":
            case "elapsed_charge": case "mah_added":
                return new Config(CHARGING, 0);
            case "time_empty": case "drain_rate": case "mah_used":
                return new Config(DISCHARGING, 0);
            case "pd_protocol": case "charger_live": case "charger_type":
            case "max_charge_current": case "max_charge_voltage":
                return new Config(PLUGGED, 0);
            default:
                return new Config(ALWAYS, 0);
        }
    }
    static Config sanitize(String condition, Double threshold, Config fallback) {
        Config f = fallback != null ? fallback : new Config(ALWAYS, 0);
        String c = condition != null ? normalize(condition) : f.condition;
        double t = threshold != null ? threshold
                : (c.equals(f.condition) ? f.threshold : defaultThreshold(c));
        return new Config(c, t);
    }

    /** True when the label may show. Unknown battery % or a label with no
     *  numeric value safely SHOWS (never hide on missing data). */
    static boolean visible(Config cfg, State st) {
        if (cfg == null || st == null) return true;
        switch (cfg.condition) {
            case CHARGING: return st.charging;
            case DISCHARGING: return !st.plugged;
            case PLUGGED: return st.plugged;
            case UNPLUGGED: return !st.plugged;
            case BATT_BELOW: return st.battPct < 0 || st.battPct < cfg.threshold;
            case BATT_ABOVE: return st.battPct < 0 || st.battPct > cfg.threshold;
            case VALUE_ABOVE:
                return Double.isNaN(st.numeric) || st.numeric > cfg.threshold;
            case VALUE_BELOW:
                return Double.isNaN(st.numeric) || st.numeric < cfg.threshold;
            default: return true;
        }
    }
    /** Short editor reason when hidden now, else null. */
    static String hiddenReason(Config cfg, State st) {
        if (visible(cfg, st)) return null;
        switch (cfg.condition) {
            case CHARGING: return "hidden · not charging";
            case DISCHARGING: return "hidden · plugged in";
            case PLUGGED: return "hidden · not plugged in";
            case UNPLUGGED: return "hidden · plugged in";
            case BATT_BELOW:
                return "hidden · battery not below " + trim(cfg.threshold) + "%";
            case BATT_ABOVE:
                return "hidden · battery not above " + trim(cfg.threshold) + "%";
            case VALUE_ABOVE:
                return "hidden · value not above " + trim(cfg.threshold);
            case VALUE_BELOW:
                return "hidden · value not below " + trim(cfg.threshold);
            default: return "hidden";
        }
    }
    static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.valueOf(Math.round(v * 100) / 100.0);
    }
    /** First signed number in a display string ("35.5°C" -> 35.5,
     *  "+850 mAh" -> 850, "GPU 42% 680MHz" -> 42); NaN when none.
     *  Callers exclude date/time/protocol labels explicitly. */
    static double parseNumeric(String text) {
        if (text == null) return Double.NaN;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[-+]?\\d[\\d,]*(\\.\\d+)?").matcher(text);
        if (!m.find()) return Double.NaN;
        try { return Double.parseDouble(m.group().replace(",", "")); }
        catch (Exception e) { return Double.NaN; }
    }
}
