package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TimerTask;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.EntryPoint;
import jmri.Section;
import jmri.Sensor;

/**
 * Guards a stop that waits for a stopping sensor, in case the sensor never
 * goes active, or for the Block behind the train to empty, in case it never
 * does. While the train approaches its stop, it must not leave the Section it
 * is stopping in. The backstop stops it if it does:
 * <ul>
 * <li><b>A Block beyond the Section goes occupied.</b> Each Block just beyond
 * the end of the Section, in the direction of travel, is watched if it is
 * unoccupied and not allocated to another train when the stop starts. Nothing
 * else should enter it, unless it is allocated to another train meanwhile
 * ({@link #ignoreBlocks}), so its going occupied means this train has run past
 * its stop. This is exact, and needs no estimate.</li>
 * <li><b>Its head enters a Block outside the Section</b> that is reported to
 * the train, such as one allocated to it beyond the Section.</li>
 * <li><b>The train would pass the end of the Section.</b> When the train's
 * speed is given, the distance it has travelled since its head entered its
 * current Block is reckoned from that speed. When it reaches the end of the
 * Section, the train is stopped. The reckoning starts again each time the
 * head enters a Block, so its error is at most that over one Block. This
 * covers a Block beyond that is occupied or allocated to another train, where
 * its going occupied cannot be seen.</li>
 * </ul>
 * Before that, a train coming to its stopping sensor too fast to stop inside
 * the Section is slowed ({@link #slowInTime}).
 * <p>
 * Every such stop is reported, since the stopping sensor has failed or is in
 * the wrong place, or the Block behind has a detector that sticks or something
 * left in it.
 * <p>
 * The backstop does nothing while the sensor works: the train stops on the
 * sensor first. The Blocks beyond are then still watched, and the train's head
 * followed, until the train is given a speed again (when the backstop is
 * disposed of): a train that runs on past the end of the Section after its
 * stopping sensor has stopped it, because the sensor leaves it too little room
 * to stop, is reported, so that the cause is clear. The train has already been
 * told to stop, so it is not stopped again.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class StopBackstop {

    /**
     * The least time the detector of the Block behind must show nothing before
     * the train is stopped ahead of its sensor's delay, in milliseconds.
     */
    static final int SEEN_EMPTY_MS = 100;
    /** How often the distance travelled is reckoned, in milliseconds. */
    static final long RECKON_INTERVAL_MS = 100;

    private final List<Block> watched = new ArrayList<>();
    private final List<PropertyChangeListener> watchers = new ArrayList<>();
    private final Section section;
    private final ToDoubleFunction<Block> lengthRemainingFrom;
    private final DoubleSupplier speedMmPerSecond;
    private final Consumer<String> stop;
    /** While the train is to be slowed if it comes too fast to stop inside the Section: its speed, else null. */
    private DoubleSupplier approachSpeed = null;
    private DoubleSupplier toldSpeed = () -> 0.0;
    /** Told to slow, and its momentum may still be bringing it down to that speed. */
    private boolean slowing = false;
    private DoubleUnaryOperator needsMm = v -> 0.0;
    private Runnable slow = () -> { };
    private TimerTask reckoner = null;
    private Block anchor;
    private double travelledMm = 0.0;
    private long lastReckonNanos;
    private boolean finished = false;
    /** The Blocks beyond the Section whose going occupied is another train's doing. */
    private volatile Predicate<Block> ignored = b -> false;
    /** While the sensor of the Block behind has a delay going inactive: what watches it, and its timer. */
    private DelayWatch delayWatch = null;
    /** Once the stopping sensor has stopped the train: told of a run past the Section. */
    private Consumer<String> afterSensor = null;

    /**
     * Start guarding a stop.
     *
     * @param section             the Section the train is stopping in
     * @param beyond              the Blocks just beyond the end of the
     *                            Section that are unoccupied and not
     *                            allocated to another train; watched for
     *                            going occupied
     * @param headBlock           the Block the train's head is in
     * @param lengthRemainingFrom the length of the Section from the start of a
     *                            Block to its end, in mm
     * @param speedMmPerSecond    the train's current speed in mm per second,
     *                            or null if it is not known; with null, only
     *                            the Blocks beyond are watched
     * @param stop                stops the train, given the reason
     */
    StopBackstop(@Nonnull Section section, @Nonnull Collection<Block> beyond, @Nonnull Block headBlock,
            @Nonnull ToDoubleFunction<Block> lengthRemainingFrom,
            @CheckForNull DoubleSupplier speedMmPerSecond, @Nonnull Consumer<String> stop) {
        this.section = section;
        this.lengthRemainingFrom = lengthRemainingFrom;
        this.speedMmPerSecond = speedMmPerSecond;
        this.stop = stop;
        this.anchor = headBlock;
        this.lastReckonNanos = System.nanoTime();
        for (Block b : beyond) {
            PropertyChangeListener l = e -> {
                if ("state".equals(e.getPropertyName()) && e.getNewValue() instanceof Integer
                        && (Integer) e.getNewValue() == Block.OCCUPIED && !ignored.test(b)) {
                    fire("Block " + b.getDisplayName() + " beyond the stopping Section went occupied");
                }
            };
            watched.add(b);
            watchers.add(l);
            b.addPropertyChangeListener(l);
        }
        if (speedMmPerSecond != null) {
            startReckoning();
        }
    }

    private void startReckoning() {
        reckoner = new TimerTask() {
            @Override
            public void run() {
                reckon();
            }
        };
        jmri.util.TimerUtil.scheduleAtFixedRate(reckoner, RECKON_INTERVAL_MS, RECKON_INTERVAL_MS);
    }

    /**
     * Slow the train where the stopping sensor hasn't stopped it yet and it
     * has only just the room left to stop inside the Section: a sensor near
     * the end would stop it too late. The train is not stopped, so that it
     * still comes to its sensor. Once it is down to the speed it was told, it
     * is slowed again when that leaves it only just the room.
     *
     * @param speed   the most speed the train may be going at, in mm per second
     * @param told    the speed it was last told to go at, in mm per second
     * @param needsMm the distance it needs to stop in from a speed, in mm
     * @param slow    slows the train
     */
    void slowInTime(@Nonnull DoubleSupplier speed, @Nonnull DoubleSupplier told, @Nonnull DoubleUnaryOperator needsMm,
            @Nonnull Runnable slow) {
        synchronized (this) {
            if (finished) {
                return;
            }
            approachSpeed = speed;
            toldSpeed = told;
            this.needsMm = needsMm;
            this.slow = slow;
            if (reckoner == null) {
                lastReckonNanos = System.nanoTime();
                startReckoning();
            }
        }
    }

    /**
     * The Blocks just beyond the end of a Section, in the direction of travel:
     * those from which a train would enter it travelling the other way.
     *
     * @param section   the Section
     * @param direction the direction of travel, {@link Section#FORWARD} or
     *                  {@link Section#REVERSE}
     * @return the Blocks beyond its end
     */
    @Nonnull
    static List<Block> blocksBeyond(@Nonnull Section section, int direction) {
        List<EntryPoint> farEnd = direction == Section.REVERSE
                ? section.getForwardEntryPointList()
                : section.getReverseEntryPointList();
        List<Block> blocks = new ArrayList<>();
        for (EntryPoint ep : farEnd) {
            Block b = ep.getFromBlock();
            if (b != null && !blocks.contains(b)) {
                blocks.add(b);
            }
        }
        return blocks;
    }

    /**
     * @return the Section the train must not leave
     */
    @Nonnull
    Section getSection() {
        return section;
    }

    /**
     * The train's head has entered a Block: reckon from its start, or stop the
     * train if the Block is beyond the stopping Section.
     *
     * @param block the Block
     */
    void headEntered(@Nonnull Block block) {
        if (!section.containsBlock(block)) {
            fire("its head entered Block " + block.getDisplayName() + ", beyond the stopping Section");
            return;
        }
        synchronized (this) {
            anchor = block;
            travelledMm = 0.0;
            lastReckonNanos = System.nanoTime();
        }
    }

    /**
     * Take no notice of some Blocks beyond the Section going occupied.
     *
     * @param which tells, as a Block goes occupied, whether to ignore it, such
     *              as one that has been allocated to another train since the
     *              stop started
     */
    void ignoreBlocks(@Nonnull Predicate<Block> which) {
        ignored = which;
    }

    /**
     * The train was told to stop with its head part way along its Block: reckon
     * from there, not from the start of the Block.
     *
     * @param mm how far the head is into its Block
     */
    synchronized void headIsInto(double mm) {
        travelledMm = mm;
    }

    /**
     * The stopping sensor has stopped the train. From now on there is nothing
     * to reckon, but the Blocks beyond the Section are still watched and the
     * train's head followed: if the train runs on past the end of the Section,
     * the report is told why, once, instead of the train being stopped. Ends
     * when the backstop is disposed of, as the train is given a speed again.
     *
     * @param report told why, if the train runs past the Section
     */
    void sensorStopped(@Nonnull Consumer<String> report) {
        synchronized (this) {
            if (finished) {
                return;
            }
            afterSensor = report;
            if (reckoner != null) {
                reckoner.cancel();
                reckoner = null;
            }
        }
    }

    /**
     * Stop the train as its tail leaves the Block behind, where that Block's
     * sensor has a delay going inactive that would let the train run on for too
     * long: the Block does not empty until the delay is over. The sensor's
     * detector is taken at its word once it has shown nothing for as long as
     * there is time for, so that a flicker as the train goes through does not
     * stop it.
     *
     * @param sensor      the sensor of the Block behind
     * @param allowed     how long the train may be let run on, in milliseconds,
     *                    given how long it took from the start of this stop until
     *                    its tail left the Block
     * @param tailIsClear whether what left the Block was the train's tail, by
     *                    what the detectors of the Blocks behind it show
     * @param stopNow     stops the train; not reported, as nothing is wrong
     */
    void watchDelayed(@Nonnull Sensor sensor, @Nonnull DoubleUnaryOperator allowed,
            @Nonnull BooleanSupplier tailIsClear, @Nonnull Runnable stopNow) {
        DelayWatch watch = new DelayWatch(sensor, allowed, tailIsClear, stopNow);
        synchronized (this) {
            if (finished) {
                return;
            }
            delayWatch = watch;
        }
        sensor.addRawStateListener(watch);
        if (isFinished()) { // meanwhile
            sensor.removeRawStateListener(watch);
        } else if (sensor.getRawState() == Sensor.INACTIVE) {
            watch.rawStateChanged(sensor, Sensor.ACTIVE, Sensor.INACTIVE, System.nanoTime());
        }
    }

    /** Watches the detector of the Block behind, ahead of its sensor's delay going inactive. */
    private final class DelayWatch implements Sensor.RawStateListener {
        private final Sensor sensor;
        private final DoubleUnaryOperator allowed;
        private final BooleanSupplier tailIsClear;
        private final Runnable stopNow;
        private final long startedNanos = System.nanoTime();
        private TimerTask timer = null;

        DelayWatch(Sensor sensor, DoubleUnaryOperator allowed, BooleanSupplier tailIsClear, Runnable stopNow) {
            this.sensor = sensor;
            this.allowed = allowed;
            this.tailIsClear = tailIsClear;
            this.stopNow = stopNow;
        }

        @Override
        public void rawStateChanged(@Nonnull Sensor s, int oldState, int newState, long timeNanos) {
            synchronized (StopBackstop.this) {
                cancel();
                if (finished || newState != Sensor.INACTIVE || !tailIsClear.getAsBoolean()) {
                    return;
                }
                long allowedMs = Math.round(allowed.applyAsDouble(
                        Math.max(0.0, (timeNanos - startedNanos) / 1.0e6)));
                if (allowedMs >= s.getSensorDebounceGoingInActiveTimer()) {
                    return; // there is time for the sensor's delay
                }
                timer = new TimerTask() {
                    @Override
                    public void run() {
                        stopIfStillEmpty(this);
                    }
                };
                jmri.util.TimerUtil.schedule(timer, Math.max(SEEN_EMPTY_MS, allowedMs));
            }
        }

        private void stopIfStillEmpty(TimerTask ranOut) {
            synchronized (StopBackstop.this) {
                if (ranOut != timer || sensor.getRawState() != Sensor.INACTIVE || !tailIsClear.getAsBoolean()
                        || !finish()) {
                    return;
                }
            }
            stopNow.run();
        }

        /** Called with the backstop's lock held. */
        void cancel() {
            if (timer != null) {
                timer.cancel();
                timer = null;
            }
        }
    }

    /**
     * Add the distance travelled since the last reckoning, and stop the train
     * if it has reached the end of the Section, or slow it if it is time to.
     */
    void reckon() {
        String reason = null;
        Runnable slowNow = null;
        synchronized (this) {
            DoubleSupplier speed = speedMmPerSecond != null ? speedMmPerSecond : approachSpeed;
            if (finished || speed == null || afterSensor != null) {
                return;
            }
            long now = System.nanoTime();
            double seconds = (now - lastReckonNanos) / 1.0e9;
            lastReckonNanos = now;
            travelledMm += Math.max(0.0, speed.getAsDouble()) * seconds;
            double remaining = lengthRemainingFrom.applyAsDouble(anchor);
            if (approachSpeed != null) {
                double v = approachSpeed.getAsDouble();
                slowing = slowing && v > toldSpeed.getAsDouble() * 1.1;
                if (v > 0.0 && !slowing && remaining - travelledMm <= needsMm.applyAsDouble(v)) {
                    slowNow = slow;
                    slowing = true;
                }
            }
            if (speedMmPerSecond != null && travelledMm >= remaining) {
                reason = String.format("by reckoning it has reached the end of the stopping Section, %.0f mm after"
                        + " entering Block %s", travelledMm, anchor.getDisplayName());
            }
        }
        if (reason != null) {
            fire(reason);
        } else if (slowNow != null) {
            slowNow.run();
        }
    }

    /**
     * Stop the train, or once the stopping sensor has stopped it, report the
     * run past the Section; once, outside this object's lock: the train's own
     * lock may be held by a thread waiting to dispose of this backstop.
     */
    private void fire(String reason) {
        Consumer<String> tell;
        synchronized (this) {
            if (!finish()) {
                return;
            }
            tell = afterSensor != null ? afterSensor : stop;
        }
        tell.accept(reason);
    }

    /**
     * Stop guarding: remove the listeners and the reckoning. Called when the
     * stop is cancelled or the train is given a speed again.
     */
    void dispose() {
        finish();
    }

    /**
     * Finish guarding, once.
     *
     * @return true if this call finished it; false if it was already finished
     */
    private synchronized boolean finish() {
        if (finished) {
            return false;
        }
        finished = true;
        for (int i = 0; i < watched.size(); i++) {
            watched.get(i).removePropertyChangeListener(watchers.get(i));
        }
        watched.clear();
        watchers.clear();
        if (reckoner != null) {
            reckoner.cancel();
            reckoner = null;
        }
        if (delayWatch != null) {
            delayWatch.cancel();
            delayWatch.sensor.removeRawStateListener(delayWatch);
            delayWatch = null;
        }
        return true;
    }

    /**
     * @return true once the backstop has been disposed of or has stopped the
     *         train
     */
    synchronized boolean isFinished() {
        return finished;
    }
}
