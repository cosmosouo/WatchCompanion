package cn.watchcompanion.toolbox;

import java.util.*;

final class PermissionRules {
    static final String SCAN="android.permission.BLUETOOTH_SCAN", CONNECT="android.permission.BLUETOOTH_CONNECT";
    static final String COARSE="android.permission.ACCESS_COARSE_LOCATION", FINE="android.permission.ACCESS_FINE_LOCATION";
    static final String NOTIFY="android.permission.POST_NOTIFICATIONS", MOTION="android.permission.ACTIVITY_RECOGNITION";
    static boolean canGrant(String id,String permission) {
        if(!Catalog.managed(id)) return false;
        if(MOTION.equals(permission)) return Catalog.HEALTH.equals(id);
        return SCAN.equals(permission)||CONNECT.equals(permission)||COARSE.equals(permission)||FINE.equals(permission)||NOTIFY.equals(permission);
    }
    static boolean canMirror(String id) { return Catalog.WEAR.equals(id)||Catalog.plugin(id); }
    static List<String> requested(String id,int os,int target,String[] manifest,boolean motion) {
        if(manifest==null || target<23 || !Catalog.managed(id)) return Collections.emptyList();
        List<String> requested=Arrays.asList(manifest), result=new ArrayList<>();
        if(os>=31) { result.add(SCAN); result.add(CONNECT); }
        if(os<31 || target<31) { result.add(COARSE); result.add(FINE); }
        if(os>=33) result.add(NOTIFY);
        if(os>=29 && motion && Catalog.HEALTH.equals(id)) result.add(MOTION);
        result.retainAll(requested);return result;
    }
    static String label(String name) {
        if(SCAN.equals(name)) return "蓝牙扫描"; if(CONNECT.equals(name)) return "蓝牙连接";
        if(COARSE.equals(name)) return "大致位置"; if(FINE.equals(name)) return "精确位置";
        if(NOTIFY.equals(name)) return "发送通知"; if(MOTION.equals(name)) return "身体活动";
        return name;
    }
}
