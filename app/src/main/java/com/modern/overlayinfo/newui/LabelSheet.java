package com.modern.overlayinfo.newui;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * One label's settings sheet (New UI redesign, Phase 1 section
 * 2.2). Replaces the three old places (row To L/C/R pill, colour
 * dialog, animation/visibility/refresh sheet) with one sheet:
 * header (name + live value + switch + close, pinned), Group
 * segmented (per mode), then collapsible Colour / Show when /
 * Animation / Update rate sections (all modes) and Time format
 * for the time label only. Same options, defaults, preference
 * keys and instant-apply paths as before; hex keeps its explicit
 * confirm. Lyrics may sit in any group (no restriction in code,
 * as before). A precise label without root/Shizuku shows the
 * reason plus an Access button; opening the sheet never starts
 * the Shizuku flow by itself.
 *
 * No static Activity/View references: refs are instance state,
 * cleared on dismiss/dispose.
 */
final class LabelSheet {

    /** Callbacks into OverlayScreen / the host Activity. */
    interface Host {
        Context context();
        Store store();
        Metrics metrics();
        Store.Mode editMode();
        /** Persist modes + refresh overlay + preview. */
        void saveEdit();
        void refreshPreview();
        /** Row value/colour for this label, in place. */
        void refreshRow(String id);
        /** Placement/switch changed: rebuild the list behind. */
        void onPlacementChanged();
        String editorValue(String id, Battery b, boolean granted);
        void toast(String message);
        void applyDialogBars(AlertDialog dialog);
        boolean landscapeAdjustActive();
        /** Dismiss first, then open Settings Access. */
        void openAccessSettings();
        void onSheetDismissed(LabelSheet sheet);
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private final String id;
    private final Labels.Def def;
    private boolean disposed = false;

    private AlertDialog dialog;
    private OutlineTextView headerValue;
    private Theme.ToggleView headerSwitch;
    private final List<TextView> groupPills = new ArrayList<>();
    private TextView colourSummary, showSummary, animSummary,
            rateSummary, timeSummary, netSummary;
    private EditText hexView;
    private TextView dynNote;
    private ValueAnimator sampleAnim;

    LabelSheet(Host host, String id) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
        this.id = id;
        this.def = Labels.BY_ID.get(id);
    }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }

    void dispose() {
        disposed = true;
        if (sampleAnim != null) { sampleAnim.cancel(); sampleAnim = null; }
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Throwable ignored) {}
            dialog = null;
        }
        headerValue = null; headerSwitch = null;
        groupPills.clear();
        colourSummary = showSummary = animSummary = null;
        rateSummary = timeSummary = netSummary = null;
        hexView = null; dynNote = null;
    }

    /** Live header value only (foreground tick); no rebuild. */
    void refreshLiveValue() {
        if (disposed || headerValue == null) return;
        String v = host.editorValue(id, new Battery(ctx),
                store.preciseGranted());
        if (!v.equals(String.valueOf(headerValue.getText())))
            headerValue.setText(v);
    }

    // ================= build =================

    void show() {
        if (def == null) return;
        LinearLayout root = Theme.col(ctx);
        root.setBackground(Theme.panel(ctx, Theme.PANEL3, 28, 0));
        root.setPadding(Theme.dp(ctx, 18), Theme.dp(ctx, 8),
                Theme.dp(ctx, 18), Theme.dp(ctx, 18));

        // Drag handle: swipe down to dismiss (close button too).
        FrameLayout handleBox = new FrameLayout(ctx);
        View handle = new View(ctx);
        handle.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 44), Theme.dp(ctx, 5));
        hlp.gravity = Gravity.CENTER;
        handleBox.addView(handle, hlp);
        handleBox.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        UiFactory.clickable(handleBox, str(R.string.overlay_sheet_close));
        attachSwipeDown(handleBox, root);
        root.addView(handleBox, Theme.full());

        root.addView(header());
        root.addView(groupSection());

        ScrollView scroll = new ScrollView(ctx);
        UiFactory.scrollable(scroll);
        LinearLayout content = Theme.col(ctx);
        boolean granted = store.preciseGranted();
        if (def.precise && !granted) content.addView(accessBanner());
        if ("network".equals(id))
            content.addView(networkTimingSection());
        content.addView(colourSection());
        content.addView(showWhenSection());
        content.addView(animationSection());
        content.addView(updateRateSection());
        if ("time".equals(id)) content.addView(timeFormatSection());
        TextView scope = Theme.text(ctx,
                str(R.string.overlay_colour_same), 12, Theme.FAINT, false);
        Theme.margins(scope, ctx, 2, 14, 0, 0);
        content.addView(scope);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog = new AlertDialog.Builder(ctx).setView(root).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Theme.panel(ctx, Theme.PANEL3, 28, 0));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
        }
        dialog.setOnDismissListener(d -> {
            dialog = null;
            host.onSheetDismissed(this);
            dispose();
        });
        dialog.show();
        host.applyDialogBars(dialog);
        if (host.landscapeAdjustActive() && dialog.getWindow() != null
                && Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c =
                    dialog.getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.statusBars()
                    | WindowInsets.Type.navigationBars());
        }
        if (dialog.getWindow() != null)
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (ctx.getResources().getDisplayMetrics()
                            .heightPixels * 0.88f));
        refreshLiveValue();
    }

    private void attachSwipeDown(View handle, final View root) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = Math.max(0, e.getRawY() - downY);
                        root.setTranslationY(dy);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dy = e.getRawY() - downY;
                        root.setTranslationY(0f);
                        if (dy > Theme.dp(ctx, 110) && dialog != null)
                            dialog.dismiss();
                        else if (dy < Theme.dp(ctx, 6))
                            v.performClick();
                        return true;
                    }
                }
                return false;
            }
        });
        handle.setOnClickListener(v -> {
            if (dialog != null) dialog.dismiss();
        });
    }

    private View header() {
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = Theme.col(ctx);
        texts.addView(Theme.text(ctx, def.name, 18, Theme.TEXT, true));
        headerValue = new OutlineTextView(ctx);
        headerValue.setTextSize(13.5f);
        headerValue.setTextColor(LabelColors.resolve(ctx, store, id));
        headerValue.setSingleLine(true);
        headerValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerValue.setFx(true, 70, true, 70);
        headerValue.setCameraDistance(6000f
                * ctx.getResources().getDisplayMetrics().density);
        Theme.margins(headerValue, ctx, 0, 2, 0, 0);
        texts.addView(headerValue);
        head.addView(texts, Theme.lpW(ctx, 1));

        Store.Mode m = host.editMode();
        boolean dimmed = def.precise && !store.preciseGranted();
        headerSwitch = Theme.toggle(ctx, m.isShown(id));
        headerSwitch.setContentDescription(
                str(R.string.overlay_switch_desc, def.name));
        headerSwitch.setEnabled(!dimmed || m.isShown(id));
        headerSwitch.setOnCheckedChangeListener((v, on) -> {
            setShown(on);
        });
        head.addView(headerSwitch);

        TextView close = Theme.smallButton(ctx, "✕", v -> {
            if (dialog != null) dialog.dismiss();
        });
        UiFactory.clickable(close, str(R.string.overlay_sheet_close));
        Theme.margins(close, ctx, 6, 0, 0, 0);
        head.addView(close);
        Theme.margins(head, ctx, 0, 0, 0, 12);
        return head;
    }

    /** Switch semantics as the old row: ON lands Right (Lyrics
     *  Center), OFF removes from whichever group. */
    private void setShown(boolean on) {
        Store.Mode m = host.editMode();
        if (on) {
            if (!m.isShown(id))
                ("lyrics".equals(id) ? m.centerLabels : m.labels).add(id);
        } else m.removeLabel(id);
        host.saveEdit();
        refreshGroupPills();
        host.onPlacementChanged();
    }

    private View groupSection() {
        LinearLayout box = Theme.col(ctx);
        LinearLayout head = Theme.row(ctx);
        head.addView(Theme.text(ctx, str(R.string.overlay_sheet_group),
                14, Theme.TEXT, true), Theme.lpW(ctx, 1));
        head.addView(Theme.text(ctx,
                str(R.string.overlay_sheet_group_sub, host.editMode().name),
                12, Theme.FAINT, false));
        box.addView(head);
        LinearLayout seg = Theme.row(ctx);
        seg.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        seg.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 3),
                Theme.dp(ctx, 3), Theme.dp(ctx, 3));
        Theme.margins(seg, ctx, 0, 8, 0, 4);
        String[] names = {str(R.string.overlay_group_left),
                str(R.string.overlay_group_center),
                str(R.string.overlay_group_right)};
        for (int g = 0; g < 3; g++) {
            final int gg = g;
            TextView pill = segPill(names[g]);
            pill.setOnClickListener(v -> {
                Store.Mode m = host.editMode();
                boolean dimmed = def.precise && !store.preciseGranted();
                if (!m.isShown(id)) {
                    if (dimmed) { // cannot turn on without access
                        host.toast(str(store.shizukuEnabled()
                                ? R.string.overlay_needs_shizuku_root
                                : R.string.overlay_shizuku_off_root));
                        return;
                    }
                    m.groupList(gg).add(id);
                    if (headerSwitch != null)
                        headerSwitch.setChecked(true);
                } else m.moveToGroup(id, gg);
                host.saveEdit();
                refreshGroupPills();
                host.onPlacementChanged();
            });
            groupPills.add(pill);
            seg.addView(pill, Theme.lpW(ctx, 1));
        }
        box.addView(seg);
        refreshGroupPills();
        return box;
    }

    private void refreshGroupPills() {
        Store.Mode m = host.editMode();
        boolean shown = m.isShown(id);
        int group = m.groupOf(id);
        for (int g = 0; g < groupPills.size(); g++)
            refreshSegPill(groupPills.get(g), shown && group == g);
    }

    private View accessBanner() {
        LinearLayout banner = Theme.row(ctx);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(Theme.panel(ctx, Theme.WARN_BG, 14,
                Theme.WARN));
        banner.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 8),
                Theme.dp(ctx, 8), Theme.dp(ctx, 8));
        Theme.margins(banner, ctx, 0, 10, 0, 4);
        banner.addView(Theme.text(ctx, str(store.shizukuEnabled()
                        ? R.string.overlay_needs_shizuku_root
                        : R.string.overlay_shizuku_off_root),
                13.5f, Theme.WARN, true), Theme.lpW(ctx, 1));
        TextView access = Theme.pillButton(ctx,
                str(R.string.overlay_access), false, v -> {
                    if (dialog != null) dialog.dismiss();
                    host.openAccessSettings();
                });
        UiFactory.clickable(access, str(R.string.overlay_access_desc));
        banner.addView(access);
        return banner;
    }

    // ================= collapsible sections =================

    private interface Summary { String get(); }

    private LinearLayout section(String title, String sub,
            Summary summary, TextView[] summaryOut, View body) {
        LinearLayout box = Theme.col(ctx);
        box.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        box.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 6),
                Theme.dp(ctx, 14), Theme.dp(ctx, 6));
        Theme.margins(box, ctx, 0, 10, 0, 0);
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        LinearLayout titles = Theme.col(ctx);
        titles.addView(Theme.text(ctx, title, 14, Theme.TEXT, true));
        if (sub != null)
            titles.addView(Theme.text(ctx, sub, 12, Theme.FAINT, false));
        head.addView(titles, Theme.lpW(ctx, 1));
        TextView sum = Theme.text(ctx, summary.get(), 13, Theme.SUB,
                false);
        sum.setGravity(Gravity.END);
        head.addView(sum);
        summaryOut[0] = sum;
        TextView chevron = Theme.text(ctx, "⌄", 16, Theme.FAINT, true);
        chevron.setGravity(Gravity.CENTER);
        Theme.margins(chevron, ctx, 8, 0, 0, 0);
        head.addView(chevron, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 24), Theme.dp(ctx, 48)));
        body.setVisibility(View.GONE);
        final boolean[] expanded = {false};
        Runnable describe = () -> head.setContentDescription(str(
                R.string.overlay_section_desc, title,
                str(expanded[0] ? R.string.overlay_expanded
                        : R.string.overlay_collapsed)));
        describe.run();
        head.setFocusable(true);
        head.setForeground(UiFactory.rippleFg(ctx, 14));
        head.setOnClickListener(v -> {
            expanded[0] = !expanded[0];
            body.setVisibility(expanded[0] ? View.VISIBLE : View.GONE);
            chevron.setText(expanded[0] ? "⌃" : "⌄");
            describe.run();
        });
        box.addView(head);
        box.addView(body);
        return box;
    }


    // ================= Network timing (network label only) =================

    /** Owner-approved design: section card, Applies to all modes,
     *  three steppers, hide-immediately note. No graph. Values are
     *  global, instant-apply, updated in place (no sheet rebuild). */
    private View networkTimingSection() {
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));
        body.addView(netStepperRow(
                str(R.string.overlay_net_show_above),
                () -> store.netThresholdKbs(),
                v -> store.setNetThresholdKbs(v),
                NetworkStateMachine.MIN_THRESHOLD_KBS,
                NetworkStateMachine.MAX_THRESHOLD_KBS, 5,
                v -> str(R.string.overlay_net_kbs, v)));
        body.addView(netStepperRow(
                str(R.string.overlay_net_hidden_wait),
                () -> store.netHiddenWaitSec(),
                v -> store.setNetHiddenWaitSec(v),
                NetworkStateMachine.MIN_HIDDEN_WAIT_SEC,
                NetworkStateMachine.MAX_HIDDEN_WAIT_SEC, 1,
                v -> str(R.string.overlay_net_sec, v)));
        body.addView(netStepperRow(
                str(R.string.overlay_net_measure_over),
                () -> store.netSampleSec(),
                v -> store.setNetSampleSec(v),
                NetworkStateMachine.MIN_SAMPLE_SEC,
                NetworkStateMachine.MAX_SAMPLE_SEC, 1,
                v -> str(R.string.overlay_net_sec, v)));
        TextView note = Theme.text(ctx,
                str(R.string.overlay_net_hide_note), 12.5f,
                Theme.FAINT, false);
        Theme.margins(note, ctx, 2, 10, 0, 0);
        body.addView(note);
        TextView[] sum = new TextView[1];
        LinearLayout box = section(str(R.string.overlay_net_timing),
                str(R.string.overlay_sheet_all_modes),
                () -> netTimingSummaryText(), sum, body);
        netSummary = sum[0];
        return box;
    }

    private String netTimingSummaryText() {
        return str(R.string.overlay_net_timing_summary,
                store.netThresholdKbs(), store.netHiddenWaitSec(),
                store.netSampleSec());
    }

    private interface NetGet { int get(); }
    private interface NetSet { void set(int v); }
    private interface NetFmt { String fmt(int v); }

    private View netStepperRow(String label, NetGet get, NetSet set,
            int min, int max, int step, NetFmt fmt) {
        LinearLayout row = Theme.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(row, ctx, 0, 4, 0, 4);
        row.addView(Theme.text(ctx, label, 14, Theme.TEXT, false),
                Theme.lpW(ctx, 1));
        TextView value = Theme.text(ctx, fmt.fmt(get.get()), 14,
                Theme.TEXT, true);
        value.setGravity(Gravity.CENTER);
        value.setBackground(Theme.panel(ctx, Theme.PANEL2, 12, 0));
        value.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 8),
                Theme.dp(ctx, 10), Theme.dp(ctx, 8));
        Runnable apply = () -> {
            value.setText(fmt.fmt(get.get()));
            if (netSummary != null)
                netSummary.setText(netTimingSummaryText());
            OverlayService.networkTimingChanged();
            host.refreshPreview();
            host.refreshRow(id);
        };
        TextView minus = Theme.smallButton(ctx, "\u2212", v -> {
            int nv = Math.max(min, get.get() - step);
            if (nv != get.get()) { set.set(nv); apply.run(); }
        });
        minus.setContentDescription(str(R.string.overlay_decrease, label));
        minus.setTextSize(16);
        row.addView(minus, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                Theme.dp(ctx, 92), ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6), 0);
        row.addView(value, vlp);
        TextView plus = Theme.smallButton(ctx, "+", v -> {
            int nv = Math.min(max, get.get() + step);
            if (nv != get.get()) { set.set(nv); apply.run(); }
        });
        plus.setContentDescription(str(R.string.overlay_increase, label));
        plus.setTextSize(16);
        row.addView(plus, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));
        return row;
    }

    // ================= Colour (all modes) =================

    private View colourSection() {
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));
        final String[] curMode = {store.labelColorMode(id)};
        final int[] curColor = {LabelColors.CUSTOM.equals(curMode[0])
                ? store.labelCustomColor(id)
                : LabelColors.resolve(ctx, store, id)};
        String[][] modeDefs = {{LabelColors.DEFAULT,
                str(R.string.overlay_colour_default)},
                {LabelColors.DYNAMIC,
                str(R.string.overlay_colour_dynamic)},
                {LabelColors.CUSTOM,
                str(R.string.overlay_colour_custom)}};
        final List<TextView> modePills = new ArrayList<>();
        final List<View> swatches = new ArrayList<>();
        final LinearLayout customHost = Theme.col(ctx);

        LinearLayout modeRow = Theme.row(ctx);
        modeRow.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        modeRow.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 3),
                Theme.dp(ctx, 3), Theme.dp(ctx, 3));
        body.addView(modeRow);
        dynNote = Theme.text(ctx,
                str(R.string.overlay_colour_dynamic_note),
                12, Theme.FAINT, false);
        Theme.margins(dynNote, ctx, 2, 8, 0, 0);
        body.addView(dynNote);
        Theme.margins(customHost, ctx, 0, 12, 0, 0);
        body.addView(customHost);

        // Palette: 18 swatches, 48dp targets, selected ringed.
        for (int r = 0; r < LabelColors.PALETTE.length; r += 6) {
            LinearLayout prow = Theme.row(ctx);
            for (int i = r; i < Math.min(r + 6,
                    LabelColors.PALETTE.length); i++) {
                final int c = LabelColors.PALETTE[i];
                FrameLayout box = new FrameLayout(ctx);
                View sw = new View(ctx);
                sw.setBackground(Theme.panel(ctx, c, 999,
                        Theme.BORDER_SOFT));
                FrameLayout.LayoutParams swLp =
                        new FrameLayout.LayoutParams(Theme.dp(ctx, 34),
                                Theme.dp(ctx, 34));
                swLp.gravity = Gravity.CENTER;
                box.addView(sw, swLp);
                box.setMinimumHeight(Theme.dp(ctx,
                        UiFactory.MIN_TOUCH_DP));
                UiFactory.clickable(box, str(R.string.overlay_swatch_desc,
                        LabelColors.formatHex(c)));
                box.setOnClickListener(v -> applyLabelColor(
                        LabelColors.CUSTOM, c, curMode, curColor,
                        modePills, modeDefs, customHost, swatches));
                swatches.add(sw);
                prow.addView(box, Theme.lpW(ctx, 1));
            }
            customHost.addView(prow);
        }
        // RGB sliders (instant, as before).
        String[] channels = {str(R.string.overlay_channel_red),
                str(R.string.overlay_channel_green),
                str(R.string.overlay_channel_blue)};
        for (int ch = 0; ch < 3; ch++) {
            final int channel = ch;
            int initial = ch == 0 ? LabelColors.red(curColor[0])
                    : ch == 1 ? LabelColors.green(curColor[0])
                    : LabelColors.blue(curColor[0]);
            customHost.addView(sliderRow(channels[ch], initial, 0, 255,
                    1f, v -> {
                        int c = curColor[0];
                        int nc = LabelColors.rgb(
                                channel == 0 ? Math.round(v)
                                        : LabelColors.red(c),
                                channel == 1 ? Math.round(v)
                                        : LabelColors.green(c),
                                channel == 2 ? Math.round(v)
                                        : LabelColors.blue(c));
                        applyLabelColor(LabelColors.CUSTOM, nc, curMode,
                                curColor, modePills, modeDefs, customHost,
                                swatches);
                    }));
        }
        // Hex entry (explicit confirm, as before).
        LinearLayout hexRow = Theme.row(ctx);
        Theme.margins(hexRow, ctx, 0, 12, 0, 0);
        hexView = new EditText(ctx);
        hexView.setSingleLine(true);
        hexView.setText(LabelColors.formatHex(curColor[0]));
        hexView.setTextColor(Theme.TEXT);
        hexView.setHint(str(R.string.overlay_hex_hint));
        hexView.setHintTextColor(Theme.FAINT);
        hexView.setBackground(Theme.panel(ctx, Theme.PANEL2, 14, 0));
        hexView.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 10),
                Theme.dp(ctx, 12), Theme.dp(ctx, 10));
        hexView.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        hexRow.addView(hexView, Theme.lpW(ctx, 1));
        TextView hexApply = Theme.pillButton(ctx,
                str(R.string.overlay_apply_hex), true, v -> {
                    Integer parsed = LabelColors.parseHex(
                            hexView.getText().toString());
                    if (parsed == null) {
                        host.toast(str(R.string.overlay_use_hex));
                        return;
                    }
                    applyLabelColor(LabelColors.CUSTOM, parsed, curMode,
                            curColor, modePills, modeDefs, customHost,
                            swatches);
                });
        Theme.margins(hexApply, ctx, 10, 0, 0, 0);
        hexRow.addView(hexApply);
        customHost.addView(hexRow);

        for (String[] md : modeDefs) {
            TextView pill = segPill(md[1]);
            pill.setOnClickListener(v -> applyLabelColor(md[0],
                    curColor[0], curMode, curColor, modePills, modeDefs,
                    customHost, swatches));
            modePills.add(pill);
            modeRow.addView(pill, Theme.lpW(ctx, 1));
        }
        refreshColourUi(curMode, curColor, modePills, modeDefs,
                customHost, swatches);

        TextView[] sum = new TextView[1];
        LinearLayout box = section(str(R.string.overlay_sheet_colour),
                str(R.string.overlay_sheet_all_modes),
                () -> colourSummaryText(), sum, body);
        colourSummary = sum[0];
        return box;
    }

    private String colourSummaryText() {
        String mode = store.labelColorMode(id);
        return LabelColors.DYNAMIC.equals(mode)
                ? str(R.string.overlay_colour_dynamic)
                : LabelColors.CUSTOM.equals(mode)
                ? str(R.string.overlay_colour_custom)
                : str(R.string.overlay_colour_default);
    }

    private void refreshColourUi(String[] curMode, int[] curColor,
            List<TextView> modePills, String[][] modeDefs,
            View customHost, List<View> swatches) {
        for (int i = 0; i < modePills.size(); i++)
            refreshSegPill(modePills.get(i),
                    modeDefs[i][0].equals(curMode[0]));
        customHost.setVisibility(LabelColors.CUSTOM.equals(curMode[0])
                ? View.VISIBLE : View.GONE);
        if (dynNote != null) dynNote.setVisibility(
                LabelColors.DYNAMIC.equals(curMode[0])
                        ? View.VISIBLE : View.GONE);
        for (int i = 0; i < swatches.size(); i++) {
            int c = LabelColors.PALETTE[i];
            boolean sel = LabelColors.CUSTOM.equals(curMode[0])
                    && (curColor[0] | 0xFF000000) == c;
            swatches.get(i).setBackground(Theme.panel(ctx, c, 999,
                    sel ? Theme.ACCENT : Theme.BORDER_SOFT));
        }
        if (hexView != null && !hexView.hasFocus())
            hexView.setText(LabelColors.formatHex(curColor[0]));
        if (colourSummary != null)
            colourSummary.setText(colourSummaryText());
    }

    private void applyLabelColor(String mode, int color,
            String[] curMode, int[] curColor, List<TextView> modePills,
            String[][] modeDefs, View customHost, List<View> swatches) {
        curMode[0] = LabelColors.normalizeMode(mode);
        curColor[0] = color;
        store.setLabelColor(id, curMode[0], color);
        if (headerValue != null)
            headerValue.setTextColor(LabelColors.resolve(ctx, store, id));
        refreshColourUi(curMode, curColor, modePills, modeDefs,
                customHost, swatches);
        host.refreshRow(id);
        host.refreshPreview();
        OverlayService.refreshNow();
    }

    // ================= Show when (all modes) =================

    private View showWhenSection() {
        final LabelVisibility.Config vis = store.labelVisibility(id);
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));
        body.addView(sheetHead(str(R.string.overlay_show_label_when)));
        final List<TextView> condRows = new ArrayList<>();
        final LinearLayout thresholdHost = Theme.col(ctx);
        final TextView thresholdUnit = Theme.text(ctx, "", 12.5f,
                Theme.FAINT, false);
        final EditText thresholdInput = new EditText(ctx);
        final TextView visNow = Theme.text(ctx, "", 12.5f, Theme.SUB,
                false);
        Runnable refreshVis = () -> {
            for (int i = 0; i < condRows.size(); i++) {
                boolean sel = LabelVisibility.CONDITIONS[i]
                        .equals(vis.condition);
                styleRadioRow(condRows.get(i), sel,
                        LabelVisibility.LABELS[i]);
            }
            thresholdHost.setVisibility(
                    vis.needsThreshold() ? View.VISIBLE : View.GONE);
            if (vis.condition.startsWith("batt_"))
                thresholdUnit.setText(
                        str(R.string.overlay_threshold_battery));
            else if (vis.needsValue())
                thresholdUnit.setText(
                        str(R.string.overlay_threshold_value));
            Battery b = new Battery(ctx);
            String v = host.metrics().value(id, b);
            String reason = host.metrics().hiddenReason(id, b, v);
            String now = reason != null
                    ? str(R.string.overlay_now_prefix, reason)
                    : str(R.string.overlay_now_visible);
            if ("network".equals(id)
                    && !Battery.networkVisible(Battery.networkTotalBps(),
                            store.netThresholdKbs()))
                now += str(R.string.overlay_also_hidden_network,
                        store.netThresholdKbs());
            if (def.precise && !store.preciseGranted())
                now += str(store.shizukuEnabled()
                        ? R.string.overlay_also_needs_access
                        : R.string.overlay_also_shizuku_off);
            visNow.setText(now);
            if (showSummary != null)
                showSummary.setText(visibilitySummaryText(vis));
        };
        for (int i = 0; i < LabelVisibility.CONDITIONS.length; i++) {
            final String cond = LabelVisibility.CONDITIONS[i];
            TextView row = radioRow(LabelVisibility.LABELS[i]);
            Theme.margins(row, ctx, 0, i == 0 ? 0 : 8, 0, 0);
            row.setOnClickListener(v -> {
                vis.condition = cond;
                vis.threshold = LabelVisibility.clampThreshold(cond,
                        vis.needsThreshold() ? vis.threshold
                                : LabelVisibility.defaultThreshold(cond));
                if (!thresholdInput.hasFocus())
                    thresholdInput.setText(
                            LabelVisibility.trim(vis.threshold));
                store.setLabelVisibility(id, vis);
                refreshVis.run();
                OverlayService.refreshNow();
                host.refreshPreview();
                host.refreshRow(id);
            });
            condRows.add(row);
            body.addView(row, Theme.full());
        }
        Theme.margins(thresholdHost, ctx, 0, 14, 0, 0);
        thresholdHost.addView(Theme.text(ctx,
                str(R.string.overlay_threshold), 12, Theme.SUB, true));
        thresholdInput.setSingleLine(true);
        thresholdInput.setText(LabelVisibility.trim(vis.threshold));
        thresholdInput.setTextColor(Theme.TEXT);
        thresholdInput.setHint(str(R.string.overlay_threshold_hint));
        thresholdInput.setHintTextColor(Theme.FAINT);
        thresholdInput.setBackground(Theme.panel(ctx, Theme.PANEL2, 14, 0));
        thresholdInput.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 10),
                Theme.dp(ctx, 12), Theme.dp(ctx, 10));
        thresholdInput.setMinimumHeight(Theme.dp(ctx,
                UiFactory.MIN_TOUCH_DP));
        thresholdInput.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        Theme.margins(thresholdInput, ctx, 0, 8, 0, 6);
        thresholdHost.addView(thresholdInput, Theme.full());
        thresholdHost.addView(thresholdUnit);
        thresholdInput.addTextChangedListener(
                new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void afterTextChanged(
                    android.text.Editable e) {
                try {
                    double v = Double.parseDouble(e.toString().trim());
                    vis.threshold = LabelVisibility.clampThreshold(
                            vis.condition, v);
                    store.setLabelVisibility(id, vis);
                    refreshVis.run();
                    OverlayService.refreshNow();
                    host.refreshPreview();
                } catch (Exception ignored) {
                    /* keep last valid threshold */
                }
            }
        });
        body.addView(thresholdHost, Theme.full());
        Theme.margins(visNow, ctx, 2, 14, 0, 0);
        body.addView(visNow);
        TextView[] sum = new TextView[1];
        LinearLayout box = section(str(R.string.overlay_sheet_show_when),
                str(R.string.overlay_sheet_all_modes),
                () -> visibilitySummaryText(vis), sum, body);
        showSummary = sum[0];
        refreshVis.run();
        return box;
    }

    private String visibilitySummaryText(LabelVisibility.Config vis) {
        for (int i = 0; i < LabelVisibility.CONDITIONS.length; i++)
            if (LabelVisibility.CONDITIONS[i].equals(vis.condition))
                return LabelVisibility.LABELS[i];
        return LabelVisibility.LABELS[0];
    }

    // ================= Animation (all modes) =================

    private View animationSection() {
        final LabelAnimations.Config cfg = store.labelAnimation(id);
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));

        LinearLayout onRow = Theme.row(ctx);
        Theme.margins(onRow, ctx, 0, 8, 0, 0);
        onRow.addView(Theme.text(ctx, str(R.string.overlay_sheet_animation),
                14, Theme.TEXT, false), Theme.lpW(ctx, 1));
        Theme.ToggleView onSwitch = Theme.toggle(ctx, cfg.on);
        onSwitch.setContentDescription(
                str(R.string.overlay_animation_switch));
        onRow.addView(onSwitch);
        body.addView(onRow);
        onSwitch.setOnCheckedChangeListener((v, on) -> {
            cfg.on = on; saveLabelAnim(cfg);
        });

        body.addView(sheetHead(str(R.string.overlay_trigger)));
        LinearLayout triggerRow = segRow();
        final TextView trigAuto = segPill(str(R.string.overlay_trigger_auto));
        final TextView trigValue = segPill(
                str(R.string.overlay_trigger_value));
        triggerRow.addView(trigAuto, Theme.lpW(ctx, 1));
        triggerRow.addView(trigValue, Theme.lpW(ctx, 1));
        body.addView(triggerRow, Theme.full());

        final LinearLayout autoHost = Theme.col(ctx);
        body.addView(autoHost, Theme.full());
        LinearLayout autoHead = Theme.row(ctx);
        Theme.margins(autoHead, ctx, 0, 12, 0, 0);
        autoHead.addView(Theme.text(ctx,
                str(R.string.overlay_animate_every), 13, Theme.SUB, false),
                Theme.lpW(ctx, 1));
        final TextView autoPill = Theme.text(ctx,
                str(R.string.overlay_sec, cfg.autoSec), 12.5f,
                Theme.ACCENT_DIS, true);
        autoPill.setGravity(Gravity.CENTER);
        autoPill.setBackground(Theme.panel(ctx, Theme.PANEL2, 10,
                Theme.ACCENT_DIS));
        autoPill.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 5),
                Theme.dp(ctx, 10), Theme.dp(ctx, 5));
        autoHead.addView(autoPill);
        autoHost.addView(autoHead);
        final SeekBar autoSlider = heroSlider(cfg.autoSec - 2, 118);
        autoHost.addView(autoSlider, Theme.full());
        final List<TextView> autoChips = new ArrayList<>();
        LinearLayout autoChipRow = Theme.row(ctx);
        final int[] autoSecs = {3, 5, 10, 30, 60};
        for (int i = 0; i < autoSecs.length; i++) {
            final int sec = autoSecs[i];
            TextView chip = sheetChip(sec + "s");
            UiFactory.clickable(chip, str(R.string.overlay_sec, sec));
            chip.setOnClickListener(v -> {
                cfg.autoSec = sec;
                autoSlider.setProgress(sec - 2);
                autoPill.setText(str(R.string.overlay_sec, sec));
                refreshAutoChips(autoChips, autoSecs, cfg);
                saveLabelAnim(cfg);
            });
            autoChips.add(chip);
            LinearLayout.LayoutParams clp = Theme.lpW(ctx, 1);
            if (i < autoSecs.length - 1)
                clp.setMargins(0, 0, Theme.dp(ctx, 8), 0);
            autoChipRow.addView(chip, clp);
        }
        autoHost.addView(autoChipRow, Theme.full());
        autoSlider.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p,
                    boolean fromUser) {
                int sec = p + 2;
                autoPill.setText(str(R.string.overlay_sec, sec));
                if (fromUser) {
                    cfg.autoSec = sec;
                    refreshAutoChips(autoChips, autoSecs, cfg);
                    store.setLabelAnimation(id, cfg);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                OverlayService.refreshNow();
            }
        });
        refreshAutoChips(autoChips, autoSecs, cfg);

        body.addView(sheetHead(str(R.string.overlay_animation_choice)));
        LinearLayout choiceRow = segRow();
        final TextView choiceSet = segPill(
                str(R.string.overlay_set_animation));
        final TextView choiceRandom = segPill(str(R.string.overlay_random));
        choiceRow.addView(choiceSet, Theme.lpW(ctx, 1));
        choiceRow.addView(choiceRandom, Theme.lpW(ctx, 1));
        body.addView(choiceRow, Theme.full());

        final LinearLayout setHost = Theme.col(ctx);
        body.addView(setHost, Theme.full());
        final List<TextView> setChips = new ArrayList<>();
        addTypeChipGrid(setHost, TrafficAnimation.TYPES, setChips,
                type -> {
                    cfg.type = type;
                    refreshSetChips(setChips, cfg);
                    saveLabelAnim(cfg);
                });
        refreshSetChips(setChips, cfg);

        final LinearLayout randomHost = Theme.col(ctx);
        body.addView(randomHost, Theme.full());
        TextView poolNote = Theme.text(ctx,
                str(R.string.overlay_pool_note), 12, Theme.FAINT, false);
        Theme.margins(poolNote, ctx, 2, 10, 0, 0);
        randomHost.addView(poolNote);
        final List<TextView> poolChips = new ArrayList<>();
        addTypeChipGrid(randomHost, TrafficAnimation.EFFECTS, poolChips,
                type -> {
                    if (cfg.pool.contains(type)) {
                        if (cfg.pool.size() <= 1) {
                            host.toast(str(R.string.overlay_keep_one_pool));
                            return;
                        }
                        cfg.pool.remove(type);
                    } else cfg.pool.add(type);
                    cfg.pool = LabelAnimations.sanitizePool(cfg.pool,
                            cfg.pool);
                    refreshPoolChips(poolChips, cfg);
                    saveLabelAnim(cfg);
                });
        refreshPoolChips(poolChips, cfg);

        Runnable refreshChoice = () -> {
            refreshSegPill(choiceSet, !cfg.random);
            refreshSegPill(choiceRandom, cfg.random);
            setHost.setVisibility(cfg.random ? View.GONE : View.VISIBLE);
            randomHost.setVisibility(
                    cfg.random ? View.VISIBLE : View.GONE);
        };
        choiceSet.setOnClickListener(v -> {
            cfg.random = false; refreshChoice.run(); saveLabelAnim(cfg);
        });
        choiceRandom.setOnClickListener(v -> {
            cfg.random = true; refreshChoice.run(); saveLabelAnim(cfg);
        });
        refreshChoice.run();

        Runnable refreshTrigger = () -> {
            refreshSegPill(trigAuto, cfg.autoTrigger());
            refreshSegPill(trigValue, !cfg.autoTrigger());
            autoHost.setVisibility(
                    cfg.autoTrigger() ? View.VISIBLE : View.GONE);
        };
        trigAuto.setOnClickListener(v -> {
            cfg.trigger = LabelAnimations.TRIGGER_AUTO;
            refreshTrigger.run(); saveLabelAnim(cfg);
        });
        trigValue.setOnClickListener(v -> {
            cfg.trigger = LabelAnimations.TRIGGER_VALUE;
            refreshTrigger.run(); saveLabelAnim(cfg);
        });
        refreshTrigger.run();

        LinearLayout speedHead = Theme.row(ctx);
        Theme.margins(speedHead, ctx, 0, 16, 0, 0);
        speedHead.addView(Theme.text(ctx, str(R.string.overlay_speed),
                12, Theme.SUB, true), Theme.lpW(ctx, 1));
        final TextView msPill = Theme.text(ctx,
                str(R.string.overlay_ms, cfg.durationMs()), 12.5f,
                Theme.ACCENT_DIS, true);
        msPill.setGravity(Gravity.CENTER);
        msPill.setBackground(Theme.panel(ctx, Theme.PANEL2, 10,
                Theme.ACCENT_DIS));
        msPill.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 5),
                Theme.dp(ctx, 10), Theme.dp(ctx, 5));
        speedHead.addView(msPill);
        body.addView(speedHead);
        SeekBar speed = heroSlider(cfg.speed, 100);
        speed.setContentDescription(str(R.string.overlay_speed));
        speed.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p,
                    boolean fromUser) {
                msPill.setText(str(R.string.overlay_ms,
                        TrafficAnimation.durationForSpeed(p)));
                if (fromUser) {
                    cfg.speed = p;
                    store.setLabelAnimation(id, cfg);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                OverlayService.refreshNow();
            }
        });
        body.addView(speed, Theme.full());
        LinearLayout speedLabels = Theme.row(ctx);
        speedLabels.addView(Theme.text(ctx, str(R.string.overlay_slow),
                12.5f, Theme.FAINT, false), Theme.lpW(ctx, 1));
        TextView normal = Theme.text(ctx, str(R.string.overlay_normal),
                12.5f, Theme.TEXT, false);
        normal.setGravity(Gravity.CENTER);
        speedLabels.addView(normal, Theme.lpW(ctx, 1));
        TextView fast = Theme.text(ctx, str(R.string.overlay_fast),
                12.5f, Theme.FAINT, false);
        fast.setGravity(Gravity.END);
        speedLabels.addView(fast, Theme.lpW(ctx, 1));
        body.addView(speedLabels);

        TextView previewBtn = Theme.text(ctx, str(R.string.overlay_preview),
                16, Color.rgb(8, 38, 34), true);
        previewBtn.setGravity(Gravity.CENTER);
        previewBtn.setBackground(Theme.gradientPanel(ctx,
                Theme.ACCENT_DIS, Color.rgb(183, 255, 225), 16));
        previewBtn.setPadding(0, Theme.dp(ctx, 14), 0, Theme.dp(ctx, 14));
        previewBtn.setMinimumHeight(Theme.dp(ctx,
                UiFactory.MIN_TOUCH_DP));
        UiFactory.clickable(previewBtn, str(R.string.overlay_preview));
        Theme.margins(previewBtn, ctx, 0, 18, 0, 0);
        previewBtn.setOnClickListener(v -> {
            String picked = cfg.pickType();
            if (!TrafficAnimation.isAnimated(picked))
                picked = TrafficAnimation.BARREL;
            if (headerValue != null)
                animateLabelSample(headerValue, cfg, picked);
            if (!OverlayService.previewLabelAnimation(id, picked))
                host.toast(str(R.string.overlay_off_preview));
        });
        body.addView(previewBtn, Theme.full());

        TextView[] sum = new TextView[1];
        LinearLayout box = section(str(R.string.overlay_sheet_animation),
                str(R.string.overlay_sheet_all_modes),
                () -> animationSummaryText(cfg), sum, body);
        animSummary = sum[0];
        return box;
    }

    private String animationSummaryText(LabelAnimations.Config cfg) {
        if (!cfg.on) return str(R.string.overlay_animation_off);
        if (cfg.random) return str(R.string.overlay_random);
        int idx = java.util.Arrays.asList(TrafficAnimation.TYPES)
                .indexOf(TrafficAnimation.normalize(cfg.type));
        return idx >= 0 ? TrafficAnimation.SHORT_LABELS[idx]
                : TrafficAnimation.SHORT_LABELS[0];
    }

    private void saveLabelAnim(LabelAnimations.Config cfg) {
        store.setLabelAnimation(id, cfg);
        if (animSummary != null)
            animSummary.setText(animationSummaryText(cfg));
        OverlayService.refreshNow();
        host.refreshPreview();
    }

    // ================= Update rate (all modes) =================

    private View updateRateSection() {
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));
        if (!LabelRefresh.configurable(id)) {
            body.addView(Theme.text(ctx,
                    str(R.string.overlay_lyrics_no_refresh),
                    12.5f, Theme.SUB, false));
        } else {
            final List<TextView> refreshRows = new ArrayList<>();
            Runnable refreshRefresh = () -> {
                int cur = store.labelRefreshMs(id);
                for (int i = 0; i < refreshRows.size(); i++) {
                    boolean sel = LabelRefresh.OPTIONS_MS[i] == cur;
                    String note = LabelRefresh.OPTIONS_MS[i]
                            == LabelRefresh.defaultFor(id)
                            ? str(R.string.overlay_default_suffix) : "";
                    styleRadioRow(refreshRows.get(i), sel,
                            LabelRefresh.OPTION_LABELS[i] + note);
                }
                if (rateSummary != null)
                    rateSummary.setText(rateSummaryText());
            };
            for (int i = 0; i < LabelRefresh.OPTIONS_MS.length; i++) {
                final int ms = LabelRefresh.OPTIONS_MS[i];
                TextView row = radioRow(LabelRefresh.OPTION_LABELS[i]);
                Theme.margins(row, ctx, 0, i == 0 ? 0 : 8, 0, 0);
                row.setOnClickListener(v -> {
                    store.setLabelRefreshMs(id, ms);
                    DebugLog.log("SETTINGS", "label refresh " + id
                            + "=" + ms + "ms");
                    refreshRefresh.run();
                    OverlayService.refreshNow();
                    host.refreshPreview();
                });
                refreshRows.add(row);
                body.addView(row, Theme.full());
            }
            TextView note = Theme.text(ctx,
                    str(R.string.overlay_refresh_note),
                    12.5f, Theme.FAINT, false);
            Theme.margins(note, ctx, 2, 14, 0, 0);
            body.addView(note);
            TextView[] sum = new TextView[1];
            LinearLayout box = section(
                    str(R.string.overlay_sheet_update_rate),
                    str(R.string.overlay_sheet_all_modes),
                    () -> rateSummaryText(), sum, body);
            rateSummary = sum[0];
            refreshRefresh.run();
            return box;
        }
        TextView[] sum = new TextView[1];
        LinearLayout box = section(str(R.string.overlay_sheet_update_rate),
                str(R.string.overlay_sheet_all_modes),
                () -> rateSummaryText(), sum, body);
        rateSummary = sum[0];
        return box;
    }

    private String rateSummaryText() {
        if (!LabelRefresh.configurable(id))
            return str(R.string.overlay_sheet_update_rate);
        int cur = store.labelRefreshMs(id);
        for (int i = 0; i < LabelRefresh.OPTIONS_MS.length; i++)
            if (LabelRefresh.OPTIONS_MS[i] == cur)
                return LabelRefresh.OPTION_LABELS[i];
        return LabelRefresh.OPTION_LABELS[0];
    }

    // ================= Time format (time label only) =================

    private View timeFormatSection() {
        LinearLayout body = Theme.col(ctx);
        body.setPadding(0, Theme.dp(ctx, 6), 0, Theme.dp(ctx, 10));
        final List<TextView> fmtRows = new ArrayList<>();
        Runnable refreshFmt = () -> {
            for (int i = 0; i < fmtRows.size(); i++) {
                boolean sel = TimeFormat.IDS[i].equals(store.timeFormat());
                styleRadioRow(fmtRows.get(i), sel, TimeFormat.LABELS[i]
                        + "   " + TimeFormat.example(TimeFormat.IDS[i]));
            }
            if (timeSummary != null)
                timeSummary.setText(timeSummaryText());
        };
        for (int i = 0; i < TimeFormat.IDS.length; i++) {
            final String fmt = TimeFormat.IDS[i];
            TextView row = radioRow(TimeFormat.LABELS[i]);
            Theme.margins(row, ctx, 0, i == 0 ? 0 : 8, 0, 0);
            row.setOnClickListener(v -> {
                store.setTimeFormat(fmt);
                refreshFmt.run();
                refreshLiveValue();
                host.refreshRow(id);
                host.refreshPreview();
                OverlayService.refreshNow();
            });
            fmtRows.add(row);
            body.addView(row, Theme.full());
        }
        TextView[] sum = new TextView[1];
        LinearLayout box = section(
                str(R.string.overlay_sheet_time_format),
                str(R.string.overlay_time_format_sub),
                () -> timeSummaryText(), sum, body);
        timeSummary = sum[0];
        refreshFmt.run();
        return box;
    }

    private String timeSummaryText() {
        for (int i = 0; i < TimeFormat.IDS.length; i++)
            if (TimeFormat.IDS[i].equals(store.timeFormat()))
                return TimeFormat.LABELS[i];
        return TimeFormat.LABELS[0];
    }

    // ================= shared small controls =================

    private TextView sheetHead(String s) {
        TextView t = Theme.text(ctx, s, 12, Theme.SUB, true);
        t.setLetterSpacing(0.08f);
        Theme.margins(t, ctx, 2, 16, 0, 8);
        return t;
    }

    private LinearLayout segRow() {
        LinearLayout row = Theme.row(ctx);
        row.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        row.setPadding(Theme.dp(ctx, 4), Theme.dp(ctx, 4),
                Theme.dp(ctx, 4), Theme.dp(ctx, 4));
        return row;
    }

    private TextView segPill(String s) {
        TextView t = Theme.text(ctx, s, 13, Theme.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(Theme.dp(ctx, 6), Theme.dp(ctx, 9),
                Theme.dp(ctx, 6), Theme.dp(ctx, 9));
        UiFactory.clickable(t, s);
        t.setForeground(UiFactory.rippleFg(ctx, 999));
        return t;
    }

    private void refreshSegPill(TextView pill, boolean sel) {
        pill.setBackground(sel
                ? Theme.gradientPanel(ctx, Theme.ACCENT_DIS,
                        Color.rgb(183, 255, 225), 999)
                : Theme.panel(ctx, Color.TRANSPARENT, 999, 0));
        pill.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
        pill.setTypeface(Typeface.create("sans-serif",
                sel ? Typeface.BOLD : Typeface.NORMAL));
        pill.setSelected(sel);
    }

    private TextView radioRow(String label) {
        TextView row = Theme.text(ctx, label, 13.5f, Theme.TEXT, false);
        row.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 11),
                Theme.dp(ctx, 14), Theme.dp(ctx, 11));
        row.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        row.setGravity(Gravity.CENTER_VERTICAL);
        UiFactory.clickable(row, label);
        return row;
    }

    private void styleRadioRow(TextView row, boolean sel, String label) {
        row.setText((sel ? "✓  " : "○  ") + label);
        row.setContentDescription(label);
        row.setBackground(sel
                ? Theme.gradientPanel(ctx, Theme.ACCENT_DIS,
                        Color.rgb(183, 255, 225), 14)
                : Theme.panel(ctx, Theme.PANEL2, 14, Theme.BORDER_SOFT));
        row.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
        row.setTypeface(Typeface.create("sans-serif",
                sel ? Typeface.BOLD : Typeface.NORMAL));
        row.setSelected(sel);
    }

    private TextView sheetChip(String s) {
        TextView chip = Theme.text(ctx, s, 12, Theme.TEXT, false);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 9),
                Theme.dp(ctx, 3), Theme.dp(ctx, 9));
        chip.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        UiFactory.clickable(chip, s);
        return chip;
    }

    private interface TypePick { void pick(String type); }

    /** 4-per-row chip grid of animation types (as before). */
    private void addTypeChipGrid(LinearLayout host2, String[] types,
            List<TextView> chipsOut, TypePick onPick) {
        for (int start = 0; start < types.length; start += 4) {
            LinearLayout row = Theme.row(ctx);
            Theme.margins(row, ctx, 0, 8, 0, 0);
            for (int i = start; i < Math.min(start + 4, types.length);
                    i++) {
                final String type = types[i];
                int labelIdx = java.util.Arrays.asList(
                        TrafficAnimation.TYPES).indexOf(type);
                TextView chip = sheetChip(
                        TrafficAnimation.SHORT_LABELS[labelIdx]);
                chip.setOnClickListener(v -> onPick.pick(type));
                chipsOut.add(chip);
                LinearLayout.LayoutParams clp = Theme.lpW(ctx, 1);
                if (i % 4 != 3) clp.setMargins(0, 0, Theme.dp(ctx, 8), 0);
                row.addView(chip, clp);
            }
            int inRow = Math.min(4, types.length - start);
            for (int i = inRow; i < 4; i++) {
                View spacer = new View(ctx);
                LinearLayout.LayoutParams slp = Theme.lpW(ctx, 1);
                if (i % 4 != 3) slp.setMargins(0, 0, Theme.dp(ctx, 8), 0);
                row.addView(spacer, slp);
            }
            host2.addView(row, Theme.full());
        }
    }

    private void styleSheetChip(TextView chip, boolean sel, boolean tick) {
        chip.setBackground(sel
                ? Theme.gradientPanel(ctx, Theme.ACCENT_DIS,
                        Color.rgb(183, 255, 225), 999)
                : Theme.panel(ctx, Theme.PANEL2, 999, Theme.BORDER_SOFT));
        chip.setTextColor(sel ? Color.rgb(8, 38, 34) : Theme.TEXT);
        chip.setTypeface(Typeface.create("sans-serif",
                sel ? Typeface.BOLD : Typeface.NORMAL));
        String base = chip.getText().toString().replace("✓ ", "");
        chip.setText(tick && sel ? "✓ " + base : base);
        chip.setSelected(sel);
    }

    private void refreshSetChips(List<TextView> chips,
            LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i),
                    TrafficAnimation.TYPES[i].equals(cfg.type), false);
    }

    private void refreshPoolChips(List<TextView> chips,
            LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i),
                    cfg.pool.contains(TrafficAnimation.EFFECTS[i]), true);
    }

    private void refreshAutoChips(List<TextView> chips, int[] secs,
            LabelAnimations.Config cfg) {
        for (int i = 0; i < chips.size(); i++)
            styleSheetChip(chips.get(i), secs[i] == cfg.autoSec, false);
    }

    private SeekBar heroSlider(int progress, int max) {
        SeekBar bar = new SeekBar(ctx);
        bar.setMax(max);
        bar.setProgress(Math.max(0, Math.min(max, progress)));
        bar.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        bar.setProgressTintList(android.content.res.ColorStateList
                .valueOf(Theme.ACCENT_DIS));
        bar.setThumbTintList(android.content.res.ColorStateList
                .valueOf(Color.WHITE));
        bar.setPadding(0, Theme.dp(ctx, 5), 0, 0);
        return bar;
    }

    private interface SliderListener { void onValue(float v); }

    private View sliderRow(String label, float value, float min,
            float max, float step, SliderListener listener) {
        LinearLayout row = Theme.col(ctx);
        Theme.margins(row, ctx, 0, 10, 0, 0);
        LinearLayout head = Theme.row(ctx);
        head.addView(Theme.text(ctx, label, 13.5f, Theme.TEXT, false),
                Theme.lpW(ctx, 1));
        TextView val = Theme.text(ctx, formatSlider(value, step), 13.5f,
                Theme.TEXT, true);
        head.addView(val);
        row.addView(head);
        SeekBar bar = new SeekBar(ctx);
        bar.setContentDescription(label);
        bar.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        bar.setMax(Math.round((max - min) / step));
        bar.setProgress(Math.round((value - min) / step));
        bar.setProgressTintList(android.content.res.ColorStateList
                .valueOf(Theme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList
                .valueOf(Theme.ACCENT));
        bar.setPadding(0, Theme.dp(ctx, 4), 0, 0);
        bar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                    boolean fromUser) {
                float v = min + p * step;
                val.setText(formatSlider(v, step));
                if (fromUser) listener.onValue(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        row.addView(bar, Theme.full());
        return row;
    }

    private String formatSlider(float v, float step) {
        return step < 1 ? Battery.trim(v, 1)
                : String.valueOf(Math.round(v));
    }

    private void animateLabelSample(final OutlineTextView sample,
            LabelAnimations.Config cfg, String pickedType) {
        final String type = TrafficAnimation.isAnimated(pickedType)
                ? TrafficAnimation.normalize(pickedType)
                : TrafficAnimation.BARREL;
        AnimFx.reset(sample);
        if (sampleAnim != null) sampleAnim.cancel();
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        sampleAnim = a;
        int duration = TrafficAnimation.BOUNCE.equals(type)
                ? TrafficAnimation.bounceDurationMs(cfg.speed)
                : cfg.durationMs();
        a.setDuration(duration);
        if (TrafficAnimation.BOUNCE.equals(type)) {
            // Sheet sample = same exact first Bounce as the overlay.
            a.setInterpolator(
                    new android.view.animation.BounceInterpolator());
            DebugLog.log("ANIM", "bounce start sample origin=preview-sheet"
                    + " scale=0.55->1 alpha=0.35->1 duration=" + duration
                    + "ms pivot=center interpolator=bounce");
        }
        AnimFx.applyValue(sample, type, 0f,
                Math.max(sample.getWidth(), Theme.dp(ctx, 60)),
                ctx.getResources().getDisplayMetrics().density);
        a.addUpdateListener(v -> {
            float p = TrafficAnimation.clampFraction(
                    (Float) v.getAnimatedValue());
            AnimFx.applyValue(sample, type, p,
                    Math.max(sample.getWidth(), Theme.dp(ctx, 60)),
                    ctx.getResources().getDisplayMetrics().density);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(
                    android.animation.Animator anim) {
                AnimFx.reset(sample);
            }
            @Override public void onAnimationCancel(
                    android.animation.Animator anim) {
                AnimFx.reset(sample);
            }
        });
        a.start();
    }
}
