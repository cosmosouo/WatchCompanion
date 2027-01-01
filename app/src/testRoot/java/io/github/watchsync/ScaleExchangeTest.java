package io.github.watchsync;

import android.os.Bundle;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowSystemClock;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class ScaleExchangeTest {
    private static final String XIAOMI = "1".repeat(64);
    private static final String SAMSUNG = "2".repeat(64);
    private static final String REGISTRY = "3".repeat(64);
    private ScaleExchange exchange;

    @Before public void enable() {
        var preferences = RuntimeEnvironment.getApplication().getSharedPreferences("scale-test", 0);
        exchange = new ScaleExchange(preferences, () -> {}, () -> {});
        assertTrue(exchange.configure(ScaleExchange.WEIGHT, true, false));
    }

    private String status() {
        return exchange.status().getString("status");
    }

    @Test public void legacyWeightOnlyExportIncludesCompositionUntilDisabled() {
        var preferences = RuntimeEnvironment.getApplication().getSharedPreferences("scale-test", 0);
        exchange = new ScaleExchange(preferences, () -> {}, () -> {});
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        exchange.updateSession(false, SAMSUNG, null, false);
        Bundle batch = exchange.sourceOptions(XIAOMI, REGISTRY);
        assertEquals(ScaleExchange.WEIGHT | ScaleExchange.COMPOSITION, batch.getInt("mask"));
        batch.putString("registry", REGISTRY);
        batch.putString("session", XIAOMI);
        var sample = ScaleSample.create("test", System.currentTimeMillis() / 1000, 0, 70, 20, 14, 30);
        batch.putParcelableArrayList("page", new ArrayList<>(List.of(ScaleExchange.encode(sample))));
        exchange.offer(batch);
        Bundle packet = exchange.pending(SAMSUNG);
        packet.putString("session", SAMSUNG);
        assertEquals(sample, ScaleExchange.decode(packet));
        assertTrue(exchange.valid(packet));
        assertTrue(exchange.configure(0, false, true));
        assertFalse(exchange.valid(packet));
        assertTrue(exchange.pending(SAMSUNG).isEmpty());
        assertEquals(0, new ScaleExchange(preferences, () -> {}, () -> {}).mask());
    }

    @Test public void recognizesS200OnlyForVerifiedSessionsAndDropsOldWarnings() {
        exchange.updateSession(false, SAMSUNG, null, false);
        for (String reason : List.of("scale_inactive", "scale_not_owner", "scale_invalid_id", "scale_model_unknown")) {
            exchange.updateSession(true, XIAOMI, null, false, reason, true);
            assertEquals(reason, status());
            assertFalse(exchange.status().getBoolean("s200"));
            assertTrue(exchange.sourceOptions(XIAOMI, REGISTRY).isEmpty());
        }
        exchange.updateSession(true, XIAOMI, null, false, "ignored external value", true);
        assertEquals("scale_missing", status());
        exchange.updateSession(true, XIAOMI, REGISTRY, false, "scale_read_error", true);
        assertEquals("scale_read_error", status());
        exchange.updateSession(true, XIAOMI, REGISTRY, false, null, true);
        assertEquals("waiting", status());
        assertTrue(exchange.status().getBoolean("s200"));
        ShadowSystemClock.advanceBy(Duration.ofMillis(HealthSession.LEASE));
        assertFalse(exchange.status().getBoolean("s200"));
    }

    @Test public void verifiedReceiptAfterRestartIsNotWaitingOrANewWrite() {
        exchange.updateSession(true, XIAOMI, REGISTRY, false, null, true);
        exchange.updateSession(false, SAMSUNG, null, false);
        long now = System.currentTimeMillis() / 1000;
        var sample = ScaleSample.create("test", now, 0, 70, 0, 0, 0);
        Bundle batch = exchange.sourceOptions(XIAOMI, REGISTRY);
        batch.putString("registry", REGISTRY);
        batch.putString("session", XIAOMI);
        batch.putParcelableArrayList("page", new ArrayList<>(List.of(ScaleExchange.encode(sample))));
        exchange.offer(batch);
        Bundle packet = exchange.pending(SAMSUNG);
        packet.putString("session", SAMSUNG);
        packet.putString("result", "inserted");
        exchange.acknowledge(packet);
        assertEquals("written", status());
        assertEquals(1, exchange.status().getInt("added"));

        var preferences = RuntimeEnvironment.getApplication().getSharedPreferences("scale-test", 0);
        exchange = new ScaleExchange(preferences, () -> {}, () -> {});
        exchange.updateSession(true, XIAOMI, REGISTRY, false, null, true);
        exchange.updateSession(false, SAMSUNG, null, false);
        assertEquals("waiting", status());
        batch.putLong("generation", exchange.sourceOptions(XIAOMI, REGISTRY).getLong("generation"));
        exchange.offer(batch);
        assertEquals("previously_imported", status());
        assertEquals(0, exchange.status().getInt("added"));
        assertTrue(exchange.pending(SAMSUNG).isEmpty());

        var fresh = ScaleSample.create("second", now + 1, 0, 72, 0, 0, 0);
        batch.putParcelableArrayList("page", new ArrayList<>(List.of(ScaleExchange.encode(fresh), ScaleExchange.encode(sample))));
        exchange.offer(batch);
        assertEquals("pending", status());
        assertEquals(fresh.id(), exchange.pending(SAMSUNG).getString("id"));
        exchange.updateSession(false, "4".repeat(64), null, false);
        assertEquals("account_changed", status());
        assertTrue(exchange.pending(SAMSUNG).isEmpty());
    }

    @Test public void anEmptyDeviceListDoesNotIndicateLogoutOrAuthorizeExports() {
        exchange.updateSession(false, SAMSUNG, null, false);
        assertEquals("xiaomi_unavailable", status());
        exchange.updateSession(true, XIAOMI, null, false);
        assertEquals("scale_missing", status());
        assertTrue(exchange.sourceOptions(XIAOMI, null).isEmpty());
        exchange.updateSession(true, XIAOMI, null, true);
        assertEquals("registry_unavailable", status());
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        assertEquals("waiting", status());
        assertEquals(ScaleExchange.WEIGHT, exchange.sourceOptions(XIAOMI, REGISTRY).getInt("mask"));
    }

    @Test public void storeAndAccountAreIndependentAndStaleIssuesExpire() {
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        assertEquals("samsung_unavailable", status());
        exchange.updateSession(false, SAMSUNG, null, true);
        assertEquals("samsung_not_ready", status());
        assertTrue(exchange.sourceOptions(XIAOMI, REGISTRY).isEmpty());
        ShadowSystemClock.advanceBy(Duration.ofMillis(HealthSession.LEASE));
        assertEquals("account_unavailable", status());
        exchange.updateSession(false, SAMSUNG, null, false);
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        assertEquals("waiting", status());
    }

    @Test public void reapprovalRequiresFreshIdentitiesAndRegistryFromBothApps() {
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        exchange.updateSession(false, SAMSUNG, null, false);
        assertEquals("waiting", status());
        assertTrue(exchange.configure(0, false, true));
        assertTrue(exchange.configure(ScaleExchange.WEIGHT, true, false));
        assertEquals("account_unavailable", status());
        assertTrue(exchange.sourceOptions(XIAOMI, REGISTRY).isEmpty());
        String newOwner = "4".repeat(64);
        exchange.updateSession(true, newOwner, REGISTRY, false);
        assertEquals("samsung_unavailable", status());
        exchange.updateSession(false, SAMSUNG, null, false);
        assertEquals("waiting", status());
        assertTrue(exchange.sourceOptions(XIAOMI, REGISTRY).isEmpty());
        assertFalse(exchange.sourceOptions(newOwner, REGISTRY).isEmpty());
    }

    @Test public void unbindingRevokesPendingBatchAndAnotherAccountCannotReuseConsent() {
        exchange.updateSession(false, SAMSUNG, null, false);
        exchange.updateSession(true, XIAOMI, REGISTRY, false);
        Bundle batch = exchange.sourceOptions(XIAOMI, REGISTRY);
        batch.putString("registry", REGISTRY);
        batch.putString("session", XIAOMI);
        var sample = ScaleSample.create("test", System.currentTimeMillis() / 1000, 0, 70, 20, 14, 30);
        batch.putParcelableArrayList("page", new ArrayList<>(List.of(ScaleExchange.encode(sample))));
        exchange.offer(batch);
        Bundle packet = exchange.pending(SAMSUNG);
        packet.putString("session", SAMSUNG);
        assertTrue(exchange.valid(packet));
        assertFalse(packet.containsKey("fat"));
        exchange.updateSession(true, XIAOMI, null, false);
        assertFalse(exchange.valid(packet));
        exchange.updateSession(true, "4".repeat(64), REGISTRY, false);
        assertEquals("account_changed", status());
        assertTrue(exchange.sourceOptions("4".repeat(64), REGISTRY).isEmpty());
        assertTrue(exchange.pending(SAMSUNG).isEmpty());
    }
}
