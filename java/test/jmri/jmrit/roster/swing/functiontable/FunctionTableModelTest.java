package jmri.jmrit.roster.swing.functiontable;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumSet;

import jmri.jmrit.roster.FunctionRole;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for the roles column of the Function Labels table.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class FunctionTableModelTest {

    @Test
    public void testRolesColumn() {
        RosterEntry re = new RosterEntry("roles.xml");
        re.setId("roles");
        FunctionTableModel model = new FunctionTableModel(re);
        assertEquals(Bundle.getMessage("FunctionButtonRoles"), model.getColumnName(FunctionTableModel.COL_RO));
        int row = model.getRowForFn(4);
        assertEquals("", model.getValueAt(row, FunctionTableModel.COL_RO), "no roles at first");
        assertFalse(model.isCellEditable(row, FunctionTableModel.COL_RO), "chosen from a menu, not typed");

        model.setRole(4, FunctionRole.BRAKE, true);
        model.setRole(4, FunctionRole.MOMENTUM_OFF, true);
        assertEquals(FunctionRole.MOMENTUM_OFF + ", " + FunctionRole.BRAKE, model.getValueAt(row, FunctionTableModel.COL_RO));
        model.setRole(4, FunctionRole.MOMENTUM_OFF, false);
        assertEquals(EnumSet.of(FunctionRole.BRAKE), model.getRosterEntry().getFunctionRoles(4));
        assertTrue(re.getFunctionRoles(4).isEmpty(), "the table works on a copy until applied");

        // shunting has its own column, and is left out of this one
        model.setValueAt(true, row, FunctionTableModel.COL_SH);
        assertEquals(FunctionRole.BRAKE.toString(), model.getValueAt(row, FunctionTableModel.COL_RO));
        assertTrue(model.getRosterEntry().getFunctionRoles(4).contains(FunctionRole.SHUNTING));
        assertEquals("label", model.getColumnName(FunctionTableModel.COL_LA), "the label column still last");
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
