package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Transit;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * With Prevent Deadlock on, Dispatcher leaves a train driven by hand a way out
 * of where it stands.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}: a manual train
 * stands in Main, and one of Dispatcher's has ended its trip in East, at one
 * end of it. Another comes the other way, for Main. In West, at the other end,
 * it would wait for the manual train, and the manual train for it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class ManualTrainWayOutScenarioTest {

    private DispatcherScenario s;
    private DccThrottle throttle;

    @Test
    public void testTheManualTrainCanGetOut() throws IOException, NamedBean.BadNameException {
        Section line1 = s.section("Line1", "East", "Line1");
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section east = s.section("East", "Main|Loop", "East");
        int r = Section.REVERSE;
        Transit toEast = s.transit("ToEast", new int[]{r, r}, line1, east);
        Transit toMain = s.transit("ToMain", line3, line4, west, main);
        DispatcherFrame df = s.dispatcher();
        df.setPreventDeadlock(true);

        VirtualTrain manual = placeManual(SimulationTestLayouts.Loco.SHUNTER, 100, "Main", "West");
        VirtualTrain first = s.place("First", SimulationTestLayouts.Loco.DIESEL, 150, "Line1", "Line2", 400);
        VirtualTrain second = s.place("Second", SimulationTestLayouts.Loco.TANK, 150, "Line3", "Line2", 400);
        run(toEast, SimulationTestLayouts.Loco.DIESEL, "Line1", "East");
        s.waitFor(() -> SimulationTestUtil.truth(first).getBlocks().equals(List.of(s.block("East")))
                && SimulationTestUtil.truth(first).getSpeedMmPerSecond() == 0.0, "the first has ended its trip in East");
        run(toMain, SimulationTestLayouts.Loco.TANK, "Line3", "Main");
        s.waitFor(() -> SimulationTestUtil.truth(second).getBlocks().equals(List.of(s.block("Line4")))
                && SimulationTestUtil.truth(second).getSpeedMmPerSecond() == 0.0, "the second waits in Line4");
        assertFalse(west.getState() == Section.FORWARD, "West is left for the manual train");

        throttle.setIsForward(false);
        throttle.setSpeedSetting(0.4f);
        s.waitFor(() -> SimulationTestUtil.truth(manual).getBlocks().equals(List.of(s.block("West"))), "out of Main");
        throttle.setSpeedSetting(-1.0f);
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "and none meets another");
    }

    private void run(Transit t, SimulationTestLayouts.Loco loco, String from, String to) {
        TrainInfo info = s.trainInfo(t, loco, 150, from, to);
        info.setUseSpeedProfile(true);
        info.setStopBySpeedProfile(true);
        s.run(info);
    }

    /** Place a manual train that has just been driven to where it stands. */
    private VirtualTrain placeManual(SimulationTestLayouts.Loco loco, double lengthMm, String block, String from)
            throws IOException {
        VirtualTrain train = s.place("Manual", loco, lengthMm, block, from, 600);
        TrainRecord record = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Manual");
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block(block)), true);
        });
        throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.1f);
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> record.getLastCommand() != null, "the train has been driven");
        return train;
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
        if (throttle != null) {
            throttle.setSpeedSetting(0.0f);
            InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
        }
        if (s != null) {
            s.dispose();
        }
        // on the way the first train takes, not what this tests
        jmri.util.JUnitAppender.suppressWarnMessageStartsWith("There is insufficient distance");
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
