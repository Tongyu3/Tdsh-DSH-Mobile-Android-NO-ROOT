import com.dshmobile.probe.ApiKey;

/**
 * {@link ApiKey} 的回归测试 —— "复制粘贴把 Key 弄脏"这一路。
 *
 * <h3>为什么值得单独钉住</h3>
 * 这段逻辑的错误方式是**静默的**：洗多了会把真 Key 截断（用户永远登不上），
 * 洗少了等于没做（服务端回"invalid api key"，用户以为 Key 本身过期）。
 * 而它又只处理字符串，在 PC 上就能跑完，没必要去真机上试。
 *
 * <p>用例全部来自真实场景：微信复制（尾部零宽空格）、网页复制（整句带引号）、
 * 中文输入法（全角连字符 / 全角字母）、从文档复制（\u3000 全角空格 + BOM）。
 *
 * 用法（在仓库根目录）：
 * <pre>
 *   javac -encoding UTF-8 -d %TEMP%\aktools tools\ApiKeySelfTest.java ^
 *         DshMobile\app\src\main\java\com\dshmobile\probe\ApiKey.java
 *   java -Dstdout.encoding=UTF-8 -cp %TEMP%\aktools ApiKeySelfTest
 * </pre>
 */
public class ApiKeySelfTest {

    private static int fail = 0;

    private static void ok(String what, boolean cond, String detail) {
        if (!cond) fail++;
        System.out.println((cond ? "  ✅ " : "  ❌ ") + what
                + (cond ? "" : "\n       " + detail));
    }

    private static final String GOOD = "sk-1a2b3c4d5e6f7g8h9i0j";

    public static void main(String[] args) {
        System.out.println("── 干净输入必须原样保留（洗多了会把人锁在外面）──");
        ok("普通 Key 不被改动", GOOD.equals(ApiKey.sanitize(GOOD)), ApiKey.sanitize(GOOD));
        ok("两端空白被去掉",
                GOOD.equals(ApiKey.sanitize("  " + GOOD + "\n\t")), ApiKey.sanitize("  " + GOOD + "\n\t"));
        ok("开头的 sk- 保留", ApiKey.sanitize(GOOD).startsWith("sk-"), ApiKey.sanitize(GOOD));

        System.out.println();
        System.out.println("── 真实污染物（这些 trim() 一个都裁不掉）──");
        ok("尾部零宽空格 U+200B",
                GOOD.equals(ApiKey.sanitize(GOOD + "\u200B")), ApiKey.sanitize(GOOD + "\u200B"));
        ok("开头 BOM U+FEFF",
                GOOD.equals(ApiKey.sanitize("\uFEFF" + GOOD)), ApiKey.sanitize("\uFEFF" + GOOD));
        ok("全角空格 U+3000",
                GOOD.equals(ApiKey.sanitize(GOOD + "\u3000")), ApiKey.sanitize(GOOD + "\u3000"));
        ok("不换行空格 U+00A0",
                GOOD.equals(ApiKey.sanitize(GOOD + "\u00A0")), ApiKey.sanitize(GOOD + "\u00A0"));
        ok("中间夹了软连字符 U+00AD",
                GOOD.equals(ApiKey.sanitize("sk-1a2b3c4d5e6f\u00AD7g8h9i0j")),
                ApiKey.sanitize("sk-1a2b3c4d5e6f\u00AD7g8h9i0j"));
        ok("尾部零宽连接符 U+2060",
                GOOD.equals(ApiKey.sanitize(GOOD + "\u2060")), ApiKey.sanitize(GOOD + "\u2060"));

        System.out.println();
        System.out.println("── 全角折半角（中文输入法下最常见）──");
        ok("全角连字符 sk－…",
                GOOD.equals(ApiKey.sanitize("sk\uFF0D1a2b3c4d5e6f7g8h9i0j")),
                ApiKey.sanitize("sk\uFF0D1a2b3c4d5e6f7g8h9i0j"));
        ok("全角字母",
                GOOD.equals(ApiKey.sanitize("\uFF53\uFF4B\uFF0D1a2b3c4d5e6f7g8h9i0j")),
                ApiKey.sanitize("\uFF53\uFF4B\uFF0D1a2b3c4d5e6f7g8h9i0j"));

        System.out.println();
        System.out.println("── 整句话/带引号（从网页或聊天记录里复制）──");
        ok("带一对中文引号",
                GOOD.equals(ApiKey.sanitize("\u201C" + GOOD + "\u201D")),
                ApiKey.sanitize("\u201C" + GOOD + "\u201D"));
        ok("带一对英文引号",
                GOOD.equals(ApiKey.sanitize("\"" + GOOD + "\"")),
                ApiKey.sanitize("\"" + GOOD + "\""));
        ok("「你的 Key：sk-…」只取 Key",
                GOOD.equals(ApiKey.sanitize("你的 Key：" + GOOD + "（请勿泄露）")),
                ApiKey.sanitize("你的 Key：" + GOOD + "（请勿泄露）"));
        ok("前面带说明文字、后面带换行",
                GOOD.equals(ApiKey.sanitize("api key = " + GOOD + "\r\n")),
                ApiKey.sanitize("api key = " + GOOD + "\r\n"));

        System.out.println();
        System.out.println("── 空值/垃圾不能变成 null（会 NPE 到界面上）──");
        ok("null → 空串", "".equals(ApiKey.sanitize(null)), String.valueOf(ApiKey.sanitize(null)));
        ok("纯空白 → 空串", "".equals(ApiKey.sanitize("  \u3000\u200B\t")),
                ApiKey.sanitize("  \u3000\u200B\t"));
        ok("只有引号 → 空串", "".equals(ApiKey.sanitize("\"\"")), ApiKey.sanitize("\"\""));

        System.out.println();
        System.out.println("── 形态判断（区分「复制坏了」和「Key 本身不对」）──");
        ok("GOOD 通过", ApiKey.plausible(GOOD), GOOD);
        ok("空的不过", !ApiKey.plausible(""), "");
        ok("没有 sk- 前缀的不过", !ApiKey.plausible("1a2b3c4d5e6f7g8h9i0j"), "无前缀");
        ok("太短的不过", !ApiKey.plausible("sk-abc"), "sk-abc");
        ok("带空格的不过（说明没洗干净就用了）", !ApiKey.plausible("sk-1a2b 3c4d5e6f7g8h"), "带空格");

        System.out.println();
        System.out.println("── 掩码与体检文案（会显示在设置页/日志里）──");
        String m = ApiKey.mask(GOOD);
        ok("掩码不含中间部分", m.contains("****") && !m.contains("4d5e6f"), m);
        ok("空 Key 的掩码是人话", ApiKey.mask("").contains("未设置"), ApiKey.mask(""));
        String d = ApiKey.describe(GOOD + "\u200B");
        ok("describe 会指出被清理过", d.contains("已自动清掉"), d);
        ok("describe 不含完整 Key", !d.contains(GOOD), d);
        ok("describe 对空值给明确结论",
                ApiKey.describe("").contains("没有填"), ApiKey.describe(""));
        String bad = ApiKey.describe("随便什么");
        ok("describe 对脏值给形态警告", bad.contains("形态不对"), bad);

        System.out.println();
        if (fail == 0) System.out.println("全部通过 ✅");
        else { System.out.println("有 " + fail + " 项失败 ❌"); System.exit(1); }
    }
}
