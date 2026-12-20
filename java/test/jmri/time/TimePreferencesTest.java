package jmri.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.Timebase;
import jmri.profile.NullProfile;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.profile.ProfileUtils;
import jmri.util.JUnitUtil;
import jmri.util.prefs.InitializationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link TimePreferences}. */
public class TimePreferencesTest {

    @Test
    public void testNothingSavedGivesTheDefaults() throws InitializationException {
        TimePreferences read = new TimePreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertFalse(read.isUse12HourDisplay());
        assertFalse(read.isShowStopButton());
        assertEquals(Timebase.NONE, read.getStartClockOption());
        assertFalse(read.isIgnoreOldFileSettings());
        assertFalse(read.isStoreStates());
        assertTrue(read.isStoreStatesOnQuit());
        assertFalse(read.isStoreStatesRegularly());
        assertEquals(5, read.getStoreStatesMinutes());
    }

    @Test
    public void testSavedWithTheProfile() throws InitializationException {
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        TimePreferences saved = new TimePreferences();
        saved.setUse12HourDisplay(true);
        saved.setShowStopButton(true);
        saved.setStartClockOption(Timebase.ANALOG_CLOCK);
        saved.setIgnoreOldFileSettings(true);
        saved.setStoreStates(true);
        saved.setStoreStatesOnQuit(false);
        saved.setStoreStatesRegularly(true);
        saved.setStoreStatesMinutes(30);
        saved.savePreferences(profile);
        TimePreferences read = new TimePreferences();
        read.initialize(profile);
        assertTrue(read.isUse12HourDisplay());
        assertTrue(read.isShowStopButton());
        assertEquals(Timebase.ANALOG_CLOCK, read.getStartClockOption());
        assertTrue(read.isIgnoreOldFileSettings());
        assertTrue(read.isStoreStates());
        assertFalse(read.isStoreStatesOnQuit());
        assertTrue(read.isStoreStatesRegularly());
        assertEquals(30, read.getStoreStatesMinutes());
    }

    @Test
    public void testMinutesOutOfRange() throws InitializationException {
        TimePreferences preferences = new TimePreferences();
        assertThrows(IllegalArgumentException.class, () -> preferences.setStoreStatesMinutes(0));
        assertThrows(IllegalArgumentException.class, () -> preferences.setStoreStatesMinutes(1441));
        assertEquals(5, preferences.getStoreStatesMinutes(), "unchanged");

        // a hand-edited profile
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        ProfileUtils.getPreferences(profile, TimePreferences.class, true)
                .putInt(TimePreferences.STORE_STATES_MINUTES, 0);
        preferences.initialize(profile);
        assertEquals(5, preferences.getStoreStatesMinutes(), "default");
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(folder));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
