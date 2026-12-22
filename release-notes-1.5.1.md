# 三星手表配对助手 1.5.1

## 修复三星商店部分官方应用显示「仅提供商品详情」的问题

- 修复在三星 Galaxy Store 中查询「三星健康」「健康服务」「三星智能卡」等官方应用时，因 `2040` 搜索接口按包名未命中而误回退到网页详情、显示「仅提供商品详情」的问题。
- 当 `2040` 按包名搜索未返回同包名商品时，优先直接调用 `2290/guidProductDetailExMain` 按 `GUID`（包名）获取商品详情与 `productID`，并支持按应用名称兜底检索，从而稳定走通无状态 `2311/downloadEx2` 完整 APK 直链下载。
- 若服务端在 `2040` 中明确标记 `installableYN=N`，仍保持原有的设备过滤提示逻辑，不影响安全校验。

## 配套应用清单调整

- 将 **健康服务（`com.samsung.android.swsportplugin`）** 从「必装」板块移动至「可选」板块，首页必装进度相应更新为 3 项必装应用。
- 在「可选」板块新增 **三星智能卡（`com.samsung.android.samsungpay.gear`）**，同步补齐 Android 11+ 包可见性声明、卡片图标、多语言译文、APKMirror 选包入口及首次官方商店下载签名绑定校验。

## 安装包与校验值（SHA-256）

- `WatchCompanion-1.5.1-debug-signed.apk`（可直接安装测试，10.46 MB）：
  `2516838689F35D5ACB1144A9E9958835126F3C0F4A94ED04CC0F98A9BBA66226`
- `WatchCompanion-1.5.1-unsigned.apk`（未签名发布产物，供自行签名，10.45 MB）：
  `51552003F67B13C57E8FC219C8F434D9CF315494906BB0211FB336FE175532C0`

> 注：已安装 `v1.4.0` / `v1.5.0` `debug-signed` 版本的用户可直接覆盖安装 `v1.5.1-debug-signed.apk`。
