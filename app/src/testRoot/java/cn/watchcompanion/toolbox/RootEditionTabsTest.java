package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import io.github.watchsync.WatchSyncFacade;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox",
        shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class RootEditionTabsTest {

    @Implements(value = WatchSyncFacade.class, isInAndroidSdk = false)
    public static class CameraTrust {
        @Implementation protected static boolean isCategoryEnabled(String key) {
            return WatchSyncFacade.CAT_SYSTEM_APPS.equals(key);
        }
        @Implementation protected static boolean isFeatureEnabled(String key, boolean fallback) {
            return WatchSyncFacade.KEY_CAMERA_CONTROL.equals(key) || fallback;
        }
        @Implementation protected static boolean getRemoteBool(String key, boolean fallback) {
            return WatchSyncFacade.KEY_CAMERA_CONTROL.equals(key) || fallback;
        }
        @Implementation protected static boolean isTrustedCamera(PackageInfo info) {
            return "com.android.camera".equals(info.packageName);
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp", instrumentedPackages = {"cn.watchcompanion.toolbox", "io.github.watchsync"},
            shadows = CameraTrust.class)
    public void cameraRepairRequiresConfirmationAndRefreshesAfterManualGrant() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        PackageManager manager = activity.getPackageManager();
        PackageInfo camera = new PackageInfo();
        camera.packageName = "com.android.camera";
        camera.applicationInfo = new ApplicationInfo();
        camera.applicationInfo.packageName = camera.packageName;
        camera.applicationInfo.uid = android.os.Process.myUid() + 1;
        camera.applicationInfo.enabled = true;
        camera.requestedPermissions = new String[]{PermissionRules.SCAN};
        camera.requestedPermissionsFlags = new int[]{0};
        shadowOf(manager).installPackage(camera);
        assertEquals(CameraBluetoothAccess.UNDECLARED, CameraBluetoothAccess.inspect(activity.apps()));
        camera.requestedPermissions = new String[]{PermissionRules.CONNECT};
        shadowOf(manager).installPackage(camera);
        activity.switchToTab(2);
        shadowOf(Looper.getMainLooper()).idle();
        View decor = activity.getWindow().getDecorView();
        String repair = "一键修复小米相机蓝牙权限";
        assertTrue(collectText(decor).contains("小米相机未获蓝牙连接权限"));
        findClickableContainingText(decor, repair).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        var confirm = ShadowDialog.getLatestDialog();
        View prompt = confirm.getWindow().getDecorView();
        assertTrue(collectText(prompt).contains("不会授予扫描、广播权限"));
        findClickableContainingText(prompt, "取消").performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(confirm.isShowing());
        assertEquals(CameraBluetoothAccess.MISSING, CameraBluetoothAccess.inspect(activity.apps()));
        findClickableContainingText(decor, "如何开启 / 恢复手表「相机控制器」").performClick();
        shadowOf(Looper.getMainLooper()).idle();
        var guide = ShadowDialog.getLatestDialog();
        String guideTexts = collectText(guide.getWindow().getDecorView());
        assertTrue(guideTexts.contains(repair));
        assertTrue(guideTexts.contains("需重置手表后重新配对才能恢复"));
        assertTrue(guideTexts.contains("1. 重置前确认模块已启用并按需备份"));
        assertTrue(guideTexts.contains("系统联动 → 系统应用联动"));
        assertTrue(guideTexts.contains("2. 重置手表并使用当前手机重新配对"));
        assertTrue(guideTexts.contains("3. 在手表上取景和拍照"));
        assertTrue(guideTexts.contains("打开 Galaxy Wearable"));
        assertTrue(guideTexts.contains("小米相机权限"));
        assertTrue(guideTexts.contains("Galaxy Watch 插件权限"));
        guide.dismiss();
        controller.pause();
        camera.requestedPermissionsFlags[0] = PackageInfo.REQUESTED_PERMISSION_GRANTED;
        shadowOf(manager).installPackage(camera);
        controller.resume();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(CameraBluetoothAccess.inspect(activity.apps()).canPreview());
        assertFalse(collectText(decor).contains(repair));
        controller.pause().stop().destroy();
    }

    @Test
    public void healthTabShowsOnlyFreshWatchReportsAndUpdatesInPlace() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        var state = activity.getSharedPreferences("bridge_state", 0);
        state.edit().putString("status_connection", "connected").remove("status_time_connection").commit();
        activity.switchToTab(3);
        shadowOf(Looper.getMainLooper()).idle();
        View decor = activity.getWindow().getDecorView();
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        state.edit().putLong("status_time_connection", System.currentTimeMillis() - 99000).commit();
        assertTrue(collectText(decor).contains("手表已通过 Galaxy Wearable 连接"));
        android.provider.Settings.Global.putString(activity.getContentResolver(),
                android.provider.Settings.Global.DEVICE_NAME, "我的手机");
        state.edit().putString("watch_connection_name", "跑步表").commit();
        assertTrue(collectText(decor).contains("跑步表已通过 Galaxy Wearable 连接到我的手机"));
        state.edit().putString("watch_connection_name", "通勤表").commit();
        assertTrue(collectText(decor).contains("通勤表已通过 Galaxy Wearable 连接到我的手机"));
        assertFalse(collectText(decor).contains("跑步表"));
        shadowOf(Looper.getMainLooper()).idleFor(2, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        state.edit().putString("status_connection", "disconnected").putLong("status_time_connection", System.currentTimeMillis()).commit();
        assertTrue(collectText(decor).contains("Galaxy Wearable 当前未连接手表"));
        assertFalse(collectText(decor).contains("通勤表"));
        assertEquals("手表", WatchSyncFacade.watchName(activity));
        state.edit().putLong("status_time_connection", System.currentTimeMillis() + 10000).commit();
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        controller.pause().stop().destroy();
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void allFourRootTabsRenderCompleteSections() throws Exception {
        assertTrue(EditionCapabilities.isRootEdition());
        assertEquals(4, EditionCapabilities.tabCount());

        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();

        View decor = activity.getWindow().getDecorView();
        ViewGroup dock = (ViewGroup) findClickableContainingText(decor, "系统联动").getParent();
        assertEquals(4, dock.getChildCount());
        assertEquals("应用安装", dock.getChildAt(0).getContentDescription());
        assertEquals("权限设置", dock.getChildAt(1).getContentDescription());
        assertEquals("系统联动", dock.getChildAt(2).getContentDescription());
        assertEquals("健康生态", dock.getChildAt(3).getContentDescription());
        assertTrue(dock.getChildAt(0).isSelected());
        dock.getChildAt(2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        String syncTexts = collectText(activity.getWindow().getDecorView());
        UiQualityAuditTest.auditTab(activity, 390, 844, "系统应用联动", "sync-light.png");
        assertTrue("Sync tab should show LSPosed banner", syncTexts.contains("LSPosed 模块状态"));
        assertTrue("Sync tab should show Clock category", syncTexts.contains("时钟与闹钟"));
        assertTrue("Sync tab should show Modes category", syncTexts.contains("勿扰与模式"));
        assertFalse("Sync tab should not reference HyperModes", syncTexts.contains("HyperModes"));
        assertFalse("Sync tab should not reference SroutineSpoofer", syncTexts.contains("SroutineSpoofer"));
        assertTrue("Sync tab should show Calendar category", syncTexts.contains("日历与排班"));
        assertTrue("Sync tab should show Notes/Todo category", syncTexts.contains("通知与笔记待办"));
        assertTrue("Sync tab should show Messages category", syncTexts.contains("短信通信"));
        assertTrue("Sync tab should show System Apps category", syncTexts.contains("系统应用联动"));
        assertFalse(syncTexts.contains("手表相机控制"));
        assertFalse(syncTexts.contains("一键修复小米相机蓝牙权限"));
        assertFalse(syncTexts.contains("如何开启 / 恢复手表「相机控制器」"));

        dock.getChildAt(3).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        String healthTexts = collectText(activity.getWindow().getDecorView());
        UiQualityAuditTest.auditTab(activity, 390, 844, "三星健康服务兼容补丁", "health-light.png");
        assertTrue("Health tab should show Xiaomi Health fusion", healthTexts.contains("小米运动健康融合"));
        assertTrue("Health tab should show Samsung Health tweaks", healthTexts.contains("三星健康深度增强与 SHM"));
        assertTrue("Health tab should show SHM compat", healthTexts.contains("Samsung Health Monitor 兼容"));
        assertTrue(healthTexts.contains("请在「应用安装」下载官方版三星健康"));
        assertTrue(healthTexts.contains("仅用星表互联同步可关闭"));
        assertTrue(healthTexts.contains("AI 识餐不可用或三星账号未识别"));
        assertTrue(healthTexts.contains("请在「应用安装」下载官方版健康服务"));

        for (String text : List.of(syncTexts, healthTexts)) {
            assertFalse(text.contains("延长解锁"));
            assertFalse(text.contains("Extend Unlock"));
            assertFalse(text.contains("手表状态诊断"));
        }

        dock.getChildAt(1).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        String accessTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Access tab should show Root pairing setup", accessTexts.contains("Root 一键配对准备"));
        assertTrue("Access tab should show Diagnostic Log", accessTexts.contains("诊断日志"));
        assertTrue("Access tab should show in-app notification listener section", accessTexts.contains("系统通知使用权"));
        assertTrue("Access tab should keep manual fallback link", accessTexts.contains("打开系统通知使用权页面"));

        controller.pause().stop().destroy();
    }

    @Implements(value = WatchSyncFacade.class, isInAndroidSdk = false)
    public static class SyncOptions {
        @Implementation protected static boolean isModuleActive() { return true; }
        @Implementation protected static boolean isCategoryEnabled(String key) {
            return true;
        }
        @Implementation protected static boolean isClockReady(Context context) { return true; }
        @Implementation protected static boolean isFeatureEnabled(String key, boolean fallback) {
            return WatchSyncFacade.KEY_WORLD.equals(key) || fallback;
        }
        @Implementation protected static boolean isXiaomiHealthReady(Context context) { return true; }
        @Implementation protected static boolean isSamsungHealthReady(Context context) { return true; }
        @Implementation protected static boolean isHealthServiceReady(Context context) { return true; }
        @Implementation protected static boolean getRemoteBool(String key, boolean fallback) {
            return WatchSyncFacade.KEY_SCALE_EXPORT.equals(key) || fallback;
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xxhdpi",
            instrumentedPackages = {"cn.watchcompanion.toolbox", "io.github.watchsync"}, shadows = SyncOptions.class)
    public void mergedSwitchesAndExperimentalClockAppearOnTheirRespectiveTabs() throws Exception {
        RuntimeEnvironment.setFontScale(1.3f);
        var saved = new android.os.Bundle();
        saved.putInt("activeTab", 1); // System sync in the previous Root tab order.
        var controller = Robolectric.buildActivity(MainActivity.class).setup(saved);
        try {
            MainActivity activity = controller.get();
            View decor = activity.getWindow().getDecorView();
            String sync = collectText(decor);
            UiQualityAuditTest.auditTab(activity, 320, 568, "世界时钟同步功能（实验性）", "sync-compact.png");
            assertTrue(sync.contains("闹钟同步与控制"));
            assertFalse(sync.contains("闹钟响铃远程控制"));
            assertFalse(sync.contains("起床闹钟同步"));
            assertTrue(sync.contains("计时器响铃控制"));
            assertTrue(sync.contains("就寝时间表同步"));
            assertTrue(sync.contains("单向同步到手表"));
            assertTrue(sync.contains("世界时钟同步功能（实验性）"));
            assertFalse(sync.contains("核对城市与手表添加方法"));
            assertTrue(sync.contains("打开手表插件权限设置"));
            assertTrue(sync.contains("同步待办需在 LSPosed 勾选小米笔记"));
            assertTrue(sync.contains("收发短信需将小米短信设为默认应用"));
            assertTrue(sync.indexOf("手表相机控制") > sync.indexOf("手表端控制小米耳机 Buds"));
            assertTrue(sync.contains("空气质量和预报\n请在 LSPosed 勾选小米天气"));
            assertTrue(sync.contains("实时取景、拍照或使用倒计时"));
            for (String removed : List.of("系统日历日程同步", "允许手表编辑回写日程", "小米日历排班同步",
                    "排班提醒同步", "日历通知镜像增强", "小米笔记通知镜像", "小米笔记待办同步", "手表勾选待办回写",
                    "手表原生短信收发桥接", "短信通知镜像增强", "蓝牙实时取景预览", "手表远程拉起小米相机",
                    "手表远程快门与倒计时", "相机协议诊断探测")) {
                assertFalse(removed, sync.contains(removed));
            }
            activity.switchToTab(3);
            String health = collectText(decor);
            UiQualityAuditTest.auditTab(activity, 320, 568, "三星健康服务兼容补丁", "health-compact.png");
            assertTrue(health.contains("小米体重秤 / 体脂秤 → 三星健康"));
            assertFalse(health.contains("S200"));
            assertTrue(health.contains("体脂率、脂肪量和骨骼肌量"));
            assertFalse(health.contains("附带导出体脂成分数据"));
            assertTrue(health.contains("放宽第三方应用读写三星健康数据的限制"));
            assertTrue(health.contains("AI 识餐不可用或三星账号未识别"));
            assertFalse(health.contains("下载官方版健康服务"));
            var current = new android.os.Bundle();
            controller.saveInstanceState(current);
            assertEquals("health", current.getString("activeTabKey"));
        } finally {
            controller.pause().stop().destroy();
            RuntimeEnvironment.setFontScale(1.0f);
        }
    }

    @Test
    public void diagnosticSheetLaunchesTextPickerAndSurvivesCancellation() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        activity.switchToTab(EditionCapabilities.accessTabIndex());
        shadowOf(Looper.getMainLooper()).idle();
        findClickableContainingText(activity.getWindow().getDecorView(), "诊断日志").performClick();
        shadowOf(Looper.getMainLooper()).idle();
        var sheet = ShadowDialog.getLatestDialog();
        View content = sheet.getWindow().getDecorView();
        assertTrue(collectText(content).contains("复制诊断日志"));
        findClickableContainingText(content, "导出日志").performClick();
        var request = shadowOf(activity).getNextStartedActivityForResult();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.getAction());
        assertEquals("text/plain", request.intent.getType());
        assertTrue(request.intent.getStringExtra(Intent.EXTRA_TITLE).endsWith(".txt"));
        assertEquals(DiagnosticReport.CREATE_DOCUMENT, request.requestCode);
        activity.onActivityResult(request.requestCode, MainActivity.RESULT_CANCELED, null);
        assertTrue(sheet.isShowing());
        sheet.dismiss();
        controller.pause().stop().destroy();
    }

    @Test
    public void rootNotificationListenerBuildsAllowAndDisallowCommands() throws Exception {
        ComponentName listener = new ComponentName(Catalog.WEAR, "com.samsung.android.app.watchmanager.NotificationService");
        assertEquals(
                "cmd notification allow_listener " + listener.flattenToString() + " 0",
                HyperOsRootKeepAlive.buildNotificationListenerCommand(listener, 0, true)
        );
        assertEquals(
                "cmd notification disallow_listener " + listener.flattenToString() + " 10",
                HyperOsRootKeepAlive.buildNotificationListenerCommand(listener, 10, false)
        );
        List<String> executed = new ArrayList<>();
        String ok = HyperOsRootKeepAlive.setNotificationListener(command -> {
            executed.add(command);
            return new KeepAliveEngine.CommandResult(0, "");
        }, 0, listener, true);
        assertEquals("", ok);
        assertEquals(1, executed.size());
        assertTrue(executed.get(0).startsWith("cmd notification allow_listener "));

        assertThrows(IllegalArgumentException.class, () ->
                HyperOsRootKeepAlive.buildNotificationListenerCommand(
                        new ComponentName(Catalog.WEAR, "bad;rm -rf /"), 0, true));
    }

    private static String collectText(View root) {
        List<String> out = new ArrayList<>();
        walk(root, out);
        return String.join("\n", out);
    }

    private static void walk(View view, List<String> out) {
        if (view instanceof TextView tv && tv.getText() != null) {
            out.add(tv.getText().toString());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                walk(group.getChildAt(i), out);
            }
        }
    }

    private static View findClickableContainingText(View root, String target) {
        if (root instanceof TextView tv && tv.getText() != null
                && tv.getText().toString().contains(target)) {
            View current = root;
            while (current != null) {
                if (current.isClickable()) return current;
                current = current.getParent() instanceof View parent ? parent : null;
            }
        }
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findClickableContainingText(group.getChildAt(i), target);
                if (found != null) return found;
            }
        }
        return null;
    }
}
