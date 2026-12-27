package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.util.ReflectionHelpers;
import rikka.shizuku.Shizuku;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox",
        shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class NotificationListenerAccessTest {
    @Before
    public void setUp() {
        CatalogSourcesTest.Http.reset();
        GooglePlayDownloadsTest.Play.reset();
        RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0).edit().clear().commit();
        Settings.Secure.putString(
                RuntimeEnvironment.getApplication().getContentResolver(),
                "enabled_notification_listeners",
                ""
        );
    }

    @Test
    public void buildsShizukuAllowAndDisallowNotificationListenerCommands() {
        ComponentName listener = new ComponentName(Catalog.WEAR, "com.samsung.android.app.watchmanager.WatchListener");
        assertArrayEquals(
                new String[]{"/system/bin/cmd", "notification", "allow_listener", listener.flattenToString(), "0"},
                PermissionService.notificationListenerArgs(listener, "0", true)
        );
        assertArrayEquals(
                new String[]{"/system/bin/cmd", "notification", "disallow_listener", listener.flattenToString(), "10"},
                PermissionService.notificationListenerArgs(listener, "10", false)
        );
    }

    @Test
    public void shizukuDisconnectUnlocksUiAndOldResultCannotCompleteRetry() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        Shizuku.OnBinderDeadListener lost = ReflectionHelpers.getField(activity, "binderLost");
        Shizuku.OnRequestPermissionResultListener result = ReflectionHelpers.getField(activity, "permissionResult");
        int first = ReflectionHelpers.callInstanceMethod(activity, "beginAuthWait");
        assertFalse(ReflectionHelpers.callInstanceMethod(activity, "free"));
        lost.onBinderDead();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(ReflectionHelpers.callInstanceMethod(activity, "free"));
        int second = ReflectionHelpers.callInstanceMethod(activity, "beginAuthWait");
        result.onRequestPermissionResult(first, android.content.pm.PackageManager.PERMISSION_GRANTED);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(ReflectionHelpers.callInstanceMethod(activity, "free"));
        result.onRequestPermissionResult(second, android.content.pm.PackageManager.PERMISSION_DENIED);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(ReflectionHelpers.callInstanceMethod(activity, "free"));
        controller.pause().stop().destroy();
    }

    @Test
    public void shizukuMissingResultTimesOut() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        ReflectionHelpers.callInstanceMethod(activity, "beginAuthWait");
        shadowOf(Looper.getMainLooper()).idleFor(61, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(ReflectionHelpers.callInstanceMethod(activity, "free"));
        controller.pause().stop().destroy();
    }

    @Test
    public void accessTabShowsLiveNotificationListenerStateAndInlineSwitch() {
        ShadowApplicationPackageManager shadowPm =
                (ShadowApplicationPackageManager) shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        PackageInfo wearPkg = new PackageInfo();
        wearPkg.packageName = Catalog.WEAR;
        wearPkg.versionName = "2.2.60";
        ApplicationInfo appInfo = new ApplicationInfo();
        appInfo.packageName = Catalog.WEAR;
        appInfo.nonLocalizedLabel = "Galaxy Wearable";
        wearPkg.applicationInfo = appInfo;
        shadowPm.installPackage(wearPkg);

        ComponentName component = new ComponentName(Catalog.WEAR, "com.samsung.android.app.watchmanager.WatchListener");
        ServiceInfo serviceInfo = new ServiceInfo();
        serviceInfo.packageName = Catalog.WEAR;
        serviceInfo.name = component.getClassName();
        serviceInfo.permission = "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE";
        ResolveInfo resolveInfo = new ResolveInfo();
        resolveInfo.serviceInfo = serviceInfo;
        Intent query = new Intent(NotificationListenerService.SERVICE_INTERFACE).setPackage(Catalog.WEAR);
        shadowPm.addResolveInfoForIntent(query, resolveInfo);

        Settings.Secure.putString(
                RuntimeEnvironment.getApplication().getContentResolver(),
                "enabled_notification_listeners",
                component.flattenToString()
        );

        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();

        activity.switchToTab(EditionCapabilities.accessTabIndex());
        shadowOf(Looper.getMainLooper()).idle();

        View decor = activity.getWindow().getDecorView();
        String texts = collectText(decor);
        assertTrue(texts.contains("系统通知使用权"));
        assertTrue(texts.contains("打开系统通知使用权页面"));
        Switch listenerSwitch = findSwitchByDescription(decor, "通知使用权");
        assertNotNull("Expected inline notification listener switch", listenerSwitch);
        assertTrue("Expected switch to reflect live enabled state", listenerSwitch.isChecked());

        Settings.Secure.putString(
                RuntimeEnvironment.getApplication().getContentResolver(),
                "enabled_notification_listeners",
                ""
        );
        activity.refreshUi();
        shadowOf(Looper.getMainLooper()).idle();
        Switch updatedSwitch = findSwitchByDescription(activity.getWindow().getDecorView(), "通知使用权");
        assertNotNull(updatedSwitch);
        assertFalse("Expected switch to reflect live disabled state", updatedSwitch.isChecked());

        controller.pause().stop().destroy();
    }

    private static String collectText(View root) {
        List<String> out = new ArrayList<>();
        walkText(root, out);
        return String.join("\n", out);
    }

    private static void walkText(View view, List<String> out) {
        if (view instanceof TextView tv && tv.getText() != null) {
            out.add(tv.getText().toString());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                walkText(group.getChildAt(i), out);
            }
        }
    }

    private static Switch findSwitchByDescription(View view, String needle) {
        if (view instanceof Switch sw && sw.getContentDescription() != null
                && sw.getContentDescription().toString().contains(needle)) {
            return sw;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                Switch found = findSwitchByDescription(group.getChildAt(i), needle);
                if (found != null) return found;
            }
        }
        return null;
    }
}
