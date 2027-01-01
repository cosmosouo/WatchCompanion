package cn.watchcompanion.toolbox;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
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
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, instrumentedPackages = "cn.watchcompanion.toolbox", shadows = {CatalogSourcesTest.Http.class, GooglePlayDownloadsTest.Play.class})
public class UiQualityAuditTest {
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        CatalogSourcesTest.Http.reset();
        GooglePlayDownloadsTest.Play.reset();
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch", 0);
        prefs.edit().clear().commit();
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void sheetBodyScrollsWithoutDismissingAndHeaderStillCloses() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            layoutAt(activity, 390, 844);
            CompanionUi ui = new CompanionUi(activity, "light");
            var sheet = ui.sheet("应用详情");
            View details = new View(activity);
            details.setClickable(true);
            sheet.body.addView(details, ViewGroup.LayoutParams.MATCH_PARENT, ui.tokens.dp(1500));
            sheet.show();
            View decor = sheet.dialog.getWindow().getDecorView();
            layoutView(decor, ui.tokens.dp(390), ui.tokens.dp(620));
            ScrollView viewport = (ScrollView) sheet.body.getParent();
            assertTrue(viewport.canScrollVertically(1));
            swipe(viewport, ui.tokens.dp(360), ui.tokens.dp(100));
            assertTrue(sheet.scrollY() > 0);
            viewport.scrollTo(0, ui.tokens.dp(40));
            swipe(viewport, ui.tokens.dp(100), ui.tokens.dp(360));
            assertEquals(0, sheet.scrollY());
            assertTrue(sheet.dialog.isShowing());
            swipe(viewport, ui.tokens.dp(100), ui.tokens.dp(360));
            assertTrue(sheet.dialog.isShowing());
            View header = (View) find(decor, "应用详情").getParent();
            swipe(header, ui.tokens.dp(12), ui.tokens.dp(112));
            assertFalse(sheet.dialog.isShowing());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private static void swipe(View target, int startY, int endY) {
        long start = SystemClock.uptimeMillis();
        for (int step = 0; step <= 9; step++) {
            int action = step == 0 ? MotionEvent.ACTION_DOWN
                    : step == 9 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            float position = startY + (endY - startY) * Math.min(step, 8) / 8f;
            MotionEvent event = MotionEvent.obtain(start, start + step * 40L, action,
                    target.getWidth() / 2f, position, 0);
            target.dispatchTouchEvent(event);
            event.recycle();
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xxhdpi")
    public void phoneLightAndDarkScreensPassLayoutTouchAndCaptureChecks() throws Exception {
        prefs.edit().putString("appearance", "light").commit();
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            View content = layoutAt(activity, 390, 844);
            assertTouchTargetsAndBounds(content, activity.getResources().getDisplayMetrics().density);
            assertUpdateChoices(content);
            capture(content, "updates-light.png");

            click(content, "更新源");
            Dialog sheet = ShadowDialog.getLatestDialog();
            assertNotNull(sheet);
            assertTrue(sheet.isShowing());
            View sheetDecor = sheet.getWindow().getDecorView();
            layoutView(sheetDecor, Math.round(390 * activity.getResources().getDisplayMetrics().density),
                    Math.round(620 * activity.getResources().getDisplayMetrics().density));
            assertTouchTargetsAndBounds(sheetDecor, activity.getResources().getDisplayMetrics().density);
            capture(sheetDecor, "store-sheet-light.png");
            sheet.dismiss();
            shadowOf(Looper.getMainLooper()).idle();

            click(content, "安装器");
            Dialog installer = ShadowDialog.getLatestDialog();
            assertTrue(installer.isShowing());
            assertNotNull(find(installer.getWindow().getDecorView(), "安装器设置"));
            installer.dismiss();
            shadowOf(Looper.getMainLooper()).idle();

            click(content, "权限设置");
            View accessContent = layoutAt(activity, 390, 844);
            assertTouchTargetsAndBounds(accessContent, activity.getResources().getDisplayMetrics().density);
            capture(accessContent, "access-light.png");
        } finally {
            controller.pause().stop().destroy();
        }

        prefs.edit().putString("appearance", "dark").commit();
        ActivityController<MainActivity> darkController = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = darkController.get();
            View updatesDark = layoutAt(activity, 390, 844);
            assertTouchTargetsAndBounds(updatesDark, activity.getResources().getDisplayMetrics().density);
            capture(updatesDark, "updates-dark.png");

            click(updatesDark, "权限设置");
            View accessDark = layoutAt(activity, 390, 844);
            assertTouchTargetsAndBounds(accessDark, activity.getResources().getDisplayMetrics().density);
            capture(accessDark, "access-dark.png");
        } finally {
            darkController.pause().stop().destroy();
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xxhdpi")
    public void compactScreenWithLargeFontHasNoOverflowOrSmallTouchTargets() throws Exception {
        prefs.edit().putString("appearance", "light").commit();
        Configuration cfg = RuntimeEnvironment.getApplication().getResources().getConfiguration();
        cfg.fontScale = 1.3f;
        RuntimeEnvironment.getApplication().getResources().updateConfiguration(
                cfg, RuntimeEnvironment.getApplication().getResources().getDisplayMetrics());

        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            View content = layoutAt(activity, 320, 568);
            assertTouchTargetsAndBounds(content, activity.getResources().getDisplayMetrics().density);
            assertUpdateChoices(content);
            capture(content, "updates-compact.png");

            click(content, "设置");
            Dialog settings = ShadowDialog.getLatestDialog();
            View decor = settings.getWindow().getDecorView();
            float density = activity.getResources().getDisplayMetrics().density;
            layoutView(decor, content.getWidth(), Math.round(300 * density));
            assertTouchTargetsAndBounds(decor, density);
            capture(decor, "settings-compact.png");
            EditText search = (EditText) find(decor, "搜索设置");
            assertSame(find(decor, "设置").getParent(), search.getParent().getParent());
            View results = find(decor, "应用语言");
            while (!(results instanceof ScrollView)) results = (View) results.getParent();
            int[] before = new int[2];
            search.getLocationInWindow(before);
            results.scrollTo(0, Math.round(40 * density));
            assertTrue(results.getScrollY() > 0);
            int[] after = new int[2];
            search.getLocationInWindow(after);
            assertArrayEquals(before, after);
            search.setText("语言");
            layoutView(decor, content.getWidth(), Math.round(300 * density));
            assertEquals(0, results.getScrollY());
            search.getLocationInWindow(after);
            assertArrayEquals(before, after);
            assertTouchTargetsAndBounds(decor, density);
            click(decor, "清空搜索");
            click(decor, "关闭");
            assertFalse(settings.isShowing());

            click(content, "权限设置");
            View access = layoutAt(activity, 320, 568);
            assertTouchTargetsAndBounds(access, activity.getResources().getDisplayMetrics().density);
        } finally {
            cfg.fontScale = 1.0f;
            RuntimeEnvironment.getApplication().getResources().updateConfiguration(
                    cfg, RuntimeEnvironment.getApplication().getResources().getDisplayMetrics());
            controller.pause().stop().destroy();
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h960dp-xxhdpi")
    public void tabletScreenCentersContentWithinMaxWidth() throws Exception {
        prefs.edit().putString("appearance", "light").commit();
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            float density = activity.getResources().getDisplayMetrics().density;
            View content = layoutAt(activity, 720, 960);
            assertTouchTargetsAndBounds(content, density);
            ViewGroup root = (ViewGroup) ((ViewGroup) content).getChildAt(0);
            assertTrue("Tablet header should be constrained to <= 640dp",
                    root.getChildAt(0).getWidth() <= Math.round(640 * density) + 2);
            capture(content, "updates-tablet.png");
        } finally {
            controller.pause().stop().destroy();
        }
    }

    static void auditTab(MainActivity activity, int widthDp, int heightDp, String focus, String screenshot) throws Exception {
        View content = layoutAt(activity, widthDp, heightDp);
        assertTouchTargetsAndBounds(content, activity.getResources().getDisplayMetrics().density);
        View label = find(content, focus);
        assertNotNull(focus, label);
        View row = (View) label.getParent().getParent();
        row.requestRectangleOnScreen(new android.graphics.Rect(0, 0, row.getWidth(), row.getHeight()), true);
        capture(content, screenshot);
    }

    private static View layoutAt(MainActivity activity, int widthDp, int heightDp) {
        float density = activity.getResources().getDisplayMetrics().density;
        View content = activity.findViewById(android.R.id.content);
        layoutView(content, Math.round(widthDp * density), Math.round(heightDp * density));
        return content;
    }

    private static void layoutView(View view, int widthPx, int heightPx) {
        view.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        );
        view.layout(0, 0, widthPx, heightPx);
    }

    private static void assertTouchTargetsAndBounds(View root, float density) {
        int minTouchPx = Math.round(48 * density) - 2;
        List<String> violations = new ArrayList<>();
        inspect(root, root.getWidth(), minTouchPx, violations);
        assertTrue("UI quality violations:\n" + String.join("\n", violations), violations.isEmpty());
    }

    private static void inspect(View view, int rootWidth, int minTouchPx, List<String> violations) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof Switch && view.getParent() instanceof ViewGroup row
                && row.getChildAt(0) instanceof ViewGroup labels) {
            if (labels.getRight() > view.getLeft()) violations.add("Switch overlaps text: " + describe(row));
            for (int i = 0; i < labels.getChildCount(); i++) {
                if (!(labels.getChildAt(i) instanceof TextView label)) continue;
                android.text.Layout layout = label.getLayout();
                if (layout == null || layout.getHeight() > label.getHeight()) {
                    violations.add("Clipped switch label: " + describe(label));
                    continue;
                }
                for (int line = 0; line < layout.getLineCount(); line++) {
                    if (layout.getEllipsisCount(line) > 0 || layout.getLineMax(line) > layout.getWidth() + 1) {
                        violations.add("Truncated switch label: " + describe(label));
                    }
                }
            }
        }
        if (view instanceof Button || view instanceof ImageButton || view instanceof Switch
                || view instanceof RadioButton || view instanceof CheckBox) {
            if (view.getHeight() < minTouchPx || view.getWidth() < minTouchPx) {
                violations.add("Small touch target: " + describe(view) + " = " + view.getWidth() + "x" + view.getHeight());
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int limit = group.getWidth();
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                if (limit > 0 && child.getRight() > limit + 2) {
                    violations.add("Horizontal overflow: " + describe(child) + " right=" + child.getRight() + " > parent=" + limit);
                }
                inspect(child, rootWidth, minTouchPx, violations);
            }
        }
    }

    private static String describe(View v) {
        if (v instanceof TextView) return v.getClass().getSimpleName() + "('" + ((TextView) v).getText() + "')";
        if (v.getContentDescription() != null) return v.getClass().getSimpleName() + "(@" + v.getContentDescription() + ")";
        return v.getClass().getSimpleName();
    }

    private static void capture(View view, String fileName) throws Exception {
        int w = Math.max(1, view.getWidth());
        int h = Math.max(1, view.getHeight());
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        view.draw(canvas);
        File dir = new File("build/reports/ui-screenshots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, fileName))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally {
            bitmap.recycle();
        }
    }

    private static void assertUpdateChoices(View content) {
        View source = clickable(content, "更新源");
        View installer = clickable(content, "安装器");
        assertSame(source.getParent(), installer.getParent());
        assertEquals(source.getTop(), installer.getTop());
        assertTrue(source.getRight() < installer.getLeft());
        assertTrue(Math.abs(source.getWidth() - installer.getWidth()) <= 1);
        assertTrue(source.getHeight() >= Math.round(48 * content.getResources().getDisplayMetrics().density));
        assertEquals(source.getHeight(), installer.getHeight());
    }

    private static View clickable(View parent, String label) {
        View target = find(parent, label);
        assertNotNull(label, target);
        while (!target.isClickable()) target = (View) target.getParent();
        assertTrue(target.isEnabled());
        return target;
    }

    private static void click(View parent, String label) {
        clickable(parent, label).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static View find(View v, String label) {
        if ((v instanceof TextView && label.contentEquals(((TextView) v).getText())) || label.equals(v.getContentDescription())) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }
}
