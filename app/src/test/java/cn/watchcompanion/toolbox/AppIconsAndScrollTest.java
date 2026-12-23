package cn.watchcompanion.toolbox;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class AppIconsAndScrollTest {
    @Before
    public void setUp() {
        CatalogSourcesTest.Http.reset();
        GooglePlayDownloadsTest.Play.reset();
        AppIcons.clearMemoryCache();
        RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0).edit().clear().commit();
    }

    @Test
    public void normalizesAndExtractsOfficialIconUrls() throws Exception {
        assertEquals("https://img.example.com/a.png", AppIcons.normalizeHttpsUrl("http://img.example.com/a.png"));
        assertEquals("https://img.example.com/b.png", AppIcons.normalizeHttpsUrl("//img.example.com/b.png"));
        assertEquals("", AppIcons.normalizeHttpsUrl("javascript:alert(1)"));
        assertEquals("", AppIcons.normalizeHttpsUrl("https://user:pass@img.example.com/c.png"));

        String html = "<meta property=\"og:title\" content=\"Samsung Health\">"
                + "<meta property=\"og:url\" content=\"https://apps.galaxyappstore.com/detail/" + Catalog.HEALTH + "\">"
                + "<meta property=\"og:image\" content=\"http://img.samsungapps.com/icon/shealth.png\">";
        Catalog.Release listing = StoreListing.parse(Catalog.HEALTH, html);
        assertEquals("https://img.samsungapps.com/icon/shealth.png", listing.iconUrl);
        assertEquals("https://img.samsungapps.com/icon/shealth.png", AppIcons.extractListingIconUrl(html));

        JSONObject apk = new JSONObject()
                .put("package_name", Catalog.WEAR)
                .put("version_name", "2.2.60")
                .put("version_code", "2260")
                .put("size_byte", 12345)
                .put("apk_md5", "0123456789abcdef0123456789abcdef")
                .put("url", "http://cdn.example.org/wear.apk");
        JSONObject app = new JSONObject()
                .put("package_name", Catalog.WEAR)
                .put("online_status", 1)
                .put("icon_url", "http://pp.myapp.com/ma_icon/0/icon_wear/96");
        JSONObject root = new JSONObject()
                .put("ret", 0)
                .put("app_detail_records", new JSONObject().put(Catalog.WEAR, new JSONObject()
                        .put("app_info", app)
                        .put("apk_all_data", apk)));
        Catalog.Release tencent = TencentStore.parse(root, Catalog.WEAR);
        assertEquals("https://pp.myapp.com/ma_icon/0/icon_wear/96", tencent.iconUrl);
    }

    @Test
    public void bindsRealInstalledAppIconWithRoundedClipAndHairlineBorder() {
        android.app.Application app = RuntimeEnvironment.getApplication();
        ShadowApplicationPackageManager spm = (ShadowApplicationPackageManager) shadowOf(app.getPackageManager());
        PackageInfo pkg = new PackageInfo();
        pkg.packageName = Catalog.HEALTH;
        pkg.versionName = "6.28";
        pkg.setLongVersionCode(628000L);
        ApplicationInfo appInfo = new ApplicationInfo();
        appInfo.packageName = Catalog.HEALTH;
        pkg.applicationInfo = appInfo;
        spm.installPackage(pkg);
        spm.setApplicationIcon(Catalog.HEALTH, new ColorDrawable(Color.rgb(0x2E, 0x9B, 0x62)));

        FrameLayout host = new FrameLayout(app);
        AppIcons.bind(app, app.getPackageManager(), host, Catalog.HEALTH, pkg, 120, 30, Color.GRAY,
                null, new Handler(Looper.getMainLooper()));

        assertEquals(1, host.getChildCount());
        assertTrue(host.getChildAt(0) instanceof ImageView);
        assertTrue(host.getClipToOutline());
        assertNotNull(host.getForeground());
    }

    @Test
    @Config(qualifiers = "w390dp-h640dp-xxhdpi")
    public void refreshUiPreservesScrollOffsetAcrossBackToBackRenders() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            float density = activity.getResources().getDisplayMetrics().density;
            int widthPx = Math.round(390 * density);
            int heightPx = Math.round(640 * density);

            layoutContent(activity, widthPx, heightPx);
            ScrollView firstScroll = findScrollView(activity.findViewById(android.R.id.content));
            assertNotNull(firstScroll);
            assertTrue("Test screen must be scrollable",
                    firstScroll.getChildAt(0).getHeight() > firstScroll.getHeight());

            int targetOffset = Math.min(360, firstScroll.getChildAt(0).getHeight() - firstScroll.getHeight());
            assertTrue(targetOffset > 100);
            firstScroll.scrollTo(0, targetOffset);
            assertEquals(targetOffset, firstScroll.getScrollY());

            // Simulate rapid back-to-back re-renders triggered by toggling a switch on a long tab.
            activity.refreshUi();
            activity.refreshUi();

            layoutContent(activity, widthPx, heightPx);
            ScrollView restoredScroll = findScrollView(activity.findViewById(android.R.id.content));
            assertNotNull(restoredScroll);
            restoredScroll.getViewTreeObserver().dispatchOnPreDraw();
            shadowOf(Looper.getMainLooper()).idle();

            assertEquals(targetOffset, restoredScroll.getScrollY());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private static void layoutContent(MainActivity activity, int widthPx, int heightPx) {
        View content = activity.findViewById(android.R.id.content);
        content.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, widthPx, heightPx);
    }

    private static ScrollView findScrollView(View view) {
        if (view instanceof ScrollView) return (ScrollView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ScrollView found = findScrollView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
