package jmri.jmrix.can.cbus;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.GuardedBy;

import jmri.DccLocoAddress;
import jmri.Disposable;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.jmrix.can.CanFrame;
import jmri.jmrix.can.CanListener;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficController;

/**
 * The speed and direction commanded for each loco on a CBUS layout, from the
 * command station's sessions as they cross the bus: every cab's, not only
 * JMRI's.
 * <p>
 * A command station gives each loco it drives a session, and every speed and
 * direction command for the loco carries the session's number, whichever cab
 * sent it. This source learns each session's loco address when the command
 * station reports the session (PLOC), and then reports, by loco address:
 * <ul>
 * <li>each speed and direction command (DSPD), and the speed and direction a
 * session starts with;</li>
 * <li>an emergency stop of every loco (ESTOP, RESTP), as an emergency stop of
 * each session's loco;</li>
 * <li>the end of a session (KLOC, or an error saying the session is not
 * present or has been cancelled) as the release of its loco. Cabs can share a
 * session: while another cab has been heard on it lately, one letting it go
 * (KLOC) is not its end, and the loco's speed is reported again. A cab heard on
 * a session after its loco has been released is driving the loco again;</li>
 * <li>each function turned on or off (DFNON, DFNOF, and the function groups
 * F0 to F36 of DFUN), since functions can change how a loco moves. Each
 * function is reported when it is first seen, and then only when it
 * changes.</li>
 * </ul>
 * A session's speed step mode is followed (STMOD), and speeds are read as
 * JMRI's own CBUS throttle reads them.
 * <p>
 * It only listens; it sends nothing. So a session that started before it
 * began listening is not reported until the command station reports that
 * session again: a command for a session it doesn't know is ignored. A loco
 * driven through a consist's session is reported under the consist's address.
 * <p>
 * Listeners are told on the thread the traffic controller delivers frames on.
 * The time of a frame received is the time the traffic controller received
 * it; the time of a frame JMRI sends is when this source was told of it.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public class CbusLocoSpeedSource implements LocoSpeedSource, CanListener, Disposable {

    /** A session's loco, how its speeds are coded, and the cabs driving it. */
    private static final class Session {

        final DccLocoAddress address;
        int stepMode = CbusConstants.CBUS_SS_128;
        float speed;
        boolean forward;
        /** Each function's state as last seen; null until seen. */
        final Boolean[] functions = new Boolean[MAX_FUNCTION + 1];
        /** When each cab was last heard on it, by CAN ID, {@link #JMRI} for JMRI's own. */
        final Map<Integer, Long> cabs = new HashMap<>();
        /** True once its loco has been reported as released, until a cab is heard on it again. */
        boolean released = false;

        Session(DccLocoAddress address) {
            this.address = address;
        }

        boolean hasCab(long now) {
            return cabs.values().stream().anyMatch(heard -> now - heard < CAB_SILENT_NANOS);
        }
    }

    /** In place of a CAN ID, for JMRI's own cabs. */
    private static final int JMRI = -1;

    /**
     * How long a cab may be silent before it counts as gone, in milliseconds:
     * two and a half times the 4 seconds a cab may leave between commands or
     * keepalives (CBUS Developer's Guide).
     */
    static final int CAB_SILENT_MS = 10000;
    private static final long CAB_SILENT_NANOS = CAB_SILENT_MS * 1000000L;

    /** The highest function number followed: DFNON and DFNOF carry 0 to 255, DFUN groups reach F36. */
    static final int MAX_FUNCTION = 255;

    @CheckForNull
    private final TrafficController tc;
    @GuardedBy("this")
    private final Map<Integer, Session> sessions = new HashMap<>();
    @GuardedBy("this")
    private boolean listening;
    @GuardedBy("this")
    private boolean unknownSessionSeen = false;
    private final CopyOnWriteArrayList<LocoSpeedSource.Listener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Start listening to a CBUS connection's traffic. A connection with no
     * traffic controller (as yet) is not listened to.
     *
     * @param memo the connection
     */
    public CbusLocoSpeedSource(@Nonnull CanSystemConnectionMemo memo) {
        this.tc = memo.getTrafficController();
        synchronized (this) {
            listening = tc != null;
        }
        addTc(tc);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void addLocoSpeedListener(@Nonnull LocoSpeedSource.Listener listener) {
        listeners.addIfAbsent(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void removeLocoSpeedListener(@Nonnull LocoSpeedSource.Listener listener) {
        listeners.remove(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void reportSpeedNow(@Nonnull LocoAddress address, @Nonnull LocoSpeedSource.Listener listener) {
        float speed;
        boolean forward;
        synchronized (this) {
            Session s = sessions.values().stream().filter(x -> !x.released && x.address.equals(address))
                    .findFirst().orElse(null);
            if (s == null) {
                return;
            }
            speed = s.speed;
            forward = s.forward;
        }
        listener.speedCommanded(address, speed, forward, System.nanoTime());
    }

    /**
     * A frame JMRI sends: JMRI's own cabs' commands.
     * {@inheritDoc}
     */
    @Override
    public void message(CanMessage m) {
        handle(m, JMRI, System.nanoTime());
    }

    /**
     * A frame received: other cabs' commands and the command station's
     * reports.
     * {@inheritDoc}
     */
    @Override
    public void reply(CanReply r) {
        handle(r, CbusMessage.getId(r), r.getReceivedTime());
    }

    /**
     * Follow one frame.
     *
     * @param m         the frame
     * @param cab       the CAN ID it came from, or {@link #JMRI}
     * @param timeNanos when it was received or sent
     */
    private void handle(@Nonnull CanFrame m, int cab, long timeNanos) {
        if (m.extendedOrRtr() || m.getNumDataElements() < 1) {
            return;
        }
        switch (m.getElement(0)) {
            case CbusConstants.CBUS_PLOC:
                if (m.getNumDataElements() >= 5) {
                    int number = (m.getElement(2) & 0x3f) * 256 + m.getElement(3);
                    boolean isLong = (m.getElement(2) & 0xc0) != 0;
                    sessionStarted(m.getElement(1), new DccLocoAddress(number, isLong), m.getElement(4), timeNanos);
                }
                break;
            case CbusConstants.CBUS_DSPD:
                if (m.getNumDataElements() >= 3) {
                    speedCommanded(m.getElement(1), cab, m.getElement(2), timeNanos);
                }
                break;
            case CbusConstants.CBUS_DKEEP:
                if (m.getNumDataElements() >= 2) {
                    cabHeard(m.getElement(1), cab, timeNanos);
                }
                break;
            case CbusConstants.CBUS_STMOD:
                if (m.getNumDataElements() >= 3) {
                    cabHeard(m.getElement(1), cab, timeNanos);
                    stepModeSet(m.getElement(1), m.getElement(2));
                }
                break;
            case CbusConstants.CBUS_KLOC:
                if (m.getNumDataElements() >= 2) {
                    cabLeft(m.getElement(1), cab, timeNanos);
                }
                break;
            case CbusConstants.CBUS_ERR:
                if (m.getNumDataElements() >= 4 && (m.getElement(3) == CbusConstants.ERR_SESSION_NOT_PRESENT
                        || m.getElement(3) == CbusConstants.ERR_SESSION_CANCELLED)) {
                    sessionLost(m.getElement(1), m.getElement(3) == CbusConstants.ERR_SESSION_CANCELLED, timeNanos);
                }
                break;
            case CbusConstants.CBUS_ESTOP:
            case CbusConstants.CBUS_RESTP:
                allStopped(timeNanos);
                break;
            case CbusConstants.CBUS_DFNON:
            case CbusConstants.CBUS_DFNOF:
                if (m.getNumDataElements() >= 3) {
                    cabHeard(m.getElement(1), cab, timeNanos);
                    functionsSeen(m.getElement(1), Map.of(m.getElement(2),
                            m.getElement(0) == CbusConstants.CBUS_DFNON), timeNanos);
                }
                break;
            case CbusConstants.CBUS_DFUN:
                if (m.getNumDataElements() >= 4) {
                    cabHeard(m.getElement(1), cab, timeNanos);
                    functionsSeen(m.getElement(1), functionGroup(m.getElement(2), m.getElement(3)), timeNanos);
                }
                break;
            default:
                break;
        }
    }

    private void sessionStarted(int session, @Nonnull DccLocoAddress address, int speedDir, long timeNanos) {
        Session s = new Session(address);
        synchronized (this) {
            Session old = sessions.get(session);
            if (old != null && old.address.equals(address)) {
                s.stepMode = old.stepMode;
                s.cabs.putAll(old.cabs); // a cab more may share it now
            }
            s.speed = toSpeedSetting(speedDir & 0x7f, s.stepMode);
            s.forward = (speedDir & 0x80) != 0;
            sessions.values().removeIf(x -> x.released && x.address.equals(address)); // a loco has one session
            sessions.put(session, s);
        }
        tellSpeed(s.address, s.speed, s.forward, timeNanos);
    }

    /**
     * A cab has sent something for a session. If the session's loco had been
     * released, that cab is driving it: its speed is reported again.
     */
    private void cabHeard(int session, int cab, long timeNanos) {
        DccLocoAddress address;
        float speed;
        boolean forward;
        synchronized (this) {
            Session s = sessions.get(session);
            if (s == null) {
                return;
            }
            s.cabs.put(cab, timeNanos);
            if (!s.released) {
                return;
            }
            s.released = false;
            address = s.address;
            speed = s.speed;
            forward = s.forward;
        }
        tellSpeed(address, speed, forward, timeNanos);
    }

    private void speedCommanded(int session, int cab, int speedDir, long timeNanos) {
        float speed;
        boolean forward;
        DccLocoAddress address;
        synchronized (this) {
            Session s = sessions.get(session);
            if (s == null) {
                unknownSessionSeen = true; // a cab this source can't follow
                return; // not known: can't say which loco
            }
            s.cabs.put(cab, timeNanos);
            speed = toSpeedSetting(speedDir & 0x7f, s.stepMode);
            forward = (speedDir & 0x80) != 0;
            if (Float.compare(speed, s.speed) == 0 && forward == s.forward && !s.released) {
                return; // a repeat, as cabs send
            }
            s.released = false;
            s.speed = speed;
            s.forward = forward;
            address = s.address;
        }
        tellSpeed(address, speed, forward, timeNanos);
    }

    private synchronized void stepModeSet(int session, int mode) {
        Session s = sessions.get(session);
        if (s != null) {
            s.stepMode = mode & 0x03;
        }
    }

    /**
     * A cab has let a session go (KLOC). The command station keeps a session
     * for the other cabs that share it, and the loco they drive is then still
     * driven: its speed is reported again, as whoever follows the cab that has
     * gone may have been told of a release.
     */
    private void cabLeft(int session, int cab, long timeNanos) {
        DccLocoAddress address;
        float speed;
        boolean forward;
        boolean released;
        synchronized (this) {
            Session s = sessions.get(session);
            if (s == null || s.released) {
                return;
            }
            s.cabs.remove(cab);
            address = s.address;
            speed = s.speed;
            forward = s.forward;
            released = !s.hasCab(timeNanos);
            s.released = released;
        }
        if (released) {
            tellReleased(address, timeNanos);
        } else {
            tellSpeed(address, speed, forward, timeNanos);
        }
    }

    /**
     * The command station says that a session isn't there, or that its cabs
     * have lost it to one that has stolen it: it then reports the session
     * again, for that cab, with the loco and its speed steps as they were.
     */
    private void sessionLost(int session, boolean stolen, long timeNanos) {
        DccLocoAddress address;
        synchronized (this) {
            Session s = sessions.get(session);
            if (s == null) {
                return;
            }
            address = s.released ? null : s.address;
            s.cabs.clear();
            s.released = true;
            if (!stolen) {
                sessions.remove(session);
            }
        }
        if (address != null) {
            tellReleased(address, timeNanos);
        }
    }

    private void allStopped(long timeNanos) {
        Map<DccLocoAddress, Boolean> stopped = new HashMap<>();
        synchronized (this) {
            for (Session s : sessions.values()) {
                if (s.speed >= 0) {
                    s.speed = -1f;
                    if (!s.released) {
                        stopped.put(s.address, s.forward);
                    }
                }
            }
        }
        stopped.forEach((address, forward) -> tellSpeed(address, -1f, forward, timeNanos));
    }

    /**
     * The functions a DFUN function group sets, with the bits JMRI's CBUS
     * throttle uses ({@link CbusConstants#CBUS_F0} and on).
     *
     * @param group the group: 1 F0 to F4, 2 F5 to F8, 3 F9 to F12, 4 F13 to
     *              F20, 5 F21 to F28, 6 F29 to F36
     * @param bits  the group's bits
     * @return each function number in the group and whether it is on, in
     *         order; empty for a group not known
     */
    @Nonnull
    static Map<Integer, Boolean> functionGroup(int group, int bits) {
        Map<Integer, Boolean> f = new java.util.TreeMap<>();
        for (int i = 0; i < CbusConstants.CBUS_FUNCTION_BITS.length; i++) {
            if (groupOf(i) == group) {
                int bit = CbusConstants.CBUS_FUNCTION_BITS[i];
                f.put(i, (bits & bit) == bit);
            }
        }
        return f;
    }

    /** The DFUN group a function is in, as NMRA S-9.2.1 groups them. */
    private static int groupOf(int function) {
        if (function <= 4) {
            return 1;
        }
        if (function <= 8) {
            return 2;
        }
        if (function <= 12) {
            return 3;
        }
        return function <= 20 ? 4 : function <= 28 ? 5 : 6;
    }

    private void functionsSeen(int session, @Nonnull Map<Integer, Boolean> seen, long timeNanos) {
        Map<Integer, Boolean> changed = new java.util.TreeMap<>();
        DccLocoAddress address;
        synchronized (this) {
            Session s = sessions.get(session);
            if (s == null) {
                unknownSessionSeen = true; // a cab this source can't follow
                return;
            }
            seen.forEach((f, on) -> {
                if (f >= 0 && f <= MAX_FUNCTION && !on.equals(s.functions[f])) {
                    s.functions[f] = on;
                    changed.put(f, on);
                }
            });
            address = s.address;
        }
        changed.forEach((f, on) -> {
            for (LocoSpeedSource.Listener l : listeners) {
                try {
                    l.functionChanged(address, f, on, timeNanos);
                } catch (RuntimeException e) {
                    log.error("A loco speed listener failed on a function of {}", address, e);
                }
            }
        });
    }

    private void tellSpeed(@Nonnull LocoAddress address, float speed, boolean forward, long timeNanos) {
        for (LocoSpeedSource.Listener l : listeners) {
            try {
                l.speedCommanded(address, speed, forward, timeNanos);
            } catch (RuntimeException e) {
                log.error("A loco speed listener failed on {}", address, e);
            }
        }
    }

    private void tellReleased(@Nonnull LocoAddress address, long timeNanos) {
        for (LocoSpeedSource.Listener l : listeners) {
            try {
                l.released(address, timeNanos);
            } catch (RuntimeException e) {
                log.error("A loco speed listener failed on the release of {}", address, e);
            }
        }
    }

    /**
     * Read a CBUS speed as a throttle's speed setting, as JMRI's CBUS throttle
     * does.
     *
     * @param speed the speed, without the direction bit: 0 to 127
     * @param mode  the session's speed step mode, as STMOD gives it
     * @return the speed setting, 0 to 1, or -1 for an emergency stop
     */
    static float toSpeedSetting(int speed, int mode) {
        switch (mode) {
            case CbusConstants.CBUS_SS_28:
            case CbusConstants.CBUS_SS_28_INTERLEAVE:
                if (speed <= 1) {
                    return 0f;
                }
                if (speed <= 3) {
                    return -1f;
                }
                return Math.min((speed - 3) / 28f, 1f);
            case CbusConstants.CBUS_SS_14:
                return speed == 0 ? 0f : speed == 1 ? -1f : Math.min((speed - 1) / 14f, 1f);
            case CbusConstants.CBUS_SS_128:
            default:
                return speed == 0 ? 0f : speed == 1 ? -1f : (speed - 1) / 126f;
        }
    }

    /**
     * The loco address of a session, if known.
     *
     * @param session the session number
     * @return the address, or null if the session isn't known or has been
     *         released
     */
    @CheckForNull
    synchronized DccLocoAddress getAddress(int session) {
        Session s = sessions.get(session);
        return s == null || s.released ? null : s.address;
    }

    /**
     * Every cab's commands cross the bus to the command station, so a DCC
     * loco is followed whichever cab drives it, as long as this source is
     * listening and knows every session it has seen a command for. A
     * command for a session it doesn't know, one that started before it
     * began listening, means some cab's commands are not followed, so from
     * then on it says no.
     * {@inheritDoc}
     */
    @Override
    public synchronized boolean hearsEveryCab(@Nonnull LocoAddress address) {
        LocoAddress.Protocol p = address.getProtocol();
        return listening && !unknownSessionSeen
                && (p == LocoAddress.Protocol.DCC || p == LocoAddress.Protocol.DCC_SHORT
                        || p == LocoAddress.Protocol.DCC_LONG);
    }

    /**
     * Stop listening.
     */
    @Override
    public void dispose() {
        removeTc(tc);
        listeners.clear();
        synchronized (this) {
            listening = false;
            sessions.clear();
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CbusLocoSpeedSource.class);
}
