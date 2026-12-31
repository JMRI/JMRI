package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.NamedBean;
import jmri.Section;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.Detection;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train stops part way along a Section, with the rest of it, not detected,
 * in the Sections behind. Those were released, for the next train.
 * <p>
 * Dispatcher runs a simulated train, 600 mm long, on the test loop, from Line3
 * through Line4, 700 mm, and West, 250 mm, into Main, 1200 mm. Stopped 200 mm
 * into Main, its last 150 mm are in Line4.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class StoppedShortScenarioTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;
    private static final double LENGTH = 600;

    private DispatcherScenario s;
    private Section line3;
    private Section line4;
    private Section west;
    private VirtualTrain train;
    // the train's Sections, as they are released
    private final List<String> released = new CopyOnWriteArrayList<>();

    private VirtualTrain place(TrainDetection detection, SimulationTestLayouts.Loco loco, String block, String from,
            double frontMm) throws IOException {
        SimulationTestLayouts.rosterEntry(loco);
        VirtualTrain t = VirtualTrain.builder("Train " + loco.getId())
                .loco(SimulatedLoco.builder(Roster.getDefault().getEntryForId(loco.getId())).length(200).build())
                .length(LENGTH).detection(detection == TrainDetection.TRAINDETECTION_HEADANDTAIL
                        ? Detection.headAndTail(50) : Detection.headOnly()).build();
        SimulationTestUtil.place(t, s.block(block), s.block(from), frontMm);
        return t;
    }

    /** Run the train to a stop by distance in Main. */
    private ActiveTrain run(TrainDetection detection, float stopMm) throws IOException, NamedBean.BadNameException {
        line3 = s.section("Line3", "Line2", "Line3");
        line4 = s.section("Line4", "Line3", "Line4");
        west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        train = place(detection, LOCO, "Line3", "Line2", 840);
        for (Section section : List.of(line3, line4, west)) {
            section.addPropertyChangeListener(e -> {
                if ("state".equals(e.getPropertyName()) && section.getState() == Section.FREE) {
                    released.add(section.getDisplayName());
                }
            });
        }
        return s.run(info(s.transit("Line3 to Main", line3, line4, west, main), LOCO, detection, "Line3", "Main",
                stopMm));
    }

    private TrainInfo info(jmri.Transit transit, SimulationTestLayouts.Loco loco, TrainDetection detection,
            String start, String end, float stopMm) {
        TrainInfo info = s.trainInfo(transit, loco, (int) LENGTH, start, end);
        info.setTrainDetection(detection);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        info.setStopByDistanceMm(stopMm);
        return info;
    }

    /** Stopped, its trip ended, and time for the Sections to be looked at again. */
    private void waitForEnd(ActiveTrain at) {
        s.waitForStop(at, train);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "its trip has ended");
        JUnitUtil.waitFor(2000);
    }

    @Test
    public void testHeadOnlyWagonsBehind() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = run(TrainDetection.TRAINDETECTION_HEADONLY, 200.0f);
        waitForEnd(at);
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line4")), "its end is in Line4");
        assertEquals(List.of("Line3"), released, "only the Section all of it has left");

        s.dispatcher().terminateActiveTrain(at, true, false);
        s.waitFor(() -> line4.getState() == Section.FREE && west.getState() == Section.FREE,
                "released as the train is terminated");
    }

    /** Far enough into Main for all of it to be there. */
    @Test
    public void testHeadOnlyClear() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = run(TrainDetection.TRAINDETECTION_HEADONLY, 900.0f);
        s.waitForStop(at, train);
        s.waitFor(() -> released.size() == 3, "all released behind it");
        assertEquals(List.of("Line3", "Line4", "West"), released);
    }

    /** The Section in the middle shows empty, between the loco in Main and the last wagon in Line4. */
    @Test
    public void testHeadAndTailSectionBetween() throws IOException, NamedBean.BadNameException {
        ActiveTrain at = run(TrainDetection.TRAINDETECTION_HEADANDTAIL, 250.0f);
        waitForEnd(at);
        assertEquals(jmri.Block.OCCUPIED, s.block("Line4").getState(), "its last wagon is in Line4");
        assertEquals(jmri.Block.UNOCCUPIED, s.block("West").getState(), "only wagons not detected in West");
        assertEquals(List.of("Line3"), released, "West still has wagons in it");
    }

    /** With Auto Release off, it is for the dispatcher: Release in the Allocated Sections table works. */
    @Test
    public void testAutoReleaseOff() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setAutoRelease(false);
        ActiveTrain at = run(TrainDetection.TRAINDETECTION_HEADONLY, 200.0f);
        s.dispatcher().setAutoRelease(false);
        waitForEnd(at);
        assertFalse(released.contains("Line4"), "its end is in Line4");
        AllocatedSection as = at.getAllocatedSectionList().stream().filter(a -> a.getSection() == line4).findFirst()
                .orElseThrow();
        int row = s.dispatcher().getAllocatedSectionsList().indexOf(as);
        jmri.util.ThreadingUtil.runOnGUI(() -> s.dispatcher().releaseAllocatedSectionFromTable(row));
        s.waitFor(() -> released.contains("Line4"), "released by hand");
    }

    /**
     * Two trains, their wagons not detected, go nearly all the way round the
     * loop one behind the other: each gets every Section the other has left.
     */
    @Test
    public void testNobodyWaitsForGood() throws IOException, NamedBean.BadNameException {
        String[] names = {"Line1", "Line2", "Line3", "Line4", "West", "Main", "East"};
        Section[] loop = new Section[names.length];
        for (int i = 0; i < names.length; i++) {
            loop[i] = s.section(names[i], names[(i + names.length - 1) % names.length], names[i]);
        }
        SimulationTestLayouts.Loco second = SimulationTestLayouts.Loco.TANK;
        TrainDetection headOnly = TrainDetection.TRAINDETECTION_HEADONLY;
        train = place(headOnly, LOCO, "Line3", "Line2", 840);
        VirtualTrain next = place(headOnly, second, "Line1", "East", 840);
        ActiveTrain at = s.run(info(s.transit("First", loop[2], loop[3], loop[4], loop[5], loop[6], loop[0], loop[1]),
                LOCO, headOnly, "Line3", "Line2", 650.0f));
        ActiveTrain nextAt = s.run(info(s.transit("Second", loop[0], loop[1], loop[2], loop[3], loop[4], loop[5]),
                second, headOnly, "Line1", "Main", 900.0f));
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE && nextAt.getStatus() == ActiveTrain.DONE,
                "both trips done");
        assertEquals(s.block("Line2"), SimulationTestUtil.truth(train).getFrontBlock());
        assertEquals(s.block("Main"), SimulationTestUtil.truth(next).getFrontBlock());
        s.dispatcher().terminateActiveTrain(nextAt, true, false);
        s.dispatcher().terminateActiveTrain(at, true, false);
        s.waitFor(() -> s.dispatcher().getActiveTrainsList().isEmpty(), "both trains ended");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        // a stop 200 mm in is a little less than the loco's momentum needs from the speed it comes in at
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel can't slow from");
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
