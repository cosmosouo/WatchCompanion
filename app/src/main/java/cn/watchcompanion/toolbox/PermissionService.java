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
    static final int GRANT=IBinder.FIRST_CALL_TRANSACTION, LISTENER=GRANT+1, KEEP_ALIVE=LISTENER+1, FORCE_STOP=KEEP_ALIVE+1, DISALLOW_LISTENER=FORCE_STOP+1, DESTROY=16777115;
    private final Context context;
    public PermissionService(Context context) { this.context=context; }

    @Override protected boolean onTransact(int action, Parcel data, Parcel reply, int flags) throws RemoteException {
        if(action==INTERFACE_TRANSACTION) { reply.writeString(INTERFACE); return true; }
        int caller=Binder.getCallingUid();
        if(action==DESTROY && (caller==0 || caller==2000 || caller==android.os.Process.myUid())) { System.exit(0); return true; }
        if(action!=GRANT && action!=LISTENER && action!=DISALLOW_LISTENER && action!=KEEP_ALIVE && action!=FORCE_STOP) return super.onTransact(action,data,reply,flags);
        data.enforceInterface(INTERFACE);
        long identity=Binder.clearCallingIdentity();
        try {
            String[] owners=context.getPackageManager().getPackagesForUid(caller);
            if(owners==null || !Arrays.asList(owners).contains(BuildConfig.APPLICATION_ID)) throw new SecurityException("调用方不匹配");
            String id=data.readString(), value=data.readString();
            // Android allocates 100,000 UIDs per user. Shell/root may run in a different profile.
            String user=Integer.toString(caller/100000);
            String result;
            if(action==GRANT && PermissionRules.canGrant(id,value)) {
                result=run("/system/bin/pm","grant","--user",user,id,value);
            } else if((action==LISTENER || action==DISALLOW_LISTENER) && PermissionRules.canMirror(id) && value!=null) {
                ComponentName component=ComponentName.unflattenFromString(value);
                if(component==null || !id.equals(component.getPackageName())) throw new SecurityException("通知组件与选择的应用不匹配");
                ServiceInfo service=context.getPackageManager().getServiceInfo(component,0);
                if(!"android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(service.permission)) throw new SecurityException("组件未声明通知读取服务");
                result=run(notificationListenerArgs(component,user,action==LISTENER));
            } else if(action==KEEP_ALIVE && KeepAliveEngine.isAllowedPackage(id)) {
                result=applyKeepAlive(user,id);
            } else if(action==FORCE_STOP && KeepAliveEngine.isAllowedPackage(id)) {
                CommandOutcome stop=exec("/system/bin/am","force-stop","--user",user,id);
                result=stop.exitCode==0?"":(stop.message.isEmpty()?"系统返回 "+stop.exitCode:stop.message);
            } else { throw new SecurityException("该设置不在助手支持范围内"); }
            reply.writeNoException(); reply.writeString(result);
        } catch(Exception e) { reply.writeNoException(); reply.writeString(e.getClass().getSimpleName()+" · "+String.valueOf(e.getMessage())); }
        finally { Binder.restoreCallingIdentity(identity); }
        return true;
    }
    static String[] notificationListenerArgs(ComponentName component, String user, boolean enable) {
        return new String[]{
                "/system/bin/cmd", "notification",
                enable ? "allow_listener" : "disallow_listener",
                component.flattenToString(), user
        };
    }
    private static String applyKeepAlive(String user, String id) throws Exception {
        List<String> errors=new ArrayList<>();
        CommandOutcome wl=exec("/system/bin/cmd","deviceidle","whitelist","+"+id);
        if(wl.exitCode!=0) {
            CommandOutcome fallback=exec("/system/bin/dumpsys","deviceidle","whitelist","+"+id);
            if(fallback.exitCode!=0) errors.add("电池白名单失败"+(fallback.message.isEmpty()?"":"（"+fallback.message+"）"));
        }
        CommandOutcome bg=exec("/system/bin/cmd","appops","set","--user",user,id,"RUN_IN_BACKGROUND","allow");
        if(bg.exitCode!=0) errors.add("后台运行权限失败");
        CommandOutcome anyBg=exec("/system/bin/cmd","appops","set","--user",user,id,"RUN_ANY_IN_BACKGROUND","allow");
        if(anyBg.exitCode!=0) errors.add("任意后台权限失败");
        CommandOutcome bucket=exec("/system/bin/am","set-standby-bucket","--user",user,id,"active");
        if(bucket.exitCode!=0) errors.add("活跃分组设置失败");
        return errors.isEmpty()?"":String.join("；",errors);
    }
    private static final class CommandOutcome {
        final int exitCode;
        final String message;
        CommandOutcome(int exitCode, String message) { this.exitCode=exitCode; this.message=message; }
    }
    private static CommandOutcome exec(String... args) throws Exception {
        java.lang.Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        try {
            if(!p.waitFor(8,TimeUnit.SECONDS)) return new CommandOutcome(-1,"系统服务超时");
            try(InputStream in=p.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] b=new byte[512];int n;
                while(out.size()<2048 && (n=in.read(b))!=-1) out.write(b,0,n);
                String message=out.toString("UTF-8").trim();
                return new CommandOutcome(p.exitValue(),message);
            }
        } finally { p.destroyForcibly(); }
    }
    private static String run(String... args) throws Exception {
        CommandOutcome outcome=exec(args);
        if(outcome.exitCode!=0 && outcome.message.isEmpty()) return "系统返回 "+outcome.exitCode;
        return outcome.message;
    }
}
