package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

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
    /** The Transit's Section of Line3 and Line4. */
    private TransitSection line34;
    private VirtualTrain goods;

    private void transit() throws NamedBean.BadNameException, IOException {
        transit = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3-4", null, "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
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
