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

    @Test
    public void testPreferenceSavedOnlyWhenOn() {
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        Element root = new Element("root");
        prefs.store(root);
        Element params = root.getChild(WarrantPreferences.LAYOUT_PARAMS);
        assertNull(params.getChild(WarrantPreferences.KEEP_OFF_DISPATCHER_TRACK), "not written when off");

        prefs.setKeepOffDispatcherTrack(true);
        root = new Element("root");
        prefs.store(root);
        prefs.setKeepOffDispatcherTrack(false);
        prefs.loadLayoutParams(root.getChild(WarrantPreferences.LAYOUT_PARAMS));
        assertTrue(prefs.getKeepOffDispatcherTrack(), "read back on");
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
        JUnitUtil.tearDown();
    }
}
