package io.github.watchsync;

import java.util.Set;
import org.junit.Test;

import static io.github.watchsync.DndDelivery.Action.*;
import static org.junit.Assert.*;

public class DndDeliveryTest {
    private static final WearBridge.DndState ON = new WearBridge.DndState(2, 0, 0);
    private static final WearBridge.DndState OFF = new WearBridge.DndState(1, 0, 0);
    private static final Set<String> WATCH = Set.of("first");
    private final DndDelivery delivery = new DndDelivery();

    @Test public void publishingOnceDoesNotRequireAnAcknowledgementOrPeriodicResend() {
        assertEquals(SEND, delivery.begin(ON, WATCH, false, null));
        assertEquals(SKIP, delivery.begin(ON, WATCH, false, null));
        assertEquals(SEND, delivery.begin(ON, WATCH, true, null));
        assertEquals(SEND, delivery.begin(new WearBridge.DndState(2, 15, 500), WATCH, false, null));
    }

    @Test public void writeFailureHasTwoBoundedRetriesEvenAcrossReconciliations() {
        assertEquals(SEND, delivery.begin(ON, WATCH, false, null));
        for (int delay : new int[]{2, 6}) {
            DndDelivery.Retry retry = delivery.failed();
            assertEquals(delay, retry.delaySeconds());
            assertTrue(delivery.pending(retry));
            assertNull(delivery.failed());
            assertEquals(SKIP, delivery.begin(ON, WATCH, false, null));
            assertEquals(SEND, delivery.begin(ON, WATCH, false, retry));
            assertFalse(delivery.pending(retry));
            assertEquals(SKIP, delivery.begin(ON, WATCH, false, retry));
        }
        assertEquals(3, delivery.attempt());
        assertNull(delivery.failed());
        assertNull(delivery.singlePeer());
        assertEquals(SKIP, delivery.begin(ON, WATCH, false, null));
        assertEquals(SEND, delivery.begin(OFF, WATCH, false, null));
        delivery.published();
        assertEquals("first", delivery.singlePeer());
        assertEquals(1, delivery.attempt());
    }

    @Test public void returningToPreviousStateAfterFailureStillPublishes() {
        assertEquals(SEND, delivery.begin(OFF, WATCH, false, null));
        assertEquals(SEND, delivery.begin(ON, WATCH, false, null));
        DndDelivery.Retry old = delivery.failed();
        assertEquals(SEND, delivery.begin(OFF, WATCH, false, null));
        assertEquals(SKIP, delivery.begin(ON, WATCH, false, old));
        assertEquals(SKIP, delivery.begin(OFF, WATCH, false, null));
    }

    @Test public void retryUsesFreshStateAndNewBudget() {
        delivery.begin(ON, WATCH, false, null);
        assertEquals(SEND, delivery.begin(OFF, WATCH, false, delivery.failed()));
        assertEquals(1, delivery.attempt());
        assertEquals(SKIP, delivery.begin(OFF, WATCH, false, null));
    }

    @Test public void offlineWaitsWithoutPollingAndReconnectSendsOnce() {
        delivery.begin(ON, WATCH, false, null);
        DndDelivery.Retry retry = delivery.failed();
        assertEquals(WAIT, delivery.begin(ON, Set.of(), false, null));
        assertFalse(delivery.pending(retry));
        assertNull(delivery.failed());
        assertEquals(SKIP, delivery.begin(ON, Set.of(), false, null));
        assertEquals(SEND, delivery.begin(ON, WATCH, false, null));
        assertEquals(SKIP, delivery.begin(ON, WATCH, false, null));
        assertEquals(SEND, delivery.begin(ON, Set.of("second"), false, null));
    }

    @Test public void disablingOrReceivingWatchRequestInvalidatesRetry() {
        delivery.begin(ON, WATCH, false, null);
        DndDelivery.Retry previous = delivery.failed();
        delivery.reset();
        assertEquals(SEND, delivery.begin(ON, WATCH, false, null));
        DndDelivery.Retry current = delivery.failed();
        assertFalse(delivery.pending(previous));
        assertTrue(delivery.pending(current));
        delivery.watchRequest();
        assertFalse(delivery.pending(current));
        assertEquals(SKIP, delivery.begin(ON, WATCH, false, current));
    }

    @Test public void queuedStatusDoesNotClaimWatchExecution() {
        assertTrue(WatchSyncFacade.dndStatusLabel("dnd_queued").contains("未知"));
        assertEquals("", WatchSyncFacade.dndStatusLabel("unknown"));
        String detail = "enabled=true timed=false source=change peers=1 attempt=2 ms=10";
        assertEquals(detail, DiagnosticLog.redact(detail));
    }
}
