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

    private HistorySheet() {}

    static void show(Host host, String id, HistoryCatalog.Source source) {
        showPage(host, id, source == null ? HistoryCatalog.Source.saved(host.ui().activity) : source, new ArrayList<>(), 0, true, null);
    }

    private static void showPage(Host host, String id, HistoryCatalog.Source source,
                                 List<HistoryCatalog.VersionEntry> accumulated, Integer nextOffset,
                                 boolean loading, String errorMessage) {
        CompanionUi u = host.ui();
        HistoryCatalog.Source.save(u.activity, source);
        UiOverlays.BottomSheet sheet = u.sheet(host.apps().title(id) + " · " + u.tr("历史版本回退"));

        // Top source switcher segmented row
        LinearLayout switcher = u.row();
        switcher.setBackground(u.shape(u.subtle, DesignTokens.RADIUS_CONTROL, u.border));
        u.controls.pad(switcher, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        sheet.body.addView(switcher, CompanionUi.MATCH, CompanionUi.WRAP);
        for (HistoryCatalog.Source option : HistoryCatalog.Source.values()) {
            if (option == HistoryCatalog.Source.APKMIRROR && !Catalog.listed(id)) continue;
            boolean active = option == source;
            TextView chip = u.type(u.tr(option.label), 12, active ? u.accent : u.muted, active ? 650 : 500);
            chip.setGravity(Gravity.CENTER);
            chip.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
            u.controls.pad(chip, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
            u.controls.makeTappable(chip, active ? u.surface : Color.TRANSPARENT, DesignTokens.RADIUS_BADGE,
                    active ? u.border : 0, false, false, () -> {
                        sheet.dialog.dismiss();
                        if (option == HistoryCatalog.Source.APKMIRROR) {
                            host.openApkMirror(id);
                        } else {
                            show(host, id, option);
                        }
                    });
            u.weight(switcher, chip);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);

        PackageInfo local = host.apps().installed(id);
        long installedCode = local == null ? -1L : local.getLongVersionCode();
        if (local != null) {
            String installedVer = local.versionName == null ? Long.toString(installedCode) : local.versionName;
            sheet.body.addView(u.mono(u.tr("本机版本") + " " + installedVer + " (" + installedCode + ")", 12, u.muted));
            u.gap(sheet.body, DesignTokens.SPACE_2);
        }

        if (errorMessage != null && !errorMessage.isEmpty()) {
            sheet.body.addView(u.controls.inlineAlert(errorMessage, u.warning, u.warningSoft), CompanionUi.MATCH, CompanionUi.WRAP);
            u.gap(sheet.body, DesignTokens.SPACE_3);
            Button retry = u.button(u.tr("重试"), R.drawable.ic_update, true, () -> {
                sheet.dialog.dismiss();
                show(host, id, source);
            });
            sheet.body.addView(retry, CompanionUi.WRAP, CompanionUi.WRAP);
        } else if (loading && accumulated.isEmpty()) {
            sheet.body.addView(u.controls.loadingBanner(u.tr("正在加载历史版本…"), null).root, CompanionUi.MATCH, CompanionUi.WRAP);
        } else if (accumulated.isEmpty()) {
            sheet.body.addView(u.controls.inlineAlert(u.tr("暂无历史版本记录") + "，可切换上方版本来源重试。", u.muted, u.subtle),
                    CompanionUi.MATCH, CompanionUi.WRAP);
        } else {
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
                        titleRow.addView(u.controls.statusPill("当前版本", u.good, u.goodSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    } else if (entry.versionCode < installedCode) {
                        titleRow.addView(u.controls.statusPill("可回退", u.warning, u.warningSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    } else {
                        titleRow.addView(u.controls.statusPill("更新", u.info, u.infoSoft), CompanionUi.WRAP, CompanionUi.WRAP);
                    }
                }
                u.gap(col, 3);
                StringBuilder meta = new StringBuilder();
                if (entry.versionCode > 0) meta.append("code ").append(entry.versionCode);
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
                        host.downloadHistorical(id, release, source.label);
                    } catch (Exception e) {
                        host.note(e.getMessage() == null ? "无法解析历史版本下载链接" : e.getMessage());
                    }
                });
                listCard.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
            }
            if (nextOffset != null) {
                u.gap(sheet.body, DesignTokens.SPACE_3);
                Button more = u.button(u.tr("加载更多历史版本"), R.drawable.ic_history, false, () -> {
                    sheet.dialog.dismiss();
                    showPage(host, id, source, accumulated, nextOffset, true, null);
                });
                sheet.body.addView(more, CompanionUi.MATCH, CompanionUi.WRAP);
            }
        }

        u.gap(sheet.body, DesignTokens.SPACE_3);
        sheet.body.addView(u.type("回退到更低版本时仍强制核验包名与发布者签名；若使用系统标准安装器降级，Android 可能需要先卸载新版，或切换 Shizuku / Dhizuku / Root 安装器。", 12, u.muted, 400));

        host.showSheet(sheet, () -> showPage(host, id, source, accumulated, nextOffset, false, errorMessage));

        if (loading) {
            final int offsetToLoad = nextOffset == null ? 0 : nextOffset;
            host.workers().execute(() -> {
                try {
                    HistoryCatalog.Page page = HistoryCatalog.fetch(id, source, offsetToLoad);
                    List<HistoryCatalog.VersionEntry> merged = new ArrayList<>(accumulated);
                    merged.addAll(page.items);
                    host.uiPost(() -> {
                        if (sheet.dialog.isShowing()) {
                            sheet.dialog.dismiss();
                            showPage(host, id, source, merged, page.nextOffset, false, null);
                        }
                    });
                } catch (Exception e) {
                    String msg = e.getMessage() == null ? "历史版本加载失败" : e.getMessage();
                    host.uiPost(() -> {
                        if (sheet.dialog.isShowing()) {
                            sheet.dialog.dismiss();
                            showPage(host, id, source, accumulated, nextOffset, false, msg);
                        }
                    });
                }
            });
        }
    }
}
