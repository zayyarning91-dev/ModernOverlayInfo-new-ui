package com.modern.overlayinfo.newui;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 6 modularization: pure HTTP policy helpers extracted from
 * Lyrics (error wording, Retry-After, cooldown, charset, sensitive
 * request / redirect decisions). Lyrics keeps thin delegates.
 */
final class LyricsHttp {
    private LyricsHttp() {}
/** Pure user/attempt wording for an HTTP status. */
static String describeHttpError(int status, long retryAfterMs) {
    String retry = retryAfterMs > 0
            ? " · retry after " + Math.max(1,
                    (retryAfterMs + 999) / 1000) + "s" : "";
    if (status == 401 || status == 403)
        return "HTTP " + status
                + " · unauthorized (check API key)";
    if (status == 429)
        return "HTTP 429 · rate limited" + retry;
    if (status >= 500 && status < 600)
        return "HTTP " + status + " · provider server error"
                + retry;
    if (status >= 300 && status < 400)
        return "HTTP " + status
                + " · redirect not followed (key protection)";
    if (status == 404) return "HTTP 404 · not found";
    return "HTTP " + status + " · request failed" + retry;
}
/** Pure Retry-After parse: delta-seconds or HTTP-date,
 *  clamped to [0, 10min]. 0 = absent/unparseable. */
static long parseRetryAfterMs(String value, long nowMs) {
    if (value == null || value.trim().isEmpty()) return 0;
    String v = value.trim();
    try {
        long sec = Long.parseLong(v);
        return Math.max(0, Math.min(600000L, sec * 1000L));
    } catch (NumberFormatException ignored) {}
    try {
        java.text.SimpleDateFormat f = new java.text
                .SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz",
                        Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
        long at = f.parse(v).getTime();
        return Math.max(0, Math.min(600000L, at - nowMs));
    } catch (Exception ignored) { return 0; }
}
/** Cooldown after 429/503: Retry-After if given, else 60s
 *  for 429. Pure. */
static long cooldownMs(int status, long retryAfterMs) {
    if (retryAfterMs > 0
            && (status == 429 || status == 503))
        return retryAfterMs;
    return status == 429 ? 60000 : 0;
}
/** Pure charset from Content-Type, UTF-8 fallback. */
static String charsetOf(String contentType) {
    if (contentType != null) {
        Matcher m = Pattern.compile(
                "(?i)charset\\s*=\\s*\"?([^;\"\\s]+)\"?")
                .matcher(contentType);
        if (m.find()) {
            try {
                return Charset.forName(m.group(1)).name();
            } catch (Exception ignored) {}
        }
    }
    return StandardCharsets.UTF_8.name();
}
/** A request is sensitive when it carries a key header or a
 *  key/token query parameter: redirects are never followed
 *  for it, so the key cannot leak to another host. Pure. */
static boolean isSensitiveRequest(Map<String, String> headers,
                                  String url) {
    if (headers != null) for (String k : headers.keySet())
        if (k != null && (k.equalsIgnoreCase("X-API-Key")
                || k.equalsIgnoreCase("Authorization")
                || k.equalsIgnoreCase("api-key"))) return true;
    if (url != null) {
        String low = url.toLowerCase(Locale.US);
        if (low.contains("apikey=") || low.contains("api_key=")
                || low.contains("access_token=")
                || low.contains("token=")) return true;
    }
    return false;
}
/** Pure redirect decision: follow at most 3, https only,
 *  never for sensitive requests. */
static boolean shouldFollowRedirect(int status, boolean sensitive,
                                    String location, int followed) {
    return status >= 300 && status < 400 && !sensitive
            && location != null && !location.trim().isEmpty()
            && followed < 3;
}
}
