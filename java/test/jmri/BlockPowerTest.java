package jmri;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.configurexml.BlockManagerXml;
import jmri.jmrix.debugthrottle.DebugThrottleManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

/**
 * Tests for {@link BlockPower}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockPowerTest {

    private BlockManager blocks;
    private SensorManager sensors;

    @Test
    public void testNoPowerManagerIsUnknown() {
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();
        assertEquals(BlockPower.State.UNKNOWN, power.getPower(b));
        assertEquals(BlockPower.State.UNKNOWN, power.getLayoutPower());
        power.dispose();
    }

    @Test
    public void testLayoutPowerOffAtOnceAndOnAfterSettling() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        PowerManager pm = InstanceManager.getDefault(PowerManager.class);
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();
        List<Object> changes = new CopyOnWriteArrayList<>();
        power.addPropertyChangeListener(BlockPower.PROPERTY_POWER, e -> changes.add(e.getNewValue()));

        pm.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNPOWERED, "unpowered at once");
        assertTrue(power.getReason(b).contains("off"), power.getReason(b));
        assertFalse(changes.isEmpty(), "a change was fired");
        assertNull(changes.get(changes.size() - 1), "for every Block without a power sensor");

        long on = System.nanoTime();
        pm.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getPower(b) != BlockPower.State.UNPOWERED, "no longer unpowered");
        assertEquals(BlockPower.State.UNKNOWN, power.getPower(b), "unknown while detection settles");
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.POWERED, "powered once settled");
        // the timer counts whole milliseconds, by a clock of its own, so it can end a little early by this one
        assertTrue((System.nanoTime() - on) / 1_000_000 >= BlockPower.SETTLING_MS - 20,
                "not powered before the settling time");
        power.dispose();
    }

    @Test
    public void testPowerOffDuringSettlingStaysOff() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        PowerManager pm = InstanceManager.getDefault(PowerManager.class);
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();
        pm.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNKNOWN, "settling");
        pm.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNPOWERED, "off");
        JUnitUtil.waitFor(BlockPower.SETTLING_MS + 500);
        assertEquals(BlockPower.State.UNPOWERED, power.getPower(b), "the earlier settling doesn't turn it on");
        power.dispose();
    }

    @Test
    public void testPowerSensor() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        InstanceManager.getDefault(PowerManager.class).setPower(PowerManager.OFF);
        Block b = blocks.provideBlock("IB1");
        Sensor s = sensors.provideSensor("IS1");
        BlockPower power = new BlockPower();
        List<Object> changes = new CopyOnWriteArrayList<>();
        power.addPropertyChangeListener(BlockPower.PROPERTY_POWER, e -> changes.add(e.getNewValue()));

        power.setPowerSensor(b, "IS1", false);
        assertSame(s, power.getPowerSensor(b));
        assertFalse(power.isPowerSensorInverted(b));
        assertEquals(BlockPower.State.UNKNOWN, power.getPower(b), "the sensor's state isn't known");

        s.setKnownState(Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> changes.contains(b), "the sensor's change fires for its Block");
        assertEquals(BlockPower.State.POWERED, power.getPower(b), "its own sensor, not the layout's power");
        assertTrue(power.getReason(b).contains("IS1"), power.getReason(b));
        s.setKnownState(Sensor.INACTIVE);
        assertEquals(BlockPower.State.UNPOWERED, power.getPower(b));

        power.setPowerSensor(b, "IS1", true);
        assertTrue(power.isPowerSensorInverted(b));
        assertEquals(BlockPower.State.POWERED, power.getPower(b), "inverted: inactive is powered");

        power.setPowerSensor(b, null, false);
        assertNull(power.getPowerSensor(b));
        assertNull(b.getProperty(BlockPower.POWER_SENSOR_KEY), "nothing left on the Block");
        assertNull(b.getProperty(BlockPower.POWER_SENSOR_INVERTED_KEY));
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNPOWERED, "the layout's power again");
        power.dispose();
    }

    @Test
    public void testCuts() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        PowerManager pm = InstanceManager.getDefault(PowerManager.class);
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();
        assertTrue(power.getCuts(b).isEmpty(), "its power isn't known");
        assertFalse(power.isPowerOffOrSettling(b), "its power isn't known");

        long before = System.nanoTime();
        pm.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.isPowerOffOrSettling(b), "off");
        assertEquals(1, power.getCuts(b).size());
        long from = power.getCuts(b).get(0).getFromNanos();
        assertTrue(from >= before && from <= System.nanoTime());
        assertEquals(Long.MAX_VALUE, power.getCuts(b).get(0).getToNanos(), "still off");

        pm.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNKNOWN, "settling");
        assertTrue(power.isPowerOffOrSettling(b), "settling");
        assertEquals(1, power.getCuts(b).size());
        assertEquals(from, power.getCuts(b).get(0).getFromNanos());
        assertTrue(power.getCuts(b).get(0).getToNanos() <= System.nanoTime(), "over");
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.POWERED, "powered once settled");
        assertFalse(power.isPowerOffOrSettling(b));
        power.dispose();
    }

    /** A connection never told that power came on goes on saying it is off, while trains run. */
    @Test
    public void testOffFromTheFirstIsNotBelievedOnceATrainRuns() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        PowerManager pm = InstanceManager.getDefault(PowerManager.class);
        pm.setPower(PowerManager.OFF);
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();
        assertTrue(power.isPowerOffOrSettling(b));
        long entered = System.nanoTime();
        ThreadingUtil.runOnLayout(() -> power.trainEntered(b, entered));
        assertEquals(BlockPower.State.UNKNOWN, power.getPower(b));
        assertFalse(power.isPowerOffOrSettling(b));
        assertEquals(entered, power.getCuts(b).get(0).getToNanos(), "not off from then on");
        assertTrue(power.getReason(b).contains("seen to move"), power.getReason(b));

        pm.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.POWERED, "a report of on is believed");
        pm.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.isPowerOffOrSettling(b), "and so is the next of off");
        power.dispose();
    }

    @Test
    public void testATrainMayRunOnAsPowerGoesOff() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        PowerManager pm = InstanceManager.getDefault(PowerManager.class);
        pm.setPower(PowerManager.ON);
        Block b = blocks.provideBlock("IB1");
        Block own = blocks.provideBlock("IB2");
        BlockPower power = new BlockPower();
        power.setPowerSensor(own, "IS1", false);
        sensors.provideSensor("IS1").setKnownState(Sensor.INACTIVE);
        pm.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNPOWERED, "off");
        long off = power.getCuts(b).get(0).getFromNanos();
        long ms = 1_000_000L;
        ThreadingUtil.runOnLayout(() -> power.trainEntered(b, off + BlockPower.RUN_ON_MS * ms));
        assertTrue(power.isPowerOffOrSettling(b), "it may have run on");
        ThreadingUtil.runOnLayout(() -> power.trainEntered(own, off + (BlockPower.RUN_ON_MS + 1) * ms));
        assertTrue(power.isPowerOffOrSettling(own), "a Block's own power sensor is believed");
        assertTrue(power.isPowerOffOrSettling(b));
        ThreadingUtil.runOnLayout(() -> power.trainEntered(b, off + (BlockPower.RUN_ON_MS + 1) * ms));
        assertFalse(power.isPowerOffOrSettling(b), "too long after to be running on");
        assertTrue(power.isPowerOffOrSettling(own));
        power.dispose();
    }

    @Test
    public void testCutsByPowerSensor() throws JmriException {
        JUnitUtil.initDebugPowerManager();
        InstanceManager.getDefault(PowerManager.class).setPower(PowerManager.ON);
        Block b = blocks.provideBlock("IB1");
        Block other = blocks.provideBlock("IB2");
        Sensor s = sensors.provideSensor("IS1");
        s.setKnownState(Sensor.ACTIVE);
        BlockPower power = new BlockPower();
        power.setPowerSensor(b, "IS1", false);
        JUnitUtil.waitFor(() -> power.getPower(other) == BlockPower.State.POWERED, "the layout's power settled");
        assertTrue(power.getCuts(b).isEmpty());

        s.setKnownState(Sensor.INACTIVE);
        assertTrue(power.isPowerOffOrSettling(b));
        assertFalse(power.isPowerOffOrSettling(other), "only the Block with the sensor");
        assertEquals(1, power.getCuts(b).size());
        assertTrue(power.getCuts(other).isEmpty());

        s.setKnownState(Sensor.ACTIVE);
        assertTrue(power.isPowerOffOrSettling(b), "powered again, detection settling");
        JUnitUtil.waitFor(() -> !power.isPowerOffOrSettling(b), "settled");
        assertEquals(1, power.getCuts(b).size());
        power.dispose();
    }

    /** Asked on one thread while the sensor changes on another: each time off is counted once. */
    @Test
    public void testCutsAskedForAsTheSensorChanges() throws JmriException {
        Block b = blocks.provideBlock("IB1");
        Sensor s = sensors.provideSensor("IS1");
        s.setKnownState(Sensor.ACTIVE);
        new BlockPower().setPowerSensor(b, "IS1", false);
        java.util.concurrent.atomic.AtomicReference<BlockPower> asked =
                new java.util.concurrent.atomic.AtomicReference<>(new BlockPower());
        Thread asking = ThreadingUtil.newThread(() -> {
            for (BlockPower power = asked.get(); power != null; power = asked.get()) {
                power.getCuts(b);
            }
        }, "asking");
        asking.start();
        List<Integer> counted = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            BlockPower power = new BlockPower();
            asked.getAndSet(power).dispose();
            for (int j = 0; j < 10; j++) {
                s.setKnownState(Sensor.INACTIVE);
                power.getCuts(b);
                s.setKnownState(Sensor.ACTIVE);
                power.getCuts(b);
            }
            counted.add(power.getCuts(b).size());
        }
        asked.getAndSet(null).dispose();
        JUnitUtil.waitFor(() -> !asking.isAlive(), "ended");
        assertEquals(java.util.Collections.nCopies(200, 10), counted, "ten times off, each time");
    }

    /** A connection with power, and throttles if given. */
    private static PowerManager connection(String prefix, ThrottleManager throttles) {
        InternalSystemConnectionMemo memo = new InternalSystemConnectionMemo(prefix, "Connection " + prefix, false);
        PowerManager pm = new PowerManagerScaffold();
        InstanceManager.store(pm, PowerManager.class);
        memo.store(pm, PowerManager.class);
        if (throttles != null) {
            memo.store(throttles, ThrottleManager.class);
        }
        memo.register();
        return pm;
    }

    @Test
    public void testSeveralConnections() throws JmriException {
        SystemConnectionMemo internal = InstanceManager.getDefault(InternalSystemConnectionMemo.class);
        ThrottleManager throttles = new DebugThrottleManager(internal);
        PowerManager trains = connection("X", throttles);
        PowerManager accessories = connection("Y", null);
        InstanceManager.setDefault(ThrottleManager.class, throttles);
        Block b = blocks.provideBlock("IB1");
        BlockPower power = new BlockPower();

        accessories.setPower(PowerManager.OFF);
        trains.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.POWERED,
                "judged by the connection whose throttles run the trains");
        assertTrue(power.getCuts(b).isEmpty());
        trains.setPower(PowerManager.OFF);
        JUnitUtil.waitFor(() -> power.getPower(b) == BlockPower.State.UNPOWERED, "off");

        // throttles of no connection with a power manager: any one off counts, as before
        InstanceManager.setDefault(ThrottleManager.class, new DebugThrottleManager(internal));
        trains.setPower(PowerManager.ON);
        JUnitUtil.waitFor(() -> power.getReason(b).contains("off"), "the other one is off");
        assertEquals(BlockPower.State.UNPOWERED, power.getPower(b));
        power.dispose();
    }

    @Test
    public void testABlockMadeLaterIsWatched() throws JmriException {
        Sensor s = sensors.provideSensor("IS2");
        BlockPower power = new BlockPower();
        Block later = blocks.provideBlock("IB9");
        later.setProperty(BlockPower.POWER_SENSOR_KEY, "IS2"); // as a panel file sets it
        ThreadingUtil.runOnLayout(() -> { }); // BlockPower has taken in the new Block
        List<Object> changes = new CopyOnWriteArrayList<>();
        power.addPropertyChangeListener(BlockPower.PROPERTY_POWER, e -> changes.add(e.getNewValue()));
        s.setKnownState(Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> changes.contains(later), "a Block made after BlockPower is watched");
        power.dispose();
    }

    @Test
    public void testPowerSensorStoredAndLoaded() throws JmriException {
        JUnitUtil.initConfigureManager();
        Block b = blocks.provideBlock("IB1");
        Sensor s = sensors.provideSensor("IS3");
        s.setUserName("District 3 trip");
        blocks.provideBlock("IB2"); // left alone
        BlockPower power = new BlockPower();
        power.setPowerSensor(b, "District 3 trip", true);
        assertEquals("IS3", b.getProperty(BlockPower.POWER_SENSOR_KEY), "kept by system name");
        Element stored = new BlockManagerXml().store(blocks);
        power.dispose();

        JUnitUtil.resetInstanceManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS3");
        new BlockManagerXml().load(stored, null);
        Block loaded = Objects.requireNonNull(InstanceManager.getDefault(BlockManager.class).getBlock("IB1"));
        Block other = Objects.requireNonNull(InstanceManager.getDefault(BlockManager.class).getBlock("IB2"));
        BlockPower loadedPower = InstanceManager.getDefault(BlockPower.class);
        assertEquals("IS3", Objects.requireNonNull(loadedPower.getPowerSensor(loaded)).getSystemName());
        assertTrue(loadedPower.isPowerSensorInverted(loaded));
        assertNull(loadedPower.getPowerSensor(other));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        blocks = InstanceManager.getDefault(BlockManager.class);
        sensors = InstanceManager.getDefault(SensorManager.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
