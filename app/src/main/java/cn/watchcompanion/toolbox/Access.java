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
        return configure(apps,service,selected,mirror,extras,false);
    }
    static String configure(Apps apps,IBinder service,List<String> selected,boolean mirror,Set<PermissionRules.Extra> extras,boolean keepAlive) throws Exception {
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
            if(keepAlive && KeepAliveEngine.isAllowedPackage(id)) {
                boolean before=KeepAliveEngine.isIgnoringBatteryOptimizations(apps.context,id);
                String response=call(service,PermissionService.KEEP_ALIVE,id,"");
                boolean after=KeepAliveEngine.isIgnoringBatteryOptimizations(apps.context,id);
                String detail=response.isEmpty()?(before?"已刷新（电池原已在白名单）":"已开启（白名单 + 后台活跃）"):status(after,response);
                output.append("  后台保活 · ").append(detail).append('\n');
            }
            output.append('\n');
        }
        return output.length()==0?"没有符合条件的已安装应用。请先安装配套应用，再选择要配置的项目。":output.toString().trim();
    }
    static String applyKeepAlive(Apps apps,IBinder service,List<String> targets) throws Exception {
        StringBuilder output=new StringBuilder();
        for(String id:targets) {
            if(!KeepAliveEngine.isAllowedPackage(id) || apps.installed(id)==null) continue;
            boolean before=KeepAliveEngine.isIgnoringBatteryOptimizations(apps.context,id);
            String response=call(service,PermissionService.KEEP_ALIVE,id,"");
            boolean after=KeepAliveEngine.isIgnoringBatteryOptimizations(apps.context,id);
            output.append(apps.title(id)).append('\n');
            String detail=response.isEmpty()?(before?"已刷新策略（电池原已在白名单）":"已配置（电池白名单 + 允许后台 + 活跃分组）"):status(after,response);
            output.append("  通用保活 · ").append(detail).append("\n\n");
        }
        return output.length()==0?"未检测到已安装的配对组件，请先安装配套应用。":output.toString().trim();
    }
    static String forceStopComponents(Apps apps,IBinder service,List<String> targets) throws Exception {
        StringBuilder output=new StringBuilder();
        for(String id:targets) {
            if(!KeepAliveEngine.isAllowedPackage(id) || apps.installed(id)==null) continue;
            String response=call(service,PermissionService.FORCE_STOP,id,"");
            output.append(apps.title(id)).append('\n');
            output.append("  强行停止 · ").append(response.isEmpty()?"已完成":status(false,response)).append("\n\n");
        }
        return output.length()==0?"未检测到需要停止的配对组件。":output.toString().trim();
    }
    static String toggleListener(Apps apps, IBinder service, String id, ComponentName component, boolean enable) throws Exception {
        if (component == null || !PermissionRules.canMirror(id) || !id.equals(component.getPackageName())) {
            return "该应用不支持通过助手修改通知使用权";
        }
        PackageInfo installed = apps.installed(id);
        if (installed == null || !apps.trusted(installed)) {
            return "请先核对应用签名后再切换通知使用权";
        }
        int action = enable ? PermissionService.LISTENER : PermissionService.DISALLOW_LISTENER;
        String response = call(service, action, id, component.flattenToString());
        if (waitForListenerState(apps, component, enable)) return "";
        if (response == null || response.isEmpty()) {
            return enable ? "系统未立即开启通知使用权，请前往系统设置确认" : "系统未立即关闭通知使用权，请前往系统设置确认";
        }
        String firstLine = response.split("\n", 2)[0];
        return firstLine.substring(0, Math.min(120, firstLine.length()));
    }
    static boolean waitForListenerState(Apps apps, ComponentName component, boolean expected) {
        for (int attempt = 0; attempt < 12; attempt++) {
            if (apps.listenerEnabled(component) == expected) return true;
            try { Thread.sleep(50); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return apps.listenerEnabled(component) == expected;
    }
}
