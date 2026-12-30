package jmri.jmrit.simulation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.annotation.CheckForNull;

import jmri.Block;
import jmri.DccLocoAddress;

/**
 * A placed train as the mover keeps it: where it is along the Blocks it
 * occupies, its decoders, and which of its detected stretches are in which
 * Block.
 * <p>
 * Positions are measured along the train's own way, increasing towards its
 * front. The way is a list of spans, one for each Block, from the rear of the
 * train to the front; spans are added ahead of the train (or behind, when it
 * runs rear first) as it is about to reach them, and dropped when it has left
 * them.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class TrainState {

    /** One Block along the train's way. */
    static final class Span {

        /** The way through the Block, followed front first. */
        Passage passage;
        final double start;
        double end;

        Span(Passage passage, double start, double end) {
            this.passage = passage;
            this.start = start;
            this.end = end;
        }

        Block block() {
            return passage.entry.getBlock();
        }

        double length() {
            return end - start;
        }

        /**
         * The way through the Block changed ahead of the train's front: it
         * follows the new way.
         *
         * @param p the new way
         */
        void replan(Passage p) {
            passage = p;
            end = start + p.length;
        }
    }

    /** A detected stretch of the train being in a span. */
    static final class Membership {

        final int marker;
        final Span span;

        Membership(int marker, Span span) {
            this.marker = marker;
            this.span = span;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Membership && ((Membership) o).marker == marker && ((Membership) o).span == span;
        }

        @Override
        public int hashCode() {
            return Objects.hash(marker, System.identityHashCode(span));
        }
    }

    final VirtualTrain train;
    final double length;
    /** The detected stretches: {offset from front, length}. */
    final List<double[]> markers;
    final List<Span> spans = new ArrayList<>();
    final Set<Membership> in = new HashSet<>();
    final DecoderModel[] decoders;
    final SimulatedSpeedSource.Command[] latched;
    /**
     * Each loco as its decoder now is: as placed, with any CVs written on the
     * main since. Changed only under the layout's lock.
     */
    final SimulatedLoco[] locos;
    /**
     * For each loco, the consist the consist managers last put it in, or
     * null: what {@link #consistsRead} applied, so it can be taken off again.
     * Changed only under the layout's lock.
     */
    final ConsistFollower.Member[] fromConsists;
    final long placedNanos;
    /** The front position. */
    double position;
    /**
     * Stopped by a collision. It may move again away from the train it hit:
     * driven, it is no longer crashed, and moving back into that train stops
     * it again at once.
     */
    boolean crashed;
    /** The train it last collided with, or null once they have moved apart. */
    TrainState hit;
    /** Its front position when it collided. */
    double hitAt;
    /** No loco: stock left by a breakaway or uncoupled, which coasts to a stand. */
    final boolean unpowered;
    /** Where its first loco begins, mm from its front: more than 0 once it has coupled to the rear of stock. */
    final double locosFrom;
    /** Stalled by a fault: does not move whatever its locos are told. */
    boolean stalled;
    /** Derailed: the points were moved under it. */
    boolean derailed;
    /** The stall points this train has stalled at, each on one way through a Block. */
    final Set<Object> stallsPassed = new HashSet<>();
    /** Why a stalled or derailed train doesn't move. */
    @CheckForNull
    Message faultReason;
    @CheckForNull
    Message held;
    double speed;
    /** The speed its locos drive it at, mm/s, as of the last step, even if it can't move; 0 for stock. */
    double drivenSpeed;

    // limits worked out for the current step
    double frontLimit;
    double rearLimit;
    @CheckForNull
    Message frontReason;
    @CheckForNull
    Message rearReason;

    TrainState(VirtualTrain train, long placedNanos) {
        this.train = train;
        this.length = train.getTrueLengthMm();
        this.markers = train.getDetection().resolve(length, train.getLocos().get(0).getLengthMm());
        this.placedNanos = placedNanos;
        this.unpowered = false;
        this.locosFrom = 0.0;
        int n = train.getLocos().size();
        decoders = new DecoderModel[n];
        latched = new SimulatedSpeedSource.Command[n];
        locos = train.getLocos().toArray(new SimulatedLoco[n]);
        fromConsists = new ConsistFollower.Member[n];
        for (int i = 0; i < n; i++) {
            decoders[i] = DecoderModel.of(locos[i], train.isAdjustmentAppliedOutsideConsist());
        }
    }

    /**
     * One part of a train that has come in two: one part keeps the locos and
     * their decoders; the other is unpowered stock.
     *
     * @param whole the train before
     * @param part  the part's train: the same train for the part with the
     *              locos, new stock for the other
     * @param from  where the part starts, mm from the whole train's front
     * @param to    where it ends, mm from the whole train's front
     */
    TrainState(TrainState whole, VirtualTrain part, double from, double to) {
        this.train = part;
        this.length = to - from;
        this.placedNanos = whole.placedNanos;
        this.markers = new ArrayList<>();
        for (double[] m : whole.markers) {
            double a = Math.max(m[0], from);
            double b = Math.min(m[0] + m[1], to);
            if (b > a) {
                markers.add(new double[]{a - from, b - a});
            }
        }
        this.unpowered = part.isStock();
        this.locosFrom = unpowered ? 0.0 : whole.locosFrom - from;
        this.decoders = unpowered ? new DecoderModel[0] : whole.decoders;
        this.latched = unpowered ? new SimulatedSpeedSource.Command[0] : whole.latched;
        this.locos = unpowered ? new SimulatedLoco[0] : whole.locos;
        this.fromConsists = unpowered ? new ConsistFollower.Member[0] : whole.fromConsists;
        this.position = whole.position - from;
        this.speed = whole.speed;
        this.spans.addAll(whole.spans);
    }

    /**
     * Two trains coupled together, one of them stock: the locos and their
     * decoders are the other's.
     *
     * @param ahead  the one ahead, seen along the way both follow
     * @param behind the one behind, touching it
     * @param offset what to add to a position along the one behind's way for
     *               the same place along the one ahead's
     */
    TrainState(TrainState ahead, TrainState behind, double offset) {
        TrainState powered = ahead.unpowered ? behind : ahead;
        this.train = powered.train;
        this.length = ahead.length + behind.length;
        this.placedNanos = powered.placedNanos;
        this.markers = new ArrayList<>(ahead.markers);
        for (double[] m : behind.markers) {
            markers.add(new double[]{ahead.length + m[0], m[1]});
        }
        this.unpowered = powered.unpowered;
        this.locosFrom = powered == ahead ? ahead.locosFrom : ahead.length + behind.locosFrom;
        this.decoders = powered.decoders;
        this.latched = powered.latched;
        this.locos = powered.locos;
        this.fromConsists = powered.fromConsists;
        this.position = ahead.position;
        this.speed = 0.0;
        double from = ahead.rear().start;
        for (Span s : behind.spans) {
            if (s.end + offset <= from + SAME_PLACE_MM) {
                spans.add(new Span(s.passage, s.start + offset, s.end + offset));
            }
        }
        this.spans.addAll(ahead.spans);
    }

    /** Positions no further apart than this are the same, but for rounding, mm. */
    private static final double SAME_PLACE_MM = 0.001;

    /**
     * How another train's way lies on this one's, where both go through a
     * Block the same way.
     *
     * @param other the other train
     * @param block a Block both are in, or next to
     * @return what to add to a position along the other's way for the same
     *         place along this one's; or null if they don't go through it the
     *         same way, as when they face each other
     */
    @CheckForNull
    Double offsetOf(TrainState other, Block block) {
        for (Span s : spans) {
            for (Span o : other.spans) {
                if (s.block() == block && o.block() == block && s.passage.route.sameAs(o.passage.route)) {
                    return s.start - o.start;
                }
            }
        }
        return null;
    }

    Span front() {
        return spans.get(spans.size() - 1);
    }

    Span rear() {
        return spans.get(0);
    }

    double rearPosition() {
        return position - length;
    }

    /**
     * The decoder's signed target setting for a command.
     */
    private static double target(SimulatedLoco loco, @CheckForNull SimulatedSpeedSource.Command c) {
        if (c == null) {
            return 0.0;
        }
        boolean forward = c.isForward();
        if (loco.isReversedInConsist()) {
            forward = !forward; // S-9.2.1: bit 7 of CV19 reverses the loco within the consist; a command station consist the same
        }
        return forward ? c.getSetting() : -c.getSetting();
    }

    /**
     * Work out the train's velocity over a step, moving each decoder on.
     *
     * @param layout     where to find commands
     * @param stepStart  when the step starts, nanoseconds
     * @param dt         step length, seconds
     * @param locoSpeeds set to each loco's speed at the end of the step
     * @return the train's velocity, positive front first
     */
    Velocity velocity(SimulatedLayout layout, long stepStart, double dt, double[] locoSpeeds) {
        if (layout.getFaults().powerOff && !unpowered) {
            for (int i = 0; i < decoders.length; i++) {
                decoders[i].stopNow(); // it starts from rest when power is back, at the speed last commanded
                latched[i] = layout.commandFor(locos[i].getRespondingAddress());
            }
            drivenSpeed = 0.0;
            return Velocity.still(0.0, dt);
        }
        List<Velocity> each = new ArrayList<>();
        for (int i = 0; i < decoders.length; i++) {
            SimulatedLoco loco = locos[i];
            DccLocoAddress address = loco.getRespondingAddress();
            SimulatedSpeedSource.Command c = layout.commandFor(address);
            List<DecoderModel.Ramp> ramps = new ArrayList<>();
            DecoderModel d = decoders[i];
            if (c != null && !c.equals(latched[i])) {
                long effective = Math.max(c.getTimeNanos(), placedNanos);
                double tau = Math.max(0.0, (effective - stepStart) / 1e9);
                if (tau < dt) {
                    d.advance(target(loco, latched[i]), 0.0, tau, ramps);
                    latched[i] = c;
                    if (c.isEmergencyStop()) {
                        d.stopNow();
                    }
                    d.advance(target(loco, c), tau, dt, ramps);
                } else {
                    d.advance(target(loco, latched[i]), 0.0, dt, ramps); // not received yet
                }
            } else {
                d.advance(target(loco, latched[i]), 0.0, dt, ramps);
            }
            Velocity v = Velocity.ofLoco(ramps, loco.forwardTable(), loco.reverseTable(),
                    loco.isFacingRear() ? -1.0 : 1.0);
            each.add(v);
            locoSpeeds[i] = v.after(dt);
        }
        if (unpowered) {
            drivenSpeed = 0.0;
            return (crashed || stalled || derailed) ? Velocity.still(0.0, dt) : coasting(dt);
        }
        Velocity v = Velocity.slowest(each, 0.0, dt);
        drivenSpeed = v.after(dt);
        if (stalled || derailed || (crashed && drivenSpeed == 0.0)) {
            return Velocity.still(0.0, dt);
        }
        // driven after a collision: it may move away; moving into the train it hit stops it again
        crashed = false;
        double factor = 1.0 + train.getSpeedFactorPercent() / 100.0;
        return factor == 1.0 ? v : v.times(factor);
    }

    /**
     * Is the train sure to stay still until a command changes?
     *
     * @param layout the layout, which holds the latest command for each
     *               decoder address
     * @return true if every decoder is stopped and commanded to stay stopped,
     *         so the train can't move until a command changes
     */
    /** How fast unpowered stock slows, mm/s each second. */
    static final double COAST_DECELERATION = 200.0;

    /**
     * Unpowered stock coasting: slowing at {@link #COAST_DECELERATION} from
     * its speed until it stands.
     */
    private Velocity coasting(double dt) {
        if (speed == 0.0 || crashed) {
            return Velocity.still(0.0, dt);
        }
        double stopAt = Math.abs(speed) / COAST_DECELERATION;
        List<Velocity.Part> parts = new ArrayList<>();
        if (stopAt >= dt) {
            double end = speed - Math.signum(speed) * COAST_DECELERATION * dt;
            parts.add(new Velocity.Part(0.0, dt, speed, end));
        } else {
            parts.add(new Velocity.Part(0.0, stopAt, speed, 0.0));
            parts.add(new Velocity.Part(stopAt, dt, 0.0, 0.0));
        }
        return new Velocity(parts);
    }

    /**
     * A CV written on the main to an address: each loco whose own address it
     * is takes the new value, as its decoder would. A new CV3, CV4, CV23 or
     * CV24 changes its momentum from now on, from the setting it has reached;
     * a new CV19 changes the address it obeys, and its direction in the
     * consist.
     *
     * @param address the address written to
     * @param cv      the CV number
     * @param value   the value
     * @return true if a loco took it
     */
    boolean cvWritten(DccLocoAddress address, int cv, int value) {
        boolean taken = false;
        for (int i = 0; i < locos.length; i++) {
            if (locos[i].getAddress().equals(address)) {
                SimulatedLoco now = locos[i].withCv(cv, value);
                if (now != locos[i]) {
                    locos[i] = now;
                    decoders[i] = DecoderModel.of(now, train.isAdjustmentAppliedOutsideConsist())
                            .from(decoders[i]);
                    taken = true;
                }
            }
        }
        return taken;
    }

    /**
     * The consists as the consist managers now have them: each loco in one
     * takes it, as its decoder would (an advanced consist's CV19), or as its
     * command station sends to it; a loco taken out is put back.
     *
     * @param members each loco in a consist, by its own address
     * @return true if a loco changed
     */
    boolean consistsRead(Map<DccLocoAddress, ConsistFollower.Member> members) {
        boolean changed = false;
        for (int i = 0; i < locos.length; i++) {
            ConsistFollower.Member now = members.get(locos[i].getAddress());
            ConsistFollower.Member was = fromConsists[i];
            if (Objects.equals(now, was)) {
                continue;
            }
            SimulatedLoco loco = locos[i];
            if (was != null) {
                if (!was.advanced) {
                    loco = loco.withCommandStationConsist(null, false);
                } else if (now == null || !now.advanced) {
                    loco = loco.withCv(19, 0); // as the consist's removal writes it
                }
            }
            if (now != null) {
                loco = now.advanced ? loco.withCv(19, now.cv19()) : loco.withCommandStationConsist(now.consist, now.reversed);
            }
            fromConsists[i] = now;
            locos[i] = loco;
            decoders[i] = DecoderModel.of(loco, train.isAdjustmentAppliedOutsideConsist()).from(decoders[i]);
            changed = true;
        }
        return changed;
    }

    boolean idle(SimulatedLayout layout) {
        if (unpowered) {
            return speed == 0.0;
        }
        for (int i = 0; i < decoders.length; i++) {
            SimulatedSpeedSource.Command c = layout.commandFor(locos[i].getRespondingAddress());
            // a command not obeyed yet, though it is only to stand still, or the time since would be run at the last one
            if (decoders[i].getSetting() != 0.0 || (c != null && (c.getSetting() > 0 || !c.equals(latched[i])))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Add the next Block ahead of the front span.
     *
     * @param models the track models, used to word the reason when the train
     *               can't go on
     * @return true if added; false with {@link #frontReason} set if the train
     *         can't go on
     */
    boolean extendFront(TrackModels models) {
        Span f = front();
        if (f.start >= position) {
            // planned ahead, not yet entered: it follows the way as set now
            Passage now = f.passage.entry.follow();
            if (now.stop == Passage.Stop.BLOCKED) {
                spans.remove(spans.size() - 1);
                frontReason = now.reason;
                return false;
            }
            if (!now.route.sameAs(f.passage.route)) {
                f.replan(now);
            }
        }
        TrackEntry next = f.passage.next;
        if (next == null) {
            frontReason = f.passage.reason;
            return false;
        }
        Passage p = next.follow();
        if (p.stop == Passage.Stop.BLOCKED) {
            frontReason = p.reason;
            return false;
        }
        spans.add(new Span(p, f.end, f.end + p.length));
        return true;
    }

    /**
     * Add the Block behind the rear span.
     *
     * @param models the track models, used to word the reason when the train
     *               can't go back
     * @return true if added; false with {@link #rearReason} set if the train
     *         can't go back
     */
    boolean extendRear(TrackModels models) {
        Span r = rear();
        TrackEntry back = r.passage.entry.reverse();
        if (back == null) {
            rearReason = models.message("EndOfTrack", models.name(r.block()));
            return false;
        }
        Passage p = back.follow();
        TrackEntry beyond = p.back;
        if (p.stop == Passage.Stop.BLOCKED || beyond == null) {
            rearReason = p.reason;
            return false;
        }
        // the same way, followed front first
        Passage forward = new Passage(beyond, p.length, p.route.reversed(), r.passage.entry.anew(), p.entry,
                Passage.Stop.NONE, null);
        spans.add(0, new Span(forward, r.start - p.length, r.start));
        return true;
    }

    /**
     * Make sure the spans reach a distance beyond each end of the train,
     * setting the limits where they can't.
     *
     * @param models the track models
     * @param reach  how far the train might move this step
     */
    void planAhead(TrackModels models, double reach) {
        frontLimit = Double.POSITIVE_INFINITY;
        rearLimit = Double.NEGATIVE_INFINITY;
        frontReason = null;
        rearReason = null;
        double r = rearPosition();
        // a turnout moved under the train: it derails, and can't move either way until put back
        double heldAt = Double.POSITIVE_INFINITY;
        Message heldBy = null;
        for (int i = 0; i < spans.size(); i++) {
            Span s = spans.get(i);
            if (s.start < position && s.end > r && s.passage.entry instanceof LayoutEntry
                    && ((LayoutEntry) s.passage.entry).isDeck()) {
                // on a turntable or traverser deck: wholly on it, it goes where the deck goes; partly
                // on it, the deck moving derails it
                Passage now = ((LayoutEntry) s.passage.entry).aboard(s.passage).follow();
                boolean wholly = r >= s.start && position <= s.end;
                if (now.route.sameAs(s.passage.route)) {
                    if (wholly) {
                        s.replan(now); // aboard from now on: the same way
                    }
                    continue;
                }
                if (wholly) {
                    while (spans.size() > i + 1) {
                        spans.remove(spans.size() - 1); // planned off the deck as it was
                    }
                    s.replan(now);
                    break;
                }
                derailed = true;
                faultReason = models.message("WayChangedUnderTrain", models.name(s.block()));
                frontLimit = position;
                rearLimit = r;
                frontReason = faultReason;
                rearReason = faultReason;
                return;
            }
            if (s.start < position && s.end > r) {
                Passage now = s.passage.entry.follow();
                if (now.stop == Passage.Stop.BLOCKED || !now.route.sameAs(s.passage.route)) {
                    double changed = (position <= s.end)
                            ? LayoutEntry.changedAt(models, s.passage.route, now.route, s.passage.length) : -1.0;
                    if (changed >= 0.0 && position < s.start + changed) {
                        // ahead of the front, in the Block it is in: not under the train
                        while (spans.size() > i + 1) {
                            spans.remove(spans.size() - 1); // planned on the old way, not entered
                        }
                        if (now.stop == Passage.Stop.BLOCKED) {
                            heldAt = s.start + changed; // it stops short of the points
                            heldBy = now.reason;
                        } else {
                            s.replan(now);
                        }
                        break;
                    }
                    derailed = true;
                    faultReason = models.message("WayChangedUnderTrain", models.name(s.block()));
                    frontLimit = position;
                    rearLimit = r;
                    frontReason = faultReason;
                    rearReason = faultReason;
                    return;
                }
            }
        }
        if (heldBy != null) {
            frontLimit = heldAt;
            frontReason = heldBy;
        } else {
            while (front().end < position + reach) {
                if (!extendFront(models)) {
                    frontLimit = front().end;
                    break;
                }
            }
        }
        while (rear().start > rearPosition() - reach) {
            if (!extendRear(models)) {
                rearLimit = rear().start;
                break;
            }
        }
    }

    /**
     * Drop the spans the train is not in.
     */
    void trim() {
        double r = rearPosition();
        spans.removeIf(s -> s.end <= r || s.start >= position);
    }

    /**
     * @return the Blocks the train is in, front first
     */
    List<Block> blocks() {
        List<Block> result = new ArrayList<>();
        double r = rearPosition();
        for (int i = spans.size() - 1; i >= 0; i--) {
            Span s = spans.get(i);
            if (s.start < position && s.end > r) {
                result.add(s.block());
            }
        }
        if (result.isEmpty()) {
            result.add(spanAt(position).block());
        }
        return result;
    }

    /**
     * @param x a position
     * @return the span containing it, preferring the one it is at the end of
     */
    Span spanAt(double x) {
        for (Span s : spans) {
            if (x > s.start && x <= s.end) {
                return s;
            }
        }
        return spans.get(0);
    }
}
