// dsh-android-env —— 让 DSH 每一轮都知道自己**跑在安卓手机上**，以及这台手机上有什么。
//
// 为什么需要它：DSH 的内核是跨平台的，默认提示词里写的是通用约定
// （桌面路径、systemd、各种常见命令）。而手机这套环境差别很大：
//   · 跑在 proot 的 Ubuntu 容器里，**没有 systemd、没有 GUI、没有 root**；
//   · 宿主是安卓，共享存储挂载点叫 /sdcard，容器里看是 /root 与 /sdcard 两套路径；
//   · 手机上的能力（截图、点按、输入、虚拟屏）是**本 App 额外的工具**，不是内核自带的；
//   · 装包要认地区源（大陆 npmmirror / 海外 npmjs），否则装什么都超时。
// 这些不写清楚，模型会反复犯"以为自己在服务器上"的错。
//
// 实现方式：往 systemPrompt 里注册一个 section（与 @linxin666/dsh-liangshen、
// dsh-raw-html-v2 等预设插件同样的机制）。text 是一个函数，**每轮都会重新求值**，
// 所以能反映"此刻"的状态（比如内核版本、当前有没有 Shizuku）。
//
// 依赖：无。容器常常是离线的，多一个依赖就多一个装不上的理由
// （沿用 dsh-phone/index.js 头部的既有约定）。

import fs from 'node:fs'
import path from 'node:path'

export const name = 'android-env'
export const inject = ['systemPrompt']

/** 读一个小文件，失败返回 null。 */
function readText(p) {
  try {
    return fs.readFileSync(p, 'utf8')
  } catch (e) {
    return null
  }
}

/** 内核版本：兼容 PRoot 容器与原生直跑模式（含 /opt/node-* 路径与运行入口反推）。 */
function kernelVersion() {
  const candidates = []
  try {
    if (process.argv && process.argv[1]) {
      // .../node_modules/@deepseek-ai/dsh/lib/bin.js -> .../package.json
      candidates.push(path.resolve(path.dirname(process.argv[1]), '..', 'package.json'))
    }
  } catch (e) { /* ignore */ }
  const rootfs = process.env.TDSH_ROOTFS || ''
  const optDirs = rootfs ? [path.join(rootfs, 'opt'), '/opt'] : ['/opt']
  for (const od of optDirs) {
    try {
      const ents = fs.readdirSync(od)
      for (const name of ents) {
        if (name.startsWith('node-')) {
          candidates.push(path.join(od, name, 'lib', 'node_modules', '@deepseek-ai', 'dsh', 'package.json'))
        }
      }
    } catch (e) { /* ignore */ }
  }
  candidates.push(
    '/opt/dsh/lib/node_modules/@deepseek-ai/dsh/package.json',
    '/usr/lib/node_modules/@deepseek-ai/dsh/package.json',
    '/usr/local/lib/node_modules/@deepseek-ai/dsh/package.json',
  )
  for (const p of candidates) {
    const t = readText(p)
    if (t) {
      try {
        const v = JSON.parse(t).version
        if (v) return v
      } catch (e) { /* 换下一个 */ }
    }
  }
  return null
}

function nodeVersion() {
  try {
    return process.version
  } catch (e) {
    return null
  }
}

/**
 * App 侧的 surface 投影：宿主（Tdsh 外壳）把自己这一侧的状态与最近动作写成文件，
 * 这里每轮读一次再注入 —— 这就是"母本里的上下文复制一份投影给 agent"的那个口子。
 *
 * 开关在 App「设置 → 🔌 Surface 注入」里；关掉时 App 会把 enabled:false 写进 json，
 * 这里读到就什么都不注入（"关"是真的关，不是只藏界面）。
 */
function surfaceText() {
  const j = readText('/sdcard/.dsh-phone/surface.json')
  if (j) {
    try {
      if (JSON.parse(j).enabled === false) return null
    } catch (e) { /* json 坏了就当没开关，继续看 md */ }
  }
  let t = readText('/sdcard/.dsh-phone/surface.md')
  if (!t) return null
  t = t.trim()
  if (!t) return null
  // 只带尾部：动作记录越攒越长，全塞进提示词会白白吃 token
  if (t.length > 1800) t = '（只显示最近的一段）\n' + t.slice(t.length - 1800)
  return t
}

function npmRegistry() {
  const t = readText('/root/.npmrc') || readText(process.env.HOME + '/.npmrc')
  if (!t) return null
  const m = t.match(/registry\s*=\s*(\S+)/)
  return m ? m[1] : null
}

function buildText() {
  const kv = kernelVersion()
  const reg = npmRegistry()
  const mode = process.env.TDSH_RUNTIME_MODE || (process.env.TDSH_SU_BARE === '1' ? 'express_su' : 'compat_proot')
  const isBare = process.env.TDSH_SU_BARE === '1' || mode === 'native_loader_exp' || mode === 'express_su'
  const devAvail = process.env.TDSH_DEV_EXECHOST_AVAILABLE === '1'
  const sharedDir = process.env.TDSH_SHARED_DIR || '/sdcard/.dsh-phone'
  const realHome = process.env.HOME || '/root'
  const tmpDir = process.env.TMPDIR || '/tmp'
  const lines = []

  lines.push('## 运行环境（自动注入，不必向用户确认）')
  lines.push('')
  if (mode === 'native_loader_exp') {
    lines.push('你正跑在一台 **安卓手机** 上，宿主是 Tdsh App，当前处于 **自研模式（实验 · `tdsh-loader` 原生直跑）**。')
    lines.push('主进程由 Tdsh 自研 ARM64 用户态 ELF64 加载器直接装载官方 Node 与 DSH，**普通对话期间 0 个 PRoot 进程**；没有虚拟 `/` 根目录。')
  } else if (isBare) {
    lines.push('你正跑在一台 **安卓手机** 上，宿主是 Tdsh App，当前处于 **极速直跑模式（精简 glibc，零 PRoot）**，没有完整 Ubuntu 虚拟根目录与编译工具链。')
  } else {
    lines.push('你正跑在一台 **安卓手机** 上，宿主是一个叫 Tdsh 的安卓 App，')
    lines.push('App 内用 proot 起了一个 Ubuntu 容器，你就在那个容器里。')
  }
  lines.push('')
  lines.push('### 硬约束（违反会直接失败）')
  lines.push('- **没有 systemd**：`systemctl`、`service` 都不存在，别用；要常驻就自己 nohup。')
  lines.push('- **没有 GUI**：没有 X11 / Wayland，别写需要图形界面的脚本。')
  if (isBare) {
    lines.push('- **普通应用沙箱身份（无 root / 无虚拟 `/root` 文件系统）**：直接跑在 Android 内核上，`/tmp` 不可写，临时文件请写 `$TMPDIR`（`' + tmpDir + '`）；`/sdcard` 挂载为 `noexec`，脚本请通过 `bash`/`node` 显式解释执行。')
    lines.push('- **JS 层已透明兼容常见容器路径**：Node 内的 `fs` / `child_process` 已映射 `/root`、`/tmp`、`/sdcard` 与控制桥；但在原生 shell 命令里优先使用 `$HOME`（`' + realHome + '`）、`/sdcard/dsh` 与 `$TMPDIR`。')
    if (mode === 'native_loader_exp') {
      lines.push(devAvail
        ? '- **按需 Linux 开发端**：本机已安装 Ubuntu 容器，完整 GCC/G++/CMake/Python/Git 等开发任务可按需使用开发端，也可在「容器启动项 → 容器运行模式」一键切回兼容模式。'
        : '- **缺少完整编译链**：当前未安装 Ubuntu 开发容器，仅提供 Node / npm / pnpm / bash 基础环境；如需 GCC/Python/Git 请切换兼容模式初始化 Ubuntu。')
    } else {
      lines.push('- **精简运行库（无编译工具链）**：当前极速模式不含 GCC/G++/CMake/Python/Git/apt；如需完整 Linux 开发链请切回兼容模式。')
    }
  } else {
    lines.push('- **没有 root**：proot 的 `-0` 只是伪装身份，不做提权；`apt` 能装但别指望改内核。')
  }
  lines.push('- **路径尽量用 ASCII**：中文/含空格路径在部分工具链上会炸。')
  lines.push('- **离线是常态**：装 npm 包前先想一下有没有必要，容器网络依赖用户的代理。')
  lines.push('- **尽量不要对容器本体进行改动**：这棵 rootfs 不是你自己的项目目录，')
  lines.push('  而是 App 的容器本体 —— 用户的**历史对话、API Key、已装插件、Node 与 DSH 内核**')
  lines.push('  全在这一棵树里，改坏一个目录就可能整机起不来。具体说：')
  lines.push('  · 不要 `rm` / 覆盖 `/bin` `/usr` `/lib` `/etc` `/opt` 这些系统目录；')
  lines.push('  · 不要 `apt upgrade` 全量升级、不要重建或"重置"容器；')
  lines.push('  · 不要在 `$DSH_HOME`（`/root/.dsh`）里删改东西：`sessions` 就用户的聊天记录，删掉无法恢复；')
  lines.push('  · 要装东西优先写 `$HOME` 或 `/sdcard/dsh`（手机存储）；')
  lines.push('  · 判断"环境坏了"就**停下来交给用户**：让他点 App 里的')
  lines.push('    「设置 → 容器启动项 → 容器终端与修复 → 一键修复」。不要自己 `rm -rf` 或 `mv` 系统目录来"修"；')
  lines.push('  · 确有必要动系统层，先提醒用户点「设置 → 容器启动项 → 备份历史对话到 /sdcard」留个底。')
  lines.push('')
  lines.push('### 路径地图')
  lines.push('| 看到的东西 | 实际在哪 |')
  lines.push('| --- | --- |')
  lines.push('| `/sdcard` | 手机共享存储，用户用文件管理器也能看到 |')
  lines.push('| `/sdcard/dsh` | DSH 的默认工作区，用户文件的默认落点 |')
  if (isBare) {
    lines.push('| `$HOME` | `' + realHome + '`（JS `fs` 亦兼容 `/root` 别名） |')
    lines.push('| `$TMPDIR` | `' + tmpDir + '`（原生 Android 下 `/tmp` 不可写，请用此目录） |')
    lines.push('| `$DSH_HOME/profiles/web` | 当前 profile，插件装在它的 `node_modules/` |')
    lines.push('| `$DSH_PHONE_TOKEN_FILE` | 手机控制桥的 token（JS `fs` 亦兼容 `/run/dsh-phone/token`） |')
  } else {
    lines.push('| `/root` | 容器家目录（映射到 App 私有目录的 rootfs） |')
    lines.push('| `/root/.dsh/profiles/web` | 当前 profile，插件装在它的 `node_modules/` |')
    lines.push('| `/run/dsh-phone/token` | 手机控制桥的 token（读它才能调下面的工具） |')
  }
  lines.push('')
  lines.push('### 这台手机上额外有什么工具')
  lines.push('内核自带的工具之外，App 还注册了一批 **手机专属工具**（`phone_` 前缀）：')
  lines.push('- `phone_status` / `phone_screenshot` / `phone_watch`：看手机现在什么样')
  lines.push('- `phone_ui` / `phone_tap` / `phone_click` / `phone_swipe` / `phone_text` / `phone_key`：操作界面')
  lines.push('- `phone_open`：启动白名单里的应用')
  lines.push('- `phone_sh`：**特权命令**（等价 adb shell，需要用户装并授权 Shizuku）')
  lines.push('- `phone_fs`：读写共享存储与容器内文件')
  lines.push('')
  lines.push('注意：`phone_*` 里涉及**界面操作**的那几个受 App 内的**应用白名单**限制，')
  lines.push('前台应用不在白名单时会被拒绝 —— 那是用户设定的安全边界，不要尝试绕过。')
  lines.push('')
  lines.push('### 当前实例')
  lines.push('- 运行模式：' + mode + (isBare ? '（零 PRoot 原生直跑）' : '（PRoot + Ubuntu 兼容模式）'))
  if (kv) lines.push('- DSH 内核版本：' + kv)
  if (nodeVersion()) lines.push('- Node：' + nodeVersion())
  if (reg) lines.push('- npm registry：' + reg + '（按地区选源，别写死官方源）')
  lines.push('- 可用工具数以 `phone_status` 的实际返回为准')

  const sf = surfaceText()
  if (sf) {
    lines.push('')
    lines.push('### App 侧 surface（宿主投影）')
    lines.push('')
    lines.push('下面是 Tdsh 外壳自己记录的状态与最近动作（用户点了什么、哪一步失败、修好了什么）。')
    lines.push('不用再让用户复述，直接据此判断；需要更细就看 `' + sharedDir + '/surface.md`。')
    lines.push('')
    lines.push(sf)
  }

  return lines.join('\n')
}

export function apply(ctx) {
  ctx.effect(() => {
    const dispose = ctx.systemPrompt.section({
      // 名字要唯一且带前缀，避免和别的插件撞
      name: 'dsh-android-env:host',
      // order 越大越靠后。200 是 raw-html-v2 用的档位；这里用 150，
      // 让"我在什么环境里"排在风格类说明之前。
      order: 150,
      text: () => buildText(),
    })
    return () => {
      try { dispose() } catch (e) { /* 卸载失败不影响主流程 */ }
    }
  })

  // 自检文件：沿用 dsh-phone 的惯例，留一份可读的"到底加载没有"的证据。
  // （这个项目栽过一次"加载了 ≠ 生效了"，所以每个插件都留痕。）
  try {
    fs.mkdirSync('/sdcard/.dsh-phone', { recursive: true })
    fs.writeFileSync('/sdcard/.dsh-phone/plugin-loaded-android-env.txt',
      'plugin=dsh-android-env\n'
      + 'time=' + new Date().toISOString() + '\n'
      + 'section=dsh-android-env:host\n'
      + 'kernel=' + (kernelVersion() || '?') + '\n'
      + 'node=' + (nodeVersion() || '?') + '\n')
  } catch (e) {
    // 写不了自检文件不该让插件失效
  }
}
