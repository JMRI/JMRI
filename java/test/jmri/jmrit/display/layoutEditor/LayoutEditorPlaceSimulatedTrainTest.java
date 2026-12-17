package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.geom.Point2D;
import java.io.File;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.display.LocoIcon;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JComboBoxOperator;
import org.netbeans.jemmy.operators.JDialogOperator;
import org.netbeans.jemmy.util.NameComponentChooser;

/**
 * A loco marker dropped on a Block's track in a simulated profile: train
 * tracking is told what the operator gave for the train.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class LayoutEditorPlaceSimulatedTrainTest {

    private SimulationTestLayout layout;

    /**
     * The window asks for the train's length and how it is detected: train
     * tracking is told both, not only where the train is.
     */
    @Test
    public void testTrainTrackingHasTheLengthAndDetectionGiven() {
        LayoutEditor le = layout.getEditor();
        Block platform = layout.block("Platform1");
        Thread operator = new Thread(() -> {
            JDialogOperator dialog = new JDialogOperator("Place Simulated Train");
            new JComboBoxOperator(dialog, new NameComponentChooser("PlaceDetection")).selectItem("Head and tail");
            new JButtonOperator(dialog, "OK").doClick();
            dialog.waitClosed();
        }, "choose Head and tail");
        operator.start();

        ThreadingUtil.runOnGUI(() -> {
            LocoIcon marker = new LocoIcon(le);
            marker.setText("3 Mail");
            le.markerDropped(marker, middleOf(le, platform));
        });
        JUnitUtil.waitFor(() -> !operator.isAlive(), "dialog answered");

        TrainRecord r = Objects.requireNonNull(
                InstanceManager.getDefault(TrainRecordManager.class).getByName("3 Mail"), "its record");
        assertEquals(List.of(platform), r.getBlocks());
        assertEquals(TrainRecord.Detection.HEAD_AND_TAIL, r.getDetection());
        assertEquals(SimulationTestUtil.layout().getTrains().get(0).getLengthMm(),
                r.getLength(TrainRecord.LengthSource.ENTERED), 0.001, "the simulated train's length");
    }

    private static Point2D middleOf(LayoutEditor le, Block block) {
        for (TrackSegmentView v : le.getTrackSegmentViews()) {
            LayoutBlock lb = v.getTrackSegment().getLayoutBlock();
            if (lb != null && lb.getBlock() == block) {
                return v.getCentreSeg();
            }
        }
        throw new IllegalArgumentException("no track in " + block.getDisplayName());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
        layout = SimulationTestLayouts.terminus();
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        layout.dispose();
        jmri.jmrit.display.EditorFrameOperator.clearEditorFrameOperatorThreads();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
