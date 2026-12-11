package cn.watchcompanion.toolbox;

import android.content.pm.PackageInfo;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.security.MessageDigest;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

final class Transfers {
    interface Progress { void bytes(long done,long total); }
    final Apps apps;
    Transfers(Apps apps) { this.apps=apps; }
    File pending() {
        String name=apps.prefs.getString("ready.file","");
        if(!ApkProvider.valid(name)) return null;
        File file=new File(ApkProvider.directory(apps.context),name); return file.isFile()?file:null;
    }
    void discard() {
        File file=pending();
        if(apps.prefs.edit().remove("ready.file").remove("ready.id").remove("ready.version").remove("ready.code").remove("ready.source").commit() && file!=null) file.delete();
    }
    void tidy() {
        File ready=pending();
        if(ready!=null) {
            PackageInfo current=apps.installed(apps.prefs.getString("ready.id",""));
            if(current!=null && current.getLongVersionCode()>=apps.prefs.getLong("ready.code",Long.MAX_VALUE)) { discard();ready=null; }
        }
        File[] files=ApkProvider.directory(apps.context).listFiles();
        if(files!=null) for(File f:files) if(!f.equals(ready) && f.lastModified()<System.currentTimeMillis()-172800000L) f.delete();
    }
    void download(String id,Catalog.Release release,String source,Progress progress) throws Exception {
        progress.bytes(0,-1);
        Catalog.Release file = release.download();
        progress.bytes(0,file.size);
        HttpsURLConnection http=Catalog.open(file.url);
        try {
            String type = http.getContentType();
            if (type != null && (type.startsWith("text/html") || type.startsWith("application/xhtml")))
                throw new IOException("来源返回了网页，请从应用详情打开商店或切换更新源");
            try (InputStream in = http.getInputStream()) {
                long total=file.size>0?file.size:http.getContentLengthLong();
                stage(in,total,id,file,source,progress);
            }
        } finally { http.disconnect(); }
    }
    void importFile(Uri uri,String id,Progress progress) throws Exception {
        try(InputStream in=apps.context.getContentResolver().openInputStream(uri)) {
            if(in==null) throw new IOException("文件无法读取，请重新选择");
            stage(in,-1,id,null,"本地文件",progress);
        }
    }
    private void stage(InputStream in,long total,String expected,Catalog.Release release,String source,Progress progress) throws Exception {
        File dir=ApkProvider.directory(apps.context);
        if(!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建安装包目录");
        if(total>0 && dir.getUsableSpace()<total+8L*1024*1024) throw new IOException("手机剩余空间不足");
        String token=UUID.randomUUID().toString(); File tmp=new File(dir,token+".part"), apk=new File(dir,token+".apk");
        boolean recorded=false;
        try {
            String hash=release==null?"":release.hash;
            MessageDigest md=hash.isEmpty()?null:MessageDigest.getInstance(hash.length()==32?"MD5":"SHA-256");
            long done=0, last=0;byte[] buffer=new byte[65536];int n;
            try(OutputStream out=new BufferedOutputStream(new FileOutputStream(tmp))) {
                while((n=in.read(buffer))!=-1) {
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已中止");
                    done+=n;
                    if(done>1536L*1024*1024 || (total>0 && done>total)) throw new IOException("安装包大小与来源信息不符或过大");
                    out.write(buffer,0,n); if(md!=null) md.update(buffer,0,n);
                    if(System.currentTimeMillis()-last>=400) { progress.bytes(done,total); last=System.currentTimeMillis(); }
                }
            }
            if(total>0 && done!=total) throw new IOException("下载未完成，请重试");
            if(md!=null && !hash.equals(Catalog.hex(md.digest()))) throw new IOException("文件摘要不匹配，请重新检查更新");
            if(!tmp.renameTo(apk)) throw new IOException("无法保存安装包");
            synchronized (Transfers.class) {
                PackageInfo info=apps.verify(apk,expected,release);
                progress.bytes(done,total);
                File previous=pending();
                SharedPreferences.Editor record=apps.prefs.edit().putString("ready.file",apk.getName()).putString("ready.id",info.packageName)
                        .putString("ready.version",info.versionName).putLong("ready.code",info.getLongVersionCode()).putString("ready.source",source);
                String signerKey = "storeSigner." + info.packageName;
                if (release != null && release.storeFileFor(info.packageName) && Catalog.listed(info.packageName) && Catalog.pin(info.packageName).isEmpty() && !apps.prefs.contains(signerKey))
                    record.putString(signerKey, Apps.signatures(info, false).iterator().next());
                recorded=record.commit();
                if(!recorded) throw new IOException("安装包状态保存失败，请重试");
                if(previous!=null && !previous.equals(apk)) previous.delete();
            }
        } finally { tmp.delete(); if(!recorded) apk.delete(); }
    }
}
