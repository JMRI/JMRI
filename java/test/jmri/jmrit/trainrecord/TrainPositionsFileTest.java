package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.Reason.Rule;
import jmri.TrainRecordManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.JDOMException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Where the trains were at the end of a session, kept and put back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainPositionsFileTest {

    private TrainRecordManager manager;
    private File file;

    private static Block block(String name) {
        return InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
    }

    private void store() {
        ThreadingUtil.runOnLayout(() -> {
            try {
                TrainPositionsFile.store(file);
            } catch (IOException e) {
                fail("not stored", e);
            }
        });
    }

    private void storeAndForget(TrainRecord... records) {
        store();
        for (TrainRecord r : records) {
            manager.remove(r);
        }
    }

    private void load() {
        ThreadingUtil.runOnLayout(() -> {
            try {
                TrainPositionsFile.load(file);
            } catch (IOException | JDOMException e) {
                fail("not loaded", e);
            }
        });
    }

    @Test
    public void testRestoredWhereItWas() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(b, a), true));
        storeAndForget(r);

        TrainRecord again = manager.newRecord("T1");
        load();
        assertEquals(List.of(b, a), again.getBlocks(), "front Block first, as it was");
        assertTrue(again.isFrontKnown());
        assertEquals(Rule.RESTORED, Objects.requireNonNull(again.getReason(b)).getRule());
        assertEquals(Confidence.ESTIMATED, again.getConfidence(), "to be confirmed");
        assertTrue(TrainRecordReasons.why(again, b).contains("end of the last session"),
                TrainRecordReasons.why(again, b));

        ThreadingUtil.runOnLayout(() -> TrainCorrections.confirm(again));
        assertEquals(Confidence.CONFIRMED, again.getConfidence(), "confirmed by the operator");
        assertEquals(List.of(b, a), again.getBlocks());
    }

    @Test
    public void testHeldUntilTheRecordIsMade() {
        Block a = block("A");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        storeAndForget(r);

        TrainPositionsFile.start(); // reads the file, listens for records
        JUnitUtil.waitFor(() -> TrainPositionsFile.getPending().equals(List.of("T1")), "held");
        TrainRecord later = manager.newRecord("T1"); // as the panel loads
        JUnitUtil.waitFor(later::isPlaced, "put back once made");
        assertEquals(List.of(a), later.getBlocks());
        assertTrue(TrainPositionsFile.getPending().isEmpty());
    }

    @Test
    public void testAlreadyPlacedIsLeft() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        storeAndForget(r);

        TrainRecord again = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> again.place(List.of(b), false, Rule.PLACED_BY_VALUE));
        load();
        assertEquals(List.of(b), again.getBlocks(), "placed this session: left where it is");
        assertEquals(Confidence.CONFIRMED, again.getConfidence());
    }

    @Test
    public void testMissingBlock() {
        Block a = block("A");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        storeAndForget(r);
        InstanceManager.getDefault(BlockManager.class).deregister(a);

        TrainRecord again = manager.newRecord("T1");
        load();
        JUnitAppender.assertWarnMessage("Train \"T1\" not put back: none of its Blocks [IBA] are there");
        assertFalse(again.isPlaced());
    }

    @Test
    public void testSomeBlocksMissing() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(b, a), true));
        storeAndForget(r);
        InstanceManager.getDefault(BlockManager.class).deregister(a);

        TrainRecord again = manager.newRecord("T1");
        load();
        JUnitAppender.assertWarnMessage("Train \"T1\": some of its Blocks [IBB, IBA] are not there");
        assertEquals(List.of(b), again.getBlocks(), "put back in the Blocks still there");
        assertEquals(Confidence.ESTIMATED, again.getConfidence(), "to be confirmed");
    }

    @Test
    public void testWrittenAtShutDown() {
        Block a = block("A");
        jmri.ShutDownManager sdm = InstanceManager.getDefault(jmri.ShutDownManager.class);
        List<Runnable> before = new java.util.ArrayList<>(sdm.getRunnables());
        TrainPositionsFile.start();
        List<Runnable> added = new java.util.ArrayList<>(sdm.getRunnables());
        added.removeAll(before);
        assertEquals(1, added.size(), "one task, registered by start()");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        assertFalse(file.exists(), "nothing written until JMRI stops");

        added.get(0).run(); // as the ShutDownManager does when JMRI stops
        assertTrue(file.exists(), "written at shut down");

        manager.remove(r);
        TrainRecord again = manager.newRecord("T1");
        load();
        assertEquals(List.of(a), again.getBlocks(), "the file written at shut down puts it back");
    }

    @Test
    public void testNoTrainPlacedRemovesTheFile() {
        Block a = block("A");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        store();
        assertTrue(file.exists());
        ThreadingUtil.runOnLayout(r::unplace);
        store();
        assertFalse(file.exists(), "no old positions left to restore");
    }

    @Test
    public void testStartRegistersOnce() {
        assertFalse(TrainPositionsFile.isStarted());
        TrainPositionsFile.start();
        TrainPositionsFile.start();
        assertTrue(TrainPositionsFile.isStarted());
        TrainPositionsFile.stop();
        assertFalse(TrainPositionsFile.isStarted());
    }

    @BeforeEach
    public void setUp(@TempDir File dir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initRosterConfigManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        file = TrainPositionsFile.file();
    }

    @AfterEach
    public void tearDown() {
        TrainPositionsFile.stop();
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
