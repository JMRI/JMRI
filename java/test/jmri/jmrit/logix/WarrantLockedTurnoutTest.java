package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jmri.BeanSetting;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Warrant whose path needs a turnout that something else has locked the
 * other way waits for it, as it does for a block another train is in.
 * <p>
 * The route is A, B, C, with a turnout in A and one in B, both needed closed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class WarrantLockedTurnoutTest {

    private static final Object ANOTHER = "another train";

    private OBlock bA;
    private OBlock bB;
    private Turnout inA;
    private Turnout inB;
    private Sensor sB;
    private Warrant warrant;

    @Test
    public void testWaitsForALockedTurnoutThenGoesOn() {
        assertTrue(inB.lock(ANOTHER, Turnout.THROWN));
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InB")
                && warrant.getRunningMessage().contains("another train"),
                () -> "its status says what it waits for: " + warrant.getRunningMessage());
        assertFalse(bB.isAllocatedTo(warrant), "B isn't given to it with its turnout set the other way");
        assertEquals(Turnout.THROWN, inB.getCommandedState());
        assertEquals(0.0f, warrant.getSpeedUtil().getThrottle().getSpeedSetting(), 0.001f, "it stands");
        assertNull(JUnitAppender.checkForMessageStartingWith("Turnout InB"), "no command to be refused was sent");

        inB.unlock(ANOTHER);
        JUnitUtil.waitFor(() -> bB.isAllocatedTo(warrant), "given B once its turnout is unlocked");
        JUnitUtil.waitFor(() -> inB.getCommandedState() == Turnout.CLOSED, "and its turnout set");
        JUnitUtil.waitFor(() -> warrant.getSpeedUtil().getThrottle().getSpeedSetting() > 0.3f, "it goes on by itself");
    }

    /** With two turnouts on the path locked, it goes on when the last is unlocked, whichever that is. */
    @Test
    public void testWaitsForBothOfTwoLockedTurnouts() {
        Turnout second = turnout("IT3", "InB2");
        bB.getPathByName("through").addSetting(new BeanSetting(second, "InB2", Turnout.CLOSED));
        assertTrue(inB.lock(ANOTHER, Turnout.THROWN));
        assertTrue(second.lock(ANOTHER, Turnout.THROWN));
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("another train"), "waiting");
        ThreadingUtil.runOnLayout(() -> inB.unlock(ANOTHER));
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InB2"), "now for the other");
        assertFalse(bB.isAllocatedTo(warrant));
        ThreadingUtil.runOnLayout(() -> second.unlock(ANOTHER));
        JUnitUtil.waitFor(() -> bB.isAllocatedTo(warrant), "given B once both are unlocked");
        JUnitUtil.waitFor(() -> second.getCommandedState() == Turnout.CLOSED, "and both set");
        assertEquals(Turnout.CLOSED, inB.getCommandedState());
    }

    /** A turnout locked the way the Warrant needs it is no reason to wait. */
    @Test
    public void testGoesOverATurnoutLockedItsWay() {
        assertTrue(inB.lock(ANOTHER, Turnout.CLOSED));
        start();
        JUnitUtil.waitFor(() -> bB.isAllocatedTo(warrant), "given B");
        JUnitUtil.waitFor(() -> warrant.getSpeedUtil().getThrottle().getSpeedSetting() > 0.3f, "it goes");
    }

    /** A turnout in the block it starts from is asked for before it starts. */
    @Test
    public void testNotStartedOverALockedTurnout() {
        assertTrue(inA.lock(ANOTHER, Turnout.THROWN));
        ThreadingUtil.runOnLayout(() -> warrant.allocateRoute(false, warrant.getBlockOrders()));
        String msg = ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false));
        assertNotNull(msg, "not started");
        assertTrue(msg.contains("InA") && msg.contains("another train"), msg);
        assertEquals(Warrant.MODE_NONE, warrant.getRunMode());

        inA.unlock(ANOTHER);
        start();
        JUnitUtil.waitFor(() -> warrant.getSpeedUtil().getThrottle() != null, "started");
        assertEquals(Turnout.CLOSED, inA.getCommandedState());
    }

    /** Stopped while it waits, it no longer listens for the turnout. */
    @Test
    public void testStoppedWhileItWaits() {
        int before = inB.getNumPropertyChangeListeners();
        assertTrue(inB.lock(ANOTHER, Turnout.THROWN));
        start();
        JUnitUtil.waitFor(() -> inB.getNumPropertyChangeListeners() > before, "listening for it to be unlocked");
        ThreadingUtil.runOnLayout(() -> warrant.stopWarrant(true, true));
        JUnitUtil.waitFor(() -> warrant.getRunMode() == Warrant.MODE_NONE, "stopped");
        assertEquals(before, inB.getNumPropertyChangeListeners(), "listening no longer");
        inB.unlock(ANOTHER);
        assertEquals(Turnout.THROWN, inB.getCommandedState(), "left as it lies");
    }

    /** A signal controlled Warrant is given neither block, nor sets a turnout. */
    @Test
    public void testSignalControlledWarrant() {
        SCWarrant sc = new SCWarrant("IW2", "SC", 0L);
        sc.setTrainName("SCTrain");
        sc.getSpeedUtil().setAddress("998(L)");
        sc.setBlockOrders(warrant.getBlockOrders());
        assertTrue(inA.lock(ANOTHER, Turnout.THROWN));
        assertTrue(inB.lock(ANOTHER, Turnout.THROWN));
        String msg = ThreadingUtil.runOnGUIwithReturn(() -> sc.setRoute(false, null));
        assertTrue(msg != null && msg.contains("InA"), msg);
        inA.unlock(ANOTHER);
        assertNull(ThreadingUtil.runOnGUIwithReturn(() -> sc.setRoute(false, null)));
        assertEquals(Turnout.CLOSED, inA.getCommandedState());

        ThreadingUtil.runOnLayout(() -> sc.allocateBlocksAndSetTurnouts(0));
        assertFalse(bB.isAllocatedTo(sc), "not given B");
        assertEquals(Turnout.THROWN, inB.getCommandedState());
        assertNull(JUnitAppender.checkForMessageStartingWith("Turnout InB"), "no command to be refused was sent");
        inB.unlock(ANOTHER);
        ThreadingUtil.runOnLayout(() -> sc.allocateBlocksAndSetTurnouts(0)); // as its thread does every 2 seconds
        assertTrue(bB.isAllocatedTo(sc), "given B once it is unlocked");
        assertEquals(Turnout.CLOSED, inB.getCommandedState());
        ThreadingUtil.runOnLayout(sc::deAllocate);
    }

    private void start() {
        ThreadingUtil.runOnLayout(() -> warrant.allocateRoute(false, warrant.getBlockOrders()));
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false)));
    }

    private Turnout turnout(String systemName, String userName) {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).newTurnout(systemName, userName);
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        return t;
    }

    private static OBlock oblock(String systemName, String userName, String sensor, int state) {
        OBlock ob = Objects.requireNonNull(
                InstanceManager.getDefault(OBlockManager.class).createNewOBlock(systemName, userName), userName);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor(sensor);
        JUnitUtil.setBeanStateAndWait(s, state);
        ob.setSensor(sensor);
        ob.setLength(1000);
        return ob;
    }

    private static void path(OBlock ob, Portal in, Portal out, Turnout t) {
        List<BeanSetting> settings = new ArrayList<>();
        if (t != null) {
            settings.add(new BeanSetting(t, Objects.requireNonNull(t.getUserName()), Turnout.CLOSED));
        }
        OPath path = new OPath("through", ob, in, out, settings);
        path.setLength(1000);
        ob.addPath(path);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws java.io.IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        bA = oblock("OB1", "A", "IS1", Sensor.ACTIVE);
        bB = oblock("OB2", "B", "IS2", Sensor.INACTIVE);
        OBlock bC = oblock("OB3", "C", "IS3", Sensor.INACTIVE);
        sB = InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
        assertNotNull(sB);
        inA = turnout("IT1", "InA");
        inB = turnout("IT2", "InB");
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        Portal ab = Objects.requireNonNull(portals.createNewPortal("AB"));
        ab.setFromBlock(bA, false);
        ab.setToBlock(bB, false);
        Portal bc = Objects.requireNonNull(portals.createNewPortal("BC"));
        bc.setFromBlock(bB, false);
        bc.setToBlock(bC, false);
        path(bA, null, ab, inA);
        path(bB, ab, bc, inB);
        path(bC, bc, null, null);

        warrant = new Warrant("IW1", "Express");
        List<BlockOrder> orders = new ArrayList<>(List.of(new BlockOrder(bA, "through", null, "AB"),
                new BlockOrder(bB, "through", "AB", "BC"), new BlockOrder(bC, "through", "BC", null)));
        for (int i = 0; i < orders.size(); i++) {
            orders.get(i).setIndex(i);
        }
        warrant.setBlockOrders(orders);
        warrant.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", "A"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.4", "A"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "NoOp", "Enter Block", "B"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "NoOp", "Enter Block", "C"));
        warrant.addThrottleCommand(new ThrottleSetting(100, "Speed", "0.0", "C"));
        warrant.getSpeedUtil().setAddress("999(L)");
        warrant.setTrainName("Express");
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
    }

    @AfterEach
    public void tearDown() {
        warrant.stopWarrant(true, true);
        JUnitUtil.tearDown();
    }
}
