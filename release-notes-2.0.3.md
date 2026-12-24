# 星表互联 2.0.3

## Root 版修复与稳定性增强

- **手表端远程关闭 / 稍后提醒手机闹钟修复**：
  - 补齐闹钟/计时器通知映射初始化并在闹钟服务就绪时向手表发布 `/c_alarm/noti_map`，确保手表端在手机闹钟响铃时完整弹出远程关闭与稍后提醒控制界面。
  - 修复手表端 `/w_alarm/dismiss` 与 `/w_alarm/snooze` 指令因固定字符串校验或手表先响铃导致的动作丢失问题，支持兼容匹配当前响铃中的闹钟并正确触发关闭或 10 分钟稍后提醒。
  - 修复冷启动响铃漏同步、一次性闹钟响铃中途 `watchId` 变更，以及响铃期间收到 `/w_alarm/update` 误关闭重复/法定工作日闹钟的问题。
- **HyperOS 后台保活与自启动自动修复**：
  - 修复 HyperOS 4 省电策略 `PowerKeeper` 已有默认行时无法更新为「无限制」的问题，现通过 `update` 直接生效并避免核心桥接进程与手表插件被系统后台冻结（`cgroup.freeze`）。
  - 在通用保活、HyperOS Root 一键设「无限制」及模块启动自检中补齐小米自启动权限（`AppOp 10008`）与自身进程保活，确保手机重启后闹钟与系统联动持续在线。

## 通用改进

- **标准保活同步补齐小米自启动权限**：Lite / Root 通用保活引擎在支持环境下自动补充尝试放行小米自启动开关，降低后台进程被系统回收概率。

## 安装包与校验值（SHA-256）

- `WatchCompanion-2.0.3-lite-release-signed.apk`（Lite 轻量免 Root 版，10.87 MB）：
  `265AEB56E53EFA0D8564C2AA8E83B5F27A79B1DFF43F068CC93BAF9E02F41994`
- `WatchCompanion-2.0.3-root-release-signed.apk`（Root + LSPosed 完整联动版，11.63 MB）：
  `B5E67C8C091B36873316985C1260DB440C4A92474487218B2A4D4024AE5895F0`

> 注：已安装 `v1.4.0`–`v2.0.2` 同签名版本的用户可直接覆盖安装对应版本 APK；Lite 版（`cn.watchcompanion.toolbox`）与 Root 版（`cn.watchcompanion.toolbox.root`）双包名隔离，可按需选择或并存。
