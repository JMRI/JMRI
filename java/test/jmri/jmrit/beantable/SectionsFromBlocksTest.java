package jmri.jmrit.beantable;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Section;
import jmri.SectionManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.mockito.Mockito;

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

    /**
     * Connect two Blocks as the Layout Editor does: a train going from a to b
     * travels in direction dir, so a's Path to b is entered from b travelling
     * the other way.
     */
    private static void connect(Block a, Block b, int dir) {
        a.addPath(new Path(b, dir, Path.reverseDirection(dir)));
        b.addPath(new Path(a, Path.reverseDirection(dir), dir));
    }

    private static Section section(Block b) {
        return InstanceManager.getDefault(SectionManager.class).getByUserName(b.getDisplayName());
    }

    /** @return the type of the entry point into b's Section from the Block from */
    private static int entryType(Block b, Block from) {
        Section s = section(b);
        for (EntryPoint ep : s.getForwardEntryPointList()) {
            if (ep.getFromBlock() == from) {
                return EntryPoint.FORWARD;
            }
        }
        for (EntryPoint ep : s.getReverseEntryPointList()) {
            if (ep.getFromBlock() == from) {
                return EntryPoint.REVERSE;
            }
        }
        return EntryPoint.UNKNOWN;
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
        // Middle has West to its west and East to its east
        connect(middle, west, Path.WEST);
        connect(middle, east, Path.EAST);
        // Junction is entered in three directions
        junction.addPath(new Path(west, Path.WEST, Path.EAST));
        junction.addPath(new Path(east, Path.EAST, Path.WEST));
        junction.addPath(new Path(noSensor, Path.NORTH, Path.SOUTH));

        List<SectionsFromBlocks.Plan> plans = SectionsFromBlocks.plan();
        assertEquals(4, plans.size(), "not the Block with no Sensor, nor the one already in a Section");
        String text = SectionsFromBlocks.text(plans);
        assertTrue(text.contains("Middle: 2 entry points, directions set\n"), text);
        assertTrue(text.contains("Junction: 3 entry points, directions to be set by hand\n"), text);

        List<Section> made = SectionsFromBlocks.create(plans);
        assertEquals(4, made.size());
        Section m = section(middle);
        assertNotNull(m);
        assertEquals(List.of(middle), m.getBlockList());
        assertEquals(EntryPoint.FORWARD, entryType(middle, west), "east is forward");
        assertEquals(EntryPoint.REVERSE, entryType(middle, east));
        Section j = section(junction);
        assertTrue(j.getComment().contains("3 entry points"), j.getComment());

        assertTrue(SectionsFromBlocks.plan().isEmpty(), "run again, nothing more to make");
    }

    @Test
    public void testLineRunsForwardLeftToRight() throws Exception {
        // five Blocks west to east, named and connected out of order, so that some
        // Blocks have their eastern Path first and some their western
        Block[] line = {block("E", "IS1"), block("B", "IS2"), block("D", "IS3"), block("A", "IS4"),
            block("C", "IS5")};
        connect(line[1], line[2], Path.EAST);
        connect(line[0], line[1], Path.EAST);
        connect(line[3], line[4], Path.EAST);
        connect(line[2], line[3], Path.EAST);

        SectionsFromBlocks.create(SectionsFromBlocks.plan());
        for (int i = 0; i < line.length; i++) {
            if (i > 0) {
                assertEquals(EntryPoint.FORWARD, entryType(line[i], line[i - 1]),
                        line[i].getDisplayName() + " entered from the west is forward");
            }
            if (i < line.length - 1) {
                assertEquals(EntryPoint.REVERSE, entryType(line[i], line[i + 1]),
                        line[i].getDisplayName() + " entered from the east is reverse");
            }
            assertEquals("", section(line[i]).getComment() == null ? "" : section(line[i]).getComment());
        }
    }

    @Test
    public void testLoopRunsForwardClockwise() throws Exception {
        // eight Blocks round a loop; going clockwise (north at the top) a train heads
        // east along the top, south down the right, west along the bottom, north up the left
        int[] clockwise = {Path.EAST, Path.SOUTH_EAST, Path.SOUTH, Path.SOUTH_WEST, Path.WEST, Path.NORTH_WEST,
            Path.NORTH, Path.NORTH_EAST};
        Block[] loop = new Block[clockwise.length];
        for (int i = 0; i < loop.length; i++) {
            loop[i] = block("L" + (7 - i), "IS" + (i + 1)); // named against the clockwise order
        }
        // connected from the bottom of the loop, half each way, so no order hides the answer
        for (int i : new int[]{4, 3, 5, 2, 6, 1, 7, 0}) {
            connect(loop[i], loop[(i + 1) % loop.length], clockwise[i]);
        }

        SectionsFromBlocks.create(SectionsFromBlocks.plan());
        for (int i = 0; i < loop.length; i++) {
            Block before = loop[(i + loop.length - 1) % loop.length];
            Block after = loop[(i + 1) % loop.length];
            assertEquals(EntryPoint.FORWARD, entryType(loop[i], before),
                    loop[i].getDisplayName() + " entered clockwise is forward");
            assertEquals(EntryPoint.REVERSE, entryType(loop[i], after),
                    loop[i].getDisplayName() + " entered anticlockwise is reverse");
        }
    }

    @Test
    public void testReversingLoopAndNoEntryPoints() throws Exception {
        // Stem west of Junction; Junction to Upper (north-east) and Lower (south-east),
        // and Upper to Lower, so a train can come back along the Stem the other way
        Block stem = block("Stem", "IS1");
        Block junction = block("Junction", "IS2");
        Block upper = block("Upper", "IS3");
        Block lower = block("Lower", "IS4");
        Block alone = block("Alone", "IS5");
        connect(stem, junction, Path.EAST);
        connect(junction, upper, Path.NORTH_EAST);
        connect(junction, lower, Path.SOUTH_EAST);
        connect(upper, lower, Path.SOUTH);

        List<SectionsFromBlocks.Plan> plans = SectionsFromBlocks.plan();
        String text = SectionsFromBlocks.text(plans);
        assertTrue(text.contains("Alone: no entry points, to be added by hand\n"), text);
        assertTrue(text.contains("the line turns back on itself"), text);
        assertTrue(text.contains("Stem: 1 entry points, directions set\n"), text);

        SectionsFromBlocks.create(plans);
        assertTrue(section(alone).getComment().contains("no Path to another Block"), section(alone).getComment());
        int turningBack = 0;
        for (Block b : new Block[]{junction, upper, lower}) {
            String c = section(b).getComment();
            if (c != null && c.contains("turns back on itself")) {
                turningBack++;
                assertFalse(section(b).getEntryPointList().isEmpty(), "directions still set, to be checked");
            }
        }
        assertEquals(2, turningBack, "the two Sections where the directions meet are commented");
        assertNull(section(stem).getComment());
    }

    @Test
    public void testLayoutEditorThroughPathsGiveTheEnds() throws Exception {
        // a Block entered in three directions that the compass can't sort out,
        // but whose through paths say which neighbours are at which end
        Block west = block("West", "IS1");
        Block branch = block("Branch", "IS2");
        Block points = block("Points", "IS3");
        Block east = block("East", "IS4");
        connect(west, points, Path.EAST);
        connect(points, east, Path.EAST);
        connect(points, branch, Path.SOUTH);
        LayoutBlock lb = Mockito.mock(LayoutBlock.class);
        Mockito.when(lb.getNumberOfThroughPaths()).thenReturn(2);
        Mockito.when(lb.getThroughPathSource(0)).thenReturn(west);
        Mockito.when(lb.getThroughPathDestination(0)).thenReturn(east);
        Mockito.when(lb.getThroughPathSource(1)).thenReturn(west);
        Mockito.when(lb.getThroughPathDestination(1)).thenReturn(branch);
        LayoutBlockManager lbm = Mockito.mock(LayoutBlockManager.class);
        Mockito.when(lbm.getLayoutBlock(points)).thenReturn(lb);
        InstanceManager.setDefault(LayoutBlockManager.class, lbm);

        SectionsFromBlocks.create(SectionsFromBlocks.plan());
        assertNull(section(points).getComment());
        assertEquals(EntryPoint.FORWARD, entryType(points, west));
        assertEquals(EntryPoint.REVERSE, entryType(points, east));
        assertEquals(EntryPoint.REVERSE, entryType(points, branch), "the branch is at the east end");
        assertEquals(EntryPoint.FORWARD, entryType(branch, points), "and agrees with the Branch Section");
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
