package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Timebase;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * How a train is chosen and when it starts, as the Activate New Train help
 * describes it, run on the simulated loop from Line2 to Line3.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class TrainStartScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;
    private Transit transit;
    private Timebase clock;

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    /**
     * A train not in the roster, by its DCC address (Trains From User).
     */
    @Test
    public void testTrainByItsAddress() throws Exception {
        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line2", "Line3");
        info.setTrainFromRoster(false);
        info.setTrainFromUser(true);
        info.setRosterId("");
        info.setTrainName("Special");
        info.setTrainUserName("Special");
        info.setDccAddress(SimulationTestLayouts.rosterEntry(DIESEL).getDccAddress());
        s.run(info);
        s.waitFor(() -> front() == s.block("Line3"), "runs into Line3");
    }

    /**
     * Delayed Start at a time of the fast clock: before then the train has only
     * the Section it stands in allocated, and it starts then.
     */
    @Test
    public void testStartsAtItsTime() throws Exception {
        clock.setTime(LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant());
        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line2", "Line3");
        info.setDelayedStart(ActiveTrain.TIMEDDELAY);
        info.setDepartureTimeHr(10);
        info.setDepartureTimeMin(5);
        // the clock has to run, or Dispatcher asks whether to start it
        clock.setRun(true);
        ActiveTrain at = s.run(info);
        s.dispatcher().queueWaitForEmpty();
        List<String> allocated = at.getAllocatedSectionList().stream().map(as -> as.getSection().getUserName())
                .collect(Collectors.toList());
        assertEquals(List.of("Line2"), allocated, "only the Section it stands in before its time");
        assertEquals(0.0, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), "stands");

        // a fast minute a second
        clock.setRate(60);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "starts");
        LocalTime now = LocalTime.ofInstant(Instant.ofEpochMilli(clock.getTime().getTime()), ZoneId.systemDefault());
        assertTrue(!now.isBefore(LocalTime.of(10, 5)), "not before its time: " + now);
        s.waitFor(() -> front() == s.block("Line3"), "runs into Line3");
        assertEquals("Line3", at.getEndBlock().getUserName(), "its destination");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        clock = InstanceManager.getDefault(Timebase.class);
        clock.setRun(false);
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        transit = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"));
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 600);
    }

    @AfterEach
    public void tearDown() {
        clock.setRun(false);
        s.dispose();
        JUnitUtil.tearDown();
    }
}
