package jmri.jmrix.sprog.simulator.simulatedtrains;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.DccLocoAddress;
import jmri.InvokeOnAnyThread;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.DccPackets;
import jmri.jmrit.simulation.SimulatedSpeedSource;
import jmri.jmrix.sprog.simulator.SimulatorAdapter;

/**
 * Speed commands for simulated trains from a SPROG Simulator connection: what
 * each loco is told by the messages the simulated SPROG receives, read
 * here, not with JMRI's SPROG code, so a fault there shows as a train
 * moving differently from what was asked.
 * <ul>
 * <li>As a command station, the SPROG is sent DCC packets, {@code O} and the
 * packet's bytes in hexadecimal. Speed and direction instructions are read
 * as the NMRA standard for them (S-9.2 and S-9.2.1) gives: the 128 speed step
 * instruction (0x3F and a speed byte: 0 stop, 1 emergency stop, 2 to 127
 * steps 1 to 126, bit 7 forward), and the 14 and 28 speed step instruction
 * (01DCSSSS, read in 28 steps, as JMRI sends it: 0 and 1 stop, 2 and 3
 * emergency stop, 4 to 31 steps 1 to 28, with C the least significant
 * bit).</li>
 * <li>As a programmer with one throttle, the SPROG is told the address
 * ({@code A n}, {@code A n 0} for a long address), the speed step mode
 * ({@code M h200} 14, {@code M h400} 28, {@code M h800} 128), and the speed
 * ({@code >n} forward or {@code <n} reverse, n the speed value in that
 * mode's form, without the direction bit).</li>
 * </ul>
 * A loco keeps its last command when it is sent nothing more, as a decoder
 * keeps running.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@javax.annotation.concurrent.ThreadSafe
public class SprogSimulatedSpeedSource implements SimulatedSpeedSource, SimulatorAdapter.MessageListener {

    private final Map<DccLocoAddress, Command> commands = new ConcurrentHashMap<>();
    private final List<CommandListener> listeners = new CopyOnWriteArrayList<>();
    // the programmer-mode throttle's address and speed step mode
    private volatile DccLocoAddress throttleAddress = null;
    private volatile SpeedStepMode throttleMode = SpeedStepMode.NMRA_DCC_128;

    /**
     * {@inheritDoc}
     */
    @Override
    @CheckForNull
    @InvokeOnAnyThread
    public Command getCommand(@Nonnull DccLocoAddress address) {
        return commands.get(address);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnAnyThread
    public void addCommandListener(@Nonnull CommandListener listener) {
        listeners.add(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnAnyThread
    public void removeCommandListener(@Nonnull CommandListener listener) {
        listeners.remove(listener);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @InvokeOnAnyThread
    public synchronized void messageReceived(String message, long timeNanos) {
        String m = message.trim();
        if (m.isEmpty()) {
            return;
        }
        String[] w = m.split("\\s+");
        try {
            switch (m.charAt(0)) {
                case 'O':
                    int[] packet = new int[w.length - 1];
                    for (int i = 1; i < w.length; i++) {
                        packet[i - 1] = Integer.parseInt(w[i], 16);
                    }
                    packet(packet, timeNanos);
                    break;
                case 'A':
                    int n = Integer.parseInt(w[1]);
                    throttleAddress = new DccLocoAddress(n, w.length > 2);
                    break;
                case 'M':
                    int mode = Integer.parseInt(w[1].substring(1), 16);
                    throttleMode = ((mode & 0x800) != 0) ? SpeedStepMode.NMRA_DCC_128
                            : ((mode & 0x400) != 0) ? SpeedStepMode.NMRA_DCC_28
                            : ((mode & 0x200) != 0) ? SpeedStepMode.NMRA_DCC_14 : throttleMode;
                    break;
                case '>':
                case '<':
                    DccLocoAddress a = throttleAddress;
                    if (a != null) {
                        int v = Integer.parseInt(m.substring(1).trim());
                        received(a, DccPackets.speed(v, m.charAt(0) == '>', throttleMode, timeNanos));
                    }
                    break;
                default:
                    break;
            }
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            // not a message that moves a loco
        }
    }

    /**
     * Read a DCC packet for a speed and direction instruction.
     *
     * @param p         the packet's bytes, with or without its error byte
     * @param timeNanos when it was received
     */
    private void packet(int[] p, long timeNanos) {
        DccPackets.SpeedInstruction s = DccPackets.speedInstruction(p, timeNanos);
        if (s != null) {
            received(s.getAddress(), s.getCommand());
        }
    }

    private void received(DccLocoAddress address, Command now) {
        Command old = commands.get(address);
        if (old != null && old.getSpeedStep() == now.getSpeedStep() && old.getMode() == now.getMode()
                && old.isForward() == now.isForward() && old.isEmergencyStop() == now.isEmergencyStop()) {
            return; // the same packet again: nothing changes for the decoder
        }
        commands.put(address, now);
        for (CommandListener l : listeners) {
            l.commandChanged(address);
        }
    }
}
