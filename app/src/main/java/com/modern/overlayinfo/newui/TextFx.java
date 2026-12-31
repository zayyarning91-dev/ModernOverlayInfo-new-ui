package com.modern.overlayinfo.newui;

/** Pure outline/shadow strength math (JVM-testable, no Android types). */
final class TextFx {
    private TextFx() {}
    static int clampStrength(int s) { return Math.max(0, Math.min(100, s)); }
    /** 0..100 strength -> paint alpha. Even low strength stays visible. */
    static int alphaFor(int strength) {
        int s = clampStrength(strength);
        return s == 0 ? 0 : Math.round(90 + 165f * s / 100f);
    }
    /** Outline stroke width in px, scaled with text size so small overlay
     *  text gets a crisp edge and large text does not turn into a blob. */
    static float outlineStrokePx(float textSizePx, int strength) {
        int s = clampStrength(strength);
        if (s == 0 || textSizePx <= 0) return 0f;
        return Math.max(1f, textSizePx * (0.04f + 0.14f * s / 100f));
    }
    static float shadowRadiusPx(float textSizePx, int strength) {
        int s = clampStrength(strength);
        if (s == 0 || textSizePx <= 0) return 0f;
        return Math.max(1f, textSizePx * (0.05f + 0.20f * s / 100f));
    }
    /** Vertical offset TextView applies for gravity inside a taller
     *  view (fixed lyric slot). mode: 0 top, 1 centre, 2 bottom.
     *  Outline/per-char passes MUST add this or they draw above the
     *  fill (v1.7.9 double-text bug). */
    static int verticalOffset(int boxHeight, int textHeight, int mode) {
        if (textHeight >= boxHeight) return 0;
        if (mode == 2) return boxHeight - textHeight;
        if (mode == 1) return (boxHeight - textHeight) / 2;
        return 0;
    }
    /** Effective size of a span run: AbsoluteSizeSpan (px, >0)
     *  wins, else base x product of RelativeSizeSpans. Outline and
     *  shadow MUST use this per run or the smaller translation
     *  line gets a full-size black copy/blob (v1.8.0). */
    static float effectiveSizePx(float basePx, float relativeProduct,
                                 float absolutePx) {
        if (absolutePx > 0) return absolutePx;
        float r = relativeProduct > 0 ? relativeProduct : 1f;
        return basePx > 0 ? basePx * r : 0f;
    }
    /** Lyric backdrop amount percent (0..100) -> paint alpha. */
    static int backdropAlpha(int pct) {
        int p = Math.max(0, Math.min(100, pct));
        return Math.round(255f * p / 100f);
    }
    /** Lyric shadow amount percent, clamped 0..100. */
    static int shadowAmount(int pct) {
        return Math.max(0, Math.min(100, pct));
    }
    /** Gap between lyric and translation rows, clamped 0..20dp. */
    static int lyricRowGapDp(int dp) {
        return Math.max(0, Math.min(20, dp));
    }
    static float shadowDyPx(float textSizePx, int strength) {
        int s = clampStrength(strength);
        if (s == 0 || textSizePx <= 0) return 0f;
        return Math.max(0.5f, textSizePx * 0.06f * s / 100f);
    }
}
