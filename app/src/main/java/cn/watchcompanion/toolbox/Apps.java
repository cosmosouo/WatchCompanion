package cn.watchcompanion.toolbox;

import android.content.*;
import android.content.pm.*;
import android.os.Build;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

final class Apps {
    private static final int INFO=PackageManager.GET_SIGNING_CERTIFICATES|PackageManager.GET_PERMISSIONS|PackageManager.GET_SERVICES;
    final Context context;
    final PackageManager pm;
    final SharedPreferences prefs;
    private Map<String, PackageInfo> renderInstalledCache;
    private List<String> renderIdsCache;
    Apps(Context c) { context=c; pm=c.getPackageManager(); prefs=c.getSharedPreferences("watch",Context.MODE_PRIVATE); }
    void beginRenderCache() {
        renderInstalledCache = new HashMap<>();
        renderIdsCache = null;
    }
    void endRenderCache() {
        renderInstalledCache = null;
        renderIdsCache = null;
    }
    PackageInfo installed(String id) {
        if (renderInstalledCache != null && renderInstalledCache.containsKey(id)) {
            return renderInstalledCache.get(id);
        }
        PackageInfo info;
        try { info = pm.getPackageInfo(id, INFO); } catch(PackageManager.NameNotFoundException e) { info = null; }
        if (renderInstalledCache != null) renderInstalledCache.put(id, info);
        return info;
    }
    List<String> ids() {
        if (renderIdsCache != null) return renderIdsCache;
        Set<String> plugins=new TreeSet<>();
        // Package visibility is restricted to our manifest queries on Android 11+.
        for(PackageInfo p:pm.getInstalledPackages(0)) if(Catalog.plugin(p.packageName)) plugins.add(p.packageName);
        List<String> result=new ArrayList<>(Catalog.REQUIRED); result.addAll(Catalog.OPTIONAL); result.addAll(plugins);
        if (renderInstalledCache != null) renderIdsCache = result;
        return result;
    }
    String title(String id) {
        if(!Catalog.plugin(id)) return Catalog.title(id);
        PackageInfo p=installed(id); return p==null?id:pm.getApplicationLabel(p.applicationInfo).toString();
    }
    static Set<String> signatures(PackageInfo p, boolean history) {
        Set<String> result=new TreeSet<>();
        if(p==null || p.signingInfo==null) return result;
        Signature[] certs=history && !p.signingInfo.hasMultipleSigners()?p.signingInfo.getSigningCertificateHistory():p.signingInfo.getApkContentsSigners();
        if(certs==null) return result;
        try { for(Signature cert:certs) result.add(Catalog.hex(MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()))); }
        catch(java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
        return result;
    }
    static boolean coreSigned(PackageInfo p) {
        return p!=null && !Catalog.pin(p.packageName).isEmpty() && p.signingInfo!=null && !p.signingInfo.hasMultipleSigners() && signatures(p,true).contains(Catalog.pin(p.packageName));
    }
    boolean trusted(PackageInfo p) {
        if(p==null) return false;
        if(Catalog.listed(p.packageName)) return coreSigned(p);
        if(!Catalog.plugin(p.packageName) || p.signingInfo==null || p.signingInfo.hasMultipleSigners()) return false;
        Set<String> history=signatures(p,true);
        if(history.contains(Catalog.WEAR_CERT) || history.contains(prefs.getString("trust."+p.packageName,""))) return true;
        try { return Catalog.WEAR.equals(pm.getInstallerPackageName(p.packageName)) && coreSigned(installed(Catalog.WEAR)); }
        catch(RuntimeException e) { return false; }
    }
    void trustInstalledPlugin(PackageInfo p) {
        Set<String> current=signatures(p,false);
        if(Catalog.plugin(p.packageName) && current.size()==1) prefs.edit().putString("trust."+p.packageName,current.iterator().next()).apply();
    }
    PackageInfo verify(File file, String expected, Catalog.Release release) throws IOException {
        return verify(file, expected, release, release != null && release.allowDowngrade);
    }
    PackageInfo verify(File file, String expected, Catalog.Release release, boolean allowDowngrade) throws IOException {
        PackageInfo archive=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_META_DATA | PackageManager.GET_CONFIGURATIONS);
        if(archive==null || archive.signingInfo==null) throw new IOException("无法识别签名完整的安装包");
        String id=archive.packageName;
        if(!Catalog.managed(id) || (expected!=null && !expected.equals(id))) throw new IOException("安装包与选定的配套应用不匹配");
        if(archive.applicationInfo==null || archive.applicationInfo.minSdkVersion>Build.VERSION.SDK_INT) throw new IOException("此版本要求更高的 Android 版本");
        if (archive.reqFeatures != null) {
            for (FeatureInfo feature : archive.reqFeatures) {
                if (PackageManager.FEATURE_WATCH.equals(feature.name) && (feature.flags & FeatureInfo.FLAG_REQUIRED) != 0)
                    throw new IOException("该安装包适用于手表，请选择手机版 APK");
            }
        }
        if (file.isDirectory()) {
            File[] parts = file.listFiles();
            if (archive.splitNames == null || parts == null || parts.length < 2 || archive.splitNames.length != parts.length - 1 || !new File(file, "base.apk").isFile())
                throw new IOException("安装包的分包集合不完整，请重新下载");
        } else if ((archive.splitNames != null && archive.splitNames.length > 0) || (archive.applicationInfo.metaData != null
                && archive.applicationInfo.metaData.getBoolean("com.android.vending.splits.required", false)))
            throw new IOException("此应用需要配套分包，可在助手内选择 Google Play 重新检查");
        PackageInfo old=installed(id);
        Set<String> current=signatures(archive,false), history=signatures(archive,true);
        if(current.isEmpty()) throw new IOException("安装包缺少签名");
        if (release != null && release.mirrorFile()) {
            if (archive.getLongVersionCode() <= 0 || archive.versionName == null || archive.versionName.trim().isEmpty())
                throw new IOException("备用源安装包缺少版本信息");
            String pin = Catalog.mirrorPin(id);
            if (current.size() != 1 || (!pin.isEmpty() && !history.contains(pin)))
                throw new IOException("备用源安装包签名与已核对的发布者不符");
        }
        if (!Catalog.pin(id).isEmpty() && !coreSigned(archive)) throw new IOException("签名与已核对的发布者不符");
        if (Catalog.listed(id) && Catalog.pin(id).isEmpty()) {
            String signer = prefs.getString("storeSigner." + id, "");
            String mirrorPin = Catalog.mirrorPin(id);
            boolean verifiedMirror = release != null && release.mirrorFile() && !mirrorPin.isEmpty() && history.contains(mirrorPin);
            if (archive.signingInfo.hasMultipleSigners() || current.size() != 1 || (!signer.isEmpty() && !history.contains(signer)))
                throw new IOException("安装包签名与已核对的商店版本不符");
            if (signer.isEmpty() && old == null && !verifiedMirror && (release == null || !release.storeFileFor(id))
                    && !history.contains(Catalog.WEAR_CERT) && !history.contains(Catalog.HEALTH_CERT))
                throw new IOException("首次安装请从所选商店取得此应用，以核对签名。安装后可导入同签名的更新。");
        }
        if(old!=null) {
            Set<String> installed=signatures(old,false);
            boolean same=!installed.isEmpty() && installed.equals(current);
            boolean rotation=installed.size()==1 && current.size()==1 && history.containsAll(installed);
            if(!same && !rotation) throw new IOException("安装包签名与手机上的版本不匹配");
            if(!allowDowngrade && archive.getLongVersionCode()<=old.getLongVersionCode()) throw new IOException("本机已是这一版或更高版本（"+old.versionName+"）");
        } else if(Catalog.plugin(id) && (current.size()!=1 || !history.contains(Catalog.WEAR_CERT))) {
            throw new IOException("首次安装此签名的插件，请先通过三星智能穿戴配对。之后即可在此导入更新");
        }
        if(release!=null && ((!release.name.isEmpty() && !release.name.equals(archive.versionName)) || (release.code>0 && release.code!=archive.getLongVersionCode())))
            throw new IOException("下载的版本与来源信息不同，请重新检查更新");
        return archive;
    }
    List<ComponentName> listeners(String id) {
        List<ComponentName> list=new ArrayList<>();
        Intent intent=new Intent(NotificationListenerService.SERVICE_INTERFACE).setPackage(id);
        for(ResolveInfo r:pm.queryIntentServices(intent,0)) {
            ServiceInfo s=r.serviceInfo;
            if(s!=null && id.equals(s.packageName) && "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(s.permission)) list.add(new ComponentName(id,s.name));
        }
        return list;
    }
    boolean listenerEnabled(ComponentName component) {
        String value=Settings.Secure.getString(context.getContentResolver(),"enabled_notification_listeners");
        if(value!=null) for(String s:value.split(":")) if(component.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }
}
