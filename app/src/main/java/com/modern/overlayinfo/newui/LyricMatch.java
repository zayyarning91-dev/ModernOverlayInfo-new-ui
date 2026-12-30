package com.modern.overlayinfo.newui;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lyric matching v1.7.3 (pure, tested): metadata normalization,
 *  query variants, candidate scoring. Providers often received
 *  dirty YouTube-style metadata ("Song (Official Video)", artist
 *  "Channel - Topic") and returned nothing or the wrong version
 *  (live / slowed / karaoke). Clean first, try several queries,
 *  score every candidate, reject low scores instead of showing
 *  wrong lyrics. */
final class LyricMatch {
    static final int THRESHOLD = 60;
    /** Bump when matching logic changes: part of cache/negative keys
     *  so stale no-result entries from older matchers are ignored. */
    static final int MATCHER_VERSION = 6; // v6: tier downgrade + no-metadata deferral, drop stale cache/negative
    static final long NEGATIVE_TTL_MS = 10 * 60 * 1000L;

    static final class Cleaned {
        String title = "", baseTitle = "", artist = "",
                primaryArtist = "", album = "";
        String rawTitle = "", rawArtist = "", rawAlbum = "";
        final List<String> artists = new ArrayList<>();
        final List<String> featured = new ArrayList<>();
        final Set<String> variants = new LinkedHashSet<>();
        boolean splitArtistTitle = false;
        /** Artist parsed from inside the title ("Artist - Title")
         *  when the artist field was a channel/uploader name. */
        String embeddedArtist = "", channelArtist = "";
        /** Swapped embedded interpretation ("Title - Artist"):
         *  altTitle/altArtist, used for query + scoring fallback. */
        String altTitle = "", altArtist = "";
        String describe() {
            return (artist.isEmpty() ? "" : artist + " – ") + title
                    + (variants.isEmpty() ? "" : "  [" + variants + "]");
        }
    }
    static final class Query {
        final String title, artist, album, label;
        final int assumedScore;
        Query(String t, String a, String al, String label, int assumed) {
            title = t; artist = a; album = al;
            this.label = label; assumedScore = assumed;
        }
    }
    static final class Candidate {
        String providerId = "", title = "", artist = "", album = "",
                ref = "", reason = "";
        long durationMs = 0;
        int score = -1, tier = 0;
        /** Search hit with no title/artist metadata at all: score is
         *  assumed from query position/duration only, never trusted
         *  over a metadata-backed match. */
        boolean noMetadata = false;
    }
    static final class Score {
        final int value; final String reason;
        Score(int v, String r) { value = v; reason = r; }
    }
    static final class OverrideRec {
        String provider = "", title = "", artist = "", album = "",
                ref = "";
        long durationMs = 0;
    }

    // ---------- folding / similarity ----------
    static String fold(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        n = n.toLowerCase(Locale.US).replace("&", " and ");
        StringBuilder sb = new StringBuilder();
        for (char ch : n.toCharArray())
            sb.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        return sb.toString().trim().replaceAll("\\s+", " ");
    }
    private static Set<String> tokens(String s) {
        Set<String> out = new HashSet<>();
        for (String t : fold(s).split(" ")) {
            if (t.isEmpty()) continue;
            out.add(t);
            // CJK titles have no spaces: character bigrams make
            // token similarity work instead of all-or-nothing.
            boolean cjk = false;
            for (char ch : t.toCharArray())
                if (ch >= 0x2E80) { cjk = true; break; }
            if (cjk && t.length() > 1)
                for (int i = 0; i + 1 < t.length(); i++)
                    out.add(t.substring(i, i + 2));
        }
        return out;
    }
    /** Romanized form for search: Latin diacritics folded, Cyrillic/
     *  Greek transliterated. "" when unchanged or still non-Latin
     *  (CJK/Arabic etc. keep the original-script query instead). */
    static String romanize(String s) {
        if (s == null || s.trim().isEmpty()) return "";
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
        StringBuilder out = new StringBuilder();
        for (char ch : s.toCharArray()) {
            String low = String.valueOf(Character.toLowerCase(ch));
            String rep = null;
            for (String[] e : map) if (e[0].equals(low)) { rep = e[1]; break; }
            if (rep == null) out.append(ch);
            else out.append(Character.isUpperCase(ch) && !rep.isEmpty()
                    ? Character.toUpperCase(rep.charAt(0))
                      + rep.substring(1) : rep);
        }
        String folded = Normalizer.normalize(out.toString(),
                Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        for (char ch : folded.toCharArray())
            if (Character.isLetter(ch) && ch >= 0x0250) return "";
        return fold(folded).equals(fold(s)) ? "" : folded.trim();
    }
    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost);
            }
            prev = cur;
        }
        return prev[b.length()];
    }
    /** 0..1 similarity: token dice + containment + edit ratio. */
    static double similarity(String a, String b) {
        String fa = fold(a), fb = fold(b);
        if (fa.isEmpty() || fb.isEmpty()) return 0;
        if (fa.equals(fb)) return 1;
        Set<String> ta = tokens(a), tb = tokens(b);
        int inter = 0;
        for (String t : ta) if (tb.contains(t)) inter++;
        double dice = ta.isEmpty() || tb.isEmpty() ? 0
                : 2.0 * inter / (ta.size() + tb.size());
        double contain = (fa.contains(fb) || fb.contains(fa))
                ? (double) Math.min(fa.length(), fb.length())
                  / Math.max(fa.length(), fb.length()) : 0;
        int maxLen = Math.max(fa.length(), fb.length());
        double edit = maxLen == 0 ? 0
                : 1.0 - (double) editDistance(fa, fb) / maxLen;
        double best = Math.max(dice, Math.max(contain, edit * 0.92));
        // "Imagine" vs "09 Imagine" / "Imagine Remastered": subset.
        if (inter == Math.min(ta.size(), tb.size()) && inter > 0)
            best = Math.max(best, 0.7);
        return best;
    }

    // ---------- variant flags ----------
    private static final String[][] VARIANT_PATTERNS = {
        {"karaoke", "\\bkaraoke\\b"},
        {"instrumental", "\\binstrumental\\b"},
        {"cover", "\\bcover\\b"},
        {"slowed", "\\bslowed\\b"},
        {"nightcore", "\\bnightcore\\b"},
        {"sped", "\\bsped\\s*up\\b"},
        {"reverb", "\\breverb\\b"},
        {"remix", "\\bremix\\b|\\bmix\\b(?=\\s*[\\)\\]])"},
        {"acoustic", "\\bacoustic\\b"},
        {"unplugged", "\\bunplugged\\b"},
        {"piano", "\\bpiano\\s+version\\b"},
        {"orchestral", "\\borchestral\\b"},
        {"demo", "\\bdemo\\b(?=\\s*[\\)\\]]|\\s*$)"},
        {"extended", "\\bextended\\b"},
        {"radioedit", "\\bradio\\s+edit\\b"},
        {"remaster", "\\bremaster(ed)?\\b"},
        // "live" only as a version tag, not a song word ("Live Forever")
        {"live", "[\\(\\[][^\\]\\)]*\\blive\\b|\\blive\\s+(at|from|version|session)\\b|-\\s*live\\s*$"},
    };
    static Set<String> variantFlags(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        String low = text.toLowerCase(Locale.US);
        for (String[] vp : VARIANT_PATTERNS)
            if (Pattern.compile(vp[1]).matcher(low).find()) out.add(vp[0]);
        return out;
    }
    private static int variantPenalty(String v) {
        switch (v) {
            case "karaoke": case "instrumental": return 45;
            case "cover": return 40;
            case "slowed": case "nightcore": case "sped": return 30;
            case "live": case "remix": return 38;
            case "reverb": return 25;
            case "acoustic": case "unplugged": case "piano":
            case "orchestral": return 30;
            case "demo": return 20;
            case "extended": case "radioedit": return 12;
            default: return 0; // remaster: same timing
        }
    }

    // ---------- normalization ----------
    private static final Pattern JUNK_BRACKET = Pattern.compile(
            "(?i)official|video|audio|lyrics?|\\bmv\\b|\\bhd\\b|4k|8k|"
            + "visualizer|explicit|clean|full\\s+song|out\\s+now|"
            + "prod\\.?\\s+by|music\\s+video|lyric\\s+video|"
            + "official\\s+visualizer|remaster");
    private static String stripJunkBrackets(String s, Cleaned c) {
        Matcher m = Pattern.compile("[\\(\\[]([^\\]\\)]*)[\\)\\]]")
                .matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inside = m.group(1);
            Set<String> vars = variantFlags("(" + inside + ")");
            boolean junk = JUNK_BRACKET.matcher(inside).find()
                    || !vars.isEmpty()
                    || inside.trim().matches("(?i)(feat|ft|featuring)\\..*");
            if (c != null) c.variants.addAll(vars);
            m.appendReplacement(sb, junk ? " " : Matcher.quoteReplacement(m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString();
    }
    static String cleanArtist(String raw) {
        if (raw == null) return "";
        String a = raw.trim();
        // Channel/uploader suffixes are not part of the artist:
        // "Keisya Levronka Channel", "Artist - Topic",
        // "Artist Official Channel", "ArtistVEVO".
        for (int i = 0; i < 3; i++) {
            String before = a;
            a = a.replaceAll("(?i)\\s*[-\u2013\u2014|]\\s*"
                    + "(official\\s+channel|official|channel|topic|vevo)\\s*$", "");
            a = a.replaceAll("(?i)\\s+"
                    + "(official\\s+channel|official|channel|topic)\\s*$", "");
            a = a.replaceAll("(?i)(?<=\\S)vevo\\s*$", "");
            if (a.equals(before)) break;
        }
        if (a.matches("(?i)official(\\s+channel)?|channel|topic|vevo"))
            a = "";
        a = stripJunkBrackets(a, null);
        return a.replaceAll("\\s+", " ").trim()
                .replaceAll("[\\s\\-|]+$", "").trim();
    }
    static List<String> splitArtists(String artist) {
        List<String> out = new ArrayList<>();
        if (artist == null) return out;
        for (String part : artist.split(
                "(?i)\\s*(?:,|&|\\bx\\b|×|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bwith\\b)\\s*")) {
            String p = cleanArtist(part);
            if (!p.isEmpty() && !out.contains(p)) out.add(p);
        }
        return out;
    }
    private static String extractFeatured(String title, Cleaned c) {
        Matcher m = Pattern.compile(
                "(?i)[\\(\\[]\\s*(?:feat\\.?|ft\\.?|featuring)\\s+([^\\)\\]]+)[\\)\\]]")
                .matcher(title);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            for (String f : splitArtists(m.group(1)))
                if (!c.featured.contains(f)) c.featured.add(f);
            m.appendReplacement(sb, " ");
        }
        m.appendTail(sb);
        title = sb.toString();
        Matcher t = Pattern.compile(
                "(?i)\\s+(?:feat\\.?|ft\\.?|featuring)\\s+(.+)$")
                .matcher(title.trim());
        if (t.find()) {
            for (String f : splitArtists(t.group(1)))
                if (!c.featured.contains(f)) c.featured.add(f);
            title = title.substring(0, t.start());
        }
        // prod. by X is not part of the song name
        title = title.replaceAll("(?i)[\\(\\[]\\s*prod\\.?\\s+by[^\\)\\]]*[\\)\\]]", " ");
        title = title.replaceAll("(?i)\\s+prod\\.?\\s+by\\s+.*$", "");
        return title;
    }
    private static String stripTrailingJunk(String title) {
        String t = title.trim();
        // "Song - Official Video" / "Song | Lyrics" / "Song - MV"
        t = t.replaceAll("(?i)\\s*[-|]\\s*(official\\s+)?"
                + "(music\\s+)?(video|audio|lyrics?|mv|visualizer|hd|4k)"
                + "(\\s+video|\\s+audio)?\\s*$", "");
        t = t.replaceAll("(?i)\\s+(official\\s+)?"
                + "(music\\s+video|lyric\\s+video|official\\s+video|"
                + "official\\s+audio|lyrics|visualizer)\\s*$", "");
        t = t.replaceAll("(?i)\\s+\\b(mv|hd|4k|8k)\\s*$", "");
        return t.replaceAll("\\s+", " ").trim()
                .replaceAll("[\\s\\-|]+$", "").trim();
    }
    static Cleaned clean(String rawTitle, String rawArtist,
                         String rawAlbum) {
        Cleaned c = new Cleaned();
        c.rawTitle = rawTitle == null ? "" : rawTitle.trim();
        c.rawArtist = rawArtist == null ? "" : rawArtist.trim();
        c.rawAlbum = rawAlbum == null ? "" : rawAlbum.trim();
        String title = c.rawTitle;
        String artist = cleanArtist(c.rawArtist);
        // Split "Artist - Title" (YouTube style).
        Matcher split = Pattern.compile("^(.{1,80}?)\\s+[-–—|]\\s+(.+)$")
                .matcher(title);
        if (split.matches()) {
            String left = split.group(1).trim();
            String right = split.group(2).trim();
            String leftClean = cleanArtist(left);
            boolean leftIsArtist = artist.isEmpty()
                    || fold(leftClean).equals(fold(artist))
                    || fold(artist).contains(fold(leftClean))
                    || fold(leftClean).contains(fold(artist))
                    || left.toLowerCase(Locale.US).endsWith("topic")
                    || left.toLowerCase(Locale.US).endsWith("vevo");
            String rightMeaningful = fold(right.replaceAll(
                    "(?i)official|music|video|audio|lyrics?|mv|hd|4k|"
                    + "visualizer|full|song", " "));
            boolean rightIsJunk = JUNK_BRACKET.matcher(right).find()
                    && rightMeaningful.length() <= 2
                    && variantFlags(right).isEmpty();
            String rightClean = cleanArtist(right);
            boolean rightIsArtist = !artist.isEmpty()
                    && (fold(rightClean).equals(fold(artist))
                        || fold(artist).contains(fold(rightClean))
                        && fold(rightClean).length() >= 3);
            if (rightIsArtist && !leftIsArtist && !rightIsJunk) {
                // "Title - Artist", artist field confirms the right side.
                title = left;
                c.splitArtistTitle = true;
            } else if (leftIsArtist && !rightIsJunk) {
                // Prefer the embedded clean artist when the artist
                // field only adds channel junk ("Keisya Levronka
                // Channel" vs embedded "Keisya Levronka").
                if (artist.isEmpty() || leftClean.length() >= artist.length()
                        || fold(artist).contains(fold(leftClean)))
                    artist = leftClean;
                title = right;
                c.splitArtistTitle = true;
            } else if (rightIsJunk) {
                title = left;
            } else if (plausibleEmbeddedArtist(leftClean)
                    && plausibleEmbeddedTitle(right)) {
                // Artist field is a channel/uploader ("Lost Panda")
                // and the real artist is embedded in the title:
                // "Taylor Swift - Love Story (Lyrics)".
                c.channelArtist = artist;
                c.embeddedArtist = leftClean;
                artist = leftClean;
                title = right;
                c.splitArtistTitle = true;
            }
        }
        c.variants.addAll(variantFlags(title));
        title = extractFeatured(title, c);
        title = stripJunkBrackets(title, c);
        title = stripTrailingJunk(title);
        // Variant words left bare at the end ("Song Live", "Song Remix")
        // stay as flags; base title drops them for comparison.
        String base = title.replaceAll("[\\(\\[][^\\]\\)]*[\\)\\]]", " ");
        base = base.replaceAll("(?i)\\b(slowed|reverb|nightcore|karaoke|"
                + "instrumental|acoustic|unplugged|remix|cover|extended|"
                + "remaster(ed)?|sped\\s+up|radio\\s+edit)\\b", " ");
        base = base.replaceAll("(?i)\\s*-?\\s*live\\s*$", "");
        c.baseTitle = base.replaceAll("\\s+", " ").trim()
                .replaceAll("[\\s\\-|+]+$", "").trim();
        if (c.baseTitle.isEmpty()) c.baseTitle = title;
        // Query title keeps meaningful variants (not remaster).
        StringBuilder qt = new StringBuilder(c.baseTitle);
        for (String v : c.variants)
            if (!v.equals("remaster") && !fold(qt.toString()).contains(v))
                qt.append(' ').append(v.equals("sped") ? "sped up"
                        : v.equals("radioedit") ? "radio edit" : v);
        c.title = qt.toString().trim();
        if (c.title.isEmpty()) c.title = c.rawTitle;
        if (!c.embeddedArtist.isEmpty()) {
            c.altTitle = c.embeddedArtist;
            c.altArtist = c.title;
        }
        c.artist = artist;
        c.artists.addAll(splitArtists(artist));
        c.primaryArtist = c.artists.isEmpty() ? artist : c.artists.get(0);
        String album = stripJunkBrackets(c.rawAlbum, null);
        album = album.replaceAll("(?i)\\s*-\\s*(single|ep)\\s*$", "");
        c.album = album.replaceAll("\\s+", " ").trim();
        return c;
    }

    /** Left side of "X - Y" plausibly an artist name: 1-4 words,
     *  no variant/junk words. */
    static boolean plausibleEmbeddedArtist(String left) {
        if (left == null) return false;
        String f = fold(left);
        if (f.isEmpty() || f.length() < 2) return false;
        String[] words = f.split(" ");
        if (words.length < 1 || words.length > 4) return false;
        if (!variantFlags(left).isEmpty()) return false;
        if (JUNK_BRACKET.matcher(left).find()) return false;
        for (String w : words)
            if (w.equals("lyrics") || w.equals("lyric") || w.equals("song")
                    || w.equals("official") || w.equals("video")
                    || w.equals("audio") || w.equals("live")
                    || w.equals("remix") || w.equals("cover")
                    || w.equals("karaoke") || w.equals("instrumental"))
                return false;
        return true;
    }
    /** Right side plausibly a song title (not just a version tag). */
    static boolean plausibleEmbeddedTitle(String right) {
        if (right == null) return false;
        String t = stripTrailingJunk(stripJunkBrackets(right, null));
        String f = fold(t);
        if (f.length() < 2) return false;
        // "Imagine - Live" / "Song - Remix": right is only a variant.
        String stripped = f.replaceAll(
                "\\b(live|remix|karaoke|instrumental|acoustic|cover|"
                + "slowed|reverb|nightcore|extended|remaster|version|"
                + "official|video|audio|lyrics|mv|hd|4k)\\b", " ")
                .trim().replaceAll("\\s+", " ");
        return stripped.length() >= 2;
    }

    // ---------- query variants ----------
    static List<Query> queryVariants(Cleaned c) {
        List<Query> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addQuery(out, seen, c.title, c.artist, c.album, "cleaned", 90);
        if (!c.primaryArtist.equals(c.artist))
            addQuery(out, seen, c.title, c.primaryArtist, c.album,
                    "primary artist", 88);
        if (!c.featured.isEmpty())
            addQuery(out, seen,
                    c.title + " feat. " + join(c.featured, ", "),
                    c.artist, c.album, "feat included", 88);
        String romanTitle = romanize(c.title);
        String romanArtist = romanize(c.artist);
        if (!romanTitle.isEmpty() || !romanArtist.isEmpty())
            addQuery(out, seen,
                    romanTitle.isEmpty() ? c.title : romanTitle,
                    romanArtist.isEmpty() ? c.artist : romanArtist,
                    "", "romanized", 87);
        if (!c.embeddedArtist.isEmpty()) {
            // Embedded artist first (cleaned above), then the swapped
            // "Title - Artist" reading, title only, original last:
            // the channel name in the original must not poison search.
            addQuery(out, seen, c.altTitle, c.altArtist, "",
                    "embedded swapped", 86);
            addQuery(out, seen, c.title, "", "", "title only", 70);
            addQuery(out, seen, c.rawTitle, cleanArtist(c.rawArtist),
                    c.rawAlbum, "original", 60);
            return out;
        }
        addQuery(out, seen, c.rawTitle, cleanArtist(c.rawArtist),
                c.rawAlbum, "original", 84);
        if (!c.artist.isEmpty() && !c.title.isEmpty()
                && !fold(c.artist).equals(fold(c.title)))
            addQuery(out, seen, c.artist, c.title, "", "swapped", 72);
        addQuery(out, seen, c.title, "", "", "title only", 62);
        return out;
    }
    private static void addQuery(List<Query> out, Set<String> seen,
                                 String t, String a, String al,
                                 String label, int assumed) {
        if (t == null || t.trim().isEmpty()) return;
        String key = fold(t) + "|" + fold(a);
        if (!seen.add(key)) return;
        out.add(new Query(t.trim(), a == null ? "" : a.trim(),
                al == null ? "" : al.trim(), label, assumed));
    }
    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    // ---------- scoring ----------
    static Score score(Cleaned song, long songDurationMs,
                       String candTitle, String candArtist,
                       String candAlbum, long candDurationMs) {
        Score main = scoreOne(song, songDurationMs, candTitle,
                candArtist, candAlbum, candDurationMs);
        if (song.altTitle.isEmpty() || song.altArtist.isEmpty())
            return main;
        // "Title - Artist" reading of an embedded split.
        Cleaned alt = clean(song.altTitle, song.altArtist, song.album);
        Score swapped = scoreOne(alt, songDurationMs, candTitle,
                candArtist, candAlbum, candDurationMs);
        return swapped.value > main.value
                ? new Score(swapped.value,
                        "embedded swapped · " + swapped.reason)
                : main;
    }
    private static Score scoreOne(Cleaned song, long songDurationMs,
                       String candTitle, String candArtist,
                       String candAlbum, long candDurationMs) {
        Cleaned cand = clean(candTitle, candArtist, candAlbum);
        double titleSim = Math.max(
                similarity(song.baseTitle, cand.baseTitle),
                similarity(song.title, cand.title));
        boolean artistKnown = !song.artist.isEmpty()
                && !cand.artist.isEmpty();
        double artistSim = 0;
        if (artistKnown) {
            artistSim = similarity(song.artist, cand.artist);
            for (String a : song.artists)
                for (String b : cand.artists)
                    artistSim = Math.max(artistSim, similarity(a, b));
            for (String f : song.featured)
                artistSim = Math.max(artistSim,
                        similarity(f, cand.artist) * 0.9);
        }
        double value = (artistKnown ? 55 : 75) * titleSim
                + (artistKnown ? 30 * artistSim : 0);
        StringBuilder why = new StringBuilder();
        why.append("title ").append(Math.round(titleSim * 100)).append('%');
        if (artistKnown)
            why.append(", artist ").append(Math.round(artistSim * 100))
               .append('%');
        if (artistKnown && artistSim < 0.25) {
            value -= 18; why.append(", artist mismatch");
        }
        // Duration: strong signal when both known.
        if (songDurationMs > 0 && candDurationMs > 0) {
            long diffS = Math.abs(songDurationMs - candDurationMs) / 1000;
            why.append(", dur ±").append(diffS).append('s');
            if (diffS <= 2) value += 10;
            else if (diffS <= 5) value += 7;
            else if (diffS <= 10) value += 3;
            else if (diffS <= 20) value -= 20;
            else value -= 35;
        }
        if (!song.album.isEmpty() && !cand.album.isEmpty()) {
            double albumSim = similarity(song.album, cand.album);
            value += 5 * albumSim;
            if (albumSim > 0.8) why.append(", album match");
        }
        // Variant mismatch: candidate is a different version.
        int penalty = 0;
        List<String> bad = new ArrayList<>();
        for (String v : cand.variants)
            if (!song.variants.contains(v) && variantPenalty(v) > 0) {
                penalty += variantPenalty(v); bad.add(v);
            }
        penalty = Math.min(50, penalty);
        if (penalty > 0) {
            value -= penalty;
            why.append(", variant ").append(bad).append(" -").append(penalty);
        }
        // Song is a variant but candidate is the studio version.
        int missing = 0;
        for (String v : song.variants)
            if (!cand.variants.contains(v))
                missing += variantPenalty(v) / 2;
        missing = Math.min(25, missing);
        if (missing > 0) {
            value -= missing;
            why.append(", missing variant -").append(missing);
        }
        if (titleSim < 0.4) value = Math.min(value, 40);
        int v = (int) Math.max(0, Math.min(100, Math.round(value)));
        return new Score(v, why.toString());
    }
    static boolean accept(int score) { return score >= THRESHOLD; }

    // ---------- negative cache + manual override (pure) ----------
    static boolean negativeFresh(long atMs, long nowMs) {
        return atMs > 0 && nowMs - atMs < NEGATIVE_TTL_MS;
    }
    private static final String FS = "\u001f", RS = "\u001e";
    private static String safe(String s) {
        return s == null ? "" : s.replace(FS, " ").replace(RS, " ")
                .replace("\n", " ");
    }
    /** Map string: lines of key RS provider FS title FS artist FS
     *  album FS duration FS ref. Keys/values never contain FS/RS. */
    static String putOverride(String map, String key, OverrideRec r) {
        // Defence in depth (Phase 4 Bini audit): a ref is an id or
        // URL, never raw lyric text. Oversized/markup refs (full
        // TTML/LRC) are dropped instead of persisted in prefs.
        String ref = r.ref == null ? "" : r.ref.trim();
        if (ref.length() > 2048 || ref.contains("<")
                || ref.contains("\n")) ref = "";
        String line = safe(key) + RS + safe(r.provider) + FS
                + safe(r.title) + FS + safe(r.artist) + FS
                + safe(r.album) + FS + r.durationMs + FS + safe(ref);
        List<String> lines = new ArrayList<>();
        if (map != null) for (String l : map.split("\n"))
            if (!l.isEmpty() && !l.startsWith(safe(key) + RS)) lines.add(l);
        lines.add(line);
        while (lines.size() > 100) lines.remove(0);
        return join(lines, "\n");
    }
    static OverrideRec getOverride(String map, String key) {
        if (map == null) return null;
        for (String l : map.split("\n")) {
            if (!l.startsWith(safe(key) + RS)) continue;
            String[] f = l.substring(safe(key).length() + 1).split(FS, -1);
            if (f.length < 6) return null;
            OverrideRec r = new OverrideRec();
            r.provider = f[0]; r.title = f[1]; r.artist = f[2];
            r.album = f[3];
            try { r.durationMs = Long.parseLong(f[4]); }
            catch (Exception ignored) {}
            r.ref = f[5];
            return r;
        }
        return null;
    }
    static String removeOverride(String map, String key) {
        List<String> lines = new ArrayList<>();
        if (map != null) for (String l : map.split("\n"))
            if (!l.isEmpty() && !l.startsWith(safe(key) + RS)) lines.add(l);
        return join(lines, "\n");
    }
    static String putNegative(String map, String key, long atMs) {
        List<String> lines = new ArrayList<>();
        if (map != null) for (String l : map.split("\n"))
            if (!l.isEmpty() && !l.startsWith(safe(key) + RS)) lines.add(l);
        lines.add(safe(key) + RS + atMs);
        while (lines.size() > 100) lines.remove(0);
        return join(lines, "\n");
    }
    static long getNegative(String map, String key) {
        if (map == null) return 0;
        for (String l : map.split("\n"))
            if (l.startsWith(safe(key) + RS)) {
                try {
                    return Long.parseLong(
                            l.substring(safe(key).length() + 1));
                } catch (Exception e) { return 0; }
            }
        return 0;
    }
    static String removeNegative(String map, String key) {
        return removeOverride(map, key);
    }
    static List<String> variantNames() {
        return Arrays.asList("live", "remix", "karaoke", "instrumental",
                "cover", "acoustic", "slowed", "reverb", "nightcore");
    }
    private LyricMatch() {}
}
