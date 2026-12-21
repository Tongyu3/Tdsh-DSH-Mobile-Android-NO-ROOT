package com.dshmobile.probe;

import android.app.*;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.*;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static com.dshmobile.probe.Ui.dp;

/** Window styling stays separate from the activities' choices, validation and callbacks. */
final class Panels {
    private Panels() {}

    private static int theme() {
        return Ui.isLight() ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert;
    }

    static AlertDialog.Builder alert(Context c) {
        return new AlertDialog.Builder(c, theme()) {
            @Override public AlertDialog create() {
                AlertDialog dialog = super.create();
                dialog.setOnShowListener(ignored -> style(dialog));
                return dialog;
            }
        };
    }

    static ProgressDialog progress(Context c, CharSequence title, CharSequence message,
                                   boolean indeterminate, boolean cancelable) {
        ProgressDialog dialog = new ProgressDialog(c,theme());
        dialog.setTitle(title);
        dialog.setMessage(message);
        dialog.setIndeterminate(indeterminate);
        dialog.setCancelable(cancelable);
        dialog.show();
        style(dialog);
        return dialog;
    }

    private static void style(AlertDialog d) {
        Window w = d.getWindow();
        if (w == null) return;
        Context c = d.getContext();
        int inset = dp(c,16);
        w.setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(
                Ui.round(Ui.CARD,0,Ui.RADIUS,c),inset));
        w.setDimAmount(.48f);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        TextView message = d.findViewById(android.R.id.message);
        if (message != null) {
            message.setTextSize(14);
            message.setTextColor(Ui.TEXT);
            message.setLineSpacing(dp(c,3),1);
        }
        for (int id : new int[]{-1,-2,-3}) {
            Button b = d.getButton(id);
            if (b == null) continue;
            String text = b.getText().toString();
            boolean danger = text.contains("删除") || text.contains("清空")
                    || text.contains("覆盖") || text.contains("卸载") || text.equals("停止");
            b.setTextColor(danger ? Ui.WARN : id == -1 ? Ui.TEXT : Ui.SUB);
            b.setAllCaps(false);
            b.setMinHeight(dp(c,48));
            b.setBackground(Ui.round(id == -1 ? Ui.FIELD : Color.TRANSPARENT,0,24,c));
            Ui.press(b,24);
        }
    }

    /** Full window for accurate IME measurements, bounded sheet for tablets and landscape. */
    static Dialog settings(Activity a, LinearLayout body, String label, Runnable save, Runnable copy) {
        Dialog dialog = new Dialog(a,Ui.isLight() ? android.R.style.Theme_Material_Light_NoActionBar
                : android.R.style.Theme_Material_NoActionBar);
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(.44f);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        FrameLayout host = new FrameLayout(a);
        host.setOnClickListener(v -> dialog.cancel());
        LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setPadding(dp(a,16),dp(a,8),dp(a,16),dp(a,12));
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT,Gravity.BOTTOM);
        host.addView(sheet,bounds);
        View handle = new View(a);
        handle.setBackground(Ui.round(Ui.STROKE,0,2,a));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(a,36),dp(a,4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(handle,hl);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(a);
        title.setText("容器启动项");
        title.setTextSize(Ui.HEAD);
        title.setTextColor(Ui.TEXT);
        title.setPadding(dp(a,8),0,0,0);
        head.addView(title,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        ImageView close = new ImageView(a);
        close.setImageDrawable(new LineIcon(a,"close",Ui.TEXT,24));
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> dialog.dismiss());
        Ui.press(close,24);
        head.addView(close,dp(a,48),dp(a,48));
        sheet.addView(head);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(body);
        sheet.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout footer = Ui.buttonRow(a);
        footer.addView(Ui.inlineButton(a,"复制日志",false,v -> { dialog.dismiss(); copy.run(); }));
        TextView submit = Ui.inlineButton(a,label,true,v -> { dialog.dismiss(); save.run(); });
        ((LinearLayout.LayoutParams)submit.getLayoutParams()).weight = 1.5f;
        footer.addView(submit);
        sheet.addView(footer);
        Runnable resize = () -> {
            int width = host.getWidth()-host.getPaddingLeft()-host.getPaddingRight();
            int height = host.getHeight()-host.getPaddingTop()-host.getPaddingBottom();
            if (width <= 0 || height <= 0) return;
            boolean wide = width >= dp(a,600);
            boolean small = height < dp(a,420);
            bounds.width = Math.min(width,dp(a,560));
            bounds.height = Math.min(dp(a,880),small ? height : height-height/16);
            bounds.gravity = wide ? Gravity.CENTER : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            int r = dp(a,32), bottom = wide ? r : 0;
            GradientDrawable bg = Ui.round(Ui.BG,0,32,a);
            bg.setCornerRadii(new float[]{r,r,r,r,bottom,bottom,bottom,bottom});
            sheet.setBackground(bg);
            sheet.setLayoutParams(bounds);
            head.setVisibility(small ? View.GONE : View.VISIBLE);
            handle.setVisibility(small ? View.GONE : View.VISIBLE);
        };
        host.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol || b-t != ob-ot) resize.run();
        });
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            host.setOnApplyWindowInsetsListener((v,i) -> {
                android.graphics.Insets safe = i.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
                resize.run();
                return i;
            });
        }
        dialog.setContentView(host);
        w.setLayout(MATCH_PARENT,MATCH_PARENT);
        dialog.show();
        if (!HighFps.isPowerSave(a)) {
            sheet.setTranslationY(dp(a,20));
            sheet.setAlpha(0f);
            sheet.animate().translationY(0).alpha(1).setDuration(210).start();
        }
        return dialog;
    }
}
