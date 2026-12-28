package jmri.jmrit.logix;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import jmri.BeanSetting;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.Turnout;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests which blocks a warrant with "Share Route" keeps when its route comes
 * back to blocks the train has left.
 * <p>
 * The blocks A, B, C, D and E are in a line, and the train goes to the far end
 * and back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class WarrantShareRouteReleaseTest {

    private static final String LINE = "ABCDE";

    private final List<Warrant> warrants = new ArrayList<>();
    private Turnout turnout;

    @Test
    public void testStartBlockReleasedOnceTheTrainIsAway() {
        Warrant w = start("ABCDEDCBA", true);
        enter("B");
        enter("C");
        enter("D");
        // a long train: its tail leaves A only now
        leave("A");
        assertNull(block("A").getWarrant(), "A is wanted only at the end of the route");
        assertEquals(w, block("D").getWarrant(), "the train is in D");
        assertEquals(w, block("E").getWarrant(), "E is ahead");

        Warrant other = newWarrant("AB", true);
        assertNull(other.setRoute(false, null), "another warrant can have A");
        assertEquals(other, block("A").getWarrant());
    }

    @Test
    public void testBlockPassedLaterReleased() {
        start("ABCDEDCBA", true);
        enter("B");
        leave("A");
        enter("C");
        leave("B");
        enter("D");
        leave("C");
        assertNull(block("A").getWarrant(), "A released");
        assertNull(block("B").getWarrant(), "B released");
        assertNull(block("C").getWarrant(), "C, three blocks ahead on the way back, released");
    }

    @Test
    public void testBlockWantedSoonKept() {
        Warrant w = start("ABCDEDCBA", true);
        enter("B");
        leave("A");
        enter("C");
        leave("B");
        enter("D");
        leave("C");
        enter("E");
        leave("D");
        assertEquals(4, w.getCurrentOrderIndex(), "in E");
        assertEquals(w, block("D").getWarrant(), "D is the next block");
        assertEquals(w, block("C").getWarrant(), "C is allocated again, as the one after");
    }

    @Test
    public void testNextBlockKeptOnAShortRoute() {
        Warrant w = start("ABA", true);
        enter("B");
        leave("A");
        assertEquals(w, block("A").getWarrant(), "A is the next block");
        enter("A");
        assertEquals(2, w.getCurrentOrderIndex(), "the train is followed back into A");
    }

    @Test
    public void testBlockAllocatedAndTurnoutSetAgain() {
        Warrant w = start("ABCDEDCBA", true);
        outAndPartWayBack();
        assertNull(block("A").getWarrant(), "A released on the way out");
        // something else has used A meanwhile
        ThreadingUtil.runOnLayout(() -> turnout.setCommandedState(Turnout.THROWN));
        enter("C");
        leave("D");
        enter("B");
        leave("C");
        assertEquals(w, block("A").getWarrant(), "A allocated again");
        JUnitUtil.waitFor(() -> turnout.getKnownState() == Turnout.CLOSED, "turnout in A set again");
        enter("A");
        assertEquals(8, w.getCurrentOrderIndex(), "at the end of the route");
    }

    @Test
    public void testWaitsForABlockAnotherHas() {
        Warrant w = start("ABCDEDCBA", true);
        outAndPartWayBack();
        Warrant other = newWarrant("AB", true);
        other.setTrainName("Other");
        ThreadingUtil.runOnLayout(() -> assertNull(block("A").allocate(other), "A is free to take"));
        enter("C");
        leave("D");
        enter("B");
        assertEquals(block("A"), w._stoppingBlock, "waits for A");
        // the script keeps the train standing, so there is no speed to plan the stop from
        JUnitAppender.assertWarnMessageStartsWith("ABCDEDCBA0: script unfit cmd#10.");
        assertEquals(other, block("A").getWarrant(), "A is still the other's");

        ThreadingUtil.runOnLayout(() -> block("A").deAllocate(other));
        JUnitUtil.waitFor(() -> w.equals(block("A").getWarrant()), "A allocated once the other lets go of it");
    }

    @Test
    public void testStartBlockReleasedWhenTheNextIsDark() {
        block("B").setSensor(null);
        assertTrue(block("B").isDark(), "B is dark");
        Warrant w = start("ABCDEDCBA", true);
        leave("A"); // so the train is in B
        assertEquals(1, w.getCurrentOrderIndex(), "in B");
        assertNull(block("A").getWarrant(), "A released");
    }

    @Test
    public void testAllKeptWithoutShareRoute() {
        Warrant w = start("ABCDEDCBA", false);
        enter("B");
        leave("A");
        enter("C");
        leave("B");
        enter("D");
        leave("C");
        for (String name : LINE.split("")) {
            assertEquals(w, block(name).getWarrant(), name + " is wanted again, so it is kept");
        }
    }

    /** From A to E, and back as far as D. */
    private void outAndPartWayBack() {
        enter("B");
        enter("C");
        enter("D");
        leave("A");
        leave("B");
        leave("C");
        enter("E");
        leave("D");
        enter("D");
        leave("E");
    }

    private OBlock block(String name) {
        OBlock b = InstanceManager.getDefault(OBlockManager.class).getByUserName(name);
        assertNotNull(b, name);
        return b;
    }

    private void enter(String name) {
        set(name, Sensor.ACTIVE);
    }

    private void leave(String name) {
        set(name, Sensor.INACTIVE);
    }

    private void set(String name, int state) {
        ThreadingUtil.runOnLayout(() -> assertDoesNotThrow(() -> block(name).getSensor().setState(state)));
    }

    private Warrant newWarrant(String route, boolean share) {
        Warrant w = new Warrant("IW" + (warrants.size() + 1), route + warrants.size());
        warrants.add(w);
        List<BlockOrder> orders = new ArrayList<>();
        for (int i = 0; i < route.length(); i++) {
            String entry = i == 0 ? null : portal(route.charAt(i - 1), route.charAt(i));
            String exit = i == route.length() - 1 ? null : portal(route.charAt(i), route.charAt(i + 1));
            BlockOrder order = new BlockOrder(block(route.substring(i, i + 1)), "through", entry, exit);
            order.setIndex(i);
            orders.add(order);
        }
        w.setBlockOrders(orders);
        w.setShareRoute(share);
        w.setTrainName("Train" + route);
        w.getSpeedUtil().setAddress(100 + warrants.size() + "(L)");
        // the long wait keeps the script from getting ahead of the sensors
        w.addThrottleCommand(new ThrottleSetting(0, "Speed", "0.0", route.substring(0, 1)));
        w.addThrottleCommand(new ThrottleSetting(60000, "Speed", "0.4", route.substring(0, 1)));
        for (int i = 1; i < route.length(); i++) {
            w.addThrottleCommand(new ThrottleSetting(60000, "NoOp", "Enter Block", route.substring(i, i + 1)));
        }
        w.addThrottleCommand(new ThrottleSetting(60000, "Speed", "0.0", route.substring(route.length() - 1)));
        return w;
    }

    private static String portal(char one, char two) {
        return one < two ? "" + one + two : "" + two + one;
    }

    private Warrant start(String route, boolean share) {
        Warrant w = newWarrant(route, share);
        enter("A");
        block("A").setValue(w.getTrainName());
        assertNull(w.setRoute(false, null));
        assertNull(w.setRunMode(Warrant.MODE_RUN, null, null, null, false));
        JUnitUtil.waitFor(() -> w.getRunningMessage().contains("Cmd #2"), "script started");
        return w;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);

        OBlockManager blocks = InstanceManager.getDefault(OBlockManager.class);
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        for (int i = 0; i < LINE.length(); i++) {
            String name = LINE.substring(i, i + 1);
            OBlock b = blocks.createNewOBlock("OB" + (i + 1), name);
            assertNotNull(b);
            InstanceManager.sensorManagerInstance().provideSensor("IS" + (i + 1));
            b.setSensor("IS" + (i + 1));
            b.setLength(1000);
            leave(name);
        }
        for (int i = 0; i < LINE.length() - 1; i++) {
            Portal p = portals.createNewPortal(LINE.substring(i, i + 2));
            p.setFromBlock(block(LINE.substring(i, i + 1)), false);
            p.setToBlock(block(LINE.substring(i + 1, i + 2)), false);
        }
        turnout = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        for (int i = 0; i < LINE.length(); i++) {
            OBlock b = block(LINE.substring(i, i + 1));
            ArrayList<BeanSetting> settings = new ArrayList<>();
            if (i == 0) {
                settings.add(new BeanSetting(turnout, "IT1", Turnout.CLOSED));
            }
            b.addPath(new OPath("through", b,
                    i == 0 ? null : portals.getPortal(LINE.substring(i - 1, i + 1)),
                    i == LINE.length() - 1 ? null : portals.getPortal(LINE.substring(i, i + 2)), settings));
        }
    }

    @AfterEach
    public void tearDown() {
        warrants.forEach(w -> w.stopWarrant(true, true));
        warrants.clear();
        turnout = null;
        JUnitUtil.tearDown();
    }

}
