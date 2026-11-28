package jmri.jmrit.beantable.sensor;

import static org.junit.jupiter.api.Assertions.*;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

/**
 * Tests for SensorActivityFrame.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfSystemProperty(named = "java.awt.headless", matches = "true")
public class SensorActivityFrameTest {

    private SensorActivityFrame frame;
    private Sensor platform;

    private void set(Sensor s, int state) throws JmriException {
        s.setState(state);
        ThreadingUtil.runOnGUI(() -> { }); // let the window take the change
    }

    @Test
    public void testListsEachChange() throws JmriException {
        set(platform, Sensor.ACTIVE);
        set(platform, Sensor.INACTIVE);
        assertEquals(2, frame.getRowCount());
        String text = frame.text();
        String[] lines = text.split("\n");
        assertTrue(lines[0].contains("  Platform 1  Active"), text);
        assertTrue(lines[1].contains("  Platform 1  Inactive  Active for "), "how long it was in its old state: " + text);
    }

    @Test
    public void testNewSensorsAndFilters() throws JmriException {
        Sensor added = InstanceManager.getDefault(SensorManager.class).provideSensor("IS9");
        set(added, Sensor.ACTIVE);
        set(platform, Sensor.ACTIVE);
        assertEquals(2, frame.getRowCount(), "a Sensor added after opening is heard too");

        ThreadingUtil.runOnGUI(() -> frame.getFindField().setText("platform"));
        assertEquals(1, frame.getRowCount(), "find, any case");
        ThreadingUtil.runOnGUI(() -> frame.getInternal().doClick());
        assertEquals(0, frame.getRowCount(), "internal Sensors left out");
        ThreadingUtil.runOnGUI(() -> frame.getInternal().doClick());

        ThreadingUtil.runOnGUI(() -> {
            frame.getFindField().setText("");
            frame.getPause().doClick();
        });
        set(platform, Sensor.INACTIVE);
        assertEquals(2, frame.getRowCount(), "paused: the list stays");
        ThreadingUtil.runOnGUI(() -> frame.getPause().doClick());
        assertEquals(3, frame.getRowCount(), "but the change was recorded");

        ThreadingUtil.runOnGUI(() -> frame.clear());
        assertEquals(0, frame.getRowCount());
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        platform = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        platform.setUserName("Platform 1");
        ThreadingUtil.runOnGUI(() -> {
            frame = new SensorActivityFrame();
            frame.initComponents();
        });
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(frame);
        JUnitUtil.tearDown();
    }
}
