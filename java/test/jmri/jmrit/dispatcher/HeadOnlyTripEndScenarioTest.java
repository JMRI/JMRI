package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Transit;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train detected at its head only ends its trip on the simulated loop from
 * Line2 to Main, each Block a Section of its own. It is stopped as it enters
 * Main and comes to rest some 540 mm into it, so that a train of 850 mm or
 * more stands back over West (250 mm) and into Line4.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class HeadOnlyTripEndScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private Transit transit;
    private Section line3;

    /**
     * A train detected at its head only is stopped as it enters the last
     * Section, and comes to rest with its tail still over the Sections behind.
     * Those are not released while the train stands in them, as another train
     * could then be sent into it.
     */
    @Test
    public void testHeadOnlyKeepsTheSectionsUnderItsTailAtTheEndOfTheTrip() throws Exception {
        double lengthMm = 850;
        VirtualTrain train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build()).length(lengthMm)
                .detection(Detection.headOnly()).build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 690);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train shown");
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(transit, DIESEL, lengthMm, "Line2", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        ActiveTrain at = s.run(info);
        List<String> releasedUnderIt = new CopyOnWriteArrayList<>();
        // until the test is over: what the train still has is released as it is taken down
        AtomicBoolean watching = new AtomicBoolean(true);
        at.addPropertyChangeListener(ActiveTrain.PROPERTY_SECTION_DEALLOCATED, e -> {
            Section section = ((AllocatedSection) e.getOldValue()).getSection();
            if (watching.get()
                    && SimulationTestUtil.truth(train).getBlocks().stream().anyMatch(section::containsBlock)) {
                releasedUnderIt.add(section.getUserName() + " with the front "
                        + Math.round(SimulationTestUtil.truth(train).getFrontPositionMm()) + " mm into "
                        + SimulationTestUtil.truth(train).getFrontBlock().getUserName());
            }
        });
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "front into Main");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "trip done and the train at rest");
        assertTrue(SimulationTestUtil.truth(train).getBlocks().size() > 1, "the train stands over more than Main");
        watching.set(false);
        assertEquals(List.of(), releasedUnderIt, "Sections released with the train in them");
    }

    /**
     * A second train, for Line4, is not sent under the tail of a Head Only
     * train that has ended its trip and stands back over West and Line4.
     */
    @Test
    public void testASecondTrainIsNotSentUnderTheTailOfAHeadOnlyTrain() throws Exception {
        double lengthMm = 950; // its tail some 160 mm into Line4, more than its stop varies by
        VirtualTrain train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build()).length(lengthMm)
                .detection(Detection.headOnly()).build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 690);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train shown");
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(transit, DIESEL, lengthMm, "Line2", "Main");
        info.setTrainDetection(ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "trip done and the train at rest");
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line4")), "its tail is in Line4");

        Section line2 = InstanceManager.getDefault(SectionManager.class).getSection("Line2");
        Section line4 = InstanceManager.getDefault(SectionManager.class).getSection("Line4");
        Transit behind = s.transit("Behind", line2, line3, line4);
        SimulationTestLayouts.Loco tank = SimulationTestLayouts.Loco.TANK;
        VirtualTrain local = s.place("Local", tank, 200, "Line2", "Line1", 400);
        ActiveTrain second = s.run(s.trainInfo(behind, tank, 200, "Line2", "Line4"));
        s.waitFor(() -> SimulationTestUtil.truth(local).getFrontBlock() == s.block("Line3"), "second train into Line3");
        s.waitForStop(second, local);
        assertFalse(second.getAllocatedSectionList().stream().anyMatch(as -> as.getSection() == line4),
                "Line4 allocated to the second train with the first train's tail in it");
        assertEquals(s.block("Line3"), SimulationTestUtil.truth(local).getFrontBlock(), "the second train waits in Line3");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        line3 = s.section("Line3", "Line2", "Line3");
        transit = s.transit("Out", s.section("Line2", "Line1", "Line2"), line3, s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
