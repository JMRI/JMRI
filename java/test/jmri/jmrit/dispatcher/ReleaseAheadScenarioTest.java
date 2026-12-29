package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Section directly ahead of a running train is taken from it, as a script
 * can: the train stops before it, and goes on when it has it again.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class ReleaseAheadScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testStopsWhenTheSectionAheadIsReleased() throws IOException, NamedBean.BadNameException {
        released(false);
    }

    @Test
    public void testStopsBySpeedProfileWhenTheSectionAheadIsReleased() throws IOException,
            NamedBean.BadNameException {
        released(true);
    }

    /**
     * The furthest Section of a running train is released in the Dispatcher
     * window, which holds the train's allocation: the train stops in the
     * Section before. Held unticked, the train is allocated it again and goes
     * on.
     */
    @Test
    public void testGoesOnWhenHeldIsUnticked() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        Section line4 = s.section("Line4", "Line3", "Line4");
        Transit t = s.transit("Up", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"), line4);
        VirtualTrain train = s.place("Goods", loco, 200, "Line2", "Line1", 300);
        ActiveTrain at = s.run(s.trainInfo(t, loco, 200, "Line2", "Line4"));
        s.waitFor(() -> line4.getAllocatedTo() == at && SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0,
                "running, with Line3 and Line4 its own");
        ThreadingUtil.runOnGUI(() -> {
            List<AllocatedSection> all = s.dispatcher().getAllocatedSectionsList();
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).getSection() == line4) {
                    s.dispatcher().releaseAllocatedSectionFromTable(i);
                    return;
                }
            }
        });
        s.waitFor(() -> line4.getState() == Section.FREE, "Line4 released");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().equals(List.of(s.block("Line3")))
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped in Line3");
        untickHeld(at);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "goes on into Line4");
        s.waitForStop(at, train);
    }

    /** As the dispatcher does in the Active Trains table. */
    private void untickHeld(ActiveTrain at) {
        ThreadingUtil.runOnGUI(() -> s.dispatcher().activeTrainsTableModel.setValueAt(false,
                s.dispatcher().getActiveTrainsList().indexOf(at),
                DispatcherFrame.ActiveTrainsTableModel.ISHELDCHECKBOX_COLUMN));
        assertFalse(at.holdAllocation(), "not held");
    }

    private void released(boolean profile) throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.TANK;
        Section line4 = s.section("Line4", "Line3", "Line4");
        Transit t = s.transit("Up", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"), line4);
        VirtualTrain train = s.place("Goods", loco, 200, "Line2", "Line1", 300);
        TrainInfo info = s.trainInfo(t, loco, 200, "Line2", "Line4");
        info.setUseSpeedProfile(profile);
        info.setStopBySpeedProfile(profile);
        ActiveTrain at = s.run(info);
        // 900 mm long: 400 mm are left
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3")
                && SimulationTestUtil.truth(train).getFrontPositionMm() > 500.0, "well into Line3");
        assertEquals(line4.getAllocatedTo(), at, "Line4 is the train's");
        ThreadingUtil.runOnGUI(() -> {
            at.holdAllocation(true); // so that it isn't allocated to it again at once
            for (AllocatedSection as : at.getAllocatedSectionList()) {
                if (as.getSection() == line4) {
                    s.dispatcher().releaseAllocatedSection(as, false);
                }
            }
        });
        s.waitFor(() -> line4.getState() == Section.FREE, "Line4 released");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(List.of(s.block("Line3")), SimulationTestUtil.truth(train).getBlocks(), "in Line3: " + s.events());
        assertNotEquals(ActiveTrain.STOPPED, at.getStatus(), "not stopped as lost");
        untickHeld(at);
        s.waitFor(() -> line4.getAllocatedTo() == at, "Line4 is the train's again");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "goes on into Line4");
        s.waitForStop(at, train);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
