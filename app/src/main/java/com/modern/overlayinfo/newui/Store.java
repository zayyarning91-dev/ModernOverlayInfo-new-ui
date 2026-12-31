package com.modern.overlayinfo.newui;

import android.content.*;
import org.json.*;
import java.util.*;

/** Modes + preferences persistence (SharedPreferences, same file as old builds). */
final class Store {
    static final class Mode {
        String id, name, type; // type: normal/landscape/charging/gaming/custom
        String trigger = "manual", triggerValue = "";
        List<String> labels = new ArrayList<>(); // Right group (compat name)
        List<String> leftLabels = new ArrayList<>(); // Left group, own order
        List<String> centerLabels = new ArrayList<>(); // Center group (v1.7.1)
        static final int GROUP_LEFT = 0, GROUP_CENTER = 1, GROUP_RIGHT = 2;
        int x = 1070, y = 4, spacing = 8, opacity = 100, intervalMs = 2000, priority = 0;
        int leftX = 8, leftY = 4; // Left group left-edge X / Y, per mode
        int centerX = 0, centerY = 4; // Center X (0 = screen centre) / Y
        boolean legacyNoLeftGroup = false; // transient: pre-v8 JSON
        List<String> allLabels() {
            List<String> out = new ArrayList<>();
            for (String id : leftLabels) if (!out.contains(id)) out.add(id);
            for (String id : centerLabels) if (!out.contains(id)) out.add(id);
            for (String id : labels) if (!out.contains(id)) out.add(id);
            return out;
        }
        boolean isLeft(String id) { return leftLabels.contains(id); }
        boolean isCenter(String id) { return centerLabels.contains(id); }
        int groupOf(String id) {
            if (leftLabels.contains(id)) return GROUP_LEFT;
            if (centerLabels.contains(id)) return GROUP_CENTER;
            return GROUP_RIGHT;
        }
        List<String> groupList(int group) {
            return group == GROUP_LEFT ? leftLabels
                    : group == GROUP_CENTER ? centerLabels : labels;
        }
        boolean isShown(String id) {
            return leftLabels.contains(id) || centerLabels.contains(id)
                    || labels.contains(id);
        }
        int shownCount() { return allLabels().size(); }
        /** Move a shown label between groups (appended to target order). */
        void moveToGroup(String id, boolean left) {
            moveToGroup(id, left ? GROUP_LEFT : GROUP_RIGHT);
        }
        void moveToGroup(String id, int group) {
            if (!isShown(id)) return;
            leftLabels.remove(id); centerLabels.remove(id); labels.remove(id);
            groupList(group).add(id);
        }
        void removeLabel(String id) {
            leftLabels.remove(id); centerLabels.remove(id); labels.remove(id);
        }
        float textSize = 10f, letterSpacing = 0.02f;
        String font = "Default";
        // Per-mode position/text settings (v1.4.5, supersedes global style):
        // every mode incl. custom stores its own copy of all fields above
        // plus draggable and outline/shadow below.
        boolean draggable = true;
        boolean outlineOn = true, shadowOn = true;
        int outlineStrength = 70, shadowStrength = 70;
        /** Copy ONLY style/position/text fields from another mode. */
        void copyStyleFrom(Mode o) {
            x = o.x; y = o.y; leftX = o.leftX; leftY = o.leftY;
            centerX = o.centerX; centerY = o.centerY;
            spacing = o.spacing; opacity = o.opacity;
            intervalMs = o.intervalMs; textSize = o.textSize;
            letterSpacing = o.letterSpacing; font = o.font;
            draggable = o.draggable;
            outlineOn = o.outlineOn; shadowOn = o.shadowOn;
            outlineStrength = o.outlineStrength;
            shadowStrength = o.shadowStrength;
        }
        Mode copy(String newId, String newName) {
            Mode m = new Mode();
            m.id = newId; m.name = newName; m.type = "custom";
            m.trigger = trigger; m.triggerValue = triggerValue;
            m.labels = new ArrayList<>(labels);
            m.leftLabels = new ArrayList<>(leftLabels);
            m.centerLabels = new ArrayList<>(centerLabels);
            m.priority = priority;
            m.copyStyleFrom(this);
            return m;
        }
        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("name", name); o.put("type", type);
            o.put("trigger", trigger); o.put("triggerValue", triggerValue);
            o.put("labels", new JSONArray(labels));
            o.put("leftLabels", new JSONArray(leftLabels));
            o.put("centerLabels", new JSONArray(centerLabels));
            o.put("x", x); o.put("y", y);
            o.put("leftX", leftX); o.put("leftY", leftY);
            o.put("centerX", centerX); o.put("centerY", centerY);
            o.put("spacing", spacing);
            o.put("opacity", opacity); o.put("intervalMs", intervalMs); o.put("priority", priority);
            o.put("textSize", textSize); o.put("letterSpacing", letterSpacing); o.put("font", font);
            o.put("draggable", draggable);
            o.put("outlineOn", outlineOn); o.put("shadowOn", shadowOn);
            o.put("outlineStrength", outlineStrength);
            o.put("shadowStrength", shadowStrength);
            return o;
        }
        static Mode fromJson(JSONObject o) {
            Mode m = new Mode();
            m.id = o.optString("id", "custom" + System.currentTimeMillis());
            m.name = o.optString("name", "Mode");
            m.type = o.optString("type", "custom");
            m.trigger = o.optString("trigger", "manual");
            m.triggerValue = o.optString("triggerValue", o.optString("trigger_value", ""));
            List<String> raw = new ArrayList<>();
            JSONArray a = o.optJSONArray("labels");
            if (a != null) for (int i = 0; i < a.length(); i++) raw.add(a.optString(i));
            m.labels = Labels.migrateList(raw);
            if ("charging".equals(m.type)) {
                int pi = m.labels.indexOf("protocol");
                if (pi >= 0 && !m.labels.contains("pd_protocol")) m.labels.set(pi, "pd_protocol");
                else if (pi >= 0) m.labels.remove(pi);
            }
            JSONArray la = o.optJSONArray("leftLabels");
            if (la != null) {
                List<String> lraw = new ArrayList<>();
                for (int i = 0; i < la.length(); i++) lraw.add(la.optString(i));
                m.leftLabels = Labels.migrateList(lraw);
                m.labels.removeAll(m.leftLabels); // a label lives in one group
            } else {
                // Pre-v8: all labels were Right group. One-time migration:
                // Normal's date moves to Left (owner request); every other
                // mode/label stays exactly where it was.
                m.legacyNoLeftGroup = true;
                if ("normal".equals(m.type) && m.labels.remove("date"))
                    m.leftLabels.add("date");
            }
            JSONArray ca = o.optJSONArray("centerLabels");
            if (ca != null) {
                List<String> craw = new ArrayList<>();
                for (int i = 0; i < ca.length(); i++) craw.add(ca.optString(i));
                m.centerLabels = Labels.migrateList(craw);
                m.labels.removeAll(m.centerLabels);
                m.leftLabels.removeAll(m.centerLabels);
            } else if ("normal".equals(m.type) && !m.isShown("lyrics")) {
                // v1.7.1 migration: Lyrics joins Normal's Center group.
                m.centerLabels.add("lyrics");
            }
            // legacy anchor -> free X/Y once
            int lx = o.optInt("x", 1070), ly = o.optInt("y", 4);
            String anchor = o.optString("anchor", "");
            if (anchor.toLowerCase().contains("right")) lx = 760 + lx;
            else if (anchor.toLowerCase().contains("cent")) lx = 380 + lx;
            if (anchor.toLowerCase().contains("bottom")) ly = 2100 + ly;
            m.x = Math.max(0, lx); m.y = Math.max(0, ly);
            m.leftX = Math.max(0, o.optInt("leftX", 8));
            m.leftY = Math.max(0, o.optInt("leftY", m.y));
            m.centerX = Math.max(0, o.optInt("centerX", 0));
            m.centerY = Math.max(0, o.optInt("centerY", m.y));
            m.spacing = Math.max(0, Math.min(64, o.optInt("spacing", 8)));
            m.opacity = Math.max(5, Math.min(100, o.optInt("opacity", 100)));
            m.intervalMs = Math.max(500, Math.min(60000,
                    o.optInt("intervalMs", o.optInt("interval", 2000))));
            m.priority = o.optInt("priority", 0);
            m.textSize = (float) Math.max(5, Math.min(28, o.optDouble("textSize", 10)));
            m.letterSpacing = (float) Math.max(-0.1, Math.min(0.5, o.optDouble("letterSpacing", 0.02)));
            m.trigger = m.trigger == null ? "manual" : m.trigger.trim().toLowerCase(Locale.US);
            if (m.id == null || m.id.isEmpty()) m.id = "custom" + System.nanoTime();
            if (m.name == null || m.name.trim().isEmpty()) m.name = "Mode";
            m.font = o.optString("font", "Default");
            m.draggable = o.optBoolean("draggable", true);
            m.outlineOn = o.optBoolean("outlineOn", true);
            m.shadowOn = o.optBoolean("shadowOn", true);
            m.outlineStrength = TextFx.clampStrength(o.optInt("outlineStrength", 70));
            m.shadowStrength = TextFx.clampStrength(o.optInt("shadowStrength", 70));
            return m;
        }
    }

    final SharedPreferences prefs;
    final java.io.File filesDir;
    // Heavy blobs (lyrics_cache/daily_totals/power_history/
    // session_history) live in dedicated filesDir files (BlobStore),
    // shared across Store instances so the in-memory cache is one.
    private static BlobStore sharedBlobs;
    private static java.io.File sharedBlobDir;
    static synchronized BlobStore blobsFor(java.io.File dir) {
        if (sharedBlobs == null || sharedBlobDir == null
                || !sharedBlobDir.equals(dir)) {
            sharedBlobs = new BlobStore(dir);
            sharedBlobDir = dir;
        }
        return sharedBlobs;
    }
    BlobStore blobs() { return blobsFor(filesDir); }
    /** Drop heavy in-memory blob copies + parsed JSON caches. */
    String blobSizesSummary() { return blobs().sizesSummary(); }
    long trimMemory() {
        long bytes = blobs().trimMemory();
        colorsCache = null; animsCache = null; visCache = null;
        refreshCache = null;
        colorsRaw = null; animsRaw = null; visRaw = null; refreshRaw = null;
        return bytes;
    }
    List<Mode> modes = new ArrayList<>();
    // Normal battery optimization: parsed-JSON caches keyed by the raw
    // pref string, so per-tick label lookups never re-parse JSON and
    // loadModes() is a no-op when another component did not change it.
    private String modesRaw, colorsRaw, animsRaw, visRaw, refreshRaw;
    private JSONObject colorsCache, animsCache, visCache, refreshCache;

    Store(Context c) {
        prefs = c.getSharedPreferences("modern_overlay_info", Context.MODE_PRIVATE);
        filesDir = c.getFilesDir();
        migrateBlobsOnce();
        loadModes();
    }

    /** Move heavy blobs out of the prefs XML into BlobStore files.
     *  Idempotent and loss-free: a prefs copy is removed (one
     *  commit for all keys) only after its value is safely in the
     *  blob file; if the write fails the prefs copy stays and is
     *  served from cache until a flush succeeds. An existing blob
     *  file wins over a leftover prefs copy (kill between file
     *  write and prefs removal). */
    private void migrateBlobsOnce() {
        SharedPreferences.Editor ed = null;
        for (String k : BlobStore.KEYS) {
            if (!prefs.contains(k)) continue;
            String legacy = rawPrefStr(k);
            if (blobs().migrate(k, legacy)) {
                if (ed == null) ed = prefs.edit();
                ed.remove(k);
            } else if (legacy != null) {
                blobs().putCached(k, legacy); // serve + retry on flush
            }
        }
        if (ed != null) ed.commit();
    }
    /** Raw prefs string bypassing blob routing (migration only). */
    private String rawPrefStr(String k) {
        try { return prefs.getString(k, null); }
        catch (ClassCastException e) {
            return coerceStr(prefs.getAll().get(k), null);
        }
    }

    static List<Mode> defaults() {
        List<Mode> list = new ArrayList<>();
        Mode n = new Mode(); n.id = "normal"; n.name = "Normal"; n.type = "normal";
        n.labels = Arrays.asList("network", "batt_temp", "volt_amp");
        n.leftLabels = Arrays.asList("date"); // date on the left by default
        n.centerLabels = Arrays.asList("lyrics"); // lyrics in the middle
        n.intervalMs = 2000; n.x = 1070; n.y = 4; list.add(n);
        Mode l = new Mode(); l.id = "landscape"; l.name = "Landscape"; l.type = "landscape";
        l.labels = Arrays.asList("network", "batt_pct", "batt_temp", "time");
        l.intervalMs = 2000; l.x = 2420; l.y = 4; list.add(l);
        Mode ch = new Mode(); ch.id = "charging"; ch.name = "Charging"; ch.type = "charging";
        ch.labels = Arrays.asList("batt_pct", "batt_temp", "volt_amp", "power", "pd_protocol", "charger_live", "time_full");
        ch.intervalMs = 5000; ch.x = 1070; ch.y = 4; list.add(ch);
        Mode g = new Mode(); g.id = "gaming"; g.name = "Gaming"; g.type = "gaming";
        g.labels = Arrays.asList("fps", "frametime", "low1", "cpu_temp", "gpu_temp", "skin_temp", "refresh");
        g.intervalMs = 1000; g.x = 1070; g.y = 4; list.add(g);
        for (Mode m : list) {
            m.labels = new ArrayList<>(m.labels);
            m.leftLabels = new ArrayList<>(m.leftLabels);
            m.centerLabels = new ArrayList<>(m.centerLabels);
        }
        return list;
    }

    /** Per-mode overlay style (v1.4.5): position (Right X/Y), text size,
     *  label/letter spacing, font, opacity, update interval, draggable and
     *  outline/shadow are stored PER MODE (incl. custom), superseding the
     *  v1.3.0 global style. One-time migration: the old global style_* values
     *  (+ global draggable) are copied into EVERY mode initially, then each
     *  mode edits independently. Pre-global installs (no style_init) keep
     *  the per-mode fields already stored in their modes JSON. */
    static void applyStyleToAll(List<Mode> modes, Mode src, boolean draggable) {
        if (src == null) return;
        for (Mode m : modes) { m.copyStyleFrom(src); m.draggable = draggable; }
    }
    void migratePerModeStyleOnce() {
        if (getBool("per_mode_style_v1", false)) return;
        if (getBool("style_init", false)) {
            Mode src = new Mode();
            src.x = getInt("style_x", 1070);
            src.y = getInt("style_y", 4);
            src.spacing = getInt("style_spacing", 8);
            src.opacity = getInt("style_opacity", 100);
            src.intervalMs = getInt("style_interval_ms", 2000);
            src.textSize = getFloat("style_text_size", 10f);
            src.letterSpacing = getFloat("style_letter_spacing", 0.02f);
            src.font = getStr("style_font", "Default");
            // outline/shadow are new in v1.4.5: defaults ON for every mode
            applyStyleToAll(modes, src, getBool("draggable", true));
        } else {
            boolean drag = getBool("draggable", true);
            for (Mode m : modes) m.draggable = drag;
        }
        // Flag + migrated modes in ONE commit: a kill between them
        // must never persist the flag without the data (audit 10).
        saveModesWithFlag("per_mode_style_v1");
    }
    /** Persist one mode's edited style; other modes are untouched. */
    void saveModeStyle(Mode m) { if (m != null) saveModes(); }

    /** Overlay X is the RIGHT edge (px from screen left), fixed behavior all
     *  modes (no anchor option): wider text grows LEFT, right side stays. */
    static int clampRightEdge(int right, int textWidth, int screenWidth) {
        if (screenWidth <= 0) return Math.max(0, right);
        int min = Math.min(Math.max(0, textWidth), screenWidth);
        return Math.max(min, Math.min(screenWidth, right));
    }
    static int leftForRightEdge(int right, int textWidth, int screenWidth) {
        int r = clampRightEdge(right, textWidth, screenWidth);
        return Math.max(0, r - Math.max(0, textWidth));
    }
    /** Center group left edge: centre-anchored, grows both sides,
     *  clamped on screen. centerX 0 = screen centre. Pure/testable. */
    static int centerLeftEdge(int centerX, int totalWidth, int screenWidth) {
        if (screenWidth <= 0) return 0;
        int cx = centerX > 0 ? centerX : screenWidth / 2;
        int left = cx - Math.max(0, totalWidth) / 2;
        return Math.max(0, Math.min(Math.max(0, screenWidth
                - Math.max(0, totalWidth)), left));
    }
    static int measureLine(Context c, Mode m, String line) {
        if (line == null || line.isEmpty()) return 0;
        android.graphics.Paint paint = new android.graphics.Paint();
        float px = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, m.textSize,
                c.getResources().getDisplayMetrics());
        paint.setTextSize(px);
        paint.setTypeface(OverlayService.fontFor(m.font));
        float w = paint.measureText(line);
        w += m.letterSpacing * px * line.length();
        return Math.max(0, Math.round(w));
    }
    /** One-time v1.4.2 migration: old X was LEFT edge. Preserve the current
     *  right edge: new X = old X + measured current line width, clamped. */
    void migrateRightEdge(Context c, int measuredWidthPx) {
        if (getBool("style_right_edge_v1", false)) return;
        if (!getBool("style_init", false)) {
            prefs.edit().putBoolean("style_right_edge_v1", true).commit();
            return; // fresh install: defaults already right-edge values
        }
        int screenW = c.getResources().getDisplayMetrics().widthPixels;
        int oldX = getInt("style_x", 620);
        int right = clampRightEdge(oldX + Math.max(0, measuredWidthPx),
                measuredWidthPx, screenW);
        for (Mode m : modes) m.x = right; // global-era: same X in all modes
        // style_x + flag + modes JSON in ONE commit (audit 10).
        try {
            JSONArray a = new JSONArray();
            for (Mode m : modes) a.put(m.toJson());
            String json = a.toString();
            if (prefs.edit().putInt("style_x", right)
                    .putBoolean("style_right_edge_v1", true)
                    .putString("modes", json).commit())
                modesRaw = json;
        } catch (Exception ignored) {}
    }

    synchronized void loadModes() {
        String json = getStr("modes", null);
        if (json != null && json.equals(modesRaw) && !modes.isEmpty()) return;
        modes = new ArrayList<>();
        if (json != null) {
            try {
                JSONArray a = new JSONArray(json);
                java.util.Set<String> seenIds = new java.util.HashSet<>();
                java.util.Set<String> seenTypes = new java.util.HashSet<>();
                for (int i = 0; i < a.length(); i++) {
                    try {
                        Mode mm = Mode.fromJson(a.getJSONObject(i));
                        if (!seenIds.add(mm.id)) continue;
                        if (!"custom".equals(mm.type) && !seenTypes.add(mm.type)) continue;
                        modes.add(mm);
                    } catch (Exception ignored) { /* keep valid modes */ }
                }
            } catch (Exception ignored) { modes = new ArrayList<>(); }
        }
        if (modes.isEmpty()) { modes = defaults(); saveModes(); }
        // ensure the four defaults exist (by type)
        for (Mode d : defaults()) {
            boolean found = false;
            for (Mode m : modes) if (d.type.equals(m.type)) { found = true; break; }
            if (!found) modes.add(d);
        }
        migratePerModeStyleOnce();
        boolean legacy = false;
        for (Mode m : modes) if (m.legacyNoLeftGroup) legacy = true;
        if (legacy) saveModes(); // persist Left-group migration exactly once
        else modesRaw = getStr("modes", null);
    }

    synchronized void saveModes() {
        try {
            JSONArray a = new JSONArray();
            for (Mode m : modes) a.put(m.toJson());
            String json = a.toString();
            modesRaw = json;
            if (!json.equals(getStr("modes", null)))
                prefs.edit().putString("modes", json).apply();
        } catch (Exception ignored) {}
    }
    /** Modes + a migration flag in one synchronous commit, so the
     *  flag can never persist without the migrated data. */
    void saveModesWithFlag(String flagKey) {
        try {
            JSONArray a = new JSONArray();
            for (Mode m : modes) a.put(m.toJson());
            String json = a.toString();
            if (prefs.edit().putString("modes", json)
                    .putBoolean(flagKey, true).commit())
                modesRaw = json;
        } catch (Exception ignored) {}
    }

    Mode byId(String id) {
        for (Mode m : modes) if (m.id.equals(id)) return m;
        return modes.isEmpty() ? defaults().get(0) : modes.get(0);
    }
    Mode byType(String type) {
        for (Mode m : modes) if (type.equals(m.type)) return m;
        return byId("normal");
    }
    /** Landscape preview per mode (v1.1.2): only Gaming and
     *  Landscape modes show the switch. Default preserves the
     *  old behaviour: Landscape ON, Gaming (and others) OFF. */
    static boolean landscapePreviewDefault(String type) {
        return "landscape".equals(type);
    }
    boolean landscapePreview(Mode m) {
        if (m == null) return false;
        return getBool(SettingsSchema.LANDSCAPE_PREVIEW_PREFIX + m.id,
                landscapePreviewDefault(m.type));
    }
    void setLandscapePreview(Mode m, boolean on) {
        if (m == null) return;
        putBool(SettingsSchema.LANDSCAPE_PREVIEW_PREFIX + m.id, on);
    }

    String currentModeId() { return getStr("current_mode", "normal"); }
    Mode currentMode() { return byId(currentModeId()); }
    void setCurrentMode(String id) { putStr("current_mode", id); }

    // Manual override while Auto is ON (Phase 1): a manual pick holds
    // until it expires or the trigger state changes (AutoMode rules).
    // New keys only; auto_mode/current_mode meanings are unchanged and
    // the override is local state, never exported.
    void setAutoOverride(String modeId) {
        putStr("auto_override_mode", modeId == null ? "" : modeId);
        putLong("auto_override_until",
                System.currentTimeMillis() + AutoMode.OVERRIDE_TTL_MS);
        putStr("auto_override_sig", ""); // service records the baseline
    }
    void clearAutoOverride() {
        putStr("auto_override_mode", "");
        putLong("auto_override_until", 0);
        putStr("auto_override_sig", "");
    }
    String autoOverrideMode() { return getStr("auto_override_mode", ""); }
    long autoOverrideUntil() { return getLong("auto_override_until", 0); }
    String autoOverrideSig() { return getStr("auto_override_sig", ""); }
    void setAutoOverrideSig(String sig) {
        putStr("auto_override_sig", sig == null ? "" : sig);
    }

    // Type-safe getters (v1.6.9 crash guard, Phase 2): direct
    // typed reads on the hot path (no getAll() map copy per call,
    // audit finding 2); only a ClassCastException (wrong-typed
    // persisted value from import/corruption/old version) falls
    // back to coercing the raw value, else the default.
    static boolean coerceBool(Object v, boolean def) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        if (v instanceof String) return Boolean.parseBoolean((String) v);
        return def;
    }
    static String coerceStr(Object v, String def) {
        if (v instanceof String) return (String) v;
        if (v != null) return String.valueOf(v);
        return def;
    }
    static int coerceInt(Object v, int def) {
        try {
            if (v instanceof Number) return ((Number) v).intValue();
            if (v instanceof String)
                return Integer.parseInt(((String) v).trim());
        } catch (Throwable ignored) {}
        return def;
    }
    static long coerceLong(Object v, long def) {
        try {
            if (v instanceof Number) return ((Number) v).longValue();
            if (v instanceof String)
                return Long.parseLong(((String) v).trim());
        } catch (Throwable ignored) {}
        return def;
    }
    static float coerceFloat(Object v, float def) {
        try {
            float f;
            if (v instanceof Number) f = ((Number) v).floatValue();
            else if (v instanceof String)
                f = Float.parseFloat(((String) v).trim());
            else return def;
            return Float.isNaN(f) || Float.isInfinite(f) ? def : f;
        } catch (Throwable ignored) { return def; }
    }
    boolean getBool(String k, boolean def) {
        try { return prefs.getBoolean(k, def); }
        catch (ClassCastException e) {
            return coerceBool(prefs.getAll().get(k), def);
        }
    }
    // Guarded writes: unchanged values never hit disk (normal optimization).
    void putBool(String k, boolean v) {
        if (!prefs.contains(k) || getBool(k, !v) != v)
            prefs.edit().putBoolean(k, v).apply();
    }
    /** Synchronous variant for state another component/process may
     *  read immediately after (QS tile refresh after the Settings
     *  Lyrics switch, v1.9.2): apply() only guarantees the
     *  in-memory value, a freshly bound tile service in a new
     *  process could still read the old disk value. */
    boolean putBoolCommit(String k, boolean v) {
        return prefs.edit().putBoolean(k, v).commit();
    }
    String getStr(String k, String def) {
        if (BlobStore.isBlobKey(k)) return blobs().get(k, def);
        try { return prefs.getString(k, def); }
        catch (ClassCastException e) {
            return coerceStr(prefs.getAll().get(k), def);
        }
    }
    void putStr(String k, String v) {
        if (BlobStore.isBlobKey(k)) {
            if (v == null ? blobs().get(k, null) != null
                    : !v.equals(blobs().get(k, null))
                            || blobs().isDirty(k)) {
                if (blobs().put(k, v) && prefs.contains(k))
                    prefs.edit().remove(k).apply(); // stale legacy copy
            }
            return;
        }
        if (v == null ? prefs.contains(k) : !v.equals(getStr(k, null)))
            prefs.edit().putString(k, v).apply();
    }
    /** Deferred blob write (daily totals): cache now, disk on
     *  flushBlob(). Reads via getStr see the new value at once. */
    void putBlobCached(String k, String v) { blobs().putCached(k, v); }
    boolean flushBlob(String k) {
        boolean ok = blobs().flush(k);
        if (ok && prefs.contains(k)) prefs.edit().remove(k).apply();
        return ok;
    }
    void quarantineBlob(String k) { blobs().quarantineKey(k); }
    int getInt(String k, int def) {
        try { return prefs.getInt(k, def); }
        catch (ClassCastException e) {
            return coerceInt(prefs.getAll().get(k), def);
        }
    }
    void putInt(String k, int v) {
        if (!prefs.contains(k) || getInt(k, v + 1) != v)
            prefs.edit().putInt(k, v).apply();
    }
    long getLong(String k, long def) {
        try { return prefs.getLong(k, def); }
        catch (ClassCastException e) {
            return coerceLong(prefs.getAll().get(k), def);
        }
    }
    void putLong(String k, long v) {
        if (!prefs.contains(k) || getLong(k, v + 1) != v)
            prefs.edit().putLong(k, v).apply();
    }
    float getFloat(String k, float def) {
        try {
            float f = prefs.getFloat(k, def);
            return Float.isNaN(f) || Float.isInfinite(f) ? def : f;
        } catch (ClassCastException e) {
            return coerceFloat(prefs.getAll().get(k), def);
        }
    }

    // ---- standalone Lyrics settings (own page, not a label) ----
    /** Lyric animation duration 200..5000ms. First read migrates
     *  the old lyrics label speed into the slower range. */
    int lyricsAnimMs() {
        if (prefs.contains("lyrics_anim_ms"))
            return LyricAnimations.clampDurationMs(
                    getInt("lyrics_anim_ms", 2600));
        int migrated = LyricAnimations.durationForSpeed(
                labelAnimation("lyrics").speed);
        putInt("lyrics_anim_ms", migrated);
        return migrated;
    }
    void setLyricsAnimMs(int ms) {
        putInt("lyrics_anim_ms", LyricAnimations.clampDurationMs(ms));
    }
    /** Main lyric colour; migrates existing lyrics label colour. */
    int lyricsMainColor() {
        if (prefs.contains("lyrics_main_color"))
            return getInt("lyrics_main_color", 0xFFFFFFFF) | 0xFF000000;
        int migrated = LabelColors.CUSTOM.equals(labelColorMode("lyrics"))
                ? labelCustomColor("lyrics") | 0xFF000000 : 0xFFFFFFFF;
        putInt("lyrics_main_color", migrated);
        return migrated;
    }
    void setLyricsMainColor(int c) { putInt("lyrics_main_color", c | 0xFF000000); }
    int lyricsTransColor() {
        if (prefs.contains("lyrics_trans_color"))
            return getInt("lyrics_trans_color", 0xCCFFFFFF);
        putInt("lyrics_trans_color", 0xCCFFFFFF);
        return 0xCCFFFFFF;
    }
    void setLyricsTransColor(int c) { putInt("lyrics_trans_color", c); }
    /** ONE combined shadow+backdrop switch for BOTH the lyric and
     *  translation rows. Migrates the old separate switches: on if
     *  either was on (both defaulted on), so nothing is lost. */
    boolean lyricsShadowBackdrop() {
        if (prefs.contains("lyrics_shadow_backdrop"))
            return getBool("lyrics_shadow_backdrop", true);
        boolean migrated = getBool("lyrics_text_shadow", true)
                || getBool("lyrics_backdrop", true);
        putBool("lyrics_shadow_backdrop", migrated);
        return migrated;
    }

    // ---- per-label colours: GLOBAL per label id across all modes ----
    // Stored as one JSON pref: {"network":{"mode":"custom","color":-16711681}}
    private JSONObject labelColorsObj() {
        String raw = getStr("label_colors", "{}");
        if (colorsCache != null && raw.equals(colorsRaw)) return colorsCache;
        try { colorsCache = new JSONObject(raw); }
        catch (Exception e) { colorsCache = new JSONObject(); }
        colorsRaw = raw;
        return colorsCache;
    }
    private void writeLabelColors(JSONObject all) {
        colorsCache = all; colorsRaw = all.toString();
        putStr("label_colors", colorsRaw);
    }
    String labelColorMode(String id) {
        JSONObject o = labelColorsObj().optJSONObject(id);
        return LabelColors.normalizeMode(o == null ? null : o.optString("mode", ""));
    }
    int labelCustomColor(String id) {
        JSONObject o = labelColorsObj().optJSONObject(id);
        return o == null ? LabelColors.DEFAULT_COLOR
                : o.optInt("color", LabelColors.DEFAULT_COLOR);
    }
    void setLabelColor(String id, String mode, int color) {
        if (Labels.BY_ID.get(id) == null) return;
        try {
            JSONObject all = labelColorsObj();
            String m = LabelColors.normalizeMode(mode);
            JSONObject o = new JSONObject();
            o.put("mode", m);
            o.put("color", color); // kept so returning to Custom restores it
            all.put(id, o);
            writeLabelColors(all);
        } catch (Exception ignored) {}
    }
    String labelColorsJson() { return labelColorsObj().toString(); }
    /** Detached cleaned label JSON + count (Phase 5 atomic import:
     *  nothing is written until the whole import commits once). */
    static final class Cleaned {
        final JSONObject json; final int count;
        Cleaned(JSONObject j, int n) { json = j; count = n; }
    }
    /** Clean colours: only known label ids, valid modes, numeric colours. */
    Cleaned cleanLabelColors(JSONObject all) {
        JSONObject clean = new JSONObject();
        if (all == null) return new Cleaned(clean, 0);
        int n = 0;
        try {
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                if (Labels.BY_ID.get(id) == null) continue;
                JSONObject o = all.optJSONObject(id);
                if (o == null) continue;
                String m = LabelColors.normalizeMode(o.optString("mode", ""));
                JSONObject c = new JSONObject();
                c.put("mode", m);
                c.put("color", o.opt("color") instanceof Number
                        ? ((Number) o.opt("color")).intValue()
                        : LabelColors.DEFAULT_COLOR);
                clean.put(id, c); if (!LabelColors.DEFAULT.equals(m)) n++;
            }
        } catch (Exception e) { throw new IllegalStateException(e); }
        return new Cleaned(clean, n);
    }

    // ---- per-label animations: GLOBAL per label id across all modes ----
    // {"network":{"on":true,"type":"barrel","speed":50}}; Network defaults
    // inherit the Settings traffic animation, other labels default OFF.
    private JSONObject labelAnimationsObj() {
        String raw = getStr("label_animations", "{}");
        if (animsCache != null && raw.equals(animsRaw)) return animsCache;
        try { animsCache = new JSONObject(raw); }
        catch (Exception e) { animsCache = new JSONObject(); }
        animsRaw = raw;
        return animsCache;
    }
    private void writeLabelAnimations(JSONObject all) {
        animsCache = all; animsRaw = all.toString();
        putStr("label_animations", animsRaw);
    }
    LabelAnimations.Config labelAnimation(String id) {
        LabelAnimations.Config def = LabelAnimations.defaultFor(id,
                trafficAnimation(), trafficAnimationType(), trafficAnimationSpeed());
        JSONObject o = labelAnimationsObj().optJSONObject(id);
        if (o == null) return def;
        return animFromJson(o, def);
    }
    /** Parse one label animation entry; missing fields keep fallback, so
     *  pre-v1.5.2 entries migrate to Value-change + Set. */
    static LabelAnimations.Config animFromJson(JSONObject o,
                                               LabelAnimations.Config def) {
        java.util.List<String> pool = null;
        JSONArray pa = o.optJSONArray("pool");
        if (pa != null) {
            pool = new ArrayList<>();
            for (int i = 0; i < pa.length(); i++)
                if (pa.opt(i) instanceof String) pool.add(pa.optString(i));
        }
        return LabelAnimations.sanitize(
                o.opt("on") instanceof Boolean ? o.optBoolean("on") : null,
                o.opt("type") instanceof String ? o.optString("type") : null,
                o.opt("speed") instanceof Number
                        ? ((Number) o.opt("speed")).intValue() : null,
                o.opt("trigger") instanceof String ? o.optString("trigger") : null,
                o.opt("autoSec") instanceof Number
                        ? ((Number) o.opt("autoSec")).intValue() : null,
                o.opt("random") instanceof Boolean ? o.optBoolean("random") : null,
                pool, def);
    }
    static JSONObject animToJson(LabelAnimations.Config cfg) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("on", cfg.on); o.put("type", cfg.type); o.put("speed", cfg.speed);
        o.put("trigger", cfg.trigger); o.put("autoSec", cfg.autoSec);
        o.put("random", cfg.random);
        o.put("pool", new JSONArray(cfg.pool));
        return o;
    }
    void setLabelAnimation(String id, LabelAnimations.Config cfg) {
        if (Labels.BY_ID.get(id) == null || cfg == null) return;
        try {
            JSONObject all = labelAnimationsObj();
            all.put(id, animToJson(cfg));
            writeLabelAnimations(all);
            if ("network".equals(id)) { // legacy traffic keys: export compat
                putBool("traffic_label_animation", cfg.on);
                putStr("traffic_animation_type", cfg.type);
                putInt("traffic_animation_speed", cfg.speed);
            }
        } catch (Exception ignored) {}
    }
    /** Legacy traffic keys (pre-v1.5.3 Settings card, removed): kept only
     *  so old exports/imports still map onto the Network label animation. */
    void setTrafficAnimation(boolean on, String type, int speed) {
        LabelAnimations.Config cfg = labelAnimation("network");
        cfg.on = on;
        String nt = TrafficAnimation.normalize(type);
        if (!nt.equals(cfg.type)) cfg.random = false; // explicit type pick
        cfg.type = nt;
        cfg.speed = TrafficAnimation.clampSpeed(speed);
        setLabelAnimation("network", cfg);
    }
    String labelAnimationsJson() { return labelAnimationsObj().toString(); }
    Cleaned cleanLabelAnimations(JSONObject all) {
        if (all == null) // older export: defaults (Network inherits traffic)
            return new Cleaned(new JSONObject(), 0);
        JSONObject clean = new JSONObject(); int n = 0;
        try {
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                if (Labels.BY_ID.get(id) == null) continue;
                JSONObject o = all.optJSONObject(id);
                if (o == null) continue;
                LabelAnimations.Config c = animFromJson(o,
                        LabelAnimations.defaultFor(id, true,
                                TrafficAnimation.BARREL,
                                TrafficAnimation.DEFAULT_SPEED));
                clean.put(id, animToJson(c)); if (c.on) n++;
            }
        } catch (Exception e) { throw new IllegalStateException(e); }
        return new Cleaned(clean, n);
    }

    // ---- per-label visibility conditions: GLOBAL per label id ----
    // {"time_full":{"condition":"charging","threshold":0}}; absence of an
    // entry = the sensible default for that label (LabelVisibility).
    private JSONObject labelVisibilityObj() {
        String raw = getStr("label_visibility", "{}");
        if (visCache != null && raw.equals(visRaw)) return visCache;
        try { visCache = new JSONObject(raw); }
        catch (Exception e) { visCache = new JSONObject(); }
        visRaw = raw;
        return visCache;
    }
    private void writeLabelVisibility(JSONObject all) {
        visCache = all; visRaw = all.toString();
        putStr("label_visibility", visRaw);
    }
    LabelVisibility.Config labelVisibility(String id) {
        LabelVisibility.Config def = LabelVisibility.defaultFor(id);
        JSONObject o = labelVisibilityObj().optJSONObject(id);
        if (o == null) return def;
        return LabelVisibility.sanitize(
                o.opt("condition") instanceof String
                        ? o.optString("condition") : null,
                o.opt("threshold") instanceof Number
                        ? ((Number) o.opt("threshold")).doubleValue() : null,
                def);
    }
    void setLabelVisibility(String id, LabelVisibility.Config cfg) {
        if (Labels.BY_ID.get(id) == null || cfg == null) return;
        try {
            JSONObject all = labelVisibilityObj();
            JSONObject o = new JSONObject();
            o.put("condition", cfg.condition);
            o.put("threshold", cfg.threshold);
            all.put(id, o);
            writeLabelVisibility(all);
        } catch (Exception ignored) {}
    }
    Cleaned cleanLabelVisibility(JSONObject all) {
        if (all == null) // older export: sensible defaults apply
            return new Cleaned(new JSONObject(), 0);
        JSONObject clean = new JSONObject(); int n = 0;
        try {
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                if (Labels.BY_ID.get(id) == null) continue;
                JSONObject o = all.optJSONObject(id);
                if (o == null) continue;
                LabelVisibility.Config c = LabelVisibility.sanitize(
                        o.opt("condition") instanceof String
                                ? o.optString("condition") : null,
                        o.opt("threshold") instanceof Number
                                ? ((Number) o.opt("threshold")).doubleValue()
                                : null,
                        LabelVisibility.defaultFor(id));
                JSONObject co = new JSONObject();
                co.put("condition", c.condition);
                co.put("threshold", c.threshold);
                clean.put(id, co);
                if (!LabelVisibility.ALWAYS.equals(c.condition)) n++;
            }
        } catch (Exception e) { throw new IllegalStateException(e); }
        return new Cleaned(clean, n);
    }


    // ---- per-label refresh interval: GLOBAL per label id ----
    // {"date":60000}; absence = LabelRefresh.defaultFor(id).
    private JSONObject labelRefreshObj() {
        String raw = getStr("label_refresh", "{}");
        if (refreshCache != null && raw.equals(refreshRaw)) return refreshCache;
        try { refreshCache = new JSONObject(raw); }
        catch (Exception e) { refreshCache = new JSONObject(); }
        refreshRaw = raw;
        return refreshCache;
    }
    int labelRefreshMs(String id) {
        Object v = labelRefreshObj().opt(id);
        return LabelRefresh.sanitize(
                v instanceof Number ? ((Number) v).intValue() : null, id);
    }
    void setLabelRefreshMs(String id, int ms) {
        if (!LabelRefresh.configurable(id)) return;
        try {
            JSONObject all = labelRefreshObj();
            all.put(id, LabelRefresh.sanitize(ms, id));
            refreshCache = all; refreshRaw = all.toString();
            putStr("label_refresh", refreshRaw);
        } catch (Exception ignored) {}
    }
    Cleaned cleanLabelRefresh(JSONObject all) {
        if (all == null) return new Cleaned(new JSONObject(), 0);
        JSONObject clean = new JSONObject(); int n = 0;
        try {
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                if (!LabelRefresh.configurable(id)) continue;
                Object v = all.opt(id);
                if (!(v instanceof Number)) continue;
                int ms = LabelRefresh.sanitize(
                        ((Number) v).intValue(), id);
                clean.put(id, ms);
                if (ms != LabelRefresh.defaultFor(id)) n++;
            }
        } catch (Exception e) { throw new IllegalStateException(e); }
        return new Cleaned(clean, n);
    }

    boolean trafficAnimation() { return getBool("traffic_label_animation", true); }
    String trafficAnimationType() {
        return TrafficAnimation.normalize(getStr("traffic_animation_type", TrafficAnimation.BARREL));
    }
    int trafficAnimationSpeed() {
        return TrafficAnimation.clampSpeed(getInt("traffic_animation_speed", TrafficAnimation.DEFAULT_SPEED));
    }
    int trafficAnimationDurationMs() {
        return TrafficAnimation.durationForSpeed(trafficAnimationSpeed());
    }
    boolean trafficAnimationActive() {
        return trafficAnimation() && TrafficAnimation.isAnimated(trafficAnimationType());
    }
    static final String OVERLAY_KEY = "overlay_on";
    boolean overlayOn() { return getBool(OVERLAY_KEY, false); }
    /** Overlay state is read immediately by the QS tile service and
     *  OverlayService, potentially in a fresh process: commit it
     *  synchronously before any tile refresh / service start-stop
     *  so Home, Modes, QS and the label windows cannot disagree
     *  (v1.9.3; apply() could leave a stale disk value). */
    boolean setOverlayOnCommit(boolean on) {
        return putBoolCommit(OVERLAY_KEY, on);
    }
    boolean autoMode() { return getBool("auto_mode", true); }
    boolean draggable(Mode m) { return m == null || m.draggable; }
    /** Master Shizuku switch (Settings ACCESS, v1.6.6-beta; was Modes).
     *  Default ON so
     *  existing installs keep precise labels; OFF = no Shizuku calls at
     *  all, precise labels hidden/dimmed, selections kept. */
    boolean shizukuEnabled() { return getBool("shizuku_enabled", true); }
    void setShizukuEnabled(boolean on) { putBool("shizuku_enabled", on); }
    boolean shizukuGranted() {
        return shizukuEnabled() && getBool("shizuku_granted", false);
    }
    /** Root precise source (v1.6.0-beta): root_enabled is the exported
     *  preference; the grant itself is never exported/imported. */
    boolean rootEnabled() { return getBool("root_enabled", false); }
    void setRootEnabled(boolean on) { putBool("root_enabled", on); }
    boolean rootGrantedHint() {
        if (getBool("root_granted", false)) return true;
        // v1.7.1: a recorded grant must survive a lost hint flag —
        // status granted or a past successful root read proves it.
        return RootHelper.GRANTED.equals(getStr("root_status", ""))
                || getLong("root_last_ok", 0) > 0;
    }
    static boolean rootHintEffective(boolean hint, String status,
                                     long lastOk) {
        return hint || RootHelper.GRANTED.equals(status) || lastOk > 0;
    }
    void setRootGrantedHint(boolean on) { putBool("root_granted", on); }
    /** Precise gate (v1.6.6-beta): (Root ON + granted) OR
     *  (Shizuku ON + connected/granted). Root preferred when both. */
    static boolean preciseAvailable(boolean rootOn, boolean rootGranted,
                                    boolean shizukuOn, boolean shizukuGranted) {
        return (rootOn && rootGranted) || (shizukuOn && shizukuGranted);
    }
    boolean preciseGranted() {
        return RootHelper.usable(this) || shizukuGranted();
    }
    int designMah() { return Math.max(100, Math.min(30000, getInt("design_mah", 6000))); }
    // Network timing (v1.1.1): global per Network label, all modes.
    int netThresholdKbs() {
        return NetworkStateMachine.clampThresholdKbs(getInt(
                "net_threshold_kbs",
                NetworkStateMachine.DEF_THRESHOLD_KBS));
    }
    void setNetThresholdKbs(int v) {
        putInt("net_threshold_kbs",
                NetworkStateMachine.clampThresholdKbs(v));
    }
    int netHiddenWaitSec() {
        return NetworkStateMachine.clampHiddenWaitSec(getInt(
                "net_hidden_wait_s",
                NetworkStateMachine.DEF_HIDDEN_WAIT_SEC));
    }
    void setNetHiddenWaitSec(int v) {
        putInt("net_hidden_wait_s",
                NetworkStateMachine.clampHiddenWaitSec(v));
    }
    int netSampleSec() {
        return NetworkStateMachine.clampSampleSec(getInt(
                "net_sample_s", NetworkStateMachine.DEF_SAMPLE_SEC));
    }
    void setNetSampleSec(int v) {
        putInt("net_sample_s", NetworkStateMachine.clampSampleSec(v));
    }
    /** Time label format (v1.7.9): default existing 24h. */
    String timeFormat() {
        return TimeFormat.normalize(getStr("time_format", TimeFormat.H24));
    }
    void setTimeFormat(String id) {
        String f = TimeFormat.normalize(id);
        putStr("time_format", f);
        if (!TimeFormat.is24Hour(f))
            putBool("time_format_12h_lower", TimeFormat.isLowerCase(f));
    }
    /** Settings 24-hour toggle: seconds + am/pm case preserved. */
    void set24Hour(boolean on) {
        setTimeFormat(TimeFormat.with24Hour(timeFormat(), on,
                getBool("time_format_12h_lower", false)));
    }

    /** Full export: modes + schema preferences (SettingsSchema is
     *  the one table for export AND import). Includes
     *  lyrics_overrides (manual song corrections); never API keys
     *  or grant state. Throws on failure (Phase 5): the caller
     *  must fail loudly instead of writing "{}" and toasting
     *  success. */
    String exportJson() throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", SettingsSchema.APP_NAME);
        root.put("version", SettingsSchema.EXPORT_VERSION);
        JSONArray a = new JSONArray();
        synchronized (this) {
            for (Mode m : modes) a.put(m.toJson());
        }
        root.put("modes", a);
        JSONObject p = new JSONObject();
        for (SettingsSchema.Entry e : SettingsSchema.TABLE) {
            if (!e.exportable) continue;
            if (!e.alwaysExport && !prefs.contains(e.key)) continue;
            switch (e.type) {
                case BOOL:
                    p.put(e.key, "root_enabled".equals(e.key)
                            ? rootEnabled() : getBool(e.key, false));
                    break;
                case INT:
                    p.put(e.key, "traffic_animation_speed".equals(e.key)
                            ? trafficAnimationSpeed()
                            : getInt(e.key, 0));
                    break;
                case FLOAT:
                    p.put(e.key, (double) getFloat(e.key, 0f));
                    break;
                case STRING:
                    p.put(e.key, "traffic_animation_type".equals(e.key)
                            ? trafficAnimationType()
                            : getStr(e.key, ""));
                    break;
            }
        }
        // D3: per-mode Broadcast show/hide (bc_mode_<modeId>) is
        // dynamic, so it cannot sit in SettingsSchema.TABLE. Export
        // the effective value for every current mode (default ON
        // except landscape/gaming, mirroring Broadcast.modeOn) so a
        // restore reproduces it exactly, custom modes included.
        java.util.List<Mode> modesCopy;
        synchronized (this) { modesCopy = new ArrayList<>(modes); }
        for (Mode m : modesCopy) {
            boolean def = !"landscape".equals(m.type)
                    && !"gaming".equals(m.type);
            p.put(SettingsSchema.BC_MODE_PREFIX + m.id,
                    getBool(SettingsSchema.BC_MODE_PREFIX + m.id, def));
            // Landscape preview (v1.1.2): dynamic per-mode key,
            // exported for the two types that show the switch.
            if ("landscape".equals(m.type)
                    || "gaming".equals(m.type))
                p.put(SettingsSchema.LANDSCAPE_PREVIEW_PREFIX + m.id,
                        landscapePreview(m));
        }
        root.put("prefs", p);
        root.put("labelColors", labelColorsObj());
        root.put("labelAnimations", labelAnimationsObj());
        root.put("labelVisibility", labelVisibilityObj());
        root.put("labelRefresh", labelRefreshObj());
        return root.toString(2);
    }

    /** Detached import preview: parse + validate, mutate nothing.
     *  The UI shows privileged keys that would turn ON and asks
     *  explicitly before applyImport() runs. */
    static final class ImportPreview {
        String error;
        SettingsSchema.Plan plan;
        JSONObject root;
        List<String> privilegedEnabling = new ArrayList<>();
        boolean hasOverrides;
        String summary() {
            if (error != null) return error;
            return plan.modes.size() + " modes, "
                    + plan.prefs.values.size() + " settings"
                    + (hasOverrides
                            ? ", incl. manual lyric corrections" : "");
        }
    }

    ImportPreview previewImport(String text, int displayW,
                                int displayH) {
        ImportPreview pv = new ImportPreview();
        try {
            JsonTree.parseObject(text); // strict: corrupt/duplicate keys
            pv.root = new JSONObject(text);
            Map<String, Object> tree = jsonToTree(pv.root);
            @SuppressWarnings("unchecked")
            Map<String, Object> rawPrefs = tree.get("prefs") instanceof Map
                    ? (Map<String, Object>) tree.get("prefs") : null;
            pv.privilegedEnabling =
                    SettingsSchema.privilegedEnabling(rawPrefs);
            pv.hasOverrides = rawPrefs != null
                    && rawPrefs.get("lyrics_overrides") instanceof String
                    && !((String) rawPrefs.get("lyrics_overrides"))
                            .isEmpty();
            // Preview counts exclude privileged keys (the default
            // stripped import); applyImport re-validates with the
            // user's explicit choice.
            pv.plan = SettingsSchema.validate(tree, false,
                    displayW, displayH);
            pv.error = pv.plan.error;
        } catch (Exception e) {
            pv.error = "not a valid settings file";
            DebugLog.error("import preview", e);
        }
        return pv;
    }

    /**
     * Atomic import (Phase 5): everything is validated and built
     * detached (SettingsSchema caps/dedupe/clamps, cleaned label
     * JSON, migrated modes), then applied in ONE prefs commit.
     * Any failure before the commit changes nothing; a failed
     * commit changes nothing in memory either. Privileged keys
     * (root/shizuku/start_boot) are stripped unless
     * includePrivileged was explicitly confirmed. Returns a
     * summary, or null on failure (details in the debug log).
     * Safe to call off the main thread.
     */
    String importJson(String text, boolean includePrivileged,
                      int displayW, int displayH) {
        try {
            JsonTree.parseObject(text); // strict pre-validation
            JSONObject root = new JSONObject(text);
            SettingsSchema.Plan plan = SettingsSchema.validate(
                    jsonToTree(root), includePrivileged,
                    displayW, displayH);
            if (plan.error != null) {
                DebugLog.log("IMPORT", "rejected: " + plan.error);
                return null;
            }
            Map<String, Object> vals = plan.prefs.values;
            // Modes detached: sanitized maps -> Mode, built-ins
            // re-added, legacy global style migrated in memory.
            List<Mode> imported = new ArrayList<>();
            for (Map<String, Object> mm : plan.modes)
                imported.add(Mode.fromJson(treeToJson(mm)));
            for (Mode d : defaults()) {
                boolean found = false;
                for (Mode m : imported)
                    if (d.type.equals(m.type)) { found = true; break; }
                if (!found) imported.add(d);
            }
            if (plan.version < 4 && vals.containsKey("style_x")) {
                Mode src = new Mode();
                src.x = intVal(vals, "style_x", 1070);
                src.y = intVal(vals, "style_y", 4);
                src.spacing = intVal(vals, "style_spacing", 8);
                src.opacity = intVal(vals, "style_opacity", 100);
                src.intervalMs = intVal(vals, "style_interval_ms", 2000);
                src.textSize = floatVal(vals, "style_text_size", 10f);
                src.letterSpacing =
                        floatVal(vals, "style_letter_spacing", 0.02f);
                src.font = strVal(vals, "style_font", "Default");
                applyStyleToAll(imported, src,
                        boolVal(vals, "draggable", true));
            }
            // current_mode: validated against imported modes by the
            // schema; fall back to Normal when absent/dropped.
            String currentMode = strVal(vals, "current_mode", null);
            if (currentMode == null) {
                for (Mode m : imported)
                    if ("normal".equals(m.type)) currentMode = m.id;
                if (currentMode == null) currentMode = imported.get(0).id;
            }
            Cleaned colors = cleanLabelColors(
                    root.optJSONObject("labelColors"));
            Cleaned anims = cleanLabelAnimations(
                    root.optJSONObject("labelAnimations"));
            Cleaned vis = cleanLabelVisibility(
                    root.optJSONObject("labelVisibility"));
            Cleaned refresh = cleanLabelRefresh(
                    root.optJSONObject("labelRefresh"));
            JSONArray modesArr = new JSONArray();
            for (Mode m : imported) modesArr.put(m.toJson());
            String modesJson = modesArr.toString();

            SharedPreferences.Editor ed = prefs.edit();
            ed.putString("modes", modesJson);
            ed.putString("current_mode", currentMode);
            int restored = 0;
            for (Map.Entry<String, Object> kv : vals.entrySet()) {
                if ("current_mode".equals(kv.getKey())) continue;
                putTyped(ed, kv.getKey(), kv.getValue());
                restored++;
            }
            // Defaults for keys older exports lack (same rules as
            // before, now in the same single commit). Privileged
            // defaults only apply when privileged import was
            // confirmed or the file predates the keys AND the user
            // confirmed; stripped privileged keys keep local state.
            if (includePrivileged) {
                if (!vals.containsKey("shizuku_enabled"))
                    ed.putBoolean("shizuku_enabled", true);
                if (!vals.containsKey("root_enabled"))
                    ed.putBoolean("root_enabled", false);
                if (!vals.containsKey("start_boot"))
                    ed.putBoolean("start_boot", true);
            }
            if (!vals.containsKey("debug_log_enabled"))
                ed.putBoolean("debug_log_enabled", true);
            if (!vals.containsKey("traffic_label_animation"))
                ed.putBoolean("traffic_label_animation", true);
            ed.putString("traffic_animation_type",
                    TrafficAnimation.normalize(
                            strVal(vals, "traffic_animation_type", null)));
            ed.putInt("traffic_animation_speed",
                    TrafficAnimation.clampSpeed(intVal(vals,
                            "traffic_animation_speed",
                            TrafficAnimation.DEFAULT_SPEED)));
            // Network label animation (if imported) also drives the
            // legacy traffic keys, in the same commit.
            JSONObject net = anims.json.optJSONObject("network");
            if (net != null) {
                LabelAnimations.Config nc = animFromJson(net,
                        LabelAnimations.defaultFor("network", true,
                                TrafficAnimation.BARREL,
                                TrafficAnimation.DEFAULT_SPEED));
                ed.putBoolean("traffic_label_animation", nc.on);
                ed.putString("traffic_animation_type", nc.type);
                ed.putInt("traffic_animation_speed", nc.speed);
            }
            ed.putBoolean("per_mode_style_v1", true);
            if (plan.version < 4)
                ed.putBoolean("style_init", vals.containsKey("style_x"));
            if (plan.version < 2)
                ed.putBoolean("style_right_edge_v1", false);
            // Grant is never imported. Keep a grant recorded on THIS
            // phone when root stays enabled; never invent one.
            boolean rootOnAfter = vals.containsKey("root_enabled")
                    ? boolVal(vals, "root_enabled", false)
                    : rootEnabled();
            boolean localGrant = getBool("root_granted", false)
                    && RootHelper.GRANTED.equals(getStr("root_status", ""));
            if (localGrant && rootOnAfter) {
                ed.putBoolean("root_granted", true);
                ed.putString("root_status", RootHelper.GRANTED);
                ed.putString("root_error", "");
            } else if (!localGrant) {
                ed.putBoolean("root_granted", false);
                ed.putString("root_status", RootHelper.NOT_REQUESTED);
                ed.putString("root_error", "");
            }
            ed.putString("label_colors", colors.json.toString());
            ed.putString("label_animations", anims.json.toString());
            ed.putString("label_visibility", vis.json.toString());
            ed.putString("label_refresh", refresh.json.toString());
            if (!ed.commit()) {
                DebugLog.log("IMPORT", "commit failed, nothing applied");
                return null;
            }
            // Commit landed: swap in-memory state to match.
            synchronized (this) {
                modes = imported;
                modesRaw = modesJson;
                colorsCache = colors.json;
                colorsRaw = colors.json.toString();
                animsCache = anims.json;
                animsRaw = anims.json.toString();
                visCache = vis.json;
                visRaw = vis.json.toString();
                refreshCache = refresh.json;
                refreshRaw = refresh.json.toString();
            }
            DebugLog.log("IMPORT", "applied v" + plan.version + " "
                    + imported.size() + " modes, " + restored
                    + " settings, privileged="
                    + (includePrivileged ? "included" : "stripped")
                    + ", droppedModes=" + plan.droppedModes
                    + ", droppedPrefs=" + plan.prefs.dropped);
            return imported.size() + " modes, " + restored
                    + " settings, " + colors.count + " label colours, "
                    + anims.count + " label animations, " + vis.count
                    + " visibility conditions"
                    + (vals.containsKey("lyrics_overrides")
                            ? ", lyric corrections restored" : "");
        } catch (Exception e) {
            DebugLog.error("import", e);
            return null;
        }
    }

    private static void putTyped(SharedPreferences.Editor ed,
                                 String key, Object v) {
        SettingsSchema.Entry e = SettingsSchema.entryFor(key);
        if (e == null || v == null) return;
        switch (e.type) {
            case BOOL: ed.putBoolean(key, (Boolean) v); break;
            case INT: ed.putInt(key, ((Number) v).intValue()); break;
            case FLOAT: ed.putFloat(key, ((Number) v).floatValue()); break;
            case STRING: ed.putString(key, (String) v); break;
        }
    }
    private static int intVal(Map<String, Object> m, String k, int def) {
        Object v = m.get(k);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }
    private static float floatVal(Map<String, Object> m, String k,
                                  float def) {
        Object v = m.get(k);
        return v instanceof Number ? ((Number) v).floatValue() : def;
    }
    private static boolean boolVal(Map<String, Object> m, String k,
                                   boolean def) {
        Object v = m.get(k);
        return v instanceof Boolean ? (Boolean) v : def;
    }
    private static String strVal(Map<String, Object> m, String k,
                                 String def) {
        Object v = m.get(k);
        return v instanceof String ? (String) v : def;
    }

    /** JSONObject tree -> plain Map/List/scalar tree for the pure
     *  SettingsSchema validator. Depth-capped. */
    static Map<String, Object> jsonToTree(JSONObject o)
            throws JSONException {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) jsonToTree(o, 0);
        return m;
    }
    private static Object jsonToTree(Object v, int depth)
            throws JSONException {
        if (v == null || v == JSONObject.NULL || depth > 8) return null;
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            Map<String, Object> m = new LinkedHashMap<>();
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                m.put(k, jsonToTree(o.opt(k), depth + 1));
            }
            return m;
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < a.length(); i++)
                list.add(jsonToTree(a.opt(i), depth + 1));
            return list;
        }
        return v; // String / Number / Boolean
    }
    /** Plain tree -> JSONObject (sanitized mode maps). */
    static JSONObject treeToJson(Map<String, Object> m)
            throws JSONException {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, Object> kv : m.entrySet())
            o.put(kv.getKey(), treeValue(kv.getValue()));
        return o;
    }
    private static Object treeValue(Object v) throws JSONException {
        if (v instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) v;
            return treeToJson(m);
        }
        if (v instanceof List) {
            JSONArray a = new JSONArray();
            for (Object o : (List<?>) v) a.put(treeValue(o));
            return a;
        }
        return v == null ? JSONObject.NULL : v;
    }

    void resetAll() {
        Sessions.resetPendingState(); // no pending daily resurrection
        blobs().clearAll();
        prefs.edit().clear().apply();
        modesRaw = colorsRaw = animsRaw = visRaw = null;
        colorsCache = animsCache = visCache = null;
        modes = defaults(); saveModes(); loadModes();
    }
}
