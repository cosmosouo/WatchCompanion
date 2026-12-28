package io.github.watchsync;

import android.annotation.SuppressLint;
import android.content.SharedPreferences;
import java.util.Set;

/** Gives each published version of a Xiaomi alarm its own watch ID. */
final class AlarmIdentity {
    private static final int FIRST = 1_650_000_000;
    private static final int END = 1_750_000_000;
    private static final int RECOVERY_BATCH = 16;
    private final SharedPreferences storage;
    private boolean writeFailed;

    AlarmIdentity(SharedPreferences storage) { this.storage = storage; }

    static boolean owns(int watchId) { return watchId >= FIRST && watchId < END; }

    synchronized int nextId() {
        return writeFailed ? -1 : storage.getInt("next", FIRST);
    }

    static boolean issued(int watchId, int nextId) {
        return owns(watchId) && watchId < nextId && nextId <= END;
    }

    static int recoverRetired(int checkpoint, int nextId, Set<Integer> current, Set<Integer> pending) {
        int start = checkpoint >= FIRST && checkpoint <= nextId ? checkpoint : FIRST;
        if (!issued(start, nextId)) return checkpoint;
        int available = RECOVERY_BATCH;
        for (int id : pending) {
            if (issued(id, nextId) && !current.contains(id) && --available == 0) return checkpoint;
        }
        int limit = Math.min(start + available, nextId);
        for (int id = start; id < limit; id++) {
            if (!current.contains(id)) pending.add(id);
        }
        return limit;
    }

    synchronized boolean acceptWatchEdit(int watchId, String version) {
        int phoneId = phoneId(watchId);
        if (phoneId < 0) return false;
        remember(storage.edit().putString("version:" + phoneId, version));
        return !writeFailed;
    }

    synchronized int getOrCreate(int phoneId, String version) {
        if (phoneId < 0 || writeFailed) return -1;
        int known = currentId(phoneId);
        if (owns(known) && version.equals(storage.getString("version:" + phoneId, null))) return known;
        int next = storage.getInt("next", FIRST);
        if (!owns(next)) return -1;
        var change = storage.edit().putInt("next", next + 1).putInt("row:" + phoneId, next)
            .putInt("watch:" + next, phoneId).putString("version:" + phoneId, version);
        if (owns(known)) change.remove("watch:" + known);
        remember(change);
        return writeFailed ? -1 : next;
    }

    synchronized void invalidate(int phoneId) {
        int previous = storage.getInt("row:" + phoneId, -1);
        if (owns(previous)) remember(storage.edit().remove("row:" + phoneId).remove("watch:" + previous)
            .remove("version:" + phoneId));
    }

    synchronized int currentId(int phoneId) {
        return writeFailed ? -1 : storage.getInt("row:" + phoneId, -1);
    }

    synchronized boolean matches(int watchId, String version) {
        int id = phoneId(watchId);
        return id >= 0 && version.equals(storage.getString("version:" + id, null));
    }

    synchronized int phoneId(int watchId) {
        if (!owns(watchId) || writeFailed) return -1;
        int id = storage.getInt("watch:" + watchId, -1);
        return id >= 0 && storage.getInt("row:" + id, -1) == watchId ? id : -1;
    }

    @SuppressLint("ApplySharedPref")
    private void remember(SharedPreferences.Editor change) {
        if (!change.commit()) writeFailed = true;
    }
}
