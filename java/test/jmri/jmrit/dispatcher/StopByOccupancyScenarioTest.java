package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Scenarios for stopping by Block occupancy in a Section of several Blocks,
 * with no stopping sensor and no speed profile: a train that fits is stopped
 * when the Block behind the track it needs empties (the Activate New Train
 * and Dispatcher help, as corrected, and {@code AutoActiveTrain}).
 * <p>
 * The destination Section is Line2, Line3, Line4 (700, 900 and 700 mm) of
 * {@link SimulationTestLayouts#loopWithPassingLoop()}. Where the train stops
 * is read from the ground truth, so these show whether it really ends up
 * within the Blocks it needs, which the tests with sensors set by hand can't.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StopByOccupancyScenarioTest {

    private DispatcherScenario s;

    private List<Block> runInto(double lengthMm, ActiveTrain.TrainDetection detection)
            throws IOException, NamedBean.BadNameException {
        Section line1 = s.section("Line1", "East", "Line1");
        Section line234 = s.section("Line2-4", null, "Line2", "Line3", "Line4");
        Transit t = s.transit("Line1 to Line4", line1, line234);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, lengthMm, "Line1", "East", 850);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, lengthMm, "Line1", "Line4");
        info.setTrainDetection(detection);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() != s.block("Line1"), "train away");
        s.waitForStop(at, train);
        return SimulationTestUtil.truth(train).getBlocks();
    }

    /** 1200 mm needs Line3 and Line4: stopped when Line2 empties. */
    @Test
    public void testTrainNeedingTwoOfThreeBlocks() throws IOException, NamedBean.BadNameException {
        List<Block> in = runInto(1200, ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN);
        assertEquals(List.of(s.block("Line4"), s.block("Line3")), in, "within the two Blocks it needs: " + s.events());
    }

    /** 500 mm fits in Line4: stopped when Line3 empties. */
    @Test
    public void testTrainNeedingOneOfThreeBlocks() throws IOException, NamedBean.BadNameException {
        List<Block> in = runInto(500, ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN);
        assertEquals(List.of(s.block("Line4")), in, "within the last Block: " + s.events());
    }

    /** The same with Head and Tail detection, which the code treats as Entire Train here. */
    @Test
    public void testHeadAndTailNeedingTwoOfThreeBlocks() throws IOException, NamedBean.BadNameException {
        List<Block> in = runInto(1200, ActiveTrain.TrainDetection.TRAINDETECTION_HEADANDTAIL);
        assertTrue(in.equals(List.of(s.block("Line4"), s.block("Line3"))), "within the two Blocks it needs: "
                + in + " " + s.events());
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
