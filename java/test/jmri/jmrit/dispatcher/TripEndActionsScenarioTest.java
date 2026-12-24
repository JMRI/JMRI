package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Transit;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A train's actions at the end of its trip, run on the simulated loop: the
 * train runs from Line1 round to Main, where its Transit ends, and the actions
 * for its last Section are for when it stops there. Its return trip, Main on
 * round through East to Line1, is a TrainInfo file that a Load Train Info
 * action loads.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TripEndActionsScenarioTest {

    private DispatcherScenario s;
    private Sensor arrived;
    private Transit outTransit;
    private Transit back;

    private TransitSection out() throws NamedBean.BadNameException, IOException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section east = s.section("East", "Main|Loop", "East");
        Transit t = s.transit("Out", line12, line34, west, main);
        outTransit = t;
        back = s.transit("Back", main, east, line12);
        TrainInfo backInfo = s.trainInfo(back, SimulationTestLayouts.Loco.DIESEL, 300, "Main", "Line1");
        jmri.util.FileUtil.createDirectory(jmri.util.FileUtil.getUserFilesPath() + "dispatcher" + File.separator
                + "traininfo");
        new TrainInfoFile().writeTrainInfo(backInfo, "Back.xml");
        return t.getTransitSectionList().get(3);
    }

    private static TransitSectionAction onStop(int what, int delayMs, String sWhat) {
        return new TransitSectionAction(TransitSectionAction.TRAINSTOP, what, delayMs, 0,
                TransitSectionAction.LOCOADDRESSTYPEDEFAULT, "", sWhat);
    }

    private ActiveTrain runOut(TransitSection mainSection, boolean terminateWhenDone) {
        TrainInfo info = s.trainInfo(outTransit, SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "Main");
        info.setTerminateWhenDone(terminateWhenDone);
        return s.run(info);
    }

    private ActiveTrain backTrain() {
        for (ActiveTrain at : s.dispatcher().getActiveTrainsList()) {
            if (at.getTransit() == back) {
                return at;
            }
        }
        return null;
    }

    /**
     * Terminate when Done: as the train stops at the end of its trip, its
     * action for the stop with no delay runs, and its Load Train Info action
     * with a delay loads the return trip once the delay is up, though the
     * train has been terminated meanwhile. Before, terminating the train
     * cancelled both, unless the first ran before the train was terminated.
     */
    @Test
    public void testTerminateWhenDoneRunsTheStopsActions() throws Exception {
        TransitSection main = out();
        main.addAction(onStop(TransitSectionAction.SETSENSORACTIVE, 0, arrived.getSystemName()));
        main.addAction(onStop(TransitSectionAction.LOADTRAININFO, 1000, "Back.xml"));
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        ActiveTrain at = runOut(main, true);

        s.waitFor(() -> !s.dispatcher().getActiveTrainsList().contains(at), "trip ended and terminated");
        assertEquals(s.block("Main"), SimulationTestUtil.truth(train).getFrontBlock(), "stopped in Main");
        // Dispatcher takes the train off its list just before it runs the stop's actions, on another thread
        s.waitFor(() -> arrived.getKnownState() == Sensor.ACTIVE, "the stop's action ran as the train was terminated");
        s.waitFor(() -> backTrain() != null, "return trip loaded once the delay was up");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East"), "return trip under way");
    }

    /**
     * A Terminate Train action does not cancel a Load Train Info action that is
     * counting down a longer delay: the return trip is loaded when that delay
     * is up. Before, terminating the train cancelled it, and it never loaded.
     */
    @Test
    public void testTerminateTrainActionKeepsAPendingLoad() throws Exception {
        TransitSection main = out();
        main.addAction(onStop(TransitSectionAction.TERMINATETRAIN, 1000, ""));
        main.addAction(onStop(TransitSectionAction.LOADTRAININFO, 1500, "Back.xml"));
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        ActiveTrain at = runOut(main, false);

        s.waitFor(() -> !s.dispatcher().getActiveTrainsList().contains(at), "terminated by its action");
        s.waitFor(() -> backTrain() != null, "return trip loaded once the load's delay was up");
        s.waitFor(() -> SimulationTestUtil.truth(train).getFrontBlock() == s.block("East"), "return trip under way");
    }

    /**
     * A train terminated from outside, as from the Active Trains table, still
     * has every action not yet run cancelled, a Load Train Info action waiting
     * out its delay included.
     */
    @Test
    public void testTerminatedFromOutsideCancelsAPendingLoad() throws Exception {
        TransitSection main = out();
        main.addAction(onStop(TransitSectionAction.LOADTRAININFO, 3000, "Back.xml"));
        VirtualTrain train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line1", "East", 400);
        ActiveTrain at = runOut(main, false);
        s.waitForStop(at, train);
        assertTrue(backTrain() == null, "not loaded yet: its delay is 3 s");
        ThreadingUtil.runOnGUI(() -> s.dispatcher().terminateActiveTrain(at, true, false));

        // the load would have run 3 s after the stop, and Load Train Info loads 2 s after it runs: 5 s at most
        // after the terminate. Waiting 7 s leaves 2 s to spare.
        JUnitUtil.waitFor(7000);
        assertTrue(backTrain() == null, "return trip not loaded");
        assertEquals(Sensor.INACTIVE, arrived.getKnownState(), "nothing else ran");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        arrived = InstanceManager.getDefault(SensorManager.class).provideSensor("IS_ARRIVED");
        JUnitUtil.setBeanStateAndWait(arrived, Sensor.INACTIVE);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
