package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Sensor;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.SignalMast;
import jmri.SignalMastManager;
import jmri.TransitSection;
import jmri.TransitSectionAction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This class sets up and executes TransitSectionAction's specified for Sections
 * traversed by one automatically running train. It is an extension to
 * AutoActiveTrain that handles special actions while its train is running
 * automatically.
 * <p>
 * This class is linked via its parent AutoActiveTrain object.
 * <p>
 * When an AutoActiveTrain enters a Section, it passes the TransitSection of the
 * entered Section to this class.
 * <p>
 * Similarly when an AutoActiveTrain leaves a Section, it passes the
 * TransitSection of the just vacated Section to this class.
 * <p>
 *
 * This file is part of JMRI.
 * <p>
 * JMRI is open source software; you can redistribute it and/or modify it under
 * the terms of version 2 of the GNU General Public License as published by the
 * Free Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Dave Duchamp Copyright (C) 2010-2011
 */
public class AutoTrainAction {

    /**
     * Create an AutoTrainAction.
     *
     * @param aat the associated train
     */
    public AutoTrainAction(AutoActiveTrain aat) {
        _autoActiveTrain = aat;
        _activeTrain = aat.getActiveTrain();
        if (_activeTrain != null && _activeTrain.getTransit() != null) {
            // say now, not at the end of the trip, that a Load Train action can't load its train
            for (String warning : LoadTrainActionCheck.check(_activeTrain.getTransit())) {
                log.warn("Train {}: {}", _activeTrain.getTrainName(), warning);
            }
        }
    }

    // operational instance variables
    private AutoActiveTrain _autoActiveTrain = null;
    private ActiveTrain _activeTrain = null;
    private ArrayList<TransitSection> _activeTransitSectionList = new ArrayList<TransitSection>();
    private ArrayList<TransitSectionAction> _activeActionList = new ArrayList<TransitSectionAction>();
    // actions for when the train stops or starts that are waiting for it to, in the order they were set up
    private final List<TransitSectionAction> _waitingForTrain = new ArrayList<>();
    // those of them for when it starts, once the train has stopped, or if it was standing as they were set up
    private final Set<TransitSectionAction> _stopSeen = new HashSet<>();
    // the thread watching the train for them, null if none are waiting
    private Thread _trainWatch = null;
    // actions counting down their delay, in the order they began to, with when each is due, by System.nanoTime()
    private final Map<TransitSectionAction, Long> _delaying = new LinkedHashMap<>();
    // Load Train Info actions still counting down their delay when the train ended its trip
    private final Set<TransitSectionAction> _loadsAfterTripEnd = new HashSet<>();

    // this method is called by AutoActiveTrain when target speed goes from 0 to
    // a greater value.and the train is currently stopped
    protected synchronized boolean isDelayedStart(float distance, float speed) {
        // Walk a copy: an action with no delay runs at once and removes itself
        // from _activeActionList (completedAction), on this same thread.
        for (TransitSectionAction t: new ArrayList<>(_activeActionList)) {
            if (t.getWhenCode() == TransitSectionAction.PRESTARTDELAY
                    && t.getTargetTransitSection().getSection() == _autoActiveTrain.getCurrentAllocatedSection().getSection()) {
                log.debug("Start Internal resume task delay[{}] resume target speed[{}] Existing Thread[{}], Section:[{}]",
                        t.getDataWhen(), speed,t.getWaitingThread(), t.getTargetTransitSection().getSectionName());
                if (t.getWaitingThread() == null) {
                    log.trace("Adding actions");
                    t.setDataWhat1Float(speed);
                    t.setDataWhat2Float(distance);
                    checkDelay(t);
                    // now
                    for (TransitSectionAction tA : new ArrayList<>(_activeActionList)) {
                        if (tA.getWhenCode() == TransitSectionAction.PRESTARTACTION
                                && _activeActionList.contains(tA)) {
                            checkDelay(tA);
                        }
                    }
                } else {
                    log.debug("Prestart Process already running, starts at speed[{}]", speed);
                    t.setDataWhat1Float(speed);
                    t.setDataWhat2Float(distance);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Change the speed the train is to start at, if its start delay is
     * counting down.
     *
     * @param distance the distance to reach the speed in, or below 0 for none
     * @param speed    the speed
     * @return true if its start delay is counting down, and takes the speed
     */
    protected synchronized boolean changeDelayedStart(float distance, float speed) {
        for (TransitSectionAction t : _activeActionList) {
            if (t.getWhenCode() == TransitSectionAction.PRESTARTDELAY && _delaying.containsKey(t)) {
                t.setDataWhat1Float(speed);
                t.setDataWhat2Float(distance);
                return true;
            }
        }
        return false;
    }

    // this method is called when an AutoActiveTrain enters a Section
    protected synchronized void addTransitSection(TransitSection ts) {
        _activeTransitSectionList.add(ts);
        log.debug("Adding TransitSection[{}]",ts.getSectionName());
        ArrayList<TransitSectionAction> tsaList = ts.getTransitSectionActionList();
        // set up / execute Transit Section Actions if there are any
        if (tsaList.size() > 0) {
            for (int i = 0; i < tsaList.size(); i++) {
                TransitSectionAction tsa = tsaList.get(i);
                // add to list if not already there
                boolean found = false;
                for (int j = 0; j < _activeActionList.size(); j++) {
                    if (_activeActionList.get(j) == tsa) {
                        found = true;
                    }
                }
                if (!found) {
                    _activeActionList.add(tsa);
                    tsa.initialize();
                }
                tsa.setTargetTransitSection(ts); // indicate which section this action is for.
                switch (tsa.getWhenCode()) {
                    case TransitSectionAction.PRESTARTDELAY:
                    case TransitSectionAction.PRESTARTACTION:
                        // Do nothing, the PRESTARTACTIONS are only given to checkDay
                        // When and if the prestartdelay begins.
                        break;
                    case TransitSectionAction.ENTRY:
                        // on entry to Section - if here Section was entered
                        if (tsa.getDataWhen() <= 0 && setsSpeed(tsa)) {
                            executeAfterBlockChanges(tsa);
                        } else {
                            checkDelay(tsa);
                        }
                        break;
                    case TransitSectionAction.EXIT:
                        // on exit from Section
                        tsa.setWaitingForSectionExit(true);
                        break;
                    case TransitSectionAction.BLOCKENTRY:
                        // on entry to specified Block in the Section
                    case TransitSectionAction.BLOCKEXIT:
                        // on exit from specified Block in the Section
                        tsa.setWaitingForBlock(true);
                        break;
                    case TransitSectionAction.TRAINSTOP:
                    // when train stops - monitor in separate thread
                    case TransitSectionAction.TRAINSTART:
                        // when train starts - monitor in separate thread
                        waitForTrain(tsa);
                        break;
                    case TransitSectionAction.SENSORACTIVE:
                    // when specified Sensor changes to Active
                    case TransitSectionAction.SENSORINACTIVE:
                        // when specified Sensor changes to Inactive
                        if (!waitOnSensor(tsa)) {
                            // execute operation immediately -
                            //  no sensor found, or sensor already in requested state
                            checkDelay(tsa);
                        } else {
                            tsa.setWaitingForSensor(true);
                        }
                        break;
                    default:
                        break;
                }
            }
        }
    }

    /**
     * Sets up waiting on Sensor before executing an action If Sensor does not
     * exist, or Sensor is already in requested state, returns false. If waiting
     * for Sensor to change, returns true.
     */
    private boolean waitOnSensor(TransitSectionAction tsa) {
        if (tsa.getWaitingForSensor()) {
            return true;
        }
        Sensor s = InstanceManager.sensorManagerInstance().getSensor(tsa.getStringWhen());
        if (s == null) {
            log.error("Sensor with name - {} - was not found.", tsa.getStringWhen());
            return false;
        }
        if (isAsWaitedFor(s, tsa)) {
            // Sensor is already in the requested state, so execute action immediately
            return false;
        }
        // set up listener
        tsa.setTriggerSensor(s);
        tsa.setWaitingForSensor(true);
        final String sensorName = tsa.getStringWhen();
        java.beans.PropertyChangeListener sensorListener = null;
        s.addPropertyChangeListener(sensorListener
                = new java.beans.PropertyChangeListener() {
            @Override
            public void propertyChange(java.beans.PropertyChangeEvent e) {
                if (e.getPropertyName().equals("KnownState")) {
                    handleSensorChange(sensorName);
                }
            }
        });
        tsa.setSensorListener(sensorListener);
        return true;
    }

    /**
     * @return true if a Sensor is in the state an action is to run at
     */
    private static boolean isAsWaitedFor(Sensor s, TransitSectionAction tsa) {
        return s.getKnownState()
                == (tsa.getWhenCode() == TransitSectionAction.SENSORACTIVE ? Sensor.ACTIVE : Sensor.INACTIVE);
    }

    public void handleSensorChange(String sName) {
        // find waiting Transit Section Action
        for (int i = 0; i < _activeActionList.size(); i++) {
            if (_activeActionList.get(i).getWaitingForSensor()) {
                TransitSectionAction tsa = _activeActionList.get(i);
                // a Sensor whose state wasn't known can change to the other state first: the action waits on
                if (tsa.getStringWhen().equals(sName)
                        && (tsa.getTriggerSensor() == null || isAsWaitedFor(tsa.getTriggerSensor(), tsa))) {
                    // have the waiting action
                    tsa.setWaitingForSensor(false);
                    if (tsa.getSensorListener() != null) {
                        tsa.getTriggerSensor().removePropertyChangeListener(tsa.getSensorListener());
                        tsa.setSensorListener(null);
                    }
                    checkDelay(tsa);
                    return;
                }
            }
        }
    }

    // this method is called when the state of a Block in an Allocated Section changes
    protected synchronized void handleBlockStateChange(AllocatedSection as, Block b) {
        handleBlockStateChange(as, b, b.getState());
    }

    // this method is called with the state the Block changed to
    protected synchronized void handleBlockStateChange(AllocatedSection as, Block b, int state) {
        // Ignore call if not waiting on Block state change.
        // Walk a copy: an action with no delay runs at once and removes itself from
        // _activeActionList (completedAction), which made a loop by index skip the action after it.
        for (TransitSectionAction tsa : new ArrayList<>(_activeActionList)) {
            if (tsa.getWaitingForBlock() && _activeActionList.contains(tsa)) {
                Block target = InstanceManager.getDefault(jmri.BlockManager.class).getBlock(tsa.getStringWhen());
                if (b == target) {
                    // waiting on state change for this block
                    if (((state == Block.OCCUPIED) && (tsa.getWhenCode() == TransitSectionAction.BLOCKENTRY))
                            || ((state == Block.UNOCCUPIED) && (tsa.getWhenCode() == TransitSectionAction.BLOCKEXIT))) {
                        checkDelay(tsa);
                    }
                }
            }
        }
    }

    // this method is called when an AutoActiveTrain exits a section
    protected synchronized void removeTransitSection(TransitSection ts) {
        log.debug("Remove TransitSection[{}]",ts.getSectionName());
        for (int i = _activeTransitSectionList.size() - 1; i >= 0; i--) {
            if (_activeTransitSectionList.get(i) == ts) {
                _activeTransitSectionList.remove(i);
            }
        }
        // perform any actions triggered by leaving Section
        // Walk a copy, as for a Block's change: most actions remove themselves as they run.
        for (TransitSectionAction tsa : new ArrayList<>(_activeActionList)) {
            if (_activeActionList.contains(tsa) && tsa.getWaitingForSectionExit()
                    && (tsa.getTargetTransitSection() == ts)) {
                // this action is waiting for this Section to exit
                // no delay on exit
                executeAction(tsa);
            }
        }
        // cancel any O/S actions not triggered.
        for (int ix = _activeActionList.size()-1; ix > -1; ix--) {
            TransitSectionAction t = _activeActionList.get(ix);
            if ( t.getTargetTransitSection() == ts) {
                Thread waiting = t.getWaitingThread();
                if (waiting != null && waiting != _trainWatch) {
                    // kill any task still waiting
                    waiting.interrupt();
                }
                // the thread watching the train goes on for the others, and ends once none are waiting
                _waitingForTrain.remove(t);
                _stopSeen.remove(t);
                _delaying.remove(t);
                _activeActionList.remove(ix);
                t.disposeSensorListener();
                t=null;
            }
        }
    }

    // this method is called when an action has been completed
    private synchronized void completedAction(TransitSectionAction tsa) {
        // action has been performed, clear, and delete it from the active list
        if (tsa.getWaitingForSensor()) {
            tsa.disposeSensorListener();
        }

        Iterator<TransitSectionAction> itr = _activeActionList.iterator();
        while (itr.hasNext()) {
            TransitSectionAction t = itr.next();
            if (t == tsa) {
                itr.remove();
                return;
            }
        }
    }

    /**
     * The train has ended its trip and is being terminated: run its actions
     * for when the train stops that are still waiting for it to stop, if it
     * has stopped and is seen in their Section. An action with a delay starts
     * counting it down; only a Load Train Info action is still run when its
     * delay is up (see {@link #clearRemainingActions(boolean)}).
     */
    protected synchronized void runStopActionsAtTripEnd() {
        AutoActiveTrain.AutoEngineer engineer = _autoActiveTrain.getAutoEngineer();
        if (engineer != null && engineer.isStopped()) {
            log.debug("{}: trip ended with the train stopped", _activeTrain.getTrainName());
            trainHasStopped();
        }
    }

    /**
     * This method is called to clear any actions that have not been completed
     */
    protected synchronized void clearRemainingActions() {
        clearRemainingActions(false);
    }

    /**
     * Clear every action that has not been completed, stopping any thread
     * waiting to run one.
     *
     * @param keepDelayedLoads true to keep each Load Train Info action
     *                         already counting down its delay, which then
     *                         still loads its train when the delay is up: for
     *                         a train that has ended its trip
     */
    protected synchronized void clearRemainingActions(boolean keepDelayedLoads) {
        for (int i = _activeActionList.size() - 1; i >= 0; i--) {
            TransitSectionAction tsa = _activeActionList.get(i);
            Thread t = tsa.getWaitingThread();
            // counting down its delay, or with its delay up and waiting to run on the layout thread
            if (keepDelayedLoads && tsa.getWhatCode() == TransitSectionAction.LOADTRAININFO
                    && _delaying.containsKey(tsa)) {
                log.debug("{}: trip ended, Load Train Info {} still runs when its delay is up",
                        _activeTrain.getTrainName(), tsa.getStringWhat());
                _loadsAfterTripEnd.add(tsa);
                _activeActionList.remove(i);
                continue;
            }
            if (t != null) {
                // interrupting an Action thread will cause it to terminate
                log.trace("Interrupting [{}] Code[{}] Section[{}]",t.getName(),tsa.getWhatCode(),tsa.getTargetTransitSection().getSection().getDisplayName());
                t.interrupt();
            }
            if (tsa.getWaitingForSensor()) {
                // remove a sensor listener if one is present
                tsa.disposeSensorListener();
            }
            tsa.initialize();
            _activeActionList.remove(i);
        }
        _waitingForTrain.clear();
        _stopSeen.clear();
        if (_trainWatch != null) {
            _trainWatch.interrupt();
            _trainWatch = null;
        }
        _delaying.keySet().retainAll(_loadsAfterTripEnd);
    }

    /**
     * Whether an action sets the train's speed itself, so that Dispatcher
     * setting the train's speed afterwards undoes it.
     *
     * @param tsa the action
     * @return true if it does
     */
    private static boolean setsSpeed(TransitSectionAction tsa) {
        switch (tsa.getWhatCode()) {
            case TransitSectionAction.SETCURRENTSPEED:
            case TransitSectionAction.RAMPTRAINSPEED:
            case TransitSectionAction.ESTOP:
                return true;
            default:
                return false;
        }
    }

    /**
     * Note that a speed an action asked for was not set: Dispatcher is
     * stopping the train or holding it stopped, or its operator has stopped it
     * or is driving it. It is not tried again.
     *
     * @param tsa the action
     */
    private void speedNotSet(TransitSectionAction tsa) {
        log.info("{}: the Transit action to set its speed to {}% in Section {} is not applied: "
                + "the train is stopping, or is to stand, or is not running automatically",
                _activeTrain.getTrainName(), tsa.getDataWhat1(), tsa.getTargetTransitSection().getSectionName());
    }

    // actions due before the train had its throttle, which they need; null once it has had one
    private List<TransitSectionAction> _awaitingThrottle = new ArrayList<>();

    /**
     * Keep an action for when the train has its throttle, if it needs one and
     * the train, just activated, has not been given one yet: as the actions
     * for entering the Section it starts in. Later, a train without a
     * throttle is being driven by an operator, and the action is ignored.
     *
     * @param tsa the action
     * @return true if it was kept
     */
    private boolean keptForThrottle(TransitSectionAction tsa) {
        if (_awaitingThrottle == null || _autoActiveTrain.getAutoEngineer() != null) {
            return false;
        }
        switch (tsa.getWhatCode()) {
            case TransitSectionAction.SETCURRENTSPEED:
            case TransitSectionAction.RAMPTRAINSPEED:
            case TransitSectionAction.ESTOP:
            case TransitSectionAction.SETLIGHT:
            case TransitSectionAction.STARTBELL:
            case TransitSectionAction.STOPBELL:
            case TransitSectionAction.SOUNDHORN:
            case TransitSectionAction.SOUNDHORNPATTERN:
            case TransitSectionAction.LOCOFUNCTION:
                _awaitingThrottle.add(tsa);
                return true;
            default:
                return false;
        }
    }

    /**
     * The train has been given a throttle, and its speed set: run the actions
     * kept for that, those cleared meanwhile apart.
     */
    protected synchronized void throttleReady() {
        List<TransitSectionAction> kept = _awaitingThrottle;
        _awaitingThrottle = null;
        if (kept != null) {
            for (TransitSectionAction tsa : kept) {
                if (_activeActionList.contains(tsa)) {
                    executeAction(tsa);
                }
            }
        }
    }

    /**
     * Run an action for a Section's entry that sets the train's speed, once
     * the train has handled the Block change that brought it into the
     * Section. Handling that change, Dispatcher sets the train's own speed for
     * the Block entered, which undid a speed set as the Section was entered:
     * the Section's change is handled first, on the thread that reports it,
     * and the Block's a few milliseconds later, from the train's queue of
     * Block changes. The Block's change joins that queue during the event
     * being handled now, so the action goes round the layout thread's queue
     * (Swing thread) and then joins the train's queue behind it. It runs as an
     * action for the Block's entry does: on the train's Block change thread,
     * after the change has been handled. An action cleared meanwhile is not
     * run.
     *
     * @param tsa the action
     */
    private void executeAfterBlockChanges(TransitSectionAction tsa) {
        jmri.util.ThreadingUtil.runOnLayoutEventually(() -> queueBehindBlockChanges(tsa));
    }

    /**
     * Run an action on the train's Block change thread, after the Block
     * changes waiting in the train's queue have been handled. An action
     * cleared meanwhile is not run.
     *
     * @param tsa the action
     */
    private void queueBehindBlockChanges(TransitSectionAction tsa) {
        _activeTrain.queueBlockStateChange(() -> {
            synchronized (this) {
                if (_activeActionList.contains(tsa)) {
                    executeAction(tsa);
                } else {
                    log.trace("Action Code[{}] cleared before the train's Block changes were handled",
                            tsa.getWhatCode());
                }
            }
        });
    }

    // this method is called when an event has occurred, to check if action should be delayed.
    private synchronized void checkDelay(TransitSectionAction tsa) {
        int delay = tsa.getDataWhen();
        if (delay <= 0) {
            // no delay, execute action immediately
            executeAction(tsa);
        } else {
            // start thread to trigger delayed action execution
            Runnable r = new TSActionDelay(tsa, delay);
            Thread t = jmri.util.ThreadingUtil.newThread( r, "Check Delay on Action");
            tsa.setWaitingThread(t);
            _delaying.put(tsa, System.nanoTime() + delay * 1_000_000L);
            t.start();
        }
    }

    // this method is called to listen to a Done Sensor if one was provided
    // if Status is WORKING, and sensor goes Active, Status is set to READY
    private jmri.Sensor _doneSensor = null;
    private java.beans.PropertyChangeListener _doneSensorListener = null;

    private synchronized void listenToDoneSensor(TransitSectionAction tsa) {
        jmri.Sensor s = InstanceManager.sensorManagerInstance().getSensor(tsa.getStringWhat());
        if (s == null) {
            log.error("Done Sensor with name - {} - was not found.", tsa.getStringWhat());
            return;
        }
        _doneSensor = s;
        // set up listener
        s.addPropertyChangeListener(_doneSensorListener
                = new java.beans.PropertyChangeListener() {
            @Override
            public void propertyChange(java.beans.PropertyChangeEvent e) {
                if (e.getPropertyName().equals("KnownState")) {
                    int state = _doneSensor.getKnownState();
                    if (state == Sensor.ACTIVE) {
                        if (_activeTrain.getStatus() == ActiveTrain.WORKING) {
                            _activeTrain.getAutoActiveTrain().resumeAutomaticRunning();
                        }
                    }
                }
            }
        });
    }

    protected synchronized void cancelDoneSensor() {
        if (_doneSensor != null) {
            if (_doneSensorListener != null) {
                _doneSensor.removePropertyChangeListener(_doneSensorListener);
            }
            _doneSensorListener = null;
            _doneSensor = null;
        }
    }

    // this method is called to execute the action, when the "When" event has happened.
    // it is "public" because it may be called from a TransitSectionAction.
// djd debugging - need to check this out - probably useless, but harmless
    public synchronized void executeAction(TransitSectionAction tsa) {
        if (tsa == null) {
            log.error("executeAction called with null TransitSectionAction");
            return;
        }
        if (keptForThrottle(tsa)) {
            return;
        }
        Sensor s = null;
        float temp = 0.0f;
        switch (tsa.getWhatCode()) {
            case TransitSectionAction.TERMINATETRAIN:
                log.trace("Terminate Train Section [[{}]",tsa.getTargetTransitSection().getSectionName());
                _activeTrain.endTrip();
                InstanceManager.getDefault(DispatcherFrame.class).terminateActiveTrain(_activeTrain,true,false);
                break;
            case TransitSectionAction.FORCEALLOCATEPASSSAFESECTION:
                log.trace("Force pass next safe Section [[{}]",tsa.getTargetTransitSection().getSectionName());
                _activeTrain.forcePassNextSafeSection();
                break;
            case TransitSectionAction.LOADTRAININFO:
                log.info("Section[[{}] LoadTrain [{}]",tsa.getTargetTransitSection().getSectionName(),tsa.getStringWhat());
                switch (tsa.getDataWhat2()) {
                    case TransitSectionAction.LOCOADDRESSTYPEROSTER:
                        log.debug("Spinning off load of {}, using Roster entry {}",tsa.getStringWhat(),tsa.getStringWhat2());
                        jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                            InstanceManager.getDefault(DispatcherFrame.class).loadTrainFromTrainInfo(tsa.getStringWhat(),DispatcherFrame.OVERRIDETYPE_ROSTER,tsa.getStringWhat2());},2000);
                        break;
                    case TransitSectionAction.LOCOADDRESSTYPENUMBER:
                        log.debug("Spinning off load of {}, using USER entered address {}",tsa.getStringWhat(),tsa.getStringWhat2());
                        jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                            InstanceManager.getDefault(DispatcherFrame.class).loadTrainFromTrainInfo(tsa.getStringWhat(),DispatcherFrame.OVERRIDETYPE_USER,tsa.getStringWhat2());},2000);
                        break;
                    case TransitSectionAction.LOCOADDRESSTYPECURRENT:
                        if ( _activeTrain.getTrainSource() == ActiveTrain.ROSTER) {
                            log.debug("Spinning off load of {}, using current Roster {}",tsa.getStringWhat(),_activeTrain.getRosterEntry().getId());
                            jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                                InstanceManager.getDefault(DispatcherFrame.class).loadTrainFromTrainInfo(tsa.getStringWhat(),
                                        DispatcherFrame.OVERRIDETYPE_ROSTER,_activeTrain.getRosterEntry().getId());},2000);
                        } else {
                            log.debug("Spinning off load of {}, using current address {}",tsa.getStringWhat(),_activeTrain.getDccAddress());
                            jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                                InstanceManager.getDefault(DispatcherFrame.class).loadTrainFromTrainInfo(tsa.getStringWhat(),
                                        DispatcherFrame.OVERRIDETYPE_USER,_activeTrain.getDccAddress());},2000);
                        }
                        break;
                    case TransitSectionAction.LOCOADDRESSTYPEDEFAULT:
                    default:
                        log.debug("Spinning off load of {}, using defaults",tsa.getStringWhat());
                        jmri.util.ThreadingUtil.runOnLayoutDelayed(()-> {
                            InstanceManager.getDefault(DispatcherFrame.class).loadTrainFromTrainInfo(tsa.getStringWhat(),DispatcherFrame.OVERRIDETYPE_NONE,null);},2000);
                }
                break;
            case TransitSectionAction.PAUSE:
                log.trace("Pause Started Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                // pause for a number of fast minutes--e.g. station stop
                if (_autoActiveTrain.getCurrentAllocatedSection().getNextSection() != null) {
                    // pause train if this is not the last Section
                    Thread tPause = _autoActiveTrain.pauseTrain(tsa.getDataWhat1());
                    tsa.setWaitingThread(tPause);
                }
                break;
            case TransitSectionAction.SETMAXSPEED:
                // set maximum train speed to value
                log.trace("Set Max Speed Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                temp = tsa.getDataWhat1();
                _autoActiveTrain.setMaxSpeed(temp * 0.01f);
                completedAction(tsa);
                break;
            case TransitSectionAction.PRESTARTRESUME:
                // set current speed either higher or lower than current value
                log.trace("Resume After Prestart Setting Target[{}] Section:[{}]",tsa.getDataWhat1Float(),tsa.getTargetTransitSection().getSectionName());
                _autoActiveTrain.startAfterDelay(tsa.getDataWhat2Float(), tsa.getDataWhat1Float());
                completedAction(tsa);
                break;
            case TransitSectionAction.SETCURRENTSPEED:
                // set current speed either higher or lower than current value
                log.trace("Set Current Speed Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                // its speed factor and maximum speed are applied as the speed is set
                if (!_autoActiveTrain.setSpeedForAction(tsa.getDataWhat1() * 0.01f)) {
                    speedNotSet(tsa);
                } else if (tsa.getDataWhat1() <= 0) {
                    stoppedByAction();
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.RAMPTRAINSPEED:
                // set current speed to target using specified ramp rate
                log.trace("Set Ramp Speed Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (!_autoActiveTrain.rampToSpeedForAction(tsa.getDataWhat1() * 0.01f)) {
                    speedNotSet(tsa);
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.TOMANUALMODE:
                // drop out of automated mode and allow manual throttle control
                log.trace("Goto Manual Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                _autoActiveTrain.initiateWorking();
                if ((tsa.getStringWhat() != null) && (!tsa.getStringWhat().equals(""))) {
                    // optional Done sensor was provided, listen to it
                    listenToDoneSensor(tsa);
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.SETLIGHT:
                // set light on or off
                log.trace("Set Light Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.getAutoEngineer() != null) {
                    log.trace("{}: setting light (F{}) to {}", _activeTrain.getTrainName(),
                            _autoActiveTrain.getFunctionLight(), tsa.getStringWhat());
                    if (tsa.getStringWhat().equals("On")) {
                        _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionLight(), true);
                    } else if (tsa.getStringWhat().equals("Off")) {
                        _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionLight(), false);
                    } else {
                        log.error("Incorrect Light ON/OFF setting *{}*", tsa.getStringWhat());
                    }
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.STARTBELL:
                // start bell (only works with sound decoder)
                log.trace("Set Start Bell Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.getSoundDecoder() && (_autoActiveTrain.getAutoEngineer() != null)) {
                    log.trace("{}: starting bell (F{})", _activeTrain.getTrainName(),_autoActiveTrain.getFunctionBell());
                    _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionBell(), true);
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.STOPBELL:
                // stop bell (only works with sound decoder)
                // start bell (only works with sound decoder)
                log.trace("Set Stop Bell Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.getSoundDecoder() && (_autoActiveTrain.getAutoEngineer() != null)) {
                    log.trace("{}: stopping bell (F{})", _activeTrain.getTrainName(), _autoActiveTrain.getFunctionBell());
                    _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionBell(), false);
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.SOUNDHORN:
            // sound horn for specified number of milliseconds - done in separate thread
            case TransitSectionAction.SOUNDHORNPATTERN:
                // sound horn according to specified pattern - done in separate thread
                log.trace("Sound Horn or Pattern Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.getSoundDecoder()) {
                    log.trace("{}: sounding horn as specified in action", _activeTrain.getTrainName());
                    Runnable rHorn = new HornExecution(tsa);
                    Thread tHorn = jmri.util.ThreadingUtil.newThread(rHorn);
                    tsa.setWaitingThread(tHorn);
                    tHorn.start();
                } else {
                    completedAction(tsa);
                }
                break;
            case TransitSectionAction.LOCOFUNCTION:
                // execute the specified decoder function
                log.trace("Set Loco Function Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.getAutoEngineer() != null) {
                    log.trace("{}: setting function {} to {}", _activeTrain.getTrainName(),
                            tsa.getDataWhat1(), tsa.getStringWhat());
                    int fun = tsa.getDataWhat1();
                    if (tsa.getStringWhat().equals("On")) {
                        _autoActiveTrain.getAutoEngineer().setFunction(fun, true);
                    } else if (tsa.getStringWhat().equals("Off")) {
                        _autoActiveTrain.getAutoEngineer().setFunction(fun, false);
                    }
                }
                completedAction(tsa);
                break;
            case TransitSectionAction.SETSENSORACTIVE:
                // set specified sensor active
                log.trace("Set Sensor Active Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                s = InstanceManager.sensorManagerInstance().getSensor(tsa.getStringWhat());
                if (s != null) {
                    // if sensor is already active, set it to inactive first
                    if (s.getKnownState() == Sensor.ACTIVE) {
                        try {
                            s.setState(Sensor.INACTIVE);
                        } catch (jmri.JmriException reason) {
                            log.error("Exception when toggling Sensor {} Inactive", tsa.getStringWhat(), reason);
                        }
                    }
                    try {
                        s.setState(Sensor.ACTIVE);
                    } catch (jmri.JmriException reason) {
                        log.error("Exception when setting Sensor {} Active", tsa.getStringWhat(), reason);
                    }
                } else if ((tsa.getStringWhat() != null) && (!tsa.getStringWhat().equals(""))) {
                    log.error("Could not find Sensor {}", tsa.getStringWhat());
                } else {
                    log.error("Sensor not specified for Action");
                }
                break;
            case TransitSectionAction.SETSENSORINACTIVE:
                // set specified sensor inactive
                log.trace("Set Sensor Inactive Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                s = InstanceManager.sensorManagerInstance().getSensor(tsa.getStringWhat());
                if (s != null) {
                    if (s.getKnownState() == Sensor.ACTIVE) {
                        try {
                            s.setState(Sensor.ACTIVE);
                        } catch (jmri.JmriException reason) {
                            log.error("Exception when toggling Sensor {} Active", tsa.getStringWhat(), reason);
                        }
                    }
                    try {
                        s.setState(Sensor.INACTIVE);
                    } catch (jmri.JmriException reason) {
                        log.error("Exception when setting Sensor {} Inactive", tsa.getStringWhat(), reason);
                    }
                } else if ((tsa.getStringWhat() != null) && (!tsa.getStringWhat().equals(""))) {
                    log.error("Could not find Sensor {}", tsa.getStringWhat());
                } else {
                    log.error("Sensor not specified for Action");
                }
                break;
            case TransitSectionAction.HOLDSIGNAL:
                // set specified signalhead or signalmast to HELD
                log.trace("Set Hold Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                SignalMast sm = null;
                SignalHead sh = null;
                String sName = tsa.getStringWhat();
                sm = InstanceManager.getDefault(SignalMastManager.class).getSignalMast(sName);
                if (sm == null) {
                    sh = InstanceManager.getDefault(SignalHeadManager.class).getSignalHead(sName);
                    if (sh == null) {
                        log.error("{}: Could not find SignalMast or SignalHead named '{}'", _activeTrain.getTrainName(), sName);
                    } else {
                        log.trace("{}: setting signalHead '{}' to HELD", _activeTrain.getTrainName(), sName);
                        sh.setHeld(true);
                    }
                } else {
                    log.trace("{}: setting signalMast '{}' to HELD", _activeTrain.getTrainName(), sName);
                    sm.setHeld(true);
                }
                break;
            case TransitSectionAction.RELEASESIGNAL:
                // set specified signalhead or signalmast to NOT HELD
                log.trace("Set Release Hold Section:[{}]",tsa.getTargetTransitSection().getSectionName());
               sm = null;
                sh = null;
                sName = tsa.getStringWhat();
                sm = InstanceManager.getDefault(SignalMastManager.class).getSignalMast(sName);
                if (sm == null) {
                    sh = InstanceManager.getDefault(SignalHeadManager.class).getSignalHead(sName);
                    if (sh == null) {
                        log.error("{}: Could not find SignalMast or SignalHead named '{}'", _activeTrain.getTrainName(), sName);
                    } else {
                        log.trace("{}: setting signalHead '{}' to NOT HELD", _activeTrain.getTrainName(), sName);
                        sh.setHeld(false);
                    }
                } else {
                    log.trace("{}: setting signalMast '{}' to NOT HELD", _activeTrain.getTrainName(), sName);
                    sm.setHeld(false);
                }
                break;
            case TransitSectionAction.ESTOP:
                log.trace("EStop Section:[{}]",tsa.getTargetTransitSection().getSectionName());
                if (_autoActiveTrain.setSpeedForAction(-1.0f)) {
                    stoppedByAction();
                }
                break;
            default:
                log.error("illegal What code - {} - in call to executeAction  Section:[{}]",
                        tsa.getWhatCode(),tsa.getTargetTransitSection().getSectionName());
                break;
        }
    }

    /**
     * Run an action whose delay is up. The thread that waited holds no lock;
     * the action changes the train and may set sensors, so it runs on the
     * layout thread (Swing thread), where the train's Block changes are
     * handled under this object's lock. Threads given the same delay wake in
     * any order, so any action due before this one whose thread is still to
     * get here is run first: actions for one event with the same delay run in
     * the order the Transit lists them. An action cleared while this was
     * waiting to run, which also interrupts its thread, is not run.
     *
     * @param tsa the action
     */
    private void runAfterDelay(TransitSectionAction tsa) {
        jmri.util.ThreadingUtil.runOnLayoutEventually(() -> {
            synchronized (this) {
                Long due = _delaying.get(tsa);
                if (due == null) {
                    log.trace("Action Code[{}] has been run, or was cleared before its delay was up", tsa.getWhatCode());
                    return;
                }
                for (TransitSectionAction t : new ArrayList<>(_delaying.keySet())) {
                    Long itsDue = _delaying.get(t);
                    // none if one before it has ended the train's trip, and so cleared it
                    if (itsDue != null && itsDue - due <= 0) {
                        _delaying.remove(t);
                        runDelayed(t);
                    }
                }
            }
        });
    }

    private void runDelayed(TransitSectionAction tsa) {
        // a Load Train Info action kept when the train ended its trip is no longer in the active list
        if (_activeActionList.contains(tsa) && tsa.getWhenCode() == TransitSectionAction.ENTRY && setsSpeed(tsa)) {
            // the delay may be so short that the Block's change is still waiting to be handled
            queueBehindBlockChanges(tsa);
        } else if (_activeActionList.contains(tsa) || _loadsAfterTripEnd.remove(tsa)) {
            executeAction(tsa);
        }
    }

    /**
     * A runnable that implements delayed execution of a TransitSectionAction.
     */
    class TSActionDelay implements Runnable {

        public TSActionDelay(TransitSectionAction tsa, int delay) {
            _tsa = tsa;
            _delay = delay;
            log.debug("Delay Starting for Code [{}] in Section [{}] for [{}]",
                    tsa.getWhatCode(),tsa.getTargetTransitSection().getSectionName(),delay);
        }

        @Override
        public void run() {
            try {
                Thread.sleep(_delay);
                runAfterDelay(_tsa);
            } catch (InterruptedException e) {
                // interrupting this thread will cause it to terminate without executing the action.
            }
        }
        private TransitSectionAction _tsa = null;
        private int _delay = 0;
    }

    class HornExecution implements Runnable {

        /**
         * Create a HornExecution.
         *
         * @param tsa the associated action
         */
        public HornExecution(TransitSectionAction tsa) {
            _tsa = tsa;
        }

        @Override
        public void run() {
            _autoActiveTrain.incrementHornExecution();
            if (_tsa.getWhatCode() == TransitSectionAction.SOUNDHORN) {
                if (_autoActiveTrain.getAutoEngineer() != null) {
                    try {
                        _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionHorn(), true);
                        Thread.sleep(_tsa.getDataWhat1());
                    } catch (InterruptedException e) {
                        // interrupting will cause termination after turning horn off
                    }
                }
                if (_autoActiveTrain.getAutoEngineer() != null) {
                    _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionHorn(), false);
                }
            } else if (_tsa.getWhatCode() == TransitSectionAction.SOUNDHORNPATTERN) {
                String pattern = _tsa.getStringWhat();
                int index = 0;
                int sleepTime = ((_tsa.getDataWhat1()) * 12) / 10;
                boolean keepGoing = true;
                while (keepGoing && (index < pattern.length())) {
                    // sound horn
                    if (_autoActiveTrain.getAutoEngineer() != null) {
                        _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionHorn(), true);
                        try {
                            if (pattern.charAt(index) == 's') {
                                Thread.sleep(_tsa.getDataWhat1());
                            } else if (pattern.charAt(index) == 'l') {
                                Thread.sleep(_tsa.getDataWhat2());
                            }
                        } catch (InterruptedException e) {
                            // interrupting will cause termination after turning horn off
                            keepGoing = false;
                        }
                    } else {
                        // loss of an autoEngineer will cause termination
                        keepGoing = false;
                    }
                    if (_autoActiveTrain.getAutoEngineer() != null) {
                        _autoActiveTrain.getAutoEngineer().setFunction(_autoActiveTrain.getFunctionHorn(), false);
                    } else {
                        keepGoing = false;
                    }
                    index++;
                    if (keepGoing && (index < pattern.length())) {
                        try {
                            Thread.sleep(sleepTime);
                        } catch (InterruptedException e) {
                            keepGoing = false;
                        }
                    }
                }
            }
            _autoActiveTrain.decrementHornExecution();
            completedAction(_tsa);
        }
        private TransitSectionAction _tsa = null;
    }

    /**
     * Whether a train stopped is seen in the Section a "when the train stops"
     * action is for. A Section's actions are kept while its detection drops
     * out with the train in it; a train stopped while it can't be seen there,
     * one stopped as lost among them, does not run them until it is seen
     * again. With no occupancy detection, a train is taken to be where it is
     * reckoned.
     *
     * @param tsa the action
     * @return true if the action's Section does not show unoccupied, or the
     *         layout has no occupancy detection
     */
    private boolean isSeenInItsSection(TransitSectionAction tsa) {
        DispatcherFrame dispatcher = _activeTrain.getDispatcher();
        if (dispatcher == null && InstanceManager.containsDefault(DispatcherFrame.class)) {
            // not getNullableDefault: that would make a Dispatcher, on this thread
            dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
        }
        if (dispatcher == null || !dispatcher.getHasOccupancyDetection()) {
            return true;
        }
        TransitSection ts = tsa.getTargetTransitSection();
        return ts == null || ts.getSection().getOccupancy() != Section.UNOCCUPIED;
    }

    /**
     * Whether the train has stopped, as the actions for when it stops, or next
     * starts, go by. A train whose speed is 0 only until Dispatcher sets it
     * running again, once the next Section is allocated to it or the signal
     * clears, has not. It has if an action or its operator stopped it, if it
     * is pausing or has ended its trip, or once it has stood for a second
     * ({@link AutoActiveTrain.AutoEngineer#isStopMomentary()}).
     *
     * @param engineer the train's engineer
     * @return true if it has stopped
     */
    private boolean hasStopped(AutoActiveTrain.AutoEngineer engineer) {
        if (!engineer.isStopped()) {
            return false;
        }
        switch (_activeTrain.getStatus()) {
            case ActiveTrain.STOPPED:
            case ActiveTrain.PAUSED:
            case ActiveTrain.DONE:
                return true;
            default:
                return !engineer.isStopMomentary();
        }
    }

    /**
     * Have an action wait for the train to stop, or to start. An action for
     * when it starts waits for it to stop first, unless it is standing now: it
     * has stopped, or has not moved off since it was given its throttle, or
     * has none, as before its first start or while an operator drives it.
     *
     * @param tsa the action
     */
    private void waitForTrain(TransitSectionAction tsa) {
        if (!_waitingForTrain.contains(tsa)) {
            _waitingForTrain.add(tsa);
        }
        if (tsa.getWhenCode() == TransitSectionAction.TRAINSTART) {
            AutoActiveTrain.AutoEngineer engineer = _autoActiveTrain.getAutoEngineer();
            if (engineer == null || hasStopped(engineer) || (engineer.isStopped() && !engineer.hasRun())) {
                _stopSeen.add(tsa);
            }
        }
        if (_trainWatch == null) {
            _trainWatch = jmri.util.ThreadingUtil.newThread(new MonitorTrain(),
                    "Monitor Train Transit Action " + _activeTrain.getDccAddress());
            _trainWatch.start();
        }
        tsa.setWaitingThread(_trainWatch);
    }

    /**
     * An action has set the train's speed to 0. Run the actions waiting for
     * the train to stop, after the one being run now, however soon Dispatcher
     * sets the train running again.
     */
    private void stoppedByAction() {
        AutoActiveTrain.AutoEngineer engineer = _autoActiveTrain.getAutoEngineer();
        if (engineer != null && engineer.isStopped()) {
            jmri.util.ThreadingUtil.runOnLayoutEventually(this::trainHasStopped);
        }
    }

    /**
     * The train has stopped: run the actions waiting for that, and have those
     * waiting for it to start run when it next does. Called on the layout
     * thread (Swing thread).
     */
    protected synchronized void trainHasStopped() {
        runWaiting(dueAtStop());
    }

    /**
     * Find the actions to run as the train has stopped, and note the stop for
     * those waiting for the train to start.
     *
     * @return the actions for when the train stops whose Section it is seen
     *         in, in the order they were set up
     */
    private List<TransitSectionAction> dueAtStop() {
        List<TransitSectionAction> due = new ArrayList<>();
        for (TransitSectionAction tsa : _waitingForTrain) {
            if (tsa.getWhenCode() == TransitSectionAction.TRAINSTART) {
                _stopSeen.add(tsa);
            } else if (isSeenInItsSection(tsa)) {
                due.add(tsa);
            }
        }
        return due;
    }

    /**
     * Look at the train for the actions waiting for it to stop or to start.
     *
     * @return the actions to run now, in the order they were set up
     */
    private synchronized List<TransitSectionAction> lookAtTrain() {
        AutoActiveTrain.AutoEngineer engineer = _autoActiveTrain.getAutoEngineer();
        List<TransitSectionAction> due = new ArrayList<>();
        if (engineer == null) {
            // no throttle yet, or an operator drives it: it next starts when it is given one
            for (TransitSectionAction tsa : _waitingForTrain) {
                if (tsa.getWhenCode() == TransitSectionAction.TRAINSTART) {
                    _stopSeen.add(tsa);
                }
            }
        } else if (hasStopped(engineer)) {
            due = dueAtStop();
        } else if (!engineer.isStopped() && engineer.getTargetSpeed() > 0.0f) {
            // told to go, as well as its throttle showing a speed: LocoNet's echo of the speed before can
            // show for a moment on one just told to stop
            for (TransitSectionAction tsa : _waitingForTrain) {
                if (_stopSeen.contains(tsa)) {
                    due.add(tsa);
                }
            }
        }
        return due;
    }

    /**
     * Run actions that have been waiting for the train to stop or to start,
     * one after another: each now, or when its delay is up. All those due at
     * one stop are run by one call, so none is left out by the train starting
     * again. If one ends the train's trip, that has run the rest already, or
     * cleared them.
     *
     * @param due the actions, in the order the Transit lists them
     */
    private synchronized void runWaiting(List<TransitSectionAction> due) {
        for (TransitSectionAction tsa : due) {
            if (_waitingForTrain.remove(tsa)) {
                _stopSeen.remove(tsa);
                log.debug("{}: train {}, action {} in Section {} is due", _activeTrain.getTrainName(),
                        tsa.getWhenCode() == TransitSectionAction.TRAINSTART ? "started" : "stopped",
                        tsa.getWhatCode(), tsa.getTargetTransitSection().getSectionName());
                checkDelay(tsa);
            }
        }
    }

    /**
     * @return true if the thread asking is the one watching the train, and an
     *         action is waiting for it to stop or start; otherwise the thread
     *         is to end
     */
    private synchronized boolean isWatchingTrain() {
        if (_trainWatch != Thread.currentThread()) {
            return false;
        }
        if (_waitingForTrain.isEmpty()) {
            _trainWatch = null;
            return false;
        }
        return true;
    }

    /**
     * A runnable to monitor whether the autoActiveTrain is moving or stopped,
     * for as long as an action is waiting for it to stop or start. One thread
     * does so for all of them.
     * Note: If train stops to do work with a manual throttle, this thread will
     * continue to wait until auto operation is resumed.
     */
    class MonitorTrain implements Runnable {

        @Override
        public void run() {
            try {
                while (isWatchingTrain()) {
                    List<TransitSectionAction> due = lookAtTrain();
                    if (!due.isEmpty()) {
                        // This thread holds no lock. The actions change the train and may set sensors, so they
                        // run on the layout thread (Swing thread), where the train's Block changes are handled.
                        jmri.util.ThreadingUtil.runOnLayout(() -> runWaiting(due));
                    }
                    Thread.sleep(_delay);
                }
            } catch (InterruptedException e) {
                // interrupting will cause termination without executing the actions
            }
        }
        private final int _delay = 50;
    }

    /**
     * A runnable to monitor the autoActiveTrain speed.
     */
    class MonitorTrainSpeed implements Runnable {

        public MonitorTrainSpeed(TransitSectionAction tsa) {
            _tsa = tsa;
        }

        @Override
        public void run() {
            while ((_autoActiveTrain.getAutoEngineer() != null)
                    && (!_autoActiveTrain.getAutoEngineer().isAtSpeed())) {
                try {
                    Thread.sleep(_delay);
                } catch (InterruptedException e) {
                    log.error("unexpected interruption of wait for speed");
                }
            }
            _autoActiveTrain.setCurrentRampRate(_autoActiveTrain.getRampRate());
            if (_tsa != null) {
                completedAction(_tsa);
            }
        }
        private int _delay = 51;
        private TransitSectionAction _tsa = null;
    }

    private static final Logger log = LoggerFactory.getLogger(AutoTrainAction.class);
}
