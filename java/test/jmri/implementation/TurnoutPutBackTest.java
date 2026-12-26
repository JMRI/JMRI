package jmri.implementation;

import static org.junit.jupiter.api.Assertions.*;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for a turnout locked with {@link Turnout#lock(Object, int, boolean)}:
 * one changed from outside JMRI while held is put back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TurnoutPutBackTest {

    private AbstractTurnout t;

    @Test
    public void testACommandFromOutsideJmriIsPutBack() {
        assertTrue(t.lock("train A", Turnout.CLOSED, true));
        // as a command seen on the bus does
        ThreadingUtil.runOnLayout(() -> t.newCommandedState(Turnout.THROWN));
        JUnitUtil.waitFor(() -> t.getCommandedState() == Turnout.CLOSED, "put back closed");
        JUnitAppender.assertWarnMessageStartingWith("Turnout IT1 was set Thrown from outside JMRI while held Closed by train A");
    }

    @Test
    public void testPointsMovedByHandArePutBack() {
        assertTrue(t.lock("train A", Turnout.CLOSED, true));
        // as its feedback reports points moved by hand
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.THROWN));
        JUnitUtil.waitFor(() -> t.getCommandedState() == Turnout.CLOSED, "put back closed");
        JUnitAppender.assertWarnMessageStartingWith("Turnout IT1 was set Thrown from outside JMRI");
        // the turnout moving shows nothing new: no second warning
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.INCONSISTENT));
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.CLOSED));
        assertEquals(Turnout.CLOSED, t.getCommandedState());
    }

    @Test
    public void testAPlainLockIsNotPutBack() {
        assertTrue(t.lock("a Route", Turnout.CLOSED));
        ThreadingUtil.runOnLayout(() -> t.newCommandedState(Turnout.THROWN));
        JUnitUtil.waitFor(50);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "left as changed, as before");
    }

    @Test
    public void testPutBackWhileTheHolderThatAskedHoldsIt() {
        assertTrue(t.lock("a Route", Turnout.CLOSED));
        assertTrue(t.lock("train A", Turnout.CLOSED, true));
        t.unlock("train A");
        ThreadingUtil.runOnLayout(() -> t.newCommandedState(Turnout.THROWN));
        JUnitUtil.waitFor(50);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "only the Route holds it now: not put back");
    }

    @Test
    public void testNotPutBackOnceUnlockedOrUnlockedAll() {
        assertTrue(t.lock("train A", Turnout.CLOSED, true));
        ThreadingUtil.runOnLayout(() -> t.unlockAll());
        ThreadingUtil.runOnLayout(() -> t.newCommandedState(Turnout.THROWN));
        JUnitUtil.waitFor(50);
        assertEquals(Turnout.THROWN, t.getCommandedState());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        t = (AbstractTurnout) InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(Turnout.CLOSED);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
