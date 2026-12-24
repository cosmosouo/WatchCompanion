# 星表互联 2.0.2

## Root 版修复与体验增强

- **手表相机控制器无法载入预览画面修复**：
  - 适配 `Galaxy Watch7 Manager`（`watch7plugin 2.2.15`）混淆后的 `CapabilityInfo` 节点读取接口（`j()`）并补充通用 `Set` 反射扫描与相机能力兜底，解决手表相机指令被静默丢弃导致一直卡在「正在载入预览界面...」的问题。
  - 支持在无活动会话时响应手表 `notify-camera-controller-app-resumed` 指令恢复拉起相机取景，并补齐丢包/延后启动诊断日志。
  - 在非三星机型上拦截 `DisplayDeviceListReceiver.onReceive`，避免调用不存在的 `DisplayManager.semGetWifiDisplayStatus()` 导致手表插件崩溃。
- **手表相机取景流畅度升级至 30 FPS**：
  - 将蓝牙实时取景升级为 `640×640 @ 30 FPS / 700 kbps CBR`，启用 `MediaCodec` 实时优先级与低延迟模式，关键帧间隔优化为 2 秒。
  - 将 `PixelCopy` 采样循环移出小米相机 UI 主线程，新增独立蓝牙 RFCOMM 写线程、帧头与帧体单次合并写入以及 2 帧背压控制，实测满帧稳定在 30.0 FPS 且无延迟堆积。
- **拦截 `Galaxy Watch7 Manager` 误报通知提醒**：
  - 修复非三星手机在**已授予系统通知使用权**的情况下，因系统拦截插件后台拉起前台服务而误弹常驻通知「允许 Galaxy Watch7 Manager 通知」（ID `2102`）的问题；仅在确实已授权通知使用权时自动清理并静默拦截该误报弹窗。

## 安装包与校验值（SHA-256）

- `WatchCompanion-2.0.2-lite-release-signed.apk`（Lite 轻量免 Root 版，10.87 MB）：
  `214DBC3AB0B94BFCA64AC5A64E883F100E9231F0443836B2426166F8746B8E94`
- `WatchCompanion-2.0.2-root-release-signed.apk`（Root + LSPosed 完整联动版，11.63 MB）：
  `B9CB895E6F362E58FF74588AAC5403CE5810BAAFA9CF7EF19F4F49F10CE95D86`

> 注：已安装 `v1.4.0`–`v2.0.1` 同签名版本的用户可直接覆盖安装对应版本 APK；Lite 版（`cn.watchcompanion.toolbox`）与 Root 版（`cn.watchcompanion.toolbox.root`）双包名隔离，可按需选择或并存。
