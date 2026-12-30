package io.github.watchsync;

import static org.junit.Assert.*;

import java.util.ArrayDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Test;

public class ObservedRefreshTest {
    private final Worker worker = new Worker();

    private static final class Worker extends ScheduledThreadPoolExecutor {
        final ArrayDeque<Runnable> ready = new ArrayDeque<>();
        long delayMillis;

        Worker() {
            super(1);
            setRemoveOnCancelPolicy(true);
        }

        @Override public void execute(Runnable action) { ready.add(action); }

        @Override public ScheduledFuture<?> schedule(Runnable action, long delay, TimeUnit unit) {
            delayMillis = unit.toMillis(delay);
            return super.schedule(action, 1, TimeUnit.DAYS);
        }
    }

    @After public void stop() { worker.shutdownNow(); }

    @Test public void retriesDeniedRegistrationThenCoalescesSignalsAndKeepsOneFallback() {
        var callbacks = new ArrayDeque<Runnable>();
        var refresh = new ObservedRefresh(worker, callback -> {
            callbacks.add(callback);
            if (callbacks.size() == 1) throw new SecurityException();
        }, () -> 20_000);
        refresh.request();
        worker.ready.remove().run();
        assertEquals(5_000, worker.delayMillis);
        refresh.request();
        worker.ready.remove().run();
        assertEquals(20_000, worker.delayMillis);
        for (int attempt = 0; attempt < 50; attempt++) callbacks.getLast().run();
        assertEquals(1, worker.ready.size());
        worker.ready.remove().run();
        assertEquals(2, callbacks.size());
        assertEquals(1, worker.getQueue().size());
    }

    @Test public void aChangeDuringDrainSchedulesAnotherPassWithoutDelayingFullBatches() {
        var callbacks = new ArrayDeque<Runnable>();
        var refresh = new ObservedRefresh(worker, callbacks::add, () -> {
            if (callbacks.isEmpty()) return 20_000;
            callbacks.remove().run();
            return 1_000;
        });
        refresh.request();
        worker.ready.remove().run();
        assertEquals(1_000, worker.delayMillis);
        worker.ready.remove().run();
        assertTrue(worker.ready.isEmpty());
        assertEquals(20_000, worker.delayMillis);
        assertEquals(1, worker.getQueue().size());
    }

    @Test public void weatherThrottlesOnlyAfterSuccessfulPublication() {
        assertFalse(WeatherBridge.shouldPoll(true, true, 10, 120_009));
        assertTrue(WeatherBridge.shouldPoll(true, true, 10, 120_010));
        assertTrue(WeatherBridge.shouldPoll(true, false, 10, 42));
        assertTrue(WeatherBridge.shouldPoll(true, true, -1, 42));
        assertTrue(WeatherBridge.shouldPoll(false, true, 10, 42));
    }
}
