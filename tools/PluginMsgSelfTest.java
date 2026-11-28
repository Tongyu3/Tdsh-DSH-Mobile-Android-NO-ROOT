import com.dshmobile.probe.PluginMsg;

import java.util.Arrays;
import java.util.List;

/**
 * PluginMsg 的回归测试 —— 用例全部来自**真机日志**。
 *
 * 背景（用户 0.2.8.2 上的事故）：
 *   · DSH 的启动失败文案是 `dsh-pet: import failed (see console for the import error)`，
 *     旧正则只认 `name: (pending|failed|error)`，认不出 `import failed`；
 *   · 认不出的后果不是"少停一个"，而是退化成"停掉**全部**第三方插件"——
 *     真机上用户的 8 个插件被一起摘掉，界面反而进不去了。
 * 另外还要保证 `web boot: 1 entry did not activate` 这种句子**不会**被当成插件名
 *（它中间有空格，但旧写法很容易不小心把它当成 "web boot" 这个包）。
 *
 * 用法（在仓库根目录）:
 *   javac -encoding UTF-8 -d %TEMP%\pmtest tools\PluginMsgSelfTest.java ^
 *         DshMobile\app\src\main\java\com\dshmobile\probe\PluginMsg.java
 *   java -cp %TEMP%\pmtest PluginMsgSelfTest
 */
public class PluginMsgSelfTest {

    /** 官方 + 自带（Env.safeBundles()）。 */
    private static final List<String> PROTECTED = Arrays.asList(
            "@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app",
            "dsh-phone", "dsh-phone-files");

    /** 真机上 profile 里登记过的那些。 */
    private static final List<String> REGISTERED = Arrays.asList(
            "@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app",
            "dsh-phone", "dsh-phone-files",
            "dsh-pet", "qq-mode-console", "qq-agent-presets", "dsh-speech");

    private static int fail = 0;

    private static PluginMsg.Parsed parse(String detail) {
        return PluginMsg.parse(detail, REGISTERED, PROTECTED);
    }

    private static void expectSuspects(String title, String detail, String... want) {
        PluginMsg.Parsed p = parse(detail);
        List<String> got = p.suspects;
        boolean ok = got.equals(Arrays.asList(want));
        if (!ok) fail++;
        System.out.println((ok ? "  ✅ " : "  ❌ ") + title
                + "\n       期望 " + Arrays.asList(want) + " ／ 实得 " + got);
    }

    private static void expectNamed(String title, String detail, String... want) {
        PluginMsg.Parsed p = parse(detail);
        boolean ok = p.named.equals(Arrays.asList(want));
        if (!ok) fail++;
        System.out.println((ok ? "  ✅ " : "  ❌ ") + title
                + "\n       期望 " + Arrays.asList(want) + " ／ 实得 " + p.named
                + (p.named.isEmpty() ? "" : "（suspects=" + p.suspects + "）"));
    }

    private static void expectBool(String title, boolean got, boolean want) {
        boolean ok = got == want;
        if (!ok) fail++;
        System.out.println((ok ? "  ✅ " : "  ❌ ") + title + "（实得 " + got + "）");
    }

    public static void main(String[] args) {
        System.out.println("── 真机上实际出现过的那一段（必须点出 dsh-pet）──");
        expectSuspects("DSH 0.2 的启动卡原文", "Failed to load plugins\n"
                + "dsh-pet: import failed (see console for the import error)", "dsh-pet");
        expectSuspects("import failed 带原因", "dsh-pet: import failed: Cannot find module 'x'", "dsh-pet");
        expectSuspects("老形态 pending (waiting for service)",
                "dsh-speech: pending (waiting for service: settingsScope)", "dsh-speech");
        expectSuspects("activate failed", "qq-mode-console: activate failed", "qq-mode-console");
        expectSuspects("最朴素的 failed", "qq-agent-presets: failed", "qq-agent-presets");
        expectSuspects("中文冒号", "dsh-pet：import failed", "dsh-pet");
        expectSuspects("前面带项目符号", "  · dsh-pet: import failed", "dsh-pet");
        expectSuspects("两句都点名（按出现顺序、去重）",
                "dsh-pet: import failed\ndsh-speech: pending (waiting for service: x)\n"
                        + "dsh-pet: import failed", "dsh-pet", "dsh-speech");

        System.out.println("── 不能误判成包名的句子 ──");
        expectNamed("web boot: 1 entry did not activate", "web boot: 1 entry did not activate");
        expectNamed("Failed to load plugins（标题行）", "Failed to load plugins");
        expectNamed("时间戳", "17:05\n16:36\n17:14");
        expectNamed("URL 行", "https://github.com/Derpyu520/qq-bridge");
        expectNamed("状态行", "our-free-model/mimo-v2.5-free\nlight\n10 轮 188 步·56 tok/s");
        expectNamed("空白页兜底文案", "(空白页面：主界面 25 秒内没有渲染出来)");
        expectNamed("null / 空串", null);
        expectNamed("空串", "");

        System.out.println("── 分类：官方自带 / 不在 profile 里 ──");
        {
            PluginMsg.Parsed p = parse("dsh-phone: activate failed");
            expectBool("点名的是自带插件 → 不算 suspect", p.suspects.isEmpty(), true);
            expectBool("点名的是自带插件 → 进 protectedOnes",
                    p.protectedOnes.equals(Arrays.asList("dsh-phone")), true);
        }
        {
            PluginMsg.Parsed p = parse("some-other/plugin-x: import failed: 超时");
            expectBool("不在 profile 里 → 不算 suspect", p.suspects.isEmpty(), true);
            expectBool("不在 profile 里 → 进 unregistered",
                    p.unregistered.equals(Arrays.asList("some-other/plugin-x")), true);
        }

        System.out.println("── 文本特征（只影响报告里那一行）──");
        expectBool("含 插件 字样 → pluginRelated",
                parse("插件可能把界面卡住了").pluginRelated, true);
        expectBool("英文 failed to load → pluginRelated",
                parse("Failed to load plugins").pluginRelated, true);
        expectBool("纯空白页文案 → 不是插件相关",
                parse("(空白页面：主界面 25 秒内没有渲染出来)").pluginRelated, false);

        System.out.println("── 从 cordis.patch.yml 原文里捞插件名（进不去时靠它找肇事者）──");
        // 背景：真机事故里肇事插件 dsh-agnes-multimodal-fixed **不在 profile.bundles**，
        // 只被这份 patch 引用。捞不到它 → 候选为空 → 自动自救"停用 0 个"→ 用户一直进不去。
        String yml = String.join("\n",
                "# 用户层补丁",
                "plugins:",
                "  - name: dsh-agnes-multimodal-fixed",
                "    disabled: false",
                "  - name: '@linxin666/dsh-web-all'",
                "    options:",
                "      apiKeyEnv: ACME_GATEWAY_API_KEY",
                "  - name: '@deepseek-ai/dsh-base'",
                "  - name: dsh-mnemon");
        List<String> found = PluginMsg.pluginNamesIn(yml, Arrays.asList(
                "@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app",
                "dsh-phone", "dsh-phone-files"));
        expectBool("捞到肇事插件 dsh-agnes-multimodal-fixed",
                found.contains("dsh-agnes-multimodal-fixed"), true);
        expectBool("捞到 scoped 包 @linxin666/dsh-web-all",
                found.contains("@linxin666/dsh-web-all"), true);
        expectBool("捞到自写插件 dsh-mnemon", found.contains("dsh-mnemon"), true);
        expectBool("官方包被排除（@deepseek-ai/dsh-base 不在结果里）",
                found.contains("@deepseek-ai/dsh-base"), false);
        expectBool("自带插件被排除（dsh-phone 不在结果里）",
                found.contains("dsh-phone"), false);
        expectBool("环境变量名不会被当成插件名（ACME_GATEWAY_API_KEY）",
                found.contains("ACME_GATEWAY_API_KEY"), false);
        expectBool("空文本 → 空结果", PluginMsg.pluginNamesIn("", null).isEmpty(), true);
        expectBool("null → 空结果", PluginMsg.pluginNamesIn(null, null).isEmpty(), true);
        expectBool("不重复（同名出现两次只报一次）",
                PluginMsg.pluginNamesIn("dsh-x\ndsh-x", null).size() == 1, true);

        System.out.println("── 从 cordis.patch.yml 摘条目（安全模式真正的修复点）──");
        // 背景：群友笔记点名 —— 通过 patch 的 `- insert:` 挂进来的插件不在 node_modules 里，
        // 只"挪目录"清不掉它，于是每次冷启动都重复同一个错（"重启多少次都没用"）。
        // 所以必须能**从这份配置里把条目摘掉**，同时**绝不能误伤中转站那条**。
        String yml2 = String.join("\n",
                "- id: llm-pi-ai",
                "  name: \"@dsh/llm-pi-ai\"",
                "  config:",
                "    providers:",
                "      acme:",
                "        baseURL: \"https://x/v1\"",
                "- id: agnes-multimodal",
                "  name: \"dsh-agnes-multimodal-fixed\"",
                "  config: {}",
                "- id: keepme",
                "  name: \"dsh-keepme\"");
        String stripped = PluginMsg.stripEntries(yml2,
                Arrays.asList("dsh-agnes-multimodal-fixed", "agnes-multimodal"));
        expectBool("摘掉了肇事条目（id 命中）", stripped.contains("agnes-multimodal"), false);
        expectBool("肇事条目的 name 也没了", stripped.contains("dsh-agnes-multimodal-fixed"), false);
        expectBool("★ 中转站 llm-pi-ai 条目被保住", stripped.contains("llm-pi-ai"), true);
        expectBool("★ 中转站的 providers 配置被保住", stripped.contains("baseURL"), true);
        expectBool("无关条目 dsh-keepme 被保住", stripped.contains("dsh-keepme"), true);
        expectBool("没命中任何名字时原样返回（不做无谓改动）",
                PluginMsg.stripEntries(yml2, Arrays.asList("dsh-nothing")).equals(yml2), true);
        expectBool("names 为空时原样返回",
                PluginMsg.stripEntries(yml2, Arrays.asList()).equals(yml2), true);
        expectBool("部分匹配不误伤（dsh-agnes 不该命中 dsh-agnes-multimodal-fixed）",
                PluginMsg.stripEntries("- id: a\n  name: dsh-agnes-multimodal-fixed\n",
                        Arrays.asList("dsh-agnes")).contains("dsh-agnes-multimodal-fixed"), true);

        System.out.println("── 抽条目 id（id 里没有包名的那类插件靠它）──");
        List<String> ids = PluginMsg.entryIdsIn(yml2);
        expectBool("抽到 llm-pi-ai", ids.contains("llm-pi-ai"), true);
        expectBool("抽到 agnes-multimodal", ids.contains("agnes-multimodal"), true);
        expectBool("抽到 keepme", ids.contains("keepme"), true);
        expectBool("不重复", ids.size() == 3, true);
        expectBool("空文本 → 空结果", PluginMsg.entryIdsIn("").isEmpty(), true);
        expectBool("null → 空结果", PluginMsg.entryIdsIn(null).isEmpty(), true);
        expectBool("嵌套的 id: 不会被当成顶层条目",
                PluginMsg.entryIdsIn("- id: top\n  config:\n    models:\n      - id: inner\n").size() == 1, true);

        System.out.println(fail == 0 ? "\n✅ 全部通过" : "\n❌ 失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }
}
