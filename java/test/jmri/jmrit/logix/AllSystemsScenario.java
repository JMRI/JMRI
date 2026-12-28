package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockHolders;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.implementation.ManualTrainHolds;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.dispatcher.DispatcherOptionsForTests;
import jmri.jmrit.dispatcher.DispatcherScenario;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.entryexit.DestinationPoints;
import jmri.jmrit.entryexit.EntryExitPairs;
import jmri.jmrit.entryexit.EntryExitTestUtil;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

/**
 * Dispatcher, Warrants, Entry/Exit routes and trains driven by hand on one
 * simulated layout, {@link SimulationTestLayouts#loopWithPassingLoop()}: an
 * OBlock for each Block, that shares its sensor, a button for a route at each
 * end of the station, and throttles.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class AllSystemsScenario {

    /** Round the loop, the way the trains run; Main and Loop are the two roads of the station. */
    private static final List<String> ROUND = List.of("Line1", "Line2", "Line3", "Line4", "West", "Main", "East");

    final DispatcherScenario s;
    private final Map<String, OBlock> oblocks = new HashMap<>();
    private final List<Warrant> warrants = new ArrayList<>();
    private final Map<String, DestinationPoints> routes = new HashMap<>();

    AllSystemsScenario(File folder) throws IOException {
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        prefs.setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        prefs.setTimeIncrement(500);
        prefs.setThrottleIncrement(0.1f);
        InstanceManager.getDefault(jmri.implementation.SignalSpeedMap.class).setRampParams(0.1f, 500);
        makeOBlocks();
    }

    private void makeOBlocks() {
        int n = 0;
        for (Block b : s.layout().getBlocks().values()) {
            OBlock ob = InstanceManager.getDefault(OBlockManager.class)
                    .createNewOBlock("OB" + (++n), "O" + b.getUserName());
            ob.setSensor(b.getSensor().getDisplayName());
            ob.setLength(b.getLengthMm());
            oblocks.put(b.getUserName(), ob);
        }
        for (int i = 0; i < ROUND.size(); i++) {
            join(ROUND.get(i), ROUND.get((i + 1) % ROUND.size()));
        }
        join("West", "Loop");
        join("Loop", "East");
        for (int i = 0; i < ROUND.size(); i++) {
            String b = ROUND.get(i);
            String before = ROUND.get((i + ROUND.size() - 1) % ROUND.size());
            String after = ROUND.get((i + 1) % ROUND.size());
            if ("West".equals(b) || "East".equals(b)) {
                String line = "West".equals(b) ? "Line4" : "Line1";
                path(b, line, "Main", Turnout.CLOSED);
                path(b, line, "Loop", Turnout.THROWN);
            } else {
                path(b, before, after, Turnout.UNKNOWN);
            }
        }
        path("Loop", "West", "East", Turnout.UNKNOWN);
    }

    /** The name of the Portal between two Blocks, and so of a path. */
    private static String between(String a, String b) {
        return String.join("-", new TreeSet<>(List.of(a, b)));
    }

    private void join(String a, String b) {
        Portal p = InstanceManager.getDefault(PortalManager.class).createNewPortal(between(a, b));
        p.setFromBlock(oblocks.get(a), false);
        p.setToBlock(oblocks.get(b), false);
    }

    private void path(String block, String a, String b, int state) {
        OBlock ob = oblocks.get(block);
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        ArrayList<BeanSetting> settings = new ArrayList<>();
        if (state != Turnout.UNKNOWN) {
            Turnout t = s.layout().turnout(block);
            settings.add(new BeanSetting(t, t.getDisplayName(), state));
        }
        OPath path = new OPath(between(a, b), ob, portals.getPortal(between(a, block)),
                portals.getPortal(between(block, b)), settings);
        path.setLength(ob.getLengthMm());
        ob.addPath(path);
    }

    OBlock oblock(String name) {
        return oblocks.get(name);
    }

    /**
     * Make a Warrant that runs a loco at half throttle over some Blocks, the
     * first of which the train stands in, and stops it in the last. It is in
     * the Warrant manager, as one from the Warrant List is.
     */
    Warrant warrant(String name, SimulationTestLayouts.Loco loco, String... blocks) {
        return prepared(InstanceManager.getDefault(WarrantManager.class)
                .createNewWarrant("IW" + (warrants.size() + 1), name, false, 0), loco, blocks);
    }

    /** As {@link #warrant}, not in the Warrant manager, as one made in the window for an NX Warrant isn't. */
    Warrant nxWarrant(String name, SimulationTestLayouts.Loco loco, String... blocks) {
        return prepared(new Warrant("IW" + (warrants.size() + 1), name), loco, blocks);
    }

    /** As {@link #warrant}, a Fast Reacting Warrant. */
    Warrant fastReacting(String name, SimulationTestLayouts.Loco loco, String... blocks) {
        return prepared(InstanceManager.getDefault(WarrantManager.class)
                .createNewWarrant("IW" + (warrants.size() + 1), name, true, 500), loco, blocks);
    }

    private Warrant prepared(Warrant w, SimulationTestLayouts.Loco loco, String... blocks) {
        warrants.add(w);
        w.setTrainName(loco.getId());
        w.getSpeedUtil().setAddress(loco.getAddress().toString());
        List<BlockOrder> orders = new ArrayList<>();
        for (int i = 0; i < blocks.length; i++) {
            String before = i > 0 ? blocks[i - 1] : beyond(blocks[0], blocks[1]);
            String after = i + 1 < blocks.length ? blocks[i + 1] : beyond(blocks[i], blocks[i - 1]);
            BlockOrder o = new BlockOrder(oblock(blocks[i]), between(before, after),
                    i == 0 ? "" : between(before, blocks[i]),
                    i + 1 == blocks.length ? "" : between(blocks[i], after));
            o.setIndex(i);
            orders.add(o);
        }
        w.setBlockOrders(orders);
        w.setThrottleCommands(new ArrayList<>());
        w.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", "O" + blocks[0]));
        w.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.5", "O" + blocks[0]));
        for (int i = 1; i < blocks.length; i++) {
            w.addThrottleCommand(new ThrottleSetting(1000, "NoOp", "Enter Block", "O" + blocks[i]));
        }
        w.addThrottleCommand(new ThrottleSetting(3000, "Speed", "0.0", "O" + blocks[blocks.length - 1]));
        return w;
    }

    /** The Block beyond one, away from another: for a Block at the end of a route, any path through it will do. */
    private String beyond(String block, String from) {
        int i = ROUND.indexOf(block);
        if ("Loop".equals(block)) {
            return "West".equals(from) ? "East" : "West";
        }
        String before = ROUND.get((i + ROUND.size() - 1) % ROUND.size());
        String after = ROUND.get((i + 1) % ROUND.size());
        boolean fromBefore = from.equals(before) || ("Loop".equals(from) && "Main".equals(before));
        return fromBefore ? after : before;
    }

    static String start(Warrant w) {
        return ThreadingUtil.runOnGUIwithReturn(() -> w.setRunMode(Warrant.MODE_RUN, null, null, null, false));
    }

    /** Turn routing on, and put a button for a route at the end of each road, both ways, and out on the line. */
    void routing() {
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutEditor panel = s.layout().getEditor();
        ThreadingUtil.runOnGUI(() -> {
            for (LayoutTurnout t : panel.getLayoutTurnouts()) {
                String n = t.getTurnout().getUserName() != null ? t.getTurnout().getUserName() : t.getTurnoutName();
                String at = n.contains("West") ? "West" : "East";
                t.setSensorA(button(at + " from line"));
                t.setSensorB(button(at + " from Main"));
                t.setSensorC(button(at + " from Loop"));
            }
            for (PositionablePoint p : panel.getPositionablePoints()) {
                p.setEastBoundSensor(button(p.getName() + " east"));
                p.setWestBoundSensor(button(p.getName() + " west"));
            }
            lbm.enableAdvancedRouting(true);
            // or a window asks for a click as a route is refused
            InstanceManager.getDefault(EntryExitPairs.class).setQuietFail(true);
        });
        s.waitFor(lbm::routingStablised, "routes worked out");
    }

    private static String button(String name) {
        Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor("ISNX:" + name);
        assertDoesNotThrow(() -> sensor.setState(Sensor.INACTIVE));
        return sensor.getSystemName();
    }

    /**
     * Make a route with full interlocking from one Block to another, by the
     * buttons at the far end of the first and of the last.
     *
     * @param from   the Block the route starts in
     * @param first  the Block it goes into first
     * @param to     the Block it ends in
     * @param beyond the Block after that
     */
    DestinationPoints route(String from, String first, String to, String beyond) {
        EntryExitPairs eep = InstanceManager.getDefault(EntryExitPairs.class);
        return routes.computeIfAbsent(from + ">" + to, k -> ThreadingUtil.runOnGUIwithReturn(() -> {
            LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
            LayoutEditor panel = s.layout().getEditor();
            Sensor a = lbm.getFacingSensor(s.block(from), s.block(first), panel);
            Sensor b = lbm.getFacingSensor(s.block(to), s.block(beyond), panel);
            assertNotNull(a, "button from " + from + " to " + first);
            assertNotNull(b, "button from " + to + " to " + beyond);
            eep.addNXDestination(a, b, panel);
            eep.setEntryExitType(a, panel, b, EntryExitPairs.FULLINTERLOCK);
            for (DestinationPoints dp : eep.getNamedBeanSet()) {
                if (dp.getDestPoint().getSensor() == b && dp.getSource().getPoint().getSensor() == a) {
                    return dp;
                }
            }
            throw new IllegalStateException("no route " + k);
        }));
    }

    /** Ask for a route, as with its buttons, and wait until it has been set or refused. */
    static void ask(DestinationPoints dp) {
        EntryExitPairs eep = InstanceManager.getDefault(EntryExitPairs.class);
        ThreadingUtil.runOnLayout(() -> eep.setSingleSegmentRoute(dp.getSystemName()));
        EntryExitTestUtil.waitUntilSet();
    }

    /**
     * Ask for a route that can't be set yet, and have it wait in the list of
     * stacked routes, put there by a program if the request didn't.
     */
    static void stack(DestinationPoints dp) {
        ask(dp);
        assertFalse(dp.isActive(), dp.getUserName() + " not set");
        EntryExitPairs eep = InstanceManager.getDefault(EntryExitPairs.class);
        ThreadingUtil.runOnGUI(() -> eep.stackNXRoute(dp, false));
        assertTrue(eep.isRouteStacked(dp, false), dp.getUserName() + " stacked");
    }

    /** Cancel a route, if it is set. */
    static void cancel(DestinationPoints dp) {
        EntryExitTestUtil.waitUntilSet();
        EntryExitPairs eep = InstanceManager.getDefault(EntryExitPairs.class);
        if (dp.isActive()) {
            eep.setClearDownOption(EntryExitPairs.AUTOCANCEL);
            ask(dp);
        }
    }

    /** Have train tracking know a train, as a marker dropped on its Block does. */
    TrainRecord track(SimulationTestLayouts.Loco loco, String block) {
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            r.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            r.place(List.of(s.block(block)), true);
        });
        return r;
    }

    /** A train driven with a throttle, which train tracking has where it is. */
    final class Manual {

        final SimulationTestLayouts.Loco loco;
        final VirtualTrain train;
        final TrainRecord record;
        final DccThrottle throttle;

        Manual(SimulationTestLayouts.Loco loco, String block, String from, double frontMm) throws IOException {
            this.loco = loco;
            train = s.place(loco.getId(), loco, 150, block, from, frontMm);
            record = track(loco, block);
            throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
            throttle.setIsForward(true);
        }

        void drive(float speed) {
            ThreadingUtil.runOnLayout(() -> throttle.setSpeedSetting(speed));
        }

        String refusal() {
            return InstanceManager.getDefault(ManualTrainHolds.class).getRefusal(record);
        }

        float limit() {
            return InstanceManager.getDefault(ThrottleSpeedLimits.class).getSpeedLimit(loco.getAddress(),
                    throttle.getIsForward());
        }
    }

    /** Wait up to a minute, and say who waits for what, and who holds what, if it is in vain. */
    void waitFor(JUnitUtil.ReleaseUntil condition, String what) {
        try {
            s.waitFor(condition, what);
        } catch (org.opentest4j.AssertionFailedError e) {
            StringBuilder b = new StringBuilder("STATE: held, unoccupied ")
                    .append(heldWithNoTrainThere()).append("; locked ").append(lockedTurnouts());
            warrants.forEach(w -> b.append("; ").append(w.getDisplayName()).append(": ").append(w.getRunningMessage()));
            routes.values().forEach(r -> b.append("; ").append(r.getUserName()).append(r.isActive() ? " set" : " not set"));
            throw new org.opentest4j.AssertionFailedError(b + "\n" + e.getMessage(), e);
        }
    }

    /** Have Dispatcher, Warrants and routes keep off track another holds, by the options each has for it. */
    void keepOff(boolean on) {
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        prefs.setKeepOffDispatcherTrack(on);
        prefs.setKeepOffEntryExitRoutes(on);
        prefs.setKeepOffTrackAheadOfTrains(on);
        InstanceManager.getDefault(EntryExitPairs.class).setKeepOffHeldTrack(on);
        s.dispatcher();
        DispatcherOptionsForTests.keepOff(on);
    }

    /** Where each train is, and how fast; for messages. */
    static String describe() {
        StringBuilder b = new StringBuilder();
        SimulationTestUtil.truth().getTrains().forEach(t -> b.append(t.getTrain().getName()).append(" in ")
                .append(t.getBlocks().stream().map(jmri.NamedBean::getDisplayName).collect(Collectors.toList()))
                .append(", ").append(t.getSpeedMmPerSecond()).append(" mm/s; "));
        return b.toString();
    }

    boolean isAllIn(VirtualTrain t, String block) {
        return SimulationTestUtil.truth(t).getBlocks().equals(List.of(s.block(block)));
    }

    boolean isIn(VirtualTrain t, String... blocks) {
        for (String b : blocks) {
            if (SimulationTestUtil.truth(t).getBlocks().contains(s.block(b))) {
                return true;
            }
        }
        return false;
    }

    static boolean standing(VirtualTrain t) {
        return SimulationTestUtil.truth(t).getSpeedMmPerSecond() == 0.0;
    }

    static void noneCrashed() {
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(),
                "collisions: " + SimulationTestUtil.truth().getCollisions());
        SimulationTestUtil.truth().getTrains()
                .forEach(t -> assertFalse(t.isCrashed(), t.getTrain().getName() + " crashed"));
    }

    /** What is held in Blocks that no train is in, or by anything but a train in them; for messages too. */
    Map<String, String> heldWithNoTrainThere() {
        Map<String, String> held = new HashMap<>();
        s.layout().getBlocks().forEach((name, b) -> {
            if (b.getState() != Block.OCCUPIED) {
                List<BlockHolders.Holding> h = ThreadingUtil.runOnGUIwithReturn(
                        () -> InstanceManager.getDefault(BlockHolders.class).getHoldings(b));
                if (!h.isEmpty()) {
                    held.put(name, h.toString());
                }
            }
        });
        return held;
    }

    /** The turnouts still locked, and by what. */
    Map<String, String> lockedTurnouts() {
        Map<String, String> locked = new HashMap<>();
        for (String n : List.of("West", "East")) {
            Turnout t = s.layout().turnout(n);
            if (t.isLocked()) {
                locked.put(n, t.getLockHolders().toString());
            }
        }
        return locked;
    }

    void dispose() {
        warrants.forEach(w -> w.stopWarrant(true, true));
        routes.values().forEach(AllSystemsScenario::cancel);
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        InstanceManager.getDefault(jmri.implementation.TrainHoldsBlockAhead.class).stop();
        s.dispose();
        InstanceManager.getDefault(WarrantManager.class).dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
    }
}
