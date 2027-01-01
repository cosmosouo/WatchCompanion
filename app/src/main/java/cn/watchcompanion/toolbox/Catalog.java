package cn.watchcompanion.toolbox;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;

final class Catalog {
    static final String WEAR="com.samsung.android.app.watchmanager";
    static final String HEALTH="com.sec.android.app.shealth";
    static final String OS="com.google.android.wearable.app.cn";
    static final String HEALTH_SERVICE="com.samsung.android.swsportplugin";
    static final String MONITOR="com.samsung.android.shealthmonitor";
    static final String SMART_SWITCH="com.sec.android.easyMover";
    static final String SAMSUNG_PAY="com.samsung.android.samsungpay.gear";
    static final List<String> REQUIRED=Collections.unmodifiableList(Arrays.asList(HEALTH, WEAR, OS));
    static final List<String> OPTIONAL=Collections.unmodifiableList(Arrays.asList(HEALTH_SERVICE, MONITOR, SMART_SWITCH, SAMSUNG_PAY));
    static final List<String> OLD_PLUGINS=Arrays.asList("com.samsung.android.waterplugin", "com.samsung.android.heartplugin",
            "com.samsung.android.gearnplugin", "com.samsung.android.gearpplugin", "com.samsung.android.geargplugin");
    static final String WEAR_CERT="34DF0E7A9F1CF1892E45C056B4973CD81CCF148A4050D11AEA4AC5A65F900A42";
    static final String HEALTH_CERT="B9A42DD5FC4E054889AE4127A6274CEC64E75C41733D42F5991E7019F9EA5CAF";
    static final String OS_CERT="85CD5973541BE6F477D847A0BCC6AA2527684B819CD5968529664CB07157B6FE";
    static final String HEALTH_SERVICE_CERT="4A6FCCDA080B3057DC3F98641D00F4F7E268F2F2D95CD77D9A034276AA3D192A";
    private static final Pattern PAGE_DATA=Pattern.compile("<script\\b[^>]*\\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE|Pattern.DOTALL);

    static String title(String id) {
        if(WEAR.equals(id)) return "三星智能穿戴";
        if(HEALTH.equals(id)) return "三星健康";
        if(OS.equals(id)) return "Wear OS by Google 谷歌";
        if(HEALTH_SERVICE.equals(id)) return "健康服务";
        if(MONITOR.equals(id)) return "健康监测器";
        if(SMART_SWITCH.equals(id)) return "S换机助手";
        if(SAMSUNG_PAY.equals(id)) return "三星智能卡";
        return id;
    }
    static boolean plugin(String id) {
        return id!=null && (OLD_PLUGINS.contains(id) || id.matches("com\\.samsung\\.wearable\\.watch[a-z0-9]{1,24}(plugin|manager)"));
    }
    static boolean listed(String id) { return REQUIRED.contains(id) || OPTIONAL.contains(id); }
    static boolean managed(String id) { return listed(id) || plugin(id); }
    static String pin(String id) {
        if(WEAR.equals(id)) return WEAR_CERT;
        if(HEALTH.equals(id)) return HEALTH_CERT;
        if(OS.equals(id)) return OS_CERT;
        return "";
    }
    static String mirrorPin(String id) {
        if (MONITOR.equals(id)) return HEALTH_CERT;
        if (SMART_SWITCH.equals(id)) return WEAR_CERT;
        if (HEALTH_SERVICE.equals(id)) return HEALTH_SERVICE_CERT;
        return pin(id);
    }
    enum Store {
        GALAXY("galaxy", "三星 Galaxy Store", "https://apps.galaxyappstore.com/detail/"),
        TENCENT("tencent", "腾讯应用宝", "https://sj.qq.com/appdetail/"),
        PLAY("play", "Google Play", "https://play.google.com/store/apps/details?id="),
        APTOIDE("aptoide", "Aptoide", "https://ws75.aptoide.com/api/7/app/get/package_name="),
        APKMIRROR("apkmirror", "APKMirror", "https://www.apkmirror.com/apk/");

        static final List<Store> PRIMARY = Collections.unmodifiableList(Arrays.asList(GALAXY, TENCENT, PLAY));
        final String key, label;
        private final String pagePrefix;
        Store(String key, String label, String pagePrefix) {
            this.key = key; this.label = label; this.pagePrefix = pagePrefix;
        }
        String page(String id) {
            if (this == APKMIRROR) return pagePrefix + ApkMirror.path(id);
            if (this == APTOIDE && SMART_SWITCH.equals(id)) return pagePrefix + id + "/store_name=appupdater";
            return pagePrefix + id;
        }
        static Store saved(String key) {
            for (Store store : PRIMARY) if (store.key.equals(key)) return store;
            return GALAXY;
        }
        static EnumSet<Store> alternatives(String id, Store from, boolean includeAptoide) {
            EnumSet<Store> choices = EnumSet.copyOf(PRIMARY);
            if (includeAptoide && AptoideStore.supports(id)) choices.add(APTOIDE);
            choices.remove(from);
            return choices;
        }
    }

    interface PackageRequest { Release resolve() throws Exception; }

    static final class Release {
        final String name, url, hash;
        final long size, code;
        final boolean listingOnly;
        final boolean allowDowngrade;
        final String customSourceLabel;
        final Map<String, String> headers;
        final PlayFiles playFiles;
        final Store store;
        final String iconUrl;
        private final PackageRequest request;
        private final String storePackage;
        Release(String name, String url, String hash, long size, long code) {
            this(name, url, hash, size, code, false, false, "", Collections.emptyMap(), null, "", null, null, "");
        }
        private Release(String name, String url, String hash, long size, long code, boolean listingOnly,
                        boolean allowDowngrade, String customSourceLabel, Map<String, String> headers,
                        PackageRequest request, String storePackage, PlayFiles playFiles, Store store, String iconUrl) {
            this.name=name; this.url=url; this.hash=hash; this.size=size; this.code=code;
            this.listingOnly=listingOnly; this.allowDowngrade=allowDowngrade;
            this.customSourceLabel=customSourceLabel == null ? "" : customSourceLabel;
            this.headers=headers == null ? Collections.emptyMap() : headers;
            this.request=request; this.storePackage=storePackage; this.playFiles=playFiles; this.store=store;
            this.iconUrl = iconUrl == null ? "" : iconUrl;
        }
        private Release forStorePackage(String id, Store origin) {
            return new Release(name, url, hash, size, code, listingOnly, allowDowngrade, customSourceLabel, headers, request, id, playFiles, origin, iconUrl);
        }
        Release withIconUrl(String icon) {
            String normalized = AppIcons.normalizeHttpsUrl(icon);
            if (normalized.isEmpty()) return this;
            return new Release(name, url, hash, size, code, listingOnly, allowDowngrade, customSourceLabel, headers, request, storePackage, playFiles, store, normalized);
        }
        // A mirror cannot establish a first-install signing identity for a package.
        boolean storeFileFor(String id) { return !listingOnly && Store.PRIMARY.contains(store) && storePackage.equals(id); }
        Release restoreStorePackage(String recordedPackage, Store origin) {
            if (recordedPackage.isEmpty() || allowDowngrade || (origin != Store.GALAXY && origin != Store.TENCENT)) {
                return this;
            }
            return forStorePackage(recordedPackage, origin);
        }
        static Release fromApkMirror(String id, String url, long size) throws IOException {
            if (!listed(id) || !ApkMirror.allowed(url)) throw new IOException("APKMirror 下载地址无效");
            return new Release("", url, "", size, -1).forStorePackage(id, Store.APKMIRROR);
        }
        static Release historical(String id, String name, long code, long size, String url, String hash,
                                  String sourceLabel, Map<String, String> headers) {
            return new Release(name == null ? "" : name, url, hash == null ? "" : hash, size, code,
                    false, true, sourceLabel, headers, null, id, null, null, "");
        }
        static Release historicalLazy(String id, String name, long code, long size,
                                      String sourceLabel, PackageRequest request) {
            return new Release(name == null ? "" : name, "", "", size, code,
                    false, true, sourceLabel, Collections.emptyMap(), request, id, null, null, "");
        }
        Release fromAptoide(String id) {
            return forStorePackage(id, Store.APTOIDE);
        }
        boolean mirrorFile() { return store == Store.APTOIDE || store == Store.APKMIRROR; }
        HttpsURLConnection openFile() throws IOException {
            if (!headers.isEmpty()) return openRange(url, mirrorFile() ? store : null, 0L, headers);
            if (!mirrorFile()) return open(url);
            return open(url, store);
        }
        HttpsURLConnection openFile(long rangeStart) throws IOException {
            if (rangeStart <= 0L && headers.isEmpty()) return openFile();
            return openRange(url, mirrorFile() ? store : null, rangeStart, headers);
        }
        static Release listing(String name, long code) {
            return new Release(name, "", "", -1, code, true, false, "", Collections.emptyMap(), null, "", null, null, "");
        }
        static Release play(String name, long code, PlayFiles parts) {
            return new Release(name, "", "", parts.size, code, false, false, "", Collections.emptyMap(), null, "", parts, null, "");
        }
        static Release onDownload(String name, long code, long size, PackageRequest request) {
            return new Release(name, "", "", size, code, false, false, "", Collections.emptyMap(), request, "", null, null, "");
        }
        Release download() throws Exception {
            if (listingOnly) throw new IOException("当前来源仅提供版本信息，可在助手内切换来源查找安装包");
            if (request == null) return this;
            Release file = request.resolve();
            if (!allowDowngrade && ((!name.isEmpty() && !name.equals(file.name)) || (code > 0 && code != file.code)))
                throw new IOException("商店版本已变化，请重新检查");
            if (allowDowngrade && !file.allowDowngrade) {
                return new Release(file.name, file.url, file.hash, file.size, file.code, false, true,
                        customSourceLabel.isEmpty() ? file.customSourceLabel : customSourceLabel,
                        file.headers, null, storePackage, file.playFiles, store, iconUrl.isEmpty() ? file.iconUrl : iconUrl);
            }
            Release resolved = storePackage.isEmpty() ? file : file.forStorePackage(storePackage, store);
            return resolved.iconUrl.isEmpty() && !iconUrl.isEmpty() ? resolved.withIconUrl(iconUrl) : resolved;
        }
    }
    static Release parseStore(String html, String id) throws Exception {
        Matcher match=PAGE_DATA.matcher(html);
        if(!match.find()) throw new IOException("版本页的格式已变化，可打开来源页查看");
        JSONObject props=new JSONObject(match.group(1)).getJSONObject("props").getJSONObject("pageProps");
        JSONArray cards=props.getJSONObject("dynamicCardResponse").getJSONObject("data").getJSONArray("components");
        for(int i=0;i<cards.length();i++) {
            JSONObject card=cards.optJSONObject(i);
            JSONObject data=card==null?null:card.optJSONObject("data");
            JSONArray items=data==null?null:data.optJSONArray("itemData");
            if(items==null) continue;
            for(int j=0;j<items.length();j++) {
                JSONObject item=items.optJSONObject(j);
                if(item==null || !id.equals(item.optString("pkg_name"))) continue;
                String digest=item.optString("md_5").toUpperCase(Locale.ROOT);
                String version=item.optString("version_name");
                if(!digest.matches("[A-F0-9]{32}") || version.isEmpty()) continue;
                String iconUrl = item.optString("icon_url", "");
                if (iconUrl.isEmpty()) iconUrl = item.optString("icon", "");
                return new Release(version,"https://imtt.dd.qq.com/16891/apk/"+digest+".apk",digest,item.optLong("apk_size",-1),item.optLong("version_code",-1))
                        .withIconUrl(iconUrl);
            }
        }
        throw new IOException("此来源未列出该应用的安装包");
    }
    static URL https(String value) throws IOException {
        URL url=new URL(value);
        if(!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().isEmpty() || url.getUserInfo()!=null)
            throw new IOException("需要完整的 HTTPS 地址");
        return url;
    }
    static HttpsURLConnection open(String address) throws IOException {
        return open(address, null);
    }
    static HttpsURLConnection openRange(String address, Store mirror, long rangeStart, Map<String, String> extraHeaders) throws IOException {
        URL url = https(address);
        for (int i = 0; i < 6; i++) {
            if (mirror == Store.APTOIDE && !AptoideStore.allowed(url.toString())) throw new IOException("Aptoide 文件地址无效");
            if (mirror == Store.APKMIRROR && !ApkMirror.allowed(url.toString())) throw new IOException("APKMirror 文件地址无效");
            HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
            http.setInstanceFollowRedirects(false); http.setConnectTimeout(10000); http.setReadTimeout(25000);
            http.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36");
            http.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (extraHeaders != null) {
                for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                    http.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            if (rangeStart > 0L) {
                http.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            try {
                int status = http.getResponseCode();
                if (status == 200 || (rangeStart > 0L && status == 206)) return http;
                String next = http.getHeaderField("Location");
                if (status < 300 || status >= 400 || next == null) throw new NetworkErrors.HttpFailure(status);
                url = https(new URL(url, next).toString());
            } catch (IOException ex) { http.disconnect(); throw ex; }
            http.disconnect();
        }
        throw new IOException("来源重定向次数过多");
    }
    private static HttpsURLConnection open(String address, Store mirror) throws IOException {
        URL url=https(address);
        for(int i=0;i<6;i++) {
            if (mirror == Store.APTOIDE && !AptoideStore.allowed(url.toString())) throw new IOException("Aptoide 文件地址无效");
            if (mirror == Store.APKMIRROR && !ApkMirror.allowed(url.toString())) throw new IOException("APKMirror 文件地址无效");
            HttpsURLConnection http=(HttpsURLConnection)url.openConnection();
            http.setInstanceFollowRedirects(false); http.setConnectTimeout(10000); http.setReadTimeout(25000);
            http.setRequestProperty("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36");
            http.setRequestProperty("Accept-Language","zh-CN,zh;q=0.9");
            try {
                int status=http.getResponseCode();
                if(status==200) return http;
                String next=http.getHeaderField("Location");
                if(status<300 || status>=400 || next==null) throw new NetworkErrors.HttpFailure(status);
                url=https(new URL(url,next).toString());
            } catch(IOException ex) { http.disconnect(); throw ex; }
            http.disconnect();
        }
        throw new IOException("来源重定向次数过多");
    }
    static String text(String url, int limit) throws IOException {
        HttpsURLConnection http=open(url);
        try { return read(http, limit); } finally { http.disconnect(); }
    }
    static String post(String endpoint, String type, String body, int limit) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection) https(endpoint).openConnection();
        http.setInstanceFollowRedirects(false); http.setConnectTimeout(10000); http.setReadTimeout(20000);
        try {
            http.setRequestMethod("POST"); http.setDoOutput(true);
            http.setRequestProperty("Content-Type", type + "; charset=UTF-8");
            if ("text/plain".equals(type)) http.setRequestProperty("Accept", "image/webp");
            http.setRequestProperty("User-Agent", "WatchCompanion/1.2 (Android)");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            int status = http.getResponseCode();
            if (status != 200) throw new NetworkErrors.HttpFailure(status);
            return read(http, limit);
        } finally { http.disconnect(); }
    }
    private static String read(HttpsURLConnection http, int limit) throws IOException {
        try(InputStream in=http.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buf=new byte[16384]; int count;
            while((count=in.read(buf))!=-1) {
                if(out.size()+count>limit) throw new IOException("版本信息过大");
                out.write(buf,0,count);
            }
            return out.toString("UTF-8");
        }
    }
    static Release check(Context context, String id, String source, Store store, long installedCode) throws Exception {
        if (!managed(id)) throw new IOException("不支持的应用包名");
        if (plugin(id) && !source.isEmpty()) return custom(id, source);
        Release result;
        switch (store) {
            case GALAXY: result = GalaxyStore.lookup(context, id, installedCode); break;
            case TENCENT: result = TencentStore.lookup(id); break;
            case PLAY: result = GooglePlayStore.lookup(context, id); break;
            case APTOIDE: result = AptoideStore.lookup(id); break;
            case APKMIRROR: throw new IOException("请在 APKMirror 页面手动选择完整 APK");
            default: throw new AssertionError(store);
        }
        return result.forStorePackage(id, store);
    }
    static Map<String, Release> checkGalaxyBatch(Context context, Map<String, Long> installedCodes) throws IOException {
        Map<String, Long> eligible = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : installedCodes.entrySet()) {
            String id = entry.getKey();
            Long code = entry.getValue();
            if (managed(id) && code != null && code > 0) eligible.put(id, code);
        }
        if (eligible.isEmpty()) return Collections.emptyMap();
        Map<String, Release> raw = GalaxyStore.checkUpdates(context, eligible);
        Map<String, Release> wrapped = new LinkedHashMap<>();
        for (Map.Entry<String, Release> entry : raw.entrySet()) {
            wrapped.put(entry.getKey(), entry.getValue().forStorePackage(entry.getKey(), Store.GALAXY));
        }
        return wrapped;
    }
    static Release checkPreferred(Context context, String id, String source, Store preferred, long installedCode) throws Exception {
        if (!source.isEmpty() || !managed(id)) return check(context, id, source, preferred, installedCode);
        Release listing = null, installedMatch = null;
        Exception primaryFailure = null;
        try {
            listing = check(context, id, "", preferred, installedCode);
            if (!listing.listingOnly) return listing;
        } catch (Exception failure) { primaryFailure = failure; }
        boolean includeAptoide = context.getSharedPreferences("watch", Context.MODE_PRIVATE).getBoolean(AptoideStore.AUTO, false);
        for (Store alternative : Store.alternatives(id, preferred, includeAptoide)) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("检查已中止");
            try {
                Release file = check(context, id, "", alternative, installedCode);
                if (file.listingOnly) continue;
                // A known release in the primary catalogue is only substituted by that same version.
                if (listing != null && ((listing.code > 0 && listing.code != file.code) || (!listing.name.isEmpty() && !listing.name.equals(file.name)))) continue;
                if (file.code > 0 && file.code <= installedCode) {
                    if (installedMatch == null || installedMatch.code < file.code) installedMatch = file;
                    continue;
                }
                return file;
            } catch (Exception unavailable) { /* Other stores may still have a file for the same package. */ }
        }
        if (installedMatch != null) return installedMatch;
        if (listing != null) return listing;
        I18n.Language language = I18n.resolve(context);
        String reason = primaryFailure == null ? "未取得版本信息" : NetworkErrors.message(primaryFailure, language);
        throw new IOException(preferred.label + " · " + reason + " · " + I18n.t(language, "其他来源也未找到适配的安装包"));
    }
    private static Release custom(String id, String source) throws Exception {
        URL url=https(source);
        if(!url.getPath().toLowerCase(Locale.ROOT).endsWith(".json")) return new Release("",source,"",-1,-1);
        JSONObject item=new JSONObject(text(source,65536));
        if(!id.equals(item.getString("packageName"))) throw new IOException("更新清单中的包名与插件不同");
        String sha=item.getString("sha256").toUpperCase(Locale.ROOT);
        long code=item.getLong("versionCode");
        if(!sha.matches("[0-9A-F]{64}") || code<=0) throw new IOException("更新清单的版本号或 SHA-256 无效");
        return new Release(item.getString("versionName"),https(item.getString("apkUrl")).toString(),sha,-1,code);
    }
    static String hex(byte[] raw) {
        char[] out=new char[raw.length*2]; String digits="0123456789ABCDEF";
        for(int i=0;i<raw.length;i++) { out[2*i]=digits.charAt((raw[i]&255)>>>4); out[2*i+1]=digits.charAt(raw[i]&15); }
        return new String(out);
    }
}
