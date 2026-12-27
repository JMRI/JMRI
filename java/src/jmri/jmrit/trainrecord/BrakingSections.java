package jmri.jmrit.trainrecord;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BasicRosterEntry;
import jmri.Block;
import jmri.InstanceManager;
import jmri.Path;
import jmri.SignalAppearanceMap;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.TrainRecord;

/**
 * Whether the track itself is holding a train: a train whose locos obey
 * braking sections, such as ABC or a DC cut-out, standing in a Block that is
 * a braking section towards the way it is going on, while the signal mast
 * that clears the section shows its stop aspect (or while no mast is set for
 * it). Such a train was stopped on purpose, by the track, and is not
 * stalled. The way it is going on is the way its paths are set; where none
 * is, as when a turnout ahead is set against it, a braking section towards
 * any neighbour on holds it.
 * <p>
 * Whether a train obeys braking sections is a roster attribute,
 * {@link #OBEYS_ATTRIBUTE}, set to {@code yes} on its lead loco's roster
 * entry (Roster entry &gt; Media &gt; attributes); a train with none set is
 * taken not to obey them, so nothing changes until it is set.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public final class BrakingSections {

    /** The roster attribute saying a loco obeys braking sections. */
    public static final String OBEYS_ATTRIBUTE = "ObeysBrakingSections"; // NOI18N

    private BrakingSections() {
    }

    /**
     * @param record a train
     * @return true if its lead loco's roster entry says it obeys braking
     *         sections
     */
    public static boolean obeys(@Nonnull TrainRecord record) {
        BasicRosterEntry entry = record.getFirstRosterEntry();
        if (!(entry instanceof jmri.jmrit.roster.RosterEntry)) {
            return false;
        }
        String v = ((jmri.jmrit.roster.RosterEntry) entry).getAttribute(OBEYS_ATTRIBUTE);
        return v != null && (v.trim().equalsIgnoreCase("yes") || v.trim().equalsIgnoreCase("true"));
    }

    /**
     * Whether the track is holding a train in a Block.
     *
     * @param record   the train
     * @param block    the Block its leading end is in
     * @param cameFrom the Block it entered that Block from, or null if not
     *                 known
     * @return true if the train obeys braking sections, and the Block is one
     *         towards a neighbour it can go on to along a set path whose
     *         clearing mast, if any, shows its stop aspect; where no path
     *         on is set, as when a turnout ahead is set against the train,
     *         towards any neighbour on
     */
    public static boolean isHeldByTrack(@Nonnull TrainRecord record, @Nonnull Block block,
            @CheckForNull Block cameFrom) {
        if (!obeys(record)) {
            return false;
        }
        // with no way on set, the train can't tell which way it would go on: any braking section on holds it
        boolean wayOnSet = false;
        for (Path p : block.getPaths()) {
            if (p.getBlock() != null && p.getBlock() != cameFrom && block.isPathSet(p)) {
                wayOnSet = true;
            }
        }
        for (Path p : block.getPaths()) {
            Block towards = p.getBlock();
            if (towards == null || towards == cameFrom || (wayOnSet && !block.isPathSet(p))
                    || !block.isBrakingTowards(towards)) {
                continue;
            }
            if (isAtStop(block.getBrakingClearedBy(towards))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param mastName a mast's system name, or null
     * @return true if there is no mast, or it shows its stop aspect, or it is
     *         held
     */
    private static boolean isAtStop(@CheckForNull String mastName) {
        if (mastName == null) {
            return true;
        }
        SignalMast mast = InstanceManager.getDefault(SignalMastManager.class).getSignalMast(mastName);
        if (mast == null) {
            return true;
        }
        if (mast.getHeld()) {
            return true;
        }
        String aspect = mast.getAspect();
        String stop = mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DANGER);
        return aspect == null || aspect.equals(stop);
    }
}
