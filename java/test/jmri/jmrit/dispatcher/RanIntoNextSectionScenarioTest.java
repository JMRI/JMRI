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
    private ActiveTrain at;

    @Test
    public void testGoesOnThroughTheSectionItsFrontIsIn() throws IOException, NamedBean.BadNameException {
        Section main = s.section("Main", "West", "Main");
        VirtualTrain train = ranIntoWest("Main", main);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")),
                "on through West into Main");
        JUnitUtil.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0, "stopped in Main");
    }

    /**
     * The Section its front ran into is taken as the one it is in, so it goes
     * on through the Sections after it too, rather than stopping in the next
     * one, as if still in the Section it started in (Dave Sand, #16181).
     */
    @Test
    public void testGoesOnPastTheSectionAfterIt() throws IOException, NamedBean.BadNameException {
        Section main = s.section("Main", "West", "Main");
        Section east = s.section("East", "Main|Loop", "East");
        VirtualTrain train = ranIntoWest("East", main, east);
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Main"), "on through West into Main");
        s.waitFor(() -> at.getAutoActiveTrain().getCurrentAllocatedSection() != null
                && at.getAutoActiveTrain().getCurrentAllocatedSection().getSection() == main,
                "Main taken as the Section it is in");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East"),
                "on through West and Main into East");
        JUnitUtil.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0, "stopped in East");
    }

    /**
     * A train that ran on from Line4 into West, then started from Line4 on a
     * Transit through West and the Sections given, to the end Block given.
     */
    private VirtualTrain ranIntoWest(String end, Section... after) throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.SHUNTER;
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section[] sections = new Section[after.length + 2];
        sections[0] = line4;
        sections[1] = westSection;
        System.arraycopy(after, 0, sections, 2, after.length);
        Transit t = s.transit("On from Line4", sections);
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

        at = s.run(s.trainInfo(t, loco, 150, "Line4", end));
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
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
