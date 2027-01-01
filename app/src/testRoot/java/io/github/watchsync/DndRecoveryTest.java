package io.github.watchsync;

import java.util.List;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.*;

public class DndRecoveryTest {
    private static final long WALL = 1_800_000_000_000L;
    private final DndRecovery recovery = new DndRecovery();

    @Test public void onlyUsesSingleStableWatchAndDoesNotResetPhoneDelivery() {
        assertNull(DndRecovery.target(null, Object::toString));
        assertNull(DndRecovery.target(List.of(), Object::toString));
        assertNull(DndRecovery.target(List.of("one", "two"), Object::toString));
        assertNull(DndRecovery.target(List.of("one"), node -> null));
        assertNull(DndRecovery.target(List.of(" "), Object::toString));
        assertEquals("one", DndRecovery.target(List.of("one"), Object::toString));
        DndDelivery delivery = new DndDelivery();
        var state = new WearBridge.DndState(1, 0, 0);
        assertNull(delivery.singlePeer());
        delivery.begin(state, Set.of("one", "two"), false, null);
        delivery.published();
        assertNull(delivery.singlePeer());
        delivery.begin(state, Set.of("one"), false, null);
        assertNull(delivery.singlePeer());
        delivery.published();
        var query = recovery.begin(delivery.singlePeer(), false, 0);
        assertEquals("one", query.node());
        assertEquals(DndDelivery.Action.SKIP, delivery.begin(state, Set.of("one"), false, null));
        assertEquals(DndDelivery.Action.SEND, delivery.begin(state, Set.of("one"), true, null));
        delivery.failed();
        assertNull(delivery.singlePeer());
    }

    @Test public void oneEmptySettingsMessageIsNotAWristCommandOrAcknowledgement() throws Exception {
        var query = recovery.begin("one", false, 100);
        assertFalse(recovery.received("one", WALL, WALL, 101));
        assertTrue(recovery.send(query, 102, (node, path, data) -> {
            assertEquals("one", node);
            assertEquals("/w_module_sec_watch_setting/info/setting_info_req", path);
            assertNotEquals(WearBridge.DND_PATH, path);
            assertNotEquals(WearBridge.DND_SYNC_PATH, path);
            assertArrayEquals(new byte[0], data);
            return 128;
        }));
        assertFalse(recovery.send(query, 103, (node, path, data) -> { throw new AssertionError(); }));
        assertTrue(recovery.current(query, 104));
        assertFalse(recovery.ready(false, 105));
        assertTrue(recovery.finish(query));
        assertFalse(recovery.received("one", WALL, WALL, 107));
    }

    @Test public void missingOrInvalidMessageIdIsNotSuccess() throws Exception {
        for (Object result : new Object[]{null, -1, true, "id"}) {
            var attempt = new DndRecovery();
            var query = attempt.begin("one", false, 10);
            assertFalse(attempt.send(query, 11, (node, path, data) -> result));
            assertFalse(attempt.received("one", WALL, WALL, 12));
            assertTrue(attempt.finish(query));
            assertFalse(attempt.ready(true, 12));
        }
    }

    @Test public void lateSubmissionCannotConfirmAnotherQueryForTheSameWatch() throws Exception {
        var first = recovery.begin("one", false, 0);
        assertFalse(recovery.send(first, 1, (node, path, data) -> {
            assertFalse(recovery.received(node, WALL, WALL, 10));
            assertTrue(recovery.cancel(20));
            assertNotNull(recovery.begin(node, false, DndRecovery.REQUEST_MS));
            return 75;
        }));
        assertFalse(recovery.received("one", WALL, WALL, DndRecovery.REQUEST_MS + 5));
        assertFalse(recovery.finish(first));
    }

    @Test public void failedSendCannotBeCorrelatedWithANaturalChange() {
        var query = recovery.begin("one", false, 100);
        assertThrows(java.io.IOException.class, () -> recovery.send(query, 101, (node, path, data) -> {
            throw new java.io.IOException();
        }));
        assertFalse(recovery.received("one", WALL, WALL, 102));
        assertTrue(recovery.finish(query));
    }

    @Test public void onlyFreshCommandsFromTheExpectedPeerCountDuringTheWindow() throws Exception {
        var query = recovery.begin("one", true, 1_000);
        assertTrue(recovery.send(query, 1_001, (node, path, data) -> 0));
        assertFalse(recovery.received("two", WALL, WALL, 1_200));
        assertFalse(recovery.received("one", 0, WALL, 1_200));
        assertFalse(recovery.received("one", WALL - 15_001, WALL, 1_200));
        assertFalse(recovery.received("one", WALL - 6_000, WALL, 1_200));
        assertFalse(recovery.received("one", WALL, WALL, 1_000));
        assertFalse(recovery.received("one", WALL + 5_001, WALL, 1_200));
        assertTrue(recovery.received("one", WALL - 500, WALL, 1_250));
        assertFalse(recovery.received("one", WALL, WALL, 1_260));
        assertFalse(recovery.finish(query));
    }

    @Test public void timeoutOrCancellationCannotFinishANewerQuery() throws Exception {
        var old = recovery.begin("one", false, 0);
        assertTrue(recovery.send(old, 1, (node, path, data) -> 1));
        assertFalse(recovery.received("one", WALL, WALL, DndRecovery.RESPONSE_MS));
        assertTrue(recovery.cancel(DndRecovery.RESPONSE_MS));
        assertNull(recovery.begin("one", false, DndRecovery.REQUEST_MS - 1));
        var next = recovery.begin("two", false, DndRecovery.REQUEST_MS);
        assertFalse(recovery.finish(old));
        assertFalse(recovery.send(old, DndRecovery.REQUEST_MS, (node, path, data) -> { throw new AssertionError(); }));
        assertTrue(recovery.current(next, DndRecovery.REQUEST_MS + 1));
        assertTrue(recovery.cancel(DndRecovery.REQUEST_MS + 2));
        assertFalse(recovery.send(next, DndRecovery.REQUEST_MS + 3, (node, path, data) -> { throw new AssertionError(); }));
    }

    @Test public void phoneOrWatchActivityDefersAutomaticQueriesAndManualUseIsBounded() {
        long interval = 600_000L;
        recovery.postpone(100);
        assertNull(recovery.begin("one", true, 100 + interval - 1));
        assertNotNull(recovery.begin("one", true, 100 + interval));
        assertTrue(recovery.automaticPending());
        assertNull(recovery.begin("one", false, 100 + interval));
        recovery.cancel(interval + 120);
        assertFalse(recovery.automaticPending());
        assertNull(recovery.begin("one", true, interval * 2 + 119));
        assertNotNull(recovery.begin("one", false, interval * 2 + 119));
        assertFalse(recovery.automaticPending());
        recovery.cancel(interval * 2 + 120);
        assertFalse(recovery.ready(true, interval * 2 + 121));
    }

    @Test public void changingSpeedUsesTheLastActivityWithoutResettingTheTimer() {
        recovery.postpone(100);
        assertFalse(recovery.ready(true, 120_100));
        recovery.setFast(true);
        assertNull(recovery.begin("one", true, 120_099));
        var query = recovery.begin("one", true, 120_100);
        assertNotNull(query);
        assertFalse(recovery.ready(true, 300_000));
        assertTrue(recovery.finish(query));
        assertTrue(recovery.ready(true, 240_100));
        recovery.setFast(false);
        assertFalse(recovery.ready(true, 720_099));
        assertTrue(recovery.ready(true, 720_100));
    }

    @Test public void fastRecoveryStillDefersAfterWatchActivityAndManualQueries() {
        recovery.setFast(true);
        assertNotNull(recovery.begin("one", false, 100));
        assertTrue(recovery.cancel(500));
        assertNull(recovery.begin("one", false, 15_099));
        assertFalse(recovery.ready(true, 120_499));
        assertTrue(recovery.ready(true, 120_500));
    }

    @Test public void automaticQueriesNeedRecentConnectedBatteryAndAtLeastTwentyPercent() {
        assertTrue(DndRecovery.batteryReady(true, 20, WALL, WALL));
        assertFalse(DndRecovery.batteryReady(true, 19, WALL, WALL));
        assertFalse(DndRecovery.batteryReady(true, -1, WALL, WALL));
        assertFalse(DndRecovery.batteryReady(true, 101, WALL, WALL));
        assertFalse(DndRecovery.batteryReady(false, 92, WALL, WALL));
        assertFalse(DndRecovery.batteryReady(true, 92, WALL - WatchBatteryBridge.MAX_AGE_MS - 1, WALL));
    }

    @Test public void uiSeparatesSubmittingReceivingAndReadingBack() {
        assertTrue(WatchSyncFacade.dndRecoveryLabel("requested", 1).contains("联系"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("submitted", 1).contains("等待"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("submitted", 30_000).contains("未收到"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("received", 1).contains("核对"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("verified", 1).contains("指令一致"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("mismatch", 1).contains("不一致"));
        assertTrue(WatchSyncFacade.dndRecoveryLabel("no_update", 1).contains("未收到"));
    }
}
