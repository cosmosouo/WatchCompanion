package io.github.watchsync;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

public final class SyncProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://" + BuildConfig.APPLICATION_ID + ".state");
    static final Uri CLOCK_EVENT = URI.buildUpon().appendPath("clock").build();
    static final Uri PHONE_EVENT = URI.buildUpon().appendPath("phone").build();
    static final Uri DND_RECOVERY_EVENT = URI.buildUpon().appendPath("dnd-recovery").build();
    static final Uri COMMAND_EVENT = URI.buildUpon().appendPath("command").build();
    static final Uri CAMERA_EVENT = URI.buildUpon().appendPath("camera").build();
    static final Uri CAMERA_STATE_EVENT = URI.buildUpon().appendPath("camera-state").build();
    static final Uri SCALE_SOURCE_EVENT = URI.buildUpon().appendPath("scale-source").build();
    static final Uri SCALE_TARGET_EVENT = URI.buildUpon().appendPath("scale-target").build();
    static final Uri HEALTH_SOURCE_EVENT = URI.buildUpon().appendPath("health-source").build();
    static final Uri HEALTH_TARGET_EVENT = URI.buildUpon().appendPath("health-target").build();
    static final Uri TODO_EVENT = URI.buildUpon().appendPath("todo").build();
    static final Uri RECORDING_EVENT = URI.buildUpon().appendPath("recording").build();
    static final Uri BUDS_EVENT = URI.buildUpon().appendPath("buds").build();
    static final Uri BUDS_COMMAND_EVENT = URI.buildUpon().appendPath("buds-command").build();
    static final Uri WATCH_STATE_EVENT = URI.buildUpon().appendPath("watch-state").build();
    static final Uri WATCH_FIND_EVENT = URI.buildUpon().appendPath("watch-find").build();
    static final int MAX_PAYLOAD = 160_000;
    private final ArrayList<Bundle> commands = new ArrayList<>();
    private final ArrayDeque<Bundle> budsCommands = new ArrayDeque<>();
    private final ArrayDeque<Bundle> watchFindCommands = new ArrayDeque<>();
    private final java.util.Map<String, Bundle> watchFindResults = new java.util.HashMap<>();
    private long nextWatchFindId = 0;
    private long dndSetupDeadline;
    private long dndRecoveryDeadline;
    private boolean dndRecoveryClaimed;
    private final EnumMap<NotificationPolicy.ClockAlert, NotificationPolicy.ClockReceipt> clockReceipts =
        new EnumMap<>(NotificationPolicy.ClockAlert.class);
    private long nextCommandId = 0;
    private final CameraShutterSlot cameraShutter = new CameraShutterSlot();
    private Bundle previewRequest;
    private Bundle previewState;
    private long cameraClosedSession;
    private long lastEndedCameraSession;
    private IBinder todoEndpoint;
    private long todoPluginReadyAt;
    private SharedPreferences state;
    private RecordingQueue recordings;
    private HealthExchange health;
    private ScaleExchange scales;
    private Context context;
    private static final AtomicBoolean SELF_AUTOSTART_CHECKED = new AtomicBoolean(false);

    @Override public boolean onCreate() {
        context = getContext();
        DiagnosticLog.init(context);
        try { BridgeAccess.grant(context); } catch (RuntimeException ignored) { }
        state = context.getSharedPreferences("bridge_state", Context.MODE_PRIVATE);
        recordings = new RecordingQueue(context);
        health = new HealthExchange(state, () -> notifyAt(HEALTH_SOURCE_EVENT), () -> notifyAt(HEALTH_TARGET_EVENT));
        scales = new ScaleExchange(state, () -> notifyAt(SCALE_SOURCE_EVENT), () -> notifyAt(SCALE_TARGET_EVENT));
        scheduleSelfAutostartHeal(context, state);
        return true;
    }

    private static void scheduleSelfAutostartHeal(Context context, SharedPreferences state) {
        if (context == null || !SELF_AUTOSTART_CHECKED.compareAndSet(false, true)) return;
        if (!Config.signed(Config.info(context, PairingPolicy.SECURITY), Config.CLOCK_SIGNER)) return;
        int bootCount = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        boolean alreadyHealedThisBoot = bootCount >= 0 && state.getInt("hyperos_keepalive_healed_boot", -2) == bootCount;
        if (isMiuiAutostartAllowed(context) && alreadyHealedThisBoot) return;
        Set<String> targets = new LinkedHashSet<>();
        String ownPkg = context.getPackageName();
        if (ownPkg != null && ownPkg.matches("[A-Za-z0-9._]+")) targets.add(ownPkg);
        String watchPkg = state.getString("active_watch_package", null);
        if (!WatchPlugins.isManager(watchPkg)) watchPkg = WatchPlugins.active(context, null);
        if (watchPkg != null && WatchPlugins.isManager(watchPkg) && watchPkg.matches("[A-Za-z0-9._]+")) {
            targets.add(watchPkg);
        }
        if (targets.isEmpty()) return;
        Thread worker = new Thread(() -> {
            int userId = Process.myUid() / 100_000;
            StringBuilder script = new StringBuilder();
            for (String pkg : targets) {
                if (script.length() > 0) script.append("; ");
                script.append("/system/bin/cmd appops set --user ").append(userId).append(' ').append(pkg).append(" 10008 allow")
                    .append("; /system/bin/cmd appops set --user ").append(userId).append(' ').append(pkg).append(" RUN_IN_BACKGROUND allow")
                    .append("; /system/bin/cmd appops set --user ").append(userId).append(' ').append(pkg).append(" RUN_ANY_IN_BACKGROUND allow")
                    .append("; /system/bin/cmd deviceidle whitelist +").append(pkg)
                    .append("; /system/bin/content update --uri content://com.miui.powerkeeper.configure/userTable")
                    .append(" --bind bgControl:s:noRestrict --where \"pkgName='").append(pkg)
                    .append("' AND userId=").append(userId).append('"');
            }
            java.lang.Process proc = null;
            try {
                proc = new ProcessBuilder("su", "-c", script.toString()).redirectErrorStream(true).start();
                if (proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0 && bootCount >= 0) {
                    state.edit().putInt("hyperos_keepalive_healed_boot", bootCount).apply();
                }
            } catch (IOException | InterruptedException | RuntimeException ignored) {
            } finally {
                if (proc != null) proc.destroyForcibly();
            }
        }, "watchsync-self-autostart");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean isMiuiAutostartAllowed(Context context) {
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return true;
            var checkOp = AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
            Object mode = checkOp.invoke(ops, 10008, Process.myUid(), context.getPackageName());
            return mode instanceof Integer && (Integer) mode == AppOpsManager.MODE_ALLOWED;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return true;
        }
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if ("get_weather".equals(method)) return weatherSnapshot();
        if (method.startsWith("scale_")) return scaleCall(method, extras);
        if (method.startsWith("health_") && !"health_connection".equals(method)) return healthCall(method, extras);
        return callLocked(method, arg, extras);
    }

    private synchronized Bundle callLocked(String method, String arg, Bundle extras) {
        final int uid = Binder.getCallingUid();
        final int pid = Binder.getCallingPid();
        final String caller = getCallingPackage();
        final boolean own = uid == Process.myUid();
        long identity = Binder.clearCallingIdentity();
        try {
            PackageInfo info = own || caller == null ? null : Config.info(context, caller);
            boolean clock = Config.CLOCK.equals(caller) && Config.trustedForSync(info, Config.CLOCK);
            boolean plugin = WatchPlugins.isManager(caller) && Config.trustedForSync(info, caller);
            boolean camera = Config.CAMERA.equals(caller) && Config.trustedForSync(info, Config.CAMERA);
            boolean notes = Config.NOTES_APP.equals(caller) && Config.trustedForSync(info, Config.NOTES_APP);
            boolean recorder = Config.RECORDER_APP.equals(caller) && Config.trustedForSync(info, Config.RECORDER_APP);
            boolean samsungHealth = Config.SAMSUNG_HEALTH.equals(caller) && Config.trustedForSync(info, Config.SAMSUNG_HEALTH);
            boolean xiaomiBluetooth = Config.XIAOMI_BLUETOOTH.equals(caller)
                && Config.trustedForSync(info, Config.XIAOMI_BLUETOOTH);
            boolean xiaomiHealth = Config.XIAOMI_HEALTH.equals(caller)
                && Config.trustedForSync(info, Config.XIAOMI_HEALTH);
            if (plugin && !caller.equals(state.getString("active_watch_package", null))) {
                state.edit().putString("active_watch_package", caller).apply();
            }
            switch (method) {
                case "clock" -> {
                    require(clock);
                    if (extras == null) throw new IllegalArgumentException("Missing Clock snapshot");
                    var change = state.edit();
                    long now = System.currentTimeMillis();
                    for (String key : new String[]{"a", "w", "b", "sleep"}) {
                        if (extras.containsKey(key)) {
                            change.putString(key, bounded(extras, key)).putLong(key + "_time", now);
                        }
                    }
                    if (extras.containsKey("w") && !extras.getString("w", "").equals(state.getString("w", null))) {
                        change.remove("status_world").remove("status_time_world");
                    }
                    if (extras.containsKey("a")) {
                        change.putBoolean("alarm_identity", extras.getBoolean("alarm_identity"));
                        change.putInt("alarm_next", extras.getInt("alarm_next", -1));
                    }
                    change.putLong("clock_time", now).apply();
                    notifyAt(CLOCK_EVENT);
                }
                case "ring", "timer" -> {
                    require(clock);
                    String payload = bounded(extras, "value");
                    // The exact notification can remain active after the Clock reports a stop.
                    state.edit().putString(method, payload)
                        .putLong(method + "_time", System.currentTimeMillis()).apply();
                    notifyAt(CLOCK_EVENT);
                }
                case "clock_alert_delivered" -> {
                    require(plugin);
                    NotificationPolicy.ClockAlert alert = NotificationPolicy.ClockAlert.fromKey(arg);
                    long session = extras == null ? 0L : extras.getLong("session");
                    if (alert == null || session <= 0L) return Bundle.EMPTY;
                    rememberClockReceipt(alert, session);
                }
                case "clock_alert_has_delivery" -> {
                    require(plugin);
                    NotificationPolicy.ClockAlert alert = NotificationPolicy.ClockAlert.fromKey(arg);
                    NotificationPolicy.ClockReceipt receipt = clockReceipts.get(alert);
                    if (receipt == null || extras == null || !receipt.matches(extras.getString("mirror_key"),
                            extras.getLong("mirror_post"), SystemClock.elapsedRealtime())) return Bundle.EMPTY;
                    Bundle result = new Bundle();
                    result.putBoolean("submitted", true);
                    return result;
                }
                case "get_clock" -> {
                    require(plugin);
                    Bundle result = new Bundle();
                    for (String key : new String[]{"a", "w", "b", "sleep", "ring", "timer"}) {
                        result.putString(key, state.getString(key, null));
                        result.putLong(key + "_time", state.getLong(key + "_time", 0));
                    }
                    result.putBoolean("world_submitted", "submitted".equals(state.getString("status_world", null)));
                    result.putBoolean("alarm_identity", state.getBoolean("alarm_identity", false));
                    result.putInt("alarm_next", state.getInt("alarm_next", -1));
                    return result;
                }
                case "queue" -> {
                    require(plugin);
                    String payload = bounded(extras, "value");
                    long now = SystemClock.elapsedRealtime();
                    commands.removeIf(entry -> now - entry.getLong("time") >= 45_000);
                    if (commands.size() >= 32 || payload.length() > 1024) return null;
                    Bundle command = new Bundle();
                    command.putString("value", payload);
                    command.putLong("id", ++nextCommandId);
                    command.putLong("time", now);
                    commands.add(command);
                    notifyAt(COMMAND_EVENT);
                }
                case "commands" -> {
                    require(clock);
                    Bundle result = new Bundle();
                    result.putParcelableArrayList("entries", new ArrayList<>(commands));
                    return result;
                }
                case "ack" -> {
                    require(clock);
                    long id = extras.getLong("id");
                    commands.removeIf(entry -> entry.getLong("id") == id);
                }
                case "camera_shutter" -> {
                    require(plugin);
                    long issued = extras.getLong("issued");
                    long now = SystemClock.elapsedRealtimeNanos();
                    long session = extras.getLong("session");
                    Bundle result = new Bundle();
                    boolean validSession = session == 0 || (previewRequest != null && previewRequest.getLong("session") == session);
                    if (validSession && cameraShutter.offer(issued, session, now)) {
                        result.putBoolean("accepted", true);
                        notifyAt(CAMERA_EVENT);
                    }
                    return result;
                }
                case "camera_supported" -> {
                    require(plugin);
                    Bundle result = new Bundle();
                    result.putBoolean("available", Config.trustedForSync(Config.info(context, Config.CAMERA), Config.CAMERA));
                    result.putBoolean("bluetooth", context.getPackageManager().checkPermission(
                        android.Manifest.permission.BLUETOOTH_CONNECT, Config.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED);
                    return result;
                }
                case "camera_preview_start" -> {
                    require(plugin);
                    String address = extras.getString("address");
                    long session = extras.getLong("session");
                    if (session <= 0 || address == null || !android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)) {
                        throw new IllegalArgumentException("Invalid camera preview target");
                    }
                    cameraClosedSession = 0L;
                    lastEndedCameraSession = 0L;
                    previewRequest = new Bundle();
                    previewRequest.putLong("session", session);
                    previewRequest.putString("address", address);
                    previewRequest.putLong("received", SystemClock.elapsedRealtime());
                    previewState = new Bundle();
                    previewState.putLong("session", session);
                    notifyAt(CAMERA_EVENT);
                }
                case "camera_preview_end" -> {
                    require(plugin);
                    long session = extras.getLong("session");
                    boolean closeCamera = extras.getBoolean("close_camera");
                    if (previewRequest != null && previewRequest.getLong("session") == session) {
                        lastEndedCameraSession = session;
                        cameraClosedSession = closeCamera ? session : 0L;
                        previewRequest = null;
                        previewState = null;
                        cameraShutter.cancel(session);
                        notifyAt(CAMERA_EVENT);
                    } else if (closeCamera && session > 0L && session == lastEndedCameraSession) {
                        cameraClosedSession = session;
                        notifyAt(CAMERA_EVENT);
                    }
                }
                case "camera_preview_request" -> {
                    require(camera);
                    if (previewRequest != null) return new Bundle(previewRequest);
                    Bundle result = new Bundle();
                    result.putLong("closed_session", cameraClosedSession);
                    return result;
                }
                case "camera_preview_state" -> {
                    require(plugin);
                    return previewState == null ? Bundle.EMPTY : new Bundle(previewState);
                }
                case "camera_preview_report" -> {
                    require(camera);
                    if (previewState == null || previewState.getLong("session") != extras.getLong("session")) return Bundle.EMPTY;
                    if (extras.containsKey("capture")) {
                        previewState.putInt("capture_serial", previewState.getInt("capture_serial") + 1);
                        previewState.putBoolean("capture", extras.getBoolean("capture"));
                    } else if (java.util.Set.of("starting", "ready", "streaming", "failed", "closed").contains(extras.getString("phase", ""))) {
                        previewState.putString("phase", extras.getString("phase"));
                        previewState.putBoolean("front", extras.getBoolean("front"));
                    } else return Bundle.EMPTY;
                    notifyAt(CAMERA_STATE_EVENT);
                }
                case "camera_take_shutter" -> {
                    require(camera);
                    var request = cameraShutter.take(SystemClock.elapsedRealtimeNanos());
                    if (request == null) return Bundle.EMPTY;
                    Bundle result = new Bundle();
                    result.putLong("issued", request.issued());
                    result.putLong("session", request.session());
                    return result;
                }
                case "diagnostic_append" -> {
                    require(own || plugin || camera || samsungHealth || clock
                        || xiaomiHealth || notes || recorder || xiaomiBluetooth);
                    if (extras == null) throw new IllegalArgumentException("Missing diagnostic entry");
                    try {
                        DiagnosticLog.append(bounded(extras, "entry"));
                    } catch (JSONException error) {
                        throw new IllegalArgumentException("Invalid diagnostic entry", error);
                    }
                }
                case "status" -> {
                    require(plugin || clock);
                    if (arg == null || !arg.matches("[a-z_]{1,30}")) return null;
                    if ("dnd_recovery".equals(arg)) require(plugin && WatchPlugins.WATCH7.equals(caller));
                    if ("connection".equals(arg) || "modes".equals(arg) || "dnd_setup".equals(arg)
                            || "camera".equals(arg) || "camera_gate".equals(arg)
                            || "camera_preview".equals(arg) || "weather".equals(arg) || "world".equals(arg)) require(plugin);
                    String value = bounded(extras, "value");
                    if ("world".equals(arg) && extras.containsKey("w")
                            && !bounded(extras, "w").equals(state.getString("w", null))) return Bundle.EMPTY;
                    boolean linkChanged = "connection".equals(arg) && !value.equals(watchConnection());
                    var edit = state.edit().putString("status_" + arg, value)
                        .putLong("status_time_" + arg, System.currentTimeMillis());
                    if ("connection".equals(arg)) {
                        String name = extras.getString("name", "").strip();
                        if ("connected".equals(value) && !name.isEmpty() && name.length() <= 256) {
                            edit.putString("watch_connection_name", name);
                        } else {
                            edit.remove("watch_connection_name");
                        }
                    }
                    edit.apply();
                    if (linkChanged) notifyAt(WATCH_STATE_EVENT);
                }
                case "health_connection" -> {
                    require(Config.XIAOMI_HEALTH.equals(caller) && Config.trustedForSync(info, Config.XIAOMI_HEALTH));
                    String status = watchConnection();
                    Bundle result = new Bundle();
                    result.putString("label", watchConnectionLabel(status));
                    result.putBoolean("connected", "connected".equals(status));
                    return result;
                }
                case "request_dnd_setup" -> {
                    require(own);
                    if (!state.getBoolean("allow_watch_dnd", false)) return null;
                    dndRecoveryDeadline = 0;
                    dndSetupDeadline = SystemClock.elapsedRealtime() + 15_000;
                    notifyAt(PHONE_EVENT);
                }
                case "request_dnd_recovery" -> {
                    require(own);
                    long now = SystemClock.elapsedRealtime();
                    if (!canReceiveDnd() || dndSetupDeadline > now || dndRecoveryDeadline > now) return null;
                    dndRecoveryDeadline = now + DndRecovery.REQUEST_MS;
                    dndRecoveryClaimed = false;
                    state.edit().putString("status_dnd_recovery", "requested")
                        .putLong("status_time_dnd_recovery", System.currentTimeMillis()).apply();
                    notifyAt(DND_RECOVERY_EVENT);
                }
                case "take_dnd_recovery" -> {
                    require(plugin && WatchPlugins.WATCH7.equals(caller));
                    if (arg != null && !"periodic".equals(arg)) return null;
                    return takeDndRecovery(arg != null);
                }
                case "get_dnd" -> {
                    require(plugin);
                    if ("verify".equals(arg)) return PhoneDnd.currentFilter(context);
                    Bundle result = PhoneDnd.read(context);
                    if (WatchPlugins.WATCH7.equals(caller) && dndSetupDeadline != 0) {
                        if (dndSetupDeadline > SystemClock.elapsedRealtime() && state.getBoolean("allow_watch_dnd", false)) {
                            result.putBoolean("setup_requested", true);
                        }
                        dndSetupDeadline = 0;
                    }
                    return result;
                }
                case "todo_register" -> {
                    require(notes);
                    String watchPackage = state.getString("active_watch_package", null);
                    if (!WatchPlugins.isManager(watchPackage)) watchPackage = WatchPlugins.active(context, null);
                    PackageInfo watch = watchPackage == null ? null : Config.info(context, watchPackage);
                    int watchUid = watchPackage != null && Config.trustedForSync(watch, watchPackage)
                        && watch.applicationInfo != null ? watch.applicationInfo.uid : -1;
                    IBinder endpoint = extras == null || watchUid < 0 ? null : extras.getBinder("notes");
                    if (!java.util.Objects.equals(todoEndpoint, endpoint)) {
                        todoEndpoint = endpoint;
                        todoPluginReadyAt = 0;
                        notifyAt(TODO_EVENT);
                    }
                    Bundle result = new Bundle();
                    result.putInt("uid", watchUid);
                    return result;
                }
                case "todo_endpoint" -> {
                    require(plugin);
                    Bundle result = new Bundle();
                    if (todoEndpoint != null && todoEndpoint.isBinderAlive()) result.putBinder("notes", todoEndpoint);
                    return result;
                }
                case "todo_changed" -> {
                    require(notes);
                    notifyAt(TODO_EVENT);
                }
                case "todo_plugin_ready" -> {
                    require(plugin);
                    todoPluginReadyAt = extras != null && extras.getBoolean("ready") ? SystemClock.elapsedRealtime() : 0;
                }
                case "todo_ready" -> {
                    require(own || plugin);
                    Bundle result = new Bundle();
                    result.putBoolean("ready", todoPluginReadyAt > 0
                        && SystemClock.elapsedRealtime() - todoPluginReadyAt <= 120_000L
                        && todoEndpoint != null && todoEndpoint.isBinderAlive());
                    return result;
                }
                case "recording_enqueue" -> {
                    require(plugin);
                    if (recordings.enqueue(arg, extras)) notifyAt(RECORDING_EVENT);
                }
                case "recording_pending" -> {
                    require(recorder);
                    return recordings.pending();
                }
                case "recording_ack" -> {
                    require(recorder);
                    recordings.acknowledge(arg, extras);
                }
                case "dnd_request" -> {
                    require(plugin);
                    Bundle result = new Bundle();
                    result.putBoolean("accepted", extras != null && PhoneDnd.fromWatch(context, extras));
                    return result;
                }
                case "watch_battery" -> {
                    require(plugin);
                    if (extras == null) return Bundle.EMPTY;
                    boolean connected = extras.getBoolean("connected", false);
                    int level = extras.getInt("level", -1);
                    long updatedAt = extras.getLong("updated_at", System.currentTimeMillis());
                    var edit = state.edit()
                        .putBoolean("watch_battery_connected", connected)
                        .putLong("watch_battery_time", updatedAt);
                    if (connected && level >= 0 && level <= 100) {
                        edit.putInt("watch_battery_level", level);
                    } else if (!connected) {
                        edit.putInt("watch_battery_level", -1);
                    }
                    String name = extras.getString("name");
                    if (name != null && !name.isBlank()) {
                        edit.putString("watch_battery_name", name.trim());
                    }
                    edit.apply();
                    notifyAt(WATCH_STATE_EVENT);
                }
                case "get_watch_battery" -> {
                    require(own || xiaomiHealth);
                    String name = state.getString("watch_battery_name", "");
                    if (xiaomiHealth && WatchDeviceImage.REQUEST.equals(arg)) {
                        WatchDeviceImage.ensureReadable(context, name, pid, uid);
                    }
                    Bundle result = new Bundle();
                    String link = watchConnection();
                    result.putString("link_state", link);
                    result.putBoolean("connected", batteryConnected(link));
                    result.putInt("level", state.getInt("watch_battery_level", -1));
                    result.putString("name", name);
                    result.putLong("updated_at", state.getLong("watch_battery_time", 0L));
                    return result;
                }
                case "buds_state" -> {
                    require(xiaomiBluetooth);
                    String payload = bounded(extras, "value");
                    long now = System.currentTimeMillis();
                    var edit = state.edit()
                        .putString("buds_state", payload)
                        .putLong("buds_time", now);
                    String status = extras == null ? null : extras.getString("status");
                    if (status != null && status.length() <= 256) {
                        edit.putString("status_buds", status).putLong("status_time_buds", now);
                    }
                    edit.apply();
                    notifyAt(BUDS_EVENT);
                }
                case "buds_get_state" -> {
                    require(plugin || own);
                    Bundle result = new Bundle();
                    result.putString("value", state.getString("buds_state", "[]"));
                    result.putLong("time", state.getLong("buds_time", 0L));
                    return result;
                }
                case "buds_command" -> {
                    require(plugin);
                    if (extras == null) return Bundle.EMPTY;
                    long now = SystemClock.elapsedRealtime();
                    synchronized (budsCommands) {
                        budsCommands.removeIf(entry -> now - entry.getLong("time") >= 15_000L);
                        while (budsCommands.size() >= 16) budsCommands.pollFirst();
                        Bundle copy = new Bundle(extras);
                        copy.putLong("time", now);
                        budsCommands.addLast(copy);
                    }
                    notifyAt(BUDS_COMMAND_EVENT);
                }
                case "buds_refresh" -> {
                    require(plugin || own);
                    long now = SystemClock.elapsedRealtime();
                    synchronized (budsCommands) {
                        budsCommands.removeIf(entry -> now - entry.getLong("time") >= 15_000L);
                        boolean hasRefresh = false;
                        for (Bundle entry : budsCommands) {
                            if ("refresh".equals(entry.getString("kind"))) {
                                hasRefresh = true;
                                break;
                            }
                        }
                        if (!hasRefresh) {
                            Bundle refreshCmd = new Bundle();
                            refreshCmd.putString("kind", "refresh");
                            refreshCmd.putLong("time", now);
                            budsCommands.addLast(refreshCmd);
                        }
                    }
                    notifyAt(BUDS_COMMAND_EVENT);
                }
                case "buds_take_command" -> {
                    require(xiaomiBluetooth);
                    long now = SystemClock.elapsedRealtime();
                    synchronized (budsCommands) {
                        budsCommands.removeIf(entry -> now - entry.getLong("time") >= 15_000L);
                        Bundle next = budsCommands.pollFirst();
                        return next == null ? Bundle.EMPTY : next;
                    }
                }
                case "watch_find_command" -> {
                    require(xiaomiHealth);
                    if (extras == null) return Bundle.EMPTY;
                    long now = SystemClock.elapsedRealtime();
                    watchFindCommands.removeIf(entry -> now - entry.getLong("time") >= WatchFindBridge.REPLY_TIMEOUT_MS);
                    while (watchFindCommands.size() >= 16) watchFindCommands.pollFirst();
                    String id = Long.toString(++nextWatchFindId);
                    Bundle cmd = new Bundle();
                    cmd.putString("id", id);
                    cmd.putBoolean("start", extras.getBoolean("start", true));
                    cmd.putLong("time", now);
                    watchFindCommands.addLast(cmd);
                    notifyAt(WATCH_FIND_EVENT);
                    Bundle result = new Bundle();
                    result.putString("id", id);
                    return result;
                }
                case "watch_find_take" -> {
                    require(plugin);
                    long now = SystemClock.elapsedRealtime();
                    watchFindCommands.removeIf(entry -> now - entry.getLong("time") >= WatchFindBridge.REPLY_TIMEOUT_MS);
                    Bundle next = watchFindCommands.pollFirst();
                    return next == null ? Bundle.EMPTY : new Bundle(next);
                }
                case "watch_find_result" -> {
                    require(plugin);
                    if (arg == null || arg.length() > 40 || extras == null) return Bundle.EMPTY;
                    watchFindResults.put(arg, new Bundle(extras));
                    notifyAt(WATCH_FIND_EVENT);
                    return Bundle.EMPTY;
                }
                case "watch_find_poll" -> {
                    require(xiaomiHealth);
                    if (arg == null) return Bundle.EMPTY;
                    Bundle result = watchFindResults.remove(arg);
                    return result == null ? Bundle.EMPTY : result;
                }
                case "refresh" -> {
                    require(own);
                    notifyAt(COMMAND_EVENT);
                    notifyAt(PHONE_EVENT);
                    notifyAt(TODO_EVENT);
                    notifyAt(BUDS_COMMAND_EVENT);
                }
                default -> throw new IllegalArgumentException("Unknown bridge call");
            }
            return Bundle.EMPTY;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private String watchConnection() {
        return WatchLink.freshState(state.getString("status_connection", null),
            state.getLong("status_time_connection", 0L), System.currentTimeMillis());
    }

    String watchConnectionLabel(String status) {
        if ("disconnected".equals(status)) return context.getString(R.string.xiaomi_badge_disconnected);
        if (!"connected".equals(status)) return context.getString(R.string.xiaomi_badge_unavailable);
        String label = context.getString(R.string.xiaomi_badge_connected);
        int level = state.getInt("watch_battery_level", -1);
        if (WatchBatteryBridge.isFreshBattery(batteryConnected(status), level,
                state.getLong("watch_battery_time", 0L), System.currentTimeMillis())) {
            return label + " · " + level + "%";
        }
        return label;
    }

    private boolean batteryConnected(String link) {
        // The plugin posts battery updates asynchronously. A disconnect can arrive first.
        return !"disconnected".equals(link) && state.getBoolean("watch_battery_connected", false);
    }

    private boolean canReceiveDnd() {
        return state.getBoolean("allow_watch_dnd", false)
            && context.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
    }

    Bundle takeDndRecovery(boolean automatic) {
        long now = SystemClock.elapsedRealtime();
        if (automatic) {
            if (dndRecoveryDeadline > now || dndSetupDeadline > now || !canReceiveDnd()
                    || !state.getBoolean(Config.DND_RECOVERY, false)
                    || context.getSystemService(PowerManager.class).isPowerSaveMode()
                    || !DndRecovery.batteryReady(batteryConnected(watchConnection()),
                        state.getInt("watch_battery_level", -1), state.getLong("watch_battery_time", 0L),
                        System.currentTimeMillis())) return null;
            dndRecoveryDeadline = now + DndRecovery.REQUEST_MS;
        } else if (dndRecoveryClaimed || now >= dndRecoveryDeadline) {
            return null;
        }
        dndRecoveryClaimed = true;
        if (dndSetupDeadline > now || !canReceiveDnd()) return null;
        Bundle result = new Bundle();
        result.putLong("deadline", dndRecoveryDeadline);
        return result;
    }

    private void rememberClockReceipt(NotificationPolicy.ClockAlert alert, long session) {
        String current = state.getString(alert.eventKey, null);
        if (current == null) return;
        try {
            JSONObject event = new JSONObject(current);
            long posted = event.optLong("mirror_post");
            long now = System.currentTimeMillis();
            String key = event.optString("mirror_key");
            if ("start".equals(event.optString("kind")) && session == event.optLong("session")
                    && NotificationPolicy.clockPostIsFresh(event.optLong("mirror_start"), posted, now)
                    && !key.isBlank() && key.length() <= 512) {
                clockReceipts.put(alert, new NotificationPolicy.ClockReceipt(key, posted, SystemClock.elapsedRealtime()));
            }
        } catch (JSONException invalid) {
            // Leave the stock notification available if the Clock event cannot be correlated.
        }
    }

    private Bundle scaleCall(String method, Bundle extras) {
        boolean own = Binder.getCallingUid() == Process.myUid();
        String caller = getCallingPackage();
        long identity = Binder.clearCallingIdentity();
        try {
            switch (method) {
                case "scale_configure" -> {
                    require(own);
                    var result = new Bundle();
                    result.putBoolean("accepted", scales.configure(extras == null ? 0 : extras.getInt("mask"),
                        extras != null && extras.getBoolean("authorize"), extras != null && extras.getBoolean("revoke")));
                    result.putInt("mask", scales.mask());
                    return result;
                }
                case "scale_status" -> {
                    require(own);
                    return scales.status();
                }
                case "scale_source_options", "scale_source_changed", "scale_source_session", "scale_offer" -> {
                    require(Config.XIAOMI_HEALTH.equals(caller) && Config.trustedForSync(Config.info(context, caller), Config.XIAOMI_HEALTH));
                    String session = extras == null ? null : extras.getString("session");
                    String registry = extras == null ? null : extras.getString("registry");
                    switch (method) {
                        case "scale_source_options" -> { return scales.sourceOptions(session, registry); }
                        case "scale_source_changed" -> scales.sourceChanged();
                        case "scale_source_session" -> scales.updateSession(true, session, registry,
                                extras != null && extras.getBoolean("serviceUnavailable"),
                                extras == null ? null : extras.getString("scaleIssue"),
                                extras != null && extras.getBoolean("s200"));
                        case "scale_offer" -> scales.offer(extras);
                    }
                }
                case "scale_target_open", "scale_target_session", "scale_pending", "scale_validate", "scale_ack" -> {
                    require(Config.SAMSUNG_HEALTH.equals(caller) && Config.trustedForSync(Config.info(context, caller), Config.SAMSUNG_HEALTH));
                    String session = extras == null ? null : extras.getString("session");
                    switch (method) {
                        case "scale_target_open" -> scales.targetOpened();
                        case "scale_target_session" -> scales.updateSession(false, session, null,
                                extras != null && extras.getBoolean("serviceUnavailable"));
                        case "scale_pending" -> { return scales.pending(session); }
                        case "scale_validate" -> {
                            var result = new Bundle();
                            result.putBoolean("valid", scales.valid(extras));
                            return result;
                        }
                        case "scale_ack" -> scales.acknowledge(extras);
                    }
                }
                default -> throw new IllegalArgumentException("Unknown scale bridge call");
            }
            return Bundle.EMPTY;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private Bundle healthCall(String method, Bundle extras) {
        final boolean own = Binder.getCallingUid() == Process.myUid();
        final String caller = getCallingPackage();
        long identity = Binder.clearCallingIdentity();
        try {
            switch (method) {
                case "health_configure" -> {
                    require(own);
                    var result = new Bundle();
                    result.putBoolean("accepted", health.configure(extras == null ? 0 : extras.getInt("mask"),
                        extras != null && extras.getBoolean("authorize"), extras != null && extras.getBoolean("revoke")));
                    result.putInt("mask", health.mask());
                    return result;
                }
                case "health_status" -> { require(own); return health.status(); }
                case "health_source_open", "health_source_request", "health_source_changed", "health_source_session",
                     "health_source_chunk", "health_source_finished" -> {
                    require(Config.SAMSUNG_HEALTH.equals(caller) && Config.trustedForSync(Config.info(context, caller), Config.SAMSUNG_HEALTH));
                    String session = extras == null ? null : extras.getString("session");
                    if ("health_source_open".equals(method)) {
                        health.requestOnOpen(true);
                        return Bundle.EMPTY;
                    }
                    if ("health_source_changed".equals(method)) {
                        health.sourceChanged();
                        return Bundle.EMPTY;
                    }
                    if ("health_source_session".equals(method)) {
                        health.updateSession(true, session);
                        return Bundle.EMPTY;
                    }
                    if ("health_source_request".equals(method)) {
                        return health.sourceRequest(session, extras != null && extras.getBoolean("foreground"));
                    }
                    Bundle result = new Bundle();
                    result.putBoolean("accepted", "health_source_chunk".equals(method)
                        ? health.sourceChunk(extras) : health.sourceFinished(extras));
                    return result;
                }
                default -> {
                    require(Config.XIAOMI_HEALTH.equals(caller)
                        && Config.trustedForSync(Config.info(context, caller), Config.XIAOMI_HEALTH));
                    String session = extras == null ? null : extras.getString("session");
                    switch (method) {
                        case "health_target_open" -> {
                            health.requestOnOpen(false);
                            notifyAt(HEALTH_TARGET_EVENT);
                        }
                        case "health_target_session" -> health.updateSession(false, session);
                        case "health_pending" -> { return health.pending(session); }
                        case "health_validate" -> {
                            Bundle result = new Bundle();
                            result.putBoolean("valid", health.validate(extras));
                            return result;
                        }
                        case "health_ack" -> health.acknowledge(extras);
                        default -> throw new IllegalArgumentException("Unknown health bridge call");
                    }
                }
            }
            return Bundle.EMPTY;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private Bundle weatherSnapshot() {
        String caller = getCallingPackage();
        require(WatchPlugins.isManager(caller));
        long identity = Binder.clearCallingIdentity();
        try {
            require(Config.trustedForSync(Config.info(context, caller), caller));
            if (!state.getBoolean(WeatherBridge.ALLOW_SYNC, false)
                    || !Config.trustedForSync(Config.info(context, Config.WEATHER_APP), Config.WEATHER_APP)) return Bundle.EMPTY;
            Bundle snapshot = XiaomiWeather.request(context);
            return state.getBoolean(WeatherBridge.ALLOW_SYNC, false) ? snapshot : Bundle.EMPTY;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private void notifyAt(Uri uri) {
        context.getContentResolver().notifyChange(uri, null, 0);
    }

    private static String bounded(Bundle extras, String key) {
        String value = extras == null ? null : extras.getString(key);
        if (value == null || value.length() > MAX_PAYLOAD) throw new IllegalArgumentException("Invalid bridge value");
        return value;
    }

    private static void require(boolean allowed) {
        if (!allowed) throw new SecurityException("Caller outside Watch Sync scope");
    }

    static Bundle call(Context context, String method, String arg, Bundle extras) {
        return context.getContentResolver().call(URI, method, arg, extras);
    }

    static Bundle value(String value) {
        Bundle bundle = new Bundle();
        bundle.putString("value", value);
        return bundle;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String sort) { return null; }
    @Override public String getType(Uri uri) {
        return WatchDeviceImage.supports(uri) ? "image/png" : null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || !WatchDeviceImage.supports(uri)) throw new FileNotFoundException();
        String caller = getCallingPackage();
        require(Config.XIAOMI_HEALTH.equals(caller));
        long identity = Binder.clearCallingIdentity();
        try {
            require(Config.trustedForSync(Config.info(context, caller), caller));
            return openPipeHelper(uri, "image/png", null, context,
                (output, source, type, options, app) -> WatchDeviceImage.write(app, source, output));
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
}
