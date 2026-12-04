package jmri.jmrix.tams.simulator.simulatedtrains;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.DccLocoAddress;
import jmri.InvokeOnAnyThread;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.SimulatedSpeedSource;
import jmri.jmrix.tams.simulator.SimulatorAdapter;

/**
 * Speed commands for simulated trains from a TAMS Simulator connection: what
 * each loco is told by the commands the simulated command station is sent,
 * read here as the P50X text command set gives them, not with JMRI's TAMS
 * code, so a fault there shows as a train moving differently from what was
 * asked.
 * <p>
 * The locomotive command is {@code xL address, speed, light, direction, F1,
 * F2, F3, F4}, ended by a carriage return, any field after the address left
 * out or empty to leave it as it was. The speed is 0 to 127: 0 stop, 1
 * emergency stop, 2 to 127 the loco's steps 1 to 126 of 128-step mode. The
 * direction is {@code f} (forward) or {@code r}. A command with no speed
 * changes nothing the decoder moves by; binary commands are not loco speed
 * commands.
 * <p>
 * P50X has no long and short addresses of the same number: a loco is found by
 * its number alone. A loco keeps its last command when it is sent nothing
 * more, as a decoder keeps running.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@javax.annotation.concurrent.ThreadSafe
public class TamsSimulatedSpeedSource implements SimulatedSpeedSource, SimulatorAdapter.MessageListener {

    private final Map<Integer, Command> commands = new ConcurrentHashMap<>();
    private final List<CommandListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * {@inheritDoc}
     */
    @Override
    @CheckForNull
    @InvokeOnAnyThread
    public Command getCommand(@Nonnull DccLocoAddress address) {
        return commands.get(address.getNumber());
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
        StringBuilder text = new StringBuilder();
        for (String w : message.trim().split("\\s+")) {
            try {
                text.append((char) (Integer.parseInt(w, 16) & 0xFF));
            } catch (NumberFormatException e) {
                return; // not bytes
            }
        }
        for (String command : text.toString().split("\r")) {
            if (command.startsWith("xL ")) {
                locoCommand(command.substring(3), timeNanos);
            }
        }
    }

    private void locoCommand(String fields, long timeNanos) {
        String[] f = fields.split(",", -1);
        int address;
        int speed;
        try {
            address = Integer.parseInt(f[0].trim());
            if (f.length < 2 || f[1].trim().isEmpty()) {
                return; // no speed: lights or functions only
            }
            speed = Integer.parseInt(f[1].trim());
        } catch (NumberFormatException e) {
            return;
        }
        if (speed < 0 || speed > 127) {
            return;
        }
        Command old = commands.get(address);
        boolean forward = (old == null) || old.isForward();
        if (f.length >= 4) {
            String d = f[3].trim();
            if (d.equals("f")) {
                forward = true;
            } else if (d.equals("r")) {
                forward = false;
            }
        }
        boolean estop = speed == 1;
        int step = speed < 2 ? 0 : speed - 1;
        received(address, new Command(step, SpeedStepMode.NMRA_DCC_128, forward, estop, timeNanos));
    }

    private void received(int address, Command now) {
        Command old = commands.get(address);
        if (old != null && old.getSpeedStep() == now.getSpeedStep() && old.getMode() == now.getMode()
                && old.isForward() == now.isForward() && old.isEmergencyStop() == now.isEmergencyStop()) {
            return; // the same command again: nothing changes for the decoder
        }
        commands.put(address, now);
        DccLocoAddress a = new DccLocoAddress(address, address >= 100);
        for (CommandListener l : listeners) {
            l.commandChanged(a);
        }
    }
}
