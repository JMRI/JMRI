package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.Hashtable;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.NamedBeanHandle;
import jmri.NamedBeanHandleManager;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.SignalMast;
import jmri.SignalMastLogic;
import jmri.SignalMastLogicManager;
import jmri.SignalMastManager;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A mast goes to stop just before a train reaches it, too late for the train
 * to stop short. It stops in the next Block, which has no mast at its end, and
 * goes on by itself once the mast it ran past would let it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class RanPastMastScenarioTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;
    private SignalMast mast;
    private ActiveTrain at;

    /** Run the train past the mast between Line2 and Line3, held as it gets there, until it stands in Line3. */
    private void runPast(boolean hold) throws IOException, NamedBean.BadNameException {
        runPast(hold, () -> { });
    }

    private void runPast(boolean hold, Runnable first) throws IOException, NamedBean.BadNameException {
        ScenarioSignals.masts(s, "Line2", "Line3", "Clear");
        train = s.place("Goods", LOCO, 200, "Line1", "East", 400);
        at = s.run(s.trainInfo(s.transit("Round", s.section("Line1", "East", "Line1"),
                s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main")), LOCO, 200, "Line1", "Main"));
        s.waitFor(() -> isIn("Line2") && SimulationTestUtil.truth(train).getFrontPositionMm()
                > s.block("Line2").getLengthMm() - 120, "nearly at the mast");
        mast = InstanceManager.getDefault(SignalMastManager.class)
                .getSignalMast(at.getAutoActiveTrain().getCurrentSignal());
        assertNotNull(mast);
        ThreadingUtil.runOnLayout(first::run);
        ThreadingUtil.runOnLayout(() -> {
            if (hold) {
                mast.setHeld(true);
            } else {
                mast.setAspect("Stop");
            }
        });
        s.waitFor(() -> isIn("Line3") && SimulationTestUtil.isStanding(train), "ran past it, and stopped in Line3");
        JUnitUtil.waitFor(2000); // it looks each half second
        assertTrue(isIn("Line3") && SimulationTestUtil.isStanding(train), "still held");
    }

    private boolean isIn(String block) {
        return SimulationTestUtil.truth(train).getFrontBlock() == s.block(block);
    }

    private void goesOn() {
        s.waitFor(() -> isIn("Main"), "goes on by itself");
        s.waitForStop(at, train);
        assertEquals(ActiveTrain.DONE, at.getStatus());
    }

    @Test
    public void testGoesOnWhenReleased() throws IOException, NamedBean.BadNameException {
        runPast(true);
        ThreadingUtil.runOnLayout(() -> mast.setHeld(false));
        goesOn();
    }

    @Test
    public void testGoesOnWhenCleared() throws IOException, NamedBean.BadNameException {
        runPast(false);
        ThreadingUtil.runOnLayout(() -> mast.setAspect("Clear"));
        goesOn();
    }

    /** With signal mast logic, the mast stays at Stop for the train itself, which goes on once all else is right. */
    @Test
    public void testGoesOnWhenOnlyTheTrainKeepsItAtStop() throws IOException, NamedBean.BadNameException {
        Sensor gate = InstanceManager.getDefault(SensorManager.class).provideSensor("ISGATE");
        JUnitUtil.setBeanStateAndWait(gate, Sensor.ACTIVE);
        runPast(true, () -> addLogic(gate));
        JUnitUtil.setBeanStateAndWait(gate, Sensor.INACTIVE);
        ThreadingUtil.runOnLayout(() -> mast.setHeld(false));
        s.waitFor(() -> "Stop".equals(mast.getAspect()), "at Stop");
        JUnitUtil.waitFor(2000);
        assertTrue(isIn("Line3") && SimulationTestUtil.isStanding(train), "still held, by the gate");
        JUnitUtil.setBeanStateAndWait(gate, Sensor.ACTIVE);
        assertEquals("Stop", mast.getAspect(), "still, as the train is in Line3");
        goesOn();
    }

    /** The mast's logic: it clears for Line3 and Line4 empty, and the gate active. */
    private void addLogic(Sensor gate) {
        SignalMast next = InstanceManager.getDefault(SignalMastManager.class)
                .provideSignalMast("IF$vsm:basic:one-searchlight($0099)");
        next.setAspect("Clear");
        SignalMastLogic logic = InstanceManager.getDefault(SignalMastLogicManager.class).newSignalMastLogic(mast);
        logic.setDestinationMast(next);
        Hashtable<Block, Integer> blocks = new Hashtable<>();
        blocks.put(s.block("Line3"), Block.UNOCCUPIED);
        blocks.put(s.block("Line4"), Block.UNOCCUPIED);
        logic.setBlocks(blocks, next);
        Hashtable<NamedBeanHandle<Sensor>, Integer> sensors = new Hashtable<>();
        sensors.put(InstanceManager.getDefault(NamedBeanHandleManager.class).getNamedBeanHandle("ISGATE", gate),
                Sensor.ACTIVE);
        logic.setSensors(sensors, next);
        logic.initialise();
    }

    /** It ran past the mast into the end of its route, from where it goes back: the mast is behind it then. */
    @Test
    public void testGoesBackFromTheEndOfItsRoute() throws IOException, NamedBean.BadNameException {
        ScenarioSignals.masts(s, "Line2", "Line3", "Clear");
        train = s.place("Goods", LOCO, 200, "Line1", "East", 400);
        TrainInfo info = s.trainInfo(s.transit("There", s.section("Line1", "East", "Line1"),
                s.section("Line2", "Line1", "Line2"), s.section("Line3", "Line2", "Line3")), LOCO, 200, "Line1", "Line3");
        info.setReverseAtEnd(true);
        at = s.run(info);
        s.waitFor(() -> isIn("Line2") && SimulationTestUtil.truth(train).getFrontPositionMm()
                > s.block("Line2").getLengthMm() - 120, "nearly at the mast");
        mast = InstanceManager.getDefault(SignalMastManager.class)
                .getSignalMast(at.getAutoActiveTrain().getCurrentSignal());
        assertNotNull(mast);
        ThreadingUtil.runOnLayout(() -> mast.setHeld(true));
        s.waitFor(() -> isIn("Line3"), "ran past it");
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line1")), "back in Line1");
    }

    /** Taken over to be driven by hand where it stands, and given back, it isn't held for the mast it ran past. */
    @Test
    public void testGivenBackAfterWorkingByHandIsNotHeld() throws IOException, NamedBean.BadNameException {
        runPast(true);
        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().initiateWorking());
        s.waitFor(() -> at.getStatus() == ActiveTrain.WORKING, "worked by hand");
        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().resumeAutomaticRunning());
        goesOn();
        assertTrue(mast.getHeld());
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
        // there is no mast ahead of it in Line1, nor from Line3 on
        JUnitAppender.suppressWarnMessageStartsWith("SimDiesel: new current signalmast is null");
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
