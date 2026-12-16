package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.util.JUnitUtil;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;

/**
 * Tests for {@link BridgeEnds}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BridgeEndsTest {

    /** Only the turntable's identity is used: no panel is needed, so this runs headless too. */
    private LayoutTrack tt;

    @Test
    public void testNotSeenYet() {
        BridgeEnds ends = new BridgeEnds();
        assertTrue(Double.isNaN(ends.angleOf(tt, 0)), "no angle until seen lined up");
        assertEquals(0, ends.endFacing(tt, 123.0), "end A, as drawn");
    }

    @Test
    public void testLongEndGoesToTheSelectedRay() {
        BridgeEnds ends = new BridgeEnds();
        ends.linedUp(tt, 0.0, LayoutTurntable.BridgeTurn.LONG_END_TO_RAY);
        assertEquals(0.0, ends.angleOf(tt, 0), 1e-9, "first seen: end A at the ray");
        assertEquals(180.0, ends.angleOf(tt, 1), 1e-9, "end B across");
        ends.linedUp(tt, 180.0, LayoutTurntable.BridgeTurn.LONG_END_TO_RAY);
        assertEquals(180.0, ends.angleOf(tt, 0), 1e-9, "end A swings half way round to the ray across");
        assertEquals(1, ends.endFacing(tt, 0.0), "end B now faces 0 degrees");
    }

    @Test
    public void testShorterWayRound() {
        BridgeEnds ends = new BridgeEnds();
        ends.linedUp(tt, 10.0, LayoutTurntable.BridgeTurn.SHORTER_WAY);
        assertEquals(10.0, ends.angleOf(tt, 0), 1e-9, "first seen: end A at the ray, as drawn");
        ends.linedUp(tt, 190.0, LayoutTurntable.BridgeTurn.SHORTER_WAY);
        assertEquals(10.0, ends.angleOf(tt, 0), 1e-9, "end B is there already: no turn");
        ends.linedUp(tt, 250.0, LayoutTurntable.BridgeTurn.SHORTER_WAY);
        assertEquals(250.0, ends.angleOf(tt, 1), 1e-9, "end B, 60 degrees away (end A 120), goes to 250");
        assertEquals(70.0, ends.angleOf(tt, 0), 1e-9, "end A with it");
        ends.linedUp(tt, 160.0, LayoutTurntable.BridgeTurn.SHORTER_WAY);
        assertEquals(160.0, ends.angleOf(tt, 0), 1e-9, "both ends 90 degrees away: end A goes");
    }

    @Test
    public void testApart() {
        assertEquals(20.0, BridgeEnds.apart(350.0, 10.0), 1e-9);
        assertEquals(180.0, BridgeEnds.apart(0.0, 180.0), 1e-9);
        assertEquals(90.0, BridgeEnds.apart(10.0, 280.0), 1e-9);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        tt = Mockito.mock(LayoutTrack.class);
    }

    @AfterEach
    public void tearDown() {
        tt = null;
        JUnitUtil.tearDown();
    }
}
