package jmri.jmrit.beantable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JMenu;

import jmri.InstanceManager;
import jmri.SignalMastLogicManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link TrainMayBeInMenuItem}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainMayBeInMenuItemTest {

    @Test
    public void testShowsAndChangesTheSetting() {
        SignalMastLogicManager manager = InstanceManager.getDefault(SignalMastLogicManager.class);
        ThreadingUtil.runOnGUI(() -> {
            JMenu menu = new JMenu();
            TrainMayBeInMenuItem item = new TrainMayBeInMenuItem(menu);
            menu.add(item);
            assertFalse(item.isSelected(), "off unless chosen");
            assertEquals(Bundle.getMessage("MenuItemTrainMayBeInNoEffect"), item.getText(), "no Blocks are held");
            item.doClick();
            assertTrue(manager.isTrainMayBeInOccupied());

            InstanceManager.getDefault(UserPreferencesManager.class)
                    .setSimplePreferenceState(TrainHolds.PREFERENCE_NAME, true);
            manager.setTrainMayBeInOccupied(false);
            menu.setSelected(true); // as when it opens
            assertEquals(Bundle.getMessage("MenuItemTrainMayBeIn"), item.getText());
            assertFalse(item.isSelected(), "changed elsewhere");
        });
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDefaultUserMessagePreferences();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
