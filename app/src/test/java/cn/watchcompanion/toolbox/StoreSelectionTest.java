package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.TextView;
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
import org.robolectric.shadows.ShadowPackageManager;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = CatalogSourcesTest.Http.class)
public class StoreSelectionTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private SharedPreferences prefs;
    private static final String PLUGIN = "com.samsung.wearable.watch7plugin";

    @Before public void setup() {
        CatalogSourcesTest.Http.reset();
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0);
    }
    @After public void close() { if (controller != null) controller.pause().stop().destroy(); }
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
    private void select(String label) { click(root(), "更新源"); click(dialog(), label); }
    private void playPage(String id) {
        String url = Catalog.Store.PLAY.page(id);
        CatalogSourcesTest.Http.replies.put(url + "&hl=en", "<meta property='og:title' content='App'><meta property='og:url' content='" + url + "'>");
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
        click(root(), "检查 · Wear OS 中国版"); waitForRows(); assertNotNull(find(root(), "去商店 · Wear OS 中国版"));
        assertNotNull(find(root(), "已收录，适配版本以商店为准")); assertTrue(prefs.contains("checked.play"));
        select("三星 Galaxy Store（国区，默认）"); assertNull(find(root(), "去商店 · Wear OS 中国版"));
        assertNotNull(find(root(), "检查 · Wear OS 中国版")); assertNotNull(find(root(), "尚未检查版本"));
        select("Google Play"); close(); launch(); assertNotNull(find(root(), "Google Play"));
    }
    @Test public void checkAllIncludesInstalledPluginAndMissingChineseListingIsAnError() throws Exception {
        for (String id : Catalog.CORE) playPage(id);
        CatalogSourcesTest.Http.replies.put(Catalog.Store.PLAY.page(Catalog.OS) + "&hl=en", "<title>Not found</title>");
        playPage(PLUGIN);
        PackageInfo plugin = new PackageInfo(); plugin.packageName = PLUGIN; plugin.versionName = "1.4"; plugin.setLongVersionCode(14);
        plugin.applicationInfo = new ApplicationInfo(); plugin.applicationInfo.packageName = PLUGIN; plugin.applicationInfo.nonLocalizedLabel = "Watch7 Manager";
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(plugin);
        launch(); select("Google Play"); click(root(), "检查全部更新"); waitForRows();
        assertEquals(4, CatalogSourcesTest.Http.requests.size()); assertNotNull(find(root(), "去商店 · Watch7 Manager"));
        assertNotNull(find(root(), "重试 · Wear OS 中国版"));
        select("腾讯应用宝"); assertNull(find(root(), "重试 · Wear OS 中国版"));
    }
    private void canOpen(Intent intent, String pkg) {
        ShadowPackageManager pm = shadowOf(activity.getPackageManager());
        ActivityInfo info = pm.addActivityIfNotPresent(new ComponentName(pkg, pkg + ".Details"));
        ResolveInfo resolve = new ResolveInfo(); resolve.activityInfo = info; resolve.isDefault = true;
        pm.addResolveInfoForIntent(intent, resolve);
    }
    @Test public void playHandsExactIdToNativeStoreOrOfficialWebWhenStoreIsMissing() throws Exception {
        launch(); select("Google Play"); playPage(Catalog.OS); click(root(), "检查 · Wear OS 中国版"); waitForRows();
        shadowOf(activity.getApplication()).checkActivities(true);
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(Catalog.Store.PLAY.page(Catalog.OS)));
        canOpen(web, "com.example.browser");
        click(root(), "去商店 · Wear OS 中国版"); Intent sent = shadowOf(activity).getNextStartedActivity();
        assertEquals(web.getData(), sent.getData()); assertNull(sent.getPackage());
        Intent nativePlay = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Catalog.OS)).setPackage("com.android.vending");
        canOpen(nativePlay, "com.android.vending"); click(root(), "去商店 · Wear OS 中国版");
        sent = shadowOf(activity).getNextStartedActivity(); assertEquals(nativePlay.getData(), sent.getData()); assertEquals(nativePlay.getPackage(), sent.getPackage());
        assertFalse(prefs.contains("ready.file"));
    }
}
