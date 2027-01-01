package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.ColorSchemeEngine;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowSigningInfo;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox",
        shadows = {TroveFeaturesTest.RangeHttp.class, GooglePlayDownloadsTest.Play.class})
public class TroveFeaturesTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private SharedPreferences prefs;

    @Implements(value = Catalog.class, isInAndroidSdk = false)
    public static class RangeHttp extends CatalogSourcesTest.Http {
        static byte[] payload;
        static long lastRangeStart = -1L;
        static boolean flipMeteredAfterFirstRead;
        static Boolean meteredOnSecondRead;
        static IOException readFailure;
        static boolean returnWebPage;
        static boolean ignoreRange;

        static void resetRange() {
            payload = null;
            lastRangeStart = -1L;
            flipMeteredAfterFirstRead = false;
            meteredOnSecondRead = null;
            readFailure = null;
            returnWebPage = false;
            ignoreRange = false;
        }

        @Implementation
        protected static HttpsURLConnection open(String url) throws IOException {
            if (payload == null) throw new IOException("Unexpected open: " + url);
            return buildConn(url, 0L);
        }

        @Implementation
        protected static HttpsURLConnection openRange(String address, Catalog.Store mirror, long rangeStart, Map<String, String> extraHeaders) throws IOException {
            lastRangeStart = rangeStart;
            return buildConn(address, returnWebPage || ignoreRange ? 0 : rangeStart);
        }

        private static HttpsURLConnection buildConn(String address, long rangeStart) throws IOException {
            final byte[] data = payload;
            final int offset = (int) Math.max(0L, Math.min(rangeStart, data.length));
            final int status = rangeStart > 0L ? 206 : 200;
            return new HttpsURLConnection(new URL(address)) {
                @Override public int getResponseCode() { return status; }
                @Override public String getHeaderField(String name) {
                    return status == 206 && "Content-Range".equalsIgnoreCase(name)
                            ? "bytes " + offset + "-" + (data.length - 1) + "/" + data.length : null;
                }
                @Override public long getContentLengthLong() { return data.length - offset; }
                @Override public String getContentType() { return returnWebPage ? "Text/HTML; charset=UTF-8" : ApkProvider.TYPE; }
                @Override public InputStream getInputStream() {
                    return new InputStream() {
                        private int pos = offset;
                        private boolean deliveredOneChunk = false;
                        @Override public int read() {
                            return pos < data.length ? (data[pos++] & 0xFF) : -1;
                        }
                        @Override public int read(byte[] b, int off, int len) throws IOException {
                            if (pos >= data.length) return -1;
                            if (meteredOnSecondRead != null && pos > offset) {
                                NetworkMonitor.testMeteredOverride = meteredOnSecondRead;
                                if (readFailure != null) throw readFailure;
                                return -1;
                            }
                            int maxChunk = flipMeteredAfterFirstRead || meteredOnSecondRead != null ? Math.min(4, data.length - pos) : (data.length - pos);
                            int n = Math.min(len, maxChunk);
                            System.arraycopy(data, pos, b, off, n);
                            pos += n;
                            if (flipMeteredAfterFirstRead && !deliveredOneChunk) {
                                deliveredOneChunk = true;
                                NetworkMonitor.testMeteredOverride = Boolean.TRUE;
                            }
                            return n;
                        }
                    };
                }
                @Override public void disconnect() {}
                @Override public void connect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public String getCipherSuite() { return ""; }
                @Override public Certificate[] getLocalCertificates() { return null; }
                @Override public Certificate[] getServerCertificates() { return null; }
            };
        }
    }

    @Before
    public void setUp() {
        CatalogSourcesTest.Http.reset();
        GooglePlayDownloadsTest.Play.reset();
        RangeHttp.resetRange();
        NetworkMonitor.testMeteredOverride = Boolean.FALSE;
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0);
        prefs.edit().clear().commit();
    }

    @After
    public void tearDown() {
        NetworkMonitor.testMeteredOverride = null;
        RangeHttp.resetRange();
        if (controller != null) controller.pause().stop().destroy();
    }

    private void launch() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
    }

    private View root() { return activity.findViewById(android.R.id.content); }
    private View dialog() {
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull(d);
        assertTrue(d.isShowing());
        return d.getWindow().getDecorView();
    }

    private View find(View v, String label) {
        if ((v instanceof TextView && label.contentEquals(((TextView) v).getText())) || label.equals(v.getContentDescription())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private View findContains(View v, String needle) {
        if (v instanceof TextView && ((TextView) v).getText() != null && ((TextView) v).getText().toString().contains(needle)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findContains(group.getChildAt(i), needle);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void click(View parent, String label) {
        View v = find(parent, label);
        assertNotNull("Expected view: " + label, v);
        while (!v.isClickable()) v = (View) v.getParent();
        assertTrue(v.isEnabled());
        v.performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void meteredDownloadPromptsBeforeDownloadAndAllowsCancelOrConfirm() throws Exception {
        NetworkMonitor.testMeteredOverride = Boolean.TRUE;
        GooglePlayDownloadsTest.Play.available.add(Catalog.OS);
        prefs.edit().putString("catalog.store", Catalog.Store.PLAY.key).commit();
        launch();

        click(root(), "检查 · Wear OS by Google 谷歌");
        long timeout = System.nanoTime() + 5_000_000_000L;
        while (!find(root(), "检查全部更新").isEnabled() && System.nanoTime() < timeout) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }

        click(root(), "下载 · Wear OS by Google 谷歌");
        assertNotNull(find(dialog(), "移动数据下载确认"));
        assertNotNull(findContains(dialog(), "1 个应用"));
        click(dialog(), "取消");
        assertEquals(0, GooglePlayDownloadsTest.Play.downloads);

        click(root(), "下载 · Wear OS by Google 谷歌");
        click(dialog(), "继续下载");
        timeout = System.nanoTime() + 5_000_000_000L;
        while (!find(root(), "检查全部更新").isEnabled() && System.nanoTime() < timeout) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertEquals(1, GooglePlayDownloadsTest.Play.downloads);
    }

    @Test
    public void onlyUnmeteredPausesOnMeteredSwitchAndPreservesResumeData() throws Exception {
        byte[] fullBytes = "0123456789ABCDEF0123456789ABCDEF".getBytes("UTF-8");
        String sha256 = Catalog.hex(MessageDigest.getInstance("SHA-256").digest(fullBytes));
        RangeHttp.payload = fullBytes;
        RangeHttp.flipMeteredAfterFirstRead = true;

        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        NetworkMonitor.testMeteredOverride = Boolean.FALSE;
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", sha256, fullBytes.length, 200);

        try {
            transfers.download(Catalog.HEALTH, release, "测试源", monitor, (done, total) -> {});
            fail("Expected PausedOnMeteredException when network flips to metered");
        } catch (Transfers.PausedOnMeteredException expected) {
            assertNotNull(expected.paused);
            assertEquals(4L, expected.paused.done);
            assertEquals(fullBytes.length, expected.paused.size);
        }

        Transfers.PausedDownload paused = transfers.paused();
        assertNotNull(paused);
        assertEquals(4L, paused.done);

        // Still metered -> cannot resume
        assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.resume(paused, monitor, (done, total) -> {}));

        // Verify Range header is sent when resuming on unmetered network
        RangeHttp.flipMeteredAfterFirstRead = false;
        NetworkMonitor.testMeteredOverride = Boolean.FALSE;
        RangeHttp.returnWebPage = true;
        IOException page = assertThrows(IOException.class, () -> transfers.resume(paused, monitor, (done, total) -> {}));
        assertTrue(page.getMessage().contains("网页"));
        assertEquals(4L, transfers.paused().done);
        RangeHttp.returnWebPage = false;
        IOException invalid = assertThrows(IOException.class,
                () -> transfers.resume(paused, monitor, (done, total) -> {}));
        assertTrue(invalid.getMessage().contains("无法识别签名完整的安装包"));
        assertEquals(4L, RangeHttp.lastRangeStart);
        assertEquals(4L, new Transfers(apps).paused().done);
        assertNull(transfers.pending());
    }

    @Test public void badRangeBytesAreRetriedFromTheLastCheckpoint() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Transfers.Progress ignore = (done, total) -> {};
        RangeHttp.payload = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        String hash = Catalog.hex(MessageDigest.getInstance("SHA-256").digest(RangeHttp.payload));
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", hash, 8, 200);
        RangeHttp.flipMeteredAfterFirstRead = true;
        Transfers.PausedDownload paused = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)).paused;
        RangeHttp.flipMeteredAfterFirstRead = false;
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.payload[7] = 0;
        IOException invalid = assertThrows(IOException.class, () -> transfers.resume(paused, monitor, ignore));
        assertTrue(invalid.getMessage().contains("摘要不匹配"));
        File part = new File(ApkProvider.directory(apps.context), paused.fileName);
        assertArrayEquals(new byte[]{1, 2, 3, 4}, Files.readAllBytes(part.toPath()));
        RangeHttp.payload[7] = 8;
        RangeHttp.lastRangeStart = -1;
        assertThrows(IOException.class, () -> transfers.resume(transfers.paused(), monitor, ignore));
        assertEquals(4, RangeHttp.lastRangeStart);
    }

    @Test public void pausedLastRangeCanRollBackAfterReopeningTheApp() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Transfers.Progress ignore = (done, total) -> {};
        RangeHttp.payload = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        String hash = Catalog.hex(MessageDigest.getInstance("SHA-256").digest(RangeHttp.payload));
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", hash, 8, 200);
        RangeHttp.flipMeteredAfterFirstRead = true;
        Transfers.PausedDownload first = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)).paused;
        assertEquals(4, first.done);
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.payload[7] = 0;
        Transfers.PausedDownload complete = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.resume(first, monitor, ignore)).paused;
        assertEquals(8, complete.done);

        RangeHttp.flipMeteredAfterFirstRead = false;
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.lastRangeStart = -1;
        Transfers reopened = new Transfers(new Apps(apps.context));
        IOException invalid = assertThrows(IOException.class, () -> reopened.resume(reopened.paused(), monitor, ignore));
        assertTrue(invalid.getMessage().contains("摘要不匹配"));
        assertEquals(-1, RangeHttp.lastRangeStart);
        assertEquals(4, reopened.paused().done);
        RangeHttp.payload[7] = 8;
        IOException apk = assertThrows(IOException.class, () -> reopened.resume(reopened.paused(), monitor, ignore));
        assertTrue(apk.getMessage().contains("无法识别签名完整的安装包"));
        assertEquals(4, RangeHttp.lastRangeStart);
        assertNull(reopened.pending());
    }

    @Test public void failedNewDownloadAndStaleActionsCannotRemoveAnotherCheckpoint() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Transfers.Progress ignore = (done, total) -> {};
        RangeHttp.payload = new byte[8];
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", "", 8, 200);
        RangeHttp.flipMeteredAfterFirstRead = true;
        Transfers.PausedDownload first = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)).paused;
        launch();
        click(root(), "清除续传");
        NetworkMonitor.testMeteredOverride = false;
        Transfers.PausedDownload next = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.HEALTH, release, "test", monitor, ignore)).paused;
        click(dialog(), "确认清除");
        assertNotNull(transfers.paused());
        assertEquals(next.fileName, transfers.paused().fileName);
        RangeHttp.flipMeteredAfterFirstRead = false;
        NetworkMonitor.testMeteredOverride = false;
        assertThrows(IOException.class, () -> transfers.resume(first, monitor, ignore));
        assertThrows(IOException.class, () -> transfers.download(Catalog.HEALTH, release, "test", monitor, ignore));
        assertEquals(next.fileName, transfers.paused().fileName);
        assertEquals(4, transfers.paused().done);
        click(root(), "清除续传");
        click(dialog(), "确认清除");
        assertNull(transfers.paused());
        assertEquals(0, ApkProvider.directory(apps.context).listFiles().length);
    }

    @Test public void ignoredRangePreservesCheckpointUntilReplacementIsVerified() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Transfers.Progress ignore = (done, total) -> {};
        byte[] original = {1, 2, 3, 4, 5, 6, 7, 8};
        String hash = Catalog.hex(MessageDigest.getInstance("SHA-256").digest(original));
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", hash, original.length, 200);
        RangeHttp.payload = original;
        RangeHttp.flipMeteredAfterFirstRead = true;
        assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore));
        prefs.edit().putLong("paused.size", -1L).commit();
        Transfers.PausedDownload paused = transfers.paused();
        assertEquals(4, paused.done);
        File directory = ApkProvider.directory(apps.context);
        File part = new File(directory, paused.fileName);
        Map<String, ?> checkpoint = prefs.getAll();
        RangeHttp.flipMeteredAfterFirstRead = false;
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.ignoreRange = true;
        RangeHttp.payload = new byte[original.length];
        RangeHttp.meteredOnSecondRead = false;
        RangeHttp.readFailure = new ProtocolException("unexpected end of stream");
        assertSame(RangeHttp.readFailure, assertThrows(IOException.class,
                () -> transfers.resume(paused, monitor, ignore)));
        assertEquals(4, RangeHttp.lastRangeStart);
        assertArrayEquals(Arrays.copyOf(original, 4), Files.readAllBytes(part.toPath()));

        RangeHttp.meteredOnSecondRead = true;
        Transfers.PausedOnMeteredException pause = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.resume(paused, monitor, ignore));
        assertEquals(4, pause.paused.done);
        assertEquals(-1, pause.paused.size);
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.meteredOnSecondRead = null;
        RangeHttp.readFailure = null;
        assertThrows(CancellationException.class, () -> transfers.resume(paused, monitor, (done, total) -> {
            if (done == original.length) throw new CancellationException();
        }));
        IOException digest = assertThrows(IOException.class, () -> transfers.resume(paused, monitor, ignore));
        assertTrue(digest.getMessage().contains("摘要不匹配"));
        RangeHttp.payload = original;
        IOException invalid = assertThrows(IOException.class, () -> transfers.resume(paused, monitor, ignore));
        assertTrue(invalid.getMessage().contains("无法识别签名完整的安装包"));
        assertEquals(checkpoint, prefs.getAll());
        assertArrayEquals(new File[]{part}, directory.listFiles());
        assertArrayEquals(Arrays.copyOf(original, 4), Files.readAllBytes(part.toPath()));
        assertNull(transfers.pending());
        transfers.discardPaused(paused);
        assertFalse(part.exists());
        assertNull(transfers.paused());
    }

    @Test public void waitingForUnmeteredShowsZeroDownloadedWithoutChangingUnknownSizes() throws Exception {
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        NetworkMonitor.testMeteredOverride = true;
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", "", 2048, 200);
        assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, (done, total) -> {}));
        launch();
        assertNotNull(findContains(root(), "0 B / 2 KB"));
        assertEquals("未知大小", NetworkMonitor.formatBytes(0));
        assertEquals("未知大小", NetworkMonitor.formatBytes(-1));
    }

    @Test public void meteredReadFailureAndShortResumePreserveFlushedBytes() throws Exception {
        RangeHttp.payload = new byte[16];
        RangeHttp.meteredOnSecondRead = true;
        RangeHttp.readFailure = new ProtocolException("unexpected end of stream");
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", "", 16, 200);
        Transfers.PausedOnMeteredException first = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, (done, total) -> {}));
        assertEquals(4, first.paused.done);
        assertNull(transfers.pending());
        NetworkMonitor.testMeteredOverride = false;
        RangeHttp.readFailure = null;
        Transfers.PausedOnMeteredException second = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.resume(first.paused, monitor, (done, total) -> {}));
        assertEquals(4, RangeHttp.lastRangeStart);
        assertEquals(8, second.paused.done);
        assertEquals(8, new Transfers(apps).paused().done);
        assertNull(transfers.pending());
        transfers.discardPaused(second.paused);
    }

    @Test public void cancellationDuringBlockedReadWinsOverMeteredPause() throws Exception {
        RangeHttp.payload = new byte[16];
        RangeHttp.meteredOnSecondRead = true;
        RangeHttp.readFailure = new ProtocolException("unexpected end of stream");
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", "", 16, 200);
        assertThrows(CancellationException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, (done, total) -> {
                    if (monitor.isMetered()) throw new CancellationException();
                }));
        assertNull(transfers.paused());
        assertNull(transfers.pending());
    }

    @Test public void readFailureDoesNotPauseOnUnmeteredNetworkCancellationOrDisabledPolicy() throws Exception {
        RangeHttp.payload = new byte[16];
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk", "", 16, 200);
        monitor.setOnlyUnmeteredEnabled(true);
        RangeHttp.meteredOnSecondRead = false;
        RangeHttp.readFailure = new ProtocolException("unexpected end of stream");
        Transfers.Progress ignore = (done, total) -> {};
        assertSame(RangeHttp.readFailure, assertThrows(IOException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)));
        RangeHttp.meteredOnSecondRead = true;
        RangeHttp.readFailure = new InterruptedIOException("cancelled");
        assertSame(RangeHttp.readFailure, assertThrows(IOException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)));
        NetworkMonitor.testMeteredOverride = false;
        monitor.setOnlyUnmeteredEnabled(false);
        RangeHttp.readFailure = new ProtocolException("unexpected end of stream");
        assertSame(RangeHttp.readFailure, assertThrows(IOException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, ignore)));
        assertNull(transfers.paused());
        assertNull(transfers.pending());
    }

    @Test public void resumeValidatesRangeBeforeAppending() throws Exception {
        assertEquals(32L, Transfers.rangeTotal("bytes 4-31/32", 4, 28, -1));
        assertEquals(32L, Transfers.rangeTotal("bytes 4-31/*", 4, -1, 32));
        for (String header : new String[]{null, "bytes 0-31/32", "bytes 4-28/32", "bytes 4-32/33",
                "bytes 4-31/99999999999999999999999"}) {
            assertThrows(IOException.class, () -> Transfers.rangeTotal(header, 4, 28, 32));
        }
        assertThrows(IOException.class, () -> Transfers.rangeTotal("bytes 4-31/32", 4, 27, 32));
    }

    @Test public void completedPausedDownloadChecksDigestWithoutAnotherRangeRequest() throws Exception {
        RangeHttp.payload = new byte[]{1, 2, 3, 4};
        RangeHttp.flipMeteredAfterFirstRead = true;
        Apps apps = new Apps(RuntimeEnvironment.getApplication());
        NetworkMonitor monitor = new NetworkMonitor(apps.context);
        monitor.setOnlyUnmeteredEnabled(true);
        NetworkMonitor.testMeteredOverride = false;
        Transfers transfers = new Transfers(apps);
        Catalog.Release release = new Catalog.Release("2.0", "https://cdn.example.org/app.apk",
                "00000000000000000000000000000000", 4, 200);
        Transfers.PausedOnMeteredException pause = assertThrows(Transfers.PausedOnMeteredException.class,
                () -> transfers.download(Catalog.OS, release, "test", monitor, (done, total) -> {}));
        assertEquals(4, pause.paused.done);
        NetworkMonitor.testMeteredOverride = false;
        IOException failure = assertThrows(IOException.class,
                () -> transfers.resume(pause.paused, monitor, (done, total) -> {}));
        assertTrue(failure.getMessage().contains("摘要不匹配"));
        assertEquals(-1L, RangeHttp.lastRangeStart);
        transfers.discardPaused(pause.paused);
    }

    @Test
    public void installerModesPersistAndDiscoverThirdPartyInstallers() {
        PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = new ActivityInfo();
        ri.activityInfo.packageName = "com.example.installerx";
        ri.activityInfo.name = "com.example.installerx.InstallActivity";
        ri.nonLocalizedLabel = "InstallerX";
        Intent filter = new Intent(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.setType("application/vnd.android.package-archive");
        shadowOf(pm).addResolveInfoForIntent(filter, ri);

        List<InstallerEngine.Candidate> candidates = InstallerEngine.discoverThirdPartyInstallers(RuntimeEnvironment.getApplication());
        assertTrue(candidates.stream().anyMatch(c -> "com.example.installerx".equals(c.packageName)));

        for (InstallerEngine.Mode mode : InstallerEngine.availableModes()) {
            InstallerEngine.saveMode(RuntimeEnvironment.getApplication(), mode);
            assertEquals(mode, InstallerEngine.savedMode(RuntimeEnvironment.getApplication()));
        }
        if (BuildConfig.IS_ROOT_EDITION) {
            assertTrue(InstallerEngine.availableModes().contains(InstallerEngine.Mode.ROOT));
        } else {
            assertFalse(InstallerEngine.availableModes().contains(InstallerEngine.Mode.ROOT));
            InstallerEngine.saveMode(RuntimeEnvironment.getApplication(), InstallerEngine.Mode.ROOT);
            assertEquals(InstallerEngine.Mode.STANDARD, InstallerEngine.savedMode(RuntimeEnvironment.getApplication()));
        }
        InstallerEngine.saveThirdPartyPackage(RuntimeEnvironment.getApplication(), "com.example.installerx");
        assertEquals("com.example.installerx", InstallerEngine.savedThirdPartyPackage(RuntimeEnvironment.getApplication()));

        Uri split = ApkProvider.splitUri("00000000-0000-0000-0000-000000000000.set", "base.apk");
        assertEquals("content://" + BuildConfig.APPLICATION_ID + ".files/00000000-0000-0000-0000-000000000000.set/base.apk", split.toString());
        assertFalse(ApkProvider.validSplitPart("../evil.apk"));
    }

    @Test
    public void historyCatalogParsesHaisAndWandoujiaAndSignsCorrectly() throws Exception {
        Map<String, String> haisHeaders = HistoryCatalog.haisSignHeaders(1700000000000L);
        assertEquals("ApkBox", haisHeaders.get("X-Platform"));
        assertEquals(HistoryCatalog.HAIS_APP_ID, haisHeaders.get("X-AppId"));
        assertEquals(HistoryCatalog.md5Lower(HistoryCatalog.HAIS_APP_ID + "1700000000000"), haisHeaders.get("X-Sign"));

        JSONObject haisData = new JSONObject()
                .put("current", 1)
                .put("pages", 3)
                .put("records", new JSONArray()
                        .put(new JSONObject().put("id", "abc123").put("packages", Catalog.HEALTH).put("name", "三星健康")
                                .put("versionName", "6.27.0").put("versionCode", 6270000L).put("size", 90_000_000L).put("addTime", "2026-08-30 09:50:13"))
                        .put(new JSONObject().put("id", "other").put("packages", "com.sec.android.other").put("name", "Other")
                                .put("versionName", "1.0").put("versionCode", 1L)));
        HistoryCatalog.Page haisPage = HistoryCatalog.parseHaisPage(Catalog.HEALTH, haisData, 0);
        assertEquals(1, haisPage.items.size());
        assertEquals("6.27.0", haisPage.items.get(0).versionName);
        assertEquals(Integer.valueOf(2), haisPage.nextOffset);
        Catalog.Release haisRelease = HistoryCatalog.toRelease(haisPage.items.get(0));
        assertTrue(haisRelease.allowDowngrade);

        JSONObject wdjReq = new JSONObject().put("offset", 0).put("appId", 0L).put("count", 20)
                .put("packageName", Catalog.WEAR).put("page", 1);
        String wdjSign = HistoryCatalog.wandoujiaDirectSign(wdjReq);
        assertEquals(32, wdjSign.length());
        assertTrue(wdjSign.matches("[0-9a-f]{32}"));

        JSONObject wdjResp = new JSONObject()
                .put("state", new JSONObject().put("code", 2000000L))
                .put("data", new JSONObject()
                        .put("packageName", Catalog.WEAR)
                        .put("appName", "三星智能穿戴")
                        .put("nextOffset", 20)
                        .put("previousVersions", new JSONArray().put(new JSONObject()
                                .put("versionName", "2.2.58")
                                .put("versionCode", 21225800L)
                                .put("size", 24000L)
                                .put("minSdkVersion", 28)
                                .put("updateTime", 1710000000L)
                                .put("downloadUrl", "https://dl.wandoujia.com/wear.apk?size=24576000&md5=0123456789abcdef0123456789abcdef"))));
        HistoryCatalog.Page wdjPage = HistoryCatalog.parseWandoujiaPage(Catalog.WEAR, wdjResp);
        assertEquals(1, wdjPage.items.size());
        assertEquals(24576000L, wdjPage.items.get(0).size);
        assertEquals("0123456789ABCDEF0123456789ABCDEF", wdjPage.items.get(0).hash);
        assertEquals(Integer.valueOf(20), wdjPage.nextOffset);
    }

    @Test
    public void themeEngineSupportsAmoledCustomSeedNineStylesAnd2021Vs2025Spec() {
        ColorSchemeEngine.Palette amoledDefault = ColorSchemeEngine.resolve(
                RuntimeEnvironment.getApplication(),
                new ThemeConfig(ThemeConfig.ColorMode.DARK, ThemeConfig.ColorSource.DEFAULT, ThemeConfig.DEFAULT_SEED_COLOR,
                        ThemeConfig.PaletteStyle.TONAL_SPOT, ThemeConfig.ColorSpec.SPEC_2021, true),
                true);
        assertEquals(0xFF000000, amoledDefault.bgCanvas);

        int seed = ThemeConfig.parseHex("#5B7CFF");
        assertEquals(0xFF5B7CFF, seed);

        ColorSchemeEngine.Palette mono = ColorSchemeEngine.generate(seed, false, false, ThemeConfig.PaletteStyle.MONOCHROME, ThemeConfig.ColorSpec.SPEC_2021);
        assertEquals(Color.red(mono.accent), Color.green(mono.accent));
        assertEquals(Color.green(mono.accent), Color.blue(mono.accent));

        ColorSchemeEngine.Palette expressive2021 = ColorSchemeEngine.generate(seed, false, false, ThemeConfig.PaletteStyle.EXPRESSIVE, ThemeConfig.ColorSpec.SPEC_2021);
        ColorSchemeEngine.Palette expressive2025 = ColorSchemeEngine.generate(seed, false, false, ThemeConfig.PaletteStyle.EXPRESSIVE, ThemeConfig.ColorSpec.SPEC_2025);
        assertNotEquals(expressive2021.accent, expressive2025.accent);

        ColorSchemeEngine.Palette rainbow2021 = ColorSchemeEngine.generate(seed, false, false, ThemeConfig.PaletteStyle.RAINBOW, ThemeConfig.ColorSpec.SPEC_2021);
        ColorSchemeEngine.Palette rainbow2025 = ColorSchemeEngine.generate(seed, false, false, ThemeConfig.PaletteStyle.RAINBOW, ThemeConfig.ColorSpec.SPEC_2025);
        assertEquals(rainbow2021.accent, rainbow2025.accent);
        assertEquals(9, ThemeConfig.PaletteStyle.values().length);
    }

    @Test
    public void logsAreSearchableAndSaveThroughTheActivityResult() throws Exception {
        launch();
        DiagnosticReport.record(activity, "测试导出");
        click(root(), "设置");
        View settings = dialog();
        assertNull(find(settings, "诊断日志"));
        ((EditText) find(settings, "搜索设置")).setText("导出日志");
        shadowOf(Looper.getMainLooper()).idle();
        click(settings, "诊断日志");
        assertNotNull(findContains(dialog(), "测试导出"));
        click(dialog(), "导出日志");
        var request = shadowOf(activity).getNextStartedActivityForResult();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.getAction());
        Uri destination = Uri.parse("content://documents/diagnostics.txt");
        CountDownLatch saved = new CountDownLatch(1);
        ByteArrayOutputStream output = new ByteArrayOutputStream() {
            @Override public void close() { saved.countDown(); }
        };
        shadowOf(activity.getContentResolver()).registerOutputStream(destination, output);
        activity.onActivityResult(request.requestCode, MainActivity.RESULT_OK, new Intent().setData(destination));
        assertTrue(saved.await(5, TimeUnit.SECONDS));
        String text = output.toString("UTF-8");
        assertTrue(text.contains("测试导出"));
        assertEquals(BuildConfig.IS_ROOT_EDITION, text.contains("module_active="));
        click(dialog(), "清空日志");
        click(dialog(), "确认清空");
        assertFalse(DiagnosticReport.text(activity).contains("测试导出"));
    }

    @Test
    public void settingsSearchFiltersLiveAndLanguageSwitchesToEnglishAndTraditionalChinese() {
        launch();
        // Open Settings from top bar
        click(root(), "设置");
        View settingsView = dialog();
        EditText search = (EditText) find(settingsView, "搜索设置");
        assertNotNull(search);
        assertNotNull(find(settingsView, "流量下载提醒"));
        assertNotNull(find(settingsView, "仅非计费网络下载"));
        assertNotNull(find(settingsView, "应用语言"));
        assertNull(find(settingsView, "下载与安装"));
        assertNull(find(settingsView, "更新源"));
        assertNull(find(settingsView, "安装器设置"));
        assertNull(find(settingsView, "主题自定义"));
        assertNull(find(settingsView, "首次配对手表"));

        search.setText("流量");
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(find(settingsView, "流量下载提醒"));
        assertNull(find(settingsView, "应用语言"));

        search.setText("amoled");
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(find(settingsView, "AMOLED 纯黑"));

        search.setText("not-a-real-setting-xyz");
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(findContains(settingsView, "未找到匹配的设置项"));

        click(settingsView, "清空搜索");
        assertEquals("", search.getText().toString());
        assertNotNull(find(settingsView, "应用语言"));

        search.setText("语言");
        shadowOf(Looper.getMainLooper()).idle();
        click(settingsView, "应用语言");
        click(dialog(), "English");
        assertEquals(I18n.Language.EN, I18n.saved(activity));
        assertNotNull(find(root(), BuildConfig.IS_ROOT_EDITION ? "Install Apps" : "Updates"));
        assertNotNull(find(root(), BuildConfig.IS_ROOT_EDITION ? "Watch Companion Root" : "Watch Companion"));

        // Verify zh-TW and zh-HK dictionary differentiation
        assertEquals("行動數據下載提醒", I18n.t(I18n.Language.ZH_TW, "流量下载提醒"));
        assertEquals("流動數據下載提醒", I18n.t(I18n.Language.ZH_HK, "流量下载提醒"));
        assertEquals(I18n.Language.ZH_TW, I18n.resolveLocale(Locale.TAIWAN));
        assertEquals(I18n.Language.ZH_HK, I18n.resolveLocale(new Locale("zh", "HK")));
    }

    @Test
    public void appDetailHasSourceSwitcherAndHistoryEntryAndAdaptiveLauncherIconHasNoWhitePlate() {
        launch();
        click(root(), "三星健康");
        View detail = dialog();
        assertNotNull(find(detail, "Galaxy"));
        assertNotNull(find(detail, "应用宝"));
        assertNotNull(find(detail, "Play"));
        assertNotNull(find(detail, "历史版本回退"));
        click(detail, "关闭");

        Drawable icon = activity.getDrawable(R.mipmap.ic_launcher);
        assertTrue("Launcher icon should be an AdaptiveIconDrawable to prevent launcher white borders",
                icon instanceof AdaptiveIconDrawable);
        assertTrue(activity.getDrawable(R.mipmap.ic_launcher_round) instanceof AdaptiveIconDrawable);
    }
}
