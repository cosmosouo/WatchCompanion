package io.github.watchsync;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowContentResolver;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class PowerKeeperPolicyTest {
    private static final String WATCH = WatchPlugins.WATCH7;

    private static ContentResolver register(Provider provider) {
        ShadowContentResolver.registerProviderInternal("0@com.miui.powerkeeper.configure", provider);
        return RuntimeEnvironment.getApplication().getContentResolver();
    }

    private static final class Provider extends ContentProvider {
        String mode = "miuiAuto";
        int user = 10;
        int inserts, updates, calls;
        boolean reject, duplicate, unavailable;

        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return null; }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new AssertionError(); }

        @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
            if (unavailable) throw new SecurityException("No provider caller");
            assertEquals("pkgName = ? AND userId = ?", selection);
            assertArrayEquals(new String[]{WATCH, "10"}, args);
            var cursor = new MatrixCursor(columns);
            if (mode != null) cursor.addRow(new Object[]{WATCH, user, mode});
            if (duplicate) cursor.addRow(new Object[]{WATCH, user, "miuiAuto"});
            return cursor;
        }

        @Override public Uri insert(Uri uri, ContentValues values) {
            inserts++;
            assertEquals(3, values.size());
            assertEquals(WATCH, values.getAsString("pkgName"));
            assertEquals(Integer.valueOf(10), values.getAsInteger("userId"));
            mode = values.getAsString("bgControl");
            return uri;
        }

        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
            updates++;
            assertEquals(1, values.size());
            assertEquals("pkgName = ? AND userId = ?", selection);
            assertArrayEquals(new String[]{WATCH, "10"}, args);
            if (!reject) mode = values.getAsString("bgControl");
            return 1;
        }

        @Override public Bundle call(String method, String arg, Bundle extras) {
            assertEquals("userTableupdate", method);
            assertEquals(WATCH, extras.getString("pkgName"));
            assertEquals(10, extras.getInt("userId"));
            calls++;
            return Bundle.EMPTY;
        }
    }

    @Test public void existingPolicyIsUpdatedWithoutUnknownColumnsOrDuplicateInserts() {
        Provider provider = new Provider();
        ContentResolver resolver = register(provider);
        assertEquals(Boolean.FALSE, PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        assertEquals(Boolean.TRUE, PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
        assertEquals(1, provider.updates);
        assertEquals(0, provider.inserts + provider.calls);
    }

    @Test public void onlyACertifiedEmptyResultIsInserted() {
        Provider provider = new Provider();
        ContentResolver resolver = register(provider);
        provider.user = 0;
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        assertNull(PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
        provider.user = 10;
        provider.duplicate = true;
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        assertNull(PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
        assertEquals(0, provider.inserts + provider.updates + provider.calls);
        provider.duplicate = false;
        provider.mode = null;
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        assertEquals(1, provider.inserts);
        assertEquals(Boolean.TRUE, PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
    }

    @Test public void commandSuccessIsNotProofOfAPolicyChange() {
        Provider provider = new Provider();
        provider.reject = true;
        ContentResolver resolver = register(provider);
        PowerKeeperPolicy.apply(resolver, 10, WATCH);
        assertEquals(1, provider.updates);
        assertEquals(1, provider.calls);
        assertEquals(Boolean.FALSE, PowerKeeperPolicy.unrestricted(resolver, 10, WATCH));
    }

    private static String policyRow(String mode) {
        return "Row: 0 pkgName=" + WATCH + ", bgControl=" + mode + ", userId=10";
    }

    @Test public void unavailableCallerUsesExactPolicyAndAlwaysVerifiesTheWrite() {
        var provider = new Provider();
        provider.unavailable = true;
        var commands = new java.util.ArrayList<String>();
        var mode = new java.util.concurrent.atomic.AtomicReference<>("miuiAuto");
        var policy = new PowerKeeperPolicy(register(provider), 10, WATCH, args -> {
            commands.add(args[1]);
            assertEquals("/system/bin/content", args[0]);
            assertEquals("content://0@com.miui.powerkeeper.configure/userTable", args[3]);
            if (args[1].equals("call")) {
                assertTrue(java.util.List.of(args).contains("userId:i:10"));
                mode.set("noRestrict");
                return "";
            }
            assertEquals("pkgName='" + WATCH + "' AND userId=10", args[args.length - 1]);
            return args[1].equals("query") ? policyRow(mode.get()) : "Updated 1 row";
        });
        policy.apply();
        assertEquals(Boolean.TRUE, policy.unrestricted());
        assertEquals(java.util.List.of("query", "update", "query", "call", "query"), commands);
        assertEquals(0, provider.inserts + provider.updates + provider.calls);
    }

    @Test public void commandInsertRequiresAnExplicitEmptyResult() {
        var provider = new Provider();
        provider.unavailable = true;
        var resolver = register(provider);
        String valid = policyRow("noRestrict");
        for (String result : new String[]{null, "", "Error while accessing provider", "Exception: denied",
                policyRow("null"), policyRow(""), valid + "\n" + valid, valid.replace(WATCH, "different"),
                valid.replace("userId=10", "userId=0")}) {
            var policy = new PowerKeeperPolicy(resolver, 10, WATCH, args -> {
                assertEquals("query", args[1]);
                return result;
            });
            policy.apply();
            assertNull(policy.unrestricted());
        }
        var commands = new java.util.ArrayList<String>();
        var policy = new PowerKeeperPolicy(resolver, 10, WATCH, args -> {
            commands.add(args[1]);
            return commands.size() == 1 ? "No result found." : valid;
        });
        policy.apply();
        assertEquals(java.util.List.of("query", "insert", "query"), commands);
    }

    @Test public void ambiguousProviderResultsDoNotSwitchToCommands() {
        var provider = new Provider();
        provider.duplicate = true;
        var policy = new PowerKeeperPolicy(register(provider), 10, WATCH, args -> { throw new AssertionError(); });
        policy.apply();
        assertNull(policy.unrestricted());
    }
}
