package cn.watchcompanion.toolbox;

import com.aurora.gplayapi.model.AppFile;
import com.aurora.gplayapi.model.Delivery;
import com.aurora.gplayapi.model.DownloadCookie;
import java.io.IOException;
import java.net.URL;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** Short-lived delivery URLs and cookies stay in memory until this transfer finishes. */
final class PlayFiles {
    static final class Part {
        final String name, hash;
        final URL url;
        final long size;
        Part(String name, String address, long size, String hash) throws IOException {
            if (!name.matches("[A-Za-z0-9_][A-Za-z0-9._-]{0,210}\\.apk")) throw new IOException("Google Play 安装文件名无效");
            if (size <= 0 || !(hash.matches("(?i)[a-f0-9]{32}|[a-f0-9]{40}|[a-f0-9]{64}"))) throw new IOException("Google Play 文件大小或摘要无效");
            this.name = name; this.size = size; this.hash = hash.toUpperCase(Locale.ROOT); this.url = googleUrl(address);
        }
    }
    final List<Part> parts;
    final long size;
    private final String cookie;

    PlayFiles(List<Part> parts, String cookie) throws IOException {
        Set<String> names = new HashSet<>(); long bytes = 0;
        for (Part part : parts) {
            if (!names.add(part.name) || part.size > Transfers.LIMIT - bytes) throw new IOException("Google Play 文件重复或安装包过大");
            bytes += part.size;
        }
        if (!names.contains("base.apk") || parts.size() > 256) throw new IOException("Google Play 未提供完整的基础包和分包");
        this.parts = Collections.unmodifiableList(new ArrayList<>(parts)); this.cookie = cookie; this.size = bytes;
    }
    static PlayFiles from(Delivery delivery) throws IOException {
        if (delivery.getEncryption() != null) throw new IOException("Google Play 为此应用提供的是加密文件");
        List<Part> parts = new ArrayList<>();
        for (AppFile file : delivery.getFiles()) {
            boolean base = file.getType() == AppFile.Type.BASE;
            if (!base && file.getType() != AppFile.Type.SPLIT) throw new IOException("此应用还需要 APK 以外的扩展数据");
            if (!base && "base.apk".equals(file.getName())) throw new IOException("Google Play 分包标识与基础包冲突");
            String hash = file.getSha256();
            if (hash.isEmpty()) hash = file.getSha1();
            if (hash.isEmpty()) hash = file.getMd5();
            parts.add(new Part(base ? "base.apk" : file.getName(), file.getUrl(), file.getSize(), hash));
        }
        StringJoiner cookie = new StringJoiner("; ");
        for (DownloadCookie item : delivery.getDownloadAuthCookies()) {
            if (!item.getName().matches("[!#$%&'*+.^_`|~A-Za-z0-9-]+") || !item.getValue().matches("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]*")) throw new IOException("Google Play 下载凭据格式无效");
            cookie.add(item.getName() + "=" + item.getValue());
        }
        return new PlayFiles(parts, cookie.toString());
    }
    private static URL googleUrl(String address) throws IOException {
        URL url;
        try { url = Catalog.https(address); }
        catch (IOException badAddress) { throw new IOException("Google Play 返回的文件地址无效"); }
        String host = url.getHost().toLowerCase(Locale.ROOT);
        for (String domain : Arrays.asList("google.com", "googleapis.com", "googleusercontent.com", "gvt1.com", "gvt2.com", "gstatic.com", "ggpht.com")) {
            if ((url.getPort() == -1 || url.getPort() == 443) && (host.equals(domain) || host.endsWith("." + domain))) return url;
        }
        throw new IOException("Google Play 返回了未知的下载服务器");
    }
    HttpsURLConnection open(Part part) throws IOException {
        URL url = part.url;
        for (int i = 0; i < 6; i++) {
            HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
            http.setInstanceFollowRedirects(false); http.setConnectTimeout(15000); http.setReadTimeout(30000);
            http.setRequestProperty("Accept-Encoding", "identity");
            if (!cookie.isEmpty() && url.getHost().equalsIgnoreCase(part.url.getHost())) http.setRequestProperty("Cookie", cookie);
            boolean ok = false;
            try {
                int status = http.getResponseCode();
                if (status == 200) { ok = true; return http; }
                String next = http.getHeaderField("Location");
                if (status < 300 || status >= 400 || next == null) throw new NetworkErrors.HttpFailure(status);
                url = googleUrl(new URL(url, next).toString());
            } catch (IOException failure) { throw new IOException("Google Play 文件不可用，请重新检查并下载", failure); }
            finally { if (!ok) http.disconnect(); }
        }
        throw new IOException("Google Play 文件重定向次数过多");
    }
}
