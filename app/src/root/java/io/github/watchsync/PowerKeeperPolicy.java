package io.github.watchsync;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import cn.watchcompanion.toolbox.HyperOsAccess;

final class PowerKeeperPolicy {
    private static final Uri TABLE = Uri.parse("content://0@com.miui.powerkeeper.configure/userTable");
    private static final String MATCH = "pkgName = ? AND userId = ?";
    private static final String UNRESTRICTED = "noRestrict";
    private static final String CONTENT = "/system/bin/content";
    private final ContentResolver resolver;
    private final int user;
    private final String pkg;
    private final String[] args;
    private final Runner runner;
    private boolean useCommand;

    interface Runner {
        String output(String... args);
    }

    PowerKeeperPolicy(ContentResolver resolver, int user, String pkg, Runner runner) {
        this.resolver = resolver;
        this.user = user;
        this.pkg = pkg;
        this.args = new String[]{pkg, Integer.toString(user)};
        this.runner = runner;
    }

    private String read() {
        if (useCommand) return queryCommand();
        Cursor cursor;
        try {
            cursor = resolver.query(TABLE, new String[]{"pkgName", "userId", "bgControl"}, MATCH, args, null);
        } catch (RuntimeException unavailable) {
            useCommand = true;
            return queryCommand();
        }
        try (cursor) {
            if (cursor == null) return null;
            if (!cursor.moveToFirst()) return "";
            if (!args[0].equals(cursor.getString(cursor.getColumnIndexOrThrow("pkgName")))
                    || !args[1].equals(cursor.getString(cursor.getColumnIndexOrThrow("userId")))) return null;
            String mode = cursor.getString(cursor.getColumnIndexOrThrow("bgControl"));
            return mode == null || mode.isBlank() || "null".equalsIgnoreCase(mode) || cursor.moveToNext() ? null : mode;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static Boolean unrestricted(ContentResolver resolver, int user, String pkg) {
        return new PowerKeeperPolicy(resolver, user, pkg, PairingRootMain::commandOutput).unrestricted();
    }

    Boolean unrestricted() {
        String mode = read();
        if (mode == null || mode.isEmpty()) return null;
        return UNRESTRICTED.equals(mode);
    }

    static void apply(ContentResolver resolver, int user, String pkg) {
        new PowerKeeperPolicy(resolver, user, pkg, PairingRootMain::commandOutput).apply();
    }

    private String selection() {
        return "pkgName='" + pkg + "' AND userId=" + user;
    }

    private String queryCommand() {
        if (user < 0 || !pkg.matches("[a-zA-Z0-9._]{3,128}")) return null;
        String output = runner.output(CONTENT, "query", "--uri", TABLE.toString(),
                "--projection", "pkgName:bgControl:userId", "--where", selection());
        return HyperOsAccess.policy(output, pkg, user);
    }

    private void writeCommand(boolean insert) {
        if (insert) {
            runner.output(CONTENT, "insert", "--uri", TABLE.toString(), "--bind", "pkgName:s:" + pkg,
                    "--bind", "userId:i:" + user, "--bind", "bgControl:s:" + UNRESTRICTED);
        } else {
            runner.output(CONTENT, "update", "--uri", TABLE.toString(), "--bind", "bgControl:s:" + UNRESTRICTED,
                    "--where", selection());
        }
    }

    void apply() {
        String previous = read();
        if (previous == null || UNRESTRICTED.equals(previous)) return;
        if (useCommand) writeCommand(previous.isEmpty());
        else if (!writeProvider(previous.isEmpty())) return;
        String current = read();
        if (current == null || UNRESTRICTED.equals(current)) return;
        if (useCommand) {
            runner.output(CONTENT, "call", "--uri", TABLE.toString(), "--method", "userTableupdate",
                    "--extra", "pkgName:s:" + pkg, "--extra", "userId:i:" + user, "--extra", "bgControl:s:" + UNRESTRICTED);
            return;
        }
        try {
            Bundle request = new Bundle();
            request.putInt("userId", user);
            request.putString("pkgName", pkg);
            request.putString("bgControl", UNRESTRICTED);
            resolver.call(TABLE, "userTableupdate", null, request);
        } catch (RuntimeException ignored) { }
    }

    private boolean writeProvider(boolean insert) {
        ContentValues values = new ContentValues();
        values.put("bgControl", UNRESTRICTED);
        try {
            if (insert) {
                values.put("userId", user);
                values.put("pkgName", pkg);
                resolver.insert(TABLE, values);
            } else {
                resolver.update(TABLE, values, MATCH, args);
            }
        } catch (SecurityException denied) {
            return false;
        } catch (RuntimeException ignored) { }
        return true;
    }
}
