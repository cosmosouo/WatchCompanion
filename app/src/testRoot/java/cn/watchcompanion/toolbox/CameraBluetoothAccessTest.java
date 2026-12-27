package cn.watchcompanion.toolbox;

import android.app.AppOpsManager;
import cn.watchcompanion.toolbox.KeepAliveEngine.CommandResult;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

import static cn.watchcompanion.toolbox.CameraBluetoothAccess.*;
import static org.junit.Assert.*;

public class CameraBluetoothAccessTest {
    private static final String GRANT = "/system/bin/pm grant --user 10 com.android.camera android.permission.BLUETOOTH_CONNECT";
    private final List<String> commands = new ArrayList<>();
    private final AtomicReference<CameraBluetoothAccess> access = new AtomicReference<>(MISSING);

    private String run(CameraBluetoothAccess readback, int exitCode) throws InterruptedException {
        return repair(command -> {
            commands.add(command);
            if (command.equals("id -u")) return new CommandResult(0, "0");
            assertEquals(GRANT, command);
            access.set(readback);
            return new CommandResult(exitCode, "");
        }, 10, access::get);
    }

    @Test public void grantsOnlyConnectForThisProfileAndDoesNotRepeat() throws Exception {
        assertTrue(run(GRANTED, 0).contains("已生效"));
        assertEquals(GRANTED.label, run(GRANTED, 0));
        assertEquals(List.of("id -u", GRANT), commands);
    }

    @Test public void allStatesExceptMissingSkipRoot() throws Exception {
        for (CameraBluetoothAccess state : values()) {
            if (state == MISSING) continue;
            access.set(state);
            assertEquals(state.label, run(GRANTED, 0));
        }
        assertTrue(commands.isEmpty());
    }

    @Test public void revalidatesAfterRootPromptBeforeGranting() throws Exception {
        for (CameraBluetoothAccess changed : List.of(UNAVAILABLE, UNDECLARED, GRANTED)) {
            access.set(MISSING);
            String result = repair(command -> {
                assertEquals("id -u", command);
                access.set(changed);
                return new CommandResult(0, "0");
            }, 10, access::get);
            assertEquals(changed.label, result);
        }
    }

    @Test public void requiresSuccessfulExitAndVerifiedPermission() throws Exception {
        assertTrue(run(MISSING, 0).contains("未能完成授权"));
        assertTrue(run(MISSING, 1).contains("未能完成授权"));
        assertEquals(BLOCKED.label, run(BLOCKED, 0));
        access.set(MISSING);
        assertEquals(UNVERIFIED.label, run(UNVERIFIED, 0));
        access.set(MISSING);
        assertTrue(run(GRANTED, 1).contains("未能完成授权"));
    }

    @Test public void deniedOrUnavailableRootOffersManualSettings() throws Exception {
        assertTrue(repair(command -> {
            assertEquals("id -u", command);
            return new CommandResult(0, "2000");
        }, 10, access::get).contains("未获得 Root"));
        assertTrue(repair(command -> { throw new IOException(); }, 10, access::get).contains("手动允许"));
        assertTrue(repair(command -> {
            if (command.equals("id -u")) return new CommandResult(0, "0");
            throw new SecurityException();
        }, 10, access::get).contains("未能完成授权"));
    }

    @Test public void distinguishesRestrictionsFromMissingAndUnverifiedAccess() {
        assertEquals(BLOCKED, fromMode(AppOpsManager.MODE_IGNORED));
        assertEquals(BLOCKED, fromMode(AppOpsManager.MODE_ERRORED));
        assertEquals(GRANTED, fromMode(AppOpsManager.MODE_ALLOWED));
        assertEquals(GRANTED, fromMode(AppOpsManager.MODE_DEFAULT));
        assertEquals(UNVERIFIED, fromMode(AppOpsManager.MODE_FOREGROUND));
        assertFalse(BLOCKED.canPreview());
        assertFalse(MISSING.canPreview());
        assertTrue(UNVERIFIED.canPreview());
    }
}
