package cn.watchcompanion.toolbox;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowSigningInfo;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import javax.net.ssl.HttpsURLConnection;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, instrumentedPackages="cn.watchcompanion.toolbox", shadows={CatalogInstallTest.Store.class, CatalogInstallTest.Archive.class})
public class CatalogInstallTest {
    private static final byte[] BYTES = {1, 3, 7};
    @Implements(value=Catalog.class, isInAndroidSdk=false)
    public static class Store {
        @Implementation protected static HttpsURLConnection openRange(String url, Catalog.Store store, long start,
                                                                       java.util.Map<String, String> headers) throws IOException {
            assertEquals(0, start);
            return open(url);
        }
        @Implementation protected static String post(String url, String type, String body, int limit) throws Exception {
            assertEquals(TencentStore.DETAIL, url);
            String pkg = new JSONObject(body).getString("packagename");
            JSONObject app = new JSONObject().put("package_name", pkg);
            JSONObject apk = new JSONObject().put("package_name", pkg).put("version_name", "2").put("version_code", 2)
                    .put("sha256", Catalog.hex(MessageDigest.getInstance("SHA-256").digest(BYTES))).put("size_byte", BYTES.length)
                    .put("url", "https://cdn.example.org/" + pkg + ".apk");
            JSONObject result = new JSONObject().put("app_info", app).put("apk_all_data", apk);
            return new JSONObject().put("ret", 0).put("app_detail_records", new JSONObject().put(pkg, result)).toString();
        }
        @Implementation protected static HttpsURLConnection open(String url) throws IOException {
            assertEquals("https://cdn.example.org/" + Archive.candidate.packageName + ".apk", url);
            return new HttpsURLConnection(new URL(url)) {
                public InputStream getInputStream() { return new ByteArrayInputStream(BYTES); }
                public String getContentType() { return ApkProvider.TYPE; }
                public void disconnect() {} public void connect() {} public boolean usingProxy() { return false; }
                public String getCipherSuite() { return ""; } public Certificate[] getLocalCertificates() { return null; }
                public Certificate[] getServerCertificates() { return null; }
            };
        }
    }
    @Implements(className="android.app.ApplicationPackageManager", isInAndroidSdk=false)
    public static class Archive extends ShadowApplicationPackageManager {
        static PackageInfo candidate;
        @Implementation @Override protected PackageInfo getPackageArchiveInfo(String path, int flags) {
            assertTrue((flags & PackageManager.GET_SIGNING_CERTIFICATES) != 0); return candidate;
        }
    }
    private ShadowSigningInfo archive(String pkg, Signature signer) {
        PackageInfo p = new PackageInfo(); p.packageName = pkg; p.versionName = "2"; p.setLongVersionCode(2);
        p.applicationInfo = new ApplicationInfo(); p.applicationInfo.minSdkVersion = 28; p.signingInfo = new SigningInfo();
        ShadowSigningInfo signing = Shadow.extract(p.signingInfo); signing.setSignatures(new Signature[]{signer});
        Archive.candidate = p; return signing;
    }
    @Test public void resumedFirstInstallKeepsOnlyTheOriginalStorePackageBinding() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        Transfers transfers = new Transfers(apps);
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        String id = Catalog.HEALTH_SERVICE;
        archive(id, new Signature(new byte[]{1, 2}));
        Catalog.Release release = Catalog.check(apps.context, id, "", Catalog.Store.TENCENT, -1);
        Transfers.Progress ignore = (done, total) -> {};
        try {
            NetworkMonitor.testMeteredOverride = true;
            assertThrows(Transfers.PausedOnMeteredException.class,
                    () -> transfers.download(id, release, "test", monitor, ignore));
            NetworkMonitor.testMeteredOverride = false;
            Transfers reopened = new Transfers(new Apps(apps.context));
            reopened.resume(reopened.paused(), monitor, ignore);
            assertNull(reopened.paused());
            assertArrayEquals(BYTES, java.nio.file.Files.readAllBytes(reopened.pending().toPath()));
            assertEquals(id, apps.prefs.getString("ready.id", ""));
            assertEquals(Apps.signatures(Archive.candidate, false).iterator().next(), apps.prefs.getString("storeSigner." + id, ""));
            assertEquals(1, ApkProvider.directory(apps.context).listFiles().length);
            reopened.discard();

            // A label alone cannot qualify a custom URL as a store download.
            String other = Catalog.SMART_SWITCH;
            archive(other, new Signature(new byte[]{3, 4}));
            Catalog.Release custom = new Catalog.Release("2", "https://cdn.example.org/" + other + ".apk", "", BYTES.length, 2);
            NetworkMonitor.testMeteredOverride = true;
            assertThrows(Transfers.PausedOnMeteredException.class,
                    () -> transfers.download(other, custom, Catalog.Store.TENCENT.label, monitor, ignore));
            NetworkMonitor.testMeteredOverride = false;
            assertThrows(IOException.class, () -> transfers.resume(transfers.paused(), monitor, ignore));
            assertFalse(apps.prefs.contains("storeSigner." + other));
            assertNull(transfers.pending());
        } finally {
            NetworkMonitor.testMeteredOverride = null;
        }
    }

    @Test public void cancellingAfterVerificationKeepsTheCompletePausedFile() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        Transfers transfers = new Transfers(apps);
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        String id = Catalog.HEALTH_SERVICE;
        archive(id, new Signature(new byte[]{1, 2}));
        Catalog.Release release = Catalog.check(apps.context, id, "", Catalog.Store.TENCENT, -1);
        try {
            NetworkMonitor.testMeteredOverride = true;
            Transfers.PausedDownload empty = assertThrows(Transfers.PausedOnMeteredException.class,
                    () -> transfers.download(id, release, "test", monitor, (done, total) -> {})).paused;
            File part = new File(ApkProvider.directory(apps.context), empty.fileName);
            java.nio.file.Files.write(part.toPath(), BYTES);
            Transfers.PausedDownload complete = transfers.paused();
            assertEquals(BYTES.length, complete.done);
            NetworkMonitor.testMeteredOverride = false;
            int[] checks = {0};
            assertThrows(CancellationException.class, () -> transfers.resume(complete, monitor, (done, total) -> {
                if (++checks[0] == 2) throw new CancellationException();
            }));
            assertNull(transfers.pending());
            assertEquals(BYTES.length, transfers.paused().done);
            transfers.resume(transfers.paused(), monitor, (done, total) -> {});
            assertNull(transfers.paused());
            assertFalse(apps.prefs.contains("paused.resumeStart"));
            assertArrayEquals(BYTES, java.nio.file.Files.readAllBytes(transfers.pending().toPath()));
        } finally {
            NetworkMonitor.testMeteredOverride = null;
        }
    }

    @Test public void officialFirstDownloadBindsEachNewPackageToItsSigner() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication()); Transfers transfers = new Transfers(apps);
        File file = new File(apps.context.getCacheDir(), "import.apk");
        for (String pkg : Arrays.asList(Catalog.HEALTH_SERVICE, Catalog.MONITOR, Catalog.SMART_SWITCH, Catalog.SAMSUNG_PAY)) {
            Signature first = new Signature(pkg.getBytes("UTF-8")), second = new Signature(new byte[]{9});
            archive(pkg, first);
            assertThrows(IOException.class, () -> apps.verify(file, pkg, null));
            Catalog.Release arbitrary = new Catalog.Release("2", "https://example.org/file.apk", "", -1, 2);
            assertThrows(IOException.class, () -> apps.verify(file, pkg, arbitrary));
            Catalog.Release other = Catalog.check(RuntimeEnvironment.getApplication(), Catalog.WEAR, "", Catalog.Store.TENCENT, -1);
            assertThrows(IOException.class, () -> apps.verify(file, pkg, other));
            Catalog.Release release = Catalog.check(RuntimeEnvironment.getApplication(), pkg, "", Catalog.Store.TENCENT, -1);
            transfers.download(pkg, release, Catalog.Store.TENCENT.label, (done, total) -> {});
            assertNotNull(transfers.pending()); assertEquals(pkg, apps.prefs.getString("ready.id", ""));
            assertEquals(Apps.signatures(Archive.candidate, false).iterator().next(), apps.prefs.getString("storeSigner." + pkg, ""));
            assertEquals(pkg, new Apps(apps.context).verify(transfers.pending(), pkg, null).packageName);
            assertFalse(apps.trusted(Archive.candidate));
            ShadowSigningInfo rotated = archive(pkg, second);
            assertThrows(IOException.class, () -> apps.verify(file, pkg, release));
            rotated.setPastSigningCertificates(new Signature[]{first, second});
            assertEquals(pkg, apps.verify(file, pkg, null).packageName);
            transfers.discard();
        }
        archive(Catalog.HEALTH, new Signature(new byte[]{5}));
        Catalog.Release core = Catalog.check(RuntimeEnvironment.getApplication(), Catalog.HEALTH, "", Catalog.Store.TENCENT, -1);
        assertThrows(IOException.class, () -> apps.verify(file, Catalog.HEALTH, core));
    }

}
