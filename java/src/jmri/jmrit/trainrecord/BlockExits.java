package jmri.jmrit.trainrecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.Path;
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
 * @since 5.19.3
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

        /**
         * A turnout in the Block that must be set one way for a train to
         * reach an exit.
         */
        public static final class Setting {

            private final Turnout turnout;
            private final int state;

            /**
             * @param turnout the turnout
             * @param state   the state it must be in
             */
            public Setting(@Nonnull Turnout turnout, int state) {
                this.turnout = Objects.requireNonNull(turnout, "turnout");
                this.state = state;
            }

            /** @return the turnout */
            @Nonnull
            public Turnout getTurnout() {
                return turnout;
            }

            /** @return the state it must be in */
            public int getState() {
                return state;
            }

            /**
             * Whether the turnout is shown set this way, or, with no
             * feedback, was last told to be.
             *
             * @return true if it is set this way
             */
            public boolean isSet() {
                int known = turnout.getKnownState();
                if (known == Turnout.CLOSED || known == Turnout.THROWN) {
                    return known == state;
                }
                return turnout.getCommandedState() == state;
            }
        }

        private final Block block;
        private final List<Setting> settings;
        private final String where;

        /**
         * @param block    the Block a train leaves
         * @param settings the turnouts in that Block that must be set for a
         *                 train to reach the exit, nearest the exit first;
         *                 empty if none need be
         * @param where    where the exit is, for people: a panel's name, say
         */
        public Exit(@Nonnull Block block, @Nonnull List<Setting> settings, @Nonnull String where) {
            this.block = Objects.requireNonNull(block, "block");
            this.settings = List.copyOf(settings);
            this.where = Objects.requireNonNull(where, "where");
        }

        /**
         * An exit reached through at most one turnout.
         *
         * @param block   the Block a train leaves
         * @param turnout the turnout in that Block that must be set for a
         *                train to reach the exit, or null if none need be
         * @param state   the state it must be set to, if there is a turnout
         * @param where   where the exit is, for people: a panel's name, say
         */
        public Exit(@Nonnull Block block, @CheckForNull Turnout turnout, int state, @Nonnull String where) {
            this(block, turnout == null ? List.of() : List.of(new Setting(turnout, state)), where);
        }

        /** @return the Block a train leaves */
        @Nonnull
        public Block getBlock() {
            return block;
        }

        /** @return the turnouts that must be set towards the exit, nearest the exit first; empty if none */
        @Nonnull
        public List<Setting> getSettings() {
            return settings;
        }

        /** @return where the exit is, for people */
        @Nonnull
        public String getWhere() {
            return where;
        }

        /**
         * Whether a train can reach the exit now: every turnout on the way
         * is set towards it.
         *
         * @return true if the way to the exit is set
         */
        public boolean isSet() {
            for (Setting t : settings) {
                if (!t.isSet()) {
                    return false;
                }
            }
            return true;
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
     * Whether a train leaving a Block, away from the Block it came from, can
     * go onto track that isn't detected: the Block has a set exit of its own
     * ({@link #canLeave(Block)}), or the way set on from it runs only into
     * Blocks with no detector and ends where trains can leave onto track
     * that isn't a Block. A train going into such dark Blocks can't be seen
     * again in any detected Block but this one, so it is as gone as one that
     * left by an exit of this Block. Dark Blocks with a set way on into a
     * detected Block don't count: a train is followed through them. The
     * Block's property set to say no train can leave it is obeyed here too;
     * set to say it has an exit no panel shows, it counts only while no way
     * set on from the Block leads to a Block with a detector, where the train
     * may have gone and been seen late.
     *
     * @param block    the Block
     * @param cameFrom the Block the train came from, or null if not known;
     *                 the way back there isn't followed
     * @return true if a train leaving the Block that way can go onto
     *         undetected track
     */
    public static boolean canLeave(@Nonnull Block block, @CheckForNull Block cameFrom) {
        Boolean setting = getSetting(block);
        if (Boolean.FALSE.equals(setting)) {
            return false; // set to say no train can leave this Block onto undetected track
        }
        if (Boolean.TRUE.equals(setting) && found(block).isEmpty() && setWayToDetected(block, cameFrom)) {
            // set to say it has an exit, which no panel shows, but the way set on from it leads to a Block that
            // would see the train: it may have gone there, seen late, so it isn't taken to have left
            return false;
        }
        return canLeave(block) || intoDarkBlocksOnly(block, cameFrom);
    }

    /**
     * Whether the way set on from a Block, not back towards where a train
     * came from, leads to a Block with a detector, directly or through Blocks
     * without one.
     */
    private static boolean setWayToDetected(@Nonnull Block block, @CheckForNull Block cameFrom) {
        Set<Block> seen = new HashSet<>();
        seen.add(block);
        Deque<Block> toDo = new ArrayDeque<>();
        toDo.add(block);
        while (!toDo.isEmpty()) {
            Block b = toDo.remove();
            for (Path p : b.getPaths()) {
                Block next = p.getBlock();
                if (next == null || seen.contains(next) || (b == block && next == cameFrom) || !b.isPathSet(p)) {
                    continue;
                }
                if (!isDark(next)) {
                    return true;
                }
                seen.add(next);
                toDo.add(next);
            }
        }
        return false;
    }

    /**
     * Whether the way set on from a Block, not back towards where a train
     * came from, reaches only Blocks with no detector, at least one of which
     * has a set exit onto track that isn't a Block.
     */
    private static boolean intoDarkBlocksOnly(@Nonnull Block block, @CheckForNull Block cameFrom) {
        Set<Block> seen = new HashSet<>();
        seen.add(block);
        Deque<Block> toDo = new ArrayDeque<>();
        toDo.add(block);
        boolean exit = false;
        boolean anyDark = false;
        while (!toDo.isEmpty()) {
            Block b = toDo.remove();
            for (Path p : b.getPaths()) {
                Block next = p.getBlock();
                if (next == null || seen.contains(next) || (b == block && next == cameFrom) || !b.isPathSet(p)) {
                    continue; // not back the way the train came
                }
                if (!isDark(next)) {
                    return false; // a train that way would be seen again
                }
                seen.add(next);
                anyDark = true;
                exit |= canLeave(next);
                toDo.add(next);
            }
        }
        return anyDark && exit;
    }

    /**
     * @param b a Block
     * @return true if train tracking can't see trains in it: it has no
     *         sensor, or is a ghost Block
     */
    private static boolean isDark(@Nonnull Block b) {
        return b.getIsGhost() || b.getSensor() == null;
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
