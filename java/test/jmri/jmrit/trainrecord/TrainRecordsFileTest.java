package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import jmri.util.FileUtil;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.JDOMException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The trains, and where they were at the end of a session, kept and put back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainRecordsFileTest {

    private TrainRecordManager manager;
    private File file;

    private static Block block(String name) {
        return InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
    }

    private void store() {
        ThreadingUtil.runOnLayout(() -> {
            try {
                TrainRecordsFile.store(file);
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
                TrainRecordsFile.load(file);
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

        load();
        TrainRecord again = Objects.requireNonNull(manager.getByName("T1"), "made again from the file");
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

    /**
     * A train nothing has said how it is detected, such as one driven only
     * from a throttle, is still so when read back; one set to Entire Train
     * is still set.
     */
    @Test
    public void testDetectionNotSetIsKept() {
        TrainRecord notSet = manager.newRecord("T1");
        TrainRecord entire = manager.newRecord("T2");
        ThreadingUtil.runOnLayout(() -> entire.setDetection(TrainRecord.Detection.ENTIRE_TRAIN));
        assertFalse(notSet.isDetectionSet());
        assertTrue(entire.isDetectionSet());
        storeAndForget(notSet, entire);

        load();
        assertFalse(Objects.requireNonNull(manager.getByName("T1"), "T1").isDetectionSet());
        assertTrue(Objects.requireNonNull(manager.getByName("T2"), "T2").isDetectionSet());
    }

    @Test
    public void testHeldUntilItsBlocksAreThere() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(b, a), true));
        storeAndForget(r);
        BlockManager bm = InstanceManager.getDefault(BlockManager.class);
        bm.deregister(a);
        bm.deregister(b);

        TrainRecordsFile.start(); // as a Start Up action ahead of the panel file
        JUnitUtil.waitFor(() -> TrainRecordsFile.getPending().equals(List.of("T1")), "held");
        TrainRecord again = Objects.requireNonNull(manager.getByName("T1"), "the record is made at once");
        assertFalse(again.isPlaced());
        Block b2 = block("B"); // as the panel loads
        JUnitUtil.waitFor(() -> TrainRecordsFile.getPending().equals(List.of("T1")), "still held: IBA not there");
        assertFalse(again.isPlaced(), "not put back in only some of its Blocks");
        Block a2 = block("A");
        JUnitUtil.waitFor(again::isPlaced, "put back once all its Blocks are there");
        assertEquals(List.of(b2, a2), again.getBlocks());
        assertTrue(TrainRecordsFile.getPending().isEmpty());
    }

    @Test
    public void testMadeDuringASessionIsKept() {
        // a train made this session, with nothing stored but the file at shut down
        Block a = block("A");
        TrainRecord r = manager.newRecord("New today");
        r.setLength(TrainRecord.LengthSource.ENTERED, 800.0);
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        ThreadingUtil.runOnLayout(() -> r.setMeasuredLength(790.0, true));
        storeAndForget(r);
        assertTrue(manager.getRecords().isEmpty());

        load();
        TrainRecord back = Objects.requireNonNull(manager.getByName("New today"), "back next session");
        assertEquals(800.0, back.getLength(TrainRecord.LengthSource.ENTERED));
        assertEquals(790.0, back.getLength(TrainRecord.LengthSource.MEASURED), "what was learned is kept");
        assertTrue(back.isMeasuredLengthConsistent());
        assertEquals(List.of(a), back.getBlocks(), "and where it was");
    }

    @Test
    public void testUnplacedTrainIsKeptWithoutAPosition() {
        TrainRecord r = manager.newRecord("In the shed");
        r.setLength(TrainRecord.LengthSource.ENTERED, 300.0);
        storeAndForget(r);

        load();
        TrainRecord back = Objects.requireNonNull(manager.getByName("In the shed"), "kept");
        assertFalse(back.isPlaced());
        assertTrue(TrainRecordsFile.getPending().isEmpty());
    }

    @Test
    public void testBadRecordIsSkipped() throws IOException {
        java.nio.file.Files.createDirectories(file.getParentFile().toPath());
        java.nio.file.Files.writeString(file.toPath(), "<trainrecords>"
                + "<trainrecord name=\"T1\" enteredLength=\"long\"/>"
                + "<trainrecord name=\"T2\"/></trainrecords>");
        load();
        JUnitAppender.assertWarnMessage("Train record \"T1\" not loaded: enteredLength \"long\" isn't a number");
        assertEquals(List.of("T2"), manager.getRecords().stream().map(TrainRecord::getName)
                .collect(java.util.stream.Collectors.toList()), "the others are loaded");
    }

    @Test
    public void testFileValidates() throws IOException, JDOMException {
        Block a = block("A");
        TrainRecord r = manager.newRecord("T1");
        r.setCustomMarkers(List.of(TrainRecord.DetectionMarker.front(100.0)));
        r.setTrainComponents(List.of(new TrainRecord.TrainComponent("Loco", 300.0, 20.0, 20.0)));
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), true));
        manager.newRecord("T2");
        store();
        jmri.jmrit.XmlFile xf = new jmri.jmrit.XmlFile() {
        };
        xf.setValidate(jmri.jmrit.XmlFile.Validate.RequireSchema);
        org.jdom2.Element root = xf.rootFromFile(file);
        assertEquals(2, root.getChildren("trainrecord").size(), "validated against trainrecords.xsd");
    }

    @Test
    public void testAlreadyPlacedIsLeft() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        storeAndForget(r);

        TrainRecord again = manager.newRecord("T1"); // made from a Block's value before the file is read
        ThreadingUtil.runOnLayout(() -> again.place(List.of(b), false, Rule.PLACED_BY_VALUE));
        load();
        assertSame(again, manager.getByName("T1"), "the same record, not a second");
        assertEquals(List.of(b), again.getBlocks(), "placed this session: left where it is");
        assertEquals(Confidence.CONFIRMED, again.getConfidence());
    }

    @Test
    public void testBlockGoneIsHeld() {
        Block a = block("A");
        Block b = block("B");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(b, a), true));
        storeAndForget(r);
        InstanceManager.getDefault(BlockManager.class).deregister(a);

        load();
        TrainRecord again = Objects.requireNonNull(manager.getByName("T1"));
        assertFalse(again.isPlaced(), "not put back in only some of its Blocks");
        assertEquals(List.of("T1"), TrainRecordsFile.getPending());
    }

    @Test
    public void testWrittenAtShutDown() {
        Block a = block("A");
        jmri.ShutDownManager sdm = InstanceManager.getDefault(jmri.ShutDownManager.class);
        List<Runnable> before = new java.util.ArrayList<>(sdm.getRunnables());
        TrainRecordsFile.start();
        List<Runnable> added = new java.util.ArrayList<>(sdm.getRunnables());
        added.removeAll(before);
        assertEquals(1, added.size(), "one task, registered by start()");
        TrainRecord r = manager.newRecord("T1");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        assertFalse(file.exists(), "nothing written until JMRI stops");

        added.get(0).run(); // as the ShutDownManager does when JMRI stops
        assertTrue(file.exists(), "written at shut down");

        manager.remove(r);
        load();
        assertEquals(List.of(a), Objects.requireNonNull(manager.getByName("T1")).getBlocks(),
                "the file written at shut down puts it back");
    }

    @Test
    public void testNoTrainsRemovesTheFile() {
        TrainRecord r = manager.newRecord("T1");
        store();
        assertTrue(file.exists());
        manager.remove(r);
        store();
        assertFalse(file.exists(), "no old trains left to make again");
    }

    @Test
    public void testStartRegistersOnce() {
        assertFalse(TrainRecordsFile.isStarted());
        TrainRecordsFile.start();
        TrainRecordsFile.start();
        assertTrue(TrainRecordsFile.isStarted());
        TrainRecordsFile.stop();
        assertFalse(TrainRecordsFile.isStarted());
    }

    @Test
    public void keptInItsOwnFolder() throws IOException {
        File userFiles = new File(FileUtil.getUserFilesPath());
        assertEquals(new File(userFiles, "traintracking"), file.getParentFile());
        manager.newRecord("T1");
        TrainRecordsFile.store(file);
        assertTrue(file.isFile(), "the folder is made when the file is written");
    }

    @BeforeEach
    public void setUp(@TempDir File dir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initIdTagManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
        file = TrainRecordsFile.file();
    }

    @AfterEach
    public void tearDown() {
        TrainRecordsFile.stop();
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
