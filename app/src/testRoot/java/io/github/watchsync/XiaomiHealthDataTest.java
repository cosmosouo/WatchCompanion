package io.github.watchsync;

import static org.junit.Assert.*;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class XiaomiHealthDataTest {
    private static final class DatabaseLockedException extends Exception { }

    @Test public void invalidatedBatchStopsBeforeAnotherWrite() throws Exception {
        var checks = new AtomicInteger();
        var writes = new AtomicInteger();
        boolean wrote = XiaomiHealthData.writeWithLockRetry(() -> checks.incrementAndGet() == 1, () -> {
            writes.incrementAndGet();
            throw new Exception(new DatabaseLockedException());
        });
        assertFalse(wrote);
        assertEquals(2, checks.get());
        assertEquals(1, writes.get());
    }

    @Test public void validBatchRechecksBeforeEachRetry() throws Exception {
        var checks = new AtomicInteger();
        var writes = new AtomicInteger();
        assertTrue(XiaomiHealthData.writeWithLockRetry(() -> checks.incrementAndGet() <= 3, () -> {
            assertEquals(checks.get(), writes.incrementAndGet());
            if (writes.get() < 3) throw new DatabaseLockedException();
        }));
        assertEquals(3, writes.get());
    }
}
