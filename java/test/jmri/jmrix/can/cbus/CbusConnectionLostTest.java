package jmri.jmrix.can.cbus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import jmri.*;
import jmri.jmrix.can.adapters.gridconnect.net.MergNetworkDriverAdapter;
import jmri.util.*;

import org.junit.jupiter.api.*;

/**
 * The network connection to a CBUS layout is lost for a few seconds and comes
 * back; the command station goes on without JMRI, with its sessions.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@Timeout(60)
public class CbusConnectionLostTest {

    private ServerSocket server;
    private volatile Socket gateway;
    private volatile int connected;
    private volatile boolean refuse;
    private final List<String> received = new CopyOnWriteArrayList<>();
    private MergNetworkDriverAdapter adapter;
    private DccThrottle throttle;

    private void serve() {
        try {
            while (true) {
                Socket s = server.accept();
                if (refuse) {
                    s.close();
                    continue;
                }
                gateway = s;
                connected++;
                Thread t = new Thread(() -> read(s), "gateway read");
                t.setDaemon(true);
                t.start();
            }
        } catch (IOException e) {
            // closed at the end of the test
        }
    }

    private void read(Socket s) {
        try {
            StringBuilder b = new StringBuilder();
            int c;
            while ((c = s.getInputStream().read()) >= 0) {
                b.append((char) c);
                if (c == ';') {
                    String data = b.substring(b.indexOf("N") + 1, b.length() - 1);
                    b.setLength(0);
                    received.add(data);
                    if (data.equals("2201")) { // asked about session 1, which has gone on running
                        s.getOutputStream().write(":SB060NE1010003C0000000;".getBytes(StandardCharsets.US_ASCII));
                    }
                    if (data.startsWith("40")) { // a session for loco 3, given as session 1
                        s.getOutputStream().write(":SB060NE101000380000000;".getBytes(StandardCharsets.US_ASCII));
                    }
                }
            }
        } catch (IOException e) {
            // lost
        }
    }

    /** Lost, something is done meanwhile, and back again. */
    private void lose(Runnable meanwhile) throws Exception {
        int before = connected;
        refuse = true;
        gateway.close();
        JUnitUtil.waitFor(1500);
        received.clear();
        meanwhile.run();
        JUnitUtil.waitFor(500);
        refuse = false;
        JUnitUtil.waitFor(() -> connected > before, "connected again");
        JUnitUtil.waitFor(1500);
    }

    private boolean stopReceived() {
        return received.stream().anyMatch(x -> x.equals("470180") || x.equals("470181"));
    }

    private static boolean within(int ms, java.util.function.BooleanSupplier c) {
        long end = System.nanoTime() + ms * 1000000L;
        while (System.nanoTime() < end && !c.getAsBoolean()) {
            JUnitUtil.waitFor(20);
        }
        return c.getAsBoolean();
    }

    /** The loco runs; its driver stops it while the connection is down. */
    @Test
    public void testStopAskedForMeanwhileReachesTheLoco() throws Exception {
        lose(() -> ThreadingUtil.runOnLayout(() -> throttle.setSpeedSetting(0.0f)));
        assertTrue(within(5000, this::stopReceived), "stop sent once connected; the layout received " + received);
    }

    /** What was set last is all that is sent, not what was set before it. */
    @Test
    public void testNoOldSpeedIsSentLate() throws Exception {
        lose(() -> ThreadingUtil.runOnLayout(() -> {
            throttle.setSpeedSetting(0.9f);
            throttle.setSpeedSetting(0.2f);
        }));
        assertTrue(within(5000, () -> received.contains("47019A")), "present speed sent; received " + received);
        assertEquals(1, received.stream().filter(x -> x.startsWith("47")).count(), "and no other; received " + received);
    }

    /** A detector may have changed meanwhile: it is asked. */
    @Test
    public void testSensorsAndTurnoutsAreAskedAgain() throws Exception {
        adapter.getSystemConnectionMemo().get(SensorManager.class).provideSensor("MS+N1E1");
        adapter.getSystemConnectionMemo().get(TurnoutManager.class).provideTurnout("MT+N1E2");
        lose(() -> { });
        assertTrue(within(5000, () -> received.contains("9200010002")), "Turnout asked for its state; received " + received);
        assertEquals(List.of("9200010001", "9200010002"),
                received.stream().filter(x -> x.startsWith("92")).distinct().collect(Collectors.toList()), "Sensor first");
    }

    @BeforeEach
    public void setUp() throws Exception {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initRosterConfigManager();
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::serve, "gateway");
        t.setDaemon(true);
        t.start();
        adapter = new MergNetworkDriverAdapter();
        adapter.setOptionState("Protocol", "MERG CBUS");
        adapter.connect("127.0.0.1", server.getLocalPort());
        adapter.configure();
        adapter.getSystemConnectionMemo().get(ThrottleManager.class).requestThrottle(new DccLocoAddress(3, false),
                new ThrottleListener() {
            @Override
            public void notifyThrottleFound(DccThrottle found) {
                throttle = found;
            }

            @Override
            public void notifyFailedThrottleRequest(LocoAddress a, String reason) {
                throw new IllegalStateException(reason);
            }

            @Override
            public void notifyDecisionRequired(LocoAddress a, DecisionType question) {
                throw new IllegalStateException(question.toString());
            }
        }, false);
        JUnitUtil.waitFor(() -> throttle != null, "throttle");
        ThreadingUtil.runOnLayout(() -> throttle.setSpeedSetting(0.5f));
        JUnitUtil.waitFor(() -> received.stream().anyMatch(x -> x.startsWith("4701")), "speed sent");
    }

    @AfterEach
    public void tearDown() throws Exception {
        adapter.setReconnectMaxAttempts(0);
        refuse = true;
        gateway.close();
        server.close();
        JUnitUtil.waitFor(1500);
        adapter.getSystemConnectionMemo().getTrafficController().terminateThreads();
        adapter.getSystemConnectionMemo().dispose();
        JUnitAppender.clearBacklog(); // the lost connection is reported
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
