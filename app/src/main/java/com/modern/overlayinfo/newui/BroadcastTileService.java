package com.modern.overlayinfo.newui;

import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: Broadcast Feed master ON/OFF (v1.10.0).
 *  Synced with the Settings switch both ways (ACTIVE_TILE meta-data
 *  + synchronous commit + re-read on listening, v1.9.2 lesson).
 *  OFF stops all broadcast fetch/rotate work. */
public class BroadcastTileService extends TileService {
    @Override public void onTileAdded() { super.onTileAdded(); update(); }
    @Override public void onStartListening() {
        super.onStartListening();
        update();
    }
    @Override public void onClick() {
        Store store = new Store(this);
        boolean on = !Broadcast.masterOn(store);
        Broadcast.setMasterOn(this, store, on);
        if (on && store.overlayOn() && Settings.canDrawOverlays(this))
            OverlayService.start(this, false);
        update();
    }
    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = Broadcast.masterOn(new Store(this));
        t.setLabel("Broadcast \u00b7 New UI");
        if (Build.VERSION.SDK_INT >= 29)
            t.setSubtitle(on ? "On" : "Off \u00B7 no fetch");
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
    static void requestUpdate(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            TileService.requestListeningState(app, new ComponentName(
                    app.getPackageName(),
                    "com.modern.overlayinfo.newui.BroadcastTileService"));
        } catch (Throwable t) {
            DebugLog.error("broadcast tile requestUpdate", t);
        }
    }
}
