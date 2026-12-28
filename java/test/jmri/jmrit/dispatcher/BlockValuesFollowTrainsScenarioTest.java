package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Transit;
import jmri.implementation.BlockValuesFollowTrains;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Block values that follow train tracking, with a simulated train Dispatcher
 * runs on {@link SimulationTestLayouts#loopWithPassingLoop()}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class BlockValuesFollowTrainsScenarioTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;

    /**
     * As a train leaves Line1 for Line2, Line2 is given another train's value,
     * as by a wrong neighbour. It is put right, passed along right to Line3,
     * and gone from Line1 and Line2 once the train has left them.
     */
    @Test
    public void testAWrongValueIsPutRightBehindARunningTrain() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(BlockValuesFollowTrains.class).setActive(true);
        VirtualTrain train = run();
        Object value = s.block("Line1").getValue();
        assertNotNull(value, "Dispatcher named it");
        s.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "into Line2");
        ThreadingUtil.runOnLayout(() -> s.block("Line2").followValue("Another"));
        s.waitFor(() -> value.equals(s.block("Line2").getValue()), "put right");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3"), "into Line3");
        s.waitFor(() -> s.block("Line2").getState() == Block.UNOCCUPIED, "out of Line2");
        s.waitFor(() -> s.block("Line1").getValue() == null && s.block("Line2").getValue() == null, "gone from both");
        assertEquals(value, s.block("Line3").getValue());
    }

    /** Off, as it is unless chosen, the wrong value goes on with the train as before. */
    @Test
    public void testOffAWrongValueIsPassedAlong() throws IOException, NamedBean.BadNameException {
        run();
        s.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "into Line2");
        ThreadingUtil.runOnLayout(() -> s.block("Line2").followValue("Another"));
        s.waitFor(() -> s.block("Line3").getState() == Block.OCCUPIED, "into Line3");
        s.waitFor(() -> "Another".equals(s.block("Line3").getValue()), "passed along");
    }

    private VirtualTrain run() throws IOException, NamedBean.BadNameException {
        Transit transit = s.transit("Way", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"),
                s.section("Line3", "Line2", "Line3"));
        VirtualTrain train = s.place("Train", LOCO, 200, "Line1", "East", 400);
        s.run(s.trainInfo(transit, LOCO, 200, "Line1", "Line3"));
        return train;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(BlockValuesFollowTrains.class).setActive(false);
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
