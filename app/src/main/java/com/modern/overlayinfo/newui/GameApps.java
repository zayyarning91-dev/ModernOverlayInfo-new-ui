package com.modern.overlayinfo.newui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Game apps picker (v1.1.2): choose the apps that trigger Gaming
 * mode from the installed launchable-app list instead of typing
 * package names. Selection instant-saves to the existing
 * "game_packages" key in the exact comma format
 * OverlayService.isGame parses (split on [,\\s]+), so export /
 * import and the trigger itself are unchanged. Packages that were
 * entered by hand and are not installed/launchable stay visible
 * as selected "Not installed" rows -- never silently dropped.
 *
 * Package visibility: ACTION_MAIN + CATEGORY_LAUNCHER query plus
 * the matching <queries> intent in the manifest. No
 * QUERY_ALL_PACKAGES, no new permission. The app list and icons
 * load off the main thread (Exec.io); no static Activity/View
 * references, everything is instance state cleared on dismiss /
 * dispose.
 */
final class GameApps {

    /** One launchable app (or a remembered missing package). */
    static final class AppEntry {
        final String pkg;
        final String label;
        final boolean installed;
        Drawable icon; // null for missing packages

        AppEntry(String pkg, String label, boolean installed) {
            this.pkg = pkg;
            this.label = label == null || label.trim().isEmpty()
                    ? pkg : label.trim();
            this.installed = installed;
        }
    }

    // ================= pure helpers (JVM-testable) =================

    /** Parse the stored list exactly like OverlayService.isGame:
     *  split on commas/whitespace, dedupe, keep order. */
    static LinkedHashSet<String> parsePackages(String raw) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw == null) return out;
        for (String p : raw.split("[,\\s]+")) {
            String v = p.trim();
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    /** Serialize back to the stored comma format. */
    static String serializePackages(Collection<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        if (pkgs != null)
            for (String p : pkgs) {
                if (p == null || p.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(p.trim());
            }
        return sb.toString();
    }

    /** Installed entries + one missing entry per selected package
     *  that is not in the installed list (preserved, selectable). */
    static List<AppEntry> withMissing(List<AppEntry> installed,
                                      Set<String> selected) {
        List<AppEntry> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (installed != null)
            for (AppEntry e : installed)
                if (e != null && seen.add(e.pkg)) out.add(e);
        if (selected != null)
            for (String pkg : selected)
                if (pkg != null && !pkg.trim().isEmpty()
                        && seen.add(pkg.trim()))
                    out.add(new AppEntry(pkg.trim(), pkg.trim(), false));
        return out;
    }

    /** Selected first, then alphabetical by label (package as
     *  tiebreak). Stable for equal keys. */
    static List<AppEntry> sortSelectedFirst(List<AppEntry> entries,
                                            Set<String> selected) {
        List<AppEntry> out = new ArrayList<>(
                entries == null ? Collections.emptyList() : entries);
        final Set<String> sel = selected == null
                ? Collections.emptySet() : selected;
        Collections.sort(out, new Comparator<AppEntry>() {
            @Override public int compare(AppEntry a, AppEntry b) {
                boolean sa = sel.contains(a.pkg);
                boolean sb = sel.contains(b.pkg);
                if (sa != sb) return sa ? -1 : 1;
                int byLabel = a.label.compareToIgnoreCase(b.label);
                return byLabel != 0 ? byLabel
                        : a.pkg.compareToIgnoreCase(b.pkg);
            }
        });
        return out;
    }

    /** Case-insensitive name+package contains filter. */
    static List<AppEntry> filter(List<AppEntry> entries, String query) {
        List<AppEntry> out = new ArrayList<>();
        if (entries == null) return out;
        String q = query == null ? ""
                : query.trim().toLowerCase(Locale.US);
        for (AppEntry e : entries) {
            if (q.isEmpty()
                    || e.label.toLowerCase(Locale.US).contains(q)
                    || e.pkg.toLowerCase(Locale.US).contains(q))
                out.add(e);
        }
        return out;
    }

    // ================= picker sheet =================

    interface Host {
        Context context();
        Store store();
        void applyDialogBars(AlertDialog dialog);
        /** Selection changed + saved: refresh row/trigger text. */
        void onGameAppsChanged();
    }

    private final Host host;
    private final Context ctx;
    private final Store store;
    private boolean disposed = false;

    private AlertDialog dialog;
    private LinearLayout listHost;
    private ScrollView scrollView;
    private TextView selectedChip, statusText;
    private EditText searchInput;
    private List<AppEntry> entries = new ArrayList<>();
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private String query = "";
    private boolean loaded = false;

    GameApps(Host host) {
        this.host = host;
        this.ctx = host.context();
        this.store = host.store();
    }

    private String str(int resId) { return ctx.getString(resId); }
    private String str(int resId, Object... args) {
        return ctx.getString(resId, args);
    }

    void dispose() {
        disposed = true;
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Throwable ignored) {}
            dialog = null;
        }
        clearRefs();
    }

    private void clearRefs() {
        listHost = null;
        scrollView = null;
        selectedChip = statusText = null;
        searchInput = null;
        entries = new ArrayList<>();
    }

    void show() {
        selected.clear();
        selected.addAll(parsePackages(store.getStr("game_packages", "")));
        query = "";
        loaded = false;

        LinearLayout root = Theme.col(ctx);
        root.setBackground(Theme.panel(ctx, Theme.PANEL3, 28, 0));
        root.setPadding(Theme.dp(ctx, 18), Theme.dp(ctx, 14),
                Theme.dp(ctx, 18), Theme.dp(ctx, 14));

        root.addView(Theme.text(ctx, str(R.string.game_apps_title),
                20, Theme.TEXT, true));
        TextView sub = Theme.text(ctx, str(R.string.game_apps_sub),
                12.5f, Theme.SUB, false);
        Theme.margins(sub, ctx, 0, 3, 0, 12);
        root.addView(sub);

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
        searchInput = new EditText(ctx);
        searchInput.setHint(str(R.string.game_apps_search_hint));
        searchInput.setHintTextColor(Theme.FAINT);
        searchInput.setTextColor(Theme.TEXT);
        searchInput.setTextSize(14.5f);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchInput.setContentDescription(
                str(R.string.game_apps_search_hint));
        Theme.margins(searchInput, ctx, 10, 0, 0, 0);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s,
                    int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString();
                rebuildList(true);
            }
        });
        search.addView(searchInput, Theme.lpW(ctx, 1));
        root.addView(search);

        LinearLayout meta = Theme.row(ctx);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        Theme.margins(meta, ctx, 0, 10, 0, 6);
        selectedChip = Theme.text(ctx, "", 12.5f, Theme.ACCENT_DIS,
                true);
        selectedChip.setBackground(Theme.panel(ctx, Theme.OK_BG, 999, 0));
        selectedChip.setPadding(Theme.dp(ctx, 11), Theme.dp(ctx, 5),
                Theme.dp(ctx, 11), Theme.dp(ctx, 5));
        meta.addView(selectedChip);
        TextView tapHint = Theme.text(ctx,
                str(R.string.game_apps_tap_hint), 12, Theme.FAINT,
                false);
        tapHint.setGravity(Gravity.END);
        meta.addView(tapHint, Theme.lpW(ctx, 1));
        root.addView(meta);
        refreshChip();

        statusText = Theme.text(ctx, str(R.string.game_apps_loading),
                13, Theme.SUB, false);
        Theme.margins(statusText, ctx, 2, 10, 0, 10);
        root.addView(statusText);

        scrollView = new ScrollView(ctx);
        UiFactory.scrollable(scrollView);
        listHost = Theme.col(ctx);
        scrollView.addView(listHost, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView done = Theme.text(ctx, str(R.string.game_apps_done),
                15, Theme.DARK, true);
        done.setGravity(Gravity.CENTER);
        done.setBackground(UiFactory.rippleBg(ctx, Theme.ACCENT_DIS,
                999, 0));
        done.setMinimumHeight(Theme.dp(ctx, 52));
        UiFactory.clickable(done, str(R.string.game_apps_done));
        Theme.margins(done, ctx, 0, 12, 0, 0);
        done.setOnClickListener(v -> {
            if (dialog != null) dialog.dismiss();
        });
        root.addView(done);

        dialog = new AlertDialog.Builder(ctx).setView(root).create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Theme.panel(ctx, Theme.PANEL3, 28, 0));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
        }
        dialog.setOnDismissListener(d -> {
            dialog = null;
            clearRefs();
        });
        dialog.show();
        host.applyDialogBars(dialog);
        if (dialog.getWindow() != null)
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (ctx.getResources().getDisplayMetrics()
                            .heightPixels * 0.88f));
        loadApps();
    }

    /** Launchable apps + icons off the main thread. */
    private void loadApps() {
        final Context app = ctx.getApplicationContext();
        final String own = ctx.getPackageName();
        final LinkedHashSet<String> selSnapshot =
                new LinkedHashSet<>(selected);
        Runnable work = () -> {
            List<AppEntry> found = new ArrayList<>();
            try {
                PackageManager pm = app.getPackageManager();
                Intent intent = new Intent(Intent.ACTION_MAIN);
                intent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> infos = pm.queryIntentActivities(
                        intent, 0);
                Map<String, AppEntry> byPkg = new LinkedHashMap<>();
                if (infos != null)
                    for (ResolveInfo ri : infos) {
                        if (ri == null || ri.activityInfo == null)
                            continue;
                        String pkg = ri.activityInfo.packageName;
                        if (pkg == null || pkg.equals(own)
                                || byPkg.containsKey(pkg))
                            continue;
                        CharSequence label = ri.loadLabel(pm);
                        AppEntry e = new AppEntry(pkg,
                                label == null ? pkg
                                        : label.toString(), true);
                        try {
                            e.icon = ri.loadIcon(pm);
                        } catch (Throwable ignored) {
                            e.icon = null;
                        }
                        byPkg.put(pkg, e);
                    }
                found.addAll(byPkg.values());
            } catch (Throwable t) {
                DebugLog.error("game apps list", t);
            }
            final List<AppEntry> ready = sortSelectedFirst(
                    withMissing(found, selSnapshot), selSnapshot);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (disposed || dialog == null) return;
                entries = ready;
                loaded = true;
                rebuildList(false);
            });
        };
        if (!Exec.io(work)) work.run(); // queue full: still answer
    }

    private void refreshChip() {
        if (selectedChip == null) return;
        int n = selected.size();
        selectedChip.setText(ctx.getResources().getQuantityString(
                R.plurals.game_apps_selected_count, n, n));
    }

    /** Rebuild only the list rows; search field, chip and scroll
     *  position survive. Order is fixed at load (selected first),
     *  so toggling a row never makes it jump. */
    private void rebuildList(boolean keepScroll) {
        if (listHost == null) return;
        final int keepY = keepScroll && scrollView != null
                ? scrollView.getScrollY() : 0;
        listHost.removeAllViews();
        if (!loaded) return;
        List<AppEntry> shown = filter(entries, query);
        if (statusText != null) {
            if (entries.isEmpty())
                statusText.setText(str(R.string.game_apps_empty));
            else if (shown.isEmpty())
                statusText.setText(str(R.string.game_apps_no_results));
            else
                statusText.setText("");
            statusText.setVisibility(shown.isEmpty()
                    ? View.VISIBLE : View.GONE);
        }
        for (AppEntry e : shown) listHost.addView(appRow(e));
        if (keepY > 0 && scrollView != null)
            scrollView.post(() -> {
                if (scrollView != null) scrollView.scrollTo(0, keepY);
            });
    }

    private View appRow(final AppEntry e) {
        LinearLayout row = Theme.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(ctx, 4), Theme.dp(ctx, 7),
                Theme.dp(ctx, 4), Theme.dp(ctx, 7));
        row.setMinimumHeight(Theme.dp(ctx, 60));

        if (e.icon != null) {
            ImageView icon = new ImageView(ctx);
            icon.setImageDrawable(e.icon);
            icon.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(icon, new LinearLayout.LayoutParams(
                    Theme.dp(ctx, 40), Theme.dp(ctx, 40)));
        } else {
            row.addView(placeholderIcon());
        }

        LinearLayout texts = Theme.col(ctx);
        Theme.margins(texts, ctx, 12, 0, 8, 0);
        texts.addView(Theme.text(ctx, e.label, 14.5f, Theme.TEXT,
                false));
        String subText = e.installed ? e.pkg
                : str(R.string.game_apps_not_installed, e.pkg);
        TextView sub = Theme.text(ctx, subText, 12, Theme.FAINT,
                false);
        Theme.margins(sub, ctx, 0, 2, 0, 0);
        texts.addView(sub);
        row.addView(texts, Theme.lpW(ctx, 1));

        Theme.ToggleView toggle = Theme.toggle(ctx,
                selected.contains(e.pkg));
        toggle.setContentDescription(str(
                R.string.game_apps_toggle_desc, e.label));
        toggle.setOnCheckedChangeListener((v, on) ->
                setSelected(e.pkg, on));
        row.addView(toggle);

        row.setOnClickListener(v -> toggle.toggle());
        UiFactory.clickable(row, str(R.string.game_apps_row_desc,
                e.label, e.pkg));
        row.setForeground(UiFactory.rippleFg(ctx, 14));
        return row;
    }

    /** 40dp placeholder box for missing-package rows. */
    private View placeholderIcon() {
        android.widget.FrameLayout box =
                new android.widget.FrameLayout(ctx);
        box.setBackground(Theme.panel(ctx, Theme.PANEL2, 12, 0));
        Theme.IconView icon = new Theme.IconView(ctx, "game",
                Theme.FAINT);
        android.widget.FrameLayout.LayoutParams ip =
                new android.widget.FrameLayout.LayoutParams(
                        Theme.dp(ctx, 20), Theme.dp(ctx, 20));
        ip.gravity = Gravity.CENTER;
        box.addView(icon, ip);
        box.setLayoutParams(new LinearLayout.LayoutParams(
                Theme.dp(ctx, 40), Theme.dp(ctx, 40)));
        box.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return box;
    }

    /** Instant-save one selection change (same key/format). */
    private void setSelected(String pkg, boolean on) {
        if (on) selected.add(pkg); else selected.remove(pkg);
        store.putStr("game_packages", serializePackages(selected));
        DebugLog.log("MODE", "game apps selected=" + selected.size());
        OverlayService.autoCheckNow();
        refreshChip();
        host.onGameAppsChanged();
    }
}
