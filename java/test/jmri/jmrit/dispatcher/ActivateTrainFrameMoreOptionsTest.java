package jmri.jmrit.dispatcher;

import java.awt.Component;
import java.awt.Container;
import java.util.EnumSet;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JTextField;

import jmri.InstanceManager;
import jmri.SignalMastLogicManager;
import jmri.SignalMastManager;
import jmri.configurexml.ConfigXmlManager;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.logix.WarrantPreferences;
import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.swing.RosterEntryComboBox;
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

    @Test
    @DisabledIfHeadless
    public void testBrakeFunctionAtStopsIsAMoreOptionNeedingNoSpeedProfile() {
        JRadioButtonOperator user = new JRadioButtonOperator(newTrain, Bundle.getMessage("TrainsFromUser"));
        user.doClick();
        user.getQueueTool().waitEmpty();
        Component brake = box(Bundle.getMessage("BrakeFunctionAtStopsLabel"));
        click(Bundle.getMessage("AutoRun"));
        assertFalse(gui(brake::isShowing), "hidden until More Options is asked for");
        click(Bundle.getMessage("MoreOptionsLabel"));
        assertTrue(gui(brake::isShowing), "shown with the other options");
        assertTrue(gui(brake::isEnabled), "doesn't need a speed profile");
        assertFalse(gui(((javax.swing.JCheckBox) brake)::isSelected), "off unless checked");
        assertEquals(gui(() -> box(Bundle.getMessage("MomentumBrakingLabel")).getLocationOnScreen().x),
                gui(() -> brake.getLocationOnScreen().x), "in the options' column");
    }

    @Test
    @DisabledIfHeadless
    public void testFunctionsOffAtStartOfferedFromRoles() {
        RosterEntry sound = loco("Sound Loco", 44);
        sound.setFunctionRoles(9, EnumSet.of(FunctionRole.DRIVE_HOLD));
        sound.setFunctionRoles(4, EnumSet.of(FunctionRole.BRAKE));
        sound.setFunctionRoles(2, EnumSet.of(FunctionRole.LOAD)); // not one turned off at start
        RosterEntry other = loco("Other Loco", 45);
        other.setFunctionRoles(7, EnumSet.of(FunctionRole.MOMENTUM_OFF));
        RosterEntry plain = loco("Plain Loco", 46);

        new JRadioButtonOperator(newTrain, Bundle.getMessage("TrainsFromRoster")).doClick();
        click(Bundle.getMessage("AutoRun"));
        RosterEntryComboBox locos = gui(() -> find(newTrain.getContentPane(), RosterEntryComboBox.class, c -> true));
        assertNotNull(locos, "the roster's locos");

        choose(locos, sound);
        // the field is only found once shown: More Options opens so the user sees what was offered
        JTextField field = (JTextField) gui(new JLabelOperator(newTrain,
                Bundle.getMessage("FunctionsOffAtStartLabel"))::getLabelFor);
        assertEquals("4, 9", gui(field::getText), "brake and drive hold offered");
        choose(locos, other);
        assertEquals("7", gui(field::getText), "another loco's replace what was offered");
        choose(locos, plain);
        assertEquals("", gui(field::getText), "a loco with no roles offers none");

        ThreadingUtil.runOnGUI(() -> field.setText("12"));
        choose(locos, sound);
        assertEquals("12", gui(field::getText), "what the user typed is kept");
    }

    // the window shows the minutes a train is given, 0 unless set, and gives them to its train information
    @Test
    @DisabledIfHeadless
    public void testWarnIfLate() throws ReflectiveOperationException {
        javax.swing.JSpinner minutes = (javax.swing.JSpinner) gui(new JLabelOperator(newTrain,
                Bundle.getMessage("WarnIfLateLabel"))::getLabelFor);
        assertTrue(gui(minutes::isShowing), "for any train, run automatically or not");
        assertEquals(0, gui(minutes::getValue), "never, unless set");

        ActivateTrainFrame frame = InstanceManager.getDefault(DispatcherFrame.class).getActiveTrainFrame();
        java.lang.reflect.Method show = ActivateTrainFrame.class.getDeclaredMethod("trainInfoToDialog", TrainInfo.class);
        java.lang.reflect.Method read = ActivateTrainFrame.class.getDeclaredMethod("dialogToTrainInfo", TrainInfo.class);
        show.setAccessible(true);
        read.setAccessible(true);
        TrainInfo info = new TrainInfo();
        info.setTrainFromUser(true);
        info.setTrainFromRoster(false);
        info.setTrainUserName("T1");
        info.setTransitName(InstanceManager.getDefault(jmri.TransitManager.class).getNamedBeanSet().first().getDisplayName());
        info.setWarnIfLateMinutes(25);
        TrainInfo entered = new TrainInfo();
        ThreadingUtil.runOnGUI(() -> {
            assertDoesNotThrow(() -> show.invoke(frame, info));
            assertEquals(25, minutes.getValue());
            minutes.setValue(30);
            assertDoesNotThrow(() -> read.invoke(frame, entered));
        });
        assertEquals(30, entered.getWarnIfLateMinutes());
    }

    private static RosterEntry loco(String id, int address) {
        RosterEntry re = new RosterEntry(id + ".xml");
        re.setId(id);
        re.setDccAddress(Integer.toString(address));
        Roster.getDefault().addEntry(re);
        return re;
    }

    private static void choose(RosterEntryComboBox locos, RosterEntry re) {
        ThreadingUtil.runOnGUI(() -> locos.setSelectedItem(re));
        new org.netbeans.jemmy.QueueTool().waitEmpty();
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
