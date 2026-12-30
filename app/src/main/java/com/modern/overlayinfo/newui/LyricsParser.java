package com.modern.overlayinfo.newui;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 6 modularization: lyric format parsers extracted from
 * Lyrics (LRC/TTML/YRC/QRC/KRC). Lyrics keeps thin delegates so
 * callers/tests are unchanged. Pure string -> Parsed, no I/O.
 */
final class LyricsParser {
    private LyricsParser() {}
static final Pattern LRC_TAG = Pattern.compile(
        "\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
static long tagMs(Matcher m) {
    long frac = 0;
    if (m.group(3) != null) {
        String f = m.group(3);
        frac = Long.parseLong(f) * (f.length() == 1 ? 100
                : f.length() == 2 ? 10 : 1);
    }
    return Long.parseLong(m.group(1)) * 60000
            + Long.parseLong(m.group(2)) * 1000 + frac;
}
/** LRC + enhanced LRC word tags <mm:ss.xx>word. */
static List<Lyrics.Line> parseLrc(String lrc) {
    List<Lyrics.Line> out = new ArrayList<>();
    if (lrc == null) return out;
    long offset = 0;
    Pattern wordTag = Pattern.compile(
            "<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>");
    for (String raw : lrc.split("\\r?\\n")) {
        String line = raw.trim();
        if (line.toLowerCase(Locale.US).startsWith("[offset:")) {
            try { offset = Long.parseLong(line.substring(8,
                    line.indexOf(']')).trim()); } catch (Exception ignored) {}
            continue;
        }
        Matcher m = LRC_TAG.matcher(line);
        List<Long> times = new ArrayList<>(); int end = 0;
        while (m.find() && m.start() <= end + 1) {
            times.add(tagMs(m)); end = m.end();
        }
        if (times.isEmpty()) continue;
        String body = line.substring(end).trim();
        // Enhanced word tags.
        List<Lyrics.Part> parts = new ArrayList<>();
        Matcher wm = wordTag.matcher(body);
        List<Long> wt = new ArrayList<>(); List<Integer> we = new ArrayList<>();
        while (wm.find()) { wt.add(tagMs(wm)); we.add(wm.end()); }
        String text = body.replaceAll(
                "<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>", "").trim();
        for (int i = 0; i < wt.size(); i++) {
            int segEnd = i + 1 < wt.size()
                    ? body.indexOf('<', we.get(i)) : body.length();
            if (segEnd < 0) segEnd = body.length();
            String seg = body.substring(we.get(i), segEnd);
            long s = Math.max(0, wt.get(i) - offset);
            long e = i + 1 < wt.size()
                    ? Math.max(s, wt.get(i + 1) - offset) : s + 500;
            if (!seg.isEmpty()) parts.add(new Lyrics.Part(seg, s, e));
        }
        for (long t : times) {
            Lyrics.Line l = new Lyrics.Line(Math.max(0, t - offset), text);
            l.parts.addAll(parts); out.add(l);
        }
    }
    Collections.sort(out, (a, b) -> Long.compare(a.atMs, b.atMs));
    for (int i = 0; i < out.size(); i++)
        out.get(i).endMs = i + 1 < out.size()
                ? out.get(i + 1).atMs : out.get(i).atMs + 4000;
    return out;
}
static long ttmlTimeMs(String v) {
    if (v == null) return 0;
    v = v.trim();
    try {
        if (v.endsWith("ms")) return Math.round(
                Double.parseDouble(v.substring(0, v.length() - 2)));
        if (v.endsWith("s") && !v.contains(":"))
            return Math.round(Double.parseDouble(
                    v.substring(0, v.length() - 1)) * 1000);
        String[] p = v.split(":");
        double sec = Double.parseDouble(p[p.length - 1]);
        long ms = Math.round(sec * 1000);
        if (p.length >= 2) ms += Long.parseLong(p[p.length - 2]) * 60000;
        if (p.length >= 3) ms += Long.parseLong(p[p.length - 3]) * 3600000;
        return ms;
    } catch (Exception e) { return 0; }
}
static String attr(String tag, String name) {
    Matcher m = Pattern.compile(
            Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(tag);
    return m.find() ? decodeXml(m.group(1)) : "";
}
static String decodeXml(String s) {
    if (s == null) return "";
    return s.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&#39;", "'").replace("&amp;", "&");
}
static String stripTags(String s) {
    return decodeXml(s.replaceAll("<[^>]+>", ""));
}
/** TTML: p lines, span syllable/word parts, x-translation and
 *  x-transliteration companion lines aligned by order/time.
 *  Spans may nest (word span > syllable spans) and word spaces
 *  may live as text between spans or trailing inside a span:
 *  both are preserved, so syllables of one word stay joined
 *  while words keep their spaces (v1.7.7 spacing fix). */
static Lyrics.Parsed parseTtml(String xml) {
    Lyrics.Parsed out = new Lyrics.Parsed();
    if (xml == null) return out;
    List<Lyrics.Line> trans = new ArrayList<>(), roman = new ArrayList<>();
    Matcher pm = Pattern.compile("(?s)<p\\b([^>]*)>(.*?)</p>")
            .matcher(xml);
    Pattern token = Pattern.compile(
            "(?s)<span\\b([^>]*)>|</span\\s*>|<[^>]+>|[^<]+");
    while (pm.find()) {
        String attrs = pm.group(1), body = pm.group(2);
        long begin = ttmlTimeMs(attr(attrs, "begin"));
        long end = ttmlTimeMs(attr(attrs, "end"));
        String role = attr(attrs, "ttm:role");
        List<Lyrics.Part> parts = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        // Stack of open span attrs (innermost last).
        List<String> stack = new ArrayList<>();
        boolean pendingSpace = false;
        Matcher tm = token.matcher(body);
        while (tm.find()) {
            String tok = tm.group();
            if (tok.startsWith("<span")) {
                stack.add(tm.group(1) == null ? "" : tm.group(1));
                continue;
            }
            if (tok.startsWith("</span")) {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                continue;
            }
            if (tok.startsWith("<")) continue; // br etc.
            String text = decodeXml(tok);
            plain.append(text);
            // Innermost timed ancestor wins.
            long sb = 0, se = 0; boolean timed = false, bg = false;
            for (int i = stack.size() - 1; i >= 0; i--) {
                String a = stack.get(i);
                if (attr(a, "ttm:role").contains("x-bg")) bg = true;
                if (!timed && (!attr(a, "begin").isEmpty()
                        || !attr(a, "end").isEmpty())) {
                    sb = ttmlTimeMs(attr(a, "begin"));
                    se = ttmlTimeMs(attr(a, "end"));
                    timed = true;
                }
            }
            if (bg) continue;
            if (!timed) {
                // Text between spans: whitespace = word boundary.
                if (text.trim().isEmpty()) {
                    if (!parts.isEmpty()) pendingSpace = true;
                } else {
                    String seg = text;
                    if (pendingSpace && !seg.startsWith(" "))
                        seg = " " + seg;
                    pendingSpace = seg.endsWith(" ");
                    parts.add(new Lyrics.Part(seg, begin,
                            Math.max(begin, end)));
                }
                continue;
            }
            if (text.trim().isEmpty()) {
                if (!parts.isEmpty()) pendingSpace = true;
                continue;
            }
            String seg = text;
            if (pendingSpace && !seg.startsWith(" ")
                    && !parts.isEmpty()
                    && !parts.get(parts.size() - 1).text.endsWith(" "))
                seg = " " + seg;
            pendingSpace = seg.endsWith(" ");
            if (sb == 0 && se == 0) { sb = begin; se = end; }
            parts.add(new Lyrics.Part(seg, sb, Math.max(sb, se)));
        }
        String t;
        if (!parts.isEmpty()) {
            StringBuilder joined = new StringBuilder();
            for (Lyrics.Part part : parts) joined.append(part.text);
            t = joined.toString().replaceAll("\\s+", " ").trim();
        } else {
            t = plain.toString().replaceAll("\\s+", " ").trim();
        }
        if (t.isEmpty()) continue;
        Lyrics.Line l = new Lyrics.Line(begin, end > begin ? end : begin + 3000, t);
        l.parts.addAll(parts);
        if (role.contains("translation")) trans.add(l);
        else if (role.contains("transliteration")
                || role.contains("roman")) roman.add(l);
        else out.lines.add(l);
    }
    Collections.sort(out.lines,
            (a, b) -> Long.compare(a.atMs, b.atMs));
    alignCompanions(out.lines, trans, true);
    alignCompanions(out.lines, roman, false);
    out.finishTier();
    if (out.hasParts()) out.tier = Lyrics.TIER_SYLLABLE;
    return out;
}
static void alignCompanions(List<Lyrics.Line> main, List<Lyrics.Line> comp,
                                    boolean isTrans) {
    for (int i = 0; i < main.size(); i++) {
        Lyrics.Line best = null; long bestDiff = Long.MAX_VALUE;
        for (Lyrics.Line c : comp) {
            long d = Math.abs(c.atMs - main.get(i).atMs);
            if (d < bestDiff) { bestDiff = d; best = c; }
        }
        if (best == null && i < comp.size()) best = comp.get(i);
        if (best != null && (bestDiff <= 1500 || comp.size() == main.size())) {
            if (isTrans) main.get(i).trans = best.text;
            else main.get(i).roman = best.text;
        }
    }
}
/** NetEase YRC: [start,dur](s,d,0)text... plus JSON-line variant. */
static Lyrics.Parsed parseYrc(String yrc) {
    Lyrics.Parsed out = new Lyrics.Parsed();
    if (yrc == null) return out;
    Pattern head = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    Pattern part = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)");
    for (String raw : yrc.split("\\r?\\n")) {
        String line = raw.trim();
        if (line.startsWith("{")) { // {"t":..,"c":[{"t":..,"c":"x"}]}
            try {
                JSONObject o = new JSONObject(line);
                long at = o.optLong("t", 0);
                JSONArray c = o.optJSONArray("c");
                if (c == null) continue;
                StringBuilder text = new StringBuilder();
                Lyrics.Line l = new Lyrics.Line(at, at + 3000, "");
                for (int i = 0; i < c.length(); i++) {
                    JSONObject seg = c.optJSONObject(i);
                    if (seg == null) continue;
                    String tx = seg.optString("c", "");
                    long st = seg.optLong("t", at);
                    text.append(tx);
                    if (!tx.isEmpty())
                        l.parts.add(new Lyrics.Part(tx, st, st + 400));
                }
                if (text.toString().trim().isEmpty()) continue;
                Lyrics.Line nl = new Lyrics.Line(at, at + 3000,
                        text.toString().trim());
                nl.parts.addAll(l.parts); out.lines.add(nl);
            } catch (Exception ignored) {}
            continue;
        }
        Matcher hm = head.matcher(line);
        if (!hm.matches()) continue;
        long at = Long.parseLong(hm.group(1));
        long dur = Long.parseLong(hm.group(2));
        String body = hm.group(3);
        Matcher pm = part.matcher(body);
        List<long[]> times = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        while (pm.find()) {
            times.add(new long[]{Long.parseLong(pm.group(1)),
                    Long.parseLong(pm.group(2))});
            ends.add(pm.end());
        }
        StringBuilder text = new StringBuilder();
        Lyrics.Line l = new Lyrics.Line(at, at + Math.max(1, dur), "");
        for (int i = 0; i < times.size(); i++) {
            int segEnd = i + 1 < times.size()
                    ? body.indexOf('(', ends.get(i)) : body.length();
            if (segEnd < 0) segEnd = body.length();
            String seg = body.substring(ends.get(i), segEnd);
            text.append(seg);
            if (!seg.isEmpty()) l.parts.add(new Lyrics.Part(seg,
                    times.get(i)[0], times.get(i)[0] + times.get(i)[1]));
        }
        if (times.isEmpty()) text.append(body);
        if (text.toString().trim().isEmpty()) continue;
        Lyrics.Line nl = new Lyrics.Line(at, at + Math.max(1, dur),
                text.toString().trim());
        nl.parts.addAll(l.parts); out.lines.add(nl);
    }
    Collections.sort(out.lines, (a, b) -> Long.compare(a.atMs, b.atMs));
    out.finishTier();
    return out;
}
/** QQ QRC: [start,dur]text(s,d)... inside optional XML envelope. */
static Lyrics.Parsed parseQrc(String qrc) {
    Lyrics.Parsed out = new Lyrics.Parsed();
    if (qrc == null) return out;
    String body = qrc;
    Matcher xm = Pattern.compile("LyricContent\\s*=\\s*\"([^\"]*)\"",
            Pattern.DOTALL).matcher(qrc);
    if (xm.find()) body = decodeXml(xm.group(1));
    Pattern head = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    Pattern part = Pattern.compile("\\((\\d+),(\\d+)\\)");
    for (String raw : body.split("\\r?\\n")) {
        Matcher hm = head.matcher(raw.trim());
        if (!hm.matches()) continue;
        long at = Long.parseLong(hm.group(1));
        long dur = Long.parseLong(hm.group(2));
        String rest = hm.group(3);
        Matcher pm = part.matcher(rest);
        StringBuilder text = new StringBuilder();
        List<Lyrics.Part> parts = new ArrayList<>();
        int last = 0;
        while (pm.find()) {
            String seg = rest.substring(last, pm.start());
            long s = Long.parseLong(pm.group(1));
            long d = Long.parseLong(pm.group(2));
            text.append(seg);
            if (!seg.isEmpty()) parts.add(new Lyrics.Part(seg, s, s + d));
            last = pm.end();
        }
        text.append(rest.substring(last));
        if (text.toString().trim().isEmpty()) continue;
        Lyrics.Line l = new Lyrics.Line(at, at + Math.max(1, dur),
                text.toString().trim());
        l.parts.addAll(parts); out.lines.add(l);
    }
    Collections.sort(out.lines, (a, b) -> Long.compare(a.atMs, b.atMs));
    out.finishTier();
    return out;
}
/** KuGou KRC (decrypted text): [start,dur]<off,dur,0>text...
 *  [language:<base64 json>] carries translation/roman tracks. */
static Lyrics.Parsed parseKrc(String krc) {
    Lyrics.Parsed out = new Lyrics.Parsed();
    if (krc == null) return out;
    List<List<String>> compTracks = new ArrayList<>();
    Pattern head = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    Pattern part = Pattern.compile("<(\\d+),(\\d+),\\d+>");
    for (String raw : krc.split("\\r?\\n")) {
        String line = raw.trim();
        if (line.startsWith("[language:")) {
            try {
                String b64 = line.substring(10, line.lastIndexOf(']'));
                String json = new String(android.util.Base64.decode(
                        b64, android.util.Base64.DEFAULT), "UTF-8");
                JSONArray content = new JSONObject(json)
                        .optJSONArray("content");
                if (content != null) for (int i = 0; i < content.length(); i++) {
                    JSONObject track = content.optJSONObject(i);
                    JSONArray lc = track == null ? null
                            : track.optJSONArray("lyricContent");
                    List<String> texts = new ArrayList<>();
                    if (lc != null) for (int j = 0; j < lc.length(); j++) {
                        JSONArray row = lc.optJSONArray(j);
                        texts.add(row != null && row.length() > 0
                                ? row.optString(0, "") : "");
                    }
                    compTracks.add(texts);
                }
            } catch (Throwable ignored) {}
            continue;
        }
        Matcher hm = head.matcher(line);
        if (!hm.matches()) continue;
        long at = Long.parseLong(hm.group(1));
        long dur = Long.parseLong(hm.group(2));
        String rest = hm.group(3);
        Matcher pm = part.matcher(rest);
        List<long[]> times = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        while (pm.find()) {
            times.add(new long[]{Long.parseLong(pm.group(1)),
                    Long.parseLong(pm.group(2))});
            ends.add(pm.end());
        }
        StringBuilder text = new StringBuilder();
        List<Lyrics.Part> parts = new ArrayList<>();
        for (int i = 0; i < times.size(); i++) {
            int segEnd = i + 1 < times.size()
                    ? rest.indexOf('<', ends.get(i)) : rest.length();
            if (segEnd < 0) segEnd = rest.length();
            String seg = rest.substring(ends.get(i), segEnd);
            text.append(seg);
            if (!seg.isEmpty()) parts.add(new Lyrics.Part(seg,
                    at + times.get(i)[0],
                    at + times.get(i)[0] + times.get(i)[1]));
        }
        if (times.isEmpty()) text.append(rest);
        if (text.toString().trim().isEmpty()) continue;
        Lyrics.Line l = new Lyrics.Line(at, at + Math.max(1, dur),
                text.toString().trim());
        l.parts.addAll(parts); out.lines.add(l);
    }
    Collections.sort(out.lines, (a, b) -> Long.compare(a.atMs, b.atMs));
    // First companion track = translation, second = romanization
    // (common KRC convention; only applied when sizes line up).
    for (int t = 0; t < Math.min(2, compTracks.size()); t++) {
        List<String> texts = compTracks.get(t);
        for (int i = 0; i < Math.min(out.lines.size(), texts.size()); i++)
            if (t == 0) out.lines.get(i).trans = texts.get(i);
            else out.lines.get(i).roman = texts.get(i);
    }
    out.finishTier();
    return out;
}
static Lyrics.Parsed parseAny(String format, String raw) {
    if (raw == null || raw.trim().isEmpty()) return new Lyrics.Parsed();
    String f = format == null ? "" : format.toLowerCase(Locale.US);
    if (f.contains("ttml") || raw.contains("<tt")) return parseTtml(raw);
    if (f.contains("yrc")) return parseYrc(raw);
    if (f.contains("qrc")) return parseQrc(raw);
    if (f.contains("krc")) return parseKrc(raw);
    Lyrics.Parsed p = new Lyrics.Parsed();
    p.lines.addAll(parseLrc(raw));
    if (p.lines.isEmpty()) p.plain = raw.trim();
    p.finishTier();
    return p;
}
}
