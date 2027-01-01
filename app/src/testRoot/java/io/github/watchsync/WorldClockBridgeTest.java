package io.github.watchsync;

import android.database.MatrixCursor;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 35)
public class WorldClockBridgeTest {
    @Test public void preservesSourceOrderAndOnlySendsDistinctMappedCities() throws Exception {
        try (var rows = new MatrixCursor(new String[]{"cityid_new"})) {
            for (String id : new String[]{"C129", "C99999", "C1", "C255", "C1", null}) {
                rows.addRow(new Object[]{id});
            }
            var cities = WorldClockBridge.collect(rows);
            assertEquals("[193,147]", cities.toString());
            assertEquals("193#1000,147#1001,", WorldClockBridge.encode(cities.toString(), 1000));
        }
    }

    @Test public void retriesLatestListAfterDisconnectAndFailedWriteWithoutDuplicatingIt() throws Exception {
        var delivery = new WorldClockBridge.Delivery();
        var sent = new ArrayList<String>();
        var watch = Set.of("one");
        assertFalse(delivery.publish("[1]", null, sent::add));
        assertFalse(delivery.publish("[2]", Set.of(), sent::add));
        assertThrows(IOException.class, () -> delivery.publish("[2]", watch, raw -> { throw new IOException(); }));
        assertTrue(delivery.publish("[2]", watch, sent::add));
        assertFalse(delivery.publish("[2]", watch, sent::add));
        assertFalse(delivery.publish("[]", watch, sent::add));
        assertTrue(delivery.publish("[2]", watch, sent::add));
        assertEquals(List.of("[2]", "[2]"), sent);
    }

    @Test public void newWatchNeedsItsOwnSuccessfulSubmissionEvenWithTheSameCities() throws Exception {
        var delivery = new WorldClockBridge.Delivery();
        var sent = new ArrayList<String>();
        assertTrue(delivery.publish("[1]", Set.of("one"), sent::add));
        assertFalse(delivery.publish("[1]", Set.of(), sent::add));
        assertFalse(delivery.publish("[1]", Set.of("one"), sent::add));
        assertThrows(IOException.class, () -> delivery.publish("[1]", Set.of("two"), raw -> { throw new IOException(); }));
        assertTrue(delivery.submittedTo(Set.of("one")));
        assertFalse(delivery.submittedTo(Set.of("one", "two")));
        assertTrue(delivery.publish("[1]", Set.of("two"), sent::add));
        assertFalse(delivery.publish("[1]", Set.of("one", "two"), sent::add));
        assertTrue(delivery.publish("[2]", Set.of("two"), sent::add));
        assertTrue(delivery.publish("[2]", Set.of("one"), sent::add));
        assertEquals(List.of("[1]", "[1]", "[2]", "[2]"), sent);
    }

    @Test public void revertingCitiesOfflineSubmitsOnceWhenTheWatchReturns() throws Exception {
        var delivery = new WorldClockBridge.Delivery();
        var sent = new ArrayList<String>();
        var watch = Set.of("one");
        assertTrue(delivery.publish("[1]", watch, sent::add));
        assertFalse(delivery.publish("[2]", null, sent::add));
        assertFalse(delivery.submittedTo(watch));
        assertFalse(delivery.publish("[1]", Set.of(), sent::add));
        assertFalse(delivery.submittedTo(Set.of()));
        assertTrue(delivery.publish("[1]", watch, sent::add));
        assertFalse(delivery.publish("[1]", watch, sent::add));
        assertTrue(delivery.submittedTo(watch));
        assertEquals(List.of("[1]", "[1]"), sent);
    }
}
