package jmri.jmrit.simulation;

import jmri.Block;
import jmri.DccThrottle;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Faults on simulated trains moving in real time, on the Internal connection.
 * <p>
 * The trains move in real time, so these tests assert the order of events
 * and the ground truth, never how long anything took.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SimulatedFaultsRealTimeTest {

    /** The mover goes on until a random drop-out ends, though the train in it stands. */
    @Test
    public void testRandomDropOutEndsWhileNothingMoves() {
        Block[] b = SimulationTestUtil.line(600, "RA", "RB");
        SimulationTestUtil.layout().getFaults().dropOutAtRandom(7L, 1.0, 600); // the whole of each Block
        VirtualTrain t = VirtualTrain.builder("Stands").loco(SimulatedLoco.builder(SimulationTestUtil.address(3))
                .length(100).fullSpeed(400).build()).length(300).detection(Detection.entireTrain()).build();
        SimulationTestUtil.place(t, b[0], null, 350);
        DccThrottle th = SimulationTestUtil.throttle(3);
        ThreadingUtil.runOnLayout(() -> {
            th.setIsForward(true);
            th.setSpeedSetting(0.1f);
        });
        JUnitUtil.waitFor(() -> b[0].getState() == Block.UNOCCUPIED, "lost");
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0f));
        JUnitUtil.waitFor(() -> b[0].getState() == Block.OCCUPIED, "seen again, standing");
        Assertions.assertEquals(b[0], SimulationTestUtil.truth(t).getFrontBlock());
        ThreadingUtil.runOnLayout(() -> th.release(null));
    }

    @Test
    public void testBreakawayInRealTime() {
        Block[] b = SimulationTestUtil.line(500, "A", "B", "C");
        VirtualTrain t = VirtualTrain.builder("T")
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(3)).length(100).fullSpeed(400).build())
                .length(300).detection(Detection.entireTrain()).build();
        SimulationTestUtil.place(t, b[0], null, 450);
        DccThrottle th = SimulationTestUtil.throttle(3);
        ThreadingUtil.runOnLayout(() -> {
            th.setIsForward(true);
            th.setSpeedSetting(0.5f);
        });
        SimulationTestUtil.waitForFrontIn(t, b[1]);
        VirtualTrain rear = SimulationTestUtil.layout().getFaults().breakaway(t, 150);
        SimulationTestUtil.waitForTruth(tr -> {
            SimulationTruth.TrainTruth tt = tr.getTrain(rear);
            return tt != null && tt.getSpeedMmPerSecond() == 0;
        }, "the stock coasted to a stand");
        SimulationTestUtil.waitForFrontIn(t, b[2]);
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0f));
        SimulationTestUtil.waitForTruth(tr -> {
            SimulationTruth.TrainTruth tt = tr.getTrain(t);
            return tt != null && tt.getSpeedMmPerSecond() == 0;
        }, "the front part stopped");
        SimulationTruth.TrainTruth stock = SimulationTestUtil.truth(rear);
        Assertions.assertFalse(stock.getBlocks().contains(b[2]), "the stock stayed behind: " + stock.getBlocks());
        Assertions.assertEquals(b[2], SimulationTestUtil.truth(t).getFrontBlock(), "the front part ran on");
        Assertions.assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty());
        ThreadingUtil.runOnLayout(() -> th.release(null));
    }

    /**
     * Commands come while track power is off, to a train that is stopped by it
     * and to one that stands. Told to go once power is back, the first starts
     * then: it doesn't make up for the time it stood.
     */
    @Test
    public void testNoTimeMadeUpAfterPowerOff() throws jmri.JmriException {
        Block[] b = SimulationTestUtil.line(3000, "A", "B");
        VirtualTrain t = SimulationTestUtil.train("T", 3, 100, 200);
        VirtualTrain standing = SimulationTestUtil.train("Standing", 4, 100, 200);
        SimulationTestUtil.place(t, b[0], null, 250);
        SimulationTestUtil.place(standing, b[1], b[0], 2900);
        DccThrottle th = SimulationTestUtil.throttle(3);
        DccThrottle other = SimulationTestUtil.throttle(4);
        ThreadingUtil.runOnLayout(() -> {
            th.setIsForward(true);
            other.setIsForward(true);
            th.setSpeedSetting(0.5f);
        });
        SimulationTestUtil.waitForTruth(tr -> tr.getTrain(t).getFrontPositionMm() > 350, "running");
        SimulationTestUtil.layout().getFaults().setTrackPower(false, false);
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0f));
        JUnitUtil.waitFor(200);
        ThreadingUtil.runOnLayout(() -> other.setIsForward(false)); // still at speed 0
        JUnitUtil.waitFor(4000);
        double at = SimulationTestUtil.truth(t).getFrontPositionMm();
        SimulationTestUtil.layout().getFaults().setTrackPower(true, false);
        JUnitUtil.waitFor(200);
        long told = System.nanoTime();
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0.1f));
        JUnitUtil.waitFor(300);
        double moved = SimulationTestUtil.truth(t).getFrontPositionMm() - at;
        double seconds = (System.nanoTime() - told) / 1e9;
        Assertions.assertTrue(moved >= 0 && moved < 100 * seconds, moved + " mm in " + seconds + " s");
        ThreadingUtil.runOnLayout(() -> {
            th.setSpeedSetting(0f);
            th.release(null);
            other.release(null);
        });
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        SimulationTestUtil.setUpSimulatedProfile();
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        SimulationTestUtil.layout().getFaults().clearAll();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
