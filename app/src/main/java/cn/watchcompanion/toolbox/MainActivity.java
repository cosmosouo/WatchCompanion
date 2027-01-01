package cn.watchcompanion.toolbox;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import cn.watchcompanion.toolbox.ui.UiChrome;
import cn.watchcompanion.toolbox.ui.UiControls;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.io.File;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int PICK=31, SOURCES=32;
    private static int nextAuthRequest = 10000;
    private enum ShizukuTask { PERMISSIONS, KEEP_ALIVE, FORCE_STOP, TOGGLE_LISTENER }
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService workers=Executors.newFixedThreadPool(3);
    private final Map<String,Catalog.Release> releases=new HashMap<>();
    private final Map<String,String> issues=new HashMap<>();
    private final MainScaffold scaffold = new MainScaffold();
    private Apps apps; private Transfers transfers;
    private NetworkMonitor networkMonitor;
    private CompanionUi u;
    private GuideSheets guides;
    private ThemeSheet.Host themeHost;
    private InstallerSheet.Host installerHost;
    private HistorySheet.Host historyHost;
    private SettingsSheet.Host settingsHost;
    private LinearLayout page;
    private UiOverlays.BottomSheet visibleSheet;
    private Dialog mirrorDialog;
    private Runnable reopenSheet;
    private Button grantButton;
    private int activeTab = 0, previousTab = -1, renderedTab = -1, workPercent = -1;
    private boolean busy, binding, executing, serviceAttached;
    private int pendingAuthRequest;
    private String pickId, workLabel=""; private AtomicBoolean cancellation;
    private boolean recentResultExpanded = true;
    private String togglingListenerKey = "";
    private Shizuku.UserServiceArgs serviceArgs;
    private ShizukuTask pendingShizukuTask = ShizukuTask.PERMISSIONS;
    private List<String> accessSelection; private boolean accessMirror; private boolean accessKeepAlive;
    private String pendingListenerPkg; private ComponentName pendingListenerComponent; private boolean pendingListenerEnable;
    private EnumSet<PermissionRules.Extra> accessExtras;
    private List<KeepAliveEngine.PackageStatus> keepAliveStatuses = Collections.emptyList();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved); apps=new Apps(this); transfers=new Transfers(apps);
        networkMonitor = new NetworkMonitor(this);
        networkMonitor.addListener(metered -> ui(() -> {
            if (!metered && !busy && transfers.paused() != null) {
                note("已恢复非计费网络，可点「继续下载」完成续传");
            }
            render();
        }));
        networkMonitor.start();
        themeHost = new ThemeSheet.Host() {
            @Override public CompanionUi ui() { return u; }
            @Override public void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) { MainActivity.this.showSheet(sheet, reopen); }
            @Override public void onThemeChanged() { render(); }
        };
        installerHost = new InstallerSheet.Host() {
            @Override public CompanionUi ui() { return u; }
            @Override public void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) { MainActivity.this.showSheet(sheet, reopen); }
            @Override public void onInstallerChanged() { render(); }
        };
        historyHost = new HistorySheet.Host() {
            @Override public Apps apps() { return apps; }
            @Override public CompanionUi ui() { return u; }
            @Override public ExecutorService workers() { return workers; }
            @Override public void uiPost(Runnable action) { MainActivity.this.ui(action); }
            @Override public void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) { MainActivity.this.showSheet(sheet, reopen); }
            @Override public void downloadHistorical(String id, Catalog.Release release, String sourceLabel) {
                requestDownload(id, release, sourceLabel);
            }
            @Override public void openApkMirror(String id) { launchApkMirror(id); }
            @Override public void note(String message) { MainActivity.this.note(message); }
        };
        settingsHost = new SettingsSheet.Host() {
            @Override public Apps apps() { return apps; }
            @Override public CompanionUi ui() { return u; }
            @Override public NetworkMonitor network() { return networkMonitor; }
            @Override public void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) { MainActivity.this.showSheet(sheet, reopen); }
            @Override public void onSettingsChanged() { render(); }
            @Override public void openThemeSheet() { appearanceSheet(); }
            @Override public void openHistoryPicker() { historyAppPickerSheet(); }
            @Override public void openPermissionsTab() { switchToTab(EditionCapabilities.accessTabIndex()); }
            @Override public void openDiagnosticLog() { DiagnosticReport.show(MainActivity.this, u); }
            @Override public void openPairingGuide() { guides.pairingSheet(); }
            @Override public void openBackgroundGuide() { guides.backgroundSheet(); }
            @Override public void openSyncGuide() { guides.syncSheet(); }
        };
        guides = new GuideSheets(new GuideSheets.Host() {
            @Override public Apps apps() { return apps; }
            @Override public CompanionUi ui() { return u; }
            @Override public int appIcon(String id) { return MainActivity.this.appIcon(id); }
            @Override public void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) { MainActivity.this.showSheet(sheet, reopen); }
            @Override public void openWear() { MainActivity.this.openWear(); }
            @Override public void openCompanion(String id) { MainActivity.this.openCompanion(id); }
            @Override public void openIntent(Intent intent) { go(intent); }
            @Override public void openAppDetails(String id) { details(id); }
            @Override public void openAppDownload(String id) { switchToTab(0); appSheet(id); }
            @Override public boolean isXiaomiOrHyperOs() { return KeepAliveEngine.isXiaomiOrHyperOs(MainActivity.this); }
            @Override public boolean hasHyperOsBackups() { return KeepAliveEngine.hasBackups(MainActivity.this); }
            @Override public List<KeepAliveEngine.PackageStatus> keepAliveStatuses() { return currentKeepAliveStatuses(); }
            @Override public void refreshKeepAliveStatus(boolean queryRoot) { MainActivity.this.refreshKeepAliveStatus(queryRoot); }
            @Override public void runShizukuKeepAlive() { MainActivity.this.startShizukuKeepAlive(); }
            @Override public void runHyperOsRootNoRestrict() { MainActivity.this.confirmHyperOsRootNoRestrict(); }
            @Override public void runHyperOsRootRestore() { MainActivity.this.confirmHyperOsRootRestore(); }
            @Override public void runShizukuForceStop() { MainActivity.this.startShizukuForceStop(); }
        });
        if (saved != null) activeTab = restoredTab(saved);
        pickId=saved==null?null:saved.getString("pickId");
        serviceArgs=new Shizuku.UserServiceArgs(new ComponentName(this,PermissionService.class)).daemon(false).processNameSuffix("watch_permissions").version(3);
        Shizuku.addBinderReceivedListenerSticky(binderReady); Shizuku.addBinderDeadListener(binderLost);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        EditionCapabilities.onActivityCreate(this, () -> ui(this::render));
        render();
    }
    @Override protected void onResume() {
        super.onResume();
        EditionCapabilities.onActivityResume(this);
        if (apps != null) {
            workers.execute(() -> {
                transfers.tidy();
                ui(this::render);
            });
        }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("activeTabKey", pageKey());
        out.putString("pickId", pickId);
    }
    @Override protected void onDestroy() {
        if(cancellation!=null) cancellation.set(true); workers.shutdownNow(); main.removeCallbacksAndMessages(null);
        if (networkMonitor != null) networkMonitor.stop();
        Shizuku.removeBinderReceivedListener(binderReady);Shizuku.removeBinderDeadListener(binderLost);Shizuku.removeRequestPermissionResultListener(permissionResult);
        EditionCapabilities.onActivityDestroy(this);
        if (visibleSheet != null) visibleSheet.dialog.dismiss();
        if (mirrorDialog != null) mirrorDialog.dismiss();
        detachService();super.onDestroy();
    }
    Apps apps() { return apps; }
    void refreshUi() { ui(this::render); }
    void toast(String message) { ui(() -> note(message)); }
    void alert(String title, String description) { ui(() -> message(title, description)); }
    void openAppDetails(String id) { details(id); }
    void openIntentSafe(Intent intent) { go(intent); }
    private void ui(Runnable action) { main.post(()->{if(!isFinishing()&&!isDestroyed()) action.run();}); }
    private void note(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private void message(String title, String description) {
        if (!isFinishing()) u.modal(title, description).positive("知道了", null).show();
    }
    private void go(Intent intent) {
        try { startActivity(intent); }
        catch (RuntimeException e) { message("无法打开", "可在手机设置中搜索这项功能"); }
    }
    private void web(String url) { go(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
    private void details(String id) { go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + id))); }
    private void openWear() { openCompanion(Catalog.WEAR); }
    private void openCompanion(String id) {
        Intent launch = apps.pm.getLaunchIntentForPackage(id);
        if (launch != null) { go(launch); return; }
        if (apps.installed(id) == null) {
            note("先在首页安装" + apps.title(id)); switchToTab(0);
        } else details(id);
    }
    private void openShizuku() {
        Intent launch = apps.pm.getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch != null) go(launch); else web("https://shizuku.rikka.app/zh-hans/guide/setup/");
    }
    private String pageKey() { return EditionCapabilities.tabKey(activeTab); }
    private static int restoredTab(Bundle saved) {
        String key = saved.getString("activeTabKey");
        if (key == null) {
            // Earlier versions saved the tab position before Root moved permissions to second.
            if (saved.getBoolean("permissions")) return EditionCapabilities.accessTabIndex();
            key = switch (saved.getInt("activeTab", 0)) {
                case 1 -> EditionCapabilities.isRootEdition() ? "sync" : "access";
                case 2 -> "health";
                case 3 -> "access";
                default -> "updates";
            };
        }
        for (int tab = 0; tab < EditionCapabilities.tabCount(); tab++) {
            if (EditionCapabilities.tabKey(tab).equals(key)) return tab;
        }
        return 0;
    }
    void switchToTab(int tab) {
        if (tab < 0 || tab >= EditionCapabilities.tabCount()) tab = 0;
        if (tab == activeTab) { scaffold.scrollToTop(); return; }
        scaffold.saveScrollIfReady();
        previousTab = activeTab;
        activeTab = tab;
        render();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (apps == null) return;
        scaffold.invalidate();
        Runnable restore = visibleSheet != null && visibleSheet.dialog.isShowing() ? reopenSheet : null;
        if (restore != null) visibleSheet.dialog.dismiss();
        render();
        if (restore != null) restore.run();
    }
    void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen) {
        visibleSheet = sheet;
        reopenSheet = reopen;
        sheet.dialog.setOnDismissListener(ignored -> {
            if (visibleSheet == sheet) { visibleSheet = null; reopenSheet = null; }
        });
        sheet.show();
    }
    private void appearanceSheet() {
        ThemeSheet.show(themeHost);
    }
    private void settingsSheet() {
        SettingsSheet.show(settingsHost, "");
    }
    private void installerSheet() {
        InstallerSheet.show(installerHost);
    }
    private void historyAppPickerSheet() {
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("历史版本回退"));
        LinearLayout card = u.controls.card(u.subtle, 0, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        sheet.body.addView(card, CompanionUi.MATCH, CompanionUi.WRAP);
        List<String> ids = apps.ids();
        for (int i = 0; i < ids.size(); i++) {
            final String id = ids.get(i);
            if (i > 0) u.insetRule(card, DesignTokens.SPACE_3);
            u.linkRow(card, appIcon(id), u.tr(apps.title(id)), id, () -> {
                sheet.dialog.dismiss();
                HistorySheet.show(historyHost, id, HistoryCatalog.Source.saved(this));
            });
        }
        showSheet(sheet, this::historyAppPickerSheet);
    }
    private Catalog.Store selectedStore() { return Catalog.Store.saved(apps.prefs.getString("catalog.store", "")); }
    private String pluginSource(String id) { return Catalog.plugin(id) ? apps.prefs.getString("source." + id, "") : ""; }
    private String sourceLabel(String id) {
        if (!pluginSource(id).isEmpty()) return "插件自选源";
        Catalog.Release release = releases.get(id);
        return release != null && release.store != null ? release.store.label : selectedStore().label;
    }
    private void storeSheet() {
        if (!free()) return;
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("更新源"));
        Catalog.Store selected = selectedStore();
        LinearLayout storeGroup = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        sheet.body.addView(storeGroup, CompanionUi.MATCH, CompanionUi.WRAP);
        boolean firstStore = true;
        for (Catalog.Store store : Catalog.Store.PRIMARY) {
            if (!firstStore) u.insetRule(storeGroup, DesignTokens.SPACE_2);
            firstStore = false;
            String label = store == Catalog.Store.GALAXY ? store.label + "（国区，默认）" : store.label;
            RadioButton choice = u.controls.styledRadioButton(label, store == selected, () -> {
                sheet.dialog.dismiss();
                if (!free()) return;
                if (store != selected) {
                    apps.prefs.edit().putString("catalog.store", store.key).apply();
                    releases.clear();
                    issues.clear();
                    render();
                }
            });
            storeGroup.addView(choice, CompanionUi.MATCH, CompanionUi.WRAP);
        }
        u.gap(sheet.body, DesignTokens.SPACE_4);
        LinearLayout optionsCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_4, DesignTokens.SPACE_2);
        sheet.body.addView(optionsCard, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout fallbackRow = u.controls.switchRow(
                u.tr("自动尝试 Aptoide"),
                u.tr("找不到合适的安装包或历史版本时，自动在 Aptoide 查找支持的应用"),
                apps.prefs.getBoolean(AptoideStore.AUTO, false),
                (view, enabled) -> {
                    apps.prefs.edit().putBoolean(AptoideStore.AUTO, enabled).apply();
                    releases.entrySet().removeIf(entry -> entry.getValue().store == Catalog.Store.APTOIDE);
                    render();
                }
        );
        optionsCard.addView(fallbackRow, CompanionUi.MATCH, CompanionUi.WRAP);
        u.rule(optionsCard);
        LinearLayout globalGalaxyRow = u.controls.switchRow(
                u.tr("三星商店使用国际区"),
                u.tr("国区找不到更新时，可试试国际区。Wear OS 中国版始终使用国区"),
                GalaxyStore.Region.saved(this) == GalaxyStore.Region.GLOBAL,
                (view, enabled) -> {
                    GalaxyStore.Region.save(this, enabled ? GalaxyStore.Region.GLOBAL : GalaxyStore.Region.CHINA);
                    releases.entrySet().removeIf(entry -> entry.getValue().store == Catalog.Store.GALAXY);
                    issues.clear();
                    render();
                }
        );
        optionsCard.addView(globalGalaxyRow, CompanionUi.MATCH, CompanionUi.WRAP);
        showSheet(sheet, this::storeSheet);
    }
    private void render() {
        if (isDestroyed() || apps == null) return;
        u = new CompanionUi(this, ThemeConfig.load(this));
        u.windowColors(getWindow());
        grantButton = null;
        List<UiChrome.FloatingTabDock.TabItem> tabs = EditionCapabilities.buildTabs(u, this);
        boolean rebuilt = scaffold.needsRebuild(u, tabs.size());
        boolean tabChanged = renderedTab != activeTab;
        page = scaffold.ensureScaffold(this, u, activeTab, previousTab,
                this::appearanceSheet, this::settingsSheet, tabs);
        previousTab = -1;
        renderedTab = activeTab;

        AtomicBoolean token = cancellation;
        Runnable onCancel = token == null ? null : () -> {
            token.set(true);
            setProgress(u.tr("正在取消…"));
        };
        scaffold.syncProgress(u, busy, workLabel, workPercent, onCancel);
        scaffold.prepareContent(pageKey(), rebuilt, tabChanged);
        page.addView(u.controls.pageTitle(EditionCapabilities.tabTitle(u, activeTab)));
        apps.beginRenderCache();
        try {
            if (activeTab == 0) drawUpdates();
            else if (EditionCapabilities.isAccessTab(activeTab)) drawAccess();
            else EditionCapabilities.drawExtraTab(this, page, u, activeTab);
        } finally {
            apps.endRenderCache();
        }
    }
    private boolean free() { if (!busy && pendingAuthRequest == 0) return true; note("请等待当前操作完成"); return false; }
    private void begin(String label, boolean canCancel) {
        busy = true; workLabel = label; workPercent = -1; cancellation = canCancel ? new AtomicBoolean() : null; render();
    }
    private void setProgress(String label) { workLabel = label; scaffold.setProgressLabel(label); }
    private void setProgress(String label, int percent) { workPercent = percent; workLabel = label; scaffold.setProgress(label, percent); }
    private void finishWork() { busy = false; cancellation = null; workLabel = ""; workPercent = -1; togglingListenerKey = ""; render(); }
    private static String error(Throwable e) { String s = e.getMessage(); return s == null || s.trim().isEmpty() ? e.getClass().getSimpleName() : s; }
    private String since(String key) {
        long time = apps.prefs.getLong(key, 0);
        return time == 0 ? "尚未检查" : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(time));
    }
    private void availability(View view, boolean enabled) { u.controls.setAvailability(view, enabled); }

    private void drawUpdates() {
        List<String> ids = apps.ids();
        boolean[] required = new boolean[Catalog.REQUIRED.size()];
        int requiredCount = 0;
        for (int i = 0; i < required.length; i++) {
            required[i] = apps.installed(Catalog.REQUIRED.get(i)) != null;
            if (required[i]) requiredCount++;
        }
        int optionalCount = 0;
        for (String id : Catalog.OPTIONAL) {
            if (apps.installed(id) != null) optionalCount++;
        }
        Catalog.Store store = selectedStore();
        String checkedKey = "checked." + store.key;
        if (store == Catalog.Store.TENCENT && !apps.prefs.contains(checkedKey)) checkedKey = "checked";
        String checked = apps.prefs.getLong(checkedKey, 0) == 0 ? u.tr("尚未检查版本") : u.tr("上次检查") + "  " + since(checkedKey);
        u.gap(page, DesignTokens.SPACE_3);

        LinearLayout hero = u.controls.heroCard();
        page.addView(hero);
        LinearLayout heroRow = u.row();
        hero.addView(heroRow);
        LinearLayout reading = u.column();
        u.weight(heroRow, reading);
        TextView meta = u.controls.statusPill(checked, u.muted, u.subtle);
        meta.setMaxLines(1);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        reading.addView(meta, CompanionUi.WRAP, CompanionUi.WRAP);
        u.gap(reading, DesignTokens.SPACE_2);
        reading.addView(installationCount(u.tr("必装"), requiredCount, required.length));
        u.gap(reading, DesignTokens.SPACE_1);
        reading.addView(installationCount(u.tr("可选"), optionalCount, Catalog.OPTIONAL.size()));
        u.gap(reading, DesignTokens.SPACE_3);
        Button all = u.button(u.tr("检查全部更新"), R.drawable.ic_update, true, () -> checkVersions(apps.ids()));
        availability(all, !busy);
        reading.addView(all, new LinearLayout.LayoutParams(CompanionUi.WRAP, CompanionUi.WRAP));
        if (u.wideForArtwork()) {
            u.gap(heroRow, DesignTokens.SPACE_3);
            heroRow.addView(u.watchDial(required), u.dp(104), u.dp(116));
        }
        u.gap(hero, DesignTokens.SPACE_4);
        u.rule(hero);
        u.gap(hero, DesignTokens.SPACE_2);
        LinearLayout choices = u.row();
        hero.addView(choices, CompanionUi.MATCH, CompanionUi.WRAP);
        String storeLabel = store == Catalog.Store.GALAXY && GalaxyStore.Region.saved(this) == GalaxyStore.Region.GLOBAL
                ? store.label + "（国际区）" : store.label;
        addUpdateChoice(choices, R.drawable.ic_layers, u.tr("更新源"), storeLabel, this::storeSheet);
        View divider = new View(this);
        divider.setBackgroundColor(u.border);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(u.tokens.pxLine(0.75f), CompanionUi.MATCH);
        line.setMargins(u.dp(12), u.dp(6), u.dp(12), u.dp(6));
        choices.addView(divider, line);
        InstallerEngine.Mode installerMode = InstallerEngine.savedMode(this);
        addUpdateChoice(choices, R.drawable.ic_shield, u.tr("安装器"),
                u.tr(installerMode.labelZh), this::installerSheet);
        Transfers.PausedDownload paused = transfers.paused();
        if (paused != null) drawPaused(paused);
        if (transfers.pending() != null) drawPending();
        drawAppGroup(u.tr("必装"), Catalog.REQUIRED);
        drawAppGroup(u.tr("可选"), Catalog.OPTIONAL);
        u.section(page, u.tr("手表型号插件"));
        LinearLayout tools = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        page.addView(tools);
        u.linkRow(tools, R.drawable.ic_watch, u.tr("打开三星智能穿戴"), u.tr("首次配对时自动查找对应的手表插件"), this::openWear);
        u.insetRule(tools, DesignTokens.SPACE_4);
        u.linkRow(tools, R.drawable.ic_file, u.tr("导入插件 APK"), u.tr("从手机选择手表插件安装包"), () -> pick(null));
        for (String id : ids) {
            if (Catalog.plugin(id)) {
                u.insetRule(tools, DesignTokens.SPACE_4);
                drawAppRow(tools, id);
            }
        }
    }

    private TextView installationCount(String group, int count, int total) {
        String label = String.format(Locale.ROOT, u.tr("%s：%d/%d 已安装"), group, count, total);
        TextView view = u.type(label, 16, u.ink, 550);
        view.setFontFeatureSettings("tnum");
        return view;
    }

    private void addUpdateChoice(LinearLayout row, int icon, String title, String value, Runnable action) {
        LinearLayout choice = u.column();
        choice.setMinimumHeight(u.dp(56));
        u.pad(choice, 0, DesignTokens.SPACE_1);
        LinearLayout heading = u.row();
        heading.addView(u.tile(icon, 24, u.accent, u.accentSoft), u.dp(24), u.dp(24));
        u.gap(heading, DesignTokens.SPACE_2);
        u.weight(heading, u.type(title, 15, u.ink, 550));
        heading.addView(u.icon(R.drawable.ic_arrow, 14, u.tertiary), u.dp(14), u.dp(14));
        choice.addView(heading);
        u.gap(choice, DesignTokens.SPACE_1);
        choice.addView(u.controls.description(value, 13));
        u.tappable(choice, android.graphics.Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, action);
        availability(choice, !busy && pendingAuthRequest == 0);
        row.addView(choice, new LinearLayout.LayoutParams(0, CompanionUi.MATCH, 1f));
    }

    private void drawPaused(Transfers.PausedDownload paused) {
        u.gap(page, DesignTokens.SPACE_4);
        LinearLayout box = u.panel(u.warningSoft, u.warningBorder, DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        page.addView(box);
        LinearLayout top = u.row();
        box.addView(top);
        top.addView(appBadge(paused.id, 36, u.warning, u.surface, apps.installed(paused.id)), u.dp(36), u.dp(36));
        u.gap(top, DesignTokens.SPACE_3);
        LinearLayout infoCol = u.column();
        u.weight(top, infoCol);
        infoCol.addView(u.type(u.tr("已暂停下载") + " · " + u.tr(apps.title(paused.id)), 16, u.ink, 600));
        u.gap(infoCol, 3);
        String progressText = (paused.done == 0 ? "0 B" : NetworkMonitor.formatBytes(paused.done))
                + (paused.size > 0 ? " / " + NetworkMonitor.formatBytes(paused.size) : "")
                + " · 保留断点续传数据";
        infoCol.addView(u.mono(progressText, 12, u.muted));
        u.gap(box, DesignTokens.SPACE_3);
        boolean sideBySide = u.wideForArtwork();
        LinearLayout actions = sideBySide ? u.row() : u.column();
        box.addView(actions);
        Button resume = u.button(u.tr("继续下载"), R.drawable.ic_update, true, () -> resumePausedDownload(paused));
        Button discard = u.button(u.tr("清除续传"), 0, false, () -> {
            if (!free()) return;
            if (paused.done > 0) {
                u.modal(u.tr("清除续传数据"), u.tr("已下载的断点数据将被删除，下次需重新开始下载。"))
                        .negative(u.tr("取消"), null)
                        .positive(u.tr("确认清除"), () -> { transfers.discardPaused(paused); render(); })
                        .show();
            } else {
                transfers.discardPaused(paused);
                render();
            }
        });
        availability(resume, !busy);
        availability(discard, !busy);
        if (sideBySide) actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.addView(sideBySide ? discard : resume);
        u.gap(actions, DesignTokens.SPACE_2);
        actions.addView(sideBySide ? resume : discard);
    }
    private void drawAppGroup(String heading, List<String> ids) {
        u.section(page, heading);
        LinearLayout list = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        page.addView(list);
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) u.insetRule(list, DesignTokens.SPACE_4);
            drawAppRow(list, ids.get(i));
        }
    }
    private void drawPending() {
        u.gap(page, DesignTokens.SPACE_4);
        String id = apps.prefs.getString("ready.id", "");
        LinearLayout ready = u.panel(u.goodSoft, u.goodBorder, DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        page.addView(ready);
        LinearLayout top = u.row();
        ready.addView(top);
        top.addView(appBadge(id, 36, u.good, u.surface, apps.installed(id)), u.dp(36), u.dp(36));
        u.gap(top, DesignTokens.SPACE_3);
        LinearLayout infoCol = u.column();
        u.weight(top, infoCol);
        infoCol.addView(u.type(u.tr("待安装") + " · " + u.tr(apps.title(id)), 16, u.ink, 600));
        u.gap(infoCol, 3);
        String version = apps.prefs.getString("ready.version", "");
        String source = apps.prefs.getString("ready.source", "");
        infoCol.addView(u.mono(source.isEmpty() ? version : version + " · " + source, 13, u.muted));
        u.gap(ready, DesignTokens.SPACE_3);
        boolean sideBySide = u.wideForArtwork();
        LinearLayout actions = sideBySide ? u.row() : u.column();
        ready.addView(actions);
        Button install = u.button(u.tr("继续安装"), R.drawable.ic_check, true, this::installReady);
        Button discard = u.button(u.tr("清除暂存"), 0, false, () -> {
            if (!free()) return;
            u.modal(u.tr("清除暂存安装包"), u.tr("已下载并校验的安装包将被删除，如需安装需重新下载。"))
                    .negative(u.tr("取消"), null)
                    .positive(u.tr("确认清除"), () -> { transfers.discard(); render(); })
                    .show();
        });
        availability(install, !busy);
        availability(discard, !busy);
        if (sideBySide) actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.addView(sideBySide ? discard : install);
        u.gap(actions, DesignTokens.SPACE_2);
        actions.addView(sideBySide ? install : discard);
    }
    private int appIcon(String id) {
        if (Catalog.WEAR.equals(id)) return R.drawable.ic_watch;
        if (Catalog.HEALTH.equals(id) || Catalog.MONITOR.equals(id) || Catalog.HEALTH_SERVICE.equals(id)) return R.drawable.ic_heart;
        if (Catalog.SMART_SWITCH.equals(id)) return R.drawable.ic_update;
        if (Catalog.SAMSUNG_PAY.equals(id)) return R.drawable.ic_card;
        if (Catalog.OS.equals(id)) return R.drawable.ic_layers;
        return R.drawable.ic_plugin;
    }
    private FrameLayout appBadge(String id, int sizeDp, int fallbackFg, int fallbackBg, PackageInfo local) {
        FrameLayout tile = u.tile(appIcon(id), sizeDp, fallbackFg, fallbackBg);
        if (id != null && !id.isEmpty()) {
            int sizePx = u.dp(sizeDp);
            int radiusPx = u.dp(sizeDp >= 40 ? 11 : 10);
            AppIcons.bind(this, apps.pm, tile, id, local, sizePx, radiusPx, u.border, workers, main);
        }
        return tile;
    }
    private String installedVersion(PackageInfo local) {
        return local.versionName == null || local.versionName.isEmpty() ? Long.toString(local.getLongVersionCode()) : local.versionName;
    }
    private String purpose(String id) {
        if (Catalog.WEAR.equals(id)) return u.tr("配对和管理手表");
        if (Catalog.HEALTH.equals(id)) return u.tr("查看运动和睡眠记录");
        if (Catalog.OS.equals(id)) return u.tr("连接国行手表");
        if (Catalog.HEALTH_SERVICE.equals(id)) return u.tr("支持 AI 拍照识餐");
        if (Catalog.MONITOR.equals(id)) return u.tr("测血压和心电图（限部分地区和机型）");
        if (Catalog.SMART_SWITCH.equals(id)) return u.tr("换机时迁移数据");
        if (Catalog.SAMSUNG_PAY.equals(id)) return u.tr("管理交通卡和门禁卡");
        return u.tr("连接对应型号的手表");
    }
    private enum AppAction {
        SOURCE("换源查找"), CHECK("检查"), RETRY("重试"), RECHECK("重新检查"), DOWNLOAD("下载"), VERIFY("下载更新");
        final String label;
        AppAction(String label) { this.label = label; }
    }
    private AppAction rowAction(String id, PackageInfo local, Catalog.Release release) {
        if (release == null) return issues.containsKey(id) ? AppAction.RETRY : AppAction.CHECK;
        if (release.listingOnly) return AppAction.SOURCE;
        if (local == null) return AppAction.DOWNLOAD;
        boolean upToDate = release.code > 0 ? release.code <= local.getLongVersionCode()
                : !release.name.isEmpty() && release.name.equals(local.versionName);
        return upToDate ? AppAction.RECHECK : AppAction.VERIFY;
    }
    private void appAction(String id, AppAction action, Catalog.Release release) {
        switch (action) {
            case SOURCE: findDownloads(id); break;
            case DOWNLOAD: case VERIFY: download(id, release); break;
            default: checkVersions(Collections.singletonList(id));
        }
    }
    private void drawAppRow(LinearLayout list, String id) {
        PackageInfo local = apps.installed(id); Catalog.Release release = releases.get(id);
        String name = u.tr(apps.title(id));
        AppAction action = rowAction(id, local, release);
        LinearLayout item = u.row();
        u.controls.pad(item, DesignTokens.SPACE_1, DesignTokens.SPACE_1, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        list.addView(item);

        LinearLayout detail = u.row();
        u.controls.pad(detail, DesignTokens.SPACE_3, DesignTokens.SPACE_3, DesignTokens.SPACE_2, DesignTokens.SPACE_3);
        detail.setMinimumHeight(u.dp(66));
        u.weight(item, detail);
        int fg = Catalog.HEALTH.equals(id) ? u.good : Catalog.OS.equals(id) ? u.info : u.accent;
        int bg = Catalog.HEALTH.equals(id) ? u.goodSoft : Catalog.OS.equals(id) ? u.infoSoft : u.accentSoft;
        if (u.wideForArtwork()) {
            detail.addView(appBadge(id, 40, fg, bg, local), u.dp(40), u.dp(40));
            u.gap(detail, DesignTokens.SPACE_3);
        }
        LinearLayout label = u.column(); u.weight(detail, label);
        TextView title = u.type(name, 16, u.ink, 600);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setCompoundDrawablesRelative(null, null, u.glyph(R.drawable.ic_arrow, 12, u.tertiary), null);
        title.setCompoundDrawablePadding(u.dp(6));
        label.addView(title, CompanionUi.WRAP, CompanionUi.WRAP);
        u.gap(label, 3);
        String subtitle = local == null ? u.tr("未安装") + " · " + purpose(id) : "本机 " + installedVersion(local);
        TextView subView = u.controls.description(subtitle, 13);
        if (local != null) {
            subView.setMaxLines(2);
            subView.setEllipsize(TextUtils.TruncateAt.END);
        }
        label.addView(subView);
        if (release != null && release.store != null && release.store != selectedStore()) {
            u.gap(label, 5);
            label.addView(u.controls.statusPill("下载来源 · " + release.store.label, u.info, u.infoSoft), CompanionUi.WRAP, CompanionUi.WRAP);
        }
        if (issues.containsKey(id)) {
            u.gap(label, 5);
            label.addView(u.controls.statusPill(u.tr("检查失败，点此查看"), u.warning, u.warningSoft), CompanionUi.WRAP, CompanionUi.WRAP);
        } else if (release != null && release.listingOnly) {
            u.gap(label, 4);
            label.addView(u.type("此来源仅提供详情，可换源查找安装包", 12, u.tertiary, 400));
        } else if (release != null && (!release.name.isEmpty() || release.code > 0)
                && (local == null || !release.name.equals(local.versionName) || release.code > local.getLongVersionCode())) {
            String version = release.name.isEmpty() || (local != null && release.name.equals(local.versionName)) ? "版本号 " + release.code : release.name;
            u.gap(label, 4);
            boolean lowerThanLocal = local != null && release.code > 0 && release.code < local.getLongVersionCode();
            if (lowerThanLocal) {
                boolean cnGalaxy = release.store == Catalog.Store.GALAXY
                        && GalaxyStore.Region.saved(this) == GalaxyStore.Region.CHINA;
                String note = cnGalaxy
                        ? "来源 " + version + "（低于本机，可切国际区或历史回退）"
                        : "来源 " + version + "（低于本机）";
                label.addView(u.type(note, 12, u.tertiary, 400));
            } else {
                label.addView(u.mono("来源 " + version, 12, u.accent));
            }
        }
        detail.setContentDescription(name + "，" + subtitle + "，查看详情和更多操作");
        u.tappable(detail, android.graphics.Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, () -> appSheet(id));
        boolean primaryAction = action == AppAction.DOWNLOAD || action == AppAction.VERIFY;
        Button quick = u.button(u.tr(action.label), 0, primaryAction, () -> appAction(id, action, release));
        u.pad(quick, u.tokens.isCompactScreen() ? 10 : 12, 8);
        quick.setContentDescription((action == AppAction.VERIFY ? "下载并核对更新" : action.label) + " · " + name);
        availability(quick, !busy);
        u.gap(item, DesignTokens.SPACE_1);
        item.addView(quick);
    }
    private void appSheet(String id) {
        UiOverlays.BottomSheet sheet = u.sheet(u.tr(apps.title(id)));
        PackageInfo local = apps.installed(id); Catalog.Release release = releases.get(id);
        LinearLayout metaCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_4, DesignTokens.SPACE_2);
        sheet.body.addView(metaCard, CompanionUi.MATCH, CompanionUi.WRAP);
        u.keyValue(metaCard, u.tr("本机版本"), local == null ? u.tr("未安装") : installedVersion(local));
        u.rule(metaCard);
        u.keyValue(metaCard, u.tr("更新源"), pluginSource(id).isEmpty() ? selectedStore().label : "插件自选源");
        if (release != null && release.store != null && release.store != selectedStore()) {
            u.rule(metaCard);
            u.keyValue(metaCard, u.tr("下载来源"), release.store.label);
        }
        String version = u.tr("尚未取得");
        if (release != null) {
            if (release.code > 0) version = release.name.isEmpty() ? "版本号 " + release.code : release.name + "（" + release.code + "）";
            else if (!release.name.isEmpty()) version = release.name;
            else version = release.listingOnly ? "此来源仅提供详情" : "下载后核对";
        }
        u.rule(metaCard);
        u.keyValue(metaCard, u.tr("来源版本"), version);
        u.rule(metaCard);
        u.keyValue(metaCard, u.tr("包名"), id);
        if (release != null && release.size > 0) {
            u.rule(metaCard);
            u.keyValue(metaCard, u.tr("安装包大小"), NetworkMonitor.formatBytes(release.size));
        }
        if (pluginSource(id).isEmpty()) {
            u.gap(sheet.body, DesignTokens.SPACE_3);
            LinearLayout sourceBar = u.row();
            sourceBar.setBackground(u.shape(u.subtle, DesignTokens.RADIUS_CONTROL, u.border));
            u.controls.pad(sourceBar, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
            sheet.body.addView(sourceBar, CompanionUi.MATCH, CompanionUi.WRAP);
            Catalog.Store activeStore = release != null && release.store != null ? release.store : selectedStore();
            for (Catalog.Store option : Catalog.Store.PRIMARY) {
                boolean active = option == activeStore;
                String shortName = option == Catalog.Store.GALAXY ? "Galaxy" : (option == Catalog.Store.TENCENT ? "应用宝" : "Play");
                TextView chip = u.type(shortName, 12, active ? u.accent : u.muted, active ? 650 : 500);
                chip.setGravity(Gravity.CENTER);
                chip.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
                u.controls.makeTappable(chip, active ? u.surface : android.graphics.Color.TRANSPARENT,
                        DesignTokens.RADIUS_BADGE, active ? u.border : 0, false, false, () -> {
                            sheet.dialog.dismiss();
                            if (!free()) return;
                            apps.prefs.edit().putString("catalog.store", option.key).apply();
                            releases.remove(id);
                            issues.remove(id);
                            checkVersions(Collections.singletonList(id));
                        });
                u.weight(sourceBar, chip);
            }
        }
        if (issues.containsKey(id)) {
            u.gap(sheet.body, DesignTokens.SPACE_3);
            sheet.body.addView(u.controls.inlineAlert(issues.get(id), u.warning, u.warningSoft), CompanionUi.MATCH, CompanionUi.WRAP);
        } else if (release != null && !release.listingOnly && local != null
                && release.code > 0 && release.code < local.getLongVersionCode()) {
            boolean cnGalaxy = release.store == Catalog.Store.GALAXY
                    && GalaxyStore.Region.saved(this) == GalaxyStore.Region.CHINA;
            String hint = cnGalaxy
                    ? u.tr("本机版本更高。可在「更新源」切换三星商店地区，或在下方选择「历史版本回退」")
                    : u.tr("本机版本更高。如需旧版，请选择下方的「历史版本回退」");
            u.gap(sheet.body, DesignTokens.SPACE_3);
            sheet.body.addView(u.controls.inlineAlert(hint, u.info, u.infoSoft), CompanionUi.MATCH, CompanionUi.WRAP);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);
        AppAction action = rowAction(id, local, release);
        sheet.action(R.drawable.ic_update, u.tr(action.label), sourceLabel(id), () -> appAction(id, action, release));
        sheet.action(R.drawable.ic_history, u.tr("历史版本回退"), HistoryCatalog.Source.saved(this).forPackage(id).label + " · " + u.tr("选择并下载旧版本"),
                () -> HistorySheet.show(historyHost, id, HistoryCatalog.Source.saved(this)));
        if (pluginSource(id).isEmpty() && action != AppAction.SOURCE) sheet.action(R.drawable.ic_layers, u.tr("换源查找"), u.tr("查找其他商店提供的安装包"), () -> findDownloads(id));
        if (Catalog.listed(id)) mirrorAction(sheet, id);
        if (Catalog.plugin(id)) sheet.action(R.drawable.ic_update, "设置插件更新源", pluginSource(id).isEmpty() ? "跟随所选商店" : "已保存 HTTPS 来源", () -> editSource(id));
        sheet.action(R.drawable.ic_file, u.tr("从文件选择 APK"), "", () -> pick(id));
        if (local != null) sheet.action(R.drawable.ic_sliders, u.tr("系统权限与后台设置"), "", () -> details(id));
        showSheet(sheet, () -> appSheet(id));
    }

    private void editSource(String id){
        if (!free()) return;
        LinearLayout fields = u.column();
        EditText input = u.controls.styledTextField(
                "https://…",
                apps.prefs.getString("source." + id, ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
        );
        fields.addView(input, CompanionUi.MATCH, CompanionUi.WRAP);
        TextView errorView = u.type("", 12, u.danger, 500);
        errorView.setVisibility(View.GONE);
        u.gap(fields, DesignTokens.SPACE_2);
        fields.addView(errorView, CompanionUi.MATCH, CompanionUi.WRAP);
        UiOverlays.ModalDialog modal = u.modal(
                "插件更新源",
                u.tr("输入最新版 APK 或 .json 版本清单的 HTTPS 地址。留空时使用首页所选商店")
        );
        modal.content(fields)
                .negative("取消", null)
                .positive("保存", false, () -> {
                    String value = input.getText().toString().trim();
                    try {
                        if (!value.isEmpty()) Catalog.https(value);
                        apps.prefs.edit().putString("source." + id, value).apply();
                        releases.remove(id);
                        issues.remove(id);
                        modal.dialog.dismiss();
                        render();
                    } catch (Exception e) {
                        errorView.setText("请输入完整的 HTTPS 地址");
                        errorView.setVisibility(View.VISIBLE);
                        input.setBackground(u.tokens.shape(u.subtle, DesignTokens.RADIUS_CONTROL, u.danger));
                    }
                })
                .show();
    }
    private void checkVersions(List<String> ids) {
        if (!free() || ids.isEmpty()) return;
        Catalog.Store store = selectedStore();
        boolean includesStore = ids.stream().anyMatch(id -> pluginSource(id).isEmpty());
        int count = ids.size(); int[] pending = {count}, ok = {0};
        begin("正在检查版本…", false); setProgress("检查版本 · 共 " + count + " 项", 0);
        Map<String, Long> installedCodes = new LinkedHashMap<>();
        Map<String, Long> galaxyBatch = new LinkedHashMap<>();
        for (String id : ids) {
            PackageInfo local = apps.installed(id);
            long installedCode = local == null ? -1 : local.getLongVersionCode();
            installedCodes.put(id, installedCode);
            if (store == Catalog.Store.GALAXY && pluginSource(id).isEmpty() && installedCode > 0) {
                galaxyBatch.put(id, installedCode);
            }
        }
        if (galaxyBatch.size() > 1) {
            workers.execute(() -> {
                Map<String, Catalog.Release> batchFound = Collections.emptyMap();
                try { batchFound = Catalog.checkGalaxyBatch(getApplicationContext(), galaxyBatch); }
                catch (Exception ignored) { /* Fall back to per-app lookup below. */ }
                final Map<String, Catalog.Release> foundMap = batchFound;
                ui(() -> {
                    List<String> remaining = new ArrayList<>();
                    for (String id : ids) {
                        Catalog.Release batchRelease = foundMap.get(id);
                        if (batchRelease != null) {
                            if (!batchRelease.iconUrl.isEmpty()) {
                                AppIcons.rememberIconUrl(MainActivity.this, id, batchRelease.iconUrl);
                                AppIcons.refreshFromRememberedUrl(MainActivity.this, id, apps.installed(id), workers, main);
                            }
                            releases.put(id, batchRelease); issues.remove(id); ok[0]++; pending[0]--;
                        } else {
                            remaining.add(id);
                        }
                    }
                    if (remaining.isEmpty()) {
                        if (includesStore) apps.prefs.edit().putLong("checked." + store.key, System.currentTimeMillis()).apply();
                        finishCheck(store, ok[0], count);
                    } else {
                        setProgress("检查版本 · 剩余 " + pending[0] + " 项", 100 * (count - pending[0]) / count);
                        checkIndividualVersions(remaining, installedCodes, store, includesStore, count, pending, ok);
                    }
                });
            });
            return;
        }
        checkIndividualVersions(ids, installedCodes, store, includesStore, count, pending, ok);
    }
    private void checkIndividualVersions(List<String> ids, Map<String, Long> installedCodes, Catalog.Store store,
                                         boolean includesStore, int count, int[] pending, int[] ok) {
        for (String id : ids) {
            String source = pluginSource(id);
            long installedCode = installedCodes.getOrDefault(id, -1L);
            workers.execute(() -> {
                Catalog.Release result = null; String problem = null;
                try { result = Catalog.checkPreferred(getApplicationContext(), id, source, store, installedCode); }
                catch (Exception e) { problem = NetworkErrors.message(e, I18n.resolve(getApplicationContext())); }
                final Catalog.Release found = result; final String reason = problem;
                ui(() -> {
                    if (found != null) {
                        if (!found.iconUrl.isEmpty()) {
                            AppIcons.rememberIconUrl(MainActivity.this, id, found.iconUrl);
                            AppIcons.refreshFromRememberedUrl(MainActivity.this, id, apps.installed(id), workers, main);
                        }
                        releases.put(id, found); issues.remove(id); ok[0]++;
                    }
                    else { releases.remove(id); issues.put(id, u.tr("检查失败") + " · " + reason); }
                    if (--pending[0] == 0) {
                        if (includesStore) apps.prefs.edit().putLong("checked." + store.key, System.currentTimeMillis()).apply();
                        finishCheck(store, ok[0], count);
                    } else setProgress("检查版本 · 剩余 " + pending[0] + " 项", 100 * (count - pending[0]) / count);
                });
            });
        }
    }
    private void finishCheck(Catalog.Store store, int succeeded, int count) {
        DiagnosticReport.record(this, "check " + store.name() + " ok=" + succeeded + " total=" + count);
        finishWork();
        note("已取得 " + succeeded + " / " + count + " 项来源信息");
    }
    private void findDownloads(String id) {
        Catalog.Release current = releases.get(id);
        findDownloads(id, current == null || current.store == null ? selectedStore() : current.store);
    }
    private void findDownloads(String id, Catalog.Store from) {
        if (!free()) return;
        EnumMap<Catalog.Store,Catalog.Release> files = new EnumMap<>(Catalog.Store.class);
        EnumMap<Catalog.Store,String> problems = new EnumMap<>(Catalog.Store.class);
        PackageInfo installed = apps.installed(id);
        long code = installed == null ? -1 : installed.getLongVersionCode();
        EnumSet<Catalog.Store> choices = Catalog.Store.alternatives(id, from, true);
        int[] pending = {choices.size()};
        begin("正在检查其他来源…", false);
        for (Catalog.Store store : choices) workers.execute(() -> {
            Catalog.Release found = null; String reason = "";
            try { found = Catalog.check(getApplicationContext(), id, "", store, code); }
            catch (Exception e) { reason = NetworkErrors.message(e, I18n.resolve(getApplicationContext())); }
            final Catalog.Release result = found; final String problem = reason;
            ui(() -> {
                if (result != null) files.put(store, result); else problems.put(store, problem);
                if (--pending[0] == 0) { finishWork(); downloadChoices(id, from, files, problems); }
            });
        });
    }
    private void downloadChoices(String id, Catalog.Store from, Map<Catalog.Store,Catalog.Release> files, Map<Catalog.Store,String> problems) {
        UiOverlays.BottomSheet sheet = u.sheet(apps.title(id) + " · 下载来源");
        for (Catalog.Store store : Catalog.Store.values()) {
            Catalog.Release file = files.get(store);
            if (file == null) {
                if (problems.containsKey(store)) sheet.step(store.label, problems.get(store));
                continue;
            }
            String version = file.name.isEmpty() ? "版本待核对" : file.name;
            if (file.code > 0) version = file.name.isEmpty() ? "版本号 " + file.code : file.name + "（" + file.code + "）";
            AppAction action = rowAction(id, apps.installed(id), file);
            if (file.listingOnly) sheet.step(store.label, u.tr("此来源仅提供详情"));
            else if (action == AppAction.RECHECK) sheet.step(store.label, version + " · 本机已是该版本或更高");
            else sheet.action(R.drawable.ic_update, "从" + store.label + "下载", version, () -> requestDownload(id, file, store.label));
        }
        if (Catalog.listed(id)) mirrorAction(sheet, id);
        sheet.action(R.drawable.ic_update, "重新查找", "", () -> findDownloads(id, from));
        showSheet(sheet, () -> downloadChoices(id, from, files, problems));
    }
    private void launchApkMirror(String id) {
        if (!free()) return;
        try {
            mirrorDialog = ApkMirror.show(u, id, file -> requestDownload(id, file, Catalog.Store.APKMIRROR.label), () -> pick(id));
        } catch (RuntimeException unavailable) {
            message("无法打开 APKMirror", "请检查系统 WebView，或在应用详情中选择本地 APK。");
        }
    }
    private void mirrorAction(UiOverlays.BottomSheet sheet, String id) {
        sheet.action(R.drawable.ic_layers, u.tr("在 APKMirror 选包"), u.tr("选择手机版完整 APK，按网页提示完成验证"), () -> launchApkMirror(id));
    }
    private void pick(String id){if(!free())return;pickId=id;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{startActivityForResult(i,PICK);}catch(RuntimeException e){message("无法选择文件","请启用手机的系统文件选择器。");}}
    private void download(String id,Catalog.Release release){ requestDownload(id, release, sourceLabel(id)); }
    private void requestDownload(String id, Catalog.Release release, String source) {
        if (!free()) return;
        if (networkMonitor != null && networkMonitor.shouldPauseForMetered()) {
            u.modal(u.tr("仅非计费网络下载"),
                    "当前处于移动数据或计费网络，且已开启「仅非计费网络下载」。你可以取消等待 Wi-Fi，或先暂存断点信息。")
                    .negative(u.tr("取消"), null)
                    .positive("暂存并等待非计费网络", () -> stage(id, release, null, source))
                    .show();
            return;
        }
        if (networkMonitor != null && networkMonitor.shouldConfirmBeforeDownload()) {
            String estSize = release != null && release.size > 0 ? NetworkMonitor.formatBytes(release.size) : "未知大小";
            String detail = "当前正在使用移动数据或计费网络。\n应用数量：1 个应用（" + u.tr(apps.title(id)) + "）\n预计大小：" + estSize + "\n是否继续下载？";
            u.modal(u.tr("移动数据下载确认"), detail)
                    .negative(u.tr("取消"), null)
                    .positive(u.tr("继续下载"), () -> stage(id, release, null, source))
                    .show();
            return;
        }
        stage(id, release, null, source);
    }
    private void resumePausedDownload(Transfers.PausedDownload paused) {
        if (!free()) return;
        if (networkMonitor != null && networkMonitor.shouldPauseForMetered()) {
            message(u.tr("仅非计费网络下载"), "当前仍处于计费网络，请切换至非计费网络（如 Wi-Fi）后继续，或在设置中关闭此限制。");
            return;
        }
        if (networkMonitor != null && networkMonitor.shouldConfirmBeforeDownload()) {
            long remain = paused.size > paused.done ? paused.size - paused.done : -1L;
            String detail = "当前正在使用移动数据或计费网络。\n应用数量：1 个应用（" + u.tr(apps.title(paused.id)) + "）\n剩余预计大小："
                    + NetworkMonitor.formatBytes(remain) + "\n是否继续断点续传？";
            u.modal(u.tr("移动数据下载确认"), detail)
                    .negative(u.tr("取消"), null)
                    .positive(u.tr("继续下载"), () -> runResume(paused))
                    .show();
            return;
        }
        runResume(paused);
    }
    private void runResume(Transfers.PausedDownload paused) {
        String description = "正在继续下载";
        begin(description, true);
        final AtomicBoolean cancel = cancellation;
        Transfers.Progress report = (done, total) -> {
            if (cancel.get()) throw new CancellationException();
            int percent = total > 0 ? (int) Math.min(100, done * 100L / total) : -1;
            String label = total > 0 ? description + "  " + percent + "%" : description + "  " + done / 1048576 + " MB";
            ui(() -> { if (cancellation == cancel && !cancel.get()) setProgress(label, percent); });
        };
        workers.execute(() -> {
            try {
                transfers.resume(paused, networkMonitor, report);
                DiagnosticReport.record(this, "resume verified");
                ui(() -> { finishWork(); if (hasWindowFocus()) launchInstaller(); else note("安装包已校验，可点继续安装"); });
            } catch (Transfers.PausedOnMeteredException e) {
                ui(() -> { finishWork(); note(e.getMessage()); });
            } catch (CancellationException e) {
                ui(() -> { finishWork(); note("已取消"); });
            } catch (Exception e) {
                DiagnosticReport.record(this, "resume failed " + e.getClass().getSimpleName());
                ui(() -> { finishWork(); message(u.tr("继续下载失败"), NetworkErrors.message(e, u.language)); });
            }
        });
    }
    private void stage(String id,Catalog.Release release,Uri uri,String source){
        String description=uri==null?"正在下载":"正在导入";begin(description,true);final AtomicBoolean cancel=cancellation;
        Transfers.Progress report = (done, total) -> {
            if (cancel.get()) throw new CancellationException();
            int percent = total > 0 ? (int) Math.min(100, done * 100L / total) : -1;
            String label = total > 0 ? description + "  " + percent + "%" : description + "  " + done / 1048576 + " MB";
            ui(() -> { if (cancellation == cancel && !cancel.get()) setProgress(label, percent); });
        };
        workers.execute(()->{try{
            if(uri!=null)transfers.importFile(uri,id,report);else transfers.download(id,release,source,networkMonitor,report);
            DiagnosticReport.record(this, uri == null ? "download verified" : "import verified");
            ui(()->{finishWork();if(hasWindowFocus())launchInstaller();else note("安装包已校验，可点继续系统安装");});
        }catch(Transfers.PausedOnMeteredException e){
            ui(()->{finishWork();note(e.getMessage());});
        }catch(CancellationException e){ui(()->{finishWork();note("已取消");});}
        catch(Exception e){
            DiagnosticReport.record(this, (uri == null ? "download" : "import") + " failed " + e.getClass().getSimpleName());
            ui(()->{finishWork();
            if (uri == null && pluginSource(id).isEmpty()) {
                u.modal(u.tr("下载未完成"), NetworkErrors.message(e, u.language))
                        .negative("关闭", null)
                        .positive("换源查找", () -> findDownloads(id, release.store == null ? selectedStore() : release.store))
                        .show();
            }
            else message("安装包处理结果", uri == null ? NetworkErrors.message(e, u.language) : error(e));});}});
    }
    private void installReady(){
        if(!free())return;File f=transfers.pending();if(f==null){note("暂存文件已清理，请重新下载");render();return;}
        boolean allowDowngrade = apps.prefs.getBoolean("ready.downgrade", false);
        String packageId = apps.prefs.getString("ready.id", "");
        begin("正在核对待安装文件…",false);workers.execute(()->{try{apps.verify(f,packageId,null,allowDowngrade);ui(()->{finishWork();launchInstaller();});}
            catch(Exception e){ui(()->{transfers.discardIfCurrent(f.getName(), packageId);finishWork();message("安装包处理结果",error(e));});}});
    }
    private void launchInstaller(){
        File f=transfers.pending();if(f==null){render();return;}
        String id = apps.prefs.getString("ready.id", "");
        boolean allowDowngrade = apps.prefs.getBoolean("ready.downgrade", false);
        InstallerEngine.Mode mode = InstallerEngine.savedMode(this);
        if (mode == InstallerEngine.Mode.THIRD_PARTY) {
            if (InstallerEngine.savedThirdPartyPackage(this).isEmpty()) {
                installerSheet();
                return;
            }
            try {
                InstallerEngine.install(this, f, id, mode, allowDowngrade);
            } catch (Exception e) {
                message("第三方安装器交接", error(e));
            }
            return;
        }
        if (mode == InstallerEngine.Mode.SHIZUKU || mode == InstallerEngine.Mode.DHIZUKU || mode == InstallerEngine.Mode.ROOT) {
            begin("正在通过 " + u.tr(mode.labelZh) + "…", false);
            workers.execute(() -> {
                try {
                    InstallerEngine.install(this, f, id, mode, allowDowngrade);
                    if (mode == InstallerEngine.Mode.ROOT) {
                        transfers.discardIfCurrent(f.getName(), id);
                    }
                    ui(() -> {
                        finishWork();
                        note(mode == InstallerEngine.Mode.ROOT ? "Root 静默安装完成" : "已提交静默安装会话");
                    });
                } catch (Exception e) {
                    ui(() -> {
                        finishWork();
                        u.modal(u.tr(mode.labelZh) + "失败", error(e))
                                .negative(u.tr("关闭"), null)
                                .positive("切换安装器", this::installerSheet)
                                .show();
                    });
                }
            });
            return;
        }
        if(!apps.pm.canRequestPackageInstalls()){
            u.modal("允许助手发起安装", "在系统页面打开“允许此来源的应用”。返回后由 Android 显示安装确认。")
                    .negative("稍后", null)
                    .positive("打开设置", () -> {
                        try {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), SOURCES);
                        } catch (RuntimeException e) {
                            details(getPackageName());
                        }
                    })
                    .show();
            return;
        }
        if (f.isDirectory()) {
            begin("正在准备分包安装…", false);
            workers.execute(() -> {
                try { InstallerEngine.install(this, f, id, InstallerEngine.Mode.STANDARD, allowDowngrade); ui(this::finishWork); }
                catch (Exception e) { ui(() -> { finishWork(); message("分包安装", error(e)); }); }
            });
            return;
        }
        Uri uri=ApkProvider.uri(f.getName());Intent install=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,ApkProvider.TYPE);
        install.setClipData(ClipData.newRawUri("APK",uri));install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);go(install);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);
        if (request == DiagnosticReport.CREATE_DOCUMENT && result == RESULT_OK) {
            Uri target = data == null ? null : data.getData();
            workers.execute(() -> {
                try {
                    DiagnosticReport.save(getApplicationContext(), target);
                    toast(u.tr("日志已导出"));
                } catch (java.io.IOException | RuntimeException failure) {
                    toast(u.tr("导出失败，请重新选择保存位置"));
                }
            });
        }
        if(request==PICK && result==RESULT_OK && data!=null && data.getData()!=null && !busy)stage(pickId,null,data.getData(),"本地文件");
        if(request==SOURCES && apps.pm.canRequestPackageInstalls() && !busy)installReady();
    }

    private int shizuku(){try{if(!Shizuku.pingBinder())return 0;if(Shizuku.isPreV11()||Shizuku.getVersion()<13)return 1;
        return Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED?3:2;}catch(RuntimeException e){return 0;}}
    private void drawAccess() {
        int status = shizuku();
        String[] states = {"未连接", "版本过低", "等待授权", "已授权"};
        String[] hints = {u.tr("批量授权前，请用无线调试或 Root 启动 Shizuku"), u.tr("请将 Shizuku 更新至 13 或更高版本并重新启动"),
                u.tr("选好应用后点「一键配置权限」，按提示允许使用 Shizuku"), u.tr("勾选应用，点「一键配置权限」后查看结果")};
        u.gap(page, DesignTokens.SPACE_4);
        LinearLayout statusBox = u.controls.heroCard();
        page.addView(statusBox);
        LinearLayout state = u.row();
        statusBox.addView(state);
        int statusFg = status == 3 ? u.good : (status == 2 ? u.info : u.accent);
        int statusBg = status == 3 ? u.goodSoft : (status == 2 ? u.infoSoft : u.accentSoft);
        state.addView(u.tile(R.drawable.ic_shield, 44, statusFg, statusBg), u.dp(44), u.dp(44));
        u.gap(state, DesignTokens.SPACE_3);
        LinearLayout reading = u.column();
        u.weight(state, reading);
        reading.addView(u.type(u.tr("Shizuku 授权通道"), 13, u.muted, 550));
        u.gap(reading, 2);
        reading.addView(u.type(states[status], 22, u.ink, 700));
        u.gap(statusBox, DesignTokens.SPACE_3);
        statusBox.addView(u.controls.description(hints[status], 14));
        if (status < 2) {
            u.gap(statusBox, DesignTokens.SPACE_4);
            boolean hasManager = apps.pm.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null;
            statusBox.addView(u.button(hasManager ? "打开 Shizuku" : "查看启动指南", 0, true, this::openShizuku), CompanionUi.WRAP, CompanionUi.WRAP);
        }
        EditionCapabilities.drawRootAccessSection(this, page, u);
        guides.drawSection(page);

        u.section(page, u.tr("选择应用"));
        LinearLayout targets = u.controls.surfaceCard(DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        List<String> selectable = new ArrayList<>(); boolean hasInstalled = false;
        for (String id : apps.ids()) {
            if (!PermissionRules.supports(id)) continue;
            PackageInfo local = apps.installed(id);
            if (local == null) continue;
            if (hasInstalled) u.insetRule(targets, DesignTokens.SPACE_4);
            hasInstalled = true;
            if (apps.trusted(local)) {
                selectable.add(id);
                LinearLayout appRow = u.row();
                u.pad(appRow, DesignTokens.SPACE_1, 2);
                targets.addView(appRow, CompanionUi.MATCH, CompanionUi.WRAP);
                CheckBox choice = u.controls.styledCheckBox(
                        u.tr(apps.title(id)),
                        apps.prefs.getBoolean("selected." + id, true),
                        (button, on) -> {
                            apps.prefs.edit().putBoolean("selected." + id, on).apply();
                            updateGrantButton(status, selectable);
                        }
                );
                u.weight(appRow, choice);
                ImageButton infoButton = u.iconButton(
                        R.drawable.ic_sliders,
                        u.tr(apps.title(id)) + " · " + u.tr("系统权限与后台设置") + " · " + installedVersion(local),
                        () -> details(id));
                appRow.addView(infoButton, u.dp(DesignTokens.TOUCH_MIN), u.dp(DesignTokens.TOUCH_MIN));
            } else {
                LinearLayout identity = u.column();
                u.pad(identity, DesignTokens.SPACE_3, DesignTokens.SPACE_2);
                targets.addView(identity);
                identity.addView(u.type(u.tr(apps.title(id)), 16, u.ink, 600));
                u.gap(identity, DesignTokens.SPACE_1);
                identity.addView(u.controls.statusPill("签名待核对，暂不可批量配置", u.warning, u.warningSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                if (Catalog.plugin(id)) u.linkRow(targets, R.drawable.ic_shield, "核对插件签名", "", () -> reviewTrust(id));
                u.linkRow(targets, R.drawable.ic_sliders, u.tr("系统权限与后台设置"), "版本 " + installedVersion(local), () -> details(id));
            }
        }
        if (hasInstalled) {
            page.addView(targets);
        } else {
            page.addView(u.controls.emptyStateCard(
                    R.drawable.ic_watch,
                    "还未检测到可配置的配对组件",
                    "请先在首页安装三星智能穿戴、三星健康或对应表款插件。",
                    "前往安装配套应用",
                    () -> switchToTab(0)
            ));
        }

        u.section(page, u.tr("配置内容"));
        LinearLayout settings = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_4);
        page.addView(settings);
        settings.addView(u.type(u.tr("推荐配置"), 13, u.accent, 650));
        u.gap(settings, DesignTokens.SPACE_1);
        settings.addView(u.type(u.tr("允许所选应用连接手表和发送通知。旧版蓝牙扫描还需定位权限"), 13, u.muted, 400));
        u.gap(settings, DesignTokens.SPACE_2);
        u.rule(settings);
        accessSwitch(settings, "允许手表读取手机通知", "让穿戴应用或插件读取微信等通知并转发到手表", "mirror");
        u.rule(settings);
        accessSwitch(settings, "同步配置通用后台保活", "允许所选应用在后台运行，减少锁屏后断连和漏收通知", "keepAlive", true);
        u.gap(settings, DesignTokens.SPACE_2);
        settings.addView(u.type(u.tr("按需开启"), 13, u.muted, 650));
        u.gap(settings, DesignTokens.SPACE_1);
        u.rule(settings);
        accessSwitch(settings, "允许三星健康记录身体活动", "识别走路、跑步等活动，帮助记录步数", PermissionRules.Extra.MOTION.key);
        u.rule(settings);
        accessSwitch(settings, "位置信息", "记录运动路线时，允许所选应用获取手机位置", PermissionRules.Extra.LOCATION.key);
        u.rule(settings);
        accessSwitch(settings, "电话状态与通讯录", "在手表上查看来电人姓名和手机联系人", PermissionRules.Extra.CALLS.key);
        u.rule(settings);
        accessSwitch(settings, "身体传感器", "允许所选应用读取心率等身体传感器数据", PermissionRules.Extra.SENSORS.key);
        u.gap(settings, DesignTokens.SPACE_3);
        grantButton = u.button(u.tr("一键配置权限"), R.drawable.ic_shield, true, this::startAccess);
        settings.addView(grantButton, CompanionUi.MATCH, CompanionUi.WRAP);
        updateGrantButton(status, selectable);

        drawNotificationListenerSection(status);

        String result = apps.prefs.getString("result", "");
        if (!result.isEmpty()) {
            u.section(page, "最近配置结果");
            LinearLayout report = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_4);
            page.addView(report);
            LinearLayout headerRow = u.row();
            report.addView(headerRow, CompanionUi.MATCH, CompanionUi.WRAP);
            u.weight(headerRow, u.mono(since("configured"), 12, u.tertiary));
            Button toggleReport = u.controls.ghostButton(
                    u.tr(recentResultExpanded ? "收起" : "展开"), 0,
                    () -> { recentResultExpanded = !recentResultExpanded; render(); });
            u.pad(toggleReport, 10, 4);
            headerRow.addView(toggleReport, CompanionUi.WRAP, CompanionUi.WRAP);
            u.gap(headerRow, DesignTokens.SPACE_1);
            Button clearReport = u.controls.ghostButton(u.tr("清空"), 0, () -> {
                apps.prefs.edit().remove("result").remove("configured").apply();
                render();
            });
            u.pad(clearReport, 10, 4);
            headerRow.addView(clearReport, CompanionUi.WRAP, CompanionUi.WRAP);
            if (recentResultExpanded) {
                u.gap(report, DesignTokens.SPACE_2);
                LinearLayout reportBody = u.controls.card(u.subtle, 0, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
                TextView detail = u.type(result, 14, u.ink, 400);
                detail.setTextIsSelectable(true);
                reportBody.addView(detail);
                report.addView(reportBody, CompanionUi.MATCH, CompanionUi.WRAP);
            }
        }
    }
    private void accessSwitch(LinearLayout settings, String label, String explanation, String key) {
        accessSwitch(settings, label, explanation, key, false);
    }
    private void accessSwitch(LinearLayout settings, String label, String explanation, String key, boolean defaultValue) {
        LinearLayout row = u.controls.switchRow(
                u.tr(label),
                u.tr(explanation),
                apps.prefs.getBoolean(key, defaultValue),
                (view, on) -> apps.prefs.edit().putBoolean(key, on).apply()
        );
        settings.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
    }
    private void drawNotificationListenerSection(int shizukuStatus) {
        u.section(page, u.tr("系统通知使用权"));
        LinearLayout card = u.controls.surfaceCard(DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        page.addView(card);
        boolean rootReady = EditionCapabilities.canToggleNotificationListenerWithRoot();
        String channelHint;
        if (rootReady && shizukuStatus == 3) {
            channelHint = u.tr("通过 Root 或 Shizuku 选择哪些应用可以读取通知");
        } else if (rootReady) {
            channelHint = u.tr("通过 Root 选择哪些应用可以读取通知");
        } else if (shizukuStatus == 3) {
            channelHint = u.tr("通过 Shizuku 选择哪些应用可以读取通知");
        } else if (shizukuStatus == 2) {
            channelHint = u.tr("点下方开关，按提示授权 Shizuku 后即可生效");
        } else {
            channelHint = u.tr("启动 Shizuku 后可在这里设置，也可直接前往系统设置");
        }
        card.addView(u.type(channelHint, 13, u.muted, 400));

        int rendered = 0;
        for (String id : apps.ids()) {
            if (!PermissionRules.canMirror(id)) continue;
            PackageInfo local = apps.installed(id);
            if (local == null) continue;
            List<ComponentName> listeners = apps.listeners(id);
            if (listeners.isEmpty()) continue;
            boolean trusted = apps.trusted(local);
            String appTitle = apps.title(id);
            for (ComponentName component : listeners) {
                u.gap(card, DesignTokens.SPACE_2);
                u.rule(card);
                u.gap(card, DesignTokens.SPACE_2);
                rendered++;
                boolean enabled = apps.listenerEnabled(component);
                boolean togglingThis = component.flattenToString().equals(togglingListenerKey);
                LinearLayout row = u.row();
                row.setMinimumHeight(u.dp(56));
                card.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
                if (u.wideForArtwork()) {
                    row.addView(appBadge(id, 36, enabled ? u.good : u.accent, enabled ? u.goodSoft : u.accentSoft, local), u.dp(36), u.dp(36));
                    u.gap(row, DesignTokens.SPACE_3);
                }
                LinearLayout info = u.column();
                u.weight(row, info);
                String displayTitle = listeners.size() > 1
                        ? appTitle + " · " + shortClassName(component)
                        : appTitle;
                info.addView(u.type(displayTitle, 15, u.ink, 600));
                u.gap(info, DesignTokens.SPACE_1);
                TextView pill = !trusted
                        ? u.controls.statusPill("签名待核对", u.warning, u.warningSoft)
                        : togglingThis
                                ? u.controls.statusPill(u.tr("切换中…"), u.info, u.infoSoft)
                        : (enabled
                                ? u.controls.statusPill("已开启", u.good, u.goodSoft)
                                : u.controls.statusPill("未开启", u.muted, u.subtle));
                info.addView(pill, CompanionUi.WRAP, CompanionUi.WRAP);
                u.gap(row, DesignTokens.SPACE_2);
                Switch toggle = u.controls.styledSwitch("", enabled, (view, targetState) ->
                        onToggleNotificationListener(id, component, targetState, trusted, shizukuStatus));
                toggle.setContentDescription(displayTitle + " 通知使用权");
                toggle.setMinimumWidth(u.dp(DesignTokens.TOUCH_MIN));
                toggle.setEnabled(!busy && pendingAuthRequest == 0 && !togglingThis);
                row.addView(toggle, CompanionUi.WRAP, CompanionUi.WRAP);
            }
        }
        if (rendered == 0) {
            u.gap(card, DesignTokens.SPACE_2);
            card.addView(u.type(u.tr("请先安装支持读取通知的三星智能穿戴或手表插件"), 13, u.tertiary, 400));
        }
        u.gap(card, DesignTokens.SPACE_2);
        u.rule(card);
        u.gap(card, DesignTokens.SPACE_1);
        u.linkRow(card, R.drawable.ic_sliders, u.tr("打开系统通知使用权页面"), u.tr("在系统设置中查看或更改通知使用权"),
                () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
    }
    private static String shortClassName(ComponentName component) {
        String className = component.getClassName();
        int dot = className.lastIndexOf('.');
        return dot >= 0 && dot + 1 < className.length() ? className.substring(dot + 1) : className;
    }
    private void onToggleNotificationListener(String id, ComponentName component, boolean enable,
                                              boolean trusted, int shizukuStatus) {
        if (!trusted) {
            render();
            if (Catalog.plugin(id)) {
                reviewTrust(id);
            } else {
                note("请先核对应用签名后再切换通知使用权");
            }
            return;
        }
        if (EditionCapabilities.canToggleNotificationListenerWithRoot()) {
            togglingListenerKey = component.flattenToString();
            toggleNotificationListenerWithRoot(id, component, enable);
            return;
        }
        if (shizukuStatus >= 2) {
            if (!free()) { render(); return; }
            togglingListenerKey = component.flattenToString();
            pendingShizukuTask = ShizukuTask.TOGGLE_LISTENER;
            pendingListenerPkg = id;
            pendingListenerComponent = component;
            pendingListenerEnable = enable;
            launchShizukuService();
            return;
        }
        render();
        u.modal("需要 Root 或 Shizuku 通道",
                        "当前未检测到 Root 或 Shizuku 服务，无法直接写入系统通知使用权。你可以先启动 Shizuku，或前往系统设置页手动开启。")
                .negative("前往系统设置", () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                .positive("启动 Shizuku", this::openShizuku)
                .show();
    }
    private void toggleNotificationListenerWithRoot(String id, ComponentName component, boolean enable) {
        if (!free()) { render(); return; }
        String appTitle = apps.title(id);
        begin((enable ? "正在通过 Root 开启 " : "正在通过 Root 关闭 ") + appTitle + " 通知使用权…", false);
        workers.execute(() -> {
            String failure = "";
            try {
                failure = EditionCapabilities.setNotificationListenerWithRoot(this, apps, id, component, enable);
            } catch (Exception error) {
                failure = error(error);
            }
            String finalFailure = failure;
            ui(() -> {
                finishWork();
                if (finalFailure == null || finalFailure.isEmpty()) {
                    note((enable ? "已开启 " : "已关闭 ") + appTitle + " 的系统通知使用权");
                } else {
                    u.modal("通知使用权切换未完成", finalFailure)
                            .negative("前往系统设置", () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                            .positive("知道了", null)
                            .show();
                }
            });
        });
    }
    private void updateGrantButton(int status, List<String> selectable) {
        if (grantButton == null) return;
        boolean selected = false;
        for (String id : selectable) {
            if (apps.prefs.getBoolean("selected." + id, true)) { selected = true; break; }
        }
        availability(grantButton, status >= 2 && selected && !busy && pendingAuthRequest == 0);
    }

    private void reviewTrust(String id){PackageInfo p=apps.installed(id);Set<String> certs=Apps.signatures(p,false);
        if(certs.size()!=1){message("无法确认签名","请使用系统设置管理该插件。");return;}
        LinearLayout certCard = u.controls.card(u.subtle, u.border, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
        certCard.addView(u.type("包名", 12, u.tertiary, 550));
        u.gap(certCard, 2);
        TextView pkgText = u.mono(id, 13, u.ink);
        pkgText.setTextIsSelectable(true);
        certCard.addView(pkgText);
        u.gap(certCard, DesignTokens.SPACE_2);
        certCard.addView(u.type("签名 SHA-256", 12, u.tertiary, 550));
        u.gap(certCard, 2);
        TextView shaText = u.mono(certs.iterator().next(), 12, u.ink);
        shaText.setTextIsSelectable(true);
        certCard.addView(shaText);
        u.modal("核对已安装的插件", "请确认这是你通过三星智能穿戴或可信原版安装包装好的插件。确认后允许助手为此签名配置配对权限。")
                .content(certCard)
                .negative("返回", null)
                .positive("信任此签名", () -> {
                    PackageInfo now = apps.installed(id);
                    if (now != null && certs.equals(Apps.signatures(now, false))) apps.trustInstalledPlugin(now);
                    render();
                })
                .show();
    }
    private final Shizuku.OnBinderReceivedListener binderReady=()->ui(this::render);
    private final Runnable authTimeout = () -> {
        if (pendingAuthRequest != 0) authFailed("等待 Shizuku 授权超时，请重试。");
    };
    private int beginAuthWait() {
        pendingAuthRequest = nextAuthRequest++;
        main.postDelayed(authTimeout, 60000);
        render();
        return pendingAuthRequest;
    }
    private void endAuthWait() {
        pendingAuthRequest = 0;
        main.removeCallbacks(authTimeout);
    }
    private void authFailed(String reason) {
        endAuthWait();
        render();
        message(u.tr("授权请求失败"), u.tr(reason));
    }
    private final Shizuku.OnBinderDeadListener binderLost = () -> ui(() -> {
        if (pendingAuthRequest != 0) authFailed("Shizuku 已停止，请重新启动");
        else if (binding && !executing) unbindFailed("Shizuku 已停止，请重新启动");
        else render();
    });
    private final Shizuku.OnRequestPermissionResultListener permissionResult=(request,result)->ui(()->{
        if (pendingAuthRequest == 0 || request != pendingAuthRequest) return;
        endAuthWait();
        if(result==PackageManager.PERMISSION_GRANTED)bindServiceForAccess();else {render();message("Shizuku 未授权","请在 Shizuku 的已授权应用页面允许星表互联，然后再次配置。");}});
    private void startAccess(){
        if(!free())return;accessSelection=new ArrayList<>();
        for(String id:apps.ids())if(apps.trusted(apps.installed(id)) && apps.prefs.getBoolean("selected."+id,true))accessSelection.add(id);
        if(accessSelection.isEmpty()){note("请先安装并选择至少一个签名已确认的应用");return;}
        pendingShizukuTask=ShizukuTask.PERMISSIONS;
        accessMirror=apps.prefs.getBoolean("mirror",false);
        accessKeepAlive=apps.prefs.getBoolean("keepAlive",true);
        accessExtras=EnumSet.noneOf(PermissionRules.Extra.class);
        for(PermissionRules.Extra option:PermissionRules.Extra.values()) if(apps.prefs.getBoolean(option.key,false)) accessExtras.add(option);
        launchShizukuService();
    }
    private void startShizukuKeepAlive() {
        if (!free()) return;
        List<String> targets = KeepAliveEngine.targetPackages(apps, true);
        if (targets.isEmpty()) { note("未检测到已安装的配对组件，请先安装配套应用"); return; }
        pendingShizukuTask = ShizukuTask.KEEP_ALIVE;
        accessSelection = targets;
        launchShizukuService();
    }
    private void startShizukuForceStop() {
        if (!free()) return;
        List<String> targets = KeepAliveEngine.targetPackages(apps, false);
        if (targets.isEmpty()) { note("未检测到需要停止的配对组件"); return; }
        pendingShizukuTask = ShizukuTask.FORCE_STOP;
        accessSelection = targets;
        launchShizukuService();
    }
    private void launchShizukuService() {
        int state = shizuku();
        if (state < 2) { openShizuku(); return; }
        if (state == 2) {
            try {
                if (Shizuku.shouldShowRequestPermissionRationale()) { openShizuku(); return; }
                Shizuku.requestPermission(beginAuthWait());
            } catch (RuntimeException e) {
                authFailed(error(e));
            }
            return;
        }
        bindServiceForAccess();
    }
    private List<KeepAliveEngine.PackageStatus> currentKeepAliveStatuses() {
        Map<String, KeepAliveEngine.PackageStatus> previous = new HashMap<>();
        for (KeepAliveEngine.PackageStatus item : keepAliveStatuses) {
            previous.put(item.packageName, item);
        }
        List<String> targets = KeepAliveEngine.statusTargets(apps, EditionCapabilities.isRootKeepAliveSupported()
                && KeepAliveEngine.isXiaomiOrHyperOs(this));
        List<KeepAliveEngine.PackageStatus> fresh = new ArrayList<>();
        for (String pkg : targets) {
            Boolean whitelisted = KeepAliveEngine.batteryWhitelistStatus(this, pkg);
            KeepAliveEngine.PackageStatus old = previous.get(pkg);
            String policy = old == null ? "" : old.powerKeeperPolicy;
            KeepAliveEngine.FreezeState freeze = old == null ? KeepAliveEngine.FreezeState.UNKNOWN : old.freezeState;
            fresh.add(new KeepAliveEngine.PackageStatus(pkg, apps.title(pkg), true, whitelisted, policy, freeze,
                    old == null ? null : old.hyperOsAccess));
        }
        keepAliveStatuses = fresh;
        return fresh;
    }
    void refreshKeepAliveStatus(boolean queryRoot) {
        if (!free()) return;
        if (!queryRoot) {
            currentKeepAliveStatuses();
            note("已刷新电池白名单状态");
            guides.backgroundSheet();
            return;
        }
        begin("正在检测 HyperOS 省电与冻结状态…", false);
        workers.execute(() -> {
            List<KeepAliveEngine.PackageStatus> result = null;
            String failure = null;
            try {
                result = KeepAliveEngine.inspectStatus(getApplicationContext(), apps, true);
            } catch (Exception e) {
                failure = error(e);
            }
            final List<KeepAliveEngine.PackageStatus> updated = result;
            final String err = failure;
            ui(() -> {
                finishWork();
                if (updated != null) {
                    keepAliveStatuses = updated;
                    note("已刷新实时保活与冻结状态");
                    guides.backgroundSheet();
                } else {
                    message("状态检测未完成", err);
                }
            });
        });
    }
    void runBackgroundRepair(String pkg, Callable<String> repair) {
        runAppRepair(pkg, "正在检查并复核后台设置…", "后台设置复核结果", repair);
    }
    void runAppRepair(String pkg, String progressLabel, String resultTitle, Callable<String> repair) {
        if (!free()) return;
        begin(u.tr(progressLabel), false);
        workers.execute(() -> {
            String report;
            try {
                report = repair.call();
            } catch (Exception failure) {
                report = "未能完成核验：" + error(failure);
            }
            String result = report;
            ui(() -> {
                if (keepAliveStatuses.stream().anyMatch(status -> pkg.equals(status.packageName))) {
                    keepAliveStatuses = Collections.emptyList();
                }
                finishWork();
                u.modal(u.tr(resultTitle), u.tr(result))
                        .negative(u.tr("打开应用设置"), () -> details(pkg))
                        .positive(u.tr("知道了"), null).show();
            });
        });
    }
    private void confirmHyperOsRootNoRestrict() {
        if (!free()) return;
        List<String> targets = KeepAliveEngine.targetPackages(apps, true);
        if (targets.isEmpty()) { note("未检测到已安装的配对组件，请先安装配套应用"); return; }
        u.modal(u.tr("HyperOS Root 一键设「无限制」"),
                        "将通过 Root 为已安装的 " + targets.size() + " 个手表配套组件备份原 HyperOS 省电策略，再统一设为「无限制」并配置 Android 后台白名单。随时可一键恢复原策略。")
                .negative(u.tr("取消"), null)
                .positive("立即执行", this::executeHyperOsRootNoRestrict)
                .show();
    }
    private void executeHyperOsRootNoRestrict() {
        if (!free()) return;
        begin("正在配置 HyperOS 无限制策略…", false);
        workers.execute(() -> {
            String report = null;
            String failure = null;
            List<KeepAliveEngine.PackageStatus> updated = null;
            try {
                report = KeepAliveEngine.applyHyperOsRootNoRestrict(getApplicationContext(), apps);
                try {
                    updated = KeepAliveEngine.inspectStatus(getApplicationContext(), apps, true);
                } catch (Exception ignored) {}
            } catch (Exception e) {
                failure = error(e);
            }
            final String resultText = report;
            final String err = failure;
            final List<KeepAliveEngine.PackageStatus> freshStatuses = updated;
            ui(() -> {
                if (freshStatuses != null) keepAliveStatuses = freshStatuses;
                finishWork();
                if (resultText != null) {
                    apps.prefs.edit().putString("result", resultText).putLong("configured", System.currentTimeMillis()).apply();
                    u.modal("HyperOS 无限制配置结果", resultText)
                            .negative("查看状态", () -> guides.backgroundSheet())
                            .positive("知道了", null)
                            .show();
                } else {
                    message("HyperOS 策略配置未完成", err);
                }
            });
        });
    }
    private void confirmHyperOsRootRestore() {
        if (!free()) return;
        u.modal(u.tr("恢复原省电策略"), "将通过 Root 把已备份的组件恢复为修改前的 HyperOS 省电策略并回读核验。")
                .negative(u.tr("取消"), null)
                .positive("确认恢复", this::executeHyperOsRootRestore)
                .show();
    }
    private void executeHyperOsRootRestore() {
        if (!free()) return;
        begin("正在恢复原 HyperOS 省电策略…", false);
        workers.execute(() -> {
            String report = null;
            String failure = null;
            List<KeepAliveEngine.PackageStatus> updated = null;
            try {
                report = KeepAliveEngine.restoreHyperOsBackups(getApplicationContext(), apps);
                try {
                    updated = KeepAliveEngine.inspectStatus(getApplicationContext(), apps, true);
                } catch (Exception ignored) {}
            } catch (Exception e) {
                failure = error(e);
            }
            final String resultText = report;
            final String err = failure;
            final List<KeepAliveEngine.PackageStatus> freshStatuses = updated;
            ui(() -> {
                if (freshStatuses != null) keepAliveStatuses = freshStatuses;
                finishWork();
                if (resultText != null) {
                    u.modal("省电策略恢复结果", resultText)
                            .negative("查看状态", () -> guides.backgroundSheet())
                            .positive("知道了", null)
                            .show();
                } else {
                    message("策略恢复未完成", err);
                }
            });
        });
    }
    private final Runnable serviceTimeout=()->{if(binding&&!executing)unbindFailed("连接授权服务超时，请确认 Shizuku 仍在运行，然后重试。");};
    private void bindServiceForAccess(){begin("正在连接授权服务…",false);binding=true;
        try{serviceAttached=true;Shizuku.bindUserService(serviceArgs,connection);main.postDelayed(serviceTimeout,18000);}
        catch(RuntimeException e){unbindFailed(error(e));}}
    private void detachService(){main.removeCallbacks(serviceTimeout);if(serviceAttached){try{Shizuku.unbindUserService(serviceArgs,connection,true);}catch(RuntimeException ignored){}serviceAttached=false;}}
    private void unbindFailed(String why){binding=false;executing=false;detachService();finishWork();message("权限配置未完成",why);}
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder service){ui(()->{
            if(!binding||executing)return;executing=true;main.removeCallbacks(serviceTimeout);setProgress("正在配置并核验授权结果…");
            ShizukuTask task=pendingShizukuTask;
            List<String> targets=accessSelection==null?Collections.emptyList():new ArrayList<>(accessSelection);
            boolean mirror=accessMirror;
            boolean keepAlive=accessKeepAlive;
            Set<PermissionRules.Extra> extras=accessExtras==null?EnumSet.noneOf(PermissionRules.Extra.class):EnumSet.copyOf(accessExtras);
            String listenerPkg = pendingListenerPkg;
            ComponentName listenerComponent = pendingListenerComponent;
            boolean listenerEnable = pendingListenerEnable;
            workers.execute(()->{
                String result;
                try{
                    if(task==ShizukuTask.KEEP_ALIVE){
                        result=Access.applyKeepAlive(apps,service,targets);
                    }else if(task==ShizukuTask.FORCE_STOP){
                        result=Access.forceStopComponents(apps,service,targets);
                    }else if(task==ShizukuTask.TOGGLE_LISTENER){
                        result=Access.toggleListener(apps,service,listenerPkg,listenerComponent,listenerEnable);
                    }else{
                        result=Access.configure(apps,service,targets,mirror,extras,keepAlive);
                    }
                }catch(Exception e){
                    result="连接中断，可重新执行核对已完成的项目。\n"+error(e);
                }
                String report=result;
                ui(()->{
                    binding=false;executing=false;detachService();
                    if(task!=ShizukuTask.FORCE_STOP && task!=ShizukuTask.TOGGLE_LISTENER){
                        apps.prefs.edit().putString("result",report).putLong("configured",System.currentTimeMillis()).apply();
                    }
                    finishWork();
                    if(task==ShizukuTask.KEEP_ALIVE){
                        currentKeepAliveStatuses();
                        u.modal("通用后台保活结果",report)
                                .negative("查看状态",()->guides.backgroundSheet())
                                .positive("知道了",null)
                                .show();
                    }else if(task==ShizukuTask.FORCE_STOP){
                        message("强行停止结果",report);
                    }else if(task==ShizukuTask.TOGGLE_LISTENER){
                        String title = listenerPkg == null ? "应用" : apps.title(listenerPkg);
                        if (report == null || report.isEmpty()) {
                            note((listenerEnable ? "已开启 " : "已关闭 ") + title + " 的系统通知使用权");
                        } else {
                            u.modal("通知使用权切换未完成", report)
                                    .negative("前往系统设置", () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                                    .positive("知道了", null)
                                    .show();
                        }
                    }else{
                        message("权限配置结果",report);
                    }
                });
            });});}
        @Override public void onServiceDisconnected(ComponentName name){ui(()->{if(binding&&!executing)unbindFailed("授权服务已断开");});}
    };
}
