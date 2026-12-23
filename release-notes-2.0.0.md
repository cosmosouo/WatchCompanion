# 星表互联 2.0.0

## Lite / Root 双版本架构（双包名隔离）

- **星表互联 Lite**（`cn.watchcompanion.toolbox`，Android 9+）：轻量化免 Root 版本，完整保留三星穿戴配套应用查更下载、多源自动切换与历史版本回退、Shizuku/Dhizuku 静默安装、一键权限配置、应用内系统通知使用权管理与通用后台保活，不含任何 Root / Xposed 依赖。
- **星表互联 Root**（`cn.watchcompanion.toolbox.root`，Android 13+，需 Root + LSPosed）：在包含 Lite 版全部功能的基础上，新增「系统联动」与「健康生态」两大页面，并集成 WatchSync 深度联动与健康兼容模块。

## 通用优化（Lite & Root）

- **应用更新页官方图标**：为三星健康、三星智能穿戴、Wear OS 中国版、健康服务、健康监测器、S换机助手、三星智能卡与手表型号插件加载本机官方应用图标并保留统一圆角裁剪。
- **系统通知使用权应用内直管**：权限设置页直接展示各配套应用的通知使用权状态，支持 Shizuku / Root 一键开关，无需反复跳转系统设置页。
- **滚动位置保持**：修复切换开关刷新列表时页面自动跳回顶部的问题。

## Root 版核心联动与健康生态

- **系统联动**：支持通知增强、闹钟/世界时钟/睡眠作息、勿扰模式、日历、小米笔记备忘录、短信同步与保护、小米天气同步、手表相机控制器（蓝牙取景与快门）、小米耳机状态与控制、媒体与录音传输、设备中心与电量桥接。
- **健康生态**：支持三星健康区域解锁、中国地图与实验室功能、三星健康监测器（SHM）非三星手机兼容与血压/ECG/IHRN/睡眠呼吸暂停解锁、小米健康/体脂秤数据桥接，以及三星健康服务（`swsportplugin`）兼容。
- **纯净自包含**：已移除依赖第三方模块（`HyperModes`、`SroutineSpoofer`）的入口，全部功能由本应用内建实现。
- **真机稳定性修复**：
  - 小米笔记被强杀后台时自动回退最近缓存快照，避免 `watch7plugin` 崩溃或清空手表待办。
  - 适配 HyperOS 4 小米天气 `18.0.1.4-R` 原生 Rust Provider，通过 Root 全局命名空间安全镜像读取天气数据库并推送手表。
  - 兼容 SHM `1.5.3.011`（`oj.c`/`pj.b`），并在检测到失效 Keystore 密钥导致的 `AEADBadTagException` 时自动安全归档旧库（不删除）并重建可用密钥。
  - 修正 Watch7 相机控制器 `CamCtrlEnableSender` 拦截与蓝牙地址回退解析，收敛被手表固件拒绝的 `app_enable` 重试。

## 安装包与校验值（SHA-256）

- `WatchCompanion-2.0.0-lite-release-signed.apk`（Lite 轻量免 Root 版，10.87 MB）：
  `84F8D15840EDFE9EAB750BC125A7D82800799459A71FABA77C02DD39C6C15E65`
- `WatchCompanion-2.0.0-root-release-signed.apk`（Root + LSPosed 完整联动版，11.61 MB）：
  `17F7EC3F44684573A9CE40630BBE1DFAC725D8EB93CA4269CBA27861761E2BC4`

> 注：已安装 `v1.4.0`–`v1.6.0` 原签名版本的用户可直接覆盖安装 `WatchCompanion-2.0.0-lite-release-signed.apk`；Root 版使用独立包名 `cn.watchcompanion.toolbox.root`，可与 Lite 版隔离安装。
