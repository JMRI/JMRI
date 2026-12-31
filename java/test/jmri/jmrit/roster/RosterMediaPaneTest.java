package jmri.jmrit.roster;

import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class RosterMediaPaneTest {

    @Test
    public void testCTor() {
        RosterMediaPane t = new RosterMediaPane();
        Assert.assertNotNull("exists",t);
    }

    /**
     * Saving a roster entry with an attribute added and one changed in the
     * Media tab puts both in the entry. Putting each told the tab's own
     * table, which changed its list while it was being gone through, and the
     * save failed with a ConcurrentModificationException.
     */
    @Test
    @DisabledIfHeadless
    public void testUpdateWithAttributesAddedAndChanged() {
        RosterEntry r = new RosterEntry();
        r.setId("MediaTest");
        r.putAttribute("Kept", "1");
        r.putAttribute("Changed", "old");
        RosterMediaPane pane = new RosterMediaPane(r);
        javax.swing.JTable table = findTable(pane);
        Assert.assertNotNull("attributes table", table);
        javax.swing.table.TableModel model = table.getModel();
        int changedRow = -1;
        for (int row = 0; row < model.getRowCount() - 1; row++) {
            if ("Changed".equals(model.getValueAt(row, 0))) {
                changedRow = row;
            }
        }
        Assert.assertTrue("row for Changed", changedRow >= 0);
        model.setValueAt("new", changedRow, 1);
        int newRow = model.getRowCount() - 1;
        model.setValueAt("Added", newRow, 0);
        model.setValueAt("yes", newRow, 1);

        pane.update(r);

        Assert.assertEquals("kept", "1", r.getAttribute("Kept"));
        Assert.assertEquals("changed", "new", r.getAttribute("Changed"));
        Assert.assertEquals("added", "yes", r.getAttribute("Added"));
    }

    private static javax.swing.JTable findTable(java.awt.Container c) {
        for (java.awt.Component child : c.getComponents()) {
            if (child instanceof javax.swing.JTable) {
                return (javax.swing.JTable) child;
            }
            if (child instanceof java.awt.Container) {
                javax.swing.JTable t = findTable((java.awt.Container) child);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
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

    // private static final Logger log = LoggerFactory.getLogger(RosterMediaPaneTest.class);

}
