package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Which track an automatic train is given, and where it goes and waits as a
 * result, as the help for Transits, Dispatcher, its options and Activate New
 * Train describes it, run on the simulated loop.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class AllocationScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private static List<String> allocated(ActiveTrain at) {
        return at.getAllocatedSectionList().stream().map(as -> as.getSection().getUserName())
                .collect(Collectors.toList());
    }

    /**
     * Alternate Sections: a train takes the primary Section where it is free,
     * and the alternate where another train stands in the primary.
     */
    @ParameterizedTest
    @CsvSource({"false, Main", "true, Loop"})
    public void testAlternateSection(boolean primaryOccupied, String expected) throws Exception {
        Transit t = InstanceManager.getDefault(TransitManager.class).createNewTransit("By Main or Loop");
        t.addTransitSection(new TransitSection(s.section("Line4", "Line3", "Line4"), 1, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("West", "Line4", "West"), 2, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("Main", "West", "Main"), 3, Section.FORWARD));
        t.addTransitSection(new TransitSection(s.section("Loop", "West", "Loop"), 3, Section.FORWARD, true));
        t.addTransitSection(new TransitSection(s.section("East", "Main|Loop", "East"), 4, Section.FORWARD));
        if (primaryOccupied) {
            s.place("Standing", SimulationTestLayouts.Loco.TANK, 200, "Main", "West", 700);
        }
        train = s.place("Goods", DIESEL, 300, "Line4", "Line3", 600);
        s.run(s.trainInfo(t, DIESEL, 300, "Line4", "East"));
        s.waitFor(() -> front() != s.block("Line4") && front() != s.block("West"), "through West");
        assertEquals(s.block(expected), front(), "road taken");
    }

    /**
     * Allocate a number of Sections ahead: a train is given no more Sections
     * ahead of it than that, and still runs through to its destination.
     */
    @Test
    public void testNumberOfSectionsAhead() throws Exception {
        Transit t = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main"));
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line2", "Main");
        info.setAllocationMethod(2);
        AtomicInteger most = new AtomicInteger();
        // each Section as it is allocated, with how many the train then has that it has not entered
        ActiveTrain at = s.run(info);
        at.addPropertyChangeListener(ActiveTrain.PROPERTY_SECTION_ALLOCATED, e -> most.accumulateAndGet(
                (int) at.getAllocatedSectionList().stream().filter(as -> !as.getEntered()).count(), Math::max));
        s.waitFor(() -> front() == s.block("Main"), "through to Main");
        assertEquals(2, most.get(), "most Sections ahead at once");
    }

    /**
     * Without Auto Allocate, a train waits for the dispatcher to allocate each
     * Section, and stops at the end of its allocation.
     */
    @Test
    public void testAllocatedByHand() throws Exception {
        Transit t = s.transit("Out", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"));
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 650);
        s.dispatcher().setAutoAllocate(false);
        s.dispatcher().setStoppingSpeedName("Medium");
        ActiveTrain at = s.run(s.trainInfo(t, DIESEL, 300, "Line2", "Line4"));
        s.waitFor(() -> at.getAutoActiveTrain().getAutoEngineer() != null, "ready to run");
        assertEquals("Line2", at.getNextSectionToAllocateName(), "asks for the Section it starts in first");
        allocateNext();
        assertEquals(List.of("Line2"), allocated(at));
        assertEquals("Line3", at.getNextSectionToAllocateName(), "then for the next");
        assertFalse(SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 0.0, "stands until it has it");

        allocateNext();
        s.waitFor(() -> front() == s.block("Line3"), "goes into Line3");
        s.waitForStop(at, train);
        assertEquals(s.block("Line3"), front(), "stops at the end of its allocation");

        allocateNext();
        s.waitFor(() -> front() == s.block("Line4"), "goes on into Line4");
    }

    private void allocateNext() {
        ThreadingUtil.runOnGUI(() -> s.dispatcher().activeTrainsTableModel.setValueAt(null, 0,
                DispatcherFrame.ActiveTrainsTableModel.ALLOCATEBUTTON_COLUMN));
    }

    /**
     * Wait Where Trains Can Stop: a train whose way on is blocked beyond a
     * turnout Section too short to stop it in waits in the Section before the
     * turnout. Without the option it goes on into the turnout Section, and
     * stands on the turnout.
     */
    @ParameterizedTest
    @CsvSource({"true, Line4", "false, West"})
    public void testWaitWhereTrainsCanStop(boolean option, String expected) throws Exception {
        Transit t = s.transit("Out", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
        s.dispatcher().setWaitWhereTrainsCanStop(option);
        s.dispatcher().setStoppingSpeedName("Medium");
        s.place("Standing", SimulationTestLayouts.Loco.TANK, 200, "Main", "West", 700);
        train = s.place("Goods", DIESEL, 300, "Line3", "Line2", 850);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line3", "Main");
        // slower than usual: West is 250 mm long, and the train would stop some 210 mm into it, so 0.2 s behind on a
        // busy computer would take it on into Main
        info.setMaxSpeed(0.3f);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> front() != s.block("Line3"), "off");
        s.waitForStop(at, train);
        assertEquals(s.block(expected), front(), "waits in");
    }

    /**
     * Priority: of two trains asking for the same Section, the one with the
     * higher priority is given it, though the other asked first.
     */
    @ParameterizedTest
    @CsvSource({"3, 7, Loop", "7, 3, Main"})
    public void testPriority(int priorityFromMain, int priorityFromLoop, String expected) throws Exception {
        Section main = s.section("Main", "West", "Main");
        Section loop = s.section("Loop", "West", "Loop");
        Section east = s.section("East", "Main|Loop", "East");
        Section line1 = s.section("Line1", "East", "Line1");
        train = s.place("Goods", DIESEL, 200, "Main", "West", 700);
        s.place("Local", SimulationTestLayouts.Loco.TANK, 200, "Loop", "West", 700);
        s.dispatcher().setAutoAllocate(false);
        TrainInfo goods = s.trainInfo(s.transit("From Main", main, east, line1), DIESEL, 200, "Main", "Line1");
        goods.setPriority(priorityFromMain);
        TrainInfo local = s.trainInfo(s.transit("From Loop", loop, east, line1), SimulationTestLayouts.Loco.TANK, 200,
                "Loop", "Line1");
        local.setPriority(priorityFromLoop);
        ActiveTrain fromMain = s.run(goods);
        ActiveTrain fromLoop = s.run(local);
        s.waitFor(() -> fromMain.getAutoActiveTrain().getAutoEngineer() != null
                && fromLoop.getAutoActiveTrain().getAutoEngineer() != null, "both ready to run");
        // the Sections they stand in, by hand
        ThreadingUtil.runOnGUI(() -> {
            s.dispatcher().allocateNextRequested(0);
            s.dispatcher().allocateNextRequested(1);
        });
        assertEquals(List.of("Main", "Loop"), List.of(allocated(fromMain).get(0), allocated(fromLoop).get(0)));

        // and now both ask for East
        ThreadingUtil.runOnGUI(() -> {
            s.dispatcher().setAutoAllocate(true);
            s.dispatcher().queueScanOfAllocationRequests();
        });
        ActiveTrain first = expected.equals("Main") ? fromMain : fromLoop;
        ActiveTrain second = first == fromMain ? fromLoop : fromMain;
        s.waitFor(() -> allocated(first).contains("East"), "East given to the train from " + expected);
        assertFalse(allocated(second).contains("East"), "and not to the other");
    }

    /**
     * A Section ahead of a running train released by hand: the train stops
     * before it, with its Held box ticked so that it isn't given the Section
     * again at once.
     */
    @Test
    public void testReleasedAheadStopsTheTrain() throws Exception {
        Transit t = s.transit("Out", s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"));
        train = s.place("Goods", DIESEL, 300, "Line3", "Line2", 400);
        s.dispatcher().setStoppingSpeedName("Medium");
        // Line3 stays allocated, so that West is the third row; and the train is slow, so that it is well short of West
        // as that is released, also on a busy computer
        s.dispatcher().setAutoRelease(false);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line3", "West");
        info.setMaxSpeed(0.3f);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> allocated(at).equals(List.of("Line3", "Line4", "West")), "all allocated");
        ThreadingUtil.runOnGUI(() -> s.dispatcher().releaseAllocatedSectionFromTable(2));
        s.waitFor(() -> !allocated(at).contains("West"), "West released");
        assertTrue(at.holdAllocation(), "Held");
        s.waitFor(() -> front() == s.block("Line4"), "runs on into Line4");
        s.waitForStop(at, train);
        assertEquals(s.block("Line4"), front(), "stops before West");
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
