package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Timebase;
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
 * Trains that run their Transit again, or back, as the Activate New Train help
 * describes Reset When Done and Reverse at End, run on the simulated loop.
 * Each starts near the end of its Transit, so that what happens there comes
 * soon.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class ContinuousRunningScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;
    private Timebase clock;

    /**
     * Load a train that runs round the loop from Main back to Main, starting
     * in Line4, the last Section but two of its Transit.
     */
    private TrainInfo round() throws Exception {
        Section main = s.section("Main", "West", "Main");
        Transit round = s.transit("Round", main, s.section("East", "Main|Loop", "East"),
                s.section("Line1-3", null, "Line1", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), main);
        train = s.place("Goods", DIESEL, 300, "Line4", "Line3", 400);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(round, DIESEL, 300, "Line4", "Main");
        info.setStartBlockSeq(4);
        info.setResetWhenDone(true);
        return info;
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    /**
     * Reset When Done with no delay: as the train reaches the end of its
     * Transit it runs round it again, without stopping.
     */
    @Test
    public void testResetWhenDoneRunsRoundAgain() throws Exception {
        TrainInfo info = round();
        ScenarioSpeeds speeds = new ScenarioSpeeds(s, info);
        s.waitFor(() -> front() == s.block("Line1"), "on through Main and East into Line1");
        assertFalse(speeds.list().stream().anyMatch(x -> x.startsWith("0%")), "never told to stop: " + speeds.list());
        assertEquals(ActiveTrain.RUNNING, speeds.activeTrain().getStatus(), "status");
    }

    /**
     * Auto Restart unticked in the Active Trains table while the train runs:
     * it stops when it next reaches the end of its Transit.
     */
    @Test
    public void testAutoRestartUntickedEndsTheTrip() throws Exception {
        ActiveTrain at = s.run(round());
        ThreadingUtil.runOnGUI(() -> s.dispatcher().activeTrainsTableModel.setValueAt(false, 0,
                DispatcherFrame.ActiveTrainsTableModel.RESTARTCHECKBOX_COLUMN));
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), front(), "stands in Main");
    }

    /**
     * Unticked once it has been allocated Sections beyond the end of its
     * Transit, for its next round: it still ends its trip, as more of them are
     * allocated.
     */
    @Test
    public void testAutoRestartUntickedWithItsNextRoundAllocated() throws Exception {
        TrainInfo info = round();
        info.setAllocationMethod(ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getAllocatedSectionList().stream().anyMatch(as -> as.getSequence() == 3), "has Line1-3 beyond the end");
        ThreadingUtil.runOnGUI(() -> s.dispatcher().activeTrainsTableModel.setValueAt(false, 0,
                DispatcherFrame.ActiveTrainsTableModel.RESTARTCHECKBOX_COLUMN));
        s.waitFor(() -> front() == s.block("Main"), "into Main");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() != s.block("Main"), "trip ended");
        assertEquals(s.block("Main"), front(), "not on round again");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), front(), "stands in Main");
    }

    /**
     * Reset When Done with a delay in fast minutes: the train stands at the end
     * of its Transit for that time, then runs round again.
     */
    @Test
    public void testRestartsAfterItsDelay() throws Exception {
        TrainInfo info = round();
        info.setDelayedRestart(ActiveTrain.TIMEDDELAY);
        info.setRestartDelayMin(5);
        clock.setRate(60);
        clock.setRun(true);
        ScenarioSpeeds speeds = new ScenarioSpeeds(s, info);
        // the fast clock's time as the train is ready to run again, and as it does
        AtomicReference<Date> ready = new AtomicReference<>();
        AtomicReference<Date> off = new AtomicReference<>();
        speeds.activeTrain().addPropertyChangeListener(ActiveTrain.PROPERTY_STATUS, e -> {
            if (Integer.valueOf(ActiveTrain.READY).equals(e.getNewValue())) {
                ready.set(clock.getTime());
            } else if (Integer.valueOf(ActiveTrain.RUNNING).equals(e.getNewValue()) && ready.get() != null) {
                off.compareAndSet(null, clock.getTime());
            }
        });
        s.waitFor(() -> ready.get() != null, "ready to run again");
        s.waitFor(() -> front() == s.block("East"), "off again, into East");
        assertTrue(speeds.list().contains("0% after West unoccupied"), "stood at the end of its Transit: " + speeds.list());
        // it starts as the clock's minute changes, so up to a minute sooner
        double minutes = (off.get().getTime() - ready.get().getTime()) / 60000.0;
        assertTrue(minutes > 3.9, "not before its delay was up: " + minutes + " minutes");
    }

    /**
     * Reverse at End without Reset When Done: the train goes out to the end of
     * its Transit and back to the Section it started in, where its trip ends.
     */
    @Test
    public void testReverseAtEndGoesBackAndEnds() throws Exception {
        Transit out = s.transit("Out", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        train = s.place("Goods", DIESEL, 300, "Line4", "Line3", 500);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(out, DIESEL, 300, "Line4", "Main");
        info.setReverseAtEnd(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> front() == s.block("Main"), "out to Main");
        s.waitFor(at::isTransitReversed, "turned back");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        s.waitForStop(at, train);
        assertEquals(List.of(s.block("Line4")), SimulationTestUtil.truth(train).getBlocks(),
                "stands where it started");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        clock = InstanceManager.getDefault(Timebase.class);
        clock.setRun(false);
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        clock.setRun(false);
        s.dispose();
        JUnitUtil.tearDown();
    }
}
