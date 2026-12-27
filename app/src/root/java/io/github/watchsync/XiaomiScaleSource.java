package io.github.watchsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exports committed measurements whose source matches a currently bound native scale. */
final class XiaomiScaleSource {
    private static final String FITNESS = "com.xiaomi.fit.fitness.";
    private static final String ECO = "com.xiaomi.fitness.eco.device.manager.";
    private static final String RN = "com.xiaomi.fitness.rn.";
    private static final Class<?>[] NONE = {};
    private final Context app;
    private final boolean main;
    private final SharedPreferences options;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean queued = new AtomicBoolean();
    private final AtomicBoolean signalMain = new AtomicBoolean();
    private final HealthSession.Xiaomi account;
    private final Class<?> fitnessDatabase;
    private final DeviceManager ecoManager, rnManager;
    private final Method dbInstance, isScale, query, convertItem;
    private final Constructor<?> sqlQuery;
    private final Class<?> itemEntityUtil;
    private boolean observing;
    private String lastOwner, lastRegistry, lastReport;
    private Map<String, String> visible = Map.of();
    private String visibleOwner;
    private long visibleUntil;

    private record DeviceManager(Class<?> type, Method factory) {
        static DeviceManager resolve(ClassLoader loader, String name, String extension) {
            try {
                return new DeviceManager(Reflect.type(loader, name), Reflect.method(Reflect.type(loader, extension),
                        "getInstance", Reflect.type(loader, name + "$Companion")));
            } catch (ReflectiveOperationException | LinkageError unsupported) {
                return null;
            }
        }

        Object instance() throws ReflectiveOperationException {
            return factory.invoke(null, Reflect.field(type, "Companion").get(null));
        }
    }

    private XiaomiScaleSource(Context app, ClassLoader loader, SharedPreferences options, boolean main) throws Exception {
        this.app = app;
        this.main = main;
        this.options = options;
        account = new HealthSession.Xiaomi(loader);
        String managerClass = ECO + (main ? "export.EcoDeviceManager" : "remote.EcoDeviceManagerRemoteImpl");
        String factoryClass = ECO + (main ? "export.EcoDeviceManagerExtKt" : "extensions.EcoInstanceExtKt");
        ecoManager = DeviceManager.resolve(loader, managerClass, factoryClass);
        rnManager = main ? DeviceManager.resolve(loader, RN + "export.RNDeviceManager",
                RN + "export.extensions.RNDeviceManagerExtKt") : null;
        Method classifier;
        try {
            classifier = Reflect.method(Reflect.type(loader, ECO + "export.bean.EcoProductModelExtKt"), "isScale", String.class);
        } catch (ClassNotFoundException | NoSuchMethodException unsupported) {
            classifier = null;
        }
        isScale = classifier;
        fitnessDatabase = Reflect.type(loader, FITNESS + "persist.db.FitnessDatabase");
        dbInstance = Reflect.method(Reflect.type(loader, FITNESS + "persist.db.FitnessDatabase$Companion"), "getInstance");
        Class<?> dao = Reflect.type(loader, FITNESS + "persist.db.internal.DailyRecordBaseDao");
        Class<?> supportQuery = Reflect.type(loader, "androidx.sqlite.db.SupportSQLiteQuery");
        query = Reflect.method(dao, "getDailyRecord", supportQuery);
        itemEntityUtil = Reflect.type(loader, FITNESS + "persist.db.utils.ItemEntityUtil");
        convertItem = Reflect.method(itemEntityUtil, "convertEntityToItem",
            Reflect.type(loader, FITNESS + "persist.db.internal.DailyRecordBaseEntity"), Integer.class);
        sqlQuery = Reflect.type(loader, "androidx.sqlite.db.SimpleSQLiteQuery")
            .getConstructor(String.class, Object[].class);
    }

    static XiaomiScaleSource install(WatchModule module, Context app, ClassLoader loader, SharedPreferences options, boolean main)
            throws Exception {
        var source = new XiaomiScaleSource(app, loader, options, main);
        Class<?> writes = Reflect.type(loader, FITNESS + "persist.db.utils.DailyRecordDaoUtils");
        module.hook(Reflect.method(writes, "recordDailyRecordToDB", String.class, String.class, List.class, boolean.class))
            .intercept(chain -> {
                Object result = chain.proceed();
                if (Boolean.TRUE.equals(result) && "weight".equals(chain.getArg(0))) {
                    source.schedule(2, !main);
                }
                return result;
            });
        module.hook(Reflect.method(writes, "recordServerDailyDataToDB", List.class)).intercept(chain -> {
            Object result = chain.proceed();
            source.schedule(2, !main);
            return result;
        });
        if (main) {
            HealthSession.watchXiaomiAccount(module, app, loader);
            if (source.rnManager != null) WatchModule.safely("Xiaomi RN scale removal", () ->
                source.watchRemoval(module, Reflect.method(Reflect.type(loader, RN + "RNDeviceContainer"), "removeDevice", String.class)));
            source.worker.scheduleWithFixedDelay(() -> source.refresh(false, false), 3, 20, TimeUnit.SECONDS);
        } else if (source.ecoManager != null) WatchModule.safely("Xiaomi scale registry lifecycle", () -> {
            source.watchRemoval(module, Reflect.method(source.ecoManager.type(), "clear"));
            source.watchRemoval(module, Reflect.method(source.ecoManager.type(), "removeDevice", String.class));
        });
        return source;
    }

    void devicePage(List<?> items) {
        if (!options.getBoolean(Config.SCALE_EXPORT, false)) return;
        Map<String, String> hints = ScaleRegistry.visibleS200(items);
        worker.execute(() -> {
            String owner = account.current();
            if (owner == null || !options.getBoolean(Config.SCALE_EXPORT, false)) return;
            boolean changed = !owner.equals(visibleOwner) || !visible.equals(hints)
                    || android.os.SystemClock.elapsedRealtime() >= visibleUntil;
            visibleOwner = owner;
            visible = hints;
            visibleUntil = android.os.SystemClock.elapsedRealtime() + HealthSession.LEASE;
            if (changed) schedule(1, false);
        });
    }

    private void watchRemoval(WatchModule module, Method method) {
        module.hook(method).intercept(chain -> {
            Object result = chain.proceed();
            HealthSession.invalidate(app, "scale_source_session");
            schedule(2, !main);
            return result;
        });
    }

    private void schedule(int seconds, boolean notifyMain) {
        if (notifyMain) signalMain.set(true);
        if (!queued.compareAndSet(false, true)) return;
        worker.schedule(() -> {
            queued.set(false);
            refresh(true, signalMain.getAndSet(false));
        }, seconds, TimeUnit.SECONDS);
    }

    private void refresh(boolean scan, boolean signal) {
        try {
            if (!options.getBoolean(Config.SCALE_EXPORT, false)) return;
            if (!main) {
                if (signal) SyncProvider.call(app, "scale_source_changed", null, null);
                return;
            }
            if (!observing) {
                try {
                    app.getContentResolver().registerContentObserver(SyncProvider.SCALE_SOURCE_EVENT, false,
                        ClockBridge.observe(() -> schedule(0, false)));
                    observing = true;
                } catch (RuntimeException ignored) { }
            }
            String owner = account.current();
            ScaleRegistry scales = owner == null ? null : availableScales(owner);
            if (owner != null && !owner.equals(account.current())) {
                HealthSession.invalidate(app, "scale_source_session");
                lastRegistry = null;
                return;
            }
            String registry = scales == null ? null : scales.fingerprint();
            Bundle identity = identity(owner, registry);
            if (scales != null) {
                identity.putString("scaleIssue", scales.issue());
                identity.putBoolean("serviceUnavailable", scales == ScaleRegistry.UNAVAILABLE);
                identity.putBoolean("s200", !scales.weightOnly().isEmpty());
            }
            SyncProvider.call(app, "scale_source_session", null, identity);
            boolean changed = !java.util.Objects.equals(lastOwner, owner) || !java.util.Objects.equals(lastRegistry, registry);
            if (owner != null && registry != null && (scan || changed)) {
                lastRegistry = null;
                try {
                    if (!offerMeasurements(identity, owner, scales)) return;
                } catch (Exception | LinkageError failure) {
                    if (owner.equals(account.current()) && scales.equals(availableScales(owner))) {
                        identity.putString("scaleIssue", "scale_read_error");
                        SyncProvider.call(app, "scale_source_session", null, identity);
                    } else {
                        HealthSession.invalidate(app, "scale_source_session");
                    }
                    throw failure;
                }
            }
            lastOwner = owner;
            lastRegistry = registry;
        } catch (Exception | LinkageError unavailable) {
            Log.w("WatchSync", "Xiaomi scale history unavailable (" + unavailable.getClass().getSimpleName() + ")");
        }
    }

    private static Bundle identity(String owner, String registry) {
        Bundle identity = HealthSession.identify(owner);
        identity.putString("registry", registry);
        return identity;
    }

    private boolean offerMeasurements(Bundle identity, String owner, ScaleRegistry scales) throws Exception {
        Bundle choice = SyncProvider.call(app, "scale_source_options", null, identity);
        if (choice == null || (choice.getInt("mask") & ScaleExchange.WEIGHT) == 0) return false;
        Object companion = Reflect.field(fitnessDatabase, "Companion").get(null);
        Object database = dbInstance.invoke(companion);
        if (database == null) throw new IllegalStateException("Weight data unavailable");
        List<?> records = measurements(database, scales.devices());
        boolean includeComposition = (choice.getInt("mask") & ScaleExchange.COMPOSITION) != 0
            && options.getBoolean(Config.SCALE_COMPOSITION, true);
        var page = new ArrayList<Bundle>();
        boolean readable = false;
        for (int index = records.size() - 1; index >= 0; index--) {
            Object entity = records.get(index);
            ScaleSample row;
            try {
                if (entity == null) continue;
                String sid = (String) Reflect.invoke(entity, "getSid", NONE);
                if (sid == null || !scales.devices().contains(sid)) continue;
                row = sample(entity, owner, sid, includeComposition && !scales.weightOnly().contains(sid));
            }
            catch (ReflectiveOperationException | RuntimeException invalid) { continue; }
            if (row == null) continue;
            readable = true;
            page.add(ScaleExchange.encode(row));
            if (page.size() == ScaleExchange.PAGE_SIZE) {
                if (!offer(choice, identity, page, owner, scales, companion, database)) return false;
                page.clear();
            }
        }
        if (!records.isEmpty() && !readable) throw new IllegalStateException("Unreadable weight records");
        return page.isEmpty() || offer(choice, identity, page, owner, scales, companion, database);
    }

    private boolean offer(Bundle choice, Bundle identity, ArrayList<Bundle> page, String owner, ScaleRegistry scales,
            Object companion, Object database) throws Exception {
        if (!options.getBoolean(Config.SCALE_EXPORT, false)) return false;
        if (!owner.equals(account.current()) || database != dbInstance.invoke(companion) || !scales.equals(availableScales(owner))) {
            SyncProvider.call(app, "scale_source_session", null, identity(null, null));
            return false;
        }
        var batch = new Bundle(identity);
        batch.putLong("generation", choice.getLong("generation"));
        batch.putParcelableArrayList("page", page);
        return SyncProvider.call(app, "scale_offer", null, batch) != null;
    }

    private ScaleRegistry availableScales(String owner) {
        if (!owner.equals(visibleOwner) || android.os.SystemClock.elapsedRealtime() >= visibleUntil) {
            visible = Map.of();
            visibleOwner = null;
        }
        var eco = scan(ecoManager, model -> {
            if (isScale == null) throw new NoSuchMethodException("isScale");
            return Boolean.TRUE.equals(isScale.invoke(null, model));
        });
        var rn = rnManager == null ? null : scan(rnManager, null);
        String report = "eco=" + eco.summary() + ", rn=" + (rn == null ? "unsupported" : rn.summary())
                + ", visibleS200=" + visible.size();
        if (!report.equals(lastReport)) {
            DiagnosticLog.health("scale_registry", report);
            lastReport = report;
        }
        return rn == null ? eco.registry() : eco.registry().withS200(rn.registry());
    }

    private ScaleRegistry.Scan scan(DeviceManager manager, ScaleRegistry.Classifier classifier) {
        try {
            return ScaleRegistry.scan(manager == null ? null : manager.instance(), classifier, visible);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return new ScaleRegistry.Scan(ScaleRegistry.UNAVAILABLE, -1, -1);
        }
    }

    private List<?> measurements(Object database, Set<String> devices) throws Exception {
        Object dao = Reflect.invoke(database, "weightRecordDao", NONE);
        long now = System.currentTimeMillis() / 1000;
        var arguments = new ArrayList<Object>(devices);
        arguments.add(now - ScaleExchange.HISTORY_SECONDS);
        arguments.add(now + 60);
        String placeholders = String.join(",", Collections.nCopies(devices.size(), "?"));
        String sql = "SELECT * FROM weight_item_record WHERE key='weight' AND isDeleted=0 AND sid IN ("
            + placeholders + ") AND time BETWEEN ? AND ? ORDER BY time DESC,sid DESC LIMIT " + ScaleExchange.MAX_RECORDS;
        Object rows = query.invoke(dao, sqlQuery.newInstance(sql, arguments.toArray()));
        if (!(rows instanceof List<?> list)) throw new IllegalStateException("Weight query unavailable");
        return list;
    }

    private ScaleSample sample(Object entity, String user, String sid, boolean includeComposition) throws Exception {
        Object item = convertItem.invoke(Reflect.field(itemEntityUtil, "INSTANCE").get(null), entity, null);
        if (item == null) return null;
        long time = ((Number) Reflect.invoke(entity, "getTime", NONE)).longValue();
        int offset = ((Number) Reflect.invoke(entity, "getZoneOffsetInSec", NONE)).intValue();
        return ScaleSample.create(user + "\n" + sid, time, offset, number(item, "getWeight"),
            includeComposition ? number(item, "getBodyFatRate") : Double.NaN,
            includeComposition ? number(item, "getFatMass") : Double.NaN,
            includeComposition ? number(item, "getSkeletalMuscleMass") : Double.NaN);
    }

    private static double number(Object item, String property) throws Exception {
        Object value = Reflect.invoke(item, property, NONE);
        return value instanceof Number number ? number.doubleValue() : Double.NaN;
    }
}
