package jmri.jmrit.operations.automation.actions;

import jmri.jmrit.operations.OperationsTestCase;
import jmri.jmrit.operations.automation.AutomationItem;
import jmri.util.JUnitOperationsUtil;
import jmri.util.swing.JemmyUtil;

import org.junit.Assert;
import org.junit.jupiter.api.Test;

/**
 * @author Paul Bender Copyright (C) 2017
 * @author Daniel Boudreau Copyright (C) 2026
 */
public class RunSelectedTrainsActionTest extends OperationsTestCase {

    @Test
    public void testCTor() {
        RunSelectedTrainsAction t = new RunSelectedTrainsAction();
        Assert.assertNotNull("exists", t);
    }

    @Test
    public void testActionNoAutomationItem() {
        RunSelectedTrainsAction action = new RunSelectedTrainsAction();
        Assert.assertNotNull("exists", action);
        // does nothing, no automationItem
        action.doAction();
    }

    @Test
    public void testGetActionName() {
        RunSelectedTrainsAction action = new RunSelectedTrainsAction();
        Assert.assertEquals("name", Bundle.getMessage("RunSelectedTrains"), action.getName());
    }

    @Test
    @jmri.util.junit.annotations.DisabledIfHeadless
    public void testAction() {
        RunSelectedTrainsAction action = new RunSelectedTrainsAction();
        Assert.assertNotNull("exists", action);
        AutomationItem automationItem = new AutomationItem("TestId");
        automationItem.setAction(action);
        Assert.assertEquals("confirm registered", automationItem, action.getAutomationItem());

        JemmyUtil.createModalDialogOperatorThread("Manifest Creator Excel file not found!", Bundle.getMessage("ButtonOK"));
        action.doAction();

        jmri.util.JUnitAppender.assertWarnMessage(
                "Manifest creator file not found!, directory path: temp\\operations\\JUnitTest\\csvManifests, file name: MC4JMRI.xls");

        JUnitOperationsUtil.checkOperationsShutDownTask();
    }
}
