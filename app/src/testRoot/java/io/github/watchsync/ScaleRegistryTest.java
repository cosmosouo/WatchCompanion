package io.github.watchsync;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScaleRegistryTest {
    private static final String WHITE = "yunmai.scales.ms106";
    private record Device(String getModel, boolean isOwner, Object getStatus, Object getDid) {}
    private record Entry(String getModel, int getStatus, String getDid) {}
    private record Model(Device getDevice) {
        public boolean isOwner() { return getDevice.isOwner(); }
        public String getDid() { return getDevice.getDid().toString(); }
    }
    private record Info(String getDid, String getModel, Device device, boolean isOwner) {}
    private record EcoModel(String getDid, Info getDeviceInfo) {}
    private record EcoClient(String getDid, Info getDeviceInfo, int getDeviceStatus) {}
    private record PluginModel(String getDid, Device getDevice, int getDeviceStatus, boolean isOwner) {}
    private record PluginManager(PluginModel model) {
        public List<?> getDeviceList() { return List.of(); }
        public List<?> getDeviceModels() { return List.of(model); }
        public PluginModel getDeviceModel(String did) { return model.getDid().equals(did) ? model : null; }
    }
    private record EcoModelWithoutId(Info getDeviceInfo) {}
    private record Registry(List<?> getDeviceList, List<?> getDeviceModels, Info info) {
        public Info getDeviceInfoInAll(String did) { return info; }
    }
    private record Manager(List<Entry> getDeviceList, Device detail) {
        public Model getDeviceModel(String did) {
            assertEquals("registered", did);
            return detail == null ? null : new Model(detail);
        }
    }

    private static ScaleRegistry rn(Device device) {
        return ScaleRegistry.readS200(new Manager(List.of(new Entry("native.scale", 1, "unrelated"),
                new Entry(WHITE, 1, "registered")), device));
    }

    @Test public void disconnectedPluginScaleUsesBindingStatusAndStillRequiresBothOwnerChecks() {
        var owned = new Device(WHITE, true, -1, "registered");
        var visible = Map.of("registered", WHITE);
        for (int status : List.of(1, 2, 3)) {
            var manager = new PluginManager(new PluginModel("registered", owned, status, true));
            var result = ScaleRegistry.readS200(manager);
            assertEquals(Set.of("registered"), result.weightOnly());
            assertEquals(result, ScaleRegistry.scan(manager, null, visible).registry());
        }
        var active = new Device(WHITE, true, 1, "registered");
        for (int status : List.of(-1, 0)) {
            var manager = new PluginManager(new PluginModel("registered", active, status, true));
            assertEquals("scale_inactive", ScaleRegistry.readS200(manager).issue());
        }
        var shared = new Device(WHITE, false, -1, "registered");
        for (var rejected : List.of(new PluginModel("registered", shared, 1, true),
                new PluginModel("registered", owned, 1, false))) {
            assertEquals("scale_not_owner", ScaleRegistry.readS200(new PluginManager(rejected)).issue());
        }
    }

    @Test public void ecoClientUsesModelBindingAndVerifiesNestedDeviceOwner() {
        for (boolean owner : List.of(true, false)) {
            var device = new Device(WHITE, owner, -1, "registered");
            var info = new Info("registered", WHITE, device, true);
            var registry = new Registry(List.of(), List.of(new EcoClient("registered", info, 1)), null);
            var result = ScaleRegistry.scan(registry, name -> false, Map.of()).registry();
            if (owner) assertEquals(Set.of("registered"), result.weightOnly());
            else assertEquals("scale_not_owner", result.issue());
        }
    }

    @Test public void currentModelsCanRecoverAnEmptyListAndConflictingBindingsStillWin() {
        var owned = new Device(WHITE, true, 1, "scale-id");
        var shared = new Device(WHITE, false, 1, "scale-id");
        var info = new Info("scale-id", WHITE, owned, true);
        var eco = new Registry(List.of(), List.of(new EcoModel("scale-id", info)), null);
        var scan = ScaleRegistry.scan(eco, name -> false, Map.of());
        assertEquals(Set.of("scale-id"), scan.registry().weightOnly());
        assertEquals(0, scan.listed());
        assertEquals(1, scan.models());
        assertFalse(scan.summary().contains("scale-id"));
        var rn = new Registry(List.of(), List.of(new Model(owned)), null);
        assertEquals(scan.registry(), ScaleRegistry.scan(rn, null, Map.of()).registry());
        var conflict = new Registry(List.of(shared), eco.getDeviceModels(), null);
        assertEquals("scale_not_owner", ScaleRegistry.scan(conflict, name -> false, Map.of()).registry().issue());
        var stale = new Registry(List.of(), List.of(new EcoModel("different", info)), null);
        assertNull(ScaleRegistry.scan(stale, name -> false, Map.of()).registry().fingerprint());
    }

    @Test public void ecoModelsWithoutDidUseVerifiedDeviceInfoIdentifier() {
        var device = new Device(WHITE, true, 1, "scale-id");
        var info = new Info("scale-id", WHITE, device, true);
        var registry = new Registry(List.of(), List.of(new EcoModelWithoutId(info)), null);
        assertEquals(Set.of("scale-id"), ScaleRegistry.scan(registry, name -> false, Map.of())
                .registry().weightOnly());
    }

    @Test public void devicePageProvidesHintsOnlyAndNeverAuthorizesByDisplayName() {
        var device = new Device(WHITE, true, 1, "scale-id");
        var visible = ScaleRegistry.visibleS200(List.of(device, new Object(),
                new Device("米家体重秤 S200 白色", true, 1, "renamed"), new Device(WHITE, true, 1, "did-add-new")));
        assertEquals(Map.of("scale-id", WHITE), visible);
        var manager = new Registry(List.of(), List.of(), null);
        assertNull(ScaleRegistry.scan(manager, name -> false, visible).registry().fingerprint());
        var info = new Info("scale-id", WHITE, device, true);
        var verified = new Registry(List.of(), List.of(), info);
        var result = ScaleRegistry.scan(verified, name -> false, visible).registry();
        assertEquals(Set.of("scale-id"), result.weightOnly());
        assertEquals(result.devices(), result.weightOnly());
        assertNull(ScaleRegistry.scan(verified, name -> false, Map.of()).registry().fingerprint());
        for (var invalid : List.of(new Info("different", WHITE, device, true),
                new Info("scale-id", WHITE, device, false), new Info("scale-id", "other", device, true),
                new Info("scale-id", WHITE, new Device(WHITE, false, 1, "scale-id"), true),
                new Info("scale-id", WHITE, new Device(WHITE, true, 0, "scale-id"), true))) {
            var rejected = new Registry(List.of(), List.of(), invalid);
            assertNull(ScaleRegistry.scan(rejected, name -> false, visible).registry().fingerprint());
        }
        assertEquals("scale_model_unknown", read(new Device("other.scales.ms106", true, 1, "id")).issue());
    }

    @Test public void resolvesRnBindingOnlyThroughMatchingOwnedDeviceModel() {
        var rn = rn(new Device(WHITE, true, 1, "registered"));
        assertEquals(Set.of("registered"), rn.weightOnly());
        assertEquals(rn, read().withS200(rn));
        assertEquals(rn, ScaleRegistry.UNAVAILABLE.withS200(rn));
        assertEquals("scale_not_owner", read().withS200(rn(new Device(WHITE, false, 1, "registered"))).issue());
        assertEquals("scale_inactive", rn(new Device(WHITE, true, 0, "registered")).issue());
        assertSame(ScaleRegistry.UNAVAILABLE, rn(null));
        assertSame(ScaleRegistry.UNAVAILABLE, rn(new Device(WHITE, true, 1, "stale")));
        assertSame(ScaleRegistry.UNAVAILABLE, rn(new Device("native.scale", true, 1, "registered")));
        var inactive = new Manager(List.of(new Entry(WHITE, 0, "registered")), new Device(WHITE, true, 1, "registered"));
        assertEquals("scale_inactive", ScaleRegistry.readS200(inactive).issue());
    }

    @Test public void mergedRegistryNeverUpgradesAnS200ToCompositionOrLosesAnEcoScale() {
        var eco = read(new Device("native.scale", true, 1, "registered"), new Device("native.scale", true, 1, "other"));
        var rn = rn(new Device(WHITE, true, 1, "registered"));
        var merged = eco.withS200(rn);
        assertEquals(eco.devices(), merged.devices());
        assertEquals(rn.devices(), merged.weightOnly());
        assertNotEquals(eco.fingerprint(), merged.fingerprint());
        assertEquals(merged.fingerprint(), merged.withS200(rn).fingerprint());
        assertEquals(eco, eco.withS200(ScaleRegistry.UNAVAILABLE));
        assertNull(read().fingerprint());
    }

    @Test public void conflictingOwnershipOrBindingCannotBeOverriddenByTheOtherList() {
        var owned = new Device(WHITE, true, 1, "registered");
        var shared = new Device(WHITE, false, 1, "registered");
        var stale = new Device(WHITE, true, 0, "registered");
        assertEquals("scale_not_owner", read(shared).withS200(rn(owned)).issue());
        assertEquals("scale_not_owner", read(owned).withS200(rn(shared)).issue());
        assertEquals("scale_inactive", read(owned).withS200(rn(stale)).issue());
        assertNull(read(shared, owned).fingerprint());
        var other = read(owned, new Device("native.scale", true, 1, "other")).withS200(rn(shared));
        assertEquals(Set.of("other"), other.devices());
        assertTrue(other.weightOnly().isEmpty());
    }

    private static ScaleRegistry read(Object... devices) {
        return ScaleRegistry.read(List.of(devices), model -> "native.scale".equals(model));
    }

    @Test public void whiteS200DoesNotRequireNativeBodyCompositionSupport() {
        var result = ScaleRegistry.read(List.of(new Device(WHITE, true, 1, "1234")),
                model -> { throw new NoSuchMethodException(); });
        assertEquals(Set.of("1234"), result.devices());
        assertEquals(result.devices(), result.weightOnly());
        assertNull(result.issue());
    }

    @Test public void recognizesOnlyKnownS200VariantsAndStillUsesNativeClassifier() {
        var result = read(new Object(), new Device("other.scales.ms106", true, 1, "unknown"),
                new Device("米家体重秤 S200 白色", true, 1, "renamed"),
                new Device("xiaomi.scales.ms112", true, 1L, 1234L),
                new Device(" XIAOMI.SCALES.MS111 ", true, "1", "global"),
                new Device("native.scale", true, 1, "scale"));
        assertEquals(Set.of("1234", "global", "scale"), result.devices());
        assertEquals(Set.of("1234", "global"), result.weightOnly());
        assertNull(result.issue());
    }

    @Test public void knownModelNeverOverridesOwnershipStatusOrIdentifierChecks() {
        assertEquals("scale_not_owner", read(new Device(WHITE, false, 1, "id")).issue());
        for (Object state : List.of(0, -1, 2, true, "active", 1.5)) {
            assertEquals("scale_inactive", read(new Device(WHITE, true, state, "id")).issue());
        }
        for (Object id : List.of(" ", "null", -1, 0, HealthSamples.XIAOMI_SOURCE, "xiaomiwear_app_manually")) {
            var result = read(new Device(WHITE, true, 1, id));
            assertEquals("scale_invalid_id", result.issue());
            assertTrue(result.devices().isEmpty());
        }
        assertEquals("registry_unavailable", read(new Object()).issue());
        assertEquals("scale_missing", read().issue());
    }
}
