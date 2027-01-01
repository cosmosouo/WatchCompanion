package io.github.watchsync;

import static org.junit.Assert.*;
import java.util.Set;
import org.junit.Test;

public class WatchLinkTest {
    @Test public void watchNameRequiresASingleNamedNode() {
        class Node {
            public String getDisplayName() { return "  运动手表  "; }
        }
        assertEquals("运动手表", WearWire.singleNodeName(Set.of(new Node())));
        assertEquals("", WearWire.singleNodeName(Set.of(new Node(), new Node())));
        assertEquals("", WearWire.singleNodeName(Set.of(new Object())));
        assertEquals("", WearWire.singleNodeName(Set.of()));
    }

    @Test public void liveLinkReflectsOnlyKnownFreshPluginStates() {
        assertEquals("connected", WatchLink.freshState("connected", 2000, 4000));
        assertEquals("disconnected", WatchLink.freshState("disconnected", 2000, 4000));
        assertEquals("unavailable", WatchLink.freshState("connected", 2000, 102_001));
        assertEquals("unavailable", WatchLink.freshState("connected", 5000, 4000));
        assertEquals("unavailable", WatchLink.freshState("connected", 0, 4000));
        assertEquals("unverified", WatchLink.freshState("unverified", 2000, 4000));
    }

    @Test public void checksThatAReachableNodeAdvertisesAClockCapability() {
        assertEquals("connected", WatchLink.transportState(Set.of("watch", "other"), Set.of("watch")));
        assertEquals("unverified", WatchLink.transportState(Set.of("other"), Set.of("watch")));
        assertEquals("unverified", WatchLink.transportState(Set.of("other"), Set.of()));
        assertEquals("disconnected", WatchLink.transportState(Set.of(), Set.of("watch")));
    }
}
