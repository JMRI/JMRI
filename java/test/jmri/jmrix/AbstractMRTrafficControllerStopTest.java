package jmri.jmrix;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

import jmri.InstanceManager;
import jmri.ShutDownManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.MockShutDownManager;

import org.junit.jupiter.api.*;

/**
 * Tests that closing a connection while its receive thread is reading is
 * taken as the stop, not reported as a receive error.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class AbstractMRTrafficControllerStopTest {

    private AbstractMRTrafficController tc;
    private AbstractPortControllerScaffold port;
    private TestShutDownManager shutDownManager;
    private int recoveries;

    /**
     * Lets a test say the application is shutting down.
     */
    private static class TestShutDownManager extends MockShutDownManager {

        void startShuttingDown() {
            setShuttingDown(true);
        }
    }

    /**
     * A stream whose port has been closed: every read is the end of the
     * stream, as jSerialComm gives once it has closed the port.
     */
    private static class ClosedStream extends InputStream {

        @Override
        public int read() {
            return -1;
        }
    }

    /**
     * The connection is closed on another thread while the receive loop is
     * reading, and the read then fails: nothing is logged, and no receive
     * error is recorded.
     */
    @Test
    public void testReadFailingAsTheConnectionClosesIsNotAnError() {
        tc.controller = port;
        tc.istream = new DataInputStream(new InputStream() {
            @Override
            public int read() throws IOException {
                tc.disconnectPort(port);
                throw new IOException("Stream closed");
            }
        });
        tc.receiveLoop();
        Assertions.assertFalse(tc.rcvException, "no receive error");
    }

    /**
     * As the application exits, the port is closed under the receive loop
     * (jSerialComm closes every open serial port in a JVM shutdown hook) and
     * the read finds the end of the stream: nothing is logged, no receive
     * error is recorded, and the connection is not opened again.
     */
    @Test
    public void testEndOfStreamWhileShuttingDownIsNotAnError() {
        shutDownManager.startShuttingDown();
        tc.controller = port;
        tc.istream = new DataInputStream(new ClosedStream());
        tc.receiveLoop();
        Assertions.assertFalse(tc.rcvException, "no receive error");
        Assertions.assertEquals(0, recoveries, "the connection is not opened again");
    }

    /**
     * The end of the stream while the application is running, eg. a USB
     * adapter unplugged, is still reported and recovered from.
     */
    @Test
    public void testEndOfStreamWhileRunningIsReportedAndRecovered() {
        tc.controller = port;
        tc.istream = new DataInputStream(new ClosedStream());
        tc.receiveLoop();
        Assertions.assertTrue(tc.rcvException, "receive error recorded");
        Assertions.assertEquals(1, recoveries, "recovery started");
        JUnitAppender.assertErrorMessageStartsWith("run: Exception: java.io.IOException: Connection not terminated normally");
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        shutDownManager = new TestShutDownManager();
        InstanceManager.setDefault(ShutDownManager.class, shutDownManager);
        recoveries = 0;
        port = new AbstractPortControllerScaffold(new InternalSystemConnectionMemo()) {
            @Override
            public void recover() {
                recoveries++;
            }
        };
        tc = new AbstractMRTrafficController() {
            @Override
            protected void forwardMessage(AbstractMRListener client, AbstractMRMessage m) {
            }

            @Override
            protected AbstractMRMessage pollMessage() {
                return null;
            }

            @Override
            protected AbstractMRListener pollReplyHandler() {
                return null;
            }

            @Override
            protected AbstractMRMessage enterProgMode() {
                return null;
            }

            @Override
            protected AbstractMRMessage enterNormalMode() {
                return null;
            }

            @Override
            protected void forwardReply(AbstractMRListener client, AbstractMRReply m) {
            }

            @Override
            protected AbstractMRReply newReply() {
                return new AbstractMRReply() {
                    @Override
                    protected int skipPrefix(int index) {
                        return index;
                    }
                };
            }

            @Override
            protected boolean endOfMessage(AbstractMRReply r) {
                return true;
            }
        };
    }

    @AfterEach
    public void tearDown() {
        shutDownManager.resetShuttingDown();
        tc.terminateThreads();
        port.dispose();
        JUnitUtil.tearDown();
    }

}
