# 手表配对助手

适用于 Android 9 及以上的非三星手机。配套应用独立安装，手表的配对操作仍在三星智能穿戴中完成。

## 下载

[下载 v1.1.0 APK](https://github.com/cosmosouo/WatchCompanion/releases/download/v1.1.0/WatchCompanion-1.1.0.apk) · [发布记录](https://github.com/cosmosouo/WatchCompanion/releases)

v1.0.0 用户可直接覆盖安装。检查应用更新、导入 APK 和打开配对向导均可直接使用。批量配置权限需要先启动 Shizuku 13 或更高版本。

## 界面预览

<img src="docs/updates-light.png" width="280" alt="浅色模式下的应用更新页"> <img src="docs/access-dark.png" width="280" alt="深色模式下的权限设置页">

点右上角的外观按钮，可以选择跟随系统、浅色或深色。数字排版、触控区域和底部导航动效参考了 [UI Notes](https://ui.im0o.top/)。

## 使用

1. 打开「应用更新」，点「检查全部更新」。首次配对先装三星智能穿戴，需要运动和睡眠记录时装三星健康。Wear OS 中国版按配对向导的提示安装。
2. 点应用右侧的「下载」或「下载核对」。助手会核对包名、签名和版本，然后交给 Android 确认安装。中途离开时，可从「待安装」点「继续安装」。点应用名称可查看本机版本、来源版本、包名以及手动导入入口。
3. 在「手表型号插件」点「打开三星智能穿戴」，按向导添加手表和型号插件。以后可点「导入插件 APK」更新，或点已安装插件的名称，进入「设置插件更新源」保存 HTTPS 地址。
4. 在 Shizuku 中通过无线调试（Android 11 及以上）或 root 启动服务。回到助手的「权限设置」，选择应用，点「一键配置权限」，首次使用按提示允许 Shizuku 授权。需要转发手机消息时单独打开「允许手表读取手机通知」。
5. 在「最近配置结果」查看各项权限的核验结果。从对应应用的「系统权限与后台设置」可调整厂商自启动或锁屏省电设置。需要转发微信消息时，也请开启微信的通知，以及三星智能穿戴中「手表设置 → 通知 → 应用程序通知」里的微信开关。

[Shizuku 启动指南](https://shizuku.rikka.app/zh-hans/guide/setup/)

## 更新源

三个主应用读取腾讯应用宝公开版本页，核对精确包名后使用其 APK 下载域名。助手验证下载摘要与签名证书，安装前按 Android 的长版本号过滤重复安装和降级。应用宝页面调整或下架时，界面会显示检查失败，点应用名称可打开来源页。首次使用助手下载 APK 需在系统页面允许此安装来源。

型号插件遵循三星智能穿戴的首次配对流程。后续可选手机文件、固定最新版 APK 的 HTTPS 直链，或文件名以 `.json` 结尾的 HTTPS 版本清单。直链在下载后核对版本。清单可以先查版，字段示意见下。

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
