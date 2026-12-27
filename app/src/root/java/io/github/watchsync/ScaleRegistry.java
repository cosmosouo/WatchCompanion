package io.github.watchsync;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

record ScaleRegistry(Set<String> devices, Set<String> weightOnly, String issue, Set<String> excluded) {
    private static final Class<?>[] NONE = {};
    private static final Set<String> S200 = Set.of("yunmai.scales.ms106", "xiaomi.scales.ms112",
            "xiaomi.scales.ms111", "xiaomi.scales.ms113", "xiaomi.scales.ms114");
    static final ScaleRegistry UNAVAILABLE = new ScaleRegistry(Set.of(), Set.of(), "registry_unavailable", Set.of());

    interface Classifier {
        boolean isScale(String model) throws ReflectiveOperationException;
    }

    record Scan(ScaleRegistry registry, int listed, int models) {
        String summary() {
            String state = registry.issue == null ? "allowed=" + registry.devices.size()
                    + ", weightOnly=" + registry.weightOnly.size() : registry.issue;
            return state + ", listed=" + listed + ", models=" + models;
        }
    }

    private record Binding(Object device, boolean owner, boolean active) {}

    private static Binding binding(Object model, Object info, String sid, String expected, boolean rn)
            throws ReflectiveOperationException {
        if (info == null || sid == null) return null;
        Object device = rn ? Reflect.invoke(info, "getDevice", NONE) : Reflect.get(info, "device");
        if (device == null || !(Reflect.invoke(device, "getModel", NONE) instanceof String name)
                || !isS200(name) || expected != null && !expected.equals(name)
                || !sid.equals(identifier(device)) || !rn && !matches(info, sid, name)) return null;
        boolean owner = Boolean.TRUE.equals(Reflect.invoke(info, "isOwner", NONE));
        return new Binding(device, owner, bound(model, device));
    }

    private static boolean bound(Object model, Object device) throws ReflectiveOperationException {
        try {
            Object status = Reflect.invoke(model, "getDeviceStatus", NONE);
            return status instanceof Number code && code.intValue() >= 1;
        } catch (NoSuchMethodException legacy) {
            return active(device);
        }
    }

    private static boolean isS200(String model) {
        return S200.contains(model.strip().toLowerCase(Locale.ROOT));
    }

    private static String identifier(Object device) throws ReflectiveOperationException {
        Object did = Reflect.invoke(device, "getDid", NONE);
        String sid = did instanceof String || did instanceof Long || did instanceof Integer ? did.toString() : null;
        if (sid == null || sid.isBlank() || sid.length() > 128 || !sid.equals(sid.strip())
                || sid.matches("0+|-[0-9]+") || sid.equalsIgnoreCase("null")
                || sid.equals("did-add-new") || sid.equals("did-1") || sid.equals("watchsync:galaxy_watch")
                || sid.equals(HealthSamples.XIAOMI_SOURCE) || sid.equals("xiaomiwear_app_manually")) return null;
        return sid;
    }

    private static boolean active(Object device) throws ReflectiveOperationException {
        Object status = Reflect.invoke(device, "getStatus", NONE);
        return "1".equals(status) || status instanceof Number code && code.doubleValue() == 1;
    }

    static ScaleRegistry read(List<?> entries, Classifier classifier) {
        return read(entries, classifier, null);
    }

    static ScaleRegistry readS200(Object manager) {
        return scan(manager, null, Map.of()).registry();
    }

    static Map<String, String> visibleS200(List<?> items) {
        Map<String, String> visible = new LinkedHashMap<>();
        for (Object item : items) {
            if (visible.size() == 32) break;
            if (item == null) continue;
            try {
                Object model = Reflect.invoke(item, "getModel", NONE);
                if (!(model instanceof String name) || !isS200(name)) continue;
                String sid = identifier(item);
                if (sid != null) visible.put(sid, name);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
        }
        return Map.copyOf(visible);
    }

    private static List<?> list(Object manager, String method) {
        try {
            if (manager != null && Reflect.invoke(manager, method, NONE) instanceof List<?> items) return new ArrayList<>(items);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
        return null;
    }

    static Scan scan(Object manager, Classifier classifier, Map<String, String> visible) {
        boolean rn = classifier == null;
        List<?> listed = list(manager, "getDeviceList");
        List<?> models = list(manager, "getDeviceModels");
        ScaleRegistry result = listed == null ? UNAVAILABLE : read(listed, rn ? name -> false : classifier, rn ? manager : null);
        var candidates = new ArrayList<Binding>();
        boolean unreadable = false;
        if (models != null) for (Object model : models) {
            if (model == null) continue;
            try {
                Object info = rn ? model : Reflect.invoke(model, "getDeviceInfo", NONE);
                if (info == null) continue;
                String sid;
                try {
                    sid = identifier(model);
                } catch (NoSuchMethodException missingModelId) {
                    sid = identifier(info);
                }
                Binding bound = binding(model, info, sid, null, rn);
                if (bound != null) candidates.add(bound);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
                unreadable = true;
            }
        }
        if (manager != null) for (var hint : visible.entrySet()) {
            try {
                String sid = hint.getKey();
                Object info = Reflect.invoke(manager, rn ? "getDeviceModel" : "getDeviceInfoInAll", new Class<?>[]{String.class}, sid);
                Binding bound = binding(info, info, sid, hint.getValue(), rn);
                if (bound == null) unreadable = true;
                else candidates.add(bound);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
                unreadable = true;
            }
        }
        if (!candidates.isEmpty()) result = result.withS200(read(candidates, name -> false));
        if (unreadable && "scale_missing".equals(result.issue)) result = UNAVAILABLE;
        return new Scan(result, listed == null ? -1 : listed.size(), models == null ? -1 : models.size());
    }

    private static boolean matches(Object device, String sid, String model) throws ReflectiveOperationException {
        return device != null && sid.equals(identifier(device)) && model.equals(Reflect.invoke(device, "getModel", NONE));
    }

    private static ScaleRegistry read(List<?> entries, Classifier classifier, Object rnManager) {
        var allowed = new LinkedHashSet<String>();
        var weightOnly = new HashSet<String>();
        var excluded = new HashSet<String>();
        boolean unavailable = false, notOwner = false, inactive = false, invalidId = false, unknown = false;
        for (Object device : entries) {
            if (device == null) continue;
            try {
                Binding binding = device instanceof Binding entry ? entry : null;
                if (binding != null) device = binding.device();
                Object model = Reflect.invoke(device, "getModel", NONE);
                if (!(model instanceof String name) || name.isBlank()) continue;
                boolean s200 = isS200(name);
                if (!s200 && !classifier.isScale(name)) {
                    if (name.toLowerCase(Locale.ROOT).contains(".scales.")) unknown = true;
                    continue;
                }
                String sid = identifier(device);
                if (sid == null) {
                    invalidId = true;
                    continue;
                }
                if (rnManager != null) {
                    if (!active(device)) {
                        excluded.add(sid);
                        inactive = true;
                        continue;
                    }
                    Object wrapper = Reflect.invoke(rnManager, "getDeviceModel", new Class<?>[]{String.class}, sid);
                    Object bound = wrapper == null ? null : Reflect.invoke(wrapper, "getDevice", NONE);
                    if (!matches(bound, sid, name)) {
                        unavailable = true;
                        continue;
                    }
                    if (!Boolean.TRUE.equals(Reflect.invoke(wrapper, "isOwner", NONE))) {
                        excluded.add(sid);
                        notOwner = true;
                        continue;
                    }
                    device = bound;
                }
                if (binding != null && !binding.owner() || !Boolean.TRUE.equals(Reflect.invoke(device, "isOwner", NONE))) {
                    excluded.add(sid);
                    notOwner = true;
                    continue;
                }
                if (!(binding != null ? binding.active() : active(device))) {
                    excluded.add(sid);
                    inactive = true;
                    continue;
                }
                if (allowed.size() < 32) allowed.add(sid);
                if (s200) weightOnly.add(sid);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
                unavailable = true;
            }
        }
        allowed.removeAll(excluded);
        weightOnly.retainAll(allowed);
        String issue = null;
        if (allowed.isEmpty()) {
            if (invalidId) issue = "scale_invalid_id";
            else if (inactive) issue = "scale_inactive";
            else if (notOwner) issue = "scale_not_owner";
            else if (unknown) issue = "scale_model_unknown";
            else if (unavailable) return UNAVAILABLE;
            else issue = "scale_missing";
        }
        return new ScaleRegistry(Set.copyOf(allowed), Set.copyOf(weightOnly), issue, Set.copyOf(excluded));
    }

    ScaleRegistry withS200(ScaleRegistry extra) {
        if (extra.devices.isEmpty() && extra.excluded.isEmpty()) {
            if (devices.isEmpty() && "scale_missing".equals(issue)) return extra;
            return this;
        }
        var blocked = new HashSet<>(excluded);
        blocked.addAll(extra.excluded);
        var all = new LinkedHashSet<>(devices);
        all.removeAll(blocked);
        var limited = new HashSet<>(weightOnly);
        limited.removeAll(blocked);
        for (String sid : extra.weightOnly) {
            if (!blocked.contains(sid) && (all.size() < 32 || all.contains(sid))) {
                all.add(sid);
                limited.add(sid);
            }
        }
        String reason = all.isEmpty() ? (extra.excluded.isEmpty() ? issue : extra.issue) : null;
        if (all.isEmpty() && reason == null) return UNAVAILABLE;
        return new ScaleRegistry(Set.copyOf(all), Set.copyOf(limited), reason, Set.copyOf(blocked));
    }

    String fingerprint() {
        if (devices.isEmpty()) return null;
        return HealthSession.fingerprint("xiaomi-bound-scales", devices.stream().sorted()
                .map(sid -> (weightOnly.contains(sid) ? "weight:" : "scale:") + sid).toArray(String[]::new));
    }
}
