package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import jmri.InstanceManager;
import jmri.Section;
import jmri.SensorManager;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.Transit;
import jmri.implementation.VirtualSignalHead;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A held Signal Head stops a train on the simulated loop, and lets it go on when
 * it is released: one with Simple Signal Logic, which sets it to red, and one
 * without, which goes on showing green.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class HeldSignalHeadScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    private DispatcherScenario s;
    private VirtualTrain train;

    /**
     * The head at the end of Line3 is held while the train is still in Line2,
     * or as it runs up to it.
     */
    @ParameterizedTest(name = "logic {0}, speed profile {1}, held with the train in {2}")
    @CsvSource({"false, false, Line2", "false, true, Line3", "true, false, Line3", "true, true, Line2"})
    public void testStopsTheTrainUntilReleased(boolean logic, boolean profile, String heldIn) throws Exception {
        Transit t = s.transit("Out", section("Line2", "Line1"), section("Line3", "Line2"), section("Line4", "Line3"));
        SignalHead withLogic = ScenarioSignalLogic.heads(s).head("Line3", "Line4");
        SignalHead head = logic ? withLogic : replace(withLogic);
        s.dispatcher().setStoppingSpeedName("Medium");
        train = s.place("Goods", DIESEL, 300, "Line2", "Line1", 400);
        TrainInfo info = s.trainInfo(t, DIESEL, 300, "Line2", "Line4");
        info.setUseSpeedProfile(profile);
        ActiveTrain at = s.run(info);
        s.waitFor(() -> truth().getSpeedMmPerSecond() > 0.0 && isIn(heldIn), "running in " + heldIn);
        ThreadingUtil.runOnLayout(() -> head.setHeld(true));

        s.waitFor(() -> truth().getSpeedMmPerSecond() == 0.0, "stopped");
        JUnitUtil.waitFor(3000);
        assertEquals(s.block("Line3"), truth().getFrontBlock(), "stands before the head");
        assertEquals(logic ? SignalHead.RED : SignalHead.GREEN, head.getAppearance(), "what the head shows");

        ThreadingUtil.runOnLayout(() -> head.setHeld(false));
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "goes on to Line4");
    }

    /**
     * Put a head with no logic, showing green, in the place of another.
     */
    private SignalHead replace(SignalHead other) {
        SignalHead head = new VirtualSignalHead("IH99", "No Logic");
        InstanceManager.getDefault(SignalHeadManager.class).register(head);
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (other.getDisplayName().equals(p.getEastBoundSignal())) {
                p.setEastBoundSignal(head.getDisplayName());
            } else if (other.getDisplayName().equals(p.getWestBoundSignal())) {
                p.setWestBoundSignal(head.getDisplayName());
            }
        }
        ThreadingUtil.runOnLayout(() -> head.setAppearance(SignalHead.GREEN));
        // there is no logic for Dispatcher to add direction sensors to
        s.dispatcher().setSetSSLDirectionalSensors(false);
        return head;
    }

    private SimulationTruth.TrainTruth truth() {
        return SimulationTestUtil.truth(train);
    }

    private boolean isIn(String block) {
        return truth().getFrontBlock() == s.block(block);
    }

    private Section section(String block, String from) {
        SensorManager sensors = InstanceManager.getDefault(SensorManager.class);
        Section section = s.section(block, from, block);
        section.setForwardBlockingSensorName(sensors.provideSensor("IS_" + block + "_F").getSystemName());
        section.setReverseBlockingSensorName(sensors.provideSensor("IS_" + block + "_R").getSystemName());
        return section;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        // between the Blocks of a turnout there is no Signal Head
        JUnitAppender.suppressMessagesContaining("new current signal is null - sometimes OK");
        s.dispose();
        JUnitUtil.tearDown();
    }
}
