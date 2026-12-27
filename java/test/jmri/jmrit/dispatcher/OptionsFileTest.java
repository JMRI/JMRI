package jmri.jmrit.dispatcher;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.nio.file.Files;

import jmri.InstanceManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.Assert;
import org.junit.Assume;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class OptionsFileTest {

    @Test
    public void testCTor() {
        OptionsFile t = new OptionsFile();
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testDispatcherOpensWithSavedOptions(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        File file = new File(tempDir, "dispatcheroptions.xml");
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            d.setHoldTurnouts(false);
            InstanceManager.getDefault(OptionsFile.class).writeDispatcherOptions(d);
            JUnitUtil.dispose(d);
            InstanceManager.reset(DispatcherFrame.class);

            d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("as saved", d.getHoldTurnouts());
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testStopByDistanceAsBeforeIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getStopByDistanceAsBefore());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setStopByDistanceAsBefore(true);
            options.writeDispatcherOptions(d);
            d.setStopByDistanceAsBefore(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getStopByDistanceAsBefore());

            d.setStopByDistanceAsBefore(false);
            options.writeDispatcherOptions(d);
            d.setStopByDistanceAsBefore(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getStopByDistanceAsBefore());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testStopSensorsAtFirstReportIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getStopSensorsAtFirstReport());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setStopSensorsAtFirstReport(true);
            options.writeDispatcherOptions(d);
            d.setStopSensorsAtFirstReport(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getStopSensorsAtFirstReport());

            d.setStopSensorsAtFirstReport(false);
            options.writeDispatcherOptions(d);
            d.setStopSensorsAtFirstReport(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getStopSensorsAtFirstReport());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testEmergencyStopPastStoppingSensorIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getEmergencyStopPastStoppingSensor());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setEmergencyStopPastStoppingSensor(true);
            options.writeDispatcherOptions(d);
            d.setEmergencyStopPastStoppingSensor(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getEmergencyStopPastStoppingSensor());

            d.setEmergencyStopPastStoppingSensor(false);
            options.writeDispatcherOptions(d);
            d.setEmergencyStopPastStoppingSensor(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getEmergencyStopPastStoppingSensor());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testStopResponseTimeIsAsBeforeUnlessSaved(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertEquals("as before when the file does not say", 1500, d.getStopResponseTime());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setStopResponseTime(0);
            options.writeDispatcherOptions(d);
            d.setStopResponseTime(1500);
            options.readDispatcherOptions(d);
            Assert.assertEquals("as saved", 0, d.getStopResponseTime());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testSetOptionsFileNameAndRead() {
        // The Dispatcher functionality is tightly coupled to the Dispatcher
        // Frame.  As a result, we have can currently only test reading the
        // options file by creating a DispatcherFrame object.  A future
        // enhancement shold probably break this coupling.
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");  // exist?

        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);

        // test some options from file
        Assert.assertTrue("File AutoTurnouts", d.getAutoTurnouts());
        Assert.assertTrue("File HasOccupancyDetection", d.getHasOccupancyDetection());
        // Find the window by name and close it.
        (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
        JUnitUtil.dispose(d);

    }

    @Test
    public void testWaitWhereTrainsCanStopIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getWaitWhereTrainsCanStop());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setWaitWhereTrainsCanStop(true);
            options.writeDispatcherOptions(d);
            d.setWaitWhereTrainsCanStop(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getWaitWhereTrainsCanStop());

            d.setWaitWhereTrainsCanStop(false);
            options.writeDispatcherOptions(d);
            d.setWaitWhereTrainsCanStop(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getWaitWhereTrainsCanStop());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testPreventDeadlockIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getPreventDeadlock());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setPreventDeadlock(true);
            options.writeDispatcherOptions(d);
            d.setPreventDeadlock(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getPreventDeadlock());

            d.setPreventDeadlock(false);
            options.writeDispatcherOptions(d);
            d.setPreventDeadlock(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getPreventDeadlock());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @Test
    public void testStopForBlockAheadTooSoonIsOffUnlessSavedOn(@TempDir File tempDir) throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        // a copy of an options file written before the option existed
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
            Assert.assertFalse("off when the file does not say", d.getStopForBlockAheadTooSoon());

            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            d.setStopForBlockAheadTooSoon(true);
            options.writeDispatcherOptions(d);
            d.setStopForBlockAheadTooSoon(false);
            options.readDispatcherOptions(d);
            Assert.assertTrue("on when saved on", d.getStopForBlockAheadTooSoon());

            d.setStopForBlockAheadTooSoon(false);
            options.writeDispatcherOptions(d);
            d.setStopForBlockAheadTooSoon(true);
            options.readDispatcherOptions(d);
            Assert.assertFalse("off when saved off", d.getStopForBlockAheadTooSoon());

            (new org.netbeans.jemmy.operators.JFrameOperator(Bundle.getMessage("TitleDispatcher"))).requestClose();
            JUnitUtil.dispose(d);
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initTimeProviderManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(OptionsFileTest.class);

}
