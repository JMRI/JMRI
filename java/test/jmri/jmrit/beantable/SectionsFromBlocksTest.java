package jmri.jmrit.beantable;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Section;
import jmri.SectionManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for SectionsFromBlocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SectionsFromBlocksTest {

    private Block block(String name, String sensor) throws Exception {
        Block b = InstanceManager.getDefault(BlockManager.class).createNewBlock("IB" + name, name);
        if (sensor != null) {
            b.setSensor(sensor);
        }
        return b;
    }

    @Test
    public void testOneSectionForEachBlock() throws Exception {
        Block west = block("West", "IS1");
        Block middle = block("Middle", "IS2");
        Block east = block("East", "IS3");
        Block junction = block("Junction", "IS4");
        Block noSensor = block("Spur", null);
        Block inSection = block("Yard", "IS5");
        Section yard = InstanceManager.getDefault(SectionManager.class).createNewSection("Yard Section");
        yard.addBlock(inSection);
        // Middle is entered from the west and from the east
        middle.addPath(new Path(west, Path.WEST, Path.WEST));
        middle.addPath(new Path(east, Path.EAST, Path.EAST));
        // Junction from three directions
        junction.addPath(new Path(west, Path.WEST, Path.WEST));
        junction.addPath(new Path(east, Path.EAST, Path.EAST));
        junction.addPath(new Path(noSensor, Path.NORTH, Path.NORTH));

        List<SectionsFromBlocks.Plan> plans = SectionsFromBlocks.plan();
        assertEquals(4, plans.size(), "not the Block with no Sensor, nor the one already in a Section");
        String text = SectionsFromBlocks.text(plans);
        assertTrue(text.contains("Middle: 2 entry points, directions set\n"), text);
        assertTrue(text.contains("Junction: 3 entry points, directions to be set by hand\n"), text);

        List<Section> made = SectionsFromBlocks.create(plans);
        assertEquals(4, made.size());
        Section m = InstanceManager.getDefault(SectionManager.class).getByUserName("Middle");
        assertNotNull(m);
        assertEquals(List.of(middle), m.getBlockList());
        assertEquals(1, m.getForwardEntryPointList().size());
        assertEquals(1, m.getReverseEntryPointList().size());
        Section j = InstanceManager.getDefault(SectionManager.class).getByUserName("Junction");
        assertTrue(j.getComment().contains("3 entry points"), j.getComment());

        assertTrue(SectionsFromBlocks.plan().isEmpty(), "run again, nothing more to make");
    }

    @Test
    public void testNameTaken() throws Exception {
        Block west = block("West", "IS1");
        InstanceManager.getDefault(SectionManager.class).createNewSection("West");
        List<Section> made = SectionsFromBlocks.create(SectionsFromBlocks.plan());
        assertEquals("West Section", made.get(0).getUserName());
        assertEquals(List.of(west), made.get(0).getBlockList());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
