package io.github.watchsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.json.JSONObject;

/** Routes Fusion Device Center's find-watch action to the Galaxy Watch find service. */
final class WatchFindBridge {
    private static final String TAG = "WatchSync";
    static final long REPLY_TIMEOUT_MS = 4_000L;
    static final String FMW_PATH = "/w_apps_find_my_watch";
    static final String STF_PATH = "/w_stf";
    private static final String FMW_RECEIVER = "com.samsung.android.companionservice.fmw.managers.FMWMessageReceiver";
    private static final String STF_RECEIVER = "com.samsung.android.companionapps.stfinder.sync.STFSyncService";
    private static volatile Pending pending;
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "WatchFindBridge");
        thread.setDaemon(true);
        return thread;
    });

    private WatchFindBridge() { }

    interface Sender {
        Object send(String node, String path, byte[] data) throws Exception;
    }

    record Target(String node, String path, String uid) {
        byte[] message(boolean start) throws Exception {
            JSONObject message = new JSONObject();
            if (FMW_PATH.equals(path)) {
                message.put("msg_id", start ? "fmw-startalert-req" : "fmw-stopalert-req");
            } else {
                message.put("msg_id", start ? "stf_startalert_req" : "stf_stopalert_req");
                message.put("deviceId", uid);
            }
            return message.toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    private record Pending(Target target, boolean start, CompletableFuture<Boolean> reply) { }

    static Target target(Object nodes, Function<Object, String> nodeId, boolean local, String uid) {
        if (!(nodes instanceof Collection<?> connected) || connected.size() != 1) return null;
        String node = nodeId.apply(connected.iterator().next());
        if (node == null || node.isBlank()) return null;
        if (local) return new Target(node, FMW_PATH, "");
        return uid == null || uid.isBlank() ? null : new Target(node, STF_PATH, uid);
    }

    static void receive(String source, String path, byte[] data) {
        Pending request = pending;
        if (request == null || !request.target.node.equals(source) || !request.target.path.equals(path)
                || data == null || data.length == 0 || data.length > 8192) return;
        try {
            JSONObject message = new JSONObject(new String(data, StandardCharsets.UTF_8));
            String id = message.optString("msg_id");
            boolean local = FMW_PATH.equals(path);
            if (!local && !request.target.uid.equals(message.optString("deviceId"))) return;
            String expected = local ? (request.start ? "fmw-startalert-rsp" : "fmw-stopalert-rsp")
                : (request.start ? "stf_startalert_rsp" : "stf_stopalert_rsp");
            if (expected.equals(id) && message.opt("result") instanceof Boolean success) {
                request.reply.complete(success);
            } else if ((local ? "fmw-finishalert-req" : "stf_finishalert_req").equals(id)) {
                request.reply.complete(!request.start);
            }
        } catch (org.json.JSONException ignored) { }
    }

    private static boolean observe(WatchModule module, ClassLoader loader, WearWire wire, String receiver) {
        try {
            Class<?> type = Reflect.type(loader, receiver);
            module.hook(Reflect.method(type, "onMessageReceived", wire.messageEvent())).intercept(chain -> {
                if (pending != null) {
                    WatchModule.safely("read watch find reply", () -> {
                        Object event = chain.getArg(0);
                        receive((String) Reflect.invoke(event, "getSourceNodeId", new Class<?>[0]),
                            (String) Reflect.invoke(event, "getPath", new Class<?>[0]),
                            (byte[]) Reflect.invoke(event, "getData", new Class<?>[0]));
                    });
                }
                return chain.proceed();
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static String watchUid(ClassLoader loader) {
        try {
            Class<?> prefType = Reflect.type(loader,
                "com.samsung.android.companionapps.stfinder.utils.STFPrefUtils");
            Object instance = prefType.getMethod("getInstance").invoke(null);
            Method connectingWith = prefType.getMethod("getConnectingWith");
            Object uid = connectingWith.invoke(instance);
            if (!(uid instanceof String text) || text.isEmpty()) {
                uid = prefType.getMethod("getLastConnectedDeviceID").invoke(instance);
            }
            return uid instanceof String text ? text : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    static boolean exchange(Target target, boolean start, long deadline, Sender sender) throws Exception {
        if (target == null || SystemClock.elapsedRealtime() >= deadline) return false;
        Pending request = new Pending(target, start, new CompletableFuture<>());
        boolean stopUnconfirmed = start;
        pending = request;
        try {
            if (sender.send(target.node, target.path, target.message(start)) == null) return false;
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0) return false;
            boolean success = request.reply.get(remaining, TimeUnit.MILLISECONDS);
            stopUnconfirmed = false;
            Log.i(TAG, "Fusion find path=" + target.path + " start=" + start + " reply=" + success);
            return success;
        } catch (TimeoutException timeout) {
            Log.w(TAG, "Fusion find path=" + target.path + " start=" + start + " no reply");
            return false;
        } finally {
            pending = null;
            if (stopUnconfirmed) sender.send(target.node, target.path, target.message(false));
        }
    }

    private static boolean sendFind(Context app, ClassLoader loader, WearWire wire, SharedPreferences prefs,
                                    boolean local, boolean start, long issued) {
        if (prefs == null || !prefs.getBoolean(Config.XIAOMI_DEVICE_CENTER, false)) return false;
        try {
            wire.bind(app);
            Target target = target(wire.connectedNodes(), wire::nodeId, local, local ? "" : watchUid(loader));
            if (target == null) Log.w(TAG, "Fusion find: no unambiguous watch target");
            return exchange(target, start, issued + REPLY_TIMEOUT_MS, wire::send);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "Unable to send watch find request", failure);
            return false;
        }
    }

    private static void drain(Context app, ClassLoader loader, WearWire wire, SharedPreferences prefs, boolean local) {
        WORKER.execute(() -> WatchModule.safely("process watch find command", () -> {
            while (true) {
                Bundle command;
                try {
                    command = SyncProvider.call(app, "watch_find_take", null, null);
                } catch (RuntimeException unavailable) {
                    return;
                }
                String id = command == null ? null : command.getString("id");
                if (id == null) return;
                boolean start = command.getBoolean("start", true);
                boolean ok = sendFind(app, loader, wire, prefs, local, start, command.getLong("time"));
                Bundle result = new Bundle();
                result.putBoolean("ok", ok);
                try {
                    SyncProvider.call(app, "watch_find_result", id, result);
                } catch (RuntimeException ignored) { }
            }
        }));
    }

    static void install(WatchModule module, Context app, ClassLoader loader, SharedPreferences prefs) {
        if (!INSTALLED.compareAndSet(false, true)) return;
        WearWire wire = WearWire.of(loader);
        boolean local = observe(module, loader, wire, FMW_RECEIVER);
        if (!local && !observe(module, loader, wire, STF_RECEIVER)) {
            throw new IllegalStateException("No watch find reply receiver");
        }
        try {
            wire.bind(app);
        } catch (Throwable ignored) { }
        try {
            ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override public void onChange(boolean selfChange) {
                    drain(app, loader, wire, prefs, local);
                }
            };
            app.getContentResolver().registerContentObserver(SyncProvider.WATCH_FIND_EVENT, false, observer);
        } catch (RuntimeException failure) {
            Log.d(TAG, "Unable to observe watch find commands", failure);
        }
        drain(app, loader, wire, prefs, local);
    }
}
