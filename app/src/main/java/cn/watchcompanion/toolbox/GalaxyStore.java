package cn.watchcompanion.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Samsung Galaxy Store ODC client with anonymous Samsung device profile spoofing and full-APK fallbacks. */
final class GalaxyStore {
    static final String ODS = "https://cn-ms.galaxyappstore.com/ods.as";
    static final String GLOBAL_HUB = "https://hub-odc.samsungapps.com/ods.as";
    static final String US_ODC = "https://us-odc.samsungapps.com/ods.as";
    static final String WEAR_PAGE = "https://apps.samsung.cn/gear";
    static final String PREF_REGION = "galaxy.region";
    static final String PREF_INSTANCE_ID = "galaxy.instanceId";
    static final String PREF_ENDPOINT_PREFIX = "galaxy.endpoint.";
    static final String PRESET_MODEL = "SM-S9280";
    static final String PRESET_ABI64 = "arm64-v8a";
    static final String ONE_UI_VERSION = "60100";
    private static final String PROTOCOL_VERSION = "4.6.08.11";
    private static final int UPDATE_BATCH_SIZE = 120;
    private static final Map<Region, String> ENDPOINT_CACHE = new ConcurrentHashMap<>();
    private static final Pattern HREF = Pattern.compile("\\bhref\\s*=\\s*([\"'])(https?://[^\"'<>\\s]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEAR_APK = Pattern.compile("(?i).*/(?:User_)?GalaxyWearable_([0-9]+(?:\\.[0-9]+)+)(?:_[a-z0-9-]+)*\\.apk");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH", Locale.ROOT).withZone(ZoneOffset.UTC);

    enum Region {
        CHINA("china", "国区", "CHN", "zh_CN", "460", "00", "CHC", ODS, ODS),
        GLOBAL("global", "国际区", "USA", "en_US", "310", "260", "XAA", GLOBAL_HUB, US_ODC);

        final String key, label, countryCode, language, mcc, mnc, csc, hubUrl, fallbackOdcUrl;

        Region(String key, String label, String countryCode, String language, String mcc, String mnc, String csc, String hubUrl, String fallbackOdcUrl) {
            this.key = key;
            this.label = label;
            this.countryCode = countryCode;
            this.language = language;
            this.mcc = mcc;
            this.mnc = mnc;
            this.csc = csc;
            this.hubUrl = hubUrl;
            this.fallbackOdcUrl = fallbackOdcUrl;
        }

        static Region fromKey(String key) {
            return GLOBAL.key.equalsIgnoreCase(key) ? GLOBAL : CHINA;
        }

        static Region saved(Context context) {
            if (context == null) return CHINA;
            return fromKey(context.getSharedPreferences("watch", Context.MODE_PRIVATE).getString(PREF_REGION, CHINA.key));
        }

        static void save(Context context, Region region) {
            if (context == null || region == null) return;
            context.getSharedPreferences("watch", Context.MODE_PRIVATE).edit().putString(PREF_REGION, region.key).apply();
        }
    }

    private static final class VersionChangedException extends IOException {
        VersionChangedException(String message) { super(message); }
    }

    private final Context context;
    private final Region region;
    private final String session;
    private final String catalogueId;
    private String resolvedEndpoint;

    GalaxyStore(Context context, Region region) {
        this.context = context == null ? null : context.getApplicationContext();
        this.region = region == null ? Region.CHINA : region;
        this.session = installationId(this.context);
        this.catalogueId = digest(this.session + "kjk3syk6wkj5");
    }

    static void clearEndpointCache() {
        ENDPOINT_CACHE.clear();
    }

    static boolean isSamsungDevice() {
        return isSamsungDevice(Build.MANUFACTURER, Build.BRAND);
    }

    static boolean isSamsungDevice(String manufacturer, String brand) {
        return "samsung".equalsIgnoreCase(manufacturer) || "samsung".equalsIgnoreCase(brand);
    }

    static String requestModel() {
        return requestModel(Build.MANUFACTURER, Build.BRAND, Build.MODEL);
    }

    static String requestModel(String manufacturer, String brand, String model) {
        if (isSamsungDevice(manufacturer, brand) && model != null && !model.trim().isEmpty()) {
            return model.trim();
        }
        return PRESET_MODEL;
    }

    static String requestAbi64() {
        return requestAbi64(Build.SUPPORTED_64_BIT_ABIS);
    }

    static String requestAbi64(String[] abis) {
        if (abis != null) {
            List<String> valid = new ArrayList<>();
            for (String abi : abis) {
                if (abi != null && !abi.trim().isEmpty()) valid.add(abi.trim());
            }
            if (!valid.isEmpty()) return String.join(":", valid);
        }
        return PRESET_ABI64;
    }

    private static String installationId(Context context) {
        if (context == null) return UUID.randomUUID().toString();
        SharedPreferences prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_INSTANCE_ID, "");
        if (saved != null && saved.length() == 36 && saved.chars().filter(ch -> ch == '-').count() == 4) {
            return saved;
        }
        String created = UUID.randomUUID().toString();
        prefs.edit().putString(PREF_INSTANCE_ID, created).apply();
        return created;
    }

    static Region regionForPackage(Context context, String id) {
        // Wear OS China edition exists only in the China catalogue.
        if (Catalog.OS.equals(id)) return Region.CHINA;
        return Region.saved(context);
    }

    static Catalog.Release lookup(String id, long installedCode) throws Exception {
        return lookup(null, id, installedCode);
    }

    static Catalog.Release lookup(Context context, String id, long installedCode) throws Exception {
        Region targetRegion = regionForPackage(context, id);
        if (Catalog.WEAR.equals(id) && targetRegion == Region.CHINA) {
            // Samsung publishes this package directly for non-Galaxy phones. Its CDN URL expires.
            try {
                Catalog.Release file = wearable(Catalog.text(WEAR_PAGE, 512 * 1024));
                return Catalog.Release.onDownload(file.name, -1, -1, () -> wearable(Catalog.text(WEAR_PAGE, 512 * 1024)));
            } catch (IOException unavailable) { /* The same publisher also lists it in Galaxy Store. */ }
        }
        try {
            return new GalaxyStore(context, targetRegion).product(id, installedCode);
        } catch (IOException failure) {
            try { return StoreListing.lookup(id); }
            catch (Exception pageFailure) { failure.addSuppressed(pageFailure); throw failure; }
        }
    }

    static Map<String, Catalog.Release> checkUpdates(Context context, Map<String, Long> installedCodes) throws IOException {
        if (installedCodes == null || installedCodes.isEmpty()) return Collections.emptyMap();
        Region selected = Region.saved(context);
        Map<Region, Map<String, Long>> grouped = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : installedCodes.entrySet()) {
            String id = entry.getKey();
            Long code = entry.getValue();
            if (id == null || id.isEmpty() || code == null || code <= 0) continue;
            Region target = Catalog.OS.equals(id) ? Region.CHINA : selected;
            grouped.computeIfAbsent(target, ignored -> new LinkedHashMap<>()).put(id, code);
        }
        Map<String, Catalog.Release> updates = new LinkedHashMap<>();
        for (Map.Entry<Region, Map<String, Long>> group : grouped.entrySet()) {
            GalaxyStore client = new GalaxyStore(context, group.getKey());
            updates.putAll(client.updates(group.getValue()));
        }
        return updates;
    }

    Map<String, Catalog.Release> updates(Map<String, Long> installedCodes) throws IOException {
        if (installedCodes.isEmpty()) return Collections.emptyMap();
        List<Map.Entry<String, Long>> entries = new ArrayList<>(installedCodes.entrySet());
        Map<String, Catalog.Release> results = new LinkedHashMap<>();
        for (int start = 0; start < entries.size(); start += UPDATE_BATCH_SIZE) {
            List<Map.Entry<String, Long>> chunk = entries.subList(start, Math.min(entries.size(), start + UPDATE_BATCH_SIZE));
            StringBuilder loadApp = new StringBuilder();
            for (Map.Entry<String, Long> entry : chunk) {
                if (loadApp.length() > 0) loadApp.append("||");
                loadApp.append(entry.getKey()).append("@@").append(entry.getValue()).append("@1@N");
            }
            Map<String, String> params = fields(
                    "imgWidth", "135",
                    "imgHeight", "135",
                    "loadApp", loadApp.toString(),
                    "predeployed", "0",
                    "justForCount", "N",
                    "autoUpdateYN", "N"
            );
            List<Map<String, String>> rows = call("2389", "getUpdateList", params);
            for (Map<String, String> row : rows) {
                if (!installable(row)) continue;
                String guid = value(row, "GUID", "packageName");
                Long localCode = installedCodes.get(guid);
                if (localCode == null || !samePackage(row, guid)) continue;
                String product = value(row, "productID");
                long remoteCode = number(row, "versionCode");
                String remoteName = value(row, "version", "versionName");
                if (product.isEmpty() || remoteCode <= localCode) continue;
                boolean partner = "1".equals(value(row, "linkProductYn"));
                String lastApi = value(row, "usedApi", "lastInterfaceName");
                long size = number(row, "realContentSize", "realContentsSize", "contentsSize");
                String iconUrl = value(row, "productImgUrl", "iconImgUrl", "contentImgUrl", "edgeImgUrl", "imgUrl");
                results.put(guid, Catalog.Release.onDownload(remoteName, remoteCode, size, () ->
                        download(guid, product, partner, lastApi, localCode, remoteName, remoteCode)).withIconUrl(iconUrl));
            }
        }
        return results;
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
        Map<String,String> item = searchByKeyword(id, id);
        Map<String,String> main;
        String product;
        if (item != null) {
            product = value(item, "productID");
            main = detail(id, product);
        } else {
            // Galaxy Store 2040 search indexes display names rather than package names for several
            // Samsung first-party apps (e.g., Samsung Health, Health Service, Samsung Pay Watch).
            // Query 2290 directly by GUID first; fall back to searching by the localized app title.
            main = detailByGuid(id);
            if (main != null) {
                item = Collections.emptyMap();
                product = value(main, "productID");
            } else {
                String title = Catalog.title(id);
                if (!title.isEmpty() && !title.equals(id)) {
                    item = searchByKeyword(id, title);
                }
                if (item == null) throw new IOException("三星商店未返回适配此设备的同包名商品");
                product = value(item, "productID");
                main = detail(id, product);
            }
        }
        if (product.isEmpty()) throw new IOException("三星商店未返回适配此设备的同包名商品");
        Map<String,String> metadata = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        metadata.putAll(item); main.forEach((key, val) -> { if (!val.isEmpty()) metadata.put(key, val); });
        String name = value(metadata, "version", "versionName");
        long code = number(metadata, "versionCode");
        if (name.isEmpty() && code <= 0) throw new IOException("三星未返回该应用的版本");
        String price = value(metadata, "sellingPrice", "price");
        boolean partner = "1".equals(value(metadata, "linkProductYn"));
        String iconUrl = value(metadata, "productImgUrl", "iconImgUrl", "contentImgUrl", "edgeImgUrl", "imgUrl");
        if (!installable(main) || (partner && region != Region.CHINA) || ((partner || installedCode <= 0) && !freeProduct(price))) {
            return Catalog.Release.listing(name, code).withIconUrl(iconUrl);
        }
        return Catalog.Release.onDownload(name, code, number(metadata, "realContentSize", "realContentsSize", "contentsSize"), () ->
                download(id, product, partner, value(metadata, "usedApi", "lastInterfaceName"), installedCode, name, code)).withIconUrl(iconUrl);
    }
    private Map<String,String> searchByKeyword(String id, String keyword) throws IOException {
        Map<String,String> search = fields("keyword", keyword, "startNum", "1", "endNum", "20", "alignOrder", "bestMatch",
                "imgWidth", "135", "imgHeight", "135", "contentType", "all", "storeContentType", "Apps",
                "status", "0", "qlDomainCode", "sa", "qlDeviceType", "phone", "qlInputMethod", "", "runestoneYn", "N");
        List<Map<String,String>> rows = call("2040", "searchProductListEx2Notc", search);
        boolean filteredByDevice = false;
        for (Map<String,String> row : rows) {
            if (id.equals(value(row, "GUID", "packageName")) && samePackage(row, id) && !value(row, "productID").isEmpty()) {
                if (installable(row)) return row;
                filteredByDevice = true;
            }
        }
        if (filteredByDevice) throw new IOException("三星商店未返回适配此设备的同包名商品");
        return null;
    }
    private Map<String,String> detailByGuid(String id) {
        try {
            Map<String,String> row = detail(id, "");
            return !value(row, "productID").isEmpty() ? row : null;
        } catch (IOException ignored) {
            return null;
        }
    }
    static Map<String,String> selectProduct(String id, List<Map<String,String>> rows) throws IOException {
        for (Map<String,String> row : rows) {
            if (id.equals(value(row, "GUID", "packageName")) && samePackage(row, id) && !value(row, "productID").isEmpty() && installable(row)) return row;
        }
        throw new IOException("三星商店未返回适配此设备的同包名商品");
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
            if ((!guid.isEmpty() || !sku.isEmpty()) && samePackage(row, id) && (product.isEmpty() || sku.isEmpty() || product.equals(sku))) return row;
        }
        throw new IOException("三星商品详情与所选应用不匹配");
    }
    private Catalog.Release download(String id, String product, boolean partner, String lastApi, long installedCode, String name, long code) throws IOException {
        if (partner || installedCode <= 0) {
            Map<String,String> offer = detail(id, product);
            if (!installable(offer) || !freeProduct(value(offer, "sellingPrice", "price"))) throw new IOException("三星商店当前未提供可免费下载的适配版本");
        }
        if (partner) {
            if (region != Region.CHINA) throw new IOException("三星腾讯联运商品仅属于国区目录");
            List<Map<String,String>> rows = tencentDownloadInfo(id, lastApi);
            Catalog.Release matched = extractFullRelease(rows, id, product, name, code);
            if (matched == null) throw new IOException("三星未向此设备提供完整安装包，可在助手内换源查找");
            Map<String,String> order = fields("GUID", id, "productID", product, "autoUpdateYN", "N", "versionCode", Long.toString(matched.code > 0 ? matched.code : code));
            if (installedCode > 0) order.put("loadType", "1");
            call("3013", "createOrderForTencent", order);
            return matched;
        }

        IOException primaryFailure = null;
        boolean sawRejectedUri = false;
        try {
            List<Map<String,String>> primaryRows;
            if (installedCode > 0) {
                primaryRows = call("2311", "downloadEx2", fields("GUID", id, "productID", product, "versionCode", Long.toString(installedCode),
                        "dowloadType", "new", "autoUpdateYN", "N", "deepLinkSource", "N", "predeployed", "0", "resumeYN", "N", "loadType", "1"));
            } else {
                primaryRows = call("3010", "easybuyPurchase", fields("GUID", id, "productID", product, "couponIssuedSEQ", "", "paymentAmountPrice", "",
                        "testPurchaseYn", "N", "autoUpdateYN", "N", "deepLinkSource", "N", "resumeYN", "N", "userID", "", "predeployed", "0"));
            }
            Catalog.Release matched = extractFullRelease(primaryRows, id, product, name, code);
            if (matched != null) return matched;
            sawRejectedUri = hasDownloadUri(primaryRows);
        } catch (VersionChangedException changed) {
            throw changed;
        } catch (IOException failure) {
            primaryFailure = failure;
        }

        // Fallback 1: stateless 2311/downloadEx2 without installed versionCode (recovers preloaded packages rejected by 3010 and delta-only 2311 replies).
        if (primaryFailure != null || !sawRejectedUri || installedCode > 0) {
            try {
                List<Map<String,String>> statelessRows = call("2311", "downloadEx2", fields("GUID", id, "productID", product,
                        "dowloadType", "new", "autoUpdateYN", "N", "deepLinkSource", "N", "predeployed", "0", "resumeYN", "N"));
                Catalog.Release matched = extractFullRelease(statelessRows, id, product, name, code);
                if (matched != null) return matched;
                sawRejectedUri = sawRejectedUri || hasDownloadUri(statelessRows);
            } catch (VersionChangedException changed) {
                throw changed;
            } catch (IOException ignored) { /* Proceed to China mirror fallback when eligible. */ }
        }

        // Fallback 2: China partner mirror can still serve full APKs for native Galaxy products when account/order auth is unavailable.
        if (region == Region.CHINA && !sawRejectedUri) {
            try {
                List<Map<String,String>> mirrorRows = tencentDownloadInfo(id, lastApi);
                Catalog.Release matched = extractFullRelease(mirrorRows, id, product, name, code);
                if (matched != null) return matched;
            } catch (VersionChangedException changed) {
                throw changed;
            } catch (IOException ignored) { /* Preserve the primary failure below. */ }
        }

        if (primaryFailure != null) throw primaryFailure;
        throw new IOException("三星未向此设备提供完整安装包，可在助手内换源查找");
    }

    private List<Map<String,String>> tencentDownloadInfo(String id, String lastApi) throws IOException {
        return call("2801", "downloadInfoForTencent", fields("GUID", id, "tencentSource", "general", "lastInterfaceName",
                lastApi.isEmpty() ? "searchProductListEx2Notc" : lastApi));
    }

    private static Catalog.Release extractFullRelease(List<Map<String,String>> rows, String id, String product, String name, long code) throws IOException {
        for (Map<String,String> row : rows) {
            if (!samePackage(row, id)) continue;
            if (!value(row, "productID").isEmpty() && !product.equals(value(row, "productID"))) continue;
            String url = value(row, "downLoadURI", "downloadURI");
            if (url.isEmpty() || !installable(row)) continue;
            URL full = Catalog.https(upgradeHttps(url));
            String path = full.getPath().toLowerCase(Locale.ROOT);
            if (path.matches(".*\\.(patch|delta|xdelta|apks|xapk|apkm|zip)$") || url.equals(value(row, "deltaDownloadURI", "patchDownloadURI"))
                    || !value(row, "splitName").isEmpty()) continue;
            String fileName = value(row, "version", "versionName"); long fileCode = number(row, "versionCode");
            if ((!fileName.isEmpty() && !name.isEmpty() && !name.equals(fileName)) || (fileCode > 0 && code > 0 && code != fileCode))
                throw new VersionChangedException("三星商店版本已变化，请重新检查");
            return new Catalog.Release(fileName.isEmpty() ? name : fileName, full.toString(), "",
                    number(row, "contentsSize", "realContentSize", "realContentsSize"), fileCode > 0 ? fileCode : code);
        }
        return null;
    }

    private static boolean hasDownloadUri(List<Map<String,String>> rows) {
        for (Map<String,String> row : rows) {
            if (!value(row, "downLoadURI", "downloadURI").isEmpty()) return true;
        }
        return false;
    }

    private static String upgradeHttps(String url) {
        String trimmed = url.trim();
        if (trimmed.regionMatches(true, 0, "http://", 0, 7)) return "https://" + trimmed.substring(7);
        return trimmed;
    }

    String resolveEndpoint() {
        if (resolvedEndpoint != null) return resolvedEndpoint;
        if (region.hubUrl.equals(region.fallbackOdcUrl)) {
            resolvedEndpoint = region.fallbackOdcUrl;
            return resolvedEndpoint;
        }
        String cached = ENDPOINT_CACHE.get(region);
        if (cached != null) {
            resolvedEndpoint = cached;
            return cached;
        }
        if (context != null) {
            String saved = context.getSharedPreferences("watch", Context.MODE_PRIVATE).getString(PREF_ENDPOINT_PREFIX + region.key, "");
            if (saved != null && !saved.isEmpty()) {
                try {
                    String validated = Catalog.https(upgradeHttps(saved)).toString();
                    ENDPOINT_CACHE.put(region, validated);
                    resolvedEndpoint = validated;
                    return validated;
                } catch (IOException ignored) { /* Re-discover below. */ }
            }
        }
        String discovered = region.fallbackOdcUrl;
        try {
            Map<String, String> params = fields(
                    "accountCountry", "",
                    "accountMcc", "",
                    "latestCountryCode", region.mcc,
                    "whoAmI", "odc"
            );
            List<Map<String, String>> rows = callEndpoint(region.hubUrl, "2300", "countrySearchEx", params, false);
            if (!rows.isEmpty()) {
                String rawUrl = value(rows.get(0), "countryURL");
                if (!rawUrl.isEmpty()) {
                    discovered = Catalog.https(upgradeHttps(rawUrl)).toString();
                }
            }
        } catch (IOException ignored) {
            discovered = region.fallbackOdcUrl;
        }
        ENDPOINT_CACHE.put(region, discovered);
        if (context != null) {
            context.getSharedPreferences("watch", Context.MODE_PRIVATE).edit()
                    .putString(PREF_ENDPOINT_PREFIX + region.key, discovered).apply();
        }
        resolvedEndpoint = discovered;
        return discovered;
    }

    static boolean freeProduct(String price) {
        return price.matches("0+(?:\\.0+)?(?:\\s*元)?") || "免费".equals(price) || "free".equalsIgnoreCase(price);
    }
    private List<Map<String,String>> call(String op, String method, Map<String,String> params) throws IOException {
        return callEndpoint(resolveEndpoint(), op, method, params, true);
    }
    private List<Map<String,String>> callEndpoint(String endpoint, String op, String method, Map<String,String> params, boolean includeIdentity) throws IOException {
        if (includeIdentity) {
            params.put("imei", session); params.put("extuk", session); params.put("stduk", catalogueId);
        }
        Instant now = Instant.now();
        String transaction = Integer.toString(now.atZone(ZoneOffset.UTC).getDayOfMonth()) + digest(catalogueId + HOUR.format(now) + "GalaxyApps").substring(0, 7);
        StringWriter body = new StringWriter(); XmlSerializer xml = Xml.newSerializer(); xml.setOutput(body);
        xml.startDocument("UTF-8", true); xml.startTag(null, "SamsungProtocol");
        String openApiVersion = Build.VERSION.SDK_INT > 0 ? Integer.toString(Build.VERSION.SDK_INT) : "36";
        Map<String,String> device = fields(
                "version", "7.8",
                "version2", PROTOCOL_VERSION,
                "odcVersion", PROTOCOL_VERSION,
                "odcType", "01",
                "lang", region.language,
                "mcc", region.mcc,
                "mnc", region.mnc,
                "csc", region.csc,
                "openApiVersion", openApiVersion,
                "deviceModel", requestModel(),
                "deviceMakerName", "samsung",
                "deviceMakerType", "0",
                "storeFilter", "",
                "supportFeature", "",
                "deviceFeature", "locale=" + region.language + "||abi64=" + requestAbi64() + "||oneUiVersion=" + ONE_UI_VERSION,
                "storeMode", "0",
                "filter", "1",
                "networkType", "0",
                "userMode", "0",
                "cacheVersion", "1",
                "sessionId", session,
                "systemId", Long.toString(now.toEpochMilli()),
                "logId", catalogueId.substring(0, 16)
        );
        for (Map.Entry<String,String> attr : device.entrySet()) xml.attribute(null, attr.getKey(), attr.getValue());
        xml.startTag(null, "request").attribute(null, "name", method).attribute(null, "id", op)
                .attribute(null, "numParam", Integer.toString(params.size())).attribute(null, "transactionId", transaction);
        for (Map.Entry<String,String> param : params.entrySet()) xml.startTag(null, "param").attribute(null, "name", param.getKey()).text(param.getValue()).endTag(null, "param");
        xml.endTag(null, "request").endTag(null, "SamsungProtocol"); xml.endDocument();
        return rows(Catalog.post(endpoint + "?reqId=" + op + "&ot=01&ct=B", "text/plain", body.toString(), 2 * 1024 * 1024), op);
    }
    static List<Map<String,String>> rows(String text, String op) throws IOException {
        try {
            XmlPullParser xml = Xml.newPullParser(); xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false); xml.setInput(new StringReader(text));
            List<Map<String,String>> result = new ArrayList<>(); Map<String,String> row = null;
            int response = -1, list = -1; boolean accepted = false; boolean rejected = false;
            String errorCode = "", errorMessage = "";
            for (int event = xml.nextToken(); event != XmlPullParser.END_DOCUMENT; event = xml.nextToken()) {
                if (event == XmlPullParser.DOCDECL) throw new IOException("三星目录 XML 格式异常");
                if (event == XmlPullParser.START_TAG) {
                    String tag = xml.getName(); int depth = xml.getDepth();
                    if ("response".equals(tag)) {
                        String responseId = xml.getAttributeValue(null, "id");
                        String returnCode = xml.getAttributeValue(null, "returnCode");
                        if (accepted || rejected || (responseId != null && !op.equals(responseId))) {
                            throw new IOException("三星商店未接受本次请求");
                        }
                        response = depth;
                        if ("0".equals(returnCode)) {
                            accepted = true;
                        } else {
                            rejected = true;
                            errorCode = returnCode == null ? "" : returnCode;
                        }
                    } else if (rejected && "errorString".equals(tag)) {
                        String codeAttr = xml.getAttributeValue(null, "errorCode");
                        if (codeAttr != null && !codeAttr.trim().isEmpty()) errorCode = codeAttr.trim();
                        errorMessage = xml.nextText().trim();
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
            if (rejected) {
                String detail = !errorMessage.isEmpty() ? errorMessage : (!errorCode.isEmpty() ? "错误码 " + errorCode : "");
                throw new IOException(detail.isEmpty() ? "三星商店未接受本次请求" : "三星商店未接受本次请求（" + detail + "）");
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
