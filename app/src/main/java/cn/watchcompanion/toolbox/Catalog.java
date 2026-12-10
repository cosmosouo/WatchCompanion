package cn.watchcompanion.toolbox;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;

final class Catalog {
    static final String WEAR="com.samsung.android.app.watchmanager";
    static final String HEALTH="com.sec.android.app.shealth";
    static final String OS="com.google.android.wearable.app.cn";
    static final List<String> CORE=Arrays.asList(WEAR, HEALTH, OS);
    static final List<String> OLD_PLUGINS=Arrays.asList("com.samsung.android.waterplugin", "com.samsung.android.heartplugin",
            "com.samsung.android.gearnplugin", "com.samsung.android.gearpplugin", "com.samsung.android.geargplugin");
    static final String WEAR_CERT="34DF0E7A9F1CF1892E45C056B4973CD81CCF148A4050D11AEA4AC5A65F900A42";
    static final String HEALTH_CERT="B9A42DD5FC4E054889AE4127A6274CEC64E75C41733D42F5991E7019F9EA5CAF";
    static final String OS_CERT="85CD5973541BE6F477D847A0BCC6AA2527684B819CD5968529664CB07157B6FE";
    private static final Pattern PAGE_DATA=Pattern.compile("<script\\b[^>]*\\bid=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE|Pattern.DOTALL);

    static String title(String id) {
        if(WEAR.equals(id)) return "三星智能穿戴";
        if(HEALTH.equals(id)) return "三星健康";
        if(OS.equals(id)) return "Wear OS 中国版";
        return id;
    }
    static boolean plugin(String id) {
        return id!=null && (OLD_PLUGINS.contains(id) || id.matches("com\\.samsung\\.wearable\\.watch[a-z0-9]{1,24}(plugin|manager)"));
    }
    static boolean managed(String id) { return CORE.contains(id) || plugin(id); }
    static String pin(String id) {
        if(WEAR.equals(id)) return WEAR_CERT;
        if(HEALTH.equals(id)) return HEALTH_CERT;
        if(OS.equals(id)) return OS_CERT;
        return "";
    }
    static String page(String id) { return "https://sj.qq.com/appdetail/"+id; }

    static final class Release {
        final String name, url, hash;
        final long size, code;
        Release(String name, String url, String hash, long size, long code) {
            this.name=name; this.url=url; this.hash=hash; this.size=size; this.code=code;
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
                return new Release(version,"https://imtt.dd.qq.com/16891/apk/"+digest+".apk",digest,item.optLong("apk_size",-1),-1);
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
        URL url=https(address);
        for(int i=0;i<6;i++) {
            HttpsURLConnection http=(HttpsURLConnection)url.openConnection();
            http.setInstanceFollowRedirects(false); http.setConnectTimeout(10000); http.setReadTimeout(25000);
            http.setRequestProperty("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36");
            http.setRequestProperty("Accept-Language","zh-CN,zh;q=0.9");
            try {
                int status=http.getResponseCode();
                if(status==200) return http;
                String next=http.getHeaderField("Location");
                if(status<300 || status>=400 || next==null) throw new IOException("来源返回 HTTP "+status);
                url=https(new URL(url,next).toString());
            } catch(IOException ex) { http.disconnect(); throw ex; }
            http.disconnect();
        }
        throw new IOException("来源重定向次数过多");
    }
    static String text(String url, int limit) throws IOException {
        HttpsURLConnection http=open(url);
        try(InputStream in=http.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buf=new byte[16384]; int count;
            while((count=in.read(buf))!=-1) {
                if(out.size()+count>limit) throw new IOException("版本信息过大");
                out.write(buf,0,count);
            }
            return out.toString("UTF-8");
        } finally { http.disconnect(); }
    }
    static Release check(String id, String source) throws Exception {
        if(CORE.contains(id)) return parseStore(text(page(id),3*1024*1024),id);
        if(!plugin(id) || source.isEmpty()) throw new IOException("插件可通过穿戴向导、文件或指定来源更新");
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
