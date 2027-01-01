package io.github.watchsync;

import android.os.Bundle;
import io.github.watchsync.HealthSamples.Metric;
import io.github.watchsync.HealthSamples.Row;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class HealthExchangeTest {
    private static final String SOURCE = "1".repeat(64);
    private static final String DESTINATION = "2".repeat(64);

    private HealthExchange exchange(boolean partial) {
        return exchange(Metric.HEART_RATE.bit() | Metric.OXYGEN.bit(),
                partial ? Metric.OXYGEN.bit() | Metric.EXERCISE.bit() : 0);
    }

    private HealthExchange exchange(int selected, int missing) {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("health-test", 0);
        var exchange = new HealthExchange(prefs, () -> {}, () -> {});
        assertTrue(exchange.configure(selected, true, false));
        exchange.updateSession(true, SOURCE);
        exchange.updateSession(false, DESTINATION);
        submitHeartRate(exchange, missing);
        return exchange;
    }

    private void submitHeartRate(HealthExchange exchange, int missing) {
        Bundle packet = exchange.sourceRequest(SOURCE);
        assertTrue(packet.containsKey("generation"));
        long time = packet.getLong("now") - 20;
        packet.putString("session", SOURCE);
        packet.putInt("cursor", 0);
        var row = new Row(Metric.HEART_RATE, time, time, 0, 72, List.of());
        packet.putParcelableArrayList("page", new ArrayList<>(List.of(HealthExchange.encode(row))));
        assertTrue(exchange.sourceChunk(packet));
        packet.putInt("count", 1);
        packet.putBoolean("success", true);
        packet.putInt("incompleteMask", missing);
        assertTrue(exchange.sourceFinished(packet));
    }

    private void finishPage(HealthExchange exchange) {
        Bundle page = exchange.pending(DESTINATION);
        assertTrue(page.containsKey("generation"));
        page.putString("session", DESTINATION);
        page.putBoolean("success", true);
        page.putInt("written", 1);
        exchange.acknowledge(page);
    }

    @Test public void mixedMetricsAreDeliveredSeparatelyAndOnlyFinalFailuresCount() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("mixed-metrics", 0);
        var exchange = new HealthExchange(prefs, () -> {}, () -> {});
        assertTrue(exchange.configure(HealthExchange.ALL, true, false));
        exchange.updateSession(true, SOURCE);
        exchange.updateSession(false, DESTINATION);
        var request = exchange.sourceRequest(SOURCE);
        long time = request.getLong("now") - 300;
        request.putString("session", SOURCE);
        request.putInt("cursor", 0);
        var rows = List.of(new Row(Metric.HEART_RATE, time, time, 0, 72, List.of()),
                new Row(Metric.OXYGEN, time, time, 0, 98, List.of()),
                HealthSamples.workout(Metric.EXERCISE, time, time + 60, 0, 1001),
                HealthSamples.workout(Metric.EXERCISE, time + 120, time + 180, 0, 1002));
        var page = new ArrayList<Bundle>();
        for (Row row : rows) page.add(HealthExchange.encode(row));
        request.putParcelableArrayList("page", page);
        assertTrue(exchange.sourceChunk(request));
        request.putInt("count", rows.size());
        request.putBoolean("success", true);
        assertTrue(exchange.sourceFinished(request));
        finishPage(exchange);
        for (int attempt = 0; attempt < 3; attempt++) {
            var ack = exchange.pending(DESTINATION);
            assertEquals(1, ack.getInt("cursor"));
            ack.putString("session", DESTINATION);
            ack.putBoolean("success", false);
            exchange.acknowledge(ack);
            exchange.acknowledge(ack);
        }
        finishPage(exchange);
        finishPage(exchange);
        var status = exchange.status();
        assertEquals("written_partial", status.getString("status"));
        assertEquals(3, status.getInt("written"));
        assertEquals(1, status.getInt("failed"));
        assertArrayEquals(new int[]{0,1,0,1,0,2}, status.getIntArray("metricReads"));
        assertArrayEquals(new int[]{0,1,0,0,0,2}, status.getIntArray("metricWrites"));
        assertArrayEquals(new int[]{0,0,0,1,0,0}, status.getIntArray("metricFailures"));
        exchange.updateSession(true, null);
        assertArrayEquals(new int[6], exchange.status().getIntArray("metricReads"));
        assertArrayEquals(new int[6], exchange.status().getIntArray("metricWrites"));
        assertArrayEquals(new int[6], exchange.status().getIntArray("metricFailures"));
    }

    @Test public void unsupportedExerciseIsNotAWriteFailureAndClearsWithTheSession() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("unmapped-exercise", 0);
        var exchange = new HealthExchange(prefs, () -> {}, () -> {});
        assertTrue(exchange.configure(Metric.EXERCISE.bit(), true, false));
        exchange.updateSession(true, SOURCE);
        exchange.updateSession(false, DESTINATION);
        var packet = exchange.sourceRequest(SOURCE);
        packet.putString("session", SOURCE);
        packet.putInt("count", 0);
        packet.putBoolean("success", true);
        packet.putBoolean("unsupportedExercise", true);
        assertTrue(exchange.sourceFinished(packet));
        assertEquals("no_records", exchange.status().getString("status"));
        assertTrue(exchange.status().getBoolean("unsupportedExercise"));
        assertEquals(0, exchange.status().getInt("failed"));
        assertTrue(exchange.pending(DESTINATION).isEmpty());
        exchange.updateSession(true, null);
        assertFalse(exchange.status().getBoolean("unsupportedExercise"));
    }

    @Test public void dashboardCanRetryAnEmptyBackgroundDeviceScanOncePerInterval() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("watch-missing", 0);
        var exchange = new HealthExchange(prefs, () -> {}, () -> {});
        assertTrue(exchange.configure(HealthExchange.ALL, true, false));
        exchange.updateSession(true, SOURCE);
        exchange.updateSession(false, DESTINATION);
        Bundle first = exchange.sourceRequest(SOURCE);
        finishWithoutWatch(exchange, first);
        assertEquals("watch_missing", exchange.status().getString("status"));
        assertTrue(exchange.pending(DESTINATION).isEmpty());
        assertTrue(exchange.sourceRequest(SOURCE).isEmpty());
        assertTrue(exchange.sourceRequest(DESTINATION, true).isEmpty());
        Bundle retry = exchange.sourceRequest(SOURCE, true);
        assertEquals(HealthExchange.ALL, retry.getInt("mask"));
        assertFalse(exchange.sourceFinished(first));
        finishWithoutWatch(exchange, retry);
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
        exchange.updateSession(true, null);
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
    }

    private static void finishWithoutWatch(HealthExchange exchange, Bundle request) {
        request.putString("session", SOURCE);
        request.putBoolean("success", true);
        request.putBoolean("watchMissing", true);
        request.putInt("incompleteMask", HealthExchange.ALL);
        request.putInt("count", 0);
        assertTrue(exchange.sourceFinished(request));
    }

    @Test public void dashboardCanRecoverOnlyMissingWorkoutsAfterDelivery() {
        HealthExchange exchange = exchange(HealthExchange.ALL, HealthSamples.WORKOUTS);
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
        finishPage(exchange);
        exchange.requestOnOpen(true);
        assertTrue(exchange.sourceRequest(SOURCE).isEmpty());
        assertTrue(exchange.sourceRequest(DESTINATION, true).isEmpty());
        Bundle request = exchange.sourceRequest(SOURCE, true);
        assertEquals(HealthSamples.WORKOUTS, request.getInt("mask"));
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
        request.putString("session", SOURCE);
        request.putInt("cursor", 0);
        long time = request.getLong("now") - 120;
        var heart = new Row(Metric.HEART_RATE, time, time, 0, 75, List.of());
        request.putParcelableArrayList("page", new ArrayList<>(List.of(HealthExchange.encode(heart))));
        assertFalse(exchange.sourceChunk(request));
        var exercise = HealthSamples.workout(Metric.EXERCISE, time, time + 60, 0, 1001);
        request.putParcelableArrayList("page", new ArrayList<>(List.of(HealthExchange.encode(exercise))));
        assertTrue(exchange.sourceChunk(request));
        request.putBoolean("success", true);
        request.putInt("count", 1);
        assertTrue(exchange.sourceFinished(request));
        finishPage(exchange);
        assertEquals(2, exchange.status().getInt("written"));
        assertArrayEquals(new int[]{0,1,0,0,0,1}, exchange.status().getIntArray("metricWrites"));
        assertArrayEquals(new int[]{0,1,0,0,0,1}, exchange.status().getIntArray("metricReads"));
        assertEquals("written", exchange.status().getString("status"));
        assertFalse(exchange.status().getBoolean("sourcePartial"));
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
    }

    @Test public void failedSupplementPreservesGapsAndThrottlesUntilAnotherAttempt() {
        HealthExchange exchange = exchange(HealthExchange.ALL, Metric.CALORIES.bit());
        finishPage(exchange);
        Bundle retry = exchange.sourceRequest(SOURCE, true);
        assertEquals(Metric.CALORIES.bit(), retry.getInt("mask"));
        retry.putString("session", SOURCE);
        assertTrue(exchange.sourceFinished(retry));
        assertEquals(1, exchange.status().getInt("written"));
        assertEquals(Metric.CALORIES.bit(), exchange.status().getInt("incompleteMask"));
        assertEquals("source_partial", exchange.status().getString("status"));
        assertTrue(exchange.sourceRequest(SOURCE, true).isEmpty());
        exchange.updateSession(true, null);
        assertEquals(0, exchange.status().getInt("written"));
        assertFalse(exchange.sourceFinished(retry));
    }

    @Test public void emptyWorkoutReadDoesNotEraseSuccessfulWritesOrHideOtherGaps() {
        HealthExchange exchange = exchange(HealthExchange.ALL, HealthSamples.WORKOUTS);
        finishPage(exchange);
        Bundle request = exchange.sourceRequest(SOURCE, true);
        request.putString("session", SOURCE);
        request.putBoolean("success", true);
        request.putInt("count", 0);
        request.putInt("incompleteMask", Metric.OXYGEN.bit());
        assertTrue(exchange.sourceFinished(request));
        assertEquals("written", exchange.status().getString("status"));
        assertEquals(1, exchange.status().getInt("written"));
        HealthExchange other = exchange(true);
        finishPage(other);
        assertTrue(other.sourceRequest(SOURCE, true).isEmpty());
    }

    @Test public void noNewRowsStillCountsAsDeliveredWhenSupplementFails() {
        var exchange = exchange(HealthExchange.ALL, HealthSamples.WORKOUTS);
        Bundle page = exchange.pending(DESTINATION);
        page.putString("session", DESTINATION);
        page.putBoolean("success", true);
        page.putInt("written", 0);
        exchange.acknowledge(page);
        Bundle request = exchange.sourceRequest(SOURCE, true);
        request.putString("session", SOURCE);
        assertTrue(exchange.sourceFinished(request));
        assertEquals(0, exchange.status().getInt("written"));
        assertEquals(HealthSamples.WORKOUTS, exchange.status().getInt("incompleteMask"));
        assertEquals("source_partial", exchange.status().getString("status"));
    }

    @Test public void successfulReceiptPreservesOnlySelectedReadGaps() {
        HealthExchange exchange = exchange(true);
        Bundle page = exchange.pending(DESTINATION);
        page.putString("session", DESTINATION);
        page.putBoolean("success", true);
        page.putInt("written", 1);
        exchange.acknowledge(page);
        exchange.acknowledge(page);
        Bundle status = exchange.status();
        assertEquals("source_partial", status.getString("status"));
        assertEquals(1, status.getInt("written"));
        assertEquals(0, status.getInt("failed"));
        assertEquals(Metric.OXYGEN.bit(), status.getInt("incompleteMask"));
        exchange.updateSession(false, null);
        assertFalse(exchange.status().getBoolean("sourcePartial"));
    }

    @Test public void missingPageFieldsDoNotMatchTheFirstWrite() {
        HealthExchange exchange = exchange(false);
        Bundle page = exchange.pending(DESTINATION);
        page.putString("session", DESTINATION);
        assertFalse(exchange.validate(null));
        for (String key : List.of("generation", "cursor", "attempt", "session")) {
            Bundle incomplete = new Bundle(page);
            incomplete.remove(key);
            assertFalse(key, exchange.validate(incomplete));
            exchange.acknowledge(incomplete);
            assertTrue(exchange.validate(page));
        }
    }

    @Test public void disablingAndReauthorizingRequiresFreshSessionsAndFreshData() {
        HealthExchange exchange = exchange(false);
        Bundle previous = exchange.pending(DESTINATION);
        previous.putString("session", DESTINATION);
        assertTrue(exchange.configure(0, false, true));
        assertFalse(exchange.validate(previous));
        assertTrue(exchange.pending(DESTINATION).isEmpty());
        assertTrue(exchange.configure(Metric.HEART_RATE.bit(), true, false));
        exchange.updateSession(true, SOURCE);
        assertTrue(exchange.sourceRequest(SOURCE).isEmpty());
        exchange.updateSession(false, DESTINATION);
        submitHeartRate(exchange, 0);
        assertFalse(exchange.validate(previous));
        finishPage(exchange);
        assertEquals(1, exchange.status().getInt("written"));
    }

    @Test public void expiredSourceInvalidatesPendingWritesEvenWhenTargetIsCurrent() {
        HealthExchange exchange = exchange(false);
        Bundle old = exchange.pending(DESTINATION);
        old.putString("session", DESTINATION);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(HealthSession.LEASE - 1));
        exchange.updateSession(false, DESTINATION);
        assertTrue(exchange.validate(old));
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1));
        assertFalse(exchange.validate(old));
        exchange.updateSession(true, SOURCE);
        assertTrue(exchange.pending(DESTINATION).isEmpty());
        submitHeartRate(exchange, 0);
        assertFalse(exchange.validate(old));
        finishPage(exchange);
    }

    @Test public void restartedProviderRechecksThePairAndDiscardsPreviousData() {
        HealthExchange exchange = exchange(false);
        Bundle pending = exchange.pending(DESTINATION);
        pending.putString("session", DESTINATION);
        assertTrue(exchange.validate(pending));
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("health-test", 0);
        var restored = new HealthExchange(prefs, () -> {}, () -> {});
        restored.updateSession(false, DESTINATION);
        assertTrue(restored.pending(DESTINATION).isEmpty());
        restored.updateSession(true, "3".repeat(64));
        assertEquals("account_changed", restored.status().getString("status"));
        restored.updateSession(true, SOURCE);
        submitHeartRate(restored, 0);
        assertFalse(restored.validate(pending));
        finishPage(restored);
        assertEquals(1, restored.status().getInt("written"));
    }

    @Test public void retryCanRecoverWithoutReportingPermanentFailure() {
        HealthExchange exchange = exchange(false);
        Bundle first = exchange.pending(DESTINATION);
        first.putString("session", DESTINATION);
        first.putBoolean("success", false);
        exchange.acknowledge(first);
        assertEquals("retrying", exchange.status().getString("status"));
        assertEquals(0, exchange.status().getInt("failed"));
        Bundle retry = exchange.pending(DESTINATION);
        retry.putString("session", DESTINATION);
        assertEquals(first.getInt("cursor"), retry.getInt("cursor"));
        assertEquals(first.getLong("generation"), retry.getLong("generation"));
        assertFalse(exchange.validate(first));
        first.putBoolean("success", true);
        first.putInt("written", 1);
        exchange.acknowledge(first);
        assertEquals(0, exchange.status().getInt("written"));
        assertTrue(exchange.validate(retry));
        retry.putBoolean("success", true);
        retry.putInt("written", 1);
        exchange.acknowledge(retry);
        assertEquals("written", exchange.status().getString("status"));
        assertEquals(1, exchange.status().getInt("written"));
    }

    @Test public void nextReadDoesNotReusePreviousReceiptsOrPartialStatus() {
        HealthExchange exchange = exchange(true);
        Bundle receipt = exchange.pending(DESTINATION);
        receipt.putString("session", DESTINATION);
        receipt.putBoolean("success", true);
        receipt.putInt("written", 1);
        exchange.acknowledge(receipt);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(31));
        exchange.sourceChanged();
        Bundle next = exchange.sourceRequest(SOURCE);
        assertTrue(next.containsKey("generation"));
        assertNotEquals(receipt.getLong("generation"), next.getLong("generation"));
        exchange.acknowledge(receipt);
        Bundle status = exchange.status();
        assertEquals("reading", status.getString("status"));
        assertEquals(0, status.getInt("written"));
        assertEquals(0, status.getInt("incompleteMask"));
        assertFalse(status.getBoolean("sourcePartial"));
    }

    @Test public void exhaustedDestinationRetriesAreReportedSeparately() {
        HealthExchange exchange = exchange(false);
        for (int attempt = 0; attempt < 3; attempt++) {
            Bundle receipt = exchange.pending(DESTINATION);
            receipt.putString("session", DESTINATION);
            receipt.putBoolean("success", false);
            exchange.acknowledge(receipt);
        }
        Bundle status = exchange.status();
        assertEquals("destination_error", status.getString("status"));
        assertEquals(1, status.getInt("failed"));
        assertFalse(status.getBoolean("sourcePartial"));
    }
}
