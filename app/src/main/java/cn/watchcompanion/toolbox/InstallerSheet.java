package cn.watchcompanion.toolbox;

import android.widget.LinearLayout;
import android.widget.RadioButton;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.util.List;

/** All-scenario installer configuration sheet (Standard / Shizuku / Dhizuku / Root / Third-Party). */
final class InstallerSheet {
    interface Host {
        CompanionUi ui();
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void onInstallerChanged();
    }

    private InstallerSheet() {}

    static void show(Host host) {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("安装器设置"));
        populate(host, sheet);
        host.showSheet(sheet, () -> show(host));
    }

    private static void populate(Host host, UiOverlays.BottomSheet sheet) {
        CompanionUi u = host.ui();
        InstallerEngine.Mode current = InstallerEngine.savedMode(u.activity);
        sheet.setTitle(u.tr("安装器设置"));
        sheet.clearBody();

        LinearLayout modeCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_3, DesignTokens.SPACE_2);
        sheet.body.addView(modeCard, CompanionUi.MATCH, CompanionUi.WRAP);
        List<InstallerEngine.Mode> modes = InstallerEngine.availableModes();
        for (int index = 0; index < modes.size(); index++) {
            final InstallerEngine.Mode mode = modes.get(index);
            if (index > 0) {
                u.gap(modeCard, DesignTokens.SPACE_2);
                u.rule(modeCard);
                u.gap(modeCard, DesignTokens.SPACE_1);
            }
            String status = InstallerEngine.modeStatus(u.activity, mode);
            RadioButton radio = u.controls.styledRadioButton(u.tr(mode.labelZh), current == mode, () -> {
                InstallerEngine.saveMode(u.activity, mode);
                host.onInstallerChanged();
                if (sheet.dialog.isShowing()) {
                    sheet.refreshTheme(host.ui().controls);
                    populate(host, sheet);
                }
            });
            modeCard.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
            LinearLayout meta = u.row();
            modeCard.addView(meta, CompanionUi.MATCH, CompanionUi.WRAP);
            u.weight(meta, u.type(u.tr(mode.summaryZh), 12, u.muted, 400));
            u.gap(meta, DesignTokens.SPACE_2);
            boolean ready = "可用".equals(status) || "已就绪".equals(status) || "已检测到 su".equals(status);
            meta.addView(u.controls.statusPill(u.tr(status), ready ? u.good : u.muted, ready ? u.goodSoft : u.surface),
                    CompanionUi.WRAP, CompanionUi.WRAP);
        }

        if (current == InstallerEngine.Mode.THIRD_PARTY) {
            u.gap(sheet.body, DesignTokens.SPACE_4);
            sheet.body.addView(u.type(u.tr("已发现的第三方安装器"), 13, u.muted, 600));
            u.gap(sheet.body, DesignTokens.SPACE_2);
            List<InstallerEngine.Candidate> candidates = InstallerEngine.discoverThirdPartyInstallers(u.activity);
            String selectedPkg = InstallerEngine.savedThirdPartyPackage(u.activity);
            if (candidates.isEmpty()) {
                sheet.body.addView(u.controls.inlineAlert(u.tr("未检测到可处理 APK 的第三方安装器应用。"), u.warning, u.warningSoft),
                        CompanionUi.MATCH, CompanionUi.WRAP);
            } else {
                LinearLayout listCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
                sheet.body.addView(listCard, CompanionUi.MATCH, CompanionUi.WRAP);
                for (int index = 0; index < candidates.size(); index++) {
                    final InstallerEngine.Candidate candidate = candidates.get(index);
                    if (index > 0) u.insetRule(listCard, DesignTokens.SPACE_2);
                    String label = candidate.label + "（" + candidate.packageName + "）";
                    RadioButton radio = u.controls.styledRadioButton(label, selectedPkg.equals(candidate.packageName), () -> {
                        InstallerEngine.saveThirdPartyPackage(u.activity, candidate.packageName);
                        host.onInstallerChanged();
                        if (sheet.dialog.isShowing()) {
                            sheet.refreshTheme(host.ui().controls);
                            populate(host, sheet);
                        }
                    });
                    listCard.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
                }
            }
        }

        u.gap(sheet.body, DesignTokens.SPACE_3);
        String footer = EditionCapabilities.isRootInstallerSupported()
                ? "静默安装（Shizuku / Dhizuku / Root）均在完成原有包名与发布者签名校验后执行，并支持历史版本回退时的降级安装标志。"
                : "静默安装（Shizuku / Dhizuku）均在完成原有包名与发布者签名校验后执行，并支持历史版本回退时的降级安装标志。";
        sheet.body.addView(u.type(u.tr(footer), 12, u.muted, 400));
    }
}
