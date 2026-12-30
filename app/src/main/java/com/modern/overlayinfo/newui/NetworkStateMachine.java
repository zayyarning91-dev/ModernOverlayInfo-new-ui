package com.modern.overlayinfo.newui;

/** Exact network-label visibility/sampling state machine
 *  (owner spec v1.10.23). Pure logic, JVM-tested; OverlayService
 *  owns the TrafficStats snapshots and the window.
 *
 *  HIDDEN_WAIT: idle 3000ms, no overlay updates, then take the
 *  baseline snapshot t0. HIDDEN_SAMPLE: wait 1000ms, take t1,
 *  compute the true 1s rate; >= 30KB/s shows immediately and
 *  enters SHOWN, below stays hidden and waits 3000ms again.
 *  SHOWN: check every 1000ms (each reading is the true 1s delta
 *  from the previous snapshot); the first reading below 30KB/s
 *  hides immediately -- no hide debounce/grace -- and returns
 *  to HIDDEN_WAIT. */
final class NetworkStateMachine {
    private NetworkStateMachine() {}

    enum Phase { HIDDEN_WAIT, HIDDEN_SAMPLE, SHOWN }

    static final double THRESHOLD_BPS = 30720; // 30 KB/s
    static final long HIDDEN_WAIT_MS = 3000;
    static final long SAMPLE_MS = 1000;
    // Owner-adjustable Network timing (v1.1.1, Network label sheet):
    // defaults reproduce the exact v1.10.23 spec above.
    static final int DEF_THRESHOLD_KBS = 30, MIN_THRESHOLD_KBS = 5,
            MAX_THRESHOLD_KBS = 500;
    static final int DEF_HIDDEN_WAIT_SEC = 3, MIN_HIDDEN_WAIT_SEC = 0,
            MAX_HIDDEN_WAIT_SEC = 30;
    static final int DEF_SAMPLE_SEC = 1, MIN_SAMPLE_SEC = 1,
            MAX_SAMPLE_SEC = 10;
    static int clampThresholdKbs(int v) {
        return Math.max(MIN_THRESHOLD_KBS,
                Math.min(MAX_THRESHOLD_KBS, v));
    }
    static int clampHiddenWaitSec(int v) {
        return Math.max(MIN_HIDDEN_WAIT_SEC,
                Math.min(MAX_HIDDEN_WAIT_SEC, v));
    }
    static int clampSampleSec(int v) {
        return Math.max(MIN_SAMPLE_SEC, Math.min(MAX_SAMPLE_SEC, v));
    }
    static double thresholdBps(int thresholdKbs) {
        return clampThresholdKbs(thresholdKbs) * 1024.0;
    }

    static boolean atOrAboveThreshold(double totalBps) {
        return totalBps >= THRESHOLD_BPS;
    }
    static boolean atOrAboveThreshold(double totalBps,
            double thresholdBps) {
        return totalBps >= thresholdBps;
    }
    /** Phase after acting in {@code phase}. For HIDDEN_WAIT the
     *  action is taking the baseline snapshot (bps unused); for
     *  the sampling phases bps is the true 1s total rate. */
    static Phase nextPhase(Phase phase, double totalBps) {
        return nextPhase(phase, totalBps, THRESHOLD_BPS);
    }
    /** Parameterized: below threshold hides immediately from
     *  SHOWN (no debounce) at any configured threshold. */
    static Phase nextPhase(Phase phase, double totalBps,
            double thresholdBps) {
        switch (phase) {
            case HIDDEN_WAIT:
                return Phase.HIDDEN_SAMPLE;
            case HIDDEN_SAMPLE:
                return atOrAboveThreshold(totalBps, thresholdBps)
                        ? Phase.SHOWN : Phase.HIDDEN_WAIT;
            case SHOWN:
            default:
                return atOrAboveThreshold(totalBps, thresholdBps)
                        ? Phase.SHOWN : Phase.HIDDEN_WAIT;
        }
    }
    /** Delay before the loop runs again once it has entered
     *  {@code phase}: hidden waits 3s idle, sampling/shown 1s. */
    static long nextDelayMs(Phase phase) {
        return nextDelayMs(phase, HIDDEN_WAIT_MS, SAMPLE_MS);
    }
    static long nextDelayMs(Phase phase, long hiddenWaitMs,
            long sampleMs) {
        return phase == Phase.HIDDEN_WAIT ? hiddenWaitMs : sampleMs;
    }
    static boolean isShown(Phase phase) {
        return phase == Phase.SHOWN;
    }
    /** Background animation gate for show/hide: foreground and
     *  explicit Preview always animate; in background only the
     *  network label's show/hide animation may run (when its
     *  configured animation is active) so the immediate hide
     *  below 30KB/s is animated as configured. Every other
     *  label still snaps in background (v1.10.15 policy). */
    static boolean allowBackgroundAnim(String id, boolean entering,
            boolean cfgActive, boolean foreground, boolean preview) {
        if (foreground || preview) return true;
        return "network".equals(id) && cfgActive;
    }
}
