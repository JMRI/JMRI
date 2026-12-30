package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Timebase;
import jmri.TrainRecord;
import jmri.Transit;
import jmri.Turnout;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.jmrit.trainrecord.TrainTrackingWarnings.Warning;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A simulated train held up by a turnout locked against it is late, and is
 * warned of, with the alarm Sensor active; let go, it arrives, and the warning
 * goes.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class LateTrainScenarioTest {

    private DispatcherScenario s;

    /** The fast clock ticks on, minute by minute, faster than it would by itself. */
    private static void minutes(int n) {
        Timebase clock = InstanceManager.getDefault(Timebase.class);
        for (int i = 0; i < n; i++) {
            ThreadingUtil.runOnGUI(() -> clock.setTime(new Date(clock.getTime().getTime() + 60_000)));
        }
    }

    private static List<Warning> late() {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            List<Warning> late = InstanceManager.getDefault(TrainTrackingWarnings.class).getWarnings();
            late.removeIf(w -> w.getKind() != Warning.Kind.LATE);
            return late;
        });
    }

    @Test
    public void testHeldUpThenArrives() throws IOException, NamedBean.BadNameException {
        Sensor bell = InstanceManager.getDefault(SensorManager.class).provideSensor("ISBELL");
        InstanceManager.getDefault(TrainTrackingPreferences.class).setAlarmSensor("ISBELL");
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line3, line4, west, main);
        VirtualTrain train = s.place("Up", loco, 200, "Line3", "Line2", 600);
        Turnout turnout = s.layout().turnout("West");
        Object yard = "the yard";
        ThreadingUtil.runOnLayout(() -> {
            turnout.setCommandedState(Turnout.THROWN);
            turnout.lock(yard, Turnout.THROWN);
            InstanceManager.getDefault(Timebase.class).setRun(true);
        });
        TrainInfo info = s.trainInfo(t, loco, 200, "Line3", "Main");
        info.setWarnIfLateMinutes(10);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> String.valueOf(at.getWaitingFor()).contains(turnout.getDisplayName()),
                "waits for the turnout");
        TrainRecord record = Objects.requireNonNull(at.getTrainRecord());
        s.waitFor(() -> record.getBlocks().equals(List.of(s.block("Line4"))), "and has come up to it");
        minutes(9);
        assertTrue(late().isEmpty(), "in time still");
        minutes(3);
        s.waitFor(() -> late().size() == 1, "warned that it is late");
        assertEquals("Train late: " + loco.getId() + ", given 10 min, now in Line4, waiting for " + at.getWaitingFor(),
                late().get(0).getTitle());
        assertEquals(Sensor.ACTIVE, bell.getKnownState(), "the alarm sounds");

        ThreadingUtil.runOnLayout(() -> turnout.unlock(yard));
        s.waitForStop(at, train);
        s.waitFor(() -> late().isEmpty(), "arrived: no longer late");
        assertEquals(ActiveTrain.DONE, at.getStatus());
        s.waitFor(() -> bell.getKnownState() == Sensor.INACTIVE, "the alarm stops");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        InstanceManager.setDefault(TrainTrackingPreferences.class, p);
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
