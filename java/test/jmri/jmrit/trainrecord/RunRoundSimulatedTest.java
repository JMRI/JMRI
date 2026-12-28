package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.End;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.UserPreferencesManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A simulated loco is uncoupled from its train in the platform, runs round it
 * by the loop road, couples at the other end and takes it back the way it
 * came. The train records are told only that it was uncoupled and joined.
 * At each stand they are where the trains really are.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless // the layout is drawn on a panel
public class RunRoundSimulatedTest {

    private static final int ADDRESS = 3;
    private static final double LOCO = 150.0;
    private static final double LENGTH = 700.0;

    private SimulationTestLayout layout;
    private DccThrottle throttle;
    private VirtualTrain train;
    private TrainRecord record;

    /**
     * @param seen  what detection sees of the train: ENTIRE_TRAIN or HEAD_ONLY
     * @param known true if the record is told the train's length
     */
    @ParameterizedTest
    @CsvSource({"ENTIRE_TRAIN, true", "ENTIRE_TRAIN, false", "HEAD_ONLY, true", "HEAD_ONLY, false"})
    public void testRunRound(TrainRecord.Detection seen, boolean known) {
        Block main = layout.block("Main");
        Block west = layout.block("West");
        Block line4 = layout.block("Line4");
        train = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(ADDRESS)).length(LOCO).fullSpeed(500).build())
                .length(LENGTH).detection(seen == TrainRecord.Detection.HEAD_ONLY ? Detection.headOnly()
                        : Detection.entireTrain()).build();
        SimulationTestUtil.place(train, main, west, 1100);
        throttle = SimulationTestUtil.throttle(ADDRESS);
        RosterEntry entry = new RosterEntry();
        entry.setId("Loco " + ADDRESS);
        entry.setDccAddress(Integer.toString(ADDRESS));
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        record = manager.newRecord("T");
        TrainRecord rake = Objects.requireNonNull(ThreadingUtil.runOnGUIwithReturn(() -> {
            record.setRosterEntries(List.of(entry));
            record.setDetection(seen);
            record.setLength(TrainRecord.LengthSource.ENTERED, known ? LENGTH : null);
            record.place(List.of(main), true);
            return TrainCorrections.uncoupled(record, "Rake", End.REAR, known ? LENGTH - LOCO : null);
        }));
        VirtualTrain stock = SimulationTestUtil.layout().uncouple(train, LOCO);

        drive(true, layout.block("Line1"));
        points(Turnout.THROWN);
        drive(false, line4);
        points(Turnout.CLOSED);
        assertTrue(TrainHolds.mayStillHold(main).contains(rake), "Main held for the stock, though it may show empty");

        SimulationTestUtil.layout().coupleWhenTouching(train, stock);
        run(true);
        SimulationTestUtil.waitForTruth(t -> t.getTrain(stock) == null, "coupled");
        throttle.setSpeedSetting(0f);
        ThreadingUtil.runOnGUI(() -> TrainCorrections.joined(record, rake, End.FRONT));
        assertTrue(record.getBlocks().contains(main), "joined in Main: " + record.getBlocks());

        drive(false, layout.block("Line3"));
        assertTrue(manager.getRecords().size() == 1, "one train");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "no collision");
    }

    /** Drive until the whole train is in one Block, stop, and see that its record is there too. */
    private void drive(boolean forward, Block to) {
        run(forward);
        SimulationTestUtil.waitForTruth(t -> t.getTrain(train).getBlocks().contains(to), "gets to " + to.getDisplayName());
        try {
            SimulationTestUtil.waitForTruth(t -> t.getTrain(train).getBlocks().equals(List.of(to)),
                    "all in " + to.getDisplayName());
        } finally {
            throttle.setSpeedSetting(0f);
        }
        JUnitUtil.waitFor(() -> record.getBlocks().equals(List.of(to)),
                () -> record.getBlocks() + " but it is in " + to.getDisplayName());
        assertEquals(Confidence.CONFIRMED, record.getConfidence(), "followed to " + to.getDisplayName());
    }

    private void run(boolean forward) {
        throttle.setIsForward(forward);
        throttle.setSpeedSetting(0.6f);
    }

    private void points(int state) {
        ThreadingUtil.runOnLayout(() -> {
            layout.turnout("West").setCommandedState(state);
            layout.turnout("East").setCommandedState(state);
        });
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
        layout = SimulationTestLayouts.loopWithPassingLoop();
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
        layout.dispose();
        layout = null;
        throttle = null;
        train = null;
        record = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
