# 星表互联 1.6.0

## 品牌升级与全新 3D 无白边图标

- 应用正式更名为 **星表互联**（GitHub 开源仓库英文名继续保留 `WatchCompanion`），桌面名称、顶栏标题、主题预览与授权提示文案同步更新。
- 全新设计现代极简 3D 风格 App 图标（缎面钛金属表壳、黑曜石表镜、四角星芒与蓝宝石互联光环），完整导出 5 档密度（`mdpi`–`xxxhdpi`）满画幅 `mipmap` 图标、按 Android 108dp 安全区比例渲染的自适应前景/背景图层以及单色主题图标，彻底消除部分国产桌面圆角裁切白边问题。

## 一键后台保活、HyperOS Root 策略与实时冻结检测

- **Shizuku 通用一键保活（免 Root）**：在 `PermissionService` 新增严格限域的保活与强行停止事务，一键为已安装的手表配套组件加入电池优化白名单、放行 `RUN_IN_BACKGROUND` / `RUN_ANY_IN_BACKGROUND` 并设为 `active` 活跃分组。
- **小米 HyperOS Root 一键设「无限制」与恢复**：自动识别小米 / HyperOS 设备及 `com.miui.powerkeeper`，在写入 `bgControl=noRestrict` 前自动备份原省电策略并回读核验，支持随时**一键恢复原省电策略**。
- **实时状态与冻结检测**：在「权限设置 → 四个组件的后台保活」顶部新增实时状态卡，支持查看各组件电池白名单状态，并通过 Root 读取 HyperOS 省电策略与 Linux `cgroup.freeze` 进程冻结状态；点击组件行可直达系统应用详情。
- **快捷联动**：在「权限设置」页新增默认开启的「同步配置通用后台保活」开关；在「无法设置您的手表」排障页新增「Shizuku 一键强行停止三个组件」。

## 界面与交互精简

- 顶栏设置入口改为清晰的中文文字 **「设置」**，点击识别更直接。
- 设置页默认视图去重，仅保留设置页专属项（流量下载提醒、仅非计费网络下载、应用语言），与首页/顶栏/权限页重复的入口仍可通过顶部设置搜索框即时检索直达。

## 安装包与校验值（SHA-256）

- `WatchCompanion-1.6.0-debug-signed.apk`（可直接安装使用，10.84 MB）：
  `0D6EB9FDE6AB78874CE29A872129F4A5EEEB11D1AC8E237F890EC6EABE6C8170`
- `WatchCompanion-1.6.0-unsigned.apk`（未签名发布产物，供自行签名，10.82 MB）：
  `C4F46F86CDE186EB2A3F7A85C3CEB4EF576DD14E566593256E1F3646FBCB88C8`

> 注：已安装 `v1.4.0` / `v1.5.0` / `v1.5.1` `debug-signed` 版本的用户可直接覆盖安装 `WatchCompanion-1.6.0-debug-signed.apk`。
