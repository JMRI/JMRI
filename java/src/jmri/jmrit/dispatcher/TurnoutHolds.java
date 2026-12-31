package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Turnout;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutSlip;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTraverser;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.util.ThreadingUtil;

/**
 * Locks the turnouts of each train's allocated Sections in the positions the
 * train needs, so that nothing else in JMRI can change them under it, and puts
 * one back if it is changed from outside JMRI, such as from a cab, a push
 * button or by hand.
 * <p>
 * Only a train that Dispatcher drives holds its turnouts. While a person drives
 * it, from the start or for some work on the way, they are that person's to
 * change.
 * <p>
 * The train holds the lock, not the Section: a turnout, such as a crossover,
 * can be needed by two of a train's Sections, and is unlocked when the last of
 * them is released. A train that needs a turnout of its own the other way moves
 * its lock; one that another train or feature has locked the other way can't be
 * set, whether or not turnouts are held here.
 * <p>
 * A turnout with a second turnout, such as a crossover worked by two
 * addresses, has both held, the second in the position that goes with the
 * first.
 * <p>
 * A turntable or traverser is held at the ray or lane the train needs, from
 * when its Section is allocated until the train has left the Section that holds
 * the turntable's or traverser's own Block: the ray's turnout is held thrown
 * and the other rays' turnouts closed. The train moves its own hold to the ray
 * it leaves by. Sent to another ray from outside JMRI, it is sent back to the
 * held ray.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
class TurnoutHolds {

    /** Holds a train's turnouts; its name is what messages and tables show. */
    private static final class Holder {
        private final String name;
        // the turnouts the train needs, and their positions: locked unless it is driven by hand
        private final Map<Turnout, Integer> needed = new LinkedHashMap<>();
        private boolean drivenByHand;

        Holder(ActiveTrain at) {
            name = Bundle.getMessage("TurnoutHeldForTrain", at.getTrainName());
            drivenByHand = isDrivenByHand(at);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private boolean enabled = true;
    private final Map<ActiveTrain, Holder> holders = new HashMap<>();
    // every allocated Section's turnouts and positions, kept while turned off too, so turning it on holds them
    private final Map<AllocatedSection, Map<Turnout, Integer>> sections = new LinkedHashMap<>();

    /** A turntable or traverser: the turnouts that send it to each ray or lane, and its Block. */
    private static final class Mover {
        private final Object track;
        private final String name;
        private final List<Turnout> turnouts;
        @CheckForNull
        private final Block block;

        Mover(Object track, String name, List<Turnout> turnouts, @CheckForNull LayoutBlock lb) {
            this.track = track;
            this.name = name;
            this.turnouts = turnouts;
            this.block = lb == null ? null : lb.getBlock();
        }
    }

    /** A train's hold on a turntable or traverser. */
    private static final class MoverHold {
        private final Mover mover;
        private Turnout ray;
        // the Section whose release lets go of it: the one holding the turntable's or traverser's Block
        private final AllocatedSection until;

        MoverHold(Mover mover, Turnout ray, AllocatedSection until) {
            this.mover = mover;
            this.ray = ray;
            this.until = until;
        }
    }

    // each train's holds on turntables and traversers, by turntable or traverser
    private final Map<ActiveTrain, Map<Object, MoverHold>> moverHolds = new HashMap<>();
    // the turnouts of held turntables and traversers, watched for one sent from outside JMRI
    private final Set<Turnout> watched = new HashSet<>();
    private final PropertyChangeListener rayListener = this::rayChanged;

    synchronized boolean isEnabled() {
        return enabled;
    }

    /**
     * Turn holding on or off, for the Sections allocated now as well.
     *
     * @param on true to hold turnouts
     */
    void setEnabled(boolean on) {
        ThreadingUtil.runOnLayout(() -> {
            synchronized (this) {
                if (on == enabled) {
                    return;
                }
                enabled = on;
                sections.forEach((as, turnouts) -> turnouts.forEach((t, position) -> {
                    if (on) {
                        lock(as.getActiveTrain(), t, position);
                    } else {
                        unlock(as.getActiveTrain(), t);
                    }
                }));
                moverHolds.forEach((at, held) -> held.values().forEach(mh -> {
                    if (on) {
                        lockMover(at, mh);
                    } else {
                        unlockMover(at, mh);
                    }
                }));
                unwatchUnheld();
            }
        });
    }

    /**
     * Can a turnout be set for a train, as far as locks go?
     *
     * @param t        the turnout
     * @param position the position the train needs
     * @param at       the train
     * @return false if anything but this train has it locked the other way
     */
    synchronized boolean canSet(@Nonnull Turnout t, int position, @Nonnull ActiveTrain at) {
        return !isLockedOtherWay(t, position) || isOnlyHolder(t, at);
    }

    /**
     * Before a turnout is set for a train: if the train itself has it locked
     * the other way, move the lock, or the command would be refused.
     *
     * @param t        the turnout, which {@link #canSet} allows
     * @param position the position to set
     * @param at       the train
     */
    void aboutToSet(@Nonnull Turnout t, int position, @Nonnull ActiveTrain at) {
        Mover m = position == Turnout.THROWN ? moverOf(t) : null;
        if (m != null) {
            ThreadingUtil.runOnLayout(() -> {
                synchronized (this) {
                    MoverHold mh = moverHolds.getOrDefault(at, Map.of()).get(m.track);
                    if (mh != null && mh.ray != t && canSet(t, position, at)) {
                        // the train sends the turntable or traverser on: its hold goes with it
                        mh.ray = t;
                        if (enabled) {
                            lockMover(at, mh);
                        }
                    }
                }
            });
        }
        if (canSet(t, position, at) && isLockedOtherWay(t, position)) {
            ThreadingUtil.runOnLayout(() -> lock(at, t, position));
        }
    }

    /**
     * Hold the turnouts of a Section just allocated.
     *
     * @param as       the Section
     * @param expected its turnouts and their states; null if not known
     */
    void hold(@Nonnull AllocatedSection as, @CheckForNull List<LayoutTrackExpectedState<LayoutTurnout>> expected) {
        if (expected == null || expected.isEmpty()) {
            return;
        }
        Map<Turnout, Integer> turnouts = new LinkedHashMap<>();
        Map<Mover, Turnout> movers = new LinkedHashMap<>();
        for (LayoutTrackExpectedState<LayoutTurnout> e : expected) {
            LayoutTurnout lt = e.getObject();
            int state = e.getExpectedState();
            if (lt instanceof LayoutSlip) {
                LayoutSlip slip = (LayoutSlip) lt;
                put(turnouts, slip.getTurnout(), slip.getTurnoutState(state));
                put(turnouts, slip.getTurnoutB(), slip.getTurnoutBState(state));
                continue;
            }
            Mover m = moverOf(lt.getTurnout());
            if (m != null) {
                if (state == Turnout.THROWN) {
                    movers.put(m, lt.getTurnout());
                }
                continue;
            }
            put(turnouts, lt.getTurnout(), state);
            // a second turnout, such as the far end of a crossover worked by two addresses
            put(turnouts, lt.getSecondTurnout(), lt.isSecondTurnoutInverted() ? Turnout.invertTurnoutState(state) : state);
        }
        ActiveTrain at = as.getActiveTrain();
        ThreadingUtil.runOnLayout(() -> {
            synchronized (this) {
                sections.put(as, turnouts);
                if (enabled) {
                    turnouts.forEach((t, position) -> lock(at, t, position));
                }
                movers.forEach((m, ray) -> {
                    Map<Object, MoverHold> held = moverHolds.computeIfAbsent(at, k -> new LinkedHashMap<>());
                    MoverHold mh = held.get(m.track);
                    if (mh == null) {
                        mh = new MoverHold(m, ray, sectionHolding(m, as));
                        held.put(m.track, mh);
                    } else {
                        mh.ray = ray;
                    }
                    if (enabled) {
                        lockMover(at, mh);
                    }
                });
            }
        });
    }

    /**
     * The train's allocated Section that holds a turntable's or traverser's
     * Block, as far as the Sections held here show: the one whose release
     * lets go of it.
     */
    private AllocatedSection sectionHolding(Mover m, AllocatedSection as) {
        if (m.block != null && contains(as, m.block)) {
            return as;
        }
        for (AllocatedSection s : sections.keySet()) {
            if (s.getActiveTrain() == as.getActiveTrain() && m.block != null && contains(s, m.block)) {
                return s;
            }
        }
        return as;
    }

    private static boolean contains(AllocatedSection as, Block b) {
        Section s = as.getSection();
        return s != null && s.getBlockList().contains(b);
    }

    /**
     * The turntable or traverser a turnout sends to one of its rays or lanes.
     *
     * @param t the turnout
     * @return the turntable or traverser, or null if the turnout is not one
     *         of its
     */
    @CheckForNull
    private static Mover moverOf(@CheckForNull Turnout t) {
        if (t == null) {
            return null;
        }
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            for (LayoutTurntable turntable : panel.getLayoutTurntables()) {
                Set<Turnout> rays = new LinkedHashSet<>();
                for (int i = 0; i < turntable.getNumberRays(); i++) {
                    if (turntable.getRayTurnout(i) != null) {
                        rays.add(turntable.getRayTurnout(i));
                    }
                }
                if (rays.contains(t)) {
                    return new Mover(turntable, turntable.getName(), new ArrayList<>(rays), turntable.getLayoutBlock());
                }
            }
            for (LayoutTraverser traverser : panel.getLayoutTraversers()) {
                Set<Turnout> lanes = new LinkedHashSet<>();
                for (int i = 0; i < traverser.getNumberSlots(); i++) {
                    if (traverser.getSlotTurnout(i) != null) {
                        lanes.add(traverser.getSlotTurnout(i));
                    }
                }
                if (lanes.contains(t)) {
                    return new Mover(traverser, traverser.getName(), new ArrayList<>(lanes), traverser.getLayoutBlock());
                }
            }
        }
        return null;
    }

    // hold a turntable or traverser at the ray or lane the train needs
    private void lockMover(ActiveTrain at, MoverHold mh) {
        // the needed ray first, so the others are never all closed with none held thrown
        lock(at, mh.ray, Turnout.THROWN);
        for (Turnout t : mh.mover.turnouts) {
            if (t != mh.ray) {
                lock(at, t, Turnout.CLOSED);
            }
            if (watched.add(t)) {
                t.addPropertyChangeListener(Turnout.PROPERTY_COMMANDED_STATE, rayListener);
            }
        }
    }

    private void unlockMover(ActiveTrain at, MoverHold mh) {
        for (Turnout t : mh.mover.turnouts) {
            unlock(at, t);
        }
    }

    // stop watching the turnouts of turntables and traversers no longer held
    private void unwatchUnheld() {
        Set<Turnout> held = new HashSet<>();
        if (enabled) {
            moverHolds.values().forEach(m -> m.values().forEach(mh -> held.addAll(mh.mover.turnouts)));
        }
        for (Turnout t : new ArrayList<>(watched)) {
            if (!held.contains(t)) {
                watched.remove(t);
                t.removePropertyChangeListener(Turnout.PROPERTY_COMMANDED_STATE, rayListener);
            }
        }
    }

    /**
     * Another ray or lane of a held turntable or traverser has been
     * commanded: refused inside JMRI, as its turnout is held closed, so from
     * outside. Its own turnout is put back closed; send the turntable or
     * traverser back to the ray or lane it is held at.
     */
    private void rayChanged(PropertyChangeEvent e) {
        if (!Integer.valueOf(Turnout.THROWN).equals(e.getNewValue())) {
            return;
        }
        Turnout t = (Turnout) e.getSource();
        Map<Turnout, MoverHold> back = new LinkedHashMap<>();
        Map<Turnout, String> trains = new LinkedHashMap<>();
        synchronized (this) {
            if (!enabled) {
                return;
            }
            moverHolds.forEach((at, held) -> held.values().forEach(mh -> {
                Holder h = holders.get(at);
                boolean letGo = h != null && h.drivenByHand; // the turntable is its driver's to turn
                if (!letGo && mh.ray != t && mh.mover.turnouts.contains(t)) {
                    back.putIfAbsent(mh.ray, mh);
                    trains.merge(mh.ray, Bundle.getMessage("TurnoutHeldForTrain", at.getTrainName()),
                            (a, b) -> a + ", " + b);
                }
            }));
        }
        back.forEach((ray, mh) -> {
            log.warn("{} sent on by turnout {} from outside JMRI while held at turnout {} by {}: sent back",
                    mh.mover.name, t.getDisplayName(), ray.getDisplayName(), trains.get(ray));
            ThreadingUtil.runOnLayoutEventually(() -> {
                if (ray.getLockedPosition() == Turnout.THROWN) {
                    ray.setCommandedState(Turnout.THROWN);
                }
            });
        });
    }

    private static void put(Map<Turnout, Integer> turnouts, @CheckForNull Turnout t, int position) {
        if (t != null && (position == Turnout.CLOSED || position == Turnout.THROWN)) {
            turnouts.put(t, position);
        }
    }

    /**
     * Let go of a Section's turnouts, except those its train still needs for
     * another of its Sections.
     *
     * @param as the Section, released
     */
    void release(@Nonnull AllocatedSection as) {
        ThreadingUtil.runOnLayout(() -> {
            synchronized (this) {
                Map<Turnout, Integer> turnouts = sections.remove(as);
                ActiveTrain at = as.getActiveTrain();
                if (turnouts != null) {
                    for (Turnout t : turnouts.keySet()) {
                        if (!isNeeded(at, t)) {
                            unlock(at, t);
                        }
                    }
                }
                Map<Object, MoverHold> held = moverHolds.get(at);
                if (held != null) {
                    List<MoverHold> gone = new ArrayList<>();
                    held.values().removeIf(mh -> mh.until == as && gone.add(mh));
                    if (held.isEmpty()) {
                        moverHolds.remove(at);
                    }
                    gone.forEach(mh -> unlockMover(at, mh));
                    unwatchUnheld();
                }
                if (sections.keySet().stream().noneMatch(s -> s.getActiveTrain() == at) && !moverHolds.containsKey(at)) {
                    holders.remove(at);
                }
            }
        });
    }

    /** Let go of every turnout: Dispatcher is closing. */
    void releaseAll() {
        ThreadingUtil.runOnLayout(() -> {
            synchronized (this) {
                sections.forEach((as, turnouts) -> turnouts.keySet().forEach(t -> unlock(as.getActiveTrain(), t)));
                sections.clear();
                moverHolds.forEach((at, held) -> held.values().forEach(mh -> unlockMover(at, mh)));
                moverHolds.clear();
                unwatchUnheld();
                holders.clear();
            }
        });
    }

    private boolean isNeeded(ActiveTrain at, Turnout t) {
        return sections.entrySet().stream()
                .anyMatch(e -> e.getKey().getActiveTrain() == at && e.getValue().containsKey(t));
    }

    private static boolean isLockedOtherWay(Turnout t, int position) {
        int locked = t.getLockedPosition();
        return (locked == Turnout.CLOSED || locked == Turnout.THROWN) && locked != position;
    }

    private boolean isOnlyHolder(Turnout t, ActiveTrain at) {
        Holder h = holders.get(at);
        return h != null && t.getLockHolders().equals(Set.of(h));
    }

    private synchronized void lock(ActiveTrain at, Turnout t, int position) {
        Holder h = holders.computeIfAbsent(at, Holder::new);
        h.needed.put(t, position);
        if (!h.drivenByHand) {
            lock(at, h, t, position);
        }
    }

    private static void lock(ActiveTrain at, Holder h, Turnout t, int position) {
        if (!t.lock(h, position, true)) { // put back if changed from outside JMRI: it's held for a train
            // locked by something else since it was set
            log.warn("{}: turnout {} is not held for it: {} has it locked the other way", at.getTrainName(),
                    t.getDisplayName(), t.getLockHolders());
        }
    }

    private void unlock(ActiveTrain at, Turnout t) {
        Holder h = holders.get(at);
        if (h != null) {
            h.needed.remove(t);
            t.unlock(h);
        }
    }

    /**
     * A train's mode or status has changed: if a person has taken it over, let
     * go of its turnouts; if Dispatcher drives it again, hold them.
     *
     * @param at the train
     */
    void driverMayHaveChanged(@Nonnull ActiveTrain at) {
        // not waited for: the train may be changed by a thread that has its lock
        ThreadingUtil.runOnLayoutEventually(() -> {
            synchronized (this) {
                Holder h = holders.get(at);
                if (h == null || h.drivenByHand == isDrivenByHand(at)) {
                    return;
                }
                h.drivenByHand = !h.drivenByHand;
                h.needed.forEach((t, position) -> {
                    if (h.drivenByHand) {
                        t.unlock(h);
                    } else {
                        lock(at, h, t, position);
                    }
                });
            }
        });
    }

    /**
     * Does a person drive a train: one run without Auto Run, one taken over
     * with To Manual, or one whose engineer works with it on the way? An
     * automatic train that has yet to get its throttle is Dispatcher's.
     */
    private static boolean isDrivenByHand(ActiveTrain at) {
        int mode = at.getMode();
        int status = at.getStatus();
        return mode == ActiveTrain.MANUAL || (mode == ActiveTrain.DISPATCHED
                && (!at.getAutoRun() || status == ActiveTrain.WORKING || status == ActiveTrain.READY));
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TurnoutHolds.class);

}
