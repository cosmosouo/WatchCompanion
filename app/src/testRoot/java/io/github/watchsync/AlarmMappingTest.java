package io.github.watchsync;

import static org.junit.Assert.*;
import org.junit.Test;

public class AlarmMappingTest {
    @Test public void reservedIdNeverAliasesNativeClockIds() {
        assertEquals(1_500_000_042, AlarmMapping.watchId(42));
        assertEquals(-1, AlarmMapping.watchId(-1));
        assertEquals(-1, AlarmMapping.watchId(100_000_000));
        assertTrue(AlarmMapping.owns(1_500_000_042));
        assertFalse(AlarmMapping.owns(42));
    }
    @Test public void samsungUsesCalendarDayNibblesAndAWeeklyMode() {
        assertEquals(0x0100_0005, AlarmMapping.samsungRepeat(1));
        assertEquals(0x1000_0005, AlarmMapping.samsungRepeat(64));
        assertEquals(0x1111_1115, AlarmMapping.samsungRepeat(127));
        assertEquals(1, AlarmMapping.samsungRepeat(0));
    }
    @Test public void xiaomiSmartWorkdayHolidayAndShiftDaysAreSupportedAsNextOccurrence() {
        assertTrue(AlarmMapping.isSupportedDays(0));
        assertTrue(AlarmMapping.isSupportedDays(127));
        assertTrue(AlarmMapping.isSupportedDays(AlarmMapping.XIAOMI_LEGAL_WORK_DAY));
        assertTrue(AlarmMapping.isSupportedDays(AlarmMapping.XIAOMI_LEGAL_OFF_DAY));
        assertTrue(AlarmMapping.isSupportedDays(AlarmMapping.XIAOMI_SHIFT_DAY));
        assertFalse(AlarmMapping.isSupportedDays(-1));
        assertFalse(AlarmMapping.isSupportedDays(129));
        assertFalse(AlarmMapping.isSupportedDays(1024));

        assertEquals(1, AlarmMapping.samsungRepeat(AlarmMapping.XIAOMI_LEGAL_WORK_DAY));
        assertEquals(1, AlarmMapping.samsungRepeat(AlarmMapping.XIAOMI_LEGAL_OFF_DAY));
        assertEquals(1, AlarmMapping.samsungRepeat(AlarmMapping.XIAOMI_SHIFT_DAY));
    }
}
