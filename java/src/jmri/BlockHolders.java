package jmri;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

/**
 * Answers one question for every way of running trains: who holds the track
 * of this Block now?
 * <p>
 * Dispatcher holds track by allocating Sections, and Warrants by allocating
 * OBlocks. Neither could see the other's, so each could be given track the
 * other held. This class looks in both, so either can check before it takes
 * track. It keeps nothing of its own: it reads each system's own record, so it
 * can never disagree with it.
 * <ul>
 * <li>Sections that are allocated (not FREE) are read here, from the core
 * {@link Section} and its {@link Section#getAllocatedTo() holder}.</li>
 * <li>Other systems add a {@link Source}: Warrants add one that reads which
 * Warrant each OBlock is allocated to.</li>
 * </ul>
 * A Dispatcher Block and an OBlock are separate beans, so the same piece of
 * track is recognised by {@link #isSameTrack(Block, Block)}: the same Block, or
 * Blocks with the same occupancy sensor, or, where one of them has no sensor,
 * with the same user name.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class BlockHolders implements InstanceManagerAutoDefault {

    /**
     * The kinds of thing that hold track, so that each system can choose which
     * of the others' holdings to keep off.
     */
    public enum Kind {
        /** A Section Dispatcher has allocated. */
        DISPATCHER,
        /** An OBlock allocated to a Warrant. */
        WARRANT,
        /** A route set by Entry/Exit. */
        ENTRY_EXIT,
        /** The Block a moving train is about to enter. */
        MOVING_TRAIN,
        /**
         * A Block part of a train may still be in, though detection may not
         * show it, while train tracking's option to hold such Blocks is on.
         */
        TRAIN_MAY_BE_IN,
        /**
         * Track a manual train holds as it goes: the Blocks it is in and the
         * Block ahead. Dispatcher, Warrants and Entry/Exit always keep off it.
         * There is none unless Manual Trains Hold Track as They Go is chosen.
         *
         * @since 5.19.4
         */
        MANUAL_TRAIN,
        /** Anything else. */
        OTHER
    }

    /**
     * Something that holds track.
     */
    public static final class Holding {

        private final Object holder;
        private final Kind kind;
        private final String description;
        private final Predicate<TrainRecord> forTrain;

        /**
         * @param holder      the object that holds the track, such as an
         *                    Active Train or a Warrant
         * @param kind        what kind of thing it is
         * @param description how to name it in a message, such as "Warrant
         *                    W1"
         */
        public Holding(@Nonnull Object holder, @Nonnull Kind kind, @Nonnull String description) {
            this(holder, kind, description, train -> holder instanceof HolderForTrain
                    && ((HolderForTrain) holder).isHolderFor(train));
        }

        /**
         * @param holder      the object that holds the track, such as an
         *                    Active Train or a Warrant
         * @param kind        what kind of thing it is
         * @param description how to name it in a message, such as "Warrant
         *                    W1"
         * @param forTrain    tells whether it holds the track for a train: a
         *                    Warrant for the train it runs, a route for the
         *                    train at its entry
         * @since 5.19.4
         */
        public Holding(@Nonnull Object holder, @Nonnull Kind kind, @Nonnull String description,
                @Nonnull Predicate<TrainRecord> forTrain) {
            this.holder = Objects.requireNonNull(holder);
            this.kind = Objects.requireNonNull(kind);
            this.description = Objects.requireNonNull(description);
            this.forTrain = Objects.requireNonNull(forTrain);
        }

        /**
         * @param train a train
         * @return true if the track is held by this train, or for it, so that
         *         it is the train's to use
         * @since 5.19.4
         */
        public boolean isFor(@Nonnull TrainRecord train) {
            return holder == train || forTrain.test(train);
        }

        @Nonnull
        public Object getHolder() {
            return holder;
        }

        @Nonnull
        public Kind getKind() {
            return kind;
        }

        @Nonnull
        public String getDescription() {
            return description;
        }

        @Override
        public String toString() {
            return description;
        }
    }

    /**
     * A holder that holds track for a train, such as Dispatcher's Active
     * Train, to which it allocates Sections: that track is the train's to use
     * for as long as it is held, whatever else is known of the train then.
     *
     * @since 5.19.4
     */
    public interface HolderForTrain {

        /**
         * @param train a train
         * @return true if this holds its track for that train
         */
        boolean isHolderFor(@Nonnull TrainRecord train);
    }

    /**
     * A system that holds track in its own way: it says who holds a Block, and
     * is told when another system lets go of track.
     */
    public interface Source {

        /**
         * @param track the Block asked about
         * @return what this system has holding the same track as the Block;
         *         empty if nothing
         */
        @Nonnull
        List<Holding> getHoldings(@Nonnull Block track);

        /**
         * Told when a system has let go of the track of a Block, so anything
         * waiting for it can look again. Called on the thread that let go,
         * normally the layout thread (Swing thread).
         *
         * @param track the Block let go of
         */
        default void released(@Nonnull Block track) {
        }

        /**
         * The trains this system has waiting now for track another holds.
         * Called on the layout thread (Swing thread).
         *
         * @return what each waits for, by the train's name; empty, the
         *         default, if none does
         * @since 5.19.4
         */
        @Nonnull
        default Map<String, String> getWaiting() {
            return Map.of();
        }

        /**
         * Told when a train that may still be in the track of a Block (a
         * holding of kind {@link Kind#TRAIN_MAY_BE_IN}) has begun to hold it,
         * or holds it and has moved on or turned round. Called on the layout
         * thread (Swing thread).
         *
         * @param track the Block
         * @since 5.19.4
         */
        default void mayStillBeIn(@Nonnull Block track) {
        }

        /**
         * Whether this system is running a train automatically now, as a
         * Warrant does, so that no one is driving it by hand.
         *
         * @param train the train
         * @return true if it is; false, the default, if not
         * @since 5.19.4
         */
        default boolean isRunning(@Nonnull TrainRecord train) {
            return false;
        }
    }

    private final List<Source> sources = new CopyOnWriteArrayList<>();

    public void addSource(@Nonnull Source source) {
        if (!sources.contains(source)) {
            sources.add(source);
        }
    }

    public void removeSource(@Nonnull Source source) {
        sources.remove(source);
    }

    /**
     * Tell every source that the track of these Blocks has been let go of.
     *
     * @param tracks the Blocks let go of
     */
    public void released(@Nonnull Iterable<? extends Block> tracks) {
        for (Block b : tracks) {
            for (Source source : sources) {
                source.released(b);
            }
        }
    }

    /**
     * Tell every source that a train may still be in the track of these
     * Blocks, and has just begun to hold them, moved on or turned round.
     *
     * @param tracks the Blocks
     * @since 5.19.4
     */
    public void mayStillBeIn(@Nonnull Iterable<? extends Block> tracks) {
        for (Block b : tracks) {
            for (Source source : sources) {
                source.mayStillBeIn(b);
            }
        }
    }

    /**
     * Whether any system that holds track is running a train automatically now.
     *
     * @param train the train
     * @return true if one says it is
     * @see Source#isRunning(TrainRecord)
     * @since 5.19.4
     */
    public boolean isRunAutomatically(@Nonnull TrainRecord train) {
        return sources.stream().anyMatch(source -> source.isRunning(train));
    }

    /**
     * Are two Blocks the same piece of track? True for the same Block, for two
     * Blocks with the same occupancy sensor, or for two with the same user
     * name where one of them has no sensor. Two Blocks with different sensors
     * are never the same track, whatever their names.
     *
     * @param a one Block
     * @param b another Block
     * @return true if they are the same track
     */
    public static boolean isSameTrack(@CheckForNull Block a, @CheckForNull Block b) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b) {
            return true;
        }
        Sensor sa = a.getSensor();
        Sensor sb = b.getSensor();
        if (sa != null && sb != null) {
            return sa == sb; // two detected Blocks are the same track only if they share the detector
        }
        String na = a.getUserName();
        return na != null && !na.isEmpty() && na.equals(b.getUserName());
    }

    /**
     * Everything that holds the track of a Block now: Dispatcher's allocated
     * Sections, and each source's holdings.
     *
     * @param track the Block
     * @return the holdings, in no particular order; empty if the track is not
     *         held
     */
    @Nonnull
    public List<Holding> getHoldings(@Nonnull Block track) {
        List<Holding> list = new ArrayList<>();
        // read Sections only where there are any: asking for the manager would make one
        if (InstanceManager.containsDefault(SectionManager.class)) {
            SectionManager sm = InstanceManager.getDefault(SectionManager.class);
            for (Section s : sm.getNamedBeanSet()) {
                if (s.getState() == Section.FREE) {
                    continue;
                }
                for (Block b : s.getBlockList()) {
                    if (isSameTrack(track, b)) {
                        Object holder = s.getAllocatedTo();
                        list.add(new Holding(holder != null ? holder : s, Kind.DISPATCHER,
                                Bundle.getMessage("HeldBySection", s.getDisplayName())));
                        break;
                    }
                }
            }
        }
        for (Source source : sources) {
            list.addAll(source.getHoldings(track));
        }
        return list;
    }

    /**
     * The first holding of a Block's track that a system asking should keep
     * off.
     *
     * @param track the Block
     * @param keepOff which holdings count, as the system asking chooses: for
     *                example those of other kinds that its options name
     * @return the first holding that counts, or null if there is none
     */
    @CheckForNull
    public Holding getHolding(@Nonnull Block track, @Nonnull Predicate<Holding> keepOff) {
        for (Holding h : getHoldings(track)) {
            if (keepOff.test(h)) {
                return h;
            }
        }
        return null;
    }

    /**
     * The trains waiting now for track another holds, as each system that
     * holds track says.
     *
     * @return what each waits for, by the train's name
     * @see Source#getWaiting()
     * @since 5.19.4
     */
    @Nonnull
    public Map<String, String> getWaiting() {
        Map<String, String> all = new TreeMap<>();
        sources.forEach(source -> source.getWaiting().forEach((train, what) -> all.merge(train, what,
                (a, b) -> a.equals(b) ? a : a + "; " + b))); // NOI18N
        return all;
    }

}
