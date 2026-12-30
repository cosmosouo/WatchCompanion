package cn.watchcompanion.toolbox;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.ui.DesignTokens;
import cn.watchcompanion.toolbox.ui.ThemeConfig;
import cn.watchcompanion.toolbox.ui.UiChrome;
import cn.watchcompanion.toolbox.ui.UiControls;
import cn.watchcompanion.toolbox.ui.UiOverlays;
import java.util.List;

/** Design System facade shared by MainActivity and ApkMirror. */
final class CompanionUi {
    static final int MATCH = DesignTokens.MATCH;
    static final int WRAP = DesignTokens.WRAP;

    final DesignTokens tokens;
    final UiControls controls;
    final Activity activity;
    final Context context;
    final boolean dark;
    final I18n.Language language;
    final int paper, surface, elevated, subtle, ink, muted, tertiary, border, borderStrong;
    final int accent, accentSoft, onAccent;
    final int good, goodSoft, goodBorder, info, infoSoft, warning, warningSoft, warningBorder, danger, dangerSoft, hero, heroLine;

    CompanionUi(Activity activity, String appearance) {
        this(activity, ThemeConfig.load(activity).withMode(ThemeConfig.ColorMode.fromKey(appearance)));
    }

    CompanionUi(Activity activity, ThemeConfig themeConfig) {
        this.tokens = new DesignTokens(activity, themeConfig);
        this.controls = new UiControls(tokens);
        this.activity = tokens.activity;
        this.context = tokens.context;
        this.dark = tokens.dark;
        this.language = I18n.resolve(activity);

        this.paper = tokens.bgCanvas;
        this.surface = tokens.bgSurface;
        this.elevated = tokens.bgElevated;
        this.subtle = tokens.bgSubtle;
        this.ink = tokens.textPrimary;
        this.muted = tokens.textSecondary;
        this.tertiary = tokens.textTertiary;
        this.border = tokens.borderHairline;
        this.borderStrong = tokens.borderStrong;
        this.accent = tokens.accent;
        this.accentSoft = tokens.accentSoft;
        this.onAccent = tokens.onAccent;
        this.good = tokens.success;
        this.goodSoft = tokens.successSoft;
        this.goodBorder = tokens.successBorder;
        this.info = tokens.info;
        this.infoSoft = tokens.infoSoft;
        this.warning = tokens.warning;
        this.warningBorder = tokens.warningBorder;
        this.warningSoft = tokens.warningSoft;
        this.danger = tokens.danger;
        this.dangerSoft = tokens.dangerSoft;
        this.hero = tokens.bgHero;
        this.heroLine = tokens.borderHero;
    }

    int tone(int light, int night) { return tokens.tone(light, night); }
    int dp(float value) { return tokens.dp(value); }
    boolean wideForArtwork() { return tokens.wideForArtwork(); }
    GradientDrawable shape(int color, int radius, int stroke) { return tokens.shape(color, radius, stroke); }
    void tappable(View view, int base, int radius, Runnable action) {
        controls.makeTappable(view, base, radius, 0, false, false, action);
    }
    LinearLayout column() { return controls.column(); }
    LinearLayout row() { return controls.row(); }
    void pad(View view, int x, int y) { controls.pad(view, x, y); }
    void gap(LinearLayout target, int n) { controls.gap(target, n); }
    void weight(LinearLayout target, View child) { controls.weight(target, child); }
    TextView type(String value, int size, int color, int weight) { return controls.text(value, size, color, weight); }
    TextView mono(String value, int size, int color) { return controls.mono(value, size, color); }
    Drawable glyph(int res, int size, int color) { return controls.glyph(res, size, color); }
    ImageView icon(int res, int size, int color) { return controls.icon(res, size, color); }
    FrameLayout tile(int icon, int size, int fg, int bg) { return controls.iconTile(icon, size, fg, bg); }
    ImageButton iconButton(int res, String label, Runnable click) { return controls.iconButton(res, label, click); }
    Button button(String label, int res, boolean primary, Runnable click) { return controls.button(label, res, primary, click); }
    LinearLayout panel(int color, int edge, int x, int y) { return controls.card(color, edge, x, y); }
    void section(LinearLayout page, String label) { controls.sectionHeader(page, label); }
    void rule(LinearLayout parent) { controls.divider(parent); }
    void insetRule(LinearLayout parent, int insetDp) { controls.insetDivider(parent, insetDp); }
    View linkRow(LinearLayout box, int res, String title, String detail, Runnable action) {
        return controls.linkRow(box, res, title, detail, action);
    }
    void keyValue(LinearLayout list, String key, String value) { controls.keyValueRow(list, key, value); }
    void windowColors(Window window) { UiChrome.applySystemBars(window, tokens); }

    UiOverlays.BottomSheet sheet(String title) {
        return new UiOverlays.BottomSheet(controls, title);
    }

    UiOverlays.ModalDialog modal(String title, String message) {
        return new UiOverlays.ModalDialog(controls, title, message);
    }

    String tr(String zhCn) { return I18n.t(language, zhCn); }

    UiChrome.FloatingTabDock tabDock(boolean access, int previous, Runnable updates, Runnable permissions) {
        return new UiChrome.FloatingTabDock(controls, tr("应用更新"), tr("权限设置"), access, previous, updates, permissions);
    }

    UiChrome.FloatingTabDock tabDock(List<UiChrome.FloatingTabDock.TabItem> tabs, int active, int previous) {
        return new UiChrome.FloatingTabDock(controls, tabs, active, previous);
    }

    UiChrome.WatchDialView watchDial(boolean[] installed) {
        return new UiChrome.WatchDialView(tokens, installed);
    }
}
