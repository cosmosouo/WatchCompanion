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
        Runnable fallback;
        long delayMillis;

        Worker() {
            super(1);
            setRemoveOnCancelPolicy(true);
        }

        @Override public void execute(Runnable action) { ready.add(action); }

        @Override public ScheduledFuture<?> schedule(Runnable action, long delay, TimeUnit unit) {
            fallback = action;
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

    @Test public void disabledHealthKeepsItsLongIntervalEvenWhenRegistrationFails() {
        var enabled = new java.util.concurrent.atomic.AtomicBoolean(false);
        var denied = new java.util.concurrent.atomic.AtomicBoolean(true);
        var refresh = new ObservedRefresh(worker, callback -> {
            if (denied.get()) throw new SecurityException();
        }, () -> enabled.get() ? 20_000 : 120_000, enabled::get);
        refresh.request();
        worker.ready.remove().run();
        assertEquals(120_000, worker.delayMillis);
        enabled.set(true);
        refresh.request();
        worker.ready.remove().run();
        assertEquals(5_000, worker.delayMillis);
        denied.set(false);
        refresh.request();
        worker.ready.remove().run();
        assertEquals(20_000, worker.delayMillis);
        assertEquals(1, worker.getQueue().size());
    }

    @Test public void eventQueuedBehindDueTimerOnlyRefreshesOnce() {
        var callbacks = new ArrayDeque<Runnable>();
        var passes = new java.util.concurrent.atomic.AtomicInteger();
        var refresh = new ObservedRefresh(worker, callbacks::add, () -> {
            passes.incrementAndGet();
            return 20_000;
        });
        refresh.request();
        worker.ready.remove().run();
        callbacks.getFirst().run();
        worker.fallback.run();
        worker.ready.remove().run();
        assertEquals(2, passes.get());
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
