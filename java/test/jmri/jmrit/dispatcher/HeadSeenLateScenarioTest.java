package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train stopping by distance, with Reckon Position in Block, whose front is
 * seen late to enter the Block it stops in, once, as where a detector misses
 * its first wheels. Train tracking then has the front too far back by as far
 * as it had run on. Its tail leaving the Block before says so, but so would a
 * Max Train Length set longer than the train: which it is, is told by when
 * the front entered the Block before.
 * <p>
 * Dispatcher runs a simulated 100 mm train once round the test loop, to stop
 * 1300 mm into Section Line1-2 by distance: 400 mm into Line2, its second
 * Block.
 */
@DisabledIfHeadless
public class HeadSeenLateScenarioTest {

    private static final float TARGET_MM = 1300.0f;
    private static final float LINE1_MM = 900.0f;
    private static final int LATE_MS = 500;
    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;

    private DispatcherScenario s;
    private ScheduledExecutorService detectors;
    private volatile int lateMs = 0;

    /**
     * The front is seen {@value #LATE_MS} ms late in Line2: the stop, planned
     * from then, was about 65 mm past its point.
     */
    @Test
    public void testSeenLate() throws IOException, NamedBean.BadNameException {
        double past = stop(100, LATE_MS);
        assertTrue(Math.abs(past) < ALLOWED_MM, "stopped " + Math.round(past) + " mm past its stopping point");
    }

    /**
     * Seen in time, with Max Train Length set 80 mm longer than the train:
     * the tail puts the front as far on as if it had been seen late, and is
     * still not believed.
     */
    @Test
    public void testLengthSetLonger() throws IOException, NamedBean.BadNameException {
        double past = stop(180, 0);
        assertTrue(Math.abs(past) < ALLOWED_MM, "stopped " + Math.round(past) + " mm past its stopping point");
    }

    private double stop(double setMm, int late) throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section east = s.section("East", "Main|Loop", "East");
        Transit t = s.transit("Round to Line2", line12, line34, west, main, east, line12);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 100, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, setMm, "Line1", "Line2");
        info.setStartBlockSeq(1);
        info.setDestinationBlockSeq(6);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        info.setStopByDistanceMm(TARGET_MM);
        info.setReckonInBlock(true);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        lateMs = late;
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2"), "train into Line2");
        s.waitForStop(at, train);
        assertEquals(s.block("Line2"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Line2");
        // the length set wrong is warned of, once
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
        return LINE1_MM + SimulationTestUtil.truth(train).getFrontPositionMm() - TARGET_MM;
    }

    /** Detectors that report at once, but Line2's, which reports a train arriving late when told to. */
    private final class SeesLate implements SimulatedDetectorOutput {

        private final InternalSensorOutput internal = new InternalSensorOutput();

        @Override
        public boolean reports(Sensor sensor) {
            return internal.reports(sensor);
        }

        @Override
        public void report(Sensor sensor, int state, long timeNanos) {
            if (state != Sensor.ACTIVE || lateMs == 0 || sensor != s.block("Line2").getSensor()) {
                internal.report(sensor, state, timeNanos);
                return;
            }
            // JMRI hears of the change when it arrives, not when it happened
            detectors.schedule(() -> ThreadingUtil.runOnLayoutEventually(
                    () -> ((AbstractSensor) sensor).setOwnState(state)), lateMs, TimeUnit.MILLISECONDS);
        }
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        detectors = Executors.newSingleThreadScheduledExecutor();
        SimulationTestUtil.layout().addDetectorOutput(new SeesLate());
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        detectors.shutdownNow();
        JUnitUtil.tearDown();
    }
}
