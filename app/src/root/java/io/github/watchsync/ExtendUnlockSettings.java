package io.github.watchsync;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class ExtendUnlockSettings {
    private static final String GOOGLE_PLAY_SERVICES = "com.google.android.gms";
    private static final String GOOGLE_ENTRY = "com.google.android.gms.trustagent.TrustAgentSearchEntryPointActivity";
    private static final String GOOGLE_COMPONENT = GOOGLE_PLAY_SERVICES + "/" + GOOGLE_ENTRY;
    private static final byte[] GOOGLE_CERTIFICATE = decodeHex(PairingPolicy.GOOGLE_SIGNER);

    private ExtendUnlockSettings() {}

    private static byte[] decodeHex(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }

    static boolean screenLockSet(Context context) {
        KeyguardManager km = context.getSystemService(KeyguardManager.class);
        return km != null && km.isDeviceSecure();
    }

    private static boolean hasGooglePlayServices(Context context) {
        PackageInfo info = Config.info(context, GOOGLE_PLAY_SERVICES);
        return info != null
                && info.applicationInfo != null
                && info.applicationInfo.enabled
                && context.getPackageManager().hasSigningCertificate(
                        GOOGLE_PLAY_SERVICES, GOOGLE_CERTIFICATE, PackageManager.CERT_INPUT_SHA256);
    }

    static boolean hasGoogleEntry(Context context) {
        if (!hasGooglePlayServices(context)) return false;
        ComponentName component = new ComponentName(GOOGLE_PLAY_SERVICES, GOOGLE_ENTRY);
        try {
            ActivityInfo activity = context.getPackageManager()
                    .getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0));
            return activity.enabled && activity.applicationInfo != null && activity.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    static boolean canOpenViaSystemUi(Context context, boolean systemUiScoped) {
        return systemUiScoped && hasGoogleEntry(context);
    }

    static boolean openViaSystemUi(Context context) {
        try {
            Intent intent = new Intent(ExtendUnlockHook.ACTION_WAKE_TRUST_AGENT).setPackage(Config.SYSTEM_UI);
            context.sendBroadcast(intent);
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    static boolean openViaRoot(Context context) {
        if (!hasGoogleEntry(context)) return false;
        Process proc = null;
        try {
            int userId = android.os.Process.myUid() / 100_000;
            proc = new ProcessBuilder("su", "-c", "am start --user " + userId + " -n " + GOOGLE_COMPONENT)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return false;
            }
            String text = output.toString();
            return proc.exitValue() == 0 && text.contains("Starting:")
                    && !text.contains("Error:") && !text.contains("Exception");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (proc != null) proc.destroy();
        }
    }

    static boolean canOpenDirectly(Context context) {
        return directIntent(context) != null;
    }

    private static Intent directIntent(Context context) {
        if (!hasGooglePlayServices(context)) return null;
        ComponentName component = new ComponentName(GOOGLE_PLAY_SERVICES, GOOGLE_ENTRY);
        ActivityInfo activity;
        try {
            activity = context.getPackageManager()
                    .getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0));
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return null;
        }
        if (!activity.exported || !activity.enabled || activity.applicationInfo == null || !activity.applicationInfo.enabled) {
            return null;
        }
        if (activity.permission != null
                && context.checkSelfPermission(activity.permission) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        return new Intent().setComponent(component);
    }

    static boolean openDirectly(Activity activity) {
        Intent intent = directIntent(activity);
        return intent != null && launch(activity, intent);
    }

    static boolean openScreenLockSettings(Activity activity) {
        return openSystemSettings(activity, DevicePolicyManager.ACTION_SET_NEW_PASSWORD)
                || openSecuritySettings(activity);
    }

    static boolean openSecuritySettings(Activity activity) {
        return openSystemSettings(activity, Settings.ACTION_SECURITY_SETTINGS);
    }

    private static boolean openSystemSettings(Activity activity, String action) {
        Intent intent = new Intent(action);
        long flags = PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY;
        ResolveInfo resolved = activity.getPackageManager()
                .resolveActivity(intent, PackageManager.ResolveInfoFlags.of(flags));
        if (resolved == null || resolved.activityInfo == null) return false;
        return launch(activity, intent.setClassName(resolved.activityInfo.packageName, resolved.activityInfo.name));
    }

    private static boolean launch(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }
}
