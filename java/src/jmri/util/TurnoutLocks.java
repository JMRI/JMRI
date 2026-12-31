package jmri.util;

import java.util.StringJoiner;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.Turnout;
import jmri.TurnoutManager;

/**
 * Says whether a turnout can be set, for a feature that sets the turnouts of
 * a route: JMRI refuses to move one that is locked the other way (see
 * {@link Turnout#lock(Object, int)}), and only logs that it did.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public final class TurnoutLocks {

    private TurnoutLocks() {
    }

    /**
     * Whether a turnout is locked so that it can't be set to a position.
     *
     * @param turnout  the turnout
     * @param position the position wanted, {@link Turnout#CLOSED} or
     *                 {@link Turnout#THROWN}
     * @return true if it is locked the other way
     */
    public static boolean isLockedAgainst(@Nonnull Turnout turnout, int position) {
        int locked = turnout.getLockedPosition();
        return (locked == Turnout.CLOSED || locked == Turnout.THROWN) && locked != position;
    }

    /**
     * Why a turnout can't be set to a position.
     *
     * @param turnout  the turnout
     * @param position the position wanted, {@link Turnout#CLOSED} or
     *                 {@link Turnout#THROWN}
     * @return that it is locked, which way and by what, to show the user;
     *         null if it isn't locked the other way
     */
    @CheckForNull
    public static String getLockedAgainst(@Nonnull Turnout turnout, int position) {
        if (!isLockedAgainst(turnout, position)) {
            return null;
        }
        StringJoiner holders = new StringJoiner(", ");
        for (Object holder : turnout.getLockHolders()) {
            holders.add(holder instanceof NamedBean ? ((NamedBean) holder).getDisplayName() : holder.toString());
        }
        TurnoutManager tm = InstanceManager.getDefault(TurnoutManager.class);
        return Bundle.getMessage("TurnoutLockedAgainst", turnout.getDisplayName(),
                position == Turnout.CLOSED ? tm.getThrownText() : tm.getClosedText(), holders.toString());
    }

}
