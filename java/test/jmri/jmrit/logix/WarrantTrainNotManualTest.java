package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.implementation.ManualTrainHolds;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.dispatcher.DispatcherScenario;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train a Warrant runs is not a manual train: with Manual Trains Hold Track
 * as They Go on, its throttle isn't limited, and no track or turnout is held
 * for it but what its Warrant holds.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, with an OBlock
 * for each of Line2, Line3 and Line4 that shares its Block's sensor.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class WarrantTrainNotManualTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private Warrant warrant;
    private ManualTrainHolds holds;

    /**
     * A train stands behind the Warrant's, and the way ahead of it is free.
     * Taken for a manual train just put down, the way it goes wouldn't be
     * known, and it would be held to a creep because of the one behind.
     *
     * @throws IOException if a roster file can't be written
     */
    @Test
    public void testRunsAtItsOwnSpeedWithATrainBehindIt() throws IOException {
        s.place("Behind", SimulationTestLayouts.Loco.TANK, 150, "Line1", "East", 600);
        VirtualTrain train = s.place("Express", LOCO, 200, "Line2", "Line1", 300);
        // both trains first: Line2 shown occupied beside a train known in Line1 would be that one moving on
        placeRecord(SimulationTestLayouts.Loco.TANK, "Line1");
        TrainRecord record = placeRecord(LOCO, "Line2");
        waitHeld(record, "Line2"); // a manual train until the Warrant runs it
        List<Object> limited = new CopyOnWriteArrayList<>();
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);

        assertNull(warrant.allocateRoute(false, warrant.getBlockOrders()));
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false)));
        s.waitFor(() -> holds.getHeld(record).isEmpty() || SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0,
                "let go of, or on the move");
        limits.addPropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, e -> {
            if (LOCO.getAddress().equals(e.getNewValue())
                    && !Float.isNaN(limits.getSpeedLimit(LOCO.getAddress(), true))) {
                limited.add(limits.getSpeedLimit(LOCO.getAddress(), true));
            }
        });
        SimulationTestUtil.waitForFrontIn(train, s.block("Line3"));
        assertTrue(SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 150.0,
                "at the speed the Warrant set, not a creep: " + SimulationTestUtil.truth(train).getSpeedMmPerSecond());
        SimulationTestUtil.waitForFrontIn(train, s.block("Line4"));
        s.waitFor(() -> warrant.getRunMode() == Warrant.MODE_NONE
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "the Warrant's run done");
        assertEquals(List.of(), limited, "never limited");
        assertFalse(SimulationTestUtil.truth(train).isCrashed());

        // done: it is a manual train again
        waitHeld(record, "Line4");
    }

    /**
     * The Warrant runs its train automatically only from when it has the
     * train at its first OBlock, and not while a person drives it.
     */
    @Test
    public void testOnlyWhileTheWarrantRunsItAutomatically() {
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(LOCO.getId());
        TrainRecord other = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Other");
        assertNull(warrant.allocateRoute(false, warrant.getBlockOrders()));
        assertFalse(holders.isRunAutomatically(record), "only allocated");
        ThreadingUtil.runOnLayout(() -> warrant.setRunMode(Warrant.MODE_MANUAL, null, null, null, false));
        assertFalse(holders.isRunAutomatically(record), "driven by a person, the Warrant setting the way");
        warrant.stopWarrant(true, true);

        ThreadingUtil.runOnLayout(() -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false));
        assertEquals(Warrant.MODE_RUN, warrant.getRunMode());
        assertFalse(holders.isRunAutomatically(record), "waiting for its train to be brought to Line2");
        ThreadingUtil.runOnLayout(() -> s.block("Line2").getSensor().setCommandedState(jmri.Sensor.ACTIVE));
        s.waitFor(() -> holders.isRunAutomatically(record), "run by the Warrant");
        assertFalse(holders.isRunAutomatically(other), "another train");
        warrant.stopWarrant(true, true);
        s.waitFor(() -> !holders.isRunAutomatically(record), "no longer once it is stopped");
    }

    private void waitHeld(TrainRecord record, String block) {
        Block b = s.block(block);
        s.waitFor(() -> holds.getHeld(record).contains(b), record.getName() + " holds " + block);
    }

    /** Make a record for a loco's train and place it, front known, as dropping its marker does. */
    private TrainRecord placeRecord(SimulationTestLayouts.Loco loco, String block) {
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block(block)), true);
        });
        return record;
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
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        holds = InstanceManager.getDefault(ManualTrainHolds.class);
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        Portal p23 = portals.createNewPortal("P23");
        Portal p34 = portals.createNewPortal("P34");
        OBlock o2 = oblock("OB2", s.block("Line2"), null, p23);
        OBlock o3 = oblock("OB3", s.block("Line3"), p23, p34);
        OBlock o4 = oblock("OB4", s.block("Line4"), p34, null);

        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        SimulationTestLayouts.rosterEntry(LOCO);
        warrant = new Warrant("IW1", "Express");
        warrant.setTrainName(LOCO.getId());
        warrant.getSpeedUtil().setAddress(LOCO.getAddress().getNumber() + "(L)");
        warrant.setBlockOrders(new ArrayList<>(List.of(new BlockOrder(o2, "through", "", "P23"),
                new BlockOrder(o3, "through", "P23", "P34"), new BlockOrder(o4, "through", "P34", null))));
        warrant.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", "OLine2"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.5", "OLine2"));
        warrant.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "OLine3"));
        warrant.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "OLine4"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.0", "OLine4"));
    }

    @AfterEach
    public void tearDown() {
        warrant.stopWarrant(true, true);
        // the holds stop listening only when turned off
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
