package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train that runs back and forth, reversing at the end of its Transit and
 * restarting at its start, makes two round trips. With Restart, allocation
 * turns round as soon as the last Section of the way back is allocated, while
 * the train is still on its way there; the Sections ahead of it then are not
 * ones it goes back through.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}, from Line4
 * through West into Main and back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class BackAndForthRestartScenarioTest {

    private DispatcherScenario s;

    @Test
    public void testTwoRoundTrips() throws IOException, NamedBean.BadNameException {
        Section line4 = s.section("Line4", "Line3", "Line4");
        Section westSection = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Transit t = s.transit("Into Main and back", line4, westSection, main);
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 300);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setReverseAtEnd(true);
        info.setResetWhenDone(true);
        ActiveTrain at = s.run(info);
        for (int trip = 1; trip <= 2; trip++) {
            int n = trip;
            s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")),
                    "trip " + n + ": out into Main");
            s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4")
                    && !SimulationTestUtil.truth(train).getBlocks().contains(s.block("West")),
                    "trip " + n + ": back in Line4");
            assertTrue(at.getStatus() != ActiveTrain.STOPPED, "not stopped by Dispatcher: " + s.events());
        }
    }

    /**
     * Started in the second Section of its Transit, the train runs back and
     * forth between there and the end. The first Section isn't allocated to
     * it, however far ahead it is allocated Sections.
     */
    @Test
    public void testStartedPartWayAllocatedAsFarAsItCan() throws IOException, NamedBean.BadNameException {
        startedPartWay(ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN, false);
    }

    @Test
    public void testStartedPartWayAllocatedToSafeSections() throws IOException, NamedBean.BadNameException {
        startedPartWay(ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS, false);
    }

    @Test
    public void testStartedPartWayWithPreventDeadlock() throws IOException, NamedBean.BadNameException {
        startedPartWay(ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN, true);
    }

    private void startedPartWay(int method, boolean preventDeadlock) throws IOException, NamedBean.BadNameException {
        Section line3 = s.section("Line3", "Line2", "Line3");
        Transit t = s.transit("Into Main and back", line3, s.section("Line4", "Line3", "Line4"),
                s.section("West", "Line4", "West"), s.section("Main", "West", "Main"));
        t.getTransitSectionList().get(1).setSafe(true);
        t.getTransitSectionList().get(3).setSafe(true);
        VirtualTrain train = s.place("Short", SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Line3", 300);
        TrainInfo info = s.trainInfo(t, SimulationTestLayouts.Loco.DIESEL, 150, "Line4", "Main");
        info.setStartBlockSeq(2);
        info.setReverseAtEnd(true);
        info.setResetWhenDone(true);
        info.setAllocationMethod(method);
        s.dispatcher().setPreventDeadlock(preventDeadlock);
        AtomicBoolean allocated = new AtomicBoolean();
        line3.addPropertyChangeListener(Section.PROPERTY_ALLOCATED_TO, e -> allocated.set(true));
        ActiveTrain at = s.run(info);
        for (int trip = 1; trip <= 2; trip++) {
            int n = trip;
            s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Main")),
                    "trip " + n + ": out into Main");
            s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("Line4")
                    && !SimulationTestUtil.truth(train).getBlocks().contains(s.block("West")),
                    "trip " + n + ": back in Line4");
            assertTrue(at.getStatus() != ActiveTrain.STOPPED, "not stopped by Dispatcher: " + s.events());
        }
        assertFalse(allocated.get(), "the Section before its start is never allocated to it");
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
        // still on its way: ended before it is taken off the track, or Dispatcher warns that it is in no Section
        for (ActiveTrain at : List.copyOf(s.dispatcher().getActiveTrainsList())) {
            ThreadingUtil.runOnLayout(() -> s.dispatcher().terminateActiveTrain(at, true, false));
        }
        s.dispatcher().queueWaitForEmpty();
        s.dispose();
        JUnitUtil.tearDown();
    }
}
