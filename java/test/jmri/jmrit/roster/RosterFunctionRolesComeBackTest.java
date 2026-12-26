package jmri.jmrit.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import jmri.jmrit.roster.swing.functiontable.FunctionTableModel;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.jdom2.JDOMException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The roles of a loco's functions, shunting among them, saved to the roster
 * and to the loco's own file, and read from each again.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterFunctionRolesComeBackTest {

    private RosterEntry loco;

    @Test
    public void testShuntingWithAnotherRoleOnTheSameFunction() throws Exception {
        loco.setFunctionLabel(3, "Slow");
        loco.setFunctionRoles(3, EnumSet.of(FunctionRole.SHUNTING, FunctionRole.BRAKE));
        for (RosterEntry read : saveAndRead()) {
            assertEquals("F3", read.getShuntingFunction());
            assertEquals(Set.of(FunctionRole.SHUNTING, FunctionRole.BRAKE), read.getFunctionRoles(3));
            assertEquals("Slow", read.getFunctionLabel(3));
        }
    }

    @Test
    public void testShuntingAlone() throws Exception {
        loco.setFunctionLabel(3, "Slow");
        loco.setFunctionRoles(3, EnumSet.of(FunctionRole.SHUNTING));
        for (RosterEntry read : saveAndRead()) {
            assertEquals("F3", read.getShuntingFunction());
            assertEquals(Set.of(FunctionRole.SHUNTING), read.getFunctionRoles(3));
        }
    }

    @Test
    public void testShuntingAndOtherRolesOnTwoFunctions() throws Exception {
        loco.setFunctionRoles(3, EnumSet.of(FunctionRole.BRAKE, FunctionRole.MOMENTUM_OFF));
        loco.setFunctionRoles(5, EnumSet.of(FunctionRole.SHUNTING, FunctionRole.MOMENTUM_OFF));
        for (RosterEntry read : saveAndRead()) {
            assertEquals("F5", read.getShuntingFunction());
            assertEquals(Set.of(FunctionRole.BRAKE, FunctionRole.MOMENTUM_OFF), read.getFunctionRoles(3));
            assertEquals(Set.of(FunctionRole.SHUNTING, FunctionRole.MOMENTUM_OFF), read.getFunctionRoles(5));
        }
    }

    /** A throttle shows its own text, "F8", on a function without a label. */
    @Test
    public void testAFunctionWithARoleAndNoLabelStillHasNone() throws Exception {
        loco.setFunctionRoles(8, EnumSet.of(FunctionRole.SOUND_ON));
        for (RosterEntry read : saveAndRead()) {
            assertNull(read.getFunctionLabel(8));
            assertEquals(Set.of(FunctionRole.SOUND_ON), read.getFunctionRoles(8));
        }
    }

    /** As the Function Labels pane does when its boxes are clicked and the loco is saved. */
    @Test
    @DisabledIfHeadless
    public void testShuntingTickedAndUntickedInTheFunctionLabels() throws Exception {
        FunctionTableModel table = new FunctionTableModel(loco);
        int row = table.getRowForFn(3);
        table.setValueAt(true, row, FunctionTableModel.COL_SH);
        table.setRole(3, FunctionRole.BRAKE, true);
        assertEquals(Set.of(FunctionRole.SHUNTING, FunctionRole.BRAKE), table.getRosterEntry().getFunctionRoles(3));

        table.setValueAt(false, row, FunctionTableModel.COL_SH);
        loco.setFunctionEntry(new RosterFunctionEntry(table.getRosterEntry().getFunctionEntry(3)));
        loco.setShuntingFunction(table.getRosterEntry().getShuntingFunction());
        assertEquals("", loco.store().getAttributeValue(RosterEntry.SHUNTING_FUNCTION), "it can be saved");
        for (RosterEntry read : saveAndRead()) {
            assertEquals("", read.getShuntingFunction());
            assertEquals(Set.of(FunctionRole.BRAKE), read.getFunctionRoles(3));
        }
    }

    /** An entry saved before functions had roles, by 5.19.2 or earlier. */
    @Test
    public void testAnEntryFromBeforeRoles() throws Exception {
        loco.setFunctionLabel(3, "Slow");
        loco.setShuntingFunction("F3");
        File file = save();
        String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        assertFalse(text.contains("roles="), "nothing in it that is newer");
        RosterEntry read = RosterEntry.fromFile(file);
        assertEquals("F3", read.getShuntingFunction());
        assertEquals(Set.of(FunctionRole.SHUNTING), read.getFunctionRoles(3));
    }

    /** @return the loco as read from the roster, and as read from its own file */
    private List<RosterEntry> saveAndRead() throws IOException, JDOMException {
        File file = save();
        RosterEntry fromRoster = new Roster(Roster.getDefault().getRosterIndexPath()).getEntryForId(loco.getId());
        return List.of(fromRoster, RosterEntry.fromFile(file));
    }

    private File save() throws IOException {
        File file = new File(Roster.getDefault().getRosterFilesLocation(), loco.getFileName());
        new LocoFile().writeFile(file, null, loco.store());
        Roster.getDefault().writeRoster();
        return file;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(folder);
        JUnitUtil.initRosterConfigManager();
        Files.createDirectories(new File(Roster.getDefault().getRosterFilesLocation()).toPath());
        loco = new RosterEntry("tank.xml");
        loco.setId("Tank");
        loco.setDccAddress("3");
        Roster.getDefault().addEntry(loco);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
