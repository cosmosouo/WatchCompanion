package cn.watchcompanion.toolbox;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.widget.Toast;
import java.io.*;

public final class InstallResultReceiver extends BroadcastReceiver {
    private static final String EXTRA_SILENT = "cn.watchcompanion.toolbox.EXTRA_SILENT";
    private static final String EXTRA_FILE = "cn.watchcompanion.toolbox.EXTRA_FILE";
    private static final String EXTRA_PACKAGE = "cn.watchcompanion.toolbox.EXTRA_PACKAGE";

    static Intent resultIntent(Context context, File staged, String packageId, boolean silent) {
        return new Intent(context, InstallResultReceiver.class)
                .putExtra(EXTRA_FILE, staged.getName()).putExtra(EXTRA_PACKAGE, packageId)
                .putExtra(EXTRA_SILENT, silent);
    }
    static void install(Context context, File directory, String id) throws IOException {
        File[] parts = directory.listFiles();
        if (parts == null || parts.length < 2) throw new IOException("分包暂存文件不完整，请重新下载");
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(id);
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        int sessionId = installer.createSession(params); boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            byte[] buffer = new byte[65536];
            for (File part : parts) {
                if (!part.isFile() || !part.getName().endsWith(".apk")) throw new IOException("分包暂存文件无效");
                try (InputStream in = new FileInputStream(part); OutputStream out = session.openWrite(part.getName(), 0, part.length())) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已中止安装准备");
                        out.write(buffer, 0, n);
                    }
                    session.fsync(out);
                }
            }
            Intent result = resultIntent(context, directory, id, false);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(context, sessionId, result, flags).getIntentSender());
            committed = true;
        } finally { if (!committed) installer.abandonSession(sessionId); }
    }
    @Override public void onReceive(Context context, Intent result) {
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        DiagnosticReport.record(context, "install status=" + status);
        boolean silent = result.getBooleanExtra(EXTRA_SILENT, false);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                try { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
                catch (RuntimeException unavailable) { /* The staged set can be installed again from the app. */ }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            new Transfers(new Apps(context)).discardIfCurrent(
                    result.getStringExtra(EXTRA_FILE), result.getStringExtra(EXTRA_PACKAGE));
            if (silent) {
                Toast.makeText(context, "静默安装完成", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        String detail = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Toast.makeText(context, detail == null ? "安装未完成，可回到助手点继续安装" : "安装未完成 · " + detail, Toast.LENGTH_LONG).show();
    }
}
