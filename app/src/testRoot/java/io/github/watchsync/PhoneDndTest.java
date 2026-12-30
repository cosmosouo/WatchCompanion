package io.github.watchsync;

import android.service.notification.Condition;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PhoneDndTest {
    @Test public void freshWatchEnableIsAnExplicitUserAction() {
        Condition condition = PhoneDnd.watchCondition("Watch", true, true);
        assertEquals(Condition.STATE_TRUE, condition.state);
        assertEquals(Condition.SOURCE_USER_ACTION, condition.source);
    }

    @Test public void legacyRequestsAndRuleCleanupDoNotOverrideUserChoice() {
        assertEquals(Condition.SOURCE_UNKNOWN, PhoneDnd.watchCondition("Watch", true, false).source);
        for (boolean fromWatch : new boolean[]{false, true}) {
            Condition condition = PhoneDnd.watchCondition("Watch", false, fromWatch);
            assertEquals(Condition.STATE_FALSE, condition.state);
            assertEquals(Condition.SOURCE_UNKNOWN, condition.source);
        }
    }
}
