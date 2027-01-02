package com.modern.overlayinfo.newui;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Broadcast Feed (v1.10.0, overlay-style v1.10.1): rotating
 *  plain-text centre status-bar item, like the other labels.
 *  World/Malaysia holidays, CURRENT conditions (never forecast),
 *  keyword news (Google News RSS, no key), next calendar event.
 *  Master OFF = no fetch, no rotate, no location/calendar work.
 *  All network sources are keyless: Open-Meteo current + air
 *  quality, Google Malaysia holiday calendar, Google News RSS. */
final class Broadcast {
    private Broadcast() {}

    static final String MASTER_KEY = "broadcast_on";
    // Hoisted patterns (Phase 3).
    private static final Pattern P_NAGER_OBJ =
            Pattern.compile("\\{[^}]*\\}");
    private static final Pattern P_COUNTIES = Pattern.compile(
            "\"counties\"\\s*:\\s*\\[([^\\]]*)\\]");
    private static final Pattern P_ICS_START = Pattern.compile(
            "DTSTART[^:\\r\\n]*:(\\d{4})(\\d{2})(\\d{2})");
    private static final Pattern P_ICS_SUMMARY = Pattern.compile(
            "SUMMARY[^:\\r\\n]*:([^\\r\\n]+)");
    private static final Pattern P_RSS_ITEM = Pattern.compile(
            "<item>(.*?)</item>", Pattern.DOTALL);
    private static final java.util.Map<String, Pattern> JSON_PATTERNS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Pattern> XML_PATTERNS =
            new java.util.concurrent.ConcurrentHashMap<>();
    static final int[] DURATIONS = {3, 5, 8, 10, 15};
    /** Transition animations (v1.10.1). Random picks a fresh
     *  concrete effect per item change; None = instant swap.
     *  Old v1.10.0 values (Fade/Slide up/Slide left/Flip/None)
     *  keep working unchanged. */
    static final String[] ANIMATIONS = {"Fade", "Slide up",
            "Slide down", "Slide left", "Slide right", "Rise",
            "Drop", "Flip", "Zoom", "Pop", "Pulse", "Elastic",
            "Swing", "Roll", "Stretch", "Blur", "Typewriter",
            "Wave", "Glow", "Shimmer", "Random", "None"};
    /** Concrete effects Random may pick (never Random/None). */
    static final String[] ANIMATION_POOL = {"Fade", "Slide up",
            "Slide down", "Slide left", "Slide right", "Rise",
            "Drop", "Flip", "Zoom", "Pop", "Pulse", "Elastic",
            "Swing", "Roll", "Stretch", "Blur", "Typewriter",
            "Wave", "Glow", "Shimmer"};
    static boolean isAnimation(String a) {
        if (a == null) return false;
        for (String v : ANIMATIONS) if (v.equals(a)) return true;
        return false;
    }
    /** Resolve a setting to the concrete effect to play now.
     *  Pure: caller supplies the random pick. */
    static String resolveAnimation(String setting, int pick) {
        if ("Random".equals(setting))
            return ANIMATION_POOL[Math.floorMod(pick,
                    ANIMATION_POOL.length)];
        return isAnimation(setting) ? setting : "Fade";
    }
    /** Owner numeric animation speed (ms, like label SPEED ms
     *  pill): 200..2000 step 50, default 700. */
    static final int ANIM_MS_MIN = 200, ANIM_MS_MAX = 2000;
    static int clampAnimMs(int ms) {
        return Math.max(ANIM_MS_MIN, Math.min(ANIM_MS_MAX, ms));
    }
    static int animationMs(Store s) {
        return clampAnimMs(s.getInt("bc_anim_ms", 700));
    }
    static int animationDurationMs(String concrete, int textLen,
                                   int customMs) {
        if ("None".equals(concrete)) return 0;
        if (customMs > 0) return clampAnimMs(customMs);
        if ("Typewriter".equals(concrete))
            return Math.max(350, Math.min(1000,
                    Math.max(0, textLen) * 26));
        if ("Wave".equals(concrete) || "Glow".equals(concrete)
                || "Shimmer".equals(concrete)) return 850;
        if ("Flip".equals(concrete) || "Elastic".equals(concrete)
                || "Swing".equals(concrete)
                || "Roll".equals(concrete)) return 750;
        return 650; // visible, smooth entrance (v1.10.4 audit)
    }
    static int animationDurationMs(String concrete, int textLen) {
        return animationDurationMs(concrete, textLen, 0);
    }
    /** Numeric fixed slot width/height (dp, stepper like
     *  labels). Wider = more headline visible before rolling;
     *  slot never grows per item. */
    static final int SLOT_W_MIN = 120, SLOT_W_MAX = 400;
    static final int SLOT_H_MIN = 16, SLOT_H_MAX = 48;
    static int clampSlotWidthDp(int v) {
        return Math.max(SLOT_W_MIN, Math.min(SLOT_W_MAX, v));
    }
    static int clampSlotHeightDp(int v) {
        return Math.max(SLOT_H_MIN, Math.min(SLOT_H_MAX, v));
    }
    static int slotWidthDp(Store s) {
        return clampSlotWidthDp(s.getInt("bc_slot_dp", 260));
    }
    static int slotHeightDp(Store s) {
        return clampSlotHeightDp(s.getInt("bc_slot_h_dp", 24));
    }
    /** Banner position offsets (dp steppers like labels):
     *  X shifts from the centre-group centre, Y from its top.
     *  0/0 = exactly the old centre position. */
    static final int POS_X_MIN = -200, POS_X_MAX = 200;
    static final int POS_Y_MIN = -24, POS_Y_MAX = 200;
    static int clampPosXDp(int v) {
        return Math.max(POS_X_MIN, Math.min(POS_X_MAX, v));
    }
    static int clampPosYDp(int v) {
        return Math.max(POS_Y_MIN, Math.min(POS_Y_MAX, v));
    }
    static int posXDp(Store s) {
        return clampPosXDp(s.getInt("bc_pos_x_dp", 0));
    }
    static int posYDp(Store s) {
        return clampPosYDp(s.getInt("bc_pos_y_dp", 0));
    }
    /** Offline dish icon size (dp stepper, owner v1.10.14:
     *  icon only, no text, size adjustable). */
    static final int OFFLINE_ICON_MIN = 12, OFFLINE_ICON_MAX = 64;
    static int clampOfflineIconDp(int v) {
        return Math.max(OFFLINE_ICON_MIN,
                Math.min(OFFLINE_ICON_MAX, v));
    }
    static int offlineIconDp(Store s) {
        return clampOfflineIconDp(s.getInt("bc_offline_icon_dp", 24));
    }
    /** How long an item stays: news headlines get rolling time
     *  proportional to length so the full text can be read. */
    static long displayMs(String kind, int textLen, int durationSec) {
        long base = durationSec * 1000L;
        // v1.10.4: EVERY long item rolls in full (combined
        // conditions too), so every kind gets rolling time.
        if (textLen <= 28) return base;
        return Math.max(base, Math.min(30000L, textLen * 170L));
    }
    /** News headline roll completion time (v1.1.18): entrance
     *  + ~1s start hold + travel at ~30dp/s (1dp/33ms fg,
     *  2dp/66ms bg -- same speed) + ~1s end hold. Rotation
     *  waits for this instead of cutting the headline at the
     *  default display duration. 0 when not rolling. Pure. */
    static long newsRollMs(int rollMaxPx, float density,
                           int entranceMs) {
        if (rollMaxPx <= 0 || density <= 0f) return 0;
        long travelDp = (long) Math.ceil(rollMaxPx / density);
        return Math.max(0, entranceMs) + 1000L
                + travelDp * 33L + 1000L;
    }
    // Banner text style (v1.1.18): own colour/shadow/outline.
    // Unset keys fall back to the current mode style / existing
    // broadcast label colour, so upgrading changes nothing
    // until the owner picks a value on the Broadcast page.
    static int textColor(Store s, int fallback) {
        return s.prefs.contains("bc_text_color")
                ? s.getInt("bc_text_color", fallback) | 0xFF000000
                : fallback;
    }
    static boolean shadowOn(Store s, Store.Mode m) {
        return s.prefs.contains("bc_shadow_on")
                ? s.getBool("bc_shadow_on", true)
                : m == null || m.shadowOn;
    }
    static int shadowStrength(Store s, Store.Mode m) {
        return TextFx.clampStrength(s.prefs.contains(
                "bc_shadow_strength")
                ? s.getInt("bc_shadow_strength", 70)
                : m == null ? 70 : m.shadowStrength);
    }
    static boolean outlineOn(Store s, Store.Mode m) {
        return s.prefs.contains("bc_outline_on")
                ? s.getBool("bc_outline_on", true)
                : m == null || m.outlineOn;
    }
    static int outlineStrength(Store s, Store.Mode m) {
        return TextFx.clampStrength(s.prefs.contains(
                "bc_outline_strength")
                ? s.getInt("bc_outline_strength", 70)
                : m == null ? 70 : m.outlineStrength);
    }
    /** Pure: does this text need rolling inside the slot? */
    static boolean needsRolling(float textPx, int slotPx) {
        return slotPx > 0 && textPx > slotPx - 4;
    }
    /** Fixed centre slot width: never depends on the current
     *  item text, so item changes cannot move the slot or any
     *  neighbouring label window. Capped to 72% of the screen. */
    static int slotWidthPx(int screenW, int preferredPx) {
        if (screenW <= 0) return Math.max(0, preferredPx);
        int cap = Math.max(1, Math.round(screenW * 0.72f));
        return Math.max(1, Math.min(screenW,
                Math.min(cap, Math.max(1, preferredPx))));
    }

    static final class Item {
        final String kind, text, link;
        final long pubMs; // news publish time, 0 = not news
        final String source; // news publisher, "" otherwise
        final String description; // RSS snippet, "" otherwise;
        // transient only: never written to the news cache
        Item(String kind, String text, String link) {
            this(kind, text, link, 0);
        }
        Item(String kind, String text, String link, long pubMs) {
            this(kind, text, link, pubMs, "");
        }
        Item(String kind, String text, String link, long pubMs,
             String source) {
            this(kind, text, link, pubMs, source, "");
        }
        Item(String kind, String text, String link, long pubMs,
             String source, String description) {
            this.kind = kind; this.text = text;
            this.link = link == null ? "" : link;
            this.pubMs = pubMs;
            this.source = source == null ? "" : source;
            this.description = description == null ? ""
                    : description;
        }
        @Override public boolean equals(Object o) {
            return o instanceof Item && text.equals(((Item) o).text);
        }
        @Override public int hashCode() { return text.hashCode(); }
    }

    // ---------- settings ----------
    static boolean masterOn(Store s) { return s.getBool(MASTER_KEY, true); }
    static void setMasterOn(Context ctx, Store s, boolean on) {
        // Synchronous commit: QS tile / Settings / service must all
        // read the same value immediately (v1.9.2/1.9.3 lesson).
        s.prefs.edit().putBoolean(MASTER_KEY, on).commit();
        BroadcastTileService.requestUpdate(ctx);
        OverlayService.broadcastChanged();
    }
    // v1.10.2 root cause: cache strings were stored under the
    // SAME keys as the content toggles (bc_conditions/bc_news/
    // bc_calendar). First fetch overwrote the boolean with text,
    // coerceBool(text)=false, so conditions/news/calendar turned
    // themselves OFF and Settings showed them off. Caches now use
    // *_cache keys; migrateKeys moves any legacy string cache and
    // restores the toggle it had overwritten (fetch only ran
    // while that toggle was ON, so ON is the honest restore).
    static final String CONDITIONS_CACHE = "bc_conditions_cache";
    static final String NEWS_CACHE = "bc_news_cache";
    static final String CALENDAR_CACHE = "bc_calendar_cache";
    private static volatile boolean keysMigrated = false;
    /** Versioned Broadcast data migration (v1.10.6). Old data
     *  from an earlier app version must never break the banner:
     *  every step is tolerant, idempotent and self-healing, and
     *  a failure in one step never blocks the rest or the app.
     *  v1: legacy cache strings overwriting toggles (v1.10.2).
     *  v2: structured conditions cache (read-side tolerant).
     *  v3: no leading emoji in caches, wrong-typed values
     *      rewritten coerced/clamped, corrupt cache lines
     *      dropped, future timestamps reset (a future
     *      bc_news_at would block the daily refresh for days:
     *      "news not refreshing, only one showing"). */
    static final int DATA_VERSION = 3;
    static void migrateKeys(Store s) { migrateKeys(s, false); }
    static synchronized void migrateKeys(Store s, boolean force) {
        if (keysMigrated && !force) return;
        keysMigrated = true;
        DebugCounters.bcMigrateRuns.incrementAndGet();
        try { migrateData(s); }
        catch (Throwable t) { DebugLog.error("broadcast migrate", t); }
    }
    private static void migrateData(Store s) {
        long now = System.currentTimeMillis();
        java.util.Map<String, ?> all = s.prefs.getAll();
        // Batch every edit into ONE editor, applied once at the
        // end if anything changed (Phase 1 fix). Pending values
        // are tracked so later reads see migrated values.
        android.content.SharedPreferences.Editor ed = s.prefs.edit();
        java.util.Map<String, Object> pending =
                new java.util.HashMap<>();
        boolean[] changed = {false};
        // v1: toggle keys holding legacy cache text / wrong type.
        String[][] pairs = {{"bc_conditions", CONDITIONS_CACHE},
                {"bc_news", NEWS_CACHE},
                {"bc_calendar", CALENDAR_CACHE}};
        for (String[] pair : pairs) {
            Object raw = all.get(pair[0]);
            if (raw instanceof String) {
                migPut(ed, pending, changed, pair[1], (String) raw);
                migPut(ed, pending, changed, pair[0], Boolean.TRUE);
                DebugLog.log("BROADCAST", "migrated legacy cache "
                        + pair[0] + " -> " + pair[1]
                        + ", toggle restored ON");
            } else if (raw != null && !(raw instanceof Boolean)) {
                migPut(ed, pending, changed, pair[0],
                        Store.coerceBool(raw, true));
            }
        }
        // Cache keys must hold strings; anything else is dropped
        // (next fetch refills), never coerced into banner text.
        for (String k : new String[]{CONDITIONS_CACHE, NEWS_CACHE,
                CALENDAR_CACHE, "bc_holiday_cache", "bc_keywords",
                "bc_countdays", "bc_animation", "bc_country",
                "bc_subdivision", "bc_lat", "bc_lon", "bc_loc_name"}) {
            Object raw = pending.containsKey(k)
                    ? pending.get(k) : all.get(k);
            if (raw != null && !(raw instanceof String)) {
                ed.remove(k); pending.put(k, null);
                changed[0] = true;
            }
        }
        // Wrong-typed numerics rewritten coerced + clamped, so a
        // legacy/imported value can never crash or wedge a row.
        rewriteInt(ed, pending, changed, all,
                "bc_news_per_keyword", newsPerKeyword(s));
        rewriteInt(ed, pending, changed, all,
                "bc_slot_dp", slotWidthDp(s));
        rewriteInt(ed, pending, changed, all,
                "bc_slot_h_dp", slotHeightDp(s));
        rewriteInt(ed, pending, changed, all,
                "bc_anim_ms", animationMs(s));
        rewriteInt(ed, pending, changed, all,
                "bc_pos_x_dp", posXDp(s));
        rewriteInt(ed, pending, changed, all,
                "bc_pos_y_dp", posYDp(s));
        rewriteInt(ed, pending, changed, all,
                "bc_offline_icon_dp", offlineIconDp(s));
        rewriteInt(ed, pending, changed, all,
                "bc_duration", durationSec(s));
        for (String k : new String[]{"conditions", "calendar"})
            rewriteInt(ed, pending, changed, all,
                    "bc_refresh_" + k, refreshMin(s, k));
        // Invalid enum strings fall back honestly.
        if (all.containsKey("bc_animation")
                && !animation(s).equals(s.getStr("bc_animation", "")))
            migPut(ed, pending, changed, "bc_animation", animation(s));
        if (all.containsKey("bc_country")
                && !countryCode(s).equals(s.getStr("bc_country", "")))
            migPut(ed, pending, changed, "bc_country", countryCode(s));
        // Future/negative fetch timestamps reset: due() would
        // otherwise wait until the future date passes.
        for (String k : new String[]{"bc_news_at",
                "bc_conditions_at", "bc_cal_at", "bc_loc_at"}) {
            long v = s.getLong(k, 0);
            if (isBadTimestamp(v, now)) {
                migPut(ed, pending, changed, k, 0L);
                DebugLog.log("BROADCAST", "reset bad timestamp " + k);
            }
        }
        // Cache self-heal: strip leading emoji, drop corrupt
        // lines, dedupe. Rewrite only when something changed.
        String news = migStr(pending, all, NEWS_CACHE);
        String cleanNews = sanitizeNewsCache(news);
        if (!cleanNews.equals(news))
            migPut(ed, pending, changed, NEWS_CACHE, cleanNews);
        String cal = migStr(pending, all, CALENDAR_CACHE);
        if (!stripLeadingEmoji(cal).equals(cal))
            migPut(ed, pending, changed, CALENDAR_CACHE,
                    stripLeadingEmoji(cal));
        String cond = migStr(pending, all, CONDITIONS_CACHE);
        String cleanCond = sanitizeConditionsCache(cond);
        if (!cleanCond.equals(cond))
            migPut(ed, pending, changed, CONDITIONS_CACHE, cleanCond);
        String kws = migStr(pending, all, "bc_keywords");
        StringBuilder kb = new StringBuilder();
        for (String k : keywords(s)) {
            if (kb.length() > 0) kb.append('\n');
            kb.append(k);
        }
        if (!kb.toString().equals(kws))
            migPut(ed, pending, changed, "bc_keywords", kb.toString());
        String cds = migStr(pending, all, "bc_countdays");
        String cleanCds = sanitizeCountDays(cds);
        if (!cleanCds.equals(cds))
            migPut(ed, pending, changed, "bc_countdays", cleanCds);
        if (s.getInt("bc_data_version", 0) != DATA_VERSION) {
            migPut(ed, pending, changed, "bc_data_version",
                    DATA_VERSION);
            DebugLog.log("BROADCAST", "data migrated to v"
                    + DATA_VERSION);
        }
        if (changed[0]) ed.apply();
    }
    private static void migPut(
            android.content.SharedPreferences.Editor ed,
            java.util.Map<String, Object> pending, boolean[] changed,
            String key, Object value) {
        pending.put(key, value);
        changed[0] = true;
        if (value instanceof String) ed.putString(key, (String) value);
        else if (value instanceof Boolean)
            ed.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer)
            ed.putInt(key, (Integer) value);
        else if (value instanceof Long) ed.putLong(key, (Long) value);
    }
    private static String migStr(
            java.util.Map<String, Object> pending,
            java.util.Map<String, ?> all, String key) {
        Object v = pending.containsKey(key) ? pending.get(key)
                : all.get(key);
        return v instanceof String ? (String) v : "";
    }
    private static void rewriteInt(
            android.content.SharedPreferences.Editor ed,
            java.util.Map<String, Object> pending, boolean[] changed,
            java.util.Map<String, ?> all, String key, int value) {
        Object raw = all.get(key);
        if (raw != null && !(raw instanceof Integer))
            migPut(ed, pending, changed, key, value);
        else if (raw instanceof Integer && (Integer) raw != value)
            migPut(ed, pending, changed, key, value);
    }
    static boolean isBadTimestamp(long v, long nowMs) {
        return v < 0 || v > nowMs + 5 * 60000L;
    }
    /** News cache -> clean cache: emoji stripped, empty/corrupt
     *  lines dropped, duplicates removed, normalized fields. */
    static String sanitizeNewsCache(String cached) {
        StringBuilder out = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Item it : parseNewsCache(cached)) {
            if (it.text.isEmpty() || !seen.add(it.text)) continue;
            if (out.length() > 0) out.append('\n');
            out.append(it.text.replace("|", " ")).append('|')
                    .append(it.link).append('|').append(it.pubMs)
                    .append('|').append(it.source.replace("|", " "));
        }
        return out.toString();
    }
    static String sanitizeConditionsCache(String cached) {
        if (cached == null) return "";
        StringBuilder out = new StringBuilder();
        for (String line : cached.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            if (eq > 0 && isConditionKind(line.substring(0, eq)))
                line = line.substring(0, eq + 1)
                        + stripLeadingEmoji(line.substring(eq + 1));
            else line = stripLeadingEmoji(line);
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.toString();
    }
    static String sanitizeCountDays(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        for (String line : raw.split("\n")) {
            int bar = line.lastIndexOf('|');
            if (bar <= 0) continue;
            String[] dp = line.substring(bar + 1).split("-");
            if (dp.length != 3) continue;
            try {
                int y = Integer.parseInt(dp[0].trim());
                int mo = Integer.parseInt(dp[1].trim());
                int d = Integer.parseInt(dp[2].trim());
                if (mo < 1 || mo > 12 || d < 1 || d > 31) continue;
                if (out.length() > 0) out.append('\n');
                out.append(line.substring(0, bar).trim())
                        .append('|').append(y).append('-')
                        .append(mo).append('-').append(d);
            } catch (Exception ignored) {}
        }
        return out.toString();
    }
    static boolean contentOn(Store s, String kind) {
        migrateKeys(s);
        boolean def = !"news".equals(kind); // image: News off default
        return s.getBool("bc_" + kind, def);
    }
    /** Sanitized one-line state for debug log: no coordinates,
     *  no keywords, no calendar titles. */
    static String stateSummary(Context ctx, Store s, Store.Mode m,
                               boolean lyricVisible) {
        return "master=" + masterOn(s)
                + " mode=" + (m == null ? "none" : m.id)
                + " modeOn=" + (m != null && modeOn(s, m))
                + " lyric=" + lyricVisible
                + " prioritizeLyric=" + prioritizeLyric(s)
                + " world=" + contentOn(s, "world")
                + " local=" + contentOn(s, "malaysia")
                + " country=" + countryCode(s)
                + " countday=" + contentOn(s, "countday")
                + " countdays=" + countDays(s).size()
                + " conditions=" + contentOn(s, "conditions")
                + " news=" + contentOn(s, "news")
                + " calendar=" + contentOn(s, "calendar")
                + " word=" + contentOn(s, "word")
                + " keywords=" + keywords(s).size()
                + " newsOffline=" + newsOffline(s)
                + " geminiKey=" + !geminiKey(s).isEmpty()
                + " hasLocation=" + hasLocation(s)
                + " locPerm=" + hasLocationPermission(ctx)
                + " calPerm=" + hasCalendarPermission(ctx);
    }
    static boolean conditionOn(Store s, String kind) {
        return s.getBool("bc_cond_" + kind, true);
    }
    /** Weather provider selection (v1.10.24). Keys live only in
     *  prefs (whole prefs file excluded from backup), are absent
     *  from SettingsSchema so they never export/import, and are
     *  never logged -- only the provider name is. */
    static String weatherProvider(Store s) {
        return WeatherProviders.normalize(
                s.getStr("bc_weather_provider", WeatherProviders.AUTO));
    }
    static String weatherApiKey(Store s) {
        return s.getStr("bc_weatherapi_key", "").trim();
    }
    static String owmKey(Store s) {
        return s.getStr("bc_owm_key", "").trim();
    }
    /** Owner's own Gemini key (free AI Studio tier), entered
     *  in-app only, masked in UI, never logged. Export is
     *  allowed by owner decision 2027-01-01 (SettingsSchema). */
    static String geminiKey(Store s) {
        return s.getStr("bc_gemini_key", "").trim();
    }
    /** Last news fetch failed / could not run (offline). */
    static boolean newsOffline(Store s) {
        return s.getBool("bc_news_offline", false);
    }
    /** News cache is shown for one day from its fetch. Pure. */
    static boolean newsCacheFresh(long fetchedAt, long nowMs) {
        return fetchedAt > 0 && nowMs - fetchedAt < 86400000L
                && nowMs >= fetchedAt;
    }
    static int durationSec(Store s) {
        int d = s.getInt("bc_duration", 8);
        for (int v : DURATIONS) if (v == d) return d;
        return 8;
    }
    static String animation(Store s) {
        String a = s.getStr("bc_animation", "Fade");
        for (String v : ANIMATIONS) if (v.equals(a)) return a;
        return "Fade";
    }
    static int refreshMin(Store s, String kind) {
        // News: once a day only (owner rule v1.10.3), not selectable.
        if ("news".equals(kind)) return 1440;
        int def = "conditions".equals(kind) ? 15
                : "calendar".equals(kind) ? 30 : 1440;
        int v = s.getInt("bc_refresh_" + kind, def);
        return Math.max(1, Math.min(10080, v));
    }
    static boolean modeOn(Store s, Store.Mode m) {
        boolean def = !"landscape".equals(m.type)
                && !"gaming".equals(m.type);
        return s.getBool("bc_mode_" + m.id, def);
    }
    static boolean prioritizeLyric(Store s) {
        return s.getBool("bc_prioritize_lyric", true);
    }
    /** Pure banner gate. lyricActive is OverlayService's
     *  lyricActive(): true from playback/fetch start, BEFORE
     *  the first lyric line -- never masterOn alone. */
    static boolean shouldShowState(boolean master, boolean modeOn,
            boolean lyricActive, boolean prioritizeLyric) {
        return master && modeOn
                && !(lyricActive && prioritizeLyric);
    }
    static boolean shouldShow(Store s, Store.Mode m, boolean lyricActive) {
        // Prioritize lyric ON + lyric active (playing/fetching/
        // showing) = banner service fully off (no fetch, no
        // rotate; updateBroadcast never reaches refreshDue).
        // OFF = banner may share centre.
        return m != null && shouldShowState(masterOn(s),
                modeOn(s, m), lyricActive, prioritizeLyric(s));
    }
    static final int[] NEWS_PER_KEYWORD = {1, 2, 3, 5, 8, 10};
    static int newsPerKeyword(Store s) {
        int v = s.getInt("bc_news_per_keyword", 3);
        for (int n : NEWS_PER_KEYWORD) if (n == v) return v;
        return 3;
    }
    /** Bulk keyword input: comma/semicolon/newline separated,
     *  trimmed, deduped case-insensitively. Pure. */
    static List<String> parseKeywordsInput(String input) {
        List<String> out = new ArrayList<>();
        if (input == null) return out;
        for (String k : input.split("[,;\n]")) {
            k = k.trim();
            if (k.isEmpty()) continue;
            boolean dup = false;
            for (String e : out) if (e.equalsIgnoreCase(k)) dup = true;
            if (!dup) out.add(k);
        }
        return out;
    }
    static List<String> keywords(Store s) {
        List<String> out = new ArrayList<>();
        for (String k : s.getStr("bc_keywords", "").split("\n")) {
            k = k.trim();
            if (!k.isEmpty() && !out.contains(k)) out.add(k);
        }
        return out;
    }
    static void setKeywords(Store s, List<String> ks) {
        StringBuilder b = new StringBuilder();
        for (String k : ks) {
            k = k.trim();
            if (k.isEmpty()) continue;
            if (b.length() > 0) b.append('\n');
            b.append(k);
        }
        s.putStr("bc_keywords", b.toString());
        s.putLong("bc_news_at", 0); // refetch with new keywords
    }


    // ---------- local holidays: country + subdivision ----------
    /** {ISO code, name, Google holiday-calendar slug or ""}.
     *  Data source order: Nager.Date full-year (subdivisions),
     *  Google public holiday ICS, built-in fixed dates (MY). */
    static final String[][] COUNTRIES = {
            {"MY", "Malaysia", "malaysia"}, {"MM", "Myanmar", "burma"},
            {"SG", "Singapore", "singapore"}, {"ID", "Indonesia", "indonesia"},
            {"TH", "Thailand", "thailand"}, {"VN", "Vietnam", "vietnam"},
            {"PH", "Philippines", "philippines"}, {"BN", "Brunei", ""},
            {"KH", "Cambodia", "cambodia"}, {"LA", "Laos", ""},
            {"IN", "India", "indian"}, {"BD", "Bangladesh", ""},
            {"PK", "Pakistan", "pakistan"}, {"LK", "Sri Lanka", ""},
            {"NP", "Nepal", ""}, {"CN", "China", "china"},
            {"HK", "Hong Kong", "hong_kong"}, {"TW", "Taiwan", "taiwan"},
            {"JP", "Japan", "japanese"}, {"KR", "South Korea", "south_korea"},
            {"AU", "Australia", "australian"}, {"NZ", "New Zealand", "new_zealand"},
            {"GB", "United Kingdom", "uk"}, {"IE", "Ireland", "irish"},
            {"US", "United States", "usa"}, {"CA", "Canada", "canadian"},
            {"MX", "Mexico", "mexican"}, {"BR", "Brazil", "brazilian"},
            {"DE", "Germany", "german"}, {"FR", "France", "french"},
            {"ES", "Spain", "spain"}, {"IT", "Italy", "italian"},
            {"NL", "Netherlands", "dutch"}, {"CH", "Switzerland", "swiss"},
            {"AT", "Austria", "austrian"}, {"SE", "Sweden", "swedish"},
            {"NO", "Norway", "norwegian"}, {"DK", "Denmark", "danish"},
            {"FI", "Finland", "finnish"}, {"PL", "Poland", "polish"},
            {"AE", "UAE", ""}, {"SA", "Saudi Arabia", ""},
            {"QA", "Qatar", ""}, {"TR", "Türkiye", "turkish"},
            {"ZA", "South Africa", "south_africa"}, {"NG", "Nigeria", ""},
            {"KE", "Kenya", ""}, {"EG", "Egypt", ""}};
    /** Built-in subdivisions for federal/state countries:
     *  code -> {subdivision code, name} pairs. Codes match the
     *  holiday data (ISO 3166-2 style) where the source has them. */
    static final java.util.Map<String, String[][]> SUBDIVISIONS =
            new java.util.HashMap<>();
    static {
        SUBDIVISIONS.put("MY", new String[][]{
                {"MY-01", "Johor"}, {"MY-02", "Kedah"},
                {"MY-03", "Kelantan"}, {"MY-04", "Melaka"},
                {"MY-05", "Negeri Sembilan"}, {"MY-06", "Pahang"},
                {"MY-07", "Penang"}, {"MY-08", "Perak"},
                {"MY-09", "Perlis"}, {"MY-10", "Selangor"},
                {"MY-11", "Terengganu"}, {"MY-12", "Sabah"},
                {"MY-13", "Sarawak"}, {"MY-14", "Kuala Lumpur"},
                {"MY-15", "Labuan"}, {"MY-16", "Putrajaya"}});
        SUBDIVISIONS.put("US", new String[][]{
                {"US-AL", "Alabama"}, {"US-AK", "Alaska"}, {"US-AZ", "Arizona"},
                {"US-AR", "Arkansas"}, {"US-CA", "California"},
                {"US-CO", "Colorado"}, {"US-CT", "Connecticut"},
                {"US-DE", "Delaware"}, {"US-FL", "Florida"},
                {"US-GA", "Georgia"}, {"US-HI", "Hawaii"}, {"US-ID", "Idaho"},
                {"US-IL", "Illinois"}, {"US-IN", "Indiana"}, {"US-IA", "Iowa"},
                {"US-KS", "Kansas"}, {"US-KY", "Kentucky"},
                {"US-LA", "Louisiana"}, {"US-ME", "Maine"},
                {"US-MD", "Maryland"}, {"US-MA", "Massachusetts"},
                {"US-MI", "Michigan"}, {"US-MN", "Minnesota"},
                {"US-MS", "Mississippi"}, {"US-MO", "Missouri"},
                {"US-MT", "Montana"}, {"US-NE", "Nebraska"},
                {"US-NV", "Nevada"}, {"US-NH", "New Hampshire"},
                {"US-NJ", "New Jersey"}, {"US-NM", "New Mexico"},
                {"US-NY", "New York"}, {"US-NC", "North Carolina"},
                {"US-ND", "North Dakota"}, {"US-OH", "Ohio"},
                {"US-OK", "Oklahoma"}, {"US-OR", "Oregon"},
                {"US-PA", "Pennsylvania"}, {"US-RI", "Rhode Island"},
                {"US-SC", "South Carolina"}, {"US-SD", "South Dakota"},
                {"US-TN", "Tennessee"}, {"US-TX", "Texas"}, {"US-UT", "Utah"},
                {"US-VT", "Vermont"}, {"US-VA", "Virginia"},
                {"US-WA", "Washington"}, {"US-WV", "West Virginia"},
                {"US-WI", "Wisconsin"}, {"US-WY", "Wyoming"},
                {"US-DC", "District of Columbia"}});
        SUBDIVISIONS.put("AU", new String[][]{
                {"AU-NSW", "New South Wales"}, {"AU-VIC", "Victoria"},
                {"AU-QLD", "Queensland"}, {"AU-SA", "South Australia"},
                {"AU-WA", "Western Australia"}, {"AU-TAS", "Tasmania"},
                {"AU-NT", "Northern Territory"},
                {"AU-ACT", "Australian Capital Territory"}});
        SUBDIVISIONS.put("CA", new String[][]{
                {"CA-AB", "Alberta"}, {"CA-BC", "British Columbia"},
                {"CA-MB", "Manitoba"}, {"CA-NB", "New Brunswick"},
                {"CA-NL", "Newfoundland and Labrador"},
                {"CA-NS", "Nova Scotia"}, {"CA-ON", "Ontario"},
                {"CA-PE", "Prince Edward Island"}, {"CA-QC", "Quebec"},
                {"CA-SK", "Saskatchewan"}, {"CA-NT", "Northwest Territories"},
                {"CA-NU", "Nunavut"}, {"CA-YT", "Yukon"}});
        SUBDIVISIONS.put("DE", new String[][]{
                {"DE-BW", "Baden-Württemberg"}, {"DE-BY", "Bavaria"},
                {"DE-BE", "Berlin"}, {"DE-BB", "Brandenburg"},
                {"DE-HB", "Bremen"}, {"DE-HH", "Hamburg"},
                {"DE-HE", "Hesse"}, {"DE-MV", "Mecklenburg-Vorpommern"},
                {"DE-NI", "Lower Saxony"}, {"DE-NW", "North Rhine-Westphalia"},
                {"DE-RP", "Rhineland-Palatinate"}, {"DE-SL", "Saarland"},
                {"DE-SN", "Saxony"}, {"DE-ST", "Saxony-Anhalt"},
                {"DE-SH", "Schleswig-Holstein"}, {"DE-TH", "Thuringia"}});
        SUBDIVISIONS.put("IN", new String[][]{
                {"IN-AP", "Andhra Pradesh"}, {"IN-AR", "Arunachal Pradesh"},
                {"IN-AS", "Assam"}, {"IN-BR", "Bihar"},
                {"IN-CT", "Chhattisgarh"}, {"IN-GA", "Goa"},
                {"IN-GJ", "Gujarat"}, {"IN-HR", "Haryana"},
                {"IN-HP", "Himachal Pradesh"}, {"IN-JH", "Jharkhand"},
                {"IN-KA", "Karnataka"}, {"IN-KL", "Kerala"},
                {"IN-MP", "Madhya Pradesh"}, {"IN-MH", "Maharashtra"},
                {"IN-MN", "Manipur"}, {"IN-ML", "Meghalaya"},
                {"IN-MZ", "Mizoram"}, {"IN-NL", "Nagaland"},
                {"IN-OR", "Odisha"}, {"IN-PB", "Punjab"},
                {"IN-RJ", "Rajasthan"}, {"IN-SK", "Sikkim"},
                {"IN-TN", "Tamil Nadu"}, {"IN-TG", "Telangana"},
                {"IN-TR", "Tripura"}, {"IN-UP", "Uttar Pradesh"},
                {"IN-UT", "Uttarakhand"}, {"IN-WB", "West Bengal"},
                {"IN-DL", "Delhi"}});
        SUBDIVISIONS.put("BR", new String[][]{
                {"BR-AC", "Acre"}, {"BR-AL", "Alagoas"}, {"BR-AP", "Amapá"},
                {"BR-AM", "Amazonas"}, {"BR-BA", "Bahia"}, {"BR-CE", "Ceará"},
                {"BR-DF", "Distrito Federal"}, {"BR-ES", "Espírito Santo"},
                {"BR-GO", "Goiás"}, {"BR-MA", "Maranhão"},
                {"BR-MT", "Mato Grosso"}, {"BR-MS", "Mato Grosso do Sul"},
                {"BR-MG", "Minas Gerais"}, {"BR-PA", "Pará"},
                {"BR-PB", "Paraíba"}, {"BR-PR", "Paraná"},
                {"BR-PE", "Pernambuco"}, {"BR-PI", "Piauí"},
                {"BR-RJ", "Rio de Janeiro"}, {"BR-RN", "Rio Grande do Norte"},
                {"BR-RS", "Rio Grande do Sul"}, {"BR-RO", "Rondônia"},
                {"BR-RR", "Roraima"}, {"BR-SC", "Santa Catarina"},
                {"BR-SP", "São Paulo"}, {"BR-SE", "Sergipe"},
                {"BR-TO", "Tocantins"}});
        SUBDIVISIONS.put("GB", new String[][]{
                {"GB-ENG", "England"}, {"GB-SCT", "Scotland"},
                {"GB-WLS", "Wales"}, {"GB-NIR", "Northern Ireland"}});
        SUBDIVISIONS.put("ES", new String[][]{
                {"ES-AN", "Andalusia"}, {"ES-AR", "Aragon"},
                {"ES-AS", "Asturias"}, {"ES-IB", "Balearic Islands"},
                {"ES-CN", "Canary Islands"}, {"ES-CB", "Cantabria"},
                {"ES-CM", "Castilla-La Mancha"}, {"ES-CL", "Castilla y León"},
                {"ES-CT", "Catalonia"}, {"ES-EX", "Extremadura"},
                {"ES-GA", "Galicia"}, {"ES-RI", "La Rioja"},
                {"ES-MD", "Madrid"}, {"ES-MC", "Murcia"},
                {"ES-NC", "Navarre"}, {"ES-PV", "Basque Country"},
                {"ES-VC", "Valencian Community"}});
        SUBDIVISIONS.put("CH", new String[][]{
                {"CH-ZH", "Zurich"}, {"CH-BE", "Bern"}, {"CH-LU", "Lucerne"},
                {"CH-UR", "Uri"}, {"CH-SZ", "Schwyz"},
                {"CH-OW", "Obwalden"}, {"CH-NW", "Nidwalden"},
                {"CH-GL", "Glarus"}, {"CH-ZG", "Zug"}, {"CH-FR", "Fribourg"},
                {"CH-SO", "Solothurn"}, {"CH-BS", "Basel-Stadt"},
                {"CH-BL", "Basel-Landschaft"}, {"CH-SH", "Schaffhausen"},
                {"CH-AR", "Appenzell Ausserrhoden"},
                {"CH-AI", "Appenzell Innerrhoden"}, {"CH-SG", "St. Gallen"},
                {"CH-GR", "Graubünden"}, {"CH-AG", "Aargau"},
                {"CH-TG", "Thurgau"}, {"CH-TI", "Ticino"}, {"CH-VD", "Vaud"},
                {"CH-VS", "Valais"}, {"CH-NE", "Neuchâtel"},
                {"CH-GE", "Geneva"}, {"CH-JU", "Jura"}});
        SUBDIVISIONS.put("AT", new String[][]{
                {"AT-1", "Burgenland"}, {"AT-2", "Carinthia"},
                {"AT-3", "Lower Austria"}, {"AT-4", "Upper Austria"},
                {"AT-5", "Salzburg"}, {"AT-6", "Styria"}, {"AT-7", "Tyrol"},
                {"AT-8", "Vorarlberg"}, {"AT-9", "Vienna"}});
        SUBDIVISIONS.put("MX", new String[][]{
                {"MX-AGU", "Aguascalientes"}, {"MX-BCN", "Baja California"},
                {"MX-BCS", "Baja California Sur"}, {"MX-CAM", "Campeche"},
                {"MX-CHP", "Chiapas"}, {"MX-CHH", "Chihuahua"},
                {"MX-CMX", "Mexico City"}, {"MX-COA", "Coahuila"},
                {"MX-COL", "Colima"}, {"MX-DUR", "Durango"},
                {"MX-GUA", "Guanajuato"}, {"MX-GRO", "Guerrero"},
                {"MX-HID", "Hidalgo"}, {"MX-JAL", "Jalisco"},
                {"MX-MEX", "State of Mexico"}, {"MX-MIC", "Michoacán"},
                {"MX-MOR", "Morelos"}, {"MX-NAY", "Nayarit"},
                {"MX-NLE", "Nuevo León"}, {"MX-OAX", "Oaxaca"},
                {"MX-PUE", "Puebla"}, {"MX-QUE", "Querétaro"},
                {"MX-ROO", "Quintana Roo"}, {"MX-SLP", "San Luis Potosí"},
                {"MX-SIN", "Sinaloa"}, {"MX-SON", "Sonora"},
                {"MX-TAB", "Tabasco"}, {"MX-TAM", "Tamaulipas"},
                {"MX-TLA", "Tlaxcala"}, {"MX-VER", "Veracruz"},
                {"MX-YUC", "Yucatán"}, {"MX-ZAC", "Zacatecas"}});
    }
    static String countryCode(Store s) {
        String c = s.getStr("bc_country", "MY");
        for (String[] row : COUNTRIES) if (row[0].equals(c)) return c;
        return "MY";
    }
    static String countryName(String code) {
        for (String[] row : COUNTRIES) if (row[0].equals(code)) return row[1];
        return code;
    }
    static String googleSlug(String code) {
        for (String[] row : COUNTRIES) if (row[0].equals(code)) return row[2];
        return "";
    }
    static String[][] subdivisionsOf(String code) {
        String[][] v = SUBDIVISIONS.get(code);
        return v == null ? new String[0][] : v;
    }
    static String subdivisionCode(Store s) {
        return s.getStr("bc_subdivision", "");
    }
    static String subdivisionName(Store s) {
        String code = subdivisionCode(s);
        for (String[] row : subdivisionsOf(countryCode(s)))
            if (row[0].equals(code)) return row[1];
        return "";
    }

    // ---------- custom count days ----------
    static final class CountDay {
        final String name; final int y, mo, d;
        CountDay(String name, int y, int mo, int d) {
            this.name = name; this.y = y; this.mo = mo; this.d = d;
        }
        String encode() {
            return name.replace("|", " ").replace("\n", " ")
                    + "|" + y + "-" + mo + "-" + d;
        }
    }
    static List<CountDay> countDays(Store s) {
        List<CountDay> out = new ArrayList<>();
        for (String line : s.getStr("bc_countdays", "").split("\n")) {
            int bar = line.lastIndexOf('|');
            if (bar <= 0) continue;
            String[] dp = line.substring(bar + 1).split("-");
            if (dp.length != 3) continue;
            try {
                out.add(new CountDay(line.substring(0, bar).trim(),
                        Integer.parseInt(dp[0]), Integer.parseInt(dp[1]),
                        Integer.parseInt(dp[2])));
            } catch (Exception ignored) {}
        }
        return out;
    }
    static void setCountDays(Store s, List<CountDay> list) {
        StringBuilder b = new StringBuilder();
        for (CountDay c : list) {
            if (c.name.trim().isEmpty()) continue;
            if (b.length() > 0) b.append('\n');
            b.append(c.encode());
        }
        s.putStr("bc_countdays", b.toString());
    }
    /** "Name · 12 days" / "Name · 1 day" / "Name · Today" /
     *  "Name · 3 days ago". Pure. */
    static String countDayText(CountDay c, long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        long days = daysUntil(now, c.y, c.mo, c.d);
        if (days == 0) return c.name + " \u00B7 Today";
        if (days == 1) return c.name + " \u00B7 1 day";
        if (days > 1) return c.name + " \u00B7 " + days + " days";
        if (days == -1) return c.name + " \u00B7 1 day ago";
        return c.name + " \u00B7 " + (-days) + " days ago";
    }

    // ---------- location ----------
    static boolean hasLocationPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }
    static boolean hasCalendarPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
    }
    static String locationName(Store s) {
        return s.getStr("bc_loc_name", "");
    }
    static boolean hasLocation(Store s) {
        // v1.10.9: coordinates are the truth. A reset/legacy
        // bc_loc_at must not hide weather when lat/lon exist
        // (log: rotation ran, no fetch, no weather item).
        double lat = parseDouble(s.getStr("bc_lat", ""));
        double lon = parseDouble(s.getStr("bc_lon", ""));
        return (!Double.isNaN(lat) && !Double.isNaN(lon)
                && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
                && (lat != 0 || lon != 0))
                || s.getLong("bc_loc_at", 0) > 0;
    }
    // Owner v1.10.14: offline shows ONLY the animated dish
    // icon, no text at all.
    static final String OFFLINE_TEXT = "";
    /** True only when Android reports no validated internet.
     *  Unknown (no permission/service) = assume online so a
     *  fetch is still attempted; failure then sets the flag. */
    static boolean isOffline(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return true;
            NetworkCapabilities cap = cm.getNetworkCapabilities(n);
            if (cap == null
                    || !cap.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    || !cap.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                return true;
            // v1.10.12: VPN tunnel can claim VALIDATED while the
            // underlying connection is off (airplane + VPN): then
            // every fetch just times out. Require a validated
            // non-VPN network underneath.
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                for (Network other : cm.getAllNetworks()) {
                    NetworkCapabilities oc =
                            cm.getNetworkCapabilities(other);
                    if (oc != null && !oc.hasTransport(
                                NetworkCapabilities.TRANSPORT_VPN)
                            && oc.hasCapability(NetworkCapabilities
                                    .NET_CAPABILITY_INTERNET)
                            && oc.hasCapability(NetworkCapabilities
                                    .NET_CAPABILITY_VALIDATED))
                        return false;
                }
                return true;
            }
            return false;
        } catch (Throwable t) { return false; }
    }
    static boolean weatherOffline(Store s) {
        return s.getBool("bc_wx_offline", false);
    }
    /** Pure: connection just returned -- refresh weather NOW
     *  instead of waiting out the interval, but only when a
     *  weather fetch actually failed offline (dish showing),
     *  banner + conditions are on (disabled = zero work), and
     *  repeats are throttled so capability-change storms or a
     *  still-failing provider cannot spin fetches. The first
     *  reconnect attempt (lastAttemptAt=0) is immediate. */
    static boolean reconnectWeatherDue(boolean weatherOffline,
            boolean masterOn, boolean conditionsOn,
            long lastAttemptAt, long now) {
        if (!weatherOffline || !masterOn || !conditionsOn)
            return false;
        return lastAttemptAt <= 0 || now - lastAttemptAt >= 60000L;
    }
    /** Pure: should conditions fetch now? Empty/unusable cache
     *  always fetches (the v1.10.8 wedge: recent bc_conditions_at
     *  + empty cache = never due, never shown), throttled only
     *  by a recent failure so offline does not spin. */
    static boolean conditionsFetchDue(boolean cacheUsable,
            long lastFetchAt, long lastFailAt, int refreshMin,
            long now, boolean force) {
        if (force) return true;
        if (!cacheUsable)
            return now - lastFailAt >= 60000L;
        return now - lastFetchAt >= refreshMin * 60000L;
    }
    /** Auto-update on app open (owner rule). Only when permission
     *  already granted; never prompts blindly. Callback on main. */
    private static volatile LocationListener activeLocListener;
    private static volatile LocationManager activeLocManager;
    /** Cancel a pending fresh-fix listener (Activity pause/
     *  destroy): no GPS work outlives the UI. */
    static void cancelLocationUpdate() {
        if (activeLocListener != null)
            DebugCounters.bcLocationCancelled.incrementAndGet();
        LocationListener l = activeLocListener;
        LocationManager lm = activeLocManager;
        activeLocListener = null; activeLocManager = null;
        if (l != null && lm != null) {
            try { lm.removeUpdates(l); } catch (Exception ignored) {}
        }
    }
    static void updateLocation(final Context ctx, final Store s,
                               final Runnable done) {
        // Disabled = zero work: no LocationManager/Geocoder at
        // all when Broadcast master or Conditions is OFF.
        DebugCounters.bcLocationCalls.incrementAndGet();
        if (!masterOn(s) || !contentOn(s, "conditions")) {
            DebugCounters.bcLocationSkippedOff.incrementAndGet();
            if (done != null) done.run();
            return;
        }
        final java.util.concurrent.atomic.AtomicBoolean doneOnce =
                new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable once = () -> {
            if (done != null && doneOnce.compareAndSet(false, true))
                done.run();
        };
        if (!s.getBool("bc_location_auto", true)
                || !hasLocationPermission(ctx)) {
            once.run();
            return;
        }
        try {
            LocationManager lm = (LocationManager)
                    ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) { once.run(); return; }
            Location best = null;
            for (String p : new String[]{LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER}) {
                try {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null
                            || l.getTime() > best.getTime())) best = l;
                } catch (Exception ignored) {}
            }
            if (best != null) saveLocation(ctx, s, best, once);
            // Battery: a fresh fix only when last-known is stale
            // (>10 min) or missing; app-open is the only trigger,
            // never background GPS.
            if (best != null && System.currentTimeMillis()
                    - best.getTime() < 10 * 60000L) return;
            final Handler h = new Handler(Looper.getMainLooper());
            final LocationListener[] ref = new LocationListener[1];
            ref[0] = new LocationListener() {
                @Override public void onLocationChanged(Location l) {
                    try { lm.removeUpdates(ref[0]); } catch (Exception ignored) {}
                    if (activeLocListener == ref[0]) {
                        activeLocListener = null;
                        activeLocManager = null;
                    }
                    saveLocation(ctx, s, l, once);
                }
                @Override public void onStatusChanged(String p, int st, Bundle b) {}
                @Override public void onProviderEnabled(String p) {}
                @Override public void onProviderDisabled(String p) {}
            };
            String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                    ? LocationManager.NETWORK_PROVIDER
                    : LocationManager.GPS_PROVIDER;
            cancelLocationUpdate(); // replace any stale listener
            activeLocListener = ref[0]; activeLocManager = lm;
            lm.requestLocationUpdates(provider, 0, 0, ref[0],
                    Looper.getMainLooper());
            h.postDelayed(() -> {
                try { lm.removeUpdates(ref[0]); } catch (Exception ignored) {}
                if (activeLocListener == ref[0]) {
                    activeLocListener = null; activeLocManager = null;
                }
            }, 15000);
            if (best == null) once.run();
        } catch (Exception e) {
            DebugLog.error("broadcast location", e);
            once.run();
        }
    }
    private static void saveLocation(final Context ctx, final Store s,
                                     final Location l, final Runnable done) {
        double oldLat = parseDouble(s.getStr("bc_lat", ""));
        double oldLon = parseDouble(s.getStr("bc_lon", ""));
        boolean moved = Double.isNaN(oldLat) || Double.isNaN(oldLon)
                || distanceKm(oldLat, oldLon,
                        l.getLatitude(), l.getLongitude()) > 2.0;
        s.prefs.edit()
                .putString("bc_lat", String.valueOf(l.getLatitude()))
                .putString("bc_lon", String.valueOf(l.getLongitude()))
                .putLong("bc_loc_at", System.currentTimeMillis())
                .apply();
        // Battery: same place = keep cached conditions, no refetch
        // and no geocoder call on every app open.
        if (!moved && !locationName(s).isEmpty()) {
            if (done != null) done.run();
            return;
        }
        s.putLong("bc_conditions_at", 0); // conditions for new place
        Exec.io(() -> {
            String name = "";
            try {
                Geocoder g = new Geocoder(ctx, Locale.getDefault());
                List<Address> list = g.getFromLocation(
                        l.getLatitude(), l.getLongitude(), 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    name = a.getLocality() != null ? a.getLocality()
                            : a.getSubAdminArea() != null ? a.getSubAdminArea()
                            : a.getAdminArea() != null ? a.getAdminArea() : "";
                    if (a.getCountryName() != null && !name.isEmpty())
                        name = name + ", " + a.getCountryName();
                }
            } catch (Exception ignored) {}
            if (!name.isEmpty()) s.putStr("bc_loc_name", name);
            if (done != null)
                new Handler(Looper.getMainLooper()).post(done);
            OverlayService.broadcastChanged();
        });
    }

    static double parseDouble(String v) {
        try { return Double.parseDouble(v); }
        catch (Exception e) { return Double.NaN; }
    }
    static double distanceKm(double lat1, double lon1,
                             double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    // ---------- word of the day (10/day, known, renew) ----------
    static java.util.Set<Integer> knownWords(Store s) {
        return new java.util.HashSet<>(MalayWord.parseIndices(
                s.getStr("bc_word_known", "")));
    }

    /** Today's 10 word indices, persisted; a new local day
     *  picks the next 10, skipping words marked known. */
    static java.util.List<Integer> todayWordIndices(
            Store s, long now) {
        long day = MalayWord.localDay(now,
                java.util.TimeZone.getDefault().getOffset(now));
        java.util.List<Integer> cur = MalayWord.parseIndices(
                s.getStr("bc_word_indices", ""));
        if (s.getLong("bc_word_day", -1) == day
                && cur.size() == MalayWord.PER_DAY) return cur;
        int start = (int) Math.floorMod(
                day * MalayWord.PER_DAY, MalayWord.count());
        cur = MalayWord.pick(start, MalayWord.PER_DAY,
                knownWords(s), new java.util.HashSet<Integer>());
        s.putLong("bc_word_day", day);
        s.putStr("bc_word_indices", MalayWord.formatIndices(cur));
        if (DebugLog.enabled()) DebugLog.log("BROADCAST",
                "word day=" + day + " indices="
                + MalayWord.formatIndices(cur)
                + " known=" + knownWords(s).size());
        return cur;
    }

    /** Renew the word: replace today's 10 with the next 10
     *  (not known, not the current set). */
    static java.util.List<Integer> renewWords(Store s, long now) {
        java.util.List<Integer> cur = todayWordIndices(s, now);
        int start = cur.isEmpty() ? 0
                : cur.get(cur.size() - 1) + 1;
        java.util.List<Integer> next = MalayWord.pick(start,
                MalayWord.PER_DAY, knownWords(s),
                new java.util.HashSet<>(cur));
        s.putStr("bc_word_indices", MalayWord.formatIndices(next));
        if (DebugLog.enabled()) DebugLog.log("BROADCAST",
                "word renew indices="
                + MalayWord.formatIndices(next));
        return next;
    }

    /** Mark a word known: never shown again; its slot is
     *  replaced at once by the next unknown word. */
    static java.util.List<Integer> markWordKnown(
            Store s, int index, long now) {
        java.util.Set<Integer> known = knownWords(s);
        known.add(index);
        s.putStr("bc_word_known", MalayWord.formatIndices(known));
        java.util.List<Integer> cur =
                new java.util.ArrayList<>(todayWordIndices(s, now));
        int slot = cur.indexOf(index);
        if (slot >= 0) {
            java.util.List<Integer> repl = MalayWord.pick(
                    index + 1, 1, known,
                    new java.util.HashSet<>(cur));
            if (!repl.isEmpty()) cur.set(slot, repl.get(0));
            s.putStr("bc_word_indices",
                    MalayWord.formatIndices(cur));
        }
        if (DebugLog.enabled()) DebugLog.log("BROADCAST",
                "word known index=" + index
                + " knownTotal=" + known.size()
                + " indices=" + MalayWord.formatIndices(cur));
        return cur;
    }

    // ---------- items from cache/computed ----------
    static List<Item> items(Context ctx, Store s) {
        migrateKeys(s);
        List<Item> out = new ArrayList<>();
        if (!masterOn(s)) return out;
        long now = System.currentTimeMillis();
        // Holidays show ONLY on the day itself (owner v1.10.3).
        // Same global + regional holiday: global only. A
        // regional-only holiday is labelled "(regional)".
        // No trailing "Today" (owner 2027-01-01: too long).
        List<String> globalHolidays = contentOn(s, "world")
                ? cleanHolidayTexts(todayWorldObservances(now))
                : new ArrayList<>();
        // todayLocalHolidays already dedupes national vs
        // regional and labels regional-only "(regional)" once;
        // beside the world list, a same-name local holiday is
        // dropped so the global one shows alone.
        List<String> localHolidays = contentOn(s, "malaysia")
                ? todayLocalHolidays(s, now) : new ArrayList<>();
        for (String t : globalHolidays)
            out.add(new Item("world", t, ""));
        for (String t : localTextsBesideGlobal(globalHolidays,
                localHolidays))
            out.add(new Item("local", t, ""));
        if (contentOn(s, "countday"))
            for (CountDay c : countDays(s))
                out.add(new Item("countday", countDayText(c, now), ""));
        // Word of the day (owner 2027-01-02): Bahasa Melayu
        // daily + workplace with Burmese translation, bundled
        // list, no fetch -- shows offline like holidays.
        // The 10 words are scattered randomly through the
        // rotation below, never as one consecutive block.
        List<Integer> wordIdx = new ArrayList<>();
        if (contentOn(s, "word")) {
            wordIdx = todayWordIndices(s, now);
            for (int idx : wordIdx)
                out.add(new Item("word", MalayWord.textOf(idx), ""));
        }
        if (contentOn(s, "conditions")) {
            String cached = s.getStr(CONDITIONS_CACHE, "");
            String combined = rebuildConditions(cached, s);
            // Owner v1.10.10: never show stale cache when fresh
            // data cannot be fetched -- offline dish instead.
            if ((weatherOffline(s) || isOffline(ctx)) && hasLocation(s)) {
                out.add(new Item("offline", OFFLINE_TEXT, ""));
            } else if (!combined.isEmpty()) {
                // Owner 2027-01-01: one condition per banner
                // slot/rotation, never combined into one line
                // ("No rain · Feels 33" -> two items, each
                // with its own display duration).
                for (String part : conditionItems(cached, s))
                    out.add(new Item("conditions", part, ""));
            } else if (!hasLocation(s)) {
                out.add(new Item("conditions",
                        "Location needed for current conditions", ""));
            } else if (weatherOffline(s) || isOffline(ctx)) {
                // Owner v1.10.9: satellite-dish offline banner
                // (icon drawn by OverlayService, waves animate).
                out.add(new Item("offline", OFFLINE_TEXT, ""));
            }
        }
        if (contentOn(s, "news") && !keywords(s).isEmpty()) {
            // Owner mechanic 2027-01-01: news is fetched once
            // a day and shown for that day. When the daily
            // fetch cannot run / fails, the offline dish shows
            // instead of stale headlines. No-fetch sections
            // above (holidays/count/calendar) are unaffected
            // and keep showing normally while offline.
            boolean fresh = newsCacheFresh(
                    s.getLong("bc_news_at", 0), now);
            if (!fresh && (newsOffline(s) || isOffline(ctx))) {
                out.add(new Item("offline", OFFLINE_TEXT, ""));
            } else {
                // Per-keyword count caps the cache too:
                // lowering applies at once, raising
                // force-refetches (Settings).
                int cap = Math.min(50, keywords(s).size()
                        * newsPerKeyword(s));
                int added = 0;
                for (Item it : parseNewsCache(
                        s.getStr(NEWS_CACHE, ""))) {
                    if (added >= cap) break;
                    // Fresh first at fetch; older fillers
                    // (<=30d, age shown) fill the count.
                    // Legacy undated never shows.
                    if (it.pubMs > 0
                            && now - it.pubMs <= 30L * 86400000L) {
                        out.add(it); added++;
                    }
                }
            }
        }
        if (contentOn(s, "calendar")) {
            String t = s.getStr(CALENDAR_CACHE, "");
            if (!t.isEmpty()) out.add(new Item("calendar", t, ""));
        }
        // Final guard: exactly ONE leading emoji per item
        // (owner v1.10.7, back as before): strip whatever a
        // legacy cache/generator produced, then add ours.
        // It is part of the text, so it rolls with the marquee.
        // Empty is honest: no holiday today + nothing else =
        // banner hides (day-only rule).
        List<Item> clean = new ArrayList<>();
        for (Item it : out) {
            String t = withLeadingEmoji(it.kind,
                    stripLeadingEmoji(it.text));
            // The offline dish is icon-only: its text is empty
            // BY DESIGN (OFFLINE_TEXT), so it must survive this
            // guard or the indicator can never show (v1.1.20).
            if (!t.isEmpty() || "offline".equals(it.kind))
                clean.add(t.equals(it.text) ? it
                        : new Item(it.kind, t, it.link, it.pubMs,
                                it.source));
        }
        // Seed from today's word set: items() is rebuilt on
        // every rotation tick, so the random positions must
        // be stable for the same set (a fresh shuffle per
        // call would repeat/skip words). Renew / Known / a
        // new day change the set, so positions re-randomise.
        long wordSeed = MalayWord.formatIndices(wordIdx).hashCode()
                * 1000003L + s.getLong("bc_word_day", 0);
        return scatterWords(
                new ArrayList<>(new LinkedHashSet<>(clean)),
                wordSeed);
    }
    /** Rotation order (owner v1.10.8): one news headline,
     *  then the other sections, then the next headline, and
     *  so on -- headlines never run back to back while other
     *  sections exist. Pure. Repeated other-section items are
     *  intentional (one pass per headline). */
    static List<Item> interleaveNews(List<Item> items) {
        List<Item> news = new ArrayList<>();
        List<Item> other = new ArrayList<>();
        for (Item it : items)
            ("news".equals(it.kind) ? news : other).add(it);
        if (news.isEmpty() || other.isEmpty())
            return new ArrayList<>(items);
        List<Item> out = new ArrayList<>();
        for (Item n : news) {
            out.add(n);
            out.addAll(other);
        }
        return out;
    }
    /** Word items scattered randomly through the rotation
     *  (owner 2027-01-02: the 10 words ran consecutively --
     *  "Randomly"). Words are pulled out of the other
     *  sections, the rest keeps the news interleave above,
     *  then each word is dropped into a random gap between
     *  two base items, at most one per gap while gaps last,
     *  so no two words are ever back to back (wrap-around
     *  included) when the base has at least as many items
     *  as words. With more words than base items adjacency
     *  is unavoidable; the extra words are spread as evenly
     *  as possible over random gaps instead. Word order is
     *  shuffled too. Seeded, so the same word set always
     *  yields the same rotation (items() runs every tick).
     *  Pure. */
    static List<Item> scatterWords(List<Item> items, long seed) {
        List<Item> words = new ArrayList<>();
        List<Item> rest = new ArrayList<>();
        for (Item it : items)
            ("word".equals(it.kind) ? words : rest).add(it);
        List<Item> base = interleaveNews(rest);
        if (words.isEmpty()) return base;
        if (base.isEmpty()) return words;
        java.util.Random rnd = new java.util.Random(seed);
        java.util.Collections.shuffle(words, rnd);
        int gaps = base.size();
        int[] perGap = new int[gaps];
        int each = words.size() / gaps;
        for (int i = 0; i < gaps; i++) perGap[i] = each;
        List<Integer> gapOrder = new ArrayList<>();
        for (int i = 0; i < gaps; i++) gapOrder.add(i);
        java.util.Collections.shuffle(gapOrder, rnd);
        for (int i = 0; i < words.size() % gaps; i++)
            perGap[gapOrder.get(i)]++;
        List<Item> out = new ArrayList<>();
        int w = 0;
        for (int i = 0; i < gaps; i++) {
            for (int k = 0; k < perGap[i]; k++)
                out.add(words.get(w++));
            out.add(base.get(i));
        }
        return out;
    }
    /** First index of a kind, -1 when absent. Pure; used to
     *  jump straight to a just-enabled section (count days). */
    static int firstIndexOfKind(List<Item> items, String kind) {
        for (int i = 0; i < items.size(); i++)
            if (items.get(i).kind.equals(kind)) return i;
        return -1;
    }
    /** Every leading emoji the banner can show, for glyph
     *  warm-up so the first headline never flashes ??. */
    static final String[] EMOJI_WARM = {"\uD83D\uDCF0",
            "\uD83C\uDF89", "\uD83D\uDCC6", "\uD83D\uDCC5",
            "\uD83C\uDF27", "\uD83C\uDF24", "\uD83D\uDCD6"};
    /** News cache lines: text|link|pubMs (legacy text|link). */
    static List<Item> parseNewsCache(String cached) {
        List<Item> out = new ArrayList<>();
        if (cached == null) return out;
        for (String line : cached.split("\n")) {
            if (line.trim().isEmpty()) continue;
            String[] parts = line.split("\\|", -1);
            if (parts.length >= 4) {
                long pub = 0;
                try { pub = Long.parseLong(parts[parts.length - 2]); }
                catch (Exception ignored) {}
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < parts.length - 3; i++) {
                    if (text.length() > 0) text.append('|');
                    text.append(parts[i]);
                }
                out.add(new Item("news", newsText(text.toString()),
                        parts[parts.length - 3], pub,
                        parts[parts.length - 1]));
            } else if (parts.length == 3) {
                long pub = 0;
                try { pub = Long.parseLong(parts[2]); }
                catch (Exception ignored) {}
                out.add(new Item("news", newsText(parts[0]), parts[1], pub));
            } else if (parts.length == 2) {
                out.add(new Item("news", newsText(parts[0]), parts[1], 0));
            } else if (!newsText(line.trim()).isEmpty()) {
                out.add(new Item("news", newsText(line.trim()), "", 0));
            }
        }
        return out;
    }

    // ---------- refresh (background thread only) ----------
    static void refreshDue(Context ctx, Store s, boolean force) {
        long[] tok = DebugLog.profileStart();
        try { refreshDueInner(ctx, s, force); }
        finally { DebugLog.profileEnd("broadcastFetch", tok); }
    }
    private static void refreshDueInner(Context ctx, Store s, boolean force) {
        DebugCounters.bcRefreshChecks.incrementAndGet();
        if (!masterOn(s)) {
            DebugCounters.bcRefreshSkippedMasterOff
                    .incrementAndGet();
            return; // OFF = zero fetch work, no migrate
        }
        migrateKeys(s, false); // once per process, not forced
        long now = System.currentTimeMillis();
        // Battery/debug: log only actual fetches, not every skip
        // check (v1.10.2 log was mostly skip spam).
        try {
            if (contentOn(s, "conditions")) {
                if (CONDITIONS_GATE.isActive()
                        || recentAttempt(lastConditionsAttemptAt, now)) {
                    // Explicit fetch queued/running or just ran:
                    // a queued refreshDue must not repeat it
                    // back-to-back on the single network thread.
                    logConditionsSkip("coalesced explicit fetch");
                } else {
                boolean usable = !rebuildConditions(
                        s.getStr(CONDITIONS_CACHE, ""), s).isEmpty();
                if (!hasLocation(s)) {
                    logConditionsSkip("no-location cacheUsable="
                            + usable);
                } else if (conditionsFetchDue(usable,
                        s.getLong("bc_conditions_at", 0),
                        s.getLong("bc_wx_fail_at", 0),
                        refreshMin(s, "conditions"), now, force)
                        // Reconnected after an offline weather
                        // failure: do not wait out the interval
                        // (60s fail throttle still applies; the
                        // network callback normally beats this).
                        || (weatherOffline(s) && !isOffline(ctx)
                        && now - s.getLong("bc_wx_fail_at", 0)
                                >= 60000L)) {
                    refreshConditionsNow(ctx, s, now);
                } else {
                    logConditionsSkip("not-due cacheUsable=" + usable
                            + " ageMin=" + ((now - s.getLong(
                                    "bc_conditions_at", 0)) / 60000)
                            + " refreshMin="
                            + refreshMin(s, "conditions"));
                }
                }
            }
            // v1.10.12: connectivity first -- offline means NO
            // fetch attempt at all (no timeout radio burn).
            boolean offline = isOffline(ctx);
            if (contentOn(s, "news") && !keywords(s).isEmpty()
                    && !NEWS_GATE.isActive()
                    && !recentAttempt(lastNewsAttemptAt, now)
                    && due(s, "bc_news_at", refreshMin(s, "news"),
                            now, force)) {
                if (offline) {
                    // Daily fetch cannot run: offline dish
                    // replaces stale news in items(). No
                    // fetch attempt (radio burn) while offline.
                    s.putBool("bc_news_offline", true);
                } else {
                    refreshNewsNow(ctx, s, now);
                }
            }
            if (contentOn(s, "malaysia")) {
                // Full-year cache: refetch only when the year or
                // country changes. State change filters locally,
                // no fetch at all.
                String key = holidayCacheKey(s, now);
                boolean holidayBackoff = !force
                        && now - s.getLong("bc_holiday_fail_at", 0)
                                < 6L * 3600000L;
                if (holidayBackoff && !offline
                        && !key.equals(s.getStr("bc_holiday_key", "")))
                    DebugCounters.bcHolidayBackoffSkips
                            .incrementAndGet();
                if (!offline && !holidayBackoff
                        && !key.equals(s.getStr("bc_holiday_key", ""))) {
                    String text = fetchLocalHolidaysYear(s, now);
                    if (!text.isEmpty()) {
                        s.putStr("bc_holiday_cache", text);
                        s.putStr("bc_holiday_key", key);
                        DebugLog.log("BROADCAST", "holidays year cache "
                                + key + " lines="
                                + text.split("\n").length);
                    } else {
                        s.putLong("bc_holiday_fail_at", now);
                        DebugLog.log("BROADCAST", "holidays fetch EMPTY "
                                + key + " (offline fixed dates show,"
                                + " retry after 6h)");
                    }
                }
            }
            if (contentOn(s, "calendar") && hasCalendarPermission(ctx)
                    && due(s, "bc_cal_at", refreshMin(s, "calendar"),
                            now, force)) {
                String cal = nextCalendarEvent(ctx, s, now);
                s.putStr(CALENDAR_CACHE, cal);
                s.putLong("bc_cal_at", now);
            }
        } catch (Throwable t) {
            DebugLog.error("broadcast refresh", t);
        }
    }
    private static boolean due(Store s, String key, int min,
                               long now, boolean force) {
        return force || now - s.getLong(key, 0) >= min * 60000L;
    }

    // ---------- current conditions (current only, never forecast) --
    /** Provider that produced the last successful fetch, for the
     *  "conditions fetch ok provider=..." log line (name only). */
    private static volatile String lastConditionsProvider = "";
    static String lastConditionsProvider() {
        return lastConditionsProvider;
    }
    /** Try providers in order (Auto: WeatherAPI -> OpenWeatherMap
     *  -> Open-Meteo, skipping missing keys). First non-empty
     *  structured result wins; explicit provider = that one only. */
    static String fetchConditions(Store s) {
        String lat = s.getStr("bc_lat", ""), lon = s.getStr("bc_lon", "");
        if (lat.isEmpty() || lon.isEmpty()) return "";
        java.util.List<String> order = WeatherProviders.providerOrder(
                weatherProvider(s), !weatherApiKey(s).isEmpty(),
                !owmKey(s).isEmpty());
        if (order.isEmpty())
            DebugLog.log("BROADCAST", "conditions fetch EMPTY "
                    + "provider=" + weatherProvider(s)
                    + " (no API key set)");
        for (String provider : order) {
            String text;
            try {
                text = fetchConditionsFrom(s, provider, lat, lon);
            } catch (Throwable t) {
                // Never log the exception message here: it could
                // carry the request URL with the user's key.
                DebugLog.log("BROADCAST", "conditions fetch EMPTY "
                        + "provider=" + provider + " ("
                        + t.getClass().getSimpleName() + ")");
                text = "";
            }
            if (!text.isEmpty()) {
                lastConditionsProvider = provider;
                // Rain now comes from RainViewer radar (real
                // reflectivity at the exact location); the
                // provider supplies temp/feels/etc. Radar
                // failure keeps the provider rain part as-is.
                if (conditionOn(s, "rain")) {
                    String radarRain = fetchRainViewerRain(lat, lon);
                    if (radarRain != null)
                        text = replaceConditionPart(
                                text, "rain", radarRain);
                }
                return text;
            }
            if (order.size() > 1)
                DebugLog.log("BROADCAST", "conditions fetch EMPTY "
                        + "provider=" + provider + ", trying next");
        }
        return "";
    }
    private static String fetchConditionsFrom(Store s, String provider,
                                              String lat, String lon)
            throws Exception {
        if (WeatherProviders.WEATHERAPI.equals(provider)) {
            // AQI data requested only when the AQI toggle is on.
            String url = "https://api.weatherapi.com/v1/current.json?key="
                    + URLEncoder.encode(weatherApiKey(s), "UTF-8")
                    + "&q=" + lat + "," + lon
                    + "&aqi=" + (conditionOn(s, "aqi") ? "yes" : "no");
            String json = httpGet(url);
            java.util.LinkedHashMap<String, String> parts =
                    WeatherProviders.weatherApiParts(json);
            DebugLog.log("BROADCAST",
                    WeatherProviders.weatherApiRawLog(json)
                    + " parts=" + parts.keySet());
            return encodeConditionParts(parts);
        }
        if (WeatherProviders.OPENWEATHERMAP.equals(provider)) {
            String key = URLEncoder.encode(owmKey(s), "UTF-8");
            String json = httpGet("https://api.openweathermap.org"
                    + "/data/2.5/weather?lat=" + lat + "&lon=" + lon
                    + "&appid=" + key + "&units=metric");
            if (json == null || json.isEmpty()) return "";
            // Air pollution only when AQI shown; UV omitted (not
            // in the free endpoint) -- never invented.
            String aq = conditionOn(s, "aqi")
                    ? httpGet("https://api.openweathermap.org"
                    + "/data/2.5/air_pollution?lat=" + lat
                    + "&lon=" + lon + "&appid=" + key) : "";
            java.util.LinkedHashMap<String, String> parts =
                    WeatherProviders.owmParts(json, aq);
            DebugLog.log("BROADCAST",
                    WeatherProviders.owmRawLog(json)
                    + " parts=" + parts.keySet());
            return encodeConditionParts(parts);
        }
        return fetchConditionsOpenMeteo(s, lat, lon);
    }
    /** Replace one part in the structured conditions cache
     *  text, keeping order; adds it first when absent. Pure. */
    static String replaceConditionPart(String encoded, String kind,
                                       String value) {
        java.util.LinkedHashMap<String, String> parts =
                new java.util.LinkedHashMap<>();
        if (encoded != null)
            for (String line : encoded.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) parts.put(line.substring(0, eq),
                        line.substring(eq + 1));
            }
        java.util.LinkedHashMap<String, String> out =
                new java.util.LinkedHashMap<>();
        out.put(kind, value);
        for (java.util.Map.Entry<String, String> e
                : parts.entrySet())
            if (!kind.equals(e.getKey()))
                out.put(e.getKey(), e.getValue());
        // Rain stays first (display order), other kinds keep
        // their existing relative order after it.
        return encodeConditionParts(out);
    }
    /** Rain now from RainViewer radar, or null to fall back to
     *  the provider rain part (manifest/tile/coverage failure,
     *  stale frame, or no radar coverage at the location --
     *  never a guessed No rain). Attribution: rainviewer.com. */
    private static String fetchRainViewerRain(String latS,
                                              String lonS) {
        try {
            double lat = Double.parseDouble(latS);
            double lon = Double.parseDouble(lonS);
            RainViewer.Frame frame = RainViewer.latestFrame(
                    httpGet(RainViewer.MANIFEST_URL));
            long nowSec = System.currentTimeMillis() / 1000;
            if (!RainViewer.frameFresh(frame, nowSec)) {
                DebugLog.log("BROADCAST", "rain radar fallback"
                        + " source=rainviewer.com reason="
                        + (frame == null ? "manifest"
                                : "stale-frame ageSec="
                                        + (nowSec - frame.timeSec)));
                return null;
            }
            int[] tp = RainViewer.tilePixel(lat, lon);
            Integer cov = tilePixelArgb(
                    RainViewer.coverageUrl(frame, tp[0], tp[1]),
                    tp[2], tp[3]);
            if (cov == null || !RainViewer.hasCoverage(cov)) {
                DebugLog.log("BROADCAST", "rain radar fallback"
                        + " source=rainviewer.com reason="
                        + (cov == null ? "coverage-fetch"
                                : "no-coverage"));
                return null;
            }
            Integer px = tilePixelArgb(
                    RainViewer.tileUrl(frame, tp[0], tp[1]),
                    tp[2], tp[3]);
            if (px == null) {
                DebugLog.log("BROADCAST", "rain radar fallback"
                        + " source=rainviewer.com reason=tile-fetch");
                return null;
            }
            int dbz = RainViewer.pixelDbz(px);
            String text = RainViewer.rainText(dbz);
            DebugLog.log("BROADCAST", "rain radar"
                    + " source=rainviewer.com dbz="
                    + (dbz == Integer.MIN_VALUE ? "none" : dbz)
                    + " raining=" + RainViewer.raining(dbz)
                    + " text=\"" + text + "\" frameAgeSec="
                    + (nowSec - frame.timeSec));
            return text;
        } catch (Throwable t) {
            DebugLog.log("BROADCAST", "rain radar fallback"
                    + " source=rainviewer.com reason="
                    + t.getClass().getSimpleName());
            return null;
        }
    }
    /** One pixel from a PNG tile, or null on any failure. */
    private static Integer tilePixelArgb(String url, int px,
                                         int py) {
        byte[] png = httpGetBytes(url);
        if (png == null) return null;
        android.graphics.Bitmap bmp = android.graphics
                .BitmapFactory.decodeByteArray(png, 0, png.length);
        if (bmp == null) return null;
        try {
            if (px >= bmp.getWidth() || py >= bmp.getHeight())
                return null;
            return bmp.getPixel(px, py);
        } finally { bmp.recycle(); }
    }
    static byte[] httpGetBytes(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent",
                    "ModernOverlayInfo-NewUI/"
                            + Changelog.CURRENT_VERSION);
            if (conn.getResponseCode() != 200) return null;
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 512 * 1024) return null;
                }
            }
            return out.toByteArray();
        } catch (Exception e) {
            DebugLog.error("broadcast http bytes", e);
            return null;
        } finally { if (conn != null) conn.disconnect(); }
    }
    private static String fetchConditionsOpenMeteo(Store s,
                                                   String lat,
                                                   String lon) {
        String wx = httpGet("https://api.open-meteo.com/v1/forecast?latitude="
                + lat + "&longitude=" + lon
                + "&current=temperature_2m,relative_humidity_2m,"
                + "apparent_temperature,precipitation,rain,weather_code,"
                + "wind_speed_10m&timezone=auto");
        if (wx == null || wx.isEmpty()) return "";
        // Raw rain inputs, so a false "raining" can be diagnosed
        // from the exported log (code vs actual mm).
        Double omCode = num(wx, "weather_code");
        DebugLog.log("BROADCAST",
                "conditions raw provider=openmeteo cond=\"code "
                + (omCode == null ? "?" : omCode.intValue())
                + " " + conditionLabel(omCode, num(wx, "rain"),
                        num(wx, "precipitation"))
                + "\" rainMm=" + num(wx, "rain") + " precipMm="
                + num(wx, "precipitation") + " raining="
                + isRaining(omCode, num(wx, "rain"),
                        num(wx, "precipitation")));
        // Battery: second request only when AQI/UV actually shown.
        String aq = (conditionOn(s, "aqi") || conditionOn(s, "uv"))
                ? httpGet("https://air-quality-api.open-meteo.com/v1/"
                + "air-quality?latitude=" + lat + "&longitude=" + lon
                + "&current=us_aqi,uv_index") : "";
        // Cache EVERY part structured (key=text per line) so a
        // toggle change rebuilds instantly from cache instead of
        // showing the old combined string until next fetch
        // (Feels-like OFF bug, v1.10.4).
        return encodeConditionParts(conditionParts(wx, aq));
    }
    /** Pure formatter (JVM-tested). Current values only; a missing
     *  value omits its item, never estimated. */
    /** All current-condition parts keyed by toggle kind. Pure. */
    static java.util.LinkedHashMap<String, String> conditionParts(
            String wx, String aq) {
        java.util.LinkedHashMap<String, String> parts =
                new java.util.LinkedHashMap<>();
        Double temp = num(wx, "temperature_2m");
        Double feels = num(wx, "apparent_temperature");
        Double hum = num(wx, "relative_humidity_2m");
        Double rain = num(wx, "rain");
        Double precip = num(wx, "precipitation");
        Double code = num(wx, "weather_code");
        Double wind = num(wx, "wind_speed_10m");
        Double aqi = num(aq, "us_aqi");
        Double uv = num(aq, "uv_index");
        // v1.10.12: empty/failed weather response = NO parts.
        // Before, rain defaulted to "No rain" from nothing, so a
        // timed-out fetch logged ok and overwrote cache offline.
        if (temp == null && feels == null && hum == null
                && rain == null && precip == null && code == null
                && wind == null) return parts;
        boolean raining = isRaining(code, rain, precip);
        Double mm = rain == null ? precip : precip == null ? rain
                : Math.max(rain, precip);
        // mm amount in the text (v1.10.25); code-only raining
        // with no mm data keeps the plain type label.
        parts.put("rain", raining && mm == null
                ? rainType(code, rain, precip)
                : WeatherProviders.rainText(
                        rainType(code, rain, precip), mm));
        if (temp != null) parts.put("temp", Math.round(temp) + "\u00B0C");
        if (feels != null)
            parts.put("feels", "Feels " + Math.round(feels) + "\u00B0C");
        if (hum != null)
            parts.put("humidity", "Humidity " + Math.round(hum) + "%");
        if (aqi != null)
            parts.put("aqi", "AQI " + Math.round(aqi) + " " + aqiWord(aqi));
        if (wind != null)
            parts.put("wind", "Wind " + Math.round(wind) + " km/h");
        if (uv != null)
            parts.put("uv", "UV " + Math.round(uv) + " " + uvWord(uv));
        return parts;
    }
    static String encodeConditionParts(
            java.util.Map<String, String> parts) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : parts.entrySet()) {
            if (b.length() > 0) b.append('\n');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }
    /** Rebuild the combined item from cache honouring CURRENT
     *  toggles. Handles structured cache and legacy combined /
     *  multi-line caches (segment classified by its label). */
    static String rebuildConditions(String cached, Store s) {
        java.util.Set<String> on = new java.util.HashSet<>();
        for (String k : new String[]{"rain", "temp", "feels",
                "humidity", "aqi", "wind", "uv"})
            if (conditionOn(s, k)) on.add(k);
        return rebuildConditions(cached, on);
    }
    static String rebuildConditions(String cached,
                                    java.util.Set<String> on) {
        if (cached == null || cached.trim().isEmpty()) return "";
        java.util.LinkedHashMap<String, String> parts =
                new java.util.LinkedHashMap<>();
        for (String line : cached.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            String head = eq > 0 ? line.substring(0, eq) : "";
            if (isConditionKind(head)) {
                parts.put(head, line.substring(eq + 1).trim());
            } else {
                for (String seg : line.split(" \u00B7 ")) {
                    seg = seg.trim();
                    String kind = classifyConditionSegment(seg);
                    if (!kind.isEmpty()) parts.put(kind, seg);
                }
            }
        }
        StringBuilder b = new StringBuilder();
        for (String k : new String[]{"rain", "temp", "feels",
                "humidity", "aqi", "wind", "uv"}) {
            if (!on.contains(k) || !parts.containsKey(k)) continue;
            if (b.length() > 0) b.append(" \u00B7 ");
            b.append(stripLeadingEmoji(parts.get(k)));
        }
        return b.toString();
    }
    /** Separate condition items in display order, honouring
     *  toggles: rain, temp, feels, humidity, aqi, wind, uv --
     *  each its own banner slot. Pure. */
    static java.util.List<String> conditionItems(
            String cached, Store s) {
        java.util.Set<String> on = new java.util.HashSet<>();
        for (String k : new String[]{"rain", "temp", "feels",
                "humidity", "aqi", "wind", "uv"})
            if (conditionOn(s, k)) on.add(k);
        return conditionItems(cached, on);
    }
    static java.util.List<String> conditionItems(
            String cached, java.util.Set<String> on) {
        java.util.List<String> out = new ArrayList<>();
        if (cached == null || cached.trim().isEmpty()) return out;
        java.util.LinkedHashMap<String, String> parts =
                new java.util.LinkedHashMap<>();
        for (String line : cached.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            String head = eq > 0 ? line.substring(0, eq) : "";
            if (isConditionKind(head)) {
                parts.put(head, line.substring(eq + 1).trim());
            } else {
                for (String seg : line.split(" \u00B7 ")) {
                    seg = stripLeadingEmoji(seg.trim());
                    String kind = classifyConditionSegment(seg);
                    if (!kind.isEmpty()) parts.put(kind, seg);
                }
            }
        }
        for (String k : new String[]{"rain", "temp", "feels",
                "humidity", "aqi", "wind", "uv"}) {
            if (!on.contains(k) || !parts.containsKey(k)) continue;
            String t = stripLeadingEmoji(parts.get(k));
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }
    static boolean isConditionKind(String k) {
        return "rain".equals(k) || "temp".equals(k) || "feels".equals(k)
                || "humidity".equals(k) || "aqi".equals(k)
                || "wind".equals(k) || "uv".equals(k);
    }
    static String classifyConditionSegment(String seg) {
        if (isRainText(seg) || seg.startsWith("No rain")) return "rain";
        if (seg.startsWith("Feels ")) return "feels";
        if (seg.startsWith("Humidity ")) return "humidity";
        if (seg.startsWith("AQI ")) return "aqi";
        if (seg.startsWith("Wind ")) return "wind";
        if (seg.startsWith("UV ")) return "uv";
        if (seg.endsWith("\u00B0C")) return "temp";
        return "";
    }
    static String formatConditions(java.util.Set<String> on, String wx, String aq) {
        // ONE combined item (owner v1.10.3), toggles honoured.
        return rebuildConditions(
                encodeConditionParts(conditionParts(wx, aq)), on);
    }
    /** Pure rain type from WMO weather_code, falling back to
     *  mm intensity when no code (owner v1.10.14). */
    /** Pure raw-log label: rain type only when actually
     *  raining / rain code; WMO 3 = Overcast, never "Raining". */
    static String conditionLabel(Double code, Double rainMm,
                                 Double precipMm) {
        if (isRaining(code, rainMm, precipMm)
                || (code != null && isRainCode(code.intValue())))
            return rainType(code, rainMm, precipMm);
        if (code != null) {
            int c = code.intValue();
            if (c == 0) return "Clear";
            if (c == 1) return "Mainly clear";
            if (c == 2) return "Partly cloudy";
            if (c == 3) return "Overcast";
            if (c == 45 || c == 48) return "Fog";
            if (c >= 71 && c <= 77) return "Snow";
            if (c == 85 || c == 86) return "Snow showers";
        }
        return "No rain";
    }
    static String rainType(Double code, Double rainMm, Double precipMm) {
        if (code != null) {
            int c = code.intValue();
            if (c == 51) return "Light drizzle";
            if (c == 53) return "Drizzle";
            if (c == 55) return "Dense drizzle";
            if (c == 56 || c == 57) return "Freezing drizzle";
            if (c == 61) return "Light rain";
            if (c == 63) return "Moderate rain";
            if (c == 65) return "Heavy rain";
            if (c == 66 || c == 67) return "Freezing rain";
            if (c == 80) return "Light rain showers";
            if (c == 81) return "Rain showers";
            if (c == 82) return "Violent rain showers";
            if (c == 95) return "Thunderstorm";
            if (c == 96 || c == 99) return "Thunderstorm with hail";
        }
        double mm = Math.max(rainMm == null ? 0 : rainMm,
                precipMm == null ? 0 : precipMm);
        if (mm > 0 && mm < 2.5) return "Light rain";
        if (mm >= 2.5 && mm < 10) return "Moderate rain";
        if (mm >= 10) return "Heavy rain";
        return "No rain";
    }
    static boolean isRainText(String t) {
        if (t == null) return false;
        String l = t.toLowerCase(java.util.Locale.US);
        return l.contains("raining")
                || (l.contains("rain") && !l.contains("no rain"))
                || l.contains("drizzle") || l.contains("thunderstorm");
    }
    /** Pure: raining NOW requires actual water. Open-Meteo's
     *  weather_code is a model classification that can say rain
     *  (61/63/80...) while rain/precipitation mm are exactly 0
     *  -- user saw "Light rain" with no rain falling, then
     *  "Dense drizzle" from trace model noise (0.02-0.08mm).
     *  When mm fields are present, >=0.25mm decides; the code
     *  alone only counts when both mm fields are missing. */
    static boolean isRaining(Double code, Double rainMm,
                             Double precipMm) {
        if (rainMm != null || precipMm != null)
            return (rainMm != null && rainMm >= 0.25)
                    || (precipMm != null && precipMm >= 0.25);
        return code != null && isRainCode(code.intValue());
    }
    static boolean isRainCode(int c) {
        return (c >= 51 && c <= 67) || (c >= 80 && c <= 82)
                || c == 95 || c == 96 || c == 99;
    }
    static String aqiWord(double a) {
        return a <= 50 ? "Good" : a <= 100 ? "Moderate"
                : a <= 150 ? "Unhealthy for sensitive"
                : a <= 200 ? "Unhealthy" : "Very unhealthy";
    }
    static String uvWord(double u) {
        return u < 3 ? "Low" : u < 6 ? "Moderate" : u < 8 ? "High"
                : u < 11 ? "Very high" : "Extreme";
    }
    static Double num(String json, String key) {
        if (json == null) return null;
        Matcher m = JSON_PATTERNS.computeIfAbsent("n:" + key, k ->
                Pattern.compile("\"" + Pattern.quote(key)
                + "\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)"))
                .matcher(json);
        // current block is after the units block; take the LAST
        // numeric match so units strings never win.
        Double v = null;
        while (m.find()) {
            try { v = Double.parseDouble(m.group(1)); }
            catch (Exception ignored) {}
        }
        return v;
    }

    // ---------- holidays (day itself only, v1.10.3) ----------
    /** Worldwide observance days (fixed dates) + computed
     *  Mother's/Father's Day. Shown only on the day itself. */
    private static final Object[][] WORLD = {
            {1, 1, "New Year's Day"}, {1, 4, "World Braille Day"},
            {1, 24, "International Day of Education"},
            {1, 27, "Holocaust Remembrance Day"},
            {2, 4, "World Cancer Day"}, {2, 11, "Women in Science Day"},
            {2, 14, "Valentine's Day"}, {2, 21, "Mother Language Day"},
            {3, 3, "World Wildlife Day"}, {3, 8, "International Women's Day"},
            {3, 20, "International Day of Happiness"},
            {3, 21, "World Poetry Day"}, {3, 22, "World Water Day"},
            {4, 1, "April Fools' Day"}, {4, 7, "World Health Day"},
            {4, 10, "Siblings Day"},
            {4, 22, "Earth Day"}, {4, 23, "World Book Day"},
            {5, 1, "Labour Day"}, {5, 3, "World Press Freedom Day"},
            {5, 15, "International Day of Families"},
            {5, 31, "World No Tobacco Day"},
            {6, 1, "International Children's Day"},
            {6, 5, "World Environment Day"}, {6, 8, "World Oceans Day"},
            {6, 8, "Best Friends Day"},
            {6, 14, "World Blood Donor Day"}, {6, 20, "World Refugee Day"},
            {6, 21, "International Day of Yoga"},
            {7, 11, "World Population Day"}, {7, 18, "Nelson Mandela Day"},
            {7, 30, "International Day of Friendship"},
            {8, 12, "International Youth Day"},
            {8, 19, "World Humanitarian Day"},
            {9, 8, "International Literacy Day"},
            {9, 15, "International Day of Democracy"},
            {9, 21, "International Day of Peace"},
            {10, 1, "International Day of Older Persons"},
            {10, 1, "International Coffee Day"},
            {10, 4, "World Animal Day"},
            {10, 5, "World Teachers' Day"}, {10, 10, "World Mental Health Day"},
            {10, 16, "World Food Day"}, {10, 24, "United Nations Day"},
            {10, 31, "Halloween"}, {11, 13, "World Kindness Day"},
            {11, 14, "World Diabetes Day"},
            {11, 19, "International Men's Day"},
            {11, 20, "World Children's Day"}, {12, 1, "World AIDS Day"},
            {12, 3, "International Day of Persons with Disabilities"},
            {12, 5, "International Volunteer Day"},
            {12, 10, "Human Rights Day"}, {12, 25, "Christmas Day"},
            {12, 26, "Boxing Day"}, {12, 31, "New Year's Eve"}};
    /** Regional holidays to show beside the global ones:
     *  a regional holiday that is the same as a shown global
     *  one is dropped (global only); a regional-only one is
     *  labelled "(regional)" exactly once. Feed tags such as
     *  "(regional holiday)" are stripped first, never stacked
     *  ("(regional holiday) (regional)"). No trailing
     *  "Today". Pure. */
    static List<String> regionalHolidayTexts(
            List<String> global, List<String> regional) {
        Set<String> globalKeys = new LinkedHashSet<>();
        if (global != null)
            for (String t : global) globalKeys.add(holidayKey(t));
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (regional != null) for (String t : regional) {
            String name = normalizeHolidayName(t);
            if (name.isEmpty()) continue;
            String key = holidayKey(name);
            if (globalKeys.contains(key) || !seen.add(key))
                continue;
            out.add(name + " (regional)");
        }
        return out;
    }
    /** Local (country feed) holidays for today, display-ready:
     *  the same holiday as national AND regional shows only
     *  the national one (clean, no suffix); a regional-only
     *  one is "<clean name> (regional)" exactly once; a
     *  national-only one stays clean. Pure. */
    static List<String> localHolidayTexts(
            List<String> national, List<String> regional) {
        List<String> out = cleanHolidayTexts(national);
        out.addAll(regionalHolidayTexts(
                new ArrayList<>(out), regional));
        return out;
    }
    /** Display-ready local holidays beside the world list:
     *  a local holiday with the same normalized name as a
     *  shown global one is dropped (global only, no duplicate
     *  between world and local); the rest keep their single
     *  "(regional)" label when they carry one. Pure. */
    static List<String> localTextsBesideGlobal(
            List<String> global, List<String> local) {
        Set<String> globalKeys = new LinkedHashSet<>();
        if (global != null)
            for (String t : global) globalKeys.add(holidayKey(t));
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (local != null) for (String t : local) {
            String name = normalizeHolidayName(t);
            if (name.isEmpty()) continue;
            String key = holidayKey(name);
            if (globalKeys.contains(key) || !seen.add(key))
                continue;
            out.add(holidayNameIsRegional(t)
                    ? name + " (regional)" : name);
        }
        return out;
    }
    /** Clean holiday names, deduped by normalized key. Pure. */
    static List<String> cleanHolidayTexts(List<String> names) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (names != null) for (String t : names) {
            String name = normalizeHolidayName(t);
            if (!name.isEmpty() && seen.add(holidayKey(name)))
                out.add(name);
        }
        return out;
    }
    /** True when a feed name carries a regional tag:
     *  "(regional holiday)" / "(regional)" / "(local holiday)"
     *  / "(state holiday)", anywhere, any case. Pure. */
    static boolean holidayNameIsRegional(String t) {
        return t != null && t.matches(
                "(?is).*\\(\\s*(regional holiday|regional"
                + "|local holiday|state holiday)\\s*\\).*");
    }
    /** Base holiday name with every redundant regional tag
     *  stripped ("New Year's Day (regional holiday)" ->
     *  "New Year's Day"), whitespace collapsed. Pure. */
    static String stripHolidayRegionTag(String t) {
        if (t == null) return "";
        String name = t.replaceAll(
                "(?i)\\(\\s*(regional holiday|regional"
                + "|local holiday|state holiday)\\s*\\)", " ");
        name = name.replaceAll("\\s+([,.;:])", "$1");
        return name.replaceAll("\\s+", " ").trim();
    }
    /** Normalized base holiday name: regional tags, trailing
     *  "· Today" and "(MY)" decorations stripped, whitespace
     *  collapsed. Pure. */
    static String normalizeHolidayName(String t) {
        return stripHolidaySuffix(t);
    }
    /** Holiday name without regional tags / trailing
     *  "· Today" / "(MY)" decorations. Pure. */
    static String stripHolidaySuffix(String t) {
        if (t == null) return "";
        String name = stripHolidayRegionTag(t.trim());
        name = name.replaceAll(
                "(?i)\\s*[\\u00B7\\-]\\s*Today\\s*$", "");
        name = name.replaceAll(
                "(?i)\\s*\\(MY\\)\\s*$", "");
        // A tag can sit before "· Today" / "(MY)"; strip again
        // so no order of decorations survives.
        name = stripHolidayRegionTag(name);
        name = name.replaceAll(
                "(?i)\\s*[\\u00B7\\-]\\s*Today\\s*$", "");
        return name.replaceAll("\\s+", " ").trim();
    }
    /** Comparison key so the same holiday from the global
     *  and regional sources matches despite case, punctuation
     *  or a trailing "Day" ("Christmas" = "Christmas Day",
     *  "New Year" = "New Year's Day", Labor = Labour). Pure. */
    static String holidayKey(String t) {
        String k = stripHolidaySuffix(t).toLowerCase(Locale.US)
                .replace("labor", "labour")
                .replaceAll("'s\\b", "")
                .replaceAll("[^a-z0-9]+", " ").trim();
        if (k.endsWith(" day"))
            k = k.substring(0, k.length() - 4).trim();
        return k;
    }
    static List<String> todayWorldObservances(long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        int mo = now.get(Calendar.MONTH) + 1;
        int d = now.get(Calendar.DAY_OF_MONTH);
        List<String> out = new ArrayList<>();
        for (Object[] w : WORLD)
            if ((Integer) w[0] == mo && (Integer) w[1] == d)
                out.add((String) w[2]);
        // Computed commemorative days, day itself only:
        // Mother's Day 2nd Sunday of May, Father's Day 3rd
        // Sunday of June, Grandparents Day Sunday after the
        // first Monday of September, World Smile Day 1st
        // Friday of October.
        int dow = now.get(Calendar.DAY_OF_WEEK);
        if (mo == 5 && dow == Calendar.SUNDAY && d >= 8 && d <= 14)
            out.add("Mother's Day");
        if (mo == 6 && dow == Calendar.SUNDAY && d >= 15 && d <= 21)
            out.add("Father's Day");
        if (mo == 9 && dow == Calendar.SUNDAY && d >= 7 && d <= 13) {
            // Sunday after first Monday: first Monday is day
            // 1..7, so that Sunday is day 7..13 and the Monday
            // before it (d-6) is in 1..7.
            out.add("Grandparents Day");
        }
        if (mo == 10 && dow == Calendar.FRIDAY && d <= 7)
            out.add("World Smile Day");
        return out;
    }
    /** Cache identity: country + year. State is a local filter,
     *  so changing state never refetches. */
    static String holidayCacheKey(Store s, long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        return countryCode(s) + "|" + now.get(Calendar.YEAR);
    }
    /** Today's local holidays from the full-year cache, filtered
     *  by selected subdivision (national always included),
     *  display-ready: national vs regional deduped by
     *  normalized name (same holiday both ways = national
     *  only, clean; regional-only = "<clean> (regional)"
     *  once). A feed name tagged "(regional holiday)" etc.
     *  counts as regional even on a national ("*") cache line
     *  (Google ICS marks every line national). Cache line:
     *  yyyy-MM-dd|name|* or sub1,sub2. */
    static List<String> todayLocalHolidays(Store s, long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        int ty = now.get(Calendar.YEAR);
        int tm = now.get(Calendar.MONTH) + 1;
        int td = now.get(Calendar.DAY_OF_MONTH);
        String sub = subdivisionCode(s);
        String cache = s.getStr("bc_holiday_cache", "");
        if (holidayCacheKey(s, nowMs)
                .equals(s.getStr("bc_holiday_key", ""))) {
            List<String> national = new ArrayList<>();
            List<String> regional = new ArrayList<>();
            for (String line : cache.split("\n")) {
                String[] parts = line.split("\\|", -1);
                if (parts.length < 3
                        || !sameDate(parts[0], ty, tm, td)) continue;
                boolean nationwide = "*".equals(parts[2]);
                boolean mine = !sub.isEmpty()
                        && ("," + parts[2] + ",").contains("," + sub + ",");
                if (!nationwide && !mine) continue;
                String name = parts[1].trim();
                if (nationwide && !holidayNameIsRegional(name))
                    national.add(name);
                else
                    regional.add(name);
            }
            return localHolidayTexts(national, regional);
        }
        // No valid year cache yet: Malaysia fixed dates offline
        // (national, clean, no "(regional)").
        List<String> out = new ArrayList<>();
        if ("MY".equals(countryCode(s))) {
            String t = malaysiaFixedToday(nowMs);
            if (!t.isEmpty()) out.add(t);
        }
        return localHolidayTexts(out, new ArrayList<>());
    }
    /** Cache date equals y/m/d, padded or unpadded. Pure. */
    static boolean sameDate(String cacheDate, int y, int m, int d) {
        if (cacheDate == null) return false;
        String[] p = cacheDate.trim().split("-");
        if (p.length != 3) return false;
        try {
            return Integer.parseInt(p[0]) == y
                    && Integer.parseInt(p[1]) == m
                    && Integer.parseInt(p[2]) == d;
        } catch (Exception e) { return false; }
    }
    static String malaysiaFixedToday(long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        Object[][] fixed = {{1, 1, "New Year's Day"},
                {5, 1, "Labour Day"}, {8, 31, "Merdeka Day"},
                {9, 16, "Malaysia Day"}, {12, 25, "Christmas Day"}};
        for (Object[] w : fixed)
            if ((Integer) w[0] == now.get(Calendar.MONTH) + 1
                    && (Integer) w[1] == now.get(Calendar.DAY_OF_MONTH))
                return (String) w[2];
        return "";
    }
    /** Fetch the full year (this year + next, once) and return
     *  cache lines. Sources: Nager.Date (subdivisions), then
     *  Google public holiday ICS (national). */
    static String fetchLocalHolidaysYear(Store s, long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        int year = now.get(Calendar.YEAR);
        String cc = countryCode(s);
        StringBuilder out = new StringBuilder();
        for (int y = year; y <= year + 1; y++) {
            String lines = parseNagerJson(httpGet(
                    "https://date.nager.at/api/v3/PublicHolidays/"
                            + y + "/" + cc));
            if (lines.isEmpty() && !googleSlug(cc).isEmpty())
                lines = parseHolidayIcsYear(httpGet(
                        "https://calendar.google.com/calendar/ical/en."
                                + googleSlug(cc)
                                + "%23holiday%40group.v.calendar.google.com"
                                + "/public/basic.ics"), y);
            if (!lines.isEmpty()) {
                if (out.length() > 0) out.append('\n');
                out.append(lines);
            }
        }
        return out.toString();
    }
    /** Nager v3 JSON -> cache lines. Pure. */
    static String parseNagerJson(String json) {
        if (json == null || json.trim().isEmpty()
                || !json.trim().startsWith("[")) return "";
        StringBuilder out = new StringBuilder();
        Matcher objs = P_NAGER_OBJ.matcher(json);
        while (objs.find()) {
            String o = objs.group();
            String date = jsonStr(o, "date");
            String name = jsonStr(o, "name");
            if (date.isEmpty() || name.isEmpty()) continue;
            String[] dp = date.split("-");
            if (dp.length != 3) continue;
            String norm = Integer.parseInt(dp[0]) + "-"
                    + Integer.parseInt(dp[1]) + "-"
                    + Integer.parseInt(dp[2]);
            boolean global = o.contains("\"global\":true")
                    || o.contains("\"global\": true");
            String subs = "*";
            if (!global) {
                Matcher cm = P_COUNTIES.matcher(o);
                if (cm.find()) {
                    subs = cm.group(1).replace("\"", "")
                            .replace(" ", "");
                    if (subs.isEmpty()) subs = "*";
                } else subs = "*";
            }
            if (out.length() > 0) out.append('\n');
            out.append(norm).append('|')
                    .append(name.replace("|", " ")).append('|').append(subs);
        }
        return out.toString();
    }
    static String jsonStr(String json, String key) {
        Matcher m = JSON_PATTERNS.computeIfAbsent("s:" + key, k ->
                Pattern.compile("\"" + Pattern.quote(key)
                + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\""))
                .matcher(json);
        if (!m.find()) return "";
        return m.group(1).replace("\\\"", "\"")
                .replace("\\/", "/").replace("\\\\", "\\");
    }
    /** Google holiday ICS -> cache lines for one year (national). */
    static String parseHolidayIcsYear(String ics, int year) {
        if (ics == null || ics.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        for (String event : ics.split("BEGIN:VEVENT")) {
            Matcher dm = P_ICS_START.matcher(event);
            Matcher sm = P_ICS_SUMMARY.matcher(event);
            if (!dm.find() || !sm.find()) continue;
            int y = Integer.parseInt(dm.group(1));
            if (y != year) continue;
            String line = y + "-" + Integer.parseInt(dm.group(2))
                    + "-" + Integer.parseInt(dm.group(3)) + "|"
                    + sm.group(1).trim().replace("|", " ") + "|*";
            if (!seen.add(line)) continue;
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.toString();
    }
    static long daysUntil(Calendar now, int y, int month, int day) {
        Calendar a = (Calendar) now.clone();
        a.set(Calendar.HOUR_OF_DAY, 0); a.set(Calendar.MINUTE, 0);
        a.set(Calendar.SECOND, 0); a.set(Calendar.MILLISECOND, 0);
        Calendar b = Calendar.getInstance();
        b.clear(); b.set(y, month - 1, day);
        return Math.round((b.getTimeInMillis() - a.getTimeInMillis())
                / 86400000.0);
    }

    // ---------- news (Google News RSS per keyword) ----------
    static String newsUrl(String keyword) {
        return newsUrl(keyword + " when:1d", "en-MY", "MY");
    }
    static String newsUrl(String query, String hl, String gl) {
        try {
            return "https://news.google.com/rss/search?q="
                    + URLEncoder.encode(query, "UTF-8")
                    + "&hl=" + hl + "&gl=" + gl
                    + "&ceid=" + gl + ":en";
        } catch (Exception e) { return ""; }
    }
    /** Broadening stages for a keyword, narrowest first
     *  (v1.10.7: "Redmagic" in MY locale returned 1 headline
     *  for a requested 10). Later stages run only while the
     *  kept count is still below the requested count. Pure. */
    static List<String> newsQueryUrls(String keyword) {
        String kw = keyword.trim();
        List<String> out = new ArrayList<>();
        out.add(newsUrl(kw + " when:1d", "en-MY", "MY"));
        out.add(newsUrl(kw + " when:7d", "en-MY", "MY"));
        out.add(newsUrl(kw + " when:7d", "en-US", "US"));
        out.add(newsUrl("\"" + kw + "\"", "en-US", "US"));
        out.add(newsUrl(kw, "en-US", "US"));
        out.add(newsUrl(kw + " news", "en-US", "US"));
        return out;
    }
    private static String lastConditionsSkip = "";
    private static void logConditionsSkip(String reason) {
        if (reason.equals(lastConditionsSkip)) return;
        lastConditionsSkip = reason;
        DebugLog.log("BROADCAST", "conditions skip " + reason);
    }
    /** Fetch current conditions NOW (manual update / empty
     *  cache). Returns 1 ok, -1 network/offline, -2 no
     *  location/off. Sets the offline flag the banner reads;
     *  old cache is kept on failure. Background thread only. */
    // In-flight guards: concurrent refreshDue + manual/app-open
    // callers fired duplicate identical fetches. Exec.NETWORK is
    // single-threaded, so queued tasks run sequentially and an
    // in-flight flag alone is already cleared when the second
    // queued task starts (v1.1.23 log: duplicate news+Gemini and
    // conditions+RainViewer fetches seconds apart). FetchGate
    // therefore covers queued + running: identical inputs
    // coalesce into the one fetch, changed inputs schedule
    // exactly one rerun after it, and refreshDue skips while a
    // gate is active or an attempt just ran (<60s).
    static final class FetchGate {
        private boolean active;
        private String activeSig;
        private boolean rerun;
        private String rerunSig;
        /** True = caller must start the fetch loop; false =
         *  coalesced into the queued/running fetch (a rerun is
         *  scheduled iff the inputs changed). */
        synchronized boolean submit(String sig) {
            if (!active) {
                active = true; activeSig = sig; rerun = false;
                return true;
            }
            if (!rerun && sig.equals(activeSig)) return false;
            if (rerun && sig.equals(rerunSig)) return false;
            rerun = true; rerunSig = sig;
            return false;
        }
        /** True = inputs changed mid-fetch, run once more. */
        synchronized boolean finish() {
            if (rerun) {
                rerun = false; activeSig = rerunSig; rerunSig = null;
                return true;
            }
            active = false; activeSig = null;
            return false;
        }
        synchronized boolean isActive() { return active; }
        synchronized void reset() {
            active = false; activeSig = null;
            rerun = false; rerunSig = null;
        }
    }
    static final FetchGate CONDITIONS_GATE = new FetchGate();
    static final FetchGate NEWS_GATE = new FetchGate();
    private static volatile long lastConditionsAttemptAt = 0;
    private static volatile long lastNewsAttemptAt = 0;
    static boolean recentAttempt(long lastAt, long now) {
        return lastAt > 0 && now - lastAt < 60000L;
    }
    private static final AtomicBoolean CONDITIONS_IN_FLIGHT =
            new AtomicBoolean(false);
    private static final AtomicBoolean NEWS_IN_FLIGHT =
            new AtomicBoolean(false);
    static boolean conditionsInFlight() {
        return CONDITIONS_IN_FLIGHT.get();
    }
    static boolean newsInFlight() {
        return NEWS_IN_FLIGHT.get();
    }
    private static String conditionsSig(Store s) {
        StringBuilder b = new StringBuilder();
        b.append(s.getStr("bc_lat", "")).append(',')
         .append(s.getStr("bc_lon", "")).append(',')
         .append(weatherProvider(s)).append(',')
         .append(weatherApiKey(s).hashCode()).append(',')
         .append(owmKey(s).hashCode());
        for (String k : new String[]{"temp", "feels", "humidity",
                "aqi", "rain", "wind", "uv"})
            b.append(',').append(s.getBool("bc_cond_" + k, true));
        return b.toString();
    }
    private static String newsSig(Store s) {
        return keywords(s).toString() + "," + newsPerKeyword(s)
                + "," + geminiKey(s).hashCode();
    }
    private static final List<java.util.function.IntConsumer>
            conditionsCallbacks = new ArrayList<>();
    private static final List<java.util.function.IntConsumer>
            newsCallbacks = new ArrayList<>();
    private static void fireCallbacks(
            List<java.util.function.IntConsumer> list, int result) {
        List<java.util.function.IntConsumer> cbs;
        synchronized (list) {
            cbs = new ArrayList<>(list); list.clear();
        }
        for (java.util.function.IntConsumer cb : cbs)
            if (cb != null)
                new Handler(Looper.getMainLooper())
                        .post(() -> cb.accept(result));
    }
    static int refreshConditionsNow(Context ctx, Store s,
                                    long nowMs) {
        if (!CONDITIONS_IN_FLIGHT.compareAndSet(false, true)) {
            DebugLog.log("BROADCAST",
                    "conditions fetch skip in-flight");
            return 0; // a fetch is already running; not an error
        }
        try { return refreshConditionsInner(ctx, s, nowMs); }
        finally { CONDITIONS_IN_FLIGHT.set(false); }
    }
    private static int refreshConditionsInner(Context ctx, Store s,
                                    long nowMs) {
        lastConditionsAttemptAt = nowMs;
        if (!contentOn(s, "conditions")) return -2;
        if (!hasLocation(s)) {
            logConditionsSkip("manual no-location");
            return -2;
        }
        if (isOffline(ctx)) {
            s.putBool("bc_wx_offline", true);
            s.putLong("bc_wx_fail_at", nowMs);
            DebugLog.log("BROADCAST",
                    "conditions fetch OFFLINE (no validated internet)");
            return -1;
        }
        String text = fetchConditions(s);
        if (text.isEmpty()
                || rebuildConditions(text, s).isEmpty()) {
            s.putBool("bc_wx_offline", true);
            s.putLong("bc_wx_fail_at", nowMs);
            DebugLog.log("BROADCAST",
                    "conditions fetch EMPTY (network/parse)");
            return -1;
        }
        s.putStr(CONDITIONS_CACHE, text);
        s.putLong("bc_conditions_at", nowMs);
        s.putBool("bc_wx_offline", false);
        lastConditionsSkip = "";
        DebugLog.log("BROADCAST", "conditions fetch ok provider="
                + lastConditionsProvider);
        return 1;
    }
    /** Manual weather update (Settings row): bypasses every
     *  timer, applies to the overlay at once. Master OFF = -2. */
    static void refreshWeatherAsync(final Context ctx,
            final Store s,
            final java.util.function.IntConsumer done) {
        if (!masterOn(s)) { if (done != null) done.accept(-2); return; }
        synchronized (conditionsCallbacks) {
            if (done != null) conditionsCallbacks.add(done);
        }
        if (!CONDITIONS_GATE.submit(conditionsSig(s))) {
            DebugLog.log("BROADCAST",
                    "conditions fetch coalesced (queued/running)");
            return; // the one fetch fires our callback too
        }
        boolean queued = Exec.network(() -> {
            int n = -1;
            try {
                do {
                    try {
                        n = refreshConditionsNow(ctx, s,
                                System.currentTimeMillis());
                    } catch (Throwable e) {
                        DebugLog.error(
                                "broadcast weather refresh", e);
                        n = -1;
                    }
                } while (CONDITIONS_GATE.finish());
            } finally {
                // Gate already cleared by finish() on the normal
                // path; broadcastChanged re-renders at once.
                OverlayService.broadcastChanged();
                fireCallbacks(conditionsCallbacks, n);
            }
        });
        if (!queued) { // queue full: never wedge the gate
            CONDITIONS_GATE.reset();
            fireCallbacks(conditionsCallbacks, -1);
        }
    }
    /** Fetch news NOW, ignoring the once-a-day gate (keyword /
     *  count change, manual Refresh news now). Background thread
     *  only. Returns headline count, -1 network failure (old
     *  cache kept), -2 nothing to fetch. New cache replaces the
     *  old even when empty (no fresh headline = old deleted). */
    static int refreshNewsNow(Context ctx, Store s, long nowMs) {
        if (!NEWS_IN_FLIGHT.compareAndSet(false, true)) {
            DebugLog.log("BROADCAST",
                    "news fetch skip in-flight");
            return 0; // a fetch is already running; not an error
        }
        try { return refreshNewsInner(ctx, s, nowMs); }
        finally { NEWS_IN_FLIGHT.set(false); }
    }
    private static int refreshNewsInner(Context ctx, Store s, long nowMs) {
        lastNewsAttemptAt = nowMs;
        if (!contentOn(s, "news") || keywords(s).isEmpty()) return -2;
        String text = fetchNews(ctx, s, nowMs);
        if (text == null) {
            s.putBool("bc_news_offline", true);
            DebugLog.log("BROADCAST",
                    "news fetch EMPTY (network), old cache kept");
            return -1;
        }
        s.putStr(NEWS_CACHE, text);
        s.putLong("bc_news_at", nowMs);
        s.putBool("bc_news_offline", false);
        int n = text.isEmpty() ? 0 : text.split("\n").length;
        DebugLog.log("BROADCAST", "news fetch ok items=" + n
                + " keywords=" + keywords(s).size()
                + " newsOffline=" + newsOffline(s)
                + " geminiKey=" + !geminiKey(s).isEmpty()
                + " perKeyword=" + newsPerKeyword(s));
        return n;
    }
    /** Explicit user action (Settings): fetch off-main even if
     *  the banner is currently hidden by lyric priority / mode,
     *  then apply to the overlay at once. Callback on main with
     *  refreshNewsNow's result. Master OFF still = zero work. */
    static void refreshNewsAsync(final Context ctx, final Store s,
            final java.util.function.IntConsumer done) {
        if (!masterOn(s)) { if (done != null) done.accept(-2); return; }
        // No bc_news_at=0 reset: this fetch bypasses due()
        // directly, and the reset made a queued refreshDue
        // repeat the fetch back-to-back (v1.1.23 log).
        synchronized (newsCallbacks) {
            if (done != null) newsCallbacks.add(done);
        }
        if (!NEWS_GATE.submit(newsSig(s))) {
            DebugLog.log("BROADCAST",
                    "news fetch coalesced (queued/running)");
            return; // the one fetch fires our callback too
        }
        boolean queued = Exec.network(() -> {
            int n = -1;
            try {
                do {
                    try {
                        n = refreshNewsNow(ctx, s,
                                System.currentTimeMillis());
                    } catch (Throwable e) {
                        DebugLog.error("broadcast news refresh", e);
                        n = -1;
                    }
                } while (NEWS_GATE.finish());
            } finally {
                OverlayService.broadcastChanged();
                fireCallbacks(newsCallbacks, n);
            }
        });
        if (!queued) { // queue full: never wedge the gate
            NEWS_GATE.reset();
            fireCallbacks(newsCallbacks, -1);
        }
    }
    static int cachedNewsCount(Store s) {
        String c = s.getStr(NEWS_CACHE, "");
        return c.trim().isEmpty() ? 0 : c.trim().split("\n").length;
    }
    /** Daily fetch. Returns null when every request failed
     *  (keep old cache, retry later); otherwise the new cache
     *  text, possibly empty = no fresh headline (old deleted). */
    static final long NEWS_FETCH_DEADLINE_MS = 20000L;
    static boolean newsDeadlineExceeded(long startMs, long nowMs) {
        return nowMs - startMs >= NEWS_FETCH_DEADLINE_MS;
    }
    static String fetchNews(Context ctx, Store s, long nowMs) {
        List<Item> all = new ArrayList<>();
        boolean anyOk = false;
        int perKeyword = newsPerKeyword(s);
        long fetchStart = System.currentTimeMillis();
        for (String kw : keywords(s)) {
            if (newsDeadlineExceeded(fetchStart,
                    System.currentTimeMillis())) {
                DebugCounters.bcNewsDeadlineHits.incrementAndGet();
                DebugLog.log("BROADCAST",
                        "news fetch deadline 20s reached");
                break;
            }
            List<Item> pool = new ArrayList<>();
            List<Item> kept = new ArrayList<>();
            int stage = 0;
            for (String url : newsQueryUrls(kw)) {
                if (newsDeadlineExceeded(fetchStart,
                        System.currentTimeMillis())) {
                    DebugCounters.bcNewsDeadlineHits
                            .incrementAndGet();
                    break;
                }
                stage++;
                String xml = httpGet(url);
                if (xml.isEmpty()) {
                    DebugLog.log("BROADCAST", "news stage=" + stage
                            + " raw=0 filtered=" + pool.size()
                            + " kept=" + kept.size()
                            + "/" + perKeyword + " (request failed)");
                    continue;
                }
                anyOk = true;
                List<Item> raw = parseRssAll(xml, 40);
                int before = pool.size();
                pool.addAll(raw);
                kept = selectNews(pool, nowMs, perKeyword);
                DebugLog.log("BROADCAST", "news stage=" + stage
                        + " raw=" + raw.size()
                        + " filtered=" + pool.size()
                        + " kept=" + kept.size()
                        + "/" + perKeyword);
                if (kept.size() >= perKeyword) break;
                if (pool.size() == before && stage >= 3) {
                    // Broader stages adding nothing new: still
                    // try the alternate query forms (stages 4-6).
                }
            }
            all.addAll(kept);
        }
        if (!anyOk) return null;
        List<Item> fresh = selectNews(all, nowMs,
                Math.min(50, Math.max(1,
                        keywords(s).size() * perKeyword)));
        // Owner 2027-01-01: short AI 1-line summary instead
        // of the raw headline when a Gemini key is set.
        // No key / any failure = headline unchanged.
        fresh = summarizeNews(ctx, s, fresh);
        StringBuilder out = new StringBuilder();
        for (Item it : fresh) {
            if (out.length() > 0) out.append('\n');
            out.append(it.text.replace("|", " ")).append('|')
                    .append(it.link).append('|').append(it.pubMs)
                    .append('|').append(it.source.replace("|", " "));
        }
        return out.toString();
    }
    /** Fill the requested count: fresh (<=24h) newest+hottest
     *  first, then older dated headlines newest first (<=30d,
     *  age appended so the date is honest), undated never.
     *  Dedupe is exact-headline only: similar stories from
     *  different sources are NOT collapsed away. Pure. */
    static List<Item> selectNews(List<Item> in, long nowMs, int max) {
        List<Item> out = new ArrayList<>(freshNews(in, nowMs, max));
        if (out.size() >= max) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Item it : out) seen.add(normalizeHeadline(it.text));
        List<Item> older = new ArrayList<>();
        for (Item it : in) {
            if (it.pubMs <= 0) continue;
            long age = nowMs - it.pubMs;
            if (age <= 24L * 3600000L || age > 30L * 86400000L)
                continue;
            if (!seen.add(normalizeHeadline(it.text))) continue;
            older.add(it);
        }
        older.sort((a, b) -> Long.compare(b.pubMs, a.pubMs));
        for (Item it : older) {
            if (out.size() >= max) break;
            out.add(new Item("news",
                    stripLeadingEmoji(it.text)
                            .replaceAll(" \u00B7 [0-9]+d ago$", "")
                            + ageSuffix(it.pubMs, nowMs),
                    it.link, it.pubMs, it.source,
                    it.description));
        }
        return out;
    }
    /** Honest age for >24h headlines: " \u00B7 2d ago". Pure. */
    static String ageSuffix(long pubMs, long nowMs) {
        long days = Math.max(1, (nowMs - pubMs) / 86400000L);
        return " \u00B7 " + days + "d ago";
    }
    /** Fresh only (<=24h, dated), newest + hottest first:
     *  recency minus age, plus coverage bonus when the same
     *  story appears repeatedly / from several sources (hot).
     *  Deduped by normalized headline, newest copy kept. Pure. */
    static List<Item> freshNews(List<Item> in, long nowMs, int max) {
        java.util.Map<String, List<Item>> groups =
                new java.util.LinkedHashMap<>();
        for (Item it : in) {
            if (it.pubMs <= 0 || nowMs - it.pubMs > 24L * 3600000L)
                continue;
            String norm = normalizeHeadline(it.text);
            if (norm.isEmpty()) continue;
            List<Item> g = groups.get(norm);
            if (g == null) { g = new ArrayList<>(); groups.put(norm, g); }
            g.add(it);
        }
        List<Item> reps = new ArrayList<>();
        final java.util.Map<Item, Double> score =
                new java.util.IdentityHashMap<>();
        for (List<Item> g : groups.values()) {
            Item best = g.get(0);
            java.util.Set<String> sources = new java.util.HashSet<>();
            for (Item it : g) {
                if (it.pubMs > best.pubMs) best = it;
                if (!it.source.isEmpty())
                    sources.add(it.source.toLowerCase(Locale.US));
            }
            reps.add(best);
            score.put(best, hotScore(best, g.size(),
                    Math.max(1, sources.size()), nowMs));
        }
        reps.sort((a, b) -> {
            int c = Double.compare(score.get(b), score.get(a));
            return c != 0 ? c : Long.compare(b.pubMs, a.pubMs);
        });
        return reps.size() <= max ? reps
                : new ArrayList<>(reps.subList(0, Math.max(0, max)));
    }
    static String normalizeHeadline(String text) {
        return text.toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9 ]", "").replaceAll(" +", " ")
                .trim();
    }
    /** Hot score: age in minutes counts against, repeated /
     *  multi-source coverage counts for. Pure. */
    static double hotScore(Item it, int coverage, int sources,
                           long nowMs) {
        double ageMin = Math.max(0, nowMs - it.pubMs) / 60000.0;
        return -ageMin + Math.max(0, coverage - 1) * 45.0
                + Math.max(0, sources - 1) * 30.0;
    }
    static List<Item> parseRss(String xml, int max, long nowMs) {
        List<Item> out = new ArrayList<>();
        for (Item it : parseRssAll(xml, max)) {
            if (it.pubMs <= 0) continue;
            if (nowMs - it.pubMs > 24L * 3600000L) continue;
            out.add(it);
        }
        return out;
    }
    /** Every RSS item with a title, dated or not, any age:
     *  broadening stages decide what is fresh enough. Pure. */
    static List<Item> parseRssAll(String xml, int max) {
        List<Item> out = new ArrayList<>();
        if (xml == null) return out;
        Matcher items = P_RSS_ITEM.matcher(xml);
        while (items.find() && out.size() < max) {
            String body = items.group(1);
            String title = xmlTag(body, "title");
            String link = xmlTag(body, "link");
            long pub = parsePubDate(xmlTag(body, "pubDate"));
            if (title.isEmpty()) continue;
            String source = headlineSource(title);
            title = cleanHeadline(title);
            String description = cleanRssDescription(
                    xmlTag(body, "description"));
            if (!title.isEmpty())
                out.add(new Item("news", newsText(title),
                        link, pub, source, description));
        }
        return out;
    }
    /** RFC-822 RSS date -> epoch ms, 0 when unparseable. */
    static long parsePubDate(String v) {
        if (v == null || v.trim().isEmpty()) return 0;
        String[] patterns = {"EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm zzz"};
        for (String pat : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pat, Locale.US);
                f.setLenient(false);
                return f.parse(v.trim()).getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }
    static String xmlTag(String body, String tag) {
        Matcher m = XML_PATTERNS.computeIfAbsent(tag, t ->
                Pattern.compile("<" + t + ">(.*?)</" + t + ">",
                Pattern.DOTALL)).matcher(body);
        if (!m.find()) return "";
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[") && v.endsWith("]]>"))
            v = v.substring(9, v.length() - 3).trim();
        return unescapeXml(v);
    }
    static String unescapeXml(String v) {
        return v.replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'");
    }
    /** Google News titles end " - Source"; drop the source tail.
     *  Full headline kept (rolling display, no truncation). */
    static String headlineSource(String t) {
        int i = t.trim().lastIndexOf(" - ");
        return i > 20 ? t.trim().substring(i + 3).trim() : "";
    }
    /** Strip leading emoji/symbol clusters (incl. ZWJ
     *  sequences, variation selectors, repeated cached
     *  prefixes) so exactly one of ours can be added. Pure. */
    static String stripLeadingEmoji(String text) {
        if (text == null) return "";
        String t = text.trim();
        while (!t.isEmpty()) {
            int cp = t.codePointAt(0);
            boolean emoji = cp >= 0x1F000
                    || (cp >= 0x2600 && cp <= 0x27BF)
                    || cp == 0xFE0F || cp == 0x200D
                    || (cp >= 0x1F3FB && cp <= 0x1F3FF);
            if (!emoji) break;
            t = t.substring(Character.charCount(cp)).trim();
        }
        return t;
    }
    static String newsText(String title) {
        return stripLeadingEmoji(title);
    }
    /** One leading emoji per kind, as before (owner v1.10.7).
     *  Part of the item text: it rolls with the marquee and
     *  is never a fixed/stuck prefix. Pure. */
    static String emojiFor(String kind, String text) {
        if ("news".equals(kind)) return "\uD83D\uDCF0";
        if ("world".equals(kind) || "local".equals(kind))
            return "\uD83C\uDF89";
        if ("countday".equals(kind)) return "\uD83D\uDCC6";
        if ("word".equals(kind)) return "\uD83D\uDCD6";
        if ("calendar".equals(kind)) return "\uD83D\uDCC5";
        if ("conditions".equals(kind))
            return isRainText(text)
                    ? "\uD83C\uDF27" : "\uD83C\uDF24";
        return "";
    }
    static String withLeadingEmoji(String kind, String text) {
        String t = stripLeadingEmoji(text);
        if (t.isEmpty()) return t;
        String e = emojiFor(kind, t);
        return e.isEmpty() ? t : e + " " + t;
    }
    static String cleanHeadline(String t) {
        t = t.trim();
        int i = t.lastIndexOf(" - ");
        if (i > 20) t = t.substring(0, i).trim();
        return t;
    }

    // ---------- calendar ----------
    static final class CalInfo {
        final long id; final String name;
        CalInfo(long id, String name) { this.id = id; this.name = name; }
    }
    static List<CalInfo> calendars(Context ctx) {
        List<CalInfo> out = new ArrayList<>();
        if (!hasCalendarPermission(ctx)) return out;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    CalendarContract.Calendars.CONTENT_URI,
                    new String[]{CalendarContract.Calendars._ID,
                            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME},
                    null, null, null);
            while (c != null && c.moveToNext())
                out.add(new CalInfo(c.getLong(0),
                        c.getString(1) == null ? "Calendar" : c.getString(1)));
        } catch (Exception e) {
            DebugLog.error("broadcast calendars", e);
        } finally { if (c != null) c.close(); }
        return out;
    }
    static String nextCalendarEvent(Context ctx, Store s, long now) {
        if (!hasCalendarPermission(ctx)) return "";
        long calId = -1;
        try { calId = Long.parseLong(s.getStr("bc_calendar_id", "-1")); }
        catch (Exception ignored) {}
        Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        android.content.ContentUris.appendId(b, now);
        android.content.ContentUris.appendId(b, now + 7L * 86400000L);
        String sel = calId >= 0
                ? CalendarContract.Instances.CALENDAR_ID + "=" + calId : null;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(b.build(),
                    new String[]{CalendarContract.Instances.TITLE,
                            CalendarContract.Instances.BEGIN},
                    sel, null, CalendarContract.Instances.BEGIN + " ASC");
            if (c != null && c.moveToFirst()) {
                String title = c.getString(0);
                long begin = c.getLong(1);
                if (title == null || title.trim().isEmpty())
                    title = "Event";
                return title.trim() + " \u00B7 "
                        + eventWhen(begin, now);
            }
        } catch (Exception e) {
            DebugLog.error("broadcast calendar", e);
        } finally { if (c != null) c.close(); }
        return "";
    }
    static String eventWhen(long begin, long now) {
        Calendar a = Calendar.getInstance(); a.setTimeInMillis(now);
        long days = daysUntil(a,
                yearOf(begin), monthOf(begin), dayOf(begin));
        String time = new SimpleDateFormat("h:mm a", Locale.US)
                .format(new java.util.Date(begin));
        if (days == 0) return "Today " + time;
        if (days == 1) return "Tomorrow " + time;
        return new SimpleDateFormat("EEE d MMM", Locale.US)
                .format(new java.util.Date(begin)) + " " + time;
    }
    private static int yearOf(long ms) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(ms);
        return c.get(Calendar.YEAR);
    }
    private static int monthOf(long ms) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(ms);
        return c.get(Calendar.MONTH) + 1;
    }
    private static int dayOf(long ms) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(ms);
        return c.get(Calendar.DAY_OF_MONTH);
    }



    // ---------- Method 2: article context for Gemini ----------
    static final int ARTICLE_MAX_CHARS = 2500;
    static final int ARTICLE_MIN_CHARS = 120;
    static final long ARTICLE_BUDGET_MS = 25000L;
    /** RSS <description> -> plain snippet. Pure. */
    static String cleanRssDescription(String raw) {
        if (raw == null) return "";
        // Feeds escape the HTML itself (&lt;p&gt; in CDATA)
        // as often as embedding it: decode first, then strip.
        String t = stripHtml(decodeHtmlEntities(raw));
        return t.length() > 1000 ? t.substring(0, 1000).trim() : t;
    }
    /** HTML -> readable text: drop script/style/nav/footer/
     *  header/aside/form/noscript/svg, prefer <article> then
     *  <p> text, decode entities, collapse space, cap chars.
     *  Garbage/empty in = empty out. Pure. */
    static String extractArticleText(String html) {
        if (html == null || html.trim().isEmpty()) return "";
        String h = html.replaceAll("(?s)<!--.*?-->", " ");
        for (String tag : new String[]{"script", "style", "nav",
                "footer", "header", "aside", "form", "noscript",
                "svg", "iframe", "button", "select", "textarea"})
            h = h.replaceAll("(?is)<" + tag + "\\b[^>]*>.*?</"
                    + tag + "\\s*>", " ");
        String body = joinTagText(h, "article");
        if (body.length() < ARTICLE_MIN_CHARS)
            body = joinTagText(h, "p");
        if (body.length() < ARTICLE_MIN_CHARS) body = stripHtml(h);
        if (body.length() > ARTICLE_MAX_CHARS)
            body = body.substring(0, ARTICLE_MAX_CHARS).trim();
        return body;
    }
    private static String joinTagText(String html, String tag) {
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("(?is)<" + tag
                + "\\b[^>]*>(.*?)</" + tag + "\\s*>")
                .matcher(html);
        while (m.find()) {
            String t = stripHtml(m.group(1));
            if (t.length() < 40) continue; // captions/boilerplate
            if (sb.length() > 0) sb.append(' ');
            sb.append(t);
            if (sb.length() >= ARTICLE_MAX_CHARS) break;
        }
        return sb.toString().trim();
    }
    /** Tags out, entities decoded, whitespace collapsed. Pure. */
    static String stripHtml(String html) {
        if (html == null) return "";
        String t = html.replaceAll("(?i)<br\\s*/?>", " ")
                .replaceAll("(?i)</(p|div|li|h[1-6]|tr)>", " ")
                .replaceAll("<[^>]+>", " ");
        t = decodeHtmlEntities(t);
        return t.replaceAll("\\s+", " ").trim();
    }
    static String decodeHtmlEntities(String t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile(
                "&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").matcher(t);
        int last = 0;
        while (m.find()) {
            sb.append(t, last, m.start());
            String e = m.group(1);
            String rep = null;
            try {
                if (e.startsWith("#x") || e.startsWith("#X"))
                    rep = new String(Character.toChars(
                            Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#"))
                    rep = new String(Character.toChars(
                            Integer.parseInt(e.substring(1))));
            } catch (Exception ignored) {}
            if (rep == null) {
                switch (e.toLowerCase(Locale.US)) {
                    case "amp": rep = "&"; break;
                    case "lt": rep = "<"; break;
                    case "gt": rep = ">"; break;
                    case "quot": rep = "\""; break;
                    case "apos": case "#39": rep = "'"; break;
                    case "nbsp": rep = " "; break;
                    case "hellip": rep = "\u2026"; break;
                    case "mdash": rep = "\u2014"; break;
                    case "ndash": rep = "\u2013"; break;
                    case "rsquo": case "lsquo": rep = "'"; break;
                    case "rdquo": case "ldquo": rep = "\""; break;
                    default: rep = " "; break;
                }
            }
            sb.append(rep);
            last = m.end();
        }
        sb.append(t.substring(last));
        return sb.toString();
    }
    /** Fallback chain kind: article -> rss -> headline. Pure. */
    static String summarySourceKind(String article, String rss,
                                    String headline) {
        if (article != null
                && article.trim().length() >= ARTICLE_MIN_CHARS)
            return "article";
        if (rss != null && !rss.trim().isEmpty()
                && !normalizeHeadline(rss)
                        .equals(normalizeHeadline(
                                headline == null ? "" : headline)))
            return "rss";
        return "headline";
    }
    static String summaryContext(String article, String rss,
                                 String headline) {
        String kind = summarySourceKind(article, rss, headline);
        if ("article".equals(kind)) return article.trim();
        if ("rss".equals(kind)) return rss.trim();
        return headline == null ? "" : headline;
    }
    /** One clean log line fragment: no CR/LF, capped. Pure.
     *  Never used on the API key or the article body. */
    static String clipForLog(String text, int max) {
        if (text == null) return "";
        String t = text.replace('\n', ' ').replace('\r', ' ')
                .replaceAll("\\s+", " ").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
    static boolean isHttpLink(String link) {
        if (link == null) return false;
        String l = link.trim().toLowerCase(Locale.US);
        return l.startsWith("http://") || l.startsWith("https://");
    }
    /** Fetch one article page and extract readable text.
     *  http/https only (redirects re-validated), short
     *  timeouts, bounded read. "" on ANY failure -- summary
     *  context must never block news. Background only. */
    static String fetchArticleText(String link, long deadlineMs) {
        String url = link == null ? "" : link.trim();
        for (int hop = 0; hop <= 5; hop++) {
            if (!isHttpLink(url)
                    || System.currentTimeMillis() >= deadlineMs)
                return "";
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(4000);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android) "
                        + "ModernOverlayInfo-NewUI/"
                        + Changelog.CURRENT_VERSION);
                conn.setRequestProperty("Accept",
                        "text/html,application/xhtml+xml");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty())
                        return "";
                    url = new URL(new URL(url), loc.trim())
                            .toString();
                    continue;
                }
                if (code != 200) return "";
                String type = conn.getContentType();
                if (type != null) {
                    String lt = type.toLowerCase(Locale.US);
                    if (!lt.contains("html")
                            && !lt.contains("text/plain")
                            && !lt.contains("xhtml"))
                        return "";
                }
                StringBuilder sb = new StringBuilder();
                try (InputStream in = conn.getInputStream();
                     BufferedReader r = new BufferedReader(
                             new InputStreamReader(in,
                                     StandardCharsets.UTF_8))) {
                    char[] buf = new char[8192];
                    int n;
                    while ((n = r.read(buf)) > 0) {
                        sb.append(buf, 0, n);
                        if (sb.length() > 512 * 1024) break;
                        if (System.currentTimeMillis()
                                >= deadlineMs) break;
                    }
                }
                return extractArticleText(sb.toString());
            } catch (Exception e) {
                return "";
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return "";
    }

    // ---------- Gemini 1-line news summary (owner key) ----------
    /** Free-tier Flash-Lite model (AI Studio). One batched
     *  request per daily news fetch, not one per headline.
     *  gemini-2.5-flash was retired for new users (owner log
     *  2027-01-01: http=404); Google's named replacement is
     *  gemini-3.5-flash-lite. */
    static final String GEMINI_MODEL = "gemini-3.5-flash-lite";
    static final int SUMMARY_MAX_WORDS = 20;
    /** Prompt: numbered headlines in, numbered short
     *  summaries out, same language, no extra text. Pure. */
    static String geminiPrompt(List<String> headlines) {
        return geminiPrompt(headlines, headlines);
    }
    /** Numbered items with optional article/snippet context
     *  in, numbered short summaries out. Pure. */
    static String geminiPrompt(List<String> headlines,
                               List<String> contexts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Summarize each numbered news item below ")
          .append("in ONE informative line, maximum ")
          .append(SUMMARY_MAX_WORDS)
          .append(" words, same language as the headline. ")
          .append("When article or snippet context is ")
          .append("given, extract the key fact, finding, ")
          .append("number, reason, or outcome from that ")
          .append("context text. Do NOT simply rephrase ")
          .append("or repeat the headline. Only when no ")
          .append("article or snippet context is present, ")
          .append("condense the headline instead. Keep key ")
          .append("names and numbers. Reply with ONLY ")
          .append("numbered lines like \"1. summary\", one ")
          .append("per item, no extra text.\n");
        for (int i = 0; i < headlines.size(); i++) {
            String head = headlines.get(i).replace("\n", " ");
            sb.append(i + 1).append(". Headline: ")
              .append(head).append("\n");
            String ctx = contexts != null && i < contexts.size()
                    ? contexts.get(i) : "";
            if (ctx != null && !ctx.trim().isEmpty()
                    && !ctx.trim().equals(head.trim()))
                sb.append("Context: ")
                  .append(ctx.replace("\n", " ").trim())
                  .append("\n");
        }
        return sb.toString();
    }
    /** Clean one summary line: strip numbering/bullets/quotes,
     *  collapse space, cap words. Empty when unusable. Pure. */
    static String cleanSummary(String line) {
        if (line == null) return "";
        String t = line.trim()
                .replaceAll("^\\d+\\s*[.)\\-:]\\s*", "")
                .replaceAll("^[\\-*\\u2022]\\s*", "")
                .trim();
        if (t.length() >= 2 && t.startsWith("\"")
                && t.endsWith("\""))
            t = t.substring(1, t.length() - 1).trim();
        t = stripLeadingEmoji(t.replaceAll("\\s+", " ")).trim();
        if (t.isEmpty()) return "";
        String[] words = t.split(" ");
        if (words.length > SUMMARY_MAX_WORDS) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < SUMMARY_MAX_WORDS; i++) {
                if (i > 0) sb.append(' ');
                sb.append(words[i]);
            }
            t = sb.toString();
        }
        return t.replace("|", " ").trim();
    }
    /** Model reply text -> summaries aligned by number.
     *  Missing/unparseable entries stay empty (caller falls
     *  back to that headline). Pure. */
    static List<String> parseGeminiSummaries(String reply,
                                             int count) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add("");
        if (reply == null) return out;
        for (String line : reply.split("\n")) {
            java.util.regex.Matcher m = Pattern.compile(
                    "^\\s*(\\d+)\\s*[.)\\-:]\\s*(.*)$")
                    .matcher(line);
            if (!m.matches()) continue;
            int idx;
            try { idx = Integer.parseInt(m.group(1)) - 1; }
            catch (Exception e) { continue; }
            if (idx < 0 || idx >= count) continue;
            String clean = cleanSummary(m.group(2));
            if (!clean.isEmpty()) out.set(idx, clean);
        }
        return out;
    }
    /** generateContent response JSON -> reply text, "" on
     *  any shape mismatch / error body. Pure. */
    @SuppressWarnings("unchecked")
    static String geminiReplyText(String json) {
        try {
            java.util.Map<String, Object> root =
                    JsonTree.parseObject(json);
            Object cands = root.get("candidates");
            if (!(cands instanceof List)
                    || ((List<Object>) cands).isEmpty())
                return "";
            Object first = ((List<Object>) cands).get(0);
            if (!(first instanceof java.util.Map)) return "";
            Object content = ((java.util.Map<String, Object>)
                    first).get("content");
            if (!(content instanceof java.util.Map)) return "";
            Object parts = ((java.util.Map<String, Object>)
                    content).get("parts");
            if (!(parts instanceof List)) return "";
            StringBuilder sb = new StringBuilder();
            for (Object part : (List<Object>) parts) {
                if (part instanceof java.util.Map) {
                    Object text = ((java.util.Map<String, Object>)
                            part).get("text");
                    if (text instanceof String)
                        sb.append((String) text);
                }
            }
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }
    /** Request body JSON for generateContent. Pure; the key
     *  travels in the x-goog-api-key header, never in the
     *  URL/body/log. */
    static String geminiRequestJson(List<String> headlines) {
        return geminiRequestJson(headlines, headlines);
    }
    static String geminiRequestJson(List<String> headlines,
                                    List<String> contexts) {
        java.util.Map<String, Object> part =
                new java.util.LinkedHashMap<>();
        part.put("text", geminiPrompt(headlines, contexts));
        java.util.Map<String, Object> content =
                new java.util.LinkedHashMap<>();
        content.put("parts",
                java.util.Collections.singletonList(part));
        java.util.Map<String, Object> gen =
                new java.util.LinkedHashMap<>();
        gen.put("maxOutputTokens", 4096L);
        java.util.Map<String, Object> think =
                new java.util.LinkedHashMap<>();
        // Gemini 3.x: thinkingLevel replaces thinkingBudget
        // (budget 0 is a 400 on Flash-Lite); MINIMAL is the
        // lowest level this model supports.
        think.put("thinkingLevel", "MINIMAL");
        gen.put("thinkingConfig", think);
        java.util.Map<String, Object> root =
                new java.util.LinkedHashMap<>();
        root.put("contents",
                java.util.Collections.singletonList(content));
        root.put("generationConfig", gen);
        return JsonTree.write(root);
    }
    /** Replace headline text with short summaries when a key
     *  is set. Age suffix (" · 2d ago") is kept. ANY failure
     *  (no key, network, quota, bad reply) returns the
     *  headlines unchanged -- summary never blocks news.
     *  Background thread only (called from fetchNews). */
    static List<Item> summarizeNews(Context ctx, Store s,
                                    List<Item> items) {
        String key = geminiKey(s);
        if (key.isEmpty() || items.isEmpty()
                || !masterOn(s) || !contentOn(s, "news")
                || ctx == null || isOffline(ctx))
            return items;
        try {
            List<String> headlines = new ArrayList<>();
            List<String> suffixes = new ArrayList<>();
            for (Item it : items) {
                String t = stripLeadingEmoji(it.text);
                String suffix = "";
                java.util.regex.Matcher m = Pattern.compile(
                        "^(.*)( \u00B7 [0-9]+d ago)$").matcher(t);
                if (m.matches()) {
                    t = m.group(1); suffix = m.group(2);
                }
                headlines.add(t);
                suffixes.add(suffix);
            }
            // Method 2: article body when reachable, else RSS
            // description, else headline. Bounded total budget;
            // remaining items fall back, news never blocks.
            List<String> contexts = new ArrayList<>();
            List<String> sources = new ArrayList<>();
            long deadline = System.currentTimeMillis()
                    + ARTICLE_BUDGET_MS;
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                String article = "";
                if (System.currentTimeMillis() < deadline)
                    article = fetchArticleText(it.link, deadline);
                sources.add(summarySourceKind(article,
                        it.description, headlines.get(i)));
                contexts.add(summaryContext(article,
                        it.description, headlines.get(i)));
            }
            String reply = httpPostJson(
                    "https://generativelanguage.googleapis.com"
                    + "/v1beta/models/" + GEMINI_MODEL
                    + ":generateContent",
                    geminiRequestJson(headlines, contexts), key);
            List<String> summaries = parseGeminiSummaries(
                    geminiReplyText(reply), items.size());
            List<Item> out = new ArrayList<>();
            int applied = 0;
            for (int i = 0; i < items.size(); i++) {
                Item it = items.get(i);
                String sum = summaries.get(i);
                if (sum.isEmpty()) { out.add(it); continue; }
                applied++;
                if (DebugLog.enabled())
                    DebugLog.log("BROADCAST", "news summary ["
                            + (i + 1) + "/" + items.size() + "]"
                            + " src=" + sources.get(i)
                            + " orig=\""
                            + clipForLog(headlines.get(i), 140) + "\""
                            + " gemini=\"" + clipForLog(sum, 140)
                            + "\"");
                out.add(new Item(it.kind,
                        sum + suffixes.get(i),
                        it.link, it.pubMs, it.source,
                        it.description));
            }
            DebugLog.log("BROADCAST", "news summary gemini"
                    + " applied=" + applied + "/"
                    + items.size());
            return applied > 0 ? out : items;
        } catch (Throwable t) {
            DebugLog.error("broadcast gemini summary", t);
            return items;
        }
    }
    /** Error body -> one short log line: status + message,
     *  key stripped if it ever appears, capped. Pure. */
    static String geminiErrorSummary(String json, String apiKey) {
        String out = "";
        try {
            java.util.Map<String, Object> root =
                    JsonTree.parseObject(json);
            Object err = root.get("error");
            if (err instanceof java.util.Map) {
                java.util.Map<?, ?> e = (java.util.Map<?, ?>) err;
                Object status = e.get("status");
                Object msg = e.get("message");
                out = (status instanceof String ? status + " " : "")
                        + (msg instanceof String ? msg : "");
            }
        } catch (Throwable ignored) {}
        if (out.trim().isEmpty())
            out = json == null ? "" : json;
        out = out.replaceAll("\\s+", " ").trim();
        if (apiKey != null && !apiKey.isEmpty())
            out = out.replace(apiKey, "[redacted]");
        return out.length() > 300 ? out.substring(0, 300) : out;
    }
    /** POST JSON with the Gemini key header. Returns body on
     *  HTTP 200, "" otherwise. Key is never logged; a non-200
     *  logs the redacted error status/message so a retired
     *  model / bad key is diagnosable from the debug log. */
    static String httpPostJson(String url, String body,
                               String apiKey) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/json");
            conn.setRequestProperty("x-goog-api-key", apiKey);
            conn.setRequestProperty("User-Agent",
                    "ModernOverlayInfo-NewUI/"
                    + Changelog.CURRENT_VERSION);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (java.io.OutputStream os =
                    conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = "";
                try (InputStream ein = conn.getErrorStream()) {
                    if (ein != null) {
                        byte[] buf = new byte[4096];
                        int n = ein.read(buf);
                        if (n > 0) errBody = new String(buf, 0, n,
                                StandardCharsets.UTF_8);
                    }
                } catch (Exception ignored) {}
                DebugLog.log("BROADCAST",
                        "news summary gemini http=" + code
                        + " model=" + GEMINI_MODEL + " "
                        + geminiErrorSummary(errBody, apiKey));
                return "";
            }
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream();
                 BufferedReader r = new BufferedReader(
                         new InputStreamReader(in,
                                 StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > 256 * 1024) break;
                }
            }
            return sb.toString();
        } catch (Exception e) {
            DebugLog.error("broadcast gemini http", e);
            return "";
        } finally { if (conn != null) conn.disconnect(); }
    }

    // ---------- http ----------
    static String httpGet(String url) {
        if (url == null || url.isEmpty()) return "";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent",
                    "ModernOverlayInfo-NewUI/" + Changelog.CURRENT_VERSION);
            if (conn.getResponseCode() != 200) return "";
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream();
                 BufferedReader r = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > 512 * 1024) break;
                }
            }
            return sb.toString();
        } catch (Exception e) {
            DebugLog.error("broadcast http", e);
            return "";
        } finally { if (conn != null) conn.disconnect(); }
    }
}
