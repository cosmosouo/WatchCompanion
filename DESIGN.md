# WatchCompanion Design System — Premium Minimalism

**设计定位**：高级、简约、现代、专业、精致（Horological Precision / 精密制表美学）
**实现约束**：纯 Java 8 + Android Framework 原生 View（零新增第三方 UI 依赖，minSdk 28 / targetSdk 34 / compileSdk 35）

---

## 一、视觉规范（Design Tokens）

### 1.1 语义色彩体系

| Token | 浅色模式 (Light) | 深色模式 (Dark) | 用途 |
| --- | --- | --- | --- |
| `bgCanvas` | `#F5F4F0` | `#0B0E14` | 页面底层画布、系统栏背景 |
| `bgSurface` | `#FFFFFF` | `#141923` | 标准内容卡片、分组容器、底部导航底座 |
| `bgElevated` | `#FFFFFF` | `#1A212E` | Bottom Sheet、Modal Dialog 等浮层容器 |
| `bgSubtle` | `#EFECE6` | `#1E2634` | 弱底色徽章、输入框底色、状态条底槽 |
| `bgHero` | `#FBF8F1` | `#171D26` | 顶部状态概览 Hero 卡片 |
| `borderHairline` | `#E7E3DC` | `#252E3D` | 卡片描边、列表内缩分割线（0.75dp~1dp） |
| `borderStrong` | `#D6CFC3` | `#364255` | 输入框边框、未选中控件描边 |
| `borderHero` | `#E5D8BF` | `#473D2B` | Hero 卡片温润金属描边 |
| `textPrimary` | `#14181F` | `#EEF2F7` | 主标题、核心数据、主列表项标题 |
| `textSecondary` | `#596370` | `#9BA6B5` | 副标题、说明正文、未选中 Tab |
| `textTertiary` | `#848E9B` | `#6D7888` | 弱提示、时间戳、占位符、箭头图标 |
| `accent` | `#7A5616` | `#DEB462` | 品牌主色（磨砂古铜 / 香槟金） |
| `accentSoft` | `#F3EAD8` | `#2E271B` | 次按钮填充、图标底块、Tab 选中胶囊 |
| `onAccent` | `#FFFFFF` | `#1A1409` | 主按钮文字与图标 |
| `success` / `successSoft` | `#1E6B4F` / `#E6F3ED` | `#6FD3A6` / `#182E26` | 已授权、待安装暂存、健康类图标 |
| `info` / `infoSoft` | `#265D8C` / `#E6EFF7` | `#82B8EB` / `#1A2A3D` | Wear OS 图标、跨源下载提示 |
| `warning` / `warningSoft` | `#9A4A1C` / `#F9EDE5` | `#E8A47C` / `#30221A` | 检查失败、待核对签名告警 |
| `danger` / `dangerSoft` | `#B33A3A` / `#FBEAEA` | `#EE8B8B` / `#331E21` | 错误提示、高风险告警 |

---

## 二、排版规范（Typography）

统一关闭多余字体留白（`includeFontPadding = false`），取消中文断词连字符，数值与版本统一启用 `tnum` 等宽数字特性。

| 层级 | 字号 (sp) | 字重 | 行距倍率 | 字族 | 用途 |
| --- | --- | --- | --- | --- | --- |
| `DisplayNumber` | `40` | `600` | `1.05` | Monospace (`tnum`) | Hero 卡片核心数字 |
| `PageTitle` | `30` | `700` | `1.15` | Sans-serif | 页面大标题（应用更新 / 权限设置） |
| `SheetTitle` | `20` | `650` | `1.2` | Sans-serif | Bottom Sheet / Dialog 标题 |
| `SectionTitle` | `14` | `650` | `1.25` | Sans-serif | 分组小节眉标（必装 / 可选 / 配对与同步） |
| `CardTitle` | `16` | `600` | `1.25` | Sans-serif | 应用名、开关项、指南入口标题 |
| `Body` | `14` | `400` | `1.45` | Sans-serif | 说明正文、指引步骤、弹窗说明 |
| `Caption` | `13` | `450` | `1.35` | Sans-serif | 副标题、版本状态、辅助注释 |
| `MicroBadge` | `12` | `600` | `1.2` | Sans-serif | 语义徽章胶囊（下载来源 / 状态标签） |
| `MonoData` | `13–14` | `500` | `1.35` | Monospace (`tnum`) | 版本号、包名、SHA-256、进度百分比 |

---

## 三、布局与间距规范（4dp Grid）

- **基础栅格**：严格遵循 `4dp` 步进（`4 / 8 / 12 / 16 / 20 / 24 / 32`）。
- **页面水平边距**：`20dp`；宽屏（`screenWidthDp >= 640dp`）内容区居中锁定最大宽度 `640dp`。
- **模块间距**：分组之间 `24dp`，小节标题与卡片之间 `8dp`，卡片内元素间距 `8dp–12dp`。
- **卡片内边距**：Hero / 信息卡片 `20dp`（横）× `18dp`（纵）；列表卡片内部容器水平 `4dp`、列表行内部 `12dp–16dp`。
- **同心圆角体系**：
  - 底部弹窗 / 对话框：`24dp`
  - 主卡片 / Hero 卡片：`20dp`
  - 底部浮动导航栏：`18dp`（内部选中胶囊 `14dp`）
  - 按钮 / 列表点击态 / 输入框：`12dp`
  - 图标瓷砖：`12dp`（38dp 图标块）或 `10dp`（32dp 顶栏徽标）
  - 状态徽章 / Drag Handle：`999dp` 全圆角胶囊
- **层级策略（Flat-First）**：以画布与卡片明度差 + `1dp` 极细描边塑造克制高级感，避免厚重模糊阴影；仅在悬浮导航栏与浮层使用柔和边线与蒙层（`dimAmount = 0.42f`）。
- **Edge-to-Edge 安全区**：全面适配状态栏、手势导航条与横屏安全区 `WindowInsets`。

---

## 四、组件与交互规范

1. **Primary / Secondary / Ghost Button**：最小触控高度 `48dp`、圆角 `12dp`、柔和 Ripple + 按压微缩放（`0.985`）+ 轻触觉反馈。
2. **定制表单控件（RadioButton / Switch / CheckBox / TextField）**：保留原生 Android 控件语义与无障碍能力，统一注入 `DesignTokens` 着色与自定义轨道/边框 Drawable。
3. **List Item**：最小高度 `64dp`（应用行）或 `56dp`（导航行），组内采用内缩 `1dp` 极细分割线。
4. **Loading Banner**：独立圆角状态卡，含等宽任务文案、流畅进度条与可选取消按钮，不破坏主标题稳定性。
5. **Empty / Error / Pending State**：结构化语义卡片（`bgSubtle` / `warningSoft` / `successSoft`）配合清晰主次行动按钮。
6. **Bottom Sheet & Modal Dialog**：顶部 `36×4dp` 拖拽指示条、规范标题与关闭按钮、底部安全区留白、最大宽度 `560dp` 居中。
