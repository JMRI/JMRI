package jmri.jmrix.jinput.treecontrol;

import jmri.jmrix.jinput.TreeModel;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Test simple functioning of TreePanel
 *
 * @author Paul Bender Copyright (C) 2016
 */
public class TreePanelTest {

    @Test
    public void testCtor() throws InterruptedException {
        TreePanel t = null;
        try {
            // just checking for failure to construct
            t = new TreePanel();
        } catch (Throwable e) {
            log.warn("TreeModelTest caught ", e);
            if (e instanceof UnsatisfiedLinkError) {
                log.info("TreeModel.instance threw UnsatisfiedLinkError, which means we can't test on this platform");
                return;
            } else if (e instanceof ClassNotFoundException) {
                log.info("TreeModel.instance threw ClassNotFoundException, which means we can't test on this platform");
                return;
            } else {
                Assertions.fail("instance threw "+e, e);
            }
        }
        Assertions.assertNotNull(t);

        // then kill the thread
        TreeModel.instance().terminateThreads();
    }

    private static final java.util.List<String> EXPECTED = java.util.List.of(
            "Found unknown Windows version",
            "Attempting to use default windows plug-in.",
            "unable to show help page package.jmri.jmrix.jinput.treemodel.TreeFrame",
            "loading of HID System failed",
            "No controllers found",
            "Failed to find expected library",
            "TreeModelTest caught");

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        // What JInput and the help system log depends on the computer: which
        // messages, at which level (the help page error is an ERROR on
        // Windows, a WARN elsewhere) and in which order. Accept any of these
        // in any order; JUnitUtil.tearDown() fails on anything else.
        JUnitAppender.suppressMessagesContaining(EXPECTED.toArray(new String[0]));
        JUnitUtil.tearDown();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TreePanelTest.class);
}
