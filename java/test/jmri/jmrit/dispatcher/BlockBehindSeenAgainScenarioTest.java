package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.Transit;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A train stopping by distance in the last Block of its route, when a Block
 * behind goes occupied: as more of a train detected at its head and tail
 * comes into it, or as a detector sees the train again after losing it for
 * a moment. There is no next Block in the last one, and any Block that went
 * occupied then was taken as entered by the head: the stop was planned
 * afresh from the start of the Block behind, and the train ran on past its
 * stopping point and off the end of its route.
 * <p>
 * Dispatcher runs a simulated train on the test loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class BlockBehindSeenAgainScenarioTest {

    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;

    private DispatcherScenario s;

    /**
     * Nothing is wrong here: a 600 mm train detected at its head and tail
     * goes through West, 250 mm long, into Main. West empties as the loco
     * leaves it, and shows occupied again as the tail comes in, with the head
     * 350 mm into Main, in the same Section, where it stops after 900 mm.
     */
    @Test
    public void testHeadAndTail() throws IOException, NamedBean.BadNameException {
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section westMain = s.section("West-Main", "Line4", "West", "Main");
        VirtualTrain train = headAndTail();
        SimulationTestUtil.place(train, s.block("Line3"), s.block("Line2"), 700);
        JUnitUtil.waitFor(() -> s.block("Line3").getState() == Block.OCCUPIED, "shown in Line3");
        ActiveTrain at = run(s.transit("To Main", line34, westMain), 600,
                ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL, "Line3", "Main", 1150.0f, false);
        assertStops(at, train, "Main", 900.0);
    }

    /** The Block behind lost for a moment is in the Section the trip ends in. */
    @Test
    public void testLostInTheSameSection() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Main", "West", 400);
        ActiveTrain at = run(toLine2(), 300, ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Main", "Line2",
                1400.0f, false);
        loseWhenIn("Line1", train, "Line2", 60);
        assertStops(at, train, "Line2", 500.0);
    }

    /**
     * The Block behind shows occupied for a moment once the tail has left it.
     * As it emptied again, the tail was taken to be just leaving it.
     */
    @Test
    public void testShownAfterTheTailLeft() throws IOException, NamedBean.BadNameException {
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section westMain = s.section("West-Main", "Line4", "West", "Main");
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line3", 400);
        ActiveTrain at = run(s.transit("To Main", line34, westMain), 300,
                ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Line4", "Main", 1150.0f, false);
        waitUntilIn(train, "Main", 600);
        showFor100Ms("West", Sensor.ACTIVE, Sensor.INACTIVE);
        assertStops(at, train, "Main", 900.0);
    }

    /**
     * The Block behind lost for a moment is in the Section before, not
     * released yet, as the train is still in the one before that too.
     */
    @Test
    public void testLostInTheSectionBefore() throws IOException, NamedBean.BadNameException {
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 500, "Line3", "Line2", 700);
        ActiveTrain at = run(s.transit("To Main", line34, west, main), 500,
                ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Line3", "Main", 900.0f, false);
        loseWhenIn("West", train, "Main", 60);
        assertStops(at, train, "Main", 900.0);
        assertEquals(s.block("Main"), at.getAutoActiveTrain().getCurrentBlock(), "where Dispatcher has its head");
    }

    /**
     * A train that turns round in the last Block goes into the Block behind
     * it, which must still be taken as entered: it comes back and ends its
     * trip where it began.
     */
    @Test
    public void testTurnedRound() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 100, "Main", "West", 900);
        ActiveTrain at = run(toLine2(), 100, ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Main", "Line2",
                1100.0f, true);
        s.waitFor(() -> at.isTransitReversed(), "turned round");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().equals(List.of(s.block("Main"))), "back in Main");
        s.waitForStop(at, train);
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "ended where it began");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /**
     * The Block the tail is in, West, loses it just before the tail leaves, and
     * that was taken for the tail leaving. It leaves with the head 500 mm into
     * Main, and the train stops after 800 mm: it stopped up to 76 mm short.
     */
    @ParameterizedTest(name = "for {0} ms from {1} mm")
    @CsvSource({"100, 420", "400, 410"})
    public void testLostJustBeforeTheTailLeaves(int ms, double lostAtMm) throws Exception {
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section westMain = s.section("West-Main", "Line4", "West", "Main");
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 500, "Line4", "Line3", 500);
        ActiveTrain at = run(s.transit("To Main", line34, westMain), 500,
                ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Line4", "Main", 1050.0f, false);
        waitUntilIn(train, "Main", lostAtMm);
        showFor("West", Sensor.INACTIVE, Sensor.ACTIVE, ms);
        assertStops(at, train, "Main", 800.0);
    }

    /**
     * The Block behind lost for a moment is the one the train started in,
     * which its head was not seen to enter. Its Section is still allocated:
     * Auto Release is off.
     */
    @Test
    public void testLostWhereItStarted() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setAutoRelease(false);
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section westMain = s.section("West-Main", "Line4", "West", "Main");
        VirtualTrain train = headAndTail();
        SimulationTestUtil.place(train, s.block("Line4"), s.block("Line3"), 500);
        JUnitUtil.waitFor(() -> s.block("Line4").getState() == Block.OCCUPIED, "shown in Line4");
        ActiveTrain at = run(s.transit("To Main", line34, westMain), 600,
                ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL, "Line4", "Main", 1150.0f, false);
        loseWhenIn("Line4", train, "Main", 100);
        assertStops(at, train, "Main", 900.0);
    }

    /**
     * As above where the train turned round at the end of its Transit, as it
     * comes back to end its trip where it began.
     */
    @Test
    public void testShownWhereItTurnedRound() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 100, "Main", "West", 900);
        ActiveTrain at = s.run(thereAndBack());
        s.waitFor(() -> at.isTransitReversed(), "turned round");
        goInto("Main", at, train, "Line2");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "ended where it began");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /** As above where it turned round back at its start, as it runs out again. */
    @Test
    public void testShownWhereItStartedAgain() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 100, "Main", "West", 900);
        TrainInfo info = thereAndBack();
        info.setResetWhenDone(true);
        info.setDelayedRestart(ActiveTrain.NODELAY);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.isTransitReversed(), "turned round at the end");
        double stopped = SimulationTestUtil.truth(train).getFrontPositionMm();
        s.waitFor(() -> !at.isTransitReversed(), "turned round at its start");
        goInto("Line2", at, train, "Main");
        s.waitFor(() -> at.isTransitReversed(), "turned round at the end again");
        assertEquals(s.block("Line2"), SimulationTestUtil.truth(train).getFrontBlock(), "where it turned round");
        assertEquals(stopped, SimulationTestUtil.truth(train).getFrontPositionMm(), ALLOWED_MM,
                "where it stopped with nothing shown");
    }

    private TrainInfo thereAndBack() throws IOException, NamedBean.BadNameException {
        return trainInfo(toLine2(), 100,
                ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN, "Main", "Line2", 1100.0f, true);
    }

    /**
     * Follow the train, now turned round, into the last Block of its way, and
     * show the one it set out from occupied for a moment. The Section of that
     * one is kept: Auto Release is off from here on.
     */
    private void goInto(String last, ActiveTrain at, VirtualTrain train, String from) {
        s.dispatcher().setAutoRelease(false);
        waitUntilIn(train, last, -1);
        showFor100Ms(from, Sensor.ACTIVE, Sensor.INACTIVE);
        JUnitUtil.waitFor(200); // for Dispatcher to deal with it
        assertEquals(s.block(last), Objects.requireNonNull(at.getAutoActiveTrain()).getCurrentBlock(),
                "where Dispatcher has its head");
    }

    /** A train of 600 mm, its loco 200 mm long, detected at its head and tail. */
    private static VirtualTrain headAndTail() throws IOException {
        return VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL)).length(200).build())
                .length(600).detection(Detection.headAndTail(50)).build();
    }

    private Transit toLine2() throws NamedBean.BadNameException {
        return s.transit("To Line2", s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1-2", null, "Line1", "Line2"));
    }

    private ActiveTrain run(Transit t, double lengthMm, ActiveTrain.TrainDetection detection, String start, String last,
            float distanceMm, boolean turn) throws IOException {
        return s.run(trainInfo(t, lengthMm, detection, start, last, distanceMm, turn));
    }

    private TrainInfo trainInfo(Transit t, double lengthMm, ActiveTrain.TrainDetection detection, String start,
            String last, float distanceMm, boolean turn) throws IOException {
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, lengthMm, start, last);
        info.setTrainDetection(detection);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        info.setStopByDistanceMm(distanceMm);
        info.setReverseAtEnd(turn);
        return info;
    }

    /** With the train's front so far into a Block, a Block's detector loses the train for a tenth of a second. */
    private void loseWhenIn(String lost, VirtualTrain train, String in, double mm) {
        waitUntilIn(train, in, mm);
        showFor100Ms(lost, Sensor.INACTIVE, Sensor.ACTIVE);
    }

    private void waitUntilIn(VirtualTrain train, String in, double mm) {
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block(in)
                && SimulationTestUtil.truth(train).getFrontPositionMm() > mm, "train into " + in);
    }

    private void showFor100Ms(String block, int wrong, int right) {
        showFor(block, wrong, right, 100);
    }

    private void showFor(String block, int wrong, int right, int ms) {
        Sensor sensor = Objects.requireNonNull(s.block(block).getSensor());
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) sensor).setOwnState(wrong));
        long start = System.nanoTime();
        // by the clock: JUnitUtil.waitFor(ms) can take more than twice as long on Windows
        JUnitUtil.waitFor(() -> System.nanoTime() - start >= ms * 1_000_000L, "for " + ms + " ms");
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) sensor).setOwnState(right));
    }

    private void assertStops(ActiveTrain at, VirtualTrain train, String last, double mm) {
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block(last), "train into " + last);
        s.waitForStop(at, train);
        assertEquals(s.block(last), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in " + last);
        // a Block showing empty early makes the train look shorter than it is
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
        double past = SimulationTestUtil.truth(train).getFrontPositionMm() - mm;
        assertTrue(Math.abs(past) < ALLOWED_MM, "stopped " + Math.round(past) + " mm past its stopping point");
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
        s.dispose();
        JUnitUtil.tearDown();
    }
}
