package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;

import jmri.Block;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * The layout thread (Swing thread) tells an automatic train that a Section has
 * changed while it has that Section locked. It must not then wait for the
 * train: a thread that has the train locked may be waiting for the Section, and
 * JMRI would freeze.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class LayoutThreadNotHeldUpScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testTrainComesIntoItsNextSection() throws Exception {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain train = s.place("Goods", loco, 300, "Line2", "Line1", 400);
        ActiveTrain at = s.run(s.trainInfo(s.transit("On", s.section("Line2", "Line1", "Line2"),
                s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4")), loco, 300, "Line2",
                "Line4"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 50.0, "under way");
        AutoActiveTrain driver = at.getAutoActiveTrain();
        assertNotNull(driver);
        CountDownLatch wentOn = new CountDownLatch(1);
        synchronized (driver) {
            s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3")
                    && s.block("Line3").getState() == Block.OCCUPIED, "into Line3");
            ThreadingUtil.runOnLayoutEventually(wentOn::countDown);
            JUnitUtil.waitFor(() -> wentOn.getCount() == 0, "the layout thread goes on");
        }
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "on into Line4");
        s.waitForStop(at, train);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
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
