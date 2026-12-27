package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train whose start is delayed until a sensor is active, run on the
 * simulated loop: it waits while the sensor is inactive and starts when the
 * sensor goes active; and it starts at once if the sensor is active already
 * when the train is loaded.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DelayedStartSensorScenarioTest {

    private DispatcherScenario s;
    private Sensor start;

    private TrainInfo startOnSensor() throws NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Transit t = s.transit("Round", line12, line34);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Line4");
        info.setDelayedStart(ActiveTrain.SENSORDELAY);
        info.setDelaySensorName(start.getSystemName());
        info.setResetStartSensor(true);
        return info;
    }

    private void set(int state) {
        ThreadingUtil.runOnLayout(() -> {
            try {
                start.setKnownState(state);
            } catch (JmriException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Test
    public void testStartsWhenTheSensorGoesActive() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        set(Sensor.INACTIVE);
        ActiveTrain at = s.run(startOnSensor());
        assertFalse(at.getStarted(), "waits for its start sensor");

        set(Sensor.ACTIVE);
        s.waitFor(at::getStarted, "started");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2"), "train into Line2");
        assertEquals(Sensor.INACTIVE, start.getKnownState(), "start sensor set back to inactive");
    }

    @Test
    public void testStartsAtOnceWhenTheSensorIsActiveAlready() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        set(Sensor.ACTIVE);
        ActiveTrain at = s.run(startOnSensor());
        assertTrue(at.getStarted(), "started as it was loaded");
        assertEquals(Sensor.INACTIVE, start.getKnownState(), "start sensor set back to inactive");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2"), "train into Line2");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        start = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_START");
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
