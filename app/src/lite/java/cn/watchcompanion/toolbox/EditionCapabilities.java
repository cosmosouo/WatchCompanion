package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.widget.LinearLayout;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiChrome;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Lightweight non-root edition capabilities: zero su execution, zero LSPosed hooks, 2-tab layout. */
final class EditionCapabilities {
    private EditionCapabilities() {}

    static boolean isRootEdition() { return false; }
    static boolean isRootInstallerSupported() { return false; }
    static boolean isRootKeepAliveSupported() { return false; }
    static boolean isRootAvailable() { return false; }

    static void installWithRoot(List<File> apks, boolean allowDowngrade) throws Exception {
        throw new IOException("当前为 Lite 轻量化版，不包含 Root 安装功能；如需使用请安装「星表互联 Root」版。");
    }

    static List<KeepAliveEngine.PackageStatus> inspectRootStatus(Context context, Apps apps) throws Exception {
        return KeepAliveEngine.inspectStatus(context, apps, false, null, KeepAliveEngine.currentUserId(), false);
    }

    static String applyHyperOsRootNoRestrict(Context context, Apps apps) throws Exception {
        throw new IOException("当前为 Lite 轻量化版，不包含 HyperOS Root 功能；请使用 Shizuku 免 Root 通用保活。");
    }

    static String restoreHyperOsBackups(Context context, Apps apps) throws Exception {
        throw new IOException("当前为 Lite 轻量化版，不包含 HyperOS Root 功能。");
    }

    static boolean canToggleNotificationListenerWithRoot() {
        return false;
    }

    static String setNotificationListenerWithRoot(Context context, Apps apps, String pkg,
                                                  ComponentName component, boolean enable) throws Exception {
        throw new IOException("当前为 Lite 轻量化版，请使用 Shizuku 或前往系统设置修改通知使用权。");
    }

    static String appTitle(CompanionUi u) { return u.tr("星表互联"); }
    static void onActivityCreate(MainActivity activity, Runnable onChanged) {}
    static void onActivityResume(MainActivity activity) {}
    static void onActivityDestroy(MainActivity activity) {}

    static int tabCount() { return 2; }
    static int accessTabIndex() { return 1; }
    static boolean isAccessTab(int tab) { return tab == 1; }

    static List<UiChrome.FloatingTabDock.TabItem> buildTabs(CompanionUi u, MainActivity activity) {
        return Arrays.asList(
                new UiChrome.FloatingTabDock.TabItem(u.tr("应用更新"), R.drawable.ic_update, () -> activity.switchToTab(0)),
                new UiChrome.FloatingTabDock.TabItem(u.tr("权限设置"), R.drawable.ic_sliders, () -> activity.switchToTab(1))
        );
    }

    static String tabTitle(CompanionUi u, int tab) {
        return tab == 1 ? u.tr("权限设置") : u.tr("应用更新");
    }

    static String tabKey(int tab) {
        return tab == 1 ? "access" : "updates";
    }

    static void drawExtraTab(MainActivity activity, LinearLayout page, CompanionUi u, int tab) {}
    static void drawRootAccessSection(MainActivity activity, LinearLayout page, CompanionUi u) {
        u.gap(page, DesignTokens.SPACE_4);
        LinearLayout card = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        page.addView(card);
        DiagnosticReport.addEntry(activity, card, u, 0);
    }

    static String syncDiagnostics(Context context) { return ""; }
    static void clearSyncDiagnostics() {}
}
