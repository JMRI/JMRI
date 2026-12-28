package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationLayoutBuilder;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Train tracking, and the values Blocks pass on, over each kind of junction: a
 * simulated train goes over it each way, and trains near it that can't have come
 * over it aren't taken to have. The tests assert the order of events, never how
 * long anything took.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TrainRecordWatcherJunctionsSimulatedTest {

    private SimulationTestLayout layout;
    private TrainRecordManager manager;

    // Give a junction a Block beyond each of its connections, named after it, and a Block beyond that.
    private static void legs(SimulationLayoutBuilder b, LayoutTrack junction, HitPointType... at) {
        for (int i = 0; i < at.length; i++) {
            String name = String.valueOf((char) ('A' + i));
            b.block(name, 300);
            b.block("Far" + name, 700);
            PositionablePoint p = b.anchor(300 + 40 * i, 200 + 30 * i);
            if (i % 2 == 0) { // drawn towards the junction, and away from it
                b.track(p, HitPointType.POS_POINT, junction, at[i], name);
            } else {
                b.track(junction, at[i], p, HitPointType.POS_POINT, name);
            }
            b.track(p, HitPointType.POS_POINT, b.endBumper(400 + 40 * i, 220 + 30 * i), HitPointType.POS_POINT,
                    "Far" + name);
        }
    }

    private void build(String junction) {
        SimulationLayoutBuilder b = new SimulationLayoutBuilder(junction);
        b.block("X", "turntable".equals(junction) ? 1200 : 300); // a bridge a train can stop on
        switch (junction) {
            case "turnout":
                legs(b, b.turnout("One", "X", true, 100, 100, 0), HitPointType.TURNOUT_A, HitPointType.TURNOUT_B,
                        HitPointType.TURNOUT_C);
                break;
            case "crossover":
                b.block("Y", 300);
                legs(b, b.crossover("One", "X", "Y", 100, 100), HitPointType.TURNOUT_A, HitPointType.TURNOUT_B,
                        HitPointType.TURNOUT_C, HitPointType.TURNOUT_D);
                break;
            case "crossover in one Block":
                legs(b, b.crossover("One", "X", "X", 100, 100), HitPointType.TURNOUT_A, HitPointType.TURNOUT_B,
                        HitPointType.TURNOUT_C, HitPointType.TURNOUT_D);
                break;
            case "slip":
                legs(b, b.doubleSlip("One", "X", 100, 100), HitPointType.SLIP_A, HitPointType.SLIP_B,
                        HitPointType.SLIP_C, HitPointType.SLIP_D);
                break;
            case "crossing in one Block":
                legs(b, b.levelCrossing("One", "X", "X", 100, 100), HitPointType.LEVEL_XING_A,
                        HitPointType.LEVEL_XING_B, HitPointType.LEVEL_XING_C, HitPointType.LEVEL_XING_D);
                break;
            default:
                legs(b, b.turntable("One", "X", 100, 100, 0.0, 180.0, 90.0), HitPointType.TURNTABLE_RAY_0,
                        HitPointType.TURNTABLE_RAY_1, HitPointType.TURNTABLE_RAY_2);
                break;
        }
        layout = b.build();
    }

    // One train goes over the junction, from the end of one leg to the end of another.
    @ParameterizedTest(name = "{0} from {1} to {2}")
    @CsvSource({"turnout,A,B,One=C", "turnout,C,A,One=T", "crossover,A,C,One=T", "crossover,D,C,One=C",
        "crossover in one Block,C,A,One=T", "slip,A,D,One=C OneB=T", "crossing in one Block,D,B,",
        "turntable,B,A,One0=T"})
    public void testOver(String junction, String from, String to, String set) throws IOException {
        build(junction);
        if (set != null) {
            for (String s : set.split(" ")) {
                turnout(s.split("=")[0], s.endsWith("C") ? Turnout.CLOSED : Turnout.THROWN);
            }
        }
        VirtualTrain t = train("Train", SimulationTestLayouts.Loco.TANK);
        SimulationTestUtil.place(t, layout.block("Far" + from), null, 600);
        TrainRecord r = record("Train", SimulationTestLayouts.Loco.TANK, "Far" + from);
        value("Far" + from, "Train");
        DccThrottle throttle = drive(SimulationTestLayouts.Loco.TANK, true);
        for (String block : new String[]{from, "X", to, "Far" + to}) {
            if ("X".equals(block) && "crossover".equals(junction) && from.compareTo("B") > 0) {
                block = "Y";
            }
            waitForRecord(r, block);
            assertEquals("Train", layout.block(block).getValue(), "passed on to " + block);
        }
        throttle.setSpeedSetting(0f);
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    // A train runs onto a turntable, is turned, and runs off by another track.
    @Test
    public void testTurnedOnATurntable() throws IOException {
        build("turntable");
        VirtualTrain t = train("Train", SimulationTestLayouts.Loco.TANK);
        SimulationTestUtil.place(t, layout.block("A"), layout.block("FarA"), 200);
        TrainRecord r = record("Train", SimulationTestLayouts.Loco.TANK, "A");
        value("A", "Train");
        DccThrottle throttle = drive(SimulationTestLayouts.Loco.TANK, true);
        waitForRecord(r, "X");
        JUnitUtil.waitFor(() -> where(r).equals(Set.of(layout.block("X"))), "all on the bridge");
        throttle.setSpeedSetting(0f);
        SimulationTestUtil.waitForTruth(truth -> Objects.requireNonNull(truth.getTrain(t)).getSpeedMmPerSecond() == 0,
                "stopped on the bridge");
        assertTrue(layout.block("X").isJoinedBySetPath(layout.block("A")));
        assertTrue(layout.block("X").isJoinedBySetPath(layout.block("B")), "the bridge's other end");
        assertFalse(layout.block("X").isJoinedBySetPath(layout.block("C")));
        turnout("One0", Turnout.CLOSED);
        assertTrue(layout.block("X").isJoinedBySetPath(layout.block("A")), "turning: nothing says where it is");
        assertTrue(layout.block("X").isJoinedBySetPath(layout.block("C")), "turning: nothing says where it is");
        turnout("One2", Turnout.THROWN);
        assertFalse(layout.block("X").isJoinedBySetPath(layout.block("A")), "turned away");
        assertFalse(layout.block("A").isJoinedBySetPath(layout.block("X")), "turned away");
        assertTrue(layout.block("X").isJoinedBySetPath(layout.block("C")));
        throttle = drive(SimulationTestLayouts.Loco.TANK, false);
        waitForRecord(r, "C");
        assertEquals("Train", layout.block("C").getValue());
        JUnitUtil.waitFor(() -> !where(r).contains(layout.block("X")), "off the bridge");
        throttle.setSpeedSetting(0f);
        assertEquals(Set.of(layout.block("C")), where(r));
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    // A track the bridge isn't lined up with shows occupied: the train on the bridge can't have gone there.
    @Test
    public void testTrainOnABridgeDoesNotLeaveByAnotherTrack() throws IOException {
        build("turntable");
        long until = System.nanoTime() + TurnoutTimes.NO_FEEDBACK_TRAVEL_NANOS;
        JUnitUtil.waitFor(() -> System.nanoTime() - until > 0, "bridge no longer turning");
        occupy("X");
        TrainRecord on = record("On the bridge", SimulationTestLayouts.Loco.TANK, "X");
        value("X", "On the bridge");
        occupy("FarC");
        TrainRecord coming = record("Coming", SimulationTestLayouts.Loco.DIESEL, "FarC");
        value("FarC", "Coming");
        occupy("C");
        assertEquals(Set.of(layout.block("FarC"), layout.block("C")), where(coming));
        assertEquals(Set.of(layout.block("X")), where(on));
        assertEquals("Coming", layout.block("C").getValue());
        assertEquals(Confidence.CONFIRMED, on.getConfidence());
        assertEquals(Confidence.CONFIRMED, coming.getConfidence());
    }

    // Two tracks that don't join, in one Block: while a train is on one of
    // them, another comes towards it on the other. Which one reaches the next
    // Block is known, as the first came in on a track that doesn't go there.
    @ParameterizedTest(name = "{0}")
    @CsvSource({"crossing in one Block,B", "crossover in one Block,D"})
    public void testOnTracksThatDoNotJoin(String junction, String other) throws IOException {
        build(junction);
        occupy("A");
        TrainRecord first = record("First", SimulationTestLayouts.Loco.TANK, "A");
        value("A", "First");
        occupy("X");
        assertEquals("First", layout.block("X").getValue());
        occupy("Far" + other);
        TrainRecord second = record("Second", SimulationTestLayouts.Loco.DIESEL, "Far" + other);
        value("Far" + other, "Second");
        occupy(other);
        assertEquals(Set.of(layout.block("A"), layout.block("X")), where(first));
        assertEquals(Set.of(layout.block("Far" + other), layout.block(other)), where(second));
        assertEquals("Second", layout.block(other).getValue());
        assertEquals(Confidence.CONFIRMED, first.getConfidence());
        assertEquals(Confidence.CONFIRMED, second.getConfidence());
    }

    // A turnout nobody has moved since JMRI started, with no feedback: the only train next to it goes over it.
    @Test
    public void testValuePassedOnOverATurnoutNotKnown() {
        build("turnout");
        occupy("B");
        value("B", "Train");
        AbstractTurnout t = (AbstractTurnout) layout.turnout("One");
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.UNKNOWN));
        occupy("X");
        assertEquals("Train", layout.block("X").getValue(), "in from a leg");
        clear("B");
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.THROWN));
        ThreadingUtil.runOnLayout(() -> t.newKnownState(Turnout.UNKNOWN));
        occupy("C");
        assertEquals("Train", layout.block("C").getValue(), "out to a leg");
    }

    private void turnout(String name, int state) {
        ThreadingUtil.runOnLayout(() -> layout.turnout(name).setCommandedState(state));
    }

    private void value(String block, String value) {
        ThreadingUtil.runOnLayout(() -> layout.block(block).setValue(value));
    }

    private void clear(String block) {
        JUnitUtil.setBeanStateAndWait(Objects.requireNonNull(layout.block(block).getSensor()), Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> layout.block(block).getState() == Block.UNOCCUPIED, block + " empty");
    }

    private void occupy(String block) {
        JUnitUtil.setBeanStateAndWait(Objects.requireNonNull(layout.block(block).getSensor()), Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> layout.block(block).getState() == Block.OCCUPIED, block + " occupied");
    }

    private static Set<Block> where(TrainRecord r) {
        return new HashSet<>(ThreadingUtil.runOnGUIwithReturn(r::getBlocks));
    }

    private void waitForRecord(TrainRecord r, String block) {
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(r::getBlocks).contains(layout.block(block)),
                r.getName() + " recorded in " + block);
    }

    private static VirtualTrain train(String name, SimulationTestLayouts.Loco loco) throws IOException {
        RosterEntry entry = SimulationTestLayouts.rosterEntry(loco);
        return VirtualTrain.builder(name).loco(SimulatedLoco.builder(entry).length(120).build()).length(150).build();
    }

    private TrainRecord record(String name, SimulationTestLayouts.Loco loco, String where) throws IOException {
        RosterEntry entry = SimulationTestLayouts.rosterEntry(loco);
        List<Block> blocks = Stream.of(where).map(layout::block).collect(Collectors.toList());
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord(name);
            r.insertFirstRosterEntry(entry);
            r.place(blocks, false, Reason.Rule.PLACED_BY_OPERATOR);
            return r;
        });
    }

    private static DccThrottle drive(SimulationTestLayouts.Loco loco, boolean forward) {
        DccThrottle t = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        t.setIsForward(forward);
        t.setSpeedSetting(0.8f);
        return t;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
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
