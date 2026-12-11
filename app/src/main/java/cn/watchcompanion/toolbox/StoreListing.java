package cn.watchcompanion.toolbox;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public storefront metadata. A listing can exist even when the store selects the version per device. */
final class StoreListing {
    private static final Pattern TAG = Pattern.compile("<(?:meta|link)\\b[^>]{0,8192}>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile("([\\w:-]+)\\s*=\\s*([\"'])(.*?)\\2", Pattern.DOTALL);
    private static final Pattern JSON_LD = Pattern.compile("<script\\b[^>]{0,512}type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern PLAY_DATA = Pattern.compile("AF_initDataCallback\\(\\{\\s*key:\\s*['\"]ds:5['\"][^{}]{0,160}?data:\\s*(?=\\[)");

    static Catalog.Release lookup(Catalog.Store store, String id) throws Exception {
        String url = store.page(id) + (store == Catalog.Store.PLAY ? "&hl=en" : "");
        return parse(store, id, Catalog.text(url, 5 * 1024 * 1024));
    }
    static String decode(String value) {
        return value.replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"").replace("&#39;", "'");
    }
    private static String attribute(String tag, String key) {
        Matcher m = ATTRIBUTE.matcher(tag);
        while (m.find()) if (key.equalsIgnoreCase(m.group(1))) return decode(m.group(3)).trim();
        return "";
    }
    private static boolean matches(String url, Catalog.Store store, String id) {
        try {
            URI actual = URI.create(url), expected = URI.create(store.page(id));
            if (!"https".equalsIgnoreCase(actual.getScheme()) || !expected.getHost().equalsIgnoreCase(actual.getHost())
                    || actual.getUserInfo() != null || (actual.getPort() != -1 && actual.getPort() != 443) || !expected.getPath().equals(actual.getPath())) return false;
            if (store == Catalog.Store.GALAXY) return true;
            if (actual.getRawQuery() == null) return false;
            int count = 0;
            for (String part : actual.getRawQuery().split("&")) {
                if (!part.startsWith("id=")) continue;
                if (!part.equals("id=" + id)) return false;
                count++;
            }
            return count == 1;
        } catch (IllegalArgumentException e) { return false; }
    }
    static Catalog.Release parse(Catalog.Store store, String id, String html) throws IOException {
        String canonical = "", og = "", title = "";
        Matcher tags = TAG.matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if ("canonical".equalsIgnoreCase(attribute(tag, "rel"))) {
                canonical = attribute(tag, "href");
                if (!matches(canonical, store, id)) throw new IOException(store.label + " 详情页包名不匹配");
            }
            String property = attribute(tag, "property");
            if ("og:url".equalsIgnoreCase(property)) {
                og = attribute(tag, "content");
                if (!matches(og, store, id)) throw new IOException(store.label + " 详情页包名不匹配");
            }
            if ("og:title".equalsIgnoreCase(property)) title = attribute(tag, "content");
        }
        if (title.isEmpty() || (canonical.isEmpty() && og.isEmpty())) throw new IOException(store.label + " 未返回此包名的公开详情");
        Matcher schemas = JSON_LD.matcher(html);
        while (schemas.find()) {
            try {
                JSONObject schema = new JSONObject(schemas.group(1));
                String type = schema.optString("@type", "");
                if (!"SoftwareApplication".equalsIgnoreCase(type) && !"MobileApplication".equalsIgnoreCase(type)) continue;
                String url = schema.optString("url", "");
                if (!url.isEmpty() && !matches(url, store, id)) continue;
                String version = version(schema.opt("softwareVersion"));
                if (!version.isEmpty()) return Catalog.Release.listing(version, -1);
            } catch (JSONException ignored) { /* HTML may include unrelated structured data. */ }
        }
        return Catalog.Release.listing(store == Catalog.Store.PLAY ? playVersion(html) : "", -1);
    }
    private static String version(Object value) {
        if (!(value instanceof String)) return "";
        String s = ((String) value).trim();
        if (s.length() > 120 || s.isEmpty() || !s.matches(".*[0-9].*") || s.toLowerCase(Locale.ROOT).contains("varies with device")) return "";
        return s;
    }
    private static String playVersion(String html) {
        Matcher m = PLAY_DATA.matcher(html);
        if (m.find()) {
            try {
                Object value = new JSONTokener(html.substring(m.end())).nextValue();
                for (int i : new int[]{1, 2, 140, 0, 0, 0}) {
                    if (!(value instanceof JSONArray)) return "";
                    value = ((JSONArray) value).opt(i);
                }
                return version(value);
            } catch (JSONException ignored) { /* Version is optional in the public Play listing. */ }
        }
        return "";
    }
}
