package cn.watchcompanion.toolbox;

import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/** Historical versions rollback sheet with live source switcher (HAIS / Wandoujia / APKMirror). */
final class HistorySheet {
    interface Host {
        Apps apps();
        CompanionUi ui();
        ExecutorService workers();
        void uiPost(Runnable action);
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void downloadHistorical(String id, Catalog.Release release, String sourceLabel);
        void openApkMirror(String id);
        void note(String message);
    }

    private final Host host;
    private final String id;
    private HistoryCatalog.Source source;
    private boolean usingFallback;
    private final List<HistoryCatalog.VersionEntry> accumulated = new ArrayList<>();
    private UiOverlays.BottomSheet current;
    private Integer nextOffset = 0;
    private boolean loading;
    private String errorMessage;

    private HistorySheet(Host host, String id, HistoryCatalog.Source source) {
        this.host = host;
        this.id = id;
        HistoryCatalog.Source preferred = source == null ? HistoryCatalog.Source.saved(host.ui().activity) : source;
        this.source = preferred.forPackage(id);
        if (this.source == preferred) HistoryCatalog.Source.save(host.ui().activity, this.source);
    }

    static void show(Host host, String id, HistoryCatalog.Source source) {
        HistorySheet sheet = new HistorySheet(host, id, source);
        if (sheet.source == HistoryCatalog.Source.APKMIRROR) host.openApkMirror(id);
        else sheet.loadNext();
    }

    private void loadNext() {
        if (loading || nextOffset == null) return;
        int offset = nextOffset;
        HistoryCatalog.Source selected = source;
        loading = true;
        errorMessage = null;
        redraw();
        host.workers().execute(() -> {
            try {
                HistoryCatalog.Page page = HistoryCatalog.fetch(id, selected, offset);
                host.uiPost(() -> {
                    if (!accepts(selected)) return;
                    Integer next = page.nextOffset != null && page.nextOffset > offset ? page.nextOffset : null;
                    if (page.items.isEmpty() && next == null && automaticFallback(offset)) {
                        loadFallback();
                        return;
                    }
                    int previousSize = accumulated.size();
                    for (HistoryCatalog.VersionEntry item : page.items) {
                        if (item.source == HistoryCatalog.Source.APTOIDE && accumulated.stream()
                                .anyMatch(existing -> existing.versionCode == item.versionCode)) continue;
                        accumulated.add(item);
                    }
                    nextOffset = next;
                    if (previousSize == accumulated.size() && !page.items.isEmpty()) nextOffset = null;
                    loading = false;
                    redraw();
                });
            } catch (Exception failure) {
                host.uiPost(() -> {
                    if (!accepts(selected)) return;
                    if (automaticFallback(offset) && (failure instanceof java.io.IOException || failure instanceof org.json.JSONException)) {
                        loadFallback();
                        return;
                    }
                    errorMessage = NetworkErrors.message(failure, host.ui().language);
                    if (selected == HistoryCatalog.Source.WANDOUJIA && failure instanceof java.net.SocketTimeoutException) {
                        errorMessage = host.ui().tr("豌豆荚响应超时，可重试或切换来源");
                    }
                    loading = false;
                    redraw();
                });
            }
        });
    }

    private boolean accepts(HistoryCatalog.Source selected) {
        return loading && source == selected && current.dialog.isShowing();
    }

    private boolean automaticFallback(int offset) {
        return offset == 0 && canUseFallback() && host.apps().prefs.getBoolean(AptoideStore.AUTO, false);
    }

    private boolean canUseFallback() {
        return accumulated.isEmpty() && source != HistoryCatalog.Source.APTOIDE && AptoideStore.supports(id);
    }

    private boolean offerFallback() {
        if (!canUseFallback()) return false;
        if (nextOffset == null) return !loading;
        if (nextOffset != 0) return false;
        return loading ? source == HistoryCatalog.Source.WANDOUJIA : errorMessage != null;
    }

    private void loadFallback() {
        usingFallback = true;
        source = HistoryCatalog.Source.APTOIDE;
        nextOffset = 0;
        loading = false;
        loadNext();
    }

    private void redraw() {
        CompanionUi u = host.ui();
        boolean reuse = current != null && current.dialog.isShowing();
        UiOverlays.BottomSheet sheet = reuse
                ? current
                : u.sheet(u.tr(host.apps().title(id)) + " · " + u.tr("历史版本回退"));
        current = sheet;
        if (reuse) {
            sheet.refreshTheme(u.controls);
            sheet.setTitle(u.tr(host.apps().title(id)) + " · " + u.tr("历史版本回退"));
            sheet.clearBody();
        }
        populateBody(sheet, u);
        if (!reuse) {
            host.showSheet(sheet, () -> {
                current = null;
                redraw();
            });
        }
    }

    private void switchSource(HistoryCatalog.Source option) {
        HistoryCatalog.Source resolved = option.forPackage(id);
        if (resolved == option) HistoryCatalog.Source.save(host.ui().activity, resolved);
        this.source = resolved;
        this.usingFallback = false;
        this.accumulated.clear();
        this.nextOffset = 0;
        this.loading = false;
        this.errorMessage = null;
        loadNext();
    }

    private void populateBody(UiOverlays.BottomSheet sheet, CompanionUi u) {
        // Top source switcher segmented row
        LinearLayout switcher = u.column();
        switcher.setBackground(u.shape(u.subtle, DesignTokens.RADIUS_CONTROL, u.border));
        u.controls.pad(switcher, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        sheet.body.addView(switcher, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout choices = u.row();
        switcher.addView(choices, CompanionUi.MATCH, CompanionUi.WRAP);
        for (HistoryCatalog.Source option : HistoryCatalog.Source.values()) {
            if (option == HistoryCatalog.Source.APKMIRROR && !Catalog.listed(id)) continue;
            if (option == HistoryCatalog.Source.APTOIDE) {
                if (!AptoideStore.supports(id)) continue;
                choices = u.row();
                switcher.addView(choices, CompanionUi.MATCH, CompanionUi.WRAP);
            }
            boolean active = option == source;
            TextView chip = u.type(u.tr(option.label), 12, active ? u.accent : u.muted, active ? 650 : 500);
            chip.setGravity(Gravity.CENTER);
            chip.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
            u.controls.pad(chip, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
            u.controls.makeTappable(chip, active ? u.surface : Color.TRANSPARENT, DesignTokens.RADIUS_BADGE,
                    active ? u.border : 0, false, false, () -> {
                        if (!sheet.dialog.isShowing() || (active && (loading || usingFallback))) return;
                        if (option == HistoryCatalog.Source.APKMIRROR) {
                            sheet.dialog.dismiss();
                            host.openApkMirror(id);
                        } else {
                            switchSource(option);
                        }
                    });
            u.weight(choices, chip);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);
        if (usingFallback) {
            sheet.body.addView(u.type(u.tr("已临时切换至 Aptoide，首选来源不变"), 12, u.muted, 400));
            u.gap(sheet.body, DesignTokens.SPACE_2);
        }

        PackageInfo local = host.apps().installed(id);
        long installedCode = local == null ? -1L : local.getLongVersionCode();
        if (local != null) {
            String installedVer = local.versionName == null ? Long.toString(installedCode) : local.versionName;
            sheet.body.addView(u.mono(u.tr("本机版本") + " " + installedVer + " (" + installedCode + ")", 12, u.muted));
            u.gap(sheet.body, DesignTokens.SPACE_2);
        }

        if (!accumulated.isEmpty()) {
            LinearLayout listCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
            sheet.body.addView(listCard, CompanionUi.MATCH, CompanionUi.WRAP);
            SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            for (int i = 0; i < accumulated.size(); i++) {
                final HistoryCatalog.VersionEntry entry = accumulated.get(i);
                if (i > 0) u.insetRule(listCard, DesignTokens.SPACE_3);
                LinearLayout row = u.row();
                u.controls.pad(row, DesignTokens.SPACE_3, DesignTokens.SPACE_3, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
                row.setMinimumHeight(u.dp(56));
                LinearLayout col = u.column();
                u.weight(row, col);
                String verTitle = entry.versionName.isEmpty() ? "v" + entry.versionCode : entry.versionName;
                LinearLayout titleRow = u.row();
                col.addView(titleRow, CompanionUi.MATCH, CompanionUi.WRAP);
                titleRow.addView(u.type(verTitle, 15, u.ink, 600));
                if (installedCode > 0 && entry.versionCode > 0) {
                    u.gap(titleRow, DesignTokens.SPACE_2);
                    if (entry.versionCode == installedCode) {
                        titleRow.addView(u.controls.statusPill(u.tr("当前版本"), u.good, u.goodSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    } else if (entry.versionCode < installedCode) {
                        titleRow.addView(u.controls.statusPill(u.tr("可回退"), u.warning, u.warningSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    } else {
                        titleRow.addView(u.controls.statusPill(u.tr("更新"), u.info, u.infoSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    }
                }
                u.gap(col, 3);
                StringBuilder meta = new StringBuilder();
                if (entry.versionCode > 0) meta.append(u.tr("内部版本")).append(" ").append(entry.versionCode);
                if (entry.size > 0) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(NetworkMonitor.formatBytes(entry.size));
                }
                if (entry.updatedAtMillis > 0) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(dateFmt.format(new Date(entry.updatedAtMillis)));
                }
                col.addView(u.mono(meta.toString(), 12, u.muted));
                u.gap(row, DesignTokens.SPACE_2);
                row.addView(u.icon(R.drawable.ic_update, 18, u.accent), u.dp(18), u.dp(18));
                u.tappable(row, Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, () -> {
                    sheet.dialog.dismiss();
                    try {
                        Catalog.Release release = HistoryCatalog.toRelease(entry);
                        host.downloadHistorical(id, release, entry.source.label);
                    } catch (Exception e) {
                        host.note(NetworkErrors.message(e, u.language));
                    }
                });
                listCard.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
            }
            u.gap(sheet.body, DesignTokens.SPACE_3);
        }

        if (loading) {
            sheet.body.addView(u.controls.loadingBanner(u.tr("正在加载历史版本…"), null).root, CompanionUi.MATCH, CompanionUi.WRAP);
        } else if (nextOffset != null) {
            boolean retry = errorMessage != null;
            if (retry) {
                sheet.body.addView(u.controls.inlineAlert(errorMessage, u.warning, u.warningSoft), CompanionUi.MATCH, CompanionUi.WRAP);
                u.gap(sheet.body, DesignTokens.SPACE_3);
            }
            Button more = u.button(u.tr(retry ? "重试" : "加载更多历史版本"),
                    retry ? R.drawable.ic_update : R.drawable.ic_history, retry, () -> {
                        if (sheet.dialog.isShowing()) loadNext();
                    });
            sheet.body.addView(more, CompanionUi.MATCH, CompanionUi.WRAP);
        } else if (accumulated.isEmpty()) {
            sheet.body.addView(u.controls.inlineAlert(u.tr("暂无历史版本记录，可切换上方来源重试。"), u.muted, u.subtle),
                    CompanionUi.MATCH, CompanionUi.WRAP);
        }
        if (offerFallback()) {
            u.gap(sheet.body, DesignTokens.SPACE_2);
            sheet.body.addView(u.button(u.tr("仅本次使用 Aptoide"), R.drawable.ic_history, !loading && errorMessage == null, () -> {
                if (sheet.dialog.isShowing() && canUseFallback()) loadFallback();
            }), CompanionUi.MATCH, CompanionUi.WRAP);
        }

        u.gap(sheet.body, DesignTokens.SPACE_3);
        sheet.body.addView(u.type("回退到更低版本时仍强制核验包名与发布者签名；若使用系统标准安装器降级，Android 可能需要先卸载新版，或切换 Shizuku / Dhizuku / Root 安装器。", 12, u.muted, 400));
    }
}
