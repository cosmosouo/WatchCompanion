package io.github.watchsync;

import android.os.Bundle;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ReminderCompletionTest {
    private enum Kind { TEXT }
    private record Line(String text, Kind contentsType) {}

    private static final class Reminder {
        int event = 4;
        int status = 2;
        int synced;
        int favorite;
        long modified = 310L;
        int group;
        int repeat;
        String rule;
        long completed = 300L;
        List<Line> lines = List.of(new Line("test", Kind.TEXT));

        int getEventType() { return event; }
        int getItemStatus() { return status; }
        int getSynced() { return synced; }
        long getModifiedTime() { return modified; }
        int getDeleted() { return 0; }
        int getGroupType() { return group; }
        int getRepeatType() { return repeat; }
        int getAllDay() { return 0; }
        String getRrule() { return rule; }
        List<?> getCardDataList() { return List.of(); }
        List<?> getAttachedFileList() { return List.of(); }
        List<?> getTextItemList() { return lines; }
        long getTimeAlarmRemindTime() { return 500L; }
        long getCreatedTime() { return 100L; }
        long getCompletedTime() { return completed; }
        String getSpaceId() { return "LOCAL_SPACE"; }
        int getFavorite() { return favorite; }
        int getItemColor() { return 0; }
    }

    private static Bundle linked() {
        Bundle row = new Bundle();
        row.putString("key", "test-key");
        row.putString("text", "test");
        row.putLong("created", 100L);
        row.putLong("modified", 200L);
        row.putLong("due", 450L);
        return row;
    }

    @Test public void newerOpenPhoneTaskRestoresOnlyItsOwnOldWatchCompletion() throws Exception {
        Reminder item = new Reminder();
        Bundle local = linked();
        local.putLong("modified", 400L);
        for (boolean synced : new boolean[]{false, true}) {
            item.synced = synced ? 1 : 0;
            var peer = new TodoPolicy.SyncStamp("test-key", 310L, false, synced);
            assertNull(ReminderBridge.watchRow(item, local));
            assertTrue(ReminderBridge.canUpdateWatchCopy(item, peer, local));
            assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, null));
        }
    }

    @Test public void neverRestoreOverConcurrentOrNewerWatchChanges() throws Exception {
        Reminder item = new Reminder();
        var peer = new TodoPolicy.SyncStamp("test-key", 310L, false, false);
        Bundle local = linked();
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putLong("modified", 310L);
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putLong("modified", 400L);
        item.modified = 311L;
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        item.modified = 310L;
        item.completed = 400L;
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        item.completed = 401L;
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
    }

    @Test public void restoreRequiresSamePlainTaskAndAnOpenPhoneRow() throws Exception {
        Reminder item = new Reminder();
        var peer = new TodoPolicy.SyncStamp("test-key", 310L, false, false);
        Bundle local = linked();
        local.putLong("modified", 400L);
        local.putString("key", "unrelated");
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putString("key", peer.key());
        item.favorite = 1;
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        item.favorite = 0;
        item.repeat = 1;
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        item.repeat = 0;
        local.putBoolean("complete", true);
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putBoolean("complete", false);
        local.putBoolean("deleted", true);
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putBoolean("deleted", false);
        local.putLong("created", 101L);
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        local.putLong("created", 100L);
        local.putString("text", "other");
        assertFalse(ReminderBridge.canUpdateWatchCopy(item, peer, local));
        item.event = 1;
        assertTrue(ReminderBridge.canUpdateWatchCopy(item, peer, null));
    }

    @Test public void watch7CompletionKeepsPhoneAlarmAndSupportsAcknowledgement() throws Exception {
        Bundle local = linked();
        Bundle incoming = ReminderBridge.watchRow(new Reminder(), local);
        assertTrue(incoming.getBoolean("completionOnly"));
        assertTrue(incoming.getBoolean("complete"));
        assertEquals(300L, incoming.getLong("completed"));
        assertEquals(450L, incoming.getLong("due"));
        local.putBoolean("complete", true);
        local.putLong("completed", 300L);
        local.putLong("modified", 301L);
        assertNotNull(ReminderBridge.watchRow(new Reminder(), local));
        local.putLong("completed", 280L);
        assertNull(ReminderBridge.watchRow(new Reminder(), local));
    }

    @Test public void noCreationOrOverwriteFromUnknownOrOutdatedEvent() throws Exception {
        Reminder item = new Reminder();
        assertNull(ReminderBridge.watchRow(item, null));
        Bundle newer = linked();
        newer.putLong("modified", 301L);
        assertNull(ReminderBridge.watchRow(item, newer));
        Bundle renamed = linked();
        renamed.putString("text", "edited");
        assertNull(ReminderBridge.watchRow(item, renamed));
        Bundle other = linked();
        other.putLong("created", 101L);
        assertNull(ReminderBridge.watchRow(item, other));
        item.completed = 0L;
        assertNull(ReminderBridge.watchRow(item, linked()));
        item.completed = System.currentTimeMillis() + 600_000;
        assertNull(ReminderBridge.watchRow(item, linked()));
    }

    @Test public void repeatingSharedAndMultiLineRemindersAreStillExcluded() throws Exception {
        Reminder item = new Reminder();
        item.repeat = 1;
        assertNull(ReminderBridge.watchRow(item, linked()));
        item.repeat = 0;
        item.rule = "FREQ=DAILY";
        assertNull(ReminderBridge.watchRow(item, linked()));
        item.rule = "";
        item.group = 1;
        assertNull(ReminderBridge.watchRow(item, linked()));
        item.group = 0;
        item.status = 0;
        assertNull(ReminderBridge.watchRow(item, linked()));
        item.status = 2;
        item.lines = List.of(new Line("test", Kind.TEXT), new Line("extra", Kind.TEXT));
        assertNull(ReminderBridge.watchRow(item, linked()));
    }

    @Test public void normalReminderStillCarriesItsOwnTime() throws Exception {
        Reminder item = new Reminder();
        item.event = 1;
        Bundle incoming = ReminderBridge.watchRow(item, null);
        assertFalse(incoming.getBoolean("completionOnly"));
        assertEquals(500L, incoming.getLong("due"));
        item.event = 2;
        assertNull(ReminderBridge.watchRow(item, linked()));
    }
}
