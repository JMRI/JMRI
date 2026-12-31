package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Transit;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A long train detected only at its head reverses at the end of its Transit,
 * so that its detected head is then at its rear.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line3
 * through Line4 and West into Main, and back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class ReversedHeadOnlyScenarioTest {

    private DispatcherScenario s;

    /**
     * With only its head detected, a train is seen at its rear once it has
     * reversed. It stops with its front in the Section still, or it would be on
     * track it doesn't hold. The Sections it came by were still its own as it
     * reversed, as it may have stood in them.
     */
    @Test
    public void testStopsInItsSectionWithItsDetectedHeadBehind() throws IOException, JmriException {
        Transit t = s.transit("Into Main and back", s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        VirtualTrain train = VirtualTrain.builder("Long")
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(loco)).length(150).build())
                .length(600).detection(Detection.headOnly()).build();
        SimulationTestUtil.place(train, s.block("Line3"), s.block("Line2"), 700);
        JUnitUtil.waitFor(() -> s.block("Line3").getState() == Block.OCCUPIED, "shown in Line3");
        Sensor go = InstanceManager.getDefault(SensorManager.class).provideSensor("ISGO");
        TrainInfo info = s.trainInfo(t, loco, 600, "Line3", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        info.setReverseAtEnd(true);
        info.setReverseDelayedRestart(ActiveTrain.SENSORDELAY);
        info.setReverseRestartSensorName("ISGO");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopBySpeedProfileAdjust(0.9f);
        info.setReckonInBlock(true);
        info.setApproachStops(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "into Main");
        s.waitFor(() -> at.isTransitReversed(), "reversed");
        s.waitForStop(at, train);

        ThreadingUtil.runOnLayoutWithJmriException(() -> go.setKnownState(Sensor.ACTIVE));
        s.waitFor(() -> at.getAllocatedSectionList().stream().map(as -> as.getSection().getDisplayName())
                .collect(Collectors.toList()).equals(List.of("Main", "West", "Line4", "Line3")),
                "its Sections are in the order it goes through them");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "back to Line3");
        s.waitForStop(at, train);
        assertFalse(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")),
                "out of its last Section: " + s.events());
        assertEquals(Block.OCCUPIED, s.block("Line3").getState(), "its head is in there too: " + s.events());
        // it has little room, so it is told to stop at once
        JUnitAppender.suppressWarnMessageStartsWith("There is insufficient distance");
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
