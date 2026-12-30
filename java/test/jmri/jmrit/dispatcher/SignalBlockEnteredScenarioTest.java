package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JButton;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Section;
import jmri.SensorManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;

/**
 * Something else goes into the Block a signal protects, after its Section was
 * allocated to an automatic train and before the train comes to the signal: the
 * signal holds the train until it has gone, with Signal Heads and with Signal Masts, each with their logic. The
 * train runs round the simulated loop, and a wagon is put down in Line4, seen
 * by its detector only.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(240)
public class SignalBlockEnteredScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;
    private ActiveTrain at;

    /**
     * It goes in while the train is still a Block away from the signal. With
     * Strict Occupancy Checking on, the train would have been stopped already.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void testThereBeforeTheTrainComesToTheSignal(boolean heads) throws Exception {
        run(heads, false, 0);
        waitForFront("Line2", 0);
        VirtualTrain wagon = putDownWagon();
        waitForStand();
        assertEquals(s.block("Line3"), front(), "held by its signal");

        SimulationTestUtil.layout().remove(wagon);
        waitForFront("Main", 0);
    }

    /**
     * A train alone goes round twice, never stopped by the signals it passes,
     * which go to stop behind it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void testNotStoppedByTheSignalsItPasses(boolean heads) throws Exception {
        run(heads, true, 0);
        for (int i = 0; i < 2; i++) {
            waitForFront("Main", 0);
            waitForFront("Line2", 0);
        }
        synchronized (settings) {
            assertTrue(settings.stream().allMatch(v -> v > 0.0f), "speeds set: " + settings);
        }
    }

    /**
     * A train that takes longer to stop than its signal allows comes to a stand
     * with its front in the Block beyond, which its own wheels then keep
     * occupied. Its operator sets it going again, once the wagon has gone, and
     * says that only the train is in the Block.
     */
    @Test
    public void testResumedAfterStoppingPastTheSignal() throws Exception {
        // far more momentum than its roster entry says
        s.dispatcher().setStoppingSpeedName("Medium");
        lengthMm = 450; // on a busy computer it stops up to 360 mm in: its tail is to be in Line3 yet
        run(false, false, 14);
        waitForFront("Line2", 0);
        VirtualTrain wagon = putDownWagon();
        waitForStand();
        assertEquals(s.block("Line4"), front(), "past its signal");

        SimulationTestUtil.layout().remove(wagon);
        JFrameOperator window = new JFrameOperator(Bundle.getMessage("TitleAutoTrains"));
        JButton stop = JButtonOperator.waitJButton((java.awt.Container) window.getSource(),
                Bundle.getMessage("StopButton"), true, true);
        ThreadingUtil.runOnGUI(stop::doClick);
        s.waitFor(() -> at.getStatus() == ActiveTrain.STOPPED, "stopped by its operator");
        JButton resume = JButtonOperator.waitJButton((java.awt.Container) window.getSource(),
                Bundle.getMessage("ResumeButton"), true, true);
        Thread answer = JemmyUtil.createModalDialogOperatorThread(Bundle.getMessage("ResumeAutoButton"), "Yes");
        ThreadingUtil.runOnGUIEventually(resume::doClick);
        s.waitFor(() -> !answer.isAlive(), "asked whether only the train is in Line4");
        waitForFront("Main", 0);
    }

    private int lengthMm = 300;
    private final List<Float> settings = java.util.Collections.synchronizedList(new ArrayList<>());

    /** Not by the train's status, which goes back to Running as the Sections of its next round are allocated. */
    private void waitForStand() {
        s.waitFor(() -> at.getAutoActiveTrain().getThrottle().getSpeedSetting() <= 0.0f
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "standing");
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private void waitForFront(String block, double mm) {
        s.waitFor(() -> {
            SimulationTruth.TrainTruth t = SimulationTestUtil.truth(train);
            return t.getFrontBlock() == s.block(block) && t.getFrontPositionMm() >= mm;
        }, "front " + mm + " mm into " + block);
    }

    /** At the far end of Line4, so that there is room to stop. */
    private VirtualTrain putDownWagon() {
        VirtualTrain wagon = VirtualTrain.builder("Wagon").length(100)
                .loco(SimulatedLoco.builder(SimulationTestUtil.address(99)).length(100).build()).build();
        SimulationTestUtil.place(wagon, s.block("Line4"), s.block("Line3"), 690);
        s.waitFor(() -> s.block("Line4").getState() == Block.OCCUPIED, "wagon seen in Line4");
        return wagon;
    }

    /**
     * Run the train round and round from Line1, following signals.
     */
    private void run(boolean heads, boolean strict, int cv4) throws Exception {
        RosterEntry re = SimulationTestLayouts.rosterEntry(DIESEL);
        SimulatedLoco.Builder loco = SimulatedLoco.builder(re).length(200);
        if (cv4 > 0) {
            loco.momentum(6, cv4);
        }
        train = VirtualTrain.builder("Goods").loco(loco.build()).length(lengthMm).build();
        SimulationTestUtil.place(train, s.block("Line1"), s.block("East"), 500);
        s.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "train seen in Line1");
        Section[] round = heads ? sectionsForHeads() : sectionsFromMasts();
        s.dispatcher().setUseStrictTrainTracking(strict);
        TrainInfo info = s.trainInfo(s.transit("Round", round), DIESEL, lengthMm, "Line1", "Line1");
        info.setResetWhenDone(true);
        info.setReverseAtEnd(false);
        info.setDelayedRestart(ActiveTrain.NODELAY);
        at = ThreadingUtil.runOnGUIwithReturn(() -> {
            ActiveTrain loaded = s.run(info);
            // called with the throttle locked, so this asks nothing of the train
            loaded.getAutoActiveTrain().getThrottle().addPropertyChangeListener(jmri.Throttle.SPEEDSETTING,
                    e -> settings.add((Float) e.getNewValue()));
            return loaded;
        });
    }

    private Section[] sectionsForHeads() {
        Section[] round = {section("Line1", "East"), section("Line2", "Line1"), section("Line3", "Line2"),
                section("Line4", "Line3"), section("West", "Line4"), section("Main", "West"),
                section("East", "Main|Loop"), null};
        round[7] = round[0];
        ScenarioSignalLogic.heads(s);
        return round;
    }

    private Section section(String block, String from) {
        SensorManager sensors = InstanceManager.getDefault(SensorManager.class);
        Section section = s.section(block, from, block);
        section.setForwardBlockingSensorName(sensors.provideSensor("IS_" + block + "_F").getSystemName());
        section.setReverseBlockingSensorName(sensors.provideSensor("IS_" + block + "_R").getSystemName());
        return section;
    }

    private Section[] sectionsFromMasts() throws JmriException {
        ScenarioSignalLogic signals = ScenarioSignalLogic.masts(s);
        Section first = signals.section("Main to East", "Line1 to Line2");
        return new Section[]{first, signals.section("Line1 to Line2", "Line2 to Line3"),
                signals.section("Line2 to Line3", "Line3 to Line4"),
                signals.section("Line3 to Line4", "Line4 to West"),
                signals.section("Line4 to West", "Main to East"), first};
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        boolean collided = !SimulationTestUtil.truth().getCollisions().isEmpty();
        // between the Blocks of a turnout there is no Signal Head
        JUnitAppender.suppressMessagesContaining("new current signal is null - sometimes OK");
        s.dispose();
        JUnitUtil.tearDown();
        assertFalse(collided, "ran into the wagon");
    }
}
