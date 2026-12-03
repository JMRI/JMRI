package jmri.jmrit;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrix.internal.InternalSensorManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.jmrix.internal.InternalTurnoutManager;
import jmri.managers.ProxySensorManager;
import jmri.managers.ProxyTurnoutManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for SetUnknownSensorsInactiveAction and SetUnknownTurnoutsClosedAction.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SetUnknownStatesActionTest {

    private InternalSystemConnectionMemo layout;

    @Test
    public void testUnknownLayoutSensorsSetInactive() throws Exception {
        Sensor unknown = InstanceManager.getDefault(SensorManager.class).provideSensor("MS1");
        Sensor active = InstanceManager.getDefault(SensorManager.class).provideSensor("MS2");
        active.setKnownState(Sensor.ACTIVE);
        Sensor internal = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        assertEquals(Sensor.UNKNOWN, unknown.getKnownState());
        assertEquals(Sensor.UNKNOWN, internal.getKnownState());

        assertEquals(1, SetUnknownSensorsInactiveAction.setUnknownInactive());
        assertEquals(Sensor.INACTIVE, unknown.getKnownState(), "an unknown layout Sensor set Inactive");
        assertEquals(Sensor.ACTIVE, active.getKnownState(), "a known one left");
        assertEquals(Sensor.UNKNOWN, internal.getKnownState(), "an internal one left");
    }

    @Test
    public void testUnknownLayoutTurnoutsClosed() {
        Turnout unknown = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("MT1");
        Turnout thrown = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("MT2");
        thrown.setCommandedState(Turnout.THROWN);
        Turnout internal = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");

        List<Turnout> found = SetUnknownTurnoutsClosedAction.unknownTurnouts();
        assertEquals(List.of(unknown), found, "only the unknown layout Turnout");
        assertEquals(1, SetUnknownTurnoutsClosedAction.close(found, 1));
        assertEquals(Turnout.CLOSED, unknown.getCommandedState());
        assertEquals(Turnout.THROWN, thrown.getCommandedState());
        assertEquals(Turnout.UNKNOWN, internal.getKnownState());
    }

    @Test
    public void testTurnoutFeedbackSensors() throws Exception {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        TurnoutManager tm = InstanceManager.getDefault(TurnoutManager.class);
        Turnout one = tm.provideTurnout("MT1");
        one.provideFirstFeedbackSensor("MS1");
        one.setFeedbackMode(Turnout.ONESENSOR);
        Turnout two = tm.provideTurnout("MT2");
        two.provideFirstFeedbackSensor("MS2"); // thrown
        two.provideSecondFeedbackSensor("MS3"); // closed
        two.setFeedbackMode(Turnout.TWOSENSOR);
        Sensor other = sm.provideSensor("MS4");

        // the Sensors action leaves the feedback Sensors to their Turnouts, so
        // the TWOSENSOR Turnout is not made INCONSISTENT by both being INACTIVE
        assertEquals(1, SetUnknownSensorsInactiveAction.setUnknownInactive());
        assertEquals(Sensor.INACTIVE, other.getKnownState());
        for (String name : new String[]{"MS1", "MS2", "MS3"}) {
            assertEquals(Sensor.UNKNOWN, sm.getSensor(name).getKnownState(), name + " left");
        }
        assertEquals(Turnout.UNKNOWN, two.getKnownState());

        // closing: the TWOSENSOR Turnout's Thrown Sensor is set INACTIVE, its Closed Sensor left
        List<Turnout> found = SetUnknownTurnoutsClosedAction.unknownTurnouts();
        assertEquals(List.of(one, two), found);
        assertEquals(2, SetUnknownTurnoutsClosedAction.close(found, 1));
        assertEquals(Turnout.CLOSED, two.getCommandedState());
        assertEquals(Sensor.INACTIVE, sm.getSensor("MS2").getKnownState(), "Thrown Sensor cleared");
        assertEquals(Sensor.UNKNOWN, sm.getSensor("MS3").getKnownState(), "Closed Sensor left to the layout");
        assertEquals(Sensor.UNKNOWN, sm.getSensor("MS1").getKnownState(), "ONESENSOR Sensor left to the layout");

        // the layout reports the Turnout closed
        sm.getSensor("MS3").setKnownState(Sensor.ACTIVE);
        assertEquals(Turnout.CLOSED, two.getKnownState());

        // done the other way round, the Sensors action still leaves them, and the Turnout stays CLOSED
        assertEquals(0, SetUnknownSensorsInactiveAction.setUnknownInactive());
        assertEquals(Turnout.CLOSED, two.getKnownState());
    }

    @Test
    public void testThrownSensorAlreadyKnownIsLeft() throws Exception {
        TurnoutManager tm = InstanceManager.getDefault(TurnoutManager.class);
        Turnout two = tm.provideTurnout("MT2");
        two.provideFirstFeedbackSensor("MS2");
        two.provideSecondFeedbackSensor("MS3");
        two.setFeedbackMode(Turnout.TWOSENSOR);
        Sensor thrown = InstanceManager.getDefault(SensorManager.class).getSensor("MS2");
        thrown.setKnownState(Sensor.ACTIVE);
        assertEquals(List.of(two), SetUnknownTurnoutsClosedAction.unknownTurnouts());
        SetUnknownTurnoutsClosedAction.close(List.of(two), 1);
        assertEquals(Sensor.ACTIVE, thrown.getKnownState(), "the layout says thrown: left for it to report");
        assertEquals(Turnout.CLOSED, two.getCommandedState());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        // fix the internal managers first, then add a second connection, prefix M, standing for the layout's
        ((ProxySensorManager) InstanceManager.getDefault(SensorManager.class)).getInternalManager();
        ((ProxyTurnoutManager) InstanceManager.getDefault(TurnoutManager.class)).getInternalManager();
        layout = new InternalSystemConnectionMemo("M", "Layout", false);
        ((ProxySensorManager) InstanceManager.getDefault(SensorManager.class))
                .addManager(new InternalSensorManager(layout));
        ((ProxyTurnoutManager) InstanceManager.getDefault(TurnoutManager.class))
                .addManager(new InternalTurnoutManager(layout));
    }

    @AfterEach
    public void tearDown() {
        layout.dispose();
        JUnitUtil.tearDown();
    }
}
