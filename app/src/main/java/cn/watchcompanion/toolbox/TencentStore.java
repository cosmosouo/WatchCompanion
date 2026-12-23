package cn.watchcompanion.toolbox;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.Locale;

final class TencentStore {
    static final String DETAIL = "https://upage.html5.qq.com/wechat-apkinfo";

    static Catalog.Release lookup(String id) throws Exception {
        JSONObject response;
        try {
            String body = new JSONObject().put("packagename", id).toString();
            response = new JSONObject(Catalog.post(DETAIL, "application/json", body, 2 * 1024 * 1024));
        } catch (IOException | JSONException unavailable) {
            // Older clients used the same store's public version page. Keep that route for outages.
            return Catalog.parseStore(Catalog.text(Catalog.Store.TENCENT.page(id), 3 * 1024 * 1024), id);
        }
        return parse(response, id);
    }

    static Catalog.Release parse(JSONObject root, String id) throws Exception {
        if (root.optInt("ret", -1) != 0) throw new IOException("应用宝未能返回版本信息");
        JSONObject item = root.getJSONObject("app_detail_records").optJSONObject(id);
        if (item == null) throw new IOException("应用宝未收录此包名");
        JSONObject app = item.getJSONObject("app_info");
        JSONObject apk = item.getJSONObject("apk_all_data");
        if (!id.equals(app.optString("package_name")) || !id.equals(apk.optString("package_name")))
            throw new IOException("应用宝记录的包名不匹配");
        String url = text(apk, "url");
        if (app.optInt("online_status", 1) == 0 || url.isEmpty()) throw new IOException("应用宝暂未提供安装包");
        if (url.startsWith("//")) url = "https:" + url;
        if (url.regionMatches(true, 0, "http://", 0, 7)) url = "https://" + url.substring(7);
        String version = text(apk, "version_name");
        long code = -1;
        if (!text(apk, "version_code").isEmpty()) {
            try { code = Long.parseLong(text(apk, "version_code")); }
            catch (NumberFormatException invalid) { throw new IOException("应用宝版本号格式异常"); }
        }
        if (code <= 0 && version.isEmpty()) throw new IOException("应用宝未返回版本信息");
        String sha = text(apk, "sha256"), md5 = text(apk, "apk_md5");
        if ((!sha.isEmpty() && !sha.matches("(?i)[0-9a-f]{64}")) || (!md5.isEmpty() && !md5.matches("(?i)[0-9a-f]{32}")))
            throw new IOException("应用宝文件摘要格式异常");
        String hash = sha.isEmpty() ? md5 : sha;
        String iconUrl = text(app, "icon_url");
        if (iconUrl.isEmpty()) iconUrl = text(app, "icon");
        if (iconUrl.isEmpty()) iconUrl = text(apk, "icon_url");
        return new Catalog.Release(version, Catalog.https(url).toString(), hash.toUpperCase(Locale.ROOT),
                apk.optLong("size_byte", -1), code).withIconUrl(iconUrl);
    }

    private static String text(JSONObject item, String field) { return item.isNull(field) ? "" : item.optString(field).trim(); }
}
