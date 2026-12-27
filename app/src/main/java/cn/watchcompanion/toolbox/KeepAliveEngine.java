package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Background keep-alive inspection and policy configuration engine:
 * - Standard Android battery optimization whitelist status (no root)
 * - Xiaomi / HyperOS PowerKeeper policy query, backup, noRestrict apply, readback verification, and restore (Root)
 * - Real-time Linux cgroup v2 freeze state inspection (Root)
 */
final class KeepAliveEngine {
    static final String PREF_BACKUP_PREFIX = "hyperos.bgControl.backup.";
    static final String POWERKEEPER_PKG = "com.miui.powerkeeper";
    static final String POWERKEEPER_URI = "content://com.miui.powerkeeper.configure/userTable";
    static final String POLICY_NO_RESTRICT = "noRestrict";

    private static final Pattern PKG_PATTERN = Pattern.compile("^[a-zA-Z0-9._]{3,128}$");
    private static final Pattern POLICY_VALUE_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{1,40}$");
    private static final Pattern BG_CONTROL_PATTERN = Pattern.compile("\\bbgControl=([A-Za-z0-9_]+)");

    interface CommandRunner {
        CommandResult run(String command) throws IOException, InterruptedException;
    }

    static final class CommandResult {
        final int exitCode;
        final String output;

        CommandResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }
    }

    enum FreezeState {
        UNKNOWN("未检测"),
        NOT_RUNNING("未运行"),
        ACTIVE("运行中（未冻结）"),
        FROZEN("已冻结");

        final String labelZh;

        FreezeState(String labelZh) {
            this.labelZh = labelZh;
        }
    }

    static final class PackageStatus {
        final String packageName;
        final String title;
        final boolean installed;
        final Boolean batteryWhitelisted;
        final String powerKeeperPolicy;
        final FreezeState freezeState;
        final HyperOsAccess hyperOsAccess;

        PackageStatus(String packageName, String title, boolean installed, Boolean batteryWhitelisted,
                      String powerKeeperPolicy, FreezeState freezeState, HyperOsAccess hyperOsAccess) {
            this.packageName = packageName;
            this.title = title;
            this.installed = installed;
            this.batteryWhitelisted = batteryWhitelisted;
            this.powerKeeperPolicy = powerKeeperPolicy == null ? "" : powerKeeperPolicy;
            this.freezeState = freezeState == null ? FreezeState.UNKNOWN : freezeState;
            this.hyperOsAccess = hyperOsAccess;
        }

        String policyLabel() {
            return formatPolicyLabel(powerKeeperPolicy);
        }

        String freezeLabel() {
            return freezeState.labelZh;
        }
    }

    private KeepAliveEngine() {}

    static boolean isValidPackageName(String pkg) {
        return pkg != null && PKG_PATTERN.matcher(pkg).matches() && pkg.contains(".") && !pkg.contains("..");
    }

    static boolean isAllowedPackage(String pkg) {
        return isValidPackageName(pkg) && PermissionRules.supports(pkg);
    }

    static boolean isValidPolicyValue(String value) {
        return value != null && POLICY_VALUE_PATTERN.matcher(value).matches();
    }

    static int currentUserId() {
        return Process.myUid() / 100000;
    }

    static List<String> targetPackages(Apps apps, boolean includeHealth) {
        List<String> result = new ArrayList<>();
        addIfInstalled(apps, result, Catalog.OS);
        addIfInstalled(apps, result, Catalog.WEAR);
        for (String id : apps.ids()) {
            if (Catalog.plugin(id)) addIfInstalled(apps, result, id);
        }
        if (includeHealth) addIfInstalled(apps, result, Catalog.HEALTH);
        return result;
    }

    private static void addIfInstalled(Apps apps, List<String> target, String id) {
        if (!isAllowedPackage(id)) return;
        if (apps.installed(id) != null && !target.contains(id)) {
            target.add(id);
        }
    }

    static boolean isXiaomiOrHyperOs(Context context) {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String brand = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(Locale.ROOT);
        if (isXiaomiToken(manufacturer) || isXiaomiToken(brand)) {
            return true;
        }
        if (context != null) {
            try {
                context.getPackageManager().getPackageInfo(POWERKEEPER_PKG, 0);
                return true;
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                return false;
            }
        }
        return false;
    }

    private static boolean isXiaomiToken(String token) {
        return "xiaomi".equals(token) || "redmi".equals(token) || "poco".equals(token);
    }

    static boolean isIgnoringBatteryOptimizations(Context context, String pkg) {
        return Boolean.TRUE.equals(batteryWhitelistStatus(context, pkg));
    }

    static Boolean batteryWhitelistStatus(Context context, String pkg) {
        if (context == null || !isValidPackageName(pkg)) return null;
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return power == null ? null : power.isIgnoringBatteryOptimizations(pkg);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String formatPolicyLabel(String policy) {
        if (policy == null || policy.isEmpty()) return "未读取";
        switch (policy) {
            case "noRestrict": return "无限制";
            case "miuiAuto": return "智能限制";
            case "miuiOptimization": return "省电优化";
            case "restrictBg": return "禁止后台";
            default: return policy;
        }
    }

    static String parseBgControl(String contentQueryOutput) {
        if (contentQueryOutput == null || contentQueryOutput.isEmpty()) return "";
        Matcher matcher = BG_CONTROL_PATTERN.matcher(contentQueryOutput);
        return matcher.find() ? matcher.group(1) : "";
    }

    static FreezeState parseCgroupFreeze(String freezeOutput) {
        if (freezeOutput == null) return FreezeState.UNKNOWN;
        String trimmed = freezeOutput.trim();
        if (trimmed.isEmpty()) return FreezeState.NOT_RUNNING;
        boolean sawZero = false;
        for (String raw : trimmed.split("\\r?\\n")) {
            String line = raw.trim();
            if ("1".equals(line)) return FreezeState.FROZEN;
            if ("0".equals(line)) sawZero = true;
        }
        return sawZero ? FreezeState.ACTIVE : FreezeState.UNKNOWN;
    }

    static boolean hasBackups(Context context) {
        return !readBackups(context.getSharedPreferences("watch", Context.MODE_PRIVATE)).isEmpty();
    }

    static Map<String, String> readBackups(SharedPreferences prefs) {
        Map<String, String> backups = new LinkedHashMap<>();
        if (prefs == null) return backups;
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key != null && key.startsWith(PREF_BACKUP_PREFIX) && value instanceof String) {
                String pkg = key.substring(PREF_BACKUP_PREFIX.length());
                String policy = (String) value;
                if (isAllowedPackage(pkg) && isValidPolicyValue(policy)) {
                    backups.put(pkg, policy);
                }
            }
        }
        return backups;
    }

    static List<PackageStatus> inspectStatus(Context context, Apps apps, boolean queryRoot) throws Exception {
        if (queryRoot && EditionCapabilities.isRootKeepAliveSupported()) {
            return EditionCapabilities.inspectRootStatus(context, apps);
        }
        return inspectStatus(context, apps, false, null, currentUserId(), false);
    }

    static List<String> statusTargets(Apps apps, boolean hyperOs) {
        List<String> targets = targetPackages(apps, true);
        if (hyperOs && apps.installed(Catalog.MONITOR) != null) targets.add(Catalog.MONITOR);
        return targets;
    }

    static List<PackageStatus> inspectStatus(Context context, Apps apps, boolean queryRoot,
                                             CommandRunner runner, int userId, boolean queryPowerKeeper) throws Exception {
        List<String> targets = statusTargets(apps, queryRoot && queryPowerKeeper);
        if (queryRoot) {
            ensureRootAvailable(runner);
        }
        List<PackageStatus> statuses = new ArrayList<>();
        for (String pkg : targets) {
            PackageInfo info = apps.installed(pkg);
            boolean installed = info != null;
            Boolean whitelisted = installed ? batteryWhitelistStatus(context, pkg) : null;
            String policy = "";
            HyperOsAccess access = null;
            FreezeState freeze = FreezeState.UNKNOWN;
            if (installed && queryRoot) {
                if (queryPowerKeeper) {
                    try {
                        policy = queryBgControl(runner, pkg, userId);
                    } catch (IOException | SecurityException unavailable) { }
                    try {
                        CommandResult result = runner.run("/system/bin/cmd appops get --user " + userId + " " + pkg);
                        access = new HyperOsAccess(result.exitCode == 0 ? result.output : "");
                    } catch (IOException | SecurityException unavailable) {
                        access = new HyperOsAccess("");
                    }
                }
                int uid = info.applicationInfo == null ? -1 : info.applicationInfo.uid;
                if (uid > 0) {
                    try {
                        freeze = queryCgroupFreeze(runner, uid);
                    } catch (IOException | SecurityException unavailable) { }
                }
            }
            statuses.add(new PackageStatus(pkg, apps.title(pkg), installed, whitelisted, policy, freeze, access));
        }
        return statuses;
    }

    static String applyHyperOsRootNoRestrict(Context context, Apps apps) throws Exception {
        return EditionCapabilities.applyHyperOsRootNoRestrict(context, apps);
    }

    static String applyHyperOsRootNoRestrict(Apps apps, CommandRunner runner,
                                             SharedPreferences prefs, int userId) throws Exception {
        List<String> targets = targetPackages(apps, true);
        if (targets.isEmpty()) {
            return "未检测到已安装的配对组件，请先在应用更新页安装配套应用。";
        }
        ensureRootAvailable(runner);
        StringBuilder report = new StringBuilder();
        for (String pkg : targets) {
            if (!isAllowedPackage(pkg)) continue;
            report.append(apps.title(pkg)).append('\n');
            if (Catalog.plugin(pkg) && !apps.trusted(apps.installed(pkg))) {
                report.append("  插件签名未确认，已跳过\n\n");
                continue;
            }
            String previous;
            try {
                previous = queryBgControl(runner, pkg, userId);
            } catch (IOException | SecurityException unavailable) {
                report.append("  原省电策略未能核验，已跳过\n\n");
                continue;
            }
            String backupKey = PREF_BACKUP_PREFIX + pkg;
            if (!backupPolicy(prefs, pkg, previous)) {
                report.append("  原省电策略备份失败，已跳过\n\n");
                continue;
            }
            String where = "pkgName='" + pkg + "' AND userId=" + userId;
            if (previous.isEmpty()) {
                runner.run("content insert --uri " + POWERKEEPER_URI
                        + " --bind pkgName:s:" + pkg
                        + " --bind userId:i:" + userId
                        + " --bind bgControl:s:" + POLICY_NO_RESTRICT);
            }
            if (!POLICY_NO_RESTRICT.equals(previous)) {
                runner.run("content update --uri " + POWERKEEPER_URI
                        + " --bind bgControl:s:" + POLICY_NO_RESTRICT
                        + " --where \"" + where + "\"");
            }
            String verified = verifyBgControl(runner, pkg, userId, POLICY_NO_RESTRICT);
            if (POLICY_NO_RESTRICT.equals(verified)) {
                String fromText = previous.isEmpty() || POLICY_NO_RESTRICT.equals(previous) ? ""
                        : "（原：" + formatPolicyLabel(prefs.getString(backupKey, previous)) + "，已备份）";
                report.append("  HyperOS 省电策略 · 已设为无限制").append(fromText).append('\n');
            } else {
                String actual = verified.isEmpty() ? "未读取到记录" : formatPolicyLabel(verified);
                report.append("  HyperOS 省电策略 · 回读未生效（当前：").append(actual).append("）\n");
            }
            String stdResult = applyStandardKeepAliveViaRunner(runner, pkg, userId);
            report.append("  Android 后台保活 · ").append(stdResult.isEmpty() ? "已配置" : stdResult).append("\n\n");
        }
        return report.toString().trim();
    }

    static String restoreHyperOsBackups(Context context, Apps apps) throws Exception {
        return EditionCapabilities.restoreHyperOsBackups(context, apps);
    }

    static String restoreHyperOsBackups(Apps apps, CommandRunner runner,
                                        SharedPreferences prefs, int userId) throws Exception {
        Map<String, String> backups = readBackups(prefs);
        if (backups.isEmpty()) {
            return "当前没有需要恢复的 HyperOS 省电策略备份。";
        }
        ensureRootAvailable(runner);
        StringBuilder report = new StringBuilder();
        for (Map.Entry<String, String> entry : backups.entrySet()) {
            String pkg = entry.getKey();
            String original = entry.getValue();
            if (!isAllowedPackage(pkg) || !isValidPolicyValue(original)) continue;
            report.append(apps.title(pkg)).append('\n');
            String where = "pkgName='" + pkg + "' AND userId=" + userId;
            runner.run("content update --uri " + POWERKEEPER_URI
                    + " --bind bgControl:s:" + original
                    + " --where \"" + where + "\"");
            String verified = verifyBgControl(runner, pkg, userId, original);
            if (original.equals(verified)) {
                prefs.edit().remove(PREF_BACKUP_PREFIX + pkg).apply();
                report.append("  HyperOS 省电策略 · 已恢复为").append(formatPolicyLabel(original)).append("\n\n");
            } else {
                String actual = verified.isEmpty() ? "未读取到记录" : formatPolicyLabel(verified);
                report.append("  HyperOS 省电策略 · 恢复回读不一致（当前：").append(actual).append("）\n\n");
            }
        }
        return report.toString().trim();
    }

    static boolean backupPolicy(SharedPreferences prefs, String pkg, String previous) {
        if (previous.isEmpty() || POLICY_NO_RESTRICT.equals(previous)) return true;
        String key = PREF_BACKUP_PREFIX + pkg;
        if (prefs.contains(key)) return readBackups(prefs).containsKey(pkg);
        return prefs.edit().putString(key, previous).commit();
    }

    static void ensureRootAvailable(CommandRunner runner) throws IOException, InterruptedException {
        CommandResult check = runner.run("id -u");
        if (check.exitCode != 0 || !"0".equals(check.output.trim())) {
            throw new IOException("Root 权限不可用或已被拒绝，请先在 Magisk / KernelSU / APatch 中授予 Root 权限");
        }
    }

    static String queryBgControl(CommandRunner runner, String pkg, int userId)
            throws IOException, InterruptedException {
        String cmd = "content query --uri " + POWERKEEPER_URI
                + " --projection pkgName:bgControl:userId"
                + " --where \"pkgName='" + pkg + "' AND userId=" + userId + "\"";
        CommandResult res = runner.run(cmd);
        if (res.exitCode != 0) throw new IOException("未能读取 HyperOS 省电策略");
        return checkedPolicy(res.output, pkg, userId);
    }

    static String checkedPolicy(String output, String pkg, int userId) throws IOException {
        String row = output.trim();
        if (row.equals("No result found.")) return "";
        if (row.startsWith("Row:") && !row.contains("\n")) {
            List<String> fields = java.util.Arrays.asList(row.replaceFirst("^Row:\\s*\\d+\\s+", "").split(",\\s*"));
            String policy = parseBgControl(row);
            if (fields.size() == 3 && fields.contains("pkgName=" + pkg) && fields.contains("userId=" + userId)
                    && fields.contains("bgControl=" + policy) && isValidPolicyValue(policy)
                    && !"null".equalsIgnoreCase(policy)) return policy;
        }
        throw new IOException("HyperOS 省电策略记录未能核验");
    }

    private static String verifyBgControl(CommandRunner runner, String pkg, int userId, String expected)
            throws InterruptedException {
        try {
            String current = queryBgControl(runner, pkg, userId);
            if (expected.equals(current)) return current;
            Thread.sleep(150);
            return queryBgControl(runner, pkg, userId);
        } catch (IOException | SecurityException unavailable) {
            return "";
        }
    }

    private static FreezeState queryCgroupFreeze(CommandRunner runner, int uid)
            throws IOException, InterruptedException {
        String cmd = "cat /sys/fs/cgroup/apps/uid_" + uid + "/pid_*/cgroup.freeze 2>/dev/null"
                + " || cat /sys/fs/cgroup/uid_" + uid + "/pid_*/cgroup.freeze 2>/dev/null || true";
        CommandResult res = runner.run(cmd);
        return res.exitCode == 0 ? parseCgroupFreeze(res.output) : FreezeState.UNKNOWN;
    }

    private static String applyStandardKeepAliveViaRunner(CommandRunner runner, String pkg, int userId)
            throws IOException, InterruptedException {
        List<String> issues = new ArrayList<>();
        CommandResult wl = runner.run("/system/bin/cmd deviceidle whitelist +" + pkg);
        if (wl.exitCode != 0) {
            CommandResult fallback = runner.run("/system/bin/dumpsys deviceidle whitelist +" + pkg);
            if (fallback.exitCode != 0) issues.add("电池白名单失败");
        }
        CommandResult bg = runner.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " RUN_IN_BACKGROUND allow");
        if (bg.exitCode != 0) issues.add("后台运行策略失败");
        CommandResult anyBg = runner.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " RUN_ANY_IN_BACKGROUND allow");
        if (anyBg.exitCode != 0) issues.add("任意后台策略失败");
        CommandResult bucket = runner.run("/system/bin/am set-standby-bucket --user " + userId + " " + pkg + " active");
        if (bucket.exitCode != 0) issues.add("活跃分组设置失败");
        runner.run("/system/bin/cmd appops set --user " + userId + " " + pkg + " 10008 allow");
        if (issues.isEmpty()) return "";
        return String.join("、", issues);
    }
}
