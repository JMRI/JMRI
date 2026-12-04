package jmri.jmrix.tams.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.SimulatedSpeedSource.Command;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link TamsSimulatedSpeedSource}: P50X text commands a simulated
 * TAMS command station is sent, written out here from the P50X command set,
 * read as a decoder receives their speed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TamsSimulatedSpeedSourceTest {

    private final DccLocoAddress three = new DccLocoAddress(3, false);
    private TamsSimulatedSpeedSource s;
    private final List<DccLocoAddress> told = new ArrayList<>();

    /** The bytes of a text command, in hexadecimal, as the simulator tells them. */
    private static String bytes(String text) {
        StringBuilder b = new StringBuilder();
        for (char c : text.toCharArray()) {
            b.append(b.length() == 0 ? "" : " ").append(String.format("%02X", (int) c));
        }
        return b.toString();
    }

    @Test
    public void testSpeedAndDirection() {
        assertNull(s.getCommand(three), "nothing sent yet");
        s.messageReceived(bytes("xL 3,65,,f,,,,\r"), 1);
        Command c = s.getCommand(three);
        assertEquals(64, c.getSpeedStep(), "65 is step 64: 0 stop, 1 emergency stop, then the steps");
        assertEquals(SpeedStepMode.NMRA_DCC_128, c.getMode());
        assertTrue(c.isForward());
        s.messageReceived(bytes("xL 1234,127,,r,,,,\r"), 2);
        c = s.getCommand(new DccLocoAddress(1234, true));
        assertEquals(126, c.getSpeedStep());
        assertFalse(c.isForward());
        s.messageReceived(bytes("xL 3,0,,f,,,,\r"), 3);
        assertEquals(0, s.getCommand(three).getSpeedStep());
        assertFalse(s.getCommand(three).isEmergencyStop());
        assertEquals(List.of(three, new DccLocoAddress(1234, true), three), told);
    }

    @Test
    public void testEmergencyStop() {
        s.messageReceived(bytes("xL 3,65,,r,,,,\r"), 1);
        s.messageReceived(bytes("xL 3,1,,r,,,,\r"), 2);
        assertTrue(s.getCommand(three).isEmergencyStop());
        assertFalse(s.getCommand(three).isForward());
    }

    @Test
    public void testFieldsLeftOutKeepTheirValue() {
        s.messageReceived(bytes("xL 3,65,,r\r"), 1);
        s.messageReceived(bytes("xL 3,40\r"), 2); // no direction: as it was
        assertEquals(39, s.getCommand(three).getSpeedStep());
        assertFalse(s.getCommand(three).isForward());
        s.messageReceived(bytes("xL 3,,1,,\r"), 3); // light only
        s.messageReceived(bytes("xL 3\r"), 4); // a query
        assertEquals(39, s.getCommand(three).getSpeedStep());
        assertEquals(2, told.size(), "neither changed anything");
    }

    @Test
    public void testOtherCommandsIgnored() {
        s.messageReceived("99 53 52 30", 1); // a binary command
        s.messageReceived(bytes("xF 3\r"), 2); // functions
        s.messageReceived(bytes("xL 3,200,,f\r"), 3); // speed out of range
        s.messageReceived("zz", 4); // not bytes
        assertNull(s.getCommand(three));
        assertTrue(told.isEmpty());
    }

    @Test
    public void testTwoCommandsInOneRead() {
        s.messageReceived(bytes("xL 3,10,,f,,,,\rxL 4,20,,r,,,,\r"), 1);
        assertEquals(9, s.getCommand(three).getSpeedStep());
        assertEquals(19, s.getCommand(new DccLocoAddress(4, false)).getSpeedStep());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        s = new TamsSimulatedSpeedSource();
        s.addCommandListener(told::add);
    }

    @AfterEach
    public void tearDown() {
        s = null;
        JUnitUtil.tearDown();
    }
}
