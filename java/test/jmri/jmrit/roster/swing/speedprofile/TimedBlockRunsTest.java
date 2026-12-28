package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicLong;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link TimedBlockRuns}: the test sets the sensors as a loco would,
 * and the time.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TimedBlockRunsTest {

    private Sensor start;
    private Sensor middle;
    private Sensor finish;
    private DebugThrottle throttle;
    private TimedBlockRuns runs;
    private int listenersBefore;
    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private volatile double speed = -1;
    private volatile double uncertainty;
    private volatile String failed;

    private void run(float setting, boolean forward, double timeout) {
        speed = -1;
        ThreadingUtil.runOnLayout(() -> runs.run(setting, forward, timeout, new SpeedRuns.Listener() {
            @Override
            public void measured(double s, double u) {
                uncertainty = u;
                speed = s;
            }

            @Override
            public void failed(String reason) {
                failed = reason;
            }
        }));
    }

    private void set(Sensor s, int state) {
        JUnitUtil.setBeanStateAndWait(s, state);
        ThreadingUtil.runOnLayout(() -> {
        });
    }

    /** Cross from one end to the other in 2 seconds. */
    private void cross(boolean forward) {
        Sensor from = forward ? start : finish;
        Sensor to = forward ? finish : start;
        JUnitUtil.waitFor(() -> throttle.getIsForward() == forward && throttle.getSpeedSetting() > 0, "on its way");
        set(middle, Sensor.ACTIVE);
        set(from, Sensor.INACTIVE);
        nanos.addAndGet(2_000_000_000L);
        set(to, Sensor.ACTIVE);
        set(middle, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> throttle.getSpeedSetting() == 0 || throttle.getIsForward() != forward, "stopped");
    }

    @Test
    public void testForwardThenReverse() {
        run(0.5f, true, 10);
        assertEquals(0.5f, throttle.getSpeedSetting(), 1e-4f);
        cross(true);
        JUnitUtil.waitFor(() -> speed >= 0, "measured");
        assertEquals(150, speed, 0.01, "300 mm in 2 s");
        assertEquals(150 * Math.sqrt(2) * 0.02 / 2, uncertainty, 0.01);
        run(0.25f, false, 10);
        cross(false);
        JUnitUtil.waitFor(() -> speed >= 0, "measured");
        assertEquals(150, speed, 0.01);
        assertNull(failed);
    }

    /** Two runs forward: it is taken back across between them, at the speed for moving it. */
    @Test
    public void testTakenBackBetweenRunsTheSameWay() {
        run(0.5f, true, 10);
        cross(true);
        JUnitUtil.waitFor(() -> speed >= 0, "measured");
        run(0.7f, true, 10);
        assertFalse(throttle.getIsForward());
        assertEquals(0.3f, throttle.getSpeedSetting(), 1e-4f);
        cross(false);
        assertEquals(-1, speed, "not timed");
        JUnitUtil.waitFor(() -> throttle.getIsForward() && throttle.getSpeedSetting() > 0.6f, "the run itself");
        cross(true);
        JUnitUtil.waitFor(() -> speed >= 0, "measured");
        assertEquals(150, speed, 0.01);
    }

    @Test
    public void testNeverLeft() {
        run(0.01f, true, 0.05);
        JUnitUtil.waitFor(() -> speed >= 0, "given up");
        assertEquals(0, speed);
        assertNull(failed);
        run(0.5f, true, 10);
        assertTrue(throttle.getIsForward(), "still where it started");
    }

    /** Too slow to cross: it is taken back to where it started. */
    @Test
    public void testStuckInTheBlock() {
        run(0.02f, true, 0.2);
        set(middle, Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> !throttle.getIsForward() && throttle.getSpeedSetting() > 0.2f, "taken back");
        set(middle, Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> speed >= 0, "given up");
        assertEquals(0, speed);
        run(0.5f, true, 10);
        assertTrue(throttle.getIsForward(), "it is back where it started");
        assertNull(failed);
    }

    @Test
    public void testSomethingInTheWay() {
        set(finish, Sensor.ACTIVE);
        run(0.5f, true, 10);
        JUnitUtil.waitFor(() -> failed != null, "refused");
        assertTrue(failed.contains("IS3"), failed);
        assertEquals(0, throttle.getSpeedSetting());
    }

    @Test
    public void testDoesNotComeBack() {
        runs.moveTimeoutMs = 50;
        run(0.5f, true, 10);
        cross(true);
        JUnitUtil.waitFor(() -> speed >= 0, "measured");
        run(0.5f, true, 10);
        JUnitUtil.waitFor(() -> failed != null, "given up");
        assertTrue(failed.contains("didn't reach IS1"), failed);
        assertEquals(0, throttle.getSpeedSetting());
    }

    @Test
    public void testCancel() {
        run(0.5f, true, 0.1);
        ThreadingUtil.runOnLayout(() -> runs.cancel());
        assertEquals(0, throttle.getSpeedSetting());
        JUnitUtil.waitFor(200);
        assertEquals(-1, speed, "told nothing");
        assertNull(failed);
        assertEquals(listenersBefore, middle.getNumPropertyChangeListeners(), "listens no more");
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
        throttle = new DebugThrottle(new DccLocoAddress(3, false), new InternalSystemConnectionMemo());
        listenersBefore = middle.getNumPropertyChangeListeners();
        runs = new TimedBlockRuns(throttle, start, middle, finish, 300, 0, 0.3f, s -> 0.02, nanos::get);
        runs.runOnMs = 10;
        runs.stopMs = 10;
    }

    @AfterEach
    public void tearDown() {
        ThreadingUtil.runOnLayout(() -> runs.cancel());
        JUnitUtil.tearDown();
    }
}
