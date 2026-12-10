package jmri.jmrix.direct.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.NmraPacket;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.SimulatedSpeedSource.Command;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link DirectSimulatedSpeedSource}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DirectSimulatedSpeedSourceTest {

    @Test
    public void testSpeedFromTheSerialSignal() {
        DirectSimulatedSpeedSource source = new DirectSimulatedSpeedSource();
        List<DccLocoAddress> told = new ArrayList<>();
        source.addCommandListener(told::add);
        DccLocoAddress three = new DccLocoAddress(3, false);
        assertNull(source.getCommand(three), "nothing sent yet");

        source.messageReceived(DccSignalReaderTest.serial(NmraPacket.speedStep128Packet(3, false, 41, false)), 7);
        Command c = source.getCommand(three);
        assertNotNull(c);
        assertEquals(40, c.getSpeedStep(), "speed value 41 is step 40");
        assertEquals(SpeedStepMode.NMRA_DCC_128, c.getMode());
        assertFalse(c.isForward());
        assertFalse(c.isEmergencyStop());
        assertEquals(7, c.getTimeNanos());
        assertEquals(List.of(three), told);

        source.messageReceived(DccSignalReaderTest.serial(NmraPacket.speedStep128Packet(3, false, 41, false)), 9);
        assertEquals(1, told.size(), "the same packet again changes nothing");

        source.messageReceived(DccSignalReaderTest.serial(NmraPacket.speedStep128Packet(3, false, 1, true)), 11);
        assertTrue(source.getCommand(three).isEmergencyStop());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
