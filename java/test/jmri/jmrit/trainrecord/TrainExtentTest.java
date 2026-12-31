package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecordManager;
import jmri.implementation.AbstractSensor;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link TrainExtent} and {@link TrainHolds}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainExtentTest {

    private TrainRecordManager manager;
    private long nanos = 1_000_000_000L;

    private Block detected(String name, float lengthMm) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        b.setUserName(name);
        b.setLength(lengthMm);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        set(s, Sensor.INACTIVE);
        b.setSensor(s.getSystemName());
        return b;
    }

    private static void chain(Block... blocks) {
        for (int i = 1; i < blocks.length; i++) {
            blocks[i - 1].addPath(new Path(blocks[i], 0, 0));
            blocks[i].addPath(new Path(blocks[i - 1], 0, 0));
        }
    }

    private void set(Sensor s, int state) {
        nanos += 1_000_000_000L;
        long t = nanos;
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, t));
    }

    private void occupy(Block b) {
        set(Objects.requireNonNull(b.getSensor()), Sensor.ACTIVE);
    }

    private void clear(Block b) {
        set(Objects.requireNonNull(b.getSensor()), Sensor.INACTIVE);
    }

    private TrainRecord placed(TrainRecord.Detection detection, Double lengthMm, boolean frontKnown, Block... blocks) {
        for (Block b : blocks) {
            occupy(b);
        }
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = manager.newRecord("T1");
            r.setDetection(detection);
            r.setLength(TrainRecord.LengthSource.ENTERED, lengthMm);
            r.place(List.of(blocks), frontKnown);
            return r;
        });
    }

    /** Move a train's head from one Block into the next. */
    private void move(Block from, Block to) {
        occupy(to);
        clear(from);
    }

    private static List<Block> blocks(List<TrainExtent.Entry> extent) {
        List<Block> list = new ArrayList<>();
        extent.forEach(e -> list.add(e.getBlock()));
        return list;
    }

    @Test
    public void testHeadOnlyHoldsBackByItsLength() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        Block d = detected("D", 500);
        chain(a, b, c, d);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, a);
        move(a, b);
        move(b, c);
        assertEquals(List.of(c), r.getBlocks(), "the record has the head in C only");

        List<TrainExtent.Entry> extent = TrainExtent.of(r);
        assertEquals(List.of(c, b, a), blocks(extent), "600 mm behind the head: past B (500 mm) into A");
        assertEquals(TrainExtent.Kind.HERE, extent.get(0).getKind());
        assertEquals(TrainExtent.Kind.MAY_STILL_BE_HERE, extent.get(1).getKind());
        assertEquals(TrainRecord.End.REAR, extent.get(1).getEnd());
        assertEquals(600.0, extent.get(1).getLengthMm(), 0.001, "the whole length, as the loco's isn't known");

        r.setLength(TrainRecord.LengthSource.ENTERED, 400.0);
        assertEquals(List.of(c, b), blocks(TrainExtent.of(r)), "400 mm: within B");
    }

    @Test
    public void testABlockWithNoLengthHoldsTheNextToo() {
        Block a = detected("A", 500);
        Block b = detected("B", 0); // no length entered
        Block c = detected("C", 500);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 100.0, true, a);
        move(a, b);
        move(b, c);
        assertEquals(List.of(c, b, a), blocks(TrainExtent.of(r)),
                "B counts as nothing, so even a short train may still be in A");
    }

    @Test
    public void testEveryTrainWithALengthIsHeldBackByIt() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 900.0, true, a);
        move(a, b);
        move(b, c);
        assertEquals(List.of(c), r.getBlocks(), "detection shows it in C only");
        assertEquals(List.of(c, b, a), blocks(TrainExtent.of(r)),
                "Entire Train: with no estimate of how far its front has gone, A and B may still hold its rear");
        r.setDetection(TrainRecord.Detection.HEAD_AND_TAIL);
        assertEquals(List.of(c, b, a), blocks(TrainExtent.of(r)), "Head and Tail: the same");
        r.setLength(TrainRecord.LengthSource.ENTERED, 400.0);
        assertEquals(List.of(c, b), blocks(TrainExtent.of(r)), "400 mm: within B");
    }

    @Test
    public void testATrainGoingToAndFroBetweenTwoBlocks() {
        Block z = detected("Z", 500);
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        chain(z, a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, z);
        move(z, a);
        move(a, b);
        assertEquals(List.of(b, a, z), blocks(TrainExtent.of(r)), "600 mm: past A (500 mm) into Z");
        for (int i = 0; i < 3; i++) {
            move(b, a); // wholly back out of B
            assertEquals(List.of(a), r.getBlocks());
            move(a, b); // and in again
            assertEquals(List.of(b), r.getBlocks());
            assertEquals(List.of(b, a, z), blocks(TrainExtent.of(r)), "the same as before it went back");
        }
    }

    @Test
    public void testATrainThatWentBackAnotherWay() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        Block s = detected("S", 500);
        chain(a, b, c);
        chain(s, b);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 900.0, true, b, a);
        occupy(c);
        clear(a);
        occupy(s); // backs from C and B into S, which joins A in B
        clear(c);
        assertEquals(List.of(b, s), r.getBlocks());
        occupy(c); // and forward into C again
        assertEquals(List.of(c, b, s), r.getBlocks());
        clear(s);
        clear(b);
        assertEquals(List.of(c), r.getBlocks());
        assertEquals(List.of(c, b, s), blocks(TrainExtent.of(r)), "its rear may still be in S, not in A");
    }

    @Test
    public void testBackThroughABlockWithNoDetectorOnEveryLap() {
        Block a = detected("A", 500);
        Block dark = InstanceManager.getDefault(BlockManager.class).provideBlock("IBDARK");
        dark.setLength(200);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(a, dark, b, c, a);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 1000.0, true, a);
        for (int lap = 1; lap <= 3; lap++) {
            move(a, b);
            Set<Block> held = Set.copyOf(blocks(TrainExtent.of(r)));
            assertEquals(lap == 1 ? Set.of(b, dark, a) : Set.of(b, dark, a, c), held,
                    "lap " + lap + ": 1000 mm behind its head, as far as it is known to have come");
            move(b, c);
            move(c, a);
        }
    }

    @Test
    public void testPlacedWithItsFrontNotKnownAndLeavingByTheOtherEnd() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 900.0, false, a, b);
        occupy(c);
        clear(a);
        clear(b);
        assertEquals(List.of(c), r.getBlocks());
        assertEquals(List.of(c, b, a), blocks(TrainExtent.of(r)), "it came through B, with its rear in A");
    }

    @Test
    public void testNoLengthNoHold() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, null, true, a);
        move(a, b);
        assertEquals(List.of(b), blocks(TrainExtent.of(r)), "no length: nothing beyond what is seen");
    }

    @Test
    public void testFrontNotKnownHoldsBothWays() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, false, b);
        assertEquals(Set.of(a, b, c), Set.copyOf(blocks(TrainExtent.of(r))),
                "which way the rest of the train lies isn't known: both neighbours along set paths");
    }

    private List<Block> in(TrainRecord r) {
        return ThreadingUtil.runOnGUIwithReturn(() -> blocks(TrainExtent.of(r)));
    }

    /**
     * A train detected all along, with no roster entry so no speed known, runs
     * over a turnout Block into a siding and stands there. The siding is
     * longer than the train, and the turnout Block reads empty, by a detector
     * never seen to drop out: the turnout Block is let go.
     */
    @Test
    public void testWholeTrainSeenToLeaveLetsGoOfTheBlockBehind() {
        Block main = detected("Main", 600);
        Block turnout = detected("Turnout", 600);
        Block siding = detected("Siding", 600);
        chain(main, turnout, siding);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 203.2, true, main);
        occupy(turnout);
        assertEquals(List.of(turnout, main), in(r), "seen in both");
        clear(main);
        assertEquals(List.of(turnout), in(r), "Main reads empty, and it fits in the turnout Block");
        move(turnout, siding);
        assertEquals(List.of(siding), in(r), "the turnout Block reads empty, and it fits in the siding");
        // another train comes into the turnout Block from Main: what it shows is that train
        occupy(main);
        TrainRecord other = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord o = manager.newRecord("T2");
            o.place(List.of(main), false);
            return o;
        });
        move(main, turnout);
        assertEquals(List.of(turnout), other.getBlocks(), "the other train is in the turnout Block");
        assertEquals(List.of(siding), in(r), "the turnout Block shows the other train, not this one");
        move(turnout, main);
        ThreadingUtil.runOnGUI(() -> manager.remove(other));
        clear(main);
        // back over the turnout Block and forward again
        move(siding, turnout);
        move(turnout, main);
        move(main, turnout);
        assertEquals(List.of(turnout), in(r), "to and fro: Main reads empty, and it fits in the turnout Block");
    }

    /** The detector of the Block behind has been seen to drop out: its reading empty doesn't let it go. */
    @Test
    public void testABlockWhoseDetectorDropsOutIsKeptBehind() {
        JUnitUtil.initConnectionConfigManager(); // no hardware: the Blocks' sensors are their detectors
        Block a = detected("A", 600);
        Block b = detected("B", 600);
        Block c = detected("C", 600);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 203.2, true, a);
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainTrackingMeasurements.class).reason(r,
                new TrainRecord.Reason(TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT, a, null, a.getSensor(),
                        List.of(), java.time.Instant.now())));
        move(a, b);
        assertEquals(List.of(b, a), in(r), "A's detector has dropped out before");
        move(b, c);
        assertEquals(List.of(c), in(r), "into C: B reads empty, by a detector that has not dropped out");
    }

    /** Lost for a moment in the Block it has gone into: the Block behind is let go of once it has been seen again a while. */
    @Test
    public void testLetGoOfOnceSeenAgainAfterADropOut() {
        Block a = detected("A", 600);
        Block b = detected("B", 600);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 203.2, true, a);
        occupy(b);
        clear(a);
        clear(b);
        assertEquals(List.of(b, a), in(r), "not seen: it may have stalled with its rear in A");
        long before = System.nanoTime();
        occupy(b);
        assertEquals(List.of(b, a), in(r), "just seen again: its rear may be seen a little later");
        JUnitUtil.waitFor(() -> in(r).equals(List.of(b)), "A let go of");
        assertTrue(System.nanoTime() - before >= (TrainExtent.SEEN_AGAIN_MS - 100) * 1000000, "not at once");
        clear(b);
        assertTrue(in(r).contains(a), "lost again");
    }

    /** Seen only in a Block shorter than itself: a part of it is still behind, whatever the detector says. */
    @Test
    public void testWholeTrainLongerThanItsBlockIsKeptBehind() {
        Block a = detected("A", 600);
        Block b = detected("B", 150);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, 203.2, true, a);
        move(a, b);
        assertEquals(List.of(b, a), in(r), "53 mm of it must still be in A");
        ThreadingUtil.runOnLayout(() -> b.setLength(0));
        assertEquals(List.of(b, a), in(r), "B's length isn't known: nothing says it fits");
    }

    /** Only its front is detected: the rest of it may be in A, which never shows it. */
    @Test
    public void testHeadOnlyIsKeptBehindThoughItFits() {
        Block a = detected("A", 600);
        Block b = detected("B", 600);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 203.2, true, a);
        move(a, b);
        assertEquals(List.of(b, a), in(r));
    }

    @Test
    public void testWhatMarkersLeaveUncovered() {
        Block a = detected("A", 500);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 1000.0, true, a);
        assertArrayEquals(new double[]{0, 1000}, TrainExtent.uncovered(r), 0.001, "Head Only, loco length not known");
        ThreadingUtil.runOnGUI(() -> r.setCustomMarkers(List.of(DetectionMarker.front(200.0),
                DetectionMarker.atOffset(500.0, 100.0))));
        assertArrayEquals(new double[]{0, 400}, TrainExtent.uncovered(r), 0.001, "a lit coach ending at 600 mm");
        ThreadingUtil.runOnGUI(() -> r.setCustomMarkers(List.of(DetectionMarker.atOffset(300.0, 100.0))));
        assertArrayEquals(new double[]{300, 600}, TrainExtent.uncovered(r), 0.001, "one marker part way along");
        ThreadingUtil.runOnGUI(() -> r.setCustomMarkers(List.of(DetectionMarker.atOffset(null, 100.0))));
        assertArrayEquals(new double[]{1000, 1000}, TrainExtent.uncovered(r), 0.001,
                "a marker anywhere: the whole length either way");
        r.setDetection(TrainRecord.Detection.HEAD_AND_TAIL);
        assertArrayEquals(new double[]{0, 0}, TrainExtent.uncovered(r), 0.001);
    }

    @Test
    public void testGoneOnIntoTrackWithNoDetector() {
        Block z = detected("Z", 500);
        Block a = detected("A", 500);
        Block dark = InstanceManager.getDefault(BlockManager.class).provideBlock("IBDARK");
        Block ghost = detected("GHOST", 200);
        ghost.setIsGhost(true);
        Block b = detected("B", 500);
        chain(z, a, dark, ghost, b);
        TrainRecord r = placed(TrainRecord.Detection.ENTIRE_TRAIN, null, true, z);
        move(z, a);
        assertEquals(List.of(a), blocks(TrainExtent.of(r)), "seen in A");
        clear(a);
        assertEquals(List.of(a), r.getBlocks(), "the record keeps it in A");
        List<TrainExtent.Entry> extent = TrainExtent.of(r);
        assertEquals(List.of(a, dark, ghost), blocks(extent), "it may be in either of the next two, not back in Z");
        assertEquals(TrainRecord.End.FRONT, extent.get(1).getEnd());
        occupy(b);
        assertFalse(blocks(TrainExtent.of(r)).contains(a), "seen in B, it has left A");
        assertTrue(blocks(TrainExtent.of(r)).contains(b));
    }

    /** A train led by loco 7, placed, whose loco was told to run at a speed that long ago. */
    private TrainRecord commanded(float speed, long nanosAgo, Block block) {
        jmri.jmrit.roster.RosterEntry entry = new jmri.jmrit.roster.RosterEntry();
        entry.setId("Class 08");
        entry.setDccAddress("7");
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord("Shunter");
            t.setRosterEntries(List.of(entry));
            t.place(List.of(block), true);
            return t;
        });
        command(speed, System.nanoTime() - nanosAgo);
        JUnitUtil.waitFor(() -> r.getCommands().size() == 1, "the command reached the record");
        return r;
    }

    private void command(float speed, long atNanos) {
        jmri.LocoSpeedSource source = new jmri.LocoSpeedSource() {
            @Override
            public void addLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
                listener.speedCommanded(new jmri.DccLocoAddress(7, false), speed, true, atNanos);
            }

            @Override
            public void removeLocoSpeedListener(jmri.LocoSpeedSource.Listener listener) {
            }
        };
        ThreadingUtil.runOnLayout(() -> InstanceManager.store(source, jmri.LocoSpeedSource.class));
    }

    @Test
    public void testGoneOnIntoABlockThatDoesntSeeIt() {
        // at 200 mm/s through A, 500 mm: when A empties it has gone on into B, whose detector doesn't see it, or A's
        // detector has lost it; after 2.5 s it may have run out of A
        Block z = detected("Z", 500);
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(z, a, b, c);
        occupy(z);
        TrainRecord r = commanded(0.5f, System.nanoTime() - 1, z); // before anything else here
        jmri.jmrit.roster.RosterEntry entry = (jmri.jmrit.roster.RosterEntry) r.getFirstRosterEntry();
        jmri.jmrit.roster.RosterSpeedProfile profile = new jmri.jmrit.roster.RosterSpeedProfile(entry);
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        move(z, a);
        clear(a);
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();
        assertEquals(List.of(a), blocks(TrainExtent.of(r, entered + 2_000_000_000L)), "400 mm into A");
        assertEquals(List.of(a, b), blocks(TrainExtent.of(r, entered + 3_000_000_000L)), "it may be in B, not beyond");
        assertEquals(TrainExtent.Kind.MAY_STILL_BE_HERE, TrainExtent.of(r, entered + 3_000_000_000L).get(1).getKind());
        occupy(a);
        assertEquals(List.of(a), blocks(TrainExtent.of(r, entered + 3_000_000_000L)), "seen in A again");
    }

    @Test
    public void testParkedWithNoDetectorHoldsOnlyItsOwnBlock() {
        // two Blocks of a yard with no detectors: the train stands where it was put until it is told to move
        Block a = InstanceManager.getDefault(BlockManager.class).provideBlock("IBYARD1");
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IBYARD2");
        chain(a, b);
        TrainRecord r = commanded(0f, 60_000_000_000L, a);
        assertEquals(List.of(a), blocks(TrainExtent.of(r)), "nothing says it has moved");
        command(0.4f, System.nanoTime());
        JUnitUtil.waitFor(() -> r.getCommands().size() == 2, "told to move");
        assertEquals(List.of(a, b), blocks(TrainExtent.of(r)));
    }

    @Test
    public void testParkedTrainNoLongerSeenHoldsOnlyItsOwnBlock() {
        // as when the power to its siding is turned off
        Block a = detected("A", 500);
        Block dark = InstanceManager.getDefault(BlockManager.class).provideBlock("IBDARK");
        chain(a, dark);
        occupy(a);
        TrainRecord r = commanded(0f, 60_000_000_000L, a);
        clear(a);
        assertEquals(TrainRecord.Confidence.ESTIMATED, r.getConfidence());
        assertEquals(List.of(a), blocks(TrainExtent.of(r)), "it had stopped long before");
        command(0.4f, System.nanoTime());
        JUnitUtil.waitFor(() -> r.getCommands().size() == 2, "told to move");
        assertEquals(List.of(a, dark), blocks(TrainExtent.of(r)));
    }

    @Test
    public void testDropOutHeldUntilTheFrontHasSurelyGoneFarEnough(@TempDir File tempDir) throws IOException {
        Block a = detected("A", 1000);
        Block b = detected("B", 3000);
        chain(a, b);
        // its momentum CVs read as 0: a CV not read would be taken as the slowest, and nothing let go
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        File dir = new File(jmri.jmrit.roster.Roster.getDefault().getRosterFilesLocation());
        jmri.util.FileUtil.createDirectory(dir);
        Files.write(new File(dir, "cv0.xml").toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config><locomotive id=\"cv0\" fileName=\"cv0.xml\" dccAddress=\"7\">"
                + "<values><CVvalue name=\"3\" value=\"0\"/><CVvalue name=\"4\" value=\"0\"/></values>"
                + "</locomotive></locomotive-config>\n").getBytes(StandardCharsets.UTF_8));
        jmri.jmrit.roster.RosterEntry entry = new jmri.jmrit.roster.RosterEntry("cv0.xml");
        entry.setId("Class 08");
        entry.setDccAddress("7");
        jmri.jmrit.roster.RosterSpeedProfile profile = new jmri.jmrit.roster.RosterSpeedProfile(entry);
        profile.setSpeed(1000, 400, 400); // 400 mm/s at full setting
        profile.setSpeed(500, 200, 200);
        entry.setSpeedProfile(profile);
        occupy(a);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord("Shunter");
            t.setRosterEntries(List.of(entry));
            t.setTrainComponents(List.of(new TrainRecord.TrainComponent("Shunter", 300.0, 20.0, 15.0)));
            t.place(List.of(a), true);
            return t;
        });
        assertEquals(TrainRecord.Detection.ENTIRE_TRAIN, r.getDetection(), "detected along its whole length");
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
        // its front enters B, and A reads empty: the train has left it, or its detection dropped out; at the
        // real time, as the loco's commands are
        ThreadingUtil.runOnLayout(() -> Objects.requireNonNull(b.getSensor()).setCommandedState(Sensor.ACTIVE));
        ThreadingUtil.runOnLayout(() -> Objects.requireNonNull(a.getSensor()).setCommandedState(Sensor.INACTIVE));
        assertEquals(List.of(b), r.getBlocks(), "the record has it in B only");
        long entered = r.getTrail().get(r.getTrail().size() - 1).getTimeNanos();

        // at least 200 mm/s / 1.5, the default arrival allowance: 133 mm/s
        long early = entered + 2_000_000_000L; // 2 s: its front surely 267 mm + 20 mm overhang into B
        List<Block> held = ThreadingUtil.runOnGUIwithReturn(() -> blocks(TrainExtent.of(r, early)));
        assertEquals(List.of(b, a), held, "300 mm long, its rear may still be 13 mm back in A");

        long later = entered + 3_000_000_000L; // 3 s: 420 mm, more than its length
        held = ThreadingUtil.runOnGUIwithReturn(() -> blocks(TrainExtent.of(r, later)));
        assertEquals(List.of(b), held, "its rear has surely left A");
    }

    @Test
    public void testHoldsOnlyWhileChosen() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        Block c = detected("C", 500);
        chain(a, b, c);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, a);
        TrainHolds holds = new TrainHolds(manager, false);
        move(a, b);
        move(b, c);
        ThreadingUtil.runOnLayout(() -> { }); // let any changes pass
        assertTrue(holds.getMayStillHold(a).isEmpty() && holds.getMayStillHold(b).isEmpty() && holds.getMayStillHold(c).isEmpty(),
                "off: no Block is given any train");

        ThreadingUtil.runOnLayout(() -> holds.setEnabled(true));
        JUnitUtil.waitFor(() -> holds.getMayStillHold(a).contains(r), "on: A may still hold the train's rear");
        assertEquals(Set.of(r), holds.getMayStillHold(b));
        assertEquals(Set.of(r), holds.getMayStillHold(c), "and the Block it is seen in");
        assertEquals(1, holds.getEntries(a).size());
        List<jmri.BlockHolders.Holding> holdings = InstanceManager.getDefault(jmri.BlockHolders.class).getHoldings(a);
        assertEquals(1, holdings.size(), "A is held, through BlockHolders");
        assertEquals(jmri.BlockHolders.Kind.TRAIN_MAY_BE_IN, holdings.get(0).getKind());
        assertSame(r, holdings.get(0).getHolder());
        List<Block> released = new java.util.concurrent.CopyOnWriteArrayList<>();
        jmri.BlockHolders.Source listening = new jmri.BlockHolders.Source() {
            @Override
            public List<jmri.BlockHolders.Holding> getHoldings(Block track) {
                return List.of();
            }

            @Override
            public void released(Block track) {
                released.add(track);
            }
        };
        InstanceManager.getDefault(jmri.BlockHolders.class).addSource(listening);

        Block d = detected("D", 500);
        chain(c, d);
        move(c, d);
        JUnitUtil.waitFor(() -> !holds.getMayStillHold(a).contains(r), "A is let go as the train moves on");
        assertTrue(released.contains(a), "those waiting for track are told A is let go");
        assertTrue(InstanceManager.getDefault(jmri.BlockHolders.class).getHoldings(a).isEmpty(), "A no longer held");
        InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(listening);
        assertEquals(Set.of(r), holds.getMayStillHold(d));

        ThreadingUtil.runOnLayout(() -> holds.setEnabled(false));
        JUnitUtil.waitFor(() -> holds.getMayStillHold(d).isEmpty() && holds.getMayStillHold(c).isEmpty()
                && holds.getMayStillHold(b).isEmpty(), "off again: every Block cleared");
        holds.dispose();
    }

    @Test
    public void testATrainThatCantBeWorkedOutDoesntStopTheOthers() {
        java.util.concurrent.atomic.AtomicBoolean fails = new java.util.concurrent.atomic.AtomicBoolean();
        Block a = new Block("IBA", "A") {
            @Override
            public float getLengthMm() {
                if (fails.get()) {
                    throw new IllegalStateException("for this test");
                }
                return 500;
            }
        };
        InstanceManager.getDefault(BlockManager.class).register(a);
        Sensor sensorA = InstanceManager.getDefault(SensorManager.class).provideSensor("ISA");
        set(sensorA, Sensor.INACTIVE);
        a.setSensor(sensorA.getSystemName());
        Block b = detected("B", 500);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, a);
        move(a, b);
        Block c = detected("C", 500);
        Block d = detected("D", 500);
        chain(c, d);
        occupy(c);
        TrainRecord other = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord t = manager.newRecord("T2");
            t.setDetection(TrainRecord.Detection.HEAD_ONLY);
            t.setLength(TrainRecord.LengthSource.ENTERED, 600.0);
            t.place(List.of(c), true);
            return t;
        });
        move(c, d);

        fails.set(true);
        TrainHolds holds = new TrainHolds(manager, true);
        JUnitUtil.waitFor(() -> holds.getMayStillHold(c).contains(other) && holds.getMayStillHold(d).contains(other),
                "the other train's Blocks held");
        assertEquals(Set.of(r), holds.getMayStillHold(b), "and the Block it is seen in, for the one that fails");
        jmri.util.JUnitAppender.assertWarnMessage("Can't work out where train T1 may be");
        fails.set(false);
        JUnitUtil.waitFor(() -> holds.getMayStillHold(a).contains(r), "worked out again when it can be");
        fails.set(true);
        ThreadingUtil.runOnLayout(() -> { });
        JUnitUtil.waitFor(600); // past another round
        assertEquals(Set.of(r), holds.getMayStillHold(a), "what was held stays held");
        fails.set(false);
        holds.dispose();
    }

    @Test
    public void testStartIfChosenAndTrainsAddedLater() {
        TrainHolds.startIfChosen();
        assertTrue(!InstanceManager.containsDefault(TrainHolds.class), "not chosen: nothing made");
        InstanceManager.getDefault(jmri.UserPreferencesManager.class)
                .setSimplePreferenceState(TrainHolds.PREFERENCE_NAME, true);
        TrainHolds.startIfChosen();
        assertTrue(InstanceManager.containsDefault(TrainHolds.class), "chosen: started");
        TrainHolds holds = InstanceManager.getDefault(TrainHolds.class);
        assertTrue(holds.isEnabled());

        // a train made after holding started is held too
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, a);
        move(a, b);
        JUnitUtil.waitFor(() -> holds.getMayStillHold(a).contains(r), "held");
        holds.dispose();
    }

    @Test
    public void testARemovedTrainIsLetGo() {
        Block a = detected("A", 500);
        Block b = detected("B", 500);
        chain(a, b);
        TrainRecord r = placed(TrainRecord.Detection.HEAD_ONLY, 600.0, true, a);
        TrainHolds holds = new TrainHolds(manager, true);
        move(a, b);
        JUnitUtil.waitFor(() -> holds.getMayStillHold(a).contains(r), "held");
        ThreadingUtil.runOnLayout(() -> manager.remove(r));
        JUnitUtil.waitFor(() -> holds.getMayStillHold(a).isEmpty() && holds.getMayStillHold(b).isEmpty(), "let go");
        holds.dispose();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
