package jmri.jmrit.dispatcher;

import java.awt.Component;
import java.awt.Container;

import javax.swing.JCheckBox;
import javax.swing.JLabel;

import jmri.InstanceManager;
import jmri.SignalMastLogicManager;
import jmri.SignalMastManager;
import jmri.configurexml.ConfigXmlManager;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JCheckBoxOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JLabelOperator;
import org.netbeans.jemmy.operators.JRadioButtonOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The New Train window's More Starting and Stopping Options: shown only for
 * an automatic train, and only when asked for, one option per line.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ActivateTrainFrameMoreOptionsTest {

    private JFrameOperator dispatcherWindow;
    private JFrameOperator newTrain;

    @Test
    @DisabledIfHeadless
    public void testOptionsShownOnlyWhenAskedFor() {
        Component momentum = box(Bundle.getMessage("MomentumBrakingLabel"));
        Component reckon = box(Bundle.getMessage("ReckonInBlockLabel"));
        Component startDelay = box(Bundle.getMessage("AllowStartDelayLabel"));
        Component more = box(Bundle.getMessage("MoreOptionsLabel"));
        Component stopByDistance = gui(() -> find(newTrain.getContentPane(), JLabel.class,
                l -> Bundle.getMessage("StopByDistanceLabel").equals(l.getText())));
        assertNotNull(stopByDistance, "Stop by distance label");

        assertFalse(gui(stopByDistance::isShowing), "Stop by distance hidden for a train not run automatically");
        assertFalse(gui(more::isShowing), "More Options hidden for a train not run automatically");
        assertFalse(gui(momentum::isShowing), "extra options hidden for a train not run automatically");

        click(Bundle.getMessage("AutoRun"));
        assertTrue(gui(stopByDistance::isShowing), "Stop by distance shown for an automatic train");
        assertTrue(gui(more::isShowing), "More Options offered for an automatic train");
        assertFalse(gui(momentum::isShowing), "extra options hidden until asked for");

        click(Bundle.getMessage("MoreOptionsLabel"));
        assertTrue(gui(momentum::isShowing), "extra options shown when asked for");
        assertEquals(gui(() -> momentum.getLocationOnScreen().x), gui(() -> reckon.getLocationOnScreen().x), "options in one column");
        assertEquals(gui(() -> momentum.getLocationOnScreen().x), gui(() -> startDelay.getLocationOnScreen().x), "options in one column");
        assertTrue(gui(() -> momentum.getLocationOnScreen().y) < gui(() -> reckon.getLocationOnScreen().y), "one option per line");
        assertTrue(gui(() -> reckon.getLocationOnScreen().y) < gui(() -> startDelay.getLocationOnScreen().y), "one option per line");

        click(Bundle.getMessage("MoreOptionsLabel"));
        assertFalse(gui(momentum::isShowing), "extra options hidden again");
    }

    @Test
    @DisabledIfHeadless
    public void testFunctionsOffAtStartNeedsNoSpeedProfile() {
        // a train entered by the user has no roster entry, so no speed profile
        JRadioButtonOperator user = new JRadioButtonOperator(newTrain, Bundle.getMessage("TrainsFromUser"));
        user.doClick();
        user.getQueueTool().waitEmpty();
        click(Bundle.getMessage("AutoRun"));
        click(Bundle.getMessage("MoreOptionsLabel"));
        Component field = gui(new JLabelOperator(newTrain, Bundle.getMessage("FunctionsOffAtStartLabel"))::getLabelFor);
        assertNotNull(field, "Functions Off at Start has its field");
        assertTrue(gui(field::isEnabled), "Functions Off at Start doesn't need a speed profile");
        assertFalse(gui(box(Bundle.getMessage("MomentumBrakingLabel"))::isEnabled),
                "momentum braking still needs a speed profile");
    }

    private static <T> T gui(java.util.function.Supplier<T> value) {
        return ThreadingUtil.runOnGUIwithReturn(value::get);
    }

    // found shown or not: Jemmy's operators find only components that are showing
    private JCheckBox box(String text) {
        JCheckBox box = gui(() -> find(newTrain.getContentPane(), JCheckBox.class, b -> text.equals(b.getText())));
        assertNotNull(box, text);
        return box;
    }

    private static <T extends Component> T find(Container c, Class<T> type, java.util.function.Predicate<T> test) {
        for (Component child : c.getComponents()) {
            if (type.isInstance(child) && test.test(type.cast(child))) {
                return type.cast(child);
            }
            if (child instanceof Container) {
                T found = find((Container) child, type, test);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void click(String text) {
        JCheckBoxOperator box = new JCheckBoxOperator(newTrain, text);
        box.doClick();
        box.getQueueTool().waitEmpty();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDebugThrottleManager();
        JUnitUtil.initRosterConfigManager();
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        ConfigXmlManager cm = new ConfigXmlManager();
        java.io.File f = new java.io.File("java/test/jmri/jmrit/dispatcher/DispatcherSMLLayout.xml");
        assertDoesNotThrow(() -> cm.load(f));
        InstanceManager.getDefault(LayoutBlockManager.class).initializeLayoutBlockPaths();
        JUnitUtil.waitFor(() -> InstanceManager.getDefault(LayoutBlockManager.class).routingStablised(),
                "Routing Stabilised");
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/TestTrainDispatcherOptions.xml");
        InstanceManager.getDefault(DispatcherFrame.class).setAutoAllocate(false);
        WarrantPreferences.getDefault().setShutdown(WarrantPreferences.Shutdown.NO_MERGE);
        dispatcherWindow = new JFrameOperator(Bundle.getMessage("TitleDispatcher"));
        JButtonOperator jbo = new JButtonOperator(dispatcherWindow, Bundle.getMessage("InitiateTrain") + "...");
        jbo.doClick();
        jbo.getQueueTool().waitEmpty();
        newTrain = new JFrameOperator(Bundle.getMessage("AddTrainTitle"));
    }

    @AfterEach
    public void tearDown() {
        if (newTrain != null) {
            JButtonOperator cancel = new JButtonOperator(newTrain, Bundle.getMessage("ButtonCancel"));
            cancel.doClick();
            cancel.getQueueTool().waitEmpty();
            newTrain = null;
        }
        if (dispatcherWindow != null) {
            JUnitUtil.dispose(dispatcherWindow.getWindow());
            dispatcherWindow.waitClosed();
            dispatcherWindow = null;
        }
        JUnitUtil.closeAllPanels();
        InstanceManager.getDefault(SignalMastManager.class).dispose();
        InstanceManager.getDefault(SignalMastLogicManager.class).dispose();
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
