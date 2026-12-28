package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import jmri.Block;
import jmri.DccThrottle;
import jmri.NamedBean;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Transit actions run on the simulated loop: a train runs from Line2 round to
 * Main, with no ramp, through the Section of the two Blocks Line3 and Line4
 * and the one-Block Section West. What each test checks is what the train was
 * then told to do, not that the action ran.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class TransitActionsScenarioTest {

    private static final double LENGTH_MM = 300;

    private DispatcherScenario s;
    private Transit transit;
    /** The Transit's Section of the one Block Line2, where the train starts. */
    private TransitSection line2;
    /** The Transit's Section of Line3 and Line4. */
    private TransitSection line34;
    private VirtualTrain goods;

    private void transit() throws NamedBean.BadNameException, IOException {
        transit = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3-4", null, "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
        line2 = transit.getTransitSectionList().get(0);
        line34 = transit.getTransitSectionList().get(1);
        goods = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, LENGTH_MM, "Line2", "Line1", 400);
    }

    private TransitSectionAction action(int when, String block, int delayMs, int what, int data) {
        return new TransitSectionAction(when, what, delayMs, data, 0,
                block.isEmpty() ? "" : s.block(block).getSystemName(), "On");
    }

    private ActiveTrain run() {
        TrainInfo info = s.trainInfo(transit, SimulationTestLayouts.Loco.DIESEL, LENGTH_MM, "Line2", "Main");
        info.setUseSpeedProfile(false);
        info.setStopBySpeedProfile(false);
        return s.run(info);
    }

    private static DccThrottle throttle(ActiveTrain at) {
        AutoActiveTrain aat = at == null ? null : at.getAutoActiveTrain();
        return aat == null ? null : aat.getThrottle();
    }

    /**
     * Run the train, and find the throttle's speed setting as a Block goes
     * occupied. This listens to the Block from before the train is loaded, so
     * ahead of Dispatcher's own listeners: the setting is the one the train
     * ran up to the Block at, before Dispatcher has handled its entry.
     */
    private float speedOnEntering(String blockName) {
        AtomicReference<ActiveTrain> train = new AtomicReference<>();
        AtomicReference<Float> speed = new AtomicReference<>();
        Block block = s.block(blockName);
        block.addPropertyChangeListener(e -> {
            DccThrottle throttle = throttle(train.get());
            if ("state".equals(e.getPropertyName()) && block.getState() == Block.OCCUPIED && throttle != null) {
                speed.compareAndSet(null, throttle.getSpeedSetting());
            }
        });
        train.set(run());
        s.waitFor(() -> speed.get() != null, "front into " + blockName);
        return speed.get();
    }

    /**
     * A speed set as the train enters the Section, with no delay, holds until
     * it enters the Section's next Block. Before, Dispatcher set the train's
     * own speed for the Block it had just entered a few milliseconds after the
     * action, which undid it.
     */
    @ParameterizedTest(name = "what {0}")
    @ValueSource(ints = {TransitSectionAction.SETCURRENTSPEED, TransitSectionAction.RAMPTRAINSPEED})
    public void testSpeedSetOnSectionEntryHolds(int what) throws Exception {
        transit();
        line34.addAction(action(TransitSectionAction.ENTRY, "", 0, what, 40));
        assertEquals(0.4f, speedOnEntering("Line4"), 0.001f, "still at the speed set on entering the Section");
    }

    /**
     * A speed of 0, or an emergency stop, as the train enters the Section
     * stops it there. As Dispatcher has it running, a later action sets it
     * going again: a timed stop made with two actions.
     */
    @ParameterizedTest(name = "what {0}")
    @ValueSource(ints = {TransitSectionAction.SETCURRENTSPEED, TransitSectionAction.ESTOP})
    public void testStopOnSectionEntryThenSetGoing(int what) throws Exception {
        transit();
        line34.addAction(action(TransitSectionAction.ENTRY, "", 0, what, 0));
        line34.addAction(action(TransitSectionAction.ENTRY, "", 5000, TransitSectionAction.SETCURRENTSPEED, 60));
        ActiveTrain at = run();
        s.waitFor(() -> SimulationTestUtil.truth(goods).getFrontBlock() == s.block("Line3")
                && throttle(at).getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0, "stopped in Line3");
        s.waitFor(() -> throttle(at).getSpeedSetting() > 0.0f, "set going");
        assertEquals(0.6f, throttle(at).getSpeedSetting(), 0.001f, "at the later action's speed");
    }

    /**
     * Two actions with no delay for the same event both run: for a Block's
     * entry, a Block's exit and the Section's exit. Before, the first took
     * itself off the list of actions as it ran, and the loop went on past the
     * second.
     */
    @Test
    public void testBothOfTwoActionsForTheSameEventRun() throws Exception {
        transit();
        int function = 5;
        for (int when : new int[]{TransitSectionAction.BLOCKENTRY, TransitSectionAction.BLOCKEXIT,
            TransitSectionAction.EXIT}) {
            String block = when == TransitSectionAction.EXIT ? "" : "Line3";
            line34.addAction(action(when, block, 0, TransitSectionAction.LOCOFUNCTION, function++));
            line34.addAction(action(when, block, 0, TransitSectionAction.LOCOFUNCTION, function++));
        }
        ActiveTrain at = run();
        s.waitForStop(at, goods);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(goods).getFrontBlock(), "ran to the end of its trip");
        DccThrottle throttle = throttle(at);
        for (int f = 5; f <= 10; f++) {
            assertTrue(throttle.getFunction(f),
                    "F" + f + " (on Line3's entry 5 and 6, its exit 7 and 8, the Section's exit 9 and 10)");
        }
    }

    /**
     * A maximum speed below the speed the train is going at slows it there and
     * then, whatever the action is set for, not when Dispatcher next sets its
     * speed, in the next Block.
     */
    @ParameterizedTest(name = "when {0}, block {1}, delay {2} ms")
    @CsvSource({"1, '', 0", "3, Line3, 0", "1, '', 200"})
    public void testMaximumSpeedSlowsTheTrainInTheBlockItIsSetIn(int when, String block, int delayMs) throws Exception {
        transit();
        line34.addAction(action(when, block, delayMs, TransitSectionAction.SETMAXSPEED, 50));
        assertEquals(0.5f, speedOnEntering("Line4"), 0.001f, "at the maximum speed set in Line3");
    }

    /**
     * Actions with no delay for entering the Section the train starts in are
     * done, though it has no throttle yet as it is placed there. A speed is
     * the one it starts at, once its start delay is up.
     */
    @Test
    public void testActionsInTheSectionTheTrainStartsIn() throws Exception {
        transit();
        line2.addAction(action(TransitSectionAction.ENTRY, "", 0, TransitSectionAction.LOCOFUNCTION, 5));
        line2.addAction(action(TransitSectionAction.ENTRY, "", 0, TransitSectionAction.SETCURRENTSPEED, 60));
        line2.addAction(action(TransitSectionAction.PRESTARTDELAY, "", 1500, TransitSectionAction.PRESTARTRESUME, 0));
        ActiveTrain at = run();
        s.waitFor(() -> throttle(at) != null && throttle(at).getFunction(5), "F5 on");
        assertEquals(0.0f, throttle(at).getSpeedSetting(), 0.0f, "waiting for its start delay");
        s.waitFor(() -> throttle(at).getSpeedSetting() > 0.0f, "started");
        assertEquals(0.6f, throttle(at).getSpeedSetting(), 0.001f, "at the speed set for the Section");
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
