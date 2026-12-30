package com.modern.overlayinfo.newui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ScaleXSpan;
import android.text.style.StyleSpan;
import java.util.Arrays;
import android.widget.TextView;

/** Single-line text with a black outline pass under the normal (spanned,
 *  per-label-coloured) fill, plus a soft shadow. Keeps white overlay text
 *  readable on white video without a background box. The outline is drawn
 *  from the layout's own text/position, so right-alignment, ellipsizing,
 *  letter spacing and label colours are preserved. */
final class OutlineTextView extends TextView {
    private boolean outlineOn = true, shadowOn = true;
    private int outlineStrength = 70, shadowStrength = 70;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // Phase 5: every onDraw object preallocated (this view redraws
    // per lyric frame / animation frame; allocation there is GC
    // churn on the status bar). The shimmer gradient is a unit
    // shader repositioned with a preallocated Matrix, alpha via
    // paint alpha, so no Shader is allocated per frame either.
    private final Paint fxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] charWidths = new float[64];
    private int[] runBounds = new int[64];
    private final Matrix shimmerMatrix = new Matrix();
    private LinearGradient shimmerShader;
    private static final Class<?>[] SPAN_TYPES = {
            RelativeSizeSpan.class, AbsoluteSizeSpan.class,
            ScaleXSpan.class, StyleSpan.class,
            ForegroundColorSpan.class, Lyrics.KaraokeSpan.class};
    // v1.5.2-beta per-label animation effects drawn per character
    // (wave/typewriter) or as an overlay pass (glow/shimmer).
    private String animType = null;
    private float animProgress = 1f; // value/auto 0..1, show/hide fraction
    private boolean animShowHide = false;
    void setAnimFx(String type, float progress, boolean showHide) {
        animType = type; animProgress = progress; animShowHide = showHide;
        invalidate();
    }
    void clearAnimFx() {
        if (animType == null) return;
        animType = null; animProgress = 1f; invalidate();
    }

    OutlineTextView(Context c) { this(c, false); }
    /** compact = one overlay segment: slim side padding so segmented
     *  rendering keeps the same total width/gaps as the single-line view. */
    OutlineTextView(Context c, boolean compact) {
        super(c);
        // Constant padding so toggling outline/shadow never shifts the
        // right edge; also gives stroke/shadow room so they are not clipped.
        // Compact overlay segment: 1px only, so spacing 0 stays compact
        // (exact gap is coordinator math, not hidden padding).
        int h = compact ? 1
                : Math.round(3 * c.getResources().getDisplayMetrics().density);
        int v = Math.round(2 * c.getResources().getDisplayMetrics().density);
        setPadding(h, v, h, v);
        setIncludeFontPadding(false);
    }

    void setFx(boolean outlineOn, int outlineStrength,
               boolean shadowOn, int shadowStrength) {
        this.outlineOn = outlineOn;
        this.outlineStrength = TextFx.clampStrength(outlineStrength);
        this.shadowOn = shadowOn;
        this.shadowStrength = TextFx.clampStrength(shadowStrength);
        float px = getTextSize();
        if (shadowOn && this.shadowStrength > 0) {
            setShadowLayer(TextFx.shadowRadiusPx(px, this.shadowStrength), 0f,
                    TextFx.shadowDyPx(px, this.shadowStrength),
                    Color.argb(TextFx.alphaFor(this.shadowStrength), 0, 0, 0));
        } else {
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT);
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        boolean perChar = animType != null
                && (TrafficAnimation.WAVE.equals(animType)
                || TrafficAnimation.TYPEWRITER.equals(animType));
        if (perChar && layout != null && layout.getLineCount() > 0) {
            drawPerChar(canvas, layout);
            return;
        }
        // Shadow + outline drawn per span run at the run's own
        // size/position (translation line is a smaller span;
        // full-size copy = black blob). Hidden/unsung runs are
        // skipped, karaoke current part clipped to sung fraction.
        // Marquee: TextView scrolls the fill internally, but
        // the fx passes draw at the unscrolled layout position
        // and would stay stuck at the start (emoji/outline
        // frozen while text rolls, owner v1.10.7). Skip fx
        // passes while rolling; the fill (emoji included)
        // rolls as one, with its shadow layer.
        boolean marquee = (getEllipsize()
                == android.text.TextUtils.TruncateAt.MARQUEE
                && isSelected())
                // v1.10.20 manual background roll: scrolled by
                // scrollTo at 15fps; fx passes would stay stuck.
                || getScrollX() != 0;
        if (!marquee && layout != null && layout.getLineCount() > 0
                && ((outlineOn && outlineStrength > 0)
                    || (shadowOn && shadowStrength > 0)))
            drawFxPasses(canvas, layout);
        // Fill without TextView shadow: our pass already drew it
        // exactly per visible run, so it cannot reveal unsung text
        // or double up. (Marquee keeps the shadow: no fx pass.)
        if (!marquee) getPaint().clearShadowLayer();
        super.onDraw(canvas);
        if (shadowOn && shadowStrength > 0) {
            float px = getTextSize();
            getPaint().setShadowLayer(
                    TextFx.shadowRadiusPx(px, shadowStrength), 0f,
                    TextFx.shadowDyPx(px, shadowStrength),
                    Color.argb(TextFx.alphaFor(shadowStrength), 0, 0, 0));
        }
        if (animType != null && layout != null && layout.getLineCount() > 0
                && (TrafficAnimation.GLOW.equals(animType)
                || TrafficAnimation.SHIMMER.equals(animType)))
            drawOverlayPass(canvas, layout);
    }

    /** mode 0 = shadow pass, mode 1 = outline pass. */
    private void drawFxPasses(Canvas canvas, Layout layout) {
        CharSequence text = layout.getText();
        if (text == null || text.length() == 0) return;
        int voff = verticalOffsetPx(layout);
        for (int mode = 0; mode < 2; mode++) {
            if (mode == 0 && !(shadowOn && shadowStrength > 0)) continue;
            if (mode == 1 && !(outlineOn && outlineStrength > 0)) continue;
            for (int line = 0; line < layout.getLineCount(); line++) {
                int ls = layout.getLineStart(line);
                int le = layout.getLineEnd(line);
                while (le > ls && text.charAt(le - 1) == '\n') le--;
                if (le <= ls) continue;
                float y = getCompoundPaddingTop() + voff
                        + layout.getLineBaseline(line) - getScrollY();
                // Run boundaries from every size/style/hidden span,
                // in a preallocated int[] (sorted + deduped in place).
                int nb = 0;
                nb = addBound(nb, ls); nb = addBound(nb, le);
                if (text instanceof Spanned) {
                    Spanned sp = (Spanned) text;
                    for (Class<?> t : SPAN_TYPES)
                        for (Object span : sp.getSpans(ls, le, t)) {
                            nb = addBound(nb, Math.max(ls,
                                    Math.min(le, sp.getSpanStart(span))));
                            nb = addBound(nb, Math.max(ls,
                                    Math.min(le, sp.getSpanEnd(span))));
                        }
                }
                Arrays.sort(runBounds, 0, nb);
                int prev = -1;
                for (int k = 0; k < nb; k++) {
                    int pt = runBounds[k];
                    if (prev >= 0 && pt > prev)
                        drawFxRun(canvas, layout, text, prev, pt,
                                y, mode);
                    if (pt != prev) prev = pt;
                }
            }
        }
    }
    private int addBound(int nb, int v) {
        if (nb == runBounds.length)
            runBounds = Arrays.copyOf(runBounds, nb * 2);
        runBounds[nb] = v;
        return nb + 1;
    }
    private void drawFxRun(Canvas canvas, Layout layout,
                           CharSequence text, int i, int j,
                           float y, int mode) {
        if (j <= i) return;
        Lyrics.KaraokeSpan karaoke = null;
        boolean hidden = false;
        float relative = 1f, absolute = 0f, scaleX = 1f;
        boolean bold = false, italic = false;
        if (text instanceof Spanned) {
            Spanned sp = (Spanned) text;
            Lyrics.KaraokeSpan[] ks = sp.getSpans(i, i + 1,
                    Lyrics.KaraokeSpan.class);
            if (ks.length > 0) karaoke = ks[0];
            for (ForegroundColorSpan f : sp.getSpans(i, i + 1,
                    ForegroundColorSpan.class))
                if (Color.alpha(f.getForegroundColor()) == 0) hidden = true;
            for (RelativeSizeSpan r : sp.getSpans(i, i + 1,
                    RelativeSizeSpan.class))
                relative *= r.getSizeChange();
            for (AbsoluteSizeSpan a : sp.getSpans(i, i + 1,
                    AbsoluteSizeSpan.class))
                absolute = a.getDip() ? a.getSize()
                        * getResources().getDisplayMetrics().density
                        : a.getSize();
            for (ScaleXSpan x : sp.getSpans(i, i + 1, ScaleXSpan.class))
                scaleX *= x.getScaleX();
            for (StyleSpan st : sp.getSpans(i, i + 1, StyleSpan.class)) {
                if ((st.getStyle() & Typeface.BOLD) != 0) bold = true;
                if ((st.getStyle() & Typeface.ITALIC) != 0) italic = true;
            }
        }
        if (hidden && karaoke == null) return; // unsung: not displayed
        if (karaoke != null) {
            bold = true; // KaraokeSpan fill is fake-bold
            if (Color.alpha(karaoke.baseColor) == 0
                    && karaoke.fraction <= 0f) return;
        }
        float size = TextFx.effectiveSizePx(getTextSize(), relative,
                absolute);
        Paint paint = mode == 0 ? shadowPaint : strokePaint;
        paint.set(getPaint());
        paint.setTextSize(size);
        paint.setTextScaleX(scaleX);
        paint.setFakeBoldText(bold);
        paint.setTextSkewX(italic ? -0.25f : 0f);
        if (mode == 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(
                    TextFx.alphaFor(shadowStrength), 0, 0, 0));
            paint.setShadowLayer(
                    TextFx.shadowRadiusPx(size, shadowStrength), 0f,
                    TextFx.shadowDyPx(size, shadowStrength),
                    Color.argb(TextFx.alphaFor(shadowStrength), 0, 0, 0));
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(
                    TextFx.outlineStrokePx(size, outlineStrength));
            paint.setColor(Color.argb(
                    TextFx.alphaFor(outlineStrength), 0, 0, 0));
            paint.clearShadowLayer();
        }
        // getPrimaryHorizontal already includes line alignment
        // (lineLeft); adding lineLeft again shifted runs right
        // into a blob at the end of centred lyric lines.
        float x = getCompoundPaddingLeft() - getScrollX()
                + layout.getPrimaryHorizontal(i);
        if (karaoke != null && Color.alpha(karaoke.baseColor) == 0
                && text instanceof Spanned) {
            Spanned sp = (Spanned) text;
            float sx = getCompoundPaddingLeft() - getScrollX()
                    + layout.getPrimaryHorizontal(
                            Math.max(0, sp.getSpanStart(karaoke)));
            float ex = getCompoundPaddingLeft() - getScrollX()
                    + layout.getPrimaryHorizontal(
                            Math.min(text.length(),
                                    sp.getSpanEnd(karaoke)));
            canvas.save();
            canvas.clipRect(sx, 0, sx + (ex - sx) * karaoke.fraction,
                    getHeight());
            canvas.drawText(text, i, j, x, y, paint);
            canvas.restore();
        } else {
            canvas.drawText(text, i, j, x, y, paint);
        }
    }

    /** Offset TextView itself adds for vertical gravity when the
     *  view is taller than the text (mirrors TextView.onDraw). */
    private int verticalOffsetPx(Layout layout) {
        int box = getHeight() - getCompoundPaddingTop()
                - getCompoundPaddingBottom();
        int mode = 0;
        int vg = getGravity() & android.view.Gravity.VERTICAL_GRAVITY_MASK;
        if (vg == android.view.Gravity.CENTER_VERTICAL) mode = 1;
        else if (vg == android.view.Gravity.BOTTOM) mode = 2;
        return TextFx.verticalOffset(box, layout.getHeight(), mode);
    }
    /** Next grapheme-cluster end: surrogate pairs, combining
     *  marks, variation selectors, skin tones and ZWJ sequences
     *  stay together. Drawing a lone surrogate half is what
     *  showed "??" for the banner emoji during Typewriter/Wave
     *  until the animation ended (owner v1.10.8). Pure. */
    static int nextClusterEnd(CharSequence t, int i) {
        int n = t.length();
        if (i >= n) return n;
        int j = i + Character.charCount(Character.codePointAt(t, i));
        while (j < n) {
            int cp = Character.codePointAt(t, j);
            int type = Character.getType(cp);
            if (cp == 0x200D) { // ZWJ joins the next code point
                j += Character.charCount(cp);
                if (j < n) j += Character.charCount(
                        Character.codePointAt(t, j));
                continue;
            }
            if (cp == 0xFE0F || (cp >= 0x1F3FB && cp <= 0x1F3FF)
                    || type == Character.NON_SPACING_MARK
                    || type == Character.ENCLOSING_MARK
                    || type == Character.COMBINING_SPACING_MARK) {
                j += Character.charCount(cp);
                continue;
            }
            break;
        }
        return j;
    }
    static int clusterCount(CharSequence t) {
        int c = 0;
        for (int i = 0; i < t.length(); i = nextClusterEnd(t, i)) c++;
        return c;
    }
    /** Warm the emoji glyphs in this view's paint (measure +
     *  hasGlyph) so a headline change never waits on the color
     *  emoji font. Cheap, idempotent. */
    void warmGlyphs(String... glyphs) {
        try {
            Paint p = getPaint();
            for (String g : glyphs) {
                p.measureText(g);
                p.hasGlyph(g);
            }
        } catch (Exception ignored) {}
    }
    /** Wave: letters rise one by one. Typewriter: letters appear
     *  one by one (show/hide fraction reveals that share).
     *  Per grapheme cluster, never per UTF-16 unit. */
    private void drawPerChar(Canvas canvas, Layout layout) {
        CharSequence text = layout.getText();
        if (text == null || text.length() == 0) { super.onDraw(canvas); return; }
        Paint paint = fxPaint;
        paint.set(getPaint());
        paint.setColor(getCurrentTextColor());
        paint.clearShadowLayer();
        paint.setShader(null);
        float x = getCompoundPaddingLeft() + layout.getLineLeft(0) - getScrollX();
        float baseY = getCompoundPaddingTop() + verticalOffsetPx(layout)
                + layout.getLineBaseline(0) - getScrollY();
        float dip = (float) Math.sin(animProgress * Math.PI);
        int clusters = clusterCount(text);
        int reveal = TrafficAnimation.TYPEWRITER.equals(animType)
                ? (int) Math.ceil(animProgress * clusters)
                : clusters;
        float cx = x;
        int idx = 0;
        for (int i = 0; i < text.length(); idx++) {
            int j = nextClusterEnd(text, i);
            float w = paint.measureText(text, i, j);
            if (idx < reveal) {
                float dy = 0f;
                if (TrafficAnimation.WAVE.equals(animType)) {
                    float phase = animProgress * 2f - idx * 0.18f;
                    dy = -(float) Math.max(0, Math.sin(phase * Math.PI))
                            * getTextSize() * 0.45f * (animShowHide ? 1f : dip + 0.15f);
                }
                canvas.drawText(text, i, j, cx, baseY + dy, paint);
            }
            cx += w + getLetterSpacing() * getTextSize();
            i = j;
        }
    }
    /** Glow: soft halo copy. Shimmer: light sweep across the text. */
    private void drawOverlayPass(Canvas canvas, Layout layout) {
        CharSequence text = layout.getText();
        if (text == null || text.length() == 0) return;
        float x = getCompoundPaddingLeft() + layout.getLineLeft(0) - getScrollX();
        float y = getCompoundPaddingTop() + verticalOffsetPx(layout)
                + layout.getLineBaseline(0) - getScrollY();
        float dip = animShowHide ? animProgress
                : (float) Math.sin(animProgress * Math.PI);
        Paint paint = fxPaint;
        paint.set(getPaint());
        paint.setShader(null);
        if (TrafficAnimation.GLOW.equals(animType)) {
            paint.setColor(getCurrentTextColor());
            paint.setAlpha(Math.round(160 * dip));
            paint.setShadowLayer(getTextSize() * (0.35f + 0.75f * dip), 0f, 0f,
                    getCurrentTextColor());
            canvas.drawText(text, 0, text.length(), x, y, paint);
        } else { // shimmer sweep: unit gradient + matrix, no alloc
            float w = Math.max(1f, layout.getLineWidth(0));
            float sweep = x - w * 0.4f + (w * 1.8f) * animProgress;
            if (shimmerShader == null)
                shimmerShader = new LinearGradient(0, 0, 1, 0,
                        new int[]{Color.TRANSPARENT, Color.WHITE,
                                Color.TRANSPARENT},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP);
            float half = w * 0.35f;
            shimmerMatrix.setScale(half * 2f, 1f);
            shimmerMatrix.postTranslate(sweep - half, 0);
            shimmerShader.setLocalMatrix(shimmerMatrix);
            paint.setShader(shimmerShader);
            paint.setAlpha(Math.round(220 * Math.max(dip, 0.25f)));
            paint.clearShadowLayer();
            canvas.drawText(text, 0, text.length(), x, y, paint);
            paint.setShader(null);
            paint.setAlpha(255);
        }
    }
}
