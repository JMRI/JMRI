package jmri.jmrix.can.cbus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.SignalSystem;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.ConfigurationManager;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.profile.NullProfile;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the aspect a CBUS cab signal sends, with and without the
 * connection's preference to send aspects of any signal system, and of that
 * preference.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class CbusCabSignalAspectTest {

    @TempDir
    File tempDir;

    private CanSystemConnectionMemo memo;
    private TrafficControllerScaffold tc;

    /**
     * A cab signal for loco 1234 whose next mast is the one given.
     */
    private CbusCabSignal cabSignalFacing(SignalMast mast) {
        return new CbusCabSignal(memo, new DccLocoAddress(1234, true)) {
            @Override
            public SignalMast getNextMast() {
                return mast;
            }
        };
    }

    private SignalMast mast(String system, String mapping, String aspect) {
        SignalMast mast = InstanceManager.getDefault(SignalMastManager.class)
                .provideSignalMast("IF$vsm:" + system + ":" + mapping + "($" + (++mastCount) + ")");
        mast.setAspect(aspect);
        return mast;
    }
    private int mastCount = 0;

    /**
     * Send the cab signal's aspect, and return the CABDAT frame sent.
     */
    private CanMessage sent(CbusCabSignal cabSignal) {
        int before = tc.outbound.size();
        cabSignal.forwardAspectToLayout();
        assertEquals(before + 1, tc.outbound.size(), "one frame sent");
        CanMessage m = tc.outbound.get(tc.outbound.size() - 1);
        assertEquals(CbusConstants.CBUS_CABDAT, m.getElement(0), "CABDAT");
        return m;
    }

    private void setAspectFromSpeed(boolean on) {
        memo.get(CbusPreferences.class).setCabSignalAspectFromSpeed(memo.getSystemPrefix(), on);
    }

    @Test
    public void testOtherSignalSystemSentAsUnknownUnlessSwitchedOn() {
        CbusCabSignal cabSignal = cabSignalFacing(mast("basic", "one-searchlight", "Approach"));
        assertEquals(CbusCabSignal.ASPECT_UNKNOWN, sent(cabSignal).getElement(4), "off: unknown, as before");
        setAspectFromSpeed(true);
        assertEquals(CbusCabSignal.ASPECT_CAUTION, sent(cabSignal).getElement(4), "on: Approach is Medium speed");
        setAspectFromSpeed(false);
        assertEquals(CbusCabSignal.ASPECT_UNKNOWN, sent(cabSignal).getElement(4), "off again: unknown");
        cabSignal.dispose();
    }

    @Test
    public void testOtherSignalSystemAspectsWhenSwitchedOn() {
        setAspectFromSpeed(true);
        String[][] expected = {
            // aspect, its speed in basic
            {"Clear", "3"}, // Normal
            {"Approach", "1"}, // Medium
            {"Diverging Clear", "1"}, // Medium
            {"Diverging Approach", "1"}, // Limited
            {"Stop", "0"}, // Stop
        };
        for (String[] e : expected) {
            CbusCabSignal cabSignal = cabSignalFacing(mast("basic", "two-searchlight", e[0]));
            CanMessage m = sent(cabSignal);
            assertEquals(Integer.parseInt(e[1]), m.getElement(4), e[0]);
            assertEquals(0, m.getElement(5), e[0] + ": second aspect byte");
            assertEquals(0xff, m.getElement(6), e[0] + ": speed unknown");
            cabSignal.dispose();
        }
    }

    @Test
    public void testBr2003AspectsSentByNameWhetherOrNotSwitchedOn() {
        String[][] expected = {
            // aspect, first byte, second byte
            {"Danger", "0", "0"},
            {"Caution", "1", "0"},
            {"Preliminary Caution", "2", "0"},
            {"Proceed", "3", "0"},
            {"Off", "4", "0"},
            {"Flash Caution", "1", "1"},
            {"Flash Preliminary Caution", "2", "1"},
        };
        for (boolean on : new boolean[]{false, true}) {
            setAspectFromSpeed(on);
            for (String[] e : expected) {
                CbusCabSignal cabSignal = cabSignalFacing(mast("BR-2003", "4-c", e[0]));
                CanMessage m = sent(cabSignal);
                assertEquals(Integer.parseInt(e[1]), m.getElement(4), e[0] + (on ? " on" : " off"));
                assertEquals(Integer.parseInt(e[2]), m.getElement(5), e[0] + (on ? " on" : " off"));
                cabSignal.dispose();
            }
        }
    }

    @Test
    public void testFromSpeedNeverSendsPreliminaryCaution() {
        // AAR-1946 Approach means stop at the next signal, with the speed
        // BR-2003 gives Preliminary Caution
        assertEquals(CbusCabSignal.ASPECT_CAUTION,
                CbusCabSignal.firstAspectByteFromSpeed(mast("AAR-1946", "SL-1-high-abs", "Approach"), "Approach"));
        assertEquals(CbusCabSignal.ASPECT_CALL_ON,
                CbusCabSignal.firstAspectByteFromSpeed(mast("AAR-1946", "SL-1-high-abs", "Restricting"), "Restricting"));
        // BR-2003 by speed agrees with BR-2003 by name, except Preliminary Caution
        assertEquals(CbusCabSignal.ASPECT_PROCEED, fromSpeed("BR-2003", "Proceed"));
        assertEquals(CbusCabSignal.ASPECT_CAUTION, fromSpeed("BR-2003", "Preliminary Caution"));
        assertEquals(CbusCabSignal.ASPECT_CAUTION, fromSpeed("BR-2003", "Caution"));
        assertEquals(CbusCabSignal.ASPECT_CALL_ON, fromSpeed("BR-2003", "Off"));
        assertEquals(CbusCabSignal.ASPECT_DANGER, fromSpeed("BR-2003", "Danger"));
    }

    private int fromSpeed(String system, String aspect) {
        return CbusCabSignal.firstAspectByteFromSpeed(mast(system, "4-c", aspect), aspect);
    }

    @Test
    public void testFromSpeedNumbersAndUnknownSpeeds() {
        SignalSystem system = mock(SignalSystem.class);
        SignalMast mast = mock(SignalMast.class);
        when(mast.getSignalSystem()).thenReturn(system);
        when(system.getProperty("A", "speed")).thenReturn("100"); // Normal is 100
        when(system.getProperty("B", "speed")).thenReturn("40");
        when(system.getProperty("C", "speed")).thenReturn("12");
        when(system.getProperty("D", "speed")).thenReturn("0");
        when(system.getProperty("E", "speed")).thenReturn("NoSuchSpeed");
        when(system.getProperty("F", "speed")).thenReturn(null);
        assertEquals(CbusCabSignal.ASPECT_PROCEED, CbusCabSignal.firstAspectByteFromSpeed(mast, "A"));
        assertEquals(CbusCabSignal.ASPECT_CAUTION, CbusCabSignal.firstAspectByteFromSpeed(mast, "B"));
        assertEquals(CbusCabSignal.ASPECT_CALL_ON, CbusCabSignal.firstAspectByteFromSpeed(mast, "C"));
        assertEquals(CbusCabSignal.ASPECT_DANGER, CbusCabSignal.firstAspectByteFromSpeed(mast, "D"));
        assertEquals(CbusCabSignal.ASPECT_UNKNOWN, CbusCabSignal.firstAspectByteFromSpeed(mast, "E"));
        assertEquals(CbusCabSignal.ASPECT_UNKNOWN, CbusCabSignal.firstAspectByteFromSpeed(mast, "F"));
    }

    @Test
    public void testSwitchedOnForOneConnectionOnly() {
        CanSystemConnectionMemo other = new CanSystemConnectionMemo("M2");
        other.setProtocol(ConfigurationManager.MERGCBUS);
        TrafficControllerScaffold otherTc = new TrafficControllerScaffold();
        other.setTrafficController(otherTc);
        CbusCabSignal otherCabSignal = new CbusCabSignal(other, new DccLocoAddress(1234, true)) {
            @Override
            public SignalMast getNextMast() {
                return mast("basic", "one-searchlight", "Approach");
            }
        };
        setAspectFromSpeed(true);
        otherCabSignal.forwardAspectToLayout();
        assertEquals(CbusCabSignal.ASPECT_UNKNOWN, otherTc.outbound.get(0).getElement(4), "other connection still off");
        otherCabSignal.dispose();
        otherTc.terminateThreads();
        other.dispose();
    }

    @Test
    public void testPreferenceKeptPerConnection() {
        CbusPreferences t = new CbusPreferences();
        Assertions.assertFalse(t.getCabSignalAspectFromSpeed("M"), "off unless switched on");
        Assertions.assertFalse(t.getCabSignalAspectFromSpeed("M2"), "off unless switched on");

        t.setCabSignalAspectFromSpeed("M2", true);
        Assertions.assertFalse(t.getCabSignalAspectFromSpeed("M"), "other connection unchanged");
        Assertions.assertTrue(t.getCabSignalAspectFromSpeed("M2"), "switched on");
        JUnitUtil.resetPreferencesProviders(); // so that they are read from the profile, as when JMRI starts
        t = new CbusPreferences();
        Assertions.assertTrue(t.getCabSignalAspectFromSpeed("M2"), "kept");
        Assertions.assertFalse(t.getCabSignalAspectFromSpeed("M"), "other connection still off");

        t.setCabSignalAspectFromSpeed("M2", false);
        JUnitUtil.resetPreferencesProviders();
        Assertions.assertFalse(new CbusPreferences().getCabSignalAspectFromSpeed("M2"), "switched off and kept");
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(tempDir));
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initMemoryManager();
        InstanceManager.setDefault(jmri.BlockManager.class, new jmri.BlockManager());
        JUnitUtil.initLayoutBlockManager();
        JUnitUtil.initDefaultSignalMastManager();
        JUnitUtil.initSignalMastLogicManager();
        memo = new CanSystemConnectionMemo();
        memo.setProtocol(ConfigurationManager.MERGCBUS);
        tc = new TrafficControllerScaffold();
        memo.setTrafficController(tc);
    }

    @AfterEach
    public void tearDown() {
        tc.terminateThreads();
        memo.dispose();
        memo = null;
        tc = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
