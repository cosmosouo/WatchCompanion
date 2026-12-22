package cn.watchcompanion.toolbox;

import android.content.Intent;
import android.provider.Settings;
import android.widget.LinearLayout;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiOverlays;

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
    }

    private final Host host;

    GuideSheets(Host host) {
        this.host = host;
    }

    void drawSection(LinearLayout page) {
        CompanionUi u = host.ui();
        u.section(page, "配对与同步");
        LinearLayout guide = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        page.addView(guide);
        u.linkRow(guide, R.drawable.ic_watch, "首次配对手表", "连接手表，处理“无法设置您的手表”", this::pairingSheet);
        u.insetRule(guide, DesignTokens.SPACE_4);
        u.linkRow(guide, R.drawable.ic_shield, "四个组件的后台保活", "检查权限、电池限制、自启动和多任务锁定", this::backgroundSheet);
        u.insetRule(guide, DesignTokens.SPACE_4);
        u.linkRow(guide, R.drawable.ic_heart, "检查同步状态", "核对手表电量、健康数据和账号同步", this::syncSheet);
    }

    void pairingSheet() {
        UiOverlays.BottomSheet sheet = host.ui().sheet("首次配对手表");
        sheet.step("从三星智能穿戴开始", "让手表停在初始语言或配对界面，在手机打开三星智能穿戴，选择添加设备并核对配对码。Wear OS 中国版作为配套服务使用。");
        sheet.step("安装对应的 Watch Manager", "保持联网，三星智能穿戴会按表款从三星服务查找并下载型号插件。按向导确认安装和所需权限，直到显示手表主页。");
        sheet.action(R.drawable.ic_watch, "打开三星智能穿戴", "", host::openWear);
        sheet.action(R.drawable.ic_update, "遇到“无法设置您的手表”", "清理配对记录并重新连接", this::pairingRecoverySheet);
        host.showSheet(sheet, this::pairingSheet);
    }

    void pairingRecoverySheet() {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet("无法设置您的手表");
        sheet.step("1. 先点报错弹窗里的“确定”", "让配对向导完成清理，再退出应用。直接从最近任务划掉可能留下旧状态。");
        sheet.step("2. 取消旧蓝牙配对", "在手机蓝牙设置里取消这只手表的配对。如果手表已越过初始界面且无法重新进入配对，先备份需要保留的数据，再在手表上恢复出厂设置。重置会清除手表数据。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开蓝牙设置", "", () -> host.openIntent(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        sheet.step("3. 逐一强行停止三个组件", "在应用详情中分别强行停止 Wear OS 中国版、三星智能穿戴和这只手表的 Watch Manager。只停止 Wear OS 可能让旧插件进程继续运行。");
        componentSettings(sheet, false);
        sheet.step("4. 重新连接", "从三星智能穿戴重新搜索手表，按向导完成连接。");
        sheet.action(R.drawable.ic_watch, "重新打开三星智能穿戴", "", host::openWear);
        host.showSheet(sheet, this::pairingRecoverySheet);
    }

    void backgroundSheet() {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet("四个组件的后台保活");
        sheet.step("找到这四个组件", "在应用管理中显示系统或隐藏应用，搜索 Wear、Watch 或三星。逐个检查 Wear OS 中国版、三星智能穿戴、对应的 Watch Manager 和三星健康。");
        sheet.step("识别型号插件", "Watch4、Watch7 可搜索 Galaxy Watch4 Manager、Galaxy Watch7 Manager。Watch8 / Watch9 可搜索统一插件 watchuniteplugin。以配对向导实际安装的插件为准。");
        componentSettings(sheet, true);
        sheet.step("权限与通知", "按功能检查蓝牙／附近设备、位置、电话、通讯录和身体传感器。需要转发消息时，为三星智能穿戴或对应插件开启通知使用权。如果配对向导需要识别已装插件，可在提供“读取应用列表”的手机上允许此权限。设好后，可分别强行停止 Wear OS 中国版和 Watch Manager，再打开三星智能穿戴重连。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开系统通知使用权", "", () -> host.openIntent(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        sheet.step("耗电与启动管理", "逐个将电池策略设为“无限制”“允许完全后台”或“不优化”，再到系统设置或手机管家开启自启动和后台关联启动。重点检查三星智能穿戴和型号插件。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开电池优化设置", "", () -> host.openIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        sheet.step("锁定最近任务", "打开最近任务列表，锁定三星智能穿戴和三星健康。锁定入口因手机系统而异，通常在任务卡片菜单里。");
        host.showSheet(sheet, this::backgroundSheet);
    }

    void syncSheet() {
        UiOverlays.BottomSheet sheet = host.ui().sheet("检查同步状态");
        sheet.step("检查手表连接", "打开三星智能穿戴，确认首页显示正确的手表型号与当前电量。需要核对手表备份时，可在手表设置的账号与备份页查看最近备份时间（如表款支持）。");
        sheet.action(R.drawable.ic_watch, "打开三星智能穿戴", "", host::openWear);
        sheet.step("刷新健康数据与账号同步", "打开三星健康，在“我的”页下拉刷新，查看今天的步数、最近一次睡眠和心率。在“设置 → 与三星账号同步”确认开关已开启，并核对最近同步时间。");
        sheet.action(R.drawable.ic_heart, "打开三星健康", "", () -> host.openCompanion(Catalog.HEALTH));
        sheet.step("部分卡片显示小锁", "国行三星健康 7.1.4.004 等版本可能提前显示功能卡片。部分功能取决于 One UI Watch 版本（如 One UI 9 Watch）、手表硬件或当地开放情况。点开卡片查看要求，用已有健康数据和账号同步时间判断同步状态。");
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
