package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.TrainTrackingWarnings.Warning;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Trains leaving detected track where a Block has an exit onto track that
 * isn't a Block ({@link BlockExits}).
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LeavingDetectedTrackTest {

    private static final long S = 1_000_000_000L;

    @Test
    public void testNoExitWithoutPanelOrSetting() {
        Block x = new Block("IB9", "X");
        assertTrue(BlockExits.found(x).isEmpty(), "no Layout Editor panel, no exits found");
        assertFalse(BlockExits.hasExit(x));
        assertFalse(BlockExits.canLeave(x));
        assertNull(BlockExits.getSetting(x), "going by the panels");
    }

    @Test
    public void testSettingCorrectsThePanels() {
        Block x = new Block("IB9", "X");
        BlockExits.setSetting(x, Boolean.TRUE);
        assertTrue(BlockExits.hasExit(x), "set: an exit no panel shows");
        assertTrue(BlockExits.canLeave(x));
        BlockExits.setSetting(x, Boolean.FALSE);
        assertFalse(BlockExits.hasExit(x), "set: no exit");
        assertFalse(BlockExits.canLeave(x));
        BlockExits.setSetting(x, null);
        assertNull(x.getProperty(BlockExits.PROPERTY_KEY), "back to the panels: nothing stored");
    }

    @Test
    public void testExitThroughATurnoutIsSetOnlyWhenTheTurnoutIs() {
        Block x = new Block("IB9", "X");
        Turnout t = mock(Turnout.class);
        BlockExits.Exit e = new BlockExits.Exit(x, t, Turnout.THROWN, "panel");
        assertEquals(1, e.getSettings().size(), "one turnout on the way");
        when(t.getKnownState()).thenReturn(Turnout.THROWN);
        assertTrue(e.isSet(), "set towards the exit");
        when(t.getKnownState()).thenReturn(Turnout.CLOSED);
        assertFalse(e.isSet(), "set away from it");
        when(t.getKnownState()).thenReturn(Turnout.UNKNOWN);
        when(t.getCommandedState()).thenReturn(Turnout.THROWN);
        assertTrue(e.isSet(), "no feedback: as last told");
        when(t.getCommandedState()).thenReturn(Turnout.CLOSED);
        assertFalse(e.isSet());
        assertTrue(new BlockExits.Exit(x, null, 0, "panel").isSet(), "no turnout on the way");
    }

    @Test
    public void testExitThroughTwoTurnoutsIsSetOnlyWhenBothAre() {
        Block x = new Block("IB9", "X");
        Turnout near = mock(Turnout.class);
        Turnout far = mock(Turnout.class);
        BlockExits.Exit e = new BlockExits.Exit(x, List.of(new BlockExits.Exit.Setting(near, Turnout.THROWN),
                new BlockExits.Exit.Setting(far, Turnout.CLOSED)), "panel");
        when(near.getKnownState()).thenReturn(Turnout.THROWN);
        when(far.getKnownState()).thenReturn(Turnout.CLOSED);
        assertTrue(e.isSet(), "both set towards the exit");
        when(far.getKnownState()).thenReturn(Turnout.THROWN);
        assertFalse(e.isSet(), "the far one set away from it");
    }

    /**
     * A train run off the end of B, which has an exit, is not stalled; once
     * B has gone empty it has left detected track and is no longer placed.
     */
    @Test
    public void testLeavesOntoUndetectedTrack() {
        TrainRecord r = shunterEntersB();
        BlockExits.setSetting(b, Boolean.TRUE);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");

        // past the end of B's 400 mm, as far as for a stall warning in TrainTrackingWarningsTest.testOverdue
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "leaving, not stalled");
        assertEquals(List.of(b), r.getBlocks(), "still in B while B shows it");

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S));
        assertTrue(r.isPlaced(), "not yet: a slow detector beyond B may still report it");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + (14 + TrainTrackingWarnings.LEAVE_WAIT_SECONDS) * S));
        assertFalse(r.isPlaced(), "left detected track");
        assertEquals(TrainRecord.Reason.Rule.LEFT_ONTO_UNDETECTED, r.getHistory().get(0).getRule());
        assertSame(b, r.getHistory().get(0).getBlock(), "where it left");
        assertTrue(warnings.getWarnings().isEmpty(), "no warning");
    }

    /**
     * D, beyond B, has no detector and an exit onto track that isn't a Block:
     * a train run out of B that way, which B has no exit of its own for, has
     * left detected track once B is empty.
     */
    @Test
    public void testLeavesIntoDarkBlocksThatEndInAnExit() {
        TrainRecord r = shunterEntersB();
        Block d = darkBeyondB();
        BlockExits.setSetting(d, Boolean.TRUE);
        assertFalse(BlockExits.canLeave(b), "no exit of B's own");
        assertTrue(BlockExits.canLeave(b, a), "on into D, which leads only off detected track");
        assertFalse(BlockExits.canLeave(b, d), "not when the train came from D");

        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "leaving, not stalled");

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + (14 + TrainTrackingWarnings.LEAVE_WAIT_SECONDS) * S));
        assertFalse(r.isPlaced(), "left detected track");
        assertSame(b, r.getHistory().get(0).getBlock(), "where it left: the last Block it was seen in");
        assertTrue(warnings.getWarnings().isEmpty(), "no warning");
    }

    /**
     * Dark D, beyond B, also leads on into detected E: a train that way would
     * be seen again, so it is followed as before, and stalls if it isn't.
     * Set to No, B lets no train leave, whatever lies beyond it.
     */
    @Test
    public void testDarkBlocksLeadingOnToDetectedTrackAreNotAWayOff() {
        TrainRecord r = shunterEntersB();
        Block d = darkBeyondB();
        BlockExits.setSetting(d, Boolean.TRUE);
        Block e = new Block("IB4", "E");
        e.setSensor("IS4");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS4");
        d.addPath(new Path(e, 0, 0));
        e.addPath(new Path(d, 0, 0));
        assertFalse(BlockExits.canLeave(b, a), "D leads on to E, where the train would be seen");

        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "stalled, as before");

        Block d2 = new Block("IB5", "D2");
        BlockExits.setSetting(d2, Boolean.TRUE);
        Block c = new Block("IB6", "C");
        c.setSensor("IS6");
        c.addPath(new Path(d2, 0, 0));
        d2.addPath(new Path(c, 0, 0));
        assertTrue(BlockExits.canLeave(c, null), "C leads only into dark D2, which has an exit");
        BlockExits.setSetting(c, Boolean.FALSE);
        assertFalse(BlockExits.canLeave(c, null), "set to No: no train leaves C");
    }

    /** D: a Block with no detector, joined to the far end of B. */
    private Block darkBeyondB() {
        Block d = new Block("IB3", "D");
        d.setLength(600);
        b.addPath(new Path(d, 0, 0));
        d.addPath(new Path(b, 0, 0));
        InstanceManager.getDefault(jmri.BlockManager.class).register(d);
        return d;
    }

    /** With no exit, the same run gives the stall warning, as before. */
    @Test
    public void testStalledWhereThereIsNoExit() {
        TrainRecord r = shunterEntersB();
        BlockExits.setSetting(b, Boolean.FALSE);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.STALLED, r.getConfidence());
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "a warning");
        assertEquals(Warning.Kind.STALLED, warnings.getWarnings().get(0).getKind());
    }

    /**
     * B going empty before the train can have reached its end is a drop-out
     * under the train, not a departure: it is kept in B.
     */
    @Test
    public void testDropOutBeforeTheEndIsNotLeaving() {
        TrainRecord r = shunterEntersB();
        BlockExits.setSetting(b, Boolean.TRUE);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty");

        // 1 s in: 200 mm into B's 400 mm at the profile's speed, so it can't surely have reached the end
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 1 * S));
        assertTrue(r.isPlaced(), "kept in B");
        assertEquals(List.of(b), r.getBlocks());
        assertEquals(Confidence.ESTIMATED, r.getConfidence());
    }

    /**
     * The train last seen leaving a Block onto undetected track is offered
     * first when something comes back there, until it is placed again.
     */
    @Test
    public void testTrainThatLeftIsOfferedFirst() {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        Block x = new Block("IB9", "X");
        Block y = new Block("IB8", "Y");
        x.addPath(new Path(y, 0, 0));
        y.addPath(new Path(x, 0, 0));
        TrainRecord gone = manager.newRecord("Z gone");
        TrainRecord near = manager.newRecord("A near");
        ThreadingUtil.runOnLayout(() -> {
            gone.place(List.of(x), false);
            near.place(List.of(y), false);
            manager.reportLeftDetectedTrack(gone, x);
        });
        assertFalse(gone.isPlaced(), "left detected track");
        assertEquals(List.of(gone), TrainCorrections.leftBy(x));
        assertEquals(List.of(gone, near), TrainCorrections.suggestions(x), "the train that left here first");
        assertTrue(TrainCorrections.leftBy(y).isEmpty(), "not by another Block");

        ThreadingUtil.runOnLayout(() -> TrainCorrections.trainIsHere(gone, x));
        assertTrue(TrainCorrections.leftBy(x).isEmpty(), "back: placed again");
    }

    /**
     * Where a train left is known while it is not placed, and can be noted
     * for a train not placed, as when kept from one session to the next.
     */
    @Test
    public void testWhereItLeftWhileNotPlaced() {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        Block x = new Block("IB9", "X");
        Block y = new Block("IB8", "Y");
        TrainRecord r = manager.newRecord("Gone");
        assertNull(r.getLeftDetectedTrackAt(), "a new record has left nowhere");

        ThreadingUtil.runOnLayout(() -> manager.reportLeftDetectedTrack(r, x));
        assertFalse(r.isPlaced());
        assertSame(x, r.getLeftDetectedTrackAt(), "noted, not placed");
        assertEquals(List.of(r), TrainCorrections.leftBy(x));
        int entries = r.getHistory().size();
        ThreadingUtil.runOnLayout(() -> manager.reportLeftDetectedTrack(r, x));
        assertEquals(entries, r.getHistory().size(), "noted once");

        ThreadingUtil.runOnLayout(() -> r.place(List.of(y), false));
        assertNull(r.getLeftDetectedTrackAt(), "placed again");
        ThreadingUtil.runOnLayout(() -> manager.reportLeftDetectedTrack(r, x));
        assertEquals(List.of(y), r.getBlocks(), "placed elsewhere: not taken off");
        assertNull(r.getLeftDetectedTrackAt());
    }

    /** A train in two Blocks hasn't left detected track by leaving one of them. */
    @Test
    public void testOnlyFromItsOnlyBlock() {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        Block x = new Block("IB9", "X");
        Block y = new Block("IB8", "Y");
        TrainRecord r = manager.newRecord("Long");
        ThreadingUtil.runOnLayout(() -> {
            r.place(List.of(x, y), false);
            manager.reportLeftDetectedTrack(r, y);
        });
        assertEquals(List.of(x, y), r.getBlocks(), "still placed in both");
    }

    /**
     * B empties with the train past its end towards its exit: it has left
     * only once B has been found empty for {@link
     * TrainTrackingWarnings#LEAVE_WAIT_SECONDS}, not at once, so that a slow
     * detector on the next Block can report first.
     */
    @Test
    public void testLeavesOnlyAfterTheWait() {
        TrainRecord r = shunterEntersB();
        BlockExits.setSetting(b, Boolean.TRUE);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty");

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S));
        assertTrue(r.isPlaced(), "first found empty: the wait starts");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S
                + TrainTrackingWarnings.LEAVE_WAIT_SECONDS * S - 1));
        assertTrue(r.isPlaced(), "still within the wait");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S
                + TrainTrackingWarnings.LEAVE_WAIT_SECONDS * S));
        assertFalse(r.isPlaced(), "left once the wait is over");
    }

    /**
     * The way from B into dark D, which has an exit, is set by a turnout.
     * Whether the train can have left is judged by the turnout as it was when
     * B emptied: set towards D then, it has left, though the turnout was
     * changed afterwards; set away then, it hasn't, though it was changed
     * towards D afterwards.
     */
    @Test
    public void testJudgedByTheWaySetWhenTheBlockEmptied() {
        assertTrue(leftWithTurnoutChangedAfter(Turnout.THROWN, Turnout.CLOSED), "set towards D when B emptied");
    }

    /** As {@link #testJudgedByTheWaySetWhenTheBlockEmptied}, the other way. */
    @Test
    public void testNotLeftWhereTheWayWasSetAwayWhenTheBlockEmptied() {
        assertFalse(leftWithTurnoutChangedAfter(Turnout.CLOSED, Turnout.THROWN), "set away from D when B emptied");
    }

    private boolean leftWithTurnoutChangedAfter(int whenEmptied, int after) {
        TrainRecord r = shunterEntersB();
        Block d = new Block("IB3", "D");
        d.setLength(600);
        BlockExits.setSetting(d, Boolean.TRUE);
        Turnout t = InstanceManager.getDefault(jmri.TurnoutManager.class).provideTurnout("IT1");
        Path toD = new Path(d, 0, 0);
        toD.addSetting(new jmri.BeanSetting(t, "IT1", Turnout.THROWN));
        b.addPath(toD);
        d.addPath(new Path(b, 0, 0));
        InstanceManager.getDefault(jmri.BlockManager.class).register(d);
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(whenEmptied));

        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty");
        JUnitUtil.waitFor(() -> b.getState() == Block.UNOCCUPIED, "B shows empty");
        JUnitUtil.waitFor(100); // the note of the way set, made on the layout thread after the change
        ThreadingUtil.runOnLayout(() -> t.setCommandedState(after));

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 14 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + (14 + TrainTrackingWarnings.LEAVE_WAIT_SECONDS) * S));
        return !r.isPlaced();
    }

    /**
     * B set to Yes, with no exit a panel shows: a train leaving B the way set
     * on into detected C may have gone there and been seen late, so it isn't
     * taken to have left; with no set way on into a detected Block, it is.
     */
    @Test
    public void testYesCountsOnlyWithNoSetWayToADetectedBlock() {
        Block x = new Block("IB9", "X");
        Block from = new Block("IB8", "From");
        Block c = new Block("IB7", "C");
        c.setSensor("IS7");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS7");
        x.addPath(new Path(from, 0, 0));
        BlockExits.setSetting(x, Boolean.TRUE);
        assertTrue(BlockExits.canLeave(x, from), "no way on into a detected Block");
        x.addPath(new Path(c, 0, 0));
        assertFalse(BlockExits.canLeave(x, from), "the way set on leads into detected C");
        assertTrue(BlockExits.canLeave(x), "the Block's own setting is unchanged");
    }

    /**
     * Taken to have left B, the train is seen soon after in C, joined to B by
     * a set way, with no other train to explain it: C's detector was slow,
     * and the train is put back, in C.
     */
    @Test
    public void testPutBackWhenSeenLateNextDoor() {
        TrainRecord r = shunterEntersB();
        BlockExits.setSetting(b, Boolean.TRUE);
        Block c = new Block("IB7", "C");
        c.setSensor("IS7");
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        sm.provideSensor("IS7");
        InstanceManager.getDefault(jmri.BlockManager.class).register(c);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE);
            manager.reportLeftDetectedTrack(r, b);
        });
        assertFalse(r.isPlaced(), "taken to have left B");
        b.addPath(new Path(c, 0, 0));   // the way from B into C, set
        c.addPath(new Path(b, 0, 0));

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS7").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(r::isPlaced, "put back");
        assertEquals(List.of(c), r.getBlocks(), "in C");
        assertEquals(TrainRecord.Reason.Rule.BACK_FROM_UNDETECTED, r.getHistory().get(0).getRule());
    }

    private Block a;
    private Block b;

    /**
     * Blocks A (1000 mm) and B (400 mm), joined; a train whose lead loco has
     * a speed profile, placed in A and told to move at 200 mm/s, seen to
     * enter B. As in {@link TrainTrackingWarningsTest}.
     *
     * @return the train
     */
    private TrainRecord shunterEntersB() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        a = new Block("IB1", "A");
        b = new Block("IB2", "B");
        a.setLength(1000);
        b.setLength(400);
        a.setSensor("IS1");
        b.setSensor("IS2");
        sm.provideSensor("IS1");
        sm.provideSensor("IS2");
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(b);

        RosterEntry entry = new RosterEntry();
        entry.setId("Class 08");
        entry.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);

        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        InstanceManager.getDefault(TrainTrackingWarnings.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("Shunter");
            t.setRosterEntries(List.of(entry));
            t.place(List.of(a), true);
            return t;
        });
        JUnitUtil.waitFor(r::isPlaced, "placed in A");
        long start = System.nanoTime();
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.5f, true, start);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 1, "the command reached the record");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        return r;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
