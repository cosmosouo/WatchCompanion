package io.github.watchsync;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class AlarmIdentityTest {
    @Test public void replacementRowCanNeverReuseTheOldWatchId() {
        var storage = preferences();
        var original = new AlarmIdentity(storage);
        int id = original.getOrCreate(17, "first");
        assertEquals(id, new AlarmIdentity(storage).getOrCreate(17, "first"));
        original.invalidate(17);
        int replacement = original.getOrCreate(17, "first");
        assertNotEquals(id, replacement);
        assertEquals(-1, new AlarmIdentity(storage).phoneId(id));
        assertEquals(17, new AlarmIdentity(storage).phoneId(replacement));
        assertEquals(-1, original.phoneId(AlarmMapping.watchId(17)));
    }

    @Test public void phoneEditRetiresPreviouslyPublishedIdEvenWhenAnEditIsReverted() {
        var storage = preferences();
        var alarms = new AlarmIdentity(storage);
        int first = alarms.getOrCreate(17, "06:30");
        assertFalse(alarms.matches(first, "07:30"));
        int edited = alarms.getOrCreate(17, "07:30");
        assertTrue(alarms.matches(edited, "07:30"));
        int reverted = new AlarmIdentity(storage).getOrCreate(17, "06:30");
        assertNotEquals(first, reverted);
        assertFalse(alarms.matches(first, "06:30"));
        assertFalse(alarms.matches(edited, "07:30"));
        assertEquals(17, alarms.phoneId(reverted));
    }

    @Test public void verifiedWatchEditKeepsIdButCannotChangeAReplacementRow() {
        var storage = preferences();
        var alarms = new AlarmIdentity(storage);
        int watchId = alarms.getOrCreate(4, "on");
        assertTrue(alarms.acceptWatchEdit(watchId, "off"));
        assertEquals(watchId, new AlarmIdentity(storage).getOrCreate(4, "off"));
        assertFalse(alarms.matches(watchId, "on"));
        alarms.invalidate(4);
        int replacement = alarms.getOrCreate(4, "new");
        assertFalse(alarms.acceptWatchEdit(watchId, "edited"));
        assertTrue(alarms.matches(replacement, "new"));
    }

    @Test public void recoveryIsConfinedToPreviouslyAllocatedAlarmIds() {
        var alarms = new AlarmIdentity(preferences());
        int first = alarms.getOrCreate(3, "old");
        int current = alarms.getOrCreate(3, "new");
        int next = alarms.nextId();
        Set<Integer> pending = new HashSet<>();
        assertEquals(-1, AlarmIdentity.recoverRetired(-1, -1, Set.of(), pending));
        assertTrue(pending.isEmpty());
        int checkpoint = AlarmIdentity.recoverRetired(-1, next, Set.of(current), pending);
        assertEquals(next, checkpoint);
        assertEquals(Set.of(first), pending);
        assertEquals(next, AlarmIdentity.recoverRetired(checkpoint, next, Set.of(current), pending));
        assertEquals(Set.of(first), pending);
        pending.clear();
        AlarmIdentity.recoverRetired(checkpoint, next, Set.of(current), pending);
        assertTrue(pending.isEmpty());
        assertTrue(AlarmIdentity.issued(first, next));
        assertFalse(AlarmIdentity.issued(next, next));
        assertFalse(AlarmIdentity.issued(WearBridge.WAKE_ID, next));
        assertFalse(AlarmIdentity.issued(3, next));
        assertFalse(AlarmIdentity.issued(first, -1));
        assertFalse(AlarmIdentity.issued(first, Integer.MAX_VALUE));
    }

    @Test public void recoveryWaitsForPendingRemovalsAndResumesWithoutSkipping() {
        var alarms = new AlarmIdentity(preferences());
        int first = alarms.nextId();
        for (int index = 0; index < 40; index++) alarms.getOrCreate(index, "old");
        Set<Integer> pending = new HashSet<>();
        int checkpoint = AlarmIdentity.recoverRetired(-1, alarms.nextId(), Set.of(), pending);
        assertEquals(first + 16, checkpoint);
        assertEquals(checkpoint, AlarmIdentity.recoverRetired(checkpoint, alarms.nextId(), Set.of(), pending));
        assertEquals(16, pending.size());
        pending.remove(first);
        assertEquals(checkpoint + 1, AlarmIdentity.recoverRetired(checkpoint, alarms.nextId(), Set.of(), pending));
        assertTrue(pending.contains(checkpoint));
        assertFalse(pending.contains(first));
        assertEquals(16, pending.size());
    }

    private static SharedPreferences preferences() {
        Map<String, Object> stored = new HashMap<>();
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
            new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getInt", "getString" -> stored.getOrDefault((String) args[0], args[1]);
                case "edit" -> Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class}, (editor, edit, values) -> switch (edit.getName()) {
                        case "putInt", "putString" -> { stored.put((String) values[0], values[1]); yield editor; }
                        case "remove" -> { stored.remove((String) values[0]); yield editor; }
                        case "commit" -> true;
                        default -> throw new UnsupportedOperationException(edit.getName());
                    });
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
