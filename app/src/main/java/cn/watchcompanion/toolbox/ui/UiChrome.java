package cn.watchcompanion.toolbox.ui;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.watchcompanion.toolbox.R;
import java.util.Arrays;
import java.util.List;

/** System bar insets, top brand bar, bottom floating tab dock, and horological watch dial view. */
public final class UiChrome {
    private UiChrome() {}

    @SuppressWarnings("deprecation")
    public static void applySystemBars(Window window, DesignTokens t) {
        if (window == null) return;
        window.setStatusBarColor(t.bgCanvas);
        window.setNavigationBarColor(t.bgCanvas);
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int lightMask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(t.dark ? 0 : lightMask, lightMask);
                return;
            }
        }
        int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags = decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(t.dark ? (flags & ~mask) : (flags | mask));
    }

    public static void applySafeInsets(View target, int baseLeft, int baseTop, int baseRight, int baseBottom) {
        target.setPadding(baseLeft, baseTop, baseRight, baseBottom);
        target.setOnApplyWindowInsetsListener((view, insets) -> {
            int left = 0;
            int top = 0;
            int right = 0;
            int bottom = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                );
                left = sys.left;
                top = sys.top;
                right = sys.right;
                bottom = sys.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(baseLeft + left, baseTop + top, baseRight + right, baseBottom + bottom);
            return insets;
        });
    }

    public static void applyBottomSafeInset(View target, int baseBottomPx) {
        final int padLeft = target.getPaddingLeft();
        final int padTop = target.getPaddingTop();
        final int padRight = target.getPaddingRight();
        target.setOnApplyWindowInsetsListener((view, insets) -> {
            int bottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    : insets.getSystemWindowInsetBottom();
            view.setPadding(padLeft, padTop, padRight, baseBottomPx + bottom);
            return insets;
        });
    }

    public static LinearLayout topBar(UiControls c, Runnable onAppearance) {
        return topBar(c, "星表互联", "外观设置", "设置", onAppearance, null);
    }

    public static LinearLayout topBar(UiControls c, String appTitle, String appearanceDesc, String settingsDesc,
                                      Runnable onAppearance, Runnable onSettings) {
        DesignTokens t = c.t;
        LinearLayout header = c.row();
        c.pad(header, DesignTokens.SPACE_5, DesignTokens.SPACE_2, DesignTokens.SPACE_3, DesignTokens.SPACE_1);
        header.addView(c.iconTile(R.drawable.ic_watch, 32, t.accent, t.accentSoft), t.dp(32), t.dp(32));
        c.gap(header, 10);
        c.weight(header, c.text(appTitle, 16, t.textPrimary, 650));
        if (onSettings != null) {
            header.addView(
                    c.textAction(settingsDesc, onSettings),
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    t.dp(DesignTokens.TOUCH_MIN)
            );
        }
        header.addView(
                c.iconButton(t.dark ? R.drawable.ic_moon : R.drawable.ic_sun, appearanceDesc, onAppearance),
                t.dp(DesignTokens.TOUCH_MIN),
                t.dp(DesignTokens.TOUCH_MIN)
        );
        return header;
    }

    /** Floating multi-tab segmented dock with animated indicator pill (2-tab horizontal or 3-4 tab compact vertical). */
    public static final class FloatingTabDock extends LinearLayout {
        public static final class TabItem {
            public final String label;
            public final int iconRes;
            public final Runnable onClick;

            public TabItem(String label, int iconRes, Runnable onClick) {
                this.label = label;
                this.iconRes = iconRes;
                this.onClick = onClick;
            }
        }

        private final DesignTokens t;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int count;
        private float position;

        public FloatingTabDock(UiControls c, boolean access, int previous, Runnable updates, Runnable permissions) {
            this(c, "应用更新", "权限设置", access, previous, updates, permissions);
        }

        public FloatingTabDock(UiControls c, String updatesLabel, String permissionsLabel,
                               boolean access, int previous, Runnable updates, Runnable permissions) {
            this(c, Arrays.asList(
                    new TabItem(updatesLabel, R.drawable.ic_update, updates),
                    new TabItem(permissionsLabel, R.drawable.ic_sliders, permissions)
            ), access ? 1 : 0, previous);
        }

        public FloatingTabDock(UiControls c, List<TabItem> tabs, int activeIndex, int previous) {
            super(c.t.context);
            this.t = c.t;
            this.count = Math.max(1, tabs.size());
            setBackground(t.shape(t.bgSurface, DesignTokens.RADIUS_DOCK, t.borderHairline));
            c.pad(this, DesignTokens.SPACE_1, DesignTokens.SPACE_1);
            boolean compact = tabs.size() > 2;
            for (int i = 0; i < tabs.size(); i++) {
                TabItem item = tabs.get(i);
                addTab(c, item.label, item.iconRes, i == activeIndex, compact, item.onClick);
            }
            float end = Math.max(0, Math.min(activeIndex, count - 1));
            position = end;
            if (previous >= 0 && previous != (int) end && ValueAnimator.areAnimatorsEnabled()) {
                position = Math.max(0, Math.min(previous, count - 1));
                ValueAnimator animator = ValueAnimator.ofFloat(position, end);
                animator.setDuration(190);
                animator.setInterpolator(new DecelerateInterpolator());
                animator.addUpdateListener(anim -> {
                    position = (float) anim.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            }
        }

        private void addTab(UiControls c, String title, int iconRes, boolean active, boolean compact, Runnable action) {
            LinearLayout tab = compact ? c.column() : c.row();
            tab.setGravity(Gravity.CENTER);
            if (compact) {
                c.pad(tab, 2, DesignTokens.SPACE_1);
            } else {
                c.pad(tab, DesignTokens.SPACE_1, DesignTokens.SPACE_2);
            }
            tab.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
            int color = active ? t.accent : t.textSecondary;
            tab.addView(c.icon(iconRes, 18, color), t.dp(18), t.dp(18));
            c.gap(tab, compact ? 2 : DesignTokens.SPACE_2);
            TextView label = c.text(title, compact ? 11 : 14, color, active ? 650 : 500);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            tab.addView(label);
            tab.setContentDescription(title);
            tab.setSelected(active);
            c.makeTappable(tab, Color.TRANSPARENT, DesignTokens.RADIUS_TAB_PILL, 0, false, false, action);
            c.weight(this, tab);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            float inset = t.dp(DesignTokens.SPACE_1);
            float slotWidth = (getWidth() - inset * 2f) / count;
            float visualPos = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? (count - 1) - position : position;
            float start = inset + visualPos * slotWidth;
            paint.setColor(t.accentSoft);
            float radius = t.dp(DesignTokens.RADIUS_TAB_PILL);
            canvas.drawRoundRect(start, inset, start + slotWidth, getHeight() - inset, radius, radius, paint);
            super.dispatchDraw(canvas);
        }
    }

    /** Horological watch dial illustration with outer progress arcs for required companion apps. */
    public static final class WatchDialView extends View {
        private static final int[] STRAP_LINES = {-45, -41, 41, 45};
        private final DesignTokens t;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean[] installed;
        private final RectF rim = new RectF(-22f, -22f, 22f, 22f);

        public WatchDialView(DesignTokens tokens, boolean[] installed) {
            super(tokens.context);
            this.t = tokens;
            this.installed = installed;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private void stroke(int color, float width) {
            pen.setStyle(Paint.Style.STROKE);
            pen.setColor(color);
            pen.setStrokeWidth(width);
            pen.setStrokeCap(Paint.Cap.ROUND);
        }

        private void fill(int color) {
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(color);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            float scale = Math.min(getWidth() / 100f, getHeight() / 120f);
            canvas.scale(scale, scale);
            canvas.rotate(12f);

            int strap = t.tone(0xFFEDE4D2, 0xFF232A36);
            int face = t.tone(0xFFFFFDF8, 0xFF131922);
            int metal = t.tone(0xFF9C7D46, 0xFFB0945E);
            int track = t.tone(0xFFE3D5BC, 0xFF393224);

            // Strap
            fill(strap);
            canvas.drawRoundRect(-14.5f, -53f, 14.5f, 53f, 6f, 6f, pen);
            stroke(metal, 1.15f);
            canvas.drawRoundRect(-14.5f, -53f, 14.5f, 53f, 6f, 6f, pen);
            stroke(metal, 0.9f);
            for (int line : STRAP_LINES) {
                canvas.drawLine(-9.5f, line, 9.5f, line, pen);
            }

            // Crown & pusher
            fill(metal);
            canvas.drawRoundRect(31.5f, -9.5f, 36f, -2f, 1.6f, 1.6f, pen);
            canvas.drawRoundRect(31.5f, 5f, 34.5f, 10.5f, 1.1f, 1.1f, pen);

            // Case & dial face
            fill(strap);
            canvas.drawCircle(0f, 0f, 34f, pen);
            stroke(metal, 1.4f);
            canvas.drawCircle(0f, 0f, 34f, pen);
            fill(face);
            canvas.drawCircle(0f, 0f, 30.5f, pen);
            stroke(metal, 0.75f);
            canvas.drawCircle(0f, 0f, 30.3f, pen);

            // Minute / hour indices
            for (int index = 0; index < 12; index++) {
                canvas.save();
                canvas.rotate(30f * index);
                stroke(metal, index % 3 == 0 ? 1.4f : 0.75f);
                canvas.drawLine(0f, -28.4f, 0f, index % 3 == 0 ? -25.2f : -26.8f, pen);
                canvas.restore();
            }

            // Required app arcs
            if (installed.length > 0) {
                float sector = 360f / installed.length;
                for (int index = 0; index < installed.length; index++) {
                    stroke(installed[index] ? t.accent : track, 2.9f);
                    canvas.drawArc(rim, -84f + index * sector, sector - 13f, false, pen);
                }
            }

            // Center downward indicator
            canvas.rotate(-12f);
            stroke(t.accent, 2.1f);
            canvas.drawLine(0f, -8.5f, 0f, 5f, pen);
            canvas.drawLine(-4.8f, 1f, 0f, 5.8f, pen);
            canvas.drawLine(0f, 5.8f, 4.8f, 1f, pen);
            canvas.drawLine(-4.8f, 9.8f, 4.8f, 9.8f, pen);
            canvas.restore();
        }
    }
}
