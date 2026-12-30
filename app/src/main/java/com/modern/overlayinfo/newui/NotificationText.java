package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Charging notification text (v1.6.6-beta): short collapsed title/text
 *  that fits without truncation, expanded lines each on their own row.
 *  Pure builder (JVM-testable). Honest values only: PD/charger-live
 *  parts are omitted when unavailable, never faked from battery-side
 *  data; ETA omitted when unknown (no "Full --"). */
final class NotificationText {
    static final class Result {
        final String title, collapsed;
        final List<String> lines;
        Result(String title, String collapsed, List<String> lines) {
            this.title = title; this.collapsed = collapsed; this.lines = lines;
        }
        String bigText() {
            StringBuilder sb = new StringBuilder();
            for (String l : lines) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(l);
            }
            return sb.toString();
        }
        /** Dedupe key: any visible change reposts, identical does not. */
        String key() { return title + "|" + collapsed + "|" + bigText(); }
    }

    /** pd: Precise pd_protocol value ("PD PPS 8.67V 1.24A · 11W",
     *  "Charger max …", "No PD", or ""). chargerLive: "8.67V-1.24A · 11W"
     *  or "". etaFullMin < 0 = unknown. */
    static Result charging(int pct, String plugName, String pd,
                           String chargerLive, double battV, double battA,
                           double battW, double tempC, long etaFullMin,
                           long sessionMah, double sessionWh) {
        return charging(pct, plugName, pd, chargerLive, battV, battA, battW,
                tempC, etaFullMin, sessionMah, sessionWh, "", "", "", "");
    }
    /** adapterName/adapterId/adapterMax/sessionStarted: honest values
     *  only, empty = line omitted (never guessed). adapterMax is max
     *  AVAILABLE now (negotiated ceiling), not nameplate total. */
    static Result charging(int pct, String plugName, String pd,
                           String chargerLive, double battV, double battA,
                           double battW, double tempC, long etaFullMin,
                           long sessionMah, double sessionWh,
                           String adapterName, String adapterId,
                           String adapterMax, String sessionStarted) {
        String title = pct + "% · Charging · "
                + Battery.trim(Math.abs(battW), 1) + "W";
        String temp = Battery.trim(tempC, 0) + "°C";
        boolean hasPd = pd != null && pd.startsWith("PD");
        boolean hasLive = chargerLive != null && !chargerLive.isEmpty();
        String liveFmt = hasLive ? chargerLive.replace("V-", "V · ") : "";

        String collapsed;
        if (hasPd) collapsed = pd + " · " + temp;
        else if (hasLive) collapsed = "Charger live " + liveFmt + " · " + temp;
        else collapsed = "Battery " + Battery.trim(battV, 2) + "V · "
                + Battery.trim(Math.abs(battA), 2) + "A · "
                + Battery.trim(Math.abs(battW), 1) + "W · " + temp;
        // v1.9.6: adapter max AVAILABLE also in collapsed view
        // (was expanded-only). Compact "Max 45W" from the honest
        // "45W (9V 5A)" value; omitted entirely when unknown.
        String maxShort = adapterMaxShort(adapterMax);
        if (!maxShort.isEmpty()) collapsed += " · Max " + maxShort;

        List<String> lines = new ArrayList<>();
        String charger = "Charger: " + plugName;
        if (hasPd) {
            // "PD PPS 8.67V…" -> protocol words only; values on next line.
            String[] w = pd.split("\\s+");
            charger += " · " + w[0] + (w.length > 1 && !w[1].matches(".*\\d.*")
                    ? " " + w[1] : "");
        } else if (pd != null && pd.startsWith("Charger max")) {
            charger += " · " + pd; // honest max, labelled max
        }
        if (adapterName != null && !adapterName.isEmpty())
            lines.add("Adapter: " + adapterName);
        else if (adapterId != null && !adapterId.isEmpty())
            lines.add("Adapter ID: " + adapterId);
        lines.add(charger);
        if (adapterMax != null && !adapterMax.isEmpty())
            lines.add("Adapter max available: " + adapterMax);
        if (hasLive) lines.add("Charger live: " + liveFmt);
        lines.add("Battery: " + Battery.trim(battV, 2) + "V · "
                + Battery.trim(Math.abs(battA), 2) + "A · "
                + Battery.trim(Math.abs(battW), 1) + "W");
        String tempLine = "Temp " + temp;
        if (etaFullMin >= 0 && pct < 100)
            tempLine += " · Full in " + Battery.duration(etaFullMin);
        lines.add(tempLine);
        String sess = String.format(Locale.US, "Session +%d mAh · %s Wh",
                Math.max(0, sessionMah), Battery.trim(sessionWh, 1));
        if (sessionStarted != null && !sessionStarted.isEmpty())
            sess += " · Started " + sessionStarted;
        lines.add(sess);
        return new Result(title, collapsed, lines);
    }
    /** "45W (9V 5A)" -> "45W"; anything else honest/non-empty is
     *  returned trimmed as-is; empty/null -> "". Never invented. */
    static String adapterMaxShort(String adapterMax) {
        if (adapterMax == null) return "";
        String t = adapterMax.trim();
        if (t.isEmpty()) return "";
        int sp = t.indexOf(' ');
        String first = sp > 0 ? t.substring(0, sp) : t;
        return first.endsWith("W") ? first : t;
    }
    /** Lock-screen visibility by mode type (v1.9.6): Normal mode
     *  hides the notification on the lock screen entirely
     *  (VISIBILITY_SECRET = 0, still in shade after unlock);
     *  every other mode shows normally (VISIBILITY_PUBLIC = 1).
     *  Pure ints so JVM tests need no Android runtime. */
    static int lockScreenVisibility(String modeType) {
        return "normal".equals(modeType) ? 0 : 1;
    }
    /** Next/previous mode index with wrap-around; -1 if no modes.
     *  Unknown current index starts from the first mode. */
    static int cycleModeIndex(int current, int count, int dir) {
        if (count <= 0) return -1;
        if (current < 0 || current >= count) return dir < 0 ? count - 1 : 0;
        return ((current + (dir < 0 ? -1 : 1)) % count + count) % count;
    }
    private NotificationText() {}
}
