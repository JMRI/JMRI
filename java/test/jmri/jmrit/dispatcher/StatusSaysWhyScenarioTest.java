package jmri.jmrit.dispatcher;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A train's status in Dispatcher's window says why the train stands, where
 * that isn't plain: simulated trains.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class StatusSaysWhyScenarioTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    private ActiveTrain run() throws IOException, NamedBean.BadNameException {
        train = s.place("Goods", LOCO, 200, "Line2", "Line1", 300);
        return s.run(s.trainInfo(s.transit("Up", s.section("Line2", "Line1", "Line2"),
                s.section("Line3", "Line2", "Line3"), s.section("Line4", "Line3", "Line4")), LOCO, 200, "Line2",
                "Line4"));
    }

    /** The next Section is held by an Entry/Exit route: the train says so on its way, and stopped before it. */
    @Test
    public void testWaitsForHeldTrack() throws IOException, NamedBean.BadNameException {
        Block line4 = s.block("Line4");
        BlockHolders.Source route = track -> track == line4
                ? List.of(new BlockHolders.Holding("R1", BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R1"))
                : List.of();
        BlockHolders holders = InstanceManager.getDefault(BlockHolders.class);
        holders.addSource(route);
        s.dispatcher().setKeepOffEntryExitRoutes(true);
        ActiveTrain at = run();
        s.waitFor(() -> "RUNNING, waits for Section Line4, held by Entry/Exit route R1".equals(at.getStatusText()),
                "says what it waits for");
        SimulationTestUtil.waitForFrontIn(train, s.block("Line3"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped before Line4");
        assertTrue(at.getStatusText().endsWith("Section Line4, held by Entry/Exit route R1"),
                "still says so, RUNNING or WAITING: " + at.getStatusText());

        holders.removeSource(route);
        ThreadingUtil.runOnLayout(() -> holders.released(List.of(line4)));
        s.waitFor(() -> at.getStatus() == ActiveTrain.RUNNING && "RUNNING".equals(at.getStatusText()),
                "waits no longer");
        s.waitForStop(at, train);
        s.dispatcher().setKeepOffEntryExitRoutes(false);
    }

    /** The next Section is not for its type of train, whichever way its Sections are allocated. */
    @ParameterizedTest
    @ValueSource(ints = {ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN, ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS})
    public void testSectionNotForItsType(int method) throws IOException, NamedBean.BadNameException {
        train = s.place("Goods", LOCO, 200, "Line2", "Line1", 300);
        Transit t = s.transit("Up", s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"));
        Section last = t.getTransitSectionList().get(2).getSection();
        SectionTrainTypes.setNotFor(last, Set.of(ActiveTrain.LOCAL_FREIGHT));
        TrainInfo info = s.trainInfo(t, LOCO, 200, "Line2", "Line4");
        info.setTrainType(Bundle.getMessage("LOCAL_FREIGHT"));
        info.setAllocationMethod(method);
        ActiveTrain at = s.run(info);
        String why = "Section " + last.getDisplayName() + ", which is not for train type " + Bundle.getMessage("LOCAL_FREIGHT");
        s.waitFor(() -> why.equals(at.getWaitingFor()), "says why: " + at.getStatusText());

        SectionTrainTypes.setNotFor(last, Set.of());
        ThreadingUtil.runOnLayout(() -> s.dispatcher().queueScanOfAllocationRequests());
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4"), "goes on");
        s.waitFor(() -> at.getWaitingFor() == null, "waits no longer");
        s.waitForStop(at, train);
    }

    /** The train is lifted off the track. */
    @Test
    public void testNotSeen() throws IOException, NamedBean.BadNameException {
        s.dispatcher().setUseStrictTrainTracking(true);
        ActiveTrain at = run();
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().equals(List.of(s.block("Line3"))),
                "wholly in Line3");
        SimulationTestUtil.layout().remove(train);
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped");
        s.waitFor(() -> "STOPPED: no longer seen in Block Line3".equals(at.getStatusText()), "says why");
        JUnitAppender.suppressErrorMessageStartsWith("SimDiesel / Up:Train has no occupied section");
        ThreadingUtil.runOnLayout(() -> at.setStatus(ActiveTrain.RUNNING));
        assertFalse(at.getStatusText().contains("Line3"), "forgotten: " + at.getStatusText());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
