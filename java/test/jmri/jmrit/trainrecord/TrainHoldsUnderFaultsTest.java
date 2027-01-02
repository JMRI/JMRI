package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.TrainRecord;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedFaults;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Blocks a train may still be in, checked against simulated trains while
 * things go wrong: with Hold Blocks a Train May Still Be In on, no Block with
 * any part of a train in it, by the simulator's ground truth, may be neither
 * occupied nor held for that train; and once the train has gone on and
 * stopped, the Blocks further behind its front Block than its length are let
 * go.
 * <p>
 * Each test runs a train for each kind of detection at once, each on its own
 * line of Blocks. Each loco's momentum is known to be none and it has a speed
 * profile, so that the least distance it can have gone grows as fast as it
 * ever does: the hardest case for the holds.
 * <p>
 * As in {@link TrainHoldsSimulatedTest}, a gap counts only if it lasts longer
 * than {@link #MOST_GAP_NANOS}, as the simulator and train tracking run on
 * their own threads.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainHoldsUnderFaultsTest {

    /** The longest a Block may be neither occupied nor held while the train is in it. */
    private static final long MOST_GAP_NANOS = 1_000_000_000L;

    private static final double FULL_SPEED = 400; // mm/s at full throttle, by the speed profile
    private static final float RUN = 0.4f; // 160 mm/s
    private static final double BLOCK = 400;
    private static final double LENGTH = 600; // in two or three Blocks
    private static final double LOCO_LENGTH = 200;
    private static final double START = 300; // how far into its Block each train's front starts

    /** How a train is detected, by the simulator and in its record alike. */
    private enum Detected {
        ENTIRE_TRAIN, HEAD_ONLY, HEAD_AND_TAIL, CUSTOM
    }

    private TrainRecordManager manager;
    private final List<Line> lines = new ArrayList<>();
    private final List<Train> trains = new ArrayList<>();

    /** A line of Blocks, and a Block apart from it. */
    private static final class Line {
        final Block[] b;
        final Block apart;

        Line(String name, double... lengthsMm) {
            String[] names = new String[lengthsMm.length];
            for (int i = 0; i < names.length; i++) {
                names[i] = name + i;
            }
            b = SimulationTestUtil.line(names, lengthsMm);
            apart = SimulationTestUtil.block(name + "Apart", BLOCK);
        }
    }

    /** Something to do to a train once a condition is met. */
    private static final class Step {
        final BooleanSupplier when;
        final Runnable action;

        Step(BooleanSupplier when, Runnable action) {
            this.when = when;
            this.action = action;
        }
    }

    /** A simulated train, its record, and what is to happen to it. */
    private final class Train {
        final Line line;
        final Detected detected;
        final double length;
        final boolean hasSpeedProfile;
        final int address;
        final VirtualTrain simulated;
        final DccThrottle throttle;
        final TrainRecord record;
        final Deque<Step> steps = new ArrayDeque<>();
        final Map<Block, Long> uncoveredSince = new HashMap<>();
        final Set<String> gaps = new LinkedHashSet<>();
        long stepped = System.nanoTime();
        boolean waits = false; // for another train to start it

        Train(Line line, Detected detected, int address, int at, double trueFullSpeed) {
            this(line, detected, address, at, trueFullSpeed, LENGTH, true);
        }

        Train(Line line, Detected detected, int address, int at, double trueFullSpeed, double length,
                boolean hasSpeedProfile) {
            this.length = length;
            this.hasSpeedProfile = hasSpeedProfile;
            this.line = line;
            this.detected = detected;
            this.address = address;
            simulated = VirtualTrain.builder("T" + address)
                    .loco(SimulatedLoco.builder(SimulationTestUtil.address(address)).length(LOCO_LENGTH)
                            .fullSpeed(trueFullSpeed).build())
                    .length(length).detection(simulatedDetection(detected)).build();
            SimulationTestUtil.place(simulated, line.b[at], line.b[at - 1], START);
            record = recordFor(this);
            throttle = SimulationTestUtil.throttle(address);
        }

        SimulationTruth.TrainTruth truth() {
            return SimulationTestUtil.truth(simulated);
        }

        /** Do something once the front is in a Block and at least so far into it. */
        Train at(int block, double mm, Runnable action) {
            steps.add(new Step(() -> {
                SimulationTruth.TrainTruth t = truth();
                int i = Arrays.asList(line.b).indexOf(t.getFrontBlock());
                return i > block || (i == block && t.getFrontPositionMm() >= mm);
            }, action));
            return this;
        }

        /** Do something once it has backed until its front is in a Block and no more than so far into it. */
        Train backAt(int block, double mm, Runnable action) {
            steps.add(new Step(() -> {
                SimulationTruth.TrainTruth t = truth();
                int i = Arrays.asList(line.b).indexOf(t.getFrontBlock());
                return i < block || (i == block && t.getFrontPositionMm() <= mm);
            }, action));
            return this;
        }

        /** Do something so long after the last step. */
        Train after(double seconds, Runnable action) {
            steps.add(new Step(() -> System.nanoTime() - stepped >= (long) (seconds * 1e9), action));
            return this;
        }

        void speed(float setting) {
            throttle.setSpeedSetting(setting);
        }

        /** Go on to a Block and stop part way into it. */
        Train stopIn(int block) {
            return at(block, 250, () -> speed(0f));
        }

        void step() {
            Step next = steps.peek();
            if (next != null && next.when.getAsBoolean()) {
                steps.remove();
                next.action.run();
                stepped = System.nanoTime();
            }
        }

        /** Note each Block it has been in for too long with nothing to show it. */
        void check() {
            SimulationTruth.TrainTruth truth = truth();
            long now = System.nanoTime();
            for (Block block : line.b) {
                if (truth.getBlocks().contains(block) && block.getState() != Block.OCCUPIED
                        && !TrainHolds.mayStillHold(block).contains(record)) {
                    Long start = uncoveredSince.putIfAbsent(block, now);
                    if (start != null && now - start > MOST_GAP_NANOS) {
                        gaps.add(block.getDisplayName() + " with the front in "
                                + truth.getFrontBlock().getDisplayName());
                    }
                } else {
                    uncoveredSince.remove(block);
                }
            }
        }

        @Override
        public String toString() {
            return detected + " T" + address + " " + record.getConfidence() + " "
                    + record.getBlocks().stream().map(Block::getDisplayName).collect(Collectors.toList());
        }
    }

    private static Detection simulatedDetection(Detected detected) {
        switch (detected) {
            case HEAD_ONLY:
                return Detection.headOnly();
            case HEAD_AND_TAIL:
                return Detection.headAndTail(50);
            case CUSTOM:
                return Detection.markers(List.of(new Detection.Marker(0, LOCO_LENGTH), new Detection.Marker(400, 50)));
            default:
                return Detection.entireTrain();
        }
    }

    private static double[] blocks(int count) {
        double[] lengths = new double[count];
        Arrays.fill(lengths, BLOCK);
        return lengths;
    }

    /** The front's detector loses the train for part of a Block, however it is detected. */
    @Test
    public void testDropOutUnderTheFront() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        for (Train t : trains) {
            SimulationTestUtil.layout().getFaults().dropOut(t.line.b[3], t.line.b[2], 30, 370);
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /** The detector of the Block the train's middle is in loses it for 1.5 s, by no way it goes dark by itself. */
    @Test
    public void testDropOutUnderTheMiddle() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        for (Train t : trains) {
            // 600 mm back from 100 mm into Block 4: from 300 mm into Block 2, through 3
            loseAt(t, 4, 30, 3);
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /** The same under its rear, while it is still told to run and while it stands. */
    @Test
    public void testDropOutUnderTheRear() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        for (Train t : trains) {
            loseAt(t, 3, 30, 1);
            loseAt(t, 4, 30, 2);
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /** A detector that never shows its Block occupied. */
    @Test
    public void testDetectorDeadForGood() {
        oneOnEachLine(FULL_SPEED, blocks(7), t -> dead(t, 3));
        for (Train t : trains) {
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /** The train stands for 10 s, far longer than it would take to run clear, with its throttle still at run. */
    @Test
    public void testStalledWithItsThrottleAtRun() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        SimulatedFaults faults = SimulationTestUtil.layout().getFaults();
        for (Train t : trains) {
            faults.stallAt(t.line.b[3], t.line.b[2], 50);
            t.at(3, 49, () -> { }).after(10, () -> faults.clearStall(t.simulated));
            t.stopIn(4);
        }
        run();
        assertHeldAndLetGo(4);
    }

    /** Every loco runs 30% slower than its speed profile says. */
    @Test
    public void testSlowerThanItsSpeedProfile() {
        oneOnEachLine(FULL_SPEED * 0.7, blocks(7));
        for (Train t : trains) {
            t.stopIn(4);
        }
        run();
        assertHeldAndLetGo(4);
    }

    /** A short Block's detector doesn't see the train go over it at all. */
    @Test
    public void testShortBlockSkipped() {
        double[] lengths = blocks(7);
        lengths[3] = 100;
        oneOnEachLine(FULL_SPEED, lengths, t -> dead(t, 3));
        for (Train t : trains) {
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /**
     * Two Blocks in a row have no detector. By design a train is taken to have
     * left them only once its rear is seen to leave the Block after them (see
     * {@link jmri.implementation.TrainRecordWatcher}), so it goes on until it
     * has.
     */
    @Test
    public void testTwoBlocksWithNoDetector() {
        oneOnEachLine(FULL_SPEED, blocks(9), t -> {
            t.b[3].setSensor(null);
            t.b[4].setSensor(null);
        });
        for (Train t : trains) {
            t.stopIn(7);
        }
        run();
        assertHeldAndLetGo(7);
    }

    /** Track power goes off and every detector shows empty, on a layout that doesn't tell JMRI. */
    @Test
    public void testPowerOffNotReported() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        // and one shorter than a Block with no speed profile, let go of by what its detectors show
        trains.add(new Train(new Line("N", blocks(7)), Detected.ENTIRE_TRAIN, 9, 1, FULL_SPEED, 300, false));
        List<Sensor> were = new ArrayList<>();
        for (Train t : trains) {
            t.at(3, 60, () -> { });
        }
        run();
        for (Train t : trains) {
            SimulationTestUtil.layout().getFaults().stall(t.simulated);
        }
        for (Train t : trains) {
            for (Block block : t.line.b) {
                Sensor s = Objects.requireNonNull(block.getSensor());
                if (s.getKnownState() == Sensor.ACTIVE) {
                    were.add(s);
                    show(s, Sensor.INACTIVE);
                }
            }
            t.after(5, () -> { });
        }
        run();
        for (Sensor s : were) {
            show(s, Sensor.ACTIVE);
        }
        for (Train t : trains) {
            SimulationTestUtil.layout().getFaults().clearStall(t.simulated);
            t.stopIn(4);
        }
        run();
        assertHeldAndLetGo(4);
    }

    /**
     * The train backs far enough for its rear to go into the Block behind,
     * then goes forward into a Block whose detector never shows it.
     */
    @Test
    public void testDetectorDeadAfterReversing() {
        oneOnEachLine(FULL_SPEED, blocks(8), line -> dead(line, 4));
        for (Train t : trains) {
            t.at(3, 300, () -> t.speed(0f));
            t.after(0.3, () -> {
                t.throttle.setIsForward(false);
                t.speed(RUN);
            });
            t.backAt(3, 100, () -> t.speed(0f));
            t.after(0.3, () -> {
                t.throttle.setIsForward(true);
                t.speed(RUN);
            });
            t.stopIn(6);
        }
        run();
        assertHeldAndLetGo(6);
    }

    /**
     * A train shorter than its Block, detected all along, stands with its tail
     * just clear of the Block behind. That Block is held while the train runs,
     * as by the least it can have gone its tail may still be there, and let go
     * once it has stopped. It stays held if by the most the train can have
     * gone its tail is still there, or if its detector has dropped out before.
     */
    @Test
    public void testStandingJustClearOfTheBlockBehind() {
        for (int i = 0; i < 3; i++) {
            trains.add(new Train(new Line("S" + i, blocks(5)), Detected.ENTIRE_TRAIN, 3 + i, 1, FULL_SPEED, 300, true));
        }
        Train clear = trains.get(0);
        Train tailBehind = trains.get(1);
        Train knownToDropOut = trains.get(2);
        Block doubtful = knownToDropOut.line.b[2];
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainTrackingMeasurements.class)
                .reason(knownToDropOut.record, new TrainRecord.Reason(TrainRecord.Reason.Rule.KEPT_AFTER_DROPOUT,
                        doubtful, null, doubtful.getSensor(), List.of(), java.time.Instant.now())));
        List<String> wrong = new ArrayList<>();
        for (Train t : List.of(clear, knownToDropOut)) {
            t.at(3, 330, () -> {
                if (!isHeldBehind(t)) {
                    wrong.add(t + " let go while it ran");
                }
                t.speed(0f);
            });
        }
        tailBehind.at(3, 180, () -> {
            tailBehind.speed(0f);
            show(Objects.requireNonNull(tailBehind.line.b[2].getSensor()), Sensor.INACTIVE);
        });
        run();
        JUnitUtil.waitFor(() -> !isHeldBehind(clear), "let go once it has stopped");
        JUnitUtil.waitFor(2 * TrainHolds.UPDATE_MS);
        for (Train t : List.of(tailBehind, knownToDropOut)) {
            if (!isHeldBehind(t)) {
                wrong.add(t + " let go");
            }
        }
        assertTrue(wrong.isEmpty(), () -> String.join("; ", wrong));
    }

    private static boolean isHeldBehind(Train t) {
        return TrainHolds.mayStillHold(t.line.b[2]).contains(t.record);
    }

    /**
     * A train whose speed profile is 5% fast stops 40 mm short of the end of a
     * long Block: it is reckoned to have gone past it, but once it has stopped
     * it doesn't hold the Block ahead, which has a detector.
     */
    @Test
    public void testStandingNearTheEndOfItsBlock() {
        oneOnEachLine(FULL_SPEED / 1.05, new double[]{BLOCK, BLOCK, 1300, BLOCK, BLOCK});
        for (Train t : trains) {
            t.at(2, 1260, () -> t.speed(0f));
        }
        run();
        for (Train t : trains) {
            JUnitUtil.waitFor(() -> !TrainHolds.mayStillHold(t.line.b[3]).contains(t.record),
                    t + " no longer holds the Block ahead");
        }
        assertHeldAndLetGo(2);
    }

    /** A train runs on well into a Block whose detector never shows it, and stands there. */
    @Test
    public void testStandingInABlockWithADeadDetector() {
        oneOnEachLine(FULL_SPEED, blocks(5), line -> dead(line, 3));
        for (Train t : trains) {
            t.stopIn(3);
            t.after(4, () -> { }); // longer than it is taken to need to stop
        }
        run();
        for (Train t : trains) {
            assertEquals(Set.of(), t.gaps, t + " let go of");
            assertTrue(TrainHolds.mayStillHold(t.line.b[3]).contains(t.record), t + " held where it stands");
        }
    }

    /** With the option off, a train gone on into Blocks with no detector is held in none of its Blocks. */
    @Test
    public void testNothingHeldWhenNotChosen() {
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainHolds.class).setEnabled(false));
        oneOnEachLine(FULL_SPEED, blocks(5), line -> line.b[2].setSensor(null));
        for (Train t : trains) {
            t.at(2, 250, () -> t.speed(0f));
        }
        run();
        for (Train t : trains) {
            for (Block block : t.line.b) {
                assertTrue(TrainHolds.mayStillHold(block).isEmpty(), block.getDisplayName() + " held for nobody");
            }
        }
    }

    /** The train backs from part way into a Block, then goes forward again. */
    @Test
    public void testReversingPartWay() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        for (Train t : trains) {
            t.at(3, 150, () -> t.speed(0f));
            t.after(0.5, () -> {
                t.throttle.setIsForward(false);
                t.speed(RUN);
            });
            t.backAt(2, 100, () -> t.speed(0f));
            t.after(0.5, () -> {
                t.throttle.setIsForward(true);
                t.speed(RUN);
            });
            t.stopIn(4);
        }
        run();
        assertHeldAndLetGo(4);
    }

    /** The train slows to a crawl just after entering a Block, speeds up in the next, and slows again. */
    @Test
    public void testSpeedChangedJustAfterEntering() {
        oneOnEachLine(FULL_SPEED, blocks(7));
        for (Train t : trains) {
            t.at(2, 10, () -> t.speed(0.1f));
            t.at(2, 150, () -> t.speed(RUN));
            t.at(3, 10, () -> t.speed(0.8f));
            t.at(4, 10, () -> t.speed(0.1f));
            t.at(4, 150, () -> t.speed(RUN));
            t.stopIn(5);
        }
        run();
        assertHeldAndLetGo(5);
    }

    /**
     * Two trains of the same kind, one 800 mm behind the other, so that they
     * are never in the same Block: detection can't tell them apart in one. The
     * one ahead goes first, and is seen to enter a Block before the other
     * starts: which way it goes is known then.
     */
    @Test
    public void testTwoTrainsFollowing() {
        for (Detected d : Detected.values()) {
            Line line = new Line("F" + d.ordinal(), blocks(9));
            Train ahead = new Train(line, d, 3 + d.ordinal(), 4, FULL_SPEED);
            Train behind = new Train(line, d, 13 + d.ordinal(), 1, FULL_SPEED);
            trains.add(ahead);
            trains.add(behind);
            behind.waits = true;
            ahead.at(5, 100, () -> behind.speed(RUN));
            ahead.stopIn(7);
            behind.stopIn(5);
        }
        run();
        assertHeldAndLetGo(-1);
    }

    /** Just before the train is placed, its line's faults are set. */
    private void oneOnEachLine(double trueFullSpeed, double[] lengths,
            Consumer<Line> faults) {
        for (Detected d : Detected.values()) {
            Line line = new Line("L" + d.ordinal(), lengths);
            lines.add(line);
            faults.accept(line);
        }
        for (Detected d : Detected.values()) {
            trains.add(new Train(lines.get(d.ordinal()), d, 3 + d.ordinal(), 1, trueFullSpeed));
        }
    }

    private void oneOnEachLine(double trueFullSpeed, double[] lengths) {
        oneOnEachLine(trueFullSpeed, lengths, line -> { });
    }

    /** A Block's sensor never sees a train: what is in the Block is shown on a Block no train goes to. */
    private static void dead(Line line, int i) {
        SimulationTestUtil.layout().getFaults().swapSensors(line.b[i], line.apart);
    }

    /**
     * Once the train's front is so far into a Block, another Block's detector
     * shows empty for 1.5 s, if it shows occupied then.
     */
    private static void loseAt(Train t, int front, double mm, int lost) {
        Sensor s = Objects.requireNonNull(t.line.b[lost].getSensor());
        boolean[] was = new boolean[1];
        t.at(front, mm, () -> {
            was[0] = s.getKnownState() == Sensor.ACTIVE;
            if (was[0]) {
                show(s, Sensor.INACTIVE);
            }
        });
        t.after(1.5, () -> {
            if (was[0] && t.truth().getBlocks().contains(t.line.b[lost])) {
                show(s, Sensor.ACTIVE);
            }
        });
    }

    private static void show(Sensor s, int state) {
        ThreadingUtil.runOnLayout(() -> {
            try {
                s.setKnownState(state);
            } catch (JmriException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** Set every train going, and watch them until each has done all its steps. */
    private void run() {
        for (Train t : trains) {
            if (!t.waits && t.throttle.getSpeedSetting() <= 0) {
                t.speed(RUN);
            }
            t.stepped = System.nanoTime();
        }
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (trains.stream().anyMatch(t -> !t.steps.isEmpty())) {
            assertTrue(System.nanoTime() < deadline, "every train got where it was going in time");
            for (Train t : trains) {
                t.step();
                t.check();
            }
            JUnitUtil.waitFor(20);
        }
    }

    /**
     * With every train stopped: no Block had a train in it unshown, nor has in
     * the next 1.5 s, and those further behind than its length are let go.
     *
     * @param front the Block each stands with its front in, or -1 for where
     *              the truth says
     */
    private void assertHeldAndLetGo(int front) {
        long until = System.nanoTime() + 3 * MOST_GAP_NANOS / 2;
        while (System.nanoTime() < until) {
            trains.forEach(Train::check);
            JUnitUtil.waitFor(20);
        }
        List<String> wrong = new ArrayList<>();
        for (Train t : trains) {
            int at = Arrays.asList(t.line.b).indexOf(t.truth().getFrontBlock());
            if (front >= 0) {
                assertEquals(front, at, t + " stopped where it was to");
            }
            for (String gap : t.gaps) {
                wrong.add(t + " let go of: " + gap);
            }
            double behind = 0;
            for (int i = at - 1; i >= 0; i--) {
                if (behind >= t.length && TrainHolds.mayStillHold(t.line.b[i]).contains(t.record)) {
                    wrong.add(t + " still holds " + t.line.b[i].getDisplayName() + " with its front in "
                            + t.line.b[at].getDisplayName());
                }
                behind += t.line.b[i].getLengthMm();
            }
        }
        JUnitAppender.suppressWarnMessageStartsWith("Simulated train");
        assertTrue(wrong.isEmpty(), () -> String.join("; ", wrong));
    }

    /**
     * A record for a simulated train where the truth puts it, with a speed
     * profile, and a roster file that says it has no momentum.
     */
    private TrainRecord recordFor(Train t) {
        List<Block> where = new ArrayList<>(SimulationTestUtil.truth(t.simulated).getBlocks()); // front first
        RosterEntry entry = rosterEntry(t.address, t.hasSpeedProfile);
        TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord made = manager.newRecord("T" + t.address);
            made.setRosterEntries(List.of(entry));
            if (t.detected == Detected.CUSTOM) {
                made.setCustomMarkers(List.of(DetectionMarker.front(LOCO_LENGTH),
                        DetectionMarker.atOffset(400.0, 50.0)));
            } else {
                made.setDetection(TrainRecord.Detection.valueOf(t.detected.name()));
            }
            made.setLength(TrainRecord.LengthSource.ENTERED, t.length);
            made.place(where, true);
            return made;
        });
        JUnitUtil.waitFor(r::isPlaced, "placed");
        return r;
    }

    private static RosterEntry rosterEntry(int address, boolean hasSpeedProfile) {
        String name = "loco" + address + ".xml";
        File folder = new File(Roster.getDefault().getRosterFilesLocation());
        try {
            FileUtil.createDirectory(folder);
            Files.writeString(new File(folder, name).toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<locomotive-config><locomotive id=\"loco" + address + "\" fileName=\"" + name
                    + "\" dccAddress=\"" + address + "\"><values><CVvalue name=\"3\" value=\"0\"/>"
                    + "<CVvalue name=\"4\" value=\"0\"/></values></locomotive></locomotive-config>\n");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        RosterEntry entry = new RosterEntry(name);
        entry.setId("Loco " + address);
        entry.setDccAddress(Integer.toString(address));
        if (hasSpeedProfile) {
            RosterSpeedProfile profile = new RosterSpeedProfile(entry);
            profile.setSpeed(1000, (float) FULL_SPEED, (float) FULL_SPEED);
            profile.setSpeed(500, (float) FULL_SPEED / 2, (float) FULL_SPEED / 2);
            entry.setSpeedProfile(profile);
        }
        return entry;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        SimulationTestUtil.setUpSimulatedProfile();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setSimplePreferenceState(TrainHolds.PREFERENCE_NAME, true);
        TrainHolds.startIfChosen();
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        if (InstanceManager.containsDefault(TrainHolds.class)) {
            InstanceManager.getDefault(TrainHolds.class).dispose();
        }
        lines.clear();
        trains.clear();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
