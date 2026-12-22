package cn.watchcompanion.toolbox.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ContextThemeWrapper;
import android.view.ViewGroup;
import cn.watchcompanion.toolbox.R;

/** Centralized Premium Minimalism design tokens for light and dark appearances. */
public final class DesignTokens {
    public static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    public static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    // 4dp spacing scale
    public static final int SPACE_1 = 4;
    public static final int SPACE_2 = 8;
    public static final int SPACE_3 = 12;
    public static final int SPACE_4 = 16;
    public static final int SPACE_5 = 20;
    public static final int SPACE_6 = 24;
    public static final int SPACE_8 = 32;

    // Concentric radius scale (dp)
    public static final int RADIUS_BADGE = 8;
    public static final int RADIUS_TILE_SM = 10;
    public static final int RADIUS_CONTROL = 12;
    public static final int RADIUS_TILE = 12;
    public static final int RADIUS_TAB_PILL = 14;
    public static final int RADIUS_DOCK = 18;
    public static final int RADIUS_CARD = 20;
    public static final int RADIUS_SHEET = 24;
    public static final int RADIUS_PILL = 999;

    // Layout & accessibility constraints (dp)
    public static final int TOUCH_MIN = 48;
    public static final int MAX_CONTENT_WIDTH = 640;
    public static final int MAX_SHEET_WIDTH = 560;
    public static final int MAX_DIALOG_WIDTH = 420;

    public final Activity activity;
    public final Context context;
    public final boolean dark;

    // Surface & Canvas
    public final int bgCanvas;
    public final int bgSurface;
    public final int bgElevated;
    public final int bgSubtle;
    public final int bgHero;

    // Borders & Dividers
    public final int borderHairline;
    public final int borderStrong;
    public final int borderHero;

    // Typography
    public final int textPrimary;
    public final int textSecondary;
    public final int textTertiary;

    // Brand Accent
    public final int accent;
    public final int accentSoft;
    public final int onAccent;

    // Semantic States
    public final int success;
    public final int successSoft;
    public final int info;
    public final int infoSoft;
    public final int warning;
    public final int warningSoft;
    public final int danger;
    public final int dangerSoft;

    // Interactive Feedback
    public final int ripple;
    public final int rippleOnAccent;

    public DesignTokens(Activity activity, String appearance) {
        this.activity = activity;
        int night = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        this.dark = "dark".equals(appearance) || ("system".equals(appearance) && night == Configuration.UI_MODE_NIGHT_YES);
        this.context = new ContextThemeWrapper(activity, dark ? R.style.CompanionDark : R.style.CompanionLight);

        this.bgCanvas = tone(0xFFF5F4F0, 0xFF0B0E14);
        this.bgSurface = tone(0xFFFFFFFF, 0xFF141923);
        this.bgElevated = tone(0xFFFFFFFF, 0xFF1A212E);
        this.bgSubtle = tone(0xFFEFECE6, 0xFF1E2634);
        this.bgHero = tone(0xFFFBF8F1, 0xFF171D26);

        this.borderHairline = tone(0xFFE7E3DC, 0xFF252E3D);
        this.borderStrong = tone(0xFFD6CFC3, 0xFF364255);
        this.borderHero = tone(0xFFE5D8BF, 0xFF473D2B);

        this.textPrimary = tone(0xFF14181F, 0xFFEEF2F7);
        this.textSecondary = tone(0xFF596370, 0xFF9BA6B5);
        this.textTertiary = tone(0xFF848E9B, 0xFF6D7888);

        this.accent = tone(0xFF7A5616, 0xFFDEB462);
        this.accentSoft = tone(0xFFF3EAD8, 0xFF2E271B);
        this.onAccent = tone(0xFFFFFFFF, 0xFF1A1409);

        this.success = tone(0xFF1E6B4F, 0xFF6FD3A6);
        this.successSoft = tone(0xFFE6F3ED, 0xFF182E26);
        this.info = tone(0xFF265D8C, 0xFF82B8EB);
        this.infoSoft = tone(0xFFE6EFF7, 0xFF1A2A3D);
        this.warning = tone(0xFF9A4A1C, 0xFFE8A47C);
        this.warningSoft = tone(0xFFF9EDE5, 0xFF30221A);
        this.danger = tone(0xFFB33A3A, 0xFFEE8B8B);
        this.dangerSoft = tone(0xFFFBEAEA, 0xFF331E21);

        this.ripple = tone(0x167A5616, 0x26DEB462);
        this.rippleOnAccent = tone(0x28FFFFFF, 0x221A1409);
    }

    public int tone(int light, int night) {
        return dark ? night : light;
    }

    public int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public int pxLine(float dpValue) {
        return Math.max(1, dp(dpValue));
    }

    public boolean wideForArtwork() {
        Configuration config = context.getResources().getConfiguration();
        return config.screenWidthDp >= 340 && config.fontScale < 1.28f;
    }

    public boolean isCompactScreen() {
        Configuration config = context.getResources().getConfiguration();
        return config.screenWidthDp < 360 || config.fontScale >= 1.25f;
    }

    public int contentWidthPx() {
        return context.getResources().getConfiguration().screenWidthDp >= MAX_CONTENT_WIDTH
                ? dp(MAX_CONTENT_WIDTH) : MATCH;
    }

    public GradientDrawable shape(int fillColor, int radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            drawable.setStroke(pxLine(1f), strokeColor);
        }
        return drawable;
    }

    public GradientDrawable topRoundedShape(int fillColor, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        float radius = dp(radiusDp);
        drawable.setCornerRadii(new float[]{radius, radius, radius, radius, 0f, 0f, 0f, 0f});
        return drawable;
    }

    public Drawable ripple(int baseColor, int radiusDp, int strokeColor, boolean onAccentSurface) {
        int rippleColor = onAccentSurface ? rippleOnAccent : ripple;
        return new RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                shape(baseColor, radiusDp, strokeColor),
                shape(Color.WHITE, radiusDp, 0)
        );
    }

    public ColorStateList checkableTint() {
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, borderStrong}
        );
    }

    public ColorStateList switchThumbTint() {
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, tone(0xFFFFFFFF, 0xFFB6C0CE)}
        );
    }

    public ColorStateList switchTrackTint() {
        return new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{tone(0x597A5616, 0x66DEB462), tone(0xFFD9D3C8, 0xFF333E50)}
        );
    }
}
