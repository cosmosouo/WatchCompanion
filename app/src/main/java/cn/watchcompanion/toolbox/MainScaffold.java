package cn.watchcompanion.toolbox;

import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.UiChrome;
import cn.watchcompanion.toolbox.ui.UiControls;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Persistent main screen scaffold that avoids recreating the entire view hierarchy on incremental state updates. */
final class MainScaffold {
    private final Map<String, Integer> scrollOffsets = new HashMap<>();
    private LinearLayout root;
    private LinearLayout progressSlot;
    private ScrollView scroll;
    private LinearLayout page;
    private UiChrome.FloatingTabDock tabDock;
    private TextView progressLabel;
    private ProgressBar progressMeter;
    private String currentSignature = "";
    private String currentPageKey = "";
    private boolean restoringScroll;
    private boolean progressVisible;
    private boolean progressCancellable;

    boolean needsRebuild(CompanionUi u, int tabCount) {
        return root == null || !signatureOf(u, tabCount).equals(currentSignature);
    }

    void saveScrollIfReady() {
        if (scroll != null && scroll.isLaidOut() && !restoringScroll && !currentPageKey.isEmpty()) {
            scrollOffsets.put(currentPageKey, scroll.getScrollY());
        }
    }

    void scrollToTop() {
        if (scroll != null) scroll.smoothScrollTo(0, 0);
    }

    LinearLayout ensureScaffold(MainActivity activity, CompanionUi u, int activeTab, int previousTab,
                                Runnable onAppearance, Runnable onSettings,
                                List<UiChrome.FloatingTabDock.TabItem> tabs) {
        String sig = signatureOf(u, tabs.size());
        if (root != null && sig.equals(currentSignature)) {
            if (tabDock != null) {
                tabDock.setActiveIndex(activeTab, true);
            }
            return page;
        }

        saveScrollIfReady();
        currentSignature = sig;
        progressVisible = false;
        progressCancellable = false;
        progressLabel = null;
        progressMeter = null;

        root = u.column();
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(u.paper);
        root.setFocusableInTouchMode(true);
        UiChrome.applySafeInsets(root, 0, 0, 0, 0);
        activity.setContentView(root);
        root.requestFocus();

        int width = u.tokens.contentWidthPx();
        root.addView(UiChrome.topBar(u.controls, EditionCapabilities.appTitle(u), u.tr("外观设置"), u.tr("设置"),
                onAppearance, onSettings), width, CompanionUi.WRAP);

        progressSlot = u.column();
        progressSlot.setVisibility(View.GONE);
        root.addView(progressSlot, width, CompanionUi.WRAP);

        scroll = new ScrollView(u.context);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setScrollbarFadingEnabled(true);
        root.addView(scroll, new LinearLayout.LayoutParams(width, 0, 1));

        page = u.column();
        u.controls.pad(page, DesignTokens.SPACE_5, DesignTokens.SPACE_2, DesignTokens.SPACE_5, DesignTokens.SPACE_6);
        scroll.addView(page);

        View dockDivider = new View(u.context);
        dockDivider.setBackgroundColor(u.border);
        root.addView(dockDivider, new LinearLayout.LayoutParams(width, u.tokens.pxLine(0.75f)));

        LinearLayout dock = u.column();
        u.controls.pad(dock, DesignTokens.SPACE_4, DesignTokens.SPACE_2, DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        root.addView(dock, width, CompanionUi.WRAP);
        tabDock = u.tabDock(tabs, activeTab, previousTab);
        dock.addView(tabDock);

        final ScrollView target = scroll;
        target.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (!restoringScroll && v == scroll && !currentPageKey.isEmpty()) {
                scrollOffsets.put(currentPageKey, scrollY);
            }
        });
        return page;
    }

    void syncProgress(CompanionUi u, boolean busy, String label, int percent, Runnable onCancel) {
        if (progressSlot == null) return;
        if (!busy) {
            if (progressVisible) {
                progressSlot.removeAllViews();
                progressSlot.setVisibility(View.GONE);
                progressLabel = null;
                progressMeter = null;
                progressVisible = false;
                progressCancellable = false;
            }
            return;
        }
        boolean canCancel = onCancel != null;
        if (!progressVisible || progressCancellable != canCancel || progressLabel == null || progressMeter == null) {
            progressSlot.removeAllViews();
            u.controls.pad(progressSlot, DesignTokens.SPACE_5, DesignTokens.SPACE_1, DesignTokens.SPACE_5, DesignTokens.SPACE_2);
            UiControls.LoadingBanner banner = u.controls.loadingBanner(label, onCancel);
            progressLabel = banner.label;
            progressMeter = banner.meter;
            progressSlot.addView(banner.root, CompanionUi.MATCH, CompanionUi.WRAP);
            progressSlot.setVisibility(View.VISIBLE);
            progressVisible = true;
            progressCancellable = canCancel;
        } else {
            progressLabel.setText(label);
        }
        updateMeter(percent);
    }

    void setProgress(String label, int percent) {
        if (progressLabel != null) progressLabel.setText(label);
        updateMeter(percent);
    }

    void setProgressLabel(String label) {
        if (progressLabel != null) progressLabel.setText(label);
    }

    private void updateMeter(int percent) {
        if (progressMeter == null) return;
        progressMeter.setIndeterminate(percent < 0);
        if (percent >= 0) progressMeter.setProgress(percent);
    }

    void prepareContent(String pageKey, boolean rebuilt, boolean tabChanged) {
        if (page != null) page.removeAllViews();
        currentPageKey = pageKey;
        if (rebuilt || tabChanged) {
            restoreScroll(pageKey);
        }
    }

    private void restoreScroll(String pageKey) {
        if (scroll == null) return;
        final ScrollView target = scroll;
        int offset = scrollOffsets.getOrDefault(pageKey, 0);
        if (offset <= 0) {
            restoringScroll = false;
            target.scrollTo(0, 0);
            return;
        }
        restoringScroll = true;
        target.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (target != scroll || !pageKey.equals(currentPageKey)) {
                    if (target.getViewTreeObserver().isAlive()) {
                        target.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    return true;
                }
                if (target.getHeight() <= 0 || target.getChildCount() == 0) {
                    return true;
                }
                int maxScroll = Math.max(0, target.getChildAt(0).getHeight()
                        - (target.getHeight() - target.getPaddingTop() - target.getPaddingBottom()));
                int clamped = Math.min(offset, maxScroll);
                target.scrollTo(0, clamped);
                scrollOffsets.put(pageKey, clamped);
                restoringScroll = false;
                if (target.getViewTreeObserver().isAlive()) {
                    target.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                return true;
            }
        });
        target.post(() -> {
            if (target == scroll && restoringScroll && pageKey.equals(currentPageKey)
                    && target.isLaidOut() && target.getHeight() > 0 && target.getChildCount() > 0) {
                int maxScroll = Math.max(0, target.getChildAt(0).getHeight()
                        - (target.getHeight() - target.getPaddingTop() - target.getPaddingBottom()));
                int clamped = Math.min(offset, maxScroll);
                target.scrollTo(0, clamped);
                scrollOffsets.put(pageKey, clamped);
                restoringScroll = false;
            }
        });
    }

    void invalidate() {
        currentSignature = "";
    }

    private static String signatureOf(CompanionUi u, int tabCount) {
        android.content.res.Configuration cfg = u.context.getResources().getConfiguration();
        return u.dark + "|" + u.language.key + "|" + u.paper + "|" + u.surface + "|" + u.accent
                + "|" + u.tokens.contentWidthPx() + "|" + cfg.fontScale + "|" + tabCount;
    }
}
