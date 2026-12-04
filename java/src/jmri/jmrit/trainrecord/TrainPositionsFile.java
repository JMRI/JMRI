package jmri.jmrit.trainrecord;

import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.InvokeOnLayoutThread;
import jmri.ShutDownManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Reason;
import jmri.TrainRecordManager;
import jmri.jmrit.XmlFile;
import jmri.util.FileUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.Document;
import org.jdom2.Element;
import org.jdom2.JDOMException;

/**
 * Keeps where each train was at the end of a session, in {@value #FILE_NAME}
 * beside the Block values file in the profile's user files, and puts the
 * trains back there at the start of the next.
 * <p>
 * The trains themselves are stored with the panel file (see
 * {@link jmri.managers.configurexml.DefaultTrainRecordManagerXml}). Only
 * where they were is kept here: the panel file is written when it is stored,
 * but this file is written when JMRI stops, so it has where the trains were
 * last.
 * <p>
 * A restored train is placed with the reason
 * {@link jmri.TrainRecord.Reason.Rule#RESTORED} and confidence
 * {@link jmri.TrainRecord.Confidence#ESTIMATED}, until the operator confirms
 * it in the Train Positions window. A train already placed, such as one
 * placed from a Block's value, is left where it is. A position whose train
 * is not there yet, because the panel has not loaded, is held and applied
 * when the train's record is made.
 * <p>
 * Nothing is kept or restored until {@link #start()} is called, by the Train
 * Positions window or its Start Up action: train tracking stays a choice.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class TrainPositionsFile {

    /** The name of the file the positions are kept in. */
    public static final String FILE_NAME = "trainpositions.xml"; // NOI18N

    static final String ROOT = "trainpositions"; // NOI18N
    static final String TRAIN = "train"; // NOI18N
    static final String NAME = "name"; // NOI18N
    static final String FRONT_KNOWN = "frontKnown"; // NOI18N
    static final String BLOCK = "block"; // NOI18N

    private static Runnable shutDownTask = null;
    private static ShutDownManager shutDownManager = null;
    private static TrainRecordManager recordManager = null;
    private static PropertyChangeListener recordsListener = null;

    /** Positions read but whose trains are not there yet, by train name. */
    private static final Map<String, Position> pending = new LinkedHashMap<>();

    private TrainPositionsFile() {
    }

    /**
     * Where one train was.
     */
    static final class Position {
        final List<String> blocks;
        final boolean frontKnown;

        Position(@Nonnull List<String> blocks, boolean frontKnown) {
            this.blocks = List.copyOf(blocks);
            this.frontKnown = frontKnown;
        }
    }

    /**
     * Restore the positions kept at the end of the last session, once, and
     * keep them at the end of this one.
     */
    public static synchronized void start() {
        ShutDownManager sdm = InstanceManager.getDefault(ShutDownManager.class);
        if (shutDownTask != null && shutDownManager == sdm) {
            return;
        }
        stop();
        File file = file();
        TrainRecordManager trm = InstanceManager.getDefault(TrainRecordManager.class);
        recordManager = trm;
        recordsListener = e -> {
            if (e.getNewValue() instanceof TrainRecord) {
                ThreadingUtil.runOnLayout(() -> applyPending((TrainRecord) e.getNewValue()));
            }
        };
        trm.addPropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, recordsListener);
        ThreadingUtil.runOnLayout(() -> {
            if (file.exists()) {
                try {
                    load(file);
                } catch (IOException | JDOMException e) {
                    log.error("Train positions couldn't be read from {}: {}", file, e.getMessage());
                }
            }
        });
        shutDownTask = () -> ThreadingUtil.runOnLayout(() -> {
            try {
                store(file);
            } catch (IOException e) {
                log.error("Train positions couldn't be written to {}", file, e);
            }
        });
        shutDownManager = sdm;
        sdm.register(shutDownTask);
    }

    /**
     * @return true if {@link #start()} has been called in this session
     */
    public static synchronized boolean isStarted() {
        return shutDownTask != null
                && shutDownManager == InstanceManager.getNullableDefault(ShutDownManager.class);
    }

    /**
     * Stop keeping the positions, and forget any held. For tests.
     */
    public static synchronized void stop() {
        if (shutDownTask != null && shutDownManager != null) {
            shutDownManager.deregister(shutDownTask);
        }
        if (recordManager != null && recordsListener != null) {
            recordManager.removePropertyChangeListener(TrainRecordManager.PROPERTY_RECORDS, recordsListener);
        }
        shutDownTask = null;
        shutDownManager = null;
        recordManager = null;
        recordsListener = null;
        synchronized (pending) {
            pending.clear();
        }
    }

    /**
     * @return the file the positions are kept in
     */
    @Nonnull
    public static File file() {
        return new File(FileUtil.getUserFilesPath(), FILE_NAME);
    }

    /**
     * Write where every placed train is to a file. If no train is placed,
     * an old file is removed, so trains are not put back where they were
     * sessions ago.
     *
     * @param file the file
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    public static void store(@Nonnull File file) throws IOException {
        Element root = new Element(ROOT);
        for (TrainRecord r : InstanceManager.getDefault(TrainRecordManager.class).getRecords()) {
            if (r.isPlaced()) {
                root.addContent(store(r));
            }
        }
        if (root.getChildren().isEmpty()) {
            if (file.exists() && !file.delete()) {
                log.warn("Old train positions file {} couldn't be removed", file);
            }
            return;
        }
        FileUtil.createDirectory(file.getParentFile());
        new XmlFile() {
        }.writeXML(file, new Document(root));
    }

    @Nonnull
    static Element store(@Nonnull TrainRecord r) {
        Element e = new Element(TRAIN);
        e.setAttribute(NAME, r.getName());
        e.setAttribute(FRONT_KNOWN, r.isFrontKnown() ? "yes" : "no"); // NOI18N
        for (Block b : r.getBlocks()) {
            e.addContent(new Element(BLOCK).setText(b.getSystemName()));
        }
        return e;
    }

    /**
     * Read positions from a file, and put each train there if it is not
     * placed already. A position whose train has no record yet is held until
     * the record is made.
     *
     * @param file the file
     * @throws IOException   if it can't be read
     * @throws JDOMException if it isn't a train positions file
     */
    @InvokeOnLayoutThread
    public static void load(@Nonnull File file) throws IOException, JDOMException {
        Element root = new XmlFile() {
        }.rootFromFile(file);
        TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
        for (Element e : root.getChildren(TRAIN)) {
            String name = e.getAttributeValue(NAME);
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            List<String> blocks = new ArrayList<>();
            for (Element b : e.getChildren(BLOCK)) {
                String s = b.getTextTrim();
                if (!s.isEmpty() && !blocks.contains(s)) {
                    blocks.add(s);
                }
            }
            if (blocks.isEmpty()) {
                continue;
            }
            Position p = new Position(blocks, "yes".equals(e.getAttributeValue(FRONT_KNOWN))); // NOI18N
            TrainRecord r = m.getByName(name);
            if (r != null) {
                apply(r, p);
            } else {
                synchronized (pending) {
                    pending.put(name, p);
                }
            }
        }
    }

    /**
     * @return the names of the trains whose positions are held until their
     *         records are made
     */
    @Nonnull
    public static List<String> getPending() {
        synchronized (pending) {
            return List.copyOf(pending.keySet());
        }
    }

    private static void applyPending(@Nonnull TrainRecord r) {
        Position p;
        synchronized (pending) {
            p = pending.remove(r.getName());
        }
        if (p != null) {
            apply(r, p);
        }
    }

    private static void apply(@Nonnull TrainRecord r, @Nonnull Position p) {
        if (r.isPlaced() || r.isDisposed()) {
            return;
        }
        List<Block> blocks = blocks(p.blocks);
        if (blocks.isEmpty()) {
            log.warn("Train \"{}\" not put back: none of its Blocks {} are there", r.getName(), p.blocks);
            return;
        }
        if (blocks.size() < p.blocks.size()) {
            log.warn("Train \"{}\": some of its Blocks {} are not there", r.getName(), p.blocks);
        }
        try {
            r.place(blocks, p.frontKnown, Reason.Rule.RESTORED);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            log.warn("Train \"{}\" not put back: {}", r.getName(), ex.getMessage());
        }
    }

    @Nonnull
    private static List<Block> blocks(@Nonnull List<String> names) {
        List<Block> blocks = new ArrayList<>();
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        for (String n : names) {
            Block b = bm.getBySystemName(n);
            if (b != null && !blocks.contains(b)) {
                blocks.add(b);
            }
        }
        return blocks;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainPositionsFile.class);
}
