package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.Throttle;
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

/**
 * Transit actions for when a train stops and for when it starts, on the
 * simulated loop: they run for a train that has stopped, all of them and in
 * the order the Transit lists them, and not for one whose speed is 0 only for
 * the moment it takes Dispatcher to allocate it the next Section. Each action
 * sets a sensor of its own, and the tests check which went active, in what
 * order.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class StopActionsScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final double LENGTH_MM = 200;

    private DispatcherScenario s;
    private Transit transit;
    private VirtualTrain goods;
    private ActiveTrain at;
    /** The actions run, in order, by the names given them. */
    private final List<String> ran = Collections.synchronizedList(new ArrayList<>());

    /** A Transit of one-Block Sections from Line2, where the train starts, round to Main. */
    private void toMain() throws Exception {
        transit = s.transit("To Main", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        goods = s.place("Goods", DIESEL, LENGTH_MM, "Line2", "Line1", 400);
    }

    /** As {@link #toMain}, as far as Line4. */
    private void toLine4() throws Exception {
        transit = s.transit("To Line4", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"));
        goods = s.place("Goods", DIESEL, LENGTH_MM, "Line2", "Line1", 400);
    }

    private TransitSection section(int index) {
        return transit.getTransitSectionList().get(index);
    }

    /** An action that does no more than set a sensor, noted under the sensor's user name. */
    private TransitSectionAction noted(int when, int delayMs, String name) {
        Sensor sensor = InstanceManager.getDefault(SensorManager.class).provideSensor("IS:" + name);
        sensor.addPropertyChangeListener(e -> {
            if ("KnownState".equals(e.getPropertyName()) && sensor.getKnownState() == Sensor.ACTIVE) {
                ran.add(name);
            }
        });
        return new TransitSectionAction(when, TransitSectionAction.SETSENSORACTIVE, delayMs, 0, 0, "",
                sensor.getSystemName());
    }

    private TrainInfo info(String start, String end) {
        TrainInfo info = s.trainInfo(transit, DIESEL, LENGTH_MM, start, end);
        info.setUseSpeedProfile(false);
        info.setStopBySpeedProfile(false);
        return info;
    }

    /** Run the train, and note each time its speed is set to 0. */
    private List<String> run(TrainInfo info) {
        List<String> stops = Collections.synchronizedList(new ArrayList<>());
        at = s.run(info);
        s.waitFor(() -> at.getAutoActiveTrain() != null && at.getAutoActiveTrain().getThrottle() != null, "throttle");
        at.getAutoActiveTrain().getThrottle().addPropertyChangeListener(e -> {
            if (Throttle.SPEEDSETTING.equals(e.getPropertyName()) && ((Float) e.getNewValue()) <= 0.0f) {
                stops.add("stopped in " + SimulationTestUtil.truth(goods).getFrontBlock().getUserName());
            }
        });
        return stops;
    }

    private float setting() {
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        return throttle == null ? 0.0f : throttle.getSpeedSetting();
    }

    private void waitForFrontIn(String block) {
        s.waitFor(() -> SimulationTestUtil.truth(goods).getFrontBlock() == s.block(block), "front in " + block);
    }

    private List<String> ranSoFar() {
        ThreadingUtil.runOnLayout(() -> { }); // any being run now is done
        synchronized (ran) {
            return new ArrayList<>(ran);
        }
    }

    /**
     * A train is slowing to stop as its tail leaves the Block behind, for want
     * of the next Section. That Section is allocated just as the Block empties,
     * before the train has been told of it: the train runs on. Before, it
     * stopped, and stood with the track ahead allocated to it.
     */
    @Test
    public void testRunsOnWhereTheNextSectionIsAllocatedAsItsTailClears() throws Exception {
        toMain();
        TrainInfo info = info("Line2", "Main");
        info.setAllocationMethod(1);
        run(info);
        waitForFrontIn("Line3");
        s.waitFor(() -> isAllocated("Line4"), "Line4 allocated");
        at.holdAllocation(true);
        waitForFrontIn("Line4");
        AutoActiveTrain train = at.getAutoActiveTrain();
        s.waitFor(() -> setting() > 0.0f && setting() < 0.2f, "slowing to stop in Line4");
        synchronized (train) { // it is not told of anything meanwhile
            s.waitFor(() -> s.block("Line3").getState() == Block.UNOCCUPIED, "Line3 empty");
            at.holdAllocation(false);
            InstanceManager.getDefault(DispatcherFrame.class).queueScanOfAllocationRequests();
            s.waitFor(() -> isAllocated("West"), "West allocated");
            train.setSpeedBySignal();
        }
        waitForFrontIn("Main");
    }

    private boolean isAllocated(String section) {
        return at.getAllocatedSectionList().stream()
                .anyMatch(as -> section.equals(as.getSection().getUserName()));
    }

    /**
     * With one Section allocated ahead, Dispatcher sets the train's speed to 0
     * as it enters each Section, and sets it running again as soon as the next
     * one has been allocated. The train runs on, and actions for when it stops
     * or starts don't run. Before, whether each ran was up to how its own look
     * at the train, every 50 ms, fell with that moment.
     * <p>
     * That moment was 46 to 113 ms as measured, and a stop counts once it has
     * lasted a second.
     */
    @Test
    public void testNotRunAsDispatcherAllocatesTheNextSection() throws Exception {
        toMain();
        for (int i = 1; i <= 2; i++) {
            section(i).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop " + i));
            section(i).addAction(noted(TransitSectionAction.TRAINSTART, 0, "start " + i));
        }
        TrainInfo info = info("Line2", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        info.setAllocationMethod(1);
        List<String> stops = run(info);
        waitForFrontIn("Main");
        List<String> actions = ranSoFar();

        assertFalse(stops.isEmpty(), "its speed was 0 for a moment on the way");
        assertEquals(List.of(), actions, "actions run on the way, its speed 0 for a moment: " + stops);
    }

    /** Put a signal mast for each way where two Blocks join. Which way each faces depends on how the panel is drawn. */
    private List<SignalMast> masts(String block, String next, int number, String aspect) {
        List<SignalMast> masts = new ArrayList<>();
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName())
                    .containsAll(List.of(block, next))) {
                for (int i = number; i < number + 2; i++) {
                    SignalMast mast = new VirtualSignalMast("IF$vsm:basic:one-searchlight($000" + i + ")", "Mast " + i);
                    InstanceManager.getDefault(SignalMastManager.class).register(mast);
                    mast.setAspect(aspect);
                    masts.add(mast);
                }
                p.setEastBoundSignalMast("Mast " + number);
                p.setWestBoundSignalMast("Mast " + (number + 1));
            }
        }
        assertEquals(2, masts.size(), "masts between " + block + " and " + next);
        return masts;
    }

    /**
     * A train stopped at a signal runs its actions for that, in the order the
     * Transit lists them, and those for when it starts as the signal clears.
     */
    @Test
    public void testRunInOrderForAStopAtASignal() throws Exception {
        JUnitUtil.initDefaultSignalMastManager();
        toLine4();
        masts("Line2", "Line3", 1, "Clear");
        List<SignalMast> ahead = masts("Line3", "Line4", 3, "Stop");
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        List<String> forTheStop = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            forTheStop.add("stop " + i);
            section(1).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop " + i));
        }
        section(1).addAction(noted(TransitSectionAction.TRAINSTART, 0, "start 1"));
        section(1).addAction(noted(TransitSectionAction.TRAINSTART, 0, "start 2"));
        run(info("Line2", "Line4"));

        s.waitFor(() -> ran.size() >= forTheStop.size(), "actions for the stop");
        assertEquals(forTheStop, ranSoFar(), "all those for the stop, in order, and none for a start");
        assertEquals(0.0f, setting(), 0.0f, "stopped at the signal");
        ran.clear();
        ThreadingUtil.runOnLayout(() -> ahead.forEach(m -> m.setAspect("Clear")));
        s.waitFor(() -> ran.size() >= 2, "actions for the start");
        assertEquals(List.of("start 1", "start 2"), ranSoFar(), "both those for the start, in order");
    }

    /**
     * A stop that an action makes counts at once: the actions for it are run
     * before one that is due half a second after the train enters the Section,
     * where a stop of Dispatcher's counts after a second. It counts as well
     * where Dispatcher sets the train running again a moment later, as it has
     * the next Section allocated.
     */
    @ParameterizedTest(name = "what {0}, {1} Sections ahead")
    @CsvSource({TransitSectionAction.SETCURRENTSPEED + ", " + ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN,
        TransitSectionAction.RAMPTRAINSPEED + ", " + ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN,
        TransitSectionAction.ESTOP + ", " + ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN,
        TransitSectionAction.SETCURRENTSPEED + ", 1"})
    public void testRunAtOnceForAStopByAnAction(int what, int ahead) throws Exception {
        toMain();
        section(1).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop 1"));
        section(1).addAction(noted(TransitSectionAction.ENTRY, 500, "half a second on"));
        section(1).addAction(new TransitSectionAction(TransitSectionAction.ENTRY, what, 0, 0, 0, "", ""));
        section(1).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop 2"));
        TrainInfo info = info("Line2", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        info.setAllocationMethod(ahead);
        run(info);

        s.waitFor(() -> ran.contains("half a second on"), "half a second after entering Line3");
        assertEquals(List.of("stop 1", "stop 2", "half a second on"), ranSoFar(), "actions run in Line3");
    }

    /**
     * Where the train turns back at the end of its Transit it stops, though it
     * sets off again at once: the actions there for when it stops and for when
     * it starts both run.
     */
    @Test
    public void testRunWhereTheTrainTurnsBack() throws Exception {
        toLine4();
        section(2).addAction(noted(TransitSectionAction.TRAINSTART, 0, "start"));
        section(2).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop 1"));
        section(2).addAction(noted(TransitSectionAction.TRAINSTOP, 0, "stop 2"));
        TrainInfo info = info("Line2", "Line4");
        info.setReverseAtEnd(true);
        info.setReverseDelayedRestart(ActiveTrain.NODELAY);
        run(info);

        waitForFrontIn("Line4");
        s.waitFor(() -> SimulationTestUtil.truth(goods).getSpeedMmPerSecond() < 0.0 && ran.size() >= 3,
                "on its way back");
        assertEquals(List.of("stop 1", "stop 2", "start"), ranSoFar(), "actions run as it turned back");
    }

    /**
     * An action for when the train starts, in the Section it is put on the
     * track in, runs as it first sets off.
     */
    @ParameterizedTest(name = "start delayed by {0} ms")
    @ValueSource(ints = {0, 1500})
    public void testStartActionAsTheTrainFirstSetsOff(int delayMs) throws Exception {
        toMain();
        section(0).addAction(noted(TransitSectionAction.TRAINSTART, 0, "start"));
        if (delayMs > 0) {
            section(0).addAction(noted(TransitSectionAction.PRESTARTACTION, delayMs - 500, "waiting"));
            section(0).addAction(new TransitSectionAction(TransitSectionAction.PRESTARTDELAY,
                    TransitSectionAction.PRESTARTRESUME, delayMs, 0, 0, "", ""));
        }
        run(info("Line2", "Main"));
        waitForFrontIn("Line3");
        assertEquals(delayMs > 0 ? List.of("waiting", "start") : List.of("start"), ranSoFar(), "actions run in Line2");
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
