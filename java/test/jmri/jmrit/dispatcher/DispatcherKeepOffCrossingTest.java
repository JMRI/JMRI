package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.geom.Point2D;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.jmrit.display.layoutEditor.HitPointType;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LevelXing;
import jmri.jmrit.display.layoutEditor.LevelXingView;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.display.layoutEditor.PositionablePointView;
import jmri.jmrit.display.layoutEditor.TrackSegment;
import jmri.jmrit.display.layoutEditor.TrackSegmentView;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Dispatcher's "Keep Off Entry/Exit Routes" at a level crossing with a Block
 * for each of its routes: a route through the crossing's other Block keeps
 * Dispatcher off the Section, as it would with the crossing in one Block.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherKeepOffCrossingTest {

    private LayoutEditor le;
    private DispatcherFrame d;
    private int count;

    private Block block(String name) {
        LayoutBlock lb = Objects.requireNonNull(
                InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock(null, name),
                "Layout Block " + name + " created");
        lb.initializeLayoutBlock();
        return lb.getBlock();
    }

    private LayoutBlock lb(Block b) {
        return InstanceManager.getDefault(LayoutBlockManager.class).getLayoutBlock(b);
    }

    private Point2D at() {
        count++;
        return new Point2D.Double(20.0 * count, 20.0 * count);
    }

    private PositionablePoint end() {
        return ThreadingUtil.runOnGUIwithReturn(() -> {
            PositionablePoint p = new PositionablePoint("P" + (++count), PositionablePoint.PointType.END_BUMPER, le);
            le.addLayoutTrack(p, new PositionablePointView(p, at(), le));
            return p;
        });
    }

    /** Track from an end of line to one of the crossing's four ends. */
    private void track(LevelXing x, HitPointType xEnd, Block b) {
        PositionablePoint p = end();
        TrackSegment s = ThreadingUtil.runOnGUIwithReturn(() -> {
            TrackSegment t = new TrackSegment("T" + (++count), p, HitPointType.POS_POINT, x, xEnd,
                    true, le);
            t.setLayoutBlockByName(b.getUserName());
            le.addLayoutTrack(t, new TrackSegmentView(t, le));
            p.setConnect1(t);
            return t;
        });
        try {
            ThreadingUtil.runOnGUIWithJmriException(() -> x.setConnection(xEnd, s, HitPointType.TRACK));
        } catch (jmri.JmriException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void testRouteThroughTheCrossingsOtherBlockKeepsDispatcherOff() {
        // two lines crossing: F - X(AC: H) - G and J - X(BD: I) - K
        Block f = block("F");
        Block g = block("G");
        Block h = block("H");
        Block i = block("I");
        Block j = block("J");
        Block k = block("K");
        LevelXing x = ThreadingUtil.runOnGUIwithReturn(() -> {
            LevelXing c = new LevelXing("X1", le);
            c.setLayoutBlockAC(lb(h));
            c.setLayoutBlockBD(lb(i));
            le.addLayoutTrack(c, new LevelXingView(c, at(), le));
            return c;
        });
        track(x, HitPointType.LEVEL_XING_A, f);
        track(x, HitPointType.LEVEL_XING_C, g);
        track(x, HitPointType.LEVEL_XING_B, j);
        track(x, HitPointType.LEVEL_XING_D, k);

        // Dispatcher's Section takes the AC route: its Block H
        Section section = InstanceManager.getDefault(SectionManager.class).createNewSection("Over the crossing");
        section.addBlock(h);

        // an Entry/Exit route holds the BD route's Block I
        BlockHolders.Source nx = track -> track == i
                ? List.of(new BlockHolders.Holding("R1", BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R1"))
                : List.of();
        InstanceManager.getDefault(BlockHolders.class).addSource(nx);
        try {
            assertNull(d.getOtherHolding(section), "off by default");
            d.setKeepOffEntryExitRoutes(true);
            BlockHolders.Holding held = d.getOtherHolding(section);
            assertNotNull(held, "the route holds the crossing's other Block");
            assertEquals("Entry/Exit route R1", held.getDescription());
        } finally {
            d.setKeepOffEntryExitRoutes(false);
            InstanceManager.getDefault(BlockHolders.class).removeSource(nx);
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        JUnitUtil.initLayoutBlockManager();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        le = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Keep Off Crossing Test"));
        d = InstanceManager.getDefault(DispatcherFrame.class);
    }

    @AfterEach
    public void tearDown() {
        if (d != null) {
            JUnitUtil.dispose(d);
        }
        if (le != null) {
            JUnitUtil.dispose(le);
        }
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
