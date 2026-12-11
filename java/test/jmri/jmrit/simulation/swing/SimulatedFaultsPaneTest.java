package jmri.jmrit.simulation.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JSpinner;

import jmri.Block;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.swing.NamedBeanComboBox;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The pane that sets the simulated layout's faults: each kind is set, a
 * fault that can't be set then says why and sets nothing, and the faults set
 * are listed and cleared.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SimulatedFaultsPaneTest {

    private Block[] blocks;
    private Pane frame;

    /** The pane, keeping what it would tell the user rather than showing it. */
    private static final class Pane extends SimulatedFaultsPane {

        final List<String> told = new ArrayList<>();

        Pane() {
            super(new LengthUnits(true));
        }

        @Override
        void tell(String message) {
            told.add(message);
        }
    }

    private static Component named(Container c, String name) {
        Component found = find(c, name);
        if (found == null) {
            throw new IllegalArgumentException("no component " + name);
        }
        return found;
    }

    private static Component find(Container c, String name) {
        for (Component child : c.getComponents()) {
            if (name.equals(child.getName())) {
                return child;
            }
            if (child instanceof Container) {
                Component found = find((Container) child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void select(String name, Block block) {
        ThreadingUtil.runOnGUI(() -> ((NamedBeanComboBox<Block>) named(frame, name)).setSelectedItem(block));
    }

    private void set(String name, double value) {
        ThreadingUtil.runOnGUI(() -> ((JSpinner) named(frame, name)).setValue(value));
    }

    private List<String> listed() {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            JList<?> list = (JList<?>) named(frame, "FaultsSet");
            List<String> l = new ArrayList<>();
            for (int i = 0; i < list.getModel().getSize(); i++) {
                l.add(String.valueOf(list.getModel().getElementAt(i)));
            }
            return l;
        });
    }

    @Test
    public void testRealLengthSetAndListed() {
        select("FaultsRealLengthBlock", blocks[1]);
        set("FaultsRealLength", 800.0);
        ThreadingUtil.runOnGUI(frame::setRealLength);
        assertEquals(List.of("Real length of \"Middle\": 800 mm"), listed());
        assertTrue(frame.told.isEmpty(), frame.told.toString());
    }

    @Test
    public void testFaultThatCantBeSetNowSaysWhy() {
        VirtualTrain t = SimulationTestUtil.train("Mail", 3, 100.0, 200.0);
        SimulationTestUtil.place(t, blocks[1], blocks[0], 500.0);
        select("FaultsSwapA", blocks[0]);
        select("FaultsSwapB", blocks[2]);
        ThreadingUtil.runOnGUI(frame::swapSensors);
        assertEquals(List.of("This fault can only be set before any train is placed."), frame.told);
        assertTrue(listed().isEmpty(), "nothing set");
    }

    @Test
    public void testDropOutStretchMustRunForwards() {
        select("FaultsDropOutBlock", blocks[1]);
        set("FaultsDropOutStart", 200.0);
        set("FaultsDropOutEnd", 100.0);
        ThreadingUtil.runOnGUI(frame::addDropOut);
        assertEquals(List.of("The end of the stretch must be further along than its start."), frame.told);
        assertTrue(listed().isEmpty(), "nothing set");

        set("FaultsDropOutEnd", 300.0);
        ThreadingUtil.runOnGUI(frame::addDropOut);
        assertEquals(List.of("Drop-out in \"Middle\" from 200 to 300 mm from West"), listed(),
                "measured from the first neighbour offered");
    }

    @Test
    public void testNeighboursOffered() {
        select("FaultsStallBlock", blocks[1]);
        JComboBox<?> from = (JComboBox<?>) named(frame, "FaultsStallFrom");
        List<String> offered = ThreadingUtil.runOnGUIwithReturn(() -> {
            List<String> l = new ArrayList<>();
            for (int i = 0; i < from.getItemCount(); i++) {
                l.add(String.valueOf(from.getItemAt(i)));
            }
            return l;
        });
        assertEquals(List.of("West", "East", "The end of the track"), offered);
    }

    @Test
    public void testTrainStalledAndAllCleared() {
        VirtualTrain t = SimulationTestUtil.train("Mail", 3, 100.0, 200.0);
        SimulationTestUtil.place(t, blocks[1], blocks[0], 500.0);
        ThreadingUtil.runOnGUI(frame::refresh); // the train placed now is offered
        ThreadingUtil.runOnGUI(frame::stallTrain);
        assertTrue(frame.told.isEmpty(), frame.told.toString());
        assertEquals(List.of("Train \"Mail\" stalled"), listed());

        ThreadingUtil.runOnGUI(frame::clearAll);
        assertTrue(listed().isEmpty(), "all cleared");
    }

    @Test
    public void testPhantomNeedsATrain() {
        select("FaultsPhantomBlock", blocks[2]);
        ThreadingUtil.runOnGUI(frame::setPhantom);
        assertEquals(List.of("A train must be placed before a Block can show a train that isn't there."), frame.told);
    }

    @Test
    public void testMenuItemMakesThePane() {
        jmri.util.swing.JmriPanel p = ThreadingUtil.runOnGUIwithReturn(() -> new jmri.util.swing.JmriNamedPaneAction(
                "Simulated Layout Faults", "jmri.jmrit.simulation.swing.SimulatedFaultsPane").makePanel());
        assertTrue(p instanceof SimulatedFaultsPane, "the Tools menu's item, which names the pane, makes it");
        assertEquals("Simulated Layout Faults", p.getTitle());
        assertEquals("package.jmri.jmrit.simulation.swing.SimulatedFaultsPane", p.getHelpTarget());
        ThreadingUtil.runOnGUI(p::dispose);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        SimulationTestUtil.setUpSimulatedProfile();
        blocks = SimulationTestUtil.line(1000.0, "West", "Middle", "East");
        frame = ThreadingUtil.runOnGUIwithReturn(() -> {
            Pane f = new Pane();
            f.initComponents();
            return f;
        });
    }

    @AfterEach
    public void tearDown() {
        if (frame != null) {
            ThreadingUtil.runOnGUI(frame::dispose);
            frame = null;
        }
        SimulationTestUtil.layout().getFaults().clearAll();
        SimulationTestUtil.removeTrains();
        blocks = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
