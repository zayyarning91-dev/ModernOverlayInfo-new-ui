package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Optional Current Conditions providers (v1.10.24): WeatherAPI.com
 *  and OpenWeatherMap with the user's own keys, Open-Meteo as the
 *  no-key fallback. Pure parsing/selection (JVM-tested); network
 *  stays in Broadcast. Keys are never returned in any string here
 *  except the request URL the caller fetches with -- never log it. */
final class WeatherProviders {
    private WeatherProviders() {}

    static final String AUTO = "auto";
    static final String WEATHERAPI = "weatherapi";
    static final String OPENWEATHERMAP = "openweathermap";
    static final String OPENMETEO = "openmeteo";
    static final String[] IDS = {AUTO, WEATHERAPI, OPENWEATHERMAP,
            OPENMETEO};
    static final String[] LABELS = {
            "Auto (WeatherAPI \u2192 OpenWeatherMap \u2192 Open-Meteo)",
            "WeatherAPI.com", "OpenWeatherMap", "Open-Meteo"};

    static String normalize(String id) {
        if (id != null)
            for (String v : IDS) if (v.equals(id)) return v;
        return AUTO;
    }
    static int indexOf(String id) {
        String n = normalize(id);
        for (int i = 0; i < IDS.length; i++)
            if (IDS[i].equals(n)) return i;
        return 0;
    }
    /** Providers to try, in order. Auto skips keyless key-providers
     *  and always ends at Open-Meteo; an explicit provider is tried
     *  alone (no silent substitution), and yields an empty list
     *  when its key is missing. Pure. */
    static List<String> providerOrder(String selected,
                                      boolean hasWeatherApiKey,
                                      boolean hasOwmKey) {
        List<String> out = new ArrayList<>();
        switch (normalize(selected)) {
            case WEATHERAPI:
                if (hasWeatherApiKey) out.add(WEATHERAPI);
                break;
            case OPENWEATHERMAP:
                if (hasOwmKey) out.add(OPENWEATHERMAP);
                break;
            case OPENMETEO:
                out.add(OPENMETEO);
                break;
            default: // auto
                if (hasWeatherApiKey) out.add(WEATHERAPI);
                if (hasOwmKey) out.add(OPENWEATHERMAP);
                out.add(OPENMETEO);
        }
        return out;
    }
    /** Redact key=/appid= values from any URL/log string. Pure. */
    static String redactUrl(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)\\b(key|appid|api[_-]?key)=[^&\\s]*",
                "$1=[redacted]");
    }
    /** US AQI from PM2.5 (ug/m3) via EPA breakpoints; -1 when the
     *  input is missing/invalid. Standard conversion, not a guess. */
    static int pm25ToUsAqi(Double pm25) {
        if (pm25 == null || pm25.isNaN() || pm25 < 0) return -1;
        double[][] bp = { // concLo, concHi, aqiLo, aqiHi
                {0.0, 12.0, 0, 50}, {12.1, 35.4, 51, 100},
                {35.5, 55.4, 101, 150}, {55.5, 150.4, 151, 200},
                {150.5, 250.4, 201, 300}, {250.5, 350.4, 301, 400},
                {350.5, 500.4, 401, 500}};
        double c = Math.floor(pm25 * 10) / 10.0;
        for (double[] b : bp) {
            if (c <= b[1])
                return (int) Math.round((b[3] - b[2])
                        / (b[1] - b[0]) * (c - b[0]) + b[2]);
        }
        return 500;
    }
    static String epaIndexWord(Double idx) {
        if (idx == null) return "";
        switch (idx.intValue()) {
            case 1: return "Good";
            case 2: return "Moderate";
            case 3: return "Unhealthy for sensitive";
            case 4: return "Unhealthy";
            case 5: return "Very unhealthy";
            case 6: return "Hazardous";
            default: return "";
        }
    }

    // ---- JSON helpers over JsonTree (pure, no org.json) ----
    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Map<String, Object> m,
                                           String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Map ? (Map<String, Object>) v : null;
    }
    private static Double num(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Number
                ? ((Number) v).doubleValue() : null;
    }
    private static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof String ? (String) v : null;
    }
    private static Map<String, Object> root(String json) {
        try { return JsonTree.parseObject(json); }
        catch (Throwable t) { return null; }
    }
    private static void putCommon(LinkedHashMap<String, String> p,
            Double temp, Double feels, Double hum, Double windKph,
            Double uv) {
        if (temp != null) p.put("temp", Math.round(temp) + "\u00B0C");
        if (feels != null)
            p.put("feels", "Feels " + Math.round(feels) + "\u00B0C");
        if (hum != null)
            p.put("humidity", "Humidity " + Math.round(hum) + "%");
        if (windKph != null)
            p.put("wind", "Wind " + Math.round(windKph) + " km/h");
        if (uv != null)
            p.put("uv", "UV " + Math.round(uv) + " "
                    + Broadcast.uvWord(uv));
    }
    private static String cap(String s) {
        if (s == null || s.trim().isEmpty()) return "";
        String t = s.trim();
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    // ---- WeatherAPI.com current.json ----
    /** Rain condition codes (drizzle/rain/showers/thunder-rain).
     *  "Possible" codes 1063/1087 are forecasts, never rain now. */
    static boolean weatherApiRainCode(int c) {
        return c == 1150 || c == 1153 || c == 1168 || c == 1171
                || (c >= 1180 && c <= 1201) || c == 1204 || c == 1207
                || (c >= 1240 && c <= 1246)
                || c == 1273 || c == 1276;
    }
    /** Real-rain threshold shared by all providers (v1.10.25):
     *  live Malaysia check -- WeatherAPI/OWM said Light rain
     *  while Open-Meteo (>=0.25mm) correctly said No rain. */
    static final double RAIN_MIN_MM = 0.25;
    /** Honest rain: ONLY meaningful measured precip counts.
     *  A rain condition/text alone (precip missing, 0, or trace
     *  <0.25mm) is model noise, never raining. */
    static boolean rainingNow(boolean rainCondition, Double mm) {
        return mm != null && mm >= RAIN_MIN_MM;
    }
    /** Clean mm: 0.08mm / 0.8mm / 3.2mm / 1mm (no trailing
     *  zeros). Empty for missing/non-positive. Pure. */
    static String formatMm(Double mm) {
        if (mm == null || mm.isNaN() || mm <= 0) return "";
        String v = String.format(Locale.US, "%.2f", mm);
        if (v.contains(".")) {
            v = v.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return v + "mm";
    }
    /** Rain part text with the actual amount (v1.10.25):
     *  "Light rain 0.8mm" when raining, "No rain (0.08mm)"
     *  for suppressed trace, plain "No rain" at 0/missing. */
    static String rainText(String label, Double mm) {
        if (rainingNow(true, mm)) {
            String base = label == null || label.trim().isEmpty()
                    ? "Raining" : cap(label);
            return base + " " + formatMm(mm);
        }
        String trace = formatMm(mm);
        return trace.isEmpty() ? "No rain"
                : "No rain (" + trace + ")";
    }
    private static String logCond(String text) {
        if (text == null) return "";
        String t = text.replace((char)34,(char)32).replaceAll("[\r\n]", " ").trim();
        return t.length() > 60 ? t.substring(0, 60) : t;
    }
    /** Raw rain log line (no key/URL ever): provider, condition
     *  text, precip mm, verdict. Pure. */
    static String weatherApiRawLog(String json) {
        Map<String, Object> cur = obj(root(json), "current");
        Map<String, Object> cond = obj(cur, "condition");
        Double precip = num(cur, "precip_mm");
        return "conditions raw provider=weatherapi cond=\""
                + logCond(str(cond, "text")) + "\" precipMm="
                + precip + " raining="
                + rainingNow(false, precip);
    }
    static String owmRawLog(String json) {
        Map<String, Object> r = root(json);
        Double rain1h = num(obj(r, "rain"), "1h");
        String desc = null;
        Object w = r == null ? null : r.get("weather");
        if (w instanceof List && !((List<?>) w).isEmpty()
                && ((List<?>) w).get(0) instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> w0 =
                    (Map<String, Object>) ((List<?>) w).get(0);
            desc = str(w0, "description");
        }
        return "conditions raw provider=openweathermap cond=\""
                + logCond(desc) + "\" precipMm=" + rain1h
                + " raining=" + rainingNow(false, rain1h);
    }
    static LinkedHashMap<String, String> weatherApiParts(String json) {
        LinkedHashMap<String, String> p = new LinkedHashMap<>();
        Map<String, Object> cur = obj(root(json), "current");
        if (cur == null) return p;
        Double temp = num(cur, "temp_c"), feels = num(cur, "feelslike_c");
        Double hum = num(cur, "humidity"), wind = num(cur, "wind_kph");
        Double precip = num(cur, "precip_mm"), uv = num(cur, "uv");
        Map<String, Object> cond = obj(cur, "condition");
        Double code = num(cond, "code");
        String text = str(cond, "text");
        if (temp == null && feels == null && hum == null
                && wind == null && precip == null && code == null)
            return p; // error/empty payload: no parts, never fake
        // Rain verdict is precip-only (v1.10.25); condition
        // text is just the label when it really is raining.
        p.put("rain", rainText(text, precip));
        putCommon(p, temp, feels, hum, wind, uv);
        Map<String, Object> aq = obj(cur, "air_quality");
        if (aq != null) {
            int aqi = pm25ToUsAqi(num(aq, "pm2_5"));
            if (aqi >= 0)
                p.put("aqi", "AQI " + aqi + " " + Broadcast.aqiWord(aqi));
            else {
                String w = epaIndexWord(num(aq, "us-epa-index"));
                if (!w.isEmpty()) p.put("aqi", "AQI " + w);
            }
        }
        return reorder(p);
    }

    // ---- OpenWeatherMap 2.5/weather (+ optional air_pollution) ----
    static boolean owmRainId(int id) {
        return (id >= 200 && id <= 232) || (id >= 300 && id <= 321)
                || (id >= 500 && id <= 531);
    }
    static LinkedHashMap<String, String> owmParts(String json,
                                                   String aqJson) {
        LinkedHashMap<String, String> p = new LinkedHashMap<>();
        Map<String, Object> r = root(json);
        if (r == null) return p;
        Map<String, Object> main = obj(r, "main");
        Map<String, Object> windM = obj(r, "wind");
        Map<String, Object> rainM = obj(r, "rain");
        Double temp = num(main, "temp"), feels = num(main, "feels_like");
        Double hum = num(main, "humidity");
        Double windMs = num(windM, "speed");
        Double rain1h = num(rainM, "1h");
        Double id = null;
        String desc = null;
        Object w = r.get("weather");
        if (w instanceof List && !((List<?>) w).isEmpty()
                && ((List<?>) w).get(0) instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> w0 =
                    (Map<String, Object>) ((List<?>) w).get(0);
            id = num(w0, "id");
            desc = str(w0, "description");
        }
        if (temp == null && feels == null && hum == null
                && windMs == null && id == null)
            return p; // error/empty payload: no parts
        p.put("rain", rainText(desc, rain1h));
        // wind.speed is m/s in metric units; UV/AQI omitted unless
        // really fetched -- never invented.
        putCommon(p, temp, feels, hum,
                windMs == null ? null : windMs * 3.6, null);
        Map<String, Object> aq = root(aqJson);
        if (aq != null) {
            Object list = aq.get("list");
            if (list instanceof List && !((List<?>) list).isEmpty()
                    && ((List<?>) list).get(0) instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> first =
                        (Map<String, Object>) ((List<?>) list).get(0);
                int aqi = pm25ToUsAqi(
                        num(obj(first, "components"), "pm2_5"));
                if (aqi >= 0)
                    p.put("aqi", "AQI " + aqi + " "
                            + Broadcast.aqiWord(aqi));
            }
        }
        return reorder(p);
    }
    /** Same key order as Open-Meteo parts, so the structured cache
     *  and rebuildConditions behave identically for every provider. */
    private static LinkedHashMap<String, String> reorder(
            LinkedHashMap<String, String> p) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        for (String k : new String[]{"rain", "temp", "feels",
                "humidity", "aqi", "wind", "uv"})
            if (p.containsKey(k)) out.put(k, p.get(k));
        return out;
    }
    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US);
    }
}
