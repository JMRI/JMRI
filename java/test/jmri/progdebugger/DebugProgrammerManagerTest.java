package jmri.progdebugger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import jmri.*;

import org.junit.jupiter.api.*;

/**
 * Test the DebugProgrammerManager class.
 *
 * @author Bob Jacobsen Copyright 2002
 */
public class DebugProgrammerManagerTest {

    /**
     * Service mode request returns a programmer
     */
    @Test
    public void testServiceModeRequest() {
        InstanceManager.setDefault(GlobalProgrammerManager.class,
                new DebugProgrammerManager());
        Programmer p = InstanceManager.getDefault(jmri.GlobalProgrammerManager.class)
                .getGlobalProgrammer();
        assertNotNull( p, "got service mode");
        assertInstanceOf(ProgDebugger.ProgDebuggerConfigurator.class,
            p.getConfigurator(), "correct type");
    }

    /**
     * Any service mode request gets the same object
     */
    @Test
    public void testServiceModeUnique() {
        InstanceManager.setDefault(GlobalProgrammerManager.class,
                new DebugProgrammerManager());
        Programmer p = InstanceManager.getDefault(jmri.GlobalProgrammerManager.class)
                .getGlobalProgrammer();
        assertSame( InstanceManager.getDefault( GlobalProgrammerManager.class).getGlobalProgrammer(),
            p, "same service mode programmer");
    }

    /**
     * ops mode request returns a programmer
     */
    @Test
    public void testOpsModeRequest() {
        InstanceManager.store(new DebugProgrammerManager(), AddressedProgrammerManager.class);
        Programmer p = InstanceManager.getDefault( AddressedProgrammerManager.class)
                .getAddressedProgrammer(true, 777);
        assertNotNull( p, "got ops mode");
        assertInstanceOf(ProgDebugger.ProgDebuggerConfigurator.class,
            p.getConfigurator(), "correct type");
    }

    /**
     * Any identical ops mode request gets the same object
     */
    @Test
    public void testOpsModeUnique() {
        InstanceManager.store(new DebugProgrammerManager(), AddressedProgrammerManager.class);
        Programmer p = InstanceManager.getDefault( AddressedProgrammerManager.class)
                .getAddressedProgrammer(true, 777);
        assertSame( InstanceManager.getDefault( AddressedProgrammerManager.class)
            .getAddressedProgrammer(true, 777), p, "same ops mode programmer");
    }

    /**
     * Any identical ops mode request gets the same object
     */
    @Test
    public void testOpsModeDistinct() {
        InstanceManager.store(new DebugProgrammerManager(), AddressedProgrammerManager.class);
        Programmer p = InstanceManager.getDefault(jmri.AddressedProgrammerManager.class)
                .getAddressedProgrammer(true, 777);
        assertNotSame( InstanceManager.getDefault(AddressedProgrammerManager.class)
            .getAddressedProgrammer(true, 888), p, "different ops mode programmer");
        assertSame( InstanceManager.getDefault( AddressedProgrammerManager.class)
            .getAddressedProgrammer(true, 777), p, "same ops mode programmer");
    }

    @Test
    public void testAddressedWritesTold() throws ProgrammerException {
        DebugProgrammerManager m = new DebugProgrammerManager();
        java.util.List<String> told = new java.util.ArrayList<>();
        DebugProgrammerManager.AddressedWriteListener l = (longAddress, address, cv, value) ->
                told.add(longAddress + " " + address + " " + cv + " " + value);
        m.addAddressedWriteListener(l);
        m.getAddressedProgrammer(false, 3).writeCV("19", 10, null);
        m.getAddressedProgrammer(true, 1234).writeCV("3", 5, null);
        m.getGlobalProgrammer().writeCV("19", 7, null); // service mode: not on the main
        m.removeAddressedWriteListener(l);
        m.getAddressedProgrammer(false, 3).writeCV("19", 0, null);
        assertEquals(java.util.List.of("false 3 19 10", "true 1234 3 5"), told);
    }

    @BeforeEach
    public void setUp() {
        jmri.util.JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown(){
        jmri.util.JUnitUtil.tearDown();
    }

}
