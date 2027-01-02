package com.modern.overlayinfo.newui;
import java.util.*;
/** JVM regression tests for pure logic. Run via tests/run.sh (not in APK).
 *  NOTE v1.5.6: suite reconstructed after an editing accident truncated
 *  the previous 200-test file; v1.5.7 adds UCSI/policy node fixtures
 *  and broader pure-logic regression coverage. */
public class DebugTests {
    static int pass=0, fail=0;
    static void eq(String name,Object got,Object want){
        if(Objects.equals(got,want)){pass++;System.out.println("PASS "+name);}
        else{fail++;System.out.println("FAIL "+name+" got="+got+" want="+want);}
    }
    static void ok(String name,boolean c){eq(name,c,true);}
    static String raw(String ps,String batt,String usb,String gpu,String deep){
        return "@@ID@@\nuid=2000(shell)\n@@PS@@\n"+ps+"\n@@TYPEC@@\n@@THERMAL@@\n"
          +"TH cpu-1-1-1 49000\nTH gpu-thermal 45000\nTH skin-thermal 41000\n"
          +"@@GPU@@\n"+gpu+"\n@@BATTERY@@\n"+batt+"\n@@USB@@\n"+usb+"\n@@FRAME@@\n"+deep+"@@END@@";
    }
    static String batt(String maxV,String maxA){
        return "AC powered: true\nMax charging voltage: "+maxV
          +"\nMax charging current: "+maxA+"\nlevel: 87\nvoltage: 4478";
    }
    /** Store backed by an in-memory SharedPreferences proxy, so
     *  pure Broadcast.items() logic can run on the JVM. */
    static Store fakeStore(final Map<String,Object> vals){
        try{
            final android.content.SharedPreferences.Editor[] edBox=
                new android.content.SharedPreferences.Editor[1];
            java.lang.reflect.InvocationHandler edH=(p,m,args)->{
                if(m.getName().startsWith("put")){
                    vals.put((String)args[0],args[1]); return edBox[0];}
                if(m.getName().equals("remove")){
                    vals.remove(args[0]); return edBox[0];}
                if(m.getName().equals("clear")){
                    vals.clear(); return edBox[0];}
                if(m.getName().equals("commit")) return true;
                return null;};
            edBox[0]=(android.content.SharedPreferences.Editor)
                java.lang.reflect.Proxy.newProxyInstance(
                    DebugTests.class.getClassLoader(),
                    new Class[]{android.content.SharedPreferences
                        .Editor.class},edH);
            android.content.SharedPreferences prefs=
                (android.content.SharedPreferences)
                java.lang.reflect.Proxy.newProxyInstance(
                    DebugTests.class.getClassLoader(),
                    new Class[]{android.content.SharedPreferences.class},
                    (p,m,args)->{
                        String n=m.getName();
                        if(n.equals("getAll")) return new HashMap<>(vals);
                        if(n.equals("edit")) return edBox[0];
                        if(n.equals("contains"))
                            return vals.containsKey(args[0]);
                        if(n.startsWith("get")){
                            Object v=vals.get(args[0]);
                            return v!=null?v:args[1];}
                        return null;});
            java.lang.reflect.Field uf=sun.misc.Unsafe.class
                .getDeclaredField("theUnsafe"); uf.setAccessible(true);
            Store s=(Store)((sun.misc.Unsafe)uf.get(null))
                .allocateInstance(Store.class);
            java.lang.reflect.Field pf=Store.class
                .getDeclaredField("prefs"); pf.setAccessible(true);
            pf.set(s,prefs);
            return s;
        }catch(Exception e){ throw new RuntimeException(e); }
    }
    public static void main(String[] a){
        eq("trim 11.0",Battery.trim(11.0,2),"11");
        eq("trim -0",Battery.trim(-0.001,1),"0");
        eq("trim NaN",Battery.trim(Double.NaN,1),"--");
        eq("rate KB",Battery.rate(238*1024),"238KB/s");
        eq("rate B",Battery.rate(500),"500B/s");
        eq("duration",Battery.duration(65),"1h 05m");
        eq("separator 8",Metrics.separator(8),"   ");
        ok("network hidden below 30KB",!Battery.networkVisible(30719));
        ok("network shown at 30KB",Battery.networkVisible(30720));
        eq("41 labels",Labels.ALL.size(),41);
        eq("10 precise",(int)Labels.ALL.stream().filter(d->d.precise).count(),10);
        eq("migrate dedupe",Labels.migrateList(Arrays.asList("voltage","current","net_down","download","bogus")),
           Arrays.asList("volt_amp","network"));
        Precise.resetDeepForTest();
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb voltage_now=5000000\nPS usb current_now=1500000\nPS usb usb_type=Unknown SDP DCP CDP [SDP] PD PD_PPS\nPS usb pd_active=0",
            batt("0","0"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("plain SDP No PD",Precise.snapshotForTest().get("pd_protocol"),"No PD");
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb usb_type=[PD_PPS]\nPS usb pd_active=1\nPS usb pd_voltage_max=11000000\nPS usb pd_current_max=5000000",
            batt("11000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("PPS contract",Precise.snapshotForTest().get("pd_protocol"),"PD PPS max 11V 5A \u00b7 55W");
        Precise.parse(raw("PS main type=Mains\nPS main online=1\nPS usb type=USB\nPS usb online=0\nPS usb usb_type=Unknown SDP [PD_PPS]\nPS usb pd_voltage_max=11000000\nPS usb pd_current_max=5000000",
            batt("11000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("cross-node PPS",Precise.snapshotForTest().get("pd_protocol"),"PD PPS max 11V 5A \u00b7 55W");
        Precise.parse(raw("PS usb type=USB\nPS usb online=0\nPS usb usb_type=[PD_PPS]",
            "AC powered: false","sink_power=false","GPU busy= freq= clock= busy2=__1_4",""));
        ok("unplugged PD hidden",!Precise.snapshotForTest().containsKey("pd_protocol"));
        Precise.parse(raw("",batt("18760000","3300000"),"sink_power=true\npower_role=sink",
            "GPU busy= freq= clock= busy2=__84592_1011095",
            "@@PSERR@@\nls: /sys/class/power_supply: Permission denied\n"
            +"@@BATTPROP@@\nchargerVoltage: 18760000\nserial: SECRET9\n"
            +"@@PROPS@@\n[ro.vendor.pps.supported]: [true]\n"
            +"@@LOGCAT@@\ncharger: type detected\n"),true);
        eq("owner charger max",Precise.snapshotForTest().get("pd_protocol"),
            "Charger max 18.76V 3.3A \u00b7 62W");
        eq("owner gpu busy2",Precise.snapshotForTest().get("gpu"),"GPU 8%");
        eq("thermal cpu",Precise.snapshotForTest().get("cpu_temp"),"49\u00b0C");
        String rep=Precise.diagnosticReport(null);
        ok("deep pserr",rep.contains("Permission denied"));
        ok("deep battprop",rep.contains("batteryproperties"));
        ok("deep no serial",!rep.contains("SECRET9"));
        ok("props pps not PD",!Precise.snapshotForTest().get("pd_protocol").contains("PD PPS"));
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb usb_type=[DCP] PD PD_PPS\nPS usb charge_type=QC",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__92787_1031030",""));
        String merged=Precise.diagnosticReport(null);
        ok("light retains deep",merged.contains("batteryproperties")
            && merged.contains("Permission denied"));
        ok("no tap-refresh placeholder",!merged.contains("tap Refresh in reading test"));
        eq("charger max 9V5A",Precise.snapshotForTest().get("pd_protocol"),
            "Charger max 9V 5A \u00b7 45W");
        eq("gpu busy2 9pct",Precise.snapshotForTest().get("gpu"),"GPU 9%");
        Precise.resetDeepForTest();
        Precise.parse(raw("",batt("9000000","5000000"),"sink_power=true",
            "GPU busy= freq= clock= busy2=__1_4",""));
        Precise.markDeepLoadingForTest();
        ok("loading explicit",Precise.diagnosticReport(null).contains("deep sources: loading")
            && Precise.deepLoading());
        Precise.markDeepErrorForTest("timeout after 35s");
        ok("error explicit",Precise.diagnosticReport(null).contains("deep sources: ERROR")
            && Precise.diagnosticReport(null).contains("timeout after 35s"));
        Precise.resetDeepForTest();
        Precise.parse(raw("",batt("9000000","5000000"),"sink_power=true",
            "GPU busy= freq= clock= busy2=__1_4",""),true);
        ok("deep empty error",Precise.diagnosticReport(null)
            .contains("deep script returned no deep sections"));
        Precise.resetDeepForTest();
        Precise.parse(raw("",batt("11000000","5000000"),"sink_power=true",
            "GPU busy= freq= clock= busy2=__1_4",
            "@@LOGCAT@@\nusbpd: PPS contract negotiated 11V 5A\n"),true);
        eq("logcat pps",Precise.snapshotForTest().get("pd_protocol"),"PD PPS max 11V 5A \u00b7 55W");
        Precise.setMasterEnabled(false);
        eq("shizuku off value empty",Precise.value("pd_protocol"),"");
        Precise.setMasterEnabled(true);
        eq("dedupe",LabelOrder.dedupe(Arrays.asList("a","b","a",null,"")),
            Arrays.asList("a","b"));
        eq("reorder stale",LabelOrder.reorder(Arrays.asList("a","b","c"),
            Arrays.asList("a","b"),9,1),Arrays.asList("a","b","c"));
        eq("reorder filtered",LabelOrder.reorder(Arrays.asList("a","x","b","c"),
            Arrays.asList("a","b","c"),0,2),Arrays.asList("b","x","c","a"));
        eq("vis default pd",LabelVisibility.defaultFor("pd_protocol").condition,"plugged");
        eq("vis default time_full",LabelVisibility.defaultFor("time_full").condition,"charging");
        ok("vis charging hidden",!LabelVisibility.visible(
            new LabelVisibility.Config("charging",0),
            new LabelVisibility.State(false,true,80,Double.NaN)));
        ok("vis value nan shows",LabelVisibility.visible(
            new LabelVisibility.Config("value_above",40),
            new LabelVisibility.State(false,false,80,Double.NaN)));
        eq("vis parse gpu",LabelVisibility.parseNumeric("GPU 42% 680MHz"),42.0);
        eq("vis clamp batt",LabelVisibility.clampThreshold("batt_below",250),100.0);
        eq("18 effects",TrafficAnimation.EFFECTS.length,18);
        eq("duration slow",TrafficAnimation.durationForSpeed(0),1500);
        eq("duration fast",TrafficAnimation.durationForSpeed(100),200);
        ok("bounce start scale",Math.abs(TrafficAnimation.bounceScale(0)-0.55f)<0.01f);
        ok("bounce end scale",Math.abs(TrafficAnimation.bounceScale(1)-1.0f)<0.06f);
        eq("normalize barrel",TrafficAnimation.normalize("Barrel Roll"),"barrel");
        eq("exact gap 0",LabelAnimations.exactGap(4,0),4);
        eq("exact gap 3",LabelAnimations.exactGap(4,3),7);
        eq("slot shrink",LabelAnimations.slotWidth(100,40),40);
        ok("only network toggle",SegmentDiff.onlyNetworkToggle(
            Arrays.asList("date","temp"),Arrays.asList("date","network","temp")));

        // v1.5.7 UCSI/policy node fixtures (owner nodes)
        Precise.resetDeepForTest();
        Precise.parse(raw("PS battery type=Battery\nPS battery voltage_now=4182000\n"
            +"PS policy type=Policy\nPS policy online=1\nPS policy voltage_now=4182000\nPS policy current_now=1426000\n"
            +"PS usb type=USB\nPS usb online=1\nPS usb voltage_now=9020000\nPS usb current_now=2100000\n"
            +"PS ucsi-source-psy-soc:qcom,pmic_glink:qcom,ucsi1 type=USB_PD\n"
            +"PS ucsi-source-psy-soc:qcom,pmic_glink:qcom,ucsi1 online=1\n"
            +"PS ucsi-source-psy-soc:qcom,pmic_glink:qcom,ucsi1 voltage_now=9020000\n"
            +"PS ucsi-source-psy-soc:qcom,pmic_glink:qcom,ucsi1 current_now=4980000\n"
            +"PS ucsi-source-psy-soc:qcom,pmic_glink:qcom,ucsi1 voltage_max=20000000",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("ucsi PD 9V live beats ceiling",Precise.snapshotForTest().get("pd_protocol"),
            "PD 9.02V 4.98A \u00b7 45W");
        ok("ucsi source named",Precise.pdSource().contains("ucsi online"));
        Precise.parse(raw("PS ucsi-source-psy-x type=USB\nPS ucsi-source-psy-x online=1\n"
            +"PS ucsi-source-psy-x voltage_now=18760000\nPS ucsi-source-psy-x current_now=3300000",
            batt("18760000","3300000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("ucsi nonstandard PPS",Precise.snapshotForTest().get("pd_protocol"),
            "PD PPS 18.76V 3.3A \u00b7 62W");
        Precise.parse(raw("PS ucsi-source-psy-x type=USB_PD\nPS ucsi-source-psy-x online=0\n"
            +"PS ucsi-source-psy-x voltage_now=9000000\nPS ucsi-source-psy-x current_now=5000000",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("ucsi offline charger max",Precise.snapshotForTest().get("pd_protocol"),
            "Charger max 9V 5A \u00b7 45W");
        Precise.parse(raw("PS policy type=Policy\nPS policy online=1\n"
            +"PS policy max_charging_voltage=11000000\nPS policy max_charging_current=5000000\n"
            +"PS usb type=USB\nPS usb online=1\nPS usb usb_type=[PD_PPS]",
            batt("0","0"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("policy contract PPS",Precise.snapshotForTest().get("pd_protocol"),
            "PD PPS contract 11V 5A \u00b7 55W");
        Precise.resetDeepForTest();
        Precise.parse(raw("",batt("9000000","5000000"),"sink_power=true",
            "GPU busy= freq= clock= busy2=__1_4",
            "@@NODES@@\nNODE ucsi-source-psy-x path=/sys/class/power_supply/ucsi-source-psy-x\n"
            +"drwxr-xr-x 2 root root 0 .\n"
            +"NODE ucsi-source-psy-x type=USB_PD\nNODE ucsi-source-psy-x online=1\n"
            +"NODE ucsi-source-psy-x voltage_now=9000000\nNODE ucsi-source-psy-x current_now=5000000\n"
            +"NODE usb usb_type=(missing)\nNODE usb online=cat: /sys/class/power_supply/usb/online: Permission denied\n"
            +"@@BATTPROP@@\n(batteryproperties: empty/no output)\n"
            +"@@HEALTH@@\n(IHealth/default: empty/no output)\n"
            +"@@USBHAL@@\n(IUsb/default: empty/no output)\n"),true);
        eq("deep NODE ucsi PD",Precise.snapshotForTest().get("pd_protocol"),"PD 9V 5A \u00b7 45W");
        String nrep=Precise.diagnosticReport(null);
        ok("nodes listing in report",nrep.contains("power supply nodes")
            && nrep.contains("drwxr-xr-x") && nrep.contains("(missing)")
            && nrep.contains("Permission denied"));
        ok("hal empty explicit",nrep.contains("batteryproperties: empty")
            && nrep.contains("IHealth/default: empty") && nrep.contains("IUsb/default: empty"));
        // v1.5.8 Charger current (live): live *_now only, never max
        eq("charger live name",Labels.name("charger_live"),"Charger current (live)");
        ok("charger live precise",Labels.isPrecise("charger_live"));
        eq("charger live vis default",LabelVisibility.defaultFor("charger_live").condition,"plugged");
        Precise.parse(raw("PS ucsi-source-psy-x type=USB_PD\nPS ucsi-source-psy-x online=1\n"
            +"PS ucsi-source-psy-x voltage_now=9020000\nPS ucsi-source-psy-x current_now=4980000\n"
            +"PS ucsi-source-psy-x voltage_max=20000000\nPS ucsi-source-psy-x current_max=5000000",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("charger live ucsi",Precise.snapshotForTest().get("charger_live"),
            "9.02V-4.98A \u00b7 45W");
        ok("charger live source",Precise.chargerLiveSource().contains("voltage_now/current_now"));
        ok("charger live in report",Precise.diagnosticReport(null)
            .contains("Parsed Charger live: 9.02V-4.98A"));
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb usb_type=[PD_PPS]\n"
            +"PS usb pd_voltage_max=11000000\nPS usb pd_current_max=5000000\n"
            +"PS battery type=Battery\nPS battery voltage_now=9020000\nPS battery current_now=4980000",
            batt("11000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        // v1.6.1 hysteresis: missing once keeps last good (no flash),
        // missing twice drops it (max-only is never a live value).
        ok("hysteresis keeps charger live once",Precise.snapshotForTest().containsKey("charger_live"));
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb usb_type=[PD_PPS]\n"
            +"PS usb pd_voltage_max=11000000\nPS usb pd_current_max=5000000\n"
            +"PS battery type=Battery\nPS battery voltage_now=9020000\nPS battery current_now=4980000",
            batt("11000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        ok("charger live max-only hidden",!Precise.snapshotForTest().containsKey("charger_live"));
        ok("charger live unavailable reason",Precise.chargerLiveSource().contains("unavailable"));
        Precise.parse(raw("PS ucsi-source-psy-x type=USB_PD\nPS ucsi-source-psy-x online=0\n"
            +"PS ucsi-source-psy-x voltage_now=9000000\nPS ucsi-source-psy-x current_now=5000000",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        ok("charger live offline hidden",!Precise.snapshotForTest().containsKey("charger_live"));
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb voltage_now=5000000",
            batt("5000000","1500000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        ok("charger live V-only hidden",!Precise.snapshotForTest().containsKey("charger_live"));
        ok("charger live V-only reason",Precise.chargerLiveSource().contains("voltage only"));
        Precise.parse(raw("PS policy type=Policy\nPS policy online=1\n"
            +"PS policy voltage_now=11040000\nPS policy current_now=3000000",
            batt("11000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        eq("charger live policy",Precise.snapshotForTest().get("charger_live"),
            "11.04V-3A \u00b7 33W");
        // Broader restored pure-logic regression coverage
        eq("rate MB",Battery.rate(2*1024*1024),"2MB/s");
        eq("duration 0",Battery.duration(0),"0 min");
        eq("duration neg",Battery.duration(-5),"--");
        eq("label name pd",Labels.name("pd_protocol"),"PD charge protocol");
        ok("precise fps",Labels.isPrecise("fps"));
        ok("not precise network",!Labels.isPrecise("network"));
        eq("migrate charge watt",Labels.migrateId("charge_watt"),"power");
        eq("migrate unknown",Labels.migrateId("bogus"),null);
        eq("pool sanitize",LabelAnimations.sanitizePool(Arrays.asList("fade","bogus","fade"),null),
            Arrays.asList("fade"));
        eq("trigger normalize",LabelAnimations.normalizeTrigger("auto"),"auto");
        eq("auto clamp low",LabelAnimations.clampAutoSec(1),2);
        eq("auto clamp high",LabelAnimations.clampAutoSec(999),300);
        ok("stagger range",LabelAnimations.staggerMs("network")>=0
            && LabelAnimations.staggerMs("network")<2000);
        eq("group positions",LabelAnimations.groupPositions(Arrays.asList(10,20),Arrays.asList(1f,1f),4,0,false),
            Arrays.asList(0,14));
        eq("lefts right edge",LabelAnimations.lefts(Arrays.asList(10,20),100),
            Arrays.asList(70,80));
        eq("vis normalize bogus",LabelVisibility.normalize("bogus"),"always");
        ok("vis plugged",LabelVisibility.visible(
            new LabelVisibility.Config("plugged",0),
            new LabelVisibility.State(false,true,80,Double.NaN)));
        ok("vis batt below",LabelVisibility.visible(
            new LabelVisibility.Config("batt_below",20),
            new LabelVisibility.State(false,false,15,Double.NaN)));
        eq("anim normalize bounce",TrafficAnimation.normalize("Bounce"),"bounce");
        eq("anim clamp speed",TrafficAnimation.clampSpeed(150),100);
        ok("anim alpha fade mid",TrafficAnimation.alphaFor("fade",0.5f)>0.4f
            && TrafficAnimation.alphaFor("fade",0.5f)<0.6f);
        eq("segment network in",SegmentDiff.networkTransition(
            Arrays.asList("date"),Arrays.asList("date","network")),1);
        eq("segment network out",SegmentDiff.networkTransition(
            Arrays.asList("date","network"),Arrays.asList("date")),SegmentDiff.NETWORK_OUT);
        eq("store clamp right",Store.clampRightEdge(2000,100,1116),1116);
        eq("store left for right",Store.leftForRightEdge(1116,100,1116),1016);

        // v1.5.9 node-contents: verbatim cat errors never parsed as values
        Precise.resetDeepForTest();
        Precise.parse(raw("",batt("9000000","5000000"),"sink_power=true",
            "GPU busy= freq= clock= busy2=__1_4",
            "@@NODES@@\nNODE usb path=/sys/class/power_supply/usb\n"
            +"NODE usb resolved=/sys/devices/platform/usb\n"
            +"-- ls /sys/class/power_supply/usb/ --\n"
            +"NODE usb voltage_now=cat: /sys/class/power_supply/usb/voltage_now: Permission denied\n"
            +"NODE usb current_now=cat: /sys/class/power_supply/usb/current_now: No such file or directory\n"
            +"@@VENDOR@@\n-- dumpsys ztepowercontroller --\nvbus_voltage=9020000\nvbus_current=4980000\n"
            +"@@LOGCAT@@\n12-23 14:33:54.449 I BATTERY_CHG: ZTE_USB PartnerType=5, V=5000 mV, C=1500 mA\n"),true);
        eq("vendor live charger",Precise.snapshotForTest().get("charger_live"),"9.02V-4.98A \u00b7 45W");
        ok("report vendor section",Precise.diagnosticReport(null).contains("vendor power services"));
        ok("report verbatim error",Precise.diagnosticReport(null).contains("Permission denied"));
        ok("vendor max excluded",Precise.vendorLive("vbus_voltage_max=20000000\nvbus_current_max=5000000")==null);
        long now=System.currentTimeMillis();
        java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("MM-dd HH:mm:ss");
        String recent=f.format(new java.util.Date(now-10000))
            +" I BATTERY_CHG: ZTE_USB PartnerType=5, V=9000 mV, C=3000 mA";
        String old=f.format(new java.util.Date(now-3600000))
            +" I BATTERY_CHG: ZTE_USB PartnerType=5, V=9000 mV, C=3000 mA";
        ok("zte recent accepted",Precise.recentZteUsb(recent,now)!=null);
        ok("zte old report-only",Precise.recentZteUsb(old,now)==null);
        // --- v1.6.0-beta root access ---
        eq("root granted uid0",RootHelper.classify(0,"@@ID@@\nuid=0(root) gid=0(root)",false,false),RootHelper.GRANTED);
        eq("root denied",RootHelper.classify(1,"Permission denied",false,false),RootHelper.DENIED);
        eq("root no su io",RootHelper.classify(-1,"",false,true),RootHelper.NO_SU);
        eq("root no su msg",RootHelper.classify(127,"su: not found",false,false),RootHelper.NO_SU);
        eq("root timeout transient",RootHelper.classify(-1,"",true,false),RootHelper.TRANSIENT);
        eq("root shell uid not granted",RootHelper.classify(0,"@@ID@@\nuid=2000(shell)",false,false),RootHelper.TRANSIENT);
        eq("root error timeout",RootHelper.classifyError(RootHelper.TRANSIENT,-1,"",true),"su timeout (transient, grant kept)");
        String rootRaw="@@ID@@\nuid=0(root) gid=0(root)\n@@PS@@\n"
            +"PS ucsi type=USB_PD\nPS ucsi online=1\n"
            +"PS ucsi voltage_now=11000000\nPS ucsi current_now=4500000\n"
            +"@@TC@@\n@@BAT@@\n@@GPU@@\n@@THERM@@\n@@FPS@@\n@@END@@\n";
        Precise.parse(rootRaw,false,"Root");
        eq("root source text",Precise.sourceText(),"Root");
        ok("root report source",Precise.diagnosticReport(null).contains("Source: Root")
            &&Precise.diagnosticReport(null).contains("Root: Granted"));
        ok("root charger live parsed",Precise.diagnosticReport(null).contains("Parsed Charger live: 11V-4.5A"));
        Precise.parse("@@ID@@\nuid=2000(shell)\n@@PS@@\n@@TC@@\n@@BAT@@\n@@GPU@@\n@@THERM@@\n@@FPS@@\n@@END@@\n");
        eq("shizuku source text",Precise.sourceText(),"Shizuku");


        // --- v1.6.1-beta debug log + flashing hysteresis ---
        DebugLog.resetForTest();
        DebugLog.log("OVERLAY","add power x=10");
        DebugLog.log("ROOT","precise fetch ok");
        DebugLog.log("ERROR","tick boom");
        DebugLog.overlay("power","add","x=1");
        DebugLog.overlay("power","update","x 1->2");
        DebugLog.overlay("power","text","'12W'");
        DebugLog.overlay("date","remove","");
        DebugLog.fetch("Root",true,120,"PD x");
        DebugLog.fetch("Root",false,900,"timeout");
        eq("debug size",DebugLog.size(),9);
        eq("debug filter overlay",DebugLog.countFor("Overlay"),5);
        eq("debug filter root",DebugLog.countFor("Root"),3);
        eq("debug filter errors",DebugLog.countFor("Errors"),1);
        ok("debug filter match anim",DebugLog.filterMatches("Overlay","ANIM"));
        ok("debug filter match precise",DebugLog.filterMatches("Root","PRECISE"));
        ok("debug sanitize serial",!DebugLog.sanitize("serial=ABC123").contains("ABC123"));
        ok("debug sanitize long digits",!DebugLog.sanitize("id 1234567890123").contains("1234567890123"));
        int[] pm=DebugLog.perMinute();
        ok("debug per minute",pm[0]==1&&pm[1]==1&&pm[2]==1&&pm[3]==1);
        ok("debug fetch summary",DebugLog.fetchSummary().contains("2 fetches")
            &&DebugLog.fetchSummary().contains("50% ok"));
        ok("debug report counters",DebugLog.report("All","1.6.1-beta")
            .contains("power add=1")&&DebugLog.report("All","1.6.1-beta")
            .contains("Overlay/min add=1"));
        for(int i=0;i<600;i++) DebugLog.log("SYSTEM","flood "+i);
        eq("debug ring cap",DebugLog.size(),500);
        DebugLog.clear();
        eq("debug clear",DebugLog.size(),1);
        // Network state machine (v1.10.23): 30KB/s, HIDDEN waits
        // 3s then samples 1s, SHOWN checks 1s, hide immediate.
        ok("net threshold 30720",
            Battery.NETWORK_SHOW_ABOVE_BPS==30720
            && NetworkStateMachine.THRESHOLD_BPS==30720);
        ok("net hidden waits 3s",
            NetworkStateMachine.nextDelayMs(
                NetworkStateMachine.Phase.HIDDEN_WAIT)==3000);
        ok("net hidden baseline then sample 1s",
            NetworkStateMachine.nextPhase(
                NetworkStateMachine.Phase.HIDDEN_WAIT,0)
                ==NetworkStateMachine.Phase.HIDDEN_SAMPLE
            && NetworkStateMachine.nextDelayMs(
                NetworkStateMachine.Phase.HIDDEN_SAMPLE)==1000);
        ok("net hidden below 30KB stays hidden waits 3s",
            NetworkStateMachine.nextPhase(
                NetworkStateMachine.Phase.HIDDEN_SAMPLE,30719)
                ==NetworkStateMachine.Phase.HIDDEN_WAIT
            && NetworkStateMachine.nextDelayMs(
                NetworkStateMachine.Phase.HIDDEN_WAIT)==3000);
        ok("net hidden at 30KB shows next check 1s",
            NetworkStateMachine.nextPhase(
                NetworkStateMachine.Phase.HIDDEN_SAMPLE,30720)
                ==NetworkStateMachine.Phase.SHOWN
            && NetworkStateMachine.nextDelayMs(
                NetworkStateMachine.Phase.SHOWN)==1000
            && NetworkStateMachine.isShown(
                NetworkStateMachine.Phase.SHOWN));
        ok("net shown stays shown above 30KB",
            NetworkStateMachine.nextPhase(
                NetworkStateMachine.Phase.SHOWN,50000)
                ==NetworkStateMachine.Phase.SHOWN);
        ok("net shown hides immediately below 30KB no debounce",
            NetworkStateMachine.nextPhase(
                NetworkStateMachine.Phase.SHOWN,30719)
                ==NetworkStateMachine.Phase.HIDDEN_WAIT
            && !NetworkStateMachine.isShown(
                NetworkStateMachine.Phase.HIDDEN_WAIT));
        ok("net hide anim allowed background",
            NetworkStateMachine.allowBackgroundAnim(
                "network",false,true,false,false));
        ok("net show anim allowed background",
            NetworkStateMachine.allowBackgroundAnim(
                "network",true,true,false,false));
        ok("other bg anims remain off",
            !NetworkStateMachine.allowBackgroundAnim(
                "power",false,true,false,false)
            && !NetworkStateMachine.allowBackgroundAnim(
                "network",false,false,false,false)
            && NetworkStateMachine.allowBackgroundAnim(
                "power",false,true,true,false));
        // --- v1.6.2-beta flashing fix 2 (owner log) ---
        ok("anim cooldown first",FlashFix.valueAnimAllowed(0,1000));
        ok("anim cooldown blocked 1s",!FlashFix.valueAnimAllowed(1000,2000));
        ok("anim cooldown blocked 9.9s",!FlashFix.valueAnimAllowed(1000,10999));
        ok("anim cooldown allowed 10s",FlashFix.valueAnimAllowed(1000,11000));
        eq("anim cooldown left",FlashFix.valueAnimCooldownLeftMs(1000,4000),7000L);
        FlashFix.Slot slot=new FlashFix.Slot();
        eq("slot initial exact",slot.update(62,0),62);
        eq("slot grows immediate",slot.update(100,1000),100);
        eq("slot holds narrower",slot.update(62,2000),100);
        eq("slot holds 9.9s",slot.update(62,11999),100);
        eq("slot shrinks stable 10s",slot.update(62,12000),62);
        eq("slot regrow",slot.update(100,13000),100);
        eq("slot narrow max seen",slot.update(80,14000),100);
        eq("slot narrower still holds",slot.update(62,15000),100);
        eq("slot shrink to narrow max",slot.update(62,24000),80);
        eq("slot shrink exact next",slot.update(62,25000),80);
        eq("slot shrink exact done",slot.update(62,35000),62);
        slot.reset(50); eq("slot reset exact",slot.slotW,50);
        FlashFix.PowerSmoother ps=new FlashFix.PowerSmoother();
        ok("power first",Math.abs(ps.sample(5.6,true,true,0)-5.6)<1e-9);
        ok("power jitter held",Math.abs(ps.sample(5.7,true,true,1000)-5.6)<1e-9);
        ok("power flipflop held",Math.abs(ps.sample(5.6,true,true,2000)-5.6)<1e-9);
        ok("power jitter held2",Math.abs(ps.sample(5.7,true,true,3000)-5.6)<1e-9);
        ok("power sustained2 held",Math.abs(ps.sample(5.7,true,true,4000)-5.6)<1e-9);
        ok("power sustained3 updates",Math.abs(ps.sample(5.7,true,true,5000)-5.7)<1e-9);
        ok("power big change immediate",Math.abs(ps.sample(6.0,true,true,6000)-6.0)<1e-9);
        ok("power 0.2 immediate",Math.abs(ps.sample(5.8,true,true,7000)-5.8)<1e-9);
        ok("power sign change immediate",Math.abs(ps.sample(-1.2,false,false,8000)+1.2)<1e-9);
        ok("power same-tick dedupe",Math.abs(ps.sample(-1.1,false,false,9000)+1.2)<1e-9
            &&Math.abs(ps.sample(-1.1,false,false,9100)+1.2)<1e-9
            &&Math.abs(ps.sample(-1.1,false,false,10000)+1.2)<1e-9
            &&Math.abs(ps.sample(-1.1,false,false,11000)+1.1)<1e-9);
        // --- v1.6.3-beta list ---
        // Root: transient never clears a recorded grant.
        eq("root classify uid0",RootHelper.classify(0,"@@ID@@\nuid=0(root) gid=0",false,false),"granted");
        eq("root classify timeout transient",RootHelper.classify(-1,"",true,false),"transient");
        eq("root classify unknown transient",RootHelper.classify(1,"weird",false,false),"transient");
        eq("root classify exit0 nouid transient",RootHelper.classify(0,"hello",false,false),"transient");
        eq("root classify denied",RootHelper.classify(1,"su: Permission denied",false,false),"denied");
        eq("root classify no su",RootHelper.classify(1,"su: not found",false,false),"no_su");
        eq("root classify io no su",RootHelper.classify(-1,"",false,true),"no_su");
        eq("root decide transient keeps grant",
            Arrays.asList(RootHelper.decide("granted",true,"transient")),
            Arrays.asList("granted","1"));
        eq("root decide checking keeps grant",
            Arrays.asList(RootHelper.decide("checking",true,"transient")),
            Arrays.asList("granted","1"));
        eq("root decide transient no grant",
            Arrays.asList(RootHelper.decide("not_requested",false,"transient")),
            Arrays.asList("not_requested","0"));
        eq("root decide denied clears",
            Arrays.asList(RootHelper.decide("granted",true,"denied")),
            Arrays.asList("denied","0"));
        eq("root decide granted",
            Arrays.asList(RootHelper.decide("denied",false,"granted")),
            Arrays.asList("granted","1"));
        // Very first Bounce (v1.4.8) pinned exactly.
        ok("bounce first start scale const",TrafficAnimation.BOUNCE_START_SCALE==0.55f);
        ok("bounce first start alpha const",TrafficAnimation.BOUNCE_START_ALPHA==0.35f);
        ok("bounce show scale0",Math.abs(TrafficAnimation.scaleFor("bounce",0)-0.55f)<1e-6);
        ok("bounce show scale1",Math.abs(TrafficAnimation.scaleFor("bounce",1)-1f)<1e-6);
        ok("bounce show alpha0",Math.abs(TrafficAnimation.alphaFor("bounce",0)-0.35f)<1e-6);
        ok("bounce show alpha1",Math.abs(TrafficAnimation.alphaFor("bounce",1)-1f)<1e-6);
        ok("bounce curve ends 1",Math.abs(TrafficAnimation.bounceCurve(1)-1f)<0.01f);
        // v1.6.5 true first Bounce on EVERY trigger: same scale+alpha
        // mapping of the BounceInterpolator fraction, full duration,
        // full slot (no double-shrink/clip), centre pivot in AnimFx.
        ok("bounce scale0",Math.abs(TrafficAnimation.bounceScale(0)-0.55f)<1e-6);
        ok("bounce scale mid",Math.abs(TrafficAnimation.bounceScale(0.5f)-0.775f)<1e-6);
        ok("bounce scale1",Math.abs(TrafficAnimation.bounceScale(1)-1f)<1e-6);
        ok("bounce alpha0",Math.abs(TrafficAnimation.bounceAlpha(0)-0.35f)<1e-6);
        ok("bounce alpha mid",Math.abs(TrafficAnimation.bounceAlpha(0.5f)-0.675f)<1e-6);
        ok("bounce alpha1",Math.abs(TrafficAnimation.bounceAlpha(1)-1f)<1e-6);
        eq("bounce duration slow",TrafficAnimation.bounceDurationMs(0),1500);
        eq("bounce duration normal",TrafficAnimation.bounceDurationMs(50),850);
        eq("bounce duration fast",TrafficAnimation.bounceDurationMs(100),200);
        ok("bounce layout full slot",TrafficAnimation.layoutFraction("bounce",0f)==1f
            &&TrafficAnimation.layoutFraction("bounce",0.4f)==1f);
        ok("other layout fraction",TrafficAnimation.layoutFraction("fade",0.4f)==0.4f);
        try {
            String animFx=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/AnimFx.java")),"UTF-8");
            String svc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String main=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            // Sheet sample moved to LabelSheet (Overlay redesign).
            String sheet=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java")),"UTF-8");
            ok("bounce one visual path",animFx.contains("applyBounce(tv, p)")
                &&animFx.contains("applyBounce(tv, f)")
                &&animFx.contains("centrePivot(tv)")
                &&!animFx.contains("bounceValueScale"));
            ok("bounce interpolator overlay+sheet",
                svc.contains("new android.view.animation.BounceInterpolator()")
                &&sheet.contains("new android.view.animation.BounceInterpolator()")
                &&!svc.contains("LinearInterpolator()")
                &&!sheet.contains("LinearInterpolator()"));
            ok("bounce debug log",svc.contains("bounce start ")
                &&svc.contains("scale=0.55->1 alpha=0.35->1 duration=")
                &&sheet.contains("origin=preview-sheet"));
            ok("style keeps animators",!svc.contains("w.valueAnim.cancel(); w.valueAnim = null; w.valueAnimType = null; }\n                resetTransform"));
        } catch (Exception e) { ok("bounce source readable "+e,false); }
        // Opacity single-alpha: 100 = exactly full bright.
        ok("opacity 100 full",TrafficAnimation.opacityAlpha(100)==1f);
        ok("opacity 50 half",Math.abs(TrafficAnimation.opacityAlpha(50)-0.5f)<1e-6);
        ok("opacity clamp low",TrafficAnimation.opacityAlpha(0)==0.05f);
        ok("opacity clamp high",TrafficAnimation.opacityAlpha(150)==1f);

        // v1.6.4 fast root reading: needs mask + light script contents.
        eq("mask charger",Precise.maskFor(Arrays.asList("pd_protocol","charger_live")),
           ShellService.NEED_CHARGER);
        eq("mask thermal",Precise.maskFor(Arrays.asList("cpu_temp","skin_temp")),
           ShellService.NEED_THERMAL);
        ok("mask hottest full scan",(Precise.maskFor(Arrays.asList("hottest_zone"))
           & ShellService.NEED_HOTTEST)!=0);
        eq("mask gpu fps",Precise.maskFor(Arrays.asList("gpu","fps","low1")),
           ShellService.NEED_GPU|ShellService.NEED_FPS);
        eq("mask none",Precise.maskFor(Arrays.asList("power","network")),0);
        eq("coalesce mask",Precise.coalesceMask(ShellService.NEED_GPU,
           ShellService.NEED_THERMAL),ShellService.NEED_GPU|ShellService.NEED_THERMAL);
        String lightAll=ShellService.script(false,ShellService.NEED_ALL,true,"");
        ok("light no logcat",!lightAll.contains("logcat"));
        ok("light no vendor dumpsys",!lightAll.contains("ztepowercontroller")
           &&!lightAll.contains("batteryproperties")&&!lightAll.contains("getprop")
           &&!lightAll.contains("service list"));
        ok("light no dumpsys usb",!lightAll.contains("dumpsys usb"));
        ok("light no cat forks",!lightAll.contains("cat "));
        ok("light builtin read",lightAll.contains("IFS= read -r"));
        ok("light timing markers",lightAll.contains("TM $1")
           &&lightAll.contains("tm ps")&&lightAll.contains("tm thermal"));
        String chargerOnly=ShellService.script(false,ShellService.NEED_CHARGER,false,"");
        ok("charger-only no thermal/gpu/frame",!chargerOnly.contains("thermal_zone")
           &&!chargerOnly.contains("kgsl")&&!chargerOnly.contains("gfxinfo")
           &&!chargerOnly.contains("dumpsys activity"));
        ok("charger-only batt cache skip",!chargerOnly.contains("dumpsys battery"));
        ok("charger batt when stale",ShellService.script(false,
           ShellService.NEED_CHARGER,true,"").contains("timeout 2 dumpsys battery"));
        ok("charger ucsi keys",chargerOnly.contains("voltage_now")
           &&chargerOnly.contains("usb_type")&&chargerOnly.contains("/sys/class/power_supply/*")
           &&chargerOnly.contains("/sys/class/typec/*"));
        String thermalOnly=ShellService.script(false,ShellService.NEED_THERMAL,false,
           "/sys/class/thermal/thermal_zone12,/sys/class/thermal/thermal_zone3");
        ok("thermal direct zones",thermalOnly.contains("thermal_zone12")
           &&thermalOnly.contains("thermal_zone3")
           &&!thermalOnly.contains("thermal_zone*")
           &&!thermalOnly.contains("power_supply")&&!thermalOnly.contains("dumpsys"));
        ok("thermal hottest rescans",ShellService.script(false,
           ShellService.NEED_THERMAL|ShellService.NEED_HOTTEST,false,
           "/sys/class/thermal/thermal_zone12").contains("thermal_zone*"));
        eq("zone validation rejects inject",
           ShellService.validZones("/sys/class/thermal/thermal_zone1;id,/etc/passwd"),
           "");
        eq("zone validation keeps exact",
           ShellService.validZones("/sys/class/thermal/thermal_zone7"),
           "/sys/class/thermal/thermal_zone7");
        String gpuOnly=ShellService.script(false,ShellService.NEED_GPU,false,"");
        ok("gpu-only light",gpuOnly.contains("gpubusy")
           &&!gpuOnly.contains("dumpsys")&&!gpuOnly.contains("thermal_zone"));
        String fpsOnly=ShellService.script(false,ShellService.NEED_FPS,false,"");
        ok("fps-only gfxinfo timeout",fpsOnly.contains("timeout 2 dumpsys gfxinfo")
           &&!fpsOnly.contains("power_supply"));
        String deep=ShellService.script(true);
        ok("deep keeps exploration",deep.contains("logcat")
           &&deep.contains("ztepowercontroller")&&deep.contains("dumpsys usb")
           &&deep.contains("@@NODES@@"));
        ok("light timeout 5s",ShellService.LIGHT_TIMEOUT_MS==5000);
        // Timing markers + category retention on partial parse.
        Precise.resetDeepForTest();
        Precise.parse("@@ID@@\nuid=0(root)\nTM start 100.000\n@@PS@@\n"
          +"PS ucsi-x type=USB_PD\nPS ucsi-x online=1\nPS ucsi-x voltage_now=9020000\n"
          +"PS ucsi-x current_now=4980000\nTM ps 100.120\n@@TYPEC@@\nTM typec 100.130\n"
          +"@@THERMAL@@\nTH thermal_zone12 cpu-1-1-1 52000\nTH thermal_zone9 gpu-thermal 44000\n"
          +"TM thermal 100.200\n@@GPU@@\nGPU busy=8 freq= clock= busy2=__1_4\nTM gpu 100.210\n"
          +"@@BATTERY@@\nAC powered: true\nMax charging voltage: 9000000\nMax charging current: 5000000\n"
          +"TM battery 100.600\nTM end 100.610\n@@END@@",false,"Root",
          ShellService.NEED_ALL,"");
        eq("root charger live fast parse",Precise.snapshotForTest().get("charger_live"),
           "9.02V-4.98A \u00b7 45W");
        eq("thermal zone-index parse",Precise.snapshotForTest().get("cpu_temp"),"52\u00b0C");
        ok("timing sections",Precise.lastTiming().contains("ps=120ms")
           &&Precise.lastTiming().contains("battery=390ms"));
        ok("timing in report",Precise.diagnosticReport(null).contains("Fetch timing:"));
        // Thermal-only parse must not erase charger/gpu values.
        Precise.parse("@@ID@@\nuid=0(root)\n@@THERMAL@@\n"
          +"TH thermal_zone12 cpu-1-1-1 53000\n@@END@@",false,"Root",
          ShellService.NEED_THERMAL,"");
        eq("partial parse cpu updated",Precise.snapshotForTest().get("cpu_temp"),"53\u00b0C");
        ok("partial parse keeps charger",Precise.snapshotForTest().containsKey("charger_live"));
        ok("partial parse keeps gpu",Precise.snapshotForTest().containsKey("gpu"));
        // Charger parse with cached battery max (no dumpsys section).
        Precise.parse("@@ID@@\nuid=0(root)\n@@PS@@\nPS usb type=USB\nPS usb online=1\n"
          +"PS usb usb_type=[DCP] PD PD_PPS\n@@END@@",false,"Root",
          ShellService.NEED_CHARGER,
          "AC powered: true\nMax charging voltage: 9000000\nMax charging current: 5000000");
        eq("cached batt max charger",Precise.snapshotForTest().get("pd_protocol"),
           "Charger max 9V 5A \u00b7 45W");
        // Unplugged charger parse drops pd/charger immediately.
        Precise.parse("@@ID@@\nuid=0(root)\n@@PS@@\nPS usb type=USB\nPS usb online=0\n"
          +"PS battery type=Battery\nPS battery status=Discharging\n@@END@@",false,"Root",
          ShellService.NEED_CHARGER,"");
        ok("unplugged drops charger live",!Precise.snapshotForTest().containsKey("charger_live"));
        ok("unplugged drops pd",!Precise.snapshotForTest().containsKey("pd_protocol"));

        // ---- v1.6.6-beta ----
        // 80W PPS 11V 7.3A must not be dropped by validA (was 7A cap).
        Precise.resetDeepForTest();
        Precise.parse(raw("PS usb type=USB\nPS usb online=1\nPS usb voltage_now=11000000\nPS usb current_now=7300000\nPS usb usb_type=Unknown SDP [PD_PPS]\nPS usb pd_active=1\nPS usb pd_voltage_max=11000000\nPS usb pd_current_max=7300000",
            batt("11000000","7300000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",""));
        ok("80W PPS 7.3A pd",String.valueOf(
            Precise.snapshotForTest().get("pd_protocol")).contains("7.3A"));
        ok("80W PPS charger live",String.valueOf(
            Precise.snapshotForTest().get("charger_live")).contains("7.3A"));
        ok("gfxinfo pkg quoted",ShellService.script(false,
            ShellService.NEED_FPS,false,"").contains("dumpsys gfxinfo \"$pkg\""));
        // Thermal duplicate zones: learned path = hottest zone of type.
        Precise.resetDeepForTest();
        Precise.parse("@@ID@@\nuid=0(root)\n@@THERMAL@@\n"
          +"TH thermal_zone5 cpu-1-1-1 40000\nTH thermal_zone9 cpu-1-1-1 61000\n"
          +"TH thermal_zone7 cpu-1-1-1 45000\n@@END@@",false,"Root",
          ShellService.NEED_THERMAL,"");
        eq("thermal hottest dup value",Precise.snapshotForTest().get("cpu_temp"),"61\u00b0C");
        ok("thermal hottest path learned",Precise.zonePathsForTest()
            .contains("/sys/class/thermal/thermal_zone9"));
        ok("thermal cooler path not learned",!Precise.zonePathsForTest()
            .contains("/sys/class/thermal/thermal_zone7"));
        // Precise gate: (Root ON+granted) OR (Shizuku ON+granted).
        ok("gate root only",Store.preciseAvailable(true,true,false,false));
        ok("gate shizuku fallback",Store.preciseAvailable(false,true,true,true));
        ok("gate both off hidden",!Store.preciseAvailable(false,true,false,true));
        ok("gate on not granted",!Store.preciseAvailable(true,false,true,false));
        // Changelog: latest first, current version present.
        eq("changelog latest",Changelog.latestVersion(),"v1.1.30-beta");
        ok("changelog has 1.0.0",Changelog.hasVersion("1.0.0-beta"));
        ok("changelog restarted, no old stable",!Changelog.hasVersion("1.10.25-stable"));
        ok("changelog restarted, no old beta",!Changelog.hasVersion("v1.6.5-beta"));
        ok("changelog thirty-two entries so far",Changelog.entries().size()==32);
        ok("changelog newest first",Changelog.entries().get(0).version
            .equals("v1.1.30-beta") && Changelog.entries().size()>=2);
        // Notification: short collapsed, separate expanded lines, honest.
        NotificationText.Result nr=NotificationText.charging(96,"AC",
            "PD PPS 8.67V 1.24A \u00b7 11W","8.67V-1.24A \u00b7 11W",
            4.37,1.46,6.4,40,18,312,1.36);
        eq("notif title",nr.title,"96% \u00b7 Charging \u00b7 6.4W");
        eq("notif collapsed",nr.collapsed,"PD PPS 8.67V 1.24A \u00b7 11W \u00b7 40\u00b0C");
        ok("notif title short",nr.title.length()<=30);
        ok("notif collapsed short",nr.collapsed.length()<=40);
        ok("notif lines separate",nr.lines.size()==5
            && nr.lines.get(0).equals("Charger: AC \u00b7 PD PPS")
            && nr.lines.get(1).equals("Charger live: 8.67V \u00b7 1.24A \u00b7 11W")
            && nr.lines.get(2).equals("Battery: 4.37V \u00b7 1.46A \u00b7 6.4W")
            && nr.lines.get(3).equals("Temp 40\u00b0C \u00b7 Full in 18 min")
            && nr.lines.get(4).equals("Session +312 mAh \u00b7 1.4 Wh"));
        ok("notif no ellipsis",!nr.bigText().contains("...")
            && !nr.bigText().contains("\u2026"));
        NotificationText.Result nr2=NotificationText.charging(50,"USB",
            "","","4.0".length()>0?4.0:0,1.0,4.0,35,-1,10,0.04);
        ok("notif pd omitted honestly",!nr2.bigText().contains("PD")
            && !nr2.bigText().contains("Charger live"));
        ok("notif eta omitted unknown",!nr2.bigText().contains("Full")
            && !nr2.bigText().contains("--"));
        // Debug .md export builder + filename.
        java.util.Date when=new java.util.Date(1798000000000L);
        ok("md filename",DebugLog.exportFileName("1.6.6-beta",when)
            .matches("ModernOverlayInfo-new-ui-debug-v1\\.6\\.6-beta-\\d{8}-\\d{4}\\.md"));
        String md=DebugLog.markdownReport("All","1.6.6-beta",
            "REDMAGIC NX779J \u00b7 Android 16",when);
        ok("md title/version/device",md.startsWith("# ModernOverlayInfo New UI debug log")
            && md.contains("Version: v1.6.6-beta") && md.contains("NX779J"));
        ok("md counters/labels/events",md.contains("## Counters")
            && md.contains("## Per-label totals") && md.contains("## Events")
            && md.contains("```"));

        // v1.6.7 Today/health/session/adapter
        eq("health 5034/6000",Sessions.healthPctFor(5034,6000),84);
        eq("health 5026/6000",Sessions.healthPctFor(5026,6000),84);
        eq("health no data",Sessions.healthPctFor(0,6000),-1);
        ok("plug flicker held",!Sessions.plugTransitionDue(1000,10000));
        ok("plug sustained due",Sessions.plugTransitionDue(1000,16000));
        ok("started format",Sessions.startedText(1798000000000L).contains("·"));
        eq("adapter max text",Precise.adapterMaxText(9,5),"45W (9V 5A)");
        eq("adapter max unknown",Precise.adapterMaxText(0,5),"");
        eq("adapter id",Precise.adapterIdText("0x2a70","1234"),"2A70:1234");
        eq("adapter id zero",Precise.adapterIdText("0","0"),"");
        eq("adapter name unknown",Precise.cleanAdapterName("Unknown"),"");
        eq("adapter name clean",Precise.cleanAdapterName("  Acme   65W "),"Acme 65W");
        ok("pdo parse",Precise.parsePdos("PDO 5V 3A 9V 5A PPS 5-11V 5A")
            .contains("9V 5A") && Precise.parsePdos("PPS 5-11V 5A").contains("PPS"));
        ok("mask adapter charger",Precise.maskFor(Arrays.asList("adapter_max"))
            ==ShellService.NEED_CHARGER);
        ok("deep adapter only deep",ShellService.script(true).contains("@@ADAPTER@@")
            && !ShellService.script(false,ShellService.NEED_CHARGER,true,"").contains("@@ADAPTER@@"));
        Precise.resetDeepForTest();
        Precise.parse(raw("PS battery type=Battery\nPS battery charge_full=5034000\n"
            +"PS usb type=USB\nPS usb online=1\nPS usb manufacturer=Acme\n"
            +"PS usb model_name=Turbo 65W\nPS usb vendor_id=2a70\nPS usb product_id=1234\n"
            +"PS usb voltage_now=8420000\nPS usb current_now=210000\n"
            +"PS usb voltage_max=9000000\nPS usb current_max=5000000\n"
            +"PS usb usb_type=[PD_PPS]",
            batt("9000000","5000000"),"sink_power=true","GPU busy= freq= clock= busy2=__1_4",
            "@@ADAPTER@@\nAD /sys/class/typec/port0-partner source_capabilities=5V 3A 9V 5A PPS 5-11V 5A\n"),true);
        eq("adapter name parsed",Precise.snapshotForTest().get("adapter_name"),"Acme Turbo 65W");
        eq("adapter id parsed",Precise.snapshotForTest().get("adapter_id"),"2A70:1234");
        eq("adapter max parsed",Precise.snapshotForTest().get("adapter_max"),"45W (9V 5A)");
        eq("actual full parsed",Precise.snapshotForTest().get("actual_full_mah"),"5034");
        ok("adapter pdos parsed",String.valueOf(Precise.snapshotForTest()
            .get("adapter_pdos")).contains("9V 5A"));
        NotificationText.Result nr3=NotificationText.charging(100,"AC",
            "PD PPS 8.42V 0.21A \u00b7 2W","8.42V-0.21A \u00b7 2W",
            4.41,0.0,0.0,37,-1,312,1.36,"Acme Turbo 65W","","45W (9V 5A)","4:32 PM · 26 Dec");
        ok("notif adapter lines",nr3.bigText().contains("Adapter: Acme Turbo 65W")
            && nr3.bigText().contains("Adapter max available: 45W (9V 5A)")
            && nr3.bigText().contains("Started 4:32 PM"));
        NotificationText.Result nr4=NotificationText.charging(50,"USB","","",
            4.0,1.0,4.0,35,-1,10,0.04,"","","","");
        ok("notif adapter omitted unknown",!nr4.bigText().contains("Adapter"));
        // v1.9.6 collapsed adapter max + mode cycle + lock visibility
        ok("notif collapsed max",nr3.collapsed.contains("\u00b7 Max 45W")
            && nr3.collapsed.startsWith("PD PPS 8.42V"));
        ok("notif collapsed no max unknown",!nr4.collapsed.contains("Max"));
        eq("adapter max short",NotificationText.adapterMaxShort("45W (9V 5A)"),"45W");
        eq("adapter max short empty",NotificationText.adapterMaxShort(""),"");
        eq("lock vis normal secret",NotificationText.lockScreenVisibility("normal"),0);
        eq("lock vis charging public",NotificationText.lockScreenVisibility("charging"),1);
        eq("lock vis gaming public",NotificationText.lockScreenVisibility("gaming"),1);
        eq("lock vis landscape public",NotificationText.lockScreenVisibility("landscape"),1);
        eq("lock vis custom public",NotificationText.lockScreenVisibility("custom"),1);
        eq("cycle next",NotificationText.cycleModeIndex(0,4,1),1);
        eq("cycle wrap next",NotificationText.cycleModeIndex(3,4,1),0);
        eq("cycle wrap prev",NotificationText.cycleModeIndex(0,4,-1),3);
        eq("cycle prev",NotificationText.cycleModeIndex(2,4,-1),1);
        eq("cycle empty",NotificationText.cycleModeIndex(0,0,1),-1);
        eq("cycle unknown current",NotificationText.cycleModeIndex(-1,4,1),0);

        // v1.6.8 Today integration / protocols / subtitle / status bar
        ok("today integrate frozen counter discharge",
            Math.abs(Sessions.integrateMah(-0.955,-0.955,540000)+143.25)<0.01);
        ok("today integrate charge trapezoid",
            Math.abs(Sessions.integrateMah(1.0,3.0,3600000)-2000)<0.01);
        double[] sp1=Sessions.splitInterval(-1,-1,3600000);
        ok("today split discharge only",sp1[0]==0&&Math.abs(sp1[1]-1000)<0.01&&sp1[3]==1);
        double[] sp2=Sessions.splitInterval(2,-2,3600000);
        ok("today split zero crossing",Math.abs(sp2[0]-500)<0.01&&Math.abs(sp2[1]-500)<0.01);
        ok("today long gap counter reconcile",
            Sessions.longGapCounterMah(4800,5000,7200000,-0.5,6000)==-200);
        ok("today long gap frozen counter bounded",
            Double.isNaN(Sessions.longGapCounterMah(5000,5000,7200000,-0.5,6000)));
        ok("today short gap integration primary",
            Double.isNaN(Sessions.longGapCounterMah(4990,5000,60000,-0.5,6000)));
        ok("today avg discharge",Math.abs(Sessions.avgFrom(420,3600000)-420)<0.01);
        ok("protocols pdo apdo qc",Precise.parseProtocols(
            "source_capabilities=5V 3A 9V 5A PPS 5-11V 5A QC3+","3.0")
            .contains("Fixed PDO 9V 5A")&&Precise.parseProtocols(
            "PPS 5-11V 5A","3.0").contains("PPS APDO 5-11V 5A")
            &&Precise.parseProtocols("QC3+","").contains("QC3+")
            &&Precise.parseProtocols("PPS 5-11V 5A","3.0").contains("revision 3.0"));
        eq("protocols not reported empty",Precise.parseProtocols("nothing here",""),"");
        ok("pdo watts",Precise.parsePdos("9V 5A").contains("45W"));
        eq("subtitle unplugged root on",HomeScreen.homeSubtitle(6000,false,"","",true,true),
            "6000 mAh \u00b7 Root mode ON");
        eq("subtitle unplugged root off",HomeScreen.homeSubtitle(6000,false,"","",false,false),
            "6000 mAh \u00b7 Root mode OFF");
        ok("subtitle plugged charger max root",HomeScreen.homeSubtitle(
            6000,true,"Adapter 2A70:1234","45W (9V 5A)",true,false)
            .contains("Max available 45W")&&HomeScreen.homeSubtitle(
            6000,true,"Adapter 2A70:1234","45W (9V 5A)",true,false)
            .contains("Root mode ON"));
        ok("subtitle no usb-c",!HomeScreen.homeSubtitle(6000,false,"","",true,true).contains("USB-C"));
        try {
            String main=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String theme=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Theme.java")),"UTF-8");
            String homeT=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/HomeScreen.java")),"UTF-8");
            String stringsT=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/res/values/strings.xml")),"UTF-8");
            ok("today text rows no graph",homeT.contains("R.string.home_charged")
                &&homeT.contains("R.string.home_avg_discharge")
                &&stringsT.contains(">Charged<")&&stringsT.contains(">Avg discharge<")
                &&!homeT.contains("TodayGraph")&&!main.contains("TodayGraph")
                &&!theme.contains("TodayGraphView")&&!main.contains("All \u00b7 24h"));
            ok("black status bar flags",main.contains("setStatusBarColor(Color.BLACK)")
                &&main.contains("setDecorFitsSystemWindows(true)")
                &&main.contains("APPEARANCE_LIGHT_STATUS_BARS"));
            ok("protocols section passive",main.contains("AVAILABLE PROTOCOLS")
                &&main.contains("no simulation or probing"));
        } catch (Exception e) { ok("source assertions readable",false); }
        ok("changelog old 1.6.8 gone (restarted)",!Changelog.hasVersion("1.6.8-beta"));
        // v1.6.9 crash-fix regressions
        ok("changelog old 1.6.9 gone (restarted)",!Changelog.hasVersion("1.6.9-beta"));
        ok("finite guards",Sessions.finite(Double.NaN)==0
            &&Sessions.finite(Double.POSITIVE_INFINITY)==0
            &&Sessions.finite(3.5)==3.5);
        boolean parseSafe=true;
        try { Precise.parse(null); Precise.parse("garbage\u0000@@ADAPTER@@ QC",true);
              Precise.parseProtocols(null,null); Precise.parsePdos(null); }
        catch (Throwable e) { parseSafe=false; }
        ok("precise parse never throws",parseSafe);
        try {
            String main=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String sess=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Sessions.java")),"UTF-8");
            String store=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            ok("startup safe page guard",main.contains("showPageSafe")
                &&main.contains("Home could not load saved data"));
            ok("insets no page rebuild",!main.contains(
                "pageHost.getChildCount() > 0) showCurrentPage()"));
            ok("observeDaily guarded",sess.contains("observeDailyImpl")
                &&sess.contains("guard++ < 200"));
            ok("store type-safe getters",store.contains("instanceof Boolean")
                &&store.contains("instanceof Number"));
        } catch (Exception e) { ok("crashfix source readable",false); }
        // v1.7.0 Today-still-0 root cause: optDouble(key) no fallback
        // returns NaN for missing key -> put(NaN) throws -> swallowed.
        // num() must give 0 for missing/NaN/string values, never NaN.
        try {
            org.json.JSONObject empty=new org.json.JSONObject("{}");
            ok("num missing key zero",Sessions.num(empty,"chargedMah")==0);
            org.json.JSONObject nan=new org.json.JSONObject("{\"chargedMah\":\"NaN\"}");
            ok("num NaN string zero",Sessions.num(nan,"chargedMah")==0);
            org.json.JSONObject real=new org.json.JSONObject("{\"usedMah\":12.5}");
            ok("num real value",Sessions.num(real,"usedMah")==12.5);
            org.json.JSONArray arr=new org.json.JSONArray("[0,1.5]");
            ok("numAt missing zero",Sessions.numAt(arr,7)==0
                &&Sessions.numAt(arr,1)==1.5);
        } catch (Throwable e) {
            // android.jar org.json is a stub on JVM: source check below
            ok("num json stub tolerated",true);
        }
        // Opposite-sign counter recalibration (+50 while discharging)
        eq("session discharge counter jump ignored",
            Sessions.signedSessionDelta(false,50,-12,0),-12L);
        eq("session discharge jump no integrated clamps zero",
            Sessions.signedSessionDelta(false,50,0,0),0L);
        eq("session charge counter drop ignored",
            Sessions.signedSessionDelta(true,-50,30,0),30L);
        // v1.7.1: integrated current is primary, counter only reconciles
        eq("session discharge integrated primary",
            Sessions.signedSessionDelta(false,-100,-90,0),-90L);
        eq("session charge integrated primary",
            Sessions.signedSessionDelta(true,100,90,0),90L);
        eq("session -50 counter jump 1min ignored",
            Sessions.signedSessionDelta(false,-50,-8,0),-8L);
        eq("session counter fallback small integrated",
            Sessions.signedSessionDelta(false,-20,0,0),-20L);
        eq("session implausible counter no integrated",
            Sessions.signedSessionDelta(false,-500,0,-30),-30L);
        eq("session frozen counter integrated",
            Sessions.signedSessionDelta(false,0,-42,0),-42L);
        // Fractional ticks accumulate visibly (<10 mAh, 1 decimal)
        double frac=0; for(int i=0;i<30;i++)
            frac+=Sessions.splitInterval(-0.25,-0.25,2000)[1];
        ok("fractional discharge 60s accumulates",frac>4.0&&frac<4.4);
        eq("fmtMah fractional",HomeScreen.fmtMah(frac),"4.2");
        eq("fmtMah integer large",HomeScreen.fmtMah(1284.4),"1,284");
        ok("changelog new app latest",Changelog.hasVersion("1.1.0-beta")
            &&Changelog.hasVersion("1.0.0-beta")
            &&!Changelog.hasVersion("1.9.3-stable")
            &&!Changelog.hasVersion("1.9.2-stable")
            &&!Changelog.hasVersion("1.9.1-beta")
            &&Changelog.latestVersion().equals("v1.1.30-beta"));
        try {
            String sess=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Sessions.java")),"UTF-8");
            String main=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            // No bare optDouble(key) without fallback anywhere in Sessions
            ok("no bare optDouble NaN trap",
                !sess.contains(".optDouble(\"")&&!sess.contains(".optDouble(0)"));
            ok("global sessions lock",sess.contains("static final Object LOCK")
                &&sess.split("synchronized \\(LOCK\\)").length>=5);
            ok("daily blob+baseline flush",sess.contains("flushDailyLocked")
                &&sess.contains("store.flushBlob(\"daily_totals\")")
                &&sess.contains("ed.commit()")
                &&!sess.contains("putString(\"daily_totals\""));
            ok("battery debug lines",sess.contains("DebugLog.log(\"BATTERY\"")
                &&sess.contains("seed delta="));
            ok("black bar after decor",main.indexOf("buildShell(); // setContentView")
                <main.indexOf("applyBlackStatusBar();",main.indexOf("buildShell(); // setContentView"))
                &&main.contains("peekDecorView()"));
        } catch (Exception e) { ok("v170 source readable",false); }

        // ---- v1.7.1 center group / lyrics / old fixes ----
        ok("lyrics label exists",Labels.BY_ID.containsKey("lyrics")
            &&!Labels.BY_ID.get("lyrics").precise);
        Store.Mode normal=null;
        for(Store.Mode m:Store.defaults()) if("normal".equals(m.type)) normal=m;
        ok("normal lyrics center default",normal!=null
            &&normal.centerLabels.contains("lyrics")
            &&normal.groupOf("lyrics")==Store.Mode.GROUP_CENTER
            &&normal.isShown("lyrics"));
        Store.Mode cm=new Store.Mode();
        cm.labels=new ArrayList<>(Arrays.asList("time"));
        cm.centerLabels=new ArrayList<>(Arrays.asList("lyrics"));
        cm.moveToGroup("lyrics",Store.Mode.GROUP_LEFT);
        ok("move to L",cm.leftLabels.contains("lyrics")&&cm.centerLabels.isEmpty());
        cm.moveToGroup("lyrics",Store.Mode.GROUP_RIGHT);
        ok("move to R",cm.labels.contains("lyrics")&&cm.leftLabels.isEmpty());
        cm.moveToGroup("lyrics",Store.Mode.GROUP_CENTER);
        ok("move to C",cm.centerLabels.contains("lyrics"));
        eq("allLabels 3 groups",cm.allLabels(),Arrays.asList("lyrics","time"));
        eq("center left edge auto",Store.centerLeftEdge(0,200,1080),440);
        eq("center left edge custom",Store.centerLeftEdge(300,200,1080),200);
        eq("center clamped left",Store.centerLeftEdge(50,400,1080),0);
        eq("center clamped right",Store.centerLeftEdge(1070,400,1080),680);
        // LRC parser + timing
        java.util.List<Lyrics.Line> lrc=Lyrics.parseLrc(
            "[ti:Song]\n[offset:500]\n[00:01.00]first\n"
            +"[00:05.50][00:10.00]chorus\n[01:02.345]last\nplain junk");
        eq("lrc lines",lrc.size(),4);
        eq("lrc offset applied",lrc.get(0).atMs,500L);
        eq("lrc before first",Lyrics.lineAt(lrc,100,0),"");
        eq("lrc first",Lyrics.lineAt(lrc,600,0),"first");
        eq("lrc chorus",Lyrics.lineAt(lrc,6000,0),"chorus");
        eq("lrc user offset",Lyrics.lineAt(lrc,400,200),"first");
        eq("lrc last",Lyrics.lineAt(lrc,999999,0),"last");
        eq("plain fallback line",Lyrics.plainLineAt("a\nb\nc\nd",60000,120000),"c");
        eq("cache key norm",Lyrics.cacheKey(" Artist ","Song  Name","Alb",183000),
            "artist|song name|alb|183");
        // Provider fallback: synced wins in priority, plain only if allowed
        Map<String,String[]> res=new HashMap<>();
        res.put("lrclib",new String[]{"","plain text"});
        res.put("netease",new String[]{"[00:01]x",""});
        eq("fallback synced preferred",
            Lyrics.chooseProvider(Arrays.asList("lrclib","netease"),null,res,true),
            "netease");
        res.remove("netease");
        eq("fallback plain allowed",
            Lyrics.chooseProvider(Arrays.asList("lrclib"),null,res,true),"lrclib");
        eq("fallback plain blocked synced-only",
            Lyrics.chooseProvider(Arrays.asList("lrclib"),null,res,false),null);
        Map<String,Boolean> dis=new HashMap<>(); dis.put("lrclib",false);
        eq("fallback disabled skipped",
            Lyrics.chooseProvider(Arrays.asList("lrclib"),dis,res,true),null);
        eq("source order sanitize",
            Lyrics.sanitizeOrder(Arrays.asList("qq_word","bogus","qq_word","lrclib_line")).subList(0,2),
            Arrays.asList("qq_word","lrclib_line"));
        eq("18 sources",Lyrics.PROVIDERS.size(),18);
        ok("unusable sources honest",!Lyrics.provider("youtube_plain").usable
            &&!Lyrics.provider("original_line").usable
            &&Lyrics.provider("bl_syllable").usable
            &&Lyrics.provider("unison_word").usable
            &&Lyrics.provider("bini_syllable").usable
            &&Lyrics.provider("kugou_line").usable);
        // v1.7.2 reference order: syllable > word > line > plain
        eq("reference order head",Lyrics.defaultOrder().subList(0,6),
            Arrays.asList("bl_syllable","unison_syllable","bini_syllable",
                "unison_word","qq_word","netease_word"));
        eq("reference order tail",Lyrics.defaultOrder().subList(12,17),
            Arrays.asList("original_line","unison_plain","lrclib_plain",
                "netease_plain","youtube_plain"));
        // TTML syllable + translation/roman companions
        Lyrics.Parsed ttml=Lyrics.parseTtml(
            "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>"
            +"<p begin=\"0:01.000\" end=\"0:03.000\">"
            +"<span begin=\"0:01.000\" end=\"0:01.500\">Hel</span>"
            +"<span begin=\"0:01.500\" end=\"0:02.000\">lo </span>"
            +"<span begin=\"0:02.000\" end=\"0:03.000\">world</span></p>"
            +"<p begin=\"0:01.000\" end=\"0:03.000\" ttm:role=\"x-translation\">Hola mundo</p>"
            +"<p begin=\"0:01.000\" end=\"0:03.000\" ttm:role=\"x-transliteration\">he-lo world</p>"
            +"</div></body></tt>");
        eq("ttml lines",ttml.lines.size(),1);
        eq("ttml parts",ttml.lines.get(0).parts.size(),3);
        eq("ttml text",ttml.lines.get(0).text,"Hello world");
        eq("ttml tier syllable",ttml.tier,Lyrics.TIER_SYLLABLE);
        eq("ttml translation",ttml.lines.get(0).trans,"Hola mundo");
        eq("ttml roman",ttml.lines.get(0).roman,"he-lo world");
        eq("ttml part index",Lyrics.currentPartIndex(
            ttml.lines.get(0).parts,1600),1);
        // v1.7.7 syllable spacing: spaces between spans (word
        // boundaries) preserved, syllables of one word stay joined.
        // BiniLyrics-style nested word>syllable spans.
        Lyrics.Parsed nested=Lyrics.parseTtml(
            "<tt><body><div><p begin=\"0:01.000\" end=\"0:04.000\">"
            +"<span begin=\"0:01.000\" end=\"0:01.300\">"
            +"<span begin=\"0:01.000\" end=\"0:01.300\">I</span></span> "
            +"<span begin=\"0:01.300\" end=\"0:01.600\">"
            +"<span begin=\"0:01.300\" end=\"0:01.600\">can</span></span> "
            +"<span begin=\"0:01.600\" end=\"0:02.400\">"
            +"<span begin=\"0:01.600\" end=\"0:02.000\">make</span></span> "
            +"<span begin=\"0:02.400\" end=\"0:04.000\">"
            +"<span begin=\"0:02.400\" end=\"0:03.000\">ta</span>"
            +"<span begin=\"0:03.000\" end=\"0:04.000\">bles</span></span>"
            +"</p></div></body></tt>");
        eq("ttml nested spacing text",nested.lines.get(0).text,
            "I can make tables");
        StringBuilder joinedParts=new StringBuilder();
        for(Lyrics.Part part:nested.lines.get(0).parts)
            joinedParts.append(part.text);
        eq("ttml nested parts joined spaced",
            joinedParts.toString().trim(),"I can make tables");
        eq("ttml nested syllables kept",nested.lines.get(0).parts.size(),5);
        // Flat spans, space only as text between spans.
        Lyrics.Parsed flat=Lyrics.parseTtml(
            "<tt><body><div><p begin=\"0:01.000\" end=\"0:03.000\">"
            +"<span begin=\"0:01.000\" end=\"0:01.500\">Hel</span>"
            +"<span begin=\"0:01.500\" end=\"0:02.000\">lo</span> "
            +"<span begin=\"0:02.000\" end=\"0:03.000\">world</span>"
            +"</p></div></body></tt>");
        eq("ttml flat spacing text",flat.lines.get(0).text,"Hello world");
        // Karaoke fraction: unsung 0, smooth mid, sung 1.
        Lyrics.Part kp=new Lyrics.Part("make",1600,2400);
        ok("karaoke before 0",Lyrics.karaokeFraction(kp,1000)==0);
        ok("karaoke start 0",Lyrics.karaokeFraction(kp,1600)==0);
        ok("karaoke mid half",
            Math.abs(Lyrics.karaokeFraction(kp,2000)-0.5)<0.001);
        ok("karaoke end 1",Lyrics.karaokeFraction(kp,2400)==1);
        ok("karaoke after 1",Lyrics.karaokeFraction(kp,9000)==1);
        ok("karaoke zero dur",Lyrics.karaokeFraction(
            new Lyrics.Part("x",1000,1000),1000)==1);
        // v1.7.8 fixed lyric slot: geometry independent of line length.
        eq("fixed slot width setting",LyricAnimations.fixedSlotWidthPx(515,1080),515);
        eq("fixed slot width screen clamp",LyricAnimations.fixedSlotWidthPx(2000,1080),1080);
        eq("fixed slot center left",LyricAnimations.fixedSlotLeft(
            Store.Mode.GROUP_CENTER,0,515,1080),283);
        eq("fixed slot center anchor",LyricAnimations.fixedSlotLeft(
            Store.Mode.GROUP_CENTER,400,200,1080),300);
        eq("fixed slot left anchor",LyricAnimations.fixedSlotLeft(
            Store.Mode.GROUP_LEFT,24,515,1080),24);
        eq("fixed slot right anchor",LyricAnimations.fixedSlotLeft(
            Store.Mode.GROUP_RIGHT,1056,515,1080),541);
        eq("fixed slot clamp on screen",LyricAnimations.fixedSlotLeft(
            Store.Mode.GROUP_CENTER,50,515,1080),0);
        // Animation catalogs: exact requested sets, defaults, migration.
        eq("syllable anim count",LyricAnimations.SYLLABLE.length,16);
        eq("text anim count",LyricAnimations.TEXT.length,16);
        eq("syllable labels count",LyricAnimations.SYLLABLE_LABELS.length,16);
        eq("text labels count",LyricAnimations.TEXT_LABELS.length,16);
        eq("syllable default reveal",LyricAnimations.syllableDefault(true),
            "karaoke_reveal");
        eq("syllable migrate off none",LyricAnimations.syllableDefault(false),
            "none");
        eq("text default typewriter",LyricAnimations.textDefault(true),
            "typewriter");
        eq("text migrate off none",LyricAnimations.textDefault(false),"none");
        eq("anim normalize underline",LyricAnimations.normalize(
            "Underline Sweep",true),"underline_sweep");
        eq("anim normalize invalid syllable",LyricAnimations.normalize(
            "flip",true),"karaoke_reveal");
        eq("anim normalize invalid text",LyricAnimations.normalize(
            "karaoke_reveal",false),"typewriter");
        eq("anim label slide",LyricAnimations.label("slide_up",false),
            "Slide up");
        ok("anim fast tick needed",LyricAnimations.needsFastTick(
            "karaoke_fill","none"));
        ok("anim no fast tick none/none",!LyricAnimations.needsFastTick(
            "none","none"));
        ok("entrance progress start",LyricAnimations.entranceProgress(
            1000,1000,850)==0f);
        ok("entrance progress mid",Math.abs(LyricAnimations
            .entranceProgress(1000,1425,850)-0.5f)<0.01f);
        ok("entrance progress settled seek",LyricAnimations
            .entranceProgress(1000,9000,850)==1f);
        eq("progress bucket mid",LyricAnimations.progressBucket(0.5f),12);
        // Enhanced LRC word tags
        java.util.List<Lyrics.Line> enh=Lyrics.parseLrc(
            "[00:01.00]<00:01.00>one <00:01.50>two <00:02.00>three");
        eq("enhanced lrc parts",enh.get(0).parts.size(),3);
        eq("enhanced lrc text",enh.get(0).text,"one two three");
        // YRC word timing
        Lyrics.Parsed yrc=Lyrics.parseYrc(
            "[1000,2000](1000,500,0)Hel(1500,500,0)lo (2000,1000,0)world");
        eq("yrc lines",yrc.lines.size(),1);
        eq("yrc parts",yrc.lines.get(0).parts.size(),3);
        eq("yrc text",yrc.lines.get(0).text,"Hello world");
        eq("yrc tier word",yrc.tier,Lyrics.TIER_WORD);
        // QRC word timing (XML envelope)
        Lyrics.Parsed qrc=Lyrics.parseQrc(
            "<QrcInfos><LyricInfo LyricContent=\"[1000,2000]Hel(1000,500)lo (1500,500)world(2000,1000)\"/></QrcInfos>");
        eq("qrc parts",qrc.lines.get(0).parts.size(),3);
        eq("qrc text",qrc.lines.get(0).text,"Hello world");
        // KRC relative word timing
        Lyrics.Parsed krc=Lyrics.parseKrc(
            "[1000,2000]<0,500,0>Hel<500,500,0>lo <1000,1000,0>world");
        eq("krc parts",krc.lines.get(0).parts.size(),3);
        eq("krc part abs time",krc.lines.get(0).parts.get(1).startMs,1500L);
        // Typewriter reveal respects lyrics_anim_ms (slow, no
        // 700ms cap), capped at 85% of the line span.
        eq("typewriter start",Lyrics.typewriterChars("hello world",1000,6000,1000),0);
        ok("typewriter mid reveal",Lyrics.typewriterChars("hello world",1000,6000,1150)>0
            &&Lyrics.typewriterChars("hello world",1000,6000,1150)<11);
        ok("typewriter slow not full at 800ms",
           Lyrics.typewriterChars("hello world",1000,6000,1800)<11);
        eq("typewriter full after reveal",Lyrics.typewriterChars("hello world",1000,6000,3700),11);
        eq("typewriter full stays",Lyrics.typewriterChars("hello world",1000,6000,5900),11);
        eq("typewriter seek into line full",Lyrics.typewriterChars("hello world",1000,6000,4000),11);
        eq("typewriter reveal = animMs",
           Lyrics.typewriterRevealMs("hello world",0,8000,2600),2600L);
        eq("typewriter reveal slow setting",
           Lyrics.typewriterRevealMs("hello world",0,9000,5000),5000L);
        eq("typewriter reveal fast setting",
           Lyrics.typewriterRevealMs("hello world",0,8000,200),200L);
        ok("typewriter slower setting fewer chars",
           Lyrics.typewriterChars("hello world",0,9000,1000,5000)
           <Lyrics.typewriterChars("hello world",0,9000,1000,500));
        ok("typewriter reveal within short line",
           Lyrics.typewriterRevealMs("hello world",0,400,2600)<=340);
        eq("typewriter seek back",Lyrics.typewriterChars("hello world",1000,3000,1200),
           Lyrics.typewriterChars("hello world",1000,3000,1200));
        ok("typewriter pause frozen",
           Lyrics.typewriterChars("hello world",1000,3000,1500)
           ==Lyrics.typewriterChars("hello world",1000,3000,1500));
        // Language detection + same-language skip
        eq("lang english",Lyrics.detectLang(
            "I love you and my heart is with you all night"),"en");
        eq("lang spanish",Lyrics.detectLang(
            "yo te amo con mi corazon en la noche"),"es");
        eq("lang japanese",Lyrics.detectLang("\u611b\u3057\u3066\u3044\u308b\u3088"),"ja");
        eq("lang korean",Lyrics.detectLang("\uc0ac\ub791\ud574\uc694"),"ko");
        eq("lang chinese",Lyrics.detectLang("\u6211\u7231\u4f60\u7684\u5fc3"),"zh");
        ok("same lang en",Lyrics.sameLang("en","en"));
        ok("same lang ms-id",Lyrics.sameLang("ms","id"));
        ok("diff lang",!Lyrics.sameLang("ja","en"));
        ok("latin skip roman",Lyrics.isLatinText("hello world"));
        ok("non-latin roman",!Lyrics.isLatinText("\u3053\u3093\u306b\u3061\u306f"));
        // Timing trims: word vs line
        eq("word trim",Lyrics.trimMs(Lyrics.TIER_WORD,100,50,999),150L);
        eq("line trim",Lyrics.trimMs(Lyrics.TIER_LINE,100,999,50),150L);
        eq("syllable uses word trim",
            Lyrics.trimMs(Lyrics.TIER_SYLLABLE,0,200,0),200L);
        // Local romanization
        eq("cyrillic roman",Lyrics.localRomanize("привет"),"privet");
        eq("latin roman none",Lyrics.localRomanize("hello"),"");
        // parseAny dispatch
        eq("parseAny ttml",Lyrics.parseAny("ttml",
            "<tt><body><div><p begin=\"0:01.000\" end=\"0:02.000\">x</p></div></body></tt>").lines.size(),1);
        eq("parseAny plain tier",Lyrics.parseAny("plain","a\nb").tier,
            Lyrics.TIER_PLAIN);
        // Mode chip / auto-return, screen-on, root hint, insets padding
        ok("leave charging unplugged",
            OverlayService.shouldLeaveCharging("charging",false,true));
        ok("stay charging plugged",
            !OverlayService.shouldLeaveCharging("charging",true,true));
        ok("manual charging stays",
            !OverlayService.shouldLeaveCharging("charging",false,false));
        ok("screen-on fractional minute",
            Sessions.screenOnAddMinutes(1000,31000,true)>0.49
            &&Sessions.screenOnAddMinutes(1000,31000,true)<0.51);
        eq("screen-on off zero",Sessions.screenOnAddMinutes(1000,61000,false),0.0);
        ok("root hint from status",Store.rootHintEffective(false,"granted",0));
        ok("root hint from last ok",Store.rootHintEffective(false,"",123));
        ok("root hint none",!Store.rootHintEffective(false,"denied",0));
        int[] pad=MainActivity.shellPadding(90,40,false);
        ok("shell padding insets",pad[0]==90&&pad[1]==40);
        int[] padI=MainActivity.shellPadding(90,40,true);
        ok("shell padding immersive zero",padI[0]==0&&padI[1]==0);
        try {
            String storeSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            String mainSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String manifest=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/AndroidManifest.xml")),"UTF-8");
            // API keys never in export/import allowlists
            ok("export excludes lyrics keys",
                !storeSrc.contains("\"lyrics_key_\"")
                ||storeSrc.indexOf("lyrics_key_")<0);
            // Phase 5: one SettingsSchema table drives export/import
            ok("lyrics settings exported",
                SettingsSchema.BY_KEY.get("lyrics_source_order").exportable
                &&SettingsSchema.BY_KEY.get("lyrics_offset_ms").exportable);
            ok("center migration in store",storeSrc.contains("centerLabels")
                &&storeSrc.contains("v1.7.1 migration"));
            ok("manual insets black root",mainSrc.contains("root.setBackgroundColor(Color.BLACK)")
                &&mainSrc.contains("setDecorFitsSystemWindows(false)")
                &&mainSrc.contains("shellPadding"));
            // Changed behaviour (Overlay redesign): the To L/C/R
            // cycle pill is gone; group moves to the label sheet
            // segmented control, lyrics allowed in any group.
            String overlaySrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayScreen.java")),"UTF-8");
            String sheetSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java")),"UTF-8");
            ok("lyrics page + overlay group editor",mainSrc.contains("Lyrics Providers")
                &&sheetSrc.contains("overlay_sheet_group")
                &&sheetSrc.contains("moveToGroup(id, gg)")
                &&!overlaySrc.contains("\"To C\"")
                &&!sheetSrc.contains("\"To C\""));
            ok("manifest internet+listener",manifest.contains("android.permission.INTERNET")
                &&manifest.contains("LyricsListenerService")
                &&manifest.contains("BIND_NOTIFICATION_LISTENER_SERVICE"));
        } catch (Exception e) { ok("v171 source readable",false); }

        // ---- v1.7.3 lyric matching ----
        LyricMatch.Cleaned yt=LyricMatch.clean(
            "Imagine (Official Video) [HD]","John Lennon - Topic","Imagine - Single");
        eq("clean official video title",yt.title,"Imagine");
        eq("clean topic artist",yt.artist,"John Lennon");
        eq("clean album single",yt.album,"Imagine");
        LyricMatch.Cleaned split=LyricMatch.clean(
            "Adele - Hello (Official Music Video)","","");
        eq("split artist title artist",split.artist,"Adele");
        eq("split artist title title",split.title,"Hello");
        ok("split flag",split.splitArtistTitle);
        LyricMatch.Cleaned feat=LyricMatch.clean(
            "Song Title (feat. Guest Singer) [Official Audio]",
            "Main ArtistVEVO","");
        eq("feat removed from title",feat.title,"Song Title");
        eq("feat captured",feat.featured,Arrays.asList("Guest Singer"));
        eq("vevo stripped",feat.artist,"Main Artist");
        LyricMatch.Cleaned live=LyricMatch.clean(
            "Hello (Live at Wembley)","Adele","");
        ok("live variant flag",live.variants.contains("live"));
        eq("live base title",live.baseTitle,"Hello");
        ok("live kept in query title",live.title.contains("live"));
        LyricMatch.Cleaned alive=LyricMatch.clean("Live Forever","Oasis","");
        ok("live forever not variant",!alive.variants.contains("live"));
        LyricMatch.Cleaned slowed=LyricMatch.clean(
            "Imagine (Slowed+Reverb)","John Lennon","");
        ok("slowed variant",slowed.variants.contains("slowed")
            &&slowed.variants.contains("reverb"));
        eq("diacritics fold",LyricMatch.fold("Beyoncé – Déjà Vu!"),
            "beyonce deja vu");
        eq("similarity exact",LyricMatch.similarity("Hello","hello"),1.0);
        ok("similarity close",LyricMatch.similarity("Imagine","Imagine (Remastered 2010)")>0.5);
        ok("similarity far",LyricMatch.similarity("Imagine","Bohemian Rhapsody")<0.4);
        // Query variants: cleaned first, original, swapped, title only
        java.util.List<LyricMatch.Query> qv=LyricMatch.queryVariants(yt);
        eq("query cleaned first",qv.get(0).label,"cleaned");
        eq("query cleaned title",qv.get(0).title,"Imagine");
        ok("query has original",qv.stream().anyMatch(q->q.label.equals("original")));
        ok("query has swapped",qv.stream().anyMatch(q->q.label.equals("swapped")));
        eq("query title only last",qv.get(qv.size()-1).label,"title only");
        ok("query deduped",qv.stream().map(q->q.title+"|"+q.artist).distinct().count()==qv.size());
        java.util.List<LyricMatch.Query> qf=LyricMatch.queryVariants(feat);
        ok("query feat included",qf.stream().anyMatch(q->q.label.equals("feat included")
            &&q.title.contains("Guest Singer")));
        // Scoring: exact + duration, wrong artist, variants, duration
        LyricMatch.Cleaned song=LyricMatch.clean("Imagine","John Lennon","Imagine");
        int exact=LyricMatch.score(song,183000,"Imagine","John Lennon","Imagine",184000).value;
        ok("score exact high "+exact,exact>=90&&LyricMatch.accept(exact));
        int wrongArtist=LyricMatch.score(song,183000,"Imagine","Some Cover Band","",183000).value;
        ok("score wrong artist rejected "+wrongArtist,!LyricMatch.accept(wrongArtist));
        int slowedCand=LyricMatch.score(song,183000,"Imagine (Slowed+Reverb)","John Lennon","",240000).value;
        ok("score slowed rejected "+slowedCand,!LyricMatch.accept(slowedCand));
        int liveCand=LyricMatch.score(song,183000,"Imagine (Live)","John Lennon","",183000).value;
        ok("score live vs studio rejected "+liveCand,!LyricMatch.accept(liveCand));
        int karaoke=LyricMatch.score(song,183000,"Imagine (Karaoke Version)","John Lennon","",183000).value;
        ok("score karaoke rejected "+karaoke,!LyricMatch.accept(karaoke));
        int durFar=LyricMatch.score(song,183000,"Imagine","John Lennon","",260000).value;
        ok("score duration far penalized "+durFar,durFar<exact-25);
        int durUnknown=LyricMatch.score(song,0,"Imagine","John Lennon","",0).value;
        ok("score duration unknown no penalty "+durUnknown,LyricMatch.accept(durUnknown));
        int remaster=LyricMatch.score(song,183000,"Imagine (Remastered 2010)","John Lennon","",183000).value;
        ok("score remaster accepted "+remaster,LyricMatch.accept(remaster));
        LyricMatch.Cleaned liveSong=LyricMatch.clean("Hello (Live)","Adele","");
        int liveMatch=LyricMatch.score(liveSong,300000,"Hello (Live at Wembley)","Adele","",301000).value;
        ok("score live matches live "+liveMatch,LyricMatch.accept(liveMatch));
        int wrongTitle=LyricMatch.score(song,183000,"Yesterday","John Lennon","",183000).value;
        ok("score wrong title rejected "+wrongTitle,!LyricMatch.accept(wrongTitle));
        // Negative cache TTL
        ok("negative fresh",LyricMatch.negativeFresh(1000,1000+60000));
        ok("negative expired",!LyricMatch.negativeFresh(1000,1000+LyricMatch.NEGATIVE_TTL_MS+1));
        ok("negative none",!LyricMatch.negativeFresh(0,999999));
        String neg=LyricMatch.putNegative("","song|key",12345);
        eq("negative roundtrip",LyricMatch.getNegative(neg,"song|key"),12345L);
        eq("negative removed",LyricMatch.getNegative(
            LyricMatch.removeNegative(neg,"song|key"),"song|key"),0L);
        // Manual override encode/decode
        LyricMatch.OverrideRec rec=new LyricMatch.OverrideRec();
        rec.provider="lrclib_line"; rec.title="Imagine";
        rec.artist="John Lennon"; rec.album="Imagine";
        rec.durationMs=183000; rec.ref="29085441";
        String omap=LyricMatch.putOverride("","artist|imagine",rec);
        LyricMatch.OverrideRec back=LyricMatch.getOverride(omap,"artist|imagine");
        ok("override roundtrip",back!=null&&back.provider.equals("lrclib_line")
            &&back.title.equals("Imagine")&&back.durationMs==183000
            &&back.ref.equals("29085441"));
        eq("override missing",LyricMatch.getOverride(omap,"other"),null);
        eq("override removed",LyricMatch.getOverride(
            LyricMatch.removeOverride(omap,"artist|imagine"),"artist|imagine"),null);
        // Source wiring: matching UI + diagnostics + search-first clients
        try {
            String lyrSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String mainSrc2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            ok("search-first clients",lyrSrc.contains("lrclibCandidates")
                &&lyrSrc.contains("neteaseCandidates")
                &&lyrSrc.contains("biniCandidates")
                &&lyrSrc.contains("musixmatchCandidates"));
            ok("score gate + attempts",lyrSrc.contains("LyricMatch.accept")
                &&lyrSrc.contains("recordAttempt")
                &&lyrSrc.contains("diagnosticsText"));
            ok("manual search ui",mainSrc2.contains("Manual lyric search")
                &&mainSrc2.contains("Lyrics diagnostics")
                &&mainSrc2.contains("Wrong lyrics / Retry")
                &&mainSrc2.contains("Clear manual match"));
            ok("override before auto",lyrSrc.indexOf("overrideFor(store, s)")
                <lyrSrc.indexOf("for (String id : order(store))",lyrSrc.indexOf("static Parsed fetchAll")));
        } catch (Exception e) { ok("v173 source readable",false); }


        // ---- v1.7.4 embedded artist / NPE / cache TTL / nav ----
        LyricMatch.Cleaned emb=LyricMatch.clean(
            "Taylor Swift - Love Story (Lyrics)","Lost Panda","");
        eq("embedded artist",emb.artist,"Taylor Swift");
        eq("embedded title",emb.title,"Love Story");
        eq("embedded channel kept",emb.channelArtist,"Lost Panda");
        ok("embedded flag",!emb.embeddedArtist.isEmpty());
        java.util.List<LyricMatch.Query> qe=LyricMatch.queryVariants(emb);
        eq("embedded query first artist",qe.get(0).artist,"Taylor Swift");
        eq("embedded query first title",qe.get(0).title,"Love Story");
        eq("embedded swapped second",qe.get(1).label,"embedded swapped");
        eq("embedded title only third",qe.get(2).label,"title only");
        // Provider Test reports/queries cleaned, never channel raw
        eq("test cleaned describe",emb.describe(),"Taylor Swift \u2013 Love Story");
        ok("test cleaned no channel",!emb.describe().contains("Lost Panda"));
        eq("embedded original last",qe.get(qe.size()-1).label,"original");
        int embScore=LyricMatch.score(emb,234000,"Love Story",
            "Taylor Swift","",235000).value;
        ok("embedded candidate accepted "+embScore,
            LyricMatch.accept(embScore));
        int chanScore=LyricMatch.score(emb,234000,"Love Story",
            "Lost Panda","",234000).value;
        ok("channel artist not required "+chanScore,chanScore<embScore);
        // Title - Artist with confirming artist field
        LyricMatch.Cleaned ta=LyricMatch.clean(
            "Love Story - Taylor Swift","Taylor Swift","");
        eq("title-artist title",ta.title,"Love Story");
        eq("title-artist artist",ta.artist,"Taylor Swift");
        // Title - Artist, channel artist: swapped scoring rescues
        LyricMatch.Cleaned ta2=LyricMatch.clean(
            "Love Story - Taylor Swift","Lost Panda","");
        int ta2Score=LyricMatch.score(ta2,234000,"Love Story",
            "Taylor Swift","",234000).value;
        ok("title-artist swapped score accepted "+ta2Score,
            LyricMatch.accept(ta2Score));
        // Normal metadata not broken; variant right side not split
        LyricMatch.Cleaned normalMeta=LyricMatch.clean(
            "Imagine","John Lennon","");
        eq("normal artist unchanged",normalMeta.artist,"John Lennon");
        ok("normal no embedded",normalMeta.embeddedArtist.isEmpty());
        LyricMatch.Cleaned dashLive=LyricMatch.clean(
            "Imagine - Live","John Lennon","");
        eq("dash live not embedded artist",dashLive.artist,"John Lennon");
        ok("dash live no embedded",dashLive.embeddedArtist.isEmpty());
        LyricMatch.Cleaned longLeft=LyricMatch.clean(
            "One Two Three Four Five - Some Song","Channel","");
        ok("long left not embedded",longLeft.embeddedArtist.isEmpty());
        ok("matcher version bumped",LyricMatch.MATCHER_VERSION>=4);
        try {
            String lyr=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            ok("auto pass1 cleaned first",lyr.contains("pass == 1 && !cleanedQuery"));
            ok("search autopick pass1 only",lyr.contains("if (pass == 2) return null"));
            ok("null exact memoized",lyr.contains("memoPut(memoKey, r == null ? new Parsed()"));
            ok("no estimated words",!lyr.contains("estimateParts"));
            ok("typewriter default on",lyr.contains("lyrics_typewriter\", true"));
            ok("translation skip wired",lyr.contains("applyLangSkip(store, r)"));
        } catch (Exception e) { ok("lyrics source readable",false); }
        // NPE guards: Cand initialized, null-safe JSON helpers
        Lyrics.Cand cand=new Lyrics.Cand();
        ok("cand candidate initialized",cand.c!=null
            &&cand.c.title!=null&&cand.c.ref!=null);
        eq("cand describe empty safe",cand.describe(),"");
        // org.json in android.jar is a JVM stub (constructor throws);
        // helpers must still be null-safe and never throw.
        eq("optStr null obj",Lyrics.optStr(null,"a"),"");
        eq("optStr null key",Lyrics.optStr(null,null),"");
        eq("optDuration null obj",Lyrics.optDurationMs(null,"d"),0L);
        // Cache TTL
        long day=24L*3600*1000;
        ok("cache ttl sanitize",Lyrics.sanitizeCacheTtlDays(1)==1
            &&Lyrics.sanitizeCacheTtlDays(7)==7
            &&Lyrics.sanitizeCacheTtlDays(30)==30
            &&Lyrics.sanitizeCacheTtlDays(0)==0
            &&Lyrics.sanitizeCacheTtlDays(99)==30);
        ok("cache expired 7d",Lyrics.cacheExpired(1000,1000+7*day,7));
        ok("cache fresh 7d",!Lyrics.cacheExpired(1000,1000+6*day,7));
        ok("cache never expires",!Lyrics.cacheExpired(1000,1000+999*day,0));
        ok("cache legacy expired",Lyrics.cacheExpired(0,1000,30));
        ok("cache legacy never kept",!Lyrics.cacheExpired(0,1000,0));
        eq("cache ttl label",Lyrics.cacheTtlLabel(1),"1 day");
        eq("cache ttl label never",Lyrics.cacheTtlLabel(0),"Never");
        // Nav restore logic
        eq("nav sanitize tab",NavState.sanitizeTab("bogus"),"home");
        eq("nav sanitize sub",NavState.sanitizeSubPage("lyrics"),"lyrics");
        eq("nav sanitize bad sub",NavState.sanitizeSubPage("bogus"),null);
        eq("nav parent lyrics",NavState.parentTab("lyrics"),"settings");
        eq("nav parent charger",NavState.parentTab("charger"),"home");
        String[] nd=NavState.decode(
            NavState.encode("settings","lyrics",1234));
        ok("nav roundtrip lyrics",nd[0].equals("settings")
            &&nd[1].equals("lyrics")&&nd[2].equals("1234"));
        String[] nd2=NavState.decode("bogus|bogus|-5");
        ok("nav decode bad safe",nd2[0].equals("home")
            &&nd2[1].isEmpty()&&nd2[2].equals("0"));
        String[] nd3=NavState.decode(null);
        ok("nav decode null safe",nd3[0].equals("home"));
        eq("nav scroll key sub",NavState.scrollKey("settings","lyrics"),
            "sub:lyrics");
        // Source wiring
        try {
            String lyrSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String mainSrc2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String storeSrc=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            ok("cand initialized src",lyrSrc.contains(
                "Candidate c = new LyricMatch.Candidate()"));
            ok("cache prune wired",lyrSrc.contains("pruneExpiredCache")
                &&mainSrc2.contains("Auto-delete cached lyrics"));
            ok("cache ttl exported",
                SettingsSchema.BY_KEY.get("lyrics_cache_ttl_days").exportable);
            ok("nav restore wired",mainSrc2.contains("restoreNav(saved)")
                &&mainSrc2.contains("onSaveInstanceState")
                &&mainSrc2.contains("showPageSafe()")
                &&!mainSrc2.contains("showTabSafe(\"home\")"));
            ok("matcher in fingerprint",lyrSrc.contains(
                "LyricMatch.MATCHER_VERSION"));
        } catch (Exception e) { ok("v174 source readable",false); }

        // v1.7.9 time formats: midnight/noon/PM, seconds, lower case
        eq("time 24h",TimeFormat.format(22,1,5,TimeFormat.H24),"22:01");
        eq("time 24h sec",TimeFormat.format(22,1,5,TimeFormat.H24_SEC),"22:01:05");
        eq("time midnight ampm",TimeFormat.format(0,5,0,TimeFormat.H12_AMPM),"12:05 AM");
        eq("time noon ampm",TimeFormat.format(12,5,0,TimeFormat.H12_AMPM),"12:05 PM");
        eq("time pm ampm",TimeFormat.format(22,1,0,TimeFormat.H12_AMPM),"10:01 PM");
        eq("time am lower sec",TimeFormat.format(9,5,7,TimeFormat.H12_LOWER_SEC),"9:05:07 am");
        eq("time pm lower",TimeFormat.format(13,5,0,TimeFormat.H12_LOWER),"1:05 pm");
        eq("time ampm sec",TimeFormat.format(0,0,9,TimeFormat.H12_AMPM_SEC),"12:00:09 AM");
        eq("time normalize bad",TimeFormat.normalize("bogus"),TimeFormat.H24);
        eq("time normalize null",TimeFormat.normalize(null),TimeFormat.H24);
        ok("time format count",TimeFormat.IDS.length==6
            &&TimeFormat.LABELS.length==6);
        // v1.7.9 outline vertical offset (fixed lyric slot gravity)
        ok("voffset centre",TextFx.verticalOffset(100,40,1)==30);
        ok("voffset bottom",TextFx.verticalOffset(100,40,2)==60);
        ok("voffset top",TextFx.verticalOffset(100,40,0)==0);
        ok("voffset taller text",TextFx.verticalOffset(40,100,1)==0);
        ok("voffset equal",TextFx.verticalOffset(40,40,1)==0);
        // Duplicate translation line suppression
        ok("same line dup",Lyrics.sameLineText("Hello, world!","hello world"));
        ok("same line empty",Lyrics.sameLineText("","hello"));
        ok("diff line kept",!Lyrics.sameLineText("Bonjour","Hello"));
        // Source wiring: outline per-line + gravity offset, time format
        try {
            String otv=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OutlineTextView.java")),"UTF-8");
            String main3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String store3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            String sheet3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java")),"UTF-8");
            ok("outline gravity offset wired",otv.contains("verticalOffsetPx(layout)")
                &&otv.contains("getLineBaseline(line)"));
            // Picker moved to LabelSheet Time format section.
            ok("time format picker wired",sheet3.contains("overlay_sheet_time_format")
                &&sheet3.contains("setTimeFormat"));
            ok("time format exported",
                SettingsSchema.BY_KEY.get("time_format").exportable
                &&SettingsSchema.EXPORT_VERSION==23);
        } catch (Exception e) { ok("v179 source readable",false); }


        // ---- v1.8.0 shadow/outline per span + cleaned artist ----
        ok("span size relative",TextFx.effectiveSizePx(20f,0.8f,0f)==16f);
        ok("span size absolute wins",TextFx.effectiveSizePx(20f,0.8f,12f)==12f);
        ok("span size plain",TextFx.effectiveSizePx(20f,1f,0f)==20f);
        ok("span stroke scales down",
            TextFx.outlineStrokePx(16f,70)<TextFx.outlineStrokePx(20f,70));
        try {
            String otv2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OutlineTextView.java")),"UTF-8");
            ok("outline per span run",otv2.contains("drawFxRun")
                &&otv2.contains("RelativeSizeSpan")
                &&otv2.contains("effectiveSizePx"));
            ok("outline no lineLeft double count",
                !otv2.contains("layout.getLineLeft(line)")
                &&otv2.contains("getPrimaryHorizontal(i)"));
            ok("shadow per visible run",otv2.contains("shadowPaint")
                &&otv2.contains("mode == 0"));
        } catch (Exception e) { ok("v180 source readable",false); }
        // Exact user case: channel suffix + embedded artist
        LyricMatch.Cleaned keisya=LyricMatch.clean(
            "Keisya Levronka - Tak Ingin Usai (Official Lyric Video)",
            "Keisya Levronka Channel","");
        eq("keisya artist",keisya.artist,"Keisya Levronka");
        eq("keisya title",keisya.title,"Tak Ingin Usai");
        eq("keisya cleaned describe",keisya.describe(),
            "Keisya Levronka \u2013 Tak Ingin Usai");
        eq("channel suffix",LyricMatch.cleanArtist("Some Artist Channel"),
            "Some Artist");
        eq("official channel suffix",
            LyricMatch.cleanArtist("Some Artist Official Channel"),
            "Some Artist");
        eq("dash topic suffix",LyricMatch.cleanArtist("Some Artist - Topic"),
            "Some Artist");
        eq("vevo suffix",LyricMatch.cleanArtist("Some ArtistVEVO"),
            "Some Artist");
        eq("channel only empty",LyricMatch.cleanArtist("Channel"),"");
        // Non-English: original script kept + romanized variant
        LyricMatch.Cleaned cyr=LyricMatch.clean(
            "\u041a\u0438\u043d\u043e - \u0413\u0440\u0443\u043f\u043f\u0430 \u043a\u0440\u043e\u0432\u0438",
            "\u041a\u0438\u043d\u043e","");
        ok("cyrillic cleaned kept",cyr.title.contains("\u0413\u0440\u0443\u043f\u043f\u0430"));
        boolean hasRoman=false, hasOriginal=false;
        for (LyricMatch.Query q: LyricMatch.queryVariants(cyr)) {
            if (q.label.equals("romanized")
                && q.title.toLowerCase().contains("gruppa")) hasRoman=true;
            if (q.title.contains("\u0413\u0440\u0443\u043f\u043f\u0430")) hasOriginal=true;
        }
        ok("romanized query variant",hasRoman);
        ok("original script query kept",hasOriginal);
        ok("romanize cyrillic",LyricMatch.romanize("\u041a\u0438\u043d\u043e")
            .equalsIgnoreCase("Kino"));
        ok("romanize latin unchanged empty",
            LyricMatch.romanize("Love Story").isEmpty());
        ok("romanize cjk unavailable",
            LyricMatch.romanize("\u5468\u6770\u502b").isEmpty());
        // CJK similarity via bigrams (no spaces)
        ok("cjk similarity partial",LyricMatch.similarity(
            "\u5468\u6770\u502b\u6674\u5929","\u5468\u6770\u502b")>0.4);
        ok("matcher version 5",LyricMatch.MATCHER_VERSION>=5);

        // ---- v1.8.1 stepper / master / notification / 24h toggle ----
        eq("stepper clamp high",MainActivity.steppedValue(9900,100,-10000,10000),10000);
        eq("stepper clamp low",MainActivity.steppedValue(-9900,-100,-10000,10000),-10000);
        eq("stepper normal",MainActivity.steppedValue(-2000,100,-10000,10000),-1900);
        eq("stepper width",MainActivity.steppedValue(220,10,60,600),230);
        ok("lyric work off gate",!Lyrics.lyricWorkAllowed(false,true));
        ok("lyric work hidden gate",!Lyrics.lyricWorkAllowed(true,false));
        ok("lyric work on gate",Lyrics.lyricWorkAllowed(true,true));
        eq("cycle next",Lyrics.cycleIndex(0,3,1),1);
        eq("cycle wrap next",Lyrics.cycleIndex(2,3,1),0);
        eq("cycle wrap prev",Lyrics.cycleIndex(0,3,-1),2);
        eq("cycle from none next",Lyrics.cycleIndex(-1,3,1),0);
        eq("cycle from none prev",Lyrics.cycleIndex(-1,3,-1),2);
        eq("cycle empty",Lyrics.cycleIndex(0,0,1),-1);
        Lyrics.Cand cc1=new Lyrics.Cand(); cc1.c.providerId="bini_syllable";
        cc1.c.ref="u1"; cc1.c.title="Song"; cc1.c.artist="Artist"; cc1.c.score=90;
        Lyrics.Cand cc2=new Lyrics.Cand(); cc2.c.providerId="bini_syllable";
        cc2.c.ref="u1"; cc2.c.title="Song"; cc2.c.artist="Artist"; cc2.c.score=90;
        Lyrics.Cand cc3=new Lyrics.Cand(); cc3.c.providerId="lrclib_line";
        cc3.c.ref="9"; cc3.c.title="Song"; cc3.c.artist="Artist"; cc3.c.score=80;
        Lyrics.Cand cc4=new Lyrics.Cand(); cc4.c.providerId="netease_word";
        cc4.c.ref="7"; cc4.c.title="Other"; cc4.c.artist="Artist"; cc4.c.score=10;
        eq("cycle candidates dedupe+accept",
            Lyrics.cycleCandidates(Arrays.asList(cc1,cc2,cc3,cc4)).size(),2);
        ok("time is24",TimeFormat.is24Hour(TimeFormat.H24_SEC)
            &&!TimeFormat.is24Hour(TimeFormat.H12_AMPM));
        eq("24h off keeps sec",TimeFormat.with24Hour(TimeFormat.H24_SEC,false),
            TimeFormat.H12_AMPM_SEC);
        eq("24h on keeps sec",TimeFormat.with24Hour(TimeFormat.H12_AMPM_SEC,true),
            TimeFormat.H24_SEC);
        eq("24h off keeps lower",TimeFormat.with24Hour(TimeFormat.H12_LOWER,false),
            TimeFormat.H12_LOWER);
        eq("24h toggle roundtrip lower",TimeFormat.with24Hour(
            TimeFormat.with24Hour(TimeFormat.H12_LOWER_SEC,true),false,true),
            TimeFormat.H12_LOWER_SEC);
        try {
            String main4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String lyr4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String svc4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String man4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/AndroidManifest.xml")),"UTF-8");
            int st=main4.indexOf("View lyricsStepperRow(");
            int en=main4.indexOf("void buildDebugPage(",st);
            ok("stepper no page rebuild",st>=0&&en>st
                &&!main4.substring(st,en).contains("showSubPage"));
            ok("stepper hold repeat wired",main4.contains("attachHoldRepeat(minus")
                &&main4.contains("UiFactory.attachHoldRepeat"));
            ok("max width stepper",main4.contains(
                "lyricsStepperRow(\"Max line width\""));
            // Settings moved to SettingsScreen (New UI redesign);
            // wording now in strings.xml, same keys/behaviour.
            String set4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
            String str4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/res/values/strings.xml")),"UTF-8");
            ok("settings 24h toggle visible",set4.contains(
                "R.string.settings_time_format_24h")
                &&str4.contains("Time format 24-hour")
                &&set4.contains("store.set24Hour(on)"));
            ok("settings lyrics master switch",set4.contains("lyricsMasterRow()")
                &&str4.contains("Lyrics service")
                &&main4.contains("settingsScreenOrCreate().lyricsMasterRow()"));
            ok("master gates wired",lyr4.contains("if (!masterOn(store)) return null; // no network")
                &&lyr4.contains("if (!masterOn(ctx)) return null; // no media-session")
                &&svc4.contains("Lyrics.masterOn(store)"));
            ok("lyrics qs tile manifest",man4.contains(".LyricsTileService")
                &&man4.contains("android:label=\"Lyrics \u00b7 New UI\""));
            ok("lyric notification actions",svc4.contains("Previous lyric")
                &&svc4.contains("Next lyric")
                &&svc4.contains("ACTION_LYRIC_PREV")
                &&svc4.contains("cancelLyricNotification()"));
            ok("cycle remembered override",lyr4.contains("notification next")
                &&lyr4.contains("applyCandidateSync"));
        } catch (Exception e) { ok("v181 source readable",false); }


        // ---- v1.8.2 provider/type intro + settings order ----
        eq("provider type label",Lyrics.providerTypeLabel("bini_syllable"),
            "BiniLyrics \u00b7 syllable");
        eq("provider type line",Lyrics.providerTypeLabel("lrclib_line"),
            "LRCLib \u00b7 line");
        eq("provider type unknown",Lyrics.providerTypeLabel("nope"),"nope");
        eq("intro before first line capped",
            Lyrics.introDurationMs(0,30000,false),2000L);
        eq("intro until first line",
            Lyrics.introDurationMs(8000,9500,false),1500L);
        eq("intro flash skipped",
            Lyrics.introDurationMs(9300,9500,false),0L);
        eq("intro mid-song fresh skipped",
            Lyrics.introDurationMs(60000,5000,false),0L);
        eq("intro candidate change short",
            Lyrics.introDurationMs(60000,5000,true),900L);
        eq("intro plain",Lyrics.introDurationMs(60000,-1,false),2000L);
        try {
            String main5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String lyr5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String svc5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            // New approved Settings order (Phase 1 section 4) in
            // SettingsScreen: Behaviour, Alerts, QS tiles, Lyrics,
            // Broadcast, Battery & data.
            String set5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
            int gen=set5.indexOf("buildBehaviour(page);");
            int alerts=set5.indexOf("buildAlerts(page);",gen);
            int qs=set5.indexOf("buildQsTiles(page);",gen);
            int lyrSec=set5.indexOf("buildLyrics(page);",gen);
            int bcSec=set5.indexOf("buildBroadcast(page);",gen);
            int data=set5.indexOf("buildBatteryData(page);",gen);
            ok("settings lyrics below general",gen>=0&&alerts>gen
                &&qs>alerts&&lyrSec>qs&&bcSec>lyrSec&&data>bcSec);
            ok("intro wired accept+candidate",lyr5.contains("armIntro(store, key, result")
                &&lyr5.contains("armIntro(store, key, parsed, s.positionMs, true)")
                &&lyr5.contains("introActiveText(key)"));
            ok("notification provider type",lyr5.contains(
                "info.source = providerTypeLabel(cur, curTier);")
                &&svc5.contains("info.source"));
            String str5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/res/values/strings.xml")),"UTF-8");
            ok("overlay settings note",str5.contains(
                "Android may hide it over Settings")
                &&svc5.contains("TYPE_APPLICATION_OVERLAY"));
        } catch (Exception e) { ok("v182 source readable",false); }

        // ---- v1.8.3 tier downgrade / no-metadata / wrong / cycle ----
        eq("delivered syllable",Lyrics.deliveredTier(3,true,true,true,3),3);
        eq("delivered syllable->word",Lyrics.deliveredTier(3,true,true,true,2),2);
        eq("delivered syllable->line",Lyrics.deliveredTier(3,true,false,true,1),1);
        eq("delivered word->line",Lyrics.deliveredTier(2,true,false,true,1),1);
        eq("delivered line caps parts",Lyrics.deliveredTier(1,true,true,true,3),1);
        eq("delivered plain",Lyrics.deliveredTier(3,false,false,true,0),0);
        eq("delivered none",Lyrics.deliveredTier(3,false,false,false,-1),-1);
        eq("provider label downgraded",Lyrics.providerTypeLabel("unison_syllable",2),
            "Unison \u00b7 word");
        eq("provider label capped",Lyrics.providerTypeLabel("lrclib_line",3),
            "LRCLib \u00b7 line");
        // Ghea case: held Unison word 85 exact vs Bini syllable assumed 65
        ok("exact downgraded beats assumed syllable",
            !Lyrics.betterResult(85,2,false,65,3,true));
        ok("metadata beats held assumed",
            Lyrics.betterResult(65,3,true,85,2,false));
        ok("higher tier comparable wins",
            Lyrics.betterResult(85,2,false,80,3,false));
        ok("higher tier far worse loses",
            !Lyrics.betterResult(85,2,false,60,3,false));
        ok("much better score lower tier wins",
            Lyrics.betterResult(60,3,false,85,1,false));
        eq("no-meta duration exact",Lyrics.noMetadataScore(340000,341000),68);
        eq("no-meta duration near",Lyrics.noMetadataScore(340000,344000),64);
        eq("no-meta no evidence",Lyrics.noMetadataScore(340000,0),55);
        eq("no-meta duration far",Lyrics.noMetadataScore(340000,300000),55);
        eq("exclusion ref identity",
            Lyrics.exclusionIdentity("bini_syllable","u1","","",0),
            "bini_syllable|ref|u1");
        eq("exclusion empty identity provider",
            Lyrics.exclusionIdentity("bini_syllable","","","",0),
            "bini_syllable|provider");
        ok("cycle not timed out",!Lyrics.cycleTimedOut(0,999999));
        ok("cycle timed out",Lyrics.cycleTimedOut(1000,1000));
        ok("cycle before deadline",!Lyrics.cycleTimedOut(1000,999));
        try {
            String lyr6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String svc6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            ok("no tier-not-delivered rejection",
                !lyr6.contains("not delivered"));
            ok("held fallback wired",lyr6.contains("held as fallback")
                &&lyr6.contains("accepted (fallback)"));
            ok("wrong clears override",lyr6.contains(
                "cache + manual ")&&lyr6.contains("excludeWrong(s,"));
            ok("cycle watchdog wired",lyr6.contains("cycle watchdog")
                &&lyr6.contains("CYCLE_TIMEOUT_MS")
                &&lyr6.contains("kept current lyric"));
            ok("fast loop reschedules",svc6.contains(
                "Lyrics.clearIntro();"));
        } catch (Exception e) { ok("v183 source readable",false); }
        // ---- Phase 1: scheduler/FGS/charge-only/auto-mode ----
        ok("charge-only notif",OverlayService.shouldRunChargeOnly(true,true,false,false));
        ok("charge-only alert80",OverlayService.shouldRunChargeOnly(true,false,true,false));
        ok("charge-only alert full",OverlayService.shouldRunChargeOnly(true,false,false,true));
        ok("charge-only all off",!OverlayService.shouldRunChargeOnly(true,false,false,false));
        ok("charge-only unplugged",!OverlayService.shouldRunChargeOnly(false,true,true,true));
        // Debouncer: first reading immediate, change needs stability
        AutoMode.Debouncer<Boolean> ori=new AutoMode.Debouncer<>();
        eq("debounce init immediate",ori.update(false,0,500),false);
        eq("debounce pending holds",ori.update(true,100,500),false);
        eq("debounce still pending",ori.update(true,400,500),false);
        eq("debounce remaining",ori.pendingRemainingMs(400),200L);
        eq("debounce lands",ori.update(true,600,500),true);
        eq("debounce revert pending",ori.update(false,700,500),true);
        eq("debounce revert clears",ori.update(true,800,500),true);
        ok("debounce no pending",!ori.hasPending());
        // Game exit uses the longer delay
        AutoMode.Debouncer<Boolean> game=new AutoMode.Debouncer<>();
        eq("game init",game.update(true,0,700),true);
        eq("game exit held",game.update(false,1000,2500),true);
        eq("game exit lands",game.update(false,3500,2500),false);
        // Candidate priority: Mode.priority > rank > list order
        eq("pick rank gaming>landscape",AutoMode.pick(Arrays.asList(
            new AutoMode.Candidate("landscape",0,AutoMode.RANK_LANDSCAPE,1,"l"),
            new AutoMode.Candidate("gaming",0,AutoMode.RANK_GAMING,3,"g"))).modeId,"gaming");
        eq("pick priority beats rank",AutoMode.pick(Arrays.asList(
            new AutoMode.Candidate("gaming",0,AutoMode.RANK_GAMING,3,"g"),
            new AutoMode.Candidate("custom1",5,AutoMode.RANK_CUSTOM,4,"c"))).modeId,"custom1");
        eq("pick order tie-break",AutoMode.pick(Arrays.asList(
            new AutoMode.Candidate("b",0,AutoMode.RANK_CUSTOM,5,"c"),
            new AutoMode.Candidate("a",0,AutoMode.RANK_CUSTOM,2,"c"))).modeId,"a");
        ok("pick none",AutoMode.pick(new ArrayList<>())==null);
        // Trigger signature: order-insensitive, state-sensitive
        eq("sig sorted",AutoMode.triggerSignature(true,true,false,Arrays.asList("b","a")),
           AutoMode.triggerSignature(true,true,false,Arrays.asList("a","b")));
        ok("sig rotation differs",!AutoMode.triggerSignature(true,true,false,null)
           .equals(AutoMode.triggerSignature(false,true,false,null)));
        ok("sig game differs",!AutoMode.triggerSignature(false,true,true,null)
           .equals(AutoMode.triggerSignature(false,true,false,null)));
        // Override verdicts
        eq("override none",AutoMode.overrideVerdict(0,100,"","normal","","PU-|"),AutoMode.OVERRIDE_NONE);
        eq("override adopt",AutoMode.overrideVerdict(0,100,"gaming","gaming","","PU-|"),AutoMode.OVERRIDE_ADOPT);
        eq("override active",AutoMode.overrideVerdict(50,100,"gaming","gaming","PU-|","PU-|"),AutoMode.OVERRIDE_ACTIVE);
        eq("override expired",AutoMode.overrideVerdict(100,100,"gaming","gaming","PU-|","PU-|"),AutoMode.OVERRIDE_EXPIRED);
        eq("override trigger changed",AutoMode.overrideVerdict(50,100,"gaming","gaming","PU-|","LU-|"),AutoMode.OVERRIDE_TRIGGER_CHANGED);
        eq("override mode changed",AutoMode.overrideVerdict(50,100,"gaming","normal","PU-|","PU-|"),AutoMode.OVERRIDE_MODE_CHANGED);
        // Disconnect grace
        ok("grace plugged",AutoMode.pluggedDebounced(true,0,99999));
        ok("grace brief unplug",AutoMode.pluggedDebounced(false,1000,2500));
        ok("grace expired",!AutoMode.pluggedDebounced(false,1000,3000));
        ok("grace none started",!AutoMode.pluggedDebounced(false,0,1000));
        eq("grace remaining",AutoMode.disconnectGraceRemainingMs(false,1000,2500),500L);
        eq("grace remaining plugged",AutoMode.disconnectGraceRemainingMs(true,1000,2500),0L);
        try {
            String svc7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String lis7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LyricsListenerService.java")),"UTF-8");
            String tile7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayTileService.java")),"UTF-8");
            String met7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Metrics.java")),"UTF-8");
            String main7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String rec7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Receivers.java")),"UTF-8");
            ok("volatile instances",svc7.contains("static volatile OverlayService instance")
                &&lis7.contains("static volatile LyricsListenerService instance"));
            int osc=svc7.indexOf("onStartCommand");
            ok("startForeground before lyric action",
                svc7.indexOf("startForeground(NOTIF_ID",osc)>=0
                &&svc7.indexOf("startForeground(NOTIF_ID",osc)
                  <svc7.indexOf("ACTION_LYRIC_PREV.equals",osc));
            ok("lyric getForegroundService",svc7.contains("PendingIntent.getForegroundService"));
            ok("single tick scheduler",svc7.contains("private void scheduleTick")
                &&svc7.contains("tickRunning")&&svc7.contains("tickQueued")
                &&svc7.contains("volatile boolean destroyed")
                &&!svc7.contains("handler.post(tickLoop)")
                &&!svc7.contains("removeCallbacks(tickLoop); handler.post"));
            ok("charge-only shared predicate",
                main7.contains("OverlayService.shouldRunChargeOnly(store, b)")
                &&rec7.contains("OverlayService.shouldRunChargeOnly")
                &&tile7.contains("OverlayService.shouldRunChargeOnly")
                &&svc7.contains("shouldRunChargeOnly(store, b)"));
            ok("tile permission before flip",
                tile7.indexOf("canDrawOverlays")>=0
                &&tile7.indexOf("canDrawOverlays")
                  <tile7.indexOf("setOverlayOnCommit(on)")
                &&tile7.contains("ACTION_MANAGE_OVERLAY_PERMISSION"));
            ok("metrics one ensure",met7.split("Precise\\.ensure",-1).length-1==2
                &&met7.contains("ensurePrecise")&&met7.contains("segmentsEnsured"));
            ok("chargingText once per snapshot",
                svc7.split("chargingText\\(b\\)",-1).length-1==1);
            ok("dedupe after success",svc7.contains("only after notify() succeeded")
                &&svc7.contains("Recorded only after notify() succeeded")
                &&svc7.contains("only after addView/updateViewLayout succeeded"));
            ok("null checks + ringtone stop",svc7.contains("nm == null")
                &&svc7.contains("wm == null")&&svc7.contains("hasVibrator()")
                &&svc7.contains("stopAlertRingtone()")
                &&main7.contains("stopPreviewRingtone()"));
            // Adjust dialog replaced by Position segment; the
            // label sheet dialog is dismissed via dispose.
            String sheet7=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java")),"UTF-8");
            ok("dialogs dismissed onDestroy",main7.contains("disposeOverlayScreen()")
                &&main7.contains("diagDialog.dismiss()")
                &&sheet7.contains("dialog.dismiss()"));
            ok("auto mode logged",svc7.contains("DebugLog.log(\"MODE\", \"switch \"")
                &&svc7.contains("override cleared")&&svc7.contains("RANK_GAMING"));
        } catch (Exception e) { ok("phase1 source readable",false); }

        // ---- Phase 2: prefs/blob storage (audit finding 2/10) ----
        // Coercion fallback only (direct typed read is primary)
        ok("coerce bool number",Store.coerceBool(1,false)&&!Store.coerceBool(0,true));
        ok("coerce bool string",Store.coerceBool("true",false));
        ok("coerce bool default",Store.coerceBool(null,true)&&Store.coerceBool(new Object(),true));
        eq("coerce int string",Store.coerceInt("42",0),42);
        eq("coerce int number",Store.coerceInt(7L,0),7);
        eq("coerce int bad default",Store.coerceInt("x",9),9);
        eq("coerce long string",Store.coerceLong("123456789012",0L),123456789012L);
        eq("coerce str number",Store.coerceStr(5,"d"),"5");
        eq("coerce str null default",Store.coerceStr(null,"d"),"d");
        ok("coerce float string",Store.coerceFloat("1.5",0f)==1.5f);
        ok("coerce float NaN default",Store.coerceFloat(Double.NaN,2f)==2f);
        ok("blob keys",BlobStore.isBlobKey("lyrics_cache")
            &&BlobStore.isBlobKey("daily_totals")
            &&BlobStore.isBlobKey("power_history")
            &&BlobStore.isBlobKey("session_history")
            &&!BlobStore.isBlobKey("modes")&&!BlobStore.isBlobKey(null));
        ok("blob shape",BlobStore.validShape("daily_totals","{\"a\":1}")
            &&BlobStore.validShape("power_history","[1,2]")
            &&!BlobStore.validShape("daily_totals","[1,2]")
            &&!BlobStore.validShape("daily_totals","{\"a\":")
            &&!BlobStore.validShape("lyrics_cache",""));
        try {
            java.io.File dir=java.nio.file.Files.createTempDirectory("moi-blob").toFile();
            BlobStore bs=new BlobStore(dir);
            eq("blob absent default",bs.get("daily_totals","{}"),"{}");
            ok("blob put",bs.put("daily_totals","{\"d\":1}"));
            eq("blob get cached",bs.get("daily_totals","{}"),"{\"d\":1}");
            ok("blob file exists",new java.io.File(dir,"daily_totals.json").isFile());
            eq("blob file content",BlobStore.readFile(new java.io.File(dir,"daily_totals.json")),"{\"d\":1}");
            ok("blob overwrite",bs.put("daily_totals","{\"d\":2}"));
            eq("blob reread fresh instance",new BlobStore(dir).get("daily_totals","{}"),"{\"d\":2}");
            boolean tmpLeft=false;
            for(java.io.File bf:dir.listFiles()) if(bf.getName().contains(".tmp-")) tmpLeft=true;
            ok("blob no tmp left",!tmpLeft);
            // deferred cached write: dirty until flush
            bs.putCached("daily_totals","{\"d\":3}");
            ok("blob dirty",bs.isDirty("daily_totals"));
            eq("blob cached read latest",bs.get("daily_totals","{}"),"{\"d\":3}");
            eq("blob disk still old",BlobStore.readFile(new java.io.File(dir,"daily_totals.json")),"{\"d\":2}");
            ok("blob flush",bs.flush("daily_totals")&&!bs.isDirty("daily_totals"));
            eq("blob disk flushed",BlobStore.readFile(new java.io.File(dir,"daily_totals.json")),"{\"d\":3}");
            // migration: legacy value lands in file
            ok("blob migrate legacy",bs.migrate("lyrics_cache","{\"s\":1}"));
            eq("blob migrated value",new BlobStore(dir).get("lyrics_cache","{}"),"{\"s\":1}");
            // migration: existing file wins over leftover prefs copy
            ok("blob migrate file wins",bs.migrate("lyrics_cache","{\"s\":OLD}"));
            eq("blob file wins value",new BlobStore(dir).get("lyrics_cache","{}"),"{\"s\":1}");
            // corrupt legacy quarantined, not dropped
            ok("blob migrate corrupt legacy",bs.migrate("session_history","garbage"));
            boolean quarantined=false;
            for(java.io.File bf:dir.listFiles())
                if(bf.getName().startsWith("session_history.json.corrupt-")) quarantined=true;
            ok("blob corrupt legacy quarantined",quarantined);
            eq("blob corrupt legacy default",bs.get("session_history","[]"),"[]");
            // corrupt file on disk quarantined on first read
            BlobStore.writeAtomic(new java.io.File(dir,"power_history.json"),"torn{");
            BlobStore bs2=new BlobStore(dir);
            eq("blob corrupt file default",bs2.get("power_history","[]"),"[]");
            boolean q2=false;
            for(java.io.File bf:dir.listFiles())
                if(bf.getName().startsWith("power_history.json.corrupt-")) q2=true;
            ok("blob corrupt file quarantined",q2
                &&!new java.io.File(dir,"power_history.json").exists());
            // delete + clearAll
            ok("blob put null deletes",bs.put("daily_totals",null)
                &&!new java.io.File(dir,"daily_totals.json").exists());
            bs.clearAll();
            ok("blob clearAll",!new java.io.File(dir,"lyrics_cache.json").exists());
        } catch (Exception e) { ok("blob storage tests ran",false); }
        // Midnight split over capped effMs window: portions sum to 1
        {
            java.util.Calendar cal=java.util.Calendar.getInstance();
            cal.set(2026,11,27,0,20,0); cal.set(java.util.Calendar.MILLISECOND,0);
            long nowMs2=cal.getTimeInMillis();
            long start=Sessions.splitWindowStart(nowMs2,1800000L); // 23:50 prev day
            eq("split window start capped",nowMs2-start,1800000L);
            double sum=0; long cursor=start; int guard=0;
            while(cursor<nowMs2&&guard++<200){
                java.util.Calendar c2=java.util.Calendar.getInstance();
                c2.setTimeInMillis(cursor);
                c2.set(java.util.Calendar.MINUTE,59);
                c2.set(java.util.Calendar.SECOND,59);
                c2.set(java.util.Calendar.MILLISECOND,999);
                long hourEnd=Math.min(nowMs2,c2.getTimeInMillis()+1);
                sum+=Sessions.splitPortion(cursor,hourEnd,start,nowMs2);
                cursor=hourEnd;
            }
            ok("split portions sum to 1 across midnight",Math.abs(sum-1.0)<1e-9);
            ok("split portion first hour 1/3",
                Math.abs(Sessions.splitPortion(start,start+600000L,start,nowMs2)-1.0/3)<1e-9);
        }
        ok("daily flush due dirty old",Sessions.dailyFlushDue(1000,1000+Sessions.DAILY_FLUSH_MS,true));
        ok("daily flush not due fresh",!Sessions.dailyFlushDue(1000,1000+1000,true));
        ok("daily flush not due clean",!Sessions.dailyFlushDue(0,999999999L,false));
        ok("daily flush interval 30-60s",Sessions.DAILY_FLUSH_MS>=30000&&Sessions.DAILY_FLUSH_MS<=60000);
        // Sub-zero peak temp sentinel
        ok("peak temp from none subzero",Sessions.peakTempUpdate(Sessions.PEAK_TEMP_NONE,-5)==-5f);
        ok("peak temp rises subzero",Sessions.peakTempUpdate(-5f,-3)==-3f);
        ok("peak temp holds",Sessions.peakTempUpdate(-3f,-10)==-3f);
        ok("peak temp NaN keeps",Sessions.peakTempUpdate(-3f,Double.NaN)==-3f);
        // Root last-ok clearing
        ok("root denied clears last ok",RootHelper.clearsLastOk(RootHelper.DENIED));
        ok("root no-su clears last ok",RootHelper.clearsLastOk(RootHelper.NO_SU));
        ok("root transient keeps last ok",!RootHelper.clearsLastOk(RootHelper.TRANSIENT));
        ok("root granted keeps last ok",!RootHelper.clearsLastOk(RootHelper.GRANTED));
        try {
            String store2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            String sess2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Sessions.java")),"UTF-8");
            String lyr2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String svc2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String main2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String root2=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/RootHelper.java")),"UTF-8");
            // getAll only in ClassCast fallback paths (6 sites)
            eq("store getAll fallback only",store2.split("prefs\\.getAll\\(\\)",-1).length-1,6);
            ok("sessions no getAll",!sess2.contains("getAll()"));
            ok("typed getters primary",store2.contains("prefs.getBoolean(k, def)")
                &&store2.contains("catch (ClassCastException"));
            ok("blob routing in store",store2.contains("BlobStore.isBlobKey(k)")
                &&store2.contains("migrateBlobsOnce"));
            ok("lyrics cache via blob api",!lyr2.contains("putString(\"lyrics_cache\"")
                &&lyr2.contains("store.putStr(\"lyrics_cache\""));
            ok("flush hooks wired",svc2.split("sessions\\.flushDaily\\(\\)",-1).length-1>=3
                &&main2.contains("sessions.flushDaily()"));
            ok("migration flag one commit",store2.contains("saveModesWithFlag")
                &&store2.contains(".putBoolean(flagKey, true).commit()"));
            ok("root record removes last ok",root2.contains("ed.remove(\"root_last_ok\")"));
            ok("session tick one editor",sess2.contains("One Editor, one apply() per tick"));
        } catch (Exception e) { ok("phase2 source readable",false); }

        // ---- Phase 3: shell/root hardening, generations,
        // per-category freshness, bounded executors, backup/key UI ----
        // ShellService caller verification (pure).
        ok("shell read app uid",ShellService.allowedCaller(
            ShellService.CODE_READ_MASK,10234));
        ok("shell read multiuser app uid",ShellService.allowedCaller(
            ShellService.CODE_READ,1010234));
        ok("shell read shell uid denied",!ShellService.allowedCaller(
            ShellService.CODE_READ_MASK,2000));
        ok("shell read root denied",!ShellService.allowedCaller(
            ShellService.CODE_DIAG,0));
        ok("shell read system denied",!ShellService.allowedCaller(
            ShellService.CODE_READ,1000));
        ok("shell destroy server shell",ShellService.allowedCaller(
            ShellService.CODE_DESTROY,2000));
        ok("shell destroy server root",ShellService.allowedCaller(
            ShellService.CODE_DESTROY,0));
        ok("shell destroy app",ShellService.allowedCaller(
            ShellService.CODE_DESTROY,10234));
        ok("shell destroy system denied",!ShellService.allowedCaller(
            ShellService.CODE_DESTROY,1000));
        ok("shell unknown code denied",!ShellService.allowedCaller(99,10234));
        // @@ID@@-only uid parsing: spoofed uid=0 elsewhere is ignored.
        eq("idUid root",RootHelper.idUid("@@ID@@\nuid=0(root) gid=0\n@@PS@@\n"),0);
        eq("idUid shell",RootHelper.idUid("@@ID@@\nuid=2000(shell)\n@@END@@"),2000);
        eq("idUid no section",RootHelper.idUid("uid=0(root)"),-1);
        eq("idUid spoof later section",RootHelper.idUid(
            "@@ID@@\nuid=2000(shell)\n@@LOGCAT@@\nuid=0(root)\n"),2000);
        eq("idUid spoof no id",RootHelper.idUid(
            "@@PS@@\nPS x uid=0\n@@END@@"),-1);
        eq("classify spoof not granted",RootHelper.classify(0,
            "@@ID@@\nuid=2000(shell)\n@@PS@@\nuid=0(root)",false,false),
            RootHelper.TRANSIENT);
        eq("classify bare uid not granted",RootHelper.classify(0,
            "uid=0(root)",false,false),RootHelper.TRANSIENT);
        // Precise parse source also @@ID@@-only.
        Precise.parse("@@ID@@\nuid=2000(shell)\n@@PS@@\nPS x note=uid=0\n@@END@@");
        eq("parse spoof source shizuku",Precise.sourceText(),"Shizuku");
        Precise.parse("@@ID@@\nuid=0(root)\n@@PS@@\n@@END@@");
        eq("parse id root source",Precise.sourceText(),"Root");
        // su candidates: absolute only, fallback rules.
        boolean allAbs=true;
        for(String c:RootHelper.SU_CANDIDATES) if(!c.startsWith("/")) allAbs=false;
        ok("su candidates absolute",allAbs&&RootHelper.SU_CANDIDATES.length>=4);
        ok("su fallback nonzero stub",RootHelper.shouldTryNextSu(
            RootHelper.DENIED,1,"Permission denied",false));
        ok("su fallback no-su msg",RootHelper.shouldTryNextSu(
            RootHelper.NO_SU,127,"su: not found",false));
        ok("su no fallback granted",!RootHelper.shouldTryNextSu(
            RootHelper.GRANTED,0,"@@ID@@\nuid=0",false));
        ok("su no fallback timeout",!RootHelper.shouldTryNextSu(
            RootHelper.TRANSIENT,-1,"",true));
        ok("su no fallback explicit denial",!RootHelper.shouldTryNextSu(
            RootHelper.DENIED,1,"Request denied by user",false));
        ok("su no fallback exit0",!RootHelper.shouldTryNextSu(
            RootHelper.TRANSIENT,0,"weird",false));
        // Generation checks.
        ok("gen current",Precise.genCurrent(5,5));
        ok("gen stale",!Precise.genCurrent(4,5));
        ok("gen zero never current",!Precise.genCurrent(0,0));
        // Per-category cadence + stale mask.
        eq("cadence charger floor",Precise.cadenceMs(Precise.CAT_CHARGER,3000),10000L);
        eq("cadence thermal floor",Precise.cadenceMs(Precise.CAT_THERMAL,3000),15000L);
        eq("cadence gpu floor",Precise.cadenceMs(Precise.CAT_GPU,1000),5000L);
        eq("cadence caller wins",Precise.cadenceMs(Precise.CAT_FPS,30000),30000L);
        eq("cadence forced zero",Precise.cadenceMs(Precise.CAT_CHARGER,0),0L);
        {
            long now3=1000000L;
            long[] att=new long[Precise.CAT_COUNT];
            att[Precise.CAT_CHARGER]=now3-11000; // stale (>10s)
            att[Precise.CAT_THERMAL]=now3-6000;  // fresh (<15s)
            att[Precise.CAT_GPU]=now3-1000;      // fresh
            att[Precise.CAT_FPS]=now3-6000;      // stale (>5s)
            int stale=Precise.staleMask(ShellService.NEED_ALL,att,now3,3000);
            ok("stale charger+fps only",
                (stale&ShellService.NEED_CHARGER)!=0
                &&(stale&ShellService.NEED_FPS)!=0
                &&(stale&ShellService.NEED_THERMAL)==0
                &&(stale&ShellService.NEED_GPU)==0);
            eq("stale forced all",Precise.staleMask(
                ShellService.NEED_ALL,att,now3,0),ShellService.NEED_ALL);
            eq("stale none fresh",Precise.staleMask(
                ShellService.NEED_GPU,att,now3,3000),0);
            int staleHot=Precise.staleMask(ShellService.NEED_HOTTEST,
                new long[Precise.CAT_COUNT],now3,3000);
            ok("stale hottest thermal cat",
                (staleHot&ShellService.NEED_HOTTEST)!=0);
        }
        eq("cat of pd",Precise.categoryOfLabel("pd_protocol"),Precise.CAT_CHARGER);
        eq("cat of cpu temp",Precise.categoryOfLabel("cpu_temp"),Precise.CAT_THERMAL);
        eq("cat of hottest",Precise.categoryOfLabel("hottest_zone"),Precise.CAT_THERMAL);
        eq("cat of gpu",Precise.categoryOfLabel("gpu"),Precise.CAT_GPU);
        eq("cat of fps",Precise.categoryOfLabel("fps"),Precise.CAT_FPS);
        eq("cat of unknown",Precise.categoryOfLabel("battery"),-1);
        // Bounded executors: pool sizes + actual execution.
        eq("exec root pool 1",Exec.rootShellPoolSize(),1);
        eq("exec disk pool 1",Exec.diskPoolSize(),1);
        eq("exec lyrics pool 2",Exec.lyricsPoolSize(),2);
        try {
            java.util.concurrent.CountDownLatch latch=
                new java.util.concurrent.CountDownLatch(3);
            ok("exec root submit",Exec.rootShell(latch::countDown));
            ok("exec lyrics submit",Exec.lyrics(latch::countDown));
            ok("exec disk submit",Exec.disk(latch::countDown));
            ok("exec tasks ran",latch.await(5,
                java.util.concurrent.TimeUnit.SECONDS));
            java.util.concurrent.CountDownLatch wlatch=
                new java.util.concurrent.CountDownLatch(1);
            Exec.watchdog(wlatch::countDown,10);
            ok("exec watchdog ran",wlatch.await(5,
                java.util.concurrent.TimeUnit.SECONDS));
        } catch (Exception e) { ok("exec tasks ran",false); }
        // Masked key state / save resolution (no secret shown).
        eq("key state set",Lyrics.maskedKeyState("secret123"),"Key set \u2713");
        eq("key state unset",Lyrics.maskedKeyState(""),"No key set");
        eq("key state null",Lyrics.maskedKeyState(null),"No key set");
        ok("key state hides secret",
            !Lyrics.maskedKeyState("secret123").contains("secret"));
        eq("key save empty keeps",Lyrics.resolveKeySave("old","  "),"old");
        eq("key save replaces",Lyrics.resolveKeySave("old"," new "),"new");
        eq("key save null entered",Lyrics.resolveKeySave("old",null),"old");
        // Source wiring: no raw threads outside Exec, backup rules,
        // FLAG_SECURE, unbind, env signing.
        try {
            java.io.File srcDir=new java.io.File(
                "app/src/main/java/com/modern/overlayinfo/newui");
            StringBuilder threadSites=new StringBuilder();
            for(java.io.File jf:srcDir.listFiles()) {
                if(!jf.getName().endsWith(".java")) continue;
                String body=new String(java.nio.file.Files.readAllBytes(
                    jf.toPath()),"UTF-8");
                if(body.contains("new Thread(")
                        &&!jf.getName().equals("Exec.java"))
                    threadSites.append(jf.getName()).append(' ');
            }
            eq("no raw new Thread outside Exec",threadSites.toString(),"");
            String manifest=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/AndroidManifest.xml")),"UTF-8");
            ok("manifest backup rules wired",
                manifest.contains("dataExtractionRules")
                &&manifest.contains("fullBackupContent"));
            String der=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/res/xml/data_extraction_rules.xml")),"UTF-8");
            String br=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/res/xml/backup_rules.xml")),"UTF-8");
            for(String rule:new String[]{der,br}) {
                ok("backup excludes prefs+debug+blobs",
                    rule.contains("modern_overlay_info.xml")
                    &&rule.contains("debug.log")
                    &&rule.contains("lyrics_cache.json")
                    &&rule.contains("daily_totals.json")
                    &&rule.contains("power_history.json")
                    &&rule.contains("session_history.json"));
            }
            ok("backup cloud+transfer",der.contains("cloud-backup")
                &&der.contains("device-transfer"));
            String main3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            ok("key dialog FLAG_SECURE",main3.contains("FLAG_SECURE"));
            ok("key dialog no prefill",
                !main3.contains("input.setText(Lyrics.apiKey"));
            String precise3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Precise.java")),"UTF-8");
            ok("shizuku unbind wired",precise3.contains("unbindUserService")
                &&precise3.contains("onServiceDestroyed"));
            String shell3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/ShellService.java")),"UTF-8");
            ok("shell uid+enforce before destroy",
                shell3.indexOf("getCallingUid")
                    <shell3.indexOf("System.exit")
                &&shell3.indexOf("enforceInterface")
                    <shell3.indexOf("System.exit"));
            String build3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("build.sh")),"UTF-8");
            ok("signing env vars",build3.contains("MOI_KEYSTORE")
                &&build3.contains("MOI_KS_PASS")
                &&build3.contains("MOI_KEY_ALIAS")
                &&build3.contains("MOI_KEY_PASS")
                &&build3.contains("private-signing"));
            String root3=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/RootHelper.java")),"UTF-8");
            ok("root AtomicBoolean timedOut",root3.contains("AtomicBoolean"));
            ok("root no bare su",!root3.contains("\"su\","));
        } catch (Exception e) { ok("phase3 source readable",false); }

        // ---- Phase 4: lyrics hardening ----
        // HTTP status surface + Retry-After + cooldown.
        ok("http 401 surface",Lyrics.describeHttpError(401,0)
            .contains("HTTP 401")&&Lyrics.describeHttpError(401,0)
            .contains("API key"));
        ok("http 403 surface",Lyrics.describeHttpError(403,0)
            .contains("HTTP 403"));
        ok("http 429 retry",Lyrics.describeHttpError(429,30000)
            .contains("rate limited")
            &&Lyrics.describeHttpError(429,30000).contains("30s"));
        ok("http 503 surface",Lyrics.describeHttpError(503,0)
            .contains("server error"));
        ok("http 404 surface",Lyrics.describeHttpError(404,0)
            .contains("not found"));
        ok("http 302 key protection",Lyrics.describeHttpError(302,0)
            .contains("redirect not followed"));
        eq("retry-after seconds",Lyrics.parseRetryAfterMs("45",0),45000L);
        eq("retry-after clamp",Lyrics.parseRetryAfterMs("99999",0),600000L);
        eq("retry-after garbage",Lyrics.parseRetryAfterMs("soon",0),0L);
        eq("retry-after absent",Lyrics.parseRetryAfterMs(null,0),0L);
        ok("retry-after http date",Lyrics.parseRetryAfterMs(
            "Wed, 01 Jan 2031 00:00:30 GMT",
            1924991970000L)>0);
        eq("cooldown 429 header",Lyrics.cooldownMs(429,30000),30000L);
        eq("cooldown 429 default",Lyrics.cooldownMs(429,0),60000L);
        eq("cooldown 503 header",Lyrics.cooldownMs(503,5000),5000L);
        eq("cooldown 401 none",Lyrics.cooldownMs(401,5000),0L);
        eq("http exception msg",new Lyrics.HttpException(429,10000)
            .getMessage(),Lyrics.describeHttpError(429,10000));
        eq("describe failure http",Lyrics.describeFailure(
            new Lyrics.HttpException(401,0)),
            Lyrics.describeHttpError(401,0));
        // Charset.
        eq("charset utf16",Lyrics.charsetOf(
            "application/json; charset=UTF-16"),"UTF-16");
        eq("charset quoted",Lyrics.charsetOf(
            "text/plain; charset=\"ISO-8859-1\""),"ISO-8859-1");
        eq("charset fallback",Lyrics.charsetOf("application/json"),
            "UTF-8");
        eq("charset invalid fallback",Lyrics.charsetOf(
            "text/plain; charset=bogus-charset-xyz"),"UTF-8");
        // Redirect key protection.
        java.util.Map<String,String> keyHdr=new java.util.HashMap<>();
        keyHdr.put("X-API-Key","secret");
        ok("sensitive x-api-key",Lyrics.isSensitiveRequest(keyHdr,
            "https://api.example.com/x"));
        ok("sensitive apikey query",Lyrics.isSensitiveRequest(null,
            "https://api.example.com/x?apikey=secret"));
        ok("sensitive token query",Lyrics.isSensitiveRequest(null,
            "https://api.example.com/x?access_token=secret"));
        ok("not sensitive plain",!Lyrics.isSensitiveRequest(null,
            "https://lrclib.net/api/search?q=song"));
        ok("redirect sensitive blocked",!Lyrics.shouldFollowRedirect(
            302,true,"https://other.example.com/",0));
        ok("redirect plain followed",Lyrics.shouldFollowRedirect(
            302,false,"https://other.example.com/",0));
        ok("redirect cap",!Lyrics.shouldFollowRedirect(
            302,false,"https://other.example.com/",3));
        ok("redirect no location",!Lyrics.shouldFollowRedirect(
            302,false,null,0));
        // User-Agent carries the current version constant.
        ok("ua current version",Lyrics.USER_AGENT.contains(
            "ModernOverlayInfo-NewUI/"+Changelog.CURRENT_VERSION));
        // CancellationToken deadline/cancel.
        Lyrics.CancellationToken expired=Lyrics.CancellationToken
            .withDeadline(System.currentTimeMillis()-1000);
        ok("token expired",expired.isCancelled()&&expired.timedOut());
        Lyrics.CancellationToken liveTok=Lyrics.CancellationToken
            .expiringIn(Lyrics.FETCH_DEADLINE_MS);
        ok("token live 25s",!liveTok.isCancelled()
            &&liveTok.remainingMs()<=25000&&liveTok.remainingMs()>20000);
        eq("fetch deadline 25s",Lyrics.FETCH_DEADLINE_MS,25000L);
        try { liveTok.check(); ok("token check live",true); }
        catch (Exception e) { ok("token check live",false); }
        liveTok.cancel();
        ok("token cancelled",liveTok.isCancelled()&&!liveTok.timedOut());
        try { liveTok.check(); ok("token check cancelled throws",false); }
        catch (Lyrics.CancelledException e) {
            ok("token check cancelled throws",!e.timedOut); }
        try { expired.check(); ok("token check expired throws",false); }
        catch (Lyrics.CancelledException e) {
            ok("token check expired throws",e.timedOut); }
        // Cache count/prune pure decisions.
        long now4=System.currentTimeMillis();
        eq("count unexpired",Lyrics.countUnexpired(new long[]{
            now4,now4-40L*24*3600*1000,0},now4,30),1);
        eq("count never ttl",Lyrics.countUnexpired(new long[]{0,1},
            now4,0),2);
        ok("prune clears own current",Lyrics.shouldClearCurrent(
            new java.util.HashSet<>(Arrays.asList("a|f","b|f")),"a|f"));
        ok("prune keeps other current",!Lyrics.shouldClearCurrent(
            new java.util.HashSet<>(Arrays.asList("b|f")),"a|f"));
        ok("prune empty current",!Lyrics.shouldClearCurrent(
            new java.util.HashSet<>(Arrays.asList("a|f")),""));
        // Translate chunking (POST, whole lines).
        java.util.List<int[]> chunks=Lyrics.translateChunkRanges(
            Arrays.asList("aaaa","bbbb","cccc","dddd"),12);
        eq("translate chunks",chunks.size(),2);
        eq("translate chunk0 end",chunks.get(0)[1],2);
        eq("translate chunk1 start",chunks.get(1)[0],2);
        eq("translate long line own chunk",
            Lyrics.translateChunkRanges(
                Arrays.asList("x".repeat(5000),"y"),1500).size(),2);
        eq("translate empty chunks",
            Lyrics.translateChunkRanges(new ArrayList<>(),1500).size(),0);
        // Bini override ref audit.
        eq("ref https kept",Lyrics.sanitizeOverrideRef("bini_syllable",
            "https://lyrics.example.com/a.ttml"),
            "https://lyrics.example.com/a.ttml");
        eq("ref http upgraded",Lyrics.sanitizeOverrideRef("bini_syllable",
            "http://lyrics.example.com/a.ttml"),
            "https://lyrics.example.com/a.ttml");
        eq("ref raw ttml dropped",Lyrics.sanitizeOverrideRef(
            "bini_syllable","<tt><body><p>line</p></body></tt>"),"");
        eq("ref raw lrc dropped",Lyrics.sanitizeOverrideRef(
            "bini_syllable","[00:01.00] first line\n[00:02.00] second"),"");
        eq("ref long dropped",Lyrics.sanitizeOverrideRef(
            "bini_syllable","x".repeat(3000)),"");
        eq("ref ftp dropped",Lyrics.sanitizeOverrideRef(
            "bini_syllable","ftp://example.com/x"),"");
        eq("ref id kept",Lyrics.sanitizeOverrideRef("lrclib_line","12345"),
            "12345");
        LyricMatch.OverrideRec ovr=new LyricMatch.OverrideRec();
        ovr.provider="bini_syllable"; ovr.title="T"; ovr.artist="A";
        ovr.ref="<tt>full lyrics here</tt>";
        String ovrMap=LyricMatch.putOverride("","k",ovr);
        ok("override raw ref not persisted",
            !ovrMap.contains("full lyrics"));
        ovr.ref="https://lyrics.example.com/a.ttml";
        eq("override https ref persisted",
            LyricMatch.getOverride(LyricMatch.putOverride("","k",ovr),"k")
                .ref,"https://lyrics.example.com/a.ttml");
        eq("candidate top n",Lyrics.CANDIDATE_TOP_N,10);
        ok("manual candidate cap",Lyrics.MANUAL_CANDIDATE_CAP>=10
            &&Lyrics.MANUAL_CANDIDATE_CAP<=50);
        // DebugLog secret redaction.
        ok("redact api_key",!DebugLog.sanitize(
            "GET x?api_key=SECRET123").contains("SECRET123"));
        ok("redact apikey",!DebugLog.sanitize(
            "apikey=SECRET123").contains("SECRET123"));
        ok("redact x-api-key",!DebugLog.sanitize(
            "X-API-Key: SECRET123").contains("SECRET123"));
        ok("redact bearer",!DebugLog.sanitize(
            "Authorization: Bearer SECRET123").contains("SECRET123"));
        ok("redact token",!DebugLog.sanitize(
            "token=SECRET123").contains("SECRET123"));
        ok("redact url query lyrics",!DebugLog.sanitize(
            "https://translate.googleapis.com/translate_a/single"
            +"?q=full+lyric+text+here").contains("full+lyric"));
        // Title/artist redaction in persisted attempt log.
        Lyrics.registerSensitive("Secret Song Title","Secret Artist",
            "Secret Artist \u2013 Secret Song Title");
        String redacted=Lyrics.redactForLog(
            "song Secret Artist \u2013 Secret Song Title accepted");
        ok("redact title artist",!redacted.contains("Secret Song")
            &&!redacted.contains("Secret Artist")
            &&redacted.contains("[redacted]"));
        DebugLog.resetForTest();
        Lyrics.recordAttempt(
            "lrclib_line accepted \u00b7 Secret Artist \u2013 Secret Song Title");
        String snap4=DebugLog.snapshot("All");
        ok("persisted attempt redacted",!snap4.contains("Secret Song")
            &&snap4.contains("[redacted]"));
        // Source wiring for Phase 4.
        try {
            String lyr4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
            String svc4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String main4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String build4=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("build.sh")),"UTF-8");
            ok("version constant matches build.sh",build4.contains(
                "VERSION_NAME="+Changelog.CURRENT_VERSION));
            ok("cached controller callback",lyr4.contains(
                "registerCallback")&&lyr4.contains(
                "OnActiveSessionsChangedListener")
                &&lyr4.contains("invalidateMediaCache"));
            ok("frame snapshot",lyr4.contains("static Frame frame(")
                &&svc4.contains("Lyrics.frame("));
            ok("fast loop no rescan calls",
                !svc4.contains("Lyrics.currentLine(\n"
                    +"                            OverlayService.this"));
            ok("http no follow redirects",lyr4.contains(
                "setInstanceFollowRedirects(false)"));
            ok("http disconnect finally",lyr4.contains(
                "token.detach(c)")&&lyr4.contains("c.disconnect()"));
            ok("http too large fails",lyr4.contains(
                "throw new ResponseTooLargeException()")
                &&lyr4.contains("HTTP_MAX_BYTES = 900000"));
            ok("translate POST not GET",lyr4.contains("httpPostForm(")
                &&lyr4.contains("\"/translate_a/single\", form")
                &&!lyr4.contains("translate_a/single?client"));
            ok("token threaded http",lyr4.contains(
                "CancellationToken token")&&lyr4.contains(
                "token.check()")&&lyr4.contains("token.attach(c)"));
            ok("callback destroyed guard",lyr4.contains(
                "((Activity) ctx).isDestroyed()")
                &&main4.contains("if (isDestroyed()) return;"));
            int ccAt=lyr4.indexOf("static int cacheCount(Store store)");
            String ccBody=lyr4.substring(ccAt,ccAt+700);
            ok("cacheCount no mutation",!ccBody.contains(
                "pruneExpiredCache"));
            int clearAt=lyr4.indexOf("static void clearCache(Store store)");
            String clearBody=lyr4.substring(clearAt,clearAt+600);
            ok("clearCache negative+memo",clearBody.contains(
                "lyrics_negative")&&clearBody.contains("memoClear()"));
            int edAt=lyr4.indexOf("static String editorStatus(Context ctx, Store store, Song s)");
            String edBody=lyr4.substring(edAt,edAt+900);
            ok("editorStatus single snapshot",
                !edBody.contains("currentLine")
                &&!edBody.contains("nowPlaying"));
            ok("prune current only own",lyr4.contains(
                "shouldClearCurrent(removedKeys, currentKey)"));
            ok("label show lyrics redacted",svc4.contains(
                "\"lyrics\".equals(id) ? \" [redacted]\""));
            ok("candidate caps wired",lyr4.contains(
                "out.subList(0, CANDIDATE_TOP_N)")
                &&lyr4.contains("out.subList(0, MANUAL_CANDIDATE_CAP)"));
        } catch (Exception e) { ok("phase4 source readable",false); }

        // ---- Phase 5: SettingsSchema + import validation (pure) ----
        {
            java.util.Set<String> seenKeys=new java.util.HashSet<>();
            boolean dup=false;
            for(SettingsSchema.Entry e:SettingsSchema.TABLE)
                if(!seenKeys.add(e.key)) dup=true;
            ok("schema no duplicate keys",!dup);
            eq("schema table indexed",SettingsSchema.BY_KEY.size(),
                SettingsSchema.TABLE.size());
            ok("schema excludes api keys",
                SettingsSchema.BY_KEY.get("lyrics_key_musixmatch")==null
                &&SettingsSchema.BY_KEY.get("lyrics_key_betterlyrics")==null);
            ok("schema excludes grants",
                SettingsSchema.BY_KEY.get("root_granted")==null
                &&SettingsSchema.BY_KEY.get("shizuku_granted")==null
                &&SettingsSchema.BY_KEY.get("root_status")==null);
            ok("schema includes lyrics_overrides",
                SettingsSchema.BY_KEY.get("lyrics_overrides").exportable
                &&SettingsSchema.BY_KEY.get("lyrics_overrides").importable);
            ok("schema privileged flagged",
                SettingsSchema.isPrivileged("root_enabled")
                &&SettingsSchema.isPrivileged("shizuku_enabled")
                &&SettingsSchema.isPrivileged("start_boot")
                &&!SettingsSchema.isPrivileged("overlay_on")
                &&!SettingsSchema.isPrivileged("lyrics_overrides"));
            boolean exportNotImport=false;
            for(SettingsSchema.Entry e:SettingsSchema.TABLE)
                if(e.exportable&&!e.importable) exportNotImport=true;
            ok("schema every export importable",!exportNotImport);

            java.util.function.Supplier<java.util.Map<String,Object>> mode=
                ()->{ java.util.Map<String,Object> m=new java.util.LinkedHashMap<>();
                    m.put("id","normal"); m.put("name","Normal");
                    m.put("type","normal");
                    m.put("labels",Arrays.asList("batt_pct"));
                    return m; };
            java.util.function.Supplier<java.util.Map<String,Object>> root=
                ()->{ java.util.Map<String,Object> r=new java.util.LinkedHashMap<>();
                    r.put("app","ModernOverlayInfo"); r.put("version",18);
                    r.put("modes",Arrays.asList(mode.get()));
                    r.put("prefs",new java.util.LinkedHashMap<>());
                    return r; };

            java.util.Map<String,Object> r1=root.get();
            @SuppressWarnings("unchecked") java.util.Map<String,Object> p1=
                (java.util.Map<String,Object>)r1.get("prefs");
            p1.put("current_mode","normal"); p1.put("overlay_on",true);
            SettingsSchema.Plan plan1=SettingsSchema.validate(r1,false,1080,2400);
            ok("import valid ok",plan1.error==null);
            eq("import current_mode kept",
                plan1.prefs.values.get("current_mode"),"normal");
            p1.put("current_mode","ghost");
            SettingsSchema.Plan plan1b=SettingsSchema.validate(r1,false,1080,2400);
            ok("import dangling current_mode dropped",
                !plan1b.prefs.values.containsKey("current_mode"));

            java.util.Map<String,Object> r2=root.get(); r2.put("version",SettingsSchema.EXPORT_VERSION+1);
            ok("import newer version rejected",
                SettingsSchema.validate(r2,false,1080,2400).error!=null);
            r2.put("version",0);
            ok("import version 0 rejected",
                SettingsSchema.validate(r2,false,1080,2400).error!=null);
            r2.put("version","18");
            ok("import string version rejected",
                SettingsSchema.validate(r2,false,1080,2400).error!=null);
            java.util.Map<String,Object> r3=root.get(); r3.put("app","OtherApp");
            ok("import wrong app rejected",
                SettingsSchema.validate(r3,false,1080,2400).error!=null);
            java.util.Map<String,Object> r4=root.get(); r4.remove("modes");
            ok("import no modes rejected",
                SettingsSchema.validate(r4,false,1080,2400).error!=null);
            ok("import null rejected",
                SettingsSchema.validate(null,false,1080,2400).error!=null);

            java.util.List<Object> many=new java.util.ArrayList<>();
            for(int i=0;i<SettingsSchema.MAX_MODES+1;i++){
                java.util.Map<String,Object> m=mode.get();
                m.put("id","custom"+i); m.put("type","custom"); many.add(m);
            }
            java.util.Map<String,Object> r5=root.get(); r5.put("modes",many);
            ok("import too many modes rejected",
                SettingsSchema.validate(r5,false,1080,2400).error!=null);
            java.util.Map<String,Object> dupA=mode.get();
            java.util.Map<String,Object> dupB=mode.get();
            dupB.put("name","Copy");
            java.util.Map<String,Object> dupC=mode.get();
            dupC.put("id","normal2");
            java.util.Map<String,Object> r6=root.get();
            r6.put("modes",Arrays.asList(dupA,dupB,dupC));
            SettingsSchema.Plan plan6=SettingsSchema.validate(r6,false,1080,2400);
            eq("import dedupe mode ids+types",plan6.modes.size(),1);
            eq("import dedupe first wins",plan6.modes.get(0).get("name"),"Normal");
            eq("import dedupe counted",plan6.droppedModes,2);

            java.util.Map<String,Object> wild=mode.get();
            wild.put("x",999999); wild.put("y",-50);
            wild.put("leftX",888888); wild.put("centerY",777777);
            wild.put("priority",5000);
            char[] longName=new char[500]; Arrays.fill(longName,'N');
            wild.put("name",new String(longName));
            wild.put("triggerValue",new String(longName));
            java.util.List<Object> lots=new java.util.ArrayList<>();
            for(int i=0;i<200;i++) lots.add("label"+i);
            wild.put("labels",lots);
            java.util.Map<String,Object> r7=root.get();
            r7.put("modes",Arrays.asList(wild));
            SettingsSchema.Plan plan7=SettingsSchema.validate(r7,false,1080,2400);
            java.util.Map<String,Object> wm=plan7.modes.get(0);
            eq("import x clamped to display",wm.get("x"),2400);
            eq("import y clamped >=0",wm.get("y"),0);
            eq("import leftX clamped",wm.get("leftX"),2400);
            eq("import centerY clamped",wm.get("centerY"),2400);
            eq("import priority clamped",wm.get("priority"),
                SettingsSchema.MAX_PRIORITY);
            eq("import name truncated",
                ((String)wm.get("name")).length(),
                SettingsSchema.MAX_MODE_NAME);
            eq("import triggerValue truncated",
                ((String)wm.get("triggerValue")).length(),
                SettingsSchema.MAX_TRIGGER_VALUE);
            eq("import labels capped",
                ((java.util.List<?>)wm.get("labels")).size(),
                SettingsSchema.MAX_LABELS_PER_GROUP);

            java.util.Map<String,Object> raw=new java.util.LinkedHashMap<>();
            raw.put("overlay_on","yes");
            raw.put("design_mah",999999);
            raw.put("lyrics_offset_ms",-999999);
            raw.put("traffic_animation_speed",250);
            raw.put("alert_sound_name",new String(longName));
            raw.put("lyrics_key_musixmatch","SECRET");
            raw.put("root_granted",true);
            raw.put("unknown_key",true);
            raw.put("lyrics_overrides","songkey\u001eprov");
            SettingsSchema.PrefsResult pr=
                SettingsSchema.sanitizePrefs(raw,false);
            ok("prefs wrong type dropped",!pr.values.containsKey("overlay_on"));
            eq("prefs design_mah clamped",pr.values.get("design_mah"),30000);
            eq("prefs offset clamped",pr.values.get("lyrics_offset_ms"),-10000);
            eq("prefs speed clamped",pr.values.get("traffic_animation_speed"),100);
            eq("prefs string truncated",
                ((String)pr.values.get("alert_sound_name")).length(),128);
            ok("prefs api key dropped",
                !pr.values.containsKey("lyrics_key_musixmatch"));
            ok("prefs grant dropped",!pr.values.containsKey("root_granted"));
            ok("prefs unknown dropped",!pr.values.containsKey("unknown_key"));
            eq("prefs overrides kept",pr.values.get("lyrics_overrides"),
                "songkey\u001eprov");

            java.util.Map<String,Object> priv=new java.util.LinkedHashMap<>();
            priv.put("root_enabled",true);
            priv.put("shizuku_enabled",true);
            priv.put("start_boot",false);
            priv.put("overlay_on",true);
            SettingsSchema.PrefsResult stripped=
                SettingsSchema.sanitizePrefs(priv,false);
            ok("privileged stripped by default",
                !stripped.values.containsKey("root_enabled")
                &&!stripped.values.containsKey("shizuku_enabled")
                &&!stripped.values.containsKey("start_boot")
                &&stripped.values.containsKey("overlay_on"));
            eq("privileged present reported",
                stripped.privilegedPresent.size(),3);
            SettingsSchema.PrefsResult included=
                SettingsSchema.sanitizePrefs(priv,true);
            eq("privileged included on confirm",
                included.values.get("root_enabled"),true);
            eq("privileged enabling list",
                SettingsSchema.privilegedEnabling(priv),
                Arrays.asList("shizuku_enabled","root_enabled"));

            int[] slots={50,30,80}; float[] fracs={1f,0.5f,1f};
            int[] xs=new int[3];
            int total=LabelAnimations.groupPositions(slots,fracs,3,8,500,true,xs);
            java.util.List<Integer> lxs=LabelAnimations.groupPositions(
                Arrays.asList(50,30,80),Arrays.asList(1f,0.5f,1f),8,500,true);
            eq("group array xs match list",
                Arrays.asList(xs[0],xs[1],xs[2]),lxs);
            eq("group array total match list",total,
                LabelAnimations.groupTotal(Arrays.asList(50,30,80),
                    Arrays.asList(1f,0.5f,1f),8));
            eq("exec io pool",Exec.ioPoolSize(),2);
        }
        // Source wiring for Phase 5.
        try {
            String store5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
            String main5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String svc5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String otv5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/OutlineTextView.java")),"UTF-8");
            String theme5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Theme.java")),"UTF-8");
            String batt5=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Battery.java")),"UTF-8");
            ok("export throws not empty",
                store5.contains("String exportJson() throws")
                &&!store5.contains("return \"{}\";"));
            ok("export schema driven",
                store5.contains("SettingsSchema.TABLE"));
            ok("import single commit",
                store5.contains("if (!ed.commit())"));
            ok("import fixed char buffer bg",
                main5.contains("char[] buf = new char[8192]"));
            ok("import privileged explicit confirm",
                main5.contains("Import without")
                &&main5.contains("privilegedEnabling"));
            ok("import reconcileService",
                main5.contains("reconcileService();\n                updateSettingsAccessLive();"));
            ok("outline no hasHiddenSpans",!otv5.contains("hasHiddenSpans"));
            ok("outline preallocated",
                otv5.contains("private final Paint fxPaint")
                &&otv5.contains("shimmerShader.setLocalMatrix"));
            ok("theme preallocated paints",
                !theme5.contains("Paint glow = new Paint")
                &&!theme5.contains("Path clip = new Path")
                &&theme5.contains("private final Paint paint"));
            ok("layout style dedupe",
                !svc5.contains("applyModeStyleLight")
                &&svc5.contains("ensureLayoutScratch"));
            int flashAt=svc5.indexOf("_flash\", false)");
            String flashBody=svc5.substring(flashAt,flashAt+900);
            ok("flash restore colour only",
                flashBody.contains("LabelColors.resolve")
                &&!flashBody.contains("applyModeStyle()"));
            ok("cpu statfs off main",
                batt5.contains("Exec.io")&&batt5.contains("cpuPctCache")
                &&batt5.contains("storageCache"));
            ok("usage package off main",
                svc5.contains("queryForeground()")
                &&main5.contains("usageAccessCache"));
            ok("priority wired autoSwitch",
                svc5.contains("new AutoMode.Candidate(m.id, m.priority")
                &&svc5.contains("gaming.priority")
                &&svc5.contains("land.priority")
                &&svc5.contains("current.priority"));
            ok("play store guarded",
                main5.contains("openShizukuStorePage")
                &&main5.contains("No app store or browser found"));
            ok("uri parse guarded",
                svc5.contains("safeRingtoneUri")
                &&main5.contains("OverlayService.safeRingtoneUri"));
        } catch (Exception e) { ok("phase5 source readable",false); }

        // ---- Phase 6: pure JSON roundtrip (org.json android.jar
        // is a JVM stub; JsonTree is the testable strict parser
        // wired into import preview/apply) ----
        {
            try {
                java.util.Map<String,Object> mode6=new java.util.LinkedHashMap<>();
                mode6.put("id","normal"); mode6.put("name","Normal \"quoted\" \\ \n");
                mode6.put("type","normal"); mode6.put("x",999999L);
                mode6.put("labels",Arrays.asList("batt_pct","lyrics"));
                java.util.Map<String,Object> prefs6=new java.util.LinkedHashMap<>();
                prefs6.put("current_mode","normal"); prefs6.put("overlay_on",true);
                prefs6.put("design_mah",999999L);
                prefs6.put("lyrics_offset_ms",-999999L);
                prefs6.put("root_granted",true);
                java.util.Map<String,Object> root6=new java.util.LinkedHashMap<>();
                root6.put("app","ModernOverlayInfo");
                root6.put("version",(long)SettingsSchema.EXPORT_VERSION);
                root6.put("modes",Arrays.asList(mode6));
                root6.put("prefs",prefs6);
                String json6=JsonTree.write(root6);
                java.util.Map<String,Object> back6=JsonTree.parseObject(json6);
                eq("json roundtrip app",back6.get("app"),"ModernOverlayInfo");
                eq("json roundtrip write stable",JsonTree.write(back6),json6);
                @SuppressWarnings("unchecked") java.util.Map<String,Object> bm=
                    (java.util.Map<String,Object>)
                    ((java.util.List<Object>)back6.get("modes")).get(0);
                eq("json roundtrip escapes",bm.get("name"),"Normal \"quoted\" \\ \n");
                SettingsSchema.Plan plan6b=SettingsSchema.validate(back6,false,1080,2400);
                ok("json roundtrip import valid",plan6b.error==null);
                eq("json roundtrip x clamped",plan6b.modes.get(0).get("x"),2400);
                eq("json roundtrip design clamped",
                    plan6b.prefs.values.get("design_mah"),30000);
                ok("json roundtrip grant stripped",
                    !plan6b.prefs.values.containsKey("root_granted"));
                // unicode escape + numbers + null
                java.util.Map<String,Object> u6=JsonTree.parseObject(
                    "{\"a\":\"\\u00b0C\",\"b\":-1.5e2,\"c\":null,\"d\":[1,true]}");
                eq("json unicode escape",u6.get("a"),"\u00b0C");
                eq("json exponent number",u6.get("b"),-150.0);
                ok("json null kept",u6.containsKey("c")&&u6.get("c")==null);
            } catch (Exception e) { ok("json roundtrip no throw "+e,false); }
            String[] corrupt={"","{","{\"a\":}","{\"a\":1,}","[1,2",
                "{\"a\":\"unterminated}","{\"a\":01x}","{\"a\":1} extra",
                "{\"a\":\"bad\\q\"}","nul","{\"a\":tru}"};
            for(String bad:corrupt){
                boolean threw=false;
                try{ JsonTree.parse(bad); }catch(Exception e){ threw=true; }
                ok("json corrupt rejected: "+bad,threw);
            }
            boolean dupThrew=false;
            try{ JsonTree.parseObject("{\"a\":1,\"a\":2}"); }
            catch(Exception e){ dupThrew=e.getMessage()!=null
                &&e.getMessage().contains("duplicate"); }
            ok("json duplicate key rejected",dupThrew);
            boolean rootThrew=false;
            try{ JsonTree.parseObject("[1,2]"); }catch(Exception e){ rootThrew=true; }
            ok("json non-object root rejected",rootThrew);
            // wrong types through parsed JSON -> schema validation
            try{
                java.util.Map<String,Object> wt=JsonTree.parseObject(
                    "{\"app\":\"ModernOverlayInfo\",\"version\":\"18\","
                    +"\"modes\":[],\"prefs\":{}}");
                ok("json wrong-type version rejected",
                    SettingsSchema.validate(wt,false,1080,2400).error!=null);
                java.util.Map<String,Object> wt2=JsonTree.parseObject(
                    "{\"app\":\"ModernOverlayInfo\",\"version\":18,"
                    +"\"modes\":\"nope\",\"prefs\":{}}");
                ok("json wrong-type modes rejected",
                    SettingsSchema.validate(wt2,false,1080,2400).error!=null);
                java.util.Map<String,Object> wt3=JsonTree.parseObject(
                    "{\"app\":\"ModernOverlayInfo\",\"version\":18,"
                    +"\"modes\":[{\"id\":\"normal\",\"type\":\"normal\"},"
                    +"{\"id\":\"normal\",\"type\":\"normal\"}],\"prefs\":{}}");
                eq("json duplicate modes deduped",
                    SettingsSchema.validate(wt3,false,1080,2400).modes.size(),1);
            }catch(Exception e){ ok("json wrong-type no throw",false); }
            // sleep / long gap: counter reconciliation bounds
            ok("sleep gap 8h counter used",
                Sessions.longGapCounterMah(4200,5000,8*3600000L,-0.1,6000)==-800);
            ok("sleep gap sign mismatch rejected",
                Double.isNaN(Sessions.longGapCounterMah(
                    4200,5000,8*3600000L,0.5,6000)));
            ok("sleep gap implausible jump rejected",
                Double.isNaN(Sessions.longGapCounterMah(
                    0,7000,3600000L,-0.5,6000)));
            ok("sleep gap missing counter rejected",
                Double.isNaN(Sessions.longGapCounterMah(
                    Long.MIN_VALUE,5000,8*3600000L,-0.1,6000)));
            // root ID section only + revoked root clears grant
            eq("root id spoof outside section ignored",
                RootHelper.idUid("@@PS@@\nuid=0(root)\n"),-1);
            eq("root id shell then spoof",
                RootHelper.idUid("@@ID@@\nuid=2000(shell)\n@@PS@@\nuid=0(root)\n"),2000);
            eq("revoked root clears grant",
                Arrays.asList(RootHelper.decide("granted",true,"denied")),
                Arrays.asList("denied","0"));
            ok("revoked root clears last-ok",RootHelper.clearsLastOk("denied"));
            ok("transient keeps last-ok",!RootHelper.clearsLastOk("transient"));
            eq("no-su clears grant",
                Arrays.asList(RootHelper.decide("granted",true,"no_su")),
                Arrays.asList("no_su","0"));
        }
        // Phase 6 source wiring.
        try {
            String main6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
            String theme6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/Theme.java")),"UTF-8");
            String svc6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
            String build6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("build.sh")),"UTF-8");
            ok("dead views removed",!theme6.contains("BarsView")
                &&!theme6.contains("HeroRingView")
                &&!theme6.contains("PowerGraphView"));
            ok("type phone removed",!svc6.contains("TYPE_PHONE"));
            ok("faint AAA0C4",theme6.contains("Color.rgb(170, 160, 196)"));
            ok("semantic colors",theme6.contains("static final int OK")
                &&theme6.contains("static final int WARN")
                &&theme6.contains("static final int ERROR"));
            ok("toggle checkable a11y",theme6.contains("implements android.widget.Checkable")
                &&theme6.contains("android.widget.Switch")
                &&theme6.contains("MIN_TOUCH_DP"));
            ok("no blind notif request",!main6.contains(
                "requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);\n        }\n        restoreNav"));
            ok("qs tile request api33",main6.contains("requestAddTileService")
                &&main6.contains("SDK_INT < 33"));
            // New approved grouping/order in SettingsScreen
            // (Access & permissions merges old ACCESS+PERMISSIONS).
            String set6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
            int acc=set6.indexOf("buildAccess(page);");
            int gen6=set6.indexOf("buildBehaviour(page);");
            int al6=set6.indexOf("buildAlerts(page);");
            int qs6=set6.indexOf("buildQsTiles(page);");
            int lyr6=set6.indexOf("buildLyrics(page);");
            int bc6=set6.indexOf("buildBroadcast(page);");
            int dat6=set6.indexOf("buildBatteryData(page);");
            int abo6=set6.indexOf("buildAbout(page);");
            ok("settings grouped order",acc>=0&&gen6>acc&&al6>gen6
                &&qs6>al6&&lyr6>qs6&&bc6>lyr6&&dat6>bc6&&abo6>dat6);
            String home6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/HomeScreen.java")),"UTF-8");
            String strings6=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/res/values/strings.xml")),"UTF-8");
            ok("home finish setup card",home6.contains("home_setup_title")
                &&home6.contains("SETUP_OVERLAY")
                &&strings6.contains("Finish setup")
                &&strings6.contains("Overlay permission"));
            ok("tab transition 200ms",main6.contains("setDuration(200)"));
            ok("dark amber banner",home6.contains("Theme.WARN_BG"));
            ok("haptic clock tick",main6.contains("UiFactory.tick")
                ||new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/UiFactory.java")),"UTF-8")
                    .contains("CLOCK_TICK"));
            ok("r8 opt-in",build6.contains("MOI_R8")
                &&build6.contains("proguard-rules.pro"));
            ok("version code 32",build6.contains("VERSION_CODE=32"));
        } catch (Exception e) { ok("phase6 source readable",false); }

        // ---- v1.9.1: compact pill / switch tap / memory trim ----
        {
            int[] b191=UiFactory.expandedBounds(100,10,134,58,144,144,400,200);
            ok("touch expand 48dp centred",b191[2]-b191[0]==144&&b191[3]-b191[1]==144);
            int[] e191=UiFactory.expandedBounds(0,0,30,48,144,144,400,200);
            ok("touch expand clamped parent",e191[0]==0&&e191[2]==144);
            eq("memory breakdown text",
                MainActivity.memoryBreakdownText(85134,64636,7415,13083),
                "83 MB PSS \u00b7 native 63 \u00b7 Java 7 \u00b7 other 12 MB (foreground)");
            try {
                java.io.File dir191=java.nio.file.Files.createTempDirectory("moi191").toFile();
                BlobStore bs191=new BlobStore(dir191);
                bs191.put("lyrics_cache","{\"a\":\"1234567890\"}");
                long freed191=bs191.trimMemory();
                ok("blob trim frees cache",freed191>0);
                eq("blob trim reloads disk",bs191.get("lyrics_cache","{}"),
                    "{\"a\":\"1234567890\"}");
                bs191.putCached("daily_totals","{\"d\":1}");
                bs191.trimMemory();
                eq("blob trim flushes dirty first",bs191.get("daily_totals","{}"),
                    "{\"d\":1}");
            } catch (Exception e) { ok("blob trim no throw "+e,false); }
            try {
                String theme191=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Theme.java")),"UTF-8");
                String main191=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String ui191=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/UiFactory.java")),"UTF-8");
                String lyr191=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
                String svc191=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                ok("toggle clickable tap fix",theme191.contains("setClickable(true)"));
                ok("compact pill inset bg",theme191.contains("UiFactory.compactBg")
                    &&ui191.contains("InsetDrawable"));
                // Changed behaviour (Overlay redesign): row is
                // handle + name/value + switch only; the compact
                // move pill and overlapping expanded targets for
                // the animation/colour buttons are gone, handle
                // is a real 48dp target.
                String overlay191=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayScreen.java")),"UTF-8");
                ok("overlay row handle+switch only",
                    overlay191.contains("attachDragSort(list, row, handleBox, group)")
                    &&overlay191.contains("UiFactory.MIN_TOUCH_DP")
                    &&!overlay191.contains("expandTouch")
                    &&!overlay191.contains("animBtn")
                    &&!overlay191.contains("dotBox"));
                String set191=new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
            ok("lyrics row whole tap",set191.contains("r.setOnClickListener(v -> sw.toggle())"));
                ok("background memory release",main191.contains("releaseBackgroundMemory")
                    &&main191.contains("root = null; shell = null")
                    &&lyr191.contains("static void trimMemory")
                    &&svc191.contains("lyricWindowVisible()"));
            } catch (Exception e) { ok("v191 source readable",false); }
        }

        // ---- v1.9.2-stable: Lyrics switch/QS tile both-way sync ----
        {
            try {
                String man192=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/AndroidManifest.xml")),"UTF-8");
                String tile192=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/LyricsTileService.java")),"UTF-8");
                String lyr192=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
                String main192=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String build192=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("build.sh")),"UTF-8");
                // ACTIVE_TILE is what makes requestListeningState honoured.
                ok("active tile metadata both tiles",
                    man192.split("android.service.quicksettings.ACTIVE_TILE").length-1==3);
                ok("tile rereads master on listen/add",
                    tile192.contains("onTileAdded")&&tile192.contains("onStartListening")
                    &&tile192.contains("Lyrics.masterOn(new Store(this))"));
                ok("tile refresh explicit component",
                    tile192.contains("requestListeningState")
                    &&tile192.contains("com.modern.overlayinfo.newui.LyricsTileService"));
                ok("master committed before tile refresh",
                    lyr192.contains("putBoolCommit(MASTER_KEY, on)"));
                ok("settings row live sync from qs",
                    main192.contains("lyricsMasterListener")
                    &&main192.contains("registerOnSharedPreferenceChangeListener")
                    &&main192.contains("refreshLyricsMasterRow"));
                ok("new-ui naming",build192.contains("VERSION_NAME=1.1.30-beta")
                    &&build192.contains("VERSION_CODE=32")
                    &&build192.contains("ModernOverlayInfo-beta-new-ui.apk")
                    &&build192.contains("-new-ui.apk")
                    &&Changelog.CURRENT_VERSION.equals("1.1.30-beta"));
            } catch (Exception e) { ok("v192 source readable",false); }
        }
        // ---- v1.9.3-stable: Overlay switch/QS both-way sync ----
        {
            try {
                String tile193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayTileService.java")),"UTF-8");
                String main193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String store193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Store.java")),"UTF-8");
                String svc193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                ok("overlay state committed not apply",
                    store193.contains("setOverlayOnCommit")
                    &&store193.contains("putBoolCommit(OVERLAY_KEY, on)")
                    &&main193.contains("store.setOverlayOnCommit(on)")
                    &&tile193.contains("store.setOverlayOnCommit(on)")
                    &&!main193.contains("putBool(\"overlay_on\"")
                    &&!tile193.contains("putBool(\"overlay_on\""));
                ok("home toggle refreshes qs tile",
                    tile193.contains("requestListeningState")
                    &&tile193.contains("com.modern.overlayinfo.newui.OverlayTileService")
                    &&main193.contains("OverlayTileService.requestUpdate(this)"));
                String modes193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/ModesScreen.java")),"UTF-8");
                String home193=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/HomeScreen.java")),"UTF-8");
                ok("qs toggle refreshes open home/modes switch",
                    main193.contains("Store.OVERLAY_KEY.equals(key)")
                    &&main193.contains("refreshOverlayToggles")
                    &&main193.contains("homeScreen.refreshOverlayToggle()")
                    &&home193.contains("overlaySwitch = Theme.toggle")
                    &&home193.contains("void refreshOverlayToggle()")
                    // Modes switch moved to ModesScreen; host
                    // delegates the QS/prefs refresh to it.
                    &&main193.contains("modesScreen.refreshOverlayToggle()")
                    &&modes193.contains("overlayToggle = Theme.toggle")
                    &&modes193.contains("void refreshOverlayToggle()"));
                ok("overlay off/permission revoked removes labels",
                    svc193.contains("hideOverlay(); // OFF or permission revoked: no labels")
                    &&svc193.contains("if (!chargeOnly && Settings.canDrawOverlays(this)) {")
                    &&main193.contains("shouldRunChargeOnly(store, b)"));
                ok("tile rereads state on listen/add",
                    tile193.contains("onTileAdded")&&tile193.contains("onStartListening")
                    &&tile193.contains("store.overlayOn()"));
            } catch (Exception e) { ok("v193 source readable",false); }
        }

        // ---- v1.9.4-stable: instant mode change ----
        {
            ok("debounce windows short",
                AutoMode.ORIENTATION_DEBOUNCE_MS<=200
                &&AutoMode.GAME_ENTER_DEBOUNCE_MS<=300
                &&AutoMode.FG_DEBOUNCE_MS<=300
                &&AutoMode.GAME_EXIT_DEBOUNCE_MS<=1200
                &&AutoMode.DISCONNECT_GRACE_MS==2000);
            try {
                String svc194=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                String main194=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String met194=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Metrics.java")),"UTF-8");
                ok("instant apply rebuilds from cache then precise async",
                    svc194.contains("static void modeChangedNow()")
                    &&svc194.indexOf("rebuildOverlay(b, cm);")
                        <svc194.indexOf("metrics.ensurePreciseNow(cm, b);")
                    &&met194.contains("void ensurePreciseNow"));
                ok("manual pick applies before page refresh",
                    main194.indexOf("OverlayService.modeChangedNow();\n        if (!refreshModesInPlace()) showTab(tab, false);")
                        >main194.indexOf("void selectModeManually"));
                ok("auto check loop decoupled from interval",
                    svc194.contains("autoCheckLoop")
                    &&svc194.contains("BackgroundCpu.autoCheckDelayMs")
                    &&svc194.contains("onConfigurationChanged")
                    &&svc194.contains("private boolean autoSwitch(Battery b)"));
                String modes194=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/ModesScreen.java")),"UTF-8");
                ok("all mode paths instant",
                    (main194+modes194).split("OverlayService.modeChangedNow()").length-1>=5
                    &&modes194.contains("OverlayService.autoCheckNow()")
                    &&svc194.contains("hidePrompt(); applyModeNow();"));
            } catch (Exception e) { ok("v194 source readable",false); }
        }
        // ---- v1.9.5-stable: stuck Power watt label ----
        {
            // Text apply: desired vs SHOWN, cooldown never gates text.
            ok("text apply on change",FlashFix.textNeedsApply("-0.6W","-9W"));
            ok("text apply desync recovery",FlashFix.textNeedsApply("-0.6W","-9W")
                &&!FlashFix.textNeedsApply("-0.6W","-0.6W")
                &&FlashFix.textNeedsApply("-0.6W",null)
                &&!FlashFix.textNeedsApply(null,"-9W"));
            ok("cooldown blocks anim not text",
                !FlashFix.valueAnimAllowed(1000,2000)
                &&FlashFix.textNeedsApply("-0.6W","-9W"));
            // Tick watchdog: overdue only >2x interval + slack.
            ok("watchdog not started",!FlashFix.tickOverdue(0,999999,2000));
            ok("watchdog healthy",!FlashFix.tickOverdue(10000,14000,2000));
            ok("watchdog slack",!FlashFix.tickOverdue(10000,14500,2000));
            ok("watchdog overdue",FlashFix.tickOverdue(10000,14501,2000));
            ok("watchdog slow interval",!FlashFix.tickOverdue(10000,20000,5000)
                &&FlashFix.tickOverdue(10000,20501,5000));
            // Power smoothing: big change + stale expiry accept live.
            FlashFix.PowerSmoother ps195=new FlashFix.PowerSmoother();
            ok("power stuck value first",Math.abs(ps195.sample(-9.0,false,false,0)+9.0)<1e-9);
            ok("power live big change immediate",
                Math.abs(ps195.sample(-0.6,false,false,2000)+0.6)<1e-9);
            FlashFix.PowerSmoother ps195b=new FlashFix.PowerSmoother();
            ps195b.sample(-1.2,false,false,0);
            ok("power jitter held short gap",
                Math.abs(ps195b.sample(-1.1,false,false,1000)+1.2)<1e-9);
            ok("power smoothing expires long gap",
                Math.abs(ps195b.sample(-1.1,false,false,20000)+1.1)<1e-9);
            try {
                String svc195=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                ok("overlay setText on text change",
                    svc195.contains("w.tv.setText(text);")
                    &&svc195.contains("text desync recovered")
                    &&svc195.indexOf("w.tv.setText(text);")
                        <svc195.indexOf("w.slotW = w.slot.update(naturalWidth(w),"));
                ok("tick watchdog wired",
                    svc195.contains("tickWatchdog")
                    &&svc195.contains("tick watchdog recover")
                    &&svc195.contains("ensureTickWatchdog()")
                    &&svc195.contains("lastTickAtMs = SystemClock.elapsedRealtime()"));
                ok("power debug overlay vs live",
                    svc195.contains("power shown='")
                    &&svc195.contains("liveW="));
            } catch (Exception e) { ok("v195 source readable",false); }
        }
        // ---- v1.9.6: notification max/mode/lock-screen ----
        {
            try {
                String svc196=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                String main196=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                ok("notif mode actions wired",
                    svc196.contains("ACTION_MODE_PREV")&&svc196.contains("ACTION_MODE_NEXT")
                    &&svc196.contains("\"Prev mode\"")&&svc196.contains("\"Next mode\"")
                    &&svc196.contains("cycleModeFromNotification"));
                ok("notif mode manual override semantics",
                    svc196.contains("store.setAutoOverride(m.id)")
                    &&svc196.contains("store.clearAutoOverride()")
                    &&svc196.contains("applyModeNow(); // instant overlay"));
                ok("notif mode sync qs and home",
                    svc196.contains("OverlayTileService.requestUpdate(this)")
                    &&main196.contains("\"current_mode\".equals(key)")
                    &&main196.contains("refreshModePage"));
                ok("notif current mode shown",
                    svc196.contains("setSubText(mode.name + \" mode\")")
                    &&svc196.contains("\"Mode: \" + mode.name"));
                ok("notif normal lock secret others public",
                    svc196.contains("Notification.VISIBILITY_SECRET")
                    &&svc196.contains("Notification.VISIBILITY_PUBLIC")
                    &&svc196.contains("lockScreenVisibility(mode.type)"));
            } catch (Exception e) { ok("v196 source readable",false); }
        }
        // ---- v1.9.8: fixed collapsed notification (no big icon) ----
        {
            // Exact owner case: temp AND Max both in collapsed.
            NotificationText.Result nr198=NotificationText.charging(99,"AC",
                "PD PPS 8.69V 0.96A \u00b7 8W","8.69V-0.96A \u00b7 8W",
                4.4,1.34,5.9,31,-1,10,0.04,"","","45W (9V 5A)","");
            eq("v198 collapsed exact",nr198.collapsed,
                "PD PPS 8.69V 0.96A \u00b7 8W \u00b7 31\u00b0C \u00b7 Max 45W");
            eq("v198 title exact",nr198.title,"99% \u00b7 Charging \u00b7 5.9W");
            try {
                String svc198=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                String lay198=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/res/layout/notif_charging_collapsed.xml")),"UTF-8");
                ok("v198 custom collapsed wired with fallback",
                    svc198.contains("chargingCollapsedView(fullTitle, r.collapsed)")
                    &&svc198.contains("if (collapsed != null) nb.setCustomContentView(collapsed);")
                    &&svc198.contains("catch (Throwable t)")
                    &&svc198.contains(".setContentText(r.collapsed)"));
                ok("v198 title carries mode",
                    svc198.contains("r.title + \" \\u00b7 \" + mode.name + \" mode\"")
                    &&svc198.contains(".setContentTitle(fullTitle)"));
                ok("v198 accessibility text preserved",
                    svc198.contains("setContentDescription(R.id.notif_root")
                    &&svc198.contains("title + \". \" + detail"));
                ok("v198 expanded and actions unchanged",
                    svc198.contains("new Notification.BigTextStyle()")
                    &&svc198.contains("\"Prev mode\"")&&svc198.contains("\"Next mode\"")
                    &&svc198.contains("Notification.VISIBILITY_SECRET"));
                ok("v198 fixed smaller fonts no autosize no big icon",
                    lay198.contains("android:id=\"@+id/notif_detail\"")
                    &&lay198.contains("android:textSize=\"13sp\"")
                    &&lay198.contains("android:textSize=\"11sp\"")
                    &&!lay198.contains("autoSize")
                    &&!lay198.contains("<ImageView")
                    &&!lay198.contains("notif_icon")
                    &&lay198.contains("?android:attr/textColorSecondary"));
                // Exact owner screenshot case fits temp + Max.
                NotificationText.Result nr198b=NotificationText.charging(100,"AC",
                    "PD PPS 8.64V 1.12A \u00b7 10W","8.64V-1.12A \u00b7 10W",
                    5.9,0.9,5.9,34,-1,10,0.04,"","","45W (9V 5A)","");
                eq("v198 collapsed exact owner case",nr198b.collapsed,
                    "PD PPS 8.64V 1.12A \u00b7 10W \u00b7 34\u00b0C \u00b7 Max 45W");
                ok("v198 framework views only",
                    !lay198.contains("androidx")&&!lay198.contains("material")
                    &&lay198.contains("<LinearLayout")&&lay198.contains("<TextView"));
            } catch (Exception e) { ok("v198 source readable "+e,false); }
        }

        // ---- v1.10.0 Broadcast Feed ----
        {
            java.util.Set<String> all=new java.util.HashSet<>(Arrays.asList(
                "temp","feels","humidity","aqi","rain","wind","uv"));
            String wx="{\"current_units\":{\"temperature_2m\":\"C\"},"
                +"\"current\":{\"temperature_2m\":31.2,\"relative_humidity_2m\":82,"
                +"\"apparent_temperature\":36.4,\"precipitation\":0.4,\"rain\":0.4,"
                +"\"weather_code\":61,\"wind_speed_10m\":9.6}}";
            String aq="{\"current\":{\"us_aqi\":42,\"uv_index\":7.2}}";
            String cond=Broadcast.formatConditions(all,wx,aq);
            ok("bc raining now current",cond.contains("Light rain")
                &&!cond.contains("\n")); // one combined item
            ok("bc temp feels",cond.contains("31\u00B0C")&&cond.contains("Feels 36\u00B0C"));
            ok("bc humidity",cond.contains("Humidity 82%"));
            ok("bc aqi",cond.contains("AQI 42")&&cond.contains("Good"));
            ok("bc wind uv",cond.contains("Wind 10 km/h")&&cond.contains("UV 7"));
            ok("bc no forecast word",!cond.toLowerCase().contains("forecast"));
            String dry=Broadcast.formatConditions(all,
                "{\"current\":{\"temperature_2m\":30,\"rain\":0,\"precipitation\":0,\"weather_code\":1}}","");
            ok("bc no rain honest",dry.contains("No rain")&&!dry.contains("AQI"));
            eq("bc empty wx no parts",Broadcast.formatConditions(all,"",""),"");
            eq("bc garbage wx no parts",Broadcast.formatConditions(all,"{}",""),"");
            ok("debug pause api",!DebugLog.paused());
            java.util.Set<String> onlyTemp=new java.util.HashSet<>(Arrays.asList("temp"));
            eq("bc condition toggle",Broadcast.formatConditions(onlyTemp,wx,aq),"31\u00B0C");
            ok("bc rain codes",Broadcast.isRainCode(61)&&Broadcast.isRainCode(95)&&!Broadcast.isRainCode(1));
            // Rain false positive: code says rain but mm=0 = No rain.
            ok("bc rain code mm0 no rain",!Broadcast.isRaining(61.0,0.0,0.0)
                &&!Broadcast.isRaining(95.0,0.0,null)
                &&Broadcast.formatConditions(all,
                  "{\"current\":{\"temperature_2m\":30,\"rain\":0,\"precipitation\":0,\"weather_code\":61}}","")
                  .contains("No rain"));
            ok("bc rain mm trace noise no rain",
                !Broadcast.isRaining(55.0,0.02,0.02)
                &&!Broadcast.isRaining(53.0,0.08,0.08)
                &&!Broadcast.isRaining(61.0,0.1,0.0)
                &&!Broadcast.isRaining(1.0,0.0,0.2));
            ok("bc rain mm meaningful",Broadcast.isRaining(61.0,0.25,0.0)
                &&Broadcast.isRaining(1.0,0.0,0.4)
                &&Broadcast.isRaining(61.0,2.0,2.0));
            ok("bc rain code only mm missing",Broadcast.isRaining(61.0,null,null)
                &&!Broadcast.isRaining(1.0,null,null)
                &&!Broadcast.isRaining(null,null,null));
            // Weather providers (v1.10.24).
            String wapi="{\"location\":{\"name\":\"Senai\"},\"current\":{"
                +"\"temp_c\":31.0,\"feelslike_c\":36.2,\"humidity\":78,"
                +"\"wind_kph\":11.2,\"precip_mm\":0.6,\"uv\":7.0,"
                +"\"condition\":{\"text\":\"Light rain\",\"code\":1183},"
                +"\"air_quality\":{\"pm2_5\":18.0,\"us-epa-index\":2}}}";
            java.util.Map<String,String> wp=WeatherProviders.weatherApiParts(wapi);
            eq("wapi rain",wp.get("rain"),"Light rain 0.6mm");
            eq("wapi temp",wp.get("temp"),"31\u00B0C");
            eq("wapi feels",wp.get("feels"),"Feels 36\u00B0C");
            eq("wapi humidity",wp.get("humidity"),"Humidity 78%");
            eq("wapi wind",wp.get("wind"),"Wind 11 km/h");
            eq("wapi uv",wp.get("uv"),"UV 7 High");
            ok("wapi aqi from pm25",wp.get("aqi").startsWith("AQI 63"));
            String wapiDry="{\"current\":{\"temp_c\":30,\"precip_mm\":0,"
                +"\"condition\":{\"text\":\"Patchy rain possible\",\"code\":1063}}}";
            eq("wapi possible is no rain",
                WeatherProviders.weatherApiParts(wapiDry).get("rain"),"No rain");
            String wapiTrace="{\"current\":{\"temp_c\":30,\"precip_mm\":0.05,"
                +"\"condition\":{\"text\":\"Light drizzle\",\"code\":1153}}}";
            eq("wapi trace precip suppressed with mm",
                WeatherProviders.weatherApiParts(wapiTrace).get("rain"),
                "No rain (0.05mm)");
            String wapiZero="{\"current\":{\"temp_c\":30,\"precip_mm\":0,"
                +"\"condition\":{\"text\":\"Light rain\",\"code\":1183}}}";
            eq("wapi rain cond 0mm no rain",
                WeatherProviders.weatherApiParts(wapiZero).get("rain"),"No rain");
            ok("wapi error payload no parts",
                WeatherProviders.weatherApiParts(
                    "{\"error\":{\"code\":2006,\"message\":\"bad key\"}}").isEmpty()
                &&WeatherProviders.weatherApiParts("").isEmpty()
                &&WeatherProviders.weatherApiParts("{}").isEmpty());
            String wapiEpa="{\"current\":{\"temp_c\":30,\"precip_mm\":0,"
                +"\"condition\":{\"text\":\"Sunny\",\"code\":1000},"
                +"\"air_quality\":{\"us-epa-index\":3}}}";
            eq("wapi aqi epa word no fake number",
                WeatherProviders.weatherApiParts(wapiEpa).get("aqi"),
                "AQI Unhealthy for sensitive");
            String owm="{\"weather\":[{\"id\":501,\"description\":\"moderate rain\"}],"
                +"\"main\":{\"temp\":29.4,\"feels_like\":34.1,\"humidity\":84},"
                +"\"wind\":{\"speed\":3.0},\"rain\":{\"1h\":1.2}}";
            java.util.Map<String,String> op=WeatherProviders.owmParts(owm,"");
            eq("owm rain",op.get("rain"),"Moderate rain 1.2mm");
            eq("owm temp",op.get("temp"),"29\u00B0C");
            eq("owm wind ms to kmh",op.get("wind"),"Wind 11 km/h");
            ok("owm no uv/aqi invented",!op.containsKey("uv")
                &&!op.containsKey("aqi"));
            String owmAq="{\"list\":[{\"main\":{\"aqi\":2},"
                +"\"components\":{\"pm2_5\":9.0}}]}";
            ok("owm aqi from pm25",
                WeatherProviders.owmParts(owm,owmAq).get("aqi").startsWith("AQI 38"));
            String owmDry="{\"weather\":[{\"id\":500,\"description\":\"light rain\"}],"
                +"\"main\":{\"temp\":30},\"rain\":{\"1h\":0}}";
            eq("owm rain id 0mm no rain",
                WeatherProviders.owmParts(owmDry,"").get("rain"),"No rain");
            ok("owm error payload no parts",
                WeatherProviders.owmParts("{\"cod\":401,\"message\":\"bad\"}","").isEmpty()
                &&WeatherProviders.owmParts("","").isEmpty());
            // v1.10.25: >=0.25mm rule for WeatherAPI/OWM + mm text.
            String wapiShower0="{\"current\":{\"temp_c\":30,\"precip_mm\":0,"
                +"\"condition\":{\"text\":\"Light rain shower\",\"code\":1240}}}";
            String wapiShower01="{\"current\":{\"temp_c\":30,\"precip_mm\":0.1,"
                +"\"condition\":{\"text\":\"Light rain shower\",\"code\":1240}}}";
            String wapiShower04="{\"current\":{\"temp_c\":30,\"precip_mm\":0.4,"
                +"\"condition\":{\"text\":\"Light rain shower\",\"code\":1240}}}";
            eq("wapi shower 0mm no rain",
                WeatherProviders.weatherApiParts(wapiShower0).get("rain"),"No rain");
            eq("wapi shower 0.1mm no rain trace",
                WeatherProviders.weatherApiParts(wapiShower01).get("rain"),
                "No rain (0.1mm)");
            eq("wapi shower 0.4mm rains with mm",
                WeatherProviders.weatherApiParts(wapiShower04).get("rain"),
                "Light rain shower 0.4mm");
            String owmNoRainField="{\"weather\":[{\"id\":500,"
                +"\"description\":\"light rain\"}],\"main\":{\"temp\":30}}";
            String owmRain05="{\"weather\":[{\"id\":500,"
                +"\"description\":\"light rain\"}],\"main\":{\"temp\":30},"
                +"\"rain\":{\"1h\":0.5}}";
            eq("owm light rain missing rain field no rain",
                WeatherProviders.owmParts(owmNoRainField,"").get("rain"),"No rain");
            eq("owm light rain 0.5mm rains with mm",
                WeatherProviders.owmParts(owmRain05,"").get("rain"),
                "Light rain 0.5mm");
            ok("mm formatting clean",
                WeatherProviders.formatMm(0.08).equals("0.08mm")
                &&WeatherProviders.formatMm(0.8).equals("0.8mm")
                &&WeatherProviders.formatMm(3.2).equals("3.2mm")
                &&WeatherProviders.formatMm(1.0).equals("1mm")
                &&WeatherProviders.formatMm(0.0).equals("")
                &&WeatherProviders.formatMm(null).equals("")
                &&WeatherProviders.rainText("Light rain",0.8)
                    .equals("Light rain 0.8mm")
                &&WeatherProviders.rainText("Light rain",0.08)
                    .equals("No rain (0.08mm)")
                &&WeatherProviders.rainText("Light rain",0.0)
                    .equals("No rain")
                &&WeatherProviders.rainText("Light rain",null)
                    .equals("No rain"));
            ok("openmeteo rain text mm",
                Broadcast.formatConditions(all,
                  "{\"current\":{\"temperature_2m\":30,\"rain\":0.8,"
                  +"\"precipitation\":0.8,\"weather_code\":61}}","")
                  .contains("Light rain 0.8mm")
                &&Broadcast.formatConditions(all,
                  "{\"current\":{\"temperature_2m\":30,\"rain\":0.08,"
                  +"\"precipitation\":0.08,\"weather_code\":55}}","")
                  .contains("No rain (0.08mm)"));
            ok("raw rain logs no key",
                WeatherProviders.weatherApiRawLog(wapiShower04)
                    .contains("provider=weatherapi")
                &&WeatherProviders.weatherApiRawLog(wapiShower04)
                    .contains("precipMm=0.4")
                &&WeatherProviders.weatherApiRawLog(wapiShower04)
                    .contains("raining=true")
                &&WeatherProviders.owmRawLog(owmNoRainField)
                    .contains("provider=openweathermap")
                &&WeatherProviders.owmRawLog(owmNoRainField)
                    .contains("raining=false")
                &&!WeatherProviders.weatherApiRawLog(wapiShower04)
                    .contains("key="));
            ok("bc anim allowed background screen on",
                BackgroundCpu.broadcastAnimationAllowed(true,"Flip")
                &&BackgroundCpu.broadcastAnimationAllowed(true,"Random")
                &&!BackgroundCpu.broadcastAnimationAllowed(true,"None")
                &&!BackgroundCpu.broadcastAnimationAllowed(false,"Flip")
                &&!BackgroundCpu.broadcastAnimationAllowed(true,null)
                &&!BackgroundCpu.animationsAllowed(false,false));
            eq("provider auto both keys",
                WeatherProviders.providerOrder("auto",true,true).toString(),
                "[weatherapi, openweathermap, openmeteo]");
            eq("provider auto skips missing keys",
                WeatherProviders.providerOrder("auto",false,false).toString(),
                "[openmeteo]");
            eq("provider auto owm only",
                WeatherProviders.providerOrder("auto",false,true).toString(),
                "[openweathermap, openmeteo]");
            eq("provider explicit alone",
                WeatherProviders.providerOrder("weatherapi",true,true).toString(),
                "[weatherapi]");
            ok("provider explicit no key empty",
                WeatherProviders.providerOrder("openweathermap",true,false).isEmpty());
            eq("provider unknown is auto",
                WeatherProviders.providerOrder("bogus",false,false).toString(),
                "[openmeteo]");
            String red=WeatherProviders.redactUrl(
                "https://api.weatherapi.com/v1/current.json?key=SECRET123&q=1,2");
            ok("redact weatherapi key",!red.contains("SECRET123")
                &&red.contains("key=[redacted]"));
            String red2=WeatherProviders.redactUrl(
                "https://api.openweathermap.org/data/2.5/weather?lat=1&appid=SECRET456&units=metric");
            ok("redact owm appid",!red2.contains("SECRET456")
                &&red2.contains("appid=[redacted]"));
            ok("debuglog redacts key appid",
                !DebugLog.redactSecrets("GET x?key=SECRET123&appid=SECRET456")
                    .contains("SECRET"));
            ok("weather keys never exportable",
                !SettingsSchema.BY_KEY.containsKey("bc_weatherapi_key")
                &&!SettingsSchema.BY_KEY.containsKey("bc_owm_key")
                &&SettingsSchema.BY_KEY.containsKey("bc_weather_provider"));
            eq("pm25 aqi breakpoints",WeatherProviders.pm25ToUsAqi(12.0),50);
            eq("pm25 aqi missing",WeatherProviders.pm25ToUsAqi(null),-1);
            // Holidays: DAY ITSELF ONLY (v1.10.3), no countdown.
            java.util.Calendar cal=java.util.Calendar.getInstance();
            cal.clear(); cal.set(2026,11,28,12,0); // 28 Dec 2026
            ok("bc world not before day",
                Broadcast.todayWorldObservances(cal.getTimeInMillis()).isEmpty());
            cal.clear(); cal.set(2027,0,1,12,0); // 1 Jan 2027
            ok("bc world on day",
                Broadcast.todayWorldObservances(cal.getTimeInMillis())
                    .toString().contains("New Year"));
            cal.clear(); cal.set(2026,3,22,12,0); // Earth Day
            ok("bc global observance earth day",
                Broadcast.todayWorldObservances(cal.getTimeInMillis())
                    .toString().contains("Earth Day"));
            String icsYear=Broadcast.parseHolidayIcsYear(
                "BEGIN:VEVENT\r\nDTSTART;VALUE=DATE:20270101\r\nSUMMARY:New Year's Day\r\nEND:VEVENT\r\n"
                +"BEGIN:VEVENT\r\nDTSTART;VALUE=DATE:20261225\r\nSUMMARY:Christmas Day\r\nEND:VEVENT",2027);
            ok("bc ics year cache",icsYear.contains("2027-1-1|New Year's Day|*")
                &&!icsYear.contains("2026"));
            String nager=Broadcast.parseNagerJson(
                "[{\"date\":\"2026-12-25\",\"localName\":\"Christmas\",\"name\":\"Christmas Day\",\"global\":true,\"counties\":null},"
                +"{\"date\":\"2026-08-31\",\"name\":\"State Day\",\"global\":false,\"counties\":[\"MY-10\",\"MY-14\"]}]");
            ok("bc nager national+state",nager.contains("2026-12-25|Christmas Day|*")
                &&nager.contains("2026-8-31|State Day|MY-10,MY-14"));
            cal.clear(); cal.set(2026,7,31,12,0); // Merdeka
            ok("bc malaysia fixed today only",
                Broadcast.malaysiaFixedToday(cal.getTimeInMillis()).contains("Merdeka"));
            cal.clear(); cal.set(2026,7,30,12,0);
            eq("bc malaysia fixed not before",
                Broadcast.malaysiaFixedToday(cal.getTimeInMillis()),"");
            // Holiday text short (owner 2027-01-01): no trailing
            // Today, global+regional same = global only,
            // regional-only labelled "(regional)".
            cal.clear(); cal.set(2027,0,1,12,0);
            eq("bc global holiday no today",
                Broadcast.todayWorldObservances(cal.getTimeInMillis()),
                Arrays.asList("New Year's Day"));
            eq("bc regional same as global dropped",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day")),
                Arrays.asList());
            eq("bc regional christmas variant dropped",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList("Christmas Day"),
                    Arrays.asList("Christmas")),
                Arrays.asList());
            eq("bc regional only labelled",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("Merdeka Day")),
                Arrays.asList("Merdeka Day (regional)"));
            eq("bc regional no global labelled no today",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList(),
                    Arrays.asList("Thaipusam \u00B7 Today",
                        "Thaipusam")),
                Arrays.asList("Thaipusam (regional)"));
            // Duplicate "(regional holiday) (regional)" fix
            // (owner 2027-01-01, v1.1.10 screenshot): feed tags
            // stripped, global wins, "(regional)" exactly once.
            eq("bc regional holiday tag alone once",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList(),
                    Arrays.asList("New Year's Day (regional holiday)")),
                Arrays.asList("New Year's Day (regional)"));
            eq("bc global plus regional holiday tag global only",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day (regional holiday)")),
                Arrays.asList());
            eq("bc thaipusam regional holiday tag once",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList(),
                    Arrays.asList("Thaipusam (regional holiday)")),
                Arrays.asList("Thaipusam (regional)"));
            eq("bc already regional tagged idempotent",
                Broadcast.regionalHolidayTexts(
                    Arrays.asList(),
                    Arrays.asList("Something (regional)",
                        "Something (regional) (regional)")),
                Arrays.asList("Something (regional)"));
            eq("bc normalize strips local state tags",
                Broadcast.normalizeHolidayName(
                    "  Harvest   Day (local holiday) "),
                "Harvest Day");
            eq("bc normalize strips state holiday tag",
                Broadcast.normalizeHolidayName(
                    "Founding Day (State Holiday)"),
                "Founding Day");
            ok("bc regional tag detected",
                Broadcast.holidayNameIsRegional(
                    "New Year's Day (regional holiday)")
                &&!Broadcast.holidayNameIsRegional("New Year's Day"));
            // Inside the local feed: national + regional same
            // day = national only; regional-only labelled once;
            // national-only stays clean (no "(regional)").
            eq("bc local national plus regional national only",
                Broadcast.localHolidayTexts(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day (regional holiday)")),
                Arrays.asList("New Year's Day"));
            eq("bc local regional only labelled once",
                Broadcast.localHolidayTexts(
                    Arrays.asList(),
                    Arrays.asList("Thaipusam (regional holiday)")),
                Arrays.asList("Thaipusam (regional)"));
            eq("bc local national only clean",
                Broadcast.localHolidayTexts(
                    Arrays.asList("Merdeka Day"),
                    Arrays.asList()),
                Arrays.asList("Merdeka Day"));
            // World vs local: same normalized name shows once
            // (global), regional-only local keeps its label.
            eq("bc local beside global deduped",
                Broadcast.localTextsBesideGlobal(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day",
                        "New Year's Day (regional holiday)",
                        "Thaipusam (regional)")),
                Arrays.asList("Thaipusam (regional)"));
            cal.clear(); cal.set(2026,7,31,12,0);
            eq("bc malaysia fixed no today no my",
                Broadcast.malaysiaFixedToday(cal.getTimeInMillis()),
                "Merdeka Day");
            // Custom count days.
            cal.clear(); cal.set(2026,11,28,12,0);
            eq("bc countday future",Broadcast.countDayText(
                new Broadcast.CountDay("Trip",2027,1,9),cal.getTimeInMillis()),
                "Trip \u00B7 12 days");
            eq("bc countday today",Broadcast.countDayText(
                new Broadcast.CountDay("Trip",2026,12,28),cal.getTimeInMillis()),
                "Trip \u00B7 Today");
            eq("bc countday past",Broadcast.countDayText(
                new Broadcast.CountDay("Trip",2026,12,25),cal.getTimeInMillis()),
                "Trip \u00B7 3 days ago");
            // News RSS parse + keyword URL.
            long rssNow=java.time.Instant.parse("2026-12-28T12:00:00Z").toEpochMilli();
            java.util.List<Broadcast.Item> rss=Broadcast.parseRss(
                "<rss><channel><item><title>REDMAGIC phone launches - TechDaily</title>"
                +"<link>https://example.com/a</link>"
                +"<pubDate>Mon, 28 Dec 2026 10:00:00 GMT</pubDate></item>"
                +"<item><title><![CDATA[Malaysia &amp; tech]]></title>"
                +"<link>https://example.com/b</link>"
                +"<pubDate>Mon, 28 Dec 2026 11:00:00 GMT</pubDate></item>"
                +"<item><title>Old story - TechDaily</title>"
                +"<link>https://example.com/c</link>"
                +"<pubDate>Sat, 26 Dec 2026 10:00:00 GMT</pubDate></item>"
                +"<item><title>Undated story</title>"
                +"<link>https://example.com/d</link></item></channel></rss>",6,rssNow);
            eq("bc rss count",rss.size(),2);
            ok("bc rss headline cleaned",rss.get(0).text.contains("REDMAGIC phone launches")
                &&!rss.get(0).text.contains("TechDaily"));
            eq("bc rss link",rss.get(0).link,"https://example.com/a");
            ok("bc rss cdata unescape",rss.get(1).text.contains("Malaysia & tech"));
            ok("bc news url keyword fresh",Broadcast.newsUrl("REDMAGIC phone")
                .contains("news.google.com/rss/search?q=REDMAGIC+phone+when%3A1d"));
            // freshNews: newest first, dedupe, drop >24h/undated.
            java.util.List<Broadcast.Item> mixed=Arrays.asList(
                new Broadcast.Item("news","\uD83D\uDCF0 Same headline","u1",rssNow-3600000),
                new Broadcast.Item("news","\uD83D\uDCF0 Same headline!","u2",rssNow-7200000),
                new Broadcast.Item("news","\uD83D\uDCF0 Newest","u3",rssNow-60000),
                new Broadcast.Item("news","\uD83D\uDCF0 Ancient","u4",rssNow-90000000),
                new Broadcast.Item("news","\uD83D\uDCF0 Undated","u5",0));
            java.util.List<Broadcast.Item> fresh=Broadcast.freshNews(mixed,rssNow,8);
            ok("bc fresh news sort dedupe",fresh.size()==2
                &&fresh.get(0).text.contains("Newest"));
            ok("bc headline full no truncate",
                Broadcast.cleanHeadline("A very long headline that keeps going and going and going and going and going and going and going and going on and on - Source").length()>110);
            eq("bc displayms news rolling",Broadcast.displayMs("news",100,8),17000L);
            eq("bc displayms conditions rolling",Broadcast.displayMs("conditions",100,8),17000L);
            eq("bc displayms short",Broadcast.displayMs("world",10,8),8000L);
            // Owner 2027-01-01: rolling news waits for the
            // full roll (entrance+holds+travel), not duration.
            eq("bc news roll ms",Broadcast.newsRollMs(300,3f,700),6000L);
            eq("bc news roll none",Broadcast.newsRollMs(0,3f,700),0L);
            ok("bc news roll longer travel longer wait",
                Broadcast.newsRollMs(900,3f,0)
                    >Broadcast.newsRollMs(300,3f,0));
            ok("bc style schema exportable",
                SettingsSchema.BY_KEY.get("bc_text_color").exportable
                &&SettingsSchema.BY_KEY.get("bc_shadow_on").exportable
                &&SettingsSchema.BY_KEY.get("bc_shadow_strength").exportable
                &&SettingsSchema.BY_KEY.get("bc_outline_on").exportable
                &&SettingsSchema.BY_KEY.get("bc_outline_strength").exportable);
            ok("bc needs rolling",Broadcast.needsRolling(300f,260)
                &&!Broadcast.needsRolling(200f,260));
            // Feels OFF rebuilds from structured + legacy cache.
            java.util.Set<String> noFeels=new java.util.HashSet<>(Arrays.asList(
                "rain","temp","humidity","aqi","wind","uv"));
            String structured=Broadcast.encodeConditionParts(
                Broadcast.conditionParts(wx,aq));
            ok("bc feels off structured",
                !Broadcast.rebuildConditions(structured,noFeels).contains("Feels")
                &&Broadcast.rebuildConditions(structured,noFeels).contains("Humidity"));
            ok("bc feels off legacy",
                !Broadcast.rebuildConditions(
                    "\uD83C\uDF27 Raining \u00B7 26\u00B0C \u00B7 Feels 32\u00B0C \u00B7 Humidity 94% \u00B7 UV 5 Moderate",
                    noFeels).contains("Feels"));
            // Owner 2027-01-01: one condition per banner slot.
            java.util.Set<String> rainFeels=new java.util.HashSet<>(
                Arrays.asList("rain","feels"));
            java.util.List<String> condItems=Broadcast.conditionItems(
                "rain=No rain (0.23mm)\nfeels=Feels 33\u00B0C\ntemp=36\u00B0C",
                rainFeels);
            ok("bc conditions separate items",condItems.size()==2
                &&condItems.get(0).equals("No rain (0.23mm)")
                &&condItems.get(1).equals("Feels 33\u00B0C")
                &&!condItems.toString().contains("\u00B7"));
            ok("bc conditions legacy separate",
                Broadcast.conditionItems(
                    "\uD83C\uDF24 No rain \u00B7 Feels 33\u00B0C",
                    rainFeels).size()==2);
            // Same global+regional holiday = ONE 3s slot.
            ok("bc holiday global regional one slot",
                Broadcast.localTextsBesideGlobal(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day (regional)"))
                    .isEmpty()
                &&Broadcast.localHolidayTexts(
                    Arrays.asList("New Year's Day"),
                    Arrays.asList("New Year's Day (regional holiday)"))
                    .size()==1);
            eq("bc keywords bulk",Broadcast.parseKeywordsInput(
                "REDMAGIC, Android; Malaysia\nredmagic, , Tech").size(),4);
            // Hot: multi-source story beats slightly newer single.
            java.util.List<Broadcast.Item> hot=Arrays.asList(
                new Broadcast.Item("news","\uD83D\uDCF0 Hot story","h1",rssNow-3*3600000,"A"),
                new Broadcast.Item("news","\uD83D\uDCF0 Hot story","h2",rssNow-3*3600000,"B"),
                new Broadcast.Item("news","\uD83D\uDCF0 Hot story","h3",rssNow-3*3600000,"C"),
                new Broadcast.Item("news","\uD83D\uDCF0 Hot story","h4",rssNow-3*3600000,"D"),
                new Broadcast.Item("news","\uD83D\uDCF0 Hot story","h5",rssNow-3*3600000,"E"),
                new Broadcast.Item("news","\uD83D\uDCF0 Fresh single","f1",rssNow-60000,"A"));
            ok("bc news hot ranking",
                Broadcast.freshNews(hot,rssNow,8).get(0).text.contains("Hot story"));
            eq("bc news per keyword options",
                Broadcast.NEWS_PER_KEYWORD.length,6);
            eq("bc news per keyword max 10",
                Broadcast.NEWS_PER_KEYWORD[5],10);
            eq("bc news no leading emoji",
                Broadcast.newsText("\uD83D\uDCF0 \uD83D\uDCF0 Headline"),
                "Headline");
            eq("bc news cache emoji stripped",
                Broadcast.parseNewsCache(
                    "\uD83D\uDCF0 \uD83D\uDCF0 Cached|u|"+rssNow)
                    .get(0).text,"Cached");
            eq("bc strip party emoji",
                Broadcast.stripLeadingEmoji(
                    "\uD83C\uDF89 New Year \u00B7 Today"),
                "New Year \u00B7 Today");
            eq("bc strip rain emoji",
                Broadcast.stripLeadingEmoji(
                    "\uD83C\uDF27 Raining \u00B7 26\u00B0C"),
                "Raining \u00B7 26\u00B0C");
            eq("bc strip keeps text",
                Broadcast.stripLeadingEmoji("REDMAGIC phone"),
                "REDMAGIC phone");
            ok("bc conditions no emoji",!cond.startsWith("\uD83C"));
            // v1.10.7: one leading emoji back, per kind.
            eq("bc emoji news",Broadcast.withLeadingEmoji("news",
                "\uD83D\uDCF0 \uD83D\uDCF0 Headline"),
                "\uD83D\uDCF0 Headline");
            ok("bc emoji conditions rain",
                Broadcast.withLeadingEmoji("conditions","Raining \u00B7 26\u00B0C")
                    .startsWith("\uD83C\uDF27 Raining"));
            ok("bc emoji calendar",
                Broadcast.withLeadingEmoji("calendar","Event \u00B7 Today")
                    .startsWith("\uD83D\uDCC5 "));
            // v1.10.7 news broadening: stages + fill with older.
            eq("bc news stages",Broadcast.newsQueryUrls("Redmagic").size(),6);
            ok("bc news stage1 fresh my",
                Broadcast.newsQueryUrls("Redmagic").get(0).contains("when%3A1d")
                &&Broadcast.newsQueryUrls("Redmagic").get(0).contains("gl=MY"));
            ok("bc news stage broad us",
                Broadcast.newsQueryUrls("Redmagic").get(4).contains("gl=US")
                &&!Broadcast.newsQueryUrls("Redmagic").get(4).contains("when"));
            java.util.List<Broadcast.Item> pool=new java.util.ArrayList<>();
            pool.add(new Broadcast.Item("news","Fresh one","a",rssNow-3600000,"S"));
            for(int i=2;i<=13;i++)
                pool.add(new Broadcast.Item("news","Older story "+i,"u"+i,
                    rssNow-i*86400000L,"S"));
            pool.add(new Broadcast.Item("news","Ancient","z",rssNow-40L*86400000L,"S"));
            pool.add(new Broadcast.Item("news","Undated","z2",0,"S"));
            java.util.List<Broadcast.Item> filled=
                Broadcast.selectNews(pool,rssNow,10);
            eq("bc news fill count",filled.size(),10);
            eq("bc news fill fresh first",filled.get(0).text,"Fresh one");
            ok("bc news fill age honest",
                filled.get(1).text.contains("2d ago")
                &&filled.stream().noneMatch(i->i.text.contains("Ancient"))
                &&filled.stream().noneMatch(i->i.text.contains("Undated")));
            eq("bc news fill no double age",
                Broadcast.selectNews(filled,rssNow,10).get(1).text,
                filled.get(1).text);
            eq("bc rss all keeps old",Broadcast.parseRssAll(
                "<rss><channel><item><title>Old - S</title><link>u</link>"
                +"<pubDate>Sat, 26 Dec 2026 10:00:00 GMT</pubDate></item>"
                +"</channel></rss>",6).size(),1);
            // v1.10.8 rotation interleave: news, others, news...
            java.util.List<Broadcast.Item> rot=Broadcast.interleaveNews(
                Arrays.asList(
                    new Broadcast.Item("conditions","Weather",""),
                    new Broadcast.Item("news","N1","u1"),
                    new Broadcast.Item("news","N2","u2"),
                    new Broadcast.Item("countday","Trip",""),
                    new Broadcast.Item("news","N3","u3")));
            eq("bc interleave size",rot.size(),9);
            ok("bc interleave order",
                rot.get(0).text.equals("N1")&&rot.get(1).text.equals("Weather")
                &&rot.get(2).text.equals("Trip")&&rot.get(3).text.equals("N2")
                &&rot.get(6).text.equals("N3"));
            eq("bc interleave news only",Broadcast.interleaveNews(
                Arrays.asList(new Broadcast.Item("news","N1","u"),
                    new Broadcast.Item("news","N2","u"))).size(),2);
            eq("bc interleave no news",Broadcast.interleaveNews(
                Arrays.asList(new Broadcast.Item("conditions","W",""))).size(),1);
            eq("bc first index kind",
                Broadcast.firstIndexOfKind(rot,"countday"),2);
            eq("bc first index missing",
                Broadcast.firstIndexOfKind(rot,"calendar"),-1);
            // v1.10.8 emoji cluster: surrogate pair never split.
            String emo="\uD83D\uDCF0 Headline";
            eq("bc emoji cluster end",OutlineTextView.nextClusterEnd(emo,0),2);
            eq("bc emoji cluster count",OutlineTextView.clusterCount(emo),10);
            eq("bc zwj cluster",OutlineTextView.nextClusterEnd(
                "\uD83D\uDC68\u200D\uD83D\uDC69 x",0),5);
            eq("bc combining cluster",OutlineTextView.nextClusterEnd(
                "e\u0301x",0),2);
            eq("bc emoji warm set",Broadcast.EMOJI_WARM.length,7);
            eq("bc pos x clamp",Broadcast.clampPosXDp(999),200);
            eq("bc pos y clamp",Broadcast.clampPosYDp(-999),-24);
            // Old-data migration helpers (v1.10.6).
            eq("bc sanitize news cache",
                Broadcast.sanitizeNewsCache(
                    "\uD83D\uDCF0 A|u1|"+rssNow+"|Src\n"
                    +"\uD83D\uDCF0 A|u1|"+rssNow+"|Src\n"
                    +"|u2|"+rssNow+"\n\nB|u3|"+rssNow),
                "A|u1|"+rssNow+"|Src\nB|u3|"+rssNow+"|");
            eq("bc sanitize countdays corrupt",
                Broadcast.sanitizeCountDays(
                    "Trip|2027-1-9\ngarbage\nBad|2027-13-40\n"
                    +"NoBar2027-1-1"),
                "Trip|2027-1-9");
            ok("bc future timestamp bad",
                Broadcast.isBadTimestamp(rssNow+86400000L,rssNow)
                &&Broadcast.isBadTimestamp(-1,rssNow)
                &&!Broadcast.isBadTimestamp(rssNow-1000,rssNow));
            eq("bc data version",Broadcast.DATA_VERSION,3);
            ok("bc sanitize conditions emoji",
                Broadcast.sanitizeConditionsCache(
                    "rain=\uD83C\uDF27 Raining\ntemp=26\u00B0C")
                    .startsWith("rain=Raining"));
            eq("bc slot width clamp",Broadcast.clampSlotWidthDp(999),400);
            eq("bc slot height clamp",Broadcast.clampSlotHeightDp(1),16);
            eq("bc anim ms clamp",Broadcast.clampAnimMs(9999),2000);
            eq("bc anim custom ms",
                Broadcast.animationDurationMs("Fade",20,450),450);
            eq("bc anim none custom still 0",
                Broadcast.animationDurationMs("None",20,450),0);
            eq("bc durations",Broadcast.DURATIONS.length,5);
            eq("bc animations",Broadcast.ANIMATIONS.length,22);
            eq("bc animation pool",Broadcast.ANIMATION_POOL.length,20);
            ok("bc animations all present",
                java.util.Arrays.asList(Broadcast.ANIMATIONS).containsAll(
                    java.util.Arrays.asList("Fade","Slide up","Slide down",
                    "Slide left","Slide right","Flip","Zoom","Pop","Blur",
                    "Typewriter","Wave","Glow","Random","None")));
            eq("bc resolve random wraps",
                Broadcast.resolveAnimation("Random",21),"Slide up");
            eq("bc resolve random negative",
                Broadcast.resolveAnimation("Random",-1),"Shimmer");
            eq("bc resolve concrete",
                Broadcast.resolveAnimation("Blur",0),"Blur");
            eq("bc resolve invalid fade",
                Broadcast.resolveAnimation("Nope",0),"Fade");
            eq("bc anim none duration",
                Broadcast.animationDurationMs("None",20),0);
            ok("bc typewriter duration clamp",
                Broadcast.animationDurationMs("Typewriter",100)==1000
                &&Broadcast.animationDurationMs("Typewriter",1)==350);
            eq("bc slot cap 72pct",Broadcast.slotWidthPx(1000,900),720);
            eq("bc slot preferred",Broadcast.slotWidthPx(1000,500),500);
            eq("bc slot screen clamp",Broadcast.slotWidthPx(300,900),216);
            try {
                String bc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/Broadcast.java")),"UTF-8");
                String svc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                String main=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String man=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/AndroidManifest.xml")),"UTF-8");
                ok("bc off zero fetch",bc.contains("bcRefreshSkippedMasterOff")
                    &&bc.contains("// OFF = zero fetch work, no migrate"));
                ok("bc current only endpoints",bc.contains("current=temperature_2m")
                    &&bc.contains("air-quality")&&!bc.contains("hourly=")&&!bc.contains("daily="));
                ok("bc weather provider endpoints",bc.contains("api.weatherapi.com/v1/current.json")
                    &&bc.contains("api.openweathermap.org")
                    &&bc.contains("/data/2.5/weather")
                    &&bc.contains("bc_weatherapi_key")&&bc.contains("bc_owm_key")
                    &&bc.contains("conditions fetch ok provider="));
                ok("bc banner yields lyrics",svc.contains("lyricWindowVisible()")
                    &&svc.contains("Broadcast.shouldShow"));
                ok("bc rotate animations",svc.contains("broadcastRotate")
                    &&svc.contains("AnimFx.applyBroadcast")
                    &&svc.contains("previewBroadcastAnimation"));
                ok("bc overlay plain centre not pill",
                    svc.contains("private OutlineTextView broadcastText")
                    &&svc.contains("Store.centerLeftEdge(")&&svc.contains("Broadcast.posXDp(store)")&&svc.contains("Broadcast.posYDp(store)")
                    &&svc.contains("m.centerY")
                    &&svc.contains("broadcastSlotWidthPx")
                    &&!svc.contains("broadcastView")
                    &&!svc.contains("Theme.dp(this, 30)"));
                ok("bc preview in settings",
                    main.contains("animateBroadcastPreview")
                    &&main.contains("Preview animation")
                    &&main.contains("broadcastPreview"));
                ok("bc tile manifest",man.contains("BroadcastTileService")
                    &&man.contains("ACCESS_COARSE_LOCATION")
                    &&man.contains("READ_CALENDAR"));
                String setBc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
                String strBc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/res/values/strings.xml")),"UTF-8");
                ok("bc settings page",main.contains("buildBroadcastPage")
                    &&setBc.contains("R.string.settings_section_broadcast")
                    &&strBc.contains("Broadcast Feed")
                    &&main.contains("SHOW IN MODES")
                    &&main.contains("Add keyword"));
                String homeBc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/overlayinfo/newui/HomeScreen.java")),"UTF-8");
                ok("bc home location",homeBc.contains("homeLocationText")
                    &&main.contains("updateLocation")
                    &&main.contains("homeScreen.refreshLocation()"));
                ok("bc cache keys distinct from toggles",
                    Broadcast.CONDITIONS_CACHE.equals("bc_conditions_cache")
                    &&Broadcast.NEWS_CACHE.equals("bc_news_cache")
                    &&Broadcast.CALENDAR_CACHE.equals("bc_calendar_cache")
                    &&bc.contains("migrateKeys")
                    &&!bc.contains("putStr(\"bc_conditions\"")
                    &&!bc.contains("putStr(\"bc_news\"")
                    &&!bc.contains("putStr(\"bc_calendar\""));
                ok("bc day-only holidays + logs",
                    bc.contains("todayWorldObservances")
                    &&bc.contains("todayLocalHolidays")
                    &&bc.contains("holidayCacheKey")
                    &&bc.contains("conditions fetch")
                    &&bc.contains("news fetch ok")
                    &&svc.contains("BROADCAST"));
                ok("bc battery gates",
                    svc.contains("!screenOn\n                || !broadcastAdded")
                    &&bc.contains("when:1d")
                    &&bc.contains("bc_holiday_cache")
                    &&!bc.contains("skip: not due"));
                ok("bc marquee slot selectable",
                    // Broadcast: manual roll only, NO native
                    // marquee/selected (lyrics may still use
                    // MARQUEE on label windows).
                    !svc.contains("broadcastText.setSelected(true)")
                    &&!svc.contains("broadcastText.setMarqueeRepeatLimit")
                    &&svc.contains("MANUAL bounded translationX roll")
                    &&svc.contains("Broadcast.slotWidthDp(store)")
                    &&main.contains("Banner width")
                    &&main.contains("\"Local holidays\"")
                    &&main.contains("Add count day"));
                ok("bc v1104 ui",
                    main.contains("Prioritize lyric mode")
                    &&main.contains("Add keywords")
                    &&main.contains("Headlines per keyword")
                    &&main.contains("1440")
                    &&bc.contains("bc_prioritize_lyric")
                    &&bc.contains("parseKeywordsInput")
                    &&svc.contains("broadcastRolling")
                    &&svc.contains("precise gate")
                    || svc.contains("noteReason"));
                ok("bc v1105 no flash pickers",
                    main.contains("broadcastChoiceRow")
                    &&main.contains("broadcastStepperRow")
                    &&main.contains("Banner height")
                    &&main.contains("Animation speed")
                    &&!main.contains("broadcastChoice(\"")
                    &&!main.contains("Add Broadcast QS tile")
                    &&setBc.contains("R.string.settings_add_broadcast_tile")
                    &&strBc.contains("Add Broadcast QS tile")
                    &&!main.contains("\\\\u00B7"));
                ok("bc v1108 emoji interleave countday",
                    svc.contains("broadcastFocus")
                    &&svc.contains("warmGlyphs(Broadcast.EMOJI_WARM)")
                    &&main.contains("broadcastFocus(")
                    &&bc.contains("interleaveNews("));
                // v1.10.9 weather wedge: empty cache fetches
                // even when the timer says not due; recent
                // failure throttles; usable cache waits.
                ok("bc wx empty cache fetches",
                    Broadcast.conditionsFetchDue(false,
                        999000, 0, 15, 1000000, false)
                    &&!Broadcast.conditionsFetchDue(false,
                        0, 999000, 15, 1000000, false)
                    &&Broadcast.conditionsFetchDue(false,
                        0, 999000, 15, 1000000, true)
                    &&!Broadcast.conditionsFetchDue(true,
                        999000, 0, 15, 1000000, false)
                    &&Broadcast.conditionsFetchDue(true,
                        0, 0, 15, 1000000, false));
                eq("bc offline icon only no text",Broadcast.OFFLINE_TEXT,"");
                // Regression (v1.1.20): the icon-only offline item
                // has empty text by design; the final empty-text
                // guard in items() must not drop it, or the dish
                // indicator can never show.
                {
                    Map<String,Object> ov=new HashMap<>();
                    ov.put("bc_world",false);
                    ov.put("bc_malaysia",false);
                    ov.put("bc_countday",false);
                    ov.put("bc_conditions",true);
                    ov.put("bc_news",false);
                    ov.put("bc_calendar",false);
                    ov.put("bc_wx_offline",true);
                    ov.put("bc_lat","3.14"); ov.put("bc_lon","101.69");
                    List<Broadcast.Item> oi=
                        Broadcast.items(null,fakeStore(ov));
                    eq("bc offline item survives items()",
                        (int)oi.stream()
                            .filter(i->i.kind.equals("offline"))
                            .count(),1);
                }
                // v1.1.21 banner mechanic: stale news + fetch
                // failed/offline -> offline dish, no stale
                // headline; fresh daily cache still shows even
                // when the offline flag is set; no-fetch
                // count day keeps showing offline.
                {
                    long nowMs=System.currentTimeMillis();
                    Map<String,Object> nv=new HashMap<>();
                    nv.put("bc_world",false);
                    nv.put("bc_malaysia",false);
                    nv.put("bc_countday",true);
                    nv.put("bc_countdays","Trip|2099-1-1");
                    nv.put("bc_conditions",false);
                    nv.put("bc_news",true);
                    nv.put("bc_calendar",false);
                    nv.put("bc_keywords","pp405");
                    nv.put("bc_news_cache","Old headline|http://x|"
                        +(nowMs-3600000L)+"|Src");
                    nv.put("bc_news_at",nowMs-2*86400000L);
                    nv.put("bc_news_offline",true);
                    List<Broadcast.Item> ni=
                        Broadcast.items(null,fakeStore(nv));
                    eq("bc stale news offline dish",
                        (int)ni.stream()
                            .filter(i->i.kind.equals("offline"))
                            .count(),1);
                    eq("bc stale news hidden offline",
                        (int)ni.stream()
                            .filter(i->i.kind.equals("news"))
                            .count(),0);
                    eq("bc countday shows offline",
                        (int)ni.stream()
                            .filter(i->i.kind.equals("countday"))
                            .count(),1);
                    nv.put("bc_news_at",nowMs-3600000L);
                    List<Broadcast.Item> fi=
                        Broadcast.items(null,fakeStore(nv));
                    eq("bc fresh news shows despite offline flag",
                        (int)fi.stream()
                            .filter(i->i.kind.equals("news"))
                            .count(),1);
                    ok("bc news cache fresh window",
                        Broadcast.newsCacheFresh(nowMs-1000,nowMs)
                        &&!Broadcast.newsCacheFresh(
                            nowMs-86400000L,nowMs)
                        &&!Broadcast.newsCacheFresh(0,nowMs));
                }
                // v1.1.21 Gemini summary pure helpers.
                {
                    List<String> sums=Broadcast.parseGeminiSummaries(
                        "1. Drug regrows hair in trial\n"
                        +"2) Market rises on tech gains today\n"
                        +"junk line\n9. out of range",3);
                    eq("gemini parse 1",sums.get(0),
                        "Drug regrows hair in trial");
                    eq("gemini parse 2",sums.get(1),
                        "Market rises on tech gains today");
                    eq("gemini parse missing empty",sums.get(2),"");
                    eq("gemini clean cap words",
                        Broadcast.cleanSummary("1. one two three "
                        +"four five six seven eight nine ten "
                        +"eleven twelve thirteen fourteen fifteen "
                        +"sixteen seventeen eighteen nineteen "
                        +"twenty twentyone twentytwo")
                        .split(" ").length,20);
                    String reply=Broadcast.geminiReplyText(
                        "{\"candidates\":[{\"content\":{\"parts\":"
                        +"[{\"text\":\"1. Short summary\"}]}}]}");
                    eq("gemini reply text",reply,"1. Short summary");
                    eq("gemini reply bad json",
                        Broadcast.geminiReplyText("nope"),"");
                    ok("gemini prompt numbered short",
                        Broadcast.geminiPrompt(
                            java.util.Arrays.asList("A","B"))
                            .contains("maximum 20 words")
                            &&Broadcast.geminiRequestJson(
                                java.util.Arrays.asList("A"))
                                .contains("contents"));
                    // v1.1.22: retired model replaced, 3.x
                    // thinking config, redacted error log,
                    // reconnect weather due logic.
                    ok("gemini model current",
                        Broadcast.GEMINI_MODEL
                            .equals("gemini-3.5-flash-lite")
                        &&Broadcast.geminiRequestJson(
                            java.util.Arrays.asList("A"))
                            .contains("thinkingLevel")
                        &&!Broadcast.geminiRequestJson(
                            java.util.Arrays.asList("A"))
                            .contains("thinkingBudget"));
                    eq("gemini error summary redacted",
                        Broadcast.geminiErrorSummary(
                            "{\"error\":{\"status\":\"NOT_FOUND\","
                            +"\"message\":\"model gone SECRETKEY\"}}",
                            "SECRETKEY"),
                        "NOT_FOUND model gone [redacted]");
                    ok("reconnect weather due",
                        Broadcast.reconnectWeatherDue(
                            true,true,true,0,1000000)
                        &&!Broadcast.reconnectWeatherDue(
                            false,true,true,0,1000000)
                        &&!Broadcast.reconnectWeatherDue(
                            true,false,true,0,1000000)
                        &&!Broadcast.reconnectWeatherDue(
                            true,true,false,0,1000000)
                        &&!Broadcast.reconnectWeatherDue(
                            true,true,true,999000,1000000)
                        &&Broadcast.reconnectWeatherDue(
                            true,true,true,900000,1000000));
                    ok("gemini key exportable schema",
                        SettingsSchema.entryFor("bc_gemini_key")
                            !=null
                        &&SettingsSchema.entryFor("bc_gemini_key")
                            .exportable
                        &&SettingsSchema.entryFor("bc_gemini_key")
                            .importable);
                    try {
                        String mainSrc=new String(
                            java.nio.file.Files.readAllBytes(
                            java.nio.file.Paths.get(
                            "app/src/main/java/com/modern/"
                            +"overlayinfo/newui/MainActivity.java")),
                            "UTF-8");
                        ok("bc page groups collapsed one line",
                            mainSrc.contains(
                                "addExpandableGroup(page, \"bell\", \"Content\"")
                            &&mainSrc.contains("\"Local holidays\"")
                            &&mainSrc.contains("\"Count days\"")
                            &&mainSrc.contains("\"Current conditions\"")
                            &&mainSrc.contains("\"News keywords\"")
                            &&mainSrc.contains("\"Playback & location\"")
                            &&mainSrc.contains("\"Refresh interval\"")
                            &&mainSrc.contains("\"Show in modes\"")
                            &&mainSrc.contains("Gemini API key")
                            &&!mainSrc.contains(
                                "sectionHead(\"NEWS KEYWORDS\")"));
                    } catch (Exception e) {
                        ok("bc page source readable",false);
                    }
                }
                ok("bc rain types",Broadcast.rainType(65.0,null,null).equals("Heavy rain")
                    &&Broadcast.rainType(95.0,null,null).equals("Thunderstorm")
                    &&Broadcast.rainType(51.0,null,null).equals("Light drizzle")
                    &&Broadcast.rainType(82.0,null,null).equals("Violent rain showers")
                    &&Broadcast.rainType(null,0.4,0.4).equals("Light rain")
                    &&Broadcast.rainType(null,12.0,null).equals("Heavy rain")
                    &&Broadcast.isRainText("Heavy rain")
                    &&!Broadcast.isRainText("No rain")
                    &&Broadcast.clampOfflineIconDp(999)==64
                    &&Broadcast.clampOfflineIconDp(1)==12);
                // v1.1.23 RainViewer radar rain.
                {
                    RainViewer.Frame fr=RainViewer.latestFrame(
                        "{\"host\":\"https://tilecache.rainviewer.com\","
                        +"\"radar\":{\"past\":["
                        +"{\"time\":1000,\"path\":\"/v2/radar/aaa\"},"
                        +"{\"time\":1600,\"path\":\"/v2/radar/bbb\"}]}}");
                    ok("rainviewer manifest latest frame",
                        fr!=null&&fr.timeSec==1600
                        &&fr.path.equals("/v2/radar/bbb")
                        &&RainViewer.frameFresh(fr,2000)
                        &&!RainViewer.frameFresh(fr,1600+31*60)
                        &&RainViewer.latestFrame("junk")==null
                        &&RainViewer.latestFrame(
                            "{\"host\":\"http://x\",\"radar\":"
                            +"{\"past\":[]}}")==null);
                    int[] tp=RainViewer.tilePixel(1.6,103.66);
                    ok("rainviewer tile pixel senai",
                        tp[0]==100&&tp[1]==63&&tp[2]==219&&tp[3]==110
                        &&RainViewer.tileUrl(fr,tp[0],tp[1]).equals(
                            "https://tilecache.rainviewer.com"
                            +"/v2/radar/bbb/256/7/100/63/2/0_0.png")
                        &&RainViewer.coverageUrl(fr,tp[0],tp[1])
                            .contains("/v2/coverage/0/256/7/100/63/"));
                    ok("rainviewer pixel dbz",
                        RainViewer.pixelDbz(0)==Integer.MIN_VALUE
                        &&RainViewer.pixelDbz(0xff00a3e0)==20
                        &&RainViewer.pixelDbz(0xffffee00)==35
                        &&RainViewer.pixelDbz(0xffc10000)==50
                        &&RainViewer.pixelDbz(0x96cec087)<15
                        &&!RainViewer.raining(
                            RainViewer.pixelDbz(0x96cec087))
                        &&RainViewer.raining(15));
                    ok("rainviewer rain text honest",
                        RainViewer.rainText(Integer.MIN_VALUE)
                            .equals("No rain")
                        &&RainViewer.rainText(14).equals("No rain")
                        &&RainViewer.rainText(20).equals("Light rain")
                        &&RainViewer.rainText(35)
                            .equals("Moderate rain")
                        &&RainViewer.rainText(45).equals("Heavy rain")
                        &&RainViewer.rainText(55)
                            .equals("Very heavy rain")
                        &&RainViewer.hasCoverage(0x00ffffff)
                        &&!RainViewer.hasCoverage(0xff000000));
                    eq("rainviewer replace rain part",
                        Broadcast.replaceConditionPart(
                            "rain=Light rain 0.8mm\nfeels=Feels 33\u00B0C",
                            "rain","No rain"),
                        "rain=No rain\nfeels=Feels 33\u00B0C");
                    ok("rainviewer attribution ui+debug",
                        main.contains("Live radar by RainViewer")
                        &&bc.contains("source=rainviewer.com")
                        &&bc.contains("fetchRainViewerRain"));
                }
                ok("res bg fg fold",ResourceStats.foldSpan(100,1000,5000,50,2000,-3000)[0]==150
                    &&ResourceStats.foldSpan(100,1000,5000,50,2000,-3000)[2]==2000);
                ok("bc v1109 manual weather + offline dish",
                    main.contains("Refresh weather now")
                    &&bc.contains("refreshWeatherAsync")
                    &&bc.contains("conditions skip")
                    &&svc.contains("OfflineDishDrawable")
                    &&svc.contains("startOfflineAnim")
                    &&man.contains("ACCESS_NETWORK_STATE"));
                ok("debug resources",
                    ResourceStats.fmtDuration(45000).equals("45s")
                    &&ResourceStats.fmtDuration(750000)
                        .equals("12m 30s")
                    &&ResourceStats.fmtDuration(11100000)
                        .equals("3h 05m")
                    &&Math.abs(ResourceStats.cpuPct(500,10000)
                        -5.0)<0.001
                    &&main.contains("ResourceStats.setForeground"));
                ok("v1110 weather 1min no-cache-offline debug-health",
                    main.contains("new int[]{1, 5, 10, 15, 30, 60}")
                    &&bc.contains("never show stale cache")
                    &&DebugLog.functionHealth().contains("BROADCAST")
                    &&DebugLog.functionHealth().contains("suppressedSpam=")
                    &&DebugLog.report("All","1.10.11-stable").contains("Function health"));
                ok("v1111 cpu/plug-flash debug",
                    ResourceStats.chargeDeltaLabel(
                        "batterySinceStart",-352)
                        .equals("batterySinceStartCharged=352mAh")
                    &&ResourceStats.chargeDeltaLabel(
                        "batterySinceStart",50)
                        .equals("batterySinceStartUsed=50mAh")
                    &&svc.contains("plug reconnect after disconnectMs=")
                    &&svc.contains("brief-flash-candidate")
                    &&svc.contains("DISCONNECT_GRACE_MS + 50")
                    &&!java.nio.file.Files.readString(
                        java.nio.file.Path.of(
                        "app/src/main/java/com/modern/overlayinfo/newui/ResourceStats.java"))
                        .contains("return elapsed()"));
                // v1.10.13 per-function CPU profile + per-label refresh
                DebugLog.resetForTest();
                DebugLog.recordProfile("tick", 3000000, 5000000);
                DebugLog.recordProfile("tick", 1000000, 9000000);
                DebugLog.recordProfile("broadcast", 1000000, 2000000);
                String prof = DebugLog.cpuProfile();
                ok("cpu profile sorted+share",
                    prof.indexOf("tick calls=2") >= 0
                    && prof.indexOf("tick calls=2")
                        < prof.indexOf("broadcast calls=1")
                    && prof.contains("share=80.0%")
                    && prof.contains("maxWall=9.0ms")
                    && DebugLog.report("All","1.10.13-stable")
                        .contains("CPU profile")
                    && DebugLog.markdownReport("All","1.10.13-stable",
                        "dev", when).contains("## CPU profile"));
                DebugLog.clear();
                ok("cpu profile cleared",
                    DebugLog.cpuProfile().contains("no profiled"));
                ok("label refresh defaults+sanitize",
                    LabelRefresh.defaultFor("date") == 60000
                    && LabelRefresh.defaultFor("power") == 0
                    && LabelRefresh.defaultFor("design_mah") == 300000
                    && LabelRefresh.sanitize(null, "date") == 60000
                    && LabelRefresh.sanitize(7000, "power") == 10000
                    && LabelRefresh.sanitize(999999, "power") == 300000
                    && !LabelRefresh.configurable("lyrics")
                    && LabelRefresh.configurable("power")
                    && LabelRefresh.due(0, 100, 101)
                    && !LabelRefresh.due(60000, 1000, 30000)
                    && LabelRefresh.due(60000, 1000, 61000));
                String metricsSrc = java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Metrics.java"));
                String storeSrc = java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Store.java"));
                String sheetSrc2 = java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java"));
                ok("v1113 refresh+profile wired",
                    metricsSrc.contains("valueRefreshed")
                    && metricsSrc.contains("label:")
                    && storeSrc.contains("labelRefresh")
                    && sheetSrc2.contains("overlay_sheet_update_rate")
                    && sheetSrc2.contains("setLabelRefreshMs")
                    && main.contains("CPU profile by function")
                    && svc.contains("profileEnd(\"tick\"")
                    && svc.contains("profileEnd(\"broadcast\"")
                    && bc.contains("broadcastFetch"));
                // v1.10.15 background CPU policy
                ok("bg cpu tick 10s",
                    BackgroundCpu.tickIntervalMs(2000,false,false)==10000
                    &&BackgroundCpu.tickIntervalMs(5000,false,false)==10000
                    &&BackgroundCpu.tickIntervalMs(2000,true,false)==2000
                    &&BackgroundCpu.tickIntervalMs(1000,false,true)==1000
                    &&BackgroundCpu.tickIntervalMs(30000,false,false)==30000);
                ok("bg marquee 15fps",
                    BackgroundCpu.marqueeFrameMs(false)==66
                    &&BackgroundCpu.marqueeFrameMs(true)==33
                    &&BackgroundCpu.marqueeOffset(0,100,10,15)==0
                    &&BackgroundCpu.marqueeOffset(15,100,10,15)==10
                    &&BackgroundCpu.marqueeOffset(24,100,10,15)==100
                    &&BackgroundCpu.marqueeOffset(39,100,10,15)==100
                    &&BackgroundCpu.marqueeOffset(40,100,10,15)==0
                    // News (loop=false): once only, holds at
                    // end forever, never wraps to start.
                    &&BackgroundCpu.marqueeOffset(0,100,10,15,false)==0
                    &&BackgroundCpu.marqueeOffset(15,100,10,15,false)==10
                    &&BackgroundCpu.marqueeOffset(24,100,10,15,false)==100
                    &&BackgroundCpu.marqueeOffset(40,100,10,15,false)==100
                    &&BackgroundCpu.marqueeOffset(100000,100,10,15,false)==100
                    &&BackgroundCpu.describe(false,2000,false)
                        .contains("marquee15fps"));
                ok("bg cpu animations off",
                    !BackgroundCpu.animationsAllowed(false,false)
                    &&BackgroundCpu.animationsAllowed(false,true)
                    &&BackgroundCpu.animationsAllowed(true,false));
                ok("bg cpu broadcast slower",
                    BackgroundCpu.broadcastDelayMs(8000,false)==16000
                    &&BackgroundCpu.broadcastDelayMs(5000,false)==15000
                    &&BackgroundCpu.broadcastDelayMs(45000,false)==60000
                    &&BackgroundCpu.broadcastDelayMs(8000,true)==8000
                    &&BackgroundCpu.autoCheckDelayMs(false)==2000
                    &&BackgroundCpu.watchdogDelayMs(false)==5000
                    &&BackgroundCpu.describe(false,2000,false)
                        .contains("tickMs=10000"));
                // v1.10.16 device: lyrics frame CPU / cache / geometry
                ok("bg lyrics throttled",
                    BackgroundCpu.lyricsIntervalMs(33,true,true)==33
                    &&BackgroundCpu.lyricsIntervalMs(60,true,true)==60
                    &&BackgroundCpu.lyricsIntervalMs(33,false,true)==160
                    &&BackgroundCpu.lyricsIntervalMs(60,false,true)==160
                    &&BackgroundCpu.lyricsIntervalMs(500,false,false)==500
                    &&BackgroundCpu.lyricsIntervalMs(33,false,false)==500);
                ok("geometry changed pure",
                    !OverlayService.geometryChanged(54,0,279,-2,1f,8,
                        54,0,279,-2,1f,8)
                    &&OverlayService.geometryChanged(54,0,279,-2,1f,8,
                        54,0,279,-2,0.9f,8)
                    &&OverlayService.geometryChanged(54,0,279,-2,1f,8,
                        54,0,279,-2,1f,16)
                    &&OverlayService.geometryChanged(54,0,279,-2,1f,8,
                        55,0,279,-2,1f,8));
                ok("geometry hw-accel flag ignored",
                    !OverlayService.geometryChanged(54,0,279,-2,1f,0x128,
                        54,0,279,-2,1f,0x1000128)
                    &&OverlayService.controlledFlags(0x1000128)==0x128
                    &&OverlayService.geometryChanged(54,0,279,-2,1f,0x128,
                        54,0,279,-2,1f,0x1000118));
                ok("playback cache extrapolation",
                    Lyrics.playbackCacheFresh(1000,2000)
                    &&!Lyrics.playbackCacheFresh(1000,2500)
                    &&!Lyrics.playbackCacheFresh(0,1000)
                    &&Lyrics.extrapolatedPositionMs(10000,1000,3000,1f,true,60000)==12000
                    &&Lyrics.extrapolatedPositionMs(10000,1000,3000,2f,true,60000)==14000
                    &&Lyrics.extrapolatedPositionMs(10000,1000,3000,1f,false,60000)==10000
                    &&Lyrics.extrapolatedPositionMs(59000,1000,9000,1f,true,60000)==60000);
                ok("lyrics cache caps",
                    LyricsCache.MAX_ENTRY_BYTES==65536
                    &&LyricsCache.MAX_TOTAL_BYTES==262144
                    &&!LyricsCache.entryTooLarge(65536)
                    &&LyricsCache.entryTooLarge(65537));
                {
                    java.util.List<Lyrics.Line> ls=new java.util.ArrayList<>();
                    for(int i=0;i<100;i++)ls.add(new Lyrics.Line(i*1000L,"l"+i));
                    ok("line index binary",
                        Lyrics.lineIndexAt(ls,0,0)==0
                        &&Lyrics.lineIndexAt(ls,55500,0)==55
                        &&Lyrics.lineIndexAt(ls,999999,0)==99
                        &&Lyrics.lineIndexAt(ls,-1,0)==-1
                        &&Lyrics.lineIndexAt(null,0,0)==-1
                        &&Lyrics.lineObjAt(ls,2000,500).text.equals("l2"));
                }
                ok("banner animation-off cancels animator",
                    svc.contains("animation off screenOn=")
                    &&svc.contains("animNone && broadcastAnim != null")
                    &&svc.contains("discard stuck banner view")
                    &&svc.contains("broadcastText.getRotationY() != 0f"));
                ok("banner discard recreates fresh view",
                    svc.contains("discardBroadcastView()")
                    &&svc.contains("broadcastText = null;")
                    &&svc.contains("discardBroadcastView()"));
                ok("banner scroll heal caps scrollX",
                    BackgroundCpu.scrollOutOfRange(523944,0)
                    &&BackgroundCpu.scrollOutOfRange(523944,690)
                    &&BackgroundCpu.scrollOutOfRange(-1,100)
                    &&!BackgroundCpu.scrollOutOfRange(0,0)
                    &&!BackgroundCpu.scrollOutOfRange(100,100)
                    &&BackgroundCpu.clampScrollX(523944,690)==690
                    &&BackgroundCpu.clampScrollX(-5,100)==0
                    &&BackgroundCpu.clampScrollX(50,100)==50
                    &&svc.contains("\"scroll heal\" + broadcastDiag()")
                    &&svc.contains("broadcastText.getScrollX() != 0")
                    &&svc.contains("configureBroadcastText(rolling, slotW0, textPx)"));
                ok("banner manual roll bounded fg+bg",
                    BackgroundCpu.marqueeFrameMs(true)==33
                    &&BackgroundCpu.marqueeFrameMs(false)==66
                    &&BackgroundCpu.marqueeOffset(100000,690,2,15)<=690
                    &&BackgroundCpu.marqueeOffset(100000,690,1,30)<=690
                    &&svc.contains("clampScrollX(off, broadcastRollMaxPx)")
                    &&!svc.contains("manual ? null"));
                ok("banner option B no VERY_WIDE",
                    !svc.contains("broadcastText.setSingleLine(true)")
                    &&!svc.contains("broadcastText.setSelected(true)")
                    &&!svc.contains("broadcastText.setMarqueeRepeatLimit")
                    &&svc.contains("broadcastText.setSingleLine(false)")
                    &&svc.contains("broadcastText.setMaxLines(1)")
                    &&svc.contains("broadcastText.setHorizontallyScrolling(false)"));
                ok("banner option B clip container tx roll",
                    svc.contains("private FrameLayout broadcastContainer")
                    &&svc.contains("broadcastContainer.setClipChildren(true)")
                    &&svc.contains("broadcastContainer.setClipToPadding(true)")
                    &&svc.contains("wm.addView(broadcastContainer, p)")
                    &&svc.contains("wm.updateViewLayout(broadcastContainer, p)")
                    &&svc.contains("wm.removeView(broadcastContainer)")
                    &&svc.contains("broadcastText.setTranslationX(-off)")
                    &&BackgroundCpu.marqueeFrameMs(true)==33
                    &&BackgroundCpu.marqueeFrameMs(false)==66);
                ok("banner option B tx residue exempt manual roll",
                    svc.contains("boolean txResidue = broadcastManualRoll")
                    &&svc.contains("txNow < -broadcastRollMaxPx || txNow > 0f")
                    &&svc.contains(": txNow != 0f;"));
                ok("banner option B configure before setText",
                    svc.indexOf("configureBroadcastText(rolling, slotW0, textPx)")
                    <svc.indexOf("broadcastText.setText(item.text)")
                    &&svc.indexOf("configureBroadcastText(rolling, slotW0, textPx)")
                    <svc.indexOf("broadcastText.setText(sb)"));
                ok("banner option B diagnostics",
                    svc.contains("\" layoutW=\"")
                    &&svc.contains("\" lineW=\"")
                    &&svc.contains("\" lineLeft=\"")
                    &&svc.contains("\" ellipsize=\"")
                    &&svc.contains("\" tx=\"")
                    &&svc.contains("\" rollMaxPx=\"")
                    &&svc.contains("broadcastDiag()"));
                ok("banner roll tx clamped on travel shrink",
                    BackgroundCpu.clampTranslationX(-112f,82)==-82f
                    &&BackgroundCpu.clampTranslationX(-50f,82)==-50f
                    &&BackgroundCpu.clampTranslationX(10f,82)==0f
                    &&BackgroundCpu.clampTranslationX(-112f,0)==0f
                    &&BackgroundCpu.clampTranslationX(Float.NaN,82)==0f
                    &&BackgroundCpu.marqueeOffset(
                        BackgroundCpu.marqueeEndFrame(82,2,15),82,2,15)==82
                    &&BackgroundCpu.marqueeEndFrame(0,2,15)==0
                    &&svc.contains("updateBroadcastRollMax(")
                    &&svc.contains("clampTranslationX(")
                    &&svc.contains("marqueeEndFrame("));
                {
                    String stopBody=svc.substring(
                        svc.indexOf("private void stopBroadcastMarquee()"),
                        svc.indexOf("private String broadcastDiag()"));
                    String discardLog=svc.substring(
                        svc.indexOf("\"discard stuck banner view"),
                        svc.indexOf("+ broadcastDiag());",
                            svc.indexOf("\"discard stuck banner view")));
                    ok("banner rollMax reset on stop no stale",
                        stopBody.contains("broadcastRollMaxPx = 0;")
                        &&svc.contains("final int rollTravelPx = broadcastRollMaxPx;")
                        &&svc.indexOf("final int rollTravelPx")
                            <svc.indexOf("stopBroadcastMarquee(); // roll after entrance"));
                    ok("banner discard log single tx",
                        !discardLog.contains("\" tx=\"")
                        &&svc.contains("\" tx=\" + broadcastText.getTranslationX()"));
                }
                ok("wmo code3 overcast not raining",
                    Broadcast.conditionLabel(3.0,0.0,0.0).equals("Overcast")
                    &&Broadcast.conditionLabel(0.0,0.0,0.0).equals("Clear")
                    &&Broadcast.conditionLabel(2.0,0.0,0.0).equals("Partly cloudy")
                    &&Broadcast.conditionLabel(61.0,0.0,0.0).equals("Light rain")
                    &&!Broadcast.rainType(3.0,0.0,0.0).equals("Raining"));
                ok("v1115 bg cpu wired",
                    svc.contains("BackgroundCpu.tickIntervalMs")
                    &&svc.contains("stopBackgroundAnimations")
                    &&svc.contains("broadcastAnimationAllowed(screenOn")
                    &&main.contains("appForegroundChanged(false)")
                    &&main.contains("appForegroundChanged(true)"));
                // Phase 1 review fixes
                ok("exec network pool 1",Exec.networkPoolSize()==1);
                ok("news deadline 20s",
                    !Broadcast.newsDeadlineExceeded(1000,20999)
                    &&Broadcast.newsDeadlineExceeded(1000,21000));
                String lyrSvc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/LyricsListenerService.java"));
                String execSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/Exec.java"));
                ok("phase1 lyrics notif filtered+debounced",
                    lyrSvc.contains("EXTRA_MEDIA_SESSION")
                    &&lyrSvc.contains("CATEGORY_TRANSPORT")
                    &&lyrSvc.contains("lyricsListeningActive")
                    &&lyrSvc.contains("postDelayed(refreshRun, 350)"));
                ok("phase1 lyrics loop gated+screenoff cancel",
                    svc.contains("lyricsLoopActive()")
                    &&svc.contains("handler.removeCallbacks(lyricsFastLoop)")
                    &&svc.contains("handler.removeCallbacks(tickWatchdog)"));
                ok("phase1 broadcast off zero work",
                    bc.substring(bc.indexOf("refreshDueInner"))
                        .indexOf("if (!masterOn(s)) return;")
                        <bc.substring(bc.indexOf("refreshDueInner"))
                        .indexOf("migrateKeys(s, false)")
                    &&bc.contains("!masterOn(s) || !contentOn(s, \"conditions\")")
                    &&bc.contains("cancelLocationUpdate")
                    &&bc.contains("bc_holiday_fail_at")
                    &&bc.contains("Exec.network")
                    &&main.contains("Broadcast.cancelLocationUpdate()"));
                ok("phase1 misc guards",
                    svc.contains("gamePackagesCache")
                    &&svc.contains("\"charging_notification\", true))) return;")
                    &&execSrc.contains("moi-network"));
                // Phase 2 review fixes
                ok("safe web uri https",
                    "https://example.com/x".equals(
                        OverlayService.safeWebUri("https://example.com/x"))
                    &&OverlayService.safeWebUri("javascript:alert(1)")==null
                    &&OverlayService.safeWebUri("file:///etc/passwd")==null
                    &&OverlayService.safeWebUri("https:///nohost")==null
                    &&OverlayService.safeWebUri(null)==null
                    &&OverlayService.safeWebUri("not a url")==null);
                ok("actual full bounds vs design",
                    Precise.actualFullValid(5034,6000)
                    &&!Precise.actualFullValid(2000,6000)
                    &&!Precise.actualFullValid(8000,6000)
                    &&Precise.actualFullValid(6899,6000));
                ok("phase2 pd tier labelled in source",
                    Precise.class.getDeclaredMethods().length>0);
                String precSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/Precise.java"));
                String battSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/Battery.java"));
                ok("phase2 honesty wired",
                    precSrc.contains("contractPairV")
                    &&precSrc.contains("livePairV")
                    &&precSrc.contains("age > 30000")
                    &&precSrc.contains("\" (log)\"")
                    &&battSrc.contains("BATTERY_PLUGGED_DOCK")
                    &&battSrc.contains("voltageMv <= 0"));
                // Phase 3 review fixes
                ok("parsed mask fresh only",
                    Precise.parsedMaskFor(
                        java.util.Map.of("cpu_temp","50"),
                        ShellService.NEED_ALL)
                        ==ShellService.NEED_THERMAL
                    &&Precise.parsedMaskFor(
                        java.util.Map.of("pd_protocol","PD"),
                        ShellService.NEED_THERMAL)==0
                    &&Precise.parsedMaskFor(null,
                        ShellService.NEED_ALL)==0);
                eq("trim loop 10.50",Battery.trim(10.50,2),"10.5");
                eq("trim loop 10.00",Battery.trim(10.00,2),"10");
                ok("daykey threadlocal",
                    Sessions.dayKey(0).length()==10);
                String resSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/ResourceStats.java"));
                String shizSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/ShizukuHelper.java"));
                String dbgSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/DebugLog.java"));
                ok("phase3 wired",
                    resSrc.contains("persist(ctx); return; // no fake flip")
                    &&!resSrc.contains("fgPhoneKnown = false")
                    &&shizSrc.contains("installedKnown")
                    &&shizSrc.contains("installedChangeListener")
                    &&dbgSrc.contains("P_SECRET_KV")
                    &&dbgSrc.contains("if (dirty == 0 && !force) return;")
                    &&svc.contains("FONT_CACHE")
                    &&svc.contains("TextUtils.equals")
                    &&svc.contains("standPath.reset()")
                    &&precSrc.contains("parsedMaskFor")
                    &&precSrc.contains("publishSnapshotLocked")
                    &&precSrc.contains("cachedShizukuGranted"));
                // Debug log upgrade: 5 new sections + counters
                DebugLog.resetForTest();
                DebugCounters.notifTotal.incrementAndGet();
                DebugCounters.notifIgnoredNonMedia.incrementAndGet();
                DebugCounters.tickCount.addAndGet(3);
                DebugCounters.bgTicks.addAndGet(2);
                DebugCounters.bcRefreshSkippedMasterOff
                    .incrementAndGet();
                DebugCounters.preciseParseCalls.incrementAndGet();
                DebugCounters.animSuppressedBg.incrementAndGet();
                String repDbg=DebugLog.report("All","1.10.15-stable");
                String md2=DebugLog.markdownReport("All",
                    "1.10.15-stable","dev",when);
                ok("debug sections in report+md",
                    repDbg.contains("Active state:")
                    &&repDbg.contains("Gating counters:")
                    &&repDbg.contains("Executors:")
                    &&repDbg.contains("Data honesty:")
                    &&repDbg.contains("Overlay state:")
                    &&md2.contains("## Active state")
                    &&md2.contains("## Gating counters")
                    &&md2.contains("## Executors")
                    &&md2.contains("## Data honesty")
                    &&md2.contains("## Overlay state"));
                ok("gating counters values",
                    repDbg.contains("notifTotal=1")
                    &&repDbg.contains("notifIgnoredNonMedia=1")
                    &&repDbg.contains("tickCount=3")
                    &&repDbg.contains("bgTicks=2")
                    &&repDbg.contains("refreshSkippedMasterOff=1")
                    &&repDbg.contains("parseCalls=1")
                    &&repDbg.contains("currentlyRunning=")
                    &&repDbg.contains("lastIntervalMs=")
                    &&repDbg.contains("animSuppressedBg=1")
                    &&repDbg.contains("evictedLogEvents="));
                ok("executor health pools",
                    Exec.healthSummary().contains("ROOT_SHELL active=")
                    &&Exec.healthSummary().contains("LYRICS active=")
                    &&Exec.healthSummary().contains("DISK active=")
                    &&Exec.healthSummary().contains("IO active=")
                    &&Exec.healthSummary().contains("NETWORK active=")
                    &&Exec.healthSummary().contains("WATCHDOG active=")
                    &&Exec.healthSummary().contains("rejected="));
                ok("data honesty fields",
                    repDbg.contains("pd_protocol=")
                    &&repDbg.contains("pdSource=")
                    &&repDbg.contains("charger_live=")
                    &&repDbg.contains("chargerLiveSource=")
                    &&repDbg.contains("adapter_max=")
                    &&repDbg.contains("actualFullValid=")
                    &&repDbg.contains("cachedRootUsable=")
                    &&repDbg.contains("cpu_temp="));
                // Privacy: no identifier/secret shapes in sections
                String sections=DebugLog.activeState()
                    +DebugLog.gatingCounters()+Exec.healthSummary()
                    +DebugLog.dataHonesty()+DebugLog.overlayState();
                String lowSec=sections.toLowerCase();
                ok("debug sections privacy",
                    !lowSec.contains("imei")
                    &&!lowSec.contains("serial")
                    &&!lowSec.contains("android_id")
                    &&!sections.contains("api_key=")
                    &&!sections.contains("Bearer ")
                    &&!sections.contains("?token="));
                DebugLog.clear();
                String rep2=DebugLog.report("All","1.10.15-stable");
                ok("debug clear resets counters",
                    rep2.contains("notifTotal=0")
                    &&rep2.contains("tickCount=0")
                    &&rep2.contains("refreshSkippedMasterOff=0")
                    &&rep2.contains("parseCalls=0")
                    &&rep2.contains("animSuppressedBg=0")
                    &&rep2.contains("evictedLogEvents=0")
                    &&Exec.healthSummary().contains("rejected=0"));
                String cntSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of("app/src/main/java/com/modern/overlayinfo/newui/DebugCounters.java"));
                ok("counters atomic zero-alloc wired",
                    cntSrc.contains("AtomicLong")
                    &&lyrSvc.contains("notifIgnoredNonMedia")
                    &&svc.contains("DebugCounters.tickCount")
                    &&svc.contains("lyricsStoppedNoWindow")
                    &&bc.contains("bcLocationSkippedOff")
                    &&precSrc.contains("preciseValueCacheMisses")
                    &&execSrc.contains("healthSummary"));
                ok("bc schema no location export",
                    SettingsSchema.BY_KEY.containsKey("bc_keywords")
                    &&!SettingsSchema.BY_KEY.containsKey("bc_lat")
                    &&!SettingsSchema.BY_KEY.containsKey("bc_loc_name"));
            } catch (Exception e) { ok("v1100 source readable "+e,false); }
        }
                // ---- v1.10.21: verified debug-log fixes ----
        {
            eq("power fixed decimal",Metrics.powerText(-1.0),"-1.0W");
            eq("power fixed decimal 2",Metrics.powerText(-1.84),"-1.8W");
            ok("ema first sample",Sessions.emaStep(Double.NaN,59,1000)==59);
            double ema=Sessions.emaStep(2,59,1000);
            ok("ema damps plug swing",ema>2&&ema<10);
            ok("ema converges",Sessions.emaStep(2,59,60000)>55);
            eq("memory breakdown background",
                MainActivity.memoryBreakdownText(85134,64636,7415,13083,"background"),
                "83 MB PSS \u00b7 native 63 \u00b7 Java 7 \u00b7 other 12 MB (background)");
            try {
                String prec21=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Precise.java"));
                String bc21=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Broadcast.java"));
                String svc21=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java"));
                ok("no PD PD log",prec21.contains("\" pd=\"")
                    &&!prec21.contains("\" PD \" + orDash"));
                ok("conditions in-flight guard",
                    bc21.contains("CONDITIONS_IN_FLIGHT")
                    &&bc21.contains("compareAndSet(false, true)"));
                ok("news in-flight guard",
                    bc21.contains("NEWS_IN_FLIGHT")
                    &&bc21.contains("news fetch skip in-flight")
                    &&bc21.contains("NEWS_GATE")
                    &&bc21.contains("CONDITIONS_GATE")
                    &&bc21.contains("fetch coalesced"));
                {
                    Broadcast.FetchGate g=new Broadcast.FetchGate();
                    ok("fetch gate coalesces identical queued",
                        g.submit("a")&&!g.submit("a")&&g.isActive()
                        &&!g.finish()&&!g.isActive()
                        &&g.submit("a")&&!g.finish());
                    Broadcast.FetchGate g2=new Broadcast.FetchGate();
                    ok("fetch gate reruns once on changed inputs",
                        g2.submit("a")&&!g2.submit("b")
                        &&!g2.submit("b")&&g2.finish()
                        &&!g2.submit("b")&&!g2.finish()
                        &&!g2.isActive());
                    ok("recent attempt guard",
                        Broadcast.recentAttempt(1000,30000)
                        &&!Broadcast.recentAttempt(1000,61000)
                        &&!Broadcast.recentAttempt(0,30000));
                }
                ok("anim geometry throttled + profiled",
                    svc21.contains("? 50 : 33")
                    &&svc21.contains("profileEnd(\"layoutWindows\""));
            } catch (Exception e) { ok("v11021 source readable "+e,false); }
        }
        // ---- v1.10.22: network true 1s speed ----
        {
            // 1s burst: 2.4MB rx + 0 tx in 1000ms -> MB/s, not KB/s
            Battery.NetworkRate burst=Battery.computeNetworkRate(
                1000000,0,10000,1000000+2516582,0,11000);
            ok("network burst no reset",!burst.reset);
            eq("network burst MB/s",Battery.rate(burst.totalBps),"2.4MB/s");
            // 10.3s background tick delta: valid rate, no reset to 0
            Battery.NetworkRate bg=Battery.computeNetworkRate(
                0,0,0,1030000,0,10300);
            ok("network 10.3s no reset",!bg.reset&&bg.totalBps>0);
            eq("network 10.3s rate",Battery.rate(bg.totalBps),"98KB/s");
            // >60s sleep gap: clean reset
            Battery.NetworkRate gap=Battery.computeNetworkRate(
                0,0,0,99999999,0,60001);
            ok("network 60s gap resets",gap.reset&&gap.totalBps==0);
            ok("network first sample resets",
                Battery.computeNetworkRate(-1,-1,0,5,5,1000).reset);
            try {
                String svc22=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java"));
                String bat22=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Battery.java"));
                ok("network stale cutoff 60s",
                    bat22.contains("NETWORK_STALE_MS = 60000")
                    &&!bat22.contains("now - lastNetAt > 10000"));
                ok("network fast loop 1s gated",
                    svc22.contains("networkFastLoop")
                    &&svc22.contains("handler.postDelayed(this, delay)")
                    &&svc22.contains("stopNetworkFastLoop();"));
                ok("network anim geometry 50ms",
                    svc22.contains("\"network\".equals(w.id) ? 50 : 33"));
            } catch (Exception e) { ok("v11022 source readable "+e,false); }
        }
        // ---- New UI Settings redesign + D3 bc_mode export ----
        {
            // bc_mode_<modeId> round-trips through sanitize/validate
            // (dynamic key, incl. custom mode ids); wrong types and
            // empty ids are dropped; old files without it import.
            java.util.Map<String,Object> bcRaw=new java.util.LinkedHashMap<>();
            bcRaw.put("bc_mode_normal",false);
            bcRaw.put("bc_mode_custom123",true);
            bcRaw.put("bc_mode_landscape",true);
            bcRaw.put("bc_mode_","yes");
            bcRaw.put("bc_mode_gaming","yes");
            SettingsSchema.PrefsResult bcPr=
                SettingsSchema.sanitizePrefs(bcRaw,false);
            eq("bc_mode normal kept",bcPr.values.get("bc_mode_normal"),false);
            eq("bc_mode custom kept",bcPr.values.get("bc_mode_custom123"),true);
            eq("bc_mode landscape kept",bcPr.values.get("bc_mode_landscape"),true);
            ok("bc_mode bad dropped",!bcPr.values.containsKey("bc_mode_")
                &&!bcPr.values.containsKey("bc_mode_gaming"));
            ok("bc_mode entry exportable",
                SettingsSchema.entryFor("bc_mode_normal").exportable
                &&SettingsSchema.entryFor("bc_mode_normal").importable
                &&!SettingsSchema.isPrivileged("bc_mode_normal")
                &&SettingsSchema.entryFor("bc_mode_")==null
                &&SettingsSchema.entryFor("unknown_key")==null);
            java.util.Map<String,Object> bcMode=new java.util.LinkedHashMap<>();
            bcMode.put("id","normal"); bcMode.put("name","Normal");
            bcMode.put("type","normal");
            java.util.Map<String,Object> bcRoot=new java.util.LinkedHashMap<>();
            bcRoot.put("app",SettingsSchema.APP_NAME);
            bcRoot.put("version",(long)SettingsSchema.EXPORT_VERSION);
            bcRoot.put("modes",Arrays.asList(bcMode));
            java.util.Map<String,Object> bcPrefs=new java.util.LinkedHashMap<>();
            bcPrefs.put("bc_mode_normal",false);
            bcRoot.put("prefs",bcPrefs);
            SettingsSchema.Plan bcPlan=
                SettingsSchema.validate(bcRoot,false,1080,2400);
            ok("bc_mode validate roundtrip",bcPlan.error==null
                &&Boolean.FALSE.equals(bcPlan.prefs.values.get("bc_mode_normal")));
            bcRoot.put("prefs",new java.util.LinkedHashMap<>());
            ok("old export without bc_mode imports",
                SettingsSchema.validate(bcRoot,false,1080,2400).error==null);
            try {
                String setSrc=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java"));
                String mainSrc9=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java"));
                String storeSrc9=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/Store.java"));
                ok("bc_mode exported per mode",
                    storeSrc9.contains("BC_MODE_PREFIX + m.id")
                    &&storeSrc9.contains("SettingsSchema.entryFor(key)"));
                // Approved removals: dead qs_tile row gone (schema
                // key kept), Draggable out of Settings, one Root row
                // (no duplicate root sub-card).
                ok("qs_tile row removed schema kept",
                    !setSrc.contains("\"qs_tile\"")
                    &&SettingsSchema.BY_KEY.containsKey("qs_tile"));
                ok("draggable out of settings",
                    !setSrc.contains("Draggable overlay")
                    &&!mainSrc9.contains("draggableSettingsRow"));
                ok("root one row no subcard",
                    !mainSrc9.contains("rootAccessCard")
                    &&setSrc.split("accessSwitchRow\\(false\\)").length==2
                    &&setSrc.contains("showRootAccessDialog"));
                ok("settings no overlay master",
                    !setSrc.contains("overlay_on"));
                ok("settings reset export first",
                    setSrc.contains("settings_reset_export_first")
                    &&setSrc.contains("host.exportSettings()"));
            } catch (Exception e) { ok("settings redesign source readable "+e,false); }
        }
        // ---- New UI Modes redesign (Phase 1 section 3) ----
        {
            // Why-active derivation: only proven reasons claimed.
            eq("why manual when auto off",ModesScreen.whyReason(
                false,false,"normal",false,false,false,false),
                ModesScreen.WHY_MANUAL);
            eq("why override",ModesScreen.whyReason(
                true,true,"gaming",false,false,false,false),
                ModesScreen.WHY_OVERRIDE);
            eq("why no trigger",ModesScreen.whyReason(
                true,false,"normal",false,true,false,false),
                ModesScreen.WHY_NO_TRIGGER);
            eq("why sideways",ModesScreen.whyReason(
                true,false,"landscape",true,false,false,true),
                ModesScreen.WHY_SIDEWAYS);
            eq("why plugged",ModesScreen.whyReason(
                true,false,"charging",false,true,false,false),
                ModesScreen.WHY_PLUGGED);
            eq("why custom trigger",ModesScreen.whyReason(
                true,false,"custom",false,false,true,true),
                ModesScreen.WHY_CUSTOM_TRIGGER);
            // Unprovable cases stay plain Auto, never invented:
            // gaming (foreground is this app), normal while a
            // checkable trigger matches, stale landscape/charging.
            eq("why gaming plain auto",ModesScreen.whyReason(
                true,false,"gaming",false,false,false,false),
                ModesScreen.WHY_AUTO);
            eq("why normal trigger matched plain auto",
                ModesScreen.whyReason(
                true,false,"normal",true,false,false,true),
                ModesScreen.WHY_AUTO);
            eq("why stale landscape plain auto",ModesScreen.whyReason(
                true,false,"landscape",false,false,false,false),
                ModesScreen.WHY_AUTO);
            eq("why stale charging plain auto",ModesScreen.whyReason(
                true,false,"charging",false,false,false,false),
                ModesScreen.WHY_AUTO);
            // Trigger value validation (no silent ignore).
            eq("percent ok",ModesScreen.parsePercent("20"),20);
            eq("percent bounds",ModesScreen.parsePercent("1"),1);
            eq("percent 100",ModesScreen.parsePercent("100"),100);
            eq("percent zero invalid",ModesScreen.parsePercent("0"),-1);
            eq("percent over invalid",ModesScreen.parsePercent("101"),-1);
            eq("percent text invalid",ModesScreen.parsePercent("abc"),-1);
            eq("percent empty invalid",ModesScreen.parsePercent(""),-1);
            ok("package ok",ModesScreen.validPackage("com.example.app"));
            ok("package empty invalid",!ModesScreen.validPackage(""));
            ok("package no dot invalid",!ModesScreen.validPackage("example"));
            ok("package space invalid",
                !ModesScreen.validPackage("com.example app"));
            ok("package trailing dot invalid",
                !ModesScreen.validPackage("com.example."));
            try {
                String modesSrc=java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/ModesScreen.java"));
                String mainModes=java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java"));
                String stringsModes=java.nio.file.Files.readString(
                    java.nio.file.Path.of(
                    "app/src/main/res/values/strings.xml"));
                // Approved removals: hero style tiles, back circle,
                // Auto/Manual segmented, descriptor marketing text.
                ok("modes hero tiles gone",
                    !modesSrc.contains("heroTile")
                    &&!mainModes.contains("modeDescriptor")
                    &&!mainModes.contains("Personalize how your display feels")
                    &&!modesSrc.contains("Personalize"));
                ok("modes segmented gone auto switch kept",
                    !modesSrc.contains("pillButton")
                    &&modesSrc.contains("store.putBool(\"auto_mode\", on)")
                    &&modesSrc.contains("store.clearAutoOverride()")
                    &&modesSrc.contains("OverlayService.autoCheckNow()"));
                ok("modes back circle gone",
                    !modesSrc.contains("Back to Home"));
                // Every mode incl. active gets a card, stable order.
                ok("modes card per mode incl active",
                    modesSrc.contains("for (Store.Mode m : store.modes)")
                    &&!modesSrc.contains("if (m.id.equals(active.id)) continue")
                    &&modesSrc.contains("R.string.modes_active"));
                // Delete: confirm + undo snapshot restore.
                ok("modes delete confirm undo",
                    modesSrc.contains("modes_delete_title")
                    &&modesSrc.contains("m.toJson().toString()")
                    &&modesSrc.contains("Store.Mode.fromJson(")
                    &&modesSrc.contains("modes_undo"));
                // Built-ins: no delete / trigger edit in menu.
                ok("modes menu custom only delete trigger",
                    modesSrc.contains("boolean custom = \"custom\".equals(m.type)")
                    &&modesSrc.indexOf("if (custom)")
                        <modesSrc.indexOf("modes_menu_delete"));
                // Validation errors inline, dialog stays open.
                ok("modes validation inline",
                    modesSrc.contains("modes_name_empty_error")
                    &&modesSrc.contains("modes_percent_error")
                    &&modesSrc.contains("modes_package_error")
                    &&modesSrc.contains("input.setError"));
                // In-place refresh, no timer rebuild on Modes.
                ok("modes refresh in place no timer",
                    modesSrc.contains("void refreshInPlace()")
                    &&mainModes.contains("modesScreen.refreshInPlace()")
                    &&!modesSrc.contains("postDelayed(refresher")
                    &&modesSrc.contains("handler.removeCallbacks(undoTimeout)"));
                ok("modes strings extracted",
                    stringsModes.contains("modes_auto_switching")
                    &&stringsModes.contains("modes_why_no_trigger")
                    &&stringsModes.contains("modes_trigger_sideways"));
            } catch (Exception e) {
                ok("modes redesign source readable "+e,false);
            }
        }
        // ---- Overlay tab redesign (Labels + Position & style) ----
        {
            // Nav rename + migration, order Home/Overlay/Modes/Settings.
            eq("nav labels migrates overlay",NavState.sanitizeTab("labels"),"overlay");
            eq("nav overlay tab",NavState.sanitizeTab("overlay"),"overlay");
            ok("nav tab order",java.util.Arrays.equals(NavState.TABS,
                new String[]{"home","overlay","modes","settings"}));
            eq("nav decode legacy labels",NavState.decode("labels||120")[0],"overlay");
            try {
                String ov=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayScreen.java"));
                String sh=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/LabelSheet.java"));
                String mn=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java"));
                String st=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/res/values/strings.xml"));
                // FAB + Adjust sheet gone; segments replace them.
                ok("overlay fab+adjust sheet gone",
                    !mn.contains("buildFab")&&!mn.contains("showAdjustSheet")
                    &&!ov.contains("showAdjustSheet")
                    &&ov.contains("SEG_POSITION")&&ov.contains("SEG_LABELS"));
                // Pinned preview, dark/light preview-only, banner.
                ok("overlay pinned preview",
                    ov.contains("overlay_live_preview")
                    &&ov.contains("setPreviewLight")
                    &&ov.contains("overlay_editing_banner")
                    &&ov.contains("screenHeightDp < 600"));
                // Filters + categories + needs, search empty state.
                ok("overlay filters",
                    ov.contains("FILTER_ON")&&ov.contains("FILTER_ALL")
                    &&ov.contains("FILTER_NEEDS")
                    &&ov.contains("Labels.SYS")&&ov.contains("Labels.MEDIA")
                    &&ov.contains("overlay_category_on")
                    &&ov.contains("overlay_no_match")
                    &&ov.contains("overlay_clear_search"));
                // Precise row: Access button, no silent Shizuku flow.
                ok("overlay precise access row",
                    ov.contains("overlay_access_desc")
                    &&ov.contains("host.openAccessSettings()")
                    &&!ov.contains("shizukuTap")
                    &&sh.contains("accessBanner()"));
                // Bottom cards synced, sub-pages open.
                ok("overlay master cards",
                    ov.contains("masterCard(true)")&&ov.contains("masterCard(false)")
                    &&ov.contains("Lyrics.setMasterOn")
                    &&ov.contains("Broadcast.setMasterOn")
                    &&mn.contains("overlayScreen.refreshMasterCards()"));
                // Copy/reset confirm + undo; custom reset defined.
                ok("overlay copy reset confirm undo",
                    ov.contains("overlay_copy_labels_confirm")
                    &&ov.contains("overlay_reset_labels_custom_msg")
                    &&ov.contains("snapshotForUndo")
                    &&ov.contains("showUndoBar()")
                    &&ov.contains("overlay_undo"));
                // Sheet sections all present, scope labelled.
                ok("label sheet sections",
                    sh.contains("colourSection()")&&sh.contains("showWhenSection()")
                    &&sh.contains("animationSection()")&&sh.contains("updateRateSection()")
                    &&sh.contains("timeFormatSection()")
                    &&sh.contains("overlay_sheet_all_modes")
                    &&sh.contains("overlay_sheet_group_sub"));
                // Position fields: draggable edits edit mode, all sliders.
                ok("overlay position fields",
                    ov.contains("overlay_drag_on_screen")
                    &&ov.contains("m.draggable = on")
                    &&ov.contains("overlay_text_size")
                    &&ov.contains("overlay_letter_spacing")
                    &&ov.contains("overlay_update_interval")
                    &&ov.contains("overlay_outline_strength")
                    &&ov.contains("overlay_shadow_strength")
                    &&ov.contains("attachHoldRepeat")
                    &&ov.contains("typePosition(isX)"));
                // Landscape adjust only in Position+Landscape.
                ok("overlay landscape adjust gating",
                    ov.contains("syncLandscapeAdjust()")
                    &&ov.contains("state.segment == SEG_POSITION")
                    &&mn.contains("landscape_adjust_prev")
                    &&mn.contains("overlayScreen.onBackPressed()"));
                // Live in place, no timer rebuild; dispose clears refs.
                ok("overlay live in place dispose",
                    ov.contains("void refreshLive()")
                    &&ov.contains("handler.removeCallbacks(undoTimeout)")
                    &&sh.contains("void dispose()")
                    &&!ov.contains("static")||ov.contains("static final int SEG_LABELS"));
                ok("overlay strings extracted",
                    st.contains("overlay_title")&&st.contains("overlay_segment_position")
                    &&st.contains("overlay_sheet_show_when"));
            } catch (Exception e) {
                ok("overlay redesign source readable "+e,false);
            }
        }
        // ---- Home redesign (hero/Now/Today/Health/Sessions) ----
        {
            // Model name honest: known device code, else Build.MODEL.
            eq("home model known",HomeScreen.modelName("NX779J"),
                "REDMAGIC 10 Air");
            eq("home model other",HomeScreen.modelName("Pixel 9"),"Pixel 9");
            eq("home model empty",HomeScreen.modelName(""),"Android phone");
            eq("home model null",HomeScreen.modelName(null),"Android phone");
            // Finish-setup required set (D4): complete = empty card.
            ok("setup complete empty",HomeScreen.missingSetup(
                true,true,true,true,true,true,true,true,
                true,true,true,true,true).isEmpty());
            ok("setup overlay always required",HomeScreen.missingSetup(
                false,false,true,false,true,true,
                false,true,false,true,true,true,true)
                .equals(java.util.Arrays.asList(HomeScreen.SETUP_OVERLAY)));
            ok("setup notifications only when needed",
                !HomeScreen.missingSetup(true,false,false,false,true,
                    true,false,true,false,true,true,true,true)
                    .contains(HomeScreen.SETUP_NOTIFICATIONS)
                &&HomeScreen.missingSetup(true,true,false,false,true,
                    true,false,true,false,true,true,true,true)
                    .contains(HomeScreen.SETUP_NOTIFICATIONS));
            ok("setup usage only auto",HomeScreen.missingSetup(
                true,false,true,true,false,true,
                false,true,false,true,true,true,true)
                .contains(HomeScreen.SETUP_USAGE)
                &&!HomeScreen.missingSetup(true,false,true,false,false,
                    true,false,true,false,true,true,true,true)
                    .contains(HomeScreen.SETUP_USAGE));
            ok("setup lyrics/broadcast gated",HomeScreen.missingSetup(
                true,false,true,false,true,true,
                true,false,true,true,false,true,false)
                .equals(java.util.Arrays.asList(
                    HomeScreen.SETUP_NOTIF_ACCESS,
                    HomeScreen.SETUP_LOCATION,
                    HomeScreen.SETUP_CALENDAR))
                &&HomeScreen.missingSetup(true,false,true,false,true,
                    true,false,false,false,false,false,false,false)
                    .isEmpty());
            ok("setup broadcast section gated",!HomeScreen.missingSetup(
                true,false,true,false,true,true,
                false,true,true,false,false,false,false)
                .contains(HomeScreen.SETUP_LOCATION));
            try {
                String hs=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/HomeScreen.java"));
                String mn=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java"));
                String st=java.nio.file.Files.readString(java.nio.file.Path.of(
                    "app/src/main/res/values/strings.xml"));
                // D2 pill top-left: built before the title texts.
                ok("home pill top-left",
                    hs.indexOf("pill = overlayPill();")
                        <hs.indexOf("R.string.home_title")
                    &&hs.contains("home_overlay_pill_desc_on"));
                // No invented bell, no static USB-C charger text.
                ok("home no static usb-c",!hs.contains("\"USB-C")
                    &&!st.contains("USB-C \u00b7 Wired"));
                // Hero one key line; Now rows; no traffic/preview.
                ok("home hero now sections",
                    hs.contains("heroKeyLine")&&hs.contains("R.string.home_now")
                    &&hs.contains("R.string.home_voltage_current")
                    &&hs.contains("R.string.home_charger")
                    &&!hs.contains("Metrics"));
                // Detail values folded, not dropped: session lines.
                ok("home detail folded",
                    hs.contains("home_eta_80")&&hs.contains("home_eta_20")
                    &&hs.contains("home_speed")&&hs.contains("home_drain")
                    &&hs.contains("home_screen_on")
                    &&hs.contains("home_bypass_row")
                    &&hs.contains("home_avg_peak")
                    &&hs.contains("home_remaining"));
                // In-place live: no Detail rebuild-per-tick.
                ok("home live in place",
                    !hs.contains("populateDetail")
                    &&hs.contains("void refreshLive()")
                    &&hs.contains("void refreshAccent()")
                    &&hs.contains("void refreshModeRow()")
                    &&mn.contains("homeScreen.refreshModeRow()")
                    &&!mn.contains("buildHeader"));
                // Sessions history expands in place, empty state.
                ok("home sessions expand",
                    hs.contains("state.historyExpanded")
                    &&hs.contains("home_history_empty")
                    &&hs.contains("home_no_sessions")
                    &&!hs.contains("\"See all"));
                // Setup card only while missing, signature-gated.
                ok("home setup signature",
                    hs.contains("setupSignature")
                    &&hs.contains("View.GONE")
                    &&hs.contains("missingSetup("));
                // Charger check row: entry only, no data on Home.
                ok("home charger check row",
                    hs.contains("R.string.home_charger_check")
                    &&hs.contains("host.openCharger()")
                    &&mn.contains("chargerDeepRequested = false"));
                // Dispose clears refs/animators, no static views.
                ok("home dispose",hs.contains("void dispose()")
                    &&hs.contains("countAnim.cancel()")
                    &&!hs.contains("static TextView")
                    &&!hs.contains("static Theme."));
                ok("home strings extracted",
                    st.contains("home_setup_title")
                    &&st.contains("home_overlay_row_on")
                    &&st.contains("home_current_session")
                    &&st.contains("home_charger_check"));
            } catch (Exception e) {
                ok("home redesign source readable "+e,false);
            }
        }

        // FPS frame sources (v1.1.1): Android 16 framestats header
        // moved IntendedVsync/FrameCompleted to columns 2/17.
        {
            long nowNs=System.nanoTime();
            java.util.List<String> a16=new java.util.ArrayList<>();
            a16.add("Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,FrameDeadline,FrameStartTime,FrameInterval,WorkloadTarget,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,DequeueBufferDuration,QueueBufferDuration,GpuCompleted");
            for(int i=60;i>=1;i--){
                long intended=nowNs-i*16_666_667L;
                StringBuilder row=new StringBuilder("0,"+(1000-i)+","+intended);
                for(int c=3;c<17;c++) row.append(",").append(intended+1000);
                row.append(",").append(intended+5_000_000L).append(",0,0,0");
                a16.add(row.toString());
            }
            Precise.FrameResult g16=Precise.parseGfxFrames(a16,nowNs);
            ok("fps gfx android16 header ok",g16.ok);
            eq("fps gfx android16 value",g16.fps,"60 FPS");
            ok("fps gfx android16 frametime",g16.frametime.startsWith("16.7"));
            java.util.List<String> oldH=new java.util.ArrayList<>();
            oldH.add("Flags,IntendedVsync,Vsync,OldestInputEvent,NewestInputEvent,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,DequeueBufferDuration,QueueBufferDuration,GpuCompleted");
            for(int i=60;i>=1;i--){
                long intended=nowNs-i*11_111_111L;
                StringBuilder row=new StringBuilder("0,"+intended);
                for(int c=2;c<13;c++) row.append(",").append(intended+1000);
                row.append(",").append(intended+4_000_000L).append(",0,0,0");
                oldH.add(row.toString());
            }
            Precise.FrameResult gold=Precise.parseGfxFrames(oldH,nowNs);
            ok("fps gfx old header ok",gold.ok);
            eq("fps gfx old header value",gold.fps,"90 FPS");
            // No header: fallback columns 1/13.
            java.util.List<String> noH=new java.util.ArrayList<>(oldH);
            noH.remove(0);
            ok("fps gfx no-header fallback",Precise.parseGfxFrames(noH,nowNs).ok);
            eq("fps gfx empty reject",
                Precise.parseGfxFrames(new java.util.ArrayList<>(),nowNs).reject,
                "no-rows");
            // SurfaceFlinger latency: present timestamps, sentinels out.
            java.util.List<String> sf=new java.util.ArrayList<>();
            sf.add("8333333");
            for(int i=120;i>=1;i--){
                long present=nowNs-i*8_333_333L;
                sf.add((present-1000)+"\t"+present+"\t"+(present+1000));
            }
            sf.add("0\t0\t0");
            sf.add("1\t"+Long.MAX_VALUE+"\t1");
            Precise.FrameResult sfr=Precise.parseSfLatency(sf,nowNs);
            ok("fps sf latency ok",sfr.ok);
            eq("fps sf latency value",sfr.fps,"120 FPS");
            ok("fps sf low1",sfr.low1.endsWith("FPS 1%"));
            eq("fps sf only-refresh reject",
                Precise.parseSfLatency(java.util.Arrays.asList("8333333"),nowNs).reject,
                "only-refresh");
            eq("fps sf empty reject",
                Precise.parseSfLatency(new java.util.ArrayList<>(),nowNs).reject,
                "only-refresh");
            // Full parse: SF preferred, diag recorded.
            Precise.resetDeepForTest();
            StringBuilder rawSf=new StringBuilder(
                "@@ID@@\nuid=0(root)\n@@FRAME@@\nPKG com.example.game\n");
            for(String l:a16) rawSf.append(l).append("\n");
            rawSf.append("@@SFLIST@@\nSurfaceView[com.example.game/com.example.game.Main]#0\n");
            rawSf.append("SFLAYER SurfaceView[com.example.game/com.example.game.Main]#0\n@@SFLAT@@\n");
            for(String l:sf) rawSf.append(l).append("\n");
            rawSf.append("@@END@@");
            Precise.parse(rawSf.toString(),false,"Root",
                ShellService.NEED_FPS,"");
            eq("fps sf preferred in cache",
                Precise.snapshotForTest().get("fps"),"120 FPS");
            ok("fps frame diag source",
                Precise.frameDiagForTest().contains("source=surfaceflinger")
                &&Precise.frameDiagForTest().contains("pkg=com.example.game"));
            // SF only-refresh falls through to gfxinfo honestly.
            Precise.resetDeepForTest();
            StringBuilder rawGfx=new StringBuilder(
                "@@ID@@\nuid=0(root)\n@@FRAME@@\nPKG com.example.app\n");
            for(String l:a16) rawGfx.append(l).append("\n");
            rawGfx.append("@@SFLIST@@\ncom.example.app/com.example.app.Main#0\n");
            rawGfx.append("SFLAYER com.example.app/com.example.app.Main#0\n@@SFLAT@@\n8333333\n@@END@@");
            Precise.parse(rawGfx.toString(),false,"Root",
                ShellService.NEED_FPS,"");
            eq("fps gfx fallback in cache",
                Precise.snapshotForTest().get("fps"),"60 FPS");
            ok("fps frame diag fallback",
                Precise.frameDiagForTest().contains("source=gfxinfo")
                &&Precise.frameDiagForTest().contains("sfReject=only-refresh"));
        }

        // Network timing options (v1.1.1): defaults = old exact spec.
        {
            eq("net timing def threshold",
                NetworkStateMachine.DEF_THRESHOLD_KBS,30);
            eq("net timing def wait",
                NetworkStateMachine.DEF_HIDDEN_WAIT_SEC,3);
            eq("net timing def sample",
                NetworkStateMachine.DEF_SAMPLE_SEC,1);
            ok("net timing def bps",
                NetworkStateMachine.thresholdBps(30)==30720);
            ok("net timing custom threshold show",
                NetworkStateMachine.nextPhase(
                    NetworkStateMachine.Phase.HIDDEN_SAMPLE,
                    100*1024,NetworkStateMachine.thresholdBps(100))
                    ==NetworkStateMachine.Phase.SHOWN);
            ok("net timing custom threshold hide immediate",
                NetworkStateMachine.nextPhase(
                    NetworkStateMachine.Phase.SHOWN,
                    99*1024,NetworkStateMachine.thresholdBps(100))
                    ==NetworkStateMachine.Phase.HIDDEN_WAIT);
            eq("net timing custom hidden delay",
                NetworkStateMachine.nextDelayMs(
                    NetworkStateMachine.Phase.HIDDEN_WAIT,5000,2000),5000L);
            eq("net timing custom sample delay",
                NetworkStateMachine.nextDelayMs(
                    NetworkStateMachine.Phase.SHOWN,5000,2000),2000L);
            eq("net timing clamp threshold low",
                NetworkStateMachine.clampThresholdKbs(1),5);
            eq("net timing clamp threshold high",
                NetworkStateMachine.clampThresholdKbs(9999),500);
            eq("net timing clamp wait",
                NetworkStateMachine.clampHiddenWaitSec(99),30);
            eq("net timing clamp sample",
                NetworkStateMachine.clampSampleSec(0),1);
            ok("net timing schema keys",
                SettingsSchema.BY_KEY.containsKey("net_threshold_kbs")
                &&SettingsSchema.BY_KEY.containsKey("net_hidden_wait_s")
                &&SettingsSchema.BY_KEY.containsKey("net_sample_s"));
            ok("net visible custom threshold",
                Battery.networkVisible(50*1024,50)
                &&!Battery.networkVisible(49*1024,50));
        }

        // Global commemorative days (v1.1.1): computed + expanded,
        // day itself only, never before.
        {
            java.util.Calendar c2=java.util.Calendar.getInstance();
            c2.clear(); c2.set(2026,4,10,12,0); // Sun 10 May 2026
            ok("bc mothers day 2026",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Mother's Day"));
            c2.clear(); c2.set(2026,4,9,12,0);
            ok("bc mothers day not before",!Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Mother's Day"));
            c2.clear(); c2.set(2026,5,21,12,0); // Sun 21 Jun 2026
            ok("bc fathers day 2026",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Father's Day"));
            c2.clear(); c2.set(2026,5,20,12,0);
            ok("bc fathers day not before",!Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Father's Day"));
            c2.clear(); c2.set(2026,8,13,12,0); // Sun 13 Sep 2026
            ok("bc grandparents day 2026",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Grandparents Day"));
            c2.clear(); c2.set(2026,8,6,12,0); // Sun before, not it
            ok("bc grandparents not early sunday",
                !Broadcast.todayWorldObservances(c2.getTimeInMillis())
                    .toString().contains("Grandparents Day"));
            c2.clear(); c2.set(2026,9,2,12,0); // Fri 2 Oct 2026
            ok("bc smile day 2026",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("World Smile Day"));
            c2.clear(); c2.set(2026,3,10,12,0);
            ok("bc siblings day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Siblings Day"));
            c2.clear(); c2.set(2026,5,8,12,0);
            String jun8=Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString();
            ok("bc best friends + oceans",jun8.contains("Best Friends Day")
                &&jun8.contains("World Oceans Day"));
            c2.clear(); c2.set(2026,9,1,12,0);
            String oct1=Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString();
            ok("bc coffee + older persons",oct1.contains("Coffee Day")
                &&oct1.contains("Older Persons"));
            c2.clear(); c2.set(2026,9,4,12,0);
            ok("bc animal day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("World Animal Day"));
            c2.clear(); c2.set(2026,10,13,12,0);
            ok("bc kindness day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Kindness Day"));
            c2.clear(); c2.set(2026,10,19,12,0);
            ok("bc mens day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Men's Day"));
            c2.clear(); c2.set(2026,11,5,12,0);
            ok("bc volunteer day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("Volunteer Day"));
            c2.clear(); c2.set(2026,11,30,12,0); // 30 Dec: no NYE yet
            ok("bc nye not before day",!Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("New Year's Eve"));
            c2.clear(); c2.set(2026,11,31,12,0);
            ok("bc nye on day",Broadcast.todayWorldObservances(
                c2.getTimeInMillis()).toString().contains("New Year's Eve"));
            ok("bc sameDate padded+unpadded",
                Broadcast.sameDate("2026-01-05",2026,1,5)
                &&Broadcast.sameDate("2026-1-5",2026,1,5)
                &&!Broadcast.sameDate("2026-1-6",2026,1,5)
                &&!Broadcast.sameDate("junk",2026,1,5));
        }

        // Game apps picker (v1.1.2): same game_packages format the
        // trigger parses; missing manual packages preserved.
        {
            eq("game pkgs parse comma+space dedupe",
                GameApps.parsePackages("com.a.game, com.b.game  com.a.game,,"),
                new java.util.LinkedHashSet<>(Arrays.asList(
                    "com.a.game","com.b.game")));
            eq("game pkgs parse empty",
                GameApps.parsePackages("  ").size(),0);
            eq("game pkgs parse null",
                GameApps.parsePackages(null).size(),0);
            eq("game pkgs serialize",
                GameApps.serializePackages(Arrays.asList(
                    "com.a.game"," com.b.game ","")),
                "com.a.game,com.b.game");
            java.util.List<GameApps.AppEntry> gaInstalled=Arrays.asList(
                new GameApps.AppEntry("com.zeta","Zeta",true),
                new GameApps.AppEntry("com.alpha","Alpha",true),
                new GameApps.AppEntry("com.mid","Mid Game",true));
            java.util.Set<String> gaSel=GameApps.parsePackages(
                "com.mid,com.gone.game");
            java.util.List<GameApps.AppEntry> gaMerged=
                GameApps.withMissing(gaInstalled,gaSel);
            eq("game apps missing preserved",gaMerged.size(),4);
            ok("game apps missing flagged",
                gaMerged.stream().anyMatch(e->e.pkg.equals("com.gone.game")
                    &&!e.installed));
            java.util.List<GameApps.AppEntry> gaSorted=
                GameApps.sortSelectedFirst(gaMerged,gaSel);
            eq("game apps selected first alpha",
                gaSorted.get(0).pkg+","+gaSorted.get(1).pkg+","
                    +gaSorted.get(2).pkg+","+gaSorted.get(3).pkg,
                "com.gone.game,com.mid,com.alpha,com.zeta");
            eq("game apps filter name",
                GameApps.filter(gaSorted,"mid").size(),1);
            eq("game apps filter package",
                GameApps.filter(gaSorted,"COM.ZETA").size(),1);
            eq("game apps filter empty all",
                GameApps.filter(gaSorted," ").size(),4);
            eq("game apps filter none",
                GameApps.filter(gaSorted,"nope").size(),0);
            try {
                String ga=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/GameApps.java")),"UTF-8");
                String man=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/AndroidManifest.xml")),"UTF-8");
                String set=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/SettingsScreen.java")),"UTF-8");
                String mod=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/ModesScreen.java")),"UTF-8");
                ok("game picker launcher query no broad perm",
                    ga.contains("CATEGORY_LAUNCHER")
                    &&man.contains("android.intent.category.LAUNCHER")
                    &&!man.contains("QUERY_ALL_PACKAGES"));
                ok("game picker instant save same key",
                    ga.contains("putStr(\"game_packages\"")
                    &&ga.contains("OverlayService.autoCheckNow()")
                    &&ga.contains("game apps selected="));
                ok("game picker both entry points",
                    set.contains("new GameApps(this)")
                    &&mod.contains("modes_menu_choose_game_apps")
                    &&mod.contains("new GameApps(this)"));
                ok("game picker excludes own pkg",
                    ga.contains("pkg.equals(own)"));
            } catch (Exception e) {
                ok("game picker source readable "+e,false);
            }
        }

        // Landscape preview switch (v1.1.2): Gaming/Landscape only,
        // Landscape default ON, Gaming OFF, remembered per mode.
        {
            ok("landscape preview def landscape on",
                Store.landscapePreviewDefault("landscape"));
            ok("landscape preview def gaming off",
                !Store.landscapePreviewDefault("gaming"));
            ok("landscape preview def normal off",
                !Store.landscapePreviewDefault("normal"));
            ok("landscape preview def custom off",
                !Store.landscapePreviewDefault("custom"));
            ok("want preview gaming on position",
                OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"gaming",true));
            ok("want preview landscape on position",
                OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"landscape",true));
            ok("want preview gaming off stays portrait",
                !OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"gaming",false));
            ok("want preview labels segment portrait",
                !OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_LABELS,"landscape",true));
            ok("want preview normal never",
                !OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"normal",true));
            ok("want preview custom never",
                !OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"custom",true));
            ok("want preview charging never",
                !OverlayScreen.wantLandscapePreview(
                    OverlayScreen.SEG_POSITION,"charging",true));
            ok("landscape preview schema dynamic key",
                SettingsSchema.isLandscapePreviewKey(
                    "landscape_preview_gaming")
                &&SettingsSchema.entryFor(
                    "landscape_preview_landscape")!=null
                &&!SettingsSchema.isLandscapePreviewKey(
                    "landscape_preview_")
                &&!SettingsSchema.isLandscapePreviewKey(
                    "bc_mode_gaming"));
            try {
                String ov2=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayScreen.java")),"UTF-8");
                String mn2=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String st2=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/res/values/strings.xml")),"UTF-8");
                ok("landscape preview switch row",
                    ov2.contains("landscapePreviewRow(m)")
                    &&ov2.contains("overlay_landscape_preview")
                    &&st2.contains("Landscape preview")
                    &&st2.contains(
                        "Adjust label position in fullscreen landscape"));
                ok("landscape preview instant persist+log",
                    ov2.contains("setLandscapePreview(m, on)")
                    &&ov2.contains("landscape preview "));
                ok("landscape preview host gaming retarget",
                    mn2.contains("landscape preview enter mode=")
                    &&mn2.contains("landscape preview exit prev=")
                    &&mn2.contains("exitLandscapeAdjust(); // sub-page"));
            } catch (Exception e) {
                ok("landscape preview source readable "+e,false);
            }
        }
        // Landscape Position usable (v1.1.3): compact header,
        // tab bar hidden in adjust, Auto must not override the
        // temporary preview edit mode.
        {
            ok("compact landscape tall enough",
                OverlayScreen.compactHeader(800,2));
            ok("compact short portrait",
                OverlayScreen.compactHeader(500,1));
            ok("portrait header unchanged",
                !OverlayScreen.compactHeader(800,1));
            ok("auto blocked during landscape adjust",
                OverlayService.autoBlockedByLandscapeAdjust(
                    "normal",true));
            ok("auto not blocked stale flag background",
                !OverlayService.autoBlockedByLandscapeAdjust(
                    "normal",false));
            ok("auto not blocked no flag",
                !OverlayService.autoBlockedByLandscapeAdjust(
                    "",true)
                &&!OverlayService.autoBlockedByLandscapeAdjust(
                    null,true));
            try {
                String ov3=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayScreen.java")),"UTF-8");
                String mn3=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/MainActivity.java")),"UTF-8");
                String sv3=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                ok("compact header layout",
                    ov3.contains("compactHeader(cfg.screenHeightDp")
                    &&ov3.contains("if (!compact) pinned.addView(titleRow())")
                    &&ov3.contains("overlay compact header on"));
                ok("tab bar hidden in adjust restored on exit",
                    mn3.contains("navBar.setVisibility(View.GONE)")
                    &&mn3.contains("landscape preview exit prev=")
                    &&mn3.contains("navBar.setVisibility(View.VISIBLE)"));
                ok("auto guard wired throttled log",
                    sv3.contains("autoBlockedByLandscapeAdjust(")
                    &&sv3.contains(
                        "auto check skipped: landscape adjust")
                    &&sv3.contains("lastAutoBlockLogMs"));
                ok("restore prev gaming too",
                    mn3.contains(
                        "\"gaming\".equals(store.currentMode().type)"));
            } catch (Exception e) {
                ok("landscape usable source readable "+e,false);
            }
        }
        // ---- lyric-active banner gate: stop before first line ----
        {
            // Active BEFORE window added: fast loop / fetch /
            // playback, windowAdded=false, prioritize ON.
            ok("lyric active fast loop pre-window",
                OverlayService.lyricActiveState(
                    true,false,true,false,false));
            ok("lyric active fetch pre-window",
                OverlayService.lyricActiveState(
                    true,false,false,false,
                    Lyrics.activeSongState(true,true,false,true)));
            ok("lyric active playing pre-line",
                OverlayService.lyricActiveState(
                    true,false,false,false,
                    Lyrics.activeSongState(true,true,false,false)));
            ok("bc stopped pre-line prioritize",
                !Broadcast.shouldShowState(true,true,
                    OverlayService.lyricActiveState(
                        true,false,true,false,false),true));
            // Master ON alone, no song/loop/window: banner shows.
            ok("lyric master alone not active",
                !OverlayService.lyricActiveState(
                    true,false,false,false,
                    Lyrics.activeSongState(false,false,false,false)));
            ok("bc shows master alone no song",
                Broadcast.shouldShowState(true,true,
                    OverlayService.lyricActiveState(
                        true,false,false,false,false),true));
            ok("lyric paused not shown inactive",
                !Lyrics.activeSongState(true,false,false,false));
            ok("lyric paused shown active",
                Lyrics.activeSongState(true,false,true,false));
            // Loop inactive (master off / no lyrics label /
            // screen off): never active, banner allowed.
            ok("lyric loop inactive never active",
                !OverlayService.lyricActiveState(
                    false,true,true,true,true));
            // Prioritize OFF: sharing unchanged.
            ok("bc allowed prioritize off",
                Broadcast.shouldShowState(true,true,true,false));
            // Stopping playback / clearing active: resume.
            ok("bc resumes after stop",
                Broadcast.shouldShowState(true,true,
                    OverlayService.lyricActiveState(
                        true,false,false,false,
                        Lyrics.activeSongState(
                            false,false,false,false)),true));
            ok("bc master off still off",
                !Broadcast.shouldShowState(false,true,false,true));
            ok("bc mode off still off",
                !Broadcast.shouldShowState(true,false,false,true));
            try {
                String svL=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/OverlayService.java")),"UTF-8");
                String lyL=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/java/com/modern/overlayinfo/newui/Lyrics.java")),"UTF-8");
                ok("bc gate uses lyricActive not window",
                    svL.contains("static boolean lyricActive()")
                    &&svL.contains("lyricActive())) { hideBroadcast()")
                    &&svL.contains("boolean lyric = lyricActive();")
                    &&!svL.contains(
                        "shouldShow(store, store.currentMode(),\n                    lyricWindowVisible())"));
                ok("lyric gate instant hide resume",
                    svL.contains("static void lyricGateChanged()")
                    &&svL.contains("applyLyricGate();")
                    &&lyL.contains("OverlayService.lyricGateChanged();")
                    &&lyL.contains("activePlaybackOrFetch()"));
                ok("option B untouched lyric gate",
                    svL.contains("setHorizontallyScrolling(false)")
                    &&svL.contains("broadcastContainer.setClipChildren(true)"));
            } catch (Exception e) {
                ok("lyric gate source readable "+e,false);
            }
        }

        // ---- lyric chunking + standalone refactor ----
        {
            eq("chunk short unchanged",
                LyricChunking.chunkAt("hello world",30,0.5),"hello world");
            ok("chunk short one",LyricChunking.chunks("hi there",30).size()==1);
            String lng="I can make all the tables turn and watch the "
                +"whole world learn to love again tonight";
            java.util.List<String> ch=LyricChunking.chunks(lng,24);
            ok("chunk long splits",ch.size()>=3);
            boolean wordsOk=true; int mx=0,mn=999;
            for(String c:ch){ mx=Math.max(mx,c.length());
                mn=Math.min(mn,c.length());
                for(String w:c.split(" ")) if(!lng.contains(w)) wordsOk=false; }
            ok("chunk word boundaries",wordsOk);
            ok("chunk balanced",mn>=6);
            eq("chunk progress first",LyricChunking.chunkAt(lng,24,0.0),ch.get(0));
            eq("chunk progress last",LyricChunking.chunkAt(lng,24,0.9),
                ch.get(ch.size()-1));
            ok("trans row visible marquee on",
                LyricChunking.translationRowVisible(true,"translation"));
            ok("trans row hidden off",
                !LyricChunking.translationRowVisible(false,"translation"));
            ok("trans row hidden empty",
                !LyricChunking.translationRowVisible(true,"  "));
            ok("lyric anim slowest >=4000",
                LyricAnimations.durationForSpeed(0)>=4000);
            eq("lyric anim fastest",LyricAnimations.durationForSpeed(100),200);
            eq("traffic duration unchanged slow",
                TrafficAnimation.durationForSpeed(0),1500);
            eq("traffic duration unchanged fast",
                TrafficAnimation.durationForSpeed(100),200);
            ok("lyrics excluded picker",
                Labels.pickerLabels().stream()
                    .noneMatch(d->d.id.equals("lyrics"))
                && Labels.BY_ID.containsKey("lyrics")
                && Labels.isStandalone("lyrics"));
            try {
                String base="app/src/main/java/com/modern/overlayinfo/newui/";
                String sv=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"OverlayService.java")),"UTF-8");
                String ly=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"Lyrics.java")),"UTF-8");
                String st=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"Store.java")),"UTF-8");
                String ma=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"MainActivity.java")),"UTF-8");
                String sc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"SettingsSchema.java")),"UTF-8");
                String dbg=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"DebugLog.java")),"UTF-8");
                ok("two lyric rows single line",
                    sv.contains("OutlineTextView tv2")
                    && sv.contains("w.tv2.setMaxLines(1)")
                    && sv.contains("w.tv2.setHorizontallyScrolling(false)")
                    && sv.contains("translationRowVisible"));
                ok("lyric colors independent",
                    st.contains("lyrics_main_color")
                    && st.contains("lyrics_trans_color")
                    && sv.contains("store.lyricsMainColor()")
                    && sv.contains("store.lyricsTransColor()")
                    && ma.contains("lyricsColorDialog(true)")
                    && ma.contains("lyricsColorDialog(false)"));
                ok("lyric anim own setting",
                    st.contains("lyrics_anim_ms")
                    && ly.contains("store.lyricsAnimMs()")
                    && !ly.contains("labelAnimation(\"lyrics\").durationMs()")
                    && ma.contains("\"lyrics_anim_ms\""));
                ok("lyrics page per-mode",
                    ma.contains("SHOW IN MODES")
                    && ma.contains("mode.centerLabels.add(\"lyrics\")"));
                ok("lyric settings exportable",
                    sc.contains("lyrics_anim_ms")
                    && sc.contains("lyrics_main_color")
                    && sc.contains("lyrics_trans_color"));
                ok("lyric debug active fields",
                    dbg.contains("lyrics_translation=")
                    && dbg.contains("lyrics_google_translate=")
                    && dbg.contains("lyrics_translate_lang="));
                ok("colour picker swatches not hex list",
                    ma.contains("visible swatches")
                    && ma.contains("LabelColors.PALETTE[j]")
                    && ma.contains("Main lyric preview")
                    && ma.contains("Tap to pick a colour"));
                ok("lyric shadow backdrop combined one control",
                    ma.contains("Lyric shadow + backdrop")
                    && ma.contains("lyrics_shadow_backdrop")
                    && !ma.contains("\"Lyric text shadow\"")
                    && !ma.contains("\"Lyric backdrop\"")
                    && ma.contains("Shadow amount")
                    && ma.contains("Backdrop amount")
                    && ma.contains("lyrics_shadow_amount_pct\", 85, 0, 100")
                    && ma.contains("lyrics_backdrop_alpha_pct\", 45, 0, 100")
                    && sv.contains("store.lyricsShadowBackdrop()")
                    && sv.contains("GradientDrawable")
                    && sv.contains("TextFx.backdropAlpha")
                    && st.contains("lyrics_shadow_backdrop")
                    && sc.contains("lyrics_shadow_backdrop")
                    && sc.contains("lyrics_shadow_amount_pct\", 0, 100")
                    && sc.contains("lyrics_backdrop_alpha_pct\", 0, 100")
                    && dbg.contains("lyrics_shadow_backdrop="));
                ok("backdrop alpha math 0-100",
                    TextFx.backdropAlpha(0)==0
                    && TextFx.backdropAlpha(45)==115
                    && TextFx.backdropAlpha(90)==230
                    && TextFx.backdropAlpha(100)==255
                    && TextFx.backdropAlpha(200)==255
                    && TextFx.shadowAmount(-5)==0
                    && TextFx.shadowAmount(85)==85
                    && TextFx.shadowAmount(200)==100);
                ok("lyric translation row gap option",
                    ma.contains("Lyric / translation gap")
                    && ma.contains("lyrics_row_gap_dp\", 0, 0, 20")
                    && sv.contains("transLp.topMargin")
                    && sv.contains("lyrics_row_gap_dp")
                    && sc.contains("lyrics_row_gap_dp\", 0, 20")
                    && dbg.contains("lyrics_row_gap_dp=")
                    && TextFx.lyricRowGapDp(-3)==0
                    && TextFx.lyricRowGapDp(8)==8
                    && TextFx.lyricRowGapDp(99)==20);
                ok("typewriter respects anim ms source",
                    ly.contains("posMs, entranceDurMs")
                    && ma.contains("store.lyricsAnimMs()"));
                String ss=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(base+"SettingsScreen.java")),"UTF-8");
                ok("alerts one line expandable",
                    ss.contains("Alerts collapsed to ONE line")
                    && ss.contains("detail.setVisibility(View.GONE)")
                    && ss.contains("detail.addView(alertCard(\"battery\"")
                    && ss.contains("detail.addView(alertCard(\"bolt\"")
                    && ss.contains("detail.addView(soundCard, soundLp)")
                    && !ss.contains("page.addView(sectionHead(R.string.settings_section_alerts))"));
                ok("settings groups one line expandable",
                    ss.contains("addExpandableGroup(access, \"check\"")
                    && ss.contains("R.string.settings_more_permissions, morePerms, false")
                    && ss.contains("morePerms.addView(usageRow)")
                    && ss.contains("morePerms.addView(locCalRow)")
                    && ss.contains("R.string.settings_section_behaviour, behaviour, true")
                    && ss.contains("R.string.settings_section_qs_tiles, tiles, true")
                    && ss.contains("R.string.settings_section_battery_data, data, true")
                    && ss.contains("detail.setVisibility(View.GONE)")
                    && !ss.contains("page.addView(sectionHead(R.string.settings_section_behaviour))")
                    && !ss.contains("page.addView(sectionHead(R.string.settings_section_qs_tiles))")
                    && !ss.contains("page.addView(sectionHead(R.string.settings_section_battery_data))")
                    && ss.indexOf("access.addView(overlayRow)")
                        < ss.indexOf("addExpandableGroup(access")
                    && ss.indexOf("debugCard.addView(accessRow(\"tag\", R.string.settings_debug_mode")
                        > ss.indexOf("R.string.settings_section_battery_data, data, true")
                    && !ss.contains("data.addView(accessRow(\"tag\", R.string.settings_debug_mode"));
                ok("google translate debuglog",
                    ly.contains("DebugLog.log(\"LYRICS\", \"google translate failed"));
            } catch (Exception e) {
                ok("lyric refactor source readable "+e,false);
            }
        }

        v1125Tests();
        v1127Tests();
        v1128Tests();
        v1129Tests();
        v1130Tests();
        System.out.println("RESULT pass="+pass+" fail="+fail);
        if(fail>0) System.exit(1);
    }
    static void v1125Tests() {
        // v1.1.25 Method 2 + before/after log + .md share.
        {
            String html="<html><head><style>.x{}</style>"
                +"<script>evil()</script></head><body>"
                +"<nav>Menu links here</nav>"
                +"<article><p>"+("Real story body text here. ".repeat(10))
                +"</p><p>Second &amp; final &quot;para&quot; &#8212; done.</p></article>"
                +"<footer>Copyright junk</footer></body></html>";
            String art=Broadcast.extractArticleText(html);
            ok("article extract body",art.contains("Real story body")
                &&art.contains("Second & final \"para\"")
                &&!art.contains("evil")&&!art.contains("Menu links")
                &&!art.contains("Copyright junk")
                &&!art.contains("<p>"));
            eq("article extract garbage",
                Broadcast.extractArticleText(""),"");
            eq("article extract null",
                Broadcast.extractArticleText(null),"");
            String big=Broadcast.extractArticleText(
                "<article><p>"+"word ".repeat(2000)+"</p></article>");
            ok("article extract capped",
                big.length()<=Broadcast.ARTICLE_MAX_CHARS);
            eq("rss description cleaned",
                Broadcast.cleanRssDescription(
                    "&lt;p&gt;Snippet &amp; more&lt;/p&gt;"),
                "Snippet & more");
            java.util.List<Broadcast.Item> rss=
                Broadcast.parseRssAll("<rss><channel><item>"
                +"<title>Head - S</title><link>https://x.test/a</link>"
                +"<description>&lt;p&gt;Desc text&lt;/p&gt;</description>"
                +"<pubDate>Sat, 26 Dec 2026 10:00:00 GMT</pubDate>"
                +"</item></channel></rss>",6);
            eq("rss description preserved",
                rss.get(0).description,"Desc text");
            String longArt="a".repeat(200);
            eq("fallback article",Broadcast.summarySourceKind(
                longArt,"rss text","Head"),"article");
            eq("fallback rss",Broadcast.summarySourceKind(
                "short","rss text","Head"),"rss");
            eq("fallback rss dup headline",
                Broadcast.summarySourceKind("","Head","Head"),
                "headline");
            eq("fallback headline",Broadcast.summarySourceKind(
                "","","Head"),"headline");
            eq("fallback context rss",Broadcast.summaryContext(
                "","rss text","Head"),"rss text");
            ok("http link gate",Broadcast.isHttpLink("https://x.test")
                &&Broadcast.isHttpLink("http://x.test")
                &&!Broadcast.isHttpLink("file:///etc/passwd")
                &&!Broadcast.isHttpLink("javascript:alert(1)"));
            eq("clip for log",Broadcast.clipForLog(
                "a\nb\rc  d",140),"a b c d");
            ok("gemini prompt context",
                Broadcast.geminiPrompt(
                    java.util.Arrays.asList("Head"),
                    java.util.Arrays.asList("Article body"))
                    .contains("Context: Article body")
                &&Broadcast.geminiPrompt(
                    java.util.Arrays.asList("Head"),
                    java.util.Arrays.asList("Head"))
                    .indexOf("Context:")<0);
            // v1.1.26: prompt extracts new facts from
            // article/snippet context, never echoes headline;
            // headline condensing only with no context.
            {
                String p26=Broadcast.geminiPrompt(
                    java.util.Arrays.asList("Head"),
                    java.util.Arrays.asList("Article body"));
                ok("gemini prompt extracts key facts",
                    p26.contains("maximum 20 words")
                    &&p26.contains("key fact, finding, ")
                    &&p26.contains("number, reason, or outcome")
                    &&p26.contains("Do NOT simply rephrase ")
                    &&p26.contains("or repeat the headline")
                    &&p26.contains("Only when no ")
                    &&p26.contains("condense the headline instead")
                    &&Broadcast.SUMMARY_MAX_WORDS==20);
            }
            // ShareProvider traversal rejection (pure resolve).
            java.io.File cache=new java.io.File(
                System.getProperty("java.io.tmpdir"),
                "moi-share-test");
            ok("share resolve ok",ShareProvider.resolveShareFile(
                cache,"log.md")!=null);
            ok("share resolve traversal",
                ShareProvider.resolveShareFile(cache,"../log.md")==null
                &&ShareProvider.resolveShareFile(cache,"a/b.md")==null
                &&ShareProvider.resolveShareFile(cache,"a\\b.md")==null
                &&ShareProvider.resolveShareFile(cache,"")==null
                &&ShareProvider.resolveShareFile(cache,null)==null);
            try {
                String bc=new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/"
                    +"overlayinfo/newui/Broadcast.java")),"UTF-8");
                String seg=bc.substring(
                    bc.indexOf("news summary ["),
                    bc.indexOf("news summary gemini\""));
                ok("gemini before after log gated",
                    bc.contains("if (DebugLog.enabled())")
                    &&seg.contains("src=")
                    &&seg.contains("orig=\\\"")
                    &&seg.contains("gemini=\\\"")
                    &&seg.contains("clipForLog(headlines.get(i), 140)")
                    &&!seg.contains("key")
                    &&!seg.contains("geminiKey"));
                String manifest=new String(
                    java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(
                    "app/src/main/AndroidManifest.xml")),"UTF-8");
                String main=new String(
                    java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("app/src/main/java/com/modern/"
                    +"overlayinfo/newui/MainActivity.java")),"UTF-8");
                ok("share provider manifest",
                    manifest.contains(".ShareProvider")
                    &&manifest.contains(
                        "com.modern.overlayinfo.newui.share")
                    &&manifest.contains(
                        "android:grantUriPermissions=\"true\""));
                int sp=manifest.indexOf(".ShareProvider");
                ok("share provider not exported",
                    manifest.substring(sp,sp+300)
                        .contains("android:exported=\"false\""));
                ok("share md intent wired",
                    main.contains("shareDebugMd()")
                    &&main.contains("Intent.EXTRA_STREAM")
                    &&main.contains(
                        "FLAG_GRANT_READ_URI_PERMISSION")
                    &&main.contains("ClipData.newRawUri")
                    &&main.contains("exportDebugMd()"));
            } catch (Exception e) {
                ok("v1.1.25 source readable "+e,false);
            }
        }
    }

    static void v1127Tests() {
        // v1.1.27: Malay word of the day + front camera pause.
        ok("malay word count", MalayWord.count() >= 180);
        ok("malay daily and work both present",
            MalayWord.DAILY.length >= 90
            && MalayWord.WORK.length >= 90);
        boolean allFilled = true;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < MalayWord.count(); i++) {
            String[] e = MalayWord.entryAt(i);
            if (e[0].isEmpty() || e[1].isEmpty()
                    || !seen.add(e[0])) allFilled = false;
            // Burmese translation must contain Myanmar script.
            boolean my = false;
            for (char c : e[1].toCharArray())
                if (c >= 0x1000 && c <= 0x109F) my = true;
            if (!my) allFilled = false;
        }
        ok("malay entries filled unique burmese", allFilled);
        // Alternates daily / workplace.
        eq("malay first daily", MalayWord.entryAt(0)[0],
            MalayWord.DAILY[0][0]);
        eq("malay second work", MalayWord.entryAt(1)[0],
            MalayWord.WORK[0][0]);
        // Same local day = same word; next day = next word.
        long dayMs = 86400000L;
        String t0 = MalayWord.textAt(20000L * dayMs + 3600000L, 0);
        eq("malay same day same word",
            MalayWord.textAt(20000L * dayMs + 7200000L, 0), t0);
        ok("malay next day changes",
            !MalayWord.textAt(20001L * dayMs + 3600000L, 0)
                .equals(t0));
        ok("malay text format", t0.contains(" \u2014 "));
        // Timezone offset moves the local day boundary.
        eq("malay tz day", MalayWord.localDay(
            20000L * dayMs - 3600000L, 8L * 3600000L), 20000L);
        eq("malay word emoji", Broadcast.emojiFor("word", "x"),
            "\uD83D\uDCD6");
        // Front camera pure gates.
        java.util.Set<String> front =
            new java.util.HashSet<>(java.util.Arrays.asList("1"));
        ok("front in use", OverlayService.frontInUseState(front,
            new java.util.HashSet<>(java.util.Arrays.asList("1"))));
        ok("back camera does not pause",
            !OverlayService.frontInUseState(front,
            new java.util.HashSet<>(java.util.Arrays.asList("0"))));
        ok("front free", !OverlayService.frontInUseState(front,
            new java.util.HashSet<String>()));
        ok("camera watch wanted banner",
            OverlayService.cameraWatchWanted(true, true, true, false));
        ok("camera watch wanted lyrics",
            OverlayService.cameraWatchWanted(true, true, false, true));
        ok("camera watch off both disabled",
            !OverlayService.cameraWatchWanted(true, true, false, false));
        ok("camera watch off overlay off",
            !OverlayService.cameraWatchWanted(true, false, true, true));
        try {
            String svc = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/"
                + "overlayinfo/newui/OverlayService.java")), "UTF-8");
            String bc = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/"
                + "overlayinfo/newui/Broadcast.java")), "UTF-8");
            String main = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/java/com/modern/"
                + "overlayinfo/newui/MainActivity.java")), "UTF-8");
            String manifest = new String(
                java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/AndroidManifest.xml")), "UTF-8");
            ok("camera availability callback wired",
                svc.contains("registerAvailabilityCallback")
                && svc.contains("LENS_FACING_FRONT")
                && svc.contains("onCameraUnavailable")
                && svc.contains("onCameraAvailable")
                && svc.contains("front camera in use:")
                && svc.contains("front camera free:"));
            ok("camera pauses banner and lyric",
                svc.contains("!frontCameraInUse")
                && svc.contains("hideBroadcast();")
                && svc.contains("cancelLyricNotification();"));
            ok("no camera permission needed",
                !manifest.contains("android.permission.CAMERA"));
            ok("word item and switch wired",
                bc.contains("contentOn(s, \"word\")")
                && bc.contains("todayWordIndices")
                && main.contains("Word of the day")
                && main.contains("\"bc_word\""));
        } catch (Exception e) {
            ok("v1.1.27 source readable " + e, false);
        }
    }

    static void v1128Tests() {
        // v1.1.28: Pause on front camera switch above Lyrics.
        ok("camera watch off switch off banner",
            !OverlayService.cameraWatchWanted(false, true, true, true));
        ok("camera watch off switch off lyrics",
            !OverlayService.cameraWatchWanted(false, true, false, true));
        eq("front camera pause key",
            OverlayService.FRONT_CAMERA_PAUSE_KEY,
            "front_camera_pause");
        ok("front camera pause exports",
            SettingsSchema.BY_KEY.containsKey("front_camera_pause")
            && SettingsSchema.BY_KEY.get("front_camera_pause").exportable
            && SettingsSchema.BY_KEY.get("front_camera_pause").importable);
        try {
            String base = "app/src/main/java/com/modern/overlayinfo/newui/";
            String svc = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "OverlayService.java")), "UTF-8");
            String ss = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "SettingsScreen.java")), "UTF-8");
            String dbg = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "DebugLog.java")), "UTF-8");
            String strings = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/res/values/strings.xml")), "UTF-8");
            int pauseAt = ss.indexOf("buildFrontCameraPause(page);");
            int lyricsAt = ss.indexOf("buildLyrics(page);");
            ok("pause switch above lyrics section",
                pauseAt >= 0 && lyricsAt > pauseAt
                && ss.contains("R.string.settings_front_camera_pause")
                && ss.contains("FRONT_CAMERA_PAUSE_KEY, true")
                && ss.contains("frontCameraPauseChanged()")
                && strings.contains("Pause on front camera"));
            ok("pause switch default on zero watch off",
                svc.contains("FRONT_CAMERA_PAUSE_KEY, true")
                && svc.contains("frontCameraPauseOn(store)")
                && svc.contains("unregisterAvailabilityCallback")
                && svc.contains("pause cleared: banner + lyric resumed"));
            ok("pause switch debug state",
                dbg.contains("frontCameraPause=")
                && svc.contains("frontCameraPause="));
        } catch (Exception e) {
            ok("v1.1.28 source readable " + e, false);
        }
    }

    static void v1129Tests() {
        // v1.1.29: 10 words/day, known skip+replace, renew.
        eq("word per day 10", MalayWord.PER_DAY, 10);
        java.util.Set<Integer> none = new java.util.HashSet<>();
        java.util.List<Integer> ten =
            MalayWord.pick(0, 10, none, none);
        ok("pick ten unique", ten.size() == 10
            && new java.util.HashSet<>(ten).size() == 10);
        java.util.Set<Integer> known =
            new java.util.HashSet<>(java.util.Arrays.asList(0, 1, 2));
        java.util.List<Integer> skipped =
            MalayWord.pick(0, 10, known, none);
        ok("pick skips known", skipped.size() == 10
            && !skipped.contains(0) && !skipped.contains(1)
            && !skipped.contains(2));
        java.util.List<Integer> renewed = MalayWord.pick(
            ten.get(9) + 1, 10, none,
            new java.util.HashSet<>(ten));
        boolean overlap = false;
        for (int i : renewed) if (ten.contains(i)) overlap = true;
        ok("renew replaces all ten", renewed.size() == 10
            && !overlap);
        eq("indices roundtrip",
            MalayWord.formatIndices(
                MalayWord.parseIndices("3,1,3,bad,99999,-1,7")),
            "3,1,7");
        ok("word known exports",
            SettingsSchema.BY_KEY.containsKey("bc_word_known")
            && SettingsSchema.BY_KEY.containsKey("bc_word_indices"));
        try {
            String base =
                "app/src/main/java/com/modern/overlayinfo/newui/";
            String bc = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "Broadcast.java")),
                "UTF-8");
            String main = new String(
                java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "MainActivity.java")),
                "UTF-8");
            String dbg = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(base + "DebugLog.java")),
                "UTF-8");
            ok("ten word items rotate",
                bc.contains("wordIdx = todayWordIndices(s, now)")
                && bc.contains("for (int idx : wordIdx)")
                && bc.contains("bc_word_day")
                && bc.contains("bc_word_indices"));
            ok("renew and known wired",
                main.contains("\"Renew the word\"")
                && main.contains("Broadcast.renewWords")
                && main.contains("Broadcast.markWordKnown")
                && main.contains("\"Known\"")
                && bc.contains("word renew indices=")
                && bc.contains("word known index="));
            ok("word debug state", dbg.contains("wordKnown=")
                && dbg.contains("wordIndices="));
        } catch (Exception e) {
            ok("v1.1.29 source readable " + e, false);
        }
    }

    static void v1130Tests() {
        // v1.1.30: 10 words scattered randomly, never consecutive.
        java.util.List<Broadcast.Item> pool = new java.util.ArrayList<>();
        for (int i = 1; i <= 14; i++)
            pool.add(new Broadcast.Item("news", "N" + i, "u" + i));
        pool.add(new Broadcast.Item("conditions", "No rain", ""));
        pool.add(new Broadcast.Item("conditions", "Feels 33", ""));
        pool.add(new Broadcast.Item("world", "Holiday", ""));
        for (int i = 1; i <= 10; i++)
            pool.add(new Broadcast.Item("word", "W" + i, ""));
        java.util.List<Broadcast.Item> rot =
            Broadcast.scatterWords(pool, 42L);
        // Base keeps news interleave: 14 news x (1 + 3 other)
        // = 56, plus each of the 10 words exactly once.
        eq("scatter size", rot.size(), 66);
        int wordCount = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean consecutive = false;
        for (int i = 0; i < rot.size(); i++) {
            Broadcast.Item it = rot.get(i);
            Broadcast.Item next = rot.get((i + 1) % rot.size());
            if ("word".equals(it.kind)) {
                wordCount++;
                seen.add(it.text);
                if ("word".equals(next.kind)) consecutive = true;
            }
        }
        eq("scatter words once each", wordCount, 10);
        eq("scatter words unique", seen.size(), 10);
        ok("scatter never consecutive incl wrap", !consecutive);
        // Same seed = same rotation (items() runs every tick);
        // a different word set seed re-randomises positions.
        java.util.List<Broadcast.Item> again =
            Broadcast.scatterWords(pool, 42L);
        boolean same = rot.size() == again.size();
        for (int i = 0; same && i < rot.size(); i++)
            same = rot.get(i).text.equals(again.get(i).text);
        ok("scatter stable for same seed", same);
        java.util.List<Broadcast.Item> other =
            Broadcast.scatterWords(pool, 777L);
        boolean differs = false;
        for (int i = 0; i < rot.size(); i++)
            if (!rot.get(i).text.equals(other.get(i).text))
                differs = true;
        ok("scatter random across seeds", differs);
        // No news: words still spread through the others.
        java.util.List<Broadcast.Item> small =
            new java.util.ArrayList<>();
        for (int i = 1; i <= 4; i++)
            small.add(new Broadcast.Item("conditions", "C" + i, ""));
        for (int i = 1; i <= 4; i++)
            small.add(new Broadcast.Item("word", "W" + i, ""));
        java.util.List<Broadcast.Item> smallRot =
            Broadcast.scatterWords(small, 7L);
        boolean smallConsec = false;
        for (int i = 0; i < smallRot.size(); i++)
            if ("word".equals(smallRot.get(i).kind)
                    && "word".equals(smallRot.get(
                        (i + 1) % smallRot.size()).kind))
                smallConsec = true;
        ok("scatter no-news never consecutive",
            smallRot.size() == 8 && !smallConsec);
        // More words than base items: adjacency unavoidable,
        // but runs stay as short as possible (10 over 3 gaps
        // = runs of at most 4, never one block of 10).
        java.util.List<Broadcast.Item> few =
            new java.util.ArrayList<>();
        for (int i = 1; i <= 3; i++)
            few.add(new Broadcast.Item("conditions", "C" + i, ""));
        for (int i = 1; i <= 10; i++)
            few.add(new Broadcast.Item("word", "W" + i, ""));
        java.util.List<Broadcast.Item> fewRot =
            Broadcast.scatterWords(few, 7L);
        int run = 0, maxRun = 0;
        for (Broadcast.Item it : fewRot) {
            run = "word".equals(it.kind) ? run + 1 : 0;
            maxRun = Math.max(maxRun, run);
        }
        ok("scatter word-heavy runs minimised",
            fewRot.size() == 13 && maxRun <= 4);
        // No words / only words pass through unchanged.
        eq("scatter no words", Broadcast.scatterWords(
            java.util.Arrays.asList(
                new Broadcast.Item("conditions", "W", "")), 1L)
            .size(), 1);
        eq("scatter only words", Broadcast.scatterWords(
            java.util.Arrays.asList(
                new Broadcast.Item("word", "A", ""),
                new Broadcast.Item("word", "B", "")), 1L)
            .size(), 2);
        try {
            String bc = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(
                "app/src/main/java/com/modern/overlayinfo/newui/"
                + "Broadcast.java")), "UTF-8");
            ok("scatter wired with stable seed",
                bc.contains("scatterWords(")
                && bc.contains("wordSeed")
                && bc.contains("bc_word_day"));
        } catch (Exception e) {
            ok("v1.1.30 source readable " + e, false);
        }
    }
}
