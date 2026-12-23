package cn.watchcompanion.toolbox;

import android.net.Uri;
import org.robolectric.RuntimeEnvironment;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class CatalogSourcesTest {
    private static final String HEALTH = Catalog.HEALTH;
    private static final String PLUGIN = "com.samsung.wearable.watch7plugin";
    private static final String FULL = "https://cdn.example.org/full.apk";

    @Implements(value = Catalog.class, isInAndroidSdk = false)
    public static class Http {
        static final Map<String,String> replies = new HashMap<>();
        static final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        static final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        static final List<String> urls = Collections.synchronizedList(new ArrayList<>());
        static void reset() {
            replies.clear(); requests.clear(); bodies.clear(); urls.clear();
            GalaxyStore.clearEndpointCache();
        }

        @Implementation protected static String text(String url, int limit) throws IOException {
            return reply(url, "");
        }
        @Implementation protected static String post(String url, String type, String body, int limit) throws IOException {
            String operation = Uri.parse(url).getQueryParameter("reqId");
            if (operation != null) {
                assertTrue("Unexpected Galaxy endpoint: " + url, url.contains("/ods.as?"));
                assertTrue(body.contains("id=\"" + operation + "\""));
                assertEquals("text/plain", type);
                urls.add(url);
                if ("2311".equals(operation) && !body.contains("name=\"versionCode\"") && replies.containsKey("2311:stateless")) {
                    return reply("2311:stateless", body);
                }
                return reply(operation, body);
            }
            assertEquals(TencentStore.DETAIL, url); assertEquals("application/json", type);
            urls.add(url);
            return reply(url, body);
        }
        private static String reply(String key, String body) throws IOException {
            requests.add(key); bodies.add(body);
            if (!replies.containsKey(key)) throw new AssertionError("Unexpected store request " + key);
            String response = replies.get(key);
            if (response == null) throw new IOException("Store offline");
            return response;
        }
    }

    @Before public void reset() { Http.reset(); GooglePlayDownloadsTest.Play.reset(); }

    private String listing(Catalog.Store store, String id) {
        return "<meta content='App' property='og:title'><meta property='og:url' content='" + store.page(id) + "'>";
    }
    private String fields(String... pairs) {
        StringBuilder xml = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) xml.append("<value name=\"").append(pairs[i]).append("\">").append(pairs[i+1]).append("</value>");
        return xml.toString();
    }
    private String response(String op, String row) {
        return "<SamsungProtocol><response id='" + op + "' returnCode='0'><list>" + row + "</list></response></SamsungProtocol>";
    }
    private void product(String price, boolean partner) {
        String identity = fields("GUID", HEALTH, "productID", "00251");
        Http.replies.put("2040", response("2040", identity + fields("linkProductYn", partner ? "1" : "0")));
        Http.replies.put("2290", response("2290", identity + fields("price", price, "version", "3.1", "versionCode", "31")));
    }
    private JSONObject tencent() throws Exception {
        JSONObject apk = new JSONObject().put("package_name", HEALTH).put("version_name", "5.7").put("version_code", "9007199254740993")
                .put("size_byte", 15000).put("apk_md5", "0123456789abcdef0123456789abcdef").put("url", "http://cdn.example.org/full.apk");
        JSONObject record = new JSONObject().put("app_info", new JSONObject().put("package_name", HEALTH).put("online_status", 1)).put("apk_all_data", apk);
        return new JSONObject().put("ret", 0).put("app_detail_records", new JSONObject().put(HEALTH, record));
    }

    @Test public void tencentUsesExactPackageActualCodeSizeAndChecksum() throws Exception {
        Http.replies.put(TencentStore.DETAIL, tencent().toString());
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.TENCENT, 25);
        assertEquals(HEALTH, new JSONObject(Http.bodies.get(0)).getString("packagename"));
        assertEquals(9007199254740993L, result.code); assertEquals(15000, result.size);
        assertEquals("5.7", result.name); assertEquals(FULL, result.download().url);
        assertEquals("0123456789ABCDEF0123456789ABCDEF", result.hash);
    }
    @Test public void tencentRejectsConflictingIdentityAndBadDigest() throws Exception {
        JSONObject record = tencent(); JSONObject apk = record.getJSONObject("app_detail_records").getJSONObject(HEALTH).getJSONObject("apk_all_data");
        apk.put("package_name", PLUGIN); Http.replies.put(TencentStore.DETAIL, record.toString());
        assertThrows(IOException.class, () -> Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.TENCENT, -1));
        apk.put("package_name", HEALTH).put("sha256", "invalid"); Http.replies.put(TencentStore.DETAIL, record.toString());
        assertThrows(IOException.class, () -> Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.TENCENT, -1));
        assertEquals(2, Http.requests.size());
    }
    @Test public void galaxyCheckDoesNotAcquireUntilDownloadAndUsesInstalledCode() throws Exception {
        product("0", false);
        Http.replies.put("2311", response("2311", fields("GUID", HEALTH, "downLoadURI", FULL, "contentsSize", "2500")));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, 27);
        assertEquals(2, Http.requests.size()); assertEquals(31, result.code); assertEquals("3.1", result.name);
        Catalog.Release file = result.download(); assertEquals(FULL, file.url); assertEquals(2500, file.size);
        assertTrue(file.storeFileFor(HEALTH)); assertFalse(file.storeFileFor(Catalog.HEALTH_SERVICE));
        assertTrue(Http.bodies.get(2).contains("name=\"versionCode\">27</param>"));
        assertTrue(Http.bodies.get(2).contains("deviceModel=\"" + GalaxyStore.PRESET_MODEL + "\""));
        assertTrue(Http.bodies.get(2).contains("deviceMakerName=\"samsung\""));
        assertTrue(Http.bodies.get(2).contains("deviceMakerType=\"0\""));
        assertTrue(Http.bodies.get(2).contains("oneUiVersion=" + GalaxyStore.ONE_UI_VERSION));
        String savedId = RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0).getString(GalaxyStore.PREF_INSTANCE_ID, "");
        assertFalse(savedId.isEmpty());
        assertTrue(Http.bodies.get(0).contains("sessionId=\"" + savedId + "\""));
        assertTrue(Http.bodies.get(2).contains("sessionId=\"" + savedId + "\""));
    }
    @Test public void galaxySpoofsNonSamsungDeviceAndPreservesSamsungModel() {
        assertFalse(GalaxyStore.isSamsungDevice("Xiaomi", "Redmi"));
        assertTrue(GalaxyStore.isSamsungDevice("samsung", "samsung"));
        assertTrue(GalaxyStore.isSamsungDevice("Other", "Samsung"));
        assertEquals(GalaxyStore.PRESET_MODEL, GalaxyStore.requestModel("Xiaomi", "Redmi", "24031PN0DC"));
        assertEquals("SM-S9380", GalaxyStore.requestModel("samsung", "samsung", "SM-S9380"));
        assertEquals(GalaxyStore.PRESET_MODEL, GalaxyStore.requestModel("samsung", "samsung", "  "));
        assertEquals("arm64-v8a", GalaxyStore.requestAbi64(new String[0]));
        assertEquals("arm64-v8a:x86_64", GalaxyStore.requestAbi64(new String[]{"arm64-v8a", "x86_64"}));
    }
    @Test public void galaxyFallsBackToStateless2311WhenFreeOrderRejectsPreloadedApp() throws Exception {
        product("0", false);
        Http.replies.put("3010", "<SamsungProtocol><response id='3010' returnCode='4002'><errorInfo><errorString errorCode='4002'>preloaded</errorString></errorInfo></response></SamsungProtocol>");
        Http.replies.put("2311:stateless", response("2311", fields("GUID", HEALTH, "downLoadURI", FULL, "contentsSize", "3200")));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        Catalog.Release file = result.download();
        assertEquals(FULL, file.url);
        assertEquals(3200, file.size);
        assertEquals("3010", Http.requests.get(3));
        assertEquals("2311:stateless", Http.requests.get(4));
        assertFalse(Http.bodies.get(4).contains("versionCode"));
    }
    @Test public void galaxyFallsBackToChinaMirrorWhenNativeAndStatelessFail() throws Exception {
        product("0", false);
        Http.replies.put("3010", "<SamsungProtocol><response id='3010' returnCode='4002'/></SamsungProtocol>");
        Http.replies.put("2311:stateless", "<SamsungProtocol><response id='2311' returnCode='4002'/></SamsungProtocol>");
        Http.replies.put("2801", response("2801", fields("GUID", HEALTH, "downLoadURI", "http://cdn.example.org/full.apk", "contentsSize", "4100")));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        Catalog.Release file = result.download();
        assertEquals(FULL, file.url);
        assertEquals(4100, file.size);
        assertEquals("2801", Http.requests.get(Http.requests.size() - 1));
        assertFalse(Http.requests.contains("3013"));
    }
    @Test public void galaxyFallsBackToStateless2311WhenInstalled2311ReturnsPatch() throws Exception {
        product("0", false);
        Http.replies.put("2311", response("2311", fields("GUID", HEALTH, "downLoadURI", "https://cdn.example.org/delta.patch")));
        Http.replies.put("2311:stateless", response("2311", fields("GUID", HEALTH, "downLoadURI", FULL, "contentsSize", "5100")));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, 27);
        Catalog.Release file = result.download();
        assertEquals(FULL, file.url);
        assertEquals(5100, file.size);
        assertEquals("2311", Http.requests.get(2));
        assertEquals("2311:stateless", Http.requests.get(3));
    }
    @Test public void galaxyGlobalDiscoversAndCachesOdcEndpointWhileWearOsStaysChina() throws Exception {
        android.content.Context context = RuntimeEnvironment.getApplication();
        GalaxyStore.Region.save(context, GalaxyStore.Region.GLOBAL);
        product("0", false);
        Http.replies.put("2300", response("2300", fields("countryURL", "http://eu-odc.samsungapps.com/ods.as", "MCC", "310", "countryCode", "USA")));
        Catalog.Release first = Catalog.check(context, HEALTH, "", Catalog.Store.GALAXY, 27);
        assertEquals(31, first.code);
        assertEquals("2300", Http.requests.get(0));
        assertTrue(Http.urls.get(0).startsWith(GalaxyStore.GLOBAL_HUB + "?"));
        assertTrue(Http.urls.get(1).startsWith("https://eu-odc.samsungapps.com/ods.as?"));
        assertTrue(Http.bodies.get(1).contains("lang=\"en_US\""));
        assertTrue(Http.bodies.get(1).contains("mcc=\"310\""));
        assertTrue(Http.bodies.get(1).contains("csc=\"XAA\""));

        // Second check reuses cached endpoint without another 2300 discovery call.
        Http.requests.clear(); Http.bodies.clear(); Http.urls.clear();
        GalaxyStore.clearEndpointCache();
        Catalog.check(context, HEALTH, "", Catalog.Store.GALAXY, 27);
        assertFalse(Http.requests.contains("2300"));
        assertTrue(Http.urls.get(0).startsWith("https://eu-odc.samsungapps.com/ods.as?"));

        // China Wear OS package always queries the China endpoint even in Global mode.
        Http.requests.clear(); Http.bodies.clear(); Http.urls.clear();
        String osId = fields("GUID", Catalog.OS, "productID", "00999");
        Http.replies.put("2040", response("2040", osId));
        Http.replies.put("2290", response("2290", osId + fields("price", "0", "version", "2.0", "versionCode", "20")));
        Catalog.check(context, Catalog.OS, "", Catalog.Store.GALAXY, -1);
        assertTrue(Http.urls.get(0).startsWith(GalaxyStore.ODS + "?"));
        assertTrue(Http.bodies.get(0).contains("lang=\"zh_CN\""));
        assertTrue(Http.bodies.get(0).contains("csc=\"CHC\""));
    }
    @Test public void galaxyBatchUpdateCheckQueries2389AndDownloadsDirectly() throws Exception {
        android.content.Context context = RuntimeEnvironment.getApplication();
        Map<String, Long> installed = new LinkedHashMap<>();
        installed.put(HEALTH, 30L);
        installed.put(Catalog.WEAR, 10L);
        String updateRow = fields("GUID", HEALTH, "productID", "00251", "version", "4.0", "versionCode", "40", "contentsSize", "6200");
        String sameRow = fields("GUID", Catalog.WEAR, "productID", "00252", "version", "1.0", "versionCode", "10");
        Http.replies.put("2389", "<SamsungProtocol><response id='2389' returnCode='0'><list>" + updateRow + "</list><list>" + sameRow + "</list></response></SamsungProtocol>");
        Http.replies.put("2311", response("2311", fields("GUID", HEALTH, "downLoadURI", FULL, "contentsSize", "6200")));

        Map<String, Catalog.Release> found = Catalog.checkGalaxyBatch(context, installed);
        assertEquals(1, found.size());
        assertTrue(found.containsKey(HEALTH));
        assertEquals("2389", Http.requests.get(0));
        assertTrue(Http.bodies.get(0).contains(HEALTH + "@@30@1@N||" + Catalog.WEAR + "@@10@1@N"));

        Catalog.Release file = found.get(HEALTH).download();
        assertEquals(FULL, file.url);
        assertEquals(6200, file.size);
        assertTrue(file.storeFileFor(HEALTH));
        assertEquals(2, Http.requests.size());
        assertEquals("2311", Http.requests.get(1));
    }
    @Test public void galaxyFirstInstallChecksFreeOfferAgainBeforeRequestingFile() throws Exception {
        product("0.00", false); Http.replies.put("3010", response("3010", fields("downLoadURI", FULL)));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        assertEquals(2, Http.requests.size()); assertEquals(FULL, result.download().url);
        assertEquals("2290", Http.requests.get(2)); assertEquals("3010", Http.requests.get(3));
        product("12.00", false);
        assertThrows(IOException.class, result::download);
        Catalog.Release paid = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        assertTrue(paid.listingOnly); assertThrows(IOException.class, paid::download);
    }
    @Test public void galaxyPartnerDownloadRequiresOrderSuccess() throws Exception {
        product("0", true); Http.replies.put("2801", response("2801", fields("downLoadURI", FULL)));
        Http.replies.put("3013", "<response id='3013' returnCode='1'/>");
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        assertThrows(IOException.class, result::download);
        Http.replies.put("3013", response("3013", "")); assertEquals(FULL, result.download().url);
    }
    @Test public void galaxyRejectsOtherPackagesPatchesAndChangedVersions() throws Exception {
        product("0", false); Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, 5);
        for (String row : new String[]{fields("GUID", HEALTH, "packageName", PLUGIN, "downLoadURI", FULL),
                fields("downLoadURI", "https://cdn.example.org/a.patch"), fields("downLoadURI", FULL, "splitName", "config.arm64_v8a"),
                fields("GUID", HEALTH, "downLoadURI", FULL, "versionCode", "35")}) {
            Http.replies.put("2311", response("2311", row)); assertThrows(IOException.class, result::download);
        }
    }
    @Test public void galaxyUsesPublicPageWhenDeviceIsFiltered() throws Exception {
        Http.replies.put("2040", response("2040", fields("GUID", HEALTH, "productID", "1", "installable", "Y", "installableYN", "N")));
        Http.replies.put(Catalog.Store.GALAXY.page(HEALTH), listing(Catalog.Store.GALAXY, HEALTH));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, 28);
        assertTrue(result.listingOnly); assertEquals("", result.name); assertEquals(2, Http.requests.size());
    }
    @Test public void galaxyFallsBackToDirect2290DetailWhen2040SearchOmitsPackageName() throws Exception {
        // Samsung Galaxy Store 2040 search returns unrelated items when queried by package name
        // for apps such as Samsung Health / Health Service / Samsung Pay Watch.
        Http.replies.put("2040", response("2040", fields("GUID", "com.unrelated.app", "productID", "99999")));
        Http.replies.put("2290", response("2290", fields("GUID", HEALTH, "productID", "000006970148",
                "version", "7.1.4.004", "versionCode", "7014004", "sellingPrice", "0.00",
                "installableYN", "Y", "linkProductYn", "0", "realContentsSize", "402934334")));
        Http.replies.put("3010", "<SamsungProtocol><response id='3010' returnCode='1'><errorInfo><errorString errorCode='9906'>mnc</errorString></errorInfo></response></SamsungProtocol>");
        Http.replies.put("2311:stateless", response("2311", fields("GUID", HEALTH, "productID", "000006970148",
                "version", "7.1.4.004", "versionCode", "7014004", "downLoadURI", FULL, "contentsSize", "402934334")));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        assertFalse(result.listingOnly);
        assertEquals("7.1.4.004", result.name);
        assertEquals(7014004L, result.code);
        assertEquals(402934334L, result.size);
        Catalog.Release file = result.download();
        assertEquals(FULL, file.url);
        assertTrue(file.storeFileFor(HEALTH));
    }
    @Test public void wearableRefreshesPublisherCdnLinkOnlyWhenRequested() throws Exception {
        String address = "https://aka-dn.gw.samsungapps.com/path/User_GalaxyWearable_2.2.72_release.apk?token=";
        Http.replies.put(GalaxyStore.WEAR_PAGE, "<a href='" + address + "old'>Download</a>");
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), Catalog.WEAR, "", Catalog.Store.GALAXY, -1);
        assertEquals("2.2.72", result.name); assertEquals(1, Http.requests.size());
        Http.replies.put(GalaxyStore.WEAR_PAGE, "<a href='" + address + "fresh'>Download</a>");
        assertEquals(address + "fresh", result.download().url);
        Http.replies.put(GalaxyStore.WEAR_PAGE, "<a href='" + address.replace("2.2.72", "2.3.01") + "new'>Download</a>");
        assertThrows(IOException.class, result::download);
    }
    @Test public void galaxyFindsCompleteFileWhenFreeOrderHasNoUrl() throws Exception {
        product("0", false);
        Http.replies.put("3010", response("3010", ""));
        Http.replies.put("2311", response("2311", fields("GUID", HEALTH, "downLoadURI", FULL)));
        Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), HEALTH, "", Catalog.Store.GALAXY, -1);
        assertEquals(FULL, result.download().url);
        assertFalse(Http.bodies.get(Http.bodies.size() - 1).contains("versionCode"));
    }
    @Test public void knownCatalogueVersionMustMatchTheReplacementFile() throws Exception {
        product("0",false); Http.replies.put("2290",response("2290",fields("GUID",HEALTH,"productID","00251","version","3.1","versionCode","31","installableYN","N")));
        JSONObject record=tencent(); Http.replies.put(TencentStore.DETAIL,record.toString());
        Catalog.Release preferred=Catalog.checkPreferred(RuntimeEnvironment.getApplication(),HEALTH,"",Catalog.Store.GALAXY,-1);
        assertTrue(preferred.listingOnly); assertEquals(Catalog.Store.GALAXY,preferred.store);
        record.getJSONObject("app_detail_records").getJSONObject(HEALTH).getJSONObject("apk_all_data").put("version_name","3.1").put("version_code",31);
        Http.replies.put(TencentStore.DETAIL,record.toString());
        Catalog.Release alternate=Catalog.checkPreferred(RuntimeEnvironment.getApplication(),HEALTH,"",Catalog.Store.GALAXY,-1);
        assertEquals(Catalog.Store.TENCENT,alternate.store); assertEquals(FULL,alternate.download().url);
    }
    @Test public void aptoideFallbackIsOffByDefaultAndOnlyTriedAfterPrimaryStores() throws Exception {
        Http.replies.put("2040", null);
        Http.replies.put(Catalog.Store.GALAXY.page(HEALTH), null);
        Http.replies.put(TencentStore.DETAIL, null);
        Http.replies.put(Catalog.Store.TENCENT.page(HEALTH), null);
        GooglePlayDownloadsTest.Play.available.remove(HEALTH);

        assertThrows(IOException.class, () -> Catalog.checkPreferred(RuntimeEnvironment.getApplication(), HEALTH, "",
                Catalog.Store.GALAXY, -1));
        assertFalse(Http.requests.contains(Catalog.Store.APTOIDE.page(HEALTH)));

        RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0).edit()
                .putBoolean(AptoideStore.AUTO, true).commit();
        Http.replies.put(Catalog.Store.APTOIDE.page(HEALTH), null);
        assertThrows(IOException.class, () -> Catalog.checkPreferred(RuntimeEnvironment.getApplication(), HEALTH, "",
                Catalog.Store.GALAXY, -1));
        assertTrue(Http.requests.contains(Catalog.Store.APTOIDE.page(HEALTH)));
        assertEquals(Catalog.HEALTH, GooglePlayDownloadsTest.Play.checks.get(GooglePlayDownloadsTest.Play.checks.size() - 1));
    }
    @Test public void publicGalaxyPageAcceptsOnlyAnOfficialFileOfTheSelectedProduct() throws Exception {
        String page = Catalog.Store.GALAXY.page(HEALTH);
        String cdn = "https://cdn.samsungapps.com/full.apk";
        String schema = new JSONObject().put("@type", "SoftwareApplication").put("url", page)
                .put("softwareVersion", "3.1").put("downloadUrl", cdn).toString().replace("\\/", "/");
        String html = listing(Catalog.Store.GALAXY, HEALTH) + "<script type='application/ld+json'>" + schema + "</script>";
        assertEquals(cdn, StoreListing.parse(HEALTH, html).download().url);
        assertTrue(StoreListing.parse(HEALTH, html.replace(cdn, FULL)).listingOnly);
        assertThrows(IOException.class, () -> StoreListing.parse(Catalog.WEAR, html));
    }
    @Test public void publicGalaxyPageAcceptsInternationalAndAppQueryUrls() throws Exception {
        String id = Catalog.MONITOR;
        String intlHtml = "<link rel='canonical' href='https://galaxystore.samsung.com/detail/" + id + "'>"
                + "<meta property='og:title' content='Samsung Health Monitor'>"
                + "<meta property='og:url' content='https://galaxystore.samsung.com/detail/" + id + "'>";
        Catalog.Release intl = StoreListing.parse(id, intlHtml);
        assertTrue(intl.listingOnly);

        String queryHtml = "<link rel='canonical' href='https://apps.samsung.com/appquery/appDetail.as?appId=" + id + "&cId=000007000001'>"
                + "<meta property='og:title' content='Samsung Health Monitor'>"
                + "<meta property='og:url' content='https://apps.samsung.com/appquery/appDetail.as?appId=" + id + "'>";
        Catalog.Release query = StoreListing.parse(id, queryHtml);
        assertTrue(query.listingOnly);

        assertThrows(IOException.class, () -> StoreListing.parse(Catalog.WEAR, intlHtml));
        assertThrows(IOException.class, () -> StoreListing.parse(Catalog.WEAR, queryHtml));
        assertThrows(IOException.class, () -> StoreListing.parse(id,
                "<meta property='og:title' content='Fake'><meta property='og:url' content='https://evil.example.com/detail/" + id + "'>"));
    }
    @Test public void pluginOverrideTakesPrecedenceForAllStores() throws Exception {
        String url = "https://example.org/latest.json";
        Http.replies.put(url, new JSONObject().put("packageName", PLUGIN).put("versionName", "2").put("versionCode", 45)
                .put("sha256", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").put("apkUrl", FULL).toString());
        for (Catalog.Store store : Catalog.Store.values()) {
            Catalog.Release result = Catalog.check(RuntimeEnvironment.getApplication(), PLUGIN, url, store, 10);
            assertEquals(FULL, result.url); assertFalse(result.listingOnly); assertFalse(result.storeFileFor(PLUGIN)); assertEquals(45, result.code);
        }
        assertEquals(Catalog.Store.values().length, Http.requests.size()); assertEquals(Catalog.Store.GALAXY, Catalog.Store.saved("old-or-unknown"));
        assertThrows(IOException.class, () -> Catalog.check(RuntimeEnvironment.getApplication(), "com.unrelated.app", url, Catalog.Store.PLAY, 10));
    }
}
