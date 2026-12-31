package com.modern.overlayinfo.newui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Overlay tab (New UI redesign, Phase 1 section 2): the old
 * Labels page renamed, with a pinned live preview, scrolling
 * mode chips, and Labels | Position &amp; style segments. The
 * Position &amp; style segment replaces the floating Adjust
 * button + Adjust sheet; the Landscape preview switch (Gaming /
 * Landscape modes, v1.1.2) enters the fullscreen landscape flow
 * (host-owned; Landscape defaults ON as before, Gaming OFF), and
 * leaving the segment, switching mode, Back or switching tab
 * restores portrait + the previous mode.
 *
 * Label rows are only drag handle + name/live value (or hidden
 * reason) + switch, plus an Access button on a precise row
 * without root/Shizuku. Tapping a row opens {@link LabelSheet};
 * it never starts the Shizuku flow by itself. All 41 label IDs,
 * preference keys, defaults and per-mode fields are unchanged.
 * Live updates change text in place only: scroll, search text,
 * focus and drag state survive the foreground tick.
 *
 * No static Activity/View references: view refs are instance
 * state cleared by {@link #dispose()}; session state (segment,
 * filter, search, preview background, adjust group/step) lives
 * in {@link State}, owned by the host across tab switches.
 */
final class OverlayScreen implements LabelSheet.Host {

    static final int SEG_LABELS = 0, SEG_POSITION = 1;
    static final int FILTER_ON = 0, FILTER_ALL = 1, FILTER_NEEDS = 2;

    /** Session state that survives leaving/returning to the tab. */
    static final class State {
        int segment = SEG_LABELS;
        int filter = FILTER_ON;
        String search = "";
        boolean previewLight = false;
        int adjustGroup = Store.Mode.GROUP_RIGHT;
        int stepSize = 5;
        final Set<String> collapsedCategories = new HashSet<>();
    }

    /** Callbacks into the host Activity. */
    interface Host {
        Context context();
        Store store();
        Metrics metrics();
        String editModeId();
        void setEditModeId(String id);
        void toast(String message);
        /** Open a sub-page; Back returns to the Overlay tab. */
        void openSubPage(String name);
        void openAccessSettings();
        void enterLandscapeAdjust();
        void exitLandscapeAdjust();
        boolean landscapeAdjustActive();
        void applyDialogBars(AlertDialog dialog);
        void reconcileService();
        void requestBroadcastPermissions();
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private final State state;
    private boolean disposed = false;
    /** Short-screen/landscape compact pinned header (v1.1.3):
     *  the portrait header filled ~75% of landscape height and
     *  left Position controls below the fold. */
    private boolean compact = false;

    // Live refs (updated in place; nulled by dispose()).
    private ScrollView scrollView;
    private LinearLayout contentHost, bannerHost, undoHost;
    private LinearLayout chipRow, segmentRow, listHost;
    private HorizontalScrollView chipScroll;
    private OutlineTextView previewLeft, previewCenter, previewRight;
    private LinearLayout previewStrip;
    private TextView previewDarkPill, previewLightPill;
    private final Map<String, TextView> rowValueViews =
            new LinkedHashMap<>();
    private final Map<String, View> rowViews = new LinkedHashMap<>();
    private final Map<String, Theme.ToggleView> rowSwitchViews =
            new LinkedHashMap<>();
    private TextView lyricsCardSub, broadcastCardSub;
    private Theme.ToggleView lyricsCardToggle, broadcastCardToggle;
    private TextView xValueView, yValueView;
    private Theme.ToggleView landscapePreviewToggle;
    private LabelSheet openSheet;
    private String lastPreviewKey = null;
    private boolean dragging = false;

    // Undo snapshot for copy/reset (labels or style of one mode).
    private Store.Mode undoSnapshot;
    private String undoModeId, undoMessage;
    private boolean undoIsStyle = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable undoTimeout = this::hideUndoBar;

    OverlayScreen(Host host, State state) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
        this.state = state;
    }

    void dispose() {
        disposed = true;
        handler.removeCallbacks(undoTimeout);
        if (openSheet != null) { openSheet.dispose(); openSheet = null; }
        scrollView = null;
        contentHost = bannerHost = undoHost = null;
        chipRow = segmentRow = listHost = null;
        chipScroll = null;
        previewLeft = previewCenter = previewRight = null;
        previewStrip = null;
        previewDarkPill = previewLightPill = null;
        rowValueViews.clear(); rowViews.clear(); rowSwitchViews.clear();
        lyricsCardSub = broadcastCardSub = null;
        lyricsCardToggle = broadcastCardToggle = null;
        xValueView = yValueView = null;
        landscapePreviewToggle = null;
        undoSnapshot = null; undoModeId = undoMessage = null;
        lastPreviewKey = null; lastBannerText = null;
    }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }

    int scrollY() { return scrollView != null ? scrollView.getScrollY() : 0; }
    boolean hasOpenSheet() { return openSheet != null; }
    void restoreScroll(int y) {
        if (scrollView != null && y > 0)
            scrollView.post(() -> {
                if (scrollView != null) scrollView.scrollTo(0, y);
            });
    }

    // ---- LabelSheet.Host ----
    public Context context() { return ctx; }
    public Store store() { return store; }
    public Metrics metrics() { return host.metrics(); }
    public Store.Mode editMode() {
        for (Store.Mode m : store.modes)
            if (m.id.equals(host.editModeId())) return m;
        return store.currentMode();
    }
    public void saveEdit() {
        store.saveModes(); // per-mode: only the edited mode changes
        OverlayService.refreshNow();
        refreshPreview();
    }
    public void refreshPreview() { updatePreview(); }
    public void refreshRow(String id) { refreshRowInPlace(id); }
    public void onPlacementChanged() {
        if (state.segment == SEG_LABELS) rebuildListOnly();
        refreshBanner();
    }
    public void toast(String message) { host.toast(message); }
    public void applyDialogBars(AlertDialog dialog) {
        host.applyDialogBars(dialog);
    }
    public boolean landscapeAdjustActive() {
        return host.landscapeAdjustActive();
    }
    public void openAccessSettings() { host.openAccessSettings(); }
    public void onSheetDismissed(LabelSheet sheet) {
        if (openSheet == sheet) openSheet = null;
        // Group/switch/colour may have changed behind the sheet.
        if (!disposed && state.segment == SEG_LABELS) rebuildListOnly();
        refreshPreview();
    }

    // ================= build =================

    /** Pure decision (JVM-testable): compact header on short
     *  screens or in landscape, portrait otherwise unchanged. */
    static boolean compactHeader(int screenHeightDp, int orientation) {
        return screenHeightDp < 600
                || orientation
                        == android.content.res.Configuration
                                .ORIENTATION_LANDSCAPE;
    }

    /** Pinned header (title, preview, banner, chips, segmented,
     *  undo) above the scrolling segment content. Compact
     *  (landscape/short): no title row, slim preview strip,
     *  single-line banner, chips + segmented + overflow share
     *  one 48dp row, so the scroll content gets most of the
     *  height and Position controls are in the first viewport. */
    void build(LinearLayout container) {
        android.content.res.Configuration cfg =
                ctx.getResources().getConfiguration();
        compact = compactHeader(cfg.screenHeightDp, cfg.orientation);
        if (compact)
            DebugLog.log("MODE", "overlay compact header on h="
                    + cfg.screenHeightDp + "dp");
        LinearLayout pinned = Theme.col(ctx);
        pinned.setPadding(Theme.dp(ctx, compact ? 10 : 14),
                Theme.dp(ctx, compact ? 4 : 8),
                Theme.dp(ctx, compact ? 10 : 14), 0);
        if (!compact) pinned.addView(titleRow());
        pinned.addView(previewCard());
        bannerHost = Theme.col(ctx);
        pinned.addView(bannerHost);
        if (compact) {
            LinearLayout row = Theme.row(ctx);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(chipsRow(), Theme.lpW(ctx, 1));
            View seg = segmentedRow();
            Theme.margins(seg, ctx, 8, 0, 0, 0);
            row.addView(seg, new LinearLayout.LayoutParams(
                    Theme.dp(ctx, Math.min(340,
                            Math.max(220,
                                    cfg.screenWidthDp * 45 / 100))),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView overflow = Theme.text(ctx, "⋮", 20, Theme.SUB,
                    true);
            overflow.setGravity(Gravity.CENTER);
            UiFactory.clickable(overflow,
                    str(R.string.overlay_more));
            overflow.setForeground(UiFactory.rippleFg(ctx, 999));
            overflow.setOnClickListener(this::showOverflow);
            row.addView(overflow, new LinearLayout.LayoutParams(
                    Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                    Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));
            Theme.margins(row, ctx, 0, 0, 0, 6);
            pinned.addView(row);
        } else {
            pinned.addView(chipsRow());
            pinned.addView(segmentedRow());
        }
        undoHost = Theme.col(ctx);
        pinned.addView(undoHost);
        container.addView(pinned, Theme.full());

        scrollView = new ScrollView(ctx);
        UiFactory.scrollable(scrollView);
        scrollView.setBackgroundColor(Theme.BG);
        LinearLayout page = Theme.col(ctx);
        page.setPadding(Theme.dp(ctx, compact ? 10 : 14),
                Theme.dp(ctx, compact ? 2 : 4),
                Theme.dp(ctx, compact ? 10 : 14),
                Theme.dp(ctx, compact ? 16 : 24));
        contentHost = Theme.col(ctx);
        page.addView(contentHost);
        scrollView.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        refreshBanner();
        rebuildSegment();
        updatePreview();
        scrollSelectedChipIntoView();
        // Returning to the tab in Position+Landscape state is
        // entering landscape adjust again.
        syncLandscapeAdjust();
    }

    private View titleRow() {
        LinearLayout row = Theme.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Theme.text(ctx, str(R.string.overlay_title), 20,
                Theme.TEXT, true), Theme.lpW(ctx, 1));
        TextView overflow = Theme.text(ctx, "⋮", 20, Theme.SUB, true);
        overflow.setGravity(Gravity.CENTER);
        UiFactory.clickable(overflow, str(R.string.overlay_more));
        overflow.setForeground(UiFactory.rippleFg(ctx, 999));
        overflow.setOnClickListener(this::showOverflow);
        row.addView(overflow, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP)));
        return row;
    }

    private void showOverflow(View anchor) {
        PopupMenu menu = new PopupMenu(ctx, anchor);
        menu.getMenu().add(0, 1, 0, str(R.string.overlay_copy_labels_menu));
        menu.getMenu().add(0, 2, 1, str(R.string.overlay_reset_labels_menu));
        menu.getMenu().add(0, 3, 2, str(R.string.overlay_copy_style_menu));
        menu.getMenu().add(0, 4, 3, str(R.string.overlay_reset_mode_menu));
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: copyLabelsDialog(); break;
                case 2: confirmResetLabels(); break;
                case 3: copyStyleDialog(); break;
                case 4: confirmResetStyle(); break;
            }
            return true;
        });
        menu.show();
    }

    /** Pinned live preview: plain L/C/R text, real values only.
     *  Collapses to one strip on short/landscape screens so the
     *  controls below are never covered. Dark/Light is
     *  preview-only and writes no overlay setting. */
    private View previewCard() {
        boolean shortScreen = compact;
        LinearLayout card = Theme.col(ctx);
        card.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(ctx, shortScreen ? 8 : 14),
                Theme.dp(ctx, shortScreen ? 5 : 12),
                Theme.dp(ctx, shortScreen ? 8 : 14),
                Theme.dp(ctx, shortScreen ? 5 : 12));
        Theme.margins(card, ctx, 0, shortScreen ? 2 : 4, 0,
                shortScreen ? 6 : 10);
        if (!shortScreen) {
            LinearLayout head = Theme.row(ctx);
            head.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titles = Theme.col(ctx);
            titles.addView(Theme.text(ctx,
                    str(R.string.overlay_live_preview), 14, Theme.TEXT,
                    true));
            titles.addView(Theme.text(ctx,
                    str(R.string.overlay_preview_pinned), 12, Theme.FAINT,
                    false));
            head.addView(titles, Theme.lpW(ctx, 1));
            head.addView(previewBgToggle());
            Theme.margins(head, ctx, 0, 0, 0, 10);
            card.addView(head);
        }
        previewStrip = Theme.row(ctx);
        previewStrip.setPadding(Theme.dp(ctx, 12),
                Theme.dp(ctx, shortScreen ? 5 : 14),
                Theme.dp(ctx, 12), Theme.dp(ctx, shortScreen ? 5 : 14));
        previewLeft = previewTextView(Gravity.LEFT);
        previewCenter = previewTextView(Gravity.CENTER);
        previewRight = previewTextView(Gravity.RIGHT);
        previewStrip.addView(previewLeft, Theme.lpW(ctx, 1));
        previewStrip.addView(previewCenter, Theme.lpW(ctx, 1.4f));
        previewStrip.addView(previewRight, Theme.lpW(ctx, 1));
        if (shortScreen) {
            LinearLayout row = Theme.row(ctx);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(previewStrip, Theme.lpW(ctx, 1));
            Theme.margins(previewBgToggleHost(row), ctx, 10, 0, 0, 0);
            card.addView(row);
        } else card.addView(previewStrip);
        applyPreviewBackground();
        return card;
    }

    private View previewBgToggleHost(LinearLayout row) {
        View toggle = previewBgToggle();
        row.addView(toggle);
        return toggle;
    }

    private OutlineTextView previewTextView(int gravity) {
        OutlineTextView t = new OutlineTextView(ctx);
        t.setTextSize(13.5f);
        t.setSingleLine(true);
        t.setGravity(gravity | Gravity.CENTER_VERTICAL);
        t.setEllipsize(gravity == Gravity.RIGHT
                ? android.text.TextUtils.TruncateAt.START
                : android.text.TextUtils.TruncateAt.END);
        return t;
    }

    private View previewBgToggle() {
        LinearLayout seg = Theme.row(ctx);
        seg.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        seg.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 3),
                Theme.dp(ctx, 3), Theme.dp(ctx, 3));
        previewDarkPill = segPill(str(R.string.overlay_preview_dark));
        previewDarkPill.setContentDescription(
                str(R.string.overlay_preview_dark_desc));
        previewDarkPill.setOnClickListener(v -> setPreviewLight(false));
        previewLightPill = segPill(str(R.string.overlay_preview_light));
        previewLightPill.setContentDescription(
                str(R.string.overlay_preview_light_desc));
        previewLightPill.setOnClickListener(v -> setPreviewLight(true));
        seg.addView(previewDarkPill);
        seg.addView(previewLightPill);
        return seg;
    }

    private void setPreviewLight(boolean light) {
        state.previewLight = light;
        applyPreviewBackground();
        lastPreviewKey = null;
        updatePreview();
    }

    private void applyPreviewBackground() {
        if (previewStrip != null)
            previewStrip.setBackground(Theme.panel(ctx,
                    state.previewLight ? Color.WHITE : Color.BLACK, 14, 0));
        if (previewDarkPill != null)
            refreshSegPill(previewDarkPill, !state.previewLight);
        if (previewLightPill != null)
            refreshSegPill(previewLightPill, state.previewLight);
    }

    /** Real preview values: precise labels are absent without
     *  access (Metrics.segments applies precise/visibility/
     *  network rules); never placeholders. */
    void updatePreview() {
        if (previewRight == null) return;
        Battery b = new Battery(ctx);
        Store.Mode em = editMode();
        List<Metrics.Seg> segs = host.metrics().segments(em, b);
        List<Metrics.Seg> leftSegs = new ArrayList<>(),
                centerSegs = new ArrayList<>(), rightSegs = new ArrayList<>();
        for (Metrics.Seg seg : segs)
            (seg.group == Store.Mode.GROUP_LEFT ? leftSegs
             : seg.group == Store.Mode.GROUP_CENTER ? centerSegs
             : rightSegs).add(seg);
        String sep = Metrics.separator(em.spacing);
        String key = em.id + "|" + Metrics.joinSegments(leftSegs, sep)
                + "||" + Metrics.joinSegments(centerSegs, sep) + "||"
                + Metrics.joinSegments(rightSegs, sep) + "|"
                + LabelColors.signature(ctx, store, segs)
                + "|" + state.previewLight;
        if (!key.equals(lastPreviewKey)) {
            lastPreviewKey = key;
            previewLeft.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            previewLeft.setText(leftSegs.isEmpty() ? ""
                    : LabelColors.spanned(ctx, store, leftSegs, sep));
            previewCenter.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            previewCenter.setText(centerSegs.isEmpty() ? ""
                    : LabelColors.spanned(ctx, store, centerSegs, sep));
            previewRight.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            previewRight.setTextDirection(View.TEXT_DIRECTION_LTR);
            if (segs.isEmpty())
                previewRight.setText(str(R.string.overlay_no_visible_labels));
            else if (rightSegs.isEmpty()) previewRight.setText("");
            else {
                android.text.SpannableStringBuilder spanned =
                        new android.text.SpannableStringBuilder("‎");
                spanned.append(LabelColors.spanned(ctx, store, rightSegs,
                        sep));
                previewRight.setText(spanned);
            }
        }
        for (OutlineTextView pv : new OutlineTextView[]{previewLeft,
                previewCenter, previewRight}) {
            pv.setTextSize(Math.max(9, Math.min(18, em.textSize + 3)));
            pv.setTypeface(OverlayService.fontFor(em.font));
            pv.setLetterSpacing(em.letterSpacing);
            pv.setAlpha(TrafficAnimation.opacityAlpha(em.opacity));
            pv.setTextColor(state.previewLight ? Color.BLACK : Color.WHITE);
            // Light strip: force the outline in the preview only,
            // so default-white label text stays readable (the old
            // Adjust white preview relied on the same outline).
            pv.setFx(state.previewLight || em.outlineOn,
                    state.previewLight
                            ? Math.max(70, em.outlineStrength)
                            : em.outlineStrength,
                    em.shadowOn, em.shadowStrength);
            pv.invalidate();
        }
    }

    /** Editing a non-active mode must say so: edits apply to
     *  storage + preview instantly, the real overlay shows the
     *  active mode. */
    private String lastBannerText = null;
    void refreshBanner() {
        if (bannerHost == null) return;
        Store.Mode em = editMode();
        Store.Mode active = store.currentMode();
        String text = em.id.equals(active.id) ? null
                : str(R.string.overlay_editing_banner, em.name,
                        active.name);
        if (text == null ? lastBannerText == null
                : text.equals(lastBannerText)) return;
        lastBannerText = text;
        bannerHost.removeAllViews();
        if (text == null) return;
        LinearLayout banner = Theme.col(ctx);
        banner.setBackground(Theme.panel(ctx, Theme.WARN_BG, 14,
                Theme.WARN));
        banner.setPadding(Theme.dp(ctx, compact ? 10 : 14),
                Theme.dp(ctx, compact ? 5 : 8),
                Theme.dp(ctx, compact ? 10 : 14),
                Theme.dp(ctx, compact ? 5 : 8));
        TextView bannerText = Theme.text(ctx, text,
                compact ? 12.5f : 13.5f, Theme.WARN, true);
        if (compact) {
            bannerText.setSingleLine(true);
            bannerText.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
        }
        banner.addView(bannerText);
        Theme.margins(banner, ctx, 0, 0, 0, compact ? 6 : 10);
        bannerHost.addView(banner);
    }

    private View chipsRow() {
        chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipRow = Theme.row(ctx);
        rebuildChips();
        chipScroll.addView(chipRow);
        Theme.margins(chipScroll, ctx, 0, 0, 0, compact ? 0 : 10);
        return chipScroll;
    }

    private void rebuildChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        for (Store.Mode m : store.modes) {
            boolean sel = m.id.equals(host.editModeId());
            TextView chip = Theme.pillButton(ctx,
                    (sel ? "✓ " : "") + m.name, sel, v -> selectEditMode(m));
            chip.setTextSize(13);
            chip.setPadding(Theme.dp(ctx, compact ? 12 : 14),
                    Theme.dp(ctx, compact ? 6 : 9),
                    Theme.dp(ctx, compact ? 12 : 14),
                    Theme.dp(ctx, compact ? 6 : 9));
            chip.setSelected(sel);
            Theme.margins(chip, ctx, 0, 0, 8, 0);
            chipRow.addView(chip);
        }
    }

    private void scrollSelectedChipIntoView() {
        if (chipScroll == null || chipRow == null) return;
        chipScroll.post(() -> {
            if (chipScroll == null || chipRow == null) return;
            for (int i = 0; i < chipRow.getChildCount(); i++) {
                View chip = chipRow.getChildAt(i);
                if (chip.isSelected()) {
                    int target = Math.max(0, chip.getLeft()
                            - Theme.dp(ctx, 14));
                    chipScroll.smoothScrollTo(target, 0);
                    return;
                }
            }
        });
    }

    /** Chip select edits that mode only; it never switches the
     *  active overlay mode. On Position &amp; style, selecting a
     *  Gaming/Landscape mode whose Landscape preview is ON enters
     *  landscape adjust (fullscreen); leaving to a mode without
     *  it (or preview OFF) exits it. */
    private void selectEditMode(Store.Mode m) {
        if (m.id.equals(host.editModeId())) return;
        host.setEditModeId(m.id);
        lastPreviewKey = null;
        rebuildChips();
        scrollSelectedChipIntoView();
        refreshBanner();
        rebuildSegment();
        updatePreview();
        syncLandscapeAdjust();
    }

    private View segmentedRow() {
        segmentRow = Theme.row(ctx);
        segmentRow.setBackground(Theme.panel(ctx, Theme.PANEL2, 999, 0));
        segmentRow.setPadding(Theme.dp(ctx, 4), Theme.dp(ctx, 4),
                Theme.dp(ctx, 4), Theme.dp(ctx, 4));
        Theme.margins(segmentRow, ctx, 0, 0, 0, compact ? 0 : 10);
        TextView labels = segPill(str(R.string.overlay_segment_labels));
        labels.setOnClickListener(v -> setSegment(SEG_LABELS));
        TextView position = segPill(str(R.string.overlay_segment_position));
        position.setOnClickListener(v -> setSegment(SEG_POSITION));
        segmentRow.addView(labels, Theme.lpW(ctx, 1));
        segmentRow.addView(position, Theme.lpW(ctx, 1));
        refreshSegmentPills();
        return segmentRow;
    }

    private void refreshSegmentPills() {
        if (segmentRow == null || segmentRow.getChildCount() < 2) return;
        refreshSegPill((TextView) segmentRow.getChildAt(0),
                state.segment == SEG_LABELS);
        refreshSegPill((TextView) segmentRow.getChildAt(1),
                state.segment == SEG_POSITION);
    }

    void setSegment(int segment) {
        if (state.segment == segment) return;
        state.segment = segment;
        refreshSegmentPills();
        rebuildSegment();
        updatePreview();
        syncLandscapeAdjust();
    }

    /** Pure decision (JVM-testable): fullscreen landscape only
     *  in Position &amp; style, editing a Gaming/Landscape mode,
     *  with that mode's Landscape preview switch ON. */
    static boolean wantLandscapePreview(int segment, String type,
                                        boolean previewOn) {
        return segment == SEG_POSITION && previewOn
                && ("gaming".equals(type)
                        || "landscape".equals(type));
    }

    /** Fullscreen landscape only while the Landscape preview
     *  decision holds; every other state restores portrait +
     *  previous mode via the host. enterLandscapeAdjust is
     *  idempotent and retargets the real overlay when switching
     *  Gaming &lt;-&gt; Landscape while already fullscreen. */
    private void syncLandscapeAdjust() {
        Store.Mode m = editMode();
        boolean want = wantLandscapePreview(state.segment, m.type,
                store.landscapePreview(m));
        if (want) host.enterLandscapeAdjust();
        else if (host.landscapeAdjustActive())
            host.exitLandscapeAdjust();
        refreshBanner();
    }

    /** Back while fullscreen: leave adjust (segment back to
     *  Labels), stay on the tab. Host calls this first. */
    boolean onBackPressed() {
        if (!host.landscapeAdjustActive()) return false;
        host.exitLandscapeAdjust();
        if (state.segment == SEG_POSITION) setSegment(SEG_LABELS);
        return true;
    }

    private void rebuildSegment() {
        if (contentHost == null) return;
        contentHost.removeAllViews();
        rowValueViews.clear(); rowViews.clear(); rowSwitchViews.clear();
        listHost = null;
        lyricsCardSub = broadcastCardSub = null;
        lyricsCardToggle = broadcastCardToggle = null;
        xValueView = yValueView = null;
        landscapePreviewToggle = null;
        if (state.segment == SEG_POSITION) buildPosition(contentHost);
        else buildLabelsSegment(contentHost);
    }

    // ================= Labels segment =================

    private void buildLabelsSegment(LinearLayout page) {
        // Search (outside the list host: focus/caret survive).
        LinearLayout search = Theme.row(ctx);
        search.setBackground(Theme.panel(ctx, Theme.PANEL, 999, 0));
        search.setPadding(Theme.dp(ctx, 16), Theme.dp(ctx, 4),
                Theme.dp(ctx, 16), Theme.dp(ctx, 4));
        search.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        Theme.IconView searchIcon = new Theme.IconView(ctx, "search",
                Theme.FAINT);
        search.addView(searchIcon, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20)));
        EditText input = new EditText(ctx);
        input.setHint(str(R.string.overlay_search_hint, Labels.pickerLabels().size()));
        input.setHintTextColor(Theme.FAINT);
        input.setTextColor(Theme.TEXT);
        input.setTextSize(14.5f);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setText(state.search);
        input.setSelection(state.search.length());
        Theme.margins(input, ctx, 10, 0, 0, 0);
        search.addView(input, Theme.lpW(ctx, 1));
        search.addView(Theme.text(ctx, String.valueOf(Labels.pickerLabels().size()),
                13, Theme.FAINT, false));
        Theme.margins(search, ctx, 0, 0, 0, 12);
        page.addView(search);

        // Filter chips: On / All / Needs root-Shizuku.
        LinearLayout filters = Theme.row(ctx);
        String[] names = {str(R.string.overlay_filter_on),
                str(R.string.overlay_filter_all),
                str(R.string.overlay_filter_needs)};
        for (int f = 0; f < 3; f++) {
            final int ff = f;
            TextView chip = Theme.pillButton(ctx, names[f],
                    state.filter == f, v -> {
                        if (state.filter == ff) return;
                        state.filter = ff;
                        rebuildSegment();
                        updatePreview();
                    });
            chip.setTextSize(13);
            chip.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 9),
                    Theme.dp(ctx, 14), Theme.dp(ctx, 9));
            chip.setSelected(state.filter == f);
            Theme.margins(chip, ctx, 0, 0, 8, 0);
            filters.addView(chip);
        }
        Theme.margins(filters, ctx, 0, 0, 0, 14);
        page.addView(filters);

        listHost = Theme.col(ctx);
        page.addView(listHost);
        buildLabelList(listHost);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a,
                    int b, int c) {}
            @Override public void afterTextChanged(
                    android.text.Editable e) {
                state.search = e.toString();
                rebuildListOnly();
            }
        });

        page.addView(masterCard(true));
        page.addView(masterCard(false));
    }

    /** Lyrics / Broadcast Feed card: status + master switch,
     *  tap opens the sub-page. Synced both ways via the prefs
     *  listener (host) and refreshMasterCards(); OFF = zero
     *  work, unchanged (Lyrics/Broadcast.setMasterOn). */
    private View masterCard(boolean lyrics) {
        LinearLayout card = Theme.row(ctx);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiFactory.rippleBg(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(ctx, 16), Theme.dp(ctx, 8),
                Theme.dp(ctx, 8), Theme.dp(ctx, 8));
        card.setMinimumHeight(Theme.dp(ctx, 64));
        Theme.margins(card, ctx, 0, 12, 0, 0);
        LinearLayout texts = Theme.col(ctx);
        String title = str(lyrics ? R.string.overlay_lyrics_card
                : R.string.overlay_broadcast_card);
        texts.addView(Theme.text(ctx, title, 15, Theme.TEXT, true));
        TextView sub = Theme.text(ctx, "", 12.5f, Theme.SUB, false);
        texts.addView(sub);
        card.addView(texts, Theme.lpW(ctx, 1));
        Theme.ToggleView sw = Theme.toggle(ctx, lyrics
                ? Lyrics.masterOn(store) : Broadcast.masterOn(store));
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener((v, on) -> {
            if (lyrics) {
                Lyrics.setMasterOn(ctx, store, on); // syncs QS tile
                if (on) host.reconcileService();
                OverlayService.refreshNow();
            } else {
                Broadcast.setMasterOn(ctx, store, on);
                if (on) {
                    host.requestBroadcastPermissions();
                    host.reconcileService();
                }
                OverlayService.broadcastChanged();
            }
            refreshMasterCards();
            refreshLive();
        });
        card.addView(sw);
        TextView chevron = Theme.text(ctx, "›", 20, Theme.FAINT, true);
        chevron.setGravity(Gravity.CENTER);
        card.addView(chevron, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 24), Theme.dp(ctx, 48)));
        UiFactory.clickable(card, str(R.string.overlay_card_desc, title));
        card.setOnClickListener(v ->
                host.openSubPage(lyrics ? "lyrics" : "broadcast"));
        if (lyrics) { lyricsCardSub = sub; lyricsCardToggle = sw; }
        else { broadcastCardSub = sub; broadcastCardToggle = sw; }
        refreshMasterCards();
        return card;
    }

    void refreshMasterCards() {
        if (lyricsCardToggle != null) {
            boolean on = Lyrics.masterOn(store);
            lyricsCardToggle.setChecked(on); // no notify: no loop
            if (lyricsCardSub != null)
                lyricsCardSub.setText(on
                        ? Lyrics.editorStatus(ctx, store)
                        : str(R.string.settings_lyrics_off_sub));
        }
        if (broadcastCardToggle != null) {
            boolean on = Broadcast.masterOn(store);
            broadcastCardToggle.setChecked(on);
            if (broadcastCardSub != null)
                broadcastCardSub.setText(str(on
                        ? R.string.settings_broadcast_on_sub
                        : R.string.settings_broadcast_off_sub));
        }
    }

    /** Rebuild ONLY the label list, keeping search input, chips,
     *  preview and scroll position. */
    void rebuildListOnly() {
        if (listHost == null || disposed) return;
        int keep = scrollY();
        listHost.removeAllViews();
        buildLabelList(listHost);
        updatePreview();
        if (keep > 0 && scrollView != null)
            scrollView.post(() -> {
                if (scrollView != null) scrollView.scrollTo(0, keep);
            });
    }

    private void buildLabelList(LinearLayout host2) {
        rowValueViews.clear(); rowViews.clear(); rowSwitchViews.clear();
        Store.Mode m = editMode();
        Battery b = new Battery(ctx);
        boolean granted = store.preciseGranted();
        String q = state.search.trim().toLowerCase(Locale.US);
        int shownRows = 0;
        if (state.filter == FILTER_ON) {
            shownRows += addGroupSection(host2,
                    Store.Mode.GROUP_LEFT, q, b, granted);
            shownRows += addGroupSection(host2,
                    Store.Mode.GROUP_CENTER, q, b, granted);
            shownRows += addGroupSection(host2,
                    Store.Mode.GROUP_RIGHT, q, b, granted);
        } else if (state.filter == FILTER_ALL) {
            String[] cats = {Labels.SYS, Labels.LIVE, Labels.STATS,
                    Labels.MEDIA};
            for (String cat : cats)
                shownRows += addCategorySection(host2, cat, q, b, granted);
        } else {
            shownRows += addNeedsSection(host2, q, b, granted);
        }
        if (shownRows == 0 && !q.isEmpty()) host2.addView(emptySearch());
        else if (shownRows == 0 && state.filter == FILTER_ON)
            host2.addView(emptyRow(str(R.string.overlay_no_visible_labels)));
    }

    private View emptySearch() {
        LinearLayout box = Theme.col(ctx);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Theme.dp(ctx, 16), Theme.dp(ctx, 24),
                Theme.dp(ctx, 16), Theme.dp(ctx, 24));
        TextView msg = Theme.text(ctx,
                str(R.string.overlay_no_match, state.search.trim()),
                14, Theme.SUB, false);
        msg.setGravity(Gravity.CENTER);
        box.addView(msg);
        TextView clear = Theme.pillButton(ctx,
                str(R.string.overlay_clear_search), false, v -> {
                    state.search = "";
                    rebuildSegment();
                    updatePreview();
                });
        Theme.margins(clear, ctx, 0, 12, 0, 0);
        box.addView(clear);
        return box;
    }

    private String groupName(int group) {
        return str(group == Store.Mode.GROUP_LEFT
                ? R.string.overlay_group_left
                : group == Store.Mode.GROUP_CENTER
                ? R.string.overlay_group_center
                : R.string.overlay_group_right);
    }

    private int addGroupSection(LinearLayout host2, int group, String q,
            Battery b, boolean granted) {
        Store.Mode m = editMode();
        List<String> ids = m.groupList(group);
        List<String> shown = new ArrayList<>();
        for (String id : ids) if (!Labels.isStandalone(id) && matches(id, q)) shown.add(id);
        LinearLayout head = Theme.row(ctx);
        head.addView(Theme.text(ctx, groupName(group), 16, Theme.TEXT,
                true), Theme.lpW(ctx, 1));
        head.addView(Theme.text(ctx,
                str(R.string.overlay_group_count, ids.size()),
                12.5f, Theme.FAINT, false));
        Theme.margins(head, ctx, 2, 0, 0, 8);
        host2.addView(head);
        LinearLayout card = listCard();
        Theme.margins(card, ctx, 0, 0, 0, 18);
        LinearLayout list = Theme.col(ctx);
        list.setTag(group == Store.Mode.GROUP_LEFT ? "left_label_list"
                : group == Store.Mode.GROUP_CENTER ? "center_label_list"
                : "right_label_list");
        if (shown.isEmpty())
            list.addView(emptyRow(q.isEmpty()
                    ? str(R.string.overlay_no_labels_in_group,
                            groupName(group))
                    : str(R.string.overlay_no_group_match,
                            groupName(group))));
        for (String id : shown)
            list.addView(labelRow(id, group, b, granted, list, true));
        card.addView(list);
        host2.addView(card);
        return shown.size();
    }

    private int addCategorySection(LinearLayout host2, String category,
            String q, Battery b, boolean granted) {
        Store.Mode m = editMode();
        List<String> ids = new ArrayList<>();
        int on = 0;
        for (Labels.Def d : Labels.pickerLabels()) {
            if (!category.equals(d.category)) continue;
            if (m.isShown(d.id)) on++;
            if (matches(d.id, q)) ids.add(d.id);
        }
        if (ids.isEmpty()) return 0;
        boolean collapsed = state.collapsedCategories.contains(category)
                && q.isEmpty(); // search always shows its matches
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        head.addView(Theme.text(ctx, category, 16, Theme.TEXT, true),
                Theme.lpW(ctx, 1));
        head.addView(Theme.text(ctx, str(R.string.overlay_category_on, on),
                12.5f, Theme.FAINT, false));
        TextView chevron = Theme.text(ctx, collapsed ? "⌄" : "⌃", 16,
                Theme.FAINT, true);
        chevron.setGravity(Gravity.CENTER);
        Theme.margins(chevron, ctx, 8, 0, 0, 0);
        head.addView(chevron, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 24), Theme.dp(ctx, 48)));
        UiFactory.clickable(head, str(R.string.overlay_category_desc,
                category, on));
        head.setForeground(UiFactory.rippleFg(ctx, 14));
        head.setOnClickListener(v -> {
            if (state.collapsedCategories.contains(category))
                state.collapsedCategories.remove(category);
            else state.collapsedCategories.add(category);
            rebuildListOnly();
        });
        Theme.margins(head, ctx, 2, 0, 0, 8);
        host2.addView(head);
        if (collapsed) return ids.size();
        LinearLayout card = listCard();
        Theme.margins(card, ctx, 0, 0, 0, 18);
        LinearLayout list = Theme.col(ctx);
        for (String id : ids)
            list.addView(labelRow(id, m.groupOf(id), b, granted, list,
                    false));
        card.addView(list);
        host2.addView(card);
        return ids.size();
    }

    private int addNeedsSection(LinearLayout host2, String q, Battery b,
            boolean granted) {
        Store.Mode m = editMode();
        LinearLayout card = listCard();
        Theme.margins(card, ctx, 0, 0, 0, 18);
        LinearLayout list = Theme.col(ctx);
        int n = 0;
        for (Labels.Def d : Labels.pickerLabels()) {
            if (!d.precise || !matches(d.id, q)) continue;
            list.addView(labelRow(d.id, m.groupOf(d.id), b, granted,
                    list, false));
            n++;
        }
        if (n > 0) {
            card.addView(list);
            host2.addView(card);
        }
        return n;
    }

    private LinearLayout listCard() {
        LinearLayout card = Theme.col(ctx);
        card.setBackground(Theme.panel(ctx, Theme.PANEL, 20,
                Theme.BORDER_SOFT));
        card.setPadding(Theme.dp(ctx, 8), Theme.dp(ctx, 6),
                Theme.dp(ctx, 8), Theme.dp(ctx, 6));
        return card;
    }

    private boolean matches(String id, String q) {
        if (q.isEmpty()) return true;
        Labels.Def d = Labels.BY_ID.get(id);
        return d != null && (d.name.toLowerCase(Locale.US).contains(q)
                || id.contains(q));
    }

    private View emptyRow(String s) {
        TextView t = Theme.text(ctx, s, 13.5f, Theme.FAINT, false);
        t.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 14),
                Theme.dp(ctx, 12), Theme.dp(ctx, 14));
        return t;
    }

    /** Row = drag handle + name/live value (or hidden reason) +
     *  switch, plus Access on a dimmed precise row. Nothing else.
     *  Tap opens the label sheet (never the Shizuku flow). */
    private View labelRow(String id, int group, Battery b,
            boolean granted, LinearLayout list, boolean draggable) {
        Store.Mode m = editMode();
        Labels.Def def = Labels.BY_ID.get(id);
        if (def == null) return emptyRow(id);
        boolean shown = m.isShown(id);
        boolean dimmed = def.precise && !granted;
        LinearLayout row = Theme.row(ctx);
        row.setTag(id);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Theme.dp(ctx, 56));
        row.setPadding(Theme.dp(ctx, 2), Theme.dp(ctx, 4),
                Theme.dp(ctx, 4), Theme.dp(ctx, 4));
        row.setForeground(UiFactory.rippleFg(ctx, 14));

        FrameLayout handleBox = new FrameLayout(ctx);
        Theme.IconView handle = new Theme.IconView(ctx, "drag",
                Theme.FAINT);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20));
        hlp.gravity = Gravity.CENTER;
        handleBox.addView(handle, hlp);
        if (dimmed) handleBox.setAlpha(0.45f);
        row.addView(handleBox, new LinearLayout.LayoutParams(
                Theme.dp(ctx, UiFactory.MIN_TOUCH_DP),
                Theme.dp(ctx, 56)));
        if (shown) attachHandleA11y(handleBox, id, group);

        LinearLayout texts = Theme.col(ctx);
        if (dimmed) texts.setAlpha(0.45f);
        TextView name = Theme.text(ctx, def.name, 14, Theme.TEXT, false);
        name.setSingleLine(false);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        String value = rowValue(id, b, granted);
        TextView val = Theme.text(ctx, value, 12.5f,
                LabelColors.DEFAULT.equals(store.labelColorMode(id))
                        ? Theme.SUB
                        : LabelColors.resolve(ctx, store, id), false);
        val.setSingleLine(false);
        val.setMaxLines(2);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(val);
        row.addView(texts, Theme.lpW(ctx, 1));
        rowValueViews.put(id, val);
        rowViews.put(id, row);

        if (dimmed) {
            TextView access = Theme.pillButton(ctx,
                    str(R.string.overlay_access), false, v ->
                            host.openAccessSettings());
            UiFactory.clickable(access,
                    str(R.string.overlay_access_desc));
            Theme.margins(access, ctx, 6, 0, 2, 0);
            row.addView(access);
        }
        Theme.ToggleView sw = Theme.toggle(ctx, shown);
        sw.setContentDescription(str(R.string.overlay_switch_desc,
                def.name));
        if (dimmed) sw.setAlpha(0.45f);
        rowSwitchViews.put(id, sw);
        sw.setEnabled(!dimmed || shown); // can always toggle OFF dimmed
        sw.setOnCheckedChangeListener((v, on) -> {
            Store.Mode em = editMode();
            if (on) {
                if (!em.isShown(id))
                    ("lyrics".equals(id) ? em.centerLabels : em.labels)
                            .add(id);
            } else em.removeLabel(id);
            saveEdit();
            rebuildListOnly();
        });
        row.addView(sw);

        UiFactory.clickable(row, str(R.string.overlay_row_desc, def.name,
                value));
        row.setOnClickListener(v -> openLabelSheet(id));
        if (shown && draggable) attachDragSort(list, row, handleBox, group);
        return row;
    }

    private void openLabelSheet(String id) {
        if (openSheet != null) openSheet.dispose();
        openSheet = new LabelSheet(this, id);
        openSheet.show();
    }

    /** TalkBack: handle announces label/position/group and offers
     *  move up/down actions (drag alternative). */
    private void attachHandleA11y(View handle, String id, int group) {
        Store.Mode m = editMode();
        List<String> ids = m.groupList(group);
        int pos = ids.indexOf(id);
        handle.setFocusable(true);
        handle.setContentDescription(str(R.string.overlay_drag_desc,
                Labels.name(id), pos + 1, ids.size(), groupName(group)));
        handle.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(
                    View v, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v, info);
                info.addAction(new AccessibilityNodeInfo
                        .AccessibilityAction(ACTION_MOVE_UP,
                        str(R.string.overlay_move_up)));
                info.addAction(new AccessibilityNodeInfo
                        .AccessibilityAction(ACTION_MOVE_DOWN,
                        str(R.string.overlay_move_down)));
            }
            @Override public boolean performAccessibilityAction(View v,
                    int action, android.os.Bundle args) {
                if (action == ACTION_MOVE_UP) {
                    moveInGroup(id, group, -1);
                    return true;
                }
                if (action == ACTION_MOVE_DOWN) {
                    moveInGroup(id, group, 1);
                    return true;
                }
                return super.performAccessibilityAction(v, action, args);
            }
        });
    }

    // Custom accessibility action ids (app-private range).
    private static final int ACTION_MOVE_UP = 0x4F560001;
    private static final int ACTION_MOVE_DOWN = 0x4F560002;

    private void moveInGroup(String id, int group, int delta) {
        Store.Mode m = editMode();
        List<String> ids = new ArrayList<>(m.groupList(group));
        int from = ids.indexOf(id);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= ids.size()) return;
        ids.remove(from);
        ids.add(to, id);
        setGroupList(m, group, ids);
        saveEdit();
        rebuildListOnly();
    }

    private void setGroupList(Store.Mode m, int group, List<String> ids) {
        if (group == Store.Mode.GROUP_LEFT) m.leftLabels = ids;
        else if (group == Store.Mode.GROUP_CENTER) m.centerLabels = ids;
        else m.labels = ids;
    }

    /** True drag-to-sort within the group: row follows finger,
     *  siblings shift, reorder on release (existing mechanics). */
    private void attachDragSort(LinearLayout list, View row, View handle,
            int group) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY; int startIndex; int rowH; String movedId;
            boolean active;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        startIndex = list.indexOfChild(row);
                        movedId = row.getTag() instanceof String
                                ? (String) row.getTag() : null;
                        active = startIndex >= 0 && movedId != null;
                        dragging = active;
                        rowH = row.getHeight();
                        row.setElevation(Theme.dp(ctx, 10));
                        row.setBackground(Theme.panel(ctx, Theme.PANEL2,
                                18, Theme.ACCENT));
                        v.getParent().requestDisallowInterceptTouchEvent(
                                true);
                        ViewParent p = list.getParent();
                        while (p != null) {
                            p.requestDisallowInterceptTouchEvent(true);
                            p = p.getParent();
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dy = e.getRawY() - downY;
                        row.setTranslationY(dy);
                        int shift = rowH > 0 ? Math.round(dy / rowH) : 0;
                        for (int i = 0; i < list.getChildCount(); i++) {
                            View child = list.getChildAt(i);
                            if (child == row) continue;
                            float target = 0;
                            if (shift > 0 && i > startIndex
                                    && i <= startIndex + shift)
                                target = -rowH;
                            if (shift < 0 && i < startIndex
                                    && i >= startIndex + shift)
                                target = rowH;
                            child.setTranslationY(target);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dy = e.getRawY() - downY;
                        int shift = rowH > 0 ? Math.round(dy / rowH) : 0;
                        List<String> visual = new ArrayList<>();
                        for (int i = 0; i < list.getChildCount(); i++) {
                            Object tag = list.getChildAt(i).getTag();
                            visual.add(tag instanceof String
                                    ? (String) tag : null);
                            list.getChildAt(i).setTranslationY(0f);
                        }
                        int cur = movedId != null
                                ? visual.indexOf(movedId) : -1;
                        boolean was = active;
                        active = false; dragging = false; movedId = null;
                        row.setElevation(0);
                        row.setBackground(null);
                        if (!was || cur < 0) return true;
                        Store.Mode m = editMode();
                        List<String> reordered = LabelOrder.reorder(
                                m.groupList(group), visual, cur, shift);
                        setGroupList(m, group, reordered);
                        saveEdit();
                        row.post(() -> rebuildListOnly());
                        return true;
                    }
                }
                return false;
            }
        });
    }

    /** Editor row value: Network still shows its value here (with
     *  a hidden note) even though overlay/preview hide it below
     *  30KB/s. Precise without access: reason, never a value. */
    public String editorValue(String id, Battery b, boolean granted) {
        Labels.Def def = Labels.BY_ID.get(id);
        if (def != null && def.precise) {
            if (!granted) return str(store.shizukuEnabled()
                    ? R.string.overlay_needs_shizuku_root
                    : R.string.overlay_shizuku_off_root);
            String pv = host.metrics().value(id, b);
            if (pv.isEmpty())
                return str(R.string.overlay_reading, Precise.sourceText());
            String reason = host.metrics().hiddenReason(id, b, pv);
            return reason != null ? pv + " · " + reason : pv;
        }
        if ("lyrics".equals(id)) {
            // Row shows the lyric state/line, not the song title
            // (Phase 1 image-not-to-build). Card keeps full status.
            if (!Lyrics.masterOn(store))
                return str(R.string.settings_lyrics_off_sub);
            String line = host.metrics().value(id, b);
            if (line != null && !line.isEmpty()) return line;
            String st = Lyrics.editorStatus(ctx, store);
            return st.startsWith("Needs") || st.startsWith("No song")
                    ? st : str(R.string.overlay_no_lyric);
        }
        String v = host.metrics().value(id, b);
        if ("network".equals(id)
                && !Battery.networkVisible(Battery.networkTotalBps(),
                        store.netThresholdKbs()))
            v += " · " + str(R.string.overlay_hidden_network,
                    store.netThresholdKbs());
        String reason = host.metrics().hiddenReason(id, b, v);
        if (reason != null) v += " · " + reason;
        return v;
    }

    private String rowValue(String id, Battery b, boolean granted) {
        String v = editorValue(id, b, granted);
        if (state.filter == FILTER_NEEDS && granted
                && Labels.isPrecise(id))
            v += " · " + str(R.string.overlay_access_granted);
        return v;
    }

    private void refreshRowInPlace(String id) {
        TextView val = rowValueViews.get(id);
        if (val == null) return;
        Battery b = new Battery(ctx);
        boolean granted = store.preciseGranted();
        String value = rowValue(id, b, granted);
        if (!value.equals(String.valueOf(val.getText())))
            val.setText(value);
        val.setTextColor(LabelColors.DEFAULT.equals(
                store.labelColorMode(id)) ? Theme.SUB
                : LabelColors.resolve(ctx, store, id));
        View row = rowViews.get(id);
        if (row != null)
            row.setContentDescription(str(R.string.overlay_row_desc,
                    Labels.name(id), value));
    }

    /** Foreground 2s tick / Precise callback: preview + row
     *  values/dim/switch-enabled in place only. Scroll, search,
     *  focus and drag state are untouched; no page rebuild. */
    void refreshLive() {
        if (disposed) return;
        updatePreview();
        refreshBanner();
        refreshMasterCards();
        if (openSheet != null) openSheet.refreshLiveValue();
        if (state.segment != SEG_LABELS || dragging) return;
        Battery b = new Battery(ctx);
        boolean granted = store.preciseGranted();
        if (granted) {
            // ONE coalesced fetch for the precise rows on screen;
            // Metrics.value() itself never fetches per label.
            Set<String> preciseRows = new HashSet<>();
            for (String id : rowValueViews.keySet())
                if (Labels.isPrecise(id)) preciseRows.add(id);
            if (!preciseRows.isEmpty()) {
                Precise.noteReason("Labels editor foreground");
                Precise.ensure(ctx, store, preciseRows, 10000, b);
            }
        }
        Store.Mode m = editMode();
        for (Map.Entry<String, TextView> e : rowValueViews.entrySet()) {
            String id = e.getKey();
            Labels.Def def = Labels.BY_ID.get(id);
            if (def == null) continue;
            String value = rowValue(id, b, granted);
            TextView v = e.getValue();
            if (!value.equals(String.valueOf(v.getText())))
                v.setText(value);
            boolean dimmed = def.precise && !granted;
            Theme.ToggleView sw = rowSwitchViews.get(id);
            if (sw != null) {
                sw.setEnabled(!dimmed || m.isShown(id));
                sw.setAlpha(dimmed ? 0.45f : 1f);
            }
        }
    }

    // ================= Position & style segment =================

    /** Every per-mode field from the old Adjust sheet + Modes
     *  hero tiles, same ranges/defaults/keys, instant apply. */
    private void buildPosition(LinearLayout page) {
        Store.Mode m = editMode();
        // Compact landscape: the pinned banner already says
        // editing-vs-active; repeating it here pushed the
        // Landscape switch/group/dpad below the fold.
        if (!compact) {
        LinearLayout banner = Theme.col(ctx);
        banner.setBackground(Theme.panel(ctx, Theme.WARN_BG, 14,
                Theme.WARN));
        banner.setPadding(Theme.dp(ctx, 14), Theme.dp(ctx, 10),
                Theme.dp(ctx, 14), Theme.dp(ctx, 10));
        banner.addView(Theme.text(ctx,
                str(R.string.overlay_editing_only, m.name), 14, Theme.WARN,
                true));
        banner.addView(Theme.text(ctx, str(R.string.overlay_other_modes),
                12, Theme.SUB, false));
        Theme.margins(banner, ctx, 0, 0, 0, 4);
        page.addView(banner);
        }

        if ("gaming".equals(m.type) || "landscape".equals(m.type))
            page.addView(landscapePreviewRow(m));

        page.addView(adjustSection(str(R.string.overlay_section_position)));
        LinearLayout groupSel = Theme.row(ctx);
        groupSel.setBackground(Theme.panel(ctx, Theme.PANEL3, 999, 0));
        groupSel.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 3),
                Theme.dp(ctx, 3), Theme.dp(ctx, 3));
        for (int g = 0; g < 3; g++) {
            final int gg = g;
            TextView t = segPill(groupName(g));
            refreshSegPill(t, state.adjustGroup == g);
            t.setOnClickListener(v -> {
                state.adjustGroup = gg;
                rebuildSegment();
                updatePreview();
            });
            groupSel.addView(t, Theme.lpW(ctx, 1));
        }
        Theme.margins(groupSel, ctx, 0, 0, 0, compact ? 8 : 12);
        page.addView(groupSel);

        LinearLayout posRow = Theme.row(ctx);
        LinearLayout dpad = Theme.col(ctx);
        dpad.setGravity(Gravity.CENTER_HORIZONTAL);
        dpad.addView(dpadBtn("up", 0, -1));
        LinearLayout mid = Theme.row(ctx);
        mid.addView(dpadBtn("left", -1, 0));
        FrameLayout centre = new FrameLayout(ctx);
        centre.setBackground(Theme.panel(ctx, Theme.PANEL2, 16, 0));
        View dot = Theme.redDot(ctx, 8);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 8), Theme.dp(ctx, 8));
        dlp.gravity = Gravity.CENTER;
        centre.addView(dot, dlp);
        LinearLayout.LayoutParams centreLp = new LinearLayout.LayoutParams(
                Theme.dp(ctx, 52), Theme.dp(ctx, 52));
        centreLp.setMargins(Theme.dp(ctx, 6), Theme.dp(ctx, 6),
                Theme.dp(ctx, 6), Theme.dp(ctx, 6));
        mid.addView(centre, centreLp);
        mid.addView(dpadBtn("right", 1, 0));
        dpad.addView(mid, new LinearLayout.LayoutParams(Theme.dp(ctx, 168),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        dpad.addView(dpadBtn("down", 0, 1));
        posRow.addView(dpad);

        LinearLayout side = Theme.col(ctx);
        Theme.margins(side, ctx, 18, 0, 0, 0);
        side.addView(stepperRow(str(R.string.overlay_x_label,
                groupName(state.adjustGroup)), true));
        side.addView(stepperRow(str(R.string.overlay_y_label,
                groupName(state.adjustGroup)), false));
        TextView stepLabel = Theme.text(ctx,
                str(R.string.overlay_step_size), 12, Theme.FAINT, true);
        stepLabel.setLetterSpacing(0.18f);
        Theme.margins(stepLabel, ctx, 0, 12, 0, 6);
        side.addView(stepLabel);
        LinearLayout steps = Theme.row(ctx);
        steps.setBackground(Theme.panel(ctx, Theme.PANEL3, 999, 0));
        steps.setPadding(Theme.dp(ctx, 3), Theme.dp(ctx, 3),
                Theme.dp(ctx, 3), Theme.dp(ctx, 3));
        for (int sv : new int[]{1, 5, 10}) {
            TextView t = segPill(String.valueOf(sv));
            refreshSegPill(t, sv == state.stepSize);
            t.setOnClickListener(v -> {
                state.stepSize = sv;
                for (int i = 0; i < steps.getChildCount(); i++)
                    refreshSegPill((TextView) steps.getChildAt(i),
                            ((TextView) steps.getChildAt(i)).getText()
                                    .toString().equals(String.valueOf(sv)));
            });
            steps.addView(t, Theme.lpW(ctx, 1));
        }
        side.addView(steps);
        TextView hint = Theme.text(ctx, str(
                state.adjustGroup == Store.Mode.GROUP_LEFT
                        ? R.string.overlay_hint_left
                        : state.adjustGroup == Store.Mode.GROUP_CENTER
                        ? R.string.overlay_hint_center
                        : R.string.overlay_hint_right),
                12, Theme.FAINT, false);
        Theme.margins(hint, ctx, 0, 10, 0, 0);
        side.addView(hint);
        posRow.addView(side, Theme.lpW(ctx, 1));
        page.addView(posRow);

        // Drag on screen (per-mode draggable, moved from Settings;
        // edits the EDIT mode, labelled with its name).
        LinearLayout dragRow = Theme.row(ctx);
        dragRow.setGravity(Gravity.CENTER_VERTICAL);
        dragRow.setMinimumHeight(Theme.dp(ctx, 56));
        Theme.margins(dragRow, ctx, 0, 14, 0, 0);
        LinearLayout dragTexts = Theme.col(ctx);
        dragTexts.addView(Theme.text(ctx,
                str(R.string.overlay_drag_on_screen), 14, Theme.TEXT,
                false));
        dragTexts.addView(Theme.text(ctx, str(R.string.overlay_drag_sub),
                12, Theme.FAINT, false));
        dragRow.addView(dragTexts, Theme.lpW(ctx, 1));
        Theme.ToggleView dragSwitch = Theme.toggle(ctx, m.draggable);
        dragSwitch.setContentDescription(
                str(R.string.overlay_drag_switch_desc, m.name));
        dragSwitch.setOnCheckedChangeListener((v, on) -> {
            m.draggable = on; saveEdit();
        });
        dragRow.addView(dragSwitch);
        page.addView(dragRow);

        page.addView(adjustSection(str(R.string.overlay_section_text)));
        page.addView(sliderRow(str(R.string.overlay_text_size), m.textSize,
                6, 20, 0.1f, v -> { m.textSize = v; saveEdit(); }));
        page.addView(sliderRow(str(R.string.overlay_label_spacing),
                m.spacing, 0, 32, 1f,
                v -> { m.spacing = Math.round(v); saveEdit(); }));
        page.addView(sliderRow(str(R.string.overlay_letter_spacing),
                m.letterSpacing * 100, 0, 20, 1f,
                v -> { m.letterSpacing = v / 100f; saveEdit(); }));
        LinearLayout fontRow = Theme.row(ctx);
        Theme.margins(fontRow, ctx, 0, 12, 0, 0);
        TextView fontLabel = Theme.text(ctx, str(R.string.overlay_font),
                13.5f, Theme.TEXT, false);
        Theme.margins(fontLabel, ctx, 0, 0, 10, 8);
        fontRow.addView(fontLabel);
        for (String f : new String[]{"Mono", "Default", "Condensed",
                "Rounded", "Serif", "Bold"}) {
            TextView chip = Theme.pillButton(ctx, f, f.equals(m.font),
                    v -> {
                        m.font = f; saveEdit();
                        rebuildSegment(); updatePreview();
                    });
            chip.setSelected(f.equals(m.font));
            Theme.margins(chip, ctx, 0, 0, 8, 8);
            fontRow.addView(chip);
        }
        page.addView(wrapRow(fontRow));
        page.addView(sliderRow(str(R.string.overlay_opacity), m.opacity,
                20, 100, 1f, v -> { m.opacity = Math.round(v); saveEdit(); }));
        page.addView(sliderRow(str(R.string.overlay_update_interval),
                m.intervalMs / 1000f, 0.5f, 5f, 0.5f,
                v -> { m.intervalMs = Math.round(v * 1000); saveEdit(); }));

        page.addView(adjustSection(
                str(R.string.overlay_section_readability)));
        page.addView(fxRow(str(R.string.overlay_outline_strength),
                m.outlineOn, m.outlineStrength, (on, strength) -> {
                    m.outlineOn = on; m.outlineStrength = strength;
                    saveEdit();
                }));
        page.addView(fxRow(str(R.string.overlay_shadow_strength),
                m.shadowOn, m.shadowStrength, (on, strength) -> {
                    m.shadowOn = on; m.shadowStrength = strength;
                    saveEdit();
                }));

        LinearLayout actions = Theme.row(ctx);
        Theme.margins(actions, ctx, 0, 18, 0, 0);
        actions.addView(actionBtn(str(R.string.overlay_copy_style),
                v -> copyStyleDialog()), actLp());
        actions.addView(actionBtn(str(R.string.overlay_reset_mode_menu),
                v -> confirmResetStyle()), actLpLast());
        page.addView(actions);
        TextView saved = Theme.text(ctx,
                str(R.string.overlay_saved_to, m.name), 12, Theme.FAINT,
                false);
        Theme.margins(saved, ctx, 2, 8, 0, 0);
        page.addView(saved);
    }

    /** Landscape preview switch (Gaming/Landscape only, v1.1.2):
     *  ON = adjust in fullscreen landscape with the real overlay,
     *  OFF = portrait. Remembered per mode, instant. */
    private View landscapePreviewRow(final Store.Mode m) {
        LinearLayout row = Theme.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.panel(ctx, Theme.PANEL, 16,
                Theme.ACCENT_DIS));
        row.setPadding(Theme.dp(ctx, 13), Theme.dp(ctx, 8),
                Theme.dp(ctx, 8), Theme.dp(ctx, 8));
        row.setMinimumHeight(Theme.dp(ctx, compact ? 54 : 60));
        Theme.margins(row, ctx, 0, compact ? 4 : 10, 0, 2);

        FrameLayout iconBox = new FrameLayout(ctx);
        iconBox.setBackground(Theme.panel(ctx, Theme.PANEL2, 12, 0));
        Theme.IconView icon = new Theme.IconView(ctx, "image",
                Theme.ACCENT_DIS);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 20), Theme.dp(ctx, 20));
        ip.gravity = Gravity.CENTER;
        iconBox.addView(icon, ip);
        iconBox.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(iconBox, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 40), Theme.dp(ctx, 40)));

        LinearLayout texts = Theme.col(ctx);
        Theme.margins(texts, ctx, 12, 0, 8, 0);
        texts.addView(Theme.text(ctx,
                str(R.string.overlay_landscape_preview), 14.5f,
                Theme.TEXT, true));
        TextView sub = Theme.text(ctx,
                str(R.string.overlay_landscape_preview_sub), 12,
                Theme.SUB, false);
        Theme.margins(sub, ctx, 0, 2, 0, 0);
        texts.addView(sub);
        row.addView(texts, Theme.lpW(ctx, 1));

        landscapePreviewToggle = Theme.toggle(ctx,
                store.landscapePreview(m));
        landscapePreviewToggle.setContentDescription(str(
                R.string.overlay_landscape_preview_desc, m.name));
        landscapePreviewToggle.setOnCheckedChangeListener((v, on) -> {
            store.setLandscapePreview(m, on);
            DebugLog.log("MODE", "landscape preview "
                    + (on ? "on" : "off") + " mode=" + m.id
                    + " type=" + m.type);
            syncLandscapeAdjust();
        });
        row.addView(landscapePreviewToggle);
        row.setOnClickListener(v -> landscapePreviewToggle.toggle());
        UiFactory.clickable(row,
                str(R.string.overlay_landscape_preview_desc, m.name));
        row.setForeground(UiFactory.rippleFg(ctx, 16));
        return row;
    }

    private TextView adjustSection(String title) {
        TextView t = Theme.section(ctx, title);
        Theme.margins(t, ctx, 0, compact ? 8 : 16, 0,
                compact ? 4 : 8);
        return t;
    }

    private View wrapRow(LinearLayout source) {
        LinearLayout container = Theme.col(ctx);
        LinearLayout current = Theme.row(ctx);
        container.addView(current);
        int approxWidth = 0;
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels
                - Theme.dp(ctx, 32);
        List<View> children = new ArrayList<>();
        while (source.getChildCount() > 0) {
            View v = source.getChildAt(0);
            source.removeView(v);
            children.add(v);
        }
        for (View v : children) {
            int w = Theme.dp(ctx, 40)
                    + ((TextView) v).getText().length() * Theme.dp(ctx, 8);
            if (approxWidth + w > screenW
                    && current.getChildCount() > 0) {
                current = Theme.row(ctx);
                container.addView(current);
                approxWidth = 0;
            }
            current.addView(v);
            approxWidth += w + Theme.dp(ctx, 8);
        }
        return container;
    }

    private int adjustX(Store.Mode m) {
        return state.adjustGroup == Store.Mode.GROUP_LEFT ? m.leftX
                : state.adjustGroup == Store.Mode.GROUP_CENTER ? m.centerX
                : m.x;
    }
    private int adjustY(Store.Mode m) {
        return state.adjustGroup == Store.Mode.GROUP_LEFT ? m.leftY
                : state.adjustGroup == Store.Mode.GROUP_CENTER ? m.centerY
                : m.y;
    }
    private void setAdjustXY(Store.Mode m, int x, int y) {
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        x = Math.max(0, Math.min(screenW, x)); y = Math.max(0, y);
        if (state.adjustGroup == Store.Mode.GROUP_LEFT) {
            m.leftX = x; m.leftY = y;
        } else if (state.adjustGroup == Store.Mode.GROUP_CENTER) {
            m.centerX = x; m.centerY = y;
        } else { m.x = x; m.y = y; }
    }
    private void moveBy(int dx, int dy) {
        Store.Mode m = editMode();
        int cx = adjustX(m);
        if (state.adjustGroup == Store.Mode.GROUP_CENTER && cx == 0)
            cx = ctx.getResources().getDisplayMetrics().widthPixels / 2;
        setAdjustXY(m, cx + dx, adjustY(m) + dy);
        saveEdit();
        refreshStepperValues();
    }
    private void refreshStepperValues() {
        Store.Mode m = editMode();
        if (xValueView != null)
            xValueView.setText(String.valueOf(adjustX(m)));
        if (yValueView != null)
            yValueView.setText(String.valueOf(adjustY(m)));
    }

    private View stepperRow(String axis, boolean isX) {
        Store.Mode m = editMode();
        LinearLayout row = Theme.row(ctx);
        Theme.margins(row, ctx, 0, 0, 0, 8);
        TextView label = Theme.text(ctx, axis, 15, Theme.TEXT, true);
        Theme.margins(label, ctx, 0, 0, 10, 0);
        row.addView(label);
        TextView minus = Theme.smallButton(ctx, "−", v -> {});
        minus.setContentDescription(str(R.string.overlay_decrease, axis));
        minus.setTextSize(16);
        UiFactory.attachHoldRepeat(minus, () -> moveBy(
                isX ? -state.stepSize : 0, isX ? 0 : -state.stepSize));
        row.addView(minus, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 48), Theme.dp(ctx, 48)));
        TextView value = Theme.text(ctx,
                String.valueOf(isX ? adjustX(m) : adjustY(m)), 16,
                Theme.TEXT, true);
        value.setGravity(Gravity.CENTER);
        value.setPadding(Theme.dp(ctx, 8), Theme.dp(ctx, 10),
                Theme.dp(ctx, 8), Theme.dp(ctx, 10));
        UiFactory.clickable(value, str(R.string.overlay_value_type, axis));
        value.setBackground(UiFactory.rippleBg(ctx, Theme.PANEL2, 14, 0));
        value.setOnClickListener(v -> typePosition(isX));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        vlp.setMargins(Theme.dp(ctx, 6), 0, Theme.dp(ctx, 6), 0);
        row.addView(value, vlp);
        if (isX) xValueView = value; else yValueView = value;
        TextView plus = Theme.smallButton(ctx, "+", v -> {});
        plus.setContentDescription(str(R.string.overlay_increase, axis));
        plus.setTextSize(16);
        UiFactory.attachHoldRepeat(plus, () -> moveBy(
                isX ? state.stepSize : 0, isX ? 0 : state.stepSize));
        row.addView(plus, new LinearLayout.LayoutParams(
                Theme.dp(ctx, 48), Theme.dp(ctx, 48)));
        return row;
    }

    private void typePosition(boolean isX) {
        Store.Mode m = editMode();
        EditText input = new EditText(ctx);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(isX ? adjustX(m) : adjustY(m)));
        input.setSelection(input.getText().length());
        int title = isX
                ? (state.adjustGroup == Store.Mode.GROUP_LEFT
                        ? R.string.overlay_type_left_x
                   : state.adjustGroup == Store.Mode.GROUP_CENTER
                        ? R.string.overlay_type_center_x
                        : R.string.overlay_type_right_x)
                : (state.adjustGroup == Store.Mode.GROUP_LEFT
                        ? R.string.overlay_type_left_y
                   : state.adjustGroup == Store.Mode.GROUP_CENTER
                        ? R.string.overlay_type_center_y
                        : R.string.overlay_type_right_y);
        new AlertDialog.Builder(ctx).setTitle(str(title))
                .setView(input)
                .setPositiveButton(str(R.string.overlay_set), (d, w) -> {
                    try {
                        int v = Math.max(0, Integer.parseInt(
                                input.getText().toString().trim()));
                        if (isX) setAdjustXY(m, v, adjustY(m));
                        else setAdjustXY(m, adjustX(m), v);
                        saveEdit(); refreshStepperValues();
                    } catch (Exception ignored) {}
                }).setNegativeButton(str(R.string.settings_cancel), null)
                .show();
    }

    /** Direction pad button: tap = one step, hold = repeat. */
    private View dpadBtn(String kind, int dx, int dy) {
        FrameLayout btn = new FrameLayout(ctx);
        btn.setBackground(UiFactory.rippleBg(ctx, Theme.PANEL2, 16, 0));
        UiFactory.clickable(btn, str(R.string.overlay_move_desc, kind));
        Theme.IconView icon = new Theme.IconView(ctx, kind, Theme.TEXT);
        icon.strokeDp = 2.2f;
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(
                Theme.dp(ctx, 26), Theme.dp(ctx, 26));
        ip.gravity = Gravity.CENTER;
        btn.addView(icon, ip);
        btn.setLayoutParams(new LinearLayout.LayoutParams(
                Theme.dp(ctx, 52), Theme.dp(ctx, 52)));
        final Handler repeat = new Handler(Looper.getMainLooper());
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            moveBy(dx * state.stepSize, dy * state.stepSize);
            repeat.postDelayed(task[0], 90);
        };
        btn.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (v.getParent() != null)
                        v.getParent().requestDisallowInterceptTouchEvent(
                                true);
                    UiFactory.tick(v);
                    moveBy(dx * state.stepSize, dy * state.stepSize);
                    repeat.postDelayed(task[0], 380);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    repeat.removeCallbacks(task[0]);
                    if (v.getParent() != null)
                        v.getParent().requestDisallowInterceptTouchEvent(
                                false);
                    v.performClick();
                    return true;
            }
            return false;
        });
        return btn;
    }

    private interface FxListener { void onFx(boolean on, int strength); }

    private View fxRow(String label, boolean on, int strength,
            FxListener listener) {
        LinearLayout row = Theme.col(ctx);
        Theme.margins(row, ctx, 0, 10, 0, 0);
        LinearLayout head = Theme.row(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Theme.text(ctx, label, 13.5f, Theme.TEXT, false),
                Theme.lpW(ctx, 1));
        TextView val = Theme.text(ctx, strength + "%", 13.5f, Theme.TEXT,
                true);
        Theme.margins(val, ctx, 0, 0, 12, 0);
        head.addView(val);
        Theme.ToggleView sw = Theme.toggle(ctx, on);
        sw.setContentDescription(label);
        head.addView(sw);
        row.addView(head);
        SeekBar bar = new SeekBar(ctx);
        bar.setContentDescription(label);
        bar.setMinimumHeight(Theme.dp(ctx, UiFactory.MIN_TOUCH_DP));
        bar.setMax(100);
        bar.setProgress(TextFx.clampStrength(strength));
        bar.setProgressTintList(android.content.res.ColorStateList
                .valueOf(Theme.ACCENT));
        bar.setThumbTintList(android.content.res.ColorStateList
                .valueOf(Theme.ACCENT));
        bar.setPadding(0, Theme.dp(ctx, 4), 0, 0);
        final boolean[] fxState = {on};
        sw.setOnCheckedChangeListener((v, isOn) -> {
            fxState[0] = isOn;
            listener.onFx(isOn, bar.getProgress());
        });
        bar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p,
                    boolean fromUser) {
                val.setText(p + "%");
                if (fromUser) listener.onFx(fxState[0], p);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        row.addView(bar, Theme.full());
        return row;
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

    // ================= copy / reset / undo =================

    private List<Store.Mode> otherModes() {
        List<Store.Mode> others = new ArrayList<>();
        for (Store.Mode m : store.modes)
            if (!m.id.equals(host.editModeId())) others.add(m);
        return others;
    }

    private void copyLabelsDialog() {
        List<Store.Mode> others = otherModes();
        String[] names = new String[others.size()];
        for (int i = 0; i < others.size(); i++)
            names[i] = others.get(i).name;
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.overlay_copy_labels_title))
                .setItems(names, (d, w) -> {
                    Store.Mode src = others.get(w);
                    Store.Mode em = editMode();
                    new AlertDialog.Builder(ctx)
                            .setTitle(str(
                                    R.string.overlay_copy_labels_confirm,
                                    src.name))
                            .setMessage(str(
                                    R.string.overlay_copy_labels_confirm_msg,
                                    em.name))
                            .setPositiveButton(str(R.string.overlay_copy),
                                    (d2, w2) -> {
                                        snapshotForUndo(em, false,
                                                str(R.string
                                                        .overlay_labels_copied,
                                                        em.name));
                                        em.labels = new ArrayList<>(
                                                src.labels);
                                        em.leftLabels = new ArrayList<>(
                                                src.leftLabels);
                                        em.centerLabels = new ArrayList<>(
                                                src.centerLabels);
                                        saveEdit();
                                        rebuildSegment();
                                        updatePreview();
                                        showUndoBar();
                                    })
                            .setNegativeButton(
                                    str(R.string.settings_cancel), null)
                            .show();
                }).show();
    }

    private void copyStyleDialog() {
        List<Store.Mode> others = otherModes();
        String[] names = new String[others.size()];
        for (int i = 0; i < others.size(); i++)
            names[i] = others.get(i).name;
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.overlay_copy_style_title))
                .setItems(names, (d, w) -> {
                    Store.Mode src = others.get(w);
                    Store.Mode em = editMode();
                    new AlertDialog.Builder(ctx)
                            .setTitle(str(
                                    R.string.overlay_copy_style_confirm,
                                    src.name))
                            .setMessage(str(
                                    R.string.overlay_copy_style_confirm_msg,
                                    em.name))
                            .setPositiveButton(str(R.string.overlay_copy),
                                    (d2, w2) -> {
                                        snapshotForUndo(em, true,
                                                str(R.string
                                                        .overlay_style_copied,
                                                        em.name));
                                        em.copyStyleFrom(src);
                                        saveEdit();
                                        rebuildSegment();
                                        updatePreview();
                                        showUndoBar();
                                    })
                            .setNegativeButton(
                                    str(R.string.settings_cancel), null)
                            .show();
                }).show();
    }

    /** Reset labels: built-ins return to their type default;
     *  custom modes (no built-in default, the old silent no-op)
     *  return to the Normal default, and the dialog says so.
     *  Scope is selection/order/groups only. */
    private void confirmResetLabels() {
        Store.Mode em = editMode();
        boolean custom = "custom".equals(em.type);
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.overlay_reset_labels_title, em.name))
                .setMessage(custom
                        ? str(R.string.overlay_reset_labels_custom_msg)
                        : str(R.string.overlay_reset_labels_msg, em.name))
                .setPositiveButton(str(R.string.overlay_reset), (d, w) -> {
                    snapshotForUndo(em, false, str(
                            R.string.overlay_labels_reset_done, em.name));
                    String type = custom ? "normal" : em.type;
                    for (Store.Mode def : Store.defaults())
                        if (def.type.equals(type)) {
                            em.labels = new ArrayList<>(def.labels);
                            em.leftLabels = new ArrayList<>(
                                    def.leftLabels);
                            em.centerLabels = new ArrayList<>(
                                    def.centerLabels);
                        }
                    saveEdit();
                    rebuildSegment();
                    updatePreview();
                    showUndoBar();
                })
                .setNegativeButton(str(R.string.settings_cancel), null)
                .show();
    }

    private void confirmResetStyle() {
        Store.Mode em = editMode();
        new AlertDialog.Builder(ctx)
                .setTitle(str(R.string.overlay_reset_mode_title, em.name))
                .setMessage(str(R.string.overlay_reset_mode_msg))
                .setPositiveButton(str(R.string.overlay_reset), (d, w) -> {
                    snapshotForUndo(em, true, str(
                            R.string.overlay_style_reset_done, em.name));
                    resetModeStyle(em);
                    saveEdit();
                    rebuildSegment();
                    updatePreview();
                    showUndoBar();
                })
                .setNegativeButton(str(R.string.settings_cancel), null)
                .show();
    }

    private void resetModeStyle(Store.Mode m) {
        m.x = "landscape".equals(m.type) ? 2420 : 1070; m.y = 4;
        m.leftX = 8; m.leftY = 4; m.centerX = 0; m.centerY = 4;
        m.textSize = 10f; m.spacing = 8; m.letterSpacing = 0.02f;
        m.opacity = 100; m.font = "Default"; m.draggable = true;
        m.outlineOn = true; m.shadowOn = true;
        m.outlineStrength = 70; m.shadowStrength = 70;
        m.intervalMs = "gaming".equals(m.type) ? 1000
                : "charging".equals(m.type) ? 5000 : 2000;
    }

    private void snapshotForUndo(Store.Mode em, boolean style,
            String message) {
        undoSnapshot = em.copy(em.id, em.name);
        undoModeId = em.id;
        undoIsStyle = style;
        undoMessage = message;
    }

    private void showUndoBar() {
        hideUndoBar();
        if (undoHost == null || undoSnapshot == null) return;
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
        bar.addView(Theme.text(ctx, undoMessage, 14, Theme.TEXT, false),
                Theme.lpW(ctx, 1));
        TextView undo = Theme.text(ctx, str(R.string.overlay_undo), 14,
                Theme.ACCENT, true);
        undo.setGravity(Gravity.CENTER);
        undo.setPadding(Theme.dp(ctx, 12), Theme.dp(ctx, 10),
                Theme.dp(ctx, 12), Theme.dp(ctx, 10));
        undo.setOnClickListener(v -> undoLast());
        UiFactory.clickable(undo, str(R.string.overlay_undo));
        undo.setBackground(UiFactory.rippleBg(ctx, Color.TRANSPARENT,
                12, 0));
        bar.addView(undo);
        TextView dismiss = Theme.text(ctx, "✕", 14, Theme.FAINT, false);
        dismiss.setGravity(Gravity.CENTER);
        dismiss.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 10),
                Theme.dp(ctx, 10), Theme.dp(ctx, 10));
        dismiss.setOnClickListener(v -> hideUndoBar());
        UiFactory.clickable(dismiss, str(R.string.overlay_dismiss));
        dismiss.setForeground(UiFactory.rippleFg(ctx, 999));
        bar.addView(dismiss);
        undoHost.addView(bar);
        handler.postDelayed(undoTimeout, 10000);
    }

    private void hideUndoBar() {
        handler.removeCallbacks(undoTimeout);
        if (undoHost != null) undoHost.removeAllViews();
    }

    private void undoLast() {
        if (undoSnapshot == null || undoModeId == null) return;
        for (Store.Mode m : store.modes) {
            if (!m.id.equals(undoModeId)) continue;
            if (undoIsStyle) m.copyStyleFrom(undoSnapshot);
            else {
                m.labels = new ArrayList<>(undoSnapshot.labels);
                m.leftLabels = new ArrayList<>(undoSnapshot.leftLabels);
                m.centerLabels = new ArrayList<>(
                        undoSnapshot.centerLabels);
            }
            break;
        }
        undoSnapshot = null; undoModeId = null; undoMessage = null;
        hideUndoBar();
        saveEdit();
        rebuildSegment();
        updatePreview();
    }

    // ================= shared small controls =================

    private TextView segPill(String s) {
        TextView t = Theme.text(ctx, s, 13, Theme.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(Theme.dp(ctx, 10), Theme.dp(ctx, 9),
                Theme.dp(ctx, 10), Theme.dp(ctx, 9));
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
        pill.setTypeface(android.graphics.Typeface.create("sans-serif",
                sel ? android.graphics.Typeface.BOLD
                        : android.graphics.Typeface.NORMAL));
        pill.setSelected(sel);
    }

    private LinearLayout.LayoutParams actLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p.setMargins(0, 0, Theme.dp(ctx, 7), 0);
        return p;
    }
    private LinearLayout.LayoutParams actLpLast() {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }
    private TextView actionBtn(String label,
            View.OnClickListener click) {
        return Theme.smallButton(ctx, label, click);
    }
}
