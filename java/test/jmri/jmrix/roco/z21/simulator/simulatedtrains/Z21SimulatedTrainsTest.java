package jmri.jmrix.roco.z21.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
import jmri.jmrix.ConnectionConfigManager;
import jmri.jmrix.roco.z21.Z21XNetThrottleManager;
import jmri.jmrix.roco.z21.simulator.Z21SimulatorAdapter;
import jmri.jmrix.roco.z21.simulator.Z21SimulatorConnectionConfig;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Simulated trains on a Z21 Simulator connection, made as the connection
 * preferences make it: driven by JMRI's Z21 throttle, whose messages reach the
 * simulated Z21 over the network.
 * <p>
 * The trains move in real time, so these tests assert the order of events and
 * the ground truth, never how long anything took.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class Z21SimulatedTrainsTest {

    private Z21SimulatorAdapter adapter;

    private DccThrottle throttle(int address) {
        ThrottleManager tm = InstanceManager.getList(ThrottleManager.class).stream()
                .filter(m -> m instanceof Z21XNetThrottleManager).findFirst().orElseThrow();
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
        Z21SimulationAdapter a = new Z21SimulationAdapter();
        assertEquals(List.of(Z21SimulationAdapter.speedSource(adapter)), a.getSpeedSources());
        assertTrue(a.getDetectorOutputs().isEmpty(), "the simulated Z21 has no detectors of its own");
    }

    @Test
    public void testIsASimulator() {
        assertTrue(new Z21SimulatorConnectionConfig(adapter).isSimulator(),
                "a profile with only a Z21 Simulator can have simulated trains placed");
    }

    @Test
    public void testNotOfferedWhenTheOptionLeavesItOut() {
        assertTrue(adapter.isForSimulatedTrains(), "used by default");
        String[] choices = adapter.getOptionChoices(Z21SimulatorAdapter.SIMULATED_TRAINS_OPTION);
        adapter.setOptionState(Z21SimulatorAdapter.SIMULATED_TRAINS_OPTION, choices[1]);
        assertFalse(adapter.isForSimulatedTrains());
        assertTrue(new Z21SimulationAdapter().getSpeedSources().isEmpty(), "no speed source");
    }

    @Test
    public void testZ21ThrottleDrivesTrain() {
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
        JUnitUtil.initConfigureManager();
        // a profile with only this connection: fully simulated
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        adapter = new Z21SimulatorAdapter();
        assertDoesNotThrow(() -> adapter.connect(), "Exception configuring server port");
        adapter.configure();
        JUnitUtil.waitFor(() -> InstanceManager.getList(ThrottleManager.class).stream()
                .anyMatch(m -> m instanceof Z21XNetThrottleManager), "Z21 throttle manager");
        InstanceManager.getDefault(ConnectionConfigManager.class).add(new Z21SimulatorConnectionConfig(adapter));
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        if (adapter.getSystemConnectionMemo() != null) {
            if (adapter.getSystemConnectionMemo().getTrafficController() != null) {
                adapter.getSystemConnectionMemo().getTrafficController().terminateThreads();
            }
            adapter.getSystemConnectionMemo().dispose();
        }
        adapter.terminateThread();
        JUnitUtil.waitThreadTerminated("z21.Z21TrafficController Transmit thread");
        JUnitUtil.waitThreadTerminated("z21.Z21XNetStreamPortController$1 Transmit thread");
        JUnitAppender.suppressWarnMessageStartsWith("Timeout on reply to message:");
        adapter.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
