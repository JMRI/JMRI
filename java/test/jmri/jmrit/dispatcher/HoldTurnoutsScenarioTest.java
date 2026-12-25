package jmri.jmrit.dispatcher;

import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.Turnout;
import jmri.implementation.AbstractTurnout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dispatcher's Hold Turnouts in Allocated Sections, with a simulated train run
 * over a turnout of the passing loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class HoldTurnoutsScenarioTest {

    private DispatcherScenario s;
    private Section west;
    private Turnout turnout;
    private VirtualTrain train;
    private TrainInfo info;

    private void prepareTrain() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line3, line4, west, main);
        train = s.place("Up", loco, 200, "Line3", "Line2", 600);
        info = s.trainInfo(t, loco, 200, "Line3", "Main");
        turnout = s.layout().turnout("West");
    }

    private void command(int position) {
        ThreadingUtil.runOnLayout(() -> turnout.setCommandedState(position));
    }

    @Test
    public void testTurnoutCantBeChangedUnderTheTrain() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = s.run(info);
        s.waitFor(() -> west.getState() == Section.FORWARD && turnout.isLocked(), "West allocated, its turnout held");
        command(Turnout.THROWN);
        assertEquals(Turnout.CLOSED, turnout.getCommandedState(), "refused");
        JUnitAppender.assertWarnMessageStartingWith("Turnout " + turnout.getDisplayName() + " not set Thrown");

        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        s.waitFor(() -> west.getState() == Section.FREE, "West released behind it");
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "free again");
        s.waitForStop(at, train);
    }

    private ActiveTrain runUntilHeld() {
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getMode() == ActiveTrain.AUTOMATIC && SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0,
                "running");
        s.waitFor(() -> west.getState() == Section.FORWARD && turnout.isLocked(), "West allocated, its turnout held");
        return at;
    }

    private void resume(ActiveTrain at) {
        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().resumeAutomaticRunning());
    }

    private void assertNotResumed(ActiveTrain at, String why) {
        JUnitAppender.assertWarnMessage("Not resumed: " + Bundle.getMessage("NotRunAgainMessage", at.getTrainName(),
                turnout.getDisplayName(), InstanceManager.turnoutManagerInstance().getClosedText(), why)
                .replace('\n', ' '));
        JDialogOperator window = new JDialogOperator(Bundle.getMessage("NotRunAgainTitle"));
        new JButtonOperator(window, 0).doClick();
        window.waitClosed();
        assertEquals(ActiveTrain.WORKING, at.getStatus(), "left with its engineer");
    }

    /**
     * An engineer who takes the train over to switch cars can change the
     * turnouts of its Sections; they are set for the train again, and held,
     * before Dispatcher drives it on.
     */
    @Test
    public void testNotHeldWhileAnEngineerWorks() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = runUntilHeld();
        at.getAutoActiveTrain().initiateWorking();
        assertEquals(ActiveTrain.WORKING, at.getStatus());
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "changed from a panel");
        // a cab changes it
        ThreadingUtil.runOnLayout(() -> ((AbstractTurnout) turnout).newKnownState(Turnout.CLOSED));
        JUnitUtil.waitFor(100);
        assertEquals(Turnout.CLOSED, turnout.getKnownState(), "left as the cab set it");
        command(Turnout.THROWN);

        resume(at);
        s.waitFor(() -> turnout.isLocked(), "held again as Dispatcher takes over");
        assertEquals(Turnout.CLOSED, turnout.getKnownState(), "set for the train again");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        s.waitForStop(at, train);
    }

    /** A train is not driven on over a turnout something else has locked: that is said. */
    @Test
    public void testNotResumedOverATurnoutLockedTheOtherWay() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = runUntilHeld();
        at.getAutoActiveTrain().initiateWorking();
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        Object yard = "the yard";
        ThreadingUtil.runOnLayout(() -> turnout.lock(yard, Turnout.THROWN));
        resume(at);
        assertNotResumed(at, Bundle.getMessage("TurnoutLockedBy", yard));

        ThreadingUtil.runOnLayout(() -> turnout.unlock(yard));
        resume(at);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        s.waitForStop(at, train);
    }

    /** Nor over one that something stands on. */
    @Test
    public void testNotResumedOverATurnoutOccupiedTheOtherWay() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        s.dispatcher().setUseStrictTrainTracking(false); // or what stands there is taken for a lost train
        ActiveTrain at = runUntilHeld();
        at.getAutoActiveTrain().initiateWorking();
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        ThreadingUtil.runOnLayout(() -> s.block("West").setState(Block.OCCUPIED));
        resume(at);
        assertNotResumed(at, Bundle.getMessage("TurnoutBlockOccupied", s.block("West").getDisplayName()));
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "not moved under it");
    }

    /** With a person driving it, and its turnout thrown the other way, to be 4 s in coming back. */
    private ActiveTrain takenOver(boolean working) {
        ActiveTrain at = runUntilHeld();
        if (working) {
            at.getAutoActiveTrain().initiateWorking();
        } else {
            pressInAutoTrains("ToManualButton");
        }
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        ThreadingUtil.runOnLayout(() -> turnout.setFeedbackMode(Turnout.DELAYED));
        return at;
    }

    private static void pressInAutoTrains(String button) {
        new JButtonOperator(new JFrameOperator(Bundle.getMessage("TitleAutoTrains")), Bundle.getMessage(button))
                .doClick();
    }

    private void runAgain(ActiveTrain at, boolean working) {
        if (working) {
            resume(at);
        } else {
            pressInAutoTrains("ToAutoButton");
        }
    }

    private void waitForTurnoutToMove() {
        s.waitFor(() -> turnout.getKnownState() == Turnout.CLOSED, "the turnout has moved");
    }

    private void assertStaysWhereItIs(ActiveTrain at) {
        JUnitUtil.waitFor(2000); // longer than it takes to get a throttle and start
        assertEquals(0.0, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), "stands still");
        assertTrue(at.getAutoActiveTrain().getThrottle() == null
                || at.getAutoActiveTrain().getThrottle().getSpeedSetting() <= 0.0f, "its throttle at stop");
    }

    /** Terminated while its turnouts move: it isn't started once they have. */
    @ParameterizedTest(name = "with its engineer {0}")
    @ValueSource(booleans = {true, false})
    public void testTerminatedWhileItsTurnoutsMove(boolean working) throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = takenOver(working);
        runAgain(at, working);
        JUnitUtil.waitFor(600);
        assertNotEquals(Turnout.CLOSED, turnout.getKnownState(), "still moving");
        s.dispatcher().terminateActiveTrain(at, true, false);
        waitForTurnoutToMove();
        assertStaysWhereItIs(at);
        assertFalse(turnout.isLocked(), "nothing held");
    }

    /** Terminated just after that, before it has its throttle. */
    @Test
    public void testTerminatedBeforeItHasItsThrottle() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = runUntilHeld();
        at.getAutoActiveTrain().initiateWorking();
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        resume(at);
        JUnitUtil.waitFor(100);
        s.dispatcher().terminateActiveTrain(at, true, false);
        assertStaysWhereItIs(at);
    }

    /** Stop pressed while its turnouts move: it stays stopped. */
    @Test
    public void testStopPressedWhileItsTurnoutsMove() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = takenOver(false);
        runAgain(at, false);
        pressInAutoTrains("StopButton");
        assertEquals(ActiveTrain.STOPPED, at.getStatus());
        waitForTurnoutToMove();
        assertStaysWhereItIs(at);
        assertEquals(ActiveTrain.STOPPED, at.getStatus());
    }

    /** Asked for twice: it is run again once. And Dispatcher's window, closed meanwhile, is only hidden. */
    @Test
    public void testAskedTwiceAndWindowClosedWhileItsTurnoutsMove() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = takenOver(true);
        runAgain(at, true);
        runAgain(at, true);
        ThreadingUtil.runOnGUI(() -> s.dispatcher().dispatchEvent(
                new WindowEvent(s.dispatcher(), WindowEvent.WINDOW_CLOSING)));
        waitForTurnoutToMove();
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        assertTrue(s.dispatcher().getActiveTrainsList().contains(at), "still Dispatcher's");
        s.waitForStop(at, train);
    }

    /** Dispatcher disposed of while its turnouts move: nothing starts the train. */
    @Test
    public void testDispatcherGoneWhileItsTurnoutsMove() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = takenOver(true);
        runAgain(at, true);
        ThreadingUtil.runOnGUI(() -> s.dispatcher().dispose());
        waitForTurnoutToMove();
        assertStaysWhereItIs(at);
    }

    /** Taken over with To Manual, a train lets go of its turnouts; To Auto sets and holds them again. */
    @Test
    public void testNotHeldWhileInManual() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = runUntilHeld();
        JFrameOperator window = new JFrameOperator(Bundle.getMessage("TitleAutoTrains"));
        new JButtonOperator(window, Bundle.getMessage("ToManualButton")).doClick();
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "changed from a panel");

        new JButtonOperator(window, Bundle.getMessage("ToAutoButton")).doClick();
        s.waitFor(() -> turnout.isLocked(), "held again");
        assertEquals(Turnout.CLOSED, turnout.getKnownState(), "set for the train again");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        s.waitForStop(at, train);
    }

    /** Nor are they held for a train run without Auto Run. */
    @Test
    public void testNotHeldForATrainRunByHand() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        info.setAutoRun(false);
        s.run(info);
        s.waitFor(() -> west.getState() == Section.FORWARD, "West allocated");
        JUnitUtil.waitFor(100);
        command(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "changed from a panel");
    }

    @Test
    public void testWaitsForATurnoutLockedTheOtherWay() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        command(Turnout.THROWN);
        Object yard = "the yard";
        ThreadingUtil.runOnLayout(() -> turnout.lock(yard, Turnout.THROWN));
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getWaitingFor() != null && at.getWaitingFor().contains(turnout.getDisplayName()),
                "says which turnout it waits for");
        assertEquals(Section.FREE, west.getState(), "not sent over a turnout set against it");

        ThreadingUtil.runOnLayout(() -> turnout.unlock(yard));
        s.waitFor(() -> west.getState() == Section.FORWARD, "allocated once it is unlocked");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "and runs on into Main");
        s.waitForStop(at, train);
    }

    @Test
    public void testTurnedOff() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        s.dispatcher().setHoldTurnouts(false);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> west.getState() == Section.FORWARD, "West allocated");
        assertFalse(turnout.isLocked(), "nothing held");
        s.waitForStop(at, train);
    }

    @Test
    public void testOptionIsSaved() throws Exception {
        DispatcherFrame d = s.dispatcher();
        assertTrue(d.getHoldTurnouts(), "on by default");
        OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
        d.setHoldTurnouts(false);
        options.writeDispatcherOptions(d);
        d.setHoldTurnouts(true);
        options.readDispatcherOptions(d);
        assertFalse(d.getHoldTurnouts(), "off when saved off");

        d.setHoldTurnouts(true);
        options.writeDispatcherOptions(d);
        d.setHoldTurnouts(false);
        options.readDispatcherOptions(d);
        assertTrue(d.getHoldTurnouts(), "on when saved on");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
