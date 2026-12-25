package io.github.watchsync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class WeatherPayload {
    static final int MAX_DATA_BYTES = 90_000;
    private static final long CURRENT_MAX_AGE = 3 * 60 * 60 * 1000L;
    private static final long CLOCK_TOLERANCE = 5 * 60 * 1000L;
    private static final double UNKNOWN_TEMPERATURE = 999;
    private static final String PROVIDER = "Xiaomi Weather";
    private static final String CURRENT_LOCATION = "cityId:current";
    private static final String CITY_PREFIX = "xiaomi:";
    private static final String CP_TYPE = "TWC";
    private static final int MAX_LEGACY_JSON = 2_000_000;
    private static final int CATEGORY_LIFE = 1;
    private static final int CATEGORY_DETAIL = 2;
    private static final int CATEGORY_AIR = 4;
    private static final int INDEX_PRECIPITATION_PROBABILITY = 0;
    private static final int INDEX_UV = 1;
    private static final int INDEX_SUNRISE = 13;
    private static final int INDEX_SUNSET = 14;
    private static final int INDEX_PM10 = 16;
    private static final int INDEX_PM25 = 17;
    private static final int INDEX_WIND = 18;
    private static final int INDEX_VISIBILITY = 24;
    private static final int INDEX_AQI = 26;
    private static final int INDEX_HUMIDITY = 27;
    private static final int INDEX_PRECIPITATION_PROBABILITY_NIGHT = 46;
    private static final int INDEX_PRESSURE = 58;
    private static final DateTimeFormatter SUN_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final String[] WIND_DIRS_EN = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static final String[] WIND_DIRS_ZH = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};
    record City(String id, String name, int position, boolean current) { }
    record Snapshot(byte[] data, String fingerprint, boolean hasCurrentLocation) { }
    private record Condition(int code, int dayIcon, int nightIcon, String english, String chinese) { }

    static Snapshot snapshot(List<City> cities, Map<String, String> forecasts, long now, Locale locale) throws IOException {
        if (cities.isEmpty()) return null;
        var weathers = new JSONArray();
        var keys = new HashSet<String>();
        var positions = new HashSet<Integer>();
        var ordered = new ArrayList<>(cities);
        ordered.sort(Comparator.comparingInt(City::position));
        boolean chinese = Locale.CHINESE.getLanguage().equals(locale.getLanguage());
        String favoriteKey = null;
        int tempScale = 1;
        try {
            for (City city : ordered) {
                if (city.id() == null || city.id().isBlank() || city.name() == null || city.name().isBlank()
                        || city.position() < 0 || !positions.add(city.position())) return null;
                String key = city.current() ? CURRENT_LOCATION : CITY_PREFIX + city.id();
                String forecast = forecasts.get(city.id());
                if (!keys.add(key) || forecast == null) return null;
                JSONObject rawForecast = new JSONObject(forecast);
                JSONObject weather = weather(city, key, rawForecast, now, chinese);
                if (weather == null) return null;
                if (favoriteKey == null) {
                    favoriteKey = key;
                    tempScale = temperatureScale(rawForecast.getJSONObject("current").getJSONObject("temperature"));
                }
                weathers.put(weather);
            }
            boolean hasCurrent = keys.contains(CURRENT_LOCATION);
            var settings = new JSONObject()
                .put("cpType", CP_TYPE)
                .put("tempScale", tempScale)
                .put("autoRefresh", 2)
                .put("ppAgreement", 1)
                .put("locatingSucceed", hasCurrent ? 1 : 0)
                .put("networkChargingAgreement", 1)
                .put("mobileNetworkAgreement", 1)
                .put("wlanNetworkAgreement", 1)
                .put("favoriteLocation", favoriteKey == null ? "" : favoriteKey)
                .put("isRemote", true)
                .put("nextAutoRefresh", 0L)
                .put("supportAutoRefresh", 0);
            var dto = new JSONObject().put("weathers", weathers).put("settings", settings).put("timeStamp", now);
            var bytes = new ByteArrayOutputStream();
            try (var gzip = new GZIPOutputStream(bytes)) {
                gzip.write(dto.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (bytes.size() > MAX_DATA_BYTES) return null;
            var digestInput = new JSONObject().put("weathers", weathers).put("settings", settings).toString();
            String fingerprint = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(digestInput.getBytes(StandardCharsets.UTF_8)));
            return new Snapshot(bytes.toByteArray(), fingerprint, hasCurrent);
        } catch (JSONException | DateTimeParseException invalid) {
            return null;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static boolean isLegacySnapshot(byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_DATA_BYTES) return false;
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
            byte[] json = gzip.readNBytes(MAX_LEGACY_JSON + 1);
            if (json.length > MAX_LEGACY_JSON) return false;
            var snapshot = new JSONObject(new String(json, StandardCharsets.UTF_8));
            if (snapshot.has("profile") || snapshot.optLong("timeStamp") <= 0) return false;
            var weathers = snapshot.getJSONArray("weathers");
            if (weathers.length() == 0) return false;
            var keys = new HashSet<String>();
            for (int i = 0; i < weathers.length(); i++) {
                var weather = weathers.getJSONObject(i);
                var location = weather.getJSONObject("location");
                String key = location.getString("key");
                String id = location.getString("id");
                if (!PROVIDER.equals(weather.optString("providerName")) || id.isBlank() || !keys.add(key)
                        || (!CURRENT_LOCATION.equals(key) && !key.equals(CITY_PREFIX + id))) return false;
            }
            return true;
        } catch (IOException | JSONException invalid) {
            return false;
        }
    }

    private static JSONObject weather(City city, String key, JSONObject raw, long now, boolean chinese) throws JSONException {
        var current = raw.getJSONObject("current");
        var observed = OffsetDateTime.parse(current.getString("pubTime"));
        long observedAt = millis(observed);
        long update = raw.has("updateTime") ? raw.getLong("updateTime") : observedAt;
        if (!fresh(observedAt, now) || !fresh(update, now)) return null;
        var temperature = current.getJSONObject("temperature");
        double temp = temperature(temperature, temperature.getDouble("value"));
        var daily = raw.getJSONObject("forecastDaily");
        JSONArray sun = daily.optJSONObject("sunRiseSet") == null ? new JSONArray() : values(daily, "sunRiseSet");
        var today = Instant.ofEpochMilli(now).atOffset(observed.getOffset()).toLocalDate();
        var dayForecast = days(daily, sun, update, today, now, chinese);
        var hours = hours(raw.getJSONObject("forecastHourly"), sun, observed, update, now, chinese);
        if (hours.length() == 0 || dayForecast.length() == 0) return null;
        var feels = current.optJSONObject("feelsLike");
        double feelsLike = feels == null ? UNKNOWN_TEMPERATURE : temperature(feels, feels.optDouble("value", UNKNOWN_TEMPERATURE));
        JSONObject currentTime = time(observed, observed, sun, update);
        JSONObject currentDay = dayForecast.getJSONObject(0).getJSONObject("dayCondition");
        JSONArray currentIndices = currentIndices(raw, current, currentTime, observed, hours, dayForecast, chinese);
        JSONObject currentCondition = condition(current.getInt("weather"), temp, currentDay.getDouble("maxTemp"),
            currentDay.getDouble("minTemp"), currentTime.getInt("isDayOrNight") == 1, chinese)
            .put("feelsLikeTemp", feelsLike);
        if (currentIndices.length() > 0) {
            currentCondition.put("indexList", currentIndices);
        }
        var location = new JSONObject().put("key", key).put("id", city.id()).put("cityName", city.name())
            .put("priority", city.position()).put("updateTime", update);
        return new JSONObject().put("location", location).put("providerName", PROVIDER).put("hasIdx", "1")
            .put("currentObservation", new JSONObject().put("time", currentTime)
                .put("condition", currentCondition))
            .put("hourlyObservations", hours).put("dailyObservations", dayForecast);
    }

    private static boolean fresh(long timestamp, long now) {
        return timestamp >= now - CURRENT_MAX_AGE && timestamp <= now + CLOCK_TOLERANCE;
    }

    private static JSONArray hours(JSONObject hourly, JSONArray sun, OffsetDateTime observed, long update,
                                   long now, boolean chinese) throws JSONException {
        JSONObject temperature = hourly.getJSONObject("temperature");
        JSONArray temps = temperature.getJSONArray("value");
        JSONArray codes = values(hourly, "weather");
        JSONArray times = values(hourly, "wind");
        JSONArray pops = optionalValues(hourly, "precipitationProbability");
        var result = new JSONArray();
        if (temps.length() != codes.length() || temps.length() != times.length()) {
            throw new JSONException("Mismatched hourly forecast arrays");
        }
        boolean hasPops = pops != null && pops.length() == temps.length();
        long previous = Long.MIN_VALUE;
        for (int i = 0; i < temps.length(); i++) {
            var forecast = OffsetDateTime.parse(times.getJSONObject(i).getString("datetime"));
            long at = millis(forecast);
            if (at <= previous) throw new JSONException("Hourly forecasts are not chronological");
            previous = at;
            if (at < now) continue;
            if (result.length() == 0 && at > now + 2 * 60 * 60 * 1000L) return result;
            JSONObject time = time(forecast, observed, sun, update);
            JSONObject cond = condition(codes.getInt(i),
                temperature(temperature, temps.getDouble(i)), UNKNOWN_TEMPERATURE, UNKNOWN_TEMPERATURE,
                time.getInt("isDayOrNight") == 1, chinese);
            Double pop = hasPops ? optionalArrayPercentage(pops, i) : null;
            if (pop != null) {
                cond.put("indexList", new JSONArray().put(
                    index(INDEX_PRECIPITATION_PROBABILITY, CATEGORY_DETAIL, 0, "", pop)));
            }
            result.put(new JSONObject().put("time", time).put("condition", cond));
        }
        return result;
    }

    private static JSONArray days(JSONObject daily, JSONArray sun, long update, LocalDate today,
                                  long now, boolean chinese) throws JSONException {
        var published = OffsetDateTime.parse(daily.getString("pubTime"));
        JSONObject temperature = daily.getJSONObject("temperature");
        JSONArray temps = temperature.getJSONArray("value");
        JSONArray codes = values(daily, "weather");
        JSONArray pops = optionalValues(daily, "precipitationProbability");
        var result = new JSONArray();
        if (temps.length() != codes.length()) throw new JSONException("Mismatched daily forecast arrays");
        if (millis(published) < now - 36 * 60 * 60 * 1000L || millis(published) > now + CLOCK_TOLERANCE) return result;
        boolean hasPops = pops != null && pops.length() == temps.length();
        for (int i = 0; i < temps.length(); i++) {
            var day = published.plusDays(i).withHour(12).withMinute(0).withSecond(0).withNano(0);
            if (day.toLocalDate().isBefore(today)) continue;
            if (result.length() == 0 && !day.toLocalDate().equals(today)) return result;
            JSONObject pair = temps.getJSONObject(i);
            double high = temperature(temperature, pair.getDouble("from"));
            double low = temperature(temperature, pair.getDouble("to"));
            if (low > high) throw new JSONException("Daily forecast minimum exceeds maximum");
            JSONObject weather = codes.getJSONObject(i);
            JSONObject dayCond = condition(weather.getInt("from"), high, high, low, true, chinese);
            JSONObject nightCond = condition(weather.getInt("to"), low, high, low, false, chinese);
            Double pop = hasPops ? optionalArrayPercentage(pops, i) : null;
            if (pop != null) {
                dayCond.put("indexList", new JSONArray().put(
                    index(INDEX_PRECIPITATION_PROBABILITY, CATEGORY_DETAIL, 0, "", pop)));
                nightCond.put("indexList", new JSONArray().put(
                    index(INDEX_PRECIPITATION_PROBABILITY, CATEGORY_DETAIL, 0, "", pop)));
            }
            result.put(new JSONObject().put("time", time(day, published, sun, update))
                .put("dayCondition", dayCond)
                .put("nightCondition", nightCond));
        }
        return result;
    }

    private static JSONArray currentIndices(JSONObject raw, JSONObject current, JSONObject currentTime,
                                            OffsetDateTime observed, JSONArray hours, JSONArray days,
                                            boolean chinese) throws JSONException {
        var list = new JSONArray();
        Double humidity = optionalNestedNumber(current, "humidity");
        if (humidity != null && humidity >= 0 && humidity <= 100) {
            list.put(index(INDEX_HUMIDITY, CATEGORY_DETAIL, 0, "", humidity));
        }
        Double uv = optionalNestedNumber(current, "uvIndex");
        if (uv != null && uv >= 0 && uv <= 30) {
            int roundedUv = (int) Math.round(uv);
            int uvLevel = roundedUv <= 2 ? 112 : roundedUv <= 5 ? 113 : roundedUv <= 7 ? 114
                : roundedUv <= 10 ? 115 : 116;
            String uvText = switch (uvLevel) {
                case 112 -> chinese ? "低" : "Low";
                case 113 -> chinese ? "中等" : "Moderate";
                case 114 -> chinese ? "高" : "High";
                case 115 -> chinese ? "很高" : "Very high";
                default -> chinese ? "极高" : "Extreme";
            };
            list.put(index(INDEX_UV, CATEGORY_LIFE, uvLevel, uvText, uv));
        }
        if (currentTime.has("sunRiseTime") && currentTime.has("sunSetTime")) {
            String riseText = Instant.ofEpochMilli(currentTime.getLong("sunRiseTime"))
                .atOffset(observed.getOffset()).format(SUN_TIME_FORMAT);
            String setText = Instant.ofEpochMilli(currentTime.getLong("sunSetTime"))
                .atOffset(observed.getOffset()).format(SUN_TIME_FORMAT);
            list.put(index(INDEX_SUNRISE, CATEGORY_DETAIL, 0, riseText, 0));
            list.put(index(INDEX_SUNSET, CATEGORY_DETAIL, 0, setText, 0));
        }
        Double pop = firstPrecipitationProbability(hours, days);
        if (pop != null) {
            list.put(index(INDEX_PRECIPITATION_PROBABILITY, CATEGORY_DETAIL, 0, "", pop));
            list.put(index(INDEX_PRECIPITATION_PROBABILITY_NIGHT, CATEGORY_DETAIL, 0, "", pop));
        }
        JSONObject wind = current.optJSONObject("wind");
        if (wind != null) {
            JSONObject speedObj = wind.optJSONObject("speed");
            Double speed = speedObj == null ? null : windSpeedKmh(speedObj);
            if (speed != null && speed >= 0 && speed <= 400) {
                JSONObject dirObj = wind.optJSONObject("direction");
                Double deg = dirObj == null ? null : optionalNumber(dirObj, "value");
                list.put(index(INDEX_WIND, CATEGORY_DETAIL, 0, windDirectionText(deg, chinese), speed));
            }
        }
        JSONObject pressureObj = current.optJSONObject("pressure");
        Double pressure = pressureObj == null ? null : pressureHpa(pressureObj);
        if (pressure != null && pressure >= 500 && pressure <= 1200) {
            list.put(index(INDEX_PRESSURE, CATEGORY_DETAIL, 0, "", pressure));
        }
        JSONObject visObj = current.optJSONObject("visibility");
        Double visibility = visObj == null ? null : visibilityKm(visObj);
        if (visibility != null && visibility >= 0 && visibility <= 200) {
            list.put(index(INDEX_VISIBILITY, CATEGORY_DETAIL, 0, "", visibility));
        }
        JSONObject aqiObj = raw.optJSONObject("aqi");
        if (aqiObj != null) {
            Double aqi = optionalNumber(aqiObj, "aqi");
            if (aqi != null && aqi >= 0 && aqi <= 1000) {
                int level = chnAqiLevel(aqi);
                list.put(index(INDEX_AQI, CATEGORY_AIR, level, chnAqiText(level, chinese), aqi));
            }
            Double pm10 = optionalNumber(aqiObj, "pm10");
            if (pm10 != null && pm10 >= 0 && pm10 <= 2000) {
                int level = chnAqiLevel(pm10);
                list.put(index(INDEX_PM10, CATEGORY_AIR, level, chnAqiText(level, chinese), pm10));
            }
            Double pm25 = optionalNumber(aqiObj, "pm25");
            if (pm25 != null && pm25 >= 0 && pm25 <= 2000) {
                int level = chnAqiLevel(pm25);
                list.put(index(INDEX_PM25, CATEGORY_AIR, level, chnAqiText(level, chinese), pm25));
            }
        }
        return list;
    }

    private static Double firstPrecipitationProbability(JSONArray hours, JSONArray days) {
        if (hours.length() > 0) {
            Double hourlyPop = extractIndexValue(hours.optJSONObject(0), "condition", INDEX_PRECIPITATION_PROBABILITY);
            if (hourlyPop != null) return hourlyPop;
        }
        if (days.length() > 0) {
            return extractIndexValue(days.optJSONObject(0), "dayCondition", INDEX_PRECIPITATION_PROBABILITY);
        }
        return null;
    }

    private static Double extractIndexValue(JSONObject observation, String conditionKey, int indexType) {
        if (observation == null) return null;
        JSONObject cond = observation.optJSONObject(conditionKey);
        if (cond == null) return null;
        JSONArray indices = cond.optJSONArray("indexList");
        if (indices == null) return null;
        for (int i = 0; i < indices.length(); i++) {
            JSONObject item = indices.optJSONObject(i);
            if (item != null && item.optInt("type", -1) == indexType) {
                return optionalNumber(item, "value");
            }
        }
        return null;
    }

    private static JSONObject index(int type, int category, int level, String levelText, double value)
            throws JSONException {
        return new JSONObject()
            .put("type", type)
            .put("category", category)
            .put("level", level)
            .put("levelText", levelText == null ? "" : levelText)
            .put("value", value)
            .put("priority", 0)
            .put("webUrl", "")
            .put("unit", "0")
            .put("extra", 0)
            .put("description", "");
    }

    private static JSONArray optionalValues(JSONObject object, String key) {
        JSONObject child = object.optJSONObject(key);
        return child == null ? null : child.optJSONArray("value");
    }

    private static Double optionalArrayPercentage(JSONArray array, int index) {
        Object raw = array.opt(index);
        Double value = parseDouble(raw);
        return value != null && value >= 0 && value <= 100 ? value : null;
    }

    private static Double optionalNestedNumber(JSONObject parent, String key) {
        JSONObject nested = parent.optJSONObject(key);
        return nested != null ? optionalNumber(nested, "value") : optionalNumber(parent, key);
    }

    private static Double optionalNumber(JSONObject object, String key) {
        if (object == null || !object.has(key) || object.isNull(key)) return null;
        return parseDouble(object.opt(key));
    }

    private static Double parseDouble(Object raw) {
        if (raw instanceof Number number) {
            double v = number.doubleValue();
            return Double.isFinite(v) ? v : null;
        }
        if (raw instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) return null;
            try {
                double v = Double.parseDouble(trimmed);
                return Double.isFinite(v) ? v : null;
            } catch (NumberFormatException invalid) {
                return null;
            }
        }
        return null;
    }

    private static Double windSpeedKmh(JSONObject speedObj) {
        Double raw = optionalNumber(speedObj, "value");
        if (raw == null) return null;
        return switch (speedObj.optString("unit", "km/h").trim().toLowerCase(Locale.ROOT)) {
            case "", "km/h", "kph" -> raw;
            case "m/s" -> raw * 3.6;
            case "mph" -> raw * 1.60934;
            case "kn", "kt" -> raw * 1.852;
            default -> null;
        };
    }

    private static String windDirectionText(Double degrees, boolean chinese) {
        if (degrees == null || degrees < 0 || degrees > 360) return "";
        int sector = (int) Math.floor(((degrees % 360.0 + 360.0) % 360.0 + 22.5) / 45.0) % 8;
        return chinese ? WIND_DIRS_ZH[sector] : WIND_DIRS_EN[sector];
    }

    private static Double pressureHpa(JSONObject pressureObj) {
        Double raw = optionalNumber(pressureObj, "value");
        if (raw == null) return null;
        return switch (pressureObj.optString("unit", "hPa").trim().toLowerCase(Locale.ROOT)) {
            case "", "hpa", "mb" -> raw;
            case "kpa" -> raw * 10.0;
            case "mmhg" -> raw * 1.33322;
            case "inhg" -> raw * 33.8639;
            default -> null;
        };
    }

    private static Double visibilityKm(JSONObject visObj) {
        Double raw = optionalNumber(visObj, "value");
        if (raw == null) return null;
        return switch (visObj.optString("unit", "km").trim().toLowerCase(Locale.ROOT)) {
            case "", "km" -> raw;
            case "m" -> raw / 1000.0;
            case "mi" -> raw * 1.60934;
            default -> null;
        };
    }

    private static int chnAqiLevel(double value) {
        int rounded = (int) Math.round(value);
        return rounded <= 50 ? 131 : rounded <= 100 ? 132 : rounded <= 150 ? 133
            : rounded <= 200 ? 134 : rounded <= 300 ? 135 : 136;
    }

    private static String chnAqiText(int level, boolean chinese) {
        return switch (level) {
            case 131 -> chinese ? "优" : "Good";
            case 132 -> chinese ? "良" : "Moderate";
            case 133 -> chinese ? "轻度污染" : "Unhealthy for sensitive groups";
            case 134 -> chinese ? "中度污染" : "Unhealthy";
            case 135 -> chinese ? "重度污染" : "Very unhealthy";
            default -> chinese ? "严重污染" : "Hazardous";
        };
    }

    private static JSONArray values(JSONObject object, String key) throws JSONException {
        return object.getJSONObject(key).getJSONArray("value");
    }

    private static double temperature(JSONObject temperature, double value) throws JSONException {
        return switch (temperature.getString("unit")) {
            case "℃", "°C", "C" -> value;
            case "℉", "°F", "F" -> value == UNKNOWN_TEMPERATURE ? value : (value - 32) * 5 / 9;
            default -> throw new JSONException("Unsupported temperature unit");
        };
    }

    private static int temperatureScale(JSONObject temperature) throws JSONException {
        return switch (temperature.getString("unit")) {
            case "℃", "°C", "C" -> 1;
            case "℉", "°F", "F" -> 0;
            default -> throw new JSONException("Unsupported temperature unit");
        };
    }

    private static long millis(OffsetDateTime time) {
        return time.toInstant().toEpochMilli();
    }

    private static JSONObject time(OffsetDateTime at, OffsetDateTime published, JSONArray sun, long update)
            throws JSONException {
        String zone = ZoneId.ofOffset("GMT", at.getOffset()).getId();
        var result = new JSONObject().put("epochTime", millis(at)).put("publishTime", millis(published))
            .put("updateTime", update).put("timeZone", zone);
        boolean day = at.getHour() >= 6 && at.getHour() < 18;
        for (int i = 0; i < sun.length(); i++) {
            JSONObject pair = sun.optJSONObject(i);
            if (pair == null) continue;
            var rise = OffsetDateTime.parse(pair.getString("from"));
            if (!rise.toLocalDate().equals(at.toLocalDate())) continue;
            var set = OffsetDateTime.parse(pair.getString("to"));
            day = !at.isBefore(rise) && at.isBefore(set);
            result.put("sunRiseTime", millis(rise)).put("sunSetTime", millis(set));
            break;
        }
        return result.put("isDayOrNight", day ? 1 : 2);
    }

    private static JSONObject condition(int code, double temperature, double high, double low, boolean day, boolean chinese)
            throws JSONException {
        // Xiaomi Weather uses China Weather (weathercn) condition codes; map them to Samsung WeatherCode & WeatherIcon.
        Condition value = switch (code) {
            case 0 -> new Condition(0, 0, 1, day ? "Sunny" : "Clear", "晴");
            case 1 -> new Condition(1, 2, 3, "Partly cloudy", "多云");
            case 2 -> new Condition(2, 4, 4, "Overcast", "阴");
            case 3 -> new Condition(5, 7, 7, "Showers", "阵雨");
            case 4 -> new Condition(8, 9, 9, "Thunderstorm", "雷阵雨");
            case 5 -> new Condition(27, 29, 29, "Hail", "雷阵雨伴有冰雹");
            case 6 -> new Condition(15, 14, 14, "Rain and snow", "雨夹雪");
            case 7 -> new Condition(4, 6, 6, "Light rain", "小雨");
            case 8 -> new Condition(4, 6, 6, "Moderate rain", "中雨");
            case 9, 22 -> new Condition(21, 20, 20, "Heavy rain", code == 22 ? "中到大雨" : "大雨");
            case 10, 11, 12, 23, 24, 25 -> new Condition(21, 20, 20, "Heavy rain", "暴雨");
            case 13 -> new Condition(10, 11, 11, "Snow showers", "阵雪");
            case 14 -> new Condition(10, 11, 11, "Light snow", "小雪");
            case 15, 26 -> new Condition(13, 13, 13, "Snow", code == 26 ? "小到中雪" : "中雪");
            case 16, 17, 27, 28 -> new Condition(28, 27, 27, "Heavy snow", code == 17 || code == 28 ? "暴雪" : "大雪");
            case 18, 32, 49, 57, 58 -> new Condition(3, 5, 5, "Fog", "雾");
            case 19 -> new Condition(16, 15, 15, "Freezing rain", "冻雨");
            case 20, 29, 30, 31 -> new Condition(22, 21, 21,
                code == 20 || code == 31 ? "Sandstorm" : "Dust",
                code == 20 || code == 31 ? "沙尘暴" : (code == 29 ? "浮尘" : "扬沙"));
            case 21, 301 -> new Condition(4, 6, 6, "Rain", code == 21 ? "小到中雨" : "雨");
            case 33 -> new Condition(19, 18, 18, "Windy", "大风");
            case 53, 54, 55, 56 -> new Condition(3, 5, 5, "Haze", "霾");
            case 302 -> new Condition(13, 13, 13, "Snow", "雪");
            default -> throw new JSONException("Unsupported weather condition");
        };
        return new JSONObject().put("externalCode", code).put("internalCode", value.code())
            .put("iconNum", day ? value.dayIcon() : value.nightIcon())
            .put("weatherText", chinese ? value.chinese() : value.english())
            .put("temp", temperature).put("maxTemp", high).put("minTemp", low);
    }
}
