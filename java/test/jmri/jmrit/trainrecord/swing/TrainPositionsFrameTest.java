package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.trainrecord.TrainRecordsFile;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JTableOperator;

/**
 * The Train Positions window lists the trains, and confirms restored ones.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TrainPositionsFrameTest {

    @TempDir
    File dir;

    @Test
    public void testConfirmAll() {
        Block a = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        a.setUserName("Yard Road 2");
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("47012 Coal empties");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false, TrainRecord.Reason.Rule.RESTORED));
        assertEquals(Confidence.ESTIMATED, r.getConfidence());

        new TrainPositionsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("TrainPositionsTitle"));
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == 1, "the train listed");
        assertEquals("Yard Road 2", table.getValueAt(0, 1));
        assertEquals(Bundle.getMessage("TrainPositionsNotDetected"), table.getValueAt(0, 2), "its Block isn't occupied");

        new JButtonOperator(f, Bundle.getMessage("TrainPositionsConfirmAll")).doClick();
        JUnitUtil.waitFor(() -> r.getConfidence() == Confidence.CONFIRMED, "confirmed");
        JUnitUtil.dispose(f.getWindow());
    }

    private long nanos = 1_000_000_000L;

    private Block detected(String name) {
        Block b = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        b.setUserName(name);
        Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + name);
        set(s, Sensor.INACTIVE);
        b.setSensor(s.getSystemName());
        return b;
    }

    private void set(Sensor s, int state) {
        nanos += 1_000_000_000L;
        long t = nanos;
        ThreadingUtil.runOnLayout(() -> ((AbstractSensor) s).setOwnState(state, t));
    }

    private int row(JTableOperator table, String train) {
        for (int i = 0; i < table.getRowCount(); i++) {
            if (train.equals(table.getValueAt(i, 0))) {
                return i;
            }
        }
        return -1;
    }

    @Test
    public void testEachRowAndItsButtons() {
        Block yard = detected("Yard Road 2");
        Block loop = detected("Goods Loop");
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        set(yard.getSensor(), Sensor.ACTIVE);
        TrainRecord restored = manager.newRecord("47012 Coal empties");
        ThreadingUtil.runOnLayout(() -> restored.place(List.of(yard), false, TrainRecord.Reason.Rule.RESTORED));
        manager.newRecord("D7628 Parcels"); // not placed
        set(loop.getSensor(), Sensor.ACTIVE); // no train could have entered it
        JUnitUtil.waitFor(() -> manager.getUnexplained().equals(List.of(loop)), "the Goods Loop unexplained");

        new TrainPositionsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("TrainPositionsTitle"));
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == 3, "two trains and the unexplained Block");
        int r = row(table, "47012 Coal empties");
        assertEquals(Bundle.getMessage("TrainPositionsRestored"), table.getValueAt(r, 2), "its Block is occupied");
        int parcels = row(table, "D7628 Parcels");
        assertEquals(Bundle.getMessage("TrainPositionsNotPlaced"), table.getValueAt(parcels, 2));
        int none = row(table, Bundle.getMessage("TrainPositionsNoTrain"));
        assertEquals("Goods Loop", table.getValueAt(none, 1));
        assertEquals(Bundle.getMessage("TrainPositionsUnexplained"), table.getValueAt(none, 2));

        table.selectCell(r, 0);
        new JButtonOperator(f, Bundle.getMessage("TrainPositionsConfirm")).doClick();
        JUnitUtil.waitFor(() -> restored.getConfidence() == Confidence.CONFIRMED, "that train confirmed");

        table.selectCell(row(table, "47012 Coal empties"), 0);
        new JButtonOperator(f, Bundle.getMessage("TrainPositionsChange")).doClick();
        JFrameOperator dialog = new JFrameOperator(Bundle.getMessage("BlockDialogTitle",
                yard.getDisplayName(jmri.NamedBean.DisplayOptions.USERNAME_SYSTEMNAME)));
        JUnitUtil.dispose(dialog.getWindow());

        table.selectCell(row(table, "47012 Coal empties"), 0);
        new JButtonOperator(f, Bundle.getMessage("TrainPositionsRemoved")).doClick();
        JUnitUtil.waitFor(() -> !restored.isPlaced(), "taken off the layout");
        JUnitUtil.dispose(f.getWindow());
        assertFalse(restored.isPlaced());
    }

    @Test
    public void testStartupActionFactory() {
        TrainTrackingStartupActionFactory factory = new TrainTrackingStartupActionFactory();
        assertEquals(1, factory.getActionClasses().length);
        assertEquals("Open Train Positions", factory.getTitle(TrainPositionsFrame.Action.class, Locale.US));
    }

    @Test
    public void testButtonsWholeInASmallWindow() {
        ThreadingUtil.runOnGUI(() -> new TrainPositionsFrame.Action().actionPerformed(null));
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("TrainPositionsTitle"));
        JemmyUtil.assertButtonsWholeWhenSmall(f.getWindow(),
                Bundle.getMessage("TrainPositionsConfirm"), Bundle.getMessage("TrainPositionsConfirmAll"));
        JUnitUtil.dispose(f.getWindow());
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
    }

    @AfterEach
    public void tearDown() {
        TrainRecordsFile.stop();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
