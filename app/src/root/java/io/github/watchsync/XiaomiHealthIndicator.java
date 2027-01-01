package io.github.watchsync;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Adds a local status chip to Xiaomi Health's Devices screen. */
final class XiaomiHealthIndicator implements Application.ActivityLifecycleCallbacks {
    private static final String HOST = "com.xiaomi.fitness.main.MainActivity";
    private static final String TAB = "com.xiaomi.fitness.main.export.MainTab";
    private final SharedPreferences preferences;
    private final java.util.concurrent.ScheduledExecutorService worker =
        Executors.newSingleThreadScheduledExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ScheduledFuture<?> refresh;
    private Activity owner;
    private TextView indicator;

    private XiaomiHealthIndicator(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    static void install(Application app, SharedPreferences prefs) {
        app.registerActivityLifecycleCallbacks(new XiaomiHealthIndicator(prefs));
    }

    private static boolean isDevicesTab(Activity activity) throws ReflectiveOperationException {
        // Mi Fitness builds its tab list after the module is installed. Prefer the live device header.
        int addId = activity.getResources().getIdentifier("header_view_iv_add", "id", activity.getPackageName());
        View add = addId == 0 ? null : activity.findViewById(addId);
        if (add != null) return add.isShown() && add.getGlobalVisibleRect(new Rect());

        Class<?> tabClass = Reflect.type(activity.getClassLoader(), TAB);
        int deviceIndex;
        try {
            Object companion = Reflect.field(tabClass, "INSTANCE").get(null);
            deviceIndex = (Integer) Reflect.invoke(companion, "getINDEX_DEVICE", new Class<?>[0]);
        } catch (NoSuchFieldException unavailable) {
            deviceIndex = (Integer) Reflect.method(tabClass, "getINDEX_DEVICE").invoke(null);
        }
        return Reflect.field(activity.getClass(), "mCurrentTab").getInt(activity) == deviceIndex;
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!HOST.equals(activity.getClass().getName())) return;
        if (owner != null) onActivityPaused(owner);
        owner = activity;
        refresh = worker.scheduleWithFixedDelay(() -> {
            Bundle info = null;
            if (preferences.getBoolean(Config.XIAOMI_HEALTH_INDICATOR, false)) {
                try { info = SyncProvider.call(activity, "health_connection", null, null); }
                catch (RuntimeException ignored) { }
            }
            Bundle snapshot = info;
            main.post(() -> {
                if (owner != activity) return;
                WatchModule.safely("update Xiaomi Health indicator", () -> {
                    if (snapshot != null && isDevicesTab(activity)) {
                        show(activity, snapshot.getString("label"), snapshot.getBoolean("connected"));
                    } else {
                        hide();
                    }
                });
            });
        }, 0, 4, TimeUnit.SECONDS);
    }

    @Override public void onActivityPaused(Activity activity) {
        if (owner != activity) return;
        if (refresh != null) refresh.cancel(false);
        refresh = null;
        owner = null;
        hide();
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }

    private void show(Activity activity, String text, boolean connected) {
        if (text == null || text.isEmpty()) {
            hide();
            return;
        }
        if (indicator == null) {
            View view = activity.getWindow().getDecorView();
            if (!(view instanceof FrameLayout root)) return;
            indicator = new TextView(activity);
            indicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            indicator.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            indicator.setPadding(dp(activity, 8), dp(activity, 5), dp(activity, 8), dp(activity, 5));
            indicator.setSingleLine();
            indicator.setEllipsize(TextUtils.TruncateAt.START);
            indicator.setMaxWidth(Math.max(dp(activity, 96), root.getWidth() - dp(activity, 210)));
            indicator.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            indicator.setElevation(dp(activity, 3));
            var location = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            location.setMarginEnd(dp(activity, 60));
            var insets = root.getRootWindowInsets();
            int top = insets == null ? 0 : insets.getInsets(android.view.WindowInsets.Type.statusBars()).top;
            location.topMargin = dp(activity, 14) + top;
            root.addView(indicator, location);
        }
        boolean dark = (activity.getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(activity, 32));
        background.setColor(dark ? 0xff272a31 : 0xfff1f3f7);
        indicator.setBackground(background);
        indicator.setTextColor(connected ? (dark ? 0xff8ed5a7 : 0xff14542b) : (dark ? 0xffe4e9ef : 0xff404752));
        if (!text.contentEquals(indicator.getText())) indicator.setText(text);
    }

    private void hide() {
        if (indicator != null && indicator.getParent() instanceof ViewGroup parent) parent.removeView(indicator);
        indicator = null;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

}
