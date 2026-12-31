package com.modern.overlayinfo.newui;

import java.util.Locale;

/** Lyric-specific display animations (v1.7.8-beta), separate for
 *  syllable/word-timed lyrics and plain text/line lyrics. Pure and
 *  JVM-testable. These override the generic per-label animation for
 *  the lyrics label only. */
final class LyricAnimations {
    private LyricAnimations() {}

    static final String KARAOKE_REVEAL = "karaoke_reveal";
    static final String KARAOKE_FILL = "karaoke_fill";
    static final String WORD_HIGHLIGHT = "word_highlight";
    static final String POP = "pop";
    static final String BOUNCE = "bounce";
    static final String WAVE = "wave";
    static final String GLOW = "glow";
    static final String SHIMMER = "shimmer";
    static final String UNDERLINE = "underline_sweep";
    static final String PULSE = "pulse";
    static final String FADE = "fade";
    static final String BLUR_IN = "blur_in";
    static final String ELASTIC = "elastic";
    static final String SWING = "swing";
    static final String ROLL = "roll";
    static final String TYPEWRITER = "typewriter";
    static final String SLIDE_UP = "slide_up";
    static final String SLIDE_DOWN = "slide_down";
    static final String SLIDE_LEFT = "slide_left";
    static final String SLIDE_RIGHT = "slide_right";
    static final String FLIP = "flip";
    static final String ZOOM = "zoom";
    static final String NONE = "none";

    static final String[] SYLLABLE = {KARAOKE_REVEAL, KARAOKE_FILL,
            WORD_HIGHLIGHT, POP, BOUNCE, WAVE, GLOW, SHIMMER, UNDERLINE,
            PULSE, FADE, BLUR_IN, ELASTIC, SWING, ROLL, NONE};
    static final String[] SYLLABLE_LABELS = {"Karaoke reveal",
            "Karaoke fill", "Word highlight", "Pop", "Bounce", "Wave",
            "Glow", "Shimmer", "Underline sweep", "Pulse", "Fade",
            "Blur in", "Elastic", "Swing", "Roll", "None"};
    static final String[] TEXT = {TYPEWRITER, FADE, SLIDE_UP, SLIDE_DOWN,
            SLIDE_LEFT, SLIDE_RIGHT, POP, BOUNCE, WAVE, GLOW, SHIMMER,
            BLUR_IN, FLIP, ZOOM, ELASTIC, NONE};
    static final String[] TEXT_LABELS = {"Typewriter fast", "Fade",
            "Slide up", "Slide down", "Slide left", "Slide right", "Pop",
            "Bounce", "Wave", "Glow", "Shimmer", "Blur in", "Flip",
            "Zoom", "Elastic", "None"};

    static String normalize(String type, boolean syllable) {
        String[] known = syllable ? SYLLABLE : TEXT;
        String fallback = syllable ? KARAOKE_REVEAL : TYPEWRITER;
        if (type == null) return fallback;
        String t = type.trim().toLowerCase(Locale.US)
                .replace(' ', '_').replace('-', '_');
        if ("underline".equals(t)) t = UNDERLINE;
        if ("blur".equals(t)) t = BLUR_IN;
        if ("highlight".equals(t)) t = WORD_HIGHLIGHT;
        if ("reveal".equals(t)) t = KARAOKE_REVEAL;
        if ("fill".equals(t)) t = KARAOKE_FILL;
        for (String k : known) if (k.equals(t)) return k;
        return fallback;
    }
    static String label(String type, boolean syllable) {
        String t = normalize(type, syllable);
        String[] ids = syllable ? SYLLABLE : TEXT;
        String[] labels = syllable ? SYLLABLE_LABELS : TEXT_LABELS;
        for (int i = 0; i < ids.length; i++)
            if (ids[i].equals(t)) return labels[i];
        return labels[0];
    }
    /** Migration from the old on/off toggles: word highlight OFF meant
     *  no syllable effect, typewriter OFF meant no line effect. */
    static String syllableDefault(boolean wordHighlightOn) {
        return wordHighlightOn ? KARAOKE_REVEAL : NONE;
    }
    static String textDefault(boolean typewriterOn) {
        return typewriterOn ? TYPEWRITER : NONE;
    }
    // Own slow duration range, independent of TrafficAnimation
    // (whose 1500ms cap was far too fast for lyrics).
    static final int MIN_DURATION_MS = 200;
    static final int MAX_DURATION_MS = 5000;
    static int clampDurationMs(int ms) {
        return Math.max(MIN_DURATION_MS, Math.min(MAX_DURATION_MS, ms));
    }
    /** speed 0 (slowest) -> 5000ms, 100 (fastest) -> 200ms. */
    static int durationForSpeed(int speed) {
        int sp = Math.max(0, Math.min(100, speed));
        return MAX_DURATION_MS - 48 * sp;
    }
    static boolean animated(String type, boolean syllable) {
        return !NONE.equals(normalize(type, syllable));
    }
    /** Effects that need the fast repaint loop while a line is shown.
     *  Entrance-only effects still need it until they settle; the
     *  richKey bucket stops repaints once progress reaches 1. */
    static boolean needsFastTick(String syllableType, String textType) {
        return animated(syllableType, true) || animated(textType, false);
    }

    // ---- fixed lyric slot geometry (pure, tested) ----
    /** Slot width never depends on the current line: it is the user's
     *  max-width setting, clamped to the screen. */
    static int fixedSlotWidthPx(int maxWidthPx, int screenW) {
        int w = Math.max(1, maxWidthPx);
        if (screenW > 0) w = Math.min(w, screenW);
        return w;
    }
    /** Left edge of the fixed slot for its group anchor. Center anchor
     *  is the slot centre (0 = screen centre); Right anchor is the
     *  slot's right edge; Left anchor is its left edge. Clamped on
     *  screen. Independent of line length / animation / neighbours. */
    static int fixedSlotLeft(int group, int anchorX, int slotW,
                             int screenW) {
        int left;
        if (group == Store.Mode.GROUP_LEFT) left = anchorX;
        else if (group == Store.Mode.GROUP_RIGHT) left = anchorX - slotW;
        else left = (anchorX > 0 ? anchorX : screenW / 2) - slotW / 2;
        int maxLeft = Math.max(0, screenW - slotW);
        return Math.max(0, Math.min(maxLeft, left));
    }
    /** Entrance progress 0..1 for text-line effects: runs over the
     *  label animation duration from the line start, then settled.
     *  Pause freezes position (caller passes song position), seek
     *  past the entrance = settled, seek back replays. */
    static float entranceProgress(long lineAtMs, long posMs,
                                  int durationMs) {
        if (durationMs <= 0) return 1f;
        if (posMs <= lineAtMs) return 0f;
        float p = (float) (posMs - lineAtMs) / durationMs;
        return Math.max(0f, Math.min(1f, p));
    }
    /** Repaint bucket for a progress value (24 steps is smooth at
     *  overlay size without repainting every tick forever). */
    static int progressBucket(float p) {
        if (Float.isNaN(p)) return 0;
        return Math.round(Math.max(0f, Math.min(1f, p)) * 24f);
    }
}
