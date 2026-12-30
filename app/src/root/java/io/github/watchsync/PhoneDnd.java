package io.github.watchsync;

import android.app.AlarmManager;
import android.app.AutomaticZenRule;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.UserManager;
import android.service.notification.Condition;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class PhoneDnd {
    private static final Uri CONDITION = Uri.parse("condition://" + BuildConfig.APPLICATION_ID + "/watch-dnd");
    private static final String RULE_KEY = "watch_dnd_rule";
    private static final String END_KEY = "watch_dnd_end";
    private static final String DURATION_KEY = "watch_dnd_duration";
    private static final long MAX_END_DISTANCE_MS = 7 * 86_400_000L;
    private static final ScheduledExecutorService WATCH_OFF = Executors.newSingleThreadScheduledExecutor();
    private static long revision;

    static synchronized Bundle read(Context context) {
        var settings = settings(context);
        long end = settings.getLong(END_KEY, 0);
        if (end > 0 && end <= System.currentTimeMillis()) {
            apply(context, false);
            end = 0;
        }
        Bundle result = currentFilter(context);
        if (end > 0) {
            result.putLong("end_at_ms", end);
            result.putInt("duration_minutes", settings.getInt(DURATION_KEY, 0));
        }
        return result;
    }

    static Bundle currentFilter(Context context) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        Bundle result = new Bundle();
        result.putBoolean("access", notifications.isNotificationPolicyAccessGranted());
        result.putInt("filter", notifications.getCurrentInterruptionFilter());
        return result;
    }

    static void apply(Context context, boolean enabled) {
        apply(context, enabled, 0, 0, false);
    }

    static synchronized boolean fromWatch(Context context, Bundle request) {
        if (!settings(context).getBoolean("allow_watch_dnd", false) || !request.containsKey("on")) return false;
        boolean enabled = request.getBoolean("on");
        long sent = request.getLong("sent_at_ms");
        long now = System.currentTimeMillis();
        boolean userAction = ManualDnd.fresh(sent, now);
        if (sent != 0 && !userAction) {
            DiagnosticLog.dnd("request_stale", "enabled=" + enabled);
            return false;
        }
        DiagnosticLog.dnd("request_received", "enabled=" + enabled + " timestamp=" + (sent != 0));
        boolean timed = settings(context).getLong(END_KEY, 0) > 0;
        if (!apply(context, enabled, request.getLong("end_at_ms"), request.getInt("duration_minutes"), userAction)) return false;
        if (!enabled && !timed && userAction) {
            long expected = revision;
            WATCH_OFF.schedule(() -> closeManual(context, expected, sent), 250, TimeUnit.MILLISECONDS);
        }
        return true;
    }

    private static void closeManual(Context context, long expected, long sent) {
        try {
            NotificationManager notifications = context.getSystemService(NotificationManager.class);
            if (!canClose(context, notifications, expected, sent)) return;
            ManualDnd.Source source = ManualDnd.inspect();
            synchronized (PhoneDnd.class) {
                if (!canClose(context, notifications, expected, sent)) return;
                if (source == ManualDnd.Source.MANUAL) {
                    notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
                    DiagnosticLog.dnd("manual_off_requested", "source=manual");
                } else {
                    DiagnosticLog.dnd("manual_off_skipped", "source=" + source);
                }
            }
        } catch (RuntimeException failure) {
            DiagnosticLog.syncError(DiagnosticLog.DND, "manual_off_failed", failure);
        }
    }

    private static synchronized boolean canClose(Context context, NotificationManager notifications, long expected, long sent) {
        return expected == revision && ManualDnd.fresh(sent, System.currentTimeMillis())
            && settings(context).getBoolean("allow_watch_dnd", false)
            && context.getSystemService(UserManager.class).isSystemUser()
            && notifications.isNotificationPolicyAccessGranted()
            && notifications.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_PRIORITY;
    }

    static Condition watchCondition(String summary, boolean enabled, boolean userAction) {
        int state = enabled ? Condition.STATE_TRUE : Condition.STATE_FALSE;
        if (Build.VERSION.SDK_INT >= 35 && enabled && userAction) {
            return new Condition(CONDITION, summary, state, Condition.SOURCE_USER_ACTION);
        }
        return new Condition(CONDITION, summary, state);
    }

    private static synchronized boolean apply(Context context, boolean enabled, long end, int duration, boolean userAction) {
        revision++;
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        var settings = settings(context);
        long now = System.currentTimeMillis();
        if (enabled && (end < 0 || end > now + MAX_END_DISTANCE_MS || end == 0 && duration > 0)) return false;
        if (enabled && end > 0 && end <= now) return false;
        if (enabled && !settings.getBoolean("allow_watch_dnd", false)) return false;
        if (!notifications.isNotificationPolicyAccessGranted()) {
            DiagnosticLog.dnd("watch_request", "policy_access_missing");
            if (!enabled) schedule(context, 0);
            return false;
        }
        String id = settings.getString(RULE_KEY, null);
        if (id != null && notifications.getAutomaticZenRule(id) == null) id = null;
        if (id == null && enabled) {
            AutomaticZenRule rule = new AutomaticZenRule(context.getString(R.string.watch_dnd_rule), null,
                new android.content.ComponentName(context, cn.watchcompanion.toolbox.MainActivity.class), CONDITION, null,
                NotificationManager.INTERRUPTION_FILTER_PRIORITY, true);
            id = notifications.addAutomaticZenRule(rule);
            if (!settings.edit().putString(RULE_KEY, id).commit()) return false;
        }
        long expiry = enabled ? end : 0;
        if (expiry > 0) {
            if (!settings.edit().putLong(END_KEY, expiry).putInt(DURATION_KEY, Math.max(0, duration)).commit()) return false;
            schedule(context, expiry);
        }
        if (id != null) {
            notifications.setAutomaticZenRuleState(id, watchCondition(
                context.getString(R.string.watch_dnd_rule), enabled, userAction));
            DiagnosticLog.dnd("watch_rule_updated", "enabled=" + enabled);
        }
        if (expiry == 0) {
            settings.edit().remove(END_KEY).remove(DURATION_KEY).apply();
            schedule(context, 0);
        }
        return true;
    }

    static synchronized void restoreDeadline(Context context) {
        long end = settings(context).getLong(END_KEY, 0);
        if (end <= 0) return;
        long now = System.currentTimeMillis();
        if (end <= now || end > now + MAX_END_DISTANCE_MS) apply(context, false);
        else schedule(context, end);
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("bridge_state", Context.MODE_PRIVATE);
    }

    private static void schedule(Context context, long end) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent expiry = PendingIntent.getBroadcast(context, 0,
            new Intent(context, DndExpiryReceiver.class), PendingIntent.FLAG_IMMUTABLE);
        if (end > 0) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, expiry);
        else alarms.cancel(expiry);
    }
}
