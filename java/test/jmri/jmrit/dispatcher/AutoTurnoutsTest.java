package jmri.jmrit.dispatcher;

import java.awt.GraphicsEnvironment;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Turnout;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutRHXOver;
import jmri.jmrit.display.layoutEditor.LayoutSlip;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.Assert;
import org.junit.Assume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class AutoTurnoutsTest {

    @Test
    public void testCTor() {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");  // exist?

        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        AutoTurnouts t = new AutoTurnouts(d);
        Assert.assertNotNull("exists",t);
        JUnitUtil.dispose(d);
    }

    // checkOrSetTurnout: one turnout of a route, checked or set as the Options say

    private AutoTurnouts at;
    private Turnout turnout;
    private Section section;
    private Block block;
    private ActiveTrain train;

    private void prepare(int known, boolean sectionFree) {
        at = new AutoTurnouts(null); // no crossover, so no Dispatcher is needed
        turnout = mock(Turnout.class);
        when(turnout.getKnownState()).thenReturn(known);
        section = mock(Section.class);
        when(section.getState()).thenReturn(sectionFree ? Section.FREE : Section.FORWARD); // FORWARD: allocated, so not free
        block = new Block("IB1");
        train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("T1");
    }

    private boolean checkOrSet(boolean trust, boolean set) {
        return at.checkOrSetTurnout(mock(LayoutTurnout.class), turnout, Turnout.THROWN, trust, set,
                section, block, train, false);
    }

    @Test
    public void testUntrustedTurnoutThatCantBeSetIsNotReady() {
        // Trust Known Turnouts off, Section not free: the turnout can't be set,
        // so the route is not ready, even though it is already thrown
        prepare(Turnout.THROWN, false);
        assertFalse(checkOrSet(false, true), "turnout that can't be set");
        verify(turnout, never()).setCommandedState(anyInt());
    }

    // a crossover from the Block of one Section into the Block of another
    private LayoutRHXOver crossover(Block here, Block other) {
        LayoutRHXOver xover = mock(LayoutRHXOver.class);
        LayoutBlock lbHere = mock(LayoutBlock.class);
        when(lbHere.getBlock()).thenReturn(here);
        LayoutBlock lbOther = mock(LayoutBlock.class);
        when(lbOther.getBlock()).thenReturn(other);
        when(xover.getLayoutBlock()).thenReturn(lbHere);
        when(xover.getLayoutBlockC()).thenReturn(lbOther);
        when(xover.getTurnout()).thenReturn(turnout);
        return xover;
    }

    // a Dispatcher with one Section, holding the Block, allocated to a train
    private DispatcherFrame dispatcherWith(Block held, ActiveTrain holder) throws ReflectiveOperationException {
        Section other = mock(Section.class);
        when(other.getBlockList()).thenReturn(java.util.List.of(held));
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getSection()).thenReturn(other);
        when(as.getActiveTrain()).thenReturn(holder);
        DispatcherFrame df = mock(DispatcherFrame.class);
        java.lang.reflect.Field f = DispatcherFrame.class.getDeclaredField("allocatedSections");
        f.setAccessible(true);
        f.set(df, new java.util.ArrayList<>(java.util.List.of(as)));
        when(df.blockAllocatedToAnotherTrain(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenCallRealMethod();
        when(df.checkForBlockInAllocatedSection(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenCallRealMethod();
        return df;
    }

    @Test
    public void testCrossoverIntoTheTrainsOwnSectionIsSet() throws ReflectiveOperationException {
        // the crossover's other Block is in a Section already allocated to this train, as when it
        // lies between two Sections of the train's route
        prepare(Turnout.CLOSED, true);
        Block otherBlock = new Block("IB2");
        at = new AutoTurnouts(dispatcherWith(otherBlock, train));
        assertTrue(at.checkOrSetTurnout(crossover(block, otherBlock), turnout, Turnout.THROWN, false, true,
                section, block, train, false), "crossover set");
        verify(turnout).setCommandedState(Turnout.THROWN);
    }

    @Test
    public void testCrossoverIntoAnotherTrainsSectionIsNotSet() throws ReflectiveOperationException {
        prepare(Turnout.CLOSED, true);
        Block otherBlock = new Block("IB2");
        at = new AutoTurnouts(dispatcherWith(otherBlock, mock(ActiveTrain.class)));
        assertFalse(at.checkOrSetTurnout(crossover(block, otherBlock), turnout, Turnout.THROWN, false, true,
                section, block, train, false), "crossover not set");
        verify(turnout, never()).setCommandedState(anyInt());
    }

    @Test
    public void testUntrustedTurnoutIsCommandedWhateverItsKnownState() {
        prepare(Turnout.THROWN, true);
        assertTrue(checkOrSet(false, true), "turnout set");
        verify(turnout).setCommandedState(Turnout.THROWN);
    }

    @Test
    public void testUntrustedTurnoutAlreadySetUnderATrainIsNotCommanded() throws jmri.JmriException {
        // Trust Known Turnouts off, Section free, a train standing in the turnout's Block, as one that ran on past
        // the end of the Section before can be: as needed already, it is ready and is not commanded again
        prepare(Turnout.THROWN, true);
        block.setState(Block.OCCUPIED);
        assertTrue(checkOrSet(false, true), "turnout already as needed");
        verify(turnout, never()).setCommandedState(anyInt());

        // set the other way, it can't be set under the train
        prepare(Turnout.CLOSED, true);
        block.setState(Block.OCCUPIED);
        assertFalse(checkOrSet(false, true), "turnout that can't be set");
        verify(turnout, never()).setCommandedState(anyInt());
    }

    @Test
    public void testTrustedTurnoutAlreadySetIsLeftAlone() {
        prepare(Turnout.THROWN, false);
        assertTrue(checkOrSet(true, true), "turnout already as needed");
        verify(turnout, never()).setCommandedState(anyInt());
    }

    @Test
    public void testTrustedTurnoutSetTheOtherWay() {
        prepare(Turnout.CLOSED, true);
        assertTrue(checkOrSet(true, true), "turnout set");
        verify(turnout).setCommandedState(Turnout.THROWN);

        prepare(Turnout.CLOSED, false);
        assertFalse(checkOrSet(true, true), "turnout that can't be set");
        verify(turnout, never()).setCommandedState(anyInt());
    }

    @Test
    public void testCheckingOnlyNeverCommands() {
        // as for a slip's second turnout, which used to be commanded even when only checking
        for (boolean trust : new boolean[]{false, true}) {
            prepare(Turnout.CLOSED, true);
            assertFalse(checkOrSet(trust, false), "not as needed, trust " + trust);
            verify(turnout, never()).setCommandedState(anyInt());

            prepare(Turnout.THROWN, true);
            assertTrue(checkOrSet(trust, false), "as needed, trust " + trust);
            verify(turnout, never()).setCommandedState(anyInt());
        }
    }

    @Test
    public void testConnectionDelayCommandsAtTheInterval() {
        prepare(Turnout.CLOSED, true);
        assertTrue(at.checkOrSetTurnout(mock(LayoutTurnout.class), turnout, Turnout.THROWN, false, true,
                section, block, train, true), "turnout set");
        verify(turnout).setCommandedStateAtInterval(Turnout.THROWN);
        verify(turnout, never()).setCommandedState(anyInt());
    }

    // The Block a train is standing in, with a slip in it: both of the slip's turnouts must be right.
    @Test
    public void testStandingBlockSlipBothTurnoutsChecked() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        Turnout b = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        LayoutSlip slip = mock(LayoutSlip.class);
        when(slip.getTurnout()).thenReturn(a);
        when(slip.getTurnoutB()).thenReturn(b);
        when(slip.getTurnoutBState(LayoutTurnout.STATE_AC)).thenReturn(Turnout.THROWN);
        LayoutTrackExpectedState<LayoutTurnout> tes = new LayoutTrackExpectedState<>(slip, LayoutTurnout.STATE_AC);
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("T1");
        Block blk = new Block("IB1", "Slip Block");
        blk.setState(Block.OCCUPIED);
        Section s = mock(Section.class);
        when(s.getState()).thenReturn(Section.FREE);

        AutoTurnouts t = new AutoTurnouts(null);
        a.setCommandedState(Turnout.CLOSED);
        b.setCommandedState(Turnout.THROWN);
        assertTrue(t.standingBlockTurnoutOK(tes, Turnout.CLOSED, true, s, blk, at, false), "both right");

        b.setCommandedState(Turnout.CLOSED);
        assertFalse(t.standingBlockTurnoutOK(tes, Turnout.CLOSED, true, s, blk, at, false), "second turnout wrong");
        JUnitAppender.assertWarnMessage("T1: turnout IT2 in Slip Block (IB1), where the train is standing, is not set "
            + InstanceManager.turnoutManagerInstance().getThrownText() + " for its route; set it by hand to let the train go");
        assertEquals(Turnout.CLOSED, b.getKnownState(), "not moved: the Block is occupied");
    }

    // With the Block not occupied (a layout without occupancy detection), a wrong turnout is set.
    @Test
    public void testStandingBlockNotOccupiedTurnoutSet() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(a);
        LayoutTrackExpectedState<LayoutTurnout> tes = new LayoutTrackExpectedState<>(lt, Turnout.THROWN);
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("T1");
        Block blk = new Block("IB1", "Points Block");
        Section s = mock(Section.class);
        when(s.getState()).thenReturn(Section.FREE);
        AutoTurnouts t = new AutoTurnouts(null);

        a.setCommandedState(Turnout.CLOSED);
        assertTrue(t.standingBlockTurnoutOK(tes, Turnout.THROWN, true, s, blk, at, false), "commanded");
        assertEquals(Turnout.THROWN, a.getCommandedState(), "set");

        a.setCommandedState(Turnout.CLOSED);
        assertTrue(t.standingBlockTurnoutOK(tes, Turnout.THROWN, true, s, blk, at, true), "commanded with delay");
        JUnitUtil.waitFor(() -> a.getCommandedState() == Turnout.THROWN, "set after the connection delay");

        a.setCommandedState(Turnout.CLOSED);
        assertFalse(t.standingBlockTurnoutOK(tes, Turnout.THROWN, false, s, blk, at, false), "check only: not set");
        JUnitAppender.assertWarnMessageStartingWith("T1: turnout IT1 in Points Block (IB1), where the train is standing");
        closeWaitingWindow();
        assertEquals(Turnout.CLOSED, a.getCommandedState(), "check only: not moved");
    }

    @Test
    @jmri.util.junit.annotations.DisabledIfHeadless
    public void testWaitingForATurnoutIsSaidAndForgottenWhenItChanges() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(a);
        LayoutTrackExpectedState<LayoutTurnout> tes = new LayoutTrackExpectedState<>(lt, Turnout.THROWN);
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("T1");
        Block blk = new Block("IB1", "Points Block");
        Section s = mock(Section.class);
        // the options the Dispatcher reads when it is created
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        AutoTurnouts t = new AutoTurnouts(d); // the train is not one of its Active Trains: as if it had ended

        a.setCommandedState(Turnout.CLOSED);
        assertFalse(t.standingBlockTurnoutOK(tes, Turnout.THROWN, false, s, blk, at, false), "check only: not set");
        JUnitAppender.assertWarnMessageStartingWith("T1: turnout IT1 in Points Block (IB1), where the train is standing");
        verify(at).setWaitingFor("turnout IT1");
        closeWaitingWindow();

        // checked again while still waiting: said again, but no second window
        assertFalse(t.standingBlockTurnoutOK(tes, Turnout.THROWN, false, s, blk, at, false));
        verify(at, times(2)).setWaitingFor("turnout IT1");

        // the turnout changes: what it was waiting for is forgotten, whatever happens next
        a.setCommandedState(Turnout.THROWN);
        JUnitUtil.waitFor(() -> mockingDetails(at).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("setWaitingFor") && i.getArgument(0) == null),
                "no longer waiting for the turnout");
        JUnitUtil.dispose(d);
    }

    /** The window telling whoever is at Dispatcher which turnout to set, when there is a display. */
    private static void closeWaitingWindow() {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        org.netbeans.jemmy.operators.JDialogOperator window
                = new org.netbeans.jemmy.operators.JDialogOperator(Bundle.getMessage("TurnoutUnderTrainTitle"));
        new org.netbeans.jemmy.operators.JButtonOperator(window, 0).doClick();
        window.waitClosed();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(AutoTurnoutsTest.class);

}
