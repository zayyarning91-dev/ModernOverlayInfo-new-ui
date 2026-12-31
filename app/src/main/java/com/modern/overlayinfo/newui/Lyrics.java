package com.modern.overlayinfo.newui;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.text.style.MetricAffectingSpan;
import android.text.TextPaint;
import android.graphics.Typeface;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lyrics engine v1.7.5 (matching: cleaned metadata, query
 *  variants, candidate scoring, manual pick, diagnostics): syllable/word/line/plain sources tried in
 *  the user's order (reference order by default), word-by-word
 *  highlight, romanization, translation, timing trims.
 *  Real public clients: Better Lyrics API (TTML syllable, QQ QRC
 *  word, KuGou line), Unison (no key; credit shown in settings),
 *  BiniLyrics (TTML), NetEase (YRC word + LRC + translation/roman
 *  tracks), LRCLib, Musixmatch (user key). Sources with no usable
 *  public endpoint are listed honestly and skipped, never faked.
 *  Network only when the lyrics label is shown and the song or
 *  relevant settings change. Keys stay on-device, never exported. */
final class Lyrics {
    static final int TIER_PLAIN = 0, TIER_LINE = 1, TIER_WORD = 2,
            TIER_SYLLABLE = 3;
    static String tierName(int t) {
        return t == 3 ? "syllable" : t == 2 ? "word" : t == 1 ? "line"
                : "plain";
    }
    static final class Provider {
        final String id, name, note; final boolean needsKey, usable,
                optionalKey; final int tier;
        Provider(String id, String name, int tier, boolean needsKey,
                 boolean optionalKey, boolean usable, String note) {
            this.id = id; this.name = name; this.tier = tier;
            this.needsKey = needsKey; this.optionalKey = optionalKey;
            this.usable = usable; this.note = note;
        }
    }
    // Reference order (user photos 2026-12-26) + Musixmatch at the end.
    static final List<Provider> PROVIDERS = Arrays.asList(
            new Provider("bl_syllable", "Better Lyrics", TIER_SYLLABLE,
                    false, true, true, "TTML syllable · API key needed for uncached songs"),
            new Provider("unison_syllable", "Unison", TIER_SYLLABLE,
                    false, false, true, "Community TTML · lyrics from Unison"),
            new Provider("bini_syllable", "BiniLyrics", TIER_SYLLABLE,
                    false, false, true, "TTML syllable · no key"),
            new Provider("unison_word", "Unison", TIER_WORD,
                    false, false, true, "Community word timing · lyrics from Unison"),
            new Provider("qq_word", "QQ Music (Portato)", TIER_WORD,
                    false, true, true, "QRC word · Better Lyrics key for uncached"),
            new Provider("netease_word", "NetEase Cloud Music", TIER_WORD,
                    false, false, true, "YRC word timing · no key"),
            new Provider("bl_line", "Better Lyrics", TIER_LINE,
                    false, true, true, "TTML line · API key needed for uncached songs"),
            new Provider("unison_line", "Unison", TIER_LINE,
                    false, false, true, "Community line timing · lyrics from Unison"),
            new Provider("bini_line", "BiniLyrics", TIER_LINE,
                    false, false, true, "TTML line timing · no key"),
            new Provider("lrclib_line", "LRCLib", TIER_LINE,
                    false, false, true, "Synced LRC · no key"),
            new Provider("kugou_line", "KuGou (Legato)", TIER_LINE,
                    false, true, true, "Line LRC · Better Lyrics key for uncached"),
            new Provider("netease_line", "NetEase Cloud Music", TIER_LINE,
                    false, false, true, "Synced LRC · no key"),
            new Provider("original_line", "Timed from the original", TIER_LINE,
                    false, false, false,
                    "Not available: needs the original track timing source"),
            new Provider("unison_plain", "Unison", TIER_PLAIN,
                    false, false, true, "Community plain · lyrics from Unison"),
            new Provider("lrclib_plain", "LRCLib", TIER_PLAIN,
                    false, false, true, "Plain lyrics · no key"),
            new Provider("netease_plain", "NetEase Cloud Music", TIER_PLAIN,
                    false, false, true, "Plain from LRC · no key"),
            new Provider("youtube_plain", "YouTube Music", TIER_PLAIN,
                    false, false, false,
                    "No official lyrics API · not available"),
            new Provider("musixmatch_line", "Musixmatch", TIER_LINE,
                    true, false, true, "Synced/plain · API key required"));
    static Provider provider(String id) {
        for (Provider p : PROVIDERS) if (p.id.equals(id)) return p;
        return null;
    }
    /** "BiniLyrics \u00b7 syllable" \u2014 provider + lyric type,
     *  shown in the overlay intro and the lyric notification. */
    static String providerTypeLabel(String id) {
        Provider p = provider(id == null ? "" : id);
        if (p == null) return id == null ? "" : id;
        return p.name + " \u00b7 " + tierName(p.tier);
    }
    /** Provider + ACTUAL delivered tier (a syllable source that
     *  returned word/line timing is labelled word/line). */
    static String providerTypeLabel(String id, int deliveredTier) {
        Provider p = provider(id == null ? "" : id);
        if (p == null) return id == null ? "" : id;
        int t = deliveredTier >= 0 ? Math.min(deliveredTier, p.tier)
                : p.tier;
        return p.name + " \u00b7 " + tierName(t);
    }
    static List<String> defaultOrder() {
        List<String> out = new ArrayList<>();
        for (Provider p : PROVIDERS) out.add(p.id);
        return out;
    }
    static List<String> sanitizeOrder(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in != null) for (String id : in)
            if (provider(id) != null && !out.contains(id)) out.add(id);
        for (Provider p : PROVIDERS) if (!out.contains(p.id)) out.add(p.id);
        return out;
    }
    static List<String> order(Store store) {
        String raw = store.getStr("lyrics_source_order", "");
        return sanitizeOrder(raw.isEmpty() ? null
                : Arrays.asList(raw.split(",")));
    }
    static void setOrder(Store store, List<String> ids) {
        store.putStr("lyrics_source_order",
                String.join(",", sanitizeOrder(ids)));
    }
    static boolean enabled(Store store, String id) {
        return store.getBool("lyrics_source_on_" + id, true);
    }
    /** Master lyric service switch (v1.8.1, QS tile + Settings).
     *  OFF = zero lyric work: no media-session reads, no network,
     *  no fast tick, no cache pruning, no lyric notification. */
    static final String MASTER_KEY = "lyrics_master_on";
    static boolean masterOn(Store store) {
        return store == null || store.getBool(MASTER_KEY, true);
    }
    static boolean masterOn(Context ctx) {
        try {
            return ctx == null || ctx.getSharedPreferences(
                    "modern_overlay_info", Context.MODE_PRIVATE)
                    .getBoolean(MASTER_KEY, true);
        } catch (Throwable t) { return true; }
    }
    /** Pure gate used by every lyric entry point. */
    static boolean lyricWorkAllowed(boolean masterOn, boolean labelShown) {
        return masterOn && labelShown;
    }
    /** Apply the saved master state: OFF unbinds the notification
     *  listener (media sessions unread), drops in-memory lyric
     *  state and removes the lyric notification; ON rebinds.
     *  The overlay tick then hides/shows the label. Other labels
     *  are never touched. */
    static void applyMasterState(Context ctx, Store store) {
        boolean on = masterOn(store);
        if (!on) {
            activeSongCached = false;
            synchronized (Lyrics.class) {
                currentKey = ""; currentParsed = null;
                currentProvider = ""; currentTier = -1; fetchingKey = "";
                clearIntroLocked();
            }
            memoClear();
            cancelCurrentFetch();
            shutdownMediaCache(ctx);
            LyricsListenerService.unbind();
        } else {
            LyricsListenerService.rebind(ctx);
        }
        LyricsTileService.requestUpdate(ctx);
        OverlayService.lyricsMasterChanged();
    }
    static void setMasterOn(Context ctx, Store store, boolean on) {
        // Commit (not apply) BEFORE requestListeningState inside
        // applyMasterState, so the tile service SystemUI binds
        // reads the new value even in a fresh process (v1.9.2).
        store.putBoolCommit(MASTER_KEY, on);
        applyMasterState(ctx, store);
        DebugLog.log("LYRICS", "master " + (on ? "ON" : "OFF"));
    }
    /** Background/onTrimMemory trim (v1.9.1, 85MB PSS report):
     *  candidate/exact memo (parsed lyric bodies), diagnostics and
     *  cooldowns are dropped; the currently displaying lyric is
     *  kept only when keepCurrent (overlay lyric visible), else
     *  current parsed/intro/media cache go too. Disk cache and
     *  overrides are untouched, so nothing is lost. */
    static void trimMemory(Context ctx, boolean aggressive,
                           boolean keepCurrent) {
        memoClear();
        synchronized (lastAttempts) {
            while (lastAttempts.size() > (aggressive ? 0 : 20))
                lastAttempts.remove(0);
        }
        synchronized (providerCooldownUntil) {
            long now = System.currentTimeMillis();
            providerCooldownUntil.values().removeIf(until -> until <= now);
            if (aggressive) providerCooldownUntil.clear();
        }
        if (aggressive) {
            synchronized (sensitiveStrings) {
                while (sensitiveStrings.size() > 40) {
                    java.util.Iterator<String> it =
                            sensitiveStrings.iterator();
                    it.next(); it.remove();
                }
            }
            synchronized (wrongExcluded) {
                if (!keepCurrent) wrongExcluded.clear();
            }
        }
        if (!keepCurrent) {
            synchronized (Lyrics.class) {
                currentKey = ""; currentParsed = null;
                currentProvider = ""; currentTier = -1;
                fetchingKey = ""; clearIntroLocked();
            }
            shutdownMediaCache(ctx);
        }
    }
    /** Selected syllable/word animation; migrates the old
     *  word-highlight toggle when no selection was saved yet. */
    static String syllableAnim(Store store) {
        String v = store.getStr("lyrics_syllable_anim", "");
        if (v.isEmpty()) return LyricAnimations.syllableDefault(
                store.getBool("lyrics_word_highlight", true));
        return LyricAnimations.normalize(v, true);
    }
    static String textAnim(Store store) {
        String v = store.getStr("lyrics_text_anim", "");
        if (v.isEmpty()) return LyricAnimations.textDefault(
                store.getBool("lyrics_typewriter", true));
        return LyricAnimations.normalize(v, false);
    }
    static void setSyllableAnim(Store store, String type) {
        String t = LyricAnimations.normalize(type, true);
        store.putStr("lyrics_syllable_anim", t);
        store.putBool("lyrics_word_highlight",
                !LyricAnimations.NONE.equals(t));
    }
    static void setTextAnim(Store store, String type) {
        String t = LyricAnimations.normalize(type, false);
        store.putStr("lyrics_text_anim", t);
        store.putBool("lyrics_typewriter",
                LyricAnimations.TYPEWRITER.equals(t));
    }
    static String apiKey(Store store, String id) {
        // Shared keys: all Better Lyrics tiers share one key field.
        if (id.startsWith("bl_") || id.equals("qq_word")
                || id.equals("kugou_line"))
            return store.getStr("lyrics_key_betterlyrics", "");
        if (id.startsWith("musixmatch"))
            return store.getStr("lyrics_key_musixmatch", "");
        return store.getStr("lyrics_key_" + id, "");
    }
    static void setApiKey(Store store, String id, String key) {
        if (id.startsWith("bl_") || id.equals("qq_word")
                || id.equals("kugou_line"))
            store.putStr("lyrics_key_betterlyrics", key);
        else if (id.startsWith("musixmatch"))
            store.putStr("lyrics_key_musixmatch", key);
        else store.putStr("lyrics_key_" + id, key);
    }
    /** Masked key state for the key dialog (Phase 3): the saved
     *  secret is never shown or prefilled, only whether one is set.
     *  Pure/testable. */
    static String maskedKeyState(String key) {
        return key == null || key.trim().isEmpty()
                ? "No key set" : "Key set \u2713";
    }
    /** Save decision for the key dialog: empty input keeps the
     *  existing key (Clear is the explicit way to remove it);
     *  non-empty replaces it. Pure/testable. */
    static String resolveKeySave(String existing, String entered) {
        String e = entered == null ? "" : entered.trim();
        return e.isEmpty() ? (existing == null ? "" : existing) : e;
    }
    static String statusText(Store store, Provider p) {
        if (!p.usable) return p.note;
        if (p.needsKey && apiKey(store, p.id).isEmpty())
            return "Needs API key · tap Key";
        return p.note;
    }
    /** Settings fingerprint: changing sources/roman/translation
     *  refetches instead of serving a stale cached track. Pure-ish. */
    static String fingerprint(Store store) {
        StringBuilder sb = new StringBuilder();
        for (String id : order(store))
            if (enabled(store, id)) sb.append(id).append(',');
        sb.append('|').append(store.getBool("lyrics_romanization", false))
          .append('|').append(store.getBool("lyrics_translation", false))
          .append('|').append(store.getStr("lyrics_translate_lang", "en"))
          .append('|').append(store.getBool("lyrics_google_translate", false))
          .append("|m").append(LyricMatch.MATCHER_VERSION);
        return Integer.toHexString(sb.toString().hashCode());
    }

    // ---------- model + parsers (pure, tested) ----------
    static final class Part {
        final String text; final long startMs, endMs;
        Part(String text, long s, long e) {
            this.text = text; startMs = s; endMs = e;
        }
    }
    static final class Line {
        final long atMs; long endMs; final String text;
        final List<Part> parts = new ArrayList<>();
        String roman = "", trans = "";
        Line(long atMs, String text) { this.atMs = atMs; this.text = text; }
        Line(long atMs, long endMs, String text) {
            this.atMs = atMs; this.endMs = endMs; this.text = text;
        }
    }
    static final class Parsed {
        final List<Line> lines = new ArrayList<>();
        String plain = ""; int tier = TIER_PLAIN;
        String provider = "";
        int matchScore = -1, sourceTier = -1;
        String matchInfo = "", matchTitle = "", matchArtist = "",
                matchAlbum = "";
        long matchDurationMs = 0;
        /** True when the match score was assumed (provider gave no
         *  title/artist metadata): deferred behind real matches. */
        boolean matchAssumed = false;
        String matchRef = "";
        String detectedLang = ""; boolean transSkipped = false;
        boolean hasParts() {
            for (Line l : lines) if (!l.parts.isEmpty()) return true;
            return false;
        }
        void finishTier() {
            if (lines.isEmpty()) tier = TIER_PLAIN;
            else tier = hasParts() ? TIER_WORD : TIER_LINE;
        }
    }
    // Parsers live in LyricsParser (Phase 6); delegates keep API.
    static List<Line> parseLrc(String lrc) { return LyricsParser.parseLrc(lrc); }
    static long ttmlTimeMs(String v) { return LyricsParser.ttmlTimeMs(v); }
    static String decodeXml(String s) { return LyricsParser.decodeXml(s); }
    static Parsed parseTtml(String xml) { return LyricsParser.parseTtml(xml); }
    static Parsed parseYrc(String yrc) { return LyricsParser.parseYrc(yrc); }
    static Parsed parseQrc(String qrc) { return LyricsParser.parseQrc(qrc); }
    static Parsed parseKrc(String krc) { return LyricsParser.parseKrc(krc); }
    static Parsed parseAny(String format, String raw) {
        return LyricsParser.parseAny(format, raw);
    }
    static String lineAt(List<Line> lines, long positionMs, long offsetMs) {
        Line l = lineObjAt(lines, positionMs, offsetMs);
        return l == null ? "" : l.text;
    }
    /** Index of the line active at positionMs, or -1. Binary
     *  search: this runs several times per lyrics frame and a
     *  long song has hundreds of lines (was a linear scan). */
    static int lineIndexAt(List<Line> lines, long positionMs,
            long offsetMs) {
        if (lines == null || lines.isEmpty()) return -1;
        long pos = positionMs + offsetMs;
        int lo = 0, hi = lines.size() - 1, cur = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).atMs <= pos) { cur = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        return cur;
    }
    static Line lineObjAt(List<Line> lines, long positionMs, long offsetMs) {
        int i = lineIndexAt(lines, positionMs, offsetMs);
        return i < 0 ? null : lines.get(i);
    }
    static String plainLineAt(String plain, long positionMs, long durationMs) {
        if (plain == null || plain.trim().isEmpty()) return "";
        List<String> lines = new ArrayList<>();
        for (String s : plain.split("\\r?\\n"))
            if (!s.trim().isEmpty()) lines.add(s.trim());
        if (lines.isEmpty()) return "";
        if (durationMs <= 0 || positionMs <= 0) return lines.get(0);
        int idx = (int) Math.min(lines.size() - 1,
                Math.max(0, positionMs * lines.size() / durationMs));
        return lines.get(idx);
    }
    /** Karaoke fill fraction of the current part at posMs: 0 before
     *  it starts, 1 once sung, smooth in between. Pure, tested. */
    static double karaokeFraction(Part part, long posMs) {
        if (part == null) return 0;
        if (posMs < part.startMs) return 0;
        if (part.endMs <= part.startMs) return 1;
        if (posMs == part.startMs) return 0;
        if (posMs >= part.endMs) return 1;
        return (double) (posMs - part.startMs)
                / (part.endMs - part.startMs);
    }
    /** Wave baseline shift (public-API replacement for the hidden
     *  BaselineShiftSpan). */
    static final class WaveSpan extends MetricAffectingSpan {
        final int shiftPx;
        WaveSpan(int shiftPx) { this.shiftPx = shiftPx; }
        @Override public void updateDrawState(TextPaint tp) {
            tp.baselineShift += shiftPx;
        }
        @Override public void updateMeasureState(TextPaint tp) {
            tp.baselineShift += shiftPx;
        }
    }
    /** Current syllable/word drawn clipped left-to-right by its
     *  sung fraction; full width is reserved so the centre and
     *  neighbours never move. Unsung parts get a transparent span
     *  (not displayed at all, per user 2026-12-26). */
    static final class KaraokeSpan extends ReplacementSpan {
        final float fraction; final int color; final int baseColor;
        KaraokeSpan(float fraction, int color) {
            this(fraction, color, 0x00000000);
        }
        KaraokeSpan(float fraction, int color, int baseColor) {
            this.fraction = Math.max(0f, Math.min(1f, fraction));
            this.color = color; this.baseColor = baseColor;
        }
        @Override public int getSize(Paint paint, CharSequence text,
                int start, int end, Paint.FontMetricsInt fm) {
            boolean old = paint.isFakeBoldText();
            paint.setFakeBoldText(true);
            int w = Math.round(paint.measureText(text, start, end));
            paint.setFakeBoldText(old);
            return w;
        }
        @Override public void draw(Canvas canvas, CharSequence text,
                int start, int end, float x, int top, int y, int bottom,
                Paint paint) {
            if (fraction <= 0f) return;
            int oldColor = paint.getColor();
            boolean oldBold = paint.isFakeBoldText();
            paint.setColor(color);
            paint.setFakeBoldText(true);
            float w = paint.measureText(text, start, end);
            canvas.save();
            canvas.clipRect(x, top, x + w * fraction, bottom);
            canvas.drawText(text, start, end, x, y, paint);
            canvas.restore();
            paint.setColor(oldColor);
            paint.setFakeBoldText(oldBold);
        }
    }
    static int currentPartIndex(List<Part> parts, long posMs) {
        if (parts == null || parts.isEmpty()) return -1;
        int idx = -1;
        for (int i = 0; i < parts.size(); i++)
            if (parts.get(i).startMs <= posMs) idx = i; else break;
        return idx;
    }

    // ---------- language detection (pure, tested) ----------
    /** Detect lyric language: script first, then stopwords for the
     *  Latin-script target languages. "" = unknown. */
    static String detectLang(String text) {
        if (text == null) return "";
        int kana=0,hangul=0,han=0,arabic=0,dev=0,cyr=0,thai=0,latin=0,letters=0;
        for (char ch : text.toCharArray()) {
            if (!Character.isLetter(ch)) continue;
            letters++;
            if (ch>=0x3040&&ch<=0x30FF) kana++;
            else if (ch>=0xAC00&&ch<=0xD7AF) hangul++;
            else if (ch>=0x4E00&&ch<=0x9FFF) han++;
            else if (ch>=0x0600&&ch<=0x06FF) arabic++;
            else if (ch>=0x0900&&ch<=0x097F) dev++;
            else if (ch>=0x0400&&ch<=0x04FF) cyr++;
            else if (ch>=0x0E00&&ch<=0x0E7F) thai++;
            else if (ch<0x0250) latin++;
        }
        if (letters==0) return "";
        if (kana>0) return "ja";
        if (hangul>letters/4) return "ko";
        if (arabic>letters/4) return "ar";
        if (dev>letters/4) return "hi";
        if (thai>letters/4) return "th";
        if (cyr>letters/4) return "ru";
        if (han>letters/4 && latin<letters/4) return "zh";
        if (latin==0) return "";
        String[][] stops={
          {"en"," the and you i to of a in is it my me your we on for with all this that love heart night "},
          {"ms"," yang dan aku kau di ini itu untuk dengan tidak ada cinta hati malam sayang "},
          {"id"," yang dan aku kamu di ini itu untuk dengan tidak ada cinta hati malam sayang "},
          {"es"," el la los las y yo tu de en que es mi amor corazon noche con por para "},
          {"fr"," le la les et je tu de en que est mon amour coeur nuit avec pour dans "},
          {"de"," der die das und ich du in ist mein liebe herz nacht mit fur von den "},
          {"pt"," o a os as e eu voce de em que meu amor coracao noite com para "},
          {"it"," il la le e io tu di in che mio amore cuore notte con per "},
          {"nl"," de het een en ik je van in dat mijn liefde hart nacht met voor "},
          {"tr"," bir ve ben sen bu ne ask kalp gece ile icin de da "}};
        String low=" "+text.toLowerCase(Locale.US)
            .replaceAll("[^a-z\\u00e0-\\u024f ]"," ")+" ";
        // Malay/Indonesian share most stopwords; distinctive words split.
        int msExtra=countWords(low,new String[]{"kau","sayang","hati","malam","cinta","tidak","untuk"});
        String best=""; int bestScore=0;
        for (String[] e: stops) {
            int score=0;
            for (String w: e[1].trim().split(" "))
                if (low.contains(" "+w+" ")) score++;
            if (e[0].equals("ms")) score+=msExtra;
            if (score>bestScore){bestScore=score;best=e[0];}
        }
        if (bestScore>=2) return best;
        // Latin text with no strong stopwords: assume English only if
        // it looks like plain ASCII words (common for English songs).
        return latin>letters*3/4 ? "en" : "";
    }
    private static int countWords(String hay,String[] words){
        int n=0; for(String w:words) if(hay.contains(" "+w+" ")) n++; return n;
    }
    static boolean sameLang(String detected,String target){
        if(detected==null||target==null||detected.isEmpty()) return false;
        String d=detected.toLowerCase(Locale.US),t=target.toLowerCase(Locale.US);
        if(d.equals(t)) return true;
        // Malay and Indonesian lyrics need no translation between them
        // for a one-line overlay; treat as same.
        return (d.equals("ms")||d.equals("id"))&&(t.equals("ms")||t.equals("id"));
    }
    static boolean isLatinText(String text){
        if(text==null||text.trim().isEmpty()) return true;
        int latin=0,letters=0;
        for(char ch:text.toCharArray()){
            if(!Character.isLetter(ch)) continue;
            letters++; if(ch<0x0250) latin++;
        }
        return letters==0||latin>letters*3/4;
    }
    /** Typewriter reveal window: the user's lyrics_anim_ms duration
     *  (200..5000ms), never longer than 85% of the line itself so
     *  the full line still shows before the next line. The old
     *  hard ~700ms cap ignored the speed setting (too fast). */
    static long typewriterRevealMs(String text,long atMs,long nextAtMs,
                                   long animMs){
        if(text==null||text.isEmpty()) return 0;
        long span=nextAtMs>atMs?nextAtMs-atMs:3000;
        long reveal=LyricAnimations.clampDurationMs((int)animMs);
        return Math.min(reveal,Math.max(120,span*85/100));
    }
    static long typewriterRevealMs(String text,long atMs,long nextAtMs){
        return typewriterRevealMs(text,atMs,nextAtMs,2600);
    }
    /** Typewriter reveal count for a line: chars shown at posMs.
     *  Pure; pause freezes posMs, seek past the reveal = full line,
     *  seek back into the reveal replays it. */
    static int typewriterChars(String text,long atMs,long nextAtMs,
                               long posMs,long animMs){
        if(text==null||text.isEmpty()) return 0;
        long reveal=typewriterRevealMs(text,atMs,nextAtMs,animMs);
        if(posMs<=atMs) return 0;
        if(posMs>=atMs+reveal) return text.length();
        double f=(double)(posMs-atMs)/reveal;
        return Math.max(0,Math.min(text.length(),
            (int)Math.round(f*text.length())));
    }
    static int typewriterChars(String text,long atMs,long nextAtMs,
                               long posMs){
        return typewriterChars(text,atMs,nextAtMs,posMs,2600);
    }
    /** Effective shift: global offset + word/line trim (+ = earlier). */
    static long trimMs(int tier, long offsetMs, long wordTrimMs,
                       long lineTrimMs) {
        return offsetMs + (tier >= TIER_WORD ? wordTrimMs : lineTrimMs);
    }
    /** Basic local romanization (Cyrillic/Greek). Other scripts need
     *  a provider roman track; returns "" when not feasible. */
    static String localRomanize(String s) {
        if (s == null) return "";
        String[][] map = {
            {"а","a"},{"б","b"},{"в","v"},{"г","g"},{"д","d"},{"е","e"},
            {"ё","yo"},{"ж","zh"},{"з","z"},{"и","i"},{"й","y"},{"к","k"},
            {"л","l"},{"м","m"},{"н","n"},{"о","o"},{"п","p"},{"р","r"},
            {"с","s"},{"т","t"},{"у","u"},{"ф","f"},{"х","kh"},{"ц","ts"},
            {"ч","ch"},{"ш","sh"},{"щ","shch"},{"ъ",""},{"ы","y"},{"ь",""},
            {"э","e"},{"ю","yu"},{"я","ya"},{"α","a"},{"β","v"},{"γ","g"},
            {"δ","d"},{"ε","e"},{"ζ","z"},{"η","i"},{"θ","th"},{"ι","i"},
            {"κ","k"},{"λ","l"},{"μ","m"},{"ν","n"},{"ξ","x"},{"ο","o"},
            {"π","p"},{"ρ","r"},{"σ","s"},{"ς","s"},{"τ","t"},{"υ","y"},
            {"φ","f"},{"χ","ch"},{"ψ","ps"},{"ω","o"}};
        boolean any = false;
        StringBuilder out = new StringBuilder();
        for (char ch : s.toCharArray()) {
            String low = String.valueOf(Character.toLowerCase(ch));
            String rep = null;
            for (String[] e : map) if (e[0].equals(low)) { rep = e[1]; break; }
            if (rep == null) out.append(ch);
            else {
                any = true;
                out.append(Character.isUpperCase(ch) && !rep.isEmpty()
                        ? Character.toUpperCase(rep.charAt(0))
                          + rep.substring(1) : rep);
            }
        }
        return any ? out.toString() : "";
    }
    static String cacheKey(String artist, String title, String album,
                           long durationMs) {
        return norm(artist) + "|" + norm(title) + "|" + norm(album)
                + "|" + (durationMs > 0 ? durationMs / 1000 : 0);
    }
    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US)
                .replaceAll("\\s+", " ");
    }
    /** Legacy pure fallback choice (kept for tests): first enabled id
     *  in the given order with synced text, else allowed plain. */
    static String chooseProvider(List<String> order,
                                 Map<String, Boolean> enabled,
                                 Map<String, String[]> results,
                                 boolean allowPlain) {
        String plainPick = null;
        if (order == null) return null;
        for (String id : order) {
            if (enabled != null && Boolean.FALSE.equals(enabled.get(id)))
                continue;
            String[] r = results == null ? null : results.get(id);
            if (r == null) continue;
            if (r.length > 0 && r[0] != null && !r[0].trim().isEmpty())
                return id;
            if (plainPick == null && r.length > 1 && r[1] != null
                    && !r[1].trim().isEmpty()) plainPick = id;
        }
        return allowPlain ? plainPick : null;
    }

    /** Null-safe JSON string: missing / JSON null / "null" -> "". */
    static String optStr(JSONObject o, String key) {
        try {
            if (o == null || key == null || o.isNull(key)) return "";
            String v = o.optString(key, "");
            return v == null || v.equals("null") ? "" : v;
        } catch (Throwable t) { return ""; }
    }
    /** Null-safe duration: seconds or ms in, ms out, 0 = unknown. */
    static long optDurationMs(JSONObject o, String key) {
        double d;
        try {
            if (o == null || o.isNull(key)) return 0;
            d = o.optDouble(key, 0);
        } catch (Throwable t) { return 0; }
        if (Double.isNaN(d) || Double.isInfinite(d) || d <= 0) return 0;
        long ms = d < 10000 ? Math.round(d * 1000) : Math.round(d);
        return ms > 3L * 3600 * 1000 ? 0 : ms;
    }
    // Cache TTL policy lives in LyricsCache (Phase 6).
    static final int CACHE_TTL_DEFAULT_DAYS = LyricsCache.CACHE_TTL_DEFAULT_DAYS;
    static int sanitizeCacheTtlDays(int d) { return LyricsCache.sanitizeCacheTtlDays(d); }
    static int cacheTtlDays(Store store) { return LyricsCache.cacheTtlDays(store); }
    static boolean cacheExpired(long at, long now, int ttl) {
        return LyricsCache.cacheExpired(at, now, ttl);
    }
    static String cacheTtlLabel(int d) { return LyricsCache.cacheTtlLabel(d); }
    /** Delete expired cache entries. Manual overrides are NOT cache:
     *  they survive and refetch by ref when their lyrics expired. */
    /** Startup/load prune: expired entries AND already-persisted
     *  oversized entries (pre-cap blobs, e.g. 368KB) are removed
     *  here, not only on the next cachePut. Caps: per-entry
     *  64KB, total 256KB, 50 entries, oldest evicted first. */
    static int pruneExpiredCache(Store store) {
        if (!masterOn(store)) return 0; // no cache work while OFF
        int ttl = cacheTtlDays(store);
        try {
            JSONObject all = cacheObj(store);
            JSONArray names = all.names();
            if (names == null) return 0;
            long now = System.currentTimeMillis();
            int removed = 0;
            java.util.Set<String> removedKeys = new HashSet<>();
            for (int i = 0; i < names.length(); i++) {
                String k = names.optString(i);
                JSONObject v = all.optJSONObject(k);
                long at = v == null ? 0 : v.optLong("at", 0);
                boolean expired = ttl > 0
                        && cacheExpired(at, now, ttl);
                boolean oversized = v != null && LyricsCache
                        .entryTooLarge(v.toString().length());
                if (expired || oversized) {
                    all.remove(k); removed++; removedKeys.add(k);
                }
            }
            // Total/count caps on the persisted blob as loaded.
            while (all.length() > LyricsCache.MAX_ENTRIES
                    || all.toString().length()
                            > LyricsCache.MAX_TOTAL_BYTES) {
                String oldest = null; long oldestAt = Long.MAX_VALUE;
                JSONArray ns = all.names();
                if (ns == null || ns.length() == 0) break;
                for (int i = 0; i < ns.length(); i++) {
                    String k = ns.optString(i);
                    JSONObject v = all.optJSONObject(k);
                    long at = v == null ? 0 : v.optLong("at", 0);
                    if (at < oldestAt) { oldestAt = at; oldest = k; }
                }
                if (oldest == null) break;
                all.remove(oldest); removed++;
                removedKeys.add(oldest);
            }
            if (removed > 0) {
                store.putStr("lyrics_cache", all.toString());
                // Phase 4: only drop the in-memory current lyric
                // when ITS entry expired; pruning other songs must
                // not blank the playing lyric / force a refetch.
                synchronized (Lyrics.class) {
                    if (shouldClearCurrent(removedKeys, currentKey)) {
                        currentKey = ""; currentParsed = null;
                        currentProvider = ""; currentTier = -1;
                        clearIntroLocked();
                    }
                }
                DebugLog.log("LYRICS", "cache prune removed "
                        + removed + " (expired/oversized, ttl "
                        + ttl + "d, now " + all.length()
                        + " entries " + (all.toString().length() / 1024)
                        + "KB)");
            }
            return removed;
        } catch (Throwable t) { return 0; }
    }

    // ---------- cache (serialized Parsed, capped) ----------
    private static JSONObject cacheObj(Store store) {
        try { return new JSONObject(store.getStr("lyrics_cache", "{}")); }
        catch (Exception e) {
            store.quarantineBlob("lyrics_cache"); // keep corrupt copy
            return new JSONObject();
        }
    }
    /** Pure: pruning clears the current lyric only when its own
     *  entry was removed. */
    static boolean shouldClearCurrent(java.util.Set<String> removed,
                                      String currentKey) {
        return removed != null && currentKey != null
                && !currentKey.isEmpty() && removed.contains(currentKey);
    }
    /** Pure unexpired-entry count from entry timestamps. */
    static int countUnexpired(long[] ats, long nowMs, int ttlDays) {
        int n = 0;
        if (ats != null) for (long at : ats)
            if (!cacheExpired(at, nowMs, ttlDays)) n++;
        return n;
    }
    /** Pure count of unexpired entries (Phase 4): reading the
     *  count must not mutate the cache (no prune/write/current
     *  clear as a side effect of opening Settings/diagnostics). */
    static int cacheCount(Store store) {
        JSONObject all = cacheObj(store);
        JSONArray names = all.names();
        if (names == null) return 0;
        long[] ats = new long[names.length()];
        for (int i = 0; i < names.length(); i++) {
            JSONObject v = all.optJSONObject(names.optString(i));
            ats[i] = v == null ? 0 : v.optLong("at", 0);
        }
        return countUnexpired(ats, System.currentTimeMillis(),
                cacheTtlDays(store));
    }
    static long cacheBytes(Store store) {
        return store.getStr("lyrics_cache", "").length();
    }
    /** Clear cached lyrics AND the negative cache AND the
     *  in-memory candidate/exact memo (Phase 4), so the next tick
     *  really refetches instead of serving a memoized miss or a
     *  fresh negative entry. Manual overrides are kept. */
    static void clearCache(Store store) {
        store.putStr("lyrics_cache", "{}");
        store.putStr("lyrics_negative", "");
        memoClear();
        cancelCurrentFetch();
        synchronized (Lyrics.class) {
            currentKey = ""; currentParsed = null; currentProvider = ""; currentTier = -1;
            fetchingKey = "";
            clearIntroLocked();
        }
    }
    private static Parsed cacheGet(Store store, String key) {
        JSONObject o = cacheObj(store).optJSONObject(key);
        if (o == null || !o.has("lines")) return null; // old format: refetch
        if (cacheExpired(o.optLong("at", 0), System.currentTimeMillis(),
                cacheTtlDays(store))) {
            pruneExpiredCache(store);
            return null; // expired: refetch (override ref still kept)
        }
        try {
            Parsed p = new Parsed();
            // Plain duplicates the timed lines' text; when lines
            // exist it is never displayed, so don't keep a second
            // copy in memory (legacy entries still carry it).
            JSONArray lines0 = o.optJSONArray("lines");
            p.plain = lines0 != null && lines0.length() > 0
                    ? "" : o.optString("plain", "");
            p.tier = o.optInt("tier", TIER_PLAIN);
            p.provider = o.optString("provider", "");
            p.matchTitle = o.optString("matchTitle", "");
            p.matchArtist = o.optString("matchArtist", "");
            p.matchAlbum = o.optString("matchAlbum", "");
            p.matchDurationMs = o.optLong("matchDurationMs", 0);
            p.matchScore = o.optInt("matchScore", -1);
            p.sourceTier = o.optInt("sourceTier", -1);
            p.detectedLang = o.optString("lang", "");
            p.transSkipped = o.optBoolean("transSkipped", false);
            JSONArray lines = o.optJSONArray("lines");
            if (lines != null) for (int i = 0; i < lines.length(); i++) {
                JSONObject lo = lines.optJSONObject(i);
                if (lo == null) continue;
                Line l = new Line(lo.optLong("at", 0), lo.optLong("end", 0),
                        lo.optString("text", ""));
                l.roman = lo.optString("roman", "");
                l.trans = lo.optString("trans", "");
                JSONArray parts = lo.optJSONArray("parts");
                if (parts != null) for (int j = 0; j < parts.length(); j++) {
                    JSONObject po = parts.optJSONObject(j);
                    if (po != null) l.parts.add(new Part(
                            po.optString("t", ""), po.optLong("s", 0),
                            po.optLong("e", 0)));
                }
                p.lines.add(l);
            }
            return p;
        } catch (Exception e) { return null; }
    }
    private static void cachePut(Store store, String key, Parsed p) {
        try {
            JSONObject o = new JSONObject();
            // Store only what playback/candidate switching needs:
            // timed lines OR plain (never both - plain duplicates
            // the line text), non-empty roman/trans/parts only,
            // non-default match metadata only. Raw provider
            // payloads / candidate arrays are never cached.
            if (p.lines.isEmpty() && !p.plain.isEmpty())
                o.put("plain", p.plain);
            o.put("tier", p.tier);
            if (!p.provider.isEmpty()) o.put("provider", p.provider);
            if (!p.matchTitle.isEmpty())
                o.put("matchTitle", p.matchTitle);
            if (!p.matchArtist.isEmpty())
                o.put("matchArtist", p.matchArtist);
            if (!p.matchAlbum.isEmpty())
                o.put("matchAlbum", p.matchAlbum);
            if (p.matchDurationMs > 0)
                o.put("matchDurationMs", p.matchDurationMs);
            if (p.matchScore >= 0) o.put("matchScore", p.matchScore);
            if (p.sourceTier >= 0) o.put("sourceTier", p.sourceTier);
            if (!p.detectedLang.isEmpty()) o.put("lang", p.detectedLang);
            if (p.transSkipped) o.put("transSkipped", true);
            o.put("at", System.currentTimeMillis());
            JSONArray lines = new JSONArray();
            for (Line l : p.lines) {
                JSONObject lo = new JSONObject();
                lo.put("at", l.atMs);
                if (l.endMs > 0) lo.put("end", l.endMs);
                lo.put("text", l.text);
                if (!l.roman.isEmpty()) lo.put("roman", l.roman);
                if (!l.trans.isEmpty()) lo.put("trans", l.trans);
                if (!l.parts.isEmpty()) {
                    JSONArray parts = new JSONArray();
                    for (Part part : l.parts) {
                        JSONObject po = new JSONObject();
                        po.put("t", part.text);
                        po.put("s", part.startMs);
                        po.put("e", part.endMs); parts.put(po);
                    }
                    lo.put("parts", parts);
                }
                lines.put(lo);
            }
            o.put("lines", lines);
            int entryBytes = o.toString().length();
            if (LyricsCache.entryTooLarge(entryBytes)) {
                DebugLog.log("LYRICS", "cache skip oversized entry "
                        + entryBytes + "B > "
                        + LyricsCache.MAX_ENTRY_BYTES + "B cap");
                return; // playback continues from memory
            }
            JSONObject all = cacheObj(store);
            all.put(key, o);
            // Evict oldest until entry-count AND total-size caps
            // hold. This also self-heals a pre-cap oversized blob
            // (e.g. 366KB) on the next put. The just-added entry
            // is newest, so it is evicted last.
            while (all.length() > LyricsCache.MAX_ENTRIES
                    || all.toString().length()
                            > LyricsCache.MAX_TOTAL_BYTES) {
                String oldest = null; long oldestAt = Long.MAX_VALUE;
                JSONArray names = all.names();
                if (names == null || names.length() <= 1) break;
                for (int i = 0; i < names.length(); i++) {
                    String k = names.optString(i);
                    if (k.equals(key)) continue;
                    JSONObject v = all.optJSONObject(k);
                    long at = v == null ? 0 : v.optLong("at", 0);
                    if (at < oldestAt) { oldestAt = at; oldest = k; }
                }
                if (oldest == null) break;
                all.remove(oldest);
            }
            store.putStr("lyrics_cache", all.toString());
        } catch (Exception ignored) {}
    }

    // ---------- now playing ----------
    private static volatile long notifAccessAtMs = 0;
    private static volatile boolean notifAccessCached = false;
    static boolean hasNotificationAccess(Context ctx) {
        // Cached 5s: this ran on every 33ms lyrics frame and
        // Settings.Secure.getString is a content-provider IPC.
        // A grant/revoke still lands within 5s (and the
        // listener connect/disconnect callbacks refresh sooner
        // via invalidateMediaCache paths).
        long now = SystemClock.elapsedRealtime();
        if (now - notifAccessAtMs < 5000 && notifAccessAtMs != 0)
            return notifAccessCached;
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(), "enabled_notification_listeners");
            notifAccessCached = enabled != null
                    && enabled.contains(ctx.getPackageName());
        } catch (Throwable t) { notifAccessCached = false; }
        notifAccessAtMs = now;
        return notifAccessCached;
    }
    static final class Song {
        String title = "", artist = "", album = "", pkg = "";
        long durationMs = 0, positionMs = 0; boolean playing = false;
        private String cachedKey;
        String key() { // memoized: norm() regexes ran per frame
            if (cachedKey == null)
                cachedKey = cacheKey(artist, title, album, durationMs);
            return cachedKey;
        }
    }
    // Phase 4: cached MediaController(s) + Callback invalidation.
    // The fast loop used to call getActiveSessions() several times
    // per frame (currentLine/currentRich/richKey/animState each
    // rescanned). Now: one Song snapshot per frame (frame()), the
    // session list is scanned only when a callback says something
    // changed (metadata / playback state / session destroyed /
    // active-sessions changed), and position is extrapolated from
    // the cached controller's PlaybackState between callbacks.
    private static final Object MEDIA_LOCK = new Object();
    private static MediaController cachedController;
    private static final List<MediaController> watchedControllers =
            new ArrayList<>();
    private static boolean mediaCacheDirty = true;
    private static boolean sessionsListenerRegistered = false;
    // Lazily created on device only: constructing Android
    // callback stubs in a static initializer would break JVM
    // unit tests that load Lyrics for pure logic.
    private static MediaController.Callback mediaCallback;
    private static MediaSessionManager
            .OnActiveSessionsChangedListener sessionsListener;
    private static MediaController.Callback mediaCallback() {
        if (mediaCallback == null)
            mediaCallback = new MediaController.Callback() {
                @Override public void onMetadataChanged(
                        MediaMetadata m) { invalidateMediaCache(); }
                @Override public void onPlaybackStateChanged(
                        PlaybackState st) { invalidateMediaCache(); }
                @Override public void onSessionDestroyed() {
                    invalidateMediaCache();
                }
            };
        return mediaCallback;
    }
    private static MediaSessionManager
            .OnActiveSessionsChangedListener sessionsListener() {
        if (sessionsListener == null)
            sessionsListener = controllers -> invalidateMediaCache();
        return sessionsListener;
    }
    /** Mark the cached controller selection stale; the next
     *  nowPlaying() rescans active sessions once. */
    static void invalidateMediaCache() {
        synchronized (MEDIA_LOCK) {
            mediaCacheDirty = true; metaController = null;
            metaTitle = ""; psController = null; psCachedAtMs = 0;
        }
    }
    // Cached PlaybackState snapshot (1.5s): getPlaybackState()
    // is Binder IPC and ran every lyrics frame. Between
    // callbacks position is extrapolated from the snapshot;
    // any metadata/state/session callback invalidates it, so
    // seek/pause/track-change still land immediately.
    private static MediaController psController;
    private static boolean psPlaying;
    private static long psPositionMs, psUpdateElapsedMs;
    private static float psSpeed = 1f;
    private static long psCachedAtMs = 0;
    static final long PS_CACHE_MS = 1500;
    /** Pure: is a playback snapshot still usable? */
    static boolean playbackCacheFresh(long cachedAtMs, long nowMs) {
        return cachedAtMs > 0 && nowMs - cachedAtMs < PS_CACHE_MS;
    }
    /** Pure: live position from a snapshot + elapsed time. */
    static long extrapolatedPositionMs(long posMs, long updateMs,
            long nowMs, float speed, boolean playing,
            long durationMs) {
        long pos = posMs;
        if (playing && updateMs > 0 && nowMs > updateMs)
            pos += (long) ((nowMs - updateMs) * speed);
        pos = Math.max(0, pos);
        if (durationMs > 0 && pos > durationMs + 5000)
            pos = durationMs;
        return pos;
    }
    /** Master OFF: unregister every media callback/listener so
     *  no media-session listening remains at all. */
    static void shutdownMediaCache(Context ctx) {
        synchronized (MEDIA_LOCK) {
            unregisterWatchedLocked();
            mediaCacheDirty = true;
            if (sessionsListenerRegistered && ctx != null) {
                try {
                    MediaSessionManager msm = (MediaSessionManager)
                            ctx.getSystemService(
                                    Context.MEDIA_SESSION_SERVICE);
                    if (msm != null)
                        msm.removeOnActiveSessionsChangedListener(
                                sessionsListener());
                } catch (Throwable ignored) {}
                sessionsListenerRegistered = false;
            }
        }
    }
    private static void unregisterWatchedLocked() {
        for (MediaController c : watchedControllers) {
            try { c.unregisterCallback(mediaCallback()); }
            catch (Throwable ignored) {}
        }
        watchedControllers.clear();
        cachedController = null;
    }
    // Cached metadata for the selected controller: title/artist/
    // album/duration only change on onMetadataChanged, which
    // invalidates mediaCacheDirty. Between callbacks a frame
    // needs only PlaybackState (position/playing), not a fresh
    // getMetadata() Binder IPC + trim allocations every 33ms.
    private static MediaController metaController;
    private static String metaTitle = "", metaArtist = "",
            metaAlbum = "", metaPkg = "";
    private static long metaDurationMs = 0;
    private static Song songFromController(MediaController c) {
        return songFromController(c, false);
    }
    private static Song songFromController(MediaController c,
            boolean useMetaCache) {
        if (c == null) return null;
        Song s = new Song();
        if (useMetaCache && c == metaController
                && !metaTitle.isEmpty()) {
            s.title = metaTitle; s.artist = metaArtist;
            s.album = metaAlbum; s.durationMs = metaDurationMs;
            s.pkg = metaPkg;
        } else {
            MediaMetadata md = c.getMetadata();
            if (md == null) return null;
            String title = md.getString(
                    MediaMetadata.METADATA_KEY_TITLE);
            if (title == null || title.trim().isEmpty())
                title = md.getString(
                        MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            if (title == null || title.trim().isEmpty()) return null;
            s.title = title.trim();
            s.artist = firstNonEmpty(
                    md.getString(MediaMetadata.METADATA_KEY_ARTIST),
                    md.getString(
                            MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                    md.getString(
                            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
            s.album = firstNonEmpty(
                    md.getString(MediaMetadata.METADATA_KEY_ALBUM), "");
            s.durationMs = md.getLong(
                    MediaMetadata.METADATA_KEY_DURATION);
            if (s.durationMs < 0 || s.durationMs > 3L * 3600 * 1000)
                s.durationMs = 0; // unknown/implausible: no penalty
            s.pkg = c.getPackageName();
            metaController = c; metaTitle = s.title;
            metaArtist = s.artist; metaAlbum = s.album;
            metaDurationMs = s.durationMs; metaPkg = s.pkg;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        if (useMetaCache && c == psController
                && playbackCacheFresh(psCachedAtMs, nowElapsed)) {
            s.playing = psPlaying;
            s.positionMs = extrapolatedPositionMs(psPositionMs,
                    psUpdateElapsedMs, nowElapsed, psSpeed,
                    psPlaying, s.durationMs);
            return s; // no Binder IPC this frame
        }
        PlaybackState ps = c.getPlaybackState();
        if (ps != null) {
            s.playing = ps.getState() == PlaybackState.STATE_PLAYING
                    || ps.getState() == PlaybackState.STATE_BUFFERING;
            long pos = ps.getPosition();
            if (pos >= 0) {
                s.positionMs = extrapolatedPositionMs(pos,
                        ps.getLastPositionUpdateTime(), nowElapsed,
                        ps.getPlaybackSpeed(), s.playing,
                        s.durationMs);
                psController = c; psPlaying = s.playing;
                psPositionMs = pos;
                psUpdateElapsedMs = ps.getLastPositionUpdateTime();
                psSpeed = ps.getPlaybackSpeed();
                psCachedAtMs = nowElapsed;
            }
        }
        return s;
    }
    /** One snapshot of the now-playing song. Uses the cached
     *  controller unless a callback invalidated it. */
    static Song nowPlaying(Context ctx) {
        if (!masterOn(ctx)) return null; // no media-session reads OFF
        if (!hasNotificationAccess(ctx)) {
            synchronized (MEDIA_LOCK) {
                unregisterWatchedLocked(); mediaCacheDirty = true;
            }
            return null;
        }
        try {
            synchronized (MEDIA_LOCK) {
                if (!mediaCacheDirty && cachedController != null) {
                    Song s = songFromController(cachedController, true);
                    if (s != null) return s;
                    mediaCacheDirty = true; // stale: rescan below
                }
                MediaSessionManager msm = (MediaSessionManager)
                        ctx.getSystemService(
                                Context.MEDIA_SESSION_SERVICE);
                if (msm == null) return null;
                ComponentName listener = new ComponentName(ctx,
                        LyricsListenerService.class);
                if (!sessionsListenerRegistered) {
                    try {
                        msm.addOnActiveSessionsChangedListener(
                                sessionsListener(), listener,
                                new Handler(Looper.getMainLooper()));
                        sessionsListenerRegistered = true;
                    } catch (Throwable ignored) {}
                }
                List<MediaController> sessions =
                        msm.getActiveSessions(listener);
                unregisterWatchedLocked();
                MediaController bestC = null; Song best = null;
                Handler main = new Handler(Looper.getMainLooper());
                // Watch every session: a paused cached song must
                // not hide another app starting playback.
                for (MediaController c : sessions) {
                    try {
                        c.registerCallback(mediaCallback(), main);
                        watchedControllers.add(c);
                    } catch (Throwable ignored) {}
                }
                for (MediaController c : sessions) {
                    Song song = songFromController(c);
                    if (song == null) continue;
                    if (best == null || (song.playing && !best.playing)) {
                        best = song; bestC = c;
                    }
                    if (best.playing) break; // first playing wins
                }
                cachedController = bestC;
                mediaCacheDirty = false;
                return best;
            }
        } catch (Throwable t) {
            synchronized (MEDIA_LOCK) {
                unregisterWatchedLocked(); mediaCacheDirty = true;
            }
            DebugLog.error("lyrics nowPlaying", t);
            return null;
        }
    }
    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty())
            return v.trim();
        return "";
    }

    private static String currentKey = "", currentProvider = "";
    // Volatile: read lock-free by OverlayService.lyricActive()
    // (banner gate) from the main thread while fetchAsync sets
    // it under Lyrics.class on the tick thread.
    private static volatile String fetchingKey = "";
    /** Cached "a song is playing (or paused-shown) right now",
     *  refreshed by displayLines()/frame() from the Song
     *  snapshot they already took -- the banner gate reads this
     *  instead of doing media-session IPC on every tick. True
     *  from the moment playback is seen, BEFORE the first lyric
     *  line arrives (fetch in flight / intro / line gap), so
     *  Prioritize-lyric can stop the banner immediately. Master
     *  ON alone never sets it: no song = false. */
    private static volatile boolean activeSongCached = false;
    /** Pure: is playback/fetch active for the banner gate? */
    static boolean activeSongState(boolean hasSong, boolean playing,
            boolean showPaused, boolean fetchInFlight) {
        return fetchInFlight
                || (hasSong && (playing || showPaused));
    }
    /** Cached active-playback / in-flight-fetch state. No IPC,
     *  no network: two volatile reads. */
    static boolean activePlaybackOrFetch() {
        return activeSongCached || !fetchingKey.isEmpty();
    }
    private static int currentTier = -1;
    private static Parsed currentParsed;
    static Runnable onUpdate;

    // ---------- provider/type intro (v1.8.2) ----------
    // Brief "BiniLyrics \u00b7 syllable" in the fixed lyric slot when a
    // lyric is first accepted or the candidate changes, before the
    // lyric itself. Never blocks a line that already started on a
    // fresh accept; a candidate change mid-song gets a short intro.
    static final long INTRO_MAX_MS = 2000, INTRO_CANDIDATE_MS = 900,
            INTRO_MIN_MS = 350;
    private static String introKey = "", introText = "";
    private static long introUntilElapsed = 0;
    /** Pure intro duration. firstLineAtMs < 0 = plain lyrics.
     *  Before the first line: until that line, capped 2s, skipped
     *  if it would only flash. Line already started: skip on a
     *  fresh accept, short intro on a candidate change. */
    static long introDurationMs(long posMs, long firstLineAtMs,
                                boolean candidateChange) {
        if (firstLineAtMs < 0) return INTRO_MAX_MS;
        if (posMs < firstLineAtMs) {
            long until = firstLineAtMs - posMs;
            if (until < INTRO_MIN_MS) return 0;
            return Math.min(INTRO_MAX_MS, until);
        }
        return candidateChange ? INTRO_CANDIDATE_MS : 0;
    }
    private static void clearIntroLocked() {
        introKey = ""; introText = ""; introUntilElapsed = 0;
    }
    /** Arm the intro for an accepted lyric. Caller holds no lock. */
    private static void armIntro(Store store, String key, Parsed p,
                                 long songPosMs, boolean candidateChange) {
        if (p == null || p.provider == null || p.provider.isEmpty())
            return;
        long firstAt = p.lines.isEmpty() ? -1 : p.lines.get(0).atMs;
        long pos = songPosMs + effectiveOffset(store, p.tier);
        long dur = introDurationMs(pos, firstAt, candidateChange);
        synchronized (Lyrics.class) {
            if (dur <= 0) { clearIntroLocked(); return; }
            introKey = key;
            introText = providerTypeLabel(p.provider, p.tier);
            introUntilElapsed = SystemClock.elapsedRealtime() + dur;
        }
        DebugLog.log("LYRICS", "intro " + providerTypeLabel(p.provider, p.tier)
                + " " + dur + "ms");
    }
    /** Intro text while it is showing for this song key, else "". */
    private static String introActiveText(String key) {
        synchronized (Lyrics.class) {
            if (introText.isEmpty() || !introKey.equals(key)) return "";
            if (SystemClock.elapsedRealtime() >= introUntilElapsed) {
                clearIntroLocked(); return "";
            }
            return introText;
        }
    }
    /** Watchdog: drop a stuck intro so the lyric line shows. */
    static void clearIntro() {
        synchronized (Lyrics.class) { clearIntroLocked(); }
    }
    static boolean introActive() {
        synchronized (Lyrics.class) {
            return !introText.isEmpty()
                    && SystemClock.elapsedRealtime() < introUntilElapsed;
        }
    }

    private static long effectiveOffset(Store store, int tier) {
        long off = trimMs(tier, store.getInt("lyrics_offset_ms", 0),
                store.getInt("lyrics_word_trim_ms", 0),
                store.getInt("lyrics_line_trim_ms", 0));
        if (store.getBool("lyrics_quick_line", false)) off += 150;
        return off;
    }
    /** Display lines for the current position: [main, translation]. */
    /** True when two lines are the same text (case/punctuation
     *  aside) — used to suppress a duplicate translation line. */
    private static final Pattern NON_ALNUM =
            Pattern.compile("[^\\p{L}\\p{N}]");
    static boolean sameLineText(String a, String b) {
        if (a == null || b == null) return true;
        if (a.isEmpty() || a.equals(b)) return true;
        String na = NON_ALNUM.matcher(
                a.toLowerCase(java.util.Locale.US)).replaceAll("");
        if (na.isEmpty()) return true;
        String nb = NON_ALNUM.matcher(
                b.toLowerCase(java.util.Locale.US)).replaceAll("");
        return na.equals(nb);
    }
    private static String[] displayLines(Context ctx, Store store) {
        return displayLines(ctx, store, nowPlaying(ctx));
    }
    /** Display lines from ONE Song snapshot (Phase 4 frame). */
    private static String[] displayLines(Context ctx, Store store,
                                         Song s) {
        if (!masterOn(store)) { activeSongCached = false; return null; }
        if (s == null) { activeSongCached = false; return null; }
        boolean showPaused =
                store.getBool("lyrics_show_paused", false);
        // Banner gate state, set BEFORE fetch/first line: a
        // playing song counts as lyric-active from this tick,
        // even while the fetch is in flight or no line is due.
        activeSongCached = activeSongState(true, s.playing,
                showPaused, false);
        if (!s.playing && !showPaused) return null;
        String key = s.key() + "|" + fingerprint(store);
        Parsed justCached = null;
        synchronized (Lyrics.class) {
            if (!key.equals(currentKey)) {
                // Song/settings changed: cancel the previous
                // per-song fetch so it cannot cache/negative-cache
                // a partial result or hold the lyrics pool.
                cancelCurrentFetch();
                currentKey = key; currentParsed = null; currentProvider = "";
                currentTier = -1;
                clearIntroLocked();
                Parsed cached = cacheGet(store, key);
                if (cached != null) {
                    currentParsed = cached;
                    currentProvider = cached.provider;
                    currentTier = cached.tier;
                    justCached = cached;
                } else if (!negativeFresh(store, key))
                    fetchAsync(ctx, store, s, key);
            }
        }
        if (justCached != null)
            armIntro(store, key, justCached, s.positionMs, false);
        Parsed p;
        synchronized (Lyrics.class) { p = currentParsed; }
        if (p == null) return new String[]{"", ""};
        String intro = introActiveText(key);
        if (!intro.isEmpty()) return new String[]{intro, ""};
        boolean roman = store.getBool("lyrics_romanization", false);
        boolean trans = store.getBool("lyrics_translation", false);
        if (!p.lines.isEmpty()) {
            Line l = lineObjAt(p.lines, s.positionMs,
                    effectiveOffset(store, p.tier));
            if (l == null) return new String[]{"", ""};
            String main = l.text;
            if (roman && !isLatinText(main)) {
                if (!l.roman.trim().isEmpty()) main = l.roman.trim();
                else {
                    String local = localRomanize(main);
                    if (!local.isEmpty()) main = local;
                }
            }
            // Translation work only when enabled AND this line
            // actually has one: detectLang(lyricText(p)) rebuilt
            // the whole lyric text every frame otherwise.
            String tr = "";
            if (trans && !l.trans.trim().isEmpty()) {
                String detected = p.detectedLang.isEmpty()
                        ? detectLang(lyricText(p)) : p.detectedLang;
                if (!sameLang(detected,
                        store.getStr("lyrics_translate_lang", "en")))
                    tr = l.trans.trim();
                // Second line only when a real, different
                // translation exists (never a duplicate).
                if (!tr.isEmpty() && sameLineText(tr, main)) tr = "";
            }
            // Timed chunks: long lines advance word-boundary chunks
            // across the line duration; translation chunked on its
            // own row, never pushed out / hidden by marquee.
            int idx0 = lineIndexAt(p.lines, s.positionMs,
                    effectiveOffset(store, p.tier));
            long next0 = idx0 + 1 < p.lines.size()
                    ? p.lines.get(idx0 + 1).atMs
                    : (l.endMs > l.atMs ? l.endMs : l.atMs + 3000);
            long pos0 = s.positionMs + effectiveOffset(store, p.tier);
            double prog = next0 > l.atMs
                    ? (double) (pos0 - l.atMs) / (next0 - l.atMs) : 0;
            int widthDp = Math.max(60, Math.min(600,
                    store.getInt("lyrics_max_width_dp", 220)));
            int mainChars = LyricChunking.maxCharsForSlot(widthDp,
                    store.getInt("lyrics_text_size_pct", 100));
            int transPct = store.getInt("lyrics_text_size_pct", 100)
                    * Math.max(40, Math.min(150,
                            store.getInt("lyrics_trans_size_pct", 80))) / 100;
            int transChars = LyricChunking.maxCharsForSlot(widthDp, transPct);
            return new String[]{
                    LyricChunking.chunkAt(main.trim(), mainChars, prog),
                    LyricChunking.chunkAt(tr, transChars, prog)};
        }
        if (!p.plain.trim().isEmpty()
                && !store.getBool("lyrics_synced_only", false)
                && store.getBool("lyrics_allow_plain", true))
            return new String[]{plainLineAt(p.plain, s.positionMs,
                    s.durationMs), ""};
        return new String[]{"", ""};
    }
    /** Plain label text (identity for segment diff; includes the
     *  translation second line when enabled). */
    static String currentLine(Context ctx, Store store) {
        return plainFromDisplay(displayLines(ctx, store), store);
    }
    static String plainFromDisplay(String[] d, Store store) {
        if (d == null || d[0].isEmpty()) return "";
        if (!d[1].isEmpty()
                && store.getBool("lyrics_trans_second_line", true))
            return d[0] + "\n" + d[1];
        if (!d[1].isEmpty()
                && !store.getBool("lyrics_trans_second_line", true))
            return d[1];
        return d[0];
    }
    /** Animation state for the overlay transform pass: which lyric
     *  effect is active and its 0..1 progress at the song position.
     *  Syllable effects progress within the current part (song
     *  timing); text effects are entrances over the label animation
     *  duration from the line start. */
    static final class AnimState {
        String type = LyricAnimations.NONE; float progress = 1f;
        boolean syllable = false;
    }
    static AnimState animState(Context ctx, Store store) {
        return animState(store, nowPlaying(ctx));
    }
    static AnimState animState(Store store, Song s) {
        AnimState st = new AnimState();
        if (!masterOn(store)) return st;
        if (introActive()) return st; // intro: no lyric transform
        Parsed p;
        synchronized (Lyrics.class) { p = currentParsed; }
        if (p == null || p.lines.isEmpty() || s == null) return st;
        long off = effectiveOffset(store, p.tier);
        Line l = lineObjAt(p.lines, s.positionMs, off);
        if (l == null) return st;
        long pos = s.positionMs + off;
        if (!l.parts.isEmpty()) {
            st.syllable = true;
            st.type = syllableAnim(store);
            int cur = currentPartIndex(l.parts, pos);
            st.progress = cur >= 0
                    ? (float) karaokeFraction(l.parts.get(cur), pos) : 0f;
        } else {
            st.type = textAnim(store);
            int dur = store.lyricsAnimMs();
            st.progress = LyricAnimations.entranceProgress(
                    l.atMs, pos, dur);
        }
        return st;
    }
    private static final int COL_SUNG = 0xFFFFFFFF;
    private static final int COL_CUR = 0xFF7CF2C8;
    private static final int COL_DIM = 0x66FFFFFF;
    private static final int COL_HIDDEN = 0x00000000;
    /** Build the spanned main line for one animation type. Shared by
     *  the overlay and the settings preview sample. parts may be
     *  null/empty for text-line effects. */
    static CharSequence richFor(String type, boolean syllable,
            String main, List<Part> parts, long posMs, long lineAtMs,
            long nextAtMs, int entranceDurMs) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (main == null) main = "";
        if (syllable && parts != null && !parts.isEmpty()) {
            int cur = currentPartIndex(parts, posMs);
            float frac = cur >= 0
                    ? (float) karaokeFraction(parts.get(cur), posMs) : 0f;
            for (int i = 0; i < parts.size(); i++) {
                int start = sb.length();
                sb.append(parts.get(i).text);
                int end = sb.length();
                if (end == start) continue;
                boolean sung = i < cur || (i == cur && frac >= 1f);
                boolean current = i == cur && frac < 1f;
                switch (type) {
                    case LyricAnimations.KARAOKE_REVEAL:
                        if (sung) span(sb, new ForegroundColorSpan(
                                COL_SUNG), start, end);
                        else if (current) span(sb, new KaraokeSpan(
                                frac, COL_CUR), start, end);
                        else span(sb, new ForegroundColorSpan(
                                COL_HIDDEN), start, end);
                        break;
                    case LyricAnimations.KARAOKE_FILL:
                        if (sung) span(sb, new ForegroundColorSpan(
                                COL_SUNG), start, end);
                        else if (current) span(sb, new KaraokeSpan(
                                frac, COL_CUR, COL_DIM), start, end);
                        else span(sb, new ForegroundColorSpan(
                                COL_DIM), start, end);
                        break;
                    case LyricAnimations.UNDERLINE: {
                        span(sb, new ForegroundColorSpan(
                                sung || current ? COL_SUNG : COL_DIM),
                                start, end);
                        if (sung) span(sb, new UnderlineSpan(),
                                start, end);
                        else if (current) {
                            int upto = start + Math.round(
                                    (end - start) * frac);
                            if (upto > start) span(sb,
                                    new UnderlineSpan(), start, upto);
                        }
                        break;
                    }
                    case LyricAnimations.FADE: {
                        int a = sung ? 255 : current
                                ? Math.round(90 + 165 * frac) : 70;
                        span(sb, new ForegroundColorSpan(
                                Color.argb(a, 255, 255, 255)), start, end);
                        break;
                    }
                    case LyricAnimations.NONE:
                        break; // plain full line, label colour
                    default:
                        // Highlight family (word highlight, pop, bounce,
                        // wave, glow, shimmer, pulse, blur, elastic,
                        // swing, roll): sung white, current mint bold
                        // (transform/fx pass adds the motion), unsung dim.
                        span(sb, new ForegroundColorSpan(
                                sung ? COL_SUNG
                                : current ? COL_CUR : COL_DIM),
                                start, end);
                        if (current) {
                            span(sb, new StyleSpan(Typeface.BOLD),
                                    start, end);
                            if (LyricAnimations.POP.equals(type)
                                    || LyricAnimations.PULSE.equals(type)
                                    || LyricAnimations.BOUNCE.equals(type)
                                    || LyricAnimations.ELASTIC.equals(type)) {
                                float dip = (float) Math.sin(
                                        frac * Math.PI);
                                float scale = LyricAnimations.BOUNCE
                                        .equals(type)
                                        ? 0.8f + 0.35f * (float)
                                            TrafficAnimation.bounceCurve(frac)
                                        : 1f + 0.3f * dip;
                                span(sb, new RelativeSizeSpan(scale),
                                        start, end);
                            }
                            if (LyricAnimations.WAVE.equals(type))
                                span(sb, new WaveSpan(
                                        -(int) Math.round(6 * Math.sin(
                                                frac * Math.PI))),
                                        start, end);
                        }
                        break;
                }
            }
            return sb;
        }
        // Text / line effects.
        float p = LyricAnimations.entranceProgress(lineAtMs, posMs,
                entranceDurMs);
        switch (type) {
            case LyricAnimations.TYPEWRITER: {
                int shown = typewriterChars(main, lineAtMs, nextAtMs,
                        posMs, entranceDurMs);
                sb.append(main);
                if (shown < main.length()) {
                    span(sb, new ForegroundColorSpan(COL_HIDDEN),
                            shown, main.length());
                    if (shown > 0) sb.insert(shown, "▌");
                }
                break;
            }
            case LyricAnimations.FADE:
            case LyricAnimations.BLUR_IN:
                sb.append(main);
                span(sb, new ForegroundColorSpan(Color.argb(
                        Math.round(255 * p), 255, 255, 255)),
                        0, main.length());
                break;
            case LyricAnimations.WAVE: {
                sb.append(main);
                for (int i = 0; i < main.length(); i++) {
                    float phase = p * 2f - i * 0.18f;
                    int shift = -(int) Math.round(6 * Math.max(0,
                            Math.sin(phase * Math.PI)) * (1f - p * 0.5f));
                    if (shift != 0) span(sb,
                            new WaveSpan(shift), i, i + 1);
                }
                break;
            }
            default:
                sb.append(main);
                break;
        }
        return sb;
    }
    private static void span(SpannableStringBuilder sb, Object what,
                             int start, int end) {
        if (end > start) sb.setSpan(what, start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    /** Settings preview sample for one animation type at progress p
     *  (0..1 loop). Syllable sample uses fake part timings. */
    static CharSequence previewRich(String type, boolean syllable,
                                    float p) {
        return previewRich(type, syllable, p, 2600);
    }
    static CharSequence previewRich(String type, boolean syllable,
                                    float p, int durMs) {
        String sample = "I can make all the tables turn";
        if (syllable) {
            String[] words = sample.split(" ");
            List<Part> parts = new ArrayList<>();
            long t = 0;
            for (int i = 0; i < words.length; i++) {
                String w = words[i] + (i + 1 < words.length ? " " : "");
                parts.add(new Part(w, t, t + 400));
                t += 400;
            }
            return richFor(type, true, sample, parts,
                    Math.round(p * t), 0, t, 850);
        }
        int dur = LyricAnimations.clampDurationMs(durMs);
        return richFor(type, false, sample, null,
                Math.round(p * dur), 0, Math.max(3000, dur + 1000),
                dur);
    }
    /** Rich overlay text per the selected lyric animation, with the
     *  translation smaller on the second line when enabled. */
    static CharSequence currentRich(Context ctx, Store store) {
        Song s = nowPlaying(ctx);
        return richFrom(store, s, displayLines(ctx, store, s));
    }
    /** Rich text from the frame's snapshot + display lines. */
    static CharSequence richFrom(Store store, Song s, String[] d) {
        String plain = plainFromDisplay(d, store);
        if (plain.isEmpty()) return "";
        if (introActive()) {
            SpannableStringBuilder intro =
                    new SpannableStringBuilder(plain);
            intro.setSpan(new ForegroundColorSpan(COL_CUR), 0,
                    plain.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            intro.setSpan(new StyleSpan(Typeface.BOLD), 0,
                    plain.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return intro;
        }
        Parsed p;
        synchronized (Lyrics.class) { p = currentParsed; }
        if (p == null || p.lines.isEmpty() || s == null) return plain;
        long off = effectiveOffset(store, p.tier);
        Line l = lineObjAt(p.lines, s.positionMs, off);
        if (l == null) return plain;
        String main = d == null ? l.text : d[0];
        boolean romanShown = store.getBool("lyrics_romanization", false)
                && !l.roman.trim().isEmpty() && !isLatinText(l.text);
        long pos = s.positionMs + off;
        int idx = lineIndexAt(p.lines, s.positionMs, off);
        long next = idx + 1 < p.lines.size()
                ? p.lines.get(idx + 1).atMs
                : (l.endMs > l.atMs ? l.endMs : l.atMs + 3000);
        int dur = store.lyricsAnimMs();
        SpannableStringBuilder sb = new SpannableStringBuilder();
        boolean chunked = main != null && !main.trim().equals(l.text.trim())
                && !romanShown;
        if (!l.parts.isEmpty() && !romanShown && !chunked) {
            sb.append(richFor(syllableAnim(store), true, main,
                    l.parts, pos, l.atMs, next, dur));
        } else {
            sb.append(richFor(textAnim(store), false, main, null,
                    pos, l.atMs, next, dur));
        }
        // Translation renders on its own row (OverlayService tv2)
        // in lyrics_trans_color; never appended/wrapped here.
        return sb;
    }
    /** Identity of the current animation frame, so the fast loop
     *  only repaints when something visible actually changes. */
    static String richKey(Context ctx, Store store) {
        return richKey(store, nowPlaying(ctx));
    }
    static String richKey(Store store, Song s) {
        if (!masterOn(store)) return "";
        synchronized (Lyrics.class) {
            if (!introText.isEmpty()
                    && SystemClock.elapsedRealtime() < introUntilElapsed)
                return "intro:" + introKey + ":"
                        + ((introUntilElapsed
                            - SystemClock.elapsedRealtime()) / 250);
        }
        Parsed p;
        synchronized (Lyrics.class) { p = currentParsed; }
        if (p == null || p.lines.isEmpty() || s == null) return "";
        long off = effectiveOffset(store, p.tier);
        Line l = lineObjAt(p.lines, s.positionMs, off);
        if (l == null) return "";
        long pos = s.positionMs + off;
        if (!l.parts.isEmpty()) {
            String type = syllableAnim(store);
            if (!LyricAnimations.animated(type, true))
                return l.atMs + ":s-none";
            int cur = currentPartIndex(l.parts, pos);
            int bucket = cur >= 0 ? LyricAnimations.progressBucket(
                    (float) karaokeFraction(l.parts.get(cur), pos)) : 0;
            return l.atMs + ":s:" + type + ":" + cur + ":" + bucket;
        }
        String type = textAnim(store);
        if (!LyricAnimations.animated(type, false))
            return l.atMs + ":t-none";
        if (LyricAnimations.TYPEWRITER.equals(type)) {
            int idx = lineIndexAt(p.lines, s.positionMs, off);
            long next = idx + 1 < p.lines.size()
                    ? p.lines.get(idx + 1).atMs
                    : (l.endMs > l.atMs ? l.endMs : l.atMs + 3000);
            return l.atMs + ":t:typewriter:" + typewriterChars(
                    l.text, l.atMs, next, pos, store.lyricsAnimMs());
        }
        int dur = store.lyricsAnimMs();
        return l.atMs + ":t:" + type + ":"
                + LyricAnimations.progressBucket(
                        LyricAnimations.entranceProgress(
                                l.atMs, pos, dur));
    }
    /** One fast-loop frame from a single Song snapshot (Phase 4):
     *  plain text, rich text, rich key, animation state and
     *  notification info all derive from the same nowPlaying()
     *  snapshot and the same displayLines() computation, instead
     *  of 4-6 session rescans per frame. */
    static final class Frame {
        Song song; String plain = ""; String main = ""; String trans = "";
        CharSequence rich = "";
        String richKey = ""; AnimState anim = new AnimState();
        NotifInfo notif;
        /** rich is the identical object as last frame: caller
         *  must not setText() it again. */
        boolean richUnchanged = false;
    }
    // Last built rich text + notification, reused verbatim while
    // their identity key is unchanged. richFrom() allocates a
    // SpannableStringBuilder + one span per part; at 33ms that
    // was rebuilt (and discarded by the caller) even between
    // richKey buckets. Frame.richUnchanged lets the caller skip
    // setText entirely.
    private static String lastRichCacheKey = "";
    private static CharSequence lastRichCache = "";
    private static String lastNotifCacheKey = "";
    private static NotifInfo lastNotifCache;
    static Frame frame(Context ctx, Store store) {
        Frame f = new Frame();
        if (!masterOn(store)) { activeSongCached = false; return f; }
        f.song = nowPlaying(ctx);
        if (f.song == null) { activeSongCached = false; return f; }
        String[] d = displayLines(ctx, store, f.song);
        f.plain = plainFromDisplay(d, store);
        boolean second = store.getBool("lyrics_trans_second_line", true);
        f.main = d == null ? "" : (!second && !d[1].isEmpty() ? d[1] : d[0]);
        f.trans = d == null || !second ? "" : d[1];
        f.richKey = richKey(store, f.song);
        String richCacheKey = f.song.key() + "|" + f.plain + "|"
                + f.richKey + "|" + syllableAnim(store) + "|"
                + textAnim(store) + "|"
                + store.getBool("lyrics_trans_second_line", true)
                + "|" + store.getInt("lyrics_trans_size_pct", 80)
                + "|" + store.getBool("lyrics_romanization", false)
                + "|" + store.lyricsMainColor()
                + "|" + store.lyricsTransColor()
                + "|" + store.lyricsAnimMs();
        synchronized (Lyrics.class) {
            if (richCacheKey.equals(lastRichCacheKey)) {
                f.rich = lastRichCache; f.richUnchanged = true;
            }
        }
        if (!f.richUnchanged) {
            f.rich = richFrom(store, f.song, d);
            synchronized (Lyrics.class) {
                lastRichCacheKey = richCacheKey;
                lastRichCache = f.rich;
            }
        }
        f.anim = animState(store, f.song);
        String prov; synchronized (Lyrics.class) { prov = currentProvider; }
        String notifKey = f.song.key() + "|" + f.plain + "|" + prov;
        synchronized (Lyrics.class) {
            if (notifKey.equals(lastNotifCacheKey))
                f.notif = lastNotifCache;
        }
        if (f.notif == null) {
            f.notif = notificationInfo(store, f.song, d);
            synchronized (Lyrics.class) {
                lastNotifCacheKey = notifKey;
                lastNotifCache = f.notif;
            }
        }
        return f;
    }
    /** Overlay tick for lyrics: fast only while an animated lyric
     *  effect is selected; repaint still gated by richKey. Refresh
     *  -rate option caps at ~30fps to protect battery. */
    static int tickIntervalMs(Store store) {
        return tickIntervalMs(store, true);
    }
    /** Foreground: user's smooth rate. Background: throttled
     *  (BackgroundCpu.lyricsIntervalMs) — the overlay over other
     *  apps does not need 30fps karaoke. */
    static int tickIntervalMs(Store store, boolean foreground) {
        if (!masterOn(store)) return 60000; // fast loop must not run
        if (introActive())
            return foreground ? 100 : 160; // expire intro on time
        boolean animated = LyricAnimations.needsFastTick(
                syllableAnim(store), textAnim(store));
        if (!animated)
            return BackgroundCpu.lyricsIntervalMs(500, foreground,
                    false);
        int fg = store.getBool("lyrics_refresh_rate", false) ? 33 : 60;
        return BackgroundCpu.lyricsIntervalMs(fg, foreground, true);
    }
    static String editorStatus(Context ctx, Store store) {
        return editorStatus(ctx, store, nowPlaying(ctx));
    }
    /** Editor status from an existing snapshot (Phase 4: the old
     *  version called nowPlaying() twice via an unused
     *  currentLine() result). */
    static String editorStatus(Context ctx, Store store, Song s) {
        if (!masterOn(store)) return "Lyrics service OFF (QS tile / switch)";
        if (!hasNotificationAccess(ctx)) return "Needs notification access";
        if (s == null) return "No song playing";
        String who = s.artist.isEmpty() ? s.title
                : s.artist + " – " + s.title;
        synchronized (Lyrics.class) {
            if (!currentProvider.isEmpty()) {
                String src = providerTypeLabel(currentProvider, currentTier);
                // Song + source, never the lyric line itself.
                return who + "  (" + src + ")";
            }
            if ((s.key() + "|" + fingerprint(store)).equals(fetchingKey))
                return who + " · fetching lyrics…";
        }
        if (hasOverride(store, s)) return who + " · manual match set";
        if (negativeFresh(store, s.key() + "|" + fingerprint(store)))
            return who + " · no lyrics (auto-retry soon, or Manual search)";
        return who + " · no lyrics found";
    }
    private static CancellationToken currentFetchToken;
    /** Cancel the in-flight per-song auto fetch (song change,
     *  master OFF, cache clear). Its result is then discarded:
     *  no cache, no negative entry, no current-lyric swap. */
    static void cancelCurrentFetch() {
        CancellationToken t;
        synchronized (Lyrics.class) {
            t = currentFetchToken; currentFetchToken = null;
        }
        if (t != null) t.cancel();
    }
    private static void fetchAsync(final Context ctx, final Store store,
                                   final Song s, final String key) {
        if (!masterOn(store)) return;
        final CancellationToken token =
                CancellationToken.expiringIn(FETCH_DEADLINE_MS);
        synchronized (Lyrics.class) {
            if (key.equals(fetchingKey)) return;
            fetchingKey = key;
            currentFetchToken = token;
        }
        // Fetch just began, first line not here yet: stop the
        // banner NOW (Prioritize lyric), don't wait for a tick.
        // Posted to main, so safe under the caller's Lyrics lock.
        OverlayService.lyricGateChanged();
        boolean queued = Exec.lyrics(() -> {
            Parsed result = null;
            try {
                result = fetchAll(store, s, null, token);
            } catch (CancelledException cancelled) {
                recordAttempt("fetch " + (cancelled.timedOut
                        ? "timed out (25s deadline)"
                        : "cancelled (song changed)")
                        + " · result discarded");
            } catch (Throwable t) {
                recordAttempt("fetch failed · "
                        + describeFailure(t));
            }
            boolean stale = token.isCancelled();
            synchronized (Lyrics.class) {
                if (key.equals(fetchingKey)) fetchingKey = "";
                if (currentFetchToken == token)
                    currentFetchToken = null;
                if (!stale && key.equals(currentKey)
                        && result != null) {
                    currentParsed = result;
                    currentProvider = result.provider;
                    currentTier = result.tier;
                }
            }
            if (stale || !masterOn(store)) return;
            if (result != null) {
                cachePut(store, key, result);
                clearNegative(store, key);
                Song fresh = nowPlaying(ctx);
                armIntro(store, key, result,
                        fresh != null && fresh.key().equals(s.key())
                                ? fresh.positionMs : s.positionMs,
                        false);
            } else recordNegative(store, key);
            Runnable u = onUpdate;
            if (u != null) postCallback(ctx, u);
            OverlayService.refreshNow();
        });
        if (!queued) {
            // Bounded pool full (rapid skipping): clear in-flight
            // so a later tick can retry the current song.
            token.cancel();
            synchronized (Lyrics.class) {
                if (key.equals(fetchingKey)) fetchingKey = "";
                if (currentFetchToken == token)
                    currentFetchToken = null;
            }
            DebugLog.log("LYRICS", "fetch rejected: pool busy");
        }
    }
    /** Failure wording for attempts/messages: HTTP status and
     *  size/cancel reasons surface, never a bare class name for
     *  those, and never a URL/body/key. */
    static String describeFailure(Throwable t) {
        if (t instanceof HttpException) return t.getMessage();
        if (t instanceof ResponseTooLargeException)
            return t.getMessage();
        if (t instanceof CancelledException)
            return ((CancelledException) t).timedOut
                    ? "timed out (25s deadline)" : "cancelled";
        return t == null ? "unknown"
                : t.getClass().getSimpleName();
    }
    // ---------- matching: attempts, override, negative cache ----------
    private static final List<String> lastAttempts = new ArrayList<>();
    private static String lastSongDesc = "", lastCleanedDesc = "";
    // Phase 4: titles/artists/albums seen this session, used to
    // redact the PERSISTED DebugLog copy of each attempt. The
    // in-memory diagnostics list keeps the full line (the user
    // explicitly copies diagnostics); the persisted/exported
    // debug log never carries song titles or artists.
    private static final java.util.LinkedHashSet<String>
            sensitiveStrings = new java.util.LinkedHashSet<>();
    static void registerSensitive(String... values) {
        if (values == null) return;
        synchronized (sensitiveStrings) {
            for (String v : values) {
                if (v == null) continue;
                String t = v.trim();
                if (t.length() >= 3) sensitiveStrings.add(t);
            }
            while (sensitiveStrings.size() > 200) {
                java.util.Iterator<String> it =
                        sensitiveStrings.iterator();
                it.next(); it.remove();
            }
        }
    }
    static void registerSongSensitive(Song s,
                                      LyricMatch.Cleaned cleaned) {
        if (s != null) registerSensitive(s.title, s.artist, s.album,
                s.artist + " \u2013 " + s.title);
        if (cleaned != null) registerSensitive(cleaned.title,
                cleaned.artist, cleaned.album, cleaned.describe());
    }
    /** Redact registered titles/artists (case-insensitive) plus
     *  secret patterns from a line bound for persisted DebugLog. */
    static String redactForLog(String line) {
        if (line == null) return "";
        String r = DebugLog.redactSecrets(line);
        java.util.List<String> known;
        synchronized (sensitiveStrings) {
            known = new ArrayList<>(sensitiveStrings);
        }
        // Longest first so "Artist \u2013 Title" wins over parts.
        known.sort((a, b) -> Integer.compare(b.length(), a.length()));
        for (String v : known) {
            r = r.replaceAll("(?i)" + Pattern.quote(v), "[redacted]");
        }
        return r;
    }
    static void recordAttempt(String line) {
        synchronized (lastAttempts) {
            lastAttempts.add(line);
            while (lastAttempts.size() > 60) lastAttempts.remove(0);
        }
        DebugLog.log("LYRICS", redactForLog(line));
    }
    static LyricMatch.Cleaned cleanedOf(Song s) {
        return LyricMatch.clean(s.title, s.artist, s.album);
    }
    static boolean negativeFresh(Store store, String key) {
        return LyricMatch.negativeFresh(
                LyricMatch.getNegative(store.getStr("lyrics_negative", ""), key),
                System.currentTimeMillis());
    }
    private static void recordNegative(Store store, String key) {
        store.putStr("lyrics_negative", LyricMatch.putNegative(
                store.getStr("lyrics_negative", ""), key,
                System.currentTimeMillis()));
        recordAttempt("no source accepted · short negative cache (10 min)");
    }
    private static void clearNegative(Store store, String key) {
        store.putStr("lyrics_negative", LyricMatch.removeNegative(
                store.getStr("lyrics_negative", ""), key));
    }
    static LyricMatch.OverrideRec overrideFor(Store store, Song s) {
        return s == null ? null : LyricMatch.getOverride(
                store.getStr("lyrics_overrides", ""), s.key());
    }
    static boolean hasOverride(Store store, Song s) {
        return overrideFor(store, s) != null;
    }
    static void clearOverride(Store store, Song s) {
        if (s == null) return;
        store.putStr("lyrics_overrides", LyricMatch.removeOverride(
                store.getStr("lyrics_overrides", ""), s.key()));
        dropCachedFor(store, s);
    }
    /** Remove cached match + negative for the current song so the
     *  next tick refetches (wrong-lyrics / retry). */
    static void dropCachedFor(Store store, Song s) {
        if (s == null) return;
        String key = s.key() + "|" + fingerprint(store);
        try {
            JSONObject all = cacheObj(store);
            all.remove(key);
            store.putStr("lyrics_cache", all.toString());
        } catch (Exception ignored) {}
        clearNegative(store, key);
        synchronized (Lyrics.class) {
            if (key.equals(currentKey)) {
                currentKey = ""; currentParsed = null; currentProvider = ""; currentTier = -1;
                clearIntroLocked();
            }
        }
        memoClear();
    }
    // Session exclusion (v1.8.3): candidates/sources the user
    // marked wrong for a song are not re-picked for that song
    // until the song changes. In-memory only, by design.
    private static final Map<String, Set<String>> wrongExcluded =
            new HashMap<>();
    static String exclusionIdentity(String provider, String ref,
                                    String artist, String title,
                                    long durationMs) {
        String safeRef = sanitizeOverrideRef(provider, ref);
        if (!safeRef.isEmpty())
            return provider + "|ref|" + safeRef;
        if (title != null && !title.trim().isEmpty())
            return provider + "|" + artist + "|" + title + "|"
                    + durationMs;
        return provider + "|provider";
    }
    private static synchronized void excludeWrong(Song s, String identity) {
        if (s == null || identity == null || identity.isEmpty()) return;
        Set<String> set = wrongExcluded.get(s.key());
        if (set == null) {
            set = new HashSet<>();
            wrongExcluded.put(s.key(), set);
        }
        set.add(identity);
        // Keep only the current song's exclusions (session scope).
        wrongExcluded.keySet().retainAll(
                java.util.Collections.singleton(s.key()));
    }
    private static synchronized boolean isProviderExcluded(Song s,
                                                           String id) {
        Set<String> set = s == null ? null : wrongExcluded.get(s.key());
        return set != null && set.contains(id + "|provider");
    }
    private static synchronized boolean isCandidateExcluded(Song s,
                                                            Parsed r) {
        Set<String> set = s == null ? null : wrongExcluded.get(s.key());
        if (set == null || r == null) return false;
        return set.contains(exclusionIdentity(r.provider, r.matchRef,
                r.matchArtist, r.matchTitle, r.matchDurationMs));
    }
    /** Wrong lyrics (v1.8.3): clear cache + negative + MANUAL
     *  OVERRIDE (previously the override survived and the same
     *  wrong candidate was reused at once), exclude the rejected
     *  candidate/source for this song session, refetch automatic. */
    static void wrongLyrics(Context ctx, Store store) {
        Song s = nowPlaying(ctx);
        if (s != null) {
            LyricMatch.OverrideRec o = overrideFor(store, s);
            Parsed cur; String curProvider;
            synchronized (Lyrics.class) {
                cur = currentParsed; curProvider = currentProvider;
            }
            if (o != null)
                excludeWrong(s, exclusionIdentity(o.provider, o.ref,
                        o.artist, o.title, o.durationMs));
            if (cur != null && !curProvider.isEmpty())
                excludeWrong(s, exclusionIdentity(curProvider,
                        cur.matchRef, cur.matchArtist, cur.matchTitle,
                        cur.matchDurationMs));
            if (o == null && cur == null && !curProvider.isEmpty())
                excludeWrong(s, curProvider + "|provider");
            store.putStr("lyrics_overrides", LyricMatch.removeOverride(
                    store.getStr("lyrics_overrides", ""), s.key()));
        }
        recordAttempt("user marked wrong lyrics · cache + manual "
                + "override cleared · candidate excluded for this song");
        dropCachedFor(store, s);
        OverlayService.refreshNow();
    }
    static String diagnosticsText(Context ctx, Store store) {
        Song s = nowPlaying(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("ModernOverlayInfo New UI lyrics diagnostics\n");
        sb.append("Lyrics service: ")
          .append(masterOn(store) ? "ON" : "OFF").append('\n');
        if (s == null) {
            sb.append("Now playing: none (notification access: ")
              .append(hasNotificationAccess(ctx)).append(")\n");
        } else {
            LyricMatch.Cleaned c = cleanedOf(s);
            sb.append("Raw title: ").append(s.title).append('\n');
            sb.append("Raw artist: ").append(s.artist).append('\n');
            sb.append("Raw album: ").append(s.album).append('\n');
            sb.append("Duration: ").append(s.durationMs > 0
                    ? (s.durationMs / 1000) + "s" : "unknown")
              .append(" · position ").append(s.positionMs / 1000)
              .append("s · playing ").append(s.playing).append('\n');
            sb.append("App package: ").append(s.pkg).append('\n');
            sb.append("Cleaned: ").append(c.describe()).append('\n');
            synchronized (Lyrics.class) {
                if (!currentProvider.isEmpty())
                    sb.append("Provider: ")
                      .append(providerTypeLabel(currentProvider, currentTier))
                      .append('\n');
            }
            sb.append("Queries:\n");
            for (LyricMatch.Query q : LyricMatch.queryVariants(c))
                sb.append("  [").append(q.label).append("] ")
                  .append(q.artist.isEmpty() ? "" : q.artist + " – ")
                  .append(q.title).append('\n');
            LyricMatch.OverrideRec o = overrideFor(store, s);
            sb.append("Manual match: ").append(o == null ? "none"
                    : o.provider + " · " + o.artist + " – " + o.title)
              .append('\n');
            Parsed cur;
            synchronized (Lyrics.class) { cur = currentParsed; }
            String detected = cur != null && !cur.detectedLang.isEmpty()
                    ? cur.detectedLang
                    : (cur == null ? "" : detectLang(lyricText(cur)));
            String target = store.getStr("lyrics_translate_lang", "en");
            sb.append("Lyric language: ")
              .append(detected.isEmpty() ? "unknown" : detected)
              .append(" · translate into ").append(target)
              .append(" · translation ")
              .append(sameLang(detected, target)
                      ? "skipped (same language)" : "allowed")
              .append('\n');
            sb.append("Negative cache fresh: ")
              .append(negativeFresh(store,
                      s.key() + "|" + fingerprint(store))).append('\n');
        }
        sb.append("Cache: ").append(cacheCount(store)).append(" songs")
          .append(" · auto-delete ")
          .append(cacheTtlLabel(cacheTtlDays(store))).append('\n');
        sb.append("Last attempts:\n");
        synchronized (lastAttempts) {
            if (lastAttempts.isEmpty()) sb.append("  (none yet)\n");
            for (String a : lastAttempts) sb.append("  ").append(a).append('\n');
        }
        return sb.toString();
    }

    static final int CANDIDATE_TOP_N = 10;
    static final int MANUAL_CANDIDATE_CAP = 30;
    /** A persisted override ref must be a short id or an https
     *  URL (Phase 4 Bini audit): BiniLyrics candidates can carry
     *  the FULL lyric text as ref when no lyricsUrl is given.
     *  Persisting that bloats prefs (100 overrides) and its
     *  newlines were destroyed by override serialization anyway,
     *  so raw-lyric refs are dropped and the override refetches
     *  by title/artist. http:// is upgraded to https://; other
     *  schemes / whitespace / markup are rejected. Pure. */
    static String sanitizeOverrideRef(String provider, String ref) {
        if (ref == null) return "";
        String r = ref.trim();
        if (r.isEmpty() || r.length() > 2048) return "";
        for (int i = 0; i < r.length(); i++) {
            char ch = r.charAt(i);
            if (Character.isWhitespace(ch) || ch == '<' || ch == '>')
                return "";
        }
        String low = r.toLowerCase(Locale.US);
        if (low.startsWith("http://"))
            return "https://" + r.substring(7);
        if (low.startsWith("https://")) return r;
        if (r.contains("://")) return "";
        return r; // provider id (lrclib/netease/musixmatch/...)
    }
    /** Candidate shown in manual search (parsed may load on pick). */
    static final class Cand {
        // c MUST be initialized: uninitialized c was the v1.7.3
        // BiniLyrics/LRCLib NullPointerException in diagnostics.
        LyricMatch.Candidate c = new LyricMatch.Candidate();
        Parsed parsed;
        String providerName() {
            Provider p = provider(c.providerId);
            return p == null ? c.providerId
                    : p.name + " " + tierName(c.tier);
        }
        String describe() {
            return (c.artist.isEmpty() ? "" : c.artist + " – ") + c.title;
        }
        String sub() {
            return providerName() + " · "
                    + (c.durationMs > 0 ? (c.durationMs / 1000) + "s · " : "")
                    + "score " + c.score + "% · " + c.reason;
        }
    }
    interface CandidatesCallback { void done(List<Cand> cands, String msg); }
    /** Manual search across enabled sources (one per client family),
     *  candidates scored against the edited title/artist. */
    static void manualSearch(final Context ctx, final Store store,
                             final String title,
                             final String artist, final String album,
                             final long durationMs,
                             final CandidatesCallback cb) {
        if (!masterOn(store)) {
            postCallback(ctx, () -> cb.done(
                    new ArrayList<>(),
                    "Lyrics service is OFF · turn it on first"));
            return;
        }
        final CancellationToken token =
                CancellationToken.expiringIn(FETCH_DEADLINE_MS);
        boolean queued = Exec.lyrics(() -> {
            Song s = new Song();
            s.title = title; s.artist = artist; s.album = album;
            s.durationMs = durationMs;
            registerSongSensitive(s, cleanedOf(s));
            List<Cand> out = new ArrayList<>();
            String msg;
            try {
                out = searchAllCandidates(store, s, token);
                msg = out.isEmpty() ? "No candidates found"
                        : out.size() + " candidates · tap the correct song";
            } catch (Throwable t) {
                msg = "Search failed: " + describeFailure(t);
            }
            final List<Cand> result = out; final String m = msg;
            postCallback(ctx, () -> cb.done(result, m));
        });
        if (!queued) {
            token.cancel();
            postCallback(ctx, () -> cb.done(
                    new ArrayList<>(), "Search busy · try again"));
        }
    }
    /** Apply a picked candidate: remember override for the detected
     *  song, cache its lyrics, refresh overlay. */
    static void applyCandidate(final Context ctx, final Store store,
                               final Cand cand, final TestCallback cb) {
        if (!masterOn(store)) {
            postCallback(ctx, () -> cb.done(
                    "Lyrics service is OFF · turn it on first"));
            return;
        }
        final CancellationToken token =
                CancellationToken.expiringIn(FETCH_DEADLINE_MS);
        boolean queued = Exec.lyrics(() -> {
            String msg;
            try {
                Song s = nowPlaying(ctx);
                if (s == null)
                    msg = "Play the song first, then pick "
                            + "the candidate so it can be remembered";
                else {
                    String err = applyCandidateSync(store, cand, s,
                            "manual pick", token);
                    msg = err == null
                            ? "Lyrics set: " + cand.describe() : err;
                }
            } catch (Throwable t) {
                msg = "Apply failed: " + describeFailure(t);
            }
            final String m = msg;
            postCallback(ctx, () -> {
                cb.done(m); OverlayService.refreshNow();
            });
        });
        if (!queued) {
            token.cancel();
            postCallback(ctx,
                    () -> cb.done("Lyrics busy · try again"));
        }
    }
    /** Apply one candidate for a known song (manual pick and
     *  notification Previous/Next share this): remembered as the
     *  per-song override, cached, overlay state swapped at once.
     *  Returns null on success, else a user message. Background. */
    private static String applyCandidateSync(Store store, Cand cand,
                                             Song s, String how,
                                             CancellationToken token)
            throws Exception {
        if (!masterOn(store)) return "Lyrics service is OFF";
        registerSensitive(cand.c.title, cand.c.artist, cand.c.album,
                cand.describe());
        registerSongSensitive(s, cleanedOf(s));
        Parsed parsed = cand.parsed != null ? copyParsed(cand.parsed)
                : fetchCandidateParsed(store, cand.c, token);
        if (parsed == null || (parsed.lines.isEmpty()
                && parsed.plain.trim().isEmpty()))
            return "That candidate returned no lyrics";
        Provider p = provider(cand.c.providerId);
        if (!finalizeTier(p, parsed))
            return "That candidate cannot serve "
                    + (p == null ? "lyrics" : tierName(p.tier) + " lyrics");
        parsed.provider = cand.c.providerId;
        parsed.matchScore = cand.c.score;
        parsed.matchAssumed = cand.c.noMetadata;
        parsed.matchRef = sanitizeOverrideRef(cand.c.providerId,
                cand.c.ref);
        cand.c.tier = parsed.tier; // actual delivered tier
        if (parsed.matchTitle.trim().isEmpty())
            parsed.matchTitle = cand.c.title;
        if (parsed.matchArtist.trim().isEmpty())
            parsed.matchArtist = cand.c.artist;
        if (parsed.matchAlbum.trim().isEmpty())
            parsed.matchAlbum = cand.c.album;
        if (parsed.matchDurationMs <= 0)
            parsed.matchDurationMs = cand.c.durationMs;
        maybeGoogleTranslate(store, parsed, token);
        if (!masterOn(store)) return "Lyrics service is OFF";
        // Timed-out cycle: never swap state late; the old lyric
        // kept playing the whole time and stays.
        if (token != null && token.isCancelled())
            return "Lyric search timed out · kept current lyric";
        LyricMatch.OverrideRec r = new LyricMatch.OverrideRec();
        r.provider = cand.c.providerId;
        // No-metadata candidate: remember the cleaned song identity
        // instead of empty title/artist (diagnostics showed " ·  – ").
        LyricMatch.Cleaned cleanedSong = cleanedOf(s);
        r.title = cand.c.title.trim().isEmpty()
                ? cleanedSong.title : cand.c.title;
        r.artist = cand.c.artist.trim().isEmpty()
                ? cleanedSong.artist : cand.c.artist;
        r.album = cand.c.album;
        r.durationMs = cand.c.durationMs;
        r.ref = sanitizeOverrideRef(cand.c.providerId, cand.c.ref);
        store.putStr("lyrics_overrides",
                LyricMatch.putOverride(store.getStr(
                        "lyrics_overrides", ""), s.key(), r));
        String key = s.key() + "|" + fingerprint(store);
        cachePut(store, key, parsed);
        clearNegative(store, key);
        synchronized (Lyrics.class) {
            currentKey = key; currentParsed = parsed;
            currentProvider = parsed.provider;
            currentTier = parsed.tier;
        }
        armIntro(store, key, parsed, s.positionMs, true);
        recordAttempt(how + " " + cand.c.providerId
                + " score " + cand.c.score + " · " + cand.describe());
        return null;
    }

    // ---------- notification Previous/Next lyric (v1.8.1) ----------
    /** Pure wrap-around index for candidate cycling. current=-1
     *  (auto pick not in list) starts at an end. */
    static int cycleIndex(int current, int size, int dir) {
        if (size <= 0) return -1;
        if (current < 0 || current >= size)
            return dir < 0 ? size - 1 : 0;
        return ((current + (dir < 0 ? -1 : 1)) % size + size) % size;
    }
    static String candidateIdentity(Cand cand) {
        if (cand == null || cand.c == null) return "";
        return cand.c.providerId + "|"
                + sanitizeOverrideRef(cand.c.providerId, cand.c.ref)
                + "|" + cand.c.artist + "|" + cand.c.title + "|"
                + cand.c.durationMs;
    }
    /** Accepted candidates only, deduped, order preserved. */
    static List<Cand> cycleCandidates(List<Cand> in) {
        List<Cand> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (in != null) for (Cand cand : in) {
            if (cand == null || cand.c == null) continue;
            if (!LyricMatch.accept(cand.c.score)
                    && !(cand.c.noMetadata && cand.c.score >= 55))
                continue;
            if (seen.add(candidateIdentity(cand))) out.add(cand);
        }
        return out;
    }
    private static int currentCandidateIndex(Store store, Song s,
                                             List<Cand> cands) {
        LyricMatch.OverrideRec o = overrideFor(store, s);
        if (o != null) {
            for (int i = 0; i < cands.size(); i++) {
                Cand c = cands.get(i);
                if (!c.c.providerId.equals(o.provider)) continue;
                if (!o.ref.isEmpty() && o.ref.equals(c.c.ref)) return i;
                if (o.title.equals(c.c.title)
                        && o.artist.equals(c.c.artist)) return i;
            }
        }
        String cur;
        synchronized (Lyrics.class) { cur = currentProvider; }
        if (!cur.isEmpty())
            for (int i = 0; i < cands.size(); i++)
                if (cur.equals(cands.get(i).c.providerId)) return i;
        return -1;
    }
    private static boolean cycling = false;
    private static int cycleGeneration = 0;
    static final long CYCLE_TIMEOUT_MS = 25000;
    /** Pure deadline check (0 = no deadline). */
    static boolean cycleTimedOut(long deadlineMs, long nowMs) {
        return deadlineMs > 0 && nowMs >= deadlineMs;
    }
    /** Select another lyric (wrong timing): fetch alternatives
     *  across sources, step Previous/Next from the current one,
     *  remember the pick per song, update the overlay at once.
     *  v1.8.3 stuck fix: overall deadline + watchdog, the old
     *  lyric keeps ticking until a new candidate is fully ready,
     *  failure/timeout restores the old lyric + notification, and
     *  the cycling state always clears (generation-guarded so a
     *  late thread cannot swap state after the watchdog fired). */
    static void cycleCandidate(final Context ctx, final Store store,
                               final int dir, final TestCallback cb) {
        if (!masterOn(store)) {
            postCallback(ctx,
                    () -> cb.done("Lyrics service is OFF"));
            return;
        }
        final int gen;
        synchronized (Lyrics.class) {
            if (cycling) {
                postCallback(ctx,
                        () -> cb.done("Searching other lyrics…"));
                return;
            }
            cycling = true;
            gen = ++cycleGeneration;
        }
        final long deadline = System.currentTimeMillis()
                + CYCLE_TIMEOUT_MS;
        final CancellationToken token =
                CancellationToken.withDeadline(deadline);
        final java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable[] watchdog = new Runnable[1];
        watchdog[0] = () -> {
            synchronized (Lyrics.class) {
                if (gen != cycleGeneration || !cycling) return;
                cycling = false;
                cycleGeneration++; // late thread must not apply
            }
            token.cancel(); // disconnect in-flight HTTP at once
            clearIntro();
            if (done.compareAndSet(false, true)) {
                recordAttempt("notification cycle watchdog · timed out, "
                        + "kept current lyric");
                if (!activityDestroyed(ctx))
                    cb.done("Lyric search timed out · kept current lyric");
                OverlayService.refreshNow();
            }
        };
        main.postDelayed(watchdog[0], CYCLE_TIMEOUT_MS + 1000);
        boolean queued = Exec.lyrics(() -> {
            String msg;
            try {
                Song s = nowPlaying(ctx);
                if (s == null) msg = "No song playing";
                else {
                    List<Cand> cands = cycleCandidates(
                            searchAllCandidates(store, s, token));
                    if (cycleTimedOut(deadline,
                            System.currentTimeMillis()))
                        msg = "Lyric search timed out · kept current lyric";
                    else if (cands.size() <= 1)
                        msg = "No other lyric found for this song";
                    else {
                        int cur = currentCandidateIndex(store, s, cands);
                        int idx = cycleIndex(cur, cands.size(), dir);
                        msg = "No other lyric could be loaded";
                        // Try in cycle order until one really loads.
                        for (int tried = 0; tried < cands.size();
                                tried++) {
                            if (cycleTimedOut(deadline,
                                    System.currentTimeMillis())) {
                                msg = "Lyric search timed out · "
                                        + "kept current lyric";
                                break;
                            }
                            synchronized (Lyrics.class) {
                                if (gen != cycleGeneration) break;
                            }
                            if (idx == cur) {
                                idx = cycleIndex(idx, cands.size(), dir);
                                continue;
                            }
                            Cand cand = cands.get(idx);
                            String err = applyCandidateSync(store, cand,
                                    s, dir < 0 ? "notification previous"
                                               : "notification next",
                                    token);
                            if (err == null) {
                                msg = "Lyric " + (idx + 1) + "/"
                                        + cands.size() + " · "
                                        + cand.providerName() + " · "
                                        + cand.describe();
                                break;
                            }
                            if (err.contains("timed out")) {
                                msg = err;
                                break;
                            }
                            idx = cycleIndex(idx, cands.size(), dir);
                        }
                    }
                }
            } catch (Throwable t) {
                msg = "Lyric search failed: " + describeFailure(t)
                        + " · kept current lyric";
            } finally {
                synchronized (Lyrics.class) {
                    if (gen == cycleGeneration) cycling = false;
                }
            }
            final String m = msg;
            main.post(() -> {
                main.removeCallbacks(watchdog[0]);
                if (done.compareAndSet(false, true)) {
                    if (!activityDestroyed(ctx)) cb.done(m);
                    OverlayService.refreshNow();
                }
            });
        });
        if (!queued) {
            synchronized (Lyrics.class) {
                if (gen == cycleGeneration) {
                    cycling = false; cycleGeneration++;
                }
            }
            token.cancel();
            main.removeCallbacks(watchdog[0]);
            if (done.compareAndSet(false, true))
                postCallback(ctx, () -> cb.done(
                        "Lyric search busy · kept current lyric"));
        }
    }
    /** What the lyric notification shows; null = no lyric is
     *  displaying, so no lyric notification at all. */
    static final class NotifInfo {
        String song = "", line = "", source = "", key = "";
    }
    static NotifInfo notificationInfo(Context ctx, Store store) {
        Song s = nowPlaying(ctx);
        return notificationInfo(store, s, displayLines(ctx, store, s));
    }
    static NotifInfo notificationInfo(Store store, Song s, String[] d) {
        if (!masterOn(store)) return null;
        if (d == null || d[0].trim().isEmpty()) return null;
        if (s == null) return null;
        NotifInfo info = new NotifInfo();
        info.song = s.artist.isEmpty() ? s.title
                : s.artist + " – " + s.title;
        info.line = d[0].trim();
        if (!d[1].trim().isEmpty()
                && store.getBool("lyrics_trans_second_line", true))
            info.line += "\n" + d[1].trim();
        String cur; int curTier;
        synchronized (Lyrics.class) {
            cur = currentProvider; curTier = currentTier;
        }
        info.source = providerTypeLabel(cur, curTier);
        info.key = s.key() + "|" + info.source + "|" + info.line;
        return info;
    }
    /** Actual tier a result delivers, capped at the provider tier.
     *  Syllable needs timed parts the source claims as syllable;
     *  parts without that claim are word; timed lines are line;
     *  untimed text is plain. Pure. */
    static int deliveredTier(int providerTier, boolean hasLines,
                             boolean hasParts, boolean hasPlain,
                             int sourceTier) {
        int delivered;
        if (hasLines && hasParts)
            delivered = sourceTier >= TIER_SYLLABLE ? TIER_SYLLABLE
                    : TIER_WORD;
        else if (hasLines) delivered = TIER_LINE;
        else if (hasPlain) delivered = TIER_PLAIN;
        else return -1;
        return Math.min(delivered, providerTier);
    }
    /** Tier honesty/downgrade shared by auto + manual paths
     *  (v1.8.3): a syllable source returning word/line timing is
     *  ACCEPTED at the delivered tier instead of rejected — the
     *  Ghea Indrawari case lost an exact Unison match (score 85)
     *  this way and fell through to a no-metadata candidate.
     *  Returns false only when there is no usable lyric text. */
    private static boolean finalizeTier(Provider p, Parsed r) {
        if (p == null || r == null) return false;
        int delivered = deliveredTier(p.tier, !r.lines.isEmpty(),
                r.hasParts(), !r.plain.trim().isEmpty(), r.sourceTier);
        if (delivered < 0) return false;
        if (delivered <= TIER_LINE)
            for (Line l : r.lines) l.parts.clear();
        if (delivered == TIER_PLAIN && r.plain.trim().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Line l : r.lines) sb.append(l.text).append('\n');
            r.plain = sb.toString(); r.lines.clear();
        }
        r.tier = delivered;
        return true;
    }
    /** Is candidate a better pick than the held fallback? Higher
     *  tier wins only at a comparable score (within 15); a much
     *  better score wins at any tier; metadata-backed beats an
     *  assumed no-metadata score unless far behind. Pure. */
    static boolean betterResult(int bestScore, int bestTier,
                                boolean bestAssumed, int candScore,
                                int candTier, boolean candAssumed) {
        if (bestScore < 0) return true;
        if (bestAssumed && !candAssumed)
            return candScore >= bestScore - 25;
        if (candAssumed && !bestAssumed)
            return candScore > bestScore + 25;
        if (candTier > bestTier) return candScore >= bestScore - 15;
        if (candTier < bestTier) return candScore > bestScore + 15;
        return candScore > bestScore;
    }
    /** Score for a search hit with NO title/artist metadata: only
     *  duration evidence counts, and even then it stays a deferred
     *  fallback in the auto chain. Pure. */
    static int noMetadataScore(long songDurationMs, long candDurationMs) {
        if (songDurationMs > 0 && candDurationMs > 0) {
            long diffS = Math.abs(songDurationMs - candDurationMs) / 1000;
            if (diffS <= 2) return 68;
            if (diffS <= 5) return 64;
            if (diffS <= 10) return 58;
        }
        return 55;
    }

    /** Try sources in user order; first accepted match for its tier
     *  wins. Manual override first. Low scores are rejected and the
     *  next source is tried — never show a wrong version. */
    static Parsed fetchAll(Store store, Song s, String onlyId,
                           CancellationToken token)
            throws CancelledException, HttpException {
        if (!masterOn(store)) return null; // no network while OFF
        boolean allowPlain = !store.getBool("lyrics_synced_only", false)
                && store.getBool("lyrics_allow_plain", true);
        LyricMatch.Cleaned cleaned = cleanedOf(s);
        registerSongSensitive(s, cleaned);
        lastSongDesc = s.artist + " – " + s.title;
        lastCleanedDesc = cleaned.describe();
        recordAttempt("song " + lastSongDesc + " · cleaned "
                + lastCleanedDesc + " · dur "
                + (s.durationMs > 0 ? (s.durationMs / 1000) + "s" : "?"));
        if (onlyId == null) {
            LyricMatch.OverrideRec o = overrideFor(store, s);
            if (o != null) {
                try {
                    token.check();
                    Parsed r = fetchOverride(store, o, token);
                    Provider p = provider(o.provider);
                    if (r != null && finalizeTier(p, r)) {
                        r.provider = o.provider;
                        if (r.matchTitle.trim().isEmpty())
                            r.matchTitle = cleaned.title;
                        if (r.matchArtist.trim().isEmpty())
                            r.matchArtist = cleaned.artist;
                        r.matchRef = sanitizeOverrideRef(
                                o.provider, o.ref);
                        recordAttempt("manual match used · " + o.provider
                                + " · " + o.artist + " – " + o.title);
                        maybeGoogleTranslate(store, r, token);
                        return r;
                    }
                    recordAttempt("manual match returned nothing · "
                            + o.provider);
                } catch (CancelledException cancelled) {
                    throw cancelled;
                } catch (Throwable t) {
                    if (t instanceof HttpException)
                        noteHttpCooldown(o.provider,
                                (HttpException) t);
                    recordAttempt("manual match failed · " + o.provider
                            + " · " + describeFailure(t));
                }
            }
        }
        // Two passes: pass 1 sends the CLEANED title/artist to every
        // enabled source first (exact sources: cleaned query only;
        // search sources auto-pick their best scored candidate), so a
        // slow/no-result early source cannot block LRCLib etc. Pass 2
        // retries exact sources with the other query variants.
        // v1.8.3: a downgraded-tier result (syllable source gave
        // word/line) or an assumed no-metadata candidate is HELD as
        // fallback while higher-tier / metadata-backed sources are
        // still tried; it is never rejected for tier alone, and a
        // no-metadata score never beats an exact metadata match.
        Parsed best = null;
        boolean bestDeferred = false;
        for (int pass = 1; pass <= 2; pass++) {
        if (pass == 2 && onlyId == null)
            recordAttempt("auto pass 2 · query variants for exact sources");
        for (String id : order(store)) {
            token.check();
            if (!masterOn(store)) return best;
            if (onlyId != null && !onlyId.equals(id)) continue;
            Provider p = provider(id);
            // onlyId = provider Test: run even if the source switch
            // is OFF, so Test always gives a real answer.
            if (p == null || !p.usable
                    || (onlyId == null && !enabled(store, id))) continue;
            if (p.tier == TIER_PLAIN && !allowPlain && onlyId == null)
                continue;
            if (best != null && onlyId == null
                    && p.tier <= best.tier && !bestDeferred)
                continue; // cannot beat the held fallback
            if (onlyId == null && isProviderExcluded(s, id)) {
                recordAttempt(id + " skipped · marked wrong for this song");
                continue;
            }
            if (p.needsKey && apiKey(store, id).isEmpty()) {
                recordAttempt(id + " skipped · needs API key");
                continue;
            }
            if (onlyId == null) {
                long cool = cooldownRemainingMs(id);
                if (cool > 0) {
                    recordAttempt(id + " skipped · rate limited, "
                            + "retry in "
                            + Math.max(1, (cool + 999) / 1000) + "s");
                    continue;
                }
            }
            try {
                Parsed r = fetchSource(store, p, s, cleaned, pass,
                        token);
                if (r == null) continue;
                boolean assumedFallback = r.matchAssumed
                        && r.matchScore >= 55;
                if (r.matchScore >= 0 && !LyricMatch.accept(r.matchScore)
                        && !assumedFallback) {
                    recordAttempt(id + " rejected · score " + r.matchScore
                            + " < " + LyricMatch.THRESHOLD + " · "
                            + r.matchInfo);
                    continue;
                }
                if (!finalizeTier(p, r)) {
                    recordAttempt(id + " rejected · no usable lyric text");
                    continue;
                }
                if (r.tier == TIER_PLAIN && !allowPlain && onlyId == null) {
                    recordAttempt(id + " rejected · plain only, synced required");
                    continue;
                }
                r.provider = id;
                if (onlyId == null && isCandidateExcluded(s, r)) {
                    recordAttempt(id + " skipped · candidate marked wrong");
                    continue;
                }
                boolean downgraded = r.tier < p.tier;
                // Defer assumed scores only for search candidates
                // (have a ref) and plain results: an exact synced
                // endpoint answering the cleaned query is trusted,
                // but plain assumed must not beat held synced.
                boolean deferAssumed = r.matchAssumed
                        && (r.tier == TIER_PLAIN || !r.matchRef.isEmpty());
                if (onlyId != null
                        || (best == null && !downgraded && !deferAssumed)) {
                    recordAttempt(id + " accepted · score " + r.matchScore
                            + " · " + tierName(r.tier) + " · " + r.matchInfo);
                    maybeGoogleTranslate(store, r, token);
                    return r;
                }
                if (best == null || betterResult(best.matchScore, best.tier,
                        bestDeferred, r.matchScore, r.tier,
                        deferAssumed)) {
                    if (!downgraded && !deferAssumed) {
                        recordAttempt(id + " accepted · score "
                                + r.matchScore + " · " + tierName(r.tier)
                                + " · beats held fallback · " + r.matchInfo);
                        maybeGoogleTranslate(store, r, token);
                        return r;
                    }
                    best = r;
                    bestDeferred = deferAssumed;
                    recordAttempt(id + " held as fallback · score "
                            + r.matchScore + " · delivered "
                            + tierName(r.tier) + (downgraded
                                ? " (downgraded from " + tierName(p.tier) + ")"
                                : "") + (deferAssumed
                                ? " · no metadata, deferred" : "")
                            + " · " + r.matchInfo);
                } else {
                    recordAttempt(id + " not better than held "
                            + best.provider + " · score " + r.matchScore
                            + " · " + tierName(r.tier));
                }
            } catch (CancelledException cancelled) {
                throw cancelled; // never swallow cancellation
            } catch (Throwable t) {
                if (t instanceof HttpException)
                    noteHttpCooldown(id, (HttpException) t);
                recordAttempt(id + " failed · "
                        + describeFailure(t));
                // Provider Test surfaces the HTTP status to the
                // user instead of a generic "no lyrics".
                if (onlyId != null && t instanceof HttpException)
                    throw (HttpException) t;
            }
        }
        }
        if (best != null) {
            recordAttempt(best.provider + " accepted (fallback) · score "
                    + best.matchScore + " · " + tierName(best.tier)
                    + " · " + best.matchInfo);
            maybeGoogleTranslate(store, best, token);
        }
        return best;
    }
    private static Parsed fetchOverride(Store store,
                                        LyricMatch.OverrideRec o,
                                        CancellationToken token)
            throws Exception {
        LyricMatch.Candidate c = new LyricMatch.Candidate();
        c.providerId = o.provider; c.title = o.title; c.artist = o.artist;
        c.album = o.album; c.durationMs = o.durationMs;
        c.ref = sanitizeOverrideRef(o.provider, o.ref);
        registerSensitive(o.title, o.artist, o.album);
        Provider p = provider(o.provider);
        c.tier = p == null ? TIER_LINE : p.tier;
        Parsed r = fetchCandidateParsed(store, c, token);
        if (r != null && (!r.lines.isEmpty()
                || !r.plain.trim().isEmpty())) return r;
        if (p == null) return null;
        Song s = new Song();
        s.title = o.title; s.artist = o.artist; s.album = o.album;
        s.durationMs = o.durationMs;
        return fetchSource(store, p, s, cleanedOf(s), 1, token);
    }
    static String lyricText(Parsed r) {
        StringBuilder sb = new StringBuilder();
        if (r != null) for (Line l : r.lines) sb.append(l.text).append(' ');
        if (sb.length() == 0 && r != null) sb.append(r.plain);
        return sb.toString();
    }
    /** Same-language translation skip + romanization-of-Latin skip.
     *  Sets detectedLang/transSkipped; clears provider translation
     *  when it is in the target language already. */
    static void applyLangSkip(Store store, Parsed r) {
        if (r == null) return;
        r.detectedLang = detectLang(lyricText(r));
        String target = store.getStr("lyrics_translate_lang", "en");
        r.transSkipped = store.getBool("lyrics_translation", false)
                && sameLang(r.detectedLang, target);
        if (r.transSkipped) {
            for (Line l : r.lines) l.trans = "";
            recordAttempt("translation skipped · lyric language "
                    + r.detectedLang + " = target " + target);
        }
    }
    static final int TRANSLATE_CHUNK_CHARS = 1500;
    /** Pure line ranges for chunked translation: whole lines,
     *  each chunk's joined length <= maxChars (a single longer
     *  line forms its own chunk). */
    static List<int[]> translateChunkRanges(List<String> lines,
                                            int maxChars) {
        List<int[]> out = new ArrayList<>();
        if (lines == null || lines.isEmpty()) return out;
        int start = 0, len = 0;
        for (int i = 0; i < lines.size(); i++) {
            int add = (lines.get(i) == null ? 0
                    : lines.get(i).length()) + 1;
            if (i > start && len + add > maxChars) {
                out.add(new int[]{start, i});
                start = i; len = 0;
            }
            len += add;
        }
        out.add(new int[]{start, lines.size()});
        return out;
    }
    /** Google Translate fallback (opt-in only). Phase 4: lyric
     *  text is sent in a POST form body, chunked by lines --
     *  never in a GET query string (URLs are logged by proxies/
     *  servers and capped in length). No GET fallback on failure:
     *  the provider translation / untranslated lyric stays. */
    private static void maybeGoogleTranslate(Store store, Parsed r,
                                             CancellationToken token)
            throws CancelledException {
        applyLangSkip(store, r);
        if (r.transSkipped) return;
        if (!store.getBool("lyrics_translation", false)
                || !store.getBool("lyrics_google_translate", false)) return;
        boolean anyTrans = false;
        for (Line l : r.lines) if (!l.trans.trim().isEmpty()) anyTrans = true;
        if (anyTrans || r.lines.isEmpty()) return;
        try {
            String lang = store.getStr("lyrics_translate_lang", "en");
            List<String> texts = new ArrayList<>();
            for (Line l : r.lines) texts.add(l.text);
            for (int[] range : translateChunkRanges(texts,
                    TRANSLATE_CHUNK_CHARS)) {
                token.check();
                StringBuilder q = new StringBuilder();
                for (int i = range[0]; i < range[1]; i++)
                    q.append(texts.get(i)).append('\n');
                String form = "client=gtx&sl=auto&tl=" + enc(lang)
                        + "&dt=t&q=" + enc(q.toString());
                String body = httpPostForm(
                        "https://translate.googleapis.com"
                        + "/translate_a/single", form, token);
                JSONArray root = new JSONArray(body);
                JSONArray segs = root.optJSONArray(0);
                if (segs == null) continue;
                StringBuilder all = new StringBuilder();
                for (int i = 0; i < segs.length(); i++) {
                    JSONArray seg = segs.optJSONArray(i);
                    if (seg != null) all.append(seg.optString(0, ""));
                }
                String[] translated = all.toString().split("\n", -1);
                for (int i = 0; i < Math.min(range[1] - range[0],
                        translated.length); i++)
                    r.lines.get(range[0] + i).trans =
                            translated[i].trim();
            }
            recordAttempt("google translate via POST (chunked)");
        } catch (CancelledException cancelled) {
            throw cancelled;
        } catch (Throwable t) {
            DebugLog.log("LYRICS", "google translate failed · "
                    + describeFailure(t)
                    + " · keeping untranslated lyric");
            recordAttempt("google translate failed · "
                    + describeFailure(t)
                    + " · keeping untranslated lyric");
        }
    }
    interface TestCallback { void done(String message); }
    static void testProvider(final Context ctx, final Store store,
                             final String id, final TestCallback cb) {
        final CancellationToken token =
                CancellationToken.expiringIn(FETCH_DEADLINE_MS);
        boolean queued = Exec.lyrics(() -> {
            String msg;
            Provider p = provider(id);
            if (!masterOn(store))
                msg = "Lyrics service is OFF · turn it on first";
            else if (p == null) msg = "Unknown source";
            else if (!p.usable) msg = p.name + " " + tierName(p.tier)
                    + ": " + p.note;
            else if (p.needsKey && apiKey(store, id).isEmpty())
                msg = p.name + ": add API key first";
            else {
                Song s = nowPlaying(ctx);
                if (s == null) {
                    s = new Song();
                    s.title = "Imagine"; s.artist = "John Lennon";
                    s.album = "Imagine"; s.durationMs = 183000;
                }
                // Test uses the same cleaned title/artist + query
                // variants + scoring as automatic matching (embedded
                // artist parsed, channel ignored) — never raw metadata.
                // Fresh fetch: ignore memoized misses from the auto
                // chain so Test reflects the source right now.
                memoClear();
                String cleaned = cleanedOf(s).describe();
                Parsed r = null;
                String httpError = null;
                try {
                    r = fetchAll(store, s, id, token);
                } catch (Throwable t) {
                    httpError = describeFailure(t);
                }
                msg = httpError != null
                        ? p.name + " " + tierName(p.tier) + ": "
                          + httpError
                        : r == null
                        ? p.name + " " + tierName(p.tier)
                          + ": no lyrics for " + cleaned
                        : p.name + " " + tierName(r.tier) + ": OK · "
                          + (r.lines.isEmpty() ? "plain"
                             : r.lines.size() + " lines")
                          + (r.matchScore >= 0
                             ? " · score " + r.matchScore + "%" : "")
                          + " for " + cleaned;
            }
            final String m = msg;
            postCallback(ctx, () -> cb.done(m));
        });
        if (!queued) {
            token.cancel();
            postCallback(ctx,
                    () -> cb.done("Lyrics busy · try again"));
        }
    }

    // ---------- source HTTP clients (search-first + scored) ----------
    private static String familyOf(String id) {
        if (id.startsWith("bl_")) return "better";
        if (id.startsWith("unison_")) return "unison";
        if (id.startsWith("bini_")) return "bini";
        if (id.startsWith("netease_")) return "netease";
        if (id.startsWith("lrclib_")) return "lrclib";
        if (id.startsWith("musixmatch")) return "musixmatch";
        return id; // qq_word, kugou_line are their own endpoints
    }
    private static boolean isSearchFamily(String family) {
        return family.equals("lrclib") || family.equals("bini")
                || family.equals("netease") || family.equals("musixmatch");
    }
    // Short memo so tier siblings (word/line/plain of one client)
    // and manual+auto searches do not refetch the same song.
    private static final Map<String, Object[]> memo = new HashMap<>();
    private static synchronized Object memoGet(String key) {
        Object[] e = memo.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() - (Long) e[1] > 5 * 60 * 1000L) {
            memo.remove(key); return null;
        }
        return e[0];
    }
    private static synchronized void memoPut(String key, Object v) {
        if (v != null) memo.put(key,
                new Object[]{v, System.currentTimeMillis()});
    }
    private static synchronized void memoClear() { memo.clear(); }
    private static Parsed copyParsed(Parsed p) {
        if (p == null) return null;
        Parsed c = new Parsed();
        c.plain = p.plain; c.tier = p.tier; c.provider = p.provider;
        c.matchScore = p.matchScore; c.sourceTier = p.sourceTier;
        c.matchInfo = p.matchInfo; c.matchTitle = p.matchTitle;
        c.matchArtist = p.matchArtist; c.matchAlbum = p.matchAlbum;
        c.matchDurationMs = p.matchDurationMs;
        c.matchAssumed = p.matchAssumed; c.matchRef = p.matchRef;
        c.detectedLang = p.detectedLang; c.transSkipped = p.transSkipped;
        for (Line l : p.lines) {
            Line nl = new Line(l.atMs, l.endMs, l.text);
            nl.roman = l.roman; nl.trans = l.trans;
            nl.parts.addAll(l.parts);
            c.lines.add(nl);
        }
        return c;
    }
    private static Song songFromQuery(LyricMatch.Query q, long durationMs) {
        Song s = new Song();
        s.title = q.title; s.artist = q.artist; s.album = q.album;
        s.durationMs = durationMs;
        return s;
    }
    private static void scoreParsed(LyricMatch.Cleaned cleaned, Song song,
                                    Parsed r, LyricMatch.Query q) {
        registerSensitive(r.matchTitle, r.matchArtist, r.matchAlbum,
                r.matchArtist + " \u2013 " + r.matchTitle);
        if (!r.matchTitle.trim().isEmpty()) {
            LyricMatch.Score sc = LyricMatch.score(cleaned, song.durationMs,
                    r.matchTitle, r.matchArtist, r.matchAlbum,
                    r.matchDurationMs);
            r.matchScore = sc.value;
            r.matchInfo = q.label + " · " + sc.reason + " · matched "
                    + r.matchArtist + " – " + r.matchTitle;
        } else {
            r.matchScore = q.assumedScore;
            r.matchAssumed = true;
            r.matchInfo = q.label + " query · provider gave no metadata";
        }
    }
    private static Parsed fetchSource(Store store, Provider p, Song s,
                                      LyricMatch.Cleaned cleaned, int pass,
                                      CancellationToken token)
            throws Exception {
        token.check();
        String family = familyOf(p.id);
        if (isSearchFamily(family)) {
            if (pass == 2) return null; // already auto-picked in pass 1
            List<Cand> cands = candidatesFor(store, p, s, cleaned,
                    token);
            if (cands.isEmpty()) {
                recordAttempt(p.id + " · no candidates");
                return null;
            }
            Cand best = cands.get(0);
            recordAttempt(p.id + " · " + cands.size() + " candidates · best "
                    + best.c.score + "% " + best.describe());
            if (!LyricMatch.accept(best.c.score)
                    && !(best.c.noMetadata && best.c.score >= 55)) {
                Parsed stub = new Parsed();
                stub.matchScore = best.c.score;
                stub.matchInfo = best.c.reason + " · " + best.describe();
                return stub;
            }
            Parsed r = best.parsed != null ? copyParsed(best.parsed)
                    : fetchCandidateParsed(store, best.c, token);
            if (r == null) return null;
            r.matchScore = best.c.score;
            r.matchAssumed = best.c.noMetadata;
            r.matchRef = sanitizeOverrideRef(p.id, best.c.ref);
            if (r.matchTitle.trim().isEmpty()) r.matchTitle = best.c.title;
            if (r.matchArtist.trim().isEmpty())
                r.matchArtist = best.c.artist;
            if (r.matchDurationMs <= 0)
                r.matchDurationMs = best.c.durationMs;
            r.matchInfo = best.c.reason + " · " + best.describe();
            return r;
        }
        // Exact-parameter sources: try query variants in order.
        Parsed bestRejected = null;
        List<LyricMatch.Query> variants = LyricMatch.queryVariants(cleaned);
        int tried = 0;
        for (LyricMatch.Query q : variants) {
            token.check();
            boolean cleanedQuery = q.label.equals("cleaned");
            if (pass == 1 && !cleanedQuery) continue;
            if (pass == 2 && cleanedQuery) continue;
            if (tried >= 5) break;
            if (q.label.equals("title only") && !cleaned.artist.isEmpty()
                    && tried >= 3) continue;
            tried++;
            String memoKey = "exact|" + family + "|" + s.key()
                    + "|" + q.label;
            Parsed r = copyParsed((Parsed) memoGet(memoKey));
            if (r == null) {
                r = exactFetch(store, p, songFromQuery(q, s.durationMs),
                        token);
                // Memoize misses too: tier siblings (syllable/word/
                // line of one client) must not refetch a no-result.
                memoPut(memoKey, r == null ? new Parsed()
                        : copyParsed(r));
            }
            if (r == null || (r.lines.isEmpty()
                    && r.plain.trim().isEmpty())) {
                recordAttempt(p.id + " [" + q.label + "] · no result");
                continue;
            }
            scoreParsed(cleaned, s, r, q);
            recordAttempt(p.id + " [" + q.label + "] · score "
                    + r.matchScore + " · " + r.matchInfo);
            if (LyricMatch.accept(r.matchScore)) return r;
            if (bestRejected == null
                    || r.matchScore > bestRejected.matchScore)
                bestRejected = r;
        }
        return bestRejected;
    }
    private static List<Cand> candidatesFor(Store store, Provider p, Song s,
                                            LyricMatch.Cleaned cleaned,
                                            CancellationToken token)
            throws Exception {
        token.check();
        String family = familyOf(p.id);
        String memoKey = "cands|" + family + "|" + s.key() + "|" + cleaned.describe();
        @SuppressWarnings("unchecked")
        List<Cand> cached = (List<Cand>) memoGet(memoKey);
        if (cached != null) return cached;
        List<Cand> out;
        switch (family) {
            case "lrclib": out = lrclibCandidates(s, cleaned, token); break;
            case "bini": out = biniCandidates(s, cleaned, token); break;
            case "netease": out = neteaseCandidates(s, cleaned, token); break;
            case "musixmatch":
                out = musixmatchCandidates(store, s, cleaned, token); break;
            default: out = new ArrayList<>();
        }
        if (out == null) out = new ArrayList<>();
        out.removeIf(cand -> cand == null || cand.c == null);
        for (Cand cand : out) {
            if (cand.c.title == null) cand.c.title = "";
            if (cand.c.artist == null) cand.c.artist = "";
            if (cand.c.album == null) cand.c.album = "";
            if (cand.c.ref == null) cand.c.ref = "";
            cand.c.providerId = p.id;
            cand.c.tier = p.tier;
            registerSensitive(cand.c.title, cand.c.artist,
                    cand.c.album, cand.describe());
            LyricMatch.Score sc = LyricMatch.score(cleaned, s.durationMs,
                    cand.c.title, cand.c.artist, cand.c.album,
                    cand.c.durationMs);
            // Candidate with no metadata at all (v1.8.3): only
            // duration evidence counts and the auto chain defers it
            // behind every metadata-backed match.
            if (cand.c.title.trim().isEmpty()
                    && cand.c.artist.trim().isEmpty()) {
                cand.c.noMetadata = true;
                cand.c.score = noMetadataScore(s.durationMs,
                        cand.c.durationMs);
                cand.c.reason = "no candidate metadata · deferred fallback";
            } else {
                cand.c.score = sc.value;
                cand.c.reason = sc.reason;
            }
        }
        Collections.sort(out, (a, b) ->
                Integer.compare(b.c.score, a.c.score));
        // Top-N cap (Phase 4): a search family never retains /
        // memoizes an unbounded candidate list.
        if (out.size() > CANDIDATE_TOP_N)
            out = new ArrayList<>(out.subList(0, CANDIDATE_TOP_N));
        memoPut(memoKey, out);
        return out;
    }
    private static List<Cand> searchAllCandidates(Store store, Song s,
                                                  CancellationToken token)
            throws Exception {
        LyricMatch.Cleaned cleaned = cleanedOf(s);
        registerSongSensitive(s, cleaned);
        recordAttempt("manual search · " + s.artist + " – " + s.title
                + " · cleaned " + cleaned.describe());
        List<Cand> out = new ArrayList<>();
        Set<String> families = new HashSet<>();
        for (String id : order(store)) {
            if (token.isCancelled()) {
                recordAttempt("candidate search deadline reached");
                break;
            }
            Provider p = provider(id);
            if (p == null || !p.usable || !enabled(store, id)) continue;
            if (p.needsKey && apiKey(store, id).isEmpty()) continue;
            String family = familyOf(id);
            if (!families.add(family)) continue;
            try {
                if (isSearchFamily(family)) {
                    List<Cand> cands = candidatesFor(store, p, s, cleaned,
                            token);
                    for (int i = 0; i < Math.min(5, cands.size()); i++)
                        out.add(cands.get(i));
                    recordAttempt("manual " + id + " · " + cands.size()
                            + " candidates");
                } else {
                    // Exact sources: cleaned + original variants only.
                    List<LyricMatch.Query> variants =
                            LyricMatch.queryVariants(cleaned);
                    for (int i = 0; i < Math.min(2, variants.size()); i++) {
                        if (token.isCancelled()) break;
                        LyricMatch.Query q = variants.get(i);
                        // Reuse the auto chain memo: Next lyric must
                        // not refetch exact sources from scratch.
                        String memoKey = "exact|" + family + "|" + s.key()
                                + "|" + q.label;
                        Parsed r = copyParsed((Parsed) memoGet(memoKey));
                        if (r == null) {
                            r = exactFetch(store, p,
                                    songFromQuery(q, s.durationMs),
                                    token);
                            memoPut(memoKey, r == null ? new Parsed()
                                    : copyParsed(r));
                        }
                        if (r == null || (r.lines.isEmpty()
                                && r.plain.trim().isEmpty())) continue;
                        scoreParsed(cleaned, s, r, q);
                        Cand cand = new Cand();
                        cand.c.providerId = id;
                        cand.c.tier = Math.max(0, deliveredTier(p.tier,
                                !r.lines.isEmpty(), r.hasParts(),
                                !r.plain.trim().isEmpty(), r.sourceTier));
                        cand.c.title = r.matchTitle.isEmpty()
                                ? q.title : r.matchTitle;
                        cand.c.artist = r.matchArtist.isEmpty()
                                ? q.artist : r.matchArtist;
                        cand.c.album = r.matchAlbum;
                        cand.c.durationMs = r.matchDurationMs;
                        cand.c.score = r.matchScore;
                        cand.c.noMetadata = r.matchAssumed;
                        cand.c.reason = r.matchInfo;
                        cand.parsed = r;
                        out.add(cand);
                        break;
                    }
                }
            } catch (CancelledException cancelled) {
                // Deadline: return the candidates gathered so far
                // (cycle then reports timeout; manual search can
                // still show partial results).
                recordAttempt("candidate search deadline reached");
                break;
            } catch (Throwable t) {
                if (t instanceof HttpException)
                    noteHttpCooldown(id, (HttpException) t);
                recordAttempt("manual " + id + " failed · "
                        + describeFailure(t));
            }
        }
        Collections.sort(out, (a, b) ->
                Integer.compare(b.c.score, a.c.score));
        if (out.size() > MANUAL_CANDIDATE_CAP)
            out = new ArrayList<>(
                    out.subList(0, MANUAL_CANDIDATE_CAP));
        return out;
    }
    private static Parsed fetchCandidateParsed(Store store,
                                               LyricMatch.Candidate c,
                                               CancellationToken token)
            throws Exception {
        token.check();
        String family = familyOf(c.providerId);
        switch (family) {
            case "lrclib": return fetchLrclibByRef(c, token);
            case "netease": return fetchNeteaseById(c.ref, token);
            case "bini": {
                // https URL ref only (http upgraded); a raw-lyric
                // ref is parsed in-memory only, never persisted
                // (sanitizeOverrideRef drops it from overrides).
                String safe = sanitizeOverrideRef(c.providerId, c.ref);
                if (safe.startsWith("https://"))
                    return parseTtml(httpGet(safe, null, token));
                String ref = c.ref == null ? "" : c.ref.trim();
                return ref.isEmpty() ? null : parseAny("", ref);
            }
            case "musixmatch":
                return fetchMusixmatchByRef(store, c, token);
            default: {
                Provider p = provider(c.providerId);
                if (p == null) return null;
                Song s = new Song();
                s.title = c.title; s.artist = c.artist; s.album = c.album;
                s.durationMs = c.durationMs;
                return exactFetch(store, p, s, token);
            }
        }
    }
    private static Cand newCand(String title, String artist, String album,
                                long durationMs, String ref) {
        Cand cand = new Cand();
        cand.c.title = title == null ? "" : title;
        cand.c.artist = artist == null ? "" : artist;
        cand.c.album = album == null ? "" : album;
        cand.c.durationMs = durationMs;
        cand.c.ref = ref == null ? "" : ref;
        return cand;
    }
    private static String enc(String v) throws Exception {
        return URLEncoder.encode(v == null ? "" : v, "UTF-8");
    }
    // ---------- HTTP layer (Phase 4) ----------
    static final int HTTP_MAX_BYTES = 900000;
    static final long FETCH_DEADLINE_MS = 25000;
    static final String USER_AGENT = "ModernOverlayInfo-NewUI/"
            + Changelog.CURRENT_VERSION + " (personal overlay app)";
    /** Per-song cancellation + overall deadline, threaded through
     *  every HTTP read. Cancelling disconnects the in-flight
     *  connection so a blocked read unblocks at once. */
    static final class CancellationToken {
        private volatile boolean cancelled = false;
        final long deadlineMs;
        private volatile HttpURLConnection active;
        private CancellationToken(long deadlineMs) {
            this.deadlineMs = deadlineMs;
        }
        static CancellationToken expiringIn(long ms) {
            return new CancellationToken(
                    System.currentTimeMillis() + Math.max(0, ms));
        }
        static CancellationToken withDeadline(long deadlineMs) {
            return new CancellationToken(deadlineMs);
        }
        boolean isCancelled() {
            return cancelled
                    || System.currentTimeMillis() >= deadlineMs;
        }
        boolean timedOut() {
            return !cancelled
                    && System.currentTimeMillis() >= deadlineMs;
        }
        long remainingMs() {
            return Math.max(0, deadlineMs - System.currentTimeMillis());
        }
        void cancel() {
            cancelled = true;
            HttpURLConnection c = active;
            if (c != null) try { c.disconnect(); }
            catch (Throwable ignored) {}
        }
        void check() throws CancelledException {
            if (cancelled) throw new CancelledException(false);
            if (System.currentTimeMillis() >= deadlineMs)
                throw new CancelledException(true);
        }
        int timeoutMs(int capMs) throws CancelledException {
            check();
            return (int) Math.max(1, Math.min(capMs, remainingMs()));
        }
        void attach(HttpURLConnection c) {
            active = c;
            if (cancelled) try { c.disconnect(); }
            catch (Throwable ignored) {}
        }
        void detach(HttpURLConnection c) {
            if (active == c) active = null;
        }
    }
    static final class CancelledException extends Exception {
        final boolean timedOut;
        CancelledException(boolean timedOut) {
            super(timedOut ? "deadline exceeded" : "cancelled");
            this.timedOut = timedOut;
        }
    }
    /** Non-2xx HTTP status, surfaced to attempts/diagnostics
     *  instead of being parsed as an empty result. The response
     *  body is never included (it may echo a key). */
    static final class HttpException extends Exception {
        final int status; final long retryAfterMs;
        HttpException(int status, long retryAfterMs) {
            super(describeHttpError(status, retryAfterMs));
            this.status = status; this.retryAfterMs = retryAfterMs;
        }
    }
    static final class ResponseTooLargeException extends Exception {
        ResponseTooLargeException() {
            super("response larger than " + HTTP_MAX_BYTES
                    + " bytes · discarded, not cached");
        }
    }
    static String describeHttpError(int st, long r) {
        return LyricsHttp.describeHttpError(st, r);
    }
    static long parseRetryAfterMs(String v, long now) {
        return LyricsHttp.parseRetryAfterMs(v, now);
    }
    static long cooldownMs(int st, long r) { return LyricsHttp.cooldownMs(st, r); }
    private static final Map<String, Long> providerCooldownUntil =
            new HashMap<>();
    private static long cooldownRemainingMs(String providerId) {
        synchronized (providerCooldownUntil) {
            Long until = providerCooldownUntil.get(providerId);
            return until == null ? 0
                    : Math.max(0, until - System.currentTimeMillis());
        }
    }
    private static void noteHttpCooldown(String providerId,
                                         HttpException e) {
        long cd = cooldownMs(e.status, e.retryAfterMs);
        if (cd <= 0) return;
        synchronized (providerCooldownUntil) {
            providerCooldownUntil.put(providerId,
                    System.currentTimeMillis() + cd);
        }
    }
    static String charsetOf(String ct) { return LyricsHttp.charsetOf(ct); }
    static boolean isSensitiveRequest(Map<String, String> h, String url) {
        return LyricsHttp.isSensitiveRequest(h, url);
    }
    static boolean shouldFollowRedirect(int st, boolean sens, String loc, int f) {
        return LyricsHttp.shouldFollowRedirect(st, sens, loc, f);
    }
    private static String httpGet(String url,
            Map<String, String> headers, CancellationToken token)
            throws Exception {
        return httpRequest("GET", url, headers, null, token);
    }
    private static String httpPostForm(String url, String formBody,
            CancellationToken token) throws Exception {
        return httpRequest("POST", url, null, formBody, token);
    }
    private static String httpRequest(String method, String url,
            Map<String, String> headers, String formBody,
            CancellationToken token) throws Exception {
        if (token == null)
            token = CancellationToken.expiringIn(FETCH_DEADLINE_MS);
        // A POST form body (lyric text for translate) is sensitive
        // too: never resend it to a redirect target.
        boolean sensitive = isSensitiveRequest(headers, url)
                || formBody != null;
        String current = url;
        for (int followed = 0; ; followed++) {
            token.check();
            URL u = new URL(current);
            if (!"https".equalsIgnoreCase(u.getProtocol()))
                throw new java.io.IOException(
                        "cleartext/non-https URL blocked");
            HttpURLConnection c = (HttpURLConnection)
                    u.openConnection();
            token.attach(c);
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(token.timeoutMs(4000));
                c.setReadTimeout(token.timeoutMs(6000));
                c.setRequestProperty("User-Agent", USER_AGENT);
                if (headers != null) for (Map.Entry<String, String> e
                        : headers.entrySet())
                    c.setRequestProperty(e.getKey(), e.getValue());
                if ("POST".equals(method)) {
                    byte[] body = (formBody == null ? "" : formBody)
                            .getBytes(StandardCharsets.UTF_8);
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type",
                            "application/x-www-form-urlencoded"
                            + "; charset=UTF-8");
                    c.setFixedLengthStreamingMode(body.length);
                    try (OutputStream out = c.getOutputStream()) {
                        token.check();
                        out.write(body);
                    }
                }
                int code = c.getResponseCode();
                token.check();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    long retry = parseRetryAfterMs(
                            c.getHeaderField("Retry-After"),
                            System.currentTimeMillis());
                    if (!shouldFollowRedirect(code, sensitive, loc,
                            followed))
                        throw new HttpException(code, retry);
                    current = new URL(u, loc).toString();
                    continue; // finally disconnects this hop
                }
                if (code < 200 || code >= 300)
                    throw new HttpException(code, parseRetryAfterMs(
                            c.getHeaderField("Retry-After"),
                            System.currentTimeMillis()));
                if (c.getContentLengthLong() > HTTP_MAX_BYTES)
                    throw new ResponseTooLargeException();
                String charset = charsetOf(c.getContentType());
                ByteArrayOutputStream buf =
                        new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] chunk = new byte[8192]; int n;
                    while ((n = in.read(chunk)) > 0) {
                        token.check();
                        buf.write(chunk, 0, n);
                        // Fail, never truncate: a partial body must
                        // not be parsed or cached as complete.
                        if (buf.size() > HTTP_MAX_BYTES)
                            throw new ResponseTooLargeException();
                    }
                }
                token.check();
                return new String(buf.toByteArray(), charset);
            } finally {
                token.detach(c);
                c.disconnect();
            }
        }
    }
    /** Post a background callback to the main thread, dropping it
     *  if the owning Activity is destroyed (Phase 4): no toast /
     *  page rebuild / view touch after destroy. */
    static void postCallback(final Context ctx, final Runnable r) {
        if (r == null) return;
        if (ctx instanceof Activity
                && ((Activity) ctx).isDestroyed()) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (ctx instanceof Activity
                    && ((Activity) ctx).isDestroyed()) return;
            r.run();
        });
    }
    static boolean activityDestroyed(Context ctx) {
        return ctx instanceof Activity
                && ((Activity) ctx).isDestroyed();
    }

    // ---------- exact-parameter clients ----------
    private static String betterParams(Song s) throws Exception {
        return "?s=" + enc(s.title) + "&a=" + enc(s.artist)
                + "&al=" + enc(s.album)
                + (s.durationMs > 0 ? "&d=" + (s.durationMs / 1000) : "");
    }
    private static Map<String, String> betterHeaders(Store store) {
        String key = apiKey(store, "bl_syllable");
        if (key.isEmpty()) return null;
        Map<String, String> h = new HashMap<>();
        h.put("X-API-Key", key);
        return h;
    }
    private static void readMatchMeta(Parsed r, JSONObject o) {
        if (o == null) return;
        r.matchTitle = firstNonEmpty(o.optString("title", ""),
                o.optString("song", ""), o.optString("trackName", ""),
                o.optString("name", ""), o.optString("track_name", ""));
        r.matchArtist = firstNonEmpty(o.optString("artist", ""),
                o.optString("artistName", ""),
                o.optString("artist_name", ""));
        r.matchAlbum = firstNonEmpty(o.optString("album", ""),
                o.optString("albumName", ""),
                o.optString("album_name", ""));
        long d = o.optLong("duration", 0);
        if (d > 0 && d < 10000) d *= 1000;
        r.matchDurationMs = d;
    }
    private static Parsed exactFetch(Store store, Provider p, Song s,
                                     CancellationToken token)
            throws Exception {
        switch (familyOf(p.id)) {
            case "better": {
                String body = httpGet(
                        "https://api.betterlyrics.org/getLyrics"
                        + betterParams(s), betterHeaders(store), token);
                JSONObject o = null;
                try { o = new JSONObject(body); } catch (Exception ignored) {}
                if (o == null) return null;
                String ttml = o.optString("ttml", "");
                if (ttml.isEmpty()) ttml = o.optString("lyrics", "");
                if (ttml.isEmpty()) return null;
                Parsed r = parseTtml(ttml);
                readMatchMeta(r, o);
                r.sourceTier = r.hasParts() ? TIER_SYLLABLE : TIER_LINE;
                return r;
            }
            case "qq_word": case "kugou_line": {
                String path = p.id.equals("qq_word") ? "/qq/getLyrics"
                        : "/kugou/getLyrics";
                String format = p.id.equals("qq_word") ? "qrc" : "lrc";
                String body = httpGet("https://api.betterlyrics.org" + path
                        + betterParams(s), betterHeaders(store), token);
                JSONObject o = null;
                try { o = new JSONObject(body); } catch (Exception ignored) {}
                String raw = o == null ? body : o.optString("lyrics", "");
                if (raw.isEmpty() && o != null) raw = o.optString("ttml", "");
                if (raw.trim().isEmpty()) return null;
                Parsed r = parseAny(format, raw);
                readMatchMeta(r, o);
                r.sourceTier = r.hasParts() ? TIER_WORD : TIER_LINE;
                return r;
            }
            case "unison": {
                String body = httpGet(
                        "https://unison.betterlyrics.org/lyrics?song="
                        + enc(s.title) + "&artist=" + enc(s.artist), null,
                        token);
                JSONObject root = null;
                try { root = new JSONObject(body); }
                catch (Exception ignored) {}
                if (root == null || !root.optBoolean("success", false))
                    return null;
                JSONObject data = root.optJSONObject("data");
                if (data == null) return null;
                String lyrics = data.optString("lyrics", "");
                if (lyrics.trim().isEmpty()) return null;
                Parsed r = parseAny(data.optString("format", ""), lyrics);
                readMatchMeta(r, data);
                String sync = data.optString("syncType", "")
                        .toLowerCase(Locale.US);
                r.sourceTier = sync.contains("syllable") ? TIER_SYLLABLE
                        : sync.contains("word") ? TIER_WORD
                        : sync.contains("line") ? TIER_LINE
                        : sync.isEmpty() ? (r.hasParts() ? TIER_WORD
                                : r.lines.isEmpty() ? TIER_PLAIN : TIER_LINE)
                        : TIER_PLAIN;
                return r;
            }
            default: return null;
        }
    }

    // ---------- search-first clients ----------
    private static List<Cand> lrclibCandidates(Song s,
                                               LyricMatch.Cleaned cleaned,
                                               CancellationToken token)
            throws Exception {
        List<Cand> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] queries = {
            (cleaned.artist + " " + cleaned.title).trim(),
            cleaned.title,
            (cleaned.primaryArtist + " " + cleaned.baseTitle).trim()};
        for (String q : queries) {
            token.check();
            if (q.isEmpty() || !seen.add("q|" + q)) continue;
            JSONArray a = null;
            try {
                a = new JSONArray(httpGet(
                        "https://lrclib.net/api/search?q=" + enc(q), null,
                        token));
            } catch (HttpException e) {
                if (e.status != 404) throw e; // surface 401/429/5xx
            } catch (CancelledException
                    | ResponseTooLargeException e) {
                throw e; // never swallow as no-result
            } catch (Exception ignored) {}
            if (a == null) continue;
            for (int i = 0; i < Math.min(10, a.length()); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                long idNum = o.optLong("id", 0);
                String id = idNum > 0 ? String.valueOf(idNum) : "";
                if (!id.isEmpty() && !seen.add("id|" + id)) continue;
                if (optStr(o, "syncedLyrics").trim().isEmpty()
                        && optStr(o, "plainLyrics").trim().isEmpty())
                    continue;
                long dur = optDurationMs(o, "duration");
                Cand cand = newCand(optStr(o, "trackName"),
                        optStr(o, "artistName"),
                        optStr(o, "albumName"), dur, id);
                if (o.optBoolean("instrumental", false)
                        && !cand.c.title.toLowerCase(Locale.US)
                                .contains("instrumental"))
                    cand.c.title += " (Instrumental)";
                Parsed r = new Parsed();
                r.lines.addAll(parseLrc(optStr(o, "syncedLyrics")));
                r.plain = optStr(o, "plainLyrics");
                r.finishTier();
                r.sourceTier = r.tier;
                cand.parsed = r;
                out.add(cand);
            }
            if (!out.isEmpty() && q.equals(queries[0])) {
                // Good first search: still check title-only for a
                // better duration match only if nothing scores well.
                boolean anyGood = false;
                for (Cand cand : out) {
                    LyricMatch.Score sc = LyricMatch.score(cleaned,
                            s.durationMs, cand.c.title, cand.c.artist,
                            cand.c.album, cand.c.durationMs);
                    if (sc.value >= 80) anyGood = true;
                }
                if (anyGood) break;
            }
        }
        return out;
    }
    private static Parsed fetchLrclibByRef(LyricMatch.Candidate c,
                                           CancellationToken token)
            throws Exception {
        if (c == null) return null;
        JSONObject o = null;
        if (c.ref != null && !c.ref.isEmpty() && !c.ref.equals("0")) {
            try {
                o = new JSONObject(httpGet(
                        "https://lrclib.net/api/get/" + enc(c.ref), null,
                        token));
            } catch (HttpException e) {
                if (e.status != 404) throw e; // 404: try by-params
            } catch (CancelledException
                    | ResponseTooLargeException e) {
                throw e;
            } catch (Exception ignored) {}
        }
        if (o == null || (optStr(o, "syncedLyrics").isEmpty()
                && optStr(o, "plainLyrics").isEmpty())) {
            try {
                o = new JSONObject(httpGet("https://lrclib.net/api/get"
                        + "?artist_name=" + enc(c.artist)
                        + "&track_name=" + enc(c.title)
                        + "&album_name=" + enc(c.album)
                        + (c.durationMs > 0
                           ? "&duration=" + (c.durationMs / 1000) : ""),
                        null, token));
            } catch (CancelledException | HttpException
                    | ResponseTooLargeException e) {
                throw e;
            } catch (Exception ignored) {}
        }
        if (o == null) return null;
        Parsed r = new Parsed();
        r.lines.addAll(parseLrc(optStr(o, "syncedLyrics")));
        r.plain = optStr(o, "plainLyrics");
        r.finishTier();
        r.sourceTier = r.tier;
        return r;
    }
    private static List<Cand> biniCandidates(Song s,
                                             LyricMatch.Cleaned cleaned,
                                             CancellationToken token)
            throws Exception {
        List<Cand> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        LyricMatch.Query[] queries = {
            new LyricMatch.Query(cleaned.title, cleaned.artist,
                    cleaned.album, "cleaned", 90),
            new LyricMatch.Query(cleaned.title, "", "", "title only", 62)};
        for (LyricMatch.Query q : queries) {
            token.check();
            if (!out.isEmpty()) break;
            String body = httpGet("https://lyrics-api.binimum.org/?track="
                    + enc(q.title) + "&artist=" + enc(q.artist)
                    + "&album=" + enc(q.album)
                    + (s.durationMs > 0
                       ? "&duration=" + (s.durationMs / 1000) : ""), null,
                    token);
            JSONObject root = null;
            try { root = new JSONObject(body); } catch (Exception ignored) {}
            JSONArray results = root == null ? null
                    : root.optJSONArray("results");
            if (results == null) continue;
            for (int i = 0; i < Math.min(6, results.length()); i++) {
                JSONObject hit = results.optJSONObject(i);
                if (hit == null) continue;
                String url = optStr(hit, "lyricsUrl").trim();
                String lyrics = optStr(hit, "lyrics");
                String ref = !url.isEmpty() ? url : lyrics;
                if (ref.trim().isEmpty() || !seen.add(ref)) continue;
                String title = firstNonEmpty(optStr(hit, "trackName"),
                        optStr(hit, "title"), optStr(hit, "song"),
                        optStr(hit, "name"));
                String artist = firstNonEmpty(
                        optStr(hit, "artistName"),
                        optStr(hit, "artist"));
                String album = firstNonEmpty(optStr(hit, "albumName"),
                        optStr(hit, "album"));
                long dur = optDurationMs(hit, "duration");
                Cand cand = newCand(title, artist, album, dur, ref);
                if (!lyrics.trim().isEmpty() && url.isEmpty())
                    cand.parsed = parseAny("", lyrics);
                out.add(cand);
            }
        }
        return out;
    }
    private static Map<String, String> neteaseHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Referer", "https://music.163.com/");
        return h;
    }
    private static List<Cand> neteaseCandidates(Song s,
                                                LyricMatch.Cleaned cleaned,
                                                CancellationToken token)
            throws Exception {
        List<Cand> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] queries = {
            (cleaned.artist + " " + cleaned.title).trim(),
            cleaned.title};
        for (String q : queries) {
            token.check();
            if (q.isEmpty() || !seen.add("q|" + q)) continue;
            JSONObject root = new JSONObject(httpGet(
                    "https://music.163.com/api/search/get/web?csrf_token=&s="
                    + enc(q) + "&type=1&offset=0&limit=8",
                    neteaseHeaders(), token));
            JSONObject result = root.optJSONObject("result");
            JSONArray songs = result == null ? null
                    : result.optJSONArray("songs");
            if (songs == null) continue;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                long id = song.optLong("id", 0);
                if (id == 0 || !seen.add("id|" + id)) continue;
                StringBuilder artists = new StringBuilder();
                JSONArray arr = song.optJSONArray("artists");
                if (arr != null) for (int j = 0; j < arr.length(); j++) {
                    JSONObject a = arr.optJSONObject(j);
                    if (a == null) continue;
                    if (artists.length() > 0) artists.append(", ");
                    artists.append(a.optString("name", ""));
                }
                JSONObject album = song.optJSONObject("album");
                long dur = song.optLong("duration", 0);
                out.add(newCand(song.optString("name", ""),
                        artists.toString(),
                        album == null ? "" : album.optString("name", ""),
                        dur, String.valueOf(id)));
            }
            if (!out.isEmpty()) break;
        }
        return out;
    }
    private static Parsed fetchNeteaseById(String ref,
                                           CancellationToken token)
            throws Exception {
        if (ref == null || ref.trim().isEmpty()) return null;
        JSONObject o = new JSONObject(httpGet(
                "https://music.163.com/api/song/lyric?id=" + enc(ref.trim())
                + "&lv=1&kv=1&tv=-1&yv=1&ytv=-1&yrv=-1",
                neteaseHeaders(), token));
        Parsed p = null;
        JSONObject yrc = o.optJSONObject("yrc");
        if (yrc != null && !yrc.optString("lyric", "").trim().isEmpty())
            p = parseYrc(yrc.optString("lyric", ""));
        if (p == null || p.lines.isEmpty()) {
            p = new Parsed();
            JSONObject lrc = o.optJSONObject("lrc");
            if (lrc != null)
                p.lines.addAll(parseLrc(lrc.optString("lyric", "")));
        }
        alignLrcCompanion(p, firstLyric(o, "tlyric", "ytlrc"), true);
        alignLrcCompanion(p, firstLyric(o, "romalrc", "yromalrc"), false);
        StringBuilder plain = new StringBuilder();
        for (Line l : p.lines) plain.append(l.text).append('\n');
        p.plain = plain.toString();
        p.finishTier();
        p.sourceTier = p.tier;
        return p;
    }
    private static List<Cand> musixmatchCandidates(Store store, Song s,
                                                   LyricMatch.Cleaned cleaned,
                                                   CancellationToken token)
            throws Exception {
        List<Cand> out = new ArrayList<>();
        String key = apiKey(store, "musixmatch_line");
        String base = "https://api.musixmatch.com/ws/1.1/";
        String[][] queries = {
            {cleaned.title, cleaned.artist},
            {cleaned.title, ""}};
        Set<String> seen = new HashSet<>();
        for (String[] q : queries) {
            token.check();
            if (!out.isEmpty()) break;
            JSONObject root = new JSONObject(httpGet(base
                    + "track.search?q_track=" + enc(q[0])
                    + "&q_artist=" + enc(q[1])
                    + "&page_size=8&s_track_rating=desc&apikey=" + enc(key),
                    null, token));
            JSONObject message = root.optJSONObject("message");
            JSONObject body = message == null ? null
                    : message.optJSONObject("body");
            JSONArray list = body == null ? null
                    : body.optJSONArray("track_list");
            if (list == null) continue;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                JSONObject track = item == null ? null
                        : item.optJSONObject("track");
                if (track == null) continue;
                long cid = track.optLong("commontrack_id", 0);
                if (cid == 0 || !seen.add(String.valueOf(cid))) continue;
                out.add(newCand(track.optString("track_name", ""),
                        track.optString("artist_name", ""),
                        track.optString("album_name", ""),
                        track.optLong("track_length", 0) * 1000,
                        String.valueOf(cid)));
            }
        }
        return out;
    }
    private static Parsed fetchMusixmatchByRef(Store store,
                                               LyricMatch.Candidate c,
                                               CancellationToken token)
            throws Exception {
        String key = apiKey(store, "musixmatch_line");
        String base = "https://api.musixmatch.com/ws/1.1/";
        String idParam = !c.ref.isEmpty()
                ? "commontrack_id=" + enc(c.ref)
                : "q_track=" + enc(c.title) + "&q_artist=" + enc(c.artist);
        Parsed p = new Parsed();
        try {
            JSONObject o = new JSONObject(httpGet(base
                    + "track.subtitle.get?subtitle_format=lrc&" + idParam
                    + "&apikey=" + enc(key), null, token))
                    .optJSONObject("message");
            JSONObject bodyO = o == null ? null : o.optJSONObject("body");
            JSONObject sub = bodyO == null ? null
                    : bodyO.optJSONObject("subtitle");
            if (sub != null) p.lines.addAll(parseLrc(
                    sub.optString("subtitle_body", "")));
        } catch (HttpException e) {
            // Auth/rate/server errors surface; only a plain
            // no-subtitle answer falls through to lyrics.get.
            if (e.status == 401 || e.status == 403
                    || e.status == 429 || e.status >= 500) throw e;
        } catch (CancelledException
                | ResponseTooLargeException e) {
            throw e;
        } catch (Exception ignored) {}
        if (p.lines.isEmpty()) {
            JSONObject o = new JSONObject(httpGet(base
                    + "track.lyrics.get?" + idParam
                    + "&apikey=" + enc(key), null, token))
                    .optJSONObject("message");
            JSONObject bodyO = o == null ? null : o.optJSONObject("body");
            JSONObject lyr = bodyO == null ? null
                    : bodyO.optJSONObject("lyrics");
            if (lyr != null) p.plain = lyr.optString("lyrics_body", "");
        }
        p.finishTier();
        p.sourceTier = p.tier;
        return p;
    }
    private static String firstLyric(JSONObject o, String... keys) {
        for (String k : keys) {
            JSONObject v = o.optJSONObject(k);
            if (v != null && !v.optString("lyric", "").trim().isEmpty())
                return v.optString("lyric", "");
        }
        return "";
    }
    private static void alignLrcCompanion(Parsed p, String lrc,
                                          boolean isTrans) {
        if (lrc == null || lrc.trim().isEmpty() || p.lines.isEmpty()) return;
        List<Line> comp = parseLrc(lrc);
        if (comp.isEmpty()) {
            String[] rows = lrc.split("\\r?\\n");
            for (int i = 0; i < Math.min(p.lines.size(), rows.length); i++)
                if (isTrans) p.lines.get(i).trans = rows[i].trim();
                else p.lines.get(i).roman = rows[i].trim();
            return;
        }
        LyricsParser.alignCompanions(p.lines, comp, isTrans);
    }
    private Lyrics() {}
}
