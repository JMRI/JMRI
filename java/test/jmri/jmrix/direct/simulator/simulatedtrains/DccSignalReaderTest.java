package jmri.jmrix.direct.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import jmri.NmraPacket;
import jmri.jmrix.direct.MakePacket;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link DccSignalReader}: packets the Direct connection turns into
 * serial bytes ({@link MakePacket}) read back as a decoder would.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DccSignalReaderTest {

    /**
     * @param packet a DCC packet
     * @return the serial bytes the Direct connection sends for it
     */
    static int[] serial(byte[] packet) {
        int[] stream = MakePacket.createStream(packet);
        assertNotEquals(0, stream[0], "MakePacket made a stream for " + Arrays.toString(packet));
        return Arrays.copyOfRange(stream, 1, stream[0] + 1);
    }

    private static int[] unsigned(byte[] packet) {
        int[] p = new int[packet.length];
        for (int i = 0; i < p.length; i++) {
            p[i] = packet[i] & 0xFF;
        }
        return p;
    }

    @Test
    public void testEverySpeedPacketReadsBack() {
        for (int address : new int[]{1, 3, 64, 127, 128, 1234, 9999}) {
            for (int speed = 0; speed <= 127; speed++) {
                for (boolean forward : new boolean[]{true, false}) {
                    byte[] packet = NmraPacket.speedStep128Packet(address, address > 127, speed, forward);
                    List<int[]> read = new ArrayList<>();
                    new DccSignalReader(read::add).read(serial(packet));
                    assertEquals(1, read.size(), "one packet read for " + address + " " + speed + " " + forward);
                    assertArrayEquals(unsigned(packet), read.get(0), "as sent, " + address + " " + speed);
                }
            }
        }
    }

    @Test
    public void testPacketsInPiecesAndInARow() {
        byte[] one = NmraPacket.speedStep128Packet(3, false, 40, true);
        byte[] two = NmraPacket.function0Through4Packet(3, false, true, false, false, false, false);
        int[] a = serial(one);
        int[] b = serial(two);
        List<int[]> read = new ArrayList<>();
        DccSignalReader reader = new DccSignalReader(read::add);
        reader.read(Arrays.copyOfRange(a, 0, 3));
        reader.read(Arrays.copyOfRange(a, 3, a.length));
        reader.read(b);
        assertEquals(2, read.size(), "both packets, the first sent in two pieces");
        assertArrayEquals(unsigned(one), read.get(0));
        assertArrayEquals(unsigned(two), read.get(1));
    }

    @Test
    public void testABadErrorByteIsDropped() {
        byte[] packet = NmraPacket.speedStep128Packet(3, false, 40, true);
        packet[packet.length - 1] ^= 0x01;
        List<int[]> read = new ArrayList<>();
        new DccSignalReader(read::add).read(serial(packet));
        assertTrue(read.isEmpty(), "dropped, as a decoder drops it");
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
