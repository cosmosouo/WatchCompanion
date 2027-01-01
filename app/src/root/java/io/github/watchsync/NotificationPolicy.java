package io.github.watchsync;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import java.util.function.Predicate;

final class NotificationPolicy {
    static final String XIAOMI_ALARM_CHANNEL = "channel_id_deskclock_alarm";
    static final String XIAOMI_TIMER_CHANNEL = "channel_id_deskclock_timer";
    static final long CLOCK_ALERT_MAX_AGE_MS = 25_000L;
    private static final long CLOCK_MIRROR_RECEIPT_TTL_MS = 10 * 60_000L;

    enum ClockAlert {
        RING("ring", "ring"),
        WAKE("wake", "ring"),
        TIMER("timer", "timer");

        final String key;
        final String eventKey;

        ClockAlert(String key, String eventKey) {
            this.key = key;
            this.eventKey = eventKey;
        }

        static ClockAlert fromKey(String key) {
            if (RING.key.equals(key)) return RING;
            if (WAKE.key.equals(key)) return WAKE;
            if (TIMER.key.equals(key)) return TIMER;
            return null;
        }
    }

    record ClockReceipt(String notificationKey, long postTime, long receivedAt) {
        boolean matches(String key, long posted, long now) {
            return notificationKey != null && !notificationKey.isBlank() && notificationKey.equals(key)
                && postTime > 0 && posted == postTime
                && now >= receivedAt && now - receivedAt <= CLOCK_MIRROR_RECEIPT_TTL_MS;
        }
    }

    private NotificationPolicy() { }

    static boolean hasNotificationListenerAccess(Context context) {
        if (context == null) return false;
        String enabled = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        return hasNotificationListenerAccess(context.getPackageName(), enabled);
    }

    static boolean hasNotificationListenerAccess(String packageName, String enabledListeners) {
        if (packageName == null || packageName.isEmpty()
                || enabledListeners == null || enabledListeners.isEmpty()) return false;
        for (String entry : enabledListeners.split(":")) {
            String trimmed = entry.trim();
            int slash = trimmed.indexOf('/');
            if (slash > 0 && slash + 1 < trimmed.length()
                    && packageName.equals(trimmed.substring(0, slash))) {
                return true;
            }
        }
        return false;
    }

    static ClockAlert clockAlert(StatusBarNotification notification) {
        if (notification == null || !Config.CLOCK.equals(notification.getPackageName())
                || notification.getTag() != null) return null;
        Notification content = notification.getNotification();
        if (content == null) return null;
        return clockAlert(notification.getId(), content.getChannelId(),
            content.fullScreenIntent != null, content.flags);
    }

    static ClockAlert clockAlert(int notificationId, String channel, boolean fullScreen, int flags) {
        if ((flags & Notification.FLAG_FOREGROUND_SERVICE) == 0
                || (!fullScreen && (flags & Notification.FLAG_INSISTENT) == 0)) return null;
        if (notificationId == -2 && XIAOMI_TIMER_CHANNEL.equals(channel)) return ClockAlert.TIMER;
        if (notificationId == Integer.MIN_VALUE && XIAOMI_ALARM_CHANNEL.equals(channel)) return ClockAlert.WAKE;
        if (notificationId >= 0 && XIAOMI_ALARM_CHANNEL.equals(channel)) return ClockAlert.RING;
        return null;
    }

    static boolean clockPostIsFresh(long startedAt, long postedAt, long now) {
        return startedAt > 0L && postedAt >= startedAt && now >= postedAt
            && now - postedAt <= CLOCK_ALERT_MAX_AGE_MS;
    }

    static boolean allows(Context app, StatusBarNotification notification, SharedPreferences prefs) {
        if (notification == null) return true;
        return allows(notification.getPackageName(), clockAlert(notification), prefs, category -> switch (category) {
            case MESSAGES -> MessagesBridge.canUseStockSms(app);
            case CALENDAR -> CalendarBridge.canRead(app);
            case NOTIFICATIONS -> WatchSyncFacade.isTodoReady(app);
            default -> false;
        });
    }

    static boolean allows(String pkg, ClockAlert clockAlert, SharedPreferences prefs,
                          Predicate<Config.SyncCategory> available) {
        if (pkg == null || prefs == null) return true;
        if (Config.CLOCK.equals(pkg) && clockAlert != null) {
            String key = clockAlert == ClockAlert.TIMER ? Config.TIMERS : Config.ALARMS;
            return !Config.enabled(prefs, key, false);
        }
        Config.SyncCategory category = switch (pkg) {
            case "com.android.mms", "com.google.android.apps.messaging" -> Config.SyncCategory.MESSAGES;
            case Config.CALENDAR_APP, "com.xiaomi.calendar", "com.google.android.calendar" -> Config.SyncCategory.CALENDAR;
            case Config.NOTES_APP -> Config.SyncCategory.NOTIFICATIONS;
            default -> null;
        };
        // Keep ordinary notifications available until the native route can replace them.
        return category == null || !category.enabled(prefs) || !available.test(category);
    }
}
