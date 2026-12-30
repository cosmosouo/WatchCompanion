package io.github.watchsync;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.Log;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class ObservedRefresh {
    static final long RETRY_MS = 5_000;
    private final ScheduledExecutorService worker;
    private final Runnable register;
    private final LongSupplier refresh;
    private final AtomicBoolean queued = new AtomicBoolean();
    private ScheduledFuture<?> fallback;
    private boolean observing;

    ObservedRefresh(ScheduledExecutorService worker, ContentResolver resolver, Uri event, LongSupplier refresh) {
        this(worker, callback -> resolver.registerContentObserver(event, false, ClockBridge.observe(callback)), refresh);
    }

    ObservedRefresh(ScheduledExecutorService worker, Consumer<Runnable> register, LongSupplier refresh) {
        this.worker = worker;
        this.register = () -> register.accept(this::request);
        this.refresh = refresh;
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
            next = observing ? delay : Math.min(delay, RETRY_MS);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("WatchSync", "Background refresh failed", failure);
        }
        fallback = worker.schedule(this::run, next, TimeUnit.MILLISECONDS);
    }
}
