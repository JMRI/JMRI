package jmri.jmrix.tams.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.ThrottleListener;
import jmri.ThrottleManager;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.AbstractMRTrafficController;
import jmri.jmrix.ConnectionConfigManager;
import jmri.jmrix.tams.TamsSystemConnectionMemo;
import jmri.jmrix.tams.simulator.ConnectionConfig;
import jmri.jmrix.tams.simulator.SimulatorAdapter;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Simulated trains on a TAMS Simulator connection, made as the connection
 * preferences make it: driven by JMRI's TAMS throttle.
 * <p>
 * The trains move in real time, so these tests assert the order of events and
 * the ground truth, never how long anything took.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class TamsSimulatedTrainsTest {

    private SimulatorAdapter adapter;
    private TamsSystemConnectionMemo memo;

    private DccThrottle throttle(int address) {
        ThrottleManager tm = memo.get(ThrottleManager.class);
        AtomicReference<DccThrottle> found = new AtomicReference<>();
        ThrottleListener l = new ThrottleListener() {
            @Override
            public void notifyThrottleFound(DccThrottle t) {
                found.set(t);
            }

            @Override
            public void notifyFailedThrottleRequest(LocoAddress a, String reason) {
                throw new IllegalStateException("throttle for " + a + " refused: " + reason);
            }

            @Override
            public void notifyDecisionRequired(LocoAddress a, DecisionType question) {
                throw new IllegalStateException("throttle for " + a + " needs a decision: " + question);
            }
        };
        ThreadingUtil.runOnLayout(() -> tm.requestThrottle(new DccLocoAddress(address, false), l, false));
        JUnitUtil.waitFor(() -> found.get() != null, "throttle for " + address);
        return found.get();
    }

    @Test
    public void testOffered() {
        TamsSimulationAdapter a = new TamsSimulationAdapter();
        assertEquals(List.of(TamsSimulationAdapter.speedSource(adapter)), a.getSpeedSources());
        assertTrue(a.getDetectorOutputs().isEmpty(), "no detectors of its own");
    }

    @Test
    public void testNotOfferedWhenTheOptionLeavesItOut() {
        assertTrue(adapter.isForSimulatedTrains(), "used by default");
        String[] choices = adapter.getOptionChoices(SimulatorAdapter.SIMULATED_TRAINS_OPTION);
        adapter.setOptionState(SimulatorAdapter.SIMULATED_TRAINS_OPTION, choices[1]);
        assertFalse(adapter.isForSimulatedTrains());
        assertTrue(new TamsSimulationAdapter().getSpeedSources().isEmpty(), "no speed source");
    }

    @Test
    public void testTamsThrottleDrivesTrain() {
        Block[] b = SimulationTestUtil.line(500, "A", "B", "C", "D");
        VirtualTrain t = SimulationTestUtil.train("T", 3, 100, 400);
        SimulationTestUtil.place(t, b[1], b[0], 150);
        DccThrottle th = throttle(3);
        ThreadingUtil.runOnLayout(() -> {
            th.setIsForward(true);
            th.setSpeedSetting(0.5f);
        });
        SimulationTestUtil.waitForFrontIn(t, b[3]);
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0f));
        SimulationTestUtil.waitForTruth(tr -> {
            SimulationTruth.TrainTruth tt = tr.getTrain(t);
            return tt != null && tt.getSpeedMmPerSecond() == 0;
        }, "T stopped");
        assertEquals(b[3], SimulationTestUtil.truth(t).getFrontBlock());
        ThreadingUtil.runOnLayout(() -> th.release(null));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        // a profile with only this connection: fully simulated
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        adapter = new SimulatorAdapter();
        memo = adapter.getSystemConnectionMemo();
        adapter.openPort("", "");
        adapter.configure();
        InstanceManager.getDefault(ConnectionConfigManager.class).add(new ConnectionConfig(adapter));
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        memo.getTrafficController().terminateThreads();
        adapter.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        // a computer that stalls can make a reply late, which is no fault here: it may then come when none is waited for
        JUnitAppender.suppressMessagesContaining("Timeout on reply to message:", "timeout flushes receive buffer:",
                "reply complete in unexpected state: " + AbstractMRTrafficController.IDLESTATE + " ");
        JUnitUtil.tearDown();
    }
}
