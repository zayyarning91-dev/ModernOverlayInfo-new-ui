package com.modern.overlayinfo.newui;

/**
 * Phase 6 modularization: pure lyric-cache TTL policy extracted
 * from Lyrics. Storage stays in Lyrics; Lyrics keeps delegates.
 */
final class LyricsCache {
    private LyricsCache() {}
// Cache auto-delete: 1 / 7 / 30 days, 0 = never. Default 30.
static final int CACHE_TTL_DEFAULT_DAYS = 30;
// Size caps (real-device v1.10.16: one LRCLib entry took the
// blob 16KB -> 366KB and PSS spiked parsing it). A single song
// never needs >64KB of timed lines; oversized entries are
// simply not cached (in-memory playback is unaffected, next
// play refetches). Total blob capped at 256KB, oldest evicted.
static final int MAX_ENTRY_BYTES = 64 * 1024;
static final int MAX_TOTAL_BYTES = 256 * 1024;
static final int MAX_ENTRIES = 50;
static boolean entryTooLarge(int bytes) {
    return bytes > MAX_ENTRY_BYTES;
}
static int sanitizeCacheTtlDays(int days) {
    return days == 1 || days == 7 || days == 30 || days == 0
            ? days : CACHE_TTL_DEFAULT_DAYS;
}
static int cacheTtlDays(Store store) {
    return sanitizeCacheTtlDays(store.getInt("lyrics_cache_ttl_days",
            CACHE_TTL_DEFAULT_DAYS));
}
static boolean cacheExpired(long atMs, long nowMs, int ttlDays) {
    if (ttlDays <= 0) return false; // never
    if (atMs <= 0) return true; // legacy entry, no timestamp
    return nowMs - atMs >= ttlDays * 24L * 3600 * 1000;
}
static String cacheTtlLabel(int days) {
    return days <= 0 ? "Never" : days == 1 ? "1 day" : days + " days";
}
}
