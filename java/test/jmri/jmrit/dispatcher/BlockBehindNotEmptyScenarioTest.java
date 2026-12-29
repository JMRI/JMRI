package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train to be stopped as the Block behind it empties is stopped before it
 * leaves its Section where that Block never does. Run on the simulated loop,
 * from Line4 through West, 250 mm long, to Main, 1200 mm, where its trip ends.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class BlockBehindNotEmptyScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain goods;
    private ActiveTrain at;
    private double fasterPercent = 0; // than the loco's speed profile gives

    private boolean isFrontIn(String block) {
        return SimulationTestUtil.truth(goods).getFrontBlock() == s.block(block);
    }

    private void runToMain(double lengthMm, boolean headAndTail, boolean useSpeedProfile) throws Exception {
        run(s.transit("To Main", s.section("Line3-4", null, "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main")),
                "Line3", "Line4", "Main", lengthMm, headAndTail, useSpeedProfile);
    }

    private void run(jmri.Transit transit, String behindStart, String start, String end, double lengthMm,
            boolean headAndTail, boolean useSpeedProfile) throws Exception {
        VirtualTrain.Builder b = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build()).length(lengthMm)
                .speedFactorPercent(fasterPercent);
        if (headAndTail) {
            b.detection(Detection.headAndTail(60));
        }
        goods = b.build();
        SimulationTestUtil.place(goods, s.block(start), s.block(behindStart), 600);
        JUnitUtil.waitFor(() -> s.block(start).getState() == Block.OCCUPIED, "train shown in " + start);
        s.dispatcher().setStoppingSpeedName("Slow"); // 31%, to be quicker about it
        TrainInfo info = s.trainInfo(transit, DIESEL, lengthMm, start, end);
        info.setMaxSpeed(0.5f);
        info.setUseSpeedProfile(useSpeedProfile);
        if (headAndTail) {
            info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL);
        }
        at = s.run(info);
    }

    /** @return true if the train stands, or has run on through East */
    private boolean isStandingOrGone() {
        return isFrontIn("Line1") || (at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0);
    }

    /**
     * West's detector sticks as the train goes through it. By its speed profile,
     * it is stopped before the end of Main.
     */
    @Test
    public void testBlockBehindSticks() throws Exception {
        runToMain(300, false, true);
        s.waitFor(() -> isFrontIn("West"), "in West");
        SimulationTestUtil.layout().getFaults().phantom(s.block("West"));
        s.waitFor(this::isStandingOrGone, "stopped");
        assertTrue(isFrontIn("Main"), "its front stands in Main");
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: Block West (IBWest) behind the train has not emptied");
    }

    /**
     * With only head and tail detected, Line4, two Blocks behind, is taken for
     * the train's tail as it sticks. A train that doesn't use a speed profile is
     * stopped as its front enters East, the Block beyond Main.
     */
    @Test
    public void testBlockFurtherBehindSticks() throws Exception {
        runToMain(300, true, false);
        s.waitFor(() -> isFrontIn("West"), "in West");
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(this::isStandingOrGone, "stopped");
        assertTrue(isFrontIn("East"), "its front stands in East");
        // 126 mm/s when it is stopped, from which its decoder takes it on about 65 mm
        assertTrue(SimulationTestUtil.truth(goods).getFrontPositionMm() < 100, "only just in East, "
                + SimulationTestUtil.truth(goods).getFrontPositionMm() + " mm");
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: Block Line4 (IBLine4) behind the train has not emptied");
    }

    /**
     * A train nearly as long as Main, with another standing just beyond it, is
     * stopped as West empties, not before: not even where it runs a tenth slower
     * than its speed profile gives, so that it is reckoned to be further on.
     */
    @Test
    public void testTrainAsLongAsTheSection() throws Exception {
        s.place("Other", SimulationTestLayouts.Loco.TANK, 100, "East", "Main", 230);
        fasterPercent = -10;
        runToMain(1100, false, true);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "stopped");
        SimulationTruth.TrainTruth t = SimulationTestUtil.truth(goods);
        assertEquals(java.util.Set.of(s.block("Main")), java.util.Set.copyOf(t.getBlocks()), "the Blocks it stands in");
        assertNull(JUnitAppender.checkForMessageStartingWith("SimDiesel: Block "), "no word of a Block that didn't empty");
    }

    /**
     * A train driven by hand comes into East, beyond Main, as the train is
     * stopping in Main with its rear still in West. It is the other train that
     * is in East, and Dispatcher's train goes on until West empties. It was
     * taken to have run past its stop, and was stopped where it was.
     */
    @Test
    public void testAnotherTrainDrivenIntoTheBlockBeyond() throws Exception {
        VirtualTrain other = placeDrivenByHand();
        runToMain(700, false, true);
        s.waitFor(() -> isFrontIn("Main"), "into Main");
        throttle.setSpeedSetting(0.6f);
        s.waitFor(() -> s.block("East").getState() == Block.OCCUPIED, "the other into East");
        throttle.setSpeedSetting(-1.0f);
        SimulationTruth.TrainTruth t = SimulationTestUtil.truth(goods);
        assertTrue(t.getFrontPositionMm() < 700, "its rear still in West, " + t.getFrontPositionMm() + " mm into Main");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(java.util.Set.of(s.block("Main")),
                java.util.Set.copyOf(SimulationTestUtil.truth(goods).getBlocks()), "the Blocks it stands in");
        assertEquals(s.block("East"), SimulationTestUtil.truth(other).getFrontBlock(), "where the other is");
        assertNull(JUnitAppender.checkForMessageStartingWith("SimDiesel: Block "), "no word of a Block that didn't empty");
    }

    /**
     * The train runs past Main as Line4 sticks, into East, with one driven by
     * hand standing next to East, in Line1: it is still stopped.
     */
    @Test
    public void testRunsPastWithAnotherTrainByTheBlockBeyond() throws Exception {
        placeDrivenByHand();
        runToMain(300, true, false);
        s.waitFor(() -> isFrontIn("West"), "in West");
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(this::isStandingOrGone, "stopped");
        assertTrue(isFrontIn("East"), "its front stands in East");
        assertTrue(SimulationTestUtil.truth(goods).getFrontPositionMm() < 100, "only just in East, "
                + SimulationTestUtil.truth(goods).getFrontPositionMm() + " mm");
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: Block Line4 (IBLine4) behind the train has not emptied");
    }

    private DccThrottle throttle;

    /** Place a train in Line1, facing East, that is driven by a throttle and followed by train tracking. */
    private VirtualTrain placeDrivenByHand() throws Exception {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.SHUNTER;
        VirtualTrain train = s.place("Other", loco, 100, "Line1", "Line2", 850);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Other");
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block("Line1")), true);
        });
        throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        return train;
    }

    /**
     * The first Block of the Section it stops in has not been given a length, so
     * nothing is reckoned: it is stopped as that Block empties, in the next.
     */
    @Test
    public void testBlockWithNoLength() throws Exception {
        run(s.transit("To Line4", s.section("Line2", "Line1", "Line2"), s.section("Line3-4", null, "Line3", "Line4")),
                "Line1", "Line2", "Line4", 300, false, true);
        s.block("Line3").setLength(0);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(java.util.Set.of(s.block("Line4")),
                java.util.Set.copyOf(SimulationTestUtil.truth(goods).getBlocks()), "the Blocks it stands in");
        assertNull(JUnitAppender.checkForMessageStartingWith("SimDiesel: Block "), "no word of a Block that didn't empty");
    }

    /**
     * West's sensor has a delay of 10 seconds going inactive, in which a train that
     * doesn't use a speed profile would run on into East: it is stopped in Main,
     * as West's detector shows that its tail has left it.
     */
    @Test
    public void testBlockBehindHasDelay() throws Exception {
        s.block("West").getSensor().setSensorDebounceGoingInActiveTimer(10000);
        runToMain(300, false, false);
        s.waitFor(this::isStandingOrGone, "stopped");
        assertEquals(java.util.Set.of(s.block("Main")),
                java.util.Set.copyOf(SimulationTestUtil.truth(goods).getBlocks()), "the Blocks it stands in");
        assertNull(JUnitAppender.checkForMessageStartingWith("SimDiesel: Block "), "no word of a Block that didn't empty");
    }

    /**
     * The same, with only its head and tail detected: West shows nothing between
     * the two, and Line4, where its tail is then, has the delay too. It is
     * stopped once its tail has left West, not as its head does.
     */
    @Test
    public void testBlockBehindHasDelayHeadAndTail() throws Exception {
        s.block("West").getSensor().setSensorDebounceGoingInActiveTimer(10000);
        s.block("Line4").getSensor().setSensorDebounceGoingInActiveTimer(10000);
        runToMain(500, true, false);
        s.waitFor(this::isStandingOrGone, "stopped");
        assertEquals(java.util.Set.of(s.block("Main")),
                java.util.Set.copyOf(SimulationTestUtil.truth(goods).getBlocks()), "the Blocks it stands in");
        assertNull(JUnitAppender.checkForMessageStartingWith("SimDiesel: Block "), "no word of a Block that didn't empty");
    }

    /**
     * With a delay of 10 seconds, a flicker of West's detector as the train goes
     * through does not stop it: it is stopped with its tail clear of West.
     */
    @Test
    public void testBlockBehindHasDelayAndFlickers() throws Exception {
        s.block("West").getSensor().setSensorDebounceGoingInActiveTimer(10000);
        runToMain(300, false, false);
        s.waitFor(() -> isFrontIn("Main"), "in Main");
        jmri.implementation.AbstractSensor west = (jmri.implementation.AbstractSensor) s.block("West").getSensor();
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            west.setOwnState(jmri.Sensor.INACTIVE);
            west.setOwnState(jmri.Sensor.ACTIVE);
        });
        s.waitFor(this::isStandingOrGone, "stopped");
        assertEquals(java.util.Set.of(s.block("Main")),
                java.util.Set.copyOf(SimulationTestUtil.truth(goods).getBlocks()), "the Blocks it stands in");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        if (throttle != null) {
            throttle.setSpeedSetting(0.0f);
            InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        }
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
