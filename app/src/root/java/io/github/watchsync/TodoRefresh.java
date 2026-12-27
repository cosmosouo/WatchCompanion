package io.github.watchsync;

final class TodoRefresh {
    static final long CHECK_MS = 45_000;
    private static final long RECONCILE_MS = 10 * 60_000;
    private static final int MAX_FAILURES = 4;
    private Object peer;
    private boolean handshake;
    private boolean dirty;
    private boolean running;
    private int failures;
    private long nextCheck;

    enum Action { IDLE, HANDSHAKE, MERGE }

    synchronized void changed() {
        dirty = true;
        if (failures >= MAX_FAILURES) {
            failures = 0;
            nextCheck = 0;
        }
    }

    synchronized Action begin(Object endpoint, boolean pending, long now) {
        if (running) {
            if (endpoint != peer) peer = null;
            return Action.IDLE;
        }
        if (peer != endpoint) {
            peer = endpoint;
            handshake = endpoint != null;
            dirty = handshake;
            failures = 0;
            nextCheck = 0;
        }
        if (peer == null || failures >= MAX_FAILURES) return Action.IDLE;
        if (now < nextCheck && (failures > 0 || (!dirty && !pending))) return Action.IDLE;
        running = true;
        dirty = false;
        return handshake ? Action.HANDSHAKE : Action.MERGE;
    }

    synchronized void finish(Object endpoint, boolean success, long now) {
        running = false;
        if (endpoint != peer) return;
        if (success) {
            handshake = false;
            failures = 0;
            nextCheck = now + RECONCILE_MS;
        } else {
            nextCheck = now + (CHECK_MS << failures);
            failures++;
        }
    }
}
