package com.modern.overlayinfo.newui;

import java.util.Calendar;
import java.util.Locale;

/** Time label format options (v1.7.9-beta). Pure/JVM-testable.
 *  Default keeps the existing 24h HH:mm display. */
final class TimeFormat {
    private TimeFormat() {}

    static final String H24 = "24h";
    static final String H24_SEC = "24h_sec";
    static final String H12_AMPM = "12h_ampm";
    static final String H12_AMPM_SEC = "12h_ampm_sec";
    static final String H12_LOWER = "12h_lower";
    static final String H12_LOWER_SEC = "12h_lower_sec";

    static final String[] IDS = {H24, H24_SEC, H12_AMPM, H12_AMPM_SEC,
            H12_LOWER, H12_LOWER_SEC};
    static final String[] LABELS = {"24 hour", "24 hour + seconds",
            "12 hour AM/PM", "12 hour AM/PM + seconds",
            "12 hour am/pm", "12 hour am/pm + seconds"};

    static String normalize(String id) {
        if (id != null) for (String v : IDS) if (v.equals(id)) return v;
        return H24;
    }
    static boolean is24Hour(String id) {
        return normalize(id).startsWith("24h");
    }
    /** Settings 24-hour ON/OFF toggle, synced with the Time label
     *  sheet: seconds and am/pm case subchoices are preserved. */
    static String with24Hour(String id, boolean on) {
        return with24Hour(id, on, normalize(id).startsWith("12h_lower"));
    }
    static String with24Hour(String id, boolean on,
                             boolean lowerPreferred) {
        String f = normalize(id);
        boolean sec = hasSeconds(f);
        if (on) return sec ? H24_SEC : H24;
        boolean lower = f.startsWith("12h_lower") || lowerPreferred;
        return lower ? (sec ? H12_LOWER_SEC : H12_LOWER)
                : (sec ? H12_AMPM_SEC : H12_AMPM);
    }
    static boolean isLowerCase(String id) {
        return normalize(id).startsWith("12h_lower");
    }
    static boolean hasSeconds(String id) {
        return normalize(id).endsWith("_sec");
    }
    static String format(int hour24, int minute, int second, String id) {
        String f = normalize(id);
        int h = ((hour24 % 24) + 24) % 24;
        int m = Math.max(0, Math.min(59, minute));
        int s = Math.max(0, Math.min(59, second));
        String sec = hasSeconds(f)
                ? String.format(Locale.US, ":%02d", s) : "";
        if (f.startsWith("24h"))
            return String.format(Locale.US, "%02d:%02d%s", h, m, sec);
        int h12 = h % 12;
        if (h12 == 0) h12 = 12; // midnight/noon both show 12
        String suffix = h < 12 ? "AM" : "PM";
        if (f.startsWith("12h_lower")) suffix = suffix.toLowerCase(Locale.US);
        return String.format(Locale.US, "%d:%02d%s %s", h12, m, sec, suffix);
    }
    static String formatNow(String id) {
        Calendar c = Calendar.getInstance();
        return format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE),
                c.get(Calendar.SECOND), id);
    }
    /** Example shown in the picker (current time in that format). */
    static String example(String id) { return formatNow(id); }
}
