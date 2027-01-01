package io.github.watchsync;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.SystemClock;
import android.content.SharedPreferences;
import android.util.Log;
import io.github.watchsync.HealthSamples.Metric;
import io.github.watchsync.HealthSamples.Row;
import io.github.watchsync.HealthSamples.Stage;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reads through the signed Samsung Health app's existing in-process read client. */
final class SamsungHealthHistory implements Application.ActivityLifecycleCallbacks {
    private static final String HOME = "com.samsung.android.app.shealth.home.HomeMainActivity";
    private static final String DASHBOARD = "com.samsung.android.app.shealth.home.HomeDashboardActivity";
    private static final String API = "com.samsung.android.sdk.healthdata.";
    private static final String DATA = "com.samsung.health.";
    private static final Class<?>[] NO_ARGS = {};
    private static final int DEVICE_PAGE = 200;
    private static final int MEASURE_PAGE = 750;
    private static final int MAX_READ_PAGES = HealthCapture.MAX_ROWS / MEASURE_PAGE + HealthCapture.HISTORY_DAYS;
    private final Application app;
    private final SharedPreferences options;
    private final NativeReads reads;
    private final ClassLoader loader;
    private final boolean live;
    private final AtomicBoolean queued = new AtomicBoolean();
    private boolean observing;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private volatile Activity active;
    private ScheduledFuture<?> poll;
    private String lastReadStats;

    private SamsungHealthHistory(Application app, SharedPreferences options, NativeReads reads, ClassLoader loader,
            boolean live) {
        this.app = app;
        this.options = options;
        this.reads = reads;
        this.loader = loader;
        this.live = live;
    }

    static void install(Application app, ClassLoader loader, SharedPreferences options) throws Exception {
        app.registerActivityLifecycleCallbacks(new SamsungHealthHistory(app, options, new NativeReads(loader), loader, false));
    }

    static void installLive(WatchModule module, Application app, ClassLoader loader, SharedPreferences options) throws Exception {
        HealthSession.watchSamsungAccount(module, app, loader);
        Class<?> handler = Reflect.type(loader, "com.samsung.android.app.shealth.wearable.data.aggregator.WearableDataBaseSetter");
        Class<?> device = Reflect.type(loader, "com.samsung.android.app.shealth.wearable.device.WearableDevice");
        Class<?> sync = Reflect.type(loader, "com.samsung.android.app.shealth.wearable.base.WearableInternalConstants$SyncType");
        var adapter = new SamsungHealthHistory(app, options, new NativeReads(loader), loader, true);
        module.hook(Reflect.method(handler, "setDataCountInfo", String.class, device, sync, int.class, List.class)).intercept(chain -> {
            Object result = chain.proceed();
            if (adapter.active() && (Integer) chain.getArg(3) > 0 && isMetric((String) chain.getArg(0))) {
                WatchModule.safely("observe native watch health data", () -> {
                    Object peer = chain.getArg(1);
                    Object connectivity = peer == null ? null : Reflect.invoke(peer, "getConnectivityType", NO_ARGS);
                    if (connectivity instanceof Enum<?> method && "WITH_GOOGLE_WEARABLE_API".equals(method.name())) {
                        adapter.onNativeWrite();
                    }
                });
            }
            return result;
        });
        installChangeHooks(module, loader, adapter);
        adapter.worker.execute(() -> {
            adapter.observeRequests();
            adapter.refresh(2);
        });
        adapter.worker.scheduleWithFixedDelay(() -> {
            if (!adapter.active()) return;
            adapter.observeRequests();
            adapter.refresh(0);
        }, 15, 20, TimeUnit.SECONDS);
    }

    private static void installChangeHooks(WatchModule module, ClassLoader loader, SamsungHealthHistory adapter) {
        WatchModule.safely("Samsung Health database change hooks", () -> {
            Class<?> manager = Reflect.type(loader,
                "com.samsung.android.service.health.data.GenericDatabaseManager");
            for (Method method : manager.getDeclaredMethods()) {
                if (method.getName().equals("notifyDataInserted") && method.getParameterCount() == 2
                        || method.getName().equals("notifyDataChanged") && method.getParameterCount() == 2) {
                    method.setAccessible(true);
                    module.hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        adapter.onNativeWrite();
                        return result;
                    });
                }
            }
        });
        WatchModule.safely("Samsung Health broadcast change hooks", () -> {
            Class<?> manager = Reflect.type(loader,
                "com.samsung.android.service.health.data.DataChangeBroadcastManager");
            for (Method method : manager.getDeclaredMethods()) {
                String name = method.getName();
                if (name.equals("broadcastInsertEvent") && method.getParameterCount() == 2
                        || name.equals("broadcastUpdateEvent") && method.getParameterCount() == 1) {
                    method.setAccessible(true);
                    module.hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        adapter.onNativeWrite();
                        return result;
                    });
                }
            }
        });
    }

    private static boolean isMetric(String type) {
        return type != null && switch (type) {
            case "com.samsung.shealth.tracker.pedometer_step_count", "com.samsung.health.step_count",
                 "com.samsung.shealth.tracker.heart_rate", "com.samsung.health.heart_rate",
                 "com.samsung.shealth.tracker.oxygen_saturation", "com.samsung.health.oxygen_saturation",
                 "com.samsung.shealth.sleep", "com.samsung.health.sleep", "com.samsung.health.sleep_stage",
                 "com.samsung.shealth.exercise", "com.samsung.health.exercise" -> true;
            default -> false;
        };
    }

    private void onNativeWrite() {
        if (!active() || !queued.compareAndSet(false, true)) return;
        worker.schedule(() -> {
            queued.set(false);
            if (!active()) return;
            observeRequests();
            try {
                SyncProvider.call(app, "health_source_changed", null, null);
            } catch (RuntimeException unavailable) {
                return;
            }
            refresh(2);
        }, 2, TimeUnit.SECONDS);
    }

    private void observeRequests() {
        if (observing) return;
        try {
            app.getContentResolver().registerContentObserver(SyncProvider.HEALTH_SOURCE_EVENT, false,
                ClockBridge.observe(() -> worker.execute(() -> refresh(2))));
            observing = true;
        } catch (RuntimeException unavailable) {
            // The regular watch callback retries observer registration after a reboot.
        }
    }

    static boolean isHome(String name) {
        return HOME.equals(name) || DASHBOARD.equals(name);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!isHome(activity.getClass().getName())) return;
        active = activity;
        worker.execute(() -> {
            if (!active()) return;
            try { SyncProvider.call(app, "health_source_open", null, null); }
            catch (RuntimeException unavailable) { }
        });
        if (poll == null) poll = worker.scheduleWithFixedDelay(() -> refresh(0), 1, 4, TimeUnit.SECONDS);
    }

    @Override public void onActivityPaused(Activity activity) {
        if (active != activity) return;
        active = null;
        if (poll != null) poll.cancel(false);
        poll = null;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }

    private boolean active() { return (live || active != null) && options.getBoolean(Config.XIAOMI_HEALTH_DATA, false); }

    private void refresh(int connectionRetries) {
        if (!active()) return;
        Bundle scan;
        String owner;
        try {
            owner = HealthSession.samsung(app);
            Bundle identity = HealthSession.identify(owner);
            SyncProvider.call(app, "health_source_session", null, identity);
            if (owner == null) return;
            if (live && connectionRetries > 0 && !reads.ready()) {
                worker.schedule(() -> refresh(connectionRetries - 1), 1, TimeUnit.SECONDS);
                return;
            }
            identity.putBoolean("foreground", !live);
            scan = SyncProvider.call(app, "health_source_request", null, identity);
        } catch (Exception | LinkageError unavailable) {
            return;
        }
        if (scan == null || !scan.containsKey("generation")) return;
        long id = scan.getLong("generation");
        var receipt = HealthSession.identify(owner);
        receipt.putLong("generation", id);
        try {
            int mask = scan.getInt("mask");
            long now = scan.getLong("now");
            long start = Math.floorDiv(now, 86_400L) * 86_400L - (HealthCapture.HISTORY_DAYS - 1) * 86_400L;
            Snapshot snapshot = snapshot(mask, start, now, owner);
            int cursor = 0;
            while (cursor < snapshot.rows().size()) {
                if (!active()) throw new IllegalStateException("Samsung Health is no longer active");
                var chunk = new ArrayList<Bundle>();
                int end = Math.min(cursor + HealthCapture.PAGE_SIZE, snapshot.rows().size());
                for (Row row : snapshot.rows().subList(cursor, end)) chunk.add(HealthExchange.encode(row));
                var batch = HealthSession.identify(owner);
                batch.putLong("generation", id);
                batch.putInt("cursor", cursor);
                batch.putParcelableArrayList("page", chunk);
                Bundle response = SyncProvider.call(app, "health_source_chunk", null, batch);
                if (response == null || !response.getBoolean("accepted")) throw new IllegalStateException("Samsung records rejected");
                cursor = end;
            }
            receipt.putInt("count", cursor);
            receipt.putBoolean("partial", snapshot.partial());
            receipt.putInt("incompleteMask", snapshot.incompleteMask());
            receipt.putBoolean("watchMissing", snapshot.watchMissing());
            receipt.putBoolean("unsupportedExercise", snapshot.unsupportedExercise());
            receipt.putBoolean("success", renewSession(owner));
        } catch (Exception | LinkageError e) {
            DiagnosticLog.health("source_unavailable", e.getClass().getSimpleName());
            Log.w("WatchSync", "Samsung Health records unavailable (" + e.getClass().getSimpleName() + ")");
        }
        try {
            SyncProvider.call(app, "health_source_finished", null, receipt);
        } catch (RuntimeException ignored) { }
    }

    private boolean renewSession(String previous) {
        if (!active()) return false;
        String current = HealthSession.samsung(app);
        SyncProvider.call(app, "health_source_session", null, HealthSession.identify(current));
        return previous.equals(current);
    }

    record Snapshot(List<Row> rows, boolean partial, int incompleteMask, boolean watchMissing, boolean unsupportedExercise) {
        Snapshot(List<Row> rows, boolean partial, int incompleteMask) {
            this(rows, partial, incompleteMask, false);
        }

        Snapshot(List<Row> rows, boolean partial, int incompleteMask, boolean watchMissing) {
            this(rows, partial, incompleteMask, watchMissing, false);
        }
    }

    private Snapshot snapshot(int mask, long start, long now, String owner) throws Exception {
        reads.beginScan(() -> renewSession(owner));
        Set<String> category = reads.watchCategory();
        Set<String> profiles = Set.of();
        Snapshot primary = new Snapshot(List.of(), true, mask);
        try {
            boolean ready = reads.ready();
            DiagnosticLog.health("watch_scan", "foreground=" + !live + ", ready=" + ready + ", category=" + category.size());
            if (ready) {
                profiles = reads.watches(category);
                if (!profiles.isEmpty()) primary = fromWatches(profiles, mask, start, now, owner);
                else primary = new Snapshot(List.of(), true, mask, true);
            }
        } catch (Exception | LinkageError unavailable) {
            checkReadFailure(unavailable);
            DiagnosticLog.health("profile_unavailable", unavailable.getClass().getSimpleName());
        }
        int missing = primary.incompleteMask();
        if (missing == 0 || primary.rows().size() >= HealthCapture.MAX_ROWS || !reads.hasTime()) return primary;
        if (!renewSession(owner)) throw new CancellationException("Inactive session");
        try (var store = new SamsungHealthStore(app, loader)) {
            if (!store.connect()) {
                DiagnosticLog.health("sdk_unavailable", "connect");
                return primary;
            }
            if (!renewSession(owner)) throw new CancellationException("Inactive session");
            var sdk = store.devices(category);
            DiagnosticLog.health("sdk_devices", "total=" + sdk.total() + ", mobile=" + sdk.mobiles().size()
                    + ", invalid=" + sdk.invalid() + ", watches=" + sdk.watches().size() + ", mask=" + missing);
            reads.store = store;
            if (sdk.watches().isEmpty() && profiles.isEmpty()) {
                if (sdk.invalid() == 0) primary = new Snapshot(List.of(), true, mask, true);
                profiles = reads.watches(category);
            }
            Set<String> devices = sdkSources(profiles, sdk);
            if (devices.isEmpty()) return primary;
            Snapshot extra = fromWatches(devices, missing, start, now, owner);
            return merge(primary, extra, missing);
        } catch (Exception | LinkageError unavailable) {
            checkReadFailure(unavailable);
            DiagnosticLog.health("sdk_unavailable", unavailable.getClass().getSimpleName());
            return primary;
        } finally {
            reads.store = null;
        }
    }

    static Set<String> sdkSources(Set<String> profiles, SamsungHealthStore.Devices sdk) {
        if (profiles.isEmpty()) return sdk.watches();
        Set<String> allowed = new HashSet<>(profiles);
        allowed.removeAll(sdk.mobiles());
        if (!sdk.watches().isEmpty()) allowed.retainAll(sdk.watches());
        return Set.copyOf(allowed);
    }

    static Snapshot merge(Snapshot primary, Snapshot extra, int missing) {
        var combined = new ArrayList<>(primary.rows());
        int retry = missing & primary.incompleteMask();
        int gaps = (primary.incompleteMask() & ~retry) | (extra.incompleteMask() & retry);
        var additions = new LinkedHashMap<HealthCapture.Key, Row>();
        for (Row row : extra.rows()) {
            if ((row.metric().bit() & retry) == 0) continue;
            Row previous = additions.putIfAbsent(new HealthCapture.Key(row), row);
            if (previous != null && !previous.equals(row)) gaps |= row.metric().bit();
        }
        for (Row row : primary.rows()) {
            if ((row.metric().bit() & retry) != 0 && !row.equals(additions.remove(new HealthCapture.Key(row)))) {
                gaps |= row.metric().bit();
            }
        }
        for (Row row : additions.values()) {
            if (combined.size() < HealthCapture.MAX_ROWS) combined.add(row);
            else gaps |= row.metric().bit();
        }
        boolean unsupported = (retry & Metric.EXERCISE.bit()) != 0
                ? extra.unsupportedExercise() : primary.unsupportedExercise();
        return new Snapshot(combined, gaps != 0, gaps, false, unsupported);
    }

    private Snapshot fromWatches(Set<String> devices, int mask, long start, long now, String owner) {
        var stats = new StringBuilder(reads.store == null ? "app" : "sdk");
        Snapshot result = collectMetrics(mask, reads.store != null, (metric, standard) -> {
            if (!renewSession(owner)) throw new CancellationException("Inactive session");
            reads.standardSchema = standard;
            reads.partial = false;
            reads.raw = 0;
            reads.accepted = 0;
            reads.stages = 0;
            reads.unsupportedExercise = false;
            List<Row> rows = switch (metric) {
                case STEPS -> steps(devices, start, now);
                case HEART_RATE -> points(metric, "heart_rate", "heart_rate", "binning_data", devices, start, now);
                case OXYGEN -> points(metric, "oxygen_saturation", "spo2", "binning", devices, start, now);
                case SLEEP -> sleep(devices, start, now);
                case EXERCISE, CALORIES -> exercises(metric, devices, start, now);
            };
            stats.append(' ').append(metric).append(standard ? ":standard=" : ":legacy=")
                    .append(reads.raw).append('/').append(reads.accepted).append('/').append(rows.size());
            if (metric == Metric.SLEEP) stats.append(" stages=").append(reads.stages);
            if (reads.unsupportedExercise) stats.append(" unsupportedType=true");
            return new Snapshot(rows, reads.partial, reads.partial ? metric.bit() : 0, false, reads.unsupportedExercise);
        });
        String report = stats.toString();
        if (!report.equals(lastReadStats)) {
            DiagnosticLog.health("read_stats", report);
            lastReadStats = report;
        }
        return result;
    }

    interface MetricReader {
        Snapshot read(Metric metric, boolean standard) throws Exception;
    }

    private static void checkReadFailure(Throwable cause) {
        while (cause instanceof InvocationTargetException && cause.getCause() != null) cause = cause.getCause();
        if (cause instanceof SecurityException denied) throw denied;
        if (cause instanceof CancellationException cancelled) throw cancelled;
        if (cause instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Health read interrupted");
        }
    }

    static Snapshot collectMetrics(int mask, MetricReader reader) {
        return collectMetrics(mask, false, reader);
    }

    static Snapshot collectMetrics(int mask, boolean standardOnly, MetricReader reader) {
        var output = new ArrayList<Row>();
        int incomplete = 0;
        boolean unsupported = false;
        for (Metric metric : Metric.values()) {
            if ((mask & metric.bit()) == 0) continue;
            if (output.size() == HealthCapture.MAX_ROWS) {
                incomplete |= metric.bit();
                continue;
            }
            for (int attempt = standardOnly ? 1 : 0; attempt < 2; attempt++) {
                try {
                    Snapshot result = reader.read(metric, attempt == 1);
                    if (metric == Metric.EXERCISE) {
                        unsupported = result.unsupportedExercise() || (unsupported && result.rows().isEmpty());
                    }
                    if (attempt == 0 && (metric == Metric.SLEEP || (metric.bit() & HealthSamples.WORKOUTS) != 0)
                            && result.rows().isEmpty() && !result.partial()) continue;
                    int accepted = Math.min(result.rows().size(), HealthCapture.MAX_ROWS - output.size());
                    output.addAll(result.rows().subList(0, accepted));
                    if (result.partial() || accepted != result.rows().size()) incomplete |= metric.bit();
                    break;
                } catch (Exception | LinkageError unavailable) {
                    checkReadFailure(unavailable);
                    if (attempt == 1) {
                        incomplete |= metric.bit();
                        DiagnosticLog.health("metric_unavailable", metric.name() + ": "
                                + (standardOnly ? "sdk" : "app") + ", " + unavailable.getClass().getSimpleName());
                    }
                }
            }
        }
        return new Snapshot(output, incomplete != 0, incomplete, false, unsupported);
    }

    private List<Row> steps(Set<String> devices, long start, long end) throws Exception {
        var summed = new HealthSamples.StepIntervals();
        reads.measurements("com.samsung.shealth.tracker.pedometer_step_count", DATA + "step_count", devices, start, end, List.of("count"), (record, window) -> {
            summed.add(window.start, window.end, window.offset, record.number("count").longValue());
        });
        var output = new ArrayList<Row>();
        for (var point : summed.points()) {
            output.add(new Row(Metric.STEPS, point.time(), point.time(), point.offset(), point.value(), List.of()));
        }
        return output;
    }

    private List<Row> points(Metric metric, String type, String property, String binning, Set<String> devices,
            long start, long end) throws Exception {
        var output = new LinkedHashMap<Long, Row>();
        String tracker = "com.samsung.shealth.tracker." + type;
        String schema = DATA + type;
        try {
            reads.measurements(tracker, schema, devices, start, end, List.of(property, binning), (record, window) -> {
                var samples = HealthBinning.decode(record.blob(binning), property, window.start * 1000L);
                addPoints(output, metric, window, samples, record.number(property).doubleValue());
            });
        } catch (Exception unsupported) {
            checkReadFailure(unsupported);
            output.clear();
            reads.raw = reads.accepted = 0;
            reads.measurements(tracker, schema, devices, start, end, List.of(property), (record, window) ->
                    addPoints(output, metric, window, List.of(), record.number(property).doubleValue()));
        }
        return List.copyOf(output.values());
    }

    static void addPoints(Map<Long, Row> output, Metric metric, Window window, List<HealthBinning.Sample> samples, double fallback) {
        int maximum = metric == Metric.HEART_RATE ? 300 : 100;
        boolean detailed = false;
        for (var sample : samples) {
            long time = sample.timeMs() / 1000L;
            double value = sample.value();
            if (time < window.start || time > window.end || !Double.isFinite(value) || value < 1 || value > maximum) continue;
            putPoint(output, metric, time, window.offset, value);
            detailed = true;
            if (output.size() > HealthCapture.MAX_ROWS) return;
        }
        if (!detailed && Double.isFinite(fallback) && fallback >= 1 && fallback <= maximum) {
            putPoint(output, metric, window.start, window.offset, fallback);
        }
    }

    private static void putPoint(Map<Long, Row> output, Metric metric, long time, int offset, double value) {
        if (output.size() > HealthCapture.MAX_ROWS) return;
        if (metric == Metric.HEART_RATE) value = Math.round(value);
        output.put(time, new Row(metric, time, time, offset, value, List.of()));
    }

    private List<Row> sleep(Set<String> devices, long start, long end) throws Exception {
        var sessions = new LinkedHashMap<String, Window>();
        reads.measurements("com.samsung.shealth.sleep", DATA + "sleep", devices, start, end, List.of(), (record, window) -> {
            String id = record.text("datauuid");
            Window previous = sessions.putIfAbsent(id, window);
            if (previous != null && !previous.equals(window)) throw new IllegalStateException("Conflicting sleep sessions");
        });
        var output = new LinkedHashMap<Long, Row>();
        for (var session : sessions.entrySet()) {
            Window window = session.getValue();
            List<Stage> stages = reads.sleepStages(session.getKey());
            var data = HealthSamples.sleep(window.start, window.end, window.offset, stages);
            if (data != null) {
                output.put(window.end, new Row(Metric.SLEEP, window.start, window.end, window.offset, 0, data.stages()));
            }
        }
        return List.copyOf(output.values());
    }

    static Stage sleepStage(String session, String parent, long beginMs, long finishMs, int code) {
        int type = HealthSamples.samsungSleepStage(code);
        if (session == null || session.isBlank() || !session.equals(parent) || type < 0
                || beginMs <= 0 || finishMs / 1000 <= beginMs / 1000 || finishMs - beginMs > 86_400_000L) return null;
        return new Stage(beginMs / 1000, finishMs / 1000, type);
    }

    private List<Row> exercises(Metric metric, Set<String> devices, long start, long end) throws Exception {
        var output = new LinkedHashMap<Long, Row>();
        String property = metric == Metric.CALORIES ? "calorie" : "exercise_type";
        Measurement collect = (record, window) -> {
            Row row = HealthSamples.workout(metric, window.start, window.end, window.offset, record.number(property));
            if (row != null) output.put(window.start, row);
            else if (metric == Metric.EXERCISE && window.end > window.start) reads.unsupportedExercise = true;
        };
        if (reads.standardSchema && reads.workouts(devices, start, end, property, collect)) {
            return List.copyOf(output.values());
        }
        output.clear();
        reads.unsupportedExercise = false;
        reads.measurements("com.samsung.shealth.exercise", DATA + "exercise", devices, start, end, List.of(property), collect);
        return List.copyOf(output.values());
    }

    record Window(String device, long start, long end, int offset) { }

    static String sourceId(String column, String source) {
        if (source == null || source.isBlank()) return column;
        return column == null || column.isBlank() || source.equals(column) ? source : null;
    }

    static Window watchWindow(Set<String> devices, String device, long start, long end,
            long beginMs, long finishMs, long offsetMs) {
        if (device == null || !devices.contains(device) || beginMs < start * 1000 || finishMs < beginMs
                || finishMs / 1000 > end || finishMs - beginMs > 86_400_000L
                || offsetMs < -64_800_000L || offsetMs > 64_800_000L) return null;
        return new Window(device, beginMs / 1000, finishMs / 1000, (int) (offsetMs / 1000));
    }
    private interface Measurement { void row(NativeReads.Record record, Window window) throws Exception; }
    private interface RecordReader { void row(NativeReads.Record record) throws Exception; }

    private static final class NativeReads {
        private final Constructor<?> builder;
        private final Class<?> filter, sort;
        private final Object ascending;
        private final Method resultStatus, text, number, sourceDevice, uuid;
        private Method blob;
        private Method invokeRead, storeReady, watchManager, watchIds;
        private SamsungHealthStore store;
        private long scanDeadline;
        private boolean partial;
        private boolean standardSchema;
        private int raw, accepted, stages;
        private boolean unsupportedExercise;
        private java.util.function.BooleanSupplier account;

        NativeReads(ClassLoader loader) throws Exception {
            Class<?> request = Reflect.type(loader, API + "HealthDataResolver$ReadRequest");
            builder = Reflect.type(loader, API + "HealthDataResolver$ReadRequest$Builder").getConstructor();
            filter = Reflect.type(loader, API + "HealthDataResolver$Filter");
            sort = Reflect.type(loader, API + "HealthDataResolver$SortOrder");
            ascending = Reflect.field(sort, "ASC").get(null);
            try {
                storeReady = Reflect.method(Reflect.type(loader, "com.samsung.android.app.shealth.data.f"), "e");
                invokeRead = SamsungHealthClient.read(loader, request);
            } catch (ReflectiveOperationException | LinkageError unsupported) { }
            try {
                Class<?> watchProfile = Reflect.type(loader, "com.samsung.android.app.shealth.wearable.device.e");
                watchManager = Reflect.method(watchProfile, "h");
                watchIds = Reflect.method(watchProfile, "g", Integer.class);
            } catch (ReflectiveOperationException | LinkageError unsupported) { }
            resultStatus = Reflect.method(Reflect.type(loader, API + "HealthResultHolder$BaseResult"), "getStatus");
            Class<?> item = Reflect.type(loader, API + "HealthData");
            text = Reflect.method(item, "getString", String.class);
            number = Reflect.method(item, "get", String.class);
            try {
                blob = Reflect.method(item, "getBlob", String.class);
            } catch (NoSuchMethodException unsupported) { }
            sourceDevice = Reflect.method(item, "getSourceDevice");
            uuid = Reflect.method(item, "getUuid");
        }

        void beginScan(java.util.function.BooleanSupplier account) {
            this.account = account;
            scanDeadline = SystemClock.elapsedRealtime() + 120_000L;
            partial = false;
        }

        boolean hasTime() { return SystemClock.elapsedRealtime() < scanDeadline; }

        boolean ready() throws ReflectiveOperationException {
            return invokeRead != null && Boolean.TRUE.equals(storeReady.invoke(null));
        }

        Set<String> watchCategory() {
            Set<String> ids = new HashSet<>();
            try {
                Object result = watchIds == null ? null : watchIds.invoke(watchManager.invoke(null), SamsungHealthFeatures.CATEGORY_WATCH);
                if (result instanceof Iterable<?> list) {
                    for (Object item : list) if (item instanceof String id && !id.isBlank()) ids.add(id);
                }
            } catch (Exception | LinkageError unavailable) {
                checkReadFailure(unavailable);
            }
            return Set.copyOf(ids);
        }

        Set<String> watches(Set<String> ids) throws Exception {
            var watches = new HashSet<String>();
            var candidates = new HashSet<String>();
            int count = readPage(DATA + "device_profile", null, List.of("deviceuuid", "model", "manufacturer"),
                0, DEVICE_PAGE, null, null, "create_time", record -> {
                    String id = record.text("deviceuuid");
                    if (id != null && !id.isBlank()
                            && HealthSamples.samsungWatch(record.text("manufacturer"), record.text("model"), ids.contains(id))) {
                        candidates.add(id);
                        if (ids.isEmpty() || ids.contains(id)) watches.add(id);
                    }
                });
            DiagnosticLog.health("watch_profiles", "sdk=" + (store != null) + ", total=" + count
                    + ", candidates=" + candidates.size() + ", matched=" + watches.size());
            if (count == DEVICE_PAGE) throw new IllegalStateException("Too many Samsung devices");
            return watches;
        }

        List<Stage> sleepStages(String session) throws Exception {
            Object parent = Reflect.method(filter, "eq", String.class, Object.class).invoke(null, "sleep_id", session);
            var result = new LinkedHashSet<Stage>();
            int count = readPage(DATA + "sleep_stage", null, List.of("sleep_id", "stage", "start_time", "end_time"),
                    0, 257, parent, null, "start_time", record -> {
                        Stage stage = sleepStage(session, record.text("sleep_id"), record.number("start_time").longValue(),
                                record.number("end_time").longValue(), record.number("stage").intValue());
                        if (stage != null) result.add(stage);
                    });
            stages += count;
            if (count > 256) {
                partial = true;
                return List.of();
            }
            return List.copyOf(result);
        }

        boolean workouts(Set<String> devices, long start, long end, String property, Measurement consumer) throws Exception {
            Object lower = Reflect.method(filter, "greaterThanEquals", String.class, Comparable.class)
                    .invoke(null, "start_time", start * 1000);
            Object upper = Reflect.method(filter, "lessThan", String.class, Comparable.class)
                    .invoke(null, "start_time", (end + 1) * 1000);
            boolean previous = partial;
            try {
                int count = readPage(DATA + "exercise", null,
                        List.of("deviceuuid", "start_time", "end_time", "time_offset", property),
                        0, MEASURE_PAGE, and(lower, upper), List.copyOf(devices), "start_time",
                        record -> record.deliver(devices, start, end, consumer));
                if (count < MEASURE_PAGE) return true;
            } catch (Exception unsupported) {
                checkReadFailure(unsupported);
            }
            partial = previous;
            raw = accepted = 0;
            return false;
        }

        void measurements(String name, String schema, Set<String> devices, long start, long end, List<String> properties, Measurement consumer)
                throws Exception {
            if (standardSchema && schema != null) {
                name = schema;
                schema = null;
            }
            var columns = new ArrayList<>(List.of("datauuid", "deviceuuid", "start_time", "end_time", "time_offset"));
            for (String property : properties) if (!columns.contains(property)) columns.add(property);
            Method atLeast = Reflect.method(filter, "greaterThanEquals", String.class, Comparable.class);
            Method before = Reflect.method(filter, "lessThan", String.class, Comparable.class);
            Method after = Reflect.method(filter, "greaterThan", String.class, Comparable.class);
            String timeField = field(schema, "start_time");
            String idField = field(schema, "datauuid");
            var cursor = new String[1];
            int pages = 0;
            for (long until = end + 1; until > start;) {
                long from = Math.max(start, Math.floorDiv(until - 1, 86_400L) * 86_400L);
                Object lower = atLeast.invoke(null, timeField, from * 1000);
                Object upper = before.invoke(null, timeField, until * 1000);
                cursor[0] = null;
                while (true) {
                    if (pages++ >= MAX_READ_PAGES || !hasTime()) {
                        partial = true;
                        return;
                    }
                    Object range = cursor[0] == null ? and(lower, upper)
                        : and(lower, upper, after.invoke(null, idField, cursor[0]));
                    int count = readPage(name, schema, columns, 0, MEASURE_PAGE, range, List.copyOf(devices), "datauuid", record -> {
                        String uuid = record.text("datauuid");
                        if (uuid == null || uuid.isBlank() || cursor[0] != null && uuid.compareTo(cursor[0]) <= 0) {
                            throw new IllegalStateException("Samsung Health order is inconsistent");
                        }
                        cursor[0] = uuid;
                        record.deliver(devices, start, end, consumer);
                    });
                    if (count < MEASURE_PAGE) break;
                }
                until = from;
            }
        }

        private Object and(Object first, Object... rest) throws ReflectiveOperationException {
            Object filters = java.lang.reflect.Array.newInstance(filter, rest.length);
            for (int i = 0; i < rest.length; i++) java.lang.reflect.Array.set(filters, i, rest[i]);
            return Reflect.method(filter, "and", filter, filters.getClass()).invoke(null, first, filters);
        }

        private static String field(String schema, String name) { return schema == null ? name : schema + "." + name; }

        private int readPage(String type, String schema, List<String> properties, int offset, int limit, Object range,
                List<String> devices, String order, RecordReader consumer) throws Exception {
            if (!hasTime()) throw new IllegalStateException("Samsung Health read timed out");
            if (!account.getAsBoolean()) throw new CancellationException("Samsung Health account changed");
            Object query = builder.newInstance();
            Reflect.invoke(query, "setDataType", new Class<?>[]{String.class}, type);
            Reflect.invoke(query, "setProperties", new Class<?>[]{String[].class}, (Object) properties.stream().map(name -> field(schema, name)).toArray(String[]::new));
            Reflect.invoke(query, "setResultCount", new Class<?>[]{int.class, int.class}, offset, limit);
            Reflect.invoke(query, "setSort", new Class<?>[]{String.class, sort}, field(schema, order), ascending);
            if (range != null) Reflect.invoke(query, "setFilter", new Class<?>[]{filter}, range);
            if (devices != null) Reflect.invoke(query, "setSourceDevices", new Class<?>[]{List.class}, devices);
            Object request = Reflect.invoke(query, "build", NO_ARGS);
            Object result = store == null ? invokeRead.invoke(null, request, "WatchSync") : store.read(request);
            if (!(result instanceof AutoCloseable closeable)) throw new IllegalStateException("Samsung Health read unavailable");
            int count = 0;
            try (closeable) {
                for (Object row : SamsungHealthClient.checkedRows(result, resultStatus)) {
                    if (count++ == limit) throw new IllegalStateException("Samsung Health exceeded the requested page size");
                    consumer.row(new Record(row, schema));
                }
            }
            return count;
        }

        private final class Record {
            final Object value;
            final String schema;
            Record(Object value, String schema) { this.value = value; this.schema = schema; }
            void deliver(Set<String> devices, long start, long end, Measurement consumer) throws Exception {
                raw++;
                String device = sourceId(text("deviceuuid"), (String) sourceDevice.invoke(value));
                if (device == null || device.isBlank()) {
                    partial = true;
                    return;
                }
                if (!devices.contains(device)) return;
                Window window = watchWindow(devices, device, start, end, number("start_time").longValue(),
                        number("end_time").longValue(), number("time_offset").longValue());
                if (window != null) {
                    accepted++;
                    consumer.row(this, window);
                }
            }
            String text(String name) throws Exception {
                String found = (String) text.invoke(value, field(schema, name));
                if (found == null && schema != null) found = (String) text.invoke(value, name);
                if ("datauuid".equals(name) && (found == null || found.isBlank())) return (String) uuid.invoke(value);
                return found;
            }
            byte[] blob(String name) throws Exception {
                if (blob == null) return null;
                Object found = blob.invoke(value, field(schema, name));
                if (found == null && schema != null) found = blob.invoke(value, name);
                return found instanceof byte[] bytes ? bytes : null;
            }
            Number number(String name) throws Exception {
                Object found = number.invoke(value, field(schema, name));
                if (found == null && schema != null) found = number.invoke(value, name);
                if (found instanceof Number numeric) return numeric;
                if (found instanceof String raw && !raw.isBlank()) {
                    try {
                        double parsed = Double.parseDouble(raw);
                        if (Double.isFinite(parsed)) return parsed;
                    } catch (NumberFormatException invalid) { }
                }
                return 0;
            }
        }
    }
}
