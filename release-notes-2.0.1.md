# 星表互联 2.0.1

## 通用优化（Lite & Root）

- **三星应用市场详情页解析兼容**：`StoreListing` 补齐 `galaxystore.samsung.com/detail/<id>` 与 `apps.samsung.com/appquery/appDetail.as?appId=<id>` 双链接格式兼容，便于直接解析三星健康监测器（SHM）等官方商店页面。
- **商店版本低于本机时的提示优化**：当查询到的商店版本低于本机已安装版本时，列表项与详情弹窗均改为清晰柔和的状态提示，避免误判为异常或报错。

## Root 版修复与体验增强

- **手表相机控制器恢复引导**：在「系统联动 → 手表相机控制」新增常驻入口「如何开启 / 恢复手表『相机控制器』」，说明首次未启用模块配对导致手表端被停用的原因与重置恢复步骤，并提供一键打开 Galaxy Wearable、小米相机及 Galaxy Watch 插件「附近设备」权限入口。
- **小米闹钟法定工作日 / 节假日 / 轮班同步修复**：支持小米时钟 `daysofweek` 扩展位 `128`（法定工作日）、`256`（法定节假日）与 `512`（轮班），按小米时钟计算的下一次精确响铃时间可靠同步至手表闹钟队列。
- **小米运动健康设备页显示修复**：适配小米运动健康 `3.62.0` 协程刷新流程（`OtherDeviceTabV4ViewModel$updateDeviceItemsOnMain$1`），在「设备」页正确显示 Galaxy Watch 卡片、在线连接状态与实时电量。
- **Extend Unlock（可信设备解锁）一键拉起修复**：优先通过 Root 拉起 `com.google.android.gms/.trustagent.TrustAgentSearchEntryPointActivity`，解决在 HyperOS 上点击「打开 Extend Unlock」无响应的问题。

## 安装包与校验值（SHA-256）

- `WatchCompanion-2.0.1-lite-release-signed.apk`（Lite 轻量免 Root 版，10.87 MB）：
  `17B8942329A77D39A4E1C2472ED7AF854ED20D7838BC90A0184CC0994197EF70`
- `WatchCompanion-2.0.1-root-release-signed.apk`（Root + LSPosed 完整联动版，11.62 MB）：
  `D85055D1A08E102CF19279BB875981AED3CBDDCFB7874663986CFF8F77CFE057`

> 注：已安装 `v1.4.0`–`v2.0.0` 同签名版本的用户可直接覆盖安装对应版本 APK；Lite 版（`cn.watchcompanion.toolbox`）与 Root 版（`cn.watchcompanion.toolbox.root`）双包名隔离，可按需选择或并存。
