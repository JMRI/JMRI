package jmri.jmrit.trainrecord;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.ShutDownManager;
import jmri.profile.Profile;
import jmri.spi.PreferencesManager;
import jmri.util.FileUtil;
import jmri.util.ThreadingUtil;
import jmri.util.prefs.AbstractPreferencesManager;
import jmri.util.prefs.InitializationException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.openide.util.lookup.ServiceProvider;

/**
 * Keeps what train tracking measures (see {@link TrainTrackingMeasurements})
 * between sessions, in {@code traintracking/measurements.json} in the
 * profile's user files, the folder train tracking keeps its data in.
 * <p>
 * At start-up, figures kept from earlier sessions are taken back; each joins
 * this session's once its Blocks are loaded with the same sensors. At shut
 * down, everything measured so far is kept, with any kept figure whose Blocks
 * weren't loaded this time, so a panel file not opened in one session loses
 * nothing. Nothing is written in a session in which train tracking measured
 * nothing and nothing was kept before.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = PreferencesManager.class)
public class TrainTrackingMeasurementsStore extends AbstractPreferencesManager {

    /** The name of the file, in the {@code traintracking} folder of the user files. */
    public static final String FILE_NAME = "measurements.json"; // NOI18N

    private Profile profile = null;
    private boolean registered = false;
    private final Runnable shutDown = this::saveOnLayout;

    /** {@inheritDoc} */
    @Override
    public void initialize(Profile profile) throws InitializationException {
        if (!isInitialized(profile)) {
            this.profile = profile;
            File f = file(profile);
            if (f.isFile()) {
                ThreadingUtil.runOnLayoutEventually(() -> {
                    TrainTrackingMeasurements m = InstanceManager.getDefault(TrainTrackingMeasurements.class);
                    load(m, f);
                    register();
                });
            } else if (InstanceManager.isInitialized(TrainTrackingMeasurements.class)) {
                // asked without making them: they are made when train tracking is first used
                register();
            }
            setInitialized(profile, true);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void savePreferences(Profile profile) {
        // kept at shut down; Save in the preferences window changes nothing here
    }

    /**
     * Train tracking's measurements have been made: keep them at shut down.
     * Called by {@link TrainTrackingMeasurements} when the InstanceManager
     * makes them, which is when train tracking is first used.
     */
    void measurementsMade() {
        if (profile != null) {
            register();
        }
    }

    private synchronized void register() {
        if (!registered) {
            registered = true;
            InstanceManager.getDefault(ShutDownManager.class).register(shutDown);
        }
    }

    private void saveOnLayout() {
        ThreadingUtil.runOnLayout(() -> {
            if (InstanceManager.isInitialized(TrainTrackingMeasurements.class)) {
                TrainTrackingMeasurements m = InstanceManager.getDefault(TrainTrackingMeasurements.class);
                File f = file(profile);
                if (!f.exists() && !m.toStored().path("figures").elements().hasNext()) { // NOI18N
                    return; // nothing measured, and nothing kept before
                }
                try {
                    save(m, f);
                } catch (IOException ex) {
                    log.error("Train tracking can't keep its measurements in {}: {}", f, ex.getMessage());
                }
            }
        });
    }

    /**
     * The file measurements are kept in.
     *
     * @param profile the profile, or null for the active one
     * @return the file
     */
    @Nonnull
    public static File file(@CheckForNull Profile profile) {
        String userFiles = profile == null ? FileUtil.getUserFilesPath() : FileUtil.getUserFilesPath(profile);
        return new File(new File(userFiles, "traintracking"), FILE_NAME); // NOI18N
    }

    /**
     * Keep everything measured, and every figure kept before whose Blocks
     * haven't been loaded, in a file. It is written whole to a file beside it,
     * then put in its place, so an interrupted write leaves the earlier file.
     *
     * @param measurements what was measured
     * @param f            the file
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    static void save(@Nonnull TrainTrackingMeasurements measurements, @Nonnull File f) throws IOException {
        File dir = f.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("can't make the folder " + dir);
        }
        File temp = new File(dir, f.getName() + ".new"); // NOI18N
        byte[] text = new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValueAsString(measurements.toStored()).getBytes(StandardCharsets.UTF_8);
        Files.write(temp.toPath(), text);
        Files.move(temp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Take back figures kept in a file. A file that can't be read is left as
     * it is and reported; train tracking then starts measuring afresh, and
     * the file is replaced at shut down.
     *
     * @param measurements where they go
     * @param f            the file
     * @return true if it was read
     */
    @InvokeOnLayoutThread
    static boolean load(@Nonnull TrainTrackingMeasurements measurements, @Nonnull File f) {
        try {
            JsonNode root = new ObjectMapper().readTree(f);
            if (root == null) {
                throw new IOException("empty");
            }
            measurements.restore(root);
            return true;
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("Train tracking can't read the measurements kept in {}, so starts afresh: {}", f,
                    ex.getMessage());
            return false;
        }
    }

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(TrainTrackingMeasurementsStore.class);
}
