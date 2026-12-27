package jmri;

import java.util.ArrayList;
import java.util.List;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link BlockHolders}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockHoldersTest {

    private BlockHolders holders;

    @Test
    public void testSameTrack() {
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        Block a = new Block("IB1", "Alpha");
        Block b = new Block("IB2", "Bravo");
        Block c = new Block("IB3", "Alpha");
        assertTrue(BlockHolders.isSameTrack(a, a));
        assertFalse(BlockHolders.isSameTrack(a, b), "different names, no sensors");
        assertTrue(BlockHolders.isSameTrack(a, c), "same user name");
        assertFalse(BlockHolders.isSameTrack(a, null));
        b.setSensor("IS1");
        Block d = new Block("IB4", null);
        assertFalse(BlockHolders.isSameTrack(b, d), "no sensor on one");
        d.setSensor(s.getSystemName());
        assertTrue(BlockHolders.isSameTrack(b, d), "same sensor");
        Block g = new Block("IB7", "Bravo");
        assertTrue(BlockHolders.isSameTrack(b, g), "same name, one without a sensor");
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
        g.setSensor("IS2");
        assertFalse(BlockHolders.isSameTrack(b, g), "same name but different sensors");
        Block e = new Block("IB5", null);
        Block f = new Block("IB6", null);
        assertFalse(BlockHolders.isSameTrack(e, f), "no names, no sensors");
    }

    @Test
    public void testAllocatedSectionHoldsItsBlocks() {
        Block b = new Block("IB1", "Bravo");
        Block other = new Block("IB2", "Charlie");
        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("Main");
        s.addBlock(b);
        assertTrue(holders.getHoldings(b).isEmpty(), "free Section holds nothing");

        Object train = new Object();
        s.setState(Section.FORWARD);
        s.setAllocatedTo(train);
        List<BlockHolders.Holding> list = holders.getHoldings(b);
        assertEquals(1, list.size());
        assertSame(train, list.get(0).getHolder());
        assertTrue(list.get(0).getDescription().contains("Main"), list.get(0).getDescription());
        assertTrue(holders.getHoldings(other).isEmpty(), "another Block not held");
        assertSame(train, holders.getHolding(b, h -> h.getKind() == BlockHolders.Kind.DISPATCHER).getHolder());
        assertNull(holders.getHolding(b, h -> h.getKind() == BlockHolders.Kind.WARRANT), "only the kinds asked for");

        // a Block on the same track, as an OBlock with the same user name is
        assertEquals(1, holders.getHoldings(new Block("IB9", "Bravo")).size());

        s.setState(Section.FREE);
        assertTrue(holders.getHoldings(b).isEmpty(), "freed");
    }

    @Test
    public void testHeldForATrain() {
        TrainRecordManager records = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord train = records.newRecord("Train");
        TrainRecord other = records.newRecord("Other");
        BlockHolders.Holding own = new BlockHolders.Holding(train, BlockHolders.Kind.MANUAL_TRAIN, "Train");
        assertTrue(own.isFor(train), "held by the train itself");
        assertFalse(own.isFor(other));
        BlockHolders.Holding warrant = new BlockHolders.Holding("W1", BlockHolders.Kind.WARRANT, "Warrant W1");
        assertFalse(warrant.isFor(train), "for no train, unless it says so");
        warrant = new BlockHolders.Holding("W1", BlockHolders.Kind.WARRANT, "Warrant W1", r -> r == train);
        assertTrue(warrant.isFor(train));
        assertFalse(warrant.isFor(other));
    }

    @Test
    public void testSourcesAndReleases() {
        Block b = new Block("IB1", "Bravo");
        List<Block> released = new ArrayList<>();
        BlockHolders.Source source = new BlockHolders.Source() {
            @Override
            public List<BlockHolders.Holding> getHoldings(Block track) {
                return List.of(new BlockHolders.Holding("W1", BlockHolders.Kind.WARRANT, "Warrant W1"));
            }

            @Override
            public void released(Block track) {
                released.add(track);
            }
        };
        holders.addSource(source);
        holders.addSource(source);
        assertEquals(1, holders.getHoldings(b).size(), "a source added twice counts once");
        assertEquals("Warrant W1", holders.getHolding(b, h -> true).toString());

        Section s = InstanceManager.getDefault(SectionManager.class).createNewSection("Main");
        s.addBlock(b);
        s.setState(Section.FORWARD);
        assertTrue(released.isEmpty());
        s.setState(Section.FREE);
        assertEquals(List.of(b), released, "told when a Section is freed");
        s.setState(Section.FREE);
        assertEquals(1, released.size(), "not told again for a Section already free");

        holders.removeSource(source);
        assertTrue(holders.getHoldings(b).isEmpty());
    }

    /** A train is run automatically if any system says it is running it. */
    @Test
    public void testRunAutomatically() {
        TrainRecordManager records = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord express = records.newRecord("Express");
        TrainRecord shunter = records.newRecord("Shunter");
        holders.addSource(track -> List.of());
        assertFalse(holders.isRunAutomatically(express), "not unless a system says so");
        holders.addSource(new BlockHolders.Source() {
            @Override
            public List<BlockHolders.Holding> getHoldings(Block track) {
                return List.of();
            }

            @Override
            public boolean isRunning(TrainRecord train) {
                return train == express;
            }
        });
        assertTrue(holders.isRunAutomatically(express));
        assertFalse(holders.isRunAutomatically(shunter));
    }

    @Test
    public void testMayStillBeIn() {
        List<Block> told = new ArrayList<>();
        BlockHolders.Source source = new BlockHolders.Source() {
            @Override
            public List<BlockHolders.Holding> getHoldings(Block track) {
                return List.of();
            }

            @Override
            public void mayStillBeIn(Block track) {
                told.add(track);
            }
        };
        List<Block> tracks = List.of(new Block("IB1"), new Block("IB2"));
        holders.addSource(source);
        holders.mayStillBeIn(tracks);
        assertEquals(tracks, told);
        holders.removeSource(source);
        holders.mayStillBeIn(tracks);
        assertEquals(2, told.size(), "no longer told");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        holders = InstanceManager.getDefault(BlockHolders.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
