package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicLong;

import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link TurnoutTimes}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TurnoutTimesTest {

    private static final long S = 1_000_000_000L;

    private final AtomicLong now = new AtomicLong(100 * S);
    private TurnoutTimes times;

    @Test
    public void testTurnoutWithNoFeedback() {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        times = new TurnoutTimes(now::get);
        t.setCommandedState(Turnout.CLOSED);
        now.set(110 * S);
        t.setCommandedState(Turnout.THROWN);
        now.set(115 * S);
        assertEquals(Turnout.CLOSED, times.stateAt(t, 109 * S), "closed before it was thrown");
        assertEquals(TurnoutTimes.MOVING, times.stateAt(t, 111 * S), "may still be moving");
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(t, 113 * S), "thrown, as now");
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(t, 104 * S), "too long ago to judge");
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(t, 116 * S), "not yet");
    }

    @Test
    public void testTurnoutWithFeedbackMovingUntilItGetsThere() throws jmri.JmriException {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        Sensor fb = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        t.provideFirstFeedbackSensor("IS1");
        t.setFeedbackMode(Turnout.ONESENSOR);
        times = new TurnoutTimes(now::get);
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(t, 99 * S), "not moved: as now");
        now.set(110 * S);
        t.setCommandedState(Turnout.THROWN);
        now.set(113 * S);
        assertEquals(TurnoutTimes.MOVING, times.stateAt(t, 112 * S), "no feedback yet: moving");
        fb.setState(Sensor.ACTIVE); // got there
        now.set(114 * S);
        assertEquals(TurnoutTimes.MOVING, times.stateAt(t, 112 * S), "it was moving then");
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(t, 113 * S + 1), "thrown, as now");
    }

    @Test
    public void testNotATurnout() {
        times = new TurnoutTimes(now::get);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
        assertEquals(TurnoutTimes.AS_NOW, times.stateAt(s, 99 * S));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        if (times != null) {
            times.dispose();
        }
        JUnitUtil.tearDown();
    }
}
