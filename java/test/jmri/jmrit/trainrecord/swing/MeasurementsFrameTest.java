package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements;
import jmri.jmrit.trainrecord.TrainTrackingTestFigures;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JTabbedPaneOperator;
import org.netbeans.jemmy.operators.JTableOperator;
import org.netbeans.jemmy.operators.JTextFieldOperator;
import org.netbeans.jemmy.util.NameComponentChooser;

/**
 * The Measurements window lists what train tracking has measured.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class MeasurementsFrameTest {

    @Test
    public void testDropOutListed() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        Block a = new Block("IB1", "Yard Road 2");
        a.setSensor("IS1");
        sm.provideSensor("IS1");
        InstanceManager.getDefault(BlockManager.class).register(a);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);

        new MeasurementsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("MeasurementsTitle"));
        JTableOperator table = new JTableOperator(f);
        new org.netbeans.jemmy.operators.JLabelOperator(f, Bundle.getMessage("MeasurementsIntroSimulated"));
        assertEquals(0, table.getRowCount(), "nothing measured yet");

        ThreadingUtil.runOnLayout(() -> {
            sm.provideSensor("IS1").setCommandedState(Sensor.ACTIVE);
            InstanceManager.getDefault(TrainRecordManager.class).newRecord("T1").place(List.of(a), false);
            sm.provideSensor("IS1").setCommandedState(Sensor.INACTIVE);
        });
        JUnitUtil.waitFor(() -> measurements.getDropOuts(a) == 1, "a drop-out");
        JUnitUtil.waitFor(() -> table.getRowCount() == 1, "the Block listed");
        assertEquals("Yard Road 2", table.getValueAt(0, 0));
        assertEquals(0, table.getValueAt(0, 3), "no crossings");
        assertEquals(1, table.getValueAt(0, 6), "one drop-out");
        assertEquals(Bundle.getMessage("MeasurementsDetectorOffset"), table.getColumnName(7));
        assertEquals("", table.getValueAt(0, 7), "no detector offset without crossings");
        assertEquals("", table.getValueAt(0, 8), "nor a comparison without it");
        JUnitUtil.dispose(f.getWindow());
    }

    /**
     * The Detectors tab lists each Block with a detector and takes its own
     * delays: one detector's in its row, or every detector's at once.
     */
    @Test
    public void testDetectorsDelaysAreEntered() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        Block a = new Block("IB1", "Yard Road 2");
        a.setSensor("IS1");
        Block b = new Block("IB2", "Main");
        b.setSensor("IS2");
        Block dark = new Block("IB3", "Siding"); // no detector
        sm.provideSensor("IS1");
        sm.provideSensor("IS2");
        bm.register(a);
        bm.register(b);
        bm.register(dark);
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        final int given = MeasurementsFrame.DetectorsModel.EMPTY_GIVEN;

        new MeasurementsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("MeasurementsTitle"));
        new JTabbedPaneOperator(f).selectPage(Bundle.getMessage("MeasurementsTabDetectors"));
        JTableOperator table = new JTableOperator(f); // the one table showing: the selected tab's
        JUnitUtil.waitFor(() -> table.getRowCount() == 2, "each Block with a detector, and no other");
        assertEquals("Main", table.getValueAt(0, 0));
        assertEquals("Yard Road 2", table.getValueAt(1, 0));
        assertEquals("", table.getValueAt(1, MeasurementsFrame.DetectorsModel.ARRIVING), "nothing measured");
        assertEquals("", table.getValueAt(1, given), "nothing given");

        // one detector's own delay in reporting its Block empty, entered in its row
        table.setValueAt("0.075", 1, given);
        assertEquals(Map.of(a, 0.075), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays));
        JUnitUtil.waitFor(() -> "0.075".equals(table.getValueAt(1, given)), "shown in its row as entered");
        // what isn't a delay changes nothing, nor does one no detector has, such as one in milliseconds
        table.setValueAt("soon", 1, given);
        table.setValueAt("-1", 1, given);
        table.setValueAt("300", 1, given);
        assertEquals(Map.of(a, 0.075), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays));
        // emptied: forgotten
        table.setValueAt("", 1, given);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays).isEmpty());

        // every detector at once
        JTextFieldOperator arriving = new JTextFieldOperator(f, new NameComponentChooser("allArriving"));
        JTextFieldOperator empty = new JTextFieldOperator(f, new NameComponentChooser("allEmpty"));
        arriving.setText("0.1");
        empty.setText("0.25");
        new JButtonOperator(f, Bundle.getMessage("MeasurementsSetAll")).doClick();
        assertEquals(Map.of(a, 0.1, b, 0.1), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorDelays));
        assertEquals(Map.of(a, 0.25, b, 0.25),
                ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays));
        // a box left empty leaves that delay as it is, and one that isn't a delay changes nothing
        arriving.setText("");
        empty.setText("0.4");
        new JButtonOperator(f, Bundle.getMessage("MeasurementsSetAll")).doClick();
        assertEquals(Map.of(a, 0.1, b, 0.1), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorDelays));
        assertEquals(Map.of(a, 0.4, b, 0.4), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays));
        arriving.setText("0.2");
        empty.setText("late");
        new JButtonOperator(f, Bundle.getMessage("MeasurementsSetAll")).doClick();
        assertEquals(Map.of(a, 0.1, b, 0.1), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorDelays));
        assertEquals(Map.of(a, 0.4, b, 0.4), ThreadingUtil.runOnGUIwithReturn(measurements::getGivenDetectorEmptyDelays));
        JUnitUtil.waitFor(() -> "0.4".equals(table.getValueAt(0, given)), "shown for each");
        assertEquals("", table.getValueAt(0, MeasurementsFrame.DetectorsModel.ARRIVING), "given, not measured");
        JUnitUtil.dispose(f.getWindow());
    }

    /**
     * How late a detector has been measured to report its Block empty is
     * the least it can be, and is shown as that, unless the detector it was
     * timed from has its own delay given.
     */
    @Test
    public void testAMeasuredDelayIsShownAsTheLeastItCanBe() {
        SensorManager sm = InstanceManager.getDefault(SensorManager.class);
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        Block a = new Block("IB1", "A");
        a.setSensor("IS1");
        Block b = new Block("IB2", "B");
        b.setSensor("IS2");
        sm.provideSensor("IS1");
        sm.provideSensor("IS2");
        bm.register(a);
        bm.register(b);
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        TrainTrackingMeasurements measurements = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        MeasurementsFrame.DetectorsModel model = new MeasurementsFrame.DetectorsModel();
        final int empty = MeasurementsFrame.DetectorsModel.EMPTY;
        ThreadingUtil.runOnGUI(() -> model.show(measurements));
        assertEquals("", model.getValueAt(0, empty), "nothing measured");

        TrainTrackingTestFigures.boundary(measurements, a, b, 0.4);
        ThreadingUtil.runOnGUI(() -> model.show(measurements));
        String measured = Bundle.getMessage("MeasurementsSeconds", String.format("%.2f", 0.4));
        assertEquals(Bundle.getMessage("MeasurementsAtLeast", measured), model.getValueAt(0, empty));

        ThreadingUtil.runOnLayout(() -> measurements.setDetectorDelay(b, 0.1));
        ThreadingUtil.runOnGUI(() -> model.show(measurements));
        assertEquals(Bundle.getMessage("MeasurementsSeconds", String.format("%.2f", 0.5)), model.getValueAt(0, empty),
                "timed from B's detector, itself 0.1 s late");
    }

    @Test
    public void testInToolsMenu() {
        jmri.jmrit.ToolsMenu tools = ThreadingUtil.runOnGUIwithReturn(jmri.jmrit.ToolsMenu::new);
        List<String> items = new java.util.ArrayList<>();
        for (int i = 0; i < tools.getItemCount(); i++) {
            if (tools.getItem(i) instanceof javax.swing.JMenu
                    && SetUpChecksFrame.menuText().equals(tools.getItem(i).getText())) {
                javax.swing.JMenu trainTracking = (javax.swing.JMenu) tools.getItem(i);
                for (int j = 0; j < trainTracking.getItemCount(); j++) {
                    items.add(trainTracking.getItem(j).getText());
                }
            }
        }
        assertTrue(items.contains(Bundle.getMessage("MenuItemMeasurements")),
                "Measurements is in the Train Tracking submenu: " + items);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalSensorManager();
        // no connections, so no layout hardware: the internal sensors are simulated trains' detectors
        JUnitUtil.initConnectionConfigManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
