package cn.watchcompanion.toolbox;

import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Searchable Settings sheet covering switches, sources, installer, theme, language, and quick entries. */
final class SettingsSheet {
    interface Host {
        Apps apps();
        CompanionUi ui();
        NetworkMonitor network();
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void onSettingsChanged();
        void openStoreSheet();
        void openThemeSheet();
        void openInstallerSheet();
        void openHistoryPicker();
        void openPermissionsTab();
        void openDiagnosticLog();
        void openPairingGuide();
        void openBackgroundGuide();
        void openSyncGuide();
    }

    static final class SearchItem {
        final String group;
        final String title;
        final String summary;
        final String keywords;
        final int iconRes;
        final boolean isToggle;
        final boolean checked;
        final boolean searchOnly;
        final Runnable onClick;
        final android.widget.CompoundButton.OnCheckedChangeListener onToggle;

        private SearchItem(String group, String title, String summary, String keywords, int iconRes,
                           boolean isToggle, boolean checked, boolean searchOnly, Runnable onClick,
                           android.widget.CompoundButton.OnCheckedChangeListener onToggle) {
            this.group = group;
            this.title = title;
            this.summary = summary;
            this.keywords = keywords;
            this.iconRes = iconRes;
            this.isToggle = isToggle;
            this.checked = checked;
            this.searchOnly = searchOnly;
            this.onClick = onClick;
            this.onToggle = onToggle;
        }

        static SearchItem toggle(String group, String title, String summary, String keywords,
                                 boolean checked, android.widget.CompoundButton.OnCheckedChangeListener onToggle) {
            return new SearchItem(group, title, summary, keywords, 0, true, checked, false, null, onToggle);
        }

        static SearchItem searchOnlyToggle(String group, String title, String summary, String keywords,
                                           boolean checked, android.widget.CompoundButton.OnCheckedChangeListener onToggle) {
            return new SearchItem(group, title, summary, keywords, 0, true, checked, true, null, onToggle);
        }

        static SearchItem link(String group, String title, String summary, String keywords, int iconRes, Runnable onClick) {
            return new SearchItem(group, title, summary, keywords, iconRes, false, false, false, onClick, null);
        }

        static SearchItem searchOnlyLink(String group, String title, String summary, String keywords, int iconRes, Runnable onClick) {
            return new SearchItem(group, title, summary, keywords, iconRes, false, false, true, onClick, null);
        }

        boolean matches(String query) {
            if (query == null || query.trim().isEmpty()) return !searchOnly;
            String needle = query.trim().toLowerCase(Locale.ROOT);
            return title.toLowerCase(Locale.ROOT).contains(needle)
                    || summary.toLowerCase(Locale.ROOT).contains(needle)
                    || group.toLowerCase(Locale.ROOT).contains(needle)
                    || keywords.toLowerCase(Locale.ROOT).contains(needle);
        }
    }

    private SettingsSheet() {}

    static List<SearchItem> buildItems(Host host, UiOverlays.BottomSheet sheet) {
        CompanionUi u = host.ui();
        Apps apps = host.apps();
        NetworkMonitor net = host.network();
        ThemeConfig theme = ThemeConfig.load(u.activity);
        InstallerEngine.Mode installerMode = InstallerEngine.savedMode(u.activity);
        Catalog.Store store = Catalog.Store.saved(apps.prefs.getString("catalog.store", ""));
        I18n.Language savedLang = I18n.saved(u.activity);
        String gNet = u.tr("下载与网络");
        String gInstall = u.tr("安装器");
        String gLook = u.tr("外观与语言");
        String gLang = u.tr("语言");
        String gQuick = u.tr("快捷入口");

        List<SearchItem> items = new ArrayList<>();
        items.add(SearchItem.toggle(
                gNet,
                u.tr("流量下载提醒"),
                "在移动数据或计费网络下开始下载前确认应用数量与预计大小",
                "流量 移动数据 计费 网络 提醒 metered cellular prompt data",
                net.meteredPromptEnabled(),
                (v, on) -> { net.setMeteredPromptEnabled(on); host.onSettingsChanged(); }
        ));
        items.add(SearchItem.toggle(
                gNet,
                u.tr("仅非计费网络下载"),
                "切换到计费网络时自动暂停并保留断点续传数据",
                "wifi 非计费 仅wifi 暂停 续传 unmetered metered pause resume",
                net.onlyUnmeteredEnabled(),
                (v, on) -> { net.setOnlyUnmeteredEnabled(on); host.onSettingsChanged(); }
        ));
        items.add(SearchItem.link(
                gLang,
                u.tr("应用语言"),
                savedLang.label(u.language),
                "语言 简体 繁体 台湾 香港 english locale language zh en",
                R.drawable.ic_globe,
                () -> { sheet.dialog.dismiss(); showLanguageSheet(host); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gNet,
                u.tr("更新源"),
                store.label + (store == Catalog.Store.GALAXY && GalaxyStore.Region.saved(u.activity) == GalaxyStore.Region.GLOBAL ? "（国际区）" : ""),
                "商店 更新源 galaxy samsung 腾讯 应用宝 google play aptoide 国际区 store source",
                R.drawable.ic_layers,
                () -> { sheet.dialog.dismiss(); host.openStoreSheet(); }
        ));
        items.add(SearchItem.searchOnlyToggle(
                gNet,
                "自动尝试 Aptoide",
                "主商店无合适包或历史库首屏无结果时自动尝试 Aptoide",
                "aptoide 备用源 mirror fallback",
                apps.prefs.getBoolean(AptoideStore.AUTO, false),
                (v, on) -> { apps.prefs.edit().putBoolean(AptoideStore.AUTO, on).apply(); host.onSettingsChanged(); }
        ));
        items.add(SearchItem.searchOnlyToggle(
                gNet,
                "三星商店使用国际区",
                "通过 2300/countrySearchEx 发现并使用国际区节点",
                "三星 国际区 global china galaxy region",
                GalaxyStore.Region.saved(u.activity) == GalaxyStore.Region.GLOBAL,
                (v, on) -> {
                    GalaxyStore.Region.save(u.activity, on ? GalaxyStore.Region.GLOBAL : GalaxyStore.Region.CHINA);
                    host.onSettingsChanged();
                }
        ));
        items.add(SearchItem.searchOnlyLink(
                gInstall,
                u.tr("安装器设置"),
                u.tr(installerMode.labelZh) + " · " + InstallerEngine.modeStatus(u.activity, installerMode),
                EditionCapabilities.isRootInstallerSupported()
                        ? "安装器 packageinstaller shizuku dhizuku root 静默 第三方 交接 installer silent"
                        : "安装器 packageinstaller shizuku dhizuku 静默 第三方 交接 installer silent",
                R.drawable.ic_shield,
                () -> { sheet.dialog.dismiss(); host.openInstallerSheet(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gLook,
                u.tr("主题自定义"),
                (theme.amoledDark ? "AMOLED · " : "") + theme.paletteStyle.labelZh + " · " + theme.colorSpec.labelZh,
                "主题 外观 颜色 种子色 amoled 纯黑 调色盘 2021 2025 monet material theme color",
                u.dark ? R.drawable.ic_moon : R.drawable.ic_sun,
                () -> { sheet.dialog.dismiss(); host.openThemeSheet(); }
        ));
        items.add(SearchItem.searchOnlyToggle(
                gLook,
                u.tr("AMOLED 纯黑"),
                "深色模式下启用 #000000 纯黑背景",
                "amoled oled 纯黑 省电 深色 black dark",
                theme.amoledDark,
                (v, on) -> {
                    theme.withAmoledDark(on).save(u.activity);
                    sheet.dialog.dismiss();
                    host.onSettingsChanged();
                    show(host, "amoled");
                }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("历史版本回退"),
                HistoryCatalog.Source.saved(u.activity).label + " · 按版本追溯并下载历史 APK",
                "历史 版本 回退 降级 hais 豌豆荚 wandoujia aptoide apkmirror history rollback downgrade",
                R.drawable.ic_history,
                () -> { sheet.dialog.dismiss(); host.openHistoryPicker(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                "首次配对手表",
                "查看蓝牙清理与重新配对步骤",
                "配对 蓝牙 手表 指引 pairing bluetooth guide",
                R.drawable.ic_watch,
                () -> { sheet.dialog.dismiss(); host.openPairingGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                "四个组件的后台保活",
                "电池优化与后台权限快捷入口",
                "后台 保活 电池 通知 background battery",
                R.drawable.ic_sliders,
                () -> { sheet.dialog.dismiss(); host.openBackgroundGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                "检查同步状态",
                "核对手表电量与三星健康同步状态",
                "同步 健康 电量 sync health",
                R.drawable.ic_heart,
                () -> { sheet.dialog.dismiss(); host.openSyncGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("诊断日志"),
                u.tr("导出日志") + " · TXT",
                "诊断 日志 导出 复制 反馈 故障 排查 診斷 日誌 匯出 log export diagnostics txt",
                R.drawable.ic_file,
                () -> { sheet.dialog.dismiss(); host.openDiagnosticLog(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("权限设置"),
                "进入 Shizuku 批量授权与配对指引页",
                "权限 shizuku 授权 permissions access",
                R.drawable.ic_shield,
                () -> { sheet.dialog.dismiss(); host.openPermissionsTab(); }
        ));
        return items;
    }

    static void show(Host host, String initialQuery) {
        CompanionUi u = host.ui();
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("设置"));
        List<SearchItem> allItems = buildItems(host, sheet);

        // Instant search bar
        LinearLayout searchRow = u.row();
        searchRow.setBackground(u.shape(u.subtle, DesignTokens.RADIUS_CONTROL, u.border));
        u.controls.pad(searchRow, DesignTokens.SPACE_3, DesignTokens.SPACE_1, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
        sheet.body.addView(searchRow, CompanionUi.MATCH, CompanionUi.WRAP);
        searchRow.addView(u.icon(R.drawable.ic_search, 18, u.muted), u.dp(18), u.dp(18));
        u.gap(searchRow, DesignTokens.SPACE_2);
        EditText searchInput = new EditText(u.context);
        searchInput.setHint(u.tr("搜索设置项、开关、来源或入口…"));
        searchInput.setText(initialQuery == null ? "" : initialQuery);
        searchInput.setTextColor(u.ink);
        searchInput.setHintTextColor(u.tertiary);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
        searchInput.setContentDescription("搜索设置");
        u.weight(searchRow, searchInput);
        ImageButton clearButton = u.iconButton(R.drawable.ic_close, "清空搜索", () -> searchInput.setText(""));
        clearButton.setVisibility(initialQuery != null && !initialQuery.isEmpty() ? View.VISIBLE : View.GONE);
        searchRow.addView(clearButton, u.dp(DesignTokens.TOUCH_MIN), u.dp(DesignTokens.TOUCH_MIN));
        u.gap(sheet.body, DesignTokens.SPACE_3);

        LinearLayout resultsContainer = u.column();
        sheet.body.addView(resultsContainer, CompanionUi.MATCH, CompanionUi.WRAP);

        Runnable renderResults = () -> {
            String query = searchInput.getText().toString();
            clearButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            resultsContainer.removeAllViews();
            List<SearchItem> matched = new ArrayList<>();
            for (SearchItem item : allItems) {
                if (item.matches(query)) matched.add(item);
            }
            if (matched.isEmpty()) {
                resultsContainer.addView(u.controls.inlineAlert(
                        u.tr("未找到匹配的设置项") + "\n" + u.tr("请尝试搜索「流量」「安装器」「历史」「AMOLED」「语言」等关键词。"),
                        u.muted, u.subtle), CompanionUi.MATCH, CompanionUi.WRAP);
                return;
            }
            String lastGroup = null;
            LinearLayout currentCard = null;
            boolean grouped = query.trim().isEmpty();
            if (!grouped) {
                currentCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
                resultsContainer.addView(currentCard, CompanionUi.MATCH, CompanionUi.WRAP);
            }
            for (int i = 0; i < matched.size(); i++) {
                SearchItem item = matched.get(i);
                if (grouped && !item.group.equals(lastGroup)) {
                    if (lastGroup != null) u.gap(resultsContainer, DesignTokens.SPACE_3);
                    resultsContainer.addView(u.type(item.group, 13, u.muted, 600));
                    u.gap(resultsContainer, DesignTokens.SPACE_2);
                    currentCard = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
                    resultsContainer.addView(currentCard, CompanionUi.MATCH, CompanionUi.WRAP);
                    lastGroup = item.group;
                } else if (currentCard != null && currentCard.getChildCount() > 0) {
                    u.insetRule(currentCard, DesignTokens.SPACE_2);
                }
                if (item.isToggle) {
                    LinearLayout rowBox = u.column();
                    u.controls.pad(rowBox, DesignTokens.SPACE_2, DesignTokens.SPACE_1, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
                    Switch sw = u.controls.styledSwitch(item.title, item.checked, item.onToggle);
                    rowBox.addView(sw, CompanionUi.MATCH, CompanionUi.WRAP);
                    rowBox.addView(u.type(item.summary, 12, u.muted, 400));
                    currentCard.addView(rowBox, CompanionUi.MATCH, CompanionUi.WRAP);
                } else {
                    u.linkRow(currentCard, item.iconRes, item.title, item.summary, item.onClick);
                }
            }
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderResults.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        renderResults.run();
        host.showSheet(sheet, () -> show(host, searchInput.getText().toString()));
    }

    static void showLanguageSheet(Host host) {
        CompanionUi u = host.ui();
        I18n.Language saved = I18n.saved(u.activity);
        UiOverlays.BottomSheet sheet = u.sheet(u.tr("应用语言"));
        LinearLayout group = u.controls.card(u.subtle, 0, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        sheet.body.addView(group, CompanionUi.MATCH, CompanionUi.WRAP);
        I18n.Language[] languages = I18n.Language.values();
        for (int i = 0; i < languages.length; i++) {
            final I18n.Language lang = languages[i];
            if (i > 0) u.insetRule(group, DesignTokens.SPACE_2);
            RadioButton radio = u.controls.styledRadioButton(lang.label(u.language), saved == lang, () -> {
                I18n.save(u.activity, lang);
                sheet.dialog.dismiss();
                host.onSettingsChanged();
            });
            group.addView(radio, CompanionUi.MATCH, CompanionUi.WRAP);
        }
        u.gap(sheet.body, DesignTokens.SPACE_3);
        sheet.body.addView(u.type("支持跟随系统、简体中文、繁體中文（台灣）、繁體中文（香港）与 English，切换后立即生效。", 12, u.muted, 400));
        host.showSheet(sheet, () -> showLanguageSheet(host));
    }
}
