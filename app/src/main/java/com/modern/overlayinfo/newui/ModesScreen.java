package com.modern.overlayinfo.newui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Modes screen (New UI redesign, Phase 1 section 3).
 *
 * Extracted from MainActivity, which stays host/navigation and
 * implements {@link Host} for mode selection (manual-override
 * semantics), the overlay switch and Edit-overlay navigation.
 * No static Activity/View references: every view ref below is
 * instance state, cleared by {@link #dispose()} when the page is
 * released, and the undo-dismiss callback is removed there too.
 *
 * One card per mode including the active one, in stable list
 * order; the Auto switching switch (same auto_mode key and
 * override clearing as the old Auto/Manual segmented) carries a
 * why-active line derived honestly from auto/override/trigger
 * state; the Overlay switch lives in the same top card. The old
 * hero style tiles are gone from here: per-mode font/opacity/
 * outline/shadow/interval/position fields and keys are unchanged
 * and live in Overlay Position &amp; style. No live tick is
 * added: refresh is foreground-only, in place, on resume and on
 * current_mode changes, so scroll and focus survive.
 */
final class ModesScreen implements GameApps.Host {

    /** Callbacks into the host Activity. */
    interface Host {
        Context context();
        Store store();
        /** Manual pick: override semantics + instant overlay;
         *  host refreshes this screen in place when it is open. */
        void selectMode(Store.Mode m);
        /** Overlay ON/OFF with permission handling, synced with
         *  Home and the QS tile. */
        void setOverlay(boolean on);
        /** Go to the Overlay tab editing this mode. */
        void editModeOverlay(Store.Mode m);
        void applyDialogBars(AlertDialog dialog);
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private boolean disposed = false;

    // Live refs (updated in place; nulled by dispose()).
    private Theme.ToggleView autoToggle, overlayToggle;
    private TextView whyText;
    private LinearLayout cardsHost, undoHost;
    private final Map<String, CardRefs> cardRefs = new LinkedHashMap<>();
    private GameApps gameAppsPicker;

    // Delete-undo snapshot: the deleted mode's own modes-JSON
    // object, its list index, and whether it was current.
    private String undoJson, undoName;
    private int undoIndex = -1;
    private boolean undoWasCurrent = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable undoTimeout = this::hideUndoBar;

    private static final class CardRefs {
        LinearLayout card;
        FrameLayout iconBox;
        Theme.IconView icon;
        TextView name, trigger, count, badge;
    }

    ModesScreen(Host host) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
    }

    void dispose() {
        disposed = true;
        handler.removeCallbacks(undoTimeout);
        autoToggle = overlayToggle = null;
        whyText = null;
        cardsHost = undoHost = null;
        cardRefs.clear();
        undoJson = undoName = null;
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
    public void onGameAppsChanged() { refreshInPlace(); }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }

    // ================= build =================

    void build(LinearLayout page) {
        TextView title = Theme.text(ctx, str(R.string.modes_title),
                20, Theme.TEXT, true);
        Theme.margins(title, ctx, 4, 0, 0, 10);
        page.addView(title);

        page.addView(topCard());

        undoHost = Theme.col(ctx);
        page.addView(undoHost);

        cardsHost = Theme.col(ctx);
        page.addView(cardsHost);
        rebuildCards();

        page.addView(addRow());
        refreshInPlace();
    }

    /** Auto switching + why-active line, then the Overlay switch,
     *  in one top card (Phase 1 table: Modes overlay toggle). */
    private View topCard() {
        LinearLayout card = Theme.col(ctx);
        card.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 8),
                Theme.dp(ctx, 13), Theme.dp(ctx, 8));
        LinearLayout.LayoutParams clp = Theme.full();
        clp.setMargins(0, 0, 0, Theme.dp(ctx, 12));
        card.setLayoutParams(clp);

        LinearLayout autoRow = Theme.row(ctx);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        autoRow.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        autoRow.addView(iconBadge("refresh"));
        LinearLayout autoTexts = texts(str(R.string.modes_auto_switching),
                whyLine());
        whyText = subOf(autoTexts);
        autoRow.addView(autoTexts, Theme.lpW(ctx, 1));
        autoToggle = Theme.toggle(ctx, store.autoMode());
        autoToggle.setContentDescription(
                str(R.string.modes_auto_switching));
        autoToggle.setOnCheckedChangeListener((v, on) -> {
            // Same behaviour as the old Auto/Manual segmented:
            // same auto_mode key, override cleared either way,
            // Auto evaluates triggers at once.
            store.putBool("auto_mode", on);
            store.clearAutoOverride();
            if (on) OverlayService.autoCheckNow();
            refreshInPlace();
        });
        autoRow.addView(autoToggle);
        autoRow.setOnClickListener(v -> autoToggle.toggle());
        UiFactory.clickable(autoRow, str(R.string.modes_auto_switching));
        autoRow.setForeground(UiFactory.rippleFg(ctx, 14));
        card.addView(autoRow);

        card.addView(divider());

        LinearLayout overlayRow = Theme.row(ctx);
        overlayRow.setGravity(Gravity.CENTER_VERTICAL);
        overlayRow.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6));
        overlayRow.setMinimumHeight(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        overlayRow.addView(iconBadge("tag"));
        overlayRow.addView(texts(str(R.string.modes_overlay), null),
                Theme.lpW(ctx, 1));
        overlayToggle = Theme.toggle(ctx, store.overlayOn());
        overlayToggle.setContentDescription(str(R.string.modes_overlay));
        overlayToggle.setOnCheckedChangeListener(
                (v, on) -> host.setOverlay(on));
        overlayRow.addView(overlayToggle);
        overlayRow.setOnClickListener(v -> overlayToggle.toggle());
        UiFactory.clickable(overlayRow, str(R.string.modes_overlay));
        overlayRow.setForeground(UiFactory.rippleFg(ctx, 14));
        card.addView(overlayRow);
        return card;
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
        col.addView(Theme.text(ctx, label, 14.5f, Theme.TEXT, false));
        if (sub != null) {
            TextView sv = Theme.text(ctx, sub, 12.5f, Theme.FAINT, false);
            Theme.margins(sv, ctx, 0, 2, 0, 0);
            col.addView(sv);
        }
        return col;
    }

    private static TextView subOf(LinearLayout col) {
        return col.getChildCount() > 1
                && col.getChildAt(1) instanceof TextView
                ? (TextView) col.getChildAt(1) : null;
    }

    // ================= mode cards =================

    private void rebuildCards() {
        if (cardsHost == null) return;
        cardsHost.removeAllViews();
        cardRefs.clear();
        for (Store.Mode m : store.modes)
            cardsHost.addView(modeCard(m));
        syncCards();
    }

    private View modeCard(Store.Mode m) {
        CardRefs refs = new CardRefs();
        LinearLayout c = Theme.row(ctx);
        refs.card = c;
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 12),
                Theme.dp(ctx, 6), Theme.dp(ctx, 12));
        c.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        LinearLayout.LayoutParams clp = Theme.full();
        clp.setMargins(0, 0, 0, Theme.dp(ctx, 10));
        c.setLayoutParams(clp);

        FrameLayout iconBox = new FrameLayout(ctx);
        refs.iconBox = iconBox;
        Theme.IconView icon = new Theme.IconView(ctx, modeIconKind(m),
                Theme.ACCENT);
        refs.icon = icon;
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 24), Theme.dp(ctx, 24));
        ip.gravity = Gravity.CENTER;
        iconBox.addView(icon, ip);
        iconBox.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        c.addView(iconBox, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 48), Theme.dp(ctx, 48)));

        LinearLayout titles = Theme.col(ctx);
        Theme.margins(titles, ctx, 13, 0, 6, 0);
        refs.name = Theme.text(ctx, m.name, 16, Theme.TEXT, true);
        titles.addView(refs.name);
        refs.trigger = Theme.text(ctx, triggerWords(m), 12.5f,
                Theme.SUB, false);
        Theme.margins(refs.trigger, ctx, 0, 3, 0, 0);
        titles.addView(refs.trigger);
        c.addView(titles, Theme.lpW(ctx, 1));

        LinearLayout right = Theme.col(ctx);
        right.setGravity(Gravity.END);
        refs.count = Theme.text(ctx, labelCount(m), 12, Theme.FAINT,
                false);
        refs.count.setGravity(Gravity.END);
        refs.count.setBackground(Theme.panel(ctx, Theme.PANEL3, 999, 0));
        refs.count.setPadding(Theme.dp(ctx, 8), Theme.dp(ctx, 3),
                Theme.dp(ctx, 8), Theme.dp(ctx, 3));
        right.addView(refs.count);
        // Active state is text, never colour alone.
        refs.badge = Theme.text(ctx, str(R.string.modes_active), 12,
                Theme.DARK, true);
        refs.badge.setGravity(Gravity.CENTER);
        refs.badge.setBackground(Theme.panel(ctx, Theme.ACCENT, 999, 0));
        refs.badge.setPadding(Theme.dp(ctx, 9), Theme.dp(ctx, 4),
                Theme.dp(ctx, 9), Theme.dp(ctx, 4));
        Theme.margins(refs.badge, ctx, 0, 6, 0, 0);
        right.addView(refs.badge);
        c.addView(right);

        Theme.IconView dots = new Theme.IconView(ctx, "dotsv",
                Theme.FAINT);
        dots.setPadding(Theme.dp(ctx, 4), Theme.dp(ctx, 10),
                Theme.dp(ctx, 4), Theme.dp(ctx, 10));
        dots.setOnClickListener(v -> modeMenu(v, m));
        UiFactory.clickable(dots, str(R.string.modes_menu_desc, m.name));
        dots.setForeground(UiFactory.rippleFg(ctx, 999));
        c.addView(dots, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));

        // Tap selects, with the existing manual-override semantics
        // (tapping the active card pins it as an override).
        c.setOnClickListener(v -> host.selectMode(m));
        UiFactory.clickable(c, cardDesc(m, false));
        c.setForeground(UiFactory.rippleFg(ctx, 20));
        cardRefs.put(m.id, refs);
        return c;
    }

    private String labelCount(Store.Mode m) {
        int n = m.shownCount();
        return ctx.getResources().getQuantityString(
                R.plurals.modes_label_count, n, n);
    }

    private String cardDesc(Store.Mode m, boolean active) {
        return str(R.string.modes_card_desc, m.name, triggerWords(m),
                labelCount(m))
                + (active ? str(R.string.modes_card_active_suffix) : "");
    }

    static String modeIconKind(Store.Mode m) {
        switch (m.type) {
            case "landscape": return "image";
            case "charging": return "bolt";
            case "gaming": return "game";
            case "custom": return "sliders";
            default: return "home";
        }
    }

    private View addRow() {
        LinearLayout addRow = Theme.row(ctx);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable addBg =
                Theme.panel(ctx, android.graphics.Color.TRANSPARENT, 20,
                        Theme.FAINT);
        addBg.setStroke(Math.max(1, Theme.dp(ctx, 1)), Theme.FAINT,
                Theme.dp(ctx, 5), Theme.dp(ctx, 4));
        addRow.setBackground(addBg);
        addRow.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 12),
                Theme.dp(ctx, 14), Theme.dp(ctx, 12));
        addRow.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        FrameLayout plusBox = new FrameLayout(ctx);
        plusBox.setBackground(Theme.panel(ctx,
                android.graphics.Color.TRANSPARENT, 999, Theme.ACCENT));
        Theme.IconView plus = new Theme.IconView(ctx, "plus",
                Theme.ACCENT);
        FrameLayout.LayoutParams pip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 17), Theme.dp(ctx, 17));
        pip.gravity = Gravity.CENTER;
        plusBox.addView(plus, pip);
        plusBox.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addRow.addView(plusBox, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 34), Theme.dp(ctx, 34)));
        LinearLayout addTexts = Theme.col(ctx);
        Theme.margins(addTexts, ctx, 12, 0, 0, 0);
        addTexts.addView(Theme.text(ctx, str(R.string.modes_add), 15,
                Theme.TEXT, true));
        addTexts.addView(Theme.text(ctx, str(R.string.modes_add_sub),
                12.5f, Theme.SUB, false));
        addRow.addView(addTexts, Theme.lpW(ctx, 1));
        addRow.setOnClickListener(v -> addModeDialog());
        UiFactory.clickable(addRow, str(R.string.modes_add));
        addRow.setForeground(UiFactory.rippleFg(ctx, 20));
        LinearLayout.LayoutParams addLp = Theme.full();
        addLp.setMargins(0, Theme.dp(ctx, 2), 0, Theme.dp(ctx, 10));
        addRow.setLayoutParams(addLp);
        return addRow;
    }

    // ================= in-place refresh =================

    /** Foreground-only refresh: switches, why line and card
     *  active state/counts in place. No page rebuild, no timer;
     *  scroll, focus and the undo bar survive. */
    void refreshInPlace() {
        if (disposed) return;
        if (autoToggle != null)
            autoToggle.setChecked(store.autoMode()); // no notify
        refreshOverlayToggle();
        if (whyText != null) whyText.setText(whyLine());
        syncCards();
    }

    void refreshOverlayToggle() {
        if (disposed || overlayToggle == null) return;
        overlayToggle.setChecked(store.overlayOn()); // no notify
    }

    private void syncCards() {
        if (cardsHost == null) return;
        List<String> ids = new ArrayList<>();
        for (Store.Mode m : store.modes) ids.add(m.id);
        if (!ids.equals(new ArrayList<>(cardRefs.keySet()))) {
            rebuildCards();
            return;
        }
        String currentId = store.currentModeId();
        for (Store.Mode m : store.modes) {
            CardRefs refs = cardRefs.get(m.id);
            if (refs == null) continue;
            boolean active = m.id.equals(currentId);
            refs.name.setText(m.name);
            refs.trigger.setText(triggerWords(m));
            refs.count.setText(labelCount(m));
            refs.badge.setVisibility(active ? View.VISIBLE : View.GONE);
            refs.card.setBackground(Theme.panel(ctx,
                    active ? Theme.PANEL2 : Theme.PANEL, 20,
                    active ? Theme.ACCENT : Theme.BORDER_SOFT));
            refs.iconBox.setBackground(Theme.panel(ctx,
                    active ? Theme.ACCENT : Theme.PANEL2, 14, 0));
            refs.icon.setColor(active ? Theme.DARK : Theme.ACCENT);
            refs.card.setContentDescription(cardDesc(m, active));
        }
    }

    // ================= why-active =================

    // Why-reason codes (pure, JVM-testable).
    static final int WHY_MANUAL = 0;
    static final int WHY_OVERRIDE = 1;
    static final int WHY_NO_TRIGGER = 2;
    static final int WHY_SIDEWAYS = 3;
    static final int WHY_PLUGGED = 4;
    static final int WHY_CUSTOM_TRIGGER = 5;
    static final int WHY_AUTO = 6;

    /**
     * Honest why-active derivation. A reason is only claimed when
     * the observable state proves it: Manual when Auto is off, a
     * live manual override, the current mode's own trigger
     * matching now, or Normal with no checkable trigger matching
     * (while this screen is foreground a game/app trigger cannot
     * be matching, and Charging is sticky-only, never a
     * candidate). Anything else is plain "Auto" -- never invented.
     */
    static int whyReason(boolean auto, boolean overrideActive,
                         String currentType, boolean landscape,
                         boolean plugged,
                         boolean currentCustomTriggerMatches,
                         boolean anyCheckableTriggerMatches) {
        if (!auto) return WHY_MANUAL;
        if (overrideActive) return WHY_OVERRIDE;
        if ("landscape".equals(currentType) && landscape)
            return WHY_SIDEWAYS;
        if ("charging".equals(currentType) && plugged)
            return WHY_PLUGGED;
        if ("custom".equals(currentType)
                && currentCustomTriggerMatches)
            return WHY_CUSTOM_TRIGGER;
        if ("normal".equals(currentType)
                && !anyCheckableTriggerMatches)
            return WHY_NO_TRIGGER;
        return WHY_AUTO;
    }

    private String whyLine() {
        Store.Mode current = store.currentMode();
        boolean auto = store.autoMode();
        long until = store.autoOverrideUntil();
        boolean overrideActive = auto
                && current.id.equals(store.autoOverrideMode())
                && until > System.currentTimeMillis();
        Battery b = new Battery(ctx);
        boolean landscape = ctx.getResources().getConfiguration()
                .orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean plugged = b.pluggedIn();
        boolean customMatches = "custom".equals(current.type)
                && triggerMatchesNow(current, b, landscape, plugged);
        boolean anyCheckable = landscape
                && "landscape".equals(store.byType("landscape").type);
        if (!anyCheckable) {
            for (Store.Mode m : store.modes) {
                if ("custom".equals(m.type)
                        && triggerMatchesNow(m, b, landscape, plugged)) {
                    anyCheckable = true;
                    break;
                }
            }
        }
        switch (whyReason(auto, overrideActive, current.type,
                landscape, plugged, customMatches, anyCheckable)) {
            case WHY_MANUAL:
                return str(R.string.modes_why_manual, current.name);
            case WHY_OVERRIDE:
                return str(R.string.modes_why_override, current.name,
                        overrideUntilText(until));
            case WHY_NO_TRIGGER:
                return str(R.string.modes_why_no_trigger, current.name);
            case WHY_SIDEWAYS:
                return str(R.string.modes_why_sideways, current.name);
            case WHY_PLUGGED:
                return str(R.string.modes_why_plugged, current.name);
            case WHY_CUSTOM_TRIGGER:
                return str(R.string.modes_why_trigger, current.name,
                        triggerWords(current));
            default:
                return str(R.string.modes_why_auto, current.name);
        }
    }

    private String overrideUntilText(long untilMs) {
        String pattern = TimeFormat.is24Hour(store.timeFormat())
                ? "HH:mm" : "h:mm a";
        return new SimpleDateFormat(pattern, Locale.US)
                .format(new Date(untilMs));
    }

    /** Custom trigger against state observable from this screen.
     *  An app trigger can only match this app itself while Modes
     *  is foreground. Mirrors OverlayService.triggerMatches. */
    private boolean triggerMatchesNow(Store.Mode m, Battery b,
                                      boolean landscape,
                                      boolean plugged) {
        switch (m.trigger) {
            case "app":
                return ctx.getPackageName().equals(m.triggerValue);
            case "landscape": return landscape;
            case "portrait": return !landscape;
            case "charger": return plugged;
            case "battery_below": {
                int p = parsePercent(m.triggerValue);
                return p > 0 && b.pct >= 0 && b.pct < p;
            }
            case "battery_above": {
                int p = parsePercent(m.triggerValue);
                return p > 0 && b.pct >= p;
            }
            default: return false; // manual
        }
    }

    /** Trigger in plain words, from the mode's actual type
     *  (built-ins) or trigger (custom). */
    String triggerWords(Store.Mode m) {
        switch (m.type) {
            case "normal": return str(R.string.modes_trigger_fallback);
            case "landscape":
                return str(R.string.modes_trigger_sideways);
            case "charging": return str(R.string.modes_trigger_plugged);
            case "gaming": {
                int n = GameApps.parsePackages(
                        store.getStr("game_packages", "")).size();
                return n == 0 ? str(R.string.modes_trigger_game)
                        : ctx.getResources().getQuantityString(
                                R.plurals.modes_trigger_game_count,
                                n, n);
            }
            default: break;
        }
        switch (m.trigger) {
            case "app":
                return m.triggerValue == null
                        || m.triggerValue.trim().isEmpty()
                        ? str(R.string.modes_trigger_app_unset)
                        : str(R.string.modes_trigger_app,
                                m.triggerValue.trim());
            case "landscape":
                return str(R.string.modes_trigger_sideways);
            case "portrait":
                return str(R.string.modes_trigger_upright);
            case "charger":
                return str(R.string.modes_trigger_plugged);
            case "battery_below": {
                int p = parsePercent(m.triggerValue);
                return p > 0 ? str(R.string.modes_trigger_below, p)
                        : str(R.string.modes_trigger_below_unset);
            }
            case "battery_above": {
                int p = parsePercent(m.triggerValue);
                return p > 0 ? str(R.string.modes_trigger_above, p)
                        : str(R.string.modes_trigger_above_unset);
            }
            default:
                return str(R.string.modes_trigger_manual);
        }
    }

    /** Percent 1..100, else -1. Pure, JVM-testable. */
    static int parsePercent(String s) {
        if (s == null) return -1;
        try {
            int p = Integer.parseInt(s.trim());
            return p >= 1 && p <= 100 ? p : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Non-empty dotted package name, no whitespace. Pure. */
    static boolean validPackage(String s) {
        if (s == null) return false;
        String v = s.trim();
        if (v.isEmpty() || !v.contains(".")) return false;
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (!(Character.isLetterOrDigit(ch) || ch == '.' || ch == '_'))
                return false;
        }
        return !v.startsWith(".") && !v.endsWith(".")
                && !v.contains("..");
    }

    // ================= card menu / dialogs =================

    private void modeMenu(View anchor, Store.Mode m) {
        boolean custom = "custom".equals(m.type);
        PopupMenu menu = new PopupMenu(ctx, anchor);
        menu.getMenu().add(0, 1, 0,
                str(R.string.modes_menu_edit_overlay));
        menu.getMenu().add(0, 2, 1, str(R.string.modes_menu_rename));
        menu.getMenu().add(0, 3, 2,
                str(R.string.modes_menu_duplicate));
        if (custom) {
            menu.getMenu().add(0, 4, 3,
                    str(R.string.modes_menu_change_trigger));
            menu.getMenu().add(0, 5, 4,
                    str(R.string.modes_menu_delete));
        }
        if ("gaming".equals(m.type))
            menu.getMenu().add(0, 6, 5,
                    str(R.string.modes_menu_choose_game_apps));
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: host.editModeOverlay(m); break;
                case 2: renameMode(m); break;
                case 3: {
                    Store.Mode copy = m.copy(
                            "custom" + System.currentTimeMillis(),
                            str(R.string.modes_copy_name, m.name));
                    store.modes.add(copy);
                    store.saveModes();
                    rebuildCards();
                    refreshInPlace();
                    break;
                }
                case 4: chooseTrigger(m); break;
                case 5: confirmDelete(m); break;
                case 6: {
                    if (gameAppsPicker != null)
                        gameAppsPicker.dispose();
                    gameAppsPicker = new GameApps(this);
                    gameAppsPicker.show();
                    break;
                }
            }
            return true;
        });
        menu.show();
    }

    private void renameMode(Store.Mode m) {
        EditText input = new EditText(ctx);
        input.setText(m.name);
        input.setSelection(m.name.length());
        input.setContentDescription(str(R.string.modes_rename_title));
        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.modes_rename_title))
                .setView(input)
                .setPositiveButton(str(R.string.settings_save), null)
                .setNegativeButton(str(R.string.settings_cancel), null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(
                AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                // Inline error, dialog stays (was: silently ignored).
                input.setError(str(R.string.modes_name_empty_error));
                return;
            }
            m.name = name;
            store.saveModes();
            dialog.dismiss();
            rebuildCards();
            refreshInPlace();
        }));
        dialog.show();
    }

    private void addModeDialog() {
        String[] options = {str(R.string.modes_add_scratch),
                str(R.string.modes_add_copy_current)};
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.modes_add))
                .setItems(options, (d, which) -> {
                    Store.Mode m;
                    if (which == 1) {
                        m = store.currentMode().copy(
                                "custom" + System.currentTimeMillis(),
                                str(R.string.modes_new_mode));
                    } else {
                        m = new Store.Mode();
                        m.id = "custom" + System.currentTimeMillis();
                        m.name = str(R.string.modes_new_mode);
                        m.type = "custom";
                        m.labels = new ArrayList<>(Arrays.asList(
                                "batt_pct", "batt_temp", "time"));
                    }
                    store.modes.add(m);
                    store.saveModes();
                    rebuildCards();
                    refreshInPlace();
                    renameMode(m);
                }).show();
    }

    private void chooseTrigger(Store.Mode m) {
        String[] triggers = {"manual", "app", "landscape", "portrait",
                "charger", "battery_below", "battery_above"};
        String[] labels = {
                str(R.string.modes_trigger_opt_manual),
                str(R.string.modes_trigger_opt_app),
                str(R.string.modes_trigger_opt_landscape),
                str(R.string.modes_trigger_opt_portrait),
                str(R.string.modes_trigger_opt_charger),
                str(R.string.modes_trigger_opt_below),
                str(R.string.modes_trigger_opt_above)};
        int checked = Arrays.asList(triggers).indexOf(m.trigger);
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.modes_trigger_title, m.name))
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    String trigger = triggers[which];
                    if ("app".equals(trigger)
                            || trigger.startsWith("battery")) {
                        triggerValueDialog(m, trigger, labels[which]);
                    } else {
                        applyTrigger(m, trigger, m.triggerValue);
                    }
                }).show();
    }

    /** Value step: the trigger is only applied on a valid Save.
     *  Cancelling leaves the old trigger untouched (the old code
     *  mutated it in memory before the value dialog). */
    private void triggerValueDialog(Store.Mode m, String trigger,
                                    String title) {
        boolean app = "app".equals(trigger);
        EditText input = new EditText(ctx);
        input.setHint(str(app ? R.string.modes_package_hint
                : R.string.modes_percent_hint));
        if (!app) input.setInputType(InputType.TYPE_CLASS_NUMBER);
        // Prefill only a value of the same kind.
        boolean sameKind = app == "app".equals(m.trigger)
                && (app || m.trigger.startsWith("battery"));
        if (sameKind) {
            input.setText(m.triggerValue);
            input.setSelection(input.getText().length());
        }
        input.setContentDescription(title);
        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(input)
                .setPositiveButton(str(R.string.settings_save), null)
                .setNegativeButton(str(R.string.settings_cancel), null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(
                AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String value = input.getText().toString().trim();
            if (app && !validPackage(value)) {
                input.setError(str(R.string.modes_package_error));
                return;
            }
            if (!app && parsePercent(value) < 0) {
                input.setError(str(R.string.modes_percent_error));
                return;
            }
            dialog.dismiss();
            applyTrigger(m, trigger,
                    app ? value : String.valueOf(parsePercent(value)));
        }));
        dialog.show();
    }

    private void applyTrigger(Store.Mode m, String trigger,
                              String value) {
        m.trigger = trigger;
        m.triggerValue = value == null ? "" : value;
        store.saveModes();
        // Instant: a newly matching trigger applies now, not at
        // the next auto-check tick.
        OverlayService.autoCheckNow();
        rebuildCards();
        refreshInPlace();
    }

    // ================= delete + undo =================

    private void confirmDelete(Store.Mode m) {
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.modes_delete_title, m.name))
                .setMessage(str(R.string.modes_delete_message))
                .setPositiveButton(str(R.string.modes_menu_delete),
                        (d, w) -> deleteMode(m))
                .setNegativeButton(str(R.string.settings_cancel), null)
                .show();
    }

    private void deleteMode(Store.Mode m) {
        // Snapshot first: the mode's modes-JSON object restores
        // labels, style and trigger exactly on Undo.
        try {
            undoJson = m.toJson().toString();
        } catch (Exception e) {
            undoJson = null;
        }
        undoName = m.name;
        undoIndex = store.modes.indexOf(m);
        undoWasCurrent = m.id.equals(store.currentModeId());
        store.modes.remove(m);
        if (undoWasCurrent) store.setCurrentMode("normal");
        store.saveModes();
        OverlayService.modeChangedNow();
        rebuildCards();
        refreshInPlace();
        showUndoBar();
    }

    private void showUndoBar() {
        hideUndoBar();
        if (undoHost == null || undoJson == null) return;
        LinearLayout bar = Theme.row(ctx);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Theme.panel(ctx, Theme.PANEL2, 16,
                Theme.BORDER_SOFT));
        bar.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 6),
                Theme.dp(ctx, 6), Theme.dp(ctx, 6));
        bar.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        LinearLayout.LayoutParams blp = Theme.full();
        blp.setMargins(0, 0, 0, Theme.dp(ctx, 10));
        bar.setLayoutParams(blp);
        bar.addView(Theme.text(ctx,
                str(R.string.modes_deleted, undoName), 14, Theme.TEXT,
                false), Theme.lpW(ctx, 1));
        TextView undo = Theme.text(ctx, str(R.string.modes_undo), 14,
                Theme.ACCENT, true);
        undo.setGravity(Gravity.CENTER);
        undo.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 10),
                Theme.dp(ctx, 12), Theme.dp(ctx, 10));
        undo.setOnClickListener(v -> undoDelete());
        UiFactory.clickable(undo, str(R.string.modes_undo));
        undo.setBackground(UiFactory.rippleBg(ctx,
                android.graphics.Color.TRANSPARENT, 12, 0));
        bar.addView(undo);
        TextView dismiss = Theme.text(ctx, "✕", 14, Theme.FAINT, false);
        dismiss.setGravity(Gravity.CENTER);
        dismiss.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 10),
                Theme.dp(ctx, 10), Theme.dp(ctx, 10));
        dismiss.setOnClickListener(v -> hideUndoBar());
        UiFactory.clickable(dismiss, str(R.string.modes_dismiss));
        dismiss.setForeground(UiFactory.rippleFg(ctx, 999));
        bar.addView(dismiss);
        undoHost.addView(bar);
        // Foreground-only: removed on dispose, never background work.
        handler.postDelayed(undoTimeout, 10000);
    }

    private void hideUndoBar() {
        handler.removeCallbacks(undoTimeout);
        if (undoHost != null) undoHost.removeAllViews();
    }

    private void undoDelete() {
        if (undoJson == null) return;
        try {
            Store.Mode restored = Store.Mode.fromJson(
                    new JSONObject(undoJson));
            boolean exists = false;
            for (Store.Mode m : store.modes)
                if (m.id.equals(restored.id)) exists = true;
            if (!exists) {
                int at = Math.max(0, Math.min(undoIndex,
                        store.modes.size()));
                store.modes.add(at, restored);
                store.saveModes();
                // Restore as current only if delete's fallback is
                // still current; a newer manual pick wins.
                if (undoWasCurrent
                        && "normal".equals(store.currentModeId())) {
                    store.setCurrentMode(restored.id);
                    OverlayService.modeChangedNow();
                }
            }
        } catch (Exception ignored) {
            // Snapshot was written by toJson above; a parse failure
            // leaves the delete in place rather than guessing.
        }
        undoJson = null;
        hideUndoBar();
        rebuildCards();
        refreshInPlace();
    }
}
