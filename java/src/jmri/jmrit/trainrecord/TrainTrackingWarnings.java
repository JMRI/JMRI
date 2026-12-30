package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockPower;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.InvokeOnLayoutThread;
import jmri.JmriException;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.SpeedCommand;
import jmri.TrainRecordManager;
import jmri.beans.PropertyChangeSupport;
import jmri.implementation.TrainTrackingPreferences;
import jmri.util.ThreadingUtil;

/**
 * The things train tracking has found wrong, as warnings for the operator:
 * a Block occupied when no train could have entered it, a train stalled
 * or lost, and one that Dispatcher says is late. It only warns: nothing on the
 * layout changes, and no train is stopped. If a Sensor is chosen in Preferences
 * as the alarm, it is active while any train is stalled, lost or late.
 * <p>
 * It also checks, once a second while any train record is placed, whether a
 * train is overdue: not seen to reach the next Block when even a train
 * slower than its speed profile by the arrival allowance in Preferences
 * ({@value #SLOWER_THAN_PROFILE} times unless changed) would have had its
 * first detected wheel there for {@value #OVERDUE_SECONDS} seconds. A profile is measured on one stretch of track, and trains are
 * slower on grades and curves, with a load, or cold, so a train taking only a
 * little longer than its profile says is not overdue; and the detector sees
 * wheels, not buffers, so a train stopped with its front at the end of its
 * Block is not overdue either. A train past the end of its Block towards an
 * exit onto track that isn't a Block, or into Blocks with no detector that
 * lead only to one ({@link BlockExits}), is leaving, not
 * overdue; once that Block, the only one it is in, has gone empty, it is
 * reported to the {@link TrainRecordManager} as having left detected track,
 * whether its place was confirmed or kept after the Block went empty.
 * Otherwise such a train is reported to the
 * {@link TrainRecordManager} as stalled, if a command to move is in force,
 * or lost, unless the track is holding it on purpose: it obeys braking
 * sections and stands in one whose mast shows stop (see
 * {@link BrakingSections}). Only a train whose place is
 * {@link Confidence#CONFIRMED confirmed} is checked: one kept in a Block
 * after the Block went empty, or one of several that could have entered a
 * Block, already has its own reason, and was not "not seen to leave". Nor is
 * a train {@link TrainRecord#isIdentifiedByValue() identified by a Block's
 * value}: the value may have followed another train, so the record may not
 * be where its train is, and its loco's commands say nothing of the train
 * in that Block.
 * <p>
 * A warning stays until what caused it is over (the Block empties, the train
 * is seen again or placed) or the operator answers it. "Later" keeps it in
 * the list, for the Warnings window.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class TrainTrackingWarnings extends PropertyChangeSupport implements InstanceManagerAutoDefault, Disposable {

    /** Property name for the list of warnings changing; no values. */
    public static final String PROPERTY_WARNINGS = "warnings"; // NOI18N

    /**
     * How long, in seconds, a train's slowest estimate must have been past
     * the end of its Block before it is overdue.
     */
    public static final int OVERDUE_SECONDS = 5;

    /**
     * How long, in seconds, the only Block of a train that ran towards an
     * exit onto track that isn't a Block must have been empty before the
     * train is taken to have left: long enough for a slow detector on the
     * next Block to report first, if the train went that way. Until how late
     * each detector reports occupied can be measured, one figure for all.
     *
     * @since 5.19.3
     */
    public static final int LEAVE_WAIT_SECONDS = 2;

    /**
     * How many times longer than its speed profile says a train may take to
     * reach the end of its Block before it can be overdue, unless changed in
     * Preferences: see
     * {@link TrainTrackingPreferences#DEFAULT_ARRIVAL_ALLOWANCE}.
     *
     * @since 5.19.2
     */
    public static final double SLOWER_THAN_PROFILE = TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE;

    private final TrainRecordManager manager;
    private final List<Warning> warnings = new ArrayList<>();
    private final Map<TrainRecord, Long> pastEndSince = new HashMap<>();
    private final Map<TrainRecord, Emptied> emptied = new HashMap<>();
    private final RosterMomentum momentum = new RosterMomentum();
    private final PropertyChangeListener managerListener = this::managerChanged;
    private final PropertyChangeListener recordListener = this::recordChanged;
    private final javax.swing.Timer timer = new javax.swing.Timer(1000, e -> checkOverdue(System.nanoTime()));
    private final PropertyChangeListener alarmListener = this::alarmSensorChanged;
    private TrainTrackingPreferences preferences = null;
    private boolean disposed = false;

    /**
     * Follow the default {@link TrainRecordManager}.
     */
    public TrainTrackingWarnings() {
        this(InstanceManager.getDefault(TrainRecordManager.class));
    }

    /**
     * Follow a manager.
     *
     * @param manager the manager
     */
    public TrainTrackingWarnings(@Nonnull TrainRecordManager manager) {
        this.manager = Objects.requireNonNull(manager, "manager");
        manager.addPropertyChangeListener(managerListener);
        for (TrainRecord r : manager.getRecords()) {
            r.addPropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, recordListener);
            r.addPropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, recordListener);
        }
        for (Block b : manager.getUnexplained()) {
            warnings.add(new Warning(Warning.Kind.UNEXPLAINED, b, null));
        }
        for (TrainRecord r : manager.getRecords()) {
            Warning w = warningFor(r);
            if (w != null) {
                warnings.add(w);
            }
        }
        timer.setRepeats(true);
        ThreadingUtil.runOnGUIEventually(this::updateTimer);
        InstanceManager.getOptionalDefault(TrainTrackingPreferences.class).ifPresent(p -> {
            preferences = p;
            p.addPropertyChangeListener(TrainTrackingPreferences.ALARM_SENSOR, alarmListener);
        });
        ThreadingUtil.runOnLayoutEventually(() -> setAlarm(alarmSensorName(), isAlarming()));
    }

    /**
     * @return the warnings, oldest first; a copy
     */
    @Nonnull
    public List<Warning> getWarnings() {
        return new ArrayList<>(warnings);
    }

    /**
     * The operator says nothing is in a Block whose occupancy is
     * unexplained: its detector is marked untrusted, and the warning ends.
     * It can be trusted again from the Block dialog.
     *
     * @param block the Block
     */
    @InvokeOnLayoutThread
    public void detectorStuck(@Nonnull Block block) {
        manager.setUntrusted(block, true);
    }

    /**
     * A train is late: add a warning of it.
     *
     * @param late the warning, from {@link Warning#late}
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public void addLate(@Nonnull Warning late) {
        add(late);
    }

    /**
     * A late train has arrived, or been terminated: end the warning of it.
     *
     * @param late the warning
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public void removeLate(@Nonnull Warning late) {
        remove(w -> w == late);
    }

    /**
     * What a late train is waiting for has changed, so its warning reads
     * differently.
     *
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public void lateChanged() {
        firePropertyChange(PROPERTY_WARNINGS, null, null);
    }

    /**
     * Find the Block or OBlock a Sensor is the detector of. Such a Sensor can't be the
     * alarm, as setting it would show a train there.
     *
     * @param sensor the Sensor
     * @return the Block, or null if it is no Block's detector
     * @since 5.19.4
     */
    @CheckForNull
    public static Block getBlockDetectedBy(@Nonnull Sensor sensor) {
        List<Block> all = new ArrayList<>(InstanceManager.getDefault(jmri.BlockManager.class).getNamedBeanSet());
        jmri.jmrit.logix.OBlockManager oblocks = InstanceManager.getNullableDefault(jmri.jmrit.logix.OBlockManager.class);
        if (oblocks != null) {
            all.addAll(oblocks.getNamedBeanSet());
        }
        for (Block b : all) {
            if (sensor.equals(b.getSensor())) {
                return b;
            }
        }
        return null;
    }

    private void alarmSensorChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (!disposed) {
                setAlarm((String) e.getOldValue(), false); // or it would be left sounding
                setAlarm((String) e.getNewValue(), isAlarming());
            }
        });
    }

    /** @return true if a train is stalled, lost or late */
    private boolean isAlarming() {
        return warnings.stream().anyMatch(Warning::isOfTrain);
    }

    private String alarmSensorName() {
        return preferences == null ? "" : preferences.getAlarmSensor();
    }

    private void setAlarm(String name, boolean on) {
        if (disposed || name == null || name.isEmpty()) {
            return;
        }
        Sensor sensor = InstanceManager.getDefault(SensorManager.class).getSensor(name);
        if (sensor == null) {
            if (on) {
                log.warn("The alarm Sensor {} chosen in Preferences, Train Tracking, doesn't exist.", name);
            }
            return;
        }
        Block block = getBlockDetectedBy(sensor);
        if (block != null) {
            log.warn("The alarm Sensor {} chosen in Preferences, Train Tracking, is the detector of Block {}, so it is not set.",
                    name, block.getDisplayName());
            return;
        }
        try {
            sensor.setKnownState(on ? Sensor.ACTIVE : Sensor.INACTIVE);
        } catch (JmriException ex) {
            log.error("Can't set the alarm Sensor {}", name, ex);
        }
    }

    private void managerChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (TrainRecordManager.PROPERTY_UNEXPLAINED.equals(e.getPropertyName())) {
                if (e.getNewValue() instanceof Block) {
                    add(new Warning(Warning.Kind.UNEXPLAINED, (Block) e.getNewValue(), null));
                } else if (e.getOldValue() instanceof Block) {
                    Block b = (Block) e.getOldValue();
                    remove(w -> w.getKind() == Warning.Kind.UNEXPLAINED && w.getBlock() == b);
                }
            } else if (TrainRecordManager.PROPERTY_RECORDS.equals(e.getPropertyName())) {
                if (e.getNewValue() instanceof TrainRecord) {
                    TrainRecord r = (TrainRecord) e.getNewValue();
                    r.addPropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, recordListener);
                    r.addPropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, recordListener);
                    // it may have been stalled or lost before these listeners were added
                    Warning w = warningFor(r);
                    if (w != null && warnings.stream().noneMatch(x -> isStalledOrLost(x, r))) {
                        add(w);
                    }
                }
                if (e.getOldValue() instanceof TrainRecord) {
                    TrainRecord r = (TrainRecord) e.getOldValue();
                    r.removePropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, recordListener);
                    r.removePropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, recordListener);
                    pastEndSince.remove(r);
                    emptied.remove(r);
                    remove(w -> isStalledOrLost(w, r));
                }
                updateTimer();
            }
        });
    }

    /** A late train's warning is ended by Dispatcher, not by what its record says. */
    private static boolean isStalledOrLost(Warning w, TrainRecord r) {
        return w.getRecord() == r && w.getKind() != Warning.Kind.LATE;
    }

    private void recordChanged(PropertyChangeEvent e) {
        TrainRecord r = (TrainRecord) e.getSource();
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (TrainRecord.PROPERTY_BLOCKS.equals(e.getPropertyName())) {
                pastEndSince.remove(r);
                emptied.remove(r);
                updateTimer();
                if (warnings.stream().anyMatch(w -> w.getRecord() == r && w.getKind() == Warning.Kind.LATE)) {
                    lateChanged(); // it says where the train is
                }
            } else {
                noteEmptied(r);
            }
            Warning now = warningFor(r);
            Warning old = null;
            for (Warning w : warnings) {
                if (isStalledOrLost(w, r)) {
                    old = w;
                }
            }
            if (now != null && (old == null || now.getKind() != old.getKind())) {
                add(now); // before the old one goes, so that the alarm stays on
            }
            if (old != null && (now == null || now.getKind() != old.getKind())) {
                Warning o = old;
                remove(w -> w == o);
            }
        });
    }

    @CheckForNull
    private static Warning warningFor(TrainRecord r) {
        Confidence c = r.getConfidence();
        if (c != Confidence.STALLED && c != Confidence.LOST) {
            return null;
        }
        TrainRecord.Reason reason = r.getConfidenceReason();
        Block b = reason == null ? null : reason.getBlock();
        if (b == null) {
            List<Block> blocks = r.getBlocks();
            if (blocks.isEmpty()) {
                return null;
            }
            b = blocks.get(0);
        }
        return new Warning(c == Confidence.STALLED ? Warning.Kind.STALLED : Warning.Kind.LOST, b, r);
    }

    private void add(Warning w) {
        warnings.add(w);
        if (w.isOfTrain()) {
            setAlarm(alarmSensorName(), true);
        }
        firePropertyChange(PROPERTY_WARNINGS, null, null);
    }

    private void remove(java.util.function.Predicate<Warning> which) {
        boolean alarming = isAlarming();
        if (warnings.removeIf(which)) {
            if (alarming && !isAlarming()) {
                setAlarm(alarmSensorName(), false);
            }
            firePropertyChange(PROPERTY_WARNINGS, null, null);
        }
    }

    private void updateTimer() {
        if (disposed) {
            return;
        }
        boolean any = false;
        for (TrainRecord r : manager.getRecords()) {
            if (r.isPlaced()) {
                any = true;
                break;
            }
        }
        if (any && !timer.isRunning()) {
            timer.start();
        } else if (!any && timer.isRunning()) {
            timer.stop();
        }
    }

    /**
     * Report each placed train, its place confirmed and not identified by a
     * Block's value, that even slower than its slowest estimate by the
     * arrival allowance in Preferences would have reached the next Block, and
     * has for {@value #OVERDUE_SECONDS} seconds.
     * <p>
     * What is compared with the Block's length is where its first detected
     * wheel is, which is what the next Block's detector sees, not its front:
     * a train standing with its buffers at the end of its Block, as Dispatcher
     * stops one at the end of a Section, hasn't reached the next Block. And
     * it is compared as a distance, not a time, so a train told to stop is
     * overdue only where even the slowest train would have stopped beyond the
     * next boundary, however long it stands.
     *
     * @param nowNanos the moment, on the {@link System#nanoTime()} scale
     */
    @InvokeOnLayoutThread
    void checkOverdue(long nowNanos) {
        double slower = InstanceManager.getOptionalDefault(TrainTrackingPreferences.class)
                .map(TrainTrackingPreferences::getArrivalAllowance).orElse(SLOWER_THAN_PROFILE);
        for (TrainRecord r : manager.getRecords()) {
            Confidence c = r.getConfidence();
            if (!r.isPlaced() || (c != Confidence.CONFIRMED && c != Confidence.ESTIMATED)
                    || r.isIdentifiedByValue()) {
                pastEndSince.remove(r);
                emptied.remove(r);
                continue;
            }
            if (r.getBlocks().stream().anyMatch(InstanceManager.getDefault(BlockPower.class)::isPowerOffOrSettling)) {
                pastEndSince.remove(r); // it can't move, and its detectors say nothing
                continue;
            }
            TrainPositionEstimate e = TrainPositionEstimator.estimateDetected(r, momentum.of(r.getFirstRosterEntry()),
                    nowNanos);
            List<TrainRecord.TrailEntry> trail = r.getTrail();
            double length = e == null || trail.isEmpty() ? 0
                    : TrainPositionEstimator.lengthOn(e.getBlock(), trail.get(trail.size() - 1).getFrom());
            if (e != null && !trail.isEmpty()
                    && BrakingSections.isHeldByTrack(r, e.getBlock(), trail.get(trail.size() - 1).getFrom())) {
                pastEndSince.remove(r); // stopped on purpose, by the track: not stalled
                continue;
            }
            if (e == null || length <= 0 || e.getUnlimitedMinMm() < slower * length) {
                pastEndSince.remove(r);
                continue;
            }
            List<Block> blocks = r.getBlocks();
            if (blocks.size() == 1 && blocks.get(0) == e.getBlock() && e.getBlock().getState() == Block.UNOCCUPIED) {
                // its only Block is empty: whether it can have left onto track that isn't a Block is judged by the
                // way set when the Block emptied, and it has left once the Block has been found empty for long
                // enough for a slow detector on the next Block to have reported, had it gone there
                Emptied em = emptied.get(r);
                if (em == null || em.block != e.getBlock()) {
                    em = new Emptied(e.getBlock(), BlockExits.canLeave(e.getBlock(), from(r)));
                    emptied.put(r, em);
                }
                if (em.nanos == null) {
                    em.nanos = nowNanos; // the wait runs from the first check to find the Block empty
                }
                if (em.exit) {
                    pastEndSince.remove(r);
                    if (nowNanos - em.nanos >= LEAVE_WAIT_SECONDS * 1_000_000_000L) {
                        emptied.remove(r);
                        manager.reportLeftDetectedTrack(r, e.getBlock());
                    }
                    continue;
                }
            } else if (BlockExits.canLeave(e.getBlock(), trail.get(trail.size() - 1).getFrom())) {
                // past the end of its Block towards an exit onto track that isn't a Block: leaving, not stalled
                pastEndSince.remove(r);
                continue;
            }
            if (c != Confidence.CONFIRMED) {
                pastEndSince.remove(r); // a train not seen where it was is not reported overdue
                continue;
            }
            Long since = pastEndSince.get(r);
            if (since == null) {
                pastEndSince.put(r, nowNanos);
            } else if (nowNanos - since >= OVERDUE_SECONDS * 1_000_000_000L) {
                pastEndSince.remove(r);
                SpeedCommand last = leadCommand(r);
                boolean commanded = last != null && !last.isRelease() && !last.isEmergencyStop()
                        && last.getSpeedSetting() > 0;
                manager.reportOverdue(r, e.getBlock(), commanded);
            }
        }
    }

    /*
     * A train's only Block went empty: note whether the way set from it then
     * led onto track that isn't a Block, so that turnouts changed after the
     * train has gone don't change the answer.
     */
    private void noteEmptied(TrainRecord r) {
        List<Block> blocks = r.getBlocks();
        if (r.getConfidence() != Confidence.ESTIMATED || blocks.size() != 1
                || blocks.get(0).getState() != Block.UNOCCUPIED) {
            if (r.getConfidence() == Confidence.CONFIRMED) {
                emptied.remove(r);
            }
            return;
        }
        Emptied em = emptied.get(r);
        if (em == null || em.block != blocks.get(0)) {
            emptied.put(r, new Emptied(blocks.get(0), BlockExits.canLeave(blocks.get(0), from(r))));
        }
    }

    /** @return the Block the train came into its last Block from, or null */
    @CheckForNull
    private static Block from(TrainRecord r) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        return trail.isEmpty() ? null : trail.get(trail.size() - 1).getFrom();
    }

    /*
     * A train's only Block that went empty: whether the train could leave onto
     * track that isn't a Block then, and when the overdue check first found it
     * empty, on that check's clock.
     */
    private static final class Emptied {
        final Block block;
        final boolean exit;
        Long nanos;

        Emptied(Block block, boolean exit) {
            this.block = block;
            this.exit = exit;
        }
    }

    /**
     * @return the last speed command for the train's lead loco, the one its
     *         position is estimated from, or null if there is none
     */
    @CheckForNull
    private static SpeedCommand leadCommand(TrainRecord r) {
        jmri.BasicRosterEntry entry = r.getFirstRosterEntry();
        jmri.LocoAddress lead = entry == null ? null : entry.getDccLocoAddress();
        return lead == null ? null : r.getLastCommand(lead);
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        disposed = true;
        timer.stop();
        if (preferences != null) {
            preferences.removePropertyChangeListener(TrainTrackingPreferences.ALARM_SENSOR, alarmListener);
        }
        emptied.clear();
        manager.removePropertyChangeListener(managerListener);
        for (TrainRecord r : manager.getRecords()) {
            r.removePropertyChangeListener(TrainRecord.PROPERTY_CONFIDENCE, recordListener);
            r.removePropertyChangeListener(TrainRecord.PROPERTY_BLOCKS, recordListener);
        }
        warnings.clear();
        pastEndSince.clear();
        momentum.clear();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainTrackingWarnings.class);

    /**
     * Something train tracking has found wrong. A late train's warning says
     * where the train is now; the others never change.
     */
    public static final class Warning {

        /**
         * What is wrong.
         */
        public enum Kind {
            /** A Block is occupied when no train could have entered it. */
            UNEXPLAINED,
            /** A train was told to move but not seen to reach the next Block. */
            STALLED,
            /** A train was expected somewhere and not found. */
            LOST,
            /**
             * A train Dispatcher runs isn't at its destination in the time it
             * was given.
             *
             * @since 5.19.4
             */
            LATE
        }

        private final Kind kind;
        private final Block block;
        private final TrainRecord record;
        private final java.time.Instant time = java.time.Instant.now();
        private final String trainName;
        private final int minutes; // the time a late train was given
        private final Supplier<String> waitingFor; // what a late train is waiting for

        /**
         * @param kind   what is wrong
         * @param block  where
         * @param record the train, or null for an unexplained occupancy
         */
        public Warning(@Nonnull Kind kind, @Nonnull Block block, @CheckForNull TrainRecord record) {
            this(kind, block, record, record == null ? "" : record.getName(), 0, () -> null);
        }

        private Warning(Kind kind, Block block, TrainRecord record, String trainName, int minutes,
                Supplier<String> waitingFor) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.block = Objects.requireNonNull(block, "block");
            this.record = record;
            this.trainName = trainName;
            this.minutes = minutes;
            this.waitingFor = waitingFor;
        }

        /**
         * Make a warning of a late train.
         *
         * @param trainName  the train's name
         * @param record     its record, which says where it is; null if none
         * @param block      where to say it is when its record doesn't
         * @param minutes    the fast clock minutes it was given
         * @param waitingFor gives what it is waiting for, in a few words; or
         *                   null when that isn't known
         * @return the warning
         * @since 5.19.4
         */
        @Nonnull
        public static Warning late(@Nonnull String trainName, @CheckForNull TrainRecord record, @Nonnull Block block,
                int minutes, @Nonnull Supplier<String> waitingFor) {
            return new Warning(Kind.LATE, block, record, trainName, minutes, waitingFor);
        }

        /** @return true if a train is stalled, lost or late: what the alarm is for */
        private boolean isOfTrain() {
            return kind != Kind.UNEXPLAINED;
        }

        /**
         * @return the train's name; empty for an unexplained occupancy
         * @since 5.19.4
         */
        @Nonnull
        public String getTrainName() {
            return trainName;
        }

        /**
         * @return what is wrong
         */
        @Nonnull
        public Kind getKind() {
            return kind;
        }

        /**
         * @return where; for a late train, where it is now, or where it set
         *         off from if train tracking doesn't know
         */
        @Nonnull
        public Block getBlock() {
            if (kind == Kind.LATE && record != null) {
                List<Block> blocks = record.getBlocks();
                if (!blocks.isEmpty()) {
                    return blocks.get(0);
                }
            }
            return block;
        }

        /**
         * @return the train, or null for an unexplained occupancy
         */
        @CheckForNull
        public TrainRecord getRecord() {
            return record;
        }

        /**
         * @return when it was found
         */
        @Nonnull
        public java.time.Instant getTime() {
            return time;
        }

        /**
         * @return the warning in words: its title
         */
        @Nonnull
        public String getTitle() {
            String waiting = waitingFor.get();
            boolean unseen = kind == Kind.LATE && record != null && record.getBlocks().isEmpty();
            String where = unseen ? Bundle.getMessage("WarningLATEUnseen") : getBlock().getDisplayName();
            return Bundle.getMessage("Warning" + kind.name() + (waiting == null ? "" : "Waiting"), where, trainName,
                    Integer.toString(minutes), waiting);
        }

        @Override
        public String toString() {
            return "Warning[" + kind + " " + block.getDisplayName() + "]";
        }
    }
}
