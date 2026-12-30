package com.modern.overlayinfo.newui;

import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;

/** Applies one label's animation effect to ONLY that label's view
 *  (v1.5.2-beta, 18 types). Value/auto progress p runs 0..1 with a
 *  sin dip; show/hide fraction f runs 0(hidden)..1(shown). Other label
 *  windows are never touched. */
final class AnimFx {
    private AnimFx() {}

    static void reset(OutlineTextView tv) {
        if (tv == null) return;
        centrePivot(tv);
        tv.setRotation(0f); tv.setRotationX(0f); tv.setRotationY(0f);
        tv.setTranslationX(0f); tv.setTranslationY(0f);
        tv.setScaleX(1f); tv.setScaleY(1f); tv.setAlpha(1f);
        tv.clearAnimFx();
        if (Build.VERSION.SDK_INT >= 31) tv.setRenderEffect(null);
    }

    /** Clear a previous effect's transforms/fx so switching type
     *  mid-animation (random pool, latest-wins) never leaves residue. */
    /** Centre pivot always: Swing leaves pivotY=0 behind, which made a
     *  following Bounce scale from the top edge instead of the centre. */
    private static void centrePivot(OutlineTextView tv) {
        int w = tv.getWidth() > 0 ? tv.getWidth() : tv.getMeasuredWidth();
        int h = tv.getHeight() > 0 ? tv.getHeight() : tv.getMeasuredHeight();
        if (w > 0) tv.setPivotX(w / 2f);
        if (h > 0) tv.setPivotY(h / 2f);
    }
    /** The one and only Bounce visual (v1.4.8 first version), used by
     *  show/hide, value, auto, random and preview alike. f is the
     *  BounceInterpolator output on show/value/auto/preview, or the
     *  accelerate-reverse fraction on hide. */
    static void applyBounce(OutlineTextView tv, float f) {
        clearTransient(tv);
        centrePivot(tv);
        float s = TrafficAnimation.bounceScale(f);
        tv.setScaleX(s); tv.setScaleY(s);
        tv.setAlpha(TrafficAnimation.bounceAlpha(f));
        tv.setTranslationX(0f); tv.setTranslationY(0f);
    }
    private static void clearTransient(OutlineTextView tv) {
        centrePivot(tv);
        tv.setRotation(0f); tv.setRotationX(0f); tv.setRotationY(0f);
        tv.setTranslationX(0f); tv.setTranslationY(0f);
        tv.setScaleX(1f); tv.setScaleY(1f); tv.setAlpha(1f);
        tv.clearAnimFx();
        if (Build.VERSION.SDK_INT >= 31) tv.setRenderEffect(null);
    }

    /** Value-change / auto / preview animation, p 0..1. */
    static void applyValue(OutlineTextView tv, String type, float p,
                           int slotW, float density) {
        String t = TrafficAnimation.normalize(type);
        clearTransient(tv);
        float dip = (float) Math.sin(p * Math.PI); // 0 -> 1 -> 0
        switch (t) {
            case TrafficAnimation.BARREL: tv.setRotationX(-360f * p); break;
            case TrafficAnimation.FLIP: tv.setRotationY(-360f * p); break;
            case TrafficAnimation.SPIN: tv.setRotation(360f * p); break;
            case TrafficAnimation.FADE: tv.setAlpha(1f - 0.75f * dip); break;
            case TrafficAnimation.SLIDE:
                tv.setTranslationX(-dip * Math.max(16 * density, slotW * 0.4f));
                break;
            case TrafficAnimation.SCALE: {
                float s = 1f - 0.35f * dip;
                tv.setScaleX(s); tv.setScaleY(s); break;
            }
            case TrafficAnimation.BOUNCE:
                // Exact first Bounce: caller drives p with
                // BounceInterpolator; scale AND alpha, centre pivot.
                applyBounce(tv, p);
                break;
            case TrafficAnimation.PULSE: {
                float s = 1f + 0.28f * dip;
                tv.setScaleX(s); tv.setScaleY(s); break;
            }
            case TrafficAnimation.POP: {
                float s = 1f + 0.45f * (float) Math.sin(p * Math.PI * 0.85f)
                        - 0.12f * dip;
                tv.setScaleX(s); tv.setScaleY(s); break;
            }
            case TrafficAnimation.WIGGLE:
                tv.setTranslationX((float) Math.sin(p * Math.PI * 4)
                        * 3.5f * density * dip);
                tv.setRotation((float) Math.sin(p * Math.PI * 4) * 4f * dip);
                break;
            case TrafficAnimation.SWING:
                tv.setPivotX(tv.getWidth() / 2f); tv.setPivotY(0f);
                tv.setRotation((float) Math.sin(p * Math.PI * 2) * 14f * dip);
                break;
            case TrafficAnimation.ELASTIC: {
                float e = (float) (Math.sin(p * Math.PI * 3)
                        * Math.pow(1 - p, 1.5));
                tv.setScaleX(1f + 0.35f * e);
                tv.setScaleY(1f - 0.22f * e);
                break;
            }
            case TrafficAnimation.ROLL_SIDE:
                tv.setTranslationX(-dip * Math.max(14 * density, slotW * 0.35f));
                tv.setRotation(-dip * 160f);
                break;
            case TrafficAnimation.WAVE:
            case TrafficAnimation.TYPEWRITER:
            case TrafficAnimation.GLOW:
            case TrafficAnimation.SHIMMER:
                tv.setAnimFx(t, p, false);
                break;
            case TrafficAnimation.BLUR_IN:
                tv.setAlpha(1f - 0.45f * dip);
                blur(tv, 14f * dip * density);
                break;
            default: break;
        }
    }

    /** Show/hide animation, f 0(hidden)..1(shown). Slot width is handled
     *  by the coordinator; this is the visual transform only. */
    static void applyShowHide(OutlineTextView tv, String type, float f,
                              int slotW, float density) {
        String t = TrafficAnimation.normalize(type);
        if (TrafficAnimation.BOUNCE.equals(t)) { applyBounce(tv, f); return; }
        clearTransient(tv);
        float inv = 1f - f;
        tv.setAlpha(TrafficAnimation.alphaFor(t, f));
        switch (t) {
            case TrafficAnimation.BARREL:
                tv.setRotationX(TrafficAnimation.rotationXFor(t, f)); break;
            case TrafficAnimation.FLIP:
                tv.setRotationY(TrafficAnimation.rotationYFor(t, f)); break;
            case TrafficAnimation.SPIN: tv.setRotation(-360f * inv); break;
            case TrafficAnimation.SLIDE:
                tv.setTranslationX(-inv * Math.max(24 * density, slotW * 0.6f));
                break;
            case TrafficAnimation.SCALE:
            case TrafficAnimation.POP: {
                float s = TrafficAnimation.scaleFor(t, f);
                tv.setScaleX(s); tv.setScaleY(s);
                break;
            }
            case TrafficAnimation.PULSE: {
                float s = 0.55f + 0.45f * f
                        + 0.18f * (float) Math.sin(f * Math.PI);
                tv.setScaleX(s); tv.setScaleY(s); break;
            }
            case TrafficAnimation.WIGGLE:
                tv.setTranslationX((float) Math.sin(f * Math.PI * 4)
                        * 3.5f * density * inv);
                break;
            case TrafficAnimation.SWING:
                tv.setPivotX(tv.getWidth() / 2f); tv.setPivotY(0f);
                tv.setRotation((float) Math.sin(f * Math.PI * 2) * 14f * inv);
                break;
            case TrafficAnimation.ELASTIC: {
                float e = (float) (Math.sin(f * Math.PI * 3) * inv);
                tv.setScaleX(Math.max(0.1f, f + 0.35f * e));
                tv.setScaleY(1f - 0.22f * e);
                break;
            }
            case TrafficAnimation.ROLL_SIDE:
                tv.setTranslationX(-inv * Math.max(18 * density, slotW * 0.5f));
                tv.setRotation(-inv * 200f);
                break;
            case TrafficAnimation.WAVE:
            case TrafficAnimation.TYPEWRITER:
            case TrafficAnimation.GLOW:
            case TrafficAnimation.SHIMMER:
                tv.setAnimFx(t, f, true);
                break;
            case TrafficAnimation.BLUR_IN:
                blur(tv, 16f * inv * density);
                break;
            default: break; // fade handled by alpha above
        }
    }


    /** Broadcast Feed transition (v1.10.1): entrance of the new
     *  centre item inside its fixed slot, p 0..1. Window geometry
     *  never changes; only this text view transforms. */
    static void applyBroadcast(OutlineTextView tv, String type,
                               float progress, float density) {
        float p = TrafficAnimation.clampFraction(progress);
        float inv = 1f - p;
        clearTransient(tv);
        if (type == null) return;
        switch (type) {
            case "Fade": tv.setAlpha(p); break;
            case "Slide up":
                tv.setTranslationY(inv * 18f * density);
                tv.setAlpha(p); break;
            case "Slide down":
                tv.setTranslationY(-inv * 18f * density);
                tv.setAlpha(p); break;
            case "Slide left":
                tv.setTranslationX(inv * 44f * density);
                tv.setAlpha(p); break;
            case "Slide right":
                tv.setTranslationX(-inv * 44f * density);
                tv.setAlpha(p); break;
            case "Rise": { // rises + settles from slightly small
                tv.setTranslationY(inv * 22f * density);
                float sc = 0.85f + 0.15f * p;
                tv.setScaleX(sc); tv.setScaleY(sc);
                tv.setAlpha(p); break;
            }
            case "Drop": { // drops in from above, soft land
                tv.setTranslationY(-inv * inv * 24f * density);
                tv.setAlpha(Math.min(1f, p * 1.6f)); break;
            }
            case "Flip":
                tv.setRotationX(88f * inv);
                tv.setAlpha(0.35f + 0.65f * p); break;
            case "Zoom": {
                float sc = 0.55f + 0.45f * p;
                tv.setScaleX(sc); tv.setScaleY(sc);
                tv.setAlpha(p); break;
            }
            case "Pop": {
                float sc = TrafficAnimation.scaleFor(
                        TrafficAnimation.POP, p);
                tv.setScaleX(sc); tv.setScaleY(sc);
                tv.setAlpha(0.35f + 0.65f * p); break;
            }
            case "Pulse": {
                float sc = 0.85f + 0.15f * p
                        + 0.12f * (float) Math.sin(p * Math.PI);
                tv.setScaleX(sc); tv.setScaleY(sc);
                tv.setAlpha(0.4f + 0.6f * p); break;
            }
            case "Elastic": {
                float e = (float) (Math.sin(p * Math.PI * 3)
                        * Math.pow(inv, 1.5));
                tv.setScaleX(Math.max(0.1f, p + 0.3f * e));
                tv.setScaleY(1f - 0.18f * e);
                tv.setAlpha(0.4f + 0.6f * p); break;
            }
            case "Swing":
                tv.setPivotX(tv.getWidth() / 2f); tv.setPivotY(0f);
                tv.setRotation((float) Math.sin(p * Math.PI * 2)
                        * 16f * inv);
                tv.setAlpha(0.4f + 0.6f * p); break;
            case "Roll":
                tv.setTranslationX(-inv * 38f * density);
                tv.setRotation(-inv * 180f);
                tv.setAlpha(0.35f + 0.65f * p); break;
            case "Stretch":
                tv.setScaleX(0.4f + 0.6f * p);
                tv.setAlpha(p); break;
            case "Blur":
                tv.setAlpha(p);
                blur(tv, 14f * inv * density); break;
            case "Typewriter":
                tv.setAnimFx(TrafficAnimation.TYPEWRITER, p, true);
                break;
            case "Wave":
                tv.setAnimFx(TrafficAnimation.WAVE, p, true);
                break;
            case "Glow":
                tv.setAnimFx(TrafficAnimation.GLOW, p, true);
                break;
            case "Shimmer":
                tv.setAnimFx(TrafficAnimation.SHIMMER, p, true);
                break;
            default: break; // None: settled immediately
        }
    }

    /** Smooth interpolator per Broadcast effect (v1.10.3):
     *  decelerate entrances, gentle overshoot for pop-like,
     *  linear for character-drawn effects. */
    static android.view.animation.Interpolator broadcastInterpolator(
            String type) {
        if (type == null)
            return new android.view.animation.DecelerateInterpolator(1.6f);
        switch (type) {
            case "Pop": case "Pulse": case "Elastic":
                return new android.view.animation.OvershootInterpolator(1.1f);
            case "Typewriter": case "Wave": case "Glow":
            case "Shimmer":
                return new android.view.animation.LinearInterpolator();
            case "Drop":
                return new android.view.animation
                        .AccelerateDecelerateInterpolator();
            default:
                return new android.view.animation
                        .DecelerateInterpolator(1.6f);
        }
    }

    /** Lyric display animation transform (v1.7.8). Runs INSIDE the
     *  fixed lyric slot: window geometry never changes, only the
     *  text view transform/fx. Syllable effects progress within the
     *  current part; text effects are entrances (progress 0..1 from
     *  line start, settled at 1). Span-level effects (karaoke,
     *  highlight, underline, fade, typewriter, wave baseline) are
     *  drawn by Lyrics.richFor; this pass adds motion/fx. */
    static void applyLyric(OutlineTextView tv, String type,
                           float progress, boolean syllable,
                           float density) {
        String t = LyricAnimations.normalize(type, syllable);
        float p = TrafficAnimation.clampFraction(progress);
        clearTransient(tv);
        float dip = (float) Math.sin(p * Math.PI);
        float inv = 1f - p;
        switch (t) {
            case LyricAnimations.POP: {
                float s = syllable ? 1f + 0.18f * dip
                        : 0.55f + 0.6f * p - 0.15f * p * p;
                tv.setScaleX(s); tv.setScaleY(s);
                if (!syllable) tv.setAlpha(0.35f + 0.65f * p);
                break;
            }
            case LyricAnimations.BOUNCE: {
                float f = syllable ? TrafficAnimation.bounceCurve(p) : p;
                // Entrance bounce uses the same first-Bounce mapping;
                // syllable bounce settles per part.
                float s = TrafficAnimation.bounceScale(
                        syllable ? 0.35f + 0.65f * f : f);
                tv.setScaleX(s); tv.setScaleY(s);
                tv.setAlpha(TrafficAnimation.bounceAlpha(
                        syllable ? 0.5f + 0.5f * f : f));
                break;
            }
            case LyricAnimations.PULSE: {
                float s = 1f + 0.22f * dip;
                tv.setScaleX(s); tv.setScaleY(s);
                break;
            }
            case LyricAnimations.ELASTIC: {
                float e = (float) (Math.sin(p * Math.PI * 3)
                        * Math.pow(inv, 1.5));
                tv.setScaleX(1f + 0.3f * e);
                tv.setScaleY(1f - 0.2f * e);
                if (!syllable) tv.setAlpha(0.4f + 0.6f * p);
                break;
            }
            case LyricAnimations.SWING:
                tv.setPivotX(tv.getWidth() / 2f); tv.setPivotY(0f);
                tv.setRotation((float) Math.sin(p * Math.PI * 2)
                        * 10f * (syllable ? dip : inv));
                break;
            case LyricAnimations.ROLL:
                tv.setTranslationX(-(syllable ? dip : inv)
                        * 14f * density);
                tv.setRotation(-(syllable ? dip : inv) * 120f);
                if (!syllable) tv.setAlpha(0.35f + 0.65f * p);
                break;
            case LyricAnimations.SLIDE_UP:
                tv.setTranslationY(inv * 18f * density);
                tv.setAlpha(p); break;
            case LyricAnimations.SLIDE_DOWN:
                tv.setTranslationY(-inv * 18f * density);
                tv.setAlpha(p); break;
            case LyricAnimations.SLIDE_LEFT:
                tv.setTranslationX(inv * 28f * density);
                tv.setAlpha(p); break;
            case LyricAnimations.SLIDE_RIGHT:
                tv.setTranslationX(-inv * 28f * density);
                tv.setAlpha(p); break;
            case LyricAnimations.FLIP:
                tv.setRotationY(-360f * inv);
                tv.setAlpha(0.35f + 0.65f * p);
                break;
            case LyricAnimations.ZOOM: {
                float s = 0.3f + 0.7f * p;
                tv.setScaleX(s); tv.setScaleY(s);
                tv.setAlpha(p);
                break;
            }
            case LyricAnimations.GLOW:
                tv.setAnimFx(TrafficAnimation.GLOW,
                        syllable ? dip : p, !syllable);
                break;
            case LyricAnimations.SHIMMER:
                tv.setAnimFx(TrafficAnimation.SHIMMER, p, !syllable);
                break;
            case LyricAnimations.BLUR_IN:
                if (!syllable) {
                    tv.setAlpha(p);
                    blur(tv, 16f * inv * density);
                } else {
                    // Current part sharpens as it is sung; whole-line
                    // blur would hide sung text, so keep it subtle.
                    blur(tv, 6f * inv * density);
                }
                break;
            default:
                break; // span-drawn effects: no view transform
        }
    }

    /** Real blur on API 31+; older APIs fall back to the alpha dip. */
    private static void blur(OutlineTextView tv, float radiusPx) {
        if (Build.VERSION.SDK_INT < 31) return;
        if (radiusPx < 0.5f) { tv.setRenderEffect(null); return; }
        tv.setRenderEffect(RenderEffect.createBlurEffect(
                radiusPx, radiusPx, Shader.TileMode.CLAMP));
    }
}
