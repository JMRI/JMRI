package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.Objects;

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

/**
 * A long train, detected at its head and tail, turns round in Main at the end
 * of its Transit with its tail two Blocks behind, in Line4. West, between them,
 * is under its middle and shows empty. Its head is in Line4 now. Dispatcher had
 * it in Main or West, so the train waited for the signal from Main to West, at
 * stop for its own tail, or was stopped as it came into Line3, a Block taken to
 * have been passed over.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TurnRoundWithEmptyMiddleScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    // it stops some 700 mm into Main, up to 740 where JMRI is late to see it come in. With 1060 mm its tail is still
    // out of West at 760; at 1010 mm, only to 710. With no signals it stops at 500.
    @ParameterizedTest(name = "{0} mm, signals {1}, strict {2}")
    @CsvSource({"1060, masts, true", "1060, heads, true", "1010, none, true", "1060, masts, false",
        "1060, heads, false", "1100, masts, true"})
    public void testHeadAndTail(int length, String signals, boolean strict) throws Exception {
        s.dispatcher().setUseStrictTrainTracking(strict);
        ActiveTrain at = run(signals, length, TrainDetection.TRAINDETECTION_HEADANDTAIL);
        s.waitFor(at::isTransitReversed, "turned round in Main");
        assertEquals(List.of(Block.OCCUPIED, Block.UNOCCUPIED, Block.OCCUPIED),
                List.of(s.block("Line4").getState(), s.block("West").getState(), s.block("Main").getState()),
                () -> "West empty under it, its front " + SimulationTestUtil.truth(train).getFrontPositionMm()
                        + " mm into Main");
        assertSetsOff();
        // its head goes on into Line3, and its loco comes into West behind it: not a Block passed over
        s.waitFor(() -> !at.isTransitReversed(), "back at its start");
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "in Line2");
        // and out again, after turning round there too
        s.waitFor(at::isTransitReversed, "turned round in Main again");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "in Main again");
    }

    /** Nothing is different for a train detected all along. */
    @Test
    public void testEntireTrain() throws Exception {
        ActiveTrain at = run("masts", 1010, TrainDetection.TRAINDETECTION_WHOLETRAIN);
        s.waitFor(at::isTransitReversed, "turned round in Main");
        assertSetsOff();
    }

    /**
     * Line3 shows occupied, falsely, further back than a train of 400 mm can
     * reach from Main, and its Section is still the train's: that is not its tail.
     */
    @Test
    public void testOccupiedFurtherBackThanTheTrainIsLong() throws Exception {
        ActiveTrain at = run("none", 400, TrainDetection.TRAINDETECTION_HEADANDTAIL);
        s.dispatcher().setAutoRelease(false);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line3"));
        s.waitFor(() -> s.block("Line3").getState() == Block.OCCUPIED, "Line3 shows occupied");
        s.waitFor(at::isTransitReversed, "turned round in Main");
        JUnitUtil.waitFor(200); // for Dispatcher to find its head
        assertEquals(s.block("Main"), Objects.requireNonNull(at.getAutoActiveTrain()).getCurrentBlock(),
                "where Dispatcher has its head");
    }

    private void assertSetsOff() {
        double stopped = SimulationTestUtil.truth(train).getFrontPositionMm();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && SimulationTestUtil.truth(train).getFrontPositionMm() < stopped - 200.0, "set off on its way back");
    }

    private ActiveTrain run(String signals, int length, TrainDetection detection) throws Exception {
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
                .length(length).detection(detection == TrainDetection.TRAINDETECTION_HEADANDTAIL
                        ? Detection.headAndTail(50) : Detection.entireTrain()).build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 500);
        s.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train seen in Line2");
        TrainInfo info = s.trainInfo(s.transit("Out", all[1], all[2], all[3], all[4], all[5]), DIESEL, length,
                "Line2", "Main");
        info.setTrainDetection(detection);
        info.setMaxSpeed(0.8f);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        if ("none".equals(signals)) {
            // with no signal to slow it, it would run further into Main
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
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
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
                "new current signalmast is null", "null block in call to getFacingSignalHead", "can't slow from");
        s.dispose();
        JUnitUtil.tearDown();
    }
}
