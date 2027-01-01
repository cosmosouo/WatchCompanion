package io.github.watchsync;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.Log;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class ObservedRefresh {
    static final long RETRY_MS = 5_000;
    private final ScheduledExecutorService worker;
    private final Runnable register;
    private final LongSupplier refresh;
    private final BooleanSupplier retryRegistration;
    private final AtomicBoolean queued = new AtomicBoolean();
    private ScheduledFuture<?> fallback;
    private boolean observing;

    static Consumer<Runnable> observe(ContentResolver resolver, Uri event) {
        return callback -> resolver.registerContentObserver(event, false, ClockBridge.observe(callback));
    }

    ObservedRefresh(ScheduledExecutorService worker, Consumer<Runnable> register, LongSupplier refresh) {
        this(worker, register, refresh, () -> true);
    }

    ObservedRefresh(ScheduledExecutorService worker, Consumer<Runnable> register, LongSupplier refresh,
            BooleanSupplier retryRegistration) {
        this.worker = worker;
        this.register = () -> register.accept(this::request);
        this.refresh = refresh;
        this.retryRegistration = retryRegistration;
    }

    void request() {
        if (!queued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            queued.set(false);
            if (fallback != null) fallback.cancel(false);
            run();
        });
    }

    private void run() {
        if (!observing) {
            try {
                register.run();
                observing = true;
            } catch (RuntimeException unavailable) {
                observing = false;
            }
        }
        long next = RETRY_MS;
        try {
            long delay = refresh.getAsLong();
            next = !observing && retryRegistration.getAsBoolean() ? Math.min(delay, RETRY_MS) : delay;
        } catch (RuntimeException | LinkageError failure) {
            Log.w("WatchSync", "Background refresh failed", failure);
        }
        fallback = worker.schedule(() -> {
            // An event already waiting on this worker will refresh and rearm the timer.
            if (!queued.get()) run();
        }, next, TimeUnit.MILLISECONDS);
    }
}
