package jmri;

import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.beans.PropertyChangeProvider;

/**
 * Creates, finds and removes {@link TrainRecord}s. There is one, the default
 * from the {@link InstanceManager}.
 * <p>
 * A record's name, roster entry and ID tags each belong to one record only,
 * so a train can be found by any of them.
 * <p>
 * Used on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.1
 */
public interface TrainRecordManager extends PropertyChangeProvider {

    /**
     * Property name for a record added or removed; the new value is the
     * record added, the old value the record removed.
     */
    String PROPERTY_RECORDS = "records"; // NOI18N

    /**
     * Property name for a Block whose occupancy no train explains, or that is
     * no longer such a Block; the new value is the Block added, the old value
     * the Block removed.
     */
    String PROPERTY_UNEXPLAINED = "unexplained"; // NOI18N

    /**
     * Property name for a Block whose detector is, or is no longer, marked
     * untrusted; the new value is the Block marked, the old value the Block
     * no longer marked.
     */
    String PROPERTY_UNTRUSTED = "untrusted"; // NOI18N

    /**
     * Property name for {@link #isFollowedValuesUsed()} changing; the values
     * are Booleans.
     *
     * @since 5.19.2
     */
    String PROPERTY_FOLLOWED_VALUES_USED = "followedValuesUsed"; // NOI18N

    /**
     * Property name for a change in the trains a Block may hold (see
     * {@link #getPossibleTrains(Block)}); the new value is the Block.
     *
     * @since 5.19.4
     */
    String PROPERTY_POSSIBLE_TRAINS = "possibleTrains"; // NOI18N

    /**
     * Whether a Block value the Block passed along itself (see
     * {@link jmri.Block#isValueFollowed()}) places a train's record, or says
     * which of several trains entered a Block. Off unless turned on: where
     * trains run close together, a value passed along can be another
     * train's. Values set on a Block, by the operator, Dispatcher, a script
     * or a reporter, are used either way.
     *
     * @return true if values passed along are used
     * @since 5.19.2
     */
    boolean isFollowedValuesUsed();

    /**
     * Use, or don't use, Block values passed along; kept in the user's
     * preferences.
     *
     * @param use true to use them
     * @see #isFollowedValuesUsed()
     * @since 5.19.2
     */
    @InvokeOnLayoutThread
    void setFollowedValuesUsed(boolean use);

    /**
     * Create a record for a train. It is one component with no length,
     * detected as Entire Train, with no roster entries and no ID tags.
     *
     * @param name the train's name; leading and trailing spaces are removed
     *             as for a user name
     * @return the new record
     * @throws IllegalArgumentException if the name is empty or another
     *                                  record has it
     */
    @Nonnull
    @InvokeOnLayoutThread
    TrainRecord newRecord(@Nonnull String name);

    /**
     * Remove a record and dispose of it, so it can't be changed afterwards.
     * Removing a record that has already been removed does nothing.
     *
     * @param record the record
     * @throws IllegalArgumentException if the record isn't this manager's
     */
    @InvokeOnLayoutThread
    void remove(@Nonnull TrainRecord record);

    /**
     * @return the records, in the order they were created; a copy
     */
    @Nonnull
    List<TrainRecord> getRecords();

    /**
     * @param name the train's name; leading and trailing spaces are ignored
     * @return the record with this name, or null
     */
    @CheckForNull
    TrainRecord getByName(@Nonnull String name);

    /**
     * @param entry a roster entry
     * @return the record one of whose locos has this roster entry, or an
     *         entry with the same ID, or null
     */
    @CheckForNull
    TrainRecord getByRosterEntry(@Nonnull BasicRosterEntry entry);

    /**
     * @param tag an ID tag
     * @return the record this tag belongs to, or null
     */
    @CheckForNull
    TrainRecord getByIdTag(@Nonnull IdTag tag);

    /**
     * The record a Block value identifies: a roster entry's, an ID tag's,
     * or, for a String, the record of that name.
     *
     * @param value a Block value
     * @return the record, or null if the value identifies none
     */
    @CheckForNull
    TrainRecord getByValue(@CheckForNull Object value);

    /**
     * The trains a Block holds.
     *
     * @param block a Block
     * @return the records placed in it, in the order of {@link #getRecords()}
     */
    @Nonnull
    default List<TrainRecord> getRecordsIn(@Nonnull Block block) {
        List<TrainRecord> list = new java.util.ArrayList<>();
        for (TrainRecord r : getRecords()) {
            if (!r.isDisposed() && r.getBlocks().contains(block)) {
                list.add(r);
            }
        }
        return list;
    }

    /**
     * What has happened in a Block: the last {@value #BLOCK_HISTORY_LENGTH}
     * changes to the trains in it, from every record, most recent first.
     *
     * @param block a Block
     * @return the history; a copy
     */
    @Nonnull
    List<BlockEvent> getHistory(@Nonnull Block block);

    /**
     * The Blocks whose detector shows them occupied when no train could have
     * entered them, while train records are being followed. A Block is no
     * longer listed when it goes empty, when a train is placed in it, or when
     * its detector is marked untrusted.
     *
     * @return the Blocks, in the order found; a copy
     */
    @Nonnull
    List<Block> getUnexplained();

    /**
     * The trains a Block may hold, when it is occupied by one of several and
     * isn't yet known which. They are {@link TrainRecord.Confidence#AMBIGUOUS},
     * and none has the Block among its {@link TrainRecord#getBlocks() Blocks}
     * until something shows which it is. Any thread may ask.
     *
     * @param block the Block
     * @return the trains; empty if there is no such doubt; unmodifiable
     * @since 5.19.4
     */
    @Nonnull
    default List<TrainRecord> getPossibleTrains(@Nonnull Block block) {
        return List.of();
    }

    /**
     * The Blocks a train may be in as one of several, when it isn't yet known
     * which: those that have it among their possible trains. Any thread may
     * ask.
     *
     * @param record the train's record
     * @return the Blocks; empty if there is no such doubt
     * @see #getPossibleTrains(Block)
     * @since 5.19.4
     */
    @Nonnull
    default java.util.Set<Block> getPossibleBlocks(@Nonnull TrainRecord record) {
        return java.util.Set.of();
    }

    /**
     * @param block a Block
     * @return true if its detector is marked untrusted
     */
    boolean isUntrusted(@Nonnull Block block);

    /**
     * Mark a Block's detector untrusted, as when it is stuck on, or trust it
     * again. While it is untrusted, train records take no notice of it: no
     * train is seen to enter or leave the Block by it, and its occupancy is
     * not reported as unexplained. Nothing else that uses the sensor
     * changes.
     *
     * @param block     the Block
     * @param untrusted true to mark it untrusted, false to trust it again
     */
    @InvokeOnLayoutThread
    void setUntrusted(@Nonnull Block block, boolean untrusted);

    /**
     * @return the Blocks whose detector is marked untrusted; a copy
     */
    @Nonnull
    List<Block> getUntrusted();

    /**
     * Report that a train has not been seen to reach the next Block by the
     * time even its slowest estimate had passed the end of the Block it is
     * in: it is {@link TrainRecord.Confidence#STALLED} if a command to move
     * is in force, otherwise {@link TrainRecord.Confidence#LOST}. A train is
     * found again when it is placed, or seen to enter a Block.
     *
     * @param record    the train's record, placed
     * @param block     the Block it should have left
     * @param commanded true if a command to move is in force
     */
    @InvokeOnLayoutThread
    void reportOverdue(@Nonnull TrainRecord record, @Nonnull Block block, boolean commanded);

    /**
     * Report that a train in one Block, whose leading end had surely passed
     * the end of it towards an exit onto track that isn't a Block, has left
     * detected track there: the Block has gone empty. It is no longer
     * placed, and its history says where it went. A train that is not placed
     * is only noted as having left there, as when where it left is kept from
     * one session to the next.
     *
     * @param record the train's record, placed in that Block alone, or not
     *               placed
     * @param block  the Block it left
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    default void reportLeftDetectedTrack(@Nonnull TrainRecord record, @Nonnull Block block) {
        // a manager that keeps no records has nothing to do
    }

    /** How many entries each Block's history keeps. */
    int BLOCK_HISTORY_LENGTH = 20;

    /**
     * Something that happened in a Block: the train's name at the time, and
     * what happened, with its reason.
     */
    @javax.annotation.concurrent.Immutable
    final class BlockEvent {

        private final String train;
        private final TrainRecord.Reason reason;

        /**
         * @param train  the train's name at the time
         * @param reason what happened, and why
         */
        public BlockEvent(@Nonnull String train, @Nonnull TrainRecord.Reason reason) {
            this.train = java.util.Objects.requireNonNull(train, "train");
            this.reason = java.util.Objects.requireNonNull(reason, "reason");
        }

        /**
         * @return the train's name at the time
         */
        @Nonnull
        public String getTrain() {
            return train;
        }

        /**
         * @return what happened, and why
         */
        @Nonnull
        public TrainRecord.Reason getReason() {
            return reason;
        }
    }
}
