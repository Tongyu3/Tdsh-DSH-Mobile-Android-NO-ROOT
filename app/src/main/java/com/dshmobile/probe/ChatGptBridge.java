package com.dshmobile.probe;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Single-purpose loopback adapter for the signed-in user's Responses calls.
 * DSH only gets a process-local capability. OAuth credentials remain in Android.
 */
final class ChatGptBridge {
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private static final int MAX_EVENT = 4 * 1024 * 1024;
    private static final String ENDPOINT = "https://api.openai.com/v1/responses";
    private static final String HEADERS = "Connection: close\r\nCache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\nX-Should-Retry: false\r\n";
    private static ChatGptBridge instance;

    static int port() { return BuildConfig.IS_SU_EDITION ? 34188 : 34180; }

    private static final class Grant {
        final String secret;
        final Set<String> models;
        Grant(Set<String> selected) {
            models = new HashSet<>(selected);
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) {
                hex.append(Character.forDigit((b & 255) >>> 4, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            secret = hex.toString();
        }
    }

    static synchronized String start(Context context, Set<String> selectedModels) throws IOException {
        pause();
        if (selectedModels == null || selectedModels.isEmpty()) throw new IOException("未选择 ChatGPT 模型");
        if (instance == null || instance.listener.isClosed()) {
            stop();
            instance = new ChatGptBridge(context.getApplicationContext());
            new Thread(instance::listen, "tdsh-chatgpt-local").start();
        }
        Grant next = new Grant(selectedModels);
        instance.grant = next;
        return next.secret;
    }

    /** Leave the address reserved while an old DSH process might still send requests. */
    static synchronized void pause() {
        if (instance == null) return;
        instance.grant = null;
        for (Call call : instance.active) call.close();
    }

    static synchronized void stop() {
        if (instance == null) return;
        pause();
        quietClose(instance.listener);
        instance.workers.shutdownNow();
        instance.timer.shutdownNow();
        instance = null;
    }

    private final java.lang.ref.WeakReference<Context> application;
    private final ServerSocket listener;
    private final Set<Call> active = new HashSet<>();
    private volatile Grant grant;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 3, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), job -> new Thread(job, "tdsh-chatgpt-request"));
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
            job -> new Thread(job, "tdsh-chatgpt-timeout"));

    private ChatGptBridge(Context app) throws IOException {
        application = new java.lang.ref.WeakReference<>(app);
        timer.setRemoveOnCancelPolicy(true);
        listener = new ServerSocket();
        try {
            listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port()), 8);
        } catch (IOException e) {
            quietClose(listener);
            throw e;
        }
    }

    private static void quietClose(Closeable item) {
        try { item.close(); } catch (IOException ignored) { }
    }

    private void listen() {
        try {
            while (!listener.isClosed()) {
                Socket socket = listener.accept();
                Call call = new Call(socket, grant);
                synchronized (ChatGptBridge.class) {
                    if (listener.isClosed()) { quietClose(socket); return; }
                    active.add(call);
                    try {
                        workers.execute(call);
                    } catch (java.util.concurrent.RejectedExecutionException busy) {
                        active.remove(call);
                        quietClose(socket);
                    }
                }
            }
        } catch (IOException stopped) {
            quietClose(listener);
        }
    }

    private final class Call implements Runnable {
        final Socket socket;
        final Grant expected;
        volatile HttpURLConnection upstream;
        boolean streaming;

        Call(Socket socket, Grant expected) {
            this.socket = socket;
            this.expected = expected;
        }

        void close() {
            quietClose(socket);
            HttpURLConnection conn = upstream;
            if (conn != null) conn.disconnect();
        }

        boolean current() {
            return expected != null && expected == grant && !socket.isClosed();
        }

        @Override public void run() {
            ScheduledFuture<?> deadline = null;
            try {
                socket.setSoTimeout(12000);
                deadline = timer.schedule(this::close, 20, TimeUnit.SECONDS);
                OutputStream out = socket.getOutputStream();
                if (!current()) { error(out, 403, "not_connected"); return; }
                byte[] payload;
                try {
                    payload = readRequest(new BufferedInputStream(socket.getInputStream()), expected);
                } catch (Exception | StackOverflowError malformed) {
                    error(out, 400, "invalid_request");
                    return;
                }
                if (payload == null) { error(out, 403, "not_authorized"); return; }
                if (!current()) return;
                deadline.cancel(false);
                deadline = timer.schedule(this::close, 10, TimeUnit.MINUTES);
                String token;
                try {
                    Context app = application.get();
                    if (app == null) throw new IOException("application unavailable");
                    token = ChatGptLogin.accessToken(app);
                } catch (Exception unavailable) {
                    error(out, 401, "login_required");
                    return;
                }
                if (!current()) return;
                HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
                upstream = conn;
                if (!current()) return;
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(120000);
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Authorization", "Bearer " + token);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "text/event-stream");
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream body = conn.getOutputStream()) {
                    if (!current()) return;
                    body.write(payload);
                }
                int status = conn.getResponseCode();
                if (!current()) return;
                if (status != 200) {
                    if (status == 401 || status == 403) error(out, status, "authorization_required");
                    else if (status == 429) error(out, status, "usage_limit");
                    else error(out, 400, "request_rejected");
                    return;
                }
                String type = conn.getContentType();
                if (type == null || !"text/event-stream".equalsIgnoreCase(type.split(";")[0].trim())) {
                    error(out, 400, "unexpected_response");
                    return;
                }
                try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
                    streaming = true;
                    send(out, "HTTP/1.1 200 OK\r\n" + HEADERS + "Content-Type: text/event-stream\r\n\r\n");
                    relay(in, out, token);
                }
            } catch (Exception | StackOverflowError interrupted) {
                if (current()) {
                    try {
                        OutputStream out = socket.getOutputStream();
                        if (streaming) streamError(out, "stream_interrupted");
                        else error(out, 400, "connection_failed");
                    } catch (IOException ignored) { }
                }
            } finally {
                if (deadline != null) deadline.cancel(false);
                synchronized (ChatGptBridge.class) { active.remove(this); }
                close();
            }
        }

        // Forward only complete JSON events. Do not treat EOF or [DONE] as success.
        private void relay(InputStream in, OutputStream out, String token) throws Exception {
            StringBuilder event = new StringBuilder();
            while (current()) {
                String line = line(in, MAX_EVENT);
                if (line == null) break;
                if (line.startsWith("data:")) {
                    if (event.length() + line.length() > MAX_EVENT) throw new IOException();
                    if (event.length() != 0) event.append('\n');
                    event.append(line.substring(5).trim());
                }
                if (!line.isEmpty() || event.length() == 0) continue;
                String data = event.toString();
                event.setLength(0);
                if ("[DONE]".equals(data)) break;
                JSONObject json = new JSONObject(data);
                String type = json.optString("type");
                if ("error".equals(type) || "response.failed".equals(type)
                        || "response.incomplete".equals(type) || "response.cancelled".equals(type)) {
                    streamError(out, "response.incomplete".equals(type) ? "response_incomplete" : "response_failed");
                    return;
                }
                if (!type.matches("response\\.[A-Za-z0-9_.-]+")) continue;
                if (data.contains(token) || data.contains(expected.secret)) throw new IOException();
                if (!current()) return;
                send(out, "event: " + type + "\ndata: " + data.replace("\n", "\ndata: ") + "\n\n");
                if ("response.completed".equals(type)) return;
            }
            if (current()) streamError(out, "stream_interrupted");
        }
    }

    private static byte[] readRequest(InputStream in, Grant grant) throws Exception {
        if (!"POST /v1/responses HTTP/1.1".equals(line(in, 256))) return null;
        Map<String, String> fields = new HashMap<>();
        int total = 0;
        while (true) {
            String header = line(in, 8192);
            if (header == null || (total += header.length()) > 16384) throw new IOException();
            if (header.isEmpty()) break;
            int colon = header.indexOf(':');
            if (colon < 1 || fields.size() >= 64) throw new IOException();
            String name = header.substring(0, colon).toLowerCase(Locale.ROOT);
            if (!name.matches("[a-z0-9_-]+") ||
                    fields.put(name, header.substring(colon + 1).trim()) != null) throw new IOException();
        }
        if (!("127.0.0.1:" + port()).equals(fields.get("host")) || fields.containsKey("origin")
                || fields.containsKey("referer") || fields.containsKey("transfer-encoding")
                || fields.containsKey("content-encoding") || fields.containsKey("expect")) return null;
        String auth = fields.get("authorization");
        if (auth == null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + grant.secret).getBytes(StandardCharsets.UTF_8))) return null;
        String type = fields.get("content-type");
        if (type == null || !"application/json".equalsIgnoreCase(type.split(";")[0].trim())) return null;
        int size = Integer.parseInt(fields.get("content-length"));
        if (size < 2 || size > MAX_BODY) throw new IOException();
        byte[] body = new byte[size];
        for (int off = 0; off < size;) {
            int n = in.read(body, off, size - off);
            if (n <= 0) throw new IOException();
            off += n;
        }
        JSONObject request = new JSONObject(new String(body, StandardCharsets.UTF_8));
        if (!grant.models.contains(request.optString("model")) || !request.has("input")) return null;
        request.put("stream", true);
        request.put("store", false);
        request.remove("background");
        String clean = request.toString();
        if (clean == null || clean.contains(grant.secret)) return null;
        return clean.getBytes(StandardCharsets.UTF_8);
    }

    private static String line(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            if (c != '\r') bytes.write(c);
            if (bytes.size() > limit) throw new IOException();
        }
        return null;
    }

    private static void send(OutputStream out, String data) throws IOException {
        out.write(data.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void error(OutputStream out, int status, String code) throws IOException {
        send(out, "HTTP/1.1 " + status + " Request rejected\r\n" + HEADERS
                + "Content-Type: application/json\r\n\r\n{\"error\":{\"code\":\"" + code
                + "\",\"message\":\"ChatGPT: " + code + "\"}}");
    }

    private static void streamError(OutputStream out, String code) throws IOException {
        send(out, "event: error\ndata: {\"type\":\"error\",\"code\":\"" + code
                + "\",\"message\":\"ChatGPT: " + code + "\"}\n\n");
    }
}
