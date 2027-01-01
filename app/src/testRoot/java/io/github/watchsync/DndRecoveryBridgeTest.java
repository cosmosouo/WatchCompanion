package io.github.watchsync;

import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.time.Duration;
import java.util.ArrayList;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowSystemClock;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class DndRecoveryBridgeTest {
    private Context context;
    private SharedPreferences state;
    private NotificationManager notifications;
    private SyncProvider provider;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        state = context.getSharedPreferences("bridge_state", Context.MODE_PRIVATE);
        notifications = context.getSystemService(NotificationManager.class);
        provider = Robolectric.setupContentProvider(SyncProvider.class, SyncProvider.URI.getAuthority());
    }

    @Test public void manualRequestNeedsPermissionAndOnlyNotifiesItsOwnObserverOnce() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(false);
        assertNull(provider.call("request_dnd_recovery", null, null));
        state.edit().putBoolean("allow_watch_dnd", true).apply();
        assertNull(provider.call("request_dnd_recovery", null, null));
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        int before = notifications.getCurrentInterruptionFilter();
        var changes = shadowOf(context.getContentResolver()).getNotifiedUris();
        int start = changes.size();
        assertNotNull(provider.call("request_dnd_recovery", null, null));
        assertNull(provider.call("request_dnd_recovery", null, null));
        assertEquals(start + 1, changes.size());
        assertEquals(SyncProvider.DND_RECOVERY_EVENT, changes.get(start).uri);
        assertNotEquals(SyncProvider.PHONE_EVENT, changes.get(start).uri);
        assertEquals("requested", state.getString("status_dnd_recovery", ""));
        assertEquals(before, notifications.getCurrentInterruptionFilter());
        assertFalse(state.contains("watch_dnd_rule"));
        assertNotNull(provider.takeDndRecovery(false));
        assertNull(provider.takeDndRecovery(false));
    }

    @Test public void expiredOrRevokedManualRequestsCannotBeReused() {
        state.edit().putBoolean("allow_watch_dnd", true).apply();
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        assertNotNull(provider.call("request_dnd_recovery", null, null));
        shadowOf(notifications).setNotificationPolicyAccessGranted(false);
        assertNull(provider.takeDndRecovery(false));
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        assertNull(provider.takeDndRecovery(false));
        ShadowSystemClock.advanceBy(Duration.ofMillis(DndRecovery.REQUEST_MS));
        assertNotNull(provider.call("request_dnd_recovery", null, null));
        ShadowSystemClock.advanceBy(Duration.ofMillis(DndRecovery.REQUEST_MS));
        assertNull(provider.takeDndRecovery(false));
    }

    @Test public void deviceBadgeOnlyShowsBatteryForFreshConnectedReadings() {
        long now = System.currentTimeMillis();
        state.edit().putBoolean("watch_battery_connected", true).putLong("watch_battery_time", now)
            .putInt("watch_battery_level", 75).apply();
        String connected = context.getString(R.string.xiaomi_badge_connected);
        assertEquals(connected + " · 75%", provider.watchConnectionLabel("connected"));
        assertEquals(context.getString(R.string.xiaomi_badge_disconnected), provider.watchConnectionLabel("disconnected"));
        assertEquals(context.getString(R.string.xiaomi_badge_unavailable), provider.watchConnectionLabel("unverified"));
        state.edit().putLong("watch_battery_time", now - WatchBatteryBridge.MAX_AGE_MS - 1).apply();
        assertEquals(connected, provider.watchConnectionLabel("connected"));
    }

    @Test public void disconnectOverridesBatteryUntilTheWatchReconnects() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        long now = System.currentTimeMillis();
        state.edit().putBoolean("allow_watch_dnd", true).putBoolean(Config.DND_RECOVERY, true)
            .putBoolean("watch_battery_connected", true).putLong("watch_battery_time", now - 1_000)
            .putInt("watch_battery_level", 75).putString("status_connection", "disconnected")
            .putLong("status_time_connection", now).apply();
        Bundle offline = provider.call("get_watch_battery", null, null);
        assertEquals("disconnected", offline.getString("link_state"));
        assertFalse(offline.getBoolean("connected"));
        assertNull(provider.takeDndRecovery(true));
        state.edit().putString("status_connection", "connected").apply();
        Bundle online = provider.call("get_watch_battery", null, null);
        assertEquals("connected", online.getString("link_state"));
        assertTrue(online.getBoolean("connected"));
        assertNotNull(provider.takeDndRecovery(true));
    }

    @Test public void automaticClaimRequiresOptInAndSkipsBatterySaverAndManualRequests() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        state.edit().putBoolean("allow_watch_dnd", true).putBoolean("watch_battery_connected", true)
            .putLong("watch_battery_time", System.currentTimeMillis()).putInt("watch_battery_level", 45).apply();
        state.edit().putBoolean(Config.DND_RECOVERY_FAST, true).apply();
        assertNull(provider.takeDndRecovery(true));
        state.edit().putBoolean(Config.DND_RECOVERY, true).apply();
        var power = shadowOf(context.getSystemService(PowerManager.class));
        power.setIsPowerSaveMode(true);
        assertNull(provider.takeDndRecovery(true));
        power.setIsPowerSaveMode(false);
        state.edit().putInt("watch_battery_level", 19).apply();
        assertNull(provider.takeDndRecovery(true));
        state.edit().putInt("watch_battery_level", 20).apply();
        assertNotNull(provider.call("request_dnd_recovery", null, null));
        assertNull(provider.takeDndRecovery(true));
        assertNotNull(provider.takeDndRecovery(false));
        ShadowSystemClock.advanceBy(Duration.ofMillis(DndRecovery.REQUEST_MS));
        assertTrue(provider.takeDndRecovery(true).getLong("deadline") > SystemClock.elapsedRealtime());
        assertNull(provider.takeDndRecovery(true));
        assertNull(provider.takeDndRecovery(false));
        assertNull(provider.call("request_dnd_recovery", null, null));
    }

    @Test public void verifyingThePhoneFilterNeverConsumesATimerOrUpdatesRules() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        long deadline = System.currentTimeMillis() - 1;
        state.edit().putLong("watch_dnd_end", deadline).putInt("watch_dnd_duration", 30).apply();
        Bundle result = PhoneDnd.currentFilter(context);
        assertTrue(result.getBoolean("access"));
        assertEquals(notifications.getCurrentInterruptionFilter(), result.getInt("filter"));
        assertEquals(deadline, state.getLong("watch_dnd_end", 0));
        assertEquals(30, state.getInt("watch_dnd_duration", 0));
        assertFalse(state.contains("watch_dnd_rule"));
    }

    @Test public void setupAndRecoveryDoNotShareACommand() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        state.edit().putBoolean("allow_watch_dnd", true).apply();
        assertNotNull(provider.call("request_dnd_setup", null, null));
        assertNull(provider.call("request_dnd_recovery", null, null));
        assertFalse(state.contains("status_dnd_recovery"));
        assertThrows(SecurityException.class, () -> provider.call("take_dnd_recovery", null, null));
        assertThrows(SecurityException.class, () -> provider.call("take_dnd_recovery", "periodic", null));
    }

    @Test public void automaticQueriesAreOptInAndFollowTheModesCategory() {
        state.edit().putBoolean(Config.SyncCategory.MODES.key, true).putBoolean(Config.DND, true).apply();
        assertFalse(Config.enabled(state, Config.DND_RECOVERY, false));
        assertFalse(Config.enabled(state, Config.DND_RECOVERY_FAST, false));
        state.edit().putBoolean(Config.DND_RECOVERY, true).putBoolean(Config.DND_RECOVERY_FAST, true).apply();
        assertTrue(Config.enabled(state, Config.DND_RECOVERY, false));
        assertTrue(Config.enabled(state, Config.DND_RECOVERY_FAST, false));
        state.edit().putBoolean(Config.SyncCategory.MODES.key, false).apply();
        assertFalse(Config.enabled(state, Config.DND_RECOVERY, false));
        assertFalse(Config.enabled(state, Config.DND_RECOVERY_FAST, false));
    }

    @Test public void missingPermissionStaleOrInvalidCommandIsNotAnAcceptedRecovery() {
        var request = new Bundle();
        request.putBoolean("on", true);
        request.putLong("sent_at_ms", System.currentTimeMillis());
        assertFalse(PhoneDnd.fromWatch(context, request));
        state.edit().putBoolean("allow_watch_dnd", true).apply();
        shadowOf(notifications).setNotificationPolicyAccessGranted(false);
        assertFalse(PhoneDnd.fromWatch(context, request));
        shadowOf(notifications).setNotificationPolicyAccessGranted(true);
        request.putLong("sent_at_ms", System.currentTimeMillis() - 30_000);
        assertFalse(PhoneDnd.fromWatch(context, request));
        request.putLong("sent_at_ms", System.currentTimeMillis());
        request.putInt("duration_minutes", 15);
        assertFalse(PhoneDnd.fromWatch(context, request));
        assertFalse(state.contains("watch_dnd_rule"));
    }

    @Test public void statusObserverUpdatesWhileOpenAndStopsOnDismiss() {
        var labels = new ArrayList<String>();
        Runnable stop = WatchSyncFacade.observeDndRecovery(context, labels::add);
        state.edit().putString("status_dnd_recovery", "submitted")
            .putLong("status_time_dnd_recovery", System.currentTimeMillis()).apply();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(labels.get(labels.size() - 1).contains("等待"));
        stop.run();
        int count = labels.size();
        state.edit().putString("status_dnd_recovery", "verified").apply();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(count, labels.size());
    }
}
