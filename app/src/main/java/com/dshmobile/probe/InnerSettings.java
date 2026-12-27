package com.dshmobile.probe;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;
import static com.dshmobile.probe.Ui.dp;

/** Native settings only. The WebView directory belongs to dsh-mobile-ui. */
final class InnerSettings {
    private InnerSettings() {}
    static final String CLASSIC = "launch_classic_r5";
    static boolean modern(Context c) {
        return !c.getSharedPreferences(DshService.PREFS,Context.MODE_PRIVATE).getBoolean(CLASSIC,false);
    }
    static int blue() { return Ui.isLight()?0xff315ecb:0xffb5d4ff; }
    static int mint() { return Ui.isLight()?0xff007b68:0xff65e2c4; }
    static int bg() { return Ui.isLight()?0xfff6f7fa:0xff0b1019; }
    static int card() { return Ui.isLight()?0xffffffff:0xff151d2b; }
    static int edge() { return Ui.isLight()?0xffe4e9f0:0xff293447; }

    static LinearLayout column(Context c) {
        LinearLayout v=new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    static TextView label(Context c,String s,int size,int color) {
        TextView t=new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setIncludeFontPadding(false);
        return t;
    }
    static LinearLayout page(Activity a,String title) {
        LinearLayout frame=Ui.fixedPage(a,null,null,null);
        frame.setBackgroundColor(bg());
        LinearLayout bar=new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,0,dp(a,8));
        ImageView back=new ImageView(a);
        back.setImageDrawable(new LineIcon(a,"back",Ui.TEXT,22));
        back.setPadding(dp(a,12),dp(a,12),dp(a,12),dp(a,12));
        back.setContentDescription("返回");
        back.setOnClickListener(v->a.finish());
        Ui.press(back,24);
        bar.addView(back,dp(a,48),dp(a,48));
        TextView head=label(a,title,21,Ui.TEXT);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(head,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        frame.addView(bar);
        ScrollView scroll=new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setId(android.R.id.list);
        frame.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout root=column(a);
        root.setPadding(0,0,0,dp(a,20));
        scroll.addView(root);
        return root;
    }
    static LinearLayout group(LinearLayout parent,String title) {
        Context c=parent.getContext();
        if(title!=null) {
            TextView section=label(c,title,13,Ui.SUB);
            section.setPadding(dp(c,5),dp(c,parent.getChildCount()==0?5:18),0,dp(c,8));
            parent.addView(section);
        }
        LinearLayout box=column(c);
        box.setBackground(Ui.round(card(),edge(),18,c));
        box.setPadding(1,1,1,1);
        parent.addView(box,MATCH_PARENT,WRAP_CONTENT);
        return box;
    }
    static void explain(Context c,String title,String message) {
        Panels.alert(c).setTitle(title).setMessage(message).setPositiveButton("知道了",null).show();
    }
    static void row(LinearLayout box,String icon,int color,String title,String sub,View.OnClickListener click) {
        row(box,icon,color,title,sub,null,click);
    }
    static void row(LinearLayout box,String icon,int color,String title,String sub,View control,View.OnClickListener click) {
        Context c=box.getContext();
        if(box.getChildCount()>0) {
            View line=new View(c);
            line.setBackgroundColor(edge());
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(MATCH_PARENT,1);
            lp.leftMargin=dp(c,57); lp.rightMargin=dp(c,14);
            box.addView(line,lp);
        }
        LinearLayout r=new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c,14),dp(c,6),dp(c,12),dp(c,6));
        r.setMinimumHeight(dp(c,56));
        ImageView glyph=new ImageView(c);
        glyph.setImageDrawable(new LineIcon(c,icon,color,19));
        glyph.setPadding(dp(c,6),dp(c,6),dp(c,6),dp(c,6));
        glyph.setBackground(Ui.round(Ui.tint(color,Ui.isLight()?23:32),0,10,c));
        r.addView(glyph,dp(c,32),dp(c,32));
        LinearLayout copy=column(c);
        copy.setPadding(dp(c,11),dp(c,5),dp(c,6),dp(c,5));
        TextView t=label(c,title,15,Ui.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        copy.addView(t);
        if(sub!=null&&!sub.isEmpty()) {
            TextView hint=label(c,sub,12,Ui.SUB);
            hint.setPadding(0,dp(c,4),0,0);
            copy.addView(hint);
        }
        r.addView(copy,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        if(control!=null) {
            control.setContentDescription(title);
            r.addView(control,WRAP_CONTENT,WRAP_CONTENT);
            r.setContentDescription(title+(sub==null?"":"，"+sub)+"，查看说明");
        } else {
            ImageView next=new ImageView(c);
            next.setImageDrawable(new LineIcon(c,"next",Ui.SUB,16));
            next.setPadding(dp(c,2),dp(c,2),dp(c,2),dp(c,2));
            r.addView(next,dp(c,18),dp(c,18));
        }
        r.setOnClickListener(click);
        Ui.press(r,16);
        box.addView(r,MATCH_PARENT,WRAP_CONTENT);
    }
    static Switch toggle(LinearLayout box,String icon,String title,String sub,String details,boolean checked) {
        Context c=box.getContext();
        Switch sw=new Switch(c);
        Ui.styleSwitch(sw);
        sw.setSwitchMinWidth(dp(c,48));
        sw.setChecked(checked);
        row(box,icon,blue(),title,sub,sw,v->explain(c,title,details));
        return sw;
    }
    static void hero(LinearLayout root,String state,String title,String detail,boolean warn,View.OnClickListener click) {
        Context c=root.getContext();
        LinearLayout hero=new LinearLayout(c);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable space=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff1c3b66,0xff11243e,0xff28436b});
        space.setCornerRadius(dp(c,20));
        hero.setBackground(space);
        LinearLayout text=column(c);
        text.setPadding(dp(c,18),dp(c,16),0,dp(c,16));
        text.addView(label(c,state,12,warn?0xffffcd93:0xff8af1d8));
        TextView heading=label(c,title,20,0xffffffff);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setPadding(0,dp(c,6),0,dp(c,5));
        text.addView(heading);
        text.addView(label(c,detail+"  ›",12,0xffc5dcff));
        hero.addView(text,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        if(c.getResources().getConfiguration().fontScale<1.45f)
            hero.addView(new Panels.Orbit(c),dp(c,105),dp(c,94));
        hero.setOnClickListener(click);
        Ui.press(hero,20);
        root.addView(hero,MATCH_PARENT,WRAP_CONTENT);
    }
}
