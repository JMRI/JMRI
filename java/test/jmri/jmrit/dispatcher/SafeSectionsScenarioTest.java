package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Scenarios for safe Sections and Allocate to Safe Sections: "Sections in a
 * Transit where Trains in opposing directions can pass without blocking the
 * other Train, are marked as Safe ... Active Trains can then be allocated To
 * Safe Sections" (Dispatcher glossary), "Choose this option if you have
 * different trains going through a single Block in both directions"
 * (Activate New Train help).
 * <p>
 * Two automatic trains run opposite ways round
 * {@link SimulationTestLayouts#loopWithPassingLoop()} and must pass at the
 * station: Goods from Line4 by the main road to Line1, Local from Line2 by
 * the loop road to Line3. The main road is safe in Goods' Transit, the loop
 * road in Local's.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class SafeSectionsScenarioTest {

    private DispatcherScenario s;

    private static void markSafe(Transit t, Section safe) {
        for (TransitSection ts : t.getTransitSectionList()) {
            if (ts.getSection() == safe) {
                ts.setSafe(true);
            }
        }
    }

    @Test
    public void testOpposingTrainsPassAtTheStation() throws IOException, NamedBean.BadNameException {
        Section line12 = s.section("Line1-2", null, "Line1", "Line2");
        Section line34 = s.section("Line3-4", null, "Line3", "Line4");
        Section west = s.section("West", "Line4", "West");
        Section main = s.section("Main", "West", "Main");
        Section loop = s.section("Loop", "West", "Loop");
        Section east = s.section("East", "Main|Loop", "East");
        int f = Section.FORWARD;
        int r = Section.REVERSE;
        Transit goodsWay = s.transit("Goods way", new int[]{f, f, f, f, f}, line34, west, main, east, line12);
        Transit localWay = s.transit("Local way", new int[]{r, r, r, r, r}, line12, east, loop, west, line34);
        markSafe(goodsWay, main);
        markSafe(localWay, loop);

        VirtualTrain goods = s.place("Goods", SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line3", 500);
        VirtualTrain local = s.place("Local", SimulationTestLayouts.Loco.TANK, 200, "Line2", "Line3", 400);
        TrainInfo gi = s.trainInfo(goodsWay, SimulationTestLayouts.Loco.DIESEL, 300, "Line4", "Line1");
        gi.setAllocationMethod(ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS);
        TrainInfo li = s.trainInfo(localWay, SimulationTestLayouts.Loco.TANK, 200, "Line2", "Line3");
        li.setAllocationMethod(ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS);
        ActiveTrain g = s.run(gi);
        ActiveTrain l = s.run(li);

        s.waitFor(() -> g.getStatus() == ActiveTrain.DONE && l.getStatus() == ActiveTrain.DONE, "both trains done");
        s.waitForStop(g, goods);
        s.waitForStop(l, local);
        List<String> events = s.events();
        assertFalse(SimulationTestUtil.truth(goods).isCrashed() || SimulationTestUtil.truth(local).isCrashed(),
                "no collision: " + events);
        assertTrue(events.stream().anyMatch(e -> e.startsWith("Main occupied") && e.contains("[Goods in Main")),
                "Goods by the main road: " + events);
        assertTrue(events.stream().anyMatch(e -> e.startsWith("Loop occupied") && e.contains("Local in Loop")),
                "Local by the loop road: " + events);
        // each stops in its destination Section; Goods, with room, runs on into Line2, past its destination Block
        assertTrue(line12.getBlockList().contains(SimulationTestUtil.truth(goods).getFrontBlock()), "Goods home");
        assertEquals(s.block("Line3"), SimulationTestUtil.truth(local).getFrontBlock(), "Local home");
        // Block tracking can't tell which train entered when both trains are next to a Block
        JUnitAppender.suppressWarnMessageStartsWith("count of 2 ACTIVE neighbors");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, SimulationTestLayouts::loopWithPassingLoop);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        JUnitUtil.tearDown();
    }
}
