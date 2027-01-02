package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeEvent;
import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.ShutDownManager;
import jmri.implementation.TrainTrackingPreferences;
import jmri.profile.Profile;
import jmri.spi.PreferencesManager;
import jmri.util.FileUtil;
import jmri.util.ThreadingUtil;
import jmri.util.prefs.AbstractPreferencesManager;
import jmri.util.prefs.InitializationException;

import org.openide.util.lookup.ServiceProvider;

/**
 * Records what train tracking is told in every session, while the Train
 * Tracking preference "Record every session" is on (off unless chosen).
 * <p>
 * Each session is recorded from start-up to a file of its own, named for the
 * date and time it started, in the {@code traintracking/recordings} folder of
 * the profile's user files. The {@value #KEPT} most recent are kept; older ones are deleted
 * when a new one starts. So when a problem is noticed, what led up to it is
 * already recorded, to be replayed with Tools &gt; Train Tracking &gt;
 * Diagnostics (see {@link TrainTrackingRecording}).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
@ServiceProvider(service = PreferencesManager.class)
public class TrainTrackingSessionRecorder extends AbstractPreferencesManager {

    /** How many session recordings are kept. */
    public static final int KEPT = 10;

    /** The start of each session recording's file name. */
    static final String PREFIX = "recording-"; // NOI18N

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"); // NOI18N

    private TrainTrackingRecording recording = null;
    private HeldTrackHistory heldTrack = null;
    private File file = null;
    private Profile profile = null;
    private final Runnable shutDown = this::stop;

    /** {@inheritDoc} */
    @Override
    public void initialize(Profile profile) throws InitializationException {
        if (!isInitialized(profile)) {
            this.profile = profile;
            TrainTrackingPreferences preferences = InstanceManager.getDefault(TrainTrackingPreferences.class);
            preferences.addPropertyChangeListener(TrainTrackingPreferences.RECORD_SESSIONS, this::preferenceChanged);
            if (preferences.isRecordSessions()) {
                ThreadingUtil.runOnLayoutEventually(this::start);
            }
            setInitialized(profile, true);
        }
    }

    /** {@inheritDoc} */
    @Override
    public Set<Class<? extends PreferencesManager>> getRequires() {
        Set<Class<? extends PreferencesManager>> requires = super.getRequires();
        requires.add(TrainTrackingPreferences.class);
        return requires;
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences(Profile profile) {
        // the preference itself is kept by TrainTrackingPreferences
    }

    private void preferenceChanged(PropertyChangeEvent e) {
        if (Boolean.TRUE.equals(e.getNewValue())) {
            ThreadingUtil.runOnLayoutEventually(this::start);
        } else {
            ThreadingUtil.runOnLayoutEventually(this::stop);
        }
    }

    /**
     * The folder session recordings are kept in.
     *
     * @param profile the profile, or null for the active one
     * @return the folder
     */
    @Nonnull
    public static File folder(@CheckForNull Profile profile) {
        return new File(new File(FileUtil.getUserFilesPath(profile), "traintracking"), "recordings"); // NOI18N
    }

    /**
     * Start recording this session, if it isn't already.
     */
    @InvokeOnLayoutThread
    void start() {
        if (recording != null) {
            return;
        }
        File dir = folder(profile);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            log.error("Train tracking can't record this session: can't make the folder {}", dir);
            return;
        }
        deleteOldest(dir, KEPT - 1);
        File f = new File(dir, PREFIX + LocalDateTime.now().format(NAME) + ".txt"); // NOI18N
        try {
            recording = new TrainTrackingRecording(f);
            file = f;
            InstanceManager.getDefault(ShutDownManager.class).register(shutDown);
            log.info("Train tracking is recording this session to {}", f);
        } catch (IOException ex) {
            log.error("Train tracking can't record this session to {}: {}", f, ex.getMessage());
            return;
        }
        File held = heldTrackFile(f);
        try {
            heldTrack = new HeldTrackHistory(held);
        } catch (IOException ex) {
            log.error("Train tracking can't record who holds track to {}: {}", held, ex.getMessage());
        }
    }

    /**
     * Stop recording this session, if it is being recorded.
     */
    @InvokeOnLayoutThread
    void stop() {
        if (recording != null) {
            recording.stop();
            recording = null;
            if (heldTrack != null) {
                heldTrack.stop();
                heldTrack = null;
            }
            InstanceManager.getDefault(ShutDownManager.class).deregister(shutDown);
        }
    }

    /**
     * @return the file this session is being recorded to, or null if it isn't
     */
    @CheckForNull
    @InvokeOnLayoutThread
    public File getFile() {
        return recording == null ? null : file;
    }

    /**
     * The most recent session recording, which may be the one being made.
     *
     * @param profile the profile, or null for the active one
     * @return the file, or null if there is none
     */
    @CheckForNull
    public static File newest(@CheckForNull Profile profile) {
        File[] files = recordings(folder(profile));
        // the names carry the start time
        return files.length == 0 ? null : Arrays.stream(files).max(Comparator.comparing(File::getName)).orElse(null);
    }

    /**
     * The file beside a session's recording that says who held which track.
     *
     * @param recording the recording
     * @return the file, which may not exist
     */
    @Nonnull
    static File heldTrackFile(@Nonnull File recording) {
        return new File(recording.getParentFile(), "held-track-" + recording.getName().substring(PREFIX.length())); // NOI18N
    }

    @Nonnull
    private static File[] recordings(@Nonnull File dir) {
        File[] files = dir.listFiles((d, n) -> n.startsWith(PREFIX) && n.endsWith(".txt")); // NOI18N
        return files == null ? new File[0] : files;
    }

    /**
     * Delete the oldest session recordings, leaving no more than a number.
     *
     * @param dir  the folder
     * @param keep how many to leave
     */
    static void deleteOldest(@Nonnull File dir, int keep) {
        File[] files = recordings(dir);
        if (files.length <= keep) {
            return;
        }
        // the names carry the start time, so they sort oldest first
        Arrays.sort(files, Comparator.comparing(File::getName));
        for (int i = 0; i < files.length - keep; i++) {
            if (!files[i].delete()) {
                log.warn("Old train tracking recording {} could not be deleted", files[i]);
            }
            File held = heldTrackFile(files[i]);
            if (held.exists() && !held.delete()) {
                log.warn("Old held track file {} could not be deleted", held);
            }
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainTrackingSessionRecorder.class);
}
