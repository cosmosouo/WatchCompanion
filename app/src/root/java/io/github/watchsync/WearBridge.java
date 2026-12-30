package io.github.watchsync;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class WearBridge {
    static final int WAKE_ID = 1_600_000_001;
    static final String GMS = "com.google.android.gms.wearable.";
    static final String DND_PATH = "/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now";
    static final String DND_SYNC_PATH = "/w_module_sec_watch_setting/phone/dnd/sync_do_not_disturb/enabled";
    private static final String ALARM_ITEM = "/c_alarm/item/";
    private static final String DELETE_ALARM_ITEM = "/c_alarm/del_item";
    private static final String CLOCK_INFO = "/c_alarm/clockpackage_info";
    static final String ALARM_NOTI_MAP = "/c_alarm/noti_map";
    static final String ALARM_CAPABILITY = "/w_alarm/capability";
    private static final String TIMER_CAPABILITY = "/w_timer/capability";
    // The stock watch requires this compatibility level for basic remote alarm operations.
    private static final int ALARM_PROTOCOL_VERSION = 1_211_504_000;
    private static final Class<?>[] NONE = {};
    private final Context context;
    private final ClassLoader loader;
    private final WearWire wire;
    private final SharedPreferences options;
    private final SharedPreferences ledger;
    private final java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final java.util.concurrent.ScheduledExecutorService cameraWorker = Executors.newSingleThreadScheduledExecutor();
    final StockWatchCamera stockCamera;
    final WeatherBridge weather;
    private final Map<Integer, String> sentPayloads = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, String> sentRows = new HashMap<>();
    private final Set<Integer> published;
    private int recoveryCheckpoint;
    private final SharedPreferences.OnSharedPreferenceChangeListener optionListener;
    private volatile boolean advertised;
    private static final String ALARM_STOP = "/c_alarm/stopped";
    private static final String TIMER_STOP = "/c_timer/stopped";
    private final ClockStops clockStops;
    private final DndDelivery dnd = new DndDelivery();
    private final DndRecovery recovery = new DndRecovery();
    private boolean dndReadFailed;
    private long dndRequest;
    private String lastCities;
    private String lastSleepSchedule;
    private String lastAlarmNotiMap;
    private boolean clockObserverRegistered;
    private boolean phoneObserverRegistered;
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final AtomicBoolean reconnectQueued = new AtomicBoolean();
    private volatile boolean dndObserverRegistered;
    private boolean recoveryObserverRegistered;
    private volatile boolean cameraObserverRegistered;
    private long lastCameraLaunch;

    record DndState(int filter, int duration, long end) {
        static boolean known(int filter) {
            return filter >= NotificationManager.INTERRUPTION_FILTER_ALL && filter <= NotificationManager.INTERRUPTION_FILTER_ALARMS;
        }

        static DndState from(int filter, int duration, long end, long now) {
            if (!known(filter)) return null;
            boolean timed = filter != NotificationManager.INTERRUPTION_FILTER_ALL && end > now;
            return new DndState(filter, timed ? duration : 0, timed ? end : 0L);
        }
    }

    WearBridge(Context context, ClassLoader loader, SharedPreferences options) {
        this.wire = WearWire.of(loader);
        this.context = context;
        this.loader = loader;
        this.options = options;
        weather = new WeatherBridge(context, options, this);
        stockCamera = new StockWatchCamera(this, context, options, cameraWorker);
        optionListener = (p, key) -> {
            if (Config.DND_RECOVERY.equals(key)) {
                runBackground(() -> {
                    if (!on(Config.DND_RECOVERY) && recovery.automaticPending()) cancelDndRecovery();
                });
            } else if (Config.SyncCategory.CAMERA.key.equals(key) || Config.categoryOf(key) == Config.SyncCategory.CAMERA) {
                stockCamera.refreshAdvertisement();
            }
            else if (Config.WEATHER.equals(key) || Config.SyncCategory.SYSTEM_APPS.key.equals(key)) {
                weather.refresh();
                BudsControllerBridge.refreshIfInstalled();
            }
            else if (Config.XIAOMI_BUDS.equals(key)) BudsControllerBridge.refreshIfInstalled();
            else refresh();
        };
        ledger = context.getSharedPreferences("io.github.watchsync.ledger", Context.MODE_PRIVATE);
        int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        String clockJournal = boot >= 0 && ledger.getInt("clock_boot", -1) == boot
            ? ledger.getString("clock_alerts", "") : "";
        clockStops = new ClockStops(clockJournal, value -> saveClockJournal(boot, value));
        published = new HashSet<>();
        for (String id : ledger.getStringSet("published", Set.of())) {
            try {
                int value = Integer.parseInt(id);
                if (AlarmMapping.owns(value) || AlarmIdentity.owns(value) || value == WAKE_ID) published.add(value);
            } catch (NumberFormatException ignored) { }
        }
        advertised = ledger.getBoolean("advertised", false);
        recoveryCheckpoint = ledger.getInt("alarm_recovered_until", -1);
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    private boolean saveClockJournal(int boot, String value) {
        return ledger.edit().putInt("clock_boot", boot).putString("clock_alerts", value).commit();
    }

    void start() {
        ensureObserversRegistered();
        options.registerOnSharedPreferenceChangeListener(optionListener);
        worker.execute(() -> {
            wire.bind(context);
            WatchModule.safely("init notification settings", this::ensureNotificationSettingsInitialized);
            Log.i("WatchSync", "wear wire: " + wire.describe() + " ready=" + wire.ready());
            WatchModule.safely("initial watch reconcile", () -> reconcileSafely("start"));
        });
        // New Watch connections may come while neither phone application UI is open.
        worker.scheduleWithFixedDelay(() -> WatchModule.safely("watch reconcile", () -> reconcileSafely("periodic")),
            40, 40, TimeUnit.SECONDS);
    }

    private void ensureObserversRegistered() {
        if (!dndObserverRegistered) {
            try {
                context.getContentResolver().registerContentObserver(Settings.Global.getUriFor("zen_mode"), false,
                    ClockBridge.observe(() -> runBackground(() -> sendDnd("change", null, null, null))));
                dndObserverRegistered = true;
            } catch (RuntimeException failure) {
                DiagnosticLog.syncError(DiagnosticLog.DND, "observe_failed", failure);
            }
        }
        if (!recoveryObserverRegistered && WatchPlugins.WATCH7.equals(context.getPackageName())) {
            try {
                context.getContentResolver().registerContentObserver(SyncProvider.DND_RECOVERY_EVENT, false,
                    ClockBridge.observe(() -> runBackground(() -> requestDndRecovery(false))));
                recoveryObserverRegistered = true;
            } catch (RuntimeException failure) {
                DiagnosticLog.syncError(DiagnosticLog.DND, "recovery_observe_failed", failure);
            }
        }
        if (!clockObserverRegistered) {
            try {
                context.getContentResolver().registerContentObserver(SyncProvider.CLOCK_EVENT, false, ClockBridge.observe(this::refresh));
                clockObserverRegistered = true;
            } catch (RuntimeException unavailable) {
                Log.w("WatchSync", "Clock observer unavailable", unavailable);
            }
        }
        if (!phoneObserverRegistered) {
            try {
                context.getContentResolver().registerContentObserver(SyncProvider.PHONE_EVENT, false, ClockBridge.observe(() -> {
                    stockCamera.refreshAdvertisement();
                    weather.refresh();
                    refresh();
                }));
                phoneObserverRegistered = true;
            } catch (RuntimeException e) {
                Log.w("WatchSync", "Module observer unavailable", e);
            }
        }
        if (!cameraObserverRegistered) {
            WatchModule.safely("stock Watch7 camera observer", () -> {
                stockCamera.attach();
                cameraObserverRegistered = true;
            });
        }
    }

    void refresh() {
        if (!refreshQueued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            refreshQueued.set(false);
            WatchModule.safely("watch refresh", () -> reconcileSafely("refresh"));
        });
    }

    void runBackground(WatchModule.Checked action) {
        worker.execute(() -> WatchModule.safely("watch background task", action));
    }

    void onConnectionChanged() {
        if (!reconnectQueued.compareAndSet(false, true)) return;
        worker.schedule(() -> {
            reconnectQueued.set(false);
            weather.connectionChanged();
            ensureObserversRegistered();
            wire.bind(context);
            resetDnd();
            sentRows.clear();
            lastAlarmNotiMap = null;
            WatchModule.safely("init notification settings", this::ensureNotificationSettingsInitialized);
            WatchModule.safely("watch reconnect reconcile", () -> reconcileSafely("reconnect"));
            MessagesBridge.triggerRefresh();
        }, 2, TimeUnit.SECONDS);
        stockCamera.refreshAfterConnection();
    }

    private boolean on(String key) { return Config.enabled(options, key, false); }

    boolean sleepSyncOn() { return Config.sleepSyncEnabled(options); }

    static boolean shouldForwardClockAlert(boolean pendingStop, boolean watchCapable) {
        return !pendingStop && watchCapable;
    }

    static boolean shouldBlockBedtimeSyncDisable(boolean sleepSyncOn, boolean requestedEnabled) {
        return sleepSyncOn && !requestedEnabled;
    }

    private void reconcileSafely(String source) {
        ensureObserversRegistered();
        Set<String> connected = reportConnection();
        if (!clockStops.isEmpty()) WatchModule.safely("retry native Clock alerts", this::flushClockStops);
        WatchModule.safely("native DND sync", () -> sendDnd(source, connected, null, null));
        Bundle state;
        try {
            state = SyncProvider.call(context, "get_clock", null, null);
        } catch (Exception e) {
            Log.w("WatchSync", "Unable to read the latest Clock data", e);
            status("watch", "transport_failed");
            return;
        }
        if (state == null) return;
        WatchModule.safely("native sleep schedule", () -> pushSleepSchedule(state));
        if (Config.info(context, Config.SAMSUNG_CLOCK) != null) return;
        boolean alarmSync = on(Config.ALARMS);
        boolean wakeSync = on(Config.BEDTIME);
        try {
            reconcileAlarmRecords(state, alarmSync, wakeSync);
        } catch (Exception e) {
            Log.w("WatchSync", "Native alarm transport unavailable", e);
            DiagnosticLog.syncError(DiagnosticLog.ALARM, "reconcile_failed", e);
            status("watch", "transport_failed");
        }
        WatchModule.safely("native alarm alerts", () -> forwardRing(state, alarmSync, wakeSync));
        WatchModule.safely("native timer alerts", () -> forwardTimer(state));
        WatchModule.safely("native world clock", () -> pushWorldClock(state));
    }

    private Set<String> reportConnection() {
        Set<String> connected = null;
        try {
            connected = nodes();
            if (connected.isEmpty()) {
                status("connection", "disconnected");
                WatchModule.safely("clear disconnected watch battery",
                    () -> WatchBatteryBridge.pollStoredBattery(context, false));
                return connected;
            }
            stockCamera.ensureAdvertised();
            WatchModule.safely("poll stored watch battery",
                () -> WatchBatteryBridge.pollStoredBattery(context, true));
            Set<String> clockPeers = capabilityNodes(ALARM_CAPABILITY);
            if (java.util.Collections.disjoint(connected, clockPeers)) {
                clockPeers = capabilityNodes(TIMER_CAPABILITY);
            }
            status("connection", WatchLink.transportState(connected, clockPeers));
        } catch (Exception e) {
            status("connection", "unavailable");
        }
        return connected;
    }

    private void reconcileAlarmRecords(Bundle state, boolean alarms, boolean wake) throws Exception {
        boolean freshAlarm = usable(state, "a") && state.getBoolean("alarm_identity");
        boolean freshWake = usable(state, "b");
        var wanted = new HashMap<Integer, JSONObject>();
        if (alarms && freshAlarm) collect(wanted, state.getString("a"), false);
        if (wake && freshWake) collect(wanted, state.getString("b"), true);
        boolean canAdvertise = (alarms && freshAlarm) || (wake && freshWake);
        if (canAdvertise && !advertised) {
            advertise(true);
        }
        if (canAdvertise) {
            WatchModule.safely("publish alarm notification map", this::publishAlarmNotificationMap);
        }
        if (alarms && freshAlarm) {
            int checkpoint = AlarmIdentity.recoverRetired(recoveryCheckpoint, state.getInt("alarm_next", -1),
                wanted.keySet(), published);
            if (checkpoint != recoveryCheckpoint) {
                recoveryCheckpoint = checkpoint;
                saveLedger();
            }
        }
        if (canAdvertise) {
            for (var entry : wanted.entrySet()) {
                int id = entry.getKey();
                String row = entry.getValue().toString();
                if (!row.equals(sentRows.get(id))) {
                    String payload = alarmJson(entry.getValue(), false).toString();
                    var item = dataItem(ALARM_ITEM + id);
                    putString(item, "alarmItem", payload);
                    // Journal before sending. If put succeeds and the process dies, cleanup can retry.
                    if (published.add(id)) saveLedger();
                    putConfirmed(item);
                    sentPayloads.put(id, payload);
                    sentRows.put(id, row);
                    DiagnosticLog.alarm("published", id == WAKE_ID ? "wake" : "regular");
                }
            }
        }
        boolean pendingRemoval = false;
        Set<String> connected = null;
        for (int id : Set.copyOf(published)) {
            boolean authoritative = id == WAKE_ID ? !wake || freshWake : !alarms || freshAlarm;
            if (!authoritative || wanted.containsKey(id)) continue;
            sentPayloads.remove(id);
            sentRows.remove(id);
            try {
                if (connected == null) connected = nodes();
                if (!retireAlarm(id, connected)) {
                    pendingRemoval = true;
                    break;
                }
                published.remove(id);
                saveLedger();
            } catch (Exception error) {
                pendingRemoval = true;
                DiagnosticLog.syncError(DiagnosticLog.ALARM, "remove_pending", error);
                break;
            }
        }
        if (!alarms && !wake && advertised) advertise(false);
        if (pendingRemoval) {
            status("watch", "alarm_removal_pending");
        } else if (canAdvertise) {
            status("watch", "alarm_queued:" + wanted.size());
        }
    }

    private boolean retireAlarm(int id, Set<String> peers) throws Exception {
        if (peers.isEmpty()) return false;
        Object deleted = wire.delete(ownedItemUri(ALARM_ITEM + id));
        if (!(deleted instanceof Number count) || count.intValue() < 0) {
            throw new IllegalStateException("Alarm deletion unavailable");
        }
        byte[] payload = Integer.toString(id).getBytes(StandardCharsets.UTF_8);
        for (String peer : peers) {
            if (wire.send(peer, DELETE_ALARM_ITEM, payload) == null) return false;
        }
        DiagnosticLog.alarm("removal_sent", count.intValue() == 0 ? "watch_cleanup" : "phone_and_watch");
        return true;
    }

    static String buildAlarmNotificationMapPayload(Set<String> connectedNodes) throws Exception {
        JSONObject map = new JSONObject();
        if (connectedNodes != null) {
            for (String nodeId : connectedNodes) {
                if (nodeId != null && !nodeId.isBlank()) {
                    map.put(nodeId, true);
                }
            }
        }
        return new JSONObject().put("noti_map", map).toString();
    }

    private void publishAlarmNotificationMap() throws Exception {
        Set<String> connected = nodes();
        if (connected.isEmpty()) return;
        String payload = buildAlarmNotificationMapPayload(connected);
        if (payload.equals(lastAlarmNotiMap)) return;
        var item = dataItem(ALARM_NOTI_MAP);
        putString(item, "noti_data", payload);
        put(item);
        lastAlarmNotiMap = payload;
    }

    private void ensureNotificationSettingsInitialized() {
        for (String suffix : new String[]{
                "alarm.model.AlarmNotificationSettings",
                "timer.model.TimerNotificationSettings"}) {
            try {
                Object settings = notificationSettings(suffix);
                Reflect.invoke(settings, "init", NONE);
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean usable(Bundle state, String key) {
        return state.getString(key) != null && state.getLong(key + "_time") > 0;
    }

    private static void collect(Map<Integer, JSONObject> out, String text, boolean wake) throws Exception {
        JSONArray rows = new JSONArray(text);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            int id = row.getInt("id");
            if (wake ? id == WAKE_ID : AlarmIdentity.owns(id)) out.put(id, row);
        }
    }

    static JSONObject alarmJson(JSONObject row, boolean ringing) throws Exception {
        int time = row.getInt("hour") * 100 + row.getInt("minute");
        long alert = row.getLong("alert");
        int snoozeMinutes = row.optInt("snooze_minutes", 10);
        if (snoozeMinutes < 1 || snoozeMinutes > 60) snoozeMinutes = 10;
        return new JSONObject().put("id", row.getInt("id")).put("alarmName", row.getString("label"))
            .put("alarmTime", time).put("bedAlarmTime", -1).put("active", row.getBoolean("enabled") ? 1 : 0)
            .put("snz", 1).put("alertTime", alert).put("snzDuration", 1000 + snoozeMinutes)
            .put("snzRepeat", 3).put("snzCount", ringing ? 1 : 0).put("alarmSoundType", 2)
            .put("dailyBr", 0).put("rep", AlarmMapping.samsungRepeat(row.getInt("days")))
            .put("order", 0).put("currentTime", System.currentTimeMillis()).put("group_id", 0);
    }

    static boolean ownsRingingAlarm(int id, boolean alarms, boolean wake) {
        return (wake && id == WAKE_ID) || (alarms && AlarmIdentity.owns(id));
    }

    static int extractAlarmActionId(String data) {
        if (data == null) return -1;
        String trimmed = data.trim();
        if (trimmed.isEmpty()) return -1;
        try {
            if (trimmed.startsWith("{")) {
                int parsed = new JSONObject(trimmed).optInt("id", -1);
                return parsed > 0 ? parsed : -1;
            }
            int parsed = Integer.parseInt(trimmed);
            return parsed > 0 ? parsed : -1;
        } catch (NumberFormatException | JSONException ignored) {
            return -1;
        }
    }

    static JSONObject buildAlarmAlertCommand(String operation, String data, String node,
                                             ClockStops.Delivery delivery, long now,
                                             boolean alarmsEnabled, boolean wakeEnabled) throws Exception {
        if (!alarmsEnabled && !wakeEnabled) return null;
        JSONObject command = new JSONObject().put("op", operation);
        if (delivery != null && delivery.acceptsAlarmAction(node, now)) {
            int id = delivery.alarmId();
            if (!ownsRingingAlarm(id, alarmsEnabled, wakeEnabled)) return null;
            command.put("id", id).put("session", delivery.session());
            return command;
        }
        int parsedId = extractAlarmActionId(data);
        if (parsedId > 0 && !ownsRingingAlarm(parsedId, alarmsEnabled, wakeEnabled)) return null;
        command.put("id", parsedId).put("session", 0L);
        return command;
    }

    boolean shouldAdvertise() {
        return advertised && (on(Config.ALARMS) || on(Config.BEDTIME));
    }

    void overrideAdvertisedItem(Object item) throws Exception {
        populateClockInfo(item, true);
    }

    private void populateClockInfo(Object item, boolean installed) throws Exception {
        int version = installed ? ALARM_PROTOCOL_VERSION : 0;
        putBoolean(item, "install", installed);
        putInt(item, "v", version);
        putLong(item, "long_v", version);
        putLong(item, "last_sync_t", System.currentTimeMillis());
        putLong(item, "water_p_cap", 2L);
    }

    private void advertise(boolean installed) throws Exception {
        var item = dataItem(CLOCK_INFO);
        populateClockInfo(item, installed);
        put(item);
        if (!installed) {
            WatchModule.safely("delete alarm notification map", () -> deleteOwnedItem(ALARM_NOTI_MAP));
            lastAlarmNotiMap = null;
        }
        advertised = installed;
        saveLedger();
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    private void saveLedger() {
        Set<String> ids = new HashSet<>();
        for (int id : published) ids.add(Integer.toString(id));
        ledger.edit().putStringSet("published", ids).putBoolean("advertised", advertised)
            .putInt("alarm_recovered_until", recoveryCheckpoint).commit();
    }

    private void forwardRing(Bundle state, boolean alarms, boolean wake) throws Exception {
        long stamp = state.getLong("ring_time");
        if ((!alarms && !wake) || !on(Config.RING)) {
            stopAlarmAlert();
            return;
        }
        if (stamp <= 0) return;
        JSONObject event = new JSONObject(state.getString("ring"));
        int id = event.getInt("id");
        long session = event.optLong("session");
        if (session <= 0) return;
        ClockStops.Delivery current = clockStops.delivery(ALARM_STOP);
        if (!"start".equals(event.getString("kind"))) {
            if (current != null && (session > current.session()
                    || (session == current.session() && current.alarmId() == id))) stopAlarmAlert();
            return;
        }
        if (current != null && session < current.session()) return;
        if (current != null && session > current.session()) stopAlarmAlert();
        long issued = event.optLong("issued", stamp);
        if (!recent(issued, NotificationPolicy.CLOCK_ALERT_MAX_AGE_MS)) return;
        if (!ownsRingingAlarm(id, alarms, wake)) return;
        JSONObject row = event.optJSONObject("row");
        JSONObject alarmPayload;
        if (row != null) {
            alarmPayload = alarmJson(row, true);
        } else {
            String saved = sentPayloads.get(id);
            if (saved == null) return;
            alarmPayload = new JSONObject(saved).put("snzCount", 1);
        }
        NotificationPolicy.ClockAlert alert = id == WAKE_ID
            ? NotificationPolicy.ClockAlert.WAKE : NotificationPolicy.ClockAlert.RING;
        flushClockStops();
        Set<String> connected = nodes();
        Set<String> capable = capabilityNodes(ALARM_CAPABILITY);
        for (String node : connected) {
            if (!capable.contains(node) || clockStops.blocks(node, ALARM_STOP, session, id)) continue;
            boolean wearing = watchWearingState("alarm.model.AlarmNotificationSettings", node);
            String payload = new JSONObject().put("alarmItem", alarmPayload)
                .put("wearingState", wearing).toString();
            if (clockStops.recordRecipient(ALARM_STOP, session, issued, id, node)) {
                WatchModule.safely("send native alarm alert", () -> {
                    sendTo(node, "/c_alarm/started", payload);
                    if (wearing && connected.size() == 1) {
                        markClockAlertSubmitted(alert, event, session);
                    }
                });
            }
        }
    }

    private void stopAlarmAlert() throws Exception {
        ClockStops.Delivery current = clockStops.delivery(ALARM_STOP);
        if (current == null) return;
        String payload = new JSONObject().put("msgId", "alarm-alert-ind").put("id", current.alarmId()).toString();
        if (clockStops.stop(ALARM_STOP, payload, SystemClock.elapsedRealtime())) flushClockStops();
    }

    private void forwardTimer(Bundle state) throws Exception {
        long stamp = state.getLong("timer_time");
        if (!on(Config.TIMERS)) {
            stopTimerAlert();
            return;
        }
        if (stamp <= 0) return;
        JSONObject event = new JSONObject(state.getString("timer"));
        long session = event.optLong("session");
        if (session <= 0) return;
        ClockStops.Delivery current = clockStops.delivery(TIMER_STOP);
        if (!"start".equals(event.getString("kind"))) {
            if (current != null && session >= current.session()) stopTimerAlert();
            return;
        }
        if (current != null && session < current.session()) return;
        if (current != null && session > current.session()) stopTimerAlert();
        long issued = event.optLong("issued", stamp);
        if (!recent(issued, NotificationPolicy.CLOCK_ALERT_MAX_AGE_MS)) return;
        flushClockStops();
        Set<String> connected = nodes();
        Set<String> capable = capabilityNodes(TIMER_CAPABILITY);
        for (String node : connected) {
            if (!shouldForwardClockAlert(clockStops.pending(node, TIMER_STOP), capable.contains(node))) continue;
            boolean wearing = watchWearingState("timer.model.TimerNotificationSettings", node);
            String payload = new JSONObject().put("inputTimerMillis", event.getLong("duration"))
                .put("onGoingTimerName", event.getString("label")).put("currentTime", issued)
                .put("completedTimers", 1).put("wearingState", wearing).toString();
            if (clockStops.recordRecipient(TIMER_STOP, session, issued, -1, node)) {
                WatchModule.safely("send native timer alert", () -> {
                    sendTo(node, "/c_timer/started", payload);
                    if (wearing && connected.size() == 1) {
                        markClockAlertSubmitted(NotificationPolicy.ClockAlert.TIMER, event, session);
                    }
                });
            }
        }
    }

    private void markClockAlertSubmitted(NotificationPolicy.ClockAlert alert, JSONObject event, long session) {
        if (!event.has("mirror_key")) return;
        Bundle submission = new Bundle();
        submission.putLong("session", session);
        SyncProvider.call(context, "clock_alert_delivered", alert.key, submission);
    }

    private void stopTimerAlert() throws Exception {
        if (clockStops.delivery(TIMER_STOP) != null
                && clockStops.stop(TIMER_STOP, "Timer Stopped case", SystemClock.elapsedRealtime())) flushClockStops();
    }

    private void flushClockStops() throws Exception {
        if (!clockStops.isEmpty()) clockStops.flush(nodes(), SystemClock.elapsedRealtime(), this::sendTo);
    }

    Object notificationSettings(String suffix) throws Exception {
        Class<?> policyType = type("com.samsung.android.companionapps." + suffix);
        Object holder;
        try {
            holder = Reflect.field(policyType, "INSTANCE").get(null);
        } catch (NoSuchFieldException unavailable) {
            holder = Reflect.field(policyType, "Companion").get(null);
        }
        try {
            return Reflect.invoke(holder, "getInstance", NONE);
        } catch (NoSuchMethodException unavailable) {
            if (policyType.isInstance(holder)) return holder;
            throw unavailable;
        }
    }

    String cameraWatchAddress(String node) throws Exception {
        String address = queryBtAddressFromSingleton(
            "com.samsung.android.companionservice.linker.ConnectionCompanionLinker",
            "INSTANCE", "getBTAddressFromNodeId", node);
        if (validBtAddress(address)) return address;
        address = queryBtAddressFromSingleton(
            "com.samsung.android.companionservice.service.WRCompanionServiceInterface",
            "INSTANCE", "getBTAddressFromNodeId", node);
        if (validBtAddress(address)) return address;
        address = queryBtAddressFromNotificationSettings("alarm.model.AlarmNotificationSettings", node);
        if (validBtAddress(address)) return address;
        address = queryBtAddressFromNotificationSettings("timer.model.TimerNotificationSettings", node);
        if (validBtAddress(address)) return address;
        address = queryBtAddressFromConnectionRepository();
        if (validBtAddress(address)) return address;
        address = ShmCompat.lastCapabilityBtAddress();
        return validBtAddress(address) ? address : null;
    }

    private static boolean validBtAddress(String address) {
        return address != null && !address.isBlank() && android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address);
    }

    private String queryBtAddressFromSingleton(String className, String fieldName, String methodName, String node) {
        try {
            Class<?> cls = type(className);
            Object instance = Reflect.field(cls, fieldName).get(null);
            if (instance == null) return null;
            Object value = Reflect.invoke(instance, methodName, new Class<?>[]{String.class}, node);
            return value instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String queryBtAddressFromNotificationSettings(String suffix, String node) {
        try {
            Object settings = notificationSettings(suffix);
            Object value = Reflect.invoke(settings, "getBTAddress", new Class<?>[]{String.class}, node);
            return value instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String queryBtAddressFromConnectionRepository() {
        try {
            Class<?> repo = type("com.samsung.android.waterplugin.maininfo.data.repository.ConnectionRepository");
            Object companion = Reflect.field(repo, "Companion").get(null);
            if (companion == null) return null;
            Object value = Reflect.invoke(companion, "getBtAddress", NONE);
            return value instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }


    private boolean watchWearingState(String settingsSuffix, String node) {
        try {
            Object policy = notificationSettings(settingsSuffix);
            return notificationFlag(policy, "getWatchWearingState", node);
        } catch (Exception unavailable) {
            return true;
        }
    }

    private boolean notificationFlag(Object policy, String method, String node) throws Exception {
        return (Boolean) Reflect.invoke(policy, method, new Class<?>[]{String.class, boolean.class}, node, true);
    }

    private void pushWorldClock(Bundle state) throws Exception {
        if (!on(Config.WORLD)) {
            lastCities = null;
            return;
        }
        String raw = state.getString("w");
        if (raw == null || raw.equals(lastCities)) return;
        if ("[]".equals(raw)) {
            lastCities = raw;
            return;
        }
        var item = dataItem("/c_worldclock");
        putString(item, "msg_id", "mobile_data_update");
        putString(item, "add_list", WorldClockBridge.encode(raw, System.currentTimeMillis()));
        putString(item, "city_list", "");
        put(item);
        lastCities = raw;
    }

    private void pushSleepSchedule(Bundle state) throws Exception {
        if (!sleepSyncOn()) {
            lastSleepSchedule = null;
            return;
        }
        String raw = state.getString("sleep");
        if (raw == null) return;
        boolean clockSync = on(Config.BEDTIME);
        String fingerprint = raw + ":" + clockSync;
        if (fingerprint.equals(lastSleepSchedule)) return;
        JSONObject source = new JSONObject(raw);
        boolean enabled = source.getBoolean("enabled");
        // Only retract a sleep schedule previously sent by this module.
        if (!enabled && !ledger.getBoolean("sleep_published", false)) return;
        var item = dataItem("/w_module_sec_watch_setting/bedtime/schedule_info");
        putString(item, "stringDays", source.optString("days", ""));
        putInt(item, "intStartTime", source.optInt("start", 0));
        putInt(item, "intEndTime", source.optInt("end", 0));
        putBoolean(item, "booleanClockSync", clockSync);
        putBoolean(item, "booleanIsDeleted", !enabled);
        putString(item, "from", "phone");
        putLong(item, "time", System.currentTimeMillis());
        put(item);
        ledger.edit().putBoolean("sleep_published", enabled).apply();
        lastSleepSchedule = fingerprint;
        status("sleep", "sleep_queued");
    }

    private void resetDnd() {
        cancelDndRecovery();
        dnd.reset();
        dndRequest++;
        dndReadFailed = false;
    }

    private void sendDnd(String source, Set<String> known, Boolean requested, DndDelivery.Retry retry) {
        if (retry != null && !dnd.pending(retry)) return;
        if (!on(Config.DND)) {
            resetDnd();
            return;
        }
        Set<String> connected;
        DndState next;
        boolean setup;
        try {
            connected = known == null ? nodes() : known;
            Bundle state = SyncProvider.call(context, "get_dnd", null, null);
            if (state == null) throw new IllegalStateException("Missing DND state");
            next = DndState.from(state.getInt("filter"), state.getInt("duration_minutes"),
                state.getLong("end_at_ms"), System.currentTimeMillis());
            if (next == null) throw new IllegalArgumentException("Unknown DND filter");
            setup = state.getBoolean("setup_requested");
            dndReadFailed = false;
        } catch (Exception error) {
            if (!dndReadFailed) {
                DiagnosticLog.syncError(DiagnosticLog.DND, "phone_read_failed", error);
                status("modes", "dnd_unavailable");
            }
            dndReadFailed = true;
            cancelDndRecovery();
            dnd.reset();
            return;
        }
        boolean enabled = next.filter() != NotificationManager.INTERRUPTION_FILTER_ALL;
        boolean mismatch = requested != null && enabled != requested;
        if (requested != null) {
            DiagnosticLog.dnd(mismatch ? "phone_mismatch" : "phone_verified", "requested=" + requested + " actual=" + enabled);
        }
        if (setup) cancelDndRecovery();
        if (setup && setupDndSync(connected)) return;
        DndDelivery.Action action = dnd.begin(next, connected, mismatch || "setup".equals(source), retry);
        if (action == DndDelivery.Action.SKIP) {
            if ("periodic".equals(source)) requestDndRecovery(true);
            return;
        }
        cancelDndRecovery();
        String detail = "enabled=" + enabled + " timed=" + (next.end() > 0) + " source=" + source
            + " peers=" + connected.size() + " attempt=" + dnd.attempt();
        if (action == DndDelivery.Action.WAIT) {
            DiagnosticLog.dnd("phone_waiting", detail);
            status("modes", "dnd_waiting");
            return;
        }
        long start = SystemClock.elapsedRealtime();
        try {
            publishDnd(next, enabled);
        } catch (Exception error) {
            DndDelivery.Retry later = dnd.failed();
            Throwable cause = error.getCause() == null ? error : error.getCause();
            DiagnosticLog.dnd("phone_publish_failed", detail + " ms=" + (SystemClock.elapsedRealtime() - start)
                + " error=" + cause.getClass().getSimpleName() + " retry_s=" + (later == null ? 0 : later.delaySeconds()));
            status("modes", later == null ? "dnd_failed" : "dnd_retry");
            if (later != null) worker.schedule(() -> WatchModule.safely("retry DND",
                () -> sendDnd("retry", null, null, later)), later.delaySeconds(), TimeUnit.SECONDS);
            return;
        }
        dnd.published();
        DiagnosticLog.dnd("phone_published", detail + " ms=" + (SystemClock.elapsedRealtime() - start));
        status("modes", "dnd_queued");
    }

    private void cancelDndRecovery() {
        if (recovery.cancel(SystemClock.elapsedRealtime())) status("dnd_recovery", "cancelled");
    }

    private void requestDndRecovery(boolean automatic) {
        if (!WatchPlugins.WATCH7.equals(context.getPackageName()) || !on(Config.DND)) return;
        String node = dnd.singlePeer();
        if (automatic && (node == null || !on(Config.DND_RECOVERY) || !recovery.ready(true, SystemClock.elapsedRealtime()))) return;
        Bundle claim = SyncProvider.call(context, "take_dnd_recovery", automatic ? "periodic" : null, null);
        long now = SystemClock.elapsedRealtime();
        if (claim == null || now >= claim.getLong("deadline")) {
            if (automatic) recovery.postpone(now);
            return;
        }
        DndRecovery.Query query = recovery.begin(node, automatic, now);
        if (query == null) {
            if (!automatic) status("dnd_recovery", node == null ? "single_required" : "busy");
            return;
        }
        worker.schedule(() -> {
            if (!recovery.finish(query)) return;
            if (!automatic) DiagnosticLog.dnd("recovery_no_update", "source=manual");
            status("dnd_recovery", "no_update");
        }, DndRecovery.RESPONSE_MS, TimeUnit.MILLISECONDS);
        ForkJoinPool.commonPool().execute(() -> sendDndQuery(query, claim.getLong("deadline")));
    }

    private void sendDndQuery(DndRecovery.Query query, long deadline) {
        String result;
        try {
            if (!recovery.current(query, SystemClock.elapsedRealtime())) return;
            String current = DndRecovery.target(wire.connectedNodes(), wire::nodeId);
            long now = SystemClock.elapsedRealtime();
            if (!query.node().equals(current)) result = "single_required";
            else if (now >= deadline || !on(Config.DND) || query.automatic() && !on(Config.DND_RECOVERY)) result = "cancelled";
            else result = recovery.send(query, now, wire::send) ? "submitted" : "failed";
        } catch (Exception | LinkageError failure) {
            DiagnosticLog.syncError(DiagnosticLog.DND, "recovery_send_failed", failure);
            result = "failed";
        }
        String outcome = result;
        worker.execute(() -> {
            if (!recovery.current(query, SystemClock.elapsedRealtime())) return;
            if (!"submitted".equals(outcome)) recovery.finish(query);
            DiagnosticLog.dnd("recovery_" + outcome, "source=" + (query.automatic() ? "periodic" : "manual"));
            status("dnd_recovery", outcome);
        });
    }

    private void verifyRecoveredDnd(boolean requested) {
        if (!on(Config.DND)) {
            status("dnd_recovery", "cancelled");
            return;
        }
        Bundle state = SyncProvider.call(context, "get_dnd", "verify", null);
        int filter = state == null ? NotificationManager.INTERRUPTION_FILTER_UNKNOWN : state.getInt("filter");
        if (state == null || !state.getBoolean("access") || !DndState.known(filter)) {
            status("dnd_recovery", "unavailable");
            return;
        }
        boolean actual = filter != NotificationManager.INTERRUPTION_FILTER_ALL;
        DiagnosticLog.dnd(requested == actual ? "phone_verified" : "phone_mismatch",
            "requested=" + requested + " actual=" + actual + " source=recovery");
        status("dnd_recovery", requested == actual ? "verified" : "mismatch");
    }

    private void publishDnd(DndState next, boolean enabled) throws Exception {
        var item = dataItem(DND_PATH);
        putString(item, "from", "phone");
        putLong(item, "time", System.currentTimeMillis());
        putBoolean(item, "booleanIsChecked", enabled);
        putInt(item, "intZenAutomaticActive", 0);
        putInt(item, "intZenDuration", next.duration());
        putLong(item, "longZenDurationEndtime", next.end());
        putConfirmed(item);
    }

    private boolean setupDndSync(Set<String> connected) {
        if (connected.size() != 1 || !WatchPlugins.WATCH7.equals(context.getPackageName())) {
            DiagnosticLog.dnd("setup_skipped", "peers=" + connected.size());
            status("dnd_setup", "single_required");
            return false;
        }
        try {
            var item = dataItem(DND_SYNC_PATH);
            putString(item, "from", "phone");
            putLong(item, "time", System.currentTimeMillis());
            putString(item, "key", "booleanIsChecked");
            putBoolean(item, "booleanIsChecked", true);
            putConfirmed(item);
        } catch (Exception error) {
            DiagnosticLog.syncError(DiagnosticLog.DND, "setup_failed", error);
            status("dnd_setup", "failed");
            return false;
        }
        DiagnosticLog.dnd("setup_published", "enabled=true");
        status("dnd_setup", "queued");
        dnd.reset();
        long expected = ++dndRequest;
        worker.schedule(() -> WatchModule.safely("refresh DND after setup", () -> {
            if (expected != dndRequest || !on(Config.DND)) return;
            Set<String> current = nodes();
            if (!current.equals(connected)) return;
            sendDnd("setup", current, null, null);
        }), 3, TimeUnit.SECONDS);
        return true;
    }

    static JSONObject alarmChange(String path, String data) throws JSONException {
        if ("/w_alarm/for_clock".equals(path)) return forwardedAlarmEdit(data);
        boolean delete = "/w_alarm/delete".equals(path);
        if (!delete && !"/w_alarm/update".equals(path)) return null;
        int id = extractAlarmActionId(data);
        if (!AlarmIdentity.owns(id) && !AlarmMapping.owns(id)) return null;
        JSONObject change = new JSONObject().put("id", id);
        if (delete) return change.put("op", "delete");
        JSONObject item = new JSONObject(data);
        Object enabled = item.opt("active");
        int active = enabled instanceof Boolean flag ? (flag ? 1 : 0) : item.optInt("active", -1);
        int time = item.optInt("alarmTime", -1);
        if ((active != 0 && active != 1) || time < 0 || time > 2359 || time % 100 > 59) return null;
        return change.put("op", "update").put("time", time).put("active", active);
    }

    private static JSONObject forwardedAlarmEdit(String data) {
        if (data == null) return null;
        try {
            JSONObject envelope = new JSONObject(data);
            if (!"edit_alarm".equals(envelope.opt("action"))) return null;
            Object extra = envelope.opt("extra");
            if (extra instanceof String encoded) extra = new JSONObject(encoded);
            if (!(extra instanceof JSONObject edit)
                    || !(edit.opt("item_id") instanceof Integer id) || !AlarmIdentity.owns(id)
                    || !(edit.opt("hour") instanceof Integer hour) || hour < 0 || hour > 23
                    || !(edit.opt("minute") instanceof Integer minute) || minute < 0 || minute > 59
                    || !(edit.opt("alarm_activate") instanceof Boolean enabled)
                    || !(edit.opt("is_saved") instanceof Boolean saved)) return null;
            JSONObject change = new JSONObject().put("op", "update").put("id", id)
                .put("active", enabled ? 1 : 0).put("time", hour * 100 + minute);
            if (!saved) change.put("toggle_only", true);
            return change;
        } catch (JSONException invalid) {
            return null;
        }
    }

    private void queueAlarmChange(JSONObject command) throws Exception {
        int id = command.getInt("id");
        Bundle state = SyncProvider.call(context, "get_clock", null, null);
        if (state == null || !usable(state, "a") || !state.getBoolean("alarm_identity")) {
            DiagnosticLog.alarm("change_skipped", "snapshot_unavailable");
            return;
        }
        Map<Integer, JSONObject> current = new HashMap<>();
        collect(current, state.getString("a"), false);
        if (!current.containsKey(id)) {
            if (published.contains(id) || AlarmIdentity.issued(id, state.getInt("alarm_next", -1))) {
                if (published.add(id)) saveLedger();
                refresh();
            }
            DiagnosticLog.alarm("change_skipped", "retired_id");
            return;
        }
        if (!published.contains(id)) {
            DiagnosticLog.alarm("change_skipped", "not_published");
            return;
        }
        if (SyncProvider.call(context, "queue", null, SyncProvider.value(command.toString())) == null) {
            status("watch", "transport_failed");
            DiagnosticLog.alarm("change_skipped", "queue_unavailable");
            return;
        }
        DiagnosticLog.alarm("queued", command.getString("op"));
        sentRows.remove(id);
    }

    boolean handleMessage(Object message, boolean timer) throws Exception {
        String path = (String) Reflect.invoke(message, "getPath", NONE);
        boolean alarmAlertAction = !timer && ("/w_alarm/snooze".equals(path) || "/w_alarm/dismiss".equals(path));
        if (path == null || (timer ? !path.startsWith("/w_timer/") || !on(Config.TIMERS)
                : !path.startsWith("/w_alarm/")
                    || !(alarmAlertAction ? (on(Config.RING) && (on(Config.ALARMS) || on(Config.BEDTIME))) : on(Config.ALARMS)))) {
            return false;
        }
        if (Config.info(context, Config.SAMSUNG_CLOCK) != null) return false;
        String node = (String) Reflect.invoke(message, "getSourceNodeId", NONE);
        byte[] bytes = (byte[]) Reflect.invoke(message, "getData", NONE);
        if (bytes == null || bytes.length > 16_384) return false;
        String data = new String(bytes, StandardCharsets.UTF_8);
        JSONObject command;
        switch (path) {
            case "/w_alarm/update", "/w_alarm/delete", "/w_alarm/for_clock" -> {
                command = alarmChange(path, data);
                if (command == null) return false;
            }
            case "/w_alarm/snooze", "/w_alarm/dismiss" -> {
                command = new JSONObject().put("op", path.endsWith("snooze") ? "alarm_snooze" : "alarm_dismiss");
            }
            case "/w_timer/dismiss", "/w_timer/restart" -> {
                long echoedTime;
                try { echoedTime = new JSONObject(data).optLong("currentTime"); }
                catch (JSONException invalid) { return true; }
                if (echoedTime <= 0) return true;
                command = new JSONObject().put("op", path.endsWith("restart") ? "timer_restart" : "timer_dismiss")
                    .put("time", echoedTime);
            }
            default -> { return false; }
        }
        worker.execute(() -> {
            try {
                if (timer) {
                    if (!on(Config.TIMERS)) return;
                    ClockStops.Delivery delivery = clockStops.delivery(TIMER_STOP);
                    if (delivery == null || !delivery.acceptsTimerAction(node, command.getLong("time"),
                            System.currentTimeMillis())) return;
                    command.put("session", delivery.session());
                } else if (alarmAlertAction) {
                    if (!on(Config.RING)) return;
                    JSONObject resolved = buildAlarmAlertCommand(command.getString("op"), data, node,
                        clockStops.delivery(ALARM_STOP), System.currentTimeMillis(),
                        on(Config.ALARMS), on(Config.BEDTIME));
                    if (resolved == null) return;
                    command.put("id", resolved.getInt("id")).put("session", resolved.getLong("session"));
                } else if (!on(Config.ALARMS)) return;
                if (!nodes().contains(node) || !capabilityNodes(timer ? TIMER_CAPABILITY : ALARM_CAPABILITY).contains(node)) {
                    if (!timer) DiagnosticLog.alarm("change_skipped", "peer_unavailable");
                    return;
                }
                if (!timer && !alarmAlertAction) {
                    queueAlarmChange(command);
                    return;
                }
                if (SyncProvider.call(context, "queue", null,
                        SyncProvider.value(command.toString())) == null) {
                    status("watch", "transport_failed");
                }
            } catch (Exception e) {
                if (!timer) DiagnosticLog.syncError(DiagnosticLog.ALARM, "delivery_failed", e);
                Log.w("WatchSync", "Unable to deliver Watch command", e);
            }
        });
        return true;
    }

    void observeCamera(Object message) throws Exception {
        long issued = SystemClock.elapsedRealtimeNanos();
        String path = (String) Reflect.invoke(message, "getPath", NONE);
        if (!CameraProbe.PATH.equals(path)) return;
        byte[] data = (byte[]) Reflect.invoke(message, "getData", NONE);
        if (data == null || data.length == 0 || data.length > 4096) return;
        String stage;
        try {
            JSONObject request = new JSONObject(new String(data, StandardCharsets.UTF_8));
            String command = request.optString("msgId");
            String mirroringType = null;
            if ("notify-camera-controller-mirroring-type".equals(command)) {
                JSONObject value = request.optJSONObject("value");
                if (value == null) value = new JSONObject(request.optString("value", "{}"));
                mirroringType = value.optString("mirroringType");
            }
            stage = CameraProbe.stage(path, command, mirroringType);
        } catch (JSONException ignored) {
            return;
        }
        if (stage == null) return;
        String source = (String) Reflect.invoke(message, "getSourceNodeId", NONE);
        if (source == null || source.isEmpty()) return;
        cameraWorker.execute(() -> WatchModule.safely("check camera controller peer", () -> {
            boolean diagnose = on(Config.CAMERA_PROBE);
            boolean fresh = CameraProbe.freshShutter(issued, 0, SystemClock.elapsedRealtimeNanos());
            boolean shutter = fresh && "shutter".equals(stage) && on(Config.CAMERA_SHUTTER);
            boolean open = fresh && "open".equals(stage) && on(Config.CAMERA_OPEN);
            if ((!diagnose && !shutter && !open) || !nodes().contains(source)) return;
            if (diagnose) status("camera", stage);
            if ((!shutter && !open) || !hasCameraCapability(source)) return;
            if (open) openXiaomiCamera(issued, 0L);
            if (shutter) {
                var request = new Bundle();
                request.putLong("issued", issued);
                SyncProvider.call(context, "camera_shutter", null, request);
            }
        }));
    }

    static boolean hasBackgroundLaunchAccess(Context context) {
        if (context == null) return false;
        if (!Settings.canDrawOverlays(context)) return false;
        try {
            android.app.AppOpsManager ops = context.getSystemService(android.app.AppOpsManager.class);
            if (ops != null) {
                var checkOp = android.app.AppOpsManager.class.getMethod(
                    "checkOpNoThrow", int.class, int.class, String.class);
                Object mode = checkOp.invoke(ops, 10021, android.os.Process.myUid(), context.getPackageName());
                if (mode instanceof Integer m && m != android.app.AppOpsManager.MODE_ALLOWED) {
                    return false;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return true;
    }

    void openXiaomiCamera(long issued, long previewSession) {
        boolean preview = previewSession > 0L;
        Bundle support = SyncProvider.call(context, "camera_supported", null, null);
        long now = SystemClock.elapsedRealtimeNanos();
        boolean fresh = preview ? issued > 0 && now >= issued && now - issued <= 8_000_000_000L
            : CameraProbe.freshShutter(issued, 0, now);
        boolean allowed = preview ? (on(Config.CAMERA_PREVIEW) || on(Config.CAMERA_OPEN)) : on(Config.CAMERA_OPEN);
        if (!allowed || support == null || !support.getBoolean("available")
                || !fresh || now - lastCameraLaunch < 1_000_000_000L
                || !CameraShutterBridge.canUseCameraNow(context)) return;
        lastCameraLaunch = now;
        if (!hasBackgroundLaunchAccess(context)) {
            Log.w("WatchSync", "Galaxy Watch plugin lacks background camera launch permission");
            status("camera_preview", "bg_launch_denied");
        }
        Intent intent = new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            .setClassName(Config.CAMERA, "com.android.camera.Camera")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        if (context.getPackageManager().resolveActivity(intent, 0) == null) {
            intent = new Intent(Intent.ACTION_MAIN)
                .setClassName(Config.CAMERA, "com.android.camera.Camera")
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        if (preview) intent.putExtra(CameraShutterBridge.EXTRA_WATCH_SESSION, previewSession);
        try {
            context.startActivity(intent);
        } catch (RuntimeException e) {
            Log.w("WatchSync", "Unable to open Xiaomi Camera directly", e);
        }
    }

    private boolean hasCameraCapability(String source) throws Exception {
        return capabilityNodes(CameraProbe.WATCH_CAPABILITY).contains(source);
    }

    Set<String> capabilityNodes(String name) throws Exception {
        Object capability = wire.capability(1, name);
        if (capability == null) return Set.of();
        Set<?> set = readCapabilityNodes(capability);
        if (set == null) {
            return capabilityFallback(name);
        }
        Set<String> ids = new HashSet<>();
        for (Object peer : set) {
            String id = wire.nodeId(peer);
            if (id != null) ids.add(id);
        }
        return ids.isEmpty() ? capabilityFallback(name) : ids;
    }

    static Set<?> readCapabilityNodes(Object capability) {
        if (capability == null) return null;
        for (String accessor : new String[]{"getNodes", "r", "j"}) {
            try {
                Object peers = Reflect.invoke(capability, accessor, NONE);
                if (peers instanceof Set<?> set) return set;
            } catch (ReflectiveOperationException ignored) {
            }
        }
        Set<?> discovered = findZeroArgSetAccessor(capability, capability.getClass());
        if (discovered != null) return discovered;
        for (Class<?> iface : capability.getClass().getInterfaces()) {
            discovered = findZeroArgSetAccessor(capability, iface);
            if (discovered != null) return discovered;
        }
        return null;
    }

    private static Set<?> findZeroArgSetAccessor(Object target, Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getParameterCount() == 0
                        && !java.lang.reflect.Modifier.isStatic(method.getModifiers())
                        && Set.class.isAssignableFrom(method.getReturnType())) {
                    try {
                        method.setAccessible(true);
                        Object peers = method.invoke(target);
                        if (peers instanceof Set<?> set) return set;
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                    }
                }
            }
        }
        return null;
    }

    static boolean shouldFallbackCapability(String name) {
        return ALARM_CAPABILITY.equals(name)
            || TIMER_CAPABILITY.equals(name)
            || CameraProbe.WATCH_CAPABILITY.equals(name);
    }

    // The 2.2.15 plugin moved CapabilityInfo's node accessor; when it cannot be read, trust the
    // connected watch for known stock capabilities instead of silently dropping watch commands.
    private Set<String> capabilityFallback(String name) throws Exception {
        if (!shouldFallbackCapability(name)) return Set.of();
        Set<String> connected = nodes();
        if (!connected.isEmpty()) Log.i("WatchSync", "capability " + name + " unavailable, assuming connected watch");
        return connected;
    }

    void observeCameraGate() {
        cameraWorker.execute(() -> {
            if (on(Config.CAMERA_PROBE)) status("camera_gate", "unsupported_phone");
        });
    }

    void onDndItem(Object item) throws Exception {
        if (!on(Config.DND)) return;
        Uri uri = (Uri) Reflect.invoke(item, "getUri", NONE);
        if (!DND_PATH.equals(uri.getPath()) || uri.getHost() == null) return;
        var wrapper = wire.wrap(item);
        Object map = Reflect.get(wrapper, "b");
        if (!"watch".equals(Reflect.invoke(map, "l", new Class<?>[]{String.class}, "from"))) return;
        boolean on = (Boolean) Reflect.invoke(map, "d", new Class<?>[]{String.class, boolean.class},
            "booleanIsChecked", false);
        if (!on && (Boolean) Reflect.invoke(map, "d", new Class<?>[]{String.class, boolean.class},
                "booleanIsChecked", true)) return;
        long sent = (Long) Reflect.invoke(map, "k", new Class<?>[]{String.class, long.class}, "time", 0L);
        int duration = (Integer) Reflect.invoke(map, "i", new Class<?>[]{String.class, int.class}, "intZenDuration", 0);
        long end = (Long) Reflect.invoke(map, "k", new Class<?>[]{String.class, long.class}, "longZenDurationEndtime", 0L);
        long receivedAt = SystemClock.elapsedRealtime();
        long wallTime = System.currentTimeMillis();
        worker.execute(() -> {
            try {
                if (!on(Config.DND)) return;
                Set<String> connected = nodes();
                if (!connected.contains(uri.getHost())) return;
                Bundle request = new Bundle();
                request.putBoolean("on", on);
                request.putLong("sent_at_ms", sent);
                request.putInt("duration_minutes", duration);
                request.putLong("end_at_ms", end);
                Bundle receipt = SyncProvider.call(context, "dnd_request", null, request);
                if (receipt == null || !receipt.getBoolean("accepted")) return;
                dnd.watchRequest();
                boolean observed = connected.size() == 1 && recovery.received(uri.getHost(), sent, wallTime, receivedAt);
                cancelDndRecovery();
                if (observed) {
                    DiagnosticLog.dnd("recovery_received", "enabled=" + on);
                    status("dnd_recovery", "received");
                }
                long expected = ++dndRequest;
                worker.schedule(() -> {
                    if (expected != dndRequest) return;
                    WatchModule.safely("verify DND", () -> {
                        if (observed) verifyRecoveredDnd(on);
                        else sendDnd("verify", null, on, null);
                    });
                }, 2800, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                DiagnosticLog.syncError(DiagnosticLog.DND, "apply_failed", e);
                Log.w("WatchSync", "Unable to apply watch DND", e);
            }
        });
    }

    Set<String> nodes() throws Exception {
        Object result = wire.connectedNodes();
        Set<String> ids = new HashSet<>();
        if (result instanceof java.util.Collection<?> list) {
            for (Object node : list) {
                String id = wire.nodeId(node);
                if (id != null) ids.add(id);
            }
        }
        return ids;
    }

    void sendTo(String node, String path, String payload) throws Exception {
        wire.send(node, path, payload.getBytes(StandardCharsets.UTF_8));
    }

    void publishWeather(byte[] payload) throws Exception {
        Object item = dataItem(WeatherBridge.DATA_PATH);
        Reflect.invoke(Reflect.get(item, "b"), "r", new Class<?>[]{String.class, byte[].class}, "weather_dto", payload);
        put(item);
    }

    void retireLegacyWeather() throws Exception {
        Uri uri = ownedItemUri(WeatherBridge.DATA_PATH);
        Object item = wire.get(uri);
        if (item == null || !uri.equals(Reflect.invoke(item, "getUri", NONE))) return;
        Object mapItem = wire.wrap(item);
        byte[] payload = (byte[]) Reflect.invoke(Reflect.get(mapItem, "b"), "e", new Class<?>[]{String.class}, "weather_dto");
        if (WeatherPayload.isLegacySnapshot(payload)) wire.delete(uri);
    }

    void deleteOwnedItem(String path) throws Exception {
        wire.delete(ownedItemUri(path));
    }

    private Uri ownedItemUri(String path) throws Exception {
        String origin = wire.nodeId(wire.localNode());
        if (origin == null || origin.isBlank()) throw new IllegalStateException("Wear node is unavailable");
        return new Uri.Builder().scheme("wear").authority(origin).path(path).build();
    }

    private Object dataItem(String path) throws Exception {
        return wire.item(path);
    }

    private Object put(Object item) throws Exception {
        return wire.put(wire.asPutDataRequest(item));
    }

    private void putConfirmed(Object item) throws Exception {
        if (put(item) == null) throw new IllegalStateException("Wear data write unavailable");
    }

    private void putString(Object item, String key, String value) throws Exception {
        Reflect.invoke(Reflect.get(item, "b"), "w", new Class<?>[]{String.class, String.class}, key, value);
    }
    private void putBoolean(Object item, String key, boolean value) throws Exception {
        Reflect.invoke(Reflect.get(item, "b"), "q", new Class<?>[]{String.class, boolean.class}, key, value);
    }
    private void putInt(Object item, String key, int value) throws Exception {
        Reflect.invoke(Reflect.get(item, "b"), "u", new Class<?>[]{String.class, int.class}, key, value);
    }
    private void putLong(Object item, String key, long value) throws Exception {
        Reflect.invoke(Reflect.get(item, "b"), "v", new Class<?>[]{String.class, long.class}, key, value);
    }

    private Class<?> type(String name) throws ClassNotFoundException { return Reflect.type(loader, name); }

    private Object client(String selector) throws Exception {
        return wire.client(selector, context);
    }

    private Object await(Object task) throws Exception {
        return wire.await(task);
    }

    boolean status(String key, String value) {
        try {
            SyncProvider.call(context, "status", key, SyncProvider.value(value));
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean recent(long stamp, long maxAge) {
        long age = System.currentTimeMillis() - stamp;
        return age >= 0 && age < maxAge;
    }
}
