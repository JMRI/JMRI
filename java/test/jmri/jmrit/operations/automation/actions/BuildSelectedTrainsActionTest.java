package jmri.jmrit.operations.automation.actions;

import jmri.InstanceManager;
import jmri.jmrit.operations.OperationsTestCase;
import jmri.jmrit.operations.automation.AutomationItem;
import jmri.jmrit.operations.trains.Train;
import jmri.jmrit.operations.trains.TrainManager;
import jmri.util.JUnitOperationsUtil;

import org.junit.Assert;
import org.junit.jupiter.api.Test;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 * @author Daniel Boudreau Copyright (C) 2026
 */
public class BuildSelectedTrainsActionTest extends OperationsTestCase {

    @Test
    public void testCTor() {
        BuildSelectedTrainsAction t = new BuildSelectedTrainsAction();
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testActionNoAutomationItem() {
        BuildSelectedTrainsAction action = new BuildSelectedTrainsAction();
        Assert.assertNotNull("exists",action);
        // does nothing, no automationItem
        action.doAction();
    }

    @Test
    public void testGetActionName() {
        BuildSelectedTrainsAction action = new BuildSelectedTrainsAction();
        Assert.assertEquals("name", Bundle.getMessage("BuildSelectedTrains"), action.getName());
    }

    @Test
    public void testAction() {
        JUnitOperationsUtil.initOperationsData();
        TrainManager tmanager = InstanceManager.getDefault(TrainManager.class);
        Train train1 = tmanager.getTrainById("1");
        Assert.assertNotNull(train1);
        
        Train train2 = tmanager.getTrainById("2");
        Assert.assertNotNull(train2);

        BuildSelectedTrainsAction action = new BuildSelectedTrainsAction();
        Assert.assertNotNull("exists",action);
        AutomationItem automationItem = new AutomationItem("TestId");
        automationItem.setAction(action);
        Assert.assertEquals("confirm registered", automationItem, action.getAutomationItem());

        // should build trains on new thread
        action.doAction();
        
        Thread t = jmri.util.JUnitUtil.getThreadByName("Build Trains");
        if (t != null) {
            jmri.util.JUnitUtil.waitFor(() -> {
                return t.getState().equals(Thread.State.TERMINATED);
            }, "wait for builds to complete");
        }
        
        Assert.assertTrue(train1.isBuilt());
        Assert.assertTrue(train2.isBuilt());
        Assert.assertTrue(automationItem.isActionSuccessful());
        
        // now deselect train 2
        train1.reset();
        train2.reset();
        train2.setBuildEnabled(false);
        
        action.doAction();
        
        Thread t2 = jmri.util.JUnitUtil.getThreadByName("Build Trains");
        if (t2 != null) {
            jmri.util.JUnitUtil.waitFor(() -> {
                return t2.getState().equals(Thread.State.TERMINATED);
            }, "wait for builds to complete");
        }
        
        Assert.assertTrue(train1.isBuilt());
        Assert.assertFalse(train2.isBuilt());
        Assert.assertTrue(automationItem.isActionSuccessful());

        JUnitOperationsUtil.checkOperationsShutDownTask();
    }
}
