package cn.watchcompanion.toolbox;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import java.io.*;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class Transfers {
    static final long LIMIT = 1536L * 1024 * 1024;
    interface Progress { void bytes(long done, long total); }
    static final class PausedOnMeteredException extends IOException {
        final PausedDownload paused;
        PausedOnMeteredException(PausedDownload paused) {
            super("已切换到计费网络，下载已暂停并保留续传数据");
            this.paused = paused;
        }
    }
    static final class PausedDownload {
        final String id, fileName, url, version, hash, source, storeKey, headersJson;
        final long code, size, done;
        final boolean allowDowngrade;
        PausedDownload(String id, String fileName, String url, String version, long code, long size, long done,
                       String hash, String source, String storeKey, boolean allowDowngrade, String headersJson) {
            this.id = id; this.fileName = fileName; this.url = url; this.version = version;
            this.code = code; this.size = size; this.done = done; this.hash = hash;
            this.source = source; this.storeKey = storeKey; this.allowDowngrade = allowDowngrade;
            this.headersJson = headersJson == null ? "" : headersJson;
        }
        Map<String, String> headers() {
            if (headersJson.isEmpty()) return Collections.emptyMap();
            Map<String, String> map = new LinkedHashMap<>();
            try {
                JSONObject obj = new JSONObject(headersJson);
                java.util.Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    map.put(key, obj.optString(key));
                }
            } catch (Exception ignored) {}
            return map;
        }
    }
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
    PausedDownload paused() {
        String fileName = apps.prefs.getString("paused.file", "");
        String id = apps.prefs.getString("paused.id", "");
        String url = apps.prefs.getString("paused.url", "");
        if (fileName.isEmpty() || id.isEmpty() || url.isEmpty()) return null;
        File part = new File(ApkProvider.directory(apps.context), fileName);
        if (!part.isFile()) return null;
        return new PausedDownload(
                id, fileName, url,
                apps.prefs.getString("paused.version", ""),
                apps.prefs.getLong("paused.code", -1L),
                apps.prefs.getLong("paused.size", -1L),
                part.length(),
                apps.prefs.getString("paused.hash", ""),
                apps.prefs.getString("paused.source", ""),
                apps.prefs.getString("paused.store", ""),
                apps.prefs.getBoolean("paused.downgrade", false),
                apps.prefs.getString("paused.headers", "")
        );
    }
    void discardPaused() {
        synchronized (Transfers.class) {
            String fileName = apps.prefs.getString("paused.file", "");
            File part = fileName.isEmpty() ? null : new File(ApkProvider.directory(apps.context), fileName);
            apps.prefs.edit()
                    .remove("paused.file").remove("paused.id").remove("paused.url")
                    .remove("paused.version").remove("paused.code").remove("paused.size")
                    .remove("paused.hash").remove("paused.source").remove("paused.store")
                    .remove("paused.downgrade").remove("paused.headers")
                    .commit();
            if (part != null && part.exists()) remove(part);
        }
    }
    private PausedDownload savePaused(File part, String id, Catalog.Release file, String source, long size) {
        String headersJson = "";
        if (file.headers != null && !file.headers.isEmpty()) {
            headersJson = new JSONObject(file.headers).toString();
        }
        String storeKey = file.store == null ? "" : file.store.key;
        apps.prefs.edit()
                .putString("paused.file", part.getName())
                .putString("paused.id", id)
                .putString("paused.url", file.url)
                .putString("paused.version", file.name == null ? "" : file.name)
                .putLong("paused.code", file.code)
                .putLong("paused.size", size)
                .putString("paused.hash", file.hash == null ? "" : file.hash)
                .putString("paused.source", source == null ? "" : source)
                .putString("paused.store", storeKey)
                .putBoolean("paused.downgrade", file.allowDowngrade)
                .putString("paused.headers", headersJson)
                .commit();
        return paused();
    }
    void discardIfCurrent(String fileName, String packageId) {
        if (fileName == null || fileName.isEmpty() || packageId == null || packageId.isEmpty()) return;
        synchronized (Transfers.class) {
            if (fileName.equals(apps.prefs.getString("ready.file", ""))
                    && packageId.equals(apps.prefs.getString("ready.id", ""))) discard();
        }
    }
    void discard() {
        synchronized (Transfers.class) {
            File file = pending();
            if (apps.prefs.edit().remove("ready.file").remove("ready.id").remove("ready.version").remove("ready.code").remove("ready.source").remove("ready.downgrade").commit() && file != null) remove(file);
        }
    }
    void tidy() {
        synchronized (Transfers.class) {
            File ready = pending();
            PausedDownload paused = paused();
            File pausedFile = paused == null ? null : new File(ApkProvider.directory(apps.context), paused.fileName);
            if (ready != null) {
                PackageInfo installed = apps.installed(apps.prefs.getString("ready.id", ""));
                boolean downgrade = apps.prefs.getBoolean("ready.downgrade", false);
                if (!downgrade && installed != null && installed.getLongVersionCode() >= apps.prefs.getLong("ready.code", Long.MAX_VALUE)) { discard(); ready = null; }
            }
            File[] files = ApkProvider.directory(apps.context).listFiles();
            if (files != null) for (File f : files) if (!f.equals(ready) && !f.equals(pausedFile) && f.lastModified() < System.currentTimeMillis() - 172800000L) remove(f);
        }
    }
    void download(String id, Catalog.Release release, String source, Progress progress) throws Exception {
        download(id, release, source, null, progress);
    }
    void download(String id, Catalog.Release release, String source, NetworkMonitor monitor, Progress progress) throws Exception {
        progress.bytes(0, -1);
        Catalog.Release file = release.download();
        boolean split = file.playFiles != null && file.playFiles.parts.size() > 1;
        File target = destination(split, file.size);
        boolean saved = false;
        boolean pausedOnMetered = false;
        try {
            if (monitor != null && monitor.shouldPauseForMetered()) {
                if (file.playFiles == null && !file.url.isEmpty()) {
                    File part = new File(ApkProvider.directory(apps.context), UUID.randomUUID() + ".part");
                    part.createNewFile();
                    PausedDownload savedPause = savePaused(part, id, file, sourceLabel(file, source), file.size);
                    pausedOnMetered = true;
                    throw new PausedOnMeteredException(savedPause);
                }
                throw new IOException("当前为计费网络，已开启「仅非计费网络下载」");
            }
            if (file.playFiles != null) {
                long offset = 0;
                for (PlayFiles.Part part : file.playFiles.parts) {
                    if (monitor != null && monitor.shouldPauseForMetered()) {
                        throw new IOException("已切换到计费网络，已开启「仅非计费网络下载」");
                    }
                    progress.bytes(offset, file.size);
                    HttpsURLConnection http = file.playFiles.open(part);
                    try (InputStream in = http.getInputStream()) {
                        offset += copy(in, split ? new File(target, part.name) : target, false, part.size, part.hash, offset, file.size, monitor, progress);
                    } catch (IOException e) {
                        if (e.getMessage() != null && e.getMessage().contains("://")) throw new IOException("Google Play 文件传输中断，请重新下载", e);
                        throw e;
                    } finally { http.disconnect(); }
                }
            } else {
                HttpsURLConnection http = file.openFile(0L);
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
                    try (InputStream in = http.getInputStream()) {
                        copy(in, target, false, size, file.hash, 0, size, monitor, progress);
                    } catch (MeteredInterrupt interrupt) {
                        File part = new File(ApkProvider.directory(apps.context), UUID.randomUUID() + ".part");
                        if (!target.renameTo(part)) {
                            copyRaw(target, part);
                            target.delete();
                        }
                        PausedDownload savedPause = savePaused(part, id, file, sourceLabel(file, source), size);
                        pausedOnMetered = true;
                        throw new PausedOnMeteredException(savedPause);
                    }
                } finally { http.disconnect(); }
            }
            discardPaused();
            record(target, id, file, sourceLabel(file, source), progress); saved = true;
        } catch (IOException failure) {
            if (file.mirrorFile() && failure.getMessage() != null && failure.getMessage().contains("://"))
                throw new IOException(file.store.label + " 下载中断，请重新选择安装包", failure);
            throw failure;
        } finally { if (!saved && !pausedOnMetered) remove(target); }
    }
    void resume(PausedDownload paused, NetworkMonitor monitor, Progress progress) throws Exception {
        if (paused == null) throw new IOException("没有可继续的断点续传任务");
        if (monitor != null && monitor.shouldPauseForMetered()) {
            throw new PausedOnMeteredException(paused);
        }
        File dir = ApkProvider.directory(apps.context);
        File part = new File(dir, paused.fileName);
        if (!part.isFile()) {
            discardPaused();
            throw new IOException("续传暂存文件已失效，请重新下载");
        }
        long existing = part.length();
        Catalog.Store store = null;
        if (!paused.storeKey.isEmpty()) {
            for (Catalog.Store candidate : Catalog.Store.values()) {
                if (candidate.key.equals(paused.storeKey)) { store = candidate; break; }
            }
        }
        Catalog.Release release = paused.allowDowngrade
                ? Catalog.Release.historical(paused.id, paused.version, paused.code, paused.size, paused.url, paused.hash, paused.source, paused.headers())
                : new Catalog.Release(paused.version, paused.url, paused.hash, paused.size, paused.code);
        if (store == Catalog.Store.APTOIDE) release = release.fromAptoide(paused.id);
        progress.bytes(existing, paused.size);
        HttpsURLConnection http = Catalog.openRange(paused.url, store, existing, paused.headers());
        try {
            int status = http.getResponseCode();
            boolean append = existing > 0L && status == 206;
            long startOffset = append ? existing : 0L;
            long contentLen = http.getContentLengthLong();
            long total = paused.size > 0 ? paused.size : (contentLen > 0 ? startOffset + contentLen : -1L);
            if (total > LIMIT) throw new IOException("安装包过大");
            try (InputStream in = http.getInputStream()) {
                copy(in, part, append, total, "", startOffset, total, monitor, progress);
            } catch (MeteredInterrupt interrupt) {
                PausedDownload updated = savePaused(part, paused.id, release, paused.source, total);
                throw new PausedOnMeteredException(updated);
            }
        } finally {
            http.disconnect();
        }
        if (!paused.hash.isEmpty()) {
            verifyFileHash(part, paused.hash);
        }
        File finalApk = destination(false, part.length());
        boolean saved = false;
        try {
            if (!part.renameTo(finalApk)) {
                copyRaw(part, finalApk);
                part.delete();
            }
            record(finalApk, paused.id, release, paused.source, progress);
            discardPaused();
            saved = true;
        } finally {
            if (!saved) remove(finalApk);
        }
    }
    private static String sourceLabel(Catalog.Release file, String fallback) {
        if (file.store != null) return file.store.label;
        if (!file.customSourceLabel.isEmpty()) return file.customSourceLabel;
        return fallback;
    }
    void importFile(Uri uri, String id, Progress progress) throws Exception {
        File target = destination(false, -1); boolean saved = false;
        try (InputStream in = apps.context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("文件无法读取，请重新选择");
            copy(in, target, false, -1, "", 0, -1, null, progress);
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
    private static final class MeteredInterrupt extends IOException {}
    private static long copy(InputStream in, File target, boolean append, long size, String hash,
                             long offset, long total, NetworkMonitor monitor, Progress progress) throws Exception {
        MessageDigest digest = (!append && !hash.isEmpty())
                ? MessageDigest.getInstance(hash.length() == 32 ? "MD5" : hash.length() == 40 ? "SHA-1" : "SHA-256") : null;
        long done = 0, last = 0; byte[] buffer = new byte[65536]; int n;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target, append))) {
            while ((n = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已中止");
                done += n;
                if (offset + done > LIMIT || (size > 0 && (append ? offset + done : done) > size))
                    throw new IOException("安装包大小与来源信息不符或过大");
                out.write(buffer, 0, n); if (digest != null) digest.update(buffer, 0, n);
                if (System.currentTimeMillis() - last >= 400) { progress.bytes(offset + done, total); last = System.currentTimeMillis(); }
                if (monitor != null && monitor.shouldPauseForMetered()) {
                    out.flush();
                    throw new MeteredInterrupt();
                }
            }
        }
        long expectedDone = append ? size - offset : size;
        if (size > 0 && done != expectedDone) throw new IOException("下载未完成，请重试");
        if (digest != null && !hash.equalsIgnoreCase(Catalog.hex(digest.digest()))) throw new IOException("文件摘要不匹配，请重新检查更新");
        progress.bytes(offset + done, total);
        return done;
    }
    private static void verifyFileHash(File file, String hash) throws Exception {
        MessageDigest digest = MessageDigest.getInstance(hash.length() == 32 ? "MD5" : hash.length() == 40 ? "SHA-1" : "SHA-256");
        byte[] buf = new byte[65536];
        int n;
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        }
        if (!hash.equalsIgnoreCase(Catalog.hex(digest.digest()))) {
            throw new IOException("文件摘要不匹配，请重新检查更新");
        }
    }
    private static void copyRaw(File src, File dst) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }
    private void record(File target, String expected, Catalog.Release release, String source, Progress progress) throws Exception {
        synchronized (Transfers.class) {
            File previous = pending();
            PackageInfo info = apps.verify(target, expected, release);
            long size = release != null && release.playFiles != null ? release.size : target.length();
            progress.bytes(size, size);
            SharedPreferences.Editor record = apps.prefs.edit().putString("ready.file", target.getName()).putString("ready.id", info.packageName)
                    .putString("ready.version", info.versionName).putLong("ready.code", info.getLongVersionCode()).putString("ready.source", source)
                    .putBoolean("ready.downgrade", release != null && release.allowDowngrade);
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
