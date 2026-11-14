package jmri.jmrit.dispatcher;

import static org.mockito.Mockito.mock;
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
            d.setKeepOffWarrantTrack(true);
            options.writeDispatcherOptions(d);
            d.setKeepOffWarrantTrack(false);
            options.readDispatcherOptions(d);
            assertTrue(d.getKeepOffWarrantTrack(), "read back on");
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
            JUnitUtil.dispose(d);
        }
        if (le != null) {
            JUnitUtil.dispose(le);
        }
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }
}
