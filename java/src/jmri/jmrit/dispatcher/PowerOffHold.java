package jmri.jmrit.dispatcher;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.PowerManager;
import jmri.util.ThreadingUtil;

/**
 * Holds Dispatcher's automatic trains while track power is off, when the
 * Dispatcher option "Hold Automatic Trains While Track Power Is Off" is on.
 * <p>
 * Without it, an automatic train keeps its speed setting while power is off,
 * so it sets off at that speed as soon as power comes back, and Dispatcher's
 * reckoning of how far it has run goes on counting while it stands.
 * <p>
 * When any power manager reports power off (or idle), every automatic train
 * that is running, waiting or working is stopped as the Stop button in the
 * Auto Trains window stops it. One that starts running again while power is
 * still off, such as at the end of a pause, is stopped at once. A set time
 * after every power manager reports power on, each train held is set running
 * again as the Resume button does, unless its Block has emptied or a Block
 * ahead of it is occupied; that one is left stopped, with a warning, for the
 * operator to resume.
 * <p>
 * All the work is done on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class PowerOffHold {

    private final DispatcherFrame dispatcher;
    private final List<PowerManager> managers = new ArrayList<>();
    private final Set<ActiveTrain> held = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    private final Set<ActiveTrain> watched = new LinkedHashSet<>();
    private final PropertyChangeListener powerListener = this::powerChanged;
    private final PropertyChangeListener statusListener = this::statusChanged;
    private boolean enabled = false;
    private boolean powerOff = false;
    private int resumeGeneration = 0;

    public PowerOffHold(@Nonnull DispatcherFrame dispatcher) {
        this.dispatcher = dispatcher;
    }

    /**
     * Start or stop watching track power. Called on the layout thread.
     *
     * @param on true to hold automatic trains while power is off
     */
    public void setEnabled(boolean on) {
        if (on == enabled) {
            return;
        }
        enabled = on;
        if (on) {
            for (PowerManager pm : InstanceManager.getList(PowerManager.class)) {
                managers.add(pm);
                pm.addPropertyChangeListener(PowerManager.POWER, powerListener);
            }
            update();
        } else {
            for (PowerManager pm : managers) {
                pm.removePropertyChangeListener(PowerManager.POWER, powerListener);
            }
            managers.clear();
            powerOff = false;
            resumeGeneration++;
            unwatchAll();
            held.clear();
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return true while trains are being held because power is off
     */
    public boolean isPowerOff() {
        return powerOff;
    }

    /**
     * @return the trains held now
     */
    @Nonnull
    public List<ActiveTrain> getHeldTrains() {
        synchronized (held) {
            return new ArrayList<>(held);
        }
    }

    /**
     * Stop watching track power and forget the trains held.
     */
    public void dispose() {
        setEnabled(false);
    }

    private void powerChanged(PropertyChangeEvent e) {
        ThreadingUtil.runOnLayoutEventually(this::update);
    }

    private boolean anyPowerOff() {
        for (PowerManager pm : managers) {
            int state = pm.getPower();
            if (state == PowerManager.OFF || state == PowerManager.IDLE) {
                return true;
            }
        }
        return false;
    }

    private void update() {
        if (!enabled) {
            return;
        }
        if (anyPowerOff()) {
            resumeGeneration++;
            if (!powerOff) {
                powerOff = true;
                log.info("Track power off: holding automatic trains");
            }
            for (ActiveTrain at : dispatcher.getActiveTrainsList()) {
                hold(at);
                if (watched.add(at)) {
                    at.addPropertyChangeListener(statusListener);
                }
            }
        } else if (powerOff) {
            powerOff = false;
            unwatchAll();
            int generation = ++resumeGeneration;
            int delay = dispatcher.getPowerResumeDelay();
            log.info("Track power on: resuming held automatic trains in {} s", delay);
            ThreadingUtil.runOnLayoutDelayed(() -> resume(generation), delay * 1000);
        }
    }

    private void hold(ActiveTrain at) {
        AutoActiveTrain aat = at.getAutoActiveTrain();
        if (aat != null && aat.holdForPowerOff()) {
            held.add(at);
        }
    }

    private void statusChanged(PropertyChangeEvent e) {
        if (!ActiveTrain.PROPERTY_STATUS.equals(e.getPropertyName()) || !powerOff) {
            return;
        }
        // stop it now, before the code that set it running sets a speed
        hold((ActiveTrain) e.getSource());
    }

    private void unwatchAll() {
        for (ActiveTrain at : watched) {
            at.removePropertyChangeListener(statusListener);
        }
        watched.clear();
    }

    private void resume(int generation) {
        if (!enabled || powerOff || generation != resumeGeneration) {
            return;
        }
        List<ActiveTrain> trains = getHeldTrains();
        held.clear();
        for (ActiveTrain at : trains) {
            AutoActiveTrain aat = at.getAutoActiveTrain();
            if (aat != null && dispatcher.getActiveTrainsList().contains(at)) {
                aat.resumeAfterPowerOff();
            }
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PowerOffHold.class);

}
