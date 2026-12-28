package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JComboBoxOperator;
import org.netbeans.jemmy.operators.JDialogOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JTableOperator;
import org.netbeans.jemmy.operators.JTextFieldOperator;
import org.netbeans.jemmy.util.NameComponentChooser;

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
    public void testLengthAndDetection() {
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("47012 Coal empties");
        new TrainPositionsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("TrainPositionsTitle"));
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == 1, "the train listed");
        assertEquals("", table.getValueAt(0, 3), "no length");
        assertEquals("", table.getValueAt(0, 4), "nothing says how it is detected");

        answer("2300", LengthAndDetection.Unit.MM, 2, f, table);
        JUnitUtil.waitFor(() -> r.getDetection() == TrainRecord.Detection.HEAD_ONLY, "Head Only");
        assertEquals(2300.0, r.getLength(TrainRecord.LengthSource.ENTERED));
        JUnitUtil.waitFor(() -> "2300 mm".equals(table.getValueAt(0, 3)), "the length shown");
        assertEquals("Head Only", table.getValueAt(0, 4));

        answer("10", LengthAndDetection.Unit.INCHES, 0, f, table);
        JUnitUtil.waitFor(() -> !r.isDetectionSet(), "detection no longer set");
        assertEquals(254.0, r.getLength(TrainRecord.LengthSource.ENTERED), 1e-6);
        JUnitUtil.waitFor(() -> "10 in".equals(table.getValueAt(0, 3)), "shown in the unit chosen");
        JUnitUtil.dispose(f.getWindow());
    }

    private static void answer(String length, LengthAndDetection.Unit unit, int detection, JFrameOperator f,
            JTableOperator table) {
        Thread t = new Thread(() -> {
            JDialogOperator d = new JDialogOperator(Bundle.getMessage("TrainLengthTitle"));
            new JComboBoxOperator(d, new NameComponentChooser("units")).setSelectedItem(unit);
            JTextFieldOperator text = new JTextFieldOperator(d, new NameComponentChooser("length"));
            text.setText(length);
            new JComboBoxOperator(d, new NameComponentChooser("detection")).setSelectedIndex(detection);
            new JButtonOperator(d, "OK").doClick();
        }, "Answer the length dialog");
        t.start();
        table.selectCell(0, 0);
        new JButtonOperator(f, Bundle.getMessage("TrainPositionsSetLength")).doClick();
        JUnitUtil.waitFor(() -> !t.isAlive(), "dialog answered");
    }

    @Test
    public void testLengthsEntered() {
        assertEquals(25.4, LengthAndDetection.toMm(" 1 ", LengthAndDetection.Unit.INCHES), 1e-9);
        for (String bad : new String[]{"", "0", "-5", "5x", "long"}) {
            assertNull(LengthAndDetection.toMm(bad, LengthAndDetection.Unit.MM), bad);
        }
        double scaleMetre = LengthAndDetection.toMm("1", LengthAndDetection.Unit.SCALE_METRES);
        double scaleFoot = LengthAndDetection.toMm("1", LengthAndDetection.Unit.SCALE_FEET);
        assertEquals(0.3048, scaleFoot / scaleMetre, 1e-9);
    }

    @Test
    public void testStartupActionFactory() {
        TrainTrackingStartupActionFactory factory = new TrainTrackingStartupActionFactory();
        assertEquals(1, factory.getActionClasses().length);
        assertEquals("Open Train Positions", factory.getTitle(TrainPositionsFrame.Action.class, Locale.US));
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
