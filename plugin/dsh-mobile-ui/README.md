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

要求内核 0.2.1-rc.3 及以上（带客户端模块系统）。App 侧在插件未安装/未加载时
会用内置注入兜底，两条路径互斥（以 `window.__dshMobileUiActive` 标记判重）。
