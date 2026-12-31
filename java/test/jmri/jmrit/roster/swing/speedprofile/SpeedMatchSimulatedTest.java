package jmri.jmrit.roster.swing.speedprofile;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.ConcurrentHashMap;

import jmri.AddressedProgrammer;
import jmri.AddressedProgrammerManager;
import jmri.Block;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrix.bachrus.speedmatcher.StartingMomentum;
import jmri.progdebugger.DebugProgrammerManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A speed match of a simulated train over the Blocks of a simulated layout, in
 * real time, on {@link SimulationTestLayouts#loopWithPassingLoop()}. The
 * simulated loco has momentum, which obeys CV3 and CV4 as written. It has no
 * speed table, so its throttle here has one: it turns each setting into what
 * the table written gives, as the decoder would. Three steps are measured, to
 * save time.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(420)
public class SpeedMatchSimulatedTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;
    private static final int[] STEPS = {8, 16, 28};

    private SimulationTestLayout layout;
    private DebugProgrammerManager programmers;
    private final Map<Integer, Integer> cvs = new ConcurrentHashMap<>();
    private volatile String outcome;
    private float sent;
    private int mistimed = 0;
    private volatile SortedMap<Integer, float[]> profile;

    /** What the speed table written makes of a throttle setting. */
    private float effective(float setting, boolean forward) {
        int[] table = new int[29];
        for (int n = 1; n <= 28; n++) {
            table[n] = cvs.get(66 + n);
        }
        double trim = forward ? 1 : cvs.getOrDefault(95, 128) / 128.0;
        double position = 1 + (Math.round(setting * 126) - 1) * 27 / 125.0;
        return (float) Math.min(1, trim * SpeedTableSearchTest.inForce(table, position) / 255);
    }

    /** The loco's throttle, as if its decoder had the speed table written. */
    private DccThrottle throughTable(DccThrottle real) {
        return (DccThrottle) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DccThrottle.class},
                (proxy, method, args) -> {
                    if ("setSpeedSetting".equals(method.getName())) {
                        float setting = (Float) args[0];
                        if (setting > 0) {
                            args = new Object[]{effective(setting, real.getIsForward())};
                        }
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
    }

    @Test
    public void testMatched() throws IOException {
        RosterEntry re = SimulationTestLayouts.rosterEntry(LOCO);
        VirtualTrain train = VirtualTrain.builder("Matched").loco(SimulatedLoco.builder(re).length(200).build())
                .length(200).build();
        Block line1 = layout.block("Line1");
        SimulationTestUtil.place(train, line1, layout.block("East"), 500);
        JUnitUtil.waitFor(() -> line1.getState() == Block.OCCUPIED, "shown in Line1");
        assertEquals(6, LOCO.getCvs().get(3), "it has momentum");

        DccThrottle real = SimulationTestUtil.throttle(LOCO.getAddress().getNumber());
        DccThrottle throttle = throughTable(real);
        AddressedProgrammer programmer = programmers.getAddressedProgrammer(LOCO.getAddress());
        assertNotNull(programmer);
        TimedBlockRuns runs = new TimedBlockRuns(throttle, line1.getSensor(), layout.block("Line2").getSensor(),
                layout.block("Line3").getSensor(), 700, 0, 0.4f, SpeedMatchPanel::getSpreadSeconds, System::nanoTime) {
            /**
             * If this computer stalls as a sensor changes, the time is wrong though the train isn't: such a run is
             * made again. A fault in the timing would be there every time.
             */
            @Override
            public void run(float setting, boolean forward, double timeout, SpeedRuns.Listener l) {
                super.run(setting, forward, timeout, new SpeedRuns.Listener() {
                    @Override
                    public void measured(double speed, double uncertainty) {
                        double truth = forward ? re.getSpeedProfile().getForwardSpeed(sent)
                                : re.getSpeedProfile().getReverseSpeed(sent);
                        if (Math.abs(speed / truth - 1) > 0.03 && ++mistimed <= 3) {
                            run(setting, forward, timeout, l);
                        } else {
                            assertEquals(1, speed / truth, 0.03, "timed right: " + speed + ", not " + truth);
                            l.measured(speed, uncertainty);
                        }
                    }

                    @Override
                    public void failed(String reason) {
                        l.failed(reason);
                    }
                });
                // what the loco is sent for the run itself, not for being taken back across first
                sent = effective(setting, forward);
            }
        };
        runs.runOnMs = 700;
        runs.stopMs = 300;
        SpeedMatch match = new SpeedMatch(programmer, runs, new ThrottleSteps(126, 1 / 126f), 700, 0,
                new SpeedMatch.Options(p -> 11 * p, new StartingMomentum(6, 4), false, true, 0),
                new SpeedMatch.Listener() {
            @Override
            public void status(String status) {
            }

            @Override
            public void profiled(SortedMap<Integer, float[]> speeds) {
                profile = speeds;
            }

            @Override
            public void finished(String how, String details) {
                outcome = how;
            }
        }, STEPS);
        match.writeIntervalMs = 5;
        ThreadingUtil.runOnLayout(() -> match.start());
        int before = JUnitUtil.WAITFOR_MAX_DELAY;
        JUnitUtil.WAITFOR_MAX_DELAY = 400000;
        try {
            JUnitUtil.waitFor(() -> outcome != null, "matched");
        } finally {
            JUnitUtil.WAITFOR_MAX_DELAY = before;
        }
        assertTrue(outcome.startsWith("Match done"), outcome);
        assertEquals(6, cvs.get(3), "momentum back");
        assertEquals(4, cvs.get(4), "momentum back");
        assertEquals(3, profile.size());
        double[] positions = new ThrottleSteps(126, 1 / 126f).getPositions();
        for (int n : STEPS) {
            float[] v = profile.get(Math.round(new ThrottleSteps(126, 1 / 126f).getSetting(n) * 1000));
            double wanted = 11 * positions[n];
            assertEquals(1, v[0] / wanted, 0.035, "step " + n + " forward: " + v[0] + ", not " + wanted);
            assertEquals(1, v[1] / wanted, 0.05, "step " + n + " in reverse: " + v[1] + ", not " + wanted);
        }
        assertTrue(cvs.get(95) > 128, "it is slower in reverse, so it is trimmed up: " + cvs.get(95));
        ThreadingUtil.runOnLayout(() -> real.setSpeedSetting(0));
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        SimulationTestLayouts.setUpProfile(folder);
        programmers = new DebugProgrammerManager();
        InstanceManager.store(programmers, AddressedProgrammerManager.class);
        programmers.addAddressedWriteListener((isLong, address, cv, value) -> cvs.put(cv, value));
        layout = SimulationTestLayouts.loopWithPassingLoop();
    }

    @AfterEach
    public void tearDown() {
        SimulationTestUtil.removeTrains();
        layout.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
