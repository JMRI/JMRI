package jmri.jmrit.logixng.actions.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JPanel;

import jmri.jmrit.logixng.actions.ActionTrainTracking;
import jmri.jmrit.logixng.actions.ActionTrainTracking.Operation;
import jmri.jmrit.logixng.actions.ActionTrainTracking.TrainEnd;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Test ActionTrainTrackingSwing.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class ActionTrainTrackingSwingTest {

    /** The combo box that offers a choice. */
    private static JComboBox<?> comboOffering(Container in, Object choice) {
        List<Component> left = new ArrayList<>(List.of(in));
        while (!left.isEmpty()) {
            Component c = left.remove(0);
            if (c instanceof JComboBox && ((JComboBox<?>) c).getItemCount() > 0
                    && ((JComboBox<?>) c).getItemAt(0).getClass() == choice.getClass()) {
                return (JComboBox<?>) c;
            }
            if (c instanceof Container) {
                left.addAll(List.of(((Container) c).getComponents()));
            }
        }
        return fail("no choice of " + choice);
    }

    @Test
    public void testEndOnlyWhereItApplies() {
        ThreadingUtil.runOnGUI(() -> {
            JDialog dialog = new JDialog();
            ActionTrainTracking action = new ActionTrainTracking("IQDA1", null);
            action.getSelectEnum().setEnum(Operation.Joined);
            action.getSelectEnd().setEnum(TrainEnd.Front);
            ActionTrainTrackingSwing swing = new ActionTrainTrackingSwing(dialog);
            JPanel panel = swing.getConfigPanel(action, new JPanel());
            JComboBox<?> operation = comboOffering(panel, Operation.Joined);
            JComboBox<?> end = comboOffering(panel, TrainEnd.Front);
            assertTrue(end.isEnabled());
            assertEquals(TrainEnd.Front, end.getSelectedItem());
            operation.setSelectedItem(Operation.BlockIsEmpty);
            assertFalse(end.isEnabled(), "of no train");
            operation.setSelectedItem(Operation.TrainIsHere);
            assertFalse(end.isEnabled(), "of the whole train");
            operation.setSelectedItem(Operation.SomeUncoupled);
            assertTrue(end.isEnabled());
            end.setSelectedItem(TrainEnd.Rear);
            swing.updateObject(action);
            assertEquals(Operation.SomeUncoupled, action.getSelectEnum().getEnum());
            assertEquals(TrainEnd.Rear, action.getSelectEnd().getEnum());
            swing.dispose();
            dialog.dispose();
        });
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initLogixNGManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        jmri.jmrit.logixng.util.LogixNG_Thread.stopAllLogixNGThreads();
        JUnitUtil.tearDown();
    }
}
