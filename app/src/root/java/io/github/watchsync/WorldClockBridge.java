package io.github.watchsync;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.json.JSONArray;

final class WorldClockBridge {
    static final Uri CITIES = Uri.parse("content://com.android.deskclock/worldclock");
    private static final Map<String, Integer> CITY_IDS = loadIds();

    static boolean isReady() { return !CITY_IDS.isEmpty(); }

    interface Sender {
        void send(String raw) throws Exception;
    }

    static final class Delivery {
        private String cities;
        private final Set<String> submittedPeers = new HashSet<>();

        boolean submittedTo(Set<String> connected) {
            return connected != null && !connected.isEmpty() && submittedPeers.containsAll(connected);
        }

        boolean publish(String raw, Set<String> connected, Sender sender) throws Exception {
            // The provider clears the submission status on a list change, even while offline.
            if (!Objects.equals(raw, cities)) {
                cities = raw;
                submittedPeers.clear();
            }
            if (raw == null || "[]".equals(raw) || connected == null || connected.isEmpty()
                    || submittedPeers.containsAll(connected)) return false;
            sender.send(raw);
            submittedPeers.addAll(connected);
            return true;
        }
    }

    static JSONArray snapshot(ContentResolver resolver) {
        if (!isReady()) throw new IllegalStateException("Missing world clock city map");
        try (Cursor cursor = resolver.query(CITIES, new String[]{"cityid_new"}, null, null, "_id ASC")) {
            if (cursor == null) throw new IllegalStateException("No world clock cursor");
            return collect(cursor);
        }
    }

    static JSONArray collect(Cursor cursor) {
        var mapped = new LinkedHashSet<Integer>();
        while (cursor.moveToNext()) {
            String city = cursor.getString(0);
            if (city == null || city.isBlank()) continue;
            Integer id = CITY_IDS.get(city);
            if (id != null) mapped.add(id);
        }
        return new JSONArray(mapped);
    }

    static String encode(String json, long now) throws Exception {
        JSONArray ids = new JSONArray(json);
        var encoded = new StringBuilder();
        for (int i = 0; i < ids.length(); i++) {
            encoded.append(ids.getInt(i)).append('#').append(now + i).append(',');
        }
        return encoded.toString();
    }

    private static Map<String, Integer> loadIds() {
        Map<String, Integer> ids = new HashMap<>();
        try (var stream = WorldClockBridge.class.getResourceAsStream("/watchsync/world-clock-ids.csv")) {
            if (stream == null) return Map.of();
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.US_ASCII))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    String[] entry = line.split(",", 2);
                    ids.put(entry[0], Integer.parseInt(entry[1]));
                }
            }
        } catch (Exception e) { return Map.of(); }
        return Map.copyOf(ids);
    }
}
