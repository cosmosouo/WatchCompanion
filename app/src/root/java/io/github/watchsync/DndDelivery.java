package io.github.watchsync;

import java.util.Set;

final class DndDelivery {
    enum Action { SKIP, WAIT, SEND }
    record Retry(long revision, int delaySeconds) {}

    private WearBridge.DndState state;
    private Set<String> peers = Set.of();
    private int attempt;
    private long revision;
    private boolean retryPending;
    private boolean published;

    void reset() {
        revision++;
        state = null;
        peers = Set.of();
        attempt = 0;
        retryPending = false;
        published = false;
    }

    Action begin(WearBridge.DndState next, Set<String> connected, boolean force, Retry retry) {
        if (retry != null && !pending(retry)) return Action.SKIP;
        if (force || !next.equals(state) || !peers.equals(connected)) {
            reset();
            state = next;
            peers = Set.copyOf(connected);
        } else if (retry == null) {
            return Action.SKIP;
        }
        if (peers.isEmpty()) return Action.WAIT;
        retryPending = false;
        attempt++;
        return Action.SEND;
    }

    int attempt() { return attempt; }

    void published() { published = true; }

    String singlePeer() {
        return published && peers.size() == 1 ? peers.iterator().next() : null;
    }

    Retry failed() {
        published = false;
        if (attempt < 1 || attempt >= 3 || retryPending) return null;
        retryPending = true;
        return new Retry(++revision, attempt == 1 ? 2 : 6);
    }

    boolean pending(Retry retry) {
        return retryPending && retry.revision() == revision;
    }

    void watchRequest() {
        if (retryPending) reset();
    }
}
