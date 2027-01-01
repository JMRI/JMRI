package jmri.implementation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockHolders;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link TrainHoldsBlockAhead}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainHoldsBlockAheadTest {

    private Block a;
    private Block b;
    private Block c;
    private Block d;
    private Turnout t;
    private TrainRecord record;

    private void command(float speed) {
        command(speed, true);
    }

    private void command(float speed, boolean forward) {
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).commanded(new TrainRecord.SpeedCommand(
                new DccLocoAddress(3, false), speed, forward, false, System.nanoTime(), Instant.now())));
    }

    @Test
    public void testBlockAheadOfAMovingTrain() {
        assertTrue(TrainHoldsBlockAhead.blocksAhead(record).isEmpty(), "no speed seen: not moving");
        command(0.5f);
        assertEquals(Set.of(c), TrainHoldsBlockAhead.blocksAhead(record), "the Block ahead, not the one behind");
        command(0.0f);
        assertTrue(TrainHoldsBlockAhead.blocksAhead(record).isEmpty(), "stopped");
    }

    @Test
    public void testOnlyWhereThePathIsSet() {
        command(0.5f);
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        assertTrue(TrainHoldsBlockAhead.blocksAhead(record).isEmpty(), "turnout set away from C");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        assertEquals(Set.of(c), TrainHoldsBlockAhead.blocksAhead(record));
    }

    @Test
    public void testFrontNotKnown() {
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b, a), false));
        command(0.5f);
        assertEquals(Set.of(c), TrainHoldsBlockAhead.blocksAhead(record), "the only Block beyond either end");
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b), false));
        assertEquals(Set.of(a, c), TrainHoldsBlockAhead.blocksAhead(record), "which way is not known: both");
    }

    /** Placed, then seen to enter a Block at one end. */
    private void placeThenEnter(Block in, Block entered, boolean atFirst) {
        ThreadingUtil.runOnLayout(() -> {
            record.place(List.of(in), true);
            ((DefaultTrainRecord) record).entered(List.of(), entered, atFirst, System.nanoTime(), Instant.now(), false);
        });
    }

    private void left(Block block) {
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).left(block, TrainRecord.Reason.Rule.LEFT));
    }

    @Test
    public void testRearFirstHoldsBeyondTheRear() {
        command(0.5f, false);
        placeThenEnter(b, c, false);
        assertEquals(List.of(b, c), record.getBlocks(), "front still in B, rear leading into C");
        assertEquals(Set.of(d), TrainHoldsBlockAhead.blocksAhead(record), "where it is going, not A behind it");
    }

    @Test
    public void testReversedInSeveralBlocks() {
        command(0.5f);
        placeThenEnter(b, c, true);
        assertEquals(Set.of(d), TrainHoldsBlockAhead.blocksAhead(record));
        command(0.0f);
        command(0.0f, false);
        assertTrue(TrainHoldsBlockAhead.blocksAhead(record).isEmpty(), "standing");
        command(0.5f, false);
        assertEquals(Set.of(a), TrainHoldsBlockAhead.blocksAhead(record), "going back the way it came");
    }

    @Test
    public void testReversedInOneBlock() {
        command(0.5f);
        placeThenEnter(a, b, true);
        left(a);
        assertEquals(List.of(b), record.getBlocks());
        assertEquals(Set.of(c), TrainHoldsBlockAhead.blocksAhead(record));
        command(0.0f);
        command(0.5f, false);
        assertEquals(Set.of(a), TrainHoldsBlockAhead.blocksAhead(record), "the Block it came from is now ahead");
        command(0.0f, false);
        command(0.5f, true);
        assertEquals(Set.of(c), TrainHoldsBlockAhead.blocksAhead(record), "and on again");
    }

    @Test
    public void testReversedWhileMovingHoldsBothWays() {
        command(0.5f);
        placeThenEnter(a, b, true);
        left(a);
        command(0.5f, false);
        assertEquals(Set.of(a, c), TrainHoldsBlockAhead.blocksAhead(record), "it may still be slowing towards C");
    }

    @Test
    public void testDirectionBeforeEnteringNotSeen() {
        placeThenEnter(a, b, true);
        left(a);
        command(0.5f);
        assertEquals(Set.of(a, c), TrainHoldsBlockAhead.blocksAhead(record), "which way forward is isn't known");
    }

    @Test
    public void testHoldingsAndReleases() {
        TrainHoldsBlockAhead source = InstanceManager.getDefault(TrainHoldsBlockAhead.class);
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        List<Block> released = new ArrayList<>();
        holders.addSource(new BlockHolders.Source() {
            @Override
            public List<BlockHolders.Holding> getHoldings(Block track) {
                return List.of();
            }

            @Override
            public void released(Block track) {
                released.add(track);
            }
        });
        assertTrue(holders.getHoldings(c).isEmpty(), "not a source until started");
        source.start();
        command(0.5f);
        List<BlockHolders.Holding> list = holders.getHoldings(c);
        assertEquals(1, list.size());
        assertSame(record, list.get(0).getHolder());
        assertTrue(list.get(0).getDescription().contains("Up Freight"), list.get(0).getDescription());
        assertTrue(holders.getHoldings(a).isEmpty(), "the Block behind is not held");

        command(0.0f);
        assertEquals(List.of(c), released, "told when the train no longer holds C");
        source.stop();
        command(0.5f);
        assertTrue(holders.getHoldings(c).isEmpty(), "stopped as a source");
    }

    /** A train record removed, as when Dispatcher's train ends, is let go of. */
    @Test
    public void testRemovedRecordIsLetGoOf() {
        TrainHoldsBlockAhead source = InstanceManager.getDefault(TrainHoldsBlockAhead.class);
        ThreadingUtil.runOnLayout(source::start);
        command(0.5f);
        assertFalse(source.getHoldings(c).isEmpty(), "held");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(TrainRecordManager.class).remove(record));
        assertTrue(source.getHoldings(c).isEmpty(), "no longer held");
        assertEquals(0, record.getPropertyChangeListeners().length, "no longer listened to");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        a = new Block("IB1", "A");
        b = new Block("IB2", "B");
        c = new Block("IB3", "C");
        d = new Block("IB4", "D");
        t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        b.addPath(new Path(a, Path.WEST, Path.EAST));
        b.addPath(new Path(c, Path.EAST, Path.WEST, new BeanSetting(t, Turnout.CLOSED)));
        c.addPath(new Path(b, Path.WEST, Path.EAST));
        c.addPath(new Path(d, Path.EAST, Path.WEST));
        record = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up Freight");
        ThreadingUtil.runOnLayout(() -> record.place(List.of(b, a), true));
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(TrainHoldsBlockAhead.class).stop();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
