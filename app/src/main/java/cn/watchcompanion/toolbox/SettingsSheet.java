package cn.watchcompanion.toolbox;

import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Searchable settings, appearance, language and shortcuts. */
final class SettingsSheet {
    interface Host {
        Apps apps();
        CompanionUi ui();
        NetworkMonitor network();
        void showSheet(UiOverlays.BottomSheet sheet, Runnable reopen);
        void onSettingsChanged();
        void openThemeSheet();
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
        boolean checked;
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
        I18n.Language savedLang = I18n.saved(u.activity);
        String gNet = u.tr("下载与网络");
        String gLook = u.tr("外观与语言");
        String gLang = u.tr("语言");
        String gQuick = u.tr("快捷入口");

        List<SearchItem> items = new ArrayList<>();
        items.add(SearchItem.toggle(
                gNet,
                u.tr("流量下载提醒"),
                u.tr("使用流量下载前，先确认应用数量和预计大小"),
                "流量 移动数据 计费 网络 提醒 metered cellular prompt data",
                net.meteredPromptEnabled(),
                (v, on) -> { net.setMeteredPromptEnabled(on); host.onSettingsChanged(); }
        ));
        items.add(SearchItem.toggle(
                gNet,
                u.tr("仅非计费网络下载"),
                u.tr("切到计费网络时自动暂停，保留下载进度"),
                "wifi 非计费 仅wifi 暂停 断点续传 unmetered metered pause resume",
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
        items.add(SearchItem.searchOnlyToggle(
                gNet,
                u.tr("自动尝试 Aptoide"),
                u.tr("找不到合适的安装包或历史版本时，自动在 Aptoide 查找支持的应用"),
                "aptoide 备用源 主商店 历史库 mirror fallback",
                apps.prefs.getBoolean(AptoideStore.AUTO, false),
                (v, on) -> { apps.prefs.edit().putBoolean(AptoideStore.AUTO, on).apply(); host.onSettingsChanged(); }
        ));
        items.add(SearchItem.searchOnlyToggle(
                gNet,
                u.tr("三星商店使用国际区"),
                u.tr("国区找不到更新时，可试试国际区。Wear OS 中国版始终使用国区"),
                "三星 国际区 global china galaxy region",
                GalaxyStore.Region.saved(u.activity) == GalaxyStore.Region.GLOBAL,
                (v, on) -> {
                    GalaxyStore.Region.save(u.activity, on ? GalaxyStore.Region.GLOBAL : GalaxyStore.Region.CHINA);
                    host.onSettingsChanged();
                }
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
                u.tr("深色模式下使用纯黑背景，OLED 屏幕更省电"),
                "amoled oled 纯黑 省电 深色 #000000 black dark",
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
                HistoryCatalog.Source.saved(u.activity).label + " · " + u.tr("选择并下载旧版本"),
                "历史 版本 回退 降级 下载 APK hais 豌豆荚 wandoujia aptoide apkmirror history rollback downgrade",
                R.drawable.ic_history,
                () -> { sheet.dialog.dismiss(); host.openHistoryPicker(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("首次配对手表"),
                u.tr("连接新手表，解决「无法设置您的手表」"),
                "配对 蓝牙 清理 手表 指引 重新配对 pairing bluetooth guide",
                R.drawable.ic_watch,
                () -> { sheet.dialog.dismiss(); host.openPairingGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("四个组件的后台保活"),
                u.tr("检查后台运行限制，减少断连和漏收通知"),
                "后台 保活 电池优化 通知 权限 background battery",
                R.drawable.ic_sliders,
                () -> { sheet.dialog.dismiss(); host.openBackgroundGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("检查同步状态"),
                u.tr("检查手表连接，核对健康数据和账号同步时间"),
                "同步 三星健康 电量 sync health",
                R.drawable.ic_heart,
                () -> { sheet.dialog.dismiss(); host.openSyncGuide(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("诊断日志"),
                u.tr("复制或导出日志，方便排查问题"),
                "诊断 日志 导出 复制 反馈 故障 排查 診斷 日誌 匯出 log export diagnostics txt",
                R.drawable.ic_file,
                () -> { sheet.dialog.dismiss(); host.openDiagnosticLog(); }
        ));
        items.add(SearchItem.searchOnlyLink(
                gQuick,
                u.tr("权限设置"),
                u.tr("为配套应用批量授权，查看配对步骤"),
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
        u.controls.pad(searchRow, DesignTokens.SPACE_3, 0, DesignTokens.SPACE_1, 0);
        sheet.addHeaderView(searchRow);
        searchRow.addView(u.icon(R.drawable.ic_search, 18, u.muted), u.dp(18), u.dp(18));
        u.gap(searchRow, DesignTokens.SPACE_2);
        EditText searchInput = new EditText(u.context);
        searchInput.setHint(u.tr("搜索设置…"));
        searchInput.setText(initialQuery == null ? "" : initialQuery);
        searchInput.setTextColor(u.ink);
        searchInput.setHintTextColor(u.tertiary);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setMinimumHeight(u.dp(DesignTokens.TOUCH_MIN));
        searchInput.setContentDescription(u.tr("搜索设置"));
        u.weight(searchRow, searchInput);
        ImageButton clearButton = u.iconButton(R.drawable.ic_close, u.tr("清空搜索"), () -> searchInput.setText(""));
        clearButton.setVisibility(initialQuery != null && !initialQuery.isEmpty() ? View.VISIBLE : View.GONE);
        searchRow.addView(clearButton, u.dp(DesignTokens.TOUCH_MIN), u.dp(DesignTokens.TOUCH_MIN));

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
                        u.tr("未找到匹配的设置项") + "\n" + u.tr("请尝试搜索「流量」「历史」「AMOLED」「语言」等关键词。"),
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
                    LinearLayout rowBox = u.controls.switchRow(item.title, item.summary, item.checked, (view, enabled) -> {
                        item.checked = enabled;
                        if (item.onToggle != null) item.onToggle.onCheckedChanged(view, enabled);
                    });
                    currentCard.addView(rowBox, CompanionUi.MATCH, CompanionUi.WRAP);
                } else {
                    u.linkRow(currentCard, item.iconRes, item.title, item.summary, item.onClick);
                }
            }
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                sheet.resetResultsScroll();
                renderResults.run();
            }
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
        sheet.body.addView(u.type(u.tr("选择语言后立即生效"), 12, u.muted, 400));
        host.showSheet(sheet, () -> showLanguageSheet(host));
    }
}
