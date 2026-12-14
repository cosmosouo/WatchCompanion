package cn.watchcompanion.toolbox;

import android.os.Build;
import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlSerializer;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** China catalogue. A catalogue check only reads product data. Resolve a file on an explicit download. */
final class GalaxyStore {
    static final String ODS = "https://cn-ms.galaxyappstore.com/ods.as";
    static final String WEAR_PAGE = "https://apps.samsung.cn/gear";
    private static final Pattern HREF = Pattern.compile("\\bhref\\s*=\\s*([\"'])(https?://[^\"'<>\\s]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEAR_APK = Pattern.compile("(?i).*/(?:User_)?GalaxyWearable_([0-9]+(?:\\.[0-9]+)+)(?:_[a-z0-9-]+)*\\.apk");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH", Locale.ROOT).withZone(ZoneOffset.UTC);
    private final String session = UUID.randomUUID().toString();
    private final String catalogueId = digest(session + "kjk3syk6wkj5");

    static Catalog.Release lookup(String id, long installedCode) throws Exception {
        if (Catalog.WEAR.equals(id)) {
            // Samsung publishes this package directly for non-Galaxy phones. Its CDN URL expires.
            try {
                Catalog.Release file = wearable(Catalog.text(WEAR_PAGE, 512 * 1024));
                return Catalog.Release.onDownload(file.name, -1, -1, () -> wearable(Catalog.text(WEAR_PAGE, 512 * 1024)));
            } catch (IOException unavailable) { /* The same publisher also lists it in Galaxy Store. */ }
        }
        try {
            return new GalaxyStore().product(id, installedCode);
        } catch (IOException failure) {
            try { return StoreListing.lookup(id); }
            catch (Exception pageFailure) { failure.addSuppressed(pageFailure); throw failure; }
        }
    }

    static Catalog.Release wearable(String page) throws IOException {
        Matcher links = HREF.matcher(page);
        while (links.find()) {
            String address = StoreListing.decode(links.group(2));
            URL url = new URL(address);
            String host = url.getHost().toLowerCase(Locale.ROOT);
            Matcher name = WEAR_APK.matcher(url.getPath());
            if (!host.endsWith(".samsungapps.com") && !host.endsWith(".galaxyappstore.com") && !host.endsWith(".samsung.cn")) continue;
            if (name.matches()) return new Catalog.Release(name.group(1), Catalog.https(address).toString(), "", -1, -1);
        }
        throw new IOException("三星官方下载页未提供穿戴应用的完整 APK");
    }

    private Catalog.Release product(String id, long installedCode) throws IOException {
        Map<String,String> search = fields("keyword", id, "startNum", "1", "endNum", "20", "alignOrder", "bestMatch",
                "imgWidth", "135", "imgHeight", "135", "contentType", "all", "storeContentType", "Apps",
                "status", "0", "qlDomainCode", "sa", "qlDeviceType", "phone", "qlInputMethod", "", "runestoneYn", "N");
        Map<String,String> item = selectProduct(id, call("2040", "searchProductListEx2Notc", search));
        String product = value(item, "productID");
        Map<String,String> main = detail(id, product);
        Map<String,String> metadata = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        metadata.putAll(item); main.forEach((key, val) -> { if (!val.isEmpty()) metadata.put(key, val); });
        String name = value(metadata, "version", "versionName");
        long code = number(metadata, "versionCode");
        if (name.isEmpty() && code <= 0) throw new IOException("三星未返回该应用的版本");
        String price = value(metadata, "sellingPrice", "price");
        boolean partner = "1".equals(value(item, "linkProductYn"));
        if (!installable(main) || ((partner || installedCode <= 0) && !freeProduct(price))) return Catalog.Release.listing(name, code);
        return Catalog.Release.onDownload(name, code, number(metadata, "realContentSize", "realContentsSize", "contentsSize"), () ->
                download(id, product, partner, value(item, "usedApi", "lastInterfaceName"), installedCode, name, code));
    }
    static Map<String,String> selectProduct(String id, List<Map<String,String>> rows) throws IOException {
        for (Map<String,String> row : rows) {
            if (id.equals(value(row, "GUID", "packageName")) && samePackage(row, id) && !value(row, "productID").isEmpty() && installable(row)) return row;
        }
        throw new IOException("三星国区未返回适配此设备的同包名商品");
    }
    private static boolean samePackage(Map<String,String> row, String id) {
        String guid = value(row, "GUID"), packageName = value(row, "packageName");
        return (guid.isEmpty() || id.equals(guid)) && (packageName.isEmpty() || id.equals(packageName));
    }
    private static boolean installable(Map<String,String> row) {
        return !"Y".equalsIgnoreCase(value(row, "playStoreProductYN")) && !"N".equalsIgnoreCase(value(row, "installable"))
                && !"N".equalsIgnoreCase(value(row, "installableYN"));
    }
    private Map<String,String> detail(String id, String product) throws IOException {
        List<Map<String,String>> rows = call("2290", "guidProductDetailExMain", fields("GUID", id, "productID", product,
                "productImgWidth", "135", "productImgHeight", "135", "lkAppIncludedYN", "Y", "predeployed", "0", "triggeredFrom", "detail"));
        for (Map<String,String> row : rows) {
            String guid = value(row, "GUID", "packageName"), sku = value(row, "productID");
            if ((!guid.isEmpty() || !sku.isEmpty()) && samePackage(row, id) && (sku.isEmpty() || product.equals(sku))) return row;
        }
        throw new IOException("三星商品详情与所选应用不匹配");
    }
    private Catalog.Release download(String id, String product, boolean partner, String lastApi, long installedCode, String name, long code) throws IOException {
        List<Map<String,String>> rows;
        if (partner || installedCode <= 0) {
            Map<String,String> offer = detail(id, product);
            if (!installable(offer) || !freeProduct(value(offer, "sellingPrice", "price"))) throw new IOException("三星国区当前未提供可免费下载的适配版本");
        }
        if (partner) {
            rows = call("2801", "downloadInfoForTencent", fields("GUID", id, "tencentSource", "general", "lastInterfaceName",
                    lastApi.isEmpty() ? "searchProductListEx2Notc" : lastApi));
        } else if (installedCode > 0) {
            rows = call("2311", "downloadEx2", fields("GUID", id, "productID", product, "versionCode", Long.toString(installedCode),
                    "dowloadType", "new", "autoUpdateYN", "N", "deepLinkSource", "N", "predeployed", "0", "resumeYN", "N", "loadType", "1"));
        } else {
            rows = call("3010", "easybuyPurchase", fields("GUID", id, "productID", product, "couponIssuedSEQ", "", "paymentAmountPrice", "",
                    "testPurchaseYn", "N", "autoUpdateYN", "N", "deepLinkSource", "N", "resumeYN", "N", "userID", "", "predeployed", "0"));
        }
        // A free first install may have an empty order response. Ask the same catalogue for a full file without an installed version.
        if (!partner && installedCode <= 0 && emptyOffer(rows, id, product)) {
            rows = call("2311", "downloadEx2", fields("GUID", id, "productID", product, "dowloadType", "new", "autoUpdateYN", "N", "deepLinkSource", "N", "predeployed", "0", "resumeYN", "N"));
        }
        for (Map<String,String> row : rows) {
            if (!samePackage(row, id)) continue;
            if (!value(row, "productID").isEmpty() && !product.equals(value(row, "productID"))) continue;
            String url = value(row, "downLoadURI", "downloadURI");
            if (url.isEmpty() || !installable(row)) continue;
            URL full = Catalog.https(url);
            String path = full.getPath().toLowerCase(Locale.ROOT);
            if (path.matches(".*\\.(patch|delta|xdelta|apks|xapk|apkm|zip)$") || url.equals(value(row, "deltaDownloadURI", "patchDownloadURI"))
                    || !value(row, "splitName").isEmpty()) continue;
            String fileName = value(row, "version", "versionName"); long fileCode = number(row, "versionCode");
            if ((!fileName.isEmpty() && !name.isEmpty() && !name.equals(fileName)) || (fileCode > 0 && code > 0 && code != fileCode))
                throw new IOException("三星商店版本已变化，请重新检查");
            if (partner) {
                Map<String,String> order = fields("GUID", id, "productID", product, "autoUpdateYN", "N", "versionCode", Long.toString(fileCode > 0 ? fileCode : code));
                if (installedCode > 0) order.put("loadType", "1");
                call("3013", "createOrderForTencent", order);
            }
            return new Catalog.Release(fileName.isEmpty() ? name : fileName, full.toString(), "",
                    number(row, "contentsSize", "realContentSize", "realContentsSize"), fileCode > 0 ? fileCode : code);
        }
        throw new IOException("三星未向此设备提供完整安装包，可在助手内换源查找");
    }
    private static boolean emptyOffer(List<Map<String,String>> rows, String id, String product) {
        for (Map<String,String> row : rows) {
            String sku = value(row, "productID");
            if (!samePackage(row, id) || (!sku.isEmpty() && !product.equals(sku)) || !installable(row) || !value(row, "downLoadURI", "downloadURI").isEmpty()) return false;
        }
        return true;
    }
    static boolean freeProduct(String price) {
        return price.matches("0+(?:\\.0+)?(?:\\s*元)?") || "免费".equals(price) || "free".equalsIgnoreCase(price);
    }
    private List<Map<String,String>> call(String op, String method, Map<String,String> params) throws IOException {
        params.put("imei", session); params.put("extuk", session); params.put("stduk", catalogueId);
        Instant now = Instant.now();
        String transaction = Integer.toString(now.atZone(ZoneOffset.UTC).getDayOfMonth()) + digest(catalogueId + HOUR.format(now) + "GalaxyApps").substring(0, 7);
        StringWriter body = new StringWriter(); XmlSerializer xml = Xml.newSerializer(); xml.setOutput(body);
        xml.startDocument("UTF-8", true); xml.startTag(null, "SamsungProtocol");
        String protocolVersion = "4.6.08.11";
        Map<String,String> device = fields("version", "7.8", "version2", protocolVersion, "odcVersion", protocolVersion, "odcType", "01", "lang", "zh_CN",
                "mcc", "460", "mnc", "00", "csc", "CHC", "openApiVersion", Integer.toString(Build.VERSION.SDK_INT), "deviceModel", Build.MODEL,
                "deviceMakerName", Build.MANUFACTURER, "deviceFeature", "locale=zh_CN||abi64=" + String.join(":", Build.SUPPORTED_64_BIT_ABIS),
                "storeMode", "0", "filter", "1", "networkType", "0", "userMode", "0", "cacheVersion", "1", "sessionId", session,
                "systemId", Long.toString(now.toEpochMilli()), "logId", catalogueId.substring(0, 16));
        for (Map.Entry<String,String> attr : device.entrySet()) xml.attribute(null, attr.getKey(), attr.getValue());
        xml.startTag(null, "request").attribute(null, "name", method).attribute(null, "id", op)
                .attribute(null, "numParam", Integer.toString(params.size())).attribute(null, "transactionId", transaction);
        for (Map.Entry<String,String> param : params.entrySet()) xml.startTag(null, "param").attribute(null, "name", param.getKey()).text(param.getValue()).endTag(null, "param");
        xml.endTag(null, "request").endTag(null, "SamsungProtocol"); xml.endDocument();
        return rows(Catalog.post(ODS + "?reqId=" + op + "&ot=01&ct=B", "text/plain", body.toString(), 2 * 1024 * 1024), op);
    }
    static List<Map<String,String>> rows(String text, String op) throws IOException {
        try {
            XmlPullParser xml = Xml.newPullParser(); xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false); xml.setInput(new StringReader(text));
            List<Map<String,String>> result = new ArrayList<>(); Map<String,String> row = null;
            int response = -1, list = -1; boolean accepted = false;
            for (int event = xml.nextToken(); event != XmlPullParser.END_DOCUMENT; event = xml.nextToken()) {
                if (event == XmlPullParser.DOCDECL) throw new IOException("三星目录 XML 格式异常");
                if (event == XmlPullParser.START_TAG) {
                    String tag = xml.getName(); int depth = xml.getDepth();
                    if ("response".equals(tag)) {
                        String responseId = xml.getAttributeValue(null, "id");
                        if (accepted || (responseId != null && !op.equals(responseId)) || !"0".equals(xml.getAttributeValue(null, "returnCode")))
                            throw new IOException("三星商店未接受本次请求");
                        accepted = true; response = depth;
                    } else if (response > 0 && depth == response + 1 && "list".equals(tag)) {
                        row = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); result.add(row); list = depth;
                    } else if (row != null && "value".equals(tag)) {
                        String key = xml.getAttributeValue(null, "name"); String val = xml.nextText().trim();
                        if (key != null) row.putIfAbsent(key, val);
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if (xml.getDepth() == list) { row = null; list = -1; }
                    if (xml.getDepth() == response) response = -1;
                }
            }
            if (!accepted) throw new IOException("三星未返回目录数据");
            return result;
        } catch (XmlPullParserException e) { throw new IOException("无法读取三星目录", e); }
    }
    private static Map<String,String> fields(String... pairs) {
        Map<String,String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i+1]);
        return map;
    }
    private static String value(Map<String,String> fields, String... keys) {
        for (String key : keys) { String v = fields.get(key); if (v != null && !v.isEmpty()) return v; }
        return "";
    }
    private static long number(Map<String,String> fields, String... keys) {
        try { return Long.parseLong(value(fields, keys)); } catch (NumberFormatException e) { return -1; }
    }
    private static String digest(String s) {
        try { return Catalog.hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).toLowerCase(Locale.ROOT); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
}
