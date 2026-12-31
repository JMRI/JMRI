package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Calendar;
import java.util.Date;

import jmri.InstanceManager;
import jmri.Section;
import jmri.Timebase;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.jmrit.simulation.SimulatedLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Trains that wait, for a road or for the fast clock, go on when they should. Run on the simulated loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(150)
public class TrainsThatWaitScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;
    private static final SimulationTestLayouts.Loco TANK = SimulationTestLayouts.Loco.TANK;
    private static final SimulationTestLayouts.Loco SHUNTER = SimulationTestLayouts.Loco.SHUNTER;

    private DispatcherScenario s;
    private Timebase clock;
    private VirtualTrain train;

    private boolean isIn(String block) {
        return SimulationTestUtil.truth(train).getBlocks().contains(s.block(block));
    }

    private boolean isStanding() {
        return SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0;
    }

    /** The fast clock goes on, minute by minute, faster than it would by itself. */
    private void minutes(int n) {
        for (int i = 0; i < n; i++) {
            ThreadingUtil.runOnGUI(() -> clock.setTime(new Date(clock.getTime().getTime() + 60_000)));
        }
    }

    /**
     * Both roads through the station are taken. With Auto Allocate, the train
     * waits for one, and takes the first to come free. The dispatcher was
     * asked to choose, and nothing was allocated until that was answered.
     */
    @Test
    public void testBothRoadsTaken() throws Exception {
        Section main = s.section("Main", "West", "Main");
        Section loop = s.section("Loop", "West", "Loop");
        Transit t = s.transit("Through");
        t.addTransitSection(new TransitSection(s.section("Line3", "Line2", "Line3"), 1, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("Line4", "Line3", "Line4"), 2, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("West", "Line4", "West"), 3, Section.FORWARD));
        t.addTransitSection(new TransitSection(main, 4, Section.FORWARD));
        t.addTransitSection(new TransitSection(loop, 4, Section.FORWARD, true));
        t.addTransitSection(new TransitSection(s.section("East", "Main|Loop", "East"), 5, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("Line1", "East", "Line1"), 6, Section.FORWARD));
        s.place("In Main", TANK, 150, "Main", "West", 1000);
        VirtualTrain inLoop = s.place("In Loop", SHUNTER, 150, "Loop", "West", 1000);
        train = s.place("Goods", DIESEL, 200, "Line3", "Line2", 500);
        TrainInfo info = s.trainInfo(t, DIESEL, 200, "Line3", "Line1");
        info.setAllocationMethod(ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN);
        ThreadingUtil.runOnGUI(() -> clock.setRun(false)); // the requests are looked at each minute as well
        s.run(info);
        s.waitFor(() -> isIn("Line4") && isStanding(), "waits outside the station");
        JUnitUtil.waitFor(1000);
        assertTrue(isStanding() && !isIn("Loop") && !isIn("Main"), "still waits");
        ThreadingUtil.runOnLayout(() -> InstanceManager.getDefault(SimulatedLayout.class).remove(inLoop));
        s.waitFor(() -> isIn("Loop"), "goes by Loop, free first");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line1") && isStanding(), "ends its trip");
        assertTrue(SimulationTestUtil.truth().getCollisions().isEmpty(), "none crashed");
    }

    /** A train to wait 0 minutes before it goes back goes at the next minute. It waited until that time the day after. */
    @Test
    public void testNoMinutesToWait() throws Exception {
        Transit t = s.transit("Out and back", s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        train = s.place("Goods", DIESEL, 150, "Line4", "Line3", 300);
        TrainInfo info = s.trainInfo(t, DIESEL, 150, "Line4", "Main");
        info.setReverseAtEnd(true);
        info.setReverseDelayedRestart(ActiveTrain.TIMEDDELAY);
        info.setReverseRestartDelayMin(0);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> isIn("Main") && isStanding() && at.getStatus() == ActiveTrain.READY, "waits in Main");
        minutes(2);
        s.waitFor(() -> isIn("Line4"), "goes back");
    }

    /** No time passes for a paused train as a stopped clock is set. */
    @Test
    public void testPausedWhileAStoppedClockIsSet() throws Exception {
        Transit t = s.transit("Out", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"));
        for (TransitSection ts : t.getTransitSectionList()) {
            if ("Line4".equals(ts.getSection().getUserName())) {
                ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.PAUSE, 0, 1, 0, "", ""));
            }
        }
        train = s.place("Goods", DIESEL, 200, "Line3", "Line2", 600);
        ActiveTrain at = s.run(s.trainInfo(t, DIESEL, 200, "Line3", "West"));
        s.waitFor(() -> at.getStatus() == ActiveTrain.PAUSED && isStanding(), "paused");
        JUnitUtil.waitFor(500); // it listens to the clock from just after that
        ThreadingUtil.runOnGUI(() -> clock.setRun(false));
        minutes(3);
        JUnitUtil.waitFor(1500); // it looks each half second
        assertEquals(ActiveTrain.PAUSED, at.getStatus(), "still paused");
        ThreadingUtil.runOnGUI(() -> clock.setRun(true));
        minutes(2);
        s.waitFor(() -> isIn("West"), "goes on once the minute is up");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        clock = InstanceManager.getDefault(Timebase.class);
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(2026, Calendar.MARCH, 1, 8, 0, 5);
        ThreadingUtil.runOnGUI(() -> {
            clock.setRun(true);
            clock.setTime(cal.getTime());
        });
    }

    @AfterEach
    public void tearDown() {
        ThreadingUtil.runOnGUI(() -> clock.setRun(false));
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
