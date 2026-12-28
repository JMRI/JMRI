package jmri.jmrit.logix;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.SensorManager;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Warrant preference "Keep off track held by Dispatcher".
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class KeepOffDispatcherTrackTest {

    private OBlock ob;
    private Section section;
    private final List<OBlock> told = new ArrayList<>();

    private Warrant newWarrant(String name) {
        Warrant w = new Warrant("IW" + name, name) {
            @Override
            synchronized void trackReleasedElsewhere(OBlock block) {
                told.add(block);
                super.trackReleasedElsewhere(block);
            }
        };
        InstanceManager.getDefault(WarrantManager.class).register(w);
        return w;
    }

    private TrainOrder stopCondition(Warrant w) throws ReflectiveOperationException {
        BlockOrder bo = new BlockOrder(ob, "path", null, null);
        Method m = BlockOrder.class.getDeclaredMethod("findStopCondition", BlockOrder.class, Warrant.class);
        m.setAccessible(true);
        return (TrainOrder) m.invoke(bo, bo, w);
    }

    @Test
    public void testOffByDefault() throws ReflectiveOperationException {
        assertFalse(WarrantPreferences.getDefault().getKeepOffDispatcherTrack(), "off by default");
        Warrant w = newWarrant("W1");
        assertNull(stopCondition(w), "no stop: Dispatcher's Section is not looked at");
        assertNull(ob.allocate(w), "allocated as before");
        assertEquals(w, ob.getWarrant());
    }

    @Test
    public void testRefusedWhileDispatcherHoldsTheTrack() throws ReflectiveOperationException {
        WarrantPreferences.getDefault().setKeepOffDispatcherTrack(true);
        Warrant w = newWarrant("W1");
        TrainOrder to = stopCondition(w);
        assertNotNull(to, "stop at the block");
        assertEquals(Warrant.Stop, to._speedType);
        assertEquals(TrainOrder.Cause.OCCUPY, to._cause);
        assertTrue(to._message.contains("Main"), to._message);
        String msg = ob.allocate(w);
        assertNotNull(msg, "not allocated");
        assertTrue(msg.contains("West") && msg.contains("Main"), msg);
        assertNull(ob.getWarrant());

        section.setState(Section.FREE);
        assertEquals(List.of(ob), told, "the warrant is told the track was let go of");
        assertNull(stopCondition(w), "no stop once the Section is free");
        assertNull(ob.allocate(w), "allocated once the Section is free");
    }

    @Test
    public void testDispatcherSeesTheWarrant() {
        Warrant w = newWarrant("W2");
        section.setState(Section.FREE);
        assertNull(ob.allocate(w));
        Block blk = section.getBlockList().get(0);
        BlockHolders.Holding h = InstanceManager.getDefault(BlockHolders.class).getHolding(blk, x -> x.getKind() == BlockHolders.Kind.WARRANT);
        assertNotNull(h, "the warrant holds the Block's track");
        assertSame(w, h.getHolder());
        assertTrue(h.getDescription().contains("W2"), h.getDescription());
        assertTrue(ob.deAllocate(w));
        assertNull(InstanceManager.getDefault(BlockHolders.class).getHolding(blk, x -> x.getKind() == BlockHolders.Kind.WARRANT), "let go of");
    }

    /**
     * The track a Warrant has allocated is held for the train it runs, and
     * for no other.
     */
    @Test
    public void testAWarrantHoldsTrackForItsOwnTrain() {
        Warrant w = newWarrant("W6");
        w.setTrainName("Express");
        section.setState(Section.FREE);
        assertNull(ob.allocate(w));
        BlockHolders.Holding h = InstanceManager.getDefault(BlockHolders.class).getHolding(
                section.getBlockList().get(0), x -> x.getKind() == BlockHolders.Kind.WARRANT);
        assertNotNull(h, "the warrant holds the Block's track");
        jmri.TrainRecordManager records = InstanceManager.getDefault(jmri.TrainRecordManager.class);
        assertTrue(h.isFor(records.newRecord("Express")), "its own train's");
        assertFalse(h.isFor(records.newRecord("Shunter")), "not another's");
    }

    static void commandSpeed(jmri.TrainRecord r, float speed) throws ReflectiveOperationException {
        Method m = r.getClass().getDeclaredMethod("commanded", jmri.TrainRecord.SpeedCommand.class);
        m.setAccessible(true);
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            try {
                m.invoke(r, new jmri.TrainRecord.SpeedCommand(new jmri.DccLocoAddress(3, false), speed, true, false,
                        System.nanoTime(), java.time.Instant.now()));
            } catch (ReflectiveOperationException e) {
                fail("commanded", e);
            }
        });
    }

    @Test
    public void testKeepOffTrackAheadOfAMovingTrain() throws ReflectiveOperationException {
        section.setState(Section.FREE);
        Block blk = section.getBlockList().get(0);
        Block behind = new Block("IB0", "East block");
        behind.addPath(new jmri.Path(blk, jmri.Path.WEST, jmri.Path.EAST));
        jmri.TrainRecord r = InstanceManager.getDefault(jmri.TrainRecordManager.class).newRecord("Shunter");
        jmri.util.ThreadingUtil.runOnLayout(() -> r.place(java.util.List.of(behind), true));
        commandSpeed(r, 0.4f);
        Warrant w = newWarrant("W3");

        assertNull(stopCondition(w), "off by default: a train ahead is not looked at");
        WarrantPreferences.getDefault().setKeepOffTrackAheadOfTrains(true);
        TrainOrder to = stopCondition(w);
        assertNotNull(to, "stop: the shunter is about to enter West");
        assertTrue(to._message.contains("Shunter"), to._message);
        assertNotNull(ob.allocate(w), "not allocated");

        commandSpeed(r, 0.0f);
        assertEquals(List.of(ob), told, "told when the shunter stops");
        assertNull(stopCondition(w), "no stop once it has stopped");

        commandSpeed(r, 0.4f);
        jmri.util.ThreadingUtil.runOnLayout(() -> r.setName("W3"));
        Warrant own = newWarrant("W4");
        own.setTrainName("W3");
        assertNull(stopCondition(own), "a warrant's own train is not in its way");
    }

    @Test
    public void testKeepOffEntryExitRoutes() throws ReflectiveOperationException {
        section.setState(Section.FREE);
        BlockHolders.Source nx = track -> BlockHolders.isSameTrack(track, ob)
                ? List.of(new BlockHolders.Holding("R1", BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R1"))
                : List.of();
        InstanceManager.getDefault(BlockHolders.class).addSource(nx);
        Warrant w = newWarrant("W5");
        WarrantPreferences.getDefault().setKeepOffDispatcherTrack(true);
        assertNull(stopCondition(w), "a route counts only with its own preference");
        WarrantPreferences.getDefault().setKeepOffEntryExitRoutes(true);
        assertNotNull(stopCondition(w), "stop before a block the route holds");
        WarrantPreferences.getDefault().setKeepOffEntryExitRoutes(false);
        InstanceManager.getDefault(BlockHolders.class).removeSource(nx);
    }

    /** A route set for the warrant's own train doesn't keep it off, and any other does. */
    @Test
    public void testAnEntryExitRouteForItsOwnTrain() throws ReflectiveOperationException {
        section.setState(Section.FREE);
        jmri.TrainRecordManager records = InstanceManager.getDefault(jmri.TrainRecordManager.class);
        jmri.TrainRecord own = records.newRecord("Express");
        jmri.TrainRecord other = records.newRecord("Shunter");
        jmri.TrainRecord[] setFor = {other};
        InstanceManager.getDefault(BlockHolders.class).addSource(track -> BlockHolders.isSameTrack(track, ob)
                ? List.of(new BlockHolders.Holding("R1", BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R1",
                        r -> r == setFor[0])) : List.of());
        WarrantPreferences.getDefault().setKeepOffEntryExitRoutes(true);
        Warrant w = newWarrant("W7");
        w.setTrainName("Express");
        assertNotNull(stopCondition(w), "set for another train");
        setFor[0] = own;
        assertNull(stopCondition(w), "set for its own");
    }

    /**
     * A block a part of another train may still be in is kept off, with no
     * preference of Warrants' on: there is none unless that is chosen in
     * train tracking.
     */
    @Test
    public void testKeepsOffABlockATrainMayStillBeIn() throws ReflectiveOperationException {
        section.setState(Section.FREE);
        jmri.TrainRecordManager records = InstanceManager.getDefault(jmri.TrainRecordManager.class);
        jmri.TrainRecord[] in = {records.newRecord("Shunter")};
        InstanceManager.getDefault(BlockHolders.class).addSource(track -> BlockHolders.isSameTrack(track, ob)
                ? List.of(new BlockHolders.Holding(in[0], BlockHolders.Kind.TRAIN_MAY_BE_IN, in[0].getName()))
                : List.of());
        Warrant w = newWarrant("W8");
        w.setTrainName("Express");
        assertNotNull(stopCondition(w), "some of Shunter may be there");
        assertNotNull(ob.allocate(w));
        in[0] = records.newRecord("Express");
        assertNull(stopCondition(w), "its own tail");
        assertNull(ob.allocate(w));
    }

    @Test
    public void testPreferenceSavedOnlyWhenOn() {
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        Element root = new Element("root");
        prefs.store(root);
        Element params = root.getChild(WarrantPreferences.LAYOUT_PARAMS);
        assertNull(params.getChild(WarrantPreferences.KEEP_OFF_DISPATCHER_TRACK), "not written when off");

        assertNull(params.getChild(WarrantPreferences.KEEP_OFF_TRACK_AHEAD_OF_TRAINS), "not written when off");
        prefs.setKeepOffDispatcherTrack(true);
        prefs.setKeepOffTrackAheadOfTrains(true);
        prefs.setKeepOffEntryExitRoutes(true);
        root = new Element("root");
        prefs.store(root);
        prefs.setKeepOffDispatcherTrack(false);
        prefs.setKeepOffTrackAheadOfTrains(false);
        prefs.setKeepOffEntryExitRoutes(false);
        prefs.loadLayoutParams(root.getChild(WarrantPreferences.LAYOUT_PARAMS));
        assertTrue(prefs.getKeepOffDispatcherTrack(), "read back on");
        assertTrue(prefs.getKeepOffTrackAheadOfTrains(), "read back on");
        assertTrue(prefs.getKeepOffEntryExitRoutes(), "read back on");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        JUnitUtil.initOBlockManager();
        JUnitUtil.initWarrantManager();
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "West");
        ob.setSensor("IS1");
        ob.addPath(new OPath(ob, "path"));
        Block blk = new Block("IB1", "West block");
        blk.setSensor("IS1");
        section = InstanceManager.getDefault(SectionManager.class).createNewSection("Main");
        section.addBlock(blk);
        section.setState(Section.FORWARD);
        section.setAllocatedTo("Train 1");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        WarrantPreferences.getDefault().setKeepOffDispatcherTrack(false);
        WarrantPreferences.getDefault().setKeepOffTrackAheadOfTrains(false);
        WarrantPreferences.getDefault().setKeepOffEntryExitRoutes(false);
        InstanceManager.getDefault(jmri.implementation.TrainHoldsBlockAhead.class).stop();
        JUnitUtil.tearDown();
    }
}
