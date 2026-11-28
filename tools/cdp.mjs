// 通过 Chrome DevTools 协议在 PC 上检查手机 WebView 里的 DSH 页面。
//
// 用法:
//   node cdp.mjs --file <表达式文件>     # 执行文件里的 JS 表达式并打印结果
//   node cdp.mjs "<表达式>"              # 直接执行
//   node cdp.mjs --navigate <url>        # 让 WebView 直接导航到某个地址
//   node cdp.mjs --tap <x> <y> [--then <表达式文件>]
//                                        # 注入**真实触摸**（合成事件会被 stopPropagation 吃掉）
//   node cdp.mjs --crash                 # 让渲染进程崩溃（验证自愈）
//
// 为什么需要 --navigate：页面里的 `location.href=...` 会被 App 的
// shouldOverrideUrlLoading 拦下来（外部链接交系统浏览器，见 0.2.8 的修复），
// 所以"想验证界面停在外部网页时的返回键兜底"就必须走**浏览器进程发起**的导航 ——
// CDP 的 Page.navigate 正好不经过 WebViewClient。
//
// 依赖: Node 21+ 内置的 fetch / WebSocket（本机 v24，无需 npm install）。
// 前置: adb forward tcp:9222 localabstract:webview_devtools_remote_<appPid>
import { readFileSync } from 'node:fs';

const args = process.argv.slice(2);
const crash = args.includes('--crash');
let navUrl;
let expr;
let tap = null;          // [x, y]：走 CDP 的**真实触摸**注入
let thenExpr = null;     // 点完之后要执行的表达式（用来断言点了之后发生了什么）
if (args[0] === '--navigate') {
  navUrl = args[1];
} else if (args[0] === '--tap') {
  tap = [Number(args[1]), Number(args[2])];
  const ti = args.indexOf('--then');
  if (ti > 0) thenExpr = readFileSync(args[ti + 1], 'utf8');
} else if (args[0] === '--file') {
  expr = readFileSync(args[1], 'utf8');
} else if (!crash) {
  expr = args[0];
}

const targets = await (await fetch('http://127.0.0.1:9222/json')).json();
/*
 * 取**最后一个** page target，而不是第一个。
 *
 * 原因：WebView 在发生导航/渲染进程交换时会同时留下新旧两个 target
 * （实测点"在侧边栏预览"之后就是这样，两个 target 标题一模一样）。
 * 第一个往往是已经作废的那个，连上去只会得到
 * "Inspected target navigated or closed"。
 * 需要指定时用环境变量 CDP_TARGET=<序号>。
 */
const pages = targets.filter(t => t.type === 'page');
const want = process.env.CDP_TARGET === undefined ? pages.length - 1 : Number(process.env.CDP_TARGET);
const page = pages[want] ?? pages[pages.length - 1];
if (!page) { console.error('没有找到 page target'); process.exit(1); }

const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;

function send(method, params) {
  return new Promise((resolve, reject) => {
    const myId = ++seq;
    const onMsg = (ev) => {
      let msg;
      try { msg = JSON.parse(ev.data); } catch { return; }
      if (msg.id === myId) {
        ws.removeEventListener('message', onMsg);
        msg.error ? reject(new Error(JSON.stringify(msg.error))) : resolve(msg.result);
      }
    };
    ws.addEventListener('message', onMsg);
    ws.send(JSON.stringify({ id: myId, method, params }));
    setTimeout(() => reject(new Error('CDP 超时')), 20000);
  });
}

ws.addEventListener('open', async () => {
  try {
    if (crash) {
      /*
       * --crash：主动让 WebView 的渲染进程崩溃。
       *
       * 用途：验证 App 侧 onRenderProcessGone 的自愈 —— 用户反馈的"用久了白屏"
       * 第一大成因就是渲染进程被系统回收，而这条路没法用 adb 直接模拟
       * （不是 root，杀不了别的 uid 的进程）。Page.crash 能精确触发它。
       *
       * 渲染进程一死，这条 WebSocket 也会跟着断 —— 所以"没收到回包"是正常的，
       * 不要当成失败。
       */
      try { await send('Page.enable'); } catch { }
      await send('Page.crash').catch(() => { });
      console.log('已发送 Page.crash（连接随渲染进程断开属正常）');
      process.exit(0);
    }
    if (navUrl) {
      await send('Page.enable');
      const r = await send('Page.navigate', { url: navUrl });
      console.log('已导航:', JSON.stringify(r));
      process.exit(0);
    }
    if (tap) {
      /*
       * --tap：用 CDP 的 Input.dispatchTouchEvent 注入**真实触摸**。
       *
       * 为什么不能只靠 `el.dispatchEvent(new MouseEvent('click'))`：
       * 实测（2026-10-05）—— DSH 自己的某些容器在**捕获阶段**就
       * stopPropagation 了，合成事件根本走不到 document 上的监听器，
       * 于是"补丁没生效"和"探针方法不对"看起来一模一样，白白排查一轮。
       * 真实触摸走的是浏览器的命中测试 + 完整事件路径，和用户手指等价。
       */
      await send('Input.dispatchTouchEvent', {
        type: 'touchStart',
        touchPoints: [{ x: tap[0], y: tap[1], radiusX: 8, radiusY: 8, force: 1 }],
      });
      await new Promise((r) => setTimeout(r, 60));
      await send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
      console.log('已注入触摸 (' + tap[0] + ', ' + tap[1] + ')');
      if (thenExpr) {
        await new Promise((r) => setTimeout(r, 800));
        const r2 = await send('Runtime.evaluate', {
          expression: thenExpr, returnByValue: true, awaitPromise: true,
        });
        if (r2.exceptionDetails) {
          console.error('页面内异常:', JSON.stringify(r2.exceptionDetails, null, 2));
          process.exit(2);
        }
        const v2 = r2.result?.value;
        console.log(typeof v2 === 'string' ? v2 : JSON.stringify(v2, null, 2));
      }
      ws.close();
      process.exit(0);
    }
    const r = await send('Runtime.evaluate', {
      expression: expr,
      returnByValue: true,
      awaitPromise: true,
    });
    if (r.exceptionDetails) {
      console.error('页面内异常:', JSON.stringify(r.exceptionDetails, null, 2));
      process.exit(2);
    }
    const v = r.result?.value;
    console.log(typeof v === 'string' ? v : JSON.stringify(v, null, 2));
    ws.close();
    process.exit(0);
  } catch (e) {
    console.error('失败:', e.message);
    process.exit(3);
  }
});

ws.addEventListener('error', (e) => { console.error('WebSocket 错误', e.message ?? ''); process.exit(4); });
