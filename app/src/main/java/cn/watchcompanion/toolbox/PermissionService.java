package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** A Shizuku UserService. Its two operations address selected watch companion apps in the caller's user profile. */
public final class PermissionService extends Binder {
    static final String INTERFACE="cn.watchcompanion.toolbox.WatchPermissions";
    static final int GRANT=IBinder.FIRST_CALL_TRANSACTION, LISTENER=GRANT+1, DESTROY=16777115;
    private final Context context;
    public PermissionService(Context context) { this.context=context; }

    @Override protected boolean onTransact(int action, Parcel data, Parcel reply, int flags) throws RemoteException {
        if(action==INTERFACE_TRANSACTION) { reply.writeString(INTERFACE); return true; }
        int caller=Binder.getCallingUid();
        if(action==DESTROY && (caller==0 || caller==2000 || caller==android.os.Process.myUid())) { System.exit(0); return true; }
        if(action!=GRANT && action!=LISTENER) return super.onTransact(action,data,reply,flags);
        data.enforceInterface(INTERFACE);
        long identity=Binder.clearCallingIdentity();
        try {
            String[] owners=context.getPackageManager().getPackagesForUid(caller);
            if(owners==null || !Arrays.asList(owners).contains("cn.watchcompanion.toolbox")) throw new SecurityException("调用方不匹配");
            String id=data.readString(), value=data.readString();
            // Android allocates 100,000 UIDs per user. Shell/root may run in a different profile.
            String user=Integer.toString(caller/100000);
            String result;
            if(action==GRANT && PermissionRules.canGrant(id,value)) {
                result=run("/system/bin/pm","grant","--user",user,id,value);
            } else if(action==LISTENER && PermissionRules.canMirror(id) && value!=null) {
                ComponentName component=ComponentName.unflattenFromString(value);
                if(component==null || !id.equals(component.getPackageName())) throw new SecurityException("通知组件与选择的应用不匹配");
                ServiceInfo service=context.getPackageManager().getServiceInfo(component,0);
                if(!"android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(service.permission)) throw new SecurityException("组件未声明通知读取服务");
                result=run("/system/bin/cmd","notification","allow_listener",component.flattenToString(),user);
            } else { throw new SecurityException("该设置不在助手支持范围内"); }
            reply.writeNoException(); reply.writeString(result);
        } catch(Exception e) { reply.writeNoException(); reply.writeString(e.getClass().getSimpleName()+" · "+String.valueOf(e.getMessage())); }
        finally { Binder.restoreCallingIdentity(identity); }
        return true;
    }
    private static String run(String... args) throws Exception {
        java.lang.Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        try {
            if(!p.waitFor(8,TimeUnit.SECONDS)) return "系统服务超时";
            try(InputStream in=p.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] b=new byte[512];int n;
                while(out.size()<2048 && (n=in.read(b))!=-1) out.write(b,0,n);
                String message=out.toString("UTF-8").trim();
                if(p.exitValue()!=0 && message.isEmpty()) return "系统返回 "+p.exitValue();
                return message;
            }
        } finally { p.destroyForcibly(); }
    }
}
