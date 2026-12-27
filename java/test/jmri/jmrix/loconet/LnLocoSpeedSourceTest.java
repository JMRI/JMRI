package jmri.jmrix.loconet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link LnLocoSpeedSource}, with LocoNet messages written out by
 * hand from the LocoNet Personal Edition and Digitrax's expanded slot
 * messages.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LnLocoSpeedSourceTest {

    private LocoNetInterfaceScaffold lnis;
    private SlotManager slotManager;
    private LocoNetSystemConnectionMemo memo;
    private LnLocoSpeedSource source;
    private final List<String> heard = new ArrayList<>();

    private final LocoSpeedSource.Listener listener = new LocoSpeedSource.Listener() {
        @Override
        public void speedCommanded(LocoAddress address, float speed, boolean forward, long timeNanos) {
            heard.add(address.getNumber() + (((DccLocoAddress) address).isLongAddress() ? "L" : "S") + " "
                    + speed + (forward ? " fwd" : " rev"));
        }

        @Override
        public void released(LocoAddress address, long timeNanos) {
            heard.add(address.getNumber() + " released");
        }
    };

    /** A slot read: OPC_SL_RD_DATA. */
    private static LocoNetMessage slotRead(int slot, int stat, int address, int speed, int dirf) {
        return new LocoNetMessage(new int[]{0xE7, 0x0E, slot, stat, address & 0x7f, speed, dirf, 0x07, 0x00,
            (address >> 7) & 0x7f, 0x00, 0x00, 0x00, 0x00});
    }

    private static LocoNetMessage msg(int... bytes) {
        return new LocoNetMessage(bytes);
    }

    private void send(LocoNetMessage m) {
        lnis.sendTestMessage(m);
    }

    /** In use, 128 steps. */
    private static final int IN_USE_128 = LnConstants.LOCO_IN_USE | LnConstants.DEC_MODE_128;
    /** Common, 128 steps. */
    private static final int COMMON_128 = LnConstants.LOCO_COMMON | LnConstants.DEC_MODE_128;

    @Test
    public void testSpeedAndDirectionOfASlotInUse() {
        send(slotRead(5, IN_USE_128, 3, 0, 0));
        send(msg(0xA0, 5, 64, 0));
        send(msg(0xA0, 5, 64, 0)); // a repeat, as throttles send
        send(msg(0xA1, 5, LnConstants.DIRF_DIR, 0));
        send(msg(0xA0, 5, 1, 0)); // emergency stop
        assertEquals(List.of("3S 0.0 fwd", "3S 0.5 fwd", "3S 0.5 rev", "3S -1.0 rev"), heard);
    }

    @Test
    public void testSpeedNowReportedWhenAsked() {
        send(slotRead(5, IN_USE_128, 3, 0, 0));
        send(msg(0xA0, 5, 64, 0));
        List<String> now = new ArrayList<>();
        LocoSpeedSource.Listener asking = new LocoSpeedSource.Listener() {
            @Override
            public void speedCommanded(LocoAddress address, float speed, boolean forward, long timeNanos) {
                now.add(address.getNumber() + " " + speed + (forward ? " fwd" : " rev"));
            }

            @Override
            public void released(LocoAddress address, long timeNanos) {
                now.add(address.getNumber() + " released");
            }
        };
        source.reportSpeedNow(new DccLocoAddress(4, false), asking);
        assertEquals(List.of(), now, "no slot for it");
        source.reportSpeedNow(new DccLocoAddress(3, false), asking);
        assertEquals(List.of("3 0.5 fwd"), now);
        send(msg(0xB5, 5, COMMON_128, 0));
        now.clear();
        source.reportSpeedNow(new DccLocoAddress(3, false), asking);
        assertEquals(List.of(), now, "its slot is no longer in use");
    }

    @Test
    public void testSlotSetCommonIsARelease() {
        send(slotRead(5, IN_USE_128, 3, 64, 0));
        send(msg(0xB5, 5, COMMON_128, 0));
        send(msg(0xA0, 5, 0, 0)); // a command for the common slot: something drives the loco
        assertEquals(List.of("3S 0.5 fwd", "3 released", "3S 0.0 fwd"), heard);
    }

    @Test
    public void testCommonSlotReadIsNotReported() {
        send(slotRead(5, COMMON_128, 3, 64, 0));
        assertEquals(List.of(), heard);
    }

    @Test
    public void testLongAddressAndTwentyEightSteps() {
        send(slotRead(9, LnConstants.LOCO_IN_USE | LnConstants.DEC_MODE_28, 1234, 0, 0));
        send(msg(0xA0, 9, 12 + 4 * 14, 0)); // step 14 of 28
        assertEquals(List.of("1234L 0.0 fwd", "1234L 0.5 fwd"), heard);
    }

    @Test
    public void testSlotGivenToAnotherLoco() {
        send(slotRead(5, IN_USE_128, 3, 0, 0));
        send(slotRead(5, IN_USE_128, 4, 0, 0));
        assertEquals(List.of("3S 0.0 fwd", "3 released", "4S 0.0 fwd"), heard);
    }

    @Test
    public void testCommandForAnUnknownSlot() {
        DccLocoAddress three = new DccLocoAddress(3, false);
        assertTrue(source.hearsEveryCab(three));
        send(msg(0xA0, 7, 64, 0));
        assertEquals(List.of(), heard, "can't say which loco");
        assertFalse(source.hearsEveryCab(three), "a throttle not followed");
        send(slotRead(7, IN_USE_128, 3, 64, 0));
        assertTrue(source.hearsEveryCab(three));
        assertEquals(List.of("3S 0.5 fwd"), heard);
    }

    @Test
    public void testEmergencyStopOfEveryLoco() {
        send(slotRead(5, IN_USE_128, 3, 64, 0));
        send(slotRead(6, IN_USE_128, 4, 0, LnConstants.DIRF_DIR));
        send(slotRead(8, COMMON_128, 5, 64, 0));
        heard.clear();
        send(msg(LnConstants.OPC_IDLE, 0x7A));
        assertEquals(2, heard.size());
        assertTrue(heard.contains("3S -1.0 fwd"));
        assertTrue(heard.contains("4S -1.0 rev"));
    }

    @Test
    public void testExpandedSlot() {
        int slot = 100;
        int throttleId = 0x12;
        int[] read = new int[21];
        read[0] = LnConstants.OPC_EXP_RD_SL_DATA;
        read[1] = 0x15;
        read[2] = slot >> 7;
        read[3] = slot & 0x7f;
        read[4] = IN_USE_128;
        read[5] = 1234 & 0x7f;
        read[6] = 1234 >> 7;
        read[18] = throttleId;
        send(msg(read));
        send(msg(LnConstants.OPC_EXP_SEND_FUNCTION_OR_SPEED_AND_DIR, slot >> 7, slot & 0x7f, throttleId, 64, 0));
        send(msg(LnConstants.OPC_EXP_SEND_FUNCTION_OR_SPEED_AND_DIR, (slot >> 7) | 0x08, slot & 0x7f, throttleId, 64,
                0));
        assertEquals(List.of("1234L 0.0 fwd", "1234L 0.5 fwd", "1234L 0.5 rev"), heard);
    }

    @Test
    public void testSystemSlotsAreLeftAlone() {
        send(slotRead(124, IN_USE_128, 3, 64, 0));
        assertEquals(List.of(), heard);
    }

    @Test
    public void testSpeedSettings() {
        assertEquals(0f, LnLocoSpeedSource.toSpeedSetting(0, LnConstants.DEC_MODE_128));
        assertEquals(-1f, LnLocoSpeedSource.toSpeedSetting(1, LnConstants.DEC_MODE_28));
        assertEquals(1f, LnLocoSpeedSource.toSpeedSetting(127, LnConstants.DEC_MODE_128));
        assertEquals(1f, LnLocoSpeedSource.toSpeedSetting(124, LnConstants.DEC_MODE_28));
        assertEquals(0f, LnLocoSpeedSource.toSpeedSetting(15, LnConstants.DEC_MODE_14));
        assertEquals(1f, LnLocoSpeedSource.toSpeedSetting(120, LnConstants.DEC_MODE_14));
    }

    @Test
    public void testDisposeStopsListening() {
        int before = lnis.numListeners();
        source.dispose();
        assertEquals(before - 1, lnis.numListeners());
        assertFalse(source.hearsEveryCab(new DccLocoAddress(3, false)));
    }

    @Test
    public void testConnectionProvidesTheSource() {
        LocoNetSystemConnectionMemo m = new LocoNetSystemConnectionMemo();
        m.setLnTrafficController(new LocoNetInterfaceScaffold(m));
        m.configureCommandStation(LnCommandStationType.COMMAND_STATION_DCS100, false, false, false, false, false);
        m.configureManagers();
        LnLocoSpeedSource s = m.getLocoSpeedSource();
        assertTrue(m.provides(LocoSpeedSource.class));
        assertTrue(InstanceManager.getList(LocoSpeedSource.class).contains(s));
        m.dispose();
        assertFalse(InstanceManager.getList(LocoSpeedSource.class).contains(s));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        lnis = new LocoNetInterfaceScaffold();
        slotManager = new SlotManager(lnis);
        memo = new LocoNetSystemConnectionMemo(lnis, slotManager);
        source = new LnLocoSpeedSource(memo);
        source.addLocoSpeedListener(listener);
        heard.clear();
    }

    @AfterEach
    public void tearDown() {
        source.dispose();
        slotManager.dispose();
        memo.dispose();
        JUnitUtil.removeMatchingThreads("LnPowerManager LnTrackStatusUpdateThread");
        JUnitUtil.removeMatchingThreads("LnSensorUpdateThread");
        JUnitUtil.removeMatchingThreads("LocoNet" + LocoNetThrottledTransmitter.SERVICE_THREAD_NAME);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
