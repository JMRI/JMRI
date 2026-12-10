package jmri.jmrit.roster.swing;

import java.awt.GraphicsEnvironment;

import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.JmriJFrame;

import org.junit.Assume;
import org.junit.jupiter.api.*;
import org.netbeans.jemmy.operators.JComboBoxOperator;
import org.netbeans.jemmy.operators.JFrameOperator;
import org.netbeans.jemmy.operators.JTextAreaOperator;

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

    @Test
    public void testFirstChoiceShowsItsReport() {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        RosterEntry first = new RosterEntry();
        first.setId("First");
        first.setDecoderFamily("FamilyOne");
        RosterEntry second = new RosterEntry();
        second.setId("Second");
        second.setDecoderFamily("FamilyTwo");
        Roster.getDefault().addEntry(first);
        Roster.getDefault().addEntry(second);

        StoppingCheckAction a = new StoppingCheckAction("check");
        jmri.util.ThreadingUtil.runOnGUI(() -> a.actionPerformed(null));
        JFrameOperator jfo = new JFrameOperator(Bundle.getMessage("StoppingCheckTitle"));
        JComboBoxOperator box = new JComboBoxOperator(jfo);
        JTextAreaOperator text = new JTextAreaOperator(jfo);

        box.selectItem("First");
        Assertions.assertEquals(StoppingCheckAction.report(new RosterEntry[]{first}), text.getText(),
                "the first choice's report, not an empty one");
        Assertions.assertTrue(text.getText().contains("FamilyOne"), "names its decoder");
        box.selectItem("Second");
        Assertions.assertTrue(text.getText().contains("FamilyTwo"), "the new choice's report, not the last one's");

        JUnitUtil.dispose(jfo.getWindow());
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
