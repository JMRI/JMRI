package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Section;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrit.dispatcher.DeadlockCheck.Option;
import jmri.jmrit.dispatcher.DeadlockCheck.Position;
import jmri.jmrit.dispatcher.DeadlockCheck.Route;
import jmri.jmrit.dispatcher.DrivenTrains.Driven;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link DrivenTrains} and for the way out Prevent Deadlock leaves
 * the trains it finds ({@link DeadlockAvoidance#shutIn}).
 * <p>
 * Track A, B, C, D in a line, each a Block and a Section, and E joined to C as
 * well as D by a turnout in C.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DrivenTrainsTest {

    private final Map<String, Block> blocks = new LinkedHashMap<>();
    private final Map<String, Section> sections = new HashMap<>();

    private Block b(String name) {
        return blocks.get(name);
    }

    private static Route route(String name, List<Section> steps) {
        List<List<Option>> list = new ArrayList<>();
        steps.forEach(x -> list.add(List.of(new Option(x, Section.FORWARD, true))));
        return new Route(name, list, false, 0);
    }

    private Route route(String name, String steps) {
        List<Section> list = new ArrayList<>();
        for (String x : steps.split(" ")) {
            list.add(sections.get(x));
        }
        return route(name, list);
    }

    private Position at(int step, String section) {
        return new Position(step, List.of(sections.get(section)));
    }

    @Test
    public void testWaysOut() {
        // no Block has a length: each one next to the train is taken to have room
        assertEquals(Set.of(Set.of(b("A")), Set.of(b("C"))), waysOut(null, "B"));
        assertEquals(Set.of(Set.of(b("A")), Set.of(b("D")), Set.of(b("E"))), waysOut(null, "B", "C"));
        assertEquals(Set.of(Set.of(b("B"))), waysOut(null, "D", "C"), "not to E: the turnout can't be set both ways");
        assertEquals(Set.of(), waysOut(null));
    }

    @Test
    public void testAWayOutHasRoomForTheTrain() {
        blocks.values().forEach(x -> x.setLength(500));
        assertEquals(Set.of(Set.of(b("C"), b("D")), Set.of(b("C"), b("E"))), waysOut(800.0, "B"),
                "A is a dead end too short for it, and so is C alone");
        assertEquals(Set.of(Set.of(b("A")), Set.of(b("C"))), waysOut(500.0, "B"));
        assertEquals(Set.of(Set.of(b("A")), Set.of(b("C"))), waysOut(null, "B"), "as long as the Block it is in");
        assertEquals(Set.of(), waysOut(2000.0, "B"), "no way is long enough");
    }

    private Set<Set<Block>> waysOut(Double length, String... in) {
        List<Block> list = new ArrayList<>();
        for (String x : in) {
            list.add(b(x));
        }
        return new HashSet<>(DrivenTrains.waysOut(list, length));
    }

    /*
     * As on a real layout, in simulation: One comes to D and wants B. The
     * train in B has C still, but there isn't room there to get clear of B.
     */
    @Test
    public void testAShortBlockWithATrainBeyondItIsNoWayOut() {
        Driven d = manual(Set.of(b("A")), Set.of(b("C"), b("D")));
        Route one = route("One", "D C B");
        Route other = route("Other", "E A B");
        Map<Route, Position> before = new LinkedHashMap<>();
        before.put(one, at(0, "D"));
        before.put(other, at(0, "E"));
        Map<Route, Position> after = new LinkedHashMap<>(before);
        after.put(other, at(1, "A"));
        assertSame(d, shutIn(d, before, after), "C is free, but One stands beyond it");

        // where no way has room for it, or its length isn't known well enough, a Block to go into still counts
        Driven noRoom = manual();
        assertNull(shutIn(noRoom, before, after), "C is left");
        Map<Route, Position> both = new LinkedHashMap<>(after);
        both.put(one, at(1, "C"));
        assertSame(noRoom, shutIn(noRoom, after, both), "and now it isn't");
    }

    @Test
    public void testOnlyTrainsBeingDriven() {
        long now = System.nanoTime();
        TrainRecord parked = record("Parked", "A");
        TrainRecord own = record("Dispatcher's", "D");
        command(own, 0.5f, now);
        TrainRecord driven = record("Driven", "B");
        TrainRecordManager manager = mock(TrainRecordManager.class);
        when(manager.getRecords()).thenReturn(List.of(parked, own, driven));
        InstanceManager.setDefault(TrainRecordManager.class, manager);
        assertEquals(List.of(), names(now, own), "none has been driven");

        command(driven, 0.0f, now);
        assertEquals(List.of("Driven"), names(now, own));
        assertEquals(List.of(), names(now + DrivenTrains.PARKED_MS * 1000000, own), "stopped so long ago that it is parked");
        command(driven, 0.3f, now);
        assertEquals(List.of("Driven"), names(now + DrivenTrains.PARKED_MS * 1000000, own), "told to move, and not to stop");
    }

    private static void command(TrainRecord r, float speed, long nanos) {
        DccLocoAddress a = new DccLocoAddress(3, false);
        when(r.getLastCommand())
                .thenReturn(new TrainRecord.SpeedCommand(a, speed, true, false, nanos, java.time.Instant.now()));
    }

    private TrainRecord record(String name, String block) {
        TrainRecord r = mock(TrainRecord.class);
        when(r.getName()).thenReturn(name);
        when(r.isPlaced()).thenReturn(true);
        when(r.getBlocks()).thenReturn(List.of(b(block)));
        return r;
    }

    private static List<String> names(long now, TrainRecord own) {
        List<String> list = new ArrayList<>();
        DrivenTrains.now(List.of(own), now).forEach(d -> list.add(d.getName()));
        return list;
    }

    @SafeVarargs
    private final Driven manual(Set<Block>... waysOut) {
        return new Driven("Manual", List.of(b("B")), List.of(waysOut), List.of(Set.of(b("A")), Set.of(b("C"))));
    }

    private static Driven shutIn(Driven d, Map<Route, Position> before, Map<Route, Position> after) {
        return DeadlockAvoidance.shutIn(List.of(d), d.getBlocks(), before, after);
    }

    @Test
    public void testLeftAWayOut() {
        Driven d = manual(Set.of(b("A")), Set.of(b("C")));
        Route one = route("One", "D C B");
        Route other = route("Other", "A B");
        Map<Route, Position> before = new LinkedHashMap<>();
        before.put(one, at(0, "D"));
        before.put(other, at(0, "A"));
        Map<Route, Position> after = new LinkedHashMap<>(before);
        after.put(one, at(1, "C"));
        assertSame(d, shutIn(d, before, after), "one at each end of it, both waiting for it");
        assertNull(shutIn(d, after, after), "it had none before either: nothing to keep");
        assertNull(shutIn(d, before, before), "C is free");

        // one that stands at one end but has another way to go makes way in time
        Route goesOn = route("Other", "A D");
        Map<Route, Position> before2 = new LinkedHashMap<>();
        before2.put(one, at(0, "D"));
        before2.put(goesOn, at(0, "A"));
        Map<Route, Position> after2 = new LinkedHashMap<>(before2);
        after2.put(one, at(1, "C"));
        assertNull(shutIn(d, before2, after2), "Other goes on to D, and A is free again");
    }

    @Test
    public void testAWayOutThatIsOccupiedByOtherStockIsNone() {
        Driven d = manual(Set.of(b("A")), Set.of(b("C")));
        Route one = route("One", "D C B");
        Map<Route, Position> before = new LinkedHashMap<>();
        before.put(one, at(0, "D"));
        Map<Route, Position> after = new LinkedHashMap<>();
        after.put(one, at(1, "C"));
        assertSame(d, DeadlockAvoidance.shutIn(List.of(d), Set.of(b("B"), b("A")), before, after));
        assertNull(DeadlockAvoidance.shutIn(List.of(d), Set.of(b("B")), before, after), "A is free");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        for (String n : List.of("A", "B", "C", "D", "E")) {
            Block block = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + n);
            blocks.put(n, block);
            Section s = mock(Section.class);
            when(s.getDisplayName()).thenReturn(n);
            when(s.getBlockList()).thenReturn(List.of(block));
            sections.put(n, s);
        }
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        join("A", "B", null);
        join("B", "C", null);
        join("C", "D", new BeanSetting(t, Turnout.CLOSED));
        join("C", "E", new BeanSetting(t, Turnout.THROWN));
    }

    private void join(String one, String other, BeanSetting setting) {
        Path there = new Path(b(other), Path.NONE, Path.NONE);
        if (setting != null) {
            there.addSetting(setting);
        }
        b(one).addPath(there);
        b(other).addPath(new Path(b(one), Path.NONE, Path.NONE));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
