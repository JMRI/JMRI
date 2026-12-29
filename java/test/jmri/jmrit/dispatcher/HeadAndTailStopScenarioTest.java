package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Trains of which only the head and the tail are detected, on the simulated
 * loop: from Line4 over the turnout Block West, 250 mm, into Main, 1200 mm. A
 * train longer than West leaves that showing empty between its two ends, and
 * occupied again as its tail comes in. It stops with all of it in Main, however
 * it is to stop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class HeadAndTailStopScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    @ParameterizedTest(name = "{0} mm, stops {1}")
    @CsvSource({"300, BLOCK", "600, BLOCK", "900, BLOCK", "300, PROFILE", "600, PROFILE", "900, PROFILE",
            "300, DISTANCE", "600, DISTANCE", "900, DISTANCE"})
    public void testEndsItsTrip(int lengthMm, String stop) throws Exception {
        TrainInfo info = info(lengthMm, "Main", start(), section("West", "Line4"), section("Main", "West"));
        info.setUseSpeedProfile(!"BLOCK".equals(stop));
        info.setStopBySpeedProfile(!"BLOCK".equals(stop));
        info.setStopBySpeedProfileAdjust(0.9f);
        if ("DISTANCE".equals(stop)) {
            info.setStopByDistanceMm(1000);
        }
        runToItsEnd(info);
    }

    /**
     * West and Main are one Section, so the Block it waits for is in the
     * Section it stops in.
     */
    @ParameterizedTest(name = "{0} mm")
    @ValueSource(ints = {300, 600, 900})
    public void testEndsItsTripInTheSecondBlockOfASection(int lengthMm) throws Exception {
        runToItsEnd(info(lengthMm, "Main", start(), s.section("West-Main", null, "West", "Main")));
    }

    /**
     * With Reverse at End, West is both behind the train and next: it turns
     * round once all of it is in Main, and comes back.
     */
    @ParameterizedTest(name = "{0} mm")
    @ValueSource(ints = {600, 800})
    public void testTurnsRound(int lengthMm) throws Exception {
        TrainInfo info = info(lengthMm, "Main", start(), section("West", "Line4"), section("Main", "West"));
        info.setReverseAtEnd(true);
        ActiveTrain at = s.run(info);
        s.waitFor(at::isTransitReversed, "turned round");
        assertAllInMain();
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "back again");
        s.waitForStop(at, train);
        assertTrue(!SimulationTestUtil.truth(train).getBlocks().contains(s.block("West")), "all of it in Line3 and Line4");
    }

    /**
     * The same back and forth, where West is also next as the train comes back
     * to its start.
     */
    @Test
    public void testBackAndForth() throws Exception {
        TrainInfo info = info(800, "Main", start(), section("West", "Line4"), section("Main", "West"));
        info.setReverseAtEnd(true);
        info.setResetWhenDone(true);
        info.setDelayedRestart(ActiveTrain.NODELAY);
        ActiveTrain at = s.run(info);
        for (int i = 0; i < 2; i++) {
            s.waitFor(at::isTransitReversed, "turned round in Main");
            assertAllInMain();
            s.waitFor(() -> !at.isTransitReversed(), "at its start again");
            assertTrue(!SimulationTestUtil.truth(train).getBlocks().contains(s.block("West")),
                    "all of it in Line3 and Line4");
        }
        at.setResetWhenDone(false);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip done");
    }

    /**
     * At a stopping sensor 920 mm into Main.
     */
    @Test
    public void testStopsAtItsSensor() throws Exception {
        Sensor sensor = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_STOP");
        set(sensor, Sensor.INACTIVE);
        Section main = section("Main", "West");
        main.setForwardStoppingSensorName(sensor.getSystemName());
        ActiveTrain at = s.run(info(900, "Main", start(), section("West", "Line4"), main));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && SimulationTestUtil.truth(train).getFrontPositionMm() >= 920, "at the sensor");
        set(sensor, Sensor.ACTIVE);
        s.waitForStop(at, train);
        assertAllInMain();
    }

    /**
     * It waits in Main while East has a wagon in it.
     */
    @Test
    public void testWaitsForItsNextSection() throws Exception {
        s.place("Wagon", SimulationTestLayouts.Loco.TANK, 100, "East", "Main", 200);
        ActiveTrain at = s.run(info(900, "Line1", start(), section("West", "Line4"), section("Main", "West"),
                section("East", "Main|Loop"), section("Line1", "East")));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertAllInMain();
    }

    private void runToItsEnd(TrainInfo info) {
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip done");
        s.waitForStop(at, train);
        assertAllInMain();
    }

    private void assertAllInMain() {
        assertEquals(List.of(s.block("Main")), SimulationTestUtil.truth(train).getBlocks(), "where the train stands");
    }

    private static void set(Sensor sensor, int state) {
        ThreadingUtil.runOnLayout(() -> {
            try {
                sensor.setKnownState(state);
            } catch (JmriException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Section start() {
        return s.section("Line3-4", null, "Line3", "Line4");
    }

    private Section section(String block, String from) {
        return s.section(block, from, block);
    }

    /** The train, in Line4, and its information. */
    private TrainInfo info(int lengthMm, String end, Section... sections) throws Exception {
        train = VirtualTrain.builder("Goods")
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build())
                .length(lengthMm).detection(Detection.headAndTail(60)).build();
        SimulationTestUtil.place(train, s.block("Line4"), s.block("Line3"), 400);
        s.waitFor(() -> s.block("Line4").getState() == Block.OCCUPIED, "train shown in Line4");
        s.dispatcher().setStoppingSpeedName("Medium");
        // the time allowed for a train to respond stops it that much sooner: none here
        s.dispatcher().setStopResponseTime(0);
        TrainInfo info = s.trainInfo(s.transit("Out", sections), DIESEL, lengthMm, "Line4", end);
        info.setTrainDetection(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        info.setMaxSpeed(0.6f);
        return info;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
