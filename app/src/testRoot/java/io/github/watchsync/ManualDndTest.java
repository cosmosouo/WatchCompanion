package io.github.watchsync;

import org.junit.Test;

import static io.github.watchsync.ManualDnd.Source.MANUAL;
import static io.github.watchsync.ManualDnd.Source.PROTECTED;
import static io.github.watchsync.ManualDnd.Source.UNKNOWN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ManualDndTest {
    private static final String HEADER = "    mConfig=ZenModeConfig[user=0\nhasPriorityChannels=true,\nautomaticRules={\n";
    private static final String AUTO = "ZenRule[id=sleep,state=STATE_FALSE,enabled=TRUE,conditionOverride=OVERRIDE_NONE,name=Sleep]},\n";
    private static final String PHONE = "manualRule=ZenRule[id=MANUAL_RULE,state=STATE_TRUE,enabled=TRUE,"
        + "conditionOverride=OVERRIDE_NONE,name=null,zenMode=ZEN_MODE_IMPORTANT_INTERRUPTIONS,"
        + "conditionId=,pkg=android,component=null,configActivity=null,creationTime=0,enabler=null,zenPolicy=policy]";

    @Test public void recognizesPhoneFirstWithOrWithoutAnInactiveWatchRule() {
        assertEquals(MANUAL, ManualDnd.classify(HEADER + AUTO + PHONE));
        assertEquals(MANUAL, ManualDnd.classify(HEADER.replace("={", "={},") + PHONE));
    }

    @Test public void preservesSchedulesSleepOverridesAndUncertainRules() {
        for (String state : new String[]{"STATE_TRUE", "STATE_UNKNOWN", "STATE_ERROR"}) {
            assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO.replace("STATE_FALSE", state) + PHONE));
        }
        assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO.replace("OVERRIDE_NONE", "OVERRIDE_ACTIVATE") + PHONE));
        assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO + PHONE.replace("conditionId=,", "conditionId=countdown,")));
        assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO + PHONE.replace("enabler=null", "enabler=other.app")));
        assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO + PHONE.replace("STATE_TRUE", "STATE_FALSE")));
        assertEquals(PROTECTED, ManualDnd.classify(HEADER + AUTO + PHONE.replace("IMPORTANT_INTERRUPTIONS", "ALARMS")));
    }

    @Test public void rejectsMissingTruncatedForeignOrUnrecognizedSnapshots() {
        assertEquals(UNKNOWN, ManualDnd.classify(""));
        assertEquals(UNKNOWN, ManualDnd.classify(HEADER + AUTO));
        assertEquals(UNKNOWN, ManualDnd.classify(HEADER.replace("user=0", "user=10") + AUTO + PHONE));
        assertEquals(UNKNOWN, ManualDnd.classify(HEADER + "unknown rule format\n" + PHONE));
        assertEquals(UNKNOWN, ManualDnd.classify(HEADER + AUTO + PHONE + "\n" + PHONE));
    }

    @Test public void rejectsExpiredUndatedAndFutureManualOffCommands() {
        long now = 1_800_000_000_000L;
        assertTrue(ManualDnd.fresh(now, now));
        assertTrue(ManualDnd.fresh(now - 1000, now));
        assertFalse(ManualDnd.fresh(0, now));
        assertFalse(ManualDnd.fresh(now - 16000, now));
        assertFalse(ManualDnd.fresh(now + 6000, now));
    }
}
