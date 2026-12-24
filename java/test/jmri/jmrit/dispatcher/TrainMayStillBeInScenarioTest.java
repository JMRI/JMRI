package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Transit;
import jmri.TransitSection;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Dispatcher keeps off track a train may still be in, though it reads empty,
 * and off a manual train's, also where it looks further than the next
 * Section. Simulated trains on
 * {@link SimulationTestLayouts#loopWithPassingLoop()}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class TrainMayStillBeInScenarioTest {

    private DispatcherScenario s;
    private DccThrottle throttle;

    /**
     * With Hold Blocks a Train May Still Be In on: a train 700 mm long of
     * which detection sees only the loco has ended its trip, and Dispatcher
     * has let go of all its track. Its loco stands in Line3 and the rest of it
     * in Line2, which reads empty. Another of Dispatcher's trains, in Line1,
     * isn't sent into it: it waits, and says what for. Once the first train
     * has been driven clear, the second goes on.
     */
    @Test
    public void testNotSentIntoTheTailOfATrainThatHasEndedItsTrip() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainHolds.class).setEnabled(true);
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit first = s.transit("First", line2, line3);
        Transit second = s.transit("Second", line1, line2);

        VirtualTrain long1 = headOnly("Long", SimulationTestLayouts.Loco.TANK, 700, "Line2", "Line1", 650);
        TrainInfo info = s.trainInfo(first, SimulationTestLayouts.Loco.TANK, 700, "Line2", "Line3");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        info.setMinReliableOperatingSpeed(0.1f);
        info.setStopByDistanceMm(350); // clear of Line2 with its loco, not with the rest
        ActiveTrain at1 = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(long1).getFrontBlock() == s.block("Line3"), "the long train into Line3");
        s.waitForStop(at1, long1);
        TrainRecord record = at1.getTrainRecord();
        ThreadingUtil.runOnLayout(() -> s.dispatcher().terminateActiveTrain(at1, true, false));
        s.waitFor(() -> line2.getState() == Section.FREE && line3.getState() == Section.FREE, "its Sections let go of");
        assertTrue(SimulationTestUtil.truth(long1).getBlocks().contains(s.block("Line2")),
                "the rest of it still in Line2: " + SimulationTestUtil.truth(long1).getBlocks());
        assertEquals(Block.UNOCCUPIED, s.block("Line2").getState(), "which reads empty");

        VirtualTrain train2 = s.place("Following", SimulationTestLayouts.Loco.DIESEL, 200, "Line1", "East", 400);
        ActiveTrain at2 = s.run(s.trainInfo(second, SimulationTestLayouts.Loco.DIESEL, 200, "Line1", "Line2"));
        s.waitFor(() -> at2.getWaitingFor() != null, "it says what it waits for");
        assertTrue(at2.getWaitingFor().contains("Line2") && at2.getWaitingFor().contains(record.getName()),
                at2.getWaitingFor());
        JUnitUtil.waitFor(1500);
        assertEquals(Section.FREE, line2.getState(), "Line2 is not given to it: " + s.events());
        assertEquals(0.0, SimulationTestUtil.truth(train2).getSpeedMmPerSecond(), 0.0001, "it waits in Line1");

        // driven on by hand, 700 mm and more into Line3 and beyond, the long train leaves Line2
        throttle = SimulationTestUtil.throttle(SimulationTestLayouts.Loco.TANK.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(long1).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(long1).getFrontPositionMm() > 200.0, "the long train on into Line4");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(train2).getFrontBlock() == s.block("Line2"), "the second goes on");
        s.waitForStop(at2, train2);
        assertNull(at2.getWaitingFor(), "it waits for nothing now");
        assertFalse(SimulationTestUtil.truth(train2).isCrashed() || SimulationTestUtil.truth(long1).isCrashed(),
                "no collision: " + s.events());
    }

    /**
     * A train's own tail doesn't hold it back: 700 mm long, detected at its
     * loco only, it runs from Line1 to Line3 and back again to Line1 (Reverse
     * at End) with Hold Blocks a Train May Still Be In on, while Blocks behind
     * its loco may still hold part of it.
     */
    @Test
    public void testATrainsOwnTailDoesNotHoldItBack() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainHolds.class).setEnabled(true);
        Section line1 = s.section("Line1", "East", "Line1");
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit there = s.transit("There and back", line1, line2, line3);
        VirtualTrain train = headOnly("Long", SimulationTestLayouts.Loco.TANK, 700, "Line1", "East", 850);
        TrainInfo info = s.trainInfo(there, SimulationTestLayouts.Loco.TANK, 700, "Line1", "Line3");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        info.setReverseAtEnd(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3"), "there, into Line3");
        s.waitFor(() -> s.block("Line1").getState() == Block.UNOCCUPIED, "its loco well away from Line1");
        s.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "back, its loco into Line1");
        s.waitForStop(at, train);
        assertFalse(SimulationTestUtil.truth(train).isCrashed(), "" + s.events());
    }

    /**
     * With Prevent Deadlock a train is given track from one place it can
     * stop to the next, or not at all. A manual train's loco stands in East
     * and its stock in Main, which reads empty and which it holds. A train in
     * Line4 whose way is West, 250 mm long, then Main isn't given West alone,
     * where it couldn't stop: it waits in Line4. Once the manual train has
     * gone, it runs on to Main.
     */
    @Test
    public void testPreventDeadlockLooksForManualTrainsBeyondTheNextSection()
            throws IOException, NamedBean.BadNameException {
        VirtualTrain manualTrain = manualTrainWithItsStockInMain();
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line4, west, main);
        VirtualTrain train = s.place("Auto", SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line3", 500);
        s.dispatcher().setPreventDeadlock(true);
        ActiveTrain at = s.run(s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Main"));
        s.waitFor(() -> at.getWaitingFor() != null, "it says what it waits for");
        assertTrue(at.getWaitingFor().contains("Main")
                && at.getWaitingFor().contains(SimulationTestLayouts.Loco.TANK.getId()), at.getWaitingFor());
        JUnitUtil.waitFor(1500);
        assertEquals(Section.FREE, west.getState(), "West alone is not given to it: " + s.events());
        assertEquals(s.block("Line4"), SimulationTestUtil.truth(train).getFrontBlock(), "it waits in Line4");

        throttle.setSpeedSetting(0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "the train goes on to Main");
        assertFalse(SimulationTestUtil.truth(manualTrain).getBlocks().contains(s.block("Main")), "which is clear");
        throttle.setSpeedSetting(0.0f);
        s.waitForStop(at, train);
        assertNull(at.getWaitingFor(), "it waits for nothing now");
        assertFalse(SimulationTestUtil.truth(train).isCrashed(), "no collision: " + s.events());
    }

    /**
     * Where a Transit has a choice of Sections, a free one that nothing else
     * holds is taken before one another train holds: the manual train's stock
     * is in Main, which reads empty, so Dispatcher's train goes into the loop.
     */
    @Test
    public void testTakesTheAlternateAManualTrainDoesNotHold() throws IOException, NamedBean.BadNameException {
        manualTrainWithItsStockInMain();
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section loop = s.section("Loop", "West", "Loop");
        Section east = s.section("East", "Main|Loop", "East");
        Transit t = s.transit("Up", line4, west, main);
        t.addTransitSection(new TransitSection(loop, 3, Section.FORWARD, true));
        t.addTransitSection(new TransitSection(east, 4, Section.FORWARD));
        VirtualTrain train = s.place("Auto", SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line3", 500);
        ActiveTrain at = s.run(s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "East"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Loop"), "it goes into the loop");
        s.waitForStop(at, train);
        assertEquals(Section.FREE, main.getState(), "Main was never its to have");
        assertFalse(SimulationTestUtil.truth(train).isCrashed(), "no collision: " + s.events());
    }

    /**
     * A manual train 700 mm long, of which detection sees only the loco,
     * driven from Main into East and stopped there. Manual Trains Hold Track
     * as They Go is on, so it holds Main too, though that reads empty.
     */
    private VirtualTrain manualTrainWithItsStockInMain() throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        VirtualTrain train = headOnly("Manual", loco, 700, "Main", "West", 1150);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.setDetection(TrainRecord.Detection.HEAD_ONLY);
            record.setLength(TrainRecord.LengthSource.ENTERED, 700.0);
            record.place(List.of(s.block("Main")), true);
        });
        throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.3f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East")
                && SimulationTestUtil.truth(train).getFrontPositionMm() >= 140.0, "its loco into East");
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped there");
        assertEquals(s.block("East"), SimulationTestUtil.truth(train).getFrontBlock());
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "its stock in Main");
        s.waitFor(() -> s.block("Main").getState() == Block.UNOCCUPIED, "which reads empty");
        s.waitFor(() -> InstanceManager.getDefault(jmri.implementation.ManualTrainHolds.class).getHeld(record)
                .equals(java.util.Set.of(s.block("East"), s.block("Main"))), "and which it holds");
        return train;
    }

    /** Place a train that detection sees only the loco of. */
    private VirtualTrain headOnly(String name, SimulationTestLayouts.Loco loco, double lengthMm, String block,
            String from, double frontMm) throws IOException {
        VirtualTrain t = VirtualTrain.builder(name)
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(loco)).length(120).build())
                .length(lengthMm).detection(Detection.headOnly()).build();
        SimulationTestUtil.place(t, s.block(block), s.block(from), frontMm);
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, name + " shown in " + block);
        return t;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        if (throttle != null) {
            throttle.setSpeedSetting(0.0f);
            InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        }
        // both stop listening only when turned off
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        if (InstanceManager.containsDefault(TrainHolds.class)) {
            InstanceManager.getDefault(TrainHolds.class).setEnabled(false);
        }
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
