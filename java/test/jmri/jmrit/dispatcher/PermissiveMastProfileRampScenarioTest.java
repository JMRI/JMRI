package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.Transit;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train run by signal masts comes up to a mast showing its permissive
 * appearance, as a position light signal showing Off: it is to run at
 * Restricted speed, whatever its Ramp Rate.
 * <p>
 * Dispatcher runs a simulated 300 mm train round the test loop from Line1
 * towards Main. A BR-2003 position light mast stands between Line2 and
 * Line3, showing Off.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class PermissiveMastProfileRampScenarioTest {

    private DispatcherScenario s;

    /** With Ramp Rate None, as it has always been: a quarter of full speed. */
    @Test
    public void testRampRateNoneRunsAtRestrictedSpeed() throws IOException, NamedBean.BadNameException {
        assertEquals(0.25f, speedTowardsPermissiveMast(Bundle.getMessage("RAMP_NONE")), 0.001f,
                "the speed it is sent towards the mast");
    }

    /**
     * With Ramp Rate Speed Profile, the same speed, reached over the track
     * it has: not the number of the speed state, which sent it to full
     * speed.
     */
    @Test
    public void testRampRateSpeedProfileRunsAtRestrictedSpeed() throws IOException, NamedBean.BadNameException {
        assertEquals(0.25f, speedTowardsPermissiveMast(Bundle.getMessage("RAMP_SPEEDPROFILE")), 0.001f,
                "the speed it is sent towards the mast");
    }

    /**
     * Run the train from Line1 with the mast between Line2 and Line3 at Off.
     *
     * @param rampRate the train's Ramp Rate
     * @return the speed setting Dispatcher was taking the train to, as it
     *         ran through Line2 towards the mast
     */
    private float speedTowardsPermissiveMast(String rampRate) throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        positionLightAtOffBetween("Line2", "Line3");

        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        info.setUseSpeedProfile(true);
        info.setRampRate(rampRate);
        ActiveTrain at = s.run(info);
        AutoActiveTrain aat = at.getAutoActiveTrain();

        // the mast is the next one ahead of the train from its start, so it governs the train's speed from there
        float[] most = {0.0f};
        s.waitFor(() -> {
            if (aat.getThrottle() != null) {
                most[0] = Math.max(most[0], aat.getThrottle().getSpeedSetting());
            }
            return SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line2")
                    && SimulationTestUtil.truth(train).getFrontPositionMm() > 350.0;
        }, "the train half way through Line2");
        assertTrue(most[0] > 0.0f, "it was driven");
        assertTrue(most[0] <= 0.25f + 0.01f, "it is not driven faster than Restricted speed: " + most[0]);
        return aat.getTargetSpeed();
    }

    /**
     * Put a BR-2003 position light mast, showing Off, its permissive
     * appearance, at the anchor between two Blocks, for trains either way.
     */
    private void positionLightAtOffBetween(String blockA, String blockB) {
        SignalMastManager masts = InstanceManager.getDefault(SignalMastManager.class);
        SignalMast east = masts.provideSignalMast("IF$vsm:BR-2003:ply($0001)");
        SignalMast west = masts.provideSignalMast("IF$vsm:BR-2003:ply($0002)");
        PositionablePoint anchor = anchorBetween(s.block(blockA), s.block(blockB));
        ThreadingUtil.runOnGUI(() -> {
            east.setAspect("Off");
            west.setAspect("Off");
            anchor.setEastBoundSignalMast(east.getSystemName());
            anchor.setWestBoundSignalMast(west.getSystemName());
        });
    }

    private PositionablePoint anchorBetween(Block a, Block b) {
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (p.getConnect1() != null && p.getConnect2() != null) {
                Block one = p.getConnect1().getLayoutBlock().getBlock();
                Block two = p.getConnect2().getLayoutBlock().getBlock();
                if ((one == a && two == b) || (one == b && two == a)) {
                    return p;
                }
            }
        }
        throw new IllegalArgumentException("no anchor between " + a.getDisplayName() + " and " + b.getDisplayName());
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
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
