package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.util.List;
import java.util.Set;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link LayoutCrossings}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class LayoutCrossingsTest {

    private LayoutEditor panel;

    @Test
    public void testLevelCrossing() {
        ThreadingUtil.runOnGUI(() -> {
            LevelXing x = new LevelXing("X1", panel);
            x.setLayoutBlockAC(layoutBlock("AC"));
            x.setLayoutBlockBD(layoutBlock("BD"));
            panel.addLayoutTrack(x, new LevelXingView(x, new Point2D.Double(100, 100), panel));
        });
        assertEquals(Set.of(block("BD")), LayoutCrossings.getBlocksCrossing(block("AC")));
        assertEquals(Set.of(block("AC")), LayoutCrossings.getBlocksCrossing(block("BD")));
        layoutBlock("Elsewhere");
        assertEquals(Set.of(), LayoutCrossings.getBlocksCrossing(block("Elsewhere")));
    }

    /** An OBlock on the same track as a Block is crossed by what crosses the Block. */
    @Test
    public void testHeldOnOrAcross() {
        ThreadingUtil.runOnGUI(() -> {
            LevelXing x = new LevelXing("X1", panel);
            x.setLayoutBlockAC(layoutBlock("AC"));
            x.setLayoutBlockBD(layoutBlock("BD"));
            panel.addLayoutTrack(x, new LevelXingView(x, new Point2D.Double(100, 100), panel));
        });
        block("AC").setSensor("IS1");
        block("BD").setSensor("IS2");
        OBlock ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "Over");
        assertNotNull(ob);
        ob.setSensor("IS1");
        assertEquals(Set.of(block("BD")), LayoutCrossings.getBlocksCrossing(ob));
        assertNull(LayoutCrossings.getHoldingOnOrAcross(ob, h -> true), "nothing held");

        TrainRecord train = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Goods");
        Block[] held = {block("BD")};
        InstanceManager.getDefault(BlockHolders.class).addSource(track -> track == held[0]
                ? List.of(new BlockHolders.Holding(train, BlockHolders.Kind.MANUAL_TRAIN, "Goods")) : List.of());
        BlockHolders.Holding across = LayoutCrossings.getHoldingOnOrAcross(ob, h -> true);
        assertNotNull(across);
        assertSame(train, across.getHolder());
        assertTrue(across.isFor(train));
        assertEquals("Goods in BD, which crosses it", across.getDescription());
        assertNull(LayoutCrossings.getHoldingOnOrAcross(ob, h -> !h.isFor(train)), "one that doesn't count");
        held[0] = ob;
        BlockHolders.Holding on = LayoutCrossings.getHoldingOnOrAcross(ob, h -> true);
        assertEquals("Goods", on == null ? null : on.getDescription());
    }

    @Test
    public void testLevelCrossingInOneBlockOrWithNone() {
        ThreadingUtil.runOnGUI(() -> {
            LevelXing one = new LevelXing("X1", panel);
            one.setLayoutBlockAC(layoutBlock("Both"));
            one.setLayoutBlockBD(layoutBlock("Both"));
            panel.addLayoutTrack(one, new LevelXingView(one, new Point2D.Double(100, 100), panel));
            LevelXing none = new LevelXing("X2", panel);
            none.setLayoutBlockAC(layoutBlock("Only"));
            panel.addLayoutTrack(none, new LevelXingView(none, new Point2D.Double(200, 100), panel));
        });
        assertEquals(Set.of(), LayoutCrossings.getBlocksCrossing(block("Both")), "its Block keeps trains apart");
        assertEquals(Set.of(), LayoutCrossings.getBlocksCrossing(block("Only")));
    }

    @Test
    public void testDoubleCrossover() {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        JUnitUtil.setBeanStateAndWait(t, Turnout.CLOSED);
        ThreadingUtil.runOnGUI(() -> {
            for (String name : new String[]{"A", "B", "C", "D"}) {
                layoutBlock(name);
            }
            LayoutDoubleXOver x = new LayoutDoubleXOver("XO1", panel);
            x.setTurnout("IT1");
            x.setLayoutBlockByName("A");
            x.setLayoutBlockBByName("B");
            x.setLayoutBlockCByName("C");
            x.setLayoutBlockDByName("D");
            panel.addLayoutTrack(x, new LayoutDoubleXOverView(x, new Point2D.Double(100, 100), 0.0, 1.0, 1.0, panel));
        });
        assertEquals(Set.of(), LayoutCrossings.getBlocksCrossing(block("A")), "straight through, nothing crosses");
        JUnitUtil.setBeanStateAndWait(t, Turnout.THROWN);
        assertEquals(Set.of(block("B"), block("D")), LayoutCrossings.getBlocksCrossing(block("A")));
        assertEquals(Set.of(block("B"), block("D")), LayoutCrossings.getBlocksCrossing(block("C")));
        assertEquals(Set.of(block("A"), block("C")), LayoutCrossings.getBlocksCrossing(block("D")));
    }

    private static LayoutBlock layoutBlock(String name) {
        LayoutBlockManager manager = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock lb = manager.getByUserName(name);
        if (lb == null) {
            lb = manager.createNewLayoutBlock("ILB" + name, name);
            lb.initializeLayoutBlock();
        }
        return lb;
    }

    private static Block block(String name) {
        return layoutBlock(name).getBlock();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initLayoutBlockManager();
        panel = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Crossings"));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(panel);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
