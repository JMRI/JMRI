package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SensorManager;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A train of 1000 mm runs back and forth on the simulated loop between Line2
 * and Main. It turns back in Main with its other end two Sections behind, in
 * Line4: it comes back through those it stands in already, and goes on running.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class BackAndForthLongTrainScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final int LENGTH_MM = 1000;
    private int length = LENGTH_MM;

    private DispatcherScenario s;
    private VirtualTrain train;

    /**
     * As it comes back it stands in several Sections, and Dispatcher does not
     * follow its head through them. Each is released as the train leaves it,
     * so it can go out again, and signals going to stop behind it don't stop
     * it.
     */
    @ParameterizedTest(name = "signals {0}, reckoned stop {1}, strict {2}")
    @CsvSource({"heads, false, true", "masts, true, false", "none, true, true"})
    public void testReturnsThreeTimes(String signals, boolean reckoned, boolean strict) throws Exception {
        s.dispatcher().setUseStrictTrainTracking(strict);
        ActiveTrain at = run(signals, reckoned);
        for (int i = 1; i <= 3; i++) {
            returns(at, i);
        }
    }

    /**
     * A train of 900 mm turns back in Main standing in Main and West only: it
     * has left Line4, which is released, and allocated again for its way back,
     * so Dispatcher follows its head back to Line2. There it stands in Line3 as
     * well, beyond the signal out of Line2, which is at stop for the train
     * itself: its head is in Line3, and it sets off again. The train of 1000 mm
     * does the same when it stops a little late in Main.
     */
    @ParameterizedTest(name = "signals {0}")
    @ValueSource(strings = {"masts", "heads", "none"})
    public void testTurnsBackClearOfTheSectionBehind(String signals) throws Exception {
        length = 900;
        ActiveTrain at = run(signals, false);
        for (int i = 1; i <= 2; i++) {
            returns(at, i);
        }
    }

    /**
     * As the long train comes back, Line3, just ahead of it, shows occupied for
     * a moment while it is still in Line4: it goes on running.
     */
    @Test
    public void testFalseDetectionJustAheadOnTheWayBack() throws Exception {
        s.dispatcher().setUseStrictTrainTracking(false);
        ActiveTrain at = run("masts", false);
        s.waitFor(at::isTransitReversed, "turned back in Main");
        s.waitFor(() -> at.getAllocatedSectionList().stream()
                .anyMatch(as -> as.getSection().containsBlock(s.block("Line3"))
                        && as.getDirection() == Section.REVERSE), "Line3 allocated for the way back");
        assertTrue(!SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "not in Line3 yet");
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line3"));
        s.waitFor(() -> s.block("Line3").getState() == Block.OCCUPIED, "Line3 shows occupied");
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line3"));
        s.waitFor(() -> s.block("Line3").getState() == Block.UNOCCUPIED, "Line3 shows clear");
        assertTrue(!SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "still not in Line3");
        s.waitFor(() -> !at.isTransitReversed(), "at its start again");
        returns(at, 2);
        returns(at, 3);
    }

    /**
     * A signal can change at any time as the train comes back, also once the
     * Section after the one it turned in has been released behind it: that
     * doesn't stop it, as its way ahead is allocated.
     */
    @Test
    public void testSignalChangesOnTheWayBack() throws Exception {
        ActiveTrain at = run("heads", false);
        s.waitFor(at::isTransitReversed, "turned back in Main");
        s.waitFor(() -> at.getAllocatedSectionList().stream().noneMatch(
                as -> as.getSection().containsBlock(s.block("West"))), "West released behind it");
        AutoActiveTrain aat = at.getAutoActiveTrain();
        assertTrue(aat.getTargetSpeed() > 0, "running");
        // as the listener of its signal does
        aat.setSpeedBySignal();
        assertTrue(aat.getTargetSpeed() > 0, "still running");
        s.waitFor(() -> !at.isTransitReversed(), "at its start again");
    }

    /**
     * The train turns back in Main standing in West and Line4 as well. As it
     * comes back into Line3, that is its current Section, not Main still; and
     * it is told to stop at its start in Line2, not in Main.
     */
    @Test
    public void testItsCurrentSectionKeepsUpThroughTwoItStandsIn() throws Exception {
        ActiveTrain at = run("none", true);
        keepsUp(at, "Main", "Line3", "Line2");
    }

    /**
     * The train turns back in Line1 standing in East and Main as well. Main is
     * long enough for it, so it leaves East before it comes into the next
     * Section, West.
     */
    @Test
    public void testItsCurrentSectionKeepsUpWhenItLeavesOneBeforeTheNext() throws Exception {
        ActiveTrain at = run("none", true, "Line4", "Line3", "Line4", "West", "Main", "East", "Line1");
        keepsUp(at, "Line1", "West", "Line4");
    }

    private void keepsUp(ActiveTrain at, String turnsIn, String next, String start) {
        AutoActiveTrain aat = at.getAutoActiveTrain();
        for (int i = 1; i <= 2; i++) {
            s.waitFor(at::isTransitReversed, "turned back " + i);
            assertEquals(3, SimulationTestUtil.truth(train).getBlocks().size(), "it stands in three Sections");
            assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block(turnsIn)), "in " + turnsIn);
            s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block(next)), "into " + next);
            s.waitFor(() -> currentBlockOf(aat) == s.block(next), next + " its current Section " + i);
            s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block(start)), "into " + start);
            s.waitFor(() -> currentBlockOf(aat) == s.block(start), start + " its current Section " + i);
            s.waitFor(() -> !at.isTransitReversed(), "at its start again " + i);
        }
    }

    private static Block currentBlockOf(AutoActiveTrain aat) {
        return aat.getCurrentAllocatedSection().getSection().getEntryBlock();
    }

    private void returns(ActiveTrain at, int time) {
        s.waitFor(at::isTransitReversed, "turned back in Main " + time);
        s.waitFor(() -> !at.isTransitReversed(), "at its start again " + time);
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "in Line2 " + time);
    }

    private ActiveTrain run(String signals, boolean reckoned) throws Exception {
        return run(signals, reckoned, "Line2", "Line1", "Line2", "Line3", "Line4", "West", "Main");
    }

    /**
     * @param start  the Block the train starts in
     * @param behind the Block behind it
     * @param way    the Sections of its Transit
     */
    private ActiveTrain run(String signals, boolean reckoned, String start, String behind, String... way)
            throws Exception {
        String[][] from = {{"Line1", "East"}, {"Line2", "Line1"}, {"Line3", "Line2"}, {"Line4", "Line3"},
            {"West", "Line4"}, {"Main", "West"}, {"Loop", "West"}, {"East", "Main|Loop"}};
        Section[] all = new Section[from.length];
        for (int i = 0; i < from.length; i++) {
            all[i] = section(from[i][0], from[i][1]);
        }
        if ("heads".equals(signals)) {
            ScenarioSignalLogic.heads(s);
        } else if ("masts".equals(signals)) {
            ScenarioSignalLogic.masts(s);
        }
        train = VirtualTrain.builder("Goods")
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build())
                .length(length).detection(Detection.entireTrain()).build();
        SimulationTestUtil.place(train, s.block(start), s.block(behind), 500);
        s.waitFor(() -> s.block(start).getState() == Block.OCCUPIED, "train seen in " + start);
        Section[] sections = new Section[way.length];
        for (int i = 0; i < way.length; i++) {
            for (int j = 0; j < all.length; j++) {
                if (from[j][0].equals(way[i])) {
                    sections[i] = all[j];
                }
            }
        }
        TrainInfo info = s.trainInfo(s.transit("Out", sections), DIESEL, length, start, way[way.length - 1]);
        info.setTrainDetection(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        info.setMaxSpeed(0.8f);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        if (reckoned) {
            info.setStopByDistanceMm(500);
            info.setReckonInBlock(true);
        }
        info.setReverseAtEnd(true);
        info.setResetWhenDone(true);
        info.setDelayedRestart(ActiveTrain.NODELAY);
        info.setReverseDelayedRestart(ActiveTrain.NODELAY);
        return s.run(info);
    }

    private Section section(String block, String from) {
        SensorManager sensors = InstanceManager.getDefault(SensorManager.class);
        Section section = s.section(block, from, block);
        section.setForwardBlockingSensorName(sensors.provideSensor("IS_" + block + "_F").getSystemName());
        section.setReverseBlockingSensorName(sensors.provideSensor("IS_" + block + "_R").getSystemName());
        return section;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        // let Dispatcher finish with the train before it is taken off the track
        for (ActiveTrain at : List.copyOf(s.dispatcher().getActiveTrainsList())) {
            s.dispatcher().terminateActiveTrain(at, true, false);
        }
        s.dispatcher().queueWaitForEmpty();
        // no signal faces a train within a turnout, nor at the end of its way
        JUnitAppender.suppressMessagesContaining("new current signal is null",
                "new current signalmast is null",
                "null block in call to getFacingSignalHead", "insufficient distance", "can't slow from");
        s.dispose();
        JUnitUtil.tearDown();
    }
}
