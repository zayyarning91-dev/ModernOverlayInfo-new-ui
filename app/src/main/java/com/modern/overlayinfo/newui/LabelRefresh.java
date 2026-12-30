package com.modern.overlayinfo.newui;

/** Per-label refresh interval (owner v1.10.13): each label can
 *  recompute its value only every N ms instead of every mode tick.
 *  0 = mode interval (old behaviour). Slow-changing labels default
 *  to 60s so they stop ticking for nothing (date, storage, battery
 *  statistics); everything else defaults to the mode interval.
 *  Lyrics are excluded: the lyric fast loop owns their timing. */
final class LabelRefresh {
    private LabelRefresh() {}

    static final int[] OPTIONS_MS =
            {0, 1000, 2000, 5000, 10000, 30000, 60000, 300000};
    static final String[] OPTION_LABELS =
            {"Mode interval", "1 second", "2 seconds", "5 seconds",
             "10 seconds", "30 seconds", "1 minute", "5 minutes"};

    static int defaultFor(String id) {
        if (id == null) return 0;
        switch (id) {
            case "date": case "storage_free": case "health":
            case "actual_mah": case "wear": case "cycles":
                return 60000;
            case "design_mah":
                return 300000;
            default:
                return 0;
        }
    }
    /** Snap any stored/imported value to a real option. */
    static int sanitize(Integer ms, String id) {
        if (ms == null) return defaultFor(id);
        for (int o : OPTIONS_MS) if (o == ms) return o;
        // Nearest option at or above the value (never faster than
        // the user asked), capped at the slowest.
        for (int o : OPTIONS_MS) if (o > ms) return o;
        return OPTIONS_MS[OPTIONS_MS.length - 1];
    }
    static boolean configurable(String id) {
        return id != null && !"lyrics".equals(id)
                && Labels.BY_ID.containsKey(id);
    }
    /** Pure: is a cached value due for recompute? */
    static boolean due(int intervalMs, long lastAtMs, long nowMs) {
        if (intervalMs <= 0 || lastAtMs <= 0) return true;
        return nowMs - lastAtMs >= intervalMs;
    }
    static String labelFor(int ms) {
        for (int i = 0; i < OPTIONS_MS.length; i++)
            if (OPTIONS_MS[i] == ms) return OPTION_LABELS[i];
        return ms + " ms";
    }
}
