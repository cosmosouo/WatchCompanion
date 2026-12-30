package io.github.watchsync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;
import java.util.function.Predicate;
import org.junit.Test;

public class Watch7MediaRoutesTest {
    private static final long WATCH7_VERSION = 126121551L;

    @Test public void usesOrdinaryRoutesWhenOnlyNearbyDevicesIsGranted() {
        Predicate<String> nearbyDevices = permission -> !"android.permission.BLUETOOTH_PRIVILEGED".equals(permission);
        assertTrue(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH7, WATCH7_VERSION, 36, nearbyDevices));
        assertTrue(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH7, WATCH7_VERSION, 37, nearbyDevices));
        assertFalse(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH7, WATCH7_VERSION, 37, permission -> true));
    }

    @Test public void skipsOtherPluginsVersionsAndOlderPlatformsBeforeCheckingPermission() {
        Predicate<String> unexpected = permission -> { throw new AssertionError(permission); };
        assertFalse(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH6, WATCH7_VERSION, 37, unexpected));
        assertFalse(Watch7MediaRoutes.needsFallback(WatchPlugins.UNIFIED, WATCH7_VERSION, 37, unexpected));
        assertFalse(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH7, WATCH7_VERSION + 1, 37, unexpected));
        assertFalse(Watch7MediaRoutes.needsFallback(WatchPlugins.WATCH7, WATCH7_VERSION, 35, unexpected));
    }

    @Test public void matchesOnlyTheNullableInstanceLookup() throws Exception {
        class Provider {
            private String identityAddressOrNull(BluetoothDevice device) { return null; }
            private String identityAddressOrNull(String address) { return address; }
        }
        assertEquals(Provider.class.getDeclaredMethod("identityAddressOrNull", BluetoothDevice.class),
            Watch7MediaRoutes.identityLookup(Provider.class));
    }

    @Test public void rejectsMissingOrIncompatibleLookups() {
        class DifferentResult {
            private boolean identityAddressOrNull(BluetoothDevice device) { return false; }
        }
        class StaticLookup {
            private static String identityAddressOrNull(BluetoothDevice device) { return null; }
        }
        assertThrows(NoSuchMethodException.class, () -> Watch7MediaRoutes.identityLookup(Object.class));
        assertThrows(NoSuchMethodException.class, () -> Watch7MediaRoutes.identityLookup(DifferentResult.class));
        assertThrows(NoSuchMethodException.class, () -> Watch7MediaRoutes.identityLookup(StaticLookup.class));
    }
}
