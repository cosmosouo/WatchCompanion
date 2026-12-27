package io.github.watchsync;

import android.content.Context;
import android.os.Handler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class SamsungHealthStore implements AutoCloseable {
    private static final String API = "com.samsung.android.sdk.healthdata.";
    private static final Class<?>[] NONE = {};
    private final ClassLoader loader;
    private final Class<?> storeType;
    private final Object store;
    private final AtomicBoolean connected = new AtomicBoolean();
    private final CountDownLatch connection = new CountDownLatch(1);
    private Object resolver;
    private Method read, await;

    SamsungHealthStore(Context app, ClassLoader loader) throws ReflectiveOperationException {
        this.loader = loader;
        storeType = Reflect.type(loader, API + "HealthDataStore");
        Class<?> listener = Reflect.type(loader, API + "HealthDataStore$ConnectionListener");
        Object callbacks = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "WatchSync HealthDataStore";
                case "onConnected": connected.set(true); break;
                case "onConnectionFailed", "onDisconnected": connected.set(false); break;
                default: return null;
            }
            connection.countDown();
            return null;
        });
        store = storeType.getConstructor(Context.class, listener).newInstance(app, callbacks);
    }

    boolean connect() throws ReflectiveOperationException, InterruptedException {
        storeType.getMethod("connectService").invoke(store);
        if (!connection.await(5, TimeUnit.SECONDS) || !connected.get()) return false;
        Class<?> type = Reflect.type(loader, API + "HealthDataResolver");
        resolver = type.getConstructor(storeType, Handler.class).newInstance(store, null);
        read = type.getMethod("read", Reflect.type(loader, API + "HealthDataResolver$ReadRequest"));
        await = Reflect.type(loader, API + "HealthResultHolder").getMethod("await");
        return true;
    }

    record Devices(Set<String> watches, Set<String> mobiles, int total, int invalid) {}

    Devices devices(Set<String> category) throws ReflectiveOperationException {
        Class<?> manager = Reflect.type(loader, API + "HealthDeviceManager");
        Object devices = manager.getMethod("getAllDevices").invoke(manager.getConstructor(storeType).newInstance(store));
        int mobile = Reflect.type(loader, API + "HealthDevice").getField("GROUP_MOBILE").getInt(null);
        return classify(devices, mobile, category);
    }

    static Set<String> watches(Object devices, int mobile) throws ReflectiveOperationException {
        return classify(devices, mobile, Set.of()).watches();
    }

    static Devices classify(Object devices, int mobile, Set<String> category) throws ReflectiveOperationException {
        if (devices instanceof Object[] array) devices = Arrays.asList(array);
        if (!(devices instanceof Iterable<?> list)) return new Devices(Set.of(), Set.of(), 0, 1);
        Set<String> watches = new HashSet<>();
        Set<String> mobiles = new HashSet<>();
        int total = 0, invalid = 0;
        for (Object device : list) {
            total++;
            try {
                if (device == null || !(Reflect.invoke(device, "getUuid", NONE) instanceof String id) || id.isBlank()
                        || !(Reflect.invoke(device, "getGroup", NONE) instanceof Number group)) {
                    invalid++;
                    continue;
                }
                if (group.intValue() == mobile) {
                    mobiles.add(id);
                    continue;
                }
                String manufacturer = (String) Reflect.invoke(device, "getManufacturer", NONE);
                String model = (String) Reflect.invoke(device, "getModel", NONE);
                if (HealthSamples.samsungWatch(manufacturer, model, category.contains(id))) watches.add(id);
            } catch (NoSuchMethodException | ClassCastException unsupported) {
                invalid++;
            }
        }
        watches.removeAll(mobiles);
        return new Devices(Set.copyOf(watches), Set.copyOf(mobiles), total, invalid);
    }

    Object read(Object request) throws ReflectiveOperationException {
        if (!connected.get()) throw new IllegalStateException("Samsung Health disconnected");
        return await.invoke(read.invoke(resolver, request));
    }

    @Override public void close() {
        try {
            storeType.getMethod("disconnectService").invoke(store);
        } catch (ReflectiveOperationException | RuntimeException ignored) { }
    }
}
