package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.TrainTrackingAdvice.Advice;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Advice from patterns train tracking sees again and again.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingAdviceTest {

    private static final long S = 1_000_000_000L;
    private SensorManager sm;

    private Block block(String name, int number, float length) {
        Block b = new Block("IB" + number, name);
        b.setLength(length);
        b.setSensor("IS" + number);
        sm.provideSensor("IS" + number);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    private void set(String sensor, int state) {
        ThreadingUtil.runOnLayout(() -> sm.provideSensor(sensor).setCommandedState(state));
    }

    @Test
    public void testDetectorDropsOut() {
        Block a = block("Yard Road 2", 1, 1000);
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
        for (int i = 1; i <= TrainTrackingAdvice.REPEATS; i++) {
            set("IS1", Sensor.ACTIVE);
            ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
            set("IS1", Sensor.INACTIVE);
            int n = i;
            JUnitUtil.waitFor(() -> InstanceManager.getDefault(TrainTrackingMeasurements.class).getDropOuts(a) == n,
                    "drop-out " + i);
            if (i < TrainTrackingAdvice.REPEATS) {
                assertTrue(advice.getAdvice().isEmpty(), "not yet: seen " + i + " times");
            }
        }
        JUnitUtil.waitFor(() -> advice.getAdvice().size() == 1, "advice");
        Advice a1 = advice.getAdvice().get(0);
        assertEquals(Advice.Kind.DETECTOR_DROPS_OUT, a1.getKind());
        assertSame(a, a1.getBlock());
        assertEquals(TrainTrackingAdvice.REPEATS, a1.getCount());
        assertTrue(a1.getText().startsWith("Yard Road 2: its detector has stopped seeing a train that was there 3 times."),
                a1.getText());
        assertFalse(a1.getText().contains("''"), a1.getText());

        ThreadingUtil.runOnLayout(() -> advice.dismiss(a1));
        assertTrue(advice.getAdvice().isEmpty(), "dismissed");
        set("IS1", Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        set("IS1", Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> InstanceManager.getDefault(TrainTrackingMeasurements.class).getDropOuts(a) == 4,
                "drop-out 4");
        assertTrue(advice.getAdvice().isEmpty(), "dismissed until seen three more times");
    }

    @Test
    public void testUnexplainedAgain() {
        Block a = block("A", 1, 1000);
        Block far = block("Far", 2, 500);
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        set("IS1", Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1")
                .place(List.of(a), false));
        for (int i = 0; i < TrainTrackingAdvice.REPEATS; i++) {
            set("IS2", Sensor.ACTIVE);
            JUnitUtil.waitFor(() -> InstanceManager.getDefault(TrainRecordManager.class).getUnexplained().contains(far),
                    "unexplained");
            set("IS2", Sensor.INACTIVE);
            JUnitUtil.waitFor(() -> !InstanceManager.getDefault(TrainRecordManager.class).getUnexplained().contains(far),
                    "explained");
        }
        JUnitUtil.waitFor(() -> advice.getAdvice().size() == 1, "advice");
        assertEquals(Advice.Kind.UNEXPLAINED_AGAIN, advice.getAdvice().get(0).getKind());
        assertSame(far, advice.getAdvice().get(0).getBlock());
    }

    /** A train that runs slow against its loco's profile in every Block: the loco, not a Block's length. */
    @Test
    public void testLocoNotProfile() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Block d = block("D", 4, 500);
        RosterEntry entry = new RosterEntry();
        entry.setId("Class 08");
        entry.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Shunter");
            t.setRosterEntries(List.of(entry));
            return t;
        });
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
        JUnitUtil.waitFor(() -> r.getLastCommand() != null, "the command reached the record");
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        // the profile gives 200 mm/s; it runs at 160: B's 400 mm in 2.5 s, C's 600 mm in 3.75 s
        for (int i = 1; i <= 4; i++) {
            long from = start + i * 10 * S;
            ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, from, from + 5 * S / 2));
        }
        assertTrue(advice.getAdvice().isEmpty(), "one Block only: its length may be wrong");
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, c, b, d, start + 60 * S, start + 60 * S + 15 * S / 4));
        assertEquals(1, advice.getAdvice().size());
        Advice x = advice.getAdvice().get(0);
        assertEquals(Advice.Kind.LOCO_NOT_PROFILE, x.getKind());
        assertSame(r, x.getRecord());
        assertEquals("Shunter: over 5 crossings it has run at 80% of the speed its lead loco's speed profile gives. "
                + "Profile the loco again; if it must run like other locos, speed match it again.", x.getText());

        // a layout whose locos repeat their profiles less closely: 80% is within 25%
        assertEquals(TrainTrackingAdvice.PROFILE_DRIFT, advice.getProfileDrift());
        ThreadingUtil.runOnLayout(() -> advice.setProfileDrift(0.25));
        assertTrue(advice.getAdvice().isEmpty(), "within the drift allowed now");
        ThreadingUtil.runOnLayout(() -> advice.setProfileDrift(TrainTrackingAdvice.PROFILE_DRIFT));
        assertEquals(1, advice.getAdvice().size(), "advised on again");
        assertThrows(IllegalArgumentException.class, () -> advice.setProfileDrift(0));
        assertThrows(IllegalArgumentException.class, () -> advice.setProfileDrift(1));
        assertThrows(IllegalArgumentException.class, () -> advice.setProfileDrift(Double.NaN));

        // then C crossed fast, three times: it doesn't differ the same way everywhere, so it isn't the loco
        for (int i = 1; i <= 3; i++) {
            long from = start + (70 + i * 10) * S;
            ThreadingUtil.runOnLayout(() -> measurements.measure(r, c, b, d, from, from + 2 * S));
        }
        assertTrue(advice.getAdvice().isEmpty(), "withdrawn");
    }

    @Test
    public void testSpeedNotProfile() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        RosterEntry entry = new RosterEntry();
        entry.setId("Class 08");
        entry.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Shunter");
            t.setRosterEntries(List.of(entry));
            return t;
        });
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
        JUnitUtil.waitFor(() -> r.getLastCommand() != null, "the command reached the record");
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        // 400 mm in 4 s: 100 mm/s, half the profile's 200
        for (int i = 1; i <= TrainTrackingAdvice.REPEATS; i++) {
            long from = start + i * 10 * S;
            ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, from, from + 4 * S));
        }
        assertEquals(1, advice.getAdvice().size());
        Advice x = advice.getAdvice().get(0);
        assertEquals(Advice.Kind.SPEED_NOT_PROFILE, x.getKind());
        assertEquals("B: trains have crossed it at 50% of the speed their profiles give, 3 times. Is its length right?",
                x.getText());
    }

    @Test
    public void testLengthDisagrees() {
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("60009 Mail");
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(1200.0, true));
        assertTrue(advice.getAdvice().isEmpty(), "consistent");
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(1500.0, false));
        assertEquals(1, advice.getAdvice().size());
        assertEquals(Advice.Kind.LENGTH_DISAGREES, advice.getAdvice().get(0).getKind());
        assertSame(r, advice.getAdvice().get(0).getRecord());
        assertTrue(advice.getAdvice().get(0).getText().startsWith("60009 Mail: "));
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(1500.0, true));
        assertTrue(advice.getAdvice().isEmpty(), "consistent again");
    }

    @Test
    public void testTurnedOff() {
        assertTrue(TrainTrackingAdvice.isShown(), "on by default");
        InstanceManager.getDefault(TrainTrackingAdvice.class);
        UserPreferencesManager p = InstanceManager.getDefault(UserPreferencesManager.class);
        String name = TrainTrackingAdvice.Preferences.class.getName();
        assertEquals("Train Tracking Advice", p.getClassDescription(name));
        assertEquals("Don't show train tracking's advice",
                p.getPreferenceItemDescription(name, TrainTrackingAdvice.HIDE_ADVICE));
        p.setPreferenceState(name, TrainTrackingAdvice.HIDE_ADVICE, true);
        assertFalse(TrainTrackingAdvice.isShown());
    }

    private static Block dark(String name, int number) {
        Block b = new Block("IB" + number, name);
        b.setLength(500);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    private static void chain(Block... blocks) {
        for (int i = 1; i < blocks.length; i++) {
            blocks[i - 1].addPath(new Path(blocks[i], 0, 0));
            blocks[i].addPath(new Path(blocks[i - 1], 0, 0));
        }
    }

    private static boolean isIn(TrainRecord r, Block... blocks) {
        List<Block> in = r.getBlocks();
        return in.size() == blocks.length && in.containsAll(List.of(blocks));
    }

    @Test
    public void testTrainsAlike() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 1000);
        Block c = block("C", 3, 1000);
        chain(a, b, c);
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        for (int i = 1; i <= TrainTrackingAdvice.REPEATS; i++) {
            TrainRecord t1 = manager.newRecord("Up " + i);
            TrainRecord t2 = manager.newRecord("Down " + i);
            set("IS1", Sensor.ACTIVE);
            set("IS3", Sensor.ACTIVE);
            ThreadingUtil.runOnLayout(() -> {
                t1.place(List.of(a), false);
                t2.place(List.of(c), false);
            });
            set("IS2", Sensor.ACTIVE); // B is next to both: either could have entered it
            JUnitUtil.waitFor(() -> t1.getConfidence() == TrainRecord.Confidence.AMBIGUOUS,
                    () -> "can't be told apart: " + t1.getHistory());
            if (i < TrainTrackingAdvice.REPEATS) {
                assertTrue(advice.getAdvice().isEmpty(), "not yet: seen " + i + " times");
            }
            set("IS2", Sensor.INACTIVE);
            ThreadingUtil.runOnLayout(() -> {
                manager.remove(t1);
                manager.remove(t2);
            });
            // each entry is told apart by its time: on a coarse clock (Windows) wait for it to move on
            Instant entered = Instant.now();
            JUnitUtil.waitFor(() -> Instant.now().isAfter(entered), "the clock moves on");
        }
        JUnitUtil.waitFor(() -> advice.getAdvice().size() == 1, "advice");
        Advice x = advice.getAdvice().get(0);
        assertEquals(Advice.Kind.TRAINS_ALIKE, x.getKind());
        assertSame(b, x.getBlock());
        assertEquals(TrainTrackingAdvice.REPEATS, x.getCount());
    }

    @Test
    public void testLongDarkRun() {
        Block a = block("A", 1, 1000);
        Block b = dark("B", 2);
        Block c = dark("C", 3);
        Block d = block("D", 4, 1000);
        chain(a, b, c, d);
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
        set("IS1", Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));

        set("IS4", Sensor.ACTIVE); // through B and C: ENTERED_THROUGH_DARK
        set("IS1", Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> isIn(r, b, c, d), () -> "in B, C and D: " + r.getHistory());
        assertTrue(advice.getAdvice().isEmpty(), "not yet: seen once");
        for (int i = 2; i <= TrainTrackingAdvice.REPEATS; i++) {
            // back into C, then out again: the record has followed it into B and C, so this is a plain ENTERED
            set("IS4", Sensor.INACTIVE);
            JUnitUtil.waitFor(() -> isIn(r, b, c), () -> "back in B and C: " + r.getHistory());
            set("IS4", Sensor.ACTIVE);
            JUnitUtil.waitFor(() -> isIn(r, b, c, d), () -> "in D again: " + r.getHistory());
            assertEquals(TrainRecord.Reason.Rule.ENTERED, java.util.Objects.requireNonNull(r.getReason(d)).getRule());
        }
        JUnitUtil.waitFor(() -> advice.getAdvice().size() == 1, "advice");
        Advice a1 = advice.getAdvice().get(0);
        assertEquals(Advice.Kind.LONG_DARK_RUN, a1.getKind());
        assertSame(d, a1.getBlock());
        assertEquals(TrainTrackingAdvice.REPEATS, a1.getCount());
    }

    @Test
    public void testDarkRunBehind() {
        Block a = block("A", 1, 1000);
        Block b = dark("B", 2);
        Block c = dark("C", 3);
        Block d = block("D", 4, 1000);
        assertEquals(2, TrainTrackingAdvice.darkRunBehind(List.of(b, c, d), d, c));
        assertEquals(2, TrainTrackingAdvice.darkRunBehind(List.of(a, c, b), a, c), "the other way");
        assertEquals(1, TrainTrackingAdvice.darkRunBehind(List.of(a, c, d), d, c), "stops at a detected Block");
        assertEquals(0, TrainTrackingAdvice.darkRunBehind(List.of(a, d), d, a), "from a detected Block");
        assertEquals(0, TrainTrackingAdvice.darkRunBehind(List.of(b, c, d), d, null), "from nowhere");
        assertEquals(0, TrainTrackingAdvice.darkRunBehind(List.of(b, d), d, a), "from a Block it isn't in");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        // no connections, so no layout hardware: the internal sensors are simulated trains' detectors
        JUnitUtil.initConnectionConfigManager();
        sm = InstanceManager.getDefault(SensorManager.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
