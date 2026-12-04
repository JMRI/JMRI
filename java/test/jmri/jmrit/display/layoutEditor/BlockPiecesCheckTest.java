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
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link BlockPiecesCheck}, on track built from mocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockPiecesCheckTest {

    private static LayoutBlock block(String name) {
        LayoutBlock lb = mock(LayoutBlock.class);
        when(lb.getBlock()).thenReturn(new Block("IB" + name, name));
        return lb;
    }

    /** A track segment in a Block (or none), joined at each end to a track or null. */
    private static TrackSegment segment(LayoutBlock lb, LayoutTrack one, LayoutTrack two) {
        TrackSegment ts = mock(TrackSegment.class);
        when(ts.getLayoutBlock()).thenReturn(lb);
        when(ts.getConnect1()).thenReturn(one);
        when(ts.getConnect2()).thenReturn(two);
        return ts;
    }

    private static PositionablePoint point() {
        return mock(PositionablePoint.class);
    }

    private static Map<String, List<LayoutTrack>> panel(String name, LayoutTrack... tracks) {
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        panels.put(name, List.of(tracks));
        return panels;
    }

    @Test
    public void testOnePieceThroughAnchorsAndATurnout() {
        // Main: a segment to an anchor, on to a turnout in Main, and both its routes on in Main
        LayoutBlock main = block("Main");
        PositionablePoint anchor = point();
        LayoutTurnout lt = mock(LayoutTurnout.class);
        TrackSegment s1 = segment(main, point(), anchor);
        TrackSegment s2 = segment(main, anchor, lt);
        TrackSegment s3 = segment(main, lt, point());
        TrackSegment s4 = segment(main, lt, point());
        assertTrue(BlockPiecesCheck.check(panel("Panel", s1, anchor, s2, lt, s3, s4)).isEmpty(), "one piece");
    }

    @Test
    public void testParallelTracksInOneBlock() {
        // the up and down lines both in Block "Station", not joined to each other
        LayoutBlock station = block("Station");
        TrackSegment up = segment(station, point(), point());
        TrackSegment down = segment(station, point(), point());
        TrackSegment siding = segment(block("Siding"), point(), point());
        List<Finding> found = BlockPiecesCheck.check(panel("Panel 1", up, down, siding));
        assertEquals(1, found.size(), "only Station");
        assertEquals(Kind.BLOCK_IN_PIECES, found.get(0).getKind());
        assertEquals(station.getBlock(), found.get(0).getSubject());
        assertTrue(found.get(0).getRelated().isEmpty());
        assertEquals("Block \"Station\" is drawn on panel \"Panel 1\" as 2 pieces of track that aren't joined to each "
                + "other within the Block, as parallel tracks sharing a Block are, so which piece a train is on can't "
                + "be told from detection. Give each track a Block of its own, or join the gap if the track should "
                + "be one piece.", found.get(0).getMessage());
    }

    @Test
    public void testJoinedOnlyThroughAnotherBlock() {
        // Main on each side of a turnout in a Block of its own: two pieces of Main
        LayoutBlock main = block("Main");
        LayoutBlock points = block("Points");
        PositionablePoint west = point();
        PositionablePoint east = point();
        LayoutTurnout lt = mock(LayoutTurnout.class);
        TrackSegment m1 = segment(main, point(), west);
        TrackSegment p1 = segment(points, west, lt);
        TrackSegment p2 = segment(points, lt, east);
        TrackSegment m2 = segment(main, east, point());
        List<Finding> found = BlockPiecesCheck.check(panel("Panel", m1, west, p1, lt, p2, east, m2));
        assertEquals(1, found.size());
        assertEquals(main.getBlock(), found.get(0).getSubject());
    }

    @Test
    public void testOneBlockOnTwoPanels() {
        // an overview panel and a detailed one each draw Main whole: not reported
        LayoutBlock main = block("Main");
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        panels.put("Overview", List.of(segment(main, point(), point())));
        panels.put("Detail", List.of(segment(main, point(), point())));
        assertTrue(BlockPiecesCheck.check(panels).isEmpty());
    }

    @Test
    public void testJoinedThroughEdgeConnectors() {
        // Main leaves panel West at an edge connector, runs on panel East, and returns to West at another
        LayoutBlock main = block("Main");
        PositionablePoint westOut = point();
        PositionablePoint eastIn = point();
        PositionablePoint eastOut = point();
        PositionablePoint westIn = point();
        when(westOut.getLinkedPoint()).thenReturn(eastIn);
        when(eastIn.getLinkedPoint()).thenReturn(westOut);
        when(eastOut.getLinkedPoint()).thenReturn(westIn);
        when(westIn.getLinkedPoint()).thenReturn(eastOut);
        Map<String, List<LayoutTrack>> panels = new LinkedHashMap<>();
        panels.put("West", List.of(segment(main, point(), westOut), segment(main, westIn, point())));
        panels.put("East", List.of(segment(main, eastIn, eastOut)));
        assertTrue(BlockPiecesCheck.check(panels).isEmpty(), "one piece, through the other panel");
    }

    @Test
    public void testLevelCrossingRoutesInDifferentBlocks() {
        // Main crosses Branch: each route's two sides are one piece, and the routes aren't joined
        LayoutBlock main = block("Main");
        LayoutBlock branch = block("Branch");
        LevelXing x = mock(LevelXing.class);
        TrackSegment a = segment(main, point(), x);
        TrackSegment c = segment(main, x, point());
        TrackSegment b = segment(branch, point(), x);
        TrackSegment d = segment(branch, x, point());
        when(x.getLayoutBlockAC()).thenReturn(main);
        when(x.getLayoutBlockBD()).thenReturn(branch);
        when(x.getConnectA()).thenReturn(a);
        when(x.getConnectB()).thenReturn(b);
        when(x.getConnectC()).thenReturn(c);
        when(x.getConnectD()).thenReturn(d);
        assertTrue(BlockPiecesCheck.check(panel("Panel", a, b, c, d, x)).isEmpty());
    }

    @Test
    public void testLevelCrossingOfTwoTracksInOneRouteBlock() {
        // both routes' track in Main, but the crossing gives each route its own Block: Main is in two pieces
        LayoutBlock main = block("Main");
        LayoutBlock crossing = block("Crossing");
        LevelXing x = mock(LevelXing.class);
        TrackSegment a = segment(main, point(), x);
        TrackSegment c = segment(main, x, point());
        TrackSegment b = segment(main, point(), x);
        TrackSegment d = segment(main, x, point());
        when(x.getLayoutBlockAC()).thenReturn(main);
        when(x.getLayoutBlockBD()).thenReturn(crossing);
        when(x.getConnectA()).thenReturn(a);
        when(x.getConnectB()).thenReturn(b);
        when(x.getConnectC()).thenReturn(c);
        when(x.getConnectD()).thenReturn(d);
        List<Finding> found = BlockPiecesCheck.check(panel("Panel", a, b, c, d, x));
        assertEquals(1, found.size(), "A-C is one piece, B and D two more");
        assertTrue(found.get(0).getMessage().contains(" as 3 pieces "), found.get(0).getMessage());
    }

    @Test
    public void testDiamondInABlockOfItsOwn() {
        // both routes over the crossing in the one Block: its four approaches are one piece
        LayoutBlock diamond = block("Diamond");
        LevelXing x = mock(LevelXing.class);
        TrackSegment a = segment(diamond, point(), x);
        TrackSegment c = segment(diamond, x, point());
        TrackSegment b = segment(diamond, point(), x);
        TrackSegment d = segment(diamond, x, point());
        when(x.getLayoutBlockAC()).thenReturn(diamond);
        when(x.getLayoutBlockBD()).thenReturn(diamond);
        when(x.getConnectA()).thenReturn(a);
        when(x.getConnectB()).thenReturn(b);
        when(x.getConnectC()).thenReturn(c);
        when(x.getConnectD()).thenReturn(d);
        assertTrue(BlockPiecesCheck.check(panel("Panel", a, b, c, d, x)).isEmpty());
    }

    @Test
    public void testTrackWithNoBlockIsNotChecked() {
        TrackSegment one = segment(null, point(), point());
        TrackSegment two = segment(null, point(), point());
        assertTrue(BlockPiecesCheck.check(panel("Panel", one, two)).isEmpty());
    }

    @Test
    public void testFoundByTheSetUpChecks() {
        // registered as a SetUpCheck, so the Set-up Checks window runs it
        boolean registered = false;
        for (jmri.jmrit.trainrecord.SetUpCheck c : java.util.ServiceLoader.load(
                jmri.jmrit.trainrecord.SetUpCheck.class)) {
            registered |= c instanceof BlockPiecesCheck;
        }
        assertTrue(registered);
        assertTrue(new BlockPiecesCheck().check().isEmpty(), "no panels, nothing to report");
    }

    @Test
    @DisabledIfHeadless
    public void testSamplePanel() throws Exception {
        jmri.configurexml.ConfigXmlManager cm = new jmri.configurexml.ConfigXmlManager();
        assertTrue(cm.load(new File("java/test/jmri/jmrit/display/layoutEditor/load/DS-Sample-Layout-4-19-6.xml")),
                "panel loaded");
        JUnitUtil.waitFor(() -> InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class).size() == 2,
                "both panels open");
        // as JMRI does once panels are loaded: each LayoutBlock takes its Block
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(LayoutBlockManager.class).initializeLayoutBlockPaths());
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> new BlockPiecesCheck().check()).isEmpty(),
                "nothing as drawn: its loops, turntable, slip, crossing and edge connectors are each one piece");

        // put the Y's track (T15, from anchor A9 to turnout TO3) into the main line's Block, away from it
        LayoutEditor left = InstanceManager.getDefault(EditorManager.class).get(LayoutEditor.class, "Left Panel");
        LayoutBlock main = InstanceManager.getDefault(LayoutBlockManager.class).getByUserName("B-Alpha-Main");
        ThreadingUtil.runOnGUI(() -> left.getFinder().findTrackSegmentByName("T15").setLayoutBlock(main));
        List<Finding> found = ThreadingUtil.runOnGUIwithReturn(() -> new BlockPiecesCheck().check());
        assertEquals(1, found.size(), found.toString());
        assertEquals(main.getBlock(), found.get(0).getSubject());
        assertTrue(found.get(0).getMessage().startsWith(
                "Block \"B-Alpha-Main\" is drawn on panel \"Left Panel\" as 2 pieces"), found.get(0).getMessage());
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
