package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Set;
import org.json.JSONObject;
import org.junit.Test;

public class WearBridgePolicyTest {
    @Test public void forwardsClockAlertsWithoutDependingOnSamsungClockNotificationToggle() {
        assertTrue(WearBridge.shouldForwardClockAlert(false, true));
        assertFalse(WearBridge.shouldForwardClockAlert(true, true));
        assertFalse(WearBridge.shouldForwardClockAlert(false, false));
    }

    @Test public void blocksPluginFromDisablingWatchBedtimeSyncWhileSleepSyncIsOn() {
        assertTrue(WearBridge.shouldBlockBedtimeSyncDisable(true, false));
        assertFalse(WearBridge.shouldBlockBedtimeSyncDisable(true, true));
        assertFalse(WearBridge.shouldBlockBedtimeSyncDisable(false, false));
        assertFalse(WearBridge.shouldBlockBedtimeSyncDisable(false, true));
    }

    @Test public void alarmPayloadUsesRingingSnoozeCountAndCustomDurationFormat() throws Exception {
        JSONObject row = new JSONObject()
            .put("id", WearBridge.WAKE_ID)
            .put("hour", 7)
            .put("minute", 30)
            .put("days", 31)
            .put("enabled", true)
            .put("label", "Wake up")
            .put("alert", 1700000000000L)
            .put("snooze_minutes", 5);
        JSONObject idle = WearBridge.alarmJson(row, false);
        assertEquals(0, idle.getInt("snzCount"));
        assertEquals(1, idle.getInt("snz"));
        assertEquals(3, idle.getInt("snzRepeat"));
        assertEquals(1005, idle.getInt("snzDuration"));

        JSONObject ringing = WearBridge.alarmJson(row, true);
        assertEquals(1, ringing.getInt("snzCount"));
        assertEquals(1005, ringing.getInt("snzDuration"));

        JSONObject fallback = new JSONObject(row.toString()).put("snooze_minutes", 0);
        assertEquals(1010, WearBridge.alarmJson(fallback, true).getInt("snzDuration"));
    }

    @Test public void ownsRingingAlarmAcceptsWakeAlarmWhenBedtimeSyncIsEnabled() {
        assertTrue(WearBridge.ownsRingingAlarm(WearBridge.WAKE_ID, false, true));
        assertFalse(WearBridge.ownsRingingAlarm(WearBridge.WAKE_ID, true, false));
        assertTrue(WearBridge.ownsRingingAlarm(1_650_000_001, true, false));
        assertFalse(WearBridge.ownsRingingAlarm(1_650_000_001, false, true));
        assertFalse(WearBridge.ownsRingingAlarm(42, true, true));
    }

    static final class ObfuscatedCapabilityJ {
        private final java.util.Set<String> nodes;
        ObfuscatedCapabilityJ(java.util.Set<String> nodes) { this.nodes = nodes; }
        public java.util.Set<String> j() { return nodes; }
    }

    static final class ObfuscatedCapabilityCustom {
        private final java.util.Set<String> nodes;
        ObfuscatedCapabilityCustom(java.util.Set<String> nodes) { this.nodes = nodes; }
        public java.util.Set<String> z9() { return nodes; }
    }

    @Test public void readsObfuscatedCapabilityNodesAndIncludesCameraInFallback() {
        java.util.Set<String> expected = java.util.Set.of("watch-node-1");
        assertEquals(expected, WearBridge.readCapabilityNodes(new ObfuscatedCapabilityJ(expected)));
        assertEquals(expected, WearBridge.readCapabilityNodes(new ObfuscatedCapabilityCustom(expected)));
        assertTrue(WearBridge.shouldFallbackCapability(WearBridge.ALARM_CAPABILITY));
        assertTrue(WearBridge.shouldFallbackCapability("/w_timer/capability"));
        assertTrue(WearBridge.shouldFallbackCapability(CameraProbe.WATCH_CAPABILITY));
        assertFalse(WearBridge.shouldFallbackCapability("/unrelated/capability"));
    }

    @Test public void buildsAlarmNotificationMapPayloadForConnectedWatchNodes() throws Exception {
        String payload = WearBridge.buildAlarmNotificationMapPayload(Set.of("e4161af3"));
        JSONObject json = new JSONObject(payload);
        JSONObject map = json.getJSONObject("noti_map");
        assertTrue(map.getBoolean("e4161af3"));
    }

    @Test public void parsesAlarmActionPayloadsAndAllowsWildcardWhenDeliveryMissing() throws Exception {
        assertEquals(-1, WearBridge.extractAlarmActionId("Stop alarm"));
        assertEquals(-1, WearBridge.extractAlarmActionId(""));
        assertEquals(1_650_000_004, WearBridge.extractAlarmActionId("1650000004"));
        String jsonIdPayload = new JSONObject().put("id", 1_650_000_004).toString();
        assertEquals(1_650_000_004, WearBridge.extractAlarmActionId(jsonIdPayload));

        long now = 1_700_000_000_000L;
        ClockStops.Delivery active = new ClockStops.Delivery(99L, now - 2_000L, 1_650_000_004, Set.of("node-1"));
        JSONObject withDelivery = WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "Stop alarm", "node-1", active, now, true, false);
        assertNotNull(withDelivery);
        assertEquals("alarm_dismiss", withDelivery.getString("op"));
        assertEquals(1_650_000_004, withDelivery.getInt("id"));
        assertEquals(99L, withDelivery.getLong("session"));

        JSONObject withoutDelivery = WearBridge.buildAlarmAlertCommand(
            "alarm_snooze", "Stop alarm", "node-1", null, now, true, false);
        assertNotNull(withoutDelivery);
        assertEquals("alarm_snooze", withoutDelivery.getString("op"));
        assertEquals(-1, withoutDelivery.getInt("id"));
        assertEquals(0L, withoutDelivery.getLong("session"));

        JSONObject withJsonId = WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", jsonIdPayload, "node-1", null, now, true, false);
        assertNotNull(withJsonId);
        assertEquals(1_650_000_004, withJsonId.getInt("id"));
        assertEquals(0L, withJsonId.getLong("session"));

        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "Stop alarm", "node-1", null, now, false, false));
        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "1650000004", "node-1", null, now, false, true));
    }
}
