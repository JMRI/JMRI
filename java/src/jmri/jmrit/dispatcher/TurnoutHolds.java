package jmri.jmrit.dispatcher;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.Turnout;
import jmri.jmrit.display.EditorManager;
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
 * The train holds the lock, not the Section: a turnout, such as a crossover,
 * can be needed by two of a train's Sections, and is unlocked when the last of
 * them is released. A train that needs a turnout of its own the other way moves
 * its lock; one that another train or feature has locked the other way can't be
 * set, whether or not turnouts are held here.
 * <p>
 * The turnouts of a turntable's rays and a traverser's slots are not held: they
 * are not points but the commands that move it, and it sets the last one back
 * when it is sent to another.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
class TurnoutHolds {

    /** Holds a train's turnouts; its name is what messages and tables show. */
    private static final class Holder {
        private final String name;

        Holder(ActiveTrain at) {
            name = Bundle.getMessage("TurnoutHeldForTrain", at.getTrainName());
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
        for (LayoutTrackExpectedState<LayoutTurnout> e : expected) {
            LayoutTurnout lt = e.getObject();
            int state = e.getExpectedState();
            if (lt instanceof LayoutSlip) {
                LayoutSlip slip = (LayoutSlip) lt;
                put(turnouts, slip.getTurnout(), slip.getTurnoutState(state));
                put(turnouts, slip.getTurnoutB(), slip.getTurnoutBState(state));
            } else if (!movesTurntableOrTraverser(lt.getTurnout())) {
                put(turnouts, lt.getTurnout(), state);
            }
        }
        ThreadingUtil.runOnLayout(() -> {
            synchronized (this) {
                sections.put(as, turnouts);
                if (enabled) {
                    turnouts.forEach((t, position) -> lock(as.getActiveTrain(), t, position));
                }
            }
        });
    }

    private static boolean movesTurntableOrTraverser(@CheckForNull Turnout t) {
        if (t == null) {
            return false;
        }
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            for (LayoutTurntable turntable : panel.getLayoutTurntables()) {
                for (int i = 0; i < turntable.getNumberRays(); i++) {
                    if (turntable.getRayTurnout(i) == t) {
                        return true;
                    }
                }
            }
            for (LayoutTraverser traverser : panel.getLayoutTraversers()) {
                for (int i = 0; i < traverser.getNumberSlots(); i++) {
                    if (traverser.getSlotTurnout(i) == t) {
                        return true;
                    }
                }
            }
        }
        return false;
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
                if (sections.keySet().stream().noneMatch(s -> s.getActiveTrain() == at)) {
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
        if (!t.lock(h, position, true)) { // put back if changed from outside JMRI: it's held for a train
            // locked by something else since it was set
            log.warn("{}: turnout {} is not held for it: {} has it locked the other way", at.getTrainName(),
                    t.getDisplayName(), t.getLockHolders());
        }
    }

    private void unlock(ActiveTrain at, Turnout t) {
        Holder h = holders.get(at);
        if (h != null) {
            t.unlock(h);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TurnoutHolds.class);

}
