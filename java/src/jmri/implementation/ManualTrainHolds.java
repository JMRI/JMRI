package jmri.implementation;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockHolders;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.LocoAddress;
import jmri.Path;
import jmri.TrainRecord;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.RosterEntry;
import jmri.jmrit.roster.RosterSpeedProfile;
import jmri.jmrit.trainrecord.RosterMomentum;
import jmri.jmrit.trainrecord.TrainExtent;
import jmri.jmrit.trainrecord.TrainPositionEstimate;
import jmri.jmrit.trainrecord.TrainPositionEstimator;
import jmri.jmrit.trainrecord.TrainTrackingMeasurements;
import jmri.jmrix.ThrottleSpeedLimits;
import jmri.util.ThreadingUtil;

/**
 * Manual trains hold track as they go: a train no one runs automatically
 * holds the Blocks it is in and the Block ahead of it, if no one else holds
 * that Block, and is stopped before track another holds.
 * <p>
 * A <em>manual train</em> is a train record that is placed, knows which end is
 * its front, and is not kept to reserved Blocks (so Dispatcher isn't running
 * it automatically): a train placed by dropping its loco marker on a Block and
 * driven with a throttle, for example.
 * <ul>
 * <li>It holds every Block it is in, and every Block a part of it that
 * detection can't see may still be in ({@link TrainExtent}): the stock behind
 * a loco that is all its detectors see, for example.</li>
 * <li>It holds the Block ahead, each Block joined to its leading end by a Path
 * that is set, other than the Block it came from, when no one else holds that
 * track. A Block it already holds stays held. A Block Dispatcher has reserved
 * for this same train (in Dispatcher's manual mode) is its own.</li>
 * <li>When the Block ahead is held by another, the train is refused it, and its
 * locos are limited to speed 0 through {@link ThrottleSpeedLimits}, with the
 * reason, so a throttle JMRI holds can't drive it on. The limit is lifted when
 * the way ahead is free and held for it.</li>
 * <li>A train whose place in its Block is known, from its lead loco's speed
 * profile ({@link TrainPositionEstimator}), is stopped in time rather than at
 * once. On the move it holds ahead, Block after Block, as far as it needs to
 * stop from the speed it is going or has been sent, and half as far again.
 * Where a Block within the distance it would need to stop from full speed is
 * held by another, its locos are limited to the highest speed from which it
 * can still stop {@link #STOP_SHORT_MM} short of that Block, allowing for
 * its decoder's momentum ({@link Braking}), and to 0 once it must stop to do
 * so: it is brought to a stand close to that Block, not wherever it was
 * when it was refused, and held there until the Block is free.</li>
 * <li>A Block is let go of once the train is no longer in it and it is not
 * ahead, and the other systems are told, through
 * {@link BlockHolders#released(Iterable)}.</li>
 * </ul>
 * Its holdings are {@link jmri.BlockHolders.Kind#MANUAL_TRAIN} holdings,
 * which Dispatcher, Warrants and Entry/Exit keep off.
 * <p>
 * Off unless chosen: {@link TrainTrackingPreferences#isManualTrainsHoldTrack()}.
 * Everything here runs on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class ManualTrainHolds implements BlockHolders.Source, InstanceManagerAutoDefault {

    /**
     * How often each manual train's holdings are looked at again, for
     * turnouts changed ahead of it and track let go of, in milliseconds.
     */
    static final int RECHECK_INTERVAL = 500;
    /**
     * How often they are looked at while a train is closing on track it is
     * refused, in milliseconds.
     */
    static final int CLOSING_INTERVAL = 100;
    /**
     * How long a train is taken to run on before a stop takes hold: the time
     * between looks while it is closing, and its command on the way, in
     * seconds.
     */
    static final double REACTION_SECONDS = 0.3;
    /** How far short of track it is refused a train is brought to a stand, in millimetres. */
    static final double STOP_SHORT_MM = 40.0;
    /**
     * How far ahead a train on the move holds: this many times the distance
     * it needs to stop, and {@link #HOLD_SECONDS} at its speed.
     */
    static final double HOLD_FACTOR = 1.5;
    /** See {@link #HOLD_FACTOR}. */
    static final double HOLD_SECONDS = 1.0;
    /**
     * A Block held ahead is kept while it is within this many times the
     * distance a train holds ahead, so that track isn't let go of and taken
     * again as its speed varies.
     */
    static final double KEEP_FACTOR = 2.0;
    /** A limit this high is no limit. */
    private static final float NO_LIMIT = 1.0f;

    // read by other systems on any thread through getHoldings: each value is an unmodifiable copy
    private final Map<TrainRecord, Set<Block>> held = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<TrainRecord, String> refused = new HashMap<>();
    private final Map<TrainRecord, Set<LocoAddress>> limited = new HashMap<>();
    // each loco's decoder momentum, from its roster file
    private final RosterMomentum momenta = new RosterMomentum();
    // the Block each train has had to be stopped for: it is held at 0 until that Block is free
    private final Map<TrainRecord, Block> stoppedFor = new HashMap<>();
    private final Set<TrainRecord> watched = new HashSet<>();
    private final PropertyChangeListener recordListener = this::recordChanged;
    private final PropertyChangeListener managerListener = e -> update();
    private javax.swing.Timer timer;
    private boolean started = false;
    private boolean updating = false;
    // true if the last look found a train closing on track it is refused
    private boolean closing = false;

    /**
     * Start or stop holding track for manual trains.
     *
     * @param on true to start, false to stop and let go of everything held
     */
    public void setActive(boolean on) {
        ThreadingUtil.runOnLayout(() -> {
            if (on) {
                start();
            } else {
                stop();
            }
        });
    }

    public boolean isActive() {
        return started;
    }

    private void start() {
        if (started) {
            return;
        }
        started = true;
        InstanceManager.getDefault(BlockHolders.class).addSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        timer = new javax.swing.Timer(RECHECK_INTERVAL, e -> update());
        timer.setRepeats(true);
        timer.start();
        update();
    }

    private void stop() {
        if (!started) {
            return;
        }
        started = false;
        if (timer != null) {
            timer.stop();
            timer = null;
        }
        InstanceManager.getDefault(BlockHolders.class).removeSource(this);
        TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
        if (trm != null) {
            trm.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, managerListener);
        }
        for (TrainRecord r : watched) {
            r.removePropertyChangeListener(recordListener);
        }
        watched.clear();
        List<Block> letGo = new ArrayList<>();
        for (Set<Block> blocks : held.values()) {
            letGo.addAll(blocks);
        }
        held.clear();
        refused.clear();
        stoppedFor.clear();
        for (TrainRecord r : new ArrayList<>(limited.keySet())) {
            setLimited(r, null);
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    private void recordChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(this::update);
    }

    /**
     * Look at every train's holdings again. Called when a record changes, on a
     * timer, and when another system lets go of track.
     */
    void update() {
        if (!started || updating) {
            return;
        }
        updating = true;
        List<Block> letGo = new ArrayList<>();
        try {
            TrainRecordManager trm = InstanceManager.getNullableDefault(TrainRecordManager.class);
            List<TrainRecord> records = trm == null ? List.of() : trm.getRecords();
            for (TrainRecord r : records) {
                if (watched.add(r)) {
                    r.addPropertyChangeListener(recordListener);
                }
            }
            for (TrainRecord r : new ArrayList<>(held.keySet())) {
                if (!records.contains(r)) {
                    letGo.addAll(held.remove(r));
                    refused.remove(r);
                    stoppedFor.remove(r);
                    setLimited(r, null);
                }
            }
            closing = false;
            for (TrainRecord r : records) {
                letGo.addAll(update(r));
            }
            int interval = closing ? CLOSING_INTERVAL : RECHECK_INTERVAL;
            if (timer != null && timer.getDelay() != interval) {
                timer.setInitialDelay(interval);
                timer.setDelay(interval);
                timer.restart();
            }
        } finally {
            updating = false;
        }
        if (!letGo.isEmpty()) {
            InstanceManager.getDefault(BlockHolders.class).released(letGo);
        }
    }

    /**
     * @return the Blocks this train has let go of
     */
    private List<Block> update(TrainRecord r) {
        Set<Block> before = held.getOrDefault(r, Set.of());
        Set<Block> now = new LinkedHashSet<>();
        String frontRefusal = null;
        String rearRefusal = null;
        float frontLimit = 0.0f;
        float rearLimit = 0.0f;
        Ahead ahead = null;
        if (isManual(r)) {
            Sides sides = sides(r);
            now.addAll(sides.in);
            // the way it is going, or, while it stands, the way its front faces; both if it isn't known which is
            // its front
            Boolean frontFirst = goingFrontFirst(r);
            boolean holdFront = !r.isFrontKnown() || !Boolean.FALSE.equals(frontFirst);
            boolean holdRear = !r.isFrontKnown() || Boolean.FALSE.equals(frontFirst);
            frontRefusal = take(r, sides.front, holdFront, before, now);
            rearRefusal = take(r, sides.rear, holdRear, before, now);
            // stock it pushes that its detectors can't see may be in another's track already
            if (frontRefusal == null && holdFront) {
                frontRefusal = inAnothers(r, sides.mayBeInAtFront);
            }
            if (rearRefusal == null && holdRear) {
                rearRefusal = inAnothers(r, sides.mayBeInAtRear);
            }
            // where its place in its Block is known: stopped in time, not at once
            ahead = lookAhead(r, sides, before, now);
            if (ahead != null && ahead.end == TrainRecord.End.FRONT) {
                frontRefusal = ahead.reason;
                frontLimit = ahead.limit;
            } else if (ahead != null) {
                rearRefusal = ahead.reason;
                rearLimit = ahead.limit;
            }
            if (ahead != null && ahead.closing) {
                closing = true;
            }
        }
        if (ahead == null) {
            stoppedFor.remove(r);
        }
        if (now.isEmpty()) {
            held.remove(r);
        } else {
            held.put(r, java.util.Collections.unmodifiableSet(now));
        }
        String refusal = frontRefusal != null ? frontRefusal : rearRefusal;
        if (refusal == null) {
            refused.remove(r);
        } else if (!refusal.equals(refused.put(r, refusal))) {
            log.info("Manual train {}: {}", r.getName(), refusal);
        }
        setLimited(r, frontLimit, frontRefusal, rearLimit, rearRefusal);
        List<Block> letGo = new ArrayList<>();
        for (Block b : before) {
            if (!now.contains(b)) {
                letGo.add(b);
            }
        }
        return letGo;
    }

    /**
     * Take the Blocks beyond one end of a train that no one else holds, and
     * say why it is refused that way, if it is.
     *
     * @param hold   true to hold those Blocks for it: the way it is going
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return why it is refused that way, or null if it isn't
     */
    @CheckForNull
    private String take(TrainRecord r, Set<Block> beyond, boolean hold, Set<Block> before, Set<Block> now) {
        String refusal = null;
        for (Block b : beyond) {
            if (before.contains(b)) {
                if (hold) {
                    now.add(b);
                }
                continue;
            }
            BlockHolders.Holding other = heldByAnother(r, b);
            if (other == null) {
                if (hold) {
                    now.add(b);
                }
            } else if (refusal == null) {
                refusal = Bundle.getMessage("ManualTrainRefused", b.getDisplayName(), other.getDescription());
            }
        }
        return refusal;
    }

    /**
     * @return why the train is refused the way a part of it that can't be
     *         seen reaches, if another holds a Block that part may be in
     */
    @CheckForNull
    private String inAnothers(TrainRecord r, Set<Block> mayBeIn) {
        for (Block b : mayBeIn) {
            BlockHolders.Holding other = heldByAnother(r, b);
            if (other != null) {
                return Bundle.getMessage("ManualTrainRefused", b.getDisplayName(), other.getDescription());
            }
        }
        return null;
    }

    /**
     * Limit each of the train's locos going the way that is refused, to 0 or
     * to the speed it can still stop from, and leave it free going the other,
     * so that it can be driven back away. Until the train has been seen to
     * move into a Block, which way a loco takes it isn't known, so a loco is
     * then limited either way.
     *
     * @param frontLimit  the highest speed setting going front first
     * @param frontReason why it is limited going front first, or null if it
     *                    isn't
     * @param rearLimit   the highest speed setting going rear first
     * @param rearReason  why it is limited going rear first, or null if it
     *                    isn't
     */
    private void setLimited(TrainRecord r, float frontLimit, @CheckForNull String frontReason, float rearLimit,
            @CheckForNull String rearReason) {
        ThrottleSpeedLimits limits = InstanceManager.getDefault(ThrottleSpeedLimits.class);
        Set<LocoAddress> was = limited.getOrDefault(r, Set.of());
        Set<LocoAddress> now = new LinkedHashSet<>();
        boolean front = frontReason != null && frontLimit < NO_LIMIT;
        boolean rear = rearReason != null && rearLimit < NO_LIMIT;
        if ((front || rear) && !r.isDisposed()) {
            for (LocoAddress a : r.getLocoAddresses()) {
                Boolean frontWay = frontDirection(r, a);
                now.add(a);
                if (frontWay == null || (front && rear)) {
                    float limit = front && rear ? Math.min(frontLimit, rearLimit) : front ? frontLimit : rearLimit;
                    limits.setLimit(r, a, limit, front ? frontReason : rearReason, null);
                } else if (front) {
                    limits.setLimit(r, a, frontLimit, frontReason, frontWay);
                } else {
                    limits.setLimit(r, a, rearLimit, rearReason, !frontWay);
                }
            }
        }
        for (LocoAddress a : was) {
            if (!now.contains(a)) {
                limits.clearLimit(r, a);
            }
        }
        if (now.isEmpty()) {
            limited.remove(r);
        } else {
            limited.put(r, now);
        }
    }

    private void setLimited(TrainRecord r, @CheckForNull String reason) {
        setLimited(r, 0.0f, reason, 0.0f, reason);
    }

    /**
     * What lies ahead of a train whose place in its Block is known: how fast
     * it may go, and why.
     */
    private static final class Ahead {

        /** The end of the train that leads. */
        final TrainRecord.End end;
        /** The highest speed setting it may go at that way; {@link #NO_LIMIT} if it needn't be held back. */
        final float limit;
        /** Why it is held back, or null if no Block it could need to stop for is refused it. */
        final String reason;
        /** True if it is on the move and near where it must slow. */
        final boolean closing;

        Ahead(TrainRecord.End end, float limit, @CheckForNull String reason, boolean closing) {
            this.end = end;
            this.limit = limit;
            this.reason = reason;
            this.closing = closing;
        }
    }

    /** A Block on the way ahead of a train: how far its leading end has to go to reach it. */
    private static final class Step {

        final Block block;
        final Block from;
        final double toIt;

        Step(Block block, Block from, double toIt) {
            this.block = block;
            this.from = from;
            this.toIt = toIt;
        }
    }

    /**
     * Look ahead of a train whose place in its Block is known. On the move,
     * hold the Blocks ahead that no one else holds as far as it needs to stop
     * ({@link #HOLD_FACTOR}). Find the nearest Block another holds within the
     * distance it would need to stop from full speed, and how fast it may go
     * to stop short of that.
     *
     * @param sides  where it is, and the Blocks beyond each end
     * @param before the Blocks it held before
     * @param now    the Blocks it holds now, added to
     * @return what lies ahead; null if its place isn't known (it has no speed
     *         profile, hasn't been seen to enter the Block it leads in, has
     *         turned back since, or leads with stock that can't be seen) or
     *         the length of that Block isn't, when it is stopped at once
     *         before track it is refused
     */
    @CheckForNull
    private Ahead lookAhead(TrainRecord r, Sides sides, Set<Block> before, Set<Block> now) {
        jmri.BasicRosterEntry first = r.getFirstRosterEntry();
        LocoAddress lead = first instanceof RosterEntry ? first.getDccLocoAddress() : null;
        RosterSpeedProfile profile = lead == null ? null : ((RosterEntry) first).getSpeedProfile();
        // the way its loco is driven: as it was last sent a speed
        TrainRecord.SpeedCommand driven = null;
        if (profile != null) {
            for (TrainRecord.SpeedCommand c : r.getCommands(lead)) {
                if (!c.isRelease() && c.getSpeedSetting() > 0.0f) {
                    driven = c;
                }
            }
        }
        if (driven == null) {
            return null;
        }
        TrainPositionEstimator.Momentum momentum = momenta.of(first);
        TrainPositionEstimate est = TrainPositionEstimator.estimate(r, momentum, System.nanoTime());
        if (est == null) {
            return null;
        }
        boolean frontLeads = est.getEnd() == TrainRecord.End.FRONT;
        List<Block> blocks = r.getBlocks();
        Block in = frontLeads ? blocks.get(0) : blocks.get(blocks.size() - 1);
        Block from = cameFrom(r, in);
        if (est.getBlock() != in || from == null || !(in.getLengthMm() > 0.0f)
                || !(frontLeads ? sides.mayBeInAtFront : sides.mayBeInAtRear).isEmpty()) {
            return null;
        }
        Braking braking = new Braking(profile, driven.isForward(), TrainPositionEstimator.speedRatio(
                InstanceManager.getDefault(TrainTrackingMeasurements.class).getArrivals(r)), momentum);
        if (!(braking.speed(1.0) > 0.0)) {
            return null; // no speeds that way in its profile
        }
        TrainRecord.SpeedCommand last = r.getLastCommand(lead);
        double sent = last == null || last.isRelease() ? 0.0 : Math.max(0.0, Math.min(1.0, last.getSpeedSetting()));
        // the speed it is going, as its decoder's momentum has it: of the estimate's two speeds, the one that
        // isn't the speed its loco is sent, which it is still on its way to
        double sentSpeed = braking.speed(sent);
        double speed = Math.abs(est.getMaxSpeed() - sentSpeed) <= Math.abs(est.getMinSpeed() - sentSpeed)
                ? est.getMinSpeed() : est.getMaxSpeed();
        double settingNow = braking.setting(speed);
        double need = braking.from(settingNow);
        // the speed it is heading for: what its loco is sent, if that is more than it is going
        double heading = Math.max(settingNow, sent);
        double reach = heading > 0.0
                ? braking.from(heading) * HOLD_FACTOR + braking.speed(heading) * HOLD_SECONDS + STOP_SHORT_MM : 0.0;
        // looked at: as far as it would need to stop from full speed, and as far as it holds or keeps
        double sight = Math.max(braking.from(1.0) + STOP_SHORT_MM, reach * KEEP_FACTOR);
        double nearest = Double.POSITIVE_INFINITY;
        Block refusedBlock = null;
        BlockHolders.Holding holding = null;
        Set<Block> seen = new HashSet<>(sides.in);
        java.util.ArrayDeque<Step> walk = new java.util.ArrayDeque<>();
        for (Block b : frontLeads ? sides.front : sides.rear) {
            walk.add(new Step(b, in, Math.max(0.0, in.getRouteLengthMm(from, b) - est.getMaxMm())));
        }
        while (!walk.isEmpty()) {
            Step step = walk.poll();
            if (!seen.add(step.block)) {
                continue;
            }
            if (!now.contains(step.block)) { // not the Block ahead, taken already
                BlockHolders.Holding other = heldByAnother(r, step.block);
                if (other != null) {
                    if (step.toIt < nearest) {
                        nearest = step.toIt;
                        refusedBlock = step.block;
                        holding = other;
                    }
                    continue;
                }
                if (step.toIt < reach || (before.contains(step.block) && step.toIt < reach * KEEP_FACTOR)) {
                    now.add(step.block);
                }
            }
            for (Block on : joined(step.block, seen)) {
                double through = step.block.getRouteLengthMm(step.from, on);
                // a Block with no length: how far on the next is isn't known, so it isn't looked at from here
                if (through > 0.0 && step.toIt + through < sight) {
                    walk.add(new Step(on, step.block, step.toIt + through));
                }
            }
        }
        if (refusedBlock == null || holding == null) {
            stoppedFor.remove(r);
            return new Ahead(est.getEnd(), NO_LIMIT, null, false);
        }
        double room = nearest - STOP_SHORT_MM;
        float limit;
        if (stoppedFor.get(r) == refusedBlock) {
            limit = 0.0f; // stopped for it already: held until it is free
        } else if (need >= room) {
            limit = 0.0f; // it must stop now to stop short of it
            log.debug("{}: {} mm to {}, {} mm to stop from {} mm/s: stopped", r.getName(), nearest,
                    refusedBlock.getDisplayName(), need, speed);
        } else {
            limit = braking.settingToStopWithin(room);
        }
        if (limit > 0.0f) {
            stoppedFor.remove(r);
        } else {
            stoppedFor.put(r, refusedBlock);
        }
        if (limit >= NO_LIMIT) {
            return new Ahead(est.getEnd(), NO_LIMIT, null, false); // nothing near enough to hold it back
        }
        boolean near = speed > 0.0 && room < need * 2.0 + speed * 2.0 * RECHECK_INTERVAL / 1000.0;
        return new Ahead(est.getEnd(), limit, Bundle.getMessage("ManualTrainRefused", refusedBlock.getDisplayName(),
                holding.getDescription()), near);
    }

    /**
     * How far a train runs on when it is told to stop: for
     * {@link #REACTION_SECONDS} at the speed it is going, then slowing as its
     * decoder's momentum has it, its speed setting falling evenly to 0, at
     * the speeds its lead loco's speed profile gives for each setting on the
     * way.
     */
    static final class Braking {

        private static final int STEPS = 20;
        private final RosterSpeedProfile profile;
        private final boolean forward;
        private final double ratio;
        private final double decelerationSeconds;

        /**
         * @param profile  the lead loco's speed profile
         * @param forward  the direction the loco is driven
         * @param ratio    the train's speed as a fraction of the speed its
         *                 profile gives (see
         *                 {@link TrainPositionEstimator#speedRatio})
         * @param momentum the loco's decoder momentum
         */
        Braking(@Nonnull RosterSpeedProfile profile, boolean forward, double ratio,
                @Nonnull TrainPositionEstimator.Momentum momentum) {
            this.profile = profile;
            this.forward = forward;
            this.ratio = ratio;
            this.decelerationSeconds = momentum.getDecelerationSeconds();
        }

        /**
         * @param setting a speed setting, 0 to 1
         * @return the train's speed at it, mm/s
         */
        double speed(double setting) {
            return setting <= 0.0 ? 0.0 : profile.getSpeed((float) Math.min(1.0, setting), forward) * ratio;
        }

        /**
         * @param speedMms a speed, mm/s
         * @return the lowest speed setting that gives it, to a thousandth; 1
         *         if none does
         */
        double setting(double speedMms) {
            if (speedMms <= 0.0) {
                return 0.0;
            }
            double low = 0.0;
            double high = 1.0;
            for (int i = 0; i < 10; i++) {
                double mid = (low + high) / 2.0;
                if (speed(mid) >= speedMms) {
                    high = mid;
                } else {
                    low = mid;
                }
            }
            return high;
        }

        /**
         * @param setting the speed setting the train is running at, 0 to 1
         * @return how far it runs on if it is told to stop now, mm
         */
        double from(double setting) {
            if (setting <= 0.0) {
                return 0.0;
            }
            double sum = 0.0;
            for (int i = 0; i < STEPS; i++) {
                sum += speed(setting * (i + 0.5) / STEPS);
            }
            return speed(setting) * REACTION_SECONDS + decelerationSeconds * setting * sum / STEPS;
        }

        /**
         * @param roomMm the distance there is to stop in, mm
         * @return the highest speed setting, to a hundredth, from which the
         *         train can still stop within that distance; 1 if it can
         *         from full speed
         */
        float settingToStopWithin(double roomMm) {
            if (roomMm <= 0.0) {
                return 0.0f;
            }
            if (from(1.0) <= roomMm) {
                return NO_LIMIT;
            }
            double low = 0.0;
            double high = 1.0;
            for (int i = 0; i < 10; i++) {
                double mid = (low + high) / 2.0;
                if (from(mid) <= roomMm) {
                    low = mid;
                } else {
                    high = mid;
                }
            }
            return (float) (Math.floor(low * 100.0) / 100.0);
        }
    }

    /**
     * @param r a train record
     * @return true if it is a manual train: placed, and not kept to reserved
     *         Blocks (so not run automatically by Dispatcher)
     */
    static boolean isManual(@Nonnull TrainRecord r) {
        return !r.isDisposed() && r.isPlaced() && !r.isKeptToReservedBlocks();
    }

    /**
     * Where a train is, and the Blocks beyond each end of it.
     * <p>
     * It is in the Blocks its record has it in, and may be in those a part of
     * it that detection can't see reaches ({@link TrainExtent}). The Blocks
     * beyond an end are those joined, by a Path that is set, to the Block at
     * that end or to a Block that end's unseen part may be in, other than the
     * Blocks the train is or may be in. For a train in one Block, the Block it
     * came from is beyond its rear, and the others beyond its front; if it
     * isn't known where it came from, all are beyond its front.
     */
    static final class Sides {
        final Set<Block> in = new LinkedHashSet<>();
        final Set<Block> mayBeInAtFront = new LinkedHashSet<>();
        final Set<Block> mayBeInAtRear = new LinkedHashSet<>();
        final Set<Block> front = new LinkedHashSet<>();
        final Set<Block> rear = new LinkedHashSet<>();
    }

    @Nonnull
    static Sides sides(@Nonnull TrainRecord r) {
        Sides sides = new Sides();
        List<Block> blocks = r.getBlocks(); // front first
        if (blocks.isEmpty()) {
            return sides;
        }
        sides.in.addAll(blocks);
        for (TrainExtent.Entry e : TrainExtent.of(r)) {
            sides.in.add(e.getBlock());
            if (e.getKind() == TrainExtent.Kind.MAY_STILL_BE_HERE) {
                (e.getEnd() == TrainRecord.End.FRONT ? sides.mayBeInAtFront : sides.mayBeInAtRear).add(e.getBlock());
            }
        }
        if (blocks.size() > 1) {
            sides.front.addAll(joined(blocks.get(0), sides.in));
            sides.rear.addAll(joined(blocks.get(blocks.size() - 1), sides.in));
        } else {
            Block in = blocks.get(0);
            Block from = cameFrom(r, in);
            for (Block b : joined(in, sides.in)) {
                if (b == from) {
                    sides.rear.add(b);
                } else {
                    sides.front.add(b);
                }
            }
        }
        for (Block b : sides.mayBeInAtFront) {
            sides.front.addAll(joined(b, sides.in));
        }
        for (Block b : sides.mayBeInAtRear) {
            sides.rear.addAll(joined(b, sides.in));
        }
        return sides;
    }

    private static Set<Block> joined(Block from, Set<Block> except) {
        Set<Block> found = new LinkedHashSet<>();
        for (Path p : from.getPaths()) {
            Block b = p.getBlock();
            if (b != null && !except.contains(b) && p.checkPathSet()) {
                found.add(b);
            }
        }
        return found;
    }

    /**
     * The Blocks ahead of a train: beyond its front end. Kept for the tests of
     * the first version; see {@link #sides(TrainRecord)}.
     *
     * @param r the train's record
     * @return the Blocks beyond its front
     */
    @Nonnull
    static Set<Block> blocksAhead(@Nonnull TrainRecord r) {
        return sides(r).front;
    }

    @CheckForNull
    private static Block cameFrom(TrainRecord r, Block in) {
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        for (int i = trail.size() - 1; i >= 0; i--) {
            if (trail.get(i).getBlock() == in) {
                return trail.get(i).getFrom();
            }
        }
        return null;
    }

    /**
     * The throttle direction that takes a loco's train front first: the one
     * it was driven in when the train last moved, as its record has that move
     * (which end led), turned round if its rear led then.
     *
     * @param r the train's record
     * @param a one of its locos
     * @return true for forward, false for reverse, null if not known: its
     *         front isn't known, it hasn't been seen to move, or that loco
     *         wasn't driven then
     */
    @CheckForNull
    static Boolean frontDirection(@Nonnull TrainRecord r, @Nonnull LocoAddress a) {
        TrainRecord.End leading = r.isFrontKnown() ? r.getLeadingEnd() : null;
        List<TrainRecord.TrailEntry> trail = r.getTrail();
        if (leading == null || trail.isEmpty()) {
            return null;
        }
        long moved = trail.get(trail.size() - 1).getTimeNanos();
        Boolean way = null;
        for (TrainRecord.SpeedCommand c : r.getCommands(a)) {
            if (c.getTimeNanos() > moved) {
                break;
            }
            if (c.isRelease()) {
                way = null;
            } else if (c.getSpeedSetting() > 0.0f) {
                way = c.isForward();
            }
        }
        if (way == null) {
            return null;
        }
        return leading == TrainRecord.End.FRONT ? way : !way;
    }

    /**
     * @return true if the train is being driven front first, false if rear
     *         first, null if it is standing or that isn't known
     */
    @CheckForNull
    static Boolean goingFrontFirst(@Nonnull TrainRecord r) {
        TrainRecord.SpeedCommand last = r.getLastCommand();
        if (last == null || last.isRelease() || !(last.getSpeedSetting() > 0.0f)) {
            return null;
        }
        Boolean frontWay = frontDirection(r, last.getAddress());
        return frontWay == null ? null : frontWay == last.isForward();
    }

    /**
     * Who else holds a Block's track: any holding other than this train's own,
     * which are its own holdings here and, for a train Dispatcher has in
     * manual mode, the Blocks Dispatcher has reserved for it.
     */
    @CheckForNull
    private BlockHolders.Holding heldByAnother(TrainRecord r, Block b) {
        for (Block mine : r.getReservedBlocks()) {
            if (BlockHolders.isSameTrack(b, mine)) {
                return null;
            }
        }
        return InstanceManager.getDefault(BlockHolders.class).getHolding(b, h -> h.getHolder() != r);
    }

    /**
     * @param r a train record
     * @return why it is refused the Block ahead, or null if it is not
     */
    @CheckForNull
    public String getRefusal(@Nonnull TrainRecord r) {
        return refused.get(r);
    }

    /**
     * @param r a train record
     * @return the Blocks held for it now
     */
    @Nonnull
    public Set<Block> getHeld(@Nonnull TrainRecord r) {
        return new LinkedHashSet<>(held.getOrDefault(r, Set.of()));
    }

    @Override
    @Nonnull
    public List<BlockHolders.Holding> getHoldings(@Nonnull Block track) {
        List<BlockHolders.Holding> list = new ArrayList<>();
        for (Map.Entry<TrainRecord, Set<Block>> e : held.entrySet()) {
            for (Block b : e.getValue()) {
                if (BlockHolders.isSameTrack(track, b)) {
                    list.add(new BlockHolders.Holding(e.getKey(), BlockHolders.Kind.MANUAL_TRAIN,
                            Bundle.getMessage("HeldByManualTrain", e.getKey().getName())));
                    break;
                }
            }
        }
        return list;
    }

    @Override
    public void released(@Nonnull Block track) {
        if (!updating) {
            ThreadingUtil.runOnLayoutEventually(this::update);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ManualTrainHolds.class);

}
