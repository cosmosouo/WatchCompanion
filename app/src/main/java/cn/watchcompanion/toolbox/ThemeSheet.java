package cn.watchcompanion.toolbox;

import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import cn.watchcompanion.toolbox.ui.UiOverlays;

/** Full theme customization sheet: AMOLED pure black, custom seed color, 9 Material styles, 2021/2025 spec. */
final class ThemeSheet {
    interface Host {
        CompanionUi ui();
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void onThemeChanged();
    }

    private ThemeSheet() {}

    static void show(Host host) {
        show(host, 0);
    }

    private static void show(Host host, int scrollY) {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("主题自定义"));
        sheet.restoreScrollY(scrollY);
        populate(host, sheet);
        host.showSheet(sheet, () -> show(host, sheet.scrollY()));
    }

    private static void populate(Host host, UiOverlays.BottomSheet sheet) {
        CompanionUi u = host.ui();
        ThemeConfig config = ThemeConfig.load(u.activity);
        sheet.setTitle(u.tr("主题自定义"));
        sheet.clearBody();

        // Live preview card
        LinearLayout preview = u.controls.card(u.paper, u.border, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
        sheet.body.addView(preview, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout previewInner = u.controls.card(u.surface, u.border, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
        preview.addView(previewInner, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout previewRow = u.row();
        previewInner.addView(previewRow, CompanionUi.MATCH, CompanionUi.WRAP);
        previewRow.addView(u.tile(R.drawable.ic_watch, 34, u.accent, u.accentSoft), u.dp(34), u.dp(34));
        u.gap(previewRow, DesignTokens.SPACE_3);
        LinearLayout previewText = u.column();
        u.weight(previewRow, previewText);
        previewText.addView(u.type(u.tr("星表互联"), 14, u.ink, 650));
        String specTag = config.source == ThemeConfig.ColorSource.DEFAULT
                ? (config.amoledDark ? "Default · AMOLED" : "Default")
                : config.paletteStyle.labelZh + " · " + config.colorSpec.labelZh;
        previewText.addView(u.mono(specTag, 11, u.muted));
        previewRow.addView(u.controls.statusPill(ThemeConfig.formatHex(u.accent), u.accent, u.accentSoft), CompanionUi.WRAP, CompanionUi.WRAP);
        u.gap(sheet.body, DesignTokens.SPACE_4);

        // Appearance mode (System / Light / Dark)
        sheet.body.addView(u.type(u.tr("外观"), 13, u.muted, 600));
        u.gap(sheet.body, DesignTokens.SPACE_2);
        LinearLayout modeGroup = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        sheet.body.addView(modeGroup, CompanionUi.MATCH, CompanionUi.WRAP);
        ThemeConfig.ColorMode[] modes = {ThemeConfig.ColorMode.SYSTEM, ThemeConfig.ColorMode.LIGHT, ThemeConfig.ColorMode.DARK};
        String[] modeLabels = {u.tr("跟随系统"), u.tr("浅色"), u.tr("深色")};
        for (int i = 0; i < modes.length; i++) {
            final ThemeConfig.ColorMode mode = modes[i];
            if (i > 0) u.insetRule(modeGroup, DesignTokens.SPACE_2);
            RadioButton radio = u.controls.styledRadioButton(modeLabels[i], config.mode == mode, () -> {
                config.withMode(mode).save(u.activity);
                reopen(host, sheet);
            });
            modeGroup.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);

        // AMOLED pure black toggle
        LinearLayout amoledCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        sheet.body.addView(amoledCard, CompanionUi.MATCH, CompanionUi.WRAP);
        LinearLayout amoledRow = u.controls.switchRow(
                u.tr("AMOLED 纯黑"),
                u.tr("深色模式下将画布背景切换为 #000000 纯黑，减少 OLED 功耗。"),
                config.amoledDark,
                (v, enabled) -> {
                    config.withAmoledDark(enabled).save(u.activity);
                    reopen(host, sheet);
                }
        );
        amoledCard.addView(amoledRow, CompanionUi.MATCH, CompanionUi.WRAP);
        u.gap(sheet.body, DesignTokens.SPACE_4);

        // Color source (Default / Monet / Custom)
        sheet.body.addView(u.type(u.tr("色彩来源"), 13, u.muted, 600));
        u.gap(sheet.body, DesignTokens.SPACE_2);
        LinearLayout sourceGroup = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        sheet.body.addView(sourceGroup, CompanionUi.MATCH, CompanionUi.WRAP);
        ThemeConfig.ColorSource[] sources = {ThemeConfig.ColorSource.DEFAULT, ThemeConfig.ColorSource.MONET, ThemeConfig.ColorSource.CUSTOM};
        String[] sourceLabels = {u.tr("默认典雅"), u.tr("动态取色 (Monet)"), u.tr("自定义种子色")};
        for (int i = 0; i < sources.length; i++) {
            final ThemeConfig.ColorSource src = sources[i];
            if (i > 0) u.insetRule(sourceGroup, DesignTokens.SPACE_2);
            RadioButton radio = u.controls.styledRadioButton(sourceLabels[i], config.source == src, () -> {
                config.withSource(src).save(u.activity);
                reopen(host, sheet);
            });
            sourceGroup.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
        }

        // Custom seed color swatches & hex editor
        if (config.source == ThemeConfig.ColorSource.CUSTOM) {
            u.gap(sheet.body, DesignTokens.SPACE_4);
            sheet.body.addView(u.type(u.tr("种子色"), 13, u.muted, 600));
            u.gap(sheet.body, DesignTokens.SPACE_2);
            LinearLayout seedCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_3, DesignTokens.SPACE_3);
            sheet.body.addView(seedCard, CompanionUi.MATCH, CompanionUi.WRAP);
            addSwatchRows(host, u, config, sheet, seedCard);
            u.gap(seedCard, DesignTokens.SPACE_3);
            LinearLayout hexRow = u.row();
            seedCard.addView(hexRow, CompanionUi.MATCH, CompanionUi.WRAP);
            View liveSwatch = new View(u.context);
            liveSwatch.setBackground(u.tokens.shape(config.seedColor, DesignTokens.RADIUS_PILL, u.border));
            liveSwatch.setContentDescription(u.tr("当前种子色预览"));
            hexRow.addView(liveSwatch, u.dp(28), u.dp(28));
            u.gap(hexRow, DesignTokens.SPACE_2);
            EditText hexInput = u.controls.styledTextField("#RRGGBB", ThemeConfig.formatHex(config.seedColor),
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            hexInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
            u.weight(hexRow, hexInput);
            u.gap(hexRow, DesignTokens.SPACE_2);
            TextView hexError = u.type("", 12, u.danger, 500);
            hexError.setVisibility(View.GONE);
            Runnable commitHex = () -> {
                Integer parsed = ThemeConfig.parseHex(hexInput.getText().toString());
                if (parsed == null) {
                    hexError.setText(u.tr("请输入 6 位十六进制色值，例如 #5B7CFF"));
                    hexError.setVisibility(View.VISIBLE);
                    return;
                }
                config.withSource(ThemeConfig.ColorSource.CUSTOM).withSeedColor(parsed).save(u.activity);
                reopen(host, sheet);
            };
            hexInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    Integer parsed = ThemeConfig.parseHex(s == null ? "" : s.toString());
                    if (parsed != null) {
                        liveSwatch.setBackground(u.tokens.shape(parsed, DesignTokens.RADIUS_PILL, u.border));
                        hexError.setVisibility(View.GONE);
                    }
                }
                @Override public void afterTextChanged(Editable s) {}
            });
            hexInput.setOnEditorActionListener((view, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_UP)) {
                    commitHex.run();
                    return true;
                }
                return false;
            });
            Button applyHex = u.button(u.tr("保存"), 0, true, commitHex);
            hexRow.addView(applyHex, CompanionUi.WRAP, CompanionUi.WRAP);
            u.gap(seedCard, DesignTokens.SPACE_1);
            seedCard.addView(hexError, CompanionUi.MATCH, CompanionUi.WRAP);
        }

        // 9 Material palette styles & 2021/2025 color spec (active for Monet & Custom)
        if (config.source != ThemeConfig.ColorSource.DEFAULT) {
            u.gap(sheet.body, DesignTokens.SPACE_4);
            sheet.body.addView(u.type(u.tr("Material 调色盘风格"), 13, u.muted, 600));
            u.gap(sheet.body, DesignTokens.SPACE_2);
            LinearLayout paletteGroup = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
            sheet.body.addView(paletteGroup, CompanionUi.MATCH, CompanionUi.WRAP);
            ThemeConfig.PaletteStyle[] styles = ThemeConfig.PaletteStyle.values();
            for (int i = 0; i < styles.length; i++) {
                final ThemeConfig.PaletteStyle style = styles[i];
                if (i > 0) u.insetRule(paletteGroup, DesignTokens.SPACE_2);
                RadioButton radio = u.controls.styledRadioButton(u.tr(style.labelZh), config.paletteStyle == style, () -> {
                    config.withPaletteStyle(style).save(u.activity);
                    reopen(host, sheet);
                });
                paletteGroup.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
            }

            u.gap(sheet.body, DesignTokens.SPACE_4);
            sheet.body.addView(u.type(u.tr("色彩规范"), 13, u.muted, 600));
            u.gap(sheet.body, DesignTokens.SPACE_2);
            LinearLayout specGroup = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
            sheet.body.addView(specGroup, CompanionUi.MATCH, CompanionUi.WRAP);
            ThemeConfig.ColorSpec[] specs = ThemeConfig.ColorSpec.values();
            for (int i = 0; i < specs.length; i++) {
                final ThemeConfig.ColorSpec spec = specs[i];
                if (i > 0) u.insetRule(specGroup, DesignTokens.SPACE_2);
                RadioButton radio = u.controls.styledRadioButton(u.tr(spec.labelZh), config.colorSpec == spec, () -> {
                    config.withColorSpec(spec).save(u.activity);
                    reopen(host, sheet);
                });
                specGroup.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
            }
            if (!config.paletteStyle.supportsSpec2025) {
                u.gap(sheet.body, DesignTokens.SPACE_2);
                sheet.body.addView(u.type("当前调色盘风格在 2021 与 2025 规范下输出一致；色调点、中性、鲜明与表现力支持 2025 规范差异。", 12, u.muted, 400));
            }
        }
    }

    private static void reopen(Host host, UiOverlays.BottomSheet sheet) {
        host.onThemeChanged();
        if (sheet.dialog.isShowing()) {
            sheet.refreshTheme(host.ui().controls);
            populate(host, sheet);
        }
    }

    private static void addSwatchRows(Host host, CompanionUi u, ThemeConfig config,
                                      UiOverlays.BottomSheet sheet, LinearLayout parent) {
        int perRow = 5;
        for (int rowStart = 0; rowStart < ThemeConfig.SEED_PRESETS.length; rowStart += perRow) {
            if (rowStart > 0) u.gap(parent, DesignTokens.SPACE_2);
            LinearLayout row = u.row();
            parent.addView(row, CompanionUi.MATCH, CompanionUi.WRAP);
            for (int i = rowStart; i < Math.min(rowStart + perRow, ThemeConfig.SEED_PRESETS.length); i++) {
                final int color = ThemeConfig.SEED_PRESETS[i];
                boolean selected = (config.seedColor & 0x00FFFFFF) == (color & 0x00FFFFFF);
                FrameLayout cell = new FrameLayout(u.context);
                cell.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
                cell.setMinimumWidth(u.dp(DesignTokens.TOUCH_MIN));
                cell.setContentDescription("种子色 " + ThemeConfig.formatHex(color));
                View dot = new View(u.context);
                dot.setBackground(u.tokens.shape(color, DesignTokens.RADIUS_PILL, selected ? u.ink : u.border));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(u.dp(32), u.dp(32), Gravity.CENTER);
                cell.addView(dot, lp);
                if (selected) {
                    cell.addView(u.icon(R.drawable.ic_check, 16, Color.WHITE),
                            new FrameLayout.LayoutParams(u.dp(16), u.dp(16), Gravity.CENTER));
                }
                u.controls.makeTappable(cell, Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false, false, () -> {
                    config.withSource(ThemeConfig.ColorSource.CUSTOM).withSeedColor(color).save(u.activity);
                    reopen(host, sheet);
                });
                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, u.dp(DesignTokens.TOUCH_MIN), 1f);
                row.addView(cell, cellLp);
            }
        }
    }
}
