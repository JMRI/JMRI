package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A record's first detected wheel, estimated off the layout thread.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainHeadPositionTest {

    private static final long S = 1_000_000_000L; // a second, in nanoseconds

    private static long lastFix(TrainRecord r) {
        List<TrainRecord.TrailEntry> trail = ThreadingUtil.runOnGUIwithReturn(r::getTrail);
        return trail.get(trail.size() - 1).getTimeNanos();
    }

    /**
     * The estimate follows the record: its fixes, the speed it is measured
     * to run at, and nothing once disposed. It is asked for here on the
     * test's thread, which is not the layout thread.
     */
    @Test
    public void testFollowsTheRecord() {
        long start = System.nanoTime() - 2 * S;
        TrainRecord r = TrainPositionEstimatorTest.trainIntoB(start); // at 200 mm/s by its profile, for 2 s already
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        AtomicInteger fixes = new AtomicInteger();
        TrainHeadPosition head = ThreadingUtil.runOnGUIwithReturn(() -> new TrainHeadPosition(r, fixes::incrementAndGet));
        assertFalse(ThreadingUtil.isLayoutThread(), "not on the layout thread");

        TrainPositionEstimate inB = Objects.requireNonNull(head.estimate(lastFix(r) + S));
        assertSame(bm.getBlock("IB2"), inB.getBlock());
        assertEquals(200, inB.getBestMm(), 1, "1 s at 200 mm/s from when B's sensor reported: the wheel, no overhang");
        assertEquals(1, head.getSpeedRatio(), 0, "nothing measured");
        assertFalse(head.isSpeedMeasured());
        assertEquals(0, fixes.get(), "no fix since it was made");

        // the front enters C: a fix, told once the estimate is from it
        Sensor c = InstanceManager.getDefault(SensorManager.class).provideSensor("IS3");
        ThreadingUtil.runOnLayout(() -> c.setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> fixes.get() == 1, "told of the fix in C");
        TrainPositionEstimate inC = Objects.requireNonNull(head.estimate(lastFix(r) + 2 * S));
        assertSame(bm.getBlock("IB3"), inC.getBlock());
        assertEquals(400, inC.getBestMm(), 1, "2 s at 200 mm/s");

        // measured to run at 80% of its profile
        for (int i = 0; i < TrainPositionEstimator.MEASURED_CROSSINGS; i++) {
            TrainPositionEstimatorTest.crossB(r, start, 1 + 3 * i, 2.5);
        }
        assertEquals(0.8, head.getSpeedRatio(), 0.001);
        assertTrue(head.isSpeedMeasured());
        assertEquals(320, Objects.requireNonNull(head.estimate(lastFix(r) + 2 * S)).getBestMm(), 1, "2 s at 160 mm/s");

        // C's detector found to report half a second late: the wheel entered C that much sooner
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> measurements.setDetectorDelay(Objects.requireNonNull(bm.getBlock("IB3")), 0.5));
        assertEquals(400, Objects.requireNonNull(head.estimate(lastFix(r) + 2 * S)).getBestMm(), 1, "2.5 s at 160 mm/s");
        assertEquals(1, fixes.get(), "none of that was a fix");

        ThreadingUtil.runOnLayout(head::dispose);
        assertNull(head.estimate(lastFix(r) + 2 * S), "disposed");
        assertEquals(1, head.getSpeedRatio(), 0);
        assertFalse(head.isSpeedMeasured());
    }

    /**
     * How late a Block behind the leading end is known to be empty is kept
     * for whoever asks off the layout thread, and still after the train has
     * left the Block: Dispatcher asks as the Block goes empty, when the
     * record may already have left it.
     */
    @Test
    public void testHowLateABlockBehindIsKnownEmpty() {
        TrainRecord r = TrainPositionEstimatorTest.trainIntoB(System.nanoTime() - 2 * S); // in A and B, front in B
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        Block a = Objects.requireNonNull(bm.getBlock("IB1"));
        Block b = Objects.requireNonNull(bm.getBlock("IB2"));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainHeadPosition head = ThreadingUtil.runOnGUIwithReturn(() -> new TrainHeadPosition(r, null));
        assertNull(head.getEmptyLateness(a), "nothing given or measured");
        assertFalse(ThreadingUtil.isLayoutThread(), "not on the layout thread");

        // A measured three times going empty 0.4 s later than the train's passing explained
        TrainTrackingTestFigures.boundary(measurements, a, b, 0.4);
        assertEquals(0.4, Objects.requireNonNull(head.getEmptyLateness(a)), 0.001, "as measured at the boundary");

        // A's detector is given to report it empty 0.3 s late, and its sensor waits another 0.2 s
        Sensor aSensor = Objects.requireNonNull(a.getSensor());
        ThreadingUtil.runOnLayout(() -> {
            aSensor.setUseDefaultTimerSettings(false);
            aSensor.setSensorDebounceGoingInActiveTimer(200);
            measurements.setDetectorEmptyDelay(a, 0.3);
        });
        assertEquals(0.5, Objects.requireNonNull(head.getEmptyLateness(a)), 0.001, "the detector's delay and the sensor's");
        assertNull(head.getEmptyLateness(b), "the Block the leading end is in has none");

        // the train leaves A: still known, for whoever acts on A going empty
        ThreadingUtil.runOnLayout(() -> aSensor.setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(() -> r.getBlocks().size()) == 1, "the train left A");
        assertEquals(0.5, Objects.requireNonNull(head.getEmptyLateness(a)), 0.001, "kept after the train has left A");

        ThreadingUtil.runOnLayout(head::dispose);
        assertNull(head.getEmptyLateness(a), "disposed");
    }

    /**
     * A train running rear first leaves the Block its front is in behind it:
     * that is the Block whose lateness going empty is wanted.
     */
    @Test
    public void testHowLateABlockBehindATrainRunningRearFirstIsKnownEmpty() {
        JUnitUtil.initConnectionConfigManager(); // no layout hardware: the internal sensors are detectors
        Block a = TrainPositionEstimatorTest.detected("A", 1, 1000);
        Block b = TrainPositionEstimatorTest.detected("B", 2, 1000);
        Block z = TrainPositionEstimatorTest.detected("Z", 3, 1000);
        for (Block[] pair : new Block[][]{{z, a}, {a, b}}) {
            pair[0].addPath(new Path(pair[1], 0, 0));
            pair[1].addPath(new Path(pair[0], 0, 0));
        }
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        // standing in A and B, its front in B, then its rear enters Z
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Shunter");
            t.place(List.of(b, a), true);
            return t;
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS3").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getLeadingEnd) == TrainRecord.End.REAR,
                "the rear entered Z");
        assertEquals(List.of(b, a, z), ThreadingUtil.runOnGUIwithReturn(r::getBlocks), "front first");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> {
            measurements.setDetectorEmptyDelay(a, 0.3);
            measurements.setDetectorEmptyDelay(b, 0.4);
            measurements.setDetectorEmptyDelay(z, 0.5);
        });
        TrainHeadPosition head = ThreadingUtil.runOnGUIwithReturn(() -> new TrainHeadPosition(r, null));
        assertEquals(0.4, Objects.requireNonNull(head.getEmptyLateness(b)), 0.001, "the Block it leaves first");
        assertEquals(0.3, Objects.requireNonNull(head.getEmptyLateness(a)), 0.001);
        assertNull(head.getEmptyLateness(z), "the Block its leading end, the rear, is in");
        ThreadingUtil.runOnLayout(head::dispose);
    }

    /**
     * Where the train is in its Block by when it entered the Block before,
     * and the speed it has been measured to run at.
     */
    @Test
    public void testWhereItIsByWhenItEnteredTheBlockBefore() {
        TrainRecord r = TrainPositionEstimatorTest.trainIntoB(System.nanoTime() - 2 * S); // B is 400 mm long
        long intoB = lastFix(r);
        TrainHeadPosition head = ThreadingUtil.runOnGUIwithReturn(() -> new TrainHeadPosition(r, null));
        Sensor c = InstanceManager.getDefault(SensorManager.class).provideSensor("IS3");
        ThreadingUtil.runOnLayout(() -> c.setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> lastFix(r) != intoB, "into C");
        assertNull(head.estimateFromBlockBefore(intoB + 5 * S / 2), "its speed hasn't been measured");

        // three crossings of B at its profile's speed, which may be out by a twentieth
        for (int i = 0; i < 3; i++) {
            TrainPositionEstimatorTest.crossB(r, intoB - 2 * S, 1, 2);
        }
        TrainPositionEstimate in = Objects.requireNonNull(head.estimateFromBlockBefore(intoB + 5 * S / 2));
        assertSame(InstanceManager.getDefault(BlockManager.class).getBlock("IB3"), in.getBlock());
        assertEquals(100, in.getBestMm(), 1, "2.5 s at 200 mm/s, 400 mm of it through B");
        assertEquals(75, in.getMinMm(), 1);
        assertEquals(125, in.getMaxMm(), 1);
        assertNull(head.estimateFromBlockBefore(intoB + 2 * S), "it may not be out of B yet");

        // told to stop: how far it ran on isn't known well enough
        jmri.LocoSpeedSource stop = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0f, true, intoB + S);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(stop, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 2, "told to stop");
        assertNull(head.estimateFromBlockBefore(intoB + 5 * S / 2));
        ThreadingUtil.runOnLayout(head::dispose);
    }

    /**
     * How far the train has run in the last while counts what it ran before
     * its leading end entered the Block it is in now, which the estimate of
     * where it is doesn't.
     */
    @Test
    public void testHowFarItHasRunInTheLastWhile() {
        // at 200 mm/s since ten seconds ago, and into B just now
        TrainRecord r = TrainPositionEstimatorTest.trainIntoB(System.nanoTime() - 10 * S);
        TrainHeadPosition head = ThreadingUtil.runOnGUIwithReturn(() -> new TrainHeadPosition(r, null));
        assertEquals(1000, Objects.requireNonNull(head.getRunInLast(5)), 1, "5 s at 200 mm/s, most of it in A");
        assertEquals(0, Objects.requireNonNull(head.getRunInLast(0)), 0.0);
        assertNull(head.getRunInLast(3600), "its speed that long ago isn't known");
        ThreadingUtil.runOnLayout(head::dispose);
        assertNull(head.getRunInLast(5), "disposed");
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws java.io.IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
