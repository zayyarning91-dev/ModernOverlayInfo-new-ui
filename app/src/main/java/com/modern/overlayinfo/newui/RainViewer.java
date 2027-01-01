package com.modern.overlayinfo.newui;

import java.util.List;
import java.util.Map;

/** RainViewer free public Weather Maps API (v1.1.23): real radar
 *  reflectivity for "Rain now", which the owner found accurate
 *  where model providers falsely reported rain. No key, personal
 *  use, attribution shown in UI + debug log (rainviewer.com).
 *  Pure parsing/math (JVM-tested); network + PNG decode stay in
 *  Broadcast. Colour scheme 2 (Universal Blue): transparent =
 *  no echo, translucent tan = weak echo below 15 dBZ, opaque
 *  colours map 1:1 to dBZ 15..65 (official colour table). */
final class RainViewer {
    private RainViewer() {}

    static final String MANIFEST_URL =
            "https://api.rainviewer.com/public/weather-maps.json";
    static final int ZOOM = 7; // API maximum
    static final int TILE = 256;
    /** Echo at/above this is rain reaching the ground; below it
     *  is weak/cloud echo and honestly reported as No rain. */
    static final int RAIN_MIN_DBZ = 15;
    /** Latest frame older than this is stale: caller falls back
     *  to the weather provider instead of showing old radar. */
    static final long FRAME_MAX_AGE_SEC = 30 * 60;

    static final class Frame {
        final String host, path;
        final long timeSec;
        Frame(String h, String p, long t) {
            host = h; path = p; timeSec = t;
        }
    }

    /** Latest past radar frame from weather-maps.json, or null
     *  when the payload is missing/unusable. Pure. */
    @SuppressWarnings("unchecked")
    static Frame latestFrame(String json) {
        Map<String, Object> root;
        try { root = JsonTree.parseObject(json); }
        catch (Throwable t) { return null; }
        if (root == null) return null;
        Object host = root.get("host");
        Object radar = root.get("radar");
        if (!(host instanceof String)
                || !((String) host).startsWith("https://")
                || !(radar instanceof Map)) return null;
        Object past = ((Map<String, Object>) radar).get("past");
        if (!(past instanceof List) || ((List<?>) past).isEmpty())
            return null;
        Object last = ((List<?>) past).get(((List<?>) past).size() - 1);
        if (!(last instanceof Map)) return null;
        Map<String, Object> f = (Map<String, Object>) last;
        Object path = f.get("path"), time = f.get("time");
        if (!(path instanceof String)
                || !((String) path).startsWith("/v2/radar/")
                || !(time instanceof Number)) return null;
        return new Frame((String) host, (String) path,
                ((Number) time).longValue());
    }

    static boolean frameFresh(Frame f, long nowSec) {
        return f != null && nowSec - f.timeSec <= FRAME_MAX_AGE_SEC
                && f.timeSec - nowSec <= FRAME_MAX_AGE_SEC;
    }

    /** Slippy-map tile + pixel for a coordinate at ZOOM.
     *  Returns {tileX, tileY, pixelX, pixelY}. Pure. */
    static int[] tilePixel(double lat, double lon) {
        double clat = Math.max(-85.0511, Math.min(85.0511, lat));
        double clon = Math.max(-180, Math.min(179.999999, lon));
        int n = 1 << ZOOM;
        double x = (clon + 180) / 360.0 * n;
        double latRad = Math.toRadians(clat);
        double y = (1 - Math.log(Math.tan(latRad)
                + 1 / Math.cos(latRad)) / Math.PI) / 2 * n;
        int tx = clamp((int) Math.floor(x), n);
        int ty = clamp((int) Math.floor(y), n);
        int px = clamp((int) ((x - tx) * TILE), TILE);
        int py = clamp((int) ((y - ty) * TILE), TILE);
        return new int[]{tx, ty, px, py};
    }
    private static int clamp(int v, int size) {
        return Math.max(0, Math.min(size - 1, v));
    }

    static String tileUrl(Frame f, int tx, int ty) {
        return f.host + f.path + "/" + TILE + "/" + ZOOM + "/"
                + tx + "/" + ty + "/2/0_0.png";
    }
    static String coverageUrl(Frame f, int tx, int ty) {
        return f.host + "/v2/coverage/0/" + TILE + "/" + ZOOM
                + "/" + tx + "/" + ty + "/0/0_0.png";
    }
    /** Coverage tile: transparent = radar coverage available,
     *  black/opaque = no coverage (a transparent radar pixel
     *  there would falsely read as No rain). Pure. */
    static boolean hasCoverage(int argb) {
        return ((argb >>> 24) & 0xff) == 0;
    }

    // Universal Blue opaque colours for dBZ 15..65 (official
    // rainviewer.com/api/color-schemes.html table, rain column).
    private static final int[] DBZ_RGB = {
            0x88ddee, 0x6cd1eb, 0x51c5e8, 0x36bae5, 0x1baee2,
            0x00a3e0, 0x009ad5, 0x0091ca, 0x0088bf, 0x007fb4,
            0x0077aa, 0x0070a3, 0x00699c, 0x006295, 0x005b8e,
            0x005588, 0x005180, 0x004e78, 0x004a70, 0x004768,
            0xffee00, 0xffe000, 0xffd200, 0xffc500, 0xffb700,
            0xffaa00, 0xff9f00, 0xff9500, 0xff8b00, 0xff8100,
            0xff4400, 0xf23600, 0xe62800, 0xd91b00, 0xcd0d00,
            0xc10000, 0xa80000, 0x8f0000, 0x760000, 0x5d0000,
            0xffaaff, 0xff9fff, 0xff95ff, 0xff8bff, 0xff81ff,
            0xff77ff, 0xff6cff, 0xff62ff, 0xff58ff, 0xff4eff,
            0xffffff};

    /** dBZ for one radar pixel, or Integer.MIN_VALUE for no
     *  echo (transparent). Translucent tan = weak echo under
     *  15 dBZ, approximated from its alpha (official table:
     *  alpha 20 at -10 dBZ rising to 190 at 14 dBZ). Opaque =
     *  nearest official colour. Pure. */
    static int pixelDbz(int argb) {
        int a = (argb >>> 24) & 0xff;
        if (a == 0) return Integer.MIN_VALUE;
        if (a < 255) {
            // -10 dBZ -> alpha 20, 14 dBZ -> alpha 190 (linear
            // enough for a below-threshold verdict + log).
            return Math.round(-10 + (a - 20) * 24f / 170f);
        }
        int rgb = argb & 0xffffff;
        int best = 0, bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < DBZ_RGB.length; i++) {
            int c = DBZ_RGB[i];
            int dr = ((rgb >> 16) & 0xff) - ((c >> 16) & 0xff);
            int dg = ((rgb >> 8) & 0xff) - ((c >> 8) & 0xff);
            int db = (rgb & 0xff) - (c & 0xff);
            int d = dr * dr + dg * dg + db * db;
            if (d < bestDist) { bestDist = d; best = i; }
        }
        return 15 + best;
    }

    static boolean raining(int dbz) {
        return dbz >= RAIN_MIN_DBZ;
    }

    /** Banner rain text from radar dBZ. No mm amount: radar
     *  reflectivity is not a rain gauge, never invented. Pure. */
    static String rainText(int dbz) {
        if (!raining(dbz)) return "No rain";
        if (dbz < 30) return "Light rain";
        if (dbz < 40) return "Moderate rain";
        if (dbz < 50) return "Heavy rain";
        return "Very heavy rain";
    }
}
