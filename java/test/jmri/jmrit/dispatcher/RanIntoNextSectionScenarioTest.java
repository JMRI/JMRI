package jmri.jmrit.dispatcher;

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
 * A train that ran on past the end of its Section, its front into the next
 * one, as a train stopping by speed profile can. Train tracking has it in
 * both. Its next run starts in the Section it stopped in and goes on through
 * the one its front is in: Dispatcher allocates that Section, occupied only by
 * the train itself, and the train goes on, rather than waiting for itself for
 * ever.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line4
 * through West into Main.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class RanIntoNextSectionScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testGoesOnThroughTheSectionItsFrontIsIn() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.SHUNTER;
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("On from Line4", line4, westSection, main);
        VirtualTrain train = s.place("Short", loco, 150, "Line4", "Line3", 600);

        // train tracking follows it, as it would have on its run before
        TrainRecordManager records = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord record = records.newRecord(loco.getId());
        ThreadingUtil.runOnLayout(() -> {
            record.setRosterEntries(List.<jmri.BasicRosterEntry>of(Roster.getDefault().getEntryForId(loco.getId())));
            record.place(List.of(s.block("Line4")), true);
        });

        // it runs on past the end of Line4: its front into West, onto the turnout there, set for Main, as it
        // would be for the run that took it there, and its rear still in Line4
        JUnitUtil.setBeanStateAndWait(s.layout().turnout("West"), jmri.Turnout.CLOSED);
        DccThrottle throttle = SimulationTestUtil.throttle(loco.getAddress().getNumber());
        throttle.setIsForward(true);
        throttle.setSpeedSetting(0.3f);
        SimulationTestUtil.waitForFrontIn(train, s.block("West"));
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> record.getBlocks().equals(List.of(s.block("West"), s.block("Line4"))),
                "train tracking has it in West and Line4: " + record.getBlocks());
        assertTrue(SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line4")), "its rear still in Line4");
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);

        TrainInfo info = s.trainInfo(t, loco, 150, "Line4", "Main");
        s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")),
                "on through West into Main");
        JUnitUtil.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0, "stopped in Main");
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
