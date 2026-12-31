package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockHolders;
import jmri.BlockPower;
import jmri.Disposable;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.UserPreferencesManager;
import jmri.beans.PropertyChangeSupport;
import jmri.util.LoggingUtil;
import jmri.util.ThreadingUtil;

/**
 * Keeps, for each Block, the trains a part of which may still be in it, as
 * {@link TrainExtent} works them out from their records, and gives them to
 * {@link BlockHolders} as holdings of kind
 * {@link jmri.BlockHolders.Kind#TRAIN_MAY_BE_IN}. It never makes a Block occupied:
 * a system that holds track keeps off them only if it chooses that kind.
 * <p>
 * <b>Off unless chosen:</b> the option {@link #PREFERENCE_NAME}, set from
 * Tools &gt; Train Tracking and kept with the user's preferences. While it is
 * off, no Block is given any train, and nothing changes. Turning it off
 * clears every Block.
 * <p>
 * A Block that one of several trains is in, when it isn't known which (see
 * {@link TrainRecordManager#getPossibleTrains(Block)}), is held for each of
 * them until it is.
 * <p>
 * Each placed record is worked out again whenever its Blocks, trail,
 * detection, lengths or direction change, and every {@link #UPDATE_MS}
 * milliseconds while any train is held, as its position estimate moves on.
 * All of it runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class TrainHolds extends PropertyChangeSupport
        implements InstanceManagerAutoDefault, Disposable, BlockHolders.Source {

    /** The user preference that turns holding on. */
    public static final String PREFERENCE_NAME = TrainHolds.class.getName() + ".hold";

    /** Property name for holding being turned on or off. */
    public static final String PROPERTY_ENABLED = "enabled";

    /**
     * Property name for a change in the trains some Blocks may still hold;
     * the new value is the set of those Blocks.
     * @since 5.19.3
     */
    public static final String PROPERTY_HELD = "held";

    /**
     * How often, in milliseconds, trains are worked out again while any is
     * held, as their position estimates move on within a Block.
     */
    public static final int UPDATE_MS = 500;

    private static final Set<String> RECORD_PROPERTIES = Set.of(TrainRecord.PROPERTY_BLOCKS,
            TrainRecord.PROPERTY_TRAIL, TrainRecord.PROPERTY_DETECTION, TrainRecord.PROPERTY_LENGTHS,
            TrainRecord.PROPERTY_DIRECTION, TrainRecord.PROPERTY_TRAIN_COMPONENTS);

    private final TrainRecordManager manager;
    /** The Blocks each train is published in. */
    private final Map<TrainRecord, Set<Block>> published = new HashMap<>();
    /** The trains each Block may still hold; read on any thread, so kept under its own lock. */
    private final Map<Block, Set<TrainRecord>> held = new HashMap<>();
    private final PropertyChangeListener managerListener = this::managerChanged;
    private final PropertyChangeListener possibleListener = this::possibleTrainsChanged;
    private final PropertyChangeListener recordListener = this::recordChanged;
    /** Works trains out again as they move on within their Blocks, while any is held. */
    private final javax.swing.Timer timer = new javax.swing.Timer(UPDATE_MS, e -> updateAll());
    private final BlockPower power = InstanceManager.getDefault(BlockPower.class);
    private final PropertyChangeListener powerListener = e -> ThreadingUtil.runOnLayoutEventually(this::updateAll);
    private boolean enabled;
    private boolean disposed = false;

    /**
     * Follow the default {@link TrainRecordManager}, with holding as the
     * user's preference says.
     */
    public TrainHolds() {
        this(InstanceManager.getDefault(TrainRecordManager.class),
                InstanceManager.getDefault(UserPreferencesManager.class).getSimplePreferenceState(PREFERENCE_NAME));
    }

    /**
     * Follow a manager.
     *
     * @param manager the manager
     * @param enabled true to hold from the start
     */
    public TrainHolds(@Nonnull TrainRecordManager manager, boolean enabled) {
        this.manager = Objects.requireNonNull(manager, "manager");
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        manager.addPropertyChangeListener(TrainRecordManager.PROPERTY_POSSIBLE_TRAINS, possibleListener);
        for (TrainRecord r : manager.getRecords()) {
            r.addPropertyChangeListener(recordListener);
        }
        this.enabled = enabled;
        power.addPropertyChangeListener(BlockPower.PROPERTY_POWER, powerListener);
        InstanceManager.getDefault(BlockHolders.class).addSource(this);
        if (enabled) {
            ThreadingUtil.runOnLayoutEventually(this::updateAll);
        }
    }

    /**
     * The trains a part of which may still be in a Block, without starting
     * holding: empty if holding hasn't been started.
     *
     * @param block the Block
     * @return the trains; empty if none
     * @since 5.19.3
     */
    @Nonnull
    public static Set<TrainRecord> mayStillHold(@Nonnull Block block) {
        if (!InstanceManager.containsDefault(TrainHolds.class)) {
            return Set.of();
        }
        return InstanceManager.getDefault(TrainHolds.class).getMayStillHold(block);
    }

    /**
     * The trains a part of which may still be in a Block, though detection
     * may not show it: the rest of a train detected only at its front, for
     * example. Empty while holding is off.
     *
     * @param block the Block
     * @return the trains; empty if none; unmodifiable
     * @since 5.19.3
     */
    @Nonnull
    public Set<TrainRecord> getMayStillHold(@Nonnull Block block) {
        synchronized (held) {
            Set<TrainRecord> trains = held.get(block);
            return trains == null ? Set.of() : trains;
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Each train a part of which may still be in the same track, as a
     * holding of kind {@link jmri.BlockHolders.Kind#TRAIN_MAY_BE_IN}.
     */
    @Override
    @Nonnull
    public List<BlockHolders.Holding> getHoldings(@Nonnull Block track) {
        List<BlockHolders.Holding> list = new ArrayList<>();
        synchronized (held) {
            for (Map.Entry<Block, Set<TrainRecord>> e : held.entrySet()) {
                if (BlockHolders.isSameTrack(track, e.getKey())) {
                    for (TrainRecord r : e.getValue()) {
                        list.add(new BlockHolders.Holding(r, BlockHolders.Kind.TRAIN_MAY_BE_IN,
                                Bundle.getMessage("HeldMayStillBeIn", r.getName())));
                    }
                }
            }
        }
        return list;
    }

    /**
     * Start holding if the user has chosen it, as when panels are opened or
     * Dispatcher starts a train. Does nothing while holding isn't chosen, so
     * nothing is made or listened to.
     */
    public static void startIfChosen() {
        if (InstanceManager.getDefault(UserPreferencesManager.class).getSimplePreferenceState(PREFERENCE_NAME)) {
            InstanceManager.getDefault(TrainHolds.class);
        }
    }

    /**
     * Whether Blocks are given the trains they may still hold, asked without
     * starting holding.
     *
     * @return true if holding has been started and is on
     * @since 5.19.4
     */
    public static boolean isHolding() {
        return InstanceManager.containsDefault(TrainHolds.class)
                && InstanceManager.getDefault(TrainHolds.class).isEnabled();
    }

    /**
     * @return true if Blocks are given the trains they may still hold
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Turn holding on or off, and keep the choice as the user's preference.
     * Off lets go of every Block.
     *
     * @param on true to hold
     */
    public void setEnabled(boolean on) {
        if (on == enabled) {
            return;
        }
        enabled = on;
        InstanceManager.getDefault(UserPreferencesManager.class).setSimplePreferenceState(PREFERENCE_NAME, on);
        ThreadingUtil.runOnLayoutEventually(this::updateAll);
        firePropertyChange(PROPERTY_ENABLED, !on, on);
    }

    private void managerChanged(PropertyChangeEvent e) {
        if (e.getOldValue() instanceof TrainRecord) {
            TrainRecord r = (TrainRecord) e.getOldValue();
            r.removePropertyChangeListener(recordListener);
            ThreadingUtil.runOnLayoutEventually(() -> publish(r, Set.of()));
        }
        if (e.getNewValue() instanceof TrainRecord) {
            TrainRecord r = (TrainRecord) e.getNewValue();
            r.removePropertyChangeListener(recordListener);
            r.addPropertyChangeListener(recordListener);
            ThreadingUtil.runOnLayoutEventually(() -> update(r));
        }
    }

    /** A Block one of several trains is in is held for each of them, while it isn't known which it is. */
    private void possibleTrainsChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(this::updateAll);
    }

    private void recordChanged(PropertyChangeEvent e) {
        if (RECORD_PROPERTIES.contains(e.getPropertyName())) {
            TrainRecord r = (TrainRecord) e.getSource();
            ThreadingUtil.runOnLayoutEventually(() -> update(r));
            if (TrainRecord.PROPERTY_BLOCKS.equals(e.getPropertyName())
                    || TrainRecord.PROPERTY_DIRECTION.equals(e.getPropertyName())) {
                // whether it is the train coming up to a signal may be different now
                ThreadingUtil.runOnLayoutEventually(() -> InstanceManager.getDefault(BlockHolders.class)
                        .mayStillBeIn(published.getOrDefault(r, Set.of())));
            }
        }
    }

    private void updateAll() {
        for (TrainRecord r : new HashSet<>(published.keySet())) {
            if (!manager.getRecords().contains(r)) {
                publish(r, Set.of());
            }
        }
        for (TrainRecord r : manager.getRecords()) {
            update(r);
        }
    }

    private void update(TrainRecord r) {
        if (disposed) {
            return;
        }
        if (!enabled || r.isDisposed() || !r.isPlaced()) {
            publish(r, withoutPower(r));
            return;
        }
        Set<Block> now = new LinkedHashSet<>(manager.getPossibleBlocks(r));
        try {
            for (TrainExtent.Entry e : TrainExtent.of(r)) {
                now.add(e.getBlock());
            }
        } catch (RuntimeException ex) {
            // no less is held for this train than before, and the other trains' Blocks are still held
            LoggingUtil.warnOnce(log, "Can't work out where train {} may be", r.getName(), ex);
            now.addAll(published.getOrDefault(r, Set.of()));
            now.addAll(r.getBlocks());
        }
        publish(r, with(now, withoutPower(r)));
    }

    /**
     * The Blocks held for a train that go on being held whatever is worked
     * out now: a Block's detector says nothing until power is back and
     * detection has settled.
     */
    private Set<Block> withoutPower(TrainRecord r) {
        Set<Block> kept = new LinkedHashSet<>(published.getOrDefault(r, Set.of()));
        kept.removeIf(b -> !enabled || r.isDisposed() || !power.isPowerOffOrSettling(b));
        return kept;
    }

    private static Set<Block> with(Set<Block> some, Set<Block> more) {
        some.addAll(more);
        return some;
    }

    /**
     * Give a train to the Blocks it may now be in, and take it from those it
     * no longer may be.
     */
    private void publish(TrainRecord r, Set<Block> now) {
        Set<Block> before = published.getOrDefault(r, Set.of());
        Set<Block> changed = new LinkedHashSet<>();
        List<Block> letGo = new ArrayList<>();
        synchronized (held) {
            for (Block b : before) {
                if (!now.contains(b)) {
                    Set<TrainRecord> trains = new LinkedHashSet<>(held.getOrDefault(b, Set.of()));
                    trains.remove(r);
                    if (trains.isEmpty()) {
                        held.remove(b);
                        letGo.add(b);
                    } else {
                        held.put(b, Collections.unmodifiableSet(trains));
                    }
                    changed.add(b);
                }
            }
            for (Block b : now) {
                Set<TrainRecord> trains = held.getOrDefault(b, Set.of());
                if (!trains.contains(r)) {
                    Set<TrainRecord> more = new LinkedHashSet<>(trains);
                    more.add(r);
                    held.put(b, Collections.unmodifiableSet(more));
                    changed.add(b);
                }
            }
        }
        if (!letGo.isEmpty()) {
            // anything waiting for this track, such as a Dispatcher allocation, can look again
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
        if (!changed.isEmpty()) {
            changed.removeIf(b -> !now.contains(b));
            InstanceManager.getDefault(BlockHolders.class).mayStillBeIn(changed);
            changed.addAll(letGo);
            firePropertyChange(PROPERTY_HELD, null, Collections.unmodifiableSet(changed));
        }
        if (now.isEmpty()) {
            published.remove(r);
        } else {
            published.put(r, Set.copyOf(now));
        }
        if (published.isEmpty() || disposed) {
            timer.stop();
        } else if (!timer.isRunning()) {
            timer.start();
        }
    }

    /**
     * @param block a Block
     * @return what this works out for each train in it, as {@link TrainExtent}
     *         gives it; empty while holding is off
     */
    @Nonnull
    public List<TrainExtent.Entry> getEntries(@Nonnull Block block) {
        List<TrainExtent.Entry> list = new java.util.ArrayList<>();
        if (!enabled) {
            return list;
        }
        for (TrainRecord r : getMayStillHold(block)) {
            for (TrainExtent.Entry e : TrainExtent.of(r)) {
                if (e.getBlock() == block) {
                    list.add(e);
                }
            }
        }
        return list;
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        disposed = true;
        timer.stop();
        power.removePropertyChangeListener(BlockPower.PROPERTY_POWER, powerListener);
        manager.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        manager.removePropertyChangeListener(TrainRecordManager.PROPERTY_POSSIBLE_TRAINS, possibleListener);
        for (TrainRecord r : manager.getRecords()) {
            r.removePropertyChangeListener(recordListener);
        }
        for (TrainRecord r : new HashSet<>(published.keySet())) {
            publish(r, Set.of());
        }
        InstanceManager.getDefault(BlockHolders.class).removeSource(this);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainHolds.class);

}
