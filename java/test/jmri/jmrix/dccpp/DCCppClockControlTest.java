package jmri.jmrix.dccpp;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Timebase;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for the DCCppClockControl class.
 */
public class DCCppClockControlTest {

    private DCCppInterfaceScaffold tc;
    private DCCppSystemConnectionMemo memo;
    private Timebase timebase;

    // DCC-EX expects the time as minutes after midnight, 0 to 1439
    @ParameterizedTest
    @CsvSource({"0, 0, 0", "9, 5, 545", "12, 30, 750", "15, 30, 930", "23, 59, 1439"})
    public void testSetTimeSendsMinutesAfterMidnight(int hour, int minute, int expected) {
        DCCppClockControl clock = new DCCppClockControl(memo);

        clock.setTime(dateAt(hour, minute));

        assertEquals(1, tc.outbound.size(), "one message sent");
        assertEquals(expected, tc.outbound.get(0).getClockMinutesInt());
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 0", "9, 5, 545", "12, 30, 750", "15, 30, 930", "23, 59, 1439"})
    public void testSetRateSendsMinutesAfterMidnight(int hour, int minute, int expected) {
        // set the time first, so that the clock control does not send it
        timebase.setTime(dateAt(hour, minute));
        DCCppClockControl clock = new DCCppClockControl(memo);

        clock.setRate(4);

        assertEquals(1, tc.outbound.size(), "one message sent");
        assertEquals(expected, tc.outbound.get(0).getClockMinutesInt());
    }

    private static Date dateAt(int hour, int minute) {
        return Date.from(LocalDateTime.of(2026, 1, 15, hour, minute).atZone(ZoneId.systemDefault()).toInstant());
    }

    @BeforeEach
    public void setUp() throws JmriException {
        JUnitUtil.setUp();
        tc = new DCCppInterfaceScaffold(new DCCppCommandStation());
        memo = new DCCppSystemConnectionMemo(tc);
        timebase = InstanceManager.getDefault(Timebase.class);
        timebase.setRun(false); // keep the time constant during the test
        timebase.setInternalMaster(true, false);
        timebase.setSynchronize(true, false);
    }

    @AfterEach
    public void tearDown() {
        tc.terminateThreads();
        memo.dispose();
        memo = null;
        tc = null;
        timebase = null;
        JUnitUtil.tearDown();
    }

}
