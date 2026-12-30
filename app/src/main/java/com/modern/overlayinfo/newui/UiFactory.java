package com.modern.overlayinfo.newui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.HapticFeedbackConstants;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.ViewGroup;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Phase 6 modularization: shared UI construction helpers extracted
 * from MainActivity/Theme (ripple, touch targets, accessibility
 * labels, haptics, scrollbars). Pure view plumbing, no app state.
 */
final class UiFactory {
    private UiFactory() {}

    /** Minimum interactive size (Material / WCAG target). */
    static final int MIN_TOUCH_DP = 48;

    /** Ripple over a rounded panel fill; mask clips ripple to shape. */
    static Drawable rippleBg(Context c, int fill, float radiusDp, int stroke) {
        GradientDrawable content = Theme.panel(c, fill, radiusDp, stroke);
        GradientDrawable mask = Theme.panel(c, Color.WHITE, radiusDp, 0);
        int ripple = Theme.withAlpha(Color.WHITE, 52);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    /** Borderless ripple foreground for rows that already have a bg. */
    static Drawable rippleFg(Context c, float radiusDp) {
        GradientDrawable mask = Theme.panel(c, Color.WHITE, radiusDp, 0);
        int ripple = Theme.withAlpha(Color.WHITE, 44);
        return new RippleDrawable(ColorStateList.valueOf(ripple), null, mask);
    }


    /** Compact visual inside a full 48dp touch box: the drawable is
     *  inset so a short pill/stepper never paints as a huge circle
     *  (v1.9.1 Labels To L/C/R overlap). Touch area stays 48dp. */
    static Drawable compactBg(Context c, int fill, float radiusDp,
                              int stroke, float insetXDp, float insetYDp) {
        int ix = Theme.dp(c, insetXDp), iy = Theme.dp(c, insetYDp);
        return new InsetDrawable(rippleBg(c, fill, radiusDp, stroke),
                ix, iy, ix, iy);
    }

    /** Pure expanded-bounds math (JVM-testable): centre a child rect
     *  inside at least minW x minH, clamped to the parent. */
    static int[] expandedBounds(int left, int top, int right, int bottom,
                                int minW, int minH,
                                int parentW, int parentH) {
        int w = Math.max(right - left, minW);
        int h = Math.max(bottom - top, minH);
        int cx = (left + right) / 2, cy = (top + bottom) / 2;
        int l = cx - w / 2, t = cy - h / 2;
        l = Math.max(0, Math.min(l, Math.max(0, parentW - w)));
        t = Math.max(0, Math.min(t, Math.max(0, parentH - h)));
        return new int[]{l, t, Math.min(parentW, l + w),
                Math.min(parentH, t + h)};
    }

    /** Composite touch delegate: several compact controls in one
     *  row each get an invisible >=48dp target without inflating
     *  their visual/layout size. Android allows one delegate per
     *  parent, so registrations accumulate here. */
    private static final class TouchExpander extends TouchDelegate {
        private final ViewGroup parent;
        private final java.util.List<Object[]> targets =
                new java.util.ArrayList<>();
        TouchExpander(ViewGroup parent) {
            super(new Rect(), parent); this.parent = parent;
        }
        void add(View child, int minW, int minH) {
            for (Object[] t : targets)
                if (t[0] == child) { t[1] = minW; t[2] = minH; return; }
            targets.add(new Object[]{child, minW, minH});
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int x = (int) e.getX(), y = (int) e.getY();
            for (Object[] t : targets) {
                View child = (View) t[0];
                if (child.getParent() != parent || !child.isShown()
                        || !child.isEnabled()) continue;
                int[] b = expandedBounds(child.getLeft(), child.getTop(),
                        child.getRight(), child.getBottom(),
                        (Integer) t[1], (Integer) t[2],
                        parent.getWidth(), parent.getHeight());
                if (x >= b[0] && x < b[2] && y >= b[1] && y < b[3]) {
                    MotionEvent copy = MotionEvent.obtain(e);
                    copy.setLocation(child.getWidth() / 2f,
                            child.getHeight() / 2f);
                    boolean handled = child.dispatchTouchEvent(copy);
                    copy.recycle();
                    return handled;
                }
            }
            return false;
        }
    }

    /** Register child for an invisible expanded touch target. */
    static void expandTouch(ViewGroup parent, View child,
                            float minWDp, float minHDp) {
        if (parent == null || child == null) return;
        Context c = parent.getContext();
        TouchDelegate existing = parent.getTouchDelegate();
        TouchExpander expander = existing instanceof TouchExpander
                ? (TouchExpander) existing : new TouchExpander(parent);
        expander.add(child, Theme.dp(c, minWDp), Theme.dp(c, minHDp));
        parent.setTouchDelegate(expander);
    }

    /** Apply ripple + 48dp target + description to a clickable view. */
    static <T extends View> T clickable(T v, String description) {
        Context c = v.getContext();
        v.setMinimumHeight(Theme.dp(c, MIN_TOUCH_DP));
        v.setMinimumWidth(Theme.dp(c, MIN_TOUCH_DP));
        if (description != null && !description.isEmpty())
            v.setContentDescription(description);
        v.setFocusable(true);
        return v;
    }

    /** Text button styling shared by pills/small buttons. Text may
     *  wrap (font scaling) instead of clipping at large font sizes. */
    static TextView buttonText(TextView t, String label) {
        Context c = t.getContext();
        t.setGravity(android.view.Gravity.CENTER);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMinHeight(Theme.dp(c, MIN_TOUCH_DP));
        t.setMinWidth(Theme.dp(c, MIN_TOUCH_DP));
        t.setContentDescription(label);
        t.setFocusable(true);
        return t;
    }

    /** Subtle tick for steppers / D-pad (owner: CLOCK_TICK). */
    static void tick(View v) {
        if (v != null) v.performHapticFeedback(
                HapticFeedbackConstants.CLOCK_TICK);
    }

    /** Long pages: visible fading scrollbar, no edge glow clipping. */
    static ScrollView scrollable(ScrollView s) {
        s.setVerticalScrollBarEnabled(true);
        s.setScrollbarFadingEnabled(true);
        s.setScrollBarFadeDuration(600);
        s.setScrollBarDefaultDelayBeforeFade(1200);
        s.setFillViewport(true);
        return s;
    }

    /**
     * Tap = one step, hold = repeat (extracted from MainActivity,
     * Phase 6). CLOCK_TICK haptic on the initial step.
     */
    static void attachHoldRepeat(View btn, Runnable step) {
        final Handler repeat = new Handler(Looper.getMainLooper());
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            step.run();
            repeat.postDelayed(task[0], 80);
        };
        btn.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (v.getParent() != null)
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    tick(v);
                    step.run();
                    repeat.postDelayed(task[0], 400);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    repeat.removeCallbacks(task[0]);
                    if (v.getParent() != null)
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                    v.performClick();
                    return true;
            }
            return false;
        });
    }

    /** Describe an icon-only / symbol-only control for TalkBack. */
    static <T extends View> T describe(T v, String description) {
        if (description != null) v.setContentDescription(description);
        return v;
    }
}
