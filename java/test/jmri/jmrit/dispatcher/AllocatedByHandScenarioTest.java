package jmri.jmrit.dispatcher;

import java.io.File;

import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An automatic train with its Sections allocated by hand, Auto Allocate off,
 * run on the simulated loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class AllocatedByHandScenarioTest {

    private DispatcherScenario s;

    /**
     * A train starts when it has its throttle and its next Section, whichever
     * comes last. Before, one given its first two Sections before it had its
     * throttle stood until its next was allocated.
     */
    @ParameterizedTest(name = "{0} allocated before it has its throttle")
    @ValueSource(ints = {2, 1})
    public void testStartsWhenItHasItsThrottleAndNextSection(int before) throws Exception {
        Transit t = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"));
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line2", "Line1", 650);
        s.dispatcher().setAutoAllocate(false);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line2", "Line4");
        ActiveTrain at = ThreadingUtil.runOnGUIwithReturn(() -> {
            // it is given its throttle on this thread too, so not before these
            ActiveTrain loaded = s.run(info);
            allocateNext(before);
            return loaded;
        });
        s.waitFor(() -> at.getAutoActiveTrain().getAutoEngineer() != null, "ready to run");
        allocateNext(2 - before);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3"), "runs into Line3");
    }

    private void allocateNext(int sections) {
        ThreadingUtil.runOnGUI(() -> {
            for (int i = 0; i < sections; i++) {
                s.dispatcher().activeTrainsTableModel.setValueAt(null, 0,
                        DispatcherFrame.ActiveTrainsTableModel.ALLOCATEBUTTON_COLUMN);
            }
        });
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
