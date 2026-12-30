package com.modern.overlayinfo.newui;

/** Pure anti-flashing logic (v1.6.2-beta), JVM-testable.
 *  Owner debug log: power Bounce restarted every 1-4s on 5.2-5.7W
 *  jitter; time_full width 62->100 moved neighbours 38px; no window
 *  add/remove. Fixes: value-animation cooldown, slot-width shrink
 *  hysteresis, power-label jitter smoothing. */
final class FlashFix {
    private FlashFix() {}

    static final long VALUE_ANIM_COOLDOWN_MS = 10_000L;
    static final long SLOT_SHRINK_STABLE_MS = 10_000L;

    /** Value-change animation may start only if the previous one for
     *  this label started at least 10s ago. Show/hide, auto-duration
     *  and explicit Preview never consult this. */
    static boolean valueAnimAllowed(long lastStartMs, long nowMs) {
        return lastStartMs <= 0 || nowMs - lastStartMs >= VALUE_ANIM_COOLDOWN_MS;
    }
    static long valueAnimCooldownLeftMs(long lastStartMs, long nowMs) {
        if (lastStartMs <= 0) return 0;
        return Math.max(0, VALUE_ANIM_COOLDOWN_MS - (nowMs - lastStartMs));
    }

    /** Tick watchdog (v1.9.5): a tick is overdue only after more
     *  than 2x its interval (+500ms slack for handler jitter), so a
     *  lost/never-posted tick chain is recovered without ever
     *  duplicating a healthy one. lastTick<=0 = not started yet. */
    static boolean tickOverdue(long lastTickMs, long nowMs,
                               long intervalMs) {
        if (lastTickMs <= 0 || intervalMs <= 0) return false;
        return nowMs - lastTickMs > intervalMs * 2 + 500;
    }
    /** Text must be (re)applied whenever the desired text differs
     *  from what the view actually shows, even if bookkeeping
     *  (lastText) already equals it: bookkeeping/view desync was
     *  the v1.9.4 stuck-label bug. Animation cooldown never gates
     *  this; it gates only startValueAnimation. */
    static boolean textNeedsApply(String desired, String shown) {
        return desired != null && !desired.equals(shown);
    }

    /** Slot-width hysteresis state for one label window.
     *  Grows immediately (text never clipped); shrinks only after the
     *  natural width has stayed narrower for 10s, then to the widest
     *  narrower width seen in that period (so a width seen recently
     *  cannot immediately regrow it). Mode/style change calls reset()
     *  for an exact slot. Spacing-0 stays compact long-term: after the
     *  stable period the slot is the exact natural width again. */
    static final class Slot {
        int slotW = 0;
        int naturalW = 0;
        private long narrowSinceMs = 0;
        private int narrowMaxW = 0;

        void reset(int natural) {
            naturalW = Math.max(0, natural);
            slotW = naturalW;
            narrowSinceMs = 0; narrowMaxW = 0;
        }
        /** Feed current natural width; returns slot width to lay out. */
        int update(int natural, long nowMs) {
            naturalW = Math.max(0, natural);
            if (slotW == 0 || naturalW >= slotW) {
                slotW = naturalW;
                narrowSinceMs = 0; narrowMaxW = 0;
                return slotW;
            }
            // Narrower than slot: start/continue the stable period.
            if (narrowSinceMs == 0) {
                narrowSinceMs = nowMs; narrowMaxW = naturalW;
            } else {
                narrowMaxW = Math.max(narrowMaxW, naturalW);
            }
            if (nowMs - narrowSinceMs >= SLOT_SHRINK_STABLE_MS) {
                slotW = Math.max(naturalW, narrowMaxW);
                narrowSinceMs = 0; narrowMaxW = 0;
            }
            return slotW;
        }
        boolean shrinkPending() { return narrowSinceMs != 0; }
    }

    /** Power-label smoothing: hold the displayed tenth-watt through
     *  +-0.1W flip-flop (5.6/5.7/5.6...). Display updates immediately
     *  on a >=0.2W change or a sign/plugged/charging state change, or
     *  after the same new tenth is sustained for 3 samples. Overlay
     *  label only; Home raw watts are untouched. */
    static final class PowerSmoother {
        private double displayed = Double.NaN;
        private int pendingTenth = Integer.MIN_VALUE;
        private int pendingCount = 0;
        private int lastState = Integer.MIN_VALUE;
        private long lastSampleMs = Long.MIN_VALUE;
        private double lastRaw = Double.NaN;

        double sample(double rawW, boolean plugged, boolean charging,
                      long nowMs) {
            if (Double.isNaN(rawW) || Double.isInfinite(rawW)) {
                displayed = Double.NaN; pendingCount = 0;
                pendingTenth = Integer.MIN_VALUE;
                return displayed;
            }
            int state = (plugged ? 2 : 0) + (charging ? 1 : 0)
                    + (rawW < -0.05 ? 10 : rawW > 0.05 ? 20 : 0);
            // Same reading re-queried within one tick (preview/row/
            // overlay) is one sample, not sustained evidence.
            if (nowMs - lastSampleMs < 400 && rawW == lastRaw
                    && state == lastState && !Double.isNaN(displayed))
                return displayed;
            // Stale smoothing expiry (v1.9.5): after a long gap
            // (screen off / tick stall) the held tenth is history,
            // not jitter evidence: accept the live reading at once.
            boolean stale = lastSampleMs != Long.MIN_VALUE
                    && nowMs - lastSampleMs > 10_000;
            lastSampleMs = nowMs; lastRaw = rawW;
            if (stale && !Double.isNaN(displayed)) {
                lastState = state;
                return accept(rawW);
            }
            if (Double.isNaN(displayed) || state != lastState) {
                lastState = state;
                return accept(rawW);
            }
            lastState = state;
            if (Math.abs(rawW - displayed) >= 0.2 - 1e-9)
                return accept(rawW);
            int tenth = (int) Math.round(rawW * 10);
            int shownTenth = (int) Math.round(displayed * 10);
            if (tenth == shownTenth) {
                pendingCount = 0; pendingTenth = Integer.MIN_VALUE;
                return displayed;
            }
            if (tenth == pendingTenth) pendingCount++;
            else { pendingTenth = tenth; pendingCount = 1; }
            if (pendingCount >= 3) return accept(rawW);
            return displayed;
        }
        private double accept(double rawW) {
            displayed = rawW;
            pendingCount = 0; pendingTenth = Integer.MIN_VALUE;
            return displayed;
        }
        void reset() {
            displayed = Double.NaN; pendingCount = 0;
            pendingTenth = Integer.MIN_VALUE;
            lastState = Integer.MIN_VALUE;
            lastSampleMs = Long.MIN_VALUE; lastRaw = Double.NaN;
        }
    }
}
