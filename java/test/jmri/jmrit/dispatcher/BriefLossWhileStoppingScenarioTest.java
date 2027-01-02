package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

import jmri.Block;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.implementation.AbstractSensor;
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

/**
 * A train stopping in the last Block of its route, whose detector loses it
 * for a moment, as with a dirty wheel. It was stopped at once, short of where
 * it was to stop. It goes on with its stop unless it isn't seen again within
 * half a second.
 * <p>
 * Dispatcher runs a simulated train on the test loop, from Line4 through
 * West into Main, 1200 mm long.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class BriefLossWhileStoppingScenarioTest {

    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;
    private static final double LENGTH_MM = 300.0;
    // where the train's front is in Main as Main's detector loses it
    private static final double LOST_AT_MM = 60.0;

    private DispatcherScenario s;
    private VirtualTrain train;
    // the test means Dispatcher to lose the train, and say so
    private boolean lost;

    @Test
    public void testStopByDistance() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        lose(100);
        assertStopsAt(at, 900.0);
    }

    /** Reckoning: train tracking takes a Block that shows the train again as just entered. */
    @Test
    public void testStopByDistanceReckoning() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(info -> {
            byDistance(info);
            info.setReckonInBlock(true);
        });
        lose(400);
        assertStopsAt(at, 900.0);
    }

    /** The detector of the last Block loses the train just as its tail leaves the Block behind. */
    @Test
    public void testLostAsTheTailLeaves() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        loseMainAsWestEmpties();
        s.waitFor(() -> s.block("Main").getState() == Block.UNOCCUPIED, "lost in Main");
        seenAgainAfter(100);
        assertStopsAt(at, 900.0);
    }

    /**
     * A train told to stop as it enters the Block, for want of a way to tell
     * where it is, rolls on while its decoder slows it.
     */
    @Test
    public void testRollingToAStop() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(info -> info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY));
        lose(100);
        // where it stops with nothing lost
        assertStopsAt(at, 207.0);
    }

    /** The time allowed is for each loss: the first one's doesn't run out in the second. */
    @Test
    public void testLostTwice() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        lose(300);
        JUnitUtil.waitFor(100);
        lose(300);
        assertStopsAt(at, 900.0);
    }

    @Test
    public void testStopBySpeedProfile() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(info -> {
            info.setUseSpeedProfile(true);
            info.setStopBySpeedProfile(true);
        });
        lose(100);
        // where it stops with nothing lost
        assertStopsAt(at, 860.0);
    }

    @Test
    public void testStopAtStoppingSensor() throws IOException, NamedBean.BadNameException {
        Sensor stop = jmri.InstanceManager.getDefault(SensorManager.class).provideSensor("ISSTOP");
        ActiveTrain at = runIntoMain(info -> {
            Section main = Objects.requireNonNull(
                    jmri.InstanceManager.getDefault(jmri.SectionManager.class).getSection("Main"));
            main.setForwardStoppingSensorName("ISSTOP");
            main.setReverseStoppingSensorName("ISSTOP");
            info.setUseSpeedProfile(true);
            info.setUseStopSensor(true);
        });
        lose(100);
        s.waitFor(() -> frontMm() >= 900.0, "train to its stopping sensor");
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) stop).setOwnState(Sensor.ACTIVE));
        assertStopsAt(at, 900.0);
    }

    /** The train stops as its tail leaves West. */
    @Test
    public void testStopAsBlockBehindEmpties() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(info -> { });
        lose(100);
        assertStopsAt(at, LENGTH_MM);
    }

    /**
     * Seen again just as the time runs out, the change to occupied waiting
     * behind that: the train was taken to have come into Main anew, and ran
     * past its stopping point by as far as it already was in it.
     */
    @Test
    public void testSeenAgainAsTheTimeRunsOut() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        s.waitFor(() -> frontMm() > 200.0, "further into Main");
        ThreadingUtil.runOnLayout(() -> setMain(Sensor.INACTIVE));
        CountDownLatch lostKnown = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        at.queueBlockStateChange(() -> { // after Main's change; what comes later waits for this
            lostKnown.countDown();
            JUnitUtil.waitFor(() -> goOn.getCount() == 0, "let go on");
        });
        JUnitUtil.waitFor(() -> lostKnown.getCount() == 0, "Main's change dealt with");
        seenAgainAfter(AutoActiveTrain.LOSS_ALLOWED_MS + 100);
        goOn.countDown();
        assertStopsAt(at, 900.0);
    }

    /** Not seen again in time: stopped, long before its stopping point. */
    @Test
    public void testLostForLonger() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        lost = true;
        lose(1500);
        s.waitForStop(at, train);
        assertTrue(frontMm() < 400.0, "stopped " + Math.round(frontMm()) + " mm into Main");
    }

    /** A train lifted off the track is taken as lost. */
    @Test
    public void testLiftedOff() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runIntoMain(this::byDistance);
        s.waitFor(() -> frontMm() > LENGTH_MM + 60.0, "train all in Main");
        lost = true;
        ThreadingUtil.runOnLayout(() -> SimulationTestUtil.layout().remove(train));
        // shown as STOPPED, or as DONE once that ends its trip
        JUnitUtil.waitFor(() -> at.getStatus() != ActiveTrain.RUNNING, "stopped as lost");
    }

    /** On its way, with the next Block its own: it goes on, to the end of its trip. */
    @Test
    public void testLostOnItsWay() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runThroughMain();
        lose(300);
        s.waitForStop(at, train);
        assertEquals(s.block("Line1"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Line1");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /** At a slow speed a dirty patch takes longer to cross: it goes on. */
    @Test
    public void testLostOnItsWaySlowly() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runThroughMain(0.1f); // about 45 mm/s
        lose(900);
        JUnitUtil.waitFor(300);
        assertEquals(ActiveTrain.RUNNING, at.getStatus());
        assertTrue(SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "still running");
    }

    /**
     * On its way, in the middle of its route, the detector of its head's Block
     * loses it for a moment just as its tail leaves the Block behind, whose
     * change comes first: it goes on.
     */
    @Test
    public void testLostOnItsWayAsTheTailLeaves() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runToLine1();
        loseMainAsWestEmpties();
        waitForLostInMain();
        seenAgainAfter(300);
        s.waitForStop(at, train);
        assertEquals(s.block("Line1"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Line1");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /** The same, but the head's Block loses it a moment before the tail leaves. */
    @Test
    public void testLostOnItsWayJustBeforeTheTailLeaves() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runToLine1();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && frontMm() > LENGTH_MM - 30.0, "tail about to leave West");
        lose(300);
        s.waitForStop(at, train);
        assertEquals(s.block("Line1"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Line1");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /** Lost as its tail left, and not seen again in time: stopped as lost, within the same half second. */
    @Test
    public void testLostOnItsWayAsTheTailLeavesForLonger() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runToLine1();
        loseMainAsWestEmpties();
        waitForLostInMain();
        double lostAt = frontMm();
        lost = true;
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped as lost");
        double most = SimulationTestUtil.truth(train).getSpeedMmPerSecond()
                * (AutoActiveTrain.LOSS_ALLOWED_MS + 500) / 1000.0 + 50.0;
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stands");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        assertTrue(frontMm() - lostAt < Math.max(most, 400.0), "ran on " + Math.round(frontMm() - lostAt) + " mm");
    }

    /**
     * The head's Block lost it for longer than is allowed before the tail
     * leaves the one behind: stopped as soon as that shows it no more.
     */
    @Test
    public void testLostOnItsWayLongBeforeTheTailLeaves() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runToLine1();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && frontMm() > 20.0, "into Main");
        long[] when = new long[2];
        lost = true;
        ThreadingUtil.runOnLayout(() -> {
            setMain(Sensor.INACTIVE);
            s.block("West").addPropertyChangeListener(Block.PROPERTY_STATE, e -> when[0] = System.nanoTime());
            at.addPropertyChangeListener(ActiveTrain.PROPERTY_STATUS, e -> when[1] = System.nanoTime());
        });
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED && when[1] != 0, "stopped as lost");
        assertEquals(Block.UNOCCUPIED, s.block("West").getState());
        // it takes some ms; being let go on would take the whole of the time allowed
        assertTrue(when[1] - when[0] < AutoActiveTrain.LOSS_ALLOWED_MS * 1_000_000L,
                "stopped " + (when[1] - when[0]) / 1_000_000L + " ms after West emptied");
    }

    /** On its way, and not seen again in time: stopped as lost. */
    @Test
    public void testLostOnItsWayForLonger() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runThroughMain();
        lost = true;
        lose(1500);
        assertEquals(ActiveTrain.STOPPED, at.getStatus());
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * Standing in Main for want of East, a train may draw too little current
     * for the detector to see. It is seen again as it moves off, and goes on.
     */
    @Test
    public void testLostWhileStanding() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = waitInMain();
        ThreadingUtil.runOnLayout(() -> setMain(Sensor.INACTIVE));
        long since = System.nanoTime();
        JUnitUtil.waitFor(() -> System.nanoTime() - since >= 1_000_000_000L, "lost for a second");
        assertEquals(ActiveTrain.WAITING, at.getStatus(), "still waiting");
        double stoodAt = frontMm();
        setEast(Sensor.INACTIVE);
        s.waitFor(() -> frontMm() > stoodAt + 5.0, "moves off");
        ThreadingUtil.runOnLayout(() -> setMain(Sensor.ACTIVE));
        s.waitForStop(at, train);
        assertEquals(s.block("Line1"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Line1");
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    /** Lifted off as it stood waiting: lost once it should have moved off and been seen. */
    @Test
    public void testLiftedOffWhileStanding() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = waitInMain();
        ThreadingUtil.runOnLayout(() -> SimulationTestUtil.layout().remove(train));
        s.waitFor(() -> s.block("Main").getState() == Block.UNOCCUPIED, "gone");
        lost = true;
        setEast(Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped as lost");
    }

    /** Run a train on its way to Line1 into Main, where it waits for East. */
    private ActiveTrain waitInMain() throws IOException, NamedBean.BadNameException {
        setEast(Sensor.ACTIVE);
        ActiveTrain at = runToLine1();
        s.waitFor(() -> at.getStatus() == ActiveTrain.WAITING
                && SimulationTestUtil.truth(train).getBlocks().equals(java.util.List.of(s.block("Main")))
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "waiting in Main");
        return at;
    }

    private void setEast(int state) {
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) Objects.requireNonNull(s.block("East").getSensor()))
                .setOwnState(state));
    }

    /** Run a train on its way to Line1 into Main, until only Main shows it. */
    private ActiveTrain runThroughMain() throws IOException, NamedBean.BadNameException {
        return runThroughMain(0.6f);
    }

    private ActiveTrain runThroughMain(float speed) throws IOException, NamedBean.BadNameException {
        ActiveTrain at = runToLine1(speed);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().equals(java.util.List.of(s.block("Main")))
                && s.block("West").getState() == Block.UNOCCUPIED && frontMm() > LENGTH_MM + LOST_AT_MM,
                "train all in Main");
        return at;
    }

    private ActiveTrain runToLine1() throws IOException, NamedBean.BadNameException {
        return runToLine1(0.6f);
    }

    private ActiveTrain runToLine1(float speed) throws IOException, NamedBean.BadNameException {
        s.dispatcher().setUseStrictTrainTracking(true);
        train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, LENGTH_MM, "Line4", "Line3", 400);
        TrainInfo info = s.trainInfo(s.transit("To Line1", s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"),
                s.section("East", "Main", "East"), s.section("Line1", "East", "Line1")),
                SimulationTestLayouts.Loco.DIESEL, LENGTH_MM, "Line4", "Line1");
        info.setMaxSpeed(speed);
        return s.run(info);
    }

    private void byDistance(TrainInfo info) {
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopByDistanceMm(900.0f);
    }

    /** Run a train to the last Block of its route, until its front is a little way in. */
    private ActiveTrain runIntoMain(Consumer<TrainInfo> stop) throws IOException, NamedBean.BadNameException {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, LENGTH_MM, "Line4", "Line3", 400);
        TrainInfo info = s.trainInfo(s.transit("To Main", line4, west, main), SimulationTestLayouts.Loco.DIESEL,
                LENGTH_MM, "Line4", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN);
        info.setMaxSpeed(0.6f);
        stop.accept(info);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main") && frontMm() > LOST_AT_MM,
                "train into Main");
        return at;
    }

    private double frontMm() {
        return SimulationTestUtil.truth(train).getFrontPositionMm();
    }

    private void waitForLostInMain() {
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && s.block("West").getState() == Block.UNOCCUPIED && s.block("Main").getState() == Block.UNOCCUPIED,
                "lost in Main");
    }

    /** Main's detector loses the train as West empties, whose change is dealt with first. */
    private void loseMainAsWestEmpties() {
        ThreadingUtil.runOnLayout(() -> Objects.requireNonNull(s.block("West").getSensor())
                .addPropertyChangeListener(Sensor.PROPERTY_KNOWN_STATE, e -> {
                    if (Integer.valueOf(Sensor.INACTIVE).equals(e.getNewValue())) {
                        setMain(Sensor.INACTIVE);
                    }
                }));
    }

    /** Main's detector loses the train for so long. */
    private void lose(int ms) {
        ThreadingUtil.runOnLayout(() -> setMain(Sensor.INACTIVE));
        seenAgainAfter(ms);
    }

    private void seenAgainAfter(int ms) {
        long lost = System.nanoTime();
        // by the clock: JUnitUtil.waitFor(ms) can take more than twice as long on Windows
        JUnitUtil.waitFor(() -> System.nanoTime() - lost >= ms * 1_000_000L, "lost for " + ms + " ms");
        ThreadingUtil.runOnLayout(() -> setMain(Sensor.ACTIVE));
    }

    private void setMain(int state) {
        ((AbstractSensor) Objects.requireNonNull(s.block("Main").getSensor())).setOwnState(state);
    }

    private void assertStopsAt(ActiveTrain at, double mm) {
        s.waitForStop(at, train);
        // a Block shown as entered afresh sets train tracking's own reckoning back to its start, until the tail leaves West
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        assertEquals(mm, frontMm(), ALLOWED_MM, "stopped so far into Main");
        assertEquals(ActiveTrain.DONE, at.getStatus());
        assertEquals(Block.OCCUPIED, s.block("Main").getState());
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
        if (lost) {
            assertTrue(JUnitAppender.suppressMessagesContaining("disappeared leaving block",
                    "train has no occupied section") > 0, "said to be lost");
        }
        JUnitUtil.tearDown();
    }
}
