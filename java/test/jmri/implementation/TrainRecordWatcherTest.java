package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jmri.Block;
import jmri.BlockManager;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.End;
import jmri.TrainRecord.Reason.Rule;
import jmri.TrainRecord.TrailEntry;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.BeanSetting;
import jmri.TurnoutManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link TrainRecordWatcher}: a placed train record follows its
 * train from Block to Block, on plain Blocks with internal sensors and
 * paths. Sensor changes are made on the layout thread (Swing thread), as a
 * connection's are, so each is handled before the next.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainRecordWatcherTest {

    private TrainRecordManager manager;
    private long nanos = 1_000_000_000L;

    private Block block(String name) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        b.setUserName(name);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        set(s, Sensor.INACTIVE);
        b.setSensor(s.getSystemName());
        return b;
    }

    private static void join(Block a, Block b) {
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
    }

    /** Blocks in a line, each joined to the next. */
    private Block[] line(String... names) {
        Block[] blocks = new Block[names.length];
        for (int i = 0; i < names.length; i++) {
            blocks[i] = block(names[i]);
            if (i > 0) {
                join(blocks[i - 1], blocks[i]);
            }
        }
        return blocks;
    }

    /** Blocks in a loop: a line with the last joined back to the first. */
    private Block[] loop(String... names) {
        Block[] blocks = line(names);
        join(blocks[blocks.length - 1], blocks[0]);
        return blocks;
    }

    /** Set a sensor's state on the layout thread, at the next test time. */
    private long set(Sensor s, int state) {
        return set(s, state, 1_000_000_000L);
    }

    /** Set a sensor's state on the layout thread, a given time after the last change. */
    private long set(Sensor s, int state, long afterNanos) {
        nanos += afterNanos;
        long t = nanos;
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, t));
        return t;
    }

    private static Sensor sensor(Block b) {
        return Objects.requireNonNull(b.getSensor(), "sensor of " + b.getDisplayName());
    }

    private long occupy(Block b) {
        return set(sensor(b), Sensor.ACTIVE);
    }

    private long clear(Block b) {
        return set(sensor(b), Sensor.INACTIVE);
    }

    private void place(TrainRecord r, boolean frontKnown, Block... blocks) {
        for (Block b : blocks) {
            occupy(b);
        }
        ThreadingUtil.runOnLayout(() -> r.place(List.of(blocks), frontKnown));
    }

    private static TrailEntry last(TrainRecord r) {
        List<TrailEntry> trail = r.getTrail();
        return trail.get(trail.size() - 1);
    }

    @Test
    public void testEnteringAtTheFront() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertNull(r.getLeadingEnd(), "not seen to move yet");
        long t = occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "front first");
        assertEquals(End.FRONT, r.getLeadingEnd());
        TrailEntry e = last(r);
        assertSame(b[1], e.getBlock());
        assertSame(b[0], e.getFrom());
        assertEquals(End.FRONT, e.getEnd());
        assertEquals(t, e.getTimeNanos(), "dated by the sensor's report");
        clear(b[0]);
        assertEquals(List.of(b[1]), r.getBlocks(), "the rear has left A");
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testBlocksLoadedWithNoticesSilenced() {
        // a panel file loads its Blocks with the BlockManager's notice of each new Block silenced, then sends one
        // notice that the list changed: train tracking, started before, follows those Blocks too
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        bm.setPropertyChangesSilenced(jmri.Manager.PROPERTY_BEANS, true);
        Block[] b = line("A", "B", "C");
        bm.setPropertyChangesSilenced(jmri.Manager.PROPERTY_BEANS, false);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "it entered B");
        clear(b[0]);
        assertEquals(List.of(b[1]), r.getBlocks(), "and left A");
    }

    @Test
    public void testFrontLearnedFromFirstMove() {
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, false, b[1], b[2]);
        assertFalse(r.isFrontKnown());
        occupy(b[0]);
        assertTrue(r.isFrontKnown(), "the end that led is the front");
        assertEquals(List.of(b[0], b[1], b[2]), r.getBlocks());

        TrainRecord s = manager.newRecord("T2");
        Block[] c = line("E", "F", "G");
        place(s, false, c[0], c[1]);
        occupy(c[2]);
        assertTrue(s.isFrontKnown());
        assertEquals(List.of(c[2], c[1], c[0]), s.getBlocks(), "led at the far end: that end is the front");
        assertEquals(End.FRONT, s.getLeadingEnd());
    }

    @Test
    public void testReversing() {
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[2], b[1]);
        occupy(b[0]);
        assertEquals(End.REAR, r.getLeadingEnd(), "entered at the rear: reversing");
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "front still first");
        assertEquals(End.REAR, last(r).getEnd());
        clear(b[2]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "the front has left C");
        assertTrue(r.isFrontKnown());
    }

    @Test
    public void testFrontKeptByATrainInOneBlockThatReverses() {
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "in C, having come from B");
        occupy(b[1]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "backed into B: the front is still in C");
        assertEquals(End.REAR, r.getLeadingEnd());
        assertEquals(End.REAR, last(r).getEnd());
        clear(b[2]);
        occupy(b[0]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "still backing, from one Block to the next");
        assertEquals(End.REAR, r.getLeadingEnd());
        clear(b[1]);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "going forward again: the front leads into B");
        assertEquals(End.FRONT, r.getLeadingEnd());
    }

    @Test
    public void testFrontKeptByATrainInOneBlockBackingThroughADarkBlock() {
        Block[] b = line("A", "B", "C", "D", "E");
        b[1].setSensor(null);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[4], b[3]);
        occupy(b[2]);
        clear(b[4]);
        clear(b[3]);
        assertEquals(List.of(b[2]), r.getBlocks(), "backed into C");
        occupy(b[0]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "on through B into A: the front is still in C");
        assertEquals(End.REAR, r.getLeadingEnd());
    }

    @Test
    public void testFrontKeptByATrainBackingIntoABlockShownOccupiedBefore() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        occupy(b[2]);
        clear(b[1]);
        occupy(b[0]); // a fault: no train next to it
        occupy(b[1]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks());
        clear(b[2]);
        assertEquals(List.of(b[1]), r.getBlocks(), "backed into B");
        clear(b[1]);
        assertEquals(List.of(b[0]), r.getBlocks(), "then into A, already shown occupied");
        assertEquals(End.REAR, r.getLeadingEnd(), "still backing");
    }

    @Test
    public void testFlickerForgotten() {
        Block[] b = line("A", "B");
        Sensor sb = sensor(b[1]);
        sb.setSensorDebounceGoingActiveTimer(60_000);
        sb.setUseDefaultTimerSettings(false);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        set(sb, Sensor.ACTIVE); // held by the debounce
        set(sb, Sensor.INACTIVE); // gone: a flicker
        assertEquals(List.of(b[0]), r.getBlocks(), "a flicker enters nothing");
        sb.setSensorDebounceGoingActiveTimer(0);
        long t = occupy(b[1]);
        assertEquals(t, last(r).getTimeNanos(), "the flicker's time is forgotten");
    }

    @Test
    public void testDebouncedDatedByFirstReport() {
        Block[] b = line("A", "B");
        Sensor sb = sensor(b[1]);
        sb.setSensorDebounceGoingActiveTimer(100);
        sb.setUseDefaultTimerSettings(false);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        long t = set(sb, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "entered once the debounce let it through");
        assertEquals(t, last(r).getTimeNanos(), "dated by the first report, not the debounce's end");
    }

    @Test
    public void testOnlyBlockEmptiesKept() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        clear(b[0]);
        assertEquals(List.of(b[0]), r.getBlocks(), "kept: a drop-out or a departure onto undetected track");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        occupy(b[0]);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "seen again");
    }

    @Test
    public void testEmptiedOnlyBlockLeftWhenTheNextIsEntered() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        clear(b[0]); // a short train: A empties before B shows it
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        occupy(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "A was left: the train is in B");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertEquals(TrainRecord.End.FRONT, r.getLeadingEnd());

        occupy(b[2]); // B still shows it: B is kept
        assertEquals(List.of(b[2], b[1]), r.getBlocks());
    }

    /**
     * The Block behind waits longer to show empty than the one ahead, as with
     * a beam detector given a long delay to inactive beside a current
     * detector: the one ahead empties first. Its raw state shows the detector
     * behind has already lost the train, so the train has left both: no
     * drop-out.
     */
    @Test
    public void testBlockBehindSlowerToShowEmpty() {
        Block[] b = line("A", "B", "C");
        Sensor sa = sensor(b[0]);
        sa.setSensorDebounceGoingInActiveTimer(60_000);
        sa.setUseDefaultTimerSettings(false);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        clear(b[0]); // A's detector has lost the train; its delay still shows A occupied
        assertEquals(Block.OCCUPIED, b[0].getState(), "A held by its delay to inactive");
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "the rear has left B, and A before it");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "not a drop-out");
        for (TrainRecord.Reason reason : r.getHistory()) {
            assertNotEquals(TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT, reason.getRule());
        }
    }

    /**
     * The same, with A's detector still seeing the train: B emptying between
     * occupied Blocks is a drop-out, and B is kept.
     */
    @Test
    public void testBlockAheadEmptiesWhileTheOneBehindStillSeesTheTrain() {
        Block[] b = line("A", "B", "C");
        Sensor sa = sensor(b[0]);
        sa.setSensorDebounceGoingInActiveTimer(60_000);
        sa.setUseDefaultTimerSettings(false);
        TrainRecord r = manager.newRecord("T1");
        r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "B kept: the train is still in A");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    @Test
    public void testGapKept() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
        place(r, true, b[2], b[1], b[0]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "a Block between others is kept");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    /**
     * Nothing has said how a train driven only from a throttle is detected:
     * a Block between its ends that shows empty may only have its undetected
     * middle over it, so it is not taken as a drop-out while both ends are
     * seen.
     */
    @Test
    public void testGapUnderATrainWhoseDetectionIsNotSet() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        assertFalse(r.isDetectionSet());
        place(r, true, b[2], b[1], b[0]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "B is kept");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "its middle may not be detected");
    }

    /**
     * A Head and Tail train: detection sees its loco and a marker at its rear.
     * A Block between them shows empty while only the undetected middle of the
     * train is over it, as when the train crosses a Block shorter than the
     * gap: not a drop-out.
     */
    @Test
    public void testGapUnderAHeadAndTailTrainIsNotADropout() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        r.setDetection(TrainRecord.Detection.HEAD_AND_TAIL);
        place(r, true, b[2], b[1], b[0]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "B is kept");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "only its undetected middle is over B");
        for (TrainRecord.Reason reason : r.getHistory()) {
            assertNotEquals(TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT, reason.getRule());
        }

        clear(b[0]); // its tail marker leaves A, so the train has left A; B, now at its rear, is left with it
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testPathSetAgainstNotFollowed() {
        Block a = block("A");
        Block b = block("B");
        Block c = block("C");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(Turnout.CLOSED);
        Path ab = new Path(b, 0, 0);
        ab.addSetting(new BeanSetting(t, Turnout.CLOSED));
        a.addPath(ab);
        Path ac = new Path(c, 0, 0);
        ac.addSetting(new BeanSetting(t, Turnout.THROWN));
        a.addPath(ac);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, a);
        occupy(c);
        assertEquals(List.of(a), r.getBlocks(), "points set for B: C isn't entered from A");
        occupy(b);
        assertEquals(List.of(b, a), r.getBlocks());
    }

    /**
     * The points are set for the next train just after this one has passed
     * them, before its Block change is handled, as Dispatcher does: the train
     * is followed by the way they lay when it got there.
     */
    @Test
    public void testEntryJudgedByThePointsAsTheyLayWhenTheTrainGotThere() {
        Block a = block("A");
        Block b = block("B");
        Block c = block("C");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.CLOSED));
        Path ab = new Path(b, 0, 0);
        ab.addSetting(new BeanSetting(t, Turnout.CLOSED));
        a.addPath(ab);
        Path ac = new Path(c, 0, 0);
        ac.addSetting(new BeanSetting(t, Turnout.THROWN));
        a.addPath(ac);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, a);

        long reached = System.nanoTime(); // B's detector sees the train
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.THROWN)); // then the points move for C
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) sensor(b)).setOwnState(Sensor.ACTIVE, reached));
        assertEquals(List.of(b, a), r.getBlocks(), "entered B: the points were set for B when it got there");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testPointsInTheBlockEnteredRuleOutTheTrainTheyAreSetAgainst() {
        // a passing place: B starts with points, set for loop L1; L2's path to B, as Layout Editor
        // makes it, names no turnout, as the points are in B
        Block l1 = block("L1");
        Block l2 = block("L2");
        Block b = block("B");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(Turnout.CLOSED);
        Path toL1 = new Path(l1, 0, 0);
        toL1.addSetting(new BeanSetting(t, Turnout.CLOSED));
        b.addPath(toL1);
        Path toL2 = new Path(l2, 0, 0);
        toL2.addSetting(new BeanSetting(t, Turnout.THROWN));
        b.addPath(toL2);
        l1.addPath(new Path(b, 0, 0));
        l2.addPath(new Path(b, 0, 0));
        TrainRecord first = manager.newRecord("First");
        TrainRecord second = manager.newRecord("Second");
        place(first, true, l1);
        place(second, true, l2);
        occupy(b);
        assertEquals(Confidence.CONFIRMED, first.getConfidence(), "only the train the points are set for");
        assertEquals(Confidence.CONFIRMED, second.getConfidence(), "the points are set against this one");
        assertEquals(List.of(b, l1), first.getBlocks(), "it entered B");
        assertEquals(List.of(l2), second.getBlocks());
    }

    @Test
    public void testPathWithNoTurnoutsDoesNotGetPastPointsSetAgainst() {
        // as testPathSetAgainstNotFollowed, with C's path back to A naming no turnout
        Block a = block("A");
        Block b = block("B");
        Block c = block("C");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(Turnout.CLOSED);
        Path ab = new Path(b, 0, 0);
        ab.addSetting(new BeanSetting(t, Turnout.CLOSED));
        a.addPath(ab);
        Path ac = new Path(c, 0, 0);
        ac.addSetting(new BeanSetting(t, Turnout.THROWN));
        a.addPath(ac);
        b.addPath(new Path(a, 0, 0));
        c.addPath(new Path(a, 0, 0));
        TrainRecord r = manager.newRecord("T1");
        place(r, true, a);
        occupy(c);
        assertEquals(List.of(a), r.getBlocks(), "points set for B: C isn't entered from A");
        assertTrue(manager.getUnexplained().contains(c), "C's occupancy is unexplained");
    }

    /** A train whose lead loco was last told this speed at this time. */
    private TrainRecord train(String name, int address, Float speed, long atNanos) {
        TrainRecord r = manager.newRecord(name);
        jmri.jmrit.roster.RosterEntry entry = new jmri.jmrit.roster.RosterEntry();
        entry.setId(name);
        entry.setDccAddress(Integer.toString(address));
        ThreadingUtil.runOnLayout(() -> r.insertFirstRosterEntry(entry));
        if (speed != null) {
            ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) r).commanded(new TrainRecord.SpeedCommand(
                    entry.getDccLocoAddress(), speed, true, false, atNanos, java.time.Instant.now())));
        }
        return r;
    }

    /** Whether a train was moving, with the stopping time unless changed. */
    private static Boolean isMoving(TrainRecord r, long timeNanos) {
        return TrainRecordWatcher.isMoving(r, timeNanos, TrainRecordWatcher.STOPPED_AFTER_SECONDS);
    }

    /** When a train told to stop has stopped, with the stopping time unless changed. */
    private static double stoppedAfterSeconds(TrainRecord r) {
        return TrainRecordWatcher.stoppedAfterSeconds(r, TrainRecordWatcher.STOPPED_AFTER_SECONDS);
    }

    @Test
    public void testOnlyTheMovingTrainEntered() {
        // two trains side by side in a passing place, both next to B: one was told to move, the other stopped long ago
        Block[] b = line("A", "B", "C");
        TrainRecord moving = train("Moving", 3, 0.4f, nanos);
        TrainRecord standing = train("Standing", 4, 0f, nanos - 60_000_000_000L);
        place(moving, true, b[0]);
        place(standing, true, b[2]);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), moving.getBlocks(), "the moving train entered B");
        assertEquals(Confidence.CONFIRMED, moving.getConfidence());
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_MOVEMENT, moving.getReason(b[1]).getRule());
        assertEquals(List.of(b[2]), standing.getBlocks(), "the standing one is where it was");
        assertEquals(Confidence.CONFIRMED, standing.getConfidence(), "and not in doubt");
    }

    @Test
    public void testStoppingTimeFromPreferences() {
        // as above, but the standing train's 60 seconds are not enough when Preferences ask for 90
        TrainTrackingPreferences preferences = new TrainTrackingPreferences();
        preferences.setStoppingTime(90);
        InstanceManager.setDefault(TrainTrackingPreferences.class, preferences);
        Block[] b = line("A", "B", "C");
        TrainRecord moving = train("Moving", 3, 0.4f, nanos);
        TrainRecord standing = train("Standing", 4, 0f, nanos - 60_000_000_000L);
        place(moving, true, b[0]);
        place(standing, true, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, moving.getConfidence(), "the other may not have stopped yet");
        assertEquals(Confidence.AMBIGUOUS, standing.getConfidence());
    }

    @Test
    public void testStoppingTimeGiven() {
        TrainRecord r = train("T1", 3, 0f, 1_000_000_000L);
        assertEquals(12.0, TrainRecordWatcher.stoppedAfterSeconds(r, 12.0), 1e-9, "no deceleration stored");
        assertEquals(null, TrainRecordWatcher.isMoving(r, 12_000_000_000L, 12.0), "11 s: may still roll");
        assertEquals(Boolean.FALSE, TrainRecordWatcher.isMoving(r, 14_000_000_000L, 12.0), "13 s: stopped");
        DecoderMomentum.setForTesting(Objects.requireNonNull(r.getFirstRosterEntry()), 2.688); // CV4 = 3
        assertEquals(2.688 + TrainRecordWatcher.STOPPED_AFTER_MOMENTUM_MARGIN_SECONDS,
                TrainRecordWatcher.stoppedAfterSeconds(r, 12.0), 1e-9, "its own deceleration wins");
    }

    @Test
    public void testNotSettledByMovementWhenAStopIsRecent() {
        Block[] b = line("A", "B", "C");
        TrainRecord moving = train("Moving", 3, 0.4f, nanos);
        // told to stop only 5 seconds before: with momentum it may still be rolling
        TrainRecord stopping = train("Stopping", 4, 0f, nanos - 5_000_000_000L + 2_000_000_000L);
        place(moving, true, b[0]);
        place(stopping, true, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, moving.getConfidence(), "either could have entered B");
        assertEquals(Confidence.AMBIGUOUS, stopping.getConfidence());
    }

    @Test
    public void testNotSettledByMovementWithoutCommands() {
        // the other train's throttle isn't one JMRI hears: it may have moved
        Block[] b = line("A", "B", "C");
        TrainRecord moving = train("Moving", 3, 0.4f, nanos);
        TrainRecord unknown = train("Unknown", 4, null, 0);
        place(moving, true, b[0]);
        place(unknown, true, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, moving.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, unknown.getConfidence());
    }

    /**
     * Two trains following each other round a circuit A - B - C - D - E -
     * A, both told to move forward: the one ahead has just gone from B into
     * C, the one behind from E into A.
     *
     * @return the circuit's Blocks, then the trains: the one behind, the one
     *         ahead
     */
    private Object[] following() {
        Block[] b = loop("A", "B", "C", "D", "E");
        TrainRecord behind = train("Behind", 3, 0.4f, nanos);
        TrainRecord ahead = train("Ahead", 4, 0.4f, nanos);
        place(ahead, true, b[1]);
        occupy(b[2]);
        clear(b[1]);
        place(behind, true, b[4]);
        occupy(b[0]);
        clear(b[4]);
        assertEquals(List.of(b[2]), ahead.getBlocks());
        assertEquals(List.of(b[0]), behind.getBlocks());
        return new Object[]{b, behind, ahead};
    }

    /**
     * One train pulls away from Q, its rear still in P next to it, while
     * another comes towards Q from X through D, a Block with no detector.
     * Q is behind the train pulling away, which wasn't told to change
     * direction: the train coming through D entered it. (On a layout, the
     * Block went to the train pulling away, and the other was lost.)
     */
    @Test
    public void testTrainThroughADarkBlockEntersBehindOnePullingAway() {
        Block[] b = line("Y", "P", "Q");
        Block[] w = line("W", "X");
        Block d = InstanceManager.getDefault(BlockManager.class).provideBlock("IBD");
        d.setUserName("D");
        join(w[1], d);
        join(d, b[2]);
        TrainRecord away = train("Away", 3, 0.4f, nanos);
        TrainRecord toward = train("Toward", 4, 0.4f, nanos);
        place(away, true, b[2]);
        occupy(b[1]);
        clear(b[2]);
        occupy(b[0]); // front into Y, rear still in P
        place(toward, true, w[0]);
        occupy(w[1]);
        clear(w[0]); // in X, come from W
        assertEquals(List.of(b[0], b[1]), away.getBlocks());
        assertEquals(List.of(w[1]), toward.getBlocks());

        occupy(b[2]);
        assertEquals(List.of(b[2], d, w[1]), toward.getBlocks(), "the train coming through D entered Q");
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_DIRECTION, toward.getReason(b[2]).getRule());
        assertEquals(Confidence.CONFIRMED, toward.getConfidence());
        assertEquals(List.of(b[0], b[1]), away.getBlocks(), "the one pulling away is where it was");
        assertEquals(Confidence.CONFIRMED, away.getConfidence());
    }

    /**
     * As on a layout: a train standing in Q's neighbour P, having come into
     * it from Q, with another backing towards Q from X through D, a Block
     * with no detector. Q went to the standing train, and the moving one was
     * lost in X.
     */
    @Test
    public void testTrainThroughADarkBlockEntersBehindOneStanding() {
        Block[] b = line("Q", "P");
        Block[] w = line("W", "X");
        Block d = InstanceManager.getDefault(BlockManager.class).provideBlock("IBD");
        d.setUserName("D");
        join(w[1], d);
        join(d, b[0]);
        TrainRecord standing = train("Standing", 3, 0.4f, nanos);
        TrainRecord backing = train("Backing", 4, 0.4f, nanos);
        place(standing, true, b[0]);
        occupy(b[1]);
        clear(b[0]); // in P, come from Q
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) standing).commanded(new TrainRecord.SpeedCommand(
                standing.getFirstRosterEntry().getDccLocoAddress(), 0f, true, false, nanos, java.time.Instant.now())));
        place(backing, true, w[0]);
        occupy(w[1]);
        clear(w[0]); // in X, come from W
        assertEquals(List.of(b[1]), standing.getBlocks());

        occupy(b[0]);
        assertEquals(List.of(b[0], d, w[1]), backing.getBlocks(), "the train coming through D entered Q");
        assertEquals(Confidence.CONFIRMED, backing.getConfidence());
        assertEquals(List.of(b[1]), standing.getBlocks(), "the standing one is where it was");
    }

    /**
     * As on a layout: a train lost from its record, kept in D, a Block with
     * no detector, and long since told to stop, while another train runs from
     * M through D into T. T went to the lost train, which is next to it, and
     * the moving one was lost too.
     */
    @Test
    public void testMovingTrainThroughADarkBlockBeatsOneKeptThere() {
        Block[] b = line("L", "M");
        Block t = block("T");
        Block d = InstanceManager.getDefault(BlockManager.class).provideBlock("IBD");
        d.setUserName("D");
        join(b[1], d);
        join(d, t);
        TrainRecord kept = train("Kept", 3, 0f, nanos - 60_000_000_000L);
        TrainRecord moving = train("Moving", 4, 0.4f, nanos);
        ThreadingUtil.runOnGUI(() -> kept.place(List.of(d), true));
        place(moving, true, b[0]);
        occupy(b[1]);
        clear(b[0]); // in M, come from L

        occupy(t);
        assertEquals(List.of(t, d, b[1]), moving.getBlocks(), "the moving train came through D into T");
        assertEquals(Confidence.CONFIRMED, moving.getConfidence());
        assertEquals(List.of(d), kept.getBlocks(), "the stopped one is where it was kept");
    }

    /**
     * As above, but the train coming through D may have reversed: which of
     * the two entered Q isn't known.
     */
    @Test
    public void testTrainThroughADarkBlockOrOnePullingAwayIsAmbiguous() {
        Block[] b = line("Y", "P", "Q");
        Block[] w = line("W", "X");
        Block d = InstanceManager.getDefault(BlockManager.class).provideBlock("IBD");
        d.setUserName("D");
        join(w[1], d);
        join(d, b[2]);
        TrainRecord away = train("Away", 3, 0.4f, nanos);
        TrainRecord toward = train("Toward", 4, null, 0); // its throttle isn't heard
        place(away, true, b[2]);
        occupy(b[1]);
        clear(b[2]);
        occupy(b[0]);
        place(toward, true, w[1]);

        occupy(b[2]);
        assertEquals(Confidence.AMBIGUOUS, away.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, toward.getConfidence());
    }

    @Test
    public void testOnlyTheTrainHeadingThereEntered() {
        // B is next to the front of the train behind, and to the rear of the one ahead
        Object[] f = following();
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[1];
        TrainRecord ahead = (TrainRecord) f[2];
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), behind.getBlocks(), "the train behind entered B");
        assertEquals(Confidence.CONFIRMED, behind.getConfidence());
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_DIRECTION, behind.getReason(b[1]).getRule());
        assertEquals(List.of(b[2]), ahead.getBlocks(), "the one ahead is where it was");
        assertEquals(Confidence.CONFIRMED, ahead.getConfidence(), "and not in doubt");
    }

    @Test
    public void testNotSettledByDirectionWhenTheOtherWasToldToReverse() {
        Object[] f = following();
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[1];
        TrainRecord ahead = (TrainRecord) f[2];
        jmri.LocoAddress a = Objects.requireNonNull(ahead.getFirstRosterEntry(), "roster entry").getDccLocoAddress();
        long t = nanos + 500_000_000L;
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) ahead).commanded(
                new TrainRecord.SpeedCommand(a, 0.4f, false, false, t, java.time.Instant.now())));
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, behind.getConfidence(), "the one ahead may have backed into B");
        assertEquals(Confidence.AMBIGUOUS, ahead.getConfidence());
    }

    /** The release of a train's lead loco at a time, after which every command to it is heard or not. */
    private static void released(TrainRecord r, long atNanos, boolean heardAfter) {
        jmri.LocoAddress a = Objects.requireNonNull(r.getFirstRosterEntry(), "roster entry").getDccLocoAddress();
        TrainRecord.SpeedCommand last = r.getLastCommand(a);
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) r).commanded(new TrainRecord.SpeedCommand(a,
                last == null ? 0f : last.getSpeedSetting(), last == null || last.isForward(), true, heardAfter,
                atNanos, java.time.Instant.now())));
    }

    @Test
    public void testSettledByDirectionAfterAReleaseWithEveryCabHeard() {
        // the train ahead was driven into C and its throttle released, as Dispatcher does when a run ends
        Object[] f = following();
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[1];
        TrainRecord ahead = (TrainRecord) f[2];
        released(ahead, nanos + 500_000_000L, true);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), behind.getBlocks(), "nothing heard since: the one ahead can't have reversed");
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_DIRECTION, behind.getReason(b[1]).getRule());
        assertEquals(Confidence.CONFIRMED, ahead.getConfidence());
    }

    @Test
    public void testNotSettledByDirectionAfterAReleaseNotEveryCabHeard() {
        Object[] f = following();
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[1];
        TrainRecord ahead = (TrainRecord) f[2];
        released(ahead, nanos + 500_000_000L, false);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, behind.getConfidence(), "a cab JMRI doesn't hear may have backed it into B");
        assertEquals(Confidence.AMBIGUOUS, ahead.getConfidence());
    }

    @Test
    public void testIsMovingAfterARelease() {
        TrainRecord r = train("T1", 3, 0f, 1_000_000_000L);
        released(r, 2_000_000_000L, true);
        assertEquals(Boolean.FALSE, isMoving(r, 40_000_000_000L), "still stopped: nothing heard");
        TrainRecord moving = train("T2", 4, 0.5f, 1_000_000_000L);
        released(moving, 2_000_000_000L, true);
        assertEquals(Boolean.TRUE, isMoving(moving, 40_000_000_000L), "still at its speed");
        TrainRecord unheard = train("T3", 5, 0f, 1_000_000_000L);
        released(unheard, 2_000_000_000L, false);
        assertEquals(null, isMoving(unheard, 40_000_000_000L), "a cab JMRI doesn't hear may have it");
    }

    @Test
    public void testStoppedOnceItsDecoderMomentumWouldHaveStoppedIt() {
        TrainRecord r = train("T1", 3, 0f, 1_000_000_000L);
        assertEquals(TrainRecordWatcher.STOPPED_AFTER_SECONDS, stoppedAfterSeconds(r),
                "no deceleration stored");
        assertEquals(null, isMoving(r, 6_000_000_000L), "stopped 5 s before: may still roll");
        DecoderMomentum.setForTesting(Objects.requireNonNull(r.getFirstRosterEntry()), 2.688); // CV4 = 3
        assertEquals(2.688 + TrainRecordWatcher.STOPPED_AFTER_MOMENTUM_MARGIN_SECONDS,
                stoppedAfterSeconds(r), 1e-9);
        assertEquals(null, isMoving(r, 4_000_000_000L), "3 s: not yet past its momentum");
        assertEquals(Boolean.FALSE, isMoving(r, 6_000_000_000L), "5 s: its decoder has stopped it");
    }

    @Test
    public void testStopTimeOfATrainIsItsSlowestLocos() {
        TrainRecord r = train("T1", 3, 0f, 1_000_000_000L);
        jmri.jmrit.roster.RosterEntry second = new jmri.jmrit.roster.RosterEntry();
        second.setId("T1b");
        second.setDccAddress("4");
        List<jmri.BasicRosterEntry> both = List.of(Objects.requireNonNull(r.getFirstRosterEntry()), second);
        ThreadingUtil.runOnLayout(() -> r.setRosterEntries(both));
        DecoderMomentum.setForTesting(both.get(0), 2.0);
        assertEquals(TrainRecordWatcher.STOPPED_AFTER_SECONDS, stoppedAfterSeconds(r),
                "one loco's deceleration not known");
        DecoderMomentum.setForTesting(second, 9.0);
        assertEquals(9.0 + TrainRecordWatcher.STOPPED_AFTER_MOMENTUM_MARGIN_SECONDS,
                stoppedAfterSeconds(r), 1e-9);
    }

    @Test
    public void testSettledByReservation() {
        // two trains both told to move, next to B from either side: Dispatcher has allocated B to Left
        Block[] b = line("A", "B", "C", "D");
        TrainRecord left = train("Left", 3, 0.4f, nanos);
        TrainRecord right = train("Right", 4, 0.4f, nanos);
        place(left, true, b[0]);
        place(right, true, b[2]);
        ThreadingUtil.runOnLayout(() -> {
            left.setReservedBlocks(Set.of(b[0], b[1]), true);
            right.setReservedBlocks(Set.of(b[2], b[3]), true);
        });
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), left.getBlocks(), "B was set aside for Left");
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_RESERVATION, left.getReason(b[1]).getRule());
        assertEquals(List.of(b[2]), right.getBlocks(), "Right, kept to C and D, is where it was");
        assertEquals(Confidence.CONFIRMED, right.getConfidence());
    }

    @Test
    public void testNotSettledByReservationWhenTheOtherIsntKeptToItsOwn() {
        // Right is driven by a person: it may have gone into B though B was set aside for Left
        Block[] b = line("A", "B", "C", "D");
        TrainRecord left = train("Left", 3, 0.4f, nanos);
        TrainRecord right = train("Right", 4, 0.4f, nanos);
        place(left, true, b[0]);
        place(right, true, b[2]);
        ThreadingUtil.runOnLayout(() -> {
            left.setReservedBlocks(Set.of(b[0], b[1]), true);
            right.setReservedBlocks(Set.of(b[2], b[3]), false);
        });
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());
    }

    @Test
    public void testLeftForABlockAlreadyShownOccupied() {
        // C shows occupied with no train to explain it (a fault); the train in B, told to move, leaves B towards it
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[2]);
        assertTrue(manager.getUnexplained().contains(b[2]), "C unexplained: no train next to it");
        occupy(b[1]);
        clear(b[0]);
        assertEquals(List.of(b[1]), r.getBlocks());
        clear(b[1]); // its front went on into C, already shown occupied, and now its rear has left B
        assertEquals(List.of(b[2]), r.getBlocks(), "the train is in C");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertEquals(TrainRecord.Reason.Rule.ENTERED_UNEXPLAINED, r.getReason(b[2]).getRule());
        assertFalse(manager.getUnexplained().contains(b[2]), "C explained by the train");
    }

    @Test
    public void testDetectorStuckBehindAShortTrain() {
        // A's detector sticks on after the train has left it; the train is shorter than B, so once B empties the
        // train can't be in A as well
        Block[] b = line("A", "B", "C", "D");
        for (Block x : b) {
            x.setLength(600);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 190.0));
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]); // A and B are still shown occupied: A is stuck on
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "left B, and A behind it");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "still seen in C");
        assertTrue(r.getHistory().stream().anyMatch(x -> x.getRule() == Rule.LEFT_STUCK_BEHIND && x.getBlock() == b[0]),
                "A left though still shown occupied");
        assertTrue(manager.getUnexplained().contains(b[0]), "A: occupied, with no train to explain it");
        occupy(b[3]);
        clear(b[2]);
        assertEquals(List.of(b[3]), r.getBlocks(), "followed on as usual");
        clear(b[0]); // the stuck detector clears at last
        assertFalse(manager.getUnexplained().contains(b[0]));
        assertEquals(List.of(b[3]), r.getBlocks());
    }

    /**
     * A train that runs in behind another into a Block the other is still in:
     * the Block already shows occupied, so the train is kept where it was when
     * that Block empties. Once the train ahead has left, with the Block still
     * occupied, the train kept behind is there.
     *
     * @param behindStopped true if the train behind was told to stop long
     *                      before its Block emptied
     * @return the Blocks, the train ahead and the train behind
     */
    private Object[] runInBehind(boolean behindStopped) {
        Block[] b = line("A", "B", "C", "D", "E");
        for (Block x : b) {
            x.setLength(600);
        }
        TrainRecord ahead = train("T1", 3, 0.4f, nanos);
        TrainRecord behind = train("T2", 4, behindStopped ? 0.0f : 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> {
            ahead.setLength(TrainRecord.LengthSource.ENTERED, 190.0);
            behind.setLength(TrainRecord.LengthSource.ENTERED, 190.0);
        });
        // both Blocks shown occupied before either train is placed, so that neither is taken to have entered the
        // other's Block
        occupy(b[2]);
        occupy(b[1]);
        ThreadingUtil.runOnLayout(() -> {
            ahead.place(List.of(b[2]), true);
            behind.place(List.of(b[1]), true);
        });
        clear(b[1]); // the train behind has gone on into C, already shown occupied by the train ahead
        assertEquals(List.of(b[1]), behind.getBlocks(), "not seen to go: kept in B");
        assertEquals(Confidence.ESTIMATED, behind.getConfidence());
        occupy(b[3]);
        occupy(b[4]);
        clear(b[3]); // the train ahead, shorter than D, has left D and C behind it, though C still shows occupied
        assertEquals(List.of(b[4]), ahead.getBlocks(), "the train ahead is in E");
        return new Object[]{b, ahead, behind};
    }

    @Test
    public void testATrainKeptBehindIsInTheBlockTheTrainAheadHasLeft() {
        Object[] f = runInBehind(false);
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[2];
        assertEquals(List.of(b[2]), behind.getBlocks(), "the train behind is in C");
        assertEquals(Confidence.CONFIRMED, behind.getConfidence());
        assertEquals(Rule.ENTERED_UNEXPLAINED, behind.getReason(b[2]).getRule());
        assertFalse(manager.getUnexplained().contains(b[2]), "C explained by it");
    }

    @Test
    public void testAStoppedTrainKeptBehindIsNotMovedOn() {
        Object[] f = runInBehind(true);
        Block[] b = (Block[]) f[0];
        TrainRecord behind = (TrainRecord) f[2];
        assertEquals(List.of(b[1]), behind.getBlocks(), "told to stop before B emptied: a drop-out, still kept in B");
        assertEquals(Confidence.ESTIMATED, behind.getConfidence());
        assertTrue(manager.getUnexplained().contains(b[2]), "C: occupied, with no train to explain it");
    }

    @Test
    public void testLongTrainKeptAcrossABlockThatEmpties() {
        // the train is longer than B, so B emptying is a drop-out: it can still be in A and C
        Block[] b = line("A", "B", "C");
        for (Block x : b) {
            x.setLength(600);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 900.0));
        r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "kept in all three");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        assertFalse(manager.getUnexplained().contains(b[0]));
    }

    @Test
    public void testLeftPastABlockWhoseDetectorMissedIt() {
        // D shows occupied with no train to explain it; C's detector doesn't see the train pass (a dead spot, or a
        // failed detector), so the train in B, told to move, leaves B and is next seen in D
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        assertEquals(List.of(b[1]), r.getBlocks());
        occupy(b[3]);
        assertTrue(manager.getUnexplained().contains(b[3]), "D unexplained: no train next to it");
        clear(b[1]);
        assertEquals(List.of(b[3]), r.getBlocks(), "the train is in D, not kept in B");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        TrainRecord.Reason reason = Objects.requireNonNull(r.getReason(b[3]), "reason");
        assertEquals(Rule.ENTERED_UNEXPLAINED_BEYOND, reason.getRule());
        assertEquals(b[1], reason.getFrom(), "it left B");
        assertEquals(List.of(b[2]), reason.getThrough(), "through C, whose detector didn't see it");
        assertEquals(b[2], last(r).getFrom(), "its trail has it come into D from C");
        assertFalse(manager.getUnexplained().contains(b[3]), "D explained by the train");
        occupy(b[4]);
        clear(b[3]);
        assertEquals(List.of(b[4]), r.getBlocks(), "followed on from D as usual");
        assertEquals(Rule.ENTERED, Objects.requireNonNull(r.getReason(b[4]), "reason").getRule());
    }

    @Test
    public void testStoppedTrainKeptWhenItsBlockEmptiesTwoShortOfAnUnexplainedOne() {
        Block[] b = line("B", "C", "D");
        place(manager.newRecord("Elsewhere"), true, block("E")); // a train placed, so occupancy is followed
        TrainRecord r = train("T1", 3, 0f, nanos - 60_000_000_000L);
        occupy(b[2]); // shown occupied before the train is placed
        place(r, true, b[0]);
        assertTrue(manager.getUnexplained().contains(b[2]), "D unexplained");
        clear(b[0]);
        assertEquals(List.of(b[0]), r.getBlocks(), "told to stop long ago: a drop-out, kept in B");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    @Test
    public void testNotTakenPastAnUnseenBlockWhenTwoWaysLeadToUnexplainedOnes() {
        // from B, C1 leads to D1 and C2 to D2, both shown occupied with no train to explain them: which isn't known
        Block[] b = line("A", "B", "C1", "D1");
        Block[] other = line("C2", "D2");
        join(b[1], other[0]);
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[3]);
        occupy(other[1]);
        clear(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "kept in B");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        assertTrue(manager.getUnexplained().contains(b[3]), "D1 still unexplained");
        assertTrue(manager.getUnexplained().contains(other[1]), "D2 still unexplained");
    }

    @Test
    public void testStoppedTrainKeptWhenItsBlockEmptiesNextToAnUnexplainedOne() {
        Block[] b = line("A", "B", "C");
        place(manager.newRecord("Elsewhere"), true, block("D")); // a train placed, so occupancy is followed
        TrainRecord r = train("T1", 3, 0f, nanos - 60_000_000_000L);
        occupy(b[2]); // shown occupied before the train is placed next to it
        place(r, true, b[1]);
        assertTrue(manager.getUnexplained().contains(b[2]), "C unexplained");
        clear(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "told to stop long ago: a drop-out, kept in B");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    @Test
    public void testTrainBehindEntersTheBlockAMissedTrainWasKeptIn() {
        // T1 went on from C into D unseen (D's detector missed it), so it was kept in C; T2, following, now enters C
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t2, true, b[0]);
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[1]);
        occupy(b[2]);
        clear(b[1]);
        clear(b[2]);
        assertEquals(List.of(b[2]), t1.getBlocks(), "kept in C");
        assertEquals(Confidence.ESTIMATED, t1.getConfidence());
        occupy(b[1]);
        clear(b[0]);
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1]), t2.getBlocks(), "the train behind, told to move, entered C");
        assertEquals(Confidence.ESTIMATED, t1.getConfidence(), "not seen again: T2 may have come in");
    }

    @Test
    public void testFollowedPastAMissedDetectorAfterItsBlockEmptied() {
        // a short train: its rear leaves B before its front reaches D, and C's detector misses it
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        clear(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "kept in B");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        occupy(b[3]);
        assertEquals(List.of(b[3]), r.getBlocks(), "taken past C into D");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertEquals(Rule.ENTERED_UNEXPLAINED_BEYOND, Objects.requireNonNull(r.getReason(b[3]), "reason").getRule());
        assertFalse(manager.getUnexplained().contains(b[3]));
    }

    @Test
    public void testTrainAheadNotTakenToBackIntoABlockAMissedTrainReached() {
        // T2 has gone on from D into E; T1, in B, runs into C unseen and its front reaches D while B still shows
        // it. D is behind T2, which wasn't told to reverse: T1 came in, not T2 backing up
        Block[] b = line("A", "B", "C", "D", "E", "F");
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t2, true, b[3]);
        occupy(b[4]);
        clear(b[3]);
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[3]);
        assertEquals(List.of(b[4]), t2.getBlocks(), "T2 not taken back into D");
        clear(b[1]);
        assertEquals(List.of(b[3]), t1.getBlocks(), "T1 taken past C once B emptied");
    }

    @Test
    public void testBlockLostForAMomentIsNotEnteredByATrainInItsWay() {
        // T2 has backed out of C into D, and T1 has come in to C from the other side. C's detector loses T1 for a
        // moment, while T2 is told to come back: T1 could only have gone into D, where T2 is, so it is still in C
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord t2 = train("T2", 4, null, nanos);
        place(t2, true, b[2]);
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        command(t2, 0.4f, false);
        occupy(b[3]);
        clear(b[2]);
        assertEquals(List.of(b[3]), t2.getBlocks(), "backed into D");
        occupy(b[1]);
        clear(b[0]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2]), t1.getBlocks());
        command(t2, 0.4f, true);
        clear(b[2]);
        assertEquals(Confidence.ESTIMATED, t1.getConfidence());
        occupy(b[2]);
        assertEquals(List.of(b[3]), t2.getBlocks(), "still only in D");
        assertEquals(List.of(b[2]), t1.getBlocks());
        assertEquals(Confidence.CONFIRMED, t1.getConfidence());
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    public void testPointsBeyondABlockLostForAMoment(boolean ledThere) {
        // as above, with a turnout in C that led to D, or another way, when C's detector lost T1: if another way, T1
        // may have gone by it, and T2 come in since. A turnout's changes are timed by the real clock: the last of
        // them is before C is lost, or after
        nanos = System.nanoTime() - (ledThere ? 0 : 9_000_000_000L);
        Block[] b = line("B", "C", "D");
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(ledThere ? Turnout.CLOSED : Turnout.THROWN));
        b[1].getPaths().stream().filter(x -> x.getBlock() == b[2]).findFirst().orElseThrow()
                .addSetting(new BeanSetting(t, Turnout.CLOSED));
        TrainRecord t2 = train("T2", 4, null, nanos);
        place(t2, true, b[2]);
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        assertEquals(List.of(b[1]), t1.getBlocks());
        command(t2, 0.4f, true);
        clear(b[1]);
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(Turnout.CLOSED));
        occupy(b[1]);
        assertEquals(!ledThere, t2.getBlocks().contains(b[1]), "T2 taken to have come in");
        assertEquals(ledThere ? Confidence.CONFIRMED : Confidence.ESTIMATED, t1.getConfidence());
    }

    @Test
    public void testRearSeenAgainIsNotAReversal() {
        // the Block the rear has just left shows occupied for a moment: the rear is seen there, the front still leads
        Block[] b = line("E", "F", "G", "H");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks());
        occupy(b[1]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "F at the rear, G still the front");
        assertEquals(End.FRONT, r.getLeadingEnd(), "still front first");
        clear(b[1]);
        occupy(b[3]);
        assertEquals(List.of(b[3], b[2]), r.getBlocks(), "on into H at the front");
    }

    @Test
    public void testFrontBlockEmptyingUnderARunningTrainIsADropOut() {
        // T1, told to run forward, enters G from F; a second later G empties while F still shows the rear: G's
        // detector has dropped out. T1 is kept in G, and seen again when G shows occupied, without entering it again
        Block[] b = line("E", "F", "G", "H");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        long entered = occupy(b[2]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks());
        clear(b[2]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "kept in G");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        assertEquals(TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT, r.getConfidenceReason().getRule());
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "the rear has left F");
        occupy(b[2]);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "seen again");
        assertSame(b[2], last(r).getBlock());
        assertEquals(entered, last(r).getTimeNanos(), "still from when it entered G");
        assertEquals(2, r.getTrail().size(), "F, then G once");
        occupy(b[3]);
        assertEquals(List.of(b[3], b[2]), r.getBlocks(), "on into H");
    }

    @Test
    public void testATrainThatBacksAwayIsNotLeftInABlockAheadThatShowedOccupied() {
        // T1, in F and G and told to run on, has H ahead show occupied for a second with nothing there: it is taken
        // into H, and kept there as if H's detector had dropped out. It then backs off G: it is in F, where it is
        // seen, not in H
        Block[] b = line("E", "F", "G", "H");
        for (Block x : b) {
            x.setLength(1000);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 600.0));
        place(r, true, b[1]);
        occupy(b[2]);
        occupy(b[3]);
        clear(b[3]);
        assertEquals(List.of(b[3], b[2], b[1]), r.getBlocks(), "kept in H");
        command(r, 0f, true);
        command(r, 0.4f, false);
        clear(b[2]);
        assertEquals(List.of(b[1]), r.getBlocks(), "backed off G into F");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        occupy(b[0]);
        clear(b[1]);
        assertEquals(List.of(b[0]), r.getBlocks(), "and on back into E");
    }

    @Test
    public void testATrainStillToldToRunOnIsKeptAheadOfABlockThatEmpties() {
        // as above, but T1 is still told to run on: G emptying is its rear leaving G, though F shows occupied
        Block[] b = line("E", "F", "G", "H");
        for (Block x : b) {
            x.setLength(1000);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 600.0));
        place(r, true, b[1]);
        occupy(b[2]);
        occupy(b[3]);
        clear(b[3]);
        clear(b[2]);
        assertEquals(List.of(b[3]), r.getBlocks(), "on in H, not seen");
    }

    /** A speed command to a train's lead loco now. */
    private void command(TrainRecord r, float speed, boolean forward) {
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) r).commanded(new TrainRecord.SpeedCommand(
                r.getFirstRosterEntry().getDccLocoAddress(), speed, forward, false, nanos, java.time.Instant.now())));
    }

    @Test
    public void testFrontBlockEmptyingIsTimedFromTheSensorsReport() {
        // G's sensor reports inactive a quarter of a second after T1 entered G, under the time a drop-out takes, and
        // its delay to inactive holds G occupied a while longer: G was shown occupied for a moment, and T1 has left it
        Block[] b = line("E", "F", "G");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        occupy(b[2]);
        Sensor g = sensor(b[2]);
        g.setUseDefaultTimerSettings(false);
        g.setSensorDebounceGoingInActiveTimer(1500);
        set(g, Sensor.INACTIVE, 250_000_000L);
        JUnitUtil.waitFor(() -> g.getKnownState() == Sensor.INACTIVE, "G reported inactive after its delay");
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b[1])), "left G");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    /** A train told to run forward at 0.5, 200 mm/s by its lead loco's speed profile. */
    private TrainRecord profiled(String name, int address) {
        TrainRecord r = manager.newRecord(name);
        RosterEntry entry = new RosterEntry();
        entry.setId(name);
        entry.setDccAddress(Integer.toString(address));
        jmri.jmrit.roster.RosterSpeedProfile profile = new jmri.jmrit.roster.RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        ThreadingUtil.runOnLayout(() -> r.insertFirstRosterEntry(entry));
        command(r, 0.5f, true);
        return r;
    }

    @Test
    public void testFrontBlockEmptyingAtOnceIsADropOutWhereTheTrainShouldHaveReachedIt() {
        // T1 runs at 200 mm/s through F, 1000 mm long, and G shows occupied five seconds after it entered F, as it
        // should. G empties a quarter of a second later, F still showing the rear: T1 is in G, its detector dropped out
        Block[] b = line("E", "F", "G", "H");
        for (Block x : b) {
            x.setLength(1000);
        }
        TrainRecord r = profiled("T1", 3);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        set(sensor(b[2]), Sensor.ACTIVE, 4_000_000_000L);
        assertEquals(List.of(b[2], b[1]), r.getBlocks());
        set(sensor(b[2]), Sensor.INACTIVE, 250_000_000L);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "kept in G");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "the rear has left F");
        occupy(b[3]);
        assertEquals(List.of(b[3]), r.getBlocks(), "on into H");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testFrontBlockEmptyingAtOnceIsLeftWhereTheTrainCantHaveReachedIt() {
        // as above, but G shows occupied a second after T1 entered F: T1 is 200 mm into F, and has 800 mm to go
        Block[] b = line("E", "F", "G", "H");
        for (Block x : b) {
            x.setLength(1000);
        }
        TrainRecord r = profiled("T1", 3);
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        set(sensor(b[2]), Sensor.INACTIVE, 250_000_000L);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "G was shown occupied for a moment: it is still in F");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testFrontSeenPastABlockThatDidntSeeItWithTheRearStillBehind() {
        // T1 runs at 200 mm/s through F, 1000 mm, and G, 250 mm, whose detector doesn't see it: H shows occupied when
        // T1 should get there, with F still showing its rear. It stands across the three
        Block[] b = line("E", "F", "G", "H", "I");
        for (Block x : b) {
            x.setLength(x == b[2] ? 250 : 1000);
        }
        TrainRecord r = profiled("T1", 3);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        set(sensor(b[3]), Sensor.ACTIVE, 5_250_000_000L);
        assertEquals(List.of(b[3], b[2], b[1]), r.getBlocks());
        assertEquals(End.FRONT, r.getLeadingEnd());
        assertEquals(Rule.ENTERED_UNEXPLAINED_BEYOND, r.getReason(b[3]).getRule());
        occupy(b[2]); // G's detector reports it after all, late
        assertEquals(List.of(b[3], b[2], b[1]), r.getBlocks(), "in the middle of it");
        clear(b[1]);
        assertEquals(List.of(b[3], b[2]), r.getBlocks(), "the rear has left F");
        clear(b[2]);
        assertEquals(List.of(b[3]), r.getBlocks());
        occupy(b[4]);
        assertEquals(List.of(b[4], b[3]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testABlockBeyondOccupiedTooSoonIsNotTheTrain() {
        // as above, but H shows occupied a second after T1 entered F, or T1 has been told to stop: T1 isn't in H
        Block[] b = line("E", "F", "G", "H");
        for (Block x : b) {
            x.setLength(x == b[2] ? 250 : 1000);
        }
        TrainRecord r = profiled("T1", 3);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[3]);
        assertEquals(List.of(b[1]), r.getBlocks());
        clear(b[3]);
        command(r, 0f, true);
        set(sensor(b[3]), Sensor.ACTIVE, 60_000_000_000L);
        assertEquals(List.of(b[1]), r.getBlocks());
    }

    @Test
    public void testATrainPutDownBesideAnotherIsNotTheOtherMovingOn() {
        // nothing is known of what drives T1, standing in B: when C shows occupied T1 is taken to have entered it. Then
        // T2 is said to be in C: it was T2, put down there
        Block[] b = line("A", "B", "C", "D");
        TrainRecord t1 = manager.newRecord("T1");
        place(t1, true, b[1]);
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1]), t1.getBlocks(), "no other train could have entered C");
        TrainRecord t2 = manager.newRecord("T2");
        ThreadingUtil.runOnLayout(() -> t2.place(List.of(b[2]), true));
        assertEquals(List.of(b[1]), t1.getBlocks(), "T1 is where it was");
        assertEquals(Confidence.CONFIRMED, t1.getConfidence());
        assertEquals(Rule.AMBIGUITY_CLEARED, t1.getConfidenceReason().getRule(), "no longer for having entered C");
        assertNull(t1.getLeadingEnd(), "and hasn't been seen to move");
        assertEquals(1, t1.getTrail().size());
        occupy(b[3]);
        clear(b[2]);
        assertEquals(List.of(b[3]), t2.getBlocks(), "T2 moves on");
        assertEquals(List.of(b[1]), t1.getBlocks());
    }

    @Test
    public void testATrainPutDownBetweenTwoOthers() {
        Block[] b = line("A", "B", "C");
        TrainRecord t1 = manager.newRecord("T1");
        place(t1, false, b[0]);
        TrainRecord t3 = manager.newRecord("T3");
        place(t3, false, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, t1.getConfidence(), "either could have entered B");
        TrainRecord t2 = manager.newRecord("T2");
        ThreadingUtil.runOnLayout(() -> t2.place(List.of(b[1]), true, Rule.PLACED_BY_OPERATOR));
        assertEquals(List.of(b[1]), t2.getBlocks());
        assertEquals(List.of(b[0]), t1.getBlocks());
        assertEquals(Confidence.CONFIRMED, t1.getConfidence(), "neither did");
        assertEquals(List.of(b[2]), t3.getBlocks());
        assertEquals(Confidence.CONFIRMED, t3.getConfidence());
    }

    @Test
    public void testATrainPutDownBesideAnotherNamedByTheBlocksValue() {
        Block[] b = line("A", "B", "C");
        TrainRecord t1 = manager.newRecord("T1");
        place(t1, true, b[0]);
        TrainRecord t2 = manager.newRecord("T2");
        occupy(b[1]);
        ThreadingUtil.runOnLayout(() -> b[1].setValue("T2"));
        assertEquals(List.of(b[1]), t2.getBlocks());
        assertEquals(List.of(b[0]), t1.getBlocks(), "it was T2, not T1 moving on");
    }

    @Test
    public void testATrainKnownToBeRunningKeepsTheBlockItEnteredWhenAnotherIsPutThere() {
        Block[] b = line("A", "B", "C");
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        occupy(b[1]);
        TrainRecord t2 = manager.newRecord("T2");
        ThreadingUtil.runOnLayout(() -> t2.place(List.of(b[1]), true));
        assertEquals(List.of(b[1], b[0]), t1.getBlocks(), "it was told to run on into B");
    }

    @Test
    public void testATrainSeenToMoveKeepsTheBlockItEnteredWhenAnotherIsPutThere() {
        // nothing is known of what drives T1, but it has come from A through B into C and stands across the two: T2,
        // put down in C beside it, doesn't make that wrong
        Block[] b = line("A", "B", "C", "D");
        TrainRecord t1 = manager.newRecord("T1");
        place(t1, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[2]);
        TrainRecord t2 = manager.newRecord("T2");
        ThreadingUtil.runOnLayout(() -> t2.place(List.of(b[2]), true, Rule.PLACED_BY_OPERATOR));
        assertEquals(List.of(b[2], b[1]), t1.getBlocks());
        assertEquals(End.FRONT, t1.getLeadingEnd());
    }

    @Test
    public void testIntoABlockOccupiedSinceBeforeAnyTrainWasPlaced() {
        // the train stands across A and B when it is placed in A, the Block its rear is in. A empties: it is in B, or
        // B holds stock and it has gone the other way. Then C, the Block after B, shows it
        Block[] b = line("A", "B", "C");
        occupy(b[1]);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        assertEquals(List.of(b[0]), r.getBlocks());
        clear(b[0]);
        assertEquals(Confidence.ESTIMATED, r.getConfidence(), "not known yet");
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "it came through B");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertEquals(End.FRONT, r.getLeadingEnd());
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks());
    }

    @Test
    public void testThroughABlockOccupiedSinceBeforeAnyTrainWasPlacedWhileStillInTheOneBehind() {
        // as above, a longer train: its front reaches C while its rear is still in A
        Block[] b = line("A", "B", "C", "D");
        occupy(b[1]);
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[2]);
        assertEquals(List.of(b[0]), r.getBlocks(), "C may be another's");
        clear(b[0]);
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "it has left A, and nothing else explains C");
        assertEquals(End.FRONT, r.getLeadingEnd());
        occupy(b[3]);
        clear(b[1]);
        assertEquals(List.of(b[3], b[2]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testLeavingStockBehind() {
        // stock no train explains stands in A. T1, placed in B beside it, drives off, and leaves B before C sees it:
        // it hasn't gone into A
        Block[] b = line("A", "B", "C");
        occupy(b[0]);
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        clear(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "not seen anywhere");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
        occupy(b[2]);
        assertEquals(List.of(b[2]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testDropOutBesideStock() {
        // T1 runs up to stock no train explains, standing in C, and B loses it for a moment: it is still in B
        Block[] b = line("A", "B", "C");
        occupy(b[2]);
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        clear(b[1]);
        occupy(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        command(r, 0.4f, false);
        occupy(b[0]);
        clear(b[1]);
        assertEquals(List.of(b[0]), r.getBlocks(), "and back to A");
    }

    @Test
    public void testRoundACircuitOfTwoBlocks() {
        // A and B join at both ends: the train goes round and round, its front always leading
        Block a = block("A");
        Block b = block("B");
        join(a, b);
        join(a, b);
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, a);
        for (int lap = 0; lap < 3; lap++) {
            occupy(b);
            assertEquals(List.of(b, a), r.getBlocks(), "its front in B");
            assertEquals(End.FRONT, last(r).getEnd());
            assertEquals(End.FRONT, r.getLeadingEnd());
            clear(a);
            occupy(a);
            assertEquals(List.of(a, b), r.getBlocks(), "round to A, front first");
            assertEquals(End.FRONT, last(r).getEnd());
            assertEquals(End.FRONT, r.getLeadingEnd());
            clear(b);
        }
        // the Block its rear has just left shows occupied for a moment: its rear is seen there again
        assertEquals(List.of(a), r.getBlocks());
        set(sensor(b), Sensor.ACTIVE, 100_000_000L);
        assertEquals(List.of(a, b), r.getBlocks(), "its rear in B");
        assertEquals(End.FRONT, r.getLeadingEnd());
        assertEquals(End.REAR, last(r).getEnd());
        clear(b);
        // told to turn back, it goes back out the way it came in
        command(r, 0.4f, false);
        occupy(b);
        assertEquals(List.of(a, b), r.getBlocks(), "backed into B");
        assertEquals(End.REAR, r.getLeadingEnd());
    }

    @Test
    public void testThroughAReversingLoopThatIsOneBlock() {
        // the loop's two ends join T, by its turnout closed and thrown; nothing is known of what drives the train
        Block[] b = line("A", "T");
        Block loop = block("LOOP");
        Turnout points = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        points.setCommandedState(Turnout.CLOSED);
        for (int state : new int[]{Turnout.CLOSED, Turnout.THROWN}) {
            Path in = new Path(loop, 0, 0);
            in.addSetting(new BeanSetting(points, "IT1", state));
            b[1].addPath(in);
            loop.addPath(new Path(b[1], 0, 0));
        }
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(loop);
        clear(b[1]);
        assertEquals(List.of(loop), r.getBlocks());
        ThreadingUtil.runOnLayout(() -> points.setCommandedState(Turnout.THROWN));
        nanos = System.nanoTime() + TurnoutTimes.NO_FEEDBACK_TRAVEL_NANOS; // once they have moved
        occupy(b[1]);
        assertEquals(List.of(b[1], loop), r.getBlocks(), "round the loop: its front in T");
        assertEquals(End.FRONT, r.getLeadingEnd());
        clear(loop);
        occupy(b[0]);
        assertEquals(List.of(b[0], b[1]), r.getBlocks(), "and out the way it came, front first");
        assertEquals(End.FRONT, r.getLeadingEnd());
    }

    @Test
    public void testBackOutOfAReversingLoopThatIsOneBlock() {
        // as above, but the points aren't moved: it has come back out as it went in
        Block[] b = line("A", "T");
        Block loop = block("LOOP");
        Turnout points = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        points.setCommandedState(Turnout.CLOSED);
        for (int state : new int[]{Turnout.CLOSED, Turnout.THROWN}) {
            Path in = new Path(loop, 0, 0);
            in.addSetting(new BeanSetting(points, "IT1", state));
            b[1].addPath(in);
            loop.addPath(new Path(b[1], 0, 0));
        }
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(loop);
        clear(b[1]);
        occupy(b[1]);
        assertEquals(List.of(loop, b[1]), r.getBlocks(), "its rear in T");
        assertEquals(End.REAR, r.getLeadingEnd());
    }

    @Test
    public void testJoinedAtBothEnds() {
        Block a = block("A");
        Block b = block("B");
        Block c = block("C");
        join(a, b);
        assertFalse(TrainRecordWatcher.isJoinedAtBothEnds(a, b), "at one end");
        join(a, b);
        assertTrue(TrainRecordWatcher.isJoinedAtBothEnds(a, b));
        join(a, c); // both legs of a turnout into B, say, and on into C
        assertFalse(TrainRecordWatcher.isJoinedAtBothEnds(a, b), "not known to be at both ends");
        assertTrue(TrainRecordWatcher.isJoinedAtBothEnds(b, a));
        Block d = block("D");
        d.addPath(new Path(a, Path.EAST, Path.WEST));
        d.addPath(new Path(a, Path.WEST, Path.EAST));
        d.addPath(new Path(c, Path.WEST, Path.EAST));
        assertTrue(TrainRecordWatcher.isJoinedAtBothEnds(d, a), "one path east, one west");
    }

    @Test
    public void testTwoTrainsDrivenOffOneBehindTheOther() {
        // T1 in B and T2 in D, both just put down, are told to run forward: C, between them, shows occupied, and
        // nothing says which way either goes. Then T2 enters E: it is going away from C, so T1 is what entered it
        Block[] b = line("A", "B", "C", "D", "E", "F");
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t1, true, b[1]);
        place(t2, true, b[3]);
        long entered = occupy(b[2]);
        assertEquals(Confidence.AMBIGUOUS, t1.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, t2.getConfidence());
        occupy(b[4]);
        assertEquals(List.of(b[4], b[3]), t2.getBlocks());
        assertEquals(Confidence.CONFIRMED, t2.getConfidence());
        assertEquals(List.of(b[2], b[1]), t1.getBlocks(), "T1 is what entered C");
        assertEquals(Confidence.CONFIRMED, t1.getConfidence());
        assertEquals(entered, last(t1).getTimeNanos(), "when C showed occupied");
        assertEquals(TrainRecord.Reason.Rule.SETTLED_BY_DIRECTION, t1.getReason(b[2]).getRule());
    }

    @Test
    public void testNotSettledByWayGoneOnAStandingTrain() {
        // T1 was told to stop long before, and T2 only just before C showed occupied, so it may still be rolling: T2
        // rolling on away from C doesn't put T1 there
        Block[] b = line("A", "B", "C", "D", "E", "F");
        TrainRecord t1 = train("T1", 3, 0f, nanos - 60_000_000_000L);
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t1, true, b[1]);
        place(t2, true, b[3]);
        command(t2, 0f, true);
        occupy(b[2]);
        assertEquals(Confidence.AMBIGUOUS, t1.getConfidence());
        occupy(b[4]);
        assertEquals(List.of(b[1]), t1.getBlocks(), "still where it stands");
    }

    @Test
    public void testNotSettledByWayGoneWhereTheOtherTurnedBack() {
        // as above, but T2 was told to turn back after C showed occupied: it may have been in C, and gone on into E
        Block[] b = line("A", "B", "C", "D", "E", "F");
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t1, true, b[1]);
        place(t2, true, b[3]);
        occupy(b[2]);
        nanos += 500_000_000L;
        command(t2, 0.4f, false);
        occupy(b[4]);
        assertEquals(List.of(b[1]), t1.getBlocks());
        assertEquals(Confidence.AMBIGUOUS, t1.getConfidence());
    }

    @Test
    public void testFrontBlockEmptyingUnderAStoppedTrainIsLeft() {
        // T1 was told to stop long ago: G emptying is the front leaving it, as before
        Block[] b = line("E", "F", "G");
        TrainRecord r = train("T1", 3, 0f, nanos);
        place(r, true, b[1]);
        occupy(b[2]);
        nanos += (long) (TrainRecordWatcher.STOPPED_AFTER_SECONDS * 1e9);
        clear(b[2]);
        assertEquals(List.of(b[1]), r.getBlocks(), "left G");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testBlockAheadShownOccupiedForAMomentLeavesTheDirectionKnown() {
        // H, ahead of T1 in G, shows occupied for a moment, less than a drop-out under T1 would take; then F, behind
        // T1 and ahead of T2 in E, goes occupied: T2 entered it, T1 still heading away from it
        Block[] b = line("D", "E", "F", "G", "H");
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[2]);
        occupy(b[3]);
        clear(b[2]);
        occupy(b[4]);
        set(sensor(b[4]), Sensor.INACTIVE, (long) (TrainRecordWatcher.IN_FOR_DROP_OUT_SECONDS * 1e9) / 2);
        assertEquals(List.of(b[3]), t1.getBlocks());
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t2, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1]), t2.getBlocks(), "T2 entered F");
        assertEquals(List.of(b[3]), t1.getBlocks());
        assertEquals(Confidence.CONFIRMED, t1.getConfidence());
    }

    @Test
    public void testEmptyBlocksLeftWhenTheRearLeavesBeyondThem() {
        // F flickers on behind T1 in H and G; G then empties (kept: F still shows), then F: T1 left both
        Block[] b = line("F", "G", "H", "A");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[1]);
        occupy(b[2]);
        clear(b[0]);
        occupy(b[0]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "kept in G while F shows occupied");
        clear(b[0]);
        assertEquals(List.of(b[2]), r.getBlocks(), "left F and G");
    }

    @Test
    public void testIsMovingAfterAnEmergencyStop() {
        TrainRecord r = train("T1", 3, -1f, 1_000_000_000L);
        assertEquals(null, isMoving(r, 2_000_000_000L), "1 s after an emergency stop: may still roll");
        assertEquals(Boolean.FALSE, isMoving(r,
                1_000_000_000L + (long) (TrainRecordWatcher.STOPPED_AFTER_EMERGENCY_SECONDS * 1e9)),
                "stopped once the emergency stop time has passed, whatever its decoder's deceleration");
        assertEquals(TrainRecordWatcher.STOPPED_AFTER_SECONDS,
                stoppedAfterSeconds(manager.newRecord("No locos")), 1e-9,
                "a train with no roster entries: the usual time");
    }

    @Test
    public void testOfTwoTrainsTheOneWhoseFrontFacesTheBlockEntered() {
        // T1 is in B and A, front in B; T2 came from C into D. C goes occupied: both are next to it and both were
        // told to move, but only T1's front faces C; T2 has C behind it
        Block[] b = line("A", "B", "C", "D", "E");
        TrainRecord t2 = train("T2", 4, 0.4f, nanos);
        place(t2, true, b[2]);
        occupy(b[3]);
        clear(b[2]);
        assertEquals(List.of(b[3]), t2.getBlocks());
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), t1.getBlocks(), "T1 in B and A, front in B");
        occupy(b[2]);
        assertEquals(List.of(b[2], b[1], b[0]), t1.getBlocks(), "T1 entered C");
        assertEquals(Rule.SETTLED_BY_DIRECTION, Objects.requireNonNull(t1.getReason(b[2]), "reason").getRule());
        assertEquals(List.of(b[3]), t2.getBlocks(), "T2 is where it was");
        assertEquals(Confidence.CONFIRMED, t2.getConfidence());
    }

    @Test
    public void testNotTakenPastAnUnseenBlockThatIsUntrusted() {
        // C's detector is marked stuck (untrusted): it says nothing about whether the train passed, so the train
        // isn't taken past it to D
        Block[] b = line("A", "B", "C", "D");
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        place(r, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        ThreadingUtil.runOnLayout(() -> manager.setUntrusted(b[2], true));
        occupy(b[3]);
        assertTrue(manager.getUnexplained().contains(b[3]), "D unexplained");
        clear(b[1]);
        assertEquals(List.of(b[1]), r.getBlocks(), "kept in B");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    @Test
    public void testNotTakenPastABlockWhereAnotherTrainStands() {
        // T2 stands in C; T1 comes into B. When B empties T1 may have run up behind T2, so it isn't taken through
        // C to D, though D is occupied with no train to explain it
        Block[] b = line("A", "B", "C", "D");
        TrainRecord t2 = train("T2", 4, 0f, nanos - 60_000_000_000L);
        place(t2, true, b[2]);
        TrainRecord t1 = train("T1", 3, 0.4f, nanos);
        place(t1, true, b[0]);
        occupy(b[1]);
        clear(b[0]);
        assertEquals(List.of(b[1]), t1.getBlocks());
        occupy(b[3]); // next to C, where T2 stands: T2 may have entered it
        clear(b[1]);
        assertFalse(t1.getBlocks().contains(b[3]), "T1 not taken through C into D: " + t1.getBlocks());
    }

    @Test
    public void testStuckDetectorThatIsUntrustedIsNotReportedAgain() {
        Block[] b = line("A", "B", "C");
        for (Block x : b) {
            x.setLength(600);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        ThreadingUtil.runOnLayout(() -> r.setLength(TrainRecord.LengthSource.ENTERED, 190.0));
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        ThreadingUtil.runOnLayout(() -> manager.setUntrusted(b[0], true)); // already marked stuck
        clear(b[1]);
        assertEquals(List.of(b[2]), r.getBlocks(), "left B and A");
        assertFalse(manager.getUnexplained().contains(b[0]), "A is already known to be stuck: not listed again");
    }

    @Test
    public void testTrainOfNoKnownLengthKeptAcrossABlockThatEmpties() {
        Block[] b = line("A", "B", "C");
        for (Block x : b) {
            x.setLength(600);
        }
        TrainRecord r = train("T1", 3, 0.4f, nanos);
        r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
        place(r, true, b[0]);
        occupy(b[1]);
        occupy(b[2]);
        clear(b[1]);
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks(), "no length: it may be long enough to be in all three");
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    @Test
    public void testIsMoving() {
        TrainRecord r = train("T1", 3, 0f, 1_000_000_000L);
        assertEquals(null, isMoving(r, 10_000_000_000L), "stopped 9 s before: may still roll");
        assertEquals(Boolean.FALSE, isMoving(r, 40_000_000_000L), "stopped 39 s before");
        assertEquals(null, isMoving(r, 500_000_000L), "no command before then");
        TrainRecord none = train("T2", 4, null, 0);
        assertEquals(null, isMoving(none, 40_000_000_000L), "no commands at all");
    }

    @Test
    public void testTwoTrainsAmbiguousThenSettledByValue() {
        Block[] b = line("A", "B", "C");
        TrainRecord left = manager.newRecord("Left");
        TrainRecord right = manager.newRecord("Right");
        place(left, true, b[0]);
        place(right, true, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "either could have entered B");
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());
        assertEquals(List.of(b[0]), left.getBlocks(), "nothing added while it isn't known");
        ThreadingUtil.runOnLayout(() -> b[1].setValue("Right"));
        assertEquals(List.of(b[1], b[2]), right.getBlocks(), "the value says which");
        assertEquals(Confidence.CONFIRMED, right.getConfidence());
        assertEquals(Confidence.CONFIRMED, left.getConfidence(), "the other is as it was");
        assertEquals(List.of(b[0]), left.getBlocks());
    }

    @Test
    public void testAmbiguityEndsWhenBlockEmpties() {
        Block[] b = line("A", "B", "C");
        TrainRecord left = manager.newRecord("Left");
        TrainRecord right = manager.newRecord("Right");
        place(left, true, b[0]);
        place(right, true, b[2]);
        occupy(b[1]);
        clear(b[1]);
        assertEquals(Confidence.CONFIRMED, left.getConfidence());
        assertEquals(Confidence.CONFIRMED, right.getConfidence());
    }

    @Test
    public void testOfTwoThatCouldHaveEnteredTheOneWhoseOnlyBlockEmptiedDid() {
        Block[] b = line("A", "B", "C", "D");
        TrainRecord left = manager.newRecord("Left");
        TrainRecord right = manager.newRecord("Right");
        place(left, true, b[0]);
        place(right, true, b[2], b[3]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "either could have entered B");
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());

        clear(b[0]); // Left's only Block empties while B still shows occupied
        assertEquals(List.of(b[1]), left.getBlocks(), "Left went into B");
        assertEquals(Confidence.CONFIRMED, left.getConfidence());
        assertEquals(Rule.SETTLED_BY_LEAVING, Objects.requireNonNull(left.getReason(b[1])).getRule());
        assertEquals(List.of(b[2], b[3]), right.getBlocks(), "Right is where it was");
        assertEquals(Confidence.CONFIRMED, right.getConfidence(), "and no longer in doubt");

        occupy(b[0]);
        assertEquals(List.of(b[1], b[0]), left.getBlocks(), "Left is followed on from B, backing into A");
    }

    @Test
    public void testOfTwoThatCouldHaveEnteredOneStoppedLongAgoIsKeptWhenItsBlockEmpties() {
        Block[] b = line("A", "B", "C");
        TrainRecord left = train("Left", 3, 0f, nanos - 60_000_000_000L);
        TrainRecord right = manager.newRecord("Right");
        place(left, true, b[0]);
        place(right, true, b[2]);
        occupy(b[1]);
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "Right's speed isn't known: either could have");

        clear(b[0]); // told to stop long ago: a drop-out, not a departure
        assertEquals(List.of(b[0]), left.getBlocks(), "Left kept in A");
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "still one of the two that could have entered B");
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());
    }

    @Test
    public void testAStandingTrainDoesNotEnterABlockThatShowsOccupied() {
        // a fault (or stock left there) shows the Block ahead of a train standing for a while occupied
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T1", 3, 0.0f, nanos);
        place(r, true, b[1]);
        nanos += (long) ((TrainRecordWatcher.STOPPED_AFTER_SECONDS + 10) * 1e9);
        occupy(b[2]);
        assertEquals(List.of(b[1]), r.getBlocks(), "told to stop long ago: it can't have moved into C");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertTrue(manager.getUnexplained().contains(b[2]), "C: occupied, with no train to explain it");
        clear(b[2]);
        assertFalse(manager.getUnexplained().contains(b[2]));
    }

    @Test
    public void testATrainJustToldToStopMayStillEnterABlock() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = train("T1", 3, 0.0f, nanos + 1_000_000_000L);
        place(r, true, b[1]);
        occupy(b[2]); // a second after it was told to stop: it may still be rolling
        assertEquals(List.of(b[2], b[1]), r.getBlocks(), "it ran on into C as it stopped");
    }

    @Test
    public void testPlacedFromValue() {
        Block[] b = line("A", "B");
        RosterEntry e = new RosterEntry();
        e.setId("Class 43");
        occupy(b[0]);
        ThreadingUtil.runOnLayout(() -> b[0].setValue(e));
        TrainRecord r = Objects.requireNonNull(manager.getByRosterEntry(e), "a roster entry value makes a record");
        assertEquals("Class 43", r.getName());
        assertEquals(List.of(e), r.getRosterEntries(), "with the entry as its first and only loco");
        assertEquals(List.of(b[0]), r.getBlocks(), "placed where the value was set");

        IdTag tag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1234");
        occupy(b[1]);
        ThreadingUtil.runOnLayout(() -> b[1].setValue(tag));
        TrainRecord rt = Objects.requireNonNull(manager.getByIdTag(tag), "an ID tag value makes a record");
        assertEquals(List.of(b[1]), rt.getBlocks());
    }

    @Test
    public void testStringValuePlacesOnlyExistingRecord() {
        Block[] b = line("A", "B", "C");
        occupy(b[0]);
        ThreadingUtil.runOnLayout(() -> b[0].setValue("Goods"));
        assertTrue(manager.getRecords().isEmpty(), "a String makes no record");
        TrainRecord r = manager.newRecord("Goods");
        occupy(b[2]);
        ThreadingUtil.runOnLayout(() -> b[2].setValue("Goods"));
        assertEquals(List.of(b[2]), r.getBlocks(), "a String names an existing record");
    }

    @Test
    public void testValueInEmptyBlockPlacesNothing() {
        Block[] b = line("A");
        TrainRecord r = manager.newRecord("Goods");
        ThreadingUtil.runOnLayout(() -> b[0].setValue("Goods"));
        assertFalse(r.isPlaced(), "a value in an empty Block, as Dispatcher writes ahead of a train, places nothing");
    }

    @Test
    public void testValueArrivingWithOccupancyPlaces() {
        ThreadingUtil.runOnLayout(() -> manager.setFollowedValuesUsed(true));
        Block[] b = line("A", "B");
        occupy(b[0]);
        ThreadingUtil.runOnLayout(() -> b[0].setValue("Goods"));
        TrainRecord r = manager.newRecord("Goods"); // made after A's value was set: not placed
        assertFalse(r.isPlaced());
        occupy(b[1]); // B takes A's value as it goes occupied
        assertEquals("Goods", b[1].getValue());
        assertEquals(List.of(b[1]), r.getBlocks(), "placed where the value arrived with the train");
    }

    @Test
    public void testFollowedValuePlacesNothingUnlessTurnedOn() {
        assertFalse(manager.isFollowedValuesUsed(), "off unless turned on");
        Block[] b = line("A", "B");
        occupy(b[0]);
        ThreadingUtil.runOnLayout(() -> b[0].setValue("Goods"));
        TrainRecord r = manager.newRecord("Goods"); // made after A's value was set: not placed
        occupy(b[1]); // B takes A's value as it goes occupied
        assertEquals("Goods", b[1].getValue());
        assertTrue(b[1].isValueFollowed());
        assertFalse(r.isPlaced(), "a value passed along may be another train's: not placed by it");

        ThreadingUtil.runOnLayout(() -> b[1].setValue("Goods"));
        assertEquals(List.of(b[1]), r.getBlocks(), "the same value set on the Block places it");
    }

    @Test
    public void testFollowedValueSettlesNothingUnlessTurnedOn() {
        Block[] b = line("A", "B", "C");
        TrainRecord left = manager.newRecord("Left");
        TrainRecord right = manager.newRecord("Right");
        place(left, true, b[0]);
        place(right, true, b[2]);
        ThreadingUtil.runOnLayout(() -> b[2].setValue("Right"));
        occupy(b[1]); // B takes C's value, the only neighbour value
        assertEquals("Right", b[1].getValue());
        assertTrue(b[1].isValueFollowed());
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "a value passed along doesn't say which");
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());

        clear(b[1]);
        ThreadingUtil.runOnLayout(() -> manager.setFollowedValuesUsed(true));
        occupy(b[1]);
        assertEquals(List.of(b[1], b[2]), right.getBlocks(), "turned on: the value passed along says which");
        assertEquals(Confidence.CONFIRMED, left.getConfidence());
    }

    @Test
    public void testFollowedValuesUsedKeptAndAnnounced() {
        List<Object> heard = new ArrayList<>();
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_FOLLOWED_VALUES_USED,
                e -> heard.add(e.getNewValue()));
        ThreadingUtil.runOnLayout(() -> manager.setFollowedValuesUsed(true));
        ThreadingUtil.runOnLayout(() -> manager.setFollowedValuesUsed(true));
        assertTrue(manager.isFollowedValuesUsed());
        assertTrue(InstanceManager.getDefault(jmri.UserPreferencesManager.class)
                .getSimplePreferenceState(jmri.managers.DefaultTrainRecordManager.FOLLOWED_VALUES_PREFERENCE),
                "kept in the user's preferences");
        ThreadingUtil.runOnLayout(() -> manager.setFollowedValuesUsed(false));
        assertEquals(List.of(true, false), heard, "each change once");
    }

    @Test
    public void testPlacedRecordNotMovedByValue() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("Goods");
        place(r, true, b[0]);
        occupy(b[2]);
        ThreadingUtil.runOnLayout(() -> b[2].setValue("Goods"));
        assertEquals(List.of(b[0]), r.getBlocks(), "a placed record is followed, not moved by values");
    }

    @Test
    public void testSensorsWatchedOnlyWhilePlaced() {
        Block[] b = line("A", "B");
        Sensor sa = sensor(b[0]);
        int before = sa.getPropertyChangeListeners().length;
        TrainRecord r = manager.newRecord("T1");
        assertEquals(before, sa.getPropertyChangeListeners().length, "nothing placed: sensors not listened to");
        place(r, true, b[0]);
        assertEquals(before + 1, sa.getPropertyChangeListeners().length, "listened to while a record is placed");
        ThreadingUtil.runOnLayout(r::unplace);
        assertEquals(before, sa.getPropertyChangeListeners().length, "and not once none is");
        place(r, true, b[0]);
        ThreadingUtil.runOnLayout(() -> manager.remove(r));
        assertEquals(before, sa.getPropertyChangeListeners().length, "a removed record is not placed");
    }

    @Test
    public void testValueNamingAnotherTrainSettlesNothing() {
        Block[] b = line("A", "B", "C");
        TrainRecord left = manager.newRecord("Left");
        TrainRecord right = manager.newRecord("Right");
        manager.newRecord("Elsewhere");
        place(left, true, b[0]);
        place(right, true, b[2]);
        occupy(b[1]);
        ThreadingUtil.runOnLayout(() -> b[1].setValue("Elsewhere"));
        assertEquals(Confidence.AMBIGUOUS, left.getConfidence(), "a value naming neither train settles nothing");
        assertEquals(Confidence.AMBIGUOUS, right.getConfidence());
        ThreadingUtil.runOnLayout(() -> b[1].setValue("Left"));
        assertEquals(List.of(b[1], b[0]), left.getBlocks(), "still settled by a value that names one");
    }

    @Test
    public void testBlockDeletedNoLongerFollowed() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        Sensor s = sensor(b[1]);
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(BlockManager.class).deregister(b[1]));
        set(s, Sensor.ACTIVE);
        assertEquals(List.of(b[0]), r.getBlocks(), "a deleted Block's sensor is no longer followed");
    }

    @Test
    public void testOldSensorIgnoredAfterSensorChange() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        Sensor old = sensor(b[1]);
        Sensor replacement = InstanceManager.getDefault(SensorManager.class).provideSensor("ISB2");
        set(replacement, Sensor.INACTIVE);
        ThreadingUtil.runOnLayout(() -> b[1].setSensor(replacement.getSystemName()));
        set(old, Sensor.ACTIVE);
        assertEquals(List.of(b[0]), r.getBlocks(), "the Block's old sensor is no longer followed");
        set(replacement, Sensor.ACTIVE);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "its new sensor is");
    }

    /**
     * Layout Editor's Edit Block window sets the sensor without the Block
     * saying so: the new sensor is followed from its first report.
     */
    @Test
    public void testSensorSetWithoutTheBlockSayingSo() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        Sensor old = sensor(b[1]);
        Sensor replacement = InstanceManager.getDefault(SensorManager.class).provideSensor("ISB2");
        set(replacement, Sensor.INACTIVE);
        ThreadingUtil.runOnLayout(() -> b[1].setNamedSensor(InstanceManager.getDefault(jmri.NamedBeanHandleManager.class)
                .getNamedBeanHandle(replacement.getSystemName(), replacement)));
        set(replacement, Sensor.ACTIVE);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "its new sensor is followed");
        set(old, Sensor.ACTIVE);
        set(old, Sensor.INACTIVE);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "its old sensor is not");
    }

    @Test
    public void testBlockManagerStoredLater() {
        InstanceManager.getDefault(BlockManager.class); // the first, whose shutdown task goes now
        JUnitUtil.deregisterBlockManagerShutdownTask();
        BlockManager replacement = new BlockManager();
        ThreadingUtil.runOnLayout(() -> InstanceManager.setDefault(BlockManager.class, replacement));
        Block[] b = line("A", "B");
        assertSame(replacement, InstanceManager.getDefault(BlockManager.class));
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        occupy(b[1]);
        assertEquals(List.of(b[1], b[0]), r.getBlocks(), "the Blocks of a Block manager stored later are followed");
    }

    @Test
    public void testBlockAddedLater() {
        Block a = block("A");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, a);
        Block b = block("B");
        join(a, b);
        occupy(b);
        assertEquals(List.of(b, a), r.getBlocks(), "a Block made after the watcher started is followed");
    }

    @Test
    public void testEventsFromAnotherThread() {
        Block[] b = line("A", "B", "C");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        // set from this (test) thread: handed to the layout thread, in order
        ((AbstractSensor) sensor(b[1])).setOwnState(Sensor.ACTIVE, 5);
        ((AbstractSensor) sensor(b[0])).setOwnState(Sensor.INACTIVE, 6);
        ((AbstractSensor) sensor(b[2])).setOwnState(Sensor.ACTIVE, 7);
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b[2], b[1])), "followed in order");
        List<TrailEntry> trail = r.getTrail();
        assertEquals(5, trail.get(trail.size() - 2).getTimeNanos());
        assertEquals(7, trail.get(trail.size() - 1).getTimeNanos());
    }

    @Test
    public void testTrailBounded() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[0]);
        for (int i = 0; i < TrainRecord.TRAIL_LENGTH + 10; i++) {
            occupy(b[(i + 1) % 2]);
            clear(b[i % 2]);
        }
        assertEquals(TrainRecord.TRAIL_LENGTH, r.getTrail().size());
    }

    @Test
    public void testEventsFired() {
        Block[] b = line("A", "B");
        TrainRecord r = manager.newRecord("T1");
        List<String> names = new ArrayList<>();
        r.addPropertyChangeListener((PropertyChangeEvent e) -> names.add(e.getPropertyName()));
        place(r, true, b[0]);
        assertTrue(names.contains(TrainRecord.PROPERTY_BLOCKS));
        assertTrue(names.contains(TrainRecord.PROPERTY_CONFIDENCE));
        names.clear();
        occupy(b[1]);
        assertEquals(List.of(TrainRecord.PROPERTY_DIRECTION, TrainRecord.PROPERTY_BLOCKS, TrainRecord.PROPERTY_TRAIL,
                TrainRecord.PROPERTY_HISTORY), names, "the history entry last");
    }

    @Test
    public void testLoopLastBlockEnteredAtTheLeadingEnd() {
        Block[] b = loop("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[1], b[0]);
        occupy(b[2]); // now in C, B, A, moving A to B to C
        assertEquals(List.of(b[2], b[1], b[0]), r.getBlocks());
        assertEquals(End.FRONT, r.getLeadingEnd());
        occupy(b[3]); // D is next to both ends of the train: C (front) and A (rear)
        assertEquals(List.of(b[3], b[2], b[1], b[0]), r.getBlocks(), "entered at the end that leads");
        assertEquals(End.FRONT, r.getLeadingEnd());
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "one train is not ambiguous with itself");
        clear(b[0]);
        assertEquals(List.of(b[3], b[2], b[1]), r.getBlocks(), "the rear has left A");
    }

    @Test
    public void testLoopLastBlockEnteredReversing() {
        Block[] b = loop("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, true, b[2], b[1]);
        occupy(b[0]); // entered at the rear: reversing, now C, B, A
        assertEquals(End.REAR, r.getLeadingEnd());
        occupy(b[3]); // next to both ends
        assertEquals(List.of(b[2], b[1], b[0], b[3]), r.getBlocks(), "entered at the rear, which leads");
        assertEquals(End.REAR, r.getLeadingEnd());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testLoopLastBlockWithNoLeadingEndSettledByTheEndLeft() {
        Block[] b = loop("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, false, b[0], b[1], b[2]);
        assertNull(r.getLeadingEnd());
        occupy(b[3]); // next to both ends, and nothing says which end leads
        assertEquals(List.of(b[0], b[1], b[2]), r.getBlocks(), "nothing added while the end isn't known");
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        TrainRecord.Reason why = Objects.requireNonNull(r.getConfidenceReason());
        assertEquals(Rule.ENTERED_END_UNKNOWN, why.getRule(),
                "not one of several trains: one train whose leading end isn't known");
        assertEquals(b[3], why.getBlock());
        clear(b[2]); // the train has left C: it moved away from C, so it entered D at A's end
        assertEquals(List.of(b[3], b[0], b[1]), r.getBlocks(), "entered at the other end, then left C");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertTrue(r.isFrontKnown(), "the end that led is the front");
    }

    @Test
    public void testLoopLastBlockWithNoLeadingEndEmptiedKeepsConfidence() {
        Block[] b = loop("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, false, b[0], b[1], b[2]);
        occupy(b[3]);
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        clear(b[3]);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "as it was: never left without a confidence");
        assertTrue(r.isPlaced());
        assertEquals(List.of(b[0], b[1], b[2]), r.getBlocks());
    }

    @Test
    public void testLoopLastBlockWithNoLeadingEndValueDoesNotPickAnEnd() {
        Block[] b = loop("A", "B", "C", "D");
        TrainRecord r = manager.newRecord("T1");
        place(r, false, b[0], b[1], b[2]);
        occupy(b[3]);
        ThreadingUtil.runOnLayout(() -> b[3].setValue("T1"));
        assertEquals(List.of(b[0], b[1], b[2]), r.getBlocks(), "the value names the train, not the end it entered at");
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        clear(b[0]);
        assertEquals(List.of(b[3], b[2], b[1]), r.getBlocks(), "settled by the end it left; that end led");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testLoopSecondTrainAtBothEndsSettledByValue() {
        Block[] b = loop("A", "B", "C", "D", "E", "F");
        TrainRecord r = manager.newRecord("T1");
        TrainRecord other = manager.newRecord("T2");
        place(r, true, b[1], b[0]);
        occupy(b[2]); // T1 in C, B, A, front at C
        place(other, true, b[4]); // T2 in E
        occupy(b[3]); // D: next to T1's front (C) and to T2 (E)
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, other.getConfidence());
        ThreadingUtil.runOnLayout(() -> b[3].setValue("T1"));
        assertEquals(List.of(b[3], b[2], b[1], b[0]), r.getBlocks());
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
        assertEquals(Confidence.CONFIRMED, other.getConfidence(), "the other train is as it was");
    }

    @Test
    public void testLoopBothEndsAndAnotherTrainValueClearsTheOther() {
        Block[] b = loop("A", "B", "C", "D");
        Block e = block("E");
        join(b[3], e);
        TrainRecord r = manager.newRecord("T1");
        TrainRecord other = manager.newRecord("T2");
        place(r, false, b[0], b[1], b[2]);
        place(other, true, e);
        occupy(b[3]); // next to both ends of T1, and to T2
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        assertEquals(Confidence.AMBIGUOUS, other.getConfidence());
        assertEquals(Rule.AMBIGUOUS, Objects.requireNonNull(r.getConfidenceReason()).getRule(), "one of two trains");
        ThreadingUtil.runOnLayout(() -> b[3].setValue("T1"));
        assertEquals(Confidence.CONFIRMED, other.getConfidence(), "the value rules out T2");
        assertEquals(List.of(e), other.getBlocks());
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence(), "T1 entered, but at which end isn't known yet");
        assertEquals(Rule.ENTERED_END_UNKNOWN, Objects.requireNonNull(r.getConfidenceReason()).getRule(),
                "no longer one of two trains: only its leading end isn't known");
        assertTrue(r.getHistory().stream().anyMatch(h -> h.getRule() == Rule.ENTERED_END_UNKNOWN),
                "the new reason is in the history");
        clear(b[2]);
        assertEquals(List.of(b[3], b[0], b[1]), r.getBlocks(), "it left C, so it entered D at A's end");
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @Test
    public void testLoopBothEndsWhileAmbiguousAtAnotherBlock() {
        Block[] b = loop("A", "B", "C", "D");
        Block f = block("F");
        Block g = block("G");
        join(b[0], f);
        join(f, g);
        TrainRecord r = manager.newRecord("T1");
        TrainRecord other = manager.newRecord("T2");
        place(r, false, b[0], b[1], b[2]);
        place(other, true, g);
        occupy(b[3]); // next to both ends of T1
        occupy(f); // next to T1's A end and to T2
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence());
        clear(b[2]);
        assertEquals(List.of(b[3], b[0], b[1]), r.getBlocks(), "D settled by the end T1 left");
        assertEquals(Confidence.AMBIGUOUS, r.getConfidence(), "still one of two trains that could be in F");
        clear(f);
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "as it was before F");
        assertEquals(Confidence.CONFIRMED, other.getConfidence());
    }

    @Test
    public void testJoinedBySetPath() {
        Block a = block("A");
        Block b = block("B");
        assertFalse(TrainRecordWatcher.joinedBySetPath(a, b));
        a.addPath(new Path(b, 0, 0));
        assertTrue(TrainRecordWatcher.joinedBySetPath(a, b));
        assertTrue(TrainRecordWatcher.joinedBySetPath(b, a), "a path either way joins them");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
