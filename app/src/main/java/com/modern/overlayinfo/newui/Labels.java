package com.modern.overlayinfo.newui;

import java.util.*;

/** The 41-label catalogue. IDs are stable; merged labels replaced the old separate ones. */
final class Labels {
    static final class Def {
        final String id, name, category; final boolean precise;
        Def(String id, String name, String cat, boolean precise) {
            this.id = id; this.name = name; this.category = cat; this.precise = precise;
        }
    }

    static final String SYS = "System / Network / Time / Thermal";
    static final String LIVE = "Battery Live";
    static final String STATS = "Battery Statistics";
    static final String MEDIA = "Media";

    static final List<Def> ALL = new ArrayList<>();
    static final Map<String, Def> BY_ID = new HashMap<>();
    private static void add(String id, String name, String cat, boolean precise) {
        Def d = new Def(id, name, cat, precise); ALL.add(d); BY_ID.put(id, d);
    }
    static {
        // System / Network / Time / Thermal (18)
        add("cpu_pct", "CPU %", SYS, false);
        add("cpu_freq", "CPU frequency", SYS, false);
        add("ram", "RAM used/free", SYS, false);
        add("storage_free", "Storage free", SYS, false);
        add("uptime", "Uptime", SYS, false);
        add("thermal_status", "Thermal status", SYS, false);
        add("fps", "Real-time FPS", SYS, true);
        add("frametime", "Frametime", SYS, true);
        add("low1", "1% low FPS", SYS, true);
        add("gpu", "GPU", SYS, true);
        add("refresh", "Refresh rate", SYS, false);
        add("time", "Time", SYS, false);
        add("date", "Date", SYS, false);
        add("network", "Network", SYS, false);
        add("cpu_temp", "CPU temperature", SYS, true);
        add("gpu_temp", "GPU temperature", SYS, true);
        add("skin_temp", "Skin temperature", SYS, true);
        add("hottest_zone", "Hottest thermal zone", SYS, true);
        // Battery Live (15)
        add("batt_pct", "Battery %", LIVE, false);
        add("batt_temp", "Battery temperature", LIVE, false);
        add("volt_amp", "Voltage-Current (Battery)", LIVE, false);
        add("power", "Power (Battery)", LIVE, false);
        add("protocol", "Charge protocol", LIVE, false);
        add("pd_protocol", "PD charge protocol", LIVE, true);
        add("charger_live", "Charger current (live)", LIVE, true);
        add("charger_type", "Charger type", LIVE, false);
        add("time_full", "Estimated time to full", LIVE, false);
        add("time_empty", "Estimated time to empty", LIVE, false);
        add("charge_speed", "Charging speed", LIVE, false);
        add("elapsed_charge", "Elapsed charging time", LIVE, false);
        add("drain_rate", "Drain rate", LIVE, false);
        add("max_charge_current", "Max battery charge current", LIVE, false);
        add("max_charge_voltage", "Max battery charge voltage", LIVE, false);
        // Battery Statistics (7)
        add("health", "Actual battery health", STATS, false);
        add("actual_mah", "Actual battery capacity", STATS, false);
        add("design_mah", "Design capacity", STATS, false);
        add("wear", "Battery wear", STATS, false);
        add("cycles", "Charge cycles", STATS, false);
        add("mah_added", "mAh added this charge", STATS, false);
        add("mah_used", "mAh used since unplug", STATS, false);
        // Media (1): current synced lyric line, Center group by default
        add("lyrics", "Lyrics", MEDIA, false);
    }

    /** Lyrics is standalone (own page, like Broadcast): kept in
     *  BY_ID for modes/migration/service, excluded from picker. */
    static boolean isStandalone(String id) { return "lyrics".equals(id); }
    static List<Def> pickerLabels() {
        List<Def> out = new ArrayList<>();
        for (Def d : ALL) if (!isStandalone(d.id)) out.add(d);
        return out;
    }
    static boolean isPrecise(String id) { Def d = BY_ID.get(id); return d != null && d.precise; }
    static String name(String id) { Def d = BY_ID.get(id); return d == null ? id : d.name; }

    /** Old label IDs -> merged IDs (migration inputs only). */
    static String migrateId(String id) {
        if (id == null) return null;
        switch (id) {
            case "charge_w": case "discharge_w": case "charge_watt": case "discharge_watt":
                return "power";
            case "voltage": case "current": case "current_ma":
                return "volt_amp";
            case "net_down": case "net_up": case "download": case "upload":
                return "network";
            default: return BY_ID.containsKey(id) ? id : null;
        }
    }

    /** Migrate a saved label list: map old IDs, drop unknown, dedupe keeping first position. */
    static List<String> migrateList(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String id : in) {
            String m = migrateId(id);
            if (m != null && !out.contains(m)) out.add(m);
        }
        return out;
    }
}
