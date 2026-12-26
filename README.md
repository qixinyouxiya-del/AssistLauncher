# 一键唤醒 (Assist Launcher)

面向普通消费者的轻量化 Android 数字助理快捷唤醒与设置工具。

- 无需 Root · 无需 Shizuku · 无需 ADB · 无广告 · 不联网 · 不采集屏幕内容
- 不占用系统默认数字助理位置，动态读取并唤醒当前系统默认数字助理（不绑定特定 AI 应用）
- 默认采用实机验证通过的方案 13（透明中转 Activity + `Activity.showAssist(Bundle())`），保留当前正在使用的前台应用界面

## 产品特性

- **极简主界面**：展示当前系统默认数字助理（真实图标、应用名称、三态读取状态）、「立即唤醒」主按钮及四个直观快捷入口（添加控制中心磁贴、添加桌面快捷方式、更换默认数字助理、无法正常唤醒？），主界面不含开发者技术信息。
- **三步新手引导**：首次启动通过「选择你的 AI 助理 → 试试你的数字助理（由用户自行确认实际效果）→ 添加快捷入口」一分钟完成配置，支持跳过、返回及在设置中随时重看。
- **控制中心磁贴一键添加 + 图文教程**：优先调用 Android 13+ 官方 `StatusBarManager.requestAddTileService()` 请求系统弹窗添加「唤醒助理」磁贴；系统不支持、用户取消或厂商拦截时自动降级展示 4 步本地矢量示意图教程及常见国产系统提示。
- **实机验证优先的故障排查**：最高优先级提供「将默认数字助理改为『无』后再切回原助理」动态步骤指引（跳转前暂存原助理名称），并提供打开当前助理应用、重启建议与高级兼容方案入口。
- **高级设置与调试完整保留**：二级设置菜单中的「高级设置与调试」完整保留全部 13 种唤醒方案、16 路隐藏默认助理设置入口探测、已安装助理扫描、深扫隐藏 Activity、可选 Shizuku 增强及三维度诊断日志。
- **Material Design 3**：支持深浅色模式、Android 12+ 动态取色（Material You）、系统字体缩放与平板/横屏宽屏适配。

## 下载安装

前往本仓库的 **Releases** 页面下载最新已编译 APK（当前版本 `v2.5.0`）。

## 权限与隐私

- **无网络权限**：不联网、无统计埋点、无广告、无账号系统。
- **不采集屏幕内容**：不申请无障碍服务、悬浮窗、通知监听或应用使用情况权限。
- **`QUERY_ALL_PACKAGES`**：仅用于读取当前默认数字助理的应用图标/名称，以及在「高级设置与调试」中按需扫描已安装助理与厂商隐藏设置入口（冷启动不执行全量扫描）。
- **`moe.shizuku.manager.permission.API_V23`**：由可选的 Shizuku API 依赖合并，仅用于「高级设置与调试」中的 Shizuku 兼容方案，未安装 Shizuku 不影响默认唤醒功能。

## 本地构建

环境要求：JDK 17、Android SDK（`compileSdk = 35`、`minSdk = 24`、`targetSdk = 35`）。

```bash
gradle testDebugUnitTest assembleDebug assembleRelease
```

- Release APK 支持通过在项目根目录创建未追踪的 `signing.properties`（配置 `storeFile` / `storePassword` / `keyAlias` / `keyPassword`）进行正式签名；未提供时回退到本地默认签名配置。

## 开源许可

本项目代码基于 [MIT License](LICENSE) 开源。

项目中使用的第三方开源组件：
- AndroidX / Material Components / Kotlin Standard Library — Apache License 2.0
- Shizuku API & Provider (`dev.rikka.shizuku`) — MIT License
- JUnit 4 (仅单元测试) — Eclipse Public License 1.0
