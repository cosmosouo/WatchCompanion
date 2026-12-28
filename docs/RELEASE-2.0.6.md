# 星表互联 v2.0.6 发布前验收

候选批次为 RC1，版本号为 `2.0.6 (17)`。基线为 `v2.0.5 (16)`。本次检查覆盖双版诊断日志和 Root 版的 Watch7 闹钟、勿扰联动。

## 构建与自动化测试

从工作区单独复制 273 个构建和测试输入，包含新增的 DiagnosticReport 和 DiagnosticReportTest。构建输入已逐一比对摘要。独立目录使用 JDK 17、Gradle 8.13、Android SDK 35 和 Build Tools 35.0.0 离线构建。

| 检查项 | Lite | Root |
| --- | --- | --- |
| Debug 与 Release 构建 | 通过 | 通过 |
| Debug 单元测试 | 91/91 | 398/398 |
| Release 单元测试 | 91/91 | 398/398 |
| Release Lint | 0 错误，41 条警告 | 0 错误，71 条警告 |
| 最低 Android 版本 | Android 9，API 28 | Android 13，API 33 |
| 包名 | `cn.watchcompanion.toolbox` | `cn.watchcompanion.toolbox.root` |

四组测试共执行 978 次，失败、错误、跳过均为 0。警告数量与 v2.0.5 验收记录相同，警告项与上一轮本地 Lint 报告一致。

- 日志测试覆盖设置搜索、系统文件选择器、取消、UTF-8 保存、无效目标、记录上限、清空与敏感字段过滤。
- 闹钟测试覆盖 Watch7 的 `/w_alarm/for_clock`、旧版更新与删除指令、开关与改时的区别、过时指令保护、分批清理与重试。
- 勿扰测试覆盖开关、定时状态和异常输入。手机侧监听勿扰状态变化，重连时重新发送当前状态。

## 真机验证范围

前两轮在小米手机和 Galaxy Watch7 上使用同签名测试包，验证了手机开关勿扰、手机新增和删除闹钟、手表开关和改时、手机时钟在后台时回写、手表删除手机闹钟及清理历史残留。测试闹钟改时后再次开关仍保留新时间，临时闹钟已清理。诊断日志已通过系统文件选择器保存到手机「下载」目录。

最终装机复测已使用 RC1 签名正式候选包 `WatchCompanion-2.0.6-root-release-signed.apk` 覆盖安装至小米手机并重启相关作用域进程完成，全部通过：

- **安装与配置保留**：装机后 APK SHA-256 与 RC1 产物一致（`2.0.6 (17)`），`watch.xml` 与 `pairing_setup.xml` SHA-256 保持不变；`com.android.deskclock`、`com.samsung.wearable.watch7plugin`（含 `:persistent`）成功加载模块且无崩溃。
- **诊断日志导出与设置搜索**：经由「权限设置 → 诊断日志 → 导出日志」通过系统文件选择器保存 UTF-8 报告至手机「下载」目录，内容包含 `WatchCompanion 2.0.6 Root`、`module_active=true`、`connection=connected` 及最新脱敏记录；设置页搜索 `log` 可直达「诊断日志」入口；临时导出文件已清理。
- **双端勿扰同步**：手机端切换勿扰 `0 → 1 → 0` 时，手表端 `zen_mode` 实时同步为 `0 → 1 → 0`，无延迟残留。
- **双端闹钟联动**：使用专用临时闹钟 `21:37` 完成全链路复测——手机创建同步至手表、手表关闭/开启同步至手机、手表改时 `21:37 → 21:38` 同步至手机、手机时钟后台状态下手表关闭同步生效、手表长按删除后手机与手表同步清除；测试闹钟已彻底移除，原有闹钟与队列状态恢复正常。

## 分发文件核验

两版 Release APK 均为非调试构建。已通过 APK Signature Scheme v3、zipalign、ZIP 完整性和启动入口核验。签名证书与 v2.0.5 一致，沿用历史 Android Debug 证书。两版的权限声明分别与 v2.0.5 对应安装包一致。两个 APK 均包含日志导出，Root 包含模块入口及新旧闹钟协议，Lite 未检出模块入口或联动协议。

| 文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `WatchCompanion-2.0.6-lite-release-signed.apk` | 11,431,983 | `50abfee7c498ff0a7b55e110e089106b10d67f1004938f24f13bdc816dc7da01` |
| `WatchCompanion-2.0.6-root-release-signed.apk` | 12,325,535 | `11b1d182ae325f9a0064657594a4db3fc7599e3f07ae57acf9199f50a99f99b1` |

## GitHub 发布基线

检查时最新 Release 为 `v2.0.5`，目标标签 `v2.0.6` 可用。远端 main 提交 `c1b90e0` 与本地基线 `ea848c2` 的源码树相同。正式提交应以远端 main 为父提交，包含新增的日志实现、测试和验收文档。
