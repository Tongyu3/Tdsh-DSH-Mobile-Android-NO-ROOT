package com.dshmobile.probe;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 视觉模块要的两个 App 侧端点：**单张拍照** 与 **录音**（2026-11-15 用户需求）。
 *
 * <h3>为什么要 App 侧来做</h3>
 * 容器里的视觉脚本（v0.3）现在能拿到虚拟屏的帧，但"拍一张真实世界的照片"只能靠
 * 打开相机 App → 点快门 → 等文件，每一步都在抢用户前台。它要的只是
 * {@code GET /cam?facing=back} 返回一个文件路径。
 *
 * <p>这里用 Camera2 直接在 App 进程里拍：不弹界面、不要 Activity、不抢前台。
 * 录音同理，用 {@link AudioRecord} 直接写 WAV（{@link MicProbe} 已验证这条路能开麦）。
 *
 * <p>目录统一在 {@code /sdcard/.dsh-phone/vision/}：容器里就是
 * {@code /sdcard/.dsh-phone/vision/}，共享存储里也能直接看。
 */
final class CamMic {

    private CamMic() { }

    static File dir(Context c) {
        File d = new File(Env.SHARED_DIR + "/vision");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    private static boolean granted(Context c, String perm) {
        try {
            return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    // ── 拍照 ────────────────────────────────────────────────────

    /**
     * 拍一张，返回 JSON（含文件路径）。
     *
     * @param facing  back / front
     * @param maxW    期望的最大宽度（0 = 相机原生最大的 JPEG）
     */
    static String capture(Context c, String facing, int maxW) {
        if (!granted(c, Manifest.permission.CAMERA)) {
            return "ERROR 还没有相机权限：去「手机权限 → 相机」点一下授权（授过一次就行）";
        }
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) return "ERROR 这台机器没有相机服务";

        HandlerThread ht = null;
        CameraDevice device = null;
        ImageReader reader = null;
        try {
            String id = pickCamera(cm, facing);
            if (id == null) return "ERROR 没有找到可用的摄像头";
            CameraCharacteristics ch = cm.getCameraCharacteristics(id);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return "ERROR 相机没有输出配置";
            Size size = pickJpegSize(map.getOutputSizes(ImageFormat.JPEG), maxW);
            if (size == null) return "ERROR 相机不支持 JPEG 输出";

            Integer sensorOri = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);

            ht = new HandlerThread("cam-shot");
            ht.start();
            final Handler h = new Handler(ht.getLooper());

            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.JPEG, 2);
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<byte[]> out = new AtomicReference<>();

            reader.setOnImageAvailableListener(r -> {
                try (Image img = r.acquireNextImage()) {
                    if (img == null) return;
                    ByteBuffer buf = img.getPlanes()[0].getBuffer();
                    byte[] b = new byte[buf.remaining()];
                    buf.get(b);
                    out.set(b);
                } catch (Throwable ignore) {
                } finally {
                    latch.countDown();
                }
            }, h);

            final CountDownLatch opened = new CountDownLatch(1);
            final AtomicReference<String> openErr = new AtomicReference<>();
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    deviceRef.set(d);
                    opened.countDown();
                }
                @Override public void onDisconnected(CameraDevice d) {
                    try { d.close(); } catch (Throwable ignore) { }
                    openErr.set("相机被占用或已断开");
                    opened.countDown();
                }
                @Override public void onError(CameraDevice d, int code) {
                    try { d.close(); } catch (Throwable ignore) { }
                    openErr.set("打开相机失败（错误码 " + code + "）");
                    opened.countDown();
                }
            }, h);

            if (!opened.await(8, TimeUnit.SECONDS)) return "ERROR 打开相机超时（可能被别的应用占着）";
            device = deviceRef.get();
            if (device == null) return "ERROR " + (openErr.get() == null ? "打开相机失败" : openErr.get());

            final CountDownLatch configured = new CountDownLatch(1);
            final CaptureRequest.Builder req =
                    device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(reader.getSurface());
            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            if (sensorOri != null) req.set(CaptureRequest.JPEG_ORIENTATION, sensorOri);
            device.createCaptureSession(Arrays.asList(reader.getSurface()),                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            try {
                                s.capture(req.build(), null, h);
                            } catch (Throwable ignore) { }
                            configured.countDown();
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            configured.countDown();
                        }
                    }, h);

            if (!configured.await(8, TimeUnit.SECONDS)) return "ERROR 建立拍照会话超时";
            if (!latch.await(12, TimeUnit.SECONDS)) return "ERROR 等照片超时（相机没出图）";
            byte[] jpeg = out.get();
            if (jpeg == null || jpeg.length < 1024) return "ERROR 照片是空的";

            File f = new File(dir(c), "cam-" + stamp() + ".jpg");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(jpeg);
            }
            return "{\"ok\":true,\"path\":\"" + f.getAbsolutePath() + "\",\"bytes\":" + f.length()
                    + ",\"width\":" + size.getWidth() + ",\"height\":" + size.getHeight()
                    + ",\"facing\":\"" + (facing == null ? "back" : facing) + "\"}";
        } catch (SecurityException se) {
            return "ERROR 相机权限被拒绝：" + se.getMessage();
        } catch (CameraAccessException e) {
            return "ERROR 访问相机失败：" + e.getMessage();
        } catch (Throwable t) {
            return "ERROR 拍照失败：" + t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            try { if (reader != null) reader.close(); } catch (Throwable ignore) { }
            try { CameraDevice d = deviceRef.getAndSet(null); if (d != null) d.close(); } catch (Throwable ignore) { }
            try { if (ht != null) ht.quitSafely(); } catch (Throwable ignore) { }
        }
    }

    private static final AtomicReference<CameraDevice> deviceRef = new AtomicReference<>();

    private static String pickCamera(CameraManager cm, String facing) throws CameraAccessException {
        boolean front = facing != null && ("front".equalsIgnoreCase(facing) || "user".equalsIgnoreCase(facing));
        int want = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        String first = null;
        for (String id : cm.getCameraIdList()) {
            if (first == null) first = id;
            Integer lens = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (lens != null && lens == want) return id;
        }
        return first;
    }

    private static Size pickJpegSize(Size[] sizes, int maxW) {
        if (sizes == null || sizes.length == 0) return null;
        // 默认按宽度从大到小挑一个 <= 2000 的，够看清又不至于 8MB 一张
        int cap = maxW > 0 ? maxW : 2000;
        List<Size> list = new ArrayList<>(Arrays.asList(sizes));
        java.util.Collections.sort(list, (a, b) -> Integer.compare(b.getWidth(), a.getWidth()));
        for (Size s : list) if (s.getWidth() <= cap) return s;
        return list.get(list.size() - 1);
    }

    // ── 录音 ────────────────────────────────────────────────────

    /** 单次开麦结果（支持多音频源与多采样率自动回退）。 */
    static final class OpenedMic {
        final AudioRecord rec;
        final int rate;
        final int source;
        final int bufShorts;
        OpenedMic(AudioRecord rec, int rate, int source, int bufShorts) {
            this.rec = rec;
            this.rate = rate;
            this.source = source;
            this.bufShorts = bufShorts;
        }
    }

    /**
     * 打开真实硬件麦克风（按 VOICE_RECOGNITION → MIC → DEFAULT，16kHz → 44.1kHz → 48kHz 自动回退）。
     * 供 {@link #recordMic}、交互式录音以及长按语音浮窗共用。
     */
    static OpenedMic openBestMic() {
        int[] sources = {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT
        };
        int[] rates = {16000, 44100, 48000};
        for (int rate : rates) {
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) continue;
            int bufBytes = Math.max(min * 4, 8192);
            for (int src : sources) {
                AudioRecord rec = null;
                try {
                    rec = new AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, bufBytes);
                    if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                        return new OpenedMic(rec, rate, src, Math.max(min / 2, 1024));
                    }
                } catch (Throwable ignore) { }
                if (rec != null) {
                    try { rec.release(); } catch (Throwable ignore) { }
                }
            }
        }
        return null;
    }

    /** 把任意采样率的单声道 PCM 线性重采样到 16kHz（语音识别标准输入）。 */
    static short[] resampleTo16k(short[] src, int len, int srcRate) {
        if (src == null || len <= 0) return new short[0];
        if (srcRate <= 0 || srcRate == 16000) {
            short[] out = new short[len];
            System.arraycopy(src, 0, out, 0, len);
            return out;
        }
        int outLen = Math.max(1, (int) Math.round(len * 16000.0 / srcRate));
        short[] out = new short[outLen];
        double ratio = (double) (len - 1) / Math.max(1, outLen - 1);
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int idx = (int) pos;
            double frac = pos - idx;
            short s0 = src[Math.min(idx, len - 1)];
            short s1 = src[Math.min(idx + 1, len - 1)];
            int v = (int) Math.round(s0 + (s1 - s0) * frac);
            if (v > 32767) v = 32767;
            if (v < -32768) v = -32768;
            out[i] = (short) v;
        }
        return out;
    }

    static double rmsDbOf(short[] buf, int n) {
        if (buf == null || n <= 0) return -90.0;
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            double v = buf[i];
            sum += v * v;
        }
        double rms = Math.sqrt(sum / n);
        if (rms < 1.0) return -90.0;
        return 20.0 * Math.log10(rms / 32768.0);
    }

    static int peakOf(short[] buf, int n) {
        int pk = 0;
        for (int i = 0; i < n; i++) {
            int a = Math.abs((int) buf[i]);
            if (a > pk) pk = a;
        }
        return pk;
    }

    /**
     * 录一段麦克风，写 16kHz 单声道 WAV，返回含真实音量峰值与静音诊断的 JSON。
     *
     * @param seconds 1~60
     */
    static String recordMic(Context c, int seconds) {
        if (!granted(c, Manifest.permission.RECORD_AUDIO)) {
            return "ERROR 还没有录音权限：去「手机控制 → 麦克风」授权一次";
        }
        if (seconds <= 0) seconds = 8;
        if (seconds > 60) seconds = 60;
        OpenedMic opened = openBestMic();
        if (opened == null) {
            return "ERROR 麦克风初始化失败（可能被别的应用占着或系统禁用）";
        }
        AudioRecord rec = opened.rec;
        final int nativeRate = opened.rate;
        try {
            long total = (long) nativeRate * seconds;
            short[] buf = new short[Math.max(opened.bufShorts, 2048)];
            ArrayList<short[]> chunks16k = new ArrayList<>();
            long t0 = System.currentTimeMillis();
            rec.startRecording();
            long gotNative = 0;
            long got16k = 0;
            int maxPeak = 0;
            double sumSq = 0.0;
            long deadline = t0 + seconds * 1000L + 1500L;
            while (gotNative < total && System.currentTimeMillis() < deadline) {
                int want = (int) Math.min(buf.length, total - gotNative);
                int n = rec.read(buf, 0, want);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) break;
                    continue;
                }
                int pk = peakOf(buf, n);
                if (pk > maxPeak) maxPeak = pk;
                for (int i = 0; i < n; i++) {
                    double v = buf[i];
                    sumSq += v * v;
                }
                short[] c16 = resampleTo16k(buf, n, nativeRate);
                chunks16k.add(c16);
                gotNative += n;
                got16k += c16.length;
            }
            long actualMs = Math.max(1L, System.currentTimeMillis() - t0);
            try { rec.stop(); } catch (Throwable ignore) { }
            if (got16k <= 0) return "ERROR 没录到数据（麦克风可能被占用或静音）";

            File f = new File(dir(c), "mic-" + stamp() + ".wav");
            writeWav(f, chunks16k, (int) got16k, 16000);
            double rms = Math.sqrt(sumSq / Math.max(1L, gotNative));
            double rmsDb = rms < 1.0 ? -90.0 : (20.0 * Math.log10(rms / 32768.0));
            boolean silent = maxPeak < 12;
            return "{\"ok\":true,\"path\":\"" + f.getAbsolutePath() + "\",\"seconds\":"
                    + seconds + ",\"actualMs\":" + actualMs + ",\"sampleRate\":16000"
                    + ",\"nativeRate\":" + nativeRate + ",\"samples\":" + got16k
                    + ",\"bytes\":" + f.length() + ",\"peak\":" + maxPeak
                    + ",\"rmsDb\":" + String.format(Locale.US, "%.1f", rmsDb)
                    + ",\"silent\":" + silent + "}";
        } catch (Throwable t) {
            return "ERROR 录音失败：" + t.getClass().getSimpleName() + ": " + t.getMessage();
        } finally {
            try { rec.release(); } catch (Throwable ignore) { }
        }
    }

    // ── 交互式开始/停止真实麦克风录音（供 PhoneBridge /mic?op=start|stop|status 与 WebView 桥共用） ──

    private static final Object LIVE_LOCK = new Object();
    private static volatile boolean sLiveRecording = false;
    private static volatile Thread sLiveThread;
    private static volatile AudioRecord sLiveRec;
    private static volatile long sLiveStartMs = 0L;
    private static volatile int sLivePeak = 0;
    private static volatile double sLiveLastDb = -90.0;
    private static volatile String sLiveLastResultJson = "";
    private static volatile File sLiveOutFile = null;

    static String startInteractiveMic(Context c, int maxSeconds) {
        if (!granted(c, Manifest.permission.RECORD_AUDIO)) {
            return "ERROR 还没有录音权限：去「手机控制 → 麦克风」授权一次";
        }
        synchronized (LIVE_LOCK) {
            if (sLiveRecording) {
                return "{\"ok\":true,\"recording\":true,\"elapsedMs\":"
                        + Math.max(0L, System.currentTimeMillis() - sLiveStartMs)
                        + ",\"peak\":" + sLivePeak + "}";
            }
            final int capSec = maxSeconds <= 0 ? 60 : Math.min(maxSeconds, 120);
            final OpenedMic opened = openBestMic();
            if (opened == null) {
                return "ERROR 麦克风初始化失败（可能被别的应用占用）";
            }
            final File outFile = new File(dir(c), "mic-" + stamp() + ".wav");
            sLiveRec = opened.rec;
            sLiveOutFile = outFile;
            sLivePeak = 0;
            sLiveLastDb = -90.0;
            sLiveLastResultJson = "";
            sLiveStartMs = System.currentTimeMillis();
            sLiveRecording = true;

            Thread th = new Thread(() -> {
                ArrayList<short[]> chunks16k = new ArrayList<>();
                long got16k = 0;
                long gotNative = 0;
                double sumSq = 0.0;
                int maxPeak = 0;
                long deadline = sLiveStartMs + capSec * 1000L;
                try {
                    short[] buf = new short[Math.max(opened.bufShorts, 2048)];
                    opened.rec.startRecording();
                    while (sLiveRecording && System.currentTimeMillis() < deadline) {
                        int n = opened.rec.read(buf, 0, buf.length);
                        if (n <= 0) {
                            if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) break;
                            continue;
                        }
                        int pk = peakOf(buf, n);
                        if (pk > maxPeak) maxPeak = pk;
                        sLivePeak = maxPeak;
                        sLiveLastDb = rmsDbOf(buf, n);
                        for (int i = 0; i < n; i++) {
                            double v = buf[i];
                            sumSq += v * v;
                        }
                        short[] c16 = resampleTo16k(buf, n, opened.rate);
                        chunks16k.add(c16);
                        gotNative += n;
                        got16k += c16.length;
                    }
                    try { opened.rec.stop(); } catch (Throwable ignore) { }
                    long actualMs = Math.max(1L, System.currentTimeMillis() - sLiveStartMs);
                    if (got16k > 0) {
                        writeWav(outFile, chunks16k, (int) got16k, 16000);
                        double rms = Math.sqrt(sumSq / Math.max(1L, gotNative));
                        double rmsDb = rms < 1.0 ? -90.0 : (20.0 * Math.log10(rms / 32768.0));
                        sLiveLastResultJson = "{\"ok\":true,\"recording\":false,\"path\":\""
                                + outFile.getAbsolutePath() + "\",\"actualMs\":" + actualMs
                                + ",\"sampleRate\":16000,\"samples\":" + got16k
                                + ",\"bytes\":" + outFile.length() + ",\"peak\":" + maxPeak
                                + ",\"rmsDb\":" + String.format(Locale.US, "%.1f", rmsDb)
                                + ",\"silent\":" + (maxPeak < 12) + "}";
                    } else {
                        sLiveLastResultJson = "{\"ok\":false,\"recording\":false,\"error\":\"未采集到有效音频\"}";
                    }
                } catch (Throwable t) {
                    sLiveLastResultJson = "{\"ok\":false,\"recording\":false,\"error\":\""
                            + t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
                } finally {
                    sLiveRecording = false;
                    try { opened.rec.release(); } catch (Throwable ignore) { }
                    synchronized (LIVE_LOCK) {
                        if (sLiveRec == opened.rec) sLiveRec = null;
                    }
                }
            }, "dsh-mic-live");
            th.setDaemon(true);
            sLiveThread = th;
            th.start();
            return "{\"ok\":true,\"recording\":true,\"path\":\"" + outFile.getAbsolutePath()
                    + "\",\"maxSeconds\":" + capSec + ",\"nativeRate\":" + opened.rate + "}";
        }
    }

    static String stopInteractiveMic() {
        Thread th;
        synchronized (LIVE_LOCK) {
            sLiveRecording = false;
            try { if (sLiveRec != null) sLiveRec.stop(); } catch (Throwable ignore) { }
            th = sLiveThread;
        }
        if (th != null) {
            try { th.join(2500L); } catch (InterruptedException ignore) { }
        }
        String res = sLiveLastResultJson;
        if (res == null || res.isEmpty()) {
            return "{\"ok\":false,\"recording\":false,\"error\":\"当前没有进行中的录音\"}";
        }
        return res;
    }

    static String interactiveMicStatus() {
        boolean rec = sLiveRecording;
        long elapsed = rec ? Math.max(0L, System.currentTimeMillis() - sLiveStartMs) : 0L;
        String path = sLiveOutFile == null ? "" : sLiveOutFile.getAbsolutePath();
        return "{\"ok\":true,\"recording\":" + rec + ",\"elapsedMs\":" + elapsed
                + ",\"peak\":" + sLivePeak
                + ",\"rmsDb\":" + String.format(Locale.US, "%.1f", sLiveLastDb)
                + ",\"path\":\"" + path + "\"}";
    }

    static void writeWav(File f, List<short[]> chunks, int samples, int rate) throws Exception {
        try (FileOutputStream os = new FileOutputStream(f)) {
            int dataLen = samples * 2;
            byte[] h = new byte[44];
            h[0] = 'R'; h[1] = 'I'; h[2] = 'F'; h[3] = 'F';
            putInt(h, 4, 36 + dataLen);
            h[8] = 'W'; h[9] = 'A'; h[10] = 'V'; h[11] = 'E';
            h[12] = 'f'; h[13] = 'm'; h[14] = 't'; h[15] = ' ';
            putInt(h, 16, 16);
            putShort(h, 20, (short) 1);
            putShort(h, 22, (short) 1);
            putInt(h, 24, rate);
            putInt(h, 28, rate * 2);
            putShort(h, 32, (short) 2);
            putShort(h, 34, (short) 16);
            h[36] = 'd'; h[37] = 'a'; h[38] = 't'; h[39] = 'a';
            putInt(h, 40, dataLen);
            os.write(h);
            byte[] b = new byte[2 * 1024];
            for (short[] c : chunks) {
                int i = 0;
                while (i < c.length) {
                    int n = 0;
                    while (i < c.length && n < b.length - 1) {
                        short v = c[i++];
                        b[n++] = (byte) (v & 0xFF);
                        b[n++] = (byte) ((v >> 8) & 0xFF);
                    }
                    os.write(b, 0, n);
                }
            }
        }
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void putShort(byte[] b, int off, short v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
    }
}
