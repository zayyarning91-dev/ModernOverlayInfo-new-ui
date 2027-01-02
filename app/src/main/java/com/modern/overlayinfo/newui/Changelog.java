package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.List;

/** Version changes log shown in Settings > App version > What's new!
 *  EVERY future version MUST add its entry at the TOP of ENTRIES
 *  (newest first). This is the single obvious place for changelog data. */
final class Changelog {
    /** Single version constant (manual build has no BuildConfig):
     *  build.sh VERSION_NAME must match this; the HTTP User-Agent
     *  and Settings version derive from the same release. build.sh VERSION_CODE 32. */
    static final String CURRENT_VERSION = "1.1.30-beta";
    static final class Entry {
        final String version;
        final String[] changes;
        Entry(String version, String... changes) {
            this.version = version; this.changes = changes;
        }
    }

    static final Entry[] ENTRIES = {
        new Entry("v" + CURRENT_VERSION,
            "Today's 10 words no longer show one after another: they are scattered randomly through the banner rotation, mixed in with the news, weather and other items, so a word pops up here and there instead of 10 in a row",
            "v1.1.30-beta, versionCode 32; APK name ends with -new-ui"),
        new Entry("v1.1.29-beta",
            "Word of the day is now 10 Bahasa Melayu words a day (daily + workplace, Burmese translation) rotating in the banner. In Broadcast Feed > Word of the day you can see today's 10, tap Known on a word you already know -- it is skipped for good and replaced at once -- or tap Renew the word to replace today's whole set of 10 with the next 10",
            "v1.1.29-beta, versionCode 31; APK name ends with -new-ui"),
        new Entry("v1.1.28-beta",
            "Pause on front camera now has its own switch in Settings, directly above the Lyrics section (ON by default). Turn it OFF and the banner and lyric keep showing while the front camera is in use, with no camera watching at all; turning it OFF while paused resumes both at once",
            "v1.1.28-beta, versionCode 30; APK name ends with -new-ui"),
        new Entry("v1.1.27-beta",
            "Word of the day in the banner: one Bahasa Melayu word or phrase a day for daily conversation and the workplace, with Burmese translation (for example selamat pagi \u2014 \u1019\u1004\u103a\u1002\u101c\u102c\u1014\u1036\u1014\u1000\u103a\u1001\u1004\u103a\u1038\u1015\u102c), alternating daily and workplace words from a bundled list -- no internet needed, and it keeps showing offline. Turn it on or off in Broadcast Feed > Content > Word of the day",
            "Front camera pause: while the front camera is in use (selfie, video call), the banner and the lyric both pause and hide, then resume by themselves when the camera is free again. No camera permission is needed and no camera is opened -- Android only reports that the front camera is busy",
            "v1.1.27-beta, versionCode 29; APK name ends with -new-ui"),
        new Entry("v1.1.26-beta",
            "Gemini news summaries now pull a concrete new fact from the article or snippet (key finding, number, reason or outcome) instead of just rephrasing the headline, and the cap is raised from 15 to 20 words; with no article context it still condenses the headline, and any failure keeps the headline as before",
            "v1.1.26-beta, versionCode 28; APK name ends with -new-ui"),
        new Entry("v1.1.25-beta",
            "News summaries now read the article itself when possible (Method 2): the app fetches each story page with short timeouts and gives Gemini the article text, falling back to the RSS description, then the headline -- still one short 1-line summary, and any failure keeps the headline as before",
            "Debug log now shows each Gemini summary before/after (original headline, summary, and whether it came from article, RSS or headline) so summary quality can be checked from the exported log; the API key is never logged",
            "Debug Share now shares the log directly as a .md file to another app instead of plain text; Export log (.md) and Copy are unchanged",
            "v1.1.25-beta, versionCode 27; APK name ends with -new-ui"),
        new Entry("v1.1.24-beta",
            "Duplicate fetches fixed: adding a keyword or refreshing no longer fetches news (and the Gemini summary) or weather (and RainViewer) twice back-to-back -- identical queued fetches now coalesce into one, and changed inputs still trigger exactly one fresh fetch",
            "v1.1.24-beta, versionCode 26; APK name ends with -new-ui"),
        new Entry("v1.1.23-beta",
            "Rain now comes from RainViewer live radar (real reflectivity at your exact location, free public API, no key) instead of the weather provider model -- the provider still supplies temperature, feels-like and the rest. Weak echo under 15 dBZ honestly reads No rain, and if the radar is unavailable, stale, or has no coverage at your location, the provider rain value is used as before. Radar by RainViewer (rainviewer.com)",
            "v1.1.23-beta, versionCode 25; APK name ends with -new-ui"),
        new Entry("v1.1.22-beta",
            "Gemini summary fixed: the old gemini-2.5-flash model was retired for new users (HTTP 404 in the debug log), so summaries now use Google's replacement gemini-3.5-flash-lite; a failed summary now logs the redacted error reason",
            "Weather refreshes the moment the connection returns after an offline failure -- no waiting for the refresh interval, and the offline icon clears as soon as the fresh weather loads",
            "v1.1.22-beta, versionCode 24; APK name ends with -new-ui"),
        new Entry("v1.1.21-beta",
            "Broadcast Feed page is tidy now: every group (Content, Local holidays, Count days, Current conditions, News keywords, Calendar, Playback & location, Refresh interval, Show in modes) is one line -- tap to expand it in place",
            "Banner offline mechanic: holidays, count days and calendar keep showing normally with no internet. News is fetched once a day and shown for that day; when the daily news fetch or the weather cannot load, the offline icon shows instead of stale data",
            "News can show a short AI 1-line summary (about 15 words) instead of the raw headline: add your free Gemini API key in Broadcast Feed > News keywords > Gemini API key. No key or summary failure = headline as before. The key is masked on screen and included in settings export",
            "v1.1.21-beta, versionCode 23; APK name ends with -new-ui"),
        new Entry("v1.1.20-beta",
            "Offline indicator fixed: the icon-only satellite dish (no text by design) was being dropped by the banner's empty-text guard, so it could never show when there is no connection -- it now survives and displays",
            "v1.1.20-beta, versionCode 22; APK name ends with -new-ui"),
        new Entry("v1.1.19-beta",
            "News headline now rolls exactly once from start to end, holds briefly at the end, then moves to the next item -- it no longer wraps back and rolls the same headline again (the roll cycle looped, and the entrance animation zeroed the roll distance so rotation waited far too long)",
            "v1.1.19-beta, versionCode 21; APK name ends with -new-ui"),
        new Entry("v1.1.18-beta",
            "News headlines now stay until the full headline roll finishes (entrance, holds and travel) instead of being cut at the default display duration; non-rolling items keep their duration",
            "Banner text style on the Broadcast Feed page: text colour swatch picker, shadow on/off + strength, outline on/off + strength; until you pick values the banner keeps following the current mode style",
            "v1.1.18-beta, versionCode 20; APK name ends with -new-ui"),
        new Entry("v1.1.17-beta",
            "Settings groups collapse to one line each (tap to expand): More permissions (Usage Access to Location + Calendar), Behaviour, Quick Settings tiles and Battery & data; Root, Shizuku, Precise reading test, Overlay permission and Debug mode stay visible outside the groups",
            "v1.1.17-beta, versionCode 19; APK name ends with -new-ui"),
        new Entry("v1.1.16-beta",
            "Broadcast conditions now show one per banner slot (Rain, Feels like, etc. rotate separately, each with its own duration) instead of combined into one line",
            "Same global + regional holiday shows only the global one, so it takes one display slot instead of two",
            "v1.1.16-beta, versionCode 18; APK name ends with -new-ui"),
        new Entry("v1.1.15-beta",
            "Lyric shadow + backdrop is now ONE combined switch applying to both the lyric and translation text together, with Shadow amount (0-100%) and Backdrop amount (0-100%, no longer capped at 90%) steppers on the Lyrics page; your old separate switch settings carry over",
            "Charging alerts in Settings is now one line (tap to expand the 80% / Fully charged cards, chips and alert sound inside)",
            "New Lyric / translation gap option (0-20dp) adjusts the space between the lyric row and the translation row",
            "v1.1.15-beta, versionCode 17; APK name ends with -new-ui"),
        new Entry("v1.1.14-beta",
            "Lyric colour picker now shows visible colour swatches with a live preview (main + translation) instead of a hex-code list",
            "Lyric text shadow and translucent backdrop options on the Lyrics page (shadow on/off, backdrop on/off + opacity), lyric text only - other labels unchanged",
            "Typewriter lyric effect is slower: it now respects the Lyric animation duration setting (200-5000ms) instead of a hard ~700ms cap, in the overlay and the animation preview",
            "v1.1.14-beta, versionCode 16; APK name ends with -new-ui"),
        new Entry("v1.1.13-beta",
            "Long lyric lines now split into timed word-boundary chunks across the line duration instead of wrapping/truncating, with the translation always on its own second row (even with marquee on) and chunked the same way",
            "Lyric animation is much slower: its own 200-5000ms duration setting on the Lyrics page (old speed migrated), independent of normal label animation speed",
            "Lyrics is standalone like Broadcast: removed from the general Labels list, with master, per-mode show/hide, animation duration and separate main/translation colours on the Lyrics page; existing centre-lyrics modes keep working",
            "v1.1.13-beta, versionCode 15; APK name ends with -new-ui"),
        new Entry("v1.1.12-beta",
            "Broadcast banner now stops as soon as lyrics starts, before the first lyric line: when Prioritize lyric is on, an active song/fetch/lyric loop hides the banner immediately (no rotate, no fetch) and the banner resumes when playback stops; lyrics master on alone with no song does not hide it",
            "v1.1.12-beta, versionCode 14; APK name ends with -new-ui"),
        new Entry("v1.1.11-beta",
            "Holiday banner duplicate tags fixed: feed names like New Year's Day (regional holiday) are cleaned, so a holiday that is both national/global and regional shows only once with no suffix, and a regional-only holiday shows (regional) exactly once - never (regional holiday) (regional)",
            "v1.1.11-beta, versionCode 13; APK name ends with -new-ui"),
        new Entry("v1.1.10-beta",
            "Holiday banner text is shorter: when the same holiday is both global and regional only the global one shows (no duplicate), a regional-only holiday is labelled (regional) after its name, and the trailing Today is removed",
            "v1.1.10-beta, versionCode 12; APK name ends with -new-ui"),
        new Entry("v1.1.9-beta",
            "Broadcast banner polish after the Option B fix: when the banner width shrinks while a long item is rolling, the roll offset is clamped immediately so the banner is no longer falsely discarded as stuck; non-rolling items no longer carry a stale roll distance in the debug log",
            "v1.1.9-beta, versionCode 11; APK name ends with -new-ui"),
        new Entry("v1.1.8-beta",
            "Broadcast banner root cause fixed (Option B): setSingleLine(true) made Android build a 1,048,576px-wide VERY_WIDE layout and centre the text at scrollX 523944/524004, far off-screen. The banner now lives in a fixed-size clipping FrameLayout, the text never enters horizontally-scrolling mode, and long items roll by bounded translationX inside the slot (foreground smooth, background 15fps); animation None shows static text, and the outline stays while rolling",
            "Weather log honesty: Open-Meteo WMO code 3 (Overcast) no longer logs as Raining",
            "v1.1.8-beta, versionCode 10; APK name ends with -new-ui"),
        new Entry("v1.1.7-beta",
            "Broadcast banner: native TextView marquee removed entirely -- it kept scrolling the banner text far off-screen (scrollX 523944) and overrode every reset, so the banner stayed invisible. Long banner items now roll with a manual bounded roll only (foreground smooth, background 15fps), clamped within the slot, and animation None shows static text",
            "v1.1.7-beta, versionCode 9; APK name ends with -new-ui"),
        new Entry("v1.1.6-beta",
            "Broadcast banner invisible root cause found: a stale native marquee kept scrolling the banner text far off-screen (scrollX reached 523944 in a 690px slot). Scroll is now reset on every item change and when animation is None, the manual roll wraps within range, and the tick self-heal resets any out-of-range scroll instead of discarding the view",
            "v1.1.6-beta, versionCode 8; APK name ends with -new-ui"),
        new Entry("v1.1.5-beta",
            "Broadcast banner still invisible after v1.1.4: when stuck transition residue is detected the old banner view is now discarded and a fresh view is created (also on master off/on), so no stuck layer/transform/colour state can keep it hidden; native marquee scroll is no longer mistaken for residue, and discard/add diagnostics are logged",
            "v1.1.5-beta, versionCode 7; APK name ends with -new-ui"),
        new Entry("v1.1.4-beta",
            "Broadcast banner no longer disappears after setting its transition animation to None: a running entrance animator is now cancelled before the banner view is reset, and the banner self-heal also restores rotation, scroll and visibility, so the banner stays visible while items keep rotating",
            "v1.1.4-beta, versionCode 6; APK name ends with -new-ui"),
        new Entry("v1.1.3-beta",
            "Landscape Position & style is usable again: in landscape the Overlay header compacts (no title row, slim preview, chips and Labels/Position share one row) and the tab bar hides while landscape adjust is fullscreen, so the Landscape switch, group selector, D-pad and X/Y controls are on the first screen instead of below the fold",
            "Auto switching no longer overrides the mode you are adjusting in landscape preview (editing Gaming no longer flips the overlay to Landscape); leaving adjust restores your previous mode and the tab bar",
            "v1.1.3-beta, versionCode 5; APK name ends with -new-ui"),
        new Entry("v1.1.2-beta",
            "Game apps picker: Settings > Game apps and Modes > Gaming > Choose game apps now list your installed apps with icons and search -- tap to select the games that trigger Gaming mode, no more typing package names. Selection saves instantly; packages you entered by hand that are not installed stay listed as Not installed so nothing is silently lost",
            "Landscape preview switch in Overlay > Position & style for Gaming and Landscape modes: turn it on to adjust label position in fullscreen landscape with the real overlay, off for portrait. Landscape defaults on (as before), Gaming defaults off, and each mode remembers its own setting",
            "v1.1.2-beta, versionCode 4; APK name ends with -new-ui"),
        new Entry("v1.1.1-beta",
            "FPS fix: Real-time FPS / Frametime / 1% low never showed because Android 16 moved the framestats columns the parser read; columns are now read by header name, and games are measured from SurfaceFlinger present timestamps (root/Shizuku). Frame-source diagnostics are in the precise report and debug log. Not yet proven on device -- please test in a game with Gaming mode active",
            "Network timing options in the Network label sheet: Show above (default 30 KB/s), Hidden wait (default 3s) and Measure over (default 1s), applying to all modes with instant effect; below the threshold the label still hides immediately with its hide animation",
            "Global commemorative days expanded: Siblings Day, Best Friends Day, International Coffee Day, World Animal Day, World Kindness Day, International Men's Day, International Volunteer Day, plus computed Grandparents Day and World Smile Day; Mother's/Father's Day verified. Holidays still show only on the day itself",
            "v1.1.1-beta, versionCode 3; APK name ends with -new-ui"),
        new Entry("v1.1.0-beta",
            "UI/UX redesign: tabs are now Home / Overlay / Modes / Settings (the old Labels tab is renamed Overlay; your saved tab position carries over)",
            "Overlay tab: clean label rows with search and On / All / Needs root-Shizuku filters, tap a row for the label sheet (group, colour, animation, visibility, refresh in one place), and Position & style for per-mode position, size, font, outline and shadow with a pinned live preview",
            "Home: battery hero with Now / Today / Health / Sessions sections and a Finish setup card that only shows while a required permission is missing; the location row stays on Home",
            "Modes: mode cards showing which mode is active and why, with delete confirm + Undo",
            "Settings: grouped sections (Access & permissions, Quick Settings tiles, Behaviour, Alerts, Battery & data, About); the dead QS-tile switch row is removed, and per-mode Broadcast show/hide now exports/imports with your settings (bc_mode)",
            "Sub-pages: the duplicate Add Broadcast QS tile row is removed from Broadcast Feed (it lives in Settings > Quick Settings tiles), and Back from Broadcast/Lyrics returns to where you opened it from (Home, Overlay or Settings)",
            "v1.1.0-beta, versionCode 2; APK name ends with -new-ui. Same engine, same 41 labels, same settings keys -- this is a UI redesign, behaviour unchanged"),
        new Entry("v1.0.0-beta",
            "First ModernOverlayInfo New UI build: a separate new app (package com.modern.overlayinfo.newui) that installs beside the original ModernOverlayInfo, with its own fresh settings and data -- the original app is untouched",
            "Versioning restarts from the beginning for the new app: v1.0.0-beta, versionCode 1; APK name ends with -new-ui",
            "Starting point is the original app's v1.10.25-stable engine and behaviour unchanged; the UI/UX redesign starts from this base (see UIUX_AGENT_PROMPT.md). Settings exported from the original app can still be imported by hand"),
    };

    static List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) out.add(e);
        return out;
    }
    static String latestVersion() {
        return ENTRIES.length == 0 ? "" : ENTRIES[0].version;
    }
    static boolean hasVersion(String version) {
        if (version == null) return false;
        String v = version.startsWith("v") ? version : "v" + version;
        for (Entry e : ENTRIES) if (e.version.equals(v)) return true;
        return false;
    }
    private Changelog() {}
}
