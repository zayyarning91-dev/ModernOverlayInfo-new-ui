package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.List;

/** Version changes log shown in Settings > App version > What's new!
 *  EVERY future version MUST add its entry at the TOP of ENTRIES
 *  (newest first). This is the single obvious place for changelog data. */
final class Changelog {
    /** Single version constant (manual build has no BuildConfig):
     *  build.sh VERSION_NAME must match this; the HTTP User-Agent
     *  and Settings version derive from the same release. build.sh VERSION_CODE 1 (versioning restarts for this separate new app). */
    static final String CURRENT_VERSION = "1.0.0-beta";
    static final class Entry {
        final String version;
        final String[] changes;
        Entry(String version, String... changes) {
            this.version = version; this.changes = changes;
        }
    }

    static final Entry[] ENTRIES = {
        new Entry("v" + CURRENT_VERSION,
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
