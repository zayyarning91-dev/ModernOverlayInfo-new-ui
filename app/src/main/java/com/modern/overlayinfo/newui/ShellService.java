package com.modern.overlayinfo.newui;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;
import java.io.*;

/** Shizuku UserService: instantiated by Shizuku in a shell-uid process.
 *  Manual Binder (no AIDL): transact returns one fixed diagnostics
 *  script output. No arbitrary commands are accepted from the client;
 *  the only client inputs are a needs mask, a battery-max flag and
 *  strictly validated thermal zone paths (see script()). */
public class ShellService extends Binder {
    static final String DESCRIPTOR = "com.modern.overlayinfo.newui.IShellService";
    static final int CODE_READ = 1;
    static final int CODE_DIAG = 2; // deep diagnostics, tap/refresh only
    static final int CODE_READ_MASK = 3; // light, needs-based (v1.6.4)
    static final int CODE_DESTROY = 16777115; // Shizuku destroy transaction

    // Needs mask (v1.6.4 fast root reading): light periodic fetch reads
    // ONLY the categories whose precise labels are displayed.
    static final int NEED_CHARGER = 1;  // pd_protocol + charger_live
    static final int NEED_THERMAL = 2;  // cpu/gpu/skin temps
    static final int NEED_GPU = 4;      // gpu busy/freq
    static final int NEED_FPS = 8;      // fps/frametime/1% low
    static final int NEED_HOTTEST = 16; // hottest zone: full thermal scan
    static final int NEED_ALL = NEED_CHARGER | NEED_THERMAL | NEED_GPU
            | NEED_FPS | NEED_HOTTEST;
    static final long LIGHT_TIMEOUT_MS = 5000;
    static final long DEEP_TIMEOUT_MS = 35000;

    public ShellService() { attachInterface(null, DESCRIPTOR); }

    /** Pure caller check (Phase 3 / audit finding 31). Read codes
     *  are only ever called by our own app process (an application
     *  uid, any user). CODE_DESTROY is sent by the Shizuku server
     *  (shell uid 2000, or root uid 0 when Shizuku runs as root)
     *  on unbind, or by the app itself. Anything else holding a
     *  leaked binder gets nothing: no shell reads, no exit. */
    static boolean allowedCaller(int code, int uid) {
        boolean appUid = uid >= 0 && uid % 100000 >= 10000;
        if (code == CODE_DESTROY)
            return uid == 0 || uid == 2000 || appUid;
        if (code == CODE_READ || code == CODE_DIAG
                || code == CODE_READ_MASK)
            return appUid;
        return false;
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code != CODE_DESTROY && code != CODE_READ
                && code != CODE_DIAG && code != CODE_READ_MASK)
            return super.onTransact(code, data, reply, flags);
        // Verify caller + interface token BEFORE acting on any
        // code, including CODE_DESTROY (previously destroy exited
        // with no checks at all).
        if (!allowedCaller(code, Binder.getCallingUid()))
            throw new SecurityException("caller uid not allowed");
        data.enforceInterface(DESCRIPTOR);
        if (code == CODE_DESTROY) { System.exit(0); return true; }
        int mask = NEED_ALL; boolean batt = true; String zones = "";
        if (code == CODE_READ_MASK) {
            mask = data.readInt() & NEED_ALL;
            batt = data.readInt() != 0;
            zones = data.readString();
        }
        String out;
        try { out = run(code == CODE_DIAG, mask, batt, zones); }
        catch (Throwable t) { out = "@@ERROR@@ " + t; }
        reply.writeNoException();
        reply.writeString(out);
        return true;
    }

    /** Fixed read-only script shared by Shizuku shell and root (su).
     *  No client-supplied command text ever reaches a shell. */
    static String script(boolean deep) {
        return script(deep, NEED_ALL, true, "");
    }

    /** Needs-based light script (v1.6.4). Audit of the old light script
     *  (owner fetch: 32408ms): every power_supply node was read TWICE
     *  (symlink + resolved), 27 keys + pattern glob per node, each value
     *  via `cat|tr` (2 forks), 73 thermal zones x2 cat, plus dumpsys
     *  battery + dumpsys usb + dumpsys activity + dumpsys gfxinfo
     *  framestats on EVERY fetch. Now: only displayed categories,
     *  direct known keys, shell-builtin `read` (no cat/tr forks), no
     *  resolved duplicate, no pattern glob, dumpsys usb/activity/
     *  gfxinfo only for FPS/deep, dumpsys battery (charger max) only
     *  when the caller\'s 30s cache is stale, thermal direct known
     *  zone paths after the first full scan (hottest still scans).
     *  Deep (diagnostic tap only) keeps the full exploration. */
    static String script(boolean deep, int mask, boolean includeBatt,
                         String zoneCsv) {
        if (deep) mask = NEED_ALL;
        StringBuilder sb = new StringBuilder();
        sb.append("tm(){ read u _ </proc/uptime; echo \"TM $1 $u\"; }; tm start; ");
        sb.append("echo @@ID@@; id; ");
        if ((mask & NEED_CHARGER) != 0) sb.append(CHARGER);
        if ((mask & NEED_THERMAL) != 0) sb.append(thermalScript(
                (mask & NEED_HOTTEST) != 0 ? "" : validZones(zoneCsv)));
        if ((mask & NEED_GPU) != 0) sb.append(GPU);
        if ((mask & NEED_CHARGER) != 0 && (deep || includeBatt))
            sb.append(BATTERY);
        if (deep) sb.append(USB);
        if ((mask & NEED_FPS) != 0) sb.append(FRAME);
        sb.append("tm end; ");
        if (deep) sb.append(DEEP);
        sb.append("echo @@END@@");
        return sb.toString();
    }

    /** Only exact thermal zone paths may reach the shell. */
    static String validZones(String csv) {
        if (csv == null || csv.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String z : csv.split(",")) {
            z = z.trim();
            if (z.matches("/sys/class/thermal/thermal_zone[0-9]{1,3}")) {
                if (out.length() > 0) out.append(' ');
                out.append(z);
            }
        }
        return out.toString();
    }

    private static String thermalScript(String zones) {
        String loop = zones.isEmpty()
                ? "for d in /sys/class/thermal/thermal_zone*; do "
                : "for d in " + zones + "; do ";
        return "echo @@THERMAL@@; " + loop
            + "t=; v=; "
            + "if [ -f \"$d/type\" ]; then IFS= read -r t < \"$d/type\" 2>/dev/null; fi; "
            + "if [ -f \"$d/temp\" ]; then IFS= read -r v < \"$d/temp\" 2>/dev/null; fi; "
            + "if [ -n \"$t\" ] && [ -n \"$v\" ]; then echo \"TH ${d##*/} $t $v\"; fi; done; "
            + "tm thermal; ";
    }

    private static String run(boolean deep, int mask, boolean batt,
                              String zones) throws Exception {
        Process p = new ProcessBuilder("/system/bin/sh", "-c",
                script(deep, mask, batt, zones))
                .redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        long timeout = deep ? 30000 : LIGHT_TIMEOUT_MS;
        java.util.concurrent.ScheduledFuture<?> watchdog =
                Exec.watchdog(() -> {
                    if (p.isAlive()) p.destroyForcibly();
                }, timeout);
        // Watchdog kill mid-read throws IOException: keep partial data
        // already read instead of losing it to @@ERROR@@ (matches
        // RootHelper.runSu).
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), "UTF-8"))) {
            char[] buf = new char[8192]; int n;
            long deadline = System.currentTimeMillis() + timeout;
            while ((n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() > 220000) { p.destroy(); break; }
                if (System.currentTimeMillis() > deadline) { p.destroy(); break; }
            }
        } catch (IOException ignored) { /* partial sb kept */ }
        try {
            if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (InterruptedException e) { p.destroyForcibly(); Thread.currentThread().interrupt(); }
        watchdog.cancel(false);
        return sb.toString();
    }

    // Charger keys the parser actually uses (PD evidence, contract,
    // strict live *_now pair). Deep still reads PS_KEYS + pattern files.
    private static final String CHARGER_KEYS =
        "type online present status voltage_now voltage_max current_now current_max "
        + "usb_type real_type charge_type pd_active usbpd_active pd_contract_active "
        + "pps_active pd_pps_active pd_voltage_max pd_current_max pd_voltage_now "
        + "pd_current_now contract_voltage contract_current negotiated_voltage "
        + "negotiated_current sink_voltage sink_current pps_voltage pps_current "
        + "apdo_voltage apdo_current max_charging_voltage max_charging_current "
        + "input_voltage_limit input_current_limit vbus_voltage vbus_current "
        + "input_voltage_now input_current_now charger_voltage charger_current "
        + "usb_voltage_now usb_current_now manufacturer model_name vendor product "
        + "vendor_id product_id charge_full charge_full_design cycle_count";
    private static final String CHARGER =
        "echo @@PS@@; "
        + "for d in /sys/class/power_supply/*; do [ -e \"$d\" ] || continue; n=${d##*/}; "
        + "for k in " + CHARGER_KEYS + "; do v=; "
        + "if [ -f \"$d/$k\" ]; then IFS= read -r v < \"$d/$k\" 2>/dev/null; fi; "
        + "if [ -n \"$v\" ]; then echo \"PS $n $k=$v\"; fi; done; done; "
        + "tm ps; echo @@TYPEC@@; "
        + "for d in /sys/class/typec/*; do [ -d \"$d\" ] || continue; n=${d##*/}; "
        + "for k in data_role power_role usb_power_delivery_revision pd_revision accessory_mode; do v=; "
        + "if [ -f \"$d/$k\" ]; then IFS= read -r v < \"$d/$k\" 2>/dev/null; fi; "
        + "if [ -n \"$v\" ]; then echo \"TC $n $k=$v\"; fi; done; done; "
        + "tm typec; ";
    private static final String GPU =
        "echo @@GPU@@; b=; f=; c=; b1=; b2=; "
        + "if [ -f /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage ]; then "
        + "IFS= read -r b < /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null; fi; "
        + "if [ -f /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq ]; then "
        + "IFS= read -r f < /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq 2>/dev/null; fi; "
        + "if [ -f /sys/class/kgsl/kgsl-3d0/gpu_clock ]; then "
        + "IFS= read -r c < /sys/class/kgsl/kgsl-3d0/gpu_clock 2>/dev/null; fi; "
        + "if [ -f /sys/class/kgsl/kgsl-3d0/gpubusy ]; then "
        + "read b1 b2 < /sys/class/kgsl/kgsl-3d0/gpubusy 2>/dev/null; fi; "
        + "echo \"GPU busy=$b freq=$f clock=$c busy2=${b1}_${b2}\"; tm gpu; ";
    // Charger max only; caller caches this section 30s (v1.6.4).
    private static final String BATTERY =
        "echo @@BATTERY@@; timeout 2 dumpsys battery 2>/dev/null | grep -iE "
        + "'AC powered|USB powered|Wireless powered|Max charging|mMaxCharging|charging voltage|charging current|status:|level:|voltage:|plugged|charge counter' | head -n 60; "
        + "tm battery; ";
    private static final String USB =
        "echo @@USB@@; timeout 3 dumpsys usb 2>/dev/null | grep -iE "
        + "'pd|pps|typec|power role|data role|sink|source|voltage|current|charging|port' "
        + "| grep -viE 'serial|imei|address|vendor|product|device name' | head -n 100; "
        + "tm usb; ";
    // FPS sources: gfxinfo framestats (HWUI frames) + SurfaceFlinger
    // --latency for the foreground layer (game/SurfaceView frames).
    // pkg is validated to [a-zA-Z0-9_.]+ before any use; the layer
    // name is passed as ONE quoted argument, never interpolated.
    private static final String FRAME =
        "echo @@FRAME@@; "
        + "pkg=$(timeout 1 dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|ResumedActivity' "
        + "| sed -n 's/.* \\([a-zA-Z0-9_.]*\\)\\/.*/\\1/p'); "
        + "case \"$pkg\" in *[!a-zA-Z0-9_.]*) pkg=;; esac; "
        + "echo \"PKG $pkg\"; "
        + "if [ -n \"$pkg\" ]; then "
        + "timeout 2 dumpsys gfxinfo \"$pkg\" framestats 2>/dev/null | tail -n 300; "
        + "echo @@SFLIST@@; "
        + "layers=$(timeout 2 dumpsys SurfaceFlinger --list 2>/dev/null | grep -F \"$pkg\" | head -n 20); "
        + "printf '%s\\n' \"$layers\"; "
        + "layer=$(printf '%s\\n' \"$layers\" | grep -m1 'SurfaceView'); "
        + "if [ -z \"$layer\" ]; then layer=$(printf '%s\\n' \"$layers\" | head -n 1); fi; "
        + "case \"$layer\" in *RequestedLayerState\\{*) layer=${layer#*RequestedLayerState\\{}; layer=${layer%%\\}*};; esac; "
        + "layer=$(printf '%s' \"$layer\" | sed 's/^ *//;s/ *$//'); "
        + "echo \"SFLAYER $layer\"; echo @@SFLAT@@; "
        + "if [ -n \"$layer\" ]; then timeout 2 dumpsys SurfaceFlinger --latency \"$layer\" 2>/dev/null | tail -n 140; fi; "
        + "fi; "
        + "tm frame; ";
    private static final String PS_KEYS =
        "type online present status health voltage_now voltage_max voltage_min "
        + "current_now current_max current_min input_current_limit input_voltage_limit "
        + "usb_type real_type charge_type charge_control_limit "
        + "charge_control_start_threshold charge_control_end_threshold "
        + "manufacturer model_name scope capacity temp technology cycle_count";
    // v1.5.5 deep diagnostics: ONLY on reading-test tap/Refresh (never
    // periodic). Shows sysfs errors (owner device: power_supply/typec
    // empty = blocked), batteryproperties, health HAL, charging props,
    // filtered services, recent PD/charger logcat, power dumpsys.
    // Sanitized: no serial/imei/mac/address lines.
    private static final String DEEP =
        "moi_deadline=$(( $(date +%s) + 25 )); "
        + "echo @@PSERR@@; ls -la /sys/class/power_supply 2>&1 | head -n 40; "
        + "ls -la /sys/class/typec 2>&1 | head -n 20; "
        + "ls /sys/class/usbpd 2>&1 | head -n 20; "
        // Per-node listing + every known/pattern key cat individually
        // WITH errors (glob cat hid which node/key is blocked/missing).
        + "echo @@NODES@@; "
        + "for d in /sys/class/power_supply/* /sys/class/usbpd/* /sys/class/qcom-battery/*; do "
        + "[ $(date +%s) -gt $moi_deadline ] && break; "
        + "[ -e \"$d\" ] || continue; n=${d##*/}; "
        + "case \"$d\" in */usbpd/*) n=\"usbpd-$n\";; */qcom-battery/*) n=\"qcom-$n\";; esac; "
        + "echo \"NODE $n path=$d\"; r=$(readlink -f \"$d\" 2>&1); "
        + "echo \"NODE $n resolved=$r\"; echo \"-- ls $d/ --\"; ls -la \"$d\"/ 2>&1 | head -n 80; "
        + "echo \"-- ls resolved/ --\"; ls -la \"$r\"/ 2>&1 | head -n 80; "
        + "for k in " + PS_KEYS + "; do "
        + "echo \"NODE $n $k=$(cat \"$d/$k\" 2>&1 | tr '\\n' ' ' | head -c 300)\"; done; "
        + "for f in $d/*; do [ -e \"$f\" ] || continue; k=${f##*/}; "
        + "case \"$k\" in *pd*|*pps*|*apdo*|*usb*|*charg*|*volt*|*curr*|*online*|*type*) "
        + "echo \"NODE $n $k=$(cat \"$f\" 2>&1 | tr '\\n' ' ' | head -c 300)\";; esac; done; done; "
        + "echo @@BATTPROP@@; o=$(timeout 4 dumpsys batteryproperties 2>&1 | grep -viE 'serial|imei|mac|address' | head -n 80); "
        + "if [ -n \"$o\" ]; then echo \"$o\"; else echo \"(batteryproperties: empty/no output)\"; fi; "
        + "echo @@HEALTH@@; o=$(timeout 4 dumpsys android.hardware.health.IHealth/default 2>&1 | head -n 80); "
        + "if [ -n \"$o\" ]; then echo \"$o\"; else echo \"(IHealth/default: empty/no output)\"; fi; "
        + "timeout 4 dumpsys health 2>&1 | head -n 20; "
        + "echo @@USBHAL@@; o=$(timeout 4 dumpsys android.hardware.usb.IUsb/default 2>&1 | head -n 80); "
        + "if [ -n \"$o\" ]; then echo \"$o\"; else echo \"(IUsb/default: empty/no output)\"; fi; "
        + "echo @@PROPS@@; timeout 4 getprop 2>&1 | grep -iE 'charg|\\.pd|pps|usb|battery|power' "
        + "| grep -viE 'serial|imei|mac|address|fingerprint' | head -n 80; "
        + "echo @@SERVICES@@; timeout 4 service list 2>&1 | grep -iE 'health|battery|usb|power' | head -n 60; "
        + "echo @@LOGCAT@@; timeout 6 logcat -b kernel,main,system -d -t 1000 2>&1 "
        + "| grep -iE 'BATTERY_CHG|ZTE_USB|oem_charger_type|PartnerType|TypeCPartner|UsbPartner|usbpd|pd contract|pps|apdo|negotiat|charger|charging' "
        + "| grep -viE 'serial|imei|mac|address' | tail -n 100; "
        + "echo @@VENDOR@@; for svc in ztepowercontroller powertracker VendorPowerManagerService nubia.system_healthy; do "
        + "echo \"-- dumpsys $svc --\"; o=$(timeout 4 dumpsys \"$svc\" 2>&1 | grep -viE 'serial|imei|mac|address' | head -n 60); "
        + "if [ -n \"$o\" ]; then echo \"$o\"; else echo \"(empty/no output)\"; fi; done; "
        + "echo @@POWER@@; timeout 4 dumpsys power 2>&1 | grep -iE 'plug|charg|battery|usb|ac ' | head -n 40; "
        + "timeout 3 cmd power help 2>&1 | head -n 5; "
        // Adapter identity/PDO deep read: ONLY deep (Charger Data page
        // open/refresh or diagnostics tap), never periodic background.
        + "echo @@ADAPTER@@; "
        // Passive only: read identity/PDO/protocol files the kernel
        // already exposes. NO simulation, NO probing, NO writes.
        + "for d in /sys/class/typec/* /sys/class/typec/*/identity "
        + "/sys/class/typec/*/partner /sys/class/typec/*/partner/identity "
        + "/sys/class/usbpd/* /sys/class/usbpd/*/identity "
        + "/sys/class/power_supply/*; do "
        + "[ $(date +%s) -gt $moi_deadline ] && break; "
        + "[ -e \"$d\" ] || continue; "
        + "for k in manufacturer model_name product product_name vendor vendor_name vendor_id product_id vid pid "
        + "usb_power_delivery_revision pd_revision source_capabilities sink_capabilities pdos pdo apdo "
        + "partner_identity identity protocol protocols qc_type charge_protocol; do "
        + "if [ -f \"$d/$k\" ]; then echo \"AD $d $k=$(cat \"$d/$k\" 2>&1 | tr '\\n' ' ' | head -c 400)\"; fi; done; "
        + "for f in $d/*pdo* $d/*apdo* $d/*capabilit* $d/*protocol* $d/*pps* $d/*qc* $d/identity/* $d/partner/*; do "
        + "[ -f \"$f\" ] || continue; "
        + "echo \"AD $f=$(cat \"$f\" 2>&1 | tr '\\n' ' ' | head -c 400)\"; done; done; "
        + "ls -la /sys/class/typec 2>&1 | head -n 30; ";
}
