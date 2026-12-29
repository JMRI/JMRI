package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Transit;
import jmri.TransitSection;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Scenarios for Pause Allocation on Sensor, set on a Section of a Transit in
 * the Add/Edit Transit window: "a sensor that when Active will stop
 * allocating sections" (its help), "after allocating this section" (its tool
 * tip). An automatic train runs round
 * {@link SimulationTestLayouts#loopWithPassingLoop()} from Line1 to Main, and
 * waits at the end of that Section until the sensor goes inactive.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class PauseAllocationScenarioTest {

    private DispatcherScenario s;

    private static void set(Sensor sensor, int state) {
        try {
            sensor.setKnownState(state);
        } catch (JmriException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void testTrainWaitsWhileThePauseSensorIsActive() throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        Sensor pause = InstanceManager.getDefault(SensorManager.class).provideSensor("ISPause");
        set(pause, Sensor.ACTIVE);
        for (TransitSection ts : t.getTransitSectionList()) {
            if (ts.getSection() == line34) {
                ts.setStopAllocatingSensor("ISPause");
            }
        }
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        ActiveTrain at = s.run(s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main"));

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "train into Line4");
        s.waitForStop(at, train);
        assertEquals(Section.FREE, west.getState(), "nothing allocated beyond the Section with the sensor");
        assertEquals(s.block("Line4"), SimulationTestUtil.truth(train).getFrontBlock(),
                "the train waits at the end of it: " + s.events());

        set(pause, Sensor.INACTIVE);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train on into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "and on to its destination");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
