package cn.watchcompanion.toolbox;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiChrome;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import io.github.watchsync.WatchSyncFacade;
import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/** Root edition capabilities: Root installer, HyperOS Root keep-alive, and LSPosed API 102 WatchSync integration. */
final class EditionCapabilities {
    private static final WeakHashMap<MainActivity, Runnable> LISTENERS = new WeakHashMap<>();

    private EditionCapabilities() {}

    static boolean isRootEdition() { return true; }
    static boolean isRootInstallerSupported() { return true; }
    static boolean isRootKeepAliveSupported() { return true; }
    static boolean isRootAvailable() { return RootInstaller.isRootAvailable(); }

    static void installWithRoot(List<File> apks, boolean allowDowngrade) throws Exception {
        RootInstaller.install(apks, allowDowngrade);
    }

    static List<KeepAliveEngine.PackageStatus> inspectRootStatus(Context context, Apps apps) throws Exception {
        return HyperOsRootKeepAlive.inspectRootStatus(context, apps);
    }

    static String applyHyperOsRootNoRestrict(Context context, Apps apps) throws Exception {
        return HyperOsRootKeepAlive.applyHyperOsRootNoRestrict(context, apps);
    }

    static String restoreHyperOsBackups(Context context, Apps apps) throws Exception {
        return HyperOsRootKeepAlive.restoreHyperOsBackups(context, apps);
    }

    static boolean canToggleNotificationListenerWithRoot() {
        return isRootKeepAliveSupported() && isRootAvailable();
    }

    static String setNotificationListenerWithRoot(Context context, Apps apps, String pkg,
                                                  ComponentName component, boolean enable) throws Exception {
        return HyperOsRootKeepAlive.setNotificationListenerWithRoot(context, apps, pkg, component, enable);
    }

    static String appTitle(CompanionUi u) { return u.tr("星表互联 Root"); }

    static void onActivityCreate(MainActivity activity, Runnable onChanged) {
        LISTENERS.put(activity, onChanged);
        WatchSyncFacade.init(activity.getApplicationContext(), onChanged);
    }

    static void onActivityResume(MainActivity activity) {
        WatchSyncFacade.onResume(activity.getApplicationContext());
    }

    static void onActivityDestroy(MainActivity activity) {
        Runnable listener = LISTENERS.remove(activity);
        if (listener != null) WatchSyncFacade.dispose(listener);
    }

    static int tabCount() { return 4; }
    static int accessTabIndex() { return 1; }
    static boolean isAccessTab(int tab) { return tab == accessTabIndex(); }

    static List<UiChrome.FloatingTabDock.TabItem> buildTabs(CompanionUi u, MainActivity activity) {
        return Arrays.asList(
                new UiChrome.FloatingTabDock.TabItem(tabTitle(u, 0), R.drawable.ic_update, () -> activity.switchToTab(0)),
                new UiChrome.FloatingTabDock.TabItem(tabTitle(u, 1), R.drawable.ic_sliders, () -> activity.switchToTab(1)),
                new UiChrome.FloatingTabDock.TabItem(tabTitle(u, 2), R.drawable.ic_watch, () -> activity.switchToTab(2)),
                new UiChrome.FloatingTabDock.TabItem(tabTitle(u, 3), R.drawable.ic_heart, () -> activity.switchToTab(3))
        );
    }

    static String tabTitle(CompanionUi u, int tab) {
        return switch (tab) {
            case 1 -> u.tr("权限设置");
            case 2 -> u.tr("系统联动");
            case 3 -> u.tr("健康生态");
            default -> u.tr("应用安装");
        };
    }

    static String tabKey(int tab) {
        return switch (tab) {
            case 1 -> "access";
            case 2 -> "sync";
            case 3 -> "health";
            default -> "updates";
        };
    }

    static void drawExtraTab(MainActivity activity, LinearLayout page, CompanionUi u, int tab) {
        if (tab == 2) {
            drawSyncTab(activity, page, u);
        } else if (tab == 3) {
            drawHealthTab(activity, page, u);
        }
    }

    private static void drawSyncTab(MainActivity activity, LinearLayout page, CompanionUi u) {
        drawModuleBanner(page, u);
        boolean active = WatchSyncFacade.isModuleActive();
        boolean watchReady = WatchSyncFacade.isWatchPluginReady(activity);
        String watchPlugin = WatchSyncFacade.activeWatchPluginOrDefault(activity);

        if (active) {
            u.gap(page, DesignTokens.SPACE_3);
            page.addView(u.controls.ghostButton(u.tr("刷新同步状态和权限"), R.drawable.ic_update, () -> {
                WatchSyncFacade.refreshBridge(activity);
                activity.refreshUi();
                activity.toast(u.tr("已刷新同步状态和权限"));
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        // 1. 时钟与闹钟
        boolean clockReady = WatchSyncFacade.isClockReady(activity);
        boolean clockCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_CLOCK);
        String clockSummary = WatchSyncFacade.hasSamsungStockClock(activity)
                ? u.tr("已安装三星时钟，小米时钟同步已暂停")
                : (clockReady ? u.tr("在手表上管理小米时钟的闹钟和计时提醒") : u.tr("请在 LSPosed 勾选小米时钟和手表插件"));
        LinearLayout clockCard = startCategoryCard(activity, page, u,
                u.tr("时钟与闹钟"), clockSummary, WatchSyncFacade.CAT_CLOCK, clockCat, active && clockReady,
                WatchSyncFacade.runtimeStatus(activity, "status_clock"));
        if (clockCat) {
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_ALARMS, u.tr("闹钟同步与控制"),
                    u.tr("手表可编辑普通闹钟、同步起床闹钟，响铃时可关闭或稍后提醒"),
                    false, active && clockReady);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_TIMERS, u.tr("计时器响铃控制"),
                    u.tr("手机计时结束时，可在手表上停止或重新计时"), false, active && clockReady);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_WORLD, u.tr("世界时钟同步功能（实验性）"),
                    u.tr("同步小米时钟的城市，部分手表可能无法导入"), false, active && clockReady);
        }

        // 2. 勿扰与模式
        boolean modesCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_MODES);
        boolean hasDndPolicy = WatchSyncFacade.hasDndPolicyAccess(activity);
        boolean dndEnabled = active && modesCat && WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_DND, false);
        String modesStatus = dndEnabled
                ? WatchSyncFacade.dndStatusLabel(WatchSyncFacade.runtimeStatus(activity, "status_modes")) : "";
        LinearLayout modesCard = startCategoryCard(activity, page, u,
                u.tr("勿扰与模式"),
                hasDndPolicy
                        ? u.tr("同步勿扰设置和手机上的就寝时间表")
                        : u.tr("用手表控制手机勿扰，需先授予勿扰权限"),
                WatchSyncFacade.CAT_MODES, modesCat, active && watchReady,
                modesStatus);
        if (modesCat) {
            addSyncToggle(activity, modesCard, u, WatchSyncFacade.KEY_DND, u.tr("勿扰模式双向同步"),
                    u.tr("在任一设备上开关勿扰，另一端同步切换，包括定时结束"), false, active && watchReady);
            if (dndEnabled && watchReady && WatchSyncFacade.WATCH7_PLUGIN.equals(watchPlugin)) {
                u.linkRow(modesCard, R.drawable.ic_update, u.tr("修复手表勿扰同步"),
                        u.tr(WatchSyncFacade.dndSetupLabel(activity)), () -> u.modal("开启手表端勿扰同步？",
                                "请只连接一块手表。将请求「" + WatchSyncFacade.watchName(activity) + "」开启同步，再发送「"
                                + WatchSyncFacade.phoneName(activity) + "」当前的勿扰状态。手机勿扰和睡眠计划由你单独设置。"
                                + "\n\n仅本次发送。提交后请切换手机勿扰，在手表上检查实际效果。")
                                .negative("取消", null)
                                .positive("确认开启", () -> activity.toast(WatchSyncFacade.requestDndSetup(activity)
                                        ? "已请求插件处理，请稍后检查手表" : "提交失败，请检查模块和同步开关"))
                                .show());
                boolean automatic = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_DND_RECOVERY, false);
                if (hasDndPolicy || automatic) {
                    boolean fast = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_DND_RECOVERY_FAST, false);
                    u.linkRow(modesCard, R.drawable.ic_watch, u.tr("从手表补收勿扰（实验）"),
                            automatic ? String.format(Locale.ROOT, u.tr("最短间隔 %d 分钟 · 查看上次结果"), fast ? 2 : 10)
                                    : u.tr("手表切换勿扰后手机没跟上？可手动或自动补收"),
                            () -> showDndRecovery(activity, u, hasDndPolicy));
                }
            }
            String schedule = u.tr("将手机的就寝时间、起床时间和重复日单向同步到手表");
            if (!clockReady) schedule += "\n" + clockSummary;
            addSyncToggle(activity, modesCard, u, WatchSyncFacade.KEY_SLEEP_SCHEDULE, u.tr("就寝时间表同步"),
                    schedule, false, active && watchReady && clockReady);
            if (!hasDndPolicy) {
                u.gap(modesCard, DesignTokens.SPACE_2);
                u.linkRow(modesCard, R.drawable.ic_sliders, u.tr("授予勿扰访问权限"),
                        u.tr("在系统设置中允许「星表互联 Root」控制勿扰"),
                        () -> activity.openIntentSafe(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
            }
        }

        boolean calCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_CALENDAR);
        LinearLayout calCard = startCategoryCard(activity, page, u, u.tr("日历与排班"),
                u.tr("双向同步日程，在手表上接收小米日历的排班提醒"),
                WatchSyncFacade.CAT_CALENDAR, calCat, active && watchReady, "");
        if (calCat) {
            boolean calRead = WatchSyncFacade.pluginHasPermission(activity, Manifest.permission.READ_CALENDAR);
            boolean calWrite = WatchSyncFacade.pluginHasPermission(activity, Manifest.permission.WRITE_CALENDAR);
            if (!calRead || !calWrite) {
                u.linkRow(calCard, R.drawable.ic_sliders, u.tr("打开手表插件权限设置"),
                        calRead ? u.tr("允许写入日历，把手表上的修改同步到手机") : u.tr("允许读写日历，在手机和手表上同步日程"),
                        () -> activity.openAppDetails(watchPlugin));
            }
            if (!WatchSyncFacade.isPackageTrusted(activity, "com.android.calendar")
                    || !WatchSyncFacade.isPackageScoped("com.android.calendar")) {
                calCard.addView(u.type(u.tr("同步排班需在 LSPosed 勾选小米日历"), 14, u.muted, 400));
            } else if (!WatchSyncFacade.calendarAppHasPermissions(activity)) {
                u.linkRow(calCard, R.drawable.ic_sliders, u.tr("打开小米日历权限设置"),
                        u.tr("允许读写日历，同步排班和提醒"), () -> activity.openAppDetails("com.android.calendar"));
            }
        }

        boolean notesOn = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_NOTIFICATIONS);
        String notesStatus = "";
        if (notesOn) {
            boolean scoped = WatchSyncFacade.isPackageTrusted(activity, "com.miui.notes")
                    && WatchSyncFacade.isPackageScoped("com.miui.notes");
            if (!scoped) notesStatus = u.tr("同步待办需在 LSPosed 勾选小米笔记");
            else if (!WatchSyncFacade.isTodoReady(activity)) notesStatus = u.tr("等待连接，请打开小米笔记");
        }
        startCategoryCard(activity, page, u, u.tr("通知与笔记待办"),
                u.tr("手表接收小米笔记提醒，新建或完成待办会同步到手机"),
                WatchSyncFacade.CAT_NOTIFICATIONS, notesOn, active && watchReady, notesStatus);

        boolean msgCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_MESSAGES);
        boolean xiaomiSms = WatchSyncFacade.isXiaomiDefaultSms(activity);
        LinearLayout msgCard = startCategoryCard(activity, page, u, u.tr("短信通信"),
                u.tr("在手表上收短信、查看记录、标记已读或回复"),
                WatchSyncFacade.CAT_MESSAGES, msgCat, active && watchReady,
                msgCat && !xiaomiSms ? u.tr("仅转发通知，收发短信需将小米短信设为默认应用") : "");
        if (msgCat && xiaomiSms && !WatchSyncFacade.pluginHasSmsPermissions(activity)) {
            u.linkRow(msgCard, R.drawable.ic_sliders, u.tr("打开手表插件短信权限"),
                    u.tr("允许插件读取和发送短信，方便在手表上回复"),
                    () -> activity.openAppDetails(watchPlugin));
        }

        boolean sysCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_SYSTEM_APPS);
        boolean weatherReady = WatchSyncFacade.isWeatherSourceReady(activity);
        boolean recorderReady = WatchSyncFacade.isPackageTrusted(activity, "com.android.soundrecorder")
                && WatchSyncFacade.isPackageScoped("com.android.soundrecorder");
        boolean audioPerm = WatchSyncFacade.pluginHasPermission(activity, Manifest.permission.READ_MEDIA_AUDIO);
        boolean budsReady = WatchSyncFacade.isPackageTrusted(activity, "com.xiaomi.bluetooth")
                && WatchSyncFacade.isPackageScoped("com.xiaomi.bluetooth");
        String budsText = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_XIAOMI_BUDS, false)
                ? WatchSyncFacade.formatBudsStatus(WatchSyncFacade.runtimeStatus(activity, "status_buds")) : "";
        String weatherText = WatchSyncFacade.runtimeStatus(activity, "status_weather");
        String sysStatus = !budsText.isEmpty() ? budsText : weatherText;
        LinearLayout sysCard = startCategoryCard(activity, page, u,
                u.tr("系统应用联动"),
                u.tr("同步天气和录音，用手表控制耳机和相机"),
                WatchSyncFacade.CAT_SYSTEM_APPS, sysCat, active && watchReady, sysStatus);
        if (sysCat) {
            String weatherSummary = u.tr("在手表上查看实时天气、空气质量和预报");
            if (!weatherReady) weatherSummary += "\n" + u.tr("请在 LSPosed 勾选小米天气");
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_WEATHER, u.tr("小米天气同步至手表"),
                    weatherSummary, false, active && watchReady && weatherReady);
            String recordingSummary = u.tr("在手机的录音机里回听手表录音");
            if (!recorderReady) recordingSummary += "\n" + u.tr("请在 LSPosed 勾选小米录音机");
            else if (!audioPerm) recordingSummary += "\n" + u.tr("请允许手表插件读取音频文件");
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_RECORDINGS, u.tr("手表录音同步至小米录音机"),
                    recordingSummary, false, active && watchReady && recorderReady && audioPerm);
            String budsSummary = u.tr("在手表上查看耳机电量，切换降噪或通透模式");
            if (!budsReady) budsSummary += "\n" + u.tr("请在 LSPosed 勾选小米蓝牙扩展");
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_XIAOMI_BUDS, u.tr("手表端控制小米耳机 Buds"),
                    budsSummary, false, active && watchReady && budsReady);
            addCameraControl(activity, sysCard, u, watchPlugin, active && watchReady);
        }
    }

    private static void addCameraControl(MainActivity activity, LinearLayout card, CompanionUi u,
                                         String watchPlugin, boolean interactive) {
        CameraBluetoothAccess access = CameraBluetoothAccess.inspect(activity.apps());
        boolean scoped = WatchSyncFacade.isCameraScoped();
        boolean pluginNearby = WatchSyncFacade.pluginHasNearbyPermission(activity);
        String summary = u.tr("从手表打开小米相机，实时取景、拍照或使用倒计时");
        if (!access.canPreview()) summary += "\n" + u.tr(access.label);
        else if (!scoped) summary += "\n" + u.tr("请在 LSPosed 勾选小米相机");
        else if (!pluginNearby) summary += "\n" + u.tr("手表插件未获「附近设备」权限");
        addSyncToggle(activity, card, u, WatchSyncFacade.KEY_CAMERA_CONTROL, u.tr("手表相机控制"),
                summary, false, interactive);
        if (!WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_CAMERA_CONTROL, false)) return;

        if (access.canPreview() && scoped && pluginNearby) {
            card.addView(buildRuntimeStatusPill(u, WatchSyncFacade.cameraPreviewStatusLabel(activity)),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }
        if (access == CameraBluetoothAccess.MISSING || access == CameraBluetoothAccess.BLOCKED) {
            addCameraPermissionActions(activity, card, u, access, null);
        }
        if ("bg_launch_denied".equals(WatchSyncFacade.runtimeStatus(activity, "status_camera_preview"))) {
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.button("一键修复小米相机后台拉起权限", R.drawable.ic_shield, true, () ->
                    WatchSyncFacade.runPairingPrepare(activity, report -> {
                        WatchSyncFacade.refreshBridge(activity);
                        activity.refreshUi();
                        activity.alert("后台拉起权限修复结果", report);
                    })), CompanionUi.MATCH, CompanionUi.WRAP);
        }
        if (!pluginNearby) {
            u.linkRow(card, R.drawable.ic_sliders, u.tr("授予手表插件「附近设备」权限"),
                    u.tr("允许插件连接附近设备，方便手表取景"),
                    () -> activity.openAppDetails(watchPlugin));
        }
        u.linkRow(card, R.drawable.ic_file, u.tr("如何开启 / 恢复手表「相机控制器」"),
                u.tr(WatchSyncFacade.cameraProbeStatusLabel(activity)),
                () -> showWatchCameraGuideSheet(activity, u, watchPlugin));
    }

    private static LinearLayout startCategoryCard(MainActivity activity, LinearLayout page, CompanionUi u,
                                                  String title, String subtitle, String categoryKey,
                                                  boolean enabled, boolean interactive, String runtimeStatus) {
        u.gap(page, DesignTokens.SPACE_4);
        LinearLayout card = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(card);
        LinearLayout masterRow = u.controls.switchRow(title, subtitle, enabled, interactive || enabled, (view, on) -> {
            if (!WatchSyncFacade.saveSyncSwitch(activity, categoryKey, on)) {
                activity.toast(u.tr("保存失败，请确认 LSPosed 模块已激活"));
            }
            activity.refreshUi();
        });
        card.addView(masterRow, CompanionUi.MATCH, CompanionUi.WRAP);
        if (runtimeStatus != null && !runtimeStatus.isEmpty()) {
            u.gap(card, DesignTokens.SPACE_2);
            TextView pill = buildRuntimeStatusPill(u, runtimeStatus);
            card.addView(pill, CompanionUi.WRAP, CompanionUi.WRAP);
        }
        return card;
    }

    private static TextView buildRuntimeStatusPill(CompanionUi u, String runtimeStatus) {
        boolean isError = runtimeStatus.contains("失败") || runtimeStatus.contains("异常")
                || runtimeStatus.contains("拒绝") || runtimeStatus.contains("未连接");
        boolean isWarning = !isError && (runtimeStatus.contains("待") || runtimeStatus.contains("暂停")
                || runtimeStatus.contains("未开启") || runtimeStatus.contains("断开"));
        boolean isGood = !isError && !isWarning && (runtimeStatus.contains("已同步")
                || runtimeStatus.contains("已连接") || runtimeStatus.contains("就绪") || runtimeStatus.contains("正常"));
        int fg = isError ? u.danger : (isWarning ? u.warning : (isGood ? u.good : u.info));
        int bg = isError ? u.dangerSoft : (isWarning ? u.warningSoft : (isGood ? u.goodSoft : u.infoSoft));
        TextView pill = u.controls.statusPill(runtimeStatus, fg, bg);
        pill.setMaxLines(2);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        return pill;
    }

    private static void showDndRecovery(MainActivity activity, CompanionUi ui, boolean hasAccess) {
        UiOverlays.BottomSheet sheet = ui.sheet(ui.tr("从手表补收勿扰（实验）"));
        String explanation = String.format(Locale.ROOT, ui.tr("「%1$s」会查询「%2$s」的勿扰状态，收到回复后尝试跟随手表。"),
                WatchSyncFacade.phoneName(activity), WatchSyncFacade.watchName(activity));
        sheet.body.addView(ui.type(explanation, 14, ui.muted, 400));
        ui.gap(sheet.body, DesignTokens.SPACE_4);
        TextView result = ui.type("请让手表保持想要的勿扰状态，再点「查询一次」", 14, ui.info, 500);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        sheet.body.addView(result);
        ui.gap(sheet.body, DesignTokens.SPACE_3);
        View query = ui.button("查询一次", R.drawable.ic_update, true, () -> {
            if (!WatchSyncFacade.requestDndRecovery(activity)) activity.toast("暂时无法查询，请检查勿扰权限或稍后再试");
        });
        query.setEnabled(hasAccess);
        sheet.body.addView(query, CompanionUi.MATCH, CompanionUi.WRAP);
        addSyncToggle(activity, sheet.body, ui, WatchSyncFacade.KEY_DND_RECOVERY, ui.tr("自动补收"),
                hasAccess ? ui.tr("默认至少间隔 10 分钟。手表断连、电量低于 20% 或未知、手机省电时暂停")
                        : ui.tr("请先允许星表互联控制勿扰"), false, hasAccess);
        addSyncToggle(activity, sheet.body, ui, WatchSyncFacade.KEY_DND_RECOVERY_FAST, ui.tr("缩短间隔至 2 分钟"),
                ui.tr("开启自动补收后，最快每 2 分钟查询一次，手表可能更耗电"), false, hasAccess);
        sheet.dialog.setOnShowListener(dialog -> {
            Runnable stop = WatchSyncFacade.observeDndRecovery(activity, result::setText);
            sheet.dialog.setOnDismissListener(closed -> stop.run());
        });
        sheet.show();
    }

    private static void addSyncToggle(MainActivity activity, LinearLayout card, CompanionUi u,
                                      String key, String title, String summary,
                                      boolean defaultValue, boolean interactive) {
        u.gap(card, DesignTokens.SPACE_1);
        u.rule(card);
        u.gap(card, DesignTokens.SPACE_1);
        boolean current = WatchSyncFacade.getRemoteBool(key, defaultValue);
        LinearLayout row = u.controls.switchRow(title, summary, current, interactive || current, (v, on) -> {
            if (!WatchSyncFacade.saveSyncSwitch(activity, key, on)) {
                activity.toast(u.tr("保存失败，请确认 LSPosed 模块已激活"));
            }
            activity.refreshUi();
        });
        card.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
    }

    private static void drawHealthTab(MainActivity activity, LinearLayout page, CompanionUi u) {
        drawModuleBanner(page, u);
        boolean active = WatchSyncFacade.isModuleActive();

        // 1. 小米运动健康生态（阶段 4）
        String miVersion = WatchSyncFacade.packageVersionName(activity, "com.mi.health");
        boolean miTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.mi.health");
        boolean miReady = WatchSyncFacade.isXiaomiHealthReady(activity);
        String shVer = WatchSyncFacade.packageVersionName(activity, Catalog.HEALTH);
        boolean sHealthTrusted = WatchSyncFacade.isPackageTrusted(activity, Catalog.HEALTH);
        boolean sHealthReady = WatchSyncFacade.isSamsungHealthReady(activity);
        boolean bridgeReady = active && miReady && sHealthReady;

        u.section(page, u.tr("小米运动健康融合"));
        LinearLayout miCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(miCard);
        String miStatus = miVersion.isEmpty() || !miTrusted ? u.tr("请先安装官方版本")
                : !miReady ? u.tr("请在 LSPosed 勾选小米运动健康") : miVersion + " · " + u.tr("已在 LSPosed 勾选");
        u.linkRow(miCard, R.drawable.ic_heart, u.tr("小米运动健康"), miStatus,
                () -> launchPackage(activity, "com.mi.health"));
        u.gap(miCard, DesignTokens.SPACE_2);
        TextView connection = u.controls.statusPill("", u.info, u.infoSoft);
        connection.setVisibility(View.GONE);
        connection.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private Runnable stop;
            @Override public void onViewAttachedToWindow(View view) {
                stop = WatchSyncFacade.observeWatchConnection(activity, text -> {
                    String label = text == null ? "" : text.trim();
                    connection.setText(label);
                    connection.setVisibility(label.isEmpty() ? View.GONE : View.VISIBLE);
                });
            }
            @Override public void onViewDetachedFromWindow(View view) {
                if (stop != null) stop.run();
            }
        });
        miCard.addView(connection, CompanionUi.WRAP, CompanionUi.WRAP);

        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_HEALTH_INDICATOR, u.tr("顶部手表连接状态徽章"),
                u.tr("在小米运动健康首页查看手表是否已连接"), false, active && miReady);
        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_DEVICE_CENTER, u.tr("融合设备中心与查找手表响铃"),
                u.tr("在小米设备中心查电量或让手表响铃"), false, active && miReady);

        String samsungSetup = shVer.isEmpty() || !sHealthTrusted ? u.tr("请在「应用安装」下载官方版三星健康")
                : u.tr("请在 LSPosed 勾选三星健康");
        String syncHint = miReady && !sHealthReady ? "\n" + samsungSetup : "";
        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_HEALTH_DATA, u.tr("手表 → 小米运动健康 7 天数据同步"),
                u.tr("从三星健康导入近 7 天的手表记录") + syncHint, false, bridgeReady);

        if (bridgeReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_XIAOMI_HEALTH_DATA, false)) {
            int mask = WatchSyncFacade.healthMetricMask(activity);
            addHealthMetricGrid(activity, miCard, u, mask);
            u.gap(miCard, DesignTokens.SPACE_2);
            addSyncStatus(miCard, u, WatchSyncFacade.healthSyncStatus(activity));
        }

        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_SCALE_EXPORT, u.tr("小米体重秤 / 体脂秤 → 三星健康"),
                u.tr("同步本人体重和已测得的体脂率、脂肪量和骨骼肌量") + syncHint, false, bridgeReady);
        if (bridgeReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_SCALE_EXPORT, false)) {
            u.gap(miCard, DesignTokens.SPACE_2);
            addSyncStatus(miCard, u, WatchSyncFacade.scaleExportStatus(activity));
        }

        // 2. 三星健康深度增强与 SHM（阶段 5）
        u.section(page, u.tr("三星健康深度增强与 SHM"));
        LinearLayout shCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(shCard);
        u.linkRow(shCard, R.drawable.ic_heart, u.tr("三星健康"),
                sHealthReady ? shVer + " · " + u.tr("已在 LSPosed 勾选") : samsungSetup,
                () -> launchPackage(activity, Catalog.HEALTH));

        boolean shmTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.samsung.android.shealthmonitor");
        boolean shmReady = WatchSyncFacade.isShmReady(activity);
        String monitorSummary = u.tr("在非三星手机上查看兼容手表的血压和心电图记录");
        if (!shmReady) {
            monitorSummary += "\n" + u.tr(shmTrusted ? "请在 LSPosed 勾选健康监测器"
                    : "请在「应用安装」下载官方版健康监测器");
        }
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHM, u.tr("Samsung Health Monitor 兼容"),
                monitorSummary, false, active && shmReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_DEV_MODE, u.tr("三星健康开发者模式"),
                u.tr("需要调试时，在三星健康中显示开发者选项"), false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_REGION, u.tr("国家/地区伪装（12 区切换）"),
                u.tr("切换三星健康的地区，试用当地开放的功能"), false, active && sHealthReady);

        boolean regionOn = sHealthReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_SHEALTH_REGION, false);
        if (regionOn) {
            u.gap(shCard, DesignTokens.SPACE_2);
            u.linkRow(shCard, R.drawable.ic_sliders, u.tr("目标国家/地区"),
                    WatchSyncFacade.selectedSHealthCountryLabel(activity),
                    () -> showRegionPickerSheet(activity, u));
        }

        boolean chinaMapBundle = WatchSyncFacade.isChinaMapBundleSupported(activity);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_CHINA_MAP, u.tr("强制锁定中国高德地图"),
                u.tr(sHealthReady && !chinaMapBundle ? "当前版本的三星健康缺少高德地图"
                        : "切换地区后仍用高德地图查看运动轨迹"), false, active && sHealthReady && chinaMapBundle);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_BRIDGE, u.tr("SH Bridge 第三方数据桥接"),
                u.tr("放宽第三方应用读写三星健康数据的限制。仅用星表互联同步可关闭"), false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_WATCH_TRACKERS, u.tr("解锁隐藏手表追踪项"),
                u.tr("显示抗氧化指数、血管负荷等卡片，需手表支持"), false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_QUARTERLY_RECAP, u.tr("解锁季度健康回顾"),
                u.tr("按季度回顾健康数据，查看变化趋势"), false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_PHONE_UNLOCKS, u.tr("手机端健康工具"),
                u.tr("用 AI 拍照估算热量、扫描药品或查看健康档案"), false, active && sHealthReady);

        boolean hsTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.samsung.android.swsportplugin");
        boolean hsReady = WatchSyncFacade.isHealthServiceReady(activity);
        String serviceSummary = u.tr("非三星手机上，AI 识餐不可用或三星账号未识别时可尝试开启");
        if (!hsReady) {
            serviceSummary += "\n" + u.tr(hsTrusted ? "请在 LSPosed 勾选三星健康服务"
                    : "请在「应用安装」下载官方版健康服务");
        }
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_HEALTH_SERVICE_COMPAT, u.tr("三星健康服务兼容补丁"),
                serviceSummary, false, active && hsReady);

        if (!shVer.isEmpty()) {
            u.gap(shCard, DesignTokens.SPACE_3);
            shCard.addView(u.button(u.tr("重启三星健康立即生效"), R.drawable.ic_update, true, () -> {
                u.modal(u.tr("重启三星健康？"), u.tr("将通过 Root 强制停止并重新启动三星健康，以便新配置立即生效。"))
                        .negative(u.tr("取消"), null)
                        .positive(u.tr("确认重启"), () -> {
                            activity.toast(u.tr("正在通过 Root 重启三星健康…"));
                            WatchSyncFacade.restartSamsungHealth(activity, ok -> {
                                if (ok) {
                                    activity.toast(u.tr("已重启三星健康"));
                                } else {
                                    activity.toast(u.tr("Root 强停失败，请手动强行停止三星健康"));
                                    activity.openAppDetails(Catalog.HEALTH);
                                }
                            });
                        })
                        .show();
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }
    }

    private static void addSyncStatus(LinearLayout card, CompanionUi ui, WatchSyncFacade.SyncStatus status) {
        TextView pill = switch (status.tone()) {
            case WAITING -> ui.controls.statusPill(status.label(), ui.muted, ui.subtle);
            case ACTIVE -> ui.controls.statusPill(status.label(), ui.info, ui.infoSoft);
            case SUCCESS -> ui.controls.statusPill(status.label(), ui.good, ui.goodSoft);
            case WARNING -> ui.controls.statusPill(status.label(), ui.warning, ui.warningSoft);
            case ERROR -> ui.controls.statusPill(status.label(), ui.danger, ui.dangerSoft);
        };
        card.addView(pill, CompanionUi.WRAP, CompanionUi.WRAP);
    }

    private static void addHealthMetricGrid(MainActivity activity, LinearLayout card, CompanionUi u, int currentMask) {
        String[] labels = {"步数记录", "心率记录", "睡眠分期", "血氧饱和度", "运动消耗", "运动锻炼"};
        int[] bits = {
                WatchSyncFacade.METRIC_STEPS,
                WatchSyncFacade.METRIC_HEART_RATE,
                WatchSyncFacade.METRIC_SLEEP,
                WatchSyncFacade.METRIC_OXYGEN,
                WatchSyncFacade.METRIC_CALORIES,
                WatchSyncFacade.METRIC_EXERCISE
        };
        int selectedCount = 0;
        for (int bit : bits) {
            if ((currentMask & bit) != 0) selectedCount++;
        }
        u.gap(card, DesignTokens.SPACE_2);
        LinearLayout gridBox = u.controls.card(u.subtle, 0, DesignTokens.SPACE_3, DesignTokens.SPACE_2);
        card.addView(gridBox, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout headerRow = u.row();
        gridBox.addView(headerRow, CompanionUi.MATCH, CompanionUi.WRAP);
        u.weight(headerRow, u.type(u.tr("同步指标"), 12, u.muted, 600));
        headerRow.addView(u.controls.statusPill("已选 " + selectedCount + "/" + bits.length + " 项", u.accent, u.accentSoft),
                CompanionUi.WRAP, CompanionUi.WRAP);
        u.gap(gridBox, DesignTokens.SPACE_1);
        for (int index = 0; index < bits.length; index += 2) {
            LinearLayout row = u.row();
            gridBox.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
            addMetricCell(activity, row, u, labels[index], bits[index], currentMask);
            if (index + 1 < bits.length) {
                u.gap(row, DesignTokens.SPACE_1);
                addMetricCell(activity, row, u, labels[index + 1], bits[index + 1], currentMask);
            }
        }
    }

    private static void addMetricCell(MainActivity activity, LinearLayout row, CompanionUi u,
                                      String title, int metricBit, int currentMask) {
        boolean checked = (currentMask & metricBit) != 0;
        CheckBox box = u.controls.styledCheckBox(title, checked, (view, on) -> {
            if (!WatchSyncFacade.toggleHealthMetric(activity, metricBit, on)) {
                activity.toast(u.tr("保存指标配置失败"));
            }
            activity.refreshUi();
        });
        u.pad(box, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        u.weight(row, box);
    }

    private static void showRegionPickerSheet(MainActivity activity, CompanionUi u) {
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("选择三星健康伪装地区"));
        List<String> codes = WatchSyncFacade.shealthCountryCodes();
        List<String> labels = WatchSyncFacade.shealthCountryLabels(activity);
        String current = WatchSyncFacade.selectedSHealthCountryCode();
        for (int i = 0; i < codes.size(); i++) {
            final String code = codes.get(i);
            final String label = labels.get(i);
            boolean selected = code.equals(current);
            u.linkRow(sheet.body, selected ? R.drawable.ic_shield : R.drawable.ic_sliders,
                    label, selected ? u.tr("当前已选") : u.tr("点击切换"), () -> {
                        if (WatchSyncFacade.setSHealthCountryCode(code)) {
                            activity.toast("已切换为 " + label + "，重启三星健康生效");
                        } else {
                            activity.toast("保存失败，请确认 LSPosed 模块已激活");
                        }
                        sheet.dialog.dismiss();
                        activity.refreshUi();
                    });
            if (i < codes.size() - 1) u.insetRule(sheet.body, DesignTokens.SPACE_1);
        }
        activity.showSheet(sheet, () -> showRegionPickerSheet(activity, u));
    }

    private static void launchPackage(MainActivity activity, String pkg) {
        Intent intent = activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) {
            activity.toast("未安装对应应用，可在应用安装页获取");
        } else {
            activity.openIntentSafe(intent);
        }
    }

    static void drawRootAccessSection(MainActivity activity, LinearLayout page, CompanionUi u) {
        drawModuleBanner(page, u);

        u.section(page, u.tr("Root 一键配对准备"));
        LinearLayout pairingCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        page.addView(pairingCard);
        boolean running = WatchSyncFacade.isPairingRunning();
        Set<String> managed = WatchSyncFacade.managedPackages();
        pairingCard.addView(u.type(u.tr("配对前批量设置蓝牙、位置、通知和后台权限。HyperOS 还会设置自启动、锁屏显示及省电策略"), 13, u.muted, 400));
        if (!managed.isEmpty()) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            pairingCard.addView(u.controls.statusPill(
                    "已配置 " + managed.size() + " 个配套组件", u.good, u.goodSoft),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }
        u.gap(pairingCard, DesignTokens.SPACE_3);
        pairingCard.addView(u.button(
                running ? "正在执行 Root 配对准备…" : "一键执行 Root 配对准备",
                R.drawable.ic_shield, true, () -> {
                    if (WatchSyncFacade.isPairingRunning()) return;
                    WatchSyncFacade.runPairingPrepare(activity, report -> {
                        activity.refreshUi();
                        activity.alert("Root 配对准备结果", report);
                    });
                }), CompanionUi.MATCH, CompanionUi.WRAP);

        String lastSummary = WatchSyncFacade.lastPairingSummary();
        if (!running && KeepAliveEngine.isXiaomiOrHyperOs(activity)) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            pairingCard.addView(u.controls.ghostButton("复查后台权限（只读）", R.drawable.ic_shield,
                    () -> activity.refreshKeepAliveStatus(true)), CompanionUi.MATCH, CompanionUi.WRAP);
            if (activity.apps().installed(WatchSyncFacade.WATCH7_PLUGIN) != null) {
                u.gap(pairingCard, DesignTokens.SPACE_2);
                String pluginTitle = activity.apps().title(WatchSyncFacade.WATCH7_PLUGIN);
                pairingCard.addView(u.controls.ghostButton("修复「" + pluginTitle + "」后台设置", R.drawable.ic_sliders, () ->
                        u.modal("修复「" + pluginTitle + "」后台设置？",
                                "仅对三星签名的该插件使用 Root。尝试开启锁屏显示，并备份原省电策略后将「智能限制」改为「无限制」。无法确认的项目将跳过。不会重新配对或修改其他应用。"
                                + "\n\n锁屏显示可在插件权限中关闭；省电策略可在后台保活页恢复。")
                                .negative("取消", null)
                                .positive("确认修复", () -> activity.runBackgroundRepair(WatchSyncFacade.WATCH7_PLUGIN,
                                        () -> Watch7Background.repair(activity.apps()))).show()), CompanionUi.MATCH, CompanionUi.WRAP);
            }
        }
        if (!lastSummary.isEmpty()) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            pairingCard.addView(u.controls.ghostButton("查看上次配对报告", R.drawable.ic_file,
                    () -> activity.alert("上次 Root 配对报告", lastSummary)), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        u.gap(pairingCard, DesignTokens.SPACE_3);
        u.rule(pairingCard);
        LinearLayout bootRow = u.controls.switchRow(
                u.tr("开机恢复后台运行和通知权限"),
                u.tr("重启后让配套应用继续在后台接收通知"),
                WatchSyncFacade.isReapplyAtBoot(),
                (v, on) -> {
                    WatchSyncFacade.setReapplyAtBoot(activity, on);
                    activity.refreshUi();
                });
        pairingCard.addView(bootRow, CompanionUi.MATCH, CompanionUi.WRAP);

        boolean moduleActive = WatchSyncFacade.isModuleActive();
        u.rule(pairingCard);
        LinearLayout regionRow = u.controls.switchRow(
                u.tr("手表地区配对修复"),
                u.tr("国内 SIM 卡搭配海外三星账号，下载插件报错 2005 或 2006 时可尝试开启"),
                WatchSyncFacade.isWearableSimPatchEnabled(),
                moduleActive,
                (v, on) -> {
                    if (!WatchSyncFacade.setWearableSimPatchEnabled(on)) {
                        activity.toast(u.tr("请先在 LSPosed 中启用星表互联 Root 模块"));
                        activity.refreshUi();
                    }
                });
        pairingCard.addView(regionRow, CompanionUi.MATCH, CompanionUi.WRAP);

        if (KeepAliveEngine.isXiaomiOrHyperOs(activity)) {
            u.rule(pairingCard);
            boolean pkSupported = WatchSyncFacade.isPowerKeeperHookSupported(activity);
            LinearLayout pkRow = u.controls.switchRow(
                    u.tr("PowerKeeper 原生无限制策略"),
                    pkSupported
                            ? u.tr("重启或更新系统后，尽量让配套应用保持「无限制」")
                            : u.tr("当前系统版本暂不支持，请在「四个组件的后台保活」中设置「无限制」"),
                    WatchSyncFacade.isNativePowerKeeperEnabled(),
                    moduleActive && pkSupported,
                    (v, on) -> {
                        if (!WatchSyncFacade.setNativePowerKeeperEnabled(on)) {
                            activity.toast(u.tr("请先在 LSPosed 中启用星表互联 Root 模块"));
                            activity.refreshUi();
                        }
                    });
            pairingCard.addView(pkRow, CompanionUi.MATCH, CompanionUi.WRAP);
        }

        u.gap(pairingCard, DesignTokens.SPACE_3);
        u.rule(pairingCard);
        u.gap(pairingCard, DesignTokens.SPACE_1);
        DiagnosticReport.addEntry(activity, pairingCard, u, WatchSyncFacade.diagnosticEntryCount());
    }

    private static void drawModuleBanner(LinearLayout page, CompanionUi u) {
        boolean active = WatchSyncFacade.isModuleActive();
        int api = WatchSyncFacade.apiVersion();
        int scopeCount = WatchSyncFacade.scope().size();
        u.gap(page, DesignTokens.SPACE_4);
        LinearLayout box = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        page.addView(box);
        LinearLayout header = u.row();
        box.addView(header);
        int fg = active ? u.good : u.warning;
        int bg = active ? u.goodSoft : u.warningSoft;
        header.addView(u.tile(R.drawable.ic_layers, 40, fg, bg), u.dp(40), u.dp(40));
        u.gap(header, DesignTokens.SPACE_3);
        LinearLayout col = u.column();
        u.weight(header, col);
        col.addView(u.type(u.tr("LSPosed 模块状态"), 13, u.muted, 550));
        u.gap(col, 2);
        col.addView(u.type(active ? "已激活 · API " + api : u.tr("未激活或未连接"), 18, u.ink, 700));
        u.gap(box, DesignTokens.SPACE_2);
        box.addView(u.type(
                active
                        ? String.format(Locale.ROOT, u.tr("已在 LSPosed 中勾选 %d 个应用"), scopeCount)
                        : u.tr("在 LSPosed 启用「星表互联 Root」，勾选推荐应用后重新打开这些应用"),
                13, u.muted, 400));
    }

    static String syncDiagnostics(Context context) {
        return WatchSyncFacade.diagnosticState(context) + WatchSyncFacade.exportDiagnosticLog();
    }
    static void clearSyncDiagnostics() { WatchSyncFacade.clearDiagnosticLog(); }

    private static void addCameraPermissionActions(MainActivity activity, LinearLayout card, CompanionUi ui,
                                                   CameraBluetoothAccess access, UiOverlays.BottomSheet guide) {
        if (access == CameraBluetoothAccess.MISSING) {
            card.addView(ui.button(ui.tr("一键修复小米相机蓝牙权限"), R.drawable.ic_shield, true, () ->
                    ui.modal(ui.tr("允许小米相机连接蓝牙？"),
                            ui.tr("仅通过 Root 为当前用户的小米原厂相机授予蓝牙连接权限，用于手表实时取景。不会授予扫描、广播权限或修改手表插件。"))
                            .negative(ui.tr("取消"), null)
                            .positive(ui.tr("确认修复"), () -> {
                                if (guide != null) guide.dialog.dismiss();
                                activity.runAppRepair(CameraBluetoothAccess.PACKAGE, "正在复查小米相机蓝牙权限…",
                                        "小米相机蓝牙权限", () -> CameraBluetoothAccess.repair(activity.apps()));
                            }).show()), CompanionUi.MATCH, CompanionUi.WRAP);
            ui.gap(card, DesignTokens.SPACE_2);
        }
        ui.linkRow(card, R.drawable.ic_sliders, ui.tr("小米相机权限"),
                ui.tr(guide == null ? "在系统设置中检查「附近设备」" : access.label), () -> {
                    if (guide != null) guide.dialog.dismiss();
                    activity.openAppDetails(CameraBluetoothAccess.PACKAGE);
                });
    }

    private static void showWatchCameraGuideSheet(MainActivity activity, CompanionUi u, String watchPlugin) {
        UiOverlays.BottomSheet sheet = u.sheet("如何开启手表「相机控制器」");

        u.section(sheet.body, "检查附近设备权限");
        LinearLayout permCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        sheet.body.addView(permCard, CompanionUi.MATCH, CompanionUi.WRAP);
        addCameraPermissionActions(activity, permCard, u, CameraBluetoothAccess.inspect(activity.apps()), sheet);
        u.insetRule(permCard, DesignTokens.SPACE_1);
        String pluginPkg = resolveInstalledPackage(activity, watchPlugin, Catalog.WEAR);
        u.linkRow(permCard, R.drawable.ic_plugin, "Galaxy Watch 插件权限",
                u.tr("检查手表插件是否已获「附近设备」权限"),
                () -> activity.openAppDetails(pluginPkg));

        u.gap(sheet.body, DesignTokens.SPACE_4);
        LinearLayout noticeCard = u.controls.card(u.warningSoft, u.border, DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        sheet.body.addView(noticeCard, CompanionUi.MATCH, CompanionUi.WRAP);
        noticeCard.addView(u.type("仅在控制器被停用时，需重置手表后重新配对才能恢复", 15, u.warning, 650));
        u.gap(noticeCard, DesignTokens.SPACE_1);
        noticeCard.addView(u.type(
                "首次配对时如果未启用「星表互联 Root」，手表的「相机控制器」可能已停用。重置会清除手表数据，请先备份。",
                13, u.ink, 400));

        u.section(sheet.body, "重置并开启步骤");
        LinearLayout stepsCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        sheet.body.addView(stepsCard, CompanionUi.MATCH, CompanionUi.WRAP);
        addGuideStep(stepsCard, u,
                "1. 重置前确认模块已启用并按需备份",
                "在 LSPosed 启用「星表互联 Root」，勾选 Galaxy Watch 插件和小米相机。在「系统联动 → 系统应用联动」开启「手表相机控制」，再用 Galaxy Wearable 备份手表数据。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        addGuideStep(stepsCard, u,
                "2. 重置手表并使用当前手机重新配对",
                "备份完成后，在手表上打开「设置 → 常规 → 重置」。重置后与当前手机重新配对，检查手表应用列表中是否有「相机控制器」。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        addGuideStep(stepsCard, u,
                "3. 在手表上取景和拍照",
                "解锁手机，让小米相机停留在拍照模式，再打开手表上的「相机控制器」。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        u.rule(stepsCard);
        u.gap(stepsCard, DesignTokens.SPACE_1);
        u.linkRow(stepsCard, R.drawable.ic_watch, "打开 Galaxy Wearable",
                u.tr("备份手表数据、重置手表或重新配对"),
                () -> launchPackage(activity, Catalog.WEAR));

        activity.showSheet(sheet, () -> showWatchCameraGuideSheet(activity, u, watchPlugin));
    }

    private static void addGuideStep(LinearLayout card, CompanionUi u, String title, String detail) {
        card.addView(u.type(title, 14, u.ink, 650));
        u.gap(card, DesignTokens.SPACE_1);
        card.addView(u.type(detail, 13, u.muted, 400));
    }

    private static String resolveInstalledPackage(MainActivity activity, String preferred, String fallback) {
        if (preferred != null && !preferred.isEmpty()) {
            try {
                activity.getPackageManager().getPackageInfo(preferred, 0);
                return preferred;
            } catch (Exception ignored) {}
        }
        return fallback;
    }
}
