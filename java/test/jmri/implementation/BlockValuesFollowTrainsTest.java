package jmri.implementation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link BlockValuesFollowTrains}, on a line of Blocks A, B, C.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockValuesFollowTrainsTest {

    private Block a;
    private Block b;
    private Block c;
    private TrainRecordManager trains;
    private TrainTrackingPreferences preferences;

    @Test
    public void testOffNothingChanges() throws JmriException {
        assertFalse(preferences.isBlockValuesFollowTrains(), "off unless chosen");
        set(a, Sensor.ACTIVE);
        TrainRecord goods = placed("Goods", a);
        passedAlong(a, "Another");
        settle();
        assertEquals("Another", a.getValue(), "as the Block left it");
        assertEquals(List.of(a), goods.getBlocks());
        assertFalse(InstanceManager.containsDefault(BlockValuesFollowTrains.class), "not even made");
    }

    @Test
    public void testAPlacedTrainIsNamed() {
        preferences.setBlockValuesFollowTrains(true);
        TrainRecord goods = placed("Goods", a);
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "A names it");
        assertTrue(a.isValueFollowed(), "not as a value someone set");
        ThreadingUtil.runOnLayout(() -> goods.setName("Up Goods"));
        JUnitUtil.waitFor(() -> "Up Goods".equals(a.getValue()), "and by its new name");
        ThreadingUtil.runOnLayout(goods::unplace);
        JUnitUtil.waitFor(() -> a.getValue() == null, "cleared when it is taken away");
    }

    @Test
    public void testTurnedOnWithTrainsAlreadyPlaced() {
        placed("Goods", b);
        preferences.setBlockValuesFollowTrains(true);
        assertEquals("Goods", b.getValue());
        assertNull(a.getValue());
    }

    /** The value a Block took from the wrong neighbour is put right. */
    @Test
    public void testAWrongValuePassedAlongIsPutRight() {
        preferences.setBlockValuesFollowTrains(true);
        TrainRecord goods = placed("Goods", a);
        TrainRecord express = placed("Express", c);
        settle();
        passedAlong(a, "Express");
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "put right");
        settle();
        assertEquals("Express", c.getValue());
        assertEquals(List.of(a), goods.getBlocks(), "no train was moved by it");
        assertEquals(List.of(c), express.getBlocks());
    }

    /** What someone sets on a Block is left alone, even if train tracking knows no such train. */
    @Test
    public void testAValueSetIsLeftAlone() {
        preferences.setBlockValuesFollowTrains(true);
        placed("Goods", a);
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "A names it");
        ThreadingUtil.runOnLayout(() -> a.setValue("Under repair"));
        settle();
        assertEquals("Under repair", a.getValue());
    }

    /** A train is named in the form it was given, such as its roster entry, in each Block it goes into. */
    @Test
    public void testARosterEntryStaysOne() throws JmriException {
        preferences.setBlockValuesFollowTrains(true);
        RosterEntry entry = new RosterEntry("47012");
        entry.setId("47012");
        set(a, Sensor.ACTIVE);
        ThreadingUtil.runOnLayout(() -> a.setValue(entry));
        JUnitUtil.waitFor(() -> trains.getByRosterEntry(entry) != null, "a train placed by it");
        settle();
        assertSame(entry, a.getValue());
        set(b, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> trains.getRecordsIn(b).size() == 1, "into B");
        passedAlong(b, "Wrong");
        JUnitUtil.waitFor(() -> entry == b.getValue(), "its roster entry in B");
        set(a, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> trains.getRecordsIn(a).isEmpty(), "out of A");
        settle();
        assertNull(a.getValue());
        assertSame(entry, b.getValue());
    }

    /** While a train isn't seen, as at a drop-out, its Block keeps its value; once it is lost, that is left alone. */
    @Test
    public void testDropOutThenLost() throws JmriException {
        preferences.setBlockValuesFollowTrains(true);
        set(a, Sensor.ACTIVE);
        TrainRecord goods = placed("Goods", a);
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "A names it");
        set(a, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> goods.getConfidence() == Confidence.ESTIMATED, "not seen");
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "still named");
        ThreadingUtil.runOnLayout(() -> trains.reportOverdue(goods, a, false));
        assertEquals(Confidence.LOST, goods.getConfidence());
        settle();
        passedAlong(a, null);
        settle();
        assertNull(a.getValue(), "left as the Block has it");
    }

    @Test
    public void testTheFirstOfTwoTrainsIsNamed() {
        preferences.setBlockValuesFollowTrains(true);
        TrainRecord second = trains.newRecord("Second");
        placed("First", b);
        ThreadingUtil.runOnLayout(() -> second.place(List.of(b), false));
        settle();
        assertEquals("First", b.getValue());
        passedAlong(b, "Neither");
        JUnitUtil.waitFor(() -> "First".equals(b.getValue()), "put right");
        passedAlong(b, "Second");
        settle();
        assertEquals("Second", b.getValue(), "is there too, so it is right");
    }

    /**
     * With Place Trains from Values Blocks Pass Along on, a value written for
     * a train doesn't place it again once it has been taken away.
     */
    @Test
    public void testAValueWrittenPlacesNoTrain() throws JmriException {
        jmri.util.JUnitUtil.initDefaultUserMessagePreferences();
        trains.setFollowedValuesUsed(true);
        assertTrue(trains.isFollowedValuesUsed());
        preferences.setBlockValuesFollowTrains(true);
        TrainRecord goods = placed("Goods", a);
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()), "A names it");
        assertTrue(BlockValuesFollowTrains.isWritten(a));
        ThreadingUtil.runOnLayoutWithJmriException(() -> {
            goods.unplace();
            a.getSensor().setKnownState(Sensor.ACTIVE); // before the value has been cleared
        });
        settle();
        assertFalse(goods.isPlaced(), "not placed by its own old value");
        JUnitUtil.waitFor(() -> a.getValue() == null, "which is cleared");
        // a value the Block itself took still places it, as that choice says
        passedAlong(a, "Goods");
        JUnitUtil.waitFor(goods::isPlaced, "placed by a value passed along");
        settle();
        assertEquals("Goods", a.getValue());
        trains.setFollowedValuesUsed(false);
    }

    @Test
    public void testOBlocksAreLeftAlone() {
        preferences.setBlockValuesFollowTrains(true);
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "Warrant's");
        placed("Goods", ob);
        settle();
        assertNull(ob.getValue());
    }

    @Test
    public void testTurnedOff() throws JmriException {
        preferences.setBlockValuesFollowTrains(true);
        set(a, Sensor.ACTIVE);
        set(b, Sensor.INACTIVE);
        placed("Goods", a);
        TrainRecord dark = placed("Unseen", b);
        JUnitUtil.waitFor(() -> "Goods".equals(a.getValue()) && "Unseen".equals(b.getValue()), "named");
        preferences.setBlockValuesFollowTrains(false);
        assertEquals("Goods", a.getValue(), "it is still there");
        assertNull(b.getValue(), "an empty Block has none, as before");
        ThreadingUtil.runOnLayout(() -> dark.place(List.of(c), false));
        settle();
        assertNull(c.getValue());
    }

    private TrainRecord placed(String name, Block block) {
        TrainRecord r = trains.newRecord(name);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(block), false));
        return r;
    }

    private static void passedAlong(Block block, Object value) {
        ThreadingUtil.runOnLayout(() -> block.followValue(value));
    }

    private static void set(Block block, int state) throws JmriException {
        ThreadingUtil.runOnLayoutWithJmriException(() -> block.getSensor().setKnownState(state));
    }

    /** Let what is queued on the layout thread (Swing thread), and what that queues, be done. */
    private static void settle() {
        for (int i = 0; i < 4; i++) {
            ThreadingUtil.runOnLayout(() -> {
            });
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        Block[] made = new Block[3];
        for (int i = 0; i < 3; i++) {
            made[i] = InstanceManager.getDefault(BlockManager.class).createNewBlock("IB" + (i + 1), "ABC".substring(i, i + 1));
            InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + (i + 1));
            made[i].setSensor("IS" + (i + 1));
        }
        a = made[0];
        b = made[1];
        c = made[2];
        a.addPath(new Path(b, Path.EAST, Path.WEST));
        b.addPath(new Path(a, Path.WEST, Path.EAST));
        b.addPath(new Path(c, Path.EAST, Path.WEST));
        c.addPath(new Path(b, Path.WEST, Path.EAST));
        trains = InstanceManager.getDefault(TrainRecordManager.class);
        preferences = new TrainTrackingPreferences();
        InstanceManager.setDefault(TrainTrackingPreferences.class, preferences);
    }

    @AfterEach
    public void tearDown() {
        preferences.setBlockValuesFollowTrains(false);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
