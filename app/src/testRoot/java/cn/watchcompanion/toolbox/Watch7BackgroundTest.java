package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import cn.watchcompanion.toolbox.KeepAliveEngine.CommandResult;
import io.github.watchsync.WatchSyncFacade;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class Watch7BackgroundTest {
    private static final String PLUGIN = WatchSyncFacade.WATCH7_PLUGIN;
    private static final String KEY = KeepAliveEngine.PREF_BACKUP_PREFIX + PLUGIN;
    private final List<String> writes = new ArrayList<>();
    private SharedPreferences prefs;
    private String lock = "ignore", policy = "miuiAuto";
    private int inspections;

    @Before public void setUp() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    private CommandResult run(String command) {
        if (command.equals("id -u")) return new CommandResult(0, "0");
        assertTrue(command, command.contains(PLUGIN));
        if (command.contains("appops get")) {
            assertTrue(command.endsWith("--user 10 " + PLUGIN));
            inspections++;
            return new CommandResult(0, "MIUIOP(10020): " + lock);
        }
        if (command.startsWith("content query")) {
            assertTrue(command.contains("userId=10"));
            return new CommandResult(0, policy == null ? "No result found."
                    : "Row: 0 pkgName=" + PLUGIN + ", userId=10, bgControl=" + policy);
        }
        writes.add(command);
        if (command.contains("appops set")) {
            assertTrue(command.endsWith("--user 10 " + PLUGIN + " 10020 allow"));
            lock = "allow";
        } else {
            assertTrue(command.startsWith("content update --uri " + KeepAliveEngine.POWERKEEPER_URI));
            assertTrue(command.contains("--bind bgControl:s:noRestrict"));
            assertTrue(command.contains("pkgName='" + PLUGIN + "' AND userId=10 AND bgControl='miuiAuto'"));
            assertTrue(prefs.contains(KEY));
            policy = "noRestrict";
        }
        return new CommandResult(0, "");
    }

    @Test public void repairsOnlyTwoConfirmedSettingsAndKeepsOriginalBackup() throws Exception {
        String report = Watch7Background.repair(this::run, prefs, 10, true, millis -> assertEquals(2000, millis));
        assertTrue(report.contains("已通过延时复查"));
        assertEquals(3, inspections);
        assertEquals(2, writes.size());
        assertEquals("miuiAuto", prefs.getString(KEY, null));
        Watch7Background.repair(this::run, prefs, 10, true, millis -> {});
        assertEquals(2, writes.size());
        prefs.edit().putString(KEY, "restrictBg").commit();
        policy = "miuiAuto";
        Watch7Background.repair(this::run, prefs, 10, true, millis -> {});
        assertEquals("restrictBg", prefs.getString(KEY, null));
    }

    @Test public void missingOrUserSelectedSettingsNeverCauseWrites() throws Exception {
        lock = "default";
        policy = null;
        String report = Watch7Background.repair(this::run, prefs, 10, true, millis -> {});
        assertTrue(report.contains("锁屏显示：未确认"));
        assertTrue(report.contains("省电策略：未确认"));
        policy = "restrictBg";
        Watch7Background.repair(this::run, prefs, 10, true, millis -> {});
        policy = "miuiAuto";
        Watch7Background.repair(this::run, prefs, 10, false, millis -> {});
        assertFalse(prefs.contains(KEY));
        prefs.edit().putString(KEY, "").commit();
        assertTrue(Watch7Background.repair(this::run, prefs, 10, true, millis -> {}).contains("备份失败"));
        assertTrue(writes.isEmpty());
    }

    @Test public void detectsReversionAfterSuccessfulImmediateRead() throws Exception {
        String report = Watch7Background.repair(this::run, prefs, 10, true, millis -> {
            assertEquals(2, inspections);
            lock = "ignore";
            policy = "miuiAuto";
        });
        assertTrue(report.contains("锁屏显示：已回退"));
        assertTrue(report.contains("智能限制（已回退）"));
        assertFalse(report.contains("已通过"));
    }

    @Test public void commandExitAloneNeverConfirmsSuccess() throws Exception {
        String report = Watch7Background.repair(command -> command.contains("appops set") || command.startsWith("content update")
                ? new CommandResult(0, "") : run(command), prefs, 10, true, millis -> {});
        assertTrue(report.contains("锁屏显示：未开启"));
        assertTrue(report.contains("智能限制"));
        assertFalse(report.contains("已通过"));
        assertFalse(report.contains("已回退"));
        assertThrows(IOException.class, () -> Watch7Background.repair(command -> {
            assertEquals("id -u", command);
            return new CommandResult(1, "denied");
        }, prefs, 10, true, millis -> {}));
    }
}
