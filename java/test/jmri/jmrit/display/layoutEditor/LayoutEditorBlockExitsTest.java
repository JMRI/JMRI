package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import jmri.Block;
import jmri.Turnout;
import jmri.jmrit.trainrecord.BlockExits.Exit;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link LayoutEditorBlockExits}, on track built from mocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LayoutEditorBlockExitsTest {

    private static LayoutBlock block(String name) {
        LayoutBlock lb = mock(LayoutBlock.class);
        when(lb.getBlock()).thenReturn(new Block("IB" + name, name));
        return lb;
    }

    private static TrackSegment segment(String name, LayoutBlock lb) {
        TrackSegment ts = mock(TrackSegment.class);
        when(ts.getName()).thenReturn(name);
        when(ts.getLayoutBlock()).thenReturn(lb);
        return ts;
    }

    private static void join(TrackSegment ts, LayoutTrack one, HitPointType t1, LayoutTrack two, HitPointType t2) {
        when(ts.getConnect1()).thenReturn(one);
        when(ts.getType1()).thenReturn(t1);
        when(ts.getConnect2()).thenReturn(two);
        when(ts.getType2()).thenReturn(t2);
    }

    private static PositionablePoint point(PositionablePoint.PointType type, TrackSegment one, TrackSegment two) {
        PositionablePoint p = mock(PositionablePoint.class);
        when(p.getType()).thenReturn(type);
        when(p.getConnect1()).thenReturn(one);
        when(p.getConnect2()).thenReturn(two);
        return p;
    }

    private static LayoutTurnout turnout(LayoutTurnout.TurnoutType type, LayoutBlock lb, Turnout t) {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(t);
        when(lt.getTurnoutType()).thenReturn(type);
        when(lt.getContinuingSense()).thenReturn(Turnout.CLOSED);
        when(lt.getLayoutBlock()).thenReturn(lb);
        when(lt.getLayoutBlockB()).thenReturn(lb);
        when(lt.getLayoutBlockC()).thenReturn(lb);
        when(lt.getLayoutBlockD()).thenReturn(lb);
        return lt;
    }

    @Test
    public void testAnchorOntoTrackWithNoBlock() {
        LayoutBlock x = block("X");
        TrackSegment main = segment("TS1", x);
        TrackSegment yard = segment("TS2", null);
        PositionablePoint p = point(PositionablePoint.PointType.ANCHOR, main, yard);
        join(main, null, HitPointType.NONE, p, HitPointType.POS_POINT);
        join(yard, p, HitPointType.POS_POINT, null, HitPointType.NONE);
        List<Exit> exits = LayoutEditorBlockExits.find(x.getBlock(), List.of(main, yard), "Panel");
        assertEquals(1, exits.size(), "one exit, found from the segment in X");
        assertSame(x.getBlock(), exits.get(0).getBlock());
        assertTrue(exits.get(0).getSettings().isEmpty(), "nothing to set on the way");
        assertEquals("Panel: TS1", exits.get(0).getWhere());
        assertTrue(LayoutEditorBlockExits.find(block("Y").getBlock(), List.of(main, yard), "Panel").isEmpty(),
                "not an exit of another Block");
    }

    @Test
    public void testNotExits() {
        LayoutBlock x = block("X");
        TrackSegment buffer = segment("TS1", x);
        PositionablePoint bumper = point(PositionablePoint.PointType.END_BUMPER, buffer, null);
        TrackSegment edge = segment("TS2", x);
        PositionablePoint connector = point(PositionablePoint.PointType.EDGE_CONNECTOR, edge, null);
        TrackSegment loose = segment("TS3", x);
        TrackSegment between = segment("TS4", x);
        TrackSegment next = segment("TS5", block("Y"));
        PositionablePoint boundary = point(PositionablePoint.PointType.ANCHOR, between, next);
        join(buffer, bumper, HitPointType.POS_POINT, null, HitPointType.NONE);
        join(edge, connector, HitPointType.POS_POINT, null, HitPointType.NONE);
        join(loose, null, HitPointType.NONE, null, HitPointType.NONE);
        join(between, boundary, HitPointType.POS_POINT, null, HitPointType.NONE);
        join(next, boundary, HitPointType.POS_POINT, null, HitPointType.NONE);
        assertTrue(LayoutEditorBlockExits.find(x.getBlock(), List.of(buffer, edge, loose, between, next), "Panel")
                .isEmpty(), "an end bumper, an edge connector, a loose end and a boundary with another Block");
    }

    @Test
    public void testTurnoutLegOntoTrackWithNoBlock() {
        LayoutBlock x = block("X");
        Turnout t = mock(Turnout.class);
        LayoutTurnout lt = turnout(LayoutTurnout.TurnoutType.RH_TURNOUT, x, t);
        TrackSegment siding = segment("TS1", null);
        TrackSegment main = segment("TS2", null);
        TrackSegment throat = segment("TS3", null);
        join(siding, lt, HitPointType.TURNOUT_C, null, HitPointType.NONE);
        join(main, lt, HitPointType.TURNOUT_B, null, HitPointType.NONE);
        join(throat, lt, HitPointType.TURNOUT_A, null, HitPointType.NONE);

        List<Exit> c = LayoutEditorBlockExits.find(x.getBlock(), List.of(siding), "Panel");
        assertEquals(1, c.size());
        assertEquals(1, c.get(0).getSettings().size());
        assertSame(t, c.get(0).getSettings().get(0).getTurnout(), "reached by the diverging route");
        assertEquals(Turnout.THROWN, c.get(0).getSettings().get(0).getState());
        List<Exit> bExit = LayoutEditorBlockExits.find(x.getBlock(), List.of(main), "Panel");
        assertEquals(Turnout.CLOSED, bExit.get(0).getSettings().get(0).getState(), "the continuing route");
        List<Exit> aExit = LayoutEditorBlockExits.find(x.getBlock(), List.of(throat), "Panel");
        assertTrue(aExit.get(0).getSettings().isEmpty(), "the throat: either route reaches it");
    }

    @Test
    public void testWayBackThroughAnchorsToATurnout() {
        // X: turnout T1's diverging route, then two segments in X joined by an anchor, then a yard with no Block
        LayoutBlock x = block("X");
        Turnout t = mock(Turnout.class);
        LayoutTurnout lt = turnout(LayoutTurnout.TurnoutType.LH_TURNOUT, x, t);
        TrackSegment first = segment("TS1", x);
        TrackSegment second = segment("TS2", x);
        TrackSegment yard = segment("TS3", null);
        PositionablePoint mid = point(PositionablePoint.PointType.ANCHOR, first, second);
        PositionablePoint edge = point(PositionablePoint.PointType.ANCHOR, second, yard);
        join(first, lt, HitPointType.TURNOUT_C, mid, HitPointType.POS_POINT);
        join(second, mid, HitPointType.POS_POINT, edge, HitPointType.POS_POINT);
        join(yard, edge, HitPointType.POS_POINT, null, HitPointType.NONE);
        List<Exit> exits = LayoutEditorBlockExits.find(x.getBlock(), List.of(first, second, yard), "Panel");
        assertEquals(1, exits.size());
        assertEquals("Panel: TS2", exits.get(0).getWhere());
        assertEquals(1, exits.get(0).getSettings().size());
        assertSame(t, exits.get(0).getSettings().get(0).getTurnout(), "T1 must be set for its diverging route");
        assertEquals(Turnout.THROWN, exits.get(0).getSettings().get(0).getState());
    }

    @Test
    public void testWayBackThroughTwoTurnouts() {
        // X: T1's continuing route, a segment, T2's diverging route, a segment, then a yard with no Block
        LayoutBlock x = block("X");
        Turnout t1 = mock(Turnout.class);
        Turnout t2 = mock(Turnout.class);
        LayoutTurnout lt1 = turnout(LayoutTurnout.TurnoutType.RH_TURNOUT, x, t1);
        LayoutTurnout lt2 = turnout(LayoutTurnout.TurnoutType.LH_TURNOUT, x, t2);
        TrackSegment between = segment("TS1", x);
        TrackSegment last = segment("TS2", x);
        TrackSegment yard = segment("TS3", null);
        PositionablePoint edge = point(PositionablePoint.PointType.ANCHOR, last, yard);
        join(between, lt1, HitPointType.TURNOUT_B, lt2, HitPointType.TURNOUT_A);
        when(lt2.getConnectA()).thenReturn(between);
        join(last, lt2, HitPointType.TURNOUT_C, edge, HitPointType.POS_POINT);
        join(yard, edge, HitPointType.POS_POINT, null, HitPointType.NONE);
        when(lt1.getConnectA()).thenReturn(null);

        List<Exit> exits = LayoutEditorBlockExits.find(x.getBlock(), List.of(between, last, yard), "Panel");
        assertEquals(1, exits.size());
        List<Exit.Setting> settings = exits.get(0).getSettings();
        assertEquals(2, settings.size(), "both turnouts on the way");
        assertSame(t2, settings.get(0).getTurnout(), "the nearer first: T2, diverging");
        assertEquals(Turnout.THROWN, settings.get(0).getState());
        assertSame(t1, settings.get(1).getTurnout(), "then T1, continuing");
        assertEquals(Turnout.CLOSED, settings.get(1).getState());
    }

    @Test
    public void testWayBackEndsAtATurnoutsThroat() {
        // X: a segment from T1's throat to a yard with no Block: either of T1's routes leads there
        LayoutBlock x = block("X");
        Turnout t1 = mock(Turnout.class);
        LayoutTurnout lt1 = turnout(LayoutTurnout.TurnoutType.RH_TURNOUT, x, t1);
        TrackSegment seg = segment("TS1", x);
        TrackSegment yard = segment("TS2", null);
        PositionablePoint edge = point(PositionablePoint.PointType.ANCHOR, seg, yard);
        join(seg, lt1, HitPointType.TURNOUT_A, edge, HitPointType.POS_POINT);
        join(yard, edge, HitPointType.POS_POINT, null, HitPointType.NONE);
        List<Exit> exits = LayoutEditorBlockExits.find(x.getBlock(), List.of(seg, yard), "Panel");
        assertTrue(exits.get(0).getSettings().isEmpty(), "no setting needed");
    }

    @Test
    public void testCrossoverLegHasNoCondition() {
        LayoutBlock x = block("X");
        LayoutTurnout xo = turnout(LayoutTurnout.TurnoutType.DOUBLE_XOVER, x, mock(Turnout.class));
        TrackSegment yard = segment("TS1", null);
        join(yard, xo, HitPointType.TURNOUT_D, null, HitPointType.NONE);
        List<Exit> exits = LayoutEditorBlockExits.find(x.getBlock(), List.of(yard), "Panel");
        assertEquals(1, exits.size());
        assertTrue(exits.get(0).getSettings().isEmpty());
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
