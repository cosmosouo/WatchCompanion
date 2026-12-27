package io.github.watchsync;

import java.util.Collections;
import java.util.Set;

final class WatchLink {
    static final long MAX_AGE_MS = 100_000L;
    private WatchLink() {}

    static String freshState(String value, long stamp, long now) {
        if (stamp <= 0 || now < stamp || now - stamp > MAX_AGE_MS) return "unavailable";
        return "connected".equals(value) || "disconnected".equals(value) || "unverified".equals(value)
            ? value : "unavailable";
    }

    static String transportState(Set<String> connected, Set<String> clockPeers) {
        if (connected.isEmpty()) return "disconnected";
        return Collections.disjoint(connected, clockPeers) ? "unverified" : "connected";
    }
}
