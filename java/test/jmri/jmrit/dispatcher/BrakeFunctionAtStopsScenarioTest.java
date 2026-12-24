package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.EnumSet;

import jmri.DccThrottle;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Apply Brake Function at Each Stop, with Dispatcher running a simulated train
 * round {@link SimulationTestLayouts#loopWithPassingLoop()} from Line1 to
 * Main: the train's own setting reaches the running train, whose brake
 * function is off while it runs and on once it has been stopped.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class BrakeFunctionAtStopsScenarioTest {

    private static final int BRAKE = 10;

    private DispatcherScenario s;

    private boolean brakeAtTheStop(boolean option) throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Round to Main", line12, line34, west, main);
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        RosterEntry re = Roster.getDefault().getEntryForId(SimulationTestLayouts.Loco.DIESEL.getId());
        assertNotNull(re, "the loco's roster entry");
        re.setFunctionRoles(BRAKE, EnumSet.of(FunctionRole.BRAKE));
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        info.setBrakeFunctionAtStops(option);
        ActiveTrain at = s.run(info);

        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line3"), "train running, into Line3");
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        assertNotNull(throttle, "the train's throttle");
        assertTrue(throttle.getSpeedSetting() > 0.0f, "the train is running");
        assertFalse(throttle.getFunction(BRAKE), "the brake function is off while the train runs");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "train into Main");
        s.waitForStop(at, train);
        return throttle.getFunction(BRAKE);
    }

    @Test
    public void testBrakeOnOnceStopped() throws IOException, NamedBean.BadNameException {
        assertTrue(brakeAtTheStop(true), "the brake function is on with the stop");
    }

    @Test
    public void testBrakeNotTouchedWithoutTheOption() throws IOException, NamedBean.BadNameException {
        assertFalse(brakeAtTheStop(false), "the brake function is left alone");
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
