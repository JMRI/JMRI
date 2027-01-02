package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jmri.Block;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A train comes to the end of its Transit while JMRI is behind with the Blocks
 * it has left. Runs on {@link SimulationTestLayouts#loopWithPassingLoop()},
 * from Line4 through West into Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class RouteEndSeenLateScenarioTest {

    private DispatcherScenario s;

    /**
     * JMRI is busy, and hears that the train has left Line4 only once it is in
     * Main as well, the last Section of its Transit. No Section is allocated
     * ahead of it then, so it is stopped; the stop that is to turn it round
     * comes a moment after, and is still what it does once it has stopped.
     */
    @ParameterizedTest(name = "reverses {0}")
    @ValueSource(booleans = {true, false})
    public void testReachesTheEndBeforeAnEarlierBlockIsSeenToEmpty(boolean reverses) throws Exception {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Into Main", line4, westSection, main);
        s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 300);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setReverseAtEnd(reverses);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.5f);
        s.dispatcher().setUseOccupiedTrackSpeed(true);
        ActiveTrain at = s.run(info);
        AutoActiveTrain driver = at.getAutoActiveTrain();

        s.waitFor(() -> driver.getCurrentBlock() == s.block("West"), "into West");
        CountDownLatch busy = new CountDownLatch(1);
        at.queueBlockStateChange(() -> {
            try {
                busy.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertEquals(Block.OCCUPIED, s.block("Line4").getState(), "its tail is in Line4 yet");
        s.waitFor(() -> driver.getCurrentAllocatedSection().getSection() == main, "in Main");
        assertEquals(Block.UNOCCUPIED, s.block("Line4").getState(), "its tail has left Line4");
        busy.countDown();

        if (reverses) {
            s.waitFor(() -> at.isTransitReversed(), "reversed at the end of its Transit");
        } else {
            s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        }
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
