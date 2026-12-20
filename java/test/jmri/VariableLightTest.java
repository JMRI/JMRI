package jmri;

import jmri.implementation.AbstractVariableLight;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the VariableLight class
 *
 * @author Daniel Bergqvist Copyright (C) 2020
 */
public class VariableLightTest {

    @Test
    public void testIsConsistentState() {
        MyVariableLight light = new MyVariableLight("IL1");

        light.setState(VariableLight.ON);
        assertTrue( light.isConsistentState(), "State is consistent");

        light.setState(VariableLight.OFF);
        assertTrue( light.isConsistentState(), "State is consistent");

        light.setState(VariableLight.INTERMEDIATE);
        assertTrue( light.isConsistentState(), "State is consistent");

        light.setState(VariableLight.TRANSITIONINGTOFULLON);
        assertFalse( light.isConsistentState(), "State is not consistent");

        light.setState(VariableLight.TRANSITIONINGHIGHER);
        assertFalse( light.isConsistentState(), "State is not consistent");

        light.setState(VariableLight.TRANSITIONINGLOWER);
        assertFalse( light.isConsistentState(), "State is not consistent");

        light.setState(VariableLight.TRANSITIONINGTOFULLOFF);
        assertFalse( light.isConsistentState(), "State is not consistent");

        light.setState(VariableLight.TRANSITIONING);
        assertFalse( light.isConsistentState(), "State is not consistent");
    }

    @Test
    public void testAnalogValueFromFullOnOrOff() throws jmri.JmriException {
        // the value asked for decides, not the intensity the light is at
        AnalogLight light = new AnalogLight("IL2");
        light.setCommandedAnalogValue(1.0);
        assertEquals(VariableLight.ON, light.getState(), "full on");
        light.setCommandedAnalogValue(0.4);
        assertEquals(VariableLight.INTERMEDIATE, light.getState(), "from full on to part way");
        assertEquals(0.4, light.getCurrentIntensity(), 0.0001);
        assertEquals(0.4, light.sent, 0.0001, "sent to the layout");
        light.setCommandedAnalogValue(0.0);
        assertEquals(VariableLight.OFF, light.getState(), "off");
        light.setCommandedAnalogValue(0.6);
        assertEquals(VariableLight.INTERMEDIATE, light.getState(), "from off to part way");
        assertEquals(0.6, light.getCurrentIntensity(), 0.0001);
    }

    @Test
    public void testAnalogValueFollowsTransitionTime() throws jmri.JmriException {
        AnalogLight light = new AnalogLight("IL3");
        light.setCommandedAnalogValue(1.0);
        assertEquals(VariableLight.ON, light.getState(), "full on");
        // 100 steps over 2 fast minutes: half the range each fast minute
        light.setTransitionTime(2.0);
        light.sent = -1.0;

        light.setCommandedAnalogValue(0.4);
        assertEquals(VariableLight.TRANSITIONINGLOWER, light.getState(), "transition started");
        assertEquals(1.0, light.getCurrentIntensity(), 0.0001, "no jump to the value");
        assertEquals(-1.0, light.sent, 0.0001, "nothing sent yet");

        clock.setTime(java.time.Instant.EPOCH.plusSeconds(60));
        assertEquals(VariableLight.TRANSITIONINGLOWER, light.getState(), "after one fast minute");
        assertEquals(0.5, light.getCurrentIntensity(), 0.0001);
        assertEquals(0.5, light.sent, 0.0001, "first step sent");

        clock.setTime(java.time.Instant.EPOCH.plusSeconds(120));
        assertEquals(VariableLight.INTERMEDIATE, light.getState(), "after two fast minutes");
        assertEquals(0.4, light.getCurrentIntensity(), 0.0001);
        assertEquals(0.4, light.sent, 0.0001, "value reached");
    }

    @Test
    public void testAnalogValueNotANumber() {
        AnalogLight light = new AnalogLight("IL4");
        assertThrows(IllegalArgumentException.class, () -> light.setCommandedAnalogValue(Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> light.setCommandedAnalogValue(Double.POSITIVE_INFINITY));
    }

    private static class AnalogLight extends AbstractVariableLight {

        double sent = -1.0;

        AnalogLight(String systemName) {
            super(systemName);
        }

        @Override
        protected void sendIntensity(double intensity) {
            sent = intensity;
        }

        @Override
        protected void sendOnOffCommand(int newState) {
        }

        @Override
        protected int getNumberOfSteps() {
            return 100;
        }
    }

    private jmri.Timebase clock;

    @BeforeEach
    public void setUp() {
        jmri.util.JUnitUtil.setUp();
        jmri.util.JUnitUtil.initTimeProviderManager();

        clock = jmri.InstanceManager.getDefault(jmri.Timebase.class);
        clock.setRun(false);
        clock.setTime(java.time.Instant.EPOCH);  // just a specific time
     }

    @AfterEach
    public void tearDown() {
          jmri.util.JUnitUtil.tearDown();

          // the light has registered a listener to the
          // previous timebase, but we've stopped that.

          // force a new default Timebase object
          InstanceManager.reset(jmri.Timebase.class);
    }


    private static class MyVariableLight extends AbstractVariableLight {

        MyVariableLight(String systemName) {
            super(systemName);
        }

        @Override
        public void setState(int newState) {
            mState = newState;
        }

        @Override
        protected void sendIntensity(double intensity) {
            throw new UnsupportedOperationException("Not supported");
        }

        @Override
        protected void sendOnOffCommand(int newState) {
            // Do nothing
        }

        @Override
        protected int getNumberOfSteps() {
            throw new UnsupportedOperationException("Not supported");
        }

    }

}
