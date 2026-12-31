package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.InstanceManager;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Train Tracking menu's check box for holding Blocks a train may still
 * be in.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class HoldBlocksMenuItemTest {

    @Test
    public void testShowsAndChangesTheSetting() {
        HoldBlocksMenuItem item = ThreadingUtil.runOnGUIwithReturn(() -> new HoldBlocksMenuItem());
        assertFalse(InstanceManager.containsDefault(TrainHolds.class), "making the menu starts no holding");
        assertEquals(Bundle.getMessage("MenuItemHoldBlocks"), item.getText());
        assertFalse(item.isSelected(), "off unless turned on");

        ThreadingUtil.runOnGUI(() -> item.doClick());
        TrainHolds holds = InstanceManager.getDefault(TrainHolds.class);
        assertTrue(holds.isEnabled(), "checked: turned on");

        ThreadingUtil.runOnGUI(() -> item.doClick());
        assertFalse(holds.isEnabled(), "unchecked: turned off");

        // turned on elsewhere: the check box follows
        ThreadingUtil.runOnLayout(() -> holds.setEnabled(true));
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(item::isSelected), "follows the setting");
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> new HoldBlocksMenuItem().isSelected()),
                "a new check box shows the setting");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDefaultUserMessagePreferences();
    }

    @AfterEach
    public void tearDown() {
        if (InstanceManager.containsDefault(TrainHolds.class)) {
            InstanceManager.getDefault(TrainHolds.class).dispose();
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
