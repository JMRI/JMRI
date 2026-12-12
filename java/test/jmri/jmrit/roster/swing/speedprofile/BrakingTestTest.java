package jmri.jmrit.roster.swing.speedprofile;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrit.roster.BrakingFit;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The braking test, run by hand: the test sets the sensors as a loco would,
 * and the time.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BrakingTestTest {

    private static final float LENGTH = 300.0f;

    private Sensor start;
    private Sensor middle;
    private Sensor finish;
    private DebugThrottle throttle;
    private RosterSpeedProfile profile;
    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final AtomicReference<String> result = new AtomicReference<>();
    private BrakingFit forwardFit;
    private BrakingFit reverseFit;
    private int shortRuns = -1;
    private BrakingTest test;

    private void make(Float... settings) {
        test = new BrakingTest(throttle, profile, start, middle, finish, LENGTH, Arrays.asList(settings), 0.1f,
                new BrakingTest.Listener() {
            @Override
            public void status(String status) {
            }

            @Override
            public void finished(BrakingFit forward, BrakingFit reverse, int stoppedShort) {
                forwardFit = forward;
                reverseFit = reverse;
                shortRuns = stoppedShort;
                result.set("finished");
            }

            @Override
            public void failed(String reason) {
                result.set(reason);
            }
        }, nanos::get);
        test.settleMs = 10;
    }

    private void set(Sensor s, int state) {
        JUnitUtil.setBeanStateAndWait(s, state);
    }

    /** The time to cross the measured Block braking at 120 mm/s/s after 0.25 s, from 250 mm/s. */
    private static final float CROSS_SEC = 1.6f;

    @Test
    public void testForwardThenReverse() {
        make(0.5f); // 250 mm/s
        test.start();
        assertTrue(throttle.getIsForward());
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.0001f, "running");
        set(middle, Sensor.ACTIVE);
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "told to stop on entering the measured Block");
        nanos.addAndGet((long) (CROSS_SEC * 1e9));
        set(finish, Sensor.ACTIVE);
        set(start, Sensor.INACTIVE);
        set(middle, Sensor.INACTIVE);
        // the loco stops in the finish Block; then the reverse run
        JUnitUtil.waitFor(() -> !throttle.getIsForward() && throttle.getSpeedSetting() > 0.4f, "reverse run");
        assertEquals(1, test.getRuns(true).size());
        assertEquals(CROSS_SEC, test.getRuns(true).get(0).timeSec, 0.0001f);
        set(middle, Sensor.ACTIVE);
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f);
        nanos.addAndGet((long) (CROSS_SEC * 1e9));
        set(start, Sensor.ACTIVE);
        set(finish, Sensor.INACTIVE);
        set(middle, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> result.get() != null, "finished");
        assertEquals("finished", result.get());
        assertEquals(0, shortRuns);
        assertNotNull(forwardFit);
        assertNotNull(reverseFit);
        // one speed: the overrun time of 250 ms is taken as the delay
        assertEquals(0.25f, forwardFit.delaySec, 0.0001f);
        // 300 = 250 x 1.6 - a (1.35)^2 / 2
        assertEquals(2.0f * (250.0f * CROSS_SEC - LENGTH) / (1.35f * 1.35f), forwardFit.decelerationMms2, 0.5f);
        assertEquals(forwardFit.decelerationMms2, reverseFit.decelerationMms2, 0.01f);
    }

    @Test
    public void testStoppedShortIsMovedOnAndNotUsed() {
        make(0.5f);
        test.brakeTimeoutMs = 20;
        test.start();
        set(middle, Sensor.ACTIVE);
        set(start, Sensor.INACTIVE);
        // it never reaches the finish Block: moved on slowly once it has stopped
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() > 0.05f && throttle.getSpeedSetting() < 0.15f,
                "moving on slowly");
        assertTrue(throttle.getIsForward());
        set(finish, Sensor.ACTIVE);
        assertTrue(throttle.getSpeedSetting() > 0.05f, "still in the measured Block");
        set(middle, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> !throttle.getIsForward() && throttle.getSpeedSetting() > 0.4f, "reverse run");
        assertEquals(0, test.getRuns(true).size(), "not used");
        test.cancel();
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "stopped");
        assertEquals(Bundle.getMessage("BrakingCancelled"), result.get());
    }

    @Test
    public void testOverrunningTheFinishBlockStops() {
        make(0.5f);
        test.start();
        set(middle, Sensor.ACTIVE);
        nanos.addAndGet((long) (CROSS_SEC * 1e9));
        set(finish, Sensor.ACTIVE);
        set(finish, Sensor.INACTIVE);
        assertEquals(Bundle.getMessage("BrakingOverran", finish.getDisplayName()), result.get());
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "stopped");
        assertNull(forwardFit);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        start = sm.provideSensor("IS1");
        middle = sm.provideSensor("IS2");
        finish = sm.provideSensor("IS3");
        set(start, Sensor.ACTIVE);
        set(middle, Sensor.INACTIVE);
        set(finish, Sensor.INACTIVE);
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(new DccLocoAddress(3, false), memo);
        RosterEntry re = new RosterEntry();
        re.setId("braking");
        profile = new RosterSpeedProfile(re);
        for (int step = 1; step <= 10; step++) {
            profile.setSpeed(step * 100, step * 50.0f, step * 50.0f); // 500 mm/s at full speed
        }
        profile.setOverRunTimeForward(250.0f);
        profile.setOverRunTimeReverse(250.0f);
    }

    @AfterEach
    public void tearDown() {
        if (test != null) {
            test.cancel();
        }
        JUnitUtil.tearDown();
    }

}
