package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Turnout;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link LevelCrossingBlockCheck}, on track built from mocks and on
 * sample panels.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LevelCrossingBlockCheckTest {

    private static LayoutBlock block(String name) {
        LayoutBlock lb = mock(LayoutBlock.class);
        Block b = new Block("IB" + name, name);
        when(lb.getBlock()).thenReturn(b);
        return lb;
    }

    private static TrackSegment segment(LayoutBlock lb, LayoutTrack one, LayoutTrack two) {
        TrackSegment ts = mock(TrackSegment.class);
        when(ts.getLayoutBlock()).thenReturn(lb);
        when(ts.getConnect1()).thenReturn(one);
        when(ts.getConnect2()).thenReturn(two);
        return ts;
    }

    private static PositionablePoint anchor() {
        PositionablePoint pp = mock(PositionablePoint.class);
        when(pp.getType()).thenReturn(PositionablePoint.PointType.ANCHOR);
        return pp;
    }

    private static LevelXing crossing(String name, LayoutBlock ac, LayoutBlock bd) {
        LevelXing x = mock(LevelXing.class);
        when(x.getName()).thenReturn(name);
        when(x.getLayoutBlockAC()).thenReturn(ac);
        when(x.getLayoutBlockBD()).thenReturn(bd);
        return x;
    }

    private static void arms(LevelXing x, TrackSegment a, TrackSegment b, TrackSegment c, TrackSegment d) {
        when(x.getConnectA()).thenReturn(a);
        when(x.getConnectB()).thenReturn(b);
        when(x.getConnectC()).thenReturn(c);
        when(x.getConnectD()).thenReturn(d);
    }

    private static Map<String, List<LayoutTrack>> panel(LayoutTrack... tracks) {
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        panels.put("Panel", List.of(tracks));
        return panels;
    }

    /** A diamond whose four arms, in its Block, end at anchors where other Blocks start. */
    private static LayoutTrack[] diamondToBoundaries(LayoutBlock diamond, LevelXing x) {
        PositionablePoint[] ends = {anchor(), anchor(), anchor(), anchor()};
        TrackSegment a = segment(diamond, ends[0], x);
        TrackSegment b = segment(diamond, ends[1], x);
        TrackSegment c = segment(diamond, x, ends[2]);
        TrackSegment d = segment(diamond, x, ends[3]);
        arms(x, a, b, c, d);
        TrackSegment[] beyond = new TrackSegment[4];
        for (int i = 0; i < 4; i++) {
            beyond[i] = segment(block("Beyond" + i), ends[i], anchor());
        }
        return new LayoutTrack[]{x, a, b, c, d, ends[0], ends[1], ends[2], ends[3], beyond[0], beyond[1], beyond[2],
            beyond[3]};
    }

    @Test
    public void testDiamondInABlockOfItsOwn() {
        LayoutBlock diamond = block("Diamond");
        LevelXing x = crossing("X1", diamond, diamond);
        assertTrue(LevelCrossingBlockCheck.check(panel(diamondToBoundaries(diamond, x))).isEmpty());
    }

    @Test
    public void testRoutesInDifferentBlocks() {
        // a dead-frog diamond: each route detected on its own, Main running on to a turnout
        LayoutBlock main = block("Main");
        LevelXing x = crossing("X1", main, block("Branch"));
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getLayoutBlock()).thenReturn(main);
        TrackSegment a = segment(main, lt, x);
        when(lt.getConnectA()).thenReturn(a);
        arms(x, a, null, null, null);
        assertTrue(LevelCrossingBlockCheck.check(panel(x, a, lt)).isEmpty());
    }

    @Test
    public void testBlockRunsOnToATurnout() {
        // both routes in Yard, and Yard goes on through an anchor to turnout T1
        LayoutBlock yard = block("Yard");
        LevelXing x = crossing("X1", yard, yard);
        LayoutTurnout lt = mock(LayoutTurnout.class);
        Turnout t = mock(Turnout.class);
        when(t.getDisplayName()).thenReturn("T1");
        when(lt.getTurnout()).thenReturn(t);
        when(lt.getLayoutBlock()).thenReturn(yard);
        PositionablePoint pp = anchor();
        TrackSegment a = segment(yard, pp, x);
        TrackSegment on = segment(yard, pp, lt);
        when(lt.getConnectA()).thenReturn(on);
        arms(x, a, null, null, null);
        List<Finding> found = LevelCrossingBlockCheck.check(panel(x, a, pp, on, lt));
        assertEquals(1, found.size());
        assertEquals(Kind.CROSSING_SHARES_BLOCK, found.get(0).getKind());
        assertEquals(yard.getBlock(), found.get(0).getSubject());
        assertEquals(List.of(t), found.get(0).getRelated());
        assertEquals("Level crossing \"X1\" on panel \"Panel\" is in Block \"Yard\" with both its routes, and Block"
                + " \"Yard\" runs on from it to turnout \"T1\". A train on the crossing can't be told from one on that"
                + " track. Give the crossing a short Block of its own, ending at the track beyond each arm.",
                found.get(0).getMessage());
    }

    @Test
    public void testTurnoutInAnotherBlockIsABoundary() {
        // the arm meets turnout T1 at its B leg, which is in Points: the crossing's Block ends there
        LayoutBlock diamond = block("Diamond");
        LayoutBlock points = block("Points");
        LevelXing x = crossing("X1", diamond, diamond);
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getLayoutBlock()).thenReturn(diamond);
        when(lt.getLayoutBlockB()).thenReturn(points);
        TrackSegment a = segment(diamond, lt, x);
        when(lt.getConnectB()).thenReturn(a);
        arms(x, a, null, null, null);
        assertTrue(LevelCrossingBlockCheck.check(panel(x, a, lt)).isEmpty());
    }

    @Test
    public void testBlockRunsOnToTheEndOfTheTrack() {
        LayoutBlock siding = block("Siding");
        LevelXing x = crossing("X1", siding, siding);
        PositionablePoint bumper = mock(PositionablePoint.class);
        when(bumper.getType()).thenReturn(PositionablePoint.PointType.END_BUMPER);
        TrackSegment a = segment(siding, bumper, x);
        arms(x, a, null, null, null);
        List<Finding> found = LevelCrossingBlockCheck.check(panel(x, a, bumper));
        assertEquals(1, found.size());
        assertTrue(found.get(0).getMessage().contains(" runs on from it to the end of the track."),
                found.get(0).getMessage());
    }

    @Test
    public void testBlockRunsOnThroughAnEdgeConnector() {
        // the arm leaves the panel at an edge connector; on the other panel, the Block goes on to another crossing
        LayoutBlock yard = block("Yard");
        LevelXing x = crossing("X1", yard, yard);
        LevelXing far = crossing("X2", yard, yard);
        PositionablePoint out = anchor();
        PositionablePoint in = anchor();
        when(out.getType()).thenReturn(PositionablePoint.PointType.EDGE_CONNECTOR);
        when(in.getType()).thenReturn(PositionablePoint.PointType.EDGE_CONNECTOR);
        when(out.getLinkedPoint()).thenReturn(in);
        when(in.getLinkedPoint()).thenReturn(out);
        TrackSegment a = segment(yard, out, x);
        TrackSegment on = segment(yard, in, far);
        arms(x, a, null, null, null);
        arms(far, on, null, null, null);
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        panels.put("West", List.of(x, a, out));
        panels.put("East", List.of(in, on, far));
        List<Finding> found = LevelCrossingBlockCheck.check(panels);
        assertEquals(2, found.size(), "each crossing, from the other");
        assertTrue(found.get(0).getMessage().contains("to level crossing \"X2\""), found.get(0).getMessage());
    }

    @Test
    public void testOneCrossingOnTwoPanels() {
        // an overview panel and a detailed one each draw crossing X1 in Yard, running on to the end of the track
        LayoutBlock yard = block("Yard");
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        for (String name : new String[]{"Overview", "Detail"}) {
            LevelXing x = crossing("X1", yard, yard);
            PositionablePoint bumper = mock(PositionablePoint.class);
            when(bumper.getType()).thenReturn(PositionablePoint.PointType.END_BUMPER);
            TrackSegment a = segment(yard, bumper, x);
            arms(x, a, null, null, null);
            panels.put(name, List.of(x, a, bumper));
        }
        List<Finding> found = LevelCrossingBlockCheck.check(panels);
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.get(0).getMessage().contains(" on panel \"Overview\" "), found.get(0).getMessage());
    }

    @Test
    @DisabledIfHeadless
    public void testSamplePanelRoutesInBlocksOfTheirOwn() throws Exception {
        // DS-Sample's crossing X1 has a Block for each route
        assertTrue(load("DS-Sample-Layout-4-19-6.xml").isEmpty());
    }

    @Test
    @DisabledIfHeadless
    public void testSamplePanelCrossingInAYard() throws Exception {
        // LayoutEditorTest's crossing X1 is in Yard with both its routes, and Yard runs on to turnouts
        List<Finding> found = load("LayoutEditorTest-4-19-6.xml");
        assertEquals(1, found.size(), found.toString());
        assertEquals("Yard", ((Block) found.get(0).getSubject()).getDisplayName());
        assertTrue(found.get(0).getMessage().startsWith("Level crossing \"X1\" on panel \"Layout Editor Test\" is in"
                + " Block \"Yard\" with both its routes, and Block \"Yard\" runs on from it to turnout"),
                found.get(0).getMessage());
    }

    private static List<Finding> load(String file) throws Exception {
        jmri.configurexml.ConfigXmlManager cm = new jmri.configurexml.ConfigXmlManager();
        assertTrue(cm.load(new File("java/test/jmri/jmrit/display/layoutEditor/load/" + file)), "panel loaded");
        JUnitUtil.waitFor(() -> !InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class).isEmpty(),
                "panel open");
        // as JMRI does once panels are loaded: each LayoutBlock takes its Block
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(LayoutBlockManager.class).initializeLayoutBlockPaths());
        return ThreadingUtil.runOnGUIwithReturn(() -> new LevelCrossingBlockCheck().check());
    }

    @Test
    public void testFoundByTheSetUpChecks() {
        boolean registered = false;
        for (jmri.jmrit.trainrecord.SetUpCheck c : java.util.ServiceLoader.load(
                jmri.jmrit.trainrecord.SetUpCheck.class)) {
            registered |= c instanceof LevelCrossingBlockCheck;
        }
        assertTrue(registered);
        assertTrue(new LevelCrossingBlockCheck().check().isEmpty(), "no panels, nothing to report");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initMemoryManager();
    }

    @AfterEach
    public void tearDown() {
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            JUnitUtil.dispose(panel);
        }
        JUnitUtil.clearRouteThreads();
        JUnitUtil.clearTurnoutThreads();
        JUnitUtil.removeMatchingThreads("Routing stabilising timer");
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
