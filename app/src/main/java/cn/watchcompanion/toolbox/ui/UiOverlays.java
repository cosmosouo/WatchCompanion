package cn.watchcompanion.toolbox.ui;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.watchcompanion.toolbox.R;

/** Premium Minimalism Bottom Sheet and Modal Dialog containers. */
public final class UiOverlays {
    private UiOverlays() {}

    private static final class MaxHeightLinearLayout extends LinearLayout {
        private int maxHeightPx;

        MaxHeightLinearLayout(android.content.Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        void setMaxHeightPx(int maxHeightPx) {
            if (this.maxHeightPx != maxHeightPx) {
                this.maxHeightPx = maxHeightPx;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (maxHeightPx > 0) {
                int heightSize = MeasureSpec.getSize(heightMeasureSpec);
                int heightMode = MeasureSpec.getMode(heightMeasureSpec);
                int capped = heightMode == MeasureSpec.UNSPECIFIED
                        ? maxHeightPx
                        : Math.min(heightSize, maxHeightPx);
                heightMeasureSpec = MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    public static final class BottomSheet {
        public final Dialog dialog;
        public final LinearLayout body;
        private DesignTokens t;
        private UiControls c;
        private final MaxHeightLinearLayout content;
        private final View handle;
        private final LinearLayout heading;
        private final TextView titleView;
        private final ImageButton closeButton;
        private final View headerDivider;
        private final ScrollView viewport;
        private int restoreScrollY;

        public BottomSheet(UiControls controls, String title) {
            this.c = controls;
            this.t = controls.t;
            this.dialog = new Dialog(t.context);
            this.content = new MaxHeightLinearLayout(t.context);
            this.body = c.column();

            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            content.setBackground(t.topRoundedShape(t.bgElevated, DesignTokens.RADIUS_SHEET));

            // Drag handle indicator
            LinearLayout handleWrap = c.row();
            handleWrap.setGravity(Gravity.CENTER_HORIZONTAL);
            c.pad(handleWrap, 0, 10, 0, 4);
            this.handle = new View(t.context);
            handle.setBackground(t.shape(t.borderStrong, DesignTokens.RADIUS_PILL, 0));
            handleWrap.addView(handle, t.dp(36), t.dp(4));
            content.addView(handleWrap, DesignTokens.MATCH, DesignTokens.WRAP);

            // Header row
            heading = c.row();
            c.pad(heading, DesignTokens.SPACE_5, 4, DesignTokens.SPACE_2, 8);
            this.titleView = c.sheetTitle(title);
            c.weight(heading, titleView);
            this.closeButton = c.iconButton(R.drawable.ic_close, "关闭", dialog::dismiss);
            heading.addView(closeButton, t.dp(DesignTokens.TOUCH_MIN), t.dp(DesignTokens.TOUCH_MIN));
            content.addView(heading, DesignTokens.MATCH, DesignTokens.WRAP);

            attachDragToDismiss(handleWrap);
            attachDragToDismiss(heading);

            this.headerDivider = new View(t.context);
            headerDivider.setBackgroundColor(t.borderHairline);
            content.addView(headerDivider, new LinearLayout.LayoutParams(DesignTokens.MATCH, t.pxLine(0.75f)));

            viewport = new ScrollView(t.context);
            viewport.setFillViewport(false);
            viewport.setVerticalScrollBarEnabled(true);
            viewport.setScrollbarFadingEnabled(true);
            c.pad(body, DesignTokens.SPACE_5, DesignTokens.SPACE_3, DesignTokens.SPACE_5, DesignTokens.SPACE_6);
            viewport.addView(body);
            content.addView(viewport, new LinearLayout.LayoutParams(DesignTokens.MATCH, DesignTokens.WRAP, 1f));

            UiChrome.applyBottomSafeInset(body, t.dp(DesignTokens.SPACE_6));
            dialog.setContentView(content);
        }

        private void attachDragToDismiss(View dragSurface) {
            final float touchSlop = ViewConfiguration.get(t.context).getScaledTouchSlop();
            final float dismissThreshold = t.dp(56);
            dragSurface.setOnTouchListener(new View.OnTouchListener() {
                private float startRawY;
                private boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        startRawY = event.getRawY();
                        dragging = false;
                        return v != closeButton;
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        float delta = event.getRawY() - startRawY;
                        if (!dragging && delta > touchSlop) {
                            dragging = true;
                        }
                        if (dragging) {
                            content.setTranslationY(Math.max(0f, delta));
                            return true;
                        }
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        if (dragging) {
                            float delta = event.getRawY() - startRawY;
                            dragging = false;
                            if (action == MotionEvent.ACTION_UP && delta >= dismissThreshold) {
                                dialog.dismiss();
                            } else if (ValueAnimator.areAnimatorsEnabled()) {
                                content.animate().translationY(0f).setDuration(160)
                                        .setInterpolator(new DecelerateInterpolator()).start();
                            } else {
                                content.setTranslationY(0f);
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });
        }

        public void setTitle(String title) {
            titleView.setText(title);
        }

        public void addHeaderView(View view) {
            titleView.setLayoutParams(new LinearLayout.LayoutParams(DesignTokens.WRAP, DesignTokens.WRAP));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, DesignTokens.WRAP, 1f);
            params.setMarginStart(t.dp(DesignTokens.SPACE_3));
            heading.addView(view, heading.indexOfChild(closeButton), params);
        }

        public void resetResultsScroll() {
            // Keep the search field in place as filtering shortens a bottom-aligned sheet.
            viewport.setMinimumHeight(viewport.getHeight());
            viewport.scrollTo(0, 0);
        }

        public void clearBody() {
            body.removeAllViews();
        }

        public void refreshTheme(UiControls controls) {
            this.c = controls;
            this.t = controls.t;
            content.setBackground(t.topRoundedShape(t.bgElevated, DesignTokens.RADIUS_SHEET));
            handle.setBackground(t.shape(t.borderStrong, DesignTokens.RADIUS_PILL, 0));
            titleView.setTextColor(t.textPrimary);
            closeButton.setImageDrawable(c.glyph(R.drawable.ic_close, 20, t.textSecondary));
            closeButton.setBackground(t.ripple(Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false));
            headerDivider.setBackgroundColor(t.borderHairline);
        }

        public void updateMetrics() {
            Window window = dialog.getWindow();
            if (window == null) return;
            View decor = t.activity.getWindow().getDecorView();
            int available = decor.getWidth() > 0 ? decor.getWidth() : t.context.getResources().getDisplayMetrics().widthPixels;
            int width = Math.min(available, t.dp(DesignTokens.MAX_SHEET_WIDTH));
            int limit = decor.getHeight() > 0
                    ? (int) (decor.getHeight() * 0.88f)
                    : (int) (t.context.getResources().getDisplayMetrics().heightPixels * 0.88f);
            content.setMaxHeightPx(limit);
            window.setLayout(width, DesignTokens.WRAP);
        }

        public void step(String title, String explanation) {
            c.gap(body, DesignTokens.SPACE_3);
            TextView heading = c.text(title, 15, t.textPrimary, 600);
            heading.setAccessibilityHeading(true);
            body.addView(heading);
            c.gap(body, DesignTokens.SPACE_1);
            body.addView(c.text(explanation, 14, t.textSecondary, 400));
            c.gap(body, DesignTokens.SPACE_2);
        }

        public View action(int iconRes, String title, String detail, Runnable task) {
            return c.linkRow(body, iconRes, title, detail, () -> {
                dialog.dismiss();
                task.run();
            });
        }

        public void show() {
            if (t.activity.isFinishing() || t.activity.isDestroyed()) return;
            Window window = dialog.getWindow();
            if (window == null) return;
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.42f);
            dialog.setCanceledOnTouchOutside(true);
            dialog.show();
            updateMetrics();
            if (restoreScrollY > 0) viewport.post(() -> {
                viewport.scrollTo(0, restoreScrollY);
                restoreScrollY = 0;
            });

            if (ValueAnimator.areAnimatorsEnabled()) {
                content.setTranslationY(t.dp(24));
                content.setAlpha(0.85f);
                content.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(200)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
        }

        public int scrollY() {
            return restoreScrollY > 0 ? restoreScrollY : viewport.getScrollY();
        }

        public void restoreScrollY(int scrollY) {
            restoreScrollY = Math.max(0, scrollY);
        }
    }

    public static final class ModalDialog {
        public final Dialog dialog;
        private final DesignTokens t;
        private final UiControls c;
        private final LinearLayout container;
        private final LinearLayout actions;

        public ModalDialog(UiControls controls, String title, String message) {
            this.c = controls;
            this.t = controls.t;
            this.dialog = new Dialog(t.context);
            this.container = c.column();
            this.actions = c.row();

            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            container.setBackground(t.shape(t.bgElevated, DesignTokens.RADIUS_SHEET, t.borderHairline));
            c.pad(container, DesignTokens.SPACE_5, DesignTokens.SPACE_5);

            TextView titleView = c.sheetTitle(title);
            container.addView(titleView);
            if (message != null && !message.isEmpty()) {
                c.gap(container, DesignTokens.SPACE_2);
                TextView bodyView = c.text(message, 14, t.textSecondary, 400);
                bodyView.setTextIsSelectable(true);
                container.addView(bodyView);
            }

            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        }

        public ModalDialog content(View customView) {
            c.gap(container, DesignTokens.SPACE_3);
            container.addView(customView, DesignTokens.MATCH, DesignTokens.WRAP);
            return this;
        }

        public ModalDialog negative(String label, Runnable onClick) {
            if (actions.getChildCount() > 0) c.gap(actions, DesignTokens.SPACE_2);
            Button button = c.button(label, 0, false, () -> {
                dialog.dismiss();
                if (onClick != null) onClick.run();
            });
            actions.addView(button, DesignTokens.WRAP, DesignTokens.WRAP);
            return this;
        }

        public ModalDialog positive(String label, Runnable onClick) {
            return positive(label, true, onClick);
        }

        public ModalDialog positive(String label, boolean autoDismiss, Runnable onClick) {
            if (actions.getChildCount() > 0) c.gap(actions, DesignTokens.SPACE_2);
            Button button = c.button(label, 0, true, () -> {
                if (autoDismiss) dialog.dismiss();
                if (onClick != null) onClick.run();
            });
            actions.addView(button, DesignTokens.WRAP, DesignTokens.WRAP);
            return this;
        }

        public Dialog show() {
            if (t.activity.isFinishing() || t.activity.isDestroyed()) return dialog;
            c.gap(container, DesignTokens.SPACE_5);
            container.addView(actions, DesignTokens.MATCH, DesignTokens.WRAP);

            ScrollView scroll = new ScrollView(t.context);
            scroll.setFillViewport(false);
            scroll.addView(container);
            dialog.setContentView(scroll);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setGravity(Gravity.CENTER);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0.45f);
            }
            dialog.setCanceledOnTouchOutside(true);
            dialog.show();
            if (window != null) {
                View decor = t.activity.getWindow().getDecorView();
                int available = decor.getWidth() > 0 ? decor.getWidth() : t.context.getResources().getDisplayMetrics().widthPixels;
                int width = Math.min(available - t.dp(40), t.dp(DesignTokens.MAX_DIALOG_WIDTH));
                window.setLayout(Math.max(width, t.dp(280)), DesignTokens.WRAP);
            }
            return dialog;
        }
    }
}
