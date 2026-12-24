package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.MatrixCursor;
import android.os.Bundle;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class DeviceFixVerificationTest {

    @Test
    public void reminderBridgeFallsBackToCachedRowsAndCountsCompletedSafely() {
        Bundle done = new Bundle();
        done.putBoolean("complete", true);
        done.putBoolean("deleted", false);
        Bundle deletedDone = new Bundle();
        deletedDone.putBoolean("complete", true);
        deletedDone.putBoolean("deleted", true);
        Bundle open = new Bundle();
        open.putBoolean("complete", false);
        open.putBoolean("deleted", false);

        Map<String, Bundle> merge = Map.of("1", done);
        Map<String, Bundle> live = Map.of("1", done, "2", open);
        Map<String, Bundle> cached = Map.of("1", done, "2", deletedDone, "3", open);

        assertEquals(merge, ReminderBridge.resolveReadableRows(merge, live, cached));
        assertEquals(live, ReminderBridge.resolveReadableRows(null, live, cached));
        assertEquals(cached, ReminderBridge.resolveReadableRows(null, null, cached));
        assertTrue(ReminderBridge.resolveReadableRows(null, null, null).isEmpty());
        assertEquals(1, ReminderBridge.countCompleted(cached));
        assertEquals(0, ReminderBridge.countCompleted(Map.of()));
        assertEquals(0, ReminderBridge.countCompleted(null));
    }

    @Test
    public void xiaomiWeatherDirectFallbackBuildsSnapshotAndReportsErrors() {
        Context context = RuntimeEnvironment.getApplication();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.ofHours(8)).withSecond(0).withNano(0);
        String pubTime = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String h1 = now.plusHours(1).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String h2 = now.plusHours(2).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String sunrise = now.withHour(6).withMinute(30).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String sunset = now.withHour(18).withMinute(30).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String forecastJson = "{"
            + "\"current\":{\"pubTime\":\"" + pubTime + "\",\"temperature\":{\"value\":\"22\",\"unit\":\"℃\"},"
            + "\"feelsLike\":{\"value\":\"21\",\"unit\":\"℃\"},\"weather\":\"1\"},"
            + "\"forecastHourly\":{\"temperature\":{\"value\":[23,24],\"unit\":\"℃\"},\"weather\":{\"value\":[1,0]},"
            + "\"wind\":{\"value\":[{\"datetime\":\"" + h1 + "\"},{\"datetime\":\"" + h2 + "\"}]}},"
            + "\"forecastDaily\":{\"pubTime\":\"" + pubTime + "\","
            + "\"temperature\":{\"value\":[{\"from\":\"26\",\"to\":\"17\"}],\"unit\":\"℃\"},"
            + "\"weather\":{\"value\":[{\"from\":\"1\",\"to\":\"0\"}]},"
            + "\"sunRiseSet\":{\"value\":[{\"from\":\"" + sunrise + "\",\"to\":\"" + sunset + "\"}]}}"
            + "}";

        XiaomiWeather.CursorReader validReader = forecasts -> {
            if (!forecasts) {
                MatrixCursor cities = new MatrixCursor(new String[]{"posID", "name", "position", "flag"});
                cities.addRow(new Object[]{"101010100", "Beijing", 0, 1});
                return cities;
            }
            MatrixCursor raw = new MatrixCursor(new String[]{"city_id", "data1"});
            raw.addRow(new Object[]{"101010100", forecastJson});
            return raw;
        };

        Bundle ok = XiaomiWeather.resolveDirectFallback(context, validReader, true);
        assertNotNull(ok.getByteArray("weather_dto"));
        assertNotNull(ok.getString("fingerprint"));
        assertTrue(ok.getBoolean("current_location"));

        XiaomiWeather.CursorReader emptyReader = forecasts ->
            new MatrixCursor(forecasts ? new String[]{"city_id", "data1"} : new String[]{"posID", "name", "position", "flag"});
        Bundle waiting = XiaomiWeather.resolveDirectFallback(context, emptyReader, true);
        assertEquals("waiting_forecast", waiting.getString(XiaomiWeather.SOURCE_STATUS));

        XiaomiWeather.CursorReader deniedReader = forecasts -> {
            throw new SecurityException("denied");
        };
        Bundle unsupported = XiaomiWeather.resolveDirectFallback(context, deniedReader, true);
        assertEquals(XiaomiWeather.NATIVE_SOURCE_UNSUPPORTED, unsupported.getString(XiaomiWeather.SOURCE_STATUS));

        Bundle waitingSource = XiaomiWeather.resolveDirectFallback(context, forecasts -> null, false);
        assertEquals(XiaomiWeather.WAITING_SOURCE, waitingSource.getString(XiaomiWeather.SOURCE_STATUS));

        assertEquals(null, XiaomiWeather.readFromDatabaseFile(context, new java.io.File("nonexistent_weather.db"), true));
    }

    @Test
    public void clockBridgeMatchesRingingAlarmActionsAcrossExactAndWildcardSessions() {
        assertTrue(ClockBridge.matchesRingingAlarmAction(100L, 1_650_000_004, 100L, 1_650_000_004));
        assertTrue(ClockBridge.matchesRingingAlarmAction(0L, -1, 100L, 1_650_000_004));
        assertTrue(ClockBridge.matchesRingingAlarmAction(0L, 1_650_000_004, 100L, 1_650_000_004));
        assertTrue(ClockBridge.matchesRingingAlarmAction(0L, -1, 0L, -1));
        assertFalse(ClockBridge.matchesRingingAlarmAction(0L, 1_650_000_009, 100L, 1_650_000_004));
        assertFalse(ClockBridge.matchesRingingAlarmAction(200L, 1_650_000_004, 100L, 1_650_000_004));
    }
}
