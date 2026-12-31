package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train that stops at the end of its Transit and reverses at once, while
 * the detector of the Block behind it is still slow to clear. Dispatcher reckons the
 * train's head to be in that Block, as it still shows occupied; when it
 * empties, the train is standing in the Block in front of it, and it goes on
 * back, rather than being stopped as having disappeared.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line4
 * through West into Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class ReverseAtEndScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testReversesWhileTheBlockBehindIsSlowToClear() throws IOException, NamedBean.BadNameException {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Into Main and back", line4, westSection, main);
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 300);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setReverseAtEnd(true);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopBySpeedProfileAdjust(0.9f);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "into Main");
        // West's detector is slow to clear: it shows occupied until the train has reversed
        SimulationTestUtil.layout().getFaults().phantom(s.block("West"));
        s.waitFor(() -> at.isTransitReversed(), "reversed at the end of its Transit");
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("West"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line4")),
                "back through West into Line4");
        assertTrue(at.getStatus() != ActiveTrain.STOPPED, "not stopped by Dispatcher as lost: " + s.events());
    }

    /**
     * Started in the third Section of its Transit, the train comes back to
     * where it started. The Sections before that aren't allocated to it.
     */
    @Test
    public void testStartedPartWayComesBackToItsStart() throws IOException, NamedBean.BadNameException {
        Section line2 = s.section("Line2", "Line1", "Line2");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit t = s.transit("Into Main", line2, line3, s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 500);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setStartBlockSeq(3);
        info.setReverseAtEnd(true);
        AtomicBoolean allocated = new AtomicBoolean();
        for (Section before : List.of(line2, line3)) {
            before.addPropertyChangeListener(Section.PROPERTY_ALLOCATED_TO, e -> allocated.set(true));
        }
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.isTransitReversed(), "reversed at the end of its Transit");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "back where it started");
        s.waitForStop(at, train);
        assertEquals(List.of(s.block("Line4")), SimulationTestUtil.truth(train).getBlocks(), "" + s.events());
        assertFalse(allocated.get(), "no Section before its start is allocated to it");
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
        JUnitUtil.tearDown();
    }
}
