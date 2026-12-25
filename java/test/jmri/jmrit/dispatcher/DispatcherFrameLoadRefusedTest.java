package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jmri.Transit;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;

/**
 * A train that can't be loaded: the reason is in the log while the message is
 * on the screen, not only once somebody has answered it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherFrameLoadRefusedTest {

    private DispatcherScenario s;
    private Transit transit;

    @Test
    public void testNoTrainInStartBlock() {
        refused("No train in start block 'Main (IBMain)', cannot create an Active Train for 'SimDiesel'");
    }

    @Test
    public void testTransitNotIdle() {
        transit.setState(Transit.ASSIGNED);
        refused("Transit 'Out' not IDLE, cannot create an Active Train for 'SimDiesel'");
        transit.setState(Transit.IDLE);
    }

    private void refused(String why) {
        DispatcherFrame d = s.dispatcher();
        TrainInfo info = s.trainInfo(transit, SimulationTestLayouts.Loco.DIESEL, 300, "Main", "Line1");
        info.setTrainName(""); // as in a file saved for any loco
        info.setTrainUserName("");
        AtomicInteger result = new AtomicInteger(1);
        ThreadingUtil.runOnLayoutEventually(() -> result.set(d.loadTrainFromTrainInfo(info,
                DispatcherFrame.OVERRIDETYPE_ROSTER, SimulationTestLayouts.Loco.DIESEL.getId())));

        JDialogOperator message = new JDialogOperator(Bundle.getMessage("ErrorTitle"));
        JUnitAppender.assertErrorMessage(why);
        assertEquals(1, result.get(), "the message is still there");
        AtomicBoolean ran = new AtomicBoolean();
        ThreadingUtil.runOnLayoutEventually(() -> ran.set(true));
        JUnitUtil.waitFor(ran::get, "other work on the layout thread goes on meanwhile");
        assertEquals(1, result.get(), "the message is still there");

        new JButtonOperator(message, Bundle.getMessage("ButtonOK")).push();
        JUnitUtil.waitFor(() -> result.get() == -1, "not loaded");
        JUnitAppender.assertWarnMessage("failed to create Active Train 'SimDiesel'");
        assertTrue(d.getActiveTrainsList().isEmpty());
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        OptionsFile.setDefaultFileName(new File(folder, "dispatcheroptions.xml").getPath());
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        transit = s.transit("Out", s.section("Main", "West", "Main"), s.section("East", "Main|Loop", "East"),
                s.section("Line1", "East", "Line1"));
        SimulationTestLayouts.rosterEntry(SimulationTestLayouts.Loco.DIESEL);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
