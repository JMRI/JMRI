package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import jmri.Block;
import jmri.NamedBean;
import jmri.Section;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train stopping by distance, where JMRI is busy as its head enters a
 * Block, or its tail leaves one, and Dispatcher hears of it late. The train
 * has run on meanwhile, and Dispatcher allows for it.
 * <p>
 * Dispatcher runs a simulated train on the test loop, from Line4 through
 * West into Main, to stop 900 mm into Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class LateBlockChangeScenarioTest {

    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;

    private DispatcherScenario s;

    @Test
    public void testHeadEnters() throws IOException, NamedBean.BadNameException {
        assertStops("Main", Block.OCCUPIED, ActiveTrain.TrainDetection.TRAINDETECTION_HEADONLY);
    }

    @Test
    public void testTailLeaves() throws IOException, NamedBean.BadNameException {
        assertStops("West", Block.UNOCCUPIED, ActiveTrain.TrainDetection.TRAINDETECTION_WHOLETRAIN);
    }

    /** JMRI is busy for half a second as a Block changes to a state. */
    private void assertStops(String late, int state, ActiveTrain.TrainDetection detection)
            throws IOException, NamedBean.BadNameException {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line3", 400);
        TrainInfo info = s.trainInfo(s.transit("To Main", line4, west, main), SimulationTestLayouts.Loco.DIESEL, 300,
                "Line4", "Main");
        info.setTrainDetection(detection);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setStopByDistanceMm(900.0f);
        info.setMaxSpeed(0.6f);
        // before Dispatcher listens to the Block, and in the same way, so it hears of the change after this
        AtomicBoolean was = new AtomicBoolean();
        s.block(late).addPropertyChangeListener(e -> {
            if (Block.PROPERTY_STATE.equals(e.getPropertyName()) && Integer.valueOf(state).equals(e.getNewValue())
                    && !was.getAndSet(true)) {
                long until = System.nanoTime() + 500_000_000L;
                while (until - System.nanoTime() > 0) {
                    LockSupport.parkNanos(until - System.nanoTime());
                }
            }
        });
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        // with Dispatcher hearing late, train tracking's reckoning and the tail may not agree
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        assertEquals(900.0, SimulationTestUtil.truth(train).getFrontPositionMm(), ALLOWED_MM, "stopped so far into Main");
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
