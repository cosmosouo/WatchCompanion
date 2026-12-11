# 手表配对助手

适用于 Android 9 及以上的非三星手机。配套应用独立安装，手表的配对操作仍在三星智能穿戴中完成。

## 下载

[前往 GitHub Releases 下载 APK](https://github.com/cosmosouo/WatchCompanion/releases)

已安装本项目原签名版本的用户可覆盖安装 v1.2.1。检查应用更新、导入 APK、查看配对指引和打开系统设置均可直接使用。批量配置权限需要先启动 Shizuku 13 或更高版本。

「应用更新」按以下顺序显示下载清单。首页进度统计四项必装应用，「检查全部更新」同时检查可选应用和已识别的型号插件。

| 分组 | 应用 | Android 包名 |
| --- | --- | --- |
| 必装 | 三星健康 | `com.sec.android.app.shealth` |
| 必装 | 三星智能穿戴 | `com.samsung.android.app.watchmanager` |
| 必装 | Wear OS by Google 谷歌（中国版） | `com.google.android.wearable.app.cn` |
| 必装 | 健康服务 | `com.samsung.android.swsportplugin` |
| 可选 | 健康监测器 | `com.samsung.android.shealthmonitor` |
| 可选 | S换机助手 | `com.sec.android.easyMover` |

## 界面预览

<img src="docs/updates-light.png" width="280" alt="浅色模式下的应用更新页"> <img src="docs/access-dark.png" width="280" alt="深色模式下的权限设置页">

点右上角的外观按钮，可以选择跟随系统、浅色或深色。数字排版、触控区域和底部导航动效参考了 [UI Notes](https://ui.im0o.top/)。

## 使用

1. 打开「应用更新」，默认使用三星 Galaxy Store 国区。需要切换时点「更新源」，选择「腾讯应用宝」或「Google Play」，再点「检查全部更新」。按下载清单准备配套应用。
2. 对提供完整 APK 的来源，点「下载」或「下载核对」。助手核对包名、签名和版本，再交给 Android 确认安装。中途离开时，可从「待安装」点「继续安装」。看到「去商店」时，由对应商店处理安装与更新。点应用名称可查看包名、来源信息、商店详情或手动导入 APK。
3. 在「权限设置 → 首次配对手表」打开三星智能穿戴，让向导搜索手表并安装对应的 Watch Manager。出现「无法设置您的手表」时，按同页的故障处理入口清理旧蓝牙配对，逐一强行停止 Wear OS 中国版、三星智能穿戴和对应插件，再重开三星智能穿戴。指引也说明了何时需要在备份后重置手表。
4. 在 Shizuku 中通过无线调试（Android 11 及以上）或 root 启动服务。回到「权限设置」选择组件，按需要开启定位、电话状态与通讯录、身体传感器、身体活动或通知读取，再点「一键配置权限」。助手只为选中且签名可信的配对组件配置已声明、受支持的权限，结果显示在「最近配置结果」。
5. 在「四个组件的后台保活」逐一打开 Wear OS 中国版、三星智能穿戴、对应的 Watch Manager 和三星健康的系统详情，设置耗电策略、自启动及后台关联启动，并在最近任务锁定穿戴和健康。微信通知转发还需开启微信通知，以及三星智能穿戴「手表设置 → 通知 → 应用程序通知」里的微信开关。
6. 在「检查同步状态」打开三星智能穿戴核对手表型号和电量，打开三星健康下拉刷新步数、睡眠和心率，再到「设置 → 与三星账号同步」核对最近同步时间。部分卡片的开放取决于手表系统、硬件和地区。

[Shizuku 启动指南](https://shizuku.rikka.app/zh-hans/guide/setup/)

## 更新源

| 更新源 | 查版与安装方式 |
| --- | --- |
| 三星 Galaxy Store（国区，默认） | 按包名查询三星国区目录。三星智能穿戴优先读取三星面向非三星手机的官方下载页。商店提供完整 APK 时可在助手下载，只有公开详情时显示「去商店」。 |
| 腾讯应用宝 | 查询应用宝的包名、版本号、文件大小和摘要。接口暂不可用时读取同一应用在应用宝的公开版本页。有完整 APK 时在助手下载。 |
| Google Play | 按准确包名读取 Google Play 公开详情，能取得公开版本名时显示版本。点「去商店」后，由 Play 商店根据设备、地区和账号展示「安装」或「更新」并处理分包。手机没有可用的 Play 商店时，打开同一应用的 Google Play 网页。 |

全局更新源会记住上次选择。切换后重新检查即可看到新来源的结果。商店已收录但未公开版本号时，界面会提示「已收录，适配版本以商店为准」。来源不可达或未收录时，可从应用详情打开商店，或回到「更新源」手动切换。Wear OS 中国版始终按 `com.google.android.wearable.app.cn` 查询。

助手在下载时校验来源提供的文件摘要，安装前核对包名和版本，并按 Android 的长版本号拦截重复安装或降级。三星智能穿戴、三星健康和 Wear OS 中国版使用内置证书指纹。健康服务、健康监测器和 S换机助手首次从内置商店下载并校验完整 APK 后，助手按包名保存该版本的签名，后续核对同一签名或 Android 认可的签名轮换。已有安装还会核对本机签名。首次通过助手安装 APK 需要在系统页面允许此安装来源。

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

使用单个完整 APK 文件。此版本未实现分包归档（APKS、XAPK 或 APKM）安装。插件未被自动识别为可信时，已装插件的证书可在权限页查看并手动确认。助手不会读取手机通知内容，勾选通知读取开关会把这项权限授予选中的穿戴应用或型号插件。系统或厂商限制可能要求手动确认。

## 从源码构建

这是原生 Java Android 工程。使用 JDK 17、Android SDK 35、Gradle 8.9 和 Android Gradle Plugin 8.7.3。在工程目录执行 `gradle :app:assembleDebug` 可生成调试 APK。也可在 Android Studio 打开工程，并使用自己的密钥生成发布包。自行签名与附带 APK 的签名不同，更新同一安装时需要使用原签名。

Shizuku 的依赖固定为 `dev.rikka.shizuku:api:13.1.5` 和 `dev.rikka.shizuku:provider:13.1.5`。授权服务只接受本助手的本地调用，仅实现配套应用的指定运行时权限和经用户选择的通知服务授权。[Shizuku API](https://github.com/RikkaApps/Shizuku-API)

商店接口和响应字段参考了 [Trove 对应修订](https://github.com/BeiChen-CN/Trove/tree/5e84c2b2a07323f3a2e39db3a793ede8f59d6679)。
