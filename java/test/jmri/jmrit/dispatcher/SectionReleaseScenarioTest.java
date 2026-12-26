package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Auto Release behind an automatic train, run on the simulated loop from Line2
 * to Main, each Block a Section of its own: the train is longer than some of
 * them.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class SectionReleaseScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private Transit transit;
    private Section line3;

    /**
     * Whatever of the train is detected, a Section behind it is released only
     * when the whole train has left it. For Head Only that is worked out from
     * its length.
     */
    @ParameterizedTest
    @EnumSource(ActiveTrain.TrainDetection.class)
    public void testReleasedOnlyWhenTheTrainHasLeft(ActiveTrain.TrainDetection detection) throws Exception {
        Detection simulated;
        switch (detection) {
            case TRAINDETECTION_HEADONLY:
                simulated = Detection.headOnly();
                break;
            case TRAINDETECTION_HEADANDTAIL:
                simulated = Detection.headAndTail(60);
                break;
            default:
                simulated = Detection.entireTrain();
        }
        double lengthMm = 850;
        VirtualTrain train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(
                SimulationTestLayouts.rosterEntry(DIESEL)).length(200).build()).length(lengthMm).detection(simulated)
                .build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 690);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train shown");
        s.dispatcher().setStoppingSpeedName("Medium");
        TrainInfo info = s.trainInfo(transit, DIESEL, lengthMm, "Line2", "Main");
        info.setTrainDetection(detection);
        ActiveTrain at = s.run(info);
        List<String> released = new CopyOnWriteArrayList<>();
        at.addPropertyChangeListener(ActiveTrain.PROPERTY_SECTION_DEALLOCATED, e -> {
            Section section = ((AllocatedSection) e.getOldValue()).getSection();
            boolean left = SimulationTestUtil.truth(train).getBlocks().stream().noneMatch(section::containsBlock);
            released.add(section.getUserName() + (left ? "" : " with the train in it"));
        });
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("West"), "front into West");
        s.waitFor(() -> released.size() >= 1, "a Section released");
        assertEquals("Line2", released.get(0));
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "front into Main");
        assertFalse(released.stream().anyMatch(r -> r.contains(" with ")), "released too soon: " + released);
    }

    /**
     * Direction sensors: the sensor for the direction a Section is allocated in
     * is inactive while it is, and the other active. Both are active while it
     * is free.
     */
    @Test
    public void testDirectionSensors() throws Exception {
        Sensor forward = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_LINE3_FORWARD");
        Sensor reverse = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_LINE3_REVERSE");
        line3.setForwardBlockingSensorName(forward.getSystemName());
        line3.setReverseBlockingSensorName(reverse.getSystemName());
        VirtualTrain train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line2", "Main");
        ActiveTrain at = s.run(info);
        s.waitFor(() -> forward.getKnownState() == Sensor.INACTIVE, "allocated forward");
        assertEquals(Sensor.ACTIVE, reverse.getKnownState(), "reverse still blocked");
        assertEquals(Section.FORWARD, line3.getState(), "Section");

        s.waitFor(() -> at.getAllocatedSectionList().stream().noneMatch(as -> as.getSection() == line3), "released");
        s.waitFor(() -> forward.getKnownState() == Sensor.ACTIVE && reverse.getKnownState() == Sensor.ACTIVE,
                "both active once it is free");
        assertFalse(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line3")), "the train is past it");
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
