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

    /** Only the Android launch sheet uses this view. DSH navigation stays in Mobile UI. */
    static final class Orbit extends View {
        private final android.graphics.Paint brush = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF ring = new android.graphics.RectF();
        private android.graphics.Shader globe;
        Orbit(Context context) { super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w == 0 || h == 0) return;
            float r = Math.min(w*.24f,h*.36f);
            globe = new android.graphics.RadialGradient(w*.56f,h*.46f-r,r*2,
                    new int[]{0xffe3f7ff,0xff74b4fc,0xff3569af,0xff10213e},
                    new float[]{0,.22f,.55f,1},android.graphics.Shader.TileMode.CLAMP);
            ring.set(w*.55f-r*2,h*.46f-r*.5f,w*.55f+r*2,h*.46f+r*.5f);
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            if (globe == null) return;
            float x=ring.centerX(),y=ring.centerY(),r=ring.width()/4;
            brush.setStyle(android.graphics.Paint.Style.FILL);
            brush.setColor(0x997eafe8);
            for (int i=1;i<20;i++) canvas.drawCircle((i*73%101)*getWidth()/101f,
                    (i*29%103)*getHeight()/103f,Math.max(1,r*.018f),brush);
            canvas.save();
            canvas.rotate(-24,x,y);
            brush.setStrokeWidth(Math.max(1,r*.023f));
            brush.setStyle(android.graphics.Paint.Style.STROKE);
            brush.setColor(0x7083b4ed);
            canvas.drawOval(ring,brush);
            canvas.restore();
            brush.setStyle(android.graphics.Paint.Style.FILL);
            brush.setShader(globe);
            canvas.drawCircle(x,y,r,brush);
            brush.setShader(null);
            canvas.save();
            canvas.rotate(-24,x,y);
            brush.setColor(0xffc3e3ff);
            brush.setStyle(android.graphics.Paint.Style.STROKE);
            canvas.drawArc(ring,0,180,false,brush);
            brush.setStyle(android.graphics.Paint.Style.FILL);
            canvas.drawCircle(x-r*1.52f,y+r*.325f,r*.07f,brush);
            canvas.restore();
        }
    }

    private static TextView caption(Context c,String text,int color,float size) {
        TextView v=new TextView(c);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(size);
        return v;
    }

    /** Both the splash entry and WebView open the same sheet and back stack. */
    static final class LaunchHeader {
        final ImageView back;
        final TextView title;
        LaunchHeader(Activity a) {
            back=new ImageView(a);
            back.setImageDrawable(new LineIcon(a,"back",Ui.TEXT,22));
            back.setPadding(dp(a,12),dp(a,12),dp(a,12),dp(a,12));
            back.setContentDescription("返回容器启动项");
            Ui.press(back,24);
            title=caption(a,"容器启动项",Ui.TEXT,22);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        void show(String section) {
            back.setVisibility(section==null?View.GONE:View.VISIBLE);
            title.setText(section==null?"容器启动项":section);
            title.setTextSize(section==null?22:20);
            title.setPadding(section==null?dp(title.getContext(),8):0,0,0,0);
        }
    }

    /** Reuse the existing controls, validators and editor instance in both layouts. */
    static LaunchHeader launchDirectory(Activity a, LinearLayout body, boolean ready, Runnable refreshAppearance,
                                Runnable mode, Runnable terminal, Runnable restart, View... pages) {
        android.content.SharedPreferences prefs=a.getSharedPreferences(DshService.PREFS,Context.MODE_PRIVATE);
        String key=InnerSettings.CLASSIC;
        int gap=dp(a,12);
        LinearLayout home=new LinearLayout(a);
        home.setOrientation(LinearLayout.VERTICAL);
        LinearLayout hero=new LinearLayout(a);
        hero.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable space=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff1a355c,0xff122542,0xff253e61});
        space.setCornerRadius(dp(a,20));
        space.setStroke(dp(a,1),0xff365280);
        hero.setBackground(space);
        hero.setPadding(dp(a,16),dp(a,4),dp(a,16),dp(a,16));
        FrameLayout scene=new FrameLayout(a);
        scene.addView(new Orbit(a),new FrameLayout.LayoutParams(dp(a,150),dp(a,106),Gravity.END));
        LinearLayout stats=new LinearLayout(a);
        stats.setOrientation(LinearLayout.VERTICAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.setPadding(0,dp(a,10),dp(a,96),dp(a,8));
        stats.setMinimumHeight(dp(a,104));
        stats.addView(caption(a,ready?"●  DSH 运行中":"○  DSH 待启动",ready?0xff81f7d6:0xffc7d9f8,13));
        RuntimeMode active=RuntimeRegistry.activeMode();
        String current=ready && active!=null ? active.displayName : RuntimeRegistry.selectedMode(a).displayName;
        TextView badge=caption(a,current,Color.WHITE,21);
        badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        badge.setPadding(0,dp(a,5),0,dp(a,4));
        stats.addView(badge);
        String version=KernelUpgrade.installedVersion(a);
        stats.addView(caption(a,version==null?"内核待安装":"DSH "+version+" · ARM64",0xffc1d8ff,12));
        scene.addView(stats,new FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
        hero.addView(scene);
        LinearLayout actions=new LinearLayout(a);
        String[] names={"切换模式",ready?"重启 DSH":"终端与修复"};
        for(int i=0;i<2;i++) {
            Runnable fn=i==0?mode:ready?restart:terminal;
            TextView action=caption(a,names[i],i==0?0xff12243e:Color.WHITE,14);
            action.setGravity(Gravity.CENTER);
            action.setMinimumHeight(dp(a,46));
            action.setBackground(Ui.round(i==0?0xffb9d6ff:0xff2c4161,i==0?0:0xff486082,13,a));
            action.setOnClickListener(v->fn.run());
            Ui.press(action,13);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);
            if(i>0)lp.leftMargin=dp(a,10);
            actions.addView(action,lp);
        }
        hero.addView(actions);
        home.addView(hero);
        LaunchHeader header=new LaunchHeader(a);
        int[] position={0};
        TextView classic=caption(a,"切换到经典版",Ui.SUB,13);
        classic.setGravity(Gravity.CENTER);
        classic.setMinimumHeight(dp(a,48));
        Runnable top=()->body.post(()->{
            if(body.getParent() instanceof ScrollView)((ScrollView)body.getParent()).scrollTo(0,0);
        });
        Runnable index=()->{
            boolean old=prefs.getBoolean(key,false);
            refreshAppearance.run();
            for(View page:pages) {
                page.setVisibility(old?View.VISIBLE:View.GONE);
                // Ui.card owns the other section headings. The toolbar labels the inner pages.
                if(page instanceof LinearLayout && page!=pages[3]) {
                    LinearLayout group=(LinearLayout)page;
                    View heading=group.getChildAt(0);
                    if(heading instanceof TextView)heading.setVisibility(old?View.VISIBLE:View.GONE);
                    group.setBackground(old ? Ui.round(Ui.CARD,0,Ui.RADIUS,a)
                            : Ui.round(InnerSettings.card(),InnerSettings.edge(),18,a));
                }
            }
            home.setVisibility(old?View.GONE:View.VISIBLE);
            header.show(null);
            classic.setVisibility(View.VISIBLE);
            classic.setText(old?"切换到新版布局":"切换到经典版");
        };
        header.back.setOnClickListener(v->{
            index.run();
            body.post(()->{
                if(body.getParent() instanceof ScrollView)((ScrollView)body.getParent()).scrollTo(0,position[0]);
            });
        });
        classic.setOnClickListener(v->{
            prefs.edit().putBoolean(key,!prefs.getBoolean(key,false)).apply();
            index.run();top.run();
        });
        String[][] rows={{"🛡","启动偏好","运行模式、服务启停与安全启动"},
                {"terminal","终端与修复","日志、命令行与环境诊断"},
                {"📂","历史与备份","备份与恢复"},{"🌐","网络与扩展","模型、DNS 与启动配置"},
                {"◐","外观与交互","主题与显示"},{"📈","资源与维护","内存与存储"}};
        LinearLayout group=null;
        for(int i=0;i<rows.length;i++) {
            if(i==0 || i==2) {
                TextView heading=caption(a,i==0?"启动与诊断":"容器管理",Ui.SUB,13);
                heading.setPadding(dp(a,4),dp(a,19),0,dp(a,8));
                home.addView(heading);
                group=new LinearLayout(a);
                group.setOrientation(LinearLayout.VERTICAL);
                group.setBackground(Ui.round(Ui.isLight()?0xffffffff:0xff151d2b,Ui.isLight()?0xffe4e9f0:0xff242e3e,20,a));
                home.addView(group);
            } else {
                View divider=new View(a);
                divider.setBackgroundColor(Ui.isLight()?0xffe4e9f0:0xff242e3e);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(MATCH_PARENT,1);
                lp.leftMargin=dp(a,56);lp.rightMargin=gap;
                group.addView(divider,lp);
            }
            int pos=i;
            LinearLayout row=Ui.item(a,rows[i][0],Ui.ACCENT,rows[i][1],rows[i][2],Ui.chevron(a),v->{
                if(pos==1) {terminal.run();return;}
                if(body.getParent() instanceof ScrollView) position[0]=((ScrollView)body.getParent()).getScrollY();
                home.setVisibility(View.GONE);
                classic.setVisibility(View.GONE);
                header.show(rows[pos][1]);
                pages[pos==0?0:pos-1].setVisibility(View.VISIBLE);
                top.run();
            });
            group.addView(row);
        }
        body.addView(classic,0);
        body.addView(home,0);
        index.run();
        return header;
    }

    /** Full window for accurate IME measurements, bounded sheet for tablets and landscape. */
    static Dialog settings(Activity a, LinearLayout body, LaunchHeader header, String label, Runnable save, Runnable copy) {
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
        head.addView(header.back,dp(a,48),dp(a,48));
        head.addView(header.title,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        head.setPadding(0,0,0,dp(a,6));
        ImageView close = new ImageView(a);
        close.setImageDrawable(new LineIcon(a,"close",Ui.TEXT,24));
        close.setPadding(dp(a,12),dp(a,12),dp(a,12),dp(a,12));
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> dialog.dismiss());
        Ui.press(close,24);
        head.addView(close,dp(a,48),dp(a,48));
        sheet.addView(head);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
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
            GradientDrawable bg = Ui.round(Ui.isLight()?0xfff6f7fa:0xff0b1019,0,32,a);
            bg.setCornerRadii(new float[]{r,r,r,r,bottom,bottom,bottom,bottom});
            sheet.setBackground(bg);
            sheet.setLayoutParams(bounds);
            head.setVisibility(View.VISIBLE);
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
        dialog.setOnKeyListener((d,key,event)->{
            if(key!=KeyEvent.KEYCODE_BACK || header.back.getVisibility()!=View.VISIBLE) return false;
            if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) header.back.performClick();
            return true;
        });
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
