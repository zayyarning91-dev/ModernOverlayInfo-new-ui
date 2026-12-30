package com.modern.overlayinfo.newui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Home screen (New UI redesign, Phase 1 section 1; owner
 * decisions D1 location row stays on Home, D2 overlay pill
 * top-left, D4 finish-setup card).
 *
 * Extracted from MainActivity, which stays host/navigation and
 * implements {@link Host}. No static Activity/View references:
 * every view ref is instance state, cleared by {@link #dispose()}
 * when the page is released, and the count-up animator is
 * cancelled there and on pause. Session state that must survive
 * tab switches (first-build count-up done, history expanded)
 * lives in {@link State}, owned by the host like OverlayScreen's.
 *
 * Battery only apart from the D1 location row: no network
 * traffic, no overlay preview, no Today graph. The old hero
 * stats, IN/OUT cards and Detail card fold into the hero key
 * line, Now, Today and the current-session detail lines; no
 * value is dropped (see the worker report mapping). Live tick
 * updates text in place only: no Detail rebuild-per-tick, the
 * current-session row is live, a plug flip recolours in place
 * (host accent lerp, then {@link #refreshAccent()}), and a
 * current_mode change updates the overlay row in place. Scroll
 * is never touched here.
 */
final class HomeScreen {

    /** Callbacks into the host Activity. */
    interface Host {
        Context context();
        Store store();
        Sessions sessions();
        boolean foreground();
        /** Overlay ON/OFF with permission handling, synced with
         *  Modes and the QS tile. */
        void setOverlay(boolean on);
        void openModes();
        /** Broadcast Feed sub-page; Back returns to Home. */
        void openBroadcast();
        /** Charger Data Check sub-page (no data read before). */
        void openCharger();
        void requestBroadcastPermissions();
        boolean notificationsGranted();
        void requestNotifications();
        boolean hasUsageAccess();
        boolean isBatteryUnrestricted();
        void openSettingsIntent(Intent intent, String failMessage);
        /** Plug flip: host runs the accent colour lerp; this
         *  screen recolours captured views when it ends. */
        void onPlugFlip(boolean plugged);
    }

    /** Survives tab switches; owned by the host. */
    static final class State {
        boolean animatedOnce = false;
        boolean historyExpanded = false;
    }

    // Finish-setup item ids (D4). Required set, honestly:
    // overlay always (core function); notifications only while
    // the charging notification or an alert notification is on;
    // usage only while Auto mode is on (game/app detection);
    // battery unrestricted always (background overlay/alerts);
    // notification access only while Lyrics master is on;
    // location/calendar only while Broadcast master and the
    // matching content section are on. Root/Shizuku are
    // optional precise-reading access and are never listed.
    static final int SETUP_OVERLAY = 0;
    static final int SETUP_NOTIFICATIONS = 1;
    static final int SETUP_USAGE = 2;
    static final int SETUP_BATTERY = 3;
    static final int SETUP_NOTIF_ACCESS = 4;
    static final int SETUP_LOCATION = 5;
    static final int SETUP_CALENDAR = 6;

    /** Pure missing-setup list (JVM-testable), in row order. */
    static List<Integer> missingSetup(boolean overlayGranted,
            boolean notificationsNeeded, boolean notificationsGranted,
            boolean autoMode, boolean usageGranted,
            boolean batteryUnrestricted,
            boolean lyricsOn, boolean notifAccessGranted,
            boolean broadcastOn, boolean conditionsOn,
            boolean locationGranted,
            boolean calendarOn, boolean calendarGranted) {
        List<Integer> out = new ArrayList<>();
        if (!overlayGranted) out.add(SETUP_OVERLAY);
        if (notificationsNeeded && !notificationsGranted)
            out.add(SETUP_NOTIFICATIONS);
        if (autoMode && !usageGranted) out.add(SETUP_USAGE);
        if (!batteryUnrestricted) out.add(SETUP_BATTERY);
        if (lyricsOn && !notifAccessGranted)
            out.add(SETUP_NOTIF_ACCESS);
        if (broadcastOn && conditionsOn && !locationGranted)
            out.add(SETUP_LOCATION);
        if (broadcastOn && calendarOn && !calendarGranted)
            out.add(SETUP_CALENDAR);
        return out;
    }

    static String rootModeText(boolean enabled, boolean granted) {
        if (!enabled) return "Root mode OFF";
        return granted ? "Root mode ON" : "Root mode ON \u00b7 not granted";
    }

    /** Subtitle after the model name. Unplugged: design mAh +
     *  root state. Plugged: adapter name/id and Max available
     *  only when honestly reported, else design mAh; never
     *  static USB-C text. Pure/testable, wording as before. */
    static String homeSubtitle(int designMah, boolean plugged, String who,
                               String maxAvailable, boolean rootOn,
                               boolean granted) {
        String root = rootModeText(rootOn, granted);
        if (!plugged) return designMah + " mAh \u00b7 " + root;
        StringBuilder out = new StringBuilder();
        if (who != null && !who.isEmpty()) out.append(who);
        if (maxAvailable != null && !maxAvailable.isEmpty()) {
            if (out.length() > 0) out.append(" \u00b7 ");
            out.append("Max available ").append(maxAvailable);
        }
        if (out.length() == 0) out.append(designMah).append(" mAh");
        return out + " \u00b7 " + root;
    }

    /** 1 decimal under 10 mAh so fractional accumulation is
     *  visible within a minute; integer above. Pure/testable. */
    static String fmtMah(double v) {
        double a = Math.abs(v);
        return a < 10 ? String.format(Locale.US, "%.1f", v)
                : String.format(Locale.US, "%,d", Math.round(v));
    }

    /** Honest model name: the owner's NX779J is the REDMAGIC
     *  10 Air (known device); any other phone shows its own
     *  Build.MODEL, never an invented marketing name. */
    static String modelName(String buildModel) {
        if (buildModel == null) return "Android phone";
        String m = buildModel.trim();
        if (m.isEmpty() || "unknown".equalsIgnoreCase(m))
            return "Android phone";
        if ("NX779J".equalsIgnoreCase(m)) return "REDMAGIC 10 Air";
        return m;
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private final Sessions sessions;
    private final State state;
    private boolean disposed = false;

    // Live refs (updated in place; nulled by dispose()).
    private LinearLayout pill;
    private View pillDot;
    private Theme.IconView pillIcon;
    private TextView pillText, subtitleView;
    private LinearLayout locationRow;
    private TextView locationText;
    private LinearLayout setupHost;
    private String setupSignature;
    private Theme.CellView cellView;
    private TextView heroPct, heroState, heroKey, heroBadge;
    private Theme.IconView heroBadgeIcon;
    private View progressFill, progressSpacer;
    private LinearLayout overlayRow;
    private TextView overlayTitle, overlaySub;
    private Theme.ToggleView overlaySwitch;
    private TextView nowVc, nowVcSub, nowPower, nowPowerSub;
    private TextView nowTemp, nowTempSub, nowCharger, nowChargerSub;
    private TextView nowRemaining;
    private TextView todayDate, todayCharged, todayUsed, todayNet;
    private TextView todayAvg, todayAvgDis, todayPeak, todayPeakDis;
    private TextView healthValue, healthActual, healthWear, cyclesValue;
    private FrameLayout sessionIconBox;
    private Theme.IconView sessionIcon, sessionIconDown;
    private TextView sessionSub, sessionDelta, sessionAvg;
    private TextView sessionLive, sessionDetail;
    private LinearLayout historyRow, historyHost;
    private TextView historySub, historyChevron;
    private String historySignature;
    private boolean lastPlugged = false;
    private Boolean pillOnStyled;
    private int pillAccentStyled;
    private ValueAnimator countAnim;

    HomeScreen(Host host, State state) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
        this.sessions = host.sessions();
        this.state = state;
    }

    void dispose() {
        disposed = true;
        stopAnimations();
        pill = null; pillDot = null; pillIcon = null;
        pillText = subtitleView = null;
        locationRow = null; locationText = null;
        setupHost = null; setupSignature = null;
        cellView = null;
        heroPct = heroState = heroKey = heroBadge = null;
        heroBadgeIcon = null;
        progressFill = progressSpacer = null;
        overlayRow = null; overlayTitle = overlaySub = null;
        overlaySwitch = null;
        nowVc = nowVcSub = nowPower = nowPowerSub = null;
        nowTemp = nowTempSub = nowCharger = nowChargerSub = null;
        nowRemaining = null;
        todayDate = todayCharged = todayUsed = todayNet = null;
        todayAvg = todayAvgDis = todayPeak = todayPeakDis = null;
        healthValue = healthActual = healthWear = cyclesValue = null;
        sessionIconBox = null; sessionIcon = sessionIconDown = null;
        sessionSub = sessionDelta = sessionAvg = null;
        sessionLive = sessionDetail = null;
        historyRow = historyHost = null;
        historySub = historyChevron = null;
        historySignature = null;
        pillOnStyled = null;
    }

    /** Pause/background: no UI animation keeps running. */
    void stopAnimations() {
        if (countAnim != null) countAnim.cancel();
        if (cellView != null) cellView.stopAnimations();
    }

    /** Add with weight 1 and horizontal margins that survive. */
    private void addWeighted(LinearLayout row, View child,
                             int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = Theme.lpW(ctx, 1);
        lp.setMargins(Theme.dp(ctx, leftDp), 0,
                Theme.dp(ctx, rightDp), 0);
        row.addView(child, lp);
    }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }
    private static void setTextIfChanged(TextView v, String text) {
        if (v != null && !text.equals(String.valueOf(v.getText())))
            v.setText(text);
    }
    private boolean animationsEnabled() {
        try {
            return Settings.Global.getFloat(ctx.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (Throwable t) {
            return true;
        }
    }

    // ================= build =================

    void build(LinearLayout page) {
        Battery b = new Battery(ctx);
        sessions.observeSession(b);
        sessions.observeDaily(b);
        sessions.seedTodayFromSession(b);
        lastPlugged = b.pluggedIn();
        ensurePreciseIfPlugged(b);

        page.addView(header());
        page.addView(locationRow());
        setupHost = Theme.col(ctx);
        page.addView(setupHost);
        refreshSetup();
        page.addView(heroCard());
        page.addView(overlayRowCard());
        page.addView(nowSection());
        page.addView(todaySection());
        page.addView(healthSection());
        page.addView(sessionsSection());
        page.addView(chargerCheckRow());

        updateValues(b, !state.animatedOnce && animationsEnabled());
        refreshAccent();
        // First-build count-up only (as before), foreground and
        // honouring the system animation scale.
        if (!state.animatedOnce) {
            state.animatedOnce = true;
            if (animationsEnabled() && b.pct > 0 && heroPct != null) {
                countAnim = ValueAnimator.ofInt(0, b.pct);
                countAnim.setDuration(1200);
                countAnim.setInterpolator(
                        new android.view.animation.DecelerateInterpolator());
                countAnim.addUpdateListener(a -> {
                    if (heroPct != null)
                        heroPct.setText(a.getAnimatedValue() + "%");
                });
                countAnim.start();
            }
        }
    }

    /** Plugged + foreground: ask Precise for the PD contract and
     *  live charger values the Now charger line shows (as the
     *  old Home build did; also on a plug flip while open). */
    private void ensurePreciseIfPlugged(Battery b) {
        if (b.pluggedIn() && host.foreground()) {
            Precise.noteReason("Home foreground plugged");
            Precise.ensure(ctx, store,
                    new java.util.HashSet<>(java.util.Arrays.asList(
                            "pd_protocol", "charger_live")), 15000, b);
        }
    }

    /** D2: overlay ON/OFF pill top-LEFT, then title + subtitle
     *  (model · root state; plugged adapter/Max when honestly
     *  reported). No bell, no static USB-C text. */
    private View header() {
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        pill = overlayPill();
        head.addView(pill);
        LinearLayout texts = Theme.col(ctx);
        TextView title = Theme.text(ctx, str(R.string.home_title),
                20, Theme.TEXT, true);
        texts.addView(title);
        subtitleView = Theme.text(ctx, subtitleText(false, "", ""),
                12.5f, Theme.SUB, false);
        Theme.margins(subtitleView, ctx, 0, 2, 0, 0);
        texts.addView(subtitleView);
        addWeighted(head, texts, 12, 0);
        Theme.margins(head, ctx, 0, 2, 0, 12);
        return head;
    }

    private String subtitleText(boolean plugged, String who, String max) {
        return str(R.string.home_subtitle, modelName(Build.MODEL),
                homeSubtitle(store.designMah(), plugged, who, max,
                        store.rootEnabled(), store.rootGrantedHint()));
    }

    private LinearLayout overlayPill() {
        LinearLayout p = Theme.row(ctx);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 6),
                Theme.dp(ctx, 12), Theme.dp(ctx, 6));
        pillDot = new View(ctx);
        p.addView(pillDot, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 8), Theme.dp(ctx, 8)));
        pillText = Theme.text(ctx, "", 14, Theme.TEXT, true);
        Theme.margins(pillText, ctx, 7, 0, 7, 0);
        p.addView(pillText);
        pillIcon = new Theme.IconView(ctx, "tag", Theme.SUB);
        p.addView(pillIcon, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 17), Theme.dp(ctx, 17)));
        p.setOnClickListener(v -> host.setOverlay(!store.overlayOn()));
        UiFactory.clickable(p, null);
        p.setForeground(UiFactory.rippleFg(ctx, 999));
        stylePill();
        return p;
    }

    private void stylePill() {
        if (pill == null) return;
        boolean on = store.overlayOn();
        if (pillOnStyled != null && pillOnStyled == on
                && pillAccentStyled == Theme.ACCENT) return;
        pillOnStyled = on;
        pillAccentStyled = Theme.ACCENT;
        pill.setBackground(Theme.panel(ctx,
                on ? Theme.withAlpha(Theme.ACCENT, 46) : Theme.PANEL2,
                999, on ? Theme.withAlpha(Theme.ACCENT, 130) : 0));
        android.graphics.drawable.GradientDrawable dot =
                new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(on ? Theme.ACCENT : Theme.FAINT);
        pillDot.setBackground(dot);
        pillText.setText(str(on ? R.string.home_on : R.string.home_off));
        pillText.setTextColor(on ? Theme.ACCENT : Theme.SUB);
        pillIcon.setColor(on ? Theme.ACCENT : Theme.SUB);
        pill.setContentDescription(str(on
                ? R.string.home_overlay_pill_desc_on
                : R.string.home_overlay_pill_desc_off));
    }

    /** D1: Broadcast location row stays on Home (owner). Tap:
     *  no location permission → permission flow; else Broadcast
     *  Feed page. Auto-update on app open is host-driven and
     *  already zero-work inside Broadcast when its master or
     *  Conditions section is OFF. */
    private View locationRow() {
        locationRow = Theme.row(ctx);
        locationRow.setGravity(Gravity.CENTER_VERTICAL);
        locationRow.setBackground(Theme.panel(ctx, Theme.PANEL, 14, 0));
        locationRow.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 8),
                Theme.dp(ctx, 12), Theme.dp(ctx, 8));
        locationText = Theme.text(ctx, homeLocationText(),
                13, Theme.SUB, false);
        addWeighted(locationRow, locationText, 0, 0);
        TextView chev = Theme.text(ctx, "\u203A", 20, Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(chev, ctx, 8, 0, 2, 0);
        locationRow.addView(chev);
        locationRow.setOnClickListener(v -> {
            if (!Broadcast.hasLocationPermission(ctx))
                host.requestBroadcastPermissions();
            else host.openBroadcast();
        });
        UiFactory.clickable(locationRow, null);
        locationRow.setForeground(UiFactory.rippleFg(ctx, 14));
        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 10));
        locationRow.setLayoutParams(lp);
        refreshLocation();
        return locationRow;
    }

    String homeLocationText() {
        String name = Broadcast.locationName(store);
        if (!name.isEmpty()) return "\uD83D\uDCCD " + name;
        if (Broadcast.hasLocation(store))
            return str(R.string.home_location_set);
        return Broadcast.hasLocationPermission(ctx)
                ? str(R.string.home_locating)
                : str(R.string.home_location_not_set);
    }

    /** Location text/description in place (app-open update and
     *  permission result land here, never a page rebuild). */
    void refreshLocation() {
        if (disposed || locationText == null) return;
        String text = homeLocationText();
        setTextIfChanged(locationText, text);
        String plain = text.replace("\uD83D\uDCCD ", "");
        locationRow.setContentDescription(str(
                Broadcast.hasLocationPermission(ctx)
                        ? R.string.home_location_desc
                        : R.string.home_location_grant_desc, plain));
    }

    // ================= finish setup (D4) =================

    private boolean notificationsNeeded() {
        return store.getBool("charging_notification", true)
                || (store.getBool("alert80_on", true)
                        && store.getBool("alert80_notification", true))
                || (store.getBool("alert_full_on", true)
                        && store.getBool("alert_full_notification", true));
    }

    private List<Integer> currentMissingSetup() {
        return missingSetup(
                Settings.canDrawOverlays(ctx),
                notificationsNeeded(), host.notificationsGranted(),
                store.autoMode(), host.hasUsageAccess(),
                host.isBatteryUnrestricted(),
                Lyrics.masterOn(store),
                Lyrics.hasNotificationAccess(ctx),
                Broadcast.masterOn(store),
                Broadcast.contentOn(store, "conditions"),
                Broadcast.hasLocationPermission(ctx),
                Broadcast.contentOn(store, "calendar"),
                Broadcast.hasCalendarPermission(ctx));
    }

    /** Rebuilds only this card, only when the missing set
     *  actually changed (permission granted, feature toggled);
     *  gone entirely when setup is complete. */
    void refreshSetup() {
        if (disposed || setupHost == null) return;
        List<Integer> missing = currentMissingSetup();
        String signature = missing.toString();
        if (signature.equals(setupSignature)) return;
        setupSignature = signature;
        setupHost.removeAllViews();
        if (missing.isEmpty()) {
            setupHost.setVisibility(View.GONE);
            return;
        }
        setupHost.setVisibility(View.VISIBLE);
        LinearLayout card = Theme.col(ctx);
        card.setBackground(Theme.panel(ctx, Theme.WARN_BG, 20, Theme.WARN));
        card.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 12),
                Theme.dp(ctx, 14), Theme.dp(ctx, 8));
        card.addView(Theme.text(ctx,
                str(R.string.home_setup_title, missing.size()),
                16, Theme.WARN, true));
        TextView sub = Theme.text(ctx, str(R.string.home_setup_sub),
                12.5f, Theme.SUB, false);
        Theme.margins(sub, ctx, 0, 3, 0, 6);
        card.addView(sub);
        for (int i = 0; i < missing.size(); i++) {
            if (i > 0) card.addView(divider());
            card.addView(setupRow(missing.get(i)));
        }
        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 12));
        setupHost.addView(card, lp);
    }

    private View setupRow(int id) {
        final int labelRes, subRes;
        final String icon;
        final View.OnClickListener click;
        switch (id) {
            case SETUP_OVERLAY:
                icon = "tag";
                labelRes = R.string.home_setup_overlay;
                subRes = R.string.home_setup_overlay_sub;
                click = v -> host.openSettingsIntent(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName())),
                        str(R.string.settings_overlay_permission_fail));
                break;
            case SETUP_NOTIFICATIONS:
                icon = "bell";
                labelRes = R.string.home_setup_notifications;
                subRes = R.string.home_setup_notifications_sub;
                click = v -> host.requestNotifications();
                break;
            case SETUP_USAGE:
                icon = "sliders";
                labelRes = R.string.home_setup_usage;
                subRes = R.string.home_setup_usage_sub;
                click = v -> host.openSettingsIntent(new Intent(
                        Settings.ACTION_USAGE_ACCESS_SETTINGS),
                        str(R.string.settings_usage_access_fail));
                break;
            case SETUP_BATTERY:
                icon = "battery";
                labelRes = R.string.home_setup_battery;
                subRes = R.string.home_setup_battery_sub;
                click = v -> {
                    try {
                        ctx.startActivity(new Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + ctx.getPackageName())));
                    } catch (Exception e) {
                        host.openSettingsIntent(new Intent(
                                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                str(R.string.settings_battery_fail));
                    }
                };
                break;
            case SETUP_NOTIF_ACCESS:
                icon = "music";
                labelRes = R.string.home_setup_notif_access;
                subRes = R.string.home_setup_notif_access_sub;
                click = v -> host.openSettingsIntent(new Intent(
                        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                        str(R.string.settings_notification_access_fail));
                break;
            case SETUP_LOCATION:
                icon = "target";
                labelRes = R.string.home_setup_location;
                subRes = R.string.home_setup_location_sub;
                click = v -> host.requestBroadcastPermissions();
                break;
            default: // SETUP_CALENDAR
                icon = "calendar";
                labelRes = R.string.home_setup_calendar;
                subRes = R.string.home_setup_calendar_sub;
                click = v -> host.requestBroadcastPermissions();
                break;
        }
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        r.addView(iconBadge(icon));
        LinearLayout texts = texts(str(labelRes), str(subRes));
        addWeighted(r, texts, 12, 8);
        TextView chev = Theme.text(ctx, "\u203A", 20, Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(chev, ctx, 8, 0, 2, 0);
        r.addView(chev);
        r.setOnClickListener(click);
        UiFactory.clickable(r, str(R.string.home_setup_row_desc,
                str(labelRes), str(subRes)));
        r.setForeground(UiFactory.rippleFg(ctx, 14));
        return r;
    }

    // ================= hero =================

    /** Large %, state, ONE key line (watts, then ETA), progress
     *  bar and the gentle wave cell (peach charging, lavender/
     *  mint discharging via Theme accent). No V/A/temp row here:
     *  those live in Now. */
    private View heroCard() {
        LinearLayout hero = Theme.col(ctx);
        hero.setBackground(Theme.gradientPanel(ctx,
                Color.rgb(46, 32, 58), Color.rgb(29, 20, 42), 20));
        hero.setPadding(Theme.dp(ctx, 16), Theme.dp(ctx, 14),
                Theme.dp(ctx, 16), Theme.dp(ctx, 16));
        LinearLayout top = Theme.row(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(iconBadge("battery"));
        TextView cap = Theme.text(ctx, str(R.string.home_battery),
                13, Theme.SUB, true);
        cap.setLetterSpacing(0.08f);
        addWeighted(top, cap, 10, 8);
        LinearLayout badge = Theme.row(ctx);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 5),
                Theme.dp(ctx, 10), Theme.dp(ctx, 5));
        heroBadgeIcon = new Theme.IconView(ctx, "battery", Theme.ACCENT);
        badge.addView(heroBadgeIcon, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 14), Theme.dp(ctx, 14)));
        heroBadge = Theme.text(ctx, "", 12.5f, Theme.ACCENT, true);
        Theme.margins(heroBadge, ctx, 5, 0, 0, 0);
        badge.addView(heroBadge);
        badge.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        top.addView(badge);
        hero.addView(top);

        LinearLayout mid = Theme.row(ctx);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(mid, ctx, 0, 8, 0, 0);
        LinearLayout left = Theme.col(ctx);
        heroPct = Theme.text(ctx, "", 48, Theme.TEXT, true);
        heroPct.setSingleLine(true);
        left.addView(heroPct);
        heroState = Theme.text(ctx, "", 16, Theme.ACCENT, true);
        Theme.margins(heroState, ctx, 0, 2, 0, 0);
        left.addView(heroState);
        heroKey = Theme.text(ctx, "", 14.5f, Theme.SUB, false);
        Theme.margins(heroKey, ctx, 0, 4, 0, 0);
        left.addView(heroKey);
        mid.addView(left, Theme.lpW(ctx, 1));
        cellView = new Theme.CellView(ctx);
        cellView.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                Theme.dp(ctx, 68), Theme.dp(ctx, 96));
        cellLp.setMargins(Theme.dp(ctx, 12), 0, 0, 0);
        mid.addView(cellView, cellLp);
        hero.addView(mid);

        LinearLayout track = Theme.row(ctx);
        track.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        track.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        progressFill = new View(ctx);
        progressFill.setBackground(Theme.panel(ctx, Theme.ACCENT, 999, 0));
        track.addView(progressFill, new LinearLayout.LayoutParams(
                0, Theme.dp(ctx, 8), 0));
        progressSpacer = new View(ctx);
        track.addView(progressSpacer, new LinearLayout.LayoutParams(
                0, Theme.dp(ctx, 8), 1));
        Theme.margins(track, ctx, 0, 14, 0, 0);
        hero.addView(track);

        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 12));
        hero.setLayoutParams(lp);
        return hero;
    }

    /** Overlay ON/OFF · <mode> row card; row tap opens Modes,
     *  switch toggles. Synced with the pill, Modes and QS. */
    private View overlayRowCard() {
        overlayRow = Theme.row(ctx);
        overlayRow.setGravity(Gravity.CENTER_VERTICAL);
        overlayRow.setBackground(Theme.panel(ctx, Theme.PANEL, 20, 0));
        overlayRow.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 8),
                Theme.dp(ctx, 12), Theme.dp(ctx, 8));
        overlayRow.addView(iconBadge("tag"));
        LinearLayout texts = texts("", "");
        overlayTitle = (TextView) texts.getChildAt(0);
        overlaySub = (TextView) texts.getChildAt(1);
        addWeighted(overlayRow, texts, 12, 8);
        overlaySwitch = Theme.toggle(ctx, store.overlayOn());
        overlaySwitch.setContentDescription(
                str(R.string.home_overlay_switch));
        overlaySwitch.setOnCheckedChangeListener(
                (v, on) -> host.setOverlay(on));
        overlayRow.addView(overlaySwitch);
        overlayRow.setOnClickListener(v -> host.openModes());
        UiFactory.clickable(overlayRow, null);
        overlayRow.setForeground(UiFactory.rippleFg(ctx, 20));
        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 12));
        overlayRow.setLayoutParams(lp);
        refreshModeRow();
        return overlayRow;
    }

    /** Mode name / Auto-Manual / overlay state in the row card
     *  and pill, in place (current_mode pref, QS, resume). */
    void refreshModeRow() {
        if (disposed || overlayTitle == null) return;
        boolean on = store.overlayOn();
        String title = str(on ? R.string.home_overlay_row_on
                : R.string.home_overlay_row_off, store.currentMode().name);
        String sub = str(store.autoMode()
                ? R.string.home_overlay_row_sub_auto
                : R.string.home_overlay_row_sub_manual);
        setTextIfChanged(overlayTitle, title);
        setTextIfChanged(overlaySub, sub);
        overlayRow.setContentDescription(
                str(R.string.home_overlay_row_desc, title, sub));
        stylePill();
    }

    void refreshOverlayToggle() {
        if (disposed) return;
        if (overlaySwitch != null)
            overlaySwitch.setChecked(store.overlayOn()); // no notify
        refreshModeRow();
    }

    // ================= sections =================

    private View nowSection() {
        LinearLayout wrap = Theme.col(ctx);
        wrap.addView(sectionHead(R.string.home_now));
        LinearLayout card = card(wrap);
        TextView[] v = new TextView[1], s = new TextView[1];
        card.addView(valueRow("wave", R.string.home_voltage_current, v, s));
        nowVc = v[0]; nowVcSub = s[0];
        card.addView(divider());
        card.addView(valueRow("bolt", R.string.home_power, v, s));
        nowPower = v[0]; nowPowerSub = s[0];
        card.addView(divider());
        card.addView(valueRow("temp", R.string.home_temperature, v, s));
        nowTemp = v[0]; nowTempSub = s[0];
        card.addView(divider());
        card.addView(valueRow("battery", R.string.home_charger, v, s));
        nowCharger = v[0]; nowChargerSub = s[0];
        card.addView(divider());
        card.addView(valueRow("target", R.string.home_remaining, v, null));
        nowRemaining = v[0];
        return wrap;
    }

    private View todaySection() {
        LinearLayout wrap = Theme.col(ctx);
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Theme.text(ctx, str(R.string.home_today),
                16, Theme.SUB, true);
        LinearLayout.LayoutParams titleLp = Theme.lpW(ctx, 1);
        titleLp.setMargins(Theme.dp(ctx, 4), Theme.dp(ctx, 12), 0,
                Theme.dp(ctx, 8));
        head.addView(title, titleLp);
        todayDate = Theme.text(ctx, todayDateText(), 12.5f,
                Theme.FAINT, false);
        todayDate.setGravity(Gravity.END);
        Theme.margins(todayDate, ctx, 8, 12, 4, 8);
        head.addView(todayDate);
        wrap.addView(head);
        LinearLayout card = card(wrap);
        TextView[] v = new TextView[1];
        card.addView(valueRow(null, R.string.home_charged, v, null));
        todayCharged = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_used, v, null));
        todayUsed = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_net, v, null));
        todayNet = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_avg_charge, v, null));
        todayAvg = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_avg_discharge, v, null));
        todayAvgDis = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_peak_charge, v, null));
        todayPeak = v[0];
        card.addView(divider(2));
        card.addView(valueRow(null, R.string.home_peak_discharge, v, null));
        todayPeakDis = v[0];
        return wrap;
    }

    private String todayDateText() {
        return new SimpleDateFormat("EEE, d MMM \u00b7 00:00 \u2013 HH:mm",
                Locale.US).format(new Date());
    }

    private View healthSection() {
        LinearLayout wrap = Theme.col(ctx);
        wrap.addView(sectionHead(R.string.home_health));
        LinearLayout card = card(wrap);
        TextView[] v = new TextView[1];
        card.addView(valueRow("heart", R.string.home_health, v, null));
        healthValue = v[0];
        card.addView(divider());
        card.addView(valueRow("battery", R.string.home_actual_design,
                v, null));
        healthActual = v[0];
        card.addView(divider());
        card.addView(valueRow("check", R.string.home_wear, v, null));
        healthWear = v[0];
        card.addView(divider());
        card.addView(valueRow("refresh", R.string.home_cycles, v, null));
        cyclesValue = v[0];
        return wrap;
    }

    private View sessionsSection() {
        LinearLayout wrap = Theme.col(ctx);
        wrap.addView(sectionHead(R.string.home_sessions));
        LinearLayout card = card(wrap);
        card.addView(currentSessionRow());
        sessionDetail = Theme.text(ctx, "", 12.5f, Theme.SUB, false);
        sessionDetail.setLineSpacing(0, 1.25f);
        Theme.margins(sessionDetail, ctx, 52, 2, 0, 8);
        card.addView(sessionDetail);
        card.addView(divider());
        historyRow = Theme.row(ctx);
        historyRow.setGravity(Gravity.CENTER_VERTICAL);
        historyRow.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        historyRow.addView(iconBadge("clock"));
        LinearLayout texts = texts(str(R.string.home_history), "");
        historySub = (TextView) texts.getChildAt(1);
        addWeighted(historyRow, texts, 12, 8);
        historyChevron = Theme.text(ctx, "\u203A", 20, Theme.FAINT, false);
        historyChevron.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(historyChevron, ctx, 8, 0, 2, 0);
        historyRow.addView(historyChevron);
        historyRow.setOnClickListener(v -> {
            state.historyExpanded = !state.historyExpanded;
            syncHistory();
        });
        UiFactory.clickable(historyRow, null);
        historyRow.setForeground(UiFactory.rippleFg(ctx, 14));
        card.addView(historyRow);
        historyHost = Theme.col(ctx);
        card.addView(historyHost);
        syncHistory();
        return wrap;
    }

    private View currentSessionRow() {
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 2));
        r.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        sessionIconBox = new FrameLayout(ctx);
        sessionIcon = new Theme.IconView(ctx, "bolt", Theme.ACCENT_CHG);
        sessionIconDown = new Theme.IconView(ctx, "down",
                Theme.ACCENT_DIS);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20));
        ip.gravity = Gravity.CENTER;
        sessionIconBox.addView(sessionIcon, ip);
        sessionIconBox.addView(sessionIconDown, ip);
        sessionIconBox.setLayoutParams(new LinearLayout.LayoutParams(
                Theme.dp(ctx, 40), Theme.dp(ctx, 40)));
        sessionIconBox.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        r.addView(sessionIconBox);
        LinearLayout texts = texts(str(R.string.home_current_session), "");
        sessionSub = (TextView) texts.getChildAt(1);
        addWeighted(r, texts, 12, 8);
        LinearLayout right = Theme.col(ctx);
        sessionDelta = Theme.text(ctx, "", 14.5f, Theme.TEXT, true);
        sessionDelta.setGravity(Gravity.END);
        right.addView(sessionDelta);
        sessionAvg = Theme.text(ctx, "", 12.5f, Theme.FAINT, false);
        sessionAvg.setGravity(Gravity.END);
        Theme.margins(sessionAvg, ctx, 0, 2, 0, 0);
        right.addView(sessionAvg);
        sessionLive = Theme.text(ctx, "", 12, Theme.ACCENT_DIS, false);
        sessionLive.setGravity(Gravity.END);
        Theme.margins(sessionLive, ctx, 0, 2, 0, 0);
        right.addView(sessionLive);
        r.addView(right);
        return r;
    }

    /** History expands in place (the old dead see-all affordance is now
     *  real). Rows build lazily on first expand and rebuild only
     *  when the history itself changed while expanded. */
    private void syncHistory() {
        if (historyHost == null) return;
        List<String> history = sessions.history();
        setTextIfChanged(historySub, history.isEmpty()
                ? str(R.string.home_no_sessions)
                : ctx.getResources().getQuantityString(
                        R.plurals.home_session_count,
                        history.size(), history.size()));
        boolean expanded = state.historyExpanded;
        historyChevron.setText(expanded ? "\u2304" : "\u203A");
        historyRow.setContentDescription(str(R.string.home_history_desc,
                historySub.getText(),
                str(expanded ? R.string.overlay_expanded
                        : R.string.overlay_collapsed)));
        historyHost.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (!expanded) return;
        String signature = history.size() + "|"
                + (history.isEmpty() ? "" : history.get(0));
        if (signature.equals(historySignature)) return;
        historySignature = signature;
        historyHost.removeAllViews();
        if (history.isEmpty()) {
            TextView none = Theme.text(ctx,
                    str(R.string.home_history_empty),
                    12.5f, Theme.FAINT, false);
            Theme.margins(none, ctx, 52, 8, 0, 8);
            historyHost.addView(none);
            return;
        }
        for (String line : history) {
            boolean chg = line.startsWith("Charge");
            historyHost.addView(historySessionRow(chg, line));
        }
    }

    private View historySessionRow(boolean charging, String line) {
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        r.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(Theme.panel(ctx, Theme.withAlpha(
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS, 70),
                999, 0));
        Theme.IconView icon = new Theme.IconView(ctx,
                charging ? "bolt" : "down",
                charging ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 17), Theme.dp(ctx, 17));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        box.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        r.addView(box, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 40), Theme.dp(ctx, 40)));
        LinearLayout texts = texts(str(charging
                ? R.string.home_charging : R.string.home_discharging),
                line);
        addWeighted(r, texts, 12, 8);
        return r;
    }

    /** Slim entry, NO data on the row, nothing read until tapped
     *  inside (owner rule). */
    private View chargerCheckRow() {
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(Theme.panel(ctx, Theme.PANEL, 20, 0));
        r.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 8),
                Theme.dp(ctx, 12), Theme.dp(ctx, 8));
        r.addView(iconBadge("bolt"));
        addWeighted(r, texts(str(R.string.home_charger_check),
                str(R.string.home_charger_check_sub)), 12, 8);
        TextView chev = Theme.text(ctx, "\u203A", 20, Theme.FAINT, false);
        chev.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Theme.margins(chev, ctx, 8, 0, 2, 0);
        r.addView(chev);
        r.setOnClickListener(v -> host.openCharger());
        UiFactory.clickable(r, str(R.string.home_charger_check));
        r.setForeground(UiFactory.rippleFg(ctx, 20));
        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 10));
        r.setLayoutParams(lp);
        return r;
    }

    // ================= shared rows =================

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
        LinearLayout.LayoutParams lp = Theme.full();
        lp.setMargins(0, 0, 0, Theme.dp(ctx, 12));
        parent.addView(c, lp);
        return c;
    }

    private View divider() { return divider(52); }
    private View divider(int indentDp) {
        View d = new View(ctx);
        d.setBackgroundColor(Theme.BORDER_SOFT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, Theme.dp(ctx, 1)));
        lp.setMargins(Theme.dp(ctx, indentDp), Theme.dp(ctx, 2), 0,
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

    /** Label + subtitle column; both wrap so font scale 2.0
     *  never clips. */
    private LinearLayout texts(String label, String sub) {
        LinearLayout col = Theme.col(ctx);
        col.addView(Theme.text(ctx, label, 14.5f, Theme.TEXT, false));
        if (sub != null) {
            TextView sv = Theme.text(ctx, sub, 12.5f, Theme.FAINT, false);
            Theme.margins(sv, ctx, 0, 2, 0, 0);
            col.addView(sv);
        }
        return col;
    }

    /** Display row: optional icon, label (+ optional live sub),
     *  live value right-aligned and wrapping. */
    private View valueRow(String iconKind, int labelRes,
                          TextView[] valOut, TextView[] subOut) {
        LinearLayout r = Theme.row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        r.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        if (iconKind != null) r.addView(iconBadge(iconKind));
        LinearLayout texts = texts(str(labelRes),
                subOut != null ? "" : null);
        addWeighted(r, texts, iconKind == null ? 2 : 12, 8);
        if (subOut != null)
            subOut[0] = (TextView) texts.getChildAt(1);
        TextView v = Theme.text(ctx, "", 14.5f, Theme.TEXT, true);
        v.setGravity(Gravity.END);
        Theme.margins(v, ctx, 10, 0, 2, 0);
        r.addView(v);
        valOut[0] = v;
        return r;
    }

    // ================= live updates =================

    /** 2s foreground tick / Precise callback: text in place
     *  only, scroll untouched. Plug flip recolours in place via
     *  the host accent lerp instead of rebuilding the page. */
    void refreshLive() {
        if (disposed || cellView == null) return;
        Battery b = new Battery(ctx);
        sessions.observeSession(b);
        sessions.observeDaily(b);
        sessions.seedTodayFromSession(b);
        if (b.pluggedIn() != lastPlugged) {
            lastPlugged = b.pluggedIn();
            host.onPlugFlip(b.pluggedIn());
            ensurePreciseIfPlugged(b);
        }
        if (countAnim == null || !countAnim.isRunning())
            setTextIfChanged(heroPct, pctText(b));
        updateValues(b, false);
        refreshSetup();
    }

    private String pctText(Battery b) {
        return b.pct >= 0 ? b.pct + "%" : str(R.string.home_pct_unknown);
    }

    /** Accent lerp finished: reapply captured colours in place. */
    void refreshAccent() {
        if (disposed) return;
        if (heroState != null) heroState.setTextColor(Theme.ACCENT);
        if (heroBadge != null) {
            heroBadge.setTextColor(Theme.ACCENT);
            if (heroBadge.getParent() instanceof View)
                ((View) heroBadge.getParent()).setBackground(
                        Theme.panel(ctx,
                                Theme.withAlpha(Theme.ACCENT, 44), 999, 0));
        }
        if (heroBadgeIcon != null) heroBadgeIcon.setColor(Theme.ACCENT);
        if (progressFill != null)
            progressFill.setBackground(
                    Theme.panel(ctx, Theme.ACCENT, 999, 0));
        if (cellView != null) cellView.invalidate();
        if (overlaySwitch != null) overlaySwitch.invalidate();
        stylePill();
    }

    private String remainingMahText(Battery b) {
        long counter = b.chargeCounterMah();
        long design = store.designMah();
        long remaining;
        if (counter != Long.MIN_VALUE && counter > 0
                && counter <= design * 1.15) remaining = counter;
        else remaining = Math.round(Math.max(0, b.pct) * design / 100.0);
        return str(R.string.home_remaining_value,
                String.format(Locale.US, "%,d", remaining),
                String.format(Locale.US, "%,d", design));
    }

    private void updateValues(Battery b, boolean animateCell) {
        if (cellView == null) return;
        boolean plugged = b.pluggedIn();
        cellView.setState(b.pct, plugged, animateCell);
        if (heroPct != null && (countAnim == null
                || !countAnim.isRunning()))
            setTextIfChanged(heroPct, pctText(b));
        String stateText = str(plugged
                ? (b.pct >= 100 ? R.string.home_full
                        : R.string.home_charging)
                : R.string.home_discharging);
        setTextIfChanged(heroState, stateText);
        setTextIfChanged(heroBadge, stateText);
        setTextIfChanged(heroKey, heroKeyLine(b));
        int pct = Math.max(0, Math.min(100, b.pct));
        LinearLayout.LayoutParams fillLp =
                (LinearLayout.LayoutParams) progressFill.getLayoutParams();
        if (fillLp.weight != pct) {
            fillLp.weight = pct;
            ((LinearLayout.LayoutParams) progressSpacer
                    .getLayoutParams()).weight = 100 - pct;
            progressFill.requestLayout();
        }

        // Subtitle: adapter name/id + Max only when honestly
        // reported (root/Shizuku precise values), else design.
        try {
            String an = Precise.value("adapter_name");
            String aid = Precise.value("adapter_id");
            String amax = Precise.value("adapter_max");
            String who = !an.isEmpty() ? an
                    : !aid.isEmpty() ? "Adapter " + aid : "";
            setTextIfChanged(subtitleView,
                    subtitleText(plugged, who, amax));
        } catch (Throwable t) {
            DebugLog.error("homeSubtitle", t);
        }
        refreshModeRow();

        double amps = b.amps();
        boolean ampsKnown = !Double.isNaN(amps) && b.volts() > 0;
        setTextIfChanged(nowVc, ampsKnown ? b.voltAmp()
                : str(R.string.home_not_reported));
        String ma = Double.isNaN(amps) ? ""
                : str(R.string.home_current_ma,
                        (amps >= 0 ? "+" : "-") + String.format(Locale.US,
                                "%,d", Math.round(Math.abs(amps) * 1000)));
        String inOut = plugged
                ? str(R.string.home_in_plug, b.plugName())
                : str(R.string.home_out_battery);
        setTextIfChanged(nowVcSub, ma.isEmpty()
                ? str(R.string.home_dot_join,
                        str(R.string.home_battery_side), inOut)
                : str(R.string.home_dot_join,
                        str(R.string.home_dot_join,
                                str(R.string.home_battery_side), ma),
                        inOut));
        setTextIfChanged(nowPower, Double.isNaN(b.watts())
                ? str(R.string.home_not_reported)
                : Battery.trim(b.watts(), 1) + " W");
        setTextIfChanged(nowPowerSub, str(plugged
                ? R.string.home_battery_side : R.string.home_discharge));
        setTextIfChanged(nowTemp,
                Battery.trim(b.tempC(), 1) + " \u00b0C");
        setTextIfChanged(nowTempSub, str(b.tempC() >= 42
                ? R.string.home_temp_warm
                : b.tempC() >= 36 ? R.string.home_temp_mild
                        : R.string.home_temp_cool));
        nowTempSub.setTextColor(b.tempC() >= 42
                ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        updateChargerRow(b, plugged);
        setTextIfChanged(nowRemaining, remainingMahText(b));

        updateToday();
        updateHealth(b);
        updateSession(b, plugged);
    }

    /** ONE key line: watts, then ETA. Fully charged / bypass /
     *  measuring states stay honest; unknown watts are omitted,
     *  never placeholder text. */
    private String heroKeyLine(Battery b) {
        String watts = Double.isNaN(b.watts()) ? ""
                : Battery.trim(b.watts(), 1) + "W";
        String eta;
        if (b.pluggedIn()) {
            if (b.pct >= 100) eta = str(R.string.home_fully_charged);
            else if (b.bypass()) eta = str(R.string.home_bypass_charging);
            else {
                long e = sessions.etaMinutes(b, 100);
                eta = e >= 0 ? str(R.string.home_key_full,
                        Battery.duration(e))
                        : str(R.string.home_measuring);
            }
        } else {
            long e = sessions.etaMinutes(b, 0);
            eta = e >= 0 ? str(R.string.home_key_left,
                    Battery.duration(e))
                    : str(R.string.home_measuring);
        }
        return watts.isEmpty() ? eta
                : str(R.string.home_dot_join, watts, eta);
    }

    /** Charger-side only: real live value (root) distinct from
     *  the PD protocol / max contract; battery-side values are
     *  never presented here. Unplugged says so. */
    private void updateChargerRow(Battery b, boolean plugged) {
        if (!plugged) {
            setTextIfChanged(nowCharger, str(R.string.home_not_plugged));
            nowChargerSub.setVisibility(View.GONE);
            return;
        }
        nowChargerSub.setVisibility(View.VISIBLE);
        String pd = Precise.pd();
        String live = Precise.value("charger_live");
        String pdPart = pd != null && (pd.startsWith("PD")
                || pd.startsWith("Charger")) ? pd
                : store.preciseGranted()
                        ? str(R.string.home_no_pd_contract)
                        : !store.shizukuEnabled()
                                ? str(R.string.overlay_shizuku_off_root)
                                : str(R.string.home_grant_pd);
        setTextIfChanged(nowCharger, live.isEmpty() ? pdPart
                : str(R.string.home_charger_live, live, pdPart));
        setTextIfChanged(nowChargerSub, b.chargingLine());
    }

    private void updateToday() {
        setTextIfChanged(todayDate, todayDateText());
        double[] t = sessions.today();
        for (int i = 0; i < t.length; i++) t[i] = Sessions.finite(t[i]);
        setTextIfChanged(todayCharged, fmtMah(t[0]) + " mAh \u00b7 "
                + String.format(Locale.US, "%.1f Wh", t[1]));
        setTextIfChanged(todayUsed, fmtMah(t[2]) + " mAh \u00b7 "
                + String.format(Locale.US, "%.1f Wh", t[3]));
        double netMah = t[0] - t[2], netWh = t[1] - t[3];
        setTextIfChanged(todayNet,
                (netMah >= 0 ? "+" : "-") + fmtMah(Math.abs(netMah))
                        + " mAh \u00b7 " + String.format(Locale.US,
                                "%s%.1f Wh", netWh >= 0 ? "+" : "-",
                                Math.abs(netWh)));
        todayNet.setTextColor(netMah >= 0
                ? Theme.ACCENT_CHG : Theme.ACCENT_DIS);
        double[] st = sessions.todayStats();
        setTextIfChanged(todayAvg, String.format(Locale.US,
                "%,d mA \u00b7 %.1f W \u00b7 %.1f Wh",
                Math.round(st[0]), st[2], t[1]));
        setTextIfChanged(todayAvgDis, String.format(Locale.US,
                "%,d mA \u00b7 %.1f W \u00b7 %.1f Wh",
                Math.round(st[4]), st[6], t[3]));
        setTextIfChanged(todayPeak, String.format(Locale.US,
                "%,.0f mA \u00b7 %.1f W", st[1], st[3]));
        setTextIfChanged(todayPeakDis, String.format(Locale.US,
                "%,.0f mA \u00b7 %.1f W", st[5], st[7]));
    }

    private void updateHealth(Battery b) {
        int hp = sessions.healthPct();
        int actual = sessions.actualMah();
        setTextIfChanged(healthValue, hp < 0
                ? str(R.string.home_health_measuring) : hp + "%");
        setTextIfChanged(healthActual, actual < 0
                ? str(R.string.home_actual_measuring,
                        String.format(Locale.US, "%,d",
                                store.designMah()))
                : str(R.string.home_actual_design_value,
                        String.format(Locale.US, "%,d", actual),
                        String.format(Locale.US, "%,d",
                                store.designMah())));
        setTextIfChanged(healthWear, hp < 0
                ? str(R.string.home_health_measuring)
                : str(R.string.home_wear_loss, Math.max(0, 100 - hp)));
        setTextIfChanged(cyclesValue, b.cycles >= 0
                ? String.valueOf(b.cycles)
                : str(R.string.home_not_reported));
    }

    /** Current session live: state/started/elapsed, mAh delta,
     *  avg W, live time, plus the old Detail values that belong
     *  to the session (ETA 80/100 or 20/empty, speed/drain,
     *  bypass/screen-on, elapsed, avg/peak) as text lines. */
    private void updateSession(Battery b, boolean plugged) {
        boolean sessPlugged = sessions.sessionPlugged();
        int accent = sessPlugged ? Theme.ACCENT_CHG : Theme.ACCENT_DIS;
        sessionIconBox.setBackground(Theme.panel(ctx,
                Theme.withAlpha(accent, 70), 999, 0));
        sessionIcon.setColor(accent);
        sessionIcon.setVisibility(sessPlugged
                ? View.VISIBLE : View.GONE);
        sessionIconDown.setVisibility(sessPlugged
                ? View.GONE : View.VISIBLE);
        setTextIfChanged(sessionSub, str(R.string.home_session_sub,
                str(sessPlugged ? R.string.home_charging
                        : R.string.home_discharging),
                Sessions.startedText(sessions.sessionStartedAt()),
                Battery.duration(sessions.sessionMinutes())));
        long delta = sessions.sessionMahDelta(b);
        setTextIfChanged(sessionDelta, str(R.string.home_session_delta,
                (delta > 0 ? "+" : "")
                        + String.format(Locale.US, "%,d", delta)));
        sessionDelta.setTextColor(accent);
        setTextIfChanged(sessionAvg, str(R.string.home_session_avg,
                (sessPlugged ? "" : "-")
                        + Battery.trim(sessions.avgWatts(), 1)));
        setTextIfChanged(sessionLive, str(R.string.home_live,
                new SimpleDateFormat("HH:mm", Locale.US)
                        .format(new Date())));
        setTextIfChanged(sessionDetail, sessionDetailText(b, plugged));
        syncHistory();
    }

    private String etaText(long minutes) {
        return minutes < 0 ? str(R.string.home_measuring)
                : Battery.duration(minutes);
    }

    private String sessionDetailText(Battery b, boolean plugged) {
        String elapsed = str(R.string.home_elapsed,
                Battery.duration(sessions.sessionMinutes()));
        if (plugged) {
            long e80 = sessions.etaMinutes(b, 80);
            long e100 = sessions.etaMinutes(b, 100);
            double speed = sessions.chargePctPerMin(b);
            String speedText = b.pct >= 100
                    ? str(R.string.home_speed_full)
                    : Double.isNaN(speed)
                            ? str(R.string.home_speed_measuring)
                            : str(R.string.home_speed,
                                    Battery.trim(speed, 2));
            return str(R.string.home_dot_join,
                    str(R.string.home_eta_80, b.pct >= 80
                            ? str(R.string.home_reached) : etaText(e80)),
                    str(R.string.home_eta_100, b.pct >= 100
                            ? str(R.string.home_reached) : etaText(e100)))
                    + "\n" + str(R.string.home_dot_join, speedText,
                            str(R.string.home_bypass_row, str(b.bypass()
                                    ? R.string.home_on
                                    : R.string.home_off)))
                    + " \u00b7 " + elapsed
                    + "\n" + str(R.string.home_avg_peak,
                            Battery.trim(sessions.avgWatts(), 1),
                            Battery.trim(sessions.peakWatts(true), 1));
        }
        long e20 = sessions.etaMinutes(b, 20);
        long e0 = sessions.etaMinutes(b, 0);
        double drain = sessions.drainPerHour(b);
        String drainText = Double.isNaN(drain)
                ? str(R.string.home_drain_measuring)
                : str(R.string.home_drain, Battery.trim(drain, 1));
        return str(R.string.home_dot_join,
                str(R.string.home_eta_20, b.pct <= 20
                        ? str(R.string.home_already_below) : etaText(e20)),
                str(R.string.home_eta_empty, etaText(e0)))
                + "\n" + str(R.string.home_dot_join, drainText,
                        str(R.string.home_screen_on, Battery.duration(
                                sessions.screenOnMinutes())))
                + " \u00b7 " + elapsed
                + "\n" + str(R.string.home_avg_peak,
                        "-" + Battery.trim(sessions.avgWatts(), 1),
                        "-" + Battery.trim(sessions.peakWatts(false), 1));
    }
}
