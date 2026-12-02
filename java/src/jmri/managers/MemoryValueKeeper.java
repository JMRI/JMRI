package jmri.managers;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.Memory;
import jmri.MemoryManager;
import jmri.ShutDownManager;
import jmri.implementation.AbstractShutDownTask;
import jmri.util.FileUtil;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;

/**
 * Keeps the values of the Memories marked Keep Value from one session to the
 * next, without storing the panel file: their values are saved to a file in the
 * user files folder when JMRI shuts down, and put back when the Memories are
 * next loaded.
 * <p>
 * Only text values are kept, as text. Nothing is saved or put back for a Memory
 * not marked Keep Value.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class MemoryValueKeeper {

    /** The Memory property, shown as a Memory Table column, that marks a Memory whose value is kept. */
    public static final String KEEP_VALUE = "Keep Value"; // NOI18N

    /** The name of the file, in the user files folder, the values are kept in. */
    public static final String FILE_NAME = "KeptMemoryValues.csv"; // NOI18N

    private static AbstractShutDownTask task = null;

    private MemoryValueKeeper() {
    }

    /**
     * @return the file the values are kept in
     */
    @Nonnull
    public static File file() {
        return new File(FileUtil.getUserFilesPath(), FILE_NAME);
    }

    /**
     * Whether a Memory is marked Keep Value.
     *
     * @param m the Memory
     * @return true if its value is kept
     */
    public static boolean isKept(@Nonnull Memory m) {
        return Boolean.TRUE.equals(m.getProperty(KEEP_VALUE));
    }

    /**
     * @return the Memories marked Keep Value
     */
    @Nonnull
    public static List<Memory> kept() {
        List<Memory> l = new ArrayList<>();
        for (Memory m : InstanceManager.getDefault(MemoryManager.class).getNamedBeanSet()) {
            if (isKept(m)) {
                l.add(m);
            }
        }
        return l;
    }

    /**
     * Save the text values of the Memories marked Keep Value; a Memory with no
     * value is saved as empty.
     *
     * @param f the file
     * @return the number saved
     * @throws IOException if the file cannot be written
     */
    public static int save(@Nonnull File f) throws IOException {
        int n = 0;
        try (Writer w = Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8);
                CSVPrinter p = new CSVPrinter(w, CSVFormat.DEFAULT)) {
            for (Memory m : kept()) {
                Object v = m.getValue();
                if (v == null || v instanceof String) {
                    p.printRecord(m.getSystemName(), v == null ? "" : v);
                    n++;
                } else {
                    log.warn("Memory {} has a value that is not text, so it is not kept", m.getDisplayName());
                }
            }
        }
        return n;
    }

    /**
     * Put back the kept values of the Memories marked Keep Value; an empty
     * value puts back no value.
     *
     * @param f the file
     * @return the number put back; 0 if there is no file
     */
    public static int restore(@Nonnull File f) {
        if (!f.exists()) {
            return 0;
        }
        int n = 0;
        try (Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            for (CSVRecord rec : CSVFormat.DEFAULT.parse(r)) {
                if (rec.size() < 2) {
                    continue;
                }
                Memory m = InstanceManager.getDefault(MemoryManager.class).getBySystemName(rec.get(0));
                if (m != null && isKept(m)) {
                    m.setValue(rec.get(1).isEmpty() ? null : rec.get(1));
                    n++;
                }
            }
        } catch (IOException ex) {
            log.error("Could not read kept Memory values from {}: {}", f, ex.getMessage());
        }
        return n;
    }

    /**
     * Make sure the values are saved at shutdown, once a Memory is marked
     * Keep Value.
     */
    public static synchronized void saveAtShutDown() {
        if (task == null) {
            task = new AbstractShutDownTask("Save kept Memory values") { // NOI18N
                @Override
                public void run() {
                    try {
                        save(file());
                    } catch (IOException ex) {
                        log.error("Could not save kept Memory values to {}: {}", file(), ex.getMessage());
                    }
                }
            };
            InstanceManager.getDefault(ShutDownManager.class).register(task);
        }
    }

    /**
     * Stop saving the values at shutdown; for tests.
     */
    public static synchronized void stopSavingAtShutDown() {
        if (task != null) {
            InstanceManager.getDefault(ShutDownManager.class).deregister(task);
            task = null;
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MemoryValueKeeper.class);
}
