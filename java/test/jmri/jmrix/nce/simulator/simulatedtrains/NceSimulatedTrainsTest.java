package jmri.jmrix.nce.simulator.simulatedtrains;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import jmri.Block;
import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.LocoAddress;
import jmri.Sensor;
import jmri.ThrottleListener;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.ConnectionConfigManager;
import jmri.jmrix.nce.NceSensor;
import jmri.jmrix.nce.NceSystemConnectionMemo;
import jmri.jmrix.nce.simulator.ConnectionConfig;
import jmri.jmrix.nce.simulator.SimulatorAdapter;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Simulated trains on an NCE Simulator connection, made as the connection
 * preferences make it: driven by JMRI's NCE throttle and reporting on NCE
 * sensors through AIU polls answered by the simulated command station.
 * <p>
 * The trains move in real time, so these tests assert the order of events and
 * the ground truth, never how long anything took. The sensors are inputs 1
 * to 4 of AIU 1, polled together.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class NceSimulatedTrainsTest {

    private SimulatorAdapter adapter;
    private NceSystemConnectionMemo memo;
    private final List<String> changes = new CopyOnWriteArrayList<>();
    private final List<Sensor> recorded = new ArrayList<>();
    private final PropertyChangeListener recorder = e -> {
        if (Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())) {
            Sensor s = (Sensor) e.getSource();
            int st = s.getKnownState();
            if (st == Sensor.ACTIVE || st == Sensor.INACTIVE) {
                changes.add(s.getUserName() + (st == Sensor.ACTIVE ? " active" : " inactive"));
            }
        }
    };

    /** Blocks A, B, C, D in a line, with sensors NS1:1 to NS1:4, the last inverted if asked. */
    private Block[] line(boolean lastInverted) throws JmriException {
        String[] names = {"A", "B", "C", "D"};
        Block[] b = SimulationTestUtil.line(500, names);
        for (int i = 0; i < b.length; i++) {
            Sensor s = memo.getSensorManager().provideSensor("NS1:" + (1 + i));
            String name = names[i];
            boolean inverted = lastInverted && i == b.length - 1;
            ThreadingUtil.runOnLayoutWithJmriException(() -> {
                s.setUserName(name);
                s.setInverted(inverted);
                s.setKnownState(Sensor.INACTIVE);
            });
            b[i].setSensor(s.getSystemName());
            s.addPropertyChangeListener(recorder);
            recorded.add(s);
        }
        return b;
    }

    private DccThrottle throttle(int address) {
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
        ThreadingUtil.runOnLayout(
                () -> memo.getThrottleManager().requestThrottle(new DccLocoAddress(address, false), l, false));
        JUnitUtil.waitFor(() -> found.get() != null, "throttle for " + address);
        return found.get();
    }

    private static void assertBefore(List<String> list, String first, String then) {
        int a = list.indexOf(first);
        int b = list.indexOf(then);
        assertTrue(a >= 0, first + " in " + list);
        assertTrue(b >= 0, then + " in " + list);
        assertTrue(a < b, first + " before " + then + " in " + list);
    }

    @Test
    public void testOffered() {
        NceSimulationAdapter a = new NceSimulationAdapter();
        assertEquals(List.of(NceSimulationAdapter.speedSource(adapter)), a.getSpeedSources());
        assertEquals(List.of(NceSimulationAdapter.sensorOutput(adapter)), a.getDetectorOutputs());
    }

    @Test
    public void testNotOfferedWhenTheOptionLeavesItOut() {
        assertTrue(adapter.isForSimulatedTrains(), "used by default");
        String[] choices = adapter.getOptionChoices(SimulatorAdapter.SIMULATED_TRAINS_OPTION);
        adapter.setOptionState(SimulatorAdapter.SIMULATED_TRAINS_OPTION, choices[1]);
        assertFalse(adapter.isForSimulatedTrains());
        NceSimulationAdapter a = new NceSimulationAdapter();
        assertTrue(a.getSpeedSources().isEmpty(), "no speed source");
        assertTrue(a.getDetectorOutputs().isEmpty(), "no sensor output");
    }

    @Test
    public void testReportsOnlyThisConnectionsNumberedSensors() throws JmriException {
        NceSimulatedSensorOutput out = NceSimulationAdapter.sensorOutput(adapter);
        Sensor ours = memo.getSensorManager().provideSensor("NS1:7");
        Sensor internal = InstanceManager.sensorManagerInstance().provideSensor("IS7");
        ThreadingUtil.runOnLayout(() -> {
            assertTrue(out.reports(ours));
            assertTrue(ours instanceof NceSensor);
            assertFalse(out.reports(internal), "not an Internal sensor");
        });
    }

    @Test
    public void testDetectorStartsClearWhateverTheSensorShows() throws JmriException {
        Sensor d = memo.getSensorManager().provideSensor("NS1:4");
        ThreadingUtil.runOnLayoutWithJmriException(() -> {
            d.setInverted(true);
            // as a poll answered with fixed values, before any input was set, can leave it
            d.setKnownState(Sensor.ACTIVE);
        });
        SimulatorAdapter spy = org.mockito.Mockito.spy(adapter);
        NceSimulatedSensorOutput out = new NceSimulatedSensorOutput(spy);
        ThreadingUtil.runOnLayout(() -> assertTrue(out.reports(d)));
        // no train there: the inverted sensor's input starts active, so the sensor shows its Block clear
        org.mockito.Mockito.verify(spy).setAiuInput(3, true);
        // occupied, then the layout copied again: the input stays as reported
        out.report(d, Sensor.ACTIVE, System.nanoTime());
        org.mockito.Mockito.verify(spy).setAiuInput(3, false);
        ThreadingUtil.runOnLayout(() -> assertTrue(out.reports(d)));
        org.mockito.Mockito.verify(spy, org.mockito.Mockito.times(1)).setAiuInput(3, true);
    }

    @Test
    public void testNceThrottleDrivesTrainPastAiuInputs() throws JmriException {
        Block[] b = line(true);
        // AIU inputs reach the sensors only when polled (about every 200 ms, longer on a busy machine), and the
        // changes found by one poll are reported in input order, B before C. So each change is kept well apart
        // from the next in time: 250 mm of travel at about 160 mm/s takes over 1.5 s, several polls, between C going
        // active and B going inactive, and again before D goes active.
        VirtualTrain t = SimulationTestUtil.train("T", 3, 250, 400);
        SimulationTestUtil.place(t, b[1], b[0], 300);
        JUnitUtil.waitFor(() -> changes.contains("B active"), "B reported in an AIU poll");
        // the inverted D may be reported active by a poll before its input is set: wait until it has settled
        JUnitUtil.waitFor(() -> recorded.get(3).getKnownState() == Sensor.INACTIVE, "D settled inactive");
        changes.removeIf(c -> c.startsWith("D "));

        DccThrottle th = throttle(3);
        ThreadingUtil.runOnLayout(() -> {
            th.setIsForward(true);
            th.setSpeedSetting(0.4f);
        });
        SimulationTestUtil.waitForFrontIn(t, b[3]);
        ThreadingUtil.runOnLayout(() -> th.setSpeedSetting(0f));
        SimulationTestUtil.waitForTruth(tr -> {
            SimulationTruth.TrainTruth tt = tr.getTrain(t);
            return tt != null && tt.getSpeedMmPerSecond() == 0;
        }, "T stopped");
        JUnitUtil.waitFor(() -> changes.contains("D active"), "D reported, though its sensor is inverted");

        assertBefore(changes, "B active", "C active");
        assertBefore(changes, "C active", "B inactive");
        assertBefore(changes, "B inactive", "D active");
        assertFalse(changes.contains("A active"), "A never entered: " + changes);
        assertEquals(b[3], SimulationTestUtil.truth(t).getFrontBlock());
        assertEquals(Sensor.ACTIVE, recorded.get(3).getKnownState());
        ThreadingUtil.runOnLayout(() -> th.release(null));
    }

    /** The NCE simulator threads running before this test's started. */
    private java.util.Set<Thread> before;

    private static java.util.Set<Thread> simulatorThreads() {
        java.util.Set<Thread> found = new java.util.HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if ("Nce Simulator".equals(t.getName()) && t.isAlive()) {
                found.add(t);
            }
        }
        return found;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        // a profile with only this connection: fully simulated
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        before = simulatorThreads();
        adapter = new SimulatorAdapter();
        memo = adapter.getSystemConnectionMemo();
        adapter.openPort("(None Selected)", "JMRI test");
        ThreadingUtil.runOnLayout(adapter::configure);
        InstanceManager.getDefault(ConnectionConfigManager.class).add(new ConnectionConfig(adapter));
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        for (Sensor s : recorded) {
            s.removePropertyChangeListener(recorder);
        }
        // stop the sensor manager's AIU poll thread first: left running, it goes on polling a stopped
        // traffic controller and warns of timeouts during later tests
        ThreadingUtil.runOnLayout(() -> memo.getSensorManager().dispose());
        memo.getNceTrafficController().terminateThreads();
        ThreadingUtil.runOnLayout(adapter::dispose);
        for (Thread t : simulatorThreads()) {
            if (!before.contains(t)) {
                JUnitUtil.waitThreadTerminated(t); // this test's simulator
            }
        }
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
