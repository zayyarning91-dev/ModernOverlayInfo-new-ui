package com.modern.overlayinfo.newui;

import java.util.List;
import java.util.Objects;

/**
 * Pure auto-mode mechanics (Phase 1): debounced trigger state,
 * priority candidate selection, manual-override lifetime and the
 * brief charger-disconnect grace. No Android types, so every rule
 * here is JVM-testable; OverlayService feeds it live readings.
 */
final class AutoMode {
    private AutoMode() {}

    // Debounce windows. Orientation/game changes must be stable this
    // long before auto mode reacts, so rotation/focus flicker cannot
    // flap the overlay mode. Charger connect is immediate (prompt);
    // disconnect gets a grace so a brief unplug/replug neither drops
    // the charging mode/notification nor stops the charge-only service.
    // v1.9.4: short windows only, so a real mode change lands
    // near-instantly; still long enough to ride out one flicker
    // frame. Charger disconnect grace below stays 2s (anti-flash).
    static final long ORIENTATION_DEBOUNCE_MS = 200;
    static final long GAME_ENTER_DEBOUNCE_MS = 300;
    static final long GAME_EXIT_DEBOUNCE_MS = 1200;
    static final long FG_DEBOUNCE_MS = 300;
    static final long DISCONNECT_GRACE_MS = 2000;
    /** Manual pick while Auto is ON holds this long at most. */
    static final long OVERRIDE_TTL_MS = 30L * 60L * 1000L;

    // Built-in candidate ranks (tie-break when Mode.priority is equal,
    // which is the default for every mode). A landscape game therefore
    // stays Gaming; sticky Charging (entered via the prompt) beats
    // Landscape; Normal is only the fallback.
    static final int RANK_GAMING = 50;
    static final int RANK_CUSTOM = 40;
    static final int RANK_CHARGING_STICKY = 30;
    static final int RANK_LANDSCAPE = 20;
    static final int RANK_NORMAL = 0;

    /**
     * Stable-value debouncer. The first reading is adopted at once
     * (service start must not wait), later changes only after the new
     * value has been seen continuously for the caller's delay.
     */
    static final class Debouncer<T> {
        private T stable;
        private T pending;
        private long pendingSince;
        private long pendingDelay;
        private boolean initialized;

        T update(T raw, long nowMs, long delayMs) {
            if (!initialized) {
                initialized = true;
                stable = raw;
                pending = null;
                return stable;
            }
            if (Objects.equals(raw, stable)) {
                pending = null;
                return stable;
            }
            if (!Objects.equals(raw, pending)) {
                pending = raw;
                pendingSince = nowMs;
                pendingDelay = Math.max(0, delayMs);
            }
            if (nowMs - pendingSince >= pendingDelay) {
                stable = pending;
                pending = null;
            }
            return stable;
        }

        T stable() { return stable; }
        boolean hasPending() { return pending != null; }
        /** Ms until the pending value lands; -1 when nothing pending. */
        long pendingRemainingMs(long nowMs) {
            if (pending == null) return -1;
            return Math.max(0, pendingSince + pendingDelay - nowMs);
        }
    }

    /** One auto-mode candidate: a mode whose trigger currently matches. */
    static final class Candidate {
        final String modeId;
        final int priority; // Mode.priority, higher wins
        final int rank;     // built-in rank, tie-break
        final int order;    // mode list order, final tie-break
        final String reason;

        Candidate(String modeId, int priority, int rank, int order,
                  String reason) {
            this.modeId = modeId;
            this.priority = priority;
            this.rank = rank;
            this.order = order;
            this.reason = reason;
        }
    }

    /** Highest priority, then highest rank, then earliest in list. */
    static Candidate pick(List<Candidate> candidates) {
        Candidate best = null;
        if (candidates == null) return null;
        for (Candidate c : candidates) {
            if (c == null || c.modeId == null) continue;
            if (best == null
                    || c.priority > best.priority
                    || (c.priority == best.priority && c.rank > best.rank)
                    || (c.priority == best.priority && c.rank == best.rank
                        && c.order < best.order)) {
                best = c;
            }
        }
        return best;
    }

    /**
     * Coarse trigger state for manual-override invalidation. Raw
     * foreground package is deliberately excluded (picking a mode in
     * this app must not clear the override the moment the user leaves
     * it); a game starting, rotation, plug change or a custom trigger
     * starting/stopping to match does clear it.
     */
    static String triggerSignature(boolean landscape, boolean plugged,
                                   boolean game,
                                   List<String> matchingCustomIds) {
        StringBuilder sb = new StringBuilder();
        sb.append(landscape ? 'L' : 'P')
          .append(plugged ? 'C' : 'U')
          .append(game ? 'G' : '-')
          .append('|');
        if (matchingCustomIds != null) {
            java.util.List<String> sorted =
                    new java.util.ArrayList<>(matchingCustomIds);
            java.util.Collections.sort(sorted);
            for (String id : sorted) sb.append(id).append(',');
        }
        return sb.toString();
    }

    // Manual-override verdicts.
    static final String OVERRIDE_NONE = "none";
    static final String OVERRIDE_ACTIVE = "active";
    static final String OVERRIDE_ADOPT = "adopt"; // record baseline sig
    static final String OVERRIDE_EXPIRED = "expired";
    static final String OVERRIDE_MODE_CHANGED = "mode-changed";
    static final String OVERRIDE_TRIGGER_CHANGED = "trigger-changed";

    static String overrideVerdict(long nowMs, long untilMs,
                                  String overrideModeId,
                                  String currentModeId,
                                  String baselineSig, String currentSig) {
        if (overrideModeId == null || overrideModeId.isEmpty())
            return OVERRIDE_NONE;
        if (!overrideModeId.equals(currentModeId))
            return OVERRIDE_MODE_CHANGED;
        if (untilMs > 0 && nowMs >= untilMs) return OVERRIDE_EXPIRED;
        if (baselineSig == null || baselineSig.isEmpty())
            return OVERRIDE_ADOPT;
        if (!baselineSig.equals(currentSig))
            return OVERRIDE_TRIGGER_CHANGED;
        return OVERRIDE_ACTIVE;
    }

    /**
     * Effective plugged state: a disconnect shorter than the grace
     * still counts as plugged for mode/notification purposes.
     * disconnectSinceMs <= 0 means no disconnect is in progress.
     */
    static boolean pluggedDebounced(boolean plugged,
                                    long disconnectSinceMs, long nowMs) {
        if (plugged) return true;
        return disconnectSinceMs > 0
                && nowMs - disconnectSinceMs < DISCONNECT_GRACE_MS;
    }

    /** Ms of disconnect grace left; 0 when plugged or grace over. */
    static long disconnectGraceRemainingMs(boolean plugged,
                                           long disconnectSinceMs,
                                           long nowMs) {
        if (plugged || disconnectSinceMs <= 0) return 0;
        return Math.max(0,
                disconnectSinceMs + DISCONNECT_GRACE_MS - nowMs);
    }
}
