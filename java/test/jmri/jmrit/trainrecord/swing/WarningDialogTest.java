package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.TrainTrackingWarnings;
import jmri.jmrit.trainrecord.TrainTrackingWarnings.Warning;
import jmri.util.JUnitUtil;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JLabelOperator;
import org.netbeans.jemmy.operators.JTableOperator;

/**
 * A window opens by itself only for a stalled or lost train, and not when that
 * is turned off in Preferences &gt; Messages. Occupancy that no train explains
 * opens no window: the Warnings window lists it, and its "Nothing: Detector
 * Stuck" marks the detector untrusted, to be trusted again there.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class WarningDialogTest {

    @Test
    public void testWhichWarningsOpenAWindow() {
        Block b = new Block("IB1", "A");
        jmri.TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1");
        Warning unexplained = new Warning(Warning.Kind.UNEXPLAINED, b, null);
        Warning stalled = new Warning(Warning.Kind.STALLED, b, r);
        Warning lost = new Warning(Warning.Kind.LOST, b, r);

        assertFalse(WarningDialog.opensWindow(unexplained), "unexplained occupancy: listed, no window");
        assertFalse(WarningDialog.opensWindow(stalled), "stalled: no window unless turned on");
        assertFalse(WarningDialog.opensWindow(lost), "lost: no window unless turned on");

        UserPreferencesManager p = InstanceManager.getDefault(UserPreferencesManager.class);
        p.setPreferenceState(WarningDialog.Preferences.class.getName(), WarningDialog.SHOW_WINDOWS, true);
        assertTrue(WarningDialog.opensWindow(stalled), "stalled: a window once turned on");
        assertTrue(WarningDialog.opensWindow(lost), "lost: a window once turned on");
        assertTrue(WarningDialog.opensWindow(Warning.late("T1", r, b, 10, () -> null)), "late: a window once turned on");
        assertFalse(WarningDialog.opensWindow(unexplained), "unexplained occupancy: still no window");

        p.setPreferenceState(WarningDialog.Preferences.class.getName(), WarningDialog.SHOW_WINDOWS, false);
        assertFalse(WarningDialog.opensWindow(stalled), "stalled: no window once turned off again");
    }

    @Test
    public void testPreferenceNamedInMessages() {
        UserPreferencesManager p = InstanceManager.getDefault(UserPreferencesManager.class);
        new WarningDialog.Preferences().setMessagePreferencesDetails();
        assertEquals(Bundle.getMessage("WarningPreferences"), new WarningDialog.Preferences().getClassDescription());
        assertEquals(Bundle.getMessage("WarningShowWindows"),
                p.getPreferenceItemDescription(WarningDialog.Preferences.class.getName(), WarningDialog.SHOW_WINDOWS));
    }

    @Test
    @DisabledIfHeadless
    public void testUnexplainedListedAndDetectorStuckThere() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block a = new Block("IB1", "A");
        Block far = new Block("IB2", "B7 Goods Loop");
        a.setSensor(sm.provideSensor("IS1").getSystemName());
        far.setSensor(sm.provideSensor("IS2").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(far);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        WarningDialog.start();
        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            manager.newRecord("T1").place(List.of(a), false);
            sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE);
        });
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "an unexplained occupancy warning");
        // the window, if any, is opened from the GUI queue after the warning is added: let that queue run first
        ThreadingUtil.runOnGUI(() -> {
        });
        ThreadingUtil.runOnGUI(() -> {
        });
        assertNull(JmriJFrame.getFrame(Bundle.getMessage("WarningDialogTitle")), "no window opened by itself");

        ThreadingUtil.runOnGUI(() -> new WarningsFrame.Action().actionPerformed(null));
        JFrameOperator frame = new JFrameOperator(Bundle.getMessage("WarningsTitle"));
        JTableOperator listed = new JTableOperator(frame, 0);
        JUnitUtil.waitFor(() -> listed.getRowCount() == 1, "listed in the Warnings window");
        listed.selectCell(0, 0);
        new JButtonOperator(frame, Bundle.getMessage("WarningDetectorStuck")).doClick();
        JUnitUtil.waitFor(() -> manager.isUntrusted(far), "marked untrusted");

        JTableOperator untrusted = new JTableOperator(frame, 1);
        JUnitUtil.waitFor(() -> untrusted.getRowCount() == 1, "listed as untrusted");
        untrusted.selectCell(0, 0);
        new JButtonOperator(frame, Bundle.getMessage("WarningsTrustAgain")).doClick();
        JUnitUtil.waitFor(() -> !manager.isUntrusted(far), "trusted again");
        assertTrue(manager.getUntrusted().isEmpty());
        JUnitUtil.dispose(frame.getWindow());
    }

    /**
     * With windows turned on, a stalled train opens one by itself; opening it
     * again brings the same window forward; "Show Me" opens the Block; it
     * closes when the train is found. An unexplained occupancy's window marks
     * the detector stuck, and "Later" closes a window.
     */
    @Test
    @DisabledIfHeadless
    public void testWindowOpensAndCloses() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block a = new Block("IB1", "A");
        Block far = new Block("IB2", "B7 Goods Loop");
        a.setSensor(sm.provideSensor("IS1").getSystemName());
        far.setSensor(sm.provideSensor("IS2").getSystemName());
        InstanceManager.getDefault(jmri.BlockManager.class).register(a);
        InstanceManager.getDefault(jmri.BlockManager.class).register(far);
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setPreferenceState(WarningDialog.Preferences.class.getName(), WarningDialog.SHOW_WINDOWS, true);
        WarningDialog.start();
        jmri.TrainRecord r = ThreadingUtil.runOnGUIwithReturn(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            jmri.TrainRecord t = manager.newRecord("T1");
            t.place(List.of(a), false);
            manager.reportOverdue(t, a, true);
            return t;
        });
        JUnitUtil.waitFor(() -> !warnings.getWarnings().isEmpty(), "warning: " + r.getConfidence());
        // Find the window by its warning, not by its title: getFrame(title) returns the first frame of that title, and
        // in a long test run that may not be this one. A JmriJFrame joins the frame list in its constructor, before
        // WarningDialog's own constructor has set its warning, so look only at shown windows, on the GUI thread,
        // which opened them. If it fails, the message says what the warnings and windows were.
        JUnitUtil.waitFor(() -> stalledWindow(r) != null, () -> "the stalled train's window opened by itself; " + state(warnings));
        WarningDialog d = stalledWindow(r);
        assertEquals(Warning.Kind.STALLED, d.getWarning().getKind());
        assertSame(d, ThreadingUtil.runOnGUIwithReturn(() -> WarningDialog.open(d.getWarning())), "the same window");

        JFrameOperator op = new JFrameOperator(d);
        new JButtonOperator(op, Bundle.getMessage("WarningShowMe")).doClick();
        JFrameOperator block = new JFrameOperator(Bundle.getMessage("BlockDialogTitle",
                a.getDisplayName(jmri.NamedBean.DisplayOptions.USERNAME_SYSTEMNAME)));
        JUnitUtil.dispose(block.getWindow());

        ThreadingUtil.runOnGUI(() -> r.place(List.of(a), true));
        JUnitUtil.waitFor(() -> !d.isDisplayable(), "closed once the train is found");

        ThreadingUtil.runOnLayout(() -> sm.provideSensor("IS2").setCommandedState(Sensor.ACTIVE));
        JUnitUtil.waitFor(() -> warnings.getWarnings().size() == 1, "an unexplained occupancy warning");
        WarningDialog u = ThreadingUtil.runOnGUIwithReturn(() -> WarningDialog.open(warnings.getWarnings().get(0)));
        new JButtonOperator(new JFrameOperator(u), Bundle.getMessage("WarningDetectorStuck")).doClick();
        JUnitUtil.waitFor(() -> manager.isUntrusted(far), "marked untrusted");
        assertFalse(u.isDisplayable(), "and closed");

        WarningDialog later = ThreadingUtil.runOnGUIwithReturn(
                () -> WarningDialog.open(new Warning(Warning.Kind.LOST, a, r)));
        new JButtonOperator(new JFrameOperator(later), Bundle.getMessage("WarningLater")).doClick();
        JUnitUtil.waitFor(() -> !later.isDisplayable(), "Later closes it");
    }

    /**
     * A late train's warning is listed and has a window; both say where it
     * is now, the list keeping what is selected; "Later" leaves it listed.
     */
    @Test
    @DisabledIfHeadless
    public void testLateTrain() {
        Block a = new Block("IB1", "A");
        TrainTrackingWarnings warnings = InstanceManager.getDefault(TrainTrackingWarnings.class);
        String[] waitingFor = {null};
        Warning late = Warning.late("T1", null, a, 10, () -> waitingFor[0]);
        ThreadingUtil.runOnGUI(() -> warnings.addLate(late));
        ThreadingUtil.runOnGUI(() -> new WarningsFrame.Action().actionPerformed(null));
        JFrameOperator frame = new JFrameOperator(Bundle.getMessage("WarningsTitle"));
        JTableOperator listed = new JTableOperator(frame, 0);
        JUnitUtil.waitFor(() -> listed.getRowCount() == 1, "listed");
        listed.selectCell(0, 0);
        WarningDialog d = ThreadingUtil.runOnGUIwithReturn(() -> WarningDialog.open(late));
        JFrameOperator window = new JFrameOperator(d);
        new JLabelOperator(window, "Train late: T1, given 10 min, now in A");

        waitingFor[0] = "turnout LT5";
        ThreadingUtil.runOnGUI(warnings::lateChanged);
        new JLabelOperator(window, "Train late: T1, given 10 min, now in A, waiting for turnout LT5");
        assertEquals(late.getTitle(), listed.getValueAt(0, 1));
        assertEquals(0, listed.getSelectedRow(), "still selected");

        new JButtonOperator(window, Bundle.getMessage("WarningLater")).doClick();
        JUnitUtil.waitFor(() -> !d.isDisplayable(), "Later closes it");
        assertEquals(1, listed.getRowCount(), "and leaves it listed");
        ThreadingUtil.runOnGUI(() -> warnings.removeLate(late));
        JUnitUtil.waitFor(() -> listed.getRowCount() == 0, "gone when it arrives");
        JUnitUtil.dispose(frame.getWindow());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    /**
     * @param r the train
     * @return the shown window for a stalled-train warning about it, or null
     */
    private static WarningDialog stalledWindow(jmri.TrainRecord r) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            for (WarningDialog w : JmriJFrame.getFrameList(WarningDialog.class)) {
                if (w.isVisible() && w.getWarning().getKind() == Warning.Kind.STALLED && w.getWarning().getRecord() == r) {
                    return w;
                }
            }
            return null;
        });
    }

    /**
     * @param warnings the warnings
     * @return the warnings and the warning windows, for a failure message
     */
    private static String state(TrainTrackingWarnings warnings) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            StringBuilder b = new StringBuilder("warnings:");
            for (Warning w : warnings.getWarnings()) {
                b.append(' ').append(w.getKind()).append(" opensWindow=").append(WarningDialog.opensWindow(w));
            }
            b.append("; windows titled ").append(Bundle.getMessage("WarningDialogTitle")).append(':');
            for (JmriJFrame f : JmriJFrame.getFrameList()) {
                if (Bundle.getMessage("WarningDialogTitle").equals(f.getTitle())) {
                    b.append(' ').append(f.getClass().getSimpleName())
                            .append(f instanceof WarningDialog ? " " + ((WarningDialog) f).getWarning().getKind() : "")
                            .append(f.isVisible() ? " shown" : " not shown")
                            .append(f.isDisplayable() ? "" : " disposed");
                }
            }
            return b.toString();
        });
    }
}
