package jmri.implementation;

import java.util.Hashtable;

import jmri.*;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Check that Lock Turnouts when Signal Mast Logic is active keeps out cabs and
 * pushbuttons only: JMRI can still set the turnouts for another route.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DefaultSignalMastLogicTurnoutLockTest {

    private Turnout turnout;
    private VirtualSignalMast source;
    private VirtualSignalMast closedDest;
    private VirtualSignalMast thrownDest;
    private SignalMastLogic sml;

    @Test
    public void testJmriSetsTheOtherRoute() {
        setUpLogic();
        JUnitUtil.waitFor(() -> closedDest.equals(sml.getActiveDestination()), "route by the turnout closed");

        turnout.setCommandedState(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "JMRI's command is carried out");
        JUnitUtil.waitFor(() -> thrownDest.equals(sml.getActiveDestination()), "route by the turnout thrown");

        turnout.setCommandedState(Turnout.CLOSED);
        JUnitUtil.waitFor(() -> closedDest.equals(sml.getActiveDestination()), "and back again");
        assertTrue(turnout.getLockHolders().isEmpty(), "nothing holds it against JMRI");
    }

    @Test
    public void testCabsAndPushbuttonsLockedOutWhileActive() {
        Sensor sensor = InstanceManager.sensorManagerInstance().provideSensor("IS1");
        JUnitUtil.setBeanStateAndWait(sensor, Sensor.INACTIVE);
        for (VirtualSignalMast dest : new VirtualSignalMast[]{closedDest, thrownDest}) {
            sml.addSensor("IS1", Sensor.INACTIVE, dest);
        }
        setUpLogic();
        JUnitUtil.waitFor(() -> locked(Turnout.CABLOCKOUT) && locked(Turnout.PUSHBUTTONLOCKOUT),
                "locked out with the route clear");

        turnout.setCommandedState(Turnout.THROWN);
        JUnitUtil.waitFor(() -> thrownDest.equals(sml.getActiveDestination()), "route by the turnout thrown");
        JUnitUtil.waitFor(() -> locked(Turnout.CABLOCKOUT) && locked(Turnout.PUSHBUTTONLOCKOUT),
                "locked out for the other route");

        JUnitUtil.setBeanStateAndWait(sensor, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> !locked(Turnout.CABLOCKOUT) && !locked(Turnout.PUSHBUTTONLOCKOUT),
                "released once no route is clear");
    }

    private boolean locked(int lockout) {
        return turnout.getLocked(lockout);
    }

    private void setUpLogic() {
        NamedBeanHandle<Turnout> handle = InstanceManager.getDefault(NamedBeanHandleManager.class)
                .getNamedBeanHandle(turnout.getSystemName(), turnout);
        for (VirtualSignalMast dest : new VirtualSignalMast[]{closedDest, thrownDest}) {
            Hashtable<NamedBeanHandle<Turnout>, Integer> turnouts = new Hashtable<>();
            turnouts.put(handle, dest == closedDest ? Turnout.CLOSED : Turnout.THROWN);
            sml.setTurnouts(turnouts, dest);
            sml.allowTurnoutLock(true, dest);
        }
        sml.initialise();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        InstanceManager.getDefault(SignalMastLogicManager.class).setSignalLogicDelay(20);
        // a turnout of a system that can lock out cabs and pushbuttons
        turnout = new AbstractTurnout("IT1") {
            @Override
            protected void forwardCommandChangeToLayout(int s) {
            }

            @Override
            protected void turnoutPushbuttonLockout(boolean locked) {
            }

            @Override
            public boolean canLock(int turnoutLockout) {
                return true;
            }
        };
        InstanceManager.turnoutManagerInstance().register(turnout);
        turnout.setCommandedState(Turnout.CLOSED);
        source = new VirtualSignalMast("IF$vsm:basic:one-searchlight($1)");
        closedDest = new VirtualSignalMast("IF$vsm:basic:one-searchlight($2)");
        thrownDest = new VirtualSignalMast("IF$vsm:basic:one-searchlight($3)");
        sml = InstanceManager.getDefault(SignalMastLogicManager.class).newSignalMastLogic(source);
        sml.setDestinationMast(closedDest);
        sml.setDestinationMast(thrownDest);
    }

    @AfterEach
    public void tearDown() {
        sml.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
