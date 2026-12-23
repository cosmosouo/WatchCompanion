package cn.watchcompanion.toolbox;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.Arrays;

public final class ApkProvider extends ContentProvider {
    static final String AUTH=BuildConfig.APPLICATION_ID+".files";
    static final String TYPE="application/vnd.android.package-archive";
    static File directory(Context context) { return new File(context.getFilesDir(),"staged"); }
    static boolean valid(String name) { return name!=null && name.matches("[0-9a-f-]{36}\\.apk"); }
    static boolean validSetDir(String name) { return name!=null && name.matches("[0-9a-f-]{36}\\.set"); }
    static boolean validSplitPart(String name) { return name!=null && name.matches("[A-Za-z0-9._-]+\\.apk") && !name.contains(".."); }
    static Uri uri(String name) { return new Uri.Builder().scheme("content").authority(AUTH).appendPath(name).build(); }
    static Uri splitUri(String dirName, String partName) {
        return new Uri.Builder().scheme("content").authority(AUTH).appendPath(dirName).appendPath(partName).build();
    }
    private File file(Uri uri) {
        if(!AUTH.equals(uri.getAuthority())) throw new IllegalArgumentException("无效的安装包");
        java.util.List<String> segments = uri.getPathSegments();
        if (segments.size() == 1 && valid(segments.get(0))) {
            return new File(directory(getContext()), segments.get(0));
        }
        if (segments.size() == 2 && validSetDir(segments.get(0)) && validSplitPart(segments.get(1))) {
            return new File(new File(directory(getContext()), segments.get(0)), segments.get(1));
        }
        throw new IllegalArgumentException("无效的安装包");
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { file(uri); return TYPE; }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!"r".equals(mode)) throw new FileNotFoundException("只读");
        return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] projection,String where,String[] args,String order) {
        File f=file(uri);
        String[] fields=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor result=new MatrixCursor(fields); Object[] row=new Object[fields.length];
        for(int i=0;i<fields.length;i++) {
            if(OpenableColumns.DISPLAY_NAME.equals(fields[i])) row[i]=f.getName();
            if(OpenableColumns.SIZE.equals(fields[i])) row[i]=f.length();
        }
        result.addRow(row); return result;
    }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String w,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String w,String[] a) { throw new UnsupportedOperationException(); }
}
