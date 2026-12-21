package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link SimulatedLoco}. Building from a roster file is tested in
 * {@link RosterCvsTest}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SimulatedLocoTest {

    @Test
    public void testDefaults() {
        SimulatedLoco l = SimulatedLoco.builder(new DccLocoAddress(1234, true)).build();
        assertEquals(new DccLocoAddress(1234, true), l.getAddress());
        assertEquals(l.getAddress(), l.getRespondingAddress());
        assertEquals(null, l.getRosterId());
        assertEquals(0, l.getLengthMm(), 1e-9);
        assertFalse(l.isFacingRear());
        assertFalse(l.isInConsist());
        assertFalse(l.hasMeasuredSpeeds());
        // scale 100 mph (44704 mm/s full size) at the layout scale
        float scale = InstanceManager.getDefault(SignalSpeedMap.class).getLayoutScale();
        assertEquals(44704.0 / scale, l.forwardTable().speed(1.0), 1e-6);
    }

    @Test
    public void testConsistAndProfile() {
        RosterSpeedProfile p = new RosterSpeedProfile(new RosterEntry());
        p.setSpeed(500, 100f, 90f);
        SimulatedLoco l = SimulatedLoco.builder(new DccLocoAddress(3, false)).consist(0x80 | 12, 0, 0)
                .facingRear().speedProfile(p).momentum(4, 8).length(150).build();
        assertTrue(l.isInConsist());
        assertEquals(new DccLocoAddress(12, false), l.getRespondingAddress());
        assertTrue(l.isFacingRear());
        assertTrue(l.hasMeasuredSpeeds());
        assertEquals(4, l.getCv3());
        assertEquals(8, l.getCv4());
        assertEquals(150, l.getLengthMm(), 1e-9);
        assertEquals(90.0, l.reverseTable().speed(0.5), 1e-6);
    }

    @Test
    public void testMomentumUnits() {
        assertEquals(0.896, SimulatedLoco.builder(new DccLocoAddress(3, false)).build().getMomentumSecondsPerUnit(),
                1e-12, "NMRA S-9.2.2 unless told otherwise");
        assertEquals(0.25, SimulatedLoco.builder(new DccLocoAddress(3, false)).momentumUnits(0.25).build()
                .getMomentumSecondsPerUnit(), 1e-12);
        RosterEntry esu = new RosterEntry();
        esu.setDecoderFamily("ESU LokSound 5");
        esu.setDecoderModel("LokSound 5");
        assertEquals(0.25, SimulatedLoco.builder(esu).build().getMomentumSecondsPerUnit(), 1e-12,
                "a roster loco's decoder's own units");
        assertThrows(IllegalArgumentException.class,
                () -> SimulatedLoco.builder(new DccLocoAddress(3, false)).momentumUnits(0));
    }

    @Test
    public void testCopiesKeepTheMomentumUnits() {
        SimulatedLoco l = SimulatedLoco.builder(new DccLocoAddress(3, false)).momentumUnits(0.25).build();
        assertEquals(0.25, l.withCv(4, 40).getMomentumSecondsPerUnit(), 1e-12,
                "a CV written to the decoder does not change its maker's units");
        assertEquals(0.25, l.withCommandStationConsist(new DccLocoAddress(40, false), false)
                .getMomentumSecondsPerUnit(), 1e-12, "nor does a command station consist");
        assertEquals(0.25, DecoderModel.of(l.withCv(3, 10), true).getSecondsPerUnit(), 1e-12,
                "and the decoder made from the copy runs in those units");
    }

    @Test
    public void testCvRange() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SimulatedLoco.builder(new DccLocoAddress(3, false)).momentum(256, 0));
        assertEquals("CV value 256 is outside 0 to 255.", e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> SimulatedLoco.builder(new DccLocoAddress(3, false)).consist(0, -1, 0));
    }

    @Test
    public void testWithCv() {
        SimulatedLoco l = SimulatedLoco.builder(new DccLocoAddress(3, false)).momentum(1, 2).consist(0, 3, 4)
                .length(100).build();
        SimulatedLoco c = l.withCv(19, 0x80 | 12);
        assertEquals(new DccLocoAddress(12, false), c.getRespondingAddress());
        assertTrue(c.isInConsist());
        assertEquals(new DccLocoAddress(3, false), c.getAddress());
        assertEquals(100, c.getLengthMm(), 1e-9);
        assertEquals(List.of(1, 2, 3, 4), List.of(c.getCv3(), c.getCv4(), c.getCv23(), c.getCv24()));
        SimulatedLoco m = l.withCv(3, 7).withCv(4, 8).withCv(23, 9).withCv(24, 10);
        assertEquals(List.of(7, 8, 0, 9, 10), List.of(m.getCv3(), m.getCv4(), m.getCv19(), m.getCv23(), m.getCv24()));
        assertSame(l, l.withCv(29, 6), "a CV the decoder does not model leaves it as it is");
        assertFalse(l.isInConsist(), "the original is unchanged");
        assertThrows(IllegalArgumentException.class, () -> l.withCv(19, 256));
    }

    @Test
    public void testCommandStationConsist() {
        SimulatedLoco l = SimulatedLoco.builder(new DccLocoAddress(3, false)).consist(0, 5, 5).build();
        DccLocoAddress consist = new DccLocoAddress(1234, true);
        SimulatedLoco in = l.withCommandStationConsist(consist, true);
        assertEquals(consist, in.getRespondingAddress(), "a long consist address, which CV19 can't hold");
        assertTrue(in.isReversedInConsist());
        assertFalse(in.isInConsist(), "its decoder isn't consisted, so CV23 and CV24 don't apply");
        SimulatedLoco out = in.withCommandStationConsist(null, true);
        assertEquals(new DccLocoAddress(3, false), out.getRespondingAddress());
        assertFalse(out.isReversedInConsist());
        assertEquals(10 | 0x80, l.withCv(19, 10 | 0x80).withCommandStationConsist(null, false).getCv19());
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
