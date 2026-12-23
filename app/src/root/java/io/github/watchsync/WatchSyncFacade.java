package io.github.watchsync;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Public bridge facade between cn.watchcompanion.toolbox UI and io.github.watchsync internals. */
public final class WatchSyncFacade {
    public static final String CAT_CLOCK = Config.SyncCategory.CLOCK.key;
    public static final String CAT_MESSAGES = Config.SyncCategory.MESSAGES.key;
    public static final String CAT_CALENDAR = Config.SyncCategory.CALENDAR.key;
    public static final String CAT_MODES = Config.SyncCategory.MODES.key;
    public static final String CAT_NOTIFICATIONS = Config.SyncCategory.NOTIFICATIONS.key;
    public static final String CAT_CAMERA = Config.SyncCategory.CAMERA.key;
    public static final String CAT_SYSTEM_APPS = Config.SyncCategory.SYSTEM_APPS.key;

    public static final String KEY_ALARMS = Config.ALARMS;
    public static final String KEY_RING = Config.RING;
    public static final String KEY_TIMERS = Config.TIMERS;
    public static final String KEY_BEDTIME = Config.BEDTIME;
    public static final String KEY_WORLD = Config.WORLD;
    public static final String KEY_DND = Config.DND;
    public static final String KEY_SLEEP_SCHEDULE = Config.SLEEP_SCHEDULE;
    public static final String KEY_CAMERA_PREVIEW = Config.CAMERA_PREVIEW;
    public static final String KEY_CAMERA_OPEN = Config.CAMERA_OPEN;
    public static final String KEY_CAMERA_SHUTTER = Config.CAMERA_SHUTTER;
    public static final String KEY_CAMERA_PROBE = Config.CAMERA_PROBE;
    public static final String KEY_SMS = Config.SMS;
    public static final String KEY_MSG = Config.MSG;
    public static final String KEY_EVENTS = Config.EVENTS;
    public static final String KEY_EVENT_WRITES = Config.EVENT_WRITES;
    public static final String KEY_SHIFTS = Config.SHIFTS;
    public static final String KEY_SHIFT_ALERTS = Config.SHIFT_ALERTS;
    public static final String KEY_CALENDAR = Config.CALENDAR;
    public static final String KEY_NOTES = Config.NOTES;
    public static final String KEY_TODOS = Config.TODOS;
    public static final String KEY_TODO_WRITES = Config.TODO_WRITES;
    public static final String KEY_WEATHER = Config.WEATHER;
    public static final String KEY_RECORDINGS = Config.RECORDINGS;
    public static final String KEY_XIAOMI_BUDS = Config.XIAOMI_BUDS;
    public static final String KEY_XIAOMI_HEALTH_INDICATOR = Config.XIAOMI_HEALTH_INDICATOR;
    public static final String KEY_XIAOMI_DEVICE_CENTER = Config.XIAOMI_DEVICE_CENTER;
    public static final String KEY_XIAOMI_HEALTH_DATA = Config.XIAOMI_HEALTH_DATA;
    public static final String KEY_SCALE_EXPORT = Config.SCALE_EXPORT;
    public static final String KEY_SCALE_COMPOSITION = Config.SCALE_COMPOSITION;
    public static final String KEY_SHM = Config.HEALTH;
    public static final String KEY_SHEALTH_DEV_MODE = Config.SHEALTH_DEV_MODE;
    public static final String KEY_SHEALTH_REGION = Config.SHEALTH_REGION;
    public static final String KEY_SHEALTH_COUNTRY = Config.SHEALTH_COUNTRY;
    public static final String KEY_SHEALTH_CHINA_MAP = Config.SHEALTH_CHINA_MAP;
    public static final String KEY_SHEALTH_BRIDGE = Config.SHEALTH_BRIDGE;
    public static final String KEY_SHEALTH_WATCH_TRACKERS = Config.SHEALTH_WATCH_TRACKERS;
    public static final String KEY_SHEALTH_QUARTERLY_RECAP = Config.SHEALTH_QUARTERLY_RECAP;
    public static final String KEY_SHEALTH_PHONE_UNLOCKS = Config.SHEALTH_PHONE_UNLOCKS;
    public static final String KEY_HEALTH_SERVICE_COMPAT = Config.HEALTH_SERVICE_COMPAT;

    public static final int METRIC_STEPS = HealthSamples.Metric.STEPS.bit();
    public static final int METRIC_HEART_RATE = HealthSamples.Metric.HEART_RATE.bit();
    public static final int METRIC_SLEEP = HealthSamples.Metric.SLEEP.bit();
    public static final int METRIC_OXYGEN = HealthSamples.Metric.OXYGEN.bit();
    public static final int METRIC_CALORIES = HealthSamples.Metric.CALORIES.bit();
    public static final int METRIC_EXERCISE = HealthSamples.Metric.EXERCISE.bit();

    private WatchSyncFacade() {}

    public static void init(Context context, Runnable onChange) {
        Config.captureOwnSigner(context);
        DiagnosticLog.init(context);
        FrameworkConnection.addListener(onChange);
        PairingSetup.addListener(onChange);
        FrameworkConnection.connect();
        PairingSetup.refresh(context);
    }

    public static void onResume(Context context) {
        Config.captureOwnSigner(context);
        try { BridgeAccess.grant(context); } catch (Throwable ignored) {}
        FrameworkConnection.refreshScope();
        PairingSetup.refresh(context);
        syncBridgeFlags(context);
    }

    public static void dispose(Runnable onChange) {
        FrameworkConnection.removeListener(onChange);
        PairingSetup.removeListener(onChange);
    }

    public static boolean isModuleActive() {
        return FrameworkConnection.getBinding() != null;
    }

    public static int apiVersion() {
        FrameworkConnection.Binding b = FrameworkConnection.getBinding();
        return b == null ? 0 : b.apiVersion;
    }

    public static Set<String> scope() {
        FrameworkConnection.Binding b = FrameworkConnection.getBinding();
        return b == null ? Collections.emptySet() : b.scope;
    }

    public static SharedPreferences remotePreferences() {
        FrameworkConnection.Binding b = FrameworkConnection.getBinding();
        return b == null ? null : b.preferences;
    }

    public static SharedPreferences pairingPreferences() {
        FrameworkConnection.Binding b = FrameworkConnection.getBinding();
        return b == null ? null : b.pairingPreferences;
    }

    private static SharedPreferences localBridgeState(Context context) {
        return context.getApplicationContext().getSharedPreferences("bridge_state", Context.MODE_PRIVATE);
    }

    public static boolean getRemoteBool(String key, boolean defaultValue) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return defaultValue;
        try {
            return prefs.getBoolean(key, defaultValue);
        } catch (RuntimeException ignored) {
            return defaultValue;
        }
    }

    public static boolean isCategoryEnabled(String categoryKey) {
        return getRemoteBool(categoryKey, false);
    }

    public static boolean isFeatureEnabled(String key, boolean defaultValue) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return false;
        try {
            return Config.enabled(prefs, key, defaultValue);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean setRemoteBool(String key, boolean value) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return false;
        try {
            return prefs.edit().putBoolean(key, value).commit();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean saveSyncSwitch(Context context, String key, boolean value) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return false;
        if (Config.XIAOMI_HEALTH_DATA.equals(key) || Config.SCALE_EXPORT.equals(key) || Config.SCALE_COMPOSITION.equals(key)) {
            boolean ok = saveHealthSwitch(context, prefs, key, value);
            if (ok) refreshBridge(context);
            return ok;
        }
        boolean saved;
        try {
            saved = prefs.edit().putBoolean(key, value).commit();
        } catch (RuntimeException ignored) {
            saved = false;
        }
        if (!saved) return false;
        SharedPreferences local = localBridgeState(context);
        if ((Config.SLEEP_SCHEDULE.equals(key) || CAT_MODES.equals(key)) && !value) {
            local.edit().remove("status_sleep").apply();
        }
        if (Config.DND.equals(key) || CAT_MODES.equals(key)) {
            updateWatchDndPermission(context, prefs);
        }
        if (Config.WEATHER.equals(key) || CAT_SYSTEM_APPS.equals(key)) {
            local.edit().remove("status_weather").remove("status_time_weather").apply();
            updateWeatherPermission(context, prefs);
        }
        if (Config.XIAOMI_BUDS.equals(key) || CAT_SYSTEM_APPS.equals(key)) {
            if (!Config.enabled(prefs, Config.XIAOMI_BUDS, false)) {
                local.edit().remove("status_buds").remove("status_time_buds").apply();
            } else {
                try { SyncProvider.call(context, "buds_refresh", null, null); } catch (Throwable ignored) {}
            }
        }
        boolean cameraPaused = CAT_CAMERA.equals(key) && !value;
        if ((Config.CAMERA_PROBE.equals(key) && !value) || cameraPaused) {
            local.edit().remove("status_camera").remove("status_time_camera")
                    .remove("status_camera_gate").remove("status_time_camera_gate").apply();
        }
        if (Config.CAMERA_PREVIEW.equals(key) || cameraPaused) {
            local.edit().remove("status_camera_preview").apply();
        }
        refreshBridge(context);
        return true;
    }

    public static void refreshBridge(Context context) {
        try { BridgeAccess.grant(context); } catch (Throwable ignored) {}
        FrameworkConnection.refreshScope();
        syncBridgeFlags(context);
        try { SyncProvider.call(context, "refresh", null, null); } catch (Throwable ignored) {}
    }

    private static void syncBridgeFlags(Context context) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return;
        try {
            updateWatchDndPermission(context, prefs);
            updateWeatherPermission(context, prefs);
            boolean healthReady = isXiaomiHealthReady(context) && isSamsungHealthReady(context);
            setHealthMask(context, "health_configure",
                    (healthReady && prefs.getBoolean(Config.XIAOMI_HEALTH_DATA, false)) ? healthMetricMask(context) : 0,
                    false, false);
            setHealthMask(context, "scale_configure",
                    healthReady ? scaleMask(prefs, prefs.getBoolean(Config.SCALE_EXPORT, false),
                            prefs.getBoolean(Config.SCALE_COMPOSITION, true)) : 0,
                    false, false);
        } catch (Throwable ignored) {}
    }

    public static int healthMetricMask(Context context) {
        return localBridgeState(context).getInt("health_metrics", HealthExchange.ALL);
    }

    public static boolean toggleHealthMetric(Context context, int bit, boolean enabled) {
        int previous = healthMetricMask(context);
        int mask = enabled ? (previous | bit) : (previous & ~bit);
        boolean accepted = setHealthMask(context, "health_configure", mask, false, false);
        if (accepted && localBridgeState(context).edit().putInt("health_metrics", mask).commit()) {
            return true;
        }
        if (accepted && (mask & previous) == previous) {
            setHealthMask(context, "health_configure", previous, false, false);
        }
        return false;
    }

    private static int scaleMask(SharedPreferences prefs, boolean enabled, boolean composition) {
        if (!enabled) return 0;
        return composition ? (ScaleExchange.WEIGHT | ScaleExchange.COMPOSITION) : ScaleExchange.WEIGHT;
    }

    private static boolean setHealthMask(Context context, String method, int mask, boolean authorize, boolean revoke) {
        try {
            Bundle options = new Bundle();
            options.putInt("mask", mask);
            options.putBoolean("authorize", authorize);
            options.putBoolean("revoke", revoke);
            Bundle response = SyncProvider.call(context, method, null, options);
            return response != null && response.getBoolean("accepted", false) && response.getInt("mask", -1) == mask;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean saveHealthSwitch(Context context, SharedPreferences prefs, String key, boolean value) {
        boolean previous = prefs.getBoolean(key, Config.SCALE_COMPOSITION.equals(key));
        boolean forward = Config.XIAOMI_HEALTH_DATA.equals(key);
        String method = forward ? "health_configure" : "scale_configure";
        int oldMask = forward
                ? (previous ? healthMetricMask(context) : 0)
                : scaleMask(prefs, prefs.getBoolean(Config.SCALE_EXPORT, false), prefs.getBoolean(Config.SCALE_COMPOSITION, true));
        int newMask;
        if (Config.XIAOMI_HEALTH_DATA.equals(key)) {
            newMask = value ? healthMetricMask(context) : 0;
        } else if (Config.SCALE_EXPORT.equals(key)) {
            newMask = scaleMask(prefs, value, prefs.getBoolean(Config.SCALE_COMPOSITION, true));
        } else {
            newMask = scaleMask(prefs, prefs.getBoolean(Config.SCALE_EXPORT, false), value);
        }
        boolean narrowing = (oldMask & newMask) != oldMask;
        boolean revoke = !value && !Config.SCALE_COMPOSITION.equals(key);
        if ((narrowing || revoke) && !setHealthMask(context, method, newMask, false, revoke)) return false;
        try {
            if (!prefs.edit().putBoolean(key, value).commit()) return false;
        } catch (RuntimeException ignored) {
            return false;
        }
        boolean authorize = value && !Config.SCALE_COMPOSITION.equals(key);
        if (narrowing || revoke || setHealthMask(context, method, newMask, authorize, false)) return true;
        try { prefs.edit().putBoolean(key, previous).commit(); } catch (RuntimeException ignored) {}
        return false;
    }

    public static String healthSyncStatusLabel(Context context) {
        try {
            Bundle status = SyncProvider.call(context, "health_status", null, null);
            if (status == null) return "等待同步状态";
            int written = status.getInt("written", 0);
            String code = status.getString("status", "");
            return switch (code) {
                case "requested" -> "已请求三星健康读取近 7 天数据";
                case "reading" -> "正在从三星健康读取手表健康数据…";
                case "pending" -> "已准备好写入数据，打开小米运动健康后将自动导入";
                case "written" -> "已成功写入 " + written + " 条健康记录到小米运动健康";
                case "written_partial" -> "已部分写入 " + written + " 条记录（其余待下次同步）";
                case "no_records" -> "近 7 天暂无可同步的新增手表健康记录";
                case "source_error" -> "读取三星健康数据失败，请打开三星健康后重试";
                case "destination_error" -> "写入小米运动健康失败，请重新打开小米运动健康";
                case "account_changed" -> "检测到账号切换，请重新授权数据桥接";
                default -> "等待三星健康与小米运动健康建立数据同步";
            };
        } catch (Throwable ignored) {
            return "等待数据桥接就绪";
        }
    }

    public static String scaleExportStatusLabel(Context context) {
        try {
            Bundle state = SyncProvider.call(context, "scale_status", null, null);
            if (state == null) return "等待体脂秤数据";
            int added = state.getInt("added", 0);
            int conflicts = state.getInt("conflicts", 0);
            String code = state.getString("status", "");
            return switch (code) {
                case "pending" -> "已获取体脂秤记录，打开三星健康后将自动写入";
                case "destination_error" -> "写入三星健康失败，请确认三星健康已登录";
                case "account_changed" -> "检测到账号切换，请重新开启体脂秤导出";
                case "written" -> conflicts > 0
                        ? "部分记录存在时间戳冲突，已保留三星健康原有记录"
                        : (added > 0 ? ("已向三星健康导入 " + added + " 条称重记录") : "三星健康体重记录已是最新");
                default -> "等待小米运动健康读取小米体脂秤记录";
            };
        } catch (Throwable ignored) {
            return "等待体脂秤导出桥接就绪";
        }
    }

    public static boolean isXiaomiHealthReady(Context context) {
        return isPackageScoped(Config.XIAOMI_HEALTH) && isPackageTrusted(context, Config.XIAOMI_HEALTH);
    }

    public static boolean isSamsungHealthReady(Context context) {
        return isPackageScoped(Config.SAMSUNG_HEALTH) && isPackageTrusted(context, Config.SAMSUNG_HEALTH);
    }

    public static boolean isShmReady(Context context) {
        return isPackageScoped(Config.SHM) && isPackageTrusted(context, Config.SHM);
    }

    public static boolean isHealthServiceReady(Context context) {
        return isPackageScoped(Config.HEALTH_SERVICE) && isPackageTrusted(context, Config.HEALTH_SERVICE);
    }

    public static boolean isWeatherSourceReady(Context context) {
        if (!isPackageTrusted(context, Config.WEATHER_APP)) return false;
        return isPackageScoped(Config.WEATHER_APP) || XiaomiWeather.canQueryDirectly(context);
    }

    public static boolean isChinaMapBundleSupported(Context context) {
        try {
            return SamsungHealthChinaMap.hasChinaMapBundle(Config.info(context, Config.SAMSUNG_HEALTH));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String packageVersionName(Context context, String pkg) {
        PackageInfo info = Config.info(context, pkg);
        return info == null || info.versionName == null ? "" : info.versionName;
    }

    public static String watchConnectionLabel(Context context) {
        String raw = runtimeStatus(context, "status_connection");
        if ("connected".equals(raw)) return "手表已通过 Galaxy Wearable 连接";
        if ("disconnected".equals(raw)) return "Galaxy Wearable 当前未连接手表";
        return "等待手表连接状态回报";
    }

    public static List<String> shealthCountryCodes() {
        SamsungHealthRegion.Country[] values = SamsungHealthRegion.Country.values();
        List<String> out = new ArrayList<>(values.length);
        for (SamsungHealthRegion.Country c : values) out.add(c.name());
        return out;
    }

    public static List<String> shealthCountryLabels(Context context) {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        SamsungHealthRegion.Country[] values = SamsungHealthRegion.Country.values();
        List<String> out = new ArrayList<>(values.length);
        for (SamsungHealthRegion.Country c : values) {
            String display = new Locale.Builder().setRegion(c.name()).build().getDisplayCountry(locale);
            out.add(display + " (" + c.name() + ")");
        }
        return out;
    }

    public static String selectedSHealthCountryCode() {
        SharedPreferences prefs = remotePreferences();
        String raw = prefs == null ? null : prefs.getString(Config.SHEALTH_COUNTRY, null);
        return SamsungHealthRegion.Country.from(raw).name();
    }

    public static String selectedSHealthCountryLabel(Context context) {
        String code = selectedSHealthCountryCode();
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        String display = new Locale.Builder().setRegion(code).build().getDisplayCountry(locale);
        return display + " (" + code + ")";
    }

    public static boolean setSHealthCountryCode(String code) {
        SharedPreferences prefs = remotePreferences();
        if (prefs == null) return false;
        try {
            return prefs.edit().putString(Config.SHEALTH_COUNTRY, SamsungHealthRegion.Country.from(code).name()).commit();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void restartSamsungHealth(Context context, Consumer<Boolean> onDone) {
        final Context appContext = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean forced = false;
            try {
                int userId = android.os.Process.myUid() / 100_000;
                Process process = new ProcessBuilder("su", "-c",
                        "am force-stop --user " + userId + " " + Config.SAMSUNG_HEALTH)
                        .redirectErrorStream(true)
                        .start();
                boolean finished = process.waitFor(5, TimeUnit.SECONDS);
                if (!finished) {
                    process.destroyForcibly();
                } else {
                    forced = process.exitValue() == 0;
                }
            } catch (Throwable ignored) {}
            final boolean ok = forced;
            if (ok) {
                try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            }
            main.post(() -> {
                if (ok) {
                    try {
                        android.content.Intent launch = appContext.getPackageManager()
                                .getLaunchIntentForPackage(Config.SAMSUNG_HEALTH);
                        if (launch != null) {
                            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                            appContext.startActivity(launch);
                        }
                    } catch (Throwable ignored) {}
                }
                if (onDone != null) onDone.accept(ok);
            });
        }, "shealth-restart").start();
    }

    public static boolean isExtendUnlockSystemUiScoped() {
        return isPackageScoped(Config.SYSTEM_UI);
    }

    public static boolean hasExtendUnlockGoogleEntry(Context context) {
        return ExtendUnlockSettings.hasGoogleEntry(context);
    }

    public static boolean canOpenExtendUnlock(Context context) {
        return ExtendUnlockSettings.hasGoogleEntry(context)
                || ExtendUnlockSettings.canOpenViaSystemUi(context, isExtendUnlockSystemUiScoped())
                || ExtendUnlockSettings.canOpenDirectly(context);
    }

    public static boolean isScreenLockSet(Context context) {
        return ExtendUnlockSettings.screenLockSet(context);
    }

    public static boolean openExtendUnlock(Activity activity) {
        if (!ExtendUnlockSettings.screenLockSet(activity)) return false;
        if (ExtendUnlockSettings.openViaRoot(activity)) return true;
        if (ExtendUnlockSettings.canOpenViaSystemUi(activity, isExtendUnlockSystemUiScoped())
                && ExtendUnlockSettings.openViaSystemUi(activity)) {
            return true;
        }
        return ExtendUnlockSettings.openDirectly(activity)
                || ExtendUnlockSettings.openSecuritySettings(activity);
    }

    public static void openExtendUnlockAsync(Activity activity, Consumer<Boolean> onResult) {
        if (!ExtendUnlockSettings.screenLockSet(activity)) {
            if (onResult != null) onResult.accept(false);
            return;
        }
        Context appContext = activity.getApplicationContext();
        boolean sysUiScoped = isExtendUnlockSystemUiScoped();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean opened = ExtendUnlockSettings.openViaRoot(appContext);
            main.post(() -> {
                boolean ok = opened;
                if (!ok && !activity.isFinishing() && !activity.isDestroyed()) {
                    ok = (ExtendUnlockSettings.canOpenViaSystemUi(activity, sysUiScoped)
                            && ExtendUnlockSettings.openViaSystemUi(activity))
                            || ExtendUnlockSettings.openDirectly(activity)
                            || ExtendUnlockSettings.openSecuritySettings(activity);
                }
                if (onResult != null) onResult.accept(ok);
            });
        }, "extend-unlock-open").start();
    }

    public static boolean openScreenLockSettings(Activity activity) {
        return ExtendUnlockSettings.openScreenLockSettings(activity);
    }

    private static void updateWeatherPermission(Context context, SharedPreferences prefs) {
        SharedPreferences local = localBridgeState(context);
        boolean allowed = Config.enabled(prefs, Config.WEATHER, false);
        if (local.getBoolean(WeatherBridge.ALLOW_SYNC, false) != allowed) {
            local.edit().putBoolean(WeatherBridge.ALLOW_SYNC, allowed).apply();
        }
    }

    private static void updateWatchDndPermission(Context context, SharedPreferences prefs) {
        SharedPreferences local = localBridgeState(context);
        boolean allowed = Config.enabled(prefs, Config.DND, false);
        if (local.getBoolean("allow_watch_dnd", false) == allowed) return;
        local.edit().putBoolean("allow_watch_dnd", allowed).apply();
        if (!allowed) {
            try { PhoneDnd.apply(context, false); } catch (Throwable ignored) {}
        }
    }

    public static boolean isWearableSimPatchEnabled() {
        SharedPreferences prefs = pairingPreferences();
        if (prefs == null) return false;
        try { return prefs.getBoolean(PairingPolicy.WEARABLE_SIM_PATCH, false); } catch (RuntimeException ignored) { return false; }
    }

    public static boolean setWearableSimPatchEnabled(boolean enabled) {
        SharedPreferences prefs = pairingPreferences();
        if (prefs == null) return false;
        try { return prefs.edit().putBoolean(PairingPolicy.WEARABLE_SIM_PATCH, enabled).commit(); } catch (RuntimeException ignored) { return false; }
    }

    public static boolean isNativePowerKeeperEnabled() {
        SharedPreferences prefs = pairingPreferences();
        if (prefs == null) return false;
        try { return prefs.getBoolean(PairingPolicy.NATIVE_POLICY, false); } catch (RuntimeException ignored) { return false; }
    }

    public static boolean setNativePowerKeeperEnabled(boolean enabled) {
        SharedPreferences prefs = pairingPreferences();
        if (prefs == null) return false;
        try {
            return prefs.edit()
                    .putBoolean(PairingPolicy.NATIVE_POLICY, enabled)
                    .putStringSet(PairingPolicy.MANAGED, PairingSetup.getManaged())
                    .commit();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isPowerKeeperHookSupported(Context context) {
        return Config.powerKeeperSupported(Config.info(context, PairingPolicy.POWERKEEPER));
    }

    public static boolean isPackageScoped(String pkg) {
        return scope().contains(pkg);
    }

    public static String activeWatchPlugin(Context context) {
        return WatchPlugins.active(context, scope());
    }

    public static String activeWatchPluginOrDefault(Context context) {
        String active = activeWatchPlugin(context);
        return active != null ? active : Config.WATCH;
    }

    public static boolean isClockReady(Context context) {
        String watchPkg = activeWatchPluginOrDefault(context);
        boolean watchReady = isPackageScoped(watchPkg) && isPackageTrusted(context, watchPkg);
        boolean clockReady = isPackageScoped(Config.CLOCK) && isPackageTrusted(context, Config.CLOCK);
        boolean noSamsungClock = Config.info(context, Config.SAMSUNG_CLOCK) == null;
        return watchReady && clockReady && noSamsungClock;
    }

    public static boolean hasSamsungStockClock(Context context) {
        return Config.info(context, Config.SAMSUNG_CLOCK) != null;
    }

    public static boolean isWatchPluginReady(Context context) {
        String watchPkg = activeWatchPluginOrDefault(context);
        return isPackageScoped(watchPkg) && isPackageTrusted(context, watchPkg);
    }

    public static boolean hasDndPolicyAccess(Context context) {
        try {
            return PhoneDnd.read(context).getBoolean("access");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isXiaomiDefaultSms(Context context) {
        try {
            return "com.android.mms".equals(Telephony.Sms.getDefaultSmsPackage(context));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean pluginHasSmsPermissions(Context context) {
        try {
            return MessagesBridge.pluginHasSmsPermissions(context);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean packageHasPermission(Context context, String pkg, String permission) {
        try {
            return context.getPackageManager().checkPermission(permission, pkg) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean pluginHasPermission(Context context, String permission) {
        return packageHasPermission(context, activeWatchPluginOrDefault(context), permission);
    }

    public static boolean calendarAppHasPermissions(Context context) {
        return packageHasPermission(context, Config.CALENDAR_APP, Manifest.permission.READ_CALENDAR)
                && packageHasPermission(context, Config.CALENDAR_APP, Manifest.permission.WRITE_CALENDAR);
    }

    public static boolean isTodoReady(Context context) {
        try {
            Bundle res = SyncProvider.call(context, "todo_ready", null, null);
            return res != null && res.getBoolean("ready", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isSleepSyncSelected() {
        return Config.sleepSyncSelected(remotePreferences());
    }

    public static boolean isSleepSyncEnabled() {
        return Config.sleepSyncEnabled(remotePreferences());
    }

    public static boolean isCameraSupported(Context context) {
        return Config.trustedForSync(Config.info(context, Config.CAMERA), Config.CAMERA);
    }

    public static boolean isCameraScoped() {
        return isPackageScoped(Config.CAMERA);
    }

    public static boolean cameraHasNearbyPermission(Context context) {
        return packageHasPermission(context, Config.CAMERA, Manifest.permission.BLUETOOTH_CONNECT);
    }

    public static boolean pluginHasNearbyPermission(Context context) {
        return pluginHasPermission(context, Manifest.permission.BLUETOOTH_CONNECT);
    }

    public static String cameraPreviewStatusLabel(Context context) {
        String status = runtimeStatus(context, "status_camera_preview");
        return switch (status) {
            case "waiting" -> "等待手机端小米相机就绪";
            case "ready" -> "蓝牙通道已就绪，等待手表打开相机控制器";
            case "streaming" -> "正在向手表推送蓝牙实时取景画面";
            case "failed" -> "取景推流失败，请重新在手表打开相机控制器";
            case "pairing" -> "正在建立蓝牙 RFCOMM 通道";
            case "bg_launch_denied" -> "小米相机后台拉起被拒绝（需执行 Root 权限修复）";
            default -> "等待手表打开相机控制器";
        };
    }

    public static String cameraProbeStatusLabel(Context context) {
        String stage = runtimeStatus(context, "status_camera");
        if (stage.isEmpty()) return "等待手表端相机探测信号";
        String stageName = switch (stage) {
            case "handshake" -> "握手阶段";
            case "open" -> "拉起相机";
            case "wifi" -> "Wi-Fi 通道";
            case "bluetooth" -> "蓝牙通道";
            case "preview" -> "实时取景";
            case "shutter" -> "快门控制";
            default -> stage;
        };
        String gate = runtimeStatus(context, "status_camera_gate");
        String gateText = switch (gate) {
            case "watch_app_hidden" -> "手表端未解锁相机控制器入口（需重新配对或刷入系统策略）";
            default -> gate;
        };
        return gateText.isEmpty() ? ("最近阶段：" + stageName) : ("最近阶段：" + stageName + " · " + gateText);
    }

    public static String runtimeStatus(Context context, String key) {
        String val = localBridgeState(context).getString(key, "");
        return val == null ? "" : val;
    }

    public static String formatBudsStatus(String raw) {
        if (raw == null || raw.isBlank()) return "等待小米蓝牙耳机状态";
        if ("no_device".equals(raw)) return "当前未连接小米耳机";
        if (raw.startsWith("disconnected:")) {
            return "已断开 · " + raw.substring("disconnected:".length());
        }
        if (raw.startsWith("connected:")) {
            String[] parts = raw.substring("connected:".length()).split("\\|");
            if (parts.length >= 5) {
                String anc = switch (parts[4]) {
                    case "off" -> "降噪关";
                    case "anc" -> "降噪开";
                    case "ambient" -> "通透";
                    default -> "未知";
                };
                return parts[0] + " · 左" + pct(parts[1]) + " 右" + pct(parts[2]) + " 仓" + pct(parts[3]) + " · " + anc;
            }
        }
        return raw;
    }

    private static String pct(String v) {
        try {
            int n = Integer.parseInt(v);
            return (n >= 0 && n <= 100) ? (n + "%") : "-";
        } catch (NumberFormatException ignored) {
            return "-";
        }
    }

    public static boolean isPackageTrusted(Context context, String pkg) {
        PackageInfo info = Config.info(context, pkg);
        if (PairingPolicy.HOST.equals(pkg)) {
            return info != null && PairingPolicy.signerAllowed(pkg, Config.fingerprint(info));
        }
        return Config.trustedForSync(info, pkg);
    }

    public static boolean isPairingRunning() {
        return PairingSetup.isRunning();
    }

    public static boolean isReapplyAtBoot() {
        return PairingSetup.isReapplyAtBoot();
    }

    public static void setReapplyAtBoot(Context context, boolean enabled) {
        PairingSetup.setBoot(context, enabled);
    }

    public static Set<String> managedPackages() {
        return PairingSetup.getManaged();
    }

    public static void runPairingPrepare(Context context, Consumer<String> onReport) {
        SharedPreferences remote = remotePreferences();
        SharedPreferences pairingRemote = pairingPreferences();
        PairingSetup.prepare(context, remote, prepared -> {
            if (pairingRemote != null && !prepared.isEmpty()) {
                try {
                    SharedPreferences.Editor editor = pairingRemote.edit()
                            .putStringSet(PairingPolicy.MANAGED, PairingSetup.getManaged());
                    if (PairingPolicy.shouldAutoEnableWearableSimPatch(
                            prepared, pairingRemote.contains(PairingPolicy.WEARABLE_SIM_PATCH))) {
                        editor.putBoolean(PairingPolicy.WEARABLE_SIM_PATCH, true);
                    }
                    editor.commit();
                } catch (RuntimeException ignored) {}
            }
            if (onReport != null) {
                onReport.accept(formatPairingSummary(PairingSetup.getAttempt()));
            }
        });
    }

    public static String lastPairingSummary() {
        JSONObject attempt = PairingSetup.getAttempt();
        return attempt == null ? "" : formatPairingSummary(attempt);
    }

    private static String formatPairingSummary(JSONObject json) {
        if (json == null) return "尚未执行配对准备";
        String problem = json.optString("problem");
        if (!problem.isEmpty()) {
            return switch (problem) {
                case "root_required" -> "未获得 Root 权限，请在 Magisk / KernelSU / APatch 中授权后重试。";
                case "timeout" -> "Root 配对准备执行超时，请重试。";
                case "interrupted" -> "配对准备已被中断。";
                default -> "系统服务暂不可用（" + problem + "）。";
            };
        }
        List<JSONObject> rows = PairingSetup.rows(json);
        if (rows.isEmpty()) return "未检测到已安装的三星配套组件，请先在应用更新页安装。";
        StringBuilder sb = new StringBuilder();
        for (JSONObject row : rows) {
            String pkg = row.optString("package");
            String state = row.optString("state");
            sb.append(pkg).append('\n');
            if ("prepared".equals(state)) {
                sb.append("  状态：已就绪");
                if (row.optBoolean("battery")) sb.append(" · 电池白名单");
                if (row.optBoolean("nativeBattery")) sb.append(" · 无限制");
                if (row.optBoolean("autostart")) sb.append(" · 自启动");
                if (row.optBoolean("locked")) sb.append(" · 内存锁定");
                sb.append('\n');
            } else if ("inactive_manager".equals(state)) {
                sb.append("  状态：非当前活跃表款插件（已跳过）\n");
            } else if ("untrusted".equals(state)) {
                sb.append("  状态：签名非官方版本（已跳过）\n");
            } else {
                sb.append("  状态：").append(state).append('\n');
            }
        }
        return sb.toString().trim();
    }

    public static String exportDiagnosticLog() {
        return DiagnosticLog.exportText(null);
    }

    public static int diagnosticEntryCount() {
        return DiagnosticLog.recent(null, 0).size();
    }

    public static void clearDiagnosticLog() {
        DiagnosticLog.clear();
    }
}
