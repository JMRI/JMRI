package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.swing.JButton;

import jmri.Block;
import jmri.DccThrottle;
import jmri.Section;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.SimulationTruth;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A train its operator stops in the Auto Trains window on its way to where it
 * is to stop stays stopped, and once resumed goes on to that place and ends its
 * trip there. Run on the simulated loop, from Line1 through Line2 to the
 * Section of Line3 and Line4, 900 and 700 mm long, where its trip ends. Places
 * are millimetres from the start of Line3.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(120)
public class StoppedByOperatorScenarioTest {

    private static final SimulationTestLayouts.Loco DIESEL = SimulationTestLayouts.Loco.DIESEL;

    /**
     * How the train stops, where its front then is, and how much sooner it may
     * be: going on from a stand, a stop by speed profile doesn't allow for the
     * time its decoder takes to set off.
     */
    enum Way {
        BLOCK_EMPTIES("as Line3 empties", 1200 + 70, 0), // its decoder takes it on
        DISTANCE("by distance, 1400 mm", 1400, 0),
        DISTANCE_RECKONING("the same, with Reckon Position in Block", 1400, 0),
        SPEED_PROFILE("by its speed profile, in 90% of the Section", 1440, 110);

        private final String text;
        private final double place;
        private final double sooner;

        Way(String text, double place, double sooner) {
            this.text = text;
            this.place = place;
            this.sooner = sooner;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private DispatcherScenario s;
    private VirtualTrain goods;
    private ActiveTrain at;
    /** Each status the train is given, in turn. */
    private final List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());

    /** @return how far the train's front is from the start of Line3, mm; below 0 before it */
    private double front() {
        SimulationTruth.TrainTruth t = SimulationTestUtil.truth(goods);
        double start = -1600;
        for (String name : new String[]{"Line1", "Line2", "Line3", "Line4"}) {
            if (t.getFrontBlock() == s.block(name)) {
                return start + t.getFrontPositionMm();
            }
            start += s.block(name).getLengthMm();
        }
        return start;
    }

    private float setting() {
        DccThrottle throttle = at.getAutoActiveTrain().getThrottle();
        return throttle == null ? 0.0f : throttle.getSpeedSetting();
    }

    private void waitForStanding(String where) {
        s.waitFor(() -> setting() <= 0.0f && SimulationTestUtil.truth(goods).getSpeedMmPerSecond() == 0.0,
                "standing " + where);
    }

    /** Push one of the train's buttons in the Auto Trains window. */
    private void push(String key) {
        String text = Bundle.getMessage(key);
        ThreadingUtil.runOnGUI(() -> {
            JButton b = button(s.dispatcher().getAutoTrainsFrame().getContentPane(), text);
            assertNotNull(b, "a " + text + " button in the Auto Trains window");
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

    private void run(Way way) throws Exception {
        run(way, 300, null);
    }

    private void run(Way way, int length, Integer cv4) throws Exception {
        Section end = s.section("Line3-4", null, "Line3", "Line4");
        jmri.Transit transit = s.transit("Out", s.section("Line1", "East", "Line1"),
                s.section("Line2", "Line1", "Line2"), end);
        s.dispatcher().setStopResponseTime(0); // a simulated loco responds at once
        s.dispatcher().setStoppingSpeedName("Slow"); // 31%, to be quicker about it
        if (cv4 == null) {
            goods = s.place("Goods", DIESEL, length, "Line1", "East", 800);
        } else {
            goods = VirtualTrain.builder("Goods").loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(DIESEL))
                    .length(length).momentum(0, cv4).build()).length(length).build();
            SimulationTestUtil.place(goods, s.block("Line1"), s.block("East"), 800);
            s.waitFor(() -> s.block("Line1").getState() == Block.OCCUPIED, "Goods shown in Line1");
        }
        TrainInfo info = s.trainInfo(transit, DIESEL, length, "Line1", "Line4");
        info.setMaxSpeed(0.5f);
        info.setMinReliableOperatingSpeed(0.1f);
        info.setUseSpeedProfile(way != Way.BLOCK_EMPTIES);
        info.setStopBySpeedProfile(way == Way.SPEED_PROFILE);
        info.setStopBySpeedProfileAdjust(0.9f);
        info.setReckonInBlock(way == Way.DISTANCE_RECKONING);
        if (way == Way.DISTANCE || way == Way.DISTANCE_RECKONING) {
            info.setStopByDistanceMm(1400);
            info.setStopByDistanceRef(TrainInfo.StopReference.HEAD);
        }
        at = s.run(info);
        at.addPropertyChangeListener(e -> {
            if ("status".equals(e.getPropertyName())) {
                statuses.add((Integer) e.getNewValue());
            }
        });
        s.waitFor(() -> at.getAutoActiveTrain() != null && at.getAutoActiveTrain().getThrottle() != null, "throttle");
    }

    /**
     * Stopped 200 mm into its last Section, the train runs on by its decoder's
     * momentum until its rear leaves Line2. That neither ends its trip, nor sets
     * it going again. Resumed, it goes on to where it was to stop, and its trip
     * ends there, once.
     */
    @ParameterizedTest(name = "stopping {0}")
    @EnumSource(Way.class)
    public void testResumedInItsLastSection(Way way) throws Exception {
        run(way);
        s.waitFor(() -> front() >= 200, "200 mm into its last Section");
        push("StopButton");
        waitForStanding("after Stop");
        JUnitUtil.waitFor(1000); // for anything that would end its trip or set it going
        double stood = front();
        assertEquals(ActiveTrain.STOPPED, at.getStatus(), "stays stopped");
        assertEquals(0.0f, setting(), "is told to stand");
        assertTrue(stood < way.place - 300, "stands well short of its place, at " + stood);

        push("ResumeButton");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE, "its trip ends");
        waitForStanding("at the end of its trip");
        assertStandsAtItsPlace(way);
        // its status is set before its listeners are told
        s.waitFor(() -> statuses.contains(ActiveTrain.DONE), "told that its trip has ended");
        assertEquals(1, Collections.frequency(statuses, ActiveTrain.DONE), "its trip ends once: " + statuses);
    }

    /**
     * Taken over with To Manual on its way to its stop and given back with To
     * Auto, the train goes on to its stop in the same way. It was sent off at
     * the speed it had, with nothing to stop it.
     */
    @Test
    public void testToManualAndBack() throws Exception {
        run(Way.DISTANCE);
        s.waitFor(() -> front() >= 950, "in its last Block"); // no Block ahead for the stop to be planned again at
        push("ToManualButton");
        waitForStanding("after To Manual");
        push("ToAutoButton");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() >= 1600, "its trip ends");
        waitForStanding("at the end of its trip");
        assertStandsAtItsPlace(Way.DISTANCE);
    }

    /**
     * Resumed when nothing says how far it ran on after Stop, as here with its
     * record taken off the track, the train ends its trip short of its place,
     * and doesn't run past it. Reckoned from the speeds it was told, it stood
     * where Stop was pressed.
     */
    @Test
    public void testResumedWhereItStandsNotKnown() throws Exception {
        run(Way.DISTANCE_RECKONING, 100, 12); // slow to stop
        s.waitFor(() -> front() >= 920, "all in its last Block"); // nothing more to be seen of it
        double pressed = front();
        push("StopButton");
        waitForStanding("after Stop");
        double stood = front();
        assertTrue(stood > pressed + 100, "runs on after Stop, from " + pressed + " to " + stood);
        jmri.TrainRecord record = at.getTrainRecord();
        assertNotNull(record, "has a record");
        ThreadingUtil.runOnLayout(record::unplace);

        push("ResumeButton");
        s.waitFor(() -> at.getStatus() == ActiveTrain.DONE || front() >= 1550, "its trip ends");
        waitForStanding("at the end of its trip");
        double stands = front();
        assertTrue(stands <= Math.max(stood + 10, Way.DISTANCE_RECKONING.place), "not past its place: " + stands + ", stood at " + stood);
        assertEquals(ActiveTrain.DONE, at.getStatus(), "its trip ends");
    }

    private void assertStandsAtItsPlace(Way way) {
        double stands = front();
        assertTrue(stands <= way.place + 40, "not past its place, " + way.place + ": " + stands);
        assertTrue(stands >= way.place - way.sooner - 60, "goes on to its place, " + way.place + ": " + stands);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws Exception {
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
