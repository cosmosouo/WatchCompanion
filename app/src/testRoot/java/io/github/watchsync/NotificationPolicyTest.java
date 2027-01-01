package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.Map;
import org.junit.Test;

public class NotificationPolicyTest {
    @Test public void hidesXiaomiNotificationsAsSoonAsTheMatchingNativeSyncIsEnabled() {
        SharedPreferences prefs = fakePrefs(Map.of(
            Config.SyncCategory.CLOCK.key, true,
            Config.ALARMS, true,
            Config.TIMERS, true,
            Config.SyncCategory.MESSAGES.key, true,
            "native_sms", false,
            Config.SyncCategory.CALENDAR.key, true,
            "calendar_events", false,
            Config.SyncCategory.NOTIFICATIONS.key, true,
            "todos", false
        ));
        assertFalse(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.RING, prefs, category -> true));
        assertFalse(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.TIMER, prefs, category -> true));
        assertFalse(NotificationPolicy.allows("com.android.mms", null, prefs, category -> true));
        assertFalse(NotificationPolicy.allows("com.android.calendar", null, prefs, category -> true));
        assertFalse(NotificationPolicy.allows("com.google.android.calendar", null, prefs, category -> true));
        assertFalse(NotificationPolicy.allows(Config.NOTES_APP, null, prefs, category -> true));
        // A clock notification that is not the ringing alert still reaches the watch as a mirror.
        assertTrue(NotificationPolicy.allows(Config.CLOCK, null, prefs, category -> true));
    }

    @Test public void recognizesOnlyXiaomiClockForegroundRingingNotifications() {
        int service = Notification.FLAG_FOREGROUND_SERVICE;
        int insistent = Notification.FLAG_INSISTENT;
        assertEquals(NotificationPolicy.ClockAlert.RING,
            NotificationPolicy.clockAlert(17, NotificationPolicy.XIAOMI_ALARM_CHANNEL, true, service));
        assertEquals(NotificationPolicy.ClockAlert.TIMER,
            NotificationPolicy.clockAlert(-2, NotificationPolicy.XIAOMI_TIMER_CHANNEL, false, service | insistent));
        assertNull(NotificationPolicy.clockAlert(17, NotificationPolicy.XIAOMI_ALARM_CHANNEL, false, service));
        assertNull(NotificationPolicy.clockAlert(17, NotificationPolicy.XIAOMI_ALARM_CHANNEL, true, 0));
        assertNull(NotificationPolicy.clockAlert(17, NotificationPolicy.XIAOMI_TIMER_CHANNEL, true, service));
        assertEquals(NotificationPolicy.ClockAlert.WAKE, NotificationPolicy.clockAlert(Integer.MIN_VALUE,
            NotificationPolicy.XIAOMI_ALARM_CHANNEL, true, service));
        assertNull(NotificationPolicy.clockAlert(19, "new_or_snoozed_channel", true, service | insistent));
    }

    @Test public void regularAndWakeAlertsFollowAlarmSyncRegardlessOfLegacySwitches() {
        SharedPreferences disabled = fakePrefs(Map.of(
            Config.SyncCategory.CLOCK.key, true,
            Config.ALARMS, false,
            "bedtime", true,
            "alarm_controls", true
        ));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.WAKE, disabled, category -> true));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.RING, disabled, category -> true));

        SharedPreferences enabled = fakePrefs(Map.of(
            Config.SyncCategory.CLOCK.key, true,
            Config.ALARMS, true,
            "bedtime", false,
            "alarm_controls", false
        ));
        assertFalse(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.WAKE, enabled, category -> true));
        assertFalse(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.RING, enabled, category -> true));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.TIMER, enabled, category -> true));
    }

    @Test public void clockDedupRequiresTheSameNotificationKeyAndPostTimeDuringTheReceiptWindow() {
        var receipt = new NotificationPolicy.ClockReceipt("alarm#17", 100_000L, 200L);
        assertTrue(receipt.matches("alarm#17", 100_000L, 300L));
        assertFalse(receipt.matches("alarm#19", 100_000L, 300L));
        assertFalse(receipt.matches("alarm#17", 100_001L, 300L));
        assertTrue(receipt.matches("alarm#17", 100_000L, 25_201L));
        assertFalse(receipt.matches("alarm#17", 100_000L, 600_201L));
    }

    @Test public void clockIgnoresARecentNotificationPostedBeforeThisAlertStarted() {
        assertFalse(NotificationPolicy.clockPostIsFresh(100_000L, 99_999L, 100_010L));
        assertFalse(NotificationPolicy.clockPostIsFresh(0L, 100_000L, 100_010L));
        assertFalse(NotificationPolicy.clockPostIsFresh(100_000L, 100_011L, 100_010L));
        assertTrue(NotificationPolicy.clockPostIsFresh(100_000L, 100_001L, 100_010L));
    }

    @Test public void clockDedupOnlyAppliesWhileItsNativeFeatureIsEnabled() {
        SharedPreferences options = fakePrefs(Map.of(
            Config.SyncCategory.CLOCK.key, true,
            Config.ALARMS, false,
            Config.TIMERS, true
        ));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.RING, options, category -> true));
        assertFalse(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.TIMER, options, category -> true));

        SharedPreferences paused = fakePrefs(Map.of(Config.SyncCategory.CLOCK.key, false,
            Config.TIMERS, true, Config.ALARMS, true));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.RING, paused, category -> true));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.WAKE, paused, category -> true));
        assertTrue(NotificationPolicy.allows(Config.CLOCK, NotificationPolicy.ClockAlert.TIMER, paused, category -> true));
    }

    @Test public void ordinaryNotificationsSurviveMissingPermissionsOrInactiveBridges() {
        SharedPreferences prefs = fakePrefs(Map.of(
            Config.SyncCategory.MESSAGES.key, true,
            Config.SyncCategory.CALENDAR.key, true,
            Config.SyncCategory.NOTIFICATIONS.key, true,
            "messages", false, "calendar", false, "notes", false
        ));
        SharedPreferences paused = fakePrefs(Map.of("native_sms", true, "calendar_events", true, "todos", true));
        for (String pkg : new String[]{"com.android.mms", "com.google.android.apps.messaging",
                "com.android.calendar", "com.google.android.calendar", Config.NOTES_APP}) {
            assertTrue(NotificationPolicy.allows(pkg, null, prefs, category -> false));
            assertFalse(NotificationPolicy.allows(pkg, null, prefs, category -> true));
            assertTrue(NotificationPolicy.allows(pkg, null, paused, category -> true));
        }
        assertTrue(NotificationPolicy.allows("com.example.other", null, prefs, category -> true));
    }

    @Test public void detectsGrantedNotificationListenerForWatchPluginPackage() {
        String listeners = "com.xiaomi.barrage/com.xiaomi.barrage.service.NotificationMonitorService:"
            + "com.samsung.wearable.watch7plugin/"
            + "com.google.android.libraries.wear.companion.notification.service.CompanionNotificationListenerService";
        assertTrue(NotificationPolicy.hasNotificationListenerAccess("com.samsung.wearable.watch7plugin", listeners));
        assertTrue(NotificationPolicy.hasNotificationListenerAccess(
            "com.samsung.wearable.watch7plugin", "com.samsung.wearable.watch7plugin/.ShortListener"));
        assertFalse(NotificationPolicy.hasNotificationListenerAccess("com.samsung.wearable.watch6plugin", listeners));
        assertFalse(NotificationPolicy.hasNotificationListenerAccess("com.samsung.wearable.watch7plugin", ""));
        assertFalse(NotificationPolicy.hasNotificationListenerAccess("com.samsung.wearable.watch7plugin", null));
    }

    private static SharedPreferences fakePrefs(Map<String, Boolean> values) {
        return (SharedPreferences) Proxy.newProxyInstance(
            SharedPreferences.class.getClassLoader(),
            new Class<?>[]{SharedPreferences.class},
            (proxy, method, args) -> {
                if ("getBoolean".equals(method.getName())) {
                    return values.getOrDefault(args[0], (Boolean) args[1]);
                }
                throw new UnsupportedOperationException(method.getName());
            }
        );
    }
}
