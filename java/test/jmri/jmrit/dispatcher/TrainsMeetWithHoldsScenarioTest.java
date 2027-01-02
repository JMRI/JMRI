package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;

import jmri.Block;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Section;
import jmri.Transit;
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.simulation.SimulatedLoco;
import jmri.jmrit.simulation.SimulationLayoutBuilder;
import jmri.jmrit.simulation.SimulationTestLayout;
import jmri.jmrit.simulation.SimulationTestLayouts;
import jmri.jmrit.simulation.SimulationTestUtil;
import jmri.jmrit.simulation.VirtualTrain;
import jmri.jmrit.trainrecord.TrainHolds;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Two of Dispatcher's trains meet at a single line, each standing in a road at
 * its own end of it, with Hold Blocks a Train May Still Be In on. Neither may
 * hold the single line ahead of it while it stands, or neither could ever go.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
@Timeout(180)
public class TrainsMeetWithHoldsScenarioTest {

    private DispatcherScenario s;

    /**
     * <pre>
     *   |- WestA1 - WestB1 --                               -- EastB1 - EastA1 -|
     *                        West ------ Single ------ East
     *   |- WestA2 - WestB2 --                               -- EastB2 - EastA2 -|
     * </pre>
     */
    private static SimulationTestLayout singleLine() {
        SimulationLayoutBuilder b = new SimulationLayoutBuilder("Single line");
        for (String end : new String[]{"West", "East"}) {
            b.block(end, 250);
            for (String road : new String[]{"A1", "B1", "A2", "B2"}) {
                // the roads by the single line are little longer than the trains, which stop near their ends
                b.block(end + road, road.startsWith("B") ? 380 : 900);
            }
        }
        b.block("Single", 900);
        LayoutTurnout west = b.turnout("West", "West", true, 500, 300, 180);
        LayoutTurnout east = b.turnout("East", "East", true, 900, 300, 0);
        b.track(west, HitPointType.TURNOUT_A, east, HitPointType.TURNOUT_A, "Single");
        road(b, west, HitPointType.TURNOUT_B, "West", "1", 300, 100, 300);
        road(b, west, HitPointType.TURNOUT_C, "West", "2", 300, 100, 200);
        road(b, east, HitPointType.TURNOUT_B, "East", "1", 1100, 1300, 300);
        road(b, east, HitPointType.TURNOUT_C, "East", "2", 1100, 1300, 400);
        return b.build();
    }

    private static void road(SimulationLayoutBuilder b, LayoutTurnout from, HitPointType leg, String end, String road,
            double middle, double far, double y) {
        PositionablePoint p = b.anchor(middle, y);
        b.track(from, leg, p, HitPointType.POS_POINT, end + "B" + road);
        b.track(p, HitPointType.POS_POINT, b.endBumper(far, y), HitPointType.POS_POINT, end + "A" + road);
    }

    @Test
    public void testBothFinish() throws IOException, NamedBean.BadNameException {
        InstanceManager.getDefault(TrainHolds.class).setEnabled(true);
        Section westA1 = s.section("WestA1", "None", "WestA1");
        Section westB1 = s.section("WestB1", "WestA1", "WestB1");
        Section westA2 = s.section("WestA2", "None", "WestA2");
        Section westB2 = s.section("WestB2", "WestA2", "WestB2");
        Section single = s.section("Single line", null, "West", "Single", "East");
        Section eastB1 = s.section("EastB1", "East", "EastB1");
        Section eastA1 = s.section("EastA1", "EastB1", "EastA1");
        Section eastB2 = s.section("EastB2", "East", "EastB2");
        Section eastA2 = s.section("EastA2", "EastB2", "EastA2");
        int f = Section.FORWARD;
        int r = Section.REVERSE;
        Transit eastbound = s.transit("Eastbound", new int[]{f, f, f, f, f}, westA1, westB1, single, eastB1, eastA1);
        Transit westbound = s.transit("Westbound", new int[]{r, r, r, r, r}, eastA2, eastB2, single, westB2, westA2);
        VirtualTrain goods = place("Goods", SimulationTestLayouts.Loco.DIESEL, "WestA1");
        VirtualTrain local = place("Local", SimulationTestLayouts.Loco.TANK, "EastA2");
        // shown occupied until both have come to its ends, so that neither is given it
        SimulationTestUtil.layout().getFaults().phantom(s.block("Single"));
        s.waitFor(() -> s.block("Single").getState() == Block.OCCUPIED, "the single line shown occupied");

        ActiveTrain g = s.run(info(eastbound, SimulationTestLayouts.Loco.DIESEL, "WestA1", "EastA1"));
        ActiveTrain l = s.run(info(westbound, SimulationTestLayouts.Loco.TANK, "EastA2", "WestA2"));
        s.waitFor(() -> stands(goods, "WestB1") && stands(local, "EastB2"), "each standing at its end");
        JUnitUtil.waitFor(2 * TrainHolds.UPDATE_MS);
        SimulationTestUtil.layout().getFaults().clearPhantom(s.block("Single"));

        s.waitFor(() -> g.getStatus() == ActiveTrain.DONE && l.getStatus() == ActiveTrain.DONE, "both trains done");
        assertFalse(SimulationTestUtil.truth(goods).isCrashed() || SimulationTestUtil.truth(local).isCrashed(),
                "no collision: " + s.events());
        assertEquals(s.block("EastA1"), SimulationTestUtil.truth(goods).getFrontBlock(), "Goods there");
        assertEquals(s.block("WestA2"), SimulationTestUtil.truth(local).getFrontBlock(), "Local there");
        JUnitAppender.suppressWarnMessageStartsWith("count of 2 ACTIVE neighbors");
    }

    private static boolean stands(VirtualTrain t, String block) {
        return SimulationTestUtil.truth(t).getFrontBlock().getUserName().equals(block)
                && SimulationTestUtil.truth(t).getSpeedMmPerSecond() == 0;
    }

    private TrainInfo info(Transit way, SimulationTestLayouts.Loco loco, String from, String to) {
        return s.trainInfo(way, loco, 300, from, to);
    }

    /** A train that runs a little slower than its speed profile says. */
    private VirtualTrain place(String name, SimulationTestLayouts.Loco loco, String block) throws IOException {
        VirtualTrain t = VirtualTrain.builder(name)
                .loco(SimulatedLoco.builder(SimulationTestLayouts.rosterEntry(loco)).length(200).build())
                .length(300).speedFactorPercent(95).build();
        SimulationTestUtil.place(t, s.block(block), null, 400);
        JUnitUtil.waitFor(() -> s.block(block).getState() == Block.OCCUPIED, name + " shown in " + block);
        return t;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        s = new DispatcherScenario(folder, TrainsMeetWithHoldsScenarioTest::singleLine);
    }

    @AfterEach
    public void tearDown() {
        s.dispose();
        InstanceManager.getDefault(TrainHolds.class).dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
