package io.github.watchsync;

import static io.github.watchsync.TodoRefresh.Action.*;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class TodoRefreshTest {
    private final TodoRefresh refresh = new TodoRefresh();
    private final Object peer = new Object();

    @Test public void readinessChecksDoNotResendTheInitialSync() {
        assertEquals(IDLE, refresh.begin(null, true, 0));
        assertEquals(HANDSHAKE, refresh.begin(peer, false, 0));
        refresh.finish(peer, true, 10);
        for (long now = TodoRefresh.CHECK_MS; now < 600_000; now += TodoRefresh.CHECK_MS) {
            assertEquals(IDLE, refresh.begin(peer, false, now));
        }
        assertEquals(MERGE, refresh.begin(peer, false, 600_010));
        refresh.finish(peer, true, 600_011);
        assertEquals(MERGE, refresh.begin(peer, true, 600_012));
    }

    @Test public void changesDuringAMergeAreCoalescedButNotLost() {
        assertEquals(HANDSHAKE, refresh.begin(peer, false, 0));
        for (int index = 0; index < 64; index++) {
            refresh.changed();
            assertEquals(IDLE, refresh.begin(peer, true, index));
        }
        refresh.finish(peer, true, 80);
        assertEquals(MERGE, refresh.begin(peer, false, 81));
        refresh.finish(peer, true, 90);
        assertEquals(IDLE, refresh.begin(peer, false, 91));
    }

    @Test public void failuresBackOffAndStopUntilTheSourceChanges() {
        long now = 0;
        for (int attempt = 0; attempt < 4; attempt++) {
            assertEquals(HANDSHAKE, refresh.begin(peer, true, now));
            refresh.finish(peer, false, now);
            now += TodoRefresh.CHECK_MS << attempt;
            assertEquals(IDLE, refresh.begin(peer, true, now - 1));
        }
        assertEquals(IDLE, refresh.begin(peer, true, now + 600_000));
        refresh.changed();
        assertEquals(HANDSHAKE, refresh.begin(peer, false, now + 600_001));
    }

    @Test public void reconnectingTheSameBinderDuringSyncStillNeedsAHandshake() {
        assertEquals(HANDSHAKE, refresh.begin(peer, false, 0));
        assertEquals(IDLE, refresh.begin(null, false, 1));
        assertEquals(IDLE, refresh.begin(peer, false, 2));
        refresh.finish(peer, true, 3);
        assertEquals(HANDSHAKE, refresh.begin(peer, false, 4));
    }

    @Test public void disconnectOrReplacementCannotAcknowledgeTheNewPeer() {
        Object next = new Object();
        assertEquals(HANDSHAKE, refresh.begin(peer, false, 0));
        assertEquals(IDLE, refresh.begin(null, true, 1));
        assertEquals(IDLE, refresh.begin(next, true, 2));
        refresh.finish(peer, true, 3);
        assertEquals(HANDSHAKE, refresh.begin(next, false, 4));
        refresh.finish(next, true, 5);
        assertEquals(IDLE, refresh.begin(null, false, 6));
        assertEquals(HANDSHAKE, refresh.begin(next, false, 7));
    }
}
