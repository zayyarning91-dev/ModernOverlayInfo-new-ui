package com.modern.overlayinfo.newui;

/** Background CPU policy (owner v1.10.15, approved plan):
 *  while the app UI is NOT foreground (overlay over other
 *  apps), tick at most every 10s, label/broadcast/offline
 *  animations OFF, broadcast rotation slower, and the
 *  auxiliary wakeup loops (auto-mode check, tick watchdog)
 *  relaxed too. Target: backgroundCpuAvg under 1%.
 *  Foreground behaviour is unchanged. Gaming mode keeps its
 *  own fast interval (FPS/frametime labels are the point of
 *  that mode and it only runs while a game is foreground);
 *  lyrics timing also keeps its fast loop while a lyric is
 *  actually showing. Pure functions, JVM-tested. */
final class BackgroundCpu {
    private BackgroundCpu() {}

    static final int BG_TICK_MS = 10000;
    static final long BG_AUTO_CHECK_MS = 2000;
    static final long BG_WATCHDOG_MS = 5000;
    static final long FG_AUTO_CHECK_MS = 500;
    static final long FG_WATCHDOG_MS = 1000;

    /** Effective overlay tick interval. */
    static int tickIntervalMs(int modeIntervalMs, boolean foreground,
            boolean gaming) {
        int mode = Math.max(500, modeIntervalMs);
        if (foreground || gaming) return mode;
        return Math.max(BG_TICK_MS, mode);
    }
    /** Label/broadcast/offline animations run only while the
     *  app UI is foreground, or for an explicit user Preview
     *  (tapped in Settings, so foreground by construction). */
    static boolean animationsAllowed(boolean foreground,
            boolean preview) {
        return foreground || preview;
    }
    /** Broadcast transition animation (owner v1.10.25): runs
     *  in background too, whenever the screen is on and the
     *  user picked a non-None effect -- rotation is slow
     *  (15s+ in background) so one entrance per item is cheap.
     *  Label auto/value animations stay foreground-only. Pure. */
    static boolean broadcastAnimationAllowed(boolean screenOn,
            String animationSetting) {
        return screenOn && animationSetting != null
                && !"None".equals(animationSetting);
    }
    /** Broadcast rolling is MANUAL bounded scroll in both
     *  states (native TextView marquee removed: v1.1.6 log
     *  showed it re-applying scrollX=523944 after every
     *  deselect/scrollTo(0) heal). Foreground steps 33ms,
     *  background ~15fps (66ms, owner v1.10.20 CPU policy).
     *  Every other background animation stays OFF. Pure. */
    static final int BG_MARQUEE_FRAME_MS = 66;
    static final int FG_MARQUEE_FRAME_MS = 33;
    static int marqueeFrameMs(boolean foreground) {
        return foreground ? FG_MARQUEE_FRAME_MS
                : BG_MARQUEE_FRAME_MS;
    }
    /** Manual-roll offset step/loop, pure: hold at the start
     *  for pauseFrames, roll to maxOffset, hold, then reset. */
    static int marqueeOffset(int frame, int maxOffset,
            int stepPx, int pauseFrames) {
        return marqueeOffset(frame, maxOffset, stepPx,
                pauseFrames, true);
    }
    /** loop=false (news headline, owner 2027-01-01): roll
     *  start-to-end exactly ONCE, then hold at maxOffset --
     *  never wrap back to the start and roll again. The
     *  modulo cycle above was why one headline rolled
     *  repeatedly until the rotation timer fired. Pure. */
    static int marqueeOffset(int frame, int maxOffset,
            int stepPx, int pauseFrames, boolean loop) {
        if (maxOffset <= 0 || stepPx <= 0) return 0;
        int rollFrames = (maxOffset + stepPx - 1) / stepPx;
        int cycle = pauseFrames + rollFrames + pauseFrames;
        int f = loop ? ((frame % cycle) + cycle) % cycle
                : Math.max(0, frame);
        if (f < pauseFrames) return 0;
        if (f >= pauseFrames + rollFrames) return maxOffset;
        return Math.min(maxOffset, (f - pauseFrames + 1) * stepPx);
    }
    /** v1.1.5 device log: banner scrollX reached 523944 on a
     *  690px slot (stale native marquee kept scrolling a fresh
     *  view between ticks), text fully off-screen. Any scroll
     *  outside [0, maxOffset] is invalid: maxOffset is 0 when
     *  the item fits / is not rolling. Pure. */
    static boolean scrollOutOfRange(int scrollX, int maxOffset) {
        return scrollX < 0 || scrollX > Math.max(0, maxOffset);
    }
    static int clampScrollX(int scrollX, int maxOffset) {
        if (scrollX < 0) return 0;
        return Math.min(scrollX, Math.max(0, maxOffset));
    }
    /** Option B roll lives in translationX in
     *  [-maxOffset, 0]. v1.1.8 device log: slot shrank
     *  570->420 while rolling, rollMaxPx dropped to 82
     *  with tx still -112, and the residue self-heal
     *  discarded a healthy banner. Clamp tx the moment
     *  travel shrinks. Pure. */
    static float clampTranslationX(float tx, int maxOffset) {
        if (Float.isNaN(tx)) return 0f;
        return Math.max(-Math.max(0, maxOffset),
                Math.min(0f, tx));
    }
    /** Frame at which the roll reaches maxOffset and the
     *  end-hold begins; used to re-phase the frame counter
     *  after a live travel shrink clamped tx to the end,
     *  instead of jumping to a random cycle phase. Pure. */
    static int marqueeEndFrame(int maxOffset, int stepPx,
            int pauseFrames) {
        if (maxOffset <= 0 || stepPx <= 0) return 0;
        return Math.max(0, pauseFrames)
                + (maxOffset + stepPx - 1) / stepPx;
    }
    /** Broadcast rotation delay: doubled in background with a
     *  15s floor, capped at 60s so a long rolling headline
     *  does not sit stale for minutes. */
    static long broadcastDelayMs(long baseDelayMs,
            boolean foreground) {
        if (foreground) return Math.max(0, baseDelayMs);
        return Math.min(60000L,
                Math.max(15000L, baseDelayMs * 2));
    }
    static final int BG_LYRICS_ANIMATED_MS = 160;
    static final int BG_LYRICS_STATIC_MS = 500;
    /** Lyrics fast-loop interval: foreground keeps the user's
     *  smooth rate; background (overlay over other apps) drops
     *  to ~6fps animated / 2fps static. Real-device v1.10.16:
     *  33ms background frames were 66% of profiled CPU and
     *  pushed backgroundCpu 0.99% -> 3.33% within a minute.
     *  Line/part changes still land within one interval and
     *  the richKey gate stops repaints between changes. Pure. */
    static int lyricsIntervalMs(int foregroundMs, boolean foreground,
            boolean animated) {
        if (foreground) return foregroundMs;
        return animated ? Math.max(BG_LYRICS_ANIMATED_MS, foregroundMs)
                : Math.max(BG_LYRICS_STATIC_MS, foregroundMs);
    }
    static long autoCheckDelayMs(boolean foreground) {
        return foreground ? FG_AUTO_CHECK_MS : BG_AUTO_CHECK_MS;
    }
    static long watchdogDelayMs(boolean foreground) {
        return foreground ? FG_WATCHDOG_MS : BG_WATCHDOG_MS;
    }
    /** Debug one-liner for the active policy. */
    static String describe(boolean foreground, int modeIntervalMs,
            boolean gaming) {
        return "bg-cpu policy state="
                + (foreground ? "foreground" : "background")
                + " tickMs=" + tickIntervalMs(modeIntervalMs,
                        foreground, gaming)
                + " animations="
                + (animationsAllowed(foreground, false)
                        ? "on" : "off+marquee15fps+bcAnim")
                + " broadcastDelayFactor="
                + (foreground ? "1x" : "2x(min15s)")
                + " autoCheckMs=" + autoCheckDelayMs(foreground)
                + " watchdogMs=" + watchdogDelayMs(foreground)
                + (gaming ? " gaming-exempt" : "");
    }
}
