package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrit.trainrecord.TrainPositionEstimate;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The detector of the Block a train's leading end is in drops out while the
 * train is still in the Block behind, checked against a simulated train: the
 * train is kept in the Block, not taken to have left it, so when the Block
 * shows occupied again the train hasn't entered it a second time, and train
 * tracking's estimate still counts from when it first did.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainRecordWatcherDropOutSimulatedTest {

    private static final int ADDRESS = 3;
    private static final double FULL_SPEED = 250; // mm/s at full throttle
    private static final double LENGTH = 300;

    private Block[] b;

    /**
     * A 300 mm train, front 350 mm into B, runs on through C, whose detector
     * doesn't see it while its front is 100 mm to 450 mm in, 0.8 s after it
     * entered: C empties while the rear is still in B. C is in its trail
     * once, and 470 mm into C the estimate is as near the truth as it was
     * 30 mm in. Taken to have left C
     * and entered it again, the estimate would count from 450 mm in.
     */
    @Test
    public void testFrontBlockDropOutIsKept() {
        VirtualTrain t = train();
        TrainRecord r = recordFor(t, b[1], b[0], 350);
        SimulationTestUtil.layout().getFaults().dropOut(b[2], b[1], 100, 450);
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0.5f);

        double before = errorWhenFrontAt(t, r, b[2], 30);
        SimulationTestUtil.waitForTruth(x -> {
            var tt = x.getTrain(t);
            return tt != null && tt.getFrontBlock() == b[2] && tt.getFrontPositionMm() > 150;
        }, "front in C's drop-out");
        assertEquals(Block.UNOCCUPIED, b[2].getState(), "C shows empty");
        assertTrue(ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(b[2]), "kept in C");
        double after = errorWhenFrontAt(t, r, b[2], 470);
        assertEquals(before, after, 30, "the estimate still counts from when the front first entered C");

        SimulationTestUtil.waitForFrontIn(t, b[3]);
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0f);
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(b[3]), "entered D");
        List<Block> trail = new ArrayList<>();
        ThreadingUtil.runOnGUI(() -> r.getTrail().forEach(e -> trail.add(e.getBlock())));
        assertEquals(List.of(b[1], b[2], b[3]), trail, "B, C once, then D");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "seen again");
    }

    /**
     * A train told to back out of the Block its front is in has left it when
     * the Block empties: it is not kept there.
     */
    @Test
    public void testBackingOutLeaves() {
        VirtualTrain t = train();
        TrainRecord r = recordFor(t, b[1], b[0], 350);
        jmri.DccThrottle throttle = SimulationTestUtil.throttle(ADDRESS);
        throttle.setSpeedSetting(0.5f);
        SimulationTestUtil.waitForTruth(x -> {
            var tt = x.getTrain(t);
            return tt != null && tt.getFrontBlock() == b[2] && tt.getFrontPositionMm() > 100;
        }, "front 100 mm into C");
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(b[2]), "entered C");
        throttle.setIsForward(false);
        SimulationTestUtil.waitForFrontIn(t, b[1]);
        JUnitUtil.waitFor(() -> !ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(b[2]), "left C");
        throttle.setSpeedSetting(0f);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "still seen");
    }

    /**
     * Wait for the train's front to be a distance into a Block, and give how
     * far the estimate of its leading end is from the truth then.
     */
    private double errorWhenFrontAt(VirtualTrain t, TrainRecord r, Block block, double mm) {
        SimulationTestUtil.waitForTruth(x -> {
            var tt = x.getTrain(t);
            return tt != null && tt.getFrontBlock() == block && tt.getFrontPositionMm() >= mm;
        }, "front " + mm + " mm into " + block.getDisplayName());
        long now = System.nanoTime();
        double truth = SimulationTestUtil.truth(t).getFrontPositionMm();
        TrainPositionEstimate e = ThreadingUtil.runOnGUIwithReturn(
                () -> TrainPositionEstimator.estimate(r, TrainPositionEstimator.Momentum.NONE, now));
        Objects.requireNonNull(e, "an estimate");
        assertEquals(block, e.getBlock(), "estimated in " + block.getDisplayName());
        return e.getMinMm() - truth;
    }

    private VirtualTrain train() {
        return VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(ADDRESS)).length(LENGTH)
                        .fullSpeed(FULL_SPEED).build())
                .length(LENGTH)
                .detection(Detection.entireTrain())
                .build();
    }

    /**
     * Place the simulated train, and a record for it where the truth puts it,
     * with a roster entry whose speed profile matches the simulated loco.
     */
    private TrainRecord recordFor(VirtualTrain t, Block front, Block from, double frontMm) {
        SimulationTestUtil.place(t, front, from, frontMm);
        List<Block> where = new ArrayList<>(SimulationTestUtil.truth(t).getBlocks());
        RosterEntry entry = new RosterEntry();
        entry.setId("Loco " + ADDRESS);
        entry.setDccAddress(Integer.toString(ADDRESS));
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, (float) FULL_SPEED, (float) FULL_SPEED);
        profile.setSpeed(500, (float) FULL_SPEED / 2, (float) FULL_SPEED / 2);
        entry.setSpeedProfile(profile);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord made = manager.newRecord("T");
            made.setRosterEntries(List.of(entry));
            made.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
            made.setLength(TrainRecord.LengthSource.ENTERED, LENGTH);
            // front first
            List<Block> ordered = new ArrayList<>();
            for (int i = b.length - 1; i >= 0; i--) {
                if (where.contains(b[i])) {
                    ordered.add(b[i]);
                }
            }
            made.place(ordered, true);
            return made;
        });
        JUnitUtil.waitFor(r::isPlaced, "placed");
        return r;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        SimulationTestUtil.setUpSimulatedProfile();
        b = SimulationTestUtil.line(500, "A", "B", "C", "D", "E");
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
