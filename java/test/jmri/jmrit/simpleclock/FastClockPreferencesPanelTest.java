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
        preferences.setIgnoreOldFileSettings(true);
        preferences.setStoreStates(true);
        preferences.setStoreStatesOnQuit(false);
        preferences.setStoreStatesRegularly(true);
        preferences.setStoreStatesMinutes(30);
        FastClockPreferencesPanel panel = ThreadingUtil.runOnGUIwithReturn(() -> new FastClockPreferencesPanel());
        assertEquals(Timebase.LCD_CLOCK, panel.getStartClockOption());
        assertTrue(panel.isShowStopButton());
        assertTrue(panel.isUse12HourDisplay());
        assertTrue(panel.isIgnoreOldFileSettings());
        assertTrue(panel.isStoreStates());
        assertFalse(panel.isStoreStatesOnQuit());
        assertTrue(panel.isStoreStatesRegularly());
        assertEquals(30, panel.getStoreStatesMinutes());
        assertFalse(panel.isDirty());
    }

    @Test
    public void testFollowsChangesFromSetupFastClock() {
        ThreadingUtil.runOnGUI(() -> {
            preferences.setStartClockOption(Timebase.NIXIE_CLOCK);
            preferences.setShowStopButton(true);
            preferences.setUse12HourDisplay(true);
            preferences.setIgnoreOldFileSettings(true);
            preferences.setStoreStates(true);
            preferences.setStoreStatesOnQuit(false);
            preferences.setStoreStatesRegularly(true);
            preferences.setStoreStatesMinutes(30);
        });
        assertEquals(Timebase.NIXIE_CLOCK, prefsPanel.getStartClockOption());
        assertTrue(prefsPanel.isShowStopButton());
        assertTrue(prefsPanel.isUse12HourDisplay());
        assertTrue(prefsPanel.isIgnoreOldFileSettings());
        assertTrue(prefsPanel.isStoreStates());
        assertFalse(prefsPanel.isStoreStatesOnQuit());
        assertTrue(prefsPanel.isStoreStatesRegularly());
        assertEquals(30, prefsPanel.getStoreStatesMinutes());
        assertFalse(prefsPanel.isDirty(), "a later save must not restore the old values");
    }

    @Test
    public void testChangesAreSaved() throws InitializationException {
        ThreadingUtil.runOnGUI(() -> {
            prefsPanel.setStartClockOption(Timebase.PRAGOTRON_CLOCK);
            prefsPanel.setShowStopButton(true);
            prefsPanel.setUse12HourDisplay(true);
            prefsPanel.setIgnoreOldFileSettings(true);
            prefsPanel.setStoreStates(true);
            prefsPanel.setStoreStatesOnQuit(false);
            prefsPanel.setStoreStatesRegularly(true);
            prefsPanel.setStoreStatesMinutes(30);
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
        assertTrue(read.isIgnoreOldFileSettings(), "kept with the profile");
        assertTrue(read.isStoreStates(), "kept with the profile");
        assertFalse(read.isStoreStatesOnQuit(), "kept with the profile");
        assertTrue(read.isStoreStatesRegularly(), "kept with the profile");
        assertEquals(30, read.getStoreStatesMinutes(), "kept with the profile");
    }

    @Test
    public void testIgnoreOldFileSettingsMakesThePanelDirty() {
        ThreadingUtil.runOnGUI(() -> prefsPanel.setIgnoreOldFileSettings(true));
        assertTrue(prefsPanel.isDirty());
    }

    @Test
    public void testEachStoreOptionMakesThePanelDirty() {
        ThreadingUtil.runOnGUI(() -> {
            prefsPanel.setStoreStates(true);
            assertTrue(prefsPanel.isDirty(), "separate file");
            prefsPanel.setStoreStates(false);
            prefsPanel.setStoreStatesOnQuit(false);
            assertTrue(prefsPanel.isDirty(), "on quit");
            prefsPanel.setStoreStatesOnQuit(true);
            prefsPanel.setStoreStatesRegularly(true);
            assertTrue(prefsPanel.isDirty(), "regularly");
            prefsPanel.setStoreStatesRegularly(false);
            prefsPanel.setStoreStatesMinutes(6);
            assertTrue(prefsPanel.isDirty(), "minutes");
            prefsPanel.setStoreStatesMinutes(5);
            assertFalse(prefsPanel.isDirty(), "all as before");
        });
    }

    @Test
    public void testSubOptionsFollowTheMainOption() {
        ThreadingUtil.runOnGUI(() -> {
            prefsPanel.setStoreStates(false);
            prefsPanel.setStoreStatesRegularly(true);
            assertFalse(prefsPanel.storeStatesOnQuitBox.isEnabled(), "off: on quit");
            assertFalse(prefsPanel.storeStatesRegularlyBox.isEnabled(), "off: regularly");
            assertFalse(prefsPanel.storeStatesMinutesSpinner.isEnabled(), "off: minutes");
            prefsPanel.setStoreStates(true);
            assertTrue(prefsPanel.storeStatesOnQuitBox.isEnabled(), "on: on quit");
            assertTrue(prefsPanel.storeStatesRegularlyBox.isEnabled(), "on: regularly");
            assertTrue(prefsPanel.storeStatesMinutesSpinner.isEnabled(), "on: minutes");
            prefsPanel.setStoreStatesRegularly(false);
            assertTrue(prefsPanel.storeStatesOnQuitBox.isEnabled(), "not regularly: on quit");
            assertFalse(prefsPanel.storeStatesMinutesSpinner.isEnabled(), "not regularly: minutes");
        });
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
