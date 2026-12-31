package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.Reason;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Train tracking of two simulated trains that pass on two lines, each joined
 * to a double slip at both ends: the slip's turnouts say which of them went
 * into it. The tests assert the order of events, never how long anything took.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TrainRecordWatcherSlipsSimulatedTest {

    private SimulationTestLayout layout;
    private TrainRecordManager manager;

    /**
     * A train stands on each line, and nothing says which way either goes or
     * whether it moves. Each slip then shows occupied in turn: its turnouts
     * say which train is in it, and the other is left as it was.
     */
    @Test
    public void testSlipSaysWhichTrainEntered() throws IOException {
        TrainRecord up = record("Up train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.TANK), "Up");
        TrainRecord down = record("Down train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL),
                "Down");
        occupy("Up");
        occupy("Down");
        set("SlipEast", Turnout.CLOSED); // for Up
        set("SlipWestB", Turnout.THROWN); // for Down
        afterThePointsMoved();
        occupy("SlipEast");
        occupy("SlipWest");
        assertEquals(Set.of(layout.block("Up"), layout.block("SlipEast")), where(up));
        assertEquals(Set.of(layout.block("Down"), layout.block("SlipWest")), where(down));
        assertEquals(Confidence.CONFIRMED, up.getConfidence());
        assertEquals(Confidence.CONFIRMED, down.getConfidence());
    }

    /**
     * Both slips show occupied while their points may still be moving, so
     * either train may be in either; then each leaves its line, and its rear
     * goes over the points as they lie by then.
     */
    @Test
    public void testRearOverThePointsSaysWhichSlip() throws IOException {
        TrainRecord up = record("Up train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.TANK), "Up");
        TrainRecord down = record("Down train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL),
                "Down");
        occupy("Up");
        occupy("Down");
        set("SlipEast", Turnout.THROWN);
        set("SlipWestB", Turnout.CLOSED);
        set("SlipEast", Turnout.CLOSED); // for Up
        set("SlipWestB", Turnout.THROWN); // for Down
        occupy("SlipEast");
        occupy("SlipWest");
        afterThePointsMoved();
        clear("Up");
        JUnitUtil.waitFor(() -> where(up).equals(Set.of(layout.block("SlipEast"))), "Up train in SlipEast");
        clear("Down");
        JUnitUtil.waitFor(() -> where(down).equals(Set.of(layout.block("SlipWest"))), "Down train in SlipWest");
        assertEquals(Confidence.CONFIRMED, up.getConfidence());
        assertEquals(Confidence.CONFIRMED, down.getConfidence());
    }

    /**
     * A record was left in a slip's Block, where its train no longer is. One
     * train stands on a line below the slip while another comes over it onto
     * the other line, and then goes over it itself: each keeps its own record,
     * and the one left over stays where it was.
     */
    @Test
    public void testRecordLeftInASlipIsNotTakenForTrainsPassingOverIt() throws IOException {
        occupy("Down");
        occupy("East1");
        TrainRecord down = record("Down train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL),
                "Down");
        TrainRecord up = record("Up train", SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.TANK),
                "East1");
        TrainRecord leftOver = manager.newRecord("Left over");
        ThreadingUtil.runOnLayout(() -> leftOver.place(blocks("SlipEast"), false, Reason.Rule.RESTORED));
        assertEquals(Confidence.ESTIMATED, leftOver.getConfidence());
        for (int part = 0; part < 3; part++) { // longer than one waitFor allows
            long until = System.nanoTime() + (long) ((TrainRecordWatcher.LONG_UNSEEN_SECONDS + 0.5) / 3 * 1e9);
            JUnitUtil.waitFor(() -> System.nanoTime() - until > 0, "unseen for long enough");
        }

        occupy("SlipEast"); // set for East1 and Up
        occupy("Up");
        clear("East1");
        clear("SlipEast");
        JUnitUtil.waitFor(() -> where(up).equals(Set.of(layout.block("Up"))), "over the slip, and not left in it");
        assertEquals(Set.of(layout.block("Down")), where(down));

        set("SlipEast", Turnout.THROWN); // for Down
        set("SlipEastB", Turnout.THROWN); // for East2
        afterThePointsMoved();
        occupy("SlipEast");
        occupy("East2");
        clear("Down");
        clear("SlipEast");
        JUnitUtil.waitFor(() -> where(down).equals(Set.of(layout.block("East2"))), "over the slip too");
        assertEquals(Set.of(layout.block("Up")), where(up));
        assertEquals(Set.of(layout.block("SlipEast")), where(leftOver), "for its operator to put right");
        assertEquals(Confidence.CONFIRMED, up.getConfidence());
        assertEquals(Confidence.CONFIRMED, down.getConfidence());
        assertEquals(Confidence.ESTIMATED, leftOver.getConfidence());
    }

    /** Wait until a train the points have just moved away from can no longer be first seen past them. */
    private static void afterThePointsMoved() {
        long until = System.nanoTime() + (long) ((TrainRecordWatcher.GONE_BEFORE_POINTS_SECONDS + 0.1) * 1e9);
        JUnitUtil.waitFor(() -> System.nanoTime() - until > 0, "points moved long enough ago");
    }

    private void clear(String block) {
        JUnitUtil.setBeanStateAndWait(Objects.requireNonNull(layout.block(block).getSensor()), Sensor.INACTIVE);
    }

    private void occupy(String block) {
        JUnitUtil.setBeanStateAndWait(Objects.requireNonNull(layout.block(block).getSensor()), Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> layout.block(block).getState() == Block.OCCUPIED, block + " occupied");
    }

    private static Set<Block> where(TrainRecord r) {
        return new HashSet<>(ThreadingUtil.runOnGUIwithReturn(r::getBlocks));
    }

    /**
     * Two trains put down on the two lines, and driven off opposite ways at
     * once: nothing has yet shown which way either goes.
     */
    @Test
    public void testTrainsPutDownOnTheLinesLeaveOppositeWays() throws IOException {
        VirtualTrain eastbound = train("Eastbound", SimulationTestLayouts.Loco.TANK);
        VirtualTrain westbound = train("Westbound", SimulationTestLayouts.Loco.DIESEL);
        // from the slip behind each, as it stands clear of both slips
        set("SlipWestB", Turnout.CLOSED);
        set("SlipEast", Turnout.THROWN);
        SimulationTestUtil.place(eastbound, layout.block("Up"), layout.block("SlipWest"), 700);
        SimulationTestUtil.place(westbound, layout.block("Down"), layout.block("SlipEast"), 700);
        TrainRecord east = record(eastbound, SimulationTestLayouts.Loco.TANK, "Up");
        TrainRecord west = record(westbound, SimulationTestLayouts.Loco.DIESEL, "Down");

        set("SlipEast", Turnout.CLOSED);
        set("SlipEastB", Turnout.THROWN);
        set("SlipWestB", Turnout.THROWN);
        set("SlipWest", Turnout.CLOSED);
        // both leave at once, so that each slip shows occupied with both trains next to it
        DccThrottle one = drive(SimulationTestLayouts.Loco.TANK);
        DccThrottle other = drive(SimulationTestLayouts.Loco.DIESEL);
        waitForRecord(east, "SlipEast");
        waitForRecord(west, "SlipWest");
        waitForRecord(east, "East2");
        waitForRecord(west, "West1");
        one.setSpeedSetting(0f);
        other.setSpeedSetting(0f);
        assertEquals(Confidence.CONFIRMED, east.getConfidence());
        assertEquals(Confidence.CONFIRMED, west.getConfidence());
    }

    /**
     * A train is followed through a slip whose turnouts nobody has moved, with
     * no feedback, so that JMRI doesn't know how they lie.
     */
    @Test
    public void testThroughSlipsNotYetMoved() throws IOException {
        VirtualTrain t = train("Eastbound", SimulationTestLayouts.Loco.TANK);
        SimulationTestUtil.place(t, layout.block("West1"), null, 500);
        TrainRecord r = record(t, SimulationTestLayouts.Loco.TANK, "West1");
        // the simulated track keeps to how they lay; only JMRI is made not to know
        for (Block b : List.of(layout.block("SlipWest"), layout.block("Up"), layout.block("SlipEast"))) {
            occupiedOverUnknown(r, b);
        }
    }

    private void occupiedOverUnknown(TrainRecord r, Block b) {
        layout.getTurnouts().values().forEach(x -> ThreadingUtil.runOnLayout(
                () -> ((AbstractTurnout) x).newKnownState(Turnout.UNKNOWN)));
        assertTrue(layout.block("SlipWest").isJoinedBySetPath(layout.block("West2")), "nothing known against either");
        JUnitUtil.setBeanStateAndWait(Objects.requireNonNull(b.getSensor()), Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getBlocks).get(0) == b, "followed into "
                + b.getDisplayName());
        Reason reason = ThreadingUtil.runOnGUIwithReturn(() -> r.getReason(b));
        assertEquals(Reason.Rule.ENTERED, reason == null ? null : reason.getRule());
    }

    private void set(String turnout, int state) {
        layout.turnout(turnout).setCommandedState(state);
    }

    private List<Block> blocks(String... names) {
        return Stream.of(names).map(layout::block).collect(Collectors.toList());
    }

    private void waitForRecord(TrainRecord r, String block) {
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(layout.block(block)),
                r.getName() + " recorded in " + block);
    }

    private static VirtualTrain train(String name, SimulationTestLayouts.Loco loco) throws IOException {
        RosterEntry entry = SimulationTestLayouts.rosterEntry(loco);
        return VirtualTrain.builder(name).loco(SimulatedLoco.builder(entry).length(120).build()).length(300).build();
    }

    private TrainRecord record(VirtualTrain t, SimulationTestLayouts.Loco loco, String where) {
        return record(t.getName(), Roster.getDefault().getEntryForId(loco.getId()), where);
    }

    private TrainRecord record(String name, RosterEntry entry, String where) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord(name);
            r.insertFirstRosterEntry(entry);
            r.place(blocks(where), false, Reason.Rule.PLACED_BY_OPERATOR);
            return r;
        });
    }

    private static DccThrottle drive(SimulationTestLayouts.Loco loco) {
        DccThrottle t = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        t.setIsForward(true);
        t.setSpeedSetting(0.6f);
        return t;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
        layout = SimulationTestLayouts.linesBetweenSlips();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        layout.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
