#!/opt/node-v22.23.2-linux-arm64/bin/node
/*
 * phone —— 让 agent 操作手机的控制台工具。
 *
 * 它只是 App 内"手机控制桥"（127.0.0.1:3099）的薄封装：
 *   · token 从 /run/dsh-phone/token 读取（该目录由 App 只读绑定进来，
 *     放在共享存储会被其它应用读到）；
 *   · 真正的权限边界在 App 侧的**应用白名单**：不在名单里的应用，
 *     桥会直接拒绝，本工具只会拿到一句错误说明。
 *
 * 用法：phone <命令> [参数]
 */
'use strict';
const http = require('http');
const fs = require('fs');

const PORT = parseInt(process.env.DSH_PHONE_PORT || '3099', 10) || 3099;
const TOKEN_FILES = [
  process.env.DSH_PHONE_TOKEN_FILE,
  '/run/dsh-phone/token',
  '/sdcard/dsh/.phone-token',
].filter(Boolean);

function readToken() {
  for (const p of TOKEN_FILES) {
    try {
      const t = fs.readFileSync(p, 'utf8').trim();
      if (t) return t;
    } catch (e) { /* 试下一个 */ }
  }
  return '';
}

const TOKEN = readToken();

function call(apiPath, params, cb, timeoutMs, postBody) {
  if (!TOKEN) {
    console.error('ERROR: 读不到控制桥 token（App 是否在运行？）');
    process.exit(2);
  }
  const qs = Object.entries(Object.assign({ token: TOKEN }, params || {}))
    .map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v))
    .join('&');
  const payload = postBody != null ? Buffer.from(String(postBody), 'utf8') : null;
  const headers = payload ? { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': String(payload.length) } : {};
  const req = http.request({
    host: '127.0.0.1', port: PORT, path: apiPath + '?' + qs,
    method: payload ? 'POST' : 'GET', headers, timeout: timeoutMs || 15000,
  }, (res) => {
    let body = '';
    res.setEncoding('utf8');
    res.on('data', (d) => { body += d; });
    res.on('end', () => cb(null, body));
  });
  req.on('error', (e) => cb(e));
  req.on('timeout', () => { req.destroy(new Error('请求超时')); });
  if (payload) req.write(payload);
  req.end();
}

const USAGE = `phone —— 操作手机（受 App 白名单限制）

用法:
  phone status                     查看服务状态、当前前台应用、白名单
  phone apps                       列出白名单应用
  phone open "应用名或包名"         启动白名单里的应用（如 phone open QQ）
  phone ui                         读取当前界面（控件树 + 坐标）
  phone shot                       截屏并保存为图片（**看微信/QQ 只能靠这个**）
  phone cam [back|front]           后台静默拍照并保存为 JPEG
  phone mic [秒数|start|stop|status] 麦克风真实录音为 16kHz WAV（默认 8 秒）
  phone mictest                    麦克风硬件收音自检（含峰值与分贝）
  phone tap X Y                    按坐标点击
  phone click "文字"                点击包含该文字/描述的控件
  phone swipe X1 Y1 X2 Y2 [毫秒]    滑动（默认 300ms）
  phone text "内容"                 往当前焦点输入框写文字（微信会自动改用输入法）
  phone ime [activate|restore]     输入法状态 / 切过来 / 还回去
  phone key back|home|recents|notifications
  phone splash [status|set <html文件>|mode <cosmic|mono|html>|template|reset]
                                   查看/设置/切换自定义 HTML 开屏动画

注意: 只能操作**白名单里**的应用。前台不在白名单时，所有操作（含 phone ui）都会被拒绝。
phone open 也只能启动白名单内的应用。
`;

const argv = process.argv.slice(2);
const cmd = argv[0];
const rest = argv.slice(1);

function done(err, body) {
  if (err) { console.error('ERROR: ' + err.message); process.exit(1); }
  process.stdout.write(body);
  if (/^ERROR/.test(body)) process.exit(1);
}

switch (cmd) {
  case 'status': call('/status', {}, done); break;
  case 'apps': call('/apps', {}, done); break;
  case 'ui': call('/ui', {}, done); break;
  case 'shot': call('/shot', {}, done); break;
  case 'cam': call('/cam', { facing: rest[0] || 'back', max: rest[1] || '0' }, done, 25000); break;
  case 'mic': {
    const a0 = (rest[0] || '').toLowerCase();
    if (a0 === 'start') {
      const sec = parseInt(rest[1] || '60', 10) || 60;
      call('/mic', { op: 'start', seconds: String(sec) }, done, 15000);
    } else if (a0 === 'stop' || a0 === 'status') {
      call('/mic', { op: a0 }, done, 15000);
    } else {
      const sec = Math.max(1, Math.min(60, parseInt(rest[0] || '8', 10) || 8));
      call('/mic', { seconds: String(sec) }, done, (sec + 18) * 1000);
    }
    break;
  }
  case 'mictest': call('/mictest', {}, done, 15000); break;
  case 'ime': call('/ime', { op: rest[0] || 'status' }, done); break;
  case 'tap':
    if (rest.length < 2) { console.error('用法: phone tap X Y'); process.exit(1); }
    call('/tap', { x: rest[0], y: rest[1] }, done);
    break;
  case 'click':
    if (!rest.length) { console.error('用法: phone click "文字"'); process.exit(1); }
    call('/click', { text: rest.join(' ') }, done);
    break;
  case 'swipe':
    if (rest.length < 4) { console.error('用法: phone swipe X1 Y1 X2 Y2 [毫秒]'); process.exit(1); }
    call('/swipe', { x1: rest[0], y1: rest[1], x2: rest[2], y2: rest[3], ms: rest[4] || 300 }, done);
    break;
  case 'text':
    if (!rest.length) { console.error('用法: phone text "内容"'); process.exit(1); }
    call('/text', { value: rest.join(' ') }, done);
    break;
  case 'key':
    if (!rest.length) { console.error('用法: phone key back|home|recents|notifications'); process.exit(1); }
    call('/key', { name: rest[0] }, done);
    break;
  case 'open':
    if (!rest.length) { console.error('用法: phone open "应用名或包名"'); process.exit(1); }
    call('/open', { q: rest.join(' ') }, done);
    break;
  case 'splash': {
    const sub = (rest[0] || 'status').toLowerCase();
    if (sub === 'status') {
      call('/splash', { op: 'status' }, done);
    } else if (sub === 'mode') {
      if (!rest[1]) { console.error('用法: phone splash mode cosmic|mono|html'); process.exit(1); }
      call('/splash', { op: 'mode', mode: rest[1] }, done);
    } else if (sub === 'template') {
      call('/splash', { op: 'template' }, done);
    } else if (sub === 'reset' || sub === 'clear') {
      call('/splash', { op: 'reset' }, done);
    } else if (sub === 'set') {
      const f = rest[1];
      if (!f) { console.error('用法: phone splash set <html文件路径>'); process.exit(1); }
      try {
        const html = fs.readFileSync(f, 'utf8');
        call('/splash', { op: 'set', activate: '1' }, done, 15000, html);
      } catch (e) {
        call('/splash', { op: 'set', file: f, activate: '1' }, done, 15000);
      }
    } else {
      console.error('用法: phone splash [status|set <html文件>|mode <cosmic|mono|html>|template|reset]');
      process.exit(1);
    }
    break;
  }
  default:
    process.stdout.write(USAGE);
    process.exit(cmd ? 1 : 0);
}
