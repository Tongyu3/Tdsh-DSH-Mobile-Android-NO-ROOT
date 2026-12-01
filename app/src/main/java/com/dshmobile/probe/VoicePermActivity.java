package com.dshmobile.probe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 独立任务栈的透明底部气泡宿主页（{@code taskAffinity=""} + {@code launchMode="singleInstance"}）。
 *
 * <h3>两个关键作用</h3>
 * <ol>
 *   <li>彻底隔离任务栈：在任意第三方应用上长按悬浮球或原子岛时，不会把 {@link MainActivity}
 *       拖回前台；关闭气泡后原样留在当前应用，零跳转、零闪烁。</li>
 *   <li>满足 Android 11–16 前台 {@code RECORD_AUDIO} 策略，让真实硬件麦克风不被系统静默置零，
 *       同时原生支持点击气泡直接拉起软键盘编辑输入。</li>
 * </ol>
 */
public final class VoicePermActivity extends Activity {

    private static final int REQ_RECORD_AUDIO = 4109;
    public static final String EXTRA_SOURCE = "voice_source";

    private String source = "悬浮入口";
    private FrameLayout hostRoot;
    private VoiceCommandOverlay session;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        try {
            Window w = getWindow();
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        } catch (Throwable ignore) { }

        Intent in = getIntent();
        if (in != null && in.hasExtra(EXTRA_SOURCE)) {
            String s = in.getStringExtra(EXTRA_SOURCE);
            if (s != null && !s.isEmpty()) source = s;
        }

        hostRoot = new FrameLayout(this);
        hostRoot.setBackgroundColor(0x00000000);
        hostRoot.setOnClickListener(v -> finishSilently());
        setContentView(hostRoot);

        if (Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            attachOverlay(true);
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra(EXTRA_SOURCE)) {
            String s = intent.getStringExtra(EXTRA_SOURCE);
            if (s != null && !s.isEmpty()) source = s;
        }
        boolean granted = Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        attachOverlay(granted);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = requestCode == REQ_RECORD_AUDIO
                && grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        attachOverlay(granted);
    }

    private void attachOverlay(boolean micGranted) {
        if (session != null) {
            session.closeWithoutFinish();
            session = null;
        }
        hostRoot.removeAllViews();
        session = VoiceCommandOverlay.attachToHost(this, source, micGranted, this::finishSilently);
        View bubble = session.getRootView();
        if (bubble != null) {
            bubble.setClickable(true);
            float d = getResources().getDisplayMetrics().density;
            int maxW = Math.min(Math.round(308 * d),
                    Math.round(getResources().getDisplayMetrics().widthPixels * 0.88f));
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    maxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            clp.bottomMargin = Math.round(32 * d);
            hostRoot.addView(bubble, clp);
            session.startAfterAttach();
        }
    }

    private void finishSilently() {
        if (!isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        if (session != null) {
            session.closeWithoutFinish();
            session = null;
        }
        super.onDestroy();
    }
}
