package jmri.jmrix.jinput;

import java.awt.GraphicsEnvironment;

import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Test simple functioning of TreeModel
 *
 * @author Paul Bender Copyright (C) 2016
 */
@Timeout(10)
public class TreeModelTest {

    @Test
    @DisabledIfHeadless
    public void testInstance() throws InterruptedException {

        try {
            Assertions.assertNotNull( TreeModel.instance(), "exists");
        } catch (Throwable e) {
            log.warn("TreeModelTest caught ", e);
            if (e instanceof UnsatisfiedLinkError) {
                log.info("TreeModel.instance threw UnsatisfiedLinkError, which means we can't test on this platform");
                return;
            } else if (e instanceof ClassNotFoundException) {
                log.info("TreeModel.instance threw ClassNotFoundException, which means we can't test on this platform");
                return;
            } else {
                Assertions.fail("instance threw ", e);
            }
        }
        // then kill the thread
        TreeModel.instance().terminateThreads();
    }

    @Test
    public void testNoHelpPageWhenHeadless() throws InterruptedException {
        Assumptions.assumeTrue(GraphicsEnvironment.isHeadless(), "only when headless");
        TreeModel model;
        try {
            model = TreeModel.instance();
        } catch (Throwable e) {
            Assumptions.abort("JInput is not available here: " + e);
            return;
        }
        Assumptions.assumeFalse(model.loadSystem(), "only with no controllers");
        // the help page says what to check, but there is no screen to show it on
        Assertions.assertNull(JUnitAppender.checkForMessageStartingWith("unable to show help page"),
            "no attempt to show the help page");
        model.terminateThreads();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {        
        JUnitUtil.tearDown();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TreeModelTest.class);
}
