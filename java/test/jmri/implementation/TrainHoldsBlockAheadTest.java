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
    private Turnout t;
    private TrainRecord record;

    private void command(float speed) {
        ThreadingUtil.runOnLayout(() -> ((DefaultTrainRecord) record).commanded(new TrainRecord.SpeedCommand(
                new DccLocoAddress(3, false), speed, true, false, System.nanoTime(), Instant.now())));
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
        assertTrue(TrainHoldsBlockAhead.blocksAhead(record).isEmpty(), "which way is not known");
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

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        a = new Block("IB1", "A");
        b = new Block("IB2", "B");
        c = new Block("IB3", "C");
        t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        b.addPath(new Path(a, Path.WEST, Path.EAST));
        b.addPath(new Path(c, Path.EAST, Path.WEST, new BeanSetting(t, Turnout.CLOSED)));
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
