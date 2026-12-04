package jmri.jmrit.roster.swing;

import java.io.File;

import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterRunningTime;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link ServiceDueFrame}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class ServiceDueFrameTest {

    @Test
    public void testIntervalAndServiced() {
        RosterEntry re = new RosterEntry();
        re.setId("Class 37");
        re.setDccAddress("37");
        Roster.getDefault().addEntry(re);
        RosterRunningTime.setRunningSeconds(re, 7200);

        ServiceDueFrame f = ThreadingUtil.runOnGUIwithReturn(() -> new ServiceDueFrame());
        ServiceDueFrame.ServiceTableModel m = f.model;
        int row = m.entries.indexOf(re);
        assertTrue(row >= 0);
        assertEquals("2.0", m.getValueAt(row, ServiceDueFrame.HOURS_RUN));
        assertEquals(Boolean.FALSE, m.getValueAt(row, ServiceDueFrame.DUE), "no interval: not due");

        ThreadingUtil.runOnGUI(() -> m.setValueAt(1L, row, ServiceDueFrame.INTERVAL));
        assertEquals(1L, RosterRunningTime.getServiceIntervalHours(re));
        assertEquals(Boolean.TRUE, m.getValueAt(row, ServiceDueFrame.DUE), "2 hours run, 1 hour interval");

        ThreadingUtil.runOnGUI(() -> {
            int view = f.table.convertRowIndexToView(row);
            f.table.setRowSelectionInterval(view, view);
            f.markSelectedServiced();
        });
        assertEquals(Boolean.FALSE, m.getValueAt(row, ServiceDueFrame.DUE), "serviced");
        assertEquals("0.0", m.getValueAt(row, ServiceDueFrame.SINCE_SERVICE));
        JUnitUtil.dispose(f);
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws java.io.IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(folder);
        JUnitUtil.initRosterConfigManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.tearDown();
    }
}
