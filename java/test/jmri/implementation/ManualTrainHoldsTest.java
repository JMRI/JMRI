package jmri.implementation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import jmri.*;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.mockito.Mockito;

/**
 * Tests for {@link ManualTrainHolds}.
 * <p>
 * Blocks A - B - C - D in a line, C reached from B through turnout IT1 set
 * closed. A manual train with loco 3 is in B and A, front towards C.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ManualTrainHoldsTest {

    private final DccLocoAddress loco = new DccLocoAddress(3, false);
    private Block a;
    private Block b;
    private Block c;
    private Block d;
    private Turnout t;
    private TrainRecord record;
    private ManualTrainHolds holds;
    private BlockHolders holders;
    private DebugThrottle throttle;

    @Test
    public void testHoldsItsBlockAndTheBlockAhead() {
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds B and C: " + holds.getHeld(record));
        assertNull(holds.getRefusal(record));
        List<BlockHolders.Holding> h = holders.getHoldings(c);
        assertEquals(1, h.size());
        assertSame(record, h.get(0).getHolder());
        assertEquals(BlockHolders.Kind.MANUAL_TRAIN, h.get(0).getKind());
        assertTrue(holders.getHoldings(d).isEmpty(), "only one Block ahead");

        // on the move, the turnout is held for it, until a user unlocks it
        ThreadingUtil.runOnLayout(() -> t.unlockAll());
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        ThreadingUtil.runOnLayout(() -> holds.update());
        assertEquals(Set.of(a, b, c), holds.getHeld(record), "it would run into C none the less");
        nanos = System.nanoTime() - 10_000_000_000L; // told to stop long enough ago to have stopped
        driven(true, 0.0f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "C let go of: " + holds.getHeld(record));
    }

    /**
     * Standing, a train holds only the track it is on; told to move, it takes
     * the Block ahead, and lets go of it again once it has stopped. Where
     * another has that Block it is held back while it stands.
     */
    /**
     * None of the Blocks has a detector, so nothing sees the train. On the
     * move, it holds its own Blocks and the next at the least.
     */
    @Test
    public void testWithNoDetectorsItHoldsItsBlockAndTheBlockAhead() {
        for (Block block : List.of(a, b, c, d)) {
            block.setSensor(null);
        }
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).containsAll(Set.of(a, b, c)),
                "holds B and C: " + holds.getHeld(record));
        assertNull(holds.getRefusal(record));
    }

    /**
     * C has no detector, and another holds D beyond it. The train won't be
     * seen to go into C, so it is stopped in B while D is held: from there
     * it would run through C into D.
     */
    @Test
    public void testStoppedBeforeABlockItIsNotSeenToGoThrough() {
        c.setSensor(null);
        checkStoppedBeforeC();
    }

    /** As above, with C a ghost: only JMRI sets its sensor. */
    @Test
    public void testStoppedBeforeAGhostBlock() {
        c.setIsGhost(true);
        checkStoppedBeforeC();
    }

    /** The Blocks it may have entered come in no set order: C, and D beyond it, are both found either way round. */
    @Test
    public void testPossibleBlocksInAnyOrder() {
        for (List<Block> possible : List.of(List.of(c, d), List.of(d, c))) {
            ManualTrainHolds.Sides sides = new ManualTrainHolds.Sides();
            sides.in.add(b);
            sides.front.add(c);
            ManualTrainHolds.addPossible(possible, sides);
            assertEquals(Set.of(b, c, d), sides.in);
            assertEquals(Set.of(c, d), sides.mayBeInAtFront);
            assertTrue(sides.front.isEmpty(), "nothing is only ahead of it");
        }
    }

    private void checkStoppedBeforeC() {
        c.setLength(250.0f);
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section D");
        s.addBlock(d);
        s.setState(Section.FORWARD);
        nanos = System.nanoTime() - 2_000_000_000L;
        driven(true, 0.1f);
        long moved = nanos + 100_000_000L;
        ThreadingUtil.runOnLayout(() -> {
            record.place(List.of(a), true);
            ((DefaultTrainRecord) record).entered(List.of(), b, true, moved, java.time.Instant.now(), false);
        });
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, true) == 0.0f,
                () -> "stopped: " + limits.getSpeedLimit(loco, true) + " " + holds.getRefusal(record));
        assertTrue(holds.getRefusal(record).startsWith("D is held by"), holds.getRefusal(record));
        assertTrue(Float.isNaN(limits.getSpeedLimit(loco, false)), "it can go back");

        s.setState(Section.FREE);
        JUnitUtil.waitFor(() -> Float.isNaN(limits.getSpeedLimit(loco, true)), "D is let go of: it can go on");
    }

    @Test
    public void testStandingItHoldsOnlyTheTrackItIsOn() {
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "holds A and B: " + holds.getHeld(record));
        assertNull(holds.getRefusal(record));
        nanos = System.nanoTime() - 1_000_000_000L;
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "takes C: " + holds.getHeld(record));
        nanos = System.nanoTime();
        driven(true, 0.0f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "C let go of: " + holds.getHeld(record));

        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == 0.0f, "held back, standing");
        assertTrue(holds.getRefusal(record).contains("C"), holds.getRefusal(record));
    }

    /** Which way it is going: told to stop, the way it was; told to turn back, not known until it has had time to. */
    @Test
    public void testWhichWayItIsGoing() {
        long second = 1_000_000_000L;
        nanos = System.nanoTime();
        assertNull(holds.goingFrontFirst(record, nanos), "not seen to move since it was placed");
        driven(true, 0.5f);
        long moved = nanos + second;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), c, true, moved,
                java.time.Instant.now(), false));
        assertEquals(true, holds.goingFrontFirst(record, moved + second));
        nanos = moved + 2 * second;
        driven(true, 0.0f);
        assertEquals(true, holds.goingFrontFirst(record, nanos + second / 2), "as it was, still running on");
        driven(false, 0.5f);
        assertNull(holds.goingFrontFirst(record, nanos + second / 2), "it may be going either way");
        assertEquals(false, holds.goingFrontFirst(record, nanos + 2 * second), "turned back");
    }

    /** A train JMRI doesn't hear the speed of is taken to be on the move for a time after it was seen to be. */
    @Test
    public void testWhetherATrainNotHeardMayBeOnTheMove() {
        long second = 1_000_000_000L;
        assertFalse(holds.mayBeOnTheMove(record, System.nanoTime()), "not seen to move since it was placed");
        long moved = System.nanoTime();
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), c, true, moved,
                java.time.Instant.now(), false));
        assertTrue(holds.mayBeOnTheMove(record, moved + 119 * second));
        assertFalse(holds.mayBeOnTheMove(record, moved + 121 * second), "taken to have stopped");
        commanded(0.0f, false, false, moved + second);
        assertFalse(holds.mayBeOnTheMove(record, moved + 2 * second), "its speed is heard, and it stands");
        long again = moved + 10 * second;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), d, true, again,
                java.time.Instant.now(), false));
        assertTrue(holds.mayBeOnTheMove(record, again + second), "seen to move though told to stop: another drives it");
    }

    @Test
    public void testMovingOnLetsGoBehindAndTakesTheNext() {
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds A, B and C");
        nanos += 1_000_000_000L;
        ThreadingUtil.runOnLayout(() -> {
            ((DefaultTrainRecord) record).entered(List.of(), c, true, nanos, java.time.Instant.now(), false);
            ((DefaultTrainRecord) record).left(a, TrainRecord.Reason.Rule.LEFT);
        });
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(b, c, d)), "holds D, the Block ahead now: "
                + holds.getHeld(record));
        assertTrue(holders.getHoldings(a).stream().noneMatch(h -> h.getHolder() == record), "A let go of");
        assertSame(record, holders.getHoldings(d).get(0).getHolder());
    }

    @Test
    public void testRefusedTrackHeldByAnotherAndStopped() {
        // Dispatcher holds C
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);

        throttle.setSpeedSetting(0.6f);
        driven(true, 0.6f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getRefusal(record) != null, "refused C");
        assertTrue(holds.getRefusal(record).contains("C"), holds.getRefusal(record));
        assertEquals(Set.of(a, b), holds.getHeld(record), "holds only the Blocks it is in");
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "its loco is stopped");
        assertEquals(holds.getRefusal(record), InstanceManager.getDefault(ThrottleSpeedLimits.class).getReason(loco));

        throttle.setSpeedSetting(0.8f);
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "and can't be driven on");

        s.setState(Section.FREE); // Dispatcher lets go of C
        JUnitUtil.waitFor(() -> holds.getRefusal(record) == null, "C granted once let go of");
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds C");
        JUnitUtil.waitFor(() -> Math.abs(throttle.getSpeedSetting() - 0.8f) < 0.0001f,
                "its loco goes on at the speed asked for");
    }

    /**
     * Its loco has no speed profile, so where the train is in its Block isn't
     * known. Beyond the next Block, F, 100 mm long, another holds G: the
     * train is kept to the speed it could stop from in F, not stopped.
     */
    @Test
    public void testWithNoSpeedProfileItIsKeptSlowBeforeAShortBlock() {
        Block e = detected("E");
        Block f = detected("F");
        Block g = detected("G");
        e.addPath(new Path(f, 0, 0));
        f.addPath(new Path(e, 0, 0));
        f.addPath(new Path(g, 0, 0));
        g.addPath(new Path(f, 0, 0));
        f.setLength(100.0f);
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section G");
        s.addBlock(g);
        s.setState(Section.FORWARD);
        set(e, Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> record.place(List.of(e), true));
        driven(true, 0.8f);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        // taken to be at the end of E, to run at 500 mm/s at full speed and to take 0.3 s to be told to stop:
        // 60 mm, 40 short of G, is room to stop from 0.4
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) > 0.0f, "limited");
        assertEquals(0.4f, limits.getSpeedLimit(loco), 0.011f);
        assertTrue(holds.getRefusal(record).startsWith("G is held by"), holds.getRefusal(record));
        assertEquals(Set.of(e, f), holds.getHeld(record), "F is free, and its to have");

        // with no length for F, how far G is isn't known: it is stopped once it is in F
        f.setLength(0.0f);
        JUnitUtil.waitFor(() -> Float.isNaN(limits.getSpeedLimit(loco)), "not limited in E");
        set(f, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == 0.0f, "stopped in F");
    }

    /**
     * The turnout to C is set against the train, which would run into C none
     * the less: it is refused C while another holds it, and takes C while it
     * is on the move and no one else does.
     */
    @Test
    public void testATurnoutSetAgainstItDoesNotLetItRunOn() {
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        assertEquals(Set.of(c), ManualTrainHolds.sides(record).frontNotSet);
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == 0.0f, "refused C");
        s.setState(Section.FREE);
        JUnitUtil.waitFor(() -> Float.isNaN(limits.getSpeedLimit(loco)), "free to go");
        assertEquals(Set.of(a, b), holds.getHeld(record), "standing");
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "on the move, it takes C");
    }

    /** Coming to the throat of a turnout, a train goes the way it is set, and not the other. */
    @Test
    public void testTheOtherLegOfATurnoutIsNotAhead() {
        Block e = new Block("IB5", "E");
        b.addPath(new Path(e, Path.EAST, Path.WEST, new BeanSetting(t, Turnout.THROWN)));
        ManualTrainHolds.Sides sides = ManualTrainHolds.sides(record);
        assertEquals(Set.of(c), sides.front);
        assertEquals(Set.of(), sides.frontNotSet);
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        assertEquals(Set.of(e), ManualTrainHolds.sides(record).front);
    }

    /**
     * It has run on into C, which another holds: it isn't let go on there, as
     * it would be if only the Block beyond were looked at, and can go back.
     */
    @Test
    public void testRunOnIntoAnothersTrackItIsHeldThere() {
        nanos = System.nanoTime() - 10_000_000_000L;
        driven(true, 0.5f);
        nanos += 1_000_000_000L;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), c, true, nanos,
                java.time.Instant.now(), false));
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, true) == 0.0f, "held in C, though D is free");
        assertTrue(holds.getRefusal(record).startsWith("C is held by"), holds.getRefusal(record));
        assertTrue(Float.isNaN(limits.getSpeedLimit(loco, false)), "it can go back");
        // all of it in C, it still can
        ThreadingUtil.runOnLayout(() -> {
            ((DefaultTrainRecord) record).left(a, TrainRecord.Reason.Rule.LEFT);
            ((DefaultTrainRecord) record).left(b, TrainRecord.Reason.Rule.LEFT);
        });
        ThreadingUtil.runOnLayout(() -> holds.update());
        assertEquals(0.0f, limits.getSpeedLimit(loco, true), 0.0f);
        assertTrue(Float.isNaN(limits.getSpeedLimit(loco, false)));
    }

    /**
     * It holds C, ahead of it, and another train gets into C, one that has no
     * right to be there: C is no longer its own to run into.
     */
    @Test
    public void testAnotherTrainGetsIntoTheBlockItHolds() {
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "holds C");
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Runaway");
        ThreadingUtil.runOnLayout(() -> {
            other.setReservedBlocks(Set.of(d), true); // one of Dispatcher's, past the end of its Section, D
            other.place(List.of(c, d), true);
        });
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == 0.0f, "refused C");
        ThreadingUtil.runOnLayout(() -> holds.update()); // nor taken again at the next look, though no one holds it
        assertEquals(0.0f, limits.getSpeedLimit(loco), 0.0f);
        assertTrue(holds.getRefusal(record).contains("Runaway"), holds.getRefusal(record));
        assertFalse(holds.getHeld(record).contains(c));
    }

    /**
     * Beyond C, which is short, stands a train in D that holds nothing, as it
     * has no right to be there: the manual train is slowed for it before C,
     * and doesn't take D.
     */
    @Test
    public void testATrainThatHoldsNothingBeyondTheNextBlock() {
        c.setLength(100.0f);
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Runaway");
        ThreadingUtil.runOnLayout(() -> {
            other.setReservedBlocks(Set.of(a), true);
            other.place(List.of(d), true);
        });
        driven(true, 0.8f);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) > 0.0f, "limited");
        assertTrue(holds.getRefusal(record).startsWith("D is held by"), holds.getRefusal(record));
        assertEquals(Set.of(a, b, c), holds.getHeld(record));
    }

    /** The Blocks are watched, so that trains are followed by what they show, with another train in D. */
    private TrainRecord inD(boolean keptToD) {
        List.of(a, b, c, d).forEach(InstanceManager.getDefault(BlockManager.class)::register);
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Other");
        ThreadingUtil.runOnLayout(() -> {
            if (keptToD) {
                other.setReservedBlocks(Set.of(d), true);
            }
            other.place(List.of(d), true);
        });
        set(d, Sensor.ACTIVE);
        return other;
    }

    /**
     * It is driven on from B to C, which it holds, with a train of
     * Dispatcher's in D that is kept to D: it is the one that comes into C.
     */
    @Test
    public void testItComesIntoTheBlockItHolds() {
        TrainRecord other = inD(true);
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "C is held");
        set(c, Sensor.ACTIVE);
        assertEquals(c, record.getBlocks().get(0), "in C: " + record.getBlocks());
        assertEquals(List.of(d), other.getBlocks());
        assertEquals(TrainRecord.Confidence.CONFIRMED, record.getConfidence());
    }

    /**
     * As above, but the train in D is driven by hand too, so either may be
     * the one that came into C: it is stopped, as it may be next to it.
     */
    @Test
    public void testItMayHaveComeIntoTheNextBlock() {
        inD(false);
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "C is held");
        set(c, Sensor.ACTIVE);
        assertEquals(TrainRecord.Confidence.AMBIGUOUS, record.getConfidence(), "either");
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, true) == 0.0f, () -> "stopped: "
                + limits.getSpeedLimit(loco, true) + " " + holds.getRefusal(record));
    }

    /**
     * A train put down in B, not seen to move yet, creeps the way another train
     * stands in A already. A stays as it was, so it isn't seen to come in. It
     * is stopped as B shows empty: it isn't in C, which would show it.
     */
    @Test
    public void testCreepingIntoABlockAnotherTrainIsInItIsStopped() throws Exception {
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Standing");
        ThreadingUtil.runOnLayout(() -> {
            other.place(List.of(a), true);
            record.place(List.of(b), true);
            a.setState(Block.OCCUPIED);
            b.setState(Block.OCCUPIED);
        });
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == ManualTrainHolds.CREEP, () -> "creeps: "
                + limits.getSpeedLimit(loco));
        driven(true, 0.15f);
        ThreadingUtil.runOnLayout(() -> b.setState(Block.UNOCCUPIED));
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, true) == 0.0f, () -> "stopped: " + limits.getSpeedLimit(loco));
        assertEquals(ManualTrainHolds.CREEP, limits.getSpeedLimit(loco, false), 0.0f, "but it can creep back");

        driven(false, 0.15f);
        ThreadingUtil.runOnLayout(() -> holds.update());
        assertEquals(0.0f, limits.getSpeedLimit(loco, true), 0.0f, "still not on");
        assertEquals(ManualTrainHolds.CREEP, limits.getSpeedLimit(loco, false), 0.0f, "creeping back");
        ThreadingUtil.runOnLayout(() -> b.setState(Block.OCCUPIED));
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, true) == ManualTrainHolds.CREEP, "in B again, as it was");
    }

    /**
     * A train in B that has run on into C, which is held for another, with A
     * held too. It can creep back out of C into B, but not with a train in A.
     */
    @Test
    public void testPartlyInAnothersTrackItCanCreepBackOut() {
        set(a, Sensor.INACTIVE);
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b), true));
        nanos = System.nanoTime() - 1_000_000_000L;
        driven(true, 0.15f);
        long moved = nanos + 100_000_000L;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), c, true, moved,
                java.time.Instant.now(), false));
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Sections A and C");
        s.addBlock(a);
        s.setState(Section.FORWARD);
        BlockHolders.Source route = track -> track == c ? List.of(new BlockHolders.Holding("Route",
                BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route", train -> false)) : List.of();
        holders.addSource(route);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, false) == ManualTrainHolds.CREEP, () -> "back: "
                + limits.getSpeedLimit(loco, false) + ", on: " + limits.getSpeedLimit(loco, true) + " " + record.getBlocks());
        assertEquals(0.0f, limits.getSpeedLimit(loco, true), 0.0f, "not on");

        set(a, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, false) == 0.0f, "nor back, with a train in A");
        holders.removeSource(route);
    }

    /**
     * A train put down in B, not seen to move yet, with A held by another and
     * C free. Which way its throttle takes it isn't known, so it can creep,
     * and once it has been seen to go into C it isn't held back.
     */
    @Test
    public void testNotSeenToMoveYetItCanCreepOut() {
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b), true));
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section A");
        s.addBlock(a);
        s.setState(Section.FORWARD);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == ManualTrainHolds.CREEP, "creeps: "
                + limits.getSpeedLimit(loco));
        assertTrue(holds.getRefusal(record).startsWith("A is held by"), holds.getRefusal(record));
        nanos = System.nanoTime() - 1_000_000_000L;
        driven(true, 0.15f);
        long moved = nanos + 100_000_000L;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).entered(List.of(), c, true, moved,
                java.time.Instant.now(), false));
        JUnitUtil.waitFor(() -> Float.isNaN(limits.getSpeedLimit(loco, true)), "free to go on");
        assertEquals(0.0f, limits.getSpeedLimit(loco, false), 0.0f, "but not back into A");

        // with every way held, it can't
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b), true));
        s.addBlock(c);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco) == 0.0f, "stopped");
    }

    /** Track held for the train itself, as an Entry/Exit route set for it is, or its own Warrant's, is its own. */
    @Test
    public void testTrackHeldForItIsItsOwn() {
        boolean[] forIt = {true};
        BlockHolders.Source route = track -> track == c ? List.of(new BlockHolders.Holding("Route",
                BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route", train -> forIt[0] && train == record)) : List.of();
        holders.addSource(route);
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "C is held for it");
        assertNull(holds.getRefusal(record));
        forIt[0] = false;
        driven(true, 0.0f);
        JUnitUtil.waitFor(() -> holds.getRefusal(record) != null, "set for another train, it isn't");
        holders.removeSource(route);
    }

    /** A throttle on the address of the consist its loco is in is limited as the loco's own is. */
    @Test
    public void testAConsistsThrottleIsLimitedToo() {
        DccLocoAddress consistAddress = new DccLocoAddress(77, false);
        DccLocoAddress elsewhere = new DccLocoAddress(78, false);
        Consist consist = Mockito.mock(Consist.class);
        Mockito.when(consist.contains(loco)).thenReturn(true);
        ConsistManager consists = Mockito.mock(ConsistManager.class);
        Mockito.when(consists.getConsistList()).thenReturn(new java.util.ArrayList<>(List.of(consistAddress, elsewhere)));
        Mockito.when(consists.getConsist(consistAddress)).thenReturn(consist);
        Mockito.when(consists.getConsist(elsewhere)).thenReturn(Mockito.mock(Consist.class));
        InstanceManager.setDefault(ConsistManager.class, consists);
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);

        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(consistAddress) == 0.0f, "the consist limited");
        assertEquals(0.0f, limits.getSpeedLimit(loco), 0.0f);
        assertTrue(Float.isNaN(limits.getSpeedLimit(elsewhere)), "not another consist");
        s.setState(Section.FREE);
        JUnitUtil.waitFor(() -> Float.isNaN(limits.getSpeedLimit(consistAddress)), "and no longer");
    }

    @Test
    public void testTwoManualTrainsFirstToAskHasIt() {
        holds.setActive(true);
        driven(true, 0.5f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).contains(c), "the first train holds C");
        // another manual train in D, front towards C
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Down Goods");
        ThreadingUtil.runOnLayout(() -> other.place(List.of(d), true));
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) other).commanded(new TrainRecord.SpeedCommand(
                new DccLocoAddress(4, false), 0.0f, true, false, System.nanoTime(), java.time.Instant.now())));
        JUnitUtil.waitFor(() -> holds.getRefusal(other) != null, "the second is refused C");
        assertEquals(Set.of(d), holds.getHeld(other));
    }

    @Test
    public void testDispatchersOwnTrainIsNotHeldHere() {
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), true));
        holds.setActive(true);
        holds.update();
        assertTrue(holds.getHeld(record).isEmpty(), "kept to its reserved Blocks: Dispatcher runs it");
        assertNull(holds.getRefusal(record));
    }

    /**
     * Dispatcher stops running a train that is on the move, as when it is
     * terminated. The train holds its track, and the Block ahead, before
     * anything asked for on the layout thread (Swing thread) after that, as
     * Dispatcher asks before it gives the Block to another train.
     */
    @Test
    public void testATrainDispatcherLetsGoOfHoldsItsTrackAtOnce() {
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), true));
        driven(true, 0.5f);
        holds.setActive(true);
        assertEquals(Set.of(), holds.getHeld(record), "Dispatcher runs it");
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(), false));
        Set<Block> then = ThreadingUtil.runOnGUIwithReturn(() -> holds.getHeld(record));
        assertEquals(Set.of(a, b, c), then);
        // and once Dispatcher runs it again, it is Dispatcher that holds track for it
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), true));
        assertEquals(Set.of(), ThreadingUtil.runOnGUIwithReturn(() -> holds.getHeld(record)));
    }

    /**
     * Dispatcher runs a train again that is driven by hand towards C, which
     * isn't in its Sections. It may still run into C, so it keeps C until it
     * has stopped.
     */
    @Test
    public void testATrainDispatcherTakesOverKeepsTheTrackItMayRunInto() {
        driven(true, 0.5f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds C");
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b), true));
        ThreadingUtil.runOnLayout(() -> holds.update());
        assertEquals(Set.of(c), holds.getHeld(record), "still on the move: C, the rest being its own Sections");
        assertNull(holds.getRefusal(record));
        driven(true, 0.0f);
        JUnitUtil.waitFor(() -> holds.getHeld(record).isEmpty(), "stopped, it lets go of C");
    }

    /**
     * A train that has just been sent a speed close to track it is refused
     * has hardly begun to move, but will be there soon: it is looked at often
     * from the first, by the speed it is heading for.
     */
    @Test
    public void testLookedAtOftenAsItSetsOffCloseToRefusedTrack(@org.junit.jupiter.api.io.TempDir java.io.File folder)
            throws java.io.IOException {
        JUnitUtil.resetProfileManager(folder);
        RosterEntry tank = SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.TANK); // address 3, CV3 is 3
        Block e = detected("E");
        Block f = detected("F");
        Block g = detected("G");
        e.addPath(new Path(f, Path.EAST, Path.WEST));
        f.addPath(new Path(e, Path.WEST, Path.EAST));
        f.addPath(new Path(g, Path.EAST, Path.WEST));
        g.addPath(new Path(f, Path.WEST, Path.EAST));
        f.setLength(260.0f);
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section G");
        s.addBlock(g);
        s.setState(Section.FORWARD);
        nanos = System.nanoTime() - 30_000_000_000L;
        set(e, Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.of(tank));
            record.place(List.of(e), true);
        });
        driven(true, 0.1f);
        set(f, Sensor.ACTIVE);
        nanos += 500_000_000L;
        driven(true, 0.0f);
        set(e, Sensor.INACTIVE);
        assertEquals(List.of(f), record.getBlocks());
        holds.setActive(true);
        assertFalse(ThreadingUtil.runOnGUIwithReturn(holds::isClosing), "standing");
        assertTrue(holds.getRefusal(record).startsWith("G is held by"), holds.getRefusal(record));
        nanos = System.nanoTime() - 100_000_000L; // driven adds this: the command is sent now
        ThreadingUtil.runOnLayout(() -> {
            driven(true, 0.5f);
            holds.update();
        });
        // asked on the layout thread (Swing thread), as a look that is under way there starts from false
        assertTrue(ThreadingUtil.runOnGUIwithReturn(holds::isClosing), "sent off towards G");
    }

    /**
     * A Section still allocated to the train, though its record says no
     * Blocks are reserved for it any more, as when it has reached the end of
     * its Transit, is its own; one allocated to another train isn't.
     */
    @Test
    public void testASectionNotReleasedYetIsItsOwn() {
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section B");
        s.addBlock(b);
        s.addBlock(c);
        s.setState(Section.FORWARD);
        s.setAllocatedTo((BlockHolders.HolderForTrain) train -> train == record);
        driven(true, 0.5f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "holds C: " + holds.getHeld(record));
        assertNull(holds.getRefusal(record));
        s.setAllocatedTo((BlockHolders.HolderForTrain) train -> false);
        ThreadingUtil.runOnLayout(() -> holds.update());
        assertTrue(holds.getRefusal(record).startsWith("B is held by"), holds.getRefusal(record));
    }

    @Test
    public void testTrackReservedForTheSameTrainInManualModeIsItsOwn() {
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        ThreadingUtil.runOnLayout(() -> record.setReservedBlocks(Set.of(a, b, c), false)); // manual mode
        driven(true, 0.5f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b, c)), "C is its own");
        assertNull(holds.getRefusal(record));
    }

    @Test
    public void testTurnedOffLetsGoAndLiftsTheLimit() {
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section C");
        s.addBlock(c);
        s.setState(Section.FORWARD);
        throttle.setSpeedSetting(0.5f);
        holds.setActive(true);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0.0f, "stopped");
        holds.setActive(false);
        assertTrue(holds.getHeld(record).isEmpty());
        assertTrue(holders.getHoldings(b).stream().noneMatch(h -> h.getHolder() == record));
        // a lifted limit takes it back up in steps
        JUnitUtil.waitFor(() -> Math.abs(throttle.getSpeedSetting() - 0.5f) < 0.0001f, "the limit is lifted");
    }

    /**
     * A train detected only at its head, 600 mm long, has just run through E
     * and F, each 500 mm, into G. Its stock may still be in F and in E, though
     * they read empty, so it holds them too, with G and, ahead, H.
     */
    @Test
    public void testHoldsWhereItsUnseenStockMayStillBe() {
        nanos = System.nanoTime();
        Block e = detected("E");
        Block f = detected("F");
        Block g = detected("G");
        Block h = detected("H");
        Block[] line = {e, f, g, h};
        for (int i = 1; i < line.length; i++) {
            line[i - 1].addPath(new Path(line[i], 0, 0));
            line[i].addPath(new Path(line[i - 1], 0, 0));
        }
        set(e, Sensor.ACTIVE);
        TrainRecord headOnly = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Goods");
            r.setDetection(TrainRecord.Detection.HEAD_ONLY);
            r.setLength(TrainRecord.LengthSource.ENTERED, 600.0);
            r.place(List.of(e), true);
            return r;
        });
        set(f, Sensor.ACTIVE);
        set(e, Sensor.INACTIVE);
        set(g, Sensor.ACTIVE);
        set(f, Sensor.INACTIVE);
        assertEquals(List.of(g), headOnly.getBlocks(), "the record has its head in G only");

        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(headOnly).equals(Set.of(g, f, e, h)),
                "holds G, F and E behind it, and H ahead: " + holds.getHeld(headOnly));
        assertNull(holds.getRefusal(headOnly));
        assertSame(headOnly, holders.getHoldings(f).get(0).getHolder(), "F, which reads empty, is held for it");
        assertEquals(BlockHolders.Kind.MANUAL_TRAIN, holders.getHoldings(f).get(0).getKind());

        // 400 mm long, its stock can't reach back into E
        ThreadingUtil.runOnLayout(() -> headOnly.setLength(TrainRecord.LengthSource.ENTERED, 400.0));
        JUnitUtil.waitFor(() -> holds.getHeld(headOnly).equals(Set.of(g, f, h)), "E let go of: " + holds.getHeld(headOnly));
    }

    /**
     * A train that has run front first from F into G and backed again, wholly
     * into F, is going to E, though the Block it came into F from is G: it is
     * refused E, which Dispatcher holds, going rear first, and is free to go
     * front first.
     */
    @Test
    public void testBackedWhollyIntoABlockItIsRefusedTheOneBehindIt() {
        Block e = detected("E");
        Block f = detected("F");
        Block g = detected("G");
        e.addPath(new Path(f, 0, 0));
        f.addPath(new Path(e, 0, 0));
        f.addPath(new Path(g, 0, 0));
        g.addPath(new Path(f, 0, 0));
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section E");
        s.addBlock(e);
        s.setState(Section.FORWARD);
        nanos = System.nanoTime() - 10_000_000_000L;
        set(f, Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> record.place(List.of(f), true));
        driven(true, 0.5f);
        set(g, Sensor.ACTIVE);
        set(f, Sensor.INACTIVE);
        driven(true, 0.0f);
        driven(false, 0.5f);
        set(f, Sensor.ACTIVE);
        set(g, Sensor.INACTIVE);
        assertEquals(List.of(f), record.getBlocks(), "all of it in F");
        assertEquals(TrainRecord.End.REAR, record.getLeadingEnd(), "its rear leading");

        ManualTrainHolds.Sides sides = ManualTrainHolds.sides(record);
        assertEquals(Set.of(g), sides.front, "beyond its front");
        assertEquals(Set.of(e), sides.rear, "beyond its rear");
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(loco, false) == 0.0f, "refused E, going rear first");
        assertTrue(Float.isNaN(limits.getSpeedLimit(loco, true)), "free to go front first");
        assertFalse(holds.getHeld(record).contains(g), "and holds nothing behind it");
    }

    /**
     * E and F are a circuit of two Blocks, each joined to the other at both
     * its ends. A train that has run from E into F goes on into E again: E is
     * beyond both ends of it. Its loco has a speed profile, so where it is in
     * F is known.
     */
    @Test
    public void testOnACircuitOfTwoBlocks() {
        Block e = detected("E");
        Block f = detected("F");
        e.addPath(new Path(f, Path.EAST, Path.WEST));
        e.addPath(new Path(f, Path.WEST, Path.EAST));
        f.addPath(new Path(e, Path.WEST, Path.EAST));
        f.addPath(new Path(e, Path.EAST, Path.WEST));
        RosterEntry entry = (RosterEntry) record.getRosterEntries().get(0);
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 100.0f, 100.0f);
        entry.setSpeedProfile(profile);
        f.setLength(60.0f); // short, so that E is near
        nanos = System.nanoTime() - 4_000_000_000L;
        set(e, Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> record.place(List.of(e), true));
        driven(true, 0.1f);
        set(f, Sensor.ACTIVE);
        set(e, Sensor.INACTIVE);
        assertEquals(List.of(f), record.getBlocks());

        ManualTrainHolds.Sides sides = ManualTrainHolds.sides(record);
        assertEquals(Set.of(e), sides.front, "beyond its front");
        assertEquals(Set.of(e), sides.rear, "and its rear");
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("IY1", "Section E");
        s.addBlock(e);
        s.setState(Section.FORWARD);
        holds.setActive(true);
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> holds.getRefusal(record) != null, "refused E");
        assertEquals(0.0f, limits.getSpeedLimit(loco, false), 0.0f, "going back");
        assertFalse(Float.isNaN(limits.getSpeedLimit(loco, true)), "and going on");
        s.setState(Section.FREE);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(e, f)), "then it is E's: " + holds.getHeld(record));
    }

    /**
     * Where one train may be can't be worked out. That is logged once. The
     * train after it is looked after as ever; the train itself keeps what it
     * holds, takes the Block ahead that no one holds, and is stopped at once
     * before track another holds. Once it can be worked out, it lets go.
     */
    @Test
    public void testOneTrainsFailureLeavesTheOthersLookedAfter() {
        DccLocoAddress otherLoco = new DccLocoAddress(4, false);
        RosterEntry entry = new RosterEntry("Down Goods");
        entry.setId("Down Goods");
        entry.setDccAddress("4");
        entry.setLongAddress(false);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord goods = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord("Down Goods");
            r.setRosterEntries(List.of(entry));
            r.place(List.of(d), true); // front towards C
            return r;
        });
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) goods).commanded(new TrainRecord.SpeedCommand(otherLoco,
                0.5f, true, false, System.nanoTime(), java.time.Instant.now())));
        TrainRecord failing = Mockito.spy(goods);
        Mockito.doThrow(new IllegalArgumentException("nothing known of its length")).when(failing).getHoldingLength();
        TrainRecordManager records = Mockito.mock(TrainRecordManager.class);
        Mockito.when(records.getRecords()).thenReturn(List.of(failing, record)); // the one that fails first
        InstanceManager.setDefault(TrainRecordManager.class, records);

        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "the train after it holds its Blocks: "
                + holds.getHeld(record));
        JUnitAppender.assertErrorMessageStartsWith("Manual train Down Goods: where it may be could not be worked out");
        assertEquals(Set.of(d, c), holds.getHeld(failing), "the train that fails holds its own Block and the next");
        assertTrue(String.valueOf(holds.getRefusal(record)).contains("Down Goods"), "which the other is refused: "
                + holds.getRefusal(record));

        // it goes on into C: it keeps D, which it has been seen to leave, and is stopped at once before B
        ThreadingUtil.runOnLayout(() -> {
            ((DefaultTrainRecord) failing).entered(List.of(), c, true, System.nanoTime(), java.time.Instant.now(), false);
            ((DefaultTrainRecord) failing).left(d, TrainRecord.Reason.Rule.LEFT);
        });
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        JUnitUtil.waitFor(() -> limits.getSpeedLimit(otherLoco, true) == 0.0f, "stopped before B");
        assertEquals(Set.of(d, c), holds.getHeld(failing), "it keeps what it held");

        // standing, and once it can be worked out again, it lets go of what it has left
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) failing).commanded(new TrainRecord.SpeedCommand(otherLoco,
                0.0f, true, false, System.nanoTime(), java.time.Instant.now())));
        JUnitUtil.waitFor(1500);
        assertEquals(Set.of(d, c), holds.getHeld(failing), "it keeps it while that fails");
        ThreadingUtil.runOnLayout(() -> Mockito.doReturn(null).when(failing).getHoldingLength());
        JUnitUtil.waitFor(() -> holds.getHeld(failing).equals(Set.of(c)), "D let go of: " + holds.getHeld(failing));
        holds.setActive(false);
        InstanceManager.setDefault(TrainRecordManager.class, manager);
    }

    private long nanos = 1_000_000_000L;

    private Block detected(String name) {
        Block block = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        block.setUserName(name);
        block.setLength(500.0f);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        block.setSensor(s.getSystemName());
        set(block, Sensor.INACTIVE);
        return block;
    }

    private void set(Block block, int state) {
        nanos += 1_000_000_000L;
        long at = nanos;
        Sensor s = java.util.Objects.requireNonNull(block.getSensor());
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, at));
    }

    @Test
    public void testThePreferenceTurnsItOn() {
        TrainTrackingPreferences prefs = new TrainTrackingPreferences();
        assertFalse(prefs.isManualTrainsHoldTrack(), "off by default");
        prefs.setManualTrainsHoldTrack(true);
        assertTrue(holds.isActive());
        prefs.setManualTrainsHoldTrack(false);
        assertFalse(holds.isActive());
    }

    /**
     * A turnout on its way is held while it is on the move, and let go of when
     * it has stood long enough to have stopped.
     */
    @Test
    public void testHoldsTheTurnoutOnItsWayWhileOnTheMove() {
        holds.setActive(true);
        JUnitUtil.waitFor(() -> holds.getHeld(record).equals(Set.of(a, b)), "holds A and B");
        assertTrue(holds.getHeldTurnouts(record).isEmpty(), "standing, short of C: its driver can set IT1");
        commanded(0.4f, false, false, System.nanoTime());
        JUnitUtil.waitFor(() -> holds.getHeldTurnouts(record).equals(java.util.Map.of(t, Turnout.CLOSED)), "on the move");
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.CLOSED, t.getKnownState(), "not thrown under it");
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Turnout IT1 not set");
        commanded(0.0f, false, false, System.nanoTime());
        JUnitUtil.waitFor(() -> holds.getHeldTurnouts(record).isEmpty(), "standing again");
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.THROWN, t.getKnownState());

        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.CLOSED));
        commanded(0.4f, false, false, System.nanoTime());
        JUnitUtil.waitFor(() -> t.isLocked(), "held again");
        holds.setActive(false);
        assertFalse(t.isLocked(), "turned off, it lets go");
    }

    @Test
    public void testWhetherItIsOnTheMove() {
        long now = System.nanoTime();
        assertFalse(holds.isOnTheMove(record, now), "nothing heard for it");
        commanded(0.5f, false, false, now);
        assertTrue(holds.isOnTheMove(record, now + 60_000_000_000L), "told to run");
        commanded(0.0f, false, false, now + 1_000_000_000L);
        assertTrue(holds.isOnTheMove(record, now + 1_900_000_000L), "told to stop 0.9 seconds ago");
        assertFalse(holds.isOnTheMove(record, now + 2_100_000_000L), "and 1.1 seconds ago, with no momentum");
        commanded(0.5f, true, true, now + 3_000_000_000L);
        assertTrue(holds.isOnTheMove(record, now + 9_000_000_000L), "let go of running, and nothing heard since");
        commanded(0.6f, false, false, now + 10_000_000_000L);
        commanded(0.6f, true, false, now + 11_000_000_000L);
        assertFalse(holds.isOnTheMove(record, now + 12_000_000_000L), "let go of, and what it is told since isn't heard");
    }

    private void driven(boolean forward, float speed) {
        nanos += 100_000_000L;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).commanded(new TrainRecord.SpeedCommand(loco, speed,
                forward, false, nanos, java.time.Instant.now())));
    }

    private void commanded(float speed, boolean release, boolean heardAfter, long nanos) {
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).commanded(new TrainRecord.SpeedCommand(loco, speed,
                true, release, heardAfter, nanos, java.time.Instant.now())));
    }

    /**
     * A loco that runs at 500 mm/s at full speed forward and 400 in reverse,
     * its speed in step with its setting, whose decoder takes 2 seconds over
     * the whole range. Told to stop at a setting s, forward, it runs on for
     * 0.3 seconds at 500s mm/s, then slows for 2s seconds at 250s mm/s on
     * average: 150s + 500s&sup2; mm.
     */
    @Test
    public void testHowFarItRunsOnAndTheSpeedItCanStopFrom() {
        RosterSpeedProfile profile = new RosterSpeedProfile(new RosterEntry("Linear"));
        for (int i = 1; i <= 10; i++) {
            profile.setSpeed(i * 100, i * 50.0f, i * 40.0f);
        }
        TrainPositionEstimator.Momentum twoSeconds = new TrainPositionEstimator.Momentum(0, 2);
        ManualTrainHolds.Braking forward = new ManualTrainHolds.Braking(profile::getSpeed, true, 1.0, twoSeconds);
        assertEquals(650.0, forward.from(1.0), 3.0);
        assertEquals(440.0, forward.from(0.8), 3.0);
        assertEquals(200.0, forward.from(0.5), 2.0);
        assertEquals(0.0, forward.from(0.0), 0.0);
        assertEquals(0.5, forward.setting(250.0), 0.002);
        assertEquals(0.0, forward.setting(0.0), 0.0);
        assertEquals(1.0, forward.setting(900.0), 0.0, "faster than it goes");

        assertEquals(1.0f, forward.settingToStopWithin(660.0), 0.0f, "room to stop from full speed");
        float from440 = forward.settingToStopWithin(440.0);
        assertTrue(from440 >= 0.78f && from440 <= 0.80f, "about 0.8, never over: " + from440);
        assertEquals(0.0f, forward.settingToStopWithin(0.0), 0.0f);
        assertEquals(0.0f, forward.settingToStopWithin(-25.0), 0.0f);
        for (double room = 10.0; room < 650.0; room += 10.0) {
            float setting = forward.settingToStopWithin(room);
            assertTrue(forward.from(setting) <= room, "stops within " + room + " from " + setting);
            assertTrue(forward.from(setting + 0.011f) > room, "and from no more: " + room + " from " + setting);
        }

        // slower in reverse, so it stops in less: 120s + 400s squared
        assertEquals(520.0, new ManualTrainHolds.Braking(profile::getSpeed, false, 1.0, twoSeconds).from(1.0), 3.0);
        // measured to run a tenth slower than its profile
        assertEquals(585.0, new ManualTrainHolds.Braking(profile::getSpeed, true, 0.9, twoSeconds).from(1.0), 3.0);
        // no momentum: only the time it takes to be told
        assertEquals(150.0, new ManualTrainHolds.Braking(profile::getSpeed, true, 1.0,
                TrainPositionEstimator.Momentum.NONE).from(1.0), 0.5);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        JUnitUtil.initRosterConfigManager(); // for the locos' momentum
        throttle = new DebugThrottle(loco, memo);
        a = new Block("IB1", "A");
        b = new Block("IB2", "B");
        c = new Block("IB3", "C");
        d = new Block("IB4", "D");
        for (Block block : List.of(a, b, c, d)) {
            block.setSensor("IS" + block.getUserName());
            set(block, block == a || block == b ? Sensor.ACTIVE : Sensor.INACTIVE); // the train is in A and B
        }
        t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        b.addPath(new Path(a, Path.WEST, Path.EAST));
        b.addPath(new Path(c, Path.EAST, Path.WEST, new BeanSetting(t, Turnout.CLOSED)));
        c.addPath(new Path(b, Path.WEST, Path.EAST, new BeanSetting(t, Turnout.CLOSED)));
        c.addPath(new Path(d, Path.EAST, Path.WEST));
        d.addPath(new Path(c, Path.WEST, Path.EAST));
        RosterEntry entry = new RosterEntry("Up Freight");
        entry.setDccAddress("3");
        entry.setLongAddress(false);
        record = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up Freight");
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.of(entry));
            record.place(List.of(b, a), true);
        });
        holds = InstanceManager.getDefault(ManualTrainHolds.class);
        holders = InstanceManager.getDefault(BlockHolders.class);
    }

    @AfterEach
    public void tearDown() {
        holds.setActive(false);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
