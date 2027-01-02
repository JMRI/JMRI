package jmri.jmrit.trainrecord;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockPower;
import jmri.InstanceManager;
import jmri.TrainRecord.SpeedCommand;

/**
 * What a cut in track power means for a train: it stops at once, whatever it
 * was last commanded, and its detectors say nothing until power is back. Power
 * is as {@link BlockPower} has it; while that isn't known, nothing here
 * applies.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class PowerCuts {

    private PowerCuts() {
    }

    private static List<BlockPower.Cut> cuts(@Nonnull Block block) {
        return InstanceManager.getDefault(BlockPower.class).getCuts(block);
    }

    /**
     * The commands as a loco obeys them, for the likeliest place of its train:
     * it stops dead as power goes, and starts again from rest, to the speed it
     * was last commanded, as power comes back.
     *
     * @param commands the commands for the loco, oldest first
     * @param block    the Block the train leads in
     * @return the commands with each cut among them, oldest first
     */
    @Nonnull
    static List<SpeedCommand> obeyed(@Nonnull List<SpeedCommand> commands, @Nonnull Block block) {
        List<BlockPower.Cut> cuts = cuts(block);
        if (cuts.isEmpty() || commands.isEmpty()) {
            return commands;
        }
        List<SpeedCommand> out = new ArrayList<>(commands);
        for (BlockPower.Cut cut : cuts) {
            SpeedCommand before = null; // in force as power went
            SpeedCommand after = null; // in force as it came back
            List<SpeedCommand> during = new ArrayList<>();
            for (SpeedCommand c : out) {
                if (c.getTimeNanos() < cut.getFromNanos()) {
                    before = c.isRelease() ? before : c;
                } else if (c.getTimeNanos() < cut.getToNanos()) {
                    during.add(c);
                }
            }
            after = before;
            for (SpeedCommand c : during) {
                after = c.isRelease() ? after : c;
            }
            out.removeAll(during);
            int at = 0;
            while (at < out.size() && out.get(at).getTimeNanos() < cut.getFromNanos()) {
                at++;
            }
            if (before != null) {
                out.add(at++, at(before, -1.0f, before.isForward(), cut.getFromNanos()));
            }
            for (SpeedCommand c : during) {
                // the direction it is told counts, though it stands
                out.add(at++, at(c, -1.0f, c.isForward(), c.getTimeNanos()));
            }
            if (after != null && cut.getToNanos() != Long.MAX_VALUE) {
                out.add(at, at(after, after.getSpeedSetting(), after.isForward(), cut.getToNanos()));
            }
        }
        return out;
    }

    private static SpeedCommand at(SpeedCommand c, float speed, boolean forward, long timeNanos) {
        return new SpeedCommand(c.getAddress(), speed, forward, false, timeNanos, c.getTime());
    }

    /**
     * Until when a train that entered a Block is sure to have gone on: until
     * power was first off since. Whether it went on by itself when power came
     * back isn't known, so nothing after that is sure until it is seen to enter
     * the next Block.
     *
     * @param block      the Block
     * @param sinceNanos when it entered it
     * @param nowNanos   the moment asked about
     * @return the earlier of that moment and of power going off
     */
    static long sureUntil(@Nonnull Block block, long sinceNanos, long nowNanos) {
        long until = nowNanos;
        for (BlockPower.Cut cut : cuts(block)) {
            if (cut.getToNanos() > sinceNanos) {
                until = Math.min(until, Math.max(sinceNanos, cut.getFromNanos()));
            }
        }
        return until;
    }

    /**
     * Whether power was off for any of a train's way during a time, so that
     * nothing can be learned from how long it took.
     *
     * @param blocks    the Blocks of the way
     * @param fromNanos the start of the time
     * @param toNanos   the end of it
     * @return true if it was
     */
    static boolean anyBetween(@Nonnull Iterable<Block> blocks, long fromNanos, long toNanos) {
        for (Block b : blocks) {
            for (BlockPower.Cut cut : cuts(b)) {
                if (cut.getFromNanos() < toNanos && cut.getToNanos() > fromNanos) {
                    return true;
                }
            }
        }
        return false;
    }
}
