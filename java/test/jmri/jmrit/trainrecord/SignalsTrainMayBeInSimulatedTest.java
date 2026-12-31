package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.SignalMast;
import jmri.SignalMastLogicManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.implementation.DefaultSignalMastLogic;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Signal Mast Logic and Blocks a train may still be in, with simulated trains
 * on a line of 500 mm Blocks, A to G, with a mast before each.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(180)
public class SignalsTrainMayBeInSimulatedTest {

    private static final String STOP = "Stop";
    private static final String CLEAR = "Approach";
    private static final int FIRST = 3;
    private static final int SECOND = 4;
    /** The longest a mast may be clear with a train past it, as the hold follows the detectors on another thread. */
    private static final long MOST_NANOS = 500_000_000L;

    private Block[] b;
    private SignalMastLogicManager smlm;
    private final List<DefaultSignalMastLogic> logics = new ArrayList<>();
    /** Each mast, by the Block it faces and the Block it protects, as "AB". */
    private final Map<String, SignalMast> masts = new HashMap<>();
    private final Map<SignalMast, Block> protectedBlocks = new HashMap<>();
    private final List<String> clearWithTrainThere = new ArrayList<>();
    private final Map<SignalMast, Long> since = new HashMap<>();

    /** A mast that shows Stop unless a Block is empty. */
    private void mast(Block facing, Block ahead) {
        int n = 2 * masts.size() + 1;
        VirtualSignalMast source = new VirtualSignalMast("IF$vsm:basic:one-searchlight($" + n + ")");
        VirtualSignalMast next = new VirtualSignalMast("IF$vsm:basic:one-searchlight($" + (n + 1) + ")");
        DefaultSignalMastLogic sml = (DefaultSignalMastLogic) smlm.newSignalMastLogic(source);
        LayoutBlock lb = InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock(null,
                facing.getUserName());
        lb.initializeLayoutBlock(); // the Block of that name
        sml.setFacingBlock(lb);
        sml.setDestinationMast(next);
        Hashtable<Block, Integer> blocks = new Hashtable<>();
        blocks.put(ahead, Block.UNOCCUPIED);
        sml.setBlocks(blocks, next);
        sml.initialise();
        logics.add(sml);
        masts.put(facing.getUserName() + ahead.getUserName(), source);
        protectedBlocks.put(source, ahead);
    }

    private String aspect(String mast) {
        return masts.get(mast).getAspect();
    }

    private void waitForAspect(String mast, String aspect, String why) {
        JUnitUtil.waitFor(() -> aspect.equals(aspect(mast)), "mast " + mast + " at " + aspect + ": " + why);
    }

    private TrainRecord train(VirtualTrain t, int address, TrainRecord.Detection detection, double length, Block front,
            Block from, double frontMm) {
        SimulationTestUtil.place(t, front, from, frontMm);
        return recordOf(t, address, detection, length);
    }

    private TrainRecord recordOf(VirtualTrain t, int address, TrainRecord.Detection detection, double length) {
        RosterEntry entry = new RosterEntry();
        entry.setId("Loco " + address);
        entry.setDccAddress(Integer.toString(address));
        RosterSpeedProfile profile = new RosterSpeedProfile(entry);
        profile.setSpeed(1000, 250, 250);
        profile.setSpeed(500, 125, 125);
        entry.setSpeedProfile(profile);
        List<Block> where = new ArrayList<>();
        for (int i = b.length - 1; i >= 0; i--) {
            if (SimulationTestUtil.truth(t).getBlocks().contains(b[i])) {
                where.add(b[i]);
            }
        }
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(t.getName());
            r.setRosterEntries(List.of(entry));
            r.setDetection(detection);
            r.setLength(TrainRecord.LengthSource.ENTERED, length);
            r.place(where, true);
            return r;
        });
    }

    private static VirtualTrain virtual(String name, int address, double length, Detection detection) {
        return VirtualTrain.builder(name).loco(SimulatedLoco.builder(SimulationTestUtil.address(address)).length(200)
                .fullSpeed(250).build()).length(length).detection(detection).build();
    }

    /** Note each mast that has shown clear for a while with some of a train in the Block it protects. */
    private void look(VirtualTrain t) {
        Set<Block> there = Set.copyOf(SimulationTestUtil.truth(t).getBlocks());
        long now = System.nanoTime();
        masts.forEach((name, mast) -> {
            if (there.contains(protectedBlocks.get(mast)) && !STOP.equals(mast.getAspect())) {
                if (now - since.computeIfAbsent(mast, m -> now) > MOST_NANOS && !clearWithTrainThere.contains(name)) {
                    clearWithTrainThere.add(name);
                }
            } else {
                since.remove(mast);
            }
        });
    }

    private void runUntilFrontIn(VirtualTrain t, DccThrottle throttle, Block last) {
        throttle.setSpeedSetting(0.5f);
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (SimulationTestUtil.truth(t).getFrontBlock() != last) {
            look(t);
            assertTrue(System.nanoTime() < deadline, "in " + last.getDisplayName() + " in time");
            JUnitUtil.waitFor(20);
        }
    }

    private void stop(VirtualTrain t, DccThrottle throttle) {
        throttle.setSpeedSetting(0f);
        JUnitUtil.waitFor(() -> SimulationTestUtil.truth(t).getSpeedMmPerSecond() == 0, "stopped");
    }

    /** A train of 600 mm, only its loco detected, passes the masts from C to F. */
    private VirtualTrain passTheMasts() {
        mast(b[0], b[1]);
        mast(b[1], b[2]);
        mast(b[2], b[3]);
        mast(b[3], b[4]);
        VirtualTrain t = virtual("First", FIRST, 600, Detection.headOnly());
        train(t, FIRST, TrainRecord.Detection.HEAD_ONLY, 600, b[2], b[1], 300);
        JUnitUtil.waitFor(1000); // the signals settle
        runUntilFrontIn(t, SimulationTestUtil.throttle(FIRST), b[5]);
        return t;
    }

    @Test
    public void testStopUntilTheCoachesHaveGone() {
        smlm.setTrainMayBeInOccupied(true);
        passTheMasts();
        assertEquals(List.of(), clearWithTrainThere);
        waitForAspect("AB", CLEAR, "all of the train has left B");
        waitForAspect("BC", CLEAR, "all of the train has left C");
    }

    /** As it is without the option: the next train could be signalled into the coaches. */
    @Test
    public void testClearWithCoachesThereIfNotChosen() {
        assertFalse(smlm.isTrainMayBeInOccupied(), "off unless chosen");
        passTheMasts();
        assertTrue(clearWithTrainThere.containsAll(List.of("AB", "BC")), "with coaches there: " + clearWithTrainThere);
    }

    /** The next train goes when its mast clears: the coaches have gone by then. */
    @Test
    public void testNextTrainFollows() {
        smlm.setTrainMayBeInOccupied(true);
        mast(b[0], b[1]);
        VirtualTrain first = virtual("First", FIRST, 600, Detection.headOnly());
        VirtualTrain second = virtual("Second", SECOND, 300, Detection.entireTrain());
        // both on the track before either is followed, or the first is taken to have entered A
        SimulationTestUtil.place(first, b[2], b[1], 300);
        SimulationTestUtil.place(second, b[0], null, 350);
        recordOf(first, FIRST, TrainRecord.Detection.HEAD_ONLY, 600);
        recordOf(second, SECOND, TrainRecord.Detection.ENTIRE_TRAIN, 300);
        JUnitUtil.waitFor(1000);
        assertEquals(STOP, aspect("AB"), "coaches in B");
        SimulationTestUtil.throttle(FIRST).setSpeedSetting(0.5f);
        waitForAspect("AB", CLEAR, "the first train has left B");
        assertFalse(SimulationTestUtil.truth(first).getBlocks().contains(b[1]), "all of it");
        SimulationTestUtil.throttle(SECOND).setSpeedSetting(0.5f);
        JUnitUtil.waitFor(() -> SimulationTestUtil.truth(second).getFrontBlock() == b[1], "the second goes into B");
        waitForAspect("AB", STOP, "behind the second train");
        SimulationTestUtil.throttle(FIRST).setSpeedSetting(0f);
        SimulationTestUtil.throttle(SECOND).setSpeedSetting(0f);
    }

    /** The detector doesn't see the train for 400 mm of C. */
    @Test
    public void testDropOut() {
        smlm.setTrainMayBeInOccupied(true);
        mast(b[1], b[2]);
        SimulationTestUtil.layout().getFaults().dropOut(b[2], b[1], 50, 450);
        VirtualTrain t = virtual("First", FIRST, 300, Detection.entireTrain());
        train(t, FIRST, TrainRecord.Detection.ENTIRE_TRAIN, 300, b[1], b[0], 350);
        runUntilFrontIn(t, SimulationTestUtil.throttle(FIRST), b[4]);
        assertEquals(List.of(), clearWithTrainThere);
        waitForAspect("BC", CLEAR, "the train has left C");
    }

    /** Its own coaches don't stop a train that turns round, nor one that comes back to a Block they are in. */
    @Test
    public void testOwnHoldDoesNotStopIt() {
        smlm.setTrainMayBeInOccupied(true);
        mast(b[1], b[2]); // towards D
        mast(b[3], b[2]); // back from D
        mast(b[4], b[3]); // back from E
        VirtualTrain t = virtual("First", FIRST, 600, Detection.headOnly());
        TrainRecord r = train(t, FIRST, TrainRecord.Detection.HEAD_ONLY, 600, b[2], b[1], 300);
        DccThrottle throttle = SimulationTestUtil.throttle(FIRST);
        runUntilFrontIn(t, throttle, b[3]);
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b[3])), "its loco in D only");
        stop(t, throttle);
        assertTrue(TrainHolds.mayStillHold(b[2]).contains(r), "its coaches in C");
        waitForAspect("DC", CLEAR, "its own coaches in C");
        waitForAspect("BC", STOP, "for any other train");

        throttle.setSpeedSetting(0.5f);
        JUnitUtil.waitFor(() -> r.getBlocks().equals(List.of(b[4])), "its loco in E only");
        stop(t, throttle);
        assertTrue(TrainHolds.mayStillHold(b[2]).contains(r) && TrainHolds.mayStillHold(b[3]).contains(r),
                "still held in C and D");
        waitForAspect("ED", CLEAR, "its own coaches in D");
        waitForAspect("DC", STOP, "it isn't coming up to this one");

        throttle.setIsForward(false);
        throttle.setSpeedSetting(0.5f);
        JUnitUtil.waitFor(() -> r.getBlocks().contains(b[3]), "backing, its loco into D again");
        stop(t, throttle);
        waitForAspect("DC", r.getBlocks().equals(List.of(b[3])) || leading(r) == b[3] ? CLEAR : STOP,
                "now it is coming up to it");
        waitForAspect("BC", STOP, "for any other train");
    }

    private static Block leading(TrainRecord r) {
        List<Block> blocks = r.getBlocks();
        return r.getLeadingEnd() == TrainRecord.End.REAR ? blocks.get(blocks.size() - 1) : blocks.get(0);
    }

    /** Chosen and unchosen with a train standing there; hold turned off. */
    @Test
    public void testChosenWhileATrainIsThere() {
        mast(b[0], b[1]);
        VirtualTrain t = virtual("First", FIRST, 600, Detection.headOnly());
        train(t, FIRST, TrainRecord.Detection.HEAD_ONLY, 600, b[2], b[1], 300);
        waitForAspect("AB", CLEAR, "not chosen");
        smlm.setTrainMayBeInOccupied(true);
        waitForAspect("AB", STOP, "chosen");
        smlm.setTrainMayBeInOccupied(false);
        waitForAspect("AB", CLEAR, "not chosen");
        smlm.setTrainMayBeInOccupied(true);
        waitForAspect("AB", STOP, "chosen");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainHolds.class).setEnabled(false));
        waitForAspect("AB", CLEAR, "no Blocks are held");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initRosterConfigManager();
        SimulationTestUtil.setUpSimulatedProfile();
        b = SimulationTestUtil.line(500, "A", "B", "C", "D", "E", "F", "G");
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setSimplePreferenceState(TrainHolds.PREFERENCE_NAME, true);
        TrainHolds.startIfChosen();
        smlm = InstanceManager.getDefault(SignalMastLogicManager.class);
        smlm.setSignalLogicDelay(20);
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        // on the layout thread, after any change of theirs that waits there
        ThreadingUtil.runOnLayout(() -> logics.forEach(DefaultSignalMastLogic::dispose));
        if (InstanceManager.containsDefault(TrainHolds.class)) {
            InstanceManager.getDefault(TrainHolds.class).dispose();
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
