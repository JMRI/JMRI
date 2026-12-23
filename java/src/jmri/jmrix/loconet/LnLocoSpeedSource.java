package jmri.jmrix.loconet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.GuardedBy;

import jmri.DccLocoAddress;
import jmri.Disposable;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;

/**
 * The speed and direction commanded for each loco on a LocoNet layout, from
 * the command station's slots as their messages cross LocoNet: every
 * throttle's, not only JMRI's.
 * <p>
 * A command station gives each loco it drives a slot, and every speed and
 * direction command for the loco names the slot, whichever throttle sent it.
 * This source learns each slot's loco address when the slot is read or
 * written, and then reports, by loco address:
 * <ul>
 * <li>each change of speed or direction, and the speed and direction of a
 * slot when it is taken into use;</li>
 * <li>an emergency stop of every loco (OPC_IDLE), as an emergency stop of each
 * slot's loco;</li>
 * <li>a slot no longer in use (set common, idle or free, or given to another
 * address) as the release of its loco.</li>
 * </ul>
 * Speeds are read by the slot's speed step mode, as JMRI's own LocoNet
 * throttle reads them. A speed or direction command for a slot not in use is
 * reported too, since something is driving that loco.
 * <p>
 * It only listens; it sends nothing. A slot becomes known when its data is
 * read or written on LocoNet, as when a throttle takes a loco, or when JMRI
 * reads slots (one at a time as it needs them, or all of them from Slot
 * Monitor). Until a slot is known, a command for it is ignored, and
 * {@link #hearsEveryCab(LocoAddress)} says no. A loco linked into a command station
 * consist is driven through the consist's top slot, and is reported under
 * that slot's address.
 * <p>
 * Listeners are told on the thread LocoNet messages are delivered on, with the
 * time the message was received.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class LnLocoSpeedSource implements LocoSpeedSource, LocoNetListener, Disposable {

    /** What is known of one slot. */
    private static final class Known {

        final LocoNetSlot slot;
        DccLocoAddress address;
        float speed;
        boolean forward;
        /**
         * Whether the slot is in use (its status LOCO_IN_USE) and its loco
         * has been reported as driven from it; when the slot stops being in
         * use, or is given to another address, the loco is reported released.
         */
        boolean held;

        Known(int number) {
            slot = new LocoNetSlot(number);
        }
    }

    /**
     * A report to listeners, worked out while synchronized on this source and
     * made after leaving the synchronized method, so that no listener is
     * called while this source's monitor is held.
     */
    private static final class Report {

        final DccLocoAddress address;
        final boolean released;
        final float speed;
        final boolean forward;

        Report(DccLocoAddress address, boolean released, float speed, boolean forward) {
            this.address = address;
            this.released = released;
            this.speed = speed;
            this.forward = forward;
        }
    }

    @CheckForNull
    private final LnTrafficController tc;
    @CheckForNull
    private final SlotManager slotManager;
    @GuardedBy("this")
    private final Map<Integer, Known> slots = new HashMap<>();
    @GuardedBy("this")
    private final Set<Integer> unknownCommanded = new HashSet<>();
    @GuardedBy("this")
    private boolean listening;
    private final CopyOnWriteArrayList<LocoSpeedSource.Listener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Start listening to a LocoNet connection's traffic. A connection with no
     * traffic controller or slot manager (as yet) is not listened to.
     *
     * @param memo the connection
     */
    public LnLocoSpeedSource(@Nonnull LocoNetSystemConnectionMemo memo) {
        this.slotManager = memo.getSlotManager();
        this.tc = slotManager == null ? null : memo.getLnTrafficController();
        synchronized (this) {
            listening = tc != null;
        }
        if (tc != null) {
            tc.addLocoNetListener(LocoNetInterface.ALL, this);
        }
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
            Known k = slots.values().stream().filter(x -> x.held && address.equals(x.address)).findFirst()
                    .orElse(null);
            if (k == null) {
                return;
            }
            speed = k.speed;
            forward = k.forward;
        }
        listener.speedCommanded(address, speed, forward, System.nanoTime());
    }

    /**
     * Follow one LocoNet message.
     * {@inheritDoc}
     */
    @Override
    public void message(LocoNetMessage m) {
        if (slotManager == null || m == null || m.getNumDataElements() < 2) {
            return;
        }
        long timeNanos = m.getReceivedTime();
        List<Report> reports;
        if (m.getOpCode() == LnConstants.OPC_IDLE) {
            reports = allStopped();
        } else {
            int number = slotManager.findSlotFromMessage(m);
            if (number <= 0 || isSystemSlot(number)) {
                return;
            }
            reports = slotChanged(number, m);
        }
        for (Report r : reports) {
            tell(r, timeNanos);
        }
    }

    /**
     * Whether a slot number is one of the command station's own, not a loco's.
     *
     * @param number the slot number
     * @return true for the system slots
     */
    static boolean isSystemSlot(int number) {
        return (number > 120 && number < 128) || (number > 247 && number < 257) || (number > 375 && number < 385);
    }

    private synchronized List<Report> slotChanged(int number, @Nonnull LocoNetMessage m) {
        List<Report> reports = new ArrayList<>();
        Known k = slots.computeIfAbsent(number, Known::new);
        try {
            k.slot.setSlot(m);
        } catch (LocoNetException e) {
            return reports; // not a slot message this source follows
        }
        int op = m.getOpCode();
        if (op == LnConstants.OPC_SL_RD_DATA || op == LnConstants.OPC_WR_SL_DATA
                || op == LnConstants.OPC_EXP_RD_SL_DATA || op == LnConstants.OPC_EXP_WR_SL_DATA) {
            unknownCommanded.remove(number);
            DccLocoAddress address = toAddress(k.slot.locoAddr());
            if (k.held && k.address != null && !k.address.equals(address)) {
                reports.add(new Report(k.address, true, 0f, true)); // the slot now drives another loco
                k.held = false;
            }
            k.address = address;
        } else if (k.address == null) {
            if (isCommand(op)) {
                unknownCommanded.add(number); // a throttle this source can't follow yet
            }
            return reports;
        }
        boolean inUse = k.slot.slotStatus() == LnConstants.LOCO_IN_USE;
        float speed = toSpeedSetting(k.slot.speed(), k.slot.decoderType());
        boolean forward = k.slot.isForward();
        boolean changed = Float.compare(speed, k.speed) != 0 || forward != k.forward;
        k.speed = speed;
        k.forward = forward;
        if (k.held && !inUse) {
            k.held = false;
            reports.add(new Report(k.address, true, 0f, true));
        } else if (inUse && !k.held) {
            k.held = true;
            reports.add(new Report(k.address, false, speed, forward));
        } else if (changed && (k.held || isCommand(op))) {
            reports.add(new Report(k.address, false, speed, forward));
        }
        return reports;
    }

    private static boolean isCommand(int op) {
        return op == LnConstants.OPC_LOCO_SPD || op == LnConstants.OPC_LOCO_DIRF
                || op == LnConstants.OPC_EXP_SEND_FUNCTION_OR_SPEED_AND_DIR;
    }

    private synchronized List<Report> allStopped() {
        List<Report> reports = new ArrayList<>();
        for (Known k : slots.values()) {
            if (k.held && k.address != null && k.speed >= 0) {
                k.speed = -1f;
                reports.add(new Report(k.address, false, -1f, k.forward));
            }
        }
        return reports;
    }

    private void tell(@Nonnull Report r, long timeNanos) {
        for (LocoSpeedSource.Listener l : listeners) {
            try {
                if (r.released) {
                    l.released(r.address, timeNanos);
                } else {
                    l.speedCommanded(r.address, r.speed, r.forward, timeNanos);
                }
            } catch (RuntimeException e) {
                log.error("A loco speed listener failed on {}", r.address, e);
            }
        }
    }

    /**
     * A slot's loco address, as JMRI's LocoNet throttle gives it: an address
     * above 127 is long.
     *
     * @param address the slot's address
     * @return the loco address
     */
    @Nonnull
    static DccLocoAddress toAddress(int address) {
        return new DccLocoAddress(address, address > 127);
    }

    /**
     * Read a slot's speed as a throttle's speed setting, as JMRI's LocoNet
     * throttle does.
     *
     * @param speed       the slot's speed: 0 to 127
     * @param decoderType the slot's speed step mode, as
     *                    {@link LocoNetSlot#decoderType()} gives it
     * @return the speed setting, 0 to 1, or -1 for an emergency stop
     */
    static float toSpeedSetting(int speed, int decoderType) {
        if (speed == 0) {
            return 0f;
        }
        if (speed == 1) {
            return -1f;
        }
        switch (decoderType) {
            case LnConstants.DEC_MODE_28:
            case LnConstants.DEC_MODE_28A:
            case LnConstants.DEC_MODE_28TRI:
                return speed <= 15 ? 0f : Math.min(((speed - 12) / 4f) / 28f, 1f);
            case LnConstants.DEC_MODE_14:
                return speed <= 15 ? 0f : Math.min(((speed - 8) / 8f) / 14f, 1f);
            default:
                return (speed - 1) / 126f;
        }
    }

    /**
     * Every throttle's commands cross LocoNet to the command station, so a
     * DCC loco is followed whichever throttle drives it, as long as this
     * source is listening and knows the slot of every command it has seen.
     * While a slot has been commanded but not yet read, some throttle's
     * commands are not followed, so it says no.
     * {@inheritDoc}
     */
    @Override
    public synchronized boolean hearsEveryCab(@Nonnull LocoAddress address) {
        LocoAddress.Protocol p = address.getProtocol();
        return listening && unknownCommanded.isEmpty()
                && (p == LocoAddress.Protocol.DCC || p == LocoAddress.Protocol.DCC_SHORT
                        || p == LocoAddress.Protocol.DCC_LONG);
    }

    /**
     * Stop listening.
     */
    @Override
    public void dispose() {
        if (tc != null) {
            tc.removeLocoNetListener(LocoNetInterface.ALL, this);
        }
        listeners.clear();
        synchronized (this) {
            listening = false;
            slots.clear();
            unknownCommanded.clear();
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LnLocoSpeedSource.class);
}
