package jmri.jmrix.tmcc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.*;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * JUnit tests for the SerialTrafficController class.
 *
 * @author Bob Jacobsen Copyright 2007
 */
public class SerialTrafficControllerTest extends jmri.jmrix.AbstractMRTrafficControllerTest {

    @Test
    public void testAddListener() {
        SerialTrafficController _tc = (SerialTrafficController) tc;
        SerialListenerScaffold sls = new SerialListenerScaffold();

        _tc.addSerialListener(sls);
    }

    @Test
    @Disabled("this test is disabled until the threading can be worked out")
    public void testSendOK() throws IOException {
        c = new SerialTrafficController(scm) {
            // skip timeout message
            @Override
            protected void handleTimeout(jmri.jmrix.AbstractMRMessage msg, jmri.jmrix.AbstractMRListener l) {
            }

            @Override
            public void receiveLoop() {
            }

            @Override
            protected void portWarn(Exception e) {
            }
        };
        scm.setTrafficController(c);

        // connect to iostream via port controller
        SerialPortControllerScaffold p = new SerialPortControllerScaffold();
        c.connectPort(p);

        // object to receive reply
        SerialListener l = new SerialListenerScaffold();
        c.addSerialListener(l);

        // send a message
        SerialMessage m = new SerialMessage();
        m.setOpCode(0xFE);
        m.setElement(1, 0x21);
        m.setElement(2, 0x44);
        c.sendSerialMessage(m, l);

        assertEquals( 3, tostream.available(), "total length ");
        assertEquals( 0xFE, 0xFF & tostream.readByte(), "Byte 0");
        assertEquals( 0x21, 0xFF & tostream.readByte(), "Byte 1");
        assertEquals( 0x44, 0xFF & tostream.readByte(), "Byte 2");
        assertEquals( 0, tostream.available(), "remaining ");

        assertSame( m, rcvdMsg );
    }

    @Test
    public void testRcvReplyOK() throws IOException {
        c = new SerialTrafficController(scm) {
            // skip timeout message
            @Override
            protected void handleTimeout(jmri.jmrix.AbstractMRMessage msg, jmri.jmrix.AbstractMRListener l) {
            }

            @Override
            public void receiveLoop() {
            }

            @Override
            protected void portWarn(Exception e) {
            }

            @Override
            protected void unexpectedReplyStateError(int State, String msgString) {
            }

        };
        scm.setTrafficController(c);

        // connect to iostream via port controller
        SerialPortControllerScaffold p = new SerialPortControllerScaffold();
        c.connectPort(p);

        // object to receive reply
        SerialListener l = new SerialListenerScaffold();
        c.addSerialListener(l);

        // send a message
        SerialMessage m = new SerialMessage();
        m.setOpCode(0xFE);
        m.setElement(1, '1');
        m.setElement(2, '2');
        c.sendSerialMessage(m, l);
            // that's already tested, so don't do it here.

        // now send reply
        tistream.write(0xFE);
        tistream.write(0x0d);
        tistream.write(0x02);

        // wait for state transition
        JUnitUtil.waitFor(100);

        // drive the mechanism
        long before = System.nanoTime();
        c.handleOneIncomingReply();
        long after = System.nanoTime();
        JUnitUtil.waitFor(() -> {
            return rcvdReply != null;
        }, "reply received");
        assertEquals( 0xFE, rcvdReply.getOpCode() & 0xFF, "first char of reply ");
        assertEquals( 3, rcvdReply.getNumDataElements(), "length of reply ");
        assertTrue( rcvdReply.hasReceivedTime(), "received time recorded");
        assertTrue( rcvdReply.getReceivedTime() >= before && rcvdReply.getReceivedTime() <= after,
                "stamped when read, by the receiving thread");
        c.terminateThreads();
    }

    @Test
    public void testRcvReplyShort() throws IOException {
        c = new SerialTrafficController(scm) {
            // skip timeout message
            @Override
            protected void handleTimeout(jmri.jmrix.AbstractMRMessage msg, jmri.jmrix.AbstractMRListener l) {
            }

            @Override
            public void receiveLoop() {
            }

            @Override
            protected void portWarn(Exception e) {
            }

            @Override
            protected void unexpectedReplyStateError(int State, String msgString) {
            }
            
        };
        scm.setTrafficController(c);

        // connect to iostream via port controller
        SerialPortControllerScaffold p = new SerialPortControllerScaffold();
        c.connectPort(p);

        // object to receive reply
        SerialListener l = new SerialListenerScaffold();
        c.addSerialListener(l);

        // send a message
        SerialMessage m = new SerialMessage();
        m.setOpCode(0xFE);
        m.setElement(1, '1');
        m.setElement(2, '2');
        c.sendSerialMessage(m, l);
            // that's already tested, so don't do it here.

        // now send reply
        tistream.write(0xF0);

        // wait for state transition
        JUnitUtil.waitFor(100);

        // drive the mechanism
        c.handleOneIncomingReply();
        JUnitUtil.waitFor(() -> {
            return rcvdReply != null;
        }, "reply received");
        assertEquals( 0xF0, rcvdReply.getOpCode() & 0xFF, "first char of reply ");
        assertEquals( 1, rcvdReply.getNumDataElements(), "length of reply ");
        jmri.util.JUnitAppender.assertWarnMessage("return short message as 1st byte is 240");
        c.terminateThreads();
    }

    @Test
    public void testClosingWhileSendingIsNotAWarning() throws IOException {
        java.util.concurrent.atomic.AtomicReference<Thread> sending = new java.util.concurrent.atomic.AtomicReference<>();
        ClosingTrafficController closing = new ClosingTrafficController(scm);
        c = closing;
        scm.setTrafficController(c);
        // the connection is told to close, as terminateThreads() does, while the first byte of a message is sent
        c.connectPort(new SerialPortControllerScaffold() {
            @Override
            public DataOutputStream getOutputStream() {
                return new DataOutputStream(new OutputStream() {
                    @Override
                    public void write(int b) {
                        if (sending.compareAndSet(null, Thread.currentThread())) {
                            closing.closeWhileSending();
                        }
                    }
                });
            }
        });

        SerialMessage m = new SerialMessage();
        m.setOpCode(0xFE);
        m.setElement(1, 0x01);
        m.setElement(2, 0xE0);
        c.sendSerialMessage(m, null);

        JUnitUtil.waitFor(() -> sending.get() != null, "message started");
        JUnitUtil.waitThreadTerminated(sending.get());
        // JUnitUtil.tearDown() fails the test if "char send wait interrupted" was logged
    }

    // a traffic controller told to close, as terminateThreads() does, on the thread that is sending
    private static class ClosingTrafficController extends SerialTrafficController {

        ClosingTrafficController(TmccSystemConnectionMemo memo) {
            super(memo);
        }

        @Override
        public void receiveLoop() {
        }

        void closeWhileSending() {
            threadStopRequest = true;
            Thread.currentThread().interrupt();
        }
    }

    // internal class to simulate a Listener
    private class SerialListenerScaffold implements jmri.jmrix.tmcc.SerialListener {

        protected SerialListenerScaffold() {
            rcvdReply = null;
            rcvdMsg = null;
        }

        @Override
        public void message(SerialMessage m) {
            rcvdMsg = m;
        }

        @Override
        public void reply(SerialReply r) {
            rcvdReply = r;
        }
    }
    private SerialReply rcvdReply;
    private SerialMessage rcvdMsg;

    // internal class to simulate a PortController
    private class SerialPortControllerScaffold extends SerialPortController {

        SerialPortControllerScaffold() throws java.io.IOException {
            super(scm);
            PipedInputStream tempPipe;
            tempPipe = new PipedInputStream();
            tostream = new DataInputStream(tempPipe);
            ostream = new DataOutputStream(new PipedOutputStream(tempPipe));
            tempPipe = new PipedInputStream();
            istream = new DataInputStream(tempPipe);
            tistream = new DataOutputStream(new PipedOutputStream(tempPipe));
        }

        @Override
        public java.util.Vector<String> getPortNames() {
            return null;
        }

        @Override
        public String openPort(String portName, String appName) {
            return null;
        }

        @Override
        public void configure() {
        }

        @Override
        public String[] validBaudRates() {
            return new String[] {};
        }

        //@Override
        @Override
        public int[] validBaudNumbers() {
            return new int[] {};
        }

        // returns the InputStream from the port
        @Override
        public DataInputStream getInputStream() {
            return istream;
        }

        // returns the outputStream to the port
        @Override
        public DataOutputStream getOutputStream() {
            return ostream;
        }

        // check that this object is ready to operate
        @Override
        public boolean status() {
            return true;
        }
    }

    private DataOutputStream ostream;  // Traffic controller writes to this
    private DataInputStream tostream;  // so we can read it from this

    private DataOutputStream tistream; // Tests write to this
    private DataInputStream istream;   // so the traffic controller can read from this

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        scm = new TmccSystemConnectionMemo("T", "TMCC Test"); // use a common memo to prevent T2, T3 unconnected instances
        tc = new SerialTrafficController(scm); // TrafficController for tests in super (AbstractMRTrafficControllerTest)
        c = null;
    }

    private SerialTrafficController c; // TrafficController for tests in this class
    private TmccSystemConnectionMemo scm = null;

    @AfterEach
    @Override
    public void tearDown() {
        if (c != null) { 
            c.terminateThreads();
        }
        scm.dispose();
        JUnitUtil.clearShutDownManager(); // put in place because AbstractMRTrafficController implementing subclass was not terminated properly
        JUnitUtil.tearDown();
    }

    // private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SerialTrafficControllerTest.class);

}
