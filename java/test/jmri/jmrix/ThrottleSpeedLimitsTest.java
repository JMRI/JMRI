package jmri.jmrix;

import static org.junit.jupiter.api.Assertions.*;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.ThrottleSpeedLimiter;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link ThrottleSpeedLimits}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ThrottleSpeedLimitsTest {

    private final DccLocoAddress loco = new DccLocoAddress(3, false);
    private final DccLocoAddress other = new DccLocoAddress(4, false);
    private DebugThrottle throttle;
    private ThrottleSpeedLimits limits;

    @Test
    public void testLowestLimitWinsWithItsReason() {
        Object a = new Object();
        Object b = new Object();
        limits.setLimit(a, loco, 0.5f, "A");
        limits.setLimit(b, loco, 0.2f, "B");
        assertEquals(0.2f, limits.getSpeedLimit(loco), 0.0001f);
        assertEquals("B", limits.getReason(loco));
        limits.clearLimit(b, loco);
        assertEquals(0.5f, limits.getSpeedLimit(loco), 0.0001f);
        assertEquals("A", limits.getReason(loco));
        limits.clearLimit(a, loco);
        assertTrue(Float.isNaN(limits.getSpeedLimit(loco)), "no limit left");
        assertNull(limits.getReason(loco));
        assertTrue(Float.isNaN(limits.getSpeedLimit(other)), "another loco is not limited");
    }

    @Test
    public void testAChangeShownToTheUserIsFired() {
        java.util.List<Object> fired = new java.util.ArrayList<>();
        limits.addPropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, e -> fired.add(e.getNewValue()));
        Object a = new Object();
        Object b = new Object();
        limits.setLimit(a, loco, 0.5f, "A");
        assertEquals(java.util.List.of(loco), fired, "a new limit");
        limits.setLimit(a, loco, 0.5f, "A");
        assertEquals(1, fired.size(), "the same limit again is not a change");
        limits.setLimit(a, loco, 0.5f, "A, now for another reason");
        assertEquals(2, fired.size(), "a new reason is");
        limits.setLimit(b, loco, 0.8f, "B");
        assertEquals(2, fired.size(), "a higher limit from another holder changes nothing shown");
        limits.clearLimit(a, loco);
        assertEquals(3, fired.size(), "B's limit now shown");
        limits.clearLimit(b, loco);
        assertEquals(4, fired.size(), "no limit left");
        limits.clearLimit(b, loco);
        assertEquals(4, fired.size(), "lifting no limit is not a change");
    }

    @Test
    public void testRegistersItselfAsTheLimiter() {
        assertNull(InstanceManager.getNullableDefault(ThrottleSpeedLimiter.class), "none before a limit is set");
        limits.setLimit(this, loco, 0.3f, "test");
        assertSame(limits, InstanceManager.getNullableDefault(ThrottleSpeedLimiter.class));
    }

    @Test
    public void testALimitSlowsARunningLocoAndLiftedReturnsItToTheSpeedAskedFor() {
        throttle.setSpeedSetting(0.8f);
        assertEquals(0.8f, throttle.getSpeedSetting(), 0.0001f);

        limits.setLimit(this, loco, 0.25f, "held");
        assertEquals(0.25f, throttle.getSpeedSetting(), 0.0001f, "slowed at once to the limit");

        throttle.setSpeedSetting(0.6f);
        assertEquals(0.25f, throttle.getSpeedSetting(), 0.0001f, "a new speed is limited too");

        limits.setLimit(this, loco, 0.0f, "stopped");
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "a limit of 0 stops it");

        limits.clearLimit(this, loco);
        assertEquals(0.6f, throttle.getSpeedSetting(), 0.0001f, "back to the speed last asked for");
    }

    @Test
    public void testStopsAndOtherLocosAreNotChanged() {
        DebugThrottle second = new DebugThrottle(other, InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        second.setSpeedSetting(0.7f);
        throttle.setSpeedSetting(-1.0f);
        limits.setLimit(this, loco, 0.1f, "held");
        assertEquals(-1.0f, throttle.getSpeedSetting(), 0.0001f, "an emergency stop is never changed");
        assertEquals(0.7f, second.getSpeedSetting(), 0.0001f, "another loco is not touched");
        throttle.setSpeedSetting(0.0f);
        limits.clearLimit(this, loco);
        assertEquals(0.0f, throttle.getSpeedSetting(), 0.0001f, "a stopped loco is not started by a lifted limit");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        InternalSystemConnectionMemo memo = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        JUnitUtil.initDebugThrottleManager(memo);
        throttle = new DebugThrottle(loco, memo);
        limits = new ThrottleSpeedLimits();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
