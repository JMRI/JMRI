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

import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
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
