package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageInstaller;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import com.android.apksig.ApkVerifier;
import com.aurora.gplayapi.model.App;
import com.aurora.gplayapi.model.Delivery;
import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.HttpsURLConnection;
import kotlinx.serialization.json.Json;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowSigningInfo;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, instrumentedPackages="cn.watchcompanion.toolbox", shadows={GooglePlayDownloadsTest.Play.class,GooglePlayDownloadsTest.Cdn.class,GooglePlayDownloadsTest.Archive.class})
public class GooglePlayDownloadsTest {
    static final String ID = Catalog.HEALTH_SERVICE;
    static final String CDN = "https://play.googleapis.com/download/";
    @Implements(value=GooglePlayStore.class, isInAndroidSdk=false)
    public static class Play {
        static final Set<String> available = ConcurrentHashMap.newKeySet();
        static final List<String> checks = Collections.synchronizedList(new ArrayList<>());
        static String returnedId, delivery; static boolean free; static int downloads;
        static void reset() { available.clear(); checks.clear(); returnedId=null; delivery=null; free=true; downloads=0; }
        @Implementation protected static App details(Context context, String id) throws Exception {
            checks.add(id); if (!available.contains(id)) throw new IOException("未收录此包名");
            JSONObject app = new JSONObject().put("packageName", returnedId == null ? id : returnedId).put("isFree",free)
                    .put("versionName","2.0").put("versionCode",20).put("offerType",1);
            return Json.Default.decodeFromString(App.Companion.serializer(), app.toString());
        }
        @Implementation protected static Delivery files(Context context, String id, long code, int offer) throws IOException {
            assertTrue(available.contains(id)); assertEquals(20,code); assertEquals(1,offer); downloads++;
            if (delivery == null) throw new IOException("Google Play 暂未提供安装文件");
            return Json.Default.decodeFromString(Delivery.Companion.serializer(), delivery);
        }
    }
    @Implements(value=PlayFiles.class, isInAndroidSdk=false)
    public static class Cdn {
        static final Map<String,byte[]> files = new HashMap<>();
        @Implementation protected HttpsURLConnection open(PlayFiles.Part part) throws IOException {
            byte[] data = files.get(part.name); if (data == null) throw new IOException("missing split");
            return new HttpsURLConnection(new URL(CDN + part.name)) {
                public InputStream getInputStream() { return new ByteArrayInputStream(data); }
                public void disconnect() {} public void connect() {} public boolean usingProxy() { return false; }
                public String getCipherSuite() { return ""; }
                public Certificate[] getLocalCertificates() { return null; } public Certificate[] getServerCertificates() { return null; }
            };
        }
    }
    // Android's mmap-based signature verifier uses a DirectByteBuffer constructor unavailable on the desktop JVM.
    // Keep Android's cluster parser and use the Android build tools' verifier for each fixture APK.
    @Implements(className="android.app.ApplicationPackageManager", isInAndroidSdk=false)
    public static class Archive extends ShadowApplicationPackageManager {
        @Implementation @Override protected PackageInfo getPackageArchiveInfo(String path,int flags) {
            try {
                File original = new File(path); File[] parts = original.isDirectory() ? original.listFiles() : new File[]{original};
                if (parts == null) return null;
                File copy = Files.createTempDirectory("watch-split-fixture").toFile(); copy.deleteOnExit();
                Signature signer = null;
                for (File part : parts) {
                    File other = new File(copy,part.getName()); Files.copy(part.toPath(),other.toPath()); other.deleteOnExit();
                    ApkVerifier.Result result = new ApkVerifier.Builder(other).build().verify();
                    if (!result.isVerified() || result.getSignerCertificates().size()!=1) return null;
                    Signature cert = new Signature(result.getSignerCertificates().get(0).getEncoded());
                    if (signer != null && !signer.equals(cert)) return null;
                    signer = cert;
                }
                File archive = original.isDirectory() ? copy : new File(copy,original.getName());
                PackageInfo info = super.getPackageArchiveInfo(archive.getAbsolutePath(),flags & ~PackageManager.GET_SIGNING_CERTIFICATES);
                if (info == null) return null;
                info.signingInfo = new SigningInfo(); ShadowSigningInfo signing = Shadow.extract(info.signingInfo);
                signing.setSignatures(new Signature[]{signer}); return info;
            } catch (Exception invalid) { throw new AssertionError(invalid); }
        }
    }
    private Apps apps;
    @Before public void setup() { Play.reset(); Cdn.files.clear(); Play.available.add(ID); apps=new Apps(RuntimeEnvironment.getApplication()); }
    private Catalog.Release check() throws Exception { return Catalog.check(apps.context, ID, "", Catalog.Store.PLAY, -1); }
    private JSONObject part(String name, String type) throws Exception {
        byte[] bytes;
        try (InputStream in = getClass().getResourceAsStream("/fixture/"+name+".bin"); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            assertNotNull(in); byte[] buf = new byte[4096]; int n; while ((n = in.read(buf)) != -1) out.write(buf,0,n); bytes=out.toByteArray();
        }
        Cdn.files.put(name,bytes);
        return new JSONObject().put("type",type).put("name",name).put("url",CDN+name).put("size",bytes.length)
                .put("sha256",Catalog.hex(MessageDigest.getInstance("SHA-256").digest(bytes)));
    }
    private void delivery(long code, JSONObject... parts) throws Exception {
        JSONArray files = new JSONArray(); for(JSONObject part:parts) files.put(part);
        Play.delivery=new JSONObject().put("versionCode",code).put("files",files).toString();
    }
    @Test public void verifiesIdentityOfferVersionAndPartList() throws Exception {
        Play.returnedId=Catalog.OS; assertThrows(IOException.class,this::check); Play.returnedId=null;
        Play.free=false; assertThrows(IOException.class,this::check); Play.free=true;
        Catalog.Release result=check(); assertEquals(0,Play.downloads); assertFalse(result.listingOnly);
        JSONObject base=part("base.apk","BASE"), split=part("config.en.apk","SPLIT");
        delivery(21,base); assertThrows(IOException.class,result::download);
        delivery(20,split); assertThrows(IOException.class,result::download);
        delivery(20,base,base); assertThrows(IOException.class,result::download);
        delivery(20,base,split.put("url","https://example.org/config.apk")); assertThrows(IOException.class,result::download);
        delivery(20,base,split.put("url",CDN+"config.en.apk").put("name","../escape.apk")); assertThrows(IOException.class,result::download);
        delivery(20,base); assertTrue(result.download().storeFileFor(ID));
    }
    @Test public void installCallbackOnlyClearsItsOwnStagedDownload() throws Exception {
        delivery(20, part("config.en.apk", "SPLIT"), part("base.apk", "BASE"));
        Transfers transfers = new Transfers(apps);
        InstallResultReceiver receiver = new InstallResultReceiver();
        transfers.download(ID, check(), "Google Play", (done, total) -> {});
        Intent old = InstallResultReceiver.resultIntent(apps.context, transfers.pending(), ID, false)
                .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS);
        transfers.download(ID, check(), "Google Play", (done, total) -> {});
        File current = transfers.pending();
        receiver.onReceive(apps.context, old);
        receiver.onReceive(apps.context, new Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS));
        receiver.onReceive(apps.context, InstallResultReceiver.resultIntent(apps.context, current, Catalog.OS, false)
                .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS));
        Intent result = InstallResultReceiver.resultIntent(apps.context, current, ID, true);
        receiver.onReceive(apps.context, result.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE));
        assertEquals(current, transfers.pending());
        assertEquals(ID, apps.prefs.getString("ready.id", ""));
        receiver.onReceive(apps.context, result.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS));
        assertFalse(current.exists());
        assertNull(transfers.pending());
        transfers.download(ID, check(), "Google Play", (done, total) -> {});
        File next = transfers.pending();
        receiver.onReceive(apps.context, result);
        assertEquals(next, transfers.pending());
    }
    @Test public void completeSetSurvivesRestartAndPartialOrBadFilesLeaveItIntact() throws Exception {
        JSONObject base=part("base.apk","BASE"), split=part("config.en.apk","SPLIT"); delivery(20,split,base);
        Transfers transfers = new Transfers(apps); Catalog.Release release=check();
        transfers.download(ID,release,"Google Play",(done,total)->{});
        File staged=transfers.pending(); assertTrue(staged.isDirectory()); assertEquals(2,staged.list().length);
        PackageInfo info=apps.verify(staged,ID,null); assertEquals(20,info.getLongVersionCode()); assertArrayEquals(new String[]{"config.en"},info.splitNames);
        assertEquals(staged,new Transfers(new Apps(apps.context)).pending()); assertEquals("Google Play",apps.prefs.getString("ready.source",""));
        InstallResultReceiver.install(apps.context,staged,ID);
        List<PackageInstaller.SessionInfo> sessions = apps.pm.getPackageInstaller().getMySessions();
        assertEquals(1,sessions.size()); assertEquals(ID,sessions.get(0).getAppPackageName());
        Cdn.files.get("config.en.apk")[0]^=1;
        assertThrows(IOException.class,()->transfers.download(ID,release,"Google Play",(done,total)->{}));
        Cdn.files.remove("config.en.apk");
        assertThrows(IOException.class,()->transfers.download(ID,release,"Google Play",(done,total)->{}));
        assertEquals(staged,transfers.pending()); assertEquals(1,staged.getParentFile().list().length);
        transfers.discard(); assertNull(transfers.pending());
    }
}
