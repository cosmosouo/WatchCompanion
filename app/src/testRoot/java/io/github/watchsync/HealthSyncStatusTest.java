package io.github.watchsync;

import org.junit.Test;
import static io.github.watchsync.WatchSyncFacade.SyncTone.*;
import static io.github.watchsync.WatchSyncFacade.syncStatus;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HealthSyncStatusTest {
    @Test public void onlyMissingEnabledWorkoutsGetAHint() {
        int[] reads = {220, 4984, 5, 532, 0, 0};
        assertEquals("", WatchSyncFacade.workoutHint(WatchSyncFacade.METRIC_STEPS, reads));
        assertEquals("", WatchSyncFacade.workoutHint(HealthExchange.ALL, null));
        assertEquals("", WatchSyncFacade.workoutHint(HealthExchange.ALL, new int[5]));
        assertTrue(WatchSyncFacade.workoutHint(HealthExchange.ALL, reads).contains("运动记录和运动消耗"));
        assertFalse(WatchSyncFacade.workoutHint(WatchSyncFacade.METRIC_EXERCISE, reads).contains("运动消耗"));
        reads[HealthSamples.Metric.EXERCISE.ordinal()] = 1;
        assertTrue(WatchSyncFacade.workoutHint(HealthExchange.ALL, reads).contains("运动消耗"));
        assertFalse(WatchSyncFacade.workoutHint(HealthExchange.ALL, reads).contains("运动记录"));
        reads[HealthSamples.Metric.CALORIES.ordinal()] = 1;
        assertEquals("", WatchSyncFacade.workoutHint(HealthExchange.ALL, reads));
    }

    @Test public void existingUnsupportedWorkoutDoesNotAskTheUserToRecordAnother() {
        int[] reads = {226, 5027, 5, 532, 1, 0};
        String hint = WatchSyncFacade.unsupportedWorkoutHint(HealthExchange.ALL, reads);
        assertTrue(hint.contains("已读到手表锻炼"));
        assertTrue(hint.contains("暂不支持"));
        assertFalse(hint.contains("运动消耗"));
        reads[HealthSamples.Metric.CALORIES.ordinal()] = 0;
        assertTrue(WatchSyncFacade.unsupportedWorkoutHint(HealthExchange.ALL, reads).contains("运动消耗"));
        assertFalse(WatchSyncFacade.unsupportedWorkoutHint(WatchSyncFacade.METRIC_EXERCISE, reads).contains("运动消耗"));
    }

    @Test public void scaleLabelSeparatesPreviousReceiptsAndConflictsFromNewWrites() {
        String old = WatchSyncFacade.scaleResult(0, 0, true, true);
        assertFalse(old.contains("S200"));
        assertTrue(old.contains("未重复写入"));
        assertTrue(old.contains("手动输入"));
        assertFalse(old.contains("已是最新"));
        assertTrue(WatchSyncFacade.scaleResult(1, 0, true, false).contains("导入 1 条"));
        assertFalse(WatchSyncFacade.scaleResult(1, 0, false, false).contains("S200"));
        assertTrue(WatchSyncFacade.scaleResult(1, 1, true, false).contains("冲突"));
    }

    @Test public void reportedReadGapsAreNotCountedAsFailedWrites() {
        int mask = WatchSyncFacade.METRIC_CALORIES | WatchSyncFacade.METRIC_EXERCISE;
        String label = WatchSyncFacade.healthResult(6182, 0, true, mask);
        assertTrue(label.contains("6182"));
        assertTrue(label.contains("卡路里、运动"));
        assertFalse(label.contains("失败"));
        assertEquals(WARNING, syncStatus("source_partial", label, 0).tone());
        assertTrue(WatchSyncFacade.healthResult(0, 0, true, 0).contains("没有新增"));
        assertTrue(WatchSyncFacade.healthResult(6182, 0, true, 0).contains("未能确认"));
        assertTrue(WatchSyncFacade.healthResult(68, 3, false, 0).contains("3 条写入失败"));
    }

    @Test public void onlySuccessfulWritesShowSuccess() {
        assertEquals(SUCCESS, syncStatus("written", "", 0).tone());
        assertEquals(WARNING, syncStatus("written", "", 2).tone());
        assertEquals(WARNING, syncStatus("written_partial", "", 0).tone());
        assertEquals(WARNING, syncStatus("account_changed", "", 0).tone());
        assertEquals(ERROR, syncStatus("source_error", "", 0).tone());
        assertEquals(ERROR, syncStatus("destination_error", "", 1).tone());
    }

    @Test public void waitingAndActiveStatesRemainDistinct() {
        for (String code : new String[]{"requested", "reading", "pending", "retrying"}) {
            assertEquals(ACTIVE, syncStatus(code, "", 0).tone());
        }
        for (String code : new String[]{"account_unavailable", "waiting", "no_records", "unknown"}) {
            assertEquals(WAITING, syncStatus(code, "", 0).tone());
        }
    }
}
