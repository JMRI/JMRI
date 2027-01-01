package jmri.jmrit.dispatcher;

import java.awt.GraphicsEnvironment;
import java.util.List;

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

    // --- a turnout with a second turnout, such as a crossover worked by two addresses ---

    private LayoutTurnout twoAddresses(Turnout first, Turnout second, boolean inverted) {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(first);
        when(lt.getSecondTurnout()).thenReturn(second);
        when(lt.isSecondTurnoutInverted()).thenReturn(inverted);
        return lt;
    }

    @Test
    public void testSecondTurnoutChecked() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        Turnout b = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        LayoutTurnout lt = twoAddresses(a, b, true);
        AutoTurnouts t = new AutoTurnouts(null);
        a.setCommandedState(Turnout.THROWN);
        b.setCommandedState(Turnout.CLOSED);
        List<LayoutTrackExpectedState<LayoutTurnout>> route = List.of(new LayoutTrackExpectedState<>(lt, Turnout.THROWN));
        assertEquals(null, t.checkStateAgainstList(route), "both ends right: inverted, the far end closed");
        b.setCommandedState(Turnout.THROWN);
        assertEquals(b, t.checkStateAgainstList(route), "the far end wrong");
    }

    @Test
    public void testStandingBlockSecondTurnoutChecked() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        Turnout b = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        LayoutTurnout lt = twoAddresses(a, b, false);
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("T1");
        Block blk = new Block("IB1", "Crossover Block");
        blk.setState(Block.OCCUPIED);
        Section s = mock(Section.class);
        when(s.getState()).thenReturn(Section.FREE);
        AutoTurnouts t = new AutoTurnouts(null);
        a.setCommandedState(Turnout.CLOSED);
        b.setCommandedState(Turnout.THROWN);
        assertFalse(t.standingBlockTurnoutOK(new LayoutTrackExpectedState<>(lt, Turnout.CLOSED), Turnout.CLOSED, true,
                s, blk, at, false), "the far end wrong");
        JUnitAppender.assertWarnMessage("T1: turnout IT2 in Crossover Block (IB1), where the train is standing, is not set "
            + InstanceManager.turnoutManagerInstance().getClosedText() + " for its route; set it by hand to let the train go");
    }

    @Test
    public void testTrainMovesItsOwnHoldOnBothEnds() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        Turnout b = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        LayoutTurnout lt = twoAddresses(a, b, false);
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("T1");
        AutoTurnouts t = new AutoTurnouts(null);
        AllocatedSection earlier = mock(AllocatedSection.class);
        when(earlier.getActiveTrain()).thenReturn(train);
        // the train's earlier Section needed the crossover straight
        t.getHolds().hold(earlier, List.of(new LayoutTrackExpectedState<>(lt, Turnout.CLOSED)));
        Section s = mock(Section.class);
        when(s.getState()).thenReturn(Section.FREE); // being allocated
        Block blk = new Block("IB1");
        // now it needs it crossed: both ends move with it, none refused
        assertTrue(t.checkOrSetTurnout(lt, a, Turnout.THROWN, false, true, s, blk, train, false));
        assertEquals(Turnout.THROWN, a.getLockedPosition());
        assertEquals(Turnout.THROWN, b.getLockedPosition(), "the far end's hold moved first");
        t.getHolds().releaseAll();
    }

    @Test
    public void testAnotherTrainsHoldOnTheFarEndRefuses() {
        Turnout a = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        Turnout b = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        LayoutTurnout lt = twoAddresses(a, b, false);
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("T1");
        AutoTurnouts t = new AutoTurnouts(null);
        Object yard = "the yard";
        b.lock(yard, Turnout.CLOSED);
        Section s = mock(Section.class);
        when(s.getState()).thenReturn(Section.FREE); // being allocated
        assertFalse(t.checkOrSetTurnout(lt, a, Turnout.THROWN, false, true, s, new Block("IB1"), train, false),
                "not set: half a crossover would be");
        assertFalse(a.getCommandedState() == Turnout.THROWN, "the near end not commanded either");
    }

    // --- whether a turnout's state depends on which track of the standing Block the train is on ---

    private final jmri.jmrit.display.layoutEditor.LayoutBlock standing = mock(jmri.jmrit.display.layoutEditor.LayoutBlock.class);
    private final jmri.jmrit.display.layoutEditor.LayoutBlock from = mock(jmri.jmrit.display.layoutEditor.LayoutBlock.class);
    private final jmri.jmrit.display.layoutEditor.LayoutBlock beyond = mock(jmri.jmrit.display.layoutEditor.LayoutBlock.class);

    private static jmri.jmrit.display.layoutEditor.TrackSegment track(jmri.jmrit.display.layoutEditor.LayoutBlock in) {
        jmri.jmrit.display.layoutEditor.TrackSegment t = mock(jmri.jmrit.display.layoutEditor.TrackSegment.class);
        when(t.getLayoutBlock()).thenReturn(in);
        return t;
    }

    /** A plain turnout with track on its throat and on its two legs. */
    private static LayoutTurnout points(jmri.jmrit.display.layoutEditor.LayoutTrack throat,
            jmri.jmrit.display.layoutEditor.LayoutTrack legB, jmri.jmrit.display.layoutEditor.LayoutTrack legC) {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.isTurnoutTypeTurnout()).thenReturn(true);
        when(lt.getConnectA()).thenReturn(throat);
        when(lt.getConnectB()).thenReturn(legB);
        when(lt.getConnectC()).thenReturn(legC);
        return lt;
    }

    /** Join the far end of one piece of track to the next with an anchor point. */
    private static void anchor(LayoutTurnout lt, jmri.jmrit.display.layoutEditor.TrackSegment first,
            jmri.jmrit.display.layoutEditor.TrackSegment next) {
        jmri.jmrit.display.layoutEditor.PositionablePoint p = mock(jmri.jmrit.display.layoutEditor.PositionablePoint.class);
        when(first.getConnect1()).thenReturn(lt);
        when(first.getConnect2()).thenReturn(p);
        when(p.getConnect1()).thenReturn(first);
        when(p.getConnect2()).thenReturn(next);
        if (next != null) {
            when(next.getConnect1()).thenReturn(p);
        }
    }

    // a leg leaves the Block: the Blocks on the route say which leg, so the turnout is checked, as in 5.19.2
    @Test
    public void testTurnoutWithALegInAnotherBlockIsChecked() {
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(from), track(beyond), track(standing)), standing, from));
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(from), track(standing), track(beyond)), standing, from));
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(from), track(beyond), track(beyond)), standing, from));
        // and whichever way the train meets it
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(beyond), track(from), track(standing)), standing, from));
    }

    // both legs carry on in the Block, and the train comes to the turnout at its throat: checked, as in 5.19.2
    @Test
    public void testFacingTurnoutWithBothLegsInTheBlockIsChecked() {
        // the Block's boundary is at the throat
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(from), track(standing), track(standing)), standing, from));
        // the Block's boundary is at an anchor point, a piece of track back from the throat
        jmri.jmrit.display.layoutEditor.TrackSegment stub = track(standing);
        LayoutTurnout lt = points(stub, track(standing), track(standing));
        anchor(lt, stub, track(from));
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(lt, standing, from));
        // and two pieces of track back
        jmri.jmrit.display.layoutEditor.TrackSegment stub1 = track(standing);
        jmri.jmrit.display.layoutEditor.TrackSegment stub2 = track(standing);
        LayoutTurnout lt2 = points(stub1, track(standing), track(standing));
        anchor(lt2, stub1, stub2);
        jmri.jmrit.display.layoutEditor.PositionablePoint p = mock(jmri.jmrit.display.layoutEditor.PositionablePoint.class);
        when(stub2.getConnect2()).thenReturn(p);
        when(p.getConnect1()).thenReturn(stub2);
        jmri.jmrit.display.layoutEditor.TrackSegment outside = track(from);
        when(p.getConnect2()).thenReturn(outside);
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(lt2, standing, from));
    }

    // both legs carry on in the Block, and the train runs through it from a leg: which leg is not known
    @Test
    public void testTrailingTurnoutJoiningTwoTracksOfTheBlockIsNotChecked() {
        // the throat's track leaves the Block for the Block the train goes to, not the one it came from
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(points(track(beyond), track(standing), track(standing)), standing, from));
        jmri.jmrit.display.layoutEditor.TrackSegment stub = track(standing);
        LayoutTurnout lt = points(stub, track(standing), track(standing));
        anchor(lt, stub, track(beyond));
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(lt, standing, from));
    }

    // both legs carry on in the Block, and which way the train meets the turnout is not worked out: not checked
    @Test
    public void testTurnoutJoiningTwoTracksOfTheBlockNotWorkedOutIsNotChecked() {
        // the throat's track meets another turnout
        jmri.jmrit.display.layoutEditor.TrackSegment toTurnout = track(standing);
        LayoutTurnout lt = points(toTurnout, track(standing), track(standing));
        when(toTurnout.getConnect1()).thenReturn(lt);
        when(toTurnout.getConnect2()).thenReturn(mock(LayoutTurnout.class));
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(lt, standing, from));
        // the throat's track ends, at an end bumper
        jmri.jmrit.display.layoutEditor.TrackSegment toBumper = track(standing);
        LayoutTurnout lt2 = points(toBumper, track(standing), track(standing));
        anchor(lt2, toBumper, null);
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(lt2, standing, from));
        // nothing on the throat
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(points(null, track(standing), track(standing)), standing, from));
        // the entry's Block is not on the panel
        assertTrue(AutoTurnouts.dependsOnTrackOfBlock(points(track(from), track(standing), track(standing)), standing, null));
    }

    // what the rule does not judge is checked as in 5.19.2
    @Test
    public void testRuleLeavesOtherTurnoutsAlone() {
        // a crossover or a slip
        LayoutTurnout xover = points(track(beyond), track(standing), track(standing));
        when(xover.isTurnoutTypeTurnout()).thenReturn(false);
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(xover, standing, from));
        // a leg with nothing on it
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(beyond), null, track(standing)), standing, from));
        // the standing Block is not on a panel
        assertFalse(AutoTurnouts.dependsOnTrackOfBlock(points(track(beyond), track(standing), track(standing)), null, from));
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
        // the known state is set last, on another thread
        JUnitUtil.waitFor(() -> a.getKnownState() == Turnout.THROWN, "set after the connection delay");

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
        JUnitUtil.initTimeProviderManager();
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
