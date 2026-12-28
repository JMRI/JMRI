package jmri.implementation;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import jmri.InstanceManager;
import jmri.profile.Profile;
import jmri.profile.ProfileUtils;
import jmri.spi.PreferencesManager;
import jmri.util.prefs.AbstractPreferencesManager;
import jmri.util.prefs.InitializationException;

import org.openide.util.lookup.ServiceProvider;

/**
 * Train tracking's preferences, kept with the profile.
 * <p>
 * The stopping time is how long after a train is told to stop it is taken to
 * have stopped, when its locos' deceleration isn't known. Train tracking uses
 * it to rule out a stopped train when several could have entered a Block (see
 * {@link TrainRecordWatcher}).
 * <p>
 * The arrival allowance is how many times longer than its speed profile says
 * a train may take to reach the next Block before it can be reported stalled
 * or lost (see jmri.jmrit.trainrecord.TrainTrackingWarnings).
 * <p>
 * Recording each session, off unless chosen, keeps what train tracking is
 * told in every session, so that a problem can be replayed later (see
 * jmri.jmrit.trainrecord.TrainTrackingSessionRecorder).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = PreferencesManager.class)
public class TrainTrackingPreferences extends AbstractPreferencesManager {

    /** The name of the stopping time property and preference. */
    public static final String STOPPING_TIME = "stoppingTime"; // NOI18N

    /**
     * The stopping time unless changed, in seconds: a decoder whose
     * deceleration (CV4) is up to 33 stops from full speed within it, by NMRA
     * S-9.2.2.
     */
    public static final int DEFAULT_STOPPING_TIME = 30;

    /**
     * The shortest stopping time, in seconds: as long as after an emergency
     * stop, since a detector may report a train late.
     */
    public static final int MIN_STOPPING_TIME = 2;

    /**
     * The longest stopping time, in seconds: more than the 228 seconds the
     * largest deceleration (CV4 = 255) takes from full speed.
     */
    public static final int MAX_STOPPING_TIME = 300;

    /** The name of the arrival allowance property and preference. */
    public static final String ARRIVAL_ALLOWANCE = "arrivalAllowance"; // NOI18N

    /**
     * The arrival allowance unless changed: a train may take half as long
     * again as its speed profile says, since trains run slower than their
     * profiles on grades and curves, with a load, or cold, and a Block's
     * length may be entered a little short.
     */
    public static final double DEFAULT_ARRIVAL_ALLOWANCE = 1.5;

    /**
     * The name of the property and preference for Block values naming the
     * trains that train tracking places there.
     *
     * @since 5.19.4
     */
    public static final String BLOCK_VALUES_FOLLOW_TRAINS = "blockValuesFollowTrains"; // NOI18N

    /** The least arrival allowance: no slower than the profile. */
    public static final double MIN_ARRIVAL_ALLOWANCE = 1.0;

    /** The greatest arrival allowance. */
    public static final double MAX_ARRIVAL_ALLOWANCE = 5.0;

    /**
     * Whether a train no one runs automatically holds the track it is on and
     * the Block ahead as it goes, and is stopped before track another holds.
     *
     * @since 5.19.4
     */
    public static final String MANUAL_TRAINS_HOLD_TRACK = "manualTrainsHoldTrack"; // NOI18N

    /**
     * The name of the property and preference for recording each session.
     *
     * @since 5.19.3
     */
    public static final String RECORD_SESSIONS = "recordSessions"; // NOI18N

    private int stoppingTime = DEFAULT_STOPPING_TIME;
    private boolean manualTrainsHoldTrack = false;
    private boolean recordSessions = false;
    private double arrivalAllowance = DEFAULT_ARRIVAL_ALLOWANCE;

    /** {@inheritDoc} */
    @Override
    public void initialize(Profile profile) throws InitializationException {
        if (!isInitialized(profile)) {
            Preferences preferences = ProfileUtils.getPreferences(profile, getClass(), true);
            setStoppingTime(preferences.getInt(STOPPING_TIME, DEFAULT_STOPPING_TIME));
            setArrivalAllowance(preferences.getDouble(ARRIVAL_ALLOWANCE, DEFAULT_ARRIVAL_ALLOWANCE));
            setManualTrainsHoldTrack(preferences.getBoolean(MANUAL_TRAINS_HOLD_TRACK, false));
            setRecordSessions(preferences.getBoolean(RECORD_SESSIONS, false));
            setInitialized(profile, true);
            setBlockValuesFollowTrains(preferences.getBoolean(BLOCK_VALUES_FOLLOW_TRAINS, false));
        }
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences(Profile profile) {
        Preferences preferences = ProfileUtils.getPreferences(profile, getClass(), true);
        preferences.putInt(STOPPING_TIME, stoppingTime);
        preferences.putDouble(ARRIVAL_ALLOWANCE, arrivalAllowance);
        if (blockValuesFollowTrains) {
            preferences.putBoolean(BLOCK_VALUES_FOLLOW_TRAINS, true);
        } else {
            preferences.remove(BLOCK_VALUES_FOLLOW_TRAINS); // saved only when on
        }
        if (manualTrainsHoldTrack) {
            preferences.putBoolean(MANUAL_TRAINS_HOLD_TRACK, true);
        } else {
            preferences.remove(MANUAL_TRAINS_HOLD_TRACK); // saved only when on
        }
        preferences.putBoolean(RECORD_SESSIONS, recordSessions);
        try {
            preferences.sync();
        } catch (BackingStoreException ex) {
            log.error("Unable to save the train tracking preferences.", ex);
        }
    }

    /**
     * @return how long after a train is told to stop it is taken to have
     *         stopped, in seconds, when its locos' deceleration isn't known
     */
    public int getStoppingTime() {
        return stoppingTime;
    }

    /**
     * @param seconds how long after a train is told to stop it is taken to
     *                have stopped, when its locos' deceleration isn't known;
     *                kept within {@link #MIN_STOPPING_TIME} and
     *                {@link #MAX_STOPPING_TIME}
     */
    public void setStoppingTime(int seconds) {
        int old = stoppingTime;
        stoppingTime = Math.max(MIN_STOPPING_TIME, Math.min(MAX_STOPPING_TIME, seconds));
        firePropertyChange(STOPPING_TIME, old, stoppingTime);
    }

    /**
     * @return how many times longer than its speed profile says a train may
     *         take to reach the next Block before it can be reported stalled
     *         or lost
     */
    public double getArrivalAllowance() {
        return arrivalAllowance;
    }

    /**
     * @param allowance how many times longer than its speed profile says a
     *                  train may take to reach the next Block before it can
     *                  be reported stalled or lost; kept within
     *                  {@link #MIN_ARRIVAL_ALLOWANCE} and
     *                  {@link #MAX_ARRIVAL_ALLOWANCE}
     */
    public void setArrivalAllowance(double allowance) {
        double old = arrivalAllowance;
        arrivalAllowance = Double.isNaN(allowance) ? DEFAULT_ARRIVAL_ALLOWANCE
                : Math.max(MIN_ARRIVAL_ALLOWANCE, Math.min(MAX_ARRIVAL_ALLOWANCE, allowance));
        firePropertyChange(ARRIVAL_ALLOWANCE, old, arrivalAllowance);
    }

    /**
     * @return true if a train no one runs automatically holds its track and
     *         the Block ahead as it goes, and is stopped before track another
     *         holds; off unless chosen
     * @since 5.19.4
     */
    public boolean isManualTrainsHoldTrack() {
        return manualTrainsHoldTrack;
    }

    /**
     * @param hold true for a train no one runs automatically to hold its
     *             track and the Block ahead as it goes, and to be stopped
     *             before track another holds
     * @since 5.19.4
     */
    public void setManualTrainsHoldTrack(boolean hold) {
        boolean old = manualTrainsHoldTrack;
        manualTrainsHoldTrack = hold;
        if (hold || old) {
            InstanceManager.getDefault(ManualTrainHolds.class).setActive(hold);
        }
        firePropertyChange(MANUAL_TRAINS_HOLD_TRACK, old, hold);
    }

    /**
     * @return true if what train tracking is told is recorded in every
     *         session
     * @since 5.19.3
     */
    public boolean isRecordSessions() {
        return recordSessions;
    }

    /**
     * @param record true to record what train tracking is told in every
     *               session, from now on
     * @since 5.19.3
     */
    public void setRecordSessions(boolean record) {
        boolean old = recordSessions;
        recordSessions = record;
        firePropertyChange(RECORD_SESSIONS, old, record);
    }

    private boolean blockValuesFollowTrains = false;

    /**
     * @return true if each Block's value is made to name the train that train
     *         tracking places there; off unless chosen
     * @see BlockValuesFollowTrains
     * @since 5.19.4
     */
    public boolean isBlockValuesFollowTrains() {
        return blockValuesFollowTrains;
    }

    /**
     * @param follow true to make each Block's value name the train that train
     *               tracking places there
     * @see BlockValuesFollowTrains
     * @since 5.19.4
     */
    public void setBlockValuesFollowTrains(boolean follow) {
        boolean old = blockValuesFollowTrains;
        blockValuesFollowTrains = follow;
        if (follow || old) {
            InstanceManager.getDefault(BlockValuesFollowTrains.class).setActive(follow);
        }
        firePropertyChange(BLOCK_VALUES_FOLLOW_TRAINS, old, follow);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainTrackingPreferences.class);
}
