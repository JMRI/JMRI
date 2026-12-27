package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockManager;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.End;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.Reason.Rule;
import jmri.TrainRecordManager;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Trains divided and put together: {@link TrainCorrections#uncoupled} and
 * {@link TrainCorrections#joined}, and how the parts are then followed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainUncoupledAndJoinedTest {

    private TrainRecordManager manager;
    private long nanos = 1_000_000_000L;

    private void set(Block b, int state) {
        nanos += 1_000_000_000L;
        long t = nanos;
        Sensor s = Objects.requireNonNull(b.getSensor(), "sensor");
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, t));
    }

    /** Blocks in a line, each with a detector and joined to the next. */
    private Block[] line(String... names) {
        Block[] blocks = new Block[names.length];
        for (int i = 0; i < names.length; i++) {
            Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + names[i]);
            b.setUserName(names[i]);
            b.setSensor(InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + names[i]).getSystemName());
            set(b, Sensor.INACTIVE);
            blocks[i] = b;
            if (i > 0) {
                blocks[i - 1].addPath(new Path(b, 0, 0));
                b.addPath(new Path(blocks[i - 1], 0, 0));
            }
        }
        return blocks;
    }

    /** A train placed front first, its Blocks shown occupied. */
    private TrainRecord train(String name, Detection detection, Double lengthMm, Block... blocks) {
        for (Block b : blocks) {
            set(b, Sensor.ACTIVE);
        }
        TrainRecord r = manager.newRecord(name);
        ThreadingUtil.runOnLayout(() -> {
            r.setDetection(detection);
            r.setLength(LengthSource.ENTERED, lengthMm);
            r.place(List.of(blocks), true);
        });
        return r;
    }

    private static TrainRecord uncouple(TrainRecord r, End left, Double lengthMm) {
        return Objects.requireNonNull(
                ThreadingUtil.runOnGUIwithReturn(() -> TrainCorrections.uncoupled(r, "Rake", left, lengthMm)));
    }

    private static void join(TrainRecord r, TrainRecord rake, End at) {
        ThreadingUtil.runOnLayout(() -> TrainCorrections.joined(r, rake, at));
    }

    @Test
    public void testUncoupledPartsShareTheLength() {
        Block[] b = line("A", "B");
        TrainRecord r = train("T", Detection.ENTIRE_TRAIN, 1000.0, b[1], b[0]);
        TrainRecord rake = uncouple(r, End.REAR, 700.0);
        assertEquals("T", rake.getLeftStandingBy());
        assertNull(r.getLeftStandingBy(), "the part with the loco isn't standing stock");
        assertEquals(700.0, rake.getHoldingLength());
        assertEquals(300.0, r.getHoldingLength());
        assertEquals(List.of(b[1], b[0]), rake.getBlocks(), "where the cut was isn't known");
        assertEquals(Detection.ENTIRE_TRAIN, rake.getDetection());
        assertEquals(Rule.LEFT_STANDING, Objects.requireNonNull(rake.getReason(b[1])).getRule());
    }

    @Test
    public void testEachPartKeepsTheMarkerAtItsEnd() {
        Block[] b = line("A", "B");
        TrainRecord r = train("T", Detection.HEAD_AND_TAIL, 1000.0, b[1], b[0]);
        TrainRecord rake = uncouple(r, End.REAR, 700.0);
        assertEquals(Detection.HEAD_ONLY, r.getDetection());
        assertEquals(List.of(DetectionMarker.rear(null)), rake.getMarkers());
    }

    /** Stock uncoupled was in its train's Blocks already: it doesn't say the train was never there. */
    @Test
    public void testTrainStaysWhereItWas() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T", Detection.ENTIRE_TRAIN, null, b[0]);
        set(b[1], Sensor.ACTIVE);
        uncouple(r, End.REAR, null);
        assertEquals(List.of(b[1], b[0]), r.getBlocks());
    }

    @Test
    public void testUncoupledRefused() {
        Block[] b = line("A", "B");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 1000.0, b[1]);
        assertThrows(IllegalArgumentException.class, () -> TrainCorrections.uncoupled(r, "Rake", End.FRONT, null),
                "nothing would see the part that goes on");
        assertThrows(IllegalArgumentException.class, () -> TrainCorrections.uncoupled(r, "Rake", End.REAR, 0.0));
        assertThrows(IllegalArgumentException.class, () -> TrainCorrections.uncoupled(r, "T", End.REAR, null));
        TrainRecord unplaced = manager.newRecord("Unplaced");
        assertThrows(IllegalArgumentException.class,
                () -> TrainCorrections.uncoupled(unplaced, "Rake", End.REAR, null));
        assertThrows(IllegalArgumentException.class, () -> TrainCorrections.joined(r, unplaced, End.REAR));
        assertEquals(List.of(r, unplaced), manager.getRecords());
        assertEquals(1000.0, r.getHoldingLength(), "nothing has changed");
    }

    /** The loco draws away from stock detection sees: the stock is not taken along, and the loco is let go of it. */
    @Test
    public void testLocoLeavesDetectedStock() {
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord r = train("T", Detection.ENTIRE_TRAIN, null, b[1], b[0]);
        TrainRecord rake = uncouple(r, End.REAR, null);
        set(b[2], Sensor.ACTIVE);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "the only one that can have entered C");
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        assertEquals(List.of(b[1], b[0]), rake.getBlocks());
        set(b[1], Sensor.INACTIVE); // the loco is clear of B; the stock is in A
        assertEquals(List.of(b[2]), r.getBlocks(), "A is occupied by the stock");
        assertEquals(List.of(b[0]), rake.getBlocks());
        assertEquals(Confidence.CONFIRMED, rake.getConfidence());
        set(b[3], Sensor.ACTIVE);
        set(b[2], Sensor.INACTIVE);
        assertEquals(List.of(b[3]), r.getBlocks());
        assertEquals(List.of(b[0]), rake.getBlocks());
    }

    /** Stock detection doesn't see is kept where it was left, whatever its Blocks show. */
    @Test
    public void testUndetectedStockIsNotForgotten() {
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 1000.0, b[1]);
        TrainRecord rake = uncouple(r, End.REAR, null);
        assertEquals(Detection.NOT_DETECTED, rake.getDetection());
        assertEquals(1000.0, rake.getHoldingLength());
        assertNull(r.getHoldingLength(), "the loco alone");
        List<Block> where = rake.getBlocks();
        assertTrue(where.contains(b[1]), "it may be beside the loco");
        set(b[2], Sensor.ACTIVE);
        set(b[1], Sensor.INACTIVE);
        set(b[3], Sensor.ACTIVE);
        set(b[2], Sensor.INACTIVE);
        set(b[4], Sensor.ACTIVE);
        set(b[3], Sensor.INACTIVE);
        assertEquals(List.of(b[4]), r.getBlocks());
        assertEquals(where, rake.getBlocks(), "an empty Block doesn't say it has gone");
        // another train comes for it
        TrainRecord other = train("Other", Detection.HEAD_ONLY, 200.0, b[2]);
        set(b[1], Sensor.ACTIVE);
        assertTrue(other.getBlocks().contains(b[1]), "it can enter the stock's Block: " + other.getBlocks());
        assertEquals(where, rake.getBlocks());
        assertEquals(Confidence.CONFIRMED, other.getConfidence());
    }

    /** Stock can't move by itself: a detector that stops seeing it once its train has gone has dropped out. */
    @Test
    public void testDetectedStockIsKeptThroughADropOut() {
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord r = train("T", Detection.ENTIRE_TRAIN, null, b[2], b[1], b[0]);
        TrainRecord rake = uncouple(r, End.REAR, null);
        set(b[3], Sensor.ACTIVE);
        set(b[2], Sensor.INACTIVE);
        set(b[4], Sensor.ACTIVE);
        set(b[3], Sensor.INACTIVE);
        assertEquals(List.of(b[4]), r.getBlocks());
        assertEquals(List.of(b[1], b[0]), rake.getBlocks());
        set(b[1], Sensor.INACTIVE);
        assertEquals(List.of(b[1], b[0]), rake.getBlocks(), "nothing was there to take it away");
        assertEquals(Confidence.ESTIMATED, rake.getConfidence());
        set(b[1], Sensor.ACTIVE);
        assertEquals(Confidence.CONFIRMED, rake.getConfidence(), "seen again");
        assertEquals(List.of(b[4]), r.getBlocks());
    }

    /** With no split said, a Head Only train leaves nothing behind it. */
    @Test
    public void testNothingLeftWhereNoSplitIsSaid() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 1000.0, b[1]);
        set(b[2], Sensor.ACTIVE);
        set(b[1], Sensor.INACTIVE);
        assertEquals(List.of(r), manager.getRecords());
        assertEquals(List.of(b[2]), r.getBlocks());
        assertEquals(Detection.HEAD_ONLY, r.getDetection());
        assertEquals(1000.0, r.getHoldingLength());
        assertNull(r.getLeftStandingBy());
    }

    /** A Head Only loco runs round its stock: the same train, the same length, its front at the other end. */
    @Test
    public void testRunRound() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 1000.0, b[1]);
        IdTag tag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1");
        TrainRecord rake = uncouple(r, End.REAR, null);
        ThreadingUtil.runOnLayout(() -> {
            rake.addIdTag(tag);
            r.place(List.of(b[0]), true); // round the loop, now at the other end of its stock
        });
        join(r, rake, End.FRONT);
        assertEquals(List.of(r), manager.getRecords(), "one train again");
        assertTrue(rake.isDisposed());
        assertEquals(Detection.HEAD_ONLY, r.getDetection(), "by the other end");
        assertEquals(b[0], r.getBlocks().get(0), "the loco's end is the front");
        assertTrue(r.getBlocks().contains(b[1]));
        assertEquals(1000.0, r.getHoldingLength());
        assertTrue(r.getIdTags().contains(tag));
        assertEquals(2, r.getTrainComponents().size());
        assertEquals(Rule.JOINED, Objects.requireNonNull(r.getReason(b[0])).getRule());
        // and again
        TrainRecord again = uncouple(r, End.REAR, null);
        assertEquals(1000.0, again.getHoldingLength());
    }

    @Test
    public void testJoinedAheadOfATrainWithStock() {
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 500.0, b[0]);
        TrainRecord first = train("First", Detection.ENTIRE_TRAIN, 900.0, b[3], b[2], b[1]);
        TrainRecord rake = uncouple(first, End.REAR, 600.0);
        join(r, rake, End.FRONT);
        assertEquals(List.of(b[3], b[2], b[1], b[0]), r.getBlocks(), "the stock is ahead, in order");
        assertEquals(1100.0, r.getHoldingLength());
        assertEquals(Detection.HEAD_ONLY, r.getDetection(), "the stock now ahead is seen");
    }

    @Test
    public void testStandingUntilItHasALoco() {
        Block[] b = line("A", "B");
        TrainRecord r = train("T", Detection.ENTIRE_TRAIN, null, b[0]);
        TrainRecord rake = uncouple(r, End.REAR, null);
        RosterEntry e = new RosterEntry();
        e.setId("47012");
        ThreadingUtil.runOnLayout(() -> rake.insertFirstRosterEntry(e));
        assertNull(rake.getLeftStandingBy());
        assertThrows(IllegalArgumentException.class, () -> rake.setLeftStandingBy("T"));
    }

    @Test
    public void testKeptBetweenSessions() {
        Block[] b = line("A", "B");
        TrainRecord r = train("T", Detection.HEAD_ONLY, 1000.0, b[1]);
        TrainRecord rake = uncouple(r, End.REAR, null);
        org.jdom2.Element e = TrainRecordXml.store(rake);
        ThreadingUtil.runOnLayout(() -> manager.remove(rake));
        TrainRecord back = Objects.requireNonNull(
                ThreadingUtil.runOnGUIwithReturn(() -> TrainRecordXml.load(manager, e)));
        assertEquals("T", back.getLeftStandingBy());
        assertEquals(Detection.NOT_DETECTED, back.getDetection());
        assertFalse(TrainRecordXml.store(r).toString().isEmpty());
        assertNull(TrainRecordXml.store(r).getAttribute(TrainRecordXml.LEFT_STANDING_BY));
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
