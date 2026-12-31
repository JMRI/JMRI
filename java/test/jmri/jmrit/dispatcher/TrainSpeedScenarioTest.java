package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.Block;
import jmri.SignalHead;
import jmri.Transit;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * What decides an automatic train's speed, as the help for Dispatcher, its
 * options and Activate New Train describe it, run on the simulated loop from
 * Line2 through Line3, Line4 and West to Main, each a Section of its own.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class TrainSpeedScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private Transit transit;
    private VirtualTrain train;
    private ActiveTrain at;

    private TrainInfo place(double lengthMm, double frontMm) throws IOException {
        train = s.place("Goods", DIESEL, lengthMm, "Line2", "Line1", frontMm);
        return s.trainInfo(transit, DIESEL, lengthMm, "Line2", "Main");
    }

    private ScenarioSpeeds run(TrainInfo info) {
        ScenarioSpeeds speeds = new ScenarioSpeeds(s, info);
        at = speeds.activeTrain();
        return speeds;
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private void waitForFrontIn(String block) {
        s.waitFor(() -> front() == s.block(block), "front into " + block);
    }

    /**
     * Signal Heads: a train stops at red and goes on at green.
     */
    @Test
    public void testSignalHeadsRedThenGreen() throws Exception {
        ScenarioSignals signal = ScenarioSignals.heads(s, "Line3", "Line4", SignalHead.RED);
        s.dispatcher().setStoppingSpeedName("Medium");
        run(place(300, 650));
        waitForFrontIn("Line3");
        s.waitForStop(at, train);
        assertEquals(s.block("Line3"), front(), "stands at the red signal");

        signal.show(SignalHead.GREEN);
        waitForFrontIn("Line4");
    }

    /**
     * Signal Heads: from the Block before a yellow signal until it has passed
     * the signal, a train runs at the reduced speed for yellow.
     */
    @Test
    public void testSignalHeadsYellow() throws Exception {
        ScenarioSignals.heads(s, "Line3", "Line4", SignalHead.YELLOW);
        ScenarioSpeeds speeds = run(place(300, 650));
        waitForFrontIn("West");
        assertEquals(List.of("100% after Line2 occupied", "35% after Line3 occupied", "100% after Line4 occupied"),
                speeds.list().subList(0, 3));
    }

    /**
     * Signal Masts: a train stops at Stop and goes on at Clear.
     */
    @Test
    public void testSignalMastsStopThenClear() throws Exception {
        ScenarioSignals signal = ScenarioSignals.masts(s, "Line3", "Line4", "Stop");
        s.dispatcher().setStoppingSpeedName("Medium");
        run(place(300, 650));
        waitForFrontIn("Line3");
        s.waitForStop(at, train);
        assertEquals(s.block("Line3"), front(), "stands at the mast at Stop");

        signal.show("Clear");
        waitForFrontIn("Line4");
    }

    /**
     * A Signal Mast with no aspect to stop at, a junction indicator placed as a
     * signal of its own: the train passes it, and stops at the next mast, which
     * can stop it. It failed with an exception as it came to the first, and
     * stood there.
     */
    @Test
    public void testSignalMastThatCannotShowStop() throws Exception {
        ScenarioSignals.masts(s, "Line2", "Line3", "Zero", "BR-2003:feather");
        ScenarioSignals signal = ScenarioSignals.masts(s, "Line3", "Line4", "Stop");
        s.dispatcher().setStoppingSpeedName("Medium");
        run(place(300, 650));
        waitForFrontIn("Line3");
        s.waitForStop(at, train);
        assertEquals(s.block("Line3"), front(), "stands at the mast at Stop");

        signal.show("Clear");
        waitForFrontIn("Line4");
    }

    /**
     * A Block's speed is kept to from the Block before it. With Apply Lowest
     * Occupied Track Speed it is kept to until the whole train has left the
     * Block, and otherwise only until its front has entered it.
     */
    @ParameterizedTest
    @CsvSource({"false, Line3 occupied", "true, Line3 unoccupied"})
    public void testBlockSpeed(boolean applyLowestOccupied, String fullSpeedAfter) throws Exception {
        s.block("Line3").setBlockSpeed("Medium");
        s.dispatcher().setUseOccupiedTrackSpeed(applyLowestOccupied);
        ScenarioSpeeds speeds = run(place(300, 650));
        s.waitFor(() -> speeds.list().size() >= 2, "a second speed set");
        assertEquals(List.of("50% after Line2 occupied", "100% after " + fullSpeedAfter), speeds.list().subList(0, 2));
    }

    /**
     * Loco Speed Correction multiplies a speed before it is held to the Maximum
     * Throttle.
     */
    @ParameterizedTest
    @CsvSource({"0.5, 1.0, 50%", "1.5, 0.6, 60%", "0.5, 0.6, 50%"})
    public void testCorrectionAndMaximumThrottle(float correction, float maximum, String expected) throws Exception {
        TrainInfo info = place(300, 400);
        info.setSpeedFactor(correction);
        info.setMaxSpeed(maximum);
        ScenarioSpeeds speeds = run(info);
        s.waitFor(() -> !speeds.list().isEmpty(), "a speed set");
        assertEquals(expected + " after Line2 occupied", speeds.list().get(0));
    }

    /**
     * A ramp rate starts the train at its Minimum Throttle, then raises the
     * speed at each Minimum Throttle Interval by its share of the Time to Fully
     * Ramp: Fast takes that time, Medium twice, Medium Slow three times and
     * Slow four times as long.
     */
    @ParameterizedTest
    @CsvSource({"RAMP_FAST, 1", "RAMP_MEDIUM, 2", "RAMP_MED_SLOW, 3", "RAMP_SLOW, 4"})
    public void testRampRates(String rampRate, int times) throws Exception {
        s.dispatcher().setMinThrottleInterval(100);
        s.dispatcher().setFullRampTime(2000);
        TrainInfo info = place(300, 400);
        info.setRampRate(Bundle.getMessage(rampRate));
        info.setMinReliableOperatingSpeed(0.2f);
        List<Float> settings = run(info).settings();
        s.waitFor(() -> settings.size() >= 5, "ramping");
        assertEquals(0.2f, settings.get(0), 0.001f, "starts at the Minimum Throttle");
        // 2000 ms at 100 ms a step: 20 steps of 5% for Fast
        for (int i = 1; i < 5; i++) {
            assertEquals(0.05f / times, settings.get(i) - settings.get(i - 1), 0.002f, "step " + i);
        }
    }

    /**
     * Run in Reverse: a train whose loco faces its rear runs through its
     * Transit with its throttle in reverse.
     */
    @Test
    public void testRunInReverse() throws Exception {
        train = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL))
                .length(200).facingRear().build()).length(300).build();
        SimulationTestUtil.place(train, s.block("Line2"), s.block("Line1"), 600);
        JUnitUtil.waitFor(() -> s.block("Line2").getState() == Block.OCCUPIED, "train shown");
        TrainInfo info = s.trainInfo(transit, DIESEL, 300, "Line2", "Main");
        info.setRunInReverse(true);
        run(info);
        waitForFrontIn("Line3");
        assertFalse(at.getAutoActiveTrain().getThrottle().getIsForward(), "throttle in reverse");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        transit = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        // the tests with signals have them at one boundary only: Dispatcher warns of each of the others
        JUnitAppender.suppressMessagesContaining("new current signal");
        JUnitUtil.tearDown();
    }
}
