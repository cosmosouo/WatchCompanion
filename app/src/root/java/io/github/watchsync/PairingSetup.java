package io.github.watchsync;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure-Java port of WatchSync's PairingSetup coordinator for Root pairing prep & boot re-apply. */
final class PairingSetup {
    private static final int JOB_ID = 0x517;
    private static final String BOOT_ENABLED = "boot_enabled";
    private static final String REPORT = "last_report";
    private static final String ATTEMPT = "last_prepare_attempt";
    private static final String BOOT_REPORT = "boot_report";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile boolean running;
    private static volatile JSONObject report;
    private static volatile JSONObject attempt;
    private static volatile Set<String> managed = Collections.emptySet();
    private static volatile JSONObject bootReport;
    private static volatile boolean reapplyAtBoot;

    private PairingSetup() {}

    static void addListener(Runnable listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(Runnable listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Runnable listener : LISTENERS) listener.run();
        });
    }

    static boolean isRunning() { return running; }
    static JSONObject getReport() { return report; }
    static JSONObject getAttempt() { return attempt; }
    static Set<String> getManaged() { return managed; }
    static JSONObject getBootReport() { return bootReport; }
    static boolean isReapplyAtBoot() { return reapplyAtBoot; }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PairingPolicy.SETTINGS, Context.MODE_PRIVATE);
    }

    static void refresh(Context context) {
        SharedPreferences store = prefs(context);
        JSONObject previous = decode(store.getString(REPORT, null));
        report = (previous != null && !previous.has("problem")) ? previous : null;
        JSONObject lastAttempt = decode(store.getString(ATTEMPT, null));
        attempt = lastAttempt != null ? lastAttempt : previous;
        Set<String> savedManaged = store.getStringSet(PairingPolicy.MANAGED, Collections.emptySet());
        managed = savedManaged == null ? Collections.emptySet() : Collections.unmodifiableSet(new HashSet<>(savedManaged));
        bootReport = decode(store.getString(BOOT_REPORT, null));
        reapplyAtBoot = store.getBoolean(BOOT_ENABLED, false);
    }

    static void prepare(Context context, SharedPreferences options, Consumer<Set<String>> done) {
        if (running) return;
        Context app = context.getApplicationContext();
        Set<PairingPolicy.Access> selected = selectedAccess(options);
        List<String> accessNames = new ArrayList<>();
        for (PairingPolicy.Access item : selected) accessNames.add(item.name());
        running = true;
        notifyListeners();
        EXECUTOR.execute(() -> {
            JSONObject result = runAsRoot(app, false, accessNames);
            Set<String> prepared = new HashSet<>();
            for (JSONObject row : rows(result)) {
                if ("prepared".equals(row.optString("state"))) {
                    String pkg = row.optString("package");
                    if (!pkg.isEmpty()) prepared.add(pkg);
                }
            }
            MAIN.post(() -> {
                SharedPreferences store = prefs(app);
                SharedPreferences.Editor change = store.edit().putString(ATTEMPT, result.toString());
                Set<String> targets = new HashSet<>(prepared);
                if (!prepared.isEmpty()) {
                    boolean hasManager = false;
                    for (String pkg : targets) {
                        if (PairingPolicy.role(pkg) == PairingPolicy.Role.MANAGER) {
                            hasManager = true;
                            break;
                        }
                    }
                    if (!hasManager) {
                        Set<String> unresolved = new HashSet<>();
                        for (JSONObject row : rows(result)) {
                            if ("inactive_manager".equals(row.optString("state"))) {
                                unresolved.add(row.optString("package"));
                            }
                        }
                        Set<String> priorManaged = store.getStringSet(PairingPolicy.MANAGED, Collections.emptySet());
                        if (priorManaged != null) {
                            for (String old : priorManaged) {
                                if (unresolved.contains(old)) targets.add(old);
                            }
                        }
                    }
                    change.putString(REPORT, result.toString());
                    change.putStringSet(PairingPolicy.MANAGED, targets);
                    if (!store.contains(BOOT_ENABLED)) change.putBoolean(BOOT_ENABLED, true);
                }
                change.apply();
                running = false;
                refresh(app);
                notifyListeners();
                if (done != null) done.accept(Collections.unmodifiableSet(targets));
            });
        });
    }

    private static Set<PairingPolicy.Access> selectedAccess(SharedPreferences options) {
        EnumSet<PairingPolicy.Access> set = EnumSet.noneOf(PairingPolicy.Access.class);
        if (options == null) return set;
        if (Config.enabled(options, Config.SMS, false)) set.add(PairingPolicy.Access.SMS);
        if (Config.enabled(options, Config.EVENTS, true)) {
            set.add(PairingPolicy.Access.CALENDAR_READ);
            if (Config.enabled(options, Config.EVENT_WRITES, true)) set.add(PairingPolicy.Access.CALENDAR_WRITE);
        }
        if (Config.enabled(options, Config.RECORDINGS, false)) set.add(PairingPolicy.Access.RECORDINGS);
        if (Config.enabled(options, Config.DND, false)) set.add(PairingPolicy.Access.DND);
        boolean clockAlerts = Config.enabled(options, Config.TIMERS, false)
                || (Config.enabled(options, Config.ALARMS, false) && Config.enabled(options, Config.RING, false));
        if (clockAlerts || Config.enabled(options, Config.MSG, true)
                || Config.enabled(options, Config.CALENDAR, true)
                || Config.enabled(options, Config.NOTES, true)) {
            set.add(PairingPolicy.Access.NOTIFICATION_LISTENER);
        }
        return set;
    }

    static void setBoot(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(BOOT_ENABLED, enabled).apply();
        if (!enabled) {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            if (scheduler != null) scheduler.cancel(JOB_ID);
        }
        refresh(context);
        notifyListeners();
    }

    static void scheduleBoot(Context context) {
        if (!prefs(context).getBoolean(BOOT_ENABLED, false)) return;
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, PairingBootJob.class))
                .setMinimumLatency(12_000L)
                .setOverrideDeadline(90_000L)
                .build();
        if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
            prefs(context).edit().putString(BOOT_REPORT, problem("schedule_failed").toString()).apply();
        }
    }

    static Future<?> executeBoot(Context context, Runnable done) {
        Context app = context.getApplicationContext();
        return EXECUTOR.submit(() -> {
            SharedPreferences store = prefs(app);
            Set<String> saved = store.getStringSet(PairingPolicy.MANAGED, Collections.emptySet());
            if (store.getBoolean(BOOT_ENABLED, false) && saved != null && !saved.isEmpty()) {
                List<String> validTargets = new ArrayList<>();
                for (String pkg : saved) {
                    if (PairingPolicy.role(pkg) != PairingPolicy.Role.OTHER) validTargets.add(pkg);
                }
                JSONObject result = runAsRoot(app, true, validTargets);
                if (!Thread.currentThread().isInterrupted()) {
                    store.edit().putString(BOOT_REPORT, result.toString()).apply();
                }
            }
            MAIN.post(() -> {
                refresh(app);
                notifyListeners();
                if (done != null) done.run();
            });
        });
    }

    private static JSONObject runAsRoot(Context context, boolean boot, List<String> targets) {
        File output = null;
        java.lang.Process process = null;
        try {
            File log = File.createTempFile("pairing-", ".log", context.getCacheDir());
            output = log;
            List<String> args = new ArrayList<>();
            args.add("/system/bin/app_process");
            args.add("/system/bin");
            args.add(PairingRootMain.class.getName());
            args.add(boot ? "boot" : "prepare");
            args.add(Integer.toString(Process.myUid() / 100_000));
            args.addAll(targets);
            StringBuilder shell = new StringBuilder("CLASSPATH=")
                    .append(quote(context.getApplicationInfo().sourceDir))
                    .append(" exec");
            for (String arg : args) shell.append(' ').append(quote(arg));
            process = new ProcessBuilder("su", "-c", shell.toString())
                    .redirectErrorStream(true).redirectOutput(log).start();
            if (!process.waitFor(100, TimeUnit.SECONDS)) return problem("timeout");
            String markerLine = null;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(log), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith(PairingRootMain.MARKER)) {
                        markerLine = line;
                        break;
                    }
                }
            }
            JSONObject parsed = markerLine == null ? null
                    : decode(markerLine.substring(PairingRootMain.MARKER.length()));
            if (parsed != null) return parsed;
            return problem(process.exitValue() == 0 ? "system_unavailable" : "root_required");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return problem("interrupted");
        } catch (IOException e) {
            return problem("root_required");
        } finally {
            if (process != null) process.destroyForcibly();
            if (output != null) output.delete();
        }
    }

    private static String quote(String arg) {
        return "'" + arg.replace("'", "'\"'\"'") + "'";
    }

    private static JSONObject problem(String cause) {
        JSONObject json = new JSONObject();
        try {
            json.put("problem", cause);
            json.put("checkedAt", System.currentTimeMillis());
        } catch (Exception ignored) {}
        return json;
    }

    private static JSONObject decode(String value) {
        if (value == null || value.isEmpty()) return null;
        try { return new JSONObject(value); } catch (Exception ignored) { return null; }
    }

    static List<JSONObject> rows(JSONObject obj) {
        if (obj == null) return Collections.emptyList();
        JSONArray records = obj.optJSONArray("rows");
        if (records == null) return Collections.emptyList();
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject item = records.optJSONObject(i);
            if (item != null) list.add(item);
        }
        return list;
    }
}
