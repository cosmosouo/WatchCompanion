package cn.watchcompanion.toolbox;

import android.os.Build;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

final class AptoideStore {
    static final String AUTO = "catalog.aptoideFallback";
    private static final String API = "https://ws75.aptoide.com/api/7/";
    private static final int HISTORY_LIMIT = 20;
    private static final String WEAR_SHA1 = "9CA5170F381919DFE0446FCDAB18B19A143B3163";
    private static final String HEALTH_SHA1 = "9741A0F330DC2E8619B76A2597F308C37DBE30A2";

    static boolean supports(String id) {
        return Catalog.HEALTH.equals(id) || Catalog.WEAR.equals(id)
                || Catalog.MONITOR.equals(id) || Catalog.SMART_SWITCH.equals(id);
    }

    static boolean allowed(String url) {
        return url.length() <= 2048 && url.matches("https://pool\\.apk\\.aptoide\\.com/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-][a-zA-Z0-9._-]*\\.apk");
    }

    static Catalog.Release lookup(String id) throws IOException {
        if (!supports(id)) throw new IOException("Aptoide 暂无此应用的已核对渠道");
        return lookup(id, Catalog.Store.APTOIDE.page(id), null);
    }

    static HistoryCatalog.Page history(String id, int offset) throws IOException {
        if (!supports(id)) throw new IOException("Aptoide 暂无此应用的已核对渠道");
        int start = Math.max(0, offset);
        String endpoint = API + "listAppVersions/package_name=" + id + "/limit=" + HISTORY_LIMIT + "/offset=" + start;
        try {
            JSONObject root = new JSONObject(Catalog.text(endpoint, 1024 * 1024));
            if (!"OK".equals(root.getJSONObject("info").getString("status"))) throw new IOException("Aptoide 暂无可用版本");
            JSONArray list = root.getJSONArray("list");
            var entries = new ArrayList<HistoryCatalog.VersionEntry>();
            var seen = new HashSet<Long>();
            for (int index = 0; index < list.length(); index++) {
                try {
                    JSONObject app = list.getJSONObject(index);
                    JSONObject file = app.getJSONObject("file");
                    long appId = app.getLong("id");
                    if (appId <= 0 || !id.equals(app.getString("package"))) continue;
                    checkDistribution(id, app, file);
                    JSONObject signature = file.optJSONObject("signature");
                    if (signature != null && !signature.isNull("sha1") && !matchesPublisher(id, signature)) continue;
                    String version = file.getString("vername").trim();
                    String digest = file.getString("md5sum").toUpperCase(Locale.ROOT);
                    long code = file.getLong("vercode");
                    long size = file.getLong("filesize");
                    if (!validVersion(version, code, size, digest) || !seen.add(code)) continue;
                    entries.add(new HistoryCatalog.VersionEntry(id, app.optString("name", id), version, code, size,
                            file.getJSONObject("hardware").getInt("sdk"), 0, "", digest, Long.toString(appId),
                            HistoryCatalog.Source.APTOIDE, null));
                } catch (JSONException | IOException invalid) { }
            }
            Integer next = list.length() == HISTORY_LIMIT && start <= Integer.MAX_VALUE - HISTORY_LIMIT
                    ? start + HISTORY_LIMIT : null;
            return new HistoryCatalog.Page(entries, next);
        } catch (JSONException malformed) {
            throw new IOException("Aptoide 返回的版本信息不完整", malformed);
        }
    }

    static Catalog.Release resolveHistory(HistoryCatalog.VersionEntry entry) throws IOException {
        if (!supports(entry.packageName) || !entry.shortId.matches("[1-9][0-9]{0,18}")) {
            throw new IOException("历史版本信息无效");
        }
        return lookup(entry.packageName, API + "app/get/app_id=" + entry.shortId, entry);
    }

    private static Catalog.Release lookup(String id, String endpoint, HistoryCatalog.VersionEntry selected) throws IOException {
        String response = Catalog.text(endpoint, 1024 * 1024);
        try {
            JSONObject root = new JSONObject(response);
            JSONObject meta = root.getJSONObject("nodes").getJSONObject("meta");
            if (!"OK".equals(root.getJSONObject("info").getString("status"))
                    || !"OK".equals(meta.getJSONObject("info").getString("status")))
                throw new IOException("Aptoide 暂无可用版本");
            JSONObject app = meta.getJSONObject("data");
            if (!id.equals(app.getString("package"))) throw new IOException("Aptoide 返回的包名不匹配");
            JSONObject file = app.getJSONObject("file");
            checkDistribution(id, app, file);

            // The catalogue exposes SHA-1. Apps.verify checks the actual APK's SHA-256 signing certificate.
            if (!matchesPublisher(id, file.getJSONObject("signature")))
                throw new IOException("Aptoide 返回的发布者或文件状态未通过核对");
            String url = file.getString("path");
            String digest = file.getString("md5sum").toUpperCase(Locale.ROOT);
            String version = file.getString("vername").trim();
            long code = Long.parseLong(file.getString("vercode"));
            long size = Long.parseLong(file.getString("filesize"));
            if (!validVersion(version, code, size, digest) || !allowed(url))
                throw new IOException("Aptoide 的版本或文件信息无效");
            if (selected != null && (!selected.shortId.equals(app.getString("id")) || selected.versionCode != code
                    || !selected.versionName.equals(version) || selected.size != size || !digest.equals(selected.hash))) {
                throw new IOException("商店版本已变化，请重新检查");
            }
            return new Catalog.Release(version, url, digest, size, code).withIconUrl(app.optString("icon", ""));
        } catch (JSONException | NumberFormatException malformed) {
            throw new IOException("Aptoide 返回的版本信息不完整", malformed);
        }
    }

    private static boolean matchesPublisher(String id, JSONObject signature) {
        String pin = Catalog.mirrorPin(id);
        String reported = signature.optString("sha1", "").replace(":", "");
        return Catalog.WEAR_CERT.equals(pin) && WEAR_SHA1.equalsIgnoreCase(reported)
                || Catalog.HEALTH_CERT.equals(pin) && HEALTH_SHA1.equalsIgnoreCase(reported);
    }

    private static boolean validVersion(String version, long code, long size, String digest) {
        return version.length() <= 128 && version.matches("[0-9][0-9A-Za-z._-]*") && code > 0
                && size > 0 && size <= Transfers.LIMIT && digest.matches("[0-9A-F]{32}");
    }

    private static void checkDistribution(String id, JSONObject app, JSONObject file) throws JSONException, IOException {
        if (!app.isNull("pay") || needsExtraFiles(app) || needsExtraFiles(file))
            throw new IOException("Aptoide 仅支持免费的完整 APK");
        if (!"TRUSTED".equals(file.getJSONObject("malware").getString("rank")))
            throw new IOException("Aptoide 返回的发布者或文件状态未通过核对");
        if (Catalog.SMART_SWITCH.equals(id) && !"appupdater".equals(app.getJSONObject("store").getString("name")))
            throw new IOException("Aptoide 返回的 S 换机助手渠道不匹配");
        checkDevice(file.getJSONObject("hardware"));
    }

    private static boolean needsExtraFiles(JSONObject data) {
        for (String field : new String[]{"aab", "obb", "splits", "required_splits", "split_apks"}) {
            if (data.isNull(field) || Boolean.FALSE.equals(data.opt(field))) continue;
            JSONArray parts = data.optJSONArray(field);
            if (parts == null || parts.length() > 0) return true;
        }
        return false;
    }

    private static void checkDevice(JSONObject hardware) throws JSONException, IOException {
        int minSdk = hardware.getInt("sdk");
        if (minSdk < 1 || minSdk > Build.VERSION.SDK_INT) throw new IOException("这个版本与本机 Android 版本不兼容");
        JSONArray cpus = hardware.getJSONArray("cpus");
        if (cpus.length() == 0) return;
        List<String> supported = Arrays.asList(Build.SUPPORTED_ABIS);
        for (int i = 0; i < cpus.length(); i++) {
            if (supported.contains(cpus.getString(i))) return;
        }
        throw new IOException("这个版本不支持本机处理器");
    }
}
