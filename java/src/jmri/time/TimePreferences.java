package jmri.time;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

import jmri.InstanceManagerAutoDefault;
import jmri.Timebase;
import jmri.profile.Profile;
import jmri.profile.ProfileUtils;
import jmri.spi.PreferencesManager;
import jmri.util.prefs.AbstractPreferencesManager;
import jmri.util.prefs.InitializationException;

import org.openide.util.lookup.ServiceProvider;

/**
 * The fast clock preferences, kept with the profile.
 * <p>
 * These settings are about how the time is shown, and when the state of the time
 * providers is stored in a separate file. They do not belong to one time
 * provider, so the panel file does not store them.
 *
 * @since 5.19.2
 */
@ServiceProvider(service = PreferencesManager.class)
public class TimePreferences extends AbstractPreferencesManager implements InstanceManagerAutoDefault {

    /** The name of the 12-hour display property and preference. */
    public static final String USE_12_HOUR_DISPLAY = "use12HourDisplay"; // NOI18N
    /** The name of the Run/Pause button property and preference. */
    public static final String SHOW_STOP_BUTTON = "showStopButton"; // NOI18N
    /** The name of the clock window property and preference. */
    public static final String START_CLOCK_OPTION = "startClockOption"; // NOI18N

    /** The name of the property and preference to ignore the settings in older files. */
    public static final String IGNORE_OLD_FILE_SETTINGS = "ignoreOldFileSettings"; // NOI18N

    /** The name of the property and preference to store the states in a separate file. */
    public static final String STORE_STATES = "storeStates"; // NOI18N
    /** The name of the property and preference to store the states on quit. */
    public static final String STORE_STATES_ON_QUIT = "storeStatesOnQuit"; // NOI18N
    /** The name of the property and preference to store the states regularly. */
    public static final String STORE_STATES_REGULARLY = "storeStatesRegularly"; // NOI18N
    /** The name of the property and preference for the minutes between stores. */
    public static final String STORE_STATES_MINUTES = "storeStatesMinutes"; // NOI18N

    /** The minimum number of minutes between stores. */
    public static final int MIN_STORE_STATES_MINUTES = 1;
    /** The maximum number of minutes between stores, one day. */
    public static final int MAX_STORE_STATES_MINUTES = 1440;

    private static final int DEFAULT_STORE_STATES_MINUTES = 5;

    private boolean use12HourDisplay = false;
    private boolean showStopButton = false;
    private int startClockOption = Timebase.NONE;
    private boolean ignoreOldFileSettings = false;
    private boolean storeStates = false;
    private boolean storeStatesOnQuit = true;
    private boolean storeStatesRegularly = false;
    private int storeStatesMinutes = DEFAULT_STORE_STATES_MINUTES;

    /** {@inheritDoc} */
    @Override
    public void initialize(Profile profile) throws InitializationException {
        if (!isInitialized(profile)) {
            Preferences preferences = ProfileUtils.getPreferences(profile, getClass(), true);
            use12HourDisplay = preferences.getBoolean(USE_12_HOUR_DISPLAY, false);
            showStopButton = preferences.getBoolean(SHOW_STOP_BUTTON, false);
            startClockOption = preferences.getInt(START_CLOCK_OPTION, Timebase.NONE);
            ignoreOldFileSettings = preferences.getBoolean(IGNORE_OLD_FILE_SETTINGS, false);
            storeStates = preferences.getBoolean(STORE_STATES, false);
            storeStatesOnQuit = preferences.getBoolean(STORE_STATES_ON_QUIT, true);
            storeStatesRegularly = preferences.getBoolean(STORE_STATES_REGULARLY, false);
            int minutes = preferences.getInt(STORE_STATES_MINUTES, DEFAULT_STORE_STATES_MINUTES);
            storeStatesMinutes = isMinutesInRange(minutes) ? minutes : DEFAULT_STORE_STATES_MINUTES;
            setInitialized(profile, true);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences(Profile profile) {
        Preferences preferences = ProfileUtils.getPreferences(profile, getClass(), true);
        preferences.putBoolean(USE_12_HOUR_DISPLAY, use12HourDisplay);
        preferences.putBoolean(SHOW_STOP_BUTTON, showStopButton);
        preferences.putInt(START_CLOCK_OPTION, startClockOption);
        preferences.putBoolean(IGNORE_OLD_FILE_SETTINGS, ignoreOldFileSettings);
        preferences.putBoolean(STORE_STATES, storeStates);
        preferences.putBoolean(STORE_STATES_ON_QUIT, storeStatesOnQuit);
        preferences.putBoolean(STORE_STATES_REGULARLY, storeStatesRegularly);
        preferences.putInt(STORE_STATES_MINUTES, storeStatesMinutes);
        try {
            preferences.sync();
        } catch (BackingStoreException ex) {
            log.error("Unable to save the fast clock preferences.", ex);
        }
    }

    /**
     * Get if hardware clocks show a 12-hour time.
     *
     * @return true for a 12-hour display, false for a 24-hour display
     */
    public boolean isUse12HourDisplay() {
        return use12HourDisplay;
    }

    /**
     * Set if hardware clocks show a 12-hour time.
     *
     * @param use true for a 12-hour display, false for a 24-hour display
     */
    public void setUse12HourDisplay(boolean use) {
        boolean old = use12HourDisplay;
        use12HourDisplay = use;
        firePropertyChange(USE_12_HOUR_DISPLAY, old, use);
    }

    /**
     * Get if the clock windows have a Run/Pause button.
     *
     * @return true if the button shows
     */
    public boolean isShowStopButton() {
        return showStopButton;
    }

    /**
     * Set if the clock windows have a Run/Pause button.
     *
     * @param show true to show the button
     */
    public void setShowStopButton(boolean show) {
        boolean old = showStopButton;
        showStopButton = show;
        firePropertyChange(SHOW_STOP_BUTTON, old, show);
    }

    /**
     * Get the clock window that opens one time, when a panel file loads.
     *
     * @return the window, for example {@link Timebase#NIXIE_CLOCK}, or
     *         {@link Timebase#NONE}
     */
    public int getStartClockOption() {
        return startClockOption;
    }

    /**
     * Set the clock window that opens one time, when a panel file loads.
     *
     * @param option the window, for example {@link Timebase#NIXIE_CLOCK}, or
     *               {@link Timebase#NONE}
     */
    public void setStartClockOption(int option) {
        int old = startClockOption;
        startClockOption = option;
        firePropertyChange(START_CLOCK_OPTION, old, option);
    }

    /**
     * Get if the display settings in older panel files are ignored. If false, an
     * older panel file sets the 12-hour display, the Run/Pause button and the
     * clock window in these preferences when it loads.
     *
     * @return true to ignore the settings
     */
    public boolean isIgnoreOldFileSettings() {
        return ignoreOldFileSettings;
    }

    /**
     * Set if the display settings in older panel files are ignored.
     *
     * @param ignore true to ignore the settings
     */
    public void setIgnoreOldFileSettings(boolean ignore) {
        boolean old = ignoreOldFileSettings;
        ignoreOldFileSettings = ignore;
        firePropertyChange(IGNORE_OLD_FILE_SETTINGS, old, ignore);
    }

    /**
     * Get if the state of the time providers is stored in a separate file, and
     * restored when the first panel file loads.
     *
     * @return true if there is a separate file
     */
    public boolean isStoreStates() {
        return storeStates;
    }

    /**
     * Set if the state of the time providers is stored in a separate file, and
     * restored when the first panel file loads.
     *
     * @param store true for a separate file
     */
    public void setStoreStates(boolean store) {
        boolean old = storeStates;
        storeStates = store;
        firePropertyChange(STORE_STATES, old, store);
    }

    /**
     * Get if the separate file is stored when JMRI quits.
     * This has no effect if {@link #isStoreStates()} is false.
     *
     * @return true to store on quit
     */
    public boolean isStoreStatesOnQuit() {
        return storeStatesOnQuit;
    }

    /**
     * Set if the separate file is stored when JMRI quits.
     *
     * @param store true to store on quit
     */
    public void setStoreStatesOnQuit(boolean store) {
        boolean old = storeStatesOnQuit;
        storeStatesOnQuit = store;
        firePropertyChange(STORE_STATES_ON_QUIT, old, store);
    }

    /**
     * Get if the separate file is stored regularly.
     * This has no effect if {@link #isStoreStates()} is false.
     *
     * @return true to store regularly
     */
    public boolean isStoreStatesRegularly() {
        return storeStatesRegularly;
    }

    /**
     * Set if the separate file is stored regularly.
     *
     * @param store true to store regularly
     */
    public void setStoreStatesRegularly(boolean store) {
        boolean old = storeStatesRegularly;
        storeStatesRegularly = store;
        firePropertyChange(STORE_STATES_REGULARLY, old, store);
    }

    /**
     * Get the time between regular stores.
     *
     * @return the time in minutes
     */
    public int getStoreStatesMinutes() {
        return storeStatesMinutes;
    }

    /**
     * Set the time between regular stores.
     *
     * @param minutes the time in minutes, from {@link #MIN_STORE_STATES_MINUTES}
     *                to {@link #MAX_STORE_STATES_MINUTES}
     * @throws IllegalArgumentException if the time is out of range
     */
    public void setStoreStatesMinutes(int minutes) {
        if (!isMinutesInRange(minutes)) {
            throw new IllegalArgumentException("Minutes between stores is out of range: " + minutes);
        }
        int old = storeStatesMinutes;
        storeStatesMinutes = minutes;
        firePropertyChange(STORE_STATES_MINUTES, old, minutes);
    }

    private static boolean isMinutesInRange(int minutes) {
        return minutes >= MIN_STORE_STATES_MINUTES && minutes <= MAX_STORE_STATES_MINUTES;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TimePreferences.class);
}
