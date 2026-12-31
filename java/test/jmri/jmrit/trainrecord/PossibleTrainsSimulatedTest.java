package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Two simulated trains, neither known to be moving or stopped, stand either
 * side of a junction, and one goes on through it. Checked against where it
 * really is: every Block it is in is always one the train is recorded in, or
 * may be in, and is held for it with holds on.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class PossibleTrainsSimulatedTest {

    /** The longest tracking may take to follow a detector, in nanoseconds: it runs on another thread. */
    private static final long MOST_GAP_NANOS = 1_000_000_000L;

    private static final int ADDRESS = 3;

    private TrainRecordManager manager;

    @Test
    public void testAlwaysOneOfThePossibleTrains() {
        // Up3 - Up2 - Up1 - Junction - On1 - On2 - On3, and Down - Junction
        Block[] ups = SimulationTestUtil.line(500, "Up3", "Up2", "Up1", "Junction", "On1", "On2", "On3");
        Block junction = ups[3];
        Block down = SimulationTestUtil.block("Down", 500);
        // from Down only: the simulator needs one way out of the Junction, while to tracking either may have come in,
        // as where the points have no feedback
        down.addPath(new Path(junction, 0, 0));

        VirtualTrain goes = SimulationTestUtil.train("Goes", ADDRESS, 1000, 250);
        VirtualTrain stands = SimulationTestUtil.train("Stands", 4, 300, 250);
        SimulationTestUtil.place(goes, ups[2], ups[1], 200);
        SimulationTestUtil.place(stands, down, null, 400);
        TrainRecord going = record("Goes", ups[2], ups[1], ups[0]);
        TrainRecord standing = record("Stands", down);

        Map<Block, Long> since = new HashMap<>();
        boolean carriedOn = false;
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0.5f);
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (SimulationTestUtil.truth(goes).getFrontBlock() != ups[6]) {
            long now = System.nanoTime();
            assertTrue(now < deadline, "it got there");
            Set<Block> really = Set.copyOf(SimulationTestUtil.truth(goes).getBlocks());
            for (Block b : ups) {
                boolean known = going.getBlocks().contains(b) || manager.getPossibleTrains(b).contains(going);
                boolean held = TrainHolds.mayStillHold(b).contains(going);
                if (really.contains(b) && !(known && held)) {
                    Long start = since.putIfAbsent(b, now);
                    assertTrue(start == null || now - start < MOST_GAP_NANOS, b.getDisplayName()
                            + " has the train in it, " + (known ? "and it isn't held" : "and tracking doesn't say so"));
                } else {
                    since.remove(b);
                }
            }
            carriedOn |= manager.getPossibleTrains(ups[4]).equals(List.of(going, standing));
            assertTrue(manager.getUnexplained().isEmpty(), "explained: " + manager.getUnexplained());
            assertEquals(List.of(down), standing.getBlocks());
            JUnitUtil.waitFor(20);
        }
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0f);

        assertTrue(carriedOn, "it was in On1 before anything showed which train it was");
        JUnitUtil.waitFor(() -> going.getConfidence() == Confidence.CONFIRMED
                && Set.copyOf(going.getBlocks()).equals(Set.copyOf(SimulationTestUtil.truth(goes).getBlocks())),
                "in the end it is known, and where it really is");
        assertEquals(Confidence.CONFIRMED, standing.getConfidence());
        assertEquals(Set.of(), manager.getPossibleBlocks(standing));
        JUnitUtil.waitFor(() -> TrainHolds.mayStillHold(junction).isEmpty(), "the junction is let go");
    }

    private TrainRecord record(String name, Block... blocks) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord(name);
            r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
            r.place(List.of(blocks), false);
            return r;
        });
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        SimulationTestUtil.setUpSimulatedProfile();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setSimplePreferenceState(TrainHolds.PREFERENCE_NAME, true);
        TrainHolds.startIfChosen();
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        if (InstanceManager.containsDefault(TrainHolds.class)) {
            InstanceManager.getDefault(TrainHolds.class).dispose();
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
