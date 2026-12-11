package cn.watchcompanion.toolbox;

import java.util.*;

final class PermissionRules {
    static final String SCAN="android.permission.BLUETOOTH_SCAN", CONNECT="android.permission.BLUETOOTH_CONNECT";
    static final String COARSE="android.permission.ACCESS_COARSE_LOCATION", FINE="android.permission.ACCESS_FINE_LOCATION";
    static final String NOTIFY="android.permission.POST_NOTIFICATIONS", MOTION="android.permission.ACTIVITY_RECOGNITION";
    static final String PHONE="android.permission.READ_PHONE_STATE", CONTACTS="android.permission.READ_CONTACTS", SENSORS="android.permission.BODY_SENSORS";
    enum Extra {
        LOCATION("location"), CALLS("calls"), SENSORS("sensors"), MOTION("motion");
        final String key;
        Extra(String key) { this.key = key; }
    }
    static boolean supports(String id) { return Catalog.WEAR.equals(id) || Catalog.OS.equals(id) || Catalog.HEALTH.equals(id) || Catalog.plugin(id); }
    static boolean canGrant(String id,String permission) {
        if(!supports(id)) return false;
        if(MOTION.equals(permission)) return Catalog.HEALTH.equals(id);
        return SCAN.equals(permission)||CONNECT.equals(permission)||COARSE.equals(permission)||FINE.equals(permission)||NOTIFY.equals(permission)
                ||PHONE.equals(permission)||CONTACTS.equals(permission)||SENSORS.equals(permission);
    }
    static boolean canMirror(String id) { return Catalog.WEAR.equals(id)||Catalog.plugin(id); }
    static List<String> requested(String id,int os,int target,String[] manifest,Set<Extra> extras) {
        if(manifest==null || target<23 || !supports(id)) return Collections.emptyList();
        List<String> requested=Arrays.asList(manifest), result=new ArrayList<>();
        if(os>=31) { result.add(SCAN); result.add(CONNECT); }
        if(os<31 || target<31 || extras.contains(Extra.LOCATION)) { result.add(COARSE); result.add(FINE); }
        if(os>=33) result.add(NOTIFY);
        if(extras.contains(Extra.CALLS)) { result.add(PHONE); result.add(CONTACTS); }
        if(extras.contains(Extra.SENSORS)) result.add(SENSORS);
        if(os>=29 && extras.contains(Extra.MOTION) && Catalog.HEALTH.equals(id)) result.add(MOTION);
        result.retainAll(requested);return result;
    }
    static String label(String name) {
        if(SCAN.equals(name)) return "蓝牙扫描"; if(CONNECT.equals(name)) return "蓝牙连接";
        if(COARSE.equals(name)) return "大致位置"; if(FINE.equals(name)) return "精确位置";
        if(NOTIFY.equals(name)) return "发送通知"; if(MOTION.equals(name)) return "身体活动";
        if(PHONE.equals(name)) return "电话状态"; if(CONTACTS.equals(name)) return "读取通讯录"; if(SENSORS.equals(name)) return "身体传感器";
        return name;
    }
}
