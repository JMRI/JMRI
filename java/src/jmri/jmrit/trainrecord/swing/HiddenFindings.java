package jmri.jmrit.trainrecord.swing;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import jmri.NamedBean;
import jmri.TrainRecord;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.util.FileUtil;

/**
 * The Set-up Checks findings the user has hidden, kept between sessions in
 * {@code traintracking/hidden-set-up-checks.txt} in the profile's user
 * files, one finding to a line.
 * <p>
 * A finding is known by its kind, what it is about and what it says, so one
 * whose message changes, such as a stop point moved further from a detector,
 * is a new finding and is shown again.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
final class HiddenFindings {

    /** The name of the file, in the {@code traintracking} folder of the user files. */
    static final String FILE_NAME = "hidden-set-up-checks.txt"; // NOI18N

    private final Set<String> keys = new LinkedHashSet<>();

    /**
     * Read the findings hidden in the active profile.
     */
    HiddenFindings() {
        File f = file();
        if (f.isFile()) {
            try {
                for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                    if (!line.isEmpty()) {
                        keys.add(line);
                    }
                }
            } catch (IOException e) {
                log.warn("Could not read the hidden Set-up Checks findings from {}: {}", f, e.getMessage());
            }
        }
    }

    /**
     * @return the file the hidden findings are kept in, for the active profile
     */
    @Nonnull
    static File file() {
        return new File(new File(FileUtil.getUserFilesPath(), "traintracking"), FILE_NAME); // NOI18N
    }

    /**
     * @param f a finding
     * @return what the finding is known by: its kind, what it is about and
     *         what it says, on one line
     */
    @Nonnull
    static String key(@Nonnull Finding f) {
        Object s = f.getSubject();
        String about = s instanceof TrainRecord ? ((TrainRecord) s).getName()
                : s instanceof NamedBean ? ((NamedBean) s).getSystemName() : s.toString();
        return oneLine(f.getKind().name() + "\t" + about + "\t" + f.getMessage()); // NOI18N
    }

    private static String oneLine(String s) {
        return s.replace('\r', ' ').replace('\n', ' ');
    }

    /**
     * @param f a finding
     * @return true if the user has hidden it
     */
    boolean isHidden(@Nonnull Finding f) {
        return keys.contains(key(f));
    }

    /**
     * Hide or show findings, and keep the change.
     *
     * @param findings the findings
     * @param hide     true to hide them, false to show them again
     */
    void setHidden(@Nonnull List<Finding> findings, boolean hide) {
        boolean changed = false;
        for (Finding f : findings) {
            changed |= hide ? keys.add(key(f)) : keys.remove(key(f));
        }
        if (changed) {
            save();
        }
    }

    private void save() {
        File f = file();
        try {
            Files.createDirectories(f.getParentFile().toPath());
            Files.write(f.toPath(), new ArrayList<>(keys), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.error("Could not keep the hidden Set-up Checks findings in {}: {}", f, e.getMessage());
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HiddenFindings.class);
}
