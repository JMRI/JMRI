package jmri.jmrit.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SpeedStepMode;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutRHTurnout;
import jmri.jmrit.display.layoutEditor.LayoutRHTurnoutView;
import jmri.jmrit.display.layoutEditor.LayoutRHXOver;
import jmri.jmrit.display.layoutEditor.LayoutRHXOverView;
import jmri.jmrit.display.layoutEditor.LayoutSingleSlip;
import jmri.jmrit.display.layoutEditor.LayoutSingleSlipView;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTraverser;
import jmri.jmrit.display.layoutEditor.LayoutTraverserView;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.jmrit.display.layoutEditor.LayoutTurntableView;
import jmri.jmrit.display.layoutEditor.LevelXing;
import jmri.jmrit.display.layoutEditor.LevelXingView;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.display.layoutEditor.PositionablePointView;
import jmri.jmrit.display.layoutEditor.TrackSegment;
import jmri.jmrit.display.layoutEditor.TrackSegmentView;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests of {@link LayoutEntry}: following a Layout Editor drawing, on a panel built in code with
 * internal sensors and turnouts. The simulator walks the drawing itself; these
 * check its walking, and the mover on a drawing, against the drawing. They
 * set no truth offset and check the simulator's own code only.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class LayoutEntryTest {

    private static final double TIME_MARGIN = 1e-6;

    private LayoutEditor le;
    private TrackModels models;
    private int count;

    private static Sensor sensorOf(Block b) {
        return Objects.requireNonNull(b.getSensor(), b.getDisplayName() + " has a sensor");
    }

    private Block block(String name, double length) {
        LayoutBlock lb = Objects.requireNonNull(
                InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock(null, name),
                "Layout Block " + name + " created");
        lb.initializeLayoutBlock();
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        try {
            s.setKnownState(Sensor.INACTIVE);
        } catch (jmri.JmriException e) {
            throw new IllegalStateException(e);
        }
        lb.setOccupancySensorName("IS" + name);
        lb.getBlock().setLength((float) length);
        return lb.getBlock();
    }

    /**
     * The way on from a passage through a Block.
     *
     * @param p the passage
     * @return the entry into the next Block
     */
    private static TrackEntry next(Passage p) {
        return Objects.requireNonNull(p.next, "a way on from " + p.entry.getBlock().getDisplayName());
    }

    /**
     * A Block's user name, which every Block made by {@link #block} has.
     *
     * @param b the Block
     * @return its user name
     */
    private static String userName(Block b) {
        return Objects.requireNonNull(b.getUserName(), b.getSystemName() + " has a user name");
    }

    private LayoutBlock lb(Block b) {
        return InstanceManager.getDefault(LayoutBlockManager.class).getLayoutBlock(b);
    }

    private Point2D at() {
        count++;
        return new Point2D.Double(20.0 * count, 20.0 * count);
    }

    // The drawing is built on the GUI thread, as Swing code should be.

    private PositionablePoint point(PositionablePoint.PointType type) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            PositionablePoint p = new PositionablePoint("P" + (++count), type, le);
            le.addLayoutTrack(p, new PositionablePointView(p, at(), le));
            return p;
        });
    }

    /** A segment from a positionable point to another piece. */
    private TrackSegment segment(LayoutTrack c1, HitPointType t1, LayoutTrack c2, HitPointType t2, Block b) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrackSegment s = new TrackSegment("T" + (++count), c1, t1, c2, t2, true, le);
            s.setLayoutBlockByName(b.getUserName());
            le.addLayoutTrack(s, new TrackSegmentView(s, le));
            for (Object[] end : new Object[][]{{c1, t1}, {c2, t2}}) {
                if (end[0] instanceof PositionablePoint) {
                    PositionablePoint p = (PositionablePoint) end[0];
                    if (p.getConnect1() == null) {
                        p.setConnect1(s);
                    } else {
                        p.setConnect2Actual(s);
                    }
                }
            }
            return s;
        });
    }

    private static void connect(LayoutTurnout t, HitPointType type, TrackSegment s) {
        try {
            ThreadingUtil.runOnGUIWithJmriException(() -> t.setConnection(type, s, HitPointType.TRACK));
        } catch (jmri.JmriException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void connect(LevelXing x, HitPointType type, TrackSegment s) {
        try {
            ThreadingUtil.runOnGUIWithJmriException(() -> x.setConnection(type, s, HitPointType.TRACK));
        } catch (jmri.JmriException e) {
            throw new IllegalStateException(e);
        }
    }

    private Turnout turnout(String name) {
        return InstanceManager.getDefault(TurnoutManager.class).provideTurnout(name);
    }

    /**
     * Copy the layout's configuration, as a placement does.
     */
    private void copy() {
        models.use(TrackSnapshot.take(java.util.List.of(), java.util.List.of(), models.bridgeEnds())).dispose();
    }

    /**
     * EB - A - anchor - B - turnout in C (throat) - D (continuing) - EB
     *                                             \ E (diverging)  - EB
     */

    private Block[] siding(LayoutRHTurnout[] made) {
        Block[] b = {block("A", 450), block("B", 450), block("C", 300), block("D", 450), block("E", 450)};
        PositionablePoint eb1 = point(PositionablePoint.PointType.END_BUMPER);
        PositionablePoint anchor = point(PositionablePoint.PointType.ANCHOR);
        segment(eb1, HitPointType.POS_POINT, anchor, HitPointType.POS_POINT, b[0]);
        String it1 = turnout("IT1").getSystemName();
        LayoutRHTurnout to = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutRHTurnout t = new LayoutRHTurnout("TO1", le);
            t.setTurnout(it1);
            t.setLayoutBlockByName(userName(b[2]));
            le.addLayoutTrack(t, new LayoutRHTurnoutView(t, at(), 0.0, 1.0, 1.0, le));
            return t;
        });
        TrackSegment sb = segment(anchor, HitPointType.POS_POINT, to, HitPointType.TURNOUT_A, b[1]);
        connect(to, HitPointType.TURNOUT_A, sb);
        PositionablePoint eb2 = point(PositionablePoint.PointType.END_BUMPER);
        TrackSegment sd = segment(to, HitPointType.TURNOUT_B, eb2, HitPointType.POS_POINT, b[3]);
        connect(to, HitPointType.TURNOUT_B, sd);
        PositionablePoint eb3 = point(PositionablePoint.PointType.END_BUMPER);
        TrackSegment se = segment(to, HitPointType.TURNOUT_C, eb3, HitPointType.POS_POINT, b[4]);
        connect(to, HitPointType.TURNOUT_C, se);
        made[0] = to;
        copy();
        return b;
    }

    @Test
    public void testFollowsTurnoutByItsState() {
        LayoutRHTurnout[] to = new LayoutRHTurnout[1];
        Block[] b = siding(to);
        Turnout t = turnout("IT1");
        Passage p = models.entryInto(b[0], null).follow();
        assertEquals(b[1], next(p).getBlock(), "A to B past the anchor");
        p = next(p).follow();
        assertEquals(b[2], next(p).getBlock(), "B to the turnout's Block");
        TrackEntry intoC = next(p);
        t.setCommandedState(Turnout.CLOSED);
        assertEquals(b[3], next(intoC.follow()).getBlock(), "closed: continuing to D");
        t.setCommandedState(Turnout.THROWN);
        assertEquals(b[4], next(intoC.follow()).getBlock(), "thrown: diverging to E");
        ThreadingUtil.runOnGUI(() -> to[0].setContinuingSense(Turnout.THROWN));
        copy();
        assertEquals(b[3], next(intoC.follow()).getBlock(), "continuing sense thrown: thrown is continuing");
        ThreadingUtil.runOnGUI(() -> to[0].setContinuingSense(Turnout.CLOSED));
        copy();
        // trailing through points set against
        t.setCommandedState(Turnout.CLOSED);
        Passage fromE = models.entryInto(b[2], b[4]).follow();
        assertEquals(Passage.Stop.BLOCKED, fromE.stop);
        assertTrue(Objects.requireNonNull(fromE.reason, "a reason it is blocked").text().contains("TO1"));
        t.setCommandedState(Turnout.THROWN);
        assertEquals(b[1], next(models.entryInto(b[2], b[4]).follow()).getBlock(), "thrown: E to B");
        // end of the track
        Passage end = models.entryInto(b[3], b[2]).follow();
        assertEquals(Passage.Stop.END_OF_TRACK, end.stop);
        TrackEntry fromEnd = Objects.requireNonNull(end.back, "a way back from the end bumper");
        assertEquals(b[2], next(fromEnd.follow()).getBlock(), "back from the end bumper into C");
        // reversing an entry twice comes back to it
        assertEquals(intoC, Objects.requireNonNull(intoC.reverse(), "a way back from C").reverse());
    }

    /**
     * A line drawn in full on one panel, EB - A - B - C - EB, and in part on
     * a second, EB - A - B - EB, as a panel showing one area of a layout
     * draws the line beyond it.
     *
     * @return the Blocks A, B and C, and the second panel
     */
    private Object[] partlyDrawnTwice() {
        Block[] b = {block("A", 450), block("B", 450), block("C", 450)};
        PositionablePoint eb1 = point(PositionablePoint.PointType.END_BUMPER);
        PositionablePoint a1 = point(PositionablePoint.PointType.ANCHOR);
        PositionablePoint a2 = point(PositionablePoint.PointType.ANCHOR);
        PositionablePoint eb2 = point(PositionablePoint.PointType.END_BUMPER);
        segment(eb1, HitPointType.POS_POINT, a1, HitPointType.POS_POINT, b[0]);
        segment(a1, HitPointType.POS_POINT, a2, HitPointType.POS_POINT, b[1]);
        segment(a2, HitPointType.POS_POINT, eb2, HitPointType.POS_POINT, b[2]);
        LayoutEditor full = le;
        LayoutEditor part = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Simulation Test Area"));
        le = part;
        PositionablePoint eb3 = point(PositionablePoint.PointType.END_BUMPER);
        PositionablePoint a3 = point(PositionablePoint.PointType.ANCHOR);
        PositionablePoint eb4 = point(PositionablePoint.PointType.END_BUMPER);
        segment(eb3, HitPointType.POS_POINT, a3, HitPointType.POS_POINT, b[0]);
        segment(a3, HitPointType.POS_POINT, eb4, HitPointType.POS_POINT, b[1]);
        le = full;
        copy();
        return new Object[]{b, part};
    }

    @Test
    public void testBlockDrawnInPartOnAnotherPanelGoesOn() {
        Object[] made = partlyDrawnTwice();
        Block[] b = (Block[]) made[0];
        LayoutEditor part = (LayoutEditor) made[1];
        try {
            TrackSnapshot snap = models.snapshot();
            List<LayoutEntry> intoB = LayoutEntry.entriesInto(models, b[1], b[0]);
            assertEquals(2, intoB.size(), "B is entered from A on both panels");
            LayoutEntry onPart = null;
            for (LayoutEntry e : intoB) {
                if (snap.panel(e.piece()) == part) {
                    onPart = e;
                }
            }
            LayoutEntry stub = Objects.requireNonNull(onPart, "an entry on the second panel");
            assertEquals(Passage.Stop.END_OF_TRACK, stub.followDrawing().stop, "the second panel's B ends");
            Passage p = stub.follow();
            assertEquals(Passage.Stop.NONE, p.stop, "the train goes on, by the full drawing");
            assertEquals(b[2], next(p).getBlock());
            assertEquals(stub, p.entry);
            // placing a train comes into B by the full drawing, not "more than one place"
            assertEquals(b[2], next(models.entryInto(b[1], b[0]).follow()).getBlock());
            // a real end of the track still ends
            assertEquals(Passage.Stop.END_OF_TRACK, models.entryInto(b[2], b[1]).follow().stop);
            assertEquals(b[0], next(models.entryInto(b[1], b[2]).follow()).getBlock(), "C back through B to A");
        } finally {
            JUnitUtil.dispose(part);
        }
    }

    @Test
    public void testUnknownTurnoutBlocks() {
        Block[] b = siding(new LayoutRHTurnout[1]);
        assertEquals(Turnout.UNKNOWN, turnout("IT1").getKnownState());
        Passage p = models.entryInto(b[2], b[1]).follow();
        assertEquals(Passage.Stop.BLOCKED, p.stop);
    }

    @Test
    public void testTrainOnDrawing() {
        Block[] b = siding(new LayoutRHTurnout[1]);
        turnout("IT1").setCommandedState(Turnout.THROWN);
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        List<long[]> changes = new ArrayList<>();
        Sensor e = Objects.requireNonNull(b[4].getSensor(), "E has a sensor");
        e.addRawStateListener((s, o, n, time) -> changes.add(new long[]{n, time}));
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(100).fullSpeed(126).build())
                .length(200).build();
        layout.place(t, b[1], b[0], 250.0);
        long t0 = layout.now();
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, true, t0);
        layout.runFor(8.0);
        ThreadingUtil.runOnGUI(() -> {
        });
        // 200 mm to the end of B, 300 through C: E active at 5.0 s; by 8.0 s the train is all in E
        assertEquals(1, changes.size());
        assertEquals(Sensor.ACTIVE, changes.get(0)[0]);
        assertEquals(5.0, (changes.get(0)[1] - t0) / 1e9, TIME_MARGIN);
        assertEquals(b[4], Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed").getFrontBlock(),
                "took the diverging route");
        // reverse back over the turnout, now set against the train from E
        turnout("IT1").setCommandedState(Turnout.CLOSED);
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, false, layout.now());
        layout.runFor(4.0);
        JUnitAppender.assertWarnMessageStartsWith("Simulated train \"T\" has stopped: Turnout \"TO1\" is set against");
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertEquals(List.of(b[4]), truth.getBlocks(), "stopped at the boundary, wholly in E");
        assertEquals(200.0, truth.getFrontPositionMm(), 1e-6, "its rear at the start of E");
        layout.dispose();
    }

    @Test
    public void testTurnoutsNobodySetAreSetClosedWhenTrainsArePlaced() {
        Block[] b = siding(new LayoutRHTurnout[1]);
        Turnout t = turnout("IT1");
        assertEquals(Turnout.UNKNOWN, t.getKnownState(), "not set since start-up");
        SimulatedLayout layout = new SimulatedLayout(true);
        VirtualTrain train = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(100).build())
                .length(200).build();
        layout.place(train, b[1], b[0], 250.0);
        assertEquals(Turnout.CLOSED, t.getKnownState(), "set closed: real turnouts are one way or the other");
        t.setCommandedState(Turnout.THROWN);
        VirtualTrain other = VirtualTrain.builder("U")
                .loco(SimulatedLoco.builder(new DccLocoAddress(4, false)).length(100).build())
                .length(200).build();
        layout.place(other, b[4], b[2], 300.0);
        assertEquals(Turnout.THROWN, t.getKnownState(), "turnouts set are left alone");
        layout.dispose();
    }

    @Test
    public void testTurnoutMovedUnderTrain() {
        Block[] b = siding(new LayoutRHTurnout[1]);
        turnout("IT1").setCommandedState(Turnout.THROWN);
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(100).fullSpeed(126).build())
                .length(200).build();
        layout.place(t, b[4], b[2], 100.0); // straddling the turnout's Block C and E
        turnout("IT1").setCommandedState(Turnout.CLOSED);
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(1.0);
        JUnitAppender.assertWarnMessage("Simulated train \"T\" has stopped: The way through \"C\" changed under the train.");
        assertEquals(100.0, Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed").getFrontPositionMm(),
                1e-9, "held where it was");
        layout.dispose();
    }

    /**
     * EB - A - anchor - B (a segment, then turnout TO1 at its far end) - D (continuing) - EB
     *                                                                  \ E (diverging)  - EB
     *
     * @return A, B, D and E
     */
    private Block[] throat() {
        Block[] b = {block("A", 450), block("B", 450), block("D", 450), block("E", 450)};
        PositionablePoint eb1 = point(PositionablePoint.PointType.END_BUMPER);
        PositionablePoint anchor = point(PositionablePoint.PointType.ANCHOR);
        segment(eb1, HitPointType.POS_POINT, anchor, HitPointType.POS_POINT, b[0]);
        String it1 = turnout("IT1").getSystemName();
        LayoutRHTurnout to = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutRHTurnout t = new LayoutRHTurnout("TO1", le);
            t.setTurnout(it1);
            t.setLayoutBlockByName(userName(b[1]));
            le.addLayoutTrack(t, new LayoutRHTurnoutView(t, at(), 0.0, 1.0, 1.0, le));
            return t;
        });
        TrackSegment sb = segment(anchor, HitPointType.POS_POINT, to, HitPointType.TURNOUT_A, b[1]);
        connect(to, HitPointType.TURNOUT_A, sb);
        TrackSegment sd = segment(to, HitPointType.TURNOUT_B, point(PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, b[2]);
        connect(to, HitPointType.TURNOUT_B, sd);
        TrackSegment se = segment(to, HitPointType.TURNOUT_C, point(PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, b[3]);
        connect(to, HitPointType.TURNOUT_C, se);
        copy();
        return b;
    }

    @Test
    public void testTurnoutMovedAheadOfTheTrainInItsBlock() {
        Block[] b = throat();
        turnout("IT1").setCommandedState(Turnout.THROWN);
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(100).fullSpeed(126).build())
                .length(200).build();
        layout.place(t, b[1], b[0], 100.0); // its front in B, short of the turnout at B's far end
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(0.5);
        turnout("IT1").setCommandedState(Turnout.CLOSED); // ahead of the front: not under the train
        layout.runFor(8.0);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertFalse(truth.isDerailed(), "the points moved ahead of it");
        assertEquals(b[2], truth.getFrontBlock(), "it took the way as set when it got there");
        JUnitAppender.assertWarnMessage("Simulated train \"T\" has stopped: The track ends at the far end of \"D\".");
        layout.dispose();
    }

    @Test
    public void testTurnoutMovedAheadOfTheTrainAfterItPlannedAhead() {
        Block[] b = throat();
        turnout("IT1").setCommandedState(Turnout.CLOSED);
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(100).fullSpeed(126).build())
                .length(200).build();
        layout.place(t, b[1], b[0], 400.0); // its front near the turnout, D planned ahead
        throttle.setSpeed(new DccLocoAddress(3, false), 10, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(0.2);
        turnout("IT1").setCommandedState(Turnout.THROWN);
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(8.0);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertFalse(truth.isDerailed(), "the points moved ahead of it");
        assertEquals(b[3], truth.getFrontBlock(), "it took the diverging way, as set when it got there");
        JUnitAppender.assertWarnMessage("Simulated train \"T\" has stopped: The track ends at the far end of \"E\".");
        layout.dispose();
    }

    @Test
    public void testLevelCrossingFouls() {
        // two lines crossing: F - X(AC: H) - G and J - X(BD: I) - K
        Block f = block("F", 450);
        Block g = block("G", 450);
        Block h = block("H", 100);
        Block i = block("I", 100);
        Block j = block("J", 450);
        Block k = block("K", 450);
        LevelXing x = ThreadingUtil.runOnGUIwithReturn(() -> {
            LevelXing c = new LevelXing("X1", le);
            c.setLayoutBlockAC(lb(h));
            c.setLayoutBlockBD(lb(i));
            le.addLayoutTrack(c, new LevelXingView(c, at(), le));
            return c;
        });
        TrackSegment sa = segment(point(PositionablePoint.PointType.END_BUMPER), HitPointType.POS_POINT, x,
                HitPointType.LEVEL_XING_A, f);
        connect(x, HitPointType.LEVEL_XING_A, sa);
        TrackSegment sc = segment(x, HitPointType.LEVEL_XING_C, point(PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, g);
        connect(x, HitPointType.LEVEL_XING_C, sc);
        TrackSegment sbb = segment(point(PositionablePoint.PointType.END_BUMPER), HitPointType.POS_POINT, x,
                HitPointType.LEVEL_XING_B, j);
        connect(x, HitPointType.LEVEL_XING_B, sbb);
        TrackSegment sd = segment(x, HitPointType.LEVEL_XING_D, point(PositionablePoint.PointType.END_BUMPER),
                HitPointType.POS_POINT, k);
        connect(x, HitPointType.LEVEL_XING_D, sd);

        copy();
        assertEquals(h, next(models.entryInto(f, null).follow()).getBlock());
        assertEquals(g, next(models.entryInto(h, f).follow()).getBlock(), "straight over A to C");
        assertEquals(k, next(models.entryInto(i, j).follow()).getBlock(), "straight over B to D");

        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        VirtualTrain one = VirtualTrain.builder("One")
                .loco(SimulatedLoco.builder(new DccLocoAddress(3, false)).length(50).fullSpeed(126).build())
                .length(50).build();
        VirtualTrain two = VirtualTrain.builder("Two")
                .loco(SimulatedLoco.builder(new DccLocoAddress(4, false)).length(50).fullSpeed(126).build())
                .length(50).build();
        layout.place(one, f, null, 400.0);
        layout.place(two, j, null, 350.0);
        long t0 = layout.now();
        throttle.setSpeed(new DccLocoAddress(3, false), 100, SpeedStepMode.NMRA_DCC_128, true, t0);
        throttle.setSpeed(new DccLocoAddress(4, false), 100, SpeedStepMode.NMRA_DCC_128, true, t0);
        layout.runFor(3.0);
        JUnitAppender.assertWarnMessageStartsWith("Simulated trains \"One\" and \"Two\" have collided");
        SimulationTruth.Collision c = layout.getTruth().getCollisions().get(0);
        // One reaches the crossing's Block at 0.5 s, Two at 1.0 s: they foul at 1.0 s
        assertEquals(1.0, (c.getTimeNanos() - t0) / 1e9, TIME_MARGIN);
        layout.dispose();
    }

    @Test
    public void testCrossoverWithBlockInsideIt() {
        // right-hand crossover, each connection point in its own Block
        Block p = block("P", 300);
        Block q = block("Q", 300);
        Block r = block("R", 300);
        Block s = block("S", 300);
        String it2 = turnout("IT2").getSystemName();
        LayoutRHXOver x = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutRHXOver c = new LayoutRHXOver("XO1", le);
            c.setTurnout(it2);
            c.setLayoutBlockByName(userName(p));
            c.setLayoutBlockBByName(userName(q));
            c.setLayoutBlockCByName(userName(r));
            c.setLayoutBlockDByName(userName(s));
            le.addLayoutTrack(c, new LayoutRHXOverView(c, at(), 0.0, 1.0, 1.0, le));
            return c;
        });
        Block w = block("W", 450);
        TrackSegment sa = segment(point(PositionablePoint.PointType.END_BUMPER), HitPointType.POS_POINT, x,
                HitPointType.TURNOUT_A, w);
        connect(x, HitPointType.TURNOUT_A, sa);
        Block[] legs = {block("LB", 300), block("LC", 300), block("LD", 300)};
        HitPointType[] ports = {HitPointType.TURNOUT_B, HitPointType.TURNOUT_C, HitPointType.TURNOUT_D};
        for (int n = 0; n < 3; n++) {
            TrackSegment seg = segment(x, ports[n], point(PositionablePoint.PointType.END_BUMPER),
                    HitPointType.POS_POINT, legs[n]);
            connect(x, ports[n], seg);
        }
        Turnout t = turnout("IT2");
        copy();
        t.setCommandedState(Turnout.CLOSED);
        Passage intoP = models.entryInto(p, w).follow();
        assertEquals(q, next(intoP).getBlock(), "closed: A to B, the boundary inside the crossover");
        assertEquals(legs[0], next(next(intoP).follow()).getBlock());
        t.setCommandedState(Turnout.THROWN);
        intoP = models.entryInto(p, w).follow();
        assertEquals(r, next(intoP).getBlock(), "thrown: A to C");
        assertEquals(legs[1], next(next(intoP).follow()).getBlock());
        Passage fromB = models.entryInto(q, legs[0]).follow();
        assertEquals(Passage.Stop.BLOCKED, fromB.stop, "a right-hand crossover thrown has no way from B");
        // routes A-B and C-D don't foul; A-C fouls B-D's... and A-B
        t.setCommandedState(Turnout.CLOSED);
        Route ab = models.entryInto(p, w).follow().route;
        Route dc = models.entryInto(s, legs[2]).follow().route;
        assertTrue(!ab.fouls(dc), "the two straight routes are separate tracks");
        t.setCommandedState(Turnout.THROWN);
        Route ac = models.entryInto(p, w).follow().route;
        assertTrue(ac.fouls(ab), "crossing over fouls the straight route");
    }

    @Test
    public void testSlip() {
        Block z = block("Z", 300);
        String it3 = turnout("IT3").getSystemName();
        String it4 = turnout("IT4").getSystemName();
        LayoutSingleSlip slip = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutSingleSlip c = new LayoutSingleSlip("SL1", le);
            c.setTurnout(it3);
            c.setTurnoutB(it4);
            c.setLayoutBlockByName(userName(z));
            le.addLayoutTrack(c, new LayoutSingleSlipView(c, at(), 0.0, le));
            return c;
        });
        Block[] ends = {block("SA", 300), block("SB", 300), block("SC", 300), block("SD", 300)};
        HitPointType[] ports = {HitPointType.SLIP_A, HitPointType.SLIP_B, HitPointType.SLIP_C, HitPointType.SLIP_D};
        for (int n = 0; n < 4; n++) {
            TrackSegment seg = segment(slip, ports[n], point(PositionablePoint.PointType.END_BUMPER),
                    HitPointType.POS_POINT, ends[n]);
            connect(slip, ports[n], seg);
        }
        copy();
        // the slip's own table: A-C closed/closed, A-D closed/thrown, B-D thrown/thrown
        turnout("IT3").setCommandedState(Turnout.CLOSED);
        turnout("IT4").setCommandedState(Turnout.CLOSED);
        assertEquals(ends[2], next(models.entryInto(z, ends[0]).follow()).getBlock(), "A to C");
        turnout("IT4").setCommandedState(Turnout.THROWN);
        assertEquals(ends[3], next(models.entryInto(z, ends[0]).follow()).getBlock(), "A to D");
        assertEquals(Passage.Stop.BLOCKED, models.entryInto(z, ends[1]).follow().stop, "nothing set from B");
        turnout("IT3").setCommandedState(Turnout.THROWN);
        assertEquals(ends[3], next(models.entryInto(z, ends[1]).follow()).getBlock(), "B to D");
    }

    /**
     * A turntable with its deck in Block D, controlled by ray turnouts IT10, IT11 and IT12 (each thrown to line
     * the deck up with its ray): ray 0 at 0 degrees to Block A, ray 1 at 180 degrees to Block B, ray 2 at 90
     * degrees to Block C, each ray ending at an end bumper.
     *
     * @return A, B, C and D
     */
    private Block[] turntable() {
        return turntable(Turnout.THROWN);
    }

    /**
     * The same turntable, with each ray turnout's own state setting as given.
     *
     * @param rayState the state set for each ray's turnout in the turntable's editor
     * @return A, B, C and D
     */
    private Block[] turntable(int rayState) {
        Block[] b = {block("A", 300), block("B", 300), block("C", 300), block("D", 300)};
        String[] turnouts = {turnout("IT10").getSystemName(), turnout("IT11").getSystemName(),
            turnout("IT12").getSystemName()};
        LayoutTurntable tt = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutTurntable c = new LayoutTurntable("TT1", le);
            c.setLayoutBlockByName(userName(b[3]));
            le.addLayoutTrack(c, new LayoutTurntableView(c, at(), le));
            c.addRay(0.0);
            c.addRay(180.0);
            c.addRay(90.0);
            c.setTurnoutControlled(true);
            for (int i = 0; i < 3; i++) {
                c.setRayTurnout(i, turnouts[i], rayState);
            }
            return c;
        });
        HitPointType[] rays = {HitPointType.TURNTABLE_RAY_0, HitPointType.TURNTABLE_RAY_1,
            HitPointType.TURNTABLE_RAY_2};
        for (int i = 0; i < 3; i++) {
            TrackSegment s = segment(point(PositionablePoint.PointType.END_BUMPER), HitPointType.POS_POINT, tt,
                    rays[i], b[i]);
            int index = i;
            ThreadingUtil.runOnGUI(() -> tt.setRayConnect(s, index));
        }
        for (int i = 0; i < 3; i++) {
            turnout("IT1" + i).setCommandedState(Turnout.CLOSED);
        }
        copy();
        this.turntable = tt;
        return b;
    }

    /** The turntable the last {@link #turntable(int)} made. */
    private LayoutTurntable turntable;

    /**
     * Line a turntable or traverser up by its turnouts: the one given thrown, the others closed.
     *
     * @param thrown the turnout to throw
     * @param names  all the deck's turnouts
     */
    private void lineUp(String thrown, String... names) {
        for (String n : names) {
            if (!n.equals(thrown)) {
                turnout(n).setCommandedState(Turnout.CLOSED);
            }
        }
        turnout(thrown).setCommandedState(Turnout.THROWN);
    }

    @Test
    public void testRayEndsAtThePitUnlessTheTurntableIsLinedUp() {
        Block[] b = turntable();
        Passage alongA = models.entryInto(b[0], null).follow();
        assertEquals(b[3], next(alongA).getBlock(), "the ray leads onto the deck");
        Passage onto = next(alongA).follow();
        assertEquals(Passage.Stop.BLOCKED, onto.stop, "lined up with nothing");
        Message why = Objects.requireNonNull(onto.reason, "a reason it is blocked");
        assertEquals("\"TT1\" is not lined up with the track the train is on.", why.text());

        lineUp("IT12", "IT10", "IT11", "IT12");
        assertEquals(Passage.Stop.BLOCKED, next(alongA).follow().stop, "lined up with ray 2, not ray 0");

        lineUp("IT10", "IT10", "IT11", "IT12");
        onto = next(alongA).follow();
        assertEquals(Passage.Stop.NONE, onto.stop);
        assertEquals(b[1], next(onto).getBlock(), "lined up with ray 0, it runs across to ray 1 at 180 degrees");
        assertEquals(300.0, onto.length, 1e-9, "the deck's Block length");
        assertEquals(b[0], Objects.requireNonNull(onto.entry.reverse(), "back off the deck").getBlock());

        // two rays' turnouts known thrown at once: moving, or wrongly set. Commanding ray 1's turnout thrown
        // commands the others closed, as the turntable does; ray 0's feedback still says thrown.
        Turnout it10 = turnout("IT10");
        Sensor feedback = InstanceManager.getDefault(SensorManager.class).provideSensor("IS910");
        try {
            feedback.setKnownState(Sensor.ACTIVE);
            it10.provideFirstFeedbackSensor("IS910");
        } catch (jmri.JmriException e) {
            throw new IllegalStateException(e);
        }
        it10.setFeedbackMode(Turnout.ONESENSOR);
        assertEquals(Turnout.THROWN, it10.getKnownState(), "ray 0's turnout known thrown, from its feedback");
        turnout("IT11").setCommandedState(Turnout.THROWN);
        assertEquals(Turnout.CLOSED, it10.getCommandedState(), "the turntable commanded ray 0's turnout closed");
        assertEquals(Turnout.THROWN, it10.getKnownState(), "its feedback still says thrown");
        assertEquals(Passage.Stop.BLOCKED, next(alongA).follow().stop);
    }

    /**
     * A train on the bridge keeps facing the same end of it. With the
     * default setting the end drawn long goes to the selected ray, so the
     * end the train's rear faces (it came on from ray 0, the selected ray)
     * goes to each ray selected after.
     */
    @Test
    public void testTrainOnTheDeckGoesWhereTheDeckTurns() {
        Block[] b = turntable();
        lineUp("IT10", "IT10", "IT11", "IT12");
        LayoutEntry onto = (LayoutEntry) next(models.entryInto(b[0], null).follow());
        LayoutEntry aboard = onto.aboard(onto.follow());
        assertEquals(b[1], next(aboard.follow()).getBlock(), "not turned: across to ray 1");

        lineUp("IT12", "IT10", "IT11", "IT12");
        Passage turned = aboard.follow();
        assertNull(turned.next, "turned to ray 2: its rear faces ray 2, its front the end of the bridge (no ray at 270)");
        assertEquals(Passage.Stop.END_OF_TRACK, turned.stop);
        assertEquals(b[2], Objects.requireNonNull(turned.entry.reverse(), "off backwards onto ray 2").getBlock());

        lineUp("IT11", "IT10", "IT11", "IT12");
        turned = aboard.follow();
        assertEquals(b[0], next(turned).getBlock(), "turned to ray 1: its rear faces ray 1, its front ray 0");
        assertEquals(b[1], Objects.requireNonNull(turned.entry.reverse(), "off backwards onto ray 1").getBlock());
    }

    /**
     * Dave Sand's case on #16081: a train runs onto the bridge from the
     * selected ray and stops, and the ray straight across is selected. The
     * long end swings half way round to it, so the train must change
     * direction to leave by that ray, as on his layout.
     */
    @Test
    public void testTrainMustReverseWhenTheLongEndTurnsToTheRayAcross() {
        Block[] b = turntable();
        lineUp("IT10", "IT10", "IT11", "IT12");
        LayoutEntry onto = (LayoutEntry) next(models.entryInto(b[0], null).follow());
        LayoutEntry aboard = onto.aboard(onto.follow());
        lineUp("IT11", "IT10", "IT11", "IT12"); // ray 1, straight across from ray 0
        Passage turned = aboard.follow();
        assertEquals(b[0], next(turned).getBlock(), "forwards: back to ray 0");
        assertEquals(b[1], Objects.requireNonNull(turned.entry.reverse(), "backwards: ray 1").getBlock());
    }

    /**
     * Set to turn the shorter way round, the bridge doesn't turn for the ray
     * straight across: the end already there serves it.
     */
    @Test
    public void testBridgeTurnsTheShorterWayRound() {
        Block[] b = turntable();
        ThreadingUtil.runOnGUI(() -> turntable.setBridgeTurn(LayoutTurntable.BridgeTurn.SHORTER_WAY));
        copy();
        lineUp("IT10", "IT10", "IT11", "IT12");
        LayoutEntry onto = (LayoutEntry) next(models.entryInto(b[0], null).follow());
        LayoutEntry aboard = onto.aboard(onto.follow());
        lineUp("IT11", "IT10", "IT11", "IT12"); // ray 1: the bridge's far end is there already
        Passage turned = aboard.follow();
        assertEquals(b[1], next(turned).getBlock(), "forwards: on to ray 1, no change of direction");
        assertEquals(b[0], Objects.requireNonNull(turned.entry.reverse(), "backwards: ray 0").getBlock());

        lineUp("IT10", "IT10", "IT11", "IT12"); // and back: still no turn
        assertEquals(b[1], next(aboard.follow()).getBlock(), "still facing ray 1");
    }

    /**
     * Both ends of the bridge are lined up with a ray: a train runs onto it
     * from the ray straight across from the selected one too.
     */
    @Test
    public void testTrainRunsOntoTheBridgeFromTheRayAtItsOtherEnd() {
        Block[] b = turntable();
        lineUp("IT10", "IT10", "IT11", "IT12");
        Passage onto = next(models.entryInto(b[1], null).follow()).follow();
        assertEquals(Passage.Stop.NONE, onto.stop, "ray 1 faces the bridge's other end");
        assertEquals(b[0], next(onto).getBlock(), "across to ray 0");
    }

    @Test
    public void testTrainRidesTheTurntable() {
        Block[] b = turntable();
        lineUp("IT10", "IT10", "IT11", "IT12");
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        DccLocoAddress loco = new DccLocoAddress(3, false);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[0], null, 250.0);
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(2.0); // 50 mm to the deck, then 150 mm onto it: wholly on the deck
        throttle.setSpeed(loco, 0, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(0.5);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertEquals(List.of(b[3]), truth.getBlocks(), "wholly on the deck");

        lineUp("IT12", "IT10", "IT11", "IT12"); // turn it, train and all, to ray 2
        layout.runFor(0.5);
        // the end of the bridge its rear faces went to ray 2 (the long end, as drawn): it backs off onto ray 2
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, false, layout.now());
        layout.runFor(5.0); // 50 mm to the end of the deck, 300 along ray 2
        truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertFalse(truth.isDerailed(), "the deck turned with the train wholly on it");
        assertEquals(List.of(b[2]), truth.getBlocks(), "it left by the ray the deck was turned to");
        JUnitAppender.assertWarnMessage("Simulated train \"T\" has stopped: The track ends at the far end of \"C\".");
        layout.dispose();
    }

    /**
     * The turntable lines up with a ray when its turnout is thrown, whatever
     * the state set for that turnout in the turntable's editor (Closed by
     * default), as the turntable itself and Dispatcher take it.
     */
    @Test
    public void testTrainRunsOntoATurntableWhoseRayTurnoutsAreSetClosed() {
        Block[] b = turntable(Turnout.CLOSED);
        ThreadingUtil.runOnGUI(() -> turntable.setPosition(0)); // as clicking ray 0 on the panel does
        assertEquals(0, (int) ThreadingUtil.runOnGUIwithReturn(() -> turntable.getPosition()),
                "the turntable takes itself to be lined up with ray 0");
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        DccLocoAddress loco = new DccLocoAddress(3, false);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[0], null, 250.0);
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(2.0); // 50 mm to the deck, then 150 mm onto it: wholly on the deck
        throttle.setSpeed(loco, 0, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(0.5);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertEquals(List.of(b[3]), truth.getBlocks(), "wholly on the deck");
        JUnitUtil.waitFor(() -> sensorOf(b[3]).getKnownState() == Sensor.ACTIVE, "the deck shows occupied");
        JUnitUtil.waitFor(() -> sensorOf(b[0]).getKnownState() == Sensor.INACTIVE, "the ray shows clear");
        layout.dispose();
    }

    /**
     * A train backs off a ray with no ray straight across from it onto the
     * deck. Backing, its rear leads: the deck behind it must be followed from
     * its far end, where there is no track.
     */
    @Test
    public void testTrainBacksOntoTheDeckFromARayWithNoRayAcross() {
        Block[] b = turntable(); // ray 2, at 90 degrees to C, has nothing at 270
        lineUp("IT12", "IT10", "IT11", "IT12");
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        DccLocoAddress loco = new DccLocoAddress(3, false);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[2], b[3], 150.0); // facing the bumper, rear 50 mm from the pit
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, false, layout.now());
        layout.runFor(2.0); // back 200 mm: wholly on the deck, short of its far end
        throttle.setSpeed(loco, 0, SpeedStepMode.NMRA_DCC_128, false, layout.now());
        layout.runFor(0.5);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertEquals(List.of(b[3]), truth.getBlocks(), "wholly on the deck");
        JUnitUtil.waitFor(() -> sensorOf(b[3]).getKnownState() == Sensor.ACTIVE, "the deck shows occupied");
        JUnitUtil.waitFor(() -> sensorOf(b[2]).getKnownState() == Sensor.INACTIVE, "the ray shows clear");
        layout.dispose();
    }

    @Test
    public void testTurningTheDeckUnderATrainPartlyOnItDerailsIt() {
        Block[] b = turntable();
        lineUp("IT10", "IT10", "IT11", "IT12");
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        DccLocoAddress loco = new DccLocoAddress(3, false);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[0], null, 250.0);
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(1.0); // front 50 mm onto the deck, rear still on ray 0
        lineUp("IT12", "IT10", "IT11", "IT12");
        layout.runFor(1.0);
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertTrue(truth.isDerailed(), "the deck turned with the train half on it");
        JUnitAppender.assertWarnMessage("Simulated train \"T\" has stopped: The way through \"D\" changed under the train.");
        layout.dispose();
    }

    @Test
    public void testTrainStopsAtThePitWhenTheTurntableIsNotLinedUp() {
        Block[] b = turntable();
        lineUp("IT12", "IT10", "IT11", "IT12");
        SimulatedLayout layout = new SimulatedLayout(true);
        InMemorySpeedSource throttle = new InMemorySpeedSource();
        layout.addSpeedSource(throttle);
        DccLocoAddress loco = new DccLocoAddress(3, false);
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(loco).length(100).fullSpeed(126).build())
                .length(100).build();
        layout.place(t, b[0], null, 150.0);
        throttle.setSpeed(loco, 100, SpeedStepMode.NMRA_DCC_128, true, layout.now());
        layout.runFor(3.0);
        JUnitAppender.assertWarnMessage(
                "Simulated train \"T\" has stopped: \"TT1\" is not lined up with the track the train is on.");
        SimulationTruth.TrainTruth truth = Objects.requireNonNull(layout.getTruth().getTrain(t), "T placed");
        assertEquals(List.of(b[0]), truth.getBlocks(), "stopped at the edge of the pit");
        assertEquals(300.0, truth.getFrontPositionMm(), 1e-6, "its front at the end of the ray");
        layout.dispose();
    }

    @Test
    public void testTraverserKeepsItsSides() {
        // lane 0: slots 0 (Block S0) and 1 (S1) across the deck; lane 1: slots 2 (S2) and 3 (S3); deck in V
        Block[] b = {block("S0", 300), block("S1", 300), block("S2", 300), block("S3", 300), block("V", 200)};
        String[] turnouts = {turnout("IT20").getSystemName(), turnout("IT21").getSystemName()};
        LayoutTraverser tv = ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutTraverser c = new LayoutTraverser("TV1", le);
            c.setLayoutBlockByName(userName(b[4]));
            le.addLayoutTrack(c, new LayoutTraverserView(c, at(), le));
            c.addSlotPair();
            c.addSlotPair();
            c.setTurnoutControlled(true);
            // set Closed: a slot lines up when its turnout is thrown, whatever this setting
            c.setSlotTurnout(0, turnouts[0], Turnout.CLOSED);
            c.setSlotTurnout(2, turnouts[1], Turnout.CLOSED);
            return c;
        });
        HitPointType[] slots = {HitPointType.TRAVERSER_SLOT_0, HitPointType.TRAVERSER_SLOT_1,
            HitPointType.TRAVERSER_SLOT_2, HitPointType.TRAVERSER_SLOT_3};
        for (int i = 0; i < 4; i++) {
            TrackSegment s = segment(point(PositionablePoint.PointType.END_BUMPER), HitPointType.POS_POINT, tv,
                    slots[i], b[i]);
            int index = i;
            ThreadingUtil.runOnGUI(() -> tv.setSlotConnect(s, index));
        }
        turnout("IT21").setCommandedState(Turnout.CLOSED);
        turnout("IT20").setCommandedState(Turnout.THROWN);
        copy();

        LayoutEntry onto = (LayoutEntry) next(models.entryInto(b[0], null).follow());
        Passage across = onto.follow();
        assertEquals(b[1], next(across).getBlock(), "lane 0: from slot 0 across to slot 1");
        assertEquals(Passage.Stop.BLOCKED, next(models.entryInto(b[2], null).follow()).follow().stop,
                "not lined up with lane 1");

        lineUp("IT21", "IT20", "IT21");
        Passage moved = onto.aboard(across).follow();
        assertEquals(b[3], next(moved).getBlock(), "moved to lane 1: off by slot 3, on the far side still");
        assertEquals(b[2], Objects.requireNonNull(moved.entry.reverse(), "slot 2 behind it").getBlock());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initLayoutBlockManager();
        le = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Simulation Test"));
        models = new TrackModels();
    }

    @AfterEach
    public void tearDown() {
        models.use(TrackSnapshot.empty()).dispose();
        if (le != null) {
            JUnitUtil.dispose(le);
            le = null;
        }
        models = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
