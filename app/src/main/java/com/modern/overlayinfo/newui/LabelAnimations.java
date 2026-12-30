package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.List;

/** Per-label animation config + fixed-slot coordinator math (JVM-testable).
 *  v1.5.0-beta: every label is its own overlay window/group in a fixed
 *  slot; only the changed label's window updates/animates, the others stay
 *  pixel-still, and the coordinator keeps the right edge fixed. */
final class LabelAnimations {
    static final String TRIGGER_VALUE = "value"; // animate on value change
    static final String TRIGGER_AUTO = "auto";   // animate every autoSec
    static final int DEFAULT_AUTO_SEC = 10;
    static final int MIN_AUTO_SEC = 2, MAX_AUTO_SEC = 300;

    static final class Config {
        boolean on; String type; int speed;
        String trigger = TRIGGER_VALUE;
        int autoSec = DEFAULT_AUTO_SEC;
        boolean random = false;
        java.util.List<String> pool = new ArrayList<>();
        Config(boolean on, String type, int speed) {
            this.on = on;
            this.type = TrafficAnimation.normalize(type);
            this.speed = TrafficAnimation.clampSpeed(speed);
            this.pool = defaultPool();
        }
        boolean active() {
            if (!on) return false;
            return random ? !pool.isEmpty()
                    : TrafficAnimation.isAnimated(type);
        }
        boolean autoTrigger() { return TRIGGER_AUTO.equals(trigger); }
        int durationMs() { return TrafficAnimation.durationForSpeed(speed); }
        /** Type for one animation event: set type, or a random pool pick.
         *  roll is a 0..1 random value (injectable for tests). */
        String pickType(double roll) {
            if (!random || pool.isEmpty()) return type;
            return pool.get(poolIndex(pool.size(), roll));
        }
        String pickType() { return pickType(Math.random()); }
        Config copy() {
            Config c = new Config(on, type, speed);
            c.trigger = trigger; c.autoSec = autoSec;
            c.random = random; c.pool = new ArrayList<>(pool);
            return c;
        }
        /** Identity of everything that affects auto scheduling. */
        String scheduleSig() {
            return on + "|" + trigger + "|" + autoSec + "|" + random
                    + "|" + type + "|" + pool + "|" + speed;
        }
    }

    static java.util.List<String> defaultPool() {
        return new ArrayList<>(java.util.Arrays.asList(TrafficAnimation.EFFECTS));
    }
    static int poolIndex(int size, double roll) {
        if (size <= 0) return 0;
        double r = Double.isNaN(roll) ? 0 : Math.max(0, Math.min(0.999999, roll));
        return Math.min(size - 1, (int) (r * size));
    }
    static String normalizeTrigger(String t) {
        return TRIGGER_AUTO.equals(t == null ? "" : t.trim().toLowerCase(
                java.util.Locale.US)) ? TRIGGER_AUTO : TRIGGER_VALUE;
    }
    static int clampAutoSec(int sec) {
        return Math.max(MIN_AUTO_SEC, Math.min(MAX_AUTO_SEC, sec));
    }
    /** Keep only known animated types, deduped, picker order. Empty or
     *  invalid input falls back so Random always has something to pick. */
    static java.util.List<String> sanitizePool(java.util.List<String> in,
                                               java.util.List<String> fallback) {
        java.util.List<String> out = new ArrayList<>();
        if (in != null) for (String t : TrafficAnimation.EFFECTS)
            for (String raw : in)
                if (raw != null && t.equals(raw.trim().toLowerCase(
                        java.util.Locale.US).replace(' ', '_').replace('-', '_'))
                        && !out.contains(t))
                    out.add(t);
        if (!out.isEmpty()) return out;
        if (fallback != null && !fallback.isEmpty())
            return sanitizePool(fallback, null);
        return defaultPool();
    }
    /** Deterministic per-label stagger so auto animations do not all
     *  fire on the same frame (0..1999 ms). */
    static int staggerMs(String id) {
        if (id == null) return 0;
        return Math.floorMod(id.hashCode(), 2000);
    }
    /** Next auto delay: first run after the stagger, then every interval.
     *  Never below 250 ms so a config edit cannot busy-loop. */
    static long autoDelayMs(boolean first, String id, int autoSec) {
        if (first) return 250L + staggerMs(id);
        return Math.max(250L, clampAutoSec(autoSec) * 1000L);
    }

    private LabelAnimations() {}

    /** Defaults: Network inherits the settled Settings traffic animation;
     *  every other label defaults OFF (option available in its row) so
     *  value changes never flash until the user opts that label in. */
    static Config defaultFor(String id, boolean trafficOn,
                             String trafficType, int trafficSpeed) {
        if ("network".equals(id))
            return new Config(trafficOn, trafficType, trafficSpeed);
        return new Config(false, TrafficAnimation.BARREL,
                TrafficAnimation.DEFAULT_SPEED);
    }
    static Config sanitize(Boolean on, String type, Integer speed, Config fallback) {
        return sanitize(on, type, speed, null, null, null, null, fallback);
    }
    /** Full sanitize. Null fields keep the fallback, so pre-v1.5.2 saved
     *  configs (on/type/speed only) migrate to Value-change + Set. */
    static Config sanitize(Boolean on, String type, Integer speed,
                           String trigger, Integer autoSec, Boolean random,
                           java.util.List<String> pool, Config fallback) {
        Config f = fallback != null ? fallback
                : new Config(false, TrafficAnimation.BARREL,
                        TrafficAnimation.DEFAULT_SPEED);
        Config c = new Config(on != null ? on : f.on,
                type != null ? type : f.type,
                speed != null ? speed : f.speed);
        c.trigger = trigger != null ? normalizeTrigger(trigger) : f.trigger;
        c.autoSec = clampAutoSec(autoSec != null ? autoSec : f.autoSec);
        c.random = random != null ? random : f.random;
        c.pool = sanitizePool(pool != null ? pool : f.pool, f.pool);
        return c;
    }

    /** Exact slot (v1.5.1-beta): slot shrinks to the current text width.
     *  The old never-shrink slot + separator/padding made spacing 0 look
     *  far too wide. Neighbours are separate windows: they are repositioned
     *  only, never redrawn, so there is no flash. */
    static int slotWidth(int prevSlot, int natural) {
        return Math.max(0, natural);
    }
    /** Exact inter-label gap: one measured space + spacing extra px.
     *  spacing 0 therefore means a compact one-space gap. */
    static int exactGap(int spaceWidthPx, int spacing) {
        return Math.max(0, spaceWidthPx) + Math.max(0, spacing);
    }
    /** X positions for one group. Left group: left edge fixed at edge,
     *  grows right. Right group: right edge fixed at edge, grows left.
     *  Leading gap of each label after the first scales with that label's
     *  show/hide fraction, so entering/leaving never jumps the gap. */
    static List<Integer> groupPositions(List<Integer> slots,
            List<Float> fractions, int gap, int edge, boolean rightAnchored) {
        List<Integer> out = new ArrayList<>();
        if (slots == null) return out;
        int n = slots.size();
        int[] span = new int[n]; int[] lead = new int[n]; int total = 0;
        for (int i = 0; i < n; i++) {
            float f = fractions != null && i < fractions.size()
                    && fractions.get(i) != null ? fractions.get(i) : 1f;
            int w = animatedWidth(slots.get(i) == null ? 0 : slots.get(i), f);
            lead[i] = i == 0 ? 0 : Math.round(Math.max(0, gap)
                    * TrafficAnimation.clampFraction(f));
            span[i] = lead[i] + w;
            total += span[i];
        }
        int x = rightAnchored ? edge - total : edge;
        for (int i = 0; i < n; i++) { out.add(x + lead[i]); x += span[i]; }
        return out;
    }
    /** Array form (Phase 5): layoutWindows runs per animation
     *  frame, so it passes preallocated scratch arrays instead of
     *  allocating Lists + boxed Integers/Floats every frame.
     *  Writes x positions into out[0..n), returns group total. */
    static int groupPositions(int[] slots, float[] fractions, int n,
            int gap, int edge, boolean rightAnchored, int[] out) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            float f = fractions != null ? fractions[i] : 1f;
            int lead = i == 0 ? 0 : Math.round(Math.max(0, gap)
                    * TrafficAnimation.clampFraction(f));
            out[i] = lead; // temporarily the lead gap
            total += lead + animatedWidth(slots[i], f);
        }
        int x = rightAnchored ? edge - total : edge;
        for (int i = 0; i < n; i++) {
            float f = fractions != null ? fractions[i] : 1f;
            int lead = out[i];
            out[i] = x + lead;
            x += lead + animatedWidth(slots[i], f);
        }
        return total;
    }
    static int groupTotal(int[] slots, float[] fractions, int n,
            int gap, int[] scratchOut) {
        if (n <= 0) return 0;
        return groupPositions(slots, fractions, n, gap, 0, false,
                scratchOut);
    }
    static int groupTotal(List<Integer> slots, List<Float> fractions, int gap) {
        if (slots == null || slots.isEmpty()) return 0;
        List<Integer> pos = groupPositions(slots, fractions, gap, 0, false);
        int last = slots.size() - 1;
        float f = fractions != null && last < fractions.size()
                && fractions.get(last) != null ? fractions.get(last) : 1f;
        return pos.get(last) + animatedWidth(
                slots.get(last) == null ? 0 : slots.get(last), f);
    }
    static int totalWidth(List<Integer> widths) {
        int t = 0;
        if (widths != null) for (Integer w : widths) if (w != null) t += Math.max(0, w);
        return t;
    }
    /** Left x for each slot, left-to-right order, right edge fixed.
     *  Labels right of a changing slot keep the exact same x. */
    static List<Integer> lefts(List<Integer> widths, int rightEdge) {
        List<Integer> out = new ArrayList<>();
        if (widths == null) return out;
        int x = rightEdge - totalWidth(widths);
        for (Integer w : widths) {
            out.add(x);
            x += w == null ? 0 : Math.max(0, w);
        }
        return out;
    }
    /** Animated slot width for show/hide fraction 0..1. */
    static int animatedWidth(int slot, float fraction) {
        return Math.max(0, Math.round(Math.max(0, slot)
                * TrafficAnimation.clampFraction(fraction)));
    }
}
