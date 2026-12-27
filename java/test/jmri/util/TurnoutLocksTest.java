package jmri.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.TurnoutManager;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link TurnoutLocks}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TurnoutLocksTest {

    @Test
    public void testLockedAgainst() {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).newTurnout("IT1", "West");
        assertFalse(TurnoutLocks.isLockedAgainst(t, Turnout.CLOSED), "not locked");
        assertNull(TurnoutLocks.getLockedAgainst(t, Turnout.CLOSED));

        assertTrue(t.lock("train Express", Turnout.THROWN));
        assertFalse(TurnoutLocks.isLockedAgainst(t, Turnout.THROWN), "locked that way");
        assertNull(TurnoutLocks.getLockedAgainst(t, Turnout.THROWN));
        assertTrue(TurnoutLocks.isLockedAgainst(t, Turnout.CLOSED), "locked the other way");
        String why = TurnoutLocks.getLockedAgainst(t, Turnout.CLOSED);
        assertNotNull(why);
        assertTrue(why.contains("West") && why.contains("train Express")
                && why.contains(InstanceManager.getDefault(TurnoutManager.class).getThrownText()), why);

        t.unlock("train Express");
        assertFalse(TurnoutLocks.isLockedAgainst(t, Turnout.CLOSED), "unlocked");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
