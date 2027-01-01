package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Stop by Speed Profile, as the Activate New Train help describes it, run on
 * the simulated loop: from Line4 through West to its destination, Main, 1200
 * mm long.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopBySpeedProfileScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final double MAIN_MM = 1200;

    private DispatcherScenario s;

    /**
     * The train stops over the part of the Section that Adjust gives, times
     * the part its Transit gives for that Section, whether or not it reckons
     * its position in its Block.
     */
    @ParameterizedTest(name = "Adjust {0}, Section''s {1}: stops {2} of the way, reckoning: {3}")
    @CsvSource({"0.9, 1.0, 0.9, false", "0.5, 1.0, 0.5, false", "1.0, 0.5, 0.5, false", "0.7, 0.7, 0.49, false",
        "0.5, 1.0, 0.5, true", "1.0, 0.5, 0.5, true", "0.7, 0.7, 0.49, true"})
    public void testAdjustAndTheSectionsPercentage(float adjust, float section, double expected, boolean reckon)
            throws Exception {
        Transit t = s.transit("Out", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        t.getTransitSectionList().get(2).setFwdStopPerCent(section);
        // the time allowed for a train to respond stops it that much sooner: none here
        s.dispatcher().setStopResponseTime(0);
        VirtualTrain train = s.place("Goods", DIESEL, 300, "Line4", "Line3", 600);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line4", "Main");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopBySpeedProfileAdjust(adjust);
        info.setMinReliableOperatingSpeed(0.1f);
        info.setReckonInBlock(reckon);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stops in its destination");
        assertEquals(expected * MAIN_MM, SimulationTestUtil.truth(train).getFrontPositionMm(), 120, "mm into Main");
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
