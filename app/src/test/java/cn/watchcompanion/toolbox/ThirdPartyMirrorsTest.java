package cn.watchcompanion.toolbox;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.webkit.WebView;
import android.app.Dialog;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowDialog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = ThirdPartyMirrorsTest.CatalogText.class)
public class ThirdPartyMirrorsTest {
    @Implements(value = Catalog.class, isInAndroidSdk = false)
    public static class CatalogText {
        static String reply;
        static final List<String> requests = Collections.synchronizedList(new ArrayList<>());

        @Implementation protected static String text(String url, int limit) throws IOException {
            requests.add(url);
            if (reply == null) throw new IOException("离线");
            return reply;
        }
    }

    @Before public void setUp() { CatalogText.reply = null; CatalogText.requests.clear(); }

    private JSONObject response(String id) throws Exception {
        String sha1 = id.equals(Catalog.SMART_SWITCH) ? "9CA5170F381919DFE0446FCDAB18B19A143B3163" :
                id.equals(Catalog.WEAR) ? "9CA5170F381919DFE0446FCDAB18B19A143B3163" :
                        "9741A0F330DC2E8619B76A2597F308C37DBE30A2";
        JSONObject file = new JSONObject()
                .put("signature", new JSONObject().put("sha1", sha1))
                .put("malware", new JSONObject().put("rank", "TRUSTED"))
                .put("hardware", new JSONObject().put("sdk", 29).put("cpus", new JSONArray()))
                .put("path", "https://pool.apk.aptoide.com/source/" + id + ".apk")
                .put("md5sum", "0123456789abcdef0123456789abcdef")
                .put("vername", "1.2.3")
                .put("vercode", "1203")
                .put("filesize", "3072");
        JSONObject app = new JSONObject().put("package", id).put("file", file).put("pay", JSONObject.NULL);
        if (Catalog.SMART_SWITCH.equals(id)) app.put("store", new JSONObject().put("name", "appupdater"));
        return new JSONObject().put("info", new JSONObject().put("status", "OK"))
                .put("nodes", new JSONObject().put("meta", new JSONObject()
                        .put("info", new JSONObject().put("status", "OK")).put("data", app)));
    }

    @Test public void aptoideUsesOnlyTheExpectedPackagesAndSamsungChannels() throws Exception {
        for (String id : new String[]{Catalog.HEALTH, Catalog.WEAR, Catalog.MONITOR, Catalog.SMART_SWITCH}) {
            CatalogText.reply = response(id).toString();
            Catalog.Release release = Catalog.check(RuntimeEnvironment.getApplication(), id, "", Catalog.Store.APTOIDE, -1);
            assertEquals(Catalog.Store.APTOIDE, release.store);
            assertEquals(Catalog.Store.APTOIDE.page(id), CatalogText.requests.get(CatalogText.requests.size() - 1));
            assertEquals(1203, release.code);
            assertEquals(3072, release.size);
            assertEquals("1.2.3", release.name);
            assertTrue(release.mirrorFile());
            assertFalse(release.storeFileFor(id));
        }
        assertTrue(CatalogText.requests.get(CatalogText.requests.size() - 1).contains("store_name=appupdater"));
        assertThrows(IOException.class, () -> Catalog.check(RuntimeEnvironment.getApplication(), Catalog.HEALTH_SERVICE, "", Catalog.Store.APTOIDE, -1));
    }

    @Test public void aptoideRejectsPublisherFileAndDeviceMismatches() throws Exception {
        CatalogText.reply = response(Catalog.HEALTH).toString();
        JSONObject root = new JSONObject(CatalogText.reply);
        JSONObject data = root.getJSONObject("nodes").getJSONObject("meta").getJSONObject("data");
        JSONObject file = data.getJSONObject("file");

        file.getJSONObject("signature").put("sha1", "0000000000000000000000000000000000000000");
        CatalogText.reply = root.toString();
        assertThrows(IOException.class, () -> AptoideStore.lookup(Catalog.HEALTH));

        file.getJSONObject("signature").put("sha1", "9741A0F330DC2E8619B76A2597F308C37DBE30A2");
        file.put("path", "https://example.org/app.apk");
        CatalogText.reply = root.toString();
        assertThrows(IOException.class, () -> AptoideStore.lookup(Catalog.HEALTH));

        file.put("path", "https://pool.apk.aptoide.com/source/app.apkm");
        file.put("splits", new JSONArray().put("config.arm64_v8a.apk"));
        CatalogText.reply = root.toString();
        assertThrows(IOException.class, () -> AptoideStore.lookup(Catalog.HEALTH));

        file.remove("splits");
        file.getJSONObject("hardware").put("sdk", 36);
        CatalogText.reply = root.toString();
        assertThrows(IOException.class, () -> AptoideStore.lookup(Catalog.HEALTH));
    }

    @Test public void aptoideFallbackIsExplicitAndLimitedToVerifiedPackages() {
        assertFalse(Catalog.Store.alternatives(Catalog.HEALTH, Catalog.Store.GALAXY, false).contains(Catalog.Store.APTOIDE));
        assertTrue(Catalog.Store.alternatives(Catalog.HEALTH, Catalog.Store.GALAXY, true).contains(Catalog.Store.APTOIDE));
        assertFalse(Catalog.Store.alternatives(Catalog.OS, Catalog.Store.GALAXY, true).contains(Catalog.Store.APTOIDE));
        assertFalse(AptoideStore.supports(Catalog.HEALTH_SERVICE));
        assertFalse(AptoideStore.allowed("https://pool.apk.aptoide.com.example.org/source/app.apk"));
    }

    @Test public void apkMirrorConfinementAndSingleApkChecksRejectArchivesAndLookalikeHosts() {
        assertTrue(ApkMirror.allowed("https://www.apkmirror.com/download/example.apk"));
        assertTrue(ApkMirror.allowed("https://download.apkmirror.com/path/example.apk"));
        assertFalse(ApkMirror.allowed("http://www.apkmirror.com/file.apk"));
        assertFalse(ApkMirror.allowed("https://apkmirror.com.example.org/file.apk"));
        assertFalse(ApkMirror.allowed("https://example.org@apkmirror.com/file.apk"));

        String url = "https://download.apkmirror.com/files/123/app.apk";
        assertTrue(ApkMirror.singleApk(url, "attachment; filename=app.apk", "application/octet-stream"));
        assertTrue(ApkMirror.singleApk("https://www.apkmirror.com/download/123", "attachment; filename=app.apk", ""));
        assertFalse(ApkMirror.singleApk(url.replace("app.apk", "app.apkm"), "attachment; filename=app.apkm", ""));
        assertFalse(ApkMirror.singleApk(url.replace("app.apk", "app.xapk"), "attachment; filename=app.xapk", "application/octet-stream"));
        assertFalse(ApkMirror.singleApk(url.replace("app.apk", "app.zip"), "attachment; filename=app.apk", "application/zip"));
        assertFalse(ApkMirror.singleApk("https://example.org/files/app.apk", "attachment; filename=app.apk", ""));

        assertEquals("", Catalog.pin(Catalog.HEALTH_SERVICE));
        assertEquals(Catalog.HEALTH_SERVICE_CERT, Catalog.mirrorPin(Catalog.HEALTH_SERVICE));
        assertTrue(Catalog.Store.APKMIRROR.page(Catalog.HEALTH).contains("s-health"));
        assertThrows(IllegalArgumentException.class, () -> Catalog.Store.APKMIRROR.page("com.unrelated.app"));
        assertThrows(IOException.class, () -> Catalog.Release.fromApkMirror(Catalog.WEAR,
                "https://example.org/file.apk", 1024));
    }

    @Test public void apkMirrorPickerIsShownInsideTheApp() {
        android.content.pm.PackageInfo health = new android.content.pm.PackageInfo();
        health.packageName = Catalog.HEALTH;
        health.versionName = "7.1";
        health.setLongVersionCode(701);
        health.applicationInfo = new android.content.pm.ApplicationInfo();
        health.applicationInfo.packageName = Catalog.HEALTH;
        health.applicationInfo.nonLocalizedLabel = "三星健康";
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(health);

        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        try {
            click(activity.getWindow().getDecorView(), "三星健康");
            click(latestDialog().getWindow().getDecorView(), "在 APKMirror 选包");
            Dialog mirrorDialog = latestDialog();
            assertNotNull(find(mirrorDialog.getWindow().getDecorView(), "APKMirror · 三星健康"));
            WebView browser = webView(mirrorDialog.getWindow().getDecorView());
            assertNotNull(browser);
            assertEquals(Catalog.Store.APKMIRROR.page(Catalog.HEALTH), browser.getUrl());
            click(mirrorDialog.getWindow().getDecorView(), "关闭");
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(mirrorDialog.isShowing());
        } finally {
            activity.finish();
        }
    }

    private static Dialog latestDialog() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static void click(View parent, String text) {
        View target = find(parent, text);
        assertNotNull(text, target);
        while (!target.isClickable()) target = (View) target.getParent();
        assertTrue(target.performClick());
    }

    private static View find(View parent, String text) {
        if ((parent instanceof TextView && text.contentEquals(((TextView) parent).getText()))
                || text.equals(parent.getContentDescription())) return parent;
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static WebView webView(View parent) {
        if (parent instanceof WebView) return (WebView) parent;
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView result = webView(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }
}
