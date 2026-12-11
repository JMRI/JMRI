package jmri.jmrit.logixng.expressions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jmri.*;
import jmri.jmrit.logixng.*;
import jmri.jmrit.logixng.actions.ActionAtomicBoolean;
import jmri.jmrit.logixng.actions.IfThenElse;
import jmri.jmrit.logixng.implementation.DefaultConditionalNGScaffold;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Test ExpressionTrainTracking.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ExpressionTrainTrackingTest extends AbstractDigitalExpressionTestBase {

    private LogixNG logixNG;
    private ConditionalNG conditionalNG;
    private ExpressionTrainTracking expression;
    private AtomicBoolean atomicBoolean;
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
        return String.format("Train tracking: Block \"Yard Road 2\" is holding a train ::: Use default%n");
    }

    @Override
    public String getExpectedPrintedTreeFromRoot() {
        return String.format(
                "LogixNG: A new logix for test%n" +
                "   ConditionalNG: A conditionalNG%n" +
                "      ! A%n" +
                "         If Then Else. Execute on change ::: Use default%n" +
                "            ? If%n" +
                "               Train tracking: Block \"Yard Road 2\" is holding a train ::: Use default%n" +
                "            ! Then%n" +
                "               Set the atomic boolean to true ::: Use default%n" +
                "            ! Else%n" +
                "               Socket not connected%n");
    }

    @Override
    public NamedBean createNewBean(String systemName) {
        return new ExpressionTrainTracking(systemName, null);
    }

    @Override
    public boolean addNewSocket() {
        return false;
    }

    @Test
    public void testTrainNameStoredAsTrainName() throws Exception {
        conditionalNG.setEnabled(false);
        expression.getSelectTrainName().setValue("60009 Mail");
        org.jdom2.Element stored =
                new jmri.jmrit.logixng.expressions.configurexml.ExpressionTrainTrackingXml().store(expression);
        assertTrue(stored.getChild("trainName") != null, "the train's name is in a trainName element");
        assertTrue(stored.getChild("trainNameData") == null);
    }

    @Test
    public void testGetChild() {
        assertEquals(0, expression.getChildCount());
        assertThrows(UnsupportedOperationException.class, () -> expression.getChild(0));
    }

    @Test
    public void testCategory() {
        assertSame(LogixNG_Category.ITEM, _base.getCategory());
    }

    @Test
    public void testDescription() {
        conditionalNG.setEnabled(false);
        assertEquals("Train tracking", expression.getShortDescription());
        expression.set_Is_IsNot(Is_IsNot_Enum.IsNot);
        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.OccupiedByNoTrain);
        assertEquals("Train tracking: Block \"Yard Road 2\" is not occupied by no train it knows",
                expression.getLongDescription());
        expression.set_Is_IsNot(Is_IsNot_Enum.Is);
        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.HasTheTrain);
        expression.getSelectTrainName().setValue("60009 Mail");
        assertEquals("Train tracking: Block \"Yard Road 2\" is holding the train \"60009 Mail\"",
                expression.getLongDescription());
    }

    @Test
    public void testExpression() throws JmriException {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = java.util.Objects.requireNonNull(manager.getByName("60009 Mail"));
        ThreadingUtil.runOnLayout(r::unplace);
        assertFalse(expression.evaluate(), "no train");
        atomicBoolean.set(false);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(block1), false));
        JUnitUtil.waitFor(atomicBoolean::get, "executed when the train was placed");
        assertTrue(expression.evaluate());

        conditionalNG.setEnabled(false);
        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.HasTheTrain);
        expression.getSelectTrainName().setValue("60009 Mail");
        assertTrue(expression.evaluate());
        expression.getSelectTrainName().setValue("47012 Coal empties");
        assertFalse(expression.evaluate());

        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.HasTrainToCheck);
        assertFalse(expression.evaluate(), "placed: confirmed");
        // seen by the Block's detector, then not seen: estimated, to be checked
        Sensor detector = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        ThreadingUtil.runOnLayout(() -> {
            block1.setSensor("IS1");
            detector.setCommandedState(Sensor.ACTIVE);
            r.place(List.of(block1), false);
        });
        assertFalse(expression.evaluate(), "seen: confirmed");
        ThreadingUtil.runOnLayout(() -> detector.setCommandedState(Sensor.INACTIVE));
        JUnitUtil.waitFor(() -> r.getConfidence() == TrainRecord.Confidence.ESTIMATED, "not seen");
        assertTrue(expression.evaluate(), "estimated: to be checked");

        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.DetectorNotTrusted);
        assertFalse(expression.evaluate());
        ThreadingUtil.runOnLayout(() -> manager.setUntrusted(block1, true));
        assertTrue(expression.evaluate());

        expression.getSelectEnum().setEnum(ExpressionTrainTracking.TrainTrackingState.OccupiedByNoTrain);
        assertFalse(expression.evaluate());
        expression.set_Is_IsNot(Is_IsNot_Enum.IsNot);
        assertTrue(expression.evaluate());
    }

    @Test
    public void testNewTrainRecordListenedTo() {
        TrainRecordManager manager = InstanceManager.getDefault(TrainRecordManager.class);
        TrainRecord r = java.util.Objects.requireNonNull(manager.getByName("60009 Mail"));
        ThreadingUtil.runOnLayout(r::unplace);
        atomicBoolean.set(false);
        // made after the ConditionalNG started listening; placing it changes no Block state, only the new record
        TrainRecord later = manager.newRecord("47012 Coal empties");
        ThreadingUtil.runOnLayout(() -> later.place(List.of(block1), false));
        JUnitUtil.waitFor(atomicBoolean::get, "executed when a train made later was placed");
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

        logixNG = InstanceManager.getDefault(LogixNG_Manager.class).createLogixNG("A new logix for test");  // NOI18N
        conditionalNG = new DefaultConditionalNGScaffold("IQC1", "A conditionalNG");  // NOI18N;
        InstanceManager.getDefault(ConditionalNG_Manager.class).register(conditionalNG);
        conditionalNG.setRunDelayed(false);
        conditionalNG.setEnabled(true);
        logixNG.addConditionalNG(conditionalNG);

        IfThenElse ifThenElse = new IfThenElse("IQDA321", null);
        MaleSocket maleSocket = InstanceManager.getDefault(DigitalActionManager.class).registerAction(ifThenElse);
        conditionalNG.getChild(0).connect(maleSocket);

        expression = new ExpressionTrainTracking("IQDE321", null);
        MaleSocket maleSocket2 = InstanceManager.getDefault(DigitalExpressionManager.class).registerExpression(expression);
        ifThenElse.getChild(0).connect(maleSocket2);
        _base = expression;
        _baseMaleSocket = maleSocket2;

        atomicBoolean = new AtomicBoolean(false);
        MaleSocket socketAtomicBoolean = InstanceManager.getDefault(DigitalActionManager.class)
                .registerAction(new ActionAtomicBoolean(atomicBoolean, true));
        ifThenElse.getChild(1).connect(socketAtomicBoolean);

        block1 = InstanceManager.getDefault(BlockManager.class).provideBlock("IB1");
        block1.setUserName("Yard Road 2");
        expression.getSelectNamedBean().setNamedBean(block1);
        // a train there, so that the expression is true
        TrainRecord r = InstanceManager.getDefault(TrainRecordManager.class).newRecord("60009 Mail");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(block1), false));

        assertTrue(logixNG.setParentForAllChildren(new ArrayList<>()));
        logixNG.activate();
        logixNG.setEnabled(true);
    }

    @AfterEach
    public void tearDown() {
        jmri.jmrit.logixng.util.LogixNG_Thread.stopAllLogixNGThreads();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
