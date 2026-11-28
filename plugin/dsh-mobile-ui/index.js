// dsh-mobile-ui —— Tdsh 手机界面适配（客户端补丁的宿主侧壳）。
//
// 真正的界面适配在 lib/client.js（浏览器侧，由 dsh 的客户端模块系统
// 通过启动图自动加载）；这个 Node 侧入口只负责把插件挂进 profile，
// 让包成为 Loader 条目 —— 客户端启动图只收 Loader 条目里声明了
// dsh.client 的包，纯依赖装不进图。
//
// 为什么要有这个壳还"什么都不做"：bundle 层的入口必须能被 import，
// 导入失败（ERR_PACKAGE_PATH_NOT_EXPORTED）会让整个条目失活，
// 客户端代码也就不会被服务 —— 这两个坑都实测踩过。
export const name = 'mobile-ui'
export function apply(ctx) { /* 纯标记入口：无服务端行为 */ }
