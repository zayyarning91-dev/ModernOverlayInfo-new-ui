package com.modern.overlayinfo.newui;

import android.animation.*;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Material You (Material 3 dark): plum-charcoal, tonal lavender cards, peach accent. */
final class Theme {
    static final int BG = Color.rgb(23, 17, 31);          // #17111F
    static final int ACCENT_CHG = Color.rgb(255, 160, 122); // charging peach/orange
    static final int ACCENT_DIS = Color.rgb(110, 231, 200); // discharging mint-teal
    static final int ACCENT2_DIS = Color.rgb(183, 166, 255); // discharging lavender
    static int ACCENT = ACCENT_CHG;   // live state accent (see setCharging)
    static boolean chargingAccent = true;
    static int accent2() { return chargingAccent ? Color.rgb(255, 196, 160) : ACCENT2_DIS; }
    static int withAlpha(int c, int a) { return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c)); }
    static int lerpColor(int a, int b, float f) {
        return Color.rgb(Math.round(Color.red(a)+(Color.red(b)-Color.red(a))*f),
            Math.round(Color.green(a)+(Color.green(b)-Color.green(a))*f),
            Math.round(Color.blue(a)+(Color.blue(b)-Color.blue(a))*f));
    }
    static final int TEXT = Color.rgb(243, 238, 250);
    static final int SUB = Color.rgb(196, 186, 214);
    static final int FAINT = Color.rgb(170, 160, 196); // #AAA0C4 (Phase 6 contrast)
    // Semantic state colours (Phase 6): use these, not raw reds/greens.
    static final int OK = Color.rgb(110, 231, 200);
    static final int WARN = Color.rgb(255, 196, 110);
    static final int ERROR = Color.rgb(255, 138, 150);
    static final int OK_BG = Color.rgb(24, 54, 48);
    static final int WARN_BG = Color.rgb(62, 44, 20); // dark amber banner
    static final int ERROR_BG = Color.rgb(66, 30, 40);
    static final int PANEL = Color.rgb(42, 33, 56);       // #2A2138
    static final int PANEL2 = Color.rgb(59, 47, 82);      // #3B2F52
    static final int PANEL3 = Color.rgb(33, 26, 46);
    static final int BORDER = Color.argb(0, 0, 0, 0);
    static final int BORDER_SOFT = Color.argb(46, 255, 255, 255);
    static int DARK = Color.rgb(43, 24, 16);        // on-accent (state-aware)
    static final int LAV = Color.rgb(143, 124, 196);

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable panel(Context c, int fill, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    static GradientDrawable gradientPanel(Context c, int c1, int c2, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{c1, c2});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static GradientDrawable pill(Context c, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 999));
        g.setColor(selected ? ACCENT : PANEL2);
        return g;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(true); // font scaling: never clip ascenders
        return t;
    }

    /** Vertical container whose CONTAINER children always span full width.
     *  v1.2.0 bug: cards added with wrap_content LP shrank to content
     *  (Today half-width, Modes/Settings cards ~60%). Leaf views (text,
     *  switches, badges with explicit size) keep their own width. */
    static final class ColLayout extends LinearLayout {
        ColLayout(Context c) { super(c); setOrientation(VERTICAL); }
        @Override public void addView(View child) { fix(child); super.addView(child); }
        @Override public void addView(View child, int index) { fix(child); super.addView(child, index); }
        @Override public void addView(View child, ViewGroup.LayoutParams params) {
            if (child instanceof LinearLayout && params instanceof LayoutParams
                    && ((LayoutParams) params).weight == 0
                    && params.width == ViewGroup.LayoutParams.WRAP_CONTENT)
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            super.addView(child, params);
        }
        private void fix(View child) {
            if (child instanceof LinearLayout) {
                ViewGroup.LayoutParams raw = child.getLayoutParams();
                if (raw instanceof LayoutParams) {
                    if (((LayoutParams) raw).weight == 0
                            && raw.width == ViewGroup.LayoutParams.WRAP_CONTENT)
                        raw.width = ViewGroup.LayoutParams.MATCH_PARENT;
                } else if (raw == null) {
                    child.setLayoutParams(new LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            }
        }
    }
    static LinearLayout col(Context c) { return new ColLayout(c); }
    static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    static LinearLayout.LayoutParams lpW(Context c, float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }
    /** FIX (v1.1.0 root cause): default was MATCH_PARENT, stretching pills/labels
     *  full-width and pushing siblings off-screen. Default is WRAP_CONTENT. */
    static void margins(View v, Context c, int l, int t, int r, int b) {
        ViewGroup.LayoutParams raw = v.getLayoutParams();
        LinearLayout.LayoutParams p;
        if (raw instanceof LinearLayout.LayoutParams) p = (LinearLayout.LayoutParams) raw;
        else p = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        v.setLayoutParams(p);
    }

    /** Compact switch 44x26: ON = solid accent track + white thumb,
     *  OFF = grey-lavender track + light thumb. (Platform Switch tint rendered
     *  near-black/brown on device — unreadable.) */
    static final class ToggleView extends View implements android.widget.Checkable {
        interface OnCheckedChangeListener { void onCheckedChanged(ToggleView v, boolean on); }
        boolean checked; OnCheckedChangeListener listener;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        ToggleView(Context c, boolean on) {
            super(c); checked = on;
            // 48dp touch target, compact 44x26 visual track centred.
            setLayoutParams(new LinearLayout.LayoutParams(
                    dp(c, UiFactory.MIN_TOUCH_DP), dp(c, UiFactory.MIN_TOUCH_DP)));
            setMinimumWidth(dp(c, UiFactory.MIN_TOUCH_DP));
            setMinimumHeight(dp(c, UiFactory.MIN_TOUCH_DP));
            setFocusable(true);
            // CRITICAL (v1.9.1): a plain View is NOT clickable by
            // default, so performClick() was never reached by touch
            // and every switch tap did nothing. 
            setClickable(true);
            setContentDescription("Switch");
        }
        void setOnCheckedChangeListener(OnCheckedChangeListener l) { listener = l; }
        @Override public boolean isChecked() { return checked; }
        @Override public void setChecked(boolean on) { setChecked(on, false); }
        @Override public void toggle() { setChecked(!checked, true); }
        void setChecked(boolean on, boolean notify) {
            if (checked == on) return;
            checked = on; invalidate();
            sendAccessibilityEvent(
                android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            if (notify && listener != null) listener.onCheckedChanged(this, on);
        }
        @Override public boolean performClick() {
            if (!isEnabled()) return false;
            toggle();
            return super.performClick();
        }
        @Override public void onInitializeAccessibilityNodeInfo(
                android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(checked);
            info.setClickable(true);
        }
        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(dp(getContext(), UiFactory.MIN_TOUCH_DP),
                    dp(getContext(), UiFactory.MIN_TOUCH_DP));
        }
        @Override protected void onDraw(Canvas cv) {
            float tw = dp(getContext(), 44), th = dp(getContext(), 26);
            float left = (getWidth() - tw) / 2f, top = (getHeight() - th) / 2f;
            Paint p = paint; p.reset(); p.setAntiAlias(true);
            p.setColor(checked ? ACCENT : Color.rgb(74, 63, 96));
            if (!isEnabled()) p.setAlpha(110);
            rect.set(left, top, left + tw, top + th);
            cv.drawRoundRect(rect, th / 2f, th / 2f, p);
            float r = th / 2f - dp(getContext(), 3);
            float cx = checked ? left + tw - th / 2f : left + th / 2f;
            float cy = top + th / 2f;
            p.setColor(Color.rgb(248, 246, 252));
            if (!isEnabled()) p.setAlpha(160);
            cv.drawCircle(cx, cy, r, p);
        }
    }
    static ToggleView toggle(Context c, boolean on) { return new ToggleView(c, on); }

    static TextView pillButton(Context c, String label, boolean selected, View.OnClickListener click) {
        TextView t = text(c, label, 13, selected ? DARK : TEXT, selected);
        UiFactory.buttonText(t, label);
        t.setBackground(UiFactory.compactBg(c, selected ? ACCENT : PANEL2, 999, 0, 2, 8));
        t.setPadding(dp(c, 11), dp(c, 6), dp(c, 11), dp(c, 6));
        t.setOnClickListener(click);
        return t;
    }

    static TextView smallButton(Context c, String label, View.OnClickListener click) {
        TextView t = text(c, label, 12.5f, TEXT, false);
        UiFactory.buttonText(t, label);
        t.setBackground(UiFactory.compactBg(c, PANEL2, 999, 0, 3, 8));
        t.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        t.setOnClickListener(click);
        return t;
    }

    static TextView section(Context c, String s) {
        TextView t = text(c, s, 12, SUB, true);
        t.setLetterSpacing(0.08f);
        return t;
    }

    static View redDot(Context c, float sizeDp) { return dot(c, sizeDp, ACCENT); }
    static View dot(Context c, float sizeDp, int color) {
        View v = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** Canvas-drawn icons. */
    static final class IconView extends View {
        final String kind; int color; float strokeDp = 1.9f;
        IconView(Context c, String kind, int color) { super(c); this.kind = kind; this.color = color; }
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        void setColor(int col) { color = col; invalidate(); }
        private RectF rectSet(float l, float t, float r, float b) {
            rect.set(l, t, r, b); return rect;
        }
        @Override protected void onDraw(Canvas cv) {
            Paint p = paint; p.reset(); p.setAntiAlias(true); path.reset();
            p.setColor(color); p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(getContext(), strokeDp)); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, r = Math.min(w, h) * 0.34f;
            switch (kind) {
                case "power":
                    cv.drawArc(rectSet(cx - r, cy - r, cx + r, cy + r), -55, 290, false, p);
                    cv.drawLine(cx, cy - r * 1.25f, cx, cy - r * 0.1f, p); break;
                case "home": {
                    path.reset(); 
                    path.moveTo(cx - r, cy + r * 0.1f); path.lineTo(cx, cy - r); path.lineTo(cx + r, cy + r * 0.1f);
                    path.moveTo(cx - r * 0.65f, cy - r * 0.25f); path.lineTo(cx - r * 0.65f, cy + r);
                    path.lineTo(cx + r * 0.65f, cy + r); path.lineTo(cx + r * 0.65f, cy - r * 0.25f);
                    cv.drawPath(path, p); break; }
                case "grid": case "sliders": {
                    if ("grid".equals(kind)) {
                        float s = r * 0.82f, g = r * 0.22f;
                        for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                            float x = cx - s + i * (s + g), y = cy - s + j * (s + g);
                            cv.drawRoundRect(rectSet(x, y, x + s - g * 0.4f, y + s - g * 0.4f), r * 0.2f, r * 0.2f, p);
                        }
                    } else {
                        for (int i = -1; i <= 1; i++) {
                            float y = cy + i * r * 0.75f;
                            cv.drawLine(cx - r, y, cx + r, y, p);
                            p.setStyle(Paint.Style.FILL);
                            cv.drawCircle(cx + (i == 0 ? -r * 0.35f : r * 0.35f), y, r * 0.22f, p);
                            p.setStyle(Paint.Style.STROKE);
                        }
                    } break; }
                case "tag": {
                    path.reset(); 
                    path.moveTo(cx - r, cy - r * 0.2f); path.lineTo(cx - r * 0.2f, cy - r);
                    path.lineTo(cx + r, cy - r); path.lineTo(cx + r, cy + r * 0.2f);
                    path.lineTo(cx + r * 0.2f, cy + r); path.lineTo(cx - r, cy - r * 0.2f);
                    cv.drawPath(path, p);
                    p.setStyle(Paint.Style.FILL);
                    cv.drawCircle(cx + r * 0.45f, cy - r * 0.45f, r * 0.16f, p); break; }
                case "gear":
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        cv.drawLine(cx + (float) Math.cos(a) * r * 0.72f, cy + (float) Math.sin(a) * r * 0.72f,
                                cx + (float) Math.cos(a) * r * 1.05f, cy + (float) Math.sin(a) * r * 1.05f, p);
                    }
                    cv.drawCircle(cx, cy, r * 0.62f, p); break;
                case "drag":
                    p.setStyle(Paint.Style.FILL);
                    for (int i = 0; i < 3; i++) for (int j = 0; j < 2; j++)
                        cv.drawCircle(cx + (j - 0.5f) * r * 0.75f, cy + (i - 1) * r * 0.75f, r * 0.17f, p);
                    break;
                case "bolt": {
                    path.reset(); 
                    path.moveTo(cx + r * 0.25f, cy - r); path.lineTo(cx - r * 0.55f, cy + r * 0.15f);
                    path.lineTo(cx - r * 0.02f, cy + r * 0.15f); path.lineTo(cx - r * 0.25f, cy + r);
                    path.lineTo(cx + r * 0.55f, cy - r * 0.15f); path.lineTo(cx + r * 0.02f, cy - r * 0.15f);
                    path.close(); p.setStyle(Paint.Style.FILL); cv.drawPath(path, p); break; }
                case "check": {
                    path.reset(); 
                    path.moveTo(cx - r, cy); path.lineTo(cx - r * 0.3f, cy + r * 0.7f); path.lineTo(cx + r, cy - r * 0.7f);
                    cv.drawPath(path, p); break; }
                case "bell":
                    cv.drawArc(rectSet(cx - r * 0.8f, cy - r, cx + r * 0.8f, cy + r * 0.7f), 180, 180, false, p);
                    cv.drawLine(cx - r * 0.8f, cy - r * 0.15f, cx - r * 0.8f, cy + r * 0.55f, p);
                    cv.drawLine(cx + r * 0.8f, cy - r * 0.15f, cx + r * 0.8f, cy + r * 0.55f, p);
                    cv.drawLine(cx - r, cy + r * 0.55f, cx + r, cy + r * 0.55f, p);
                    p.setStyle(Paint.Style.FILL); cv.drawCircle(cx, cy + r * 0.95f, r * 0.18f, p); break;
                case "search":
                    cv.drawCircle(cx - r * 0.25f, cy - r * 0.25f, r * 0.75f, p);
                    cv.drawLine(cx + r * 0.3f, cy + r * 0.3f, cx + r, cy + r, p); break;
                case "plus":
                    cv.drawLine(cx - r, cy, cx + r, cy, p); cv.drawLine(cx, cy - r, cx, cy + r, p); break;
                case "dots":
                    p.setStyle(Paint.Style.FILL);
                    for (int i = -1; i <= 1; i++) cv.drawCircle(cx + i * r * 0.8f, cy, r * 0.18f, p);
                    break;
                case "game":
                    cv.drawRoundRect(rectSet(cx - r * 1.15f, cy - r * 0.65f, cx + r * 1.15f, cy + r * 0.75f), r * 0.6f, r * 0.6f, p);
                    cv.drawLine(cx - r * 0.65f, cy, cx - r * 0.25f, cy, p);
                    cv.drawLine(cx - r * 0.45f, cy - r * 0.2f, cx - r * 0.45f, cy + r * 0.2f, p);
                    p.setStyle(Paint.Style.FILL);
                    cv.drawCircle(cx + r * 0.45f, cy - r * 0.15f, r * 0.13f, p);
                    cv.drawCircle(cx + r * 0.75f, cy + r * 0.15f, r * 0.13f, p); break;
                case "image":
                    cv.drawRoundRect(rectSet(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.8f), r * 0.25f, r * 0.25f, p);
                    p.setStyle(Paint.Style.FILL); cv.drawCircle(cx - r * 0.4f, cy - r * 0.3f, r * 0.16f, p);
                    p.setStyle(Paint.Style.STROKE);
                    path.reset(); path.moveTo(cx - r, cy + r * 0.8f); path.lineTo(cx - r * 0.2f, cy);
                    path.lineTo(cx + r * 0.3f, cy + r * 0.45f); path.lineTo(cx + r * 0.6f, cy + r * 0.1f);
                    path.lineTo(cx + r, cy + r * 0.8f); cv.drawPath(path, p); break;
                case "battery":
                    cv.drawRoundRect(rectSet(cx - r * 0.55f, cy - r, cx + r * 0.55f, cy + r), r * 0.2f, r * 0.2f, p);
                    cv.drawLine(cx - r * 0.25f, cy - r * 1.2f, cx + r * 0.25f, cy - r * 1.2f, p);
                    p.setStyle(Paint.Style.FILL);
                    cv.drawRect(cx - r * 0.35f, cy + r * 0.1f, cx + r * 0.35f, cy + r * 0.8f, p); break;
                case "clock":
                    cv.drawCircle(cx, cy, r, p);
                    cv.drawLine(cx, cy, cx, cy - r * 0.6f, p);
                    cv.drawLine(cx, cy, cx + r * 0.45f, cy + r * 0.2f, p); break;
                case "temp":
                    cv.drawRoundRect(rectSet(cx - r * 0.28f, cy - r, cx + r * 0.28f, cy + r * 0.45f), r * 0.28f, r * 0.28f, p);
                    cv.drawCircle(cx, cy + r * 0.62f, r * 0.42f, p); break;
                case "heart": {
                    path.reset(); 
                    path.moveTo(cx, cy + r * 0.9f);
                    path.cubicTo(cx - r * 1.4f, cy - r * 0.1f, cx - r * 0.7f, cy - r * 1.1f, cx, cy - r * 0.35f);
                    path.cubicTo(cx + r * 0.7f, cy - r * 1.1f, cx + r * 1.4f, cy - r * 0.1f, cx, cy + r * 0.9f);
                    cv.drawPath(path, p); break; }
                case "music":
                    cv.drawLine(cx + r * 0.5f, cy - r, cx + r * 0.5f, cy + r * 0.55f, p);
                    cv.drawLine(cx + r * 0.5f, cy - r, cx - r * 0.5f, cy - r * 0.7f, p);
                    cv.drawLine(cx - r * 0.5f, cy - r * 0.7f, cx - r * 0.5f, cy + r * 0.8f, p);
                    p.setStyle(Paint.Style.FILL);
                    cv.drawCircle(cx - r * 0.75f, cy + r * 0.8f, r * 0.3f, p);
                    cv.drawCircle(cx + r * 0.25f, cy + r * 0.55f, r * 0.3f, p); break;
                case "refresh":
                    cv.drawArc(rectSet(cx - r, cy - r, cx + r, cy + r), -60, 300, false, p);
                    path.reset(); path.moveTo(cx + r * 0.95f, cy - r * 0.75f);
                    path.lineTo(cx + r * 0.35f, cy - r * 0.8f); path.lineTo(cx + r * 0.8f, cy - r * 0.2f);
                    cv.drawPath(path, p); break;
                case "up": case "down": case "left": case "right": {
                    path.reset(); 
                    if ("up".equals(kind)) { path.moveTo(cx - r, cy + r * 0.5f); path.lineTo(cx, cy - r * 0.6f); path.lineTo(cx + r, cy + r * 0.5f); }
                    if ("down".equals(kind)) { path.moveTo(cx - r, cy - r * 0.5f); path.lineTo(cx, cy + r * 0.6f); path.lineTo(cx + r, cy - r * 0.5f); }
                    if ("left".equals(kind)) { path.moveTo(cx + r * 0.5f, cy - r); path.lineTo(cx - r * 0.6f, cy); path.lineTo(cx + r * 0.5f, cy + r); }
                    if ("right".equals(kind)) { path.moveTo(cx - r * 0.5f, cy - r); path.lineTo(cx + r * 0.6f, cy); path.lineTo(cx - r * 0.5f, cy + r); }
                    cv.drawPath(path, p); break; }
                case "spark": {
                    path.reset(); 
                    path.moveTo(cx, cy - r); path.lineTo(cx + r * 0.28f, cy - r * 0.28f);
                    path.lineTo(cx + r, cy); path.lineTo(cx + r * 0.28f, cy + r * 0.28f);
                    path.lineTo(cx, cy + r); path.lineTo(cx - r * 0.28f, cy + r * 0.28f);
                    path.lineTo(cx - r, cy); path.lineTo(cx - r * 0.28f, cy - r * 0.28f);
                    path.close(); p.setStyle(Paint.Style.FILL); cv.drawPath(path, p); break; }
                case "calendar":
                    cv.drawRoundRect(rectSet(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.9f), r * 0.2f, r * 0.2f, p);
                    cv.drawLine(cx - r, cy - r * 0.25f, cx + r, cy - r * 0.25f, p);
                    cv.drawLine(cx - r * 0.5f, cy - r * 1.1f, cx - r * 0.5f, cy - r * 0.5f, p);
                    cv.drawLine(cx + r * 0.5f, cy - r * 1.1f, cx + r * 0.5f, cy - r * 0.5f, p);
                    break;
                case "wave": {
                    path.reset(); 
                    path.moveTo(cx - r, cy);
                    path.cubicTo(cx - r * 0.4f, cy - r * 0.9f, cx + r * 0.1f, cy + r * 0.9f, cx + r * 0.55f, cy);
                    path.lineTo(cx + r, cy);
                    cv.drawPath(path, p); break; }
                case "opacity":
                    cv.drawCircle(cx, cy, r, p);
                    p.setStyle(Paint.Style.FILL);
                    path.reset(); 
                    path.arcTo(rectSet(cx - r, cy - r, cx + r, cy + r), 90, 180, true);
                    path.close(); cv.drawPath(path, p); break;
                case "outline": {
                    float x0 = cx - r, x1 = cx + r, y0 = cy - r * 0.8f, y1 = cy + r * 0.8f, d = r * 0.42f;
                    for (float x = x0; x < x1; x += d * 1.7f) {
                        cv.drawLine(x, y0, Math.min(x + d, x1), y0, p);
                        cv.drawLine(x, y1, Math.min(x + d, x1), y1, p);
                    }
                    for (float y = y0; y < y1; y += d * 1.7f) {
                        cv.drawLine(x0, y, x0, Math.min(y + d, y1), p);
                        cv.drawLine(x1, y, x1, Math.min(y + d, y1), p);
                    } break; }
                case "shadow":
                    p.setAlpha(110);
                    cv.drawRoundRect(rectSet(cx - r * 0.75f, cy - r * 0.15f, cx + r * 0.95f, cy + r * 0.85f), r * 0.25f, r * 0.25f, p);
                    p.setAlpha(255);
                    cv.drawRoundRect(rectSet(cx - r * 0.95f, cy - r * 0.85f, cx + r * 0.75f, cy + r * 0.15f), r * 0.25f, r * 0.25f, p);
                    break;
                case "target":
                    cv.drawCircle(cx, cy, r * 0.72f, p);
                    p.setStyle(Paint.Style.FILL); cv.drawCircle(cx, cy, r * 0.18f, p);
                    p.setStyle(Paint.Style.STROKE);
                    cv.drawLine(cx, cy - r * 1.15f, cx, cy - r * 0.85f, p);
                    cv.drawLine(cx, cy + r * 0.85f, cx, cy + r * 1.15f, p);
                    cv.drawLine(cx - r * 1.15f, cy, cx - r * 0.85f, cy, p);
                    cv.drawLine(cx + r * 0.85f, cy, cx + r * 1.15f, cy, p); break;
                case "dotsv":
                    p.setStyle(Paint.Style.FILL);
                    for (int i = -1; i <= 1; i++) cv.drawCircle(cx, cy + i * r * 0.8f, r * 0.18f, p);
                    break;
                default:
                    cv.drawCircle(cx, cy, r * 0.7f, p);
            }
        }
    }

    /** Smaller G battery-cell hero: rounded cell, cap, gentle 4s wave fill. */
    static final class CellView extends View {
        int pct=0; boolean charging=false; float phase=0f, level=0f;
        private ValueAnimator waveAnim, levelAnim;
        // Phase 5 preallocated draw objects + cached fill shader.
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final Path wavePath = new Path();
        private final RectF cellRect = new RectF();
        private final RectF tmpRect = new RectF();
        private final Matrix shaderMatrix = new Matrix();
        private LinearGradient fillShader;
        private int fillShaderC1, fillShaderC2;
        CellView(Context c){super(c);}
        void setState(int p,boolean chg,boolean animate){
            pct=Math.max(0,Math.min(100,p)); charging=chg;
            if(animate){ if(levelAnim!=null)levelAnim.cancel();
                levelAnim=ValueAnimator.ofFloat(0f,pct/100f); levelAnim.setDuration(1200);
                levelAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
                levelAnim.addUpdateListener(a->{level=(Float)a.getAnimatedValue();invalidate();});
                levelAnim.start();
            } else level=pct/100f;
            startWave(); invalidate();
        }
        void stopAnimations(){ if(waveAnim!=null)waveAnim.cancel(); if(levelAnim!=null)levelAnim.cancel(); }
        private void startWave(){ if(!isAttachedToWindow()||getVisibility()!=VISIBLE||getWindowVisibility()!=VISIBLE)return;
            // Honour system animation scale: scale 0 = no wave
            // (an infinite animator at 0 duration would spin).
            try{ if(android.provider.Settings.Global.getFloat(getContext().getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)<=0f)return;
            }catch(Throwable ignored){}
            if(waveAnim!=null&&waveAnim.isRunning())return;
            waveAnim=ValueAnimator.ofFloat(0f,(float)(Math.PI*2)); waveAnim.setDuration(4000);
            waveAnim.setRepeatCount(ValueAnimator.INFINITE);
            waveAnim.setInterpolator(new android.view.animation.LinearInterpolator());
            waveAnim.addUpdateListener(a->{phase=(Float)a.getAnimatedValue();invalidate();});
            waveAnim.start(); }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();startWave();}
        @Override protected void onWindowVisibilityChanged(int v){super.onWindowVisibilityChanged(v);if(v==VISIBLE)startWave();else stopAnimations();}
        @Override protected void onVisibilityChanged(View v,int vis){super.onVisibilityChanged(v,vis);if(vis==VISIBLE)startWave();else stopAnimations();}
        @Override protected void onDetachedFromWindow(){stopAnimations();super.onDetachedFromWindow();}
        @Override protected void onDraw(Canvas cv){
            float w=getWidth(),h=getHeight(),pad=dp(getContext(),5);
            float capW=w*0.34f,capH=dp(getContext(),9);
            Paint cap=paint; cap.reset(); cap.setAntiAlias(true); cap.setColor(withAlpha(SUB,170));
            tmpRect.set(w/2f-capW/2f,pad,w/2f+capW/2f,pad+capH);
            cv.drawRoundRect(tmpRect,dp(getContext(),4),dp(getContext(),4),cap);
            RectF cell=cellRect; cell.set(pad,pad+capH-2,w-pad,h-pad);
            float rad=dp(getContext(),17);
            Paint bg=paint; bg.reset(); bg.setAntiAlias(true); bg.setColor(Color.argb(70,255,235,225));
            cv.drawRoundRect(cell,rad,rad,bg);
            cv.save(); clipPath.reset(); clipPath.addRoundRect(cell,rad,rad,Path.Direction.CW); cv.clipPath(clipPath);
            float top=cell.top+cell.height()*(1f-level);
            Path wave=wavePath; wave.reset(); wave.moveTo(cell.left,cell.bottom);
            for(float x=cell.left;x<=cell.right;x+=5){
                float y=top+(float)Math.sin(phase+(x-cell.left)/Math.max(1,cell.width())*5.2f)*dp(getContext(),3.2f)
                    +(float)Math.sin(phase*0.62f+(x-cell.left)/Math.max(1,cell.width())*8f)*dp(getContext(),1.2f);
                wave.lineTo(x,y);
            }
            wave.lineTo(cell.right,cell.bottom); wave.close();
            Paint fill=paint; fill.reset(); fill.setAntiAlias(true);
            if(fillShader==null||accent2()!=fillShaderC1||ACCENT!=fillShaderC2){
                fillShader=new LinearGradient(0,0,0,1,accent2(),ACCENT,Shader.TileMode.CLAMP);
                fillShaderC1=accent2(); fillShaderC2=ACCENT;
            }
            shaderMatrix.setScale(1f,Math.max(1f,cell.bottom-top));
            shaderMatrix.postTranslate(0,top);
            fillShader.setLocalMatrix(shaderMatrix);
            fill.setShader(fillShader);
            cv.drawPath(wave,fill);
            Paint shine=paint; shine.reset(); shine.setAntiAlias(true); shine.setColor(Color.argb(42,255,255,255));
            tmpRect.set(cell.left+dp(getContext(),7),cell.top+dp(getContext(),8),cell.left+dp(getContext(),20),cell.bottom-dp(getContext(),10));
            cv.drawRoundRect(tmpRect,dp(getContext(),7),dp(getContext(),7),shine);
            cv.restore();
            Paint outline=paint; outline.reset(); outline.setAntiAlias(true); outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(dp(getContext(),1.6f)); outline.setColor(withAlpha(ACCENT,190));
            cv.drawRoundRect(cell,rad,rad,outline);
            float cx=w/2f,cy=h*0.58f,r=Math.min(w,h)*0.17f;
            Paint icon=paint; icon.reset(); icon.setAntiAlias(true); icon.setColor(Color.argb(225,255,255,255));
            if(charging){ Path bolt=wavePath; bolt.reset();
                bolt.moveTo(cx+r*0.28f,cy-r); bolt.lineTo(cx-r*0.58f,cy+r*0.16f); bolt.lineTo(cx-r*0.02f,cy+r*0.16f);
                bolt.lineTo(cx-r*0.28f,cy+r); bolt.lineTo(cx+r*0.58f,cy-r*0.16f); bolt.lineTo(cx+r*0.02f,cy-r*0.16f); bolt.close();
                cv.drawPath(bolt,icon);
            } else { icon.setStyle(Paint.Style.STROKE); icon.setStrokeWidth(dp(getContext(),3)); icon.setStrokeCap(Paint.Cap.ROUND);
                cv.drawLine(cx,cy-r,cx,cy+r*0.72f,icon);
                Path a=wavePath; a.reset(); a.moveTo(cx-r*0.55f,cy+r*0.25f); a.lineTo(cx,cy+r*0.85f); a.lineTo(cx+r*0.55f,cy+r*0.25f); cv.drawPath(a,icon); }
        }
    }
    static final class HealthRingView extends View {
        int pct=-1; HealthRingView(Context c){super(c);}
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private SweepGradient arcShader;
        private float arcShaderCx = -1, arcShaderCy = -1;
        void setPct(int p){pct=p;invalidate();}
        @Override protected void onDraw(Canvas cv){
            float w=getWidth(),h=getHeight(),cx=w/2f,cy=h/2f,stroke=dp(getContext(),9);
            float r=Math.min(w,h)/2f-stroke/2f-dp(getContext(),2);
            rect.set(cx-r,cy-r,cx+r,cy+r);
            Paint track=paint;track.reset();track.setAntiAlias(true);track.setStyle(Paint.Style.STROKE);track.setStrokeWidth(stroke);
            track.setColor(Color.argb(70,170,150,215));track.setStrokeCap(Paint.Cap.ROUND);cv.drawArc(rect,0,360,false,track);
            if(pct>=0){Paint arc=paint;arc.reset();arc.setAntiAlias(true);arc.setStyle(Paint.Style.STROKE);arc.setStrokeWidth(stroke);
                arc.setStrokeCap(Paint.Cap.ROUND);
                if(arcShader==null||cx!=arcShaderCx||cy!=arcShaderCy){
                    arcShader=new SweepGradient(cx,cy,new int[]{ACCENT_CHG,ACCENT2_DIS,ACCENT_DIS,ACCENT_CHG},new float[]{0f,0.45f,0.8f,1f});
                    arcShaderCx=cx;arcShaderCy=cy;
                }
                arc.setShader(arcShader);
                cv.save();cv.rotate(-90,cx,cy);cv.drawArc(rect,0,Math.max(2,pct*3.6f),false,arc);cv.restore();}
        }
    }

}
