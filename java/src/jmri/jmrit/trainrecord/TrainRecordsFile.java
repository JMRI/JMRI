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
import jmri.Manager;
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
import org.jdom2.Namespace;

/**
 * Keeps the trains from one session to the next, in {@value #FILE_NAME}
 * in the {@value #DIRECTORY} folder of the profile's user files, where
 * train tracking keeps its data apart from the rest: each train's
 * record (what was entered or learned for it, see {@link TrainRecordXml}) and,
 * for a train that was placed, where it was. The file is written when JMRI
 * stops, so it holds what was learned during the session without the panel
 * file being stored, and read when train tracking is started.
 * <p>
 * A restored train is placed with the reason
 * {@link jmri.TrainRecord.Reason.Rule#RESTORED} and confidence
 * {@link jmri.TrainRecord.Confidence#ESTIMATED}, until the operator confirms
 * it in the Train Positions window. A train already placed, such as one
 * placed from a Block's value, is left where it is. A position whose Blocks
 * are not there yet, because the panel has not loaded, is held and applied
 * when they are.
 * <p>
 * Nothing is kept or restored until {@link #start()} is called, by the Train
 * Positions window or its Start Up action: train tracking stays a choice.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public final class TrainRecordsFile {

    /** The name of the file the trains are kept in. */
    public static final String FILE_NAME = "trainrecords.xml"; // NOI18N

    /** The folder of the user files that train tracking keeps its data in. */
    public static final String DIRECTORY = "traintracking"; // NOI18N

    static final String ROOT = "trainrecords"; // NOI18N
    static final String POSITION = "position"; // NOI18N
    static final String FRONT_KNOWN = "frontKnown"; // NOI18N
    static final String BLOCK = "block"; // NOI18N

    private static Runnable shutDownTask = null;
    private static ShutDownManager shutDownManager = null;
    private static BlockManager blockManager = null;
    private static PropertyChangeListener blocksListener = null;

    /** Positions read whose Blocks are not all there yet, by train. */
    private static final Map<TrainRecord, Position> pending = new LinkedHashMap<>();

    private TrainRecordsFile() {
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
     * Restore the trains kept at the end of the last session, once, and keep
     * them at the end of this one.
     */
    public static synchronized void start() {
        ShutDownManager sdm = InstanceManager.getDefault(ShutDownManager.class);
        if (shutDownTask != null && shutDownManager == sdm) {
            return;
        }
        stop();
        File file = file();
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        blockManager = bm;
        blocksListener = e -> ThreadingUtil.runOnLayoutEventually(TrainRecordsFile::applyPending);
        bm.addPropertyChangeListener(Manager.PROPERTY_BEANS, blocksListener);
        ThreadingUtil.runOnLayout(() -> {
            if (file.exists()) {
                try {
                    load(file);
                } catch (IOException | JDOMException e) {
                    log.error("Train records couldn't be read from {}: {}", file, e.getMessage());
                }
            }
        });
        shutDownTask = () -> ThreadingUtil.runOnLayout(() -> {
            try {
                store(file);
            } catch (IOException e) {
                log.error("Train records couldn't be written to {}", file, e);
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
     * Stop keeping the trains, and forget any positions held. For tests.
     */
    public static synchronized void stop() {
        if (shutDownTask != null && shutDownManager != null) {
            shutDownManager.deregister(shutDownTask);
        }
        if (blockManager != null && blocksListener != null) {
            blockManager.removePropertyChangeListener(Manager.PROPERTY_BEANS, blocksListener);
        }
        shutDownTask = null;
        shutDownManager = null;
        blockManager = null;
        blocksListener = null;
        synchronized (pending) {
            pending.clear();
        }
    }

    /**
     * @return the file the trains are kept in
     */
    @Nonnull
    public static File file() {
        return new File(new File(FileUtil.getUserFilesPath(), DIRECTORY), FILE_NAME);
    }

    /**
     * Write every train's record, with where it is if it is placed, to a
     * file. If there are no trains, an old file is removed, so trains are not
     * made again from sessions ago.
     *
     * @param file the file
     * @throws IOException if it can't be written
     */
    @InvokeOnLayoutThread
    public static void store(@Nonnull File file) throws IOException {
        Element root = new Element(ROOT);
        root.setAttribute("noNamespaceSchemaLocation", "http://jmri.org/xml/schema/trainrecords.xsd", // NOI18N
                Namespace.getNamespace("xsi", "http://www.w3.org/2001/XMLSchema-instance")); // NOI18N
        for (TrainRecord r : InstanceManager.getDefault(TrainRecordManager.class).getRecords()) {
            Element e = TrainRecordXml.store(r);
            if (r.isPlaced()) {
                e.addContent(position(r));
            }
            root.addContent(e);
        }
        if (root.getChildren().isEmpty()) {
            if (file.exists() && !file.delete()) {
                log.warn("Old train records file {} couldn't be removed", file);
            }
            return;
        }
        FileUtil.createDirectory(file.getParentFile());
        new XmlFile() {
        }.writeXML(file, new Document(root));
    }

    @Nonnull
    private static Element position(@Nonnull TrainRecord r) {
        Element e = new Element(POSITION);
        e.setAttribute(FRONT_KNOWN, r.isFrontKnown() ? "yes" : "no"); // NOI18N
        for (Block b : r.getBlocks()) {
            e.addContent(new Element(BLOCK).setText(b.getSystemName()));
        }
        return e;
    }

    /**
     * Read the trains from a file: make each record, or give an existing one
     * what the file holds, and put each train where it was if it is not
     * placed already. A position whose Blocks are not all there yet is held
     * until they are.
     *
     * @param file the file
     * @throws IOException   if it can't be read
     * @throws JDOMException if it isn't a train records file
     */
    @InvokeOnLayoutThread
    public static void load(@Nonnull File file) throws IOException, JDOMException {
        Element root = new XmlFile() {
        }.rootFromFile(file);
        TrainRecordManager m = InstanceManager.getDefault(TrainRecordManager.class);
        for (Element e : root.getChildren(TrainRecordXml.TRAIN_RECORD)) {
            TrainRecord r;
            try {
                r = TrainRecordXml.load(m, e);
            } catch (IllegalArgumentException ex) {
                log.warn("Train record \"{}\" not loaded: {}", e.getAttributeValue(TrainRecordXml.NAME),
                        ex.getMessage());
                continue;
            }
            Element pe = e.getChild(POSITION);
            if (pe == null) {
                continue;
            }
            List<String> blocks = new ArrayList<>();
            for (Element b : pe.getChildren(BLOCK)) {
                String s = b.getTextTrim();
                if (!s.isEmpty() && !blocks.contains(s)) {
                    blocks.add(s);
                }
            }
            if (!blocks.isEmpty()) {
                Position p = new Position(blocks, "yes".equals(pe.getAttributeValue(FRONT_KNOWN))); // NOI18N
                synchronized (pending) {
                    pending.put(r, p);
                }
            }
        }
        applyPending();
    }

    /**
     * @return the names of the trains whose positions are held until their
     *         Blocks are there
     */
    @Nonnull
    public static List<String> getPending() {
        synchronized (pending) {
            List<String> names = new ArrayList<>();
            for (TrainRecord r : pending.keySet()) {
                names.add(r.getName());
            }
            return names;
        }
    }

    /**
     * Put back each held train whose Blocks are all there now. A train placed
     * meanwhile, or whose record has gone, is no longer held.
     */
    @InvokeOnLayoutThread
    private static void applyPending() {
        Map<TrainRecord, Position> ready = new LinkedHashMap<>();
        synchronized (pending) {
            pending.entrySet().removeIf(e -> {
                TrainRecord r = e.getKey();
                if (r.isPlaced() || r.isDisposed()) {
                    return true;
                }
                if (blocks(e.getValue().blocks).size() == e.getValue().blocks.size()) {
                    ready.put(r, e.getValue());
                    return true;
                }
                return false;
            });
        }
        ready.forEach(TrainRecordsFile::apply);
    }

    private static void apply(@Nonnull TrainRecord r, @Nonnull Position p) {
        try {
            r.place(blocks(p.blocks), p.frontKnown, Reason.Rule.RESTORED);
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

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TrainRecordsFile.class);
}
