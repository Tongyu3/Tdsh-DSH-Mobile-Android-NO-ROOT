package com.dshmobile.probe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;

/** Morph only the visible outline. WindowManager gets one layout change per gesture. */
final class IslandMotion {
    private ValueAnimator morph;
    private boolean closing;
    private int compactWidth, compactHeight;

    static boolean reduced(View v){
        return HighFps.isPowerSave(v.getContext()) ||
            android.provider.Settings.Global.getFloat(v.getContext().getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0;
    }

    boolean closing(){return closing;}

    void cancel(){
        if(morph!=null)morph.cancel();
    }

    void transition(View root, View body, boolean open, Runnable layout){
        cancel();
        float dp=root.getResources().getDisplayMetrics().density;
        if(open){
            compactWidth=root.getWidth();
            compactHeight=root.getHeight();
        }
        if(!root.isShown() || compactWidth<=0 || reduced(root)){
            layout.run();
            return;
        }
        closing=!open;
        ViewOutlineProvider original=root.getOutlineProvider();
        boolean clip=root.getClipToOutline();
        ValueAnimator anim=ValueAnimator.ofFloat(open?0:1,open?1:0);
        morph=anim;
        anim.setDuration(open?285:215);
        anim.setInterpolator(new DecelerateInterpolator(1.55f));
        root.setOutlineProvider(new ViewOutlineProvider(){
            @Override public void getOutline(View v,Outline o){
                float f=anim.getAnimatedValue()==null?(open?0:1):(float)anim.getAnimatedValue();
                int dx=Math.max(0,Math.round((v.getWidth()-compactWidth)*(1-f)*.5f));
                int bottom=Math.round(compactHeight+(v.getHeight()-compactHeight)*f);
                o.setRoundRect(dx,0,v.getWidth()-dx,bottom,compactHeight*.5f*(1-f)+25*dp*f);
            }
        });
        root.setClipToOutline(true);
        if(open)layout.run();
        anim.addUpdateListener(a->{
            float f=(float)a.getAnimatedValue();
            root.invalidateOutline();
            body.setAlpha(Math.max(0,(f-.24f)/.76f));
            body.setTranslationY(-10*dp*(1-f));
        });
        anim.addListener(new AnimatorListenerAdapter(){
            boolean canceled;
            @Override public void onAnimationCancel(Animator a){canceled=true;}
            @Override public void onAnimationEnd(Animator a){
                morph=null;
                closing=false;
                if(!open && !canceled)layout.run();
                root.setOutlineProvider(original);
                root.setClipToOutline(clip);
                body.setAlpha(1f);
                body.setTranslationY(0);
            }
        });
        anim.start();
    }

    static void enter(View v){
        if(!v.isShown() || reduced(v))return;
        v.animate().cancel();
        v.setAlpha(.35f);
        v.setScaleX(.91f);
        v.setScaleY(.91f);
        v.animate().alpha(1f).scaleX(1).scaleY(1).setDuration(240)
            .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f)).start();
    }

    static void tick(View v){
        if(!v.isShown() || reduced(v))return;
        v.animate().cancel();
        v.setTranslationY(v.getResources().getDisplayMetrics().density*1.6f);
        v.setAlpha(.72f);
        v.animate().translationY(0).alpha(1f).setDuration(260).start();
    }
}
