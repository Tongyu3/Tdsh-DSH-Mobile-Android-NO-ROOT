package com.dshmobile.probe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 初始化界面（顶部状态卡片/按钮/状态点/进度条/步骤条）的纯代码样式助手；颜色全部由主题值派生。 */
final class InitUi {
    private InitUi() { }

    /** 挂在 statusBar 的 tag 上：状态点、失败卡片、居中面板的进度条与步骤条引用。 */
    static final class Refs {
        View dot;
        View errCard;
        TextView errReason;
        TextView heroSub;
        View heroDot;
        TextView logTag;
        View progressTrack;
        View progressFill;
        View[] stepDots;
        TextView[] stepLabels;
        View[] stepLines;
        int tick;
        float lastProgress = 0.08f;
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static int hair(Context c) { return Math.max(1, dp(c, 0.5f)); }

    static int blend(int base, int over, float k) {
        final float a = 1f - k;
        return Color.rgb((int) (Color.red(base) * a + Color.red(over) * k),
                (int) (Color.green(base) * a + Color.green(over) * k),
                (int) (Color.blue(base) * a + Color.blue(over) * k));
    }

    static int ink(boolean light) { return light ? 0xFF111315 : 0xFFFFFFFF; }

    static int dim(boolean light) { return light ? 0xFF5A625F : 0xFF9AA3A8; }

    static int ok(boolean light) { return light ? 0xFF15803D : 0xFF4ADE80; }

    static int accent(boolean light) {
        return Ui.isLight() == light ? Ui.ACCENT : (light ? 0xFF2F6FEB : 0xFF4C8DFF);
    }

    static int warn(boolean light) {
        return Ui.isLight() == light ? Ui.WARN : (light ? 0xFFC2410C : 0xFFFF8A65);
    }

    static int cardFill(int bg, boolean light) {
        return blend(bg, ink(light), light ? 0.035f : 0.07f);
    }

    static GradientDrawable round(int fill, int stroke, float radius, int strokePx) {
        final GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        return g;
    }

    /** 圆角卡片容器：放状态点 + 状态文字 + 设置/重试按钮。bg = 开屏底色。 */
    static LinearLayout newCard(Context c, int bg, boolean light) {
        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(round(cardFill(bg, light),
                blend(bg, ink(light), light ? 0.13f : 0.16f), dp(c, 16), hair(c)));
        card.setPadding(dp(c, 14), dp(c, 4), dp(c, 6), dp(c, 4));
        card.setMinimumHeight(dp(c, 46));
        return card;
    }

    static LinearLayout.LayoutParams cardLp(Context c) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return lp;
    }

    static View newDot(Context c, boolean light) {
        final View d = new View(c);
        final GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(accent(light));
        d.setBackground(g);
        return d;
    }

    static LinearLayout.LayoutParams dotLp(Context c) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8));
        lp.rightMargin = dp(c, 10);
        return lp;
    }

    static LinearLayout.LayoutParams pillLp(Context c) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 6);
        return lp;
    }

    /** 状态文字样式；同时把状态点引用挂到 tag 上（status()/failed()/progress() 从这里取）。 */
    static void styleStatus(TextView t, View dot, boolean light) {
        final Context c = t.getContext();
        t.setTextColor(ink(light));
        t.setTextSize(12.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, dp(c, 8), dp(c, 8), dp(c, 8));
        final Refs r = new Refs();
        r.dot = dot;
        t.setTag(r);
    }

    /** 统一的圆角胶囊按钮；solid=true 为实心强调（手动重启/失败重试）。 */
    static void stylePill(TextView b, int cardFill, int tint, boolean solid, boolean light) {
        final Context c = b.getContext();
        b.setGravity(Gravity.CENTER);
        b.setTextSize(13f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setSingleLine(true);
        b.setMinHeight(dp(c, 36));
        b.setMinWidth(dp(c, 52));
        b.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        final int fill = solid ? tint : blend(cardFill, tint, 0.14f);
        final int line = solid ? tint : blend(cardFill, tint, 0.36f);
        b.setTextColor(solid ? 0xFFFFFFFF : tint);
        final int ripple = (blend(fill, ink(light), 0.25f) & 0x00FFFFFF) | 0x55000000;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),
                round(fill, line, dp(c, 18), hair(c)), round(0xFFFFFFFF, 0, dp(c, 18), 0)));
    }

    static void styleSettings(TextView b, int bg, boolean light) {
        stylePill(b, cardFill(bg, light), accent(light), false, light);
    }

    static void styleRetry(TextView b, int bg, boolean light) {
        stylePill(b, cardFill(bg, light), warn(light), false, light);
    }

    static void tint(View dot, int color) {
        final Drawable d = dot.getBackground();
        if (d instanceof GradientDrawable) ((GradientDrawable) d).setColor(color);
    }

    /** 同步更新初始化面板里的进度条与 3 步步骤条（0f..1f）。 */
    static void progress(TextView t, float p, boolean light) {
        if (t == null) return;
        final Object tag = t.getTag();
        if (!(tag instanceof Refs)) return;
        final Refs r = (Refs) tag;
        final float clamped = Math.max(0.06f, Math.min(1f, p));
        r.lastProgress = clamped;

        if (r.progressTrack != null && r.progressFill != null) {
            final int tw = r.progressTrack.getWidth();
            if (tw > 0) {
                ViewGroup.LayoutParams lp = r.progressFill.getLayoutParams();
                int targetW = Math.max(dp(t.getContext(), 12), Math.round(tw * clamped));
                if (lp.width != targetW) {
                    lp.width = targetW;
                    r.progressFill.setLayoutParams(lp);
                }
            } else {
                r.progressTrack.post(() -> progress(t, r.lastProgress, light));
            }
        }
        int activeIdx = clamped < 0.36f ? 0 : (clamped < 0.84f ? 1 : 2);
        updateStepper(r, activeIdx, light);
    }

    private static void updateStepper(Refs r, int activeIdx, boolean light) {
        if (r.stepDots == null || r.stepLabels == null) return;
        int acc = accent(light);
        int okc = ok(light);
        int sub = dim(light);
        int inkc = ink(light);
        int idleDot = blend(light ? 0xFFF5F6F8 : 0xFF1B1B20, inkc, 0.22f);
        for (int i = 0; i < r.stepDots.length; i++) {
            boolean done = i < activeIdx;
            boolean active = i == activeIdx;
            tint(r.stepDots[i], done ? okc : (active ? acc : idleDot));
            r.stepLabels[i].setTextColor(done ? okc : (active ? inkc : sub));
            r.stepLabels[i].setTypeface(Typeface.DEFAULT,
                    active ? Typeface.BOLD : Typeface.NORMAL);
            if (r.stepLines != null && i < r.stepLines.length) {
                r.stepLines[i].setBackgroundColor(done ? okc : idleDot);
            }
        }
    }

    /**
     * 初始化进行中的状态文字（每秒一次，由 elapsedTicker 调用）：同步驱动顶部栏、
     * 居中面板副标题、实时步骤标签与呼吸圆点。
     */
    static void status(TextView t, String head, String step, boolean light) {
        if (t == null) return;
        final SpannableStringBuilder sb = new SpannableStringBuilder(head == null ? "" : head);
        if (step != null && step.length() > 0) {
            final int s = sb.length();
            sb.append(" \u00B7 ").append(step);
            sb.setSpan(new ForegroundColorSpan(dim(light)), s, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        t.setText(sb);
        final Object tag = t.getTag();
        if (!(tag instanceof Refs)) return;
        final Refs r = (Refs) tag;
        if (r.errCard != null && r.errCard.getVisibility() != View.GONE) {
            r.errCard.setVisibility(View.GONE);
        }
        if (r.heroSub != null) {
            r.heroSub.setText(sb);
        }
        if (r.logTag != null && step != null && !step.isEmpty()) {
            r.logTag.setText(step.length() > 14 ? step.substring(0, 14) + "…" : step);
        }
        r.tick++;
        float alpha = (r.tick & 1) == 1 ? 0.35f : 1f;
        if (r.dot != null) {
            tint(r.dot, accent(light));
            r.dot.animate().cancel();
            r.dot.animate().alpha(alpha).setDuration(850).start();
        }
        if (r.heroDot != null) {
            tint(r.heroDot, accent(light));
            r.heroDot.animate().cancel();
            r.heroDot.animate().alpha(alpha).setDuration(850).start();
        }
    }

    /** 初始化失败：状态点变警示色并停止呼吸；showCard 时亮出日志区顶部的错误卡片。 */
    static void failed(TextView t, String reason, boolean showCard, boolean light) {
        final Object tag = t == null ? null : t.getTag();
        if (!(tag instanceof Refs)) return;
        final Refs r = (Refs) tag;
        int wc = warn(light);
        if (r.dot != null) {
            r.dot.animate().cancel();
            r.dot.setAlpha(1f);
            tint(r.dot, wc);
        }
        if (r.heroDot != null) {
            r.heroDot.animate().cancel();
            r.heroDot.setAlpha(1f);
            tint(r.heroDot, wc);
        }
        if (r.heroSub != null) {
            r.heroSub.setText("初始化暂停 · 请查看日志或点重试");
        }
        if (showCard && r.errCard != null) {
            if (r.errReason != null) r.errReason.setText(reason == null ? "" : reason);
            r.errCard.setVisibility(View.VISIBLE);
        }
    }
}
