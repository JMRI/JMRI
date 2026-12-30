package jmri.jmrit.dispatcher;

import java.util.function.Predicate;

import javax.annotation.Nonnull;
import javax.swing.Timer;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.SignalAppearanceMap;
import jmri.SignalMast;
import jmri.SignalMastLogic;
import jmri.SignalMastLogicManager;
import jmri.Turnout;
import jmri.util.ThreadingUtil;

/**
 * A train ran on past the signal mast it was being stopped for, into the Block
 * beyond. No other mast tells it to go on from there, so it goes on once that
 * one would let it: once it is no longer held, and is no longer at Stop, or is
 * at Stop only because the train itself is in the Block.
 * <p>
 * It is looked at every half second, as the mast doesn't change when only the
 * train still keeps it at Stop.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class RanPastMast {

    private static final int INTERVAL = 500; // ms

    private final SignalMast mast;
    private final Predicate<Block> anotherIn;
    private final Timer timer;
    private volatile boolean over = false;

    /**
     * Watch the mast until {@link #dispose()}.
     *
     * @param mast      the mast it ran past
     * @param anotherIn says of a Block whether anything but the train is in it
     * @param look      run on the layout thread each half second, to see if the
     *                  train may go on
     */
    RanPastMast(@Nonnull SignalMast mast, @Nonnull Predicate<Block> anotherIn, @Nonnull Runnable look) {
        this.mast = mast;
        this.anotherIn = anotherIn;
        timer = new Timer(INTERVAL, e -> {
            if (over) {
                ((Timer) e.getSource()).stop(); // ended by another thread just as it was started
            } else {
                look.run();
            }
        });
        ThreadingUtil.runOnLayoutEventually(this::start);
    }

    private void start() {
        if (!over) {
            timer.start();
        }
    }

    /** Stop watching: the train has gone on, or ended its trip. */
    void dispose() {
        over = true;
        timer.stop();
    }

    /**
     * @return true if the mast would let the train go on, were the train not in
     *         the track beyond it
     */
    boolean mayGoOn() {
        if (mast.getHeld() || !mast.getLit()) {
            return false;
        }
        String aspect = mast.getAspect();
        if (aspect == null) {
            return false;
        }
        // one let go keeps the aspect for held, where its signal system has one, until its logic next works it out
        if (!aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.DANGER))
                && !aspect.equals(mast.getAppearanceMap().getSpecificAppearance(SignalAppearanceMap.HELD))) {
            return true;
        }
        // at Stop with no logic of its own, someone or something else has set it so
        SignalMastLogic logic = InstanceManager.getDefault(SignalMastLogicManager.class).getSignalMastLogic(mast);
        return logic != null && logic.getDestinationList().stream()
                .anyMatch(d -> logic.isEnabled(d) && isReadyFor(logic, d));
    }

    /** Whether all that a mast's logic asks for on the way to another is so, but for the Blocks the train is in. */
    private boolean isReadyFor(SignalMastLogic logic, SignalMast to) {
        if (logic.useLayoutEditor(to) && logic.getAutoBlocks(to).isEmpty() && logic.getAutoTurnouts(to).isEmpty()) {
            return false; // the Layout Editor found no way to it, so the logic never clears for it
        }
        // what the user has set for one counts before what the Layout Editor has found
        return logic.getBlocks(to).stream().allMatch(b -> isAs(b, logic.getBlockState(b, to)))
                && logic.getAutoBlocks(to).stream().filter(b -> !logic.isBlockIncluded(b, to))
                        .allMatch(b -> isAs(b, logic.getAutoBlockState(b, to)))
                && logic.getTurnouts(to).stream().allMatch(t -> isAs(t, logic.getTurnoutState(t, to)))
                && logic.getAutoTurnouts(to).stream().filter(t -> !logic.isTurnoutIncluded(t, to))
                        .allMatch(t -> isAs(t, logic.getAutoTurnoutState(t, to)))
                && logic.getSensors(to).stream().allMatch(s -> isAs(s, logic.getSensorState(s, to)))
                && logic.getSignalMasts(to).stream().allMatch(m -> isAs(m, logic.getSignalMastState(m, to)))
                && logic.getAutoMasts(to).stream().filter(m -> !logic.isSignalMastIncluded(m, to))
                        .allMatch(m -> isAs(m, logic.getAutoSignalMastState(m, to)));
    }

    private boolean isAs(Block b, int wanted) {
        int state = b.getState();
        if (wanted == Block.UNOCCUPIED) {
            return (state == Block.UNOCCUPIED || state == Block.UNDETECTED || state == Block.OCCUPIED)
                    && !anotherIn.test(b);
        }
        return wanted != Block.OCCUPIED || state == wanted;
    }

    private static boolean isAs(Turnout t, int wanted) {
        return (wanted != Turnout.CLOSED && wanted != Turnout.THROWN) || t.getKnownState() == wanted;
    }

    private static boolean isAs(Sensor s, int wanted) {
        return (wanted != Sensor.ACTIVE && wanted != Sensor.INACTIVE) || s.getKnownState() == wanted;
    }

    private static boolean isAs(SignalMast m, String wanted) {
        return wanted == null || wanted.isEmpty() || wanted.equals(m.getAspect());
    }
}
