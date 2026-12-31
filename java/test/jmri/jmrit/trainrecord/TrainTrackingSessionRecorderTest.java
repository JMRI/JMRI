package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import jmri.InstanceManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.profile.NullProfile;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.util.FileUtil;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.prefs.InitializationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link TrainTrackingSessionRecorder}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainTrackingSessionRecorderTest {

    @TempDir
    File dir;

    private TrainTrackingPreferences preferences;
    private TrainTrackingSessionRecorder recorder;
    private Profile profile;

    private File[] recordings() {
        File[] files = TrainTrackingSessionRecorder.folder(profile).listFiles();
        return files == null ? new File[0] : files;
    }

    private File file() {
        return ThreadingUtil.runOnGUIwithReturn(recorder::getFile);
    }

    @Test
    public void testOffUnlessChosen() throws InitializationException {
        recorder.initialize(profile);
        ThreadingUtil.runOnGUI(() -> { }); // start, were it chosen, runs on the layout thread before this
        assertNull(file(), "no session recorded");
        assertEquals(0, recordings().length);
    }

    @Test
    public void testRecordsTheSessionAndKeepsTheMostRecent() throws InitializationException, IOException {
        File folder = TrainTrackingSessionRecorder.folder(profile);
        assertTrue(folder.mkdirs());
        for (int i = 10; i < 22; i++) { // 12 older sessions
            Files.write(new File(folder, "recording-20260101-0000" + i + ".txt").toPath(),
                    List.of(TrainTrackingRecording.HEADER), StandardCharsets.UTF_8);
        }
        File other = new File(folder, "notes.txt"); // not a session recording: left alone
        Files.write(other.toPath(), List.of("mine"), StandardCharsets.UTF_8);
        preferences.setRecordSessions(true);

        recorder.initialize(profile);
        JUnitUtil.waitFor(() -> file() != null, "recording this session");
        File session = file();
        assertTrue(session.getName().startsWith(TrainTrackingSessionRecorder.PREFIX), session.getName());
        assertEquals(TrainTrackingRecording.HEADER,
                Files.readAllLines(session.toPath(), StandardCharsets.UTF_8).get(0));
        List<String> names = Arrays.stream(recordings()).map(File::getName).sorted().collect(
                java.util.stream.Collectors.toList());
        assertTrue(names.remove(TrainTrackingSessionRecorder.heldTrackFile(session).getName()), "who held track: " + names);
        assertEquals(TrainTrackingSessionRecorder.KEPT + 1, names.size(), "the 10 most recent, and the notes: " + names);
        assertFalse(names.contains("recording-20260101-000012.txt"), "the oldest deleted: " + names);
        assertTrue(names.contains("recording-20260101-000013.txt"), "the most recent kept: " + names);
        assertTrue(other.exists(), "other files left alone");
        assertEquals(session, TrainTrackingSessionRecorder.newest(profile), "the newest is this session's");
    }

    @Test
    public void testStartsAndStopsWhenThePreferenceChanges() throws InitializationException, IOException {
        recorder.initialize(profile);
        preferences.setRecordSessions(true);
        JUnitUtil.waitFor(() -> file() != null, "recording once chosen");
        File first = file();
        preferences.setRecordSessions(false);
        JUnitUtil.waitFor(() -> file() == null, "stopped once not chosen");
        assertTrue(first.exists(), "the recording is kept");
        long length = first.length();
        assertTrue(length > 0, "with its header");
        ThreadingUtil.runOnGUI(() -> InstanceManager.getDefault(jmri.TurnoutManager.class).provideTurnout("IT9"));
        assertEquals(length, first.length(), "nothing more is written once stopped");
    }

    @Test
    public void testNewestWithNone() {
        assertNull(TrainTrackingSessionRecorder.newest(profile));
    }

    @Test
    public void testDeleteOldest() throws IOException {
        for (int i = 1; i <= 3; i++) {
            Files.write(new File(dir, "recording-2026010" + i + "-000000.txt").toPath(), List.of("x"),
                    StandardCharsets.UTF_8);
        }
        Files.write(new File(dir, "held-track-20260101-000000.txt").toPath(), List.of("x"), StandardCharsets.UTF_8);
        TrainTrackingSessionRecorder.deleteOldest(dir, 1);
        assertFalse(new File(dir, "held-track-20260101-000000.txt").exists(), "deleted with its recording");
        File[] left = dir.listFiles((d, n) -> n.startsWith("recording-"));
        assertNotNull(left);
        assertEquals(1, left.length);
        assertEquals("recording-20260103-000000.txt", left[0].getName());
        assertNotEquals(0, left[0].length());
    }

    @Test
    public void keptInTheUserFilesFolder(@TempDir File userFiles) {
        JUnitUtil.initRosterConfigManager(); // setting the user files path tells the roster
        String before = FileUtil.getUserFilesPath(profile);
        try {
            FileUtil.setUserFilesPath(profile, userFiles.getPath() + File.separator);
            assertEquals(new File(new File(userFiles, "traintracking"), "recordings"),
                    TrainTrackingSessionRecorder.folder(profile));
        } finally {
            FileUtil.setUserFilesPath(profile, before);
        }
    }

    @BeforeEach
    public void setUp() throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile(dir));
        JUnitUtil.initInternalTurnoutManager();
        JUnitUtil.initInternalSensorManager();
        profile = ProfileManager.getDefault().getActiveProfile();
        preferences = new TrainTrackingPreferences();
        InstanceManager.setDefault(TrainTrackingPreferences.class, preferences);
        recorder = new TrainTrackingSessionRecorder();
    }

    @AfterEach
    public void tearDown() {
        ThreadingUtil.runOnGUI(recorder::stop);
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
