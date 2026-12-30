package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import jmri.implementation.TrainTrackingPreferences;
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
 * Train tracking's warnings: unexplained occupancy, and trains overdue.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingWarningsTest {

    private static final long S = 1_000_000_000L;

    @Test
    public void testUnexplainedAndDetectorStuck() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block a = new Block("IB1", "A");
        Block far = new Block("IB2", "Far");
        a.setSensor(sm.provideSensor("IS1").getSystemName());
        far.setSensor(sm.provideSensor("IS2").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(far);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            manager.newRecord("T1").place(List.of(a), false);
            sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE);
        });
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "a warning");
        Warning w = warnings.getWarnings().get(0);
        assertEquals(Warning.Kind.UNEXPLAINED, w.getKind());
        assertSame(far, w.getBlock());
        assertEquals("Occupancy no train explains: Far", w.getTitle());

        ThreadingUtil.runOnLayout(() -> warnings.detectorStuck(far));
        JUnitUtil.waitFor(() -> warnings.getWarnings().isEmpty(), "answered");
        assertTrue(manager.isUntrusted(far));
    }

    @Test
    public void testOverdue() {
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        // 200 mm/s: the first detected wheel reaches the end of B's 400 mm after 2 s, and a train half as
        // slow again would have reached it after 3 s, 600 mm at the profile's speed
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 1 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 29 * S / 10));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(),
                "a train slower than its profile would still be on its way at 2.9 s; first seen overdue at 8 s");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S + S / 10));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "not for five seconds yet");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 8 * S
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "its lead loco told to move, not seen to leave B");
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "a warning");
        assertEquals(Warning.Kind.STALLED, warnings.getWarnings().get(0).getKind());
        assertSame(r, warnings.getWarnings().get(0).getRecord());

        ThreadingUtil.runOnGUI(() -> r.place(List.of(b), true));
        JUnitUtil.waitFor(() -> warnings.getWarnings().isEmpty(), "found again");
    }

    /** As testOverdue, but with track power off since just after the train entered B. */
    @Test
    public void testNotOverdueWithoutPower() throws jmri.JmriException {
        jmri.PowerManager power = new jmri.PowerManagerScaffold();
        InstanceManager.store(power, jmri.PowerManager.class);
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        jmri.BlockPower blockPower = InstanceManager.getDefault(jmri.BlockPower.class);
        power.setPower(jmri.PowerManager.OFF);
        JUnitUtil.waitFor(() -> blockPower.getPower(b) == jmri.BlockPower.State.UNPOWERED, "off");
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        for (int i = 3; i < 60; i += 3) {
            long now = entered + i * S;
            ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(now));
        }
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "it stands without power: not stalled");
        assertTrue(warnings.getWarnings().isEmpty());

        power.setPower(jmri.PowerManager.ON);
        JUnitUtil.waitFor(() -> blockPower.getPower(b) == jmri.BlockPower.State.POWERED, "on, and settled");
        long on = blockPower.getCuts(b).get(0).getToNanos();
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(on + 4 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(on + 10 * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "told to move with power back, and not seen to leave B");
    }

    @Test
    public void testHeldByABrakingSectionIsNotStalled() {
        TrainRecord r = shunterEntersB(false);
        Block c = new Block("IB3", "C");
        InstanceManager.getDefault(jmri.BlockManager.class).register(c);
        b.addPath(new Path(c, 0, 0));
        c.addPath(new Path(b, 0, 0));
        b.setBrakingTowards(c, true);
        ((RosterEntry) java.util.Objects.requireNonNull(r.getFirstRosterEntry()))
                .putAttribute(BrakingSections.OBEYS_ATTRIBUTE, "yes");
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(),
                "it obeys the braking section towards C, and no mast clears it: stopped by the track");

        jmri.SignalMast mast = InstanceManager.getDefault(jmri.SignalMastManager.class)
                .provideSignalMast("IF$vsm:basic:one-searchlight($0001)");
        b.setBrakingClearedBy(c, mast.getSystemName());
        mast.setAspect("Stop");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 40 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 50 * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "its mast at Stop: still held by the track");

        mast.setAspect("Clear");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 60 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 70 * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "its mast clear: the track lets it go, so it has stalled");
    }

    /**
     * A turnout ahead set against the train, so that no way on from B is set:
     * the braking section towards C still holds it. Dave Sand stopped a
     * simulated train this way, and it was reported stalled.
     */
    @Test
    public void testHeldByABrakingSectionWithTheWayOnSetAgainstIt() {
        TrainRecord r = shunterEntersB(false);
        Block c = new Block("IB3", "C");
        InstanceManager.getDefault(jmri.BlockManager.class).register(c);
        jmri.Turnout t = InstanceManager.getDefault(jmri.TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(jmri.Turnout.CLOSED);
        Path toC = new Path(c, 0, 0);
        toC.addSetting(new jmri.BeanSetting(t, jmri.Turnout.THROWN));
        b.addPath(toC);
        c.addPath(new Path(b, 0, 0));
        b.setBrakingTowards(c, true);
        assertFalse(b.isPathSet(toC), "the way to C is set against the train");
        ((RosterEntry) java.util.Objects.requireNonNull(r.getFirstRosterEntry()))
                .putAttribute(BrakingSections.OBEYS_ATTRIBUTE, "yes");
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "no way on set: the braking section towards C holds it");
    }

    /**
     * A way on that is set, and not a braking section: the braking section
     * the other way, not set, doesn't hold the train.
     */
    @Test
    public void testABrakingSectionTheOtherWayDoesNotHoldIt() {
        TrainRecord r = shunterEntersB(false);
        Block c = new Block("IB3", "C");
        Block d = new Block("IB4", "D");
        InstanceManager.getDefault(jmri.BlockManager.class).register(c);
        InstanceManager.getDefault(jmri.BlockManager.class).register(d);
        jmri.Turnout t = InstanceManager.getDefault(jmri.TurnoutManager.class).provideTurnout("IT1");
        t.setCommandedState(jmri.Turnout.CLOSED);
        Path toC = new Path(c, 0, 0);
        toC.addSetting(new jmri.BeanSetting(t, jmri.Turnout.THROWN));
        Path toD = new Path(d, 0, 0);
        toD.addSetting(new jmri.BeanSetting(t, jmri.Turnout.CLOSED));
        b.addPath(toC);
        b.addPath(toD);
        c.addPath(new Path(b, 0, 0));
        d.addPath(new Path(b, 0, 0));
        b.setBrakingTowards(c, true);
        ((RosterEntry) java.util.Objects.requireNonNull(r.getFirstRosterEntry()))
                .putAttribute(BrakingSections.OBEYS_ATTRIBUTE, "yes");
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "set towards D, no braking section that way: stalled");
    }

    @Test
    public void testABrakingSectionDoesNotHoldATrainThatDoesNotObeyIt() {
        TrainRecord r = shunterEntersB(false);
        Block c = new Block("IB3", "C");
        InstanceManager.getDefault(jmri.BlockManager.class).register(c);
        b.addPath(new Path(c, 0, 0));
        c.addPath(new Path(b, 0, 0));
        b.setBrakingTowards(c, true);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "not marked as obeying braking sections: stalled, as before");
    }

    @Test
    public void testArrivalAllowanceFromPreferences() {
        // as testOverdue, but Preferences allow twice the profile's time: 800 mm, 4 s
        TrainTrackingPreferences preferences = new TrainTrackingPreferences();
        preferences.setArrivalAllowance(2.0);
        InstanceManager.setDefault(TrainTrackingPreferences.class, preferences);
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        // at 3.5 s, 700 mm: overdue from here with 1.5, not with 2
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 35 * S / 10));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 35 * S / 10
                + TrainTrackingWarnings.OVERDUE_SECONDS * S + S / 10));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "first seen overdue at 8.6 s, not 3.5 s");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 86 * S / 10
                + TrainTrackingWarnings.OVERDUE_SECONDS * S));
        assertEquals(Confidence.STALLED, r.getConfidence(), "five seconds after that");
    }

    /**
     * A train kept in a Block after the Block went empty was seen to leave,
     * only not where it went: it is not "not seen to leave", so it is not
     * reported stalled however long it is overdue.
     */
    @Test
    public void testNotOverdueOnceItsBlockWentEmpty() {
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.ESTIMATED, "B went empty: kept there, estimated");

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.ESTIMATED, r.getConfidence(), "still estimated, not stalled");
        assertTrue(warnings.getWarnings().isEmpty(), "no warning");
    }

    /**
     * A train placed where a Block's value named it may not be the train in
     * that Block: the value can follow another train. It is not reported
     * stalled, however long it is overdue.
     */
    @Test
    public void testNotOverdueWhenIdentifiedByValue() {
        TrainRecord r = shunterEntersB(true);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        assertTrue(r.isIdentifiedByValue(), "placed by the Block's value");
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "seen to enter B");
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 3 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 30 * S));
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "not stalled");
        assertTrue(warnings.getWarnings().isEmpty(), "no warning");

        ThreadingUtil.runOnGUI(() -> r.place(List.of(b), true));
        assertFalse(r.isIdentifiedByValue(), "placed by code: no longer identified by a value");
    }

    /**
     * A train told to stop with its front at the end of its Block, as
     * Dispatcher stops one at the end of a Section, hasn't reached the next
     * Block: its first detected wheel is an overhang behind its front, and
     * its profile may be a little fast. It is never reported lost, however
     * long it stands.
     */
    @Test
    public void testStoppedAtTheEndOfItsBlockIsNotOverdue() {
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        // told to stop after 2.1 s: by its profile, its wheel 20 mm past the end of B, its front further
        stopAt(entered + 21 * S / 10);
        JUnitUtil.waitFor(() -> r.getCommands().size() == 4, "the stop reached the record");
        for (int s = 1; s <= 60; s++) {
            long at = entered + s * S;
            ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(at));
        }
        assertEquals(Confidence.CONFIRMED, r.getConfidence(), "standing at the end of B, not lost");
        assertTrue(warnings.getWarnings().isEmpty(), "no warning");
    }

    /**
     * A train told to stop where even a train half as slow again as its
     * profile would have been well into the next Block, and not seen there,
     * is lost.
     */
    @Test
    public void testStoppedBeyondTheNextBoundaryIsLost() {
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        stopAt(entered + 4 * S); // 800 mm at the profile's speed: past 600
        JUnitUtil.waitFor(() -> r.getCommands().size() == 4, "the stop reached the record");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 5 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 10 * S));
        assertEquals(Confidence.LOST, r.getConfidence(), "nothing tells it to move: lost");
    }

    /** As {@link #testStoppedBeyondTheNextBoundaryIsLost}, stopped by an emergency stop. */
    @Test
    public void testEmergencyStopBeyondTheNextBoundaryIsLost() {
        TrainRecord r = shunterEntersB(false);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        stopAt(entered + 4 * S, -1f);
        JUnitUtil.waitFor(() -> r.getCommands().size() == 4, "the stop reached the record");
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 5 * S));
        ThreadingUtil.runOnGUI(() -> warnings.checkOverdue(entered + 10 * S));
        assertEquals(Confidence.LOST, r.getConfidence(), "an emergency stop doesn't tell it to move: lost");
    }

    /** A train stalled as soon as it is made, before its warning's listeners are added, is still listed. */
    @Test
    public void testStalledAsSoonAsMadeIsListed() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block home = new Block("IB4", "Home");
        home.setSensor(sm.provideSensor("IS4").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(home);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        ThreadingUtil.runOnGUI(() -> {
            sm.provideSensor("IS4").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("T1");
            t.place(List.of(home), false);
            manager.reportOverdue(t, home, true);
        });
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "listed");
        assertEquals(Warning.Kind.STALLED, warnings.getWarnings().get(0).getKind());
    }

    /** Warnings that stand when the warnings are first made are listed. */
    @Test
    public void testWarningsAlreadyStandingAreListed() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block far = new Block("IB3", "Far");
        far.setSensor(sm.provideSensor("IS3").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(far);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        Block home = new Block("IB4", "Home");
        home.setSensor(sm.provideSensor("IS4").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(home);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS4").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("T1");
            t.place(List.of(home), false);
            sm.provideSensor("IS3").setCommandedState(Sensor.ACTIVE);
            manager.reportOverdue(t, home, true);
            return t;
        });
        JUnitUtil.waitFor(() -> manager.getUnexplained().contains(far), "Far unexplained");
        assertEquals(Confidence.STALLED, r.getConfidence());

        TrainTrackingWarnings warnings = new TrainTrackingWarnings(manager);
        List<Warning> w = warnings.getWarnings();
        assertEquals(2, w.size(), w.toString());
        assertEquals(Warning.Kind.UNEXPLAINED, w.get(0).getKind());
        assertSame(far, w.get(0).getBlock());
        assertEquals(Warning.Kind.STALLED, w.get(1).getKind());
        assertSame(home, w.get(1).getBlock());
        ThreadingUtil.runOnGUI(warnings::dispose);
    }

    /** The lead loco of {@link #shunterEntersB} told to stop at a moment. */
    private static void stopAt(long nanos) {
        stopAt(nanos, 0f);
    }

    /** The lead loco of {@link #shunterEntersB} told a speed, -1 for an emergency stop, at a moment. */
    private static void stopAt(long nanos, float speed) {
        jmri.LocoSpeedSource stop = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), speed, true, nanos);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(stop, jmri.LocoSpeedSource.class));
    }

    private Block a;
    private Block b;

    /**
     * Blocks A (1000 mm) and B (400 mm), joined; a train whose lead loco has
     * a speed profile, placed in A and told to move at 200 mm/s, seen to
     * enter B.
     *
     * @param byValue true to place the train where A's value names it, false
     *                to place it by code
     * @return the train
     */
    private TrainRecord shunterEntersB(boolean byValue) {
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
        RosterEntry second = new RosterEntry();
        second.setId("Class 08 banker");
        second.setDccAddress("8");

        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        InstanceManager.getDefault(TrainTrackingWarnings.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("Shunter");
            t.setRosterEntries(List.of(entry, second));
            if (byValue) {
                a.setValue(entry);
            } else {
                t.place(List.of(a), true);
            }
            return t;
        });
        JUnitUtil.waitFor(r::isPlaced, "placed in A");
        long start = System.nanoTime();
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.5f, true, start);
                // the second loco's address released last: the lead loco's command still says move
                listener.speedCommanded(new jmri.DccLocoAddress(8, false), 0.5f, true, start + 1);
                listener.released(new jmri.DccLocoAddress(8, false), start + 2);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 3, "the commands reached the record");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        return r;
    }

    /** Follow the alarm Sensor through a late, a stalled and a lost train, and an unexplained Block. */
    @Test
    public void testAlarmSensor() {
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        p.setAlarmSensor("ISBELL");
        InstanceManager.setDefault(TrainTrackingPreferences.class, p);
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Sensor bell = sm.provideSensor("ISBELL");
        Block a = new Block("IB1", "A");
        Block far = new Block("IB2", "Far");
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(far);
        a.setSensor("IS1");
        far.setSensor("IS2");
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        settle();
        assertEquals(Sensor.INACTIVE, bell.getKnownState(), "no warning");

        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("T1");
            t.place(List.of(a), false);
            sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE);
            return t;
        });
        settle();
        assertEquals(1, warnings.getWarnings().size(), "unexplained occupancy");
        assertEquals(Sensor.INACTIVE, bell.getKnownState(), "which isn't what the alarm is for");

        String[] waitingFor = {null};
        Warning late = Warning.late("Express", r, far, 10, () -> waitingFor[0]);
        ThreadingUtil.runOnGUI(() -> warnings.addLate(late));
        assertEquals(Sensor.ACTIVE, bell.getKnownState(), "a train is late");
        assertEquals("Train late: Express, given 10 min, now in A", late.getTitle());
        waitingFor[0] = "turnout LT5";
        assertEquals("Train late: Express, given 10 min, now in A, waiting for turnout LT5", late.getTitle());

        List<Object> changes = new java.util.ArrayList<>();
        ThreadingUtil.runOnGUI(() -> manager.reportOverdue(r, a, true));
        settle();
        assertEquals(3, warnings.getWarnings().size(), "late and stalled");
        ThreadingUtil.runOnGUI(() -> warnings.removeLate(late));
        assertEquals(Sensor.ACTIVE, bell.getKnownState(), "still stalled");
        bell.addPropertyChangeListener(Sensor.PROPERTY_KNOWN_STATE, e -> changes.add(e.getNewValue()));
        ThreadingUtil.runOnGUI(() -> r.place(List.of(a), true));
        settle();
        assertEquals(List.of(Sensor.INACTIVE), changes, "found again: none left");

        ThreadingUtil.runOnGUI(() -> warnings.addLate(late));
        Sensor lamp = sm.provideSensor("ISLAMP");
        ThreadingUtil.runOnGUI(() -> p.setAlarmSensor("ISLAMP"));
        settle();
        assertEquals(Sensor.INACTIVE, bell.getKnownState(), "not left sounding");
        assertEquals(Sensor.ACTIVE, lamp.getKnownState(), "another chosen instead");

        ThreadingUtil.runOnGUI(() -> p.setAlarmSensor("IS2"));
        settle();
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("The alarm Sensor IS2 chosen in Preferences");
        ThreadingUtil.runOnGUI(() -> warnings.removeLate(late));
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("The alarm Sensor IS2 chosen in Preferences");
        assertEquals(Sensor.ACTIVE, sm.provideSensor("IS2").getKnownState(), "a Block's detector is never set");
        jmri.jmrit.logix.OBlock ob = InstanceManager.getDefault(jmri.jmrit.logix.OBlockManager.class)
                .createNewOBlock("OB1", "Platform");
        Sensor platform = sm.provideSensor("ISPLATFORM");
        ob.setSensor("ISPLATFORM");
        assertSame(ob, TrainTrackingWarnings.getBlockDetectedBy(platform), "nor an OBlock's");

        ThreadingUtil.runOnGUI(r::unplace);
        assertEquals("Train late: Express, given 10 min, now in a place JMRI doesn't know, waiting for turnout LT5",
                late.getTitle());
    }

    /** Work queued on the layout thread (Swing thread), and what that queues, is done. */
    private static void settle() {
        for (int i = 0; i < 3; i++) {
            ThreadingUtil.runOnGUI(() -> {
            });
        }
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
