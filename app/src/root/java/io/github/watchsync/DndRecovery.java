package io.github.watchsync;

import java.util.Collection;
import java.util.function.Function;

final class DndRecovery {
    static final String SETTINGS_INFO = "/w_module_sec_watch_setting/info/setting_info_req";
    static final long REQUEST_MS = 15_000;
    static final long RESPONSE_MS = 12_000;
    static final long AUTO_INTERVAL_MS = 10 * 60_000L;
    static final long FAST_INTERVAL_MS = 2 * 60_000L;
    private static final long CLOCK_SKEW_MS = 2_000;
    static final int MIN_BATTERY = 20;

    interface Sender {
        Object send(String node, String path, byte[] data) throws Exception;
    }

    record Query(String node, long started, boolean automatic) {}

    private Query pending;
    private long dispatchedAt = -1;
    private boolean submitted;
    private long lastActivity = -1;
    private long interval = AUTO_INTERVAL_MS;
    private long nextManual;

    static String target(Object nodes, Function<Object, String> nodeId) {
        if (!(nodes instanceof Collection<?> peers) || peers.size() != 1) return null;
        String node = nodeId.apply(peers.iterator().next());
        return node == null || node.isBlank() ? null : node;
    }

    static boolean batteryReady(boolean connected, int level, long stamp, long now) {
        return level >= MIN_BATTERY && WatchBatteryBridge.isFreshBattery(connected, level, stamp, now);
    }

    synchronized void postpone(long now) {
        lastActivity = now;
    }

    synchronized void setFast(boolean fast) {
        interval = fast ? FAST_INTERVAL_MS : AUTO_INTERVAL_MS;
    }

    synchronized boolean ready(boolean automatic, long now) {
        if (pending != null) return false;
        if (!automatic) return now >= nextManual;
        return lastActivity < 0 || now - lastActivity >= interval;
    }

    synchronized Query begin(String node, boolean automatic, long now) {
        if (node == null || node.isBlank() || !ready(automatic, now)) return null;
        postpone(now);
        nextManual = now + REQUEST_MS;
        pending = new Query(node, now, automatic);
        return pending;
    }

    boolean send(Query query, long now, Sender sender) throws Exception {
        synchronized (this) {
            if (!current(query, now) || dispatchedAt >= 0) return false;
            dispatchedAt = now;
        }
        Object result = sender.send(query.node(), SETTINGS_INFO, new byte[0]);
        synchronized (this) {
            if (pending != query || !(result instanceof Integer requestId) || requestId == -1) return false;
            submitted = true;
            return true;
        }
    }

    synchronized boolean current(Query query, long now) {
        return query != null && pending == query && now >= query.started() && now - query.started() < RESPONSE_MS;
    }

    synchronized boolean finish(Query query) {
        if (query == null || query != pending) return false;
        pending = null;
        dispatchedAt = -1;
        submitted = false;
        return true;
    }

    synchronized boolean received(String node, long sent, long wallTime, long now) {
        Query query = pending;
        return current(query, now) && submitted && now >= dispatchedAt && query.node().equals(node)
            && ManualDnd.fresh(sent, wallTime) && wallTime - sent <= now - dispatchedAt + CLOCK_SKEW_MS
            && finish(query);
    }

    synchronized boolean automaticPending() {
        return pending != null && pending.automatic();
    }

    synchronized boolean cancel(long now) {
        postpone(now);
        return finish(pending);
    }
}
