package jmri.jmrix.can.cbus.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.PowerManager;
import jmri.SpeedStepMode;
import jmri.ThrottleListener;
import jmri.ThrottleManager;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.jmrix.can.CanListener;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter;
import jmri.jmrix.can.cbus.CbusCabSpeedLimiter.Mode;
import jmri.jmrix.can.cbus.CbusConstants;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests of {@link CbusCabSpeedLimiter}, with a simulated cab and a simulated
 * command station that lets cabs share and steal.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(180)
public class CbusCabSpeedLimiterTest {

    private static final DccLocoAddress LOCO = SimulationTestUtil.address(3);
    private static final int FORWARD = 0x80;

    private CanSystemConnectionMemo memo;
    private CbusDummyCS cs;
    private ThrottleSpeedLimits limits;
    private final List<CbusSimulatedCab> cabs = new ArrayList<>();
    /** How long the command station takes to answer from when it has said that the loco is taken; 0 for no change. */
    private volatile int delayOnceTaken = 0;
    /** What JMRI has sent. */
    private final List<int[]> sent = new CopyOnWriteArrayList<>();
    private volatile long sentNanos;
    private final CanListener recorder = new CanListener() {
        @Override
        public void message(CanMessage m) {
            int[] bytes = new int[m.getNumDataElements()];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = m.getElement(i);
            }
            sent.add(bytes);
            sentNanos = System.nanoTime();
        }

        @Override
        public void reply(CanReply r) {
            // told before the limiter, which asks to share or steal once it is told that the loco is taken
            if (r.getElement(0) == CbusConstants.CBUS_ERR && delayOnceTaken > 0) {
                cs.setDelay(delayOnceTaken);
            }
        }
    };

    private void choose(Mode mode) {
        ThreadingUtil.runOnLayout(() -> CbusCabSpeedLimiter.setMode(memo, mode));
    }

    private CbusSimulatedCab cab() {
        CbusSimulatedCab c = ThreadingUtil.runOnGUIwithReturn(() -> new CbusSimulatedCab(memo));
        cabs.add(c);
        return c;
    }

    private CbusSimulatedCab cabWithSession() {
        CbusSimulatedCab cab = cab();
        ThreadingUtil.runOnLayout(() -> cab.acquire(LOCO));
        JUnitUtil.waitFor(() -> cab.getSession() >= 0, "the cab's session");
        return cab;
    }

    private void drive(CbusSimulatedCab cab, int speedDirection) {
        ThreadingUtil.runOnLayout(() -> cab.setSpeedDirection(speedDirection));
    }

    /**
     * Drive a loco that JMRI has at its limit faster than that, and wait until
     * JMRI has dealt with it: its speed doesn't show that, being the limit already.
     */
    private void driveAboveLimit(CbusSimulatedCab cab, int speedDirection) {
        long before = count(CbusConstants.CBUS_DSPD);
        drive(cab, speedDirection);
        JUnitUtil.waitFor(() -> count(CbusConstants.CBUS_DSPD) > before, "the limit sent again");
    }

    private void limit(float speed) {
        ThreadingUtil.runOnLayout(() -> limits.setLimit(this, LOCO, speed, "a test"));
    }

    private void lift() {
        ThreadingUtil.runOnLayout(() -> limits.clearLimit(this, LOCO));
    }

    private CbusDummyCSSession session() {
        List<CbusDummyCSSession> all = ThreadingUtil.runOnGUIwithReturn(cs::getSessions);
        return all.isEmpty() ? null : all.get(0);
    }

    private int speed() {
        CbusDummyCSSession s = session();
        return s == null ? -1 : s.getSpeedDirection();
    }

    private void waitForSpeed(int speedDirection, String why) {
        JUnitUtil.waitFor(() -> speed() == speedDirection, () -> why + ": " + speed());
    }

    private long count(int opc) {
        return sent.stream().filter(b -> b[0] == opc).count();
    }

    private void waitForLetGo() {
        JUnitUtil.waitFor(() -> count(CbusConstants.CBUS_KLOC) == 1, "JMRI has let the loco go");
    }

    /** Nothing made, nothing sent, unless chosen. */
    @Test
    public void testOff() {
        assertNull(memo.getFromMap(CbusCabSpeedLimiter.class));
        CbusSimulatedCab cab = cabWithSession();
        limit(0.25f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "as the cab asks");
        JUnitUtil.waitFor(300);
        assertEquals(FORWARD | 100, speed());
        assertTrue(sent.isEmpty(), "JMRI sent nothing");
    }

    @Test
    public void testShareSlowedAndTakenBackUp() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 50);
        waitForSpeed(FORWARD | 50, "within its limit");
        JUnitUtil.waitFor(300);
        assertTrue(sent.isEmpty(), "JMRI keeps out of it");

        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit, 63 of 126 steps");
        assertFalse(cab.isLost(), "the cab keeps the loco");
        assertEquals(1, session().getShares());
        driveAboveLimit(cab, FORWARD | 110);
        waitForSpeed(FORWARD | 64, "kept to it again");

        sent.clear();
        lift();
        waitForSpeed(FORWARD | 110, "back up to what the cab asks for");
        waitForLetGo();
        int last = 64;
        for (int[] frame : sent) {
            if (frame[0] == CbusConstants.CBUS_DSPD) {
                int step = (frame[2] & 0x7f) - last;
                assertTrue(step > 0 && step <= 4, "up in steps of a 40th of full speed, not in a jump: " + step);
                last = frame[2] & 0x7f;
            }
        }
        assertEquals(0, session().getShares(), "the cab's alone again");
        assertEquals(0, count(CbusConstants.CBUS_DFUN), "no function commands");
        drive(cab, FORWARD | 20);
        waitForSpeed(FORWARD | 20, "the cab drives it");
    }

    /** A loco its limit has stopped isn't started when that is lifted: its driver starts it. */
    @Test
    public void testNotStartedFromAStand() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 80);
        waitForSpeed(FORWARD | 80, "running"); // a new session is at a stand too
        limit(0.0f);
        waitForSpeed(FORWARD, "stopped");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(600);
        assertEquals(FORWARD, speed(), "it stands");
        drive(cab, FORWARD | 81);
        waitForSpeed(FORWARD | 81, "its driver starts it");
    }

    /** Its driver slows it, or stops it, while it is limited: it isn't taken back up past that. */
    @Test
    public void testDriverSlowsIt() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        drive(cab, FORWARD | 30);
        waitForSpeed(FORWARD | 30, "slower");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(600);
        assertEquals(FORWARD | 30, speed(), "no faster than its driver asks");
    }

    @Test
    public void testOnlyTheWayThatIsLimited() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        ThreadingUtil.runOnLayout(() -> limits.setLimit(this, LOCO, 0.0f, "a test", true));
        drive(cab, 100); // reverse
        waitForSpeed(100, "free to go the other way");
        JUnitUtil.waitFor(300);
        assertEquals(100, speed());
        assertTrue(sent.isEmpty(), "JMRI keeps out of it");
        ThreadingUtil.runOnLayout(() -> limits.setLimit("another", LOCO, 0.25f, "a test", false));
        waitForSpeed(32, "limited that way too now, though its lowest limit is the same");
        ThreadingUtil.runOnLayout(() -> limits.clearLimit("another", LOCO));
    }

    @Test
    public void testSpeedStepsOfTheSession() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        ThreadingUtil.runOnLayout(() -> cab.setSpeedStepMode(SpeedStepMode.NMRA_DCC_28));
        limit(0.5f);
        drive(cab, FORWARD | 31);
        waitForSpeed(FORWARD | 17, "14 of 28 steps, coded from 4");
    }

    @Test
    public void testSteal() {
        choose(Mode.STEAL);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        assertTrue(cab.isLost(), "the cab has lost it");
        limit(0.25f);
        waitForSpeed(FORWARD | 32, "slower as the limit falls");
        limit(0.75f);
        JUnitUtil.waitFor(600);
        assertEquals(FORWARD | 32, speed(), "never faster");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(() -> session() == null, "stopped, and its session ended");
        ThreadingUtil.runOnLayout(() -> cab.acquire(LOCO));
        JUnitUtil.waitFor(() -> cab.getSession() >= 0, "its driver takes it back");
    }

    /** A cab steals it back: JMRI keeps out until the limit is lifted. */
    @Test
    public void testStolenBack() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        CbusSimulatedCab other = cab();
        ThreadingUtil.runOnLayout(() -> other.acquireTaken(LOCO, true));
        JUnitUtil.waitFor(() -> other.getSession() >= 0, "stolen");
        JUnitAppender.assertWarnMessageStartsWith("Cab speed limits: Loco 3(S) has been stolen back by a cab");
        drive(other, FORWARD | 90);
        JUnitUtil.waitFor(300);
        assertEquals(FORWARD | 90, speed(), "JMRI keeps out");
        lift();
        limit(0.25f);
        waitForSpeed(FORWARD | 32, "kept to the next limit");
    }

    /** Its cab lets it go as it runs: JMRI slows it as the limit falls, and leaves it running. */
    @Test
    public void testLeftRunning() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        ThreadingUtil.runOnLayout(cab::release);
        JUnitUtil.waitFor(() -> session().getIsDispatched(), "left running");
        limit(0.5f);
        waitForSpeed(FORWARD | 64, "taken, and slowed");
        assertEquals(0, count(CbusConstants.CBUS_GLOC), "nobody to share it with");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(300);
        assertEquals(FORWARD | 64, speed(), "it runs on, no faster");
    }

    @Test
    public void testEmergencyStop() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        lift();
        ThreadingUtil.runOnLayout(() -> cs.setEstop(true));
        JUnitUtil.waitFor(1000);
        assertEquals(1, speed() & 0x7f, "not started again");
    }

    /** The limit is lifted while track power is off: it isn't faster when power is back. */
    @Test
    public void testPowerOff() throws jmri.JmriException {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        power(PowerManager.OFF);
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(600);
        assertEquals(FORWARD | 64, speed(), "no faster with power off");
        power(PowerManager.ON);
        JUnitUtil.waitFor(600);
        assertEquals(FORWARD | 64, speed(), "nor with power back");
        drive(cab, FORWARD | 101);
        waitForSpeed(FORWARD | 101, "its driver has it");
    }

    private CbusSimulatedCab heldShared() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        JUnitUtil.waitFor(300);
        return cab;
    }

    /**
     * Frames cross: a cab's reach the command station while JMRI is busy, which
     * deals with them later, and sends a limit after the last of them.
     */
    private void commandsWhileJmriIsBusy(int busyMs, int[]... frames) {
        CbusDummyCSSession station = session();
        CbusCabSpeedLimiter limiter = memo.getFromMap(CbusCabSpeedLimiter.class);
        ThreadingUtil.runOnLayout(() -> {
            Thread bus = ThreadingUtil.newThread(() -> {
                for (int[] frame : frames) {
                    CanReply r = new CanReply(frame, 5);
                    r.setReceivedTime(System.nanoTime());
                    if (frame[0] == CbusConstants.CBUS_DSPD) {
                        station.setSpd(frame[2]);
                    } else {
                        station.emergencyStop();
                    }
                    limiter.reply(r);
                }
            }, "the bus");
            bus.start();
            try {
                bus.join();
                Thread.sleep(busyMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        JUnitUtil.waitFor(800);
    }

    /** The driver turns the speed up, then stops the loco, as JMRI is about to send the limit. */
    @Test
    public void testStopThatCrossesTheLimit() {
        heldShared();
        int n = session().getSessionNumber();
        for (int busy : new int[]{0, 50, 300}) {
            commandsWhileJmriIsBusy(busy, new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 110},
                    new int[]{CbusConstants.CBUS_DSPD, n, FORWARD});
            assertEquals(FORWARD, speed(), "its driver stopped it last, busy " + busy + " ms");
        }
        commandsWhileJmriIsBusy(50, new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 110},
                new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 1});
        assertEquals(FORWARD | 1, speed(), "an emergency stop");
        commandsWhileJmriIsBusy(50, new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 110},
                new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 30});
        assertEquals(FORWARD | 30, speed(), "slower");
        commandsWhileJmriIsBusy(50, new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 110},
                new int[]{CbusConstants.CBUS_DSPD, n, 20});
        assertEquals(20, speed(), "the other way");
        commandsWhileJmriIsBusy(50, new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 110},
                new int[]{CbusConstants.CBUS_ESTOP});
        assertEquals(1, speed() & 0x7f, "an emergency stop of every loco");
    }

    /** Something else in JMRI sends a lower speed on the session: that is the last asked for. */
    @Test
    public void testSlowedByJmri() {
        heldShared();
        int n = session().getSessionNumber();
        ThreadingUtil.runOnLayout(() -> memo.getTrafficController().sendCanMessage(
                new CanMessage(new int[]{CbusConstants.CBUS_DSPD, n, FORWARD | 20}, 1), null));
        waitForSpeed(FORWARD | 20, "slowed");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(800);
        assertEquals(FORWARD | 20, speed(), "no faster than last asked for");
    }

    /** One of JMRI's throttles takes a share while JMRI holds the loco here. */
    @Test
    public void testThrottleOpenedMeanwhile() {
        CbusSimulatedCab cab = heldShared();
        ThrottleManager manager = memo.get(ThrottleManager.class);
        DccThrottle[] found = new DccThrottle[1];
        ThrottleListener user = new ThrottleListener() {
            @Override
            public void notifyThrottleFound(DccThrottle t) {
                found[0] = t;
            }

            @Override
            public void notifyFailedThrottleRequest(LocoAddress a, String reason) {
                throw new IllegalStateException(reason);
            }

            @Override
            public void notifyDecisionRequired(LocoAddress a, DecisionType question) {
                manager.responseThrottleDecision(a, this, DecisionType.SHARE);
            }
        };
        ThreadingUtil.runOnLayout(() -> manager.requestThrottle(LOCO, user, true));
        JUnitUtil.waitFor(() -> found[0] != null, "the throttle");
        assertEquals(2, session().getShares(), "the cab, the throttle, and JMRI's own");
        drive(cab, FORWARD | 110);
        JUnitUtil.waitFor(300);
        waitForSpeed(FORWARD | 64, "still kept to its limit");
        lift();
        JUnitUtil.waitFor(300);
        assertEquals(0, count(CbusConstants.CBUS_KLOC), "nothing let go that would take the throttle's");
        assertEquals(1, manager.getThrottleUsageCount(LOCO), "the throttle is there");
        ThreadingUtil.runOnLayout(() -> manager.releaseThrottle(found[0], user));
        JUnitUtil.waitFor(() -> session().getShares() == 0, "both of JMRI's let go");
        assertFalse(session().getIsDispatched(), "the cab has it");
    }

    /** The command station steals the loco for JMRI, but tells it too late: it is taken up after all. */
    @Test
    public void testLateAnswer() {
        choose(Mode.STEAL);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        delayOnceTaken = 9000; // JMRI waits for 5 seconds
        limit(0.5f);
        JUnitUtil.waitFor(() -> count(CbusConstants.CBUS_GLOC) == 1, "asked to steal it");
        JUnitUtil.waitFor(() -> JUnitAppender.checkForMessageStartingWith("Cab speed limits: Loco 3(S) on ") != null,
                "given up waiting");
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            jmri.util.swing.JemmyUtil.pressDialogButton("Cab not kept to a speed limit", "OK");
        }
        delayOnceTaken = 0;
        cs.setDelay(20);
        JUnitUtil.waitFor(cab::isLost, "stolen");
        waitForSpeed(FORWARD | 64, "kept to its limit");
        lift();
        JUnitUtil.waitFor(() -> session() == null, "stopped, and let go");
    }

    /** Switched off while JMRI waits for the loco it steals: it is stopped, and let go. */
    @Test
    public void testOffWhileAsking() {
        choose(Mode.STEAL);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        cs.setDelay(400);
        limit(0.5f);
        JUnitUtil.waitFor(() -> count(CbusConstants.CBUS_GLOC) == 1, "asked to steal it");
        choose(Mode.OFF);
        JUnitUtil.waitFor(cab::isLost, "stolen");
        JUnitUtil.waitFor(() -> session() == null, "stopped, and let go");
    }

    /** The command station restarts while JMRI shares a loco. The session its cab gets then isn't JMRI's. */
    @Test
    public void testCommandStationRestarted() {
        heldShared();
        ThreadingUtil.runOnLayout(cs::resetCS);
        JUnitUtil.waitFor(() -> session() == null, "restarted");
        CbusSimulatedCab again = cabWithSession();
        drive(again, FORWARD | 40);
        waitForSpeed(FORWARD | 40, "within its limit");
        lift();
        JUnitUtil.waitFor(500);
        assertEquals(0, count(CbusConstants.CBUS_KLOC), "JMRI has none to let go");
        limit(0.25f);
        waitForSpeed(FORWARD | 32, "kept to its limit again");
        assertEquals(1, session().getShares());
    }

    /** Chosen while a cab drives, that then only says that it is there. */
    @Test
    public void testOnlyKeepAlivesHeard() {
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "off");
        choose(Mode.SHARE);
        ThreadingUtil.runOnLayout(cab::keepAlive);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(300);
        assertTrue((speed() & 0x7f) >= 64, "not stopped, as it has a driver: " + speed());
        assertFalse(session().getIsDispatched(), "and is that driver's");
    }

    /**
     * Another cab shares the loco just before JMRI asks to, and has the last
     * place: the answer to that cab isn't taken for JMRI's.
     */
    @Test
    public void testAnswerForAnotherCab() {
        CbusSimulatedCab first = cabWithSession();
        for (int i = 0; i < 2; i++) {
            CbusSimulatedCab more = cab();
            ThreadingUtil.runOnLayout(() -> more.acquireTaken(LOCO, false));
            JUnitUtil.waitFor(() -> more.getSession() >= 0, "shared");
        }
        choose(Mode.SHARE);
        drive(first, FORWARD | 100); // known from now on
        waitForSpeed(FORWARD | 100, "running");
        JUnitUtil.waitFor(300);
        cs.setDelay(300);
        CbusSimulatedCab last = cab();
        ThreadingUtil.runOnLayout(() -> {
            last.acquireTaken(LOCO, false);
            limits.setLimit(this, LOCO, 0.5f, "a test");
        });
        String refused = "Cab speed limits: Loco 3(S) on ";
        JUnitUtil.waitFor(() -> JUnitAppender.checkForMessageStartingWith(refused) != null, "refused");
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            jmri.util.swing.JemmyUtil.pressDialogButton("Cab not kept to a speed limit", "OK");
        }
        assertTrue(last.getSession() >= 0, "the other cab has it");
        lift();
        JUnitUtil.waitFor(500);
        assertEquals(0, count(CbusConstants.CBUS_KLOC), "JMRI has none to let go");
        assertEquals(3, session().getShares(), "all four cabs have it");
    }

    /** Something else asks for a report of the session as JMRI asks for the loco: that isn't JMRI's answer. */
    @Test
    public void testReportWhileAsking() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        int n = cab.getSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        JUnitUtil.waitFor(300);
        cs.setDelay(300);
        ThreadingUtil.runOnLayout(() -> {
            memo.getTrafficController().sendCanMessage(new CanMessage(new int[]{CbusConstants.CBUS_QLOC, n}, 1), null);
            limits.setLimit(this, LOCO, 0.5f, "a test");
        });
        waitForSpeed(FORWARD | 64, "kept to its limit");
        assertEquals(1, session().getShares(), "JMRI has a share");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(700);
        assertEquals(0, session().getShares());
        assertFalse(session().getIsDispatched(), "the cab still has its own");
    }

    /** A report that wasn't seen to be asked for comes first: put right by the command station's real answer. */
    @Test
    public void testReportNobodyAskedFor() {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        JUnitUtil.waitFor(300);
        cs.setDelay(300);
        limit(0.5f);
        CbusCabSpeedLimiter limiter = memo.getFromMap(CbusCabSpeedLimiter.class);
        limiter.reply(new CanReply(new int[]{CbusConstants.CBUS_PLOC, cab.getSession(), 0, 3, FORWARD | 100, 0, 0, 0}, 5));
        JUnitUtil.waitFor(() -> session().getShares() == 1, "JMRI has asked to share it");
        waitForSpeed(FORWARD | 64, "kept to its limit");
        lift();
        waitForLetGo();
        JUnitUtil.waitFor(700);
        assertFalse(session().getIsDispatched(), "the cab still has its own");
    }

    /** The driver turns the knob within the limit: JMRI doesn't send each of its speeds again. */
    @Test
    public void testKnobTurned() {
        CbusSimulatedCab cab = heldShared();
        sent.clear();
        for (int i = 0; i < 30; i++) {
            drive(cab, FORWARD | (25 + i));
            JUnitUtil.waitFor(100);
        }
        JUnitUtil.waitFor(1600);
        long repeats = count(CbusConstants.CBUS_DSPD);
        assertTrue(repeats <= 6, "only those that may have crossed a limit, and the last: " + repeats);
        assertEquals(FORWARD | 54, speed(), "as the driver has it");
    }

    /**
     * A cab's last speed waits to be sent again: its first came soon after a
     * limit and was sent again at once, and this one soon after that.
     */
    private CbusSimulatedCab waitingToRepeat() {
        CbusSimulatedCab cab = heldShared();
        armRepeat(cab, 41);
        return cab;
    }

    /**
     * The first speed is received as JMRI sends a limit; the second more than
     * 250 ms after the limit, and less than that after JMRI has sent the first
     * again. The times are given, so a slow computer makes no difference.
     */
    private void armRepeat(CbusSimulatedCab cab, int speed) {
        driveAboveLimit(cab, FORWARD | 110);
        waitForSpeed(FORWARD | 64, "a limit just sent");
        long limitNanos = sentNanos;
        JUnitUtil.waitFor(120);
        sent.clear();
        receivedFromCab(cab, FORWARD | 40, limitNanos);
        assertEquals(1, sent.size(), "sent again at once");
        long repeatNanos = sentNanos;
        sent.clear();
        receivedFromCab(cab, FORWARD | speed, repeatNanos + 200_000_000L);
        assertTrue(sent.isEmpty(), "not at once");
    }

    /** A speed the cab sends, that the command station has at once. */
    private void receivedFromCab(CbusSimulatedCab cab, int speedDirection, long nanos) {
        CanReply r = new CanReply(new int[]{CbusConstants.CBUS_DSPD, cab.getSession(), speedDirection},
                memo.getTrafficController().getCanid());
        r.setReceivedTime(nanos);
        CbusCabSpeedLimiter limiter = memo.getFromMap(CbusCabSpeedLimiter.class);
        ThreadingUtil.runOnLayout(() -> {
            cs.getSessions().get(0).setSpd(speedDirection);
            limiter.reply(r);
        });
    }

    /** It is sent again once the cab has been quiet for a second. */
    @Test
    public void testLastSpeedSentAgain() {
        waitingToRepeat();
        JUnitUtil.waitFor(() -> sent.size() == 1, "sent again");
        assertEquals(FORWARD | 41, sent.get(0)[2]);
        JUnitUtil.waitFor(1500);
        assertEquals(1, sent.size(), "once");
    }

    /** Not if one of JMRI's throttles has stopped the loco since. */
    @Test
    public void testStoppedByJmriMeanwhile() {
        CbusSimulatedCab cab = waitingToRepeat();
        ThreadingUtil.runOnLayout(() -> memo.getTrafficController().sendCanMessage(
                new CanMessage(new int[]{CbusConstants.CBUS_DSPD, cab.getSession(), FORWARD}, 1), null));
        waitForSpeed(FORWARD, "stopped");
        JUnitUtil.waitFor(2000);
        assertEquals(FORWARD, speed(), "not started again");
        assertEquals(1, sent.size(), "nothing more sent");
    }

    /** Nor once the cab has let the loco go, or it has been stopped with every other. */
    @Test
    public void testSpeedNotSentAgainAfterRelease() {
        CbusSimulatedCab cab = waitingToRepeat();
        lift();
        ThreadingUtil.runOnLayout(cab::release);
        JUnitUtil.waitFor(2000);
        assertEquals(0, count(CbusConstants.CBUS_DSPD), "no session to send it on");
    }

    @Test
    public void testSpeedNotSentAgainAfterEmergencyStop() {
        waitingToRepeat();
        ThreadingUtil.runOnLayout(() -> cs.setEstop(true));
        JUnitUtil.waitFor(2000);
        assertEquals(1, speed() & 0x7f, "it stays stopped");
    }

    /** JMRI quits as it asks to steal a loco. */
    @Test
    public void testShutDownWhileAsking() {
        choose(Mode.STEAL);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 100, "running");
        cs.setDelay(400);
        limit(0.5f);
        JUnitUtil.waitFor(() -> count(CbusConstants.CBUS_GLOC) == 1, "asked to steal it");
        shutDown();
        JUnitUtil.waitFor(() -> session() == null, "stopped, and let go");
        assertTrue(cab.isLost());
    }

    private static void shutDown() {
        for (Runnable task : InstanceManager.getDefault(jmri.ShutDownManager.class).getRunnables()) {
            if (task instanceof jmri.ShutDownTask) {
                ((jmri.ShutDownTask) task).runEarly();
            }
        }
    }

    /** JMRI quits while it has a stolen loco. */
    @Test
    public void testShutDown() {
        choose(Mode.STEAL);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        shutDown();
        JUnitUtil.waitFor(() -> session() == null, "stopped, and let go");
        assertTrue(cab.isLost());
    }

    /** Power goes off while it is taken back up, and while a limit is in force. */
    @Test
    public void testPowerOffOnTheWayUp() throws jmri.JmriException {
        choose(Mode.SHARE);
        CbusSimulatedCab cab = cabWithSession();
        limit(0.25f);
        drive(cab, FORWARD | 120);
        waitForSpeed(FORWARD | 32, "kept to its limit");
        power(PowerManager.OFF);
        limit(0.125f);
        waitForSpeed(FORWARD | 16, "a lower limit is sent with power off too");
        power(PowerManager.ON);
        driveAboveLimit(cab, FORWARD | 121);
        waitForSpeed(FORWARD | 16, "kept to it");
        lift();
        JUnitUtil.waitFor(() -> (speed() & 0x7f) > 30, "on its way up");
        power(PowerManager.OFF);
        waitForLetGo();
        int then = speed();
        assertTrue((then & 0x7f) < 121, "not all the way");
        JUnitUtil.waitFor(600);
        assertEquals(then, speed(), "no faster");
        power(PowerManager.ON);
    }

    private void power(int state) throws jmri.JmriException {
        PowerManager pm = memo.get(PowerManager.class);
        ThreadingUtil.runOnLayoutWithJmriException(() -> pm.setPower(state));
        JUnitUtil.waitFor(() -> pm.getPower() == state, "power set");
    }

    @Test
    public void testRefused() {
        choose(Mode.SHARE);
        cs.setStealShareAllowed(true, false);
        refused("the command station does not let cabs share a loco.");
    }

    /** A command station as CANCMD v3 is, which doesn't know the request. */
    @Test
    public void testNoAnswer() {
        cs.setDummyType(1);
        choose(Mode.STEAL);
        refused("the command station did not answer. It may not let cabs share or steal a loco.");
    }

    private void refused(String why) {
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        String text = "Loco 3(S) on " + memo.getUserName() + " is not kept to its speed limit: " + why;
        JUnitUtil.waitFor(() -> JUnitAppender.checkForMessageStartingWith("Cab speed limits: " + text) != null, text);
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            jmri.util.swing.JemmyUtil.pressDialogButton("Cab not kept to a speed limit", "OK");
        }
        long before = sent.size();
        drive(cab, FORWARD | 110);
        JUnitUtil.waitFor(500);
        assertEquals(FORWARD | 110, speed(), "as the cab asks");
        assertEquals(before, sent.size(), "nothing more tried");
    }

    /** JMRI has a throttle on the loco as well: it takes no other session. */
    @Test
    public void testSharedWithAThrottle() {
        choose(Mode.SHARE);
        DccThrottle throttle = CbusSimulationTestUtil.throttle(memo, LOCO);
        limit(0.5f);
        CbusSimulatedCab cab = cab();
        ThreadingUtil.runOnLayout(() -> cab.acquireTaken(LOCO, false));
        JUnitUtil.waitFor(() -> cab.getSession() >= 0, "shared");
        long requests = count(CbusConstants.CBUS_RLOC);
        drive(cab, FORWARD | 100);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        JUnitUtil.waitFor(1500);
        assertEquals(FORWARD | 64, speed(), "still");
        assertEquals(requests, count(CbusConstants.CBUS_RLOC), "no session asked for");
        lift();
        waitForSpeed(FORWARD | 100, "taken back up by the throttle");
        assertEquals(0, count(CbusConstants.CBUS_KLOC), "nothing let go");
        ThreadingUtil.runOnLayout(() -> throttle.setSpeedSetting(0f));
    }

    /** Chosen while a cab drives: JMRI asks which loco it has. */
    @Test
    public void testChosenWhileACabDrives() {
        CbusSimulatedCab cab = cabWithSession();
        limit(0.5f);
        drive(cab, FORWARD | 100);
        choose(Mode.SHARE);
        drive(cab, FORWARD | 101);
        waitForSpeed(FORWARD | 64, "kept to its limit");
        assertNotNull(memo.getFromMap(CbusCabSpeedLimiter.class));
        choose(Mode.OFF);
        assertNull(memo.getFromMap(CbusCabSpeedLimiter.class));
        waitForLetGo();
        drive(cab, FORWARD | 100);
        JUnitUtil.waitFor(300);
        assertEquals(FORWARD | 100, speed(), "as the cab asks");
    }

    /** A simulated train, driven by the cab, is stopped short of the end of its Block. */
    @Test
    public void testTrainStops() {
        choose(Mode.SHARE);
        Block[] b = SimulationTestUtil.line(1000, "A", "B");
        VirtualTrain t = SimulationTestUtil.train("T", 3, 100, 200);
        SimulationTestUtil.place(t, b[0], null, 250);
        CbusSimulatedCab cab = cabWithSession();
        drive(cab, FORWARD | 100);
        SimulationTestUtil.waitForTruth(x -> x.getTrains().get(0).getFrontPositionMm() > 400, "running");
        limit(0.0f);
        SimulationTestUtil.waitForTruth(x -> x.getTrains().get(0).getSpeedMmPerSecond() == 0, "stopped");
        drive(cab, FORWARD | 110);
        drive(cab, FORWARD | 120);
        JUnitUtil.waitFor(1000);
        assertEquals(b[0], SimulationTestUtil.truth(t).getFrontBlock(), "kept out of B, though its driver tries");
        assertTrue(SimulationTestUtil.truth(t).getFrontPositionMm() < 900,
                "at " + SimulationTestUtil.truth(t).getFrontPositionMm());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        SimulationTestUtil.setUpSimulatedProfile();
        memo = CbusSimulationTestUtil.addCanSimulation("M");
        cs = memo.get(CbusSimulator.class).getCS(0);
        cs.setDummyType(CbusDummyCS.SHARE_STEAL);
        cs.setDelay(20);
        limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        memo.getTrafficController().addCanListener(recorder);
    }

    @AfterEach
    public void tearDown() {
        memo.getTrafficController().removeCanListener(recorder);
        SimulationTestUtil.removeTrains();
        ThreadingUtil.runOnLayout(() -> {
            CbusCabSpeedLimiter.setMode(memo, Mode.OFF);
            cabs.forEach(CbusSimulatedCab::dispose);
        });
        CbusSimulationTestUtil.dispose(memo);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
