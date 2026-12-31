package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.io.File;
import java.io.IOException;

import javax.swing.JSpinner;

import jmri.InstanceManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.profile.NullProfile;
import jmri.profile.ProfileManager;
import jmri.swing.PreferencesPanelTestBase;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.prefs.InitializationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link TrainTrackingPreferencesPanel}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingPreferencesPanelTest extends PreferencesPanelTestBase<TrainTrackingPreferencesPanel> {

    @TempDir
    File folder;

    private TrainTrackingPreferences preferences;

    @Test
    public void testShowsTheStoppingTime() {
        preferences.setStoppingTime(50);
        preferences.setArrivalAllowance(1.8);
        TrainTrackingPreferencesPanel panel = ThreadingUtil.runOnGUIwithReturn(() -> new TrainTrackingPreferencesPanel());
        assertEquals(50, panel.getStoppingTime());
        assertEquals(1.8, panel.getArrivalAllowance());
        assertFalse(panel.isDirty());
    }

    @Test
    public void testChangedTimeIsSaved() throws InitializationException {
        ThreadingUtil.runOnGUI(() -> prefsPanel.setStoppingTime(90));
        assertTrue(prefsPanel.isDirty());
        assertEquals(TrainTrackingPreferences.DEFAULT_STOPPING_TIME, preferences.getStoppingTime(), "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertEquals(90, preferences.getStoppingTime());
        assertFalse(prefsPanel.isDirty());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertEquals(90, read.getStoppingTime(), "kept with the profile");
    }

    @Test
    public void testChangedArrivalAllowanceIsSaved() throws InitializationException {
        ThreadingUtil.runOnGUI(() -> prefsPanel.setArrivalAllowance(2.5));
        assertTrue(prefsPanel.isDirty());
        assertEquals(TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE, preferences.getArrivalAllowance(),
                "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertEquals(2.5, preferences.getArrivalAllowance());
        assertFalse(prefsPanel.isDirty());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertEquals(2.5, read.getArrivalAllowance(), "kept with the profile");
    }

    @Test
    public void testManualTrainsHoldTrackIsSaved() throws InitializationException {
        assertFalse(prefsPanel.isManualTrainsHoldTrack(), "off unless chosen");
        ThreadingUtil.runOnGUI(() -> prefsPanel.setManualTrainsHoldTrack(true));
        assertTrue(prefsPanel.isDirty());
        assertFalse(preferences.isManualTrainsHoldTrack(), "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertTrue(preferences.isManualTrainsHoldTrack());
        assertFalse(prefsPanel.isDirty());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertTrue(read.isManualTrainsHoldTrack(), "kept with the profile");
        read.setManualTrainsHoldTrack(false);
        ThreadingUtil.runOnGUI(() -> prefsPanel.setManualTrainsHoldTrack(false));
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertFalse(preferences.isManualTrainsHoldTrack());
    }

    @Test
    public void testRecordSessionsIsSaved() throws InitializationException {
        assertFalse(prefsPanel.isRecordSessions(), "off unless chosen");
        ThreadingUtil.runOnGUI(() -> prefsPanel.setRecordSessions(true));
        assertTrue(prefsPanel.isDirty());
        assertFalse(preferences.isRecordSessions(), "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertTrue(preferences.isRecordSessions());
        assertFalse(prefsPanel.isDirty());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertTrue(read.isRecordSessions(), "kept with the profile");
    }

    /** A translation can be much longer than the English, and wraps rather than running off the window. */
    @Test
    public void testLongTranslationWraps() {
        ThreadingUtil.runOnGUI(() -> {
            Dimension one = TrainTrackingPreferencesPanel.setting("Short", new JSpinner(), "s", "").getPreferredSize();
            Dimension many = TrainTrackingPreferencesPanel.setting("Wie viel Zeit ein Zug ".repeat(20), new JSpinner(),
                    "s", "").getPreferredSize();
            assertTrue(many.width < 700, "wraps, but is " + many.width + " wide");
            assertTrue(many.height > one.height, "onto more lines");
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
        preferences = new TrainTrackingPreferences();
        InstanceManager.setDefault(TrainTrackingPreferences.class, preferences);
        prefsPanel = ThreadingUtil.runOnGUIwithReturn(() -> new TrainTrackingPreferencesPanel());
    }

    @AfterEach
    @Override
    public void tearDown() {
        // turning manual trains holding track on makes the Block manager
        JUnitUtil.deregisterBlockManagerShutdownTask();
        super.tearDown();
    }
}
