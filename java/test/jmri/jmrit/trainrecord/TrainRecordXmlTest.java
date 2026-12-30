package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jmri.Block;
import jmri.BlockManager;
import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.Confidence;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecord.TrainComponent;
import jmri.TrainRecordManager;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The XML form of a train record, written and read back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainRecordXmlTest {

    private TrainRecordManager manager;

    private static RosterEntry loco(String id) {
        RosterEntry e = new RosterEntry();
        e.setId(id);
        Roster.getDefault().addEntry(e);
        return e;
    }

    private static Block block(String name) {
        return InstanceManager.getDefault(BlockManager.class).provideBlock("IB" + name);
    }

    private TrainRecord fullRecord() {
        RosterEntry lead = loco("47012");
        RosterEntry second = loco("47013");
        IdTag tag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1234");
        TrainRecord r = manager.newRecord("Coal empties");
        r.setRosterEntries(List.of(lead, second));
        r.addIdTag(tag);
        r.setTrainComponents(List.of(new TrainComponent("Locos", 450.0, 20.0, 18.5),
                new TrainComponent("Wagons", 1200.0)));
        r.setCustomMarkers(List.of(DetectionMarker.front(100.0), DetectionMarker.atOffset(600.0, null)));
        r.setLength(LengthSource.ENTERED, 1700.0);
        r.setMeasuredLength(1650.0, true);
        return r;
    }

    /** Every record, as {@link TrainRecordsFile} writes them, without positions. */
    private Element storeAll() {
        Element e = new Element("trainrecords");
        for (TrainRecord r : manager.getRecords()) {
            e.addContent(TrainRecordXml.store(r));
        }
        return e;
    }

    private void loadAll(Element e) {
        for (Element re : e.getChildren("trainrecord")) {
            TrainRecordXml.load(manager, re);
        }
    }

    @Test
    public void testRosterDefaultsNotStoredForTheTrain() {
        RosterEntry lead = loco("47012");
        lead.setTrainLengthMm(2300.0);
        lead.setTrainDetection(Detection.HEAD_ONLY);
        TrainRecord r = manager.newRecord("Coal empties");
        r.setRosterEntries(List.of(lead));
        assertEquals(Detection.HEAD_ONLY, r.getDetection());
        Element e = TrainRecordXml.store(r);
        assertNull(e.getAttribute(TrainRecordXml.DETECTION), "the roster's, which may change");
        assertNull(e.getAttribute(TrainRecordXml.ENTERED_LENGTH));
    }

    @Test
    public void testRoundTrip() {
        TrainRecord r = fullRecord();
        TrainRecord plain = manager.newRecord("Light engine");
        plain.setDetection(Detection.HEAD_ONLY);
        Element e = storeAll();
        assertEquals(2, e.getChildren("trainrecord").size());

        manager.remove(r);
        manager.remove(plain);
        assertTrue(manager.getRecords().isEmpty());

        loadAll(e);
        TrainRecord back = java.util.Objects.requireNonNull(manager.getByName("Coal empties"), "read back");
        assertEquals(List.of("47012", "47013"),
                back.getRosterEntries().stream().map(x -> x.getId()).collect(java.util.stream.Collectors.toList()), "lead loco first");
        assertEquals(Set.of(InstanceManager.getDefault(IdTagManager.class).getBySystemName("ID1234")),
                back.getIdTags());
        assertEquals(List.of(new TrainComponent("Locos", 450.0, 20.0, 18.5), new TrainComponent("Wagons", 1200.0)),
                back.getTrainComponents());
        assertEquals(Detection.CUSTOM, back.getDetection());
        assertEquals(List.of(DetectionMarker.front(100.0), DetectionMarker.atOffset(600.0, null)), back.getMarkers());
        assertEquals(1700.0, back.getLength(LengthSource.ENTERED));
        assertEquals(1650.0, back.getLength(LengthSource.MEASURED));
        assertTrue(back.isMeasuredLengthConsistent());
        assertFalse(back.isPlaced(), "not placed: a position is kept beside the record, not in it");

        TrainRecord plainBack = java.util.Objects.requireNonNull(manager.getByName("Light engine"), "read back");
        assertEquals(Detection.HEAD_ONLY, plainBack.getDetection());
        assertNull(plainBack.getLength(LengthSource.ENTERED));
        assertNull(plainBack.getLength(LengthSource.MEASURED));
    }

    @Test
    public void testNoPositionInTheRecord() {
        TrainRecord r = manager.newRecord("T1");
        Block a = block("A");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), true));
        Element e = TrainRecordXml.store(r);
        String text = new org.jdom2.output.XMLOutputter().outputString(e);
        assertFalse(text.contains("IBA"), "no Block in " + text);
    }

    @Test
    public void testExistingRecordKeepsItsPlace() {
        TrainRecord r = manager.newRecord("T1");
        r.setLength(LengthSource.ENTERED, 500.0);
        Element e = storeAll();
        manager.remove(r);

        TrainRecord already = manager.newRecord("T1");
        Block a = block("A");
        ThreadingUtil.runOnLayout(() -> already.place(List.of(a), false));
        loadAll(e);
        assertSame(already, manager.getByName("T1"), "the same record, not a second");
        assertEquals(1, manager.getRecords().size());
        assertEquals(500.0, already.getLength(LengthSource.ENTERED), "given what the file holds");
        assertEquals(List.of(a), already.getBlocks(), "and keeps its place");
    }

    @Test
    public void testMissingRosterEntryAndBadRecord() {
        Element e = new Element("trainrecords");
        e.addContent(new Element("trainrecord").setAttribute("name", "T1")
                .addContent(new Element("loco").setAttribute("roster", "nowhere")));
        loadAll(e);
        JUnitAppender.assertWarnMessage("Train record \"T1\": no roster entry \"nowhere\"");
        assertNotNull(manager.getByName("T1"), "loaded without the loco");
        Element bad = new Element("trainrecord").setAttribute("name", "T2").setAttribute("enteredLength", "long");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> TrainRecordXml.load(manager, bad));
        assertEquals("enteredLength \"long\" isn't a number", ex.getMessage());
        Element noMarkers = new Element("trainrecord").setAttribute("name", "T3").setAttribute("detection", "CUSTOM");
        assertThrows(IllegalArgumentException.class, () -> TrainRecordXml.load(manager, noMarkers));
        assertNull(manager.getByName("T2"), "nothing made from a record that can't be read");
        assertNull(manager.getByName("T3"), "nor from a Custom list with no markers");
    }

    @Test
    public void testRosterEntryAlreadyTaken() {
        RosterEntry lead = loco("47012");
        TrainRecord other = manager.newRecord("Other");
        other.setRosterEntries(List.of(lead));
        Element e = new Element("trainrecords");
        e.addContent(new Element("trainrecord").setAttribute("name", "T1")
                .addContent(new Element("loco").setAttribute("roster", "47012")));
        loadAll(e);
        JUnitAppender.assertWarnMessage("Train record \"T1\": roster entry \"47012\" already belongs to \"Other\"");
        assertTrue(Objects.requireNonNull(manager.getByName("T1")).getRosterEntries().isEmpty());
        assertSame(other, manager.getByRosterEntry(lead));
    }

    @Test
    public void testEveryMarkerPlacement() {
        TrainRecord r = manager.newRecord("T1");
        List<DetectionMarker> markers = List.of(DetectionMarker.front(100.0),
                DetectionMarker.rear(80.0), DetectionMarker.atOffset(600.0, 40.0));
        r.setCustomMarkers(markers);
        Element e = storeAll();
        manager.remove(r);
        loadAll(e);
        assertEquals(markers, Objects.requireNonNull(manager.getByName("T1")).getMarkers(), "front, rear and offset read back");
    }

    @Test
    public void testIdTagMissingOrAlreadyTaken() {
        IdTagManager tags = InstanceManager.getDefault(IdTagManager.class);
        IdTag gone = tags.provideIdTag("ID1");
        IdTag taken = tags.provideIdTag("ID2");
        TrainRecord r = manager.newRecord("T1");
        r.addIdTag(gone);
        r.addIdTag(taken);
        Element e = storeAll();
        manager.remove(r);
        tags.deregister(gone);
        TrainRecord other = manager.newRecord("Other");
        other.addIdTag(taken);

        loadAll(e);
        JUnitAppender.assertWarnMessage("Train record \"T1\": no ID tag \"ID1\"");
        JUnitAppender.assertWarnMessage("Train record \"T1\": ID tag \"ID2\" already belongs to \"Other\"");
        assertTrue(Objects.requireNonNull(manager.getByName("T1")).getIdTags().isEmpty(), "loaded without them");
        assertSame(other, manager.getByIdTag(taken));
    }

    @Test
    public void testRestoredIsEstimated() {
        TrainRecord r = manager.newRecord("T1");
        Block a = block("A");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false, TrainRecord.Reason.Rule.RESTORED));
        assertEquals(Confidence.ESTIMATED, r.getConfidence(), "restored: to be confirmed");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), false));
        assertEquals(Confidence.CONFIRMED, r.getConfidence());
    }

    @BeforeEach
    public void setUp(@TempDir File dir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        JUnitUtil.initRosterConfigManager();
        JUnitUtil.initIdTagManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
