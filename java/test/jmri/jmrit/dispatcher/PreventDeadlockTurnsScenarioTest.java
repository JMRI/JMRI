package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Timebase;
import jmri.Transit;
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationLayoutBuilder;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * With Prevent Deadlock on, a train standing in the loop of
 * {@link SimulationTestLayouts#loopWithPassingLoop()} gets its turn while
 * another laps the layout, given track as far ahead as it can have; and a train
 * waiting at a terminus goes before the one that has just come in.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(150)
public class PreventDeadlockTurnsScenarioTest {

    @TempDir
    private File folder;
    private DispatcherScenario s;

    /**
     * Run a train round and round from Main, clockwise, and another from Loop,
     * and wait for the second to leave.
     */
    private void secondTrainGetsItsTurn(boolean sameWay) throws IOException, NamedBean.BadNameException {
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section loop = s.section("Loop", "West", "Loop");
        Section east = s.section("East", "Main|Loop", "East");
        Transit lapping = s.transit("Lapping", main, east, line1, line2, line3, line4, west, main);
        int r = Section.REVERSE;
        Transit waiting = sameWay ? s.transit("Waiting", loop, east, line1, line2, line3, line4, west, loop)
                : s.transit("Waiting", new int[]{r, r, r, r, r, r, r, r}, loop, west, line4, line3, line2, line1, east,
                        loop);
        DispatcherFrame df = s.dispatcher();
        df.setPreventDeadlock(true);
        ThreadingUtil.runOnGUI(() -> df.getAllocator().getAvoidance().setStarvedTime(3000));

        VirtualTrain first = s.place("Lapping", SimulationTestLayouts.Loco.DIESEL, 300, "Main", "West", 600);
        VirtualTrain second = s.place("Waiting", SimulationTestLayouts.Loco.TANK, 250, "Loop",
                sameWay ? "West" : "East", 600);
        run(lapping, SimulationTestLayouts.Loco.DIESEL, 300, "Main");
        s.waitFor(() -> SimulationTestUtil.truth(first).getFrontBlock() == s.block("Line1"), "the first train away");
        run(waiting, SimulationTestLayouts.Loco.TANK, 250, "Loop");

        s.waitFor(() -> SimulationTestUtil.truth(second).getFrontBlock() == s.block(sameWay ? "Line1" : "Line4"),
                "the second train gets its turn");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "and none meets another");
    }

    private void run(Transit t, SimulationTestLayouts.Loco loco, double length, String block) {
        TrainInfo info = s.trainInfo(t, loco, length, block, block);
        info.setResetWhenDone(true);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        s.run(info);
    }

    /**
     * Both go the same way: the Section the second wants is free each time the
     * first is past it, but the first has the track beyond.
     */
    @Test
    public void testFollowingATrainThatKeepsLapping() throws IOException, NamedBean.BadNameException {
        secondTrainGetsItsTurn(true);
    }

    /**
     * They go opposite ways: the first must be held in Main for the second to
     * get past it.
     */
    @Test
    public void testMeetingATrainThatKeepsLapping() throws IOException, NamedBean.BadNameException {
        secondTrainGetsItsTurn(false);
    }

    /**
     * Two trains go out over the same line and back, each to its own platform.
     * The one that comes in isn't given the way out again before it has turned
     * round, so the other, which has waited for it, goes first, without having
     * to wait so long that the first is held for it.
     */
    @Test
    public void testATrainComingInLetsTheWaitingOneGoFirst() throws IOException, NamedBean.BadNameException {
        s = new DispatcherScenario(folder, SimulationTestLayouts::terminus);
        Section platform1 = s.section("Platform1", "none", "Platform1");
        Section platform2 = s.section("Platform2", "none", "Platform2");
        Section throat = s.section("Throat", "Platform1|Platform2", "Throat");
        Section approach = s.section("Approach", "Throat", "Approach");
        Transit out1 = s.transit("Out1", platform1, throat, approach);
        Transit out2 = s.transit("Out2", platform2, throat, approach);
        DispatcherFrame df = s.dispatcher();
        df.setPreventDeadlock(true);
        ThreadingUtil.runOnGUI(() -> df.getAllocator().getAvoidance().setStarvedTime(1000000));

        VirtualTrain first = placeAtTheEnd("First", SimulationTestLayouts.Loco.DIESEL, 300, "Platform1", 600);
        VirtualTrain second = placeAtTheEnd("Second", SimulationTestLayouts.Loco.TANK, 250, "Platform2", 600);
        runOutAndBack(out1, SimulationTestLayouts.Loco.DIESEL, 300, "Platform1", "Approach");
        s.waitFor(() -> SimulationTestUtil.truth(first).getFrontBlock() == s.block("Throat"), "the first train away");
        runOutAndBack(out2, SimulationTestLayouts.Loco.TANK, 250, "Platform2", "Approach");
        s.waitFor(() -> SimulationTestUtil.truth(first).getBlocks().equals(List.of(s.block("Platform1"))),
                "the first train back");

        s.waitFor(() -> SimulationTestUtil.truth(first).getBlocks().contains(s.block("Throat"))
                || SimulationTestUtil.truth(second).getBlocks().contains(s.block("Throat")), "a train leaves");
        assertTrue(SimulationTestUtil.truth(second).getBlocks().contains(s.block("Throat")),
                "the second train goes next");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "and none meets another");
    }

    /**
     * A train stopped short on its way back, that never turns round, is given
     * its way out in the end, though nothing moves and the fast clock is stopped.
     */
    @Test
    public void testATrainStoppedOnItsWayBackIsNotKeptWaitingForGood() throws IOException, NamedBean.BadNameException {
        stoppedOnItsWayBack(false);
    }

    /** The same, with another train waiting for the line it stands on. */
    @Test
    public void testNorWithAnotherTrainWaiting() throws IOException, NamedBean.BadNameException {
        stoppedOnItsWayBack(true);
    }

    private void stoppedOnItsWayBack(boolean anotherWaits) throws IOException, NamedBean.BadNameException {
        s = new DispatcherScenario(folder, SimulationTestLayouts::terminus);
        Section platform1 = s.section("Platform1", "none", "Platform1");
        Section platform2 = s.section("Platform2", "none", "Platform2");
        Section throat = s.section("Throat", "Platform1|Platform2", "Throat");
        Section approach = s.section("Approach", "Throat", "Approach");
        Transit out1 = s.transit("Out1", platform1, throat, approach);
        Transit out2 = s.transit("Out2", platform2, throat, approach);
        DispatcherFrame df = s.dispatcher();
        df.setPreventDeadlock(true);
        ThreadingUtil.runOnGUI(() -> df.getAllocator().getAvoidance().setStarvedTime(5000));
        InstanceManager.getDefault(Timebase.class).setRun(false);

        placeAtTheEnd("First", SimulationTestLayouts.Loco.DIESEL, 300, "Platform1", 600);
        if (anotherWaits) {
            placeAtTheEnd("Second", SimulationTestLayouts.Loco.TANK, 250, "Platform2", 600);
        }
        runOutAndBack(out1, SimulationTestLayouts.Loco.DIESEL, 300, "Platform1", "Approach");
        ActiveTrain first = df.getActiveTrainsList().get(0);
        AutoActiveTrain driver = first.getAutoActiveTrain();
        s.waitFor(() -> first.isTransitReversed() && first.getLastAllocatedSection() == platform1
                && !driver.getAutoEngineer().isStopped(), "the first train on its way back");
        driver.setSpeedImmediate(0.0f);
        df.queueWaitForEmpty();
        if (anotherWaits) {
            df.queueScanOfAllocationRequests();
            df.queueWaitForEmpty();     // it is seen to stand before the other waits
            runOutAndBack(out2, SimulationTestLayouts.Loco.TANK, 250, "Platform2", "Approach");
        }
        DeadlockAvoidance avoidance = df.getAllocator().getAvoidance();
        assertFalse(avoidance.hasRun(first), "not given its way out yet");
        s.waitFor(() -> avoidance.hasRun(first), "the first train given its way out");
    }

    /**
     * A train that would just fit into its platform stops with its tail over
     * the turnout. While it comes to a stand there, a train from the other end
     * isn't given the line, as neither could then get past the other.
     */
    @Test
    public void testATailLeftOverTheTurnoutIsAllowedFor() throws IOException, NamedBean.BadNameException {
        s = new DispatcherScenario(folder, PreventDeadlockTurnsScenarioTest::twoPlatformsAtEachEnd);
        Section west1 = s.section("West1", "none", "West1");
        Section west2 = s.section("West2", "none", "West2");
        Section west = s.section("West", "West1|West2", "West");
        Section line1 = s.section("Line1", "West", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section east = s.section("East", "Line2", "East");
        Section east1 = s.section("East1", "East", "East1");
        Section east2 = s.section("East2", "East", "East2");
        Transit longWay = s.transit("Long", west1, west, line1, line2, east, east1);
        Transit shortWay = s.transit("Short", west2, west, line1, line2, east, east2);
        s.dispatcher().setPreventDeadlock(true);

        VirtualTrain tight = placeAtTheEnd("Tight", SimulationTestLayouts.Loco.DIESEL, 900, "West1", 1000);
        placeAtTheEnd("Short", SimulationTestLayouts.Loco.TANK, 250, "West2", 1000);
        runOutAndBack(longWay, SimulationTestLayouts.Loco.DIESEL, 900, "West1", "East1");
        s.waitFor(() -> SimulationTestUtil.truth(tight).getFrontBlock() == s.block("East1"), "the long train across");
        runOutAndBack(shortWay, SimulationTestLayouts.Loco.TANK, 250, "West2", "East2");

        s.waitFor(() -> SimulationTestUtil.truth(tight).getBlocks().equals(List.of(s.block("West1"))),
                "the long train back");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "and none meets another");
    }

    private static SimulationTestLayout twoPlatformsAtEachEnd() {
        SimulationLayoutBuilder b = new SimulationLayoutBuilder("Two platforms at each end");
        b.block("West1", 1200);
        b.block("West2", 1200);
        b.block("West", 300);
        b.block("Line1", 914);
        b.block("Line2", 914);
        b.block("East", 300);
        b.block("East1", 914);
        b.block("East2", 914);
        LayoutTurnout west = b.turnout("West", "West", false, 300, 300, 180);
        LayoutTurnout east = b.turnout("East", "East", true, 1000, 300, 0);
        b.track(west, HitPointType.TURNOUT_B, b.endBumper(50, 300), HitPointType.POS_POINT, "West1");
        b.track(west, HitPointType.TURNOUT_C, b.endBumper(50, 380), HitPointType.POS_POINT, "West2");
        PositionablePoint middle = b.anchor(650, 300);
        b.track(west, HitPointType.TURNOUT_A, middle, HitPointType.POS_POINT, "Line1");
        b.track(middle, HitPointType.POS_POINT, east, HitPointType.TURNOUT_A, "Line2");
        b.track(east, HitPointType.TURNOUT_B, b.endBumper(1300, 300), HitPointType.POS_POINT, "East1");
        b.track(east, HitPointType.TURNOUT_C, b.endBumper(1300, 380), HitPointType.POS_POINT, "East2");
        return b.build();
    }

    /*
     * A train at a platform, its rear towards the end of the track.
     */
    private VirtualTrain placeAtTheEnd(String name, SimulationTestLayouts.Loco loco, double length, String block,
            double frontMm) throws IOException {
        VirtualTrain t = VirtualTrain.builder(name)
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(loco)).length(200).build())
                .length(length).build();
        SimulationTestUtil.place(t, s.block(block), null, frontMm);
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, name + " shown in " + block);
        return t;
    }

    private void runOutAndBack(Transit t, SimulationTestLayouts.Loco loco, double length, String from, String to) {
        TrainInfo info = s.trainInfo(t, loco, length, from, to);
        info.setReverseAtEnd(true);
        info.setResetWhenDone(true);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        s.run(info);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        // the trains are still running, over Sections being released: stop that, and allocation, before they
        // are taken off the track
        DispatcherFrame df = s.dispatcher();
        ThreadingUtil.runOnGUI(() -> df.setAutoRelease(false));
        df.queueWaitForEmpty();
        ThreadingUtil.runOnGUI(() -> df.setAutoAllocate(false));
        s.dispose();
        JUnitUtil.tearDown();
    }
}
