package io.github.watchsync;

import android.content.ContentProvider;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class XiaomiWeather {
    static final String SOURCE_STATUS = "source_status";
    static final String WAITING_SOURCE = "weather_waiting_source";
    static final String READ_ERROR = "weather_read_error";
    static final String NATIVE_SOURCE_UNSUPPORTED = "weather_native_source_unsupported";
    private static final String NATIVE_ENTRY_KEY = "hyperos_uicomponent_entry";
    private static final String AUTHORITY = "weather";
    private static final String PROVIDER = "com.miui.weather2.providers.WeatherProvider";
    private static final String READ_SNAPSHOT = BuildConfig.APPLICATION_ID + ".read_xiaomi_weather";
    private static final String CITIES_URI = "content://weather/selected_city";
    private static final String FORECASTS_URI = "content://weather/raw";
    private static final String[] CITY_COLUMNS = {"posID", "name", "position", "flag"};
    private static final String[] FORECAST_COLUMNS = {"city_id", "data1"};
    private static final Set<Method> HOOKED_CALLS = Collections.synchronizedSet(new HashSet<>());
    private static final Object ROOT_MIRROR_LOCK = new Object();
    private static final long ROOT_PROBE_CACHE_MS = 30_000L;
    private static volatile long lastRootProbeTimeMs = 0L;
    private static volatile boolean lastRootProbeAvailable = false;

    static boolean matchesWeatherProvider(String className, String authority) {
        if (PROVIDER.equals(className)) return true;
        if (authority == null || authority.isBlank()) return false;
        for (String token : authority.split(";")) {
            if (AUTHORITY.equals(token.trim())) return true;
        }
        return false;
    }

    static void install(WatchModule module, ClassLoader loader, SharedPreferences options)
            throws ReflectiveOperationException {
        hookProviderCalls(module, ContentProvider.class, options);
        module.hook(Reflect.method(ContentProvider.class, "attachInfo", Context.class, ProviderInfo.class))
            .intercept(chain -> {
                ProviderInfo info = (ProviderInfo) chain.getArg(1);
                if (info != null && matchesWeatherProvider(info.name, info.authority)) {
                    Object provider = chain.getThisObject();
                    if (provider != null) {
                        WatchModule.safely("hook HyperOS weather provider call",
                            () -> hookProviderCalls(module, provider.getClass(), options));
                    }
                }
                return chain.proceed();
            });
        try {
            Class<?> providerClass = Reflect.type(loader, PROVIDER);
            hookProviderCalls(module, providerClass, options);
        } catch (ClassNotFoundException ignored) {
            // HyperOS Flutter/Rust weather creates WeatherProvider natively via AppComponentFactory.
        }
    }

    private static void hookProviderCalls(WatchModule module, Class<?> type, SharedPreferences options) {
        hookCallMethod(module, type, true, options);
        hookCallMethod(module, type, false, options);
    }

    private static void hookCallMethod(WatchModule module, Class<?> type, boolean withAuthority,
                                       SharedPreferences options) {
        try {
            Method call = withAuthority
                ? Reflect.method(type, "call", String.class, String.class, String.class, Bundle.class)
                : Reflect.method(type, "call", String.class, String.class, Bundle.class);
            if (!HOOKED_CALLS.add(call)) return;
            module.hook(call).intercept(chain -> {
                String authority = withAuthority ? (String) chain.getArg(0) : AUTHORITY;
                String method = (String) chain.getArg(withAuthority ? 1 : 0);
                if (!(chain.getThisObject() instanceof ContentProvider provider)
                        || (authority != null && !AUTHORITY.equals(authority))
                        || !READ_SNAPSHOT.equals(method)) {
                    return chain.proceed();
                }
                return handleSnapshotCall(provider, options);
            });
        } catch (NoSuchMethodException ignored) { }
    }

    private static Bundle handleSnapshotCall(ContentProvider provider, SharedPreferences options) {
        Context context = provider.getContext();
        String caller = provider.getCallingPackage();
        if (context == null || !BuildConfig.APPLICATION_ID.equals(caller)) {
            throw new SecurityException("Invalid weather snapshot caller");
        }
        Config.captureOwnSignerFromApk(context, WatchModule.moduleApkPath());
        var callerInfo = Config.info(context, caller);
        if (!Config.trustedForSync(callerInfo, BuildConfig.APPLICATION_ID)
                || callerInfo.applicationInfo == null || callerInfo.applicationInfo.uid != Binder.getCallingUid()) {
            throw new SecurityException("Untrusted weather snapshot caller");
        }
        var identity = provider.clearCallingIdentity();
        try {
            if (!Config.trustedForSync(Config.info(context, Config.WEATHER_APP), Config.WEATHER_APP)) {
                return status(WAITING_SOURCE);
            }
            if (!Config.enabled(options, Config.WEATHER, false)) return Bundle.EMPTY;
            return snapshot(provider, context);
        } finally {
            provider.restoreCallingIdentity(identity);
        }
    }

    static Bundle request(Context context) {
        var owner = context.getPackageManager().resolveContentProvider(AUTHORITY,
            android.content.pm.PackageManager.GET_META_DATA);
        if (owner == null || !Config.WEATHER_APP.equals(owner.packageName)
                || !matchesWeatherProvider(owner.name, owner.authority)) {
            return status(WAITING_SOURCE);
        }
        boolean nativeProvider = owner.metaData != null && owner.metaData.containsKey(NATIVE_ENTRY_KEY);
        try {
            Bundle response = context.getContentResolver().call(AUTHORITY, READ_SNAPSHOT, null, null);
            if (response != null && !response.isEmpty()) return response;
        } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
            // HyperOS native weather provider does not handle custom call() methods; fall back to direct query.
        } catch (RuntimeException unavailable) {
            if (!nativeProvider) return status(READ_ERROR);
        }
        return requestDirectFallback(context, nativeProvider);
    }

    static boolean canQueryDirectly(Context context) {
        if (context == null) return false;
        var owner = context.getPackageManager().resolveContentProvider(
            AUTHORITY, android.content.pm.PackageManager.GET_META_DATA);
        if (owner == null || !Config.WEATHER_APP.equals(owner.packageName)
                || !matchesWeatherProvider(owner.name, owner.authority)) {
            return false;
        }
        try (Cursor cursor = context.getContentResolver().query(
                Uri.parse(CITIES_URI), CITY_COLUMNS, null, null, null)) {
            if (cursor != null) return true;
        } catch (RuntimeException ignored) {
            // Fall through to root DB mirror check for HyperOS native provider.
        }
        boolean nativeProvider = owner.metaData != null && owner.metaData.containsKey(NATIVE_ENTRY_KEY);
        return nativeProvider && hasRootWeatherDatabase();
    }

    static Bundle requestDirectFallback(Context context, boolean nativeProvider) {
        Uri citiesUri = Uri.parse(CITIES_URI);
        Uri forecastsUri = Uri.parse(FORECASTS_URI);
        Bundle direct = resolveDirectFallback(
            context,
            forecasts -> context.getContentResolver().query(
                forecasts ? forecastsUri : citiesUri,
                forecasts ? FORECAST_COLUMNS : CITY_COLUMNS, null, null, null),
            nativeProvider);
        if (direct.containsKey("weather_dto") || !nativeProvider) {
            return direct;
        }
        String directStatus = direct.getString(SOURCE_STATUS);
        if (!NATIVE_SOURCE_UNSUPPORTED.equals(directStatus) && !WAITING_SOURCE.equals(directStatus)) {
            return direct;
        }
        Bundle mirrored = readViaRootDatabaseMirror(context);
        return mirrored != null ? mirrored : direct;
    }

    private static boolean hasRootWeatherDatabase() {
        long now = System.currentTimeMillis();
        if (now - lastRootProbeTimeMs < ROOT_PROBE_CACHE_MS) {
            return lastRootProbeAvailable;
        }
        boolean available = runRootShell(
            "test -f /data/user_de/0/com.miui.weather2/databases/weather.db "
                + "-o -f /data/user/0/com.miui.weather2/databases/weather.db",
            2);
        lastRootProbeAvailable = available;
        lastRootProbeTimeMs = now;
        return available;
    }

    private static boolean runRootShell(String script, long timeoutSeconds) {
        String[][] invocations = new String[][]{
            {"su", "--mount-master", "-c", script},
            {"su", "-c", script}
        };
        for (String[] command : invocations) {
            Process proc = null;
            try {
                proc = new ProcessBuilder(command).redirectErrorStream(true).start();
                if (proc.waitFor(timeoutSeconds, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                    return true;
                }
            } catch (Exception ignored) {
                // Try fallback invocation.
            } finally {
                if (proc != null) proc.destroyForcibly();
            }
        }
        return false;
    }

    private static Bundle readViaRootDatabaseMirror(Context context) {
        if (context == null) return null;
        synchronized (ROOT_MIRROR_LOCK) {
            File mirrorDir = new File(context.getCacheDir(), "xiaomi_weather_mirror");
            if (!mirrorDir.exists() && !mirrorDir.mkdirs()) return null;
            String dirPath = mirrorDir.getAbsolutePath();
            if (dirPath.indexOf('\'') >= 0 || dirPath.indexOf('\n') >= 0) return null;
            int uid = android.os.Process.myUid();
            String script = "src=''; "
                + "for c in /data/user_de/0/com.miui.weather2/databases/weather.db "
                + "/data/user/0/com.miui.weather2/databases/weather.db; do "
                + "if [ -f \"$c\" ]; then src=\"$c\"; break; fi; done; "
                + "[ -n \"$src\" ] || exit 2; "
                + "dst='" + dirPath + "/weather.db'; "
                + "rm -f \"$dst\" \"$dst-wal\" \"$dst-shm\"; "
                + "cp -f \"$src\" \"$dst\" || exit 3; "
                + "[ -f \"$src-wal\" ] && cp -f \"$src-wal\" \"$dst-wal\"; "
                + "chown " + uid + ":" + uid + " \"$dst\"; chmod 600 \"$dst\"; "
                + "if [ -f \"$dst-wal\" ]; then chown " + uid + ":" + uid + " \"$dst-wal\"; chmod 600 \"$dst-wal\"; fi";
            if (!runRootShell(script, 5)) {
                return null;
            }
            lastRootProbeAvailable = true;
            lastRootProbeTimeMs = System.currentTimeMillis();
            File mirroredDb = new File(mirrorDir, "weather.db");
            WeatherPayload.Snapshot snapshot = readFromDatabaseFile(context, mirroredDb, true);
            return snapshot == null ? status("waiting_forecast") : toBundle(snapshot);
        }
    }

    static WeatherPayload.Snapshot readFromDatabaseFile(Context context, File dbFile, boolean allowWalRecovery) {
        if (context == null || dbFile == null || !dbFile.isFile() || !dbFile.canRead()) return null;
        int flags = allowWalRecovery ? SQLiteDatabase.OPEN_READWRITE : SQLiteDatabase.OPEN_READONLY;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(dbFile.getPath(), null, flags)) {
            return readWithReader(context, forecasts -> forecasts
                ? db.query("raw", FORECAST_COLUMNS, null, null, null, null, null)
                : db.query("selectedcity", CITY_COLUMNS, null, null, null, null, null));
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    static Bundle resolveDirectFallback(Context context, CursorReader reader, boolean nativeProvider) {
        boolean accessible = false;
        try {
            try (Cursor probe = reader.query(false)) {
                accessible = probe != null;
            }
            if (!accessible) {
                return status(nativeProvider ? NATIVE_SOURCE_UNSUPPORTED : WAITING_SOURCE);
            }
            WeatherPayload.Snapshot snapshot = readWithReader(context, reader);
            return snapshot == null ? status("waiting_forecast") : toBundle(snapshot);
        } catch (SecurityException denied) {
            return status(nativeProvider ? NATIVE_SOURCE_UNSUPPORTED : WAITING_SOURCE);
        } catch (IOException | RuntimeException unavailable) {
            return status(accessible ? READ_ERROR : (nativeProvider ? NATIVE_SOURCE_UNSUPPORTED : WAITING_SOURCE));
        }
    }

    private static Bundle snapshot(ContentProvider provider, Context context) {
        try {
            var snapshot = read(provider, context);
            return snapshot == null ? status("waiting_forecast") : toBundle(snapshot);
        } catch (IOException | RuntimeException unavailable) {
            return status(READ_ERROR);
        }
    }

    private static Bundle toBundle(WeatherPayload.Snapshot snapshot) {
        Bundle result = new Bundle();
        result.putByteArray("weather_dto", snapshot.data());
        result.putString("fingerprint", snapshot.fingerprint());
        result.putBoolean("current_location", snapshot.hasCurrentLocation());
        return result;
    }

    private static Bundle status(String value) {
        Bundle result = new Bundle();
        result.putString(SOURCE_STATUS, value);
        return result;
    }

    interface CursorReader {
        Cursor query(boolean forecasts);
    }

    private static WeatherPayload.Snapshot read(ContentProvider provider, Context context) throws IOException {
        Uri citiesUri = Uri.parse(CITIES_URI);
        Uri forecastsUri = Uri.parse(FORECASTS_URI);
        WeatherPayload.Snapshot fromResolver = readSafely(context,
            forecasts -> context.getContentResolver().query(
                forecasts ? forecastsUri : citiesUri,
                forecasts ? FORECAST_COLUMNS : CITY_COLUMNS, null, null, null));
        if (fromResolver != null) return fromResolver;

        WeatherPayload.Snapshot fromProvider = readSafely(context,
            forecasts -> provider.query(
                forecasts ? forecastsUri : citiesUri,
                forecasts ? FORECAST_COLUMNS : CITY_COLUMNS, null, null));
        if (fromProvider != null) return fromProvider;

        return readFromDatabase(context);
    }

    private static WeatherPayload.Snapshot readSafely(Context context, CursorReader reader) {
        try {
            return readWithReader(context, reader);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static WeatherPayload.Snapshot readWithReader(Context context, CursorReader reader) throws IOException {
        var cities = readCities(reader);
        if (cities.isEmpty()) return null;
        var ids = new HashSet<String>();
        for (var city : cities) ids.add(city.id());
        var forecasts = new HashMap<String, String>();
        try (var cursor = reader.query(true)) {
            if (cursor == null) return null;
            int idIndex = cursor.getColumnIndexOrThrow("city_id");
            int forecastIndex = cursor.getColumnIndexOrThrow("data1");
            while (cursor.moveToNext()) {
                String id = cursor.getString(idIndex);
                if (!ids.contains(id)) continue;
                String forecast = cursor.getString(forecastIndex);
                if (forecast == null || forecasts.putIfAbsent(id, forecast) != null) return null;
            }
        }
        if (!cities.equals(readCities(reader))) return null;
        var locale = context.getResources().getConfiguration().getLocales().get(0);
        return WeatherPayload.snapshot(cities, forecasts, System.currentTimeMillis(), locale);
    }

    private static WeatherPayload.Snapshot readFromDatabase(Context context) {
        Context[] contexts = new Context[]{context, context.createDeviceProtectedStorageContext()};
        for (Context candidate : contexts) {
            File dbFile = candidate.getDatabasePath("weather.db");
            WeatherPayload.Snapshot result = readFromDatabaseFile(context, dbFile, false);
            if (result != null) return result;
        }
        return null;
    }

    private static List<WeatherPayload.City> readCities(CursorReader reader) {
        var result = new ArrayList<WeatherPayload.City>();
        try (var cursor = reader.query(false)) {
            if (cursor == null) return result;
            int id = cursor.getColumnIndexOrThrow("posID");
            int name = cursor.getColumnIndexOrThrow("name");
            int position = cursor.getColumnIndexOrThrow("position");
            int flag = cursor.getColumnIndexOrThrow("flag");
            while (cursor.moveToNext()) {
                if (cursor.isNull(position) || cursor.isNull(flag)) return List.of();
                int type = cursor.getInt(flag);
                if (type != 0 && type != 1) return List.of();
                result.add(new WeatherPayload.City(cursor.getString(id), cursor.getString(name), cursor.getInt(position),
                    type == 1));
            }
        }
        result.sort(Comparator.comparingInt(WeatherPayload.City::position));
        return result;
    }
}
