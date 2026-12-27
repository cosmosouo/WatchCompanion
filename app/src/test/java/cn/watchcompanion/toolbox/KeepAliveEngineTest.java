package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox",
        shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class KeepAliveEngineTest {
    private Context context;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    @Test
    public void packageValidationRejectsShellInjectionAndNonCompanionApps() {
        assertTrue(KeepAliveEngine.isAllowedPackage(Catalog.WEAR));
        assertTrue(KeepAliveEngine.isAllowedPackage(Catalog.OS));
        assertTrue(KeepAliveEngine.isAllowedPackage(Catalog.HEALTH));
        assertTrue(KeepAliveEngine.isAllowedPackage("com.samsung.wearable.watchuniteplugin"));

        assertFalse(KeepAliveEngine.isAllowedPackage("com.example.random"));
        assertFalse(KeepAliveEngine.isAllowedPackage("com.samsung.android.app.watchmanager;rm -rf /"));
        assertFalse(KeepAliveEngine.isAllowedPackage("com.samsung..watch"));
        assertFalse(KeepAliveEngine.isValidPackageName(""));
        assertFalse(KeepAliveEngine.isValidPackageName("nodot"));
        assertFalse(KeepAliveEngine.isValidPolicyValue("noRestrict;id"));
        assertTrue(KeepAliveEngine.isValidPolicyValue("noRestrict"));
    }

    @Test
    public void parsesPowerKeeperBgControlAndCgroupFreezeOutputs() {
        String row = "Row: 0 pkgName=com.samsung.android.app.watchmanager, bgControl=miuiAuto, userId=0";
        assertEquals("miuiAuto", KeepAliveEngine.parseBgControl(row));
        assertEquals("noRestrict", KeepAliveEngine.parseBgControl("Row: 0 bgControl=noRestrict"));
        assertEquals("", KeepAliveEngine.parseBgControl("No result found."));
        assertEquals("无限制", KeepAliveEngine.formatPolicyLabel("noRestrict"));
        assertEquals("智能限制", KeepAliveEngine.formatPolicyLabel("miuiAuto"));
        assertEquals("省电优化", KeepAliveEngine.formatPolicyLabel("miuiOptimization"));
        assertEquals("禁止后台", KeepAliveEngine.formatPolicyLabel("restrictBg"));

        assertEquals(KeepAliveEngine.FreezeState.NOT_RUNNING, KeepAliveEngine.parseCgroupFreeze(""));
        assertEquals(KeepAliveEngine.FreezeState.ACTIVE, KeepAliveEngine.parseCgroupFreeze("0\n0\n"));
        assertEquals(KeepAliveEngine.FreezeState.FROZEN, KeepAliveEngine.parseCgroupFreeze("1\n"));
        assertEquals(KeepAliveEngine.FreezeState.FROZEN, KeepAliveEngine.parseCgroupFreeze("0\n1\n"));
        assertEquals(KeepAliveEngine.FreezeState.UNKNOWN, KeepAliveEngine.parseCgroupFreeze(null));
    }

    @Test
    public void policyLookupDistinguishesUnknownFromMissingAndVerifiesTheOwner() throws Exception {
        String pkg = "com.samsung.wearable.watch7plugin";
        String row = "Row: 0 pkgName=" + pkg + ", bgControl=miuiAuto, userId=10";
        assertEquals("miuiAuto", KeepAliveEngine.checkedPolicy(row, pkg, 10));
        assertEquals("", KeepAliveEngine.checkedPolicy("No result found.", pkg, 10));
        assertThrows(IOException.class, () -> KeepAliveEngine.checkedPolicy(row, pkg, 0));
        assertThrows(IOException.class, () -> KeepAliveEngine.checkedPolicy(row, Catalog.WEAR, 10));
        assertThrows(IOException.class, () -> KeepAliveEngine.checkedPolicy(row + "\n" + row, pkg, 10));
        assertThrows(IOException.class, () -> KeepAliveEngine.checkedPolicy("Permission denied", pkg, 10));
        assertThrows(IOException.class, () -> KeepAliveEngine.checkedPolicy("", pkg, 10));
    }

    @Test public void unavailablePolicyNeverCreatesAnUnverifiedBackupOrChangesPermissions() throws Exception {
        installDummyPackage(Catalog.WEAR, 10201);
        var report = KeepAliveEngine.applyHyperOsRootNoRestrict(new Apps(context), command -> {
            if (command.equals("id -u")) return new KeepAliveEngine.CommandResult(0, "0");
            assertTrue(command.startsWith("content query"));
            return new KeepAliveEngine.CommandResult(0, "Error while accessing provider");
        }, prefs, 0);
        assertTrue(report.contains("已跳过"));
        assertFalse(report.contains("已设为无限制"));
        assertFalse(KeepAliveEngine.hasBackups(context));
    }

    @Test public void parsesOnlyExplicitMatchingHyperOsModes() {
        String modes = "MIUIOP(10020): ignore; time=1s\nMIUIOP(10008): allow; time=1s";
        HyperOsAccess access = new HyperOsAccess(modes);
        assertEquals(Boolean.TRUE, access.autostart);
        assertEquals(Boolean.FALSE, access.lockScreen);
        assertNull(access.backgroundLaunch);
        assertNull(HyperOsAccess.mode("MIUIOP(10008): default", "10008"));
        assertNull(HyperOsAccess.mode(modes + "\nMIUIOP(10008): ignore", "10008"));
        assertEquals(Boolean.TRUE, HyperOsAccess.mode("Uid mode: MIUIOP(10008): allow", "10008"));
        assertNull(HyperOsAccess.mode(modes + "\nUid mode: MIUIOP(10008): ignore", "10008"));
        assertNull(HyperOsAccess.mode("MIUIOP(10008):\nallow", "10008"));
    }

    @Test public void watch7ReadbackKeepsConfirmedOpsWhenOtherChecksFail() throws Exception {
        String watch = "com.samsung.wearable.watch7plugin";
        installDummyPackage(watch, 10302);
        var results = KeepAliveEngine.inspectStatus(context, new Apps(context), true, command -> {
            if (command.equals("id -u")) return new KeepAliveEngine.CommandResult(0, "0");
            if (command.startsWith("content query")) throw new IOException("PowerKeeper unavailable");
            if (command.startsWith("cat ")) throw new SecurityException();
            assertTrue(command.startsWith("/system/bin/cmd appops get --user 0 "));
            return new KeepAliveEngine.CommandResult(0, "MIUIOP(10008): allow\nMIUIOP(10021): default");
        }, 0, true);
        var status = findStatus(results, watch);
        assertEquals("自启动已开启 · 后台启动未确认 · 锁屏显示未确认", status.hyperOsAccess.summary());
        assertEquals("", status.powerKeeperPolicy);
        assertEquals(KeepAliveEngine.FreezeState.UNKNOWN, status.freezeState);
        assertNull(KeepAliveEngine.batteryWhitelistStatus(null, watch));
    }

    @Test
    public void backgroundReadbackDoesNotChangePermissionsOrExpandWriteTargets() throws Exception {
        installDummyPackage(Catalog.MONITOR, 10301);
        Apps apps = new Apps(context);
        assertFalse(KeepAliveEngine.targetPackages(apps, true).contains(Catalog.MONITOR));
        var results = KeepAliveEngine.inspectStatus(context, apps, true, command -> {
            if (command.equals("id -u")) return new KeepAliveEngine.CommandResult(0, "0");
            if (command.contains("appops get --user 0 " + Catalog.MONITOR)) {
                return new KeepAliveEngine.CommandResult(0, "MIUIOP(10008): allow\nMIUIOP(10021): allow\nMIUIOP(10020): ignore");
            }
            assertTrue(command.startsWith("content query") || command.startsWith("cat "));
            return new KeepAliveEngine.CommandResult(0, "");
        }, 0, true);
        assertEquals("自启动已开启 · 后台启动已开启 · 锁屏显示未开启", findStatus(results, Catalog.MONITOR).hyperOsAccess.summary());
    }

    @Test
    public void applyBackupVerifyAndRestoreHyperOsPolicies() throws Exception {
        installDummyPackage(Catalog.WEAR, 10201);
        installDummyPackage(Catalog.OS, 10202);
        Apps apps = new Apps(context);

        Map<String, String> db = new LinkedHashMap<>();
        db.put(Catalog.WEAR, "miuiAuto");
        List<String> executed = new ArrayList<>();

        KeepAliveEngine.CommandRunner fakeSu = command -> {
            executed.add(command);
            if ("id -u".equals(command)) return new KeepAliveEngine.CommandResult(0, "0");
            if (command.startsWith("content query")) {
                String pkg = extractWherePkg(command);
                String val = db.get(pkg);
                if (val == null) return new KeepAliveEngine.CommandResult(0, "No result found.");
                return new KeepAliveEngine.CommandResult(0, "Row: 0 pkgName=" + pkg + ", bgControl=" + val + ", userId=0");
            }
            if (command.startsWith("content insert")) {
                String pkg = extractBindValue(command, "pkgName:s:");
                String val = extractBindValue(command, "bgControl:s:");
                db.put(pkg, val);
                return new KeepAliveEngine.CommandResult(0, "Row: 1");
            }
            if (command.startsWith("content update")) {
                String pkg = extractWherePkg(command);
                String val = extractBindValue(command, "bgControl:s:");
                db.put(pkg, val);
                return new KeepAliveEngine.CommandResult(0, "");
            }
            if (command.contains("cgroup.freeze")) {
                return new KeepAliveEngine.CommandResult(0, command.contains("10201") ? "0\n" : "1\n");
            }
            return new KeepAliveEngine.CommandResult(0, "Added");
        };

        String report = KeepAliveEngine.applyHyperOsRootNoRestrict(apps, fakeSu, prefs, 0);
        assertTrue(report.contains("已设为无限制"));
        assertTrue(report.contains("智能限制"));
        assertEquals("noRestrict", db.get(Catalog.WEAR));
        assertEquals("noRestrict", db.get(Catalog.OS));
        assertEquals("miuiAuto", prefs.getString(KeepAliveEngine.PREF_BACKUP_PREFIX + Catalog.WEAR, ""));
        assertFalse(prefs.contains(KeepAliveEngine.PREF_BACKUP_PREFIX + Catalog.OS));
        assertTrue(KeepAliveEngine.hasBackups(context));

        // Re-running must preserve original backup ("miuiAuto"), never overwrite with "noRestrict".
        KeepAliveEngine.applyHyperOsRootNoRestrict(apps, fakeSu, prefs, 0);
        assertEquals("miuiAuto", prefs.getString(KeepAliveEngine.PREF_BACKUP_PREFIX + Catalog.WEAR, ""));

        // Inspect root status reports PowerKeeper policy and cgroup.freeze state.
        List<KeepAliveEngine.PackageStatus> statuses =
                KeepAliveEngine.inspectStatus(context, apps, true, fakeSu, 0, true);
        assertEquals(2, statuses.size());
        KeepAliveEngine.PackageStatus wearStatus = findStatus(statuses, Catalog.WEAR);
        KeepAliveEngine.PackageStatus osStatus = findStatus(statuses, Catalog.OS);
        assertNotNull(wearStatus);
        assertNotNull(osStatus);
        assertEquals("noRestrict", wearStatus.powerKeeperPolicy);
        assertEquals(KeepAliveEngine.FreezeState.ACTIVE, wearStatus.freezeState);
        assertEquals(KeepAliveEngine.FreezeState.FROZEN, osStatus.freezeState);

        // Restore original backed-up policy and clear backup key after readback verification.
        String restoreReport = KeepAliveEngine.restoreHyperOsBackups(apps, fakeSu, prefs, 0);
        assertTrue(restoreReport.contains("已恢复为智能限制"));
        assertEquals("miuiAuto", db.get(Catalog.WEAR));
        assertFalse(KeepAliveEngine.hasBackups(context));
        assertTrue(executed.stream().anyMatch(c -> c.contains("cmd deviceidle whitelist +" + Catalog.WEAR)));
        assertTrue(executed.stream().anyMatch(c -> c.contains("RUN_ANY_IN_BACKGROUND allow")));
    }

    @Test
    public void deniedRootProducesFriendlyError() {
        installDummyPackage(Catalog.WEAR, 10201);
        Apps apps = new Apps(context);
        KeepAliveEngine.CommandRunner denied = cmd -> new KeepAliveEngine.CommandResult(1, "Permission denied");
        try {
            KeepAliveEngine.applyHyperOsRootNoRestrict(apps, denied, prefs, 0);
            fail("Expected IOException when root is unavailable");
        } catch (Exception e) {
            assertTrue(e instanceof IOException);
            assertTrue(e.getMessage().contains("Root 权限不可用"));
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void backgroundSheetShowsXiaomiRootControlsAndRestoreWhenBackedUp() {
        installDummyPackage(Catalog.WEAR, 10201);
        installDummyPackage(KeepAliveEngine.POWERKEEPER_PKG, 10099);
        prefs.edit().putString(KeepAliveEngine.PREF_BACKUP_PREFIX + Catalog.WEAR, "miuiAuto").commit();

        String prevManufacturer = Build.MANUFACTURER;
        ReflectionHelpers.setStaticField(Build.class, "MANUFACTURER", "Xiaomi");
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            View root = activity.findViewById(android.R.id.content);
            clickText(root, "权限设置");
            shadowOf(Looper.getMainLooper()).idle();
            assertNotNull(findText(activity.findViewById(android.R.id.content), "同步配置通用后台保活"));

            clickText(activity.findViewById(android.R.id.content), "四个组件的后台保活");
            shadowOf(Looper.getMainLooper()).idle();
            Dialog sheet = ShadowDialog.getLatestDialog();
            assertNotNull(sheet);
            assertTrue(sheet.isShowing());
            View sheetView = sheet.getWindow().getDecorView();
            assertNotNull(findText(sheetView, "一键保活与实时状态"));
            assertNotNull(findText(sheetView, "Shizuku 一键通用保活"));
            if (BuildConfig.IS_ROOT_EDITION) {
                assertNotNull(findText(sheetView, "HyperOS Root 一键设「无限制」"));
                assertNotNull(findText(sheetView, "刷新状态（Root 冻结检测）"));
                assertNotNull(findText(sheetView, "恢复原省电策略"));
            } else {
                assertNull(findText(sheetView, "HyperOS Root 一键设「无限制」"));
                assertNull(findText(sheetView, "刷新状态（Root 冻结检测）"));
                assertNull(findText(sheetView, "恢复原省电策略"));
                assertNotNull(findText(sheetView, "刷新电池白名单状态"));
            }
            assertNotNull(findText(sheetView, "三星智能穿戴"));
            sheet.dismiss();
        } finally {
            ReflectionHelpers.setStaticField(Build.class, "MANUFACTURER", prevManufacturer);
            controller.pause().stop().destroy();
        }
    }

    private void installDummyPackage(String pkg, int uid) {
        ShadowPackageManager spm = shadowOf(context.getPackageManager());
        PackageInfo info = new PackageInfo();
        info.packageName = pkg;
        info.versionName = "1.0.0";
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = pkg;
        app.uid = uid;
        app.targetSdkVersion = 34;
        info.applicationInfo = app;
        spm.installPackage(info);
    }

    private static KeepAliveEngine.PackageStatus findStatus(List<KeepAliveEngine.PackageStatus> list, String pkg) {
        for (KeepAliveEngine.PackageStatus s : list) {
            if (pkg.equals(s.packageName)) return s;
        }
        return null;
    }

    private static String extractWherePkg(String cmd) {
        int start = cmd.indexOf("pkgName='");
        if (start < 0) return "";
        start += "pkgName='".length();
        int end = cmd.indexOf('\'', start);
        return end > start ? cmd.substring(start, end) : "";
    }

    private static String extractBindValue(String cmd, String prefix) {
        int start = cmd.indexOf(prefix);
        if (start < 0) return "";
        start += prefix.length();
        int end = cmd.indexOf(' ', start);
        return end > start ? cmd.substring(start, end) : cmd.substring(start);
    }

    private static View findText(View root, String target) {
        if (root instanceof TextView && target.equals(String.valueOf(((TextView) root).getText()))) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), target);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void clickText(View root, String target) {
        View found = findText(root, target);
        assertNotNull("Expected view with text: " + target, found);
        View current = found;
        while (current != null && !current.isClickable()) {
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        assertNotNull("Expected clickable ancestor for: " + target, current);
        assertTrue(current.performClick());
    }
}
