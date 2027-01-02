package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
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

    // it stops some 700 mm into Main, and further where JMRI is late to see it come in: 814 has been seen on a busy
    // computer. With 1150 mm its tail, 50 mm of it seen, is still out of West at 850. With no signals it stops at 500.
    @ParameterizedTest(name = "{0} mm, signals {1}, strict {2}")
    @CsvSource({"1150, masts, true", "1150, heads, true", "1010, none, true", "1150, masts, false",
        "1150, heads, false"})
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

    /**
     * A train of 400 mm is all in Main as it turns round. Line4 shows occupied,
     * where something else stands: that is not its tail. It waits for the
     * signal from Main to West, and goes once Line4 is clear.
     */
    @ParameterizedTest(name = "signals {0}")
    @ValueSource(strings = {"masts", "heads"})
    public void testAllInMainWithTheWayBackOccupied(String signals) throws Exception {
        ActiveTrain at = run(signals, 400, TrainDetection.TRAINDETECTION_HEADANDTAIL);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "in Line4");
        // from now on, so its Section is still the train's
        SimulationTestUtil.layout().getFaults().phantom(s.block("Line4"));
        s.waitFor(at::isTransitReversed, "turned round in Main");
        double stopped = SimulationTestUtil.truth(train).getFrontPositionMm();
        JUnitUtil.waitFor(5000);
        assertEquals(stopped, SimulationTestUtil.truth(train).getFrontPositionMm(), 30.0, "it waits in Main");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "it waits in Main");
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Line4"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "back in Line3");
    }

    /**
     * Line4's detector loses the tail as the train turns round: its head is
     * still found there. Whether it sets off is another matter: a train is
     * stopped as lost when the Block its head is in loses it.
     */
    @ParameterizedTest(name = "for {0} ms")
    @ValueSource(ints = {100, 400})
    public void testTailLostAsItTurns(int ms) throws Exception {
        ActiveTrain at = run("masts", 1150, TrainDetection.TRAINDETECTION_HEADANDTAIL);
        AbstractSensor sensor = (AbstractSensor) Objects.requireNonNull(s.block("Line4").getSensor());
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        // so that its Section isn't released
        s.dispatcher().setAutoRelease(false);
        List<Integer> lost = new CopyOnWriteArrayList<>();
        Section main = InstanceManager.getDefault(SectionManager.class).getSection("Main");
        // its Sections are turned round just before its head is looked for
        main.addPropertyChangeListener(e -> {
            if (lost.isEmpty() && main.getState() == Section.REVERSE) {
                lost.add(ms);
                sensor.setOwnState(Sensor.INACTIVE);
                ThreadingUtil.runOnLayoutDelayed(() -> sensor.setOwnState(Sensor.ACTIVE), ms);
            }
        });
        s.waitFor(() -> !lost.isEmpty(), "turned round in Main");
        JUnitUtil.waitFor(200); // for Dispatcher to find its head
        assertEquals(s.block("Line4"), Objects.requireNonNull(at.getAutoActiveTrain()).getCurrentBlock(),
                "where Dispatcher has its head");
        // its tail is seen again before the train is terminated
        s.waitFor(() -> s.block("Line4").getState() == Block.OCCUPIED, "Line4 shows occupied again");
        JUnitUtil.waitFor(200); // for Dispatcher to deal with that
    }

    /**
     * The tail leaves Line4 just before the train turns round at its start: its
     * head is then in Line3, not in the Block just left, and it goes out again.
     */
    @Test
    public void testTailJustLeftAsItTurnsAtItsStart() throws Exception {
        ActiveTrain at = run("masts", 1150, TrainDetection.TRAINDETECTION_HEADANDTAIL);
        AbstractSensor sensor = (AbstractSensor) Objects.requireNonNull(s.block("Line4").getSensor());
        s.waitFor(at::isTransitReversed, "turned round in Main");
        AutoActiveTrain aat = Objects.requireNonNull(at.getAutoActiveTrain());
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() != s.block("Main"), "on its way back");
        s.waitFor(() -> at.getAllocatedSectionList().stream().map(as -> as.getSection().getUserName())
                .noneMatch(n -> "West".equals(n) || "Main".equals(n)), "West and Main released");
        // from now on, so that Line4 is still the train's as it turns round
        s.dispatcher().setAutoRelease(false);
        // as its head comes into Line2 it is stopped at once, and turns round some tens of ms later
        Block line2 = s.block("Line2");
        List<Block> left = new CopyOnWriteArrayList<>();
        line2.addPropertyChangeListener(e -> {
            if (left.isEmpty() && line2.getState() == Block.OCCUPIED) {
                left.add(s.block("Line4"));
                sensor.setOwnState(Sensor.INACTIVE);
            }
        });
        s.waitFor(() -> !left.isEmpty(), "back in Line2");
        s.waitFor(() -> !at.isTransitReversed(), "back at its start");
        s.waitFor(() -> aat.getCurrentBlock() != line2, "head found");
        assertEquals(s.block("Line3"), aat.getCurrentBlock(), "where Dispatcher has its head");
        s.dispatcher().setAutoRelease(true);
        s.waitFor(() -> aat.getThrottle().getSpeedSetting() > 0.0f, "set off");
        // and comes into Line4
        sensor.setOwnState(Sensor.ACTIVE);
        s.waitFor(at::isTransitReversed, "turned round in Main again");
    }

    /**
     * A train that goes round and round stops in Main at the end of its
     * Transit, which is also its start, with its tail still in West. It has not
     * turned round, so its head is in Main and not where its tail is, and it
     * sets off round again. Dispatcher took its head to be in West, and it
     * waited for the signal behind it.
     *
     * @param signals masts, heads or none
     */
    @ParameterizedTest(name = "signals {0}")
    @ValueSource(strings = {"masts", "heads", "none"})
    public void testGoesRoundAgain(String signals) throws Exception {
        Section[] all = sections();
        signals(signals);
        place(700, TrainDetection.TRAINDETECTION_HEADANDTAIL, "Main", "West", 500);
        TrainInfo info = s.trainInfo(s.transit("Round", all[5], all[7], all[0], all[1], all[2], all[3], all[4], all[5]),
                DIESEL, 700, "Main", "Main");
        info.setTrainDetection(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        info.setMaxSpeed(0.8f);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopByDistanceMm(500);
        info.setReckonInBlock(true);
        info.setResetWhenDone(true);
        info.setDelayedRestart(ActiveTrain.SENSORDELAY);
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("ISGO");
        go.setKnownState(Sensor.INACTIVE);
        info.setRestartSensorName("ISGO");
        info.setResetRestartSensor(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2"), "in Line2");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0
                && at.holdAllocation(), "stopped in Main");
        assertEquals(Block.OCCUPIED, s.block("West").getState(), "its tail in West");
        JUnitUtil.waitFor(1000); // for its trip to be ended
        assertEquals(s.block("Main"), Objects.requireNonNull(at.getAutoActiveTrain()).getCurrentBlock(),
                "where Dispatcher has its head");
        go.setKnownState(Sensor.ACTIVE);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2"), "in Line2 again");
    }

    private void assertSetsOff() {
        double stopped = SimulationTestUtil.truth(train).getFrontPositionMm();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main")
                && SimulationTestUtil.truth(train).getFrontPositionMm() < stopped - 200.0, "set off on its way back");
    }

    private Section[] sections() {
        String[][] from = {{"Line1", "East"}, {"Line2", "Line1"}, {"Line3", "Line2"}, {"Line4", "Line3"},
            {"West", "Line4"}, {"Main", "West"}, {"Loop", "West"}, {"East", "Main|Loop"}};
        Section[] all = new Section[from.length];
        for (int i = 0; i < from.length; i++) {
            all[i] = section(from[i][0], from[i][1]);
        }
        return all;
    }

    private void signals(String signals) throws Exception {
        if ("heads".equals(signals)) {
            ScenarioSignalLogic.heads(s);
        } else if ("masts".equals(signals)) {
            ScenarioSignalLogic.masts(s);
        }
    }

    private void place(int length, TrainDetection detection, String block, String from, double frontMm)
            throws Exception {
        train = VirtualTrain.builder("Goods")
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build())
                .length(length).detection(detection == TrainDetection.TRAINDETECTION_HEADANDTAIL
                        ? Detection.headAndTail(50) : Detection.entireTrain()).build();
        SimulationTestUtil.place(train, s.block(block), s.block(from), frontMm);
        s.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, "train seen in " + block);
    }

    private ActiveTrain run(String signals, int length, TrainDetection detection) throws Exception {
        Section[] all = sections();
        signals(signals);
        place(length, detection, "Line2", "Line1", 500);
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
                "new current signalmast is null", "disappeared leaving block",
                "null block in call to getFacingSignalHead", "can't slow from");
        s.dispose();
        JUnitUtil.tearDown();
    }
}
