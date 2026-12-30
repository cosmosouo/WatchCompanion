package cn.watchcompanion.toolbox;

import android.content.ComponentName;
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
        activity.switchToTab(1);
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
        assertTrue(collectText(guide.getWindow().getDecorView()).contains(repair));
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
        activity.switchToTab(2);
        shadowOf(Looper.getMainLooper()).idle();
        View decor = activity.getWindow().getDecorView();
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        state.edit().putLong("status_time_connection", System.currentTimeMillis() - 99000).commit();
        assertTrue(collectText(decor).contains("手表已通过 Galaxy Wearable 连接"));
        shadowOf(Looper.getMainLooper()).idleFor(2, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        state.edit().putString("status_connection", "disconnected").putLong("status_time_connection", System.currentTimeMillis()).commit();
        assertTrue(collectText(decor).contains("Galaxy Wearable 当前未连接手表"));
        state.edit().putLong("status_time_connection", System.currentTimeMillis() + 10000).commit();
        assertTrue(collectText(decor).contains("等待手表连接状态回报"));
        controller.pause().stop().destroy();
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void allFourRootTabsRenderCompleteSections() {
        assertTrue(EditionCapabilities.isRootEdition());
        assertEquals(4, EditionCapabilities.tabCount());

        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();

        activity.switchToTab(1);
        shadowOf(Looper.getMainLooper()).idle();
        String syncTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Sync tab should show LSPosed banner", syncTexts.contains("LSPosed 模块状态"));
        assertTrue("Sync tab should show Clock category", syncTexts.contains("时钟与闹钟"));
        assertTrue("Sync tab should show Modes category", syncTexts.contains("勿扰与模式"));
        assertFalse("Sync tab should not reference HyperModes", syncTexts.contains("HyperModes"));
        assertFalse("Sync tab should not reference SroutineSpoofer", syncTexts.contains("SroutineSpoofer"));
        assertTrue("Sync tab should show Calendar category", syncTexts.contains("日历与排班"));
        assertTrue("Sync tab should show Notes/Todo category", syncTexts.contains("通知与笔记待办"));
        assertTrue("Sync tab should show Messages category", syncTexts.contains("短信通信"));
        assertTrue("Sync tab should show System Apps category", syncTexts.contains("系统应用联动"));
        assertTrue("Sync tab should show Watch Camera category", syncTexts.contains("手表相机控制"));
        assertFalse("Missing camera must not offer a Root grant", syncTexts.contains("一键修复小米相机蓝牙权限"));
        assertTrue("Sync tab should always show Camera Controller recovery guide entry",
                syncTexts.contains("如何开启 / 恢复手表「相机控制器」"));

        View guideRow = findClickableContainingText(activity.getWindow().getDecorView(),
                "如何开启 / 恢复手表「相机控制器」");
        assertTrue("Camera Controller recovery guide row should be clickable", guideRow != null);
        guideRow.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        android.app.Dialog dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue("Camera Controller recovery guide sheet should open", dialog != null && dialog.isShowing());
        String guideTexts = collectText(dialog.getWindow().getDecorView());
        assertTrue("Guide sheet should show reset warning", guideTexts.contains("需重置手表后重新配对才能恢复"));
        assertTrue("Guide sheet should show step 1", guideTexts.contains("1. 重置前确认模块已启用并按需备份"));
        assertTrue("Guide sheet should show step 2", guideTexts.contains("2. 重置手表并使用当前手机重新配对"));
        assertTrue("Guide sheet should show step 3", guideTexts.contains("3. 开启蓝牙预览并开始使用"));
        assertTrue("Guide sheet should link Galaxy Wearable", guideTexts.contains("打开 Galaxy Wearable"));
        assertTrue("Guide sheet should link Mi Camera permission", guideTexts.contains("小米相机权限"));
        assertTrue("Guide sheet should link Watch Plugin permission", guideTexts.contains("Galaxy Watch 插件权限"));
        dialog.dismiss();
        shadowOf(Looper.getMainLooper()).idle();

        activity.switchToTab(2);
        shadowOf(Looper.getMainLooper()).idle();
        String healthTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Health tab should show Xiaomi Health fusion", healthTexts.contains("小米运动健康融合"));
        assertTrue("Health tab should show Samsung Health tweaks", healthTexts.contains("三星健康深度增强与 SHM"));
        assertTrue("Health tab should show SHM compat", healthTexts.contains("Samsung Health Monitor 兼容"));

        for (String text : List.of(syncTexts, healthTexts)) {
            assertFalse(text.contains("延长解锁"));
            assertFalse(text.contains("Extend Unlock"));
            assertFalse(text.contains("手表状态诊断"));
        }

        activity.switchToTab(3);
        shadowOf(Looper.getMainLooper()).idle();
        String accessTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Access tab should show Root pairing setup", accessTexts.contains("Root 一键配对准备"));
        assertTrue("Access tab should show Diagnostic Log", accessTexts.contains("诊断日志"));
        assertTrue("Access tab should show in-app notification listener section", accessTexts.contains("系统通知使用权"));
        assertTrue("Access tab should keep manual fallback link", accessTexts.contains("打开系统通知使用权页面"));

        controller.pause().stop().destroy();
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
