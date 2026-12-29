package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A train told to stop part way along a Block stops where it should, planned
 * from where it is and not from the start of the Block. Run on the simulated
 * loop: from Line1 through the Section of Line2 and Line3, 700 and 900 mm long,
 * towards a signal at its far end. Places are millimetres from the start of
 * Line1, 900 mm long, so the signal is at 2500.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopPartWayAlongScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final double SIGNAL_MM = 2500;

    /** How the train stops. */
    enum Way {
        BLOCK_EMPTIES("as the Block behind it empties"),
        BLOCK_EMPTIES_HEAD_AND_TAIL("the same, with only its head and tail detected"),
        SPEED_PROFILE("by its speed profile, in 90% of the Block"),
        SPEED_PROFILE_RECKONING("the same, with Reckon Position in Block"),
        STOP_POINT("at the Section's stop point, 100 mm short of the signal"),
        SHORT_OF_MAST("150 mm short of the signal mast"),
        PASSED_SENSOR("at a stopping sensor it has passed already");

        private final String text;

        Way(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private DispatcherScenario s;
    private VirtualTrain goods;
    private ActiveTrain at;
    /** The masts at the end of Line3. */
    private final List<SignalMast> masts = new ArrayList<>();

    /** @return how far the train's front is round the loop from the start of Line1, mm */
    private double front() {
        SimulationTruth.TrainTruth t = SimulationTestUtil.truth(goods);
        double start = 0;
        for (String name : new String[]{"Line1", "Line2", "Line3", "Line4", "West"}) {
            if (t.getFrontBlock() == s.block(name)) {
                return start + t.getFrontPositionMm();
            }
            start += s.block(name).getLengthMm();
        }
        return start;
    }

    private boolean isStanding() {
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        return throttle != null && throttle.getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0;
    }

    /**
     * Put masts at Clear where the train starts, at the end of Line1, and at the
     * end of Line3, the signal. There is one for each way: which way each faces
     * depends on how the panel is drawn.
     */
    private void addMasts() throws Exception {
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            List<String> joined = List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName());
            if (joined.containsAll(List.of("Line1", "Line2"))) {
                p.setEastBoundSignalMast(mast(1).getDisplayName());
                p.setWestBoundSignalMast(mast(2).getDisplayName());
            } else if (joined.containsAll(List.of("Line3", "Line4"))) {
                masts.addAll(List.of(mast(3), mast(4)));
                p.setEastBoundSignalMast(masts.get(0).getDisplayName());
                p.setWestBoundSignalMast(masts.get(1).getDisplayName());
            }
        }
        assertEquals(2, masts.size(), "masts at the end of Line3");
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
    }

    private static SignalMast mast(int number) {
        SignalMast m = new VirtualSignalMast("IF$vsm:basic:one-searchlight($000" + number + ")", "Mast " + number);
        InstanceManager.getDefault(SignalMastManager.class).register(m);
        m.setAspect("Clear");
        return m;
    }

    private static Sensor set(String name, int state) {
        Sensor sensor = InstanceManager.getDefault(SensorManager.class).provideSensor(name);
        ThreadingUtil.runOnLayout(() -> {
            try {
                sensor.setKnownState(state);
            } catch (JmriException e) {
                throw new IllegalStateException(e);
            }
        });
        return sensor;
    }

    /**
     * The signal goes to stop when the front of the train, 300 mm long, is
     * 500 mm short of it and its rear has left Line2. It stops short of the
     * signal, where it can.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(Way.class)
    public void testSignalGoesToStop(@Nonnull Way way) throws Exception {
        Section line23 = s.section("Line2-3", null, "Line2", "Line3");
        if (way == Way.STOP_POINT) {
            line23.setStopPointMm(Section.FORWARD, 1500);
        } else if (way == Way.PASSED_SENSOR) {
            line23.setForwardStoppingSensorName(set("IS_STOP", Sensor.INACTIVE).getSystemName());
        }
        run(way, s.section("Line1", "East", "Line1"), line23, s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"));
        if (way == Way.PASSED_SENSOR) {
            // a contact the loco works as it passes, 750 mm short of the signal
            s.waitFor(() -> front() >= 1750, "at the stopping sensor");
            set("IS_STOP", Sensor.ACTIVE);
            set("IS_STOP", Sensor.INACTIVE);
        }
        s.waitFor(() -> front() >= 2000, "500 mm short of the signal");
        assertEquals(Block.UNOCCUPIED, s.block("Line2").getState(), "its rear has left Line2");

        ThreadingUtil.runOnLayout(() -> masts.forEach(m -> m.setAspect("Stop")));
        s.waitFor(() -> isStanding() || front() > SIGNAL_MM + 50, "stopped");

        assertTrue(front() <= SIGNAL_MM, "stopped short of the signal, not " + (front() - SIGNAL_MM) + " mm past it");
        // told to stop at once, at 2000 mm, it runs on about 200 mm
        double place = way == Way.STOP_POINT ? SIGNAL_MM - 100 : way == Way.SHORT_OF_MAST ? SIGNAL_MM - 150
                : way == Way.SPEED_PROFILE || way == Way.SPEED_PROFILE_RECKONING ? SIGNAL_MM - 90 : 2200;
        assertEquals(place, front(), 60, "where it stopped");
    }

    private void run(Way way, Section... sections) throws Exception {
        jmri.Transit transit = s.transit("Out", sections);
        addMasts();
        if (way == Way.SHORT_OF_MAST) {
            masts.forEach(m -> SignalMastStopShort.set(m, 150.0f));
        }
        s.dispatcher().setStopResponseTime(0); // a simulated loco responds at once
        boolean headAndTail = way == Way.BLOCK_EMPTIES_HEAD_AND_TAIL;
        VirtualTrain.Builder b = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build()).length(300);
        if (headAndTail) {
            b.detection(Detection.headAndTail(60));
        }
        goods = b.build();
        SimulationTestUtil.place(goods, s.block("Line1"), s.block("East"), 700);
        JUnitUtil.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "train shown in Line1");
        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line1", "West");
        info.setMaxSpeed(0.5f); // 228 mm/s, from which it can stop in the 500 mm
        info.setTrainDetection(headAndTail ? ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL
                : ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN);
        boolean byProfile = way == Way.SPEED_PROFILE || way == Way.SPEED_PROFILE_RECKONING;
        info.setUseSpeedProfile(byProfile || way == Way.STOP_POINT || way == Way.SHORT_OF_MAST);
        info.setStopBySpeedProfile(byProfile);
        info.setStopBySpeedProfileAdjust(0.9f);
        info.setReckonInBlock(way == Way.SPEED_PROFILE_RECKONING);
        info.setMinReliableOperatingSpeed(0.1f);
        at = s.run(info);
        s.waitFor(() -> at.getAutoActiveTrain() != null && at.getAutoActiveTrain().getThrottle() != null, "throttle");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
