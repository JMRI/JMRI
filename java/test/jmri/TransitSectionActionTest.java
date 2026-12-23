package jmri;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for TransitSectionAction class.
 *
 * @author Bob Jacobsen Copyright (C) 2017
 * @author Paul Bender Copyright (C) 2016
 **/
public class TransitSectionActionTest {

    @Test
    public void testShortConstructor(){
        TransitSectionAction t = new TransitSectionAction(2,3);
        Assertions.assertNotNull(t, "Constructor" );
        assertEquals(2, t.getWhenCode() );
        assertEquals(3, t.getWhatCode() );

        // check defaults
        assertEquals(-1, t.getDataWhen());
        assertEquals(-1, t.getDataWhat1());
        assertEquals(-1, t.getDataWhat2());
        assertEquals("", t.getStringWhen());
        assertEquals("", t.getStringWhat());
    }

    @Test
    public void testLongConstructor(){
        TransitSectionAction t = new TransitSectionAction(4,5,6,7,8,"a","b");
        Assertions.assertNotNull(t, "Constructor");
        assertEquals(4, t.getWhenCode());
        assertEquals(5, t.getWhatCode());

        assertEquals(6, t.getDataWhen());
        assertEquals(7, t.getDataWhat1());
        assertEquals(8, t.getDataWhat2());
        assertEquals("a", t.getStringWhen());
        assertEquals("b", t.getStringWhat());
    }

    @Test
    public void testCopyHasTheSameDataAndIsItsOwn() {
        TransitSectionAction t = new TransitSectionAction(4, 5, 6, 7, 8, "a", "b", "c");
        t.setDataWhat1Float(1.5f);
        t.setDataWhat2Float(2.5f);
        t.setWaitingForBlock(true);

        TransitSectionAction copy = new TransitSectionAction(t);
        assertEquals(4, copy.getWhenCode());
        assertEquals(5, copy.getWhatCode());
        assertEquals(6, copy.getDataWhen());
        assertEquals(7, copy.getDataWhat1());
        assertEquals(8, copy.getDataWhat2());
        assertEquals(1.5f, copy.getDataWhat1Float());
        assertEquals(2.5f, copy.getDataWhat2Float());
        assertEquals("a", copy.getStringWhen());
        assertEquals("b", copy.getStringWhat());
        assertEquals("c", copy.getStringWhat2());
        Assertions.assertFalse(copy.getWaitingForBlock(), "none of the other's state from a running train");

        copy.setStringWhat("changed");
        copy.setDataWhat1(70);
        assertEquals("b", t.getStringWhat(), "a change to the copy leaves the original alone");
        assertEquals(7, t.getDataWhat1());
    }

    @Test
    public void testWhenCodeDataIndependent(){
        TransitSectionAction t = new TransitSectionAction(11,12,13,14,15,"A","B");

        assertEquals(11, t.getWhenCode());
        assertEquals(13, t.getDataWhen());

        t.setWhenCode(21);

        assertEquals(21, t.getWhenCode());
        assertEquals(13, t.getDataWhen());

        t.setDataWhen(32);

        assertEquals(21, t.getWhenCode());
        assertEquals(32, t.getDataWhen());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();

        JUnitUtil.initDefaultUserMessagePreferences();
   }

    @AfterEach
    public void tearDown(){
        JUnitUtil.tearDown();
    }

}
