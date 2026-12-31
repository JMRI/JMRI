package jmri.jmrit.dispatcher;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.SensorManager;
import jmri.Transit;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.logix.Warrant;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Dispatcher option "Keep Off Track Held by Warrants".
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherKeepOffWarrantTrackTest {

    private LayoutEditor le;
    private DispatcherFrame d;
    private ActiveTrain train;
    private Section section;
    private OBlock ob;
    private Warrant warrant;

    @Test
    public void testOffByDefault() {
        assertFalse(d.getKeepOffWarrantTrack(), "off by default");
        assertFalse(d.getKeepOffTrackAheadOfTrains(), "off by default");
    }

    @Test
    public void testSectionRefusedWhileAWarrantHoldsItsTrack() {
        d.setAutoAllocate(true); // no dialog
        d.setKeepOffWarrantTrack(true);
        assertNull(ob.allocate(warrant));
        assertNotNull(d.getOtherHolding(section), "the warrant holds track in the Section");
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        assertNull(d.allocateSection(ar, null), "not allocated");
        assertEquals(Section.FREE, section.getState(), "Section still free");
        assertTrue(d.getAllocatedSectionsList().isEmpty());

        assertTrue(ob.deAllocate(warrant));
        assertNull(d.getOtherHolding(section), "nothing else holds its track");
    }

    @Test
    public void testKeepOffTrackAheadOfAMovingTrain() throws ReflectiveOperationException {
        d.setAutoAllocate(true); // no dialog
        Block blk = section.getBlockList().get(0);
        Block behind = new Block("IB0", "East block");
        behind.addPath(new jmri.Path(blk, jmri.Path.WEST, jmri.Path.EAST));
        jmri.TrainRecord r = InstanceManager.getDefault(jmri.TrainRecordManager.class).newRecord("Shunter");
        jmri.util.ThreadingUtil.runOnLayout(() -> r.place(java.util.List.of(behind), true));
        java.lang.reflect.Method m = r.getClass().getDeclaredMethod("commanded", jmri.TrainRecord.SpeedCommand.class);
        m.setAccessible(true);
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            try {
                m.invoke(r, new jmri.TrainRecord.SpeedCommand(new jmri.DccLocoAddress(3, false), 0.4f, true, false,
                        System.nanoTime(), java.time.Instant.now()));
            } catch (ReflectiveOperationException e) {
                fail("commanded", e);
            }
        });

        d.setKeepOffWarrantTrack(true);
        assertNull(d.getOtherHolding(section), "a train ahead counts only with its own option");
        d.setKeepOffTrackAheadOfTrains(true);
        assertNotNull(d.getOtherHolding(section), "the shunter is about to enter the Section");
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        assertNull(d.allocateSection(ar, null), "not allocated");

        when(train.getTrainRecord()).thenReturn(r);
        d.getActiveTrainsList().add(train);
        assertNull(d.getOtherHolding(section), "Dispatcher's own train is not in its way");
        d.getActiveTrainsList().remove(train);
    }

    @Test
    public void testKeepOffEntryExitRoutes() {
        Block blk = section.getBlockList().get(0);
        jmri.BlockHolders.Source nx = track -> track == blk
                ? java.util.List.of(new jmri.BlockHolders.Holding("R1", jmri.BlockHolders.Kind.ENTRY_EXIT, "Entry/Exit route R1"))
                : java.util.List.of();
        InstanceManager.getDefault(jmri.BlockHolders.class).addSource(nx);
        d.setKeepOffWarrantTrack(true);
        assertNull(d.getOtherHolding(section), "a route counts only with its own option");
        d.setKeepOffEntryExitRoutes(true);
        assertEquals("Entry/Exit route R1", d.getOtherHolding(section).getDescription());
        d.setKeepOffEntryExitRoutes(false);
        InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(nx);
    }

    /** A route set for a train of Dispatcher's keeps the others off, not that train. */
    @Test
    public void testAnEntryExitRouteForTheTrainItself() {
        Block blk = section.getBlockList().get(0);
        jmri.TrainRecord own = mock(jmri.TrainRecord.class);
        when(train.getTrainRecord()).thenReturn(own);
        InstanceManager.getDefault(jmri.BlockHolders.class).addSource(track -> track == blk
                ? java.util.List.of(new jmri.BlockHolders.Holding("R1", jmri.BlockHolders.Kind.ENTRY_EXIT,
                        "Entry/Exit route R1", r -> r == own)) : java.util.List.of());
        d.setKeepOffEntryExitRoutes(true);
        assertNull(d.getOtherHolding(section, train), "set for it");
        assertNotNull(d.getOtherHolding(section, mock(ActiveTrain.class)), "another train");
        assertNotNull(d.getOtherHolding(section), "any train");
        d.setKeepOffEntryExitRoutes(false);
    }

    @Test
    public void testAlwaysKeepsOffAManualTrainsTrack() {
        // Manual Trains Hold Track as They Go makes these: no option of Dispatcher's is needed
        Block blk = section.getBlockList().get(0);
        jmri.BlockHolders.Source manual = track -> track == blk
                ? java.util.List.of(new jmri.BlockHolders.Holding("M", jmri.BlockHolders.Kind.MANUAL_TRAIN, "manual train M"))
                : java.util.List.of();
        InstanceManager.getDefault(jmri.BlockHolders.class).addSource(manual);
        assertEquals("manual train M", d.getOtherHolding(section).getDescription());
        InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(manual);
        assertNull(d.getOtherHolding(section));
    }

    /**
     * Track a manual train holds, and track a train may still be in, keep off
     * every other train, but not the train that holds it: one of Dispatcher's
     * that a person drives, or one with its own tail there.
     */
    @Test
    public void testATrainsOwnTrackDoesNotKeepItOff() {
        Block blk = section.getBlockList().get(0);
        jmri.TrainRecord own = mock(jmri.TrainRecord.class);
        when(train.getTrainRecord()).thenReturn(own);
        ActiveTrain other = mock(ActiveTrain.class);
        d.getActiveTrainsList().add(train);
        for (jmri.BlockHolders.Kind kind : new jmri.BlockHolders.Kind[]{jmri.BlockHolders.Kind.MANUAL_TRAIN,
                jmri.BlockHolders.Kind.TRAIN_MAY_BE_IN}) {
            jmri.BlockHolders.Source source = track -> track == blk
                    ? java.util.List.of(new jmri.BlockHolders.Holding(own, kind, "Train")) : java.util.List.of();
            InstanceManager.getDefault(jmri.BlockHolders.class).addSource(source);
            assertNull(d.getOtherHolding(section, train), "its own track: " + kind);
            assertNotNull(d.getOtherHolding(section, other), "another of Dispatcher's keeps off it: " + kind);
            InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(source);
        }
        d.getActiveTrainsList().remove(train);
    }

    /**
     * A manual train takes track in a Section while Dispatcher is allocating
     * it, which takes time where it has turnouts to set. Dispatcher looks
     * again once it has marked the Section as its train's, and leaves it.
     * While it is marked, anything else that asks is told Dispatcher holds it.
     */
    @Test
    public void testTrackTakenWhileItsSectionIsBeingAllocated() {
        d.setAutoAllocate(true); // no dialog
        d.setKeepOffWarrantTrack(true); // so that it looks for what others hold
        Block blk = section.getBlockList().get(0);
        JUnitUtil.setBeanStateAndWait(java.util.Objects.requireNonNull(blk.getSensor()), jmri.Sensor.INACTIVE);
        jmri.BlockHolders holders = InstanceManager.getDefault(jmri.BlockHolders.class);
        java.util.List<jmri.BlockHolders.Holding> seen = new java.util.ArrayList<>();
        int[] asked = {0};
        jmri.BlockHolders.Source manual = track -> {
            if (track != blk || ++asked[0] == 1) {
                return java.util.List.of(); // free when Dispatcher first looks
            }
            if (asked[0] == 2) {
                seen.addAll(holders.getHoldings(blk));
            }
            return java.util.List.of(new jmri.BlockHolders.Holding("M", jmri.BlockHolders.Kind.MANUAL_TRAIN,
                    "manual train M"));
        };
        holders.addSource(manual);
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        assertNull(d.allocateSection(ar, null), "not allocated");
        assertEquals(Section.FREE, section.getState(), "Section still free");
        verify(train).setWaitingFor("Section Main, held by manual train M");
        assertTrue(seen.stream().anyMatch(h -> h.getKind() == jmri.BlockHolders.Kind.DISPATCHER
                && h.getDescription().equals("Section Main (Dispatcher, for Train)")), "held by Dispatcher then: " + seen);
        assertTrue(holders.getHoldings(blk).stream().noneMatch(
                h -> h.getKind() == jmri.BlockHolders.Kind.DISPATCHER), "and no longer");
        holders.removeSource(manual);
    }

    @Test
    public void testOwnSectionsAreNotOtherHoldings() {
        Section other = InstanceManager.getDefault(SectionManager.class).createNewSection("Other");
        other.addBlock(section.getBlockList().get(0));
        other.setState(Section.FORWARD);
        other.setAllocatedTo(train);
        assertNull(d.getOtherHolding(section), "a Section Dispatcher holds is Dispatcher's own business");
        other.setState(Section.FREE);
    }

    @Test
    public void testSavedOnlyWhenOn(@TempDir File tempDir) throws Exception {
        File file = new File(tempDir, "dispatcheroptions.xml");
        Files.copy(new File("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml").toPath(), file.toPath());
        OptionsFile.setDefaultFileName(file.getPath());
        try {
            OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
            options.writeDispatcherOptions(d);
            assertFalse(Files.readString(file.toPath()).contains("keepoffwarranttrack"), "not written when off");
            assertFalse(Files.readString(file.toPath()).contains("keepofftrackaheadoftrains"), "not written when off");
            d.setKeepOffWarrantTrack(true);
            options.writeDispatcherOptions(d);
            d.setKeepOffTrackAheadOfTrains(true);
            d.setKeepOffEntryExitRoutes(true);
            options.writeDispatcherOptions(d);
            d.setKeepOffEntryExitRoutes(false);
            d.setKeepOffWarrantTrack(false);
            d.setKeepOffTrackAheadOfTrains(false);
            options.readDispatcherOptions(d);
            assertTrue(d.getKeepOffWarrantTrack(), "read back on");
            assertTrue(d.getKeepOffTrackAheadOfTrains(), "read back on");
            assertTrue(d.getKeepOffEntryExitRoutes(), "read back on");
        } finally {
            OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        JUnitUtil.initSectionManager();
        JUnitUtil.initOBlockManager();
        JUnitUtil.initWarrantManager();
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        le = new LayoutEditor("Keep Off Warrant Track Test");
        d = InstanceManager.getDefault(DispatcherFrame.class);

        InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        Block blk = new Block("IB1", "West block");
        blk.setSensor("IS1");
        section = InstanceManager.getDefault(SectionManager.class).createNewSection("Main");
        section.addBlock(blk);
        ob = InstanceManager.getDefault(OBlockManager.class).createNewOBlock("OB1", "West");
        ob.setSensor("IS1");
        warrant = new Warrant("IW1", "W1");

        train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Train");
        when(train.getActiveTrainName()).thenReturn("Train");
        when(train.getNextTrain()).thenReturn("");
        when(train.getTransit()).thenReturn(mock(Transit.class));
    }

    @AfterEach
    public void tearDown() {
        if (d != null) {
            d.setKeepOffWarrantTrack(false);
            d.setKeepOffTrackAheadOfTrains(false);
            InstanceManager.getDefault(jmri.implementation.TrainHoldsBlockAhead.class).stop();
            JUnitUtil.dispose(d);
        }
        if (le != null) {
            JUnitUtil.dispose(le);
        }
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
