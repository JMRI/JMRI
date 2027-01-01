package jmri.implementation;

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
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two trains either side of a junction, one of which goes on through it, with
 * nothing yet to say which: the trains each Block may hold, Block after
 * Block, until something settles it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class PossibleTrainsTest {

    private TrainRecordManager manager;
    private long nanos = 1_000_000_000L;
    private Block up;
    private Block down;
    private Block junction;
    private Block beyond;
    private Block far;
    private TrainRecord t1;
    private TrainRecord t2;

    private Block block(String name, boolean detected) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        b.setUserName(name);
        if (detected) {
            InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
            b.setSensor("IS" + name);
            set(b, Sensor.INACTIVE);
        }
        return b;
    }

    private static void join(Block a, Block b) {
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
    }

    private void set(Block b, int state) {
        nanos += 1_000_000_000L;
        long t = nanos;
        Sensor s = Objects.requireNonNull(b.getSensor(), "sensor");
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, t));
    }

    private void occupy(Block... blocks) {
        for (Block b : blocks) {
            set(b, Sensor.ACTIVE);
        }
    }

    private void empty(Block... blocks) {
        for (Block b : blocks) {
            set(b, Sensor.INACTIVE);
        }
    }

    private TrainRecord train(String name, Block at) {
        occupy(at);
        TrainRecord r = manager.newRecord(name);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(at), false));
        return r;
    }

    private void assertPossible(Block b, TrainRecord... trains) {
        assertEquals(List.of(trains), manager.getPossibleTrains(b), "possible in " + b.getDisplayName());
    }

    private void assertNoDoubt() {
        for (Block b : List.of(up, down, junction, beyond, far)) {
            assertPossible(b);
        }
        assertEquals(Set.of(), manager.getPossibleBlocks(t1));
        assertEquals(Set.of(), manager.getPossibleBlocks(t2));
        assertNotEquals(Confidence.AMBIGUOUS, t1.getConfidence());
        assertNotEquals(Confidence.AMBIGUOUS, t2.getConfidence());
    }

    @Test
    public void testPossibleTrainsAreTold() {
        List<Object> told = new ArrayList<>();
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_POSSIBLE_TRAINS, e -> told.add(e.getNewValue()));
        assertNoDoubt();
        occupy(junction);
        assertPossible(junction, t1, t2);
        assertEquals(Set.of(junction), manager.getPossibleBlocks(t1));
        assertEquals(List.of(junction), told);
        empty(junction);
        assertNoDoubt();
        assertEquals(List.of(junction, junction), told);
    }

    /** One goes on two Blocks before anything settles it: neither Block is unexplained, and both are then its. */
    @Test
    public void testCarriedOnUntilOneLeaves() {
        occupy(junction, beyond, far);
        assertPossible(beyond, t1, t2);
        assertPossible(far, t1, t2);
        assertEquals(List.of(), manager.getUnexplained());
        assertEquals(List.of(up), t1.getBlocks());
        empty(up);
        assertEquals(List.of(far, beyond, junction), t1.getBlocks(), "it was the one");
        assertEquals(Confidence.CONFIRMED, t1.getConfidence());
        assertEquals(List.of(down), t2.getBlocks());
        assertEquals(Confidence.CONFIRMED, t2.getConfidence());
        assertNoDoubt();
        empty(junction, beyond);
        assertEquals(List.of(far), t1.getBlocks());
    }

    /** The junction empties while the Block beyond shows occupied: one of them is still there. */
    @Test
    public void testKeptWhenTheFirstBlockEmpties() {
        occupy(junction, beyond);
        empty(junction);
        assertPossible(junction, t1, t2);
        assertPossible(beyond, t1, t2);
        occupy(junction);
        assertPossible(junction, t1, t2);
        empty(junction, down);
        assertEquals(List.of(beyond), t2.getBlocks());
        assertEquals(List.of(up), t1.getBlocks());
        assertNoDoubt();
    }

    /** Every Block empties again: they are where they were. */
    @Test
    public void testClearedWhenAllEmpty() {
        occupy(junction, beyond, far);
        empty(junction, beyond);
        assertPossible(far, t1, t2);
        empty(far);
        assertNoDoubt();
        assertEquals(List.of(up), t1.getBlocks());
        assertEquals(List.of(down), t2.getBlocks());
        assertEquals(List.of(), manager.getUnexplained());
    }

    /** A value on a Block further on, as from a reader there, says which train entered them all. */
    @Test
    public void testSettledByAValueFurtherOn() {
        occupy(junction, beyond);
        ThreadingUtil.runOnLayout(() -> beyond.setValue("T2"));
        assertEquals(List.of(beyond, junction, down), t2.getBlocks());
        assertEquals(List.of(up), t1.getBlocks());
        assertNoDoubt();
    }

    @Test
    public void testThroughABlockWithNoDetector() {
        Block dark = block("Dark", false);
        Block end = block("End", true);
        join(far, dark);
        join(dark, end);
        occupy(junction, beyond, far, end);
        assertPossible(end, t1, t2);
        empty(up);
        assertEquals(List.of(end, dark, far, beyond, junction), t1.getBlocks());
    }

    /** The operator says where both are: what is left occupied has no train to explain it. */
    @Test
    public void testNeitherOfThem() {
        occupy(junction, beyond);
        ThreadingUtil.runOnLayout(() -> {
            t1.place(List.of(up), false);
            t2.place(List.of(down), false);
        });
        assertNoDoubt();
        assertTrue(manager.getUnexplained().contains(beyond), "reported as before");
    }

    /** With holds on, a Block that one of them is in is held for both until it is known which; off, for neither. */
    @Test
    public void testHeldForEachPossibleTrain() {
        occupy(junction, beyond);
        TrainHolds holds = new TrainHolds(manager, false);
        InstanceManager.setDefault(TrainHolds.class, holds);
        try {
            JUnitUtil.waitFor(100);
            assertEquals(Set.of(), holds.getMayStillHold(beyond), "holds are off");
            ThreadingUtil.runOnLayout(() -> holds.setEnabled(true));
            JUnitUtil.waitFor(() -> holds.getMayStillHold(beyond).equals(Set.of(t1, t2)), "held for both");
            assertEquals(Set.of(t1, t2), holds.getMayStillHold(junction));
            assertEquals(Set.of(t2), holds.getMayStillHold(down));
            empty(up);
            JUnitUtil.waitFor(() -> holds.getMayStillHold(beyond).equals(Set.of(t1)), "held for the one it was");
            assertFalse(holds.getMayStillHold(junction).contains(t2));
            assertEquals(Set.of(t2), holds.getMayStillHold(down));
        } finally {
            ThreadingUtil.runOnLayout(() -> holds.setEnabled(false));
            holds.dispose();
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initIdTagManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        up = block("Up", true);
        down = block("Down", true);
        junction = block("Junction", true);
        beyond = block("Beyond", true);
        far = block("Far", true);
        join(up, junction);
        join(down, junction);
        join(junction, beyond);
        join(beyond, far);
        t1 = train("T1", up);
        t2 = train("T2", down);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
