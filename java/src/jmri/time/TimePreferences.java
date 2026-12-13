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
 * These settings are about how JMRI shows the time. They do not belong to one
 * time provider, so the panel file does not store them.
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

    private boolean use12HourDisplay = false;
    private boolean showStopButton = false;
    private int startClockOption = Timebase.NONE;

    /** {@inheritDoc} */
    @Override
    public void initialize(Profile profile) throws InitializationException {
        if (!isInitialized(profile)) {
            Preferences preferences = ProfileUtils.getPreferences(profile, getClass(), true);
            use12HourDisplay = preferences.getBoolean(USE_12_HOUR_DISPLAY, false);
            showStopButton = preferences.getBoolean(SHOW_STOP_BUTTON, false);
            startClockOption = preferences.getInt(START_CLOCK_OPTION, Timebase.NONE);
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
     * Get the clock window that opens one time, when JMRI loads a panel file.
     *
     * @return the window, for example {@link Timebase#NIXIE_CLOCK}, or
     *         {@link Timebase#NONE}
     */
    public int getStartClockOption() {
        return startClockOption;
    }

    /**
     * Set the clock window that opens one time, when JMRI loads a panel file.
     *
     * @param option the window, for example {@link Timebase#NIXIE_CLOCK}, or
     *               {@link Timebase#NONE}
     */
    public void setStartClockOption(int option) {
        int old = startClockOption;
        startClockOption = option;
        firePropertyChange(START_CLOCK_OPTION, old, option);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TimePreferences.class);
}
