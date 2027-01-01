package io.github.watchsync;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import io.github.watchsync.HealthSamples.Metric;
import io.github.watchsync.HealthSamples.Row;
import io.github.watchsync.HealthSamples.Stage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Private, request-scoped handoff from Samsung's source adapter to Xiaomi's native writer. */
final class HealthExchange {
    static final int ALL = (1 << Metric.values().length) - 1;
    private static final String MASK = "health_enabled_mask";
    private static final long REQUEST_TTL = 5 * 60_000L;
    private static final long EXPIRY = 10 * 60_000L;
    private static final long SCAN_INTERVAL = 30_000L;
    private static final long OPEN_INTERVAL = 120_000L;
    private final SharedPreferences state;
    private final HealthSession session;
    private final Runnable wakeSource;
    private final Runnable wakeTarget;
    private final ScheduledExecutorService work = Executors.newSingleThreadScheduledExecutor();
    private long generation = java.util.concurrent.ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE / 2);
    private long lastScan = -1;
    private long lastSupplement = -1;
    private long lastForegroundScan = -1;
    private boolean watchMissing;
    private int supplementMask;
    private int priorWritten;
    private boolean priorDelivered;
    private boolean requested;
    private boolean wakeScheduled;
    private long scanUntil;
    private long validUntil;
    private boolean partial;
    private int incompleteMask;
    private boolean unsupportedExercise;
    private int enabledMask;
    private String status = "waiting";
    private HealthCapture capture;
    private HealthCapture.Delivery delivery = new HealthCapture.Delivery();
    private List<Row> rows = List.of();
    private final int[] metricReads = new int[Metric.values().length];
    private final int[] metricWrites = new int[Metric.values().length];
    private final int[] metricFailures = new int[Metric.values().length];

    HealthExchange(SharedPreferences state, Runnable wakeSource, Runnable wakeTarget) {
        this.state = state;
        session = new HealthSession(state, "health_approved_pair");
        this.wakeSource = wakeSource;
        this.wakeTarget = wakeTarget;
        enabledMask = state.getInt(MASK, 0);
        requested = enabledMask != 0;
    }

    synchronized boolean configure(int selected, boolean authorize, boolean revoke) {
        int allowed = selected & ALL;
        if (allowed == enabledMask && !authorize && !revoke) return true;
        var edit = state.edit().putInt(MASK, allowed);
        if (revoke || authorize) session.editApproval(edit, authorize && !revoke);
        boolean saved = edit.commit();
        if (saved && (revoke || authorize)) session.configureApproval(authorize && !revoke);
        enabledMask = saved ? allowed : 0;
        clear();
        lastScan = -1;
        lastSupplement = -1;
        lastForegroundScan = -1;
        requested = enabledMask != 0;
        status = "waiting";
        DiagnosticLog.health("configure", "mask=" + enabledMask + ", saved=" + saved);
        signalSource();
        return saved;
    }

    synchronized int mask() { return enabledMask; }

    synchronized void updateSession(boolean reading, String identity) {
        if (!session.record(reading, identity, SystemClock.elapsedRealtime()) || enabledMask == 0) return;
        clear();
        lastScan = -1;
        lastSupplement = -1;
        lastForegroundScan = -1;
        requested = true;
        status = "waiting";
        signalSource();
    }

    synchronized void requestOnOpen(boolean source) {
        long now = SystemClock.elapsedRealtime();
        discardExpired(now);
        if (source && canSupplement(now)) return;
        if (enabledMask != 0 && rows.isEmpty() && (lastScan < 0 || now - lastScan >= OPEN_INTERVAL)) {
            requested = true;
            signalSource();
        }
    }

    private boolean canSupplement(long elapsed) {
        return incompleteMask != 0 && (incompleteMask & ~HealthSamples.WORKOUTS) == 0
                && ("source_partial".equals(status) || "source_error".equals(status))
                && (lastSupplement < 0 || elapsed - lastSupplement >= OPEN_INTERVAL);
    }

    synchronized void sourceChanged() {
        if (enabledMask == 0) return;
        discardExpired(SystemClock.elapsedRealtime());
        requested = true;
        signalSource();
    }

    synchronized Bundle sourceRequest(String identity) {
        return sourceRequest(identity, false);
    }

    synchronized Bundle sourceRequest(String identity, boolean foreground) {
        int mask = enabledMask;
        if (mask == 0) return Bundle.EMPTY;
        long elapsed = SystemClock.elapsedRealtime();
        discardExpired(elapsed);
        if (!session.matches(true, identity, elapsed)) return Bundle.EMPTY;
        if (capture != null || !rows.isEmpty()) return Bundle.EMPTY;
        boolean recover = foreground && watchMissing
                && (lastForegroundScan < 0 || elapsed - lastForegroundScan >= OPEN_INTERVAL);
        boolean supplement = !requested && foreground && canSupplement(elapsed);
        if (!requested && !supplement && !recover) return Bundle.EMPTY;
        if (!supplement && !recover && lastScan >= 0 && elapsed - lastScan < SCAN_INTERVAL) {
            signalSource();
            return Bundle.EMPTY;
        }
        if (supplement) {
            mask = incompleteMask;
            int written = priorWritten + delivery.written();
            boolean delivered = "source_partial".equals(status);
            clearDelivery();
            priorWritten = written;
            priorDelivered = delivered;
            supplementMask = mask;
            lastSupplement = elapsed;
        } else {
            clear();
            requested = false;
            lastScan = elapsed;
            if (foreground) lastForegroundScan = elapsed;
        }
        long now = System.currentTimeMillis() / 1000;
        scanUntil = elapsed + REQUEST_TTL;
        capture = new HealthCapture(mask, now);
        status = "reading";
        DiagnosticLog.health(supplement ? "workout_read_start" : "read_start", "mask=" + mask + ", foreground=" + foreground);
        long current = generation;
        work.schedule(() -> expire(current), REQUEST_TTL, TimeUnit.MILLISECONDS);
        var request = new Bundle();
        request.putLong("generation", generation);
        request.putInt("mask", mask);
        request.putLong("now", now);
        return request;
    }

    synchronized boolean sourceChunk(Bundle contents) {
        if (!validSource(contents)) return false;
        var page = contents.getParcelableArrayList("page", Bundle.class);
        if (page == null || page.isEmpty() || page.size() > HealthCapture.PAGE_SIZE) return false;
        try {
            var decoded = new ArrayList<Row>();
            for (Bundle item : page) decoded.add(decode(item));
            return capture.append(contents.getInt("cursor", -1), decoded);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return false;
        }
    }

    synchronized boolean sourceFinished(Bundle receipt) {
        if (!validSource(receipt)) return false;
        int requestedMetrics = supplementMask == 0 ? enabledMask : supplementMask;
        int previous = priorWritten;
        boolean delivered = priorDelivered;
        if (!receipt.getBoolean("success")) {
            readFailed();
            return true;
        }
        List<Row> incoming = capture.complete(receipt.getInt("count", -1));
        if (incoming == null) return false;
        clearDelivery();
        priorWritten = previous;
        priorDelivered = delivered;
        for (Row row : incoming) metricReads[row.metric().ordinal()]++;
        if ((requestedMetrics & Metric.EXERCISE.bit()) != 0) {
            unsupportedExercise = receipt.getBoolean("unsupportedExercise");
        }
        incompleteMask = receipt.getInt("incompleteMask") & requestedMetrics;
        partial = receipt.getBoolean("partial") || incompleteMask != 0;
        DiagnosticLog.health("read_finished", "rows=" + incoming.size() + ", partial=" + partial
                + ", incompleteMask=" + incompleteMask);
        if (incoming.isEmpty()) {
            watchMissing = !priorDelivered && receipt.getBoolean("watchMissing") && incompleteMask == enabledMask;
            if (watchMissing) status = "watch_missing";
            else if (priorDelivered) status = partial ? "source_partial" : "written";
            else status = partial ? "source_error" : "no_records";
            reportMetrics();
            signalSource();
            return true;
        }
        rows = incoming;
        validUntil = SystemClock.elapsedRealtime() + EXPIRY;
        status = "pending";
        long current = generation;
        work.schedule(() -> expire(current), EXPIRY, TimeUnit.MILLISECONDS);
        wakeTarget.run();
        return true;
    }

    private void readFailed() {
        int missing = supplementMask;
        int previous = priorWritten;
        boolean delivered = priorDelivered;
        clearDelivery();
        priorWritten = previous;
        priorDelivered = delivered;
        incompleteMask = missing;
        partial = missing != 0;
        status = delivered ? "source_partial" : "source_error";
        DiagnosticLog.health("read_failed", status);
        signalSource();
    }

    private boolean validSource(Bundle request) {
        return request != null && capture != null && request.getLong("generation", -1) == generation
            && scanUntil > SystemClock.elapsedRealtime() && enabledMask != 0
            && session.matches(true, request.getString("session"), SystemClock.elapsedRealtime());
    }

    private synchronized void expire(long target) {
        if (target != generation) return;
        if (capture != null) {
            readFailed();
        } else if (!rows.isEmpty()) {
            clear();
            status = "waiting";
            signalSource();
        }
    }

    private void discardExpired(long now) {
        if (capture != null && now >= scanUntil || !rows.isEmpty() && now >= validUntil) expire(generation);
    }

    private void signalSource() {
        if (!requested || wakeScheduled || capture != null || !rows.isEmpty()) return;
        wakeScheduled = true;
        long delay = lastScan < 0 ? 0 : Math.max(0, SCAN_INTERVAL - (SystemClock.elapsedRealtime() - lastScan));
        work.schedule(() -> {
            synchronized (this) {
                wakeScheduled = false;
                if (!requested || capture != null || !rows.isEmpty()) return;
                status = "requested";
            }
            wakeSource.run();
        }, delay, TimeUnit.MILLISECONDS);
    }

    private int pageEnd() {
        int cursor = delivery.cursor();
        Metric metric = rows.get(cursor).metric();
        if (metric == Metric.EXERCISE) return cursor + 1;
        int limit = delivery.end(rows.size());
        int end = cursor + 1;
        while (end < limit && rows.get(end).metric() == metric) end++;
        return end;
    }

    synchronized Bundle pending(String identity) {
        discardExpired(SystemClock.elapsedRealtime());
        signalSource();
        int cursor = delivery.cursor();
        if (!canDeliver(identity)) return Bundle.EMPTY;
        int end = pageEnd();
        var page = new ArrayList<Bundle>();
        for (Row row : rows.subList(cursor, end)) page.add(encode(row));
        Bundle result = new Bundle();
        result.putLong("generation", generation);
        result.putInt("cursor", cursor);
        result.putInt("attempt", delivery.attempt());
        result.putParcelableArrayList("page", page);
        return result;
    }

    private boolean canDeliver(String identity) {
        long now = SystemClock.elapsedRealtime();
        return !rows.isEmpty() && now < validUntil && enabledMask != 0 && session.matches(false, identity, now);
    }

    synchronized boolean validate(Bundle page) {
        // A failed batch can be split and reissued at the same cursor.
        return page != null && page.getLong("generation", -1) == generation
            && page.getInt("cursor", -1) == delivery.cursor()
            && page.getInt("attempt", -1) == delivery.attempt()
            && canDeliver(page.getString("session"));
    }

    synchronized void acknowledge(Bundle page) {
        if (!validate(page)) return;
        boolean success = page.getBoolean("success");
        int metric = rows.get(delivery.cursor()).metric().ordinal();
        int previousWritten = delivery.written();
        int previousFailed = delivery.failed();
        delivery.acknowledge(pageEnd(), success, success ? page.getInt("written") : 0);
        metricWrites[metric] += delivery.written() - previousWritten;
        metricFailures[metric] += delivery.failed() - previousFailed;
        if (delivery.cursor() == rows.size()) {
            if (delivery.failed() == rows.size() && !priorDelivered) status = "destination_error";
            else if (delivery.failed() != 0) status = "written_partial";
            else status = partial ? "source_partial" : "written";
            DiagnosticLog.health("write", status + ", written=" + delivery.written() + ", failed=" + delivery.failed());
            reportMetrics();
            rows = List.of();
            signalSource();
        } else {
            status = success || page.getInt("cursor") != delivery.cursor() ? "pending" : "retrying";
            if (!success) DiagnosticLog.health("write_failed", "cursor=" + delivery.cursor() + ", failed=" + delivery.failed());
        }
    }

    private void reportMetrics() {
        StringBuilder report = new StringBuilder("read/written/failed");
        for (Metric metric : Metric.values()) {
            if ((enabledMask & metric.bit()) == 0) continue;
            int index = metric.ordinal();
            report.append(' ').append(metric.name()).append('=').append(metricReads[index])
                    .append('/').append(metricWrites[index]).append('/').append(metricFailures[index]);
            if ((incompleteMask & metric.bit()) != 0) report.append("(partial)");
        }
        DiagnosticLog.health("metrics", report.toString());
    }

    synchronized Bundle status() {
        Bundle result = new Bundle();
        long now = SystemClock.elapsedRealtime();
        result.putString("status", enabledMask != 0 && !session.approves(now) ? session.waiting(now) : status);
        result.putInt("written", priorWritten + delivery.written());
        result.putInt("failed", delivery.failed());
        result.putBoolean("sourcePartial", partial);
        result.putInt("incompleteMask", incompleteMask);
        result.putIntArray("metricReads", metricReads.clone());
        result.putBoolean("unsupportedExercise", unsupportedExercise);
        result.putIntArray("metricWrites", metricWrites.clone());
        result.putIntArray("metricFailures", metricFailures.clone());
        return result;
    }

    private void clear() {
        unsupportedExercise = false;
        java.util.Arrays.fill(metricReads, 0);
        java.util.Arrays.fill(metricWrites, 0);
        java.util.Arrays.fill(metricFailures, 0);
        clearDelivery();
    }

    private void clearDelivery() {
        generation++;
        watchMissing = false;
        priorWritten = 0;
        priorDelivered = false;
        supplementMask = 0;
        partial = false;
        incompleteMask = 0;
        scanUntil = 0;
        capture = null;
        validUntil = 0;
        delivery = new HealthCapture.Delivery();
        rows = List.of();
    }

    static Bundle encode(Row row) {
        Bundle packet = new Bundle();
        packet.putInt("metric", row.metric().ordinal());
        packet.putLong("time", row.time());
        packet.putLong("end", row.end());
        packet.putInt("offset", row.offset());
        packet.putDouble("value", row.value());
        if (!row.stages().isEmpty()) {
            long[] stages = new long[row.stages().size() * 3];
            int i = 0;
            for (Stage stage : row.stages()) {
                stages[i++] = stage.start();
                stages[i++] = stage.end();
                stages[i++] = stage.type();
            }
            packet.putLongArray("stages", stages);
        }
        return packet;
    }

    static Row decode(Bundle packet) {
        int type = packet.getInt("metric", -1);
        if (type < 0 || type >= Metric.values().length) throw new IllegalArgumentException("Unknown health metric");
        var stages = new ArrayList<Stage>();
        long[] raw = packet.getLongArray("stages");
        if (raw != null) {
            if (raw.length % 3 != 0 || raw.length > 768) throw new IllegalArgumentException("Invalid sleep stage list");
            for (int i = 0; i < raw.length; i += 3) {
                if (!HealthSamples.validStage(raw[i + 2])) throw new IllegalArgumentException("Invalid sleep stage");
                stages.add(new Stage(raw[i], raw[i + 1], (int) raw[i + 2]));
            }
        }
        return new Row(Metric.values()[type], packet.getLong("time"), packet.getLong("end"), packet.getInt("offset"),
            packet.getDouble("value"), List.copyOf(stages));
    }
}
