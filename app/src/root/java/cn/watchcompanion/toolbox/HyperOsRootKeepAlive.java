package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Root shell runner for HyperOS PowerKeeper policy and cgroup.freeze inspection (Root edition only). */
final class HyperOsRootKeepAlive {
    static final KeepAliveEngine.CommandRunner SU_RUNNER = command -> {
        java.lang.Process proc = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        }
        try {
            if (!proc.waitFor(15, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("Root 命令执行超时");
            }
            return new KeepAliveEngine.CommandResult(proc.exitValue(), out.toString().trim());
        } finally {
            proc.destroyForcibly();
        }
    };

    private HyperOsRootKeepAlive() {}

    static List<KeepAliveEngine.PackageStatus> inspectRootStatus(Context context, Apps apps) throws Exception {
        return KeepAliveEngine.inspectStatus(context, apps, true, SU_RUNNER,
                KeepAliveEngine.currentUserId(), KeepAliveEngine.isXiaomiOrHyperOs(context));
    }

    static String applyHyperOsRootNoRestrict(Context context, Apps apps) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        int userId = KeepAliveEngine.currentUserId();
        String report = KeepAliveEngine.applyHyperOsRootNoRestrict(apps, SU_RUNNER, prefs, userId);
        ensureSelfHyperOsKeepAlive(context.getPackageName(), userId);
        return report;
    }

    static void ensureSelfHyperOsKeepAlive(String pkg, int userId) {
        if (!KeepAliveEngine.isValidPackageName(pkg)) return;
        try {
            SU_RUNNER.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " 10008 allow");
            SU_RUNNER.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " RUN_IN_BACKGROUND allow");
            SU_RUNNER.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " RUN_ANY_IN_BACKGROUND allow");
            SU_RUNNER.run("/system/bin/cmd deviceidle whitelist +" + pkg);
            SU_RUNNER.run("/system/bin/am set-standby-bucket --user " + userId + " " + pkg + " active");
            String where = "pkgName='" + pkg + "' AND userId=" + userId;
            char quote = '"';
            KeepAliveEngine.CommandResult existing = SU_RUNNER.run("content query --uri " + KeepAliveEngine.POWERKEEPER_URI
                    + " --projection pkgName:bgControl:userId --where " + quote + where + quote);
            if (KeepAliveEngine.parseBgControl(existing.output).isEmpty()) {
                SU_RUNNER.run("content insert --uri " + KeepAliveEngine.POWERKEEPER_URI
                        + " --bind pkgName:s:" + pkg
                        + " --bind userId:i:" + userId
                        + " --bind bgControl:s:" + KeepAliveEngine.POLICY_NO_RESTRICT);
            }
            SU_RUNNER.run("content update --uri " + KeepAliveEngine.POWERKEEPER_URI
                    + " --bind bgControl:s:" + KeepAliveEngine.POLICY_NO_RESTRICT
                    + " --where " + quote + where + quote);
        } catch (Exception ignored) {
        }
    }

    static String restoreHyperOsBackups(Context context, Apps apps) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        return KeepAliveEngine.restoreHyperOsBackups(apps, SU_RUNNER, prefs, KeepAliveEngine.currentUserId());
    }

    static String buildNotificationListenerCommand(ComponentName component, int userId, boolean enable) {
        if (component == null) throw new IllegalArgumentException("通知组件为空");
        String flattened = component.flattenToString();
        if (flattened == null || !flattened.matches("[A-Za-z0-9_.$:/]+")) {
            throw new IllegalArgumentException("通知组件名称非法");
        }
        return "cmd notification " + (enable ? "allow_listener" : "disallow_listener") + " " + flattened + " " + userId;
    }

    static String setNotificationListener(KeepAliveEngine.CommandRunner runner, int userId,
                                          ComponentName component, boolean enable) throws Exception {
        String command = buildNotificationListenerCommand(component, userId, enable);
        KeepAliveEngine.CommandResult outcome = runner.run(command);
        if (outcome.exitCode == 0) return "";
        return outcome.output.isEmpty() ? "Root 命令返回 " + outcome.exitCode : outcome.output;
    }

    static String setNotificationListenerWithRoot(Context context, Apps apps, String pkg,
                                                  ComponentName component, boolean enable) throws Exception {
        if (component == null || !PermissionRules.canMirror(pkg) || !pkg.equals(component.getPackageName())) {
            throw new SecurityException("通知组件与选择的应用不匹配");
        }
        PackageInfo installed = apps.installed(pkg);
        if (installed == null || !apps.trusted(installed)) {
            throw new SecurityException("应用未安装或签名待核对");
        }
        ServiceInfo service = context.getPackageManager().getServiceInfo(component, 0);
        if (!"android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(service.permission)) {
            throw new SecurityException("组件未声明通知读取服务");
        }
        String response = setNotificationListener(SU_RUNNER, KeepAliveEngine.currentUserId(), component, enable);
        if (Access.waitForListenerState(apps, component, enable)) return "";
        if (!response.isEmpty()) return response;
        return enable ? "系统未立即生效，请前往系统通知使用权确认" : "系统未立即关闭，请前往系统通知使用权确认";
    }
}
