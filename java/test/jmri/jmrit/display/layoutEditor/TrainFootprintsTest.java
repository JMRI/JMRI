package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Trains train tracking knows, drawn on a Layout Editor panel.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TrainFootprintsTest {

    private LayoutEditor le;
    private Block b1;
    private Block b2;

    // A straight line of three Blocks, B1 from x 100 to 200, B2 to 300 and B3 to 400, at y 100; the trains use B1 and B2.
    private void threeBlocksInALine() {
        PositionablePoint[] p = new PositionablePoint[4];
        for (int i = 0; i < 4; i++) {
            p[i] = new PositionablePoint("A" + i, PositionablePoint.PointType.ANCHOR, le);
            le.addLayoutTrack(p[i], new PositionablePointView(p[i], new Point2D.Double(100.0 + 100 * i, 100.0), le));
        }
        Block[] blocks = new Block[3];
        for (int i = 0; i < 3; i++) {
            TrackSegment ts = new TrackSegment("T" + i, p[i], HitPointType.POS_POINT, p[i + 1],
                    HitPointType.POS_POINT, true, le);
            le.addLayoutTrack(ts, new TrackSegmentView(ts, le));
            LayoutBlock lb = java.util.Objects.requireNonNull(InstanceManager.getDefault(LayoutBlockManager.class)
                    .createNewLayoutBlock("ILB" + (i + 1), "B" + (i + 1)));
            lb.initializeLayoutBlock();
            ts.setLayoutBlock(lb);
            blocks[i] = lb.getBlock();
        }
        b1 = blocks[0];
        b2 = blocks[1];
    }

    // A straight line at y 100 from x 100 to 400: B2 from 100 to 200, then B1 from 200 to 400, its last piece
    // (300 to 400) hidden, as track in a tunnel or behind scenery.
    private void blockEndingInHiddenTrack() {
        PositionablePoint[] p = new PositionablePoint[4];
        for (int i = 0; i < 4; i++) {
            p[i] = new PositionablePoint("A" + i, PositionablePoint.PointType.ANCHOR, le);
            le.addLayoutTrack(p[i], new PositionablePointView(p[i], new Point2D.Double(100.0 + 100 * i, 100.0), le));
        }
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock lb2 = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB2", "B2"));
        lb2.initializeLayoutBlock();
        LayoutBlock lb1 = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB1", "B1"));
        lb1.initializeLayoutBlock();
        for (int i = 0; i < 3; i++) {
            TrackSegment ts = new TrackSegment("T" + i, p[i], HitPointType.POS_POINT, p[i + 1],
                    HitPointType.POS_POINT, true, le);
            TrackSegmentView v = new TrackSegmentView(ts, le);
            le.addLayoutTrack(ts, v);
            ts.setLayoutBlock(i == 0 ? lb2 : lb1);
            v.setHidden(i == 2);
        }
        b1 = lb1.getBlock();
        b2 = lb2.getBlock();
    }

    private TrainRecord train(String name, List<Block> blocks) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(name);
            r.place(blocks, true);
            return r;
        });
    }

    private BufferedImage draw() {
        BufferedImage image = new BufferedImage(500, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = image.createGraphics();
        g2.setColor(Color.WHITE);
        g2.fillRect(0, 0, 500, 200);
        ThreadingUtil.runOnGUI(() -> le.getTrainFootprints().paint(g2));
        g2.dispose();
        return image;
    }

    private static boolean drawnAt(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) != Color.WHITE.getRGB();
    }

    @Test
    public void testDrawnOnlyWhenChosen() {
        threeBlocksInALine();
        train("Mail", List.of(b2, b1));

        assertFalse(le.getTrainFootprints().isShown(), "off unless chosen");
        BufferedImage image = draw();
        assertFalse(drawnAt(image, 150, 100), "not drawn");

        le.getTrainFootprints().setShown(true);
        assertTrue(le.getTrainFootprints().isShown(), "the choice is kept");
        image = draw();
        assertTrue(drawnAt(image, 150, 100), "drawn in B1");
        assertTrue(drawnAt(image, 250, 100), "drawn in B2");
        assertFalse(drawnAt(image, 350, 100), "not in B3");
    }

    @Test
    public void testFrontAndTheWayItFaces() {
        threeBlocksInALine();
        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));

        // front in B2, B1 behind: the front is where B2 meets B3, facing towards B3
        TrainFootprints.Front front = track.front(List.of(b2, b1), b1);
        assertNotNull(front);
        assertEquals(300.0, front.at.getX(), 0.01);
        assertEquals(100.0, front.at.getY(), 0.01);
        assertEquals(1.0, front.dx, 0.001);
        assertEquals(0.0, front.dy, 0.001);

        // front in B1, B2 behind: B1 meets no other Block, so the front is the end of the track
        front = track.front(List.of(b1, b2), b2);
        assertNotNull(front);
        assertEquals(100.0, front.at.getX(), 0.01);
        assertEquals(-1.0, front.dx, 0.001);

        // nothing known behind: the way it faces isn't known
        assertNull(track.front(List.of(b2), null));
    }

    @Test
    public void testATrainPlacedInOneBlockShowsItsWayIsNotKnown() {
        threeBlocksInALine();
        le.getTrainFootprints().setShown(true);
        train("Mail", List.of(b2));

        BufferedImage image = draw();
        assertTrue(drawnAt(image, 250, 100), "drawn in B2");
        // placed with nothing behind it: no arrowhead at either end, "?" by its name instead
        assertFalse(drawnAt(image, 312, 100), "no arrowhead beyond B3's end");
        assertFalse(drawnAt(image, 188, 100), "nor beyond B1's");
    }

    @Test
    public void testNotDrawnOnHiddenTrack() {
        blockEndingInHiddenTrack();
        le.getTrainFootprints().setShown(true);
        train("Mail", List.of(b1, b2));

        BufferedImage image = draw();
        assertTrue(drawnAt(image, 150, 100), "drawn in B2");
        assertTrue(drawnAt(image, 270, 100), "drawn on B1's track that is shown");
        assertFalse(drawnAt(image, 330, 100), "not on B1's hidden track");
        assertFalse(drawnAt(image, 380, 100), "nor at its far end");
    }

    @Test
    public void testFrontIsNotPutOnHiddenTrack() {
        blockEndingInHiddenTrack();
        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));

        // front in B1, B2 behind: B1's track ends in hidden track, so the front is the end of the track shown
        TrainFootprints.Front front = track.front(List.of(b1, b2), b2);
        assertNotNull(front);
        assertEquals(300.0, front.at.getX(), 0.01, "where the hidden track starts, not its far end");
        assertEquals(1.0, front.dx, 0.001);
        // the name goes over the middle of the track shown
        Point2D middle = track.middle(b1);
        assertNotNull(middle);
        assertEquals(250.0, middle.getX(), 0.01);
    }

    @Test
    public void testFrontIsOnTheLegTheTurnoutIsSetFor() {
        // a turnout in Block TA, its throat A joined to Block TB: a train in TA with TB behind has its front at the end
        // of the leg the turnout is set for
        jmri.util.JUnitUtil.initInternalTurnoutManager();
        jmri.Turnout it = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        LayoutRHTurnout t = new LayoutRHTurnout("TO1", le);
        LayoutRHTurnoutView v = new LayoutRHTurnoutView(t, new Point2D.Double(200.0, 100.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t, v);
        t.setTurnout("IT1");
        PositionablePoint p = new PositionablePoint("A9", PositionablePoint.PointType.ANCHOR, le);
        le.addLayoutTrack(p, new PositionablePointView(p, new Point2D.Double(50.0, 100.0), le));
        TrackSegment ts = new TrackSegment("T9", p, HitPointType.POS_POINT, t, HitPointType.TURNOUT_A, true, le);
        le.addLayoutTrack(ts, new TrackSegmentView(ts, le));
        t.setConnectA(ts, HitPointType.TRACK);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock ta = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB21", "TA"));
        ta.initializeLayoutBlock();
        LayoutBlock tb = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB22", "TB"));
        tb.initializeLayoutBlock();
        t.setLayoutBlockByName("TA");
        ts.setLayoutBlock(tb);
        Block a = ta.getBlock();
        Block b = tb.getBlock();

        it.setCommandedState(jmri.Turnout.THROWN);
        TrainFootprints.Front front = ThreadingUtil.runOnGUIwithReturn(
                () -> new TrainFootprints.Track(le).front(List.of(a, b), b));
        assertNotNull(front);
        assertEquals(v.getCoordsC(), front.at, "thrown: at the end of the diverging leg");

        it.setCommandedState(jmri.Turnout.CLOSED);
        front = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le).front(List.of(a, b), b));
        assertNotNull(front);
        assertEquals(v.getCoordsB(), front.at, "closed: at the end of the continuing leg");
    }

    @Test
    public void testDrawnOnlyAlongTheLegTheTurnoutIsSetFor() {
        jmri.util.JUnitUtil.initInternalTurnoutManager();
        jmri.Turnout it = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        LayoutRHTurnout t = new LayoutRHTurnout("TO1", le);
        LayoutRHTurnoutView v = new LayoutRHTurnoutView(t, new Point2D.Double(200.0, 100.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t, v);
        t.setTurnout("IT1");
        PositionablePoint p = new PositionablePoint("A9", PositionablePoint.PointType.ANCHOR, le);
        le.addLayoutTrack(p, new PositionablePointView(p, new Point2D.Double(50.0, 100.0), le));
        TrackSegment ts = new TrackSegment("T9", p, HitPointType.POS_POINT, t, HitPointType.TURNOUT_A, true, le);
        le.addLayoutTrack(ts, new TrackSegmentView(ts, le));
        t.setConnectA(ts, HitPointType.TRACK);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock ta = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB21", "TA"));
        ta.initializeLayoutBlock();
        LayoutBlock tb = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB22", "TB"));
        tb.initializeLayoutBlock();
        t.setLayoutBlockByName("TA");
        ts.setLayoutBlock(tb);
        le.getTrainFootprints().setShown(true);
        train("Mail", List.of(ta.getBlock(), tb.getBlock()));
        Point2D c = v.getCoordsCenter();
        // well along each leg, clear of where the legs run close together at the points and of the train's name
        Point2D onB = new Point2D.Double(c.getX() + (v.getCoordsB().getX() - c.getX()) * 0.85,
                c.getY() + (v.getCoordsB().getY() - c.getY()) * 0.85);
        Point2D onC = new Point2D.Double(c.getX() + (v.getCoordsC().getX() - c.getX()) * 0.85,
                c.getY() + (v.getCoordsC().getY() - c.getY()) * 0.85);

        it.setCommandedState(jmri.Turnout.THROWN);
        BufferedImage image = draw();
        assertTrue(drawnAt(image, (int) onC.getX(), (int) onC.getY()), "thrown: drawn along the diverging leg");
        assertFalse(drawnAt(image, (int) onB.getX(), (int) onB.getY()), "and not along the continuing one");

        it.setCommandedState(jmri.Turnout.CLOSED);
        image = draw();
        assertTrue(drawnAt(image, (int) onB.getX(), (int) onB.getY()), "closed: drawn along the continuing leg");
        assertFalse(drawnAt(image, (int) onC.getX(), (int) onC.getY()), "and not along the diverging one");
    }

    /**
     * A train left only in a Block it was not seen to enter, such as a ghost
     * Block it backed into from the Block it had gone on to, as from a
     * turntable road: the Block it came from is the one it went on into from
     * there, so it is drawn only the way set from there, with its front, and
     * not along every way set through the Block.
     */
    /**
     * A double slip's A and B ends are side by side, so a train can't go from
     * one to the other. Drawn as legs from its centre, a train coming in at A
     * could be drawn turning back out at B, onto the line beside it: the ways
     * through it are drawn instead, set as its state says.
     */
    @Test
    public void testASlipIsDrawnOnlyTheWaysThroughIt() {
        LayoutDoubleSlip slip = new LayoutDoubleSlip("SL1", le);
        LayoutDoubleSlipView v = new LayoutDoubleSlipView(slip, new Point2D.Double(200.0, 100.0), 0.0, le);
        le.addLayoutTrack(slip, v);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock sb = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB31", "SB"));
        sb.initializeLayoutBlock();
        slip.setLayoutBlockByName("SB");
        Block block = sb.getBlock();

        slip.currentState = LayoutTurnout.STATE_AD;
        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));
        java.util.List<TrainFootprints.Leg> legs = track.legs.stream().filter(l -> l.block == block)
                .collect(java.util.stream.Collectors.toList());
        assertEquals(4, legs.size(), "the four ways through a double slip");
        for (TrainFootprints.Leg l : legs) {
            boolean ab = (l.end1.equals(v.getCoordsA()) || l.end1.equals(v.getCoordsB()))
                    && (l.end2.equals(v.getCoordsA()) || l.end2.equals(v.getCoordsB()));
            assertFalse(ab, "no way from A to B");
            boolean ad = l.end1.equals(v.getCoordsA()) && l.end2.equals(v.getCoordsD());
            assertEquals(ad, l.set, "only A to D is set, as the slip is");
        }

        slip.currentState = LayoutTurnout.UNKNOWN;
        TrainFootprints.Track unknown = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));
        assertTrue(unknown.legs.stream().filter(l -> l.block == block).allMatch(l -> l.set),
                "with its state not known, every way through");
    }

    @Test
    public void testATrainBackInABlockWithNoDetectorIsDrawnTheWaySetFromWhereItCameBack() {
        jmri.util.JUnitUtil.initInternalTurnoutManager();
        jmri.Turnout it1 = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        jmri.Turnout it2 = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        // in Block TA: turnout TO1 joined at its throat to Block TB, and TO2, a turnout to other roads, not on
        // the way from TB
        LayoutRHTurnout t = new LayoutRHTurnout("TO1", le);
        LayoutRHTurnoutView v = new LayoutRHTurnoutView(t, new Point2D.Double(200.0, 100.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t, v);
        t.setTurnout("IT1");
        LayoutRHTurnout t2 = new LayoutRHTurnout("TO2", le);
        LayoutRHTurnoutView v2 = new LayoutRHTurnoutView(t2, new Point2D.Double(200.0, 160.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t2, v2);
        t2.setTurnout("IT2");
        PositionablePoint p = new PositionablePoint("A9", PositionablePoint.PointType.ANCHOR, le);
        le.addLayoutTrack(p, new PositionablePointView(p, new Point2D.Double(50.0, 100.0), le));
        TrackSegment ts = new TrackSegment("T9", p, HitPointType.POS_POINT, t, HitPointType.TURNOUT_A, true, le);
        le.addLayoutTrack(ts, new TrackSegmentView(ts, le));
        t.setConnectA(ts, HitPointType.TRACK);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock ta = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB21", "TA"));
        ta.initializeLayoutBlock();
        LayoutBlock tb = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB22", "TB"));
        tb.initializeLayoutBlock();
        t.setLayoutBlockByName("TA");
        t2.setLayoutBlockByName("TA");
        ts.setLayoutBlock(tb);
        Block a = ta.getBlock();
        Block b = tb.getBlock();
        it1.setCommandedState(jmri.Turnout.CLOSED);
        it2.setCommandedState(jmri.Turnout.CLOSED);

        // it went from TA on into TB, its last trail entry, and came back: now only in TA
        TrainRecord r = org.mockito.Mockito.mock(TrainRecord.class);
        org.mockito.Mockito.when(r.getTrail()).thenReturn(List.of(
                new TrainRecord.TrailEntry(b, a, TrainRecord.End.FRONT, 0L, java.time.Instant.now())));
        // its front went into TB and came back out: its front is the end towards TB
        assertNull(TrainFootprints.behind(r, List.of(a)), "TB isn't behind its front");
        Block ahead = TrainFootprints.ahead(r, List.of(a));
        assertEquals(b, ahead, "it came back from TB, rear first");
        Block behind = ahead;

        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));
        java.util.Set<TrainFootprints.Leg> route = track.route(List.of(a), behind);
        assertTrue(route.stream().anyMatch(l -> l.end2.equals(v.getCoordsB()) || l.end1.equals(v.getCoordsB())),
                "along TO1's continuing leg");
        assertTrue(route.stream().noneMatch(l -> l.end2.equals(v2.getCoordsB()) || l.end1.equals(v2.getCoordsB())
                || l.end2.equals(v2.getCoordsA()) || l.end1.equals(v2.getCoordsA())), "not along TO2: " + route.size());
        TrainFootprints.Front front = track.frontTowards(List.of(a), ahead);
        assertNotNull(front, "its front is known");
        assertEquals(v.getCoordsA(), front.at, "at the end towards TB");

        // had its rear gone into TB, its front is at the far end of the way set from TB, as before
        org.mockito.Mockito.when(r.getTrail()).thenReturn(List.of(
                new TrainRecord.TrailEntry(b, a, TrainRecord.End.REAR, 0L, java.time.Instant.now())));
        assertEquals(b, TrainFootprints.behind(r, List.of(a)));
        assertNull(TrainFootprints.ahead(r, List.of(a)));
        front = track.front(List.of(a), b);
        assertNotNull(front, "its front is known");
        assertEquals(v.getCoordsB(), front.at, "at the far end of the way set from TB");
    }

    /**
     * A train backs into B2 from B1: its rear went in, so its front is the end
     * towards B1, not the far end of B2.
     */
    @Test
    public void testATrainThatBackedIntoABlockHasItsFrontWhereItCameIn() {
        threeBlocksInALine();
        TrainRecord r = org.mockito.Mockito.mock(TrainRecord.class);
        org.mockito.Mockito.when(r.getTrail()).thenReturn(List.of(
                new TrainRecord.TrailEntry(b2, b1, TrainRecord.End.REAR, 0L, java.time.Instant.now())));
        assertNull(TrainFootprints.behind(r, List.of(b2)), "B1 is beyond its front, not behind it");
        assertEquals(b1, TrainFootprints.ahead(r, List.of(b2)));

        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));
        TrainFootprints.Front front = track.frontTowards(List.of(b2), b1);
        assertNotNull(front, "its front is known");
        assertEquals(200.0, front.at.getX(), 0.01, "where B2 meets B1");
        assertEquals(-1.0, front.dx, 0.001, "facing B1");

        // front first, as ever
        org.mockito.Mockito.when(r.getTrail()).thenReturn(List.of(
                new TrainRecord.TrailEntry(b2, b1, TrainRecord.End.FRONT, 0L, java.time.Instant.now())));
        assertEquals(b1, TrainFootprints.behind(r, List.of(b2)));
        assertNull(TrainFootprints.ahead(r, List.of(b2)));
    }

    @Test
    public void testDrawnToItsLength() {
        threeBlocksInALine();
        b1.setLength(1000f); // 100 pixels: 10 mm a pixel
        b2.setLength(1000f);
        le.getTrainFootprints().setShown(true);
        TrainRecord r = train("Mail", List.of(b2, b1));

        BufferedImage image = draw();
        assertTrue(drawnAt(image, 150, 100), "with no length known, drawn through B1");
        assertTrue(drawnAt(image, 250, 100), "and B2");

        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 600.0));
        image = draw();
        assertTrue(drawnAt(image, 260, 100), "600 mm back from its front at x 300: drawn in B2");
        assertTrue(drawnAt(image, 245, 100), "as far as x 240");
        assertFalse(drawnAt(image, 225, 100), "and no further back");
        assertFalse(drawnAt(image, 150, 100), "not in B1, which its length doesn't reach");

        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 1500.0));
        image = draw();
        assertTrue(drawnAt(image, 160, 100), "1500 mm: back into B1 as far as x 150");
        assertFalse(drawnAt(image, 135, 100), "and no further");
    }

    @Test
    public void testItsLocosRosterFileIsNotReadAtEachRedraw() throws java.io.IOException {
        threeBlocksInALine();
        jmri.jmrit.roster.RosterEntry entry = new jmri.jmrit.roster.RosterEntry("broken.xml");
        java.io.File folder = new java.io.File(jmri.jmrit.roster.Roster.getDefault().getRosterFilesLocation());
        jmri.util.FileUtil.createDirectory(folder);
        java.nio.file.Files.write(new java.io.File(folder, "broken.xml").toPath(),
                "<locomotive-config>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        TrainRecord r = train("Mail", List.of(b2, b1));
        ThreadingUtil.runOnLayout(() -> r.insertFirstRosterEntry(entry));
        le.getTrainFootprints().setShown(true);

        draw();
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Can't read the momentum CVs from");
        draw(); // read again, it would warn again, and fail the test at tearDown
    }

    @Test
    public void testHiddenTrackThatJoinsTakesNoLength() {
        // B2 (x 100 to 400) has a hidden middle piece, joining the ends of track drawn in rows
        Block[] b = new Block[1];
        PositionablePoint[] p = new PositionablePoint[4];
        LayoutBlock lb = java.util.Objects.requireNonNull(
                InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock("ILB2", "B2"));
        lb.initializeLayoutBlock();
        for (int i = 0; i < 4; i++) {
            p[i] = new PositionablePoint("A" + i, PositionablePoint.PointType.ANCHOR, le);
            le.addLayoutTrack(p[i], new PositionablePointView(p[i], new Point2D.Double(100.0 + 100 * i, 100.0), le));
        }
        TrackSegmentView[] views = new TrackSegmentView[3];
        for (int i = 0; i < 3; i++) {
            TrackSegment ts = new TrackSegment("T" + i, p[i], HitPointType.POS_POINT, p[i + 1],
                    HitPointType.POS_POINT, true, le);
            views[i] = new TrackSegmentView(ts, le);
            le.addLayoutTrack(ts, views[i]);
            ts.setLayoutBlock(lb);
        }
        views[1].setHidden(true);
        b[0] = lb.getBlock();
        b[0].setLength(1000f); // over the 200 pixels shown: 5 mm a pixel
        Point2D end = new Point2D.Double(400.0, 100.0);
        TrainFootprints.Front front = new TrainFootprints.Front(end, 1, 0);

        TrainFootprints.Track track = new TrainFootprints.Track(le);
        TrainFootprints.Body body = track.body(front, new java.util.HashSet<>(track.legs), List.of(b[0]), 200.0, 600);
        assertNotNull(body);
        assertEquals(180.0, body.front.at.getX(), 0.01, "600 mm back: 500 to x 300, then 100 beyond the hidden track");
        assertEquals(140.0, body.path.getBounds2D().getMinX(), 0.01, "200 mm long");
        body = track.body(front, new java.util.HashSet<>(track.legs), List.of(b[0]), 200.0, 400);
        assertNotNull(body);
        assertEquals(320.0, body.front.at.getX(), 0.01, "short of the hidden track");
        assertEquals(180.0, body.path.getBounds2D().getMinX(), 0.01, "its rear still on the other side: none is lost");

        for (TrackSegmentView v : views) {
            v.setHidden(true);
        }
        track = new TrainFootprints.Track(le);
        body = track.body(front, new java.util.HashSet<>(track.legs), List.of(b[0]), 200.0, 300);
        assertNotNull(body);
        assertEquals(310.0, body.front.at.getX(), 0.01, "a Block all hidden keeps its length: 1000 mm over 300 pixels");
    }

    @Test
    public void testATrainOfUnknownLengthIsDrawnBackFromItsFront() {
        // driven by a throttle, with no length known, into B2, which is so long that it has hardly started along it
        threeBlocksInALine();
        b1.setLength(1000f);
        b2.setLength(1_000_000f);
        jmri.jmrit.roster.RosterEntry entry = new jmri.jmrit.roster.RosterEntry();
        entry.setId("Mail");
        entry.setDccAddress("7");
        jmri.jmrit.roster.RosterSpeedProfile profile = new jmri.jmrit.roster.RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        TrainRecord r = mock(TrainRecord.class);
        long now = System.nanoTime();
        when(r.getName()).thenReturn("Mail");
        when(r.isPlaced()).thenReturn(true);
        when(r.isFrontKnown()).thenReturn(true);
        when(r.getBlocks()).thenReturn(List.of(b2, b1));
        when(r.getConfidence()).thenReturn(TrainRecord.Confidence.CONFIRMED);
        when(r.getPlacingLength()).thenReturn(null);
        when(r.getLeadingEnd()).thenReturn(TrainRecord.End.FRONT);
        when(r.getFirstRosterEntry()).thenReturn(entry);
        when(r.getRosterEntries()).thenReturn(List.of(entry));
        when(r.getTrainComponents()).thenReturn(List.of(new TrainRecord.TrainComponent(null, null)));
        when(r.getDetection()).thenReturn(TrainRecord.Detection.ENTIRE_TRAIN);
        when(r.getMarkers()).thenReturn(
                TrainRecord.DetectionMarker.forDetection(TrainRecord.Detection.ENTIRE_TRAIN));
        when(r.getTrail()).thenReturn(List.of(new TrainRecord.TrailEntry(b2, b1, TrainRecord.End.FRONT, now,
                java.time.Instant.now())));
        when(r.getCommands(entry.getDccLocoAddress())).thenReturn(List.of(new TrainRecord.SpeedCommand(
                entry.getDccLocoAddress(), 0.5f, true, false, now - 1_000_000L, java.time.Instant.now())));
        TrainRecordManager manager = mock(TrainRecordManager.class);
        when(manager.getRecords()).thenReturn(List.of(r));
        InstanceManager.setDefault(TrainRecordManager.class, manager);
        le.getTrainFootprints().setShown(true);

        BufferedImage image = draw();
        assertTrue(drawnAt(image, 150, 100), "through B1, behind its front: where its rear is isn't known");
        assertFalse(drawnAt(image, 250, 100), "not ahead of its front, which is just into B2");
        when(r.getTrail()).thenReturn(List.of());
        image = draw();
        assertTrue(drawnAt(image, 250, 100), "with no estimate of where its front is, through both its Blocks");
    }

    @Test
    public void testRedrawMovingTrainsIsChosen() {
        assertEquals(0, le.getTrainFootprints().getMovingRedrawMs(), "only on Block changes unless chosen");
        le.getTrainFootprints().setMovingRedrawMs(500);
        assertEquals(500, le.getTrainFootprints().getMovingRedrawMs(), "the choice is kept");
        le.getTrainFootprints().setMovingRedrawMs(0);
        assertEquals(0, le.getTrainFootprints().getMovingRedrawMs(), "and can be undone");
    }

    @Test
    public void testCrossoverLegsAreInTheirOwnBlocks() {
        LayoutTurnout t = new LayoutRHXOver("TO1", le);
        LayoutTurnoutView v = new LayoutRHXOverView((LayoutRHXOver) t, new Point2D.Double(200.0, 100.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t, v);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock a = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB11", "TA"));
        a.initializeLayoutBlock();
        LayoutBlock c = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB12", "TC"));
        c.initializeLayoutBlock();
        t.setLayoutBlockByName("TA");
        t.setLayoutBlockCByName("TC");

        TrainFootprints.Track track = ThreadingUtil.runOnGUIwithReturn(() -> new TrainFootprints.Track(le));
        assertEquals(6, track.legs.size(), "A and C to the middle of their lines, on to B and D, and the way across");
        assertEquals(2, track.legs.stream().filter(l -> l.block == c.getBlock()).count(),
                "C's piece of its line and its half of the way across, in its own Block");
        assertTrue(track.legs.stream().anyMatch(l -> l.block == c.getBlock() && l.end1.equals(v.getCoordsC())));
    }

    @Test
    public void testDrawnStraightThroughACrossoverSetClosed() {
        jmri.util.JUnitUtil.initInternalTurnoutManager();
        jmri.Turnout it = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        LayoutRHXOver t = new LayoutRHXOver("TO1", le);
        LayoutRHXOverView v = new LayoutRHXOverView(t, new Point2D.Double(200.0, 100.0), 0.0, 1.0, 1.0, le);
        le.addLayoutTrack(t, v);
        t.setTurnout("IT1");
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock x = java.util.Objects.requireNonNull(lbm.createNewLayoutBlock("ILB31", "TX"));
        x.initializeLayoutBlock();
        t.setLayoutBlockByName("TX");
        le.getTrainFootprints().setShown(true);
        train("Mail", List.of(x.getBlock()));
        Point2D a = v.getCoordsA();
        Point2D b = v.getCoordsB();
        Point2D m = v.getCoordsCenter();
        // on the A-B line, a quarter of the way from A and from B; and part way across, towards the middle
        Point2D onLineA = new Point2D.Double(a.getX() + (b.getX() - a.getX()) * 0.25,
                a.getY() + (b.getY() - a.getY()) * 0.25);
        Point2D onLineB = new Point2D.Double(a.getX() + (b.getX() - a.getX()) * 0.75,
                a.getY() + (b.getY() - a.getY()) * 0.75);
        Point2D abm = new Point2D.Double((a.getX() + b.getX()) / 2, (a.getY() + b.getY()) / 2);
        Point2D across = new Point2D.Double(abm.getX() + (m.getX() - abm.getX()) * 0.6,
                abm.getY() + (m.getY() - abm.getY()) * 0.6);

        it.setCommandedState(jmri.Turnout.CLOSED);
        BufferedImage image = draw();
        assertTrue(drawnAt(image, (int) onLineA.getX(), (int) onLineA.getY()), "closed: drawn along the A-B line");
        assertTrue(drawnAt(image, (int) onLineB.getX(), (int) onLineB.getY()), "all the way to B");
        assertFalse(drawnAt(image, (int) across.getX(), (int) across.getY()), "and not across to the other line");

        it.setCommandedState(jmri.Turnout.THROWN);
        image = draw();
        assertTrue(drawnAt(image, (int) across.getX(), (int) across.getY()), "thrown: drawn across");
        assertFalse(drawnAt(image, (int) onLineB.getX(), (int) onLineB.getY()), "and not on to B");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initLayoutBlockManager();
        le = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Train Footprints Test"));
    }

    @AfterEach
    public void tearDown() {
        if (le != null) {
            JUnitUtil.dispose(le);
        }
        le = null;
        jmri.jmrit.display.EditorFrameOperator.clearEditorFrameOperatorThreads();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
