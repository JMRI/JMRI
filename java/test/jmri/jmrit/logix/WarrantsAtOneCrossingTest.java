package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.implementation.TrainHoldsBlockAhead;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.dispatcher.DispatcherScenario;
import jmri.jmrit.roster.Roster;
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
 * Two trains come to one level crossing, with a Block for each of its tracks:
 * two Warrants, with no option on, or a Warrant and a train driven by hand, with
 * the option for manual trains to hold track. They are never on it at once, and
 * both get over.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class WarrantsAtOneCrossingTest {

    private DispatcherScenario s;
    private final Map<String, OBlock> oblocks = new HashMap<>();
    private final List<Warrant> warrants = new ArrayList<>();
    private volatile boolean both;

    @Test
    public void testTwoWarrants() throws IOException {
        VirtualTrain we = place("WE", SimulationTestLayouts.Loco.DIESEL, 200, "Approach");
        VirtualTrain ns = place("NS", SimulationTestLayouts.Loco.TANK, 200, "North");
        Warrant a = warrant("WE", SimulationTestLayouts.Loco.DIESEL, "Approach", "West", "OverWE", "East");
        Warrant b = warrant("NS", SimulationTestLayouts.Loco.TANK, "North", "OverNS", "South");
        assertNull(start(a));
        assertNull(start(b));
        s.waitFor(() -> isIn(we, "East") && a.getRunMode() == Warrant.MODE_NONE, "over: " + a.getRunningMessage());
        s.waitFor(() -> isIn(ns, "South") && b.getRunMode() == Warrant.MODE_NONE, "over: " + b.getRunningMessage());
        assertFalse(both, "never both on the crossing: " + s.events());
    }

    /** The train standing on the crossing goes first, whatever track another Warrant has already. */
    @Test
    public void testATrainStartsFromTheCrossing() throws IOException {
        VirtualTrain we = VirtualTrain.builder("WE").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL)).length(200).build())
                .length(200).build();
        SimulationTestUtil.place(we, s.block("OverWE"), s.block("West"), 250);
        JUnitUtil.waitFor(() -> s.block("OverWE").getState() == Block.OCCUPIED, "on the crossing");
        VirtualTrain ns = place("NS", SimulationTestLayouts.Loco.TANK, 200, "North");
        Warrant a = warrant("WE", SimulationTestLayouts.Loco.DIESEL, "OverWE", "East");
        Warrant b = warrant("NS", SimulationTestLayouts.Loco.TANK, "North", "OverNS", "South");
        ThreadingUtil.runOnLayout(() -> assertNull(oblocks.get("OverNS").allocate(b), "has the other track"));
        assertNull(start(a), "starts");
        s.waitFor(() -> isIn(we, "East") && a.getRunMode() == Warrant.MODE_NONE, "off it: " + a.getRunningMessage());
        assertNull(start(b));
        s.waitFor(() -> isIn(ns, "South") && b.getRunMode() == Warrant.MODE_NONE, "over: " + b.getRunningMessage());
        assertFalse(both, "never both on the crossing: " + s.events());
    }

    @Test
    public void testAWarrantAndATrainDrivenByHand() throws IOException {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        VirtualTrain we = place("WE", SimulationTestLayouts.Loco.DIESEL, 200, "Approach");
        VirtualTrain ns = place(loco.getId(), loco, 200, "North");
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            r.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            r.place(List.of(s.block("North")), true);
        });
        DccThrottle t = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        t.setIsForward(true);
        Warrant a = warrant("WE", SimulationTestLayouts.Loco.DIESEL, "Approach", "West", "OverWE", "East");
        assertNull(start(a));
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.6f));
        s.waitFor(() -> isIn(ns, "South") && !isIn(ns, "OverNS"), "the driver's train over");
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.0f));
        s.waitFor(() -> isIn(we, "East") && a.getRunMode() == Warrant.MODE_NONE, "over: " + a.getRunningMessage());
        assertFalse(both, "never both on the crossing: " + s.events());
    }

    /** At an end of the line, 400 mm from the bumper. */
    private VirtualTrain place(String name, SimulationTestLayouts.Loco loco, double lengthMm, String block)
            throws IOException {
        VirtualTrain t = VirtualTrain.builder(name).loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(loco)).length(200).build()).length(lengthMm).build();
        SimulationTestUtil.place(t, s.block(block), null, 400);
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, "shown in " + block);
        return t;
    }

    private boolean isIn(VirtualTrain t, String block) {
        return SimulationTestUtil.truth(t).getBlocks().contains(s.block(block));
    }

    private static String start(Warrant w) {
        return ThreadingUtil.runOnGUIwithReturn(() -> w.setRunMode(Warrant.MODE_RUN, null, null, null, false));
    }

    private void line(String... blocks) {
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        Portal before = null;
        for (int i = 0; i < blocks.length; i++) {
            Block b = s.block(blocks[i]);
            OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB" + (oblocks.size() + 1),
                    "O" + blocks[i]);
            ob.setSensor(b.getSensor().getDisplayName());
            ob.setLength(b.getLengthMm());
            oblocks.put(blocks[i], ob);
            Portal after = i + 1 < blocks.length ? portals.createNewPortal(blocks[i] + "-" + blocks[i + 1]) : null;
            if (before != null) {
                before.setToBlock(ob, false);
            }
            if (after != null) {
                after.setFromBlock(ob, false);
            }
            OPath path = new OPath("through", ob, before, after, new ArrayList<>());
            path.setLength(b.getLengthMm());
            ob.addPath(path);
            before = after;
        }
    }

    private Warrant warrant(String name, SimulationTestLayouts.Loco loco, String... blocks) {
        Warrant w = InstanceManager.getDefault(WarrantManager.class)
                .createNewWarrant("IW" + (warrants.size() + 1), name, false, 0);
        warrants.add(w);
        w.setTrainName(loco.getId());
        w.getSpeedUtil().setAddress(loco.getAddress().toString());
        List<BlockOrder> orders = new ArrayList<>();
        w.setThrottleCommands(new ArrayList<>());
        w.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", "O" + blocks[0]));
        w.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.4", "O" + blocks[0]));
        for (int i = 0; i < blocks.length; i++) {
            BlockOrder o = new BlockOrder(oblocks.get(blocks[i]), "through",
                    i == 0 ? null : blocks[i - 1] + "-" + blocks[i],
                    i + 1 == blocks.length ? null : blocks[i] + "-" + blocks[i + 1]);
            o.setIndex(i);
            orders.add(o);
            if (i > 0) {
                w.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "O" + blocks[i]));
            }
        }
        w.addThrottleCommand(new ThrottleSetting(3000, "Speed", "0.0", "O" + blocks[blocks.length - 1]));
        w.setBlockOrders(orders);
        return w;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::levelCrossing);
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        line("Approach", "West", "OverWE", "East");
        line("North", "OverNS", "South");
        for (String b : List.of("OverWE", "OverNS")) {
            s.block(b).addPropertyChangeListener(e -> {
                if (s.block("OverWE").getState() == Block.OCCUPIED && s.block("OverNS").getState() == Block.OCCUPIED) {
                    both = true;
                }
            });
        }
    }

    @AfterEach
    public void tearDown() {
        warrants.forEach(w -> w.stopWarrant(true, true));
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        InstanceManager.getDefault(TrainHoldsBlockAhead.class).stop();
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
