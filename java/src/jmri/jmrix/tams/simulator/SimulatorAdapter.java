package jmri.jmrix.tams.simulator;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;

import jmri.jmrix.tams.TamsConstants;
import jmri.jmrix.tams.TamsMessage;
import jmri.jmrix.tams.TamsPortController;
import jmri.jmrix.tams.TamsReply;
import jmri.jmrix.tams.TamsSystemConnectionMemo;
import jmri.jmrix.tams.TamsTrafficController;
import jmri.util.ImmediatePipedOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tams simulator.
 * Derived from MRC Simulator
 *
 * @author Bob Jacobsen Copyright (C) 2001, 2002
 * @author Paul Bender, Copyright (C) 2009
 * @author Daniel Boudreau Copyright (C) 2010
 * 
 */
public class SimulatorAdapter extends TamsPortController implements Runnable {

    // private control members
    private volatile Thread sourceThread;

    // streams to share with user class
    private DataOutputStream pout = null; // this is provided to classes who want to write to us
    private DataInputStream pin = null; // this is provided to classes who want data from us

    // internal ends of the pipes
    private DataOutputStream outpipe = null; // feed pin
    private DataInputStream inpipe = null; // feed pout

    public SimulatorAdapter() {
        super(new TamsSystemConnectionMemo());
        addSimulatedTrainsOption();
    }

    /**
     * Told of each message the simulated command station receives, as its
     * bytes, before it is answered; used to drive simulated trains.
     * <p>
     * Simulated trains need these messages; the simulator does not depend on
     * them.
     *
     * @since 5.19.2
     */
    @FunctionalInterface
    public interface MessageListener {

        /**
         * @param message   the bytes received in hexadecimal, separated by
         *                  spaces, such as "78 4C 20 33 2C 36 35 2C 2C 66 0D"
         *                  for the text command "xL 3,65,,f"
         * @param timeNanos when they were received, on the
         *                  {@link System#nanoTime()} scale
         */
        void messageReceived(String message, long timeNanos);
    }

    private final java.util.List<MessageListener> messageListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * @param listener to be told of each message received
     * @since 5.19.2
     */
    public void addMessageListener(MessageListener listener) {
        messageListeners.add(listener);
    }

    /**
     * @param listener to be told no more
     * @since 5.19.2
     */
    public void removeMessageListener(MessageListener listener) {
        messageListeners.remove(listener);
    }

    private void tellListeners(TamsMessage m) {
        if (messageListeners.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < m.getNumDataElements(); i++) {
            text.append(i == 0 ? "" : " ").append(String.format("%02X", m.getElement(i) & 0xFF));
        }
        for (MessageListener l : messageListeners) {
            l.messageReceived(text.toString(), now);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Also stops the simulated command station's thread.
     */
    @Override
    public void dispose() {
        Thread t = sourceThread;
        if (t != null) {
            t.interrupt();
            try {
                t.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            sourceThread = null;
        }
        super.dispose();
    }

    @Override
    public String openPort(String portName, String appName) {
        try {
            PipedOutputStream tempPipeI = new ImmediatePipedOutputStream();
            pout = new DataOutputStream(tempPipeI);
            inpipe = new DataInputStream(new PipedInputStream(tempPipeI));
            PipedOutputStream tempPipeO = new ImmediatePipedOutputStream();
            outpipe = new DataOutputStream(tempPipeO);
            pin = new DataInputStream(new PipedInputStream(tempPipeO));
        } catch (java.io.IOException e) {
            log.error("init (pipe): Exception: {}", e.toString());
        }
        opened = true;
        return null; // indicates OK return
    }

    /**
     * Set up all of the other objects to simulate operation with a Tams command
     * station.
     */
    @Override
    public void configure() {
        TamsTrafficController tc = new TamsTrafficController();
        tc.connectPort(this);
        this.getSystemConnectionMemo().setTamsTrafficController(tc);
        tc.setAdapterMemo(this.getSystemConnectionMemo());

        this.getSystemConnectionMemo().configureManagers();
        //tc.setCabNumber(2);

        // start the simulator
        sourceThread = new Thread(this);
        sourceThread.setName("Tams Simulator");
        sourceThread.setPriority(Thread.MIN_PRIORITY);
        sourceThread.start();
        //tc.startThreads();
    }

    // base class methods for the TamsPortController interface

    @Override
    public DataInputStream getInputStream() {
        if (!opened || pin == null) {
            log.error("getInputStream called before load(), stream not available");
        }
        return pin;
    }

    @Override
    public DataOutputStream getOutputStream() {
        if (!opened || pout == null) {
            log.error("getOutputStream called before load(), stream not available");
        }
        return pout;
    }

    @Override
    public boolean status() {
        return opened;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String[] validBaudRates() {
        log.debug("validBaudRates should not have been invoked");
        return new String[]{};
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int[] validBaudNumbers() {
        return new int[]{};
    }

    @Override
    public String getCurrentBaudRate() {
        return "";
    }

    @Override
    public String getCurrentPortName(){
        return "";
    }

    @Override
    public void run() { // start a new thread
        // This thread has one task. It repeatedly reads from the input pipe
        // and writes an appropriate response to the output pipe. This is the heart
        // of the TAMS command station simulation.
        // report status?
        if (log.isInfoEnabled()) {
            log.info("TAMS Simulator Started");
        }
        while (true) {
            try {
                synchronized (this) {
                    wait(50);
                }
            } catch (InterruptedException e) {
                log.debug("interrupted, ending");
                return;
            }
            TamsMessage m = readMessage();
            TamsReply r;
            if (log.isDebugEnabled()) {
                StringBuilder buf = new StringBuilder();
                if (m != null) {
                    for (int i = 0; i < m.getNumDataElements(); i++) {
                        buf.append(Integer.toHexString(0xFF & m.getElement(i))).append(" ");
                    }
                } else {
                    buf.append("null message buffer");
                }
                log.debug("Tams Simulator Thread received message: {}", buf );
            }
            if (m != null) {
                tellListeners(m);
                //if(m.isReplyExpected()){
                r = generateReply(m);
                writeReply(r);
                //}
                if (log.isDebugEnabled()) {
                    StringBuilder buf = new StringBuilder();
                    for (int i = 0; i < r.getNumDataElements(); i++) {
                        buf.append(Integer.toHexString(0xFF & r.getElement(i))).append(" ");
                    }
                    log.debug("Tams Simulator Thread sent reply: {}", buf );
                }
            }
        }
    }

    // readMessage reads one incoming message from the buffer
    private TamsMessage readMessage() {
        TamsMessage msg = null;
        try {
            if (inpipe.available() > 0) {
                msg = loadChars();
            }
        } catch (java.io.IOException e) {

        }
        return (msg);
    }

    /**
     * Get characters from the input source.
     *
     * @return filled message
     * @throws IOException when presented by the input source.
     */
    private TamsMessage loadChars() throws java.io.IOException {
        int nchars;
        byte[] rcvBuffer = new byte[32];

        nchars = inpipe.read(rcvBuffer, 0, 32);
        //log.debug("new message received");
        TamsMessage msg = new TamsMessage(nchars);

        for (int i = 0; i < nchars; i++) {
            msg.setElement(i, rcvBuffer[i] & 0xFF);
        }
        return msg;
    }

    // generateReply is the heart of the simulation.  It translates an 
    // incoming TamsMessage into an outgoing TamsReply.
    private TamsReply generateReply(TamsMessage m) {
        if (m.getNumDataElements() >= 2 && (m.getElement(0) & 0xFF) == TamsConstants.LEADINGX) {
            return binaryReply(m.getElement(1) & 0xFF);
        }
        TamsReply reply = new TamsReply();
        int i = 0;
        log.debug("Rec {}", m.toString());
        if (m.toString().startsWith("xY")) {
            reply.setElement(i++, 0x00);
        } else if (m.toString().startsWith("xSR")) {
            reply.setElement(i++, 0x53);
            reply.setElement(i++, 0x52);
            reply.setElement(i++, 0x20);
            reply.setElement(i++, m.getElement(3));
        } else if (m.getElement(0) == 0x99) {// && m.getElement(1)==0x53 && m.getElement(2)=0x52 && m.getElement(3)==0x30){
            reply.setElement(i++, 0x55);
            reply.setElement(i++, 0x55);
            reply.setElement(i++, 0xAA);
            reply.setElement(i++, 0xAA);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
            reply.setElement(i++, 0x00);
        }
        reply.setElement(i++, 0x0d);
        reply.setElement(i++, 0x5d);
        return reply;
    }

    /** Whether the simulated command station's track power is on. */
    private volatile boolean powerOn = true;

    /**
     * The reply to a P50Xb binary command (0x58, then the command byte), as
     * the command set gives it: binary bytes only, with no text prompt, as
     * JMRI reads a binary reply by its expected length.
     * <ul>
     * <li>XStatus: one byte, 0x08 while the power is on;</li>
     * <li>XPwrOn and XPwrOff: 0x00 (OK);</li>
     * <li>XEvtLok: 0x80, no loco events;</li>
     * <li>XEvtTrn: 0x00, no turnout events;</li>
     * <li>XEvtSen: 0x00, no sensor events;</li>
     * <li>anything else: 0x00.</li>
     * </ul>
     *
     * @param command the command byte
     * @return the reply
     */
    private TamsReply binaryReply(int command) {
        TamsReply reply = new TamsReply();
        switch (command) {
            case TamsConstants.XSTATUS:
                reply.setElement(0, powerOn ? 0x08 : 0x00);
                break;
            case TamsConstants.XPWRON:
                powerOn = true;
                reply.setElement(0, 0x00);
                break;
            case TamsConstants.XPWROFF:
                powerOn = false;
                reply.setElement(0, 0x00);
                break;
            case TamsConstants.XEVTLOK:
                reply.setElement(0, TamsConstants.EOM80);
                break;
            default:
                reply.setElement(0, 0x00);
                break;
        }
        return reply;
    }

    private void writeReply(TamsReply r) {
        if (r == null) {
            return;
        }
        for (int i = 0; i < r.getNumDataElements(); i++) {
            try {
                outpipe.writeByte((byte) r.getElement(i));
            } catch (java.io.IOException ex) {
            }
        }
        try {
            outpipe.flush();
        } catch (java.io.IOException ex) {
        }
    }

    private static final Logger log = LoggerFactory
            .getLogger(SimulatorAdapter.class);

}
