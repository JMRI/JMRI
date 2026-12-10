package jmri.jmrix.direct.simulator.simulatedtrains;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.annotation.Nonnull;
import javax.annotation.concurrent.NotThreadSafe;

/**
 * Reads DCC packets back from the serial bytes the Direct connection sends,
 * as a decoder would read the track signal they make.
 * <p>
 * Each serial byte is sent as a start bit (low), its 8 bits least
 * significant first, and a stop bit (high), at 19200 baud, so each serial
 * bit is half of a DCC "1": a DCC 1 is one serial bit low then one high, and
 * a DCC 0 at least two low then at least two high. Between bytes the line
 * stays high. A DCC bit is known as soon as its low part ends: one serial
 * bit low is a 1, more is a 0.
 * <p>
 * Packets are framed as the NMRA standard (S-9.2) gives: a preamble of at
 * least 10 ones, a 0, then bytes each followed by a 0, the last followed by
 * a 1. A packet whose bytes don't give 0 when exclusive-ORed together, as
 * its error byte makes them, is dropped, as a decoder drops it.
 * <p>
 * Bytes may come in any number of pieces; what is read carries on from one
 * piece to the next.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@NotThreadSafe
final class DccSignalReader {

    /** The fewest preamble ones a decoder takes as a preamble. */
    static final int PREAMBLE_ONES = 10;

    private final Consumer<int[]> packets;

    /** Serial bits low so far in the current DCC bit, or 0 while the line is high. */
    private int low = 0;

    private enum State {
        PREAMBLE, BYTE, SEPARATOR
    }

    private State state = State.PREAMBLE;
    private int ones = 0;
    private int bits = 0;
    private int current = 0;
    private final List<Integer> bytes = new ArrayList<>();

    /**
     * @param packets told of each whole packet read, its error byte included
     */
    DccSignalReader(@Nonnull Consumer<int[]> packets) {
        this.packets = packets;
    }

    /**
     * Read serial bytes, in the order sent.
     *
     * @param serial the bytes, each 0 to 255
     */
    void read(@Nonnull int[] serial) {
        for (int b : serial) {
            level(false); // start bit
            for (int i = 0; i < 8; i++) {
                level(((b >> i) & 1) != 0);
            }
            level(true); // stop bit
        }
    }

    /**
     * One serial bit's level on the line.
     */
    private void level(boolean high) {
        if (!high) {
            low++;
        } else if (low > 0) {
            dccBit(low == 1 ? 1 : 0);
            low = 0;
        }
    }

    /**
     * One DCC bit, read.
     */
    private void dccBit(int bit) {
        switch (state) {
            case PREAMBLE:
                if (bit == 1) {
                    ones++;
                } else {
                    if (ones >= PREAMBLE_ONES) {
                        state = State.BYTE;
                        bits = 0;
                        current = 0;
                        bytes.clear();
                    }
                    ones = 0;
                }
                break;
            case BYTE:
                current = (current << 1) | bit;
                if (++bits == 8) {
                    bytes.add(current);
                    state = State.SEPARATOR;
                }
                break;
            case SEPARATOR:
                if (bit == 0) {
                    state = State.BYTE;
                    bits = 0;
                    current = 0;
                } else {
                    end();
                    state = State.PREAMBLE;
                    ones = 1; // the end bit can be the first of the next preamble
                }
                break;
            default:
                break;
        }
    }

    private void end() {
        int check = 0;
        int[] packet = new int[bytes.size()];
        for (int i = 0; i < packet.length; i++) {
            packet[i] = bytes.get(i);
            check ^= packet[i];
        }
        if (packet.length >= 2 && check == 0) {
            packets.accept(packet);
        }
    }
}
