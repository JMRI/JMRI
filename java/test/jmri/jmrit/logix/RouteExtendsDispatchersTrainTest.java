package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.jmrit.dispatcher.ActiveTrain;
import jmri.jmrit.dispatcher.DispatcherOptionsForTests;
import jmri.jmrit.dispatcher.TrainInfo;
import jmri.jmrit.entryexit.DestinationPoints;
import jmri.jmrit.entryexit.EntryExitPairs;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Entry/Exit's "Integrate with Dispatcher": a route from the Block where a
 * train of Dispatcher's ends its trip is added to that train's way, and taken
 * from it again as the route is cancelled.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class RouteExtendsDispatchersTrainTest {

    private AllSystemsScenario a;
    private VirtualTrain train;
    private ActiveTrain at;
    private DestinationPoints route;
    private Turnout west;

    @ParameterizedTest(name = "keep off each other''s track: {0}")
    @ValueSource(booleans = {false, true})
    public void testTheTrainGoesOnAlongTheRoute(boolean keepOff) {
        a.keepOff(keepOff);
        start();
        AllSystemsScenario.ask(route);
        assertTrue(route.isActive(), "set, with the train coming");
        assertEquals(Turnout.THROWN, west.getKnownState(), "for the route");
        assertFalse(a.lockedTurnouts().isEmpty(), "held for the train");
        a.waitFor(() -> a.isIn(train, "Loop"), "on along the route");
        a.waitFor(() -> at.getStatus() == ActiveTrain.DONE && AllSystemsScenario.standing(train), "ends there");
        assertTrue(a.isAllIn(train, "Loop"), "all in Loop: " + AllSystemsScenario.describe());
        ended();
    }

    /** Cancelled with the train still a Block away: its trip ends where it was to end before. */
    @Test
    public void testCancelledBeforeTheTrainComes() {
        start();
        AllSystemsScenario.ask(route);
        assertTrue(route.isActive(), "set");
        assertFalse(a.isIn(train, "Line4"), "the train not there yet");
        AllSystemsScenario.cancel(route);
        assertFalse(route.isActive(), "cancelled");
        a.waitFor(() -> at.getStatus() == ActiveTrain.DONE && AllSystemsScenario.standing(train), "ends its trip");
        assertTrue(a.isAllIn(train, "Line4"), "where it was to: " + AllSystemsScenario.describe());
        ended();
    }

    /** Cancelled with the train on the turnout: nothing may be let go of under it. */
    @Test
    public void testCancelledUnderTheTrain() {
        start();
        AllSystemsScenario.ask(route);
        a.waitFor(() -> a.isIn(train, "West"), "on the turnout");
        AllSystemsScenario.cancel(route);
        assertDoesNotThrow(() -> jmri.util.ThreadingUtil.runOnLayoutWithJmriException(
                () -> west.setCommandedState(Turnout.CLOSED)));
        JUnitUtil.waitFor(1000);
        assertEquals(Turnout.THROWN, west.getKnownState(), "not thrown under the train");
        JUnitAppender.suppressMessagesContaining("not set Closed: it is locked");
        a.waitFor(() -> AllSystemsScenario.standing(train), "stopped");
        AllSystemsScenario.noneCrashed();
    }

    /** Asked for again and again as the train comes. */
    @Test
    public void testSetAndCancelledTwice() {
        start();
        for (int i = 0; i < 2; i++) {
            AllSystemsScenario.ask(route);
            assertTrue(route.isActive(), "set");
            assertEquals(a.s.block("Loop"), at.getEndBlock(), "the trip ends at the end of the route, time " + i);
            AllSystemsScenario.cancel(route);
            assertFalse(route.isActive(), "cancelled");
            assertEquals(a.s.block("Line4"), at.getEndBlock(), "the trip ends where it did, time " + i
                    + "; its last Section is " + at.getEndBlockSection().getDisplayName() + ", of "
                    + at.getAllocatedSectionList().size() + " allocated");
        }
        AllSystemsScenario.ask(route);
        assertTrue(route.isActive(), "set the third time");
        assertEquals(a.s.block("Loop"), at.getEndBlock(), "the trip ends at the end of the route");
        a.waitFor(() -> at.getStatus() == ActiveTrain.DONE && AllSystemsScenario.standing(train), "ends its trip");
        assertTrue(a.isAllIn(train, "Loop"), "at the end of the route: " + AllSystemsScenario.describe());
        ended();
    }

    private void start() {
        TrainInfo info = a.s.trainInfo(assertDoesNotThrow(() -> a.s.transit("In",
                a.s.section("Line2", "Line1", "Line2"), a.s.section("Line3", "Line2", "Line3"),
                a.s.section("Line4", "Line3", "Line4"))),
                SimulationTestLayouts.Loco.TANK, 200, "Line2", "Line4");
        info.setMaxSpeed(0.6f);
        DispatcherOptionsForTests.holdTurnouts(true);
        at = a.s.run(info);
        a.waitFor(() -> !AllSystemsScenario.standing(train) && at.getAllocatedSectionList().size() == 3,
                "off, with all its way");
    }

    private void ended() {
        AllSystemsScenario.noneCrashed();
        a.s.dispatcher().terminateActiveTrain(at, true, false);
        JUnitUtil.waitFor(() -> a.heldWithNoTrainThere().isEmpty(), () -> "still held: " + a.heldWithNoTrainThere());
        JUnitUtil.waitFor(() -> a.lockedTurnouts().isEmpty(), () -> "still locked: " + a.lockedTurnouts());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        a = new AllSystemsScenario(folder);
        a.routing();
        west = a.s.layout().turnout("West");
        InstanceManager.getDefault(EntryExitPairs.class).setDispatcherIntegration(true);
        train = a.s.place("In", SimulationTestLayouts.Loco.TANK, 200, "Line2", "Line1", 400);
        route = a.route("Line4", "West", "Loop", "East");
    }

    @AfterEach
    public void tearDown() {
        a.keepOff(false);
        // routes left stacked would be tried again every 10 s, in the tests after this one
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(EntryExitPairs.class).dispose());
        a.dispose();
        JUnitUtil.tearDown();
    }
}
