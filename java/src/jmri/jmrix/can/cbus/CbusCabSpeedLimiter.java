package jmri.jmrix.can.cbus;

import java.awt.GraphicsEnvironment;
import java.beans.PropertyChangeListener;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.DccLocoAddress;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.ShutDownManager;
import jmri.ShutDownTask;
import jmri.ThrottleManager;
import jmri.ThrottleSpeedLimiter;
import jmri.implementation.AbstractShutDownTask;
import jmri.jmrix.AbstractThrottle;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.jmrix.can.CanFrame;
import jmri.jmrix.can.CanListener;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficController;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJOptionPane;

/**
 * Keeps the locos that CBUS cabs drive to their speed limits, as JMRI's own
 * throttles keep to them (see {@link ThrottleSpeedLimits}).
 * <p>
 * It follows each session on the bus. When a cab drives a loco faster than its
 * limit for the way it is going, JMRI takes a session on it, shared with the
 * cab or stolen from it as chosen, and sends the limit. It lets the loco go once
 * no limit applies to it. A loco within its limit stays its driver's.
 * <ul>
 * <li>It never sends more than the cab last asked for, and never starts a loco
 * that stands. One that has been without track power counts as standing until
 * its cab next sends a speed.</li>
 * <li>It sends no function commands, and speeds in the session's own speed
 * steps.</li>
 * <li>A shared loco whose limit is raised or lifted is taken back up to the
 * speed its cab asks for in steps, full speed in 10 seconds, but only while the
 * cab is heard.</li>
 * <li>A stolen loco has no driver but JMRI: it is slowed as its limit falls,
 * never speeded up, and is stopped before it is let go.</li>
 * <li>Where a session is refused, or a cab steals it back, JMRI keeps out until
 * the limit is lifted.</li>
 * <li>A loco that JMRI has a throttle for as well isn't taken, or is left to
 * that throttle if it had been: the limit is sent for each command of a cab
 * above it, and the throttle does the rest.</li>
 * <li>Where a cab's command crosses one of JMRI's on the bus, JMRI's may be the
 * later one to reach the command station, so what the cab asked is sent after
 * it: a stop most of all.</li>
 * </ul>
 * There is one only for a connection where this is chosen: see
 * {@link #setMode}. All of it runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class CbusCabSpeedLimiter implements CanListener, Disposable {

    /** What JMRI does about a cab's loco above its limit. */
    public enum Mode {
        /** Nothing. */
        OFF,
        /** Share the loco with its cab. */
        SHARE,
        /** Take the loco from its cab. */
        STEAL
    }

    /** How JMRI stands to a loco. */
    private enum Hold {
        /** The cab's alone. */
        NONE,
        /** JMRI has asked for a session, and waits. */
        ASKING,
        /** Shared with a cab. */
        SHARED,
        /** JMRI's alone: stolen, or left running by its cab. */
        ALONE,
        /** Refused, or stolen back: left until the limit is lifted. */
        KEPT_OUT
    }

    /** Who has asked for a session. */
    private enum Asker {
        /** This. */
        LIMITER,
        /** One of JMRI's throttles. */
        THROTTLE,
        /** A cab on the bus. */
        CAB
    }

    /** A request for a session on a loco, not answered yet. */
    private static final class Request {
        final Asker asker;
        /** To share or steal a session, not for a new one. */
        final boolean forTaken;
        final long nanos = System.nanoTime();

        Request(Asker asker, boolean forTaken) {
            this.asker = asker;
            this.forTaken = forTaken;
        }
    }

    private static final class Loco {

        final DccLocoAddress address;
        int session = -1;
        int stepMode = CbusConstants.CBUS_SS_128;
        /** The speed last sent by anyone, as a throttle setting. */
        float running = 0;
        /** The speed a cab last asked for. */
        float asked = 0;
        boolean forward = true;
        /** When each cab was last heard on it, by CAN ID. */
        final Map<Integer, Long> cabs = new HashMap<>();
        Hold hold = Hold.NONE;
        /** Requests not answered yet, oldest first: the command station answers them in that order. */
        final Deque<Request> requests = new ArrayDeque<>();
        /** Its cabs have lost it. */
        boolean stolen = false;
        /** When JMRI last sent a speed of its own making for it: a limit, or a step back up. */
        long sentNanos = 0;
        /** When JMRI last sent a cab's speed again. */
        long repeatedNanos = 0;
        /** The speed, with the direction, JMRI last sent for either reason: -1 for none. */
        int sentSpeed = -1;
        /** The cab's last speed is to be sent again once the cab has been quiet for a while. */
        boolean repeatLater = false;
        int cabSpeed = 0;
        long cabNanos = 0;
        /** JMRI got its session by a plain request, as if no cab had the loco. */
        boolean asFree = false;
        /** One of JMRI's throttles has the loco too: JMRI's session here is let go of after that one's. */
        boolean letGoLater = false;
        /** When JMRI asked for the session, or last sent something on it. */
        long since = 0;
        /** Its cab let it go as it ran: it is left running, not stopped, when let go. */
        boolean leftRunning = false;
        boolean ramping = false;
        float rampSpeed = 0;
        /** Its cab has sent a speed since track power was last off. */
        boolean driven = false;

        Loco(DccLocoAddress address) {
            this.address = address;
        }

        boolean hasCab() {
            long now = System.nanoTime();
            return cabs.values().stream()
                    .anyMatch(heard -> now - heard < CbusLocoSpeedSource.CAB_SILENT_MS * 1000000L);
        }
    }

    /** With {@link #RAMP_STEP}, full speed in 10 seconds, as JMRI's throttles are taken back up. */
    private static final int TICK_MS = 250;
    private static final float RAMP_STEP = 0.025f;
    /** How long the command station is given to answer. */
    static final int ANSWER_MS = 5000;
    private static final int KEEP_ALIVE_MS = 4000;
    /** How long an answer to a request may still come. */
    private static final int LATE_MS = 30000;
    /**
     * A speed JMRI sends may reach the command station this much later: a
     * cab's received before then may have got there first.
     */
    private static final int CROSSING_MS = 250;
    /** How long a cab sends no speed before its last is sent again. */
    private static final int QUIET_MS = 1000;

    private final CanSystemConnectionMemo memo;
    private final TrafficController tc;
    private Mode mode;
    private volatile boolean disposed = false;
    /** No longer wanted, but waiting for the answers to its requests, to let go of what they give. */
    private boolean closing = false;
    private boolean refusalShown = false;
    private final Map<DccLocoAddress, Loco> locos = new HashMap<>();
    /** Sessions with commands but no known loco, asked about once, and when each cab was heard on them. */
    private final Map<Integer, Map<Integer, Long>> askedAbout = new HashMap<>();
    /** When a report of each session was asked for (QLOC), by anyone, and has not come. */
    private final Map<Integer, Deque<Long>> queries = new HashMap<>();
    private final ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
    private final PropertyChangeListener limitListener = e -> onLayout(() -> limitChanged(e.getNewValue()));
    /** Runs only while JMRI has, or has asked for, a loco. */
    private final javax.swing.Timer timer = new javax.swing.Timer(TICK_MS, e -> tick());
    /** Before the connection closes: nobody would drive a stolen loco. */
    private final ShutDownTask shutDownTask = new AbstractShutDownTask("Let go of CBUS cabs' locos") {
        @Override
        public void runEarly() {
            ThreadingUtil.runOnLayout(CbusCabSpeedLimiter.this::close);
            try { // a loco asked for may be on its way: this is not the layout thread
                for (int i = 0; i < 20 && !disposed; i++) {
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void run() {
            // done early
        }
    };

    /**
     * Start to follow a connection's cabs.
     *
     * @param memo the connection
     * @param mode SHARE or STEAL
     */
    CbusCabSpeedLimiter(@Nonnull CanSystemConnectionMemo memo, @Nonnull Mode mode) {
        this.memo = memo;
        this.mode = mode;
        this.tc = memo.getTrafficController();
        limits.addPropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, limitListener);
        InstanceManager.getDefault(ShutDownManager.class).register(shutDownTask);
        addTc(tc);
    }

    /**
     * Choose, for a connection, what JMRI does about cabs' locos above their
     * limits, and keep the choice with the connection's preferences. With OFF
     * nothing is listened to, and any locos JMRI has are let go.
     *
     * @param memo the connection
     * @param mode what to do
     */
    public static void setMode(@Nonnull CanSystemConnectionMemo memo, @Nonnull Mode mode) {
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        if (preferences != null) {
            preferences.setCabSpeedLimits(memo.getSystemPrefix(), mode);
        }
        onLayout(() -> {
            CbusCabSpeedLimiter existing = memo.getFromMap(CbusCabSpeedLimiter.class);
            if (existing != null && mode != Mode.OFF) {
                existing.mode = mode; // for locos taken from now on
                existing.closing = false;
            } else if (existing != null) {
                existing.close();
            } else {
                startIfChosen(memo);
            }
        });
    }

    /**
     * Start to follow a connection's cabs if that is chosen for it. If not,
     * nothing is made.
     *
     * @param memo the connection
     */
    static void startIfChosen(@Nonnull CanSystemConnectionMemo memo) {
        CbusPreferences preferences = memo.get(CbusPreferences.class);
        if (preferences == null || memo.getTrafficController() == null) {
            return;
        }
        Mode chosen = preferences.getCabSpeedLimits(memo.getSystemPrefix());
        if (chosen != Mode.OFF) {
            CbusCabSpeedLimiter made = new CbusCabSpeedLimiter(memo, chosen);
            memo.store(made, CbusCabSpeedLimiter.class);
        }
    }

    private static void onLayout(ThreadingUtil.ThreadAction r) {
        if (ThreadingUtil.isLayoutThread()) {
            r.run();
        } else {
            ThreadingUtil.runOnLayoutEventually(r);
        }
    }

    private void limitChanged(Object address) {
        Loco loco = locos.get(address);
        if (loco != null && !disposed && !closing) {
            act(loco);
        }
    }

    /**
     * A frame JMRI's throttles and tools send.
     * {@inheritDoc}
     */
    @Override
    public void message(CanMessage m) {
        CanMessage copy = new CanMessage(m);
        long nanos = System.nanoTime();
        onLayout(() -> fromJmri(copy, nanos));
    }

    private void fromJmri(CanMessage m, long nanos) {
        if (disposed || m.extendedOrRtr() || m.getNumDataElements() < 1) {
            return;
        }
        int opc = m.getElement(0);
        int n = m.getNumDataElements();
        if (opc == CbusConstants.CBUS_RESTP || opc == CbusConstants.CBUS_ESTOP) {
            allStopped(nanos, 0); // JMRI's own frames are sent in turn
        } else if ((opc == CbusConstants.CBUS_RLOC || opc == CbusConstants.CBUS_GLOC) && n >= 3) {
            requested(address(m, 1), Asker.THROTTLE, opc);
        } else if (opc == CbusConstants.CBUS_QLOC && n >= 2) {
            queried(m.getElement(1));
        } else if (n >= 2) {
            Loco loco = ofSession(m.getElement(1));
            if (loco != null) {
                fromThrottle(loco, opc, n >= 3 ? m.getElement(2) : 0);
            }
        }
    }

    private void fromThrottle(Loco loco, int opc, int value) {
        if (opc == CbusConstants.CBUS_DSPD) {
            loco.running = CbusLocoSpeedSource.toSpeedSetting(value & 0x7f, loco.stepMode);
            loco.asked = loco.running; // the last speed asked for counts, whoever asked
            loco.repeatLater = false; // the cab's isn't the last now
            loco.forward = (value & 0x80) != 0;
            loco.ramping = false;
        } else if (opc == CbusConstants.CBUS_STMOD) {
            loco.stepMode = value & 0x03;
        } else if (opc == CbusConstants.CBUS_KLOC && loco.letGoLater) {
            loco.letGoLater = false;
            int session = loco.session;
            if (!loco.hasCab()) {
                loco.session = -1;
            }
            ThreadingUtil.runOnLayoutEventually(() -> send(CbusConstants.CBUS_KLOC, session)); // after the throttle's
        }
    }

    private void queried(int session) {
        queries.computeIfAbsent(session, x -> new ArrayDeque<>()).add(System.nanoTime());
    }

    /** Whether a report of a session is the answer to a query, made before the oldest request for the loco. */
    private boolean answersQuery(Loco loco, int session) {
        Deque<Long> asked = queries.get(session);
        if (asked == null) {
            return false;
        }
        long now = System.nanoTime();
        asked.removeIf(x -> now - x > ANSWER_MS * 1000000L);
        Request first = loco.requests.peek();
        if (asked.isEmpty() || (first != null && (first.nanos - asked.peek() < 0
                || loco.stolen && first.asker == Asker.LIMITER))) { // stolen just now: this is what JMRI gets
            return false;
        }
        asked.poll();
        return true;
    }

    private void requested(DccLocoAddress address, Asker asker, int opc) {
        locos.computeIfAbsent(address, Loco::new).requests.add(new Request(asker, opc == CbusConstants.CBUS_GLOC));
    }

    /**
     * A frame from a cab or the command station.
     * {@inheritDoc}
     */
    @Override
    public void reply(CanReply r) {
        CanReply copy = new CanReply(r);
        onLayout(() -> fromBus(copy));
    }

    private void fromBus(CanReply r) {
        if (disposed || r.extendedOrRtr() || r.getNumDataElements() < 1) {
            return;
        }
        int opc = r.getElement(0);
        int n = r.getNumDataElements();
        if (opc == CbusConstants.CBUS_ESTOP || opc == CbusConstants.CBUS_RESTP) {
            allStopped(r.getReceivedTime(), CROSSING_MS);
        } else if (opc == CbusConstants.CBUS_TOF) {
            powerOff();
        } else if (opc == CbusConstants.CBUS_PLOC && n >= 5) {
            sessionReported(r.getElement(1), address(r, 2), r.getElement(4));
        } else if (opc == CbusConstants.CBUS_ERR && n >= 4) {
            refusedOrLost(r);
        } else if ((opc == CbusConstants.CBUS_RLOC || opc == CbusConstants.CBUS_GLOC) && n >= 3) {
            requested(address(r, 1), Asker.CAB, opc);
        } else if (opc == CbusConstants.CBUS_QLOC && n >= 2) {
            queried(r.getElement(1));
        } else if (n >= 2 && (opc == CbusConstants.CBUS_KLOC || opc == CbusConstants.CBUS_DKEEP)
                || n >= 3 && (opc == CbusConstants.CBUS_DSPD || opc == CbusConstants.CBUS_STMOD)) {
            fromCab(opc, r, CbusMessage.getId(r));
        }
    }

    private void fromCab(int opc, CanReply r, int cab) {
        int session = r.getElement(1);
        Loco loco = ofSession(session);
        long now = System.nanoTime();
        if (loco == null) {
            if (opc != CbusConstants.CBUS_KLOC) { // begun before this was listening: which loco is it?
                boolean first = !askedAbout.containsKey(session);
                askedAbout.computeIfAbsent(session, x -> new HashMap<>()).put(cab, now);
                if (first) {
                    queried(session);
                    send(CbusConstants.CBUS_QLOC, session);
                }
            }
            return;
        }
        if (opc == CbusConstants.CBUS_KLOC) {
            loco.cabs.remove(cab);
            cabLeft(loco);
            return;
        }
        loco.cabs.put(cab, now);
        if (loco.hold == Hold.ALONE && (opc == CbusConstants.CBUS_DSPD || !loco.stolen)) {
            loco.hold = Hold.SHARED; // it has a driver after all
            loco.leftRunning = false;
        }
        if (opc == CbusConstants.CBUS_STMOD) {
            loco.stepMode = r.getElement(2) & 0x03;
        } else if (opc == CbusConstants.CBUS_DSPD) {
            speedAsked(loco, r.getElement(2), r.getReceivedTime());
        }
    }

    /**
     * A cab has sent a speed. If JMRI has sent one at about the same time, that
     * may be the one the command station had last, so the cab's is sent again:
     * at once if JMRI's was of its own making, or if the cab's is a stop. If
     * JMRI's was an earlier one of the cab's sent again, this one is sent again
     * once the cab has been quiet for a while, not each one as a knob is turned.
     */
    private void speedAsked(Loco loco, int speedDirection, long received) {
        loco.running = CbusLocoSpeedSource.toSpeedSetting(speedDirection & 0x7f, loco.stepMode);
        loco.asked = loco.running;
        loco.forward = (speedDirection & 0x80) != 0;
        loco.ramping = false;
        loco.leftRunning = false;
        loco.driven = true;
        loco.cabSpeed = speedDirection;
        loco.cabNanos = System.nanoTime();
        loco.repeatLater = false;
        if (loco.sentSpeed != speedDirection && !isOver(loco, getLimit(loco))) {
            if (mayHaveCrossed(loco, loco.sentNanos, received, CROSSING_MS)
                    || !(loco.running > 0) && mayHaveCrossed(loco, loco.repeatedNanos, received, CROSSING_MS)) {
                repeat(loco);
            } else if (mayHaveCrossed(loco, loco.repeatedNanos, received, CROSSING_MS)) {
                loco.repeatLater = true;
                timer.start();
            }
        }
        act(loco);
    }

    /** Send the cab's last speed again, if nobody has sent another since. */
    private void repeat(Loco loco) {
        loco.repeatLater = false;
        boolean stillLast = loco.forward == ((loco.cabSpeed & 0x80) != 0) && Float.compare(loco.running,
                CbusLocoSpeedSource.toSpeedSetting(loco.cabSpeed & 0x7f, loco.stepMode)) == 0;
        if (loco.session < 0 || closing || !stillLast) {
            return;
        }
        loco.repeatedNanos = System.nanoTime();
        sendAsIs(loco, loco.cabSpeed);
    }

    private static boolean mayHaveCrossed(Loco loco, long sentNanos, long received, int withinMs) {
        return loco.sentSpeed >= 0 && received - sentNanos < withinMs * 1000000L;
    }

    /** The command station has reported a session (PLOC): to JMRI if it asked, else to a cab. */
    private void sessionReported(int session, DccLocoAddress address, int speedDirection) {
        Loco loco = locos.computeIfAbsent(address, Loco::new);
        Map<Integer, Long> heard = askedAbout.remove(session);
        if (heard != null) {
            loco.cabs.putAll(heard);
        }
        locos.values().removeIf(other -> other != loco && other.session == session);
        Request answered = answersQuery(loco, session) ? null : answered(loco, true);
        if (answered != null && answered.asker != Asker.LIMITER && !answered.forTaken) {
            // a new session for another: any JMRI had has gone, as when the command station has been restarted
            if (loco.hold == Hold.SHARED || loco.hold == Hold.ALONE) {
                loco.hold = Hold.NONE;
                stopTimerIfIdle();
            }
            loco.ramping = false;
            loco.letGoLater = false;
            loco.cabs.clear();
        }
        if (loco.session != session) {
            loco.stepMode = CbusConstants.CBUS_SS_128;
            loco.sentSpeed = -1;
            loco.repeatLater = false;
        }
        loco.session = session;
        loco.running = CbusLocoSpeedSource.toSpeedSetting(speedDirection & 0x7f, loco.stepMode);
        loco.forward = (speedDirection & 0x80) != 0;
        if (answered != null && answered.asker == Asker.LIMITER) { // though it may have given up waiting
            loco.hold = loco.hasCab() ? Hold.SHARED : Hold.ALONE;
            loco.asFree = !answered.forTaken;
            loco.since = System.nanoTime();
            log.info("Cab speed limits: {}",
                    Bundle.getMessage(loco.hold == Hold.SHARED ? "CabLimitShared" : "CabLimitTaken", address));
            timer.start();
            act(loco);
            finishIfClosing();
            return;
        }
        loco.stolen = false;
        if (loco.hold != Hold.SHARED) { // one more cab on it hasn't asked for a speed yet
            loco.asked = loco.running;
        }
        if (answered == null || answered.asker == Asker.CAB) {
            act(loco);
        }
    }

    /**
     * Take the request that a session, or a refusal, answers: the oldest. One
     * of JMRI's that it has given up waiting for may never be answered (CANCMD
     * v3 doesn't know the request to share), so a later one of a cab's goes
     * before it, unless the cabs have just lost the loco, which was JMRI's
     * doing. And while JMRI has the loco, a session given is to one that asked
     * to share or steal it, if there is one.
     */
    @CheckForNull
    private Request answered(Loco loco, boolean given) {
        long now = System.nanoTime();
        loco.requests.removeIf(x -> now - x.nanos > LATE_MS * 1000000L);
        Request first = loco.requests.peek();
        if (first != null && first.asker == Asker.LIMITER && loco.hold != Hold.ASKING && !(given && loco.stolen)
                && loco.requests.stream().anyMatch(x -> x.asker != Asker.LIMITER)) {
            loco.requests.removeIf(x -> x.asker == Asker.LIMITER);
        }
        if (given && (loco.hold == Hold.SHARED || loco.hold == Hold.ALONE)
                && loco.requests.stream().anyMatch(x -> x.forTaken)) {
            loco.requests.removeIf(x -> !x.forTaken);
        }
        return loco.requests.poll();
    }

    /** One cab has let the loco go. It may be shared with others, or run on with none. */
    private void cabLeft(Loco loco) {
        if (loco.hasCab()) {
            return;
        }
        loco.repeatLater = false;
        if (loco.letGoLater) {
            return;
        }
        if (loco.hold == Hold.SHARED) {
            loco.hold = Hold.ALONE;
            loco.leftRunning = loco.running > 0;
            loco.ramping = false;
            loco.since = System.nanoTime();
            act(loco);
        } else if (loco.hold == Hold.NONE || loco.hold == Hold.KEPT_OUT) {
            loco.session = -1;
            loco.leftRunning = loco.running > 0;
            if (!loco.leftRunning) {
                locos.remove(loco.address);
            }
        }
    }

    private void refusedOrLost(CanReply r) {
        int code = r.getElement(3);
        if (code == CbusConstants.ERR_LOCO_ADDRESS_TAKEN || code == CbusConstants.ERR_LOCO_STACK_FULL) {
            Loco loco = locos.get(address(r, 1));
            if (loco == null) {
                return;
            }
            Request answered = answered(loco, false);
            if (closing) {
                finishIfClosing();
            } else if (answered == null && loco.asFree && (loco.hold == Hold.SHARED || loco.hold == Hold.ALONE)) {
                // a report asked for by something else was taken for JMRI's answer: this is that
                loco.hold = Hold.ASKING;
                loco.asFree = false;
                loco.ramping = false;
                loco.since = System.nanoTime();
                request(loco, true);
            } else if (answered == null || answered.asker != Asker.LIMITER || loco.hold != Hold.ASKING) {
                return; // not for this, or no longer waited for
            } else if (code == CbusConstants.ERR_LOCO_ADDRESS_TAKEN && !answered.forTaken) {
                loco.since = System.nanoTime();
                request(loco, true);
            } else {
                refused(loco, Bundle.getMessage(code == CbusConstants.ERR_LOCO_STACK_FULL ? "CabLimitStackFull"
                        : mode == Mode.STEAL ? "CabLimitStealRefused" : "CabLimitShareRefused"));
            }
        } else if (code == CbusConstants.ERR_SESSION_CANCELLED || code == CbusConstants.ERR_SESSION_NOT_PRESENT) {
            Loco loco = ofSession(r.getElement(1));
            queries.remove(r.getElement(1));
            if (loco == null) {
                return;
            }
            loco.cabs.clear();
            loco.ramping = false;
            loco.letGoLater = false;
            loco.repeatLater = false;
            loco.stolen = true;
            if (code == CbusConstants.ERR_SESSION_NOT_PRESENT) {
                locos.remove(loco.address);
            } else if (loco.hold == Hold.SHARED || loco.hold == Hold.ALONE) {
                loco.hold = Hold.KEPT_OUT;
                log.warn("Cab speed limits: {}", Bundle.getMessage("CabLimitStolenBack", loco.address));
            }
            stopTimerIfIdle();
        }
    }

    /** An emergency stop of every loco. A speed JMRI has just sent may reach the command station after it. */
    private void allStopped(long nanos, int withinMs) {
        for (Loco loco : locos.values()) {
            loco.running = -1;
            loco.asked = -1;
            loco.ramping = false;
            loco.repeatLater = false;
            if (loco.session >= 0 && (loco.sentSpeed & 0x7f) > 3
                    && (mayHaveCrossed(loco, loco.sentNanos, nanos, withinMs)
                    || mayHaveCrossed(loco, loco.repeatedNanos, nanos, withinMs))) {
                loco.sentNanos = System.nanoTime();
                sendAsIs(loco, (toStepCount(loco.stepMode) == 28 ? 2 : 1) | (loco.forward ? 0x80 : 0));
            }
        }
    }

    /**
     * Track power has gone off. Every loco stands, whatever its session says,
     * and may start at that speed when power is back: it isn't to be a higher
     * one than when it stopped.
     */
    private void powerOff() {
        for (Loco loco : new ArrayList<>(locos.values())) {
            loco.driven = false;
            if (loco.ramping) {
                loco.ramping = false;
                act(loco);
            }
        }
    }

    /**
     * Do what a loco's speed and limit now call for.
     *
     * @param loco the loco
     */
    private void act(Loco loco) {
        float limit = getLimit(loco);
        boolean over = isOver(loco, limit);
        if ((loco.hold == Hold.SHARED || loco.hold == Hold.ALONE) && !closing && hasJmriThrottle(loco.address)) {
            loco.hold = Hold.NONE; // the throttle drives it, and keeps to the limit
            loco.ramping = false;
            loco.letGoLater = true;
            loco.repeatLater = false;
            stopTimerIfIdle();
        }
        switch (loco.hold) {
            case KEPT_OUT:
                if (Float.isNaN(limits.getSpeedLimit(loco.address))) {
                    loco.hold = Hold.NONE; // may be asked for again at the next limit
                }
                break;
            case NONE:
                if (over && !hasJmriThrottle(loco.address)) {
                    loco.hold = Hold.ASKING;
                    loco.stolen = false;
                    loco.since = System.nanoTime();
                    request(loco, false);
                    timer.start();
                } else if (over) {
                    sendSpeed(loco, limit); // at once, and the throttle takes the cab's speed as the one asked for
                    AbstractThrottle.reapplySpeedLimits(loco.address);
                }
                break;
            case SHARED:
            case ALONE:
                if (over) {
                    loco.ramping = false;
                    sendSpeed(loco, limit);
                } else if (loco.hold == Hold.SHARED && loco.hasCab() && loco.driven && loco.running > 0
                        && isSlower(loco.running, target(loco, limit), loco)) {
                    if (!loco.ramping) {
                        loco.ramping = true;
                        loco.rampSpeed = loco.running;
                    }
                } else if (Float.isNaN(limit)) {
                    letGo(loco);
                }
                break;
            default: // waiting for the session
                break;
        }
    }

    private static boolean isOver(Loco loco, float limit) {
        return !Float.isNaN(limit) && loco.running > 0 && isSlower(limit, loco.running, loco);
    }

    /** Whether one speed is a speed step or more below another. */
    private static boolean isSlower(float speed, float than, Loco loco) {
        return toCbusSpeed(speed, loco.stepMode) < toCbusSpeed(than, loco.stepMode);
    }

    private static float target(Loco loco, float limit) {
        return Float.isNaN(limit) ? loco.asked : Math.min(limit, loco.asked);
    }

    private void tick() {
        long now = System.nanoTime();
        for (Loco loco : new ArrayList<>(locos.values())) {
            if (loco.repeatLater && now - loco.cabNanos > QUIET_MS * 1000000L) {
                repeat(loco);
            }
            long ms = (now - loco.since) / 1000000L;
            if (loco.hold == Hold.ASKING && ms >= ANSWER_MS && !closing) {
                refused(loco, Bundle.getMessage("CabLimitNoAnswer"));
            } else if (loco.hold == Hold.ALONE && ms >= KEEP_ALIVE_MS) {
                loco.since = now;
                send(CbusConstants.CBUS_DKEEP, loco.session);
            } else if (loco.ramping) {
                ramp(loco);
            }
        }
        stopTimerIfIdle();
        finishIfClosing();
    }

    /** One step back up to the speed the cab asks for, or to the limit now. */
    private void ramp(Loco loco) {
        float limit = getLimit(loco);
        float target = target(loco, limit);
        if (loco.hasCab()) {
            loco.rampSpeed = Math.min(target, loco.rampSpeed + RAMP_STEP);
            if (isSlower(loco.running, loco.rampSpeed, loco)) {
                sendSpeed(loco, loco.rampSpeed);
            }
            loco.ramping = loco.rampSpeed < target;
        } else {
            loco.ramping = false; // its driver has gone: no faster
        }
        if (!loco.ramping && Float.isNaN(limit)) {
            letGo(loco);
        }
    }

    private void stopTimerIfIdle() {
        if (!closing && locos.values().stream()
                .allMatch(x -> !x.repeatLater && (x.hold == Hold.NONE || x.hold == Hold.KEPT_OUT))) {
            timer.stop();
        }
    }

    /** Give the loco back: to the cab that shares it, or to any that asks for it. */
    private void letGo(Loco loco) {
        if (loco.hold == Hold.ALONE && !loco.leftRunning && loco.running > 0) {
            sendSpeed(loco, 0);
        }
        send(CbusConstants.CBUS_KLOC, loco.session);
        log.info("Cab speed limits: {}", Bundle.getMessage("CabLimitLetGo", loco.address));
        if (loco.hold == Hold.ALONE) {
            loco.session = -1;
            if (!(loco.running > 0)) {
                locos.remove(loco.address);
            }
        }
        loco.hold = Hold.NONE;
        loco.ramping = false;
        loco.stolen = false;
        loco.repeatLater = false;
        stopTimerIfIdle();
    }

    private void refused(Loco loco, String why) {
        loco.hold = Hold.KEPT_OUT;
        stopTimerIfIdle();
        String text = Bundle.getMessage("CabLimitNotKept", loco.address, memo.getUserName(), why);
        log.warn("Cab speed limits: {}", text);
        if (!refusalShown) {
            refusalShown = true;
            if (!GraphicsEnvironment.isHeadless()) {
                JmriJOptionPane.showMessageDialogNonModal(null, text, Bundle.getMessage("CabLimitTitle"),
                        JmriJOptionPane.WARNING_MESSAGE, null);
            }
        }
    }

    private boolean hasJmriThrottle(DccLocoAddress address) {
        ThrottleManager manager = memo.getFromMap(ThrottleManager.class);
        return manager != null && manager.getThrottleUsageCount(address) > 0;
    }

    /** The loco's limit for the way it is going, or NaN. */
    private float getLimit(Loco loco) {
        ThrottleSpeedLimiter limiter = InstanceManager.getNullableDefault(ThrottleSpeedLimiter.class);
        return limiter == null || closing ? Float.NaN : limiter.getSpeedLimit(loco.address, loco.forward);
    }

    @CheckForNull
    private Loco ofSession(int session) {
        return locos.values().stream().filter(x -> x.session == session).findFirst().orElse(null);
    }

    private static DccLocoAddress address(CanFrame m, int at) {
        return new DccLocoAddress((m.getElement(at) & 0x3f) * 256 + m.getElement(at + 1),
                (m.getElement(at) & 0xc0) != 0);
    }

    /**
     * A speed setting as a CBUS speed, no faster than the setting: the inverse
     * of {@link CbusLocoSpeedSource#toSpeedSetting}.
     *
     * @param setting  0 to 1; less is an emergency stop, taken as a stop
     * @param stepMode the session's speed step mode, as STMOD gives it
     * @return the speed, 0 to 127, without the direction bit
     */
    static int toCbusSpeed(float setting, int stepMode) {
        int steps = toStepCount(stepMode);
        int step = (int) Math.floor(Math.min(1.0f, setting) * steps + 0.001f);
        return step <= 0 ? 0 : steps == 28 ? step + 3 : step + 1;
    }

    private static int toStepCount(int stepMode) {
        return stepMode == CbusConstants.CBUS_SS_14 ? 14
                : stepMode == CbusConstants.CBUS_SS_28 || stepMode == CbusConstants.CBUS_SS_28_INTERLEAVE ? 28 : 126;
    }

    private void sendSpeed(Loco loco, float setting) {
        int speed = toCbusSpeed(setting, loco.stepMode);
        loco.running = CbusLocoSpeedSource.toSpeedSetting(speed, loco.stepMode);
        loco.sentNanos = System.nanoTime();
        loco.repeatLater = false;
        sendAsIs(loco, speed | (loco.forward ? 0x80 : 0));
    }

    private void sendAsIs(Loco loco, int speedDirection) {
        loco.since = System.nanoTime();
        loco.sentSpeed = speedDirection;
        send(CbusConstants.CBUS_DSPD, loco.session, speedDirection);
    }

    /** Ask for a session: a new one, or one a cab has, to share or steal as chosen. */
    private void request(Loco loco, boolean taken) {
        int a = loco.address.getNumber() | (loco.address.isLongAddress() ? 0xC000 : 0);
        loco.requests.add(new Request(Asker.LIMITER, taken));
        if (taken) {
            send(CbusConstants.CBUS_GLOC, a >> 8, a & 0xff, mode == Mode.STEAL ? 1 : 2);
        } else {
            send(CbusConstants.CBUS_RLOC, a >> 8, a & 0xff);
        }
    }

    private void send(int... bytes) {
        CanMessage m = new CanMessage(bytes.length, tc.getCanid());
        for (int i = 0; i < bytes.length; i++) {
            m.setElement(i, bytes[i]);
        }
        tc.sendCanMessage(m, this);
    }

    /**
     * Let go of the locos JMRI has: a shared one stays as it runs, with its
     * cab; one stolen is stopped first.
     */
    private void letGoOfAll() {
        for (Loco loco : new ArrayList<>(locos.values())) {
            if (loco.hold == Hold.SHARED || loco.hold == Hold.ALONE) {
                letGo(loco);
            }
        }
    }

    /**
     * Stop following cabs, as this is no longer wanted. If JMRI has asked for a
     * loco, wait for the answer first, and let go of it: its cab may have lost
     * it by then.
     */
    private void close() {
        letGoOfAll();
        closing = true;
        locos.values().forEach(x -> x.repeatLater = false);
        timer.start();
        finishIfClosing();
    }

    private void finishIfClosing() {
        long now = System.nanoTime();
        if (closing && locos.values().stream().flatMap(x -> x.requests.stream())
                .noneMatch(x -> x.asker == Asker.LIMITER && now - x.nanos < LATE_MS * 1000000L)) {
            dispose();
            memo.deregister(this, CbusCabSpeedLimiter.class);
        }
    }

    /**
     * Stop following cabs at once, and let go of the locos JMRI has.
     */
    @Override
    public void dispose() {
        if (disposed) {
            return;
        }
        letGoOfAll();
        disposed = true;
        timer.stop();
        limits.removePropertyChangeListener(ThrottleSpeedLimits.PROPERTY_LIMIT, limitListener);
        InstanceManager.getDefault(ShutDownManager.class).deregister(shutDownTask);
        removeTc(tc);
        locos.clear();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusCabSpeedLimiter.class);
}
