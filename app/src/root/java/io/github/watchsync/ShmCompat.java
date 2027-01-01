package io.github.watchsync;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** API 102 port of the package-scoped behavior in SHM Unlocker 1.1.0, plus SHM Sleep Apnea & plugin capability hooks. */
final class ShmCompat {
    private static final String TAG = "WatchSync";
    private static final String MODEL = "SM-S928B";
    static final String SAMSUNG_MESSAGES_PACKAGE = "com.samsung.android.messaging";
    static final String CAPABILITY_SLEEP = "capability_sleep";
    static final String CAPABILITY_ECG = "capability_ecg";
    private static final String SHM_CAPABILITY_ENUM =
        "com.samsung.android.shealthmonitor.wearable.v2.wearable.wear.node.Capability";
    private static final String SHM_SLEEP_PROVIDER =
        "com.samsung.android.shealthmonitor.sleep.provider.SleepContentProvider";
    private static final String SHM_NO_COMPATIBLE_WATCH_CARD =
        "com.samsung.android.shealthmonitor.sleep.view.card.onboarding.NoCompatibleWatchCard";
    private static final String SHM_SELF_SELECTION_CARD =
        "com.samsung.android.shealthmonitor.sleep.view.card.onboarding.SelfSelectionCard";
    private static final Map<String, String> PROPERTIES = Map.ofEntries(
        Map.entry("ro.csc.countryiso_code", "SG"), Map.entry("ro.csc.sales_code", "XSP"),
        Map.entry("ro.product.manufacturer", "samsung"), Map.entry("ro.product.system.manufacturer", "samsung"),
        Map.entry("ro.product.vendor.manufacturer", "samsung"), Map.entry("ro.product.brand", "samsung"),
        Map.entry("ro.product.system.brand", "samsung"), Map.entry("ro.product.vendor.brand", "samsung"),
        Map.entry("ro.product.model", MODEL), Map.entry("ro.product.system.model", MODEL),
        Map.entry("ro.build.tags", "release-keys"));
    private static final Set<String> ROOT_FILES = Set.of("su", "busybox", "daemonsu", "magisk",
        "magiskpolicy", "ksud", "apd", "supolicy", "Superuser.apk", ".installed_su_daemon");
    private static final Set<String> ROOT_PACKAGES = Set.of("me.weishu.kernelsu", "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk", "io.github.huskydg.magisk", "me.bmax.apatch", "com.sukisu.ultra",
        "org.lsposed.manager", "org.lsposed.lspatch", "de.robv.android.xposed.installer", "eu.chainfire.supersu",
        "com.noshufou.android.su", "com.koushikdutta.superuser", "com.thirdparty.superuser",
        "com.yellowes.su", "com.zachspong.temprootremovejb", "com.ramdroid.appquarantine",
        "com.devadvance.rootcloak", "com.devadvance.rootcloak2", "com.formyhm.hideroot",
        "com.alex.hidemyroot", "com.amphoras.hidemyrootPremium", "rikka.shizuku", "moe.shizuku.privileged.api");
    private static final Set<String> REFRESHED = ConcurrentHashMap.newKeySet();
    private static final AtomicLong LAST_VERSION_PUSH = new AtomicLong();
    private static final String SHM_STATE_PREFS = "watchsync_shm_state";
    private static final String ECG_RESET_KEY = "ecg_pref_reset_0_9_2";
    private static final String[] WATCH_ECG_INFO_CLASSES = {"oj.c", "pj.b"};
    private static final String[] KEY_UTIL_CLASSES = {"ya.a"};
    private static final String SHM_DATA_KEY_UTIL = "com.samsung.android.shealthmonitor.util.d";
    private static final String SHM_MAIN_PREFS = "permanent_shared_preferences_main";
    private static final String SHM_DB_PASSWORD_KEY = "shealth_monitor_base_database_password";
    private static final ThreadLocal<Boolean> IN_KEY_UTIL = new ThreadLocal<>();
    private static volatile boolean keystoreRecoveryLogged;
    private static volatile Object lastCapabilityCompanion;
    private static volatile String lastCapabilityBtAddr;

    static String lastCapabilityBtAddress() {
        return lastCapabilityBtAddr;
    }

    static boolean isKeystoreDecryptFailure(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof javax.crypto.AEADBadTagException
                    || current instanceof javax.crypto.BadPaddingException
                    || current instanceof java.security.InvalidKeyException
                    || current instanceof java.security.KeyStoreException
                    || current instanceof android.security.KeyStoreException) {
                return true;
            }
            String name = current.getClass().getName();
            if (name.contains("AEADBadTagException") || name.contains("KeyStoreException")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static boolean quarantineUnreadableDatabases(File dbDir, long timestampMs) {
        if (dbDir == null || !dbDir.isDirectory()) return false;
        File[] files = dbDir.listFiles();
        if (files == null || files.length == 0) return false;
        File parent = dbDir.getParentFile();
        if (parent == null) return false;
        File backupDir = new File(parent, "databases_keystore_backup_" + timestampMs);
        boolean movedAny = false;
        for (File file : files) {
            String name = file.getName();
            if (!name.startsWith("RoomSHealthMonitor")) continue;
            if (!backupDir.exists() && !backupDir.mkdirs()) return movedAny;
            File dest = new File(backupDir, name);
            if (file.renameTo(dest)) {
                movedAny = true;
            }
        }
        return movedAny;
    }

    static String remapSleepCapability(String capability) {
        return CAPABILITY_SLEEP.equals(capability) ? CAPABILITY_ECG : capability;
    }

    static boolean isNonSamsungHost(String manufacturer) {
        return manufacturer == null || !"samsung".equalsIgnoreCase(manufacturer.trim());
    }

    static boolean shouldSpoofPluginVendor(boolean healthOn, boolean cameraCategoryOn, boolean smsOn) {
        return healthOn || cameraCategoryOn || smsOn;
    }

    static boolean shouldSpoofPluginVendor(boolean healthOn, boolean cameraCategoryOn, boolean smsOn,
                                           boolean nonSamsungHost) {
        return nonSamsungHost || shouldSpoofPluginVendor(healthOn, cameraCategoryOn, smsOn);
    }

    static boolean shouldSpoofDefaultSmsCapability(boolean smsOn) {
        return smsOn;
    }

    static boolean shouldSpoofDefaultSmsCapability(boolean smsOn, boolean nonSamsungHost) {
        return nonSamsungHost || shouldSpoofDefaultSmsCapability(smsOn);
    }

    static void patchCapabilityExchangeData(Map<Object, Object> data, boolean spoofVendor, boolean spoofSms) {
        if (data == null) return;
        if (spoofVendor) {
            data.put("vender", "samsung");
            Object csc = data.get("csc");
            String cscText = csc == null ? "" : csc.toString().trim();
            if (cscText.isEmpty() || "null".equalsIgnoreCase(cscText)) {
                data.put("csc", "CHC");
            }
            data.put("modelNumber", MODEL);
        }
        if (spoofSms) {
            data.put("defaultAppMessage", SAMSUNG_MESSAGES_PACKAGE);
        }
    }

    private static boolean spoofVendorEnabled(SharedPreferences prefs) {
        return shouldSpoofPluginVendor(
            Config.enabled(prefs, Config.HEALTH, false),
            Config.enabled(prefs, Config.CAMERA_CONTROL, false),
            Config.SyncCategory.MESSAGES.enabled(prefs),
            isNonSamsungHost(Build.MANUFACTURER));
    }

    private static boolean spoofSmsEnabled(SharedPreferences prefs) {
        return shouldSpoofDefaultSmsCapability(
            Config.SyncCategory.MESSAGES.enabled(prefs),
            isNonSamsungHost(Build.MANUFACTURER));
    }

    static void installPhone(WatchModule module, ClassLoader loader, Context app) {
        Map.of("BRAND", "samsung", "MANUFACTURER", "samsung", "MODEL", MODEL,
            "DEVICE", "e3q", "PRODUCT", "e3qxxx", "TAGS", "release-keys").forEach((field, value) ->
            WatchModule.safely("SHM Build." + field,
                () -> Reflect.field(Build.class, field).set(null, value)));
        WatchModule.safely("SHM regional properties", () -> {
            Class<?> props = Reflect.type(loader, "android.os.SystemProperties");
            for (Method method : props.getDeclaredMethods()) {
                if (!method.getName().equals("get") || method.getReturnType() != String.class
                        || method.getParameterCount() < 1 || method.getParameterTypes()[0] != String.class) continue;
                module.hook(method).intercept(chain -> {
                    String replacement = PROPERTIES.get((String) chain.getArg(0));
                    return replacement != null ? replacement : chain.proceed();
                });
            }
        });
        for (Method method : TelephonyManager.class.getDeclaredMethods()) {
            String name = method.getName();
            Object value = switch (name) {
                case "getNetworkCountryIso", "getSimCountryIso" -> "sg";
                case "getSimState" -> 5;
                case "getSimOperator" -> "52501";
                default -> null;
            };
            if (value != null && method.getParameterCount() <= 1) {
                WatchModule.safely("SHM " + name, () -> module.hook(method).intercept(chain -> value));
            }
        }
        WatchModule.safely("SHM app-local file checks", () ->
            module.hook(File.class.getMethod("exists")).intercept(chain ->
                ROOT_FILES.contains(((File) chain.getThisObject()).getName()) ? false : chain.proceed()));
        WatchModule.safely("SHM app-local command checks", () ->
            module.hook(Runtime.class.getMethod("exec", String[].class)).intercept(chain -> {
                String[] args = (String[]) chain.getArg(0);
                if (args != null && args.length >= 2 && args[0] != null
                        && args[0].endsWith("which") && "su".equals(args[1])) {
                    throw new IOException("Permission denied");
                }
                return chain.proceed();
            }));
        WatchModule.safely("SHM app-local package checks", () -> {
            Class<?> manager = Reflect.type(loader, "android.app.ApplicationPackageManager");
            for (Method method : manager.getDeclaredMethods()) {
                if (!method.getName().equals("getPackageInfo") || method.getParameterCount() != 2
                        || method.getParameterTypes()[0] != String.class) continue;
                module.hook(method).intercept(chain -> {
                    String pkg = (String) chain.getArg(0);
                    if (pkg != null && ROOT_PACKAGES.contains(pkg)) throw new PackageManager.NameNotFoundException(pkg);
                    return chain.proceed();
                });
            }
        });
        installSleepApneaPhoneUnlock(module, loader);
        installKeystoreRecovery(module, loader, app);
        installWatchUpdateBypass(module, loader, app);
    }

    private static void installKeystoreRecovery(WatchModule module, ClassLoader loader, Context app) {
        WatchModule.safely("SHM KeyUtil keystore recovery", () -> {
            for (String className : KEY_UTIL_CLASSES) {
                Class<?> keyUtil = SamsungHealthDevMode.loadOrNull(loader, className);
                if (keyUtil == null) continue;
                Method getSecureKey = null;
                for (Method candidate : keyUtil.getDeclaredMethods()) {
                    if (Modifier.isStatic(candidate.getModifiers())
                            && candidate.getParameterCount() == 0
                            && candidate.getReturnType() == byte[].class
                            && "b".equals(candidate.getName())) {
                        getSecureKey = candidate;
                        break;
                    }
                }
                if (getSecureKey == null) continue;
                getSecureKey.setAccessible(true);
                module.hook(getSecureKey).intercept(chain -> {
                    IN_KEY_UTIL.set(Boolean.TRUE);
                    try {
                        return chain.proceed();
                    } catch (Throwable error) {
                        if (!isKeystoreDecryptFailure(error)) throw error;
                        Log.w(TAG, "SHM: Keystore mismatch decrypting DB key; backing up unreadable DBs and regenerating key", error);
                        if (app != null) {
                            File dbFile = app.getDatabasePath("RoomSHealthMonitor.db");
                            if (dbFile != null) {
                                quarantineUnreadableDatabases(dbFile.getParentFile(), System.currentTimeMillis());
                            }
                            app.getSharedPreferences(SHM_MAIN_PREFS, Context.MODE_PRIVATE)
                                .edit()
                                .remove(SHM_DB_PASSWORD_KEY)
                                .commit();
                        }
                        return chain.proceed();
                    } finally {
                        IN_KEY_UTIL.remove();
                    }
                });
                break;
            }
        });
        WatchModule.safely("SHM DataKeyUtil decrypt fallback", () -> {
            Class<?> dataKeyUtil = SamsungHealthDevMode.loadOrNull(loader, SHM_DATA_KEY_UTIL);
            if (dataKeyUtil == null) return;
            Method decrypt = null;
            for (Method candidate : dataKeyUtil.getDeclaredMethods()) {
                if (Modifier.isStatic(candidate.getModifiers())
                        && "a".equals(candidate.getName())
                        && candidate.getParameterCount() == 1
                        && candidate.getParameterTypes()[0] == String.class
                        && candidate.getReturnType() == String.class) {
                    decrypt = candidate;
                    break;
                }
            }
            if (decrypt == null) return;
            decrypt.setAccessible(true);
            module.hook(decrypt).intercept(chain -> {
                try {
                    return chain.proceed();
                } catch (Throwable error) {
                    if (Boolean.TRUE.equals(IN_KEY_UTIL.get()) || !isKeystoreDecryptFailure(error)) {
                        throw error;
                    }
                    if (!keystoreRecoveryLogged) {
                        keystoreRecoveryLogged = true;
                        Log.w(TAG, "SHM: falling back to empty pref value after Keystore mismatch");
                    }
                    return "";
                }
            });
        });
    }

    // The phone reports a newer watch SHM version than the installed watch app,
    // which then refuses BP/ECG with "update to continue". Clamp every reported
    // version and clear the stale watch-side pref written before this fix.
    private static void installWatchUpdateBypass(WatchModule module, ClassLoader loader, Context app) {
        Class<?> wearableType;
        try {
            wearableType = Reflect.type(loader,
                "com.samsung.android.shealthmonitor.wearable.v2.common.WearableType");
        } catch (ClassNotFoundException e) {
            Log.w(TAG, "SHM wearable type unavailable", e);
            return;
        }
        WatchModule.safely("SHM ECG version clamp", () -> {
            Class<?> versionHelper = Reflect.type(loader, "gb.f");
            module.hook(Reflect.method(versionHelper, "d", wearableType)).intercept(chain -> "0");
        });
        WatchModule.safely("SHM BP version clamp", () -> {
            Class<?> versionHelper = Reflect.type(loader, "o9.g");
            module.hook(Reflect.method(versionHelper, "f", wearableType)).intercept(chain -> "0");
        });
        WatchModule.safely("SHM sleep version clamp", () -> {
            Class<?> sleepPrefs = Reflect.type(loader, "wf.e");
            module.hook(Reflect.method(sleepPrefs, "g", wearableType)).intercept(chain -> 0L);
        });
        WatchModule.safely("SHM force_update payload clamp", () -> {
            Class<?> builder = Reflect.type(loader, "hc.a");
            module.hook(Reflect.method(builder, "f")).intercept(chain -> {
                Object result = chain.proceed();
                if (result == null) return null;
                for (Field field : result.getClass().getDeclaredFields()) {
                    if (field.getType() != org.json.JSONObject.class) continue;
                    field.setAccessible(true);
                    if (field.get(result) instanceof org.json.JSONObject json
                            && json.has("app_version_code")) {
                        json.put("app_version_code", 0L);
                    }
                }
                return result;
            });
        });
        SharedPreferences state = app == null ? null
            : app.getSharedPreferences(SHM_STATE_PREFS, Context.MODE_PRIVATE);
        WatchModule.safely("SHM watch ECG prefs reset", () -> {
            if (state != null && state.getBoolean(ECG_RESET_KEY, false)) return;
            Class<?> info = null;
            for (String candidateName : WATCH_ECG_INFO_CLASSES) {
                info = SamsungHealthDevMode.loadOrNull(loader, candidateName);
                if (info != null) break;
            }
            if (info == null) return;
            Method execute = null;
            for (Method candidate : info.getDeclaredMethods()) {
                if (candidate.getName().equals("a") && candidate.getParameterCount() == 1
                        && candidate.getReturnType() == Object.class) {
                    execute = candidate;
                    break;
                }
            }
            if (execute == null) return;
            execute.setAccessible(true);
            Method target = execute;
            module.hook(target).intercept(chain -> {
                Object result = chain.proceed();
                if (result != null) {
                    WatchModule.safely("SHM patch ECG info response", () -> {
                        for (Field field : result.getClass().getDeclaredFields()) {
                            if (field.getType() != org.json.JSONObject.class) continue;
                            field.setAccessible(true);
                            if (field.get(result) instanceof org.json.JSONObject json
                                    && json.has("ecg_app_version")
                                    && (state == null || !state.getBoolean(ECG_RESET_KEY, false))) {
                                json.put("reset", true);
                                if (state != null) state.edit().putBoolean(ECG_RESET_KEY, true).apply();
                                Log.i(TAG, "SHM: requested one-time ECG pref reset on watch");
                            }
                        }
                    });
                }
                return result;
            });
        });
        WatchModule.safely("SHM push zero watch version on message", () -> {
            Class<?> receiver = Reflect.type(loader,
                "com.samsung.android.shealthmonitor.wearable.v2.wearable.wear.messenger.receiver.WearEventReceiver");
            Method onMessage = null;
            for (Method candidate : receiver.getDeclaredMethods()) {
                if (candidate.getName().equals("onMessageReceived")
                        && candidate.getParameterCount() == 1) {
                    onMessage = candidate;
                    break;
                }
            }
            if (onMessage == null) return;
            Method receive = onMessage;
            module.hook(receive).intercept(chain -> {
                Object result = chain.proceed();
                pushZeroWatchVersion(module, loader, wearableType);
                return result;
            });
        });
    }

    private static void pushZeroWatchVersion(WatchModule module, ClassLoader loader, Class<?> wearableType) {
        long now = android.os.SystemClock.elapsedRealtime();
        long last = LAST_VERSION_PUSH.get();
        if (now - last < 1000L || now < last) return;
        if (!LAST_VERSION_PUSH.compareAndSet(last, now)) return;
        WatchModule.safely("SHM push ECG version zero", () -> {
            Class<?> controller = Reflect.type(loader, "la.a");
            var constructor = controller.getDeclaredConstructor(int.class);
            constructor.setAccessible(true);
            Method f0 = Reflect.method(controller, "f0");
            f0.invoke(constructor.newInstance(1));
        });
        WatchModule.safely("SHM push BP version zero", () -> {
            Class<?> controller = Reflect.type(loader, "la.a");
            var constructor = controller.getDeclaredConstructor(int.class);
            constructor.setAccessible(true);
            Method f0 = Reflect.method(controller, "f0");
            f0.invoke(constructor.newInstance(0));
        });
    }

    private static void installSleepApneaPhoneUnlock(WatchModule module, ClassLoader loader) {
        WatchModule.safely("SHM Sleep Apnea capability remap", () -> {
            Class<?> capEnum = Class.forName(SHM_CAPABILITY_ENUM, true, loader);
            Object[] constants = capEnum.getEnumConstants();
            if (constants == null) return;
            for (Object constant : constants) {
                if (!"SLEEP".equals(((Enum<?>) constant).name())) continue;
                for (Field field : capEnum.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) continue;
                    field.setAccessible(true);
                    Object current = field.get(constant);
                    if (current instanceof String cap) {
                        String remapped = remapSleepCapability(cap);
                        if (!cap.equals(remapped)) {
                            field.set(constant, remapped);
                            Log.i(TAG, "SHM: remapped Capability.SLEEP from " + cap + " to " + remapped);
                        }
                    }
                }
            }
        });
        WatchModule.safely("SHM Sleep Apnea content provider", () -> {
            Class<?> provider = Reflect.type(loader, SHM_SLEEP_PROVIDER);
            for (Method method : provider.getDeclaredMethods()) {
                if (method.getReturnType() != boolean.class || method.getParameterCount() != 0) continue;
                if ("onCreate".equals(method.getName())) continue;
                module.hook(method).intercept(chain -> Boolean.TRUE);
            }
        });
        WatchModule.safely("SHM Sleep Apnea onboarding card unlock", () -> {
            Class<?> noWatchCard = Reflect.type(loader, SHM_NO_COMPATIBLE_WATCH_CARD);
            Class<?> selfSelectionCard = Reflect.type(loader, SHM_SELF_SELECTION_CARD);
            Method showConnecting = findSingleBoolVoidMethod(selfSelectionCard);
            Method setVisibility = View.class.getDeclaredMethod("setVisibility", int.class);
            module.hook(setVisibility).intercept(chain -> {
                Object target = chain.getThisObject();
                if (noWatchCard.isInstance(target) && Integer.valueOf(View.VISIBLE).equals(chain.getArg(0))) {
                    View card = (View) target;
                    revealSiblingSelfSelectionCard(card, selfSelectionCard, showConnecting);
                    return chain.proceed(new Object[]{View.GONE});
                }
                return chain.proceed();
            });
            if (showConnecting != null) {
                module.hook(showConnecting).intercept(chain -> {
                    Object result = chain.proceed();
                    if (Boolean.TRUE.equals(chain.getArg(0)) && chain.getThisObject() instanceof View view) {
                        view.postDelayed(() -> WatchModule.safely("SHM Sleep Apnea unlock spinner timeout", () -> {
                            if (view.isAttachedToWindow()) {
                                showConnecting.invoke(view, false);
                            }
                        }), 2500L);
                    }
                    return result;
                });
            }
        });
    }

    private static Method findSingleBoolVoidMethod(Class<?> cls) {
        for (Method m : cls.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers())
                    && m.getReturnType() == void.class
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == boolean.class) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static void revealSiblingSelfSelectionCard(View noWatchCard, Class<?> selfSelectionCard,
                                                       Method showConnecting) {
        WatchModule.safely("SHM Sleep Apnea reveal SelfSelectionCard", () -> {
            ViewParent parent = noWatchCard.getParent();
            if (!(parent instanceof ViewGroup group)) return;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (selfSelectionCard.isInstance(child)) {
                    child.setVisibility(View.VISIBLE);
                    if (showConnecting != null) showConnecting.invoke(child, false);
                }
            }
        });
    }

    static void refreshPluginCapability() {
        Object companion = lastCapabilityCompanion;
        String address = lastCapabilityBtAddr;
        if (companion == null || address == null || address.isEmpty()) return;
        WatchModule.safely("refresh plugin capability exchange", () ->
            Reflect.invoke(companion, "requestCapabilityExchange", new Class<?>[]{String.class}, address));
    }

    @SuppressWarnings("unchecked")
    static void installPlugin(WatchModule module, ClassLoader loader, SharedPreferences prefs) {
        WatchModule.safely("SHM watch capability vendor", () -> {
            Class<?> message = Reflect.type(loader,
                "com.samsung.android.companionservice.capability.CapabilityExchangeMessage");
            var constructor = message.getDeclaredConstructor(Context.class, String.class);
            module.hook(constructor).intercept(chain -> {
                Object result = chain.proceed();
                WatchModule.safely("SHM capability record", () -> {
                    Object data = Reflect.invoke(chain.getThisObject(), "getData", new Class<?>[0]);
                    if (data instanceof Map<?, ?> map) {
                        patchCapabilityExchangeData((Map<Object, Object>) map,
                            spoofVendorEnabled(prefs), spoofSmsEnabled(prefs));
                    }
                });
                return result;
            });
            WatchModule.safely("plugin capability sender patch", () -> {
                Class<?> sender = Reflect.type(loader,
                    "com.samsung.android.companionservice.capability.CapabilityExchangeSender");
                Method setMessage = Reflect.method(sender, "setCapabilityMessage", message, int.class);
                module.hook(setMessage).intercept(chain -> {
                    WatchModule.safely("patch capability exchange payload", () -> {
                        Object msg = chain.getArg(0);
                        if (msg == null) return;
                        Object data = Reflect.invoke(msg, "getData", new Class<?>[0]);
                        if (data instanceof Map<?, ?> map) {
                            patchCapabilityExchangeData((Map<Object, Object>) map,
                                spoofVendorEnabled(prefs), spoofSmsEnabled(prefs));
                        }
                    });
                    return chain.proceed();
                });
            });
        });
        WatchModule.safely("SHM watch capability refresh", () -> {
            Class<?> companion = Reflect.type(loader, "com.samsung.android.companionservice.service.CapabilityCompanion");
            Class<?> watch = Reflect.type(loader, "com.google.android.libraries.wear.companion.watch.Watch");
            Class<?> state = Reflect.type(loader, "com.google.android.libraries.wear.companion.watch.ConnectionState");
            module.hook(Reflect.method(companion, "onConnectionStateChanged", watch, state)).intercept(chain -> {
                Object result = chain.proceed();
                WatchModule.safely("SHM refresh companion capability", () -> {
                    Object connection = chain.getArg(1);
                    if (connection == null || !Boolean.TRUE.equals(Reflect.invoke(connection,
                            "isConnected", new Class<?>[0]))) return;
                    Object instance = chain.getThisObject();
                    String address = (String) Reflect.get(instance, "mLastestConnectedBtAddr");
                    if (address != null && !address.isEmpty()) {
                        lastCapabilityCompanion = instance;
                        lastCapabilityBtAddr = address;
                        if (spoofVendorEnabled(prefs) && REFRESHED.add(address)) {
                            Reflect.invoke(instance, "requestCapabilityExchange", new Class<?>[]{String.class}, address);
                        }
                    }
                });
                return result;
            });
        });
    }
}
