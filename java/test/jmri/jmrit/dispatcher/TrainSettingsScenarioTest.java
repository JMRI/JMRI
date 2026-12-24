package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.Throttle;
import jmri.Timebase;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.SignalSpeedMap;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * What is set for a train, and in the Active Trains table, takes effect, run
 * on the simulated loop: the train runs from Line3 through Line4 and West to
 * its destination, Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TrainSettingsScenarioTest {

    private DispatcherScenario s;
    private Transit transit;

    private TransitSection section(int sequence) {
        return transit.getTransitSectionList().get(sequence - 1);
    }

    private TrainInfo trainInfo() {
        return s.trainInfo(transit, SimulationTestLayouts.Loco.DIESEL, 300, "Line3", "Main");
    }

    private VirtualTrain place() throws IOException {
        return s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line3", "Line2", 700);
    }

    private static DccThrottle throttle(ActiveTrain at) {
        JUnitUtil.waitFor(() -> at.getAutoActiveTrain() != null && at.getAutoActiveTrain().getThrottle() != null,
                "the train has its throttle");
        return at.getAutoActiveTrain().getThrottle();
    }

    /**
     * The function numbers for the bell and horn, and the driver power, set
     * for a train are the ones it uses. Before, only the light's was: the bell
     * was always F1, the horn F2, and the driver power 100%.
     */
    @Test
    public void testBellHornAndDriverPowerAreTheTrains() throws Exception {
        section(2).addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.STARTBELL,
                0, 0, 0, "", ""));
        // the horn a moment after the bell, for a fifth of a second
        section(2).addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.SOUNDHORN,
                100, 200, 0, "", ""));
        TrainInfo info = trainInfo();
        info.setSoundDecoder(true);
        info.setFNumberBell(5);
        info.setFNumberHorn(6);
        info.setDriverPowerPercent(0.4f);
        place();
        ActiveTrain at = s.run(info);
        List<String> functions = Collections.synchronizedList(new ArrayList<>());
        throttle(at).addPropertyChangeListener(e -> {
            if (e.getPropertyName().matches("F\\d+")) {
                functions.add(e.getPropertyName() + ((Boolean) e.getNewValue() ? " on" : " off"));
            }
        });

        s.waitFor(() -> functions.contains("F6 off") || functions.contains("F2 off"), "horn sounded");
        assertEquals(List.of("F5 on", "F6 on", "F6 off"), new ArrayList<>(functions), "bell and horn");
        assertEquals(0.4f, at.getAutoActiveTrain().getDriverPowerPercent(), 0.001f, "driver power");
    }

    /**
     * A train held with its Held box in the Active Trains table goes on as
     * the box is unticked. Before, it stood until something else had Dispatcher
     * look at its waiting requests, such as another train's Section being
     * released, or the next minute of the fast clock.
     */
    @Test
    public void testHeldUntickedLetsTheTrainGoOn() throws Exception {
        InstanceManager.getDefault(Timebase.class).setRun(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = trainInfo();
        info.setAllocationMethod(1); // one Section ahead
        VirtualTrain train = place();
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getAllocatedSectionList().size() == 2, "Line3 and Line4 allocated");
        tickHeld(at);
        assertTrue(at.holdAllocation(), "held");
        s.waitFor(() -> at.getAllocatedSectionList().size() == 1 && at.getStatus() == ActiveTrain.WAITING,
                "stops in Line4, the last Section it has");
        s.waitForStop(at, train);
        assertEquals(s.block("Line4"), SimulationTestUtil.truth(train).getFrontBlock(), "stands in Line4");
        // nothing Dispatcher still had to do is what sets it going again
        s.dispatcher().queueWaitForEmpty();

        tickHeld(at);
        assertFalse(at.holdAllocation(), "no longer held");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("West"), "goes on into West");
    }

    private void tickHeld(ActiveTrain at) {
        ThreadingUtil.runOnGUI(() -> s.dispatcher().activeTrainsTableModel.setValueAt(null,
                s.dispatcher().getActiveTrainsList().indexOf(at),
                DispatcherFrame.ActiveTrainsTableModel.ISHELDCHECKBOX_COLUMN));
    }

    /**
     * A train run by Signal Masts slows to the Stopping Speed before it stops
     * at its destination, where no mast has an icon on a panel. Before, it ran
     * at full speed until it was told to stop, as the masts' maximum line
     * speed, taken from the icons alone, was 0.
     */
    @Test
    public void testMastsWithoutIconsSlowForAStop() throws Exception {
        signalMasts("Line3", "Line4", "Clear");
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        s.dispatcher().setStoppingSpeedName("Slow");
        assertEquals(List.of(), s.layout().getEditor().getSignalMastList(), "no mast has an icon");
        VirtualTrain train = place();
        ActiveTrain at = s.run(trainInfo());
        List<Float> speeds = Collections.synchronizedList(new ArrayList<>());
        throttle(at).addPropertyChangeListener(Throttle.SPEEDSETTING, e -> speeds.add((Float) e.getNewValue()));

        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        float slow = InstanceManager.getDefault(SignalSpeedMap.class).getSpeed("Slow") / 100.0f;
        assertEquals(List.of(1.0f, slow, 0.0f), new ArrayList<>(speeds),
                "full speed, the Stopping Speed as it comes into Main, and stop");
    }

    /**
     * Put a Signal Mast each way at the boundary of two Blocks, as the Layout
     * Editor's tools do with Add to Panel unticked.
     */
    private void signalMasts(String first, String second, String aspect) throws NamedBean.BadUserNameException {
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (p.getConnect1() == null || p.getConnect2() == null
                    || !List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName())
                            .containsAll(List.of(first, second))) {
                continue;
            }
            SignalMast east = new VirtualSignalMast("IF$vsm:basic:one-searchlight($0001)", first + " to " + second);
            SignalMast west = new VirtualSignalMast("IF$vsm:basic:one-searchlight($0002)", second + " to " + first);
            for (SignalMast mast : List.of(east, west)) {
                InstanceManager.getDefault(SignalMastManager.class).register(mast);
                mast.setAspect(aspect);
            }
            p.setEastBoundSignalMast(east.getDisplayName());
            p.setWestBoundSignalMast(west.getDisplayName());
            return;
        }
        throw new IllegalArgumentException("no boundary between " + first + " and " + second);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        transit = s.transit("Out", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
