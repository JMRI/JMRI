package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.implementation.VirtualSignalHead;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.util.ThreadingUtil;

/**
 * Signals for a {@link DispatcherScenario}: one each way at the boundary of
 * two Blocks, as the Layout Editor's tools put them, with no signal logic. The
 * scenario sets what they show.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class ScenarioSignals {

    private final List<SignalHead> heads = new ArrayList<>();
    private final List<SignalMast> masts = new ArrayList<>();

    /**
     * Put Signal Heads at a boundary, and have Dispatcher's trains follow
     * Signal Heads.
     *
     * @param s          the scenario
     * @param first      a Block
     * @param second     the Block next to it, joined to it by an anchor point
     * @param appearance what they show, such as {@link SignalHead#RED}
     * @return the signals
     */
    @Nonnull
    static ScenarioSignals heads(@Nonnull DispatcherScenario s, @Nonnull String first, @Nonnull String second,
            int appearance) {
        ScenarioSignals signals = new ScenarioSignals();
        PositionablePoint p = boundary(s, first, second);
        for (String name : List.of(first + " to " + second, second + " to " + first)) {
            SignalHeadManager manager = InstanceManager.getDefault(SignalHeadManager.class);
            SignalHead head = new VirtualSignalHead("IH" + (manager.getNamedBeanSet().size() + 1), name);
            manager.register(head);
            signals.heads.add(head);
        }
        signals.show(appearance);
        p.setEastBoundSignal(signals.heads.get(0).getDisplayName());
        p.setWestBoundSignal(signals.heads.get(1).getDisplayName());
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALHEAD);
        // there is no Simple Signal Logic to give direction sensors to
        s.dispatcher().setSetSSLDirectionalSensors(false);
        return signals;
    }

    /**
     * Put Signal Masts at a boundary, and have Dispatcher's trains follow
     * Signal Masts.
     *
     * @param s      the scenario
     * @param first  a Block
     * @param second the Block next to it, joined to it by an anchor point
     * @param aspect what they show, such as "Stop"
     * @return the signals
     */
    @Nonnull
    static ScenarioSignals masts(@Nonnull DispatcherScenario s, @Nonnull String first, @Nonnull String second,
            @Nonnull String aspect) {
        return masts(s, first, second, aspect, "basic:one-searchlight");
    }

    /**
     * Put Signal Masts of a type at a boundary, and have Dispatcher's trains
     * follow Signal Masts.
     *
     * @param s      the scenario
     * @param first  a Block
     * @param second the Block next to it, joined to it by an anchor point
     * @param aspect what they show, such as "Stop"
     * @param type   the signal system and mast type, such as "BR-2003:feather"
     * @return the signals
     */
    @Nonnull
    static ScenarioSignals masts(@Nonnull DispatcherScenario s, @Nonnull String first, @Nonnull String second,
            @Nonnull String aspect, @Nonnull String type) {
        ScenarioSignals signals = new ScenarioSignals();
        PositionablePoint p = boundary(s, first, second);
        for (String name : List.of(first + " to " + second, second + " to " + first)) {
            SignalMastManager manager = InstanceManager.getDefault(SignalMastManager.class);
            SignalMast mast = new VirtualSignalMast(
                    "IF$vsm:" + type + "($" + (manager.getNamedBeanSet().size() + 1) + ")", name);
            manager.register(mast);
            signals.masts.add(mast);
        }
        signals.show(aspect);
        p.setEastBoundSignalMast(signals.masts.get(0).getDisplayName());
        p.setWestBoundSignalMast(signals.masts.get(1).getDisplayName());
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        return signals;
    }

    /**
     * Set what the Signal Heads show.
     *
     * @param appearance such as {@link SignalHead#GREEN}
     */
    void show(int appearance) {
        ThreadingUtil.runOnLayout(() -> heads.forEach(h -> h.setAppearance(appearance)));
    }

    /**
     * Set what the Signal Masts show.
     *
     * @param aspect such as "Clear"
     */
    void show(@Nonnull String aspect) {
        ThreadingUtil.runOnLayout(() -> masts.forEach(m -> m.setAspect(aspect)));
    }

    @Nonnull
    private static PositionablePoint boundary(DispatcherScenario s, String first, String second) {
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (p.getConnect1() != null && p.getConnect2() != null
                    && List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName())
                            .containsAll(List.of(first, second))) {
                return p;
            }
        }
        throw new IllegalArgumentException("no anchor point between " + first + " and " + second);
    }
}
