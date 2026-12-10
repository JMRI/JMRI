package jmri.jmrit.beantable.beanedit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Sensor;
import jmri.TrackPosition;
import jmri.UserPreferencesManager;
import jmri.jmrit.beantable.BlockTableAction;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Sensor edit window's Position on the Track tab: what it offers, keeps
 * and shows.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SensorTrackPositionEditActionTest {

    private Block west;
    private Block middle;
    private Block east;
    private Sensor sensor;

    private SensorTrackPositionEditAction tab() {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            SensorTrackPositionEditAction t = new SensorTrackPositionEditAction();
            t.sensorTrackPosition(null);
            t.setBean(sensor);
            return t;
        });
    }

    private static List<String> offered(SensorTrackPositionEditAction t) {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            List<String> l = new ArrayList<>();
            for (int i = 0; i < t.from.getItemCount(); i++) {
                l.add(t.from.getItemAt(i));
            }
            return l;
        });
    }

    @Test
    public void testKeptInTheUnitsOfBlockLengths() {
        SensorTrackPositionEditAction t = tab();
        ThreadingUtil.runOnGUI(() -> {
            t.block.setSelectedItem(middle);
            t.from.setSelectedIndex(1); // East
            t.distance.setValue(30.0); // cm
            t.saveItems(null);
        });
        assertEquals(List.of("West", "East", "The end of the track"), offered(t), "the Block's neighbours");
        assertEquals(new TrackPosition(middle, east, 300.0), TrackPosition.of(sensor).orElseThrow());
    }

    @Test
    public void testShowsWhatIsKept() {
        new TrackPosition(middle, null, 125.0).setOn(sensor);
        SensorTrackPositionEditAction t = tab();
        assertEquals(middle, ThreadingUtil.runOnGUIwithReturn(() -> t.block.getSelectedItem()));
        assertEquals("The end of the track", ThreadingUtil.runOnGUIwithReturn(() -> t.from.getSelectedItem()));
        assertEquals(12.5, ((Number) t.distance.getValue()).doubleValue(), 1e-9, "in cm");
    }

    @Test
    public void testWhereItIsMeasuredFromStaysChosen() {
        SensorTrackPositionEditAction t = tab();
        ThreadingUtil.runOnGUI(() -> {
            t.block.setSelectedItem(middle);
            t.from.setSelectedIndex(1); // East
        });
        // the Block list checks what it shows a moment later, selecting the same Block again
        ThreadingUtil.runOnGUI(() -> { });
        ThreadingUtil.runOnGUI(() -> { });
        assertEquals("East", ThreadingUtil.runOnGUIwithReturn(() -> t.from.getSelectedItem()));
        assertEquals(List.of("West", "East", "The end of the track"), offered(t));
    }

    @Test
    public void testNoBlockTakesThePlaceAway() {
        new TrackPosition(middle, west, 125.0).setOn(sensor);
        SensorTrackPositionEditAction t = tab();
        ThreadingUtil.runOnGUI(() -> {
            t.block.setSelectedItem(null);
            t.saveItems(null);
        });
        assertFalse(TrackPosition.of(sensor).isPresent());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        InstanceManager.getDefault(UserPreferencesManager.class)
                .setSimplePreferenceState(BlockTableAction.BLOCK_METRIC_PREF, true);
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        west = bm.provideBlock("IB1");
        west.setUserName("West");
        middle = bm.provideBlock("IB2");
        middle.setUserName("Middle");
        east = bm.provideBlock("IB3");
        east.setUserName("East");
        middle.addPath(new Path(west, 0, 0));
        middle.addPath(new Path(east, 0, 0));
        sensor = InstanceManager.sensorManagerInstance().provideSensor("IS1");
    }

    @AfterEach
    public void tearDown() {
        west = null;
        middle = null;
        east = null;
        sensor = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
