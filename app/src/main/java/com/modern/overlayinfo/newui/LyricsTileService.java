package com.modern.overlayinfo.newui;

import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: Lyrics master ON/OFF (v1.8.1).
 *  OFF stops every lyric service (media sessions, network, fast
 *  tick, cache work, lyric notification); other overlay labels
 *  keep working. Synced with the Settings master switch both
 *  ways (v1.9.2: ACTIVE_TILE meta-data in the manifest is what
 *  makes requestListeningState() honoured by SystemUI; the
 *  master value is committed before the refresh request, and
 *  onStartListening/onTileAdded always re-read it). */
public class LyricsTileService extends TileService {
    @Override public void onTileAdded() { super.onTileAdded(); update(); }
    @Override public void onStartListening() {
        super.onStartListening();
        update(); // always re-read master state when panel opens
    }
    @Override public void onClick() {
        Store store = new Store(this);
        boolean on = !Lyrics.masterOn(store);
        Lyrics.setMasterOn(this, store, on);
        if (on && store.overlayOn() && Settings.canDrawOverlays(this))
            OverlayService.start(this, false);
        update();
    }
    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = Lyrics.masterOn(new Store(this));
        t.setLabel("Lyrics \u00b7 New UI");
        if (Build.VERSION.SDK_INT >= 29)
            t.setSubtitle(on ? "On" : "Off \u00b7 no battery use");
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
    /** Ask SystemUI to refresh the tile after the Settings switch
     *  changes the same master state. Explicit package+class
     *  component on the application context; requires the
     *  ACTIVE_TILE meta-data declared in the manifest. */
    static void requestUpdate(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            TileService.requestListeningState(app, new ComponentName(
                    app.getPackageName(),
                    "com.modern.overlayinfo.newui.LyricsTileService"));
        } catch (Throwable t) {
            DebugLog.error("lyrics tile requestUpdate", t);
        }
    }
}
