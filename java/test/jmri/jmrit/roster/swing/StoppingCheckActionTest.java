package jmri.jmrit.roster.swing;

import java.awt.GraphicsEnvironment;

import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.JmriJFrame;

import org.junit.Assume;
import org.junit.jupiter.api.*;

/**
 * The window showing a roster entry's starting and stopping settings.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class StoppingCheckActionTest {

    @Test
    public void testNoEntryNoReport() {
        Assertions.assertEquals("", StoppingCheckAction.report(null));
        Assertions.assertEquals("", StoppingCheckAction.report(new RosterEntry[0]));
    }

    @Test
    public void testOpensWindow() {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        StoppingCheckAction a = new StoppingCheckAction("check");
        jmri.util.ThreadingUtil.runOnGUI(() -> a.actionPerformed(null));
        JmriJFrame f = JmriJFrame.getFrame(Bundle.getMessage("StoppingCheckTitle"));
        Assertions.assertNotNull(f, "window open");
        JUnitUtil.dispose(f);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
