package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Timebase;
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
 * A train with a Pause action in one of its Sections, run on the simulated
 * loop with a fast clock that makes a minute of a second.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class PauseScenarioTest {

    private DispatcherScenario s;
    private VirtualTrain train;
    private Timebase clock;
    private final AtomicInteger minutes = new AtomicInteger();

    /**
     * Run from Line3 through Line4, West and Main to the last Block given,
     * with a pause as it enters a Section.
     */
    private ActiveTrain run(double frontMm, String pauseIn, int minutes, String last) throws Exception {
        List<Section> sections = new ArrayList<>(List.of(s.section("Line3", "Line2", "Line3"),
                s.section("Line4", "Line3", "Line4"), s.section("West", "Line4", "West"),
                s.section("Main", "West", "Main")));
        if (last.equals("East")) {
            sections.add(s.section("East", "Main|Loop", "East"));
        }
        Transit transit = s.transit("Out", sections.toArray(new Section[0]));
        for (TransitSection ts : transit.getTransitSectionList()) {
            if (pauseIn.equals(ts.getSection().getUserName())) {
                ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.PAUSE, 0,
                        minutes, 0, "", ""));
            }
        }
        train = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line3", "Line2", frontMm);
        return s.run(s.trainInfo(transit, SimulationTestLayouts.Loco.DIESEL, 300, "Line3", last));
    }

    private Block front() {
        return SimulationTestUtil.truth(train).getFrontBlock();
    }

    private void waitForPause(ActiveTrain at, String in) {
        s.waitFor(() -> at.getStatus() == ActiveTrain.PAUSED && front() == s.block(in)
                && SimulationTestUtil.truth(train).getSpeedMmPerSecond() == 0.0, "paused, standing in " + in);
    }

    /**
     * Pause in West, a turnout Block of 250 mm: too short for the train, so it
     * is stopped at once as it enters, and its momentum carries it on into
     * Main, clear of West.
     */
    private ActiveTrain pauseAndRunOnIntoMain(String last) throws Exception {
        ActiveTrain at = run(400, "West", 5, last);
        waitForPause(at, "Main");
        assertEquals(Block.UNOCCUPIED, s.block("West").getState(), "West is clear");
        return at;
    }

    /** Wait for some minutes of the fast clock. */
    private void waitMinutes(int howMany) {
        int from = minutes.get();
        s.waitFor(() -> minutes.get() >= from + howMany, howMany + " fast minutes");
    }

    /**
     * A train that has run on out of the Section it pauses in goes on when its
     * pause is up. Before, leaving the Section ended the pause but not the
     * train's Paused status, and it stood for good.
     */
    @Test
    public void testGoesOnThoughItLeftTheSection() throws Exception {
        pauseAndRunOnIntoMain("East");

        s.waitFor(() -> front() == s.block("East"), "goes on through Main when the pause is up");
    }

    /**
     * The same, where the train has run on into the last Section of its trip:
     * its trip ends there when the pause is up.
     */
    @Test
    public void testRanOnIntoItsLastSection() throws Exception {
        ActiveTrain at = pauseAndRunOnIntoMain("Main");

        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "trip ended");
        s.waitForStop(at, train);
        assertEquals(s.block("Main"), front(), "stands in Main");
    }

    /**
     * A train its operator stops while it is paused stays stopped when the
     * pause is up, and goes on when it is resumed. Before, the end of the pause
     * set it going.
     */
    @Test
    public void testStoppedByItsOperatorWhilePaused() throws Exception {
        s.dispatcher().setStoppingSpeedName("Medium");
        ActiveTrain at = run(700, "Line4", 3, "Main");
        waitForPause(at, "Line4");
        stopResume(at);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "stopped");
        double stood = SimulationTestUtil.truth(train).getFrontPositionMm();
        waitMinutes(5);
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "still stopped");
        assertEquals(stood, SimulationTestUtil.truth(train).getFrontPositionMm(), 0.1, "has not moved");

        stopResume(at);
        assertNotEquals(ActiveTrain.STOPPED, at.getStatus(), "resumed");
        s.waitFor(() -> front() == s.block("West"), "goes on into West");
    }

    /**
     * A train given to its operator to run by hand, by Go to Manual Mode, while
     * it is paused stays so when the pause is up. Before, its status went back
     * to Running, and Resume Auto Running did nothing.
     */
    @Test
    public void testGivenToItsOperatorWhilePaused() throws Exception {
        s.dispatcher().setStoppingSpeedName("Medium");
        ActiveTrain at = run(700, "Line4", 3, "Main");
        waitForPause(at, "Line4");
        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().initiateWorking());
        s.waitFor(() -> at.getStatus() == ActiveTrain.WORKING, "given to its operator");
        waitMinutes(5);
        assertEquals(ActiveTrain.WORKING, at.getStatus(), "still its operator's");

        ThreadingUtil.runOnLayout(() -> at.getAutoActiveTrain().resumeAutomaticRunning());
        s.waitFor(() -> at.getStatus() == ActiveTrain.RUNNING && at.getMode() == ActiveTrain.AUTOMATIC,
                "running automatically again");
    }

    /** Push the train's Stop button in the Auto Trains window, which is its Resume button once stopped. */
    private void stopResume(ActiveTrain at) {
        ThreadingUtil.runOnGUI(() -> {
            String text = Bundle.getMessage(at.getStatus() == ActiveTrain.STOPPED ? "ResumeButton" : "StopButton");
            JButton b = button(s.dispatcher().getAutoTrainsFrame().getContentPane(), text);
            b.doClick();
        });
    }

    private static JButton button(Container in, String text) {
        for (Component c : in.getComponents()) {
            if (c instanceof JButton && text.equals(((JButton) c).getText()) && c.isVisible()) {
                return (JButton) c;
            }
            JButton b = c instanceof Container ? button((Container) c, text) : null;
            if (b != null) {
                return b;
            }
        }
        return null;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
        clock = InstanceManager.getDefault(Timebase.class);
        clock.setRate(60);
        clock.setRun(true);
        clock.addMinuteChangeListener(e -> minutes.incrementAndGet());
    }

    @AfterEach
    public void tearDown() {
        clock.setRun(false);
        // a Section may still be being released
        s.dispatcher().queueWaitForEmpty();
        s.dispose();
        JUnitUtil.tearDown();
    }
}
