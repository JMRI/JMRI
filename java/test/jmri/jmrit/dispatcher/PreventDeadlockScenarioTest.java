package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.jmrit.simulation.SimulatedLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Prevent Deadlock with a simulated train: where an automatic train waits.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class PreventDeadlockScenarioTest {

    private DispatcherScenario s;

    /**
     * Stock stands in Main, the end of the train's Transit. The Section
     * before it, West, is a turnout Block of 250 mm, too short for the 400 mm
     * train, and every Section is marked safe in the Transit. The train
     * isn't given West without Main, and goes on when Main clears.
     */
    @Test
    public void testWaitsShortOfASafeSectionTooShortForIt() throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        for (TransitSection ts : t.getTransitSectionList()) {
            ts.setSafe(true);
        }
        VirtualTrain stock = s.place("Stock", SimulationTestLayouts.Loco.TANK, 300, "Main", "West", 1100);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 400, "Line2", "Line1", 600);
        s.dispatcher().setPreventDeadlock(true);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 400, "Line2", "Main");
        info.setAllocationMethod(5);
        ActiveTrain at = s.run(info);

        // West would be allocated well before now, at the start or on entering Line3
        s.waitFor(() -> s.block("Line4").getState() == Block.OCCUPIED, "train into Line4");
        assertFalse(at.getAllocatedSectionList().stream().anyMatch(as -> as.getSection() == west),
                "not given West without Main: " + s.events());

        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(SimulatedLayout.class).remove(stock));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
