package com.dshmobile.probe;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 本地离线语音识别（基于 APK 已内置的 sherpa-onnx，支持 SenseVoice / Paraformer int8 中文+英文模型）。
 *
 * <h3>为什么必须有离线 ASR 引擎</h3>
 * 国产 ROM（如 vivo OriginOS）默认注册的 {@code RecognitionService} 往往是系统语音助手的唤醒桩
 * （例如 {@code com.vivo.ai.copilot/.framework.wakeup.CopilotRecognitionService}），
 * 第三方应用调用 {@code SpeechRecognizer} 无法真正收音或转写。
 * 本类直接对真实 {@code AudioRecord} 采集的 16kHz PCM 进行离线识别，不依赖谷歌服务或厂商接口。
 */
public final class SherpaAsr {

    private static final String TAG = "TDSH_ASR";
    private static final String DIR_NAME = "asr-models";
    private static final long IDLE_RELEASE_MS = 180_000L;

    /** 官方 SenseVoice 多语种（中/英/粤/日/韩）int8 离线模型，体小速快。 */
    private static final String SENSEVOICE_ARCHIVE =
            "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2";
    private static final String[] DOWNLOAD_URLS = {
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + SENSEVOICE_ARCHIVE,
            "https://ghfast.top/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + SENSEVOICE_ARCHIVE,
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + SENSEVOICE_ARCHIVE,
    };

    private static final Object LOCK = new Object();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile OfflineRecognizer sRecognizer;
    private static volatile String sLoadedKey;
    private static volatile boolean sDownloading = false;

    private static final Runnable RELEASE_TASK = SherpaAsr::release;

    private SherpaAsr() { }

    public interface DownloadProgress {
        void onProgress(int pct, String msg);
        void onDone(boolean ok, String msg);
    }

    public static final class ModelSpec {
        public final File dir;
        public final File modelFile;
        public final File tokensFile;
        public final String kind; // "sensevoice" | "paraformer"

        ModelSpec(File dir, File modelFile, File tokensFile, String kind) {
            this.dir = dir;
            this.modelFile = modelFile;
            this.tokensFile = tokensFile;
            this.kind = kind;
        }
    }

    public static File modelsRoot(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), DIR_NAME);
        if (!d.exists()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        return d;
    }

    public static boolean isDownloading() {
        return sDownloading;
    }

    /** 查找已安装的本地离线 ASR 模型（先查私有目录，再查共享存储 asr-models）。 */
    public static ModelSpec findInstalled(Context c) {
        if (c == null) return null;
        File[] roots = {
                modelsRoot(c),
                new File(Env.SHARED_DIR, DIR_NAME),
                new File("/sdcard/.dsh-phone", DIR_NAME),
        };
        for (File root : roots) {
            if (!root.isDirectory()) continue;
            ModelSpec direct = inspectDir(root);
            if (direct != null) return direct;
            File[] kids = root.listFiles();
            if (kids == null) continue;
            for (File sub : kids) {
                if (!sub.isDirectory()) continue;
                ModelSpec m = inspectDir(sub);
                if (m != null) return m;
            }
        }
        return null;
    }

    public static boolean isModelReady(Context c) {
        return findInstalled(c) != null;
    }

    private static ModelSpec inspectDir(File dir) {
        File tokens = new File(dir, "tokens.txt");
        if (!tokens.isFile() || tokens.length() < 16) return null;
        File int8 = new File(dir, "model.int8.onnx");
        File fp32 = new File(dir, "model.onnx");
        File model = int8.isFile() && int8.length() > 1024 * 1024 ? int8
                : (fp32.isFile() && fp32.length() > 1024 * 1024 ? fp32 : null);
        if (model == null) return null;
        String name = dir.getName().toLowerCase(java.util.Locale.US);
        String kind = name.contains("paraformer") ? "paraformer" : "sensevoice";
        return new ModelSpec(dir, model, tokens, kind);
    }

    /** 对 16kHz 单声道 float PCM（-1.0 ~ 1.0）执行离线识别。必须在后台线程调用。 */
    public static String transcribe(Context c, float[] samples16k) {
        if (c == null || samples16k == null || samples16k.length < 1600) return "";
        ModelSpec spec = findInstalled(c);
        if (spec == null) return "";
        try {
            OfflineRecognizer rec = ensureRecognizer(spec);
            if (rec == null) return "";
            OfflineStream stream = rec.createStream();
            try {
                stream.acceptWaveform(samples16k, 16000);
                rec.decode(stream);
                OfflineRecognizerResult r = rec.getResult(stream);
                String raw = r == null ? "" : r.getText();
                return cleanTranscript(raw);
            } finally {
                try { stream.release(); } catch (Throwable ignore) { }
            }
        } catch (Throwable t) {
            Log.w(TAG, "离线语音识别异常", t);
            return "";
        } finally {
            scheduleRelease();
        }
    }

    /** 把 16kHz 16-bit PCM short 数组转 float[] 并识别。 */
    public static String transcribeShorts(Context c, short[] pcm16k) {
        if (pcm16k == null || pcm16k.length < 1600) return "";
        float[] f = new float[pcm16k.length];
        for (int i = 0; i < pcm16k.length; i++) {
            f[i] = pcm16k[i] / 32768.0f;
        }
        return transcribe(c, f);
    }

    private static OfflineRecognizer ensureRecognizer(ModelSpec spec) {
        String key = spec.modelFile.getAbsolutePath() + "|" + spec.kind;
        synchronized (LOCK) {
            if (sRecognizer != null && key.equals(sLoadedKey)) {
                return sRecognizer;
            }
            releaseLocked();
            try {
                FeatureConfig feat = new FeatureConfig();
                feat.setSampleRate(16000);
                feat.setFeatureDim(80);

                OfflineModelConfig modelCfg = new OfflineModelConfig();
                modelCfg.setTokens(spec.tokensFile.getAbsolutePath());
                modelCfg.setNumThreads(2);
                modelCfg.setDebug(false);
                modelCfg.setProvider("cpu");

                if ("paraformer".equals(spec.kind)) {
                    OfflineParaformerModelConfig pf = new OfflineParaformerModelConfig();
                    pf.setModel(spec.modelFile.getAbsolutePath());
                    modelCfg.setParaformer(pf);
                } else {
                    OfflineSenseVoiceModelConfig sv = new OfflineSenseVoiceModelConfig();
                    sv.setModel(spec.modelFile.getAbsolutePath());
                    sv.setLanguage("auto");
                    sv.setUseInverseTextNormalization(true);
                    modelCfg.setSenseVoice(sv);
                }

                OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
                cfg.setFeatConfig(feat);
                cfg.setModelConfig(modelCfg);
                cfg.setDecodingMethod("greedy_search");

                OfflineRecognizer rec = new OfflineRecognizer(null, cfg);
                sRecognizer = rec;
                sLoadedKey = key;
                Log.i(TAG, "已加载离线语音识别模型: " + spec.kind + " (" + spec.dir.getName() + ")");
                return rec;
            } catch (Throwable t) {
                Log.e(TAG, "初始化 OfflineRecognizer 失败", t);
                return null;
            }
        }
    }

    private static void scheduleRelease() {
        UI.removeCallbacks(RELEASE_TASK);
        UI.postDelayed(RELEASE_TASK, IDLE_RELEASE_MS);
    }

    public static void release() {
        synchronized (LOCK) {
            releaseLocked();
        }
    }

    private static void releaseLocked() {
        if (sRecognizer != null) {
            try { sRecognizer.release(); } catch (Throwable ignore) { }
            sRecognizer = null;
            sLoadedKey = null;
        }
    }

    private static String cleanTranscript(String raw) {
        if (raw == null) return "";
        // 去掉 SenseVoice 可能输出的特殊标记 <|zh|><|NEUTRAL|><|Speech|>
        String s = raw.replaceAll("<\\|[^|>]+\\|>", " ").replaceAll("\\s+", " ").trim();
        return s;
    }

    /** 后台下载并解压 SenseVoice int8 中文离线识别模型。 */
    public static void downloadSenseVoiceAsync(final Context ctx, final DownloadProgress cb) {
        if (sDownloading) {
            if (cb != null) UI.post(() -> cb.onProgress(0, "正在下载离线识别模型中…"));
            return;
        }
        sDownloading = true;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            File tmp = new File(app.getCacheDir(), SENSEVOICE_ARCHIVE + ".part");
            try {
                boolean fetched = false;
                String lastErr = "";
                for (String urlStr : DOWNLOAD_URLS) {
                    notifyProgress(cb, 2, "连接模型源…");
                    try {
                        downloadFile(urlStr, tmp, (pct, mbDone, mbTotal) -> {
                            String m = mbTotal > 0
                                    ? String.format(java.util.Locale.US, "下载 SenseVoice %.1f / %.1f MB", mbDone, mbTotal)
                                    : String.format(java.util.Locale.US, "下载 SenseVoice %.1f MB", mbDone);
                            notifyProgress(cb, Math.min(88, Math.max(3, (int) (pct * 0.88))), m);
                        });
                        if (tmp.isFile() && tmp.length() > 10 * 1024 * 1024) {
                            fetched = true;
                            break;
                        }
                    } catch (Throwable e) {
                        lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        Log.w(TAG, "下载源失败 " + urlStr + ": " + lastErr);
                    }
                }
                if (!fetched) {
                    notifyDone(cb, false, "下载失败：" + lastErr);
                    return;
                }
                notifyProgress(cb, 90, "正在解压离线识别模型…");
                File dest = modelsRoot(app);
                extractTarBz2(tmp, dest);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                if (isModelReady(app)) {
                    notifyDone(cb, true, "离线中文语音识别模型已就绪（SenseVoice int8）");
                } else {
                    notifyDone(cb, false, "解压完成但未找到模型文件");
                }
            } catch (Throwable e) {
                notifyDone(cb, false, "安装失败：" + e.getMessage());
            } finally {
                sDownloading = false;
                //noinspection ResultOfMethodCallIgnored
                if (tmp.exists()) tmp.delete();
            }
        }, "tdsh-asr-dl");
        t.setDaemon(true);
        t.start();
    }

    private interface DlCb {
        void onStep(int pct, double mbDone, double mbTotal);
    }

    private static void downloadFile(String urlStr, File out, DlCb cb) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) u.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setRequestProperty("User-Agent", "Tdsh-su/0.1");
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            long total = conn.getContentLengthLong();
            byte[] buf = new byte[65536];
            long done = 0;
            long lastEmit = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastEmit > 350) {
                        lastEmit = now;
                        int pct = total > 0 ? (int) Math.min(100, done * 100L / total) : 0;
                        cb.onStep(pct, done / (1024.0 * 1024.0), total > 0 ? total / (1024.0 * 1024.0) : -1);
                    }
                }
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void extractTarBz2(File archive, File destDir) throws Exception {
        byte[] buf = new byte[65536];
        try (InputStream fis = new FileInputStream(archive);
             BufferedInputStream bis = new BufferedInputStream(fis, 65536);
             BZip2CompressorInputStream bzis = new BZip2CompressorInputStream(bis);
             TarArchiveInputStream tis = new TarArchiveInputStream(bzis)) {
            TarArchiveEntry entry;
            while ((entry = tis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.isEmpty() || name.contains("..")) continue;
                File out = new File(destDir, name);
                if (entry.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                } else if (entry.isFile()) {
                    File p = out.getParentFile();
                    if (p != null) //noinspection ResultOfMethodCallIgnored
                        p.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = tis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                }
            }
        }
    }

    private static void notifyProgress(DownloadProgress cb, int pct, String msg) {
        if (cb != null) UI.post(() -> cb.onProgress(pct, msg));
    }

    private static void notifyDone(DownloadProgress cb, boolean ok, String msg) {
        if (cb != null) UI.post(() -> cb.onDone(ok, msg));
    }
}
