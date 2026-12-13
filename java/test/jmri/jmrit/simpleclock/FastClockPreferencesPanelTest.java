package jmri.jmrit.simpleclock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.profile.NullProfile;
import jmri.profile.ProfileManager;
import jmri.swing.PreferencesPanelTestBase;
import jmri.time.TimePreferences;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.prefs.InitializationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link FastClockPreferencesPanel}. */
public class FastClockPreferencesPanelTest extends PreferencesPanelTestBase<FastClockPreferencesPanel> {

    @TempDir
    File folder;

    private TimePreferences preferences;

    @Test
    public void testShowsThePreferences() {
        preferences.setStartClockOption(Timebase.LCD_CLOCK);
        preferences.setShowStopButton(true);
        preferences.setUse12HourDisplay(true);
        FastClockPreferencesPanel panel = ThreadingUtil.runOnGUIwithReturn(() -> new FastClockPreferencesPanel());
        assertEquals(Timebase.LCD_CLOCK, panel.getStartClockOption());
        assertTrue(panel.isShowStopButton());
        assertTrue(panel.isUse12HourDisplay());
        assertFalse(panel.isDirty());
    }

    @Test
    public void testFollowsChangesFromSetupFastClock() {
        ThreadingUtil.runOnGUI(() -> {
            preferences.setStartClockOption(Timebase.NIXIE_CLOCK);
            preferences.setShowStopButton(true);
            preferences.setUse12HourDisplay(true);
        });
        assertEquals(Timebase.NIXIE_CLOCK, prefsPanel.getStartClockOption());
        assertTrue(prefsPanel.isShowStopButton());
        assertTrue(prefsPanel.isUse12HourDisplay());
        assertFalse(prefsPanel.isDirty(), "a later save must not restore the old values");
    }

    @Test
    public void testChangesAreSaved() throws InitializationException {
        ThreadingUtil.runOnGUI(() -> {
            prefsPanel.setStartClockOption(Timebase.PRAGOTRON_CLOCK);
            prefsPanel.setShowStopButton(true);
            prefsPanel.setUse12HourDisplay(true);
        });
        assertTrue(prefsPanel.isDirty());
        assertFalse(preferences.isShowStopButton(), "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertFalse(prefsPanel.isDirty());
        TimePreferences read = new TimePreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertEquals(Timebase.PRAGOTRON_CLOCK, read.getStartClockOption(), "kept with the profile");
        assertTrue(read.isShowStopButton(), "kept with the profile");
        assertTrue(read.isUse12HourDisplay(), "kept with the profile");
    }

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        try {
            JUnitUtil.resetProfileManager(new NullProfile(folder));
        } catch (IOException e) {
            throw new IllegalStateException("no profile", e);
        }
        preferences = new TimePreferences();
        InstanceManager.setDefault(TimePreferences.class, preferences);
        prefsPanel = ThreadingUtil.runOnGUIwithReturn(() -> new FastClockPreferencesPanel());
    }
}
