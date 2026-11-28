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
