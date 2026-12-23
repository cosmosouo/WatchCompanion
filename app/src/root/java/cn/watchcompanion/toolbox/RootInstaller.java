package cn.watchcompanion.toolbox;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Root silent installer (su pm install-create/write/commit), compiled only into the Root edition. */
final class RootInstaller {
    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/vendor/bin/su", "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su"
    };

    private RootInstaller() {}

    static boolean isRootAvailable() {
        for (String path : SU_PATHS) {
            if (new File(path).canExecute()) return true;
        }
        return false;
    }

    static void install(List<File> apks, boolean allowDowngrade) throws Exception {
        long totalSize = 0L;
        for (File apk : apks) totalSize += apk.length();
        String createCmd = "pm install-create -r" + (allowDowngrade ? " -d" : "") + " -S " + totalSize;
        String createOut = runSuCommand(createCmd);
        int start = createOut.indexOf('[');
        int end = createOut.indexOf(']', start + 1);
        if (start < 0 || end <= start) {
            throw new IOException("Root 创建安装会话失败：" + createOut.trim());
        }
        String sessionId = createOut.substring(start + 1, end).trim();
        boolean committed = false;
        try {
            for (int i = 0; i < apks.size(); i++) {
                File apk = apks.get(i);
                String safeName = "part_" + i + ".apk";
                streamToSu("pm install-write -S " + apk.length() + " " + sessionId + " " + safeName + " -", apk);
            }
            String commitOut = runSuCommand("pm install-commit " + sessionId);
            if (!commitOut.contains("Success")) {
                throw new IOException("Root 安装失败：" + commitOut.trim());
            }
            committed = true;
        } finally {
            if (!committed) {
                try { runSuCommand("pm install-abandon " + sessionId); } catch (Exception ignored) {}
            }
        }
    }

    private static String runSuCommand(String command) throws IOException, InterruptedException {
        java.lang.Process proc = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        }
        if (!proc.waitFor(60, TimeUnit.SECONDS)) {
            proc.destroyForcibly();
            throw new IOException("Root 命令执行超时");
        }
        if (proc.exitValue() != 0 && out.length() == 0) {
            throw new IOException("Root 权限被拒绝或 su 执行失败");
        }
        return out.toString();
    }

    private static void streamToSu(String command, File apk) throws IOException, InterruptedException {
        java.lang.Process proc = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        byte[] buf = new byte[65536];
        try (InputStream in = new FileInputStream(apk); OutputStream out = proc.getOutputStream()) {
            int n;
            while ((n = in.read(buf)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已中止安装");
                out.write(buf, 0, n);
            }
            out.flush();
        }
        StringBuilder result = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (result.length() > 0) result.append('\n');
                result.append(line);
            }
        }
        if (!proc.waitFor(90, TimeUnit.SECONDS) || proc.exitValue() != 0) {
            throw new IOException("Root 写入安装包失败：" + result.toString().trim());
        }
    }
}
