package jmri.jmrit.operations.setup.gui;

import jmri.jmrit.operations.OperationsTestCase;
import jmri.jmrit.operations.setup.Setup;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class OptionPanelTest extends OperationsTestCase {

    @Test
    public void testCTor() {
        OptionPanel t = new OptionPanel();
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testStagingTryNextTrack() {
        OptionPanel t = new OptionPanel();
        Assert.assertFalse("default", t.tryNextStagingTrackCheckBox.isSelected());
        Assert.assertFalse("no changes", t.isDirty());

        t.tryNextStagingTrackCheckBox.setSelected(true);
        Assert.assertTrue("option changed", t.isDirty());
        t.savePreferences();
        Assert.assertTrue("option saved", Setup.isStagingTryNextTrackEnabled());
        Assert.assertFalse("changes saved", t.isDirty());
        Assert.assertTrue("option loaded", new OptionPanel().tryNextStagingTrackCheckBox.isSelected());
    }

    // private static final Logger log = LoggerFactory.getLogger(OptionPanelTest.class);

}
