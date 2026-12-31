package jmri.jmrix.roco.z21.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.SimulatedSpeedSource.Command;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link Z21SimulatedSpeedSource}: the XpressNet part (LAN_X) of the
 * messages a simulated Z21 is sent, written out byte by byte from the Z21 LAN
 * protocol specification, read as a decoder receives their speed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class Z21SimulatedSpeedSourceTest {

    private Z21SimulatedSpeedSource s;
    private final List<DccLocoAddress> told = new ArrayList<>();

    @Test
    public void testSetLocoDrive() {
        // LAN_X_SET_LOCO_DRIVE, 128 steps, address 3 (below 128: high byte 0), forward, 0x40: step 63
        s.messageReceived("E4 13 00 03 C0 34", 1);
        Command c = s.getCommand(new DccLocoAddress(3, false));
        assertEquals(63, c.getSpeedStep());
        assertEquals(SpeedStepMode.NMRA_DCC_128, c.getMode());
        assertTrue(c.isForward());
        // 28 steps, address 1234 (0x04D2, the high byte with its two highest bits set), reverse, 0x14: step 6
        s.messageReceived("E4 12 C4 D2 14 F4", 2);
        c = s.getCommand(new DccLocoAddress(1234, true));
        assertEquals(SpeedStepMode.NMRA_DCC_28, c.getMode());
        assertEquals(6, c.getSpeedStep());
        assertFalse(c.isForward());
        // 14 steps, address 127 (still below 128: high byte 0), forward, value 6: step 5
        s.messageReceived("E4 10 00 7F 86 0D", 3);
        assertEquals(5, s.getCommand(new DccLocoAddress(127, false)).getSpeedStep());
        assertEquals(3, told.size());
    }

    @Test
    public void testSetStop() {
        s.messageReceived("E4 13 00 03 C0 34", 1);
        s.messageReceived("80 80", 2); // LAN_X_SET_STOP: every loco stops
        Command c = s.getCommand(new DccLocoAddress(3, false));
        assertTrue(c.isEmergencyStop());
        assertTrue(c.isForward(), "keeps its direction");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        s = new Z21SimulatedSpeedSource();
        s.addCommandListener(told::add);
    }

    @AfterEach
    public void tearDown() {
        s = null;
        JUnitUtil.tearDown();
    }
}
