package com.modern.overlayinfo.newui;

import java.util.concurrent.atomic.AtomicLong;

/** Zero-allocation gating/wakeup counters for debug export.
 *  Hot paths only increment a preallocated AtomicLong: no
 *  strings, no boxing, no locks, whether debug logging is
 *  enabled, paused or off. That is what lets one exported
 *  .md prove disabled features did zero background work over
 *  a clean window (DebugLog.clear() resets every counter).
 *  Numbers and booleans only: never titles, headlines,
 *  coordinates, keys or identifiers. Pure JVM-testable. */
final class DebugCounters {
    private DebugCounters() {}

    // LyricsListenerService
    static final AtomicLong notifTotal = new AtomicLong();
    static final AtomicLong notifIgnoredNonMedia = new AtomicLong();
    static final AtomicLong notifIgnoredOff = new AtomicLong();
    static final AtomicLong notifIgnoredInactive = new AtomicLong();
    static final AtomicLong notifDebounced = new AtomicLong();
    static final AtomicLong notifTriggeredRefresh = new AtomicLong();

    // lyricsFastLoop (OverlayService)
    static final AtomicLong lyricsRuns = new AtomicLong();
    static final AtomicLong lyricsStoppedNoWindow = new AtomicLong();
    static final AtomicLong lyricsStoppedInactive = new AtomicLong();
    static final AtomicLong lyricsErrors = new AtomicLong();
    static volatile boolean lyricsCurrentlyRunning = false;
    static volatile long lyricsLastIntervalMs = 0;

    // OverlayService scheduler / notification
    static final AtomicLong tickCount = new AtomicLong();
    static final AtomicLong fgTicks = new AtomicLong();
    static final AtomicLong bgTicks = new AtomicLong();
    static final AtomicLong forcedTicks = new AtomicLong();
    static final AtomicLong autoCheckTicks = new AtomicLong();
    static final AtomicLong watchdogRecovers = new AtomicLong();
    static final AtomicLong notifSkippedScreenOff = new AtomicLong();
    static final AtomicLong notifUpdates = new AtomicLong();
    static final AtomicLong notifSuppressedSame = new AtomicLong();

    // Broadcast
    static final AtomicLong bcRefreshChecks = new AtomicLong();
    static final AtomicLong bcRefreshSkippedMasterOff =
            new AtomicLong();
    static final AtomicLong bcMigrateRuns = new AtomicLong();
    static final AtomicLong bcLocationCalls = new AtomicLong();
    static final AtomicLong bcLocationSkippedOff = new AtomicLong();
    static final AtomicLong bcLocationCancelled = new AtomicLong();
    static final AtomicLong bcNewsDeadlineHits = new AtomicLong();
    static final AtomicLong bcHolidayBackoffSkips = new AtomicLong();
    static final AtomicLong bcBlockedNonHttpLinks = new AtomicLong();

    // Precise
    static final AtomicLong preciseAccessRefreshes = new AtomicLong();
    static final AtomicLong preciseAccessChanges = new AtomicLong();
    static final AtomicLong preciseAccessNotifies = new AtomicLong();
    static final AtomicLong preciseParseCalls = new AtomicLong();
    static final AtomicLong preciseParsedFreshCharger =
            new AtomicLong();
    static final AtomicLong preciseParsedFreshThermal =
            new AtomicLong();
    static final AtomicLong preciseParsedFreshGpu = new AtomicLong();
    static final AtomicLong preciseParsedFreshFps = new AtomicLong();
    static final AtomicLong preciseValueCacheMisses =
            new AtomicLong();

    // Overlay animation / slot (section 5)
    static final AtomicLong animStarts = new AtomicLong();
    static final AtomicLong animSuppressedCooldown = new AtomicLong();
    static final AtomicLong animSuppressedBg = new AtomicLong();
    static final AtomicLong slotShrinks = new AtomicLong();

    private static final AtomicLong[] ALL = {
            notifTotal, notifIgnoredNonMedia, notifIgnoredOff,
            notifIgnoredInactive, notifDebounced,
            notifTriggeredRefresh, lyricsRuns,
            lyricsStoppedNoWindow, lyricsStoppedInactive,
            lyricsErrors, tickCount, fgTicks, bgTicks,
            forcedTicks, autoCheckTicks, watchdogRecovers,
            notifSkippedScreenOff, notifUpdates,
            notifSuppressedSame, bcRefreshChecks,
            bcRefreshSkippedMasterOff, bcMigrateRuns,
            bcLocationCalls, bcLocationSkippedOff,
            bcLocationCancelled, bcNewsDeadlineHits,
            bcHolidayBackoffSkips, bcBlockedNonHttpLinks,
            preciseAccessRefreshes, preciseAccessChanges,
            preciseAccessNotifies, preciseParseCalls,
            preciseParsedFreshCharger, preciseParsedFreshThermal,
            preciseParsedFreshGpu, preciseParsedFreshFps,
            preciseValueCacheMisses, animStarts,
            animSuppressedCooldown, animSuppressedBg, slotShrinks};

    static void reset() {
        for (AtomicLong c : ALL) c.set(0);
        lyricsLastIntervalMs = 0;
        // lyricsCurrentlyRunning is live state, not a counter:
        // it must keep telling the truth after a clear.
    }

    /** Export-time only: string building happens here, never
     *  on a hot path. */
    static String gatingSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("lyricsListener notifTotal=").append(notifTotal.get())
          .append(" notifIgnoredNonMedia=")
          .append(notifIgnoredNonMedia.get())
          .append(" notifIgnoredOff=").append(notifIgnoredOff.get())
          .append(" notifIgnoredInactive=")
          .append(notifIgnoredInactive.get())
          .append(" notifDebounced=").append(notifDebounced.get())
          .append(" notifTriggeredRefresh=")
          .append(notifTriggeredRefresh.get()).append('\n');
        sb.append("lyricsFastLoop runs=").append(lyricsRuns.get())
          .append(" stoppedNoWindow=")
          .append(lyricsStoppedNoWindow.get())
          .append(" stoppedInactive=")
          .append(lyricsStoppedInactive.get())
          .append(" errors=").append(lyricsErrors.get())
          .append(" currentlyRunning=")
          .append(lyricsCurrentlyRunning)
          .append(" lastIntervalMs=")
          .append(lyricsLastIntervalMs).append('\n');
        sb.append("scheduler tickCount=").append(tickCount.get())
          .append(" fgTicks=").append(fgTicks.get())
          .append(" bgTicks=").append(bgTicks.get())
          .append(" forcedTicks=").append(forcedTicks.get())
          .append(" autoCheckTicks=").append(autoCheckTicks.get())
          .append(" watchdogRecovers=")
          .append(watchdogRecovers.get())
          .append(" notifSkippedScreenOff=")
          .append(notifSkippedScreenOff.get())
          .append(" notifUpdates=").append(notifUpdates.get())
          .append(" notifSuppressedSame=")
          .append(notifSuppressedSame.get()).append('\n');
        sb.append("broadcast refreshChecks=")
          .append(bcRefreshChecks.get())
          .append(" refreshSkippedMasterOff=")
          .append(bcRefreshSkippedMasterOff.get())
          .append(" migrateRuns=").append(bcMigrateRuns.get())
          .append(" locationCalls=").append(bcLocationCalls.get())
          .append(" locationSkippedOff=")
          .append(bcLocationSkippedOff.get())
          .append(" locationCancelled=")
          .append(bcLocationCancelled.get())
          .append(" newsDeadlineHits=")
          .append(bcNewsDeadlineHits.get())
          .append(" holidayBackoffSkips=")
          .append(bcHolidayBackoffSkips.get())
          .append(" blockedNonHttpLinks=")
          .append(bcBlockedNonHttpLinks.get()).append('\n');
        sb.append("precise accessRefreshes=")
          .append(preciseAccessRefreshes.get())
          .append(" accessChanges=")
          .append(preciseAccessChanges.get())
          .append(" accessNotifies=")
          .append(preciseAccessNotifies.get())
          .append(" parseCalls=").append(preciseParseCalls.get())
          .append(" parsedFreshCharger=")
          .append(preciseParsedFreshCharger.get())
          .append(" parsedFreshThermal=")
          .append(preciseParsedFreshThermal.get())
          .append(" parsedFreshGpu=")
          .append(preciseParsedFreshGpu.get())
          .append(" parsedFreshFps=")
          .append(preciseParsedFreshFps.get())
          .append(" valueCacheMisses=")
          .append(preciseValueCacheMisses.get());
        return sb.toString();
    }

    static String animSummary() {
        return "animStarts=" + animStarts.get()
                + " animSuppressedCooldown="
                + animSuppressedCooldown.get()
                + " animSuppressedBg=" + animSuppressedBg.get()
                + " slotShrinks=" + slotShrinks.get();
    }
}
