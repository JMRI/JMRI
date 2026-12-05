package jmri.jmrit.trainrecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.Turnout;

/**
 * Where trains can leave a Block onto track that isn't a Block: a fiddle
 * yard or siding with no detection, say. A train that runs out of its Block
 * there has left detected track: it is not stalled or lost.
 * <p>
 * Exits are found, not entered: each {@link Finder} (Layout Editor panels
 * have one) reports where a Block's track goes on into drawn track with no
 * Block. A Block's {@link #PROPERTY_KEY} property corrects what was found:
 * {@link Boolean#TRUE} for a Block that has an exit no panel shows (a layout
 * with no Layout Editor panel, or a panel that leaves the track out), and
 * {@link Boolean#FALSE} for one where no train can leave though a panel
 * draws track with no Block. With no property, the panels decide.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class BlockExits {

    /**
     * The Block property that corrects what the panels show: a Boolean,
     * or absent to go by the panels.
     */
    public static final String PROPERTY_KEY = "TrainsCanLeaveOntoUndetectedTrack"; // NOI18N

    private BlockExits() {
    }

    /**
     * A place where a Block's track goes on into track that isn't a Block.
     */
    public static final class Exit {

        private final Block block;
        private final Turnout turnout;
        private final int state;
        private final String where;

        /**
         * @param block   the Block a train leaves
         * @param turnout the turnout in that Block that must be set for a
         *                train to reach the exit, or null if none need be
         * @param state   the state it must be set to, if there is a turnout
         * @param where   where the exit is, for people: a panel's name, say
         */
        public Exit(@Nonnull Block block, @CheckForNull Turnout turnout, int state, @Nonnull String where) {
            this.block = Objects.requireNonNull(block, "block");
            this.turnout = turnout;
            this.state = state;
            this.where = Objects.requireNonNull(where, "where");
        }

        /** @return the Block a train leaves */
        @Nonnull
        public Block getBlock() {
            return block;
        }

        /** @return the turnout that must be set towards the exit, or null */
        @CheckForNull
        public Turnout getTurnout() {
            return turnout;
        }

        /** @return the state the turnout must be in */
        public int getState() {
            return state;
        }

        /** @return where the exit is, for people */
        @Nonnull
        public String getWhere() {
            return where;
        }

        /**
         * Whether a train can reach the exit now: its turnout, if it has one,
         * is shown set towards it, or, with no feedback, was last told to be.
         *
         * @return true if the way to the exit is set
         */
        public boolean isSet() {
            if (turnout == null) {
                return true;
            }
            int known = turnout.getKnownState();
            if (known == Turnout.CLOSED || known == Turnout.THROWN) {
                return known == state;
            }
            return turnout.getCommandedState() == state;
        }

        @Override
        public String toString() {
            return block.getDisplayName() + " at " + where;
        }
    }

    /**
     * Finds exits from what a layout's panels show. Found with
     * {@link ServiceLoader}.
     */
    public interface Finder {

        /**
         * @param block a Block
         * @return where its track goes on into track that isn't a Block
         */
        @Nonnull
        List<Exit> find(@Nonnull Block block);
    }

    /**
     * The exits the panels show for a Block, whatever its property says.
     *
     * @param block the Block
     * @return the exits found
     */
    @Nonnull
    public static List<Exit> found(@Nonnull Block block) {
        List<Exit> exits = new ArrayList<>();
        for (Finder f : finders()) {
            exits.addAll(f.find(block));
        }
        return exits;
    }

    private static List<Finder> finders = null;

    private static synchronized List<Finder> finders() {
        if (finders == null) {
            List<Finder> found = new ArrayList<>();
            ServiceLoader.load(Finder.class).forEach(found::add);
            finders = List.copyOf(found);
        }
        return finders;
    }

    /**
     * How a Block's property corrects what the panels show.
     *
     * @param block the Block
     * @return TRUE or FALSE as set, or null to go by the panels
     */
    @CheckForNull
    public static Boolean getSetting(@Nonnull Block block) {
        Object o = block.getProperty(PROPERTY_KEY);
        return o instanceof Boolean ? (Boolean) o : null;
    }

    /**
     * Set how a Block's property corrects what the panels show.
     *
     * @param block   the Block
     * @param setting TRUE or FALSE, or null to go by the panels
     */
    public static void setSetting(@Nonnull Block block, @CheckForNull Boolean setting) {
        if (setting == null) {
            block.removeProperty(PROPERTY_KEY);
        } else {
            block.setProperty(PROPERTY_KEY, setting);
        }
    }

    /**
     * Whether a train can leave a Block onto track that isn't a Block now:
     * the Block has an exit whose way is set, or its property says it has
     * one; and its property doesn't say it has none.
     *
     * @param block the Block
     * @return true if a train can leave it onto undetected track
     */
    public static boolean canLeave(@Nonnull Block block) {
        Boolean setting = getSetting(block);
        if (Boolean.FALSE.equals(setting)) {
            return false;
        }
        List<Exit> exits = found(block);
        if (exits.isEmpty()) {
            return Boolean.TRUE.equals(setting);
        }
        for (Exit e : exits) {
            if (e.isSet()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a Block has any exit, set or not: its property says so, or a
     * panel shows one and its property doesn't say otherwise.
     *
     * @param block the Block
     * @return true if trains can ever leave it onto undetected track
     */
    public static boolean hasExit(@Nonnull Block block) {
        Boolean setting = getSetting(block);
        if (setting != null) {
            return setting;
        }
        return !found(block).isEmpty();
    }
}
