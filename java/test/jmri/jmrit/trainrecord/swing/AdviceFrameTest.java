package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.jmrit.trainrecord.TrainTrackingAdvice;
import jmri.util.JUnitUtil;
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
 * The Advice window lists train tracking's advice, dismisses it, and says
 * when advice is turned off.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class AdviceFrameTest {

    @Test
    public void testListAndDismiss() {
        TrainTrackingAdvice advice = InstanceManager.getDefault(TrainTrackingAdvice.class);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("60009 Mail");
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(1500.0, false));
        assertEquals(1, advice.getAdvice().size());

        new AdviceFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("AdviceTitle"));
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == 1, "the advice listed");
        assertTrue(table.getValueAt(0, 0).toString().startsWith("60009 Mail: "));

        table.selectCell(0, 0);
        new JButtonOperator(f, Bundle.getMessage("AdviceDismiss")).doClick();
        JUnitUtil.waitFor(() -> table.getRowCount() == 0, "dismissed");
        assertTrue(advice.getAdvice().isEmpty());
        JUnitUtil.dispose(f.getWindow());
    }

    @Test
    public void testTurnedOff() {
        InstanceManager.getDefault(UserPreferencesManager.class).setPreferenceState(
                TrainTrackingAdvice.Preferences.class.getName(), TrainTrackingAdvice.HIDE_ADVICE, true);
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("60009 Mail");
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(1500.0, false));

        new AdviceFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("AdviceTitle"));
        JLabelOperator off = new JLabelOperator(f, Bundle.getMessage("AdviceOff"));
        JUnitUtil.waitFor(() -> off.isVisible(), "says it is off");
        assertEquals(0, new JTableOperator(f).getRowCount(), "nothing listed");
        JUnitUtil.dispose(f.getWindow());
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
}
