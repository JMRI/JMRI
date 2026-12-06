package jmri.jmrit.beantable.sensor;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;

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
            frame.getFreeze().doClick();
        });
        set(platform, Sensor.INACTIVE);
        assertEquals(2, frame.getRowCount(), "frozen: the list stays");
        ThreadingUtil.runOnGUI(() -> frame.getFreeze().doClick());
        assertEquals(3, frame.getRowCount(), "but the change was recorded");

        ThreadingUtil.runOnGUI(() -> frame.clear());
        assertEquals(0, frame.getRowCount());
    }

    @Test
    public void testControlsAlongTheBottomAsOnTheMonitors() {
        List<String> names = new ArrayList<>();
        ThreadingUtil.runOnGUI(() -> {
            assertEquals(BorderLayout.SOUTH, ((BorderLayout) frame.getContentPane().getLayout())
                    .getConstraints(frame.getControls()), "the controls are along the bottom");
            for (Component c : frame.getControls().getComponents()) {
                names.add(((AbstractButton) c).getText());
            }
            assertSame(frame.getFreeze(), frame.getControls().getComponent(2));
        });
        assertEquals(List.of(Bundle.getMessage("SensorActivityCopy"), Bundle.getMessage("SensorActivityClear"),
                Bundle.getMessage("SensorActivityFreeze"), Bundle.getMessage("SensorActivitySaveCsv")), names,
                "named and ordered as in the communications monitor windows");
        assertEquals("Freeze screen", Bundle.getMessage("SensorActivityFreeze"));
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
