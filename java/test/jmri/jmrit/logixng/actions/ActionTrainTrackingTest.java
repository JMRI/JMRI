package jmri.jmrit.logixng.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.*;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.implementation.DefaultConditionalNGScaffold;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Test ActionTrainTracking.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ActionTrainTrackingTest extends AbstractDigitalActionTestBase {

    private LogixNG logixNG;
    private ConditionalNG conditionalNG;
    private ActionTrainTracking action;
    private Block block1;

    @Override
    public ConditionalNG getConditionalNG() {
        return conditionalNG;
    }

    @Override
    public LogixNG getLogixNG() {
        return logixNG;
    }

    @Override
    public MaleSocket getConnectableChild() {
        return null;
    }

    @Override
    public String getExpectedPrintedTree() {
        return String.format("Train tracking: the train \"60009 Mail\" is in Block \"Yard Road 2\" ::: Use default%n");
    }

    @Override
    public String getExpectedPrintedTreeFromRoot() {
        return String.format(
                "LogixNG: A logixNG%n" +
                "   ConditionalNG: A conditionalNG%n" +
                "      ! A%n" +
                "         Train tracking: the train \"60009 Mail\" is in Block \"Yard Road 2\" ::: Use default%n");
    }

    @Override
    public NamedBean createNewBean(String systemName) {
        return new ActionTrainTracking(systemName, null);
    }

    @Override
    public boolean addNewSocket() {
        return false;
    }

    @Test
    public void testGetChild() {
        assertEquals(0, action.getChildCount());
        assertThrows(UnsupportedOperationException.class, () -> action.getChild(0));
    }

    @Test
    public void testCategory() {
        assertSame(LogixNG_Category.ITEM, _base.getCategory());
    }

    @Test
    public void testDescription() {
        assertEquals("Train tracking", action.getShortDescription());
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.BlockIsEmpty);
        assertEquals("Train tracking: Block \"Yard Road 2\": no train is here", action.getLongDescription());
    }

    @Test
    public void testTrainNameStoredAsTrainName() throws Exception {
        action.getSelectTrainName().setValue("60009 Mail");
        org.jdom2.Element stored =
                new jmri.jmrit.logixng.actions.configurexml.ActionTrainTrackingXml().store(action);
        assertTrue(stored.getChild("trainName") != null, "the train's name is in a trainName element");
        assertTrue(stored.getChild("trainNameData") == null);
    }

    @Test
    public void testAction() throws JmriException {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = java.util.Objects.requireNonNull(manager.getByName("60009 Mail"));
        ThreadingUtil.runOnLayout(r::unplace);
        action.execute();
        assertEquals(List.of(block1), r.getBlocks(), "the train is here");

        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.Confirm);
        action.execute();
        assertEquals(TrainRecord.Confidence.CONFIRMED, r.getConfidence(), "confirmed");

        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.DetectorNotTrusted);
        action.execute();
        assertTrue(manager.isUntrusted(block1));
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.DetectorTrusted);
        action.execute();
        assertFalse(manager.isUntrusted(block1));

        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.BlockIsEmpty);
        action.execute();
        assertFalse(r.isPlaced(), "taken off the layout");

        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.TrainIsHere);
        action.getSelectTrainName().setValue("No such train");
        JmriException e = assertThrows(JmriException.class, () -> action.execute());
        assertEquals("Train tracking has no train named \"No such train\"", e.getMessage());
    }

    private void execute(ActionTrainTracking.Operation operation, String name) throws JmriException {
        action.getSelectEnum().setEnum(operation);
        action.getSelectTrainName().setValue(name);
        action.execute();
    }

    private String refused(ActionTrainTracking.Operation operation, String name) {
        return assertThrows(JmriException.class, () -> execute(operation, name)).getMessage();
    }

    @Test
    public void testUncoupledAndJoined() throws JmriException {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = java.util.Objects.requireNonNull(manager.getByName("60009 Mail"));
        ThreadingUtil.runOnLayout(r::unplace);
        assertEquals("Train tracking doesn't have the train \"60009 Mail\" in Block \"Yard Road 2\"",
                refused(ActionTrainTracking.Operation.AllUncoupled, "60009 Mail"));
        assertEquals("Block \"Yard Road 2\" doesn't hold just one train: give the train's name",
                refused(ActionTrainTracking.Operation.AllUncoupled, ""));
        ThreadingUtil.runOnLayout(() -> {
            r.setDetection(TrainRecord.Detection.HEAD_ONLY);
            r.setLength(TrainRecord.LengthSource.ENTERED, 1000.0);
            r.place(List.of(block1), true);
        });
        assertEquals("Block \"Yard Road 2\" doesn't hold just one lot of stock left standing",
                refused(ActionTrainTracking.Operation.Joined, "60009 Mail"));

        execute(ActionTrainTracking.Operation.AllUncoupled, ""); // the only train here
        TrainRecord stock = java.util.Objects.requireNonNull(manager.getByName("60009 Mail stock"));
        assertEquals("60009 Mail", stock.getLeftStandingBy());
        assertEquals(1000.0, stock.getHoldingLength());
        assertEquals(null, r.getHoldingLength(), "only its locos went on");

        execute(ActionTrainTracking.Operation.Joined, "60009 Mail");
        assertEquals(List.of(r), manager.getRecords());
        assertEquals(1000.0, r.getHoldingLength());

        execute(ActionTrainTracking.Operation.SomeUncoupled, "60009 Mail");
        assertEquals(1000.0, r.getHoldingLength(), "some may have stayed on");
        assertEquals(1000.0, java.util.Objects.requireNonNull(manager.getByName("60009 Mail stock"))
                .getHoldingLength());

        action.getSelectEnd().setEnum(ActionTrainTracking.TrainEnd.Front);
        assertTrue(refused(ActionTrainTracking.Operation.AllUncoupled, "60009 Mail").startsWith("Detection sees only"),
                "its front is all that is seen");
        assertEquals(2, manager.getRecords().size(), "nothing changed");
    }

    @Test
    public void testDescriptionOfAnEnd() {
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.AllUncoupled);
        assertEquals("Train tracking: Block \"Yard Road 2\": all its stock uncoupled here: "
                + "train \"60009 Mail\", end left Rear", action.getLongDescription());
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.Joined);
        action.getSelectEnd().setEnum(ActionTrainTracking.TrainEnd.Front);
        assertEquals("Train tracking: Block \"Yard Road 2\": joined to the stock left standing here: "
                + "train \"60009 Mail\", end coupled Front", action.getLongDescription());
    }

    @Test
    public void testStoredAndLoaded() throws Exception {
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.Joined);
        action.getSelectEnd().setEnum(ActionTrainTracking.TrainEnd.Front);
        var xml = new jmri.jmrit.logixng.actions.configurexml.ActionTrainTrackingXml();
        ActionTrainTracking back = load(xml, xml.store(action));
        assertEquals(ActionTrainTracking.Operation.Joined, back.getSelectEnum().getEnum());
        assertEquals(ActionTrainTracking.TrainEnd.Front, back.getSelectEnd().getEnum());

        org.jdom2.Element before5194 = xml.store(action);
        before5194.removeChild("end");
        assertEquals(ActionTrainTracking.TrainEnd.Rear, load(xml, before5194).getSelectEnd().getEnum());
    }

    private static ActionTrainTracking load(jmri.jmrit.logixng.actions.configurexml.ActionTrainTrackingXml xml,
            org.jdom2.Element e) throws Exception {
        DigitalActionManager m = InstanceManager.getDefault(DigitalActionManager.class);
        String name = m.getAutoSystemName();
        e.getChild("systemName").setText(name);
        assertTrue(xml.load(e, null));
        jmri.jmrit.logixng.Base found = m.getBySystemName(name);
        while (found instanceof MaleSocket) {
            found = ((MaleSocket) found).getObject();
        }
        return (ActionTrainTracking) found;
    }

    @BeforeEach
    public void setUp() throws SocketAlreadyConnectedException {
        JUnitUtil.setUp();
        JUnitUtil.resetInstanceManager();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initLogixNGManager();

        _category = LogixNG_Category.ITEM;
        _isExternal = true;

        block1 = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        block1.setUserName("Yard Road 2");
        // the train the action says is here
        InstanceManager.getDefault(TrainRecordManager.class).newRecord("60009 Mail");
        logixNG = InstanceManager.getDefault(LogixNG_Manager.class).createLogixNG("A logixNG");
        conditionalNG = new DefaultConditionalNGScaffold("IQC1", "A conditionalNG");  // NOI18N;
        InstanceManager.getDefault(ConditionalNG_Manager.class).register(conditionalNG);
        logixNG.addConditionalNG(conditionalNG);
        conditionalNG.setRunDelayed(false);
        conditionalNG.setEnabled(true);
        action = new ActionTrainTracking(InstanceManager.getDefault(DigitalActionManager.class).getAutoSystemName(), null);
        action.getSelectNamedBean().setNamedBean(block1);
        action.getSelectEnum().setEnum(ActionTrainTracking.Operation.TrainIsHere);
        action.getSelectTrainName().setValue("60009 Mail");
        MaleSocket socket = InstanceManager.getDefault(DigitalActionManager.class).registerAction(action);
        conditionalNG.getChild(0).connect(socket);

        _base = action;
        _baseMaleSocket = socket;

        assertTrue(logixNG.setParentForAllChildren(new ArrayList<>()));
        logixNG.activate();
        logixNG.setEnabled(true);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        jmri.jmrit.logixng.util.LogixNG_Thread.stopAllLogixNGThreads();
        JUnitUtil.tearDown();
    }
}
