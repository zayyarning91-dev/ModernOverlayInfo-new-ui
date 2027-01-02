package com.modern.overlayinfo.newui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Settings screen (New UI redesign, Phase 1 section 4).
 *
 * Extracted from MainActivity, which stays host/navigation and
 * implements {@link Host} for activity-result flows (export /
 * import / ringtone picker), service reconciliation, permission
 * requests and sub-page navigation. No static Activity/View
 * references: every view ref below is instance state, cleared by
 * {@link #dispose()} when the page is released, and live updates
 * change text/toggles in place (never a page rebuild, scroll and
 * focus survive).
 *
 * Section order: Access &amp; permissions, Behaviour, Alerts,
 * Quick Settings tiles, Lyrics, Broadcast Feed, Battery &amp;
 * data, About, Reset last. The dead qs_tile switch and the
 * per-mode Draggable row are gone from here (qs_tile stays in the
 * export schema; Draggable moves to Overlay Position &amp; style).
 * There is no overlay master switch in Settings.
 */
final class SettingsScreen implements GameApps.Host {

    /** Callbacks into the host Activity. */
    interface Host {
        Context context();
        Store store();
        String appVersionName();
        void toast(String message);
        void showSubPage(String name);
        void reconcileService();
        void requestNotifications();
        boolean notificationsGranted();
        void requestBroadcastPermissions();
        void requestAddQsTile(boolean lyricsTile);
        void requestAddBroadcastTile();
        void setShizukuMaster(boolean on);
        void setRootMaster(boolean on);
        void shizukuTap();
        void requestRootAccess();
        void showPreciseDiagnostics();
        void openSettingsIntent(Intent intent, String failMessage);
        boolean hasUsageAccess();
        boolean isBatteryUnrestricted();
        void exportSettings();
        void importSettings();
        void chooseAlertSound();
        void previewAlertSound();
        void onPreviewInvalidated();
        void resetAllSettings();
        String memoryBreakdown();
        void applyDialogBars(AlertDialog dialog);
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private boolean disposed = false;

    // Live refs (updated in place; nulled by dispose()).
    private TextView shizukuStatus, rootStatus, preciseDiagSub;
    private Theme.ToggleView shizukuToggle, rootToggle;
    private TextView overlayStatus, usageStatus, notificationsStatus;
    private TextView batteryStatus, notifAccessStatus, locCalStatus;
    private View overlayRow, usageRow, notificationsRow, batteryRow;
    private View notifAccessRow, locCalRow;
    private TextView lyricsEntrySub, broadcastEntrySub;
    private Theme.ToggleView lyricsMasterToggle, broadcastMasterToggle;
    private TextView lyricsMasterSub, broadcastMasterSub;
    private TextView alertSoundName, designCapacitySub, gameAppsSub;
    private GameApps gameAppsPicker;

    SettingsScreen(Host host) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
    }

    void dispose() {
        disposed = true;
        shizukuStatus = rootStatus = preciseDiagSub = null;
        shizukuToggle = rootToggle = null;
        overlayStatus = usageStatus = notificationsStatus = null;
        batteryStatus = notifAccessStatus = locCalStatus = null;
        overlayRow = usageRow = notificationsRow = batteryRow = null;
        notifAccessRow = locCalRow = null;
        lyricsEntrySub = broadcastEntrySub = null;
        lyricsMasterToggle = broadcastMasterToggle = null;
        lyricsMasterSub = broadcastMasterSub = null;
        alertSoundName = designCapacitySub = gameAppsSub = null;
        if (gameAppsPicker != null) {
            gameAppsPicker.dispose();
            gameAppsPicker = null;
        }
    }

    // ---- GameApps.Host ----
    public Context context() { return ctx; }
    public Store store() { return store; }
    public void applyDialogBars(AlertDialog dialog) {
        host.applyDialogBars(dialog);
    }
    public void onGameAppsChanged() {
        if (gameAppsSub != null)
            gameAppsSub.setText(gameAppsStatusText());
    }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }

    // ================= build =================

    void build(LinearLayout page) {
        LinearLayout titleRow = Theme.row(ctx);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Theme.text(ctx, str(R.string.settings_title),
                20, Theme.TEXT, true), Theme.lpW(ctx, 1));
        TextView verPill = Theme.text(ctx,
                str(R.string.settings_version, host.appVersionName()),
                12, Theme.SUB, false);
        verPill.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        verPill.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 4),
                Theme.dp(ctx, 10), Theme.dp(ctx, 4));
        titleRow.addView(verPill);
        Theme.margins(titleRow, ctx, 0, 0, 0, 10);
        page.addView(titleRow);

        buildAccess(page);
        buildBehaviour(page);
        buildAlerts(page);
        buildQsTiles(page);
        buildFrontCameraPause(page);
        buildLyrics(page);
        buildBroadcast(page);
        buildBatteryData(page);
        buildAbout(page);
    }

    private void buildAccess(LinearLayout page) {
        page.addView(sectionHead(R.string.settings_section_access));
        LinearLayout access = card(page);
        access.addView(accessSwitchRow(false)); // Root, one row
        access.addView(divider());
        access.addView(accessSwitchRow(true));  // Shizuku
        access.addView(divider());
        View precise = accessRow("refresh",
                R.string.settings_precise_test,
                Precise.diagnostics(store), v -> {
                    if (!Precise.available(store)) {
                        host.toast(!store.shizukuEnabled()
                                && !store.rootEnabled()
                                ? str(R.string.settings_precise_off_toast)
                                : str(R.string.settings_precise_grant_toast));
                        return;
                    }
                    host.showPreciseDiagnostics();
                });
        preciseDiagSub = rowSub(precise);
        access.addView(precise);
        access.addView(divider());
        overlayRow = accessRow("tag", R.string.settings_overlay_permission,
                overlayStatusText(), v -> host.openSettingsIntent(
                        new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + ctx.getPackageName())),
                        str(R.string.settings_overlay_permission_fail)));
        overlayStatus = rowSub(overlayRow);
        access.addView(overlayRow);
        access.addView(divider());
        // Root/Shizuku/Precise/Overlay stay visible above; Usage
        // Access..Location + Calendar collapse to ONE line.
        LinearLayout morePerms = Theme.col(ctx);
        usageRow = accessRow("sliders", R.string.settings_usage_access,
                host.hasUsageAccess() ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant),
                v -> host.openSettingsIntent(
                        new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                        str(R.string.settings_usage_access_fail)));
        usageStatus = rowSub(usageRow);
        morePerms.addView(usageRow);
        morePerms.addView(divider());
        notificationsRow = accessRow("bell",
                R.string.settings_notifications,
                host.notificationsGranted() ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant),
                v -> host.requestNotifications());
        notificationsStatus = rowSub(notificationsRow);
        morePerms.addView(notificationsRow);
        morePerms.addView(divider());
        batteryRow = accessRow("battery",
                R.string.settings_battery_unrestricted,
                host.isBatteryUnrestricted() ? str(R.string.settings_granted)
                        : str(R.string.settings_battery_tap_to_check),
                v -> {
                    try {
                        ctx.startActivity(new Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + ctx.getPackageName())));
                    } catch (Exception e) {
                        host.openSettingsIntent(new Intent(
                                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                str(R.string.settings_battery_fail));
                    }
                });
        batteryStatus = rowSub(batteryRow);
        morePerms.addView(batteryRow);
        morePerms.addView(divider());
        notifAccessRow = accessRow("music",
                R.string.settings_notification_access,
                notifAccessStatusText(),
                v -> host.openSettingsIntent(new Intent(
                        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                        str(R.string.settings_notification_access_fail)));
        notifAccessStatus = rowSub(notifAccessRow);
        morePerms.addView(notifAccessRow);
        morePerms.addView(divider());
        locCalRow = accessRow("target",
                R.string.settings_location_calendar,
                locCalStatusText(),
                v -> host.requestBroadcastPermissions());
        locCalStatus = rowSub(locCalRow);
        morePerms.addView(locCalRow);
        addExpandableGroup(access, "check",
                R.string.settings_more_permissions, morePerms, false);
    }

    private void buildBehaviour(LinearLayout page) {
        // Behaviour collapsed to ONE line; tap to expand.
        LinearLayout behaviour = detailCard();
        behaviour.addView(switchRow("power", R.string.settings_start_on_boot,
                R.string.settings_start_on_boot_sub, "start_boot", true, null));
        behaviour.addView(divider());
        behaviour.addView(switchRow("bell",
                R.string.settings_charging_notification,
                R.string.settings_charging_notification_sub,
                "charging_notification", true, () -> {
                    if (store.getBool("charging_notification", true))
                        host.requestNotifications(); // explicit enable only
                    host.reconcileService();
                    OverlayService.refreshNow();
                }));
        behaviour.addView(divider());
        behaviour.addView(switchRow("refresh",
                R.string.settings_combine_traffic,
                R.string.settings_combine_traffic_sub,
                "combine_traffic", false, () -> {
                    OverlayService.refreshNow();
                    host.onPreviewInvalidated();
                }));
        behaviour.addView(divider());
        behaviour.addView(timeFormatRow());
        behaviour.addView(divider());
        behaviour.addView(switchRow("sliders", R.string.settings_auto_mode,
                R.string.settings_auto_mode_sub, "auto_mode", true, () -> {
                    store.clearAutoOverride();
                    if (store.autoMode()) OverlayService.autoCheckNow();
                    else OverlayService.refreshNow();
                }));
        behaviour.addView(divider());
        behaviour.addView(switchRow("image", R.string.settings_burn_in,
                R.string.settings_burn_in_sub, "burn_in", false,
                () -> OverlayService.refreshNow()));
        behaviour.addView(divider());
        behaviour.addView(gameAppsRow());
        addExpandableGroup(page, "sliders",
                R.string.settings_section_behaviour, behaviour, true);
        // No Overlay master ON/OFF row in Settings (owner rule):
        // Home switch, Modes toggle and QS tile remain.
    }

    private void buildQsTiles(LinearLayout page) {
        // Quick Settings tiles collapsed to ONE line; tap to expand.
        LinearLayout tiles = detailCard();
        String sub = str(Build.VERSION.SDK_INT >= 33
                ? R.string.settings_tile_ask_android
                : R.string.settings_tile_manual);
        tiles.addView(accessRow("grid", R.string.settings_add_overlay_tile,
                sub, v -> host.requestAddQsTile(false)));
        tiles.addView(divider());
        tiles.addView(accessRow("music", R.string.settings_add_lyrics_tile,
                sub, v -> host.requestAddQsTile(true)));
        tiles.addView(divider());
        tiles.addView(accessRow("bell",
                R.string.settings_add_broadcast_tile,
                sub, v -> host.requestAddBroadcastTile()));
        addExpandableGroup(page, "grid",
                R.string.settings_section_qs_tiles, tiles, true);
    }

    /** Pause on front camera switch, directly above the Lyrics
     *  section (owner-marked spot). Default ON; OFF unregisters
     *  the camera watch entirely (zero work) and resumes. */
    private void buildFrontCameraPause(LinearLayout page) {
        LinearLayout card = card(page);
        card.addView(switchRow("target",
                R.string.settings_front_camera_pause,
                R.string.settings_front_camera_pause_sub,
                OverlayService.FRONT_CAMERA_PAUSE_KEY, true,
                () -> OverlayService.frontCameraPauseChanged()));
    }

    private void buildLyrics(LinearLayout page) {
        page.addView(sectionHead(R.string.settings_section_lyrics));
        LinearLayout lyrics = card(page);
        lyrics.addView(lyricsMasterRow());
        lyrics.addView(divider());
        View entry = accessRow("music", R.string.settings_lyrics_providers,
                lyricsEntryStatusText(), v -> host.showSubPage("lyrics"));
        lyricsEntrySub = rowSub(entry);
        lyrics.addView(entry);
    }

    private void buildBroadcast(LinearLayout page) {
        page.addView(sectionHead(R.string.settings_section_broadcast));
        LinearLayout broadcast = card(page);
        broadcast.addView(broadcastMasterRow());
        broadcast.addView(divider());
        View entry = accessRow("bell", R.string.settings_section_broadcast,
                broadcastEntryStatusText(),
                v -> host.showSubPage("broadcast"));
        broadcastEntrySub = rowSub(entry);
        broadcast.addView(entry);
    }

    private void buildBatteryData(LinearLayout page) {
        // Battery & data collapsed to ONE line; Debug mode stays
        // OUTSIDE the group, as its own separate row below.
        LinearLayout data = detailCard();
        data.addView(designCapacityRow());
        data.addView(divider());
        data.addView(accessRow("up", R.string.settings_export,
                str(R.string.settings_export_sub),
                v -> host.exportSettings()));
        data.addView(divider());
        data.addView(accessRow("down", R.string.settings_import,
                str(R.string.settings_import_sub),
                v -> host.importSettings()));
        data.addView(divider());
        data.addView(appMemoryRow());
        addExpandableGroup(page, "battery",
                R.string.settings_section_battery_data, data, true);
        LinearLayout debugCard = card(page);
        debugCard.addView(accessRow("tag", R.string.settings_debug_mode,
                str(R.string.settings_debug_mode_sub),
                v -> host.showSubPage("debug")));
    }

    private void buildAbout(LinearLayout page) {
        page.addView(sectionHead(R.string.settings_section_about));
        LinearLayout about = card(page);
        about.addView(accessRow("gear", R.string.settings_app_version,
                str(R.string.settings_version, host.appVersionName()),
                v -> host.showSubPage("whatsnew")));
        // Reset last, visually separated from About, with an
        // Export-first option in the confirm dialog.
        LinearLayout resetCard = Theme.col(ctx);
        resetCard.setBackground(Theme.panel(ctx, Theme.ERROR_BG, 20, 0));
        resetCard.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 9),
                Theme.dp(ctx, 12), Theme.dp(ctx, 9));
        LinearLayout.LayoutParams rlp = Theme.full();
        rlp.setMargins(0, Theme.dp(ctx, 16), 0, Theme.dp(ctx, 9));
        View reset = accessRow("refresh", R.string.settings_reset_all,
                str(R.string.settings_reset_all_sub), v -> confirmReset());
        resetCard.addView(reset);
        page.addView(resetCard, rlp);
    }

    private void confirmReset() {
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.settings_reset_title))
                .setMessage(str(R.string.settings_reset_message))
                .setPositiveButton(str(R.string.settings_reset_confirm),
                        (d, w) -> host.resetAllSettings())
                .setNeutralButton(str(R.string.settings_reset_export_first),
                        (d, w) -> host.exportSettings())
                .setNegativeButton(str(R.string.settings_cancel), null)
                .show();
    }

    // ================= status text =================

    private String overlayStatusText() {
        return Settings.canDrawOverlays(ctx)
                ? str(R.string.settings_overlay_granted_sub)
                : str(R.string.settings_tap_to_grant);
    }

    private String notifAccessStatusText() {
        return Lyrics.hasNotificationAccess(ctx)
                ? str(R.string.settings_notification_access_granted_sub)
                : str(R.string.settings_notification_access_sub);
    }

    private String locCalStatusText() {
        return str(R.string.settings_location_calendar_sub,
                str(R.string.settings_location),
                Broadcast.hasLocationPermission(ctx)
                        ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant),
                str(R.string.settings_calendar),
                Broadcast.hasCalendarPermission(ctx)
                        ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant));
    }

    private String lyricsEntryStatusText() {
        return Lyrics.hasNotificationAccess(ctx)
                ? str(R.string.settings_lyrics_providers_sub)
                : str(R.string.settings_lyrics_providers_no_access_sub);
    }

    private String broadcastEntryStatusText() {
        return Broadcast.masterOn(store)
                ? str(R.string.settings_broadcast_entry_sub)
                : str(R.string.settings_broadcast_entry_off_sub);
    }

    // ================= live refresh (in place) =================

    /** Root/Shizuku switch + status subtitles, in place. */
    void refreshAccessLive() {
        if (disposed) return;
        if (shizukuStatus != null)
            setTextIfChanged(shizukuStatus, str(
                    R.string.settings_shizuku_sub,
                    ShizukuHelper.statusText(ctx, store)));
        if (shizukuToggle != null
                && shizukuToggle.isChecked() != store.shizukuEnabled())
            shizukuToggle.setChecked(store.shizukuEnabled(), false);
        if (rootStatus != null)
            setTextIfChanged(rootStatus, RootHelper.usable(store)
                    ? str(R.string.settings_root_granted_sub)
                    : str(R.string.settings_root_status_sub,
                            RootHelper.statusText(store)));
        if (rootToggle != null
                && rootToggle.isChecked() != store.rootEnabled())
            rootToggle.setChecked(store.rootEnabled(), false);
    }

    /** Precise diagnostics subtitle + access rows, in place.
     *  (The old path wrote to dead tile() views, so the test-row
     *  subtitle never refreshed; this one is wired to the row.) */
    void refreshShizukuLive() {
        if (disposed) return;
        if (preciseDiagSub != null)
            setTextIfChanged(preciseDiagSub, Precise.diagnostics(store));
        refreshAccessLive();
    }

    /** Permission statuses after returning from system settings or
     *  a permission dialog: text + TalkBack description in place,
     *  no page rebuild, scroll preserved. */
    void refreshPermissionStatuses() {
        if (disposed) return;
        refreshAccessLive();
        setStatus(overlayRow, overlayStatus,
                R.string.settings_overlay_permission, overlayStatusText());
        setStatus(usageRow, usageStatus, R.string.settings_usage_access,
                host.hasUsageAccess() ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant));
        setStatus(notificationsRow, notificationsStatus,
                R.string.settings_notifications,
                host.notificationsGranted() ? str(R.string.settings_granted)
                        : str(R.string.settings_tap_to_grant));
        setStatus(batteryRow, batteryStatus,
                R.string.settings_battery_unrestricted,
                host.isBatteryUnrestricted() ? str(R.string.settings_granted)
                        : str(R.string.settings_battery_tap_to_check));
        setStatus(notifAccessRow, notifAccessStatus,
                R.string.settings_notification_access,
                notifAccessStatusText());
        setStatus(locCalRow, locCalStatus,
                R.string.settings_location_calendar, locCalStatusText());
        if (lyricsEntrySub != null)
            setTextIfChanged(lyricsEntrySub, lyricsEntryStatusText());
        if (broadcastEntrySub != null)
            setTextIfChanged(broadcastEntrySub, broadcastEntryStatusText());
        refreshLyricsMaster();
        refreshBroadcastMaster();
    }

    private void setStatus(View row, TextView sub, int labelRes,
                           String status) {
        if (sub != null) setTextIfChanged(sub, status);
        if (row != null)
            row.setContentDescription(str(labelRes) + ", " + status);
    }

    private static void setTextIfChanged(TextView v, String text) {
        if (!text.equals(String.valueOf(v.getText()))) v.setText(text);
    }

    void refreshLyricsMaster() {
        if (disposed || lyricsMasterToggle == null) return;
        boolean on = Lyrics.masterOn(store);
        lyricsMasterToggle.setChecked(on); // no notify: no loop
        if (lyricsMasterSub != null)
            lyricsMasterSub.setText(str(on
                    ? R.string.settings_lyrics_on_sub
                    : R.string.settings_lyrics_off_sub));
    }

    void refreshBroadcastMaster() {
        if (disposed || broadcastMasterToggle == null) return;
        boolean on = Broadcast.masterOn(store);
        broadcastMasterToggle.setChecked(on);
        if (broadcastMasterSub != null)
            broadcastMasterSub.setText(str(on
                    ? R.string.settings_broadcast_on_sub
                    : R.string.settings_broadcast_off_sub));
        if (broadcastEntrySub != null)
            setTextIfChanged(broadcastEntrySub, broadcastEntryStatusText());
    }

    /** Alert-sound picker result: name in place, no rebuild. */
    void refreshAlertSoundName() {
        if (disposed || alertSoundName == null) return;
        alertSoundName.setText(store.getStr("alert_sound_name",
                str(R.string.settings_alert_sound_default)));
    }

    // ================= rows =================

    private TextView sectionHead(int resId) {
        TextView t = Theme.text(ctx, str(resId), 16, Theme.SUB, true);
        Theme.margins(t, ctx, 4, 12, 0, 8);
        return t;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = Theme.col(ctx);
        c.setBackground(Theme.panel(ctx, Theme.PANEL, 20, 0));
        c.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 8),
                Theme.dp(ctx, 12), Theme.dp(ctx, 8));
        LinearLayout.LayoutParams clp = Theme.full();
        clp.setMargins(0, 0, 0, Theme.dp(ctx, 9));
        parent.addView(c, clp);
        return c;
    }

    /** Card not yet attached (expandable-group detail). */
    private LinearLayout detailCard() {
        LinearLayout c = Theme.col(ctx);
        c.setBackground(Theme.panel(ctx, Theme.PANEL, 20, 0));
        c.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 8),
                Theme.dp(ctx, 12), Theme.dp(ctx, 8));
        return c;
    }

    /** ONE-line expandable group header (approved collapsed
     *  Settings image: icon badge + title + chevron, plum panel).
     *  Tap expands/collapses detail in place; no rebuild, scroll
     *  and live row refs inside detail keep working. Standalone
     *  groups get their own panel header + detail card; inline
     *  groups (inside the Access card) are a plain row. */
    private void addExpandableGroup(LinearLayout parent, String iconKind,
                                    int labelRes, LinearLayout detail,
                                    boolean standalone) {
        String label = str(labelRes);
        detail.setVisibility(View.GONE);
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        if (standalone) {
            head.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                    Theme.BORDER_SOFT));
            head.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 11),
                    Theme.dp(ctx, 13), Theme.dp(ctx, 11));
        } else {
            head.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        }
        head.addView(iconBadge(iconKind));
        TextView title = Theme.text(ctx, label, 15, Theme.TEXT, true);
        Theme.margins(title, ctx, 12, 0, 8, 0);
        head.addView(title, Theme.lpW(ctx, 1));
        final TextView chev = Theme.text(ctx, "\u203a", 20,
                Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(chev);
        head.setOnClickListener(v -> {
            boolean show = detail.getVisibility() != View.VISIBLE;
            detail.setVisibility(show ? View.VISIBLE : View.GONE);
            chev.setText(show ? "\u2304" : "\u203a");
            head.setContentDescription(label + (show
                    ? ", expanded" : ", collapsed"));
        });
        UiFactory.clickable(head, label + ", collapsed");
        head.setForeground(UiFactory.rippleFg(ctx, standalone ? 20 : 14));
        if (standalone) {
            LinearLayout.LayoutParams headLp = Theme.full();
            headLp.setMargins(0, Theme.dp(ctx, 14), 0, Theme.dp(ctx, 9));
            parent.addView(head, headLp);
            LinearLayout.LayoutParams detailLp = Theme.full();
            detailLp.setMargins(0, 0, 0, Theme.dp(ctx, 9));
            parent.addView(detail, detailLp);
        } else {
            parent.addView(head);
            parent.addView(detail);
        }
    }

    private View divider() {
        View d = new View(ctx);
        d.setBackgroundColor(Theme.BORDER_SOFT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, Theme.dp(ctx, 1)));
        lp.setMargins(Theme.dp(ctx, 52), Theme.dp(ctx, 2), 0,
                Theme.dp(ctx, 2));
        d.setLayoutParams(lp);
        d.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return d;
    }

    private FrameLayout iconBadge(String kind) {
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(Theme.panel(ctx, Theme.PANEL2, 12, 0));
        Theme.IconView icon = new Theme.IconView(ctx, kind, Theme.SUB);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        box.setLayoutParams(new LinearLayout.LayoutParams(
                Theme.dp(ctx, 40), Theme.dp(ctx, 40)));
        box.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return box;
    }

    /** Label + subtitle column. Both wrap (no single-line
     *  ellipsize) so font scale 2.0 never clips a control label. */
    private LinearLayout texts(String label, String sub) {
        LinearLayout col = Theme.col(ctx);
        Theme.margins(col, ctx, 12, 0, 8, 0);
        TextView lt = Theme.text(ctx, label, 14.5f, Theme.TEXT, false);
        col.addView(lt);
        if (sub != null) {
            TextView sv = Theme.text(ctx, sub, 12.5f, Theme.FAINT, false);
            Theme.margins(sv, ctx, 0, 2, 0, 0);
            col.addView(sv);
        }
        return col;
    }

    private LinearLayout rowBase(String iconKind, String label, String sub) {
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        r.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        r.addView(iconBadge(iconKind));
        r.addView(texts(label, sub), Theme.lpW(ctx, 1));
        return r;
    }

    /** Subtitle TextView of a row built by rowBase (child 1 =
     *  texts column, its child 1 = subtitle). */
    private static TextView rowSub(View row) {
        if (!(row instanceof LinearLayout)) return null;
        LinearLayout r = (LinearLayout) row;
        if (r.getChildCount() < 2
                || !(r.getChildAt(1) instanceof LinearLayout)) return null;
        LinearLayout col = (LinearLayout) r.getChildAt(1);
        return col.getChildCount() > 1
                && col.getChildAt(1) instanceof TextView
                ? (TextView) col.getChildAt(1) : null;
    }

    /** Status + one action row (chevron). */
    private View accessRow(String iconKind, int labelRes, String sub,
                           View.OnClickListener click) {
        String label = str(labelRes);
        LinearLayout r = rowBase(iconKind, label, sub);
        TextView chev = Theme.text(ctx, "›", 20, Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(chev, ctx, 8, 0, 2, 0);
        r.addView(chev);
        r.setOnClickListener(click);
        UiFactory.clickable(r, label + (sub == null || sub.isEmpty()
                ? "" : ", " + sub));
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    /** Generic switch row: whole row and switch both toggle,
     *  value applies instantly via the pref + after callback. */
    private View switchRow(String iconKind, int labelRes, int subRes,
                           String key, boolean def, Runnable after) {
        String label = str(labelRes);
        LinearLayout r = rowBase(iconKind, label, str(subRes));
        Theme.ToggleView sw = Theme.toggle(ctx, store.getBool(key, def));
        sw.setContentDescription(label);
        sw.setOnCheckedChangeListener((v, on) -> {
            store.putBool(key, on);
            if (after != null) after.run();
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, label);
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    /** Root / Shizuku: switch + grant state in ONE row. Row tap =
     *  grant/setup action; switch tap only toggles the master. */
    private View accessSwitchRow(boolean shizuku) {
        String label = str(shizuku ? R.string.settings_shizuku
                : R.string.settings_root_mode);
        LinearLayout r = rowBase(shizuku ? "spark" : "bolt", label, "");
        TextView sub = rowSub(r);
        Theme.ToggleView sw = Theme.toggle(ctx, shizuku
                ? store.shizukuEnabled() : store.rootEnabled());
        sw.setContentDescription(label);
        if (shizuku) {
            shizukuStatus = sub; shizukuToggle = sw;
            sw.setOnCheckedChangeListener((v, on) -> host.setShizukuMaster(on));
            r.setOnClickListener(v -> host.shizukuTap());
        } else {
            rootStatus = sub; rootToggle = sw;
            sw.setOnCheckedChangeListener((v, on) -> host.setRootMaster(on));
            r.setOnClickListener(v -> {
                if (!store.rootGrantedHint()) host.requestRootAccess();
                else showRootAccessDialog();
            });
        }
        r.addView(sw);
        UiFactory.clickable(r, label);
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        refreshAccessLive();
        return r;
    }

    /** Root explanation + re-request, folded into the Root row
     *  action (the old duplicate sub-card is gone). */
    private void showRootAccessDialog() {
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.settings_root_access_title))
                .setMessage(str(R.string.settings_root_access_note)
                        + "\n\n"
                        + str(R.string.settings_root_access_meanings))
                .setPositiveButton(
                        str(R.string.settings_request_root_again),
                        (d, w) -> host.requestRootAccess())
                .setNegativeButton(str(R.string.settings_close), null)
                .show();
    }

    /** Time format 24-hour switch, synced with the Time label
     *  sheet format select; seconds and am/pm case preserved. */
    private View timeFormatRow() {
        String label = str(R.string.settings_time_format_24h);
        LinearLayout r = rowBase("clock", label, "");
        final TextView sub = rowSub(r);
        Runnable refreshSub = () -> sub.setText(str(
                TimeFormat.is24Hour(store.timeFormat())
                        ? R.string.settings_time_format_on_sub
                        : R.string.settings_time_format_off_sub,
                TimeFormat.example(store.timeFormat())));
        refreshSub.run();
        Theme.ToggleView sw = Theme.toggle(ctx,
                TimeFormat.is24Hour(store.timeFormat()));
        sw.setContentDescription(label);
        sw.setOnCheckedChangeListener((v, on) -> {
            store.set24Hour(on);
            refreshSub.run();
            host.onPreviewInvalidated();
            OverlayService.refreshNow();
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, label);
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    /** Lyrics master (Settings + Lyrics Providers page, synced
     *  with the Lyrics QS tile). OFF = zero lyric work. */
    View lyricsMasterRow() {
        String label = str(R.string.settings_lyrics_service);
        LinearLayout r = rowBase("music", label, str(Lyrics.masterOn(store)
                ? R.string.settings_lyrics_on_sub
                : R.string.settings_lyrics_off_sub));
        TextView sub = rowSub(r);
        Theme.ToggleView sw = Theme.toggle(ctx, Lyrics.masterOn(store));
        lyricsMasterToggle = sw; lyricsMasterSub = sub;
        sw.setContentDescription(label);
        sw.setOnCheckedChangeListener((v, on) -> {
            Lyrics.setMasterOn(ctx, store, on); // syncs QS tile
            sub.setText(str(on ? R.string.settings_lyrics_on_sub
                    : R.string.settings_lyrics_off_sub));
            if (on) host.reconcileService();
            OverlayService.refreshNow();
        });
        r.addView(sw);
        // Whole row toggles too (switch tap consumes its own click,
        // so no double-toggle); state updates immediately above.
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, label);
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    /** Broadcast master (Settings + Broadcast Feed page, synced
     *  with the Broadcast QS tile). OFF = no fetch/rotate work. */
    View broadcastMasterRow() {
        String label = str(R.string.settings_broadcast_banner);
        String desc = str(R.string.settings_broadcast_banner_desc);
        LinearLayout r = rowBase("bell", label, str(Broadcast.masterOn(store)
                ? R.string.settings_broadcast_on_sub
                : R.string.settings_broadcast_off_sub));
        TextView sub = rowSub(r);
        Theme.ToggleView sw = Theme.toggle(ctx, Broadcast.masterOn(store));
        broadcastMasterToggle = sw; broadcastMasterSub = sub;
        sw.setContentDescription(desc);
        sw.setOnCheckedChangeListener((v, on) -> {
            Broadcast.setMasterOn(ctx, store, on);
            sub.setText(str(on ? R.string.settings_broadcast_on_sub
                    : R.string.settings_broadcast_off_sub));
            if (on) {
                host.requestBroadcastPermissions();
                host.reconcileService();
            }
            OverlayService.broadcastChanged();
            if (broadcastEntrySub != null)
                setTextIfChanged(broadcastEntrySub,
                        broadcastEntryStatusText());
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        UiFactory.clickable(r, desc);
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    private View designCapacityRow() {
        View row = accessRow("battery", R.string.settings_design_capacity,
                str(R.string.settings_design_capacity_value,
                        store.designMah()),
                v -> {
                    EditText input = new EditText(ctx);
                    input.setInputType(InputType.TYPE_CLASS_NUMBER);
                    input.setText(String.valueOf(store.designMah()));
                    input.setSelection(input.getText().length());
                    input.setContentDescription(
                            str(R.string.settings_design_capacity_title));
                    AlertDialog dialog = new AlertDialog.Builder(ctx)
                            .setTitle(str(
                                    R.string.settings_design_capacity_title))
                            .setView(input)
                            .setPositiveButton(str(R.string.settings_save),
                                    null)
                            .setNegativeButton(str(R.string.settings_cancel),
                                    null)
                            .create();
                    dialog.setOnShowListener(d -> dialog.getButton(
                            AlertDialog.BUTTON_POSITIVE)
                            .setOnClickListener(b -> {
                                int value;
                                try {
                                    value = Integer.parseInt(input.getText()
                                            .toString().trim());
                                } catch (Exception e) {
                                    value = -1;
                                }
                                if (value < 100) {
                                    // Inline error, dialog stays open
                                    // (was: silently ignored + rebuild).
                                    input.setError(str(
                                            R.string.settings_design_capacity_error));
                                    return;
                                }
                                store.putInt("design_mah", value);
                                if (designCapacitySub != null)
                                    designCapacitySub.setText(str(
                                            R.string.settings_design_capacity_value,
                                            store.designMah()));
                                OverlayService.refreshNow();
                                dialog.dismiss();
                            }));
                    dialog.show();
                });
        designCapacitySub = rowSub(row);
        return row;
    }

    private View gameAppsRow() {
        View row = accessRow("game", R.string.settings_game_apps,
                gameAppsStatusText(), v -> {
                    if (gameAppsPicker != null)
                        gameAppsPicker.dispose();
                    gameAppsPicker = new GameApps(this);
                    gameAppsPicker.show();
                });
        gameAppsSub = rowSub(row);
        return row;
    }

    private String gameAppsStatusText() {
        int n = GameApps.parsePackages(
                store.getStr("game_packages", "")).size();
        return n == 0 ? str(R.string.settings_game_apps_sub)
                : ctx.getResources().getQuantityString(
                        R.plurals.settings_game_apps_count, n, n);
    }

    private View appMemoryRow() {
        LinearLayout r = rowBase("sliders",
                str(R.string.settings_app_memory), host.memoryBreakdown());
        // Display only: not clickable, no chevron.
        return r;
    }

    // ================= alerts =================

    /** Alerts collapsed to ONE line: "Charging alerts - N active >".
     *  Tap expands in place to the 80% + Fully-charged cards
     *  (master + Notify/Sound/Vibrate/Flash chips) and alert sound
     *  with preview. Same keys/defaults as before. */
    private void buildAlerts(LinearLayout page) {
        LinearLayout detail = Theme.col(ctx);
        detail.setVisibility(View.GONE);
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        head.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        head.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 11),
                Theme.dp(ctx, 13), Theme.dp(ctx, 11));
        head.addView(iconBadge("bell"));
        final TextView title = Theme.text(ctx, "", 15, Theme.TEXT, true);
        Theme.margins(title, ctx, 12, 0, 8, 0);
        head.addView(title, Theme.lpW(ctx, 1));
        final TextView chev = Theme.text(ctx, "\u203a", 20,
                Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(chev);
        final Runnable refreshPill = () -> {
            int n = (store.getBool("alert80_on", true) ? 1 : 0)
                    + (store.getBool("alert_full_on", true) ? 1 : 0);
            title.setText(str(R.string.settings_charging_alerts)
                    + " \u00b7 " + str(R.string.settings_alerts_active, n)
                    .replace("\ud83d\udd14 ", ""));
        };
        refreshPill.run();
        head.setOnClickListener(v -> {
            boolean show = detail.getVisibility() != View.VISIBLE;
            detail.setVisibility(show ? View.VISIBLE : View.GONE);
            chev.setText(show ? "\u2304" : "\u203a");
        });
        UiFactory.clickable(head, str(R.string.settings_charging_alerts));
        head.setForeground(UiFactory.rippleFg(ctx, 20));
        LinearLayout.LayoutParams headLp = Theme.full();
        headLp.setMargins(0, Theme.dp(ctx, 14), 0, Theme.dp(ctx, 9));
        page.addView(head, headLp);
        // Alert master toggles feed shouldRunChargeOnly: reconcile
        // so turning an alert ON starts charge-only while plugged,
        // and turning the last one OFF stops it.
        Runnable alertMasterChanged = () -> {
            refreshPill.run();
            host.reconcileService();
            OverlayService.refreshNow();
        };
        detail.addView(alertCard("battery",
                R.string.settings_alert_80_title,
                R.string.settings_alert_80_sub,
                "alert80", alertMasterChanged));
        detail.addView(alertCard("bolt",
                R.string.settings_alert_full_title,
                R.string.settings_alert_full_sub,
                "alert_full", alertMasterChanged));

        // Alert sound card: name, play preview, chevron.
        LinearLayout soundCard = Theme.row(ctx);
        soundCard.setGravity(Gravity.CENTER_VERTICAL);
        soundCard.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        soundCard.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        soundCard.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 11),
                Theme.dp(ctx, 13), Theme.dp(ctx, 11));
        LinearLayout.LayoutParams soundLp = Theme.full();
        soundLp.setMargins(0, 0, 0, Theme.dp(ctx, 9));
        soundCard.addView(iconBadge("music"));
        LinearLayout soundTexts = texts(str(R.string.settings_alert_sound),
                store.getStr("alert_sound_name",
                        str(R.string.settings_alert_sound_default)));
        alertSoundName = rowSubOfTexts(soundTexts);
        soundCard.addView(soundTexts, Theme.lpW(ctx, 1));
        TextView play = Theme.text(ctx, "▶", 15, Theme.ACCENT_DIS, true);
        play.setGravity(Gravity.CENTER);
        play.setOnClickListener(v -> host.previewAlertSound());
        UiFactory.clickable(play, str(R.string.settings_preview_alert_sound));
        play.setBackground(UiFactory.rippleBg(ctx, Theme.PANEL2, 12,
                Theme.BORDER_SOFT));
        soundCard.addView(play, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));
        TextView soundChev = Theme.text(ctx, "›", 20, Theme.FAINT, false);
        soundChev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(soundChev, ctx, 8, 0, 0, 0);
        soundCard.addView(soundChev);
        soundCard.setOnClickListener(v -> host.chooseAlertSound());
        UiFactory.clickable(soundCard, str(R.string.settings_alert_sound));
        soundCard.setForeground(UiFactory.rippleFg(ctx, 20));
        detail.addView(soundCard, soundLp);
        page.addView(detail);
    }

    private static TextView rowSubOfTexts(LinearLayout col) {
        return col.getChildCount() > 1
                && col.getChildAt(1) instanceof TextView
                ? (TextView) col.getChildAt(1) : null;
    }

    private View alertCard(String iconKind, int titleRes, int subRes,
                           String prefix, Runnable onMasterChanged) {
        String title = str(titleRes);
        LinearLayout card = Theme.col(ctx);
        card.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 12),
                Theme.dp(ctx, 13), Theme.dp(ctx, 12));
        LinearLayout.LayoutParams cardLp = Theme.full();
        cardLp.setMargins(0, 0, 0, Theme.dp(ctx, 10));
        card.setLayoutParams(cardLp);

        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        FrameLayout iconBox = new FrameLayout(ctx);
        boolean peach = "alert_full".equals(prefix);
        iconBox.setBackground(Theme.panel(ctx,
                peach ? Color.rgb(74, 48, 44) : Color.rgb(30, 64, 58),
                999, 0));
        Theme.IconView icon = new Theme.IconView(ctx, iconKind,
                peach ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 22), Theme.dp(ctx, 22));
        iconLp.gravity = Gravity.CENTER;
        iconBox.addView(icon, iconLp);
        iconBox.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(iconBox, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 46), Theme.dp(ctx, 46)));
        head.addView(texts(title, str(subRes)), Theme.lpW(ctx, 1));
        final TextView onText = Theme.text(ctx, str(
                store.getBool(prefix + "_on", true)
                        ? R.string.settings_on : R.string.settings_off),
                12, Theme.ACCENT_DIS, true);
        Theme.margins(onText, ctx, 0, 0, 8, 0);
        head.addView(onText);
        Theme.ToggleView main = Theme.toggle(ctx,
                store.getBool(prefix + "_on", true));
        main.setContentDescription(title);
        main.setOnCheckedChangeListener((v, on) -> {
            store.putBool(prefix + "_on", on);
            onText.setText(str(on ? R.string.settings_on
                    : R.string.settings_off));
            if (onMasterChanged != null) onMasterChanged.run();
        });
        head.addView(main);
        card.addView(head);

        LinearLayout chips = Theme.row(ctx);
        Theme.margins(chips, ctx, 0, 12, 0, 0);
        String[][] styleDefs = {{"bell", "_notification"},
                {"music", "_sound"}, {"wave", "_vibration"},
                {"bolt", "_flash"}};
        int[] labelRes = {R.string.settings_alert_notify,
                R.string.settings_alert_sound_chip,
                R.string.settings_alert_vibrate,
                R.string.settings_alert_flash};
        for (int i = 0; i < styleDefs.length; i++) {
            View chip = alertStyleChip(styleDefs[i][0], labelRes[i],
                    prefix + styleDefs[i][1],
                    !"_flash".equals(styleDefs[i][1]));
            LinearLayout.LayoutParams chipLp = Theme.lpW(ctx, 1);
            if (i < styleDefs.length - 1)
                chipLp.setMargins(0, 0, Theme.dp(ctx, 8), 0);
            chips.addView(chip, chipLp);
        }
        card.addView(chips);
        return card;
    }

    /** Icon+label toggle chip: selected = mint outline/fill +
     *  check, unselected = dim panel. State is text + colour,
     *  never colour alone. */
    private View alertStyleChip(String iconKind, int labelRes, String key,
                                boolean def) {
        String label = str(labelRes);
        LinearLayout chip = Theme.col(ctx);
        chip.setGravity(Gravity.CENTER);
        chip.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        chip.setPadding(Theme.dp(ctx, 4), Theme.dp(ctx, 9),
                Theme.dp(ctx, 4), Theme.dp(ctx, 8));
        Theme.IconView icon = new Theme.IconView(ctx, iconKind, Theme.SUB);
        icon.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.addView(icon, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20)));
        TextView labelView = Theme.text(ctx, label, 12, Theme.SUB, false);
        labelView.setGravity(Gravity.CENTER);
        Theme.margins(labelView, ctx, 0, 4, 0, 0);
        chip.addView(labelView);
        final boolean[] state = {store.getBool(key, def)};
        Runnable style = () -> {
            boolean on = state[0];
            chip.setBackground(UiFactory.rippleBg(ctx,
                    on ? Theme.OK_BG : Theme.PANEL3, 14,
                    on ? Theme.OK : Theme.BORDER_SOFT));
            chip.setContentDescription(str(on
                    ? R.string.settings_alert_chip_on
                    : R.string.settings_alert_chip_off, label));
            labelView.setText(on
                    ? str(R.string.settings_alert_chip_checked, label)
                    : label);
            labelView.setTextColor(on ? Theme.ACCENT_DIS : Theme.FAINT);
            chip.setAlpha(on ? 1f : 0.65f);
        };
        style.run();
        UiFactory.clickable(chip, label);
        chip.setOnClickListener(v -> {
            state[0] = !state[0];
            store.putBool(key, state[0]);
            style.run();
        });
        return chip;
    }
}
