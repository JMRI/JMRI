package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.beans.PropertyVetoException;
import java.beans.VetoableChangeListener;
import java.util.Objects;

import javax.swing.JMenuItem;

import jmri.InstanceManager;
import jmri.Scale;
import jmri.ScaleManager;
import jmri.implementation.SignalSpeedMap;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * Dispatcher's Options offer the CUSTOM scale, with its ratio beside the
 * scale box.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class OptionsMenuCustomScaleTest {

    private Scale custom;
    private double customRatio;

    @Test
    public void testSetCustomRatio() {
        assertTrue(OptionsMenu.setCustomRatio(custom, 100));
        assertEquals(100, custom.getScaleRatio(), 1e-9);

        // a Timetable layout on CUSTOM may refuse a ratio
        VetoableChangeListener refuse = evt -> {
            throw new PropertyVetoException("refused", evt);
        };
        custom.addVetoableChangeListener("ScaleRatio", refuse);
        try {
            assertFalse(OptionsMenu.setCustomRatio(custom, 50));
            jmri.util.JUnitAppender.assertWarnMessageStartsWith("The ratio change for CUSTOM scale to 50.0 was rejected");
            jmri.util.JUnitAppender.assertWarnMessageStartsWith("CUSTOM scale ratio 50.0 not accepted");
        } finally {
            custom.removeVetoableChangeListener("ScaleRatio", refuse);
        }
        assertEquals(100, custom.getScaleRatio(), 1e-9, "unchanged");
    }

    @Test
    @DisabledIfHeadless
    public void testChooseCustomInOptions() {
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        OptionsMenu menu = new OptionsMenu(d);
        JFrameOperator options = open(menu);
        try {
            assertFalse(menu.customRatioSpinner.isEnabled(), "the options file's scale is G");

            ThreadingUtil.runOnGUI(() -> menu.layoutScaleBox.setSelectedItem(custom));
            assertTrue(menu.customRatioSpinner.isEnabled(), "CUSTOM chosen: its ratio may be set");
            assertEquals(customRatio, ((Number) menu.customRatioSpinner.getValue()).doubleValue(), 1e-9);
            ThreadingUtil.runOnGUI(() -> menu.customRatioSpinner.setValue(100.0));
            // with no Layout Editor panel, Apply warns about Auto Turnouts: not what this tests
            ThreadingUtil.runOnGUI(() -> menu.autoTurnoutsCheckBox.setSelected(false));
            new JButtonOperator(options, Bundle.getMessage("ButtonApply")).doClick();
            assertSame(custom, d.getScale());
            assertEquals(100, custom.getScaleRatio(), 1e-9);

            ThreadingUtil.runOnGUI(() -> menu.layoutScaleBox.setSelectedItem(ScaleManager.getScale("HO")));
            assertFalse(menu.customRatioSpinner.isEnabled(), "HO has its own ratio");
        } finally {
            ThreadingUtil.runOnGUI(() -> options.getWindow().dispose());
            JUnitUtil.dispose(d);
        }
    }

    /** The scale in Preferences > Warrants is offered while it isn't the one chosen, and set only when asked. */
    @Test
    @DisabledIfHeadless
    public void testUseTheScaleInPreferences() {
        SignalSpeedMap preferences = InstanceManager.getDefault(SignalSpeedMap.class);
        preferences.setLayoutScale(160);
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        Scale before = d.getScale();
        OptionsMenu menu = new OptionsMenu(d);
        JFrameOperator options = open(menu);
        try {
            assertEquals("G", before.getScaleName(), "from the options file");
            assertSame(before, menu.layoutScaleBox.getSelectedItem(), "nothing changes by itself");
            assertEquals("Use the Scale in Preferences: N (1:160)", menu.preferencesScaleButton.getText());
            assertTrue(menu.preferencesScaleButton.isEnabled());

            ThreadingUtil.runOnGUI(() -> menu.preferencesScaleButton.doClick());
            assertSame(ScaleManager.getScale("N"), menu.layoutScaleBox.getSelectedItem());
            assertFalse(menu.preferencesScaleButton.isEnabled(), "it is the one chosen");
            assertSame(before, d.getScale(), "not until it is applied");
            ThreadingUtil.runOnGUI(() -> menu.autoTurnoutsCheckBox.setSelected(false));
            new JButtonOperator(options, Bundle.getMessage("ButtonApply")).doClick();
            assertSame(ScaleManager.getScale("N"), d.getScale());

            // a ratio that is none of JMRI's scales is the CUSTOM one
            preferences.setLayoutScale(100);
            ThreadingUtil.runOnGUI(() -> menu.layoutScaleBox.setSelectedItem(before));
            assertEquals("Use the Scale in Preferences: 1:100", menu.preferencesScaleButton.getText());
            ThreadingUtil.runOnGUI(() -> menu.preferencesScaleButton.doClick());
            assertSame(custom, menu.layoutScaleBox.getSelectedItem());
            assertEquals(100, ((Number) menu.customRatioSpinner.getValue()).doubleValue(), 1e-9);
            assertFalse(menu.preferencesScaleButton.isEnabled());
            assertEquals(customRatio, custom.getScaleRatio(), 1e-9, "not until it is applied");
        } finally {
            ThreadingUtil.runOnGUI(() -> options.getWindow().dispose());
            JUnitUtil.dispose(d);
        }
    }

    private static JFrameOperator open(OptionsMenu menu) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (item != null && item.getText().startsWith(Bundle.getMessage("OptionWindowItem"))) {
                ThreadingUtil.runOnGUI(item::doClick);
            }
        }
        return new JFrameOperator(Bundle.getMessage("OptionWindowItem"));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initDebugThrottleManager();
        // the options the Dispatcher reads when it is created: scale G
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        custom = Objects.requireNonNull(ScaleManager.getScale("CUSTOM"));
        customRatio = custom.getScaleRatio();
    }

    @AfterEach
    public void tearDown() throws PropertyVetoException {
        // the scales are shared by every test: put CUSTOM back as it was
        custom.setScaleRatio(customRatio);
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
