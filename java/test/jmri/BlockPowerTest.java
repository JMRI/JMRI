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
        assertTrue((System.nanoTime() - on) / 1_000_000 >= BlockPower.SETTLING_MS,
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
