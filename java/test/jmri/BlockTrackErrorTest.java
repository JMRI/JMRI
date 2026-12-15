package jmri;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jmri.configurexml.BlockManagerXml;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

/**
 * Tests for {@link BlockTrackError}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockTrackErrorTest {

    private BlockManager blocks;
    private SensorManager sensors;

    @Test
    public void testErrorSensor() throws JmriException {
        Block b = blocks.provideBlock("IB1");
        Sensor s = sensors.provideSensor("IS1");
        BlockTrackError errors = new BlockTrackError();
        List<Object> changes = new ArrayList<>();
        errors.addPropertyChangeListener(BlockTrackError.PROPERTY_TRACK_ERROR, e -> changes.add(e.getNewValue()));

        assertFalse(errors.isTrackError(b), "no error sensor, no error");
        assertEquals("", errors.getReason(b));

        errors.setErrorSensor(b, "IS1");
        assertSame(s, errors.getErrorSensor(b));
        JUnitUtil.waitFor(() -> changes.contains(b), "setting the sensor fires for its Block");
        changes.clear();

        s.setKnownState(Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> changes.contains(b), "the sensor's change fires for its Block");
        assertTrue(errors.isTrackError(b));
        assertTrue(errors.getReason(b).contains("IS1"), errors.getReason(b));
        s.setKnownState(Sensor.INACTIVE);
        assertFalse(errors.isTrackError(b));

        errors.setErrorSensor(b, "");
        assertNull(errors.getErrorSensor(b));
        assertNull(b.getProperty(BlockTrackError.ERROR_SENSOR_KEY), "nothing left on the Block");
        errors.dispose();
    }

    @Test
    public void testOneSensorForTwoBlocks() throws JmriException {
        Block b1 = blocks.provideBlock("IB1");
        Block b2 = blocks.provideBlock("IB2");
        Sensor s = sensors.provideSensor("IS1");
        BlockTrackError errors = new BlockTrackError();
        errors.setErrorSensor(b1, "IS1");
        errors.setErrorSensor(b2, "IS1");
        jmri.util.ThreadingUtil.runOnLayout(() -> { }); // the changes of setting them have been passed on
        List<Object> changes = new ArrayList<>();
        errors.addPropertyChangeListener(BlockTrackError.PROPERTY_TRACK_ERROR, e -> changes.add(e.getNewValue()));
        s.setKnownState(Sensor.ACTIVE);
        JUnitUtil.waitFor(() -> changes.contains(b1) && changes.contains(b2), "both Blocks told");
        assertEquals(2, changes.size(), "each once");
        errors.setErrorSensor(b1, null);
        jmri.util.ThreadingUtil.runOnLayout(() -> { });
        changes.clear();
        s.setKnownState(Sensor.INACTIVE);
        JUnitUtil.waitFor(() -> changes.contains(b2), "the Block still using it is told");
        assertFalse(changes.contains(b1), "the other no longer");
        errors.dispose();
    }

    @Test
    public void testErrorSensorStoredAndLoaded() throws JmriException {
        JUnitUtil.initConfigureManager();
        Block b = blocks.provideBlock("IB1");
        sensors.provideSensor("IS3").setUserName("Short detector 3");
        BlockTrackError errors = new BlockTrackError();
        errors.setErrorSensor(b, "Short detector 3");
        assertEquals("IS3", b.getProperty(BlockTrackError.ERROR_SENSOR_KEY), "kept by system name");
        Element stored = new BlockManagerXml().store(blocks);
        errors.dispose();

        JUnitUtil.resetInstanceManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        InstanceManager.getDefault(SensorManager.class).provideSensor("IS3");
        new BlockManagerXml().load(stored, null);
        Block loaded = Objects.requireNonNull(InstanceManager.getDefault(BlockManager.class).getBlock("IB1"));
        assertEquals("IS3", Objects.requireNonNull(
                InstanceManager.getDefault(BlockTrackError.class).getErrorSensor(loaded)).getSystemName());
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
