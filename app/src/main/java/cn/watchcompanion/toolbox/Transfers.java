package cn.watchcompanion.toolbox;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import java.io.*;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class Transfers {
    static final long LIMIT = 1536L * 1024 * 1024;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+|[*])", Pattern.CASE_INSENSITIVE);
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
                        offset += copy(in, split ? new File(target, part.name) : target, false, part.size, part.hash, offset, file.size, monitor, false, progress);
                    } catch (IOException e) {
                        if (e.getMessage() != null && e.getMessage().contains("://")) throw new IOException("Google Play 文件传输中断，请重新下载", e);
                        throw e;
                    } finally { http.disconnect(); }
                }
            } else {
                HttpsURLConnection http = file.openFile(0L);
                try {
                    checkResponse(http, file.store);
                    long receivedSize = http.getContentLengthLong();
                    if (file.mirrorFile() && file.size > 0 && receivedSize > 0 && file.size != receivedSize)
                        throw new IOException("安装包大小与来源信息不符");
                    long size = file.size > 0 ? file.size : receivedSize;
                    if (size > LIMIT) throw new IOException("安装包过大");
                    try (InputStream in = http.getInputStream()) {
                        copy(in, target, false, size, file.hash, 0, size, monitor, true, progress);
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
    private static void checkResponse(HttpsURLConnection http, Catalog.Store store) throws IOException {
        String type = http.getContentType();
        String mime = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        if (mime.startsWith("text/html") || mime.startsWith("application/xhtml")) {
            throw new IOException("来源返回了网页，可在助手内切换来源");
        }
        if (store == Catalog.Store.APKMIRROR && !ApkMirror.singleApk(http.getURL().toString(), http.getHeaderField("Content-Disposition"), type)) {
            throw new IOException("APKMirror 未返回单个 APK，请重新选择手机版安装包");
        }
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
        if (store == Catalog.Store.APKMIRROR) release = Catalog.Release.fromApkMirror(paused.id, paused.url, paused.size);
        progress.bytes(existing, paused.size);
        if (existing > LIMIT || paused.size > LIMIT || (paused.size > 0 && existing > paused.size)) {
            throw new IOException("续传暂存文件大小异常，请重新下载");
        }
        File finalApk = destination(false, -1);
        boolean saved = false;
        try {
            File downloaded = paused.size <= 0 || existing < paused.size
                    ? resumePart(paused, monitor, progress, part, store, finalApk) : part;
            if (!paused.hash.isEmpty()) verifyFileHash(downloaded, paused.hash);
            if (downloaded.equals(part)) {
                checkSpace(dir, part.length());
                if (!part.renameTo(finalApk)) copyRaw(part, finalApk);
            }
            record(finalApk, paused.id, release, paused.source, progress);
            saved = true;
            discardPaused();
        } finally {
            if (!saved) remove(finalApk);
        }
    }
    private File resumePart(PausedDownload paused, NetworkMonitor monitor, Progress progress, File part,
                            Catalog.Store store, File finalApk) throws Exception {
        long existing = part.length();
        HttpsURLConnection http = Catalog.openRange(paused.url, store, existing, paused.headers());
        try {
            boolean append = existing > 0L && http.getResponseCode() == 206;
            checkResponse(http, store);
            long contentLen = http.getContentLengthLong();
            if (!append && paused.size > 0 && contentLen >= 0 && contentLen != paused.size) {
                throw new IOException("安装包大小与来源信息不符");
            }
            long total = append ? rangeTotal(http.getHeaderField("Content-Range"), existing, contentLen, paused.size)
                    : paused.size > 0 ? paused.size : contentLen;
            if (total > LIMIT) throw new IOException("安装包过大");
            boolean restart = existing > 0 && !append;
            File target = restart ? finalApk : part;
            if (restart) {
                checkSpace(finalApk.getParentFile(), total);
                progress.bytes(0, total);
            }
            try (InputStream in = http.getInputStream()) {
                copy(in, target, append, total, "", append ? existing : 0L, total, monitor, true, progress);
            } catch (MeteredInterrupt interrupt) {
                if (!restart && total > 0 && total != paused.size) apps.prefs.edit().putLong("paused.size", total).apply();
                throw new PausedOnMeteredException(paused());
            }
            return target;
        } finally {
            http.disconnect();
        }
    }
    static long rangeTotal(String header, long existing, long contentLength, long expected) throws IOException {
        Matcher range = CONTENT_RANGE.matcher(header == null ? "" : header.trim());
        if (!range.matches()) throw new IOException("来源未返回有效续传范围，请重新下载");
        try {
            long start = Long.parseLong(range.group(1));
            long end = Long.parseLong(range.group(2));
            long total = "*".equals(range.group(3)) ? expected : Long.parseLong(range.group(3));
            if (start != existing || end < start || end >= LIMIT || total != end + 1
                    || (expected > 0 && total != expected)
                    || (contentLength >= 0 && contentLength != total - start)) {
                throw new IOException("来源返回的续传范围与暂存文件不符，请重新下载");
            }
            return total;
        } catch (NumberFormatException invalid) {
            throw new IOException("来源返回的续传范围无效，请重新下载", invalid);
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
            copy(in, target, false, -1, "", 0, -1, null, false, progress);
            record(target, id, null, "本地文件", progress); saved = true;
        } finally { if (!saved) remove(target); }
    }
    private File destination(boolean split, long size) throws IOException {
        File dir = ApkProvider.directory(apps.context);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建安装包目录");
        if (size > LIMIT) throw new IOException("安装包过大");
        checkSpace(dir, size);
        File file = new File(dir, UUID.randomUUID() + (split ? ".set" : ".apk"));
        if (split && !file.mkdir()) throw new IOException("无法创建分包目录");
        return file;
    }
    private static void checkSpace(File dir, long size) throws IOException {
        if (size > 0 && dir.getUsableSpace() < size + 8L * 1024 * 1024) throw new IOException("手机剩余空间不足");
    }
    private static final class MeteredInterrupt extends IOException {}
    private static long copy(InputStream in, File target, boolean append, long size, String hash,
                             long offset, long total, NetworkMonitor monitor, boolean resumable, Progress progress) throws Exception {
        MessageDigest digest = (!append && !hash.isEmpty())
                ? MessageDigest.getInstance(hash.length() == 32 ? "MD5" : hash.length() == 40 ? "SHA-1" : "SHA-256") : null;
        long done = 0, last = 0;
        byte[] buffer = new byte[65536];
        IOException readFailure = null;
        boolean pause = false;
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target, append))) {
            while (true) {
                int count;
                try {
                    count = in.read(buffer);
                } catch (IOException failure) {
                    if (failure instanceof InterruptedIOException && !(failure instanceof java.net.SocketTimeoutException)) throw failure;
                    readFailure = failure;
                    break;
                }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已中止");
                if (count == -1) break;
                done += count;
                if (offset + done > LIMIT || (size > 0 && (append ? offset + done : done) > size))
                    throw new IOException("安装包大小与来源信息不符或过大");
                out.write(buffer, 0, count); if (digest != null) digest.update(buffer, 0, count);
                if (System.currentTimeMillis() - last >= 400) { progress.bytes(offset + done, total); last = System.currentTimeMillis(); }
                if (monitor != null && monitor.shouldPauseForMetered()) {
                    pause = true;
                    break;
                }
            }
        }
        long expectedDone = append ? size - offset : size;
        if (!pause && resumable && offset + done > 0 && (size > 0 ? done < expectedDone : readFailure != null)) {
            pause = monitor != null && monitor.shouldPauseForMetered();
        }
        if (pause) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已中止");
            progress.bytes(offset + done, total);
            throw new MeteredInterrupt();
        }
        if (readFailure != null) throw readFailure;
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
