package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Switch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class StoreSelectionTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private SharedPreferences prefs;
    private static final String PLUGIN = "com.samsung.wearable.watch7plugin";

    @Before public void setup() {
        CatalogSourcesTest.Http.reset(); GooglePlayDownloadsTest.Play.reset();
        NetworkMonitor.testMeteredOverride = Boolean.FALSE;
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0);
    }
    @After public void close() {
        NetworkMonitor.testMeteredOverride = null;
        if (controller != null) controller.pause().stop().destroy();
    }
    private void launch() { controller = Robolectric.buildActivity(MainActivity.class).setup(); activity = controller.get(); }
    private View root() { return activity.findViewById(android.R.id.content); }
    private View dialog() { Dialog d = ShadowDialog.getLatestDialog(); assertTrue(d.isShowing()); return d.getWindow().getDecorView(); }
    private View find(View v, String label) {
        if ((v instanceof TextView && label.contentEquals(((TextView)v).getText())) || label.equals(v.getContentDescription())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) { View match = find(group.getChildAt(i), label); if (match != null) return match; }
        }
        return null;
    }
    private void click(View parent, String label) {
        View v = find(parent, label); assertNotNull(label, v);
        while (!v.isClickable()) v = (View)v.getParent();
        assertTrue(v.isEnabled()); v.performClick(); shadowOf(Looper.getMainLooper()).idle();
    }
    private Switch findRowSwitch(View parent, String label) {
        View v = find(parent, label);
        assertNotNull(label, v);
        if (v instanceof Switch) return (Switch) v;
        while (v != null && !v.isClickable()) v = (View) v.getParent();
        assertNotNull(v);
        return findFirstSwitch(v);
    }
    private Switch findFirstSwitch(View v) {
        if (v instanceof Switch) return (Switch) v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int index = 0; index < group.getChildCount(); index++) {
                Switch match = findFirstSwitch(group.getChildAt(index));
                if (match != null) return match;
            }
        }
        return null;
    }
    private void select(String label) { click(root(), "更新源"); click(dialog(), label); }
    private void playPage(String id) {
        GooglePlayDownloadsTest.Play.available.add(id);
    }
    private void waitForRows() throws InterruptedException {
        long timeout = System.nanoTime() + 10_000_000_000L;
        while (!find(root(), "检查全部更新").isEnabled() && System.nanoTime() < timeout) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10);
        }
        assertTrue(find(root(), "检查全部更新").isEnabled());
    }
    @Test public void defaultUpgradeSelectionPersistsAndInvalidatesOtherStoreResults() throws Exception {
        prefs.edit().putLong("checked", 10000).putString("catalog.store", "obsolete").commit(); launch();
        assertNotNull(find(root(), "三星 Galaxy Store")); assertNotNull(find(root(), "尚未检查版本"));
        click(root(), "更新源"); assertTrue(((RadioButton)find(dialog(), "三星 Galaxy Store（国区，默认）")).isChecked());
        click(dialog(), "腾讯应用宝"); assertNull(find(root(), "尚未检查版本"));
        select("Google Play"); assertNotNull(find(root(), "尚未检查版本")); playPage(Catalog.OS);
        click(root(), "检查 · Wear OS by Google 谷歌"); waitForRows(); assertNotNull(find(root(), "下载 · Wear OS by Google 谷歌"));
        assertNotNull(find(root(), "来源 2.0")); assertTrue(prefs.contains("checked.play"));
        select("三星 Galaxy Store（国区，默认）"); assertNull(find(root(), "下载 · Wear OS by Google 谷歌"));
        assertNotNull(find(root(), "检查 · Wear OS by Google 谷歌")); assertNotNull(find(root(), "尚未检查版本"));
        select("Google Play"); close(); launch(); assertNotNull(find(root(), "Google Play"));
    }
    @Test public void checkAllIncludesInstalledPluginAndMissingChineseListingIsAnError() throws Exception {
        for (String id : Catalog.REQUIRED) playPage(id);
        for (String id : Catalog.OPTIONAL) playPage(id);
        GooglePlayDownloadsTest.Play.available.remove(Catalog.OS);
        CatalogSourcesTest.Http.replies.put("2040",null);
        CatalogSourcesTest.Http.replies.put(Catalog.Store.GALAXY.page(Catalog.OS),null);
        CatalogSourcesTest.Http.replies.put(TencentStore.DETAIL,null);
        CatalogSourcesTest.Http.replies.put(Catalog.Store.TENCENT.page(Catalog.OS),null);
        playPage(PLUGIN);
        PackageInfo plugin = new PackageInfo(); plugin.packageName = PLUGIN; plugin.versionName = "1.4"; plugin.setLongVersionCode(14);
        plugin.applicationInfo = new ApplicationInfo(); plugin.applicationInfo.packageName = PLUGIN; plugin.applicationInfo.nonLocalizedLabel = "Watch7 Manager";
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(plugin);
        launch(); select("Google Play"); click(root(), "检查全部更新"); waitForRows();
        assertEquals(Catalog.REQUIRED.size() + Catalog.OPTIONAL.size() + 1, GooglePlayDownloadsTest.Play.checks.size());
        assertNotNull(find(root(), "下载并核对更新 · Watch7 Manager"));
        assertTrue(GooglePlayDownloadsTest.Play.checks.contains("com.sec.android.easyMover"));
        assertTrue(GooglePlayDownloadsTest.Play.checks.contains(Catalog.SAMSUNG_PAY));
        assertNotNull(find(root(), "重试 · Wear OS by Google 谷歌"));
        select("腾讯应用宝"); assertNull(find(root(), "重试 · Wear OS by Google 谷歌"));
    }
    @Test public void playDownloadRequestsFilesWithoutOpeningAStoreOrBrowser() throws Exception {
        launch(); select("Google Play"); playPage(Catalog.OS);
        click(root(), "检查 · Wear OS by Google 谷歌"); waitForRows();
        assertEquals(0, GooglePlayDownloadsTest.Play.downloads);
        click(root(), "下载 · Wear OS by Google 谷歌"); waitForRows();
        assertEquals(1, GooglePlayDownloadsTest.Play.downloads);
        assertNull(shadowOf(activity).getNextStartedActivity());
        assertNotNull(find(dialog(), "换源查找"));
    }
    @Test public void listingOnlyFallsBackInAppAndShowsTheSourceBeforeDownload() throws Exception {
        CatalogSourcesTest.Http.replies.put("2040",null);
        String url = Catalog.Store.GALAXY.page(Catalog.OS);
        CatalogSourcesTest.Http.replies.put(url,"<meta property='og:title' content='Wear'><meta property='og:url' content='"+url+"'>");
        CatalogSourcesTest.Http.replies.put(TencentStore.DETAIL,null);
        CatalogSourcesTest.Http.replies.put(Catalog.Store.TENCENT.page(Catalog.OS),null);
        playPage(Catalog.OS); launch(); click(root(),"检查 · Wear OS by Google 谷歌"); waitForRows();
        assertNotNull(find(root(),"下载来源 · Google Play")); assertNotNull(find(root(),"三星 Galaxy Store"));
        click(root(),"Wear OS by Google 谷歌"); assertNotNull(find(dialog(),"下载来源"));
        click(dialog(),"下载"); waitForRows(); assertEquals(1,GooglePlayDownloadsTest.Play.downloads);
        assertNull(shadowOf(activity).getNextStartedActivity());
    }
    private void texts(View view, List<String> labels) {
        if (view instanceof TextView) labels.add(((TextView)view).getText().toString());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) texts(group.getChildAt(i), labels);
        }
    }
    private void installStub(String id, String name) {
        PackageInfo p = new PackageInfo(); p.packageName = id; p.versionName = "1"; p.setLongVersionCode(1);
        p.applicationInfo = new ApplicationInfo(); p.applicationInfo.packageName = id; p.applicationInfo.nonLocalizedLabel = name;
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(p);
    }
    @Test public void requiredAndOptionalRowsFollowSpecifiedOrderAndExactPackages() {
        installStub(Catalog.WEAR, "wear"); installStub(Catalog.HEALTH_SERVICE, "service"); installStub(Catalog.SAMSUNG_PAY, "Samsung Pay"); launch();
        List<String> names = Arrays.asList("三星健康", "三星智能穿戴", "Wear OS by Google 谷歌", "健康服务", "健康监测器", "S换机助手", "三星智能卡");
        List<String> ids = Arrays.asList("com.sec.android.app.shealth", "com.samsung.android.app.watchmanager", "com.google.android.wearable.app.cn",
                "com.samsung.android.swsportplugin", "com.samsung.android.shealthmonitor", "com.sec.android.easyMover", "com.samsung.android.samsungpay.gear");
        List<String> labels = new ArrayList<>(); texts(root(), labels);
        assertEquals(ids, new Apps(activity).ids());
        assertFalse(labels.contains("必装应用"));
        assertTrue(labels.contains("必装：1/3 已安装"));
        assertTrue(labels.contains("可选：2/4 已安装"));
        int previous = labels.indexOf("必装"); assertTrue(previous >= 0);
        for (int i = 0; i < names.size(); i++) {
            if (i == 3) { assertTrue(labels.indexOf("可选") > previous); previous = labels.indexOf("可选"); }
            assertTrue(labels.indexOf(names.get(i)) > previous); previous = labels.indexOf(names.get(i));
            click(root(), names.get(i)); assertNotNull(find(dialog(), ids.get(i))); click(dialog(), "关闭");
        }
        assertTrue(labels.indexOf("手表型号插件") > previous);
    }
    @Test public void pairingRecoveryBackgroundAndSyncShortcutsWorkWithoutShizuku() {
        String plugin = "com.samsung.wearable.watchuniteplugin";
        installStub(plugin, "Watch Manager"); installStub(Catalog.OS, "Wear OS"); launch(); click(root(), "权限设置");
        click(root(), "首次配对手表"); assertNotNull(find(dialog(), "打开三星智能穿戴"));
        click(dialog(), "遇到「无法设置您的手表」"); assertNotNull(find(dialog(), "重新打开三星智能穿戴"));
        click(dialog(), "打开蓝牙设置"); assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(activity).getNextStartedActivity().getAction());
        controller.pause().resume(); click(dialog(), "Wear OS by Google 谷歌");
        assertEquals("package:" + Catalog.OS, shadowOf(activity).getNextStartedActivity().getDataString());
        click(dialog(), "关闭");
        click(root(), "四个组件的后台保活");
        for (String label : Arrays.asList("Wear OS by Google 谷歌", "三星智能穿戴", "Watch Manager", "三星健康")) assertNotNull(find(dialog(), label));
        click(dialog(), "Watch Manager"); Intent info = shadowOf(activity).getNextStartedActivity();
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, info.getAction()); assertEquals("package:" + plugin, info.getDataString());
        controller.pause().resume(); click(dialog(), "打开电池优化设置");
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, shadowOf(activity).getNextStartedActivity().getAction());
        click(dialog(), "关闭");
        click(root(), "检查同步状态"); assertNotNull(find(dialog(), "部分卡片显示小锁")); click(dialog(), "打开三星健康");
        assertNotNull(find(root(), "必装"));  // A phone without Health is sent to downloads.
    }
    @Test public void extraPermissionsAreOptInAndRestrictedToDeclaredPairingPermissions() {
        launch(); click(root(), "权限设置"); assertFalse(findRowSwitch(root(), "电话状态与通讯录").isChecked());
        click(root(), "电话状态与通讯录"); assertTrue(prefs.getBoolean("calls", false));
        String[] manifest = {PermissionRules.PHONE, PermissionRules.SENSORS, PermissionRules.FINE, PermissionRules.MOTION, "android.permission.CAMERA"};
        assertTrue(PermissionRules.requested(Catalog.WEAR, 35, 34, manifest, EnumSet.noneOf(PermissionRules.Extra.class)).isEmpty());
        List<String> grants = PermissionRules.requested(Catalog.WEAR, 35, 34, manifest, EnumSet.allOf(PermissionRules.Extra.class));
        assertEquals(Arrays.asList(PermissionRules.FINE, PermissionRules.PHONE, PermissionRules.SENSORS), grants);
        assertFalse(PermissionRules.canGrant(Catalog.SMART_SWITCH, PermissionRules.CONTACTS));
        assertFalse(PermissionRules.canGrant(Catalog.HEALTH_SERVICE, PermissionRules.SENSORS));
        assertFalse(PermissionRules.canMirror(Catalog.MONITOR));
        assertTrue(PermissionRules.canGrant("com.samsung.wearable.watchuniteplugin", PermissionRules.PHONE));
    }
    @Test public void galaxyRegionTogglePersistsAndUpdatesSourceLabel() {
        launch();
        assertEquals(GalaxyStore.Region.CHINA, GalaxyStore.Region.saved(activity));
        assertNotNull(find(root(), "三星 Galaxy Store"));
        click(root(), "更新源");
        Switch globalSwitch = findRowSwitch(dialog(), "三星商店使用国际区");
        assertNotNull(globalSwitch);
        assertFalse(globalSwitch.isChecked());
        click(dialog(), "三星商店使用国际区");
        assertEquals(GalaxyStore.Region.GLOBAL, GalaxyStore.Region.saved(activity));
        click(dialog(), "关闭");
        assertNotNull(find(root(), "三星 Galaxy Store（国际区）"));
        close();
        launch();
        assertNotNull(find(root(), "三星 Galaxy Store（国际区）"));
    }
}
