package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainRecordsFile;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JLabelOperator;
import org.netbeans.jemmy.operators.JRadioButtonOperator;
import org.netbeans.jemmy.operators.JTableOperator;
import org.netbeans.jemmy.operators.JTextFieldOperator;

/**
 * The Uncoupled... and Joined... buttons of the Train Positions window and the
 * Block dialog.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class UncoupleAndJoinTest {

    private TrainRecordManager manager;
    private Block a;
    private Block b;
    private TrainRecord train;

    /** Open Train Positions and select the train. */
    private JFrameOperator positions() {
        new TrainPositionsFrame.Action().actionPerformed(null);
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("TrainPositionsTitle"));
        selectTrain(f);
        return f;
    }

    private void selectTrain(JFrameOperator f) {
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == manager.getRecords().size(), "every train listed");
        table.selectCell(0, 0);
    }

    private static JDialogOperator press(JFrameOperator f, String button, String title) {
        new JButtonOperator(f, Bundle.getMessage(button)).pushNoBlock();
        return new JDialogOperator(Bundle.getMessage(title));
    }

    private static void ok(JDialogOperator d, String button) {
        new JButtonOperator(d, Bundle.getMessage(button)).push();
        d.waitClosed();
    }

    @Test
    public void testAllUncoupledThenJoined() {
        JFrameOperator f = positions();
        JDialogOperator d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JLabelOperator(d, Bundle.getMessage("UncoupleWarning")); // says what is lost if some stayed on
        assertFalse(new JTextFieldOperator(d, 0).isEnabled(), "no length asked for all of it");
        ok(d, "UncoupleOk");
        JUnitUtil.waitFor(() -> manager.getByName("Goods stock") != null, "the stock has a record");
        TrainRecord stock = Objects.requireNonNull(manager.getByName("Goods stock"));
        assertEquals("Goods", stock.getLeftStandingBy());
        assertEquals(1000.0, stock.getHoldingLength());
        assertNull(train.getHoldingLength(), "the loco alone");
        JTableOperator table = new JTableOperator(f);
        JUnitUtil.waitFor(() -> table.getRowCount() == 2, "both listed");
        assertEquals(Bundle.getMessage("TrainPositionsStanding", "Goods"), table.getValueAt(1, 2));

        selectTrain(f);
        ok(press(f, "ButtonJoined", "JoinTitle"), "JoinOk");
        JUnitUtil.waitFor(() -> manager.getRecords().equals(List.of(train)), "one train again");
        assertEquals(1000.0, train.getHoldingLength());
        JUnitUtil.dispose(f.getWindow());
    }

    @Test
    public void testSomeUncoupledHowMuchKnown() {
        JFrameOperator f = positions();
        JDialogOperator d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JRadioButtonOperator(d, Bundle.getMessage("UncoupleSome")).push();
        JTextFieldOperator length = new JTextFieldOperator(d, 0);
        JUnitUtil.waitFor(length::isEnabled, "a length can be given");
        length.setText("600");
        new JTextFieldOperator(d, 1).setText("Coal empties");
        ok(d, "UncoupleOk");
        JUnitUtil.waitFor(() -> manager.getByName("Coal empties") != null, "the stock has the name given");
        assertEquals(600.0, Objects.requireNonNull(manager.getByName("Coal empties")).getHoldingLength());
        assertEquals(400.0, train.getHoldingLength());
        JUnitUtil.dispose(f.getWindow());
    }

    /** Not sure how much: each part may be as long as the whole train was. */
    @Test
    public void testSomeUncoupledNotSureHowMuch() {
        JFrameOperator f = positions();
        JDialogOperator d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JRadioButtonOperator(d, Bundle.getMessage("UncoupleSome")).push();
        ok(d, "UncoupleOk");
        JUnitUtil.waitFor(() -> manager.getByName("Goods stock") != null, "the stock has a record");
        assertEquals(1000.0, Objects.requireNonNull(manager.getByName("Goods stock")).getHoldingLength());
        assertEquals(1000.0, train.getHoldingLength(), "stock may have stayed on the loco");
        JUnitUtil.dispose(f.getWindow());
    }

    @Test
    public void testRefusedOrCancelledChangesNothing() {
        JFrameOperator f = positions();
        ok(press(f, "ButtonUncoupled", "UncoupleTitle"), "ButtonCancel");

        JDialogOperator d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JTextFieldOperator(d, 1).setText("Goods");
        refused(d, Bundle.getMessage("UncoupleBadName", "Goods"));

        d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JRadioButtonOperator(d, Bundle.getMessage("UncoupleSome")).push();
        JTextFieldOperator length = new JTextFieldOperator(d, 0);
        JUnitUtil.waitFor(length::isEnabled, "a length can be given");
        length.setText("long");
        refused(d, Bundle.getMessage("UncoupleBadLength", "long"));

        // only the front is seen: with that left, nothing would follow the rest
        d = press(f, "ButtonUncoupled", "UncoupleTitle");
        new JRadioButtonOperator(d, Bundle.getMessage("UncoupleFront", b.getDisplayName())).push();
        refused(d, Bundle.getMessage("UncoupleNotSeen", "Goods"));

        JDialogOperator none = press(f, "ButtonJoined", "JoinTitle");
        new JLabelOperator(none, Bundle.getMessage("JoinNone"));
        new JButtonOperator(none, "OK").push();
        none.waitClosed();
        assertEquals(List.of(train), manager.getRecords());
        assertEquals(1000.0, train.getHoldingLength());
        JUnitUtil.dispose(f.getWindow());
    }

    /** Press Uncoupled, and answer the message that says why not. */
    private static void refused(JDialogOperator d, String why) {
        new JButtonOperator(d, Bundle.getMessage("UncoupleOk")).pushNoBlock();
        d.waitClosed();
        JDialogOperator message = new JDialogOperator(Bundle.getMessage("UncoupleTitle"));
        new JLabelOperator(message, why);
        new JButtonOperator(message, "OK").push();
        message.waitClosed();
    }

    @Test
    public void testFromTheBlockDialog() {
        ThreadingUtil.runOnGUI(() -> BlockDialog.open(b, true));
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("BlockDialogTitle", "B (IBB)"));
        JButtonOperator uncoupled = new JButtonOperator(f, Bundle.getMessage("ButtonUncoupled"));
        JUnitUtil.waitFor(uncoupled::isEnabled, "the train here can be uncoupled");
        ok(press(f, "ButtonUncoupled", "UncoupleTitle"), "UncoupleOk");
        JUnitUtil.waitFor(() -> manager.getByName("Goods stock") != null, "the stock has a record");
        ThreadingUtil.runOnGUI(train::unplace);
        JUnitUtil.waitFor(() -> !uncoupled.isEnabled(), "only the stock is here, with no train to uncouple");
        JUnitUtil.dispose(f.getWindow());
    }

    @Test
    public void testOnlyShownFromAPanelThatDoesNotControl() {
        ThreadingUtil.runOnGUI(() -> BlockDialog.open(b, true, false));
        JFrameOperator f = new JFrameOperator(Bundle.getMessage("BlockDialogTitle", "B (IBB)"));
        new JLabelOperator(f, "Goods");
        assertFalse(new JButtonOperator(f, Bundle.getMessage("ButtonUncoupled")).isEnabled());
        assertFalse(new JButtonOperator(f, Bundle.getMessage("ButtonJoined")).isEnabled());
        assertTrue(train.isPlaced());
        JUnitUtil.dispose(f.getWindow());
    }

    private static Block block(String name) {
        Block block = InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
        block.setUserName(name);
        return block;
    }

    @BeforeEach
    public void setUp(@TempDir File dir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initInternalTurnoutManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        a = block("A");
        b = block("B");
        a.addPath(new Path(b, 0, 0));
        b.addPath(new Path(a, 0, 0));
        train = manager.newRecord("Goods");
        ThreadingUtil.runOnLayout(() -> {
            train.setDetection(Detection.HEAD_ONLY);
            train.setLength(LengthSource.ENTERED, 1000.0);
            train.place(List.of(b, a), true);
        });
    }

    @AfterEach
    public void tearDown() {
        TrainRecordsFile.stop();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
