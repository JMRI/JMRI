package jmri.jmrit.logix;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.InstanceManager;
import jmri.jmrit.dispatcher.ActiveTrain;
import jmri.jmrit.dispatcher.DispatcherOptionsForTests;
import jmri.jmrit.dispatcher.TrainInfo;
import jmri.jmrit.entryexit.DestinationPoints;
import jmri.jmrit.entryexit.EntryExitPairs;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Three routes stacked at once, each for another reason: each is set as soon as
 * its own way is free, one held up doesn't hold up the others, and one
 * cancelled is never set.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class ThreeStackedRoutesTest {

    private AllSystemsScenario a;
    private EntryExitPairs eep;

    @Test
    public void testEachIsSetAsItsWayIsFree() throws IOException {
        AllSystemsScenario.Manual inLine1 = a.new Manual(SimulationTestLayouts.Loco.SHUNTER, "Line1", "East", 500);
        ActiveTrain at = dispatcherHoldsWest();
        DestinationPoints held = a.route("Loop", "East", "Line1", "Line2");
        DestinationPoints locked = a.route("Line4", "West", "Main", "East");
        DestinationPoints third = a.route("Main", "East", "Line1", "Line2");
        stack(held, locked, third);
        JUnitUtil.waitFor(12000); // the list has been gone through at least once
        assertEquals(List.of(held, locked, third), eep.getStackedInterlocks(), "all wait, in the order asked for");

        inLine1.drive(0.9f);
        a.waitFor(() -> a.isAllIn(inLine1.train, "Line2"), "the train in Line1 gone");
        inLine1.drive(0.0f);
        a.waitFor(held::isActive, "the first is set");
        assertFalse(third.isActive(), "over the same track as the first, set at the same moment: turnout at East "
                + a.s.layout().turnout("East").getKnownState());
        JUnitUtil.waitFor(11000);
        assertTrue(held.isActive(), "still set");
        assertFalse(third.isActive(), "over the same track as the first, so it waits");
        assertFalse(locked.isActive(), "Dispatcher holds the turnout still");
        assertEquals(List.of(locked, third), eep.getStackedInterlocks(), "those still to be set");

        AllSystemsScenario.cancel(held);
        a.waitFor(third::isActive, "the third is set, as the second waits");
        assertFalse(held.isActive(), "the one cancelled stays so");

        a.s.dispatcher().terminateActiveTrain(at, true, false);
        a.waitFor(locked::isActive, "the second is set");
        assertTrue(eep.getStackedInterlocks().isEmpty(), "none left");
    }

    @Test
    public void testACancelledOneIsNeverSet() throws IOException {
        AllSystemsScenario.Manual inLine1 = a.new Manual(SimulationTestLayouts.Loco.SHUNTER, "Line1", "East", 500);
        ActiveTrain at = dispatcherHoldsWest();
        DestinationPoints first = a.route("Loop", "East", "Line1", "Line2");
        DestinationPoints second = a.route("Line4", "West", "Main", "East");
        DestinationPoints third = a.route("Main", "East", "Line1", "Line2");
        stack(first, second, third);
        ThreadingUtil.runOnGUI(() -> eep.cancelStackedRoute(first, false));
        ThreadingUtil.runOnGUI(() -> eep.cancelStackedRoute(second, false));
        ThreadingUtil.runOnGUI(() -> eep.cancelStackedRoute(second, false)); // clicked twice
        assertEquals(List.of(third), eep.getStackedInterlocks());

        a.s.dispatcher().terminateActiveTrain(at, true, false);
        inLine1.drive(0.9f);
        a.waitFor(() -> a.isAllIn(inLine1.train, "Line2"), "the train in Line1 gone");
        inLine1.drive(0.0f);
        a.waitFor(third::isActive, "the one left is set");
        AllSystemsScenario.cancel(third);
        JUnitUtil.waitFor(12000);
        assertFalse(first.isActive(), "cancelled");
        assertFalse(second.isActive(), "cancelled");
        assertFalse(third.isActive(), "cancelled");
        assertTrue(eep.getStackedInterlocks().isEmpty(), "none left");
        JUnitUtil.waitFor(() -> a.lockedTurnouts().isEmpty(), () -> "still locked: " + a.lockedTurnouts());
    }

    /** With Route Overlap Result set to Stack, a route asked for by its buttons over an occupied Block waits. */
    @Test
    public void testAskedForOverAnOccupiedBlockItWaits() throws IOException {
        a.new Manual(SimulationTestLayouts.Loco.SHUNTER, "Line1", "East", 500);
        DestinationPoints route = a.route("Loop", "East", "Line1", "Line2");
        AllSystemsScenario.ask(route);
        assertFalse(route.isActive(), "not set");
        assertTrue(eep.isRouteStacked(route, false), "stacked, as the option says");
    }

    /** The same, over track Dispatcher has allocated. */
    @Test
    public void testAskedForOverDispatchersTrackItWaits() throws IOException {
        dispatcherHoldsWest();
        DestinationPoints route = a.route("Line4", "West", "Main", "East");
        AllSystemsScenario.ask(route);
        assertFalse(route.isActive(), "not set");
        assertTrue(eep.isRouteStacked(route, false), "stacked, as the option says");
    }

    /** Asked for each in turn, and refused. */
    private void stack(DestinationPoints... routes) {
        for (DestinationPoints r : routes) {
            AllSystemsScenario.stack(r);
        }
    }

    /** A train of Dispatcher's creeps up to the turnout at West, which it has set for Loop. */
    private ActiveTrain dispatcherHoldsWest() throws IOException {
        VirtualTrain t = a.s.place("Slow", SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Line2", 300);
        TrainInfo info = a.s.trainInfo(assertDoesNotThrow(() -> a.s.transit("In",
                a.s.section("Line3", "Line2", "Line3"), a.s.section("Line4", "Line3", "Line4"),
                a.s.section("West", "Line4", "West"), a.s.section("Loop", "West", "Loop"))),
                SimulationTestLayouts.Loco.DIESEL, 200, "Line3", "Loop");
        info.setMaxSpeed(0.03f);
        DispatcherOptionsForTests.holdTurnouts(true);
        ActiveTrain at = a.s.run(info);
        a.waitFor(() -> !AllSystemsScenario.standing(t), "creeps off");
        a.waitFor(() -> !a.lockedTurnouts().isEmpty(), "holds the turnout");
        return at;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        a = new AllSystemsScenario(folder);
        a.routing();
        eep = InstanceManager.getDefault(EntryExitPairs.class);
        eep.setOverlapOption(EntryExitPairs.OVERLAP_STACK);
    }

    @AfterEach
    public void tearDown() {
        // routes left stacked would be tried again every 10 s, in the tests after this one
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(EntryExitPairs.class).dispose());
        a.dispose();
        JUnitUtil.tearDown();
    }
}
