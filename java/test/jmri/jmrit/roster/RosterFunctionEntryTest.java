package jmri.jmrit.roster;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumSet;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for RosterFunctionEntry's roles.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterFunctionEntryTest {

    @Test
    public void testRolesCopiedAndCompared() {
        RosterFunctionEntry e = new RosterFunctionEntry(4);
        e.setRoles(EnumSet.of(FunctionRole.BRAKE, FunctionRole.SHUNTING));
        assertEquals(EnumSet.of(FunctionRole.BRAKE), e.getRoles(), "shunting is the roster entry's, not kept here");

        RosterFunctionEntry copy = new RosterFunctionEntry(e);
        assertEquals(e, copy, "a copy has the roles");
        assertEquals(e.hashCode(), copy.hashCode());
        assertEquals(EnumSet.of(FunctionRole.BRAKE), new RosterFunctionEntry(5, e).getRoles(), "moved to another number too");

        copy.setRoles(EnumSet.of(FunctionRole.LOAD));
        assertNotEquals(e, copy, "entries with other roles differ");
        assertEquals(EnumSet.of(FunctionRole.BRAKE), e.getRoles(), "the copy is its own");
        assertThrows(UnsupportedOperationException.class, () -> e.getRoles().add(FunctionRole.LOAD));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
