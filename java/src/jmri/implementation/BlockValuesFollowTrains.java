package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.InvokeOnLayoutThread;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecordManager;
import jmri.util.ThreadingUtil;

/**
 * Has each Block's value name the train that train tracking places in it, so
 * that panels show where it says trains are.
 * <p>
 * A Block passes its value along itself: when it goes occupied it takes the
 * value of the neighbour the train seems to have come from. Where trains run
 * close together, that can be another train's. While this is active and train
 * tracking is sure enough of a train ({@link Confidence#CONFIRMED} or
 * {@link Confidence#ESTIMATED}), the value of each Block it is in is made to
 * name it. Otherwise a value is left as the Block set it.
 * <ul>
 * <li>Only a value the Block passed along, or none, is changed: one set on the
 * Block, by the operator, Dispatcher, a script or a reporter, is left alone
 * (see {@link Block#isValueFollowed()}).</li>
 * <li>A value written here is never taken by train tracking as news of the
 * train, even while it places trains from values passed along
 * ({@link TrainRecordManager#isFollowedValuesUsed()}): it came from train
 * tracking. See {@link #isWritten(Block)}.</li>
 * <li>A value that already names a train there, in whatever form, stays. Else
 * a train's value is taken from another Block it is in, or is its name. Where
 * several trains are in a Block, its value names the one that came in
 * first.</li>
 * <li>When the train has gone, the value written for it is cleared.</li>
 * <li>OBlocks are left alone, as Warrants keep their values.</li>
 * </ul>
 * Off unless chosen: {@link TrainTrackingPreferences#isBlockValuesFollowTrains()}.
 * Everything here runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class BlockValuesFollowTrains implements InstanceManagerAutoDefault {

    /** A value written here, and the train it was written for. */
    private static final class Written {
        final TrainRecord train;
        final Object value;

        Written(TrainRecord train, Object value) {
            this.train = train;
            this.value = value;
        }
    }

    private final Map<Block, Written> written = new ConcurrentHashMap<>(); // asked on any thread
    private final Map<TrainRecord, Object> lastValue = new WeakHashMap<>();
    private final Set<TrainRecord> watchedTrains = new HashSet<>();
    private final Set<Block> watchedBlocks = new HashSet<>();
    private final PropertyChangeListener trainListener = this::trainChanged;
    private final PropertyChangeListener blockListener = e -> updateSoon();
    private final PropertyChangeListener recordsListener = e -> updateSoon();
    private final AtomicBoolean waiting = new AtomicBoolean();
    private TrainRecordManager trains; // null while not active

    /**
     * Start or stop having Block values follow train tracking.
     *
     * @param on true to start; false to stop, leaving values as they are but
     *           for those of Blocks that show empty
     */
    public void setActive(boolean on) {
        ThreadingUtil.runOnLayout(() -> {
            if (on && trains == null) {
                trains = InstanceManager.getNullableDefault(TrainRecordManager.class);
                if (trains != null) {
                    trains.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, recordsListener);
                    update();
                }
            } else if (!on && trains != null) {
                stop();
            }
        });
    }

    /**
     * Whether a Block's value is one written here, rather than one the Block
     * took or was given.
     *
     * @param block the Block
     * @return true if it is; asked without making anything, on any thread
     */
    public static boolean isWritten(@Nonnull Block block) {
        if (!InstanceManager.containsDefault(BlockValuesFollowTrains.class)) {
            return false;
        }
        Written w = InstanceManager.getDefault(BlockValuesFollowTrains.class).written.get(block);
        return w != null && block.isValueFollowed() && w.value.equals(block.getValue());
    }

    private void stop() {
        trains.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, recordsListener);
        trains = null;
        watchedTrains.forEach(r -> r.removePropertyChangeListener(trainListener));
        watchedTrains.clear();
        watchBlocks(Set.of());
        written.forEach((b, w) -> {
            if (b.getState() != Block.OCCUPIED) {
                clear(b, w);
            }
        });
        written.clear();
        lastValue.clear();
    }

    private void trainChanged(PropertyChangeEvent e) {
        String name = e.getPropertyName();
        if (TrainRecord.PROPERTY_BLOCKS.equals(name) || TrainRecord.PROPERTY_CONFIDENCE.equals(name)
                || TrainRecord.PROPERTY_NAME.equals(name)) {
            updateSoon();
        }
    }

    /** Once what is happening now is over: a train is often entered in one Block and taken out of another together. */
    private void updateSoon() {
        if (waiting.compareAndSet(false, true)) {
            ThreadingUtil.runOnLayoutEventually(() -> {
                waiting.set(false);
                update();
            });
        }
    }

    @InvokeOnLayoutThread
    private void update() {
        if (trains == null) {
            return;
        }
        List<TrainRecord> records = trains.getRecords();
        watchTrains(records);
        Map<Block, List<TrainRecord>> sure = new LinkedHashMap<>();
        for (TrainRecord r : records) {
            if (isSure(r)) {
                for (Block b : r.getBlocks()) {
                    if (isInBlockTable(b)) {
                        sure.computeIfAbsent(b, k -> new ArrayList<>()).add(r);
                    }
                }
            }
        }
        // the trains that have gone, before those that have come
        written.entrySet().removeIf(e -> {
            TrainRecord r = e.getValue().train;
            boolean gone = r.isDisposed() || !r.getBlocks().contains(e.getKey());
            if (gone) {
                clear(e.getKey(), e.getValue());
            }
            return gone;
        });
        sure.keySet().forEach(this::noteValue);
        sure.forEach(this::nameTrain);
        watchBlocks(sure.keySet());
    }

    private static boolean isSure(TrainRecord r) {
        return !r.isDisposed()
                && (r.getConfidence() == Confidence.CONFIRMED || r.getConfidence() == Confidence.ESTIMATED);
    }

    private static boolean isInBlockTable(Block b) {
        return InstanceManager.getDefault(BlockManager.class).getBySystemName(b.getSystemName()) == b;
    }

    /** The form a train's value has, such as its roster entry, kept for the next Block it goes into. */
    private void noteValue(Block b) {
        TrainRecord named = trains.getByValue(b.getValue());
        if (named != null) {
            lastValue.put(named, b.getValue());
        }
    }

    private void nameTrain(Block b, List<TrainRecord> in) {
        Object now = b.getValue();
        if (now != null && (!b.isValueFollowed() || in.contains(trains.getByValue(now)))) {
            return; // set by someone, or right already
        }
        TrainRecord first = in.get(0);
        for (TrainRecord r : in) {
            Long entered = enteredNanos(r, b);
            Long before = enteredNanos(first, b);
            if (entered != null && before != null && entered - before < 0) {
                first = r;
            }
        }
        Object value = lastValue.get(first);
        if (value == null || trains.getByValue(value) != first) {
            value = first.getName();
        }
        written.put(b, new Written(first, value));
        b.followValue(value);
    }

    @CheckForNull
    private static Long enteredNanos(TrainRecord r, @Nonnull Block b) {
        Long latest = null;
        for (TrainRecord.TrailEntry e : r.getTrail()) {
            if (e.getBlock() == b && (latest == null || e.getTimeNanos() - latest > 0)) {
                latest = e.getTimeNanos();
            }
        }
        return latest;
    }

    private static void clear(Block b, Written w) {
        if (b.isValueFollowed() && w.value.equals(b.getValue())) {
            b.followValue(null);
        }
    }

    private void watchTrains(List<TrainRecord> records) {
        watchedTrains.removeIf(r -> {
            if (!records.contains(r)) {
                r.removePropertyChangeListener(trainListener);
                return true;
            }
            return false;
        });
        for (TrainRecord r : records) {
            if (watchedTrains.add(r)) {
                r.addPropertyChangeListener(trainListener);
            }
        }
    }

    private void watchBlocks(Set<Block> blocks) {
        watchedBlocks.removeIf(b -> {
            if (!blocks.contains(b)) {
                b.removePropertyChangeListener(Block.PROPERTY_VALUE, blockListener);
                return true;
            }
            return false;
        });
        for (Block b : blocks) {
            if (watchedBlocks.add(b)) {
                b.addPropertyChangeListener(Block.PROPERTY_VALUE, blockListener);
            }
        }
    }
}
