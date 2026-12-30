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
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Warrant whose path needs a turnout that isn't seen in position waits for
 * it, if that is chosen.
 * <p>
 * The route is A, B, C, with a turnout in A and one in B, both needed closed;
 * a sensor shows where each lies.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class WarrantWaitsForTurnoutTest {

    private OBlock bA;
    private OBlock bB;
    private Sensor positionA;
    private Sensor positionB;
    private Turnout inA;
    private Turnout inB;
    private Sensor sB;
    private Warrant warrant;

    @Test
    public void testWaitsUntilTheTurnoutIsThere() {
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("\"InB\" was told to go to Closed and shows Thrown"),
                () -> "its status says what it waits for: " + warrant.getRunningMessage());
        assertEquals(Turnout.CLOSED, inB.getCommandedState(), "it was told to move");
        assertTrue(bB.isAllocatedTo(warrant), "and B kept for the train");
        JUnitUtil.waitFor(500);
        assertEquals(0.0f, speed(), 0.001f, "it stands");

        show(positionB, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes on by itself");
        assertNull(warrant.getBlockOrderAt(1).getNotThereMessage(warrant));
    }

    /** The turnout in the block it starts from is under or in front of it. */
    @Test
    public void testWaitsForTheTurnoutItStartsOver() {
        show(positionA, Sensor.ACTIVE);
        show(positionB, Sensor.INACTIVE);
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InA"), () -> warrant.getRunningMessage());
        assertEquals(0.0f, speed(), 0.001f, "it stands");
        show(positionA, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes on by itself");
    }

    @Test
    public void testWaitsForEachOfTwo() {
        show(positionA, Sensor.ACTIVE);
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InA"), () -> warrant.getRunningMessage());
        show(positionA, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InB"), () -> warrant.getRunningMessage());
        assertEquals(0.0f, speed(), 0.001f, "it still stands");
        show(positionB, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes on by itself");
    }

    /** As it always was. */
    @Test
    public void testDoesNotWaitWithTheOptionOff() {
        WarrantPreferences.getDefault().setWaitForTurnouts(false);
        start();
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes");
        assertEquals(Turnout.THROWN, inB.getKnownState());
    }

    @Test
    public void testGoesOnWhenTheOptionIsTurnedOff() {
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InB"), () -> warrant.getRunningMessage());
        ThreadingUtil.runOnLayout(() -> WarrantPreferences.getDefault().setWaitForTurnouts(false));
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes on");
    }

    @Test
    public void testATurnoutWithNoFeedbackIsNotWaitedFor() {
        inB.setFeedbackMode(Turnout.DIRECT);
        start();
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes");
    }

    /** Stopped while it waits, it no longer listens for the turnout. */
    @Test
    public void testStoppedWhileItWaits() {
        int before = inB.getNumPropertyChangeListeners();
        start();
        JUnitUtil.waitFor(() -> warrant.getRunningMessage().contains("InB"), () -> warrant.getRunningMessage());
        assertTrue(inB.getNumPropertyChangeListeners() > before);
        ThreadingUtil.runOnLayout(() -> warrant.stopWarrant(true, true));
        JUnitUtil.waitFor(() -> warrant.getRunMode() == Warrant.MODE_NONE, "stopped");
        assertEquals(before, inB.getNumPropertyChangeListeners(), "listening no longer");
    }

    /** A turnout that moves as asked, a little later, doesn't stop a train on its way. */
    @Test
    public void testRunsToTheEnd() throws jmri.JmriException {
        show(positionB, Sensor.INACTIVE);
        start();
        JUnitUtil.waitFor(() -> speed() > 0.3f, "it goes");
        ThreadingUtil.runOnLayoutWithJmriException(() -> sB.setState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> warrant.getCurrentOrderIndex() == 1, "into B");
        // moved under the train: it is in B already, and isn't stopped
        show(positionB, Sensor.ACTIVE);
        JUnitUtil.waitFor(300);
        assertNull(warrant.getBlockOrderAt(1).getNotThereMessage(warrant));
        assertTrue(speed() > 0.3f, "it still runs");
    }

    @Test
    public void testPreferenceIsKept() {
        WarrantPreferences prefs = WarrantPreferences.getDefault();
        org.jdom2.Element root = new org.jdom2.Element("test");
        assertTrue(prefs.store(root));
        String on = new org.jdom2.output.XMLOutputter().outputString(root);
        assertTrue(on.contains("<WaitForTurnouts>true</WaitForTurnouts>"), on);
        prefs.setWaitForTurnouts(false);
        root = new org.jdom2.Element("test");
        assertTrue(prefs.store(root));
        assertFalse(new org.jdom2.output.XMLOutputter().outputString(root).contains("WaitForTurnouts"),
                "nothing written with it off");
    }

    private float speed() {
        jmri.DccThrottle throttle = warrant.getSpeedUtil().getThrottle();
        return throttle == null ? 0 : throttle.getSpeedSetting();
    }

    /** Active is thrown. */
    private static void show(Sensor position, int state) {
        JUnitUtil.setBeanStateAndWait(position, state);
    }

    private void start() {
        ThreadingUtil.runOnLayout(() -> warrant.allocateRoute(false, warrant.getBlockOrders()));
        assertNull(ThreadingUtil.runOnGUIwithReturn(
                () -> warrant.setRunMode(Warrant.MODE_RUN, null, null, null, false)));
    }

    private static Turnout turnout(String systemName, String userName, String position) throws jmri.JmriException {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).newTurnout(systemName, userName);
        t.provideFirstFeedbackSensor(position);
        t.setFeedbackMode(Turnout.ONESENSOR);
        t.setInitialKnownStateFromFeedback(); // as when a panel is loaded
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
    public void setUp(@TempDir File folder) throws java.io.IOException, jmri.JmriException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(folder));
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        bA = oblock("OB1", "A", "IS1", Sensor.ACTIVE);
        bB = oblock("OB2", "B", "IS2", Sensor.INACTIVE);
        OBlock bC = oblock("OB3", "C", "IS3", Sensor.INACTIVE);
        sB = InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
        assertNotNull(sB);
        positionA = InstanceManager.getDefault(SensorManager.class).provideSensor("ISPA");
        positionB = InstanceManager.getDefault(SensorManager.class).provideSensor("ISPB");
        show(positionA, Sensor.INACTIVE);
        show(positionB, Sensor.ACTIVE);
        inA = turnout("IT1", "InA", "ISPA");
        inB = turnout("IT2", "InB", "ISPB");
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
        WarrantPreferences.getDefault().setWaitForTurnouts(true);
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
    }

    @AfterEach
    public void tearDown() {
        warrant.stopWarrant(true, true);
        JUnitUtil.tearDown();
    }
}
