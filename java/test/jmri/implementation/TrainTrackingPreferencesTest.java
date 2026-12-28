package jmri.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import jmri.profile.NullProfile;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.util.JUnitUtil;
import jmri.util.prefs.InitializationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link TrainTrackingPreferences}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingPreferencesTest {

    @Test
    public void testDefault() {
        assertEquals(30, new TrainTrackingPreferences().getStoppingTime());
        assertEquals(1.5, new TrainTrackingPreferences().getArrivalAllowance());
    }

    @Test
    public void testAlarmSensorSavedWithTheProfile(@TempDir File folder) throws IOException, InitializationException {
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        assertEquals("", p.getAlarmSensor(), "none unless chosen");
        JUnitUtil.resetProfileManager(new NullProfile(folder));
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        p.setAlarmSensor("ISBELL");
        p.savePreferences(profile);
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(profile);
        assertEquals("ISBELL", read.getAlarmSensor());
        read.setAlarmSensor(null);
        read.savePreferences(profile);
        TrainTrackingPreferences none = new TrainTrackingPreferences();
        none.initialize(profile);
        assertEquals("", none.getAlarmSensor());
    }

    @Test
    public void testArrivalAllowanceKeptWithinItsLimits() {
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        List<Object> changes = new ArrayList<>();
        p.addPropertyChangeListener(TrainTrackingPreferences.ARRIVAL_ALLOWANCE, e -> changes.add(e.getNewValue()));
        p.setArrivalAllowance(2.5);
        assertEquals(2.5, p.getArrivalAllowance());
        p.setArrivalAllowance(0.5);
        assertEquals(TrainTrackingPreferences.MIN_ARRIVAL_ALLOWANCE, p.getArrivalAllowance(), "never faster than the profile");
        p.setArrivalAllowance(50);
        assertEquals(TrainTrackingPreferences.MAX_ARRIVAL_ALLOWANCE, p.getArrivalAllowance(), "no more than the most");
        p.setArrivalAllowance(Double.NaN);
        assertEquals(TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE, p.getArrivalAllowance(), "not a number");
        assertEquals(List.of(2.5, TrainTrackingPreferences.MIN_ARRIVAL_ALLOWANCE,
                TrainTrackingPreferences.MAX_ARRIVAL_ALLOWANCE, TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE),
                changes);
    }

    @Test
    public void testKeptWithinItsLimits() {
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        List<Object> changes = new ArrayList<>();
        p.addPropertyChangeListener(TrainTrackingPreferences.STOPPING_TIME, e -> changes.add(e.getNewValue()));
        p.setStoppingTime(45);
        assertEquals(45, p.getStoppingTime());
        p.setStoppingTime(0);
        assertEquals(TrainTrackingPreferences.MIN_STOPPING_TIME, p.getStoppingTime(), "no shorter than the least");
        p.setStoppingTime(10_000);
        assertEquals(TrainTrackingPreferences.MAX_STOPPING_TIME, p.getStoppingTime(), "no longer than the most");
        assertEquals(List.of(45, TrainTrackingPreferences.MIN_STOPPING_TIME, TrainTrackingPreferences.MAX_STOPPING_TIME),
                changes);
    }

    @Test
    public void testSavedWithTheProfile() throws InitializationException {
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        TrainTrackingPreferences saved = new TrainTrackingPreferences();
        saved.setStoppingTime(75);
        saved.setArrivalAllowance(2.2);
        saved.savePreferences(profile);
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(profile);
        assertEquals(75, read.getStoppingTime());
        assertEquals(2.2, read.getArrivalAllowance());
    }

    @Test
    public void testRecordSessionsOffUnlessChosenAndSaved() throws InitializationException {
        TrainTrackingPreferences p = new TrainTrackingPreferences();
        assertFalse(p.isRecordSessions(), "off unless chosen");
        List<Object> changes = new ArrayList<>();
        p.addPropertyChangeListener(TrainTrackingPreferences.RECORD_SESSIONS, e -> changes.add(e.getNewValue()));
        p.setRecordSessions(true);
        assertEquals(List.of(true), changes);
        p.savePreferences(ProfileManager.getDefault().getActiveProfile());
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertTrue(read.isRecordSessions(), "kept with the profile");
    }

    @Test
    public void testNothingSavedGivesTheDefault() throws InitializationException {
        TrainTrackingPreferences read = new TrainTrackingPreferences();
        read.initialize(ProfileManager.getDefault().getActiveProfile());
        assertEquals(TrainTrackingPreferences.DEFAULT_STOPPING_TIME, read.getStoppingTime());
        assertEquals(TrainTrackingPreferences.DEFAULT_ARRIVAL_ALLOWANCE, read.getArrivalAllowance());
        assertFalse(read.isRecordSessions());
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
