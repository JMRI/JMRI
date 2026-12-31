package jmri.jmrit.simulation;

import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

import jmri.DccLocoAddress;
import jmri.SpeedStepMode;
import jmri.jmrit.simulation.SimulatedSpeedSource.Command;

/**
 * Reads speed and direction instructions from DCC packets, as the NMRA
 * standard for them (S-9.2 and S-9.2.1) gives, for simulators that see the
 * packets a command station is sent or puts on the track: the 128 speed step
 * instruction (0x3F and a speed byte: 0 stop, 1 emergency stop, 2 to 127
 * steps 1 to 126, bit 7 forward), and the 14 and 28 speed step instruction
 * (01DCSSSS, read in 28 steps, as JMRI sends it: 0 and 1 stop, 2 and 3
 * emergency stop, 4 to 31 steps 1 to 28, with C the least significant bit).
 * <p>
 * The packets are read here, not with JMRI's own packet code, so a fault
 * there shows as a train moving differently from what was asked.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class DccPackets {

    private DccPackets() {
    }

    /**
     * A speed and direction instruction for one loco.
     */
    @Immutable
    public static final class SpeedInstruction {

        private final DccLocoAddress address;
        private final Command command;

        SpeedInstruction(@Nonnull DccLocoAddress address, @Nonnull Command command) {
            this.address = Objects.requireNonNull(address, "address");
            this.command = Objects.requireNonNull(command, "command");
        }

        /** @return the loco it is for */
        @Nonnull
        public DccLocoAddress getAddress() {
            return address;
        }

        /** @return what it tells the loco */
        @Nonnull
        public Command getCommand() {
            return command;
        }
    }

    /**
     * Read a DCC packet for a speed and direction instruction.
     *
     * @param p         the packet's bytes, with or without its error byte
     * @param timeNanos when it was received
     * @return the instruction, or null if the packet is not one: a
     *         broadcast, accessory or other packet, or too short
     */
    @CheckForNull
    public static SpeedInstruction speedInstruction(@Nonnull int[] p, long timeNanos) {
        if (p.length < 2) {
            return null;
        }
        DccLocoAddress address;
        int i;
        if (p[0] >= 1 && p[0] <= 127) {
            address = new DccLocoAddress(p[0], false);
            i = 1;
        } else if (p[0] >= 0xC0 && p[0] <= 0xE7) {
            address = new DccLocoAddress(((p[0] & 0x3F) << 8) | p[1], true);
            i = 2;
        } else {
            return null; // broadcast, accessory or other packet
        }
        if (i >= p.length) {
            return null;
        }
        int instruction = p[i];
        if (instruction == 0x3F && i + 1 < p.length) {
            int b = p[i + 1];
            return new SpeedInstruction(address,
                    speed(b & 0x7F, (b & 0x80) != 0, SpeedStepMode.NMRA_DCC_128, timeNanos));
        } else if ((instruction & 0xC0) == 0x40) {
            int v = ((instruction & 0x0F) << 1) | ((instruction >> 4) & 1);
            return new SpeedInstruction(address,
                    speed(v, (instruction & 0x20) != 0, SpeedStepMode.NMRA_DCC_28, timeNanos));
        }
        return null;
    }

    /**
     * A speed value, as a decoder in that speed step mode receives it. A value
     * beyond the mode's range is taken as its top step.
     *
     * @param value     the speed value without its direction bit: in 128
     *                  steps 0 stop, 1 emergency stop, 2 to 127 steps 1 to
     *                  126; in 28 steps 0 and 1 stop, 2 and 3 emergency stop,
     *                  4 to 31 steps 1 to 28; in 14 steps 0 stop, 1
     *                  emergency stop, 2 to 15 steps 1 to 14
     * @param forward   true for forward
     * @param mode      the speed step mode
     * @param timeNanos when it was received
     * @return the command
     */
    @Nonnull
    public static Command speed(int value, boolean forward, @Nonnull SpeedStepMode mode, long timeNanos) {
        boolean estop;
        int step;
        if (mode == SpeedStepMode.NMRA_DCC_28) {
            estop = value == 2 || value == 3;
            step = value < 4 ? 0 : value - 3;
        } else {
            estop = value == 1;
            step = value < 2 ? 0 : value - 1;
        }
        SpeedStepMode m = (mode == SpeedStepMode.NMRA_DCC_28 || mode == SpeedStepMode.NMRA_DCC_14)
                ? mode : SpeedStepMode.NMRA_DCC_128;
        return new Command(Math.min(step, m.numSteps), m, forward, estop, timeNanos);
    }
}
