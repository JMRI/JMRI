package jmri.jmrit.logix;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import jmri.BeanSetting;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.ShutDownManager;
import jmri.ShutDownTask;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.Turnout;
import jmri.implementation.VirtualSignalHead;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A small layout for tests of what warrants do: occupancy blocks A, B, C, D
 * and E in a line, each with a sensor, a length and one path. The path in C
 * needs the turnout closed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
class WarrantTestLine {

    static final String BLOCKS = "ABCDE";
    /** The throttle setting of the scripts. */
    static final float SPEED = 0.5f;

    final Turnout turnout;
    private final List<Warrant> warrants = new ArrayList<>();

    /**
     * Set up the layout. The test calls JUnitUtil.setUp() before this, and
     * JUnitUtil.tearDown() after {@link #dispose()}.
     *
     * @param tempDir folder for the profile
     */
    WarrantTestLine(File tempDir) throws IOException {
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);

        turnout = InstanceManager.turnoutManagerInstance().provideTurnout("IT1");
        PortalManager portals = InstanceManager.getDefault(PortalManager.class);
        for (int i = 0; i < BLOCKS.length(); i++) {
            OBlock b = InstanceManager.getDefault(OBlockManager.class)
                    .createNewOBlock("OB" + (i + 1), BLOCKS.substring(i, i + 1));
            assertNotNull(b);
            InstanceManager.sensorManagerInstance().provideSensor("IS" + (i + 1));
            b.setSensor("IS" + (i + 1));
            leave(b.getUserName());
        }
        for (int i = 0; i < BLOCKS.length() - 1; i++) {
            Portal p = portals.createNewPortal(BLOCKS.substring(i, i + 2));
            p.setFromBlock(block(BLOCKS.substring(i, i + 1)), false);
            p.setToBlock(block(BLOCKS.substring(i + 1, i + 2)), false);
        }
        for (int i = 0; i < BLOCKS.length(); i++) {
            OBlock b = block(BLOCKS.substring(i, i + 1));
            ArrayList<BeanSetting> settings = new ArrayList<>();
            if ("C".equals(b.getUserName())) {
                settings.add(new BeanSetting(turnout, "IT1", Turnout.CLOSED));
            }
            b.addPath(new OPath("through", b,
                    i == 0 ? null : portals.getPortal(BLOCKS.substring(i - 1, i + 1)),
                    i == BLOCKS.length() - 1 ? null : portals.getPortal(BLOCKS.substring(i, i + 2)), settings));
            b.setLength(600);
        }
    }

    void dispose() {
        warrants.forEach(w -> w.stopWarrant(true, true));
        warrants.clear();
        // these wait for a warrant to end before they run the next
        JUnitUtil.waitFor(() -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(t -> t.getName().startsWith("CheckForTermination")), "no warrant is about to be run");
        InstanceManager.getDefault(WarrantManager.class).dispose();
        ShutDownManager sdm = InstanceManager.getNullableDefault(ShutDownManager.class);
        if (sdm != null) {
            sdm.getRunnables().stream().filter(r -> r instanceof WarrantShutdownTask)
                    .map(r -> (ShutDownTask) r).collect(Collectors.toList()).forEach(sdm::deregister);
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
    }

    OBlock block(String name) {
        OBlock b = InstanceManager.getDefault(OBlockManager.class).getByUserName(name);
        assertNotNull(b, name);
        return b;
    }

    /** Show a block occupied. */
    final void enter(String name) {
        set(name, Sensor.ACTIVE);
    }

    /** Show a block unoccupied. */
    final void leave(String name) {
        set(name, Sensor.INACTIVE);
    }

    private void set(String name, int state) {
        setSensor(block(name).getSensor(), state);
    }

    static void setSensor(Sensor sensor, int state) {
        ThreadingUtil.runOnLayout(() -> assertDoesNotThrow(() -> sensor.setState(state)));
    }

    /** Put a signal head at the entrance to a block, for trains going from A to E. */
    SignalHead protect(String name, int appearance) {
        SignalHead head = new VirtualSignalHead("IH" + name);
        InstanceManager.getDefault(SignalHeadManager.class).register(head);
        head.setAppearance(appearance);
        String before = BLOCKS.substring(BLOCKS.indexOf(name) - 1, BLOCKS.indexOf(name) + 1);
        assertTrue(InstanceManager.getDefault(PortalManager.class).getPortal(before)
                .setProtectSignal(head, 0, block(name)));
        return head;
    }

    static void show(SignalHead head, int appearance) {
        ThreadingUtil.runOnLayout(() -> head.setAppearance(appearance));
    }

    /**
     * Make a warrant over some blocks next to one another. Its script starts
     * the train at once and stops it in the last block. It allows 2.5 s for
     * each block, which is about right for their length.
     */
    Warrant warrant(String route, String train) {
        Warrant w = new Warrant("IW" + (warrants.size() + 1), "Warrant " + train);
        warrants.add(w);
        InstanceManager.getDefault(WarrantManager.class).register(w);
        List<BlockOrder> orders = new ArrayList<>();
        for (int i = 0; i < route.length(); i++) {
            BlockOrder order = new BlockOrder(block(route.substring(i, i + 1)), "through",
                    i == 0 ? null : portal(route.charAt(i - 1), route.charAt(i)),
                    i == route.length() - 1 ? null : portal(route.charAt(i), route.charAt(i + 1)));
            order.setIndex(i);
            orders.add(order);
        }
        w.setBlockOrders(orders);
        w.setTrainName(train);
        w.getSpeedUtil().setAddress(100 + warrants.size() + "(L)");
        w.getSpeedUtil().setRampThrottleIncrement(0.25f);
        w.getSpeedUtil().setRampTimeIncrement(500);
        command(w, 0, "Speed", "0.0", route.substring(0, 1));
        command(w, 100, "Speed", Float.toString(SPEED), route.substring(0, 1));
        for (int i = 1; i < route.length(); i++) {
            command(w, 2500, "NoOp", "Enter Block", route.substring(i, i + 1));
        }
        String last = route.substring(route.length() - 1);
        command(w, 200, "Speed", "0.0", last);
        return w;
    }

    private static void command(Warrant w, long time, String command, String value, String block) {
        w.addThrottleCommand(new ThrottleSetting(time, command, value, block));
    }

    private static String portal(char one, char two) {
        return one < two ? "" + one + two : "" + two + one;
    }

    /** Run a warrant whose train is in its first block. */
    static void run(Warrant w) {
        w.getBlockAt(0).setValue(w.getTrainName());
        ThreadingUtil.runOnLayout(() -> {
            assertNull(w.setRoute(false, null));
            assertNull(w.setRunMode(Warrant.MODE_RUN, null, null, null, w.getRunBlind()));
        });
    }

    static float speed(Warrant w) {
        return w.getSpeedUtil().getThrottle() == null ? 0 : w.getSpeedUtil().getThrottle().getSpeedSetting();
    }

    static void waitForSpeed(Warrant w, float speed, String what) {
        JUnitUtil.waitFor(() -> Math.abs(speed(w) - speed) < 0.01f,
                () -> what + ": wanted speed " + speed + " but it was " + speed(w));
    }

    static boolean control(Warrant w, int command) {
        return ThreadingUtil.runOnGUIwithReturn(() -> w.controlRunTrain(command));
    }

}
