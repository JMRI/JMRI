package jmri.jmrit.entryexit;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

import jmri.*;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.entryexit.configurexml.EntryExitPairsXml;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

/**
 * Entry/Exit routes as holders of track, and the option to keep off track
 * that other systems hold.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class EntryExitHoldsTrackTest {

    private HashMap<String, LayoutEditor> panels = new HashMap<>();
    private EntryExitPairs eep;
    private LayoutBlockManager lbm;
    private DestinationPoints dp;
    private Block east;
    private Block main;
    private final List<Block> released = new ArrayList<>();
    private final List<BlockHolders.Holding> otherHoldings = new ArrayList<>();
    private final BlockHolders.Source recorder = new BlockHolders.Source() {
        @Override
        public List<BlockHolders.Holding> getHoldings(Block track) {
            return track == main ? otherHoldings : List.of();
        }

        @Override
        public void released(Block track) {
            synchronized (released) {
                released.add(track);
            }
        }
    };

    private void requestRoute() {
        ThreadingUtil.runOnLayout(() -> eep.setSingleSegmentRoute(dp.getSystemName()));
        JUnitUtil.waitFor(() -> !eep.isSettingRoutes(), "route setting finished");
    }

    private static void occupy(Block b) throws JmriException {
        Objects.requireNonNull(b.getSensor(), b.getDisplayName()).setState(Sensor.ACTIVE);
    }

    @Test
    public void testActiveRouteHoldsItsBlocks() throws JmriException {
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        assertTrue(holders.getHoldings(main).isEmpty(), "nothing held before the route is set");
        requestRoute();
        assertTrue(dp.isActive(), "route active");
        List<BlockHolders.Holding> list = holders.getHoldings(main);
        assertEquals(1, list.size());
        assertEquals(BlockHolders.Kind.ENTRY_EXIT, list.get(0).getKind());
        assertSame(dp, list.get(0).getHolder());
        assertTrue(list.get(0).getDescription().contains(dp.getDisplayName()), list.get(0).getDescription());

        occupy(east);
        occupy(main);
        JUnitUtil.waitFor(() -> !dp.isActive(), "route cleared down by the train");
        JUnitUtil.waitFor(() -> {
            synchronized (released) {
                return released.contains(main);
            }
        }, "told the route let go of the Block");
        assertTrue(holders.getHoldings(main).isEmpty(), "held no longer");
    }

    /**
     * A route is set for the train at its entry, which may use the Blocks it
     * holds: it isn't held for any other train, nor before it is set.
     */
    @Test
    public void testRouteIsForTheTrainAtItsEntry() {
        TrainRecord atEntry = placed("At its entry", dp.getSource().getStart().getBlock());
        TrainRecord elsewhere = placed("Elsewhere", main);
        assertFalse(dp.isFor(atEntry), "not set yet");
        requestRoute();
        BlockHolders.Holding h = InstanceManager.getDefault(BlockHolders.class).getHoldings(main).get(0);
        assertSame(dp, h.getHolder());
        assertTrue(h.isFor(atEntry), "held for the train at its entry");
        assertFalse(h.isFor(elsewhere), "not for one in its way");
    }

    /**
     * A route is set for a manual train in the Block it starts in, though
     * that train holds track of the route; and not through what another
     * manual train holds.
     */
    @Test
    public void testRouteThroughTrackOfAManualTrain() {
        eep.setQuietFail(true);
        TrainRecord elsewhere = placed("Elsewhere", main);
        otherHoldings.add(new BlockHolders.Holding(elsewhere, BlockHolders.Kind.MANUAL_TRAIN, "manual train Elsewhere"));
        requestRoute();
        assertFalse(dp.isActive(), "another train holds Main");
        otherHoldings.clear();
        TrainRecord atEntry = placed("At its entry", dp.getSource().getStart().getBlock());
        otherHoldings.add(new BlockHolders.Holding(atEntry, BlockHolders.Kind.MANUAL_TRAIN, "manual train At its entry"));
        requestRoute();
        assertTrue(dp.isActive(), "the train the route is for holds Main");
    }

    /**
     * What a route holds can be asked while the route's lock is held, as it is
     * while a message about the route is shown: the layout thread (Swing
     * thread), which shows it, may be what asks.
     *
     * @throws InterruptedException if interrupted
     */
    @Test
    public void testWhatIsHeldIsSaidWhileARouteIsBeingSet() throws InterruptedException {
        requestRoute();
        TrainRecord atEntry = placed("At its entry", dp.getSource().getStart().getBlock());
        List<Boolean> answers = java.util.Collections.synchronizedList(new ArrayList<>());
        Thread asks = new Thread(() -> InstanceManager.getDefault(BlockHolders.class).getHoldings(main)
                .forEach(h -> answers.add(h.isFor(atEntry))), "asks what is held");
        synchronized (dp) {
            asks.start();
            asks.join(10000);
            assertEquals(List.of(true), answers, "answered without waiting");
        }
    }

    private static TrainRecord placed(String name, Block block) {
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(name);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(block), true));
        return r;
    }

    @Test
    public void testOffByDefaultARouteIsSetThroughHeldTrack() {
        otherHoldings.add(new BlockHolders.Holding("W1", BlockHolders.Kind.WARRANT, "Warrant W1"));
        assertFalse(eep.isKeepOffHeldTrack(), "off by default");
        requestRoute();
        assertTrue(dp.isActive(), "route set as before");
    }

    @Test
    public void testRouteRefusedThroughHeldTrack() {
        otherHoldings.add(new BlockHolders.Holding("W1", BlockHolders.Kind.WARRANT, "Warrant W1"));
        eep.setKeepOffHeldTrack(true);
        eep.setQuietFail(true);
        requestRoute();
        assertFalse(dp.isActive(), "route not set");

        otherHoldings.clear();
        otherHoldings.add(new BlockHolders.Holding("R", BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R"));
        requestRoute();
        assertTrue(dp.isActive(), "another route is Entry/Exit's own business");
    }

    /**
     * With the option on, a route is set for the train at its entry through
     * track held for that train, as Dispatcher's, or that it is about to
     * enter, and not through what is held for another.
     */
    @Test
    public void testRouteThroughTrackHeldForTheTrainAtItsEntry() {
        eep.setKeepOffHeldTrack(true);
        eep.setQuietFail(true);
        TrainRecord atEntry = placed("At its entry", dp.getSource().getStart().getBlock());
        TrainRecord elsewhere = placed("Elsewhere", main);
        otherHoldings.add(new BlockHolders.Holding("AT", BlockHolders.Kind.DISPATCHER, "Section", r -> r == elsewhere));
        requestRoute();
        assertFalse(dp.isActive(), "Dispatcher holds it for another");
        otherHoldings.clear();
        otherHoldings.add(new BlockHolders.Holding("AT", BlockHolders.Kind.DISPATCHER, "Section", r -> r == atEntry));
        otherHoldings.add(new BlockHolders.Holding(atEntry, BlockHolders.Kind.MOVING_TRAIN, "ahead of it"));
        requestRoute();
        assertTrue(dp.isActive(), "Dispatcher holds it for the train at the entry");
    }

    /** A route isn't set through a Block another train may still be in, whether or not the option is on. */
    @Test
    public void testRouteThroughABlockATrainMayStillBeIn() {
        eep.setQuietFail(true);
        TrainRecord elsewhere = placed("Elsewhere", main);
        otherHoldings.add(new BlockHolders.Holding(elsewhere, BlockHolders.Kind.TRAIN_MAY_BE_IN, "Elsewhere"));
        requestRoute();
        assertFalse(dp.isActive(), "some of it may be there");
        otherHoldings.clear();
        TrainRecord atEntry = placed("At its entry", dp.getSource().getStart().getBlock());
        otherHoldings.add(new BlockHolders.Holding(atEntry, BlockHolders.Kind.TRAIN_MAY_BE_IN, "At its entry"));
        requestRoute();
        assertTrue(dp.isActive(), "the train the route is for");
    }

    @Test
    public void testOptionSavedOnlyWhenOn() {
        EntryExitPairsXml xml = new EntryExitPairsXml();
        Element e = xml.store(eep);
        assertNotNull(e);
        assertNull(e.getChild("keepoffheldtrack"), "not written when off");
        eep.setKeepOffHeldTrack(true);
        e = xml.store(eep);
        assertNotNull(e.getChild("keepoffheldtrack"), "written when on");
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        panels = EntryExitTestTools.getPanels();
        assertTrue(panels.containsKey("Alpha"));
        eep = InstanceManager.getDefault(EntryExitPairs.class);
        lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        JUnitUtil.waitFor(lbm::routingStablised, "routing stable");
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        dp = new EntryExitTestTools().getDestinationPoint(sm.getSensor("NX-AE"),
                sm.getSensor("NX-AW-Main"), panels.get("Alpha"), eep);
        assertNotNull(dp);
        east = Objects.requireNonNull(lbm.getLayoutBlock("B-Alpha-East"), "B-Alpha-East").getBlock();
        main = Objects.requireNonNull(lbm.getLayoutBlock("B-Alpha-Main"), "B-Alpha-Main").getBlock();
        DestinationPointsBlockValueTest.waitForPanelReset();
        InstanceManager.getDefault(BlockHolders.class).addSource(recorder);
    }

    @AfterEach
    public void tearDown() {
        if (eep != null) {
            eep.setKeepOffHeldTrack(false);
            eep.setQuietFail(false);
        }
        InstanceManager.getDefault(jmri.implementation.TrainHoldsBlockAhead.class).stop();
        if (panels != null) {
            panels.forEach((name, panel) -> JUnitUtil.dispose(panel));
        }
        panels = null;
        JUnitUtil.clearRouteThreads();
        JUnitUtil.clearTurnoutThreads();
        JUnitUtil.removeMatchingThreads("Routing stabilising timer");
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
