package com.modern.overlayinfo.newui;

/** Pure traffic-label animation choices/speed mapping (JVM-testable). */
final class TrafficAnimation {
    static final String BARREL = "barrel";
    static final String FADE = "fade";
    static final String SLIDE = "slide";
    static final String SCALE = "scale";
    static final String FLIP = "flip";
    static final String BOUNCE = "bounce";
    // v1.5.2-beta: 12 more effects (18 animated types total + None)
    static final String WAVE = "wave";
    static final String PULSE = "pulse";
    static final String WIGGLE = "wiggle";
    static final String SPIN = "spin";
    static final String SWING = "swing";
    static final String TYPEWRITER = "typewriter";
    static final String GLOW = "glow";
    static final String SHIMMER = "shimmer";
    static final String ELASTIC = "elastic";
    static final String ROLL_SIDE = "roll_side";
    static final String POP = "pop";
    static final String BLUR_IN = "blur_in";
    static final String NONE = "none";
    /** All 18 animated types (no None), in picker order. */
    static final String[] EFFECTS = {BARREL, FADE, SLIDE, SCALE, FLIP, BOUNCE,
            WAVE, PULSE, WIGGLE, SPIN, SWING, TYPEWRITER, GLOW, SHIMMER,
            ELASTIC, ROLL_SIDE, POP, BLUR_IN};
    static final String[] TYPES = {BARREL, FADE, SLIDE, SCALE, FLIP, BOUNCE,
            WAVE, PULSE, WIGGLE, SPIN, SWING, TYPEWRITER, GLOW, SHIMMER,
            ELASTIC, ROLL_SIDE, POP, BLUR_IN, NONE};
    static final String[] LABELS = {"↻ Barrel Roll", "◍ Fade", "→ Slide", "⛶ Scale",
            "⇄ Flip", "✦ Bounce", "∿ Wave", "◎ Pulse", "〰 Wiggle", "⟳ Spin",
            "◠ Swing", "⌨ Typewriter", "✧ Glow", "✨ Shimmer", "↔ Elastic",
            "⦿ Roll Side", "⬤ Pop", "◌ Blur In", "∅ None"};
    static final String[] SHORT_LABELS = {"Barrel", "Fade", "Slide", "Scale",
            "Flip", "Bounce", "Wave", "Pulse", "Wiggle", "Spin", "Swing",
            "Typewriter", "Glow", "Shimmer", "Elastic", "Roll Side", "Pop",
            "Blur In", "None"};
    static final int DEFAULT_SPEED = 50; // slider progress: Slow 0 .. Fast 100

    private TrafficAnimation() {}

    static String normalize(String type) {
        if (type == null) return BARREL;
        String t = type.trim().toLowerCase(java.util.Locale.US)
                .replace(' ', '_').replace('-', '_');
        if ("barrel_roll".equals(t) || "roll".equals(t)) return BARREL;
        if ("blur".equals(t)) return BLUR_IN;
        if ("rollside".equals(t) || "side_roll".equals(t)) return ROLL_SIDE;
        if ("type_writer".equals(t)) return TYPEWRITER;
        for (String known : TYPES) if (known.equals(t)) return known;
        return BARREL;
    }
    static boolean isAnimated(String type) { return !NONE.equals(normalize(type)); }
    static int clampSpeed(int speed) { return Math.max(0, Math.min(100, speed)); }

    /** Slider is speed, not duration: Slow(left)=1500ms, Normal=850ms,
     *  Fast(right)=200ms. Linear 13ms per progress point. */
    static int durationForSpeed(int speed) {
        return 1500 - 13 * clampSpeed(speed);
    }
    static int speedForDuration(int durationMs) {
        int d = Math.max(200, Math.min(1500, durationMs));
        return clampSpeed(Math.round((1500 - d) / 13f));
    }
    /** Reversing mid-animation keeps the same speed: duration is scaled by
     *  the remaining visibility fraction instead of restarting full-length. */
    static int durationForFraction(int speed, float fromFraction, float toFraction) {
        float distance = Math.abs(clampFraction(toFraction) - clampFraction(fromFraction));
        return Math.max(1, Math.round(durationForSpeed(speed) * distance));
    }
    static float clampFraction(float f) {
        if (Float.isNaN(f)) return 0f;
        return Math.max(0f, Math.min(1f, f));
    }
    /** Overlay opacity: applied ONCE, as window alpha only (v1.6.3
     *  dimmed-text fix). 100 -> exactly 1f full bright; view/text
     *  alpha stay 1 and label colours are forced opaque, so nothing
     *  multiplies. Preview applies the same value as view alpha. */
    static float opacityAlpha(int opacity) {
        return Math.max(0.05f, Math.min(1f, opacity / 100f));
    }
    /** VERY FIRST Bounce (v1.4.8, owner: restore exactly): EVERY
     *  trigger (show, value change, auto, random pick, sheet sample,
     *  overlay preview) runs the identical full animation: fraction
     *  0 -> 1 driven by Android BounceInterpolator, scale 0.55 -> 1.0,
     *  alpha 0.35 -> 1.0, centre pivot, no hop/translation, full
     *  duration from the speed setting. Hide is the accelerate reverse
     *  1 -> 0. No adapted scale-only/alpha-1 variant exists any more. */
    static final float BOUNCE_START_SCALE = 0.55f;
    static final float BOUNCE_START_ALPHA = 0.35f;
    static float alphaFor(String type, float fraction) {
        float f = clampFraction(fraction);
        String t = normalize(type);
        if (FADE.equals(t) || BLUR_IN.equals(t) || TYPEWRITER.equals(t)) return f;
        return BOUNCE_START_ALPHA + (1f - BOUNCE_START_ALPHA) * f;
    }
    static float rotationXFor(String type, float fraction) {
        return BARREL.equals(normalize(type))
                ? -360f * (1f - clampFraction(fraction)) : 0f;
    }
    static float rotationYFor(String type, float fraction) {
        return FLIP.equals(normalize(type))
                ? -360f * (1f - clampFraction(fraction)) : 0f;
    }
    /** OLD Bounce curve (pre-v1.5.2 feel): the exact Android
     *  BounceInterpolator easing, pure so JVM tests can pin it.
     *  0 -> 1 with the classic bounce settle at the end. */
    static float bounceCurve(float p) {
        float t = clampFraction(p) * 1.1226f;
        if (t < 0.3535f) return bounceSeg(t);
        if (t < 0.7408f) return bounceSeg(t - 0.54719f) + 0.7f;
        if (t < 0.9644f) return bounceSeg(t - 0.8526f) + 0.9f;
        return bounceSeg(t - 1.0435f) + 0.95f;
    }
    private static float bounceSeg(float t) { return t * t * 8f; }
    /** First-Bounce scale for an already-interpolated fraction f
     *  (BounceInterpolator supplies the curve in every caller). */
    static float bounceScale(float f) {
        return BOUNCE_START_SCALE
                + (1f - BOUNCE_START_SCALE) * clampFraction(f);
    }
    /** First-Bounce alpha for the same fraction: 0.35 -> 1.0. This is
     *  view alpha during the animation only; it multiplies the window
     *  opacity alpha and is reset to 1 at the end, so 100% opacity is
     *  still exactly full bright when settled. */
    static float bounceAlpha(float f) {
        return BOUNCE_START_ALPHA
                + (1f - BOUNCE_START_ALPHA) * clampFraction(f);
    }
    /** Full Bounce duration for every trigger: never shortened. */
    static int bounceDurationMs(int speed) { return durationForSpeed(speed); }
    /** Bounce keeps its full slot while showing/hiding: shrinking the
     *  window by the fraction as well double-shrank the label and
     *  clipped it inside its own window, hiding the bounce. Other
     *  types keep the animated-slot behaviour. */
    static float layoutFraction(String type, float fraction) {
        return BOUNCE.equals(normalize(type)) ? 1f : clampFraction(fraction);
    }
    static float scaleFor(String type, float fraction) {
        String t = normalize(type);
        float f = clampFraction(fraction);
        if (SCALE.equals(t)) return 0.2f + 0.8f * f;
        if (BOUNCE.equals(t)) return BOUNCE_START_SCALE
                + (1f - BOUNCE_START_SCALE) * f;
        if (POP.equals(t)) return 0.3f + 0.85f * f - 0.15f * f * f; // overshoot settle
        return 1f;
    }
}
