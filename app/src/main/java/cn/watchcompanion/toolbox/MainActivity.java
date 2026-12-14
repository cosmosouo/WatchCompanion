package cn.watchcompanion.toolbox;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int PICK=31, SOURCES=32, SHIZUKU=33;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService workers=Executors.newFixedThreadPool(3);
    private final Map<String,Catalog.Release> releases=new HashMap<>();
    private final Map<String,String> issues=new HashMap<>();
    private final Map<String,Integer> scrollOffsets=new HashMap<>();
    private Apps apps; private Transfers transfers;
    private CompanionUi u;
    private LinearLayout page;
    private ScrollView scroll;
    private TextView progress;
    private ProgressBar meter;
    private CompanionUi.Sheet visibleSheet;
    private Dialog mirrorDialog;
    private Runnable reopenSheet;
    private Button grantButton;
    private int previousTab = -1, workPercent = -1;
    private boolean permissions, busy, waitingAuth, binding, executing, serviceAttached;
    private String pickId, workLabel=""; private AtomicBoolean cancellation;
    private Shizuku.UserServiceArgs serviceArgs;
    private List<String> accessSelection; private boolean accessMirror;
    private EnumSet<PermissionRules.Extra> accessExtras;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved); apps=new Apps(this); transfers=new Transfers(apps);
        permissions=saved!=null && saved.getBoolean("permissions"); pickId=saved==null?null:saved.getString("pickId");
        serviceArgs=new Shizuku.UserServiceArgs(new ComponentName(this,PermissionService.class)).daemon(false).processNameSuffix("watch_permissions").version(1);
        Shizuku.addBinderReceivedListenerSticky(binderReady); Shizuku.addBinderDeadListener(binderLost);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        render();
    }
    @Override protected void onResume() { super.onResume(); if(apps!=null){transfers.tidy();render();} }
    @Override protected void onSaveInstanceState(Bundle out) {super.onSaveInstanceState(out);out.putBoolean("permissions",permissions);out.putString("pickId",pickId);}
    @Override protected void onDestroy() {
        if(cancellation!=null) cancellation.set(true); workers.shutdownNow(); main.removeCallbacksAndMessages(null);
        Shizuku.removeBinderReceivedListener(binderReady);Shizuku.removeBinderDeadListener(binderLost);Shizuku.removeRequestPermissionResultListener(permissionResult);
        if (visibleSheet != null) visibleSheet.dialog.dismiss();
        if (mirrorDialog != null) mirrorDialog.dismiss();
        detachService();super.onDestroy();
    }
    private void ui(Runnable action) { main.post(()->{if(!isFinishing()&&!isDestroyed()) action.run();}); }
    private void note(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private void message(String title, String description) {
        if (!isFinishing()) new AlertDialog.Builder(u.context).setTitle(title).setMessage(description).setPositiveButton("知道了", null).show();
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
            note("先在应用更新页安装" + apps.title(id)); switchPage(false);
        } else details(id);
    }
    private void openShizuku() {
        Intent launch = apps.pm.getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch != null) go(launch); else web("https://shizuku.rikka.app/zh-hans/guide/setup/");
    }
    private String pageKey() { return permissions ? "access" : "updates"; }
    private void switchPage(boolean access) {
        if (access == permissions) { if (scroll != null) scroll.smoothScrollTo(0, 0); return; }
        if (scroll != null && scroll.isLaidOut()) scrollOffsets.put(pageKey(), scroll.getScrollY());
        previousTab = permissions ? 1 : 0;
        permissions = access; scroll = null; render();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (apps == null) return;
        Runnable restore = visibleSheet != null && visibleSheet.dialog.isShowing() ? reopenSheet : null;
        if (restore != null) visibleSheet.dialog.dismiss();
        render();
        if (restore != null) restore.run();
    }
    private void showSheet(CompanionUi.Sheet sheet, Runnable reopen) {
        visibleSheet = sheet;
        reopenSheet = reopen;
        sheet.dialog.setOnDismissListener(ignored -> {
            if (visibleSheet == sheet) { visibleSheet = null; reopenSheet = null; }
        });
        sheet.show();
    }
    private void appearanceSheet() {
        CompanionUi.Sheet sheet = u.new Sheet("外观");
        String selected = apps.prefs.getString("appearance", "system");
        String[] keys = {"system", "light", "dark"};
        String[] names = {"跟随系统", "浅色", "深色"};
        for (int i = 0; i < keys.length; i++) {
            String mode = keys[i];
            RadioButton choice = new RadioButton(u.context);
            choice.setText(names[i]); choice.setTextSize(16); choice.setTextColor(u.ink);
            choice.setMinimumHeight(u.dp(48)); choice.setChecked(selected.equals(mode));
            choice.setOnClickListener(v -> {
                sheet.dialog.dismiss(); apps.prefs.edit().putString("appearance", mode).apply(); render();
            });
            sheet.body.addView(choice);
        }
        showSheet(sheet, this::appearanceSheet);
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
        CompanionUi.Sheet sheet = u.new Sheet("更新源");
        Catalog.Store selected = selectedStore();
        for (Catalog.Store store : Catalog.Store.PRIMARY) {
            RadioButton choice = new RadioButton(u.context);
            choice.setText(store == Catalog.Store.GALAXY ? store.label + "（国区，默认）" : store.label);
            choice.setTextSize(16); choice.setTextColor(u.ink); choice.setMinimumHeight(u.dp(48));
            choice.setChecked(store == selected);
            choice.setOnClickListener(v -> {
                sheet.dialog.dismiss();
                if (!free()) return;
                if (store != selected) {
                    apps.prefs.edit().putString("catalog.store", store.key).apply();
                    releases.clear(); issues.clear(); render();
                }
            });
            sheet.body.addView(choice);
        }
        u.rule(sheet.body);
        Switch fallback = new Switch(u.context);
        fallback.setText("自动尝试 Aptoide");
        fallback.setTextSize(16);
        fallback.setTextColor(u.ink);
        fallback.setMinimumHeight(u.dp(48));
        fallback.setSwitchPadding(u.dp(12));
        fallback.setChecked(apps.prefs.getBoolean(AptoideStore.AUTO, false));
        fallback.setOnCheckedChangeListener((view, enabled) -> {
            apps.prefs.edit().putBoolean(AptoideStore.AUTO, enabled).apply();
            releases.entrySet().removeIf(entry -> entry.getValue().store == Catalog.Store.APTOIDE);
            render();
        });
        sheet.body.addView(fallback, CompanionUi.MATCH, CompanionUi.WRAP);
        sheet.body.addView(u.type("三个商店都没有合适的安装包时，查询 Aptoide 的三星健康、三星智能穿戴、健康监测器和 S 换机助手。也可在「换源查找」里单次查询。", 13, u.muted, 400));
        showSheet(sheet, this::storeSheet);
    }
    private void render() {
        if (isDestroyed() || apps == null) return;
        if (scroll != null && scroll.isLaidOut()) scrollOffsets.put(pageKey(), scroll.getScrollY());
        u = new CompanionUi(this, apps.prefs.getString("appearance", "system"));
        u.windowColors(getWindow()); grantButton = null;
        LinearLayout root = u.column(); root.setGravity(Gravity.CENTER_HORIZONTAL); root.setBackgroundColor(u.paper); setContentView(root);
        int width = getResources().getConfiguration().screenWidthDp >= 660 ? u.dp(660) : CompanionUi.MATCH;
        LinearLayout header = u.row(); header.setPadding(u.dp(20), u.dp(3), u.dp(8), u.dp(3)); root.addView(header, width, CompanionUi.WRAP);
        header.addView(u.tile(R.drawable.ic_watch, 30, u.accent, u.accentSoft), u.dp(30), u.dp(30)); u.gap(header, 9);
        u.weight(header, u.type("手表配对助手", 16, u.ink, 650));
        header.addView(u.iconButton(u.dark ? R.drawable.ic_moon : R.drawable.ic_sun, "外观设置", this::appearanceSheet), u.dp(48), u.dp(48));
        if (busy) drawProgress(root, width); else { progress = null; meter = null; }
        scroll = new ScrollView(u.context); scroll.setFillViewport(false); scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(width, 0, 1));
        page = u.column(); page.setPadding(u.dp(20), u.dp(10), u.dp(20), u.dp(16)); scroll.addView(page);
        TextView title = u.type(permissions ? "权限设置" : "应用更新", 32, u.ink, 700); title.setAccessibilityHeading(true); page.addView(title);
        if (permissions) drawAccess(); else drawUpdates();
        LinearLayout dock = u.column(); dock.setPadding(u.dp(16), u.dp(6), u.dp(16), u.dp(8)); root.addView(dock, width, CompanionUi.WRAP);
        dock.addView(u.new Sections(permissions, previousTab, () -> switchPage(false), () -> switchPage(true))); previousTab = -1;
        final ScrollView target = scroll;
        int offset = scrollOffsets.getOrDefault(pageKey(), 0);
        if (offset > 0) target.post(() -> target.scrollTo(0, offset));
    }
    private void drawProgress(LinearLayout root, int width) {
        LinearLayout area = u.column(); area.setPadding(u.dp(20), 0, u.dp(20), u.dp(6)); root.addView(area, width, CompanionUi.WRAP);
        LinearLayout line = u.row(); area.addView(line); progress = u.mono(workLabel, 13, u.ink); u.weight(line, progress);
        AtomicBoolean token = cancellation;
        if (token != null) line.addView(u.button("取消", 0, false, () -> { token.set(true); setProgress("正在取消…"); }));
        u.gap(area, 5);
        meter = new ProgressBar(u.context, null, android.R.attr.progressBarStyleHorizontal); meter.setMax(100);
        meter.setProgressTintList(android.content.res.ColorStateList.valueOf(u.accent)); meter.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(u.accent));
        meter.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(u.border)); area.addView(meter, CompanionUi.MATCH, u.dp(4)); updateMeter();
    }
    private void updateMeter() {
        if (meter == null) return;
        meter.setIndeterminate(workPercent < 0);
        if (workPercent >= 0) meter.setProgress(workPercent);
    }
    private boolean free() { if (!busy && !waitingAuth) return true; note("请等待当前操作完成"); return false; }
    private void begin(String label, boolean canCancel) {
        busy = true; workLabel = label; workPercent = -1; cancellation = canCancel ? new AtomicBoolean() : null; render();
    }
    private void setProgress(String label) { workLabel = label; if (progress != null) progress.setText(label); }
    private void setProgress(String label, int percent) { workPercent = percent; setProgress(label); updateMeter(); }
    private void finishWork() { busy = false; cancellation = null; workLabel = ""; workPercent = -1; render(); }
    private static String error(Throwable e) { String s = e.getMessage(); return s == null || s.trim().isEmpty() ? e.getClass().getSimpleName() : s; }
    private String since(String key) {
        long time = apps.prefs.getLong(key, 0);
        return time == 0 ? "尚未检查" : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(time));
    }
    private void availability(View view, boolean enabled) { view.setEnabled(enabled); view.setAlpha(enabled ? 1f : .56f); }

    private void drawUpdates() {
        List<String> ids = apps.ids();
        boolean[] installed = new boolean[Catalog.REQUIRED.size()]; int count = 0;
        for (int i = 0; i < installed.length; i++) { installed[i] = apps.installed(Catalog.REQUIRED.get(i)) != null; if (installed[i]) count++; }
        u.gap(page, 5);
        Catalog.Store store = selectedStore();
        String checkedKey = "checked." + store.key;
        if (store == Catalog.Store.TENCENT && !apps.prefs.contains(checkedKey)) checkedKey = "checked";
        String checked = apps.prefs.getLong(checkedKey, 0) == 0 ? "尚未检查版本" : "上次检查  " + since(checkedKey);
        page.addView(u.type(checked, 13, u.muted, 450)); u.gap(page, 15);
        LinearLayout hero = u.panel(u.hero, u.heroLine, 17, 16); page.addView(hero);
        LinearLayout heroRow = u.row(); hero.addView(heroRow);
        LinearLayout reading = u.column(); u.weight(heroRow, reading);
        reading.addView(u.type("必装应用", 14, u.muted, 550)); u.gap(reading, 3);
        LinearLayout number = u.row(); number.setGravity(Gravity.BOTTOM); reading.addView(number);
        number.addView(u.mono(Integer.toString(count), 42, u.ink)); u.gap(number, 7);
        TextView suffix = u.type("/ " + installed.length + " 已安装", 15, u.ink, 500); suffix.setPadding(0, 0, 0, u.dp(5)); number.addView(suffix);
        u.gap(reading, 9);
        Button all = u.button("检查全部更新", R.drawable.ic_update, true, () -> checkVersions(apps.ids())); availability(all, !busy);
        reading.addView(all, new LinearLayout.LayoutParams(CompanionUi.WRAP, CompanionUi.WRAP));
        if (u.wideForArtwork()) { u.gap(heroRow, 7); heroRow.addView(u.new WatchDial(installed), u.dp(103), u.dp(117)); }
        u.gap(hero, 12); u.rule(hero);
        View sourceRow = u.linkRow(hero, R.drawable.ic_layers, "更新源", store.label, this::storeSheet);
        availability(sourceRow, !busy && !waitingAuth);
        if (transfers.pending() != null) drawPending();
        drawAppGroup("必装", Catalog.REQUIRED);
        drawAppGroup("可选", Catalog.OPTIONAL);
        u.section(page, "手表型号插件");
        LinearLayout tools = u.panel(u.surface, u.border, 4, 4); page.addView(tools);
        u.linkRow(tools, R.drawable.ic_watch, "打开三星智能穿戴", "首次配对时自动匹配表款", this::openWear);
        u.linkRow(tools, R.drawable.ic_file, "导入插件 APK", "选择手机上的新版安装包", () -> pick(null));
        if (ids.size() > Catalog.REQUIRED.size() + Catalog.OPTIONAL.size()) u.rule(tools);
        for (String id : ids) if (Catalog.plugin(id)) drawAppRow(tools, id);
    }
    private void drawAppGroup(String heading, List<String> ids) {
        u.section(page, heading);
        LinearLayout list = u.panel(u.surface, u.border, 4, 3); page.addView(list);
        for (String id : ids) drawAppRow(list, id);
    }
    private void drawPending() {
        u.gap(page, 10);
        String id = apps.prefs.getString("ready.id", "");
        LinearLayout ready = u.panel(u.goodSoft, 0, 13, 12); page.addView(ready);
        ready.addView(u.type("待安装 · " + apps.title(id), 16, u.ink, 600)); u.gap(ready, 3);
        String version = apps.prefs.getString("ready.version", "");
        String source = apps.prefs.getString("ready.source", "");
        ready.addView(u.mono(source.isEmpty() ? version : version + " · " + source, 13, u.muted)); u.gap(ready, 9);
        boolean sideBySide = u.wideForArtwork();
        LinearLayout actions = sideBySide ? u.row() : u.column(); ready.addView(actions);
        Button install = u.button("继续安装", R.drawable.ic_check, true, this::installReady);
        Button discard = u.button("清除暂存", 0, false, () -> { if (free()) { transfers.discard(); render(); } });
        availability(install, !busy); availability(discard, !busy);
        if (sideBySide) actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.addView(sideBySide ? discard : install); u.gap(actions, 6); actions.addView(sideBySide ? install : discard);
    }
    private int appIcon(String id) {
        if (Catalog.WEAR.equals(id)) return R.drawable.ic_watch;
        if (Catalog.HEALTH.equals(id) || Catalog.MONITOR.equals(id) || Catalog.HEALTH_SERVICE.equals(id)) return R.drawable.ic_heart;
        if (Catalog.SMART_SWITCH.equals(id)) return R.drawable.ic_update;
        if (Catalog.OS.equals(id)) return R.drawable.ic_layers;
        return R.drawable.ic_plugin;
    }
    private String installedVersion(PackageInfo local) {
        return local.versionName == null || local.versionName.isEmpty() ? Long.toString(local.getLongVersionCode()) : local.versionName;
    }
    private String purpose(String id) {
        if (Catalog.WEAR.equals(id)) return "首次配对";
        if (Catalog.HEALTH.equals(id)) return "健康记录";
        if (Catalog.OS.equals(id)) return "国行 Wear OS 配对服务";
        if (Catalog.HEALTH_SERVICE.equals(id)) return "三星健康配套服务";
        if (Catalog.MONITOR.equals(id)) return "健康监测（依机型与地区）";
        if (Catalog.SMART_SWITCH.equals(id)) return "换机数据迁移";
        return "型号插件";
    }
    private enum AppAction {
        SOURCE("换源查找"), CHECK("检查"), RETRY("重试"), RECHECK("复查"), DOWNLOAD("下载"), VERIFY("下载核对");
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
        String name = apps.title(id);
        AppAction action = rowAction(id, local, release);
        LinearLayout item = u.row(); item.setPadding(u.dp(2), u.dp(2), u.dp(8), u.dp(2)); list.addView(item);
        LinearLayout detail = u.row(); u.pad(detail, 9, 12); detail.setMinimumHeight(u.dp(65)); u.weight(item, detail);
        int fg = Catalog.HEALTH.equals(id) ? u.good : Catalog.OS.equals(id) ? u.info : u.accent;
        int bg = Catalog.HEALTH.equals(id) ? u.goodSoft : Catalog.OS.equals(id) ? u.infoSoft : u.accentSoft;
        if (u.wideForArtwork()) {
            detail.addView(u.tile(appIcon(id), 36, fg, bg), u.dp(36), u.dp(36)); u.gap(detail, 10);
        }
        LinearLayout label = u.column(); u.weight(detail, label);
        TextView title = u.type(name, 16, u.ink, 600);
        title.setCompoundDrawablesRelative(null, null, u.glyph(R.drawable.ic_arrow, 12, u.muted), null);
        title.setCompoundDrawablePadding(u.dp(5)); label.addView(title, CompanionUi.WRAP, CompanionUi.WRAP); u.gap(label, 4);
        String subtitle = local == null ? "未安装 · " + purpose(id) : "本机 " + installedVersion(local);
        label.addView(u.type(subtitle, 13, u.muted, 400));
        if (release != null && release.store != null && release.store != selectedStore()) {
            u.gap(label, 3); label.addView(u.type("下载来源 · " + release.store.label, 12, u.info, 550));
        }
        if (issues.containsKey(id)) { u.gap(label, 3); label.addView(u.type("检查失败，点此查看", 12, u.warning, 500)); }
        else if (release != null && release.listingOnly) {
            u.gap(label, 3); label.addView(u.type("此来源仅提供详情，可换源查找安装包", 12, u.muted, 400));
        } else if (release != null && (!release.name.isEmpty() || release.code > 0)
                && (local == null || !release.name.equals(local.versionName) || release.code > local.getLongVersionCode())) {
            String version = release.name.isEmpty() || (local != null && release.name.equals(local.versionName)) ? "版本号 " + release.code : release.name;
            u.gap(label, 3); label.addView(u.mono("来源 " + version, 12, u.accent));
        }
        detail.setContentDescription(name + "，" + subtitle + "，查看详情和更多操作");
        u.tappable(detail, android.graphics.Color.TRANSPARENT, 11, () -> appSheet(id));
        Button quick = u.button(action.label, 0, false, () -> appAction(id, action, release));
        quick.setContentDescription((action == AppAction.VERIFY ? "下载并核对更新" : action.label) + " · " + name);
        availability(quick, !busy); item.addView(quick);
    }
    private void appSheet(String id) {
        CompanionUi.Sheet sheet = u.new Sheet(apps.title(id));
        PackageInfo local = apps.installed(id); Catalog.Release release = releases.get(id);
        u.keyValue(sheet.body, "本机版本", local == null ? "未安装" : installedVersion(local));
        u.keyValue(sheet.body, "更新源", pluginSource(id).isEmpty() ? selectedStore().label : "插件自选源");
        if (release != null && release.store != null && release.store != selectedStore()) u.keyValue(sheet.body, "下载来源", release.store.label);
        String version = "尚未取得";
        if (release != null) {
            if (release.code > 0) version = release.name.isEmpty() ? "版本号 " + release.code : release.name + "（" + release.code + "）";
            else if (!release.name.isEmpty()) version = release.name;
            else version = release.listingOnly ? "此来源仅提供详情" : "下载后核对";
        }
        u.keyValue(sheet.body, "来源版本", version);
        u.keyValue(sheet.body, "包名", id);
        if (issues.containsKey(id)) sheet.body.addView(u.type(issues.get(id), 13, u.warning, 500));
        if (release != null && release.size > 0) u.keyValue(sheet.body, "安装包大小", Math.round(release.size / 1048576.0) + " MB");
        u.gap(sheet.body, 8); u.rule(sheet.body); u.gap(sheet.body, 4);
        AppAction action = rowAction(id, local, release);
        sheet.action(R.drawable.ic_update, action.label, sourceLabel(id), () -> appAction(id, action, release));
        if (pluginSource(id).isEmpty() && action != AppAction.SOURCE) sheet.action(R.drawable.ic_layers, "换源查找", "检查其他来源的可下载版本", () -> findDownloads(id));
        if (Catalog.listed(id)) mirrorAction(sheet, id);
        if (Catalog.plugin(id)) sheet.action(R.drawable.ic_update, "设置插件更新源", pluginSource(id).isEmpty() ? "跟随所选商店" : "已保存 HTTPS 来源", () -> editSource(id));
        sheet.action(R.drawable.ic_file, "从文件选择 APK", "", () -> pick(id));
        if (local != null) sheet.action(R.drawable.ic_sliders, "系统权限与后台设置", "", () -> details(id));
        showSheet(sheet, () -> appSheet(id));
    }

    private void editSource(String id){
        if(!free())return;EditText input=new EditText(u.context);input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);input.setSingleLine();
        input.setHint("https://…");input.setText(apps.prefs.getString("source."+id,""));LinearLayout fields=u.column();u.pad(fields,20,4);fields.addView(input);
        AlertDialog d=new AlertDialog.Builder(u.context).setTitle("插件更新源").setMessage("填写固定的最新版 APK 地址，或以 .json 结尾的版本清单地址。留空后，插件跟随应用更新页所选的商店。").setView(fields).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String value=input.getText().toString().trim();
            try{if(!value.isEmpty())Catalog.https(value);apps.prefs.edit().putString("source."+id,value).apply();releases.remove(id);issues.remove(id);d.dismiss();render();}
            catch(Exception e){input.setError("请输入完整的 HTTPS 地址");}}));d.show();
    }
    private void checkVersions(List<String> ids) {
        if (!free() || ids.isEmpty()) return;
        Catalog.Store store = selectedStore();
        boolean includesStore = ids.stream().anyMatch(id -> pluginSource(id).isEmpty());
        int count = ids.size(); int[] pending = {count}, ok = {0};
        begin("正在检查版本…", false); setProgress("检查版本 · 共 " + count + " 项", 0);
        for (String id : ids) {
            String source = pluginSource(id);
            PackageInfo local = apps.installed(id);
            long installedCode = local == null ? -1 : local.getLongVersionCode();
            workers.execute(() -> {
                Catalog.Release result = null; String problem = null;
                try { result = Catalog.checkPreferred(getApplicationContext(), id, source, store, installedCode); }
                catch (Exception e) { problem = error(e); }
                final Catalog.Release found = result; final String reason = problem;
                ui(() -> {
                    if (found != null) { releases.put(id, found); issues.remove(id); ok[0]++; }
                    else { releases.remove(id); issues.put(id, "检查失败 · " + reason); }
                    if (--pending[0] == 0) {
                        if (includesStore) apps.prefs.edit().putLong("checked." + store.key, System.currentTimeMillis()).apply();
                        finishWork(); note("已取得 " + ok[0] + " / " + count + " 项来源信息");
                    } else setProgress("检查版本 · 剩余 " + pending[0] + " 项", 100 * (count - pending[0]) / count);
                });
            });
        }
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
            catch (Exception e) { reason = error(e); }
            final Catalog.Release result = found; final String problem = reason;
            ui(() -> {
                if (result != null) files.put(store, result); else problems.put(store, problem);
                if (--pending[0] == 0) { finishWork(); downloadChoices(id, from, files, problems); }
            });
        });
    }
    private void downloadChoices(String id, Catalog.Store from, Map<Catalog.Store,Catalog.Release> files, Map<Catalog.Store,String> problems) {
        CompanionUi.Sheet sheet = u.new Sheet(apps.title(id) + " · 下载来源");
        for (Catalog.Store store : Catalog.Store.values()) {
            Catalog.Release file = files.get(store);
            if (file == null) {
                if (problems.containsKey(store)) sheet.step(store.label, problems.get(store));
                continue;
            }
            String version = file.name.isEmpty() ? "版本待核对" : file.name;
            if (file.code > 0) version = file.name.isEmpty() ? "版本号 " + file.code : file.name + "（" + file.code + "）";
            AppAction action = rowAction(id, apps.installed(id), file);
            if (file.listingOnly) sheet.step(store.label, "仅提供商品详情");
            else if (action == AppAction.RECHECK) sheet.step(store.label, version + " · 本机已是该版本或更高");
            else sheet.action(R.drawable.ic_update, "从" + store.label + "下载", version, () -> { if (free()) stage(id, file, null, store.label); });
        }
        if (Catalog.listed(id)) mirrorAction(sheet, id);
        sheet.action(R.drawable.ic_update, "重新查找", "", () -> findDownloads(id, from));
        showSheet(sheet, () -> downloadChoices(id, from, files, problems));
    }
    private void mirrorAction(CompanionUi.Sheet sheet, String id) {
        sheet.action(R.drawable.ic_layers, "在 APKMirror 选包", "在助手内选择手机版完整 APK，可能需要网页验证", () -> {
            if (!free()) return;
            try {
                mirrorDialog = ApkMirror.show(u, id, file -> {
                    if (free()) stage(id, file, null, Catalog.Store.APKMIRROR.label);
                }, () -> pick(id));
            } catch (RuntimeException unavailable) {
                message("无法打开 APKMirror", "请检查系统 WebView，或在应用详情中选择本地 APK。");
            }
        });
    }
    private void pick(String id){if(!free())return;pickId=id;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{startActivityForResult(i,PICK);}catch(RuntimeException e){message("无法选择文件","请启用手机的系统文件选择器。");}}
    private void download(String id,Catalog.Release release){if(free())stage(id,release,null,sourceLabel(id));}
    private void stage(String id,Catalog.Release release,Uri uri,String source){
        String description=uri==null?"正在下载":"正在导入";begin(description,true);final AtomicBoolean cancel=cancellation;
        Transfers.Progress report = (done, total) -> {
            if (cancel.get()) throw new CancellationException();
            int percent = total > 0 ? (int) Math.min(100, done * 100L / total) : -1;
            String label = total > 0 ? description + "  " + percent + "%" : description + "  " + done / 1048576 + " MB";
            ui(() -> { if (cancellation == cancel && !cancel.get()) setProgress(label, percent); });
        };
        workers.execute(()->{try{
            if(uri!=null)transfers.importFile(uri,id,report);else transfers.download(id,release,source,report);
            ui(()->{finishWork();if(hasWindowFocus())launchInstaller();else note("安装包已校验，可点继续系统安装");});
        }catch(CancellationException e){ui(()->{finishWork();note("已取消");});}
        catch(Exception e){ui(()->{finishWork();
            if (uri == null && pluginSource(id).isEmpty()) new AlertDialog.Builder(u.context).setTitle("下载未完成").setMessage(error(e)).setNegativeButton("关闭", null).setPositiveButton("换源查找", (d,w) -> findDownloads(id, release.store == null ? selectedStore() : release.store)).show();
            else message("安装包处理结果",error(e));});}});
    }
    private void installReady(){
        if(!free())return;File f=transfers.pending();if(f==null){note("暂存文件已清理，请重新下载");render();return;}
        begin("正在核对待安装文件…",false);workers.execute(()->{try{apps.verify(f,apps.prefs.getString("ready.id",""),null);ui(()->{finishWork();launchInstaller();});}
            catch(Exception e){ui(()->{transfers.discard();finishWork();message("安装包处理结果",error(e));});}});
    }
    private void launchInstaller(){
        File f=transfers.pending();if(f==null){render();return;}
        if(!apps.pm.canRequestPackageInstalls()){
            new AlertDialog.Builder(u.context).setTitle("允许助手发起安装").setMessage("在系统页面打开“允许此来源的应用”。返回后由 Android 显示安装确认。").setNegativeButton("稍后",null)
                .setPositiveButton("打开设置",(d,w)->{try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),SOURCES);}catch(RuntimeException e){details(getPackageName());}}).show();return;
        }
        if (f.isDirectory()) {
            String id = apps.prefs.getString("ready.id", "");
            begin("正在准备分包安装…", false);
            workers.execute(() -> {
                try { InstallResultReceiver.install(this, f, id); ui(this::finishWork); }
                catch (Exception e) { ui(() -> { finishWork(); message("分包安装", error(e)); }); }
            });
            return;
        }
        Uri uri=ApkProvider.uri(f.getName());Intent install=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,ApkProvider.TYPE);
        install.setClipData(ClipData.newRawUri("APK",uri));install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);go(install);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);
        if(request==PICK && result==RESULT_OK && data!=null && data.getData()!=null && !busy)stage(pickId,null,data.getData(),"本地文件");
        if(request==SOURCES && apps.pm.canRequestPackageInstalls() && !busy)installReady();
    }

    private int shizuku(){try{if(!Shizuku.pingBinder())return 0;if(Shizuku.isPreV11()||Shizuku.getVersion()<13)return 1;
        return Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED?3:2;}catch(RuntimeException e){return 0;}}
    private void drawGuide() {
        u.section(page, "配对与同步");
        LinearLayout guide = u.panel(u.surface, u.border, 4, 3); page.addView(guide);
        u.linkRow(guide, R.drawable.ic_watch, "首次配对手表", "连接手表，处理“无法设置您的手表”", this::pairingSheet);
        u.rule(guide);
        u.linkRow(guide, R.drawable.ic_shield, "四个组件的后台保活", "检查权限、电池限制、自启动和多任务锁定", this::backgroundSheet);
        u.rule(guide);
        u.linkRow(guide, R.drawable.ic_heart, "检查同步状态", "核对手表电量、健康数据和账号同步", this::syncSheet);
    }
    private void pairingSheet() {
        CompanionUi.Sheet sheet = u.new Sheet("首次配对手表");
        sheet.step("从三星智能穿戴开始", "让手表停在初始语言或配对界面，在手机打开三星智能穿戴，选择添加设备并核对配对码。Wear OS 中国版作为配套服务使用。");
        sheet.step("安装对应的 Watch Manager", "保持联网，三星智能穿戴会按表款从三星服务查找并下载型号插件。按向导确认安装和所需权限，直到显示手表主页。");
        sheet.action(R.drawable.ic_watch, "打开三星智能穿戴", "", this::openWear);
        sheet.action(R.drawable.ic_update, "遇到“无法设置您的手表”", "清理配对记录并重新连接", this::pairingRecoverySheet);
        showSheet(sheet, this::pairingSheet);
    }
    private void pairingRecoverySheet() {
        CompanionUi.Sheet sheet = u.new Sheet("无法设置您的手表");
        sheet.step("1. 先点报错弹窗里的“确定”", "让配对向导完成清理，再退出应用。直接从最近任务划掉可能留下旧状态。");
        sheet.step("2. 取消旧蓝牙配对", "在手机蓝牙设置里取消这只手表的配对。如果手表已越过初始界面且无法重新进入配对，先备份需要保留的数据，再在手表上恢复出厂设置。重置会清除手表数据。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开蓝牙设置", "", () -> go(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        sheet.step("3. 逐一强行停止三个组件", "在应用详情中分别强行停止 Wear OS 中国版、三星智能穿戴和这只手表的 Watch Manager。只停止 Wear OS 可能让旧插件进程继续运行。");
        componentSettings(sheet, false);
        sheet.step("4. 重新连接", "从三星智能穿戴重新搜索手表，按向导完成连接。");
        sheet.action(R.drawable.ic_watch, "重新打开三星智能穿戴", "", this::openWear);
        showSheet(sheet, this::pairingRecoverySheet);
    }
    private void componentSettings(CompanionUi.Sheet sheet, boolean includeHealth) {
        componentSetting(sheet, Catalog.OS); componentSetting(sheet, Catalog.WEAR);
        boolean hasPlugin = false;
        for (String id : apps.ids()) if (Catalog.plugin(id)) { hasPlugin = true; componentSetting(sheet, id); }
        if (!hasPlugin) u.linkRow(sheet.body, R.drawable.ic_plugin, "查找 Watch Manager 插件", "在应用管理中显示系统或隐藏应用，再搜索 Watch", () -> go(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)));
        if (includeHealth) componentSetting(sheet, Catalog.HEALTH);
    }
    private void componentSetting(CompanionUi.Sheet sheet, String id) {
        String name = apps.title(id);
        if (apps.installed(id) != null) u.linkRow(sheet.body, appIcon(id), name, "打开系统应用详情", () -> details(id));
        else sheet.action(appIcon(id), name, "未安装 · 查看下载来源", () -> { switchPage(false); appSheet(id); });
    }
    private void backgroundSheet() {
        CompanionUi.Sheet sheet = u.new Sheet("四个组件的后台保活");
        sheet.step("找到这四个组件", "在应用管理中显示系统或隐藏应用，搜索 Wear、Watch 或三星。逐个检查 Wear OS 中国版、三星智能穿戴、对应的 Watch Manager 和三星健康。");
        sheet.step("识别型号插件", "Watch4、Watch7 可搜索 Galaxy Watch4 Manager、Galaxy Watch7 Manager。Watch8 / Watch9 可搜索统一插件 watchuniteplugin。以配对向导实际安装的插件为准。");
        componentSettings(sheet, true);
        sheet.step("权限与通知", "按功能检查蓝牙／附近设备、位置、电话、通讯录和身体传感器。需要转发消息时，为三星智能穿戴或对应插件开启通知使用权。如果配对向导需要识别已装插件，可在提供“读取应用列表”的手机上允许此权限。设好后，可分别强行停止 Wear OS 中国版和 Watch Manager，再打开三星智能穿戴重连。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开系统通知使用权", "", () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        sheet.step("耗电与启动管理", "逐个将电池策略设为“无限制”“允许完全后台”或“不优化”，再到系统设置或手机管家开启自启动和后台关联启动。重点检查三星智能穿戴和型号插件。");
        u.linkRow(sheet.body, R.drawable.ic_sliders, "打开电池优化设置", "", () -> go(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        sheet.step("锁定最近任务", "打开最近任务列表，锁定三星智能穿戴和三星健康。锁定入口因手机系统而异，通常在任务卡片菜单里。");
        showSheet(sheet, this::backgroundSheet);
    }
    private void syncSheet() {
        CompanionUi.Sheet sheet = u.new Sheet("检查同步状态");
        sheet.step("检查手表连接", "打开三星智能穿戴，确认首页显示正确的手表型号与当前电量。需要核对手表备份时，可在手表设置的账号与备份页查看最近备份时间（如表款支持）。");
        sheet.action(R.drawable.ic_watch, "打开三星智能穿戴", "", this::openWear);
        sheet.step("刷新健康数据与账号同步", "打开三星健康，在“我的”页下拉刷新，查看今天的步数、最近一次睡眠和心率。在“设置 → 与三星账号同步”确认开关已开启，并核对最近同步时间。");
        sheet.action(R.drawable.ic_heart, "打开三星健康", "", () -> openCompanion(Catalog.HEALTH));
        sheet.step("部分卡片显示小锁", "国行三星健康 7.1.4.004 等版本可能提前显示功能卡片。部分功能取决于 One UI Watch 版本（如 One UI 9 Watch）、手表硬件或当地开放情况。点开卡片查看要求，用已有健康数据和账号同步时间判断同步状态。");
        showSheet(sheet, this::syncSheet);
    }
    private void drawAccess() {
        int status = shizuku();
        String[] states = {"未连接", "版本过低", "等待授权", "已授权"};
        String[] hints = {"在 Shizuku 中用无线调试或 root 启动服务。", "更新至 Shizuku 13 或更高版本后，重新启动服务。",
                "选择应用并点一键配置，按提示允许助手使用 Shizuku。", "可为选中的应用配置权限并核验结果。"};
        drawGuide(); u.gap(page, 15);
        LinearLayout statusBox = u.panel(u.hero, u.heroLine, 16, 15); page.addView(statusBox);
        LinearLayout state = u.row(); statusBox.addView(state);
        state.addView(u.tile(R.drawable.ic_shield, 42, status == 3 ? u.good : u.accent, status == 3 ? u.goodSoft : u.accentSoft), u.dp(42), u.dp(42));
        u.gap(state, 12);
        LinearLayout reading = u.column(); u.weight(state, reading);
        reading.addView(u.type("Shizuku", 14, u.muted, 500)); u.gap(reading, 1);
        reading.addView(u.type(states[status], 23, u.ink, 650));
        u.gap(statusBox, 10); statusBox.addView(u.type(hints[status], 14, u.muted, 400));
        if (status < 2) {
            u.gap(statusBox, 12);
            boolean hasManager = apps.pm.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null;
            statusBox.addView(u.button(hasManager ? "打开 Shizuku" : "查看启动指南", 0, true, this::openShizuku), CompanionUi.WRAP, CompanionUi.WRAP);
        }

        u.section(page, "选择应用");
        LinearLayout targets = u.panel(u.surface, u.border, 4, 3); page.addView(targets);
        List<String> selectable = new ArrayList<>(); boolean hasInstalled = false;
        for (String id : apps.ids()) {
            if (!PermissionRules.supports(id)) continue;
            PackageInfo local = apps.installed(id);
            if (local == null) continue;
            if (hasInstalled) u.rule(targets);
            hasInstalled = true;
            if (apps.trusted(local)) {
                selectable.add(id);
                CheckBox choice = new CheckBox(u.context); choice.setText(apps.title(id)); choice.setTextSize(16); choice.setTextColor(u.ink);
                choice.setMinHeight(u.dp(48)); u.pad(choice, 10, 2); targets.addView(choice);
                choice.setChecked(apps.prefs.getBoolean("selected." + id, true));
                choice.setOnCheckedChangeListener((button, on) -> {
                    apps.prefs.edit().putBoolean("selected." + id, on).apply(); updateGrantButton(status, selectable);
                });
            } else {
                LinearLayout identity = u.column(); u.pad(identity, 12, 8); targets.addView(identity);
                identity.addView(u.type(apps.title(id), 16, u.ink, 600)); u.gap(identity, 3);
                identity.addView(u.type("签名待核对，暂不可批量配置", 13, u.warning, 500));
                if (Catalog.plugin(id)) u.linkRow(targets, R.drawable.ic_shield, "核对插件签名", "", () -> reviewTrust(id));
            }
            u.linkRow(targets, R.drawable.ic_sliders, "系统权限与后台设置", "版本 " + installedVersion(local), () -> details(id));
        }
        if (!hasInstalled) u.linkRow(targets, R.drawable.ic_watch, "前往安装配套应用", "还未检测到可配置的配对组件", () -> switchPage(false));

        u.section(page, "配置内容");
        LinearLayout settings = u.panel(u.surface, u.border, 13, 11); page.addView(settings);
        settings.addView(u.type("配对权限", 16, u.ink, 600)); u.gap(settings, 3);
        settings.addView(u.type("按应用声明配置附近设备、发送通知，以及旧版蓝牙扫描所需的定位权限。", 13, u.muted, 400));
        u.gap(settings, 10); u.rule(settings);
        accessSwitch(settings, "允许手表读取手机通知", "穿戴应用或型号插件可读取微信等通知内容。", "mirror");
        u.rule(settings);
        accessSwitch(settings, "允许三星健康记录身体活动", "选中三星健康时，为其配置身体活动权限。", PermissionRules.Extra.MOTION.key);
        u.rule(settings);
        accessSwitch(settings, "位置信息", "需要定位功能时，为所选组件配置其声明的位置权限。", PermissionRules.Extra.LOCATION.key);
        u.rule(settings);
        accessSwitch(settings, "电话状态与通讯录", "用于手表来电和联系人同步，仅配置所选组件声明的权限。", PermissionRules.Extra.CALLS.key);
        u.rule(settings);
        accessSwitch(settings, "身体传感器", "需要读取传感器时，为所选组件配置其声明的身体传感器权限。", PermissionRules.Extra.SENSORS.key);
        u.gap(settings, 8);
        grantButton = u.button("一键配置权限", R.drawable.ic_shield, true, this::startAccess);
        settings.addView(grantButton); updateGrantButton(status, selectable);
        u.gap(page, 9);
        LinearLayout manual = u.panel(u.surface, u.border, 4, 1); page.addView(manual);
        u.linkRow(manual, R.drawable.ic_sliders, "系统通知使用权", "查看或更改可读取通知的应用", () -> go(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        String result = apps.prefs.getString("result", "");
        if (!result.isEmpty()) {
            u.section(page, "最近配置结果");
            LinearLayout report = u.panel(u.surface, u.border, 14, 12); page.addView(report);
            report.addView(u.mono(since("configured"), 13, u.muted)); u.gap(report, 6);
            TextView detail = u.type(result, 14, u.ink, 400); detail.setTextIsSelectable(true); report.addView(detail);
        }
    }
    private void accessSwitch(LinearLayout settings, String label, String explanation, String key) {
        Switch choice = new Switch(u.context); choice.setText(label); choice.setTextColor(u.ink); choice.setTextSize(15);
        choice.setSwitchPadding(u.dp(12)); choice.setMinimumHeight(u.dp(48)); settings.addView(choice);
        choice.setChecked(apps.prefs.getBoolean(key, false));
        choice.setOnCheckedChangeListener((view, on) -> apps.prefs.edit().putBoolean(key, on).apply());
        settings.addView(u.type(explanation, 13, u.muted, 400)); u.gap(settings, 9);
    }
    private void updateGrantButton(int status, List<String> selectable) {
        if (grantButton == null) return;
        boolean selected = false;
        for (String id : selectable) {
            if (apps.prefs.getBoolean("selected." + id, true)) { selected = true; break; }
        }
        availability(grantButton, status >= 2 && selected && !busy && !waitingAuth);
    }

    private void reviewTrust(String id){PackageInfo p=apps.installed(id);Set<String> certs=Apps.signatures(p,false);
        if(certs.size()!=1){message("无法确认签名","请使用系统设置管理该插件。");return;}
        new AlertDialog.Builder(u.context).setTitle("核对已安装的插件").setMessage(id+"\n\n签名 SHA-256\n"+certs.iterator().next()+"\n\n请确认这是你通过三星智能穿戴或可信原版安装包装好的插件。确认后允许助手为此签名配置配对权限。").setNegativeButton("返回",null)
                .setPositiveButton("信任此签名",(d,w)->{PackageInfo now=apps.installed(id);if(now!=null&&certs.equals(Apps.signatures(now,false)))apps.trustInstalledPlugin(now);render();}).show();}
    private final Shizuku.OnBinderReceivedListener binderReady=()->ui(this::render);
    private final Shizuku.OnBinderDeadListener binderLost=()->ui(()->{if(binding&&!executing){unbindFailed("Shizuku 已停止，请重新启动");}else render();});
    private final Shizuku.OnRequestPermissionResultListener permissionResult=(request,result)->ui(()->{
        if(request!=SHIZUKU || !waitingAuth)return;waitingAuth=false;
        if(result==PackageManager.PERMISSION_GRANTED)bindServiceForAccess();else {render();message("Shizuku 未授权","请在 Shizuku 的已授权应用页面允许手表配对助手，然后再次配置。");}});
    private void startAccess(){
        if(!free())return;accessSelection=new ArrayList<>();
        for(String id:apps.ids())if(apps.trusted(apps.installed(id)) && apps.prefs.getBoolean("selected."+id,true))accessSelection.add(id);
        if(accessSelection.isEmpty()){note("请先安装并选择至少一个签名已确认的应用");return;}
        accessMirror=apps.prefs.getBoolean("mirror",false);
        accessExtras=EnumSet.noneOf(PermissionRules.Extra.class);
        for(PermissionRules.Extra option:PermissionRules.Extra.values()) if(apps.prefs.getBoolean(option.key,false)) accessExtras.add(option);
        int state=shizuku();if(state<2){openShizuku();return;}
        if(state==2){try{if(Shizuku.shouldShowRequestPermissionRationale()){openShizuku();return;}waitingAuth=true;render();Shizuku.requestPermission(SHIZUKU);}
            catch(RuntimeException e){waitingAuth=false;render();message("授权请求失败",error(e));}return;}
        bindServiceForAccess();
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
            List<String> targets=new ArrayList<>(accessSelection);boolean mirror=accessMirror;
            Set<PermissionRules.Extra> extras=EnumSet.copyOf(accessExtras);
            workers.execute(()->{String result;try{result=Access.configure(apps,service,targets,mirror,extras);}catch(Exception e){result="连接中断，可重新执行核对已完成的项目。\n"+error(e);}
                String report=result;ui(()->{binding=false;executing=false;detachService();apps.prefs.edit().putString("result",report).putLong("configured",System.currentTimeMillis()).apply();finishWork();message("权限配置结果",report);});});});}
        @Override public void onServiceDisconnected(ComponentName name){ui(()->{if(binding&&!executing)unbindFailed("授权服务已断开");});}
    };
}
