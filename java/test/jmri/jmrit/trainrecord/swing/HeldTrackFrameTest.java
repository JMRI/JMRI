package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.util.JUnitUtil;
import jmri.util.JmriJFrame;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JTableOperator;

/**
 * The Held Track window lists each Block whose track is held, and by what.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class HeldTrackFrameTest {

    private Block held = null;
    private String by = "";

    private final BlockHolders.Source source = track -> track == held
            ? List.of(new BlockHolders.Holding(this, BlockHolders.Kind.MOVING_TRAIN, by),
                    new BlockHolders.Holding("again", BlockHolders.Kind.MOVING_TRAIN, by),
                    new BlockHolders.Holding("other", BlockHolders.Kind.MOVING_TRAIN, "a Warrant"))
            : List.of();

    @Test
    public void testListsHeldBlocksAsTheyChange() {
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        Block yard = bm.provideBlock("IB1");
        yard.setUserName("Yard Road 2");
        Block points = bm.provideBlock("IB2");
        points.setUserName("Yard Points");
        InstanceManager.getDefault(BlockHolders.class).addSource(source);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(HeldTrackFrame::held).isEmpty(), "nothing held");

        new HeldTrackFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("HeldTrackTitle"));
        JTableOperator table = new JTableOperator(f);
        assertEquals(0, table.getRowCount(), "none listed");

        ThreadingUtil.runOnLayout(() -> {
            by = "manual train \"47012\"";
            held = points;
        });
        JUnitUtil.waitFor(() -> table.getRowCount() == 1, "the held Block is listed within the refresh time");
        assertEquals("Yard Points", table.getValueAt(0, 0));
        assertEquals("manual train \"47012\"; a Warrant", table.getValueAt(0, 1), "each holder once");

        table.selectCell(0, 0);
        new JButtonOperator(f, Bundle.getMessage("HeldTrackOpenBlock")).doClick();
        JUnitUtil.waitFor(() -> !JmriJFrame.getFrameList(BlockDialog.class).isEmpty(), "its Block dialog opens");
        assertTrue(JmriJFrame.getFrameList(BlockDialog.class).get(0).getBlock() == points, "for that Block");

        ThreadingUtil.runOnLayout(() -> held = null);
        JUnitUtil.waitFor(() -> table.getRowCount() == 0, "let go, it is no longer listed");
        for (BlockDialog d : JmriJFrame.getFrameList(BlockDialog.class)) {
            JUnitUtil.dispose(d);
        }
        JUnitUtil.dispose(f.getWindow());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
    }

    @AfterEach
    public void tearDown() {
        InstanceManager.getDefault(BlockHolders.class).removeSource(source);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
