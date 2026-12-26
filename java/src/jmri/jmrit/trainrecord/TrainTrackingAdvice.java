package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.InvokeOnLayoutThread;
import jmri.TrainRecord;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.Reason;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.beans.PropertyChangeSupport;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Arrivals;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements.Measurement;

/**
 * Advice on the layout's set-up, from patterns train tracking sees again and
 * again as trains run: a detector that drops out under trains, a Block whose
 * trains cross it much faster or slower than their speed profiles say (is
 * its length right?), occupancy no train explains in the same Block (is its
 * detector wired to another Block, or two sensors swapped?), trains that
 * can't be told apart in a Block, trains often running through two or more
 * Blocks without detection, and a train whose measured length doesn't
 * agree.
 * <p>
 * Advice is given only once a pattern has been seen {@value #REPEATS}
 * times. It is only advice: nothing on the layout changes. It can be turned
 * off in Preferences &gt; Messages.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class TrainTrackingAdvice extends PropertyChangeSupport implements InstanceManagerAutoDefault, Disposable {

    /** Property name for a change in the advice; read it again. */
    public static final String PROPERTY_ADVICE = "advice"; // NOI18N

    /** How many times a pattern is seen before advice is given. */
    public static final int REPEATS = 3;

    /** A Block crossed slower than this fraction of the profile speed is advised on. */
    public static final double SLOW = 0.75;

    /** A Block crossed faster than this multiple of the profile speed is advised on. */
    public static final double FAST = 1.33;

    /**
     * How many crossings, over at least {@link #PROFILE_BLOCKS} Blocks, a
     * train must have made before its speed is compared with its lead loco's
     * speed profile.
     *
     * @since 5.19.3
     */
    public static final int PROFILE_CROSSINGS = 5;

    /**
     * How many Blocks a train must have crossed before its speed is compared
     * with its lead loco's speed profile, so that one Block's wrong length
     * isn't taken for the loco's fault.
     *
     * @since 5.19.3
     */
    public static final int PROFILE_BLOCKS = 2;

    /**
     * How far from its lead loco's speed profile, as a fraction of the speed
     * the profile gives, a train must run in every Block compared before it
     * is advised on, until {@link #setProfileDrift(double)} changes it.
     *
     * @since 5.19.3
     */
    public static final double PROFILE_DRIFT = 0.1;

    /** The preference item, in Preferences &gt; Messages, that turns advice off. */
    public static final String HIDE_ADVICE = "hideAdvice"; // NOI18N

    private final TrainRecordManager manager;
    private final TrainTrackingMeasurements measurements;
    private final Map<Key, Integer> counts = new HashMap<>();
    private final Map<Key, Advice> advice = new LinkedHashMap<>();
    private final Map<Key, Integer> dismissed = new HashMap<>();
    private double profileDrift = PROFILE_DRIFT;
    /**
     * When each Block's last ambiguous entry was counted. Every train that
     * could have entered gets the same reason, so one entry is counted once.
     */
    private final Map<Block, java.time.Instant> alikeCounted = new HashMap<>();
    private final PropertyChangeListener managerListener = this::managerChanged;
    private final PropertyChangeListener historyListener = this::historyChanged;
    private final PropertyChangeListener lengthListener = this::lengthsChanged;
    private final PropertyChangeListener measurementListener = e -> measured();

    /**
     * Advise on the default manager's records and measurements.
     */
    public TrainTrackingAdvice() {
        this(InstanceManager.getDefault(TrainRecordManager.class),
                InstanceManager.getDefault(TrainTrackingMeasurements.class));
    }

    /**
     * Advise on a manager's records and measurements.
     *
     * @param manager      the manager
     * @param measurements its records' measurements
     */
    public TrainTrackingAdvice(@Nonnull TrainRecordManager manager, @Nonnull TrainTrackingMeasurements measurements) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.measurements = Objects.requireNonNull(measurements, "measurements");
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_UNEXPLAINED, managerListener);
        measurements.addPropertyChangeListener(TrainTrackingMeasurements.PROPERTY_MEASUREMENT, measurementListener);
        for (TrainRecord r : manager.getRecords()) {
            listenTo(r);
        }
        InstanceManager.getOptionalDefault(UserPreferencesManager.class)
                .ifPresent(p -> p.setClassDescription(Preferences.class.getName()));
    }

    /**
     * @return true unless advice is turned off in Preferences &gt; Messages
     */
    public static boolean isShown() {
        UserPreferencesManager p = InstanceManager.getNullableDefault(UserPreferencesManager.class);
        return p == null || !p.getPreferenceState(Preferences.class.getName(), HIDE_ADVICE);
    }

    private void listenTo(TrainRecord r) {
        r.addPropertyChangeListener(TrainRecord.PROPERTY_HISTORY, historyListener);
        r.addPropertyChangeListener(TrainRecord.PROPERTY_LENGTHS, lengthListener);
    }

    private void forget(TrainRecord r) {
        r.removePropertyChangeListener(TrainRecord.PROPERTY_HISTORY, historyListener);
        r.removePropertyChangeListener(TrainRecord.PROPERTY_LENGTHS, lengthListener);
    }

    // the manager and the records change, and tell their listeners, on the layout thread
    private void managerChanged(PropertyChangeEvent e) {
        if (TrainRecordManager.PROPERTY_UNEXPLAINED.equals(e.getPropertyName())) {
            if (e.getNewValue() instanceof Block) {
                count(new Key(Advice.Kind.UNEXPLAINED_AGAIN, (Block) e.getNewValue(), null), 1);
            }
            return;
        }
        if (e.getNewValue() instanceof TrainRecord) {
            listenTo((TrainRecord) e.getNewValue());
        }
        if (e.getOldValue() instanceof TrainRecord) {
            TrainRecord r = (TrainRecord) e.getOldValue();
            forget(r);
            if (advice.keySet().removeIf(k -> k.record == r)) {
                firePropertyChange(PROPERTY_ADVICE, null, null);
            }
        }
    }

    private void historyChanged(PropertyChangeEvent e) {
        if (!(e.getNewValue() instanceof Reason)) {
            return;
        }
        Reason reason = (Reason) e.getNewValue();
        Block b = reason.getBlock();
        if (b == null) {
            return;
        }
        if (reason.getRule() == Reason.Rule.AMBIGUOUS) {
            if (!reason.getTime().equals(alikeCounted.put(b, reason.getTime()))) {
                count(new Key(Advice.Kind.TRAINS_ALIKE, b, null), 1);
            }
        } else if (reason.getRule() == Reason.Rule.ENTERED_THROUGH_DARK && reason.getThrough().size() >= 2) {
            count(new Key(Advice.Kind.LONG_DARK_RUN, b, null), 1);
        } else if (reason.getRule() == Reason.Rule.ENTERED
                && darkRunBehind(((TrainRecord) e.getSource()).getBlocks(), b, reason.getFrom()) >= 2) {
            // the record had already followed the train into the dark Blocks it came through
            count(new Key(Advice.Kind.LONG_DARK_RUN, b, null), 1);
        }
    }

    /**
     * @param blocks  a train's Blocks, once it has entered a Block
     * @param entered the Block it entered
     * @param from    the Block it entered it from
     * @return how many Blocks with no detector it is in, one after another,
     *         from the one it entered from, away from the one it entered
     */
    static int darkRunBehind(@Nonnull List<Block> blocks, @Nonnull Block entered, @CheckForNull Block from) {
        int i = from == null ? -1 : blocks.indexOf(from);
        int j = blocks.indexOf(entered);
        if (i < 0 || j < 0 || i == j) {
            return 0;
        }
        int step = j < i ? 1 : -1;
        int n = 0;
        for (int k = i; k >= 0 && k < blocks.size() && blocks.get(k).getSensor() == null; k += step) {
            n++;
        }
        return n;
    }

    private void lengthsChanged(PropertyChangeEvent e) {
        TrainRecord r = (TrainRecord) e.getSource();
        Key key = new Key(Advice.Kind.LENGTH_DISAGREES, null, r);
        if (r.getLength(LengthSource.MEASURED) != null && !r.isMeasuredLengthConsistent()) {
            set(key, REPEATS);
        } else if (advice.remove(key) != null) {
            firePropertyChange(PROPERTY_ADVICE, null, null);
        }
    }

    private void measured() {
        for (Block b : measurements.getDropOutBlocks()) {
            set(new Key(Advice.Kind.DETECTOR_DROPS_OUT, b, null), measurements.getDropOuts(b));
        }
        for (Measurement m : measurements.getMeasurements()) {
            if (m.getCompared() >= REPEATS) {
                double ratio = m.getAgainstProfile();
                Key key = new Key(Advice.Kind.SPEED_NOT_PROFILE, m.getBlock(), null);
                if (ratio < SLOW || ratio > FAST) {
                    set(key, m.getCompared());
                    Advice a = advice.get(key);
                    if (a != null) {
                        a.ratio = ratio;
                    }
                }
            }
        }
        for (Arrivals a : measurements.getArrivals()) {
            locoAgainstProfile(a);
        }
    }

    /**
     * A train that runs faster, or slower, than its lead loco's speed profile
     * gives in every Block it is compared in: the loco no longer runs as it
     * did when it was profiled. Blocks where every train differs from its
     * profile are left out, as their length is the likelier fault.
     */
    private void locoAgainstProfile(Arrivals a) {
        int crossings = 0;
        int blocks = 0;
        double late = 0;
        boolean faster = true;
        boolean slower = true;
        for (Block b : a.getBlocks()) {
            if (advice.containsKey(new Key(Advice.Kind.SPEED_NOT_PROFILE, b, null))) {
                continue;
            }
            double ratio = 1 / (1 + a.getLate(b)); // its speed over the profile's
            faster &= ratio > 1 + profileDrift;
            slower &= ratio < 1 - profileDrift;
            blocks++;
            crossings += a.getCount(b);
            late += a.getLate(b) * a.getCount(b);
        }
        Key key = new Key(Advice.Kind.LOCO_NOT_PROFILE, null, a.getRecord());
        if (blocks >= PROFILE_BLOCKS && crossings >= PROFILE_CROSSINGS && (faster || slower)) {
            set(key, crossings);
            Advice x = advice.get(key);
            if (x != null) {
                x.ratio = 1 / (1 + late / crossings);
            }
        } else if (advice.remove(key) != null) {
            firePropertyChange(PROPERTY_ADVICE, null, null);
        }
    }

    /**
     * @return how far from its lead loco's speed profile, as a fraction of
     *         the speed the profile gives, a train must run in every Block
     *         compared before it is advised on
     * @since 5.19.3
     */
    public double getProfileDrift() {
        return profileDrift;
    }

    /**
     * Change how far from its lead loco's speed profile a train must run
     * before it is advised on, from a script say, to suit how closely the
     * layout's locos repeat their profiled speeds. The advice is looked at
     * again at once. The figure is not stored: it is {@link #PROFILE_DRIFT}
     * again when JMRI next starts.
     *
     * @param drift a fraction of the speed the profile gives, more than 0 and
     *              less than 1; 0.1 is 10%
     * @throws IllegalArgumentException if drift is not more than 0 and less
     *                                  than 1
     * @since 5.19.3
     */
    @InvokeOnLayoutThread
    public void setProfileDrift(double drift) {
        if (!(drift > 0 && drift < 1)) {
            throw new IllegalArgumentException("drift must be more than 0 and less than 1: " + drift); // NOI18N
        }
        profileDrift = drift;
        measured();
    }

    private void count(Key key, int more) {
        set(key, counts.getOrDefault(key, 0) + more);
    }

    private void set(Key key, int count) {
        counts.put(key, count);
        if (count < REPEATS + dismissed.getOrDefault(key, 0)) {
            return;
        }
        Advice a = advice.get(key);
        if (a == null) {
            advice.put(key, new Advice(key.kind, key.block, key.record, count));
        } else if (a.count == count) {
            return;
        } else {
            a.count = count;
        }
        firePropertyChange(PROPERTY_ADVICE, null, null);
    }

    /**
     * @return the advice given, oldest first; a copy
     */
    @Nonnull
    public List<Advice> getAdvice() {
        return new ArrayList<>(advice.values());
    }

    /**
     * The operator has read a piece of advice: take it away, and give it again
     * only if the pattern is seen {@value #REPEATS} more times.
     *
     * @param a the advice
     */
    @InvokeOnLayoutThread
    public void dismiss(@Nonnull Advice a) {
        Key key = new Key(a.kind, a.block, a.record);
        if (advice.remove(key) != null) {
            dismissed.put(key, counts.getOrDefault(key, 0));
            firePropertyChange(PROPERTY_ADVICE, null, null);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        manager.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        manager.removePropertyChangeListener(TrainRecordManager.PROPERTY_UNEXPLAINED, managerListener);
        measurements.removePropertyChangeListener(TrainTrackingMeasurements.PROPERTY_MEASUREMENT, measurementListener);
        for (TrainRecord r : manager.getRecords()) {
            forget(r);
        }
        advice.clear();
        counts.clear();
        alikeCounted.clear();
        dismissed.clear();
    }

    private static final class Key {

        private final Advice.Kind kind;
        private final Block block;
        private final TrainRecord record;

        Key(Advice.Kind kind, Block block, TrainRecord record) {
            this.kind = kind;
            this.block = block;
            this.record = record;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && ((Key) o).kind == kind && ((Key) o).block == block
                    && ((Key) o).record == record;
        }

        @Override
        public int hashCode() {
            return (kind.hashCode() * 31 + System.identityHashCode(block)) * 31 + System.identityHashCode(record);
        }
    }

    /**
     * A piece of advice.
     */
    public static final class Advice {

        /**
         * What was seen.
         */
        public enum Kind {
            /** A Block's detector stopped seeing trains that were there. */
            DETECTOR_DROPS_OUT,
            /** Trains crossed a Block much faster or slower than their speed profiles say. */
            SPEED_NOT_PROFILE,
            /** A Block was occupied when no train could have entered it. */
            UNEXPLAINED_AGAIN,
            /** Trains that could have entered a Block couldn't be told apart. */
            TRAINS_ALIKE,
            /** Trains entered a Block having run through two or more Blocks without detection. */
            LONG_DARK_RUN,
            /** A train's measured length doesn't agree from one measurement to the next. */
            LENGTH_DISAGREES,
            /**
             * A train runs faster, or slower, than its lead loco's speed
             * profile gives, in every Block it has been compared in.
             *
             * @since 5.19.3
             */
            LOCO_NOT_PROFILE
        }

        private final Kind kind;
        private final Block block;
        private final TrainRecord record;
        private int count;
        private double ratio = 0;

        Advice(@Nonnull Kind kind, @CheckForNull Block block, @CheckForNull TrainRecord record, int count) {
            this.kind = kind;
            this.block = block;
            this.record = record;
            this.count = count;
        }

        /**
         * @return what was seen
         */
        @Nonnull
        public Kind getKind() {
            return kind;
        }

        /**
         * @return the Block, or null for advice about a train
         */
        @CheckForNull
        public Block getBlock() {
            return block;
        }

        /**
         * @return the train, or null for advice about a Block
         */
        @CheckForNull
        public TrainRecord getRecord() {
            return record;
        }

        /**
         * @return how many times it has been seen
         */
        public int getCount() {
            return count;
        }

        /**
         * @return the advice in words
         */
        @Nonnull
        public String getText() {
            String where = block == null ? "" : block.getDisplayName();
            String train = record == null ? "" : record.getName();
            return Bundle.getMessage("Advice" + kind.name(), where, train, count, Math.round(ratio * 100));
        }
    }

    /**
     * The advice's entry in Preferences &gt; Messages. JMRI's user preferences
     * find it by name.
     */
    public static class Preferences {

        /**
         * A constructor without parameters, which the user preferences
         * manager needs.
         */
        public Preferences() {
            // nothing to set up
        }

        /**
         * @return the heading in Preferences &gt; Messages
         */
        public String getClassDescription() {
            return Bundle.getMessage("AdvicePreferences");
        }

        /**
         * Name the advice's one setting.
         */
        public void setMessagePreferencesDetails() {
            InstanceManager.getDefault(UserPreferencesManager.class).setPreferenceItemDetails(
                    Preferences.class.getName(), HIDE_ADVICE, Bundle.getMessage("AdviceHide"));
        }
    }
}
