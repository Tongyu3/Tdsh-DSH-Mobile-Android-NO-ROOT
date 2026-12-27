package com.dshmobile.probe;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

/** Local Sign in with ChatGPT client. Browser sign-in, no WebView or shared credential files. */
final class ChatGptLogin {
    private static final String ISSUER = "https://auth.openai.com";
    private static final String RESOURCE = "https://api.openai.com/v1";
    private static final String TOKEN = ISSUER + "/api/accounts/oauth/token";
    private static final String REGISTER = "dynamic_agent_client";
    private static final String PLAN = "chatgpt.tokens.use.direct";
    private static final String ALIAS = "tdsh.chatgpt.v1";
    private static final int B64 = Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING;
    private static final Object DISK = new Object();
    // The UI and DSH service run in one Android process. Serialize rotating refreshes.
    private static final Object RENEW = new Object();
    private static final AtomicReference<Attempt> PENDING = new AtomicReference<>();
    private static volatile boolean leaving;
    private static final SecureRandom RANDOM = new SecureRandom();

    private ChatGptLogin() {}

    static boolean connected(Context c) { return !accountLabel(c).isEmpty(); }

    private static volatile String[] current;
    private static final String[] SIGNED_OUT = {"", ""};

    static String accountLabel(Context c) { return state(c)[0]; }
    static String registrationId(Context c) { return state(c)[1]; }

    private static String[] state(Context c) {
        if (leaving) return SIGNED_OUT;
        String[] cached = current;
        if (cached != null) return cached;
        synchronized (DISK) {
            if (leaving) return SIGNED_OUT;
            try {
                current = metadata(read(c));
                return current;
            } catch (Exception ignored) { /* missing or inaccessible vault */ }
            return SIGNED_OUT;
        }
    }

    private static String[] metadata(JSONObject vault) throws Exception {
        int active = vault.optInt("active", -1);
        JSONObject account = vault.getJSONArray("accounts").optJSONObject(active);
        if (account == null || !account.has("refresh")) return SIGNED_OUT;
        return new String[]{label(account, active), required(account, "slot")};
    }

    private static String label(JSONObject info, int i) {
        return info.optString("email", "ChatGPT") + " · #" + (i + 1);
    }

    static void login(Activity a, Consumer<String> done) {
        Attempt attempt = new Attempt(a, done);
        if (leaving || !PENDING.compareAndSet(null, attempt)) {
            done.accept("已有登录或退出操作，请稍后再试。");
            return;
        }
        attempt.start(-2);
    }

    static void cancel() {
        Attempt old;
        synchronized (DISK) { old = PENDING.getAndSet(null); }
        if (old != null) {
            old.close();
            old.dispatch("已取消登录");
        }
    }

    private static final class Attempt {
        final Activity activity;
        final Context app;
        final Consumer<String> done;
        volatile ServerSocket server;
        volatile android.app.AlertDialog picker;
        Attempt(Activity a, Consumer<String> callback) {
            activity = a;
            app = a.getApplicationContext();
            done = callback;
        }
        void close() {
            ServerSocket listener = server;
            if (listener != null) try { listener.close(); } catch (IOException ignored) { }
        }
        void dispatch(String result) {
            activity.runOnUiThread(() -> {
                if (picker != null && picker.isShowing()) picker.dismiss();
                if (!activity.isDestroyed() && !activity.isFinishing()) done.accept(result);
            });
        }
        void finish(String result) {
            close();
            if (PENDING.compareAndSet(this, null)) dispatch(result);
        }
        void check() throws IOException {
            if (PENDING.get() != this || leaving) throw new IOException();
        }
        void start(int selection) {
            new Thread(() -> {
                try {
                    JSONObject vault;
                    synchronized (DISK) {
                        check();
                        vault = read(app);
                        if (!vault.has("host")) {
                            vault.put("host", "urn:uuid:" + UUID.randomUUID());
                            write(app, vault);
                        }
                    }
                    JSONArray accounts = vault.getJSONArray("accounts");
                    if (selection == -2 && accounts.length() > 0) {
                        String[] items = new String[accounts.length() + 1];
                        for (int i = 0; i < accounts.length(); i++) {
                            items[i] = label(accounts.getJSONObject(i), i)
                                    + (vault.optInt("active", -1) == i ? "（当前）" : "");
                        }
                        items[items.length - 1] = "添加其他账号或工作区";
                        activity.runOnUiThread(() -> {
                            if (PENDING.get() != this) return;
                            if (activity.isFinishing() || activity.isDestroyed()) { finish("已取消登录"); return; }
                            picker = Panels.alert(activity).setTitle("选择 ChatGPT 账号")
                                    .setItems(items, (d, i) -> start(i == items.length - 1 ? -1 : i))
                                    .setOnCancelListener(d -> finish("已取消登录")).show();
                        });
                        return;
                    }
                    authorize(vault, selection);
                    finish("OK");
                } catch (Denied e) {
                    finish("未获得 ChatGPT 套餐授权，请在浏览器确认所选账号和权限。");
                } catch (SocketTimeoutException e) {
                    finish("登录超时，请重新授权。");
                } catch (Exception e) {
                    finish("无法完成 ChatGPT 登录，请检查网络、系统时间与账号权限后重试。");
                }
            }, "tdsh-account-login").start();
        }
        void authorize(JSONObject vault, int selection) throws Exception {
            JSONObject existing = selection >= 0 ? vault.getJSONArray("accounts").getJSONObject(selection) : null;
            String client = existing == null ? REGISTER : required(existing, "client");
            String state = random(), nonce = random(), verifier = random();
            String redirect;
            Map<String,String> params;
            try (ServerSocket listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
                server = listener;
                check();
                redirect = "http://127.0.0.1:" + listener.getLocalPort() + "/auth/callback";
                String query = form("client_id", client, "ext_agent_host_id", required(vault, "host"),
                        "response_type", "code", "redirect_uri", redirect, "resource", RESOURCE,
                        "scope", "openid profile email offline_access resource.invoke " + PLAN,
                        "nonce", nonce, "state", state, "code_challenge_method", "S256",
                        "code_challenge", challenge(verifier));
                if (existing == null) query += "&" + form("agent_name_hint", "Tdsh");
                // Do not pass tokens or account details through an Android intent.
                Uri url = Uri.parse(ISSUER + "/api/accounts/authorize?" + query);
                activity.runOnUiThread(() -> {
                    if (PENDING.get() != this) return;
                    if (activity.isFinishing() || activity.isDestroyed()) { finish("已取消登录"); return; }
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (RuntimeException e) { finish("请安装可用的系统浏览器。"); }
                });
                params = callback(listener, state);
            }
            check();
            String issued = issuedClient(client, params.get("client_id"));
            JSONObject tokens = request(TOKEN, form("grant_type", "authorization_code", "client_id", issued,
                    "code", params.get("code"), "code_verifier", verifier, "redirect_uri", redirect, "resource", RESOURCE));
            check();
            JSONObject id = identity(required(tokens, "id_token"), issued, nonce,
                    request(ISSUER + "/.well-known/jwks.json", null).getJSONArray("keys"));
            JSONObject account = new JSONObject().put("client", issued).put("sub", required(id, "sub"))
                    .put("slot", existing == null ? UUID.randomUUID().toString() : required(existing, "slot"))
                    .put("email", id.optString("email", "ChatGPT"));
            applyTokens(account, tokens);
            synchronized (RENEW) {
                synchronized (DISK) {
                    check();
                    JSONObject current = read(app);
                    JSONArray accounts = current.getJSONArray("accounts");
                    int index = selection < 0 ? accounts.length() : selection;
                    for (int i = 0; i < accounts.length(); i++) {
                        JSONObject old = accounts.getJSONObject(i);
                        if (required(old, "client").equals(issued)) {
                            if (selection != i || !required(old, "sub").equals(required(id, "sub"))) {
                                throw new IOException();
                            }
                        } else if (i == selection) throw new IOException();
                    }
                    accounts.put(index, account);
                    current.put("active", index);
                    write(app, current, true);
                }
            }
        }
    }

    private static String issuedClient(String client, String supplied) throws IOException {
        if (!REGISTER.equals(client)) {
            if (supplied != null && !client.equals(supplied)) throw new IOException();
            return client;
        }
        if (supplied == null || !supplied.matches("[a-zA-Z0-9._-]{1,300}") || REGISTER.equals(supplied)) {
            throw new IOException();
        }
        return supplied;
    }

    private static String random() {
        byte[] data = new byte[32];
        RANDOM.nextBytes(data);
        return Base64.encodeToString(data, B64);
    }
    private static String challenge(String verifier) throws GeneralSecurityException {
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)), B64);
    }
    private static String form(String... pairs) throws IOException {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (i > 0) out.append('&');
            out.append(pairs[i]).append('=').append(URLEncoder.encode(pairs[i + 1], "UTF-8"));
        }
        return out.toString();
    }

    private static Map<String,String> parseCallback(String target, String state) throws IOException {
        if (!target.startsWith("/auth/callback?")) return null;
        Map<String,String> params = new HashMap<>();
        for (String kv : target.substring(target.indexOf('?') + 1).split("&")) {
            int eq = kv.indexOf('=');
            if (eq <= 0 || params.put(URLDecoder.decode(kv.substring(0, eq), "UTF-8"),
                    URLDecoder.decode(kv.substring(eq + 1), "UTF-8")) != null) return null;
        }
        if (!state.equals(params.get("state"))) return null;
        if (params.containsKey("error")) throw new Denied();
        return params.containsKey("code") && !params.get("code").trim().isEmpty() ? params : null;
    }

    private static Map<String,String> callback(ServerSocket listener, String state) throws IOException {
        long deadline = android.os.SystemClock.elapsedRealtime() + 180_000L;
        for (;;) {
            long left = deadline - android.os.SystemClock.elapsedRealtime();
            if (left < 1L) throw new SocketTimeoutException();
            listener.setSoTimeout((int) left);
            try (Socket s = listener.accept()) {
                s.setSoTimeout(2000);
                InputStream input = new BufferedInputStream(s.getInputStream());
                StringBuilder line = new StringBuilder();
                String path = null;
                boolean host = false;
                for (int count = 0; count < 32768; count++) {
                    if (android.os.SystemClock.elapsedRealtime() >= deadline || listener.isClosed()) throw new IOException();
                    int b = input.read();
                    if (b == -1) break;
                    if (b == '\r') continue;
                    if (b != '\n') { line.append((char) b); continue; }
                    if (line.length() == 0) break;
                    String header = line.toString();
                    if (path == null) {
                        String[] first = header.split(" ");
                        if (first.length != 3 || !"GET".equals(first[0])) break;
                        path = first[1];
                    } else if (header.equalsIgnoreCase("Host: 127.0.0.1:" + listener.getLocalPort())) host = true;
                    line.setLength(0);
                }
                Map<String,String> p = host && path != null ? parseCallback(path, state) : null;
                String response = (p == null ? "HTTP/1.1 400 Bad Request" : "HTTP/1.1 200 OK")
                        + "\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer"
                        + "\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n"
                        + (p == null ? "请重新登录。" : "已收到授权回复。请返回 Tdsh 查看结果。");
                try { s.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8)); }
                catch (IOException ignored) { /* A browser may have closed the tab already. */ }
                if (p != null) return p;
            } catch (Denied e) { throw e; }
            catch (IOException | IllegalArgumentException e) {
                if (listener.isClosed()) throw new IOException();
            }
        }
    }

    private static String required(JSONObject object, String key) throws IOException {
        Object value = object.opt(key);
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) throw new IOException();
        return (String) value;
    }

    private static JSONObject jsonSegment(String data) throws Exception {
        return new JSONObject(new String(Base64.decode(data, B64), StandardCharsets.UTF_8));
    }

    private static boolean contains(JSONArray array, String item) {
        if (array != null) for (int i = 0; i < array.length(); i++) if (item.equals(array.opt(i))) return true;
        return false;
    }

    private static JSONObject identity(String jwt, String client, String nonce, JSONArray jwks) throws Exception {
        if (jwt.length() > 65536) throw new IOException();
        String[] parts = jwt.split("\\.", -1);
        if (parts.length != 3) throw new IOException();
        JSONObject header = jsonSegment(parts[0]);
        String kid = required(header, "kid");
        if (!"RS256".equals(header.opt("alg")) || header.has("crit")) throw new IOException();
        JSONObject key = null;
        for (int i = 0; i < jwks.length(); i++) {
            JSONObject k = jwks.getJSONObject(i);
            if (kid.equals(k.opt("kid"))) {
                if (key != null) throw new IOException();
                key = k;
            }
        }
        if (key == null || !"RSA".equals(key.opt("kty")) || !"RS256".equals(key.optString("alg", "RS256"))
                || !"sig".equals(key.optString("use", "sig"))
                || (key.has("key_ops") && !contains(key.optJSONArray("key_ops"), "verify"))) throw new IOException();
        BigInteger n = new BigInteger(1, Base64.decode(required(key, "n"), B64));
        BigInteger e = new BigInteger(1, Base64.decode(required(key, "e"), B64));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e)));
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        if (!verifier.verify(Base64.decode(parts[2], B64))) throw new IOException();
        JSONObject claims = jsonSegment(parts[1]);
        JSONArray aud = claims.optJSONArray("aud");
        long now = System.currentTimeMillis() / 1000L;
        if (!ISSUER.equals(claims.opt("iss")) || !nonce.equals(claims.opt("nonce"))
                || !(client.equals(claims.opt("aud")) || contains(aud, client))
                || ((claims.has("azp") || (aud != null && aud.length() > 1)) && !client.equals(claims.opt("azp")))
                || !(claims.opt("exp") instanceof Number) || !(claims.opt("iat") instanceof Number)
                || claims.getLong("exp") <= now || claims.getLong("iat") > now + 5
                || claims.optLong("nbf", 0) > now + 5) throw new IOException();
        required(claims, "sub");
        return claims;
    }

    private static void applyTokens(JSONObject account, JSONObject tokens) throws Exception {
        String scopes = required(tokens, "scope");
        List<String> granted = Arrays.asList(scopes.trim().split("\\s+"));
        if (!granted.contains(PLAN) || !granted.contains("resource.invoke")) throw new Denied();
        long lifetime = tokens.getLong("expires_in");
        if (lifetime < 1 || lifetime > 86400 || !"Bearer".equalsIgnoreCase(required(tokens, "token_type"))) {
            throw new IOException();
        }
        account.put("access", required(tokens, "access_token"))
                .put("refresh", required(tokens, "refresh_token")).put("scope", scopes)
                .put("expires", System.currentTimeMillis() + lifetime * 1000L);
    }

    static String accessToken(Context c) throws Exception {
        try {
            synchronized (RENEW) {
                JSONObject vault;
                synchronized (DISK) {
                    if (leaving) throw new IOException();
                    vault = read(c);
                }
                JSONObject a = vault.getJSONArray("accounts").getJSONObject(vault.getInt("active"));
                if (a.getLong("expires") < System.currentTimeMillis() + 90000L) {
                    try {
                        JSONObject response = request(TOKEN, form("grant_type", "refresh_token",
                                "refresh_token", required(a, "refresh"), "client_id", required(a, "client"),
                                "resource", RESOURCE));
                        applyTokens(a, response);
                    } catch (Denied denied) {
                        clear(a);
                        vault.remove("active");
                        throw denied;
                    } finally {
                        synchronized (DISK) { write(c, vault); }
                    }
                }
                if (leaving) throw new IOException();
                return required(a, "access");
            }
        } catch (Exception e) {
            throw new IOException("请检查网络或重新登录 ChatGPT。");
        }
    }

    private static void clear(JSONObject a) {
        for (String key : new String[]{"access", "refresh", "scope", "expires"}) a.remove(key);
    }

    static void logout(Context c) { logoutConfirmed(c); }

    static boolean logoutConfirmed(Context c) {
        leaving = true;
        cancel();
        ChatGptBridge.pause();
        synchronized (RENEW) {
            try {
                JSONObject vault;
                synchronized (DISK) { vault = read(c); }
                JSONObject a = vault.getJSONArray("accounts").optJSONObject(vault.optInt("active", -1));
                if (a == null) return true;
                boolean confirmed = false;
                for (int i = 0; i < 2; i++) {
                    try {
                        JSONObject doc = request(ISSUER + "/.well-known/openid-configuration", null);
                        if (!ISSUER.equals(doc.optString("issuer"))) break;
                        request(required(doc, "revocation_endpoint"),
                                form("token", required(a, "refresh"), "token_type_hint", "refresh_token",
                                        "client_id", required(a, "client")));
                        confirmed = true;
                        break;
                    } catch (Denied e) { break; }
                    catch (Exception failure) {
                        if (i == 0) android.os.SystemClock.sleep(500L);
                    }
                }
                clear(a);
                vault.remove("active");
                synchronized (DISK) { write(c, vault); }
                return confirmed;
            } catch (Exception e) {
                return false;
            } finally {
                leaving = false;
            }
        }
    }

    private static final class Denied extends IOException { }

    private static JSONObject request(String url, String form) throws Exception {
        URL target = new URL(url);
        if (!"https".equals(target.getProtocol()) || !"auth.openai.com".equals(target.getHost())
                || target.getPort() != -1 || target.getUserInfo() != null) throw new IOException();
        HttpsURLConnection conn = (HttpsURLConnection) target.openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            if (form != null) {
                byte[] data = form.getBytes(StandardCharsets.UTF_8);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(data.length);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            }
            int status = conn.getResponseCode();
            if (status == 400 || status == 401 || status == 403) throw new Denied();
            if (status != 200) throw new IOException();
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] data = new byte[8192];
                int read;
                while ((read = in.read(data)) != -1) {
                    if (body.size() + read > 1024 * 1024) throw new IOException();
                    body.write(data, 0, read);
                }
                return body.size() == 0 ? new JSONObject() : new JSONObject(body.toString("UTF-8"));
            }
        } finally { conn.disconnect(); }
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        if (!create) throw new IOException();
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getNoBackupFilesDir(), "tdsh-account.bin"));
    }

    private static JSONObject read(Context c) throws Exception {
        byte[] encoded;
        AtomicFile file = file(c);
        try {
            encoded = file.readFully();
        } catch (FileNotFoundException e) {
            if (file.getBaseFile().exists()) throw e;
            return new JSONObject().put("accounts", new JSONArray());
        }
        if (encoded.length < 28) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, encoded, 0, 12));
        return new JSONObject(new String(cipher.doFinal(encoded, 12, encoded.length - 12), StandardCharsets.UTF_8));
    }

    private static void write(Context c, JSONObject vault) throws Exception {
        write(c, vault, false);
    }

    private static void write(Context c, JSONObject vault, boolean switching) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] protectedBytes = cipher.doFinal(vault.toString().getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IOException();
        AtomicFile file = file(c);
        FileOutputStream os = file.startWrite();
        try {
            os.write(iv);
            os.write(protectedBytes);
            synchronized (ChatGptBridge.class) {
                if (switching) ChatGptBridge.pause();
                file.finishWrite(os);
                current = metadata(vault);
            }
        } catch (IOException e) {
            file.failWrite(os);
            throw e;
        }
    }
}
