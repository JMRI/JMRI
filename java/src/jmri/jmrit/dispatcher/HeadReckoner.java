package jmri.jmrit.dispatcher;

import java.util.TimerTask;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;

/**
 * Reckons how far a train's head is into the Block it is in, from its speed
 * since it entered the Block, so that a train stopped part way along a Block
 * starts from there when it next stops by distance, not from the start of
 * the Block.
 * <p>
 * The reckoning starts at 0 each time the head enters a Block, and is kept
 * while the train is stopped. It is used only for the Block and direction it
 * was started for: after a reversal, or in another Block, the head is taken
 * to be at the start of its Block, as without reckoning.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
final class HeadReckoner {

    /** How often the distance travelled is reckoned, in milliseconds. */
    static final long RECKON_INTERVAL_MS = 100;

    private final DoubleSupplier speedMmPerSecond;
    private final LongSupplier clock;
    private TimerTask task = null;
    private Block block = null;
    private boolean forward = true;
    private double mm = 0.0;
    private long lastNanos;

    /**
     * @param speedMmPerSecond the train's speed now, mm/s
     * @param clock            the time now, ns
     */
    HeadReckoner(@Nonnull DoubleSupplier speedMmPerSecond, @Nonnull LongSupplier clock) {
        this.speedMmPerSecond = speedMmPerSecond;
        this.clock = clock;
        this.lastNanos = clock.getAsLong();
    }

    /**
     * Start reckoning, every {@link #RECKON_INTERVAL_MS}.
     */
    synchronized void start() {
        if (task == null) {
            task = new TimerTask() {
                @Override
                public void run() {
                    reckon();
                }
            };
            jmri.util.TimerUtil.scheduleAtFixedRate(task, RECKON_INTERVAL_MS, RECKON_INTERVAL_MS);
        }
    }

    /**
     * The head has entered a Block: reckon from its start.
     *
     * @param b       the Block
     * @param isForward the direction of travel
     */
    synchronized void headEntered(@Nonnull Block b, boolean isForward) {
        reckon();
        block = b;
        forward = isForward;
        mm = 0.0;
    }

    /**
     * Add the distance travelled since the last reckoning.
     */
    synchronized void reckon() {
        long now = clock.getAsLong();
        double seconds = (now - lastNanos) / 1.0e9;
        lastNanos = now;
        if (block != null && seconds > 0.0) {
            mm += Math.max(0.0, speedMmPerSecond.getAsDouble()) * seconds;
        }
    }

    /**
     * @param b         a Block
     * @param isForward the direction of travel
     * @return true if the head was seen to enter the Block that way and has
     *         been reckoned from its start since
     */
    synchronized boolean isReckoningIn(@CheckForNull Block b, boolean isForward) {
        return b != null && b == block && isForward == forward;
    }

    /**
     * How far the head is into a Block.
     *
     * @param b         the Block the head is in
     * @param isForward the direction of travel
     * @return the distance reckoned, mm, no more than the Block's length if
     *         known; 0 if the reckoning is not for this Block and direction
     */
    synchronized float mmInto(@CheckForNull Block b, boolean isForward) {
        reckon();
        if (b == null || b != block || isForward != forward) {
            return 0.0f;
        }
        float length = b.getLengthMm();
        return (float) (length > 0.0f ? Math.min(mm, length) : mm);
    }

    /**
     * Stop reckoning.
     */
    synchronized void dispose() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        block = null;
    }

}
