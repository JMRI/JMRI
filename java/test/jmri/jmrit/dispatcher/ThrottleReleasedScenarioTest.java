package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.io.File;

import jmri.DccLocoAddress;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.Throttle;
import jmri.ThrottleManager;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train that Dispatcher ran has ended: its loco's throttle is given back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class ThrottleReleasedScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;

    /** The Auto Trains window no longer listens to it either, which would keep it in use. */
    @Test
    public void testThrottleIsGivenBackAsTheTrainEnds() throws Exception {
        Transit up = s.transit("Up", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        VirtualTrain train = s.place("Goods", DIESEL, 200, "Line1", "East", 400);
        ActiveTrain at = s.run(s.trainInfo(up, DIESEL, 200, "Line1", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "running");
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        ThrottleManager manager = InstanceManager.getDefault(ThrottleManager.class);
        DccLocoAddress address = DIESEL.getAddress();
        assertNotNull(manager.getThrottleInfo(address, Throttle.SPEEDSETTING), "in use");

        ThreadingUtil.runOnGUI(() -> s.dispatcher().terminateActiveTrain(at, true, false));
        SimulationTestUtil.removeTrains(); // the simulated loco listens to its throttle too
        s.waitFor(() -> manager.getThrottleInfo(address, Throttle.SPEEDSETTING) == null, "given back");
        DccThrottle next = SimulationTestUtil.throttle(address.getNumber());
        assertNotSame(throttle, next, "a new one for whoever asks next");
        manager.releaseThrottle(next, null);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
