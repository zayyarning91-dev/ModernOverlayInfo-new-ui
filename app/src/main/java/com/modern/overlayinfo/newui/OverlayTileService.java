package com.modern.overlayinfo.newui;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.*;

/** Quick Settings tile: tap toggles overlay, subtitle shows current
 *  mode. Synced with Home/Modes switches both ways (v1.9.3):
 *  state is committed before the service start/stop, in-app
 *  changes call requestUpdate() (ACTIVE_TILE meta-data makes
 *  SystemUI honour it), and onStartListening/onTileAdded always
 *  re-read the committed value. */
public class OverlayTileService extends TileService {
    @Override public void onTileAdded() { super.onTileAdded(); update(); }
    @Override public void onStartListening() {
        super.onStartListening(); update();
    }
    @Override public void onClick() {
        Store store = new Store(this);
        boolean on = !store.overlayOn();
        if (!Settings.canDrawOverlays(this)) {
            // Never show ON/ACTIVE without the overlay permission
            // (same gate as Home/Modes): commit OFF so switch, tile
            // and windows agree, remove labels (charge-only may
            // still run), then open the permission screen.
            store.setOverlayOnCommit(false);
            Battery b = new Battery(this);
            if (OverlayService.shouldRunChargeOnly(store, b))
                OverlayService.start(this, true);
            else OverlayService.stop(this);
            openOverlayPermission();
            update();
            return;
        }
        store.setOverlayOnCommit(on);
        if (on) OverlayService.start(this, false);
        else {
            Battery b = new Battery(this);
            if (OverlayService.shouldRunChargeOnly(store, b))
                OverlayService.start(this, true);
            else OverlayService.stop(this);
        }
        update();
    }
    private void openOverlayPermission() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_UPDATE_CURRENT
                                | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(i);
            }
        } catch (Throwable ignored) { /* tile stays INACTIVE either way */ }
    }
    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        Store store = new Store(this);
        t.setLabel("Overlay \u00b7 New UI");
        if (Build.VERSION.SDK_INT >= 29) {
            boolean on = store.overlayOn();
            t.setSubtitle(on && !Settings.canDrawOverlays(this)
                    ? "Permission needed"
                    : store.currentMode().name + " mode"
                            + (on ? "" : " \u00b7 Off"));
        }
        // ACTIVE only when the overlay can actually draw.
        t.setState(store.overlayOn() && Settings.canDrawOverlays(this)
                ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
    /** Ask SystemUI to refresh the tile after Home/Modes/import
     *  changes the same overlay state. Explicit package+class
     *  component on the application context; requires the
     *  ACTIVE_TILE meta-data declared in the manifest. */
    static void requestUpdate(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            TileService.requestListeningState(app, new ComponentName(
                    app.getPackageName(),
                    "com.modern.overlayinfo.newui.OverlayTileService"));
        } catch (Throwable t) {
            DebugLog.error("overlay tile requestUpdate", t);
        }
    }
}
