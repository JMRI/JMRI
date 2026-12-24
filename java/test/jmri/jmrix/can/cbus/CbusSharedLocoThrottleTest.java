package jmri.jmrix.can.cbus;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.ThrottleManager;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * A loco a JMRI throttle and another CBUS cab share: the speed the loco was
 * last given is the cab's, not JMRI's, once the cab has set one. Speed limits
 * apply to that, and JMRI's next command is always sent.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class CbusSharedLocoThrottleTest {

    private static final int SESSION = 7;
    /** Longer than it takes to be sure that another cab has set the speed, and to act on it. */
    private static final int SETTLED_MS = 1750;
    private static final DccLocoAddress LOCO = new DccLocoAddress(1234, true);

    private TrafficControllerScaffold tc;
    private CanSystemConnectionMemo memo;
    private CbusThrottleManager tm;
    private ThrottleSpeedLimits limits;

    /** A frame from another cab, or from the command station. */
    private void heard(int... bytes) {
        CanReply r = new CanReply(bytes, 0x12);
        ThreadingUtil.runOnLayout(() -> tm.reply(r));
    }

    /** JMRI has a throttle for the loco. */
    private DccThrottle throttle() {
        List<DccThrottle> found = new ArrayList<>();
        ThreadingUtil.runOnLayout(() -> tm.requestThrottle(LOCO, new jmri.ThrottleListener() {
            @Override
            public void notifyThrottleFound(DccThrottle t) {
                found.add(t);
            }

            @Override
            public void notifyFailedThrottleRequest(jmri.LocoAddress address, String reason) {
                throw new IllegalStateException(reason);
            }

            @Override
            public void notifyDecisionRequired(jmri.LocoAddress address, DecisionType question) {
                throw new IllegalStateException(question.toString());
            }
        }, true));
        heard(CbusConstants.CBUS_PLOC, SESSION, 0xC0 | 1234 / 256, 1234 % 256, 0x80, 0, 0, 0);
        assertEquals(1, found.size(), "a throttle");
        return found.get(0);
    }

    /** The speed and direction bytes JMRI has sent for the session. */
    private List<Integer> speedsSent() {
        List<Integer> sent = new ArrayList<>();
        for (CanMessage m : new ArrayList<>(tc.outbound)) {
            if (m.getElement(0) == CbusConstants.CBUS_DSPD) {
                sent.add(m.getElement(2));
            }
        }
        return sent;
    }

    @Test
    public void testALocoAnotherCabHasStoppedIsNotStartedByALiftedLimit() {
        DccThrottle t = throttle();
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.5f));
        assertEquals(1, speedsSent().size(), "JMRI sets it going");
        heard(CbusConstants.CBUS_DSPD, SESSION, 0x80);
        assertEquals(0.0f, t.getSpeedSetting(), 0.001f, "the other cab stops it");

        limits.setLimit(this, LOCO, 0.4f, "held");
        limits.clearLimit(this, LOCO);
        JUnitUtil.waitFor(SETTLED_MS);
        assertEquals(1, speedsSent().size(), "nothing sent: it stays stopped");
        assertEquals(0.0f, t.getSpeedSetting(), 0.001f);
    }

    @Test
    public void testALocoAnotherCabStopsWhileItIsHeldIsNotStartedByALiftedLimit() {
        DccThrottle t = throttle();
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.5f));
        limits.setLimit(this, LOCO, 0.0f, "held");
        assertEquals(List.of(0x80 | 64, 0x80), speedsSent(), "set going, then held");
        heard(CbusConstants.CBUS_DSPD, SESSION, 0x80); // it is standing already: nothing changes
        limits.clearLimit(this, LOCO);
        JUnitUtil.waitFor(SETTLED_MS);
        assertEquals(2, speedsSent().size(), "nothing sent: the other cab has said stop");
    }

    @Test
    public void testALocoAnotherCabDrivesIsLimitedAndGoesBackToThatCabsSpeed() {
        DccThrottle t = throttle();
        heard(CbusConstants.CBUS_DSPD, SESSION, 0x80 | 51); // 50 of 126, forward
        limits.setLimit(this, LOCO, 0.25f, "held");
        assertEquals(List.of(0x80 | 33), speedsSent(), "slowed to the limit, though JMRI asked for no speed");
        limits.clearLimit(this, LOCO);
        JUnitUtil.waitFor(() -> t.getSpeedSetting() > 0.39f, "taken back up");
        assertEquals(0x80 | 51, speedsSent().get(speedsSent().size() - 1), "to the speed the other cab set");
    }

    @Test
    public void testALocoAnotherCabHasSlowedIsNotSpedUpWhenItTurnsRound() {
        DccThrottle t = throttle();
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.8f));
        limits.setLimit(this, new DccLocoAddress(5, false), 0.1f, "another loco is held");
        heard(CbusConstants.CBUS_DSPD, SESSION, 0x80 | 20); // 19 of 126 forward
        heard(CbusConstants.CBUS_DSPD, SESSION, 20); // the same, in reverse
        JUnitUtil.waitFor(SETTLED_MS);
        assertEquals(1, speedsSent().size(), "nothing sent: it goes at the speed the other cab set");
        assertEquals(19 / 126f, t.getSpeedSetting(), 0.001f);
    }

    @Test
    public void testJmriStopsALocoAnotherCabHasSetGoing() {
        DccThrottle t = throttle();
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.5f));
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.0f));
        heard(CbusConstants.CBUS_DSPD, SESSION, 0x80 | 64);
        assertEquals(0.5f, t.getSpeedSetting(), 0.001f, "the other cab sets it going");
        ThreadingUtil.runOnLayout(() -> t.setSpeedSetting(0.0f));
        assertEquals(List.of(0x80 | 64, 0x80, 0x80), speedsSent(), "stopped, though the last speed JMRI sent was a stop");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        tc = new TrafficControllerScaffold();
        memo = new CanSystemConnectionMemo();
        memo.setTrafficController(tc);
        memo.setProtocol(jmri.jmrix.can.ConfigurationManager.MERGCBUS);
        memo.configureManagers();
        tm = (CbusThrottleManager) memo.<ThrottleManager>get(ThrottleManager.class);
        limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
    }

    @AfterEach
    public void tearDown() {
        memo.dispose();
        tc.terminateThreads();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
