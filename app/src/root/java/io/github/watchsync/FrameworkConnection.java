package io.github.watchsync;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pure-Java LSPosed API 102 XposedService binding holder. */
final class FrameworkConnection implements XposedServiceHelper.OnServiceListener {
    static final class Binding {
        final XposedService service;
        final int apiVersion;
        final Set<String> scope;
        final SharedPreferences preferences;
        final SharedPreferences pairingPreferences;

        Binding(XposedService service, int apiVersion, Set<String> scope,
                SharedPreferences preferences, SharedPreferences pairingPreferences) {
            this.service = service;
            this.apiVersion = apiVersion;
            this.scope = Collections.unmodifiableSet(new HashSet<>(scope));
            this.preferences = preferences;
            this.pairingPreferences = pairingPreferences;
        }
    }

    private static final FrameworkConnection INSTANCE = new FrameworkConnection();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile boolean registered;
    private static volatile Binding binding;

    private FrameworkConnection() {}

    static void connect() {
        if (registered) return;
        registered = true;
        try {
            XposedServiceHelper.registerListener(INSTANCE);
        } catch (Throwable ignored) {
            // Safe fallback when LSPosed service is absent or under JVM/Robolectric tests.
        }
    }

    static void addListener(Runnable listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(Runnable listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    static Binding getBinding() {
        return binding;
    }

    static void refreshScope() {
        Binding old = binding;
        if (old == null) return;
        try {
            binding = new Binding(old.service, old.apiVersion, new HashSet<>(old.service.getScope()),
                    old.preferences, old.pairingPreferences);
            notifyListeners();
        } catch (Throwable ignored) {}
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Runnable listener : LISTENERS) listener.run();
        });
    }

    @Override
    public void onServiceBind(XposedService service) {
        try {
            int api = service.getApiVersion();
            if (api < 102) return;
            Binding connected = new Binding(service, api, new HashSet<>(service.getScope()),
                    service.getRemotePreferences(Config.PREFS),
                    service.getRemotePreferences(PairingPolicy.SETTINGS));
            MAIN.post(() -> {
                binding = connected;
                notifyListeners();
            });
        } catch (Throwable ignored) {}
    }

    @Override
    public void onServiceDied(XposedService service) {
        MAIN.post(() -> {
            Binding current = binding;
            if (current != null && current.service == service) {
                binding = null;
                notifyListeners();
            }
        });
    }
}
