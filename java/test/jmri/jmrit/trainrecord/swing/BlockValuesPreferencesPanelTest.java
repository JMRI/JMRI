package jmri.jmrit.trainrecord.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;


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
 * Tests for {@link BlockValuesPreferencesPanel}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BlockValuesPreferencesPanelTest extends PreferencesPanelTestBase<BlockValuesPreferencesPanel> {

    @TempDir
    File folder;

    private TrainTrackingPreferences preferences;

    /** A tab of its own, after the main one, under the same item. */
    @Test
    public void testATabOfTheTrainTrackingPreferences() {
        TrainTrackingPreferencesPanel main = ThreadingUtil.runOnGUIwithReturn(() -> new TrainTrackingPreferencesPanel());
        assertEquals(main.getPreferencesItem(), prefsPanel.getPreferencesItem());
        assertEquals(main.getPreferencesItemText(), prefsPanel.getPreferencesItemText());
        assertEquals("Block Values", prefsPanel.getTabbedPreferencesTitle());
        assertEquals(main.getClass().getName(), prefsPanel.getParentClassName(), "added after it");
    }

    @Test
    public void testBlockValuesFollowTrainsIsSaved() throws InitializationException {
        assertFalse(prefsPanel.isBlockValuesFollowTrains(), "off unless chosen");
        ThreadingUtil.runOnGUI(() -> prefsPanel.setBlockValuesFollowTrains(true));
        assertTrue(prefsPanel.isDirty());
        assertFalse(preferences.isBlockValuesFollowTrains(), "not until saved");
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        assertTrue(preferences.isBlockValuesFollowTrains());
        assertFalse(prefsPanel.isDirty());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertTrue(read.isBlockValuesFollowTrains(), "kept with the profile");
        ThreadingUtil.runOnGUI(() -> prefsPanel.setBlockValuesFollowTrains(false));
        ThreadingUtil.runOnGUI(prefsPanel::savePreferences);
        read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertFalse(read.isBlockValuesFollowTrains());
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
        prefsPanel = ThreadingUtil.runOnGUIwithReturn(() -> new BlockValuesPreferencesPanel());
    }

    @AfterEach
    @Override
    public void tearDown() {
        // turning this on makes the Block manager
        JUnitUtil.deregisterBlockManagerShutdownTask();
        super.tearDown();
    }
}
