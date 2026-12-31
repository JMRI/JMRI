package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.implementation.TrainTrackingPreferences;
import jmri.jmrit.dispatcher.ActiveTrain;
import jmri.jmrit.dispatcher.DispatcherOptionsForTests;
import jmri.jmrit.dispatcher.TrainInfo;
import jmri.jmrit.entryexit.DestinationPoints;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Warrant waits for track something else has, and goes on by itself once it
 * is let go of: with another train behind it, after the operator has used
 * Increase Speed or answered No to Resume, and a Fast Reacting Warrant with no
 * error.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class WaitingWarrantGoesOnTest {

    private AllSystemsScenario a;
    private VirtualTrain dispatched;
    private VirtualTrain train;
    private Warrant w;
    private ActiveTrain at;

    /** A driver leaves his throttle open, and comes up behind the Warrant's train as that waits for the station. */
    @Test
    public void testWithATrainComingUpBehindIt() throws IOException {
        dispatched = a.s.place("Slow", SimulationTestLayouts.Loco.DIESEL, 300, "Main", "West", 800);
        train = a.s.place("In", SimulationTestLayouts.Loco.TANK, 200, "Line4", "Line3", 400);
        a.track(SimulationTestLayouts.Loco.TANK, "Line4"); // or a driver isn't kept off it once its Warrant is done
        AllSystemsScenario.Manual driven = a.new Manual(SimulationTestLayouts.Loco.SHUNTER, "Loop", "West", 900);
        a.routing();
        DestinationPoints route = a.route("Loop", "East", "Line1", "Line2");
        w = a.warrant("In", SimulationTestLayouts.Loco.TANK, "Line4", "West", "Main");
        a.keepOff(true);
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        AllSystemsScenario.ask(route);
        startDispatcher(1.0f);
        assertNull(AllSystemsScenario.start(w));
        driven.drive(0.9f);
        a.waitFor(() -> a.isIn(driven.train, "Line3"), "up behind the Warrant's train");
        a.waitFor(() -> a.isIn(train, "Main"), "out of his way");
        a.waitFor(() -> a.isIn(driven.train, "Line4"), "and he goes on: " + driven.refusal());
        driven.drive(0.0f);
        AllSystemsScenario.noneCrashed();
    }

    /** The operator insists on more speed as it waits: it creeps up, and sets off properly once it can. */
    @Test
    public void testAfterIncreaseSpeed() throws IOException {
        waiting();
        Thread asked = JemmyUtil.createModalDialogOperatorThread(Bundle.getMessage("ResumeTitle"),
                Bundle.getMessage("ButtonYes"));
        command(Warrant.SPEED_UP);
        JUnitUtil.waitFor(() -> !asked.isAlive(), "asked, and answered");
        a.waitFor(() -> !AllSystemsScenario.standing(train), "creeps");
        JUnitUtil.waitFor(8000);
        assertTrue(a.isAllIn(train, "Loop"), "not at the turnout yet");
        a.s.dispatcher().terminateActiveTrain(at, true, false);
        goesOn();
    }

    /** Halted, and Resume asks, as it waits still: with No it stays, with no error, until resumed. */
    @Test
    public void testAfterNoToResume() throws IOException {
        waiting();
        command(Warrant.HALT);
        Thread no = JemmyUtil.createModalDialogOperatorThread(Bundle.getMessage("ResumeTitle"),
                Bundle.getMessage("ButtonNo"));
        command(Warrant.RESUME);
        JUnitUtil.waitFor(() -> !no.isAlive(), "asked, and answered");
        JUnitUtil.waitFor(2000);
        assertTrue(AllSystemsScenario.standing(train), "stays");
        a.s.dispatcher().terminateActiveTrain(at, true, false);
        JUnitUtil.waitFor(6000); // so that it no longer waits, and Resume has nothing to ask
        assertTrue(AllSystemsScenario.standing(train), "stays halted: " + w.getRunningMessage());
        command(Warrant.RESUME);
        goesOn();
    }

    /** A Fast Reacting Warrant is told that a moving train has let go of the track it waits for. */
    @Test
    public void testFastReactingAfterAMovingTrain() throws IOException {
        train = a.s.place("Out", SimulationTestLayouts.Loco.TANK, 200, "Loop", "West", 500);
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(true);
        a.keepOff(true);
        AllSystemsScenario.Manual m = a.new Manual(SimulationTestLayouts.Loco.SHUNTER, "Main", "West", 300);
        m.drive(0.1f);
        a.waitFor(() -> !AllSystemsScenario.standing(m.train), "creeps off");
        w = a.fastReacting("Out", SimulationTestLayouts.Loco.TANK, "Loop", "East", "Line1", "Line2");
        assertNull(AllSystemsScenario.start(w));
        JUnitUtil.waitFor(4000);
        assertTrue(a.isAllIn(train, "Loop"), "before the held track: " + w.getRunningMessage());
        m.drive(0.0f);
        goesOn();
    }

    private void command(int c) {
        ThreadingUtil.runOnGUI(() -> w.controlRunTrain(c));
    }

    private void startDispatcher(float maxSpeed) {
        TrainInfo info = a.s.trainInfo(assertDoesNotThrow(() -> a.s.transit("Out",
                a.s.section("Main", "West", "Main"), a.s.section("East", "Main|Loop", "East"),
                a.s.section("Line1", "East", "Line1"))),
                SimulationTestLayouts.Loco.DIESEL, 300, "Main", "Line1");
        info.setMaxSpeed(maxSpeed);
        DispatcherOptionsForTests.holdTurnouts(true);
        at = a.s.run(info);
    }

    /** It waits in Loop, as Dispatcher's train creeps up Main to the turnout it has set for itself. */
    private void waiting() throws IOException {
        dispatched = a.s.place("Slow", SimulationTestLayouts.Loco.DIESEL, 200, "Main", "West", 250);
        train = a.s.place("Out", SimulationTestLayouts.Loco.TANK, 200, "Loop", "West", 500);
        a.keepOff(true);
        startDispatcher(0.05f);
        a.waitFor(() -> !AllSystemsScenario.standing(dispatched), "creeps off");
        w = a.warrant("Out", SimulationTestLayouts.Loco.TANK, "Loop", "East", "Line1", "Line2");
        assertNull(AllSystemsScenario.start(w));
        JUnitUtil.waitFor(4000);
        a.waitFor(() -> AllSystemsScenario.standing(train), "stands: " + w.getRunningMessage());
        assertTrue(a.isAllIn(train, "Loop"), "before the turnout: " + w.getRunningMessage());
    }

    private void goesOn() {
        a.waitFor(() -> a.isIn(train, "Line1"), "goes on: " + w.getRunningMessage());
        a.waitFor(() -> w.getRunMode() == Warrant.MODE_NONE && AllSystemsScenario.standing(train),
                "its run done: " + w.getRunningMessage());
        assertTrue(a.isAllIn(train, "Line2"), "at its end");
        assertEquals(Turnout.THROWN, a.s.layout().turnout("East").getKnownState(), "set for it");
        AllSystemsScenario.noneCrashed();
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        a = new AllSystemsScenario(folder);
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(TrainTrackingPreferences.class).setManualTrainsHoldTrack(false);
        a.keepOff(false);
        a.dispose();
        JUnitUtil.tearDown();
    }
}
