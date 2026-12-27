package jmri.jmrit.trainrecord;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.InvokeOnLayoutThread;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecord.End;
import jmri.TrainRecord.SpeedCommand;
import jmri.TrainRecord.TrailEntry;
import jmri.jmrit.roster.RosterEntry;

/**
 * The Blocks a train's leading end may have gone on into with nothing to show
 * it, whether or not the rest of the train is still seen:
 * <ul>
 * <li>Blocks with no detector (or ghost Blocks), as far as the next Block with
 * one;</li>
 * <li>where the next Block has a detector, that Block, as its detector may
 * have failed.</li>
 * </ul>
 * It may have, once its lead loco's speed profile and the speeds it was sent
 * could have taken it to the end of the Block it was last seen to enter. With
 * no estimate of that, as with no speed profile or for a train just placed, it
 * may be in Blocks with no detector once it has been told to move, at both ends
 * if it isn't known which leads. A Block with a detector is then not counted,
 * or every such train would be held in the Block ahead of it all the time.
 * <p>
 * Once it has stopped, a Block with a detector is counted only if it is past the
 * end of its Block even by those speeds slowed as far as it may run below its
 * profile ({@link TrainPositionEstimator#leastSpeedFactor}). One that stands
 * near the end of its Block is often reckoned to have gone a little past it,
 * and would otherwise hold the track ahead of it for as long as it stood.
 * <p>
 * Once it has been told to turn back and run, where it is in its Blocks isn't
 * known until it is next seen to enter one, so it may have gone on at either
 * end.
 * <p>
 * A train whose length isn't known is taken to be no longer than its detected
 * part, as in {@link TrainExtent}: while it is seen in the Block it leads in,
 * all of it is there.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class UnseenAhead {

    private UnseenAhead() {
    }

    /**
     * @param record   a placed train's record
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     * @return the Blocks, each with the end of the train that may be there
     */
    @Nonnull
    @InvokeOnLayoutThread
    static Map<Block, End> of(@Nonnull TrainRecord record, long nowNanos) {
        Map<Block, End> found = new LinkedHashMap<>();
        List<Block> blocks = record.getBlocks();
        List<TrailEntry> trail = record.getTrail();
        BasicRosterEntry lead = record.getFirstRosterEntry();
        LocoAddress address = lead == null ? null : lead.getDccLocoAddress();
        if (blocks.isEmpty() || trail.isEmpty() || address == null) {
            return found;
        }
        TrailEntry last = trail.get(trail.size() - 1);
        List<SpeedCommand> since = commandsSince(record.getCommands(address), last.getTimeNanos());
        boolean turned = since.stream()
                .anyMatch(c -> c.isForward() != since.get(0).isForward() && c.getSpeedSetting() > 0);
        TrainPositionEstimate estimate = lead instanceof RosterEntry && ((RosterEntry) lead).getSpeedProfile() != null
                ? TrainPositionEstimator.estimateDetected(record,
                        TrainPositionEstimator.Momentum.fromRoster((RosterEntry) lead), nowNanos)
                : null;
        double through = TrainPositionEstimator.lengthOn(last.getBlock(), last.getFrom());
        boolean measured = estimate != null && through > 0;
        boolean mayHaveGoneOn = estimate != null && measured ? estimate.isLimitedByBlock()
                : since.stream().anyMatch(c -> c.getSpeedSetting() > 0);
        if (!mayHaveGoneOn) {
            return found;
        }
        End leading = record.isFrontKnown() && !turned ? record.getLeadingEnd() : null;
        boolean intoDetected = TrainExtent.hasStopped(record, nowNanos)
                ? estimate != null && measured && estimate.getUnlimitedMinMm()
                        * TrainPositionEstimator.leastSpeedFactor(record) > through : measured || turned;
        int rear = blocks.size() - 1;
        if (record.getHoldingLength() == null
                && blocks.get(leading == End.REAR ? rear : 0).getState() == Block.OCCUPIED) {
            return found;
        }
        Block cameFrom = leading != null && rear == 0 && last.getBlock() == blocks.get(0) ? last.getFrom() : null;
        if (leading != End.REAR) {
            goOn(blocks.get(0), rear > 0 ? blocks.get(1) : cameFrom, End.FRONT, intoDetected, blocks, found);
        }
        if (leading != End.FRONT) {
            goOn(blocks.get(rear), rear > 0 ? blocks.get(rear - 1) : cameFrom, End.REAR, intoDetected, blocks, found);
        }
        return found;
    }

    /**
     * @return the commands obeyed since a moment: the one in force then, and
     *         those after it
     */
    private static List<SpeedCommand> commandsSince(List<SpeedCommand> commands, long timeNanos) {
        List<SpeedCommand> since = new ArrayList<>();
        for (SpeedCommand c : commands) {
            if (!c.isRelease()) {
                if (c.getTimeNanos() <= timeNanos) {
                    since.clear();
                }
                since.add(c);
            }
        }
        return since;
    }

    /**
     * Go on from a Block along the paths that are set, through each Block with
     * no detector.
     *
     * @param intoDetected true to count a next Block that has a detector
     */
    private static void goOn(Block from, @CheckForNull Block cameFrom, End end, boolean intoDetected,
            List<Block> blocks, Map<Block, End> found) {
        for (Path p : from.getPaths()) {
            Block next = p.getBlock();
            if (next == null || next == cameFrom || blocks.contains(next) || found.containsKey(next)
                    || !from.isPathSet(p) || !TrainExtent.joinedBack(next, from)) {
                continue;
            }
            boolean dark = TrainTrackingDetectors.detector(next) == null;
            if (dark || intoDetected) {
                found.put(next, end);
            }
            if (dark) {
                goOn(next, from, end, false, blocks, found);
            }
        }
    }
}
