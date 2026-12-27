package cn.watchcompanion.toolbox;

import java.util.regex.Pattern;

public final class HyperOsAccess {
    public static final String AUTOSTART = "10008";
    public static final String BACKGROUND_LAUNCH = "10021";
    public static final String LOCK_SCREEN = "10020";
    final Boolean autostart;
    final Boolean backgroundLaunch;
    final Boolean lockScreen;
    final long checkedAt;

    HyperOsAccess(String output) {
        autostart = mode(output, AUTOSTART);
        backgroundLaunch = mode(output, BACKGROUND_LAUNCH);
        lockScreen = mode(output, LOCK_SCREEN);
        checkedAt = System.currentTimeMillis();
    }

    public static String policy(String output, String pkg, int user) {
        if (output == null) return null;
        try {
            return KeepAliveEngine.checkedPolicy(output, pkg, user);
        } catch (java.io.IOException unverified) {
            return null;
        }
    }

    public static Boolean mode(String output, String op) {
        if (output == null || output.isEmpty()) return null;
        var matcher = Pattern.compile("(?m)^[ \\t]*(?:Uid mode:[ \\t]*)?MIUIOP\\(" + Pattern.quote(op)
                + "\\):[ \\t]*([a-z]+)\\b").matcher(output);
        Boolean value = null;
        while (matcher.find()) {
            Boolean mode = switch (matcher.group(1)) {
                case "allow" -> true;
                case "ignore", "deny", "foreground" -> false;
                default -> null;
            };
            if (mode == null || (value != null && !value.equals(mode))) return null;
            value = mode;
        }
        return value;
    }

    String summary() {
        return "自启动" + label(autostart) + " · 后台启动" + label(backgroundLaunch) + " · 锁屏显示" + label(lockScreen);
    }

    private static String label(Boolean allowed) {
        return allowed == null ? "未确认" : allowed ? "已开启" : "未开启";
    }
}
