package io.github.watchsync;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

final class Watch7MediaRoutes {
    private static final long AFFECTED_VERSION = 126121551L;
    private static final String PROVIDER =
        "com.samsung.android.companionservice.mediacontrol.CompanionClientRouteProviderImpl";

    private Watch7MediaRoutes() {}

    static boolean needsFallback(String pkg, long versionCode, int sdk, Predicate<String> granted) {
        return WatchPlugins.WATCH7.equals(pkg) && versionCode == AFFECTED_VERSION && sdk >= 36
            && !granted.test(Manifest.permission.BLUETOOTH_PRIVILEGED);
    }

    static Method identityLookup(Class<?> provider) throws NoSuchMethodException {
        Method lookup = provider.getDeclaredMethod("identityAddressOrNull", BluetoothDevice.class);
        int modifiers = lookup.getModifiers();
        if (lookup.getReturnType() != String.class || !Modifier.isPrivate(modifiers) || Modifier.isStatic(modifiers)) {
            throw new NoSuchMethodException("Unexpected Watch7 identityAddressOrNull signature");
        }
        return lookup;
    }

    static void install(WatchModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> provider = Reflect.type(loader, PROVIDER);
        AtomicBoolean reported = new AtomicBoolean();
        module.hook(identityLookup(provider)).intercept(chain -> {
            if (reported.compareAndSet(false, true)) {
                Log.i("WatchSync", "Watch7 media routes: using ordinary Bluetooth addresses");
            }
            return null;
        });
        WatchModule.safely("Watch7 media route callers", () -> {
            for (Method caller : provider.getDeclaredMethods()) {
                switch (caller.getName()) {
                    case "collapseDevicesByIdentityAddress", "identityAddressFor", "provideAdditionalClientRoutes$lambda$6" ->
                        module.deoptimize(caller);
                }
            }
        });
    }
}
