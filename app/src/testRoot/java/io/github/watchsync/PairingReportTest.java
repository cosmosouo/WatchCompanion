package io.github.watchsync;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class PairingReportTest {
    @Test public void failedSettingsAccessChecksExactListenerAndKeepsUnavailableSeparate() {
        var listener = new android.content.ComponentName(WatchPlugins.WATCH7, WatchPlugins.WATCH7 + ".Listener");
        java.util.function.Supplier<String> denied = () -> { throw new SecurityException(); };
        assertTrue(PairingRootMain.listenerApproved(listener, denied, () -> "other/.Test:" + listener.flattenToShortString()));
        assertFalse(PairingRootMain.listenerApproved(listener, denied, () -> listener.flattenToString() + "Other"));
        assertFalse(PairingRootMain.listenerApproved(listener, denied, () -> "null"));
        assertFalse(PairingRootMain.listenerApproved(listener, () -> null, denied));
        assertThrows(SecurityException.class, () -> PairingRootMain.listenerApproved(listener, denied, () -> null));
        assertThrows(IllegalStateException.class, () -> PairingRootMain.listenerApproved(listener, denied, () -> "Error: denied"));
    }

    @Test public void persistentPluginIsEligibleOnlyWhenUnambiguous() {
        var managers = java.util.List.of(WatchPlugins.WATCH7, WatchPlugins.WATCH4);
        var persistent = WatchPlugins.WATCH7 + ":persistent";
        assertEquals(WatchPlugins.WATCH7, PairingRootMain.activeManager(managers, persistent::equals));
        assertNull(PairingRootMain.activeManager(managers, name -> false));
        assertNull(PairingRootMain.activeManager(managers,
                name -> name.equals(persistent) || name.equals(WatchPlugins.WATCH4)));
        assertNull(PairingRootMain.activeManager(managers, name -> name.equals("untrusted:persistent")));
        assertEquals(WatchPlugins.WATCH7, PairingRootMain.activeManager(java.util.List.of(WatchPlugins.WATCH7), name -> false));
    }

    @Test public void finalHyperOsReadbackOverridesTemporarySuccessOrUnknown() throws Exception {
        var row = prepared().put("package", WatchPlugins.WATCH7).put("overlay", true).put("locked", true)
                .put("autostart", true).put("nativeBattery", true).put("lockScreen", true);
        var result = new JSONObject().put("miui", true).put("verifiedOps", true)
                .put("selfAutostart", true).put("rows", new JSONArray().put(row));
        PairingRootMain.recordReadback(row, "nativeBattery", null);
        assertFalse(row.has("nativeBattery"));
        assertFalse(row.optBoolean("reverted"));
        PairingRootMain.recordReadback(row, "lockScreen", false);
        String report = WatchSyncFacade.formatPairingSummary(result);
        assertTrue(report.contains("复查时部分设置已回退"));
        assertTrue(report.contains("待检查：锁屏显示"));
        assertTrue(report.contains("未能核验：省电策略无限制"));
        assertFalse(report.contains("已就绪"));
    }

    @Test public void onlyExplicitWatch7DenialRetriesOnceAndReadbackWins() {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        assertNull(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, false, () -> null, attempts::incrementAndGet));
        assertTrue(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, false, () -> true, attempts::incrementAndGet));
        assertFalse(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, true, () -> false, attempts::incrementAndGet));
        assertFalse(PairingRootMain.verifyLockScreen(Config.SHM, false, () -> false, attempts::incrementAndGet));
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, false,
                () -> reads.incrementAndGet() > 1, attempts::incrementAndGet));
        assertEquals(0, attempts.get());
        assertFalse(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, false, () -> false, attempts::incrementAndGet));
        assertEquals(1, attempts.get());
        assertTrue(PairingRootMain.verifyLockScreen(WatchPlugins.WATCH7, false,
                () -> attempts.get() == 2, attempts::incrementAndGet));
        assertEquals(2, attempts.get());
    }

    private static JSONObject prepared() throws Exception {
        return new JSONObject().put("package", Config.WATCH).put("state", "prepared")
                .put("denied", new JSONArray()).put("background", true).put("backgroundLaunch", true)
                .put("battery", true).put("nativeBattery", false).put("autostart", false).put("locked", false);
    }

    private static String report(JSONObject row, boolean miui) throws Exception {
        return WatchSyncFacade.formatPairingSummary(new JSONObject().put("miui", miui)
                .put("selfAutostart", false).put("rows", new JSONArray().put(row)));
    }

    @Test public void deniedPermissionsAndFailedChecksAreNotReady() throws Exception {
        JSONObject row = prepared().put("denied", new JSONArray().put("android.permission.POST_NOTIFICATIONS"))
                .put("battery", false).put("backgroundLaunch", false);
        String text = report(row, false);
        assertTrue(text.contains("部分完成"));
        assertTrue(text.contains("POST_NOTIFICATIONS"));
        assertTrue(text.contains("后台启动"));
        assertTrue(text.contains("电池白名单"));
        assertFalse(text.contains("已就绪"));
    }

    @Test public void xiaomiOnlyChecksDependOnTheReportNotTheCurrentDevice() throws Exception {
        String standard = report(prepared(), false);
        assertTrue(standard.contains("已就绪"));
        assertFalse(standard.contains("自启动"));
        String xiaomi = report(prepared(), true);
        assertTrue(xiaomi.contains("部分完成"));
        assertTrue(xiaomi.contains("省电策略无限制、自启动、内存锁定"));
        assertTrue(xiaomi.contains("星表互联：自启动未确认"));
    }

    @Test public void legacyReportsAndSkippedComponentsAreNotMisclassified() throws Exception {
        JSONObject row = new JSONObject().put("package", Config.WATCH).put("state", "prepared");
        assertTrue(report(row, false).contains("核验信息不完整"));
        assertTrue(report(row.put("state", "untrusted"), true).contains("已跳过"));
        assertTrue(report(row.put("state", "failed"), false).contains("配置失败"));
    }

    @Test public void watch7ListenerExceptionDoesNotDiscardOtherResults() throws Exception {
        JSONArray unchecked = new JSONArray();
        Boolean permission = PairingRootMain.checkAccess("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                unchecked, () -> { throw new SecurityException("sensitive system message"); });
        assertNull(permission);
        assertTrue(PairingRootMain.checkAccess("background", unchecked, () -> true));
        String result = report(prepared().put("unchecked", unchecked), false);
        assertTrue(result.contains("未能核验：通知使用权"));
        assertTrue(result.contains("电池白名单"));
        assertFalse(result.contains("sensitive"));
        assertFalse(result.contains("已就绪"));
    }

    @Test public void watch7ShowsOnlyConfirmedNotificationAccess() throws Exception {
        JSONObject row = prepared().put("package", WatchPlugins.WATCH7);
        assertFalse(report(row, false).contains("通知使用权已开启"));
        assertTrue(report(row.put("notificationAccess", true), false).contains("通知使用权已开启"));
        row.put("notificationAccess", false).put("denied", new JSONArray().put("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"));
        assertTrue(report(row, false).contains("权限未授予（通知使用权）"));
        JSONObject verified = new JSONObject().put("miui", true).put("verifiedOps", true)
                .put("selfAutostart", false).put("rows", new JSONArray().put(row));
        assertTrue(WatchSyncFacade.formatPairingSummary(verified).contains("星表互联：自启动未开启"));
    }

    @Test public void hyperOsReadbackSeparatesAutoStartLaunchAndOverlay() throws Exception {
        JSONObject row = prepared().put("locked", true).put("autostart", true).put("nativeBattery", (Object) null)
                .put("lockScreen", false).put("overlay", true);
        JSONObject result = new JSONObject().put("miui", true).put("verifiedOps", true)
                .put("checkedAt", 100000).put("rows", new JSONArray().put(row));
        String summary = WatchSyncFacade.formatPairingSummary(result);
        assertTrue(summary.contains("非实时状态"));
        assertTrue(summary.contains("自启动已开启"));
        assertTrue(summary.contains("待检查：锁屏显示"));
        assertTrue(summary.contains("未能核验：省电策略无限制"));
        assertFalse(summary.contains("后台启动"));
        row.put("lockScreen", true).put("nativeBattery", true);
        assertTrue(WatchSyncFacade.formatPairingSummary(result).contains("已就绪"));
        assertFalse(report(row, true).contains("已就绪"));
    }
}
