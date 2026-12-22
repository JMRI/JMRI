package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train stopping by distance whose Max Train Length is set wrong. Its
 * tail leaving a Block puts its head the length beyond that Block, so a
 * length set longer than the train stopped it short, and one set shorter
 * stopped it past its stopping point, by the difference. Train tracking
 * reckons the head from the head entering its Block, which doesn't depend on
 * the length; where the two disagree by more than a speed error can
 * explain, the tail fix is not used, and a warning says the length looks
 * wrong.
 * <p>
 * A tail fix comes only while the train is stopping by distance, which
 * depends on when Dispatcher plans the stop, so the tests check where the
 * train stops and let the warning be.
 * <p>
 * Dispatcher runs a simulated 300 mm train round the test loop to stop 900 mm
 * into Main (1200 mm) by distance.
 */
@DisabledIfHeadless
public class StopByDistanceTrainLengthScenarioTest {

    private static final float TARGET_MM = 900.0f;
    // the simulator moves its trains in 50 ms steps, and the stop varies by about 10 mm between runs
    private static final double ALLOWED_MM = 40.0;

    private DispatcherScenario s;

    /**
     * Max Train Length 450 mm on a 300 mm train, not reckoning: stopped
     * about 150 mm short before.
     */
    @Test
    public void testLengthSetLongerThanTheTrain() throws IOException, NamedBean.BadNameException {
        stopsAtItsPoint(450, false);
        // the tail fix found wrong is warned of, once, when it comes while the train is stopping by distance
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
    }

    /**
     * Max Train Length 200 mm on a 300 mm train, reckoning: stopped about
     * 110 mm past before.
     */
    @Test
    public void testLengthSetShorterThanTheTrain() throws IOException, NamedBean.BadNameException {
        stopsAtItsPoint(200, true);
        // the tail fix found wrong is warned of, once, when it comes while the train is stopping by distance
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: tail left ");
    }

    /**
     * The length set right: the tail leaving West is used, and nothing is
     * said.
     */
    @Test
    public void testLengthSetRight() throws IOException, NamedBean.BadNameException {
        stopsAtItsPoint(300, false);
    }

    /**
     * A stop measured to the tail, 600 mm in, with the length set 450 mm on
     * the 300 mm train: the tail leaving West places the tail whatever the
     * length, so it is still used, and the head stops 300 mm on from the
     * tail's point, at 900 mm.
     */
    @Test
    public void testStopMeasuredToTheTailWithTheLengthSetLonger() throws IOException, NamedBean.BadNameException {
        stopsAtItsPoint(450, false, true);
    }

    private void stopsAtItsPoint(double setMm, boolean reckon) throws IOException, NamedBean.BadNameException {
        stopsAtItsPoint(setMm, reckon, false);
    }

    private void stopsAtItsPoint(double setMm, boolean reckon, boolean toTail)
            throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, setMm, "Line1", "Main");
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        info.setMaxSpeed(0.6f);
        if (toTail) {
            info.setStopByDistanceRef(TrainInfo.StopReference.TAIL);
            info.setStopByDistanceMm(TARGET_MM - 300.0f);
        } else {
            info.setStopByDistanceMm(TARGET_MM);
        }
        info.setReckonInBlock(reckon);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        double at900 = SimulationTestUtil.truth(train).getFrontPositionMm() - TARGET_MM;
        assertTrue(Math.abs(at900) < ALLOWED_MM, "stopped " + Math.round(at900) + " mm from its stopping point");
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
