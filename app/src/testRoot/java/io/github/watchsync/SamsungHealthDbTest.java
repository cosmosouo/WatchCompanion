package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.database.MatrixCursor;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SamsungHealthDbTest {
    private static List<HealthBinning.Sample> decode(Object field) {
        try (MatrixCursor cursor = new MatrixCursor(new String[]{"binning"})) {
            cursor.addRow(new Object[]{field});
            assertTrue(cursor.moveToFirst());
            return SamsungHealthDb.decodeBinning(cursor, 0, "metric", 1234);
        }
    }

    @Test public void blobAndBase64DecodeToTheSameSample() {
        byte[] data = "[{\"metric\":42}]".getBytes(StandardCharsets.UTF_8);
        var expected = List.of(new HealthBinning.Sample(1234, 42));
        assertEquals(expected, decode(data));
        assertEquals(expected, decode(Base64.getEncoder().encodeToString(data)));
    }

    @Test public void missingScalarAndCorruptBinsAllowSummaryFallback() {
        for (Object field : new Object[]{null, 42, 42.5, "!", new byte[]{1, 2}}) {
            assertTrue(decode(field).isEmpty());
        }
    }
}
