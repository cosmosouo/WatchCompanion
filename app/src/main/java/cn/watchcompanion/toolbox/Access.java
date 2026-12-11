package cn.watchcompanion.toolbox;

import android.content.ComponentName;
import android.content.pm.*;
import android.os.*;
import java.util.*;

final class Access {
    static String call(IBinder service,int operation,String id,String value) throws Exception {
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(PermissionService.INTERFACE); data.writeString(id); data.writeString(value);
            if(!service.transact(operation,data,reply,0)) return "服务未识别该操作";
            reply.readException();String result=reply.readString(); return result==null?"":result;
        } finally { data.recycle();reply.recycle(); }
    }
    private static String status(boolean success,String response) {
        if(success) return "已开启";
        if(response==null || response.isEmpty()) return "需要在系统设置确认";
        String first=response.split("\n",2)[0];return "需手动确认 · "+first.substring(0,Math.min(105,first.length()));
    }
    static String configure(Apps apps,IBinder service,List<String> selected,boolean mirror,Set<PermissionRules.Extra> extras) throws Exception {
        StringBuilder output=new StringBuilder();
        for(String id:selected) {
            PackageInfo p=apps.installed(id);
            if(p==null || !apps.trusted(p)) continue;
            output.append(apps.title(id)).append('\n');
            List<String> permissions=PermissionRules.requested(id,Build.VERSION.SDK_INT,p.applicationInfo.targetSdkVersion,p.requestedPermissions,extras);
            for(String permission:permissions) {
                boolean enabled=apps.pm.checkPermission(permission,id)==PackageManager.PERMISSION_GRANTED;
                String response=enabled?"":call(service,PermissionService.GRANT,id,permission);
                boolean now=apps.pm.checkPermission(permission,id)==PackageManager.PERMISSION_GRANTED;
                output.append("  ").append(PermissionRules.label(permission)).append(" · ").append(enabled?"原已开启":status(now,response)).append('\n');
            }
            if(permissions.isEmpty()) output.append("  未声明本次可配置的普通权限\n");
            if(mirror && PermissionRules.canMirror(id)) {
                List<ComponentName> listeners=apps.listeners(id);
                if(listeners.isEmpty()) output.append("  本应用未提供通知转发服务\n");
                else if(listeners.size()>1) output.append("  多个通知服务，请到系统通知使用权中选择\n");
                else {
                    ComponentName c=listeners.get(0);boolean enabled=apps.listenerEnabled(c);
                    String response=enabled?"":call(service,PermissionService.LISTENER,id,c.flattenToString());
                    output.append("  通知读取 · ").append(enabled?"原已开启":status(apps.listenerEnabled(c),response)).append('\n');
                }
            }
            output.append('\n');
        }
        return output.length()==0?"没有符合条件的已安装应用。请先安装配套应用，再选择要配置的项目。":output.toString().trim();
    }
}
