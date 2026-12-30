package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.End;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A simulated loco leaves stock detection doesn't see standing behind it: with
 * Hold Blocks a Train May Still Be In on, the Blocks the stock may be in stay
 * held for it, though they show empty, and those the loco has gone through
 * beyond them are let go.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class StandingStockSimulatedTest {

    private static final int ADDRESS = 3;

    private Block[] b;

    @Test
    public void testStockLeftStandingIsHeld() {
        VirtualTrain loco = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(ADDRESS)).length(200).fullSpeed(250).build())
                .length(200).detection(Detection.entireTrain()).build();
        SimulationTestUtil.place(loco, b[1], b[0], 300);
        RosterEntry entry = new RosterEntry();
        entry.setId("Loco " + ADDRESS);
        entry.setDccAddress(Integer.toString(ADDRESS));
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = manager.newRecord("T");
        TrainRecord rake = Objects.requireNonNull(ThreadingUtil.runOnGUIwithReturn(() -> {
            r.setRosterEntries(List.of(entry));
            r.setDetection(TrainRecord.Detection.HEAD_ONLY);
            r.setLength(TrainRecord.LengthSource.ENTERED, 700.0);
            r.place(List.of(b[1], b[0]), true);
            return TrainCorrections.uncoupled(r, "Rake", End.REAR, null);
        }));

        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0.5f);
        SimulationTestUtil.waitForFrontIn(loco, b[3]);
        SimulationTestUtil.waitForTruth(t -> t.getTrains().get(0).getBlocks().equals(List.of(b[3])),
                "the loco is clear of C");
        SimulationTestUtil.throttle(ADDRESS).setSpeedSetting(0f);

        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b[3])), "the loco followed to D");
        JUnitUtil.waitFor(() -> TrainHolds.mayStillHold(b[2]).isEmpty(), "C let go: nothing is in it");
        for (Block block : List.of(b[0], b[1])) {
            assertEquals(Block.UNOCCUPIED, block.getState(), block.getDisplayName() + " shows empty");
            assertTrue(TrainHolds.mayStillHold(block).contains(rake), block.getDisplayName() + " held for the stock");
        }
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "followed throughout");

        // as long as it stands: holds are worked out again at least every TrainHolds.UPDATE_MS
        JUnitUtil.waitFor(3 * TrainHolds.UPDATE_MS);
        for (Block block : List.of(b[0], b[1])) {
            assertTrue(InstanceManager.getDefault(BlockHolders.class).getHoldings(block).stream()
                    .anyMatch(h -> h.getHolder() == rake && h.getKind() == BlockHolders.Kind.TRAIN_MAY_BE_IN),
                    block.getDisplayName() + " still held, as what keeps off held track sees it");
        }
        ThreadingUtil.runOnLayout(() -> manager.remove(rake));
        JUnitUtil.waitFor(() -> TrainHolds.mayStillHold(b[0]).isEmpty() && TrainHolds.mayStillHold(b[1]).isEmpty(),
                "let go once the stock is taken away");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        SimulationTestUtil.setUpSimulatedProfile();
        b = SimulationTestUtil.line(500, "A", "B", "C", "D", "E");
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
