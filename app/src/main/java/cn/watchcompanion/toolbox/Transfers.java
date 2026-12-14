package cn.watchcompanion.toolbox;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import java.io.*;
import java.security.MessageDigest;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

final class Transfers {
    static final long LIMIT = 1536L * 1024 * 1024;
    interface Progress { void bytes(long done, long total); }
    final Apps apps;
    Transfers(Apps apps) { this.apps = apps; }

    File pending() {
        String name = apps.prefs.getString("ready.file", "");
        File file = new File(ApkProvider.directory(apps.context), name);
        if (ApkProvider.valid(name) && file.isFile()) return file;
        return name.matches("[0-9a-f-]{36}\\.set") && file.isDirectory() ? file : null;
    }
    private static void remove(File file) {
        File[] parts = file.listFiles();
        if (parts != null) for (File part : parts) part.delete();
        file.delete();
    }
    void discard() {
        synchronized (Transfers.class) {
            File file = pending();
            if (apps.prefs.edit().remove("ready.file").remove("ready.id").remove("ready.version").remove("ready.code").remove("ready.source").commit() && file != null) remove(file);
        }
    }
    void tidy() {
        synchronized (Transfers.class) {
            File ready = pending();
            if (ready != null) {
                PackageInfo installed = apps.installed(apps.prefs.getString("ready.id", ""));
                if (installed != null && installed.getLongVersionCode() >= apps.prefs.getLong("ready.code", Long.MAX_VALUE)) { discard(); ready = null; }
            }
            File[] files = ApkProvider.directory(apps.context).listFiles();
            if (files != null) for (File f : files) if (!f.equals(ready) && f.lastModified() < System.currentTimeMillis() - 172800000L) remove(f);
        }
    }
    void download(String id, Catalog.Release release, String source, Progress progress) throws Exception {
        progress.bytes(0, -1);
        Catalog.Release file = release.download();
        boolean split = file.playFiles != null && file.playFiles.parts.size() > 1;
        File target = destination(split, file.size);
        boolean saved = false;
        try {
            if (file.playFiles != null) {
                long offset = 0;
                for (PlayFiles.Part part : file.playFiles.parts) {
                    progress.bytes(offset, file.size);
                    HttpsURLConnection http = file.playFiles.open(part);
                    try (InputStream in = http.getInputStream()) {
                        offset += copy(in, split ? new File(target, part.name) : target, part.size, part.hash, offset, file.size, progress);
                    } catch (IOException e) {
                        if (e.getMessage() != null && e.getMessage().contains("://")) throw new IOException("Google Play 文件传输中断，请重新下载");
                        throw e;
                    } finally { http.disconnect(); }
                }
            } else {
                HttpsURLConnection http = file.openFile();
                try {
                    String type = http.getContentType();
                    if (type != null && (type.startsWith("text/html") || type.startsWith("application/xhtml"))) throw new IOException("来源返回了网页，可在助手内切换来源");
                    if (file.store == Catalog.Store.APKMIRROR && !ApkMirror.singleApk(http.getURL().toString(), http.getHeaderField("Content-Disposition"), type))
                        throw new IOException("APKMirror 未返回单个 APK，请重新选择手机版安装包");
                    long receivedSize = http.getContentLengthLong();
                    if (file.mirrorFile() && file.size > 0 && receivedSize > 0 && file.size != receivedSize)
                        throw new IOException("安装包大小与来源信息不符");
                    long size = file.size > 0 ? file.size : receivedSize;
                    if (size > LIMIT) throw new IOException("安装包过大");
                    try (InputStream in = http.getInputStream()) { copy(in, target, size, file.hash, 0, size, progress); }
                } finally { http.disconnect(); }
            }
            record(target, id, file, file.store == null ? source : file.store.label, progress); saved = true;
        } catch (IOException failure) {
            if (file.mirrorFile() && failure.getMessage() != null && failure.getMessage().contains("://"))
                throw new IOException(file.store.label + " 下载中断，请重新选择安装包");
            throw failure;
        } finally { if (!saved) remove(target); }
    }
    void importFile(Uri uri, String id, Progress progress) throws Exception {
        File target = destination(false, -1); boolean saved = false;
        try (InputStream in = apps.context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("文件无法读取，请重新选择");
            copy(in, target, -1, "", 0, -1, progress);
            record(target, id, null, "本地文件", progress); saved = true;
        } finally { if (!saved) remove(target); }
    }
    private File destination(boolean split, long size) throws IOException {
        File dir = ApkProvider.directory(apps.context);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建安装包目录");
        if (size > LIMIT) throw new IOException("安装包过大");
        if (size > 0 && dir.getUsableSpace() < size + 8L * 1024 * 1024) throw new IOException("手机剩余空间不足");
        File file = new File(dir, UUID.randomUUID() + (split ? ".set" : ".apk"));
        if (split && !file.mkdir()) throw new IOException("无法创建分包目录");
        return file;
    }
    private static long copy(InputStream in, File target, long size, String hash, long offset, long total, Progress progress) throws Exception {
        MessageDigest digest = hash.isEmpty() ? null : MessageDigest.getInstance(hash.length() == 32 ? "MD5" : hash.length() == 40 ? "SHA-1" : "SHA-256");
        long done = 0, last = 0; byte[] buffer = new byte[65536]; int n;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            while ((n = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已中止");
                done += n;
                if (offset + done > LIMIT || (size > 0 && done > size)) throw new IOException("安装包大小与来源信息不符或过大");
                out.write(buffer, 0, n); if (digest != null) digest.update(buffer, 0, n);
                if (System.currentTimeMillis() - last >= 400) { progress.bytes(offset + done, total); last = System.currentTimeMillis(); }
            }
        }
        if (size > 0 && done != size) throw new IOException("下载未完成，请重试");
        if (digest != null && !hash.equalsIgnoreCase(Catalog.hex(digest.digest()))) throw new IOException("文件摘要不匹配，请重新检查更新");
        progress.bytes(offset + done, total);
        return done;
    }
    private void record(File target, String expected, Catalog.Release release, String source, Progress progress) throws Exception {
        synchronized (Transfers.class) {
            File previous = pending();
            PackageInfo info = apps.verify(target, expected, release);
            long size = release != null && release.playFiles != null ? release.size : target.length();
            progress.bytes(size, size);
            SharedPreferences.Editor record = apps.prefs.edit().putString("ready.file", target.getName()).putString("ready.id", info.packageName)
                    .putString("ready.version", info.versionName).putLong("ready.code", info.getLongVersionCode()).putString("ready.source", source);
            String signerKey = "storeSigner." + info.packageName;
            boolean verifiedMirror = release != null && release.mirrorFile() && !Catalog.mirrorPin(info.packageName).isEmpty();
            if (release != null && (release.storeFileFor(info.packageName) || verifiedMirror)
                    && Catalog.listed(info.packageName) && Catalog.pin(info.packageName).isEmpty() && !apps.prefs.contains(signerKey))
                record.putString(signerKey, Apps.signatures(info, false).iterator().next());
            if (!record.commit()) throw new IOException("安装包状态保存失败，请重试");
            if (previous != null && !previous.equals(target)) remove(previous);
        }
    }
}
