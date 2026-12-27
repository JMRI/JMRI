package jmri.jmrit.dispatcher;

import java.util.List;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrit.display.layoutEditor.LayoutSlip;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link TurnoutHolds}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TurnoutHoldsTest {

    private TurnoutHolds holds;
    private Turnout t;
    private ActiveTrain up;
    private ActiveTrain down;

    private static ActiveTrain train(String name) {
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn(name);
        return at;
    }

    private static AllocatedSection section(ActiveTrain at) {
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getActiveTrain()).thenReturn(at);
        return as;
    }

    private static List<LayoutTrackExpectedState<LayoutTurnout>> needs(Turnout turnout, int position) {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(turnout);
        return List.of(new LayoutTrackExpectedState<>(lt, position));
    }

    private static void command(Turnout turnout, int position) {
        ThreadingUtil.runOnLayout(() -> turnout.setCommandedState(position));
    }

    @Test
    public void testHeldUntilReleased() {
        command(t, Turnout.CLOSED);
        AllocatedSection as = section(up);
        holds.hold(as, needs(t, Turnout.CLOSED));
        command(t, Turnout.THROWN);
        assertEquals(Turnout.CLOSED, t.getCommandedState(), "can't be changed under the train");
        JUnitAppender.assertWarnMessage("Turnout IT1 not set Thrown: it is locked Closed by Dispatcher train \"Up\"");

        holds.release(as);
        command(t, Turnout.THROWN);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "free once the Section is released");
    }

    @Test
    public void testChangedFromOutsideJmriIsPutBack() {
        command(t, Turnout.CLOSED);
        AllocatedSection as = section(up);
        holds.hold(as, needs(t, Turnout.CLOSED));
        // its feedback reports it moved by hand, or a cab threw it
        ThreadingUtil.runOnLayout(() -> ((jmri.implementation.AbstractTurnout) t).newKnownState(Turnout.THROWN));
        JUnitUtil.waitFor(() -> t.getCommandedState() == Turnout.CLOSED, "put back under the train");
        JUnitAppender.assertWarnMessage(
                "Turnout IT1 was set Thrown from outside JMRI while held Closed by Dispatcher train \"Up\": put back Closed");

        holds.release(as);
        ThreadingUtil.runOnLayout(() -> ((jmri.implementation.AbstractTurnout) t).newKnownState(Turnout.THROWN));
        JUnitUtil.waitFor(50);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "left alone once the Section is released");
    }

    @Test
    public void testTwoSectionsOfOneTrain() {
        AllocatedSection first = section(up);
        AllocatedSection second = section(up);
        holds.hold(first, needs(t, Turnout.CLOSED));
        holds.hold(second, needs(t, Turnout.CLOSED));
        holds.release(first);
        assertEquals(Turnout.CLOSED, t.getLockedPosition(), "still needed for the second");
        holds.release(second);
        assertFalse(t.isLocked());
    }

    @Test
    public void testATrainMovesItsOwnLock() {
        command(t, Turnout.CLOSED);
        holds.hold(section(up), needs(t, Turnout.CLOSED));
        assertTrue(holds.canSet(t, Turnout.THROWN, up), "its own");
        holds.aboutToSet(t, Turnout.THROWN, up);
        command(t, Turnout.THROWN);
        assertEquals(Turnout.THROWN, t.getCommandedState(), "set for the train that holds it");
    }

    @Test
    public void testAnotherHolder() {
        holds.hold(section(up), needs(t, Turnout.CLOSED));
        assertTrue(holds.canSet(t, Turnout.CLOSED, down), "the same way: shared");
        assertFalse(holds.canSet(t, Turnout.THROWN, down), "the other way: refused");
        AllocatedSection shared = section(down);
        holds.hold(shared, needs(t, Turnout.CLOSED));
        assertFalse(holds.canSet(t, Turnout.THROWN, up), "no longer its own alone");
        holds.release(shared);
        assertTrue(holds.canSet(t, Turnout.THROWN, up));
    }

    @Test
    public void testSlipHoldsBothTurnouts() {
        Turnout b = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT2");
        LayoutSlip slip = mock(LayoutSlip.class);
        when(slip.getTurnout()).thenReturn(t);
        when(slip.getTurnoutB()).thenReturn(b);
        when(slip.getTurnoutState(LayoutSlip.STATE_AD)).thenReturn(Turnout.CLOSED);
        when(slip.getTurnoutBState(LayoutSlip.STATE_AD)).thenReturn(Turnout.THROWN);
        holds.hold(section(up), List.of(new LayoutTrackExpectedState<LayoutTurnout>(slip, LayoutSlip.STATE_AD)));
        assertEquals(Turnout.CLOSED, t.getLockedPosition());
        assertEquals(Turnout.THROWN, b.getLockedPosition());
        holds.releaseAll();
        assertFalse(t.isLocked() || b.isLocked(), "Dispatcher closing lets go of all");
    }

    // a crossover worked by two addresses: the far end's turnout, set by the panel with the first
    private Turnout secondOf(LayoutTurnout lt, boolean inverted) {
        Turnout second = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT2");
        when(lt.getSecondTurnout()).thenReturn(second);
        when(lt.isSecondTurnoutInverted()).thenReturn(inverted);
        return second;
    }

    @Test
    public void testSecondTurnoutHeldWithTheFirst() {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(t);
        Turnout second = secondOf(lt, false);
        command(t, Turnout.THROWN);
        command(second, Turnout.THROWN);
        AllocatedSection as = section(up);
        holds.hold(as, List.of(new LayoutTrackExpectedState<>(lt, Turnout.THROWN)));
        assertEquals(Turnout.THROWN, second.getLockedPosition(), "the far end held with the near end");

        // a push button on the far end's address
        ThreadingUtil.runOnLayout(() -> ((jmri.implementation.AbstractTurnout) second).newKnownState(Turnout.CLOSED));
        JUnitUtil.waitFor(() -> second.getCommandedState() == Turnout.THROWN, "the far end put back");
        JUnitAppender.assertWarnMessage(
                "Turnout IT2 was set Closed from outside JMRI while held Thrown by Dispatcher train \"Up\": put back Thrown");
        command(second, Turnout.CLOSED);
        assertEquals(Turnout.THROWN, second.getCommandedState(), "nor changed inside JMRI");
        JUnitAppender.assertWarnMessage("Turnout IT2 not set Closed: it is locked Thrown by Dispatcher train \"Up\"");

        holds.release(as);
        assertFalse(t.isLocked() || second.isLocked(), "both let go");
    }

    @Test
    public void testInvertedSecondTurnoutHeldTheOtherWay() {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(t);
        Turnout second = secondOf(lt, true);
        holds.hold(section(up), List.of(new LayoutTrackExpectedState<>(lt, Turnout.CLOSED)));
        assertEquals(Turnout.CLOSED, t.getLockedPosition());
        assertEquals(Turnout.THROWN, second.getLockedPosition(), "inverted: the other way");
    }

    @Test
    public void testTurnedOffAndOn() {
        holds.hold(section(up), needs(t, Turnout.CLOSED));
        holds.setEnabled(false);
        assertFalse(t.isLocked(), "off: let go");
        holds.setEnabled(true);
        assertEquals(Turnout.CLOSED, t.getLockedPosition(), "on: Sections already allocated are held again");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        holds = new TurnoutHolds();
        up = train("Up");
        down = train("Down");
    }

    @AfterEach
    public void tearDown() {
        holds.releaseAll();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
