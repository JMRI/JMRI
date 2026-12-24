package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * The Block ahead of a train showing occupied before the train can have
 * reached it, with Dispatcher's option Stop for a Block Ahead Occupied Too
 * Soon: a false detection, another train, and the operator resuming the
 * train while the Block still shows occupied.
 * <p>
 * Dispatcher runs a simulated 300 mm train, reckoning its position, round
 * the test loop from Line1 to stop 900 mm into Main. Line3 is 900 mm long;
 * what is put in the train's way is put there with its head 150 to 300 mm
 * into Line3, where it is reckoned too short of Line4 to be in it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class BlockAheadTooSoonScenarioTest {

    private DispatcherScenario s;
    private VirtualTrain train;
    private ActiveTrain at;

    /** The arithmetic: 30% faster than reckoned, and 150 mm further on. */
    @Test
    public void testTooSoon() {
        assertTrue(AutoActiveTrain.isTooSoon(300.0f, 900.0f), "300 mm reckoned could be 540 mm: short of 900");
        assertTrue(AutoActiveTrain.isTooSoon(570.0f, 900.0f), "570 mm could be 891 mm");
        assertFalse(AutoActiveTrain.isTooSoon(580.0f, 900.0f), "580 mm could be 904 mm: it may be there");
        assertFalse(AutoActiveTrain.isTooSoon(0.0f, 150.0f), "a Block no longer than the allowance: never too soon");
        assertFalse(AutoActiveTrain.isTooSoon(100.0f, 0.0f), "no length: not known");
    }

    /**
     * A false detection in Line4 with the train early in Line3. The train is
     * stopped, in Line3, and Dispatcher still has it there. When the false
     * detection clears it goes on, and stops in Main.
     */
    @Test
    public void testAFalseDetectionAheadStopsTheTrainUntilItClears() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        earlyInLine3();
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "the train is stopped for Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "and comes to a stand");
        assertEquals(s.block("Line3"), SimulationTestUtil.truth(train).getFrontBlock(), "still in Line3");
        assertEquals(s.block("Line3"), at.getAutoActiveTrain().getCurrentBlock(), "where Dispatcher still has it");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: stopped. Block Line4 (IBLine4) ahead shows occupied");

        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line4"));
        s.waitFor(() -> at.getStatus() != ActiveTrain.STOPPED, "the train goes on once Line4 is clear");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * A false detection in West, which is the train's next Section, with the
     * train early in Line4. The train is stopped in Line4, and Dispatcher
     * still has it there: in that Block, and in the Section it is in. When
     * the false detection clears it goes on, and stops in Main.
     */
    @Test
    public void testAFalseDetectionInTheNextSectionStopsTheTrainWhereItIs()
            throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 150.0, "the train early in Line4");
        assertTrue(SimulationTestUtil.truth(train).getFrontPositionMm() < 300.0,
                "its head no more than 300 mm in: " + SimulationTestUtil.truth(train).getFrontPositionMm());
        AutoActiveTrain aat = at.getAutoActiveTrain();
        assertEquals("Line3-4", aat.getCurrentAllocatedSection().getSection().getUserName(), "in Section Line3-4");
        SimulationTestUtil.layout().getFaults().phantom(s.block("West"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "the train is stopped for West");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "and comes to a stand");
        assertEquals(s.block("Line4"), SimulationTestUtil.truth(train).getFrontBlock(), "still in Line4");
        assertEquals(s.block("Line4"), aat.getCurrentBlock(), "where Dispatcher still has it");
        assertEquals("Line3-4", aat.getCurrentAllocatedSection().getSection().getUserName(),
                "and in Section Line3-4 still");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: stopped. Block West (IBWest) ahead shows occupied");

        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("West"));
        s.waitFor(() -> at.getStatus() != ActiveTrain.STOPPED, "the train goes on once West is clear");
        s.waitFor(() -> aat.getCurrentBlock() == s.block("West"), "Dispatcher has it in West when it gets there");
        assertEquals("West", aat.getCurrentAllocatedSection().getSection().getUserName(), "and in Section West");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * Another train put on the track in Line4 with the train early in
     * Line3. The train is stopped short of it: the two never meet. When the
     * other train is taken off, it goes on.
     */
    @Test
    public void testAnotherTrainAheadStopsTheTrain() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        earlyInLine3();
        VirtualTrain other = s.place("Other", SimulationTestLayouts.Loco.TANK, 150, "Line4", "Line3", 400);
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "the train is stopped for Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "and comes to a stand");
        assertEquals(s.block("Line3"), SimulationTestUtil.truth(train).getFrontBlock(), "still in Line3");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "the two have not met");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: stopped. Block Line4 (IBLine4) ahead shows occupied");

        ThreadingUtil.runOnLayout(() -> SimulationTestUtil.layout().remove(other));
        s.waitFor(() -> at.getStatus() != ActiveTrain.STOPPED, "the train goes on once Line4 is clear");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * The train stopped for Line4 is resumed with the Resume button of the
     * Auto Trains window while Line4 still shows occupied. The operator is
     * asked whether it is this train that is in Line4, and answers Yes: it
     * is taken to be in Line4, as it would have been without the option, and
     * runs on to Main.
     */
    @Test
    public void testResumedWithTheBlockStillOccupiedItIsTakenToBeInIt() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        earlyInLine3();
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "the train is stopped for Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "and comes to a stand");
        AutoActiveTrain aat = at.getAutoActiveTrain();
        assertEquals(s.block("Line3"), aat.getCurrentBlock(), "Dispatcher has it in Line3");
        assertEquals(s.block("Line4"), aat.getBlockAheadOccupiedTooSoon(), "and Line4 as occupied too soon");
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: stopped. Block Line4 (IBLine4) ahead shows occupied");

        resume(Bundle.getMessage("ButtonYes"));
        s.waitFor(() -> aat.getCurrentBlock() == s.block("Line4"), "taken to be in Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line4"));
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * The operator presses Resume while Line4 still shows occupied, and
     * answers No: something else is in Line4. The train stays stopped where
     * it is, and goes on by itself when Line4 clears.
     */
    @Test
    public void testResumeAnsweredNoLeavesTheTrainStopped() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        earlyInLine3();
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "the train is stopped for Line4");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "and comes to a stand");
        AutoActiveTrain aat = at.getAutoActiveTrain();
        JUnitAppender.assertWarnMessageStartsWith("SimDiesel: stopped. Block Line4 (IBLine4) ahead shows occupied");

        resume(Bundle.getMessage("ButtonNo"));
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "still stopped");
        assertEquals(s.block("Line3"), aat.getCurrentBlock(), "Dispatcher still has it in Line3");
        assertEquals(s.block("Line4"), aat.getBlockAheadOccupiedTooSoon(), "and Line4 as occupied too soon");
        assertEquals(0.0, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), "and it has not moved off");

        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line4"));
        s.waitFor(() -> at.getStatus() != ActiveTrain.STOPPED, "the train goes on once Line4 is clear");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * With nothing in its way the train's own arrivals are never taken for
     * anything else: it runs to Main without being stopped, and with no
     * warning.
     */
    @Test
    public void testItsOwnArrivalsAreNotStopped() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        runToMain();
        boolean[] stopped = {false};
        s.waitFor(() -> {
            stopped[0] |= at.getStatus() == ActiveTrain.STOPPED;
            return SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main");
        }, "train into Main");
        s.waitForStop(at, train);
        assertFalse(stopped[0], "never stopped on the way");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * West is a ghost Block: Dispatcher itself shows it occupied as the
     * train comes into Line4, long before the train can be in it. That is
     * not taken for something else: the train runs to Main without being
     * stopped.
     */
    @Test
    public void testAGhostBlockHeldForTheTrainDoesNotStopIt() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStopForBlockAheadTooSoon(true);
        s.block("West").setIsGhost(true);
        runToMain();
        boolean[] stopped = {false};
        boolean[] heldEarly = {false};
        s.waitFor(() -> {
            stopped[0] |= at.getStatus() == ActiveTrain.STOPPED;
            heldEarly[0] |= SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4")
                    && s.block("West").getState() == jmri.Block.OCCUPIED;
            return SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main");
        }, "train into Main");
        s.waitForStop(at, train);
        assertTrue(heldEarly[0], "West showed occupied while the train was still in Line4");
        assertFalse(stopped[0], "never stopped on the way");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
    }

    /**
     * Without the option a false detection ahead is taken as the train's own
     * head arriving, as before: Dispatcher has the train in Line4 while it
     * is still in Line3.
     */
    @Test
    public void testOffAFalseDetectionAheadIsTakenAsTheTrain() throws IOException, NamedBean.BadNameException {
        assertFalse(s.dispatcher().getStopForBlockAheadTooSoon(), "off unless chosen");
        runToMain();
        earlyInLine3();
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(() -> at.getAutoActiveTrain().getCurrentBlock() == s.block("Line4"), "Dispatcher has it in Line4");
        assertNotEquals(ActiveTrain.STOPPED, at.getStatus(), "and it runs on");
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line4"));
    }

    private void runToMain() throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        info.setStopByDistanceMm(900.0f);
        info.setReckonInBlock(true);
        at = s.run(info);
    }

    /**
     * Press the Resume button of the train in the Auto Trains window, and
     * answer its question about the Block ahead.
     *
     * @param answer the text of the button to answer with
     */
    private void resume(String answer) {
        Thread answering = JemmyUtil.createModalDialogOperatorThread(Bundle.getMessage("ResumeAutoButton"), answer);
        JFrameOperator autoTrains = new JFrameOperator(Bundle.getMessage("TitleAutoTrains"));
        new JButtonOperator(autoTrains, Bundle.getMessage("ResumeButton")).push();
        JUnitUtil.waitFor(() -> !answering.isAlive(), "the question about the Block ahead was answered");
    }

    private void earlyInLine3() {
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 150.0, "the train early in Line3");
        assertTrue(SimulationTestUtil.truth(train).getFrontPositionMm() < 300.0,
                "its head no more than 300 mm in: " + SimulationTestUtil.truth(train).getFrontPositionMm());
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
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
