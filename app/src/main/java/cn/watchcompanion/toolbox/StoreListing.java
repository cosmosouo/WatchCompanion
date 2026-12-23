package cn.watchcompanion.toolbox;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Samsung's public product details can also advertise an official standalone APK. */
final class StoreListing {
    private static final Pattern TAG = Pattern.compile("<(?:meta|link)\\b[^>]{0,8192}>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile("([\\w:-]+)\\s*=\\s*([\"'])(.*?)\\2", Pattern.DOTALL);
    private static final Pattern JSON_LD = Pattern.compile("<script\\b[^>]{0,512}type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static Catalog.Release lookup(String id) throws Exception {
        String url = Catalog.Store.GALAXY.page(id);
        return parse(id, Catalog.text(url, 5 * 1024 * 1024));
    }
    static String decode(String value) {
        return value.replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"").replace("&#39;", "'");
    }
    private static String attribute(String tag, String key) {
        Matcher m = ATTRIBUTE.matcher(tag);
        while (m.find()) if (key.equalsIgnoreCase(m.group(1))) return decode(m.group(3)).trim();
        return "";
    }
    private static boolean matches(String url, String id) {
        try {
            URI actual = URI.create(url);
            if (!"https".equalsIgnoreCase(actual.getScheme()) || actual.getUserInfo() != null
                    || (actual.getPort() != -1 && actual.getPort() != 443) || actual.getHost() == null) {
                return false;
            }
            String host = actual.getHost().toLowerCase(Locale.ROOT);
            String path = actual.getPath();
            if (("apps.galaxyappstore.com".equals(host) || "galaxystore.samsung.com".equals(host))
                    && ("/detail/" + id).equals(path)) {
                return true;
            }
            if ("apps.samsung.com".equals(host) && "/appquery/appDetail.as".equals(path)) {
                return id.equals(queryParam(actual.getRawQuery(), "appId"));
            }
            return false;
        } catch (IllegalArgumentException e) { return false; }
    }
    private static String queryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq);
            if (key.equalsIgnoreCase(name)) return pair.substring(eq + 1);
        }
        return "";
    }
    static Catalog.Release parse(String id, String html) throws IOException {
        String canonical = "", og = "", title = "", iconUrl = "";
        Matcher tags = TAG.matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if ("canonical".equalsIgnoreCase(attribute(tag, "rel"))) {
                canonical = attribute(tag, "href");
                if (!matches(canonical, id)) throw new IOException("三星详情页包名不匹配");
            }
            String property = attribute(tag, "property");
            if ("og:url".equalsIgnoreCase(property)) {
                og = attribute(tag, "content");
                if (!matches(og, id)) throw new IOException("三星详情页包名不匹配");
            }
            if ("og:title".equalsIgnoreCase(property)) title = attribute(tag, "content");
            if ("og:image".equalsIgnoreCase(property) && iconUrl.isEmpty()) iconUrl = attribute(tag, "content");
        }
        if (title.isEmpty() || (canonical.isEmpty() && og.isEmpty())) throw new IOException("三星未返回此包名的公开详情");
        String publishedVersion = "";
        Matcher schemas = JSON_LD.matcher(html);
        while (schemas.find()) {
            try {
                JSONObject schema = new JSONObject(schemas.group(1));
                String type = schema.optString("@type", "");
                if (!"SoftwareApplication".equalsIgnoreCase(type) && !"MobileApplication".equalsIgnoreCase(type)) continue;
                String url = schema.optString("url", "");
                if (!url.isEmpty() && !matches(url, id)) continue;
                String version = version(schema.opt("softwareVersion"));
                if (!version.isEmpty()) publishedVersion = version;
                if (iconUrl.isEmpty()) iconUrl = schema.optString("image", "");
                String address = schema.optString("downloadUrl", "");
                if (!address.isEmpty() && !url.isEmpty()) {
                    URI file = URI.create(address); String host = file.getHost();
                    if (host != null && (host.endsWith(".samsung.cn") || host.endsWith(".samsungapps.com") || host.endsWith(".galaxyappstore.com"))
                            && file.getPath().toLowerCase(Locale.ROOT).endsWith(".apk")) return new Catalog.Release(version, Catalog.https(address).toString(), "", -1, -1).withIconUrl(iconUrl);
                }
            } catch (JSONException | IllegalArgumentException ignored) { /* HTML may include unrelated structured data. */ }
        }
        return Catalog.Release.listing(publishedVersion, -1).withIconUrl(iconUrl);
    }
    private static String version(Object value) {
        if (!(value instanceof String)) return "";
        String s = ((String) value).trim();
        if (s.length() > 120 || s.isEmpty() || !s.matches(".*[0-9].*") || s.toLowerCase(Locale.ROOT).contains("varies with device")) return "";
        return s;
    }
}
