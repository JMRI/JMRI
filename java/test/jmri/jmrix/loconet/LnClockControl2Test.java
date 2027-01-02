package jmri.jmrix.loconet;

import java.util.Date;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for LnClockControlTest class.
 *
 * @author Bob Jacobsen (c) 2025
 **/
public class LnClockControl2Test {

    private LnClockControl ldt;
    private Date time;

    private LocoNetInterfaceScaffold lnis;
    private LocoNetSystemConnectionMemo memo;
    private SlotManager slotmanager;

    @Test
    public void testCheckStartValues(){
        assertEquals(1.0, ldt.getRate(), "initial rate");
        // the date depends on the fast clock, the time should always be midnight
        assertTrue(time.toString().matches(".* 00:00:00 .*"), "starts at 00:00:00");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initConfigureManager();
        JUnitUtil.initMemoryManager();

        // prepare an interface
        lnis = new LocoNetInterfaceScaffold();
        slotmanager = new SlotManager(lnis);
        memo = new LocoNetSystemConnectionMemo(lnis, slotmanager);
        lnis.setSystemConnectionMemo(memo);
        slotmanager.setCommandStationType(LnCommandStationType.COMMAND_STATION_DCS050);

        ldt = new LnClockControl(memo);
        time = ldt.getTime();
    }

    @AfterEach
    public void tearDown(){
        memo.dispose();
        lnis = null;

        JUnitUtil.tearDown();
    }

}
