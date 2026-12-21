package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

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
