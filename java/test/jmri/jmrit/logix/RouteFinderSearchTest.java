package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;

import jmri.InstanceManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that {@link RouteFinder} finds every route there is, in order, without
 * following the ways that can't arrive.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class RouteFinderSearchTest {

    private static final int BLOCKS = 20;

    private WarrantRoute caller;
    private List<List<String>> found;
    private int nodes;
    private boolean noRoute;

    // A ring of blocks C0 to C19 with two tracks, 0 and 1, joined to the next block by portals P<block>_<track>.
    // Every fifth block has a crossover each way between the tracks.
    private void makeDoubleRing() {
        OBlockManager blocks = InstanceManager.getDefault(OBlockManager.class);
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        for (int i = 0; i < BLOCKS; i++) {
            blocks.createNewOBlock("OB" + i, "C" + i);
        }
        for (int i = 0; i < BLOCKS; i++) {
            for (int track = 0; track < 2; track++) {
                Portal p = portals.providePortal("P" + i + "_" + track);
                p.setFromBlock(block(i), false);
                p.setToBlock(block((i + 1) % BLOCKS), false);
            }
        }
        for (int i = 0; i < BLOCKS; i++) {
            for (int in = 0; in < 2; in++) {
                for (int out = 0; out < 2; out++) {
                    if (in == out || i % 5 == 0) {
                        addPath(new OPath(in + "to" + out, block(i), portal(i + BLOCKS - 1, in), portal(i, out), null));
                    }
                }
            }
        }
    }

    private static OBlock block(int i) {
        return Objects.requireNonNull(InstanceManager.getDefault(OBlockManager.class).getOBlock("C" + i));
    }

    private static Portal portal(int block, int track) {
        return Objects.requireNonNull(InstanceManager.getDefault(PortalManager.class)
                .getPortal("P" + block % BLOCKS + "_" + track));
    }

    private static void addPath(OPath path) {
        path.getFromPortal().addPath(path);
        path.getToPortal().addPath(path);
        assertTrue(((OBlock) path.getBlock()).addPath(path), "path added");
    }

    private static BlockOrder order(int block, String path) {
        return new BlockOrder(block(block), path, portal(block + BLOCKS - 1, path.charAt(0) - '0').getName(),
                portal(block, path.charAt(3) - '0').getName());
    }

    /** Every route of up to a number of blocks, shortest first, by following every way there is. */
    private static List<List<String>> everyRoute(BlockOrder from, BlockOrder to, BlockOrder via, BlockOrder avoid,
            int maxBlocks) {
        List<List<String>> routes = new ArrayList<>();
        List<List<BlockOrder>> level = List.of(List.of(from));
        for (int i = 0; i < maxBlocks; i++) {
            List<List<BlockOrder>> next = new ArrayList<>();
            for (List<BlockOrder> way : level) {
                BlockOrder last = way.get(way.size() - 1);
                Portal exit = last.getBlock().getPortalByName(last.getExitName());
                for (OPath path : exit.getPathsFromOpposingBlock(last.getBlock())) {
                    BlockOrder on = new BlockOrder((OBlock) path.getBlock(), path.getName(), exit.getName(),
                            path.getOppositePortalName(exit.getName()));
                    if (avoid != null && same(on, avoid)) {
                        continue;
                    }
                    if (same(on, to) && on.getEntryName().equals(to.getEntryName())
                            && (via == null || way.stream().skip(1).anyMatch(o -> same(o, via)))) {
                        routes.add(names(way, on));
                    }
                    List<BlockOrder> longer = new ArrayList<>(way);
                    longer.add(on);
                    next.add(longer);
                }
            }
            level = next;
        }
        return routes;
    }

    private static boolean same(BlockOrder a, BlockOrder b) {
        return a.getBlock() == b.getBlock() && a.getPathName().equals(b.getPathName());
    }

    private static List<String> names(List<BlockOrder> way, BlockOrder last) {
        List<String> names = new ArrayList<>();
        way.forEach(o -> names.add(name(o)));
        names.add(name(last));
        return names;
    }

    private static String name(BlockOrder o) {
        return o.getBlock().getUserName() + " " + o.getPathName();
    }

    private void find(BlockOrder from, BlockOrder to, BlockOrder via, BlockOrder avoid, int maxBlocks) {
        found = new ArrayList<>();
        nodes = 0;
        noRoute = false;
        new RouteFinder(caller, from, to, via, avoid, maxBlocks).run();
    }

    private void assertEveryRouteFound(BlockOrder from, BlockOrder to, BlockOrder via, BlockOrder avoid,
            int maxBlocks) {
        find(from, to, via, avoid, maxBlocks);
        List<List<String>> expected = everyRoute(from, to, via, avoid, maxBlocks);
        assertFalse(expected.isEmpty(), "there are routes to find");
        assertEquals(expected, found, "the same routes, in the same order");
    }

    @Test
    public void testFindsEveryRouteInOrder() {
        makeDoubleRing();
        assertEveryRouteFound(order(1, "0to0"), order(8, "0to0"), null, null, 7);
        assertEveryRouteFound(order(1, "0to0"), order(8, "0to0"), null, null, 30); // with a lap
        assertEveryRouteFound(order(1, "0to0"), order(8, "1to1"), null, null, 30);
        assertEveryRouteFound(order(1, "0to0"), order(1, "0to0"), null, null, 20); // all the way round
    }

    @Test
    public void testFindsEveryRouteByViaAndAvoid() {
        makeDoubleRing();
        assertEveryRouteFound(order(1, "0to0"), order(8, "0to0"), order(12, "1to1"), null, 30);
        assertEveryRouteFound(order(1, "0to0"), order(8, "0to0"), null, order(5, "0to0"), 30);
        assertEveryRouteFound(order(1, "0to0"), order(8, "0to0"), order(8, "1to1"), order(15, "0to0"), 30);
    }

    @Test
    public void testDoesNotFollowWaysThatCannotArrive() {
        makeDoubleRing();
        find(order(1, "0to0"), order(8, "0to0"), null, null, 26);
        assertFalse(found.isEmpty(), "found");
        int onRoutes = found.stream().mapToInt(List::size).sum();
        assertTrue(nodes <= onRoutes, "each node is on a route found, " + nodes + " of at most " + onRoutes);
    }

    @Test
    public void testEveryWayShownWhenThereIsNoRoute() {
        makeDoubleRing();
        find(order(1, "0to0"), order(8, "0to0"), null, null, 6);
        assertTrue(noRoute, "one block too few");
        assertEquals(10, nodes, "C1 to C4, then C5 to C7 on each track: every way there is, to look through");
    }

    @Test
    public void testPortalThatLeadsNowhereIsReported() {
        makeDoubleRing();
        Portal p = portal(3, 0);
        for (OPath path : new ArrayList<>(p.getToPaths())) {
            p.removePath(path);
        }
        find(order(1, "0to0"), order(8, "0to0"), null, null, 10);
        assertTrue(noRoute, "the only way is broken");
        JUnitAppender.assertErrorMessage("Portal \"P3_0\" does not have any paths from \"C3\" to \"C4\"");
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
        caller = new WarrantRoute() {
            @Override
            protected void selectedRoute(ArrayList<BlockOrder> orders) {
            }

            @Override
            protected void maxThrottleEventAction() {
            }

            @Override
            public void propertyChange(java.beans.PropertyChangeEvent e) {
            }

            @Override
            protected void pickRoute(List<DefaultMutableTreeNode> destNodes, DefaultTreeModel routeTree) {
                for (DefaultMutableTreeNode n : destNodes) {
                    List<String> route = new ArrayList<>();
                    for (Object o : n.getUserObjectPath()) {
                        route.add(name((BlockOrder) o));
                    }
                    found.add(route);
                }
                nodes = count(routeTree);
            }

            @Override
            protected void debugRoute(DefaultTreeModel tree, BlockOrder origin, BlockOrder dest) {
                noRoute = true;
                nodes = count(tree);
            }
        };
    }

    private static int count(DefaultTreeModel tree) {
        return Collections.list(((DefaultMutableTreeNode) tree.getRoot()).preorderEnumeration()).size();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(caller);
        caller = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
