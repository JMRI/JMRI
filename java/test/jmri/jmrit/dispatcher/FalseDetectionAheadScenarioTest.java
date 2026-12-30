package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JButton;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.SectionManager;
import jmri.Sensor;
import jmri.Transit;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.slf4j.event.Level;

/**
 * A Block further ahead of an automatic train than its next one that shows
 * occupied before the train gets to it, by a false detection, with Strict
 * Occupancy Checking off, which lets the train run on. On the simulated loop:
 * from Line2 through Line3 and Line4, in the same Section, and West to its
 * destination, Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class FalseDetectionAheadScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    private Transit out() throws NamedBean.BadNameException {
        return s.transit("Out", s.section("Line2-4", null, "Line2", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
    }

    private void falselyOccupied(String block) {
        SimulationTestUtil.layout().getFaults().phantom(s.block(block));
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, block + " shows occupied");
    }

    private void clear(String block) {
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block(block));
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.UNOCCUPIED, block + " shows clear");
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private void waitUntilUnderWay() {
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0, "under way");
    }

    /** The train's trip has ended, and it stands in Main. */
    private void assertEndsInMain(ActiveTrain at) {
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() == s.block("East"), "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), front(), "stands in its destination");
    }

    private void assertWarnedOnceAbout(String block, String from, String now) {
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessage(DIESEL.getId() + ": Block " + name(block) + " showed occupied before the train "
                + "came to it, from Block " + name(from) + ". The train is taken to be in Block " + name(now) + " now.");
        assertEquals(0, JUnitAppender.clearBacklog(Level.WARN), "nothing else to warn of");
    }

    /**
     * The train is followed through the Block, and its trip ends where it
     * should. Before, it was taken to be in the Block before for good, and ran
     * on through its destination and past the end of its route.
     */
    @ParameterizedTest(name = "{0}, {1} mm, before the start: {2}")
    @CsvSource({"TRAINDETECTION_WHOLETRAIN, 300, true, Line4", "TRAINDETECTION_WHOLETRAIN, 300, false, Line4",
        "TRAINDETECTION_WHOLETRAIN, 880, false, West", "TRAINDETECTION_HEADONLY, 300, false, Line4",
        "TRAINDETECTION_HEADANDTAIL, 300, false, Line4"})
    public void testFollowedThrough(ActiveTrain.TrainDetection detection, double lengthMm, boolean before, String now)
            throws Exception {
        Transit t = out();
        Detection simulated = Detection.entireTrain();
        if (detection == ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY) {
            simulated = Detection.headOnly();
        } else if (detection == ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL) {
            simulated = Detection.headAndTail(60);
        }
        train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL))
                .length(200).build()).length(lengthMm).detection(simulated).build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 690);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train shown");
        s.dispatcher().setUseStrictTrainTracking(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(t, DIESEL, lengthMm, "Line2", "Main");
        info.setTrainDetection(detection);
        if (detection == ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL) {
            // stopping as a Block empties, it would take the false detection behind it for its own tail
            stopByProfile(info);
        }
        if (before) {
            falselyOccupied("Line4");
        }
        ActiveTrain at = s.run(info);
        if (!before) {
            waitUntilUnderWay();
            falselyOccupied("Line4");
            assertTrue(front() == s.block("Line2") || front() == s.block("Line3"), "not in Line4 yet");
        }
        assertEndsInMain(at);
        assertWarnedOnceAbout("Line4", "Line3", now);
    }

    private String name(String block) {
        return s.block(block).getDisplayName(NamedBean.DisplayOptions.USERNAME_SYSTEMNAME);
    }

    private ActiveTrain run(boolean strict) throws NamedBean.BadNameException, IOException {
        return run(strict, 1.0f);
    }

    private ActiveTrain run(boolean strict, float maxSpeed) throws NamedBean.BadNameException, IOException {
        Transit t = s.transit("Out", s.section("Line3-4", null, "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        train = s.place("Goods", DIESEL, 300, "Line3", "Line2", 700);
        s.dispatcher().setUseStrictTrainTracking(strict);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line3", "Main");
        info.setMaxSpeed(Math.min(maxSpeed, info.getMaxSpeed()));
        return s.run(info);
    }

    /**
     * Followed through too where the Section it leaves is released before the
     * change of the Block it leaves is handled. The Section ahead, showing
     * occupied, counts as entered, so that can come first.
     */
    @Test
    public void testFollowedThoughTheSectionItLeavesIsReleasedFirst() throws Exception {
        Transit t = s.transit("On", s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        ActiveTrain at = runByProfile(t, "Main", "West", 900, "Line2");
        waitUntilUnderWay();
        falselyOccupied("Line1");
        s.waitFor(() -> front() == s.block("Line1"), "into Line1");
        AllocatedSection leaving = at.getAllocatedSectionList().stream()
                .filter(as -> as.getSection().containsBlock(s.block("East"))).findFirst().orElseThrow();
        // the train's Block changes are handled one after another: hold up those to come until the release
        AtomicBoolean releasedFirst = new AtomicBoolean();
        at.queueBlockStateChange(
                () -> releasedFirst.set(JUnitUtil.waitFor(() -> !at.isInAllocatedList(leaving))));
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() == s.block("Line3"), "trip ended");
        s.waitForStop(at, train);
        assertTrue(releasedFirst.get(), "Section it left was released first");
        assertEquals(s.block("Line2"), front(), "stands in its destination");
        assertWarnedOnceAbout("Line1", "East", "Line1");
    }

    /**
     * A false detection in the next Section but one that has gone before the
     * train is near it changes nothing. Before, the train stopped at the end
     * of the Section before it, and stood for good.
     */
    @Test
    public void testMomentaryDetectionFurtherAhead() throws Exception {
        ActiveTrain at = run(false);
        waitUntilUnderWay();
        falselyOccupied("Main");
        clear("Main");
        assertEndsInMain(at);
    }

    /**
     * A train waits for a Section ahead that shows occupied, and goes on when
     * it clears. Before, it stood for good.
     */
    @Test
    public void testWaitsForTheSectionAheadToClear() throws Exception {
        // slower: West is 250 mm long, and at the usual speed it stops 212 mm into it, so 0.2 s behind on a
        // busy computer took it on into Main
        ActiveTrain at = run(false, 0.3f);
        waitUntilUnderWay();
        falselyOccupied("Main");
        s.waitForStop(at, train);
        assertEquals(s.block("West"), front(), "waits in West");
        assertEquals(ActiveTrain.WAITING, at.getStatus(), "status");

        CountDownLatch told = new CountDownLatch(1);
        synchronized (at.getAutoActiveTrain()) {
            // the layout thread, which has the Section locked, must not wait for the train: the train may be waiting for
            // the Section
            clear("Main");
            ThreadingUtil.runOnLayoutEventually(told::countDown);
            JUnitUtil.waitFor(() -> told.getCount() == 0, "layout thread goes on");
        }
        assertEndsInMain(at);
    }

    /**
     * The very next Section shows occupied for a moment, while the train is
     * still in the one before, running or held by its operator.
     */
    @ParameterizedTest(name = "held {0}")
    @ValueSource(booleans = {false, true})
    public void testMomentaryDetectionInTheNextSection(boolean held) throws Exception {
        ActiveTrain at = run(false);
        waitUntilUnderWay();
        if (held) {
            press("StopButton");
            s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "held");
        }
        falselyOccupied("West");
        clear("West");
        assertTrue(front() == s.block("Line3") || front() == s.block("Line4"), "still in the Section before");
        if (held) {
            press("ResumeButton");
        }
        assertEndsInMain(at);
    }

    private static void press(String key) {
        JFrameOperator window = new JFrameOperator(Bundle.getMessage("TitleAutoTrains"));
        JButton button = JButtonOperator.waitJButton((java.awt.Container) window.getSource(), Bundle.getMessage(key),
                true, true);
        ThreadingUtil.runOnGUI(button::doClick);
    }

    /**
     * With Strict Occupancy Checking on, the default, the train is stopped at
     * once, as before.
     */
    @Test
    public void testStrictCheckingStopsTheTrain() throws Exception {
        ActiveTrain at = run(true);
        waitUntilUnderWay();
        falselyOccupied("West");
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped");
        s.waitForStop(at, train);
        assertEquals(s.block("Line3"), front(), "stands where it was");
        assertTrue(JUnitAppender.checkForMessageStartingWith(DIESEL.getId()) != null, "says why");
        JUnitAppender.clearBacklog();
    }

    /**
     * The same for a Block that shows occupied before the train is started: it
     * is stopped where it would otherwise be lost, no more than a Block on.
     */
    @Test
    public void testStrictCheckingStopsATrainStartedTowardsOne() throws Exception {
        Transit t = out();
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 690);
        s.dispatcher().setUseStrictTrainTracking(true);
        falselyOccupied("Line4");
        ActiveTrain at = s.run(s.trainInfo(t, DIESEL, 300, "Line2", "Main"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED || front() == s.block("Main"), "stopped");
        s.waitForStop(at, train);
        assertTrue(front() == s.block("Line4") || front() == s.block("West"), "stands in Line4 or West: " + front());
        assertTrue(JUnitAppender.checkForMessageStartingWith(DIESEL.getId()) != null, "says why");
        JUnitAppender.clearBacklog();
    }

    /**
     * Followed through on its way back too, after Reverse at End.
     */
    @Test
    public void testFollowedThroughOnItsWayBack() throws Exception {
        Transit t = s.transit("Out and back", s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        train = s.place("Goods", DIESEL, 300, "Line3", "Line2", 890);
        s.dispatcher().setUseStrictTrainTracking(false);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line3", "Main");
        stopByProfile(info);
        info.setReverseAtEnd(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.isTransitReversed() && at.getAllocatedSectionList().size() == 4,
                "turned back, with all of its way back allocated");
        falselyOccupied("Line4");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                || SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "trip ended");
        s.waitForStop(at, train);
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "back in Line3");
        assertFalse(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "and not past it");
        assertWarnedOnceAbout("Line4", "West", "Line4");
    }

    private ActiveTrain runByProfile(Transit t, String start, String from, double frontMm, String end)
            throws IOException {
        train = s.place("Goods", DIESEL, 300, start, from, frontMm);
        s.dispatcher().setUseStrictTrainTracking(false);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, start, end);
        stopByProfile(info);
        return s.run(info);
    }

    private static void stopByProfile(TrainInfo info) {
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopBySpeedProfileAdjust(0.9f);
        info.setMinReliableOperatingSpeed(0.1f);
    }

    /**
     * A ghost Block after the one that shows occupied is set for the train as
     * ever, and its trip ends beyond it.
     */
    @Test
    public void testGhostBlockAfterIt() throws Exception {
        s.block("West").setIsGhost(true);
        ActiveTrain at = runByProfile(out(), "Line2", "Line1", 690, "Main");
        waitUntilUnderWay();
        falselyOccupied("Line4");
        assertEndsInMain(at);
        assertWarnedOnceAbout("Line4", "Line3", "Line4");
    }

    /**
     * A ghost Block behind the train as a Block further ahead shows occupied.
     */
    @Test
    public void testGhostBlockBehindIt() throws Exception {
        s.block("West").setIsGhost(true);
        Transit t = s.transit("Round", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        ActiveTrain at = runByProfile(t, "Line4", "Line3", 690, "Line2");
        s.waitFor(() -> front() == s.block("Main"), "into Main");
        falselyOccupied("Line1");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() == s.block("Line3"), "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Line2"), front(), "stands in its destination");
        assertWarnedOnceAbout("Line1", "East", "Line1");
    }

    /**
     * A train that is already stopping isn't taken to be further on, as its
     * Block's own detection drops out: it stops no later for it.
     */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    public void testDropOutWhileStopping(boolean byDistance) throws Exception {
        Transit t = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3-4", null, "Line3", "Line4"));
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        s.dispatcher().setUseStrictTrainTracking(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line2", "Line4");
        if (byDistance) {
            info.setMinReliableOperatingSpeed(0.1f);
            info.setStopByDistanceMm(1200);
        }
        SimulationTestUtil.layout().getFaults().dropOut(s.block("Line3"), s.block("Line2"), 400, 500);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> front() == s.block("Line3"), "into Line3");
        falselyOccupied("Line4");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() == s.block("West"), "trip ended");
        s.waitForStop(at, train);
        double mm = SimulationTestUtil.truth(train).getFrontPositionMm() + (front() == s.block("Line4") ? 900 : 0);
        assertTrue(front() == s.block("Line3") || front() == s.block("Line4"), "in its Section: " + front());
        // by distance, 1200 mm; as Line3 empties, a train length into Line4 and what it takes to stop
        assertTrue(mm <= (byDistance ? 1300 : 1400), "stops no later: " + mm + " mm into its Section");
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        assertEquals(0, JUnitAppender.clearBacklog(Level.WARN), "nothing to warn of");
    }

    /** The Block's detector sees nothing for longer than any train takes to go through it. */
    private void seesNothing(String block) {
        Sensor sensor = s.block(block).getSensor();
        sensor.setUseDefaultTimerSettings(false);
        sensor.setSensorDebounceGoingActiveTimer(300000);
    }

    /**
     * A Block on the way doesn't see the train. The train is followed into the
     * one after it, and its trip ends where it should. Before, it was taken to
     * be in the Block before for good, and ran on through its destination and
     * round the layout.
     */
    @ParameterizedTest(name = "{0} sees nothing, {1} mm")
    @CsvSource({"Line3, 300, Line2, Line4", "West, 150, Line4, Main", "West, 600, Line4, Main"})
    public void testBlockThatDoesNotSeeTheTrain(String missed, double lengthMm, String from, String to) throws Exception {
        Transit t = out();
        train = s.place("Goods", DIESEL, lengthMm, "Line2", "Line1", 690);
        s.dispatcher().setUseStrictTrainTracking(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        seesNothing(missed);
        ActiveTrain at = s.run(s.trainInfo(t, DIESEL, lengthMm, "Line2", "Main"));
        assertEndsInMain(at);
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessage(DIESEL.getId() + ": Block " + name(missed) + " did not show occupied as the train"
                + " went through it, from Block " + name(from) + " to Block " + name(to) + ". Check its detector.");
        assertEquals(0, JUnitAppender.clearBacklog(Level.WARN), "nothing else to warn of");
    }

    /**
     * A Section none of whose Blocks saw the train is let go of once the train
     * must be clear of it by its length, not before.
     */
    @Test
    public void testSectionThatDoesNotSeeTheTrainIsReleased() throws Exception {
        Transit t = s.transit("On", s.section("Line3-4", null, "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1", "East", "Line1"));
        train = s.place("Goods", DIESEL, 300, "Line3", "Line2", 700);
        s.dispatcher().setUseStrictTrainTracking(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        seesNothing("West");
        ActiveTrain at = s.run(s.trainInfo(t, DIESEL, 300, "Line3", "Line1"));
        Section west = InstanceManager.getDefault(SectionManager.class).getSection("West");
        assertNotNull(west);
        s.waitFor(() -> front() == s.block("Main"), "into Main");
        assertTrue(west.getState() != Section.FREE, "held as the train goes through it");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() == s.block("Line2"), "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Line1"), front(), "stands in its destination");
        s.waitFor(() -> west.getState() == Section.FREE, "let go of");
        JUnitAppender.suppressMessagesContaining("may carry it past the end of Section");
        JUnitAppender.assertWarnMessageStartsWith(DIESEL.getId() + ": Block " + name("West") + " did not show occupied");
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
