package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class WatchDeviceCenterBridgeTest {
    @Test public void matchesEncodedAndRawWatchDid() {
        assertEquals("watchsync%3Agalaxy_watch", WatchDeviceCenterBridge.encodedWatchId());
        assertTrue(WatchDeviceCenterBridge.matchesWatchDid("watchsync:galaxy_watch"));
        assertTrue(WatchDeviceCenterBridge.matchesWatchDid("watchsync%3Agalaxy_watch"));
        assertFalse(WatchDeviceCenterBridge.matchesWatchDid("watchsync%3Aother"));
        assertFalse(WatchDeviceCenterBridge.matchesWatchDid(null));
    }

    @Test public void privateDataDescribesRoundWatchWithStopFind() throws Exception {
        JSONObject data = new JSONObject(WatchDeviceCenterBridge.privateDataJson());
        assertTrue(data.getBoolean("isSupportStopFind"));
        assertEquals(WatchDeviceCenterBridge.WATCH_ICON_RADIUS, data.getInt("radius"));
        assertEquals(WatchDeviceCenterBridge.WATCH_ICON_WIDTH, data.getInt("width"));
        assertEquals(WatchDeviceCenterBridge.WATCH_ICON_HEIGHT, data.getInt("height"));
        assertEquals("Galaxy Watch", data.getString("model"));
        assertEquals(WatchDeviceCenterBridge.WATCH_ICON_RADIUS * 2, data.getInt("width"));
        assertEquals(WatchDeviceCenterBridge.WATCH_ICON_WIDTH, data.getInt("height"));
    }

    @Test public void publishesOnlyConnectedWatchWhenFeatureEnabled() {
        long now = 1_700_000_000_000L;
        var connected = XiaomiHealthDeviceList.resolveDeviceState(
            true, 80, "Galaxy Watch7", now, false, false, now, "已连接", "未连接");
        var disconnected = XiaomiHealthDeviceList.resolveDeviceState(
            false, -1, "Galaxy Watch7", now - 10_000L, false, true, now, "已连接", "未连接");
        assertTrue(WatchDeviceCenterBridge.shouldPublish(true, connected));
        assertFalse(WatchDeviceCenterBridge.shouldPublish(false, connected));
        assertFalse(WatchDeviceCenterBridge.shouldPublish(true, disconnected));
        assertFalse(WatchDeviceCenterBridge.shouldPublish(true, null));
    }

    @Test public void requiresSingleConnectedNodeAndValidLegacyId() throws Exception {
        assertNull(WatchFindBridge.target(List.of(), Object::toString, true, ""));
        assertNull(WatchFindBridge.target(List.of("one", "two"), Object::toString, true, ""));
        assertNull(WatchFindBridge.target(List.of(""), Object::toString, true, ""));
        assertNull(WatchFindBridge.target(List.of("one"), Object::toString, false, " "));
        var legacy = WatchFindBridge.target(List.of("one"), Object::toString, false, "watch-uid");
        assertEquals("/w_stf", legacy.path());
        JSONObject start = new JSONObject(new String(legacy.message(true), StandardCharsets.UTF_8));
        assertEquals("stf_startalert_req", start.getString("msg_id"));
        assertEquals("watch-uid", start.getString("deviceId"));
        JSONObject stop = new JSONObject(new String(legacy.message(false), StandardCharsets.UTF_8));
        assertEquals("stf_stopalert_req", stop.getString("msg_id"));
        assertEquals("watch-uid", stop.getString("deviceId"));
    }

    @Test public void localFindUsesWatchReplyNotSendStatus() throws Exception {
        var target = WatchFindBridge.target(List.of("one"), Object::toString, true, "");
        for (boolean start : new boolean[]{true, false}) {
            String action = start ? "start" : "stop";
            assertTrue(WatchFindBridge.exchange(target, start, SystemClock.elapsedRealtime() + 500,
                (node, path, payload) -> {
                    assertEquals("one", node);
                    assertEquals("/w_apps_find_my_watch", path);
                    JSONObject message = new JSONObject(new String(payload, StandardCharsets.UTF_8));
                    assertEquals("fmw-" + action + "alert-req", message.getString("msg_id"));
                    assertFalse(message.has("deviceId"));
                    JSONObject reply = new JSONObject().put("msg_id", "fmw-" + action + "alert-rsp");
                    WatchFindBridge.receive(node, path, reply.toString().getBytes(StandardCharsets.UTF_8));
                    byte[] rejected = reply.put("result", false).toString().getBytes(StandardCharsets.UTF_8);
                    WatchFindBridge.receive("other", path, rejected);
                    WatchFindBridge.receive(node, "/w_stf", rejected);
                    WatchFindBridge.receive(node, path, reply.put("result", true).toString().getBytes(StandardCharsets.UTF_8));
                    return 42;
                }));
        }
    }

    @Test public void negativeReplyFailsAndExpiredRequestDoesNotRing() throws Exception {
        var target = WatchFindBridge.target(List.of("one"), Object::toString, true, "");
        assertFalse(WatchFindBridge.exchange(target, true, SystemClock.elapsedRealtime() + 500,
            (node, path, payload) -> {
                JSONObject reply = new JSONObject().put("msg_id", "fmw-startalert-rsp").put("result", false);
                WatchFindBridge.receive(node, path, reply.toString().getBytes(StandardCharsets.UTF_8));
                return 1;
            }));
        assertFalse(WatchFindBridge.exchange(target, true, SystemClock.elapsedRealtime(),
            (node, path, payload) -> { throw new AssertionError("Expired request was sent"); }));
    }

    @Test public void lostOrMismatchedReplyTriggersBestEffortStop() throws Exception {
        var target = WatchFindBridge.target(List.of("one"), Object::toString, true, "");
        for (boolean sent : new boolean[]{false, true}) {
            List<String> messages = new ArrayList<>();
            assertFalse(WatchFindBridge.exchange(target, true, SystemClock.elapsedRealtime() + 100,
                (node, path, payload) -> {
                    messages.add(new JSONObject(new String(payload, StandardCharsets.UTF_8)).getString("msg_id"));
                    JSONObject reply = new JSONObject().put("msg_id", "fmw-stopalert-rsp").put("result", true);
                    WatchFindBridge.receive(node, path, reply.toString().getBytes(StandardCharsets.UTF_8));
                    return sent ? 1 : null;
                }));
            assertEquals(List.of("fmw-startalert-req", "fmw-stopalert-req"), messages);
        }
    }
}
