package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Declarative settings schema (Phase 5): ONE table drives both
 * export and import, replacing the two hand-duplicated allowlists
 * that had already diverged (lyrics_overrides was in neither, so a
 * restore silently lost manual song corrections).
 *
 * Pure Java (no Android, no org.json): Store converts JSONObject
 * trees to plain Map/List/String/Number/Boolean trees, this class
 * validates/sanitizes them detached, and Store applies the result
 * in a single commit. Every rule here is JVM-testable.
 *
 * Privileged keys (root_enabled / shizuku_enabled / start_boot)
 * are flagged: import strips them unless the user explicitly
 * confirms including them, so importing someone else's file can
 * never silently re-enable root-precise reading or boot overlay.
 * Grant state is absent from the table. API keys are absent
 * too, EXCEPT bc_gemini_key: the owner explicitly allowed API
 * keys in settings export (2027-01-01), so the Gemini key
 * exports/imports like a normal setting.
 */
final class SettingsSchema {
    private SettingsSchema() {}

    static final String APP_NAME = "ModernOverlayInfo New UI";
    /** Import also accepts exports from the original app, so the
     *  owner can migrate settings by hand; a fresh install of this
     *  separate app still starts with its own empty data. */
    static final String LEGACY_APP_NAME = "ModernOverlayInfo";
    /** Export format version written by exportJson. Import accepts
     *  1..EXPORT_VERSION; anything newer is rejected, not guessed. */
    static final int EXPORT_VERSION = 23; // v1.10.7 banner position

    static final int MAX_MODES = 64;
    static final int MAX_LABELS_PER_GROUP = 64;
    static final int MAX_MODE_NAME = 64;
    static final int MAX_MODE_ID = 64;
    static final int MAX_TRIGGER_VALUE = 256;
    static final int MAX_FONT = 32;
    static final int MAX_PRIORITY = 100;

    enum Type { BOOL, INT, FLOAT, STRING }

    static final class Entry {
        final String key;
        final Type type;
        final boolean exportable;   // written by exportJson
        final boolean importable;   // accepted by import
        final boolean privileged;   // needs explicit import confirm
        final boolean alwaysExport; // export even if pref absent
        final int maxLen;           // STRING cap (truncate)
        final long min, max;        // INT clamp (min>max = unclamped)
        final double fmin, fmax;    // FLOAT clamp

        Entry(String key, Type type, boolean exportable,
              boolean importable, boolean privileged,
              boolean alwaysExport, int maxLen,
              long min, long max, double fmin, double fmax) {
            this.key = key; this.type = type;
            this.exportable = exportable; this.importable = importable;
            this.privileged = privileged;
            this.alwaysExport = alwaysExport;
            this.maxLen = maxLen; this.min = min; this.max = max;
            this.fmin = fmin; this.fmax = fmax;
        }
    }

    private static Entry bool(String k) {
        return new Entry(k, Type.BOOL, true, true, false, false,
                0, 1, 0, 0, 0);
    }
    private static Entry boolPriv(String k) {
        return new Entry(k, Type.BOOL, true, true, true, false,
                0, 1, 0, 0, 0);
    }
    private static Entry boolImportOnly(String k) {
        return new Entry(k, Type.BOOL, false, true, false, false,
                0, 1, 0, 0, 0);
    }
    private static Entry integer(String k, long min, long max) {
        return new Entry(k, Type.INT, true, true, false, false,
                0, min, max, 0, 0);
    }
    private static Entry integerImportOnly(String k, long min, long max) {
        return new Entry(k, Type.INT, false, true, false, false,
                0, min, max, 0, 0);
    }
    private static Entry str(String k, int maxLen) {
        return new Entry(k, Type.STRING, true, true, false, false,
                maxLen, 1, 0, 0, 0);
    }
    private static Entry strImportOnly(String k, int maxLen) {
        return new Entry(k, Type.STRING, false, true, false, false,
                maxLen, 1, 0, 0, 0);
    }

    /** The one table. Order is export order. */
    static final List<Entry> TABLE = buildTable();
    static final Map<String, Entry> BY_KEY = index(TABLE);

    private static Map<String, Entry> index(List<Entry> table) {
        Map<String, Entry> m = new LinkedHashMap<>();
        for (Entry e : table) m.put(e.key, e);
        return m;
    }

    private static List<Entry> buildTable() {
        List<Entry> t = new ArrayList<>();
        // General / overlay. overlay_on is not privileged per se
        // (it only shows the overlay the user already permitted),
        // but start_boot/root/shizuku are.
        t.add(bool("overlay_on"));
        t.add(bool("auto_mode"));
        t.add(boolPriv("start_boot"));
        t.add(boolPriv("shizuku_enabled"));
        // root_enabled: preference only, never the grant; always
        // exported so an OFF state round-trips too.
        t.add(new Entry("root_enabled", Type.BOOL, true, true, true,
                true, 0, 1, 0, 0, 0));
        t.add(bool("debug_log_enabled"));
        t.add(bool("qs_tile"));
        t.add(bool("charging_notification"));
        t.add(bool("combine_traffic"));
        t.add(integer("net_threshold_kbs", 5, 500));
        t.add(integer("net_hidden_wait_s", 0, 30));
        t.add(integer("net_sample_s", 1, 10));
        t.add(bool("burn_in"));
        t.add(bool("front_camera_pause"));
        t.add(bool("style_right_edge_v1"));
        t.add(boolImportOnly("draggable")); // pre-per-mode legacy
        // Alerts.
        for (String p : new String[]{"alert80", "alert_full"})
            for (String s : new String[]{"on", "notification",
                    "sound", "vibration", "flash"})
                t.add(bool(p + "_" + s));
        // Lyrics switches.
        t.add(bool("lyrics_master_on"));
        t.add(bool("lyrics_synced_only"));
        t.add(bool("lyrics_allow_plain"));
        t.add(bool("lyrics_show_paused"));
        t.add(bool("lyrics_marquee"));
        t.add(bool("lyrics_word_highlight"));
        t.add(bool("lyrics_typewriter"));
        t.add(bool("lyrics_quick_line"));
        t.add(bool("lyrics_refresh_rate"));
        t.add(bool("lyrics_romanization"));
        t.add(bool("lyrics_translation"));
        t.add(bool("lyrics_google_translate"));
        t.add(bool("lyrics_trans_second_line"));
        t.add(bool("lyrics_text_shadow")); // legacy, migrates to combined
        t.add(bool("lyrics_backdrop")); // legacy, migrates to combined
        t.add(bool("lyrics_shadow_backdrop"));
        for (String src : new String[]{
                "bl_syllable", "unison_syllable", "bini_syllable",
                "unison_word", "qq_word", "netease_word",
                "bl_line", "unison_line", "bini_line", "lrclib_line",
                "kugou_line", "netease_line", "original_line",
                "unison_plain", "lrclib_plain", "netease_plain",
                "youtube_plain", "musixmatch_line"})
            t.add(bool("lyrics_source_on_" + src));
        t.add(bool("time_format_12h_lower"));
        t.add(bool("traffic_label_animation"));
        // Ints (clamped to the ranges the UI itself allows).
        t.add(integer("design_mah", 100, 30000));
        t.add(new Entry("traffic_animation_speed", Type.INT, true,
                true, false, true, 0, 0, 100, 0, 0));
        t.add(integer("lyrics_offset_ms", -10000, 10000));
        t.add(integer("lyrics_max_width_dp", 60, 600));
        t.add(integer("lyrics_word_trim_ms", -5000, 5000));
        t.add(integer("lyrics_line_trim_ms", -5000, 5000));
        t.add(integer("lyrics_text_size_pct", 40, 200));
        t.add(integer("lyrics_trans_size_pct", 40, 150));
        t.add(integer("lyrics_cache_ttl_days", 0, 3650));
        t.add(integer("lyrics_anim_ms", 200, 5000));
        t.add(integer("lyrics_main_color", Integer.MIN_VALUE, Integer.MAX_VALUE));
        t.add(integer("lyrics_trans_color", Integer.MIN_VALUE, Integer.MAX_VALUE));
        t.add(integer("lyrics_shadow_amount_pct", 0, 100));
        t.add(integer("lyrics_backdrop_alpha_pct", 0, 100));
        t.add(integer("lyrics_row_gap_dp", 0, 20));
        // Legacy global style (pre-v4 exports): import-only, Store
        // migrates them into every mode detached before commit.
        t.add(integerImportOnly("style_x", 0, 100000));
        t.add(integerImportOnly("style_y", 0, 100000));
        t.add(integerImportOnly("style_spacing", 0, 64));
        t.add(integerImportOnly("style_opacity", 5, 100));
        t.add(integerImportOnly("style_interval_ms", 500, 60000));
        t.add(new Entry("style_text_size", Type.FLOAT, false, true,
                false, false, 0, 1, 0, 5, 28));
        t.add(new Entry("style_letter_spacing", Type.FLOAT, false,
                true, false, false, 0, 1, 0, -0.1, 0.5));
        t.add(strImportOnly("style_font", MAX_FONT));
        // Strings.
        t.add(str("current_mode", MAX_MODE_ID));
        t.add(new Entry("traffic_animation_type", Type.STRING, true,
                true, false, true, 32, 1, 0, 0, 0));
        t.add(str("alert_sound_uri", 2048));
        t.add(str("alert_sound_name", 128));
        t.add(str("game_packages", 8192));
        t.add(str("lyrics_source_order", 1024));
        t.add(str("lyrics_translate_lang", 16));
        t.add(str("lyrics_line_weight", 32));
        t.add(str("lyrics_syllable_anim", 32));
        t.add(str("lyrics_text_anim", 32));
        t.add(str("time_format", 32));
        // Manual song corrections (Phase 5): exported/imported so a
        // restore keeps them. Contains song title/artist keys the
        // user corrected — the import confirm discloses this.
        // Capped at 100 override lines by LyricMatch.putOverride.
        t.add(str("lyrics_overrides", 262144));
        // Broadcast Feed (v1.10.0): settings only. Location
        // coordinates/name and fetched caches never export.
        t.add(bool("broadcast_on"));
        for (String k : new String[]{"world", "malaysia", "conditions",
                "news", "calendar", "countday", "word"})
            t.add(bool("bc_" + k));
        for (String k : new String[]{"temp", "feels", "humidity",
                "aqi", "rain", "wind", "uv"})
            t.add(bool("bc_cond_" + k));
        t.add(bool("bc_location_auto"));
        t.add(integer("bc_duration", 3, 15));
        for (String k : new String[]{"conditions", "news",
                "calendar", "holidays"})
            t.add(integer("bc_refresh_" + k, 1, 10080));
        t.add(str("bc_keywords", 4096));
        t.add(str("bc_animation", 32));
        t.add(str("bc_calendar_id", 32));
        t.add(str("bc_calendar_name", 128));
        t.add(str("bc_country", 8));
        t.add(str("bc_subdivision", 16));
        t.add(str("bc_countdays", 4096));
        t.add(str("bc_word_known", 2048));
        t.add(str("bc_word_indices", 128));
        t.add(integer("bc_slot_dp", 120, 400));
        t.add(bool("bc_prioritize_lyric"));
        t.add(integer("bc_news_per_keyword", 1, 10));
        t.add(integer("bc_slot_h_dp", 16, 48));
        t.add(integer("bc_anim_ms", 200, 2000));
        t.add(integer("bc_pos_x_dp", -200, 200));
        t.add(integer("bc_pos_y_dp", -24, 200));
        t.add(integer("bc_offline_icon_dp", 12, 64));
        // Weather provider choice exports; bc_weatherapi_key /
        // bc_owm_key are deliberately absent (like lyrics keys):
        // they never export and never import.
        t.add(str("bc_weather_provider", 16));
        // Gemini summary key: export/import allowed by owner
        // decision 2027-01-01 (masked in UI, never logged).
        t.add(str("bc_gemini_key", 256));
        // Banner text style (v1.1.18).
        t.add(integer("bc_text_color",
                Integer.MIN_VALUE, Integer.MAX_VALUE));
        t.add(bool("bc_shadow_on"));
        t.add(integer("bc_shadow_strength", 0, 100));
        t.add(bool("bc_outline_on"));
        t.add(integer("bc_outline_strength", 0, 100));
        return t;
    }

    static boolean isPrivileged(String key) {
        Entry e = BY_KEY.get(key);
        return e != null && e.privileged;
    }

    /** Per-mode Broadcast show/hide keys (D3): bc_mode_<modeId>
     *  is dynamic (custom mode ids cannot be enumerated in TABLE),
     *  so it is recognized by prefix instead. Boolean, exportable
     *  and importable, never privileged. Old export files without
     *  these keys still import (local values are kept, as with any
     *  absent pref). */
    static final String BC_MODE_PREFIX = "bc_mode_";

    static boolean isBcModeKey(String key) {
        return isDynamicModeKey(key, BC_MODE_PREFIX);
    }

    /** Per-mode Landscape preview keys (v1.1.2):
     *  landscape_preview_<modeId>, same dynamic-prefix treatment
     *  as bc_mode_. Boolean, exportable/importable, never
     *  privileged. Defaults are by mode type (Landscape ON,
     *  Gaming OFF) and applied in Store, not here. */
    static final String LANDSCAPE_PREVIEW_PREFIX =
            "landscape_preview_";

    static boolean isLandscapePreviewKey(String key) {
        return isDynamicModeKey(key, LANDSCAPE_PREVIEW_PREFIX);
    }

    private static boolean isDynamicModeKey(String key,
                                            String prefix) {
        if (key == null || !key.startsWith(prefix)) return false;
        String id = key.substring(prefix.length());
        return !id.isEmpty() && id.length() <= MAX_MODE_ID
                && id.trim().equals(id);
    }

    /** Table entry for a key, or a synthetic bool entry for a
     *  dynamic bc_mode_<modeId> key; null for unknown keys. */
    static Entry entryFor(String key) {
        Entry e = BY_KEY.get(key);
        if (e != null) return e;
        return isBcModeKey(key) || isLandscapePreviewKey(key)
                ? bool(key) : null;
    }

    /** Sanitized prefs: only schema keys, correct types, clamped /
     *  truncated values. Privileged keys are reported separately
     *  and included only when includePrivileged is true. */
    static final class PrefsResult {
        final Map<String, Object> values = new LinkedHashMap<>();
        final List<String> privilegedPresent = new ArrayList<>();
        int dropped; // unknown / wrong-typed entries
    }

    static PrefsResult sanitizePrefs(Map<String, Object> raw,
                                     boolean includePrivileged) {
        PrefsResult r = new PrefsResult();
        if (raw == null) return r;
        for (Map.Entry<String, Object> kv : raw.entrySet()) {
            Entry e = entryFor(kv.getKey());
            if (e == null || !e.importable) { r.dropped++; continue; }
            Object v = coerce(e, kv.getValue());
            if (v == null) { r.dropped++; continue; }
            if (e.privileged) {
                r.privilegedPresent.add(e.key);
                if (!includePrivileged) continue; // stripped
            }
            r.values.put(e.key, v);
        }
        return r;
    }

    /** Privileged keys that would turn ON if imported (for the
     *  explicit-confirm dialog; turning one OFF is not a risk but
     *  is still stripped without confirm, keeping local state). */
    static List<String> privilegedEnabling(Map<String, Object> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (Entry e : TABLE)
            if (e.privileged && Boolean.TRUE.equals(raw.get(e.key)))
                out.add(e.key);
        return out;
    }

    private static Object coerce(Entry e, Object v) {
        switch (e.type) {
            case BOOL:
                return v instanceof Boolean ? v : null;
            case INT: {
                if (!(v instanceof Number)) return null;
                long n = ((Number) v).longValue();
                if (e.min <= e.max) n = Math.max(e.min,
                        Math.min(e.max, n));
                return (int) n;
            }
            case FLOAT: {
                if (!(v instanceof Number)) return null;
                double d = ((Number) v).doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) return null;
                return (float) Math.max(e.fmin, Math.min(e.fmax, d));
            }
            case STRING: {
                if (!(v instanceof String)) return null;
                String s = (String) v;
                return s.length() > e.maxLen
                        ? s.substring(0, e.maxLen) : s;
            }
            default: return null;
        }
    }

    // ---- whole-file validation (detached, before any mutation) ----

    static final class Plan {
        String error; // non-null = reject the whole import
        int version = 1;
        final List<Map<String, Object>> modes = new ArrayList<>();
        PrefsResult prefs = new PrefsResult();
        int droppedModes;
    }

    /**
     * Validate an export tree. displayW/displayH are the current
     * display size in px (either orientation); mode X/Y are clamped
     * to the long edge so an imported mode can never sit permanently
     * off-screen in both orientations (layoutWindows additionally
     * clamps geometry to the live screen). Pass 0 to skip clamping
     * to a display (absolute sanity cap still applies).
     */
    static Plan validate(Map<String, Object> root,
                         boolean includePrivileged,
                         int displayW, int displayH) {
        Plan plan = new Plan();
        if (root == null) { plan.error = "not a settings file"; return plan; }
        Object app = root.get("app");
        if (app != null && !APP_NAME.equals(app)
                && !LEGACY_APP_NAME.equals(app)) {
            plan.error = "not a ModernOverlayInfo settings file";
            return plan;
        }
        Object ver = root.get("version");
        if (ver != null && !(ver instanceof Number)) {
            plan.error = "bad settings version"; return plan;
        }
        plan.version = ver == null ? 1 : ((Number) ver).intValue();
        if (plan.version < 1 || plan.version > EXPORT_VERSION) {
            plan.error = "settings version " + plan.version
                    + " is newer than this app understands";
            return plan;
        }
        Object modesObj = root.get("modes");
        if (!(modesObj instanceof List)) {
            plan.error = "settings file has no modes"; return plan;
        }
        List<?> rawModes = (List<?>) modesObj;
        if (rawModes.size() > MAX_MODES) {
            plan.error = "too many modes (" + rawModes.size() + ")";
            return plan;
        }
        int longEdge = Math.max(displayW, displayH);
        int cap = longEdge > 0 ? longEdge : 100000;
        Set<String> seenIds = new LinkedHashSet<>();
        Set<String> seenTypes = new LinkedHashSet<>();
        for (Object o : rawModes) {
            if (!(o instanceof Map)) { plan.droppedModes++; continue; }
            @SuppressWarnings("unchecked")
            Map<String, Object> m = sanitizeMode(
                    (Map<String, Object>) o, cap);
            String id = (String) m.get("id");
            String type = (String) m.get("type");
            // Duplicate IDs / duplicate built-in types: first wins,
            // later copies are dropped detached (never persisted).
            if (!seenIds.add(id)) { plan.droppedModes++; continue; }
            if (!"custom".equals(type) && !seenTypes.add(type)) {
                plan.droppedModes++; continue;
            }
            plan.modes.add(m);
        }
        if (plan.modes.isEmpty()) {
            plan.error = "settings file has no valid modes";
            return plan;
        }
        Object prefsObj = root.get("prefs");
        @SuppressWarnings("unchecked")
        Map<String, Object> rawPrefs = prefsObj instanceof Map
                ? (Map<String, Object>) prefsObj : null;
        plan.prefs = sanitizePrefs(rawPrefs, includePrivileged);
        // current_mode must name an imported mode (or a built-in
        // type Store will re-add); otherwise drop it and Store
        // falls back to Normal instead of a dangling id.
        Object cm = plan.prefs.values.get("current_mode");
        if (cm instanceof String) {
            boolean found = false;
            for (Map<String, Object> m : plan.modes)
                if (cm.equals(m.get("id"))) { found = true; break; }
            if (!found) plan.prefs.values.remove("current_mode");
        }
        return plan;
    }

    private static String trunc(Object v, int max, String fallback) {
        if (!(v instanceof String)) return fallback;
        String s = ((String) v).trim();
        if (s.isEmpty()) return fallback;
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static int clampInt(Object v, int def, int min, int max) {
        if (!(v instanceof Number)) return def;
        long n = ((Number) v).longValue();
        return (int) Math.max(min, Math.min(max, n));
    }

    private static List<Object> sanitizeLabels(Object v) {
        List<Object> out = new ArrayList<>();
        if (!(v instanceof List)) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (Object o : (List<?>) v) {
            if (out.size() >= MAX_LABELS_PER_GROUP) break;
            if (!(o instanceof String)) continue;
            String id = ((String) o).trim();
            if (id.isEmpty() || id.length() > MAX_MODE_ID) continue;
            if (seen.add(id)) out.add(id);
        }
        return out;
    }

    /** One mode map, sanitized: bounded strings, capped label
     *  lists, clamped numbers/positions/priority. Unknown fields
     *  are dropped; known fields keep their JSON names so Store can
     *  hand the map straight to Mode.fromJson. */
    static Map<String, Object> sanitizeMode(Map<String, Object> raw,
                                            int posCap) {
        Map<String, Object> m = new LinkedHashMap<>();
        int cap = posCap > 0 ? posCap : 100000;
        m.put("id", trunc(raw.get("id"), MAX_MODE_ID,
                "custom" + Math.abs(raw.hashCode())));
        m.put("name", trunc(raw.get("name"), MAX_MODE_NAME, "Mode"));
        String type = trunc(raw.get("type"), 32, "custom")
                .toLowerCase(java.util.Locale.US);
        if (!type.equals("normal") && !type.equals("landscape")
                && !type.equals("charging") && !type.equals("gaming"))
            type = "custom";
        m.put("type", type);
        m.put("trigger", trunc(raw.get("trigger"), 32, "manual")
                .toLowerCase(java.util.Locale.US));
        Object tv = raw.get("triggerValue");
        if (tv == null) tv = raw.get("trigger_value");
        m.put("triggerValue", tv instanceof String
                ? ((String) tv).substring(0, Math.min(
                        ((String) tv).length(), MAX_TRIGGER_VALUE))
                : "");
        m.put("labels", sanitizeLabels(raw.get("labels")));
        // Preserve absence (pre-v8 migration keys off it).
        if (raw.containsKey("leftLabels"))
            m.put("leftLabels", sanitizeLabels(raw.get("leftLabels")));
        if (raw.containsKey("centerLabels"))
            m.put("centerLabels",
                    sanitizeLabels(raw.get("centerLabels")));
        m.put("x", clampInt(raw.get("x"), 1070, 0, cap));
        m.put("y", clampInt(raw.get("y"), 4, 0, cap));
        m.put("leftX", clampInt(raw.get("leftX"), 8, 0, cap));
        m.put("leftY", clampInt(raw.get("leftY"), 4, 0, cap));
        m.put("centerX", clampInt(raw.get("centerX"), 0, 0, cap));
        m.put("centerY", clampInt(raw.get("centerY"), 4, 0, cap));
        if (raw.get("anchor") instanceof String)
            m.put("anchor", trunc(raw.get("anchor"), 32, ""));
        m.put("spacing", clampInt(raw.get("spacing"), 8, 0, 64));
        m.put("opacity", clampInt(raw.get("opacity"), 100, 5, 100));
        Object interval = raw.get("intervalMs");
        if (interval == null) interval = raw.get("interval");
        m.put("intervalMs", clampInt(interval, 2000, 500, 60000));
        m.put("priority", clampInt(raw.get("priority"), 0,
                -MAX_PRIORITY, MAX_PRIORITY));
        Object ts = raw.get("textSize");
        m.put("textSize", ts instanceof Number
                ? Math.max(5.0, Math.min(28.0,
                        ((Number) ts).doubleValue())) : 10.0);
        Object ls = raw.get("letterSpacing");
        m.put("letterSpacing", ls instanceof Number
                ? Math.max(-0.1, Math.min(0.5,
                        ((Number) ls).doubleValue())) : 0.02);
        m.put("font", trunc(raw.get("font"), MAX_FONT, "Default"));
        for (String b : new String[]{"draggable", "outlineOn",
                "shadowOn"})
            if (raw.get(b) instanceof Boolean) m.put(b, raw.get(b));
        m.put("outlineStrength",
                clampInt(raw.get("outlineStrength"), 70, 0, 100));
        m.put("shadowStrength",
                clampInt(raw.get("shadowStrength"), 70, 0, 100));
        return m;
    }
}
