package jmri.jmrix.bachrus.speedmatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.swing.JButton;
import javax.swing.JLabel;

import jmri.AddressedProgrammer;
import jmri.AddressedProgrammerManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.LocoAddress;
import jmri.PowerManager;
import jmri.ProgListener;
import jmri.ProgrammerException;
import jmri.jmrix.bachrus.Speed;
import jmri.jmrix.bachrus.speedmatcher.basic.*;
import jmri.jmrix.bachrus.speedmatcher.speedStepScale.*;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Tests that every speed matcher puts the loco's momentum back, however the
 * speed matching ends. The decoder is a map of its CVs; the matchers' waits
 * for a real loco are left out.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SpeedMatcherMomentumTest {

    private static final int ACCELERATION = 12;
    private static final int DECELERATION = 7;

    /** The speed matchers. */
    enum Kind {
        SIMPLE_CV {
            @Override
            SpeedMatcher make(SpeedMatcherMomentumTest t) {
                return new BasicSimpleCVSpeedMatcher(t.basicConfig()) {
                    @Override
                    protected void setThrottle(boolean isForward, int speedStep) {
                        // no need to wait for a loco
                    }

                    @Override
                    protected void setSpeedMatchStateTimerDuration(int duration) {
                        super.setSpeedMatchStateTimerDuration(1);
                    }

                    @Override
                    protected int getRestoreInterval() {
                        return 1;
                    }

                    @Override
                    protected void setSpeedMatchError(float speedTarget) {
                        speedMatchError = t.speedError;
                    }
                };
            }
        },
        SPEED_TABLE {
            @Override
            SpeedMatcher make(SpeedMatcherMomentumTest t) {
                return new BasicSpeedTableSpeedMatcher(t.basicConfig()) {
                    @Override
                    protected void setThrottle(boolean isForward, int speedStep) {
                        // no need to wait for a loco
                    }

                    @Override
                    protected void setSpeedMatchStateTimerDuration(int duration) {
                        super.setSpeedMatchStateTimerDuration(1);
                    }

                    @Override
                    protected int getRestoreInterval() {
                        return 1;
                    }

                    @Override
                    protected void setSpeedMatchError(float speedTarget) {
                        speedMatchError = t.speedError;
                    }
                };
            }
        },
        ESU_TABLE {
            @Override
            SpeedMatcher make(SpeedMatcherMomentumTest t) {
                return new BasicESUTableSpeedMatcher(t.basicConfig()) {
                    @Override
                    protected void setThrottle(boolean isForward, int speedStep) {
                        // no need to wait for a loco
                    }

                    @Override
                    protected void setSpeedMatchStateTimerDuration(int duration) {
                        super.setSpeedMatchStateTimerDuration(1);
                    }

                    @Override
                    protected int getRestoreInterval() {
                        return 1;
                    }

                    @Override
                    protected void setSpeedMatchError(float speedTarget) {
                        speedMatchError = t.speedError;
                    }
                };
            }
        },
        SCALE_SPEED_TABLE {
            @Override
            SpeedMatcher make(SpeedMatcherMomentumTest t) {
                return new SpeedStepScaleSpeedTableSpeedMatcher(t.scaleConfig()) {
                    @Override
                    protected void setThrottle(boolean isForward, int speedStep) {
                        // no need to wait for a loco
                    }

                    @Override
                    protected void setSpeedMatchStateTimerDuration(int duration) {
                        super.setSpeedMatchStateTimerDuration(1);
                    }

                    @Override
                    protected int getRestoreInterval() {
                        return 1;
                    }

                    @Override
                    protected void setSpeedMatchError(float speedTarget) {
                        speedMatchError = t.speedError;
                    }
                };
            }
        },
        SCALE_ESU_TABLE {
            @Override
            SpeedMatcher make(SpeedMatcherMomentumTest t) {
                return new SpeedStepScaleESUTableSpeedMatcher(t.scaleConfig()) {
                    @Override
                    protected void setThrottle(boolean isForward, int speedStep) {
                        // no need to wait for a loco
                    }

                    @Override
                    protected void setSpeedMatchStateTimerDuration(int duration) {
                        super.setSpeedMatchStateTimerDuration(1);
                    }

                    @Override
                    protected int getRestoreInterval() {
                        return 1;
                    }

                    @Override
                    protected void setSpeedMatchError(float speedTarget) {
                        speedMatchError = t.speedError;
                    }
                };
            }
        };

        abstract SpeedMatcher make(SpeedMatcherMomentumTest t);
    }

    private final Map<String, Integer> decoder = new ConcurrentHashMap<>();
    private JLabel status;
    private JButton button;
    private float speedError; // what each speed measured is out by
    private volatile String failOn; // a CV that can't be written
    private volatile String throwOn; // a CV that the programmer refuses to write
    private volatile String noReplyOn; // a CV that gets no reply
    private volatile boolean cleared; // momentum was 0 while speed matching

    @ParameterizedTest
    @EnumSource(Kind.class)
    public void testPutBackWhenComplete(Kind kind) {
        SpeedMatcher matcher = start(kind);
        waitUntilIdle(matcher);
        assertPutBack("Speed Matching Complete");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    public void testPutBackWhenStopped(Kind kind) {
        speedError = 1; // never quite right, so it is still going when stopped
        SpeedMatcher matcher = start(kind);
        JUnitUtil.waitFor(() -> cleared, "momentum set to 0");
        ThreadingUtil.runOnGUI(matcher::stopSpeedMatcher);
        assertFalse(ThreadingUtil.runOnGUIwithReturn(matcher::isSpeedMatcherIdle), "not idle until momentum is back");
        waitUntilIdle(matcher);
        assertPutBack("User stopped speed matching");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    public void testPutBackWhenTheSpeedCantBeReached(Kind kind) {
        speedError = 1000;
        SpeedMatcher matcher = start(kind);
        waitUntilIdle(matcher);
        assertPutBack("Unable to achieve desired speed");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    public void testPutBackWhenAWriteFails(Kind kind) {
        failOn = "66";
        if (kind == Kind.SIMPLE_CV) {
            failOn = "5";
        }
        SpeedMatcher matcher = start(kind);
        waitUntilIdle(matcher);
        assertPutBack("Error using programmer");
        JUnitAppender.assertErrorMessageStartsWith("Status not OK during");
    }

    /** The programmer refusing a write ended nothing: the matcher waited for its reply for ever. */
    @Test
    public void testPutBackWhenAWriteIsRefused() {
        throwOn = "5";
        SpeedMatcher matcher = start(Kind.SIMPLE_CV);
        waitUntilIdle(matcher);
        assertPutBack("Error using programmer");
        JUnitAppender.assertErrorMessageStartsWith("Exception writing CV 5");
        JUnitAppender.assertErrorMessageStartsWith("Status not OK during");
    }

    @Test
    public void testSaysSoWhenItCantBePutBack() {
        SpeedMatcher matcher = startAndWaitUntilCleared();
        failOn = "4";
        ThreadingUtil.runOnGUI(matcher::stopSpeedMatcher);
        waitUntilIdle(matcher);
        JUnitAppender.assertErrorMessageStartsWith("Status not OK during");
        assertNotPutBack();
    }

    @Test
    public void testSaysSoWhenThereIsNoReply() {
        SpeedMatcher matcher = startAndWaitUntilCleared();
        noReplyOn = "4";
        ThreadingUtil.runOnGUI(matcher::stopSpeedMatcher);
        waitUntilIdle(matcher);
        assertNotPutBack();
    }

    @Test
    public void testSaysSoWhenPowerIsOff() throws JmriException {
        SpeedMatcher matcher = startAndWaitUntilCleared();
        InstanceManager.getDefault(PowerManager.class).setPower(PowerManager.OFF);
        ThreadingUtil.runOnGUI(matcher::stopSpeedMatcher);
        waitUntilIdle(matcher);
        assertNotPutBack();
    }

    /** With no throttle it never starts, so momentum is neither changed nor written. */
    @Test
    public void testNotWrittenWhenItDoesNotStart() {
        SpeedMatcher matcher = ThreadingUtil.runOnGUIwithReturn(() -> Kind.SIMPLE_CV.make(this));
        ThreadingUtil.runOnGUI(matcher::stopSpeedMatcher);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(matcher::isSpeedMatcherIdle));
        assertTrue(decoder.isEmpty(), "nothing written");
    }

    private SpeedMatcher start(Kind kind) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            SpeedMatcher matcher = kind.make(this);
            matcher.updateCurrentSpeed(200); // faster than its target, for the matchers that measure its top speed
            assertTrue(matcher.startSpeedMatcher());
            return matcher;
        });
    }

    private SpeedMatcher startAndWaitUntilCleared() {
        speedError = 1; // never quite right, so it keeps going until stopped
        SpeedMatcher matcher = start(Kind.SIMPLE_CV);
        JUnitUtil.waitFor(() -> cleared, "momentum set to 0");
        return matcher;
    }

    private void waitUntilIdle(SpeedMatcher matcher) {
        JUnitUtil.waitFor(() -> cleared && ThreadingUtil.runOnGUIwithReturn(matcher::isSpeedMatcherIdle),
                "speed matching over");
    }

    private void assertPutBack(String outcome) {
        assertEquals(ACCELERATION, decoder.get("3"), "CV 3");
        assertEquals(DECELERATION, decoder.get("4"), "CV 4");
        assertTrue(status.getText().startsWith(outcome), status.getText());
        assertTrue(status.getText().endsWith("(momentum put back: CV 3 = 12, CV 4 = 7)"), status.getText());
        assertEquals("Start Speed Match", button.getText());
        assertTrue(button.isEnabled());
    }

    private void assertNotPutBack() {
        assertTrue(status.getText().endsWith("(momentum NOT put back: set CV 3 to 12 and CV 4 to 7)"), status.getText());
        assertTrue(button.isEnabled());
        JUnitAppender.assertWarnMessage("Momentum not put back: set CV 3 to 12 and CV 4 to 7");
    }

    private BasicSpeedMatcherConfig basicConfig() {
        return new BasicSpeedMatcherConfig(new DccLocoAddress(3, false), 5, 60, Speed.Unit.KPH, true, 0, 0,
                new StartingMomentum(ACCELERATION, DECELERATION), InstanceManager.getDefault(PowerManager.class),
                status, button);
    }

    private SpeedStepScaleSpeedMatcherConfig scaleConfig() {
        return new SpeedStepScaleSpeedMatcherConfig(new DccLocoAddress(3, false),
                new SpeedTableStepSpeed(SpeedMatcher.SpeedTableStep.STEP20), Speed.Unit.KPH, true, 0, 0,
                new StartingMomentum(ACCELERATION, DECELERATION), InstanceManager.getDefault(PowerManager.class),
                status, new JLabel(), button);
    }

    private void write(String cv, int value, ProgListener listener) throws ProgrammerException {
        if (cv.equals(throwOn)) {
            throw new ProgrammerException("refused");
        }
        boolean fails = cv.equals(failOn);
        if (!fails) {
            decoder.put(cv, value);
        }
        if (cv.equals("4") && value == 0 && decoder.get("3") == 0) {
            cleared = true;
        }
        if (!cv.equals(noReplyOn)) {
            ThreadingUtil.runOnGUIEventually(
                    () -> listener.programmingOpReply(value, fails ? ProgListener.NoAck : ProgListener.OK));
        }
    }

    @BeforeEach
    public void setUp() throws ProgrammerException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initDebugPowerManager();
        status = new JLabel();
        button = new JButton();
        AddressedProgrammer programmer = mock(AddressedProgrammer.class);
        doAnswer(i -> {
            write(i.getArgument(0), i.getArgument(1), i.getArgument(2));
            return null;
        }).when(programmer).writeCV(anyString(), anyInt(), any());
        AddressedProgrammerManager manager = mock(AddressedProgrammerManager.class);
        when(manager.isAddressedModePossible(any(LocoAddress.class))).thenReturn(true);
        when(manager.getAddressedProgrammer(any(DccLocoAddress.class))).thenReturn(programmer);
        InstanceManager.store(manager, AddressedProgrammerManager.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
