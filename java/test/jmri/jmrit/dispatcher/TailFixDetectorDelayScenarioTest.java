package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.Transit;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.simulation.InternalSensorOutput;
import jmri.jmrit.simulation.SimulatedDetectorOutput;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train stopping by distance, with Reckon Position in Block, on a layout
 * whose detectors are slow to report a Block empty. Its tail leaving a Block
 * puts its head the train's length beyond that Block; Dispatcher hears of it
 * late, by the detector's delay, and the train has run on meanwhile. With the
 * detector's delay given to train tracking, the distance run on is allowed
 * for.
 * <p>
 * Dispatcher runs a simulated 300 mm train round the test loop to stop 900 mm
 * into Main (1200 mm) by distance. Every detector reports its Block empty
 * {@value #EMPTY_LATE_MS} ms after the train has left it.
 */
@DisabledIfHeadless
public class TailFixDetectorDelayScenarioTest {

    private static final float TARGET_MM = 900.0f;
    private static final int EMPTY_LATE_MS = 400;
    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;

    private DispatcherScenario s;
    private ScheduledExecutorService detectors;

    /**
     * With each detector's delay given, the train stops at its point. With
     * none given it stopped about 80 mm past, and a tail fix that came too
     * late to agree with where train tracking had the head was put down to
     * the train's length.
     */
    @Test
    public void testTheDetectorsDelayGivenIsAllowedFor() throws IOException, NamedBean.BadNameException {
        TrainTrackingMeasurements m = InstanceManager.getDefault(TrainTrackingMeasurements.class);
        ThreadingUtil.runOnLayout(() -> {
            for (Block b : s.layout().getBlocks().values()) {
                if (b.getSensor() != null) {
                    m.setDetectorEmptyDelay(b, EMPTY_LATE_MS / 1000.0);
                }
            }
        });
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        info.setStopByDistanceMm(TARGET_MM);
        info.setReckonInBlock(true);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        double past = SimulationTestUtil.truth(train).getFrontPositionMm() - TARGET_MM;
        assertTrue(Math.abs(past) < ALLOWED_MM, "stopped " + Math.round(past) + " mm from its stopping point");
    }

    /** Detectors that report a train arriving at once and a Block empty late, as many do on purpose. */
    private final class SlowToEmpty implements SimulatedDetectorOutput {

        private final InternalSensorOutput internal = new InternalSensorOutput();

        @Override
        public boolean reports(Sensor sensor) {
            return internal.reports(sensor);
        }

        @Override
        public void report(Sensor sensor, int state, long timeNanos) {
            if (state != Sensor.INACTIVE) {
                internal.report(sensor, state, timeNanos);
                return;
            }
            // JMRI hears of the change when it arrives, not when it happened
            detectors.schedule(() -> ThreadingUtil.runOnLayoutEventually(
                    () -> ((AbstractSensor) sensor).setOwnState(state)), EMPTY_LATE_MS, TimeUnit.MILLISECONDS);
        }
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        detectors = Executors.newSingleThreadScheduledExecutor();
        SimulationTestUtil.layout().addDetectorOutput(new SlowToEmpty());
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        detectors.shutdownNow();
        JUnitUtil.tearDown();
    }
}
