package cn.watchcompanion.toolbox;

import android.app.AppOpsManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.UserHandle;
import io.github.watchsync.WatchSyncFacade;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Supplier;

enum CameraBluetoothAccess {
    UNAVAILABLE("未检测到已启用的小米原厂相机"),
    UNDECLARED("此相机版本未声明蓝牙连接权限"),
    MISSING("小米相机未获蓝牙连接权限"),
    BLOCKED("已授权，但系统仍限制小米相机连接蓝牙"),
    UNVERIFIED("蓝牙连接已授权，系统限制未确认"),
    GRANTED("小米相机蓝牙连接权限已就绪");

    static final String PACKAGE = WatchSyncFacade.CAMERA_PACKAGE;
    private static final String GRANT_FAILED = "系统未能完成授权，请在小米相机权限中检查「附近设备」。";
    final String label;

    CameraBluetoothAccess(String label) {
        this.label = label;
    }

    boolean canPreview() {
        return this == GRANTED || this == UNVERIFIED;
    }

    static CameraBluetoothAccess inspect(Apps apps) {
        PackageInfo camera;
        try {
            camera = apps.installed(PACKAGE);
            if (camera == null || camera.applicationInfo == null || !camera.applicationInfo.enabled
                    || !Process.myUserHandle().equals(UserHandle.getUserHandleForUid(camera.applicationInfo.uid))
                    || !WatchSyncFacade.isTrustedCamera(camera)) return UNAVAILABLE;
            if (camera.requestedPermissions == null
                    || !Arrays.asList(camera.requestedPermissions).contains(PermissionRules.CONNECT)) return UNDECLARED;
            if (apps.pm.checkPermission(PermissionRules.CONNECT, PACKAGE) != PackageManager.PERMISSION_GRANTED) return MISSING;
        } catch (RuntimeException unavailable) {
            return UNAVAILABLE;
        }
        try {
            AppOpsManager ops = apps.context.getSystemService(AppOpsManager.class);
            String operation = AppOpsManager.permissionToOp(PermissionRules.CONNECT);
            if (ops == null || operation == null) return UNVERIFIED;
            return fromMode(ops.unsafeCheckOpRawNoThrow(operation, camera.applicationInfo.uid, PACKAGE));
        } catch (RuntimeException unavailable) {
            return UNVERIFIED;
        }
    }

    static CameraBluetoothAccess fromMode(int mode) {
        return switch (mode) {
            case AppOpsManager.MODE_ALLOWED, AppOpsManager.MODE_DEFAULT -> GRANTED;
            case AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> BLOCKED;
            default -> UNVERIFIED;
        };
    }

    static String repair(Apps apps) throws InterruptedException {
        return repair(HyperOsRootKeepAlive.SU_RUNNER, KeepAliveEngine.currentUserId(), () -> inspect(apps));
    }

    static String repair(KeepAliveEngine.CommandRunner runner, int user, Supplier<CameraBluetoothAccess> inspect)
            throws InterruptedException {
        CameraBluetoothAccess before = inspect.get();
        if (before != MISSING) return before.label;
        try {
            KeepAliveEngine.ensureRootAvailable(runner);
        } catch (IOException | SecurityException denied) {
            return "未获得 Root 权限，请授权后重试或手动允许「附近设备」。";
        }
        CameraBluetoothAccess current = inspect.get();
        if (current != MISSING) return current.label;
        KeepAliveEngine.CommandResult result;
        try {
            result = runner.run("/system/bin/pm grant --user " + user + " " + PACKAGE + " " + PermissionRules.CONNECT);
        } catch (IOException | SecurityException failure) {
            return GRANT_FAILED;
        }
        CameraBluetoothAccess after = inspect.get();
        if (result.exitCode != 0 || after == MISSING) return GRANT_FAILED;
        return after == GRANTED ? "小米相机蓝牙连接权限已生效。请解锁手机，在手表上重新打开「相机控制器」。" : after.label;
    }
}
