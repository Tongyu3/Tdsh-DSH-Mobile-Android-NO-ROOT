package com.dshmobile.probe;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Local-plan UI. Account tokens never enter the profile or the Node process. */
final class ChatGptPlan {
    private static final String USAGE = "https://chatgpt.com/settings/usage";
    private final Activity activity;
    private final Runnable refresh;
    private boolean busy;
    private boolean signing;
    private boolean disposed;

    ChatGptPlan(Activity activity, Runnable refresh) {
        this.activity = activity;
        this.refresh = refresh;
    }

    private static Relay.Route route(Context c) {
        for (Relay.Route r : Providers.load(c)) if (Relay.isPlan(r)) return r;
        return null;
    }

    // Only DSH Web gets a fresh local capability. Do not inject into terminal,
    // plugin management, generic ExecHost processes or persistent settings.
    static boolean prepare(Context c, List<String> extra) {
        Relay.Route r = route(c);
        if (r == null) return true;
        String name = Relay.envNameOf(Relay.PLAN_ID) + "=";
        for (int i = extra.size() - 1; i >= 0; i--) {
            if (extra.get(i).startsWith(name)) extra.remove(i);
        }
        try {
            if (!r.registration.equals(ChatGptLogin.registrationId(c))
                    || !Relay.API_OPENAI_RESP.equals(r.api) || r.retryMax != 0
                    || !r.baseUrl.equals(Relay.chatGptPlan(ChatGptBridge.port(), r.registration).baseUrl)) {
                return false;
            }
            Set<String> models = new LinkedHashSet<>();
            for (Relay.Model model : r.models) models.add(model.id);
            String local = ChatGptBridge.start(c, models);
            if (!r.registration.equals(ChatGptLogin.registrationId(c))) {
                ChatGptBridge.pause();
                return false;
            }
            extra.add(name + local);
            return true;
        } catch (Exception e) {
            ChatGptBridge.pause();
            return false;
        }
    }

    void dispose() {
        disposed = true;
        if (signing) ChatGptLogin.cancel();
    }

    private boolean alive() {
        return !disposed && !activity.isDestroyed() && !activity.isFinishing();
    }

    private void notice(String text) {
        if (alive()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    View card() {
        boolean connected = ChatGptLogin.connected(activity);
        String label = connected ? ChatGptLogin.accountLabel(activity) : "";
        Relay.Route r = route(activity);
        boolean selected = connected && r != null && r.registration.equals(ChatGptLogin.registrationId(activity));
        String desc = connected
                ? label + (selected ? "\n已配置 " + r.models.size() + " 个模型，重启 DSH 后可在对话中选择。" : "\n请选择此账号可使用的模型。")
                : "用系统浏览器授权。选择 ChatGPT 套餐模型后，符合条件的请求使用套餐额度或点数。";
        LinearLayout box = Ui.card(activity, "ChatGPT 套餐 · 实验", desc);
        if (busy) {
            box.addView(Ui.status(activity, signing ? "请在浏览器中完成授权，再回到 Tdsh。" : "正在更新账户和模型…", Ui.SUB));
            if (signing) box.addView(Ui.button(activity, "取消登录", false, v -> ChatGptLogin.cancel()));
            return box;
        }
        if (connected) {
            box.addView(Ui.button(activity, "选择 ChatGPT 模型", true, v -> catalog()));
            box.addView(Ui.pair(activity,
                    Ui.button(activity, "切换账号", false, v -> confirmSwitch()),
                    Ui.button(activity, "退出登录", false, v -> confirmLogout())));
        } else {
            box.addView(Ui.button(activity, "Continue with ChatGPT", true, v -> signIn()));
        }
        box.addView(Ui.row(activity, "管理用量", "在 ChatGPT 中查看额度与授权", v -> {
            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(USAGE))); }
            catch (RuntimeException e) { notice("无法打开浏览器，请在 ChatGPT 设置中查看用量。"); }
        }));
        return box;
    }

    private void confirmSwitch() {
        Panels.alert(activity).setTitle("切换 ChatGPT 账号？")
                .setMessage("请先等当前回复完成。切换成功后需要重新选择模型并重启 DSH。")
                .setPositiveButton("继续", (d,w) -> signIn()).setNegativeButton("取消", null).show();
    }

    private void signIn() {
        if (busy) return;
        signing = true;
        busy = true;
        refresh.run();
        ChatGptLogin.login(activity, result -> {
            if (!alive()) return;
            busy = false;
            signing = false;
            refresh.run();
            if (!"OK".equals(result)) { notice(result); return; }
            android.content.SharedPreferences ui = activity.getSharedPreferences("tdsh-plan-ui", Context.MODE_PRIVATE);
            if (!ui.getBoolean("welcome", false)) {
                ui.edit().putBoolean("welcome", true).apply();
                Panels.alert(activity).setTitle("已连接 ChatGPT 套餐")
                        .setMessage("使用标有「ChatGPT 套餐」的模型时，符合条件的请求将消耗套餐额度或点数。可随时在「管理用量」中查看。")
                        .setPositiveButton("选择模型", (d,w) -> catalog())
                        .setNegativeButton("稍后", null).show();
            } else {
                catalog();
            }
        });
    }

    private void confirmLogout() {
        Panels.alert(activity).setTitle("退出当前 ChatGPT 账号？")
                .setMessage("将中断该账号正在进行的请求并移除套餐模型。已保存的会话和其他提供商不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出", (d,w) -> {
                    if (busy) return;
                    busy = true;
                    refresh.run();
                    Context app = activity.getApplicationContext();
                    new Thread(() -> {
                        boolean revoked = ChatGptLogin.logoutConfirmed(app);
                        Relay.Route r = route(app);
                        boolean removed = r == null || Providers.saveRoute(app, r, "", true).startsWith("已保存");
                        activity.runOnUiThread(() -> {
                            if (!alive()) return;
                            busy = false;
                            refresh.run();
                            if (ChatGptLogin.connected(activity)) notice("退出未完成，请重试并在 ChatGPT 中检查授权。");
                            else if (!revoked) notice("本机已退出，远端撤销未确认，请在 ChatGPT 中管理授权。");
                            else if (!removed) notice("账号已退出，模型配置未能移除，请检查 DSH 设置。");
                            else notice("已退出，重启 DSH 后刷新模型列表。");
                        });
                    }, "tdsh-plan-out").start();
                }).show();
    }

    private void catalog() {
        if (busy) return;
        String account = ChatGptLogin.registrationId(activity);
        if (account.isEmpty()) { notice("请重新登录"); return; }
        busy = true;
        refresh.run();
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            List<Relay.Model> models = new ArrayList<>();
            try { models.addAll(listModels(app)); }
            catch (Exception ignored) { /* Never display an OAuth response, exception or token. */ }
            activity.runOnUiThread(() -> {
                if (!alive()) return;
                busy = false;
                refresh.run();
                if (!account.equals(ChatGptLogin.registrationId(activity))) { notice("账号已更改，请重新选择。"); return; }
                if (models.isEmpty()) {
                    notice("未获取到可选模型，请检查网络和套餐授权，已有配置未更改。");
                    return;
                }
                select(account, models);
            });
        }, "tdsh-plan-models").start();
    }

    private void select(String account, List<Relay.Model> models) {
        Relay.Route prior = route(activity);
        Set<String> saved = new LinkedHashSet<>();
        if (prior != null && account.equals(prior.registration)) {
            for (Relay.Model m : prior.models) saved.add(m.id);
        }
        boolean[] selected = new boolean[models.size()];
        String[] labels = new String[models.size()];
        for (int i = 0; i < models.size(); i++) {
            selected[i] = saved.contains(models.get(i).id);
            labels[i] = models.get(i).name;
        }
        Panels.alert(activity).setTitle("使用 ChatGPT 套餐")
                .setMultiChoiceItems(labels, selected, (d,i,value) -> selected[i] = value)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d,w) -> {
                    Relay.Route target = Relay.chatGptPlan(ChatGptBridge.port(), account);
                    for (int i = 0; i < models.size(); i++) if (selected[i]) target.models.add(models.get(i));
                    if (target.models.isEmpty()) { notice("请至少选择一个模型，原配置未变。"); return; }
                    busy = true;
                    refresh.run();
                    Context app = activity.getApplicationContext();
                    new Thread(() -> {
                        String result = account.equals(ChatGptLogin.registrationId(app))
                                ? Providers.saveRoute(app, target, "", false) : "账号已更改，请重新选择。";
                        activity.runOnUiThread(() -> {
                            if (!alive()) return;
                            busy = false;
                            refresh.run();
                            if (!result.startsWith("已保存")) { notice(result); return; }
                            Panels.alert(activity).setTitle("套餐模型已保存")
                                    .setMessage("重启 DSH 后，在原对话的模型菜单选择「ChatGPT 套餐」。重启会中断当前任务。")
                                    .setNegativeButton("稍后", null)
                                    .setPositiveButton("重启 DSH", (dialog,which) -> DshService.requestRestart()).show();
                        });
                    }, "tdsh-plan-save").start();
                }).show();
    }

    private static List<Relay.Model> listModels(Context c) throws Exception {
        HttpURLConnection con = (HttpURLConnection)new URL("https://api.openai.com/v1/models").openConnection();
        try {
            con.setRequestMethod("GET");
            con.setConnectTimeout(15000);
            con.setReadTimeout(20000);
            con.setInstanceFollowRedirects(false);
            con.setUseCaches(false);
            con.setRequestProperty("Authorization", "Bearer " + ChatGptLogin.accessToken(c));
            if (con.getResponseCode() != 200) throw new IOException();
            try (InputStream in = con.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[8192];
                int size;
                while ((size = in.read(bytes)) != -1) {
                    if (data.size() + size > 2097152) throw new IOException();
                    data.write(bytes, 0, size);
                }
                return parseCatalog(data.toString("UTF-8"));
            }
        } finally { con.disconnect(); }
    }

    static List<Relay.Model> parseCatalog(String body) throws Exception {
        List<Relay.Model> out = new ArrayList<>();
        Set<String> added = new LinkedHashSet<>();
        JSONArray models = new JSONObject(body).getJSONArray("models");
        for (int i = 0; i < models.length(); i++) {
            JSONObject item = models.getJSONObject(i);
            if (!"list".equals(item.optString("visibility"))) continue;
            String id = item.optString("slug");
            if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,159}") || !added.add(id)) continue;
            String name = item.optString("display_name", id).trim();
            if (name.isEmpty() || name.length() > 140 || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0) name = id;
            out.add(new Relay.Model(id, name + " · ChatGPT 套餐", false));
        }
        return out;
    }
}
