package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.jmrit.dispatcher.DispatcherScenario;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Warrant's train comes to a level crossing with a Block for each of its
 * tracks, while Dispatcher holds the other track. With "Keep off track held
 * by Dispatcher" on it stops before the crossing, and goes on when Dispatcher
 * lets it go. With it off, the default, it goes on.
 * <p>
 * Runs on {@link SimulationTestLayouts#levelCrossing()}, with an OBlock for
 * each Block of the line from West to East.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class WarrantAtACrossingTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private Warrant warrant;
    private OBlock over;
    private Section across;
    private VirtualTrain train;

    @Test
    public void testStopsBeforeACrossingDispatcherHoldsThenGoesOn() throws IOException {
        WarrantPreferences.getDefault().setKeepOffDispatcherTrack(true);
        start();
        SimulationTestUtil.waitForFrontIn(train, s.block("West"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0
                || SimulationTestUtil.truth(train).getFrontBlock() != s.block("West"), "stopped, or on to the crossing");
        assertEquals(List.of(s.block("West")), SimulationTestUtil.truth(train).getBlocks(), "stopped before the crossing");
        assertNull(over.getWarrant(), "not given the crossing");

        // this Warrant isn't in the Warrant manager, as an NX Warrant isn't
        ThreadingUtil.runOnLayout(() -> across.setState(Section.FREE));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East"), "over the crossing");
        waitForEnd();
    }

    @Test
    public void testOffItGoesOverTheCrossing() throws IOException {
        assertFalse(WarrantPreferences.getDefault().getKeepOffDispatcherTrack(), "off by default");
        start();
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East"), "over the crossing");
        assertEquals(Section.FORWARD, across.getState(), "Dispatcher holds the other track still");
        waitForEnd();
    }

    private void start() throws IOException {
        train = VirtualTrain.builder("Express").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(LOCO)).length(200).build()).length(200).build();
        SimulationTestUtil.place(train, s.block("Approach"), null, 300); // from the end bumper
        JUnitUtil.waitFor(() -> s.block("Approach").getState() == Block.OCCUPIED, "shown in Approach");
        ThreadingUtil.runOnLayout(() -> across.setState(Section.FORWARD));
        ThreadingUtil.runOnLayout(() -> warrant.allocateRoute(false, warrant.getBlockOrders()));
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false)));
    }

    private void waitForEnd() {
        s.waitFor(() -> warrant.getRunMode() == Warrant.MODE_NONE
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "the Warrant's run done");
        assertFalse(SimulationTestUtil.truth(train).isCrashed());
    }

    /** An OBlock on the same track as a Block, with one path between its Portals. */
    private static OBlock oblock(String systemName, Block same, Portal in, Portal out) {
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock(systemName, "O" + same.getUserName());
        assertNotNull(ob);
        assertNotNull(same.getSensor());
        ob.setSensor(same.getSensor().getDisplayName());
        ob.setLength(same.getLengthMm());
        if (in != null) {
            in.setToBlock(ob, false);
        }
        if (out != null) {
            out.setFromBlock(ob, false);
        }
        OPath path = new OPath("through", ob, in, out, new ArrayList<>());
        path.setLength(same.getLengthMm());
        ob.addPath(path);
        return ob;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::levelCrossing);
        across = s.section("OverNS", "North", "OverNS");
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        Portal aw = portals.createNewPortal("AW");
        Portal wo = portals.createNewPortal("WO");
        Portal oe = portals.createNewPortal("OE");
        OBlock approach = oblock("OB1", s.block("Approach"), null, aw);
        OBlock west = oblock("OB2", s.block("West"), aw, wo);
        over = oblock("OB3", s.block("OverWE"), wo, oe);
        OBlock east = oblock("OB4", s.block("East"), oe, null);

        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        SimulationTestLayouts.rosterEntry(LOCO);
        warrant = new Warrant("IW1", "Express");
        warrant.setTrainName(LOCO.getId());
        warrant.getSpeedUtil().setAddress(LOCO.getAddress().getNumber() + "(L)");
        List<BlockOrder> orders = new ArrayList<>(List.of(new BlockOrder(approach, "through", null, "AW"),
                new BlockOrder(west, "through", "AW", "WO"), new BlockOrder(over, "through", "WO", "OE"),
                new BlockOrder(east, "through", "OE", null)));
        for (int i = 0; i < orders.size(); i++) {
            orders.get(i).setIndex(i);
        }
        warrant.setBlockOrders(orders);
        warrant.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", "OApproach"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.4", "OApproach"));
        warrant.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "OWest"));
        warrant.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "OOverWE"));
        warrant.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "OEast"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.0", "OEast"));
    }

    @AfterEach
    public void tearDown() {
        warrant.stopWarrant(true, true);
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
