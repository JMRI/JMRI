package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.TrainRecord;
import jmri.TrainRecord.Detection;
import jmri.TrainRecord.DetectionMarker;
import jmri.TrainRecord.LengthSource;
import jmri.TrainRecordManager;
import jmri.implementation.DefaultSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.dispatcher.ActiveTrain.TrainDetection;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link ActiveTrainRecords} and the record an {@link ActiveTrain}
 * refers to.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ActiveTrainRecordsTest {

    private TrainRecordManager manager;

    private static ActiveTrain userTrain(String name) {
        return new ActiveTrain(new DefaultTransit("TT1"), name, ActiveTrain.USER);
    }

    private static ActiveTrain rosterTrain(String name, RosterEntry entry) {
        ActiveTrain at = new ActiveTrain(new DefaultTransit("TT1"), name, ActiveTrain.ROSTER);
        at.setRosterEntry(entry);
        return at;
    }

    private static RosterEntry entry(String id) {
        RosterEntry e = new RosterEntry();
        e.setId(id);
        return e;
    }

    @Test
    public void testTrainWithoutRosterEntryByName() {
        ActiveTrain first = userTrain("1A23");
        TrainRecord r = ActiveTrainRecords.link(first);
        assertSame(r, first.getTrainRecord());
        assertEquals("1A23", r.getName());
        assertNull(r.getFirstRosterEntry());
        ActiveTrain again = userTrain("1A23");
        assertSame(r, ActiveTrainRecords.link(again), "the same train, run again, has the same record");
        assertEquals(1, manager.getRecords().size());
        assertNotSame(r, ActiveTrainRecords.link(userTrain("2B45")), "another train has its own");
    }

    @Test
    public void testTrainWithRosterEntryByEntry() {
        RosterEntry e = entry("Class 43");
        TrainRecord r = ActiveTrainRecords.link(rosterTrain("Class 43", e));
        assertSame(e, r.getFirstRosterEntry());
        assertEquals("Class 43", r.getName());
        assertSame(r, ActiveTrainRecords.link(rosterTrain("HST up", e)),
                "the loco's record, whatever this run is called");
    }

    @Test
    public void testTrainWithSecondLocoByEntry() {
        RosterEntry lead = entry("Class 20 A");
        RosterEntry second = entry("Class 20 B");
        TrainRecord r = manager.newRecord("Pair of 20s");
        r.setRosterEntries(List.of(lead, second));
        assertSame(r, ActiveTrainRecords.link(rosterTrain("Coal", second)),
                "the record that has the loco among its locos");
        assertEquals(List.of(lead, second), r.getRosterEntries(), "the locos and their order left alone");
        assertEquals(1, manager.getRecords().size());
    }

    @Test
    public void testRecordByNameGetsTheRosterEntry() {
        TrainRecord r = ActiveTrainRecords.link(userTrain("1A23"));
        RosterEntry e = entry("Class 43");
        assertSame(r, ActiveTrainRecords.link(rosterTrain("1A23", e)), "a named record with no loco takes this one");
        assertSame(e, r.getFirstRosterEntry());
    }

    @Test
    public void testNameTakenByAnotherLoco() {
        TrainRecord ra = ActiveTrainRecords.link(rosterTrain("Express", entry("Class 43")));
        assertEquals("Express", ra.getName());
        TrainRecord rb = ActiveTrainRecords.link(rosterTrain("Express", entry("Class 50")));
        assertNotSame(ra, rb, "another loco is another train");
        assertEquals("Class 50", rb.getName(), "named after its roster entry");
        assertEquals("Class 50", Objects.requireNonNull(rb.getFirstRosterEntry(), "roster entry").getId());

        manager.newRecord("Class 31");
        TrainRecord rc = ActiveTrainRecords.link(rosterTrain("Express", entry("Class 31")));
        assertEquals("Express Class 31", rc.getName(), "then after both");

        manager.newRecord("Class 37");
        manager.newRecord("Express Class 37");
        TrainRecord rd = ActiveTrainRecords.link(rosterTrain("Express", entry("Class 37")));
        assertEquals("Express (2)", rd.getName(), "numbered once every other name is taken");
        assertEquals("Class 37", Objects.requireNonNull(rd.getFirstRosterEntry(), "roster entry").getId());
    }

    @Test
    public void testDetectionAndLengthRecorded() {
        ActiveTrain at = userTrain("1A23");
        at.setTrainDetection(TrainDetection.TRAINDETECTION_HEADANDTAIL);
        at.setMaxTrainLengthMM(1200);
        TrainRecord r = ActiveTrainRecords.link(at);
        assertEquals(Detection.HEAD_AND_TAIL, r.getDetection());
        assertEquals(Double.valueOf(1200.0), r.getLength(LengthSource.ENTERED));

        at.setTrainDetection(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        at.setMaxTrainLengthMM(0);
        assertEquals(Detection.ENTIRE_TRAIN, r.getDetection(), "changes are recorded too");
        assertNull(r.getLength(LengthSource.ENTERED), "no Max Train Length, no entered length");

        r.setLength(LengthSource.ENTERED, 800.0); // as in Train Positions
        at.setMaxTrainLengthMM(0);
        assertEquals(Double.valueOf(800.0), r.getLength(LengthSource.ENTERED), "not Dispatcher's to clear");
    }

    @Test
    public void testMarkersTakenOffAgain() {
        ActiveTrain at = userTrain("1A23");
        at.setTrainDetection(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        at.setDetectionMarkers(List.of(DetectionMarker.atOffset(300.0, 250.0)));
        TrainRecord r = ActiveTrainRecords.link(at);
        assertEquals(Detection.CUSTOM, r.getDetection());

        ActiveTrain later = userTrain("1A23"); // the same train, run again with its list emptied
        later.setTrainDetection(TrainDetection.TRAINDETECTION_WHOLETRAIN);
        later.setDetectionMarkers(List.of());
        assertSame(r, ActiveTrainRecords.link(later));
        assertEquals(Detection.ENTIRE_TRAIN, r.getDetection(), "an empty list follows Train Detection");
    }

    @Test
    public void testTrainsOwnMarkersGiveACustomList() {
        ActiveTrain at = userTrain("1A23");
        at.setTrainDetection(TrainDetection.TRAINDETECTION_HEADONLY);
        TrainRecord r = ActiveTrainRecords.link(at);
        assertEquals(Detection.HEAD_ONLY, r.getDetection());
        List<DetectionMarker> markers = List.of(DetectionMarker.front(220.0), DetectionMarker.atOffset(600.0, 250.0));
        at.setDetectionMarkers(markers);
        assertEquals(Detection.CUSTOM, r.getDetection(), "the train's own markers");
        assertEquals(markers, r.getMarkers());
        assertEquals(TrainDetection.TRAINDETECTION_HEADONLY, at.getTrainDetection(), "Dispatcher's own setting is kept");
    }

    @Test
    public void testRemovedRecordNotChanged() {
        ActiveTrain at = userTrain("1A23");
        TrainRecord r = ActiveTrainRecords.link(at);
        manager.remove(r);
        at.setMaxTrainLengthMM(900);
        assertNull(r.getLength(LengthSource.ENTERED), "a removed record is left alone");
        assertNotSame(r, ActiveTrainRecords.link(userTrain("1A23")), "and a new one is made next time");
    }

    @Test
    public void testNoRecordUntilLinked() {
        ActiveTrain at = userTrain("1A23");
        at.setMaxTrainLengthMM(900);
        assertNull(at.getTrainRecord());
        assertTrue(manager.getRecords().isEmpty());
    }

    @Test
    public void testToRecordDetection() {
        assertEquals(Detection.ENTIRE_TRAIN, ActiveTrain.toRecordDetection(TrainDetection.TRAINDETECTION_WHOLETRAIN));
        assertEquals(Detection.HEAD_ONLY, ActiveTrain.toRecordDetection(TrainDetection.TRAINDETECTION_HEADONLY));
        assertEquals(Detection.HEAD_AND_TAIL, ActiveTrain.toRecordDetection(TrainDetection.TRAINDETECTION_HEADANDTAIL));
    }

    /**
     * The record says a train is kept to its Sections while Dispatcher runs
     * it, and not from the moment it is being terminated, before any Section
     * is released.
     */
    @Test
    public void testNotKeptToItsSectionsOnceBeingTerminated() {
        ActiveTrain at = trainWithASection();
        TrainRecord r = ActiveTrainRecords.link(at);
        ThreadingUtil.runOnLayout(() -> at.setMode(ActiveTrain.AUTOMATIC));
        assertTrue(r.isKeptToReservedBlocks(), "Dispatcher runs it");
        List<Boolean> told = new ArrayList<>();
        r.addPropertyChangeListener(TrainRecord.PROPERTY_RESERVED_BLOCKS, e -> told.add(r.isKeptToReservedBlocks()));
        ThreadingUtil.runOnLayout(at::setTerminating);
        assertEquals(List.of(false), told);
        assertEquals(1, r.getReservedBlocks().size(), "its Section not released yet");
        assertTrue(at.isHolderFor(r));
        assertFalse(at.isHolderFor(manager.newRecord("Another")));
    }

    /**
     * Another thread puts a train in automatic mode, and before its record is
     * told, the train is put in manual mode on the layout thread (Swing
     * thread): the record is left with the later.
     */
    @Test
    public void testRecordHasTheLaterOfTwoChanges() {
        ActiveTrain at = trainWithASection();
        TrainRecord r = ActiveTrainRecords.link(at);
        ThreadingUtil.runOnLayout(() -> {
            Thread other = new Thread(() -> at.setMode(ActiveTrain.AUTOMATIC), "automatic mode");
            other.start();
            try {
                other.join();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            at.setMode(ActiveTrain.MANUAL);
        });
        ThreadingUtil.runOnLayout(() -> { }); // what the other thread asked for is done before this
        assertFalse(r.isKeptToReservedBlocks(), "a person drives it");
    }

    private static ActiveTrain trainWithASection() {
        DispatcherFrame dispatcher = mock(DispatcherFrame.class);
        InstanceManager.setDefault(DispatcherFrame.class, dispatcher);
        ActiveTrain at = userTrain("1A23");
        at.setDispatcher(dispatcher);
        Section s = new DefaultSection("TS1");
        Block b = new Block("IB1", "B1");
        b.setState(Block.UNOCCUPIED);
        s.addBlock(b);
        s.setState(Section.FORWARD);
        AllocatedSection as = new AllocatedSection(s, at, 1, null, 0);
        at.addAllocatedSection(as);
        return at;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        manager = InstanceManager.getDefault(TrainRecordManager.class);
    }

    @AfterEach
    public void tearDown() {
        manager = null;
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
