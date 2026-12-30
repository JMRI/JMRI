package jmri.jmrix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.SpeedStepMode;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Speed limits on a locomotive that a JMRI throttle shares with another cab,
 * whose commands the layout reports. A limit applies to the speed the
 * locomotive was last asked for, whichever of them asked, and when it is
 * lifted the locomotive goes back to that speed. A stop, by either, stays a
 * stop. The layout's reports of JMRI's own commands change nothing, though
 * they may come late and rounded to a speed step.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AbstractThrottleSharedLocoTest {

    /** A throttle that notes the speeds it sends. */
    private static final class SharedThrottle extends DebugThrottle {

        private final List<Float> sent = new CopyOnWriteArrayList<>();
        /** False for a system whose throttle takes a new speed only when the layout reports it. */
        private boolean setsAtOnce = true;
        /** The layout reports each speed sent after this time; less than 0 if it doesn't. */
        private int reportsAfterMs = -1;

        SharedThrottle(DccLocoAddress address, float speed) {
            super(address, InstanceManager.getDefault(InternalSystemConnectionMemo.class));
            synchronized (this) {
                speedSetting = speed; // as a throttle takes it from the command station
            }
        }

        @Override
        protected synchronized void sendSpeedSetting(float speed, boolean allowDuplicates,
                boolean allowDuplicatesOnStop) {
            sent.add(speed);
            if (setsAtOnce) {
                super.sendSpeedSetting(speed, allowDuplicates, allowDuplicatesOnStop);
            }
            if (reportsAfterMs >= 0) {
                ThreadingUtil.runOnLayoutDelayed(() -> reportRounded(speed), reportsAfterMs);
            }
        }

        /** The layout reports the locomotive's speed. */
        void report(float speed) {
            speedSettingChanged(speed);
        }

        /** The layout reports the speed as it reached the locomotive: rounded to a speed step. */
        void reportRounded(float speed) {
            report(SpeedStepMode.NMRA_DCC_128.quantise(speed));
        }
    }

    private static final DccLocoAddress LOCO = new DccLocoAddress(3, false);
    /** Longer than it takes to be sure that another cab has set the speed, and to act on it. */
    private static final int SETTLED_MS = 1750;

    private SharedThrottle throttle;
    private ThrottleSpeedLimits limits;

    private void limit(float speed) {
        limits.setLimit(this, LOCO, speed, "held");
    }

    private void limitAndLift(float speed) {
        limit(speed);
        limits.clearLimit(this, LOCO);
    }

    private void assertNothingSent(String why) {
        JUnitUtil.waitFor(SETTLED_MS);
        assertEquals(List.of(), throttle.sent, why);
    }

    private void assertNeverSentAbove(float speed, String why) {
        JUnitUtil.waitFor(SETTLED_MS);
        assertTrue(throttle.sent.stream().allMatch(s -> s <= speed), why + ": " + throttle.sent);
    }

    private void waitForSpeed(float speed, String why) {
        JUnitUtil.waitFor(() -> Math.abs(throttle.getSpeedSetting() - speed) < 0.005f, why);
    }

    // what another cab does

    @Test
    public void testStoppedByAnotherCabStaysStopped() {
        throttle.setSpeedSetting(0.5f);
        throttle.report(0.0f);
        throttle.sent.clear();
        limitAndLift(0.4f);
        assertNothingSent("the other cab has stopped it");
        limitAndLift(0.4f);
        assertNothingSent("nor later on");
    }

    @Test
    public void testStoppedAtOnceByAnotherCabStaysStopped() {
        throttle.setSpeedSetting(0.5f);
        throttle.report(-1.0f);
        throttle.sent.clear();
        limitAndLift(0.4f);
        assertNothingSent("the other cab has made an emergency stop");
    }

    @Test
    public void testSlowedByAnotherCabStaysSlow() {
        throttle.setSpeedSetting(0.8f);
        throttle.report(0.2f);
        throttle.sent.clear();
        limitAndLift(0.4f);
        assertNothingSent("it is under the limit, at the speed the other cab set");
        assertEquals(0.2f, throttle.getSpeedSetting(), 0.0001f);
    }

    @Test
    public void testSlowedByAnotherCabAsALimitFalls() {
        throttle.report(0.6f);
        limit(0.5f);
        limit(0.45f);
        assertEquals(List.of(0.5f, 0.45f), throttle.sent, "limited, as the other cab drives it faster");
        throttle.report(0.2f);
        throttle.sent.clear();
        limitAndLift(0.4f);
        assertNothingSent("the other cab has slowed it");
    }

    @Test
    public void testTurnedRoundByAnotherCabKeepsItsSpeed() {
        throttle.setSpeedSetting(0.8f);
        limits.setLimit(this, new DccLocoAddress(4, false), 0.1f, "another locomotive");
        throttle.report(0.2f);
        throttle.sent.clear();
        throttle.setIsForward(!throttle.getIsForward()); // the throttle takes the direction reported
        assertNothingSent("only its direction has changed");
    }

    @Test
    public void testTurnedRoundAndStoppedByAnotherCabStaysStopped() {
        throttle.setSpeedSetting(0.8f);
        limits.setLimit(this, LOCO, 0.4f, "held one way", throttle.getIsForward());
        JUnitUtil.waitFor(SETTLED_MS);
        throttle.sent.clear();
        // one message from the layout, of which some systems' throttles take the direction first
        throttle.setIsForward(!throttle.getIsForward());
        throttle.report(0.0f);
        assertNothingSent("it is free to go that way, but the other cab has stopped it");
    }

    @Test
    public void testAnotherCabsSpeedIsLimitedAndComesBack() {
        throttle.setSpeedSetting(0.1f);
        JUnitUtil.waitFor(SETTLED_MS);
        throttle.report(0.5f);
        throttle.sent.clear();
        limit(0.4f);
        assertEquals(List.of(0.4f), throttle.sent, "slowed at once");
        throttle.reportRounded(0.4f);
        limits.clearLimit(this, LOCO);
        waitForSpeed(0.5f, "back to the speed the other cab set");
    }

    @Test
    public void testLocoTakenOverMovingIsLimitedAndComesBack() {
        throttle = new SharedThrottle(LOCO, 0.5f);
        limit(0.4f);
        assertEquals(List.of(0.4f), throttle.sent, "slowed at once, though this throttle never asked for a speed");
        limits.clearLimit(this, LOCO);
        waitForSpeed(0.5f, "back to the speed it had");
    }

    @Test
    public void testAnotherCabsCommandEndsTheRamp() {
        throttle.setSpeedSetting(0.8f);
        limitAndLift(0.3f);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.35f, "on its way up");
        throttle.report(0.1f);
        throttle.sent.clear();
        assertNothingSent("the other cab has set its speed");
        assertEquals(0.1f, throttle.getSpeedSetting(), 0.0001f);
    }

    @Test
    public void testNewRequestReplacesAnotherCabsSpeed() {
        throttle.setSpeedSetting(0.5f);
        throttle.report(0.0f);
        throttle.setSpeedSetting(0.3f);
        limitAndLift(0.2f);
        waitForSpeed(0.3f, "back to the speed this throttle asked for last");
    }

    // what the layout reports of this throttle's own commands

    @Test
    public void testOwnRequestKeptWhateverTheLayoutReportsOfIt() {
        throttle.setSpeedSetting(0.35f);
        throttle.reportRounded(0.35f);
        limit(0.2f);
        throttle.report(0.35f); // sent before the limit
        throttle.reportRounded(0.2f);
        limit(0.0f);
        throttle.reportRounded(0.2f); // sent before that one
        throttle.report(0.0f);
        limits.clearLimit(this, LOCO);
        waitForSpeed(0.35f, "back to the speed this throttle asked for");
    }

    @Test
    public void testLateReportOfAHigherSpeedDoesNotSpeedItUp() {
        throttle.setSpeedSetting(0.8f);
        throttle.setSpeedSetting(0.2f);
        throttle.report(0.8f);
        throttle.sent.clear();
        limit(0.5f);
        throttle.reportRounded(0.2f);
        limits.clearLimit(this, LOCO);
        assertNeverSentAbove(0.2f, "never faster than asked");
    }

    @Test
    public void testLateReportDoesNotUndoAStop() {
        throttle.setSpeedSetting(0.5f);
        throttle.setSpeedSetting(0.0f);
        throttle.report(0.5f);
        throttle.sent.clear();
        limit(0.4f);
        throttle.report(0.0f);
        limits.clearLimit(this, LOCO);
        assertNeverSentAbove(0.0f, "this throttle has stopped it");
    }

    @Test
    public void testLateReportDoesNotUndoAStopOfALocoAnotherCabDrove() {
        throttle.report(0.6f);
        throttle.setSpeedSetting(0.0f);
        throttle.report(0.6f);
        throttle.sent.clear();
        limit(0.5f);
        throttle.report(0.0f);
        limits.clearLimit(this, LOCO);
        assertNeverSentAbove(0.0f, "this throttle has stopped it");
    }

    @Test
    public void testLimitSetAsALateReportSaysItStands() {
        throttle.setSpeedSetting(0.5f);
        throttle.report(0.0f); // it was standing when the layout was asked
        limit(0.3f);
        throttle.reportRounded(0.5f);
        waitForSpeed(0.3f, "slowed to the limit all the same");
        limits.clearLimit(this, LOCO);
        waitForSpeed(0.5f, "back to the speed this throttle asked for");
    }

    @Test
    public void testLimitSetBeforeTheLayoutReportsTheStart() {
        throttle.setsAtOnce = false;
        throttle.setSpeedSetting(0.5f);
        limit(0.3f);
        throttle.reportRounded(0.5f);
        JUnitUtil.waitFor(() -> throttle.sent.contains(0.3f), "slowed to the limit all the same");
    }

    @Test
    public void testRampWaitsForLateReports() {
        throttle.reportsAfterMs = AbstractThrottle.RAMP_STEP_MS + 50;
        throttle.setSpeedSetting(0.3f);
        limitAndLift(0.2f);
        waitForSpeed(0.3f, "all the way up, though each step is reported after the next is due");
    }

    @Test
    public void testRampWaitsForLateReportsWhereNothingIsSetBefore() {
        throttle.setsAtOnce = false;
        throttle.reportsAfterMs = AbstractThrottle.RAMP_STEP_MS + 50;
        throttle.setSpeedSetting(0.3f);
        waitForSpeed(0.3f, "under way");
        limit(0.2f);
        waitForSpeed(0.2f, "limited");
        limits.clearLimit(this, LOCO);
        waitForSpeed(0.3f, "all the way up");
    }

    @Test
    public void testSpeedSetFromAListenerOfAnotherThrottle() {
        // as where one throttle leads another: the second is sent from within the first's change
        SharedThrottle second = new SharedThrottle(new DccLocoAddress(4, false), 0.0f);
        throttle.addPropertyChangeListener(jmri.Throttle.SPEEDSETTING,
                e -> second.setSpeedSetting((Float) e.getNewValue()));
        throttle.setSpeedSetting(0.5f);
        limitAndLift(0.4f);
        waitForSpeed(0.5f, "its own request");
        JUnitUtil.waitFor(() -> Math.abs(second.getSpeedSetting() - 0.5f) < 0.005f, "and the second with it");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDebugThrottleManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        throttle = new SharedThrottle(LOCO, 0.0f);
        limits = new ThrottleSpeedLimits();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
