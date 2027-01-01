package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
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
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * A train that Dispatcher holds, for track that is another train's or at a
 * signal, or that its operator has stopped, is set going only when Dispatcher
 * says so: not by a Transit action, nor by its start delay ending, nor by
 * being given back after it was handed over to be driven by hand. Run on the
 * simulated loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class HeldTrainScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final double LENGTH_MM = 200;

    private DispatcherScenario s;
    private Transit transit;
    private VirtualTrain goods;
    private ActiveTrain at;
    /** The signal masts at the end of a Block, one for each way, by that Block's name. */
    private final Map<String, List<SignalMast>> masts = new HashMap<>();

    /**
     * A Transit of the one-Block Section Line4, where the train starts, West
     * and Main, where another train stands, so that the train is stopped in
     * West.
     *
     * @return that train
     */
    private VirtualTrain toWestWithMainOccupied() throws NamedBean.BadNameException, IOException {
        transit = s.transit("Up to Main", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        VirtualTrain standing = s.place("Standing", SimulationTestLayouts.Loco.TANK, LENGTH_MM, "Main", "West", 250);
        goods = s.place("Goods", DIESEL, LENGTH_MM, "Line4", "Line3", 400);
        return standing;
    }

    /**
     * A Transit of the one-Block Sections Line2, where the train starts,
     * Line3 and Line4, run by signal masts: one at the end of Line2 and one at
     * the end of Line3, both at Clear.
     */
    private void toLine4WithMasts() throws Exception {
        transit = s.transit("To Line4", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"));
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            List<String> joined = List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName());
            for (String[] ends : new String[][]{{"Line2", "Line3"}, {"Line3", "Line4"}}) {
                if (joined.containsAll(List.of(ends))) {
                    // which way each faces depends on how the panel is drawn: one for each way
                    SignalMast east = mast();
                    SignalMast west = mast();
                    p.setEastBoundSignalMast(east.getDisplayName());
                    p.setWestBoundSignalMast(west.getDisplayName());
                    masts.put(ends[0], List.of(east, west));
                }
            }
        }
        assertEquals(2, masts.size(), "masts at the ends of Line2 and Line3");
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        goods = s.place("Goods", DIESEL, LENGTH_MM, "Line2", "Line1", 400);
    }

    private int lastMast = 0;

    private SignalMast mast() {
        SignalMast m = new VirtualSignalMast("IF$vsm:basic:one-searchlight($000" + (++lastMast) + ")", "Mast " + lastMast);
        InstanceManager.getDefault(SignalMastManager.class).register(m);
        m.setAspect("Clear");
        return m;
    }

    private void aspectAtTheEndOf(String block, String aspect) {
        ThreadingUtil.runOnLayout(() -> masts.get(block).forEach(m -> m.setAspect(aspect)));
    }

    private TransitSection section(int index) {
        return transit.getTransitSectionList().get(index);
    }

    private static TransitSectionAction action(int when, String sWhen, int delayMs, int what, int data, String sWhat) {
        return new TransitSectionAction(when, what, delayMs, data, 0, sWhen, sWhat);
    }

    /** An action to be done when a test sets a sensor active. */
    private static TransitSectionAction onSensor(String sensor, int what, int data) {
        InstanceManager.getDefault(SensorManager.class).provideSensor(sensor);
        return action(TransitSectionAction.SENSORACTIVE, sensor, 0, what, data, "");
    }

    /** Set a sensor active: the actions waiting for it are done by the time this returns. */
    private static void active(String sensor) {
        ThreadingUtil.runOnLayout(() -> {
            try {
                InstanceManager.getDefault(SensorManager.class).provideSensor(sensor).setKnownState(Sensor.ACTIVE);
            } catch (jmri.JmriException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static void waitForActive(DispatcherScenario s, String sensor, String description) {
        Sensor sen = InstanceManager.getDefault(SensorManager.class).provideSensor(sensor);
        s.waitFor(() -> sen.getKnownState() == Sensor.ACTIVE, description);
    }

    private TrainInfo info(String start, String end) {
        TrainInfo info = s.trainInfo(transit, DIESEL, LENGTH_MM, start, end);
        info.setUseSpeedProfile(false);
        info.setStopBySpeedProfile(false);
        return info;
    }

    private void run(TrainInfo info) {
        at = s.run(info);
        s.waitFor(() -> at.getAutoActiveTrain() != null && at.getAutoActiveTrain().getThrottle() != null, "throttle");
    }

    private float setting() {
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        return throttle == null ? 0.0f : throttle.getSpeedSetting();
    }

    private void waitForStandingIn(String block) {
        s.waitFor(() -> SimulationTestUtil.truth(goods).getFrontBlock() == s.block(block) && setting() <= 0.0f
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "standing in " + block);
    }

    /** Whatever was just done has not told the train to move. */
    private void assertStillStanding(String after) {
        ThreadingUtil.runOnLayout(() -> { }); // what that started on the layout thread (Swing thread) is done
        assertTrue(setting() <= 0.0f, after + ": still told to stand, not to go at " + setting());
    }

    /**
     * Its Transit's actions don't set going a train that is stopped in West
     * because Main, ahead, is another train's, whether it was stopped at once
     * as it entered the Section or as the Block behind it emptied. When Main
     * is free, Dispatcher sends it on.
     */
    @ParameterizedTest(name = "stopped {0}")
    @CsvSource({"as it entered the Section, TRAINDETECTION_HEADONLY",
        "as the Block behind it emptied, TRAINDETECTION_WHOLETRAIN"})
    public void testHeldForTrackAhead(String how, ActiveTrain.TrainDetection detection) throws Exception {
        VirtualTrain standing = toWestWithMainOccupied();
        // for its entry into West, as Dispatcher stops it, and later, once it stands
        section(1).addAction(action(TransitSectionAction.BLOCKENTRY, "West", 0,
                TransitSectionAction.SETCURRENTSPEED, 30, ""));
        section(1).addAction(action(TransitSectionAction.ENTRY, "", 0, TransitSectionAction.SETCURRENTSPEED, 30, ""));
        section(1).addAction(onSensor("IS_SET", TransitSectionAction.SETCURRENTSPEED, 30));
        section(1).addAction(onSensor("IS_RAMP", TransitSectionAction.RAMPTRAINSPEED, 30));
        TrainInfo info = info("Line4", "Main");
        info.setTrainDetection(detection);
        run(info);

        waitForStandingIn("West");
        active("IS_SET");
        assertStillStanding("Set Train Speed 30");
        active("IS_RAMP");
        assertStillStanding("Ramp Train Speed 30");
        assertFalse(SimulationTestUtil.truth(goods).isCrashed(), "no collision");

        SimulationTestUtil.layout().remove(standing);
        s.waitFor(() -> SimulationTestUtil.truth(goods).getFrontBlock() == s.block("Main"), "on into Main, now free");
    }

    /**
     * As {@link #testHeldForTrackAhead}, stopped by its speed profile, which
     * leaves its status Running as it stands.
     */
    @Test
    public void testHeldAfterStoppingByItsSpeedProfile() throws Exception {
        transit = s.transit("Up to West", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"));
        s.place("Standing", SimulationTestLayouts.Loco.TANK, LENGTH_MM, "West", "Line4", 220);
        goods = s.place("Goods", DIESEL, LENGTH_MM, "Line3", "Line2", 600);
        section(1).addAction(onSensor("IS_SET", TransitSectionAction.SETCURRENTSPEED, 30));
        section(1).addAction(onSensor("IS_RAMP", TransitSectionAction.RAMPTRAINSPEED, 30));
        TrainInfo info = info("Line3", "West");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        run(info);

        waitForStandingIn("Line4");
        active("IS_SET");
        assertStillStanding("Set Train Speed 30");
        active("IS_RAMP");
        assertStillStanding("Ramp Train Speed 30");
    }

    /**
     * A train stopped by its own action at a signal that shows Clear is not
     * set going by a later action once the signal has gone to Stop, though it
     * stood already when it did. When the signal clears, it goes on.
     */
    @Test
    public void testSignalGoesToStopWhileAnActionHasTheTrainStanding() throws Exception {
        toLine4WithMasts();
        section(1).addAction(action(TransitSectionAction.ENTRY, "", 100, TransitSectionAction.SETCURRENTSPEED, 0, ""));
        section(1).addAction(onSensor("IS_SET", TransitSectionAction.SETCURRENTSPEED, 30));
        run(info("Line2", "Line4"));
        waitForStandingIn("Line3");

        aspectAtTheEndOf("Line3", "Stop");
        active("IS_SET");
        assertStillStanding("signal at Stop, Set Train Speed 30");
        aspectAtTheEndOf("Line3", "Clear");
        s.waitFor(() -> SimulationTestUtil.truth(goods).getFrontBlock() == s.block("Line4"), "on past the signal, at Clear");
    }

    /**
     * A train set going again by an action, from part way along a Block, stops
     * in that Block when the signal at its end goes to Stop, as one set going
     * by Dispatcher does: how far along it stands isn't known, so the whole
     * length of the Block isn't there to stop in.
     */
    @Test
    public void testStopsInTheBlockAnActionSetItGoingIn() throws Exception {
        toLine4WithMasts();
        section(1).addAction(action(TransitSectionAction.ENTRY, "", 800, TransitSectionAction.SETCURRENTSPEED, 0, ""));
        section(1).addAction(onSensor("IS_SET", TransitSectionAction.SETCURRENTSPEED, 50));
        TrainInfo info = info("Line2", "Line4");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        run(info);
        waitForStandingIn("Line3");

        active("IS_SET");
        assertEquals(0.5f, setting(), 0.001f, "set going by the action");
        aspectAtTheEndOf("Line3", "Stop");
        s.waitFor(() -> setting() <= 0.0f && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(s.block("Line3"), SimulationTestUtil.truth(goods).getFrontBlock(), "short of the signal at Stop");
    }

    /**
     * What the signal ahead shows by the time a start delay is up is what the
     * train does: at Stop it stays, and starts when the signal clears, without
     * the delay again; at Approach it starts at the speed for that, not at the
     * speed for the Clear it showed when the delay began.
     */
    @ParameterizedTest(name = "signal to {0} during the start delay")
    @ValueSource(strings = {"Stop", "Approach"})
    public void testSignalChangesDuringTheStartDelay(String aspect) throws Exception {
        toLine4WithMasts();
        section(0).addAction(action(TransitSectionAction.PRESTARTDELAY, "", 2000, TransitSectionAction.PRESTARTRESUME, 0, ""));
        section(0).addAction(action(TransitSectionAction.PRESTARTACTION, "", 0, TransitSectionAction.SETSENSORACTIVE, 0, "IS_BEGUN"));
        section(0).addAction(action(TransitSectionAction.PRESTARTACTION, "", 2500, TransitSectionAction.SETSENSORACTIVE, 0, "IS_OVER"));
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS_BEGUN");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS_OVER");
        run(info("Line2", "Line4"));
        waitForActive(s, "IS_BEGUN", "start delay has begun");
        aspectAtTheEndOf("Line2", aspect);
        waitForActive(s, "IS_OVER", "start delay is over");

        if ("Stop".equals(aspect)) {
            assertStillStanding("signal at Stop as the start delay ended");
            aspectAtTheEndOf("Line2", "Approach");
            ThreadingUtil.runOnLayout(() -> { });
        }
        assertEquals(0.5f, setting(), 0.001f, "started, at the speed for Approach");
    }

    /**
     * The operator's Stop button outranks a Transit action.
     */
    @Test
    public void testStoppedByItsOperator() throws Exception {
        toWestWithMainOccupied();
        section(0).addAction(onSensor("IS_SET", TransitSectionAction.SETCURRENTSPEED, 30));
        run(info("Line4", "Main"));
        s.waitFor(() -> setting() > 0.0f, "running");
        // the first button is Stop All Trains
        new JButtonOperator(new JFrameOperator(Bundle.getMessage("TitleAutoTrains")), Bundle.getMessage("StopButton"), 1)
                .push();
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped by its operator");

        active("IS_SET");
        assertStillStanding("Set Train Speed 30");
    }

    /**
     * A train that is to be held in West, put to manual by a Transit action as
     * it entered it and then given back by its Done sensor, stays there. It
     * was going when it was put to manual.
     */
    @Test
    public void testGivenBackAfterGoToManualMode() throws Exception {
        toWestWithMainOccupied();
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS_DONE");
        section(1).addAction(action(TransitSectionAction.ENTRY, "", 0, TransitSectionAction.TOMANUALMODE, 0, "IS_DONE"));
        run(info("Line4", "Main"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.WORKING, "put to manual");
        s.waitFor(() -> SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "standing");
        // it coasts to about 220 mm into West, 250 mm long, or a little into Main on a busy computer
        Block stoodIn = SimulationTestUtil.truth(goods).getFrontBlock();
        double stoodAt = SimulationTestUtil.truth(goods).getFrontPositionMm();

        active("IS_DONE");
        s.waitFor(() -> at.getMode() == ActiveTrain.AUTOMATIC && at.getStatus() == ActiveTrain.RUNNING, "given back");
        assertStillStanding("given back, with Main occupied");
        JUnitUtil.waitFor(500);
        assertEquals(stoodIn, SimulationTestUtil.truth(goods).getFrontBlock(), "still where it stood");
        assertEquals(stoodAt, SimulationTestUtil.truth(goods).getFrontPositionMm(), 0.01, "still where it stood");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultSignalMastManager();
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
