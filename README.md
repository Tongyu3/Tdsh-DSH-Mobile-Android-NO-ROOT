<p align="center">
  <img src="docs/img/showcase/hero-banner.jpg" alt="Tdsh — DeepSeek Harness for Android" width="840" />
</p>

<h1 align="center">Tdsh · DeepSeek Harness for Android</h1>

<p align="center">
  <strong>把 <a href="https://github.com/deepseek-ai">DeepSeek Harness</a>（DSH）完整装进安卓手机里运行的开源本地工作台</strong><br/>
  免 Root · 免电脑 · 免服务器 · 随包支持 <code>DSH 0.4.0-rc.1</code> + <code>Node v24.22.3</code> · 安装包约 <strong>32.5 MB</strong>
</p>

<p align="center">
  <a href="https://github.com/Tongyu3/Tdsh-DSH-Mobile-Android-NO-ROOT/releases">
    <img src="https://img.shields.io/badge/Tdsh-v0.4.10.6--r5.6-4f8cff?style=flat-square" alt="Tdsh Version" />
  </a>
  <a href="https://github.com/Tongyu3/Tdsh-su/releases">
    <img src="https://img.shields.io/badge/Tdsh—su-v0.1.3--su--r5.6%20(零%20proot)-e2c28b?style=flat-square" alt="Tdsh-su Version" />
  </a>
  <img src="https://img.shields.io/badge/DSH%20Kernel-0.4.0--rc.1-82cba5?style=flat-square" alt="DSH Kernel" />
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(arm64--v8a)-2b3137?style=flat-square" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/License-MIT-6e7681?style=flat-square" alt="MIT License" />
</p>

> [!TIP]
> ### ⚡ 双版本选择：正式版 `Tdsh` vs 零 proot 极速版 **[Tdsh—su](https://github.com/Tongyu3/Tdsh-su)**
> 想要摆脱 proot 系统调用开销、体验 **零 Ubuntu 容器、秒级冷启动**？欢迎同步体验独立极速分支 **[Tdsh—su](https://github.com/Tongyu3/Tdsh-su)**：
> - **零 proot 原生直跑**：内置精简 arm64 glibc + busybox，通过 `ld-linux-aarch64.so.1` 直接原速拉起 Node 24 与 DSH `0.4.0-rc.1`；
> - **全套新体验同步**：同样具备全新宇宙极简原生 UI、120Hz 宇宙双模式与自定义 HTML 开屏、Service Worker 系统提醒、跨设备互联 `dsh-anywhere` 与私有目录免 Root 直读（SAF）；
> - **同机并存互不覆盖**：独立包名（`com.dshmobile.su`）、独立端口（`3088 / 3199`）与独立共享目录（`/sdcard/.dsh-su`），可与正式版同时安装使用。
> 👉 仓库与下载：**https://github.com/Tongyu3/Tdsh-su**（[Releases 下载页](https://github.com/Tongyu3/Tdsh-su/releases)）

> [!IMPORTANT]
> ### ⚠️ 非官方声明
> 本项目是**第三方非官方安卓封装**，与 DeepSeek **没有任何隶属、合作或背书关系**。
> "DeepSeek"、"DeepSeek Harness" 等名称归其权利人所有，此处仅用于说明兼容对象。
> 本项目自研代码按 MIT 开源发布，**不提供任何担保**，请自行判断风险。

---

## 界面一览（`v0.4.10.6-r5.6` 宇宙科技 UI · 透明桌宠 · 极简原子岛）

<p align="center">
  <img src="docs/img/showcase/01-cosmic-splash.jpg" width="205" alt="120Hz 宇宙双模式开屏" />
  <img src="docs/img/showcase/02-cosmic-ui.jpg" width="205" alt="全新重构手机权限页与动态品牌头" />
  <img src="docs/img/showcase/03-plugin-market.jpg" width="205" alt="重构后的插件市场" />
  <img src="docs/img/showcase/04-chat-dark.jpg" width="205" alt="真机深色主对话界面" />
</p>

<p align="center">
  <sub>左起：120Hz 宇宙开屏动画 · 手机权限页与 120Hz 动态 OrbitView 品牌头 · 新版插件市场 · 真全屏深色对话实机截图</sub>
</p>

---

## 这是什么

一个将「`proot` / 极速零 `proot` 双引擎 + `Node v24.22.3` + `DSH 0.4.0-rc.1` + 定制移动端 WebView 与原生能力桥」打包进单个 APK 的本地 AI 工作台：

```text
┌─────────────────────────── Tdsh 安卓客户端 (免 Root) ───────────────────────────┐
│  MainActivity (120Hz 宇宙 / 自定义 HTML 开屏 + WebView 真全屏 + 底部设置抽屉)    │
│       │                                                                         │
│       ├─► http://127.0.0.1:3080  (DSH 0.4.0-rc.1 Web UI + dsh-mobile-ui@1.0.16) │
│       ├─► DshService 前台保活 + PureKernelInstall (纯 Java 零 SIGBUS 并发直装)   │
│       │       └─ 兼容 proot / 极速零 proot ── Node v24.22.3 + su-preload.cjs    │
│       ├─► PhoneBridge (127.0.0.1:3099，随机 token 只读挂载)                      │
│       │       └─ 无障碍/Shizuku 手机控制 · /notify · /splash · /net/resolve      │
│       └─► 透明桌宠 & 极简原子岛 · 静默语音气泡 (SenseVoice) · 本地 TTS (sherpa) │
└─────────────────────────────────────────────────────────────────────────────────┘
```

**首次启动**会自动下载并部署运行环境与最新 DSH `0.4.0-rc.1`（纯 Java 8 线程直装，彻底绕开 Android 16 / proot 下 `npm install` 的 `SIGBUS` 崩溃），约 1~3 分钟；之后热启动 `< 0.5s` 秒开，覆盖升级**不丢容器、不丢历史会话、不丢 API Key 与插件**。

<p align="center">
  <img src="docs/img/showcase/05-dual-edition.jpg" width="460" alt="Tdsh 正式版与 Tdsh—su 零 proot 极速版对比" />
</p>

---

## 核心特性

### 1. 全新极简宇宙科技原生 UI & 开屏定制
- **全套原生页面重构与精简内页**：引入 `OrbitView`、`LineIcon`、`Panels` 与 `InnerSettings` 原生组件体系，深空玄黑 / 暖纸白双主题无缝切换，重构「容器启动项」「手机权限」「初始化启动终端」「32dp 圆角设置底部抽屉」及精简后的运行模式、外观与浮窗设置页（轻点即可展开说明与参数，保留经典布局）。
- **120Hz 动态品牌头 & 宇宙双模式开屏**：`OrbitView` 与 `TdshSplashView` 均由 `Choreographer` 驱动（省电模式自动降帧、不可见自动停帧），支持「宇宙色彩 / 黑白简约」双风格切换与全屏实时预览。
- **自定义 HTML 开屏（支持用户上传与 AI 现场编写）**：可在设置中上传任意单文件 `.html` 或一键生成内置 120Hz 星云示例；同时开放 `/splash` 控制桥与 `phone splash` 命令，**可直接在对话里让智能体按需求设计并修改开屏动画**。
- **35+ 款自适应桌面图标**：默认采用居中校准的「宇宙航迹鲸鱼」，提供 3 款轨道鲸鱼变体及 30+ 款社区投稿图标（含「肥鱼」「暗夜鲸尾」等）。

### 2. 专为手机打磨的 DSH 0.4.0 主界面体验
- **DSH `0.4.0-rc.1` 深度适配与移动端设置导航（`dsh-mobile-ui@1.0.16`）**：设置页支持实时搜索插件、一键返回目录与切回经典版，返回设置目录时自动保留搜索词与滚动位置，并优化窄屏下演示文稿等工程操作排布。
- **多模型与中转站入口扩展**：「模型与中转站」内置 DeepSeek、OpenAI、Gemini 官方 API 配置，并提供 ChatGPT 套餐登录实验入口与独立 Antigravity 工具入口。
- **真全屏、丝滑手势与原生能力桥**：默认全屏壁纸穿透状态栏零黑条，支持隐藏状态栏、前台常亮与平板顶部安全区；支持左半屏右滑呼出抽屉、键盘弹出一点直发、点 `+` 不误弹键盘；补齐 `window.Notification` 与页面侧 Service Worker 通知桥（支持 `dsh-notify-me`）、免手势语音/朗读播放、`navigator.share` 分享桥与原生剪贴板兜底。

### 3. 透明桌宠、极简原子岛、静默语音与离线朗读
- **「大肥鱼」透明桌宠（`PetMotion` / `PetSkin`）**：无底框透明桌宠自由拖动定位，支持导入自定义图片与按状态自动换装；内置呼吸、眨眼、摆尾、拖动反馈与任务完成欢呼动效（自定义图片支持轻微浮动，省电或关闭动画自动停帧）；**桌宠默认显示任务气泡**，轻点桌宠隐藏/恢复、轻点气泡收起，任务变化与重启后均记住选择。
- **极简原子岛（`HudOverlayService` / `IslandMotion`）**：与桌宠/悬浮球二选一互斥，收起态为 36dp 深黑灰紧凑胶囊，展示圆形头像、短状态、进行中等宽计时与完成薄荷绿小勾，配合硬件加速轮廓收放动效与后端 SSE 流权威状态同步（消除空闲误报并联动审批通知）；展开查看任务详情与来源，随时可切回经典胶囊。
- **任意界面长按静默语音下指令**：在其他 App 中长按原子岛或桌宠，屏幕正下方弹出极简语音/文字气泡（全程不跳回主界面），支持硬件真麦收音 + SenseVoice 本地离线中文转写。
- **四引擎语音朗读（TTS）**：支持系统语音、**本地离线开源模型**（`sherpa-onnx`：内置纳西妲 ZipVoice 零样本克隆音色，也可粘贴任意 VITS / Matcha / ZipVoice 链接导入，按需加载、用完 3 分钟自动卸载防发烫）、云端 OpenAI 兼容 TTS 与自定义 GPT-SoVITS 接口。

### 4. 硬核底层自愈、多模式运行与安全边界
- **纯 Java 零 SIGBUS 内核引擎 + 自动热修补**：668 包精确锁表（3,053 条依赖边 0 冲突）8 线程直装 `DSH 0.4.0-rc.1` + 无损迁移 `Node v24.22.3`；支持容器运行模式安全切换（含兼容 PRoot 与零 PRoot 极速模式，老 PRoot `.l2s.` 插件透明兼容），内置 `dsh-system-prompt` `order` 热修补与官方直连 DSML 异常工具标记兜底提示。
- **自动修复、钩子体检与容器终端**：内置 11 项钩子体检、一键快速修复（不联网）、深度修复、历史对话一键打包备份/无损还原、退出黑匣子 `crash-last.log` 与熔断自动恢复；容器终端支持真实退出码、Node `fetch` 网络自检与一键中止；WebView 渲染进程退出时单独重建页面。
- **网络与 DNS 加固**：容器 DNS 采用 `timeout:1 attempts:1`、支持「公共 DNS 优先」与宿主 `/net/resolve` 兜底，切网自动回收僵尸连接。
- **权限边界清晰的手机控制与扩展**：无障碍（支持 4 秒自动重挂守护）或 Shizuku 直接命令双后端，严格白名单隔离；内置 20,524+ 插件市场与插件崩溃自动安全模式；共享存储日志统一自动脱敏 `token=****`；支持可选的**手机感知 `/body/now`**（默认关闭，只读元数据）与**本地启动扩展**（默认关闭，支持 `~/.dsh/.env.user` 与 `~/.dsh/preload.user.cjs`）。

---

## 安装与文档

普通用户直接前往 [**Releases**](../../releases) 下载最新的 `Tdsh-*.apk`，传到手机点击安装即可（同签名直接覆盖升级，保留全部数据）。

| 文档 | 内容说明 |
|---|---|
| [docs/安装与使用说明.md](docs/安装与使用说明.md) | 图文安装教程、vivo 超级守护处理、API Key 配置与常见问题排查 |
| [docs/插件市场说明.md](docs/插件市场说明.md) | 插件搜索/安装/卸载、安全边界与插件安全模式自救 |
| [docs/Shizuku授权教程.md](docs/Shizuku授权教程.md) | 免电脑完成 `WRITE_SECURE_SETTINGS` 一次性授权 |
| [docs/第三方插件清单.md](docs/第三方插件清单.md) | 第三方插件清单与免责声明 |
| [CHANGELOG.md](CHANGELOG.md) | 完整逐版本更新日志（`v0.1.x` → `v0.4.10.6-r5.6`） |

### 限制与注意事项（安装前建议先看）

| 项目 | 说明 |
|---|---|
| **架构与系统** | 仅 `arm64-v8a`，支持 Android 7.0+（`minSdk 24`） |
| **安装包体积** | 约 **32.5 MB**（内置精简 arm64 glibc 极速运行时、`sherpa-onnx` 离线语音库压缩打包与透明桌宠素材，功能零删减） |
| **`targetSdk` 固定 28** | Android 10+ 的 W^X 策略禁止 `targetSdk >= 29` 执行私有目录二进制（与 Termux 相同），因此只能侧载分发、无法上架 Google Play |
| **微信 / QQ 自动化限制** | 这两款应用主动对无障碍与 `uiautomator` 屏蔽控件树；vivo/iQOO 厂商会强制关闭无障碍开关（完成一次性授权后 App 会自动补回，其他应用不受影响） |
| **首次运行** | 需联网下载约 150 MB 运行环境与 DSH 内核，并自备 DeepSeek API Key（或中转站） |

> **无障碍自动守护一次性授权命令**（重启与升级后永久有效；无电脑可按 [Shizuku 教程](docs/Shizuku授权教程.md) 操作）：
> ```bash
> adb shell pm grant com.dshmobile.probe android.permission.WRITE_SECURE_SETTINGS
> ```

---

## 从源码构建

需要 **JDK 17** 与 Android SDK（`compileSdk 36`、`build-tools 36.0.0`）。

```bash
git clone https://github.com/Tongyu3/Tdsh-DSH-Mobile-Android-NO-ROOT.git
cd Tdsh-DSH-Mobile-Android-NO-ROOT

# 指定 Android SDK 路径
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# 构建 Tdsh 正式版 Release APK
./gradlew assembleTdshRelease
# 产物：app/build/outputs/apk/tdsh/release/app-tdsh-release.apk
```

> [!NOTE]
> - 构建本地语音模块需自行放入 `app/libs/sherpa-onnx.aar`（约 47 MB，由 [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) v2.0.1 Android 官方包的 `arm64-v8a` `jniLibs` + `classes.jar` 组成，不随仓库分发）。
> - 仓库不含任何签名密钥；如需自签发布包，请在项目根目录配置 `keystore.properties`（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`）。
> - 中国大陆网络下 Gradle Wrapper 默认使用腾讯镜像，境外可按需改为官方 `services.gradle.org`。

### 核心源码目录速查

| 路径 | 职责 |
|---|---|
| `app/src/main/java/.../Env.java` / `DshService.java` / `ExpressSuRuntime.java` | 容器环境与运行模式路由、前台监督保活、插件部署与端口管理 |
| `app/src/main/java/.../PureKernelInstall.java` / `KernelUpgrade.java` | 纯 Java 零 SIGBUS 668 包并发安装器、DSH `0.4.0-rc.1` 清单与热修补 |
| `app/src/main/java/.../ContainerRepair.java` / `Hooks.java` / `Healthy.java` | 自动修复、11 项钩子体检、配置健康快照与黑匣子熔断 |
| `app/src/main/java/.../MainActivity.java` / `PhoneBridge.java` | 真全屏 WebView、Service Worker/通知桥、`/splash` 与本机控制桥 |
| `app/src/main/java/.../Ui.java` / `OrbitView.java` / `Panels.java` / `InnerSettings.java` | 宇宙极简原生 UI 组件库、120Hz 动态品牌头、32dp 底部设置抽屉与精简内页 |
| `app/src/main/java/.../TdshSplashView.java` / `CustomSplash.java` / `CustomSplashView.java` | 120Hz 宇宙双模式开屏与自定义 HTML 开屏引擎 |
| `app/src/main/java/.../BallView.java` / `BallWindow.java` / `PetMotion.java` / `PetSkin.java` | 「大肥鱼」透明桌宠、呼吸/眨眼/摆尾/欢呼动效、自定义换装与气泡记忆 |
| `app/src/main/java/.../HudOverlayService.java` / `IslandMotion.java` / `VoiceCommandOverlay.java` | 极简原子岛（硬件加速动效与 SSE 同步）与任意界面长按静默语音气泡 |
| `app/src/main/java/.../Providers.java` / `Relay.java` / `ChatGptLogin.java` / `AntigravityEntry.java` | DeepSeek / OpenAI / Gemini API、中转站、ChatGPT 套餐与 Antigravity 工具入口 |
| `app/src/main/java/.../Tts.java` / `TtsLocal.java` / `TtsModels.java` | 四引擎朗读与 `sherpa-onnx` 本地离线语音推理 |
| `tools/patch.js` & `app/src/main/assets/su-preload.cjs` | 移动端前端适配补丁真源与全模式运行时/SSE 状态/DNS 预加载层 |
| `plugin/` | 随包开源插件源码（`dsh-mobile-ui@1.0.16`、`dsh-android-env@1.0.3`、`dsh-phone`、`dsh-tts` 等） |

---

## 隐私与安全边界

- **本地直连，无自建中转服务器**：API Key 仅保存在 App 私有目录（`0600`），由本地容器内 DSH 直接请求目标模型接口；共享目录日志与 `surface.md/json` 自动脱敏。
- **控制桥最小权限**：仅监听回环地址 `127.0.0.1:3099`，强制随机 token 校验（只读挂载进容器，不落共享存储）。
- **显式授权开关**：无障碍严格受限于手动勾选的白名单应用；「手机感知 `/body/now`」与「本地启动扩展」均默认关闭。

## 贡献者 / Contributors

感谢参与本项目共建与协作开发的贡献者：

<table>
  <tr>
    <td align="center">
      <a href="https://github.com/Tongyu3">
        <img src="https://github.com/Tongyu3.png?size=80" width="64" height="64" style="border-radius:50%" alt="Tongyu3" /><br/>
        <sub><b>Tongyu3</b></sub>
      </a><br/>
      <sub>项目发起与维护</sub>
    </td>
    <td align="center">
      <a href="https://github.com/agui1771">
        <img src="https://github.com/agui1771.png?size=80" width="64" height="64" style="border-radius:50%" alt="agui1771" /><br/>
        <sub><b>agui1771</b></sub>
      </a><br/>
      <sub>核心贡献者 / 协作开发</sub>
    </td>
  </tr>
</table>

## 许可证

- 本仓库自研代码：**MIT**，见 [LICENSE](LICENSE)
- 随包第三方二进制（**proot 为 GPLv2**、**sherpa-onnx / ONNX Runtime 为 Apache-2.0** 等）：见 [THIRD-PARTY.md](THIRD-PARTY.md) 与 [LICENSES/](LICENSES/)

---

# English

**Run [DeepSeek Harness](https://github.com/deepseek-ai) (DSH) natively on an Android phone — no PC, no server, no root.**

> **⚠️ Unofficial:** This is an independent, unofficial Android packaging and is **not affiliated with, endorsed by, or connected to DeepSeek**. Provided as-is under MIT with no warranty.

- **Latest Release:** `Tdsh v0.4.10.6-r5.6` (`arm64-v8a`, Android 7.0+, **~32.5 MB** APK) bundling **`DSH 0.4.0-rc.1`**, **`dsh-mobile-ui@1.0.16`**, and **`Node v24.22.3`**.
- **Zero-proot Edition:** Looking for instant startup without proot/Ubuntu? Check out the sibling repo **[Tdsh—su](https://github.com/Tongyu3/Tdsh-su)** (`v0.1.3-su-r5.6`), which runs Node 24 + DSH `0.4.0-rc.1` directly on a patched arm64 glibc and coexists cleanly alongside Tdsh.
- **Highlights:**
  - **Transparent Whale Pet & Minimalist Dynamic Island:** Frameless draggable pet with breathing, blinking, tail-wagging, and task-completion cheer animations, custom image skins, and persistent tap-to-toggle bubble memory; paired with a sleek 36dp Dynamic Island with hardware-accelerated transitions, live elapsed timer, SSE-backed task status sync, and classic capsule fallback.
  - **Redesigned Cosmic Minimalist Native UI & Simplified Settings:** Animated 120Hz `OrbitView` header, 32dp rounded bottom settings drawer, streamlined inner settings pages, dark/light themes, 35+ adaptive launcher icons, and `dsh-mobile-ui@1.0.16` settings navigation with plugin search.
  - **120Hz Dual-Mode & Custom HTML Splash:** Upload your own `.html` splash animation or ask the in-app AI agent to author/edit it via `phone splash`.
  - **Pure-Java Zero-SIGBUS Kernel Installer & Multi-Provider Setup:** Verified 668-package lock manifest for `DSH 0.4.0-rc.1`, atomic swap, DSML/order hotfixes, 11-point hook health checks, one-tap backup/restore, plus OpenAI / Gemini official API, ChatGPT plan experimental login, and Antigravity tool entries.
  - **Mobile-First Chat, Voice & TTS:** Edge-to-edge fullscreen, left-edge swipe history drawer, 1-tap send while IME is open, Service Worker & `window.Notification` bridge (`dsh-notify-me`), silent bottom voice bubble (SenseVoice offline ASR), and 4-engine TTS (`sherpa-onnx` on-device models included).
- **Install:** Download `Tdsh-*.apk` from [Releases](../../releases).
- **Build:**
  ```bash
  echo "sdk.dir=/path/to/Android/Sdk" > local.properties
  ./gradlew assembleTdshRelease
  ```
  *(Place arm64 `app/libs/sherpa-onnx.aar` from official sherpa-onnx v2.0.1 before building; `targetSdk` is intentionally pinned to **28** due to Android 10+ W^X restrictions, sideload only.)*
