package cn.watchcompanion.toolbox;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Historical APK version lookup ported from Trove (HAIS Archive + Wandoujia History + APKMirror).
 */
final class HistoryCatalog {
    static final String PREF_SOURCE = "history.source";
    static final String HAIS_BASE = "https://api.apk.hais.pw";
    static final String HAIS_APP_ID = "wx1e82ed4cb8ab63a1";
    static final int HAIS_PAGE_SIZE = 20;

    static final String WDJ_BASE = "https://api.wandoujia.com";
    static final String WDJ_HISTORY_PATH = "/api/resource.app.getHistoryInfo";
    static final String WDJ_CALLER = "secret.wdj.client";
    private static final String WDJ_SALT = "LVJd97AbRtikeYRRhi3ocdwSD";
    static final int WDJ_PAGE_SIZE = 20;
    private static final int WDJ_CONNECT_TIMEOUT_MS = 4_000;
    private static final int WDJ_READ_TIMEOUT_MS = 7_000;
    private static final String WDJ_API_UA = "Dalvik/2.1.0 (Linux; U; Android 15; AppMarket)";
    private static final String WDJ_DOWNLOAD_UA =
            "Mozilla/4.0 (compatible; MSIE 7.0; Windows NT 5.2; Trident/4.0; "
                    + ".NET CLR 1.1.4322; .NET CLR 2.0.50727; .NET CLR 3.0.04506.30; "
                    + ".NET CLR 3.0.4506.2152; .NET CLR 3.5.30729)";

    enum Source {
        HAIS("hais", "HAIS 历史库"),
        WANDOUJIA("wandoujia", "豌豆荚历史库"),
        APTOIDE("aptoide", "Aptoide"),
        APKMIRROR("apkmirror", "APKMirror");

        final String key;
        final String label;
        Source(String key, String label) { this.key = key; this.label = label; }

        static Source fromKey(String key) {
            for (Source source : values()) {
                if (source.key.equals(key)) return source;
            }
            return HAIS;
        }

        static Source saved(Context context) {
            return fromKey(context.getSharedPreferences("watch", Context.MODE_PRIVATE).getString(PREF_SOURCE, HAIS.key));
        }

        Source forPackage(String id) {
            if (this == APTOIDE && !AptoideStore.supports(id)) return HAIS;
            if (this == APKMIRROR && !Catalog.listed(id)) return HAIS;
            return this;
        }

        static void save(Context context, Source source) {
            context.getSharedPreferences("watch", Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_SOURCE, (source == null ? HAIS : source).key)
                    .apply();
        }
    }

    static final class VersionEntry {
        final String packageName;
        final String displayName;
        final String versionName;
        final long versionCode;
        final long size;
        final int minSdk;
        final long updatedAtMillis;
        final String downloadUrl;
        final String hash;
        final String shortId;
        final Source source;
        final Map<String, String> downloadHeaders;

        VersionEntry(String packageName, String displayName, String versionName, long versionCode,
                     long size, int minSdk, long updatedAtMillis, String downloadUrl, String hash,
                     String shortId, Source source, Map<String, String> downloadHeaders) {
            this.packageName = packageName;
            this.displayName = displayName;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.size = size;
            this.minSdk = minSdk;
            this.updatedAtMillis = updatedAtMillis;
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl;
            this.hash = hash == null ? "" : hash;
            this.shortId = shortId == null ? "" : shortId;
            this.source = source;
            this.downloadHeaders = downloadHeaders == null ? Collections.emptyMap() : downloadHeaders;
        }
    }

    static final class Page {
        final List<VersionEntry> items;
        final Integer nextOffset;

        Page(List<VersionEntry> items, Integer nextOffset) {
            this.items = items;
            this.nextOffset = nextOffset;
        }
    }

    private static final Random RANDOM = new Random();
    private static final String WDJ_IDENTITY = UUID.randomUUID().toString().replace("-", "");
    private static final long WDJ_JOINED_AT = System.currentTimeMillis();

    private HistoryCatalog() {}

    static Page fetch(String packageName, Source source, int offset) throws Exception {
        if (source == Source.APTOIDE) return AptoideStore.history(packageName, offset);
        if (source == Source.WANDOUJIA) {
            return fetchWandoujia(packageName, offset);
        }
        if (source == Source.HAIS) {
            return fetchHais(packageName, offset);
        }
        throw new IOException("请在 APKMirror 页面中浏览并选择历史版本");
    }

    static Catalog.Release toRelease(VersionEntry entry) throws IOException {
        if (entry == null || entry.source == null || entry.source == Source.APKMIRROR) throw new IOException("历史版本信息无效");
        if (entry.source == Source.APTOIDE) {
            return Catalog.Release.historicalLazy(entry.packageName, entry.versionName, entry.versionCode, entry.size,
                    entry.source.label, () -> AptoideStore.resolveHistory(entry)).fromAptoide(entry.packageName);
        }
        if (entry.source == Source.HAIS) {
            if (!entry.downloadUrl.isEmpty()) {
                return Catalog.Release.historical(
                        entry.packageName, entry.versionName, entry.versionCode, entry.size,
                        upgradeToHttps(entry.downloadUrl), entry.hash, entry.source.label, Collections.emptyMap());
            }
            return Catalog.Release.historicalLazy(
                    entry.packageName, entry.versionName, entry.versionCode, entry.size, entry.source.label,
                    () -> resolveHaisDownload(entry));
        }
        String url = appendWandoujiaSequence(upgradeToHttps(entry.downloadUrl), System.currentTimeMillis());
        return Catalog.Release.historical(
                entry.packageName, entry.versionName, entry.versionCode, entry.size,
                url, entry.hash, entry.source.label, entry.downloadHeaders);
    }

    static Page fetchHais(String packageName, int offset) throws Exception {
        if (packageName == null || packageName.trim().isEmpty()) throw new IOException("HAIS 缺少包名");
        int safeOffset = Math.max(0, offset);
        int pageNum = haisPage(safeOffset);
        String encoded = URLEncoder.encode(packageName.trim(), "UTF-8");
        String url = HAIS_BASE + "/apk/list?packages=" + encoded
                + "&source=&keyword=&pageNum=" + pageNum + "&pageSize=" + HAIS_PAGE_SIZE + "&order=";
        JSONObject data = haisGet(url);
        if (data.optJSONArray("records") == null || data.optInt("current", pageNum) != pageNum) {
            throw new IOException("HAIS 返回的历史版本页无效");
        }
        return parseHaisPage(packageName, data, safeOffset);
    }

    private static int haisPage(int offset) {
        return offset <= 0 ? 1 : (offset - 1) / HAIS_PAGE_SIZE + 2;
    }

    static Page parseHaisPage(String packageName, JSONObject data, int safeOffset) {
        if (data == null) return new Page(Collections.emptyList(), null);
        JSONArray records = data.optJSONArray("records");
        List<VersionEntry> items = new ArrayList<>();
        int rawCount = records == null ? 0 : records.length();
        for (int i = 0; i < rawCount; i++) {
            JSONObject rec = records.optJSONObject(i);
            if (rec == null || rec.isNull("id") || !packageName.equals(rec.optString("packages"))) continue;
            String shortId = rec.optString("id", "").trim();
            if (shortId.isEmpty()) continue;
            String time = rec.optString("addTime");
            if (time.isEmpty()) time = rec.optString("createTime");
            items.add(new VersionEntry(
                    packageName,
                    rec.optString("name", packageName),
                    rec.optString("versionName"),
                    rec.optLong("versionCode", 0L),
                    rec.optLong("size", -1L),
                    rec.optInt("minSdkVersion", 0),
                    parseHaisTime(time),
                    "",
                    rec.optString("md5").toUpperCase(Locale.ROOT),
                    shortId,
                    Source.HAIS,
                    Collections.emptyMap()
            ));
        }
        int current = data.optInt("current", haisPage(safeOffset));
        int pages = data.optInt("pages", 1);
        long offset = (current - 1L) * HAIS_PAGE_SIZE + rawCount;
        Integer next = rawCount > 0 && current < pages && offset > safeOffset && offset <= Integer.MAX_VALUE
                ? (int) offset : null;
        return new Page(items, next);
    }

    static Catalog.Release resolveHaisDownload(VersionEntry entry) throws Exception {
        if (entry.shortId.isEmpty()) throw new IOException("HAIS 缺少历史版本标识");
        String encoded = URLEncoder.encode(entry.shortId, "UTF-8");
        JSONObject info = haisGet(HAIS_BASE + "/apk/getDownInfo?id=" + encoded + "&wx=");
        JSONObject extend = info == null ? null : info.optJSONObject("extend");
        JSONArray urls = extend == null ? null : extend.optJSONArray("downUrls");
        String direct = "";
        if (urls != null) {
            for (int i = 0; i < urls.length(); i++) {
                String candidate = urls.optString(i, "").trim();
                if (!candidate.isEmpty()) { direct = candidate; break; }
            }
        }
        if (direct.isEmpty()) throw new IOException("HAIS 未提供该历史版本的下载直链");
        String versionName = info.optString("versionName", entry.versionName);
        long versionCode = info.optLong("versionCode", entry.versionCode);
        if (!entry.packageName.equals(info.optString("packages", entry.packageName))
                || (entry.versionCode > 0 && entry.versionCode != versionCode)
                || (!entry.versionName.isEmpty() && !entry.versionName.equals(versionName))) {
            throw new IOException("商店版本已变化，请重新检查");
        }
        long size = info.optLong("size", entry.size);
        String md5 = info.optString("md5", entry.hash).toUpperCase(Locale.ROOT);
        if (!md5.matches("[A-F0-9]{32}")) md5 = "";
        return Catalog.Release.historical(
                entry.packageName, versionName, versionCode, size,
                upgradeToHttps(direct), md5, Source.HAIS.label, Collections.emptyMap());
    }

    static Map<String, String> haisSignHeaders(long timestampMillis) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Platform", "ApkBox");
        headers.put("X-AppId", HAIS_APP_ID);
        headers.put("X-AppToken", "");
        headers.put("X-Sign", md5Lower(HAIS_APP_ID + timestampMillis));
        headers.put("User-Agent", "WatchCompanion (HAIS APK archive source)");
        return headers;
    }

    private static JSONObject haisGet(String url) throws Exception {
        String body = httpGet(url, haisSignHeaders(System.currentTimeMillis()), 512 * 1024);
        JSONObject envelope = new JSONObject(body);
        if (envelope.optInt("code", -1) != 200 || envelope.isNull("data")) {
            String msg = envelope.optString("message");
            throw new IOException("HAIS 接口返回异常：" + (msg.isEmpty() ? "code=" + envelope.optInt("code", -1) : msg));
        }
        return envelope.getJSONObject("data");
    }

    static Page fetchWandoujia(String packageName, int offset) throws Exception {
        int safeOffset = Math.max(0, offset);
        JSONObject data = new JSONObject();
        data.put("offset", safeOffset);
        data.put("appId", 0L);
        data.put("count", WDJ_PAGE_SIZE);
        data.put("packageName", packageName);
        data.put("page", safeOffset / WDJ_PAGE_SIZE + 1);

        JSONObject envelope = new JSONObject();
        envelope.put("id", System.currentTimeMillis() * 1000L + RANDOM.nextInt(1000));
        envelope.put("client", wandoujiaClientIdentity());
        envelope.put("data", data);
        envelope.put("sign", wandoujiaDirectSign(data));
        envelope.put("encrypt", "md5");

        String responseText = httpPostJson(WDJ_BASE + WDJ_HISTORY_PATH, envelope.toString(), WDJ_API_UA, 512 * 1024);
        return parseWandoujiaPage(packageName, new JSONObject(responseText));
    }

    static Page parseWandoujiaPage(String packageName, JSONObject root) throws IOException {
        JSONObject state = root.optJSONObject("state");
        long code = state == null ? -1L : state.optLong("code", -1L);
        if (code != 2000000L) {
            String tips = state == null ? "" : state.optString("tips");
            if (tips.isEmpty() && state != null) tips = state.optString("msg");
            throw new IOException(tips.isEmpty() ? "豌豆荚历史版本查询失败 (" + code + ")" : tips);
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) return new Page(Collections.emptyList(), null);
        String pkg = data.optString("packageName", packageName);
        if (!packageName.equals(pkg)) throw new IOException("豌豆荚返回的包名不匹配");
        String displayName = data.optString("appName", pkg);
        JSONArray previous = data.optJSONArray("previousVersions");
        List<VersionEntry> items = new ArrayList<>();
        if (previous != null) {
            for (int i = 0; i < previous.length(); i++) {
                JSONObject item = previous.optJSONObject(i);
                if (item == null) continue;
                String downloadUrl = item.optString("downloadUrl");
                if (downloadUrl.isEmpty()) continue;
                long size = parseLongOrDefault(urlParam(downloadUrl, "size"), -1L);
                if (size <= 0) {
                    long kib = item.optLong("size", 0L);
                    size = kib > 0 ? kib * 1024L : -1L;
                }
                String md5 = urlParam(downloadUrl, "md5");
                md5 = md5 == null ? "" : md5.toUpperCase(Locale.ROOT);
                if (!md5.matches("[A-F0-9]{32}")) md5 = "";
                long updated = item.optLong("updateTime", 0L);
                if (updated <= 0) updated = item.optLong("createTime", 0L);
                if (updated > 0 && updated < 10_000_000_000L) updated *= 1000L;
                items.add(new VersionEntry(
                        pkg,
                        displayName,
                        item.optString("versionName"),
                        item.optLong("versionCode", 0L),
                        size,
                        item.optInt("minSdkVersion", 0),
                        updated,
                        downloadUrl,
                        md5,
                        "",
                        Source.WANDOUJIA,
                        wandoujiaDownloadHeaders()
                ));
            }
        }
        int nextOffset = data.optInt("nextOffset", -1);
        return new Page(items, nextOffset >= 0 ? nextOffset : null);
    }

    static String wandoujiaDirectSign(JSONObject data) {
        TreeMap<String, Object> sorted = new TreeMap<>();
        java.util.Iterator<String> keys = data.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            sorted.put(key, data.opt(key));
        }
        StringBuilder canonical = new StringBuilder(WDJ_CALLER);
        for (Map.Entry<String, Object> entry : sorted.entrySet()) {
            canonical.append(entry.getKey()).append('=');
            Object value = entry.getValue();
            canonical.append(value == null || value == JSONObject.NULL ? "null" : String.valueOf(value));
        }
        return md5Lower(canonical.toString() + WDJ_SALT);
    }

    static String appendWandoujiaSequence(String url, long sequence) {
        if (url.contains("?seq=") || url.contains("&seq=")) return url;
        return url + (url.contains("?") ? "&seq=" : "?seq=") + sequence;
    }

    static Map<String, String> wandoujiaDownloadHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "image/gif, image/jpeg, image/pjpeg, */*");
        headers.put("Accept-Language", "zh-CN");
        headers.put("User-Agent", WDJ_DOWNLOAD_UA);
        headers.put("Charset", "UTF-8");
        headers.put("p", Integer.toString(Math.abs(RANDOM.nextInt())));
        headers.put("u", Integer.toString(Math.abs(RANDOM.nextInt())));
        return headers;
    }

    private static JSONObject wandoujiaClientIdentity() throws Exception {
        JSONObject ex = new JSONObject();
        ex.put("osVersion", 35);
        ex.put("ch", "wap_seo_others_homepage");
        ex.put("productId", 2011);
        ex.put("brand", "generic");
        ex.put("udid", WDJ_IDENTITY);
        ex.put("utdid", WDJ_IDENTITY.substring(0, Math.min(24, WDJ_IDENTITY.length())));
        ex.put("utoken", "");
        ex.put("joinTime", WDJ_JOINED_AT);
        ex.put("aid", WDJ_IDENTITY);

        JSONObject client = new JSONObject();
        client.put("caller", WDJ_CALLER);
        client.put("ex", ex);
        client.put("guestMode", true);
        client.put("versionCode", 803110002);
        client.put("VName", "8.3.11.2");
        client.put("puid", "");
        client.put("uuid", WDJ_IDENTITY);
        client.put("umid", "");
        client.put("recognition", "0_0");
        client.put("androidId", WDJ_IDENTITY.substring(0, Math.min(16, WDJ_IDENTITY.length())));
        return client;
    }

    private static String httpGet(String endpoint, Map<String, String> headers, int limit) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection) Catalog.https(endpoint).openConnection();
        http.setInstanceFollowRedirects(true);
        http.setConnectTimeout(10000);
        http.setReadTimeout(20000);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            http.setRequestProperty(entry.getKey(), entry.getValue());
        }
        try {
            int status = http.getResponseCode();
            if (status != 200) throw new NetworkErrors.HttpFailure(status);
            return readAll(http.getInputStream(), limit);
        } finally {
            http.disconnect();
        }
    }

    private static String httpPostJson(String endpoint, String body, String ua, int limit) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection) Catalog.https(endpoint).openConnection();
        http.setInstanceFollowRedirects(false);
        http.setConnectTimeout(WDJ_CONNECT_TIMEOUT_MS);
        http.setReadTimeout(WDJ_READ_TIMEOUT_MS);
        try {
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            http.setRequestProperty("User-Agent", ua);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            int status = http.getResponseCode();
            if (status != 200) throw new NetworkErrors.HttpFailure(status);
            return readAll(http.getInputStream(), limit);
        } finally {
            http.disconnect();
        }
    }

    private static String readAll(InputStream in, int limit) throws IOException {
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = stream.read(buf)) != -1) {
                if (out.size() + n > limit) throw new IOException("历史版本数据过大");
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    static long parseHaisTime(String text) {
        if (text == null || text.trim().isEmpty()) return 0L;
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
            fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            Date parsed = fmt.parse(text.trim().replace('/', '-'));
            return parsed == null ? 0L : parsed.getTime();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    static String upgradeToHttps(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.regionMatches(true, 0, "http://", 0, 7)) {
            return "https://" + trimmed.substring(7);
        }
        return trimmed;
    }

    static String urlParam(String url, String key) {
        int q = url.indexOf('?');
        if (q < 0) return null;
        String[] parts = url.substring(q + 1).split("&");
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq > 0 && key.equals(part.substring(0, eq))) {
                return part.substring(eq + 1);
            }
        }
        return null;
    }

    private static long parseLongOrDefault(String value, long fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try { return Long.parseLong(value); } catch (NumberFormatException ignored) { return fallback; }
    }

    static String md5Lower(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            return Catalog.hex(digest).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
