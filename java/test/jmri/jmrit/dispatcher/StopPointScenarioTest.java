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
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Scenarios for which way of stopping wins in a Section with a Stop Point, as
 * {@code AutoActiveTrain.planStopByDistance} decides: the Stop Point replaces
 * stopping by Block occupancy; a stopping sensor still stops the train,
 * unless Override stop sensors is chosen; at the destination, Stop by
 * distance into destination section replaces the Stop Point.
 * <p>
 * A 300 mm train with a speed profile runs from Line1 into the Section
 * Line2, Line3, Line4 (700, 900 and 700 mm) of
 * {@link SimulationTestLayouts#loopWithPassingLoop()}, whose forward Stop
 * Point is 1800 mm, 200 mm into Line4. Where it stops is read from the
 * ground truth; the profile and the simulated loco agree, so it should stop
 * close to the point, within the tolerance allowed here.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopPointScenarioTest {

    private static final double TOLERANCE_MM = 150;

    private DispatcherScenario s;
    private Section line234;

    private SimulationTruth.TrainTruth run(TrainInfoChange change) throws IOException, NamedBean.BadNameException {
        Section line1 = s.section("Line1", "East", "Line1");
        line234 = s.section("Line2-4", null, "Line2", "Line3", "Line4");
        line234.setStopPointMm(Section.FORWARD, 1800);
        Transit t = s.transit("Line1 to Line4", line1, line234);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 500);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Line4");
        info.setMinReliableOperatingSpeed(0.1f);
        change.apply(info);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() != s.block("Line1"), "train away");
        s.waitForStop(at, train);
        return SimulationTestUtil.truth(train);
    }

    private interface TrainInfoChange {
        void apply(TrainInfo info);
    }

    private void assertStoppedAt(SimulationTruth.TrainTruth t, String block, double mm) {
        assertEquals(s.block(block), t.getFrontBlock(), "front in " + block + ": " + s.events());
        assertEquals(mm, t.getFrontPositionMm(), TOLERANCE_MM, "front " + mm + " mm into " + block);
    }

    @Test
    public void testStopsAtTheStopPoint() throws IOException, NamedBean.BadNameException {
        assertStoppedAt(run(info -> { }), "Line4", 200);
    }

    @Test
    public void testStoppingSensorStillStopsTheTrain() throws IOException, NamedBean.BadNameException {
        SimulationTruth.TrainTruth t = run(info -> line234Sensor());
        assertEquals(s.block("Line4"), t.getFrontBlock(), "stopped once the sensor went active: " + s.events());
        assertTrue(t.getFrontPositionMm() < 200 - TOLERANCE_MM / 2,
                "short of the Stop Point, at the sensor: " + t.getFrontPositionMm() + " mm into Line4");
    }

    @Test
    public void testOverrideStopSensorsStopsAtTheStopPoint() throws IOException, NamedBean.BadNameException {
        assertStoppedAt(run(info -> {
            line234Sensor();
            info.setUseStopSensor(false);
        }), "Line4", 200);
    }

    @Test
    public void testStopByDistanceAtTheDestinationReplacesTheStopPoint()
            throws IOException, NamedBean.BadNameException {
        // 1000 mm into the Section: 300 mm into Line3
        assertStoppedAt(run(info -> info.setStopByDistanceMm(1000)), "Line3", 300);
    }

    /** Use Line4's own detection sensor as the Section's forward stopping sensor: active as the train enters Line4. */
    private void line234Sensor() {
        line234.setForwardStoppingSensorName("ISLine4");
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
