package io.github.watchsync;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONException;

final class HealthBinning {
    private static final int BYTE_LIMIT = 1_048_576;

    record Sample(long timeMs, double value) { }

    private HealthBinning() { }

    static List<Sample> decode(byte[] data, String key, long fallbackStartMs) {
        if (data == null || data.length < 2 || data.length > BYTE_LIMIT) return List.of();
        try {
            if (data[0] == 0x1f && data[1] == (byte) 0x8b) {
                try (var stream = new GZIPInputStream(new ByteArrayInputStream(data))) {
                    data = stream.readNBytes(BYTE_LIMIT + 1);
                }
                if (data.length > BYTE_LIMIT) return List.of();
            }
            var entries = new JSONArray(new String(data, StandardCharsets.UTF_8));
            var result = new ArrayList<Sample>(entries.length());
            for (int index = 0; index < entries.length(); index++) {
                var item = entries.optJSONObject(index);
                if (item == null) continue;
                double value = item.optDouble(key, Double.NaN);
                if (Double.isFinite(value)) result.add(new Sample(item.optLong("start_time", fallbackStartMs), value));
            }
            return result;
        } catch (IOException | JSONException invalid) {
            return List.of();
        }
    }
}
