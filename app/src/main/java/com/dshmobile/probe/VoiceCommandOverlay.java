package com.dshmobile.probe;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioRecord;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * 极简底部语音/文字双用气泡：
 * 长按悬浮球或原子岛在屏幕正下方浮出小巧气泡 —— 只显示你说的话（或打的字），
 * 既支持真实硬件麦克风收音 + 本地离线中文转写，也支持直接点击气泡弹起输入法打字发送，
 * 全程留在当前应用不跳回主界面。
 */
public final class VoiceCommandOverlay {

    private static final String TAG = "TDSH_VOICE";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long AUTO_SEND_DELAY_MS = 1600L;
    private static final int MAX_RECORD_SECONDS = 45;

    private static volatile VoiceCommandOverlay sActive;

    private final Context uiCtx;
    private final Context app;
    private final boolean micGranted;
    private final Runnable onDismissHost;

    private View rootView;
    private TextView btnMic;
    private EditText textBox;
    private TextView btnSend;
    private TextView btnAsrMini;
    private View[] waveBars;
    private LinearLayout waveBox;

    private volatile boolean recording = false;
    private volatile boolean closed = false;
    private boolean userEditing = false;
    private Runnable autoSendTask;

    private Thread recordThread;
    private volatile AudioRecord activeRec;
    private volatile short[] lastPcm16k;
    private volatile File lastWavFile;
    private volatile long lastDurationMs = 0L;
    private volatile int lastPeak = 0;

    private VoiceCommandOverlay(Context uiCtx, boolean micGranted, Runnable onDismissHost) {
        this.uiCtx = uiCtx;
        this.app = uiCtx.getApplicationContext();
        this.micGranted = micGranted;
        this.onDismissHost = onDismissHost;
    }

    /** 长按悬浮球、原子岛或测试按钮时调用的统一入口（线程安全，绝不拉回主界面）。 */
    public static void startFromTrigger(Context ctx, String source) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            vibrateTick(app);
            Intent i = new Intent(app, VoicePermActivity.class);
            i.putExtra(VoicePermActivity.EXTRA_SOURCE, source == null ? "悬浮入口" : source);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            try {
                app.startActivity(i);
            } catch (Throwable t) {
                Log.e(TAG, "拉起语音气泡失败", t);
                Toast.makeText(app, "无法打开语音气泡：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    public static void onPermissionResult(Context ctx, boolean granted, String source) {
        // 由 VoicePermActivity 直接承载生命周期
    }

    public static void dismissActive() {
        MAIN.post(() -> {
            VoiceCommandOverlay cur = sActive;
            if (cur != null) cur.dismiss();
        });
    }

    static VoiceCommandOverlay attachToHost(Context hostActivityCtx, String source,
                                            boolean micGranted, Runnable onDismissHost) {
        VoiceCommandOverlay prev = sActive;
        if (prev != null) prev.closeWithoutFinish();
        VoiceCommandOverlay ov = new VoiceCommandOverlay(hostActivityCtx, micGranted, onDismissHost);
        sActive = ov;
        ov.buildUi();
        return ov;
    }

    View getRootView() {
        return rootView;
    }

    void startAfterAttach() {
        if (closed) return;
        if (!micGranted) {
            updateMicUi(false);
            textBox.setHint("点击输入指令…");
            focusKeyboard();
            return;
        }
        startRealRecording();
    }

    private void buildUi() {
        // 外层：紧凑居中气泡容器
        LinearLayout wrap = new LinearLayout(uiCtx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);

        // 主气泡（单行圆角胶囊，自动随多行文字温和增高）
        LinearLayout pill = new LinearLayout(uiCtx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(7), dp(8), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2121723);
        bg.setCornerRadius(dp(26));
        bg.setStroke(Math.max(1, dp(1)), 0x4460A5FA);
        pill.setBackground(bg);
        if (Build.VERSION.SDK_INT >= 21) {
            pill.setElevation(dp(10));
        }

        // 左：紧凑麦克风/停止圆钮（32dp）
        btnMic = new TextView(uiCtx);
        btnMic.setGravity(Gravity.CENTER);
        btnMic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnMic.setOnClickListener(v -> {
            cancelAutoSend();
            if (!micGranted) {
                Toast.makeText(app, "请先授予麦克风权限，或直接点击气泡打字", Toast.LENGTH_SHORT).show();
                focusKeyboard();
                return;
            }
            if (recording) {
                stopRealRecording(true);
            } else {
                hideKeyboard();
                userEditing = false;
                startRealRecording();
            }
        });
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        micLp.rightMargin = dp(8);
        pill.addView(btnMic, micLp);

        // 迷你 3 柱声波（仅收音时显示，极轻巧）
        waveBox = new LinearLayout(uiCtx);
        waveBox.setOrientation(LinearLayout.HORIZONTAL);
        waveBox.setGravity(Gravity.CENTER_VERTICAL);
        waveBars = new View[3];
        for (int i = 0; i < waveBars.length; i++) {
            View bar = new View(uiCtx);
            GradientDrawable bd = new GradientDrawable();
            bd.setColor(i == 1 ? 0xFF60A5FA : 0xFF3B82F6);
            bd.setCornerRadius(dp(2));
            bar.setBackground(bd);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(2.5f), dp(6));
            blp.leftMargin = i == 0 ? 0 : dp(2.5f);
            waveBox.addView(bar, blp);
            waveBars[i] = bar;
        }
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(22));
        wlp.rightMargin = dp(7);
        pill.addView(waveBox, wlp);

        // 中：极简无框输入框 —— 只显示你说的话，点击即可拉起输入法输入/修改
        textBox = new EditText(uiCtx);
        textBox.setBackgroundColor(Color.TRANSPARENT);
        textBox.setHint("正在听… 点此可打字");
        textBox.setHintTextColor(0xFF94A3B8);
        textBox.setTextColor(0xFFF8FAFC);
        textBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        textBox.setSingleLine(false);
        textBox.setMaxLines(3);
        textBox.setPadding(dp(2), dp(4), dp(4), dp(4));
        textBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        textBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        textBox.setOnClickListener(v -> enterManualEditMode());
        textBox.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                enterManualEditMode();
            }
        });
        textBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                dispatchCurrentCommand();
                return true;
            }
            return false;
        });
        textBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                refreshSendButton();
            }
        });
        pill.addView(textBox, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 右：圆形发送键（32dp）
        btnSend = new TextView(uiCtx);
        btnSend.setText("↑");
        btnSend.setTextColor(0xFFFFFFFF);
        btnSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        btnSend.setTypeface(Typeface.DEFAULT_BOLD);
        btnSend.setGravity(Gravity.CENTER);
        btnSend.setOnClickListener(v -> dispatchCurrentCommand());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        sendLp.leftMargin = dp(6);
        pill.addView(btnSend, sendLp);

        wrap.addView(pill, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 可选极小离线识别模型引导（平时完全隐藏，仅在未装离线转写模型且刚录完音无文字时轻提示）
        btnAsrMini = new TextView(uiCtx);
        btnAsrMini.setText("⬇ 安装离线语音转文字模型（或点气泡直接打字）");
        btnAsrMini.setTextColor(0xFF93C5FD);
        btnAsrMini.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btnAsrMini.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable miniBg = new GradientDrawable();
        miniBg.setColor(0xE0121723);
        miniBg.setCornerRadius(dp(12));
        miniBg.setStroke(Math.max(1, dp(1)), 0x3360A5FA);
        btnAsrMini.setBackground(miniBg);
        btnAsrMini.setVisibility(View.GONE);
        btnAsrMini.setOnClickListener(v -> startAsrDownload());
        LinearLayout.LayoutParams miniLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        miniLp.topMargin = dp(6);
        wrap.addView(btnAsrMini, miniLp);

        updateMicUi(false);
        refreshSendButton();
        rootView = wrap;
    }

    private void enterManualEditMode() {
        userEditing = true;
        cancelAutoSend();
        if (recording) {
            stopRealRecording(false);
            updateMicUi(false);
        }
        focusKeyboard();
    }

    private void focusKeyboard() {
        if (textBox == null || closed) return;
        textBox.requestFocus();
        textBox.post(() -> {
            try {
                InputMethodManager imm = (InputMethodManager) uiCtx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(textBox, InputMethodManager.SHOW_IMPLICIT);
            } catch (Throwable ignore) { }
        });
    }

    private void hideKeyboard() {
        if (textBox == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) uiCtx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && textBox.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(textBox.getWindowToken(), 0);
            }
        } catch (Throwable ignore) { }
    }

    private void updateMicUi(boolean isRec) {
        if (btnMic == null) return;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        if (isRec) {
            d.setColor(0xFFEF4444);
            btnMic.setText("⏹");
            btnMic.setTextColor(0xFFFFFFFF);
            if (waveBox != null) waveBox.setVisibility(View.VISIBLE);
        } else {
            d.setColor(0x333B82F6);
            btnMic.setText("🎙");
            btnMic.setTextColor(0xFF93C5FD);
            if (waveBox != null) waveBox.setVisibility(View.GONE);
        }
        btnMic.setBackground(d);
    }

    private void refreshSendButton() {
        if (btnSend == null) return;
        String t = textBox != null && textBox.getText() != null ? textBox.getText().toString().trim() : "";
        boolean hasContent = !t.isEmpty() || recording || (lastWavFile != null && lastWavFile.isFile());
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(hasContent ? 0xFF2563EB : 0x26FFFFFF);
        btnSend.setBackground(d);
        btnSend.setAlpha(hasContent ? 1f : 0.55f);
    }

    // ─────────────────── 真实硬件麦克风采集 ───────────────────

    private void startRealRecording() {
        if (closed) return;
        stopRealRecording(false);
        cancelAutoSend();
        userEditing = false;

        final CamMic.OpenedMic opened = CamMic.openBestMic();
        if (opened == null) {
            updateMicUi(false);
            textBox.setHint("麦克风不可用，点此输入…");
            return;
        }

        recording = true;
        activeRec = opened.rec;
        lastPcm16k = null;
        lastWavFile = null;
        lastDurationMs = 0L;
        lastPeak = 0;

        if (btnAsrMini != null) btnAsrMini.setVisibility(View.GONE);
        if (textBox.getText() == null || textBox.getText().toString().trim().isEmpty()) {
            textBox.setHint("正在听… 点此可打字");
        }
        updateMicUi(true);
        refreshSendButton();

        final long t0 = System.currentTimeMillis();
        Thread th = new Thread(() -> {
            ArrayList<short[]> chunks16k = new ArrayList<>();
            int total16k = 0;
            int maxPeak = 0;
            long lastUiAt = 0L;
            short[] buf = new short[Math.max(opened.bufShorts, 1600)];
            try {
                opened.rec.startRecording();
                while (recording && !closed) {
                    long elapsed = System.currentTimeMillis() - t0;
                    if (elapsed >= MAX_RECORD_SECONDS * 1000L) break;
                    int n = opened.rec.read(buf, 0, buf.length);
                    if (n <= 0) {
                        if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) break;
                        continue;
                    }
                    int pk = CamMic.peakOf(buf, n);
                    if (pk > maxPeak) maxPeak = pk;
                    double curDb = CamMic.rmsDbOf(buf, n);
                    short[] c16 = CamMic.resampleTo16k(buf, n, opened.rate);
                    chunks16k.add(c16);
                    total16k += c16.length;

                    long now = System.currentTimeMillis();
                    if (now - lastUiAt >= 60L) {
                        lastUiAt = now;
                        final float level = (float) Math.max(0.0, Math.min(1.0, (curDb + 58.0) / 48.0));
                        MAIN.post(() -> {
                            if (closed || !recording) return;
                            setWaveLevel(level);
                        });
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "真实收音线程异常", t);
            } finally {
                recording = false;
                try { opened.rec.stop(); } catch (Throwable ignore) { }
                try { opened.rec.release(); } catch (Throwable ignore) { }
                if (activeRec == opened.rec) activeRec = null;
            }

            if (closed) return;
            final long durMs = Math.max(1L, System.currentTimeMillis() - t0);
            final int finalPeak = maxPeak;
            short[] merged = new short[total16k];
            int pos = 0;
            for (short[] c : chunks16k) {
                System.arraycopy(c, 0, merged, pos, c.length);
                pos += c.length;
            }
            File saved = null;
            if (total16k > 0) {
                try {
                    String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                    File out = new File(CamMic.dir(app), "voice-" + ts + ".wav");
                    CamMic.writeWav(out, chunks16k, total16k, 16000);
                    saved = out;
                } catch (Throwable t) {
                    Log.w(TAG, "写录音 WAV 失败", t);
                }
            }

            lastPcm16k = merged;
            lastWavFile = saved;
            lastDurationMs = durMs;
            lastPeak = finalPeak;

            final File fSaved = saved;
            MAIN.post(() -> onRecordingFinished(fSaved, durMs, finalPeak, merged));
        }, "tdsh-voice-rec");
        th.setDaemon(true);
        recordThread = th;
        th.start();
    }

    private void stopRealRecording(boolean waitBrief) {
        recording = false;
        AudioRecord r = activeRec;
        if (r != null) {
            try { r.stop(); } catch (Throwable ignore) { }
        }
        if (waitBrief && recordThread != null && Thread.currentThread() != recordThread) {
            try { recordThread.join(1200L); } catch (InterruptedException ignore) { }
        }
    }

    private void onRecordingFinished(File wav, long durMs, int peak, short[] pcm16k) {
        if (closed) return;
        updateMicUi(false);
        setWaveLevel(0f);
        refreshSendButton();

        if (userEditing) return;

        if (wav == null || pcm16k == null || pcm16k.length < 800 || peak < 12) {
            textBox.setHint("没听清，点🎙重说或点此打字…");
            return;
        }

        if (SherpaAsr.isModelReady(app)) {
            runOfflineTranscribe(pcm16k);
        } else {
            String durStr = String.format(Locale.US, "%.1fs", durMs / 1000.0);
            textBox.setHint("已录 " + durStr + " · 点↑发送录音或点此打字");
            if (btnAsrMini != null) btnAsrMini.setVisibility(View.VISIBLE);
        }
    }

    private void runOfflineTranscribe(final short[] pcm16k) {
        if (closed || pcm16k == null || pcm16k.length < 1600) return;
        textBox.setHint("识别中…");
        Thread t = new Thread(() -> {
            String txt = SherpaAsr.transcribeShorts(app, pcm16k);
            MAIN.post(() -> {
                if (closed) return;
                if (txt != null && !txt.isEmpty()) {
                    textBox.setText(txt);
                    textBox.setSelection(txt.length());
                    refreshSendButton();
                    if (!userEditing) {
                        scheduleAutoSend();
                    }
                } else {
                    textBox.setHint("未识别到文字，点🎙重说或点此打字");
                    refreshSendButton();
                }
            });
        }, "tdsh-asr-decode");
        t.setDaemon(true);
        t.start();
    }

    private void startAsrDownload() {
        if (SherpaAsr.isDownloading() || btnAsrMini == null) return;
        btnAsrMini.setEnabled(false);
        btnAsrMini.setText("⏳ 正在下载离线中文转文字模型…");
        SherpaAsr.downloadSenseVoiceAsync(app, new SherpaAsr.DownloadProgress() {
            @Override
            public void onProgress(int pct, String msg) {
                if (closed || btnAsrMini == null) return;
                btnAsrMini.setText("⏳ " + msg + " (" + pct + "%)");
            }

            @Override
            public void onDone(boolean ok, String msg) {
                if (closed || btnAsrMini == null) return;
                btnAsrMini.setEnabled(true);
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
                if (ok) {
                    btnAsrMini.setVisibility(View.GONE);
                    if (lastPcm16k != null && lastPcm16k.length >= 1600 && lastPeak >= 12) {
                        runOfflineTranscribe(lastPcm16k);
                    }
                } else {
                    btnAsrMini.setText("⬇ 重试下载离线转文字模型");
                }
            }
        });
    }

    // ─────────────────── 指令发送 ───────────────────

    private void scheduleAutoSend() {
        cancelAutoSend();
        autoSendTask = () -> {
            if (!closed && !userEditing) {
                dispatchCurrentCommand();
            }
        };
        MAIN.postDelayed(autoSendTask, AUTO_SEND_DELAY_MS);
    }

    private void cancelAutoSend() {
        if (autoSendTask != null) {
            MAIN.removeCallbacks(autoSendTask);
            autoSendTask = null;
        }
    }

    private void dispatchCurrentCommand() {
        cancelAutoSend();
        if (recording) {
            stopRealRecording(true);
        }
        String raw = textBox.getText() == null ? "" : textBox.getText().toString().trim();
        if (raw.isEmpty()) {
            File wav = lastWavFile;
            if (wav != null && wav.isFile() && wav.length() > 44) {
                String durStr = String.format(Locale.US, "%.1f", lastDurationMs / 1000.0);
                raw = "我刚通过手机麦克风录了一段 " + durStr + " 秒的语音（文件："
                        + wav.getAbsolutePath() + "），请帮我听取并处理其中的指令。";
            } else {
                Toast.makeText(app, "请先说话或输入内容", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        Log.i(TAG, "气泡发送指令: " + raw);
        Surface.emitAndFlush(app, "voice", raw);
        hideKeyboard();
        dismiss();
        MainActivity.dispatchVoiceCommand(app, raw);
    }

    private void setWaveLevel(float level) {
        if (waveBars == null) return;
        float[] weights = {0.55f, 1.0f, 0.55f};
        for (int i = 0; i < waveBars.length; i++) {
            int h = dp(Math.round(4 + level * weights[i] * 14));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) waveBars[i].getLayoutParams();
            if (lp != null && lp.height != h) {
                lp.height = h;
                waveBars[i].setLayoutParams(lp);
            }
        }
    }

    private void dismiss() {
        closeWithoutFinish();
        if (onDismissHost != null) {
            try { onDismissHost.run(); } catch (Throwable ignore) { }
        }
    }

    void closeWithoutFinish() {
        if (closed) return;
        closed = true;
        cancelAutoSend();
        stopRealRecording(false);
        if (sActive == this) sActive = null;
    }

    private int dp(float v) {
        return Math.round(v * uiCtx.getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    private static void vibrateTick(Context app) {
        try {
            Vibrator vib = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null || !vib.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createOneShot(24, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vib.vibrate(24);
            }
        } catch (Throwable ignore) { }
    }
}
