package jmri.managers.configurexml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jmri.Block;
import jmri.BlockManager;
import jmri.ConfigureManager;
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
import jmri.jmrit.XmlFile;
import jmri.jmrit.roster.Roster;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.jdom2.Element;
import org.jdom2.JDOMException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Train records stored with the panel file, and loaded back.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DefaultTrainRecordManagerXmlTest {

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

    @Test
    public void testNothingStoredWithNoRecords() {
        assertNull(new DefaultTrainRecordManagerXml().store(manager), "no element");
    }

    @Test
    public void testRoundTrip() {
        TrainRecord r = fullRecord();
        TrainRecord plain = manager.newRecord("Light engine");
        plain.setDetection(Detection.HEAD_ONLY);
        Element e = java.util.Objects.requireNonNull(new DefaultTrainRecordManagerXml().store(manager), "stored");
        assertEquals(DefaultTrainRecordManagerXml.class.getName(), e.getAttributeValue("class"));
        assertEquals(2, e.getChildren("trainrecord").size());

        manager.remove(r);
        manager.remove(plain);
        assertTrue(manager.getRecords().isEmpty());

        assertTrue(new DefaultTrainRecordManagerXml().load(e, null));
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
        assertFalse(back.isPlaced(), "not placed: positions are not in the panel file");

        TrainRecord plainBack = java.util.Objects.requireNonNull(manager.getByName("Light engine"), "read back");
        assertEquals(Detection.HEAD_ONLY, plainBack.getDetection());
        assertNull(plainBack.getLength(LengthSource.ENTERED));
        assertNull(plainBack.getLength(LengthSource.MEASURED));
    }

    @Test
    public void testNoPositionInThePanel() {
        TrainRecord r = manager.newRecord("T1");
        Block a = block("A");
        ThreadingUtil.runOnLayout(() -> r.place(List.of(a), true));
        Element e = java.util.Objects.requireNonNull(new DefaultTrainRecordManagerXml().store(manager), "stored");
        String text = new org.jdom2.output.XMLOutputter().outputString(e);
        assertFalse(text.contains("IBA"), "no Block in " + text);
    }

    @Test
    public void testExistingRecordKeepsItsPlace() {
        TrainRecord r = manager.newRecord("T1");
        r.setLength(LengthSource.ENTERED, 500.0);
        Element e = java.util.Objects.requireNonNull(new DefaultTrainRecordManagerXml().store(manager), "stored");
        manager.remove(r);

        TrainRecord already = manager.newRecord("T1");
        Block a = block("A");
        ThreadingUtil.runOnLayout(() -> already.place(List.of(a), false));
        new DefaultTrainRecordManagerXml().load(e, null);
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
        e.addContent(new Element("trainrecord").setAttribute("name", "T2").setAttribute("enteredLength", "long"));
        new DefaultTrainRecordManagerXml().load(e, null);
        JUnitAppender.assertWarnMessage("Train record \"T1\": no roster entry \"nowhere\"");
        JUnitAppender.assertWarnMessage("Train record \"T2\" not loaded: enteredLength \"long\" isn't a number");
        assertNotNull(manager.getByName("T1"), "loaded without the loco");
    }

    @Test
    public void testRosterEntryAlreadyTaken() {
        RosterEntry lead = loco("47012");
        TrainRecord other = manager.newRecord("Other");
        other.setRosterEntries(List.of(lead));
        Element e = new Element("trainrecords");
        e.addContent(new Element("trainrecord").setAttribute("name", "T1")
                .addContent(new Element("loco").setAttribute("roster", "47012")));
        new DefaultTrainRecordManagerXml().load(e, null);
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
        Element e = java.util.Objects.requireNonNull(new DefaultTrainRecordManagerXml().store(manager), "stored");
        manager.remove(r);
        new DefaultTrainRecordManagerXml().load(e, null);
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
        Element e = java.util.Objects.requireNonNull(new DefaultTrainRecordManagerXml().store(manager), "stored");
        manager.remove(r);
        tags.deregister(gone);
        TrainRecord other = manager.newRecord("Other");
        other.addIdTag(taken);

        new DefaultTrainRecordManagerXml().load(e, null);
        JUnitAppender.assertWarnMessage("Train record \"T1\": no ID tag \"ID1\"");
        JUnitAppender.assertWarnMessage("Train record \"T1\": ID tag \"ID2\" already belongs to \"Other\"");
        assertTrue(Objects.requireNonNull(manager.getByName("T1")).getIdTags().isEmpty(), "loaded without them");
        assertSame(other, manager.getByIdTag(taken));
    }

    @Test
    public void testPanelFileValidates(@TempDir File dir) throws IOException, JDOMException {
        fullRecord();
        File file = new File(dir, "panel.xml");
        assertTrue(InstanceManager.getDefault(ConfigureManager.class).storeConfig(file), "stored");
        XmlFile xf = new XmlFile() {
        };
        xf.setValidate(XmlFile.Validate.CheckDtdThenSchema);
        Element root = xf.rootFromFile(file);
        Element records = root.getChild("trainrecords");
        assertNotNull(records, "the records are in the panel file");
        assertEquals(1, records.getChildren("trainrecord").size());
    }

    @Test
    public void testPanelFileLoads(@TempDir File dir) throws Exception {
        fullRecord();
        File file = new File(dir, "panel.xml");
        ConfigureManager cm = InstanceManager.getDefault(ConfigureManager.class);
        assertTrue(cm.storeConfig(file), "stored");
        for (TrainRecord r : manager.getRecords()) {
            manager.remove(r);
        }
        assertTrue(manager.getRecords().isEmpty());

        assertTrue(cm.load(file), "loaded as a panel file is");
        TrainRecord back = Objects.requireNonNull(manager.getByName("Coal empties"), "read back");
        assertEquals("47012", back.getRosterEntries().get(0).getId(), "its roster entries found");
        assertEquals(Set.of(InstanceManager.getDefault(IdTagManager.class).getBySystemName("ID1234")),
                back.getIdTags(), "its ID tag found");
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
        JUnitUtil.initConfigureManager();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
