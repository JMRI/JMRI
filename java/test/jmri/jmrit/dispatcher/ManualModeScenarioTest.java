package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.NamedBean;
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
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * A train given to a person to drive by the Transit action Go to Manual Mode,
 * and given back with Resume Auto Running. Its speed is set by the Sections
 * allocated to it, not by signals.
 * <p>
 * Runs on {@link SimulationTestLayouts#loopWithPassingLoop()}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class ManualModeScenarioTest {

    private static final SimulationTestLayouts.Loco LOCO = SimulationTestLayouts.Loco.TANK;

    private DispatcherScenario s;
    private Thread.UncaughtExceptionHandler handler;
    private final List<String> uncaught = Collections.synchronizedList(new ArrayList<>());

    /**
     * Driven by hand right out of its last Section, and back into it, the train
     * stays its driver's, and Resume Auto Running takes it back.
     */
    @Test
    public void testDrivenOutOfItsLastSectionAndBack() throws IOException, NamedBean.BadNameException {
        Transit t = s.transit("Up", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        VirtualTrain train = s.place("Goods", LOCO, 200, "Line1", "East", 250);
        ActiveTrain at = s.run(s.trainInfo(t, LOCO, 200, "Line1", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 50.0, "running");
        AutoActiveTrain aat = toManualMode(at);
        drive(train, true, "Line3");
        assertEquals("WORKING/DISPATCHED", state(at), "still its driver's: " + s.events());
        drive(train, false, "Line2");
        assertEquals("WORKING/DISPATCHED", state(at), "still its driver's: " + s.events());
        ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "taken back, it ends its trip there");
        assertEquals(List.of(s.block("Line2")), SimulationTestUtil.truth(train).getBlocks());
        JUnitAppender.suppressMessagesContaining("train has no occupied section");
        assertEquals(List.of(), uncaught);
    }

    /**
     * Driven by hand on into its last Section, and brought back to where it was
     * given to its driver, as the help asks: given back, it runs on to the end
     * of its Transit and stops there.
     */
    @Test
    public void testBroughtBackToWhereItWasTakenOver() throws IOException, NamedBean.BadNameException {
        Transit t = s.transit("Up", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        VirtualTrain train = s.place("Goods", LOCO, 200, "Line1", "East", 250);
        ActiveTrain at = s.run(s.trainInfo(t, LOCO, 200, "Line1", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 50.0, "running");
        AutoActiveTrain aat = toManualMode(at);
        drive(train, true, "Line2");
        drive(train, false, "Line1");
        ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().contains(s.block("Line2")), "goes on into Line2");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "ends its trip");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(List.of(s.block("Line2")), SimulationTestUtil.truth(train).getBlocks(), "" + s.events());
        assertEquals(List.of(), uncaught);
    }

    /**
     * Given back somewhere Dispatcher doesn't have it, the train isn't run but
     * left stopped, and that is said.
     */
    @Test
    public void testGivenBackElsewhereItIsLeftStopped() throws IOException, NamedBean.BadNameException {
        Transit t = s.transit("Up", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"));
        VirtualTrain train = s.place("Goods", LOCO, 200, "Line1", "East", 250);
        ActiveTrain at = s.run(s.trainInfo(t, LOCO, 200, "Line1", "Line2"));
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 50.0, "running");
        AutoActiveTrain aat = toManualMode(at);
        drive(train, true, "Line3");
        ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
        s.waitFor(() -> at.getMode() == ActiveTrain.AUTOMATIC && at.getStatus() == ActiveTrain.STOPPED, "left stopped");
        JUnitUtil.waitFor(1000);
        assertEquals(0.0, SimulationTestUtil.truth(train).getSpeedMmPerSecond(), 0.0);
        assertEquals(ActiveTrain.STOPPED, at.getStatus());
        assertEquals(1, JUnitAppender.suppressMessagesContaining("given back to run automatically, but it isn't in Block Line2"),
                "that is said");
        // put back in that Block, and resumed in the Auto Trains window, it ends its trip there
        drive(train, false, "Line2");
        new JButtonOperator(new JFrameOperator(Bundle.getMessage("TitleAutoTrains")), Bundle.getMessage("ResumeButton"))
                .push();
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "ends its trip in Line2");
        JUnitAppender.suppressMessagesContaining("train has no occupied section");
        assertEquals(List.of(), uncaught);
    }

    /**
     * Driven by hand into the last Section of a Transit it comes back along,
     * and given back there, the train turns and comes back.
     */
    @Test
    public void testDrivenToWhereItReversesItComesBack() throws IOException, NamedBean.BadNameException {
        Transit t = s.transit("Up", s.section("Line1", "East", "Line1"), s.section("Line2", "Line1", "Line2"),
                s.section("Line3", "Line2", "Line3"));
        VirtualTrain train = s.place("Goods", LOCO, 200, "Line1", "East", 250);
        TrainInfo info = s.trainInfo(t, LOCO, 200, "Line1", "Line3");
        info.setReverseAtEnd(true);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() > 50.0, "running");
        AutoActiveTrain aat = toManualMode(at);
        drive(train, true, "Line3");
        ThreadingUtil.runOnGUI(aat::resumeAutomaticRunning);
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "comes back, and ends its trip");
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped");
        assertEquals(List.of(s.block("Line1")), SimulationTestUtil.truth(train).getBlocks(), "" + s.events());
        assertFalse(s.events().stream().anyMatch(e -> e.startsWith("Line4")), "" + s.events());
        assertEquals(List.of(), uncaught);
    }

    /** Drive a train by hand until all of it is in a Block, and stop it there. */
    private void drive(VirtualTrain train, boolean forward, String block) {
        DccThrottle throttle = SimulationTestUtil.throttle(LOCO.getAddress().getNumber());
        throttle.setIsForward(forward);
        throttle.setSpeedSetting(0.8f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getBlocks().equals(List.of(s.block(block))), "all in " + block);
        throttle.setSpeedSetting(0.0f);
        s.waitFor(() -> SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "stopped in " + block);
        throttle.setIsForward(true); // left as Dispatcher had it: otherwise Resume asks which way it is to go
        InstanceManager.getDefault(jmri.ThrottleManager.class).releaseThrottle(throttle, null);
    }

    private AutoActiveTrain toManualMode(ActiveTrain at) {
        AutoActiveTrain aat = Objects.requireNonNull(at.getAutoActiveTrain());
        ThreadingUtil.newThread(aat::initiateWorking, "Go to Manual Mode").start(); // as the action does
        s.waitFor(() -> at.getStatus() == ActiveTrain.WORKING && aat.getThrottle() == null, "in manual mode");
        return aat;
    }

    private static String state(ActiveTrain at) {
        return (at.getStatus() == ActiveTrain.WORKING ? "WORKING" : at.getStatusText()) + "/"
                + (at.getMode() == ActiveTrain.DISPATCHED ? "DISPATCHED" : at.getModeText());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        handler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            uncaught.add(thread.getName() + ": " + ex);
            ex.printStackTrace();
        });
        // no options left by another test
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        Thread.setDefaultUncaughtExceptionHandler(handler);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
