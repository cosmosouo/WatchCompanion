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
import org.json.JSONArray;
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
    public static final String KEY_DND_RECOVERY = Config.DND_RECOVERY;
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
        if (Config.DND_RECOVERY.equals(key)) {
            local.edit().putBoolean(Config.DND_RECOVERY, value).apply();
            return true;
        }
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

    public enum SyncTone { WAITING, ACTIVE, SUCCESS, WARNING, ERROR }
    public record SyncStatus(String label, SyncTone tone) {}

    static SyncStatus syncStatus(String code, String label, int conflicts) {
        SyncTone tone = switch (code) {
            case "requested", "reading", "pending", "retrying" -> SyncTone.ACTIVE;
            case "written" -> conflicts > 0 ? SyncTone.WARNING : SyncTone.SUCCESS;
            case "source_partial", "written_partial", "account_changed", "watch_missing", "scale_not_owner", "scale_inactive",
                    "scale_invalid_id", "scale_model_unknown" -> SyncTone.WARNING;
            case "source_error", "destination_error", "scale_read_error" -> SyncTone.ERROR;
            default -> SyncTone.WAITING;
        };
        return new SyncStatus(label, tone);
    }

    public static String healthSyncStatusLabel(Context context) {
        return healthSyncStatus(context).label();
    }

    public static SyncStatus healthSyncStatus(Context context) {
        try {
            Bundle status = SyncProvider.call(context, "health_status", null, null);
            if (status == null) return new SyncStatus("等待同步状态", SyncTone.WAITING);
            int written = status.getInt("written", 0);
            String code = status.getString("status", "");
            String label = switch (code) {
                case "requested" -> "已请求三星健康读取近 7 天数据";
                case "reading" -> "正在从三星健康读取手表健康数据…";
                case "pending" -> "已准备好写入数据，打开小米运动健康后将自动导入";
                case "retrying" -> "正在分批重试写入小米运动健康，已写入 " + written + " 条记录";
                case "written", "written_partial", "source_partial" -> healthResult(written, status.getInt("failed"),
                        status.getBoolean("sourcePartial"), status.getInt("incompleteMask"));
                case "no_records" -> "近 7 天暂无可同步的新增手表健康记录";
                case "watch_missing" -> "三星健康暂未识别到手表数据源，请打开三星健康首页并下拉同步";
                case "source_error" -> "读取三星健康数据失败" + missingMetrics(status.getInt("incompleteMask"))
                        + "，请打开三星健康后重试";
                case "destination_error" -> "写入小米运动健康失败，请重新打开小米运动健康";
                case "account_changed" -> "检测到账号切换，请重新授权数据桥接";
                case "account_unavailable" -> "等待账号就绪，请打开三星健康和小米运动健康并确认已登录";
                default -> "等待三星健康与小米运动健康建立数据同步";
            };
            if (code.equals("written") || code.equals("no_records") || code.equals("written_partial")) {
                int selected = healthMetricMask(context);
                boolean unsupported = status.getBoolean("unsupportedExercise") && (selected & METRIC_EXERCISE) != 0;
                if (unsupported) {
                    return new SyncStatus(label + unsupportedWorkoutHint(selected, status.getIntArray("metricReads")), SyncTone.WARNING);
                }
                if (!code.equals("written_partial")) label += workoutHint(selected, status.getIntArray("metricReads"));
            }
            return syncStatus(code, label, 0);
        } catch (Throwable ignored) {
            return new SyncStatus("等待数据桥接就绪", SyncTone.WAITING);
        }
    }

    static String unsupportedWorkoutHint(int selected, int[] reads) {
        String hint = "。已读到手表锻炼，暂不支持的运动类型已跳过";
        if ((selected & METRIC_CALORIES) != 0 && reads != null && reads.length == HealthSamples.Metric.values().length
                && reads[HealthSamples.Metric.CALORIES.ordinal()] == 0) hint += "。未读到可同步的运动消耗";
        return hint;
    }

    static String workoutHint(int selected, int[] reads) {
        if (reads == null || reads.length != HealthSamples.Metric.values().length) return "";
        boolean exercise = (selected & METRIC_EXERCISE) != 0 && reads[HealthSamples.Metric.EXERCISE.ordinal()] == 0;
        boolean calories = (selected & METRIC_CALORIES) != 0 && reads[HealthSamples.Metric.CALORIES.ordinal()] == 0;
        if (!exercise && !calories) return "";
        String missing = exercise && calories ? "运动记录和运动消耗" : exercise ? "运动记录" : "运动消耗";
        return "。近 7 天未读到可同步的" + missing + "，请确认三星健康中有手表锻炼记录";
    }

    static String healthResult(int written, int failed, boolean sourcePartial, int incompleteMask) {
        String text = written == 0 ? "本次没有新增写入" : "已写入小米运动健康 " + written + " 条记录";
        if (failed > 0) text += "，" + failed + " 条写入失败";
        if (sourcePartial) {
            text += incompleteMask == 0 ? "。未能确认三星健康数据是否完整"
                    : "。三星健康读取不完整" + missingMetrics(incompleteMask);
            if (incompleteMask != 0 && (incompleteMask & ~HealthSamples.WORKOUTS) == 0) {
                text += "，请在三星健康首页停留片刻以补读";
            }
        }
        return text;
    }

    private static String missingMetrics(int mask) {
        List<String> missing = new ArrayList<>();
        if ((mask & METRIC_STEPS) != 0) missing.add("步数");
        if ((mask & METRIC_HEART_RATE) != 0) missing.add("心率");
        if ((mask & METRIC_SLEEP) != 0) missing.add("睡眠");
        if ((mask & METRIC_OXYGEN) != 0) missing.add("血氧");
        if ((mask & METRIC_CALORIES) != 0) missing.add("卡路里");
        if ((mask & METRIC_EXERCISE) != 0) missing.add("运动");
        return missing.isEmpty() ? "" : "（" + String.join("、", missing) + "）";
    }

    public static String scaleExportStatusLabel(Context context) {
        return scaleExportStatus(context).label();
    }

    public static SyncStatus scaleExportStatus(Context context) {
        try {
            Bundle state = SyncProvider.call(context, "scale_status", null, null);
            if (state == null) return new SyncStatus("等待体脂秤数据", SyncTone.WAITING);
            int added = state.getInt("added", 0);
            int conflicts = state.getInt("conflicts", 0);
            String code = state.getString("status", "");
            String label = switch (code) {
                case "pending" -> "已获取体脂秤记录，打开三星健康后将自动写入";
                case "destination_error" -> "写入三星健康失败，请确认三星健康已登录";
                case "account_changed" -> "检测到账号切换，请重新开启体脂秤导出";
                case "scale_missing" -> "未检测到绑定的体重秤或体脂秤，请在小米运动健康的设备页确认";
                case "scale_model_unknown" -> "发现称重设备，但型号暂不支持，未导出记录";
                case "scale_not_owner" -> "已发现秤，但未确认当前账号是设备所有者，已暂停导出";
                case "scale_inactive" -> "已发现本人的秤，但绑定状态未确认，请在小米运动健康中刷新设备";
                case "scale_invalid_id" -> "称重设备标识不可用，请在小米运动健康中刷新设备";
                case "scale_read_error" -> "已识别称重设备，但读取记录失败，请打开小米运动健康后重试";
                case "registry_unavailable" -> "小米设备列表暂不可用，请打开小米运动健康的设备页刷新";
                case "samsung_not_ready" -> "三星健康账号已识别，等待健康数据服务就绪";
                case "xiaomi_unavailable" -> "等待小米账号确认，请打开小米运动健康并确认已登录";
                case "samsung_unavailable" -> "等待三星账号确认，请打开三星健康并确认已登录";
                case "account_unavailable" -> "等待账号就绪，请打开三星健康和小米运动健康并确认已登录";
                case "waiting" -> state.getBoolean("s200") ? "已识别米家 S200，等待近 30 天的称重记录（仅体重）"
                        : "两端账号和本人绑定的秤已确认，等待称重记录";
                case "written", "previously_imported" -> scaleResult(added, conflicts, state.getBoolean("s200"),
                        code.equals("previously_imported"));
                default -> "等待小米运动健康读取小米体脂秤记录";
            };
            return syncStatus(code, label, conflicts);
        } catch (Throwable ignored) {
            return new SyncStatus("等待体脂秤导出桥接就绪", SyncTone.WAITING);
        }
    }

    static String scaleResult(int added, int conflicts, boolean s200, boolean previous) {
        if (conflicts > 0) return "部分记录存在时间戳冲突，已保留三星健康原有记录";
        String result = previous ? "已有导入回执，本次未重复写入"
                : added > 0 ? "已向三星健康导入 " + added + " 条称重记录" : "三星健康体重记录已是最新";
        if (!s200) return result;
        return "已识别米家 S200。" + result + "。三星健康可能将导入的体重标为「手动输入」";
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

    private static final String WAITING_FOR_WATCH = "等待手表连接状态回报";

    public static String watchConnectionLabel(Context context) {
        SharedPreferences state = localBridgeState(context);
        return connectionLabel(state, state.getLong("status_time_connection", 0L), System.currentTimeMillis());
    }

    private static String connectionLabel(SharedPreferences state, long stamp, long now) {
        String raw = WatchLink.freshState(state.getString("status_connection", ""), stamp, now);
        if ("connected".equals(raw)) return "手表已通过 Galaxy Wearable 连接";
        if ("disconnected".equals(raw)) return "Galaxy Wearable 当前未连接手表";
        return WAITING_FOR_WATCH;
    }

    public static Runnable observeWatchConnection(Context context, Consumer<String> display) {
        SharedPreferences state = localBridgeState(context);
        Handler handler = new Handler(Looper.getMainLooper());
        class Observer implements SharedPreferences.OnSharedPreferenceChangeListener {
            private boolean stopped;
            private final Runnable expire = () -> display.accept(WAITING_FOR_WATCH);
            @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                if (key == null || "status_connection".equals(key) || "status_time_connection".equals(key)) update();
            }
            void update() {
                if (stopped) return;
                handler.removeCallbacks(expire);
                long stamp = state.getLong("status_time_connection", 0L);
                long now = System.currentTimeMillis();
                display.accept(connectionLabel(state, stamp, now));
                if (stamp > 0 && stamp <= now && now - stamp <= WatchLink.MAX_AGE_MS) {
                    handler.postDelayed(expire, WatchLink.MAX_AGE_MS - (now - stamp) + 1);
                }
            }
            void stop() {
                stopped = true;
                handler.removeCallbacks(expire);
                state.unregisterOnSharedPreferenceChangeListener(this);
            }
        }
        Observer observer = new Observer();
        state.registerOnSharedPreferenceChangeListener(observer);
        observer.update();
        return observer::stop;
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
        boolean automatic = prefs.getBoolean(Config.DND_RECOVERY, false);
        if (local.getBoolean(Config.DND_RECOVERY, false) != automatic) {
            local.edit().putBoolean(Config.DND_RECOVERY, automatic).apply();
        }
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

    public static boolean isPowerKeeperTrusted(Context context) {
        return Config.signed(Config.info(context, PairingPolicy.POWERKEEPER), Config.CLOCK_SIGNER);
    }

    public static final String WATCH7_PLUGIN = WatchPlugins.WATCH7;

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

    public static boolean requestDndSetup(Context context) {
        if (!isFeatureEnabled(KEY_DND, false)) return false;
        try {
            return SyncProvider.call(context, "request_dnd_setup", null, null) != null;
        } catch (RuntimeException unavailable) {
            DiagnosticLog.syncError(DiagnosticLog.DND, "setup_request_failed", unavailable);
            return false;
        }
    }

    public static boolean requestDndRecovery(Context context) {
        if (!isFeatureEnabled(KEY_DND, false) || !WATCH7_PLUGIN.equals(activeWatchPlugin(context))) return false;
        try {
            return SyncProvider.call(context, "request_dnd_recovery", null, null) != null;
        } catch (RuntimeException unavailable) {
            DiagnosticLog.syncError(DiagnosticLog.DND, "recovery_request_failed", unavailable);
            return false;
        }
    }

    static String dndRecoveryLabel(String status, long age) {
        boolean recent = age >= 0 && age < DndRecovery.REQUEST_MS;
        return switch (status) {
            case "requested" -> recent ? "正在联系手机上的 Watch7 插件…" : "插件未及时响应，请检查模块和连接";
            case "submitted" -> recent ? "查询已发出，等待手表上报勿扰变化…" : "未收到新的勿扰指令，请核对两端状态";
            case "received" -> recent ? "已收到手表指令，正在核对手机状态…" : "已收到手表指令，请核对手机状态";
            case "verified" -> "上次收到手表指令后，手机勿扰状态与指令一致";
            case "mismatch" -> "手机状态与手表指令不一致，请检查定时勿扰或其他规则";
            case "unavailable" -> "已收到手表指令，无法核对手机状态，请检查勿扰权限";
            case "single_required" -> "请仅连接一块 Watch7，待连接稳定后重试";
            case "busy" -> "刚刚已发起查询，请稍后再试";
            case "cancelled" -> "同步状态已变化，本次查询已取消";
            case "failed" -> "未能确认查询已发出，请检查连接后重试";
            case "no_update" -> "未收到新的勿扰指令。若两端仍不一致，请打开手表「设置」首页";
            default -> "请让手表保持想要的勿扰状态，再点「查询一次」";
        };
    }

    public static Runnable observeDndRecovery(Context context, Consumer<String> display) {
        SharedPreferences state = localBridgeState(context);
        Handler main = new Handler(Looper.getMainLooper());
        class Observer implements SharedPreferences.OnSharedPreferenceChangeListener, Runnable {
            @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                if (key == null || "status_dnd_recovery".equals(key) || "status_time_dnd_recovery".equals(key)) run();
            }
            @Override public void run() {
                main.removeCallbacks(this);
                String status = state.getString("status_dnd_recovery", "");
                long age = System.currentTimeMillis() - state.getLong("status_time_dnd_recovery", 0L);
                display.accept(dndRecoveryLabel(status, age));
                if (age >= 0 && age < DndRecovery.REQUEST_MS
                        && ("requested".equals(status) || "submitted".equals(status) || "received".equals(status))) {
                    main.postDelayed(this, DndRecovery.REQUEST_MS - age);
                }
            }
        }
        Observer observer = new Observer();
        state.registerOnSharedPreferenceChangeListener(observer);
        observer.run();
        return () -> {
            state.unregisterOnSharedPreferenceChangeListener(observer);
            main.removeCallbacks(observer);
        };
    }

    public static String dndStatusLabel(String status) {
        return switch (status) {
            case "dnd_queued" -> "手机已提交 · 手表执行情况未知";
            case "dnd_retry" -> "发送失败，等待重试";
            case "dnd_failed" -> "发送失败，请检查手表连接";
            case "dnd_waiting" -> "等待手表连接";
            case "dnd_unavailable" -> "暂时无法读取勿扰状态";
            default -> "";
        };
    }

    public static String dndSetupLabel(Context context) {
        return switch (runtimeStatus(context, "status_dnd_setup")) {
            case "queued" -> "上次请求已提交，请切换手机勿扰并观察手表";
            case "failed" -> "未能提交，请检查手表连接后重试";
            case "single_required" -> "请只连接一块 Watch7 后重试";
            default -> "手机开关勿扰时手表不响应？尝试开启手表端同步";
        };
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

    public static final String CAMERA_PACKAGE = Config.CAMERA;

    public static boolean isCameraSupported(Context context) {
        return isTrustedCamera(Config.info(context, Config.CAMERA));
    }

    public static boolean isTrustedCamera(PackageInfo info) {
        return Config.trustedForSync(info, Config.CAMERA);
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

    static String formatPairingSummary(JSONObject json) {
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
        boolean miui = json.optBoolean("miui");
        boolean verifiedOps = miui && json.optBoolean("verifiedOps");
        long checkedAt = json.optLong("checkedAt");
        if (checkedAt > 0) {
            sb.append("配置时记录 · ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new java.util.Date(checkedAt))).append("（非实时状态）\n");
        }
        boolean prepared = false;
        for (JSONObject row : rows) {
            String pkg = row.optString("package");
            String state = row.optString("state");
            sb.append(pkg).append('\n');
            if ("prepared".equals(state)) {
                prepared = true;
                appendPairingResult(sb, row, miui, verifiedOps);
            } else if ("inactive_manager".equals(state)) {
                sb.append(json.optString("manager").isEmpty()
                        ? "  状态：无法确定当前插件（已跳过），请打开三星智能穿戴并连接手表后重试\n"
                        : "  状态：非当前活跃表款插件（已跳过）\n");
            } else if ("untrusted".equals(state)) {
                sb.append("  状态：签名非官方版本（已跳过）\n");
            } else if ("failed".equals(state)) {
                sb.append("  状态：配置失败");
                if (row.has("failure")) sb.append("（").append(row.optString("failure")).append("）");
                sb.append("，请重试\n");
            } else {
                sb.append("  状态：").append(state).append('\n');
            }
        }
        if (prepared && miui && (!verifiedOps || !Boolean.TRUE.equals(json.opt("selfAutostart")))) {
            boolean disabled = verifiedOps && Boolean.FALSE.equals(json.opt("selfAutostart"));
            sb.append(disabled ? "星表互联：自启动未开启" : "星表互联：自启动未确认").append("，请在系统设置中检查。\n");
        }
        return sb.toString().trim();
    }

    private static String permissionLabel(String name) {
        return name.endsWith(".BIND_NOTIFICATION_LISTENER_SERVICE") ? "通知使用权"
                : name.substring(name.lastIndexOf('.') + 1);
    }

    private static void appendPairingResult(StringBuilder summary, JSONObject row, boolean miui, boolean verifiedOps) {
        List<String> pending = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        JSONArray unchecked = row.optJSONArray("unchecked");
        if (unchecked != null) {
            for (int index = 0; index < unchecked.length(); index++) {
                String label = permissionLabel(unchecked.optString(index));
                if (!unknown.contains(label)) unknown.add(label);
            }
        }
        JSONArray denied = row.optJSONArray("denied");
        if (denied != null && denied.length() > 0) {
            List<String> names = new ArrayList<>();
            for (int index = 0; index < denied.length(); index++) {
                names.add(permissionLabel(denied.optString(index)));
            }
            pending.add("权限未授予（" + String.join("、", names) + "）");
        }
        java.util.function.BiConsumer<String, String> check = (key, label) -> {
            if (Boolean.FALSE.equals(row.opt(key))) pending.add(label);
            else if (!(row.opt(key) instanceof Boolean) && !unknown.contains(label)) unknown.add(label);
        };
        check.accept("background", "后台运行");
        if (PairingPolicy.needsBackgroundLaunchAccess(PairingPolicy.role(row.optString("package")))) {
            check.accept("backgroundLaunch", "后台启动");
        }
        check.accept("battery", "电池白名单");
        if (verifiedOps) {
            check.accept("overlay", "悬浮窗");
            check.accept("lockScreen", "锁屏显示");
        }
        if (miui) {
            check.accept("nativeBattery", "省电策略无限制");
            check.accept("autostart", "自启动");
            check.accept("locked", "内存锁定");
            if (!verifiedOps && row.optBoolean("autostart")) unknown.add("自启动");
        }
        summary.append("  状态：");
        if (!pending.isEmpty()) summary.append("部分完成");
        else if (denied == null || !unknown.isEmpty()) summary.append("已执行，核验信息不完整");
        else summary.append("已就绪");
        if (row.optBoolean("notificationAccess")) summary.append(" · 通知使用权已开启");
        if (row.optBoolean("battery")) summary.append(" · 电池白名单");
        if (row.optBoolean("nativeBattery")) summary.append(" · 无限制");
        if (row.optBoolean("autostart")) summary.append(verifiedOps ? " · 自启动已开启" : " · 已请求自启动");
        if (row.optBoolean("locked")) summary.append(" · 内存锁定");
        summary.append('\n');
        if (!pending.isEmpty()) summary.append("  待检查：").append(String.join("、", pending)).append('\n');
        if (!unknown.isEmpty()) summary.append("  未能核验：").append(String.join("、", unknown)).append('\n');
        if (row.optBoolean("reverted")) summary.append("  复查时部分设置已回退。请点「复查后台权限」查看当前状态。\n");
    }

    public static String diagnosticState(Context context) {
        SharedPreferences state = localBridgeState(context);
        String connection = WatchLink.freshState(state.getString("status_connection", ""),
                state.getLong("status_time_connection", 0L), System.currentTimeMillis());
        boolean active = isModuleActive();
        String features = active ? " alarm_sync=" + isFeatureEnabled(KEY_ALARMS, false)
                + " dnd_sync=" + isFeatureEnabled(KEY_DND, false)
                + " dnd_recovery_auto=" + isFeatureEnabled(KEY_DND_RECOVERY, false) : "";
        return "module_active=" + active + " connection=" + connection + features + "\n";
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
