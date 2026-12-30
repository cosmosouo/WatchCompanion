package cn.watchcompanion.toolbox;

import android.content.Intent;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.util.List;

/** Pure UI renderer for the pairing, recovery, background keep-alive, and sync guide sheets. */
final class GuideSheets {
    interface Host {
        Apps apps();
        CompanionUi ui();
        int appIcon(String id);
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void openWear();
        void openCompanion(String id);
        void openIntent(Intent intent);
        void openAppDetails(String id);
        void openAppDownload(String id);
        boolean isXiaomiOrHyperOs();
        boolean hasHyperOsBackups();
        List<KeepAliveEngine.PackageStatus> keepAliveStatuses();
        void refreshKeepAliveStatus(boolean queryRoot);
        void runShizukuKeepAlive();
        void runHyperOsRootNoRestrict();
        void runHyperOsRootRestore();
        void runShizukuForceStop();
    }

    private final Host host;

    GuideSheets(Host host) {
        this.host = host;
    }

    void drawSection(LinearLayout page) {
        CompanionUi u = host.ui();
        u.section(page, u.tr("配对与同步"));
        LinearLayout guide = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        page.addView(guide);
        u.linkRow(guide, R.drawable.ic_watch, u.tr("首次配对手表"), u.tr("连接手表，处理「无法设置您的手表」"), this::pairingSheet);
        u.insetRule(guide, DesignTokens.SPACE_4);
        String keepAliveDesc = EditionCapabilities.isRootKeepAliveSupported()
                ? u.tr("一键保活、HyperOS 省电策略与冻结状态检测")
                : u.tr("免 Root 一键通用保活与电池优化状态检测");
        u.linkRow(guide, R.drawable.ic_shield, u.tr("四个组件的后台保活"), keepAliveDesc, this::backgroundSheet);
        u.insetRule(guide, DesignTokens.SPACE_4);
        u.linkRow(guide, R.drawable.ic_heart, u.tr("检查同步状态"), u.tr("核对手表电量、健康数据和账号同步"), this::syncSheet);
    }

    void pairingSheet() {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("首次配对手表"));
        sheet.step(u.tr("从三星智能穿戴开始"), u.tr("让手表停在初始语言或配对界面，在手机打开三星智能穿戴，选择添加设备并核对配对码。Wear OS 中国版作为配套服务使用。"));
        sheet.step(u.tr("安装对应的 Watch Manager"), u.tr("保持联网，三星智能穿戴会按表款从三星服务查找并下载型号插件。按向导确认安装和所需权限，直到显示手表主页。"));
        sheet.action(R.drawable.ic_watch, u.tr("打开三星智能穿戴"), "", host::openWear);
        sheet.action(R.drawable.ic_update, u.tr("遇到「无法设置您的手表」"), u.tr("清理配对记录并重新连接"), this::pairingRecoverySheet);
        host.showSheet(sheet, this::pairingSheet);
    }

    void pairingRecoverySheet() {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("无法设置您的手表"));
        sheet.step(u.tr("1. 先点报错弹窗里的「确定」"), u.tr("让配对向导完成清理，再退出应用。直接从最近任务划掉可能留下旧状态。"));
        sheet.step(u.tr("2. 取消旧蓝牙配对"), u.tr("在手机蓝牙设置里取消这只手表的配对。如果手表已越过初始界面且无法重新进入配对，先备份需要保留的数据，再在手表上恢复出厂设置。重置会清除手表数据。"));
        u.linkRow(sheet.body, R.drawable.ic_sliders, u.tr("打开蓝牙设置"), "", () -> host.openIntent(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        sheet.step(u.tr("3. 逐一强行停止三个组件"), u.tr("在应用详情中分别强行停止 Wear OS 中国版、三星智能穿戴和这只手表的 Watch Manager。只停止 Wear OS 可能让旧插件进程继续运行。"));
        sheet.action(R.drawable.ic_shield, u.tr("Shizuku 一键强行停止三个组件"), u.tr("免 Root 批量结束配对组件进程"), host::runShizukuForceStop);
        componentSettings(sheet, false);
        sheet.step(u.tr("4. 重新连接"), u.tr("从三星智能穿戴重新搜索手表，按向导完成连接。"));
        sheet.action(R.drawable.ic_watch, u.tr("重新打开三星智能穿戴"), "", host::openWear);
        host.showSheet(sheet, this::pairingRecoverySheet);
    }

    void backgroundSheet() {
        backgroundSheet(0);
    }

    private void backgroundSheet(int scrollY) {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("四个组件的后台保活"));
        sheet.restoreScrollY(scrollY);
        drawKeepAliveAutomationCard(sheet);
        sheet.step(u.tr("找到这四个组件"), u.tr("在应用管理中显示系统或隐藏应用，搜索 Wear、Watch 或三星。逐个检查 Wear OS 中国版、三星智能穿戴、对应的 Watch Manager 和三星健康。"));
        sheet.step(u.tr("识别型号插件"), u.tr("Watch4、Watch7 可搜索 Galaxy Watch4 Manager、Galaxy Watch7 Manager。Watch8 / Watch9 可搜索统一插件 watchuniteplugin。以配对向导实际安装的插件为准。"));
        componentSettings(sheet, true);
        sheet.step(u.tr("权限与通知"), u.tr("按功能检查蓝牙／附近设备、位置、电话、通讯录和身体传感器。需要转发消息时，为三星智能穿戴或对应插件开启通知使用权。如果配对向导需要识别已装插件，可在提供「读取应用列表」的手机上允许此权限。设好后，可分别强行停止 Wear OS 中国版和 Watch Manager，再打开三星智能穿戴重连。"));
        u.linkRow(sheet.body, R.drawable.ic_sliders, u.tr("打开系统通知使用权"), "", () -> host.openIntent(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        sheet.step(u.tr("耗电与启动管理"), u.tr("逐个将电池策略设为「无限制」「允许完全后台」或「不优化」，再到系统设置或手机管家开启自启动和后台关联启动。重点检查三星智能穿戴和型号插件。"));
        u.linkRow(sheet.body, R.drawable.ic_sliders, u.tr("打开电池优化设置"), "", () -> host.openIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        sheet.step(u.tr("锁定最近任务"), u.tr("打开最近任务列表，锁定三星智能穿戴和三星健康。锁定入口因手机系统而异，通常在任务卡片菜单里。"));
        host.showSheet(sheet, () -> backgroundSheet(sheet.scrollY()));
    }

    private void drawKeepAliveAutomationCard(UiOverlays.BottomSheet sheet) {
        CompanionUi u = host.ui();
        boolean xiaomiRoot = EditionCapabilities.isRootKeepAliveSupported() && host.isXiaomiOrHyperOs();
        LinearLayout card = u.controls.card(u.subtle, u.border, DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        sheet.body.addView(card, CompanionUi.MATCH, CompanionUi.WRAP);
        card.addView(u.type(u.tr("一键保活与实时状态"), 16, u.ink, 650));
        u.gap(card, DesignTokens.SPACE_1);
        String intro = xiaomiRoot
                ? "点击下方「刷新状态」可只读检查自启动、后台启动、锁屏显示、省电和冻结状态。Shizuku 通用保活或 Root 设置「无限制」将修改系统配置。"
                : "支持免 Root 通过 Shizuku 一键加入电池白名单、允许后台运行并设为活跃分组。";
        card.addView(u.type(intro, 13, u.muted, 400));

        List<KeepAliveEngine.PackageStatus> statuses = host.keepAliveStatuses();
        if (statuses.isEmpty()) {
            u.gap(card, DesignTokens.SPACE_3);
            card.addView(u.type("未检测到已安装的配对组件，请先在应用更新页安装配套应用。", 13, u.tertiary, 400));
        } else {
            u.gap(card, DesignTokens.SPACE_3);
            for (int i = 0; i < statuses.size(); i++) {
                if (i > 0) u.rule(card);
                KeepAliveEngine.PackageStatus item = statuses.get(i);
                LinearLayout row = u.column();
                row.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
                u.pad(row, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
                u.tappable(row, u.subtle, DesignTokens.RADIUS_CONTROL, () -> host.openAppDetails(item.packageName));
                card.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
                row.addView(u.type(item.title, 14, u.ink, 600));
                u.gap(row, DesignTokens.SPACE_1);
                boolean allowed = Boolean.TRUE.equals(item.batteryWhitelisted);
                boolean unknown = item.batteryWhitelisted == null;
                TextView batteryPill = u.controls.statusPill(
                        unknown ? "电池优化：未确认" : allowed ? "电池优化：已白名单" : "电池优化：受系统限制",
                        unknown ? u.muted : allowed ? u.good : u.warning,
                        unknown ? u.surface : allowed ? u.goodSoft : u.warningSoft);
                row.addView(batteryPill, CompanionUi.WRAP, CompanionUi.WRAP);
                if (item.hyperOsAccess != null) {
                    u.gap(row, DesignTokens.SPACE_1);
                    String time = android.text.format.DateUtils.formatDateTime(u.activity, item.hyperOsAccess.checkedAt,
                            android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_SHOW_DATE);
                    row.addView(u.type("上次检测 · " + time, 12, u.muted, 400));
                    row.addView(u.type(item.hyperOsAccess.summary(), 13, u.ink, 500));
                    if (Boolean.FALSE.equals(item.hyperOsAccess.lockScreen) && Catalog.plugin(item.packageName)) {
                        row.addView(u.type("锁屏显示未开启。可在「Root 一键配对准备」中配置，或点此进入应用权限手动开启。", 12, u.muted, 400));
                    }
                    if (item.powerKeeperPolicy.isEmpty()) row.addView(u.type("省电策略未能核验", 12, u.muted, 400));
                }
                if (!item.powerKeeperPolicy.isEmpty()) {
                    u.gap(row, DesignTokens.SPACE_1);
                    boolean noRestrict = KeepAliveEngine.POLICY_NO_RESTRICT.equals(item.powerKeeperPolicy);
                    TextView policyPill = u.controls.statusPill(
                            "HyperOS 省电：" + item.policyLabel(),
                            noRestrict ? u.good : u.warning,
                            noRestrict ? u.goodSoft : u.warningSoft);
                    row.addView(policyPill, CompanionUi.WRAP, CompanionUi.WRAP);
                }
                if (item.freezeState != KeepAliveEngine.FreezeState.UNKNOWN) {
                    u.gap(row, DesignTokens.SPACE_1);
                    int fg = item.freezeState == KeepAliveEngine.FreezeState.FROZEN ? u.danger
                            : (item.freezeState == KeepAliveEngine.FreezeState.ACTIVE ? u.good : u.muted);
                    int bg = item.freezeState == KeepAliveEngine.FreezeState.FROZEN ? u.dangerSoft
                            : (item.freezeState == KeepAliveEngine.FreezeState.ACTIVE ? u.goodSoft : u.surface);
                    TextView freezePill = u.controls.statusPill("进程状态：" + item.freezeLabel(), fg, bg);
                    row.addView(freezePill, CompanionUi.WRAP, CompanionUi.WRAP);
                }
            }
        }

        u.gap(card, DesignTokens.SPACE_3);
        card.addView(u.button(u.tr("Shizuku 一键通用保活"), R.drawable.ic_shield, true, () -> {
            sheet.dialog.dismiss();
            host.runShizukuKeepAlive();
        }), CompanionUi.MATCH, CompanionUi.WRAP);
        if (xiaomiRoot) {
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.button(u.tr("HyperOS Root 一键设「无限制」"), R.drawable.ic_sliders, false, () -> {
                sheet.dialog.dismiss();
                host.runHyperOsRootNoRestrict();
            }), CompanionUi.MATCH, CompanionUi.WRAP);
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.controls.ghostButton(u.tr("刷新状态（Root 冻结检测）"), R.drawable.ic_update, () -> {
                sheet.dialog.dismiss();
                host.refreshKeepAliveStatus(true);
            }), CompanionUi.MATCH, CompanionUi.WRAP);
            if (host.hasHyperOsBackups()) {
                u.gap(card, DesignTokens.SPACE_2);
                card.addView(u.controls.ghostButton(u.tr("恢复原省电策略"), R.drawable.ic_history, () -> {
                    sheet.dialog.dismiss();
                    host.runHyperOsRootRestore();
                }), CompanionUi.MATCH, CompanionUi.WRAP);
            }
        } else {
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.controls.ghostButton(u.tr("刷新电池白名单状态"), R.drawable.ic_update, () -> {
                sheet.dialog.dismiss();
                host.refreshKeepAliveStatus(false);
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);
    }

    void syncSheet() {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("检查同步状态"));
        sheet.step(u.tr("检查手表连接"), u.tr("打开三星智能穿戴，确认首页显示正确的手表型号与当前电量。需要核对手表备份时，可在手表设置的账号与备份页查看最近备份时间（如表款支持）。"));
        sheet.action(R.drawable.ic_watch, u.tr("打开三星智能穿戴"), "", host::openWear);
        sheet.step(u.tr("刷新健康数据与账号同步"), u.tr("打开三星健康，在「我的」页下拉刷新，查看今天的步数、最近一次睡眠和心率。在「设置 → 与三星账号同步」确认开关已开启，并核对最近同步时间。"));
        sheet.action(R.drawable.ic_heart, u.tr("打开三星健康"), "", () -> host.openCompanion(Catalog.HEALTH));
        sheet.step(u.tr("部分卡片显示小锁"), u.tr("国行三星健康 7.1.4.004 等版本可能提前显示功能卡片。部分功能取决于 One UI Watch 版本（如 One UI 9 Watch）、手表硬件或当地开放情况。点开卡片查看要求，用已有健康数据和账号同步时间判断同步状态。"));
        host.showSheet(sheet, this::syncSheet);
    }

    private void componentSettings(UiOverlays.BottomSheet sheet, boolean includeHealth) {
        Apps apps = host.apps();
        CompanionUi u = host.ui();
        componentSetting(sheet, Catalog.OS);
        componentSetting(sheet, Catalog.WEAR);
        boolean hasPlugin = false;
        for (String id : apps.ids()) {
            if (Catalog.plugin(id)) {
                hasPlugin = true;
                componentSetting(sheet, id);
            }
        }
        if (!hasPlugin) {
            u.linkRow(sheet.body, R.drawable.ic_plugin, "查找 Watch Manager 插件", "在应用管理中显示系统或隐藏应用，再搜索 Watch",
                    () -> host.openIntent(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)));
        }
        if (includeHealth) componentSetting(sheet, Catalog.HEALTH);
    }

    private void componentSetting(UiOverlays.BottomSheet sheet, String id) {
        Apps apps = host.apps();
        String name = apps.title(id);
        if (apps.installed(id) != null) {
            host.ui().linkRow(sheet.body, host.appIcon(id), name, "打开系统应用详情", () -> host.openAppDetails(id));
        } else {
            sheet.action(host.appIcon(id), name, "未安装 · 查看下载来源", () -> host.openAppDownload(id));
        }
    }
}
