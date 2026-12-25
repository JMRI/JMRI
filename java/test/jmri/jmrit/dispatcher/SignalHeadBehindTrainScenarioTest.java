package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SensorManager;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.implementation.VirtualSignalHead;
import jmri.jmrit.blockboss.BlockBossLogic;
import jmri.jmrit.blockboss.BlockBossLogicProvider;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.simulation.SimulatedLoco;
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

/**
 * A turnout in a Block of its own, whose Signal Heads' logic watches that Block:
 * the head at the way in goes to red behind a train that has come in, and
 * doesn't stop it there. On the simulated loop from Line3 through the turnout
 * in West, and on the simulated junction through its crossover.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class SignalHeadBehindTrainScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private final List<Float> settings = Collections.synchronizedList(new ArrayList<>());

    /**
     * It runs through the turnout, either way, without stopping before its
     * destination.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Main", "Loop"})
    public void testRunsThroughATurnout(String road) throws Exception {
        loop();
        VirtualTrain train = place(300, "Line3", "Line2", 500);
        run(300, "Line3", road, section("Line3", "Line2"), section("Line4", "Line3"), section("West", "Line4"),
                section(road, "West"));
        waitForFront(train, road);
        synchronized (settings) {
            assertTrue(settings.stream().allMatch(v -> v > 0.0f), "speeds set as far as " + road + ": " + settings);
        }
    }

    /**
     * It starts from the turnout.
     */
    @Test
    public void testStartsFromATurnout() throws Exception {
        loop();
        VirtualTrain train = place(150, "West", "Line4", 200);
        run(150, "West", "Main", section("West", "Line4"), section("Main", "West"));
        waitForFront(train, "Main");
    }

    /**
     * It stops on the turnout for want of the next Section, and goes on once
     * that is free and allocated to it. With direction sensors in the signal
     * logic it would have waited for both at the signal.
     */
    @Test
    public void testGoesOnFromATurnoutAsItsNextSectionIsFree() throws Exception {
        loop();
        s.dispatcher().setSetSSLDirectionalSensors(false);
        VirtualTrain train = place(150, "Line4", "Line3", 400);
        Section main = section("Main", "West");
        main.setState(Section.REVERSE);
        run(150, "Line4", "Main", section("Line4", "Line3"), section("West", "Line4"), main);
        s.waitFor(() -> front(train) == s.block("West")
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "standing on the turnout");

        main.setState(Section.FREE);
        s.dispatcher().queueScanOfAllocationRequests();
        waitForFront(train, "Main");
    }

    /**
     * It runs over a crossover from one line to the other, each half in a Block
     * of its own.
     */
    @Test
    public void testRunsOverACrossover(@TempDir File folder) throws Exception {
        s.dispose();
        s = new DispatcherScenario(folder, SimulationTestLayouts::junctionWithCrossover);
        LayoutTurnout xo = s.layout().getEditor().getLayoutTurnouts().stream()
                .filter(LayoutTurnout::isTurnoutTypeXover).findFirst().orElseThrow();
        ThreadingUtil.runOnGUI(() -> {
            xo.setSignalA1Name(head("Up1 to crossover"));
            xo.setSignalB1Name(head("Up2 to crossover"));
            xo.setSignalC1Name(head("Down2 to crossover"));
            xo.setSignalD1Name(head("Down1 to crossover"));
        });
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALHEAD);
        // the other boundaries have no signals
        s.dispatcher().setSetSSLDirectionalSensors(false);
        VirtualTrain train = VirtualTrain.builder("Goods").length(150)
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL)).length(150).build()).build();
        SimulationTestUtil.place(train, s.block("Up1"), null, 600);
        s.waitFor(() -> s.block("Up1").getState() == Block.OCCUPIED, "train seen in Up1");
        run(150, "Up1", "Down2", section("Up1", "CrossoverUp"), section("CrossoverUp", "Up1"),
                section("CrossoverDown", "CrossoverUp"), section("Down2", "CrossoverDown"));
        waitForFront(train, "Down2");
    }

    /** A Signal Head at red while either half of the crossover is occupied. */
    private String head(String name) {
        SignalHeadManager manager = InstanceManager.getDefault(SignalHeadManager.class);
        SignalHead head = new VirtualSignalHead("IH" + (manager.getNamedBeanSet().size() + 1), name);
        manager.register(head);
        BlockBossLogic logic = BlockBossLogic.getStoppedObject(head);
        logic.setMode(BlockBossLogic.SINGLEBLOCK);
        logic.setSensor1(s.block("CrossoverUp").getSensor().getDisplayName());
        logic.setSensor2(s.block("CrossoverDown").getSensor().getDisplayName());
        InstanceManager.getDefault(BlockBossLogicProvider.class).register(logic);
        logic.start();
        return name;
    }

    private void loop() {
        ScenarioSignalLogic signals = ScenarioSignalLogic.heads(s);
        signals.watchTurnoutBlocks();
    }

    private VirtualTrain place(double lengthMm, String block, String from, double mm) throws Exception {
        return s.place("Goods", DIESEL, lengthMm, block, from, mm);
    }

    private void run(double lengthMm, String start, String end, Section... sections) throws Exception {
        TrainInfo info = s.trainInfo(s.transit("Out", sections), DIESEL, lengthMm, start, end);
        ThreadingUtil.runOnGUIwithReturn(() -> {
            ActiveTrain at = s.run(info);
            // called with the throttle locked, so this asks nothing of the train
            at.getAutoActiveTrain().getThrottle().addPropertyChangeListener(jmri.Throttle.SPEEDSETTING,
                    e -> settings.add((Float) e.getNewValue()));
            return at;
        });
    }

    private Section section(String block, String from) {
        SensorManager sensors = InstanceManager.getDefault(SensorManager.class);
        Section section = s.section(block, from, block);
        section.setForwardBlockingSensorName(sensors.provideSensor("IS_" + block + "_F").getSystemName());
        section.setReverseBlockingSensorName(sensors.provideSensor("IS_" + block + "_R").getSystemName());
        return section;
    }

    private static Block front(VirtualTrain train) {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private void waitForFront(VirtualTrain train, String block) {
        s.waitFor(() -> front(train) == s.block(block), "front into " + block);
        assertEquals(0, SimulationTestUtil.truth().getCollisions().size(), "collisions");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        // no Signal Head at some of the boundaries
        JUnitAppender.suppressMessagesContaining("new current signal is null - sometimes OK",
                "no signal faces block CrossoverDown");
        s.dispose();
        JUnitUtil.tearDown();
    }
}
