package jmri.jmris;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.TimebaseRateException;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for what AbstractTimeServer passes on to its client.
 */
public class AbstractTimeServerTest {

    private final List<String> sent = new ArrayList<>();
    private AbstractTimeServer server;
    private Timebase clock;

    @Test
    public void testClientHearsClockStopStartAndRate() throws TimebaseRateException {
        clock.setRun(true);
        server.listenToTimebase(true);
        clock.setRun(false);
        assertEquals(List.of("status"), sent, "told the clock stopped");
        clock.setRun(true);
        clock.userSetRate(4.0);
        assertEquals(List.of("status", "status", "rate"), sent, "told the clock started and the new rate");
    }

    @Test
    public void testNothingSentAfterListeningStops() throws TimebaseRateException {
        server.listenToTimebase(true);
        server.listenToTimebase(false);
        clock.setRun(!clock.getRun());
        clock.userSetRate(3.0);
        assertEquals(List.of(), sent);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        clock = InstanceManager.getDefault(Timebase.class);
        server = new AbstractTimeServer(clock) {
            @Override
            public void sendTime() {
                sent.add("time");
            }

            @Override
            public void sendRate() {
                sent.add("rate");
            }

            @Override
            public void sendStatus() {
                sent.add("status");
            }

            @Override
            public void sendErrorStatus() {
            }

            @Override
            public void parseTime(String statusString) {
            }

            @Override
            public void parseRate(String statusString) {
            }
        };
    }

    @AfterEach
    public void tearDown() {
        server.dispose();
        clock.setRun(false);
        JUnitUtil.tearDown();
    }
}
