package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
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
 * another laps the layout, given track as far ahead as it can have.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(150)
public class PreventDeadlockTurnsScenarioTest {

    private DispatcherScenario s;

    /**
     * Run a train round and round from Main, clockwise, and another from Loop,
     * and wait for the second to leave.
     */
    private void secondTrainGetsItsTurn(boolean sameWay) throws IOException, NamedBean.BadNameException {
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

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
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
