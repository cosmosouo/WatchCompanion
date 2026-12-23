package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox",
        shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class RootEditionTabsTest {

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void allFourRootTabsRenderCompleteSections() {
        assertTrue(EditionCapabilities.isRootEdition());
        assertEquals(4, EditionCapabilities.tabCount());

        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();

        activity.switchToTab(1);
        shadowOf(Looper.getMainLooper()).idle();
        String syncTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Sync tab should show LSPosed banner", syncTexts.contains("LSPosed 模块状态"));
        assertTrue("Sync tab should show Clock category", syncTexts.contains("时钟与闹钟"));
        assertTrue("Sync tab should show Modes category", syncTexts.contains("勿扰与模式"));
        assertFalse("Sync tab should not reference HyperModes", syncTexts.contains("HyperModes"));
        assertFalse("Sync tab should not reference SroutineSpoofer", syncTexts.contains("SroutineSpoofer"));
        assertTrue("Sync tab should show Calendar category", syncTexts.contains("日历与排班"));
        assertTrue("Sync tab should show Notes/Todo category", syncTexts.contains("通知与笔记待办"));
        assertTrue("Sync tab should show Messages category", syncTexts.contains("短信通信"));
        assertTrue("Sync tab should show System Apps category", syncTexts.contains("系统应用联动"));
        assertTrue("Sync tab should show Watch Camera category", syncTexts.contains("手表相机控制"));

        activity.switchToTab(2);
        shadowOf(Looper.getMainLooper()).idle();
        String healthTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Health tab should show Xiaomi Health fusion", healthTexts.contains("小米运动健康融合"));
        assertTrue("Health tab should show Samsung Health tweaks", healthTexts.contains("三星健康深度增强与 SHM"));
        assertTrue("Health tab should show SHM compat", healthTexts.contains("Samsung Health Monitor 兼容"));
        assertTrue("Health tab should show Extend Unlock", healthTexts.contains("手机安全与延长解锁"));

        activity.switchToTab(3);
        shadowOf(Looper.getMainLooper()).idle();
        String accessTexts = collectText(activity.getWindow().getDecorView());
        assertTrue("Access tab should show Root pairing setup", accessTexts.contains("Root 一键配对准备"));
        assertTrue("Access tab should show Diagnostic Log", accessTexts.contains("诊断日志"));
        assertTrue("Access tab should show in-app notification listener section", accessTexts.contains("系统通知使用权"));
        assertTrue("Access tab should keep manual fallback link", accessTexts.contains("打开系统通知使用权页面"));

        controller.pause().stop().destroy();
    }

    @Test
    public void rootNotificationListenerBuildsAllowAndDisallowCommands() throws Exception {
        ComponentName listener = new ComponentName(Catalog.WEAR, "com.samsung.android.app.watchmanager.NotificationService");
        assertEquals(
                "cmd notification allow_listener " + listener.flattenToString() + " 0",
                HyperOsRootKeepAlive.buildNotificationListenerCommand(listener, 0, true)
        );
        assertEquals(
                "cmd notification disallow_listener " + listener.flattenToString() + " 10",
                HyperOsRootKeepAlive.buildNotificationListenerCommand(listener, 10, false)
        );
        List<String> executed = new ArrayList<>();
        String ok = HyperOsRootKeepAlive.setNotificationListener(command -> {
            executed.add(command);
            return new KeepAliveEngine.CommandResult(0, "");
        }, 0, listener, true);
        assertEquals("", ok);
        assertEquals(1, executed.size());
        assertTrue(executed.get(0).startsWith("cmd notification allow_listener "));

        assertThrows(IllegalArgumentException.class, () ->
                HyperOsRootKeepAlive.buildNotificationListenerCommand(
                        new ComponentName(Catalog.WEAR, "bad;rm -rf /"), 0, true));
    }

    private static String collectText(View root) {
        List<String> out = new ArrayList<>();
        walk(root, out);
        return String.join("\n", out);
    }

    private static void walk(View view, List<String> out) {
        if (view instanceof TextView tv && tv.getText() != null) {
            out.add(tv.getText().toString());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                walk(group.getChildAt(i), out);
            }
        }
    }
}
