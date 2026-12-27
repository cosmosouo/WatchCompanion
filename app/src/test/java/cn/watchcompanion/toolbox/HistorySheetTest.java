package cn.watchcompanion.toolbox;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ScrollView;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.util.concurrent.PausedExecutorService;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = HistorySheetTest.Archive.class)
public class HistorySheetTest implements HistorySheet.Host {
    @Implements(value = HistoryCatalog.class, isInAndroidSdk = false)
    public static class Archive {
        static final List<Integer> offsets = new ArrayList<>();
        static final List<HistoryCatalog.Source> sources = new ArrayList<>();
        static boolean empty;
        static boolean timeout;
        static boolean slowWandoujia;
        static boolean stalled;
        @Implementation protected static HistoryCatalog.Page fetch(String id, HistoryCatalog.Source source, int offset) throws IOException {
            offsets.add(offset);
            sources.add(source);
            if (source == HistoryCatalog.Source.WANDOUJIA && slowWandoujia) throw new java.net.SocketTimeoutException();
            if (source == HistoryCatalog.Source.HAIS && stalled) return new HistoryCatalog.Page(List.of(), offset);
            if (source == HistoryCatalog.Source.HAIS && empty) return new HistoryCatalog.Page(List.of(), null);
            if (source == HistoryCatalog.Source.HAIS && timeout) throw new java.net.SocketTimeoutException();
            if (offset == 20 && offsets.size() == 2) throw new IOException("分页测试失败");
            List<HistoryCatalog.VersionEntry> entries = new ArrayList<>();
            for (int index = offset; index < offset + 20; index++) {
                entries.add(new HistoryCatalog.VersionEntry(id, id, "release-" + index, 100 - index,
                        100, 28, 0, "", "", "entry", source, null));
            }
            return new HistoryCatalog.Page(entries, offset == 0 ? 20 : null);
        }
    }

    private final PausedExecutorService executor = new PausedExecutorService();
    private ActivityController<Activity> controller;
    private CompanionUi ui;
    private Apps apps;
    private UiOverlays.BottomSheet sheet;
    private Runnable reopen;

    @Override public CompanionUi ui() { return ui; }
    @Override public Apps apps() { return apps; }
    @Override public PausedExecutorService workers() { return executor; }
    @Override public void uiPost(Runnable action) { new Handler(Looper.getMainLooper()).post(action); }
    @Override public void showSheet(UiOverlays.BottomSheet next, Runnable restore) {
        sheet = next;
        reopen = restore;
        sheet.show();
    }
    @Override public void downloadHistorical(String id, Catalog.Release release, String source) { fail(); }
    @Override public void openApkMirror(String id) { fail(); }
    @Override public void note(String message) { fail(message); }

    @Before public void open() {
        Archive.offsets.clear();
        Archive.sources.clear();
        Archive.empty = false;
        Archive.timeout = false;
        Archive.slowWandoujia = false;
        Archive.stalled = false;
        controller = Robolectric.buildActivity(Activity.class).setup();
        apps = new Apps(controller.get());
        apps.prefs.edit().putString(I18n.PREF_KEY, "zh-CN").commit();
        ui = new CompanionUi(controller.get(), "light");
        HistorySheet.show(this, Catalog.HEALTH, HistoryCatalog.Source.HAIS);
    }

    @After public void close() {
        executor.shutdownNow();
        sheet.dialog.dismiss();
        controller.pause().stop().destroy();
    }

    private View find(String text) {
        ArrayList<View> matches = new ArrayList<>();
        sheet.body.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT);
        for (View match : matches) {
            if (match instanceof android.widget.Button button && text.contentEquals(button.getText())) return button;
        }
        return matches.isEmpty() ? null : matches.get(0);
    }

    private void finishPage() {
        assertEquals(1, executor.runAll());
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void paginationRetainsListAndOffsetOnFailureAndRetry() {
        finishPage();
        ScrollView viewport = (ScrollView) sheet.body.getParent();
        viewport.scrollTo(0, 500);
        assertEquals(500, sheet.scrollY());
        View more = find("加载更多历史版本");
        assertNotNull(more);
        more.performClick();
        more.performClick();
        assertNull(find("加载更多历史版本"));
        assertNotNull(find("正在加载历史版本"));
        finishPage();
        assertNotNull(find("release-0"));
        assertNotNull(find("分页测试失败"));
        assertNull(find("仅本次使用 Aptoide"));
        assertEquals(500, sheet.scrollY());
        find("重试").performClick();
        finishPage();
        assertEquals(List.of(0, 20, 20), Archive.offsets);
        assertNotNull(find("release-0"));
        assertNotNull(find("release-20"));
        assertNull(find("加载更多历史版本"));
        assertEquals(500, sheet.scrollY());
    }

    @Test public void recreatedSheetSharesInFlightRequestAndClosedSheetStaysClosed() {
        sheet.dialog.dismiss();
        reopen.run();
        assertNotNull(find("正在加载历史版本"));
        finishPage();
        assertNotNull(find("release-0"));
        find("加载更多历史版本").performClick();
        sheet.dialog.dismiss();
        finishPage();
        assertFalse(sheet.dialog.isShowing());
    }

    @Test public void fallbackIsOptInAndManualSwitchStillWorks() {
        Archive.empty = true;
        finishPage();
        assertNotNull(find("暂无历史版本"));
        assertEquals(List.of(HistoryCatalog.Source.HAIS), Archive.sources);
        assertTrue(find("Aptoide").performClick());
        finishPage();
        assertNotNull(find("release-0"));
        assertEquals(HistoryCatalog.Source.APTOIDE, HistoryCatalog.Source.saved(controller.get()));
    }

    @Test public void emptyHistoryUsesTemporaryFallbackWhenEnabled() {
        Archive.empty = true;
        finishPage();
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        find("HAIS").performClick();
        finishPage();
        assertNotNull(find("临时切换至 Aptoide"));
        finishPage();
        assertNotNull(find("release-0"));
        assertEquals(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.saved(controller.get()));
        assertEquals(List.of(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.HAIS, HistoryCatalog.Source.APTOIDE), Archive.sources);
    }

    @Test public void oneTimeFallbackRestartsAtZeroWithoutSavingPreferences() {
        Archive.empty = true;
        finishPage();
        View once = find("仅本次使用 Aptoide");
        assertNotNull(once);
        once.performClick();
        once.performClick();
        finishPage();
        assertNotNull(find("release-0"));
        assertNotNull(find("首选来源不变"));
        assertNull(find("仅本次使用 Aptoide"));
        assertEquals(List.of(0, 0), Archive.offsets);
        assertEquals(List.of(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.APTOIDE), Archive.sources);
        assertEquals(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.saved(controller.get()));
        assertFalse(apps.prefs.getBoolean(AptoideStore.AUTO, false));
    }

    @Test public void timeoutAllowsRetryOrTemporarySwitchWithoutClaimingEmptyHistory() {
        Archive.timeout = true;
        finishPage();
        assertNotNull(find("网络请求超时"));
        assertNotNull(find("重试"));
        assertNull(find("暂无历史版本"));
        find("仅本次使用 Aptoide").performClick();
        finishPage();
        assertNotNull(find("release-0"));
        assertNull(find("网络请求超时"));
        assertEquals(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.saved(controller.get()));
    }

    @Test public void slowWandoujiaAllowsImmediateTemporarySwitchAndIgnoresLateSuccess() {
        finishPage();
        find("豌豆荚").performClick();
        View once = find("仅本次使用 Aptoide");
        assertNotNull(once);
        once.performClick();
        once.performClick();
        assertEquals(2, executor.runAll());
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(find("release-0"));
        assertNotNull(find("首选来源不变"));
        assertEquals(List.of(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.WANDOUJIA,
                HistoryCatalog.Source.APTOIDE), Archive.sources);
        assertEquals(HistoryCatalog.Source.WANDOUJIA, HistoryCatalog.Source.saved(controller.get()));
        assertFalse(apps.prefs.getBoolean(AptoideStore.AUTO, false));
    }

    @Test public void wandoujiaTimeoutOnlyUsesBackupAfterConsent() {
        finishPage();
        Archive.slowWandoujia = true;
        find("豌豆荚").performClick();
        finishPage();
        assertNotNull(find("豌豆荚响应超时"));
        assertNotNull(find("仅本次使用 Aptoide"));
        assertEquals(0, executor.runAll());
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        assertTrue(find("重试").performClick());
        finishPage();
        finishPage();
        assertNotNull(find("首选来源不变"));
        assertEquals(HistoryCatalog.Source.WANDOUJIA, HistoryCatalog.Source.saved(controller.get()));
        assertEquals(List.of(0, 0, 0, 0), Archive.offsets);
        assertNotNull(find("release-0"));
    }

    @Test public void temporarySwitchIgnoresLateTimeoutAndClosedSheet() {
        finishPage();
        Archive.slowWandoujia = true;
        find("豌豆荚").performClick();
        find("仅本次使用 Aptoide").performClick();
        assertEquals(2, executor.runAll());
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(find("豌豆荚响应超时"));
        assertNotNull(find("release-0"));
        find("豌豆荚").performClick();
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        sheet.dialog.dismiss();
        finishPage();
        assertEquals(0, executor.runAll());
        assertFalse(sheet.dialog.isShowing());
    }

    @Test public void unsupportedAppNeverOffersAptoide() {
        finishPage();
        sheet.dialog.dismiss();
        Archive.empty = true;
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        HistorySheet.show(this, "com.example.unsupported", HistoryCatalog.Source.HAIS);
        finishPage();
        assertNotNull(find("暂无历史版本"));
        assertNull(find("Aptoide"));
        assertEquals(0, executor.runAll());
    }

    @Test public void timeoutSwitchesOnlyOnFirstPageAndOnlyOnce() {
        finishPage();
        Archive.timeout = true;
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        find("加载更多历史版本").performClick();
        finishPage();
        assertNotNull(find("网络请求超时"));
        assertNull(find("临时切换至 Aptoide"));
        find("HAIS").performClick();
        finishPage();
        finishPage();
        assertNotNull(find("release-0"));
        assertNotNull(find("临时切换至 Aptoide"));
        assertEquals(4, Archive.sources.size());
    }

    @Test public void zeroOffsetOnEmptyPageCannotPreventOptInFallback() {
        finishPage();
        Archive.stalled = true;
        apps.prefs.edit().putBoolean(AptoideStore.AUTO, true).commit();
        find("HAIS").performClick();
        finishPage();
        finishPage();
        assertNotNull(find("临时切换至 Aptoide"));
        assertNotNull(find("release-0"));
        assertEquals(HistoryCatalog.Source.HAIS, HistoryCatalog.Source.saved(controller.get()));
    }
}
