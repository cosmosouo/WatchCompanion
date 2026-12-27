package io.github.watchsync;

import static org.junit.Assert.*;
import io.github.watchsync.HealthSamples.Metric;
import io.github.watchsync.HealthSamples.Row;
import java.util.List;
import org.junit.Test;

public class HealthCaptureTest {
    private record Device(int getGroup, String getManufacturer, String getModel, String getUuid) {}

    private record ReadResult(int getStatus) implements Iterable<Object> {
        @Override public java.util.Iterator<Object> iterator() { return java.util.Collections.emptyIterator(); }
    }

    @Test public void failedOrCancelledQueriesAreNotSuccessfulEmptyHistory() throws Exception {
        var status = ReadResult.class.getMethod("getStatus");
        var empty = new ReadResult(1);
        assertSame(empty, SamsungHealthClient.checkedRows(empty, status));
        assertThrows(java.util.concurrent.CancellationException.class,
                () -> SamsungHealthClient.checkedRows(new ReadResult(2), status));
        for (int code : List.of(0, 4, 8, 16)) {
            assertThrows(IllegalStateException.class, () -> SamsungHealthClient.checkedRows(new ReadResult(code), status));
        }
    }

    @Test public void sdkOnlyAcceptsWatchModelsAndNonMobileDevices() throws Exception {
        var devices = List.of(new Device(3, "Samsung", "SM-L310", "watch"),
                new Device(3, "Samsung", "SM-L310", "watch"), new Device(3, null, "Galaxy Watch7", "watch2"),
                new Device(1, "Samsung", "SM-L310", "mobile"), new Device(3, "Samsung", "SM-S942", "phone"),
                new Device(3, "Samsung", null, "unknown"), new Device(3, "Other", "Galaxy Watch", "other"),
                new Device(3, "Samsung", "Galaxy Watch7", " "));
        assertEquals(java.util.Set.of("watch", "watch2"), SamsungHealthStore.watches(devices, 1));
        assertTrue(SamsungHealthStore.watches(null, 1).isEmpty());
        assertEquals("watch", SamsungHealthHistory.sourceId(null, "watch"));
        assertEquals("watch", SamsungHealthHistory.sourceId("watch", null));
        assertEquals("watch", SamsungHealthHistory.sourceId("watch", "watch"));
        assertNull(SamsungHealthHistory.sourceId("watch", "phone"));
    }

    @Test public void sdkRecognizesAlternateCollectionsAndSamsungVendorNamesWithoutTrustingPhones() throws Exception {
        var watch = new Device(3, "Samsung Electronics Co., Ltd.", "SM-L310/CHC", "watch");
        var named = new Device(3, "Samsung Electronics", "Samsung Galaxy Watch7", "named");
        var phone = new Device(1, "Samsung", "SM-L310", "phone");
        var sdk = SamsungHealthStore.classify(new Object[]{watch, named, phone, null, new Object()}, 1, java.util.Set.of());
        assertEquals(5, sdk.total());
        assertEquals(2, sdk.invalid());
        assertEquals(java.util.Set.of("phone"), sdk.mobiles());
        assertEquals(java.util.Set.of("watch", "named"), sdk.watches());
        assertEquals(sdk.watches(), SamsungHealthStore.watches(java.util.Set.of(watch, named), 1));
        assertEquals(java.util.Set.of("watch"), SamsungHealthHistory.sdkSources(java.util.Set.of("phone", "watch"), sdk));
        assertTrue(SamsungHealthHistory.sdkSources(java.util.Set.of("unrelated"), sdk).isEmpty());
    }

    @Test public void missingModelRequiresAnExplicitSamsungWatchCategoryAndNeverOverridesAMobile() throws Exception {
        var unknown = new Device(3, "Samsung", null, "watch");
        var other = new Device(3, "Other", null, "other");
        var phone = new Device(3, "Samsung", "SM-S942", "phone");
        var mobile = new Device(1, "Samsung", "SM-S942", "watch");
        var confirmed = java.util.Set.of("watch", "other", "phone");
        assertTrue(SamsungHealthStore.watches(List.of(unknown, other, phone), 1).isEmpty());
        var valid = SamsungHealthStore.classify(List.of(unknown, other, phone), 1, confirmed);
        assertEquals(java.util.Set.of("watch"), valid.watches());
        var conflict = SamsungHealthStore.classify(List.of(unknown, mobile), 1, confirmed);
        assertTrue(conflict.watches().isEmpty());
        assertTrue(SamsungHealthHistory.sdkSources(java.util.Set.of("watch"), conflict).isEmpty());
        var empty = SamsungHealthStore.classify(List.of(), 1, confirmed);
        assertEquals(valid.watches(), SamsungHealthHistory.sdkSources(valid.watches(), empty));
    }

    @Test public void sdkRetryOnlyUsesStandardNamesAndResolvesOnlyRequestedGaps() {
        int missing = Metric.OXYGEN.bit() | Metric.EXERCISE.bit();
        var first = new SamsungHealthHistory.Snapshot(List.of(HEART), true, missing | Metric.SLEEP.bit());
        var retry = SamsungHealthHistory.collectMetrics(missing, true, (metric, standard) -> {
            assertTrue(standard);
            if (metric == Metric.OXYGEN) return new SamsungHealthHistory.Snapshot(List.of(OXYGEN), false, 0);
            throw new IllegalStateException();
        });
        var result = SamsungHealthHistory.merge(first, retry, missing);
        assertEquals(List.of(HEART, OXYGEN), result.rows());
        assertEquals(Metric.EXERCISE.bit() | Metric.SLEEP.bit(), result.incompleteMask());
        assertTrue(result.partial());
    }

    @Test public void sdkCompletesPartialMetricsWithoutDuplicatingVerifiedRows() {
        int missing = Metric.HEART_RATE.bit();
        var before = new SamsungHealthHistory.Snapshot(List.of(HEART), true, missing);
        var older = new Row(Metric.HEART_RATE, NOW - 80, NOW - 80, 0, 75, List.of());
        var extra = new SamsungHealthHistory.Snapshot(List.of(older, HEART, older, OXYGEN), false, 0);
        var result = SamsungHealthHistory.merge(before, extra, missing);
        assertFalse(result.partial());
        assertEquals(List.of(HEART, older), result.rows());
        assertTrue(new HealthCapture(missing, NOW).append(0, result.rows()));
    }

    @Test public void emptyOrConflictingSdkResultsCannotClearPartialVerifiedRecords() {
        int missing = Metric.SLEEP.bit();
        var sleep = new Row(Metric.SLEEP, NOW - 600, NOW, 0, 0, List.of());
        var conflict = new Row(Metric.SLEEP, NOW - 700, NOW, 0, 0, List.of());
        var before = new SamsungHealthHistory.Snapshot(List.of(sleep), true, missing);
        assertEquals(before, SamsungHealthHistory.merge(before,
                new SamsungHealthHistory.Snapshot(List.of(), false, 0), missing));
        assertEquals(before, SamsungHealthHistory.merge(before,
                new SamsungHealthHistory.Snapshot(List.of(conflict), false, 0), missing));
    }

    @Test public void bothSamsungHomeScreensTriggerHistoryButExerciseDetailsDoNot() {
        String home = "com.samsung.android.app.shealth.home.";
        assertTrue(SamsungHealthHistory.isHome(home + "HomeMainActivity"));
        assertTrue(SamsungHealthHistory.isHome(home + "HomeDashboardActivity"));
        assertFalse(SamsungHealthHistory.isHome(home + "ExerciseDetailActivity"));
        assertFalse(SamsungHealthHistory.isHome("other.HomeDashboardActivity"));
    }

    @Test public void sleepStagesRequireTheVerifiedSessionAndUseItsWindow() {
        var stage = SamsungHealthHistory.sleepStage("watch-night", "watch-night", 600000, 1200000, 40002);
        assertEquals(new HealthSamples.Stage(600, 1200, HealthSamples.STAGE_LIGHT), stage);
        assertNull(SamsungHealthHistory.sleepStage("watch-night", "other-night", 600000, 1200000, 40002));
        assertNull(SamsungHealthHistory.sleepStage("watch-night", null, 600000, 1200000, 40002));
        assertNull(SamsungHealthHistory.sleepStage("watch-night", "watch-night", 600000, 0, 40002));
        assertNull(SamsungHealthHistory.sleepStage("watch-night", "watch-night", 600000, 1200000, 5));
        assertNull(HealthSamples.sleep(1200, 1800, 0, List.of(stage)));
        var valid = HealthSamples.sleep(700, 1100, 0, List.of(stage));
        assertEquals(400, valid.asleep());
        var sleep = new Row(Metric.SLEEP, 700, 1100, 0, 0, valid.stages());
        var attempts = new java.util.ArrayList<Boolean>();
        var snapshot = SamsungHealthHistory.collectMetrics(Metric.SLEEP.bit(), (metric, standard) -> {
            attempts.add(standard);
            return new SamsungHealthHistory.Snapshot(standard ? List.of(sleep) : List.of(), false, 0);
        });
        assertEquals(List.of(false, true), attempts);
        assertEquals(List.of(sleep), snapshot.rows());
    }

    @Test public void binnedSamplesStayInsideTheirWatchIntervalAndDoNotDoubleCountTheSummary() throws Exception {
        byte[] json = """
                [{"heart_rate":68.7,"start_time":610000},{"heart_rate":71,"start_time":620000},
                 {"heart_rate":71,"start_time":620000},{"heart_rate":81,"start_time":900000},
                 {"heart_rate":315,"start_time":630000},{"spo2":92}]
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var compressed = new java.io.ByteArrayOutputStream();
        try (var stream = new java.util.zip.GZIPOutputStream(compressed)) { stream.write(json); }
        var samples = HealthBinning.decode(compressed.toByteArray(), "heart_rate", 600000);
        assertEquals(5, samples.size());
        var window = new SamsungHealthHistory.Window("watch", 600, 660, 28800);
        var points = new java.util.LinkedHashMap<Long, Row>();
        SamsungHealthHistory.addPoints(points, Metric.HEART_RATE, window, samples, 75);
        assertEquals(List.of(610L, 620L), List.copyOf(points.keySet()));
        assertEquals(69, points.get(610L).value(), 0);
        assertEquals(28800, points.get(620L).offset());
        points.clear();
        SamsungHealthHistory.addPoints(points, Metric.OXYGEN, window, HealthBinning.decode(json, "spo2", 600000), 95);
        assertEquals(92, points.get(600L).value(), 0);
        var invalid = HealthBinning.decode(new byte[]{31, (byte) 139, 0}, "spo2", 600000);
        assertTrue(invalid.isEmpty());
        SamsungHealthHistory.addPoints(points, Metric.OXYGEN, window, invalid, 95);
        assertEquals(95, points.get(600L).value(), 0);
    }

    @Test public void standardWorkoutQueriesFillEmptyLegacyResultsWithoutDuplicatingOtherMetrics() {
        var attempts = new java.util.ArrayList<String>();
        var snapshot = SamsungHealthHistory.collectMetrics(HealthSamples.WORKOUTS, (metric, standard) -> {
            attempts.add(metric.name() + ":" + standard);
            if (!standard) return new SamsungHealthHistory.Snapshot(List.of(), false, 0);
            Row row = HealthSamples.workout(metric, NOW - 1000, NOW - 30, 28800,
                    metric == Metric.CALORIES ? 44.5 : 1002);
            return new SamsungHealthHistory.Snapshot(List.of(row), false, 0);
        });
        assertEquals(List.of("CALORIES:false", "CALORIES:true", "EXERCISE:false", "EXERCISE:true"), attempts);
        assertFalse(snapshot.partial());
        assertEquals(44.5, snapshot.rows().get(0).value(), 0);
        assertEquals(1, snapshot.rows().get(1).value(), 0);
        assertTrue(new HealthCapture(HealthSamples.WORKOUTS, NOW).append(0, snapshot.rows()));
    }

    @Test public void mappedExercisesPassTheSameGateAsTheExistingWorkoutTypes() {
        int[][] pairs = {{1001, 2}, {1002, 1}, {1006, 301}, {1007, 208}, {2001, 603}, {2002, 604},
                {4003, 19}, {4004, 600}, {4005, 611}, {5001, 602}, {5002, 617}, {6002, 609},
                {6003, 608}, {8001, 402}, {8003, 411}, {9001, 305}, {9002, 12}, {10002, 14},
                {11007, 6}, {13001, 15}, {13002, 200}, {15003, 7}, {15004, 13}, {15006, 11}, {15007, 300}};
        for (int[] pair : pairs) {
            Row row = HealthSamples.workout(Metric.EXERCISE, NOW - 300, NOW, 0, pair[0]);
            assertNotNull(row);
            assertEquals(pair[1], row.value(), 0);
            assertTrue(new HealthCapture(Metric.EXERCISE.bit(), NOW).append(0, List.of(row)));
        }
        assertFalse(HealthSamples.validXiaomiExercise(301.5));
        assertFalse(HealthSamples.validXiaomiExercise(1006));
        assertNull(HealthSamples.workout(Metric.EXERCISE, NOW - 300, NOW, 0, 999999));
    }

    @Test public void unsupportedTypesDoNotCreateGapsOrMaskAWorkingSchema() {
        var skipped = new SamsungHealthHistory.Snapshot(List.of(), false, 0, false, true);
        var empty = new SamsungHealthHistory.Snapshot(List.of(), false, 0);
        var stairs = HealthSamples.workout(Metric.EXERCISE, NOW - 90, NOW, 0, 1006);
        var supported = new SamsungHealthHistory.Snapshot(List.of(stairs), false, 0);
        var missing = SamsungHealthHistory.collectMetrics(Metric.EXERCISE.bit(),
                (metric, standard) -> standard ? empty : skipped);
        assertTrue(missing.unsupportedExercise());
        assertFalse(missing.partial());
        assertTrue(missing.rows().isEmpty());
        var recovered = SamsungHealthHistory.collectMetrics(Metric.EXERCISE.bit(),
                (metric, standard) -> standard ? supported : skipped);
        assertFalse(recovered.unsupportedExercise());
        assertEquals(List.of(stairs), recovered.rows());
        var mixed = SamsungHealthHistory.collectMetrics(Metric.EXERCISE.bit(),
                (metric, standard) -> new SamsungHealthHistory.Snapshot(List.of(stairs), false, 0, false, true));
        assertTrue(mixed.unsupportedExercise());
        assertEquals(List.of(stairs), mixed.rows());
    }

    @Test public void doesNotFabricateExerciseTypeOrEnergy() {
        assertNull(HealthSamples.workout(Metric.EXERCISE, NOW - 300, NOW, 0, 18004));
        assertNull(HealthSamples.workout(Metric.EXERCISE, NOW - 300, NOW, 0, 1001.5));
        assertNull(HealthSamples.workout(Metric.CALORIES, NOW - 300, NOW, 0, Double.NaN));
        assertNull(HealthSamples.workout(Metric.CALORIES, NOW - 300, NOW, 0, -1));
        assertNull(HealthSamples.workout(Metric.CALORIES, NOW, NOW, 0, 31));
        assertNull(HealthSamples.workout(Metric.CALORIES, NOW - 300, NOW, 0, 20001));
        assertNull(HealthSamples.workout(Metric.OXYGEN, NOW - 300, NOW, 0, 95));
    }

    @Test public void workoutWindowsAreRestrictedToRequestedWatchAndInterval() {
        var ids = java.util.Set.of("watch");
        long start = NOW - 600;
        long begin = start * 1000;
        long end = NOW * 1000;
        var expected = new SamsungHealthHistory.Window("watch", start, NOW, 28800);
        assertEquals(expected, SamsungHealthHistory.watchWindow(ids, "watch", start, NOW, begin, end, 28800000));
        assertNull(SamsungHealthHistory.watchWindow(ids, "phone", start, NOW, begin, end, 0));
        assertNull(SamsungHealthHistory.watchWindow(ids, null, start, NOW, begin, end, 0));
        assertNull(SamsungHealthHistory.watchWindow(ids, "watch", start, NOW, begin - 1, end, 0));
        assertNull(SamsungHealthHistory.watchWindow(ids, "watch", start, NOW, begin, end + 1000, 0));
        assertNull(SamsungHealthHistory.watchWindow(ids, "watch", start, NOW, end, begin, 0));
        assertNull(SamsungHealthHistory.watchWindow(ids, "watch", start, NOW, begin, end, 64800001));
    }

    @Test public void retriesOnlyUnsupportedSchemasAndKeepsEmptyMetricsComplete() {
        var attempts = new java.util.ArrayList<String>();
        var snapshot = SamsungHealthHistory.collectMetrics(Metric.HEART_RATE.bit() | Metric.OXYGEN.bit(),
                (metric, standard) -> {
                    attempts.add(metric.name() + ":" + standard);
                    if (metric == Metric.HEART_RATE && !standard) throw new IllegalArgumentException("legacy schema");
                    return new SamsungHealthHistory.Snapshot(metric == Metric.HEART_RATE ? List.of(HEART) : List.of(), false, 0);
                });
        assertEquals(List.of("HEART_RATE:false", "HEART_RATE:true", "OXYGEN:false"), attempts);
        assertEquals(List.of(HEART), snapshot.rows());
        assertFalse(snapshot.partial());
    }

    @Test public void unavailableMetricIsReportedAndDoesNotBlockRemainingMetrics() {
        var snapshot = SamsungHealthHistory.collectMetrics(Metric.HEART_RATE.bit() | Metric.OXYGEN.bit(),
                (metric, standard) -> {
                    if (metric == Metric.HEART_RATE) throw new IllegalStateException();
                    return new SamsungHealthHistory.Snapshot(List.of(OXYGEN), false, 0);
                });
        assertEquals(List.of(OXYGEN), snapshot.rows());
        assertEquals(Metric.HEART_RATE.bit(), snapshot.incompleteMask());
        assertTrue(snapshot.partial());
    }

    @Test public void stopsOnAccountChangeAndNeverRetriesPermissionDenials() {
        assertThrows(SecurityException.class, () -> SamsungHealthHistory.collectMetrics(Metric.STEPS.bit(), (metric, standard) -> {
            assertFalse(standard);
            throw new java.lang.reflect.InvocationTargetException(new SecurityException());
        }));
        assertThrows(java.util.concurrent.CancellationException.class, () ->
                SamsungHealthHistory.collectMetrics(HealthExchange.ALL, (metric, standard) -> {
                    assertEquals(Metric.STEPS, metric);
                    throw new java.util.concurrent.CancellationException();
                }));
    }

    @Test public void nestedClientCancellationStopsBeforeFallbackOrOtherMetrics() {
        assertThrows(java.util.concurrent.CancellationException.class, () ->
                SamsungHealthHistory.collectMetrics(HealthExchange.ALL, (metric, standard) -> {
                    assertEquals(Metric.STEPS, metric);
                    assertFalse(standard);
                    throw new java.lang.reflect.InvocationTargetException(
                            new java.lang.reflect.InvocationTargetException(new java.util.concurrent.CancellationException()));
                }));
    }

    @Test public void truncatedReadKeepsAvailableRowsAndMarksOnlyAffectedMetrics() {
        var snapshot = SamsungHealthHistory.collectMetrics(Metric.HEART_RATE.bit() | Metric.OXYGEN.bit(),
                (metric, standard) -> {
                    assertFalse(standard);
                    if (metric == Metric.HEART_RATE) return new SamsungHealthHistory.Snapshot(List.of(HEART), true, metric.bit());
                    return new SamsungHealthHistory.Snapshot(List.of(OXYGEN), false, 0);
                });
        assertEquals(List.of(HEART, OXYGEN), snapshot.rows());
        assertEquals(Metric.HEART_RATE.bit(), snapshot.incompleteMask());
    }

    private static final long NOW = 1_800_000_000;
    private static final Row HEART = new Row(Metric.HEART_RATE, NOW - 30, NOW - 30, 0, 67, List.of());
    private static final Row OXYGEN = new Row(Metric.OXYGEN, NOW - 20, NOW - 20, 0, 98, List.of());

    @Test public void publishesACompletedInOrderSnapshotForSelectedMetrics() {
        var capture = new HealthCapture(Metric.HEART_RATE.bit(), NOW);
        assertTrue(capture.append(0, List.of(HEART)));
        assertFalse(capture.append(2, List.of(HEART)));
        assertNull(capture.complete(2));
        assertEquals(List.of(HEART), capture.complete(1));
    }

    @Test public void invalidChunkNeverPartiallyAdvancesTheCapture() {
        var capture = new HealthCapture(Metric.HEART_RATE.bit(), NOW);
        assertFalse(capture.append(0, List.of(HEART, OXYGEN)));
        assertEquals(List.of(), capture.complete(0));
        assertTrue(capture.append(0, List.of(HEART)));
        var repeat = new Row(Metric.HEART_RATE, HEART.time(), HEART.end(), 0, 91, List.of());
        assertFalse(capture.append(1, List.of(repeat)));
        assertEquals(List.of(HEART), capture.complete(1));
    }

    @Test public void rejectsInvalidMeasurementsAndTimes() {
        var capture = new HealthCapture(Metric.HEART_RATE.bit(), NOW);
        var invalid = new Row(Metric.HEART_RATE, NOW - 10, NOW - 10, 0, Double.NaN, List.of());
        var stale = new Row(Metric.HEART_RATE, NOW - 8 * 86_400, NOW - 8 * 86_400, 0, 67, List.of());
        assertFalse(capture.append(0, List.of(invalid)));
        assertFalse(capture.append(0, List.of(stale)));
        assertTrue(capture.append(0, List.of(HEART)));
    }

    @Test public void failedRecordsDoNotBlockLaterPages() {
        var delivery = new HealthCapture.Delivery();
        assertEquals(4, delivery.end(4));
        delivery.acknowledge(4, false, 0);
        assertEquals(2, delivery.end(4));
        delivery.acknowledge(4, false, 0);
        assertEquals(1, delivery.end(4));

        delivery.acknowledge(4, false, 0);
        delivery.acknowledge(4, false, 0);
        assertEquals(0, delivery.cursor());
        delivery.acknowledge(4, false, 0);
        assertEquals(1, delivery.cursor());
        assertEquals(1, delivery.failed());
        assertEquals(4, delivery.end(4));

        delivery.acknowledge(4, true, 3);
        assertEquals(4, delivery.cursor());
        assertEquals(3, delivery.written());
    }

    @Test public void countsSuccessfulWritesBeforeAPageFailure() {
        var delivery = new HealthCapture.Delivery();
        delivery.acknowledge(4, false, 1);
        delivery.acknowledge(4, true, 1);
        delivery.acknowledge(4, true, 2);
        assertEquals(4, delivery.cursor());
        assertEquals(4, delivery.written());
        assertEquals(0, delivery.failed());
    }
}
