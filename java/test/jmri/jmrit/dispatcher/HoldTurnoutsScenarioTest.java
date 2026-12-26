package jmri.jmrit.dispatcher;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.Turnout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dispatcher's Hold Turnouts in Allocated Sections, with a simulated train run
 * over a turnout of the passing loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class HoldTurnoutsScenarioTest {

    private DispatcherScenario s;
    private Section west;
    private Turnout turnout;
    private VirtualTrain train;
    private TrainInfo info;

    private void prepareTrain() throws IOException, NamedBean.BadNameException {
        SimulationTestLayouts.Loco loco = SimulationTestLayouts.Loco.DIESEL;
        Section line3 = s.section("Line3", "Line2", "Line3");
        Section line4 = s.section("Line4", "Line3", "Line4");
        west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Up", line3, line4, west, main);
        train = s.place("Up", loco, 200, "Line3", "Line2", 600);
        info = s.trainInfo(t, loco, 200, "Line3", "Main");
        turnout = s.layout().turnout("West");
    }

    private void command(int position) {
        ThreadingUtil.runOnLayout(() -> turnout.setCommandedState(position));
    }

    @Test
    public void testTurnoutCantBeChangedUnderTheTrain() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        ActiveTrain at = s.run(info);
        s.waitFor(() -> west.getState() == Section.FORWARD && turnout.isLocked(), "West allocated, its turnout held");
        command(Turnout.THROWN);
        assertEquals(Turnout.CLOSED, turnout.getCommandedState(), "refused");
        JUnitAppender.assertWarnMessageStartingWith("Turnout " + turnout.getDisplayName() + " not set Thrown");

        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "over it into Main");
        s.waitFor(() -> west.getState() == Section.FREE, "West released behind it");
        s.waitFor(() -> !turnout.isLocked(), "its turnout let go");
        command(Turnout.THROWN);
        assertEquals(Turnout.THROWN, turnout.getCommandedState(), "free again");
        s.waitForStop(at, train);
    }

    @Test
    public void testWaitsForATurnoutLockedTheOtherWay() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        command(Turnout.THROWN);
        Object yard = "the yard";
        ThreadingUtil.runOnLayout(() -> turnout.lock(yard, Turnout.THROWN));
        ActiveTrain at = s.run(info);
        s.waitFor(() -> at.getWaitingFor() != null && at.getWaitingFor().contains(turnout.getDisplayName()),
                "says which turnout it waits for");
        assertEquals(Section.FREE, west.getState(), "not sent over a turnout set against it");

        ThreadingUtil.runOnLayout(() -> turnout.unlock(yard));
        s.waitFor(() -> west.getState() == Section.FORWARD, "allocated once it is unlocked");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")), "and runs on into Main");
        s.waitForStop(at, train);
    }

    @Test
    public void testTurnedOff() throws IOException, NamedBean.BadNameException {
        prepareTrain();
        s.dispatcher().setHoldTurnouts(false);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> west.getState() == Section.FORWARD, "West allocated");
        assertFalse(turnout.isLocked(), "nothing held");
        s.waitForStop(at, train);
    }

    @Test
    public void testOptionIsSaved() throws Exception {
        DispatcherFrame d = s.dispatcher();
        assertTrue(d.getHoldTurnouts(), "on by default");
        OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
        d.setHoldTurnouts(false);
        options.writeDispatcherOptions(d);
        d.setHoldTurnouts(true);
        options.readDispatcherOptions(d);
        assertFalse(d.getHoldTurnouts(), "off when saved off");

        d.setHoldTurnouts(true);
        options.writeDispatcherOptions(d);
        d.setHoldTurnouts(false);
        options.readDispatcherOptions(d);
        assertTrue(d.getHoldTurnouts(), "on when saved on");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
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
