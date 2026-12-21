package jmri.jmrit.beantable.oblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.Path;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.Turnout;
import jmri.implementation.VirtualSignalHead;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.logix.OPath;
import jmri.jmrit.logix.Portal;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for OBlocksFromBlocks.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class OBlocksFromBlocksTest {

    private Block west;
    private Block middle;
    private Block east;
    private Block branch;

    /** Each Block gets its own OBlock, whatever its system name looks like. */
    @Test
    public void testNames() {
        block("IB1", "One");
        block("IB12", "Twelve");
        block("IB22", "Twenty two");
        block("IB:AUTO:0012", "Automatic");
        block("IB0012", "Same number");
        assertEquals(5, new OBlocksFromBlocks().importAll());

        assertEquals("OB1", imported("One").getSystemName());
        assertEquals("OB12", imported("Twelve").getSystemName());
        assertEquals("OB22", imported("Twenty two").getSystemName());
        assertEquals(Set.of("OB0012", "OB0012-2"),
                Set.of(imported("Automatic").getSystemName(), imported("Same number").getSystemName()));
    }

    /** At a turnout, the paths are the ways a train can go, each setting the turnout. */
    @Test
    public void testJunction() {
        junction();
        new OBlocksFromBlocks().importAll();
        assertEquals(Set.of("East-West IT1=CLOSED", "Branch-West IT1=THROWN"), ways("Middle"));
        assertEquals(Set.of("Middle-end"), ways("West"));
        assertEquals(Set.of("Middle-end"), ways("Branch"));
        assertEquals(3, imported("Middle").getPortals().size());
        assertSame(imported("West").getPortals().get(0),
                imported("Middle").getPortals().stream().filter(p -> name(p, "Middle").equals("West")).findFirst().orElse(null));
    }

    /** Two tracks that cross without joining give two paths, not six. */
    @Test
    public void testCrossing() {
        Block n = block("IB5", "North");
        Block s = block("IB6", "South");
        west = block("IB1", "West");
        middle = block("IB2", "Middle");
        east = block("IB3", "East");
        middle.addPath(new Path(west, Path.WEST, Path.EAST));
        middle.addPath(new Path(n, Path.NORTH, Path.SOUTH));
        middle.addPath(new Path(east, Path.EAST, Path.WEST));
        middle.addPath(new Path(s, Path.SOUTH, Path.NORTH));
        new OBlocksFromBlocks().importAll();
        assertEquals(Set.of("East-West", "North-South"), ways("Middle"));
    }

    /** A turnout on each side: the way through sets both. */
    @Test
    public void testTwoTurnouts() {
        junction();
        Block siding = block("IB9", "Siding");
        middle.removePath(middle.getPaths().get(0));
        middle.addPath(path(west, Path.WEST, "IT2", Turnout.CLOSED));
        middle.addPath(path(siding, Path.WEST, "IT2", Turnout.THROWN));
        new OBlocksFromBlocks().importAll();
        assertTrue(ways("Middle").containsAll(Set.of("East-West IT1=CLOSED IT2=CLOSED", "Branch-Siding IT1=THROWN IT2=THROWN")));
        assertEquals(4, ways("Middle").size());
    }

    /** A train can't run straight from one road of a turntable to another. */
    @Test
    @DisabledIfHeadless
    public void testTurntable() {
        LayoutEditor panel = new LayoutEditor("turntable");
        panel.addTurntable(new Point2D.Double(100, 100));
        LayoutBlock table = InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock("ILB1", "Table");
        assertNotNull(table);
        table.initializeLayoutBlock();
        panel.getLayoutTurntables().get(0).setLayoutBlock(table);
        Block shed = block("IB2", "Shed");
        Block lead = block("IB3", "Lead");
        table.getBlock().addPath(new Path(shed, Path.EAST, Path.WEST));
        table.getBlock().addPath(new Path(lead, Path.WEST, Path.EAST));
        new OBlocksFromBlocks().importAll();
        assertEquals(Set.of("Shed-end", "Lead-end"), ways("Table"));
        JUnitUtil.dispose(panel);
    }

    /** The Block's own settings go with it, and the length of each way through it. */
    @Test
    public void testSettings() throws JmriException {
        junction();
        middle.setSensor(InstanceManager.sensorManagerInstance().provideSensor("IS7").getSystemName());
        middle.setCurvature(Block.TIGHT);
        middle.setPermissiveWorking(true);
        middle.setBlockSpeed("Slow");
        middle.setComment("by the signal box");
        middle.setRouteLengthMm(west, branch, 620);
        new OBlocksFromBlocks().importAll();

        OBlock ob = imported("Middle");
        assertSame(middle.getSensor(), ob.getSensor());
        assertEquals(Block.TIGHT, ob.getCurvature());
        assertTrue(ob.getPermissiveWorking());
        assertEquals("Slow", ob.getBlockSpeed());
        assertEquals("by the signal box", ob.getComment());
        assertEquals(500, ob.getLengthMm(), 0.1);
        for (Path p : ob.getPaths()) {
            assertEquals(way(ob, (OPath) p).startsWith("Branch") ? 620 : 500, p.getLengthMm(), 0.1);
        }
    }

    /** Importing again adds only what is new, and leaves the user's own paths alone. */
    @Test
    public void testAgain() {
        junction();
        new OBlocksFromBlocks().importAll();
        OBlock ob = imported("Middle");
        OPath mine = ob.getPathByName("IP0");
        mine.setName("Main line");
        Block more = block("IB9", "More");
        east.addPath(new Path(more, Path.EAST, Path.WEST));
        more.addPath(new Path(east, Path.WEST, Path.EAST));
        new OBlocksFromBlocks().importAll();

        assertEquals(5, InstanceManager.getDefault(OBlockManager.class).getObjectCount());
        assertSame(ob, imported("Middle"));
        assertEquals(2, ob.getPaths().size());
        assertSame(mine, ob.getPathByName("Main line"));
        assertTrue(ways("East").contains("Middle-More"));
    }

    /** An OBlock the user made for other track is left as it is. */
    @Test
    public void testOtherTrack() {
        OBlock other = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "Yard");
        block("IB1", "One");
        new OBlocksFromBlocks().importAll();
        assertNotNull(other);
        assertEquals("Yard", other.getUserName());
        assertEquals("OB1-2", imported("One").getSystemName());
    }

    /** A Path with no Block, as a panel being edited can have, is passed over. */
    @Test
    public void testPathToNowhere() {
        west = block("IB1", "West");
        west.addPath(new Path());
        new OBlocksFromBlocks().importAll();
        assertTrue(imported("West").getPaths().isEmpty());
        assertNull(imported("West").getSensor());
    }

    private void junction() {
        west = block("IB1", "West");
        middle = block("IB2", "Middle");
        east = block("IB3", "East");
        branch = block("IB4", "Branch");
        middle.addPath(new Path(west, Path.WEST, Path.EAST));
        middle.addPath(path(east, Path.EAST, "IT1", Turnout.CLOSED));
        middle.addPath(path(branch, Path.SOUTH_EAST, "IT1", Turnout.THROWN));
        west.addPath(new Path(middle, Path.EAST, Path.WEST));
        east.addPath(new Path(middle, Path.WEST, Path.EAST));
        branch.addPath(new Path(middle, Path.NORTH_WEST, Path.SOUTH_EAST));
    }

    private static Path path(Block to, int direction, String turnout, int state) {
        Path p = new Path(to, direction, Path.NONE);
        p.addSetting(new BeanSetting(InstanceManager.turnoutManagerInstance().provideTurnout(turnout), turnout, state));
        return p;
    }

    private static Block block(String systemName, String userName) {
        Block b = InstanceManager.getDefault(BlockManager.class).createNewBlock(systemName, userName);
        assertNotNull(b);
        b.setLength(500);
        return b;
    }

    private static OBlock imported(String userName) {
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).getByUserName(userName);
        assertNotNull(ob, userName);
        return ob;
    }

    /**
     * Layout Editor's signal where a train enters a Block goes on the Portal,
     * protecting the OBlock beyond it, each way, with an offset of 0.
     */
    @Test
    public void testSignalsCopied() {
        junction();
        onPanel(west, middle, east, branch);
        SignalHead intoMiddle = head("IH1");
        SignalHead intoWest = head("IH2");
        facing.put("West>Middle", intoMiddle);
        facing.put("Middle>West", intoWest);
        OBlocksFromBlocks importer = new OBlocksFromBlocks();
        importer.importAll();
        List<OBlocksFromBlocks.PortalSignal> found = importer.layoutSignals();

        assertEquals(2, found.size());
        assertEquals(2, OBlocksFromBlocks.copySignals(found));
        Portal p = portal("Middle", "West");
        assertSame(intoMiddle, p.getSignalProtectingBlock(imported("Middle")));
        assertSame(intoWest, p.getSignalProtectingBlock(imported("West")));
        assertEquals(0, p.getFromSignalOffset(), 0.001);
        assertEquals(0, p.getToSignalOffset(), 0.001);
        assertNull(portal("Middle", "East").getSignalProtectingBlock(imported("Middle")));
    }

    /** Without being asked to, nothing goes on the Portals. */
    @Test
    public void testSignalsOnlyWhenAsked() {
        junction();
        onPanel(west, middle, east, branch);
        facing.put("West>Middle", head("IH1"));
        OBlocksFromBlocks importer = new OBlocksFromBlocks();
        importer.importAll();
        assertEquals(1, importer.layoutSignals().size());
        assertNull(portal("Middle", "West").getSignalProtectingBlock(imported("Middle")));
    }

    /** A signal the user put on a Portal stays, even where Layout Editor has another. */
    @Test
    public void testUsersSignalStays() {
        junction();
        onPanel(west, middle, east, branch);
        facing.put("West>Middle", head("IH1"));
        new OBlocksFromBlocks().importAll();
        SignalHead mine = head("IH9");
        portal("Middle", "West").setProtectSignal(mine, 150, imported("Middle"));

        OBlocksFromBlocks again = new OBlocksFromBlocks();
        again.importAll();
        List<OBlocksFromBlocks.PortalSignal> found = again.layoutSignals();
        assertSame(mine, found.get(0).present);
        assertEquals(0, OBlocksFromBlocks.copySignals(found));
        assertSame(mine, portal("Middle", "West").getSignalProtectingBlock(imported("Middle")));
        JUnitAppender.assertWarnMessage("Portal " + portal("Middle", "West").getName()
                + ": signal IH9 protects Middle, not Layout Editor's IH1: left as it is");
    }

    /** Track not drawn in Layout Editor has no signals from it. */
    @Test
    public void testNotOnAPanel() {
        junction();
        facing.put("West>Middle", head("IH1"));
        OBlocksFromBlocks importer = new OBlocksFromBlocks();
        importer.importAll();
        assertTrue(importer.layoutSignals().isEmpty());
    }

    /** Give each Block a Layout Block, as Layout Editor does. */
    private static void onPanel(Block... blocks) {
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        for (Block b : blocks) {
            lbm.createNewLayoutBlock(null, b.getUserName()).initializeLayoutBlock();
        }
    }

    private static SignalHead head(String name) {
        SignalHead h = new VirtualSignalHead(name);
        InstanceManager.getDefault(SignalHeadManager.class).register(h);
        return h;
    }

    private static Portal portal(String here, String there) {
        return imported(here).getPortals().stream().filter(p -> name(p, here).equals(there)).findFirst()
                .orElseThrow();
    }

    /** The ways through an OBlock: the neighbours at each end, then the turnouts. */
    private static Set<String> ways(String userName) {
        OBlock ob = imported(userName);
        return ob.getPaths().stream().map(p -> way(ob, (OPath) p)).collect(Collectors.toSet());
    }

    private static String way(OBlock ob, OPath p) {
        Set<String> ends = new TreeSet<>(Set.of(name(p.getFromPortal(), ob.getUserName()),
                name(p.getToPortal(), ob.getUserName())));
        String turnouts = p.getSettings().stream()
                .map(s -> " " + s.getBeanName() + "=" + (s.getSetting() == Turnout.CLOSED ? "CLOSED" : "THROWN"))
                .sorted().collect(Collectors.joining());
        return String.join("-", ends) + turnouts;
    }

    /** The user name of the OBlock across a Portal, or "end" if there is no Portal. */
    private static String name(Portal p, String here) {
        if (p == null) {
            return "end";
        }
        return here.equals(p.getFromBlockName()) ? p.getToBlockName() : p.getFromBlockName();
    }

    /** Layout Editor's signals, by "facing>protected" Block user names, so no panel is needed. */
    private final Map<String, NamedBean> facing = new HashMap<>();

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSignalHeadManager();
        InstanceManager.setDefault(LayoutBlockManager.class, new LayoutBlockManager() {
            @Override
            public NamedBean getFacingNamedBean(Block facingBlock, Block protectedBlock, LayoutEditor panel) {
                return facing.get(facingBlock.getUserName() + ">" + protectedBlock.getUserName());
            }
        });
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
