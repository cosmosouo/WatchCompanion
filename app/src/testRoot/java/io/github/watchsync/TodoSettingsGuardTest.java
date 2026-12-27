package io.github.watchsync;

import static org.junit.Assert.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.Test;

public class TodoSettingsGuardTest {
    private final TodoSettingsGuard guard = new TodoSettingsGuard();

    @Test public void onlySuppressesBroadcastInsideNotesSettingsReply() throws Throwable {
        assertFalse(guard.isEcho(null));
        Object response = new Object();
        assertSame(response, guard.receive(true, "setting_item", () -> {
            assertTrue(guard.isEcho(null));
            assertFalse(guard.isEcho(List.of("watch")));
            assertFalse(CompletableFuture.supplyAsync(() -> guard.isEcho(null)).join());
            return response;
        }));
        assertFalse(guard.isEcho(null));
    }

    @Test public void nativeSettingsAndTodoPayloadsStillRunNormally() throws Throwable {
        guard.receive(true, "setting_item", () -> {
            assertEquals(false, guard.receive(false, "setting_item", () -> guard.isEcho(null)));
            assertEquals(false, guard.receive(true, "sync_operation_v2", () -> guard.isEcho(null)));
            assertTrue(guard.isEcho(null));
            return null;
        });
    }

    @Test public void failedMessageDoesNotBlockNextHandshake() throws Throwable {
        IllegalStateException failure = new IllegalStateException();
        try {
            guard.receive(true, "setting_item", () -> { throw failure; });
            fail("expected original failure");
        } catch (IllegalStateException expected) {
            assertSame(failure, expected);
        }
        assertFalse(guard.isEcho(null));
    }
}
