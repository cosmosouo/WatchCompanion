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
    @Test public void dndChangesClearExpiredOrDisabledTimersAndIgnoreUnknownFilters() {
        assertNull(WearBridge.DndState.from(0, 15, 500, 200));
        assertEquals(new WearBridge.DndState(1, 0, 0), WearBridge.DndState.from(1, 15, 500, 200));
        assertEquals(new WearBridge.DndState(2, 15, 500), WearBridge.DndState.from(2, 15, 500, 200));
        assertEquals(new WearBridge.DndState(2, 0, 0), WearBridge.DndState.from(2, 15, 500, 500));
        assertEquals(new WearBridge.DndState(4, 0, 0), WearBridge.DndState.from(4, 0, 0, 200));
    }

    @Test public void acceptsToggleTimeAndDeleteForMirroredPhoneAlarmsOnly() throws Exception {
        int id = 1_650_000_004;
        String update = "/w_alarm/update";
        String delete = "/w_alarm/delete";
        JSONObject item = new JSONObject().put("id", id).put("active", false).put("alarmTime", 5);
        JSONObject toggle = WearBridge.alarmChange(update, item.toString());
        assertEquals(0, toggle.getInt("active"));
        assertEquals(5, toggle.getInt("time"));
        item.put("active", 1).put("alarmTime", 2359);
        assertEquals(2359, WearBridge.alarmChange(update, item.toString()).getInt("time"));
        assertEquals(id, WearBridge.alarmChange(delete, item.toString()).getInt("id"));
        assertEquals("delete", WearBridge.alarmChange(delete, String.valueOf(id)).getString("op"));
        assertNull(WearBridge.alarmChange(delete, "12"));
        assertNull(WearBridge.alarmChange(delete, String.valueOf(WearBridge.WAKE_ID)));
        assertNull(WearBridge.alarmChange("/w_alarm/deletewear", item.toString()));
        assertNull(WearBridge.alarmChange(update, item.put("alarmTime", 1260).toString()));
        assertNull(WearBridge.alarmChange(update, item.put("alarmTime", 100).put("active", 3).toString()));
    }

    @Test public void watch7ForwardedSwitchesAreNotTimeEdits() throws Exception {
        JSONObject edit = new JSONObject().put("item_id", 1_650_000_011).put("hour", 21).put("minute", 37)
            .put("is_saved", false).put("alarm_name", "private").put("alarm_repeat", 1);
        for (boolean enabled : new boolean[]{false, true}) {
            edit.put("alarm_activate", enabled);
            String payload = new JSONObject().put("action", "edit_alarm").put("extra", edit.toString()).toString();
            JSONObject command = WearBridge.alarmChange("/w_alarm/for_clock", payload);
            assertEquals("update", command.getString("op"));
            assertEquals(1_650_000_011, command.getInt("id"));
            assertEquals(enabled ? 1 : 0, command.getInt("active"));
            assertTrue(command.getBoolean("toggle_only"));
            assertFalse(command.has("alarm_name"));
            assertFalse(command.has("alarm_repeat"));
        }
    }

    @Test public void watch7SavedEditsUseTheSameTimeFormatAsLegacyUpdates() throws Exception {
        int id = 1_650_000_011;
        JSONObject edit = new JSONObject().put("item_id", id).put("alarm_activate", true).put("is_saved", true);
        for (int time : new int[]{0, 5, 2139, 2359}) {
            edit.put("hour", time / 100).put("minute", time % 100);
            JSONObject envelope = new JSONObject().put("action", "edit_alarm").put("extra", edit.toString());
            JSONObject command = WearBridge.alarmChange("/w_alarm/for_clock", envelope.toString());
            JSONObject legacy = new JSONObject().put("id", id).put("alarmTime", time).put("active", 1);
            JSONObject expected = WearBridge.alarmChange("/w_alarm/update", legacy.toString());
            for (String field : new String[]{"op", "id", "time", "active"}) {
                assertEquals(expected.get(field), command.get(field));
            }
            assertFalse(command.optBoolean("toggle_only"));
            assertEquals(time, WearBridge.alarmChange("/w_alarm/for_clock", envelope.put("extra", edit).toString()).getInt("time"));
        }
    }

    @Test public void watch7IgnoresMalformedUnrelatedAndNonMirroredCommands() throws Exception {
        String path = "/w_alarm/for_clock";
        JSONObject edit = new JSONObject().put("item_id", 1_650_000_011).put("hour", 21).put("minute", 37)
            .put("alarm_activate", false).put("is_saved", true);
        JSONObject envelope = new JSONObject().put("action", "edit_alarm");
        assertNull(WearBridge.alarmChange(path, null));
        assertNull(WearBridge.alarmChange(path, "{"));
        assertNull(WearBridge.alarmChange(path, envelope.toString()));
        assertNull(WearBridge.alarmChange(path, envelope.put("extra", "invalid").toString()));
        for (String field : new String[]{"item_id", "hour", "minute", "alarm_activate", "is_saved"}) {
            JSONObject missing = new JSONObject(edit.toString());
            missing.remove(field);
            assertNull(WearBridge.alarmChange(path, envelope.put("extra", missing.toString()).toString()));
        }
        for (Object[] invalid : new Object[][]{{"item_id", 12}, {"item_id", WearBridge.WAKE_ID},
                {"item_id", 1_650_000_011L + (1L << 32)}, {"hour", 24}, {"minute", 60},
                {"hour", -1}, {"minute", -1}, {"hour", 1.5}, {"alarm_activate", "false"}, {"is_saved", 2}}) {
            JSONObject changed = new JSONObject(edit.toString()).put((String) invalid[0], invalid[1]);
            assertNull(WearBridge.alarmChange(path, envelope.put("extra", changed.toString()).toString()));
        }
        envelope.put("extra", edit.toString());
        for (String other : new String[]{"add_alarm", "delete_alarm", "editwear", ""}) {
            assertNull(WearBridge.alarmChange(path, envelope.put("action", other).toString()));
        }
    }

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

    @Test public void ownsOnlyWakeAndMappedRegularAlarms() {
        assertTrue(WearBridge.ownsRingingAlarm(WearBridge.WAKE_ID));
        assertTrue(WearBridge.ownsRingingAlarm(1_650_000_001));
        assertFalse(WearBridge.ownsRingingAlarm(42));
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
            "alarm_dismiss", "Stop alarm", "node-1", active, now, true);
        assertNotNull(withDelivery);
        assertEquals("alarm_dismiss", withDelivery.getString("op"));
        assertEquals(1_650_000_004, withDelivery.getInt("id"));
        assertEquals(99L, withDelivery.getLong("session"));

        JSONObject withoutDelivery = WearBridge.buildAlarmAlertCommand(
            "alarm_snooze", "Stop alarm", "node-1", null, now, true);
        assertNotNull(withoutDelivery);
        assertEquals("alarm_snooze", withoutDelivery.getString("op"));
        assertEquals(-1, withoutDelivery.getInt("id"));
        assertEquals(0L, withoutDelivery.getLong("session"));

        JSONObject withJsonId = WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", jsonIdPayload, "node-1", null, now, true);
        assertNotNull(withJsonId);
        assertEquals(1_650_000_004, withJsonId.getInt("id"));
        assertEquals(0L, withJsonId.getLong("session"));

        ClockStops.Delivery wake = new ClockStops.Delivery(100L, now - 2_000L, WearBridge.WAKE_ID, Set.of("node-1"));
        assertEquals(WearBridge.WAKE_ID, WearBridge.buildAlarmAlertCommand(
            "alarm_snooze", "Stop alarm", "node-1", wake, now, true).getInt("id"));
        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_snooze", "Stop alarm", "node-1", wake, now, false));
        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "Stop alarm", "node-1", null, now, false));
        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "1650000004", "node-1", null, now, false));
        assertNull(WearBridge.buildAlarmAlertCommand(
            "alarm_dismiss", "42", "node-1", null, now, true));
    }
}
