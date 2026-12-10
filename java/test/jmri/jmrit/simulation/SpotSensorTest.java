package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SpeedStepMode;
import jmri.TrackPosition;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Sensors at a point of a Block, placed by their {@link TrackPosition}: active
 * while any part of a train is over the point.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SpotSensorTest {

    private Block[] b;
    private SimulatedLayout layout;
    private InMemorySpeedSource throttle;
    private final DccLocoAddress loco = new DccLocoAddress(3, false);

    /** The states a sensor was set to, in order. */
    private static List<Integer> record(Sensor s) {
        List<Integer> states = new ArrayList<>();
        s.addPropertyChangeListener(Sensor.PROPERTY_KNOWN_STATE, e -> states.add((Integer) e.getNewValue()));
        return states;
    }

    private static Sensor sensor(String name) {
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor(name);
        try {
            s.setKnownState(Sensor.INACTIVE);
        } catch (JmriException e) {
            throw new IllegalStateException(e);
        }
        return s;
    }

    /** 100 mm train, its front 900 mm into West, running towards Middle at 100 mm/s. */
    private VirtualTrain runEast() {
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[0], null, 900.0);
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        return t;
    }

    private static void flush() {
        ThreadingUtil.runOnGUI(() -> {
            // the sensors' states are handed to the layout thread: wait for them
        });
    }

    @Test
    public void testActiveWhileATrainIsOverThePoint() {
        Sensor stop = sensor("ISSTOP");
        new TrackPosition(b[1], b[0], 300.0).setOn(stop); // 300 mm into Middle from West
        List<Integer> states = record(stop);
        runEast();
        layout.runFor(3.9); // front at 1290 of 1300: short of the point
        flush();
        assertEquals(List.of(), states, "not reached yet");
        layout.runFor(0.2); // front 1310
        flush();
        assertEquals(List.of(Sensor.ACTIVE), states, "the front is over the point");
        layout.runFor(0.9); // rear 1300: just going off
        layout.runFor(0.2); // rear 1320
        flush();
        assertEquals(List.of(Sensor.ACTIVE, Sensor.INACTIVE), states, "the rear has passed the point");
    }

    @Test
    public void testMeasuredFromTheOtherEnd() {
        Sensor stop = sensor("ISSTOP");
        new TrackPosition(b[1], b[2], 700.0).setOn(stop); // the same point, from East: Middle is 1000 mm
        List<Integer> states = record(stop);
        runEast();
        layout.runFor(4.1);
        flush();
        assertEquals(List.of(Sensor.ACTIVE), states);
    }

    @Test
    public void testElsewhereInTheBlockNotSeen() {
        Sensor far = sensor("ISFAR");
        new TrackPosition(b[1], b[0], 800.0).setOn(far);
        List<Integer> states = record(far);
        runEast();
        layout.runFor(5.0); // front 1400: in Middle, short of 1800
        flush();
        assertEquals(List.of(), states, "the train is in the Block but not at the point");
        assertEquals(Sensor.ACTIVE, b[1].getSensor().getKnownState(), "the Block's own sensor shows it");
    }

    @Test
    public void testABlocksOwnSensorStillShowsTheWholeBlock() {
        Sensor middle = b[1].getSensor();
        new TrackPosition(b[1], b[0], 800.0).setOn(middle); // a position on a Block's own sensor is not used
        runEast();
        layout.runFor(1.5); // front 1050: into Middle
        flush();
        assertEquals(Sensor.ACTIVE, middle.getKnownState());
    }

    @Test
    public void testTrainRemovedOverThePoint() {
        Sensor stop = sensor("ISSTOP");
        new TrackPosition(b[1], b[0], 300.0).setOn(stop);
        List<Integer> states = record(stop);
        VirtualTrain t = runEast();
        layout.runFor(4.5);
        throttle.setSpeed(loco, 0, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(0.1);
        flush();
        assertEquals(List.of(Sensor.ACTIVE), states);
        layout.remove(t);
        flush();
        assertEquals(List.of(Sensor.ACTIVE, Sensor.INACTIVE), states, "nothing over the point");
        assertTrue(layout.getTrains().isEmpty());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        SimulationTestUtil.setUpSimulatedProfile();
        b = SimulationTestUtil.line(1000.0, "West", "Middle", "East");
        layout = new SimulatedLayout(true);
        throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
    }

    @AfterEach
    public void tearDown() {
        if (layout != null) {
            layout.dispose();
            layout = null;
        }
        b = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
