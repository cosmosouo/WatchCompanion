package io.github.watchsync;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class BedtimeScheduleTest {
    @Test public void packsTheNativeSundayFirstWireFormat() {
        assertEquals("7,1,6,", BedtimeSchedule.samsungDays(97));
        assertEquals("1,2,3,4,5,", BedtimeSchedule.samsungDays(31));
        assertEquals("7,1,2,3,4,5,6,", BedtimeSchedule.samsungDays(127));
        assertThrows(IllegalArgumentException.class, () -> BedtimeSchedule.samsungDays(512));
    }

    @Test public void keepsBothTimesLocalForOvernightSchedules() {
        assertEquals(1350, BedtimeSchedule.minuteOfDay(22, 30));
        assertEquals(405, BedtimeSchedule.minuteOfDay(6, 45));
        assertThrows(IllegalArgumentException.class, () -> BedtimeSchedule.minuteOfDay(24, 0));
    }

    @Test public void honorsSleepSchedulePreferenceUnderModesCategory() {
        assertFalse(Config.sleepSyncEnabled(null));
        assertEquals(Config.SyncCategory.MODES, Config.categoryOf(Config.SLEEP_SCHEDULE));

        SharedPreferences enabled = fakePrefs(Map.of(
            Config.SyncCategory.MODES.key, true,
            Config.SLEEP_SCHEDULE, true
        ));
        assertTrue(Config.sleepSyncSelected(enabled));
        assertTrue(Config.sleepSyncEnabled(enabled));

        SharedPreferences modesPaused = fakePrefs(Map.of(
            Config.SyncCategory.MODES.key, false,
            Config.SLEEP_SCHEDULE, true
        ));
        assertTrue(Config.sleepSyncSelected(modesPaused));
        assertFalse(Config.sleepSyncEnabled(modesPaused));
    }

    private static SharedPreferences fakePrefs(Map<String, Boolean> values) {
        Map<String, Boolean> copy = new HashMap<>(values);
        return (SharedPreferences) Proxy.newProxyInstance(
            SharedPreferences.class.getClassLoader(),
            new Class<?>[]{SharedPreferences.class},
            (proxy, method, args) -> {
                if ("getBoolean".equals(method.getName())) {
                    Boolean stored = copy.get(args[0]);
                    return stored != null ? stored : (Boolean) args[1];
                }
                throw new UnsupportedOperationException(method.getName());
            }
        );
    }
}
