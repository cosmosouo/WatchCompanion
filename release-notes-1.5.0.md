# 三星手表配对助手 1.5.0

## 桌面图标优化

- 将应用启动图标重构为标准 Android `<adaptive-icon>`（满幅 `#161D27` 背景层、符合 66dp 安全区规范的金 Ivory 表盘前景层、以及 Android 13+ `<monochrome>` 单色主题图标层），并在清单中补充 `android:roundIcon`，彻底消除非三星及各类主流手机桌面上的图标白边。

## 六大新功能（参考 `BeiChen-CN/Trove` 并获作者授权）

### 1. 流量下载提醒与仅非计费网络暂停续传
- Android 在移动数据或计费网络下开始下载前弹出确认框，明确展示本次下载的应用数量与预计大小，支持「继续下载」或「取消」。
- 支持在设置中开启「仅非计费网络下载」：下载过程中若网络切换为计费网络，立即暂停并保留 `.part` 续传文件与进度记录；恢复非计费网络后在「应用更新」页通过「已暂停下载」卡片使用 HTTP `Range` 续传，续传完成后仍执行完整文件摘要与签名校验。

### 2. 全场景安装器支持
- 新增「安装器设置」面板，支持在 5 种安装通道间自由切换：
  - 系统标准 `PackageInstaller`
  - **Shizuku** 免 Root 静默安装（结合 `HiddenApiBypass` 调起特权安装会话）
  - **Dhizuku** 免 Root 静默安装（接入 `Dhizuku-API 2.5.1`）
  - **Root** 静默安装（`pm install-create` / `install-write` / `install-commit` 流式写入）
  - **第三方安装器交接**（自动扫描本机 APK 安装器并支持单包与多包 `ClipData` URI 授权交接）

### 3. 历史版本回退
- 接入 **HAIS 历史库**、**豌豆荚历史库**与 **APKMirror** 入口，支持按版本号追溯、分页浏览并下载历史版本 APK。
- 应用详情页（Galaxy / 应用宝 / Play）与历史版本页（HAIS / 豌豆荚 / APKMirror）均可直接切换版本来源。
- 下载历史版本回退包时保持严格的包名与发布者签名校验，仅针对明确发起的历史回退释放同/低版本降级限制。

### 4. 主题自定义
- 新增完整主题自定义面板：支持跟随系统 / 浅色 / 深色、**AMOLED 纯黑**（`#000000` 画布）、默认 / Monet / **自定义种子色**（10 组精选色块 + `#RRGGBB` 十六进制输入）。
- 内置 9 种 Material 调色盘风格（`TONAL_SPOT`、`NEUTRAL`、`VIBRANT`、`EXPRESSIVE`、`RAINBOW`、`FRUIT_SALAD`、`MONOCHROME`、`FIDELITY`、`CONTENT`）以及 **2021 / 2025 色彩规范**切换。

### 5. 设置项搜索
- 顶部栏新增「设置」入口，内置即时搜索框，可实时筛选全部常用开关、更新源、安装器、主题与语言设置项，无匹配项时显示清晰空态提示。

### 6. 应用语言切换
- 支持在设置中自由切换「跟随系统」、简体中文、繁體中文（台灣）、繁體中文（香港）与 English，切换后即时生效（本项目为纯 Android 客户端，语言配置适用于 Android 端）。

## 安装包与校验值（SHA-256）

- `WatchCompanion-1.5.0-debug-signed.apk`（可直接安装测试，10.46 MB）：
  `8EA4C66862E4ECBB150B487833A001BC5B88AB2C40FD170608640DFC4A6A3C8A`
- `WatchCompanion-1.5.0-unsigned.apk`（未签名发布产物，供自行签名，10.45 MB）：
  `60422F9BE793D75DCE578768BD49A7F95F784B3115F10D05CE1D06BE45CA36C1`

> 注：此前使用自定义密钥或不同签名安装旧版本的用户，若安装 `debug-signed` 版本需先卸载旧版本或自行对 `unsigned` 包重签名。
