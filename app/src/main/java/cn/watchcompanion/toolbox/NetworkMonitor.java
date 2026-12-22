package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Tracks Android metered network state and download network preferences. */
final class NetworkMonitor {
    static final String PREF_METERED_PROMPT = "download.meteredPrompt";
    static final String PREF_ONLY_UNMETERED = "download.onlyUnmetered";

    interface Listener {
        void onMeteredChanged(boolean metered);
    }

    /** Package-private test override so unit tests can simulate metered transitions deterministically. */
    static volatile Boolean testMeteredOverride;

    private final ConnectivityManager connectivity;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private ConnectivityManager.NetworkCallback callback;
    private volatile Boolean lastMetered;

    NetworkMonitor(Context context) {
        Context app = context.getApplicationContext();
        this.connectivity = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.prefs = app.getSharedPreferences("watch", Context.MODE_PRIVATE);
    }

    boolean isMetered() {
        Boolean override = testMeteredOverride;
        if (override != null) return override;
        if (connectivity == null) return false;
        try {
            return connectivity.getActiveNetwork() != null && connectivity.isActiveNetworkMetered();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    boolean meteredPromptEnabled() {
        return prefs.getBoolean(PREF_METERED_PROMPT, true);
    }

    void setMeteredPromptEnabled(boolean enabled) {
        prefs.edit().putBoolean(PREF_METERED_PROMPT, enabled).apply();
    }

    boolean onlyUnmeteredEnabled() {
        return prefs.getBoolean(PREF_ONLY_UNMETERED, false);
    }

    void setOnlyUnmeteredEnabled(boolean enabled) {
        prefs.edit().putBoolean(PREF_ONLY_UNMETERED, enabled).apply();
    }

    boolean shouldPauseForMetered() {
        return onlyUnmeteredEnabled() && isMetered();
    }

    boolean shouldConfirmBeforeDownload() {
        return isMetered() && !onlyUnmeteredEnabled() && meteredPromptEnabled();
    }

    void addListener(Listener listener) {
        if (listener == null) return;
        listeners.addIfAbsent(listener);
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    void start() {
        if (connectivity == null || callback != null) return;
        callback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) { dispatch(); }
            @Override public void onLost(Network network) { dispatch(); }
            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) { dispatch(); }
        };
        try {
            connectivity.registerDefaultNetworkCallback(callback);
        } catch (RuntimeException ignored) {
            callback = null;
        }
    }

    void stop() {
        if (connectivity != null && callback != null) {
            try { connectivity.unregisterNetworkCallback(callback); }
            catch (RuntimeException ignored) {}
            callback = null;
        }
    }

    void notifyNow() {
        dispatch();
    }

    private void dispatch() {
        boolean current = isMetered();
        Boolean prev = lastMetered;
        if (prev != null && prev == current) return;
        lastMetered = current;
        for (Listener listener : listeners) {
            listener.onMeteredChanged(current);
        }
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0) return "未知大小";
        if (bytes < 1024L * 1024L) {
            return Math.max(1L, bytes / 1024L) + " KB";
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
