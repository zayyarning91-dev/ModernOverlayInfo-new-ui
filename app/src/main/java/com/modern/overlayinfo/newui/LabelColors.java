package com.modern.overlayinfo.newui;

import android.content.Context;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import java.util.List;
import java.util.Locale;

/** Per-label overlay colours, GLOBAL per label id across all modes
 *  (same label = same colour in Normal/Landscape/Charging/Gaming/custom).
 *  Modes: default (white) / dynamic (Android system dynamic colours,
 *  API 31+) / custom (user-chosen palette, RGB sliders or hex). */
final class LabelColors {
    static final String DEFAULT = "default";
    static final String DYNAMIC = "dynamic";
    static final String CUSTOM = "custom";
    static final int DEFAULT_COLOR = 0xFFFFFFFF;

    static final int[] PALETTE = { 0xFFFFFFFF, 0xFF6EE7C8, 0xFF00E5FF, 0xFF82B1FF, 0xFFB7A6FF, 0xFFFF80AB, 0xFFFF8A80, 0xFFFFA07A, 0xFFFFD54F, 0xFFFFF176, 0xFFCCFF90, 0xFF69F0AE, 0xFFFF6E40, 0xFFEA80FC, 0xFF8C9EFF, 0xFFB2DFDB, 0xFFFFCCBC, 0xFFC8C8C8 };

    static String normalizeMode(String m) {
        if (DYNAMIC.equals(m) || CUSTOM.equals(m)) return m;
        return DEFAULT;
    }
    static int clampChannel(int v) { return Math.max(0, Math.min(255, v)); }
    // Manual ARGB packing (not android.graphics.Color) so pure logic
    // stays JVM-testable against the stub android.jar.
    static int rgb(int r, int g, int b) {
        return 0xFF000000 | (clampChannel(r) << 16)
                | (clampChannel(g) << 8) | clampChannel(b);
    }
    static int red(int c) { return (c >> 16) & 0xFF; }
    static int green(int c) { return (c >> 8) & 0xFF; }
    static int blue(int c) { return c & 0xFF; }
    /** Parse #RRGGBB / RRGGBB / #RGB; null when invalid. */
    static Integer parseHex(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.startsWith("#")) t = t.substring(1);
        try {
            if (t.length() == 3) {
                int r = Integer.parseInt(t.substring(0,1), 16);
                int g = Integer.parseInt(t.substring(1,2), 16);
                int b = Integer.parseInt(t.substring(2,3), 16);
                return rgb(r * 17, g * 17, b * 17);
            }
            if (t.length() != 6) return null;
            return rgb(Integer.parseInt(t.substring(0,2), 16),
                    Integer.parseInt(t.substring(2,4), 16),
                    Integer.parseInt(t.substring(4,6), 16));
        } catch (Exception e) { return null; }
    }
    static String formatHex(int color) {
        return String.format(Locale.US, "#%02X%02X%02X",
                red(color), green(color), blue(color));
    }
    /** Stable dynamic-palette slot per label so dynamic labels differ. */
    static int dynamicIndex(String id) {
        int idx = 0;
        for (int i = 0; i < Labels.ALL.size(); i++)
            if (Labels.ALL.get(i).id.equals(id)) { idx = i; break; }
        return idx;
    }
    private static final int[] DYNAMIC_RES = {
        android.R.color.system_accent1_200,
        android.R.color.system_accent2_200,
        android.R.color.system_accent3_200,
        android.R.color.system_accent1_100,
        android.R.color.system_accent2_100,
        android.R.color.system_accent3_100,
        android.R.color.system_neutral1_100,
        android.R.color.system_neutral2_100
    };
    static int resolve(Context ctx, Store store, String id) {
        String mode = store.labelColorMode(id);
        // Force opaque: overlay opacity is window alpha ONLY (v1.6.3
        // dimmed fix) — a stored/dynamic colour alpha must not
        // multiply with it.
        if (CUSTOM.equals(mode))
            return store.labelCustomColor(id) | 0xFF000000;
        if (DYNAMIC.equals(mode)) {
            if (Build.VERSION.SDK_INT >= 31 && ctx != null) {
                try {
                    return ctx.getColor(DYNAMIC_RES[dynamicIndex(id)
                            % DYNAMIC_RES.length]) | 0xFF000000;
                } catch (Exception ignored) {}
            }
            return Theme.ACCENT; // pre-31 fallback (device is Android 16)
        }
        return DEFAULT_COLOR;
    }
    static String signature(Context ctx, Store store, List<Metrics.Seg> segs) {
        StringBuilder sb = new StringBuilder();
        for (Metrics.Seg s : segs)
            sb.append(s.id).append('=').append(resolve(ctx, store, s.id)).append(';');
        return sb.toString();
    }
    /** Spanned overlay/preview line: each label in its colour, separators
     *  default. Caller prefixes the LRM mark; right edge stays fixed. */
    static SpannableStringBuilder spanned(Context ctx, Store store,
            List<Metrics.Seg> segs, String separator) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < segs.size(); i++) {
            if (i > 0) sb.append(separator);
            int start = sb.length();
            sb.append(segs.get(i).text);
            sb.setSpan(new ForegroundColorSpan(resolve(ctx, store, segs.get(i).id)),
                    start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }
}
