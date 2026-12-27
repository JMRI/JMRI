package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train comes into the last Section of its Transit too fast to stop within
 * its Stop by Distance, with its decoder's momentum: it is told to stop at
 * once, and rolls on. It is not taken to have stopped, and turned round, until
 * its decoder has brought it to a stand.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line4
 * through West into Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopTooShortToMakeScenarioTest {

    private DispatcherScenario s;

    /** Stop by Distance of 100 mm: it comes into Main at some 220 mm/s, and takes about 200 mm to stop. */
    @Test
    public void testStopByDistanceTurnsRoundOnceItHasStopped() throws IOException, NamedBean.BadNameException {
        TrainInfo info = info();
        info.setStopByDistanceMm(100);
        turnsRoundOnceItHasStopped(info);
    }

    private TrainInfo info() throws NamedBean.BadNameException {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Into Main and back", line4, westSection, main);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setReverseAtEnd(true);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        return info;
    }

    private void turnsRoundOnceItHasStopped(TrainInfo info) throws IOException {
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 300);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "into Main");
        double[] speedAsItTurned = {-1.0};
        s.waitFor(() -> {
            if (at.isTransitReversed()) {
                speedAsItTurned[0] = SimulationTestUtil.truth(train).getSpeedMmPerSecond();
            }
            return speedAsItTurned[0] >= 0.0;
        }, "turned round in Main");
        JUnitAppender.assertWarnMessageStartingWith("SimDiesel can't slow from");
        assertEquals(0.0, speedAsItTurned[0], 10.0, "its speed as it is taken to have stopped, mm/s");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line4")), "back into Line4");
        assertTrue(at.getStatus() != ActiveTrain.STOPPED, "not stopped by Dispatcher: " + s.events());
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
        // it may be said again at its start, where the train stops in the same distance
        JUnitAppender.suppressMessagesContaining("can't slow from");
        JUnitUtil.tearDown();
    }
}
