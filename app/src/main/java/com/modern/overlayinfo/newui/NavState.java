package com.modern.overlayinfo.newui;

/** Navigation restore (pure, tested): current tab + pushed subpage
 *  + scroll, persisted so leaving/returning to the app, Back, or
 *  process/activity recreation returns to the same section (e.g.
 *  Lyrics Providers) instead of forcing the user to reopen it. */
final class NavState {
    static final String[] TABS = {"home", "overlay", "modes", "settings"};
    static final String[] SUBPAGES = {"debug", "whatsnew", "charger",
            "lyrics", "broadcast"};

    static String sanitizeTab(String tab) {
        // The Labels tab was renamed Overlay; saved nav migrates.
        if ("labels".equals(tab)) return "overlay";
        if (tab != null) for (String t : TABS) if (t.equals(tab)) return t;
        return "home";
    }
    static String sanitizeSubPage(String sub) {
        if (sub != null) for (String s : SUBPAGES)
            if (s.equals(sub)) return s;
        return null;
    }
    /** Parent tab a subpage's Back returns to. */
    static String parentTab(String subPage) {
        return "charger".equals(subPage) ? "home" : "settings";
    }
    /** Scroll map key for a tab or subpage. */
    static String scrollKey(String tab, String subPage) {
        return subPage != null ? "sub:" + subPage
                : "tab:" + sanitizeTab(tab);
    }
    /** Encode tab|subpage|scroll (subpage empty = none). */
    static String encode(String tab, String subPage, int scrollY) {
        String sub = sanitizeSubPage(subPage);
        return sanitizeTab(tab) + "|" + (sub == null ? "" : sub)
                + "|" + Math.max(0, scrollY);
    }
    /** Decode to {tab, subPageOrEmpty, scrollY}; bad data = home. */
    static String[] decode(String raw) {
        if (raw == null) return new String[]{"home", "", "0"};
        String[] f = raw.split("\\|", -1);
        String tab = sanitizeTab(f.length > 0 ? f[0] : null);
        String sub = sanitizeSubPage(f.length > 1 ? f[1] : null);
        int scroll = 0;
        if (f.length > 2) {
            try { scroll = Math.max(0, Integer.parseInt(f[2].trim())); }
            catch (Exception ignored) {}
        }
        // A subpage implies its parent tab underneath.
        if (sub != null) tab = parentTab(sub);
        return new String[]{tab, sub == null ? "" : sub,
                String.valueOf(scroll)};
    }
    private NavState() {}
}
