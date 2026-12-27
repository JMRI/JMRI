package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Blocks a train may still be in, checked against simulated trains: with
 * Hold Blocks a Train May Still Be In on, every Block the simulator's ground
 * truth puts any part of the train in is either shown occupied by its
 * detector or held for the train, while the train runs; and once the train
 * has gone on and stopped, the Blocks behind it are let go.
 * <p>
 * The simulator and train tracking run on their own threads, so a Block can
 * be neither for the moment between a detector changing and the hold
 * following it. A gap is counted only if it lasts longer than
 * {@link #MOST_GAP_NANOS}; holds are worked out again at least every
 * 500 ms, so a real fault shows as a gap of seconds.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainHoldsSimulatedTest {

    /** The longest a Block may be neither occupied nor held while the train is in it. */
    private static final long MOST_GAP_NANOS = 1_000_000_000L;

    private static final int ADDRESS = 3;
    private static final double FULL_SPEED = 250; // mm/s at full throttle
    private static final double LOCO_LENGTH = 200;

    private TrainRecordManager manager;
    private Block[] b;

    /**
     * A Head Only train: only its loco is detected, so a Block its coaches
     * are still in shows empty once the loco has gone on. Each such Block is
     * held until the coaches have left it, by the train's length.
     */
    @Test
    public void testHeadOnlyTrainsCoachesAreHeld() {
        VirtualTrain t = train(Detection.headOnly(), 700);
        TrainRecord r = recordFor(t, TrainRecord.Detection.HEAD_ONLY, 700, b[1], b[0], 300);
        assertTrue(r.isPlaced());

        List<String> gaps = runUntilFrontIn(t, r, b[3], 0.5f);

        assertTrue(gaps.isEmpty(), "never neither occupied nor held while the train was in it: " + gaps);
        stopAndWaitForRelease(r, b[0], b[1]);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "followed throughout");
    }

    /**
     * An Entire Train train whose detector drops out under it in C, as on
     * dirty track: C is held through the drop-out, and the train is neither
     * lost nor reported stalled.
     */
    @Test
    public void testDropOutUnderEntireTrainIsHeld() {
        VirtualTrain t = train(Detection.entireTrain(), 300);
        TrainRecord r = recordFor(t, TrainRecord.Detection.ENTIRE_TRAIN, 300, b[1], b[0], 350);
        SimulationTestUtil.layout().getFaults().dropOut(b[2], b[1], 50, 450);

        List<String> gaps = runUntilFrontIn(t, r, b[3], 0.5f);

        assertTrue(gaps.isEmpty(), "never neither occupied nor held while the train was in it: " + gaps);
        assertTrue(r.isPlaced(), "still followed");
        assertTrue(r.getConfidence() != Confidence.LOST && r.getConfidence() != Confidence.STALLED,
                "not lost or stalled: " + r.getConfidence());
        stopAndWaitForRelease(r, b[1], b[2]);
    }

    /**
     * With the option off, nothing is held: the same Head Only run leaves
     * Blocks the coaches are in showing empty and held for nobody.
     */
    @Test
    public void testNothingHeldWhenNotChosen() {
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainHolds.class).setEnabled(false));
        VirtualTrain t = train(Detection.headOnly(), 700);
        TrainRecord r = recordFor(t, TrainRecord.Detection.HEAD_ONLY, 700, b[1], b[0], 300);

        List<String> gaps = runUntilFrontIn(t, r, b[3], 0.5f);

        assertTrue(!gaps.isEmpty(), "the coaches' Blocks show empty and are not held");
        for (Block block : b) {
            assertTrue(TrainHolds.mayStillHold(block).isEmpty(), block.getDisplayName() + " held for nobody");
        }
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0f);
    }

    /**
     * Drive the train and watch, until its front is in a Block: each time the
     * truth puts the train in a Block that is neither occupied nor held for
     * it for longer than {@link #MOST_GAP_NANOS}, note it.
     */
    private List<String> runUntilFrontIn(VirtualTrain t, TrainRecord r, Block last, float speed) {
        List<String> gaps = new ArrayList<>();
        Map<Block, Long> since = new HashMap<>();
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(speed);
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (true) {
            SimulationTruth.TrainTruth truth = SimulationTestUtil.truth(t);
            long now = System.nanoTime();
            for (Block block : b) {
                boolean trainThere = truth.getBlocks().contains(block);
                boolean covered = block.getState() == Block.OCCUPIED || TrainHolds.mayStillHold(block).contains(r);
                if (trainThere && !covered) {
                    Long start = since.putIfAbsent(block, now);
                    if (start != null && now - start > MOST_GAP_NANOS) {
                        String gap = block.getDisplayName() + " at " + truth.getFrontPositionMm() + " mm into "
                                + truth.getFrontBlock().getDisplayName();
                        if (!gaps.contains(gap)) {
                            gaps.add(gap);
                        }
                    }
                } else {
                    since.remove(block);
                }
            }
            if (truth.getFrontBlock() == last) {
                return gaps;
            }
            assertTrue(now < deadline, "the train reached " + last.getDisplayName() + " in time");
            JUnitUtil.waitFor(20);
        }
    }

    /** Stop the train, and wait for the Blocks it has left behind to be let go. */
    private void stopAndWaitForRelease(TrainRecord r, Block... behind) {
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0f);
        SimulationTestUtil.waitForTruth(truth -> truth.getTrains().get(0).getSpeedMmPerSecond() == 0,
                "the train has stopped");
        for (Block block : behind) {
            if (!SimulationTestUtil.truth().getTrains().get(0).getBlocks().contains(block)) {
                JUnitUtil.waitFor(() -> !TrainHolds.mayStillHold(block).contains(r),
                        block.getDisplayName() + " let go once the train has left it");
            }
        }
    }

    private VirtualTrain train(Detection detection, double lengthMm) {
        return VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(ADDRESS)).length(LOCO_LENGTH)
                        .fullSpeed(FULL_SPEED).build())
                .length(lengthMm)
                .detection(detection)
                .build();
    }

    /**
     * Place the simulated train, and a record for it where the truth puts it,
     * with a roster entry whose speed profile matches the simulated loco.
     */
    private TrainRecord recordFor(VirtualTrain t, TrainRecord.Detection detection, double lengthMm,
            Block front, Block from, double frontMm) {
        SimulationTestUtil.place(t, front, from, frontMm);
        List<Block> where = new ArrayList<>(SimulationTestUtil.truth(t).getBlocks());
        RosterEntry entry = new RosterEntry();
        entry.setId("Loco " + ADDRESS);
        entry.setDccAddress(Integer.toString(ADDRESS));
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, (float) FULL_SPEED, (float) FULL_SPEED);
        profile.setSpeed(500, (float) FULL_SPEED / 2, (float) FULL_SPEED / 2);
        entry.setSpeedProfile(profile);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord made = manager.newRecord("T");
            made.setRosterEntries(List.of(entry));
            made.setDetection(detection);
            made.setLength(TrainRecord.LengthSource.ENTERED, lengthMm);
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
