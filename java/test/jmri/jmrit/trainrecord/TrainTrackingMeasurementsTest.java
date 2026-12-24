package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Reason;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What train tracking measures as trains run.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingMeasurementsTest {

    private static final long S = 1_000_000_000L;
    private static final long MS = 1_000_000L;
    private SensorManager sm;

    private Block block(String name, int number, float length) {
        Block b = new Block("IB" + number, name);
        b.setLength(length);
        b.setSensor("IS" + number);
        sm.provideSensor("IS" + number);
        InstanceManager.getDefault(BlockManager.class).register(b);
        return b;
    }

    private static void join(Block a, Block b) {
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
    }

    @Test
    public void testCrossingsAreMeasured() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        join(a, b);
        join(b, c);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("T1");
            t.place(List.of(a), true);
            return t;
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        assertTrue(measurements.getMeasurements().isEmpty(), "A was not entered at a boundary: placed there");

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS3").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 3, "the front entered C");
        List<Measurement> list = measurements.getMeasurements();
        assertEquals(1, list.size());
        Measurement m = list.get(0);
        assertSame(b, m.getBlock(), "B was crossed");
        assertSame(a, m.getFrom(), "entered from A");
        assertSame(c, m.getTo(), "left for C");
        assertEquals(1, m.getCrossings());
        assertTrue(m.getAverageSpeed() > 0);
        assertEquals(0, m.getCompared(), "the train has no speed profile");
        assertEquals(List.of(m), measurements.getMeasurements(b));
        assertTrue(measurements.getMeasurements(a).isEmpty());
    }

    @Test
    public void testAgainstProfile() {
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
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord("Shunter");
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
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);

        // the profile says 200 mm/s: 400 mm in 2.5 s is 160 mm/s, 80%
        Measurement m = ThreadingUtil.runOnGUIwithReturn(
                () -> measurements.measure(r, b, a, c, start + S, start + S + 5 * S / 2));
        assertNotNull(m);
        assertEquals(160, m.getAverageSpeed(), 0.001);
        assertEquals(1, m.getCompared());
        assertEquals(0.8, m.getAgainstProfile(), 0.001);
        assertEquals("80% (1 of 1)", jmri.jmrit.trainrecord.swing.MeasurementsFrame.againstProfile(m));

        // in 2 s: 200 mm/s, 100%; the average of the two is 90%
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start + 5 * S, start + 7 * S));
        assertEquals(2, m.getCrossings());
        assertEquals(180, m.getAverageSpeed(), 0.001);
        assertEquals(0.9, m.getAgainstProfile(), 0.001);

        // before the command: nothing to compare with
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start - 3 * S, start - S));
        assertEquals(3, m.getCrossings());
        assertEquals(2, m.getCompared());

        assertNull(TrainTrackingMeasurements.profileSpeed(r, start - S, start + S), "the command came during it");
        assertNull(ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, b, a, c, start, start)),
                "no time taken");
    }

    @Test
    public void testDetectorOffset() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Measurement m = new Measurement(b, a, c);
        // 400 mm at 80% of the profile's speed, with the far detector 0.3 s late
        m.add(400 / (0.8 * 100) + 0.3, 400, 100.0);
        m.add(400 / (0.8 * 200) + 0.3, 400, 200.0);
        assertFalse(m.isFitted(), "two crossings are too few");
        assertTrue(Double.isNaN(m.getDetectorOffset()));
        assertEquals("", jmri.jmrit.trainrecord.swing.MeasurementsFrame.detectorOffset(m));

        m.add(400 / (0.8 * 400) + 0.3, 400, 400.0);
        m.add(2.0, 400, null); // not compared: no part in the fit
        assertTrue(m.isFitted());
        assertEquals(0.3, m.getDetectorOffset(), 1e-9);
        assertEquals(0.8, m.getAgainstProfileWithoutOffset(), 1e-9);
        assertEquals(4, m.getCrossings());
        assertEquals(3, m.getCompared());
        // the plain comparison has the offset in it: slower than 80% at every speed
        assertTrue(m.getAgainstProfile() < 0.8);
        assertEquals(String.format(java.util.Locale.getDefault(), "%+.2f s", 0.3),
                jmri.jmrit.trainrecord.swing.MeasurementsFrame.detectorOffset(m));
    }

    // a way through B crossed at a spread of speeds, the far detector 0.3 s late, 80% of the profile's speed
    private static void crossings(Measurement m, int count, double offset) {
        double[] profiles = {100, 150, 200, 300, 400};
        for (int i = 0; i < count; i++) {
            double profile = profiles[i % profiles.length];
            m.add(400 / (0.8 * profile) + offset, 400, profile);
        }
    }

    @Test
    public void testAStallDoesNotMoveTheDetectorOffset() {
        Measurement m = new Measurement(block("B", 2, 400), block("A", 1, 1000), block("C", 3, 600));
        crossings(m, 9, 0.3);
        // a train stalled on dirty track for 8 s on its way through, its speed command unchanged
        m.add(400 / (0.8 * 200) + 0.3 + 8.0, 400, 200.0);
        crossings(m, 3, 0.3);
        assertTrue(m.isFitted(), "the stalled crossing is left out, the rest agree");
        assertEquals(0.3, m.getDetectorOffset(), 1e-9, "not moved by it");
        assertEquals(0.8, m.getAgainstProfileWithoutOffset(), 1e-9);
        assertEquals(12, m.getFitCrossings(), "fitted without it");
        assertEquals(13, m.getCompared(), "though it was compared");
    }

    @Test
    public void testOldCrossingsAreForgotten() {
        Measurement m = new Measurement(block("B", 2, 400), block("A", 1, 1000), block("C", 3, 600));
        crossings(m, 30, 0.3);
        assertEquals(0.3, m.getDetectorOffset(), 1e-9);
        // a longer debounce set on C's sensor: its reports come 0.2 s later from now on
        crossings(m, TrainTrackingMeasurements.FIT_CROSSINGS_KEPT, 0.5);
        assertEquals(0.5, m.getDetectorOffset(), 1e-9, "learned again from the latest crossings");
    }

    @Test
    public void testCrossingsThatDisagreeGiveNoOffset() {
        Measurement m = new Measurement(block("B", 2, 400), block("A", 1, 1000), block("C", 3, 600));
        java.util.Random random = new java.util.Random(4);
        double[] profiles = {100, 150, 200, 300, 400};
        for (int i = 0; i < 20; i++) {
            // two trains whose profiles are out by different amounts, as a train and its loco can be
            double against = i % 2 == 0 ? 0.8 : 1.1;
            m.add(400 / (against * profiles[i % 5]) + 0.3 + 0.02 * random.nextGaussian(), 400, profiles[i % 5]);
        }
        assertTrue(m.getFitScatter() > TrainTrackingMeasurements.FIT_SCATTER_SECONDS, "scattered: " + m.getFitScatter());
        assertFalse(m.isFitted(), "no offset from crossings that disagree");
        assertTrue(Double.isNaN(m.getDetectorOffset()));
    }

    @Test
    public void testAStallDoesNotSpoilATrainsArrivals() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        // 400 mm at the profile's 200 mm/s is 2 s: each crossing 2.2 s, 10% late, but one stalled for 6 s
        for (int i = 0; i < 12; i++) {
            long from = start + (i + 1) * 20 * S;
            long took = (i == 5 ? 82 : 22) * S / 10;
            ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, from, from + took));
        }
        TrainTrackingMeasurements.Arrivals arrivals = measurements.getArrivals(r);
        assertEquals(12, arrivals.getCount());
        assertEquals(0.1, arrivals.getLate(), 1e-6, "10% late: the stall doesn't move it");
        assertEquals(0, arrivals.getSpread(), 1e-6, "nor make the train's speed look untrustworthy");
    }

    /** A train crossing B, 400 mm, for which its profile gives 2 s. */
    private java.util.function.IntConsumer crossingsOfB(TrainRecord r, long start) {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        int[] n = {0};
        return tenths -> {
            long from = start + (++n[0]) * 20 * S;
            ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, from, from + tenths * S / 10));
        };
    }

    @Test
    public void testOneCrossingFarOffChangesNothing() {
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        java.util.function.IntConsumer cross = crossingsOfB(r, start);
        for (int i = 0; i < 6; i++) {
            cross.accept(25); // 25% late
        }
        TrainTrackingMeasurements.Arrivals arrivals = InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .getArrivals(r);
        assertEquals(0.25, arrivals.getLateNow(), 1e-6);
        cross.accept(20); // on time: a one-off, or the train now running faster? One crossing can't say
        assertEquals(0.25, arrivals.getLate(), 1e-6, "the median still");
        assertEquals(0, arrivals.getSpread(), 1e-6, "one crossing far off doesn't make the rest disagree");
        assertEquals(0.25, arrivals.getLateNow(), 1e-6, "nor is the train taken to run differently");
        cross.accept(80); // a stall
        assertEquals(0.25, arrivals.getLateNow(), 1e-6, "nor by a stall");
        assertEquals(0, arrivals.getSpread(), 1e-6);
    }

    @Test
    public void testATrainRunningFasterIsFollowedWithinAFewCrossings() {
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        java.util.function.IntConsumer cross = crossingsOfB(r, start);
        for (int i = 0; i < 10; i++) {
            cross.accept(25); // 25% late
        }
        TrainTrackingMeasurements.Arrivals arrivals = InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .getArrivals(r);
        cross.accept(20);
        cross.accept(20);
        assertEquals(0.25, arrivals.getLateNow(), 1e-6, "two on time of the latest five: not yet");
        cross.accept(20);
        assertEquals(0.25, arrivals.getLate(), 1e-6, "most of its latest crossings were late");
        assertEquals(0, arrivals.getLateNow(), 1e-6, "but most of the latest five were on time: it runs faster now");
    }

    @Test
    public void testATrainRunningSlowerIsFollowedOnlyAsMostOfItsCrossingsAgree() {
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        java.util.function.IntConsumer cross = crossingsOfB(r, start);
        for (int i = 0; i < 10; i++) {
            cross.accept(20); // on time
        }
        TrainTrackingMeasurements.Arrivals arrivals = InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .getArrivals(r);
        for (int i = 0; i < 9; i++) {
            cross.accept(25); // 25% late: stalls, or the train now running slower?
            assertEquals(0, arrivals.getLateNow(), 1e-6, "late crossings are not followed while most were on time");
        }
        cross.accept(25);
        assertEquals(0.125, arrivals.getLateNow(), 1e-6, "half and half");
        cross.accept(25);
        assertEquals(0.25, arrivals.getLateNow(), 1e-6, "most of its latest crossings were late: it runs slower now");
    }

    @Test
    public void testHowFarLatenessMayBeOutGoesByTheBlocksCrossed() {
        Block[] blocks = {block("A", 1, 1000), block("B", 2, 400), block("C", 3, 600), block("D", 4, 600)};
        TrainTrackingMeasurements.Arrivals one = new TrainTrackingMeasurements.Arrivals(null);
        TrainTrackingMeasurements.Arrivals four = new TrainTrackingMeasurements.Arrivals(null);
        double[] took = {2.0, 2.1, 2.2, 2.3, 2.0, 2.1, 2.2, 2.3};
        for (int i = 0; i < took.length; i++) {
            one.add(blocks[0], 2.0, took[i]);
            four.add(blocks[i % 4], 2.0, took[i]);
        }
        assertEquals(one.getSpread(), four.getSpread(), 1e-9);
        assertTrue(one.getSpread() > 0.05, "the crossings vary: " + one.getSpread());
        assertEquals(1.2533 * one.getSpread(), one.getLateError(), 1e-9, "the error of a median of one Block's crossings");
        assertEquals(one.getLateError() / 2, four.getLateError(), 1e-9, "of four Blocks': half that");
        assertEquals(0, new TrainTrackingMeasurements.Arrivals(null).getLateError(), 0, "nothing crossed");
    }

    @Test
    public void testHowMuchOfADifferenceIsGoneBy() {
        assertEquals(1, TrainTrackingMeasurements.sure(0.1, 0), 0, "no error: all of it");
        assertEquals(0.99, TrainTrackingMeasurements.sure(1, 0.1), 1e-9, "ten times its error: nearly all");
        assertEquals(0.75, TrainTrackingMeasurements.sure(-0.2, 0.1), 1e-9, "twice its error: three quarters");
        assertEquals(0, TrainTrackingMeasurements.sure(0.1, 0.1), 0, "no bigger than its error: none");
        assertEquals(0, TrainTrackingMeasurements.sure(0.1, 0.3), 0);
        assertEquals(0, TrainTrackingMeasurements.sure(0, 0.1), 0, "no difference");
        assertEquals(0, TrainTrackingMeasurements.sure(0, 0), 0);
    }

    @Test
    public void testArrivalsForgottenWithAnotherLoco() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start + S, start + 3 * S));
        assertNotNull(measurements.getArrivals(r));
        RosterEntry other = new RosterEntry();
        other.setId("Other");
        ThreadingUtil.runOnLayout(() -> r.setRosterEntries(List.of(other)));
        assertNull(measurements.getArrivals(r), "what it learned was the other loco's");
    }

    @Test
    public void testNoDetectorOffsetFromOneSpeed() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Measurement m = new Measurement(b, a, c);
        m.add(2.0, 400, 200.0);
        m.add(2.1, 400, 200.0);
        m.add(1.9, 400, 220.0);
        assertFalse(m.isFitted(), "speeds too close together to tell an offset from a scale");
        assertTrue(Double.isNaN(m.getAgainstProfileWithoutOffset()));
    }

    @Test
    public void testOnlyTheLeadLocosCommandsAreCompared() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        RosterEntry lead = new RosterEntry();
        lead.setId("Class 08");
        lead.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(lead);
        profile.setSpeed(500, 200, 200);
        lead.setSpeedProfile(profile);
        RosterEntry second = new RosterEntry();
        second.setId("Class 03");
        second.setDccAddress("8");
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord("Pair");
            t.setRosterEntries(List.of(lead, second));
            return t;
        });
        long start = System.nanoTime();
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.5f, true, start);
                // the second loco's command changes during the first crossing below
                listener.speedCommanded(new jmri.DccLocoAddress(8, false), 0.5f, true, start + 2 * S);
                // and the lead's own during the second
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.6f, true, start + 6 * S);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 3, "the commands reached the record");
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);

        Measurement m = ThreadingUtil.runOnGUIwithReturn(
                () -> measurements.measure(r, b, a, c, start + S, start + 3 * S));
        assertNotNull(m);
        assertEquals(1, m.getCompared(), "the lead's command didn't change: the second loco's is not the train's speed");
        assertEquals(1.0, m.getAgainstProfile(), 0.001);

        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start + 5 * S, start + 7 * S));
        assertEquals(2, m.getCrossings());
        assertEquals(1, m.getCompared(), "the lead's command changed on the way");
    }

    @Test
    public void testAWayThroughIsMeasuredByItsRouteLength() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Block d = block("D", 4, 600);
        b.setRouteLengthMm(a, d, 900); // the way to D is longer than the Block's own length
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
        long start = System.nanoTime();

        Measurement toC = ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, b, a, c, start, start + 2 * S));
        Measurement toD = ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, b, a, d, start, start + 2 * S));
        assertNotNull(toC);
        assertNotNull(toD);
        assertEquals(200, toC.getAverageSpeed(), 0.001, "no route length set: the Block's length, 400 mm in 2 s");
        assertEquals(450, toD.getAverageSpeed(), 0.001, "its route length, 900 mm in 2 s");
    }

    @Test
    public void testOnlyDetectorsAreMeasuredFrom() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Block dark = new Block("IB4", "Dark"); // no occupancy sensor
        dark.setLength(500);
        InstanceManager.getDefault(BlockManager.class).register(dark);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
        long start = System.nanoTime();

        assertTrue(TrainTrackingDetectors.isSimulated(), "no connections: no layout hardware");
        assertTrue(TrainTrackingDetectors.isDetector(b), "simulated trains' detectors are internal sensors");
        assertTrue(!TrainTrackingDetectors.isDetector(dark), "no sensor, no detector");
        assertNull(ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, dark, a, c, start, start + S)),
                "when it entered a Block with no detector isn't known");
        assertNull(ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, b, a, dark, start, start + S)),
                "nor when it left for one");

        // a layout with hardware: its internal sensors are set by logic, not by trains
        jmri.jmrix.ConnectionConfig hardware = org.mockito.Mockito.mock(jmri.jmrix.ConnectionConfig.class);
        org.mockito.Mockito.when(hardware.isSimulator()).thenReturn(false);
        InstanceManager.getDefault(jmri.jmrix.ConnectionConfigManager.class).add(hardware);
        assertTrue(!TrainTrackingDetectors.isSimulated());
        assertTrue(!TrainTrackingDetectors.isDetector(b), "an internal sensor has no hardware behind it");
        assertNull(ThreadingUtil.runOnGUIwithReturn(() -> measurements.measure(r, b, a, c, start, start + S)));

        // the train is still followed through such Blocks, with nothing counted
        join(a, b);
        join(b, c);
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.setDetection(TrainRecord.Detection.ENTIRE_TRAIN);
            r.place(List.of(a), true);
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS3").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 3, "the front entered C");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getHistory().stream().anyMatch(
                x -> x.getRule() == TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT), "B went empty under the train");
        assertTrue(measurements.getMeasurements().isEmpty(), "no crossing measured");
        assertEquals(0, measurements.getDropOuts(b), "no drop-out counted");
        assertTrue(measurements.getDropOutBlocks().isEmpty());
    }

    @Test
    public void testDropOuts() {
        Block a = block("A", 1, 1000);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            manager.newRecord("T1").place(List.of(a), false);
        });
        assertEquals(0, measurements.getDropOuts(a));
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> measurements.getDropOuts(a) == 1, "a drop-out");
        assertEquals(List.of(a), measurements.getDropOutBlocks());
    }

    @Test
    public void testDropOutsBesideADarkBlock() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");

        // Where a train could have gone on into a Block with no detector, its record's history says
        // "not seen" when its Block goes empty, not "kept after a drop-out": given here as the history gives them.
        ThreadingUtil.runOnLayout(() -> measurements.reason(r, Reason.of(Reason.Rule.NOT_SEEN, a)));
        assertEquals(0, measurements.getDropOuts(a), "it may have gone on into the Block with no detector");

        ThreadingUtil.runOnLayout(() -> measurements.reason(r, Reason.of(Reason.Rule.SEEN_AGAIN, b)));
        assertEquals(0, measurements.getDropOuts(a), "seen in another Block: it had gone on");
        assertEquals(0, measurements.getDropOuts(b));

        ThreadingUtil.runOnLayout(() -> measurements.reason(r, Reason.of(Reason.Rule.NOT_SEEN, a)));
        ThreadingUtil.runOnLayout(() -> measurements.reason(r, Reason.of(Reason.Rule.SEEN_AGAIN, a)));
        assertEquals(1, measurements.getDropOuts(a), "seen again in A, so it was a drop-out");
        assertEquals(List.of(a), measurements.getDropOutBlocks());
    }

    @Test
    public void testATrainBesideADarkBlockIsADropOutOnlyWhenSeenAgain() {
        Block a = block("A", 1, 1000);
        Block d = new Block("IB2", "D"); // no detector
        InstanceManager.getDefault(BlockManager.class).register(d);
        join(a, d);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.place(List.of(a), false);
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == TrainRecord.Confidence.ESTIMATED, "not seen");
        assertEquals(0, measurements.getDropOuts(a), "it may have gone on into D");

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> measurements.getDropOuts(a) == 1, "seen again in A, so it was a drop-out");
        assertEquals(List.of(a), measurements.getDropOutBlocks());
    }

    /**
     * A train whose lead loco's profile gives 200 mm/s for the half-speed
     * command sent to it at a moment.
     */
    private TrainRecord profiledTrain(String name, long commandNanos, List<TrainRecord.TrainComponent> components) {
        RosterEntry entry = new RosterEntry();
        entry.setId(name);
        entry.setDccAddress("7");
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord(name);
            t.setRosterEntries(List.of(entry));
            if (components != null) {
                t.setTrainComponents(components);
            }
            return t;
        });
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.5f, true, commandNanos);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getLastCommand() != null, "the command reached the record");
        return r;
    }

    /**
     * A train is compared with its speed profile only once it has had a
     * Block's length to reach the speed commanded: not in the Block after
     * the one it was placed in, nor in the Block after one its speed command
     * changed in.
     */
    @Test
    public void testATrainStillChangingSpeedIsNotCompared() {
        Block[] line = new Block[7];
        for (int i = 0; i < line.length; i++) {
            line[i] = block("Block" + (i + 1), i + 1, 400);
            if (i > 0) {
                join(line[i - 1], line[i]);
            }
        }
        RosterEntry loco = new RosterEntry();
        loco.setId("Shunter");
        loco.setDccAddress("7");
        RosterSpeedProfile speeds = new RosterSpeedProfile(loco);
        speeds.setSpeed(1000, 400, 400);
        speeds.setSpeed(500, 200, 200);
        loco.setSpeedProfile(speeds);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("Shunter");
            t.setRosterEntries(List.of(loco));
            t.place(List.of(line[0]), true);
            return t;
        });
        jmri.LocoSpeedSource.Listener[] toRecord = new jmri.LocoSpeedSource.Listener[1];
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                toRecord[0] = listener;
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), 0.5f, true, System.nanoTime());
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getLastCommand() != null, "the command reached the record");

        for (int i = 2; i <= 4; i++) {
            int n = i;
            ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS" + n).setCommandedState(Sensor.ACTIVE));
            JUnitUtil.waitFor(() -> r.getBlocks().size() == n, "the front entered Block" + n);
        }
        assertEquals(0, measurements.getMeasurements(line[1]).get(0).getCompared(),
                "Block2 crossed, started from a stand in Block1, where it was placed: not compared");
        assertEquals(1, measurements.getMeasurements(line[2]).get(0).getCompared(),
                "Block3 crossed at the speed commanded since before it entered Block2: compared");

        // a new speed, with the front in Block4
        int commands = r.getCommands().size();
        ThreadingUtil.runOnLayout(
                () -> toRecord[0].speedCommanded(new jmri.DccLocoAddress(7, false), 0.25f, true, System.nanoTime()));
        JUnitUtil.waitFor(() -> r.getCommands().size() > commands, "the new command reached the record");
        for (int i = 5; i <= 7; i++) {
            int n = i;
            ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS" + n).setCommandedState(Sensor.ACTIVE));
            JUnitUtil.waitFor(() -> r.getBlocks().size() == n, "the front entered Block" + n);
        }
        assertEquals(0, measurements.getMeasurements(line[3]).get(0).getCompared(),
                "Block4, where its speed command changed: not compared, as before");
        assertEquals(0, measurements.getMeasurements(line[4]).get(0).getCompared(),
                "Block5, the Block after: it may still have been changing speed, not compared");
        assertEquals(1, measurements.getMeasurements(line[5]).get(0).getCompared(),
                "Block6, at the new speed since before it entered Block5: compared");
        assertEquals(2, java.util.Objects.requireNonNull(measurements.getArrivals(r)).getCount(),
                "and only those two are arrivals to go by");
    }

    /**
     * A loco whose roster file gives its decoder's momentum is compared with
     * its speed profile in the first Block it enters, if its decoder had
     * brought it to the speed commanded a second or more before it entered:
     * here CV3 is 1, so half speed from a stand takes under half a second.
     * Entered sooner than that after the command, the Block is not compared.
     */
    @Test
    public void testComparedInTheFirstBlockOnceItsDecoderHasBroughtItToSpeed() throws java.io.IOException {
        java.io.File dir = new java.io.File(jmri.jmrit.roster.Roster.getDefault().getRosterFilesLocation());
        jmri.util.FileUtil.createDirectory(dir);
        java.nio.file.Files.write(new java.io.File(dir, "light.xml").toPath(),
                ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"light\" fileName=\"light.xml\" dccAddress=\"7\">"
                + "<values><CVvalue name=\"3\" value=\"1\"/><CVvalue name=\"4\" value=\"1\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Block[] line = new Block[6];
        for (int i = 0; i < line.length; i++) {
            line[i] = block("Block" + (i + 1), i + 1, 400);
            if (i > 0) {
                join(line[i - 1], line[i]);
            }
        }
        RosterEntry loco = new RosterEntry("light.xml");
        loco.setId("light");
        loco.setDccAddress("7");
        RosterSpeedProfile speeds = new RosterSpeedProfile(loco);
        speeds.setSpeed(1000, 400, 400);
        speeds.setSpeed(500, 200, 200);
        loco.setSpeedProfile(speeds);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            TrainRecord t = manager.newRecord("light");
            t.setRosterEntries(List.of(loco));
            t.place(List.of(line[0]), true);
            return t;
        });
        jmri.DccLocoAddress address = new jmri.DccLocoAddress(7, false);
        jmri.LocoSpeedSource.Listener[] toRecord = new jmri.LocoSpeedSource.Listener[1];
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                toRecord[0] = listener;
                listener.speedCommanded(address, 0.0f, true, System.nanoTime());
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
        JUnitUtil.waitFor(() -> r.getLastCommand() != null, "the stand reached the record");
        long started = System.nanoTime();
        ThreadingUtil.runOnLayout(() -> toRecord[0].speedCommanded(address, 0.5f, true, started));
        JUnitUtil.waitFor(() -> r.getCommands().size() == 2, "the start reached the record");

        // into Block2 at once, then on into Block3 and Block4
        for (int i = 2; i <= 4; i++) {
            int n = i;
            ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS" + n).setCommandedState(Sensor.ACTIVE));
            JUnitUtil.waitFor(() -> r.getBlocks().size() == n, "the front entered Block" + n);
        }
        assertEquals(0, measurements.getMeasurements(line[1]).get(0).getCompared(),
                "Block2, entered as it started: it was still picking up speed, not compared");
        assertEquals(1, measurements.getMeasurements(line[2]).get(0).getCompared(),
                "Block3: it has had Block2's length at the speed commanded, compared as before");

        // a new speed; its decoder needs a quarter of a second, and a second more is waited: 2 seconds is well past
        int commands = r.getCommands().size();
        long slowed = System.nanoTime();
        ThreadingUtil.runOnLayout(() -> toRecord[0].speedCommanded(address, 0.25f, true, slowed));
        JUnitUtil.waitFor(() -> r.getCommands().size() > commands, "the new command reached the record");
        JUnitUtil.waitFor(() -> System.nanoTime() - slowed > 2_000_000_000L, "two seconds at the new speed");
        for (int i = 5; i <= 6; i++) {
            int n = i;
            ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS" + n).setCommandedState(Sensor.ACTIVE));
            JUnitUtil.waitFor(() -> r.getBlocks().size() == n, "the front entered Block" + n);
        }
        assertEquals(0, measurements.getMeasurements(line[3]).get(0).getCompared(),
                "Block4, where its speed command changed: not compared");
        assertEquals(1, measurements.getMeasurements(line[4]).get(0).getCompared(),
                "Block5, entered with its decoder long at the new speed: compared, though it is the Block after");
    }

    @Test
    public void testArrivalsAgainstPrediction() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        long start = System.nanoTime();
        TrainRecord r = profiledTrain("Shunter", start, null);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        assertNull(measurements.getArrivals(r), "nothing compared yet");

        // the profile predicts 400 mm at 200 mm/s, 2 s: 2.5 s is 25% late, 2 s on time
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start + S, start + S + 5 * S / 2));
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start + 5 * S, start + 7 * S));
        TrainTrackingMeasurements.Arrivals arrivals = measurements.getArrivals(r);
        assertNotNull(arrivals);
        assertSame(r, arrivals.getRecord());
        assertEquals(2, arrivals.getCount());
        assertEquals(0.125, arrivals.getLate(), 0.0001, "12.5% late: the median of the two");
        assertEquals(1.4826 * 0.125, arrivals.getSpread(), 0.0001, "each 0.125 from it");
        assertEquals(List.of(arrivals), measurements.getArrivals());

        // before the command: no prediction to compare with
        ThreadingUtil.runOnLayout(() -> measurements.measure(r, b, a, c, start - 3 * S, start - S));
        assertEquals(2, arrivals.getCount());
    }

    @Test
    public void testHowLongABlockIsHeldAfterATrainHasPassed() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        join(a, b);
        long start = System.nanoTime();
        // 300 mm long, its wheels 20 mm in from each end: 260 mm detected, 1.3 s to pass at 200 mm/s
        TrainRecord r = profiledTrain("Shunter", start,
                List.of(new TrainRecord.TrainComponent("08", 300.0, 20.0, 20.0)));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        assertEquals(260, TrainTrackingMeasurements.detectedLength(r), 0.001);
        ThreadingUtil.runOnGUI(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.place(List.of(a), true);
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        TrainRecord.TrailEntry crossing = r.getTrail().get(r.getTrail().size() - 1);
        assertSame(b, crossing.getBlock());

        // A known empty 1.8 s after B occupied: 0.5 s more than the passing explains
        TrainTrackingMeasurements.Boundary m = ThreadingUtil.runOnGUIwithReturn(
                () -> measurements.left(r, a, crossing.getTimeNanos() + 1800 * MS));
        assertNotNull(m);
        assertSame(a, m.getBehind());
        assertSame(b, m.getAhead());
        assertEquals(1, m.getCount());
        assertEquals(0.5, m.getEmptyDelay(), 0.001);
        assertEquals(0, m.getSpread(), 0.0, "one measurement doesn't vary");
        ThreadingUtil.runOnLayout(() -> measurements.left(r, a, crossing.getTimeNanos() + 1600 * MS));
        assertEquals(2, m.getCount());
        assertEquals(0.4, m.getEmptyDelay(), 0.001);
        assertEquals(Math.sqrt(0.02), m.getSpread(), 0.001);
        assertEquals(List.of(m), measurements.getBoundaries());

        // and when A goes empty on the layout, it is measured again
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> m.getCount() == 3, "A going empty was measured");
    }

    @Test
    public void testHoldingTimeIsMeasuredOnTheSteadyClock() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        join(a, b);
        TrainRecord r = profiledTrain("Shunter", System.nanoTime(),
                List.of(new TrainRecord.TrainComponent("08", 300.0, 20.0, 20.0)));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnGUI(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.place(List.of(a), true);
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        TrainRecord.TrailEntry crossing = r.getTrail().get(r.getTrail().size() - 1);
        long after = crossing.getTimeNanos() + 2 * MS;
        JUnitUtil.waitFor(() -> System.nanoTime() > after, "time passed since the crossing");

        // the wall clock may not have moved on since the crossing: some systems' clocks move in steps of a
        // millisecond or more, and it can be adjusted. The time between is the steady clock's.
        ThreadingUtil.runOnLayout(() -> measurements.reason(r,
                new Reason(Reason.Rule.LEFT, a, null, null, List.of(), crossing.getTime())));
        assertEquals(1, measurements.getBoundaries().size(), "A's holding time was measured");
        assertEquals(1, measurements.getBoundaries().get(0).getCount());
    }

    @Test
    public void testNoHoldingTimeWithoutAKnownDetectedLength() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        join(a, b);
        long start = System.nanoTime();
        // wheel overhangs not entered: the default would only be a guess
        TrainRecord r = profiledTrain("Shunter", start, List.of(new TrainRecord.TrainComponent("08", 300.0)));
        assertNull(TrainTrackingMeasurements.detectedLength(r));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnGUI(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.place(List.of(a), true);
        });
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        TrainRecord.TrailEntry crossing = r.getTrail().get(r.getTrail().size() - 1);
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> measurements.left(r, a, crossing.getTimeNanos() + 1800 * MS)));
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> measurements.left(r, b, crossing.getTimeNanos() + 1800 * MS)), "not left out of B");
        assertTrue(measurements.getBoundaries().isEmpty());
    }

    @Test
    public void testAnEntryTakenLaterIsNotMeasuredFrom() {
        Block a = block("A", 1, 1000);
        Block b = block("B", 2, 400);
        Block c = block("C", 3, 600);
        Block d = block("D", 4, 600);
        join(a, b);
        join(b, c);
        join(c, d);
        TrainRecord r = profiledTrain("T1", System.nanoTime(), null);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnGUI(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            r.place(List.of(a), true);
        });
        // C shows occupied with no train to explain it
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS3").setCommandedState(Sensor.ACTIVE));
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered B");
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b)), "the rear left A");
        // B empties: the train is taken to be in C now, but its front got there some time before
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(c)), "the train was taken to be in C");
        Reason why = r.getReason(c);
        assertNotNull(why);
        assertSame(Reason.Rule.ENTERED_UNEXPLAINED, why.getRule());
        int before = measurements.getMeasurements().size();

        // the front enters D: C's crossing would be timed from the guess, so it isn't measured
        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS4").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> r.getBlocks().size() == 2, "the front entered D");
        assertSame(d, r.getTrail().get(r.getTrail().size() - 1).getBlock());
        assertEquals(before, measurements.getMeasurements().size(), "not timed from the guessed entry into C");
        assertTrue(measurements.getMeasurements(c).isEmpty());
    }

    @Test
    public void testGuessedTimeRules() {
        assertTrue(TrainTrackingMeasurements.isGuessedTime(Reason.Rule.ENTERED_UNEXPLAINED));
        assertTrue(TrainTrackingMeasurements.isGuessedTime(Reason.Rule.ENTERED_UNEXPLAINED_BEYOND));
        assertFalse(TrainTrackingMeasurements.isGuessedTime(Reason.Rule.ENTERED));
        assertFalse(TrainTrackingMeasurements.isGuessedTime(Reason.Rule.ENTERED_THROUGH_DARK));
        assertFalse(TrainTrackingMeasurements.isGuessedTime(null));
    }

    @BeforeEach
    public void setUp(@org.junit.jupiter.api.io.TempDir java.io.File tempDir) throws java.io.IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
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
