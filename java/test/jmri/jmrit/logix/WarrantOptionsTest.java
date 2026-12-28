package jmri.jmrit.logix;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;

import jmri.BeanSetting;
import jmri.InstanceManager;
import jmri.Turnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static jmri.jmrit.logix.WarrantTestLine.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests of what warrants do with the help of their windows: run another
 * warrant, repeat, leave a Tracker, choose between Trackers, and find a route.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(90)
@DisabledIfHeadless
public class WarrantOptionsTest {

    private WarrantTestLine line;
    private WarrantRoute caller;
    private final List<String> routes = new ArrayList<>();

    @Test
    public void testLeavesATracker() {
        Warrant w = line.warrant("ABC", "Express");
        w.setAddTracker(true);
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        moveOn("A", "B");
        TrackerTableAction trackers = InstanceManager.getDefault(TrackerTableAction.class);
        assertNull(trackers.findTrackerIn(line.block("B")), "none while the warrant runs");
        moveOn("B", "C");
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "run to the end");
        JUnitUtil.waitFor(() -> trackers.findTrackerIn(line.block("C")) != null, "a Tracker is left");
        Tracker t = trackers.findTrackerIn(line.block("C"));
        assertEquals("Express", t.getTrainName());

        // the train is driven on by hand
        moveOn("C", "D");
        assertEquals(List.of(line.block("D")), t.getBlocksOccupied(), "the Tracker follows it");
        assertEquals("Express", line.block("D").getValue());
    }

    @Test
    public void testNoTrackerAfterAnAbort() {
        Warrant w = line.warrant("ABC", "Express");
        w.setAddTracker(true);
        line.enter("A");
        run(w);
        waitForSpeed(w, SPEED, "running");
        control(w, Warrant.ABORT);
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "ended");
        new org.netbeans.jemmy.QueueTool().waitEmpty();
        assertNull(InstanceManager.getDefault(TrackerTableAction.class).findTrackerIn(line.block("A")));
    }

    /** With "Only Show Most Likely Trackers", the one with its path set moves, and the user isn't asked. */
    @Test
    public void testMostLikelyTracker() {
        // D's path needs a turnout that is the other way
        Turnout out = InstanceManager.turnoutManagerInstance().provideTurnout("IT2");
        line.block("D").getPathByName("through").addSetting(new BeanSetting(out, "IT2", Turnout.CLOSED));
        ThreadingUtil.runOnLayout(() -> {
            out.setCommandedState(Turnout.THROWN);
            line.turnout.setCommandedState(Turnout.CLOSED);
        });
        line.enter("B");
        line.enter("D");
        TrackerTableAction trackers = InstanceManager.getDefault(TrackerTableAction.class);
        ThreadingUtil.runOnGUI(() -> {
            assertTrue(trackers.markNewTracker(line.block("B"), "One", null));
            assertTrue(trackers.markNewTracker(line.block("D"), "Two", null));
            chooseMostLikely(trackers);
        });
        line.enter("C");
        Tracker one = trackers.findTrackerIn(line.block("B"));
        assertTrue(one.getBlocksOccupied().contains(line.block("C")), "One has come into C");
        assertEquals("One", line.block("C").getValue());
        assertEquals(List.of(line.block("D")),
                trackers.findTrackerIn(line.block("D")).getBlocksOccupied(), "Two hasn't moved");
    }

    private static void chooseMostLikely(TrackerTableAction trackers) {
        javax.swing.JMenuBar bar = trackers._frame.getJMenuBar();
        for (int i = 0; i < bar.getMenuCount(); i++) {
            for (java.awt.Component c : bar.getMenu(i).getMenuComponents()) {
                if (c instanceof javax.swing.JMenuItem
                        && Bundle.getMessage("showMostLikely").equals(((javax.swing.JMenuItem) c).getText())) {
                    ((javax.swing.JMenuItem) c).doClick(0);
                    return;
                }
                if (c instanceof javax.swing.JMenu) {
                    for (java.awt.Component d : ((javax.swing.JMenu) c).getMenuComponents()) {
                        if (d instanceof javax.swing.JMenuItem
                                && Bundle.getMessage("showMostLikely").equals(((javax.swing.JMenuItem) d).getText())) {
                            ((javax.swing.JMenuItem) d).doClick(0);
                            return;
                        }
                    }
                }
            }
        }
        fail("no menu item for the most likely Trackers");
    }

    /** A warrant that runs itself again does so as many times as it says, and then stops. */
    @Test
    public void testRepeats() {
        Warrant w = line.warrant("ABA", "Shuttle");
        w.getThrottleCommands().add(new ThrottleSetting(0, "Run Warrant", "1", w.getDisplayName()));
        w.getThrottleCommands().get(2).setTime(300);
        w.getThrottleCommands().get(3).setTime(300);
        AtomicInteger starts = new AtomicInteger();
        w.addPropertyChangeListener(Warrant.PROPERTY_WARRANT_START, e -> starts.incrementAndGet());
        line.enter("A");
        line.block("A").setValue("Shuttle");
        assertNull(start(w));
        outAndBack(w);
        JUnitUtil.waitFor(() -> starts.get() == 2, "started again by itself");
        outAndBack(w);
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "ended");
        assertEquals(2, starts.get(), "run once and repeated once");
    }

    /** One warrant runs another for the same train, on from where it ends. */
    @Test
    public void testRunsAnotherWarrant() {
        Warrant next = line.warrant("CDE", "Express");
        Warrant w = line.warrant("ABC", "Express");
        next.getSpeedUtil().setAddress(w.getSpeedUtil().getAddress());
        w.getThrottleCommands().add(new ThrottleSetting(0, "Run Warrant", "1", next.getDisplayName()));
        line.enter("A");
        line.block("A").setValue("Express");
        assertNull(start(w));
        waitForSpeed(w, SPEED, "running");
        moveOn("A", "B");
        moveOn("B", "C");
        JUnitUtil.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE, "the first is at its end");
        JUnitUtil.waitFor(() -> next.getRunMode() == Warrant.MODE_RUN, "the next is started");
        waitForSpeed(next, SPEED, "and runs");
        moveOn("C", "D");
        assertEquals(1, next.getCurrentOrderIndex(), "in D");
    }

    private void outAndBack(Warrant w) {
        long begun = System.currentTimeMillis();
        waitForSpeed(w, SPEED, "running");
        // the table takes a run started within a second of another for a second click
        JUnitUtil.waitFor(() -> System.currentTimeMillis() - begun > 1000, "a second has passed");
        moveOn("A", "B");
        JUnitUtil.waitFor(() -> w.getCurrentOrderIndex() == 1, "in B");
        moveOn("B", "A");
    }

    private void moveOn(String from, String to) {
        line.enter(to);
        line.leave(from);
    }

    private static String start(Warrant w) {
        WarrantTableFrame frame = ThreadingUtil.runOnGUIwithReturn(WarrantTableFrame::getDefault);
        return ThreadingUtil.runOnGUIwithReturn(() -> frame.runTrain(w, Warrant.MODE_RUN));
    }

    // finding a route: from B to D there are two ways, by C and by another block, Loop

    @Test
    public void testFindsEveryRoute() {
        assertEquals(List.of("A B C D E", "A B Loop D E"), find(null, null));
    }

    @Test
    public void testAvoidsABlock() {
        assertEquals(List.of("A B C D E"), find(null, "Loop"));
        assertEquals(List.of("A B Loop D E"), find(null, "C"));
        // it is one path of the block that is avoided, so B can still be gone through by its other
        assertEquals(List.of("A B Loop D E"), find(null, "B"));
    }

    @Test
    public void testGoesByABlock() {
        assertEquals(List.of("A B Loop D E"), find("Loop", null));
        assertEquals(List.of("A B C D E"), find("C", null));
    }

    private List<String> find(String via, String avoid) {
        if (InstanceManager.getDefault(OBlockManager.class).getByUserName("Loop") == null) {
            addLoop();
        }
        routes.clear();
        new RouteFinder(caller, new BlockOrder(line.block("A"), "through", null, "AB"),
                new BlockOrder(line.block("E"), "through", "DE", null),
                via == null ? null : new BlockOrder(line.block(via), "through", null, null),
                avoid == null ? null : new BlockOrder(line.block(avoid), "through", null, null), 6).run();
        java.util.Collections.sort(routes);
        return new ArrayList<>(routes);
    }

    /** Make the block Loop, beside C, with a path for it in B and in D. */
    private void addLoop() {
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        OBlock loop = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB9", "Loop");
        assertNotNull(loop);
        OBlock b = line.block("B");
        OBlock d = line.block("D");
        Portal in = portals.createNewPortal("BLoop");
        in.setFromBlock(b, false);
        in.setToBlock(loop, false);
        Portal out = portals.createNewPortal("LoopD");
        out.setFromBlock(loop, false);
        out.setToBlock(d, false);
        assertTrue(b.addPath(new OPath("loop", b, portals.getPortal("AB"), in, null)));
        assertTrue(loop.addPath(new OPath("through", loop, in, out, null)));
        assertTrue(d.addPath(new OPath("loop", d, out, portals.getPortal("DE"), null)));
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        line = new WarrantTestLine(tempDir);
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
                for (DefaultMutableTreeNode node : destNodes) {
                    routes.add(java.util.Arrays.stream(node.getUserObjectPath())
                            .map(o -> ((BlockOrder) o).getBlock().getDisplayName()).collect(Collectors.joining(" ")));
                }
            }

            @Override
            protected void debugRoute(DefaultTreeModel tree, BlockOrder origin, BlockOrder dest) {
                routes.add("none");
            }
        };
    }

    @AfterEach
    public void tearDown() {
        JUnitAppender.suppressWarnMessageStartsWith("No room for train");
        JUnitUtil.dispose(caller);
        caller = null;
        routes.clear();
        line.dispose();
        line = null;
        JUnitUtil.tearDown();
    }

}
