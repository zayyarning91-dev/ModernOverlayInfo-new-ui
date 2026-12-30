package com.modern.overlayinfo.newui;

import android.content.*;
import android.provider.Settings;

/** Boot + power-connected entry points (charge-only service when overlay is off). */
public class Receivers {
    public static class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            Store store = new Store(c);
            Battery b = new Battery(c);
            if (store.getBool("start_boot", true) && store.overlayOn()
                    && Settings.canDrawOverlays(c)) {
                OverlayService.start(c, false);
            } else if (OverlayService.shouldRunChargeOnly(store, b)) {
                OverlayService.start(c, true);
            }
        }
    }
    public static class Charge extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            Store store = new Store(c);
            if (Intent.ACTION_POWER_CONNECTED.equals(i.getAction())) {
                if (store.overlayOn() && Settings.canDrawOverlays(c)) OverlayService.start(c, false);
                else if (OverlayService.shouldRunChargeOnly(store, new Battery(c)))
                    OverlayService.start(c, true);
            }
        }
    }
}
