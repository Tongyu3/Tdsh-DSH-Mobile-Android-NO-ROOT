# dsh-mobile-ui

Tdsh（DeepSeek Harness 安卓封装）的**手机界面适配插件**。

把 DSH 的 Web UI 适配成手机竖屏形态：窄屏版式、设置面板「列表 → 详情」两态、
侧栏抽屉、输入框图片点开缩放、添加文件菜单里的「拍照」入口、初始化等待页等。

## 内容来源

`lib/client.js` 由 App 仓库的 `tools/patch.js` **生成**（`plugin\build-tgz.ps1` 打包时
自动拷贝并同步回 assets），不要手改本目录里的 client.js —— 改了也会在下次打包被覆盖。

## 安装

随 Tdsh APK 内置，首次启动自动装入 profile；也可以单独更新：

```sh
dsh plugin --profile web add dsh-mobile-ui-<版本>.tgz
```

更新本插件即可修界面问题，不需要重装 App。

## 兼容性

全内核兼容版本（1.0.3+），适配 **DSH 0.1.x / 0.2.0-rc.x / 0.2.1-rc.x / 0.2.2-rc.x+** 全系列内核：
- 自动识别 DSH 客户端模块加载器（`window.__ModuleLoader__.load`），无加载器时安全降级自启不崩溃；
- 不声明强制 `peerDependencies` / `engines.dsh`，低版本内核的 `dsh-plugin-manager` 不会误拦安装；
- 修复低版本内核（0.1.x / 0.2.0 / 0.2.1）上的外壳首帧竞态、侧栏收起死锁、点空白关闭失效、硬编码 CSS 哈希、设置页顶栏遮挡等问题；
- App 侧兜底注入与插件路径以 `window.__dshMobileUiActive` 互斥，不会重复注册监听器。
