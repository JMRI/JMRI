package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.Nonnull;

import jmri.Throttle;
import jmri.util.ThreadingUtil;

/**
 * Every speed Dispatcher sets for a train in a {@link DispatcherScenario}, with
 * the last change of a Block's occupancy before it. A scenario can so check what
 * the train is told to do and where, and not when.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class ScenarioSpeeds {

    private final List<String> speeds = Collections.synchronizedList(new ArrayList<>());
    private final List<Float> settings = new CopyOnWriteArrayList<>();
    private final ActiveTrain at;

    /**
     * Load a train into Dispatcher, which starts it, and record from its first
     * speed on.
     *
     * @param s    the scenario
     * @param info its train information
     */
    ScenarioSpeeds(@Nonnull DispatcherScenario s, @Nonnull TrainInfo info) {
        // in one go on the GUI thread: Dispatcher sets its first speed there, later
        at = ThreadingUtil.runOnGUIwithReturn(() -> {
            ActiveTrain loaded = s.run(info);
            loaded.getAutoActiveTrain().getThrottle().addPropertyChangeListener(Throttle.SPEEDSETTING, e -> {
                // called with the throttle locked, so this asks nothing of the train or the simulation
                settings.add((Float) e.getNewValue());
                speeds.add(percent((Float) e.getNewValue()) + " after " + last(s.events()));
            });
            return loaded;
        });
    }

    /**
     * @return the train loaded
     */
    @Nonnull
    ActiveTrain activeTrain() {
        return at;
    }

    private static String last(List<String> events) {
        // without the Blocks each train is really in
        return events.get(events.size() - 1).replaceAll(" \\[.*", "");
    }

    private static String percent(float setting) {
        return Math.round(setting * 100.0f) + "%";
    }

    /**
     * @return each speed set, in order, as "50% after Line3 occupied"
     */
    @Nonnull
    List<String> list() {
        synchronized (speeds) {
            return new ArrayList<>(speeds);
        }
    }

    /**
     * @return each throttle setting, in order, from 0 to 1: a list that grows
     *         as more are set
     */
    @Nonnull
    List<Float> settings() {
        return settings;
    }
}
