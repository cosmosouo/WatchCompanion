package io.github.watchsync;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncCategoryTest {
    private final Map<String, Boolean> values = new HashMap<>();
    private final SharedPreferences options = (SharedPreferences) Proxy.newProxyInstance(
        SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
        (proxy, method, args) -> {
            if (!method.getName().equals("getBoolean")) throw new UnsupportedOperationException(method.getName());
            return values.getOrDefault((String) args[0], (Boolean) args[1]);
        });

    @Test public void unsetMastersStartOffEvenWhenSubOptionsWereSaved() {
        values.put(Config.ALARMS, true);
        for (Config.SyncCategory category : Config.SyncCategory.values()) {
            assertFalse(category.enabled(options));
        }
        assertFalse(Config.enabled(options, Config.ALARMS, false));
        assertFalse(Config.enabled(options, Config.CAMERA_CONTROL, false));
    }

    @Test public void explicitlyEnabledCategoriesKeepTheirChoices() {
        values.put(Config.SyncCategory.CLOCK.key, true);
        values.put(Config.SyncCategory.CALENDAR.key, true);
        values.put(Config.ALARMS, true);
        assertTrue(Config.enabled(options, Config.ALARMS, false));
        assertFalse(Config.enabled(options, Config.TIMERS, false));
        assertTrue(Config.SyncCategory.CALENDAR.enabled(options));
        assertFalse(Config.SyncCategory.MESSAGES.enabled(options));
    }

    @Test public void mergedCategoriesIgnoreLegacySubOptions() {
        values.put("native_sms", false);
        values.put("calendar_event_writes", false);
        values.put("todo_writes", true);
        values.put(Config.SyncCategory.MESSAGES.key, true);
        values.put(Config.SyncCategory.CALENDAR.key, true);
        assertTrue(Config.SyncCategory.MESSAGES.enabled(options));
        assertTrue(Config.SyncCategory.CALENDAR.enabled(options));
        assertFalse(Config.SyncCategory.NOTIFICATIONS.enabled(options));
    }

    @Test public void cameraUsesSavedMasterAndPausesWithSystemApps() {
        values.put("category_camera", true);
        values.put("camera_preview", false);
        values.put(Config.XIAOMI_BUDS, true);
        assertFalse(Config.enabled(options, Config.CAMERA_CONTROL, false));
        values.put(Config.SyncCategory.SYSTEM_APPS.key, true);
        assertTrue(Config.enabled(options, Config.CAMERA_CONTROL, false));
        values.put(Config.SyncCategory.SYSTEM_APPS.key, false);
        assertFalse(Config.enabled(options, Config.CAMERA_CONTROL, false));
        values.put(Config.SyncCategory.SYSTEM_APPS.key, true);
        assertTrue(Config.enabled(options, Config.CAMERA_CONTROL, false));
        values.put(Config.CAMERA_CONTROL, false);
        values.put("camera_preview", true);
        assertFalse(Config.enabled(options, Config.CAMERA_CONTROL, false));
        assertTrue(Config.enabled(options, Config.XIAOMI_BUDS, false));
    }
}
