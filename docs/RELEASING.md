# 星表互联双版本发布与归档

维护者在 Windows 项目根目录使用 PowerShell 7.2+、Git、JDK 17、Android SDK 35 和 Build Tools 35.0.0。设置 JAVA_HOME 及 ANDROID_HOME，默认使用仓库的 Gradle Wrapper。发布或归档时还需要已登录的 GitHub CLI，账号须能读取发布草稿。脚本仅用于 cosmosouo/WatchCompanion 的原签名系列，不适用于自行签名的分支。

## 1. 本地准备

1. 在 app/build.gradle 同步更新两版共用的 versionName、递增 versionCode。准备 release-notes-版本号.md，并把验收结果写入 docs/RELEASE-版本号.md。传给脚本的版本号不带 v。
2. 在本地设置 WATCHCOMPANION_KEYSTORE 和 WATCHCOMPANION_KEY_ALIAS，或通过 -Keystore 和 -KeyAlias 传入。优先使用签名工具交互输入口令；无人值守环境可注入 WATCHCOMPANION_STORE_PASS 和 WATCHCOMPANION_KEY_PASS。不要提交口令、证书私钥、个人日志或本地配置。离线构建仅在缓存完整时使用 -Offline。

~~~powershell
./scripts/Release.ps1 -Version 2.0.7 -Stage Prepare
./scripts/Release.ps1 -Version 2.0.7 -Stage Verify
~~~

Prepare 运行两版 Debug / Release 构建和单元测试、Release Lint，再签名并检查 v3、签名证书、包名、版本号、非调试标记、启动入口及对齐。build/releases/v2.0.7/ 中只选两个 release-signed.apk 作为候选，candidate.json 记录源码输入摘要和两份 APK 的 SHA-256，不上传。Verify 是默认阶段，仅读取与校验，不需要私钥。修改构建输入或重新签名后必须重新验收，不可手改摘要。

Prepare 在签名前核对四组测试 XML 和两份 Release Lint XML。缺少报告、任一组测试数量为零、失败、异常、跳过或 Lint 出现 Error / Fatal，均需先处理。Gradle 可能复用未变更的构建结果；需要全量复跑时先在独立的干净工作区准备候选包。

## 2. 真机放行条件

- 检查测试 XML 无失败、异常或意外跳过，比较 Lint、权限清单和签名与上一版的差异。确认 Lite 不包含 Root 模块入口。审阅 Git 差异，不提交 build/ 或任何 APK。
- 用明确的设备序列号和同签名安装包执行覆盖安装，不卸载、不清数据。校验装机 SHA-256、配置、入口、查更、断点续传、诊断导出及崩溃记录。Lite 和 Root 使用不同的包名。
- Root 仅重启变更涉及的进程，不打断现有响铃、运动记录或进行中的同步。核对模块实际加载、手表连接、勿扰双端状态、专用测试闹钟的创建、开关、修改和清理，确认原闹钟未变。核对健康读取、写入及失败计数，检查天气、设备中心、待办及重连情况。不要把排队成功当作手表收到。
- 功耗对比使用同一表盘、亮屏与连接条件，记录观察时长及基线。无线调试期间的短时电量不能作为续航提升依据。未验证项及复现条件应明确写入验收记录。确认未遗留测试闹钟、临时导出文件或勿扰设置变化。

## 3. 明确授权后发布

完成真机验收、人工核对说明并取得发布确认后，手动提交到 main。保持工作区干净，确认 origin 是目标仓库。以下命令会向 GitHub 写入，不能用于试跑：

~~~powershell
./scripts/Release.ps1 -Version 2.0.7 -Stage Publish -DeviceVerified
~~~

脚本再次验证候选包，创建带注释的 v2.0.7 标签，原子推送 main 和标签，核对远端提交，创建草稿并上传两份 APK。检查 GitHub 返回的文件名、数量、状态和 SHA-256 后才公开并归档。遇到冲突或远端缺少摘要时停止，不强推、不覆盖附件。若已创建草稿，先核对它再重试；标签与 HEAD 不一致时不要移动标签。若已公开，只校验附件和补归档。

## 4. 发布后补归档

~~~powershell
./scripts/Release.ps1 -Version 2.0.7 -Stage Archive
~~~

需要保留当次源码和本地候选包。Archive 仅在已公开的正式 Release 与本地候选包完全匹配时执行。默认保存到项目同级 WatchCompanion-All-APKs/v2.0.7/，可用 -ArchiveRoot 指定归档根目录。只复制两份已签名 APK，不复制 unsigned、debug 或清单。已存在的同摘要文件直接复核；发现不同摘要或额外 APK 会在复制前中止，需人工排查。
