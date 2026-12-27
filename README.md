# 星表互联

适用于 Android 9 及以上的非三星手机。配套应用独立安装，手表的配对操作仍在三星智能穿戴中完成。

## 下载

[前往 GitHub Releases 下载 APK](https://github.com/cosmosouo/WatchCompanion/releases)

自 **v2.0.0** 起提供双版本（双包名隔离，可按需选择）：

- **星表互联 Lite**（`cn.watchcompanion.toolbox`，Android 9+）：轻量化免 Root 版本，专注三星穿戴配套应用查更下载、Shizuku/Dhizuku 静默安装、一键权限配置、通知使用权管理与通用后台保活。已安装 `v1.4.0`–`v1.6.0` 原签名版本的用户可直接覆盖升级。
- **星表互联 Root**（`cn.watchcompanion.toolbox.root`，Android 13+，需 Root + LSPosed）：在完整包含 Lite 版全部功能的基础上，新增「系统联动」与「健康生态」模块，深度整合通知/闹钟/睡眠/勿扰/日历/备忘录/短信/天气/相机/小米耳机/媒体等手表联动能力，以及三星健康区域与实验室解锁、SHM 血压/ECG/睡眠呼吸暂停兼容、小米健康/体脂秤数据桥接与 HyperOS 4 适配。

检查更新、下载应用、查看配对指引和打开系统设置均可直接使用。批量配置权限与通用后台保活需要先启动 Shizuku 13 或更高版本；静默安装支持 Shizuku、Dhizuku 与 Root；小米 HyperOS 省电策略「无限制」与进程冻结检测支持 Root 一键执行与回滚恢复。

「应用更新」按以下顺序显示下载清单。首页进度统计三项必装应用，「检查全部更新」同时检查可选应用和已识别的型号插件。

| 分组 | 应用 | Android 包名 |
| --- | --- | --- |
| 必装 | 三星健康 | `com.sec.android.app.shealth` |
| 必装 | 三星智能穿戴 | `com.samsung.android.app.watchmanager` |
| 必装 | Wear OS by Google 谷歌（中国版） | `com.google.android.wearable.app.cn` |
| 可选 | 健康服务 | `com.samsung.android.swsportplugin` |
| 可选 | 健康监测器 | `com.samsung.android.shealthmonitor` |
| 可选 | S换机助手 | `com.sec.android.easyMover` |
| 可选 | 三星智能卡 | `com.samsung.android.samsungpay.gear` |

## 界面预览

<img src="docs/updates-light.png" width="280" alt="浅色模式下的应用更新页"> <img src="docs/access-dark.png" width="280" alt="深色模式下的权限设置页">

点右上角的外观按钮可切换主题模式、AMOLED 纯黑、种子色、9 种 Material 调色盘风格与 2021 / 2025 色彩规范；点「设置」可即时搜索开关、更新源、安装器与语言设置。数字排版、触控区域和底部导航动效参考了 [UI Notes](https://ui.im0o.top/)。

## 新增特性（v1.5.0）

- **流量下载提醒与断点续传**：在移动数据或计费网络下开始下载前弹窗确认并显示应用数量与预计大小；开启「仅非计费网络下载」后，网络切换为计费网络时自动暂停并保留 `.part` 续传数据，回到非计费网络后可通过 HTTP Range 继续下载并执行完整校验。
- **全场景安装器支持**：支持系统标准 PackageInstaller、Shizuku 免 Root 静默安装、Dhizuku 免 Root 静默安装、Root 静默安装以及第三方安装器交接（自动发现设备上的安装器应用，支持单包与多包分包传递）。
- **历史版本回退**：支持 HAIS、豌豆荚、Aptoide 历史库以及 APKMirror 手动选包。三星健康、三星智能穿戴、健康监测器与 S 换机助手在首选历史库首屏无结果或请求失败时，可点「仅本次使用 Aptoide」，不改首选项。豌豆荚首屏加载时就可以临时切换，无需等待超时。只有开启「自动尝试 Aptoide」后才会自动回退。分页失败保留原列表和重试位置，不混用来源。选定 Aptoide 版本后核对包名、版本、文件大小、摘要及发布者，再下载并核验实际 APK 签名。
- **主题自定义**：支持跟随系统 / 浅色 / 深色、AMOLED 纯黑（`#000000`）、默认 / Monet / 自定义十六进制种子色、9 种 Material 调色盘风格（Tonal Spot / Neutral / Vibrant / Expressive / Rainbow / Fruit Salad / Monochrome / Fidelity / Content）与 2021 / 2025 色彩规范。
- **设置项搜索**：顶栏新增「设置」面板，支持按关键词即时过滤开关、来源、安装器、主题与语言入口。
- **应用语言切换**：可在设置中选择跟随系统、简体中文、繁體中文（台灣）、繁體中文（香港）或 English（Android 端生效）。
- **自适应桌面图标**：重构应用图标为标准 Android Adaptive Icon（满幅深色底板 + 安全区前景 + Android 13+ 单色层），消除手机桌面图标白边。

## 使用

1. 打开「应用更新」，默认使用三星 Galaxy Store 国区。需要切换时点「更新源」，选择「腾讯应用宝」或「Google Play」，再点「检查全部更新」。Aptoide 作为额外备用目录，默认关闭自动尝试，可在「更新源」中开启。按下载清单准备配套应用。
2. 点应用右侧的「检查」，再点「下载」或「下载核对」。助手在应用内取得并校验文件，下载后由 Android 弹出安装确认。Google Play 返回多个 APK 时，基础包和适配分包会一起安装。中途离开时可从「待安装」点「继续安装」。点应用名称可以查看包名、来源版本或导入单个 APK。
3. 在「权限设置 → 首次配对手表」打开三星智能穿戴，让向导搜索手表并安装对应的 Watch Manager。出现「无法设置您的手表」时，按同页的故障处理入口清理旧蓝牙配对，逐一强行停止 Wear OS 中国版、三星智能穿戴和对应插件，再重开三星智能穿戴。指引也说明了何时需要在备份后重置手表。
4. 在 Shizuku 中通过无线调试（Android 11 及以上）或 root 启动服务。回到「权限设置」选择组件，按需要开启定位、电话状态与通讯录、身体传感器、身体活动或通知读取，再点「一键配置权限」。助手只为选中且签名可信的配对组件配置已声明、受支持的权限，结果显示在「最近配置结果」。
5. 在「四个组件的后台保活」逐一打开 Wear OS 中国版、三星智能穿戴、对应的 Watch Manager 和三星健康的系统详情，设置耗电策略、自启动及后台关联启动，并在最近任务锁定穿戴和健康。微信通知转发还需开启微信通知，以及三星智能穿戴「手表设置 → 通知 → 应用程序通知」里的微信开关。
6. 在「检查同步状态」打开三星智能穿戴核对手表型号和电量，打开三星健康下拉刷新步数、睡眠和心率，再到「设置 → 与三星账号同步」核对最近同步时间。部分卡片的开放取决于手表系统、硬件和地区。

[Shizuku 启动指南](https://shizuku.rikka.app/zh-hans/guide/setup/)

### 安装器与授权

在「应用更新 → 安装器」中查看当前服务状态。Shizuku 需要启动服务并授权星表互联，Dhizuku 需要已激活的设备管理服务和单独授权。两种方式都在用户授权后处理安装会话，不再修改 Android 的私有会话字段。是否允许静默安装或降级仍由设备策略和系统版本决定。

拒绝授权或服务中断不会自动切换安装器。可在恢复服务后点「继续安装」，或手动切换到系统标准安装器。系统要求确认时，请按系统提示操作。

### Root 版状态核对

- **小米相机蓝牙连接权限（v2.0.5）**：在「系统联动 → 手表相机控制」检测当前用户、官方相机、启用状态、权限声明和授权状态。仅在确认缺失时提供一键修复；经用户确认后，通过 Root 为当前用户的小米原厂相机授予 `BLUETOOTH_CONNECT`，并在授权后复查。不会授予扫描、广播权限或修改手表插件。恢复指南也提供状态与系统设置入口；已授权但系统仍限制连接时需手动检查「附近设备」。权限未就绪时禁用实时取景开关。
- **Watch7 与 HyperOS**：一键配对准备完成前会再次检查 Watch7 插件的自启动、后台启动、锁屏显示和省电策略。上次配对报告是当时的快照，可用「复查后台权限（只读）」重新检测；无法核验不等于权限已关闭。配对准备不代表手表已连接。
- **小米笔记待办**：在「系统联动 → 通知与笔记待办」开启同步，按需开启手表回写。首次连接、待办变更时同步，空闲时只做就绪检查和定期核对。针对 Watch7 返回的特殊完成事件，只更新已关联且内容匹配的普通待办的完成状态，保留手机提醒时间；若手机上有更新的编辑则跳过。小米笔记没有三星的条件预设，使用笔记桥接时跳过该项；收到手表的设置回复时不再广播新的排序请求，避免重连后反复唤醒手表。三星原生提醒来源不受此限制。
- **三星健康 → 小米运动健康**：只同步近 7 天能核对手表来源的记录。运动消耗取自锻炼记录，不是全天热量。「爬楼梯」和「登阶机」按三星返回的类型分别转换。不支持的运动类型会跳过并提示，不影响单独同步运动消耗。若提示未读到记录，请先确认三星健康中能看到手表保存的锻炼。请区分「来源读取不完整」与「写入失败」。诊断日志中 `metrics` 按指标列出读取、写入和最终失败条数。写入回执包括更新既有记录，不等于数据库净新增条数。
- **小米体重秤 → 三星健康**：打开小米运动健康的设备页以刷新绑定状态。米家 S200 仅导入本人绑定设备的体重，三星健康可能标为「手动输入」。已有导入回执表示之前导入过该记录，不代表本轮新增。两个设备列表的归属或绑定状态有冲突时，跳过该设备。切换账号后需重新确认授权。

## 更新源

| 更新源 | 查版与安装方式 |
| --- | --- |
| 三星 Galaxy Store（国区，默认） | 在非三星手机上使用匿名三星设备配置查询三星目录（可在「更新源」切换国际区，Wear OS 中国版始终查询国区）。支持已安装应用批量查更、三星智能穿戴官网直链，以及「原下载授权 → 无状态完整包 → 国区镜像」多层完整 APK 兜底。仅提供商品详情时可点「换源查找」。 |
| 腾讯应用宝 | 查询应用宝的包名、版本号、文件大小和摘要。接口暂不可用时读取同一应用在应用宝的公开版本页。有完整 APK 时在助手下载。 |
| Google Play | 通过 Aurora OSS 的 gplayapi 建立匿名设备会话，按本机配置查询准确包名和版本号。点下载后从 Google 的服务器获取基础 APK 和适配分包。安装使用 Android 系统确认，无需启动 Play 商店或登录 Google 账号。 |
| Aptoide | 开启「自动尝试 Aptoide」后，当首选源没有可下载的匹配版本时，尝试三星健康、三星智能穿戴、健康监测器和 S换机助手的已核对版本。也可在「换源查找」中单次查询。只接受已核对三星签名的完整免费 APK，S换机助手限定已核对的渠道。 |
| APKMirror | 在应用详情或「换源查找」中点「在 APKMirror 选包」，助手内打开手机版应用页面，用户自行选择版本并下载完整 APK。网页可能要求通过站点验证，助手只接收 APKMirror 域名下的单个 APK。 |

全局更新源会记住上次选择。首选源不可达或仅有商品详情时，助手自动检查其他内置源，在列表中标明实际下载来源。首选源已给出版本时，自动替补须匹配该版本。点击「换源查找」也可以查看其他来源的版本并自行选择。下载从用户点击后开始，「待安装」会标明实际来源。应用是否上架和能否取得文件取决于地区、设备、网络及商店的分发条件。Wear OS 中国版始终按 `com.google.android.wearable.app.cn` 查询。APKMirror 在应用内提供手动选包和下载，没有自动版本目录解析，也不绕过网站验证。Aptoide 没有收录健康服务和 Wear OS 中国版。

助手在下载时校验来源提供的文件摘要，安装前核对包名和版本，并按 Android 的长版本号拦截重复安装或降级。三星智能穿戴、三星健康和 Wear OS 中国版使用内置证书指纹。健康服务、健康监测器、S换机助手和三星智能卡首次从内置商店下载并校验完整 APK 后，助手按包名保存该版本的签名，后续核对同一签名或 Android 认可的签名轮换。已有安装还会核对本机签名。首次通过助手安装 APK 需要在系统页面允许此安装来源。

Aptoide 的目录 SHA-1、下载文件摘要、设备要求和三星发布证书会分别核对。健康服务使用从设备实际安装包核对的三星证书指纹。APKMirror 选中的文件也会执行包名、版本与证书检查。助手拒绝从 APKMirror 导入手表系统包、APK 分包集合和压缩包。APKMirror 网页下载是否可用取决于网站验证、网络和该应用当前的页面内容。

已识别的型号插件默认跟随所选商店。插件单独保存的 HTTPS 地址优先使用，清空后恢复跟随。支持固定最新版 APK 的 HTTPS 直链，或文件名以 `.json` 结尾的 HTTPS 版本清单。直链在下载后核对版本。清单可以先查版，字段示意见下。

```json
{
  "packageName": "com.samsung.wearable.watch7plugin",
  "versionName": "与 APK 一致的版本名",
  "versionCode": 12345,
  "apkUrl": "https://example.org/manager.apk",
  "sha256": "替换为该 APK 的 64 位十六进制 SHA-256"
}
```

本地导入和自定义插件直链支持单个完整 APK。Google Play 下载支持直接下发的基础包和分包。每个文件的摘要和大小都通过核验后，助手才保存整套待安装文件。临时下载地址和会话凭据只在内存中使用。插件未被自动识别为可信时，已装插件的证书可在权限页查看并手动确认。勾选通知读取开关会把这项权限授予选中的穿戴应用或型号插件。系统或厂商限制可能要求手动确认。

## 从源码构建

这是原生 Java Android 工程。使用 JDK 17、Android SDK 35、Build Tools 35.0.0 和 Android Gradle Plugin 8.13.2。仓库自带 Gradle Wrapper，固定 Gradle 8.13 并校验分发包的 SHA-256，无需全局安装 Gradle。首次构建需要联网下载未缓存的分发包和依赖。

在工程根目录运行以下命令（Windows PowerShell 将 `sh gradlew` 换成 `.\gradlew.bat`）：

```sh
sh gradlew :app:assembleLiteDebug :app:assembleRootDebug
sh gradlew :app:testLiteDebugUnitTest :app:testRootDebugUnitTest
sh gradlew :app:testLiteReleaseUnitTest :app:testRootReleaseUnitTest
sh gradlew :app:lintLiteRelease :app:lintRootRelease
sh gradlew :app:assembleLiteRelease :app:assembleRootRelease
```

发布包需另行签名，也可在 Android Studio 中使用自己的密钥生成签名包。覆盖安装需要使用相同签名。

Shizuku 的依赖固定为 `dev.rikka.shizuku:api:13.1.5` 和 `dev.rikka.shizuku:provider:13.1.5`。授权服务只接受本助手的本地调用，仅实现配套应用的指定运行时权限和经用户选择的通知服务授权。[Shizuku API](https://github.com/RikkaApps/Shizuku-API)

免 Root 静默安装额外使用 `io.github.iamr0s:Dhizuku-API:2.5.1` 与 `org.lsposed.hiddenapibypass:hiddenapibypass:4.3`。

商店接口和响应字段参考了 [Trove 对应修订](https://github.com/BeiChen-CN/Trove/tree/5e84c2b2a07323f3a2e39db3a793ede8f59d6679)。

本软件按 GPL-3.0-or-later 发布，许可文本见 [LICENSE](LICENSE)。Google Play 客户端使用同样按 GPL-3.0-or-later 发布的 `com.auroraoss:gplayapi:4.0.0`。第三方许可列于 [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt)，对应的完整第三方源码随源码包放在 `third-party-sources` 目录。
