package jmri.jmrit.beantable.oblock;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Path;
import jmri.implementation.AbstractSensor;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.logix.PortalManager;
import jmri.util.JUnitUtil;

import jmri.util.gui.GuiLafPreferencesManager;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class TableFramesTest {

    @Test
    @DisabledIfHeadless
    public void testCTor() {
        InstanceManager.getDefault(GuiLafPreferencesManager.class).setOblockEditTabbed(false);
        TableFrames tf = new TableFrames();
        Assertions.assertNotNull(tf, "exists");
        tf.initComponents();
    }

    @Test
    @DisabledIfHeadless
    public void testCTorTabbed() {
        InstanceManager.getDefault(GuiLafPreferencesManager.class).setOblockEditTabbed(true);
        TableFrames tf = new TableFrames();
        Assertions.assertNotNull(tf, "exists");
    }

    @Test
    @DisabledIfHeadless
    public void testImport() {
        // use original _desktop interface
        InstanceManager.getDefault(GuiLafPreferencesManager.class).setOblockEditTabbed(false);

        TableFrames t = new TableFrames();
        t.initComponents();
        // mute warnings
        t.setShowWarnings("No");
        // set up Block to import
        Block b1 = InstanceManager.getDefault(jmri.BlockManager.class).provideBlock("IB:AUTO:0001");
        b1.setUserName("block 1");
        b1.setLength(120);
        b1.setCurvature(21);
        Block b2 = InstanceManager.getDefault(jmri.BlockManager.class).provideBlock("IB:AUTO:0002");
        b2.setUserName("block 2");
        b2.setLength(100);
        b1.addPath(new Path(b2, 64, 128));
        b2.addPath(new Path(b1, 128, 64));
        new AbstractSensor("IS1") {
            @Override
            public void requestUpdateFromLayout() {
            }
        };
        b1.setSensor("IS1");
        // call import method
        t.importBlocks();
        // find + close Message Dialog "Finished"
        new org.netbeans.jemmy.QueueTool().waitEmpty();
        // create a thread that waits to close the dialog box opened later
//        Thread thr = new Thread(() -> {
//            // constructor for jdo will wait until the dialog is visible
//            JDialogOperator jdo = new JDialogOperator(Bundle.getMessage("MessageTitle"));
//            new JButtonOperator(jdo, Bundle.getMessage("ButtonOK")).doClick();
//        });
        // neither works, so suppress the Import Ready dialog for now
        //Container pane = JUnitUtil.findContainer(Bundle.getMessage("MessageTitle"));
        //Assert.assertNotNull("Import complete dialog", pane);
        //new JButtonOperator(new JFrameOperator((JFrame) pane), Bundle.getMessage("ButtonOK")).doClick();
        // check import result

        Assertions.assertNotNull(InstanceManager.getDefault(OBlockManager.class).getOBlock("OB0001"), "Imported OBlock");
        Assertions.assertEquals(1, InstanceManager.getDefault(PortalManager.class).getPortalCount(), "one Portal between the two");
        // the open Signal table sees the new Portal before its OBlocks are set
        jmri.util.JUnitAppender.assertWarnMessage("Portal IP0001-0002 needs an OBlock on each side");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.resetWindows(false,false);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    //private static final Logger log = LoggerFactory.getLogger(TableFramesTest.class);

}
