package cn.watchcompanion.toolbox.ui;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.Space;
import android.widget.Switch;
import android.widget.TextView;
import cn.watchcompanion.toolbox.R;
import java.util.concurrent.ConcurrentHashMap;

/** Reusable Premium Minimalism UI components bound strictly to DesignTokens. */
public final class UiControls {
    private static final Typeface SANS_BASE = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface SANS_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface SANS_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface MONO_SEMIBOLD = Typeface.create(Typeface.MONOSPACE, 600, false);
    private static final ConcurrentHashMap<Integer, Typeface> SANS_WEIGHT_CACHE = new ConcurrentHashMap<>();
    public final DesignTokens t;

    public UiControls(DesignTokens tokens) {
        this.t = tokens;
    }

    private static Typeface sansWeight(int weight) {
        return SANS_WEIGHT_CACHE.computeIfAbsent(weight, value -> Typeface.create(SANS_BASE, value, false));
    }

    public LinearLayout column() {
        LinearLayout layout = new LinearLayout(t.context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    public LinearLayout row() {
        LinearLayout layout = new LinearLayout(t.context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    public void pad(View view, int horizontalDp, int verticalDp) {
        view.setPadding(t.dp(horizontalDp), t.dp(verticalDp), t.dp(horizontalDp), t.dp(verticalDp));
    }

    public void pad(View view, int leftDp, int topDp, int rightDp, int bottomDp) {
        view.setPadding(t.dp(leftDp), t.dp(topDp), t.dp(rightDp), t.dp(bottomDp));
    }

    public void gap(LinearLayout target, int dpSize) {
        boolean vertical = target.getOrientation() == LinearLayout.VERTICAL;
        target.addView(
                new Space(t.context),
                vertical ? new LinearLayout.LayoutParams(1, t.dp(dpSize)) : new LinearLayout.LayoutParams(t.dp(dpSize), 1)
        );
    }

    public void weight(LinearLayout target, View child) {
        target.addView(child, new LinearLayout.LayoutParams(0, DesignTokens.WRAP, 1f));
    }

    public TextView text(String value, int spSize, int color, int weight) {
        TextView view = new TextView(t.context, null, 0, R.style.CompanionText);
        view.setText(value);
        view.setTextSize(spSize);
        view.setTextColor(color);
        view.setTypeface(sansWeight(weight));
        view.setLineSpacing(0f, spSize >= 24 ? 1.12f : (spSize <= 14 ? 1.38f : 1.24f));
        return view;
    }

    public TextView pageTitle(String value) {
        TextView view = text(value, 30, t.textPrimary, 700);
        view.setLetterSpacing(0f);
        view.setAccessibilityHeading(true);
        return view;
    }

    public TextView sheetTitle(String value) {
        TextView view = text(value, 20, t.textPrimary, 650);
        view.setLetterSpacing(0f);
        view.setAccessibilityHeading(true);
        return view;
    }

    public TextView mono(String value, int spSize, int color) {
        TextView view = text(value, spSize, color, 500);
        view.setTypeface(Typeface.MONOSPACE);
        view.setFontFeatureSettings("tnum");
        return view;
    }

    public TextView displayNumber(String value) {
        TextView view = mono(value, 40, t.textPrimary);
        view.setTypeface(MONO_SEMIBOLD);
        view.setLetterSpacing(0f);
        view.setLineSpacing(0f, 1.0f);
        return view;
    }

    public Drawable glyph(int resId, int sizeDp, int color) {
        Drawable drawable = t.context.getDrawable(resId).mutate();
        drawable.setTint(color);
        drawable.setBounds(0, 0, t.dp(sizeDp), t.dp(sizeDp));
        return drawable;
    }

    public ImageView icon(int resId, int sizeDp, int color) {
        ImageView image = new ImageView(t.context);
        image.setImageDrawable(glyph(resId, sizeDp, color));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    public FrameLayout iconTile(int resId, int sizeDp, int fgColor, int bgColor) {
        FrameLayout tile = new FrameLayout(t.context);
        int radius = sizeDp >= 40 ? DesignTokens.RADIUS_TILE + 2 : (sizeDp >= 34 ? DesignTokens.RADIUS_TILE : DesignTokens.RADIUS_TILE_SM);
        tile.setBackground(t.shape(bgColor, radius, 0));
        int glyphSize = Math.round(sizeDp * 0.54f);
        int glyphPx = t.dp(glyphSize);
        tile.addView(icon(resId, glyphSize, fgColor), new FrameLayout.LayoutParams(glyphPx, glyphPx, Gravity.CENTER));
        return tile;
    }

    public void makeTappable(View view, int baseColor, int radiusDp, int strokeColor, boolean onAccent, boolean pressScale, Runnable action) {
        view.setBackground(t.ripple(baseColor, radiusDp, strokeColor, onAccent));
        view.setFocusable(true);
        view.setClickable(true);
        if (pressScale) {
            view.setOnTouchListener((v, event) -> {
                if (!v.isEnabled() || !ValueAnimator.areAnimatorsEnabled()) return false;
                int actionCode = event.getActionMasked();
                if (actionCode == MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(0.985f).scaleY(0.985f).setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
                } else if (actionCode == MotionEvent.ACTION_UP || actionCode == MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(new DecelerateInterpolator()).start();
                }
                return false;
            });
        }
        view.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            action.run();
        });
    }

    public ImageButton iconButton(int resId, String label, Runnable action) {
        ImageButton button = new ImageButton(t.context);
        button.setContentDescription(label);
        button.setImageDrawable(glyph(resId, 20, t.textSecondary));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pad(button, 14, 14);
        makeTappable(button, Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false, true, action);
        return button;
    }

    public TextView textAction(String label, Runnable action) {
        TextView button = new TextView(t.context);
        button.setText(label);
        button.setContentDescription(label);
        button.setTextSize(14);
        button.setTextColor(t.textSecondary);
        button.setTypeface(SANS_MEDIUM);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setMinWidth(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinimumWidth(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinHeight(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        pad(button, 10, 8);
        makeTappable(button, Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false, true, action);
        return button;
    }

    public Button button(String label, int iconRes, boolean primary, Runnable action) {
        return styledButton(label, iconRes, primary ? t.accent : t.accentSoft, primary ? t.onAccent : t.accent, 0, primary, action);
    }

    public Button ghostButton(String label, int iconRes, Runnable action) {
        return styledButton(label, iconRes, Color.TRANSPARENT, t.textSecondary, t.borderHairline, false, action);
    }

    private Button styledButton(String label, int iconRes, int fillColor, int fgColor, int strokeColor, boolean onAccent, Runnable action) {
        Button button = new Button(t.context);
        button.setMinWidth(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinimumWidth(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinHeight(t.dp(DesignTokens.TOUCH_MIN));
        button.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setLetterSpacing(0.01f);
        button.setTypeface(SANS_MEDIUM);
        button.setTextColor(fgColor);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        pad(button, 16, 8);
        button.setGravity(Gravity.CENTER);
        if (iconRes != 0) {
            button.setCompoundDrawablesRelative(glyph(iconRes, 17, fgColor), null, null, null);
            button.setCompoundDrawablePadding(t.dp(DesignTokens.SPACE_2));
        }
        makeTappable(button, fillColor, DesignTokens.RADIUS_CONTROL, strokeColor, onAccent, true, action);
        return button;
    }

    public void setAvailability(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.48f);
    }

    public LinearLayout card(int fillColor, int borderColor, int horizontalPadDp, int verticalPadDp) {
        LinearLayout box = column();
        pad(box, horizontalPadDp, verticalPadDp);
        box.setBackground(t.shape(fillColor, DesignTokens.RADIUS_CARD, borderColor));
        return box;
    }

    public LinearLayout surfaceCard(int horizontalPadDp, int verticalPadDp) {
        return card(t.bgSurface, t.borderHairline, horizontalPadDp, verticalPadDp);
    }

    public LinearLayout heroCard() {
        return card(t.bgHero, t.borderHero, DesignTokens.SPACE_5, 18);
    }

    public void sectionHeader(LinearLayout page, String label) {
        gap(page, DesignTokens.SPACE_6);
        TextView title = text(label, 14, t.textSecondary, 650);
        title.setLetterSpacing(0.02f);
        title.setAccessibilityHeading(true);
        pad(title, DesignTokens.SPACE_1, 0);
        page.addView(title);
        gap(page, DesignTokens.SPACE_2);
    }

    public void divider(LinearLayout parent) {
        insetDivider(parent, 0);
    }

    public void insetDivider(LinearLayout parent, int insetDp) {
        View line = new View(t.context);
        line.setBackgroundColor(t.borderHairline);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(DesignTokens.MATCH, t.pxLine(0.75f));
        if (insetDp > 0) {
            int margin = t.dp(insetDp);
            params.setMarginStart(margin);
            params.setMarginEnd(margin);
        }
        parent.addView(line, params);
    }

    public TextView statusPill(String label, int fgColor, int bgColor) {
        TextView badge = text(label, 12, fgColor, 600);
        badge.setBackground(t.shape(bgColor, DesignTokens.RADIUS_PILL, 0));
        pad(badge, 10, 4);
        return badge;
    }

    public View linkRow(LinearLayout container, int iconRes, String title, String detail, Runnable action) {
        LinearLayout item = row();
        pad(item, DesignTokens.SPACE_3, 11);
        item.setMinimumHeight(t.dp(56));
        if (iconRes != 0) {
            item.addView(iconTile(iconRes, 32, t.accent, t.accentSoft), t.dp(32), t.dp(32));
            gap(item, DesignTokens.SPACE_3);
        }
        LinearLayout labels = column();
        weight(item, labels);
        labels.addView(text(title, 15, t.textPrimary, 550));
        if (detail != null && !detail.isEmpty()) {
            gap(labels, 2);
            labels.addView(text(detail, 13, t.textSecondary, 400));
        }
        gap(item, DesignTokens.SPACE_2);
        item.addView(icon(R.drawable.ic_arrow, 14, t.textTertiary), t.dp(14), t.dp(14));
        makeTappable(item, Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false, false, action);
        container.addView(item);
        return item;
    }

    public void keyValueRow(LinearLayout container, String key, String value) {
        LinearLayout item = column();
        pad(item, 0, DesignTokens.SPACE_2);
        item.addView(text(key, 12, t.textTertiary, 550));
        gap(item, 3);
        TextView data = mono(value, 14, t.textPrimary);
        data.setTextIsSelectable(true);
        item.addView(data);
        container.addView(item);
    }

    public RadioButton styledRadioButton(String label, boolean checked, Runnable onSelected) {
        RadioButton button = new RadioButton(t.context);
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(t.textPrimary);
        button.setTypeface(checked ? SANS_BOLD : SANS_BASE);
        button.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        button.setButtonTintList(t.checkableTint());
        pad(button, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
        button.setChecked(checked);
        button.setBackground(t.ripple(Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false));
        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onSelected.run();
        });
        return button;
    }

    public Switch styledSwitch(String label, boolean checked, Switch.OnCheckedChangeListener listener) {
        Switch toggle = new Switch(t.context);
        toggle.setText(label);
        toggle.setTextSize(15);
        toggle.setTextColor(t.textPrimary);
        toggle.setTypeface(SANS_MEDIUM);
        toggle.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        toggle.setSwitchPadding(t.dp(DesignTokens.SPACE_3));
        toggle.setThumbTintList(t.switchThumbTint());
        toggle.setTrackTintList(t.switchTrackTint());
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((view, enabled) -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            listener.onCheckedChanged(view, enabled);
        });
        return toggle;
    }

    public LinearLayout switchRow(String title, String summary, boolean checked,
                                  CompoundButton.OnCheckedChangeListener listener) {
        return switchRow(title, summary, checked, true, listener);
    }

    public LinearLayout switchRow(String title, String summary, boolean checked, boolean enabled,
                                  CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout container = row();
        pad(container, DesignTokens.SPACE_2, DesignTokens.SPACE_2);
        container.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));

        LinearLayout copy = column();
        weight(container, copy);
        copy.addView(text(title, 15, t.textPrimary, 550));
        if (summary != null && !summary.isEmpty()) {
            gap(copy, 2);
            copy.addView(text(summary, 12, t.textSecondary, 400));
        }
        gap(container, DesignTokens.SPACE_3);

        Switch toggle = new Switch(t.context);
        toggle.setText("");
        toggle.setMinimumWidth(t.dp(DesignTokens.TOUCH_MIN));
        toggle.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        toggle.setThumbTintList(t.switchThumbTint());
        toggle.setTrackTintList(t.switchTrackTint());
        toggle.setChecked(checked);
        toggle.setEnabled(enabled);
        toggle.setFocusable(false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        container.addView(toggle, DesignTokens.WRAP, DesignTokens.WRAP);

        Runnable syncDescription = () -> {
            String state = toggle.isChecked() ? "已开启" : "已关闭";
            container.setContentDescription(summary == null || summary.isEmpty()
                    ? title + "，" + state
                    : title + "，" + summary + "，" + state);
        };
        syncDescription.run();

        toggle.setOnCheckedChangeListener((view, isChecked) -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            syncDescription.run();
            if (listener != null) listener.onCheckedChanged(view, isChecked);
        });

        container.setBackground(t.ripple(Color.TRANSPARENT, DesignTokens.RADIUS_CONTROL, 0, false));
        container.setFocusable(true);
        container.setClickable(true);
        container.setEnabled(enabled);
        container.setAlpha(enabled ? 1f : 0.48f);
        container.setOnClickListener(v -> {
            if (!toggle.isEnabled()) return;
            toggle.setChecked(!toggle.isChecked());
        });
        return container;
    }

    public CheckBox styledCheckBox(String label, boolean checked, CheckBox.OnCheckedChangeListener listener) {
        CheckBox box = new CheckBox(t.context);
        box.setText(label);
        box.setTextSize(15);
        box.setTextColor(t.textPrimary);
        box.setTypeface(SANS_MEDIUM);
        box.setMinimumHeight(t.dp(DesignTokens.TOUCH_MIN));
        box.setButtonTintList(t.checkableTint());
        pad(box, DesignTokens.SPACE_2, DesignTokens.SPACE_1);
        box.setChecked(checked);
        box.setOnCheckedChangeListener((view, enabled) -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            listener.onCheckedChanged(view, enabled);
        });
        return box;
    }

    public EditText styledTextField(String hint, String initialValue, int inputType) {
        EditText input = new EditText(t.context);
        input.setInputType(inputType);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(initialValue);
        input.setTextSize(14);
        input.setTextColor(t.textPrimary);
        input.setHintTextColor(t.textTertiary);
        input.setMinHeight(t.dp(DesignTokens.TOUCH_MIN));
        pad(input, 14, 12);
        input.setBackground(t.shape(t.bgSubtle, DesignTokens.RADIUS_CONTROL, t.borderStrong));
        input.setOnFocusChangeListener((v, hasFocus) ->
                v.setBackground(t.shape(t.bgSubtle, DesignTokens.RADIUS_CONTROL, hasFocus ? t.accent : t.borderStrong))
        );
        return input;
    }

    public LinearLayout inlineAlert(String message, int fgColor, int bgColor) {
        LinearLayout box = column();
        pad(box, DesignTokens.SPACE_3, DesignTokens.SPACE_2);
        box.setBackground(t.shape(bgColor, DesignTokens.RADIUS_CONTROL, 0));
        box.addView(text(message, 13, fgColor, 500));
        return box;
    }

    public LinearLayout emptyStateCard(int iconRes, String title, String detail, String actionLabel, Runnable action) {
        LinearLayout box = card(t.bgSurface, t.borderHairline, DesignTokens.SPACE_5, DesignTokens.SPACE_5);
        LinearLayout top = row();
        box.addView(top);
        top.addView(iconTile(iconRes, 40, t.accent, t.accentSoft), t.dp(40), t.dp(40));
        gap(top, DesignTokens.SPACE_3);
        LinearLayout copy = column();
        weight(top, copy);
        copy.addView(text(title, 16, t.textPrimary, 600));
        gap(copy, 3);
        copy.addView(text(detail, 13, t.textSecondary, 400));
        if (actionLabel != null && action != null) {
            gap(box, DesignTokens.SPACE_4);
            box.addView(button(actionLabel, 0, false, action), DesignTokens.WRAP, DesignTokens.WRAP);
        }
        return box;
    }

    public static final class LoadingBanner {
        public final LinearLayout root;
        public final TextView label;
        public final ProgressBar meter;

        LoadingBanner(LinearLayout root, TextView label, ProgressBar meter) {
            this.root = root;
            this.label = label;
            this.meter = meter;
        }
    }

    public LoadingBanner loadingBanner(String initialLabel, Runnable onCancel) {
        LinearLayout box = card(t.bgSurface, t.borderHero, DesignTokens.SPACE_4, DesignTokens.SPACE_3);
        LinearLayout line = row();
        box.addView(line);
        TextView label = mono(initialLabel, 13, t.textPrimary);
        weight(line, label);
        if (onCancel != null) {
            gap(line, DesignTokens.SPACE_2);
            Button cancel = button("取消", 0, false, onCancel);
            pad(cancel, 12, 4);
            line.addView(cancel, DesignTokens.WRAP, DesignTokens.WRAP);
        }
        gap(box, DesignTokens.SPACE_2);
        ProgressBar meter = new ProgressBar(t.context, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(100);
        meter.setProgressTintList(ColorStateList.valueOf(t.accent));
        meter.setIndeterminateTintList(ColorStateList.valueOf(t.accent));
        meter.setProgressBackgroundTintList(ColorStateList.valueOf(t.bgSubtle));
        box.addView(meter, DesignTokens.MATCH, t.dp(4));
        return new LoadingBanner(box, label, meter);
    }
}
