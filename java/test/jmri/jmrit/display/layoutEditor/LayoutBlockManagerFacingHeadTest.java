package jmri.jmrit.display.layoutEditor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.geom.Point2D;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.implementation.VirtualSignalHead;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Finding the signal head between two Blocks at a turnout with a leg that has
 * no track joined to it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class LayoutBlockManagerFacingHeadTest {

    private LayoutEditor panel;
    private LayoutBlockManager lbm;
    private LayoutBlock approach;
    private LayoutBlock yard;
    private LayoutRHTurnout turnout;

    /** Approach, in one Block, joins the throat of a turnout in Yard; only its B leg is drawn. */
    @Test
    public void testLegNotDrawn() {
        assertNull(lbm.getFacingSignalHead(approach.getBlock(), yard.getBlock()), "no heads there");
        assertNull(lbm.getFacingSignalHead(yard.getBlock(), approach.getBlock()), "nor the other way");

        SignalHead straight = head("IH1");
        SignalHead branch = head("IH2");
        SignalHead leaving = head("IH3");
        turnout.setSignalA1Name("IH1");
        turnout.setSignalA2Name("IH2");
        turnout.setSignalB1Name("IH3");
        assertNotNull(branch);
        assertSame(straight, lbm.getFacingSignalHead(approach.getBlock(), yard.getBlock()), "the way that is drawn");
        assertSame(leaving, lbm.getFacingSignalHead(yard.getBlock(), approach.getBlock()), "leaving along it");
    }

    private static SignalHead head(String name) {
        SignalHead h = new VirtualSignalHead(name);
        InstanceManager.getDefault(SignalHeadManager.class).register(h);
        return h;
    }

    private LayoutBlock block(String systemName, String userName) {
        LayoutBlock lb = lbm.createNewLayoutBlock(systemName, userName);
        assertNotNull(lb);
        lb.initializeLayoutBlock();
        lb.addLayoutEditor(panel);
        return lb;
    }

    private PositionablePoint point(String name, double x) {
        PositionablePoint p = new PositionablePoint(name, PositionablePoint.PointType.ANCHOR, panel);
        panel.addLayoutTrack(p, new PositionablePointView(p, new Point2D.Double(x, 100), panel));
        return p;
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSignalHeadManager();
        JUnitUtil.initLayoutBlockManager();
        lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        panel = new LayoutEditor("open leg");
        approach = block("ILB1", "Approach");
        yard = block("ILB2", "Yard");

        turnout = new LayoutRHTurnout("T1", panel);
        panel.addLayoutTrack(turnout, new LayoutRHTurnoutView(turnout, new Point2D.Double(200, 100), 0, 1, 1, panel));
        turnout.setTurnout("IT1");
        turnout.setLayoutBlock(yard);

        PositionablePoint west = point("A1", 50);
        TrackSegment in = new TrackSegment("S1", west, HitPointType.POS_POINT, turnout, HitPointType.TURNOUT_A, true, panel);
        panel.addLayoutTrack(in, new TrackSegmentView(in, panel));
        in.setLayoutBlock(approach);
        west.setTrackConnection(in);
        turnout.setConnectA(in, HitPointType.TRACK);

        PositionablePoint east = point("A2", 350);
        TrackSegment out = new TrackSegment("S2", turnout, HitPointType.TURNOUT_B, east, HitPointType.POS_POINT, true, panel);
        panel.addLayoutTrack(out, new TrackSegmentView(out, panel));
        out.setLayoutBlock(yard);
        east.setTrackConnection(out);
        turnout.setConnectB(out, HitPointType.TRACK);
        panel.getLEAuxTools().initializeBlockConnectivity();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(panel);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
