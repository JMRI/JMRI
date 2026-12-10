package jmri.jmrix.direct.simulator.simulatedtrains;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.DccLocoAddress;
import jmri.InvokeOnAnyThread;
import jmri.jmrit.simulation.DccPackets;
import jmri.jmrit.simulation.SimulatedSpeedSource;
import jmri.jmrix.direct.simulator.SimulatorAdapter;

/**
 * Speed commands for simulated trains from a Direct Simulator connection:
 * what each loco is told by the DCC signal the Direct connection sends as
 * serial bytes, read back here ({@link DccSignalReader}) as a decoder would
 * read it, not with JMRI's Direct code, so a fault there shows as a train
 * moving differently from what was asked. Speed and direction instructions
 * are read by {@link DccPackets}.
 * <p>
 * A loco keeps its last command when it is sent nothing more, as a decoder
 * keeps running.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@javax.annotation.concurrent.ThreadSafe
public class DirectSimulatedSpeedSource implements SimulatedSpeedSource, SimulatorAdapter.MessageListener {

    private final Map<DccLocoAddress, Command> commands = new ConcurrentHashMap<>();
    private final List<CommandListener> listeners = new CopyOnWriteArrayList<>();
    private long readNanos = 0;
    private final DccSignalReader reader = new DccSignalReader(p -> {
        DccPackets.SpeedInstruction s = DccPackets.speedInstruction(p, readNanos);
        if (s != null) {
            received(s.getAddress(), s.getCommand());
        }
    });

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
    public synchronized void messageReceived(int[] bytes, long timeNanos) {
        readNanos = timeNanos;
        reader.read(bytes);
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
