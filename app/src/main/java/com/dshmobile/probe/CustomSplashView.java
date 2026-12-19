package com.dshmobile.probe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * 自定义 HTML 开屏动画宿主视图。
 *
 * <p>特性：
 * <ul>
 *   <li>无闪白：底色严格对齐当前主题，WebView 设为透明叠于其上；</li>
 *   <li>实时联动：向 HTML 暴露 {@code window.onTdshSplashProgress}、
 *       {@code window.onTdshSplashTheme}、{@code window.onTdshSplashCollapse}
 *       以及 JS 桥 {@code window.TdshSplash.skip() / getInfo()}；</li>
 *   <li>绝对防卡死：右上角常驻轻透「跳过」胶囊，加载失败自动降级回原生 {@link TdshSplashView}，
 *       收尾时彻底销毁 WebView 零内存残留。</li>
 * </ul>
 */
public final class CustomSplashView extends FrameLayout {

    private static final long COLLAPSE_MS = 320L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView webView;
    private TdshSplashView fallback;
    private TextView skipPill;
    private Runnable onSkip;
    private volatile boolean lightMode = false;
    private volatile float progress = 0f;
    private volatile String status = "";
    private volatile boolean pageLoaded = false;
    private volatile boolean stopped = false;
    private volatile boolean collapsing = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public CustomSplashView(Context context, boolean showSkipPill) {
        super(context);
        setClickable(true);
        setBackgroundColor(0xFF05070B);

        String html = CustomSplash.readHtml(context);
        if (html == null || html.trim().isEmpty()) {
            mountFallback();
            return;
        }

        try {
            webView = new WebView(context);
            webView.setBackgroundColor(Color.TRANSPARENT);
            webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            webView.setVerticalScrollBarEnabled(false);
            webView.setHorizontalScrollBarEnabled(false);

            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(true);
            ws.setAllowFileAccessFromFileURLs(true);
            ws.setAllowUniversalAccessFromFileURLs(false);
            ws.setMediaPlaybackRequiresUserGesture(false);
            ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
            ws.setSupportZoom(false);

            webView.addJavascriptInterface(new SplashJsBridge(), "TdshSplash");
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                    if (view == webView) {
                        webView = null;
                        pageLoaded = false;
                        removeView(view);
                        view.destroy();
                        if (!stopped) mountFallback();
                    }
                    return true;
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    // 阻止自定义 HTML 跳离本地开屏页
                    return true;
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    if (stopped) return;
                    pageLoaded = true;
                    pushThemeToJs();
                    pushProgressToJs();
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request != null && request.isForMainFrame()) {
                        main.post(() -> mountFallback());
                    }
                }
            });

            addView(webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (showSkipPill) {
                skipPill = new TextView(context);
                skipPill.setText("跳过 ›");
                skipPill.setTextSize(11.5f);
                skipPill.setTextColor(0xE6FFFFFF);
                skipPill.setBackground(Ui.round(0x66181E2B, 0x38FFFFFF, 20, context));
                int hPad = Ui.dp(context, 12);
                int vPad = Ui.dp(context, 6);
                skipPill.setPadding(hPad, vPad, hPad, vPad);
                skipPill.setOnClickListener(v -> triggerSkip());
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.END);
                lp.topMargin = Ui.dp(context, 42);
                lp.setMarginEnd(Ui.dp(context, 16));
                addView(skipPill, lp);
            }

            webView.loadDataWithBaseURL(CustomSplash.baseUrl(context), html, "text/html", "UTF-8", null);
        } catch (Throwable t) {
            mountFallback();
        }
    }

    public void setSkipListener(Runnable listener) {
        this.onSkip = listener;
        if (fallback != null) {
            fallback.setOnClickListener(v -> triggerSkip());
        }
    }

    private void triggerSkip() {
        Runnable r = onSkip;
        if (r != null) r.run();
    }

    private void mountFallback() {
        if (stopped || fallback != null) return;
        destroyWebViewOnly();
        fallback = new TdshSplashView(getContext());
        fallback.setLightTheme(lightMode);
        fallback.setProgress(progress);
        if (status != null && !status.isEmpty()) fallback.setStatus(status);
        fallback.setOnClickListener(v -> triggerSkip());
        addView(fallback, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (skipPill != null) skipPill.setVisibility(View.GONE);
    }

    public void setLightTheme(boolean light) {
        this.lightMode = light;
        setBackgroundColor(light ? 0xFFF2F1EE : 0xFF05070B);
        if (skipPill != null) {
            skipPill.setTextColor(light ? 0xE6111318 : 0xE6FFFFFF);
            skipPill.setBackground(Ui.round(
                    light ? 0x80E5E4DF : 0x66181E2B,
                    light ? 0x26111318 : 0x38FFFFFF,
                    20, getContext()));
        }
        if (fallback != null) fallback.setLightTheme(light);
        pushThemeToJs();
    }

    public void setProgress(float p) {
        this.progress = Math.max(0f, Math.min(1f, p));
        if (fallback != null) fallback.setProgress(this.progress);
        pushProgressToJs();
    }

    public void setStatus(String s) {
        this.status = s == null ? "" : s;
        if (fallback != null) fallback.setStatus(this.status);
        pushProgressToJs();
    }

    public void collapse(Runnable onDone) {
        if (collapsing) return;
        collapsing = true;
        if (fallback != null) {
            fallback.collapse(onDone);
            return;
        }
        evalJs("if(typeof window.onTdshSplashCollapse==='function')window.onTdshSplashCollapse();");
        animate().alpha(0f).scaleX(1.02f).scaleY(1.02f).setDuration(COLLAPSE_MS).start();
        main.postDelayed(() -> {
            stopAnimating();
            if (onDone != null) onDone.run();
        }, COLLAPSE_MS);
    }

    public void stopAnimating() {
        if (stopped) return;
        stopped = true;
        if (fallback != null) {
            fallback.stopAnimating();
        }
        destroyWebViewOnly();
    }

    private void destroyWebViewOnly() {
        WebView wv = webView;
        webView = null;
        pageLoaded = false;
        if (wv != null) {
            try { wv.removeJavascriptInterface("TdshSplash"); } catch (Throwable ignore) { }
            try { wv.stopLoading(); } catch (Throwable ignore) { }
            try { wv.loadUrl("about:blank"); } catch (Throwable ignore) { }
            try { removeView(wv); } catch (Throwable ignore) { }
            try { wv.destroy(); } catch (Throwable ignore) { }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimating();
        super.onDetachedFromWindow();
    }

    private void pushThemeToJs() {
        if (!pageLoaded || webView == null || stopped) return;
        evalJs("if(typeof window.onTdshSplashTheme==='function')window.onTdshSplashTheme(" + lightMode + ");");
    }

    private void pushProgressToJs() {
        if (!pageLoaded || webView == null || stopped) return;
        String safeText = JSONObject.quote(status == null ? "" : status);
        evalJs("if(typeof window.onTdshSplashProgress==='function')window.onTdshSplashProgress("
                + progress + "," + safeText + ");");
    }

    private void evalJs(final String js) {
        main.post(() -> {
            WebView wv = webView;
            if (wv != null && !stopped) {
                try { wv.evaluateJavascript(js, null); } catch (Throwable ignore) { }
            }
        });
    }

    private final class SplashJsBridge {
        @JavascriptInterface
        public void skip() {
            main.post(CustomSplashView.this::triggerSkip);
        }

        @JavascriptInterface
        public String getInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("progress", progress);
                o.put("status", status == null ? "" : status);
                o.put("isLight", lightMode);
                o.put("brand", BuildConfig.APP_BRAND);
                o.put("version", BuildConfig.VERSION_NAME);
                o.put("isSu", Env.IS_SU);
                return o.toString();
            } catch (Throwable t) {
                return "{}";
            }
        }
    }
}
