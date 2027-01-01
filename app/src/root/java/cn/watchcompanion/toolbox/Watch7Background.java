package cn.watchcompanion.toolbox;

import android.content.SharedPreferences;
import cn.watchcompanion.toolbox.KeepAliveEngine.CommandRunner;
import io.github.watchsync.WatchSyncFacade;
import java.io.IOException;

final class Watch7Background {
    private static final String PLUGIN = WatchSyncFacade.WATCH7_PLUGIN;

    private Watch7Background() {}

    static String repair(Apps apps) throws Exception {
        if (WatchSyncFacade.isPairingRunning()) return "请等待配对准备结束后重试。";
        if (!KeepAliveEngine.isXiaomiOrHyperOs(apps.context)) return "仅支持小米 HyperOS / MIUI。";
        var info = apps.installed(PLUGIN);
        if (info == null || info.applicationInfo == null || !info.applicationInfo.enabled
                || !WatchSyncFacade.isPackageTrusted(apps.context, PLUGIN)) return "未确认已启用的三星官方手表插件，已跳过。";
        return apps.title(PLUGIN) + "\n" + repair(HyperOsRootKeepAlive.SU_RUNNER, apps.prefs, KeepAliveEngine.currentUserId(),
                WatchSyncFacade.isPowerKeeperTrusted(apps.context), Thread::sleep);
    }

    interface Delay {
        void waitFor(long millis) throws InterruptedException;
    }

    private record Status(Boolean lock, String policy) {
        boolean unrestricted() { return KeepAliveEngine.POLICY_NO_RESTRICT.equals(policy); }
    }

    private static Status inspect(CommandRunner runner, int user, boolean trusted) throws InterruptedException {
        Boolean lock = null;
        String policy = "";
        try {
            var result = runner.run("/system/bin/cmd appops get --user " + user + " " + PLUGIN);
            if (result.exitCode == 0) lock = HyperOsAccess.mode(result.output, HyperOsAccess.LOCK_SCREEN);
        } catch (IOException | SecurityException ignored) { }
        if (trusted) try {
            policy = KeepAliveEngine.queryBgControl(runner, PLUGIN, user);
        } catch (IOException | SecurityException ignored) { }
        return new Status(lock, policy);
    }

    static String repair(CommandRunner runner, SharedPreferences prefs, int user, boolean trusted, Delay delay)
            throws IOException, InterruptedException {
        KeepAliveEngine.ensureRootAvailable(runner);
        Status before = inspect(runner, user, trusted);
        boolean changeLock = Boolean.FALSE.equals(before.lock);
        boolean changePolicy = "miuiAuto".equals(before.policy);
        boolean backupFailed = changePolicy && !KeepAliveEngine.backupPolicy(prefs, PLUGIN, before.policy);
        if (changeLock) {
            try {
                runner.run("/system/bin/cmd appops set --user " + user + " " + PLUGIN + " " + HyperOsAccess.LOCK_SCREEN + " allow");
            } catch (IOException | SecurityException ignored) { }
        }
        if (changePolicy && !backupFailed) {
            try {
                runner.run("content update --uri " + KeepAliveEngine.POWERKEEPER_URI
                        + " --bind bgControl:s:" + KeepAliveEngine.POLICY_NO_RESTRICT
                        + " --where \"pkgName='" + PLUGIN + "' AND userId=" + user + " AND bgControl='miuiAuto'\"");
            } catch (IOException | SecurityException ignored) { }
        }
        Status first = inspect(runner, user, trusted);
        delay.waitFor(2000);
        Status last = inspect(runner, user, trusted);
        String lock = last.lock == null ? "未确认" : last.lock ? "已开启"
                : Boolean.TRUE.equals(first.lock) ? "已回退" : "未开启";
        String policy = last.policy.isEmpty() ? "未确认" : KeepAliveEngine.formatPolicyLabel(last.policy);
        if (first.unrestricted() && !last.policy.isEmpty() && !last.unrestricted()) policy += "（已回退）";
        if (backupFailed) policy += "（原策略备份失败，未修改）";
        String advice = Boolean.TRUE.equals(last.lock) && last.unrestricted()
                ? "已通过延时复查。可在插件重启后再次复查后台权限。"
                : "请在插件的「权限管理」和「省电策略」中检查未生效的项目，再复查后台权限。";
        return "锁屏显示：" + lock + "\n省电策略：" + policy + "\n\n" + advice;
    }
}
