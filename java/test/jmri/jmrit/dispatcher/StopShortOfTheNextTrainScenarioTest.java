package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrackPosition;
import jmri.Transit;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A train waits behind another, at a stopping sensor near the end of its
 * Section. Its decoder's momentum takes it further than the sensor leaves, from
 * Dispatcher's Stopping Speed.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopShortOfTheNextTrainScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;

    /**
     * The Section is Line4 and West, 950 mm, with its sensor as the front
     * enters West, 250 mm from the end. The train ran on some 130 mm into Main,
     * where the other stands: nothing shows that, as Main is occupied already.
     */
    @ParameterizedTest(name = "uses its speed profile {0}")
    @ValueSource(booleans = {false, true})
    public void testStopsInItsSection(boolean profile) throws IOException, NamedBean.BadNameException {
        VirtualTrain train = runToTheSensor(10.0, "West", profile);
        SimulationTruth.TrainTruth end = SimulationTestUtil.truth(train);
        assertEquals(s.block("West"), end.getFrontBlock(), "not into Main: " + end.getFrontPositionMm() + " mm into "
                + end.getFrontBlock().getDisplayName());
        assertTrue(end.getFrontPositionMm() >= 10.0, "at its sensor: " + end.getFrontPositionMm());
    }

    /** With its sensor 50 mm from the end, half the speed is still too much: it is slowed again. */
    @Test
    public void testStopsInItsSectionWithItsSensorAtTheEnd() throws IOException, NamedBean.BadNameException {
        SimulationTruth.TrainTruth end = SimulationTestUtil.truth(runToTheSensor(200.0, "West", false));
        assertEquals(s.block("West"), end.getFrontBlock(), "not into Main: " + end.getFrontPositionMm() + " mm into "
                + end.getFrontBlock().getDisplayName());
        assertTrue(end.getFrontPositionMm() >= 200.0, "at its sensor: " + end.getFrontPositionMm());
    }

    /** With 700 mm beyond the sensor there is room: it comes to it at the Stopping Speed, as before. */
    @Test
    public void testNotSlowedWhereThereIsRoom() throws IOException, NamedBean.BadNameException {
        VirtualTrain train = runToTheSensor(250.0, "Line4", false);
        SimulationTruth.TrainTruth end = SimulationTestUtil.truth(train);
        double past = end.getFrontPositionMm() + (end.getFrontBlock() == s.block("West") ? 700.0 : 0.0) - 250.0;
        assertTrue(past > 300.0, "stopped from the Stopping Speed, not half of it: ran on " + past + " mm");
    }

    private VirtualTrain runToTheSensor(double at, String block, boolean profile)
            throws IOException, NamedBean.BadNameException {
        s.dispatcher().setStoppingSpeedName("Slow");
        Section line123 = s.section("Line1-3", null, "Line1", "Line2", "Line3");
        Section wait = s.section("Line4-West", "Line3", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Sensor stop = InstanceManager.getDefault(SensorManager.class).provideSensor("ISSTOP");
        JUnitUtil.setBeanStateAndWait(stop, Sensor.INACTIVE);
        new TrackPosition(s.block(block), s.block("Line4".equals(block) ? "Line3" : "Line4"), at).setOn(stop);
        wait.setForwardStoppingSensorName(stop.getSystemName());
        Transit transit = s.transit("Round to Main", line123, wait, main);

        s.place("Other", SimulationTestLayouts.Loco.TANK, 200, "Main", "West", 700);
        // CV4 20: about 18 s from full speed to a stand
        RosterEntry re = SimulationTestLayouts.rosterEntry(DIESEL);
        File file = new File(Roster.getDefault().getRosterFilesLocation(), re.getId() + ".xml");
        String xml = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        String withCv4 = xml.replaceAll("(<CVvalue name=\"4\" value=\")\\d+", "$1" + 20);
        assertTrue(!xml.equals(withCv4), "the roster file has a CV4 to change");
        Files.writeString(file.toPath(), withCv4, StandardCharsets.UTF_8);
        VirtualTrain train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(re).length(200).build())
                .length(300).build();
        SimulationTestUtil.place(train, s.block("Line1"), s.block("East"), 400);
        s.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "Goods shown in Line1");

        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line1", "Main");
        info.setMaxSpeed(0.4f);
        info.setUseSpeedProfile(profile);
        ActiveTrain active = s.run(info);
        s.waitFor(() -> stop.getKnownState() == Sensor.ACTIVE, "at its stopping sensor");
        s.waitFor(() -> SimulationTestUtil.isStanding(train), "standing");
        assertEquals(ActiveTrain.WAITING, active.getStatus(), "waits for Main");
        return train;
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
