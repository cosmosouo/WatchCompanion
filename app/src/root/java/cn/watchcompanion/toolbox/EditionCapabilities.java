package cn.watchcompanion.toolbox;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Switch;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiChrome;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import io.github.watchsync.WatchSyncFacade;
import java.io.File;
import java.util.Arrays;
import java.util.List;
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
    static int accessTabIndex() { return 3; }
    static boolean isAccessTab(int tab) { return tab == 3; }

    static List<UiChrome.FloatingTabDock.TabItem> buildTabs(CompanionUi u, MainActivity activity) {
        return Arrays.asList(
                new UiChrome.FloatingTabDock.TabItem(u.tr("应用更新"), R.drawable.ic_update, () -> activity.switchToTab(0)),
                new UiChrome.FloatingTabDock.TabItem(u.tr("系统联动"), R.drawable.ic_watch, () -> activity.switchToTab(1)),
                new UiChrome.FloatingTabDock.TabItem(u.tr("健康生态"), R.drawable.ic_heart, () -> activity.switchToTab(2)),
                new UiChrome.FloatingTabDock.TabItem(u.tr("权限设置"), R.drawable.ic_sliders, () -> activity.switchToTab(3))
        );
    }

    static String tabTitle(CompanionUi u, int tab) {
        return switch (tab) {
            case 1 -> u.tr("系统联动");
            case 2 -> u.tr("健康生态");
            case 3 -> u.tr("权限设置");
            default -> u.tr("应用更新");
        };
    }

    static String tabKey(int tab) {
        return switch (tab) {
            case 1 -> "sync";
            case 2 -> "health";
            case 3 -> "access";
            default -> "updates";
        };
    }

    static void drawExtraTab(MainActivity activity, LinearLayout page, CompanionUi u, int tab) {
        if (tab == 1) {
            drawSyncTab(activity, page, u);
        } else if (tab == 2) {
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
            page.addView(u.controls.ghostButton("立即刷新同步状态与桥接权限", R.drawable.ic_update, () -> {
                WatchSyncFacade.refreshBridge(activity);
                activity.refreshUi();
                activity.toast("已刷新同步桥接状态");
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        // 1. 时钟与闹钟
        boolean clockReady = WatchSyncFacade.isClockReady(activity);
        boolean clockCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_CLOCK);
        String clockSummary = WatchSyncFacade.hasSamsungStockClock(activity)
                ? "检测到三星时钟，已自动回避冲突"
                : (clockReady ? "小米时钟与手表插件作用域已就绪" : "需在 LSPosed 勾选小米时钟与手表插件");
        LinearLayout clockCard = startCategoryCard(activity, page, u,
                "时钟与闹钟", clockSummary, WatchSyncFacade.CAT_CLOCK, clockCat, active && clockReady,
                WatchSyncFacade.runtimeStatus(activity, "status_clock"));
        if (clockCat) {
            boolean alarmsOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_ALARMS, false);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_ALARMS, "闹钟列表双向同步",
                    "同步小米时钟闹钟到手表，支持在手表端开关与修改", false, active && clockReady);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_RING, "闹钟响铃远程控制",
                    "手机闹钟响铃时在手表端关闭或稍后提醒（需开启闹钟同步）", false, active && clockReady && alarmsOn);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_TIMERS, "计时器响铃控制",
                    "手表端同步接收并控制小米时钟计时器提醒", false, active && clockReady);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_BEDTIME, "起床闹钟同步",
                    "将小米时钟就寝/起床闹钟同步至手表", false, active && clockReady);
            addSyncToggle(activity, clockCard, u, WatchSyncFacade.KEY_WORLD, "世界时钟同步",
                    "将小米时钟添加的世界城市列表同步到手表", false, active && clockReady);
        }

        // 2. 勿扰与模式
        boolean modesCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_MODES);
        boolean hasDndPolicy = WatchSyncFacade.hasDndPolicyAccess(activity);
        String modesStatus = WatchSyncFacade.runtimeStatus(activity, "status_modes");
        LinearLayout modesCard = startCategoryCard(activity, page, u,
                "勿扰与模式",
                hasDndPolicy
                        ? "勿扰权限已就绪，可双向同步勿扰与小米时钟就寝时间表"
                        : "手表反向控制手机勿扰需授予本应用「勿扰权限」",
                WatchSyncFacade.CAT_MODES, modesCat, active && watchReady,
                modesStatus);
        if (modesCat) {
            addSyncToggle(activity, modesCard, u, WatchSyncFacade.KEY_DND, "勿扰模式双向同步",
                    "手机与手表实时双向同步勿扰状态与定时到期", false, active && watchReady);
            addSyncToggle(activity, modesCard, u, WatchSyncFacade.KEY_SLEEP_SCHEDULE,
                    "就寝时间表同步",
                    clockReady ? "将小米时钟就寝作息时间表同步至手表" : "需在 LSPosed 勾选小米时钟作用域",
                    false,
                    active && watchReady && clockReady);
            if (!hasDndPolicy) {
                u.gap(modesCard, DesignTokens.SPACE_2);
                u.linkRow(modesCard, R.drawable.ic_sliders, "授予勿扰访问权限",
                        "打开系统勿扰权限设置并允许星表互联 Root",
                        () -> activity.openIntentSafe(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)));
            }
        }

        // 3. 日历与排班
        boolean calCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_CALENDAR);
        boolean calRead = WatchSyncFacade.pluginHasPermission(activity, Manifest.permission.READ_CALENDAR);
        boolean calWrite = WatchSyncFacade.pluginHasPermission(activity, Manifest.permission.WRITE_CALENDAR);
        boolean shiftReady = WatchSyncFacade.isPackageTrusted(activity, "com.android.calendar")
                && WatchSyncFacade.isPackageScoped("com.android.calendar");
        boolean shiftPerms = WatchSyncFacade.calendarAppHasPermissions(activity);
        LinearLayout calCard = startCategoryCard(activity, page, u,
                "日历与排班",
                calRead ? "手表插件已获得日历读取权限" : "建议在 Root 配对准备中为插件授予日历权限",
                WatchSyncFacade.CAT_CALENDAR, calCat, active && watchReady, "");
        if (calCat) {
            boolean eventsOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_EVENTS, true);
            boolean shiftsOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_SHIFTS, false);
            addSyncToggle(activity, calCard, u, WatchSyncFacade.KEY_EVENTS, "系统日历日程同步",
                    "将手机日历日程同步至手表原生三星日历", true, active && watchReady && calRead);
            addSyncToggle(activity, calCard, u, WatchSyncFacade.KEY_EVENT_WRITES, "允许手表编辑回写日程",
                    "在手表端新增/修改日程后回写到手机日历", true, active && watchReady && eventsOn && calWrite);
            addSyncToggle(activity, calCard, u, WatchSyncFacade.KEY_SHIFTS, "小米日历排班同步",
                    shiftReady ? "将小米日历倒班/排班表写入手表可见日程" : "需在 LSPosed 勾选小米日历作用域",
                    false, active && watchReady && shiftReady && shiftPerms);
            addSyncToggle(activity, calCard, u, WatchSyncFacade.KEY_SHIFT_ALERTS, "排班提醒同步",
                    "为同步的排班表附带对应提醒时间", false, active && watchReady && shiftReady && shiftsOn);
            addSyncToggle(activity, calCard, u, WatchSyncFacade.KEY_CALENDAR, "日历通知镜像增强",
                    "优化小米日历提醒在手表上的通知展现与操作", true, active && watchReady);
            if (!calRead) {
                u.gap(calCard, DesignTokens.SPACE_2);
                u.linkRow(calCard, R.drawable.ic_sliders, "打开手表插件权限设置",
                        "手动授予日历权限或到权限设置页执行 Root 一键配对",
                        () -> activity.openAppDetails(watchPlugin));
            }
        }

        // 4. 通知与小米笔记待办
        boolean notifCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_NOTIFICATIONS);
        boolean notesReady = WatchSyncFacade.isPackageTrusted(activity, "com.miui.notes")
                && WatchSyncFacade.isPackageScoped("com.miui.notes");
        boolean todoReady = WatchSyncFacade.isTodoReady(activity);
        LinearLayout notifCard = startCategoryCard(activity, page, u,
                "通知与笔记待办",
                notesReady ? (todoReady ? "小米笔记待办桥接已连接" : "小米笔记作用域已就绪") : "开启待办需在 LSPosed 勾选小米笔记",
                WatchSyncFacade.CAT_NOTIFICATIONS, notifCat, active && watchReady, "");
        if (notifCat) {
            boolean todosOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_TODOS, false);
            addSyncToggle(activity, notifCard, u, WatchSyncFacade.KEY_NOTES, "小米笔记通知镜像",
                    "在手表端清晰转发小米笔记与提醒通知", true, active && watchReady);
            addSyncToggle(activity, notifCard, u, WatchSyncFacade.KEY_TODOS, "小米笔记待办同步",
                    "将小米笔记中的待办清单同步至手表提醒应用", false, active && watchReady && notesReady);
            addSyncToggle(activity, notifCard, u, WatchSyncFacade.KEY_TODO_WRITES, "手表勾选待办回写",
                    "在手表上完成或新建待办后自动写回小米笔记", false, active && watchReady && notesReady && todosOn);
        }

        // 5. 短信通信
        boolean msgCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_MESSAGES);
        boolean xiaomiSms = WatchSyncFacade.isXiaomiDefaultSms(activity);
        boolean smsPerm = WatchSyncFacade.pluginHasSmsPermissions(activity);
        LinearLayout msgCard = startCategoryCard(activity, page, u,
                "短信通信",
                xiaomiSms && smsPerm ? "小米短信与插件短信权限已就绪"
                        : (!xiaomiSms ? "当前默认短信非小米短信，仅可用通知镜像" : "需为手表插件授予短信读写权限"),
                WatchSyncFacade.CAT_MESSAGES, msgCat, active && watchReady, "");
        if (msgCat) {
            addSyncToggle(activity, msgCard, u, WatchSyncFacade.KEY_SMS, "手表原生短信收发桥接",
                    "让手表原生三星信息直接查看历史短信、标记已读并发送回复", false, active && watchReady && xiaomiSms && smsPerm);
            addSyncToggle(activity, msgCard, u, WatchSyncFacade.KEY_MSG, "短信通知镜像增强",
                    "优化小米短信在手表端的通知转发与快捷回复", true, active && watchReady);
            if (xiaomiSms && !smsPerm) {
                u.gap(msgCard, DesignTokens.SPACE_2);
                u.linkRow(msgCard, R.drawable.ic_sliders, "打开手表插件短信权限",
                        "允许读取/发送短信，或在权限设置页开启短信后重新执行配对准备",
                        () -> activity.openAppDetails(watchPlugin));
            }
        }

        // 6. 系统应用联动（天气、录音、小米耳机 Buds）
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
                "系统应用联动",
                "天气、录音与小米耳机 Buds 控制器",
                WatchSyncFacade.CAT_SYSTEM_APPS, sysCat, active && watchReady, sysStatus);
        if (sysCat) {
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_WEATHER, "小米天气同步至手表",
                    weatherReady ? "同步实时天气、空气质量与预报到手表原生天气" : "需在 LSPosed 勾选小米天气作用域",
                    false, active && watchReady && weatherReady);
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_RECORDINGS, "手表录音同步至小米录音机",
                    recorderReady && audioPerm ? "自动导入手表录音文件到小米录音机" : "需勾选小米录音机作用域并授予插件音频权限",
                    false, active && watchReady && recorderReady && audioPerm);
            addSyncToggle(activity, sysCard, u, WatchSyncFacade.KEY_XIAOMI_BUDS, "手表端控制小米耳机 Buds",
                    budsReady ? "在手表 Buds 控制器查看小米耳机电量并切换降噪/通透" : "需在 LSPosed 勾选小米蓝牙扩展作用域",
                    false, active && watchReady && budsReady);
        }

        // 7. 手表相机控制（蓝牙 H.264 取景、拉起相机、远程快门与诊断探测）
        boolean camCat = WatchSyncFacade.isCategoryEnabled(WatchSyncFacade.CAT_CAMERA);
        boolean camSupported = WatchSyncFacade.isCameraSupported(activity);
        boolean camScoped = WatchSyncFacade.isCameraScoped();
        boolean camNearby = WatchSyncFacade.cameraHasNearbyPermission(activity);
        boolean pluginNearby = WatchSyncFacade.pluginHasNearbyPermission(activity);
        boolean previewOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_CAMERA_PREVIEW, false);
        boolean probeOn = WatchSyncFacade.isFeatureEnabled(WatchSyncFacade.KEY_CAMERA_PROBE, false);
        String camPreviewRaw = WatchSyncFacade.runtimeStatus(activity, "status_camera_preview");
        String camStatusPill = previewOn ? WatchSyncFacade.cameraPreviewStatusLabel(activity) : "";
        LinearLayout camCard = startCategoryCard(activity, page, u,
                "手表相机控制",
                !camSupported ? "仅支持小米原厂相机（com.android.camera）"
                        : (!camScoped ? "需在 LSPosed 勾选小米相机作用域"
                        : ((!camNearby || !pluginNearby) ? "蓝牙实时取景需为小米相机与手表插件授予「附近设备」权限" : "小米相机作用域与蓝牙权限已就绪")),
                WatchSyncFacade.CAT_CAMERA, camCat, active && watchReady, camStatusPill);
        if (camCat) {
            addSyncToggle(activity, camCard, u, WatchSyncFacade.KEY_CAMERA_PREVIEW, "蓝牙 H.264 实时取景推流",
                    "在手表三星相机控制器上实时预览小米相机取景画面",
                    false, active && watchReady && camSupported && camScoped && camNearby && pluginNearby);
            addSyncToggle(activity, camCard, u, WatchSyncFacade.KEY_CAMERA_OPEN, "手表远程拉起小米相机",
                    "在手表端打开相机控制器时自动唤醒手机小米相机",
                    false, active && watchReady && camSupported);
            addSyncToggle(activity, camCard, u, WatchSyncFacade.KEY_CAMERA_SHUTTER, "手表远程快门与倒计时",
                    "支持在手表端触发拍照、录像与倒计时快门",
                    false, active && watchReady && camSupported && camScoped);
            addSyncToggle(activity, camCard, u, WatchSyncFacade.KEY_CAMERA_PROBE, "相机协议诊断探测",
                    probeOn ? WatchSyncFacade.cameraProbeStatusLabel(activity) : "记录手表相机握手、通道与预览阶段便于排查",
                    false, active && watchReady);
            if ("bg_launch_denied".equals(camPreviewRaw)) {
                u.gap(camCard, DesignTokens.SPACE_2);
                camCard.addView(u.button("一键修复小米相机后台拉起权限", R.drawable.ic_shield, true, () -> {
                    WatchSyncFacade.runPairingPrepare(activity, report -> {
                        WatchSyncFacade.refreshBridge(activity);
                        activity.refreshUi();
                        activity.alert("后台拉起权限修复结果", report);
                    });
                }), CompanionUi.MATCH, CompanionUi.WRAP);
            }
            if (!camNearby) {
                u.gap(camCard, DesignTokens.SPACE_2);
                u.linkRow(camCard, R.drawable.ic_sliders, "授予小米相机「附近设备」权限",
                        "打开小米相机应用信息页并允许附近设备权限",
                        () -> activity.openAppDetails("com.android.camera"));
            }
            if (!pluginNearby) {
                u.gap(camCard, DesignTokens.SPACE_2);
                u.linkRow(camCard, R.drawable.ic_sliders, "授予手表插件「附近设备」权限",
                        "打开 Galaxy Watch 插件应用信息页并允许附近设备权限",
                        () -> activity.openAppDetails(watchPlugin));
            }
        }
        u.gap(camCard, DesignTokens.SPACE_2);
        u.rule(camCard);
        u.gap(camCard, DesignTokens.SPACE_1);
        u.linkRow(camCard, R.drawable.ic_file, "如何开启 / 恢复手表「相机控制器」",
                "首次未启用模块配对后消失？查看重置恢复步骤与权限检查",
                () -> showWatchCameraGuideSheet(activity, u, watchPlugin));
    }

    private static LinearLayout startCategoryCard(MainActivity activity, LinearLayout page, CompanionUi u,
                                                  String title, String subtitle, String categoryKey,
                                                  boolean enabled, boolean interactive, String runtimeStatus) {
        u.section(page, title);
        LinearLayout card = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(card);
        Switch master = u.controls.styledSwitch("启用" + title, enabled, (v, on) -> {
            if (!WatchSyncFacade.saveSyncSwitch(activity, categoryKey, on)) {
                activity.toast("保存失败，请确认 LSPosed API 102 模块已激活");
            } else {
                activity.toast(on ? ("已启用" + title) : ("已关闭" + title));
            }
            activity.refreshUi();
        });
        master.setEnabled(interactive || enabled);
        card.addView(master, CompanionUi.MATCH, CompanionUi.WRAP);
        card.addView(u.type(subtitle, 12, u.muted, 400));
        if (runtimeStatus != null && !runtimeStatus.isEmpty()) {
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.controls.statusPill(runtimeStatus, u.info, u.infoSoft),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }
        return card;
    }

    private static void addSyncToggle(MainActivity activity, LinearLayout card, CompanionUi u,
                                      String key, String title, String summary,
                                      boolean defaultValue, boolean interactive) {
        u.gap(card, DesignTokens.SPACE_2);
        u.rule(card);
        u.gap(card, DesignTokens.SPACE_2);
        boolean current = WatchSyncFacade.getRemoteBool(key, defaultValue);
        Switch sw = u.controls.styledSwitch(title, current, (v, on) -> {
            if (!WatchSyncFacade.saveSyncSwitch(activity, key, on)) {
                activity.toast("保存失败，请确认 LSPosed API 102 模块已激活");
            } else {
                activity.toast(on ? ("已开启「" + title + "」") : ("已关闭「" + title + "」"));
            }
            activity.refreshUi();
        });
        sw.setEnabled(interactive || current);
        card.addView(sw, CompanionUi.MATCH, CompanionUi.WRAP);
        card.addView(u.type(summary, 12, u.muted, 400));
    }

    private static void drawHealthTab(MainActivity activity, LinearLayout page, CompanionUi u) {
        drawModuleBanner(page, u);
        boolean active = WatchSyncFacade.isModuleActive();

        // 1. 小米运动健康生态（阶段 4）
        boolean miInstalled = !WatchSyncFacade.packageVersionName(activity, "com.mi.health").isEmpty();
        boolean miTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.mi.health");
        boolean miReady = WatchSyncFacade.isXiaomiHealthReady(activity);
        boolean sHealthInstalled = !WatchSyncFacade.packageVersionName(activity, Catalog.HEALTH).isEmpty();
        boolean sHealthTrusted = WatchSyncFacade.isPackageTrusted(activity, Catalog.HEALTH);
        boolean sHealthReady = WatchSyncFacade.isSamsungHealthReady(activity);
        boolean bridgeReady = active && miReady && sHealthReady;

        u.section(page, "小米运动健康融合");
        LinearLayout miCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(miCard);
        String miVersion = WatchSyncFacade.packageVersionName(activity, "com.mi.health");
        u.linkRow(miCard, R.drawable.ic_heart, "小米运动健康",
                !miInstalled ? "未安装小米运动健康"
                        : (!miTrusted ? "需安装小米官方签名版本"
                        : (!miReady ? "需在 LSPosed 勾选小米运动健康作用域" : "版本 " + miVersion + " · 作用域已就绪")),
                () -> launchPackage(activity, "com.mi.health"));
        u.gap(miCard, DesignTokens.SPACE_2);
        miCard.addView(u.controls.statusPill(WatchSyncFacade.watchConnectionLabel(activity), u.info, u.infoSoft),
                CompanionUi.WRAP, CompanionUi.WRAP);

        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_HEALTH_INDICATOR, "顶部手表连接状态徽章",
                "在小米运动健康主页显示 Galaxy Watch 实时连接状态", false, active && miReady);
        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_DEVICE_CENTER, "融合设备中心与查找手表响铃",
                "在小米融合设备中心展示手表电量，并支持跨应用查找手表响铃", false, active && miReady);

        String healthBridgeSummary = !miReady ? "需先就绪小米运动健康作用域"
                : (!sHealthReady ? "需先就绪三星健康作用域" : "将三星健康近 7 天手表记录写入小米运动健康");
        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_XIAOMI_HEALTH_DATA, "手表 → 小米运动健康 7 天数据同步",
                healthBridgeSummary, false, bridgeReady);

        if (bridgeReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_XIAOMI_HEALTH_DATA, false)) {
            int mask = WatchSyncFacade.healthMetricMask(activity);
            addMetricToggle(activity, miCard, u, "步数记录", WatchSyncFacade.METRIC_STEPS, mask);
            addMetricToggle(activity, miCard, u, "心率记录", WatchSyncFacade.METRIC_HEART_RATE, mask);
            addMetricToggle(activity, miCard, u, "睡眠分期", WatchSyncFacade.METRIC_SLEEP, mask);
            addMetricToggle(activity, miCard, u, "血氧饱和度", WatchSyncFacade.METRIC_OXYGEN, mask);
            addMetricToggle(activity, miCard, u, "活动卡路里", WatchSyncFacade.METRIC_CALORIES, mask);
            addMetricToggle(activity, miCard, u, "运动锻炼记录", WatchSyncFacade.METRIC_EXERCISE, mask);
            u.gap(miCard, DesignTokens.SPACE_2);
            miCard.addView(u.controls.statusPill(WatchSyncFacade.healthSyncStatusLabel(activity), u.good, u.goodSoft),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }

        String scaleSummary = !miReady ? "需先就绪小米运动健康作用域"
                : (!sHealthReady ? "需先就绪三星健康作用域" : "将小米体脂秤称重记录自动导入三星健康");
        addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_SCALE_EXPORT, "小米体脂秤 → 三星健康导出",
                scaleSummary, false, bridgeReady);
        if (bridgeReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_SCALE_EXPORT, false)) {
            addSyncToggle(activity, miCard, u, WatchSyncFacade.KEY_SCALE_COMPOSITION, "附带导出体脂成分数据",
                    "同步体脂率、肌肉量、水分与基础代谢等体成分指标", true, true);
            u.gap(miCard, DesignTokens.SPACE_2);
            miCard.addView(u.controls.statusPill(WatchSyncFacade.scaleExportStatusLabel(activity), u.info, u.infoSoft),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }

        // 2. 三星健康深度增强与 SHM（阶段 5）
        u.section(page, "三星健康深度增强与 SHM");
        LinearLayout shCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(shCard);
        String shVer = WatchSyncFacade.packageVersionName(activity, Catalog.HEALTH);
        u.linkRow(shCard, R.drawable.ic_heart, "三星健康",
                !sHealthInstalled ? "未安装三星健康（可在应用更新页下载）"
                        : (!sHealthTrusted ? "需安装三星官方签名版本"
                        : (!sHealthReady ? "需在 LSPosed 勾选三星健康作用域" : "版本 " + shVer + " · 作用域已就绪")),
                () -> launchPackage(activity, Catalog.HEALTH));

        boolean shmInstalled = !WatchSyncFacade.packageVersionName(activity, "com.samsung.android.shealthmonitor").isEmpty();
        boolean shmTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.samsung.android.shealthmonitor");
        boolean shmReady = WatchSyncFacade.isShmReady(activity);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHM, "Samsung Health Monitor 兼容",
                !shmInstalled ? "未安装三星健康监测器（SHM）"
                        : (!shmTrusted ? "仅支持官方原版签名 SHM，请勿使用重签魔改版"
                        : (!shmReady ? "需在 LSPosed 勾选 SHM 作用域" : "解除非三星手机限制，启用原版 SHM 血压与心电图")),
                false, active && shmReady);

        String shUnavailable = !sHealthInstalled ? "未安装三星健康"
                : (!sHealthTrusted ? "需安装官方签名三星健康" : "需在 LSPosed 勾选三星健康作用域");
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_DEV_MODE, "三星健康开发者模式",
                sHealthReady ? "开启三星健康内置开发者选项与调试开关" : shUnavailable,
                false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_REGION, "国家/地区伪装（12 区切换）",
                sHealthReady ? "解锁跨区健康特性与国际/国行功能开关，保留国内特性" : shUnavailable,
                false, active && sHealthReady);

        boolean regionOn = sHealthReady && WatchSyncFacade.getRemoteBool(WatchSyncFacade.KEY_SHEALTH_REGION, false);
        if (regionOn) {
            u.gap(shCard, DesignTokens.SPACE_2);
            u.linkRow(shCard, R.drawable.ic_sliders, "目标国家/地区",
                    "当前伪装地区：" + WatchSyncFacade.selectedSHealthCountryLabel(activity),
                    () -> showRegionPickerSheet(activity, u));
        }

        boolean chinaMapBundle = WatchSyncFacade.isChinaMapBundleSupported(activity);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_CHINA_MAP, "强制锁定中国高德地图",
                !sHealthReady ? shUnavailable
                        : (!chinaMapBundle ? "当前三星健康安装包不含高德地图组件" : "跨区伪装后依然使用高德地图绘制运动轨迹"),
                false, active && sHealthReady && chinaMapBundle);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_BRIDGE, "SH Bridge 第三方数据桥接",
                sHealthReady ? "放宽三星健康 SDK 签名校验，支持第三方健康桥接工具读写" : shUnavailable,
                false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_WATCH_TRACKERS, "解锁隐藏手表追踪项",
                sHealthReady ? "解锁抗氧化指数、血管负荷、AGEs 等高阶手表健康追踪卡片" : shUnavailable,
                false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_QUARTERLY_RECAP, "解锁季度健康回顾",
                sHealthReady ? "强制展示三星健康季度趋势分析与回顾报告" : shUnavailable,
                false, active && sHealthReady);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_SHEALTH_PHONE_UNLOCKS, "手机端高阶功能解锁（AI 餐食 / OCR / PHR）",
                sHealthReady ? "解锁 AI 拍照识餐估算热量、药品 OCR 扫描与健康档案功能" : shUnavailable,
                false, active && sHealthReady);

        boolean hsTrusted = WatchSyncFacade.isPackageTrusted(activity, "com.samsung.android.swsportplugin");
        boolean hsReady = WatchSyncFacade.isHealthServiceReady(activity);
        addSyncToggle(activity, shCard, u, WatchSyncFacade.KEY_HEALTH_SERVICE_COMPAT, "三星健康服务兼容补丁",
                !hsTrusted ? "未安装官方版三星健康服务（可选安装）"
                        : (!hsReady ? "需在 LSPosed 勾选三星健康服务作用域" : "绕过非三星设备校验以稳定同步手表运动健康服务"),
                false, active && hsReady);

        if (sHealthInstalled) {
            u.gap(shCard, DesignTokens.SPACE_3);
            shCard.addView(u.button("重启三星健康立即生效", R.drawable.ic_update, true, () -> {
                activity.toast("正在通过 Root 重启三星健康…");
                WatchSyncFacade.restartSamsungHealth(activity, ok -> {
                    if (ok) {
                        activity.toast("已重启三星健康");
                    } else {
                        activity.toast("Root 强停失败，请手动强行停止三星健康");
                        activity.openAppDetails(Catalog.HEALTH);
                    }
                });
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        // 3. 手机安全与延长解锁（阶段 4）
        u.section(page, "手机安全与延长解锁");
        LinearLayout secCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(secCard);
        boolean canExtend = WatchSyncFacade.canOpenExtendUnlock(activity);
        boolean hasGmsEntry = WatchSyncFacade.hasExtendUnlockGoogleEntry(activity);
        boolean sysUiScoped = WatchSyncFacade.isExtendUnlockSystemUiScoped();
        boolean lockSet = WatchSyncFacade.isScreenLockSet(activity);
        String extendSummary = canExtend && !lockSet
                ? "需先设置手机锁屏密码后才能配置蓝牙手表信任解锁"
                : (!hasGmsEntry ? "当前设备未检测到 Google Play 服务 Extend Unlock 入口"
                : (!sysUiScoped ? "点击可通过 Root 唤起；需勾选 LSPosed「系统界面」并重启以维持锁屏解锁状态"
                : "将 Galaxy Watch 添加为可信设备，靠近手机时保持解锁"));
        u.linkRow(secCard, R.drawable.ic_shield, "打开 Extend Unlock（可信设备解锁）",
                extendSummary, () -> {
                    if (canExtend && !lockSet) {
                        if (!WatchSyncFacade.openScreenLockSettings(activity)) {
                            activity.alert("请先设置锁屏密码", "打开系统安全设置配置锁屏密码后，再启用 Extend Unlock。");
                        }
                        return;
                    }
                    WatchSyncFacade.openExtendUnlockAsync(activity, ok -> {
                        if (!ok) {
                            activity.alert("无法打开 Extend Unlock",
                                    hasGmsEntry
                                            ? "请确认已授予 Root 权限，或在 LSPosed 勾选「系统界面（com.android.systemui）」并重启系统界面后再试。"
                                            : "未检测到可用的 Google Play Services Extend Unlock 入口。");
                        }
                    });
                });
    }

    private static void addMetricToggle(MainActivity activity, LinearLayout card, CompanionUi u,
                                        String title, int metricBit, int currentMask) {
        u.gap(card, DesignTokens.SPACE_1);
        boolean checked = (currentMask & metricBit) != 0;
        Switch sw = u.controls.styledSwitch("  · " + title, checked, (v, on) -> {
            if (!WatchSyncFacade.toggleHealthMetric(activity, metricBit, on)) {
                activity.toast("保存指标配置失败");
            }
            activity.refreshUi();
        });
        card.addView(sw, CompanionUi.MATCH, CompanionUi.WRAP);
    }

    private static void showRegionPickerSheet(MainActivity activity, CompanionUi u) {
        UiOverlays.BottomSheet sheet = u.sheet("选择三星健康伪装地区");
        List<String> codes = WatchSyncFacade.shealthCountryCodes();
        List<String> labels = WatchSyncFacade.shealthCountryLabels(activity);
        String current = WatchSyncFacade.selectedSHealthCountryCode();
        for (int i = 0; i < codes.size(); i++) {
            final String code = codes.get(i);
            final String label = labels.get(i);
            boolean selected = code.equals(current);
            u.linkRow(sheet.body, selected ? R.drawable.ic_shield : R.drawable.ic_sliders,
                    label, selected ? "当前已选" : "点击切换", () -> {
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
            activity.toast("未安装对应应用，可在应用更新页获取");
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
        pairingCard.addView(u.type("一键配置蓝牙/位置/通知权限、电池白名单、HyperOS 无限制、自启动与内存锁定，并在开机后自动恢复。", 13, u.muted, 400));
        if (!managed.isEmpty()) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            pairingCard.addView(u.controls.statusPill(
                    "已纳管 " + managed.size() + " 个配套组件", u.good, u.goodSoft),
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
        if (!lastSummary.isEmpty()) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            pairingCard.addView(u.controls.ghostButton("查看上次配对报告", R.drawable.ic_file,
                    () -> activity.alert("上次 Root 配对报告", lastSummary)), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        u.gap(pairingCard, DesignTokens.SPACE_3);
        u.rule(pairingCard);
        u.gap(pairingCard, DesignTokens.SPACE_2);
        Switch bootSwitch = u.controls.styledSwitch("开机自动重新应用保活与通知重绑",
                WatchSyncFacade.isReapplyAtBoot(),
                (v, on) -> {
                    WatchSyncFacade.setReapplyAtBoot(activity, on);
                    activity.refreshUi();
                });
        pairingCard.addView(bootSwitch, CompanionUi.MATCH, CompanionUi.WRAP);

        boolean moduleActive = WatchSyncFacade.isModuleActive();
        u.gap(pairingCard, DesignTokens.SPACE_2);
        u.rule(pairingCard);
        u.gap(pairingCard, DesignTokens.SPACE_2);
        Switch regionSwitch = u.controls.styledSwitch(u.tr("手表地区配对修复"),
                WatchSyncFacade.isWearableSimPatchEnabled(),
                (v, on) -> {
                    if (!WatchSyncFacade.setWearableSimPatchEnabled(on)) {
                        activity.toast("请先在 LSPosed（API 102）中启用星表互联 Root 模块");
                        activity.refreshUi();
                        return;
                    }
                    activity.toast(on ? "已开启地区配对修复（重开三星智能穿戴生效）" : "已关闭地区配对修复");
                });
        regionSwitch.setEnabled(moduleActive);
        pairingCard.addView(regionSwitch, CompanionUi.MATCH, CompanionUi.WRAP);
        pairingCard.addView(u.type("绕过国行 SIM 卡与国际区三星账号在拉取表款插件时的 2005/2006 地区冲突报错。", 12, u.muted, 400));

        if (KeepAliveEngine.isXiaomiOrHyperOs(activity)) {
            u.gap(pairingCard, DesignTokens.SPACE_2);
            u.rule(pairingCard);
            u.gap(pairingCard, DesignTokens.SPACE_2);
            boolean pkSupported = WatchSyncFacade.isPowerKeeperHookSupported(activity);
            Switch pkSwitch = u.controls.styledSwitch("PowerKeeper 原生无限制 Hook",
                    WatchSyncFacade.isNativePowerKeeperEnabled(),
                    (v, on) -> {
                        if (!WatchSyncFacade.setNativePowerKeeperEnabled(on)) {
                            activity.toast("请先在 LSPosed（API 102）中启用星表互联 Root 模块");
                            activity.refreshUi();
                            return;
                        }
                        activity.toast(on ? "已开启 PowerKeeper 原生无限制策略" : "已关闭 PowerKeeper Hook");
                    });
            pkSwitch.setEnabled(moduleActive && pkSupported);
            pairingCard.addView(pkSwitch, CompanionUi.MATCH, CompanionUi.WRAP);
            pairingCard.addView(u.type(
                    pkSupported
                            ? "在电量与性能模块内为已纳管组件扩展默认无限制策略，防止系统升级或重启回弹。"
                            : "当前电量与性能版本与 Hook 签名/版本号不匹配，可改用下方 HyperOS Root 直接写入。",
                    12, u.muted, 400));
        }

        u.gap(pairingCard, DesignTokens.SPACE_3);
        u.rule(pairingCard);
        u.gap(pairingCard, DesignTokens.SPACE_1);
        int logCount = WatchSyncFacade.diagnosticEntryCount();
        u.linkRow(pairingCard, R.drawable.ic_file, u.tr("诊断日志"),
                logCount > 0 ? "已记录 " + logCount + " 条跨进程诊断事件" : "暂无诊断记录",
                () -> showDiagnosticSheet(activity, u));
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
        col.addView(u.type(active ? "已激活 · API " + api : "未激活或未连接", 18, u.ink, 700));
        u.gap(box, DesignTokens.SPACE_2);
        box.addView(u.type(
                active
                        ? "已连接 LSPosed 服务，当前作用域覆盖 " + scopeCount + " 个目标应用。"
                        : "请在 LSPosed（需 API 102+）中启用「星表互联 Root」并保持默认推荐作用域后重启目标应用。",
                13, u.muted, 400));
    }

    private static void showDiagnosticSheet(MainActivity activity, CompanionUi u) {
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("诊断日志"));
        String text = WatchSyncFacade.exportDiagnosticLog();
        LinearLayout box = u.controls.card(u.subtle, u.border, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
        sheet.body.addView(box, CompanionUi.MATCH, CompanionUi.WRAP);
        box.addView(u.mono(text, 11, u.ink));
        u.gap(sheet.body, DesignTokens.SPACE_3);
        sheet.body.addView(u.button("复制诊断日志", R.drawable.ic_file, true, () -> {
            ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("WatchCompanion Diagnostics", text));
                activity.toast("已复制诊断日志到剪贴板");
            }
        }), CompanionUi.MATCH, CompanionUi.WRAP);
        u.gap(sheet.body, DesignTokens.SPACE_2);
        sheet.body.addView(u.controls.ghostButton("清空日志", R.drawable.ic_close, () -> {
            WatchSyncFacade.clearDiagnosticLog();
            sheet.dialog.dismiss();
            activity.refreshUi();
            activity.toast("已清空诊断日志");
        }), CompanionUi.MATCH, CompanionUi.WRAP);
        activity.showSheet(sheet, () -> showDiagnosticSheet(activity, u));
    }

    private static void showWatchCameraGuideSheet(MainActivity activity, CompanionUi u, String watchPlugin) {
        UiOverlays.BottomSheet sheet = u.sheet("如何开启手表「相机控制器」");

        LinearLayout noticeCard = u.controls.card(u.warningSoft, u.border, DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        sheet.body.addView(noticeCard, CompanionUi.MATCH, CompanionUi.WRAP);
        noticeCard.addView(u.type("需重置手表后重新配对才能恢复", 15, u.warning, 650));
        u.gap(noticeCard, DesignTokens.SPACE_1);
        noticeCard.addView(u.type(
                "若手表在未启用「星表互联 Root」时完成了首次配对，手表插件会向手表发送禁用指令，将平台签名的「相机控制器」整个系统应用永久停用。"
                        + "普通 ADB 命令无法重新启用它，必须重置手表并在本模块已启用状态下重新配对才能恢复。",
                13, u.ink, 400));

        u.section(sheet.body, "重置并开启步骤");
        LinearLayout stepsCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        sheet.body.addView(stepsCard, CompanionUi.MATCH, CompanionUi.WRAP);
        addGuideStep(stepsCard, u,
                "1. 重置前确认模块已启用并按需备份",
                "确认 LSPosed 已启用「星表互联 Root」并勾选 Galaxy Watch 插件与小米相机作用域，在「系统联动 → 手表相机控制」打开总开关，并在 Galaxy Wearable 中按需备份手表数据。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        addGuideStep(stepsCard, u,
                "2. 重置手表并使用当前手机重新配对",
                "在手表进入「设置 → 常规 → 重置」（或在 Galaxy Wearable 的手表设置中重置），完成后重新与当前手机配对。配对期间本模块会自动拦截禁用指令并下发支持信息，配对后手表应用列表即会保留「相机控制器」（同时也会直接保留「三星信息」）。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        addGuideStep(stepsCard, u,
                "3. 开启蓝牙预览并开始使用",
                "配对完成后在「系统联动 → 手表相机控制」开启「蓝牙 H.264 实时取景推流」，解锁手机并将小米相机保持在前台拍照模式，即可在手表上打开「相机控制器」使用。");
        u.gap(stepsCard, DesignTokens.SPACE_3);
        u.rule(stepsCard);
        u.gap(stepsCard, DesignTokens.SPACE_1);
        u.linkRow(stepsCard, R.drawable.ic_watch, "打开 Galaxy Wearable",
                "前往备份手表数据、重置或重新配对",
                () -> launchPackage(activity, Catalog.WEAR));

        u.section(sheet.body, "检查附近设备权限");
        LinearLayout permCard = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_2);
        sheet.body.addView(permCard, CompanionUi.MATCH, CompanionUi.WRAP);
        u.linkRow(permCard, R.drawable.ic_sliders, "小米相机权限",
                "打开小米相机应用信息，确认已允许「附近的设备」权限。",
                () -> activity.openAppDetails("com.android.camera"));
        u.insetRule(permCard, DesignTokens.SPACE_1);
        String pluginPkg = resolveInstalledPackage(activity, watchPlugin, Catalog.WEAR);
        u.linkRow(permCard, R.drawable.ic_plugin, "Galaxy Watch 插件权限",
                "打开 Galaxy Watch 插件应用信息，确认已允许「附近的设备」权限。",
                () -> activity.openAppDetails(pluginPkg));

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
