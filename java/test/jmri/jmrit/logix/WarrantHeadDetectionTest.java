package jmri.jmrit.logix;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.Throttle;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.util.JUnitUtil;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static jmri.jmrit.logix.WarrantTestLine.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs trains on a layout that detects only their heads: each occupancy
 * block's sensor is set inactive from outside as the train comes into the next
 * block, though its tail is still in the one before. Trains have no lengths,
 * the warrants share their routes, and every option is at its default. Nothing
 * but the warrants may then act on the layout, or warn of anything.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class WarrantHeadDetectionTest {

    private WarrantTestLine line;
    private final List<Block> tracks = new ArrayList<>();
    private boolean placeSecond = false;
    /** What train tracking may warn of: the names of the Blocks. */
    private String mayWarnOf = "";

    /** As it is unless the user places trains: train tracking has nothing to say. */
    @Test
    public void testNothingElseActsOnTheLayout() {
        runTwoTrains();
    }

    /** The same where the user has said where both trains are. */
    @Test
    public void testNothingElseActsWithBothTrainsPlaced() {
        line.enter("A");
        place("First");
        placeSecond = true;
        runTwoTrains();
    }

    /**
     * Where the user has placed only the first train, train tracking follows
     * it and lists the Blocks the other is in as occupied with no train to
     * explain it. That is all it does.
     */
    @Test
    public void testOnlyWarnsOfATrainNotPlaced() {
        line.enter("A");
        place("First");
        mayWarnOf = "ABC";
        runTwoTrains();
        assertEquals(List.of("C"), unexplained(), "the second train is in C");
    }

    private void place(String train) {
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(train);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(tracks.get(0)), true));
    }

    private static List<String> unexplained() {
        return ThreadingUtil.runOnGUIwithReturn(() -> InstanceManager.getDefault(TrainRecordManager.class)
                .getUnexplained().stream().map(Block::getDisplayName).collect(Collectors.toList()));
    }

    private void runTwoTrains() {
        Sensor late = InstanceManager.sensorManagerInstance().provideSensor("IS99");
        setSensor(late, Sensor.INACTIVE);
        Warrant first = line.warrant("ABCDE", "First");
        first.setShareRoute(true);
        // the train runs on in E until a sensor there is set
        first.getThrottleCommands().add(first.getThrottleCommands().size() - 1,
                new ThrottleSetting(0, "Wait Sensor", "Active", "IS99"));

        line.enter("A");
        run(first);
        waitForSpeed(first, SPEED, "the first runs");
        List<Float> firstSpeeds = speeds(first);
        headGoesFrom(first, "A", "B");
        headGoesFrom(first, "B", "C");
        headGoesFrom(first, "C", "D");

        Warrant second = line.warrant("ABC", "Second");
        second.setShareRoute(true);
        line.enter("A");
        if (placeSecond) {
            place("Second");
        }
        run(second);
        waitForSpeed(second, SPEED, "the second runs");
        List<Float> secondSpeeds = speeds(second);
        headGoesFrom(second, "A", "B");

        // this time the block behind is set late
        line.enter("E");
        assertOnlyWarrantsHold("DE", first);
        ThreadingUtil.runOnGUIDelayed(() -> line.leave("D"), 300);
        JUnitUtil.waitFor(() -> !line.block("D").isOccupied(), "D set at last");
        JUnitUtil.waitFor(() -> first.getRunningMessage().contains("IS99"), "waits for the sensor");
        assertEquals(List.of(), firstSpeeds, "the first's speed hasn't changed");
        setSensor(late, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> first.getRunMode() == Warrant.MODE_NONE, "the first is at its end");

        headGoesFrom(second, "B", "C");
        JUnitUtil.waitFor(() -> second.getRunMode() == Warrant.MODE_NONE, "the second is at its end");
        firstSpeeds.removeIf(s -> s == 0);
        secondSpeeds.removeIf(s -> s == 0);
        assertEquals(List.of(), firstSpeeds, "the first's speed was changed only to stop it");
        assertEquals(List.of(), secondSpeeds, "nor was the second's");

        // everything is as it was set, and nothing is held
        for (String name : BLOCKS.split("")) {
            boolean occupied = "CE".contains(name);
            assertEquals(occupied, line.block(name).isOccupied(), name + " is as its sensor was set");
            assertEquals(occupied ? Sensor.ACTIVE : Sensor.INACTIVE, line.block(name).getSensor().getKnownState());
            JUnitUtil.waitFor(() -> line.block(name).getWarrant() == null, name + " let go of");
            assertEquals(List.of(), holdings(name), name + " is not held");
        }
        assertNothingWarned();
    }

    private void headGoesFrom(Warrant w, String from, String to) {
        int index = w.getCurrentOrderIndex();
        line.enter(to);
        line.leave(from);
        assertEquals(index + 1, w.getCurrentOrderIndex(), w.getDisplayName() + " in " + to);
        assertEquals(w.getTrainName(), line.block(to).getValue());
        assertTrue(line.block(to).isOccupied(), to + " as set");
        assertFalse(line.block(from).isOccupied(), from + " as set");
        assertOnlyWarrantsHold(to, w);
        assertNothingWarned();
    }

    private void assertOnlyWarrantsHold(String names, Warrant w) {
        for (String name : names.split("")) {
            for (BlockHolders.Holding h : holdings(name)) {
                assertSame(w, h.getHolder(), name + " held by " + h.getDescription());
            }
        }
    }

    private List<BlockHolders.Holding> holdings(String name) {
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        List<BlockHolders.Holding> all = new ArrayList<>(holders.getHoldings(line.block(name)));
        all.addAll(holders.getHoldings(tracks.get(BLOCKS.indexOf(name))));
        return all;
    }

    private void assertNothingWarned() {
        List<String> warnings = ThreadingUtil.runOnGUIwithReturn(() ->
                InstanceManager.getDefault(TrainTrackingWarnings.class).getWarnings().stream()
                        .filter(w -> w.getKind() != TrainTrackingWarnings.Warning.Kind.UNEXPLAINED
                                || !mayWarnOf.contains(w.getBlock().getDisplayName()))
                        .map(Object::toString).collect(Collectors.toList()));
        assertEquals(List.of(), warnings, "warnings");
        List<String> blocks = unexplained();
        blocks.removeIf(mayWarnOf::contains);
        assertEquals(List.of(), blocks, "occupied with no train to explain it");
        assertTrue(line.turnout.getLockHolders().isEmpty(), "the turnout isn't locked");
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            assertEquals(List.of(), new ArrayList<>(JmriJFrame.getFrameList()), "no window");
        }
    }

    private static List<Float> speeds(Warrant w) {
        List<Float> speeds = new CopyOnWriteArrayList<>();
        w.getSpeedUtil().getThrottle().addPropertyChangeListener(e -> {
            if (Throttle.SPEEDSETTING.equals(e.getPropertyName())) {
                speeds.add((Float) e.getNewValue());
            }
        });
        return speeds;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        line = new WarrantTestLine(tempDir);
        // a Layout Editor Block for each occupancy block, as they are often made from
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        for (int i = 0; i < BLOCKS.length(); i++) {
            Block b = bm.createNewBlock("IB" + (i + 1), BLOCKS.substring(i, i + 1));
            assertNotNull(b);
            b.setSensor("IS" + (i + 1));
            b.setLength(600);
            tracks.add(b);
        }
        for (int i = 1; i < tracks.size(); i++) {
            tracks.get(i).addPath(new Path(tracks.get(i - 1), Path.WEST, Path.EAST));
            tracks.get(i - 1).addPath(new Path(tracks.get(i), Path.EAST, Path.WEST));
        }
        // train tracking as it is once it has been used
        InstanceManager.setDefault(TrainTrackingPreferences.class, new TrainTrackingPreferences());
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainTrackingWarnings.class));
        // as a Layout Editor panel does when it is opened
        jmri.jmrit.trainrecord.swing.WarningDialog.start();
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(TrainTrackingWarnings.class).dispose();
        tracks.clear();
        line.dispose();
        line = null;
        JUnitUtil.tearDown();
    }

}
