package com.modern.overlayinfo.newui;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Heavy JSON blobs split out of the main SharedPreferences XML
 * (Phase 2 / audit finding 2): lyrics_cache, daily_totals,
 * power_history and session_history each live in their own
 * filesDir file, written atomically (temp file + fsync + rename),
 * so a routine prefs apply() never rewrites a large lyrics cache
 * and a process kill mid-write can never leave a torn blob.
 *
 * Keys/API are unchanged: Store.getStr/putStr route these four
 * keys here. Values are cached in memory (one shared instance per
 * filesDir, see Store) so reads never hit disk after first load.
 * A file whose content is not even JSON-shaped for its key is
 * quarantined (renamed *.corrupt-<ts>, never deleted) and the
 * caller gets its default, instead of the old reset-and-overwrite.
 *
 * Pure java.io (no Android types) so storage logic is JVM-testable.
 */
final class BlobStore {
    static final String[] KEYS = {"lyrics_cache", "daily_totals",
            "power_history", "session_history"};

    static boolean isBlobKey(String k) {
        if (k == null) return false;
        for (String key : KEYS) if (key.equals(k)) return true;
        return false;
    }
    /** power/session history are JSON arrays, the other two objects. */
    static boolean expectsArray(String k) {
        return "power_history".equals(k) || "session_history".equals(k);
    }
    static String fileName(String k) { return k + ".json"; }
    static String defaultFor(String k) { return expectsArray(k) ? "[]" : "{}"; }

    /** Cheap shape check (full parse is the caller's job): content
     *  must be a JSON object/array matching the key. Empty or
     *  truncated/torn content fails and is quarantined. Pure. */
    static boolean validShape(String k, String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < 2) return false;
        return expectsArray(k)
                ? t.charAt(0) == '[' && t.charAt(t.length() - 1) == ']'
                : t.charAt(0) == '{' && t.charAt(t.length() - 1) == '}';
    }

    private final File dir;
    private final Map<String, String> cache = new HashMap<>();
    private final Set<String> loaded = new HashSet<>(); // file checked
    private final Set<String> dirty = new HashSet<>();  // cache != disk

    BlobStore(File dir) { this.dir = dir; }

    File fileFor(String k) { return new File(dir, fileName(k)); }

    /** Cached value, loading (and shape-checking) the file once.
     *  Absent/corrupt/unreadable -> def; corrupt is quarantined. */
    synchronized String get(String k, String def) {
        if (cache.containsKey(k)) return cache.get(k);
        if (loaded.contains(k)) return def;
        File f = fileFor(k);
        if (!f.isFile()) { loaded.add(k); return def; }
        String s;
        try { s = readFile(f); }
        catch (IOException e) { return def; } // retry next read
        if (!validShape(k, s)) {
            quarantine(f, System.currentTimeMillis());
            loaded.add(k);
            try { DebugLog.log("STORE", k + " corrupt, quarantined"); }
            catch (Throwable ignored) {}
            return def;
        }
        cache.put(k, s);
        loaded.add(k);
        return s;
    }

    /** Write through atomically. Null deletes. On IO failure the
     *  value stays cached+dirty (no data loss in-process) and a
     *  later flush()/put() retries; returns disk success. */
    synchronized boolean put(String k, String v) {
        if (v == null) {
            cache.remove(k); dirty.remove(k); loaded.add(k);
            File f = fileFor(k);
            return !f.exists() || f.delete();
        }
        if (v.equals(cache.get(k)) && !dirty.contains(k)) {
            loaded.add(k);
            return true;
        }
        cache.put(k, v);
        loaded.add(k);
        boolean ok = writeAtomic(fileFor(k), v);
        if (ok) dirty.remove(k); else dirty.add(k);
        return ok;
    }

    /** Update the in-memory value only (daily totals tick path);
     *  flush() persists it. Reads see the new value immediately. */
    synchronized void putCached(String k, String v) {
        if (v == null) { cache.remove(k); dirty.add(k); return; }
        if (!v.equals(cache.get(k))) dirty.add(k);
        cache.put(k, v);
        loaded.add(k);
    }

    synchronized boolean isDirty(String k) { return dirty.contains(k); }

    synchronized boolean flush(String k) {
        if (!dirty.contains(k)) return true;
        String v = cache.get(k);
        if (v == null) { // pending delete
            File f = fileFor(k);
            boolean ok = !f.exists() || f.delete();
            if (ok) dirty.remove(k);
            return ok;
        }
        boolean ok = writeAtomic(fileFor(k), v);
        if (ok) dirty.remove(k);
        return ok;
    }

    synchronized boolean flushAll() {
        boolean ok = true;
        for (String k : new ArrayList<>(dirty)) ok &= flush(k);
        return ok;
    }

    /** One-time migration of a legacy prefs value. An existing blob
     *  file always wins (it is at least as new: it was written
     *  before the prefs copy could be removed). Returns true when
     *  the value is safely in the file and the prefs copy may be
     *  removed; false keeps the prefs copy as the fallback. */
    synchronized boolean migrate(String k, String legacy) {
        if (legacy == null) return true; // nothing to keep
        if (fileFor(k).isFile()) { get(k, defaultFor(k)); return true; }
        if (!validShape(k, legacy)) {
            // Corrupt legacy value: quarantine it in the blob file
            // name space instead of silently dropping it, then start
            // from the default. Prefs copy may still be removed.
            File q = new File(dir, fileName(k) + ".corrupt-"
                    + System.currentTimeMillis());
            writeAtomic(q, legacy);
            loaded.add(k);
            return true;
        }
        return put(k, legacy);
    }

    /** Quarantine a shape-valid but unparseable blob (caller
     *  detected the parse failure); next get returns default. */
    synchronized void quarantineKey(String k) {
        cache.remove(k); dirty.remove(k); loaded.add(k);
        quarantine(fileFor(k), System.currentTimeMillis());
    }

    /** Background trim (v1.9.1): flush dirty blobs, then drop the
     *  in-memory copies (lyrics cache/history strings). Next read
     *  reloads from disk; no data loss. Returns bytes released. */
    /** Per-file size breakdown for the trim log, so a blobKB
     *  jump names its file: lyrics_cache=368KB daily_totals=..
     *  Cached length wins; unloaded files use disk length. */
    synchronized String sizesSummary() {
        StringBuilder sb = new StringBuilder();
        for (String k : KEYS) {
            String v = cache.get(k);
            long bytes = v != null ? v.length()
                    : fileFor(k).length();
            if (sb.length() > 0) sb.append(' ');
            sb.append(k).append('=').append(bytes / 1024)
                    .append("KB");
        }
        return sb.toString();
    }
    synchronized long trimMemory() {
        flushAll();
        long bytes = 0;
        for (String v : cache.values())
            if (v != null) bytes += v.length() * 2L;
        cache.clear();
        loaded.clear();
        return bytes;
    }

    synchronized void clearAll() {
        for (String k : KEYS) {
            File f = fileFor(k);
            if (f.exists()) f.delete();
        }
        cache.clear(); dirty.clear();
        loaded.addAll(Arrays.asList(KEYS));
    }

    // ---- file primitives (static, JVM-testable) ----

    static String readFile(File f) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Temp file in the same directory + fsync + rename: readers
     *  only ever see the old or the new complete content. */
    static boolean writeAtomic(File dest, String content) {
        if (dest == null || content == null) return false;
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()
                && !parent.isDirectory()) return false;
        File tmp = new File(parent, dest.getName() + ".tmp-"
                + System.nanoTime());
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
                try { out.getFD().sync(); } catch (IOException ignored) {}
            }
            if (tmp.renameTo(dest)) return true;
            // Some filesystems refuse rename-over: fall back once.
            if (dest.exists() && dest.delete() && tmp.renameTo(dest))
                return true;
            return false;
        } catch (IOException e) {
            return false;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    /** Rename a corrupt file aside (never delete user data). */
    static File quarantine(File f, long ts) {
        if (f == null || !f.exists()) return null;
        File q = new File(f.getParentFile(),
                f.getName() + ".corrupt-" + ts);
        int n = 1;
        while (q.exists())
            q = new File(f.getParentFile(),
                    f.getName() + ".corrupt-" + ts + "-" + (n++));
        return f.renameTo(q) ? q : null;
    }
}
